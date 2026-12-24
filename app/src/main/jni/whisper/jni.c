#include <jni.h>
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <stdlib.h>
#include <sys/sysinfo.h>
#include <string.h>
#include <stdint.h>
#include "whisper.h"
#include "ggml.h"

#define UNUSED(x) (void)(x)
#define TAG "JNI"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,     TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN,     TAG, __VA_ARGS__)

JavaVM * g_vm = NULL;
jclass g_token_class = NULL;
jmethodID g_token_ctor = NULL;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM * vm, void * reserved) {
    UNUSED(reserved);
    LOGI("JNI_OnLoad called");
    g_vm = vm;

    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) == JNI_OK) {
        jclass local_cls = (*env)->FindClass(env, "il/co/bensavit/beep/bean/WhisperToken");
        if (local_cls) {
            g_token_class = (jclass) (*env)->NewGlobalRef(env, local_cls);
            (*env)->DeleteLocalRef(env, local_cls);
            if (g_token_class) {
                g_token_ctor = (*env)->GetMethodID(env, g_token_class, "<init>", "(Ljava/lang/String;FJJ)V");
                if (!g_token_ctor) {
                    if ((*env)->ExceptionCheck(env)) {
                        (*env)->ExceptionClear(env);
                    }
                    LOGW("Failed to find WhisperToken constructor in JNI_OnLoad");
                }
            }
        } else {
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            }
            LOGW("Failed to find WhisperToken class in JNI_OnLoad");
        }
    }

    return JNI_VERSION_1_6;
}

static inline int min(int a, int b) {
    return (a < b) ? a : b;
}

static inline int max(int a, int b) {
    return (a > b) ? a : b;
}

/**
 * Safely converts a standard UTF-8 byte sequence of known length to a Java jstring using UTF-16 code units (NewString).
 * Handles 4-byte UTF-8 sequences (emojis, non-BMP characters) by converting them into UTF-16 surrogate pairs,
 * and replaces malformed/invalid UTF-8 byte sequences with U+FFFD (the Unicode replacement character)
 * without triggering JNI Modified UTF-8 CheckJNI aborts or crashes.
 */
