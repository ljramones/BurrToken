// BurrToken from C++: encode and decode three texts with the tokenizer of a GGUF file.
//
//   c++ -std=c++20 -I../../native/include example.cpp -L"$LIB" -lburrtoken -Wl,-rpath,"$LIB" -o example
//   ./example model.gguf
#include <iostream>
#include <string_view>

#include "burrtoken.hpp"

int main(int argc, char **argv) {
    if (argc != 2) {
        std::cerr << "usage: " << argv[0] << " model.gguf\n";
        return 2;
    }
    constexpr std::string_view texts[] = {
        "Hello, world!",
        "BurrToken turns text into token IDs: 日本語, emoji 🚀, and code like x += 1;",
        "<|start_header_id|>user<|end_header_id|>\n\nHi there<|eot_id|>",
    };
    try {
        burrtoken::Runtime runtime;
        burrtoken::Tokenizer tokenizer = runtime.open_gguf(argv[1]);
        burrtoken::Encoder encoder = tokenizer.new_encoder();
        auto [bos, eos] = tokenizer.special_tokens();
        std::cout << "definition " << tokenizer.definition_id() << "\n"
                  << "path " << burrtoken::name(tokenizer.encoder_path()) << "\n"
                  << "vocabulary " << tokenizer.vocabulary_size() << " bos " << bos << " eos " << eos << "\n";

        bool same = true;
        burrtoken::Options options{.add_bos = true, .parse_special = true};
        for (std::string_view text : texts) {
            std::vector<int32_t> ids = tokenizer.encode(text, options);
            same = same && encoder.encode(text, options) == ids;
            std::cout << "ids";
            for (int32_t id : ids) std::cout << ' ' << id;
            std::cout << "\ntext " << tokenizer.decode(ids) << "\n";
        }
        std::cout << "remembering encoder gives the same IDs: " << (same ? "yes" : "no") << "\n";
    } catch (const burrtoken::Error &e) {
        std::cerr << e.what() << "\n";
        return 1;
    }
    return 0;
}
