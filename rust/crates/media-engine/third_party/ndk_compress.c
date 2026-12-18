// Phase 5 experimental native compression shim (Android NDK).
//
// Real transcode path: AMediaExtractor -> AMediaCodec decode -> AMediaCodec encode
// -> AMediaMuxer. No rename/copy/mock output. Conservative scope: MP4 with H.264
// video and optional AAC audio, source dimensions preserved (no scaling), NV12
// byte-buffer handoff between decoder and encoder. Unsupported codec/geometry
// combinations fail with a structured error instead of producing a bad file.
//
// Host builds compile a stub so the Rust crate remains host-linkable; the stub
// always reports unsupported and never creates output.

#include <fcntl.h>
#include <limits.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <android/log.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaExtractor.h>
#include <media/NdkMediaFormat.h>
#include <media/NdkMediaMuxer.h>
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "wm-compress", __VA_ARGS__)
#else
#define LOGE(...) ((void)0)
#endif

typedef struct {
    int32_t input_fd;
    int64_t input_len;
    const char *output_path;
    int32_t video_bitrate_bps;
    int32_t audio_bitrate_bps;
    int32_t rotation_degrees;
} NativeCompressConfig;

typedef struct {
    int32_t status;       // 0 ok, 2 cancelled, 1 error
    int32_t error_code;   // stable NativeError code
    int64_t output_bytes;
    int64_t duration_ms;
    int32_t out_width;
    int32_t out_height;
    int32_t used_hardware;
    char video_encoder_name[128];
    char audio_encoder_name[128];
} NativeCompressResult;

typedef int32_t (*CancelCheck)(void *);
typedef void (*ProgressReport)(int32_t, void *);

#define COLOR_FMT_YUV420_SEMIPLANAR 21
#define MAX_ITERATIONS 200000

static void set_err(NativeCompressResult *out, int32_t code) {
    if (!out) return;
    out->status = (code == 13) ? 2 : 1;
    out->error_code = code;
}

static void publish_progress(ProgressReport cb, void *ctx, int32_t percent) {
    if (cb) cb(percent, ctx);
}

#ifdef __ANDROID__
static int32_t get_i32(AMediaFormat *fmt, const char *key, int32_t fallback) {
    int32_t value = fallback;
    if (fmt && AMediaFormat_getInt32(fmt, key, &value)) return value;
    return fallback;
}

static bool codec_is_software(AMediaCodec *codec) {
    if (!codec) return true;
    char *name = NULL;
    if (AMediaCodec_getName(codec, &name) != AMEDIA_OK || !name) return true;
    bool software =
        strncmp(name, "OMX.google.", 11) == 0 ||
        strncmp(name, "OMX.androw.", 11) == 0 ||
        strstr(name, "c2.android.") != NULL ||
        strstr(name, "android.aac") != NULL;
    AMediaCodec_releaseName(codec, name);
    return software;
}
#endif

// NV12: Y plane followed by interleaved UV plane. Copy row-by-row so decoder
// and encoder strides may differ. Returns 0 on success.
static int32_t copy_nv12(
    const uint8_t *src, size_t src_cap, int32_t src_stride_y, int32_t src_stride_uv,
    uint8_t *dst, size_t dst_cap, int32_t dst_stride_y, int32_t dst_stride_uv,
    int32_t width, int32_t height
) {
    if (!src || !dst || width <= 0 || height <= 0 || height % 2 != 0) return -1;
    if (src_stride_y < width || src_stride_uv < width) return -1;
    if (dst_stride_y < width || dst_stride_uv < width) return -1;
    size_t src_need = (size_t)src_stride_y * (size_t)height +
                      (size_t)src_stride_uv * (size_t)(height / 2);
    size_t dst_need = (size_t)dst_stride_y * (size_t)height +
                      (size_t)dst_stride_uv * (size_t)(height / 2);
    if (src_cap < src_need || dst_cap < dst_need) return -1;
    const uint8_t *sy = src;
    uint8_t *dy = dst;
    for (int32_t row = 0; row < height; row++) {
        memcpy(dy + (size_t)row * (size_t)dst_stride_y,
               sy + (size_t)row * (size_t)src_stride_y, (size_t)width);
    }
    const uint8_t *suv = src + (size_t)src_stride_y * (size_t)height;
    uint8_t *duv = dst + (size_t)dst_stride_y * (size_t)height;
    for (int32_t row = 0; row < height / 2; row++) {
        memcpy(duv + (size_t)row * (size_t)dst_stride_uv,
               suv + (size_t)row * (size_t)src_stride_uv, (size_t)width);
    }
    return 0;
}

