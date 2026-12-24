package org.dynamisengine.burrtoken;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A byte-level BPE family, as the pinned llama.cpp (b12977, llama-vocab.cpp) defines it: the splitting rules for its
 * {@code tokenizer.ggml.pre} name, whether whole words are looked up before merging, and whether decoding tidies spaces.
 *
 * <p>Each rule is matched as llama.cpp matches it: on a copy of the text in which every character from 128 up stands for
 * its class in {@link CharacterTable}, with each Unicode property replaced by those classes.
 */
final class Profile {
    private static final String GPT2 = "'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)";
    private static final String CONTRACTIONS = "(?:'[sS]|'[tT]|'[rR][eE]|'[vV][eE]|'[mM]|'[lL][lL]|'[dD])";
    private static final String QWEN2 = CONTRACTIONS + "|[^\\r\\n\\p{L}\\p{N}]?\\p{L}+|\\p{N}| ?[^\\s\\p{L}\\p{N}]+[\\r\\n]*"
            + "|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+";
    // o200k as llama.cpp writes it for std::regex: an upper-case run is letters or marks that are not a-z, a lower-case
    // run those that are not A-Z. With collapsed classes every letter from 128 up counts as both.
    private static final String UPPER = "((?=[\\p{L}\\p{M}])([^a-z]))", LOWER = "((?=[\\p{L}\\p{M}])([^A-Z]))";
    private static final String GPT4O = "[^\\r\\n\\p{L}\\p{N}]?" + UPPER + "*" + LOWER + "+" + CONTRACTIONS + "?"
            + "|[^\\r\\n\\p{L}\\p{N}]?" + UPPER + "+" + LOWER + "*" + CONTRACTIONS + "?"
            + "|\\p{N}{1,3}| ?[^\\s\\p{L}\\p{N}]+[\\r\\n/]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+";
    private static final String LLAMA3_RULE = "(?:'[sS]|'[tT]|'[rR][eE]|'[vV][eE]|'[mM]|'[lL][lL]|'[dD])|"
            + "[^\\r\\n\\p{L}\\p{N}]?\\p{L}+|\\p{N}{1,3}| ?[^\\s\\p{L}\\p{N}]+[\\r\\n]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+";

    // llama.cpp's collapsed categories (unicode.cpp, unicode_regex_split): the stand-in for each class, and the ASCII
    // characters that belong to it.
    private static final String[][] PROPERTY = {
            {"\\p{N}", "N"}, {"\\p{L}", "U,L,X"}, {"\\p{P}", "P"}, {"\\p{M}", "M"}, {"\\p{S}", "S"},
            {"\\p{Lu}", "U"}, {"\\p{Ll}", "L"}, {"\\p{Lt}", "X"}, {"\\p{Lm}", "X"}, {"\\p{Lo}", "X"}};
    private static final Map<String, String> STAND_IN = Map.of("N", "Ñ", "X", "Ò", "P", "Ó",
            "M", "Ô", "S", "Õ", "U", "Ö", "L", "×");
    private static final Map<String, String> ASCII = Map.of("N", "0-9", "X", "", "U", "A-Z", "L", "a-z",
            "P", "!-#%-*,-/:-;?-@\\[-\\]_\\{\\}", "M", "", "S", "\\$\\+<->^`\\|\\~");

    /** The families a definition may name. The qualified Llama 3.1 profile is separate and does not use this path. */
    static final Map<String, Profile> GENERAL = Map.of(
            "gpt-2", new Profile("gpt-2", false, true, PackedEncoder.GPT2_RULES, GPT2),
            "smollm", new Profile("smollm", false, false, PackedEncoder.SMOLLM_RULES, "\\p{N}", GPT2),
            "qwen2", new Profile("qwen2", false, false, PackedEncoder.QWEN2_RULES, QWEN2),
            "gpt-4o", new Profile("gpt-4o", false, false, PackedEncoder.OSS_RULES, GPT4O));

