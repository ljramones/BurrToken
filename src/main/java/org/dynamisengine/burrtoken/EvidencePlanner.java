package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** Select indivisible caller-authorized groups. Renderers receive IDs in original input order
 * and must include all fixed overhead, separators and trusted controls on every invocation. */
public final class EvidencePlanner {
    private EvidencePlanner() {}

    public record Group(String id, int utility, boolean required, List<String> dependencies) {
        public Group {
            if (id.isBlank() || utility < 0) throw new IllegalArgumentException("Invalid group");
            dependencies = List.copyOf(dependencies);
        }
    }

    public enum Strategy { EXACT, GREEDY, GREEDY_RECONSIDER, BOUNDED }
    public enum Reason { OVER_BUDGET_WITH_SELECTION, LOWER_OR_EQUAL_UTILITY, FITS_AFTER_LATER_SELECTION, FITS_WITH_SELECTION }

    public static final int BOUNDED_EXTRA_EVALUATIONS = 256;
    public record Omission(String id, Reason reason) {}
    public record Plan(List<String> selected, List<Omission> omitted, long utility, int mandatoryTokens,
                       Strategy strategy, Prompt prompt, Prompt.Report report) {
        public Plan {
            selected = List.copyOf(selected);
            omitted = List.copyOf(omitted);
        }
    }

    private record Choice(BitSet bits, List<String> ids, Prompt prompt, long utility, int tokens) {}

    /** Exact search is bounded to 16 optional groups. Greedy prioritizes utility, then input order.
     * GREEDY_RECONSIDER repeats greedy passes over earlier rejections until no addition fits.
     * It never removes a selection and can require quadratic candidate evaluations.
     * BOUNDED starts with GREEDY and tries refilling after individual removals, using at most
     * BOUNDED_EXTRA_EVALUATIONS extra renderings before omission reporting. It can exchange
     * optional groups but never returns less utility than GREEDY. No optimality guarantee.
     * The renderer must return the same prompt for the same IDs.
     * Each dependency must refer to an earlier group, making cycles impossible. */
    public static Plan select(Tokenizer tokenizer, Prompt.Budget budget, List<Group> groups,
                              Function<List<String>, Prompt> render, Strategy strategy) {
        return select(tokenizer, budget, groups, render, strategy, null);
    }

    /** The actual first greedy pass, including mandatory dependencies. */
    public record FirstPass(List<String> selected, long utility, int tokens) {
        public FirstPass {
            selected = List.copyOf(selected);
        }
    }

    /** Search evaluations exclude mandatory rendering and final omission checks.
     * tokensIfAdded gives the full prompt size with each omission and its dependencies added.
     * A bounded search is truncated only if the cap prevented another evaluation. */
    public record Diagnostics(Plan plan, List<String> mandatoryIds, Map<String, Integer> tokensIfAdded,
                              Optional<FirstPass> firstPass, long searchEvaluations,
                              long extraEvaluations, boolean truncated) {
        public Diagnostics {
            mandatoryIds = List.copyOf(mandatoryIds);
            tokensIfAdded = Map.copyOf(tokensIfAdded);
        }

        /** Empty for EXACT, which does not run a greedy comparison. */
        public OptionalLong utilityGain() {
            return firstPass.isEmpty() ? OptionalLong.empty()
                    : OptionalLong.of(plan.utility() - firstPass.get().utility());
        }

        public int remainingTokens() {
            return plan.report().remaining();
        }
    }

    private static final class Trace {
        List<String> mandatoryIds;
        final Map<String, Integer> tokensIfAdded = new HashMap<>();
        FirstPass first;
        long evaluations;
        long extra;
        boolean truncated;
    }

    /** Collect diagnostics during selection without additional prompt rendering or counting. */
    public static Diagnostics selectWithDiagnostics(Tokenizer tokenizer, Prompt.Budget budget, List<Group> groups,
                                                    Function<List<String>, Prompt> render, Strategy strategy) {
        var trace = new Trace();
        var plan = select(tokenizer, budget, groups, render, strategy, null, trace);
        return new Diagnostics(plan, trace.mandatoryIds, trace.tokensIfAdded, Optional.ofNullable(trace.first),
                trace.evaluations, trace.extra, trace.truncated);
    }

