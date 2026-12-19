/*
 * Phase 7 experimental native playback shim.
 *
 * Android: AMediaExtractor + AMediaCodec.
 *  - Video decoded to ANativeWindow (hardware path when available).
 *  - Audio decoded to PCM16 chunks pulled by Kotlin AudioTrack adapter.
 *
 * Host: stubs returning UNSUPPORTED so crate links for host tests.
 */
#include <stdint.h>
#include <string.h>
#include <stdlib.h>
#include <stdio.h>
#include <stdatomic.h>
#include <pthread.h>
#include <unistd.h>
#include <errno.h>
#include <sys/stat.h>

#if defined(__ANDROID__)
#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <media/NdkMediaExtractor.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>
#include <dlfcn.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "WmPlayback", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "WmPlayback", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "WmPlayback", __VA_ARGS__)
#else
#define LOGI(...) ((void)0)
#define LOGW(...) ((void)0)
#define LOGE(...) ((void)0)
#endif

typedef struct {
    int32_t state;
    int32_t error_code;
    int64_t position_ms;
    int64_t duration_ms;
    int64_t buffered_ms;
    int32_t has_video;
    int32_t has_audio;
    int32_t width;
    int32_t height;
    int32_t rotation_degrees;
    int32_t sample_rate;
    int32_t channel_count;
    int32_t audio_tracks;
    int32_t selected_audio_track;
    int32_t ended;
    char video_codec[64];
    char audio_codec[64];
    char message[256];
} WmPlaybackSnapshot;

enum { WM_PB_IDLE=0, WM_PB_PREPARING=1, WM_PB_READY=2, WM_PB_PLAYING=3, WM_PB_PAUSED=4, WM_PB_BUFFERING=5, WM_PB_ENDED=6, WM_PB_ERROR=7, WM_PB_RELEASED=8 };
enum { WM_ERR_NONE=0, WM_ERR_INVALID=1, WM_ERR_UNSUPPORTED=2, WM_ERR_SOURCE=3, WM_ERR_CODEC=4, WM_ERR_AUDIO=5, WM_ERR_STATE=6, WM_ERR_INTERNAL=7 };

static void set_msg(char out[256], const char* msg) { if(!out) return; if(!msg){out[0]=0; return;} snprintf(out,256,"%s",msg); }

#if !defined(__ANDROID__)

typedef struct WmPlaybackSession { int dummy; } WmPlaybackSession;
WmPlaybackSession* wm_playback_create(void) { return (WmPlaybackSession*)calloc(1,sizeof(WmPlaybackSession)); }
int wm_playback_prepare_fd(WmPlaybackSession* s, int fd, int64_t offset, int64_t length) { (void)s;(void)fd;(void)offset;(void)length; return WM_ERR_UNSUPPORTED; }
int wm_playback_prepare_path(WmPlaybackSession* s, const char* path) { (void)s;(void)path; return WM_ERR_UNSUPPORTED; }
int wm_playback_attach_surface(WmPlaybackSession* s, void* window) { (void)s;(void)window; return WM_ERR_UNSUPPORTED; }
int wm_playback_detach_surface(WmPlaybackSession* s) { (void)s; return WM_ERR_UNSUPPORTED; }
int wm_playback_play(WmPlaybackSession* s) { (void)s; return WM_ERR_UNSUPPORTED; }
int wm_playback_pause(WmPlaybackSession* s) { (void)s; return WM_ERR_UNSUPPORTED; }
int wm_playback_seek(WmPlaybackSession* s, int64_t position_ms) { (void)s;(void)position_ms; return WM_ERR_UNSUPPORTED; }
int wm_playback_set_speed(WmPlaybackSession* s, float speed) { (void)s;(void)speed; return WM_ERR_UNSUPPORTED; }
int wm_playback_select_audio_track(WmPlaybackSession* s, int index) { (void)s;(void)index; return WM_ERR_UNSUPPORTED; }
int wm_playback_get_snapshot(WmPlaybackSession* s, WmPlaybackSnapshot* out) { if(out) memset(out,0,sizeof(*out)); (void)s; return WM_ERR_UNSUPPORTED; }
int wm_playback_read_audio(WmPlaybackSession* s, uint8_t* out, int32_t cap, int64_t* pts_us) { (void)s;(void)out;(void)cap; if(pts_us)*pts_us=-1; return 0; }
int wm_playback_release(WmPlaybackSession* s) { free(s); return WM_ERR_NONE; }

