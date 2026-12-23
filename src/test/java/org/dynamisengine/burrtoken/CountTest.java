package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CountTest {
    private static final List<String> SURVEY = List.of("starcoder", "mpt", "refact", "command-r",
            "qwen35", "falcon", "deepseek-coder", "deepseek-llm");
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false);

    private static TokenizerDefinition experimental(String name, Map<String, Boolean> flags) {
        var d = ProfileTest.definition("gpt-2", Map.of(), false);
        return TokenizerDefinition.experimentalBpe(name, flags, d.vocabulary(), d.tokenTypes(),
                d.merges(), d.bos(), d.eos());
    }

    @Test void surveyRequiresOptInAndExplicitCleanup() {
        var identities = new java.util.HashSet<String>();
        for (var pre : SURVEY) {
            assertThrows(IllegalArgumentException.class, () -> ProfileTest.definition(pre, Map.of(), false));
            assertThrows(IllegalArgumentException.class, () -> experimental(pre, Map.of()));
            var t = Tokenizer.prepare(experimental(pre, Map.of("clean_spaces", false)));
            assertTrue(identities.add(t.definitionId()));
            assertEquals(Tokenizer.EncoderPath.REFERENCE, t.encoderPath());
            int[] digits = t.encode("1234", PLAIN);
            if (List.of("starcoder", "refact", "command-r", "qwen35", "deepseek-coder").contains(pre))
                assertArrayEquals(new int[]{49, 50, 51, 52}, digits, pre);
            else if (pre.equals("falcon")) assertArrayEquals(new int[]{259, 51, 52}, digits);
            else assertArrayEquals(new int[]{259, 264}, digits, pre);
            checkCounts(t);
        }
        assertThrows(IllegalArgumentException.class, () -> experimental("unknown", Map.of("clean_spaces", false)));
    }

    @Test void countsAcrossQualifiedProfiles() {
        for (String pre : List.of("gpt-2", "smollm", "qwen2", "gpt-4o"))
            checkCounts(Tokenizer.prepare(ProfileTest.definition(pre, Map.of(), false)));
    }

    static void checkCounts(Tokenizer tokenizer) {
        var encoder = tokenizer.newEncoder(tokenizer.newWordTable(1));
        var random = new Random(112);
        var samples = List.of("", "1234", " he", " the", "<tool>", "<|endoftext|>", "<|eot_id|>",
                "é中", "é", "🚀", "\r\n", "a".repeat(4097), "1".repeat(222), "Ω!");
        TokenBatchTest.check(tokenizer, samples, new EncodeOptions(true, true), 2);
        for (int i = 0; i < 60; i++) {
            String text = samples.get(i % samples.size()) + samples.get(random.nextInt(samples.size()));
            var options = new EncodeOptions(i % 2 == 0, i % 4 < 2);
            int expected = tokenizer.encode(text, options).length;
            byte[] data = ("!" + text + "?").getBytes(UTF_8);
            assertEquals(expected, tokenizer.count(text, options));
            assertEquals(expected, encoder.count(text, options));
            assertEquals(expected, tokenizer.countUtf8(data, 1, data.length - 2, options));
            assertEquals(expected, encoder.countUtf8(data, 1, data.length - 2, options));
            if (i % 10 == 0) encoder.clear();
        }
        var bad = new byte[]{0, 65, (byte) 0xf4, (byte) 0x90, (byte) 0x80, (byte) 0x80};
        var failure = assertThrows(IllegalArgumentException.class, () -> encoder.countUtf8(bad, 1, 5, PLAIN));
        assertEquals(1, ((TokenizerFailure) failure).position());
        assertEquals(TokenizerFailure.Unit.UTF8_INDEX, ((TokenizerFailure) failure).unit());
        assertThrows(IndexOutOfBoundsException.class, () -> tokenizer.countUtf8(bad, 1, bad.length, PLAIN));
        assertThrows(IllegalArgumentException.class, () -> encoder.count("\udfff", PLAIN));
        assertEquals(0, encoder.count("", PLAIN));
    }

    @Test void strictAndLossyAgreeWithIds() {
        for (String pre : List.of("smollm", "qwen2")) {
            var t = Tokenizer.prepare(ProfileTest.definition(pre, Map.of(), true));
            var bytes = "X🚀\004".getBytes(UTF_8);
            var error = assertThrows(IllegalArgumentException.class, () -> t.countUtf8(bytes, 1, 5, PLAIN));
            assertEquals(4, ((TokenizerFailure) error).position());
            var allow = new EncodeOptions(false, false, true);
            assertEquals(t.encode("🚀", PLAIN).length, t.countUtf8(bytes, 1, 5, allow));
        }
    }

    @Test void sharedTokenizerIndependentSessionsAndFailureRecovery() throws Exception {
        var t = Tokenizer.prepare(ProfileTest.definition("smollm", Map.of(), false));
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = new ArrayList<Future<?>>();
            for (int i = 0; i < 12; i++) {
                String value = " the🚀".repeat(i + 1);
                tasks.add(pool.submit(() -> {
                    try (var session = new TokenSession(t, PLAIN)) {
                        byte[] input = value.getBytes(UTF_8);
                        for (int j = 0; j < input.length; j++) session.feed(input, j, 1, false);
                        session.replace(0, input.length, "h");
                        session.append("e");
                        assertThrows(IllegalArgumentException.class, () -> session.feed(new byte[]{-1}, 0, 1, true));
                        assertArrayEquals(t.encode("he", PLAIN), session.ids());
                        session.append(value);
                        assertArrayEquals(t.encode("he" + value, PLAIN), session.ids());
                    }
                }));
            }
            for (var task : tasks) task.get();
        }
    }

    @Test void exactPruningNeverAssumesMonotoneTokenCosts() {
        var t = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false));
        var groups = new ArrayList<EvidencePlanner.Group>();
        for (int i = 0; i < 16; i++)
            groups.add(new EvidencePlanner.Group("g" + i, 1, false, i == 1 ? List.of("g0") : List.of()));
        var calls = new AtomicInteger();
        var plan = EvidencePlanner.select(t, new Prompt.Budget(1, 0), groups, ids -> {
            calls.incrementAndGet();
            String text = ids.isEmpty() ? "" : ids.size() == 16 ? "he" : "xxxx";
            return new Prompt(java.util.Optional.empty(), false, List.of(Prompt.Part.text("body", text)));
        }, EvidencePlanner.Strategy.EXACT);
        assertEquals(16, plan.utility());
        assertEquals(2, calls.get());
    }
}