int32_t watermelon_compress_video_ndk(
    const NativeCompressConfig *cfg,
    NativeCompressResult *out,
    CancelCheck is_cancelled,
    void *cancel_ctx,
    ProgressReport report_progress,
    void *progress_ctx
);

#ifdef __ANDROID__

static int32_t add_track(
    AMediaMuxer *muxer, AMediaFormat *format, ssize_t *track,
    bool *started, ssize_t other_track
) {
    if (*track >= 0) return 0;
    ssize_t index = AMediaMuxer_addTrack(muxer, format);
    if (index < 0) return -1;
    *track = index;
    if (other_track >= 0 && !*started) {
        if (AMediaMuxer_start(muxer) != AMEDIA_OK) return -1;
        *started = true;
    }
    return 0;
}

static void free_formats(AMediaFormat *video, AMediaFormat *audio) {
    if (video) AMediaFormat_delete(video);
    if (audio) AMediaFormat_delete(audio);
}

static void delete_codecs(
    AMediaCodec *vdec, AMediaCodec *venc, AMediaCodec *adec, AMediaCodec *aenc
) {
    if (vdec) AMediaCodec_delete(vdec);
    if (venc) AMediaCodec_delete(venc);
    if (adec) AMediaCodec_delete(adec);
    if (aenc) AMediaCodec_delete(aenc);
}

static void stop_codecs(
    AMediaCodec *vdec, AMediaCodec *venc, AMediaCodec *adec, AMediaCodec *aenc
) {
    if (vdec) AMediaCodec_stop(vdec);
    if (venc) AMediaCodec_stop(venc);
    if (adec) AMediaCodec_stop(adec);
    if (aenc) AMediaCodec_stop(aenc);
}

static bool output_is_valid(const NativeCompressConfig *cfg, bool source_has_audio) {
    int fd = open(cfg->output_path, O_RDONLY);
    if (fd < 0) return false;
    AMediaExtractor *ex = AMediaExtractor_new();
    if (!ex) {
        close(fd);
        return false;
    }
    bool ok = false;
    if (AMediaExtractor_setDataSourceFd(ex, fd, 0, INT64_MAX) == AMEDIA_OK) {
        size_t count = AMediaExtractor_getTrackCount(ex);
        bool video = false, audio = false;
        for (size_t i = 0; i < count; i++) {
            AMediaFormat *fmt = AMediaExtractor_getTrackFormat(ex, i);
            const char *mime = NULL;
            if (fmt && AMediaFormat_getString(fmt, "mime", &mime) && mime) {
                if (strncmp(mime, "video/", 6) == 0) video = true;
                if (strncmp(mime, "audio/", 6) == 0) audio = true;
            }
            if (fmt) AMediaFormat_delete(fmt);
        }
        ok = video && (!source_has_audio || audio);
    }
    AMediaExtractor_delete(ex);
    close(fd);
    return ok;
}

