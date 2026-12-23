package org.dynamisengine.burrtoken;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToIntFunction;

/**
 * Single-owner context for one authorization scope. Supply the complete current
 * evidence on each update. Only exact raw prompt counts carry over between updates.
 * Close to release cached text. Caller-held results have an independent lifetime.
 */
public final class ContextSession implements AutoCloseable {
    private final Tokenizer tokenizer;
    private final String instructions;
    private final boolean addBos;
    private final EvidencePlanner.Strategy strategy;
    private Map<List<ByteBuffer>, Integer> previous = Map.of();

    public ContextSession(Tokenizer tokenizer, String instructions, boolean addBos,
                          EvidencePlanner.Strategy strategy) {
        this.tokenizer = Objects.requireNonNull(tokenizer);
        if (instructions.isBlank()) throw new IllegalArgumentException("Missing instructions");
        this.instructions = instructions;
        this.addBos = addBos;
        this.strategy = Objects.requireNonNull(strategy);
    }

    /** Counts refer to planner evaluations only, excluding final accounting and verification. */
    public record Update(ContextAssembler.Result result, int reusedCounts, int freshCounts) {}

    /** Failed updates preserve the last successful cache. Selection and citations are always rebuilt. */
    public Update update(Prompt.Budget budget, String question, List<ContextAssembler.Evidence> evidence) {
        if (previous == null) throw new IllegalStateException("Closed context session");
        var counts = new Counts(previous);
        var result = ContextAssembler.assemble(tokenizer, budget, instructions, question,
                evidence, addBos, strategy, counts);
        previous = counts.next;
        return new Update(result, counts.reused, counts.fresh);
    }

    @Override public void close() {
        previous = null;
    }

    // Each key compares complete literal parts byte for byte. Tokenizer and BOS are session constants.
    static final class Counts implements EvidencePlanner.CountCache {
        private final Map<List<ByteBuffer>, Integer> prior;
        private final Map<List<ByteBuffer>, Integer> next = new HashMap<>();
        private int remaining = 1 << 20;
        private int reused, fresh;

        Counts(Map<List<ByteBuffer>, Integer> prior) {
            this.prior = prior;
        }

        @Override public int measure(Prompt prompt, ToIntFunction<Prompt> count) {
            var key = prompt.literalKey();
            Integer value = prior.get(key);
            if (value == null) {
                value = count.applyAsInt(prompt);
                fresh++;
            } else {
                reused++;
            }
            if (next.size() < 256) {
                long size = 64L * key.size(); // Also bound the number of retained part views.
                for (var part : key) size += part.remaining();
                if (size <= remaining && next.putIfAbsent(key, value) == null) remaining -= (int) size;
            }
            return value;
        }
    }
}
