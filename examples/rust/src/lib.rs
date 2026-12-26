//! BurrToken for Rust, through the native library libburrtoken. Uses only the standard library.
//!
//! ```no_run
//! let library = burrtoken::Library::start()?;
//! let tokenizer = library.open_gguf("model.gguf")?;
//! let ids = tokenizer.encode("Hello, world!", burrtoken::Options { add_bos: true, ..Default::default() })?;
//! let text = tokenizer.decode(&ids, false)?;
//! # Ok::<(), burrtoken::Error>(())
//! ```
//!
//! Each thread is attached to the native runtime on its first call. Tokenizers and encoders borrow the
//! `Library`, so the runtime outlives them.

use std::ffi::{CString, c_char, c_int};
use std::fmt;
use std::path::Path;

mod ffi {
    use std::ffi::{c_char, c_int};

    #[repr(C)]
    pub struct Thread {
        _private: [u8; 0],
    }

    #[repr(C)]
    pub struct Runtime {
        _private: [u8; 0],
    }

    pub const OK: c_int = 0;
    pub const BUFFER_TOO_SMALL: c_int = 1;
    pub const ABI_VERSION: c_int = 1;

    unsafe extern "C" {
        pub fn burr_start() -> *mut Thread;
        pub fn burr_runtime_of(thread: *mut Thread) -> *mut Runtime;
        pub fn burr_attach(runtime: *mut Runtime) -> *mut Thread;
        pub fn burr_current_thread(runtime: *mut Runtime) -> *mut Thread;
        pub fn burr_stop(thread: *mut Thread) -> c_int;
        pub fn burr_abi_version(thread: *mut Thread) -> c_int;
        pub fn burr_build_info(
            thread: *mut Thread,
            out: *mut c_char,
            capacity: i64,
            length: *mut i64,
        ) -> c_int;
        pub fn burr_last_error(
            thread: *mut Thread,
            out: *mut c_char,
            capacity: i64,
            length: *mut i64,
        ) -> c_int;
        pub fn burr_open_gguf(
            thread: *mut Thread,
            path: *const c_char,
            expected_id: *const c_char,
            out: *mut i64,
        ) -> c_int;
        pub fn burr_close(thread: *mut Thread, tokenizer: i64) -> c_int;
        pub fn burr_definition_id(
            thread: *mut Thread,
            tokenizer: i64,
            out: *mut c_char,
            capacity: i64,
            length: *mut i64,
        ) -> c_int;
        pub fn burr_vocabulary_size(thread: *mut Thread, tokenizer: i64, out: *mut i32) -> c_int;
        pub fn burr_special_tokens(
            thread: *mut Thread,
            tokenizer: i64,
            bos: *mut i32,
            eos: *mut i32,
        ) -> c_int;
        pub fn burr_is_end_of_generation(
            thread: *mut Thread,
            tokenizer: i64,
            id: i32,
            out: *mut i32,
        ) -> c_int;
        pub fn burr_encoder_path(thread: *mut Thread, tokenizer: i64, out: *mut i32) -> c_int;
        pub fn burr_encode(
            thread: *mut Thread,
            tokenizer: i64,
            text: *const c_char,
            length: i64,
            flags: i32,
            ids: *mut i32,
            capacity: i64,
            count: *mut i64,
        ) -> c_int;
        pub fn burr_decode(
            thread: *mut Thread,
            tokenizer: i64,
            ids: *const i32,
            count: i64,
            flags: i32,
            out: *mut c_char,
            capacity: i64,
            length: *mut i64,
        ) -> c_int;
        pub fn burr_token_bytes(
            thread: *mut Thread,
            tokenizer: i64,
            id: i32,
            flags: i32,
            out: *mut c_char,
            capacity: i64,
            length: *mut i64,
        ) -> c_int;
        pub fn burr_encoder_new(thread: *mut Thread, tokenizer: i64, out: *mut i64) -> c_int;
        pub fn burr_encoder_encode(
            thread: *mut Thread,
            encoder: i64,
            text: *const c_char,
            length: i64,
            flags: i32,
            ids: *mut i32,
            capacity: i64,
            count: *mut i64,
        ) -> c_int;
        pub fn burr_encoder_clear(thread: *mut Thread, encoder: i64) -> c_int;
        pub fn burr_encoder_free(thread: *mut Thread, encoder: i64) -> c_int;
    }
}

/// A call that libburrtoken refused. `status` is one of the `BURR_` codes in burrtoken.h.
#[derive(Debug, Clone)]
pub struct Error {
    pub status: i32,
    pub message: String,
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{} (status {})", self.message, self.status)
    }
}

impl std::error::Error for Error {}

pub type Result<T> = std::result::Result<T, Error>;

/// Encode options.
#[derive(Clone, Copy, Debug, Default)]
pub struct Options {
    pub add_bos: bool,
    pub parse_special: bool,
    pub skip_missing_bytes: bool,
}