#else

typedef struct { uint8_t* data; int32_t size; int64_t pts_us; } PcmChunk;

typedef struct WmPlaybackSession {
    pthread_mutex_t mu;
    pthread_t thread;
    int thread_started;
    atomic_int stop;
    atomic_int released;
    atomic_int state;
    atomic_int play_requested;
    atomic_int seek_requested;
    atomic_long seek_target_ms;
    atomic_int speed_milli;
    atomic_long position_ms;
    atomic_long duration_ms;
    atomic_int ended;
    atomic_int error_code;
    char error_msg[256];

    int fd; int64_t offset; int64_t length;
    char path[1024];

    AMediaExtractor* ex;
    AMediaCodec* vcodec;
    AMediaCodec* acodec;
    ANativeWindow* window;
    int vtrack;
    int atrack;
    int has_video;
    int has_audio;
    int width;
    int height;
    int rotation;
    int audio_track_count;
    int subtitle_track_count;
    int selected_audio_track;
    int sample_rate;
    int channel_count;
    char vcodec_name[64];
    char acodec_name[64];

    pthread_mutex_t audio_mu;
    pthread_cond_t audio_cond;
    PcmChunk* chunks;
    size_t chunk_head, chunk_tail, chunk_count, chunk_cap;
} WmPlaybackSession;

static int64_t now_us(void){ struct timespec ts; clock_gettime(CLOCK_MONOTONIC,&ts); return (int64_t)ts.tv_sec*1000000LL + ts.tv_nsec/1000; }

static void set_error(WmPlaybackSession* s,int code,const char* msg){ atomic_store(&s->error_code,code); pthread_mutex_lock(&s->mu); set_msg(s->error_msg,msg); atomic_store(&s->state,WM_PB_ERROR); pthread_mutex_unlock(&s->mu); LOGE("err %d: %s",code,msg?msg:""); }

static void drop_audio_queue(WmPlaybackSession* s){
    pthread_mutex_lock(&s->audio_mu);
    for(size_t i=0;i<s->chunk_count;i++){ size_t idx=(s->chunk_head+i)%s->chunk_cap; free(s->chunks[idx].data); s->chunks[idx].data=NULL; s->chunks[idx].size=0; }
    s->chunk_head=s->chunk_tail=s->chunk_count=0;
    pthread_mutex_unlock(&s->audio_mu);
}
static void audio_push(WmPlaybackSession* s,const uint8_t* data,int32_t size,int64_t pts_us){
    pthread_mutex_lock(&s->audio_mu);
    if(s->chunk_count==s->chunk_cap){ /* drop oldest */ PcmChunk* old=&s->chunks[s->chunk_head]; free(old->data); old->data=NULL; s->chunk_head=(s->chunk_head+1)%s->chunk_cap; s->chunk_count--; }
    PcmChunk* c=&s->chunks[s->chunk_tail]; c->data=(uint8_t*)malloc((size_t)size);
    if(c->data){ memcpy(c->data,data,(size_t)size); c->size=size; c->pts_us=pts_us; s->chunk_tail=(s->chunk_tail+1)%s->chunk_cap; s->chunk_count++; }
    pthread_cond_signal(&s->audio_cond);
    pthread_mutex_unlock(&s->audio_mu);
}

static const char* mime_for_track(AMediaExtractor* ex, size_t idx){ AMediaFormat* f=AMediaExtractor_getTrackFormat(ex,idx); if(!f) return NULL; const char* mime=NULL; AMediaFormat_getString(f,AMEDIAFORMAT_KEY_MIME,&mime); static __thread char buf[128]; if(mime){ snprintf(buf,sizeof(buf),"%s",mime); AMediaFormat_delete(f); return buf;} AMediaFormat_delete(f); return NULL; }

