package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.dynamisengine.burrtoken.EvidencePlanner.*;
import static org.junit.jupiter.api.Assertions.*;

class PlannerDiagnosticsTest {
    private static final Tokenizer T = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));

    private static Prompt render(List<String> ids) {
        return new Prompt(Optional.empty(), false, List.of(Prompt.Part.text("body", String.join("", ids))));
    }

    @Test void diagnosticsPreserveEveryRenderingAndExplainTheExchange() {
        var groups = List.of(new Group("h", 0, false, List.of()), new Group("e", 1, true, List.of("h")),
                new Group("xxxx", 5, false, List.of()), new Group("yy", 3, false, List.of()),
                new Group("zz", 3, false, List.of()));
        var budget = new Prompt.Budget(7, 2);
        for (var strategy : Strategy.values()) {
            var ordinary = new ArrayList<List<String>>();
            var traced = new ArrayList<List<String>>();
            var plan = select(T, budget, groups, ids -> {
                ordinary.add(ids);
                return render(ids);
            }, strategy);
            var d = selectWithDiagnostics(T, budget, groups, ids -> {
                traced.add(ids);
                return render(ids);
            }, strategy);
            assertEquals(ordinary, traced);
            assertEquals(traced.size(), 1 + d.searchEvaluations() + d.tokensIfAdded().size());
            assertEquals(plan.selected(), d.plan().selected());
            assertEquals(plan.omitted(), d.plan().omitted());
            assertEquals(plan.report(), d.plan().report());
            assertArrayEquals(plan.prompt().ids(T), d.plan().prompt().ids(T));
            assertEquals(List.of("h", "e"), d.mandatoryIds());
            assertEquals(0, d.remainingTokens());
            assertFalse(d.truncated());
            if (strategy == Strategy.EXACT) {
                assertTrue(d.firstPass().isEmpty());
                assertTrue(d.utilityGain().isEmpty());
            } else {
                assertEquals(new FirstPass(List.of("h", "e", "xxxx"), 6, 5), d.firstPass().orElseThrow());
                assertEquals(strategy == Strategy.BOUNDED ? 1 : 0, d.utilityGain().orElseThrow());
            }
            if (strategy == Strategy.BOUNDED) {
                assertEquals(Map.of("xxxx", 9), d.tokensIfAdded());
                assertEquals(2, d.extraEvaluations());
                assertThrows(UnsupportedOperationException.class, () -> d.tokensIfAdded().clear());
            }
        }
    }

    @Test void reachingTheCapOnlyTruncatesIfWorkRemains() {
        var groups = new ArrayList<Group>();
        for (int i = 0; i < BOUNDED_EXTRA_EVALUATIONS + 2; i++)
            groups.add(new Group("g" + i, 1, false, List.of()));
        for (int n : List.of(257, 258)) {
            var d = selectWithDiagnostics(T, new Prompt.Budget(1, 0), groups.subList(0, n),
                    ids -> new Prompt(Optional.empty(), false,
                            List.of(Prompt.Part.text("body", "x".repeat(ids.size())))), Strategy.BOUNDED);
            assertEquals(256, d.extraEvaluations());
            assertEquals(n == 258, d.truncated());
            assertEquals(n + 256, d.searchEvaluations());
        }
    }

    @Test void aRetryCanIncreaseUtilityWithoutConsumingMoreTokens() {
        var groups = List.of(new Group("prefix", 1, false, List.of()), new Group("the", 2, false, List.of()));
        var d = selectWithDiagnostics(T, new Prompt.Budget(2, 1), groups,
                ids -> render(ids.stream().map(id -> id.equals("prefix") ? " " : id).toList()),
                Strategy.GREEDY_RECONSIDER);
        assertEquals(2, d.utilityGain().orElseThrow());
        assertEquals(1, d.extraEvaluations());
        assertEquals(3, d.searchEvaluations());
        assertEquals(d.firstPass().orElseThrow().tokens(), d.plan().report().total());
    }

    @Test void mandatoryOnlyHasNoSearchWork() {
        var d = selectWithDiagnostics(T, new Prompt.Budget(5, 1), List.of(new Group("x", 1, true, List.of())),
                PlannerDiagnosticsTest::render, Strategy.BOUNDED);
        assertEquals(0, d.searchEvaluations());
        assertEquals(0, d.utilityGain().orElseThrow());
        assertEquals(3, d.remainingTokens());
        assertFalse(d.truncated());
    }
}