    interface CountCache {
        int measure(Prompt prompt, ToIntFunction<Prompt> count);
    }

    static Plan select(Tokenizer tokenizer, Prompt.Budget budget, List<Group> groups,
                       Function<List<String>, Prompt> render, Strategy strategy, CountCache counts) {
        return select(tokenizer, budget, groups, render, strategy, counts, null);
    }

    private static Plan select(Tokenizer tokenizer, Prompt.Budget budget, List<Group> groups,
                               Function<List<String>, Prompt> render, Strategy strategy, CountCache counts, Trace trace) {
        var encoder = tokenizer.newEncoder();
        try {
            ToIntFunction<Prompt> count = p -> p.count(tokenizer, encoder);
            return search(tokenizer, counts == null ? count : p -> counts.measure(p, count), budget,
                    List.copyOf(groups), render, strategy, trace);
        } finally {
            encoder.clear();
        }
    }

    private static Plan search(Tokenizer tokenizer, ToIntFunction<Prompt> count,
                               Prompt.Budget budget, List<Group> groups,
                               Function<List<String>, Prompt> render, Strategy strategy, Trace trace) {
        var index = new HashMap<String, Integer>();
        var closures = new ArrayList<BitSet>();
        var required = new BitSet();
        for (var group : groups) {
            var bits = new BitSet();
            for (String dependency : group.dependencies()) {
                var at = index.get(dependency);
                if (at == null) throw new IllegalArgumentException("Missing or out-of-order dependency");
                bits.or(closures.get(at));
            }
            bits.set(closures.size());
            if (group.required()) required.or(bits);
            if (index.put(group.id(), closures.size()) != null) throw new IllegalArgumentException("Duplicate group");
            closures.add(bits);
        }
        var optional = new ArrayList<Integer>();
        for (int i = 0; i < groups.size(); i++) if (!required.get(i)) optional.add(i);
        if (strategy == Strategy.EXACT && optional.size() > 16)
            throw new IllegalArgumentException("Exact search limit exceeded");
        var best = evaluate(count, groups, render, required);
        int mandatory = best.tokens;
        if (mandatory > budget.available()) throw new IllegalArgumentException("Mandatory rendering exceeds budget");
        if (trace != null) trace.mandatoryIds = best.ids;
        switch (strategy) {
            case EXACT -> {
                // Explore high masks first. An entire subtree can be skipped only when its
                // utility upper bound loses. Token counts need not be monotone under edits.
                long fixedUtility = best.utility;
                int bestMask = 0;
                for (int mask = (1 << optional.size()) - 1; mask > 0; mask--) {
                    long upper = fixedUtility;
                    for (int j = 0; j < optional.size(); j++)
                        if ((mask & (1 << j)) != 0) upper += groups.get(optional.get(j)).utility();
                    if (upper < best.utility) {
                        mask &= mask + 1; // All combinations of trailing ones have at most this utility.
                        continue;
                    }
                    var bits = (BitSet) required.clone();
                    for (int j = 0; j < optional.size(); j++)
                        if ((mask & (1 << j)) != 0) bits.or(closures.get(optional.get(j)));
                    if (bits.cardinality() != required.cardinality() + Integer.bitCount(mask)) continue;
                    if (trace != null) trace.evaluations++;
                    var candidate = evaluate(count, groups, render, bits);
                    if (candidate.tokens > budget.available()) continue;
                    if (candidate.utility > best.utility || candidate.utility == best.utility &&
                            (candidate.tokens < best.tokens || candidate.tokens == best.tokens && mask < bestMask)) {
                        best = candidate;
                        bestMask = mask;
                    }
                }
            }
            case GREEDY, GREEDY_RECONSIDER, BOUNDED -> {
                var input = groups;
                optional.sort(Comparator.comparingInt((Integer i) -> input.get(i).utility()).reversed());
                int end = optional.size();
                int retryEnd;
                do {
                    retryEnd = 0;
                    for (int j = 0; j < end; j++) {
                        int i = optional.get(j);
                        if (best.bits.get(i)) continue;
                        var bits = (BitSet) best.bits.clone();
                        bits.or(closures.get(i));
                        if (trace != null) {
                            trace.evaluations++;
                            if (trace.first != null) trace.extra++;
                        }
                        var candidate = evaluate(count, groups, render, bits);
                        if (candidate.tokens <= budget.available()) {
                            best = candidate;
                            retryEnd = j;
                        }
                    }
                    if (trace != null && trace.first == null)
                        trace.first = new FirstPass(best.ids, best.utility, best.tokens);
                    // Only rejections before the last addition saw a different selection.
                    end = strategy == Strategy.GREEDY_RECONSIDER ? retryEnd : 0;
                } while (end > 0);
                if (strategy == Strategy.BOUNDED && best.bits.cardinality() < groups.size())
                    best = improve(best, optional, retryEnd, closures, budget.available(),
                            bits -> evaluate(count, groups, render, bits), trace);
            }
        }
        var omissions = new ArrayList<Omission>();
        for (int i = 0; i < groups.size(); i++) {
            if (best.bits.get(i)) continue;
            var bits = (BitSet) best.bits.clone();
            bits.or(closures.get(i));
            int tokens = evaluate(count, groups, render, bits).tokens;
            if (trace != null) trace.tokensIfAdded.put(groups.get(i).id(), tokens);
            var reason = tokens > budget.available()
                    ? Reason.OVER_BUDGET_WITH_SELECTION
                    : strategy == Strategy.BOUNDED ? Reason.FITS_WITH_SELECTION
                    : strategy == Strategy.GREEDY ? Reason.FITS_AFTER_LATER_SELECTION : Reason.LOWER_OR_EQUAL_UTILITY;
            omissions.add(new Omission(groups.get(i).id(), reason));
        }
        var report = best.prompt.account(tokenizer, budget);
        if (report.total() != best.tokens || report.remaining() < 0) throw new IllegalStateException("Count mismatch");
        return new Plan(best.ids, omissions, best.utility, mandatory, strategy, best.prompt, report);
    }

