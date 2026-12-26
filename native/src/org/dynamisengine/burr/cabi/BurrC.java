package org.dynamisengine.burr.cabi;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.dynamisengine.burr.EncodeOptions;
import org.dynamisengine.burr.TokenEncoder;
import org.dynamisengine.burr.Tokenizer;
import org.dynamisengine.burr.TokenizerFailure;
import org.graalvm.nativeimage.Isolate;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.function.CEntryPoint.Builtin;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CConst;
import org.graalvm.nativeimage.c.type.CIntPointer;
import org.graalvm.nativeimage.c.type.CLongPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;

/**
 * The C interface of libburrtoken. native/include/burrtoken.h is its public description; keep the two in step.
 *
 * <p>Every function returns a status code and never lets a Java exception reach the caller. Handles are numbers that
 * name objects in a table, so a closed or made-up handle is refused rather than followed. The caller owns every
 * buffer: when one is too small, the call writes nothing, reports the size it needs and returns BUFFER_TOO_SMALL.
 */
final class BurrC {
    static final int ABI_VERSION = 1;

    static final int OK = 0, BUFFER_TOO_SMALL = 1, INVALID_ARGUMENT = 2, MALFORMED_INPUT = 3, IO_ERROR = 4,
            UNSUPPORTED = 5, INVALID_DEFINITION = 6, UNREPRESENTABLE_INPUT = 7, UNKNOWN_ID = 8, LIMIT_EXCEEDED = 9,
            INCOMPATIBLE_OPTIONS = 10, IDENTITY_MISMATCH = 11, INTERNAL_ERROR = 99;

    static final int ADD_BOS = 1, PARSE_SPECIAL = 2, SKIP_MISSING_BYTES = 4, RENDER_SPECIAL = 1;
    static final int PATH_REFERENCE = 0, PATH_SCALAR = 1, PATH_VECTOR = 2;

    private static final ConcurrentHashMap<Long, Object> HANDLES = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT_HANDLE = new AtomicLong();
    private static final ThreadLocal<String> LAST_ERROR = new ThreadLocal<>();

    private BurrC() {}

    /** A refused call: the status code and the message burr_last_error reports. */
    private static final class Failure extends Exception {
        final int status;

        Failure(int status, String message) {
            super(message, null, false, false);
            this.status = status;
        }
    }

    /** One remembering encoder. Calls on it are serialized, so sharing a handle between threads is safe. */
    private record Encoder(TokenEncoder encoder) {}

    // Runtime and threads. These are GraalVM's own isolate functions under BurrToken names.

    @CEntryPoint(builtin = Builtin.CREATE_ISOLATE, name = "burr_start")
    static native IsolateThread start();

    @CEntryPoint(builtin = Builtin.GET_ISOLATE, name = "burr_runtime_of")
    static native Isolate runtimeOf(IsolateThread thread);

    @CEntryPoint(builtin = Builtin.ATTACH_THREAD, name = "burr_attach")
    static native IsolateThread attach(Isolate runtime);

    @CEntryPoint(builtin = Builtin.GET_CURRENT_THREAD, name = "burr_current_thread")
    static native IsolateThread currentThread(Isolate runtime);

    @CEntryPoint(builtin = Builtin.DETACH_THREAD, name = "burr_detach")
    static native int detach(IsolateThread thread);

    @CEntryPoint(builtin = Builtin.TEAR_DOWN_ISOLATE, name = "burr_stop")
    static native int stop(IsolateThread thread);

    // Library.

    @CEntryPoint(name = "burr_abi_version")
    static int abiVersion(IsolateThread thread) { return ABI_VERSION; }