static int configure_codec(AMediaCodec** codecOut, AMediaExtractor* ex, int track, ANativeWindow* window, char nameOut[64]){
    AMediaFormat* fmt = AMediaExtractor_getTrackFormat(ex,(size_t)track);
    if(!fmt) return WM_ERR_SOURCE;
    const char* mime=NULL; AMediaFormat_getString(fmt,AMEDIAFORMAT_KEY_MIME,&mime);
    if(!mime){ AMediaFormat_delete(fmt); return WM_ERR_UNSUPPORTED; }
    AMediaCodec* codec = AMediaCodec_createDecoderByType(mime);
    if(!codec){ AMediaFormat_delete(fmt); return WM_ERR_CODEC; }
    media_status_t st = AMediaCodec_configure(codec, fmt, window, NULL, 0);
    if(st != AMEDIA_OK){ LOGE("configure failed %d for %s", (int)st, mime); AMediaCodec_delete(codec); AMediaFormat_delete(fmt); return WM_ERR_CODEC; }
    if(AMediaCodec_start(codec) != AMEDIA_OK){ AMediaCodec_delete(codec); AMediaFormat_delete(fmt); return WM_ERR_CODEC; }
    if(nameOut){ snprintf(nameOut,64,"%s",mime); }
    AMediaFormat_delete(fmt);
    *codecOut = codec;
    return WM_ERR_NONE;
}

static void release_codecs_locked(WmPlaybackSession* s){
    if(s->vcodec){ AMediaCodec_stop(s->vcodec); AMediaCodec_delete(s->vcodec); s->vcodec=NULL; }
    if(s->acodec){ AMediaCodec_stop(s->acodec); AMediaCodec_delete(s->acodec); s->acodec=NULL; }
}
static void release_extractor_locked(WmPlaybackSession* s){ if(s->ex){ AMediaExtractor_delete(s->ex); s->ex=NULL; } }

static int do_prepare_locked(WmPlaybackSession* s){
    AMediaExtractor* ex = AMediaExtractor_new();
    if(!ex) return WM_ERR_INTERNAL;
    media_status_t st;
    if(s->fd >= 0){
        st = AMediaExtractor_setDataSourceFd(ex, s->fd, s->offset, s->length);
    } else {
        st = AMediaExtractor_setDataSource(ex, s->path);
    }
    if(st != AMEDIA_OK){ AMediaExtractor_delete(ex); LOGE("setDataSource failed %d", (int)st); return WM_ERR_SOURCE; }
    s->ex = ex;
    size_t n = AMediaExtractor_getTrackCount(ex);
    s->vtrack = -1; s->atrack = -1; s->audio_track_count=0; s->subtitle_track_count=0;
    for(size_t i=0;i<n;i++){
        AMediaFormat* fmt = AMediaExtractor_getTrackFormat(ex,i);
        const char* mime=NULL; if(fmt) AMediaFormat_getString(fmt,AMEDIAFORMAT_KEY_MIME,&mime);
        if(mime && strncmp(mime,"video/",6)==0 && s->vtrack < 0){
            s->vtrack = (int)i; s->has_video=1;
            int64_t dur=0; AMediaFormat_getInt64(fmt,AMEDIAFORMAT_KEY_DURATION,&dur); if(dur>0) atomic_store(&s->duration_ms, dur/1000);
            int32_t w=0,h=0,rot=0; AMediaFormat_getInt32(fmt,AMEDIAFORMAT_KEY_WIDTH,&w); AMediaFormat_getInt32(fmt,AMEDIAFORMAT_KEY_HEIGHT,&h); AMediaFormat_getInt32(fmt,"rotation-degrees",&rot);
            s->width=w; s->height=h; s->rotation=rot;
        } else if(mime && strncmp(mime,"audio/",6)==0){
            if(s->atrack < 0){ s->atrack=(int)i; s->has_audio=1; s->selected_audio_track=s->audio_track_count;
                int32_t sr=0,ch=0; AMediaFormat_getInt32(fmt,AMEDIAFORMAT_KEY_SAMPLE_RATE,&sr); AMediaFormat_getInt32(fmt,AMEDIAFORMAT_KEY_CHANNEL_COUNT,&ch);
                s->sample_rate=sr; s->channel_count=ch;
                int64_t dur=0; AMediaFormat_getInt64(fmt,AMEDIAFORMAT_KEY_DURATION,&dur); if(dur>0 && atomic_load(&s->duration_ms)<=0) atomic_store(&s->duration_ms, dur/1000);
            }
            s->audio_track_count++;
        } else if(mime && (strncmp(mime,"text/",5)==0 || strstr(mime,"subtitle")!=NULL || strstr(mime,"subrip")!=NULL)) {
            s->subtitle_track_count++;
        }
        if(fmt) AMediaFormat_delete(fmt);
    }
    if(s->vtrack < 0 && s->atrack < 0) return WM_ERR_UNSUPPORTED;
    if(s->vtrack >= 0) AMediaExtractor_selectTrack(ex,(size_t)s->vtrack);
    if(s->atrack >= 0) AMediaExtractor_selectTrack(ex,(size_t)s->atrack);

    if(s->has_audio){
        int rc = configure_codec(&s->acodec, ex, s->atrack, NULL, s->acodec_name);
        if(rc != WM_ERR_NONE){ LOGW("audio codec configure failed %d; continuing without audio", rc); s->has_audio=0; s->acodec=NULL; }
    }
    if(s->has_video && s->window){
        int rc = configure_codec(&s->vcodec, ex, s->vtrack, s->window, s->vcodec_name);
        if(rc != WM_ERR_NONE){ LOGW("video codec configure failed %d", rc); release_codecs_locked(s); release_extractor_locked(s); return rc; }
    } else if(s->has_video) {
        /* video will be configured when surface attached */
        snprintf(s->vcodec_name,sizeof(s->vcodec_name),"pending");
    }
    return WM_ERR_NONE;
}

