package org.dynamisengine.burrtoken;

import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorShuffle;
import jdk.incubator.vector.VectorSpecies;

import static jdk.incubator.vector.VectorOperators.LSHL;
import static jdk.incubator.vector.VectorOperators.LSHR;
import static jdk.incubator.vector.VectorOperators.MIN;
import static jdk.incubator.vector.VectorOperators.XOR;

/**
 * Byte classes for {@link PackedEncoder} with the Vector API. Only loaded when the vector path is chosen, so the scalar
 * path runs without the incubator module.
 *
 * <p>Two table lookups give each byte one flag per class. The rest turns 64 flag bytes into eight 64-bit masks. It
 * works on all eight classes at once, because 128-bit Arm vectors have no instruction that collects one bit per byte.
 */
final class VectorPlanes {
    private static final VectorSpecies<Byte> BYTES = ByteVector.SPECIES_128;
    private static final VectorSpecies<Integer> INTS = IntVector.SPECIES_128;
    private static final VectorSpecies<Long> LONGS = LongVector.SPECIES_128;
    private static final ByteVector LOW, HIGH;
    static {
        // A byte gets a flag when the entries for its low and high half both have it. Bits follow the order in trade().
        byte[] low = new byte[16], high = new byte[16];
        rule(low, high, 0, 'A', 'O');
        rule(low, high, 0, 'a', 'o');
        rule(low, high, 1, 'P', 'Z');
        rule(low, high, 1, 'p', 'z');
        rule(low, high, 2, '0', '9');
        rule(low, high, 3, ' ', ' ');
        rule(low, high, 4, '\t', '\r');
        rule(low, high, 5, '\n', '\n');
        rule(low, high, 5, '\r', '\r');
        rule(low, high, 6, '\'', '\'');
        rule(low, high, 7, 0x80, 0xff);
        LOW = ByteVector.fromArray(BYTES, low, 0);
        HIGH = ByteVector.fromArray(BYTES, high, 0);
    }

    private static void rule(byte[] low, byte[] high, int bit, int from, int to) {
        for (int c = from; c <= to; c++) {
            low[c & 15] |= (byte) (1 << bit);
            high[c >>> 4] |= (byte) (1 << bit);
        }
    }

    /** Bytes 0 4 8 12, 1 5 9 13 and so on. */
    private static final VectorShuffle<Byte> BY_FOUR = VectorShuffle.fromOp(BYTES, i -> (i & 3) * 4 + (i >>> 2));
    private static final VectorShuffle<Byte> BY_TWO = VectorShuffle.fromOp(BYTES, i -> (i & 7) * 2 + (i >>> 3));
    private static final VectorShuffle<Integer> SWAP = VectorShuffle.fromOp(INTS, i -> i ^ 2);
    private static final VectorMask<Integer> ODD = VectorMask.fromLong(INTS, 0b1010);
    private static final VectorMask<Integer> UPPER = VectorMask.fromLong(INTS, 0b1100);

    private VectorPlanes() {}

    /** Leading ASCII letters of the requested case in one complete 16-byte window. */
    static int caseRun(byte[] bytes, int at, boolean lower) {
        var relative = ByteVector.fromArray(BYTES, bytes, at).sub((byte) (lower ? 'a' : 'A'));
        return relative.compare(jdk.incubator.vector.VectorOperators.UGT, (byte) 25).firstTrue();
    }

    /** Three short passes in place. One long loop would pass the compiler's inlining limit and allocate vectors. */
    static void fill(byte[] b, int blocks, long[] planes) {
        flags(b, blocks * 8, planes);
        trade(blocks * 8, planes);
        join(blocks * 8, planes);
    }

    /** One flag byte per text byte, with every fourth byte side by side. */
    private static void flags(byte[] b, int end, long[] planes) {
        for (int i = 0; i < end; i += 2) {
            ByteVector text = ByteVector.fromArray(BYTES, b, i << 3);
            ByteVector low = text.and((byte) 15).selectFrom(LOW), high = text.lanewise(LSHR, 4).selectFrom(HIGH);
            low.and(high).rearrange(BY_FOUR).reinterpretAsLongs().intoArray(planes, i);
        }
    }