static jstring to_jstring_utf8_n(JNIEnv *env, const char *utf8, size_t len) {
    if (!utf8 || len == 0) {
        return (*env)->NewStringUTF(env, "");
    }

    // Maximum UTF-16 length is 2 * len (for 4-byte sequences creating 2 jchars)
    jchar *u16_buf = (jchar *) malloc(len * sizeof(jchar) * 2);
    if (!u16_buf) {
        return (*env)->NewStringUTF(env, "");
    }

    size_t u16_len = 0;
    size_t i = 0;
    while (i < len) {
        unsigned char c = (unsigned char) utf8[i];
        if (c < 0x80) { // ASCII
            u16_buf[u16_len++] = (jchar) c;
            i++;
        } else if ((c & 0xE0) == 0xC0) { // 2-byte sequence (U+0080..U+07FF)
            if (i + 1 < len && (utf8[i+1] & 0xC0) == 0x80) {
                uint32_t cp = ((c & 0x1F) << 6) | (utf8[i+1] & 0x3F);
                if (cp >= 0x80) {
                    u16_buf[u16_len++] = (jchar) cp;
                } else {
                    u16_buf[u16_len++] = 0xFFFD; // Overlong 2-byte sequence is invalid in UTF-8
                }
                i += 2;
            } else {
                u16_buf[u16_len++] = 0xFFFD; // Invalid continuation byte
                i++;
            }
        } else if ((c & 0xF0) == 0xE0) { // 3-byte sequence (U+0800..U+FFFF)
            if (i + 2 < len && (utf8[i+1] & 0xC0) == 0x80 && (utf8[i+2] & 0xC0) == 0x80) {
                uint32_t cp = ((c & 0x0F) << 12) | ((utf8[i+1] & 0x3F) << 6) | (utf8[i+2] & 0x3F);
                if (cp < 0x800 || (cp >= 0xD800 && cp <= 0xDFFF)) {
                    u16_buf[u16_len++] = 0xFFFD; // Overlong sequence or surrogate range is invalid in UTF-8
                } else {
                    u16_buf[u16_len++] = (jchar) cp;
                }
                i += 3;
            } else {
                u16_buf[u16_len++] = 0xFFFD;
                i++;
            }
        } else if ((c & 0xF8) == 0xF0) { // 4-byte sequence (U+10000..U+10FFFF, e.g. Emojis)
            if (i + 3 < len && (utf8[i+1] & 0xC0) == 0x80 && (utf8[i+2] & 0xC0) == 0x80 && (utf8[i+3] & 0xC0) == 0x80) {
                uint32_t cp = ((c & 0x07) << 18) | ((utf8[i+1] & 0x3F) << 12) | ((utf8[i+2] & 0x3F) << 6) | (utf8[i+3] & 0x3F);
                if (cp >= 0x10000 && cp <= 0x10FFFF) {
                    cp -= 0x10000;
                    u16_buf[u16_len++] = (jchar) (0xD800 + (cp >> 10));
                    u16_buf[u16_len++] = (jchar) (0xDC00 + (cp & 0x3FF));
                } else {
                    u16_buf[u16_len++] = 0xFFFD;
                }
                i += 4;
            } else {
                u16_buf[u16_len++] = 0xFFFD;
                i++;
            }
        } else {
            u16_buf[u16_len++] = 0xFFFD;
            i++;
        }
    }

    jstring res = (*env)->NewString(env, u16_buf, (jsize) u16_len);
    free(u16_buf);
    if (!res && (*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return (*env)->NewStringUTF(env, "");
    }
    return res;
}

static jstring to_jstring_utf8(JNIEnv *env, const char *utf8) {
    return to_jstring_utf8_n(env, utf8, utf8 ? strlen(utf8) : 0);
}

#define INPUT_STREAM_CHUNK_SIZE (256 * 1024)

struct input_stream_context {
    size_t offset;
    JNIEnv * env;
    jobject input_stream;
    jbyteArray chunk;
    bool failed;

    jmethodID mid_available;
    jmethodID mid_read;
};

/**
 * Fills the whole requested range (the whisper.cpp loader ignores short reads) by looping over a
 * bounded, reusable Java chunk. Returns fewer bytes only on EOF or after a Java exception, which is cleared.
 */
size_t inputStreamRead(void * ctx, void * output, size_t read_size) {
    struct input_stream_context* is = (struct input_stream_context*)ctx;
    if (!is || !is->input_stream || !is->chunk || is->failed || read_size == 0) {
        return 0;
    }

    size_t total = 0;
    while (total < read_size) {
        size_t remaining = read_size - total;
        jint want = (jint) (remaining < (size_t) INPUT_STREAM_CHUNK_SIZE ? remaining : (size_t) INPUT_STREAM_CHUNK_SIZE);
        jint n_read = (*is->env)->CallIntMethod(is->env, is->input_stream, is->mid_read, is->chunk, 0, want);
        if ((*is->env)->ExceptionCheck(is->env)) {
            (*is->env)->ExceptionClear(is->env);
            is->failed = true;
            break;
        }
        if (n_read <= 0) {
            break;
        }
        (*is->env)->GetByteArrayRegion(is->env, is->chunk, 0, n_read, (jbyte *) ((char *) output + total));
        total += (size_t) n_read;
    }

    is->offset += total;
    return total;
}

bool inputStreamEof(void * ctx) {
    struct input_stream_context* is = (struct input_stream_context*)ctx;
    if (!is || is->failed) {
        return true;
    }

    jint result = (*is->env)->CallIntMethod(is->env, is->input_stream, is->mid_available);
    if ((*is->env)->ExceptionCheck(is->env)) {
        (*is->env)->ExceptionClear(is->env);
        is->failed = true;
        return true;
    }
    return result <= 0;
}

void inputStreamClose(void * ctx) {
    UNUSED(ctx);
}

JNIEXPORT jlong JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_initContextFromInputStream(
        JNIEnv *env, jobject thiz, jobject input_stream) {
    UNUSED(thiz);
    if (!input_stream) {
        LOGW("input_stream is NULL in initContextFromInputStream");
        return 0;
    }

    struct whisper_context *context = NULL;
    struct whisper_model_loader loader = {};
    struct input_stream_context inp_ctx = {};

    inp_ctx.offset = 0;
    inp_ctx.env = env;
    inp_ctx.input_stream = input_stream;

    jclass cls = (*env)->GetObjectClass(env, input_stream);
    inp_ctx.mid_available = (*env)->GetMethodID(env, cls, "available", "()I");
    inp_ctx.mid_read = (*env)->GetMethodID(env, cls, "read", "([BII)I");
    inp_ctx.chunk = (*env)->NewByteArray(env, INPUT_STREAM_CHUNK_SIZE);
    if (!inp_ctx.mid_available || !inp_ctx.mid_read || !inp_ctx.chunk) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        LOGW("Failed to prepare InputStream access in initContextFromInputStream");
        if (inp_ctx.chunk) (*env)->DeleteLocalRef(env, inp_ctx.chunk);
        (*env)->DeleteLocalRef(env, cls);
        return 0;
    }

    loader.context = &inp_ctx;
    loader.read = inputStreamRead;
    loader.eof = inputStreamEof;
    loader.close = inputStreamClose;

    loader.eof(loader.context);

    context = whisper_init(&loader);
    (*env)->DeleteLocalRef(env, inp_ctx.chunk);
    (*env)->DeleteLocalRef(env, cls);
    return (jlong) context;
}

