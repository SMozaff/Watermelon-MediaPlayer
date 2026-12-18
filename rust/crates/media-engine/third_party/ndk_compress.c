// Phase 5 experimental native compression shim (Android NDK).
//
// Real transcode path: AMediaExtractor -> AMediaCodec decode -> AMediaCodec encode
// -> AMediaMuxer. No rename/copy/mock output. Conservative scope: MP4 with H.264
// video and optional AAC audio, source dimensions preserved (no scaling), NV12
// byte-buffer handoff between decoder and encoder. Unsupported codec/geometry
// combinations fail with a structured error instead of producing a bad file.
//
// NDK byte-buffer caveat (API <= 35): AMediaCodec_getOutputBuffer's out_size is
// invalid and AMediaCodecBufferInfo.offset is invalid. This code uses info.size
// as the authoritative valid-data length, ignores offset, and derives NV12
// stride/slice geometry from the codec formats before copying.
//
// The library is built against the app's API 24 baseline, but several codec
// introspection APIs were added in API 28. Those symbols are resolved with
// dlsym so the library still loads on API 24; the operation fails closed with
// an unsupported error if they are unavailable.
//
// Host builds compile a stub so the Rust crate remains host-linkable; the stub
// always reports unsupported and never creates output.

#include <dlfcn.h>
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
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaExtractor.h>
#include <media/NdkMediaFormat.h>
#include <media/NdkMediaMuxer.h>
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
#define PCM_ENCODING_PCM16 2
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

// These were added in API 28. They are resolved lazily so the native library
// remains loadable on the app's minSdk 24 baseline.
typedef AMediaFormat *(*GetInputFormatFn)(AMediaCodec *);
typedef media_status_t (*GetNameFn)(AMediaCodec *, char **);
typedef void (*ReleaseNameFn)(AMediaCodec *, char *);

static GetInputFormatFn resolve_get_input_format(void) {
    return (GetInputFormatFn)dlsym(RTLD_DEFAULT, "AMediaCodec_getInputFormat");
}

static GetNameFn resolve_get_name(void) {
    return (GetNameFn)dlsym(RTLD_DEFAULT, "AMediaCodec_getName");
}

static ReleaseNameFn resolve_release_name(void) {
    return (ReleaseNameFn)dlsym(RTLD_DEFAULT, "AMediaCodec_releaseName");
}

typedef struct {
    AMediaCodec *vdec;
    AMediaCodec *venc;
    AMediaCodec *adec;
    AMediaCodec *aenc;
    bool vdec_started;
    bool venc_started;
    bool adec_started;
    bool aenc_started;
} CodecSet;

static int32_t get_i32(AMediaFormat *fmt, const char *key, int32_t fallback) {
    int32_t value = fallback;
    if (fmt && AMediaFormat_getInt32(fmt, key, &value)) return value;
    return fallback;
}

static int64_t get_i64(AMediaFormat *fmt, const char *key, int64_t fallback) {
    int64_t value = fallback;
    if (fmt && AMediaFormat_getInt64(fmt, key, &value)) return value;
    return fallback;
}

static void store_name(char *dst, size_t capacity, const char *value) {
    if (!dst || capacity == 0 || !value) return;
    size_t length = strlen(value);
    if (length >= capacity) length = capacity - 1;
    memcpy(dst, value, length);
    dst[length] = '\0';
}

static void copy_codec_name(
    char *dst, size_t capacity,
    AMediaCodec *codec, GetNameFn get_name, ReleaseNameFn release_name
) {
    if (!codec || !get_name || !release_name) return;
    char *name = NULL;
    if (get_name(codec, &name) != AMEDIA_OK || !name) return;
    store_name(dst, capacity, name);
    release_name(codec, name);
}

// Unknown codec names are reported as software/unknown rather than hardware.
static bool codec_is_software(
    AMediaCodec *codec, GetNameFn get_name, ReleaseNameFn release_name
) {
    if (!codec || !get_name || !release_name) return true;
    char *name = NULL;
    if (get_name(codec, &name) != AMEDIA_OK || !name) return true;
    bool software =
        strncmp(name, "OMX.google.", 11) == 0 ||
        strncmp(name, "OMX.androw.", 11) == 0 ||
        strstr(name, "c2.android.") != NULL ||
        strstr(name, "android.aac") != NULL;
    release_name(codec, name);
    return software;
}

