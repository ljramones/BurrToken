package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Exact intersections of final token pieces with prompt components. All positions are
 * half-open UTF-8 byte offsets in concatenated literal text. Inserted IDs have zero width.
 * Treat token IDs and labels as sensitive even though no text is retained. */
public final class TokenAttribution {
    private TokenAttribution() {}

    public enum Kind { BOS, CONTROL, LITERAL, INSTRUCTIONS, FORMAT, CITATION, SOURCE, QUESTION }
    public record Component(Kind kind, int partIndex, String label, int start, int end) {}
    public record Hit(Component component, int start, int end) {}
    public record Token(int id, int start, int end, List<Hit> hits) {
        public Token { hits = List.copyOf(hits); }
        public boolean shared() { return hits.size() > 1; }
    }

    public record Report(String definitionId, List<Token> tokens) {
        public Report { tokens = List.copyOf(tokens); }
        public int total() { return tokens.size(); }
        public long shared() { return tokens.stream().filter(Token::shared).count(); }
        public long exclusive(Kind kind) {
            return tokens.stream().filter(t -> !t.shared() && t.hits().getFirst().component().kind() == kind).count();
        }
        @Override public String toString() { return "Report[total=" + total() + ", shared=" + shared() + "]"; }
    }

    public static Report of(Tokenizer tokenizer, Prompt prompt) {
        return new Builder(tokenizer, prompt, null).build(prompt);
    }

    /** Link SOURCE hits by label to the corresponding Result citation and source revision.
     * Subtract the component start from a hit offset for a byte offset within that excerpt. */
    public static Report of(Tokenizer tokenizer, ContextAssembler.Result context) {
        var plan = context.plan();
        if (!plan.report().definitionId().equals(tokenizer.definitionId()))
            throw new IllegalArgumentException("Context tokenizer mismatch");
        var report = new Builder(tokenizer, plan.prompt(), context).build(plan.prompt());
        if (report.total() != plan.report().total()) throw new IllegalStateException("Context count mismatch");
        return report;
    }

    static final class Builder {
        private final Tokenizer tokenizer;
        private final int[] ids;
        private final ContextAssembler.Result context;
        private final int[] offsets;
        private final byte[] raw;
        private final List<Token> tokens = new ArrayList<>();
        private final List<Hit> hits = new ArrayList<>();
        private int position, used, citation;
        private byte[] piece;

        private Builder(Tokenizer tokenizer, Prompt prompt, ContextAssembler.Result context) {
            this.tokenizer = tokenizer;
            this.ids = prompt.ids(tokenizer);
            this.context = context;
            raw = context == null ? null : context.text().getBytes(UTF_8);
            offsets = context == null ? null : byteOffsets(context.text());
        }

        private Report build(Prompt prompt) {
            prompt.describe(this);
            if (used != 0 || tokens.size() != ids.length || context != null &&
                    (citation != context.citations().size() || position != offsets[offsets.length - 1]))
                throw new IllegalStateException("Incomplete token attribution");
            return new Report(tokenizer.definitionId(), tokens);
        }

        void bos() { insert(Kind.BOS, -1, "BOS", tokenizer.bosTokenId()); }

        void control(int index, String label, int id) {
            if (context != null) throw new IllegalArgumentException("Expected raw context");
            insert(Kind.CONTROL, index, label, id);
        }

        private void insert(Kind kind, int index, String label, int id) {
            if (used != 0 || tokens.size() >= ids.length || ids[tokens.size()] != id)
                throw new IllegalStateException("Inserted ID mismatch");
            var part = new Component(kind, index, label, position, position);
            tokens.add(new Token(id, position, position, List.of(new Hit(part, position, position))));
        }

