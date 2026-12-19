package org.dynamisengine.burrtoken.conformance;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Pinned Llama 3.1 conformance replay. Runs through the tokenizer supplied by the consumer. */
public final class ConformanceSuite {
    private ConformanceSuite() {}

    public interface Subject {
        int[] encode(String text, boolean addBos, boolean parseSpecial);
        String decode(int[] ids, boolean renderSpecial);
        byte[] tokenBytes(int id, boolean renderSpecial);
        int vocabularySize();
        boolean isEndOfGeneration(int id);
    }

    public record Result(int encodes, int decodes, int piecesPerMode) {}

    /** A subject that also encodes UTF-8 bytes, for {@link #verifyUtf8}. From BurrToken 1.1.0. */
    public interface Utf8Subject extends Subject {
        int[] encodeUtf8(byte[] input, int offset, int length, boolean addBos, boolean parseSpecial);

        /** The failure as {@code "CODE UNIT position"}, such as {@code "MALFORMED_INPUT UTF8_INDEX 6"}, else null. */
        String failure(RuntimeException e);
    }

    /**
     * Byte-input counts, kept apart by what they were compared with. {@code pinnedEncodes} gave llama.cpp's pinned
     * IDs. {@code stringComparisons} gave the subject's own IDs for the same text as a String, which {@link #verify}
     * checks against llama.cpp. {@code refusals} were malformed UTF-8 refused at the expected byte, and
     * {@code rangeRefusals} slices outside their array.
     */
    public record Utf8Result(int pinnedEncodes, int stringComparisons, int refusals, int rangeRefusals) {}

    /** Throws on the first mismatch. The subject must already hold the qualified model definition. */
    public static Result verify(Subject subject) throws IOException {
        Map<String, String> cases = new HashMap<>();
        for (String line : lines("inputs.tsv")) {
            String[] f = line.split("\t", -1);
            cases.put(f[0], new String(HexFormat.of().parseHex(f[1]), StandardCharsets.UTF_8));
        }
        require(cases.size() == 665, "case count");
        List<String> expected = lines("expected.tsv");
        require(expected.size() == 2660, "expected row count");
        for (String row : expected) {
            String[] f = row.split("\t", -1);
            String options = f[0] + " BOS=" + f[1] + " parseSpecial=" + f[2];
            int[] ids = subject.encode(cases.get(f[0]), f[1].equals("1"), f[2].equals("1"));
            require(ids.length == Integer.parseInt(f[3]), "count for " + options);
            var digest = sha256();
            for (int id : ids) updateInt(digest, id);
            require(hex(digest).equals(f[4]), "ordered IDs for " + options);
            for (int mode = 0; mode <= 1; mode++) {
                digest.update(subject.decode(ids, mode == 1).getBytes(StandardCharsets.UTF_8));
                require(hex(digest).equals(f[5 + mode]), "decoded text mode " + mode + " for " + options);
            }
        }
        List<String> pieceHashes = lines("pieces.sha256");
        require(pieceHashes.size() == 2, "expected piece digests");
        int width = subject.vocabularySize();
        require(width == 128256, "vocabulary width");
        for (int mode = 0; mode <= 1; mode++) {
            var digest = sha256();
            for (int id = 0; id < width; id++) {
                byte[] piece = subject.tokenBytes(id, mode == 1);
                updateInt(digest, piece.length);
                digest.update(piece);
                if (mode == 0) {
                    boolean expectedEnd = id == 128001 || id == 128008 || id == 128009;
                    require(subject.isEndOfGeneration(id) == expectedEnd, "EOG flag for ID " + id);
                }
            }
            require(hex(digest).equals(pieceHashes.get(mode)), "vocabulary bytes for mode " + mode);
        }
        return new Result(expected.size(), 2 * expected.size(), width);
    }