    // Literal splitting expressions from the b12977 survey. Compile only on explicit opt-in.
    private static final class Survey {
        static final Map<String, List<String>> RULES = Map.ofEntries(
            Map.entry("deepseek-llm", List.of("[\r\n]",
                    "\\s?[A-Za-zµÀ-ÖØ-öø-ƺƼ-ƿǄ-ʓʕ-ʯͰ-ͳͶͷͻ-ͽͿΆΈ-ΊΌΎ-ΡΣ-ϵϷ-ҁҊ-ԯԱ-ՖႠ-ჅᎠ-Ᏽᏸ-ᏽᲐ-ᲺᲽ-Ჿᴀ-ᴫᵫ-ᵷᵹ-ᶚḀ-ἕἘ-Ἕἠ-ὅὈ-Ὅὐ-ὗὙὛὝὟ-ώᾀ-ᾴᾶ-ᾼιῂ-ῄῆ-ῌῐ-ΐῖ-Ίῠ-Ῥῲ-ῴῶ-ῼℂℇℊ-ℓℕℙ-ℝℤΩℨK-ℭℯ-ℴℹℼ-ℿⅅ-ⅉⅎↃↄⰀ-ⱻⱾ-ⳤⳫ-ⳮⳲⳳꙀ-ꙭꚀ-ꚛꜢ-ꝯꝱ-ꞇꞋ-ꞎꭰ-ꮿﬀ-ﬆﬓ-ﬗＡ-Ｚａ-ｚ𐐀-𐑏𐒰-𐓓𐓘-𐓻𐲀-𐲲𐳀-𐳲𑢠-𑣟𞤀-𞥃]+",
                    "\\s?[!-/:-~！-／：-～‘-‟　-。]+",
                    "\\s+$",
                    "[一-龥ࠀ-一가-퟿]+",
                    "\\p{N}+")),
            Map.entry("deepseek-coder", List.of("[\r\n]",
                    "\\s?\\p{L}+",
                    "\\s?\\p{P}+",
                    "[一-龥ࠀ-一가-퟿]+",
                    "\\p{N}")),
            Map.entry("falcon", List.of("[\\p{P}\\$\\+<=>\\^~\\|`]+",
                    GPT2,
                    "[0-9][0-9][0-9]")),
            Map.entry("mpt", List.of(GPT2)),
            Map.entry("starcoder", List.of("\\p{N}",
                    GPT2)),
            Map.entry("refact", List.of("\\p{N}",
                    GPT2)),
            Map.entry("command-r", List.of("\\p{N}",
                    GPT2)),
            Map.entry("qwen35", List.of("(?:'[sS]|'[tT]|'[rR][eE]|'[vV][eE]|'[mM]|'[lL][lL]|'[dD])|[^\\r\\n\\p{L}\\p{N}]?[\\p{L}\\p{M}]+|\\p{N}| ?[^\\s\\p{L}\\p{M}\\p{N}]+[\\r\\n]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+")));
    }

    static Profile experimental(String name, boolean cleanSpaces) {
        if (name.equals("tekken")) {
            String rule = "[^\\r\\n\\p{L}\\p{N}]?" + UPPER + "*" + LOWER + "+|[^\\r\\n\\p{L}\\p{N}]?"
                    + UPPER + "+" + LOWER + "*|\\p{N}| ?[^\\s\\p{L}\\p{M}\\p{N}]+[\\r\\n/]*"
                    + "|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+";
            return new Profile(name, true, cleanSpaces, -1, rule);
        }
        if (name.equals("llama-bpe")) return new Profile(name, true, cleanSpaces, -1, LLAMA3_RULE);
        var rules = Survey.RULES.get(name);
        if (rules == null) throw new InvalidArgument(TokenizerFailure.Code.UNSUPPORTED_RULE, "Unknown survey profile");
        return new Profile(name, false, cleanSpaces, -1, rules.toArray(String[]::new));
    }

    /** Llama 3 through the general path, only to check the general path against the qualified one. */
    static final Profile LLAMA3 = new Profile("llama-bpe", true, true, -1, LLAMA3_RULE);

    static final Profile JSON_GPT2 = new Profile("hf-gpt-2", false, false, PackedEncoder.GPT2_RULES, GPT2);

