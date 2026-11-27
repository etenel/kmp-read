#ifndef READER_QUICKJS_H
#define READER_QUICKJS_H
#include <stddef.h>
typedef struct ReaderJS ReaderJS;
/* Callback results are allocated with strdup; the engine always frees them. */
typedef int (*ReaderJSBridge)(void *, const char *, const char *, char **);
typedef int (*ReaderJSCancelled)(void *);
ReaderJS *reader_js_new(ReaderJSBridge bridge, ReaderJSCancelled cancelled, void *opaque);
int reader_js_eval(ReaderJS *js, const char *script, size_t length, int timeout_ms, char **output, size_t *output_length);
void reader_js_free_string(char *text);
void reader_js_free(ReaderJS *js);
#endif
