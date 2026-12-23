package org.dynamisengine.burrtoken;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.charset.CharsetDecoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Little-endian GGUF v2/v3 metadata only. Never allocate from an unchecked file length. */
final class GgufMetadata {
    private static final String PREFIX = "tokenizer.ggml.";
    private static final int UINT32 = 4, INT32 = 5, FLOAT32 = 6, BOOL = 7, STRING = 8, ARRAY = 9;
    private static final int[] WIDTH = {1, 1, 2, 2, 4, 4, 4, 1, 0, 0, 8, 8, 8};
    private final DataInputStream in;
    private final CharsetDecoder decoder = UTF_8.newDecoder();
    private final byte[] buffer = new byte[16384];
    private long remaining;

    static Map<String, Object> read(Path path) throws IOException {
        try (var channel = Files.newByteChannel(path)) {
            var in = new DataInputStream(new BufferedInputStream(Channels.newInputStream(channel), 65536));
            return new GgufMetadata(in, channel.size()).fields();
        }
    }

    private GgufMetadata(DataInputStream in, long size) {
        this.in = in;
        remaining = Math.min(size, 128L << 20);
    }

    private Map<String, Object> fields() throws IOException {
        check(integer() == 0x46554747);
        int version = integer();
        check(version == 2 || version == 3);
        length(Long.MAX_VALUE); // Tensor count. Stop after metadata regardless of tensor layout.
        int count = (int) length(65536);
        var seen = new HashSet<String>();
        var values = new HashMap<String, Object>();
        for (int i = 0; i < count; i++) {
            String key = text(65535);
            check(!key.isEmpty() && seen.add(key));
            int tag = integer();
            if (key.startsWith(PREFIX)) {
                String name = key.substring(PREFIX.length());
                values.put(name, field(name, tag));
            } else {
                skip(tag);
            }
        }
        return values;
    }

    private Object field(String name, int tag) throws IOException {
        return switch (name) {
            case "model", "pre" -> {
                check(tag == STRING);
                yield text(256);
            }
            case "tokens", "merges" -> {
                int n = array(tag, STRING, name.equals("tokens") ? 1 << 20 : 1_000_000);
                var entries = new String[n];
                for (int i = 0; i < n; i++) entries[i] = text(buffer.length);
                yield entries;
            }
            case "token_type", "suppress_tokens" -> {
                int n = array(tag, INT32, 1 << 20);
                int[] entries = new int[n];
                for (int i = 0; i < n; i++) entries[i] = integer();
                yield entries;
            }
            case "scores" -> {
                int n = array(tag, FLOAT32, 1 << 20);
                float[] scores = new float[n];
                for (int i = 0; i < n; i++) scores[i] = Float.intBitsToFloat(integer());
                yield scores;
            }
            case "bos_token_id", "eos_token_id", "cls_token_id", "seperator_token_id", "separator_token_id",
                    "unknown_token_id", "padding_token_id", "mask_token_id", "token_type_count" -> {
                check(tag == UINT32);
                yield integer();
            }
            case "add_space_prefix", "remove_extra_whitespaces", "add_bos_token", "add_eos_token",
                    "clean_spaces", "add_padding_token", "add_unknown_token", "add_sep_token" -> {
                check(tag == BOOL);
                reserve(1);
                int value = in.readUnsignedByte();
                check(value <= 1);
                yield value == 1;
            }
            default -> throw new IOException("Unsupported GGUF tokenizer field");
        };
    }

    private int array(int tag, int element, int limit) throws IOException {
        check(tag == ARRAY && integer() == element);
        int count = (int) length(limit);
        check(count * (element == STRING ? 8L : WIDTH[element]) <= remaining);
        return count;
    }

    private void skip(int tag) throws IOException {
        long count = 1;
        if (tag == ARRAY) {
            tag = integer();
            count = length(1 << 24);
        }
        check(tag >= 0 && tag < WIDTH.length && tag != ARRAY);
        if (tag == STRING) {
            for (long i = 0; i < count; i++) discard(length(remaining));
        } else {
            discard(count * WIDTH[tag]);
        }
    }

    private void discard(long bytes) throws IOException {
        reserve(bytes);
        in.skipNBytes(bytes);
    }

    private String text(int limit) throws IOException {
        int size = (int) length(limit);
        reserve(size);
        byte[] bytes = size <= buffer.length ? buffer : new byte[size];
        in.readFully(bytes, 0, size);
        return decoder.decode(ByteBuffer.wrap(bytes, 0, size)).toString();
    }

    private int integer() throws IOException {
        reserve(4);
        return Integer.reverseBytes(in.readInt());
    }

    private long length(long max) throws IOException {
        reserve(8);
        long value = Long.reverseBytes(in.readLong());
        check(value >= 0 && value <= max);
        return value;
    }

    private void reserve(long bytes) throws IOException {
        check(bytes <= remaining);
        remaining -= bytes;
    }

    static void check(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid or unsupported GGUF tokenizer metadata");
    }
}
