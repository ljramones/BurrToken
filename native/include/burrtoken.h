/*
 * BurrToken C interface, ABI version 1.
 *
 * libburrtoken is the BurrToken Java library compiled ahead of time with GraalVM Native Image. It needs no JVM.
 * Token IDs are the same as the Java library's for the same tokenizer definition.
 *
 * Runtime and threads
 *   Call burr_start() once. It creates the runtime and returns a burr_thread for the calling thread. Every other
 *   function takes the calling thread's burr_thread as its first argument. Another thread gets its own with
 *   burr_attach(burr_runtime_of(thread)), or finds an existing one with burr_current_thread(). A burr_thread
 *   belongs to one operating-system thread and must not be used from another. burr_detach() releases one thread;
 *   burr_stop() shuts the runtime down and invalidates every handle.
 *
 * Handles
 *   Tokenizers and encoders are int64_t handles. 0 is never a valid handle. A closed or unknown handle is refused
 *   with BURR_INVALID_ARGUMENT. A tokenizer can be used from any number of threads at once. Calls on one encoder
 *   are serialized, so it is safe but slower to share an encoder between threads.
 *
 * Text and buffers
 *   Text is UTF-8 with an explicit byte length and need not end with NUL. Malformed UTF-8 is refused with
 *   BURR_MALFORMED_INPUT; it is never replaced. Paths and expected IDs are NUL-terminated UTF-8.
 *   The caller owns every buffer. Each output call first stores the size it needs (IDs or bytes) in its length
 *   argument. If the buffer is too small it writes nothing else and returns BURR_BUFFER_TOO_SMALL, so the caller
 *   can grow the buffer and call again. Output text is not NUL-terminated.
 *   For the supported byte-level BPE tokenizers, an ID buffer of (text length + 2) entries is always enough.
 *
 * Errors
 *   Every int-returning function except burr_abi_version returns BURR_OK or a status below.
 *   burr_last_error() returns the message of the last failed call on the calling thread.
 */
#ifndef BURRTOKEN_H
#define BURRTOKEN_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define BURR_ABI_VERSION 1

/* The calling thread's context and the runtime. The struct names are GraalVM's isolate types, so these
   declarations agree with the header that Native Image generates. */
typedef struct __graal_isolatethread_t burr_thread;
typedef struct __graal_isolate_t burr_runtime;

typedef int64_t burr_tokenizer;
typedef int64_t burr_encoder;

enum {
    BURR_OK = 0,
    BURR_BUFFER_TOO_SMALL = 1,
    BURR_INVALID_ARGUMENT = 2,
    BURR_MALFORMED_INPUT = 3,
    BURR_IO_ERROR = 4,
    BURR_UNSUPPORTED = 5,
    BURR_INVALID_DEFINITION = 6,
    BURR_UNREPRESENTABLE_INPUT = 7,
    BURR_UNKNOWN_ID = 8,
    BURR_LIMIT_EXCEEDED = 9,
    BURR_INCOMPATIBLE_OPTIONS = 10,
    BURR_IDENTITY_MISMATCH = 11,
    BURR_INTERNAL_ERROR = 99
};

/* Encode flags. */
enum {
    BURR_ADD_BOS = 1,            /* Put the tokenizer's BOS token first. */
    BURR_PARSE_SPECIAL = 2,      /* Turn special-token text such as <|eot_id|> into its single ID. */
    BURR_SKIP_MISSING_BYTES = 4  /* Drop bytes the vocabulary has no token for instead of refusing the text. */
};

/* Decode and token-bytes flags. */
enum {
    BURR_RENDER_SPECIAL = 1      /* Include the text of special tokens. */
};

/* Values reported by burr_encoder_path. */
enum {
    BURR_PATH_REFERENCE = 0,     /* The general reference encoder. */
    BURR_PATH_SCALAR = 1,        /* The packed encoder without the Vector API. */
    BURR_PATH_VECTOR = 2         /* The packed encoder with the Vector API. */
};

/* Runtime and threads. burr_start, burr_attach and burr_current_thread return NULL on failure;
   burr_detach and burr_stop return 0 on success. */
burr_thread *burr_start(void);
burr_runtime *burr_runtime_of(burr_thread *thread);
burr_thread *burr_attach(burr_runtime *runtime);
burr_thread *burr_current_thread(burr_runtime *runtime);
int burr_detach(burr_thread *thread);
int burr_stop(burr_thread *thread);

/* Library. */
int burr_abi_version(burr_thread *thread);
int burr_library_version(burr_thread *thread, char *out, int64_t capacity, int64_t *length);
int burr_build_info(burr_thread *thread, char *out, int64_t capacity, int64_t *length);
int burr_last_error(burr_thread *thread, char *out, int64_t capacity, int64_t *length);

/* Tokenizers. burr_open_gguf reads only the tokenizer settings of a GGUF file, never its weights.
   expected_id may be NULL; otherwise the tokenizer must have exactly that definition ID, or the call
   returns BURR_IDENTITY_MISMATCH. */
int burr_open_gguf(burr_thread *thread, const char *path, const char *expected_id, burr_tokenizer *out);
int burr_close(burr_thread *thread, burr_tokenizer tokenizer);
int burr_definition_id(burr_thread *thread, burr_tokenizer tokenizer, char *out, int64_t capacity, int64_t *length);
int burr_vocabulary_size(burr_thread *thread, burr_tokenizer tokenizer, int32_t *out);
int burr_special_tokens(burr_thread *thread, burr_tokenizer tokenizer, int32_t *bos, int32_t *eos);
int burr_is_end_of_generation(burr_thread *thread, burr_tokenizer tokenizer, int32_t id, int32_t *out);
int burr_encoder_path(burr_thread *thread, burr_tokenizer tokenizer, int32_t *out);

/* Encoding and decoding. burr_encode keeps nothing between calls. burr_decode applies the tokenizer's
   space clean-up and replaces incomplete UTF-8 with U+FFFD; burr_token_bytes gives one token's exact bytes. */
int burr_encode(burr_thread *thread, burr_tokenizer tokenizer, const char *text, int64_t length, int32_t flags,
                int32_t *ids, int64_t capacity, int64_t *count);
int burr_decode(burr_thread *thread, burr_tokenizer tokenizer, const int32_t *ids, int64_t count, int32_t flags,
                char *out, int64_t capacity, int64_t *length);
int burr_token_bytes(burr_thread *thread, burr_tokenizer tokenizer, int32_t id, int32_t flags,
                     char *out, int64_t capacity, int64_t *length);

/* Remembering encoders. An encoder remembers the words it has encoded until burr_encoder_clear or
   burr_encoder_free, which is faster when texts repeat. It gives the same IDs as burr_encode. */
int burr_encoder_new(burr_thread *thread, burr_tokenizer tokenizer, burr_encoder *out);
int burr_encoder_encode(burr_thread *thread, burr_encoder encoder, const char *text, int64_t length, int32_t flags,
                        int32_t *ids, int64_t capacity, int64_t *count);
int burr_encoder_clear(burr_thread *thread, burr_encoder encoder);
int burr_encoder_free(burr_thread *thread, burr_encoder encoder);

#ifdef __cplusplus
}
#endif

#endif
