package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Exact raw token alignment. Byte positions are absolute in the array. Character ranges
 * cover intersecting scalars relative to the slice, and can overlap across tokens. */
public final class TokenAlignment {
    private TokenAlignment() {}

    public record Span(int id, int byteStart, int byteEnd, int utf16Start, int utf16End,
                       int scalarStart, int scalarEnd, boolean partialStart, boolean partialEnd,
                       boolean inserted) {}

    public static List<Span> of(Tokenizer tokenizer, String input, EncodeOptions options) {
        int[] ids = tokenizer.encode(input, lossless(options));
        byte[] bytes = input.getBytes(UTF_8);
        return align(tokenizer, bytes, 0, bytes.length, options, ids);
    }

    public static List<Span> ofUtf8(Tokenizer tokenizer, byte[] bytes, int offset, int length, EncodeOptions options) {
        int[] ids = tokenizer.encodeUtf8(bytes, offset, length, lossless(options));
        return align(tokenizer, bytes, offset, length, options, ids);
    }

    static EncodeOptions lossless(EncodeOptions options) {
        if (options.skipMissingBytes()) throw new IllegalArgumentException("Lossy encoding is disabled");
        return options;
    }

    private static List<Span> align(Tokenizer tokenizer, byte[] bytes, int offset, int length,
                                    EncodeOptions options, int[] ids) {
        if (length != 0 && tokenizer.addsSpacePrefix())
            throw new IllegalStateException("Synthetic space prefixes cannot be aligned losslessly");
        var result = new ArrayList<Span>(ids.length);
        int at = offset, scalarByte = offset, units = 0, scalars = 0;
        for (int i = 0; i < ids.length; i++) {
            if (i == 0 && options.addBos()) {
                if (ids[i] < 0) throw new IllegalArgumentException("Missing BOS");
                result.add(new Span(ids[i], at, at, 0, 0, 0, 0, false, false, true));
                continue;
            }
            byte[] piece = tokenizer.tokenBytes(ids[i], true);
            if (piece.length == 0 || piece.length > offset + length - at ||
                    !Arrays.equals(piece, 0, piece.length, bytes, at, at + piece.length))
                throw new IllegalStateException("Token bytes cannot be aligned losslessly");
            int start = at, firstUnit = units, firstScalar = scalars;
            boolean partialStart = at != scalarByte;
            at += piece.length;
            while (scalarByte < at) {
                int width = width(bytes[scalarByte]);
                if (scalarByte + width > at) break;
                scalarByte += width;
                units += width == 4 ? 2 : 1;
                scalars++;
            }
            boolean partialEnd = scalarByte != at;
            int extra = partialEnd ? (width(bytes[scalarByte]) == 4 ? 2 : 1) : 0;
            result.add(new Span(ids[i], start, at, firstUnit, units + extra, firstScalar,
                    scalars + (partialEnd ? 1 : 0), partialStart, partialEnd, false));
        }
        if (at != offset + length) throw new IllegalStateException("Unmapped input");
        return List.copyOf(result);
    }

    // The tokenizer has already validated RFC 3629.
    private static int width(byte lead) {
        int b = lead & 255;
        return b < 128 ? 1 : b < 224 ? 2 : b < 240 ? 3 : 4;
    }
}