static size_t asset_read(void *ctx, void *output, size_t read_size) {
    return AAsset_read((AAsset *) ctx, output, read_size);
}

static bool asset_is_eof(void *ctx) {
    return AAsset_getRemainingLength64((AAsset *) ctx) <= 0;
}

static void asset_close(void *ctx) {
    AAsset_close((AAsset *) ctx);
}

static struct whisper_context *whisper_init_from_asset(
        JNIEnv *env,
        jobject assetManager,
        const char *asset_path
) {
    LOGI("Loading model from asset '%s'\n", asset_path);
    AAssetManager *asset_manager = AAssetManager_fromJava(env, assetManager);
    AAsset *asset = AAssetManager_open(asset_manager, asset_path, AASSET_MODE_STREAMING);
    if (!asset) {
        LOGW("Failed to open '%s'\n", asset_path);
        return NULL;
    }

    whisper_model_loader loader = {
            .context = asset,
            .read = &asset_read,
            .eof = &asset_is_eof,
            .close = &asset_close
    };

    return whisper_init(&loader);
}

JNIEXPORT jlong JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_initContextFromAsset(
        JNIEnv *env, jobject thiz, jobject assetManager, jstring asset_path_str) {
    UNUSED(thiz);
    if (!assetManager || !asset_path_str) {
        LOGW("assetManager or asset_path_str is NULL in initContextFromAsset");
        return 0;
    }
    struct whisper_context *context = NULL;
    const char *asset_path_chars = (*env)->GetStringUTFChars(env, asset_path_str, NULL);
    if (!asset_path_chars) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return 0;
    }
    context = whisper_init_from_asset(env, assetManager, asset_path_chars);
    (*env)->ReleaseStringUTFChars(env, asset_path_str, asset_path_chars);
    return (jlong) context;
}

JNIEXPORT jlong JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_initContext(
        JNIEnv *env, jobject thiz, jstring model_path_str) {
    UNUSED(thiz);
    if (!model_path_str) {
        LOGW("model_path_str is NULL in initContext");
        return 0;
    }
    struct whisper_context *context = NULL;
    const char *model_path_chars = (*env)->GetStringUTFChars(env, model_path_str, NULL);
    if (!model_path_chars) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return 0;
    }
    context = whisper_init_from_file(model_path_chars);
    (*env)->ReleaseStringUTFChars(env, model_path_str, model_path_chars);
    return (jlong) context;
}

JNIEXPORT void JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_freeContext(
        JNIEnv *env, jobject thiz, jlong context_ptr) {
    UNUSED(env);
    UNUSED(thiz);
    struct whisper_context *context = (struct whisper_context *) context_ptr;
    if (context) {
        whisper_free(context);
    }
}

struct whisper_callback_data {
    jobject callback;
    jmethodID mid_new_segment;
    jmethodID mid_progress;
};

void cb_new_segment(struct whisper_context * ctx, struct whisper_state * state, int n_new, void * user_data) {
    UNUSED(state);
    struct whisper_callback_data * data = (struct whisper_callback_data *) user_data;
    if (!data || !data->callback || !data->mid_new_segment) {
        return;
    }

    JNIEnv * env;
    jint res = (*g_vm)->GetEnv(g_vm, (void **)&env, JNI_VERSION_1_6);
    int attached = 0;
    if (res == JNI_EDETACHED) {
        res = (*g_vm)->AttachCurrentThread(g_vm, (void **)&env, NULL);
        attached = 1;
    }

    if (res != JNI_OK || env == NULL) {
        LOGW("Failed to get/attach JNIEnv in cb_new_segment");
        return;
    }

    int n_segments = whisper_full_n_segments(ctx);
    LOGI("cb_new_segment: n_new=%d, total=%d", n_new, n_segments);
    int start_i = max(0, n_segments - n_new);
    for (int i = start_i; i < n_segments; i++) {
        const char * text = whisper_full_get_segment_text(ctx, i);
        LOGI("cb_new_segment: segment %d: %s", i, text ? text : "(null)");
        jstring jtext = to_jstring_utf8(env, text);
        if (jtext != NULL) {
            (*env)->CallVoidMethod(env, data->callback, data->mid_new_segment, jtext);
            (*env)->DeleteLocalRef(env, jtext);
        } else {
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            }
            LOGW("Failed to create JNI UTF string for segment %d", i);
        }
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
            LOGW("Pending exception caught in cb_new_segment");
        }
    }

    if (attached) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
}