    private static void trade(int end, long[] planes) {
        for (int to = 0; to < end; to += 8) {
            // Written out in place: Native Image does not inline small helpers here, and a vector returned from a
            // call is allocated and loses its exact type, which stops the compiler from using vector instructions.
            LongVector l0 = LongVector.fromArray(LONGS, planes, to), l1 = LongVector.fromArray(LONGS, planes, to + 2);
            LongVector l2 = LongVector.fromArray(LONGS, planes, to + 4), l3 = LongVector.fromArray(LONGS, planes, to + 6);
            IntVector a0 = l0.reinterpretAsInts(), a1 = l1.reinterpretAsInts();
            IntVector a2 = l2.reinterpretAsInts(), a3 = l3.reinterpretAsInts();
            // Deal the 64 bytes into four vectors, so that vector r holds bytes r, r + 4, r + 8 and so on.
            IntVector b0 = a0.blend(l1.lanewise(LSHL, 32).reinterpretAsInts(), ODD);
            IntVector b1 = l0.lanewise(LSHR, 32).reinterpretAsInts().blend(a1, ODD);
            IntVector b2 = a2.blend(l3.lanewise(LSHL, 32).reinterpretAsInts(), ODD);
            IntVector b3 = l2.lanewise(LSHR, 32).reinterpretAsInts().blend(a3, ODD);
            LongVector c0 = b0.blend(b2.rearrange(SWAP), UPPER).reinterpretAsLongs();
            LongVector c1 = b1.blend(b3.rearrange(SWAP), UPPER).reinterpretAsLongs();
            LongVector c2 = b0.rearrange(SWAP).blend(b2, UPPER).reinterpretAsLongs();
            LongVector c3 = b1.rearrange(SWAP).blend(b3, UPPER).reinterpretAsLongs();
            // Trade bits between vectors until each half byte holds one class for four neighbouring bytes. Vector k
            // ends with bits k and k + 4 of the flags, which sets the order of the classes in PackedEncoder.
            LongVector d = c0.lanewise(LSHR, 1).lanewise(XOR, c1).and(0x5555555555555555L);
            c1 = c1.lanewise(XOR, d);
            c0 = c0.lanewise(XOR, d.lanewise(LSHL, 1));
            d = c2.lanewise(LSHR, 1).lanewise(XOR, c3).and(0x5555555555555555L);
            c3 = c3.lanewise(XOR, d);
            c2 = c2.lanewise(XOR, d.lanewise(LSHL, 1));
            d = c0.lanewise(LSHR, 2).lanewise(XOR, c2).and(0x3333333333333333L);
            c2.lanewise(XOR, d).intoArray(planes, to + 4);
            c0.lanewise(XOR, d.lanewise(LSHL, 2)).intoArray(planes, to);
            d = c1.lanewise(LSHR, 2).lanewise(XOR, c3).and(0x3333333333333333L);
            c3.lanewise(XOR, d).intoArray(planes, to + 6);
            c1.lanewise(XOR, d.lanewise(LSHL, 2)).intoArray(planes, to + 2);
        }
    }

    /** Join neighbouring half bytes, then put one class in each 64-bit lane. */
    private static void join(int end, long[] planes) {
        for (int i = 0; i < end; i += 2) {
            LongVector v = LongVector.fromArray(LONGS, planes, i);
            LongVector d = v.lanewise(LSHR, 4).lanewise(XOR, v).and(0x00f000f000f000f0L);
            v = v.lanewise(XOR, d).lanewise(XOR, d.lanewise(LSHL, 4));
            v.reinterpretAsBytes().rearrange(BY_TWO).reinterpretAsLongs().intoArray(planes, i);
        }
    }

    /** The least of 16 ints. */
    static int least(int[] v, int i) {
        var a = IntVector.fromArray(INTS, v, i).min(IntVector.fromArray(INTS, v, i + 4));
        var b = IntVector.fromArray(INTS, v, i + 8).min(IntVector.fromArray(INTS, v, i + 12));
        return a.min(b).reduceLanes(MIN);
    }

}
