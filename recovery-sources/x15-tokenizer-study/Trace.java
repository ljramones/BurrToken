package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.Arrays;

public final class Trace {
    public static final ArrayList<byte[]> spans = new ArrayList<>();
    public static final ArrayList<Integer> controls = new ArrayList<>();
    public static void clear() { spans.clear(); controls.clear(); }
    static void control(int id) {
        spans.add(null);
        controls.add(id);
    }
    static void ordinary(byte[] b, int start, int end) {
        if (end <= start) throw new AssertionError();
        spans.add(Arrays.copyOfRange(b, start, end));
    }
}