static void* playback_thread(void* arg){
    WmPlaybackSession* s = (WmPlaybackSession*)arg;
    pthread_mutex_lock(&s->mu);
    atomic_store(&s->state, WM_PB_PREPARING);
    int prc = do_prepare_locked(s);
    if(prc != WM_ERR_NONE){
        pthread_mutex_unlock(&s->mu);
        set_error(s, prc, "prepare failed");
        return NULL;
    }
    atomic_store(&s->state, WM_PB_READY);
    pthread_mutex_unlock(&s->mu);

    int vEosSent=0, vEosSeen=0, aEosSent=0, aEosSeen=0;
    int64_t last_v_pts_us = -1;
    while(!atomic_load(&s->stop) && !atomic_load(&s->released)){
        if(atomic_load(&s->seek_requested)){
            int64_t target = atomic_load(&s->seek_target_ms) * 1000LL;
            pthread_mutex_lock(&s->mu);
            if(s->ex) AMediaExtractor_seekTo(s->ex, target, AMEDIAEXTRACTOR_SEEK_CLOSEST_SYNC);
            if(s->vcodec){ AMediaCodec_flush(s->vcodec); }
            if(s->acodec){ AMediaCodec_flush(s->acodec); }
            vEosSent=vEosSeen=aEosSent=aEosSeen=0;
            drop_audio_queue(s);
            atomic_store(&s->seek_requested,0);
            atomic_store(&s->ended,0);
            atomic_store(&s->position_ms, target/1000);
            pthread_mutex_unlock(&s->mu);
        }

        int playing = atomic_load(&s->play_requested) && !atomic_load(&s->ended);
        if(!playing){ usleep(10000); continue; }
        atomic_store(&s->state, WM_PB_PLAYING);

        /* feed extractor -> codecs */
        pthread_mutex_lock(&s->mu);
        AMediaExtractor* ex = s->ex; AMediaCodec* vcodec=s->vcodec; AMediaCodec* acodec=s->acodec;
        int vtrack=s->vtrack, atrack=s->atrack;
        pthread_mutex_unlock(&s->mu);
        if(!ex) break;

        int didWork = 0;
        if(!vEosSent || !aEosSent){
            size_t idx = AMediaExtractor_getSampleTrackIndex(ex);
            if((ssize_t)idx < 0){ /* EOS */
                if(vcodec && !vEosSent){ ssize_t ib = AMediaCodec_dequeueInputBuffer(vcodec, 5000); if(ib>=0){ AMediaCodec_queueInputBuffer(vcodec,(size_t)ib,0,0,0,AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM); vEosSent=1; didWork=1; } }
                if(acodec && !aEosSent){ ssize_t ib = AMediaCodec_dequeueInputBuffer(acodec, 5000); if(ib>=0){ AMediaCodec_queueInputBuffer(acodec,(size_t)ib,0,0,0,AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM); aEosSent=1; didWork=1; } }
                if(!vcodec) vEosSent=vEosSeen=1;
                if(!acodec) aEosSent=aEosSeen=1;
            } else {
                AMediaCodec* targetCodec = NULL;
                if((int)idx == atrack) targetCodec = acodec;
                else if((int)idx == vtrack) targetCodec = vcodec;
                if(targetCodec){
                    ssize_t ib = AMediaCodec_dequeueInputBuffer(targetCodec, 5000);
                    if(ib >= 0){
                        size_t bufSize=0; uint8_t* buf = AMediaCodec_getInputBuffer(targetCodec,(size_t)ib,&bufSize);
                        ssize_t sampleSize = AMediaExtractor_readSampleData(ex, buf, bufSize);
                        if(sampleSize < 0){
                            AMediaCodec_queueInputBuffer(targetCodec,(size_t)ib,0,0,0,AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                            if(targetCodec==vcodec) vEosSent=1; if(targetCodec==acodec) aEosSent=1;
                        } else {
                            int64_t pts = AMediaExtractor_getSampleTime(ex);
                            AMediaCodec_queueInputBuffer(targetCodec,(size_t)ib,0,(size_t)sampleSize,(uint64_t)pts,0);
                            AMediaExtractor_advance(ex);
                        }
                        didWork=1;
                    }
                } else {
                    AMediaExtractor_advance(ex); didWork=1;
                }
            }
        }

        /* drain audio */
        if(acodec && !aEosSeen){
            AMediaCodecBufferInfo info; ssize_t ob = AMediaCodec_dequeueOutputBuffer(acodec, &info, 2000);
            if(ob >= 0){
                if(info.size > 0 && (info.flags & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG) == 0){
                    size_t outSize=0; uint8_t* out = AMediaCodec_getOutputBuffer(acodec,(size_t)ob,&outSize);
                    if(out && info.size <= (int32_t)outSize){ audio_push(s, out+info.offset, info.size, info.presentationTimeUs); }
                    if(!s->has_video) atomic_store(&s->position_ms, info.presentationTimeUs/1000);
                }
                AMediaCodec_releaseOutputBuffer(acodec,(size_t)ob,false);
                if(info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) aEosSeen=1;
                didWork=1;
            } else if(ob == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED){ didWork=1; }
        } else if(!acodec) { aEosSeen=1; }

        /* drain video */
        if(vcodec && !vEosSeen){
            AMediaCodecBufferInfo info; ssize_t ob = AMediaCodec_dequeueOutputBuffer(vcodec, &info, 2000);
            if(ob >= 0){
                int render = (info.size > 0) && s->window != NULL;
                if(render){
                    /* simple AV sync against audio clock / wall clock */
                    int64_t now = now_us();
                    if(last_v_pts_us < 0) last_v_pts_us = info.presentationTimeUs;
                    int64_t delay_us = info.presentationTimeUs - atomic_load(&s->position_ms)*1000LL;
                    if(s->has_audio){ /* audio drives clock; delay relative to audio */ 
                        delay_us = info.presentationTimeUs - atomic_load(&s->position_ms)*1000LL;
                    } else {
                        delay_us = info.presentationTimeUs - last_v_pts_us;
                    }
                    if(delay_us > 0 && delay_us < 1000000) usleep((useconds_t)delay_us);
                    atomic_store(&s->position_ms, info.presentationTimeUs/1000);
                }
                AMediaCodec_releaseOutputBuffer(vcodec,(size_t)ob, render);
                if(info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) vEosSeen=1;
                last_v_pts_us = info.presentationTimeUs;
                didWork=1;
            } else if(ob == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED){
                AMediaFormat* of = AMediaCodec_getOutputFormat(vcodec);
                if(of){ int32_t w=0,h=0; AMediaFormat_getInt32(of,AMEDIAFORMAT_KEY_WIDTH,&w); AMediaFormat_getInt32(of,AMEDIAFORMAT_KEY_HEIGHT,&h); if(w>0)s->width=w; if(h>0)s->height=h; AMediaFormat_delete(of); }
                didWork=1;
            }
        } else if(!vcodec) { vEosSeen=1; }

        if(vEosSeen && aEosSeen){ atomic_store(&s->ended,1); atomic_store(&s->play_requested,0); atomic_store(&s->state, WM_PB_ENDED); }
        if(!didWork) usleep(5000);
    }
    return NULL;
}

WmPlaybackSession* wm_playback_create(void){
    WmPlaybackSession* s = (WmPlaybackSession*)calloc(1,sizeof(WmPlaybackSession));
    if(!s) return NULL;
    pthread_mutex_init(&s->mu,NULL);
    pthread_mutex_init(&s->audio_mu,NULL);
    pthread_cond_init(&s->audio_cond,NULL);
    s->fd = -1; s->offset=0; s->length=INT64_MAX; s->vtrack=-1; s->atrack=-1; s->selected_audio_track=-1;
    atomic_store(&s->speed_milli,1000); atomic_store(&s->state, WM_PB_IDLE);
    s->chunk_cap = 64; s->chunks = (PcmChunk*)calloc(s->chunk_cap, sizeof(PcmChunk));
    return s;
}

int wm_playback_prepare_fd(WmPlaybackSession* s, int fd, int64_t offset, int64_t length){
    if(!s) return WM_ERR_INVALID;
    pthread_mutex_lock(&s->mu);
    s->fd = dup(fd); s->offset=offset; s->length=length; s->path[0]=0;
    pthread_mutex_unlock(&s->mu);
    if(s->thread_started) return WM_ERR_STATE;
    s->thread_started = 1;
    if(pthread_create(&s->thread,NULL,playback_thread,s)!=0){ s->thread_started=0; return WM_ERR_INTERNAL; }
    return WM_ERR_NONE;
}
int wm_playback_prepare_path(WmPlaybackSession* s, const char* path){
    if(!s||!path) return WM_ERR_INVALID;
    pthread_mutex_lock(&s->mu); s->fd=-1; snprintf(s->path,sizeof(s->path),"%s",path); pthread_mutex_unlock(&s->mu);
    if(s->thread_started) return WM_ERR_STATE;
    s->thread_started=1; if(pthread_create(&s->thread,NULL,playback_thread,s)!=0){ s->thread_started=0; return WM_ERR_INTERNAL; } return WM_ERR_NONE;
}
int wm_playback_attach_surface(WmPlaybackSession* s, void* window){
    if(!s) return WM_ERR_INVALID;
    pthread_mutex_lock(&s->mu);
    if(s->window) { /* detach old */ ANativeWindow_release(s->window); s->window=NULL; }
    if(window){ s->window = (ANativeWindow*)window; /* caller must have acquired; we keep reference */ ANativeWindow_acquire(s->window); }
    /* if video codec not configured yet and we have track, configure */
    if(s->window && s->ex && s->has_video && !s->vcodec && s->vtrack>=0){
        int rc = configure_codec(&s->vcodec, s->ex, s->vtrack, s->window, s->vcodec_name);
        if(rc!=WM_ERR_NONE) LOGW("video configure on attach failed %d", rc);
    }
    pthread_mutex_unlock(&s->mu);
    return WM_ERR_NONE;
}
int wm_playback_detach_surface(WmPlaybackSession* s){
    if(!s) return WM_ERR_INVALID; pthread_mutex_lock(&s->mu);
    if(s->window){ ANativeWindow_release(s->window); s->window=NULL; }
    pthread_mutex_unlock(&s->mu); return WM_ERR_NONE;
}
int wm_playback_play(WmPlaybackSession* s){ if(!s) return WM_ERR_INVALID; atomic_store(&s->play_requested,1); if(atomic_load(&s->state)==WM_PB_READY||atomic_load(&s->state)==WM_PB_PAUSED||atomic_load(&s->state)==WM_PB_ENDED) atomic_store(&s->state,WM_PB_PLAYING); return WM_ERR_NONE; }
int wm_playback_pause(WmPlaybackSession* s){ if(!s) return WM_ERR_INVALID; atomic_store(&s->play_requested,0); if(atomic_load(&s->state)==WM_PB_PLAYING) atomic_store(&s->state,WM_PB_PAUSED); return WM_ERR_NONE; }
int wm_playback_seek(WmPlaybackSession* s, int64_t position_ms){ if(!s) return WM_ERR_INVALID; atomic_store(&s->seek_target_ms, position_ms); atomic_store(&s->seek_requested,1); return WM_ERR_NONE; }
int wm_playback_set_speed(WmPlaybackSession* s, float speed){ if(!s) return WM_ERR_INVALID; if(speed < 0.25f || speed > 8.0f) return WM_ERR_INVALID; atomic_store(&s->speed_milli,(int)(speed*1000)); return WM_ERR_NONE; }
int wm_playback_select_audio_track(WmPlaybackSession* s, int index){ (void)s;(void)index; return WM_ERR_UNSUPPORTED; }
int wm_playback_get_snapshot(WmPlaybackSession* s, WmPlaybackSnapshot* out){
    if(!s||!out) return WM_ERR_INVALID; memset(out,0,sizeof(*out));
    pthread_mutex_lock(&s->mu);
    out->state=atomic_load(&s->state); out->error_code=atomic_load(&s->error_code);
    out->position_ms=atomic_load(&s->position_ms); out->duration_ms=atomic_load(&s->duration_ms);
    out->buffered_ms=out->position_ms; out->has_video=s->has_video; out->has_audio=s->has_audio;
    out->width=s->width; out->height=s->height; out->rotation_degrees=s->rotation;
    out->sample_rate=s->sample_rate; out->channel_count=s->channel_count;
    out->audio_tracks=s->audio_track_count; out->selected_audio_track=s->selected_audio_track;
    out->ended=atomic_load(&s->ended);
    snprintf(out->video_codec,sizeof(out->video_codec),"%s",s->vcodec_name);
    snprintf(out->audio_codec,sizeof(out->audio_codec),"%s",s->acodec_name);
    snprintf(out->message,sizeof(out->message),"%s",s->error_msg);
    pthread_mutex_unlock(&s->mu);
    return WM_ERR_NONE;
}
int wm_playback_read_audio(WmPlaybackSession* s, uint8_t* out, int32_t cap, int64_t* pts_us){
    if(!s||!out||cap<=0) return 0;
    pthread_mutex_lock(&s->audio_mu);
    if(s->chunk_count==0){ pthread_mutex_unlock(&s->audio_mu); if(pts_us)*pts_us=-1; return 0; }
    PcmChunk* c=&s->chunks[s->chunk_head];
    int32_t n = c->size < cap ? c->size : cap;
    memcpy(out, c->data, (size_t)n);
    if(pts_us) *pts_us = c->pts_us;
    if(n >= c->size){ free(c->data); c->data=NULL; c->size=0; s->chunk_head=(s->chunk_head+1)%s->chunk_cap; s->chunk_count--; }
    else { memmove(c->data, c->data+n, (size_t)(c->size-n)); c->size -= n; }
    pthread_mutex_unlock(&s->audio_mu);
    return n;
}
int wm_playback_release(WmPlaybackSession* s){
    if(!s) return WM_ERR_NONE;
    atomic_store(&s->released,1); atomic_store(&s->stop,1); atomic_store(&s->play_requested,0);
    if(s->thread_started){ pthread_join(s->thread,NULL); s->thread_started=0; }
    pthread_mutex_lock(&s->mu);
    release_codecs_locked(s); release_extractor_locked(s);
    if(s->window){ ANativeWindow_release(s->window); s->window=NULL; }
    if(s->fd>=0){ close(s->fd); s->fd=-1; }
    pthread_mutex_unlock(&s->mu);
    drop_audio_queue(s);
    pthread_mutex_destroy(&s->audio_mu); pthread_cond_destroy(&s->audio_cond); pthread_mutex_destroy(&s->mu);
    if(s->chunks) free(s->chunks);
    free(s);
    return WM_ERR_NONE;
}

/* JNI helpers for obtaining ANativeWindow* from a Java Surface. */
JNIEXPORT jlong JNICALL Java_com_watermelon_rustnativebridge_NativePlaybackJni_nativeWindowFromSurface(JNIEnv* env, jclass clazz, jobject surface){
    (void)clazz;
    if(!env || !surface) return 0;
    ANativeWindow* w = ANativeWindow_fromSurface(env, surface);
    return (jlong)(intptr_t)w;
}
JNIEXPORT void JNICALL Java_com_watermelon_rustnativebridge_NativePlaybackJni_releaseNativeWindow(JNIEnv* env, jclass clazz, jlong windowPtr){
    (void)env; (void)clazz;
    ANativeWindow* w = (ANativeWindow*)(intptr_t)windowPtr;
    if(w) ANativeWindow_release(w);
}
#endif
