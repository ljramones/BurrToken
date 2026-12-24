package org.dynamisengine.burrtoken;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Custom splitting, Unicode normalization and control subsets (2.1.0) and splitting functions (2.2.0): the
 * capabilities NNJava's own byte-level BPE encoder offered before it adopted BurrToken.
 */
class CustomBpeTest {
    private static final String G = "Ġ"; // the byte-level form of a space
    private static final String[] BYTES = new String[256];

    static {
        for (int b = 0, next = 256; b < 256; b++) {
            boolean visible = (b >= 33 && b <= 126) || (b >= 161 && b <= 172) || b >= 174;
            BYTES[b] = Character.toString(visible ? b : next++);
        }
    }

    /** IDs 0-255 are the bytes, then one token per merge in rank order, then the controls. */
    private static TokenizerDefinition definition(Splitting splitting, Normalizer.Form form, List<String> merges,
                                                  String... controls) {
        var tokens = new ArrayList<>(List.of(BYTES));
        for (String merge : merges) tokens.add(merge.replace(" ", ""));
        tokens.addAll(List.of(controls));
        int[] types = new int[tokens.size()];
        Arrays.fill(types, 1);
        Arrays.fill(types, tokens.size() - controls.length, tokens.size(), 3);
        int bos = controls.length > 0 ? tokens.size() - controls.length : -1;
        return TokenizerDefinition.customBpe(splitting, form, tokens.toArray(String[]::new), types,
                merges.toArray(String[]::new), bos, bos);
    }

    private static Tokenizer prepare(Splitting splitting, Normalizer.Form form, List<String> merges, String... controls) {
        return Tokenizer.prepare(definition(splitting, form, merges, controls));
    }

    private static final EncodeOptions PLAIN = new EncodeOptions(false, false), SPECIAL = new EncodeOptions(false, true);

    private static int[] ids(String text) {
        return text.chars().toArray();
    }

    private static String bytesOf(Tokenizer tokenizer, int[] ids) {
        var out = new java.io.ByteArrayOutputStream();
        for (int id : ids) out.writeBytes(tokenizer.tokenBytes(id, true));
        return out.toString(StandardCharsets.UTF_8);
    }

    private static TokenizerFailure failure(Runnable call) {
        var thrown = assertThrows(IllegalArgumentException.class, call::run);
        return assertInstanceOf(TokenizerFailure.class, thrown);
    }

    @Test
    void noSplittingMergesAcrossWhatAFamilySeparates() {
        var merges = List.of("a " + G, "a" + G + " b");
        assertArrayEquals(new int[]{257}, prepare(Splitting.none(), null, merges).encode("a b", PLAIN));
        assertArrayEquals(ids("a b"), prepare(Splitting.family("gpt-2"), null, merges).encode("a b", PLAIN));
    }

    /** NNJava's own check of ranked merging: lowest rank first, leftmost on ties, against a full rescan. */
    @Test
    void unsplitTextMatchesAnIndependentRescanOracle() {
        String[] merges = {"a b", "b c", "ab c", "c d", "abc d", "a a", "aa b"};
        var tokenizer = prepare(Splitting.none(), null, List.of(merges));
        var random = new Random(42);
        for (int trial = 0; trial < 300; trial++) {
            var text = new StringBuilder();
            for (int i = 0, n = random.nextInt(40); i < n; i++) text.append((char) ('a' + random.nextInt(4)));
            assertArrayEquals(rescan(text.toString(), merges), tokenizer.encode(text.toString(), PLAIN), text::toString);
        }
        assertArrayEquals(new int[]{258}, tokenizer.encode("abc", PLAIN));
        assertArrayEquals(new int[]{'a', 256}, prepare(Splitting.none(), null, List.of("b c", "a b", "ab c")).encode("abc", PLAIN));
    }

    private static int[] rescan(String text, String[] merges) {
        var symbols = new ArrayList<String>();
        for (char c : text.toCharArray()) symbols.add(String.valueOf(c));
        while (true) {
            int rank = Integer.MAX_VALUE, index = -1;
            for (int i = 0; i + 1 < symbols.size(); i++) {
                for (int r = 0; r < merges.length && r < rank; r++) {
                    if (merges[r].equals(symbols.get(i) + " " + symbols.get(i + 1))) {
                        rank = r;
                        index = i;
                    }
                }
            }
            if (index < 0) break;
            symbols.set(index, symbols.get(index) + symbols.remove(index + 1));
        }
        var all = new ArrayList<>(List.of(BYTES));
        for (String merge : merges) all.add(merge.replace(" ", ""));
        return symbols.stream().mapToInt(all::indexOf).toArray();
    }