    // These JSON profiles match Unicode scalars directly, without GGUF's collapsed classes.
    static final String QWEN_JSON = "(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\\r\\n\\p{L}\\p{N}]?\\p{L}+|\\p{N}|"
            + " ?[^\\s\\p{L}\\p{N}]+[\\r\\n]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+";
    static final String TEKKEN_JSON =
            "[^\\r\\n\\p{L}\\p{N}]?[\\p{Lu}\\p{Lt}\\p{Lm}\\p{Lo}\\p{M}]*[\\p{Ll}\\p{Lm}\\p{Lo}\\p{M}]+|"
            + "[^\\r\\n\\p{L}\\p{N}]?[\\p{Lu}\\p{Lt}\\p{Lm}\\p{Lo}\\p{M}]+[\\p{Ll}\\p{Lm}\\p{Lo}\\p{M}]*|"
            + "\\p{N}| ?[^\\s\\p{L}\\p{M}\\p{N}]+[\\r\\n/]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+";

    final Pattern unicodeSplit;
    final java.text.Normalizer.Form normalization;
    /** Chosen by the application through TokenizerDefinition.customBpe: its token types are used as given. */
    final boolean custom;
    /** Custom only: all ordinary text between controls is one piece. */
    final boolean unsplit;
    /** Custom only: the application's splitting function, or null. */
    final java.util.function.Function<String, ? extends List<String>> splitter;

    private Profile(String name, boolean wholeWords, String rule, java.text.Normalizer.Form normalization) {
        this.name = name;
        custom = false;
        unsplit = false;
        splitter = null;
        this.wholeWords = wholeWords;
        cleanSpaces = false;
        packed = -1;
        rules = List.of(rule);
        compiled = new Rule[0];
        this.normalization = normalization;
        unicodeSplit = Pattern.compile(rule, Pattern.UNICODE_CHARACTER_CLASS);
    }

    static Profile json(boolean tekken, boolean wholeWords, java.text.Normalizer.Form normalization) {
        String suffix = normalization == null ? "none" : normalization.name();
        return new Profile((tekken ? "hf-tekken-" : "hf-qwen-") + suffix, wholeWords,
                tekken ? TEKKEN_JSON : QWEN_JSON, normalization);
    }

    final String name;
    final boolean wholeWords;
    final boolean cleanSpaces;
    /** The packed encoder's rules for this family, or -1 when only the general path serves it. */
    final int packed;
    final List<String> rules;
    final Rule[] compiled;

    record Rule(Pattern pattern, boolean classes) {}

    private Profile(String name, boolean wholeWords, boolean cleanSpaces, int packed, String... rules) {
        this.name = name;
        custom = false;
        unsplit = false;
        splitter = null;
        unicodeSplit = null;
        normalization = null;
        this.packed = packed;
        this.wholeWords = wholeWords;
        this.cleanSpaces = cleanSpaces;
        this.rules = List.of(rules);
        compiled = new Rule[rules.length];
        for (int i = 0; i < rules.length; i++) compiled[i] = compile(rules[i]);
    }

    /**
     * A custom profile. Its name records the splitting kind and normalization, so the definition identity separates it
     * from every named family, and the identity's rule list records the family rules, the expression or the function's
     * name. It always uses the general encoder.
     */
    static Profile custom(Splitting splitting, java.text.Normalizer.Form normalization) {
        String suffix = normalization == null ? "" : "+" + normalization.name();
        return switch (splitting.kind) {
            case FAMILY -> new Profile("custom:" + splitting.value + suffix, GENERAL.get(splitting.value), null, null,
                    normalization);
            case NONE -> new Profile("custom:none" + suffix, null, null, null, normalization);
            case PATTERN -> new Profile("custom:pattern" + suffix, null, splitting.value, null, normalization);
            case FUNCTION -> new Profile("custom:function" + suffix, null, splitting.value, splitting.function,
                    normalization);
        };
    }

