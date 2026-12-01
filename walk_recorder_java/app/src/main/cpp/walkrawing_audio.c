/*
 * 폰에서 소리 내기(2-5): Kotlin(engine/NativeAudio.kt) ↔ FluidSynth·LAME.
 *
 * renderMidi: PC의 `fluidsynth -ni -q -g 0.6 -r 44100 -O s16 -T wav [-o synth.reverb.*] -F out.wav sf mid`와 같은 순서로
 *             설정 → 신스 → 사운드폰트 → 플레이어 → 파일 렌더러(fluidsynth.c fast_render_loop)를 돌려 WAV로 쓴다.
 * mp3Encode : 16비트 PCM(채널 섞어 담음) → MP3 파일. PC의 lameenc(LAME 3.100: 비트레이트·품질·채널·샘플레이트만 지정)와 같다.
 */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <android/log.h>
#include <fluidsynth.h>
#include <lame.h>

#define TAG "walkrawing_audio"

/* libsndfile(FluidSynth 안드로이드 빌드에 든 것) 중 Ogg 읽기에 쓰는 부분만. 헤더가 같이 오지 않아 직접 적는다(1.2 API) */
typedef int64_t sf_count_t;
typedef struct { sf_count_t frames; int samplerate; int channels; int format; int sections; int seekable; } SF_INFO;
typedef struct SNDFILE_tag SNDFILE;
extern SNDFILE *sf_open(const char *path, int mode, SF_INFO *sfinfo);
extern sf_count_t sf_readf_short(SNDFILE *sndfile, short *ptr, sf_count_t frames);
extern int sf_close(SNDFILE *sndfile);
#define SFM_READ 0x10

static void quiet_log(int level, const char *message, void *data)
{
    (void)data;
    if(level <= FLUID_WARN)
        __android_log_print(ANDROID_LOG_WARN, TAG, "fluidsynth: %s", message);
}

JNIEXPORT jint JNICALL
Java_com_walkrawing_engine_NativeAudio_renderMidi(JNIEnv *env, jclass cls, jstring jsf, jstring jmid, jstring jwav,
                                                  jdouble gain, jdouble rate, jdoubleArray jreverb)
{
    (void)cls;
    const char *sf = (*env)->GetStringUTFChars(env, jsf, NULL);
    const char *mid = (*env)->GetStringUTFChars(env, jmid, NULL);
    const char *wav = (*env)->GetStringUTFChars(env, jwav, NULL);
    int rc = 0;
    fluid_settings_t *settings = NULL;
    fluid_synth_t *synth = NULL;
    fluid_player_t *player = NULL;
    fluid_file_renderer_t *renderer = NULL;

    fluid_set_log_function(FLUID_INFO, quiet_log, NULL);
    fluid_set_log_function(FLUID_DBG, quiet_log, NULL);
    fluid_set_log_function(FLUID_WARN, quiet_log, NULL);
    fluid_set_log_function(FLUID_ERR, quiet_log, NULL);

    settings = new_fluid_settings();
    if(!settings) { rc = -1; goto done; }
    fluid_settings_setnum(settings, "synth.gain", gain);                        /* -g */
    fluid_settings_setnum(settings, "synth.sample-rate", rate);                 /* -r */
    fluid_settings_setstr(settings, "audio.file.format", "s16");                /* -O */
    fluid_settings_setstr(settings, "audio.file.type", "wav");                  /* -T */
    fluid_settings_setstr(settings, "audio.file.name", wav);                    /* -F */
    if(jreverb != NULL && (*env)->GetArrayLength(env, jreverb) == 4)           /* -o synth.reverb.* */
    {
        jdouble *r = (*env)->GetDoubleArrayElements(env, jreverb, NULL);
        fluid_settings_setnum(settings, "synth.reverb.room-size", r[0]);
        fluid_settings_setnum(settings, "synth.reverb.level", r[1]);
        fluid_settings_setnum(settings, "synth.reverb.width", r[2]);
        fluid_settings_setnum(settings, "synth.reverb.damp", r[3]);
        (*env)->ReleaseDoubleArrayElements(env, jreverb, r, JNI_ABORT);
    }
    fluid_settings_setstr(settings, "player.timing-source", "sample");          /* fast render */
    fluid_settings_setint(settings, "synth.lock-memory", 0);

    synth = new_fluid_synth(settings);
    if(!synth) { rc = -2; goto done; }
    if(fluid_synth_sfload(synth, sf, 1) == FLUID_FAILED) { rc = -3; goto done; }
    player = new_fluid_player(synth);
    if(!player) { rc = -4; goto done; }
    if(fluid_player_add(player, mid) != FLUID_OK) { rc = -5; goto done; }
    fluid_player_play(player);
    renderer = new_fluid_file_renderer(synth);
    if(!renderer) { rc = -6; goto done; }
    while(fluid_player_get_status(player) == FLUID_PLAYER_PLAYING)
    {
        if(fluid_file_renderer_process_block(renderer) != FLUID_OK)
            break;
    }

done:
    if(renderer) delete_fluid_file_renderer(renderer);
    if(player) { fluid_player_stop(player); fluid_player_join(player); delete_fluid_player(player); }
    if(synth) delete_fluid_synth(synth);
    if(settings) delete_fluid_settings(settings);
    (*env)->ReleaseStringUTFChars(env, jsf, sf);
    (*env)->ReleaseStringUTFChars(env, jmid, mid);
    (*env)->ReleaseStringUTFChars(env, jwav, wav);
    return rc;
}