        // Consume the actual IDs, carrying an unfinished piece across adjacent literals.
        void literal(int index, String label, byte[] bytes) {
            if (bytes.length == 0) return;
            if (tokenizer.addsSpacePrefix()) throw new IllegalStateException("Synthetic space prefix");
            int end = Math.addExact(position, bytes.length);
            var parts = context == null ? List.of(new Component(Kind.LITERAL, index, label, position, end))
                    : components(index, label, bytes, end);
            int first = 0;
            for (int at = 0; at < bytes.length;) {
                if (tokens.size() >= ids.length) throw new IllegalStateException("Missing token");
                int id = ids[tokens.size()];
                if (used == 0) piece = tokenizer.tokenBytes(id, true);
                int n = Math.min(bytes.length - at, piece.length - used);
                if (n == 0 || !Arrays.equals(bytes, at, at + n, piece, used, used + n))
                    throw new IllegalStateException("Token bytes cannot be aligned losslessly");
                while (first < parts.size() && parts.get(first).end() <= position) first++;
                int covered = position;
                for (int j = first; j < parts.size() && parts.get(j).start() < position + n; j++) {
                    var part = parts.get(j);
                    int from = Math.max(position, part.start()), to = Math.min(position + n, part.end());
                    if (from > covered) throw new IllegalStateException("Gap in component coverage");
                    if (from < to) hits.add(new Hit(part, from, to));
                    covered = Math.max(covered, to);
                }
                if (covered != position + n) throw new IllegalStateException("Unattributed bytes");
                at += n;
                position += n;
                used += n;
                if (used == piece.length) {
                    tokens.add(new Token(id, position - used, position, hits));
                    hits.clear();
                    used = 0;
                }
            }
        }

        private List<Component> components(int index, String label, byte[] bytes, int end) {
            if (end > raw.length || !Arrays.equals(bytes, 0, bytes.length, raw, position, end))
                throw new IllegalArgumentException("Prompt text mismatch");
            if (index == 0) return List.of(new Component(Kind.INSTRUCTIONS, index, label, position, end));
            if (bytes.length < 3 || bytes[0] != '\n' || bytes[1] != '\n')
                throw new IllegalArgumentException("Invalid context separator");
            var parts = new ArrayList<Component>();
            parts.add(new Component(Kind.FORMAT, index, "separator", position, position + 2));
            if (label.equals("question")) {
                parts.add(new Component(Kind.QUESTION, index, label, position + 2, end));
                return parts;
            }
            int at = position + 2;
            var sources = new ArrayList<Component>();
            while (citation < context.citations().size()) {
                var c = context.citations().get(citation);
                int start = offsets[c.promptStart()];
                if (start >= end) break;
                int stop = offsets[c.promptEnd()];
                if (start < position || stop <= start || stop > end)
                    throw new IllegalArgumentException("Invalid citation range");
                byte[] tag = ("[" + c.id() + "]").getBytes(UTF_8);
                int next = Math.addExact(at, tag.length);
                if (next >= end || !Arrays.equals(bytes, at - position, next - position, tag, 0, tag.length))
                    throw new IllegalArgumentException("Invalid citation label");
                parts.add(new Component(Kind.CITATION, index, c.id(), at, next));
                sources.add(new Component(Kind.SOURCE, index, c.id(), start, stop));
                at = next;
                citation++;
            }
            sources.sort(java.util.Comparator.comparingInt(Component::start));
            if (sources.isEmpty() || sources.getFirst().start() != at + 1 || bytes[at - position] != ' ')
                throw new IllegalArgumentException("Invalid context block");
            parts.add(new Component(Kind.FORMAT, index, "space", at, at + 1));
            parts.addAll(sources);
            return parts;
        }

        private static int[] byteOffsets(String text) {
            var offsets = new int[text.length() + 1];
            int bytes = 0;
            for (int i = 0; i < text.length();) {
                int cp = text.codePointAt(i++);
                if (cp > 0xffff) offsets[i++] = -1;
                bytes = Math.addExact(bytes, cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4);
                offsets[i] = bytes;
            }
            return offsets;
        }
    }
}
