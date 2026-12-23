package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.dynamisengine.burrtoken.EvidencePlanner.*;
import static org.dynamisengine.burrtoken.Prompt.*;
import static org.dynamisengine.burrtoken.ModelCatalog.*;

class PlanningTest {
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false);
    private static final List<String> RULES = List.of("gpt-2", "smollm", "qwen2", "gpt-4o");
    private static TokenizerDefinition fixture(String rule) {
        return ProfileTest.definition(rule, Map.of(), false);
    }
    private static final Tokenizer T = Tokenizer.prepare(fixture("gpt-2"));

    @Test void bindingsRequireExactRevisionAndDefinition() {
        var model = new Model("test", "v1");
        var binding = new Binding(model, T.definitionId(), "fixture", List.of("alias"));
        var catalog = new ModelCatalog(List.of(binding));
        var match = catalog.resolve(new Model("alias", "v1"), () -> fixture("gpt-2"));
        assertEquals(T.definitionId(), match.requireMatch().definitionId());
        assertEquals(binding, match.binding().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> new ModelCatalog(List.of(binding, binding)));
        assertEquals(Status.MISSING_METADATA, catalog.resolve(model, () -> null).status());
        var missing = catalog.resolve(new Model("test", "v2"), () -> fixture("gpt-2"));
        assertEquals(Status.UNPINNED, missing.status());
        assertThrows(IllegalStateException.class, missing::requireMatch);
        assertEquals(Status.UNSUPPORTED_RULE, catalog.resolve(model, () -> fixture("unknown")).status());
        var conflict = catalog.resolve(model, () -> fixture("smollm"));
        assertEquals(Status.PIN_MISMATCH, conflict.status());
        assertTrue(conflict.tokenizer().isEmpty());
    }

    @Test void reportTracksActualMergesAndExplicitControls() {
        byte[] value = "xe!".getBytes(UTF_8);
        var prompt = new Prompt(Optional.of("chat-v1"), true, List.of(Part.text("a", "h"),
                Part.utf8("b", value, 1, 1), Part.trustedId("separator", 260),
                Part.text("body", "<|endoftext|>")));
        value[1] = 0;
        int[] ids = T.encode("he<|endoftext|><|endoftext|>", new EncodeOptions(true, true));
        assertEquals(4, ids.length);
        int[] actual = prompt.ids(T);
        assertArrayEquals(new int[]{260, 256, 260}, Arrays.copyOf(actual, 3));
        assertArrayEquals(T.encode("<|endoftext|>", PLAIN), Arrays.copyOfRange(actual, 3, actual.length));
        var report = prompt.account(T, new Budget(actual.length, 2));
        assertEquals(-2, report.remaining());
        assertEquals(0, report.costs().get(1).delta());
        assertEquals(actual.length, report.initial() + report.costs().stream().mapToInt(Cost::delta).sum());
        assertEquals(actual.length, prompt.count(T));
        assertEquals("chat-v1", report.template().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> Part.utf8("bad", new byte[]{-32}, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> Part.text("bad", "\ud800"));
        assertThrows(IllegalArgumentException.class, () -> new Budget(1, 2));
    }

    @Test void everyChunkSplitMatchesWholeInput() {
        for (var rule : RULES) checkSplits(Tokenizer.prepare(fixture(rule)));
    }

    static void checkSplits(Tokenizer tokenizer) {
        String text = " the🚀é中\r\n<|endoftext|><|eot_id|>1234é";
        byte[] data = text.getBytes(UTF_8);
        for (var flags : List.of(PLAIN, new EncodeOptions(true, true))) {
            int[] expected = tokenizer.encode(text, flags);
            for (int cut = 0; cut <= data.length; cut++) {
                try (var edit = new TokenSession(tokenizer, flags)) {
                    if (!edit.feed(data, 0, cut, false)) assertThrows(IllegalStateException.class, edit::ids);
                    assertTrue(edit.feed(data, cut, data.length - cut, true));
                    assertArrayEquals(expected, edit.ids());
                }
            }
        }
    }

    @Test void editsRollbackAndSealedSegments() {
        try (var edit = new TokenSession(T, EncodeOptions.RAW)) {
            edit.append("h");
            edit.append("e");
            assertArrayEquals(T.encode("he", EncodeOptions.RAW), edit.ids());
            edit.insert(260);
            edit.append("🚀");
            assertThrows(IllegalArgumentException.class, () -> edit.replace(1, 2, ""));
            assertThrows(IllegalArgumentException.class, () -> edit.feed(new byte[]{-1}, 0, 1, true));
            assertEquals(7, edit.count());
            edit.replace(0, 4, "he");
            assertArrayEquals(new int[]{260, 256, 260, 256}, edit.ids());
            assertFalse(edit.feed(new byte[]{-30}, 0, 1, false));
            assertThrows(IllegalArgumentException.class, () -> edit.feed(new byte[0], 0, 0, true));
            edit.discardPending();
            assertEquals(4, edit.count());
        }
    }

    @Test void repeatedReadsStayIndependentThroughNoOpsAndFailedEdits() {
        try (var edit = new TokenSession(T, EncodeOptions.RAW)) {
            edit.append("he");
            int[] expected = T.encode("he", EncodeOptions.RAW);
            int[] snapshot = edit.ids();
            Arrays.fill(snapshot, -1);
            byte[] unchanged = "!he!".getBytes(UTF_8);
            edit.replaceUtf8(0, 2, unchanged, 1, 2);
            assertArrayEquals(expected, edit.ids());
            assertThrows(IllegalArgumentException.class, () ->
                    edit.replaceUtf8(2, 2, new byte[]{(byte) 0xff}, 0, 1));
            assertArrayEquals(expected, edit.ids());
            byte[] rocket = "🚀".getBytes(UTF_8);
            for (int i = 0; i < 3; i++) assertFalse(edit.feed(rocket, i, 1, false));
            assertThrows(IllegalStateException.class, edit::ids);
            assertTrue(edit.feed(rocket, 3, 1, true));
            assertArrayEquals(T.encode("he🚀", EncodeOptions.RAW), edit.ids());
            edit.replace(2, 6, "");
            assertArrayEquals(expected, edit.ids());
            edit.insert(260);
            edit.replace(0, 0, "he");
            assertArrayEquals(new int[]{260, 256, 260, 256}, edit.ids());
            edit.replace(0, 2, "");
            assertArrayEquals(new int[]{260, 256, 260}, edit.ids());
        }
    }

    @Test void randomEditsMatchFreshEncoding() {
        var random = new Random(27);
        for (var rule : RULES) {
            var t = Tokenizer.prepare(fixture(rule));
            try (var edit = new TokenSession(t, PLAIN)) {
                String text = "a".repeat(4096);
                edit.append(text);
                for (int i = 0; i < 200; i++) {
                    int from = random.nextInt(text.length() + 1);
                    int to = from + random.nextInt(text.length() - from + 1);
                    String value = List.of("he", " ", " the", "123", "", "h", "e").get(random.nextInt(7));
                    text = text.substring(0, from) + value + text.substring(to);
                    edit.replace(from, to, value);
                    assertArrayEquals(t.encode(text, PLAIN), edit.ids());
                }
            }
        }
    }

    @Test void offsetsCoverPartialScalarsAndExplicitSpecials() {
        var options = new EncodeOptions(true, true);
        var bytes = "!🚀he<|endoftext|>!".getBytes(UTF_8);
        var spans = TokenAlignment.ofUtf8(T, bytes, 1, bytes.length - 2, options);
        assertEquals(7, spans.size());
        assertTrue(spans.getFirst().inserted());
        assertFalse(spans.getLast().inserted());
        assertEquals(bytes.length - 1, spans.getLast().byteEnd());
        for (int i = 1; i <= 4; i++) {
            var s = spans.get(i);
            assertEquals(i, s.byteStart());
            assertEquals(i != 1, s.partialStart());
            assertEquals(i != 4, s.partialEnd());
            assertEquals(0, s.scalarStart());
            assertEquals(1, s.scalarEnd());
            assertEquals(2, s.utf16End());
        }
        assertEquals(3, spans.get(5).scalarEnd());
        assertThrows(IllegalArgumentException.class, () ->
                TokenAlignment.of(T, "", new EncodeOptions(false, false, true)));
        for (var rule : RULES) {
            var t = Tokenizer.prepare(fixture(rule));
            String value = "Aé中é🚀<tool>";
            assertEquals(value.length(), TokenAlignment.of(t, value, PLAIN).getLast().utf16End());
        }
    }

    private static final Function<List<String>, Prompt> RENDER = ids -> new Prompt(Optional.empty(), false,
            ids.stream().map(id -> Part.text(id, id)).toList());

    @Test void exactBeatsGreedyAndKeepsStableOrdering() {
        var groups = List.of(new Group("xxxx", 5, false, List.of()), new Group("yy", 3, false, List.of()),
                new Group("zz", 3, false, List.of()));
        var budget = new Budget(6, 2);
        var exact = select(T, budget, groups, RENDER, Strategy.EXACT);
        assertEquals(List.of("yy", "zz"), exact.selected());
        assertEquals(6, exact.utility());
        assertEquals(5, select(T, budget, groups, RENDER, Strategy.GREEDY).utility());
        assertEquals(Reason.OVER_BUDGET_WITH_SELECTION, exact.omitted().getFirst().reason());
        assertEquals(0, exact.report().remaining());
        assertEquals(List.of("yy"), select(T, new Budget(2, 0), groups, RENDER, Strategy.EXACT).selected());
    }

    @Test void mandatoryClosureAndValidation() {
        var a = new Group("h", 0, false, List.of());
        var b = new Group("e", 0, true, List.of("h"));
        var budget = new Budget(1, 0);
        var plan = select(T, budget, List.of(a, b), RENDER, Strategy.EXACT);
        assertEquals(List.of("h", "e"), plan.selected());
        assertEquals(1, plan.mandatoryTokens());
        assertThrows(IllegalArgumentException.class, () ->
                select(T, new Budget(1, 1), List.of(a, b), RENDER, Strategy.GREEDY));
        for (var groups : List.of(List.of(b), List.of(a, a), List.of(b, a)))
            assertThrows(IllegalArgumentException.class, () -> select(T, budget, groups, RENDER, Strategy.EXACT));
        var many = new ArrayList<Group>();
        for (int i = 0; i < 17; i++) many.add(new Group("x" + i, 0, false, List.of()));
        assertThrows(IllegalArgumentException.class, () -> select(T, budget, many, RENDER, Strategy.EXACT));
    }

    @Test void compareWithIndependentSubsetEnumeration() {
        var random = new Random(20261223);
        for (int trial = 0; trial < 24; trial++) {
            var groups = new ArrayList<Group>();
            for (String key : List.of("h", "e", " the", "12", "🚀", "a"))
                groups.add(new Group(key, random.nextInt(9), false, List.of()));
            int limit = random.nextInt(12);
            long maximum = 0;
            for (int mask = 0; mask < 64; mask++) {
                StringBuilder text = new StringBuilder();
                long score = 0;
                for (int j = 0; j < 6; j++) {
                    if ((mask & (1 << j)) == 0) continue;
                    text.append(groups.get(j).id());
                    score += groups.get(j).utility();
                }
                if (T.encode(text.toString(), PLAIN).length <= limit) maximum = Math.max(maximum, score);
            }
            var plan = select(T, new Budget(limit, 0), groups, RENDER, Strategy.EXACT);
            assertEquals(maximum, plan.utility());
            assertEquals(plan.prompt().ids(T).length, plan.report().total());
        }
    }

    @Test void dynamicWrapperAndDependencyCostsAreCounted() {
        var groups = List.of(new Group("x", 1, false, List.of()), new Group("y", 8, false, List.of("x")));
        Function<List<String>, Prompt> wrapped = ids -> new Prompt(Optional.of("fixture"), true,
                List.of(Part.text("heading", ids.isEmpty() ? "" : "!"), Part.trustedId("control", 260),
                        Part.text("body", String.join("", ids)), Part.text("suffix", "?")));
        for (var strategy : Strategy.values()) {
            var plan = select(T, new Budget(6, 1), groups, wrapped, strategy);
            assertEquals(List.of("x"), plan.selected());
            assertEquals(3, plan.mandatoryTokens());
            assertEquals(5, plan.report().total());
            assertEquals(5, plan.prompt().ids(T).length);
        }
    }
}