    // Refill the unchanged baseline first, then try dropping each selected optional group
    // and its dependents. Every trial starts from the same greedy result.
    private static Choice improve(Choice baseline, List<Integer> priority, int retryEnd, List<BitSet> closures,
                                  int available, Function<BitSet, Choice> evaluate, Trace trace) {
        Choice best = baseline;
        int remaining = BOUNDED_EXTRA_EVALUATIONS;
        for (int trial = -1; trial < priority.size(); trial++) {
            int drop = trial < 0 ? -1 : priority.get(trial);
            BitSet selected = baseline.bits;
            if (drop >= 0) {
                if (!selected.get(drop)) continue;
                selected = (BitSet) selected.clone();
                for (int i : priority)
                    if (closures.get(i).get(drop)) selected.clear(i);
            }
            // Removing a group can increase token count. Only score complete renderings.
            // Later greedy rejections already saw the complete baseline.
            int end = drop < 0 ? retryEnd : priority.size();
            for (int j = 0; j < end; j++) {
                int i = priority.get(j);
                if (selected.get(i) || drop >= 0 && closures.get(i).get(drop)) continue;
                if (remaining == 0) {
                    if (trace != null) trace.truncated = true;
                    return best;
                }
                if (trace != null) {
                    trace.evaluations++;
                    trace.extra++;
                }
                remaining--;
                var bits = (BitSet) selected.clone();
                bits.or(closures.get(i));
                var candidate = evaluate.apply(bits);
                if (candidate.tokens > available) continue;
                selected = candidate.bits;
                if (candidate.utility > best.utility
                        || candidate.utility == best.utility && candidate.tokens < best.tokens)
                    best = candidate;
            }
        }
        return best;
    }

    private static Choice evaluate(ToIntFunction<Prompt> count, List<Group> groups,
                                   Function<List<String>, Prompt> render, BitSet bits) {
        var ids = bits.stream().mapToObj(i -> groups.get(i).id()).toList();
        long utility = bits.stream().mapToLong(i -> groups.get(i).utility()).sum();
        var prompt = render.apply(ids);
        return new Choice(bits, ids, prompt, utility, count.applyAsInt(prompt));
    }
}
