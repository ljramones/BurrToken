/* Many threads sharing one tokenizer and one remembering encoder must get the IDs a single thread gets.
 *
 *   cc -std=c11 -I native/include native/check/threads.c -L "$LIB" -lburrtoken -Wl,-rpath,"$LIB" -lpthread -o threads
 *   ./threads model.gguf
 */
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "burrtoken.h"

#define THREADS 16
#define ROUNDS 400
#define TEXTS 4

static const char *const TEXT[TEXTS] = {
    "The quick brown fox jumps over the lazy dog, again and again, 1234567890 times.",
    "Ünïcödé text: 日本語のテキスト, emoji 🚀🔥, and symbols ∑∫√ mixed with ASCII.",
    "def encode(text):\n    return [ord(c) for c in text]  # code-like input\n",
    "<|start_header_id|>assistant<|end_header_id|>\n\nSure, here it is.<|eot_id|>",
};

static burr_runtime *runtime;
static burr_tokenizer tokenizer;
static burr_encoder shared;
static int32_t want[TEXTS][256];
static int64_t want_count[TEXTS];

static void *work(void *argument) {
    long seed = (long) argument;
    burr_thread *thread = burr_attach(runtime);
    if (thread == NULL) return (void *) 1;
    burr_encoder own;
    if (burr_encoder_new(thread, tokenizer, &own) != BURR_OK) return (void *) 1;
    long failures = 0;
    for (int round = 0; round < ROUNDS; round++) {
        int i = (int) ((seed + round) % TEXTS);
        int32_t ids[256];
        int64_t count = 0;
        int64_t length = (int64_t) strlen(TEXT[i]);
        burr_encoder encoders[] = {0, own, shared};
        for (int kind = 0; kind < 3; kind++) {
            int status = kind == 0
                ? burr_encode(thread, tokenizer, TEXT[i], length, BURR_ADD_BOS | BURR_PARSE_SPECIAL, ids, 256, &count)
                : burr_encoder_encode(thread, encoders[kind], TEXT[i], length, BURR_ADD_BOS | BURR_PARSE_SPECIAL, ids, 256, &count);
            if (status != BURR_OK || count != want_count[i] || memcmp(ids, want[i], (size_t) count * sizeof ids[0]) != 0) failures++;
        }
        if (round % 50 == 0 && burr_encoder_clear(thread, own) != BURR_OK) failures++;
    }
    if (burr_encoder_free(thread, own) != BURR_OK) failures++;
    if (burr_detach(thread) != 0) failures++;
    return (void *) failures;
}

int main(int argc, char **argv) {
    if (argc != 2) return 2;
    burr_thread *main_thread = burr_start();
    runtime = burr_runtime_of(main_thread);
    if (burr_open_gguf(main_thread, argv[1], NULL, &tokenizer) != BURR_OK) return 1;
    if (burr_encoder_new(main_thread, tokenizer, &shared) != BURR_OK) return 1;
    for (int i = 0; i < TEXTS; i++) {
        if (burr_encode(main_thread, tokenizer, TEXT[i], (int64_t) strlen(TEXT[i]), BURR_ADD_BOS | BURR_PARSE_SPECIAL,
                        want[i], 256, &want_count[i]) != BURR_OK) return 1;
    }
    pthread_t threads[THREADS];
    for (long t = 0; t < THREADS; t++) pthread_create(&threads[t], NULL, work, (void *) t);
    long failures = 0;
    for (int t = 0; t < THREADS; t++) {
        void *result;
        pthread_join(threads[t], &result);
        failures += (long) result;
    }
    printf("%d threads x %d rounds x 3 encoders: %ld failures\n", THREADS, ROUNDS, failures);
    burr_encoder_free(main_thread, shared);
    burr_close(main_thread, tokenizer);
    burr_stop(main_thread);
    return failures == 0 ? 0 : 1;
}
