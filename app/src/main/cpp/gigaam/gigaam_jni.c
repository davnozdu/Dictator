/* gigaam_jni.c — мост между gigaam.h и GigaamNative.kt. */
#include <jni.h>
#include <math.h>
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

/* Для поиска с подсказками (NameSearch.kt): фраза разобрана на кадры, а декодер идёт по ним по шагу. */
typedef struct {
    int count;
    float frames[]; /* [count][GIGAAM_HID] */
} heard_t;

JNIEXPORT jlong FN(encode)(JNIEnv *env, jobject self, jlong handle, jfloatArray samples) {
    (void)self;
    gigaam *g = (gigaam *)(intptr_t)handle;
    jsize n = (*env)->GetArrayLength(env, samples);
    jfloat *pcm = (*env)->GetFloatArrayElements(env, samples, NULL);
    if (!pcm) return 0;
    float *enc = NULL;
    int count = gigaam_encode(g, pcm, (size_t)n, &enc);
    (*env)->ReleaseFloatArrayElements(env, samples, pcm, JNI_ABORT);
    heard_t *h = count >= 0 ? malloc(sizeof *h + (size_t)count * GIGAAM_HID * sizeof(float)) : NULL;
    if (h) {
        h->count = count;
        if (count > 0 && gigaam_project(g, enc, count, h->frames)) { free(h); h = NULL; }
    }
    free(enc);
    if (!h) fail(env, gigaam_error(g));
    return (jlong)(intptr_t)h;
}

JNIEXPORT jint FN(frames)(JNIEnv *env, jobject self, jlong heard) {
    (void)env; (void)self;
    return ((const heard_t *)(intptr_t)heard)->count;
}

JNIEXPORT void FN(forget)(JNIEnv *env, jobject self, jlong heard) {
    (void)env; (void)self;
    free((heard_t *)(intptr_t)heard);
}

/* state: h, c и проекция, по GIGAAM_HID; меняется на месте. */
JNIEXPORT void FN(predict)(JNIEnv *env, jobject self, jlong handle, jint token, jfloatArray state) {
    (void)self;
    const gigaam *g = (const gigaam *)(intptr_t)handle;
    if (token < 0 || token >= gigaam_vocab_size(g) || (*env)->GetArrayLength(env, state) != 3 * GIGAAM_HID) return;
    float s[3 * GIGAAM_HID];
    (*env)->GetFloatArrayRegion(env, state, 0, 3 * GIGAAM_HID, s);
    gigaam_predict(g, token, s, s + GIGAAM_HID, s + 2 * GIGAAM_HID);
    (*env)->SetFloatArrayRegion(env, state, 0, 3 * GIGAAM_HID, s);
}

/* Логарифмы вероятностей всех токенов на этом кадре. */
JNIEXPORT void FN(odds)(JNIEnv *env, jobject self, jlong handle, jlong heard, jint frame, jfloatArray state, jfloatArray out) {
    (void)self;
    const gigaam *g = (const gigaam *)(intptr_t)handle;
    const heard_t *h = (const heard_t *)(intptr_t)heard;
    int n = gigaam_vocab_size(g);
    if (frame < 0 || frame >= h->count || n > 4096 || (*env)->GetArrayLength(env, out) != n ||
        (*env)->GetArrayLength(env, state) != 3 * GIGAAM_HID) return;
    float pred[GIGAAM_HID], l[4096];
    (*env)->GetFloatArrayRegion(env, state, 2 * GIGAAM_HID, GIGAAM_HID, pred);
    gigaam_joint(g, h->frames + (size_t)frame * GIGAAM_HID, pred, l);
    float max = -INFINITY, sum = 0;
    for (int i = 0; i < n; i++) if (l[i] > max) max = l[i];
    for (int i = 0; i < n; i++) if (l[i] > max - 20.0f) sum += expf(l[i] - max);
    float norm = max + logf(sum);
    for (int i = 0; i < n; i++) l[i] -= norm;
    (*env)->SetFloatArrayRegion(env, out, 0, n, l);
}

JNIEXPORT void FN(close)(JNIEnv *env, jobject self, jlong handle) {
    (void)env; (void)self;
    gigaam_close((gigaam *)(intptr_t)handle);
}