void cb_progress(struct whisper_context * ctx, struct whisper_state * state, int progress, void * user_data) {
    UNUSED(ctx);
    UNUSED(state);
    struct whisper_callback_data * data = (struct whisper_callback_data *) user_data;
    if (!data || !data->callback || !data->mid_progress) {
        return;
    }

    JNIEnv * env;
    jint res = (*g_vm)->GetEnv(g_vm, (void **)&env, JNI_VERSION_1_6);
    int attached = 0;
    if (res == JNI_EDETACHED) {
        res = (*g_vm)->AttachCurrentThread(g_vm, (void **)&env, NULL);
        attached = 1;
    }

    if (res != JNI_OK || env == NULL) {
        LOGW("Failed to get/attach JNIEnv in cb_progress");
        return;
    }

    LOGI("cb_progress: progress=%d", progress);
    (*env)->CallVoidMethod(env, data->callback, data->mid_progress, progress);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        LOGW("Pending exception caught in cb_progress");
    }

    if (attached) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
}

JNIEXPORT void JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_fullTranscribe(
        JNIEnv *env, jobject thiz, jlong context_ptr, jint num_threads, jstring language_str, jfloatArray audio_data, jobject callback) {
    LOGI("fullTranscribe called");
    UNUSED(thiz);
    struct whisper_context *context = (struct whisper_context *) context_ptr;
    if (!context) {
        LOGW("Whisper context pointer is NULL");
        return;
    }
    if (!audio_data || !language_str) {
        LOGW("audio_data or language_str is NULL in fullTranscribe");
        return;
    }
    jfloat *audio_data_arr = (*env)->GetFloatArrayElements(env, audio_data, NULL);
    if (!audio_data_arr) {
        LOGW("Failed to get float array elements in fullTranscribe");
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return;
    }
    const jsize audio_data_length = (*env)->GetArrayLength(env, audio_data);

    const char *language_chars = (*env)->GetStringUTFChars(env, language_str, NULL);
    if (!language_chars) {
        LOGW("Failed to get language string chars in fullTranscribe");
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        (*env)->ReleaseFloatArrayElements(env, audio_data, audio_data_arr, JNI_ABORT);
        return;
    }

    struct whisper_callback_data cb_data = {
            .callback = NULL,
            .mid_new_segment = NULL,
            .mid_progress = NULL
    };

    if (callback != NULL) {
        cb_data.callback = (*env)->NewGlobalRef(env, callback);
        jclass cls = (*env)->GetObjectClass(env, callback);
        cb_data.mid_new_segment = (*env)->GetMethodID(env, cls, "onNewSegment", "(Ljava/lang/String;)V");
        if (cb_data.mid_new_segment == NULL) {
            LOGW("Failed to find onNewSegment method");
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            }
        } else {
            LOGI("Found onNewSegment method");
        }

        cb_data.mid_progress = (*env)->GetMethodID(env, cls, "onProgress", "(I)V");
        if (cb_data.mid_progress == NULL) {
            LOGW("Failed to find onProgress method");
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            }
        } else {
            LOGI("Found onProgress method");
        }
        (*env)->DeleteLocalRef(env, cls);
    } else {
        LOGI("Callback object is NULL");
    }

    struct whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime = true;
    params.print_progress = false;
    params.print_timestamps = true;
    params.print_special = false;
    params.translate = false;
    params.language = language_chars;
    params.n_threads = num_threads;
    params.offset_ms = 0;
    params.no_context = true;
    params.single_segment = false;
    params.max_len = 10;
    params.split_on_word = true;
    params.token_timestamps = true;
    params.max_tokens = 0;

    if (cb_data.callback != NULL && cb_data.mid_new_segment != NULL) {
        params.new_segment_callback = cb_new_segment;
        params.new_segment_callback_user_data = &cb_data;
    }

    if (cb_data.callback != NULL && cb_data.mid_progress != NULL) {
        params.progress_callback = cb_progress;
        params.progress_callback_user_data = &cb_data;
    }

    whisper_reset_timings(context);

    LOGI("About to run whisper_full with language: %s", language_chars);
    if (whisper_full(context, params, audio_data_arr, audio_data_length) != 0) {
        LOGI("Failed to run the model");
    } else {
        whisper_print_timings(context);
    }

    if (cb_data.callback != NULL) {
        (*env)->DeleteGlobalRef(env, cb_data.callback);
    }

    (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
    (*env)->ReleaseFloatArrayElements(env, audio_data, audio_data_arr, JNI_ABORT);
}

