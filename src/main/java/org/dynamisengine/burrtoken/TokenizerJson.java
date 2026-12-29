package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Bounded dependency-free reader for tokenizer.json. No file contents in diagnostics. */
final class TokenizerJson {
    private final String text;
    private int pos, nodes;

    private TokenizerJson(String text) { this.text = text; }

    /** A parsed file and the SHA-256 of the exact bytes it was parsed from. */
    record Parsed(Object value, String sha256) { }

    static Object read(Path file) throws IOException {
        return readSource(file).value();
    }

    static Parsed readSource(Path file) throws IOException {
        int limit = 64 << 20;
        try (var input = Files.newInputStream(file)) {
            byte[] bytes = input.readNBytes(limit + 1);
            check(bytes.length <= limit);
            var parser = new TokenizerJson(UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
            if (parser.peek() == 0xfeff) parser.pos++;
            Object value = parser.value(0);
            parser.space();
            check(parser.pos == parser.text.length());
            return new Parsed(value, sha256(bytes));
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    static void check(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid or unsupported tokenizer.json");
    }

    /**
     * Refuse a setting, naming its key path. Paths are built from schema names; a key taken from the file is shown
     * only when it is a short ASCII identifier, so diagnostics never carry other file contents.
     */
    static void check(boolean valid, String path, String diagnosis) throws IOException {
        if (!valid) throw new IOException("Unsupported tokenizer.json setting " + path + ": " + diagnosis);
    }

    static String key(String parent, String key) {
        String shown = key.matches("[A-Za-z0-9_]{1,64}") ? key : "<unprintable key>";
        return parent.isEmpty() ? shown : parent + "." + shown;
    }

    private int peek() { return pos == text.length() ? -1 : text.charAt(pos); }

    private boolean take(char c) {
        if (peek() != c) return false;
        pos++;
        return true;
    }

    private void space() {
        while (take(' ') || take('\t') || take('\r') || take('\n')) { }
    }

    private Object value(int depth) throws IOException {
        check(depth <= 32 && ++nodes <= 4_000_000);
        space();
        if (take('{')) {
            Map<String, Object> map = new HashMap<>();
            space();
            if (take('}')) return map;
            do {
                space();
                String key = string();
                space();
                check(take(':') && !map.containsKey(key) && map.size() < 1 << 20);
                map.put(key, value(depth + 1));
                space();
            } while (take(','));
            check(take('}'));
            return map;
        }
        if (take('[')) {
            var list = new ArrayList<>();
            space();
            if (take(']')) return list;
            do {
                check(list.size() < 1 << 20);
                list.add(value(depth + 1));
                space();
            } while (take(','));
            check(take(']'));
            return list;
        }
        if (peek() == '"') return string();
        if (text.startsWith("null", pos)) { pos += 4; return null; }
        if (text.startsWith("true", pos)) { pos += 4; return true; }
        if (text.startsWith("false", pos)) { pos += 5; return false; }
        int start = pos;
        take('-');
        if (!take('0')) digits();
        boolean decimal = take('.');
        if (decimal) digits();
        if (take('e') || take('E')) {
            decimal = true;
            if (!take('+')) take('-');
            digits();
        }
        check(pos - start <= 64);
        try {
            if (!decimal) return Integer.valueOf(text.substring(start, pos));
            double number = Double.parseDouble(text.substring(start, pos));
            check(Double.isFinite(number));
            return number;
        } catch (NumberFormatException bad) {
            throw new IOException("Invalid tokenizer number");
        }
    }

    private void digits() throws IOException {
        int start = pos;
        while (peek() >= '0' && peek() <= '9') pos++;
        check(pos != start);
    }

    private String string() throws IOException {
        check(take('"'));
        var result = new StringBuilder();
        while (!take('"')) {
            check(peek() >= 32 && result.length() < 16384);
            char c = text.charAt(pos++);
            if (c == '\\') {
                check(peek() >= 0);
                c = switch (text.charAt(pos++)) {
                    case '"', '\\', '/' -> text.charAt(pos - 1);
                    case 'b' -> '\b';
                    case 'f' -> '\f';
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case 't' -> '\t';
                    case 'u' -> {
                        int scalar = 0;
                        for (int i = 0; i < 4; i++) {
                            int digit = Character.digit(peek(), 16);
                            check(peek() < 128 && digit >= 0);
                            pos++;
                            scalar = scalar * 16 + digit;
                        }
                        yield (char) scalar;
                    }
                    default -> throw new IOException("Invalid tokenizer string escape");
                };
            }
            boolean pending = !result.isEmpty() && Character.isHighSurrogate(result.charAt(result.length() - 1));
            check(pending == Character.isLowSurrogate(c));
            result.append(c);
        }
        check(result.isEmpty() || !Character.isHighSurrogate(result.charAt(result.length() - 1)));
        return result.toString();
    }
}
