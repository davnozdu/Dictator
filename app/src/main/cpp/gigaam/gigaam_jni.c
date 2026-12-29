/* gigaam_jni.c — мост между gigaam.h и GigaamNative.kt. */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include "gigaam.h"

#define FN(name) JNICALL Java_dev_patrickgold_florisboard_dictate_provider_GigaamNative_##name

/* Предел токенов на кадр у GigaAM v4; с меньшим теряются слова. */
#define MAX_TOKENS 10

static void fail(JNIEnv *env, const char *message) {
    jclass cls = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (cls) (*env)->ThrowNew(env, cls, message);
}

JNIEXPORT jlong FN(open)(JNIEnv *env, jobject self, jstring path, jint threads) {
    (void)self;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return 0;
    char err[1024] = "";
    gigaam *g = gigaam_open(p, threads, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (!g) fail(env, err);
    return (jlong)(intptr_t)g;
}

JNIEXPORT jint FN(vocabSize)(JNIEnv *env, jobject self, jlong handle) {
    (void)env; (void)self;
    return gigaam_vocab_size((const gigaam *)(intptr_t)handle);
}

JNIEXPORT jintArray FN(transcribe)(JNIEnv *env, jobject self, jlong handle, jfloatArray samples) {
    (void)self;
    gigaam *g = (gigaam *)(intptr_t)handle;
    jsize n = (*env)->GetArrayLength(env, samples);
    /* Кадр энкодера — 40 мс, то есть 640 сэмплов. */
    jsize cap = (n / 640 + 4) * MAX_TOKENS;
    jint *ids = malloc(sizeof(jint) * (size_t)cap);
    jfloat *pcm = ids ? (*env)->GetFloatArrayElements(env, samples, NULL) : NULL;
    if (!pcm) {
        free(ids);
        if (!(*env)->ExceptionCheck(env)) fail(env, "не хватило памяти");
        return NULL;
    }
    int count = gigaam_transcribe(g, pcm, (size_t)n, MAX_TOKENS, ids, cap);
    (*env)->ReleaseFloatArrayElements(env, samples, pcm, JNI_ABORT);
    jintArray out = NULL;
    if (count < 0) fail(env, gigaam_error(g));
    else if ((out = (*env)->NewIntArray(env, count))) (*env)->SetIntArrayRegion(env, out, 0, count, ids);
    free(ids);
    return out;
}

JNIEXPORT void FN(close)(JNIEnv *env, jobject self, jlong handle) {
    (void)env; (void)self;
    gigaam_close((gigaam *)(intptr_t)handle);
}