    private Profile(String name, Profile family, String rule,
                    java.util.function.Function<String, ? extends List<String>> function,
                    java.text.Normalizer.Form normalization) {
        this.name = name;
        custom = true;
        this.normalization = normalization;
        packed = -1;
        splitter = function;
        if (function != null) {
            // The rule is the function's name, which stands for it in the identity.
            wholeWords = false;
            cleanSpaces = false;
            rules = List.of(rule);
            compiled = new Rule[0];
            unicodeSplit = null;
            unsplit = false;
        } else if (family != null) {
            wholeWords = family.wholeWords;
            cleanSpaces = family.cleanSpaces;
            rules = family.rules;
            compiled = family.compiled;
            unicodeSplit = null;
            unsplit = false;
        } else if (rule != null) {
            wholeWords = false;
            cleanSpaces = false;
            rules = List.of(rule);
            compiled = new Rule[0];
            unicodeSplit = Pattern.compile(rule, Pattern.UNICODE_CHARACTER_CLASS);
            unsplit = false;
        } else {
            wholeWords = false;
            cleanSpaces = false;
            rules = List.of();
            compiled = new Rule[0];
            unicodeSplit = null;
            unsplit = true;
        }
    }

    /** The stand-in character for a code point, as llama.cpp collapses it. */
    static char standIn(int codePoint) {
        if (codePoint < 128) return (char) codePoint;
        return switch (CharacterTable.of(codePoint)) {
            case CharacterTable.SPACE -> '\u000B';
            case CharacterTable.NUMBER -> 'Ñ';
            case CharacterTable.LETTER -> 'Ò';
            case CharacterTable.PUNCTUATION -> 'Ó';
            case CharacterTable.MARK -> 'Ô';
            case CharacterTable.SYMBOL -> 'Õ';
            case CharacterTable.UPPER -> 'Ö';
            case CharacterTable.LOWER -> '×';
            default -> 'Ð';
        };
    }

    private static Rule compile(String rule) {
        boolean classes = false;
        for (String[] p : PROPERTY) classes |= rule.contains(p[0]);
        if (!classes) return new Rule(Pattern.compile(javaClasses(rule)), false);
        var out = new StringBuilder();
        boolean inside = false;
        for (int i = 0; i < rule.length(); i++) {
            char c = rule.charAt(i);
            if (c == '[' && (i == 0 || rule.charAt(i - 1) != '\\')) { out.append('['); inside = true; continue; }
            if (inside && c == ']' && rule.charAt(i - 1) != '\\') { out.append(']'); inside = false; continue; }
            if (c == '\\' && i + 3 < rule.length() && rule.charAt(i + 1) == 'p' && rule.charAt(i + 2) == '{') {
                int close = rule.indexOf('}', i + 3);
                String kinds = null;
                if (close >= 0 && close <= i + 10) {
                    for (String[] p : PROPERTY) if (p[0].equals(rule.substring(i, close + 1))) kinds = p[1];
                }
                if (kinds != null) {
                    if (!inside) out.append('[');
                    for (String k : kinds.split(",")) out.append(STAND_IN.get(k)).append(ASCII.get(k));
                    if (!inside) out.append(']');
                    i = close;
                    continue;
                }
            }
            out.append(c);
        }
        return new Rule(Pattern.compile(javaClasses(out.toString())), true);
    }

    /** ECMAScript reads '[' and '&' inside a character class literally. Java does not, so escape them. */
    private static String javaClasses(String rule) {
        var out = new StringBuilder();
        boolean inside = false;
        for (int i = 0; i < rule.length(); i++) {
            char c = rule.charAt(i);
            if (c == '\\' && i + 1 < rule.length()) { out.append(c).append(rule.charAt(++i)); continue; }
            if (!inside && c == '[') {
                inside = true;
                out.append(c);
                if (i + 1 < rule.length() && rule.charAt(i + 1) == '^') out.append(rule.charAt(++i));
                if (i + 1 < rule.length() && rule.charAt(i + 1) == ']') { out.append("\\]"); i++; }
                continue;
            }
            if (inside && (c == '[' || c == '&')) { out.append('\\').append(c); continue; }
            if (inside && c == ']') inside = false;
            out.append(c);
        }
        return out.toString();
    }
}