// Returns the number of bytes occupied by one NV12 frame for this format, or 0
// when the format cannot be safely copied at the source geometry.
static size_t nv12_layout(
    AMediaFormat *fmt, int32_t width, int32_t height,
    int32_t *stride_out, int32_t *slice_out
) {
    if (!fmt || !stride_out || !slice_out || width <= 0 || height <= 0 || height % 2 != 0) {
        return 0;
    }
    int32_t stride = get_i32(fmt, "stride", 0);
    int32_t slice = get_i32(fmt, "slice-height", 0);
    // Non-zero crop offsets or a crop rectangle smaller than the source would
    // require a pixel copy this path does not implement.
    if (get_i32(fmt, "crop-left", 0) != 0 || get_i32(fmt, "crop-top", 0) != 0) return 0;
    if (get_i32(fmt, "crop-right", width - 1) < width - 1) return 0;
    if (get_i32(fmt, "crop-bottom", height - 1) < height - 1) return 0;
    if (stride < width || slice < height || slice <= 0 || slice % 2 != 0) return 0;

    size_t y_bytes = (size_t)stride * (size_t)slice;
    size_t uv_bytes = (size_t)stride * (size_t)(slice / 2);
    if (uv_bytes > (size_t)-1 - y_bytes) return 0;
    *stride_out = stride;
    *slice_out = slice;
    return y_bytes + uv_bytes;
}

static int32_t copy_nv12(
    const uint8_t *src, size_t src_cap,
    const uint8_t *dst, size_t dst_cap,
    int32_t width, int32_t height,
    int32_t src_stride, int32_t src_slice,
    int32_t dst_stride, int32_t dst_slice
) {
    if (!src || !dst || width <= 0 || height <= 0 || height % 2 != 0) return -1;
    if (src_stride < width || dst_stride < width || src_slice < height || dst_slice < height) {
        return -1;
    }
    size_t src_y = (size_t)src_stride * (size_t)src_slice;
    size_t dst_y = (size_t)dst_stride * (size_t)dst_slice;
    size_t src_uv = (size_t)src_stride * (size_t)(src_slice / 2);
    size_t dst_uv = (size_t)dst_stride * (size_t)(dst_slice / 2);
    if (src_uv > (size_t)-1 - src_y || dst_uv > (size_t)-1 - dst_y) return -1;
    if (src_cap < src_y + src_uv || dst_cap < dst_y + dst_uv) return -1;

    for (int32_t row = 0; row < height; row++) {
        memcpy((void *)(dst + (size_t)row * (size_t)dst_stride),
               src + (size_t)row * (size_t)src_stride, (size_t)width);
    }
    for (int32_t row = 0; row < height / 2; row++) {
        memcpy((void *)(dst + dst_y + (size_t)row * (size_t)dst_stride),
               src + src_y + (size_t)row * (size_t)src_stride, (size_t)width);
    }
    return 0;
}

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

static void stop_codecs(CodecSet *c) {
    if (c->vdec_started) AMediaCodec_stop(c->vdec);
    if (c->venc_started) AMediaCodec_stop(c->venc);
    if (c->adec_started) AMediaCodec_stop(c->adec);
    if (c->aenc_started) AMediaCodec_stop(c->aenc);
    c->vdec_started = false;
    c->venc_started = false;
    c->adec_started = false;
    c->aenc_started = false;
}

static void delete_codecs(CodecSet *c) {
    if (c->vdec) AMediaCodec_delete(c->vdec);
    if (c->venc) AMediaCodec_delete(c->venc);
    if (c->adec) AMediaCodec_delete(c->adec);
    if (c->aenc) AMediaCodec_delete(c->aenc);
    c->vdec = NULL;
    c->venc = NULL;
    c->adec = NULL;
    c->aenc = NULL;
}

static bool audio_output_is_pcm16(AMediaFormat *fmt, int32_t sample_rate, int32_t channels) {
    const char *mime = NULL;
    if (!fmt || !AMediaFormat_getString(fmt, "mime", &mime) || !mime) return false;
    return strcmp(mime, "audio/raw") == 0 &&
        get_i32(fmt, "sample-rate", -1) == sample_rate &&
        get_i32(fmt, "channel-count", -1) == channels &&
        get_i32(fmt, "pcm-encoding", PCM_ENCODING_PCM16) == PCM_ENCODING_PCM16;
}

