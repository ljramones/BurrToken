package org.dynamisengine.burr.cabi;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.dynamisengine.burr.TokenizerDefinition;

/**
 * Reads the tokenizer settings of a GGUF file and nothing else. It stops after the key-value header, so the model
 * weights are never read. Every length in the file is checked before anything is allocated for it.
 */
final class GgufTokenizer {
    /** Settings passed on to {@link TokenizerDefinition}, which refuses any value it does not support. */
    private static final List<String> FLAGS = List.of("add_bos_token", "add_eos_token", "add_sep_token",
            "add_space_prefix", "remove_extra_whitespaces", "clean_spaces");
    private static final String PREFIX = "tokenizer.ggml.";
    private static final int MAX_KEYS = 1 << 20;
    private static final int MAX_KEY_BYTES = 1 << 16;
    private static final int MAX_STRING_BYTES = 64 << 20;
    private static final int MAX_ARRAY = 1 << 22;
    private static final int MAX_DEPTH = 4;

    private GgufTokenizer() {}

    /** A file that is not a usable GGUF tokenizer. The message names the problem. */
    static final class Unusable extends Exception {
        final boolean unsupported;

        Unusable(String message, boolean unsupported) {
            super(message);
            this.unsupported = unsupported;
        }
    }

    static TokenizerDefinition read(Path path) throws IOException, Unusable {
        try (var in = new Reader(new BufferedInputStream(Files.newInputStream(path), 1 << 20))) {
            if (in.u32() != 0x46554747L) throw new Unusable("Not a GGUF file", false);
            long version = in.u32();
            if (version < 2 || version > 3) throw new Unusable("Unsupported GGUF version " + version, true);
            in.u64(); // tensor count: tensors are never read
            long keys = in.u64();
            if (keys < 0 || keys > MAX_KEYS) throw new Unusable("Too many GGUF keys", false);
            Map<String, Object> kv = new TreeMap<>();
            for (long i = 0; i < keys; i++) {
                String key = in.string(MAX_KEY_BYTES);
                int type = in.i32();
                if (key.startsWith(PREFIX)) kv.put(key.substring(PREFIX.length()), in.value(type, 0));
                else in.skip(type, 0);
            }
            return definition(kv);
        }
    }

    private static TokenizerDefinition definition(Map<String, Object> kv) throws Unusable {
        String model = text(kv, "model");
        if (!"gpt2".equals(model)) throw new Unusable("Unsupported tokenizer model " + model, true);
        String pre = text(kv, "pre");
        String[] tokens = strings(kv, "tokens"), merges = strings(kv, "merges");
        long[] types = integers(kv, "token_type");
        if (types.length != tokens.length) throw new Unusable("Token types do not match the vocabulary", false);
        int[] tokenTypes = new int[types.length];
        for (int i = 0; i < types.length; i++) tokenTypes[i] = Math.toIntExact(types[i]);
        var flags = new TreeMap<String, Boolean>();
        for (String name : FLAGS) {
            Object value = kv.get(name);
            if (value == null) continue;
            if (!(value instanceof Boolean b)) throw new Unusable("Setting " + name + " is not a boolean", false);
            flags.put(name, b);
        }
        return new TokenizerDefinition(model, pre, flags, tokens, tokenTypes, merges, id(kv, "bos_token_id"), id(kv, "eos_token_id"));
    }

    private static String text(Map<String, Object> kv, String key) throws Unusable {
        if (kv.get(key) instanceof String s) return s;
        throw new Unusable("Missing tokenizer setting " + key, false);
    }

    private static String[] strings(Map<String, Object> kv, String key) throws Unusable {
        if (kv.get(key) instanceof String[] s) return s;
        throw new Unusable("Missing tokenizer list " + key, false);
    }

    private static long[] integers(Map<String, Object> kv, String key) throws Unusable {
        if (kv.get(key) instanceof long[] v) return v;
        throw new Unusable("Missing tokenizer list " + key, false);
    }