    /**
     * Throws on the first mismatch. Replays every pinned case as UTF-8 inside a larger array, then the fixed byte cases
     * of {@code utf8-cases.tsv}, then 4,000 seeded mixes of valid and malformed UTF-8 judged by the JDK's strict decoder.
     * The caller's array must never change.
     */
    public static Utf8Result verifyUtf8(Utf8Subject subject) throws IOException {
        Map<String, byte[]> cases = new HashMap<>();
        for (String line : lines("inputs.tsv")) {
            String[] f = line.split("\t", -1);
            String text = new String(HexFormat.of().parseHex(f[1]), StandardCharsets.UTF_8);
            cases.put(f[0], text.getBytes(StandardCharsets.UTF_8));
        }
        require(cases.size() == 665, "case count");
        List<String> expected = lines("expected.tsv");
        require(expected.size() == 2660, "expected row count");
        for (String row : expected) {
            String[] f = row.split("\t", -1);
            String options = f[0] + " BOS=" + f[1] + " parseSpecial=" + f[2] + " as UTF-8";
            byte[] text = cases.get(f[0]);
            byte[] backing = new byte[text.length + 5];
            Arrays.fill(backing, (byte) 0xff);
            System.arraycopy(text, 0, backing, 3, text.length);
            int[] ids = encodeUnchanged(subject, backing, 3, text.length, f[1].equals("1"), f[2].equals("1"));
            require(ids.length == Integer.parseInt(f[3]), "count for " + options);
            var digest = sha256();
            for (int id : ids) updateInt(digest, id);
            require(hex(digest).equals(f[4]), "ordered IDs for " + options);
        }
        int[] counts = new int[3];
        List<String> fixed = lines("utf8-cases.tsv");
        require(fixed.size() == 1546, "UTF-8 case count");
        for (String row : fixed) {
            String[] f = row.split("\t", -1);
            check(subject, HexFormat.of().parseHex(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]),
                    f[4].equals("1"), f[5].equals("1"), f[6], f[0], counts);
        }
        String[] pieces = {"61", "20746865", "78787878787878787878787878787878787878787878787878787878787878787878",
            "c3a9", "e4b8ad", "f09f9a80", "3c7c656f745f69647c3e", "3c7c656f745f6964", "0a0a", "610062",
            "80", "bf", "c0af", "c1bf", "c2", "df", "e09fbf", "e0a0", "eda080", "ed9fbf", "efbf", "f08fbfbf", "f09080",
            "f4908080", "f48fbfbf", "f5", "ff", "e4b8"};
        var random = new Random(20261219);
        for (int i = 0; i < 4000; i++) {
            var bytes = new ByteArrayOutputStream();
            for (int j = random.nextInt(12); j > 0; j--) {
                // The first ten pieces are valid, the rest malformed.
                int k = random.nextInt(100) < 85 ? random.nextInt(10) : 10 + random.nextInt(pieces.length - 10);
                bytes.writeBytes(HexFormat.of().parseHex(pieces[k]));
            }
            byte[] b = bytes.toByteArray();
            var in = ByteBuffer.wrap(b);
            boolean malformed = StandardCharsets.UTF_8.newDecoder().decode(in, CharBuffer.allocate(b.length), true).isError();
            check(subject, b, 0, b.length, i % 3 == 0, i % 2 == 0, malformed ? "MALFORMED_INPUT UTF8_INDEX " + in.position() : "text",
                    "seeded case " + i, counts);
        }
        return new Utf8Result(expected.size(), counts[0], counts[1], counts[2]);
    }

    private static void check(Utf8Subject subject, byte[] backing, int offset, int length, boolean bos, boolean special,
                              String expected, String name, int[] counts) {
        String context = name + " BOS=" + bos + " parseSpecial=" + special;
        if (expected.equals("range")) {
            try {
                encodeUnchanged(subject, backing, offset, length, bos, special);
            } catch (IndexOutOfBoundsException e) {
                counts[2]++;
                return;
            }
            throw new AssertionError("Conformance mismatch: a slice outside its array was accepted for " + context);
        }
        if (expected.equals("text")) {
            String text = new String(backing, offset, length, StandardCharsets.UTF_8);
            int[] ids = encodeUnchanged(subject, backing, offset, length, bos, special);
            require(Arrays.equals(subject.encode(text, bos, special), ids), "IDs against the String for " + context);
            counts[0]++;
            return;
        }
        try {
            encodeUnchanged(subject, backing, offset, length, bos, special);
        } catch (RuntimeException e) {
            String failure = subject.failure(e);
            require(expected.equals(failure), "failure " + failure + " instead of " + expected + " for " + context);
            counts[1]++;
            return;
        }
        throw new AssertionError("Conformance mismatch: malformed UTF-8 accepted for " + context);
    }

    private static int[] encodeUnchanged(Utf8Subject subject, byte[] backing, int offset, int length, boolean bos, boolean special) {
        byte[] copy = backing.clone();
        try {
            return subject.encodeUtf8(backing, offset, length, bos, special);
        } finally {
            require(Arrays.equals(copy, backing), "the caller's bytes changed");
        }
    }

    private static List<String> lines(String name) throws IOException {
        var stream = ConformanceSuite.class.getResourceAsStream("/burr-suite/" + name);
        if (stream == null) throw new IOException("Missing conformance resource " + name);
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.US_ASCII))) {
            return reader.lines().toList();
        }
    }

    private static void updateInt(MessageDigest digest, int value) {
        for (int shift = 0; shift < 32; shift += 8) digest.update((byte) (value >>> shift));
    }

    private static String hex(MessageDigest digest) {
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void require(boolean ok, String context) {
        if (!ok) throw new AssertionError("Conformance mismatch: " + context);
    }
}
