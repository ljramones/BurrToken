// BurrToken for C++20: a header-only wrapper over the C interface in native/include/burrtoken.h.
// Failures throw burrtoken::Error. Each thread is attached to the runtime on its first call.
#pragma once

#include <cstdint>
#include <span>
#include <stdexcept>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

#include "burrtoken.h"

namespace burrtoken {

class Error : public std::runtime_error {
public:
    Error(int status, const std::string &message)
        : std::runtime_error(message + " (status " + std::to_string(status) + ")"), status_(status) {}
    int status() const noexcept { return status_; }

private:
    int status_;
};

enum class Path { Reference = BURR_PATH_REFERENCE, Scalar = BURR_PATH_SCALAR, Vector = BURR_PATH_VECTOR };

inline const char *name(Path path) {
    switch (path) {
        case Path::Reference: return "REFERENCE";
        case Path::Scalar: return "SCALAR";
        case Path::Vector: return "VECTOR";
    }
    return "UNKNOWN";
}

struct Options {
    bool add_bos = false;
    bool parse_special = false;
    bool skip_missing_bytes = false;

    int32_t flags() const {
        return (add_bos ? BURR_ADD_BOS : 0) | (parse_special ? BURR_PARSE_SPECIAL : 0) |
               (skip_missing_bytes ? BURR_SKIP_MISSING_BYTES : 0);
    }
};

class Tokenizer;

// The runtime. Create one per process; it stops the runtime when destroyed, after its tokenizers are gone.
class Runtime {
public:
    Runtime() : first_(burr_start()) {
        if (first_ == nullptr) throw Error(BURR_INTERNAL_ERROR, "Could not start the BurrToken runtime");
        runtime_ = burr_runtime_of(first_);
        if (burr_abi_version(first_) != BURR_ABI_VERSION) throw Error(BURR_UNSUPPORTED, "Unexpected libburrtoken ABI");
    }
    ~Runtime() { burr_stop(thread()); }
    Runtime(const Runtime &) = delete;
    Runtime &operator=(const Runtime &) = delete;

    // The calling thread's context, attaching the thread if needed.
    burr_thread *thread() const {
        burr_thread *thread = burr_current_thread(runtime_);
        if (thread == nullptr) thread = burr_attach(runtime_);
        if (thread == nullptr) throw Error(BURR_INTERNAL_ERROR, "Could not attach this thread");
        return thread;
    }

    void check(int status) const {
        if (status != BURR_OK) throw Error(status, last_error());
    }

    std::string last_error() const {
        char message[512];
        int64_t length = 0;
        if (burr_last_error(thread(), message, sizeof message, &length) != BURR_OK) return "unknown error";
        return std::string(message, static_cast<size_t>(length));
    }

    // Calls a function that fills a byte buffer, growing the buffer when it is too small.
    template <typename Call>
    std::string bytes(Call call) const {
        std::string out(256, '\0');
        int64_t length = 0;
        int status = call(thread(), out.data(), static_cast<int64_t>(out.size()), &length);
        if (status == BURR_BUFFER_TOO_SMALL) {
            out.resize(static_cast<size_t>(length));
            status = call(thread(), out.data(), static_cast<int64_t>(out.size()), &length);
        }
        check(status);
        out.resize(static_cast<size_t>(length));
        return out;
    }

    std::string build_info() const { return bytes(burr_build_info); }

    Tokenizer open_gguf(const std::string &path) const;

private:
    burr_thread *first_;
    burr_runtime *runtime_;
};

// A remembering encoder: same IDs as Tokenizer::encode, faster when texts repeat.
class Encoder {
public:
    Encoder(const Runtime &runtime, burr_encoder handle) : runtime_(&runtime), handle_(handle) {}
    ~Encoder() { if (handle_ != 0) burr_encoder_free(runtime_->thread(), handle_); }
    Encoder(Encoder &&other) noexcept : runtime_(other.runtime_), handle_(std::exchange(other.handle_, 0)) {}
    Encoder(const Encoder &) = delete;
    Encoder &operator=(const Encoder &) = delete;