impl Options {
    fn flags(self) -> i32 {
        (self.add_bos as i32)
            | (self.parse_special as i32) << 1
            | (self.skip_missing_bytes as i32) << 2
    }
}

/// The native runtime. Create one per process; dropping it stops the runtime.
pub struct Library {
    runtime: *mut ffi::Runtime,
}

// The runtime may be used from any thread; each thread attaches itself before its first call.
unsafe impl Send for Library {}
unsafe impl Sync for Library {}

type Encode = unsafe extern "C" fn(
    *mut ffi::Thread,
    i64,
    *const c_char,
    i64,
    i32,
    *mut i32,
    i64,
    *mut i64,
) -> c_int;

impl Library {
    pub fn start() -> Result<Library> {
        let thread = unsafe { ffi::burr_start() };
        if thread.is_null() {
            return Err(Error {
                status: 99,
                message: "could not start the BurrToken runtime".into(),
            });
        }
        if unsafe { ffi::burr_abi_version(thread) } != ffi::ABI_VERSION {
            return Err(Error {
                status: 5,
                message: "unexpected libburrtoken ABI version".into(),
            });
        }
        Ok(Library {
            runtime: unsafe { ffi::burr_runtime_of(thread) },
        })
    }

    fn thread(&self) -> Result<*mut ffi::Thread> {
        let mut thread = unsafe { ffi::burr_current_thread(self.runtime) };
        if thread.is_null() {
            thread = unsafe { ffi::burr_attach(self.runtime) };
        }
        if thread.is_null() {
            return Err(Error {
                status: 99,
                message: "could not attach this thread".into(),
            });
        }
        Ok(thread)
    }

    fn check(&self, thread: *mut ffi::Thread, status: c_int) -> Result<()> {
        if status == ffi::OK {
            return Ok(());
        }
        let mut message = [0u8; 512];
        let mut length = 0i64;
        let read = unsafe {
            ffi::burr_last_error(
                thread,
                message.as_mut_ptr().cast(),
                message.len() as i64,
                &mut length,
            )
        };
        let length = if read == ffi::OK { length as usize } else { 0 };
        Err(Error {
            status,
            message: String::from_utf8_lossy(&message[..length]).into_owned(),
        })
    }

    /// Calls a function that fills a byte buffer, growing the buffer when it is too small.
    fn bytes(
        &self,
        call: impl Fn(*mut ffi::Thread, *mut c_char, i64, *mut i64) -> c_int,
    ) -> Result<Vec<u8>> {
        let thread = self.thread()?;
        let mut out = vec![0u8; 256];
        let mut length = 0i64;
        let mut status = call(
            thread,
            out.as_mut_ptr().cast(),
            out.len() as i64,
            &mut length,
        );
        if status == ffi::BUFFER_TOO_SMALL {
            out.resize(length as usize, 0);
            status = call(
                thread,
                out.as_mut_ptr().cast(),
                out.len() as i64,
                &mut length,
            );
        }
        self.check(thread, status)?;
        out.truncate(length as usize);
        Ok(out)
    }

    fn text(
        &self,
        call: impl Fn(*mut ffi::Thread, *mut c_char, i64, *mut i64) -> c_int,
    ) -> Result<String> {
        String::from_utf8(self.bytes(call)?).map_err(|e| Error {
            status: 99,
            message: e.to_string(),
        })
    }

    fn encode(
        &self,
        encode: Encode,
        handle: i64,
        text: &str,
        options: Options,
    ) -> Result<Vec<i32>> {
        let thread = self.thread()?;
        let mut ids = vec![0i32; text.len() + 2];
        let mut count = 0i64;
        let call = |ids: &mut Vec<i32>, count: &mut i64| unsafe {
            encode(
                thread,
                handle,
                text.as_ptr().cast(),
                text.len() as i64,
                options.flags(),
                ids.as_mut_ptr(),
                ids.len() as i64,
                count,
            )
        };
        let mut status = call(&mut ids, &mut count);
        if status == ffi::BUFFER_TOO_SMALL {
            ids.resize(count as usize, 0);
            status = call(&mut ids, &mut count);
        }
        self.check(thread, status)?;
        ids.truncate(count as usize);
        Ok(ids)
    }

    /// Describes the loaded library: version, variant and revision.
    pub fn build_info(&self) -> Result<String> {
        self.text(|t, out, capacity, length| unsafe {
            ffi::burr_build_info(t, out, capacity, length)
        })
    }

    /// Reads the tokenizer settings of a GGUF file; the weights are never read.
    pub fn open_gguf(&self, path: impl AsRef<Path>) -> Result<Tokenizer<'_>> {
        let path =
            CString::new(path.as_ref().as_os_str().as_encoded_bytes()).map_err(|_| Error {
                status: 2,
                message: "path contains a NUL byte".into(),
            })?;
        let thread = self.thread()?;
        let mut handle = 0i64;
        self.check(thread, unsafe {
            ffi::burr_open_gguf(thread, path.as_ptr(), std::ptr::null(), &mut handle)
        })?;
        Ok(Tokenizer {
            library: self,
            handle,
        })
    }
}

