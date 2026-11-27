#include "reader_quickjs.h"
#include "quickjs.h"
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

struct ReaderJS {
    JSRuntime *runtime;
    JSContext *context;
    ReaderJSBridge bridge;
    ReaderJSCancelled cancelled;
    void *opaque;
    int depth;
    int interrupted;
    int64_t deadline;
};

static int64_t now_ns(void) {
    struct timespec value;
    clock_gettime(CLOCK_MONOTONIC, &value);
    return (int64_t)value.tv_sec * 1000000000LL + value.tv_nsec;
}

static int interrupt(JSRuntime *runtime, void *opaque) {
    (void)runtime;
    ReaderJS *js = opaque;
    if (js->interrupted || now_ns() >= js->deadline || js->cancelled(js->opaque)) {
        js->interrupted = 1;
        return 1;
    }
    return 0;
}

static JSValue native_call(JSContext *context, JSValueConst self, int argc, JSValueConst *argv) {
    (void)self;
    ReaderJS *js = JS_GetContextOpaque(context);
    if (argc < 2) return JS_ThrowTypeError(context, "Missing reader bridge arguments");
    const char *method = JS_ToCString(context, argv[0]);
    const char *arguments = JS_ToCString(context, argv[1]);
    if (!method || !arguments) {
        JS_FreeCString(context, method); JS_FreeCString(context, arguments);
        return JS_EXCEPTION;
    }
    char *output = NULL;
    int64_t started = now_ns();
    int failed = js->bridge(js->opaque, method, arguments, &output);
    /* Network/UI bridge waits have their own cancellation and timeout policy. */
    js->deadline += now_ns() - started;
    JS_FreeCString(context, method); JS_FreeCString(context, arguments);
    JSValue value = failed ? JS_ThrowInternalError(context, "%s", output ? output : "Reader bridge failed")
                           : JS_NewString(context, output ? output : "null");
    free(output);
    return value;
}

ReaderJS *reader_js_new(ReaderJSBridge bridge, ReaderJSCancelled cancelled, void *opaque) {
    ReaderJS *js = calloc(1, sizeof(*js));
    if (!js) return NULL;
    js->bridge = bridge; js->cancelled = cancelled; js->opaque = opaque;
    js->runtime = JS_NewRuntime();
    if (!js->runtime) { free(js); return NULL; }
    JS_SetMemoryLimit(js->runtime, 64 * 1024 * 1024);
    JS_SetMaxStackSize(js->runtime, 1024 * 1024);
    js->context = JS_NewContext(js->runtime);
    if (!js->context) { JS_FreeRuntime(js->runtime); free(js); return NULL; }
    JS_SetContextOpaque(js->context, js);
    JS_SetInterruptHandler(js->runtime, interrupt, js);
    JSValue global = JS_GetGlobalObject(js->context);
    JS_SetPropertyStr(js->context, global, "__native", JS_NewCFunction(js->context, native_call, "__native", 2));
    JS_FreeValue(js->context, global);
    return js;
}

int reader_js_eval(ReaderJS *js, const char *script, size_t length, int timeout_ms, char **output, size_t *output_length) {
    *output = NULL; *output_length = 0;
    if (js->depth++ == 0) {
        js->deadline = now_ns() + (int64_t)timeout_ms * 1000000LL;
        js->interrupted = 0;
        JS_UpdateStackTop(js->runtime);
    }
    JSValue value = JS_Eval(js->context, script, length, "book-source", JS_EVAL_TYPE_GLOBAL);
    int failed = JS_IsException(value);
    if (failed) value = JS_GetException(js->context);
    const char *text;
    size_t size = 0;
    if (js->interrupted) {
        text = NULL;
        const char *message = "书源脚本执行超时或已取消";
        *output = strdup(message); size = strlen(message); failed = 1;
    } else {
        text = JS_ToCStringLen(js->context, &size, value);
        if (text && size <= 16 * 1024 * 1024) {
            *output = malloc(size + 1);
            if (*output) { memcpy(*output, text, size); (*output)[size] = 0; }
        }
        if (!*output) { const char *message = "书源脚本输出或内存超过限制"; *output = strdup(message); size = *output ? strlen(message) : 0; failed = 1; }
    }
    *output_length = size;
    JS_FreeCString(js->context, text);
    JS_FreeValue(js->context, value);
    js->depth--;
    return failed;
}

void reader_js_free_string(char *text) { free(text); }
void reader_js_free(ReaderJS *js) {
    if (!js) return;
    JS_FreeContext(js->context); JS_FreeRuntime(js->runtime); free(js);
}
