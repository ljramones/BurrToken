package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Immutable caller-rendered input. Adjacent literals are tokenized together. */
public final class Prompt {
    public static final class Part {
        private final String label;
        private final byte[] bytes;
        private final int id;

        private Part(String label, byte[] bytes, int id) {
            if (label.isBlank()) throw new IllegalArgumentException("Missing label");
            this.label = label;
            this.bytes = bytes;
            this.id = id;
        }

        public static Part text(String label, String value) {
            if (!UTF_8.newEncoder().canEncode(value)) throw new IllegalArgumentException("Invalid UTF-16");
            return new Part(label, value.getBytes(UTF_8), -1);
        }

        public static Part utf8(String label, byte[] value, int offset, int length) {
            Objects.checkFromIndexSize(offset, length, value.length);
            byte[] copy = Arrays.copyOfRange(value, offset, offset + length);
            try {
                UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(copy));
            } catch (java.nio.charset.CharacterCodingException e) {
                throw new IllegalArgumentException("Invalid UTF-8 part", e);
            }
            return new Part(label, copy, -1);
        }

        public static Part trustedId(String label, int id) {
            if (id < 0) throw new IllegalArgumentException("Negative ID");
            return new Part(label, null, id);
        }
    }

    public record Budget(int context, int reserve) {
        public Budget {
            if (reserve < 0 || reserve > context) throw new IllegalArgumentException("Invalid budget");
        }
        public int available() { return context - reserve; }
    }

    public record Cost(String label, int delta) {}
    public record Report(String definitionId, Optional<String> template, EncodeOptions options,
                         Budget budget, int initial, List<Cost> costs, int total) {
        public Report { costs = List.copyOf(costs); }
        public int remaining() { return budget.available() - total; }
    }

    private final Optional<String> template;
    private final List<Part> parts;
    private final EncodeOptions options;

    /** Empty template identity denotes raw input. Template controls must be explicit IDs. */
    public Prompt(Optional<String> template, boolean addBos, List<Part> parts) {
        if (template.isPresent() && template.get().isBlank()) throw new IllegalArgumentException("Empty template");
        this.template = template;
        this.parts = List.copyOf(parts);
        options = new EncodeOptions(addBos, false);
    }

    // Only for raw context assembly. The read-only views share immutable part storage.
    List<java.nio.ByteBuffer> literalKey() {
        if (template.isPresent()) throw new IllegalStateException("Expected raw prompt");
        return parts.stream().map(p -> java.nio.ByteBuffer.wrap(p.bytes).asReadOnlyBuffer()).toList();
    }

    void describe(TokenAttribution.Builder builder) {
        if (options.addBos()) builder.bos();
        for (int i = 0; i < parts.size(); i++) {
            var part = parts.get(i);
            if (part.bytes == null) builder.control(i, part.label, part.id);
            else builder.literal(i, part.label, part.bytes);
        }
    }

    public int[] ids(Tokenizer tokenizer) {
        try (var session = new TokenSession(tokenizer, options)) {
            for (var part : parts) append(session, part);
            return session.ids();
        }
    }

    private static void append(TokenSession session, Part part) {
        if (part.bytes == null) session.insert(part.id);
        else session.feed(part.bytes, 0, part.bytes.length, true);
    }

    /** Count each contiguous literal run once, avoiding marginal accounting during search. */
    public int count(Tokenizer tokenizer) {
        return count(tokenizer, null);
    }

    int count(Tokenizer tokenizer, TokenEncoder encoder) {
        int total = options.addBos() ? 1 : 0;
        if (total != 0 && tokenizer.bosTokenId() < 0) throw new IllegalArgumentException("Missing BOS");
        var literal = new EncodeOptions(false, false);
        for (int i = 0; i < parts.size();) {
            var part = parts.get(i++);
            if (part.bytes == null) {
                Objects.checkIndex(part.id, tokenizer.vocabularySize());
                total = Math.incrementExact(total);
                continue;
            }
            int first = i - 1, length = part.bytes.length;
            while (i < parts.size() && parts.get(i).bytes != null)
                length = Math.addExact(length, parts.get(i++).bytes.length);
            byte[] bytes = part.bytes;
            if (first + 1 < i) {
                bytes = new byte[length];
                int at = 0;
                for (int j = first; j < i; j++) {
                    var piece = parts.get(j).bytes;
                    System.arraycopy(piece, 0, bytes, at, piece.length);
                    at += piece.length;
                }
            }
            int count = encoder == null ? tokenizer.countUtf8(bytes, 0, length, literal)
                    : encoder.countUtf8(bytes, 0, length, literal);
            total = Math.addExact(total, count);
        }
        return total;
    }

    public Report account(Tokenizer tokenizer, Budget budget) {
        Objects.requireNonNull(budget);
        var costs = new ArrayList<Cost>();
        try (var session = new TokenSession(tokenizer, options)) {
            int initial = session.count();
            for (var part : parts) {
                int before = session.count();
                append(session, part);
                costs.add(new Cost(part.label, session.count() - before));
            }
            return new Report(tokenizer.definitionId(), template, options, budget, initial, costs, session.count());
        }
    }
}
