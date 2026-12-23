package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.dynamisengine.burrtoken.EvidencePlanner.*;
import static org.junit.jupiter.api.Assertions.*;

class PlannerComparisonTest {
    private static final Tokenizer T = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));

    private static String text(String id) {
        return id.equals("space") ? " " : id;
    }

    private static Prompt render(List<String> ids) {
        return new Prompt(Optional.empty(), false, ids.stream().map(id -> Prompt.Part.text(id, text(id))).toList());
    }

    @Test void laterMergeCanMakeAnEarlierRejectionFit() {
        var groups = List.of(new Group("space", 1, false, List.of()), new Group("the", 2, false, List.of()));
        var budget = new Prompt.Budget(3, 2);
        var greedy = select(T, budget, groups, PlannerComparisonTest::render, Strategy.GREEDY);
        var exact = select(T, budget, groups, PlannerComparisonTest::render, Strategy.EXACT);
        var retry = select(T, budget, groups, PlannerComparisonTest::render, Strategy.GREEDY_RECONSIDER);
        assertEquals(exact.selected(), retry.selected());
        assertTrue(retry.omitted().isEmpty());
        assertEquals(1, retry.report().total());
        assertEquals(List.of("space"), greedy.selected());
        assertEquals(List.of("space", "the"), exact.selected());
        assertEquals(1, greedy.report().total());
        assertEquals(1, exact.report().total());
        assertEquals(Reason.FITS_AFTER_LATER_SELECTION, greedy.omitted().getFirst().reason());
    }

    @Test void retriesCascadeAcrossPassesWithDependenciesAndDynamicOverhead() {
        var groups = List.of(new Group("base", 0, true, List.of()),
                new Group("ref", 0, false, List.of("base")),
                new Group("detail", 3, false, List.of("ref")),
                new Group("middle", 2, false, List.of()), new Group("last", 1, false, List.of()));
        // A compact wrapper becomes available first for middle, then for detail.
        var plan = select(T, new Prompt.Budget(6, 1), groups, ids -> {
            boolean verbose = ids.contains("detail") && !ids.contains("middle")
                    || ids.contains("middle") && !ids.contains("last");
            return new Prompt(Optional.empty(), false, List.of(
                    Prompt.Part.text("body", "x".repeat(ids.size())),
                    Prompt.Part.text("wrapper", verbose ? "!!!!" : "")));
        }, Strategy.GREEDY_RECONSIDER);
        assertEquals(List.of("base", "ref", "detail", "middle", "last"), plan.selected());
        assertEquals(6, plan.utility());
        assertEquals(0, plan.report().remaining());
    }

    @Test void boundedExchangesAnExpensiveDependencyAndItsDependentAboveExactLimit() {
        var groups = new ArrayList<Group>();
        groups.add(new Group("!", 0, true, List.of()));
        groups.add(new Group("xxx", 5, false, List.of("!")));
        groups.add(new Group("x", 1, false, List.of("xxx")));
        groups.add(new Group("yy", 4, false, List.of("!")));
        groups.add(new Group("zz", 4, false, List.of("!")));
        for (int i = 0; i < 300; i++) groups.add(new Group("padding" + i, 0, false, List.of()));
        var budget = new Prompt.Budget(7, 2);
        assertThrows(IllegalArgumentException.class,
                () -> select(T, budget, groups, PlannerComparisonTest::render, Strategy.EXACT));
        assertEquals(6, select(T, budget, groups, PlannerComparisonTest::render, Strategy.GREEDY).utility());
        var plan = select(T, budget, groups, PlannerComparisonTest::render, Strategy.BOUNDED);
        assertEquals(List.of("!", "yy", "zz"), plan.selected());
        assertEquals(8, plan.utility());
        assertEquals(0, plan.report().remaining());
    }

    @Test void boundedStopsAtItsRenderingLimitAndKeepsTheIncumbent() {
        var groups = new ArrayList<Group>();
        for (int i = 0; i < 40; i++) groups.add(new Group("item" + i, 1, false, List.of()));
        int[] calls = {0};
        var plan = select(T, new Prompt.Budget(20, 0), groups, ids -> {
            calls[0]++;
            return new Prompt(Optional.empty(), false, List.of(Prompt.Part.text("body", "x".repeat(ids.size()))));
        }, Strategy.BOUNDED);
        assertEquals(1 + groups.size() + BOUNDED_EXTRA_EVALUATIONS + plan.omitted().size(), calls[0]);
        assertEquals(groups.subList(0, 20).stream().map(Group::id).toList(), plan.selected());
    }

    @Test void singleRemovalCannotAlwaysReachTheOptimum() {
        var groups = List.of(new Group("aaa", 4, false, List.of()), new Group("bbb", 4, false, List.of()),
                new Group("cc", 3, false, List.of()), new Group("dd", 3, false, List.of()),
                new Group("ff", 3, false, List.of()));
        var budget = new Prompt.Budget(6, 0);
        assertEquals(8, select(T, budget, groups, PlannerComparisonTest::render, Strategy.BOUNDED).utility());
        assertEquals(9, select(T, budget, groups, PlannerComparisonTest::render, Strategy.EXACT).utility());
    }

    private record Subset(int mask, List<String> ids, long utility, int tokens) {}

    // Enumerate full subsets in ascending order without planner closures, pruning or prompt counting.
    private static List<Subset> enumerate(List<Group> groups) {
        var valid = new ArrayList<Subset>();
        for (int mask = 0; mask < 1 << groups.size(); mask++) {
            var ids = new ArrayList<String>();
            long utility = 0;
            for (int i = 0; i < groups.size(); i++) {
                if ((mask & (1 << i)) == 0) continue;
                ids.add(groups.get(i).id());
                utility += groups.get(i).utility();
            }
            if (groups.stream().anyMatch(g -> ids.contains(g.id())
                    ? !ids.containsAll(g.dependencies()) : g.required())) continue;
            int tokens = T.encode(String.join("", ids.stream().map(PlannerComparisonTest::text).toList()), new EncodeOptions(false, false)).length;
            valid.add(new Subset(mask, ids, utility, tokens));
        }
        return valid;
    }

    @Test void compareStrategiesAcrossBudgets() {
        var cases = List.of(
                List.of(new Group("xxxx", 5, false, List.of()), new Group("yy", 3, false, List.of()),
                        new Group("zz", 3, false, List.of())),
                List.of(new Group("h", 0, false, List.of()), new Group("e", 1, true, List.of("h")),
                        new Group("12", 1, false, List.of("e")), new Group("🚀", 8, false, List.of("12")),
                        new Group("ab", 4, false, List.of("12")), new Group("cd", 4, false, List.of("12"))),
                List.of(new Group("space", 1, false, List.of()), new Group("the", 2, false, List.of()),
                        new Group("abc", 2, false, List.of()), new Group("!", 0, false, List.of())));
        var order = Comparator.comparingLong(Subset::utility).reversed()
                .thenComparingInt(Subset::tokens).thenComparingInt(Subset::mask);
        int boundedTies = 0;
        int ties = 0, gaps = 0, refused = 0, recovered = 0;
        for (var groups : cases) {
            var valid = enumerate(groups);
            for (int limit = 0; limit <= 12; limit++) {
                var budget = new Prompt.Budget(limit + 2, 2);
                var feasible = valid.stream().filter(s -> s.tokens <= budget.available()).toList();
                if (feasible.isEmpty()) {
                    for (var strategy : Strategy.values())
                        assertThrows(IllegalArgumentException.class,
                                () -> select(T, budget, groups, PlannerComparisonTest::render, strategy));
                    refused++;
                    continue;
                }
                var expected = feasible.stream().min(order).orElseThrow();
                var exact = select(T, budget, groups, PlannerComparisonTest::render, Strategy.EXACT);
                var greedy = select(T, budget, groups, PlannerComparisonTest::render, Strategy.GREEDY);
                var retry = select(T, budget, groups, PlannerComparisonTest::render, Strategy.GREEDY_RECONSIDER);
                var bounded = select(T, budget, groups, PlannerComparisonTest::render, Strategy.BOUNDED);
                assertTrue(bounded.utility() >= greedy.utility());
                assertEquals(expected.ids, exact.selected());
                assertTrue(retry.selected().containsAll(greedy.selected()));
                assertTrue(retry.omitted().stream().allMatch(o -> o.reason() == Reason.OVER_BUDGET_WITH_SELECTION));
                if (retry.utility() > greedy.utility()) recovered++;
                for (var plan : List.of(exact, greedy, retry, bounded)) {
                    var match = feasible.stream().filter(s -> s.ids.equals(plan.selected())).findFirst().orElseThrow();
                    assertEquals(match.utility, plan.utility());
                    assertEquals(match.tokens, plan.report().total());
                    assertEquals(limit - match.tokens, plan.report().remaining());
                }
                if (bounded.utility() == expected.utility) boundedTies++;
                if (greedy.utility() == expected.utility) ties++;
                else gaps++;
            }
        }
        assertEquals(38, boundedTies);
        assertEquals(1, recovered);
        assertEquals(List.of(34, 4, 1), List.of(ties, gaps, refused));
    }
}