static bool output_is_valid(
    const NativeCompressConfig *cfg, bool source_has_audio, int64_t source_duration_us
) {
    struct stat st;
    if (stat(cfg->output_path, &st) != 0 || st.st_size <= 0) return false;
    int fd = open(cfg->output_path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    AMediaExtractor *ex = AMediaExtractor_new();
    if (!ex) {
        close(fd);
        return false;
    }
    bool ok = false;
    if (AMediaExtractor_setDataSourceFd(ex, fd, 0, (off64_t)st.st_size) == AMEDIA_OK) {
        size_t count = AMediaExtractor_getTrackCount(ex);
        bool video = false, audio = false, unknown_track = false;
        bool duplicate_track = false;
        int64_t duration_us = -1;
        for (size_t i = 0; i < count; i++) {
            AMediaFormat *fmt = AMediaExtractor_getTrackFormat(ex, i);
            if (!fmt) {
                unknown_track = true;
                continue;
            }
            const char *mime = NULL;
            if (!AMediaFormat_getString(fmt, "mime", &mime) || !mime) {
                unknown_track = true;
            } else if (strcmp(mime, "video/avc") == 0) {
                duplicate_track = duplicate_track || video;
                video = true;
            } else if (strcmp(mime, "audio/mp4a-latm") == 0) {
                duplicate_track = duplicate_track || audio;
                audio = true;
            } else {
                unknown_track = true;
            }
            int64_t track_duration = get_i64(fmt, "durationUs", -1);
            if (track_duration > duration_us) duration_us = track_duration;
            AMediaFormat_delete(fmt);
        }
        ok = video && !unknown_track && !duplicate_track &&
            (audio == source_has_audio) && duration_us > 0;
        if (ok && source_duration_us > 0) {
            int64_t delta = duration_us > source_duration_us
                ? duration_us - source_duration_us
                : source_duration_us - duration_us;
            ok = delta <= source_duration_us / 10;
        }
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
    if (cfg->input_fd < 0 || !cfg->output_path || cfg->video_bitrate_bps <= 0 ||
        cfg->audio_bitrate_bps <= 0) {
        set_err(out, 1);
        return -1;
    }

    // Required introspection APIs arrived in API 28. Resolve them dynamically
    // so the .so still loads on the minSdk 24 baseline; fail closed if absent.
    GetInputFormatFn get_input_format = resolve_get_input_format();
    GetNameFn get_name = resolve_get_name();
    ReleaseNameFn release_name = resolve_release_name();
    if (!get_input_format) {
        set_err(out, 6);
        return -1;
    }

    CodecSet codecs = {0};
    AMediaExtractor *ex = AMediaExtractor_new();
    if (!ex) {
        set_err(out, 10);
        return -1;
    }
    int64_t input_len = cfg->input_len > 0 ? cfg->input_len : (int64_t)INT32_MAX;
    if (AMediaExtractor_setDataSourceFd(ex, cfg->input_fd, 0, (off64_t)input_len) != AMEDIA_OK) {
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
            duration_us = get_i64(fmt, "durationUs", -1);
        } else if (strncmp(mime, "audio/", 6) == 0 && audio_track < 0) {
            audio_track = (ssize_t)i;
            audio_in = fmt;
            audio_mime = mime;
            if (duration_us < 0) duration_us = get_i64(fmt, "durationUs", -1);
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
    // This pipeline handles exactly one video and at most one audio track.
    for (size_t i = 0; i < track_count; i++) {
        if ((ssize_t)i == video_track || (ssize_t)i == audio_track) continue;
        free_formats(video_in, audio_in);
        AMediaExtractor_delete(ex);
        set_err(out, 6);
        return -1;
    }

    int32_t width = get_i32(video_in, "width", 0);
    int32_t height = get_i32(video_in, "height", 0);
    int32_t frame_rate = get_i32(video_in, "frame-rate", 30);
    if (width <= 0 || height <= 0 || width % 2 != 0 || height % 2 != 0 || duration_us <= 0) {
        free_formats(video_in, audio_in);
        AMediaExtractor_delete(ex);
        set_err(out, 6);
        return -1;
    }
    out->out_width = width;
    out->out_height = height;
    out->duration_ms = duration_us / 1000;

    codecs.vdec = AMediaCodec_createDecoderByType(video_mime);
    codecs.venc = AMediaCodec_createEncoderByType("video/avc");
    AMediaFormat *venc_fmt = NULL, *aenc_fmt = NULL;
    AMediaMuxer *muxer = NULL;
    int out_fd = -1;
    bool mux_started = false;
    ssize_t mux_video = -1, mux_audio = -1;
    int32_t last_percent = -1;
    int32_t enc_stride = 0, enc_slice = 0;
    size_t enc_frame_bytes = 0;
    bool hardware_path = false;

    if (!codecs.vdec || !codecs.venc) {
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
    if (AMediaCodec_configure(codecs.venc, venc_fmt, NULL, NULL, AMEDIACODEC_CONFIGURE_FLAG_ENCODE) != AMEDIA_OK ||
        AMediaCodec_configure(codecs.vdec, video_in, NULL, NULL, 0) != AMEDIA_OK) {
        set_err(out, 6);
        goto fail_before_start;
    }

    if (audio_track >= 0) {
        int32_t sample_rate = get_i32(audio_in, "sample-rate", 44100);
        int32_t channels = get_i32(audio_in, "channel-count", 2);
        if (sample_rate <= 0 || (channels != 1 && channels != 2)) {
            set_err(out, 6);
            goto fail_before_start;
        }
        codecs.adec = AMediaCodec_createDecoderByType("audio/mp4a-latm");
        codecs.aenc = AMediaCodec_createEncoderByType("audio/mp4a-latm");
        if (!codecs.adec || !codecs.aenc) {
            set_err(out, 10);
            goto fail_before_start;
        }
        aenc_fmt = AMediaFormat_new();
        AMediaFormat_setString(aenc_fmt, "mime", "audio/mp4a-latm");
        AMediaFormat_setInt32(aenc_fmt, "sample-rate", sample_rate);
        AMediaFormat_setInt32(aenc_fmt, "channel-count", channels);
        AMediaFormat_setInt32(aenc_fmt, "bitrate", cfg->audio_bitrate_bps);
        AMediaFormat_setInt32(aenc_fmt, "aac-profile", 2);
        if (AMediaCodec_configure(codecs.adec, audio_in, NULL, NULL, 0) != AMEDIA_OK ||
            AMediaCodec_configure(codecs.aenc, aenc_fmt, NULL, NULL, AMEDIACODEC_CONFIGURE_FLAG_ENCODE) != AMEDIA_OK) {
            set_err(out, 6);
            goto fail_before_start;
        }
    }

    if (AMediaCodec_start(codecs.vdec) != AMEDIA_OK) { set_err(out, 10); goto fail_before_start; }
    codecs.vdec_started = true;
    if (AMediaCodec_start(codecs.venc) != AMEDIA_OK) { set_err(out, 10); goto fail_before_start; }
    codecs.venc_started = true;
    if (codecs.adec) {
        if (AMediaCodec_start(codecs.adec) != AMEDIA_OK) { set_err(out, 10); goto fail_before_start; }
        codecs.adec_started = true;
        if (AMediaCodec_start(codecs.aenc) != AMEDIA_OK) { set_err(out, 10); goto fail_before_start; }
        codecs.aenc_started = true;
    }

    {
        // Encoder input layout is only reliably available after configure/start
        // through AMediaCodec_getInputFormat (API 28, resolved dynamically).
        AMediaFormat *enc_in = get_input_format(codecs.venc);
        if (!enc_in ||
            get_i32(enc_in, "color-format", -1) != COLOR_FMT_YUV420_SEMIPLANAR ||
            get_i32(enc_in, "width", -1) != width ||
            get_i32(enc_in, "height", -1) != height) {
            free_formats(enc_in, NULL);
            set_err(out, 6);
            goto fail_running;
        }
        enc_frame_bytes = nv12_layout(enc_in, width, height, &enc_stride, &enc_slice);
        free_formats(enc_in, NULL);
        if (enc_frame_bytes == 0) {
            set_err(out, 6);
            goto fail_running;
        }
        if (codecs.aenc) {
            int32_t sample_rate = get_i32(audio_in, "sample-rate", 44100);
            int32_t channels = get_i32(audio_in, "channel-count", 2);
            AMediaFormat *dec_out = AMediaCodec_getOutputFormat(codecs.adec);
            AMediaFormat *audio_enc_in = get_input_format(codecs.aenc);
            if (!audio_output_is_pcm16(dec_out, sample_rate, channels) ||
                !audio_enc_in ||
                get_i32(audio_enc_in, "sample-rate", -1) != sample_rate ||
                get_i32(audio_enc_in, "channel-count", -1) != channels ||
                get_i32(audio_enc_in, "pcm-encoding", PCM_ENCODING_PCM16) != PCM_ENCODING_PCM16) {
                free_formats(dec_out, audio_enc_in);
                set_err(out, 6);
                goto fail_running;
            }
            free_formats(dec_out, audio_enc_in);
        }
    }

    hardware_path = !codec_is_software(codecs.vdec, get_name, release_name) &&
        !codec_is_software(codecs.venc, get_name, release_name) &&
        (!codecs.adec || !codec_is_software(codecs.adec, get_name, release_name)) &&
        (!codecs.aenc || !codec_is_software(codecs.aenc, get_name, release_name));
    copy_codec_name(out->video_encoder_name, sizeof(out->video_encoder_name),
                    codecs.venc, get_name, release_name);
    if (codecs.aenc) {
        copy_codec_name(out->audio_encoder_name, sizeof(out->audio_encoder_name),
                        codecs.aenc, get_name, release_name);
    }

    // Open without truncation first, verify the opened inode is not the source,
    // then truncate. O_NOFOLLOW prevents a staging symlink race.
    out_fd = open(cfg->output_path, O_CREAT | O_WRONLY | O_CLOEXEC | O_NOFOLLOW, 0600);
    if (out_fd < 0) { set_err(out, 8); goto fail_running; }
    {
        struct stat in_stat, out_stat;
        if (fstat(cfg->input_fd, &in_stat) != 0 || fstat(out_fd, &out_stat) != 0 ||
            (in_stat.st_dev == out_stat.st_dev && in_stat.st_ino == out_stat.st_ino)) {
            set_err(out, 1);
            goto fail_running;
        }
        if (fchmod(out_fd, 0600) != 0 || ftruncate(out_fd, 0) != 0) {
            set_err(out, 8);
            goto fail_running;
        }
    }
    muxer = AMediaMuxer_new(out_fd, AMEDIAMUXER_OUTPUT_FORMAT_MPEG_4);
    if (!muxer) { set_err(out, 8); goto fail_running; }
    if (cfg->rotation_degrees == 90 || cfg->rotation_degrees == 180 || cfg->rotation_degrees == 270) {
        if (AMediaMuxer_setOrientationHint(muxer, cfg->rotation_degrees) != AMEDIA_OK) {
            set_err(out, 6);
            goto fail_running;
        }
    }
    AMediaExtractor_selectTrack(ex, (size_t)video_track);
    if (audio_track >= 0) AMediaExtractor_selectTrack(ex, (size_t)audio_track);

    bool v_in_eos = false, v_dec_eos = false, v_enc_in_eos = false, v_enc_eos = false;
    bool a_in_eos = audio_track < 0, a_dec_eos = audio_track < 0;
    bool a_enc_in_eos = audio_track < 0, a_enc_eos = audio_track < 0;
    bool v_pending = false, a_pending = false;
    ssize_t v_dec_idx = -1, a_dec_idx = -1;
    AMediaCodecBufferInfo v_info, a_info;
    memset(&v_info, 0, sizeof(v_info));
    memset(&a_info, 0, sizeof(a_info));
    ssize_t held_video_idx = -1, held_audio_idx = -1;
    AMediaCodecBufferInfo held_video_info, held_audio_info;
    int64_t last_video_pts_us = -1;
    int32_t iterations = 0;

    while (!(v_enc_eos && a_enc_eos)) {
        if (++iterations > MAX_ITERATIONS) { set_err(out, 9); goto fail_running; }
        if (is_cancelled && is_cancelled(cancel_ctx)) { set_err(out, 13); goto fail_running; }

        // Feed one extractor sample into its decoder.
        ssize_t sample_track = AMediaExtractor_getSampleTrackIndex(ex);
        if (sample_track >= 0) {
            AMediaCodec *target = NULL;
            bool *eos = NULL;
            if (sample_track == video_track) { target = codecs.vdec; eos = &v_in_eos; }
            else if (sample_track == audio_track) { target = codecs.adec; eos = &a_in_eos; }
            if (target && !*eos) {
                ssize_t in_idx = AMediaCodec_dequeueInputBuffer(target, 0);
                if (in_idx >= 0) {
                    size_t cap = 0;
                    uint8_t *buf = AMediaCodec_getInputBuffer(target, (size_t)in_idx, &cap);
                    ssize_t size = buf ? AMediaExtractor_readSampleData(ex, buf, cap) : -1;
                    // getSampleTrackIndex >= 0 means a sample is available; a
                    // negative read here is a real failure, never an EOS.
                    if (size < 0 || (size_t)size > cap) {
                        set_err(out, 7);
                        goto fail_running;
                    }
                    int64_t pts = AMediaExtractor_getSampleTime(ex);
                    uint32_t flags = AMediaExtractor_getSampleFlags(ex);
                    AMediaCodec_queueInputBuffer(target, (size_t)in_idx, 0, (size_t)size,
                                                 (uint64_t)(pts > 0 ? pts : 0), flags);
                    AMediaExtractor_advance(ex);
                }
            } else {
                AMediaExtractor_advance(ex);
            }
        } else {
            if (!v_in_eos) {
                ssize_t in_idx = AMediaCodec_dequeueInputBuffer(codecs.vdec, 0);
                if (in_idx >= 0) {
                    AMediaCodec_queueInputBuffer(codecs.vdec, (size_t)in_idx, 0, 0, 0,
                                                 AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                    v_in_eos = true;
                }
            }
            if (codecs.adec && !a_in_eos) {
                ssize_t in_idx = AMediaCodec_dequeueInputBuffer(codecs.adec, 0);
                if (in_idx >= 0) {
                    AMediaCodec_queueInputBuffer(codecs.adec, (size_t)in_idx, 0, 0, 0,
                                                 AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                    a_in_eos = true;
                }
            }
        }

        // Video decoder -> encoder. Hold a decoded frame until an encoder input
        // buffer is available so no frame is silently dropped.
        if (!v_pending && !v_dec_eos) {
            ssize_t out_idx = AMediaCodec_dequeueOutputBuffer(codecs.vdec, &v_info, 0);
            if (out_idx >= 0) {
                v_pending = true;
                v_dec_idx = out_idx;
            }
        }
        if (v_pending && !v_enc_in_eos) {
            ssize_t enc_in = AMediaCodec_dequeueInputBuffer(codecs.venc, 0);
            if (enc_in >= 0) {
                if ((v_info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) && v_info.size == 0) {
                    AMediaCodec_queueInputBuffer(codecs.venc, (size_t)enc_in, 0, 0, 0,
                                                 AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                    v_enc_in_eos = true;
                } else {
                    AMediaFormat *dec_fmt = AMediaCodec_getOutputFormat(codecs.vdec);
                    int32_t dec_stride = 0, dec_slice = 0;
                    size_t dec_frame_bytes = nv12_layout(dec_fmt, width, height, &dec_stride, &dec_slice);
                    size_t enc_cap = 0, ignored_cap = 0;
                    // The NDK out_size is invalid at/below API 35; info.size is
                    // the authoritative valid-data length. Ignore ignored_cap.
                    uint8_t *dec = AMediaCodec_getOutputBuffer(codecs.vdec, (size_t)v_dec_idx, &ignored_cap);
                    uint8_t *enc = AMediaCodec_getInputBuffer(codecs.venc, (size_t)enc_in, &enc_cap);
                    size_t valid_size = (size_t)v_info.size;
                    if (!dec || !enc || dec_frame_bytes == 0 || valid_size < dec_frame_bytes ||
                        enc_cap < enc_frame_bytes ||
                        copy_nv12(dec, valid_size, enc, enc_cap, width, height,
                                  dec_stride, dec_slice, enc_stride, enc_slice) != 0) {
                        free_formats(dec_fmt, NULL);
                        set_err(out, 6);
                        goto fail_running;
                    }
                    free_formats(dec_fmt, NULL);
                    AMediaCodec_queueInputBuffer(codecs.venc, (size_t)enc_in, 0,
                                                 (size_t)enc_frame_bytes,
                                                 (uint64_t)(v_info.presentationTimeUs > 0
                                                     ? v_info.presentationTimeUs : 0),
                                                 v_info.flags);
                    if (v_info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) v_enc_in_eos = true;
                }
                AMediaCodec_releaseOutputBuffer(codecs.vdec, (size_t)v_dec_idx, false);
                v_pending = false;
                if (v_info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) v_dec_eos = true;
            }
        }
        if (v_dec_eos && !v_pending && !v_enc_in_eos) {
            ssize_t enc_in = AMediaCodec_dequeueInputBuffer(codecs.venc, 0);
            if (enc_in >= 0) {
                AMediaCodec_queueInputBuffer(codecs.venc, (size_t)enc_in, 0, 0, 0,
                                             AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                v_enc_in_eos = true;
            }
        }

        // Audio decoder -> encoder. PCM samples are copied from the start of the
        // decoder buffer because info.offset is unreliable at/below API 35.
        if (!a_pending && !a_dec_eos && codecs.adec) {
            ssize_t out_idx = AMediaCodec_dequeueOutputBuffer(codecs.adec, &a_info, 0);
            if (out_idx >= 0) {
                a_pending = true;
                a_dec_idx = out_idx;
            }
        }
        if (a_pending && codecs.aenc && !a_enc_in_eos) {
            ssize_t enc_in = AMediaCodec_dequeueInputBuffer(codecs.aenc, 0);
            if (enc_in >= 0) {
                if ((a_info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) && a_info.size == 0) {
                    AMediaCodec_queueInputBuffer(codecs.aenc, (size_t)enc_in, 0, 0, 0,
                                                 AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                    a_enc_in_eos = true;
                } else {
                    size_t enc_cap = 0, ignored_cap = 0;
                    uint8_t *dec = AMediaCodec_getOutputBuffer(codecs.adec, (size_t)a_dec_idx, &ignored_cap);
                    uint8_t *enc = AMediaCodec_getInputBuffer(codecs.aenc, (size_t)enc_in, &enc_cap);
                    size_t used = (size_t)a_info.size;
                    if (!dec || !enc || used == 0 || used > enc_cap || used > (size_t)INT32_MAX) {
                        set_err(out, 6);
                        goto fail_running;
                    }
                    memcpy(enc, dec, used);
                    AMediaCodec_queueInputBuffer(codecs.aenc, (size_t)enc_in, 0, used,
                                                 (uint64_t)(a_info.presentationTimeUs > 0
                                                     ? a_info.presentationTimeUs : 0),
                                                 a_info.flags);
                    if (a_info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) a_enc_in_eos = true;
                }
                AMediaCodec_releaseOutputBuffer(codecs.adec, (size_t)a_dec_idx, false);
                a_pending = false;
                if (a_info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) a_dec_eos = true;
            }
        }
        if (codecs.aenc && a_dec_eos && !a_pending && !a_enc_in_eos) {
            ssize_t enc_in = AMediaCodec_dequeueInputBuffer(codecs.aenc, 0);
            if (enc_in >= 0) {
                AMediaCodec_queueInputBuffer(codecs.aenc, (size_t)enc_in, 0, 0, 0,
                                             AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                a_enc_in_eos = true;
            }
        }

        // Encoder outputs -> muxer. Format-change events add tracks; the muxer
        // starts only once all required tracks exist.
        int64_t timeout = mux_started ? 2000 : 0;
        if (!v_enc_eos) {
            AMediaCodecBufferInfo out_info;
            ssize_t out_idx;
            if (held_video_idx >= 0) {
                out_idx = held_video_idx;
                out_info = held_video_info;
            } else {
                out_idx = AMediaCodec_dequeueOutputBuffer(codecs.venc, &out_info, timeout);
            }
            if (out_idx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
                AMediaFormat *fmt = AMediaCodec_getOutputFormat(codecs.venc);
                if (!fmt || add_track(muxer, fmt, &mux_video, &mux_started,
                                      audio_track >= 0 ? mux_audio : 0) != 0) {
                    free_formats(fmt, NULL);
                    set_err(out, 8);
                    goto fail_running;
                }
                free_formats(fmt, NULL);
            } else if (out_idx >= 0) {
                size_t ignored_cap = 0;
                uint8_t *buf = AMediaCodec_getOutputBuffer(codecs.venc, (size_t)out_idx, &ignored_cap);
                if (!buf && out_info.size > 0) {
                    AMediaCodec_releaseOutputBuffer(codecs.venc, (size_t)out_idx, false);
                    set_err(out, 7);
                    goto fail_running;
                }
                if (out_info.size > 0 && !(out_info.flags & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG) && !mux_started) {
                    held_video_idx = out_idx;
                    held_video_info = out_info;
                } else {
                    held_video_idx = -1;
                if (buf && out_info.size > 0 && !(out_info.flags & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG) && mux_started && mux_video >= 0) {
                    if (AMediaMuxer_writeSampleData(muxer, (size_t)mux_video, buf, &out_info) != AMEDIA_OK) {
                        AMediaCodec_releaseOutputBuffer(codecs.venc, (size_t)out_idx, false);
                        set_err(out, 8);
                        goto fail_running;
                    }
                    last_video_pts_us = out_info.presentationTimeUs;
                }
                AMediaCodec_releaseOutputBuffer(codecs.venc, (size_t)out_idx, false);
                if (out_info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) v_enc_eos = true;
                }
            }
        }
        if (codecs.aenc && !a_enc_eos) {
            AMediaCodecBufferInfo out_info;
            ssize_t out_idx;
            if (held_audio_idx >= 0) {
                out_idx = held_audio_idx;
                out_info = held_audio_info;
            } else {
                out_idx = AMediaCodec_dequeueOutputBuffer(codecs.aenc, &out_info, timeout);
            }
            if (out_idx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
                AMediaFormat *fmt = AMediaCodec_getOutputFormat(codecs.aenc);
                if (!fmt || add_track(muxer, fmt, &mux_audio, &mux_started, mux_video) != 0) {
                    free_formats(fmt, NULL);
                    set_err(out, 8);
                    goto fail_running;
                }
                free_formats(fmt, NULL);
            } else if (out_idx >= 0) {
                size_t ignored_cap = 0;
                uint8_t *buf = AMediaCodec_getOutputBuffer(codecs.aenc, (size_t)out_idx, &ignored_cap);
                if (!buf && out_info.size > 0) {
                    AMediaCodec_releaseOutputBuffer(codecs.aenc, (size_t)out_idx, false);
                    set_err(out, 7);
                    goto fail_running;
                }
                if (out_info.size > 0 && !(out_info.flags & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG) && !mux_started) {
                    held_audio_idx = out_idx;
                    held_audio_info = out_info;
                } else {
                    held_audio_idx = -1;
                if (buf && out_info.size > 0 && !(out_info.flags & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG) && mux_started && mux_audio >= 0) {
                    if (AMediaMuxer_writeSampleData(muxer, (size_t)mux_audio, buf, &out_info) != AMEDIA_OK) {
                        AMediaCodec_releaseOutputBuffer(codecs.aenc, (size_t)out_idx, false);
                        set_err(out, 8);
                        goto fail_running;
                    }
                }
                AMediaCodec_releaseOutputBuffer(codecs.aenc, (size_t)out_idx, false);
                if (out_info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) a_enc_eos = true;
                }
            }
        }

        if (!mux_started && mux_video >= 0 && (audio_track < 0 || mux_audio >= 0)) {
            if (AMediaMuxer_start(muxer) != AMEDIA_OK) { set_err(out, 8); goto fail_running; }
            mux_started = true;
        }
        if (duration_us > 0 && last_video_pts_us > 0) {
            double fraction = (double)last_video_pts_us / (double)duration_us;
            int64_t scaled = (int64_t)(fraction * 100.0);
            int32_t percent = (int32_t)scaled;
            if (percent < 0) percent = 0;
            if (percent > 100) percent = 100;
            if (percent >= last_percent + 2) {
                last_percent = percent;
                publish_progress(report_progress, progress_ctx, percent);
            }
        }
    }

    if (mux_started) AMediaMuxer_stop(muxer);
    stop_codecs(&codecs);
    delete_codecs(&codecs);
    AMediaMuxer_delete(muxer);
    close(out_fd);
    free_formats(video_in, audio_in);
    AMediaExtractor_delete(ex);

    struct stat st;
    if (stat(cfg->output_path, &st) != 0 || st.st_size <= 0) {
        set_err(out, 8);
        return -1;
    }
    if (!output_is_valid(cfg, audio_track >= 0, duration_us)) {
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
    if (muxer && mux_started) AMediaMuxer_stop(muxer);
    stop_codecs(&codecs);
    delete_codecs(&codecs);
    if (muxer) AMediaMuxer_delete(muxer);
    if (out_fd >= 0) close(out_fd);
    // The manager owns staging cleanup. Never unlink a caller-supplied path
    // here: it may alias the source or have changed since it was opened.
    goto cleanup;

fail_before_start:
    stop_codecs(&codecs);
    delete_codecs(&codecs);

cleanup:
    free_formats(venc_fmt, aenc_fmt);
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
