// Dump each vocabulary item's raw bytes with special rendering off and on.
#include "ggml-backend.h"
#include "llama.h"
#include <cstdio>
#include <vector>

int main(int argc, char **argv) {
    if (argc != 2) return 2;
    llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
    ggml_backend_dev_t devices[] = {ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU), nullptr};
    auto params = llama_model_default_params();
    params.devices = devices;
    params.n_gpu_layers = 0;
    params.vocab_only = true;
    auto model = llama_model_load_from_file(argv[1], params);
    if (!model) return 1;
    auto vocab = llama_model_get_vocab(model);
    std::vector<char> bytes(128);
    for (int id = 0; id < llama_vocab_n_tokens(vocab); ++id) {
        for (bool render : {false, true}) {
            int n = llama_token_to_piece(vocab, id, bytes.data(), bytes.size(), 0, render);
            if (n < 0) {
                bytes.resize(-n);
                n = llama_token_to_piece(vocab, id, bytes.data(), bytes.size(), 0, render);
            }
            if (n < 0) return 1;
            for (int i = 0; i < n; ++i) std::printf("%02x", (unsigned char) bytes[i]);
            std::putchar('\n');
        }
    }
    llama_model_free(model);
}
