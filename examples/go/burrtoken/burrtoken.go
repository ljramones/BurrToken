// Package burrtoken calls BurrToken's native library, libburrtoken, through cgo.
//
// Build with the library's folder on the linker path, for example
//
//	CGO_LDFLAGS="-L$LIB -Wl,-rpath,$LIB" go run . model.gguf
//
// A goroutine can move between operating-system threads, and libburrtoken needs every calling thread to be
// attached. Each call therefore locks its goroutine to the current thread, attaches that thread if needed and
// makes the call there.
package burrtoken

/*
#cgo CFLAGS: -I${SRCDIR}/../../../native/include
#cgo LDFLAGS: -lburrtoken
#include "burrtoken.h"

static burr_thread *burr_go_thread(burr_runtime *runtime) {
    burr_thread *thread = burr_current_thread(runtime);
    return thread != NULL ? thread : burr_attach(runtime);
}
*/
import "C"

import (
	"errors"
	"fmt"
	"runtime"
	"unsafe"
)

// Encode options.
type Options struct {
	AddBOS           bool
	ParseSpecial     bool
	SkipMissingBytes bool
}

func (o Options) flags() C.int32_t {
	var f C.int32_t
	if o.AddBOS {
		f |= C.BURR_ADD_BOS
	}
	if o.ParseSpecial {
		f |= C.BURR_PARSE_SPECIAL
	}
	if o.SkipMissingBytes {
		f |= C.BURR_SKIP_MISSING_BYTES
	}
	return f
}

// Error is a call that libburrtoken refused. Status is one of the BURR_ codes in burrtoken.h.
type Error struct {
	Status  int
	Message string
}

func (e *Error) Error() string { return fmt.Sprintf("%s (status %d)", e.Message, e.Status) }

// Library is the native runtime. Create one per process with Start.
type Library struct {
	runtime *C.burr_runtime
}

// Start creates the runtime.
func Start() (*Library, error) {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	thread := C.burr_start()
	if thread == nil {
		return nil, errors.New("could not start the BurrToken runtime")
	}
	if C.burr_abi_version(thread) != C.BURR_ABI_VERSION {
		return nil, errors.New("unexpected libburrtoken ABI version")
	}
	return &Library{runtime: C.burr_runtime_of(thread)}, nil
}

// call runs f on a thread attached to the runtime and turns a failure status into an *Error.
func (l *Library) call(f func(thread *C.burr_thread) C.int) error {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	thread := C.burr_go_thread(l.runtime)
	if thread == nil {
		return errors.New("could not attach this thread to the BurrToken runtime")
	}
	status := f(thread)
	if status == C.BURR_OK {
		return nil
	}
	var message [512]C.char
	var length C.int64_t
	if C.burr_last_error(thread, &message[0], C.int64_t(len(message)), &length) != C.BURR_OK {
		length = 0
	}
	return &Error{Status: int(status), Message: C.GoStringN(&message[0], C.int(length))}
}

// bytes calls a function that fills a byte buffer, growing the buffer when it is too small.
func (l *Library) bytes(f func(thread *C.burr_thread, out *C.char, capacity C.int64_t, length *C.int64_t) C.int) ([]byte, error) {
	out := make([]byte, 256)
	var length C.int64_t
	err := l.call(func(thread *C.burr_thread) C.int {
		status := f(thread, (*C.char)(unsafe.Pointer(&out[0])), C.int64_t(len(out)), &length)
		if status == C.BURR_BUFFER_TOO_SMALL {
			out = make([]byte, int(length))
			status = f(thread, (*C.char)(unsafe.Pointer(unsafe.SliceData(out))), C.int64_t(len(out)), &length)
		}
		return status
	})
	if err != nil {
		return nil, err
	}
	return out[:length], nil
}

// BuildInfo describes the loaded library.
func (l *Library) BuildInfo() (string, error) {
	b, err := l.bytes(func(t *C.burr_thread, out *C.char, capacity C.int64_t, length *C.int64_t) C.int {
		return C.burr_build_info(t, out, capacity, length)
	})
	return string(b), err
}

// OpenGGUF reads the tokenizer settings of a GGUF file; the weights are never read.
func (l *Library) OpenGGUF(path string) (*Tokenizer, error) {
	cpath := append([]byte(path), 0)
	var handle C.burr_tokenizer
	err := l.call(func(t *C.burr_thread) C.int {
		return C.burr_open_gguf(t, (*C.char)(unsafe.Pointer(&cpath[0])), nil, &handle)
	})
	if err != nil {
		return nil, err
	}
	return &Tokenizer{library: l, handle: handle}, nil
}

// Tokenizer is one tokenizer. Any number of goroutines may use it at once.
type Tokenizer struct {
	library *Library
	handle  C.burr_tokenizer
}

// Close releases the tokenizer.
func (t *Tokenizer) Close() error {
	return t.library.call(func(th *C.burr_thread) C.int { return C.burr_close(th, t.handle) })
}