    private static int id(Map<String, Object> kv, String key) throws Unusable {
        if (kv.get(key) instanceof Long v && v >= 0 && v <= Integer.MAX_VALUE) return v.intValue();
        throw new Unusable("Missing tokenizer setting " + key, false);
    }

    /** Little-endian GGUF reader with checked lengths. */
    private static final class Reader implements AutoCloseable {
        private final InputStream in;
        private final byte[] eight = new byte[8];

        Reader(InputStream in) { this.in = in; }

        private void fill(byte[] b, int n) throws IOException {
            if (in.readNBytes(b, 0, n) != n) throw new EOFException("GGUF header ends early");
        }

        private long little(int n) throws IOException {
            fill(eight, n);
            long v = 0;
            for (int i = n - 1; i >= 0; i--) v = (v << 8) | (eight[i] & 0xff);
            return v;
        }

        long u32() throws IOException { return little(4); }
        int i32() throws IOException { return (int) little(4); }
        long u64() throws IOException { return little(8); }

        private int length(long limit) throws IOException, Unusable {
            long n = u64();
            if (n < 0 || n > limit) throw new Unusable("GGUF length out of range", false);
            return (int) n;
        }

        String string(int limit) throws IOException, Unusable {
            byte[] b = new byte[length(limit)];
            fill(b, b.length);
            return new String(b, StandardCharsets.UTF_8);
        }

        private static int width(int type) {
            return switch (type) {
                case 0, 1, 7 -> 1;
                case 2, 3 -> 2;
                case 4, 5, 6 -> 4;
                case 10, 11, 12 -> 8;
                default -> 0;
            };
        }

        Object value(int type, int depth) throws IOException, Unusable {
            switch (type) {
                case 0: return (long) (byte) little(1);
                case 1: return little(1);
                case 2: return (long) (short) little(2);
                case 3: return little(2);
                case 4: return little(4);
                case 5: return (long) (int) little(4);
                case 6: return (double) Float.intBitsToFloat((int) little(4));
                case 7: return little(1) != 0;
                case 8: return string(MAX_STRING_BYTES);
                case 10: case 11: return little(8);
                case 12: return Double.longBitsToDouble(little(8));
                case 9: {
                    if (depth >= MAX_DEPTH) throw new Unusable("GGUF arrays nest too deeply", false);
                    int element = i32();
                    int n = length(MAX_ARRAY);
                    if (element == 8) {
                        String[] a = new String[n];
                        for (int i = 0; i < n; i++) a[i] = string(MAX_STRING_BYTES);
                        return a;
                    }
                    if (element == 9) {
                        for (int i = 0; i < n; i++) skip(element, depth + 1);
                        return null;
                    }
                    if (width(element) == 0) throw new Unusable("Unknown GGUF type " + element, false);
                    if (element == 6 || element == 7 || element == 12) {
                        in.skipNBytes((long) n * width(element));
                        return null;
                    }
                    long[] a = new long[n];
                    for (int i = 0; i < n; i++) a[i] = (Long) value(element, depth + 1);
                    return a;
                }
                default: throw new Unusable("Unknown GGUF type " + type, false);
            }
        }

        void skip(int type, int depth) throws IOException, Unusable {
            if (type == 8) {
                in.skipNBytes(length(MAX_STRING_BYTES));
            } else if (type == 9) {
                if (depth >= MAX_DEPTH) throw new Unusable("GGUF arrays nest too deeply", false);
                int element = i32();
                int n = length(MAX_ARRAY);
                if (element == 8 || element == 9) {
                    for (int i = 0; i < n; i++) skip(element, depth + 1);
                } else if (width(element) == 0) {
                    throw new Unusable("Unknown GGUF type " + element, false);
                } else {
                    in.skipNBytes((long) n * width(element));
                }
            } else if (width(type) == 0) {
                throw new Unusable("Unknown GGUF type " + type, false);
            } else {
                in.skipNBytes(width(type));
            }
        }

        @Override
        public void close() throws IOException { in.close(); }
    }
}
