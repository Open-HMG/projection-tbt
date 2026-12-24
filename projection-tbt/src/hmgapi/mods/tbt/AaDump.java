package hmgapi.mods.tbt;

import java.util.ArrayList;
import java.util.List;

/**
 * Just enough of Android Auto's navigation messages, from the AA library's dump (event 33:
 * "S <len> <hex>" for the navigation state 0x8006, "P <len> <hex>" for the position 0x8007),
 * for what the library's turn events leave out: the exact maneuver type (which way round a
 * roundabout goes) and the lanes with every arrow. Open-HMG/hmgapi-wireless-cp-aa#111
 * (AaNavState) decodes the whole message; this is the part this mod uses until that is here.
 *
 * 0x8006: field 1 the step; in it field 1 the maneuver (its field 1 the type), field 2 the
 * road, field 3 one lane each (left lane first; in each, field 1 one per direction:
 * {1 shape, 2 recommended}).
 */
final class AaDump {
    private AaDump() {}

    /** Android Auto's maneuver types (NavigationManeuver) that go round clockwise: left-hand traffic */
    static final int RB_CW = 32, RB_CW_ANGLE = 33, RB_ENTER_CW = 43, RB_EXIT_CW = 44;

    /** Android Auto's depart maneuver (the route's first step) */
    static final int DEPART = 1;

    /** the step's road text (field 2, its field 1), or null */
    static String road(byte[] step) {
        byte[] r = step == null ? null : field(step, 2);
        byte[] t = r == null ? null : field(r, 1);
        if (t == null) return null;
        try {
            return new String(t, "UTF-8");
        } catch (java.io.UnsupportedEncodingException x) {
            return null;
        }
    }

    private static final String[] HEADS = { "north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest" };

    /**
     * Maps' depart text when the car isn't on the route yet, "Head west" (English, 8
     * directions; 5,498 logged depart messages, 2 drivers): the direction, degrees clockwise
     * from north. -1 for anything else ("toward Oak Ave", once the car is on the route, or
     * another language).
     */
    static int headBearing(String s) {
        if (s == null || !s.startsWith("Head ")) return -1;
        int end = 5;
        while (end < s.length() && Character.isLetter(s.charAt(end))) end++;
        String w = s.substring(5, end);
        for (int i = 0; i < HEADS.length; i++) {
            if (HEADS[i].equals(w)) return i * 45;
        }
        return -1;
    }

    /** whether this maneuver type is a clockwise roundabout (left-hand traffic) */
    static boolean clockwise(int type) {
        return type == RB_CW || type == RB_CW_ANGLE || type == RB_ENTER_CW || type == RB_EXIT_CW;
    }

    /** the message of a dump ("S"/"P" <len> <hex>), or null */
    static byte[] message(String dump, char kind) {
        if (dump == null || dump.length() < 4 || dump.charAt(0) != kind || dump.charAt(1) != ' ') return null;
        int sp = dump.indexOf(' ', 2);
        if (sp < 0) return null;
        String h = dump.substring(sp + 1).trim();
        if ((h.length() & 1) != 0) return null;
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) {
            int hi = Character.digit(h.charAt(2 * i), 16), lo = Character.digit(h.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0) return null;
            b[i] = (byte) (hi << 4 | lo);
        }
        return b;
    }

    /** the step of a navigation state message, or null */
    static byte[] step(byte[] state) {
        return state == null ? null : field(state, 1);
    }

    /** the step's exact maneuver type, -1 if it has none */
    static int maneuverType(byte[] step) {
        byte[] man = step == null ? null : field(step, 1);
        return man == null ? -1 : varint(man, 1, 0);
    }

    /**
     * The step's lanes: shapes[k][j] and recommended[k][j] for lane k (left first), direction j;
     * null for a step without lanes.
     */
    static int[][][] lanes(byte[] step) {
        if (step == null) return null;
        List<byte[]> ls = fields(step, 3);
        if (ls.isEmpty()) return null;
        int[][] shapes = new int[ls.size()][], lit = new int[ls.size()][];
        for (int k = 0; k < ls.size(); k++) {
            List<byte[]> ds = fields(ls.get(k), 1);
            shapes[k] = new int[ds.size()];
            lit[k] = new int[ds.size()];
            for (int j = 0; j < ds.size(); j++) {
                shapes[k][j] = varint(ds.get(j), 1, 0);
                lit[k][j] = varint(ds.get(j), 2, 0);
            }
        }
        return new int[][][] { shapes, lit };
    }

    // ---- protobuf: length-delimited and varint fields only

    /** the first length-delimited field with this number, or null */
    static byte[] field(byte[] b, int want) {
        List<byte[]> l = scan(b, want, true);
        return l.isEmpty() ? null : l.get(0);
    }

    /** every length-delimited field with this number, in order */
    static List<byte[]> fields(byte[] b, int want) {
        return scan(b, want, false);
    }

    private static List<byte[]> scan(byte[] b, int want, boolean first) {
        List<byte[]> out = new ArrayList<byte[]>();
        int i = 0;
        while (i < b.length) {
            long[] tag = readVarint(b, i);
            if (tag == null) break;
            i = (int) tag[1];
            int f = (int) (tag[0] >>> 3), w = (int) (tag[0] & 7);
            if (w == 0) {
                long[] v = readVarint(b, i);
                if (v == null) break;
                i = (int) v[1];
            } else if (w == 2) {
                long[] n = readVarint(b, i);
                if (n == null || n[0] < 0 || n[1] + n[0] > b.length) break;
                i = (int) n[1];
                if (f == want) {
                    byte[] o = new byte[(int) n[0]];
                    System.arraycopy(b, i, o, 0, o.length);
                    out.add(o);
                    if (first) break;
                }
                i += (int) n[0];
            } else if (w == 5) {
                i += 4;
            } else if (w == 1) {
                i += 8;
            } else {
                break;
            }
        }
        return out;
    }

    /** a varint field's value, or dflt when absent (proto3 leaves zero out) */
    static int varint(byte[] b, int want, int dflt) {
        int i = 0;
        while (i < b.length) {
            long[] tag = readVarint(b, i);
            if (tag == null) break;
            i = (int) tag[1];
            int f = (int) (tag[0] >>> 3), w = (int) (tag[0] & 7);
            if (w == 0) {
                long[] v = readVarint(b, i);
                if (v == null) break;
                if (f == want) return (int) v[0];
                i = (int) v[1];
            } else if (w == 2) {
                long[] n = readVarint(b, i);
                // as scan(): a length past the end (or one that wraps) ends the read, never loops
                if (n == null || n[0] < 0 || n[1] + n[0] > b.length) break;
                i = (int) (n[1] + n[0]);
            } else if (w == 5) {
                i += 4;
            } else if (w == 1) {
                i += 8;
            } else {
                break;
            }
        }
        return dflt;
    }

    /** {value, next index}, or null past the end */
    private static long[] readVarint(byte[] b, int i) {
        long v = 0;
        int s = 0;
        while (i < b.length && s < 64) {
            int c = b[i++];
            v |= (long) (c & 0x7f) << s;
            if ((c & 0x80) == 0) return new long[] { v, i };
            s += 7;
        }
        return null;
    }
}
