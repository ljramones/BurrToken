package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.dynamisengine.burrtoken.ContextAssembler.*;
import static org.dynamisengine.burrtoken.EvidencePlanner.*;
import static org.junit.jupiter.api.Assertions.*;

class ContextSessionTest {
    private static final Tokenizer T = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));
    private static final Prompt.Budget ROOM = new Prompt.Budget(256, 32);
    private static final String FIXED = "Use evidence.";

    private static Evidence item(String id, String text, int utility) {
        return new Source(id, text).whole(new Group(id, utility, false, List.of()));
    }

    private static void compare(Result expected, Result actual) {
        assertEquals(expected.text(), actual.text());
        assertEquals(expected.citations(), actual.citations());
        assertEquals(expected.plan().selected(), actual.plan().selected());
        assertEquals(expected.plan().omitted(), actual.plan().omitted());
        assertEquals(expected.plan().mandatoryTokens(), actual.plan().mandatoryTokens());
        assertEquals(expected.plan().utility(), actual.plan().utility());
        assertEquals(expected.plan().report(), actual.plan().report());
        assertArrayEquals(expected.plan().prompt().ids(T), actual.plan().prompt().ids(T));
    }

    @Test void reusesCountsButNeverOldCitationsOrUtilities() {
        try (var session = new ContextSession(T, FIXED, false, Strategy.EXACT)) {
            var first = session.update(ROOM, "Q", List.of(item("a", "ice", 2)));
            assertEquals(0, first.reusedCounts());
            var revised = new Evidence(new Group("a", 8, false, List.of()), new Source("new", "_ice"), 1, 4);
            var next = session.update(ROOM, "Q", List.of(revised));
            assertEquals(0, next.freshCounts());
            assertEquals(8, next.result().plan().utility());
            assertEquals("new", next.result().citations().getFirst().revision());
            assertEquals(1, next.result().citations().getFirst().sourceStart());
            assertEquals("a", first.result().citations().getFirst().revision());
            assertEquals(0, session.update(ROOM, "Other?", List.of(revised)).reusedCounts());
        }
    }

    @Test void refusesStaleCountsEvenForHashCollisionsAndSameLabel() {
        try (var session = new ContextSession(T, FIXED, true, Strategy.GREEDY)) {
            var input = List.of(item("a", "he", 1));
            session.update(ROOM, "Q", List.of(item("a", "If", 1)));
            var update = session.update(ROOM, "Q", input);
            assertEquals(1, update.reusedCounts());
            assertEquals(1, update.freshCounts());
            compare(assemble(T, ROOM, FIXED, "Q", input, true, Strategy.GREEDY), update.result());
            assertEquals(1, session.update(ROOM, "Q", List.of()).reusedCounts());
            assertEquals(1, session.update(ROOM, "Q", input).freshCounts());
        }
    }

    @Test void cacheLimitFallsBackToFreshCounts() {
        var inputs = new ArrayList<Evidence>();
        for (int i = 0; i < 9; i++) inputs.add(item("e" + i, "word", 0));
        try (var session = new ContextSession(T, FIXED, false, Strategy.EXACT)) {
            var first = session.update(ROOM, "Q", inputs);
            var next = session.update(ROOM, "Q", inputs);
            assertTrue(next.reusedCounts() >= 256);
            assertTrue(next.freshCounts() > 0);
            compare(first.result(), next.result());
        }
    }

    @Test void failedEditsPreserveCacheAndCloseRejectsUpdates() {
        var session = new ContextSession(T, FIXED, false, Strategy.EXACT);
        var a = item("a", "red", 1);
        var b = new Source("b", "blue").whole(new Group("b", 1, true, List.of("a")));
        var inputs = List.of(a, b);
        var initial = session.update(ROOM, "Q", inputs);
        assertThrows(IllegalArgumentException.class, () -> session.update(ROOM, "Q", List.of(b)));
        assertThrows(IllegalArgumentException.class, () -> session.update(new Prompt.Budget(1, 1), "Q", inputs));
        assertEquals(0, session.update(ROOM, "Q", inputs).freshCounts());
        session.close();
        session.close();
        assertThrows(IllegalStateException.class, () -> session.update(ROOM, "Q", inputs));
        assertEquals(List.of("a", "b"), initial.result().plan().selected());
    }

    @Test void editsMatchFreshSelectionIncludingOverlapsAndBudgetChanges() {
        var random = new Random(31);
        var source = new Source("shared", "a🌊bc東京d");
        for (var strategy : Strategy.values()) {
            try (var session = new ContextSession(T, FIXED, true, strategy)) {
                for (int i = 0; i < 80; i++) {
                    var inputs = new ArrayList<Evidence>();
                    inputs.add(new Evidence(new Group("a", 2, false, List.of()), source, 0, 4));
                    if (i % 2 == 0) inputs.add(new Evidence(new Group("b", 3, false, List.of()), source, 3, 7));
                    inputs.add(item("c", "the ".repeat(random.nextInt(8) + 1), random.nextInt(6)));
                    Collections.shuffle(inputs, random);
                    var budget = new Prompt.Budget(70, random.nextInt(45));
                    var question = i % 7 == 0 ? "Why?" : "Q";
                    compare(assemble(T, budget, FIXED, question, inputs, true, strategy),
                            session.update(budget, question, inputs).result());
                }
            }
        }
    }
}