int32_t watermelon_compress_video_ndk(
    const NativeCompressConfig *cfg,
    NativeCompressResult *out,
    CancelCheck is_cancelled,
    void *cancel_ctx,
    ProgressReport report_progress,
    void *progress_ctx
) {
    if (!cfg || !out) return -1;
    memset(out, 0, sizeof(*out));
    out->duration_ms = -1;
    out->status = 1;
    out->error_code = 1;
    if (is_cancelled && is_cancelled(cancel_ctx)) {
        set_err(out, 13);
        return -1;
    }
    if (cfg->input_fd < 0 || !cfg->output_path || cfg->video_bitrate_bps <= 0) {
        set_err(out, 1);
        return -1;
    }

    AMediaExtractor *ex = AMediaExtractor_new();
    if (!ex) { set_err(out, 10); return -1; }
    int64_t input_len = cfg->input_len > 0 ? cfg->input_len : INT64_MAX;
    if (AMediaExtractor_setDataSourceFd(ex, cfg->input_fd, 0, input_len) != AMEDIA_OK) {
        AMediaExtractor_delete(ex);
        set_err(out, 6);
        return -1;
    }

    size_t track_count = AMediaExtractor_getTrackCount(ex);
    ssize_t video_track = -1, audio_track = -1;
    AMediaFormat *video_in = NULL, *audio_in = NULL;
    const char *video_mime = NULL, *audio_mime = NULL;
    int64_t duration_us = -1;
    for (size_t i = 0; i < track_count; i++) {
        AMediaFormat *fmt = AMediaExtractor_getTrackFormat(ex, i);
        if (!fmt) continue;
        const char *mime = NULL;
        if (!AMediaFormat_getString(fmt, "mime", &mime) || !mime) {
            AMediaFormat_delete(fmt);
            continue;
        }
        if (strncmp(mime, "video/", 6) == 0 && video_track < 0) {
            video_track = (ssize_t)i;
            video_in = fmt;
            video_mime = mime;
            int64_t value = -1;
            if (AMediaFormat_getInt64(fmt, "durationUs", &value)) duration_us = value;
        } else if (strncmp(mime, "audio/", 6) == 0 && audio_track < 0) {
            audio_track = (ssize_t)i;
            audio_in = fmt;
            audio_mime = mime;
            if (duration_us < 0) {
                int64_t value = -1;
                if (AMediaFormat_getInt64(fmt, "durationUs", &value)) duration_us = value;
            }
        } else {
            AMediaFormat_delete(fmt);
        }
    }

    if (video_track < 0 || !video_in || !video_mime ||
        strcmp(video_mime, "video/avc") != 0 ||
        (audio_track >= 0 && (!audio_mime || strcmp(audio_mime, "audio/mp4a-latm") != 0))) {
        free_formats(video_in, audio_in);
        AMediaExtractor_delete(ex);
        set_err(out, 6);
        return -1;
    }

    int32_t width = get_i32(video_in, "width", 0);
    int32_t height = get_i32(video_in, "height", 0);
    int32_t frame_rate = get_i32(video_in, "frame-rate", 30);
    if (width <= 0 || height <= 0 || width % 2 != 0 || height % 2 != 0) {
        free_formats(video_in, audio_in);
        AMediaExtractor_delete(ex);
        set_err(out, 6);
        return -1;
    }
    out->out_width = width;
    out->out_height = height;
    out->duration_ms = duration_us > 0 ? duration_us / 1000 : -1;

    AMediaCodec *vdec = AMediaCodec_createDecoderByType(video_mime);
    AMediaCodec *venc = AMediaCodec_createEncoderByType("video/avc");
    AMediaCodec *adec = NULL, *aenc = NULL;
    AMediaFormat *venc_fmt = NULL, *aenc_fmt = NULL;
    AMediaMuxer *muxer = NULL;
    int out_fd = -1;
    bool mux_started = false;
    ssize_t mux_video = -1, mux_audio = -1;
    int32_t last_percent = -1;

    if (!vdec || !venc) {
        set_err(out, 10);
        goto fail_before_start;
    }

    venc_fmt = AMediaFormat_new();
    AMediaFormat_setString(venc_fmt, "mime", "video/avc");
    AMediaFormat_setInt32(venc_fmt, "width", width);
    AMediaFormat_setInt32(venc_fmt, "height", height);
    AMediaFormat_setInt32(venc_fmt, "bitrate", cfg->video_bitrate_bps);
    AMediaFormat_setInt32(venc_fmt, "frame-rate", frame_rate > 0 ? frame_rate : 30);
    AMediaFormat_setInt32(venc_fmt, "i-frame-interval", 1);
    AMediaFormat_setInt32(venc_fmt, "color-format", COLOR_FMT_YUV420_SEMIPLANAR);
    if (AMediaCodec_configure(venc, venc_fmt, NULL, NULL, AMEDIACODEC_CONFIGURE_FLAG_ENCODE) != AMEDIA_OK ||
        AMediaCodec_configure(vdec, video_in, NULL, NULL, 0) != AMEDIA_OK) {
        set_err(out, 6);
        goto fail_before_start;
    }

    {
        AMediaFormat *dec_out = AMediaCodec_getOutputFormat(vdec);
        AMediaFormat *enc_in = AMediaCodec_getInputFormat(venc);
        if (!dec_out || !enc_in ||
            get_i32(dec_out, "color-format", -1) != COLOR_FMT_YUV420_SEMIPLANAR ||
            get_i32(enc_in, "color-format", -1) != COLOR_FMT_YUV420_SEMIPLANAR ||
            get_i32(dec_out, "width", -1) != width || get_i32(dec_out, "height", -1) != height) {
            free_formats(dec_out, enc_in);
            set_err(out, 6);
            goto fail_before_start;
        }
        free_formats(dec_out, enc_in);
    }

    if (audio_track >= 0) {
        int32_t sample_rate = get_i32(audio_in, "sample-rate", 44100);
        int32_t channels = get_i32(audio_in, "channel-count", 2);
        if (sample_rate <= 0 || (channels != 1 && channels != 2)) {
            set_err(out, 6);
            goto fail_before_start;
        }
        adec = AMediaCodec_createDecoderByType("audio/mp4a-latm");
        aenc = AMediaCodec_createEncoderByType("audio/mp4a-latm");
        if (!adec || !aenc) {
            set_err(out, 10);
            goto fail_before_start;
        }
        aenc_fmt = AMediaFormat_new();
        AMediaFormat_setString(aenc_fmt, "mime", "audio/mp4a-latm");
        AMediaFormat_setInt32(aenc_fmt, "sample-rate", sample_rate);
        AMediaFormat_setInt32(aenc_fmt, "channel-count", channels);
        AMediaFormat_setInt32(aenc_fmt, "bitrate", cfg->audio_bitrate_bps > 0 ? cfg->audio_bitrate_bps : 96000);
        AMediaFormat_setInt32(aenc_fmt, "aac-profile", 2);
        if (AMediaCodec_configure(adec, audio_in, NULL, NULL, 0) != AMEDIA_OK ||
            AMediaCodec_configure(aenc, aenc_fmt, NULL, NULL, AMEDIACODEC_CONFIGURE_FLAG_ENCODE) != AMEDIA_OK) {
            set_err(out, 6);
            goto fail_before_start;
        }
    }

    if (AMediaCodec_start(vdec) != AMEDIA_OK || AMediaCodec_start(venc) != AMEDIA_OK ||
        (adec && AMediaCodec_start(adec) != AMEDIA_OK) ||
        (aenc && AMediaCodec_start(aenc) != AMEDIA_OK)) {
        set_err(out, 10);
        goto fail_before_start;
    }

    out_fd = open(cfg->output_path, O_CREAT | O_TRUNC | O_WRONLY, 0600);
    if (out_fd < 0) { set_err(out, 8); goto fail_running; }
    muxer = AMediaMuxer_new(out_fd, AMEDIAMUXER_OUTPUT_FORMAT_MPEG_4);
    if (!muxer) { set_err(out, 8); goto fail_running; }
    if (cfg->rotation_degrees == 90 || cfg->rotation_degrees == 180 || cfg->rotation_degrees == 270) {
        AMediaMuxer_setOrientationHint(muxer, cfg->rotation_degrees);
    }
    AMediaExtractor_selectTrack(ex, (size_t)video_track);
    if (audio_track >= 0) AMediaExtractor_selectTrack(ex, (size_t)audio_track);

    bool v_in_eos = false, v_dec_eos = false, v_enc_in_eos = false, v_enc_eos = false;
    bool a_in_eos = audio_track < 0, a_dec_eos = audio_track < 0;
    bool a_enc_in_eos = audio_track < 0, a_enc_eos = audio_track < 0;
    AMediaCodecBufferInfo info;
    int32_t iterations = 0;

    int32_t dec_stride = width, enc_stride = width;
    {
        AMediaFormat *dec_out = AMediaCodec_getOutputFormat(vdec);
        AMediaFormat *enc_in = AMediaCodec_getInputFormat(venc);
        dec_stride = get_i32(dec_out, "stride", width);
        enc_stride = get_i32(enc_in, "stride", width);
        free_formats(dec_out, enc_in);
    }
    bool hardware_path = !codec_is_software(vdec) && !codec_is_software(venc) &&
        (!adec || !codec_is_software(adec)) && (!aenc || !codec_is_software(aenc));
    {
        char *name = NULL;
        if (AMediaCodec_getName(venc, &name) == AMEDIA_OK && name) {
            strncpy(out->video_encoder_name, name, sizeof(out->video_encoder_name) - 1);
            AMediaCodec_releaseName(venc, name);
        }
        if (aenc && AMediaCodec_getName(aenc, &name) == AMEDIA_OK && name) {
            strncpy(out->audio_encoder_name, name, sizeof(out->audio_encoder_name) - 1);
            AMediaCodec_releaseName(aenc, name);
        }
    }

    while (!(v_enc_eos && a_enc_eos)) {
        if (++iterations > MAX_ITERATIONS) { set_err(out, 9); goto fail_running; }
        if (is_cancelled && is_cancelled(cancel_ctx)) { set_err(out, 13); goto fail_running; }

        // Feed one extractor sample into its decoder.
        ssize_t sample_track = AMediaExtractor_getSampleTrackIndex(ex);
        if (sample_track >= 0) {
            AMediaCodec *target = NULL;
            bool *eos = NULL;
            if (sample_track == video_track) { target = vdec; eos = &v_in_eos; }
            else if (sample_track == audio_track) { target = adec; eos = &a_in_eos; }
            if (target && !*eos) {
                ssize_t in_idx = AMediaCodec_dequeueInputBuffer(target, 0);
                if (in_idx >= 0) {
                    size_t cap = 0;
                    uint8_t *buf = AMediaCodec_getInputBuffer(target, (size_t)in_idx, &cap);
                    ssize_t size = AMediaExtractor_readSampleData(ex, buf, cap);
                    if (size < 0) {
                        AMediaCodec_queueInputBuffer(target, (size_t)in_idx, 0, 0, 0,
                                                     AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                        *eos = true;
                    } else {
                        int64_t pts = AMediaExtractor_getSampleTime(ex);
                        uint32_t flags = (uint32_t)AMediaExtractor_getSampleFlags(ex);
                        AMediaCodec_queueInputBuffer(target, (size_t)in_idx, 0, (size_t)size,
                                                     (uint64_t)(pts > 0 ? pts : 0), flags);
                        AMediaExtractor_advance(ex);
                    }
                }
            } else {
                AMediaExtractor_advance(ex);
            }
        } else {
            if (!v_in_eos) {
                ssize_t in_idx = AMediaCodec_dequeueInputBuffer(vdec, 0);
                if (in_idx >= 0) {
                    AMediaCodec_queueInputBuffer(vdec, (size_t)in_idx, 0, 0, 0,
                                                 AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                    v_in_eos = true;
                }
            }
            if (adec && !a_in_eos) {
                ssize_t in_idx = AMediaCodec_dequeueInputBuffer(adec, 0);
                if (in_idx >= 0) {
                    AMediaCodec_queueInputBuffer(adec, (size_t)in_idx, 0, 0, 0,
                                                 AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                    a_in_eos = true;
                }
            }
        }

        // Video decoder -> encoder (NV12 byte buffers, preserving PTS).
        if (!v_dec_eos) {
            ssize_t enc_in = AMediaCodec_dequeueInputBuffer(venc, 0);
            if (enc_in >= 0) {
                ssize_t out_idx = AMediaCodec_dequeueOutputBuffer(vdec, &info, 0);
                if (out_idx >= 0) {
                    size_t dec_cap = 0, enc_cap = 0;
                    uint8_t *dec = AMediaCodec_getOutputBuffer(vdec, (size_t)out_idx, &dec_cap);
                    uint8_t *enc = AMediaCodec_getInputBuffer(venc, (size_t)enc_in, &enc_cap);
                    if (copy_nv12(dec, dec_cap, dec_stride, dec_stride,
                                  enc, enc_cap, enc_stride, enc_stride,
                                  width, height) == 0) {
                        size_t used = (size_t)enc_stride * (size_t)height * 3u / 2u;
                        AMediaCodec_queueInputBuffer(venc, (size_t)enc_in, 0, used,
                            (uint64_t)(info.presentationTimeUs > 0 ? info.presentationTimeUs : 0),
                            (uint32_t)info.flags);
                    } else {
                        AMediaCodec_queueInputBuffer(venc, (size_t)enc_in, 0, 0, 0, 0);
                    }
                    AMediaCodec_releaseOutputBuffer(vdec, (size_t)out_idx, false);
                    if (info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) v_dec_eos = true;
                } else {
                    AMediaCodec_queueInputBuffer(venc, (size_t)enc_in, 0, 0, 0, 0);
                }
            }
        } else if (!v_enc_in_eos) {
            ssize_t enc_in = AMediaCodec_dequeueInputBuffer(venc, 0);
            if (enc_in >= 0) {
                AMediaCodec_queueInputBuffer(venc, (size_t)enc_in, 0, 0, 0,
                                             AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                v_enc_in_eos = true;
            }
        }

        // Audio decoder -> encoder (PCM byte buffers, preserving PTS).
        if (adec && !a_dec_eos) {
            ssize_t enc_in = AMediaCodec_dequeueInputBuffer(aenc, 0);
            if (enc_in >= 0) {
                ssize_t out_idx = AMediaCodec_dequeueOutputBuffer(adec, &info, 0);
                if (out_idx >= 0) {
                    size_t dec_cap = 0, enc_cap = 0;
                    uint8_t *dec = AMediaCodec_getOutputBuffer(adec, (size_t)out_idx, &dec_cap);
                    uint8_t *enc = AMediaCodec_getInputBuffer(aenc, (size_t)enc_in, &enc_cap);
                    size_t used = (size_t)info.size;
                    if (dec && enc && info.offset >= 0 && (size_t)info.offset + used <= dec_cap &&
                        used <= enc_cap) {
                        memcpy(enc, dec + info.offset, used);
                    } else {
                        used = 0;
                    }
                    AMediaCodec_queueInputBuffer(aenc, (size_t)enc_in, 0, used,
                        (uint64_t)(info.presentationTimeUs > 0 ? info.presentationTimeUs : 0),
                        (uint32_t)info.flags);
                    AMediaCodec_releaseOutputBuffer(adec, (size_t)out_idx, false);
                    if (info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) a_dec_eos = true;
                } else {
                    AMediaCodec_queueInputBuffer(aenc, (size_t)enc_in, 0, 0, 0, 0);
                }
            }
        } else if (aenc && !a_enc_in_eos) {
            ssize_t enc_in = AMediaCodec_dequeueInputBuffer(aenc, 0);
            if (enc_in >= 0) {
                AMediaCodec_queueInputBuffer(aenc, (size_t)enc_in, 0, 0, 0,
                                             AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                a_enc_in_eos = true;
            }
        }

        // Encoder outputs -> muxer. Format-change events add tracks; the muxer
        // starts only once all required tracks exist.
        int64_t timeout = mux_started ? 2000 : 0;
        if (!v_enc_eos) {
            ssize_t out_idx = AMediaCodec_dequeueOutputBuffer(venc, &info, timeout);
            if (out_idx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
                AMediaFormat *fmt = AMediaCodec_getOutputFormat(venc);
                if (fmt && add_track(muxer, fmt, &mux_video, &mux_started, audio_track >= 0 ? mux_audio : 0) != 0) {
                    AMediaFormat_delete(fmt);
                    set_err(out, 8);
                    goto fail_running;
                }
                if (fmt) AMediaFormat_delete(fmt);
            } else if (out_idx >= 0) {
                size_t cap = 0;
                uint8_t *buf = AMediaCodec_getOutputBuffer(venc, (size_t)out_idx, &cap);
                if (buf && info.size > 0 && mux_started && mux_video >= 0 &&
                    (size_t)info.offset + (size_t)info.size <= cap) {
                    AMediaMuxer_writeSampleData(muxer, (size_t)mux_video, buf + info.offset, &info);
                }
                AMediaCodec_releaseOutputBuffer(venc, (size_t)out_idx, false);
                if (info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) v_enc_eos = true;
            }
        }
        if (aenc && !a_enc_eos) {
            ssize_t out_idx = AMediaCodec_dequeueOutputBuffer(aenc, &info, timeout);
            if (out_idx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
                AMediaFormat *fmt = AMediaCodec_getOutputFormat(aenc);
                if (fmt && add_track(muxer, fmt, &mux_audio, &mux_started, mux_video) != 0) {
                    AMediaFormat_delete(fmt);
                    set_err(out, 8);
                    goto fail_running;
                }
                if (fmt) AMediaFormat_delete(fmt);
            } else if (out_idx >= 0) {
                size_t cap = 0;
                uint8_t *buf = AMediaCodec_getOutputBuffer(aenc, (size_t)out_idx, &cap);
                if (buf && info.size > 0 && mux_started && mux_audio >= 0 &&
                    (size_t)info.offset + (size_t)info.size <= cap) {
                    AMediaMuxer_writeSampleData(muxer, (size_t)mux_audio, buf + info.offset, &info);
                }
                AMediaCodec_releaseOutputBuffer(aenc, (size_t)out_idx, false);
                if (info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) a_enc_eos = true;
            }
        }

        if (!mux_started && mux_video >= 0 && (audio_track < 0 || mux_audio >= 0)) {
            if (AMediaMuxer_start(muxer) != AMEDIA_OK) { set_err(out, 8); goto fail_running; }
            mux_started = true;
        }
        if (duration_us > 0 && info.presentationTimeUs > 0) {
            int32_t percent = (int32_t)((info.presentationTimeUs * 100) / duration_us);
            if (percent < 0) percent = 0;
            if (percent > 100) percent = 100;
            if (percent >= last_percent + 2) {
                last_percent = percent;
                publish_progress(report_progress, progress_ctx, percent);
            }
        }
    }

    if (mux_started) AMediaMuxer_stop(muxer);
    stop_codecs(vdec, venc, adec, aenc);
    delete_codecs(vdec, venc, adec, aenc);
    AMediaMuxer_delete(muxer);
    close(out_fd);
    free_formats(video_in, audio_in);
    AMediaExtractor_delete(ex);

    struct stat st;
    if (stat(cfg->output_path, &st) != 0 || st.st_size <= 0) {
        unlink(cfg->output_path);
        set_err(out, 8);
        return -1;
    }
    if (!output_is_valid(cfg, audio_track >= 0)) {
        unlink(cfg->output_path);
        set_err(out, 8);
        return -1;
    }
    out->output_bytes = (int64_t)st.st_size;
    out->status = 0;
    out->error_code = 0;
    out->used_hardware = hardware_path ? 1 : 0;
    publish_progress(report_progress, progress_ctx, 100);
    return 0;

fail_running:
    if (mux_started) AMediaMuxer_stop(muxer);
    stop_codecs(vdec, venc, adec, aenc);
    delete_codecs(vdec, venc, adec, aenc);
    if (muxer) AMediaMuxer_delete(muxer);
    if (out_fd >= 0) close(out_fd);
    unlink(cfg->output_path);
fail_before_start:
    free_formats(venc_fmt, aenc_fmt);
    delete_codecs(vdec, venc, adec, aenc);
    free_formats(video_in, audio_in);
    AMediaExtractor_delete(ex);
    return -1;
}

#else

int32_t watermelon_compress_video_ndk(
    const NativeCompressConfig *cfg,
    NativeCompressResult *out,
    CancelCheck is_cancelled,
    void *cancel_ctx,
    ProgressReport report_progress,
    void *progress_ctx
) {
    (void)cfg;
    (void)is_cancelled;
    (void)cancel_ctx;
    (void)report_progress;
    (void)progress_ctx;
    if (!out) return -1;
    memset(out, 0, sizeof(*out));
    out->status = 1;
    out->error_code = 6;
    out->duration_ms = -1;
    return -1;
}

#endif
