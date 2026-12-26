/* BurrToken from C: encode and decode three texts with the tokenizer of a GGUF file.
 *
 *   cc -std=c11 -I../../native/include example.c -L"$LIB" -lburrtoken -Wl,-rpath,"$LIB" -o example
 *   ./example model.gguf
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "burrtoken.h"

static const char *const TEXTS[] = {
    "Hello, world!",
    "BurrToken turns text into token IDs: 日本語, emoji 🚀, and code like x += 1;",
    "<|start_header_id|>user<|end_header_id|>\n\nHi there<|eot_id|>",
};
static const char *const PATHS[] = {"REFERENCE", "SCALAR", "VECTOR"};

static burr_thread *thread;

/* Print the library's message for a failed call and stop. */
static void check(int status, const char *what) {
    if (status == BURR_OK) return;
    char message[512];
    int64_t length = 0;
    if (burr_last_error(thread, message, sizeof message, &length) != BURR_OK) length = 0;
    fprintf(stderr, "%s failed with status %d: %.*s\n", what, status, (int) length, message);
    exit(1);
}

int main(int argc, char **argv) {
    if (argc != 2) {
        fprintf(stderr, "usage: %s model.gguf\n", argv[0]);
        return 2;
    }
    thread = burr_start();
    if (thread == NULL) return 1;

    burr_tokenizer tokenizer;
    check(burr_open_gguf(thread, argv[1], NULL, &tokenizer), "open");

    char id[256];
    int64_t length;
    int32_t path, vocabulary, bos, eos;
    check(burr_definition_id(thread, tokenizer, id, sizeof id, &length), "definition ID");
    check(burr_encoder_path(thread, tokenizer, &path), "encoder path");
    check(burr_vocabulary_size(thread, tokenizer, &vocabulary), "vocabulary size");
    check(burr_special_tokens(thread, tokenizer, &bos, &eos), "special tokens");
    printf("definition %.*s\npath %s\nvocabulary %d bos %d eos %d\n", (int) length, id, PATHS[path], vocabulary, bos, eos);

    burr_encoder encoder;
    check(burr_encoder_new(thread, tokenizer, &encoder), "new encoder");
    int same = 1;
    for (size_t i = 0; i < sizeof TEXTS / sizeof TEXTS[0]; i++) {
        int64_t bytes = (int64_t) strlen(TEXTS[i]), count, again;
        int64_t capacity = bytes + 2; /* always enough for byte-level BPE */
        int32_t *ids = malloc((size_t) capacity * sizeof *ids), *remembered = malloc((size_t) capacity * sizeof *ids);
        check(burr_encode(thread, tokenizer, TEXTS[i], bytes, BURR_ADD_BOS | BURR_PARSE_SPECIAL, ids, capacity, &count), "encode");
        check(burr_encoder_encode(thread, encoder, TEXTS[i], bytes, BURR_ADD_BOS | BURR_PARSE_SPECIAL, remembered, capacity, &again), "encode");
        same &= again == count && memcmp(ids, remembered, (size_t) count * sizeof *ids) == 0;

        printf("ids");
        for (int64_t j = 0; j < count; j++) printf(" %d", ids[j]);

        int status = burr_decode(thread, tokenizer, ids, count, 0, NULL, 0, &length);
        if (status != BURR_BUFFER_TOO_SMALL) check(status, "decode size");
        char *text = malloc((size_t) length + 1);
        check(burr_decode(thread, tokenizer, ids, count, 0, text, length, &length), "decode");
        printf("\ntext %.*s\n", (int) length, text);
        free(text);
        free(ids);
        free(remembered);
    }
    printf("remembering encoder gives the same IDs: %s\n", same ? "yes" : "no");

    check(burr_encoder_free(thread, encoder), "free encoder");
    check(burr_close(thread, tokenizer), "close");
    return burr_stop(thread);
}