impl Drop for Library {
    fn drop(&mut self) {
        if let Ok(thread) = self.thread() {
            unsafe { ffi::burr_stop(thread) };
        }
    }
}

/// One tokenizer. Any number of threads may use it at once.
pub struct Tokenizer<'a> {
    library: &'a Library,
    handle: i64,
}

impl<'a> Tokenizer<'a> {
    fn value(
        &self,
        get: unsafe extern "C" fn(*mut ffi::Thread, i64, *mut i32) -> c_int,
    ) -> Result<i32> {
        let thread = self.library.thread()?;
        let mut out = 0i32;
        self.library
            .check(thread, unsafe { get(thread, self.handle, &mut out) })?;
        Ok(out)
    }

    /// Names the exact tokenizer definition.
    pub fn definition_id(&self) -> Result<String> {
        self.library.text(|t, out, capacity, length| unsafe {
            ffi::burr_definition_id(t, self.handle, out, capacity, length)
        })
    }

    /// Which encoder runs: "REFERENCE", "SCALAR" or "VECTOR".
    pub fn encoder_path(&self) -> Result<&'static str> {
        Ok(["REFERENCE", "SCALAR", "VECTOR"][self.value(ffi::burr_encoder_path)? as usize])
    }

    pub fn vocabulary_size(&self) -> Result<i32> {
        self.value(ffi::burr_vocabulary_size)
    }

    /// The BOS and EOS token IDs.
    pub fn special_tokens(&self) -> Result<(i32, i32)> {
        let thread = self.library.thread()?;
        let (mut bos, mut eos) = (0i32, 0i32);
        self.library.check(thread, unsafe {
            ffi::burr_special_tokens(thread, self.handle, &mut bos, &mut eos)
        })?;
        Ok((bos, eos))
    }

    pub fn is_end_of_generation(&self, id: i32) -> Result<bool> {
        let thread = self.library.thread()?;
        let mut out = 0i32;
        self.library.check(thread, unsafe {
            ffi::burr_is_end_of_generation(thread, self.handle, id, &mut out)
        })?;
        Ok(out == 1)
    }

    /// Token IDs for text. Keeps nothing between calls.
    pub fn encode(&self, text: &str, options: Options) -> Result<Vec<i32>> {
        self.library
            .encode(ffi::burr_encode, self.handle, text, options)
    }

    /// Text for token IDs, with the tokenizer's space clean-up; incomplete UTF-8 becomes U+FFFD.
    pub fn decode(&self, ids: &[i32], render_special: bool) -> Result<String> {
        self.library.text(|t, out, capacity, length| unsafe {
            ffi::burr_decode(
                t,
                self.handle,
                ids.as_ptr(),
                ids.len() as i64,
                render_special as i32,
                out,
                capacity,
                length,
            )
        })
    }

    /// One token's exact bytes.
    pub fn token_bytes(&self, id: i32, render_special: bool) -> Result<Vec<u8>> {
        self.library.bytes(|t, out, capacity, length| unsafe {
            ffi::burr_token_bytes(
                t,
                self.handle,
                id,
                render_special as i32,
                out,
                capacity,
                length,
            )
        })
    }

    /// An encoder that remembers words until cleared: the same IDs, faster when texts repeat.
    pub fn new_encoder(&self) -> Result<Encoder<'a>> {
        let thread = self.library.thread()?;
        let mut handle = 0i64;
        self.library.check(thread, unsafe {
            ffi::burr_encoder_new(thread, self.handle, &mut handle)
        })?;
        Ok(Encoder {
            library: self.library,
            handle,
        })
    }
}

impl Drop for Tokenizer<'_> {
    fn drop(&mut self) {
        if let Ok(thread) = self.library.thread() {
            unsafe { ffi::burr_close(thread, self.handle) };
        }
    }
}

/// A remembering encoder. Calls on one encoder run one at a time.
pub struct Encoder<'a> {
    library: &'a Library,
    handle: i64,
}

impl Encoder<'_> {
    /// The same IDs as `Tokenizer::encode`.
    pub fn encode(&self, text: &str, options: Options) -> Result<Vec<i32>> {
        self.library
            .encode(ffi::burr_encoder_encode, self.handle, text, options)
    }

    /// Forgets every remembered word.
    pub fn clear(&self) -> Result<()> {
        let thread = self.library.thread()?;
        self.library.check(thread, unsafe {
            ffi::burr_encoder_clear(thread, self.handle)
        })
    }
}

impl Drop for Encoder<'_> {
    fn drop(&mut self) {
        if let Ok(thread) = self.library.thread() {
            unsafe { ffi::burr_encoder_free(thread, self.handle) };
        }
    }
}
