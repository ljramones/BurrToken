"""BurrToken for Python, through the native library libburrtoken. Uses only the standard library (ctypes).

    from burrtoken import Library
    with Library().open_gguf("model.gguf") as tokenizer:
        ids = tokenizer.encode("Hello, world!", add_bos=True)
        text = tokenizer.decode(ids)

The library path comes from the argument, else the BURRTOKEN_LIB environment variable, else the default (scalar)
build in this repository's target/native/scalar. Each Python thread is attached to the native runtime on its first call.
"""

import ctypes
import os
import sys
import threading
from ctypes import POINTER, byref, c_char_p, c_int, c_int32, c_int64, c_void_p

ADD_BOS, PARSE_SPECIAL, SKIP_MISSING_BYTES = 1, 2, 4
RENDER_SPECIAL = 1
BUFFER_TOO_SMALL = 1
ABI_VERSION = 1
PATHS = {0: "REFERENCE", 1: "SCALAR", 2: "VECTOR"}


class BurrError(Exception):
    """A call that libburrtoken refused. status is one of the BURR_ codes in burrtoken.h."""

    def __init__(self, status, message):
        super().__init__(f"{message} (status {status})")
        self.status = status


def default_library():
    name = {"darwin": "libburrtoken.dylib", "win32": "libburrtoken.dll"}.get(sys.platform, "libburrtoken.so")
    root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    return os.path.join(root, "target", "native", "scalar", name)


_SIGNATURES = {
    "burr_start": ([], c_void_p),
    "burr_runtime_of": ([c_void_p], c_void_p),
    "burr_attach": ([c_void_p], c_void_p),
    "burr_current_thread": ([c_void_p], c_void_p),
    "burr_detach": ([c_void_p], c_int),
    "burr_stop": ([c_void_p], c_int),
    "burr_abi_version": ([c_void_p], c_int),
    "burr_library_version": ([c_void_p, c_char_p, c_int64, POINTER(c_int64)], c_int),
    "burr_build_info": ([c_void_p, c_char_p, c_int64, POINTER(c_int64)], c_int),
    "burr_last_error": ([c_void_p, c_char_p, c_int64, POINTER(c_int64)], c_int),
    "burr_open_gguf": ([c_void_p, c_char_p, c_char_p, POINTER(c_int64)], c_int),
    "burr_close": ([c_void_p, c_int64], c_int),
    "burr_definition_id": ([c_void_p, c_int64, c_char_p, c_int64, POINTER(c_int64)], c_int),
    "burr_vocabulary_size": ([c_void_p, c_int64, POINTER(c_int32)], c_int),
    "burr_special_tokens": ([c_void_p, c_int64, POINTER(c_int32), POINTER(c_int32)], c_int),
    "burr_is_end_of_generation": ([c_void_p, c_int64, c_int32, POINTER(c_int32)], c_int),
    "burr_encoder_path": ([c_void_p, c_int64, POINTER(c_int32)], c_int),
    "burr_encode": ([c_void_p, c_int64, c_char_p, c_int64, c_int32, POINTER(c_int32), c_int64, POINTER(c_int64)], c_int),
    "burr_decode": ([c_void_p, c_int64, POINTER(c_int32), c_int64, c_int32, c_char_p, c_int64, POINTER(c_int64)], c_int),
    "burr_token_bytes": ([c_void_p, c_int64, c_int32, c_int32, c_char_p, c_int64, POINTER(c_int64)], c_int),
    "burr_encoder_new": ([c_void_p, c_int64, POINTER(c_int64)], c_int),
    "burr_encoder_encode": ([c_void_p, c_int64, c_char_p, c_int64, c_int32, POINTER(c_int32), c_int64, POINTER(c_int64)], c_int),
    "burr_encoder_clear": ([c_void_p, c_int64], c_int),
    "burr_encoder_free": ([c_void_p, c_int64], c_int),
}


class Library:
    """A loaded libburrtoken and its runtime. Create one per process."""

    def __init__(self, path=None):
        self._lib = ctypes.CDLL(path or os.environ.get("BURRTOKEN_LIB") or default_library())
        for name, (arguments, result) in _SIGNATURES.items():
            function = getattr(self._lib, name)
            function.argtypes, function.restype = arguments, result
        first = self._lib.burr_start()
        if not first:
            raise BurrError(99, "Could not start the BurrToken runtime")
        self._runtime = self._lib.burr_runtime_of(first)
        self._local = threading.local()
        self._local.thread = first
        self._local.buffer = ctypes.create_string_buffer(256)
        if self._lib.burr_abi_version(first) != ABI_VERSION:
            raise BurrError(5, f"libburrtoken ABI {self._lib.burr_abi_version(first)}, expected {ABI_VERSION}")

    def thread(self):
        """The calling thread's burr_thread, attaching the thread on its first call."""
        thread = getattr(self._local, "thread", None)
        if thread is None:
            thread = self._lib.burr_current_thread(self._runtime) or self._lib.burr_attach(self._runtime)
            if not thread:
                raise BurrError(99, "Could not attach this thread to the BurrToken runtime")
            self._local.thread = thread
            self._local.buffer = ctypes.create_string_buffer(256)
        return thread

    def check(self, status):
        if status != 0:
            raise BurrError(status, self._text(self._lib.burr_last_error, check=False).decode("utf-8"))

    def bytes_from(self, function, *arguments):
        """Call a function that fills a byte buffer, growing the buffer when it is too small."""
        return self._text(function, *arguments)

    def _text(self, function, *arguments, check=True):
        thread = self.thread()
        buffer = self._local.buffer
        length = c_int64()
        status = function(thread, *arguments, buffer, len(buffer), byref(length))
        if status == BUFFER_TOO_SMALL:
            buffer = ctypes.create_string_buffer(max(length.value, 2 * len(buffer)))
            self._local.buffer = buffer
            status = function(thread, *arguments, buffer, len(buffer), byref(length))
        if check:
            self.check(status)
        elif status != 0:
            return b"unknown error"
        return buffer.raw[:length.value]

    def version(self):
        return self._text(self._lib.burr_library_version).decode("utf-8")

    def build_info(self):
        return self._text(self._lib.burr_build_info).decode("utf-8")

    def open_gguf(self, path, expected_id=None):
        """Read the tokenizer of a GGUF file. With expected_id, refuse any other definition."""
        handle = c_int64()
        self.check(self._lib.burr_open_gguf(self.thread(), os.fsencode(path),
                                            None if expected_id is None else expected_id.encode("utf-8"),
                                            byref(handle)))
        return Tokenizer(self, handle.value)


