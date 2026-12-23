package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Assemble an independently verified raw prompt from caller-authorized evidence.
 * Caller utilities decide selection. Input order determines presentation and dependency order.
 * The caller is responsible for authorization, source identity and any external chat framing.
 */
public final class ContextAssembler {
    private ContextAssembler() {}

    private static final Pattern LABEL = Pattern.compile("[A-Za-z0-9._:-]+");

    /** One immutable source revision. Only selected ranges enter the prompt. */
    public record Source(String revision, String text) {
        public Source {
            if (revision.isBlank() || !UTF_8.newEncoder().canEncode(text))
                throw new IllegalArgumentException("Expected a revision and well-formed source text");
        }

        public Evidence whole(EvidencePlanner.Group group) {
            return new Evidence(group, this, 0, text.length());
        }

        /** Supply a chunk of this exact document. Chunk offsets alone cannot prove its origin. */
        public Evidence chunk(EvidencePlanner.Group group, TokenChunker.Chunk chunk) {
            return new Evidence(group, this, chunk.utf16Start(), chunk.utf16End());
        }

        @Override public String toString() { return "Source[utf16Length=" + text.length() + "]"; }
    }

    /** Half-open UTF-16 range. The group ID is the short citation label shown in the prompt. */
    public record Evidence(EvidencePlanner.Group group, Source source, int start, int end) {
        public Evidence {
            if (!LABEL.matcher(group.id()).matches()) throw new IllegalArgumentException("Invalid citation label");
            String text = source.text();
            Objects.checkFromToIndex(start, end, text.length());
            if (start == end || Character.isLowSurrogate(text.charAt(start))
                    || end < text.length() && Character.isLowSurrogate(text.charAt(end)))
                throw new IllegalArgumentException("Expected a nonempty range of complete Unicode scalars");
        }
    }

    /** Exact half-open UTF-16 spans in the source and the final raw prompt. */
    public record Citation(String id, String revision, int sourceStart, int sourceEnd,
                           int promptStart, int promptEnd) {}

    /** Contains the selected text. Avoid logging prompt text or private citation metadata. */
    public record Result(String text, List<Citation> citations, EvidencePlanner.Plan plan) {
        public Result {
            citations = List.copyOf(citations);
        }

        @Override public String toString() {
            return "Result[citations=" + citations.size() + ", tokens=" + plan.report().total() + "]";
        }
    }

    private record Range(String revision, int start, int end) {}

    /**
     * Both fixed strings are mandatory. Each selected block starts with two newlines,
     * bracketed citation labels and one space. Two newlines precede the final question.
     * Automatic BOS is counted once. Literal control parsing and byte skipping stay disabled.
     */
    public static Result assemble(Tokenizer tokenizer, Prompt.Budget budget, String instructions,
                                  String question, List<Evidence> candidates, boolean addBos,
                                  EvidencePlanner.Strategy strategy) {
        return assemble(tokenizer, budget, instructions, question, candidates, addBos, strategy, null);
    }

    static Result assemble(Tokenizer tokenizer, Prompt.Budget budget, String instructions,
                           String question, List<Evidence> candidates, boolean addBos,
                           EvidencePlanner.Strategy strategy, EvidencePlanner.CountCache counts) {
        if (instructions.isBlank() || question.isBlank())
            throw new IllegalArgumentException("Missing instructions or question");
        var byId = new HashMap<String, Evidence>();
        var revisions = new HashMap<String, String>();
        var ranges = new HashSet<Range>();
        var groups = new ArrayList<EvidencePlanner.Group>();
        for (var item : candidates) {
            var source = item.source();
            String prior = revisions.putIfAbsent(source.revision(), source.text());
            if (prior != null && !prior.equals(source.text()))
                throw new IllegalArgumentException("Conflicting text for source revision");
            if (!ranges.add(new Range(source.revision(), item.start(), item.end())))
                throw new IllegalArgumentException("Duplicate evidence range");
            if (byId.put(item.group().id(), item) != null)
                throw new IllegalArgumentException("Duplicate citation label");
            groups.add(item.group());
        }

        var head = Prompt.Part.text("instructions", instructions);
        String tail = "\n\n" + question;
        var foot = Prompt.Part.text("question", tail);
        var plan = EvidencePlanner.select(tokenizer, budget, groups, ids -> {
            var parts = new ArrayList<Prompt.Part>();
            parts.add(head);
            blocks(ids, byId, (label, block) -> parts.add(Prompt.Part.text(label, block)), null);
            parts.add(foot);
            return new Prompt(Optional.empty(), addBos, parts);
        }, strategy, counts);

        var text = new StringBuilder(instructions);
        var citations = new ArrayList<Citation>();
        blocks(plan.selected(), byId, (label, block) -> text.append(block), (item, offset) -> {
            int start = Math.addExact(text.length(), offset);
            citations.add(new Citation(item.group().id(), item.source().revision(), item.start(), item.end(),
                    start, Math.addExact(start, item.end() - item.start())));
        });
        String rendered = text.append(tail).toString();
        int[] actual = tokenizer.encode(rendered, new EncodeOptions(addBos, false));
        if (actual.length != plan.report().total() || actual.length > budget.available()
                || !Arrays.equals(actual, plan.prompt().ids(tokenizer)))
            throw new IllegalStateException("Final prompt verification failed");
        return new Result(rendered, citations, plan);
    }

    @FunctionalInterface
    private interface BlockSink { void append(String label, String text); }
    @FunctionalInterface
    private interface CitationSink { void add(Evidence item, int offset); }

    // Only consecutive, connected ranges of the same revision can share a block.
    // Never bridge a gap. Each label retains its own exact subrange.
    private static void blocks(List<String> ids, Map<String, Evidence> byId, BlockSink output,
                               CitationSink citations) {
        for (int i = 0; i < ids.size();) {
            var first = byId.get(ids.get(i));
            var source = first.source();
            int start = first.start(), end = first.end(), next = i + 1;
            while (next < ids.size()) {
                var item = byId.get(ids.get(next));
                if (!source.revision().equals(item.source().revision())
                        || item.start() > end || item.end() < start) break;
                start = Math.min(start, item.start());
                end = Math.max(end, item.end());
                next++;
            }
            var block = new StringBuilder("\n\n");
            for (int j = i; j < next; j++) block.append('[').append(ids.get(j)).append(']');
            block.append(' ');
            if (citations != null) {
                for (int j = i; j < next; j++) {
                    var item = byId.get(ids.get(j));
                    citations.add(item, Math.addExact(block.length(), item.start() - start));
                }
            }
            output.append("evidence:" + ids.get(i), block.append(source.text(), start, end).toString());
            i = next;
        }
    }
}