    @Test
    void expressionsSplitWithoutDroppingTextAndInvalidOnesAreRefused() {
        var merges = List.of("b " + G);
        String text = "ab c";
        assertArrayEquals(new int[]{'a', 256, 'c'}, prepare(Splitting.none(), null, merges).encode(text, PLAIN));
        var words = prepare(Splitting.pattern("[a-z]+"), null, merges);
        assertArrayEquals(ids(text), words.encode(text, PLAIN), "the gap between matches is its own piece");
        for (String pattern : List.of("[a-z]+", "\\d", "x*", "(?<=a)")) {
            var tokenizer = prepare(Splitting.pattern(pattern), null, merges);
            for (String value : List.of("", "ab 12 cd!", "We're  here!\n中文 １２３ 😀", "e\u0301")) {
                assertEquals(value, bytesOf(tokenizer, tokenizer.encode(value, PLAIN)), pattern + " / " + value);
            }
        }
        assertEquals(TokenizerFailure.Code.INVALID_DEFINITION, failure(() -> Splitting.pattern("[a-")).code());
        assertEquals(TokenizerFailure.Code.INVALID_DEFINITION, failure(() -> Splitting.pattern("")).code());
        assertEquals(TokenizerFailure.Code.UNSUPPORTED_RULE, failure(() -> Splitting.family("whole-text")).code());
        assertEquals(TokenizerFailure.Code.INVALID_DEFINITION, failure(() -> TokenizerDefinition.customBpe(null, null,
                BYTES, new int[256], new String[0], -1, -1)).code());
    }

    @Test
    void normalizationAppliesToOrdinaryTextAndNeedsEveryByte() {
        String decomposed = "e\u0301";
        assertArrayEquals(new int[]{0xc3, 0xa9}, prepare(Splitting.none(), Normalizer.Form.NFC, List.of()).encode(decomposed, PLAIN));
        assertArrayEquals(new int[]{'e', 0xcc, 0x81}, prepare(Splitting.none(), null, List.of()).encode(decomposed, PLAIN));
        assertArrayEquals(new int[]{'A'}, prepare(Splitting.none(), Normalizer.Form.NFKC, List.of()).encode("Ａ", PLAIN));
        var family = prepare(Splitting.family("gpt-2"), Normalizer.Form.NFC, List.of());
        var plain = prepare(Splitting.family("gpt-2"), null, List.of());
        String text = "caf" + decomposed + " Ａ 1/2 ﬁ";
        assertArrayEquals(plain.encode(Normalizer.normalize(text, Normalizer.Form.NFC), PLAIN), family.encode(text, PLAIN));
        // A control spelling is recognized before normalization and kept as written.
        var nfkc = prepare(Splitting.none(), Normalizer.Form.NFKC, List.of(), "<Ａ>");
        assertArrayEquals(new int[]{256}, nfkc.encode("<Ａ>", SPECIAL));
        // Without a token for every byte, normalized text could not be mapped back to the input.
        int[] types = new int[256];
        Arrays.fill(types, 1);
        types[4] = 5;
        var sparse = TokenizerDefinition.customBpe(Splitting.none(), Normalizer.Form.NFC, BYTES, types, new String[0], -1, -1);
        assertEquals(TokenizerFailure.Code.INVALID_DEFINITION, failure(() -> Tokenizer.prepare(sparse)).code());
    }

    @Test
    void aFamilyChosenThisWaySplitsAsTheNamedFamilyButKeepsItsOwnIdentityAndTypes() {
        var merges = List.of("h e", G + " t", G + "t he", "1 2", "' s");
        var tokens = new ArrayList<>(List.of(BYTES));
        for (String merge : merges) tokens.add(merge.replace(" ", ""));
        tokens.add("<|endoftext|>");
        int[] types = new int[tokens.size()];
        Arrays.fill(types, 1);
        String[] vocabulary = tokens.toArray(String[]::new), rules = merges.toArray(String[]::new);
        for (String name : Profile.GENERAL.keySet()) {
            var named = Tokenizer.prepare(new TokenizerDefinition("gpt2", name, Map.of(), vocabulary, types, rules, -1, -1));
            var custom = Tokenizer.prepare(TokenizerDefinition.customBpe(Splitting.family(name), null, vocabulary, types, rules, -1, -1));
            for (String text : List.of("the 123 it's", "Hello\n\n  world 1234567 he's THE", "中文 １２３ 😀")) {
                assertArrayEquals(named.encode(text, PLAIN), custom.encode(text, PLAIN), name + " / " + text);
            }
            assertNotEquals(named.definitionId(), custom.definitionId());
            assertTrue(custom.definitionId().startsWith("burr.bpe.v1:"));
            assertEquals(Tokenizer.EncoderPath.REFERENCE, custom.encoderPath());
            // A named family promotes <|endoftext|> to a control by its spelling; a custom definition keeps it ordinary.
            assertEquals(1, named.encode("<|endoftext|>", SPECIAL).length);
            assertEquals("<|endoftext|>".length(), custom.encode("<|endoftext|>", SPECIAL).length);
        }
    }

