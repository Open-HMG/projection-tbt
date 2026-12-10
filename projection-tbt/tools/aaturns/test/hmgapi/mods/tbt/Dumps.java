package hmgapi.mods.tbt;

import java.io.ByteArrayOutputStream;

/** test helper: Android Auto navigation messages as the AA library dumps them */
final class Dumps {
    private Dumps() {}

    static void varint(ByteArrayOutputStream o, long v) {
        while ((v & ~0x7fL) != 0) {
            o.write((int) (v & 0x7f) | 0x80);
            v >>>= 7;
        }
        o.write((int) v);
    }

    static byte[] vfield(int f, long v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        varint(o, f << 3);
        varint(o, v);
        return o.toByteArray();
    }

    static byte[] lfield(int f, byte[]... parts) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte[] p : parts) body.write(p, 0, p.length);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        varint(o, f << 3 | 2);
        varint(o, body.size());
        byte[] b = body.toByteArray();
        o.write(b, 0, b.length);
        return o.toByteArray();
    }

    static byte[] text(int f, String s) {
        try {
            return lfield(f, lfield(1, s.getBytes("UTF-8")));
        } catch (java.io.UnsupportedEncodingException e) {
            throw new RuntimeException(e);
        }
    }

    static String hex(String kind, byte[] b) {
        StringBuilder s = new StringBuilder(kind + " " + b.length + " ");
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }

    /**
     * "S" dump: one step with this maneuver type and road; lanes as {shape, recommended, shape,
     * recommended, ...} per lane, left lane first.
     */
    static String step(int type, String road, int[]... lanes) {
        byte[][] parts = new byte[2 + lanes.length][];
        parts[0] = lfield(1, vfield(1, type));
        parts[1] = text(2, road);
        for (int k = 0; k < lanes.length; k++) {
            byte[][] dirs = new byte[lanes[k].length / 2][];
            for (int j = 0; j < dirs.length; j++) {
                dirs[j] = lanes[k][2 * j + 1] != 0 ? lfield(1, vfield(1, lanes[k][2 * j]), vfield(2, 1))
                        : lfield(1, vfield(1, lanes[k][2 * j]));
            }
            parts[2 + k] = lfield(3, dirs);
        }
        return hex("S", lfield(1, parts));
    }
}