JNIEXPORT jint JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_fullTranscribeFile(
        JNIEnv *env, jobject thiz, jlong context_ptr, jint num_threads, jstring language_str, jstring file_path_str, jobject callback) {
    LOGI("fullTranscribeFile called");
    UNUSED(thiz);
    struct whisper_context *context = (struct whisper_context *) context_ptr;
    if (!context) {
        LOGW("Whisper context pointer is NULL");
        return -1;
    }
    if (!file_path_str || !language_str) {
        LOGW("file_path_str or language_str is NULL in fullTranscribeFile");
        return -1;
    }
    const char *file_path_chars = (*env)->GetStringUTFChars(env, file_path_str, NULL);
    const char *language_chars = (*env)->GetStringUTFChars(env, language_str, NULL);

    if (!file_path_chars || !language_chars) {
        LOGW("Failed to get UTF string chars from JNI");
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        if (file_path_chars) (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
        if (language_chars) (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
        return -1;
    }

    FILE *f = fopen(file_path_chars, "rb");
    if (!f) {
        LOGW("Failed to open audio file: %s", file_path_chars);
        (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
        (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
        return -1;
    }

    char riff_id[4];
    uint32_t riff_size = 0;
    char wave_id[4];
    if (fread(riff_id, 1, 4, f) != 4 || memcmp(riff_id, "RIFF", 4) != 0 ||
        fread(&riff_size, 4, 1, f) != 1 ||
        fread(wave_id, 1, 4, f) != 4 || memcmp(wave_id, "WAVE", 4) != 0) {
        LOGW("Invalid RIFF/WAVE header in file: %s", file_path_chars);
        fclose(f);
        (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
        (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
        return -1;
    }

    uint16_t audio_format = 0;
    uint16_t channels = 0;
    uint32_t sample_rate = 0;
    uint16_t bits_per_sample = 0;
    uint32_t data_bytes = 0;
    long data_offset = 0;

    char chunk_id[4];
    uint32_t chunk_size = 0;
    while (fread(chunk_id, 1, 4, f) == 4 && fread(&chunk_size, 4, 1, f) == 1) {
        if (chunk_size > 0x7FFFFFFF) {
            LOGW("Chunk size too large or corrupted: %u", chunk_size);
            break;
        }
        if (memcmp(chunk_id, "fmt ", 4) == 0) {
            if (chunk_size < 16) {
                LOGW("Invalid fmt chunk size in WAV: %u", chunk_size);
                break;
            }
            if (fread(&audio_format, 2, 1, f) != 1 ||
                fread(&channels, 2, 1, f) != 1 ||
                fread(&sample_rate, 4, 1, f) != 1) {
                LOGW("Failed to read fmt subchunk fields from file");
                break;
            }
            fseek(f, 6, SEEK_CUR); // Skip ByteRate (4) and BlockAlign (2)
            if (fread(&bits_per_sample, 2, 1, f) != 1) {
                LOGW("Failed to read bits_per_sample from file");
                break;
            }
            long seek_bytes = (long) chunk_size - 16;
            seek_bytes += (chunk_size & 1);
            if (seek_bytes > 0 && seek_bytes < 0x7FFFFFFF) {
                fseek(f, seek_bytes, SEEK_CUR);
            }
        } else if (memcmp(chunk_id, "data", 4) == 0) {
            data_bytes = chunk_size;
            data_offset = ftell(f);
            if (channels > 0 && sample_rate > 0) {
                break;
            }
            long seek_bytes = (long) chunk_size + (chunk_size & 1);
            if (seek_bytes > 0 && seek_bytes < 0x7FFFFFFF) {
                fseek(f, seek_bytes, SEEK_CUR);
            }
        } else {
            long seek_bytes = (long) chunk_size + (chunk_size & 1);
            if (seek_bytes > 0 && seek_bytes < 0x7FFFFFFF) {
                fseek(f, seek_bytes, SEEK_CUR);
            }
        }
    }

    LOGI("WAV File info: channels=%d, sample_rate=%d, bits_per_sample=%d, data_bytes=%u, data_offset=%ld",
         channels, sample_rate, bits_per_sample, data_bytes, data_offset);

    if (data_bytes == 0 || data_offset <= 0 || channels <= 0 || channels > 8 || audio_format != 1 || bits_per_sample != 16 || sample_rate != 16000) {
        LOGW("Unsupported WAV format: data_bytes=%u, channels=%d, audio_format=%d, bits=%d, sample_rate=%d (must be 16000Hz PCM)",
             data_bytes, channels, audio_format, bits_per_sample, sample_rate);
        fclose(f);
        (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
        (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
        return -1;
    }

    fseek(f, data_offset, SEEK_SET);

    int bytes_per_sample = (bits_per_sample / 8) * channels;
    int num_samples = data_bytes / bytes_per_sample;
    if (num_samples <= 0) {
        LOGW("Invalid num_samples: %d", num_samples);
        fclose(f);
        (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
        (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
        return -1;
    }

    if (num_samples > 16000 * 60 * 45) {
        LOGW("Audio file too long for in-memory native transcription: num_samples=%d", num_samples);
        fclose(f);
        (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
        (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
        return -1;
    }

    size_t alloc_size = (size_t) num_samples * sizeof(float);
    if (num_samples <= 0 || alloc_size / sizeof(float) != (size_t) num_samples) {
        LOGW("Invalid sample count or integer overflow: num_samples=%d", num_samples);
        fclose(f);
        (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
        (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
        return -1;
    }

    LOGI("Allocating native buffer for %d audio samples (%.2f MB)", num_samples, (double) alloc_size / (1024.0 * 1024.0));
    float *audio_data_arr = (float *) malloc(alloc_size);
    if (!audio_data_arr) {
        LOGW("Failed to allocate native memory for %d audio samples", num_samples);
        fclose(f);
        (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
        (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
        return -2;
    }

    int chunk_shorts = 4096 * channels;
    int16_t *short_buf = (int16_t *) malloc(chunk_shorts * sizeof(int16_t));
    if (!short_buf) {
        free(audio_data_arr);
        fclose(f);
        (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
        (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
        return -2;
    }

    int sample_idx = 0;
    while (sample_idx < num_samples) {
        int samples_to_read = min(4096, num_samples - sample_idx);
        size_t shorts_read = fread(short_buf, sizeof(int16_t), samples_to_read * channels, f);
        if (shorts_read <= 0) break;

        size_t leftover = shorts_read % channels;
        if (leftover > 0) {
            fseek(f, -(long)(leftover * sizeof(int16_t)), SEEK_CUR);
            shorts_read -= leftover;
        }

        int actual_samples = shorts_read / channels;
        for (int i = 0; i < actual_samples; i++) {
            if (channels == 1) {
                audio_data_arr[sample_idx + i] = (float) short_buf[i] / 32768.0f;
            } else {
                int32_t sum = 0;
                for (int c = 0; c < channels; c++) {
                    sum += short_buf[i * channels + c];
                }
                audio_data_arr[sample_idx + i] = ((float) (sum / channels)) / 32768.0f;
            }
        }
        sample_idx += actual_samples;
    }

    free(short_buf);
    fclose(f);

    struct whisper_callback_data cb_data = {
            .callback = NULL,
            .mid_new_segment = NULL,
            .mid_progress = NULL
    };

    if (callback != NULL) {
        cb_data.callback = (*env)->NewGlobalRef(env, callback);
        jclass cls = (*env)->GetObjectClass(env, callback);
        cb_data.mid_new_segment = (*env)->GetMethodID(env, cls, "onNewSegment", "(Ljava/lang/String;)V");
        if (cb_data.mid_new_segment == NULL) {
            LOGW("Failed to find onNewSegment method");
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            }
        } else {
            LOGI("Found onNewSegment method");
        }

        cb_data.mid_progress = (*env)->GetMethodID(env, cls, "onProgress", "(I)V");
        if (cb_data.mid_progress == NULL) {
            LOGW("Failed to find onProgress method");
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            }
        } else {
            LOGI("Found onProgress method");
        }
        (*env)->DeleteLocalRef(env, cls);
    } else {
        LOGI("Callback object is NULL");
    }

    struct whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime = true;
    params.print_progress = false;
    params.print_timestamps = true;
    params.print_special = false;
    params.translate = false;
    params.language = language_chars;
    params.n_threads = num_threads;
    params.offset_ms = 0;
    params.no_context = true;
    params.single_segment = false;
    params.max_len = 10;
    params.split_on_word = true;
    params.token_timestamps = true;
    params.max_tokens = 0;

    if (cb_data.callback != NULL && cb_data.mid_new_segment != NULL) {
        params.new_segment_callback = cb_new_segment;
        params.new_segment_callback_user_data = &cb_data;
    }

    if (cb_data.callback != NULL && cb_data.mid_progress != NULL) {
        params.progress_callback = cb_progress;
        params.progress_callback_user_data = &cb_data;
    }

    whisper_reset_timings(context);

    int res_status = 0;
    LOGI("About to run whisper_full (disk-streamed) with language: %s, total samples: %d", language_chars, sample_idx);
    if (whisper_full(context, params, audio_data_arr, sample_idx) != 0) {
        LOGW("Failed to run the model in whisper_full");
        res_status = -1;
    } else {
        whisper_print_timings(context);
    }

    if (cb_data.callback != NULL) {
        (*env)->DeleteGlobalRef(env, cb_data.callback);
    }

    free(audio_data_arr);
    (*env)->ReleaseStringUTFChars(env, file_path_str, file_path_chars);
    (*env)->ReleaseStringUTFChars(env, language_str, language_chars);
    return res_status;
}

JNIEXPORT jint JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_getTextSegmentCount(
        JNIEnv *env, jobject thiz, jlong context_ptr) {
    UNUSED(env);
    UNUSED(thiz);
    struct whisper_context *context = (struct whisper_context *) context_ptr;
    if (!context) {
        LOGW("Whisper context pointer is NULL in getTextSegmentCount");
        return 0;
    }
    return whisper_full_n_segments(context);
}

JNIEXPORT jstring JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_getTextSegment(
        JNIEnv *env, jobject thiz, jlong context_ptr, jint index) {
    UNUSED(thiz);
    struct whisper_context *context = (struct whisper_context *) context_ptr;
    if (!context) {
        LOGW("Whisper context pointer is NULL in getTextSegment");
        return (*env)->NewStringUTF(env, "");
    }
    const char *text = whisper_full_get_segment_text(context, index);
    return to_jstring_utf8(env, text);
}

JNIEXPORT jobjectArray JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_getTextSegmentTokens(
        JNIEnv *env, jobject thiz, jlong context_ptr, jint index) {
    UNUSED(thiz);
    struct whisper_context *context = (struct whisper_context *) context_ptr;

    if (!g_token_class) {
        LOGW("g_token_class is NULL in getTextSegmentTokens");
        return NULL;
    }

    if (!context) {
        LOGW("Whisper context pointer is NULL in getTextSegmentTokens");
        return (*env)->NewObjectArray(env, 0, g_token_class, NULL);
    }

    int total_segments = whisper_full_n_segments(context);
    if (index < 0 || index >= total_segments) {
        LOGW("Invalid segment index %d in getTextSegmentTokens (total segments: %d)", index, total_segments);
        return (*env)->NewObjectArray(env, 0, g_token_class, NULL);
    }

    int n_tokens = whisper_full_n_tokens(context, index);
    if (n_tokens <= 0) {
        return (*env)->NewObjectArray(env, 0, g_token_class, NULL);
    }

    whisper_token eot = whisper_token_eot(context);

    int valid_count = 0;
    for (int i = 0; i < n_tokens; i++) {
        whisper_token_data token_data = whisper_full_get_token_data(context, index, i);
        if (token_data.id >= eot) {
            continue;
        }
        const char *text = whisper_full_get_token_text(context, index, i);
        if (!text || text[0] == '\0') {
            continue;
        }
        valid_count++;
    }

    jmethodID token_ctor = g_token_ctor;
    if (!token_ctor) {
        token_ctor = (*env)->GetMethodID(env, g_token_class, "<init>", "(Ljava/lang/String;FJJ)V");
        if (!token_ctor) {
            LOGW("Failed to find WhisperToken constructor in JNI");
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            }
            return NULL;
        }
    }

    jobjectArray result = (*env)->NewObjectArray(env, valid_count, g_token_class, NULL);
    if (!result) {
        LOGW("Failed to allocate WhisperToken array in JNI");
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return NULL;
    }

    char carry_buf[8];
    size_t carry_len = 0;

    int idx = 0;
    for (int i = 0; i < n_tokens && idx < valid_count; i++) {
        whisper_token_data token_data = whisper_full_get_token_data(context, index, i);
        if (token_data.id >= eot) {
            continue;
        }
        const char *text = whisper_full_get_token_text(context, index, i);
        if (!text || (text[0] == '\0' && carry_len == 0)) {
            continue;
        }

        size_t text_len = text ? strlen(text) : 0;
        size_t combined_len = carry_len + text_len;
        char *combined = (char *) malloc(combined_len + 1);
        if (!combined) {
            continue;
        }
        if (carry_len > 0) {
            memcpy(combined, carry_buf, carry_len);
        }
        if (text_len > 0) {
            memcpy(combined + carry_len, text, text_len);
        }
        combined[combined_len] = '\0';

        size_t emit_len = combined_len;
        carry_len = 0;

        if (i < n_tokens - 1 && combined_len > 0) {
            unsigned char last1 = (unsigned char) combined[combined_len - 1];
            if (last1 >= 0xC0) {
                carry_len = 1;
                carry_buf[0] = combined[combined_len - 1];
                emit_len = combined_len - 1;
            } else if (combined_len >= 2) {
                unsigned char last2 = (unsigned char) combined[combined_len - 2];
                if ((last2 & 0xE0) == 0xE0 && (last1 & 0xC0) == 0x80 && (last2 & 0xF0) != 0xF0) {
                    carry_len = 2;
                    carry_buf[0] = combined[combined_len - 2];
                    carry_buf[1] = combined[combined_len - 1];
                    emit_len = combined_len - 2;
                } else if ((last2 & 0xF0) == 0xF0) {
                    if (combined_len >= 3) {
                        unsigned char last3 = (unsigned char) combined[combined_len - 3];
                        if ((last3 & 0xF0) == 0xF0 && (last2 & 0xC0) == 0x80 && (last1 & 0xC0) == 0x80) {
                            carry_len = 3;
                            carry_buf[0] = combined[combined_len - 3];
                            carry_buf[1] = combined[combined_len - 2];
                            carry_buf[2] = combined[combined_len - 1];
                            emit_len = combined_len - 3;
                        }
                    } else {
                        carry_len = combined_len;
                        memcpy(carry_buf, combined, combined_len);
                        emit_len = 0;
                    }
                }
            }
        }

        jstring text_str = to_jstring_utf8_n(env, combined, emit_len);
        free(combined);
        if (!text_str) {
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            }
            continue;
        }

        jobject token_obj = (*env)->NewObject(env, g_token_class, token_ctor,
                                             text_str,
                                             (jfloat) token_data.p,
                                             (jlong) token_data.t0,
                                             (jlong) token_data.t1);
        (*env)->DeleteLocalRef(env, text_str);

        if (token_obj) {
            (*env)->SetObjectArrayElement(env, result, idx++, token_obj);
            (*env)->DeleteLocalRef(env, token_obj);
        }
    }

    if (idx < valid_count) {
        jobjectArray trimmed_result = (*env)->NewObjectArray(env, idx, g_token_class, NULL);
        if (trimmed_result) {
            for (int i = 0; i < idx; i++) {
                jobject item = (*env)->GetObjectArrayElement(env, result, i);
                (*env)->SetObjectArrayElement(env, trimmed_result, i, item);
                (*env)->DeleteLocalRef(env, item);
            }
            (*env)->DeleteLocalRef(env, result);
            return trimmed_result;
        }
    }

    return result;
}

JNIEXPORT jlong JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_getTextSegmentT0(JNIEnv *env, jobject thiz,jlong context_ptr, jint index) {
    UNUSED(env);
    UNUSED(thiz);
    struct whisper_context *context = (struct whisper_context *) context_ptr;
    if (!context) {
        LOGW("Whisper context pointer is NULL in getTextSegmentT0");
        return 0;
    }
    const int64_t t0 = whisper_full_get_segment_t0(context, index);
    return (jlong)t0;
}

JNIEXPORT jlong JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_getTextSegmentT1(JNIEnv *env, jobject thiz,jlong context_ptr, jint index) {
    UNUSED(env);
    UNUSED(thiz);
    struct whisper_context *context = (struct whisper_context *) context_ptr;
    if (!context) {
        LOGW("Whisper context pointer is NULL in getTextSegmentT1");
        return 0;
    }
    const int64_t t1 = whisper_full_get_segment_t1(context, index);
    return (jlong)t1;
}

JNIEXPORT jstring JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_getSystemInfo(
        JNIEnv *env, jobject thiz
) {
    UNUSED(thiz);
    const char *sysinfo = whisper_print_system_info();
    return to_jstring_utf8(env, sysinfo);
}

JNIEXPORT jstring JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_benchMemcpy(JNIEnv *env, jobject thiz,
                                                                      jint n_threads) {
    UNUSED(thiz);
    const char *bench_ggml_memcpy = whisper_bench_memcpy_str(n_threads);
    return to_jstring_utf8(env, bench_ggml_memcpy);
}

JNIEXPORT jstring JNICALL
Java_com_whispercpp_java_whisper_WhisperLib_benchGgmlMulMat(JNIEnv *env, jobject thiz,
                                                                          jint n_threads) {
    UNUSED(thiz);
    const char *bench_ggml_mul_mat = whisper_bench_ggml_mul_mat_str(n_threads);
    return to_jstring_utf8(env, bench_ggml_mul_mat);
}