    @Test
    void identityRecordsSplittingAndNormalization() {
        var merges = List.of("a b");
        var seen = new java.util.HashSet<String>();
        for (var splitting : List.of(Splitting.none(), Splitting.family("gpt-2"), Splitting.family("smollm"),
                Splitting.pattern("[a-z]+"), Splitting.pattern("[a-z]")))
            for (var form : Arrays.asList(null, Normalizer.Form.NFC, Normalizer.Form.NFKC)) {
                String id = prepare(splitting, form, merges).definitionId();
                assertEquals(id, prepare(splitting, form, merges).definitionId(), "stable");
                assertTrue(seen.add(id), splitting + " " + form);
            }
    }

    @Test
    void controlSubsetsRecognizeOnlyTheListedSpellings() {
        var merges = List.of("h e", "he l", "hel l", "hell o");
        var tokenizer = prepare(Splitting.none(), null, merges, "<s>", "</s>", "[x]", "[x]tail");
        int s = 260, end = 261, x = 262, xtail = 263, hello = 259;
        assertArrayEquals(new int[]{s, hello, end}, tokenizer.encode("<s>hello</s>", SPECIAL, Set.of("<s>", "</s>")));
        int[] partial = tokenizer.encode("<s>hello</s>", SPECIAL, Set.of("<s>"));
        assertEquals(s, partial[0]);
        assertEquals(hello, partial[1]);
        assertEquals("</s>", bytesOf(tokenizer, Arrays.copyOfRange(partial, 2, partial.length)));
        assertArrayEquals(tokenizer.encode("<s>hello</s>", PLAIN), tokenizer.encode("<s>hello</s>", SPECIAL, Set.of()));
        // Every control listed: exactly full control parsing.
        String text = "[x]tail<s>[x]hello</s>";
        var all = Set.of("<s>", "</s>", "[x]", "[x]tail");
        assertArrayEquals(tokenizer.encode(text, SPECIAL), tokenizer.encode(text, SPECIAL, all));
        // Longest listed spelling first.
        assertArrayEquals(new int[]{xtail}, tokenizer.encode("[x]tail", SPECIAL, Set.of("[x]", "[x]tail")));
        assertArrayEquals(new int[]{x, 't', 'a', 'i', 'l'}, tokenizer.encode("[x]tail", SPECIAL, Set.of("[x]")));
        // A requested BOS is never merged with a literal one.
        assertArrayEquals(new int[]{s, s, hello}, tokenizer.encode("<s>hello", new EncodeOptions(true, true), Set.of("<s>")));
        // Counting and UTF-8 input agree with encoding.
        byte[] utf8 = ("é" + text).getBytes(StandardCharsets.UTF_8);
        for (var subset : List.of(Set.of("<s>"), Set.of("[x]"), Set.<String>of())) {
            int[] ids = tokenizer.encode("é" + text, SPECIAL, subset);
            assertEquals(ids.length, tokenizer.count("é" + text, SPECIAL, subset));
            assertArrayEquals(ids, tokenizer.encodeUtf8(utf8, 0, utf8.length, SPECIAL, subset));
            assertEquals(ids.length, tokenizer.countUtf8(utf8, 0, utf8.length, SPECIAL, subset));
        }
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, failure(() -> tokenizer.encode("x", SPECIAL, Set.of("<unknown>"))).code());
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, failure(() -> tokenizer.encode("x", SPECIAL, Set.of("hello"))).code());
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, failure(() -> tokenizer.encode("x", PLAIN, Set.of("<s>"))).code());
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, failure(() -> tokenizer.encode("x", SPECIAL, null)).code());
    }

    /** A named family's definition: user-defined tokens stay recognized whatever the subset lists. */
    @Test
    void controlSubsetsOnANamedFamilyKeepUserDefinedTokens() {
        // <|im_end|> is ordinary in the data; the gpt-2 family promotes it to a control by its spelling.
        var tokenizer = Tokenizer.prepare(ProfileTest.definition("gpt-2", Map.of(), false, "<|im_end|>"));
        int end = 260, tool = 261, imEnd = 262;
        assertArrayEquals(new int[]{imEnd}, tokenizer.encode("<|im_end|>", SPECIAL));
        String text = "<tool>he<|im_end|>x<|endoftext|>";
        int[] none = tokenizer.encode(text, SPECIAL, Set.of());
        assertArrayEquals(tokenizer.encode(text, PLAIN), none);
        assertEquals(tool, none[0]);
        int[] one = tokenizer.encode(text, SPECIAL, Set.of("<|im_end|>"));
        assertEquals(tool, one[0]);
        assertTrue(Arrays.stream(one).anyMatch(id -> id == imEnd));
        assertTrue(Arrays.stream(one).noneMatch(id -> id == end));
        assertArrayEquals(tokenizer.encode(text, SPECIAL), tokenizer.encode(text, SPECIAL, Set.of("<|im_end|>", "<|endoftext|>")));
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, failure(() -> tokenizer.encode(text, SPECIAL, Set.of("<tool>"))).code(),
                "a user-defined token is always recognized, so it is not a control to list");
    }

    @Test
    void controlSubsetFailuresReportTheirPlaceInTheWholeInput() {
        var tokens = new ArrayList<>(List.of(BYTES));
        tokens.add("<s>");
        tokens.add("<t>"); // a second control, so listing only <s> takes the subset route
        int[] types = new int[tokens.size()];
        Arrays.fill(types, 1);
        types[4] = 5;
        types[256] = 3;
        types[257] = 3;
        var tokenizer = Tokenizer.prepare(TokenizerDefinition.customBpe(Splitting.none(), null,
                tokens.toArray(String[]::new), types, new String[0], -1, -1));
        var missing = failure(() -> tokenizer.encode("<s>a\u0004", SPECIAL, Set.of("<s>")));
        assertEquals(TokenizerFailure.Code.UNREPRESENTABLE_INPUT, missing.code());
        assertEquals(TokenizerFailure.Unit.UTF16_INDEX, missing.unit());
        assertEquals(4, missing.position());
        assertArrayEquals(new int[]{256, 'a'}, tokenizer.encode("<s>a\u0004",
                new EncodeOptions(false, true, true), Set.of("<s>")), "skipMissingBytes drops the byte");
        byte[] utf8 = "é<s>\u0004".getBytes(StandardCharsets.UTF_8);
        var bytes = failure(() -> tokenizer.encodeUtf8(utf8, 0, utf8.length, SPECIAL, Set.of("<s>")));
        assertEquals(TokenizerFailure.Unit.UTF8_INDEX, bytes.unit());
        assertEquals(5, bytes.position());
        var surrogate = failure(() -> tokenizer.encode("<s>\ud800", SPECIAL, Set.of("<s>")));
        assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, surrogate.code());
        assertEquals(3, surrogate.position());
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS,
                failure(() -> tokenizer.encode("x", new EncodeOptions(true, true), Set.of("<s>"))).code(), "no BOS defined");
    }

    /** Lowercase words and the stretches between them, as {@code Splitting.pattern("[a-z]+")} divides text. */
    private static List<String> words(String text) {
        var pieces = new ArrayList<String>();
        var matcher = java.util.regex.Pattern.compile("[a-z]+|[^a-z]+").matcher(text);
        while (matcher.find()) pieces.add(matcher.group());
        return pieces;
    }

    @Test
    void functionsSplitLikeTheEquivalentExpressionButKeepTheirOwnIdentity() {
        var merges = List.of("b " + G, "a b", G + " c");
        var function = prepare(Splitting.function("lowercase-words.v1", CustomBpeTest::words), null, merges);
        var pattern = prepare(Splitting.pattern("[a-z]+"), null, merges);
        assertArrayEquals(new int[]{257, ' ', 'c'}, function.encode("ab c", PLAIN));
        String[] alphabet = {"a", "b", "c", " ", "  ", "\n", "1", "中", "😀", "e\u0301", "!"};
        var random = new Random(7);
        for (int trial = 0; trial < 500; trial++) {
            var text = new StringBuilder();
            for (int i = 0, n = random.nextInt(24); i < n; i++) text.append(alphabet[random.nextInt(alphabet.length)]);
            String value = text.toString();
            assertArrayEquals(pattern.encode(value, PLAIN), function.encode(value, PLAIN), value);
            assertEquals(value, bytesOf(function, function.encode(value, PLAIN)), value);
        }
        // The whole text as one piece is the same as no splitting.
        var whole = prepare(Splitting.function("whole-text", List::of), null, merges);
        assertArrayEquals(prepare(Splitting.none(), null, merges).encode("ab c ab", PLAIN), whole.encode("ab c ab", PLAIN));

        String id = function.definitionId();
        assertEquals(id, prepare(Splitting.function("lowercase-words.v1", text -> List.of(text)), null, merges).definitionId(),
                "the name stands for the function: the same name and data give the same identity");
        assertNotEquals(id, prepare(Splitting.function("lowercase-words.v2", CustomBpeTest::words), null, merges).definitionId());
        assertNotEquals(id, pattern.definitionId());
        assertNotEquals(prepare(Splitting.pattern("[a-z]+"), null, merges).definitionId(),
                prepare(Splitting.function("[a-z]+", CustomBpeTest::words), null, merges).definitionId(),
                "a function named like an expression is still a function");
        assertNotEquals(id, prepare(Splitting.function("lowercase-words.v1", CustomBpeTest::words), Normalizer.Form.NFC, merges).definitionId());
        assertEquals(Tokenizer.EncoderPath.REFERENCE, function.encoderPath());
        assertEquals("function lowercase-words.v1", Splitting.function("lowercase-words.v1", List::of).toString());
    }

    @Test
    void functionsSeeOnlyTheNormalizedTextBetweenRecognizedControls() {
        var seen = java.util.Collections.synchronizedList(new ArrayList<String>());
        var tokenizer = prepare(Splitting.function("recording", text -> {
            seen.add(text);
            return List.of(text);
        }), Normalizer.Form.NFC, List.of(), "<s>", "<t>");
        String text = "e\u0301<s>x<t>";
        tokenizer.encode(text, SPECIAL);
        assertEquals(List.of("\u00e9", "x"), seen, "no empty text after the last control");
        seen.clear();
        tokenizer.encode(text, SPECIAL, Set.of("<s>"));
        assertEquals(List.of("\u00e9", "x<t>"), seen);
        seen.clear();
        tokenizer.encode(text, PLAIN);
        assertEquals(List.of("\u00e9<s>x<t>"), seen);
        seen.clear();
        assertArrayEquals(new int[0], tokenizer.encode("", PLAIN));
        assertEquals(List.of(), seen, "never called for empty text");

        // Batches call the function from several threads.
        var texts = new ArrayList<String>();
        for (int i = 0; i < 64; i++) texts.add("ab c ".repeat(i) + "\u00e9");
        int[] counts = tokenizer.batch(4).count(texts, PLAIN);
        for (int i = 0; i < texts.size(); i++) assertEquals(tokenizer.encode(texts.get(i), PLAIN).length, counts[i]);
    }

    @Test
    void functionResultsMustBeTheTextInWholeNonemptyPieces() {
        String text = "ab😀";
        List<List<String>> wrong = List.of(
                List.of(),                              // omits the text
                List.of("ab"),                          // omits the end
                List.of("ab", "😀", "!"),               // adds text
                List.of("a", "", "b😀"),                // empty piece
                List.of("ab", "b😀"),                   // overlaps
                List.of("ba😀"),                        // different text
                List.of("ab\uD83D", "\uDE00"),          // divides a surrogate pair
                Arrays.asList("ab", null));             // missing piece
        for (var pieces : wrong) {
            var tokenizer = prepare(Splitting.function("fixed", ignored -> pieces), null, List.of());
            assertEquals(TokenizerFailure.Code.INVALID_DEFINITION, failure(() -> tokenizer.encode(text, PLAIN)).code(),
                    String.valueOf(pieces));
        }
        var none = prepare(Splitting.function("no-list", ignored -> null), null, List.of());
        assertEquals(TokenizerFailure.Code.INVALID_DEFINITION, failure(() -> none.encode(text, PLAIN)).code());
        var throwing = prepare(Splitting.function("throws", ignored -> {
            throw new IllegalStateException("application failure");
        }), null, List.of());
        assertEquals("application failure", assertThrows(IllegalStateException.class, () -> throwing.encode(text, PLAIN)).getMessage(),
                "an exception from the function propagates unchanged");

        java.util.function.Function<String, List<String>> any = List::of;
        for (String name : Arrays.asList(null, "", "   ", "a\nb", "x".repeat(Splitting.MAX_FUNCTION_NAME + 1))) {
            assertEquals(TokenizerFailure.Code.INVALID_DEFINITION, failure(() -> Splitting.function(name, any)).code(), name);
        }
        assertEquals(TokenizerFailure.Code.INVALID_DEFINITION, failure(() -> Splitting.function("named", null)).code());
        assertNotNull(Splitting.function("x".repeat(Splitting.MAX_FUNCTION_NAME), any));
    }
}
