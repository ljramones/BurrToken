package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.function.Function;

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

    public enum Strategy { EXACT, GREEDY }
    public enum Reason { OVER_BUDGET_WITH_SELECTION, LOWER_OR_EQUAL_UTILITY }
    public record Omission(String id, Reason reason) {}
    public record Plan(List<String> selected, List<Omission> omitted, long utility, int mandatoryTokens,
                       Strategy strategy, Prompt prompt, Prompt.Report report) {
        public Plan {
            selected = List.copyOf(selected);
            omitted = List.copyOf(omitted);
        }
    }

    private record Choice(BitSet bits, List<String> ids, Prompt prompt, long utility, int tokens) {}

    /** Exact search is bounded to 12 optional groups. Greedy prioritizes utility, then input order.
     * Each dependency must refer to an earlier group, making cycles impossible. */
    public static Plan select(Tokenizer tokenizer, Prompt.Budget budget, List<Group> groups,
                              Function<List<String>, Prompt> render, Strategy strategy) {
        groups = List.copyOf(groups);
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
        var best = evaluate(tokenizer, groups, render, required);
        int mandatory = best.tokens;
        if (mandatory > budget.available()) throw new IllegalArgumentException("Mandatory rendering exceeds budget");
        switch (strategy) {
            case EXACT -> {
                if (optional.size() > 12) throw new IllegalArgumentException("Exact search limit exceeded");
                for (int mask = 1; mask < (1 << optional.size()); mask++) {
                    var bits = (BitSet) required.clone();
                    for (int j = 0; j < optional.size(); j++)
                        if ((mask & (1 << j)) != 0) bits.or(closures.get(optional.get(j)));
                    if (bits.cardinality() != required.cardinality() + Integer.bitCount(mask)) continue;
                    var candidate = evaluate(tokenizer, groups, render, bits);
                    if (candidate.tokens <= budget.available() && (candidate.utility > best.utility ||
                            candidate.utility == best.utility && candidate.tokens < best.tokens)) best = candidate;
                }
            }
            case GREEDY -> {
                var input = groups;
                optional.sort(Comparator.comparingInt((Integer i) -> input.get(i).utility()).reversed());
                for (int i : optional) {
                    if (best.bits.get(i)) continue;
                    var bits = (BitSet) best.bits.clone();
                    bits.or(closures.get(i));
                    var candidate = evaluate(tokenizer, groups, render, bits);
                    if (candidate.tokens <= budget.available()) best = candidate;
                }
            }
        }
        var omissions = new ArrayList<Omission>();
        for (int i = 0; i < groups.size(); i++) {
            if (best.bits.get(i)) continue;
            var bits = (BitSet) best.bits.clone();
            bits.or(closures.get(i));
            var reason = evaluate(tokenizer, groups, render, bits).tokens > budget.available()
                    ? Reason.OVER_BUDGET_WITH_SELECTION : Reason.LOWER_OR_EQUAL_UTILITY;
            omissions.add(new Omission(groups.get(i).id(), reason));
        }
        var report = best.prompt.account(tokenizer, budget);
        if (report.total() != best.tokens || report.remaining() < 0) throw new IllegalStateException("Count mismatch");
        return new Plan(best.ids, omissions, best.utility, mandatory, strategy, best.prompt, report);
    }

    private static Choice evaluate(Tokenizer tokenizer, List<Group> groups,
                                   Function<List<String>, Prompt> render, BitSet bits) {
        var ids = bits.stream().mapToObj(i -> groups.get(i).id()).toList();
        long utility = bits.stream().mapToLong(i -> groups.get(i).utility()).sum();
        var prompt = render.apply(ids);
        return new Choice(bits, ids, prompt, utility, prompt.count(tokenizer));
    }
}