// DefinitionID names the exact tokenizer definition.
func (t *Tokenizer) DefinitionID() (string, error) {
	b, err := t.library.bytes(func(th *C.burr_thread, out *C.char, capacity C.int64_t, length *C.int64_t) C.int {
		return C.burr_definition_id(th, t.handle, out, capacity, length)
	})
	return string(b), err
}

func (t *Tokenizer) value(get func(th *C.burr_thread, out *C.int32_t) C.int) (int, error) {
	var out C.int32_t
	err := t.library.call(func(th *C.burr_thread) C.int { return get(th, &out) })
	return int(out), err
}

// EncoderPath reports which encoder runs: REFERENCE, SCALAR or VECTOR.
func (t *Tokenizer) EncoderPath() (string, error) {
	path, err := t.value(func(th *C.burr_thread, out *C.int32_t) C.int { return C.burr_encoder_path(th, t.handle, out) })
	return [...]string{"REFERENCE", "SCALAR", "VECTOR"}[path], err
}

// VocabularySize is the number of token IDs.
func (t *Tokenizer) VocabularySize() (int, error) {
	return t.value(func(th *C.burr_thread, out *C.int32_t) C.int { return C.burr_vocabulary_size(th, t.handle, out) })
}

// SpecialTokens returns the BOS and EOS token IDs.
func (t *Tokenizer) SpecialTokens() (bos, eos int, err error) {
	var b, e C.int32_t
	err = t.library.call(func(th *C.burr_thread) C.int { return C.burr_special_tokens(th, t.handle, &b, &e) })
	return int(b), int(e), err
}

type encodeFunc func(th *C.burr_thread, text *C.char, length C.int64_t, flags C.int32_t, ids *C.int32_t, capacity C.int64_t, count *C.int64_t) C.int

func (l *Library) encode(f encodeFunc, text string, options Options) ([]int32, error) {
	data := []byte(text)
	ids := make([]int32, len(data)+2)
	var count C.int64_t
	err := l.call(func(th *C.burr_thread) C.int {
		var textPointer *C.char
		if len(data) > 0 {
			textPointer = (*C.char)(unsafe.Pointer(&data[0]))
		}
		status := f(th, textPointer, C.int64_t(len(data)), options.flags(), (*C.int32_t)(unsafe.Pointer(&ids[0])), C.int64_t(len(ids)), &count)
		if status == C.BURR_BUFFER_TOO_SMALL {
			ids = make([]int32, int(count))
			status = f(th, textPointer, C.int64_t(len(data)), options.flags(), (*C.int32_t)(unsafe.Pointer(unsafe.SliceData(ids))), C.int64_t(len(ids)), &count)
		}
		return status
	})
	if err != nil {
		return nil, err
	}
	return ids[:count], nil
}

// Encode returns the token IDs for text, keeping nothing between calls.
func (t *Tokenizer) Encode(text string, options Options) ([]int32, error) {
	return t.library.encode(func(th *C.burr_thread, text *C.char, length C.int64_t, flags C.int32_t, ids *C.int32_t, capacity C.int64_t, count *C.int64_t) C.int {
		return C.burr_encode(th, t.handle, text, length, flags, ids, capacity, count)
	}, text, options)
}

// Decode returns the text for token IDs, with the tokenizer's space clean-up.
func (t *Tokenizer) Decode(ids []int32, renderSpecial bool) (string, error) {
	var flags C.int32_t
	if renderSpecial {
		flags = C.BURR_RENDER_SPECIAL
	}
	b, err := t.library.bytes(func(th *C.burr_thread, out *C.char, capacity C.int64_t, length *C.int64_t) C.int {
		return C.burr_decode(th, t.handle, (*C.int32_t)(unsafe.Pointer(unsafe.SliceData(ids))), C.int64_t(len(ids)), flags, out, capacity, length)
	})
	return string(b), err
}

// NewEncoder returns an encoder that remembers words until cleared: the same IDs, faster when texts repeat.
func (t *Tokenizer) NewEncoder() (*Encoder, error) {
	var handle C.burr_encoder
	err := t.library.call(func(th *C.burr_thread) C.int { return C.burr_encoder_new(th, t.handle, &handle) })
	if err != nil {
		return nil, err
	}
	return &Encoder{library: t.library, handle: handle}, nil
}

// Encoder is a remembering encoder. Calls on one encoder run one at a time.
type Encoder struct {
	library *Library
	handle  C.burr_encoder
}

// Encode returns the same IDs as Tokenizer.Encode.
func (e *Encoder) Encode(text string, options Options) ([]int32, error) {
	return e.library.encode(func(th *C.burr_thread, text *C.char, length C.int64_t, flags C.int32_t, ids *C.int32_t, capacity C.int64_t, count *C.int64_t) C.int {
		return C.burr_encoder_encode(th, e.handle, text, length, flags, ids, capacity, count)
	}, text, options)
}

// Clear forgets every remembered word.
func (e *Encoder) Clear() error {
	return e.library.call(func(th *C.burr_thread) C.int { return C.burr_encoder_clear(th, e.handle) })
}

// Close releases the encoder.
func (e *Encoder) Close() error {
	return e.library.call(func(th *C.burr_thread) C.int { return C.burr_encoder_free(th, e.handle) })
}