def _flags(add_bos, parse_special, skip_missing_bytes):
    return (ADD_BOS if add_bos else 0) | (PARSE_SPECIAL if parse_special else 0) | \
        (SKIP_MISSING_BYTES if skip_missing_bytes else 0)


def _utf8(text):
    return text if isinstance(text, (bytes, bytearray)) else text.encode("utf-8")


def _ids(library, function, handle, text, flags):
    data = _utf8(text)
    capacity = len(data) + 2
    ids = (c_int32 * capacity)()
    count = c_int64()
    status = function(library.thread(), handle, data, len(data), flags, ids, capacity, byref(count))
    if status == BUFFER_TOO_SMALL:
        ids = (c_int32 * count.value)()
        status = function(library.thread(), handle, data, len(data), flags, ids, count.value, byref(count))
    library.check(status)
    return ids[:count.value]


class Tokenizer:
    """One tokenizer. Any number of threads may use it at once. Close it, or use it in a with block."""

    def __init__(self, library, handle):
        self._library, self._lib, self.handle = library, library._lib, handle

    def __enter__(self):
        return self

    def __exit__(self, *exception):
        self.close()

    def close(self):
        if self.handle:
            handle, self.handle = self.handle, 0
            self._library.check(self._lib.burr_close(self._library.thread(), handle))

    def _int(self, function, *arguments):
        value = c_int32()
        self._library.check(function(self._library.thread(), self.handle, *arguments, byref(value)))
        return value.value

    @property
    def definition_id(self):
        return self._library.bytes_from(self._lib.burr_definition_id, self.handle).decode("utf-8")

    @property
    def vocabulary_size(self):
        return self._int(self._lib.burr_vocabulary_size)

    @property
    def encoder_path(self):
        return PATHS[self._int(self._lib.burr_encoder_path)]

    @property
    def special_tokens(self):
        bos, eos = c_int32(), c_int32()
        self._library.check(self._lib.burr_special_tokens(self._library.thread(), self.handle, byref(bos), byref(eos)))
        return bos.value, eos.value

    def is_end_of_generation(self, token):
        return self._int(self._lib.burr_is_end_of_generation, token) == 1

    def encode(self, text, add_bos=False, parse_special=False, skip_missing_bytes=False):
        """Token IDs for text (str, or UTF-8 bytes). Keeps nothing between calls."""
        return _ids(self._library, self._lib.burr_encode, self.handle, text,
                    _flags(add_bos, parse_special, skip_missing_bytes))

    def decode_bytes(self, ids, render_special=False):
        array = (c_int32 * len(ids))(*ids)
        return self._library.bytes_from(self._lib.burr_decode, self.handle, array, len(ids),
                                        RENDER_SPECIAL if render_special else 0)

    def decode(self, ids, render_special=False):
        """Text for token IDs, with the tokenizer's space clean-up; incomplete UTF-8 becomes U+FFFD."""
        return self.decode_bytes(ids, render_special).decode("utf-8")

    def token_bytes(self, token, render_special=False):
        """One token's exact bytes."""
        return self._library.bytes_from(self._lib.burr_token_bytes, self.handle, token,
                                        RENDER_SPECIAL if render_special else 0)

    def new_encoder(self):
        """An encoder that remembers words until cleared: faster when texts repeat, same IDs."""
        handle = c_int64()
        self._library.check(self._lib.burr_encoder_new(self._library.thread(), self.handle, byref(handle)))
        return Encoder(self._library, handle.value)


class Encoder:
    """A remembering encoder. Calls on one encoder run one at a time."""

    def __init__(self, library, handle):
        self._library, self._lib, self.handle = library, library._lib, handle

    def __enter__(self):
        return self

    def __exit__(self, *exception):
        self.close()

    def encode(self, text, add_bos=False, parse_special=False, skip_missing_bytes=False):
        return _ids(self._library, self._lib.burr_encoder_encode, self.handle, text,
                    _flags(add_bos, parse_special, skip_missing_bytes))

    def clear(self):
        """Forget every remembered word."""
        self._library.check(self._lib.burr_encoder_clear(self._library.thread(), self.handle))

    def close(self):
        if self.handle:
            handle, self.handle = self.handle, 0
            self._library.check(self._lib.burr_encoder_free(self._library.thread(), handle))