    std::vector<int32_t> encode(std::string_view text, Options options = {}) const;
    void clear() const { runtime_->check(burr_encoder_clear(runtime_->thread(), handle_)); }

private:
    const Runtime *runtime_;
    burr_encoder handle_;
};

namespace detail {
template <typename Encode>
std::vector<int32_t> ids(const Runtime &runtime, Encode encode, int64_t handle, std::string_view text, Options options) {
    std::vector<int32_t> ids(text.size() + 2);
    int64_t count = 0;
    int status = encode(runtime.thread(), handle, text.data(), static_cast<int64_t>(text.size()), options.flags(),
                        ids.data(), static_cast<int64_t>(ids.size()), &count);
    if (status == BURR_BUFFER_TOO_SMALL) {
        ids.resize(static_cast<size_t>(count));
        status = encode(runtime.thread(), handle, text.data(), static_cast<int64_t>(text.size()), options.flags(),
                        ids.data(), static_cast<int64_t>(ids.size()), &count);
    }
    runtime.check(status);
    ids.resize(static_cast<size_t>(count));
    return ids;
}
}  // namespace detail

inline std::vector<int32_t> Encoder::encode(std::string_view text, Options options) const {
    return detail::ids(*runtime_, burr_encoder_encode, handle_, text, options);
}

// One tokenizer. Any number of threads may use it at once.
class Tokenizer {
public:
    Tokenizer(const Runtime &runtime, burr_tokenizer handle) : runtime_(&runtime), handle_(handle) {}
    ~Tokenizer() { if (handle_ != 0) burr_close(runtime_->thread(), handle_); }
    Tokenizer(Tokenizer &&other) noexcept : runtime_(other.runtime_), handle_(std::exchange(other.handle_, 0)) {}
    Tokenizer(const Tokenizer &) = delete;
    Tokenizer &operator=(const Tokenizer &) = delete;

    std::string definition_id() const {
        return runtime_->bytes([&](burr_thread *t, char *out, int64_t capacity, int64_t *length) {
            return burr_definition_id(t, handle_, out, capacity, length);
        });
    }
    Path encoder_path() const { return static_cast<Path>(value(burr_encoder_path)); }
    int32_t vocabulary_size() const { return value(burr_vocabulary_size); }
    std::pair<int32_t, int32_t> special_tokens() const {
        int32_t bos = 0, eos = 0;
        runtime_->check(burr_special_tokens(runtime_->thread(), handle_, &bos, &eos));
        return {bos, eos};
    }
    bool is_end_of_generation(int32_t id) const {
        int32_t out = 0;
        runtime_->check(burr_is_end_of_generation(runtime_->thread(), handle_, id, &out));
        return out == 1;
    }

    std::vector<int32_t> encode(std::string_view text, Options options = {}) const {
        return detail::ids(*runtime_, burr_encode, handle_, text, options);
    }
    std::string decode(std::span<const int32_t> ids, bool render_special = false) const {
        return runtime_->bytes([&](burr_thread *t, char *out, int64_t capacity, int64_t *length) {
            return burr_decode(t, handle_, ids.data(), static_cast<int64_t>(ids.size()),
                               render_special ? BURR_RENDER_SPECIAL : 0, out, capacity, length);
        });
    }
    std::string token_bytes(int32_t id, bool render_special = false) const {
        return runtime_->bytes([&](burr_thread *t, char *out, int64_t capacity, int64_t *length) {
            return burr_token_bytes(t, handle_, id, render_special ? BURR_RENDER_SPECIAL : 0, out, capacity, length);
        });
    }
    Encoder new_encoder() const {
        burr_encoder encoder = 0;
        runtime_->check(burr_encoder_new(runtime_->thread(), handle_, &encoder));
        return Encoder(*runtime_, encoder);
    }

private:
    int32_t value(int (*get)(burr_thread *, burr_tokenizer, int32_t *)) const {
        int32_t out = 0;
        runtime_->check(get(runtime_->thread(), handle_, &out));
        return out;
    }

    const Runtime *runtime_;
    burr_tokenizer handle_;
};

inline Tokenizer Runtime::open_gguf(const std::string &path) const {
    burr_tokenizer handle = 0;
    check(burr_open_gguf(thread(), path.c_str(), nullptr, &handle));
    return Tokenizer(*this, handle);
}

}  // namespace burrtoken