    @CEntryPoint(name = "burr_library_version")
    static int libraryVersion(IsolateThread thread, CCharPointer out, long capacity, CLongPointer length) {
        try {
            return writeBytes(BuildInfo.VERSION.getBytes(StandardCharsets.UTF_8), out, capacity, length);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_build_info")
    static int buildInfo(IsolateThread thread, CCharPointer out, long capacity, CLongPointer length) {
        try {
            String info = "BurrToken " + BuildInfo.VERSION + " native " + BuildInfo.VARIANT + " revision "
                    + BuildInfo.REVISION + " built with " + System.getProperty("java.vm.version", "unknown");
            return writeBytes(info.getBytes(StandardCharsets.UTF_8), out, capacity, length);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_last_error")
    static int lastError(IsolateThread thread, CCharPointer out, long capacity, CLongPointer length) {
        try {
            String message = LAST_ERROR.get();
            byte[] bytes = (message == null ? "" : message).getBytes(StandardCharsets.UTF_8);
            if (length.isNull()) return INVALID_ARGUMENT;
            length.write(bytes.length);
            if (capacity < bytes.length) return BUFFER_TOO_SMALL;
            copyOut(bytes, out);
            return OK;
        } catch (Throwable e) {
            return INTERNAL_ERROR;
        }
    }

    // Tokenizers.

    @CEntryPoint(name = "burr_open_gguf")
    static int openGguf(IsolateThread thread, @CConst CCharPointer path, @CConst CCharPointer expectedId, CLongPointer out) {
        try {
            if (path.isNull()) throw invalid("Missing path");
            if (out.isNull()) throw invalid("Missing output handle");
            var definition = GgufTokenizer.read(Path.of(CTypeConversion.utf8ToJavaString(path)));
            Tokenizer tokenizer = expectedId.isNull() ? Tokenizer.prepare(definition)
                    : Tokenizer.prepare(definition, CTypeConversion.utf8ToJavaString(expectedId));
            out.write(register(tokenizer));
            return OK;
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_close")
    static int close(IsolateThread thread, long tokenizer) {
        try {
            release(tokenizer, Tokenizer.class, "tokenizer");
            return OK;
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_definition_id")
    static int definitionId(IsolateThread thread, long tokenizer, CCharPointer out, long capacity, CLongPointer length) {
        try {
            byte[] id = tokenizer(tokenizer).definitionId().getBytes(StandardCharsets.UTF_8);
            return writeBytes(id, out, capacity, length);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_vocabulary_size")
    static int vocabularySize(IsolateThread thread, long tokenizer, CIntPointer out) {
        try {
            return writeInt(tokenizer(tokenizer).vocabularySize(), out);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_special_tokens")
    static int specialTokens(IsolateThread thread, long tokenizer, CIntPointer bos, CIntPointer eos) {
        try {
            Tokenizer t = tokenizer(tokenizer);
            if (bos.isNull() || eos.isNull()) throw invalid("Missing output");
            bos.write(t.bosTokenId());
            eos.write(t.eosTokenId());
            return OK;
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_is_end_of_generation")
    static int isEndOfGeneration(IsolateThread thread, long tokenizer, int id, CIntPointer out) {
        try {
            return writeInt(tokenizer(tokenizer).isEndOfGeneration(id) ? 1 : 0, out);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_encoder_path")
    static int encoderPath(IsolateThread thread, long tokenizer, CIntPointer out) {
        try {
            int path = switch (tokenizer(tokenizer).encoderPath()) {
                case REFERENCE -> PATH_REFERENCE;
                case SCALAR -> PATH_SCALAR;
                case VECTOR -> PATH_VECTOR;
            };
            return writeInt(path, out);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_encode")
    static int encode(IsolateThread thread, long tokenizer, @CConst CCharPointer text, long length, int flags,
                      CIntPointer ids, long capacity, CLongPointer count) {
        try {
            Tokenizer t = tokenizer(tokenizer);
            return writeIds(t.encode(text(text, length), options(flags)), ids, capacity, count);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_decode")
    static int decode(IsolateThread thread, long tokenizer, @CConst CIntPointer ids, long count, int flags,
                      CCharPointer out, long capacity, CLongPointer length) {
        try {
            Tokenizer t = tokenizer(tokenizer);
            String text = t.decode(ids(ids, count), renderSpecial(flags));
            return writeBytes(text.getBytes(StandardCharsets.UTF_8), out, capacity, length);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_token_bytes")
    static int tokenBytes(IsolateThread thread, long tokenizer, int id, int flags, CCharPointer out, long capacity,
                          CLongPointer length) {
        try {
            return writeBytes(tokenizer(tokenizer).tokenBytes(id, renderSpecial(flags)), out, capacity, length);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    // Remembering encoders.

    @CEntryPoint(name = "burr_encoder_new")
    static int encoderNew(IsolateThread thread, long tokenizer, CLongPointer out) {
        try {
            Tokenizer t = tokenizer(tokenizer);
            if (out.isNull()) throw invalid("Missing output handle");
            out.write(register(new Encoder(t.newEncoder())));
            return OK;
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_encoder_encode")
    static int encoderEncode(IsolateThread thread, long encoder, @CConst CCharPointer text, long length, int flags,
                             CIntPointer ids, long capacity, CLongPointer count) {
        try {
            Encoder e = lookup(encoder, Encoder.class, "encoder");
            String input = text(text, length);
            EncodeOptions options = options(flags);
            int[] result;
            synchronized (e) {
                result = e.encoder().encode(input, options);
            }
            return writeIds(result, ids, capacity, count);
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_encoder_clear")
    static int encoderClear(IsolateThread thread, long encoder) {
        try {
            Encoder e = lookup(encoder, Encoder.class, "encoder");
            synchronized (e) {
                e.encoder().clear();
            }
            return OK;
        } catch (Throwable e) {
            return fail(e);
        }
    }

    @CEntryPoint(name = "burr_encoder_free")
    static int encoderFree(IsolateThread thread, long encoder) {
        try {
            Encoder e = release(encoder, Encoder.class, "encoder");
            synchronized (e) {
                e.encoder().clear();
            }
            return OK;
        } catch (Throwable e) {
            return fail(e);
        }
    }

    // Helpers.

    private static long register(Object value) {
        long handle = NEXT_HANDLE.incrementAndGet();
        HANDLES.put(handle, value);
        return handle;
    }

    private static Tokenizer tokenizer(long handle) throws Failure {
        return lookup(handle, Tokenizer.class, "tokenizer");
    }

    private static <T> T lookup(long handle, Class<T> type, String name) throws Failure {
        Object value = HANDLES.get(handle);
        if (!type.isInstance(value)) throw invalid("Unknown or closed " + name + " handle " + handle);
        return type.cast(value);
    }

    private static <T> T release(long handle, Class<T> type, String name) throws Failure {
        T value = lookup(handle, type, name);
        if (!HANDLES.remove(handle, value)) throw invalid("Unknown or closed " + name + " handle " + handle);
        return value;
    }

    private static Failure invalid(String message) {
        return new Failure(INVALID_ARGUMENT, message);
    }

    private static EncodeOptions options(int flags) throws Failure {
        if ((flags & ~(ADD_BOS | PARSE_SPECIAL | SKIP_MISSING_BYTES)) != 0) throw invalid("Unknown encode flags " + flags);
        return new EncodeOptions((flags & ADD_BOS) != 0, (flags & PARSE_SPECIAL) != 0, (flags & SKIP_MISSING_BYTES) != 0);
    }

    private static boolean renderSpecial(int flags) throws Failure {
        if ((flags & ~RENDER_SPECIAL) != 0) throw invalid("Unknown decode flags " + flags);
        return flags == RENDER_SPECIAL;
    }

    /** Strict UTF-8: a malformed byte sequence is refused with its byte offset, never replaced. */
    private static String text(CCharPointer text, long length) throws Failure {
        if (length < 0) throw invalid("Negative text length");
        if (length == 0) return "";
        if (text.isNull()) throw invalid("Missing text");
        if (length > Integer.MAX_VALUE - 8) throw new Failure(LIMIT_EXCEEDED, "Text longer than 2 GiB");
        ByteBuffer in = CTypeConversion.asByteBuffer(text, (int) length);
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer chars = CharBuffer.allocate((int) length);
        var result = decoder.decode(in, chars, true);
        if (result.isError()) throw new Failure(MALFORMED_INPUT, "Text is not valid UTF-8 at byte " + in.position());
        decoder.flush(chars);
        return chars.flip().toString();
    }

    private static int[] ids(CIntPointer ids, long count) throws Failure {
        if (count < 0) throw invalid("Negative ID count");
        if (count > Integer.MAX_VALUE / 4) throw new Failure(LIMIT_EXCEEDED, "Too many IDs");
        int[] result = new int[(int) count];
        if (count == 0) return result;
        if (ids.isNull()) throw invalid("Missing IDs");
        CTypeConversion.asByteBuffer(ids, result.length * 4).order(ByteOrder.nativeOrder()).asIntBuffer().get(result);
        return result;
    }

    private static int writeInt(int value, CIntPointer out) throws Failure {
        if (out.isNull()) throw invalid("Missing output");
        out.write(value);
        return OK;
    }

    private static int writeIds(int[] values, CIntPointer ids, long capacity, CLongPointer count) throws Failure {
        if (count.isNull()) throw invalid("Missing count");
        count.write(values.length);
        if (capacity < values.length) {
            LAST_ERROR.set("ID buffer holds " + capacity + " IDs; " + values.length + " needed");
            return BUFFER_TOO_SMALL;
        }
        if (values.length == 0) return OK;
        if (ids.isNull()) throw invalid("Missing ID buffer");
        if (values.length <= Integer.MAX_VALUE / 4) {
            CTypeConversion.asByteBuffer(ids, values.length * 4).order(ByteOrder.nativeOrder()).asIntBuffer().put(values);
        } else {
            for (int i = 0; i < values.length; i++) ids.write(i, values[i]);
        }
        return OK;
    }

    private static int writeBytes(byte[] bytes, CCharPointer out, long capacity, CLongPointer length) throws Failure {
        if (length.isNull()) throw invalid("Missing length");
        length.write(bytes.length);
        if (capacity < bytes.length) {
            LAST_ERROR.set("Buffer holds " + capacity + " bytes; " + bytes.length + " needed");
            return BUFFER_TOO_SMALL;
        }
        if (bytes.length > 0 && out.isNull()) throw invalid("Missing output buffer");
        copyOut(bytes, out);
        return OK;
    }

    private static void copyOut(byte[] bytes, CCharPointer out) {
        if (bytes.length > 0) CTypeConversion.asByteBuffer(out, bytes.length).put(bytes);
    }

    private static int fail(Throwable e) {
        int status;
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (e instanceof Failure f) {
            status = f.status;
        } else if (e instanceof GgufTokenizer.Unusable u) {
            status = u.unsupported ? UNSUPPORTED : INVALID_DEFINITION;
        } else if (e instanceof TokenizerFailure f) {
            status = switch (f.code()) {
                case INVALID_DEFINITION -> INVALID_DEFINITION;
                case IDENTITY_MISMATCH -> IDENTITY_MISMATCH;
                case UNSUPPORTED_RULE -> UNSUPPORTED;
                case INCOMPATIBLE_OPTIONS -> INCOMPATIBLE_OPTIONS;
                case MALFORMED_INPUT -> MALFORMED_INPUT;
                case UNKNOWN_ID -> UNKNOWN_ID;
                case LIMIT_EXCEEDED -> LIMIT_EXCEEDED;
                case INVALID_STREAM_STATE -> INVALID_ARGUMENT;
                case UNREPRESENTABLE_INPUT -> UNREPRESENTABLE_INPUT;
            };
            if (f.position() >= 0) message += " (position " + f.position() + ")";
        } else if (e instanceof IOException) {
            status = IO_ERROR;
            message = e.getClass().getSimpleName() + ": " + message;
        } else if (e instanceof OutOfMemoryError) {
            status = LIMIT_EXCEEDED;
            message = "Out of memory";
        } else {
            status = INTERNAL_ERROR;
            message = e.getClass().getName() + ": " + message;
        }
        LAST_ERROR.set(message);
        return status;
    }
}