JNIEXPORT jint JNICALL
Java_com_walkrawing_engine_NativeAudio_mp3Encode(JNIEnv *env, jclass cls, jshortArray jpcm, jint rate, jint channels,
                                                 jint kbps, jint quality, jstring jout)
{
    (void)cls;
    const char *outp = (*env)->GetStringUTFChars(env, jout, NULL);
    FILE *f = fopen(outp, "wb");
    (*env)->ReleaseStringUTFChars(env, jout, outp);
    if(!f) return -1;
    lame_global_flags *gf = lame_init();
    if(!gf) { fclose(f); return -2; }
    lame_set_in_samplerate(gf, rate);
    lame_set_num_channels(gf, channels);
    lame_set_brate(gf, kbps);
    lame_set_quality(gf, quality);
    if(lame_init_params(gf) < 0) { lame_close(gf); fclose(f); return -3; }

    jsize total = (*env)->GetArrayLength(env, jpcm);
    jint frames = total / channels;
    const int step = 8192;                               /* 한 번에 넣는 프레임 수 */
    int cap = (int)(1.25 * step + 7200);
    unsigned char *buf = (unsigned char *)malloc((size_t)cap);
    short *chunk = (short *)malloc(sizeof(short) * step * channels);
    int rc = 0;
    for(jint f0 = 0; f0 < frames && rc == 0; f0 += step)
    {
        int n = frames - f0 < step ? frames - f0 : step;
        (*env)->GetShortArrayRegion(env, jpcm, f0 * channels, n * channels, chunk);
        int w = channels == 2 ? lame_encode_buffer_interleaved(gf, chunk, n, buf, cap)
                              : lame_encode_buffer(gf, chunk, chunk, n, buf, cap);
        if(w < 0) rc = -4; else fwrite(buf, 1, (size_t)w, f);
    }
    if(rc == 0)
    {
        int w = lame_encode_flush(gf, buf, cap);
        if(w > 0) fwrite(buf, 1, (size_t)w, f);
    }
    free(chunk);
    free(buf);
    lame_close(gf);
    fclose(f);
    return rc;
}

/* 국악 녹음(Ogg Vorbis) → 16비트 PCM(채널 섞어 담음). 실패하면 null. out[0] = 채널 수는 info로 */
JNIEXPORT jshortArray JNICALL
Java_com_walkrawing_engine_NativeAudio_decodeOgg(JNIEnv *env, jclass cls, jstring jpath, jintArray jinfo)
{
    (void)cls;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    SF_INFO info = {0};
    SNDFILE *f = sf_open(path, SFM_READ, &info);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    if(!f) return NULL;
    jsize total = (jsize)(info.frames * info.channels);
    short *buf = (short *)malloc(sizeof(short) * (total > 0 ? total : 1));
    sf_count_t got = sf_readf_short(f, buf, info.frames);
    sf_close(f);
    jshortArray out = (*env)->NewShortArray(env, (jsize)(got * info.channels));
    (*env)->SetShortArrayRegion(env, out, 0, (jsize)(got * info.channels), buf);
    free(buf);
    jint meta[2] = {info.channels, info.samplerate};
    (*env)->SetIntArrayRegion(env, jinfo, 0, 2, meta);
    return out;
}
