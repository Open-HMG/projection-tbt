package hmgapi.mods.tbt;

/**
 * Android Auto's lanes as the cluster's lane frame (0xF1), with every arrow of each lane.
 * The layout the AA library builds (one status per lane) shows only a lane's first arrow:
 * "left + straight" showed as left alone. Measured on a Creta Electric (India), in parked
 * tests sending frames to its cluster; the arrow codes are the car navigation's own table,
 * as Korean cars' navigation draws its lanes, so other Gen5W clusters likely draw them the
 * same (not checked on another car).
 *
 * From the parked lane test (18 Nov 2026, run 2, video of the cluster):
 *  - byte 1: the number of lanes (1 to 8 drawn); byte 2: pocket lanes (a bracket, left
 *    count in the high nibble): Maps has none, so 0; bytes 11-18: nothing visible;
 *  - byte 3+k: lane k's status, two bits per arrow slot (slot j in bits 2j, 2j+1):
 *    0 hidden, 1 white, 2 blue, 3 grey. The EV6 layout's single 1/2 per lane hid every
 *    arrow after the first: "left + straight" showed as left only (17 Nov 08:07);
 *  - bytes 19+3k..21+3k: up to three arrows. 1-8 are whole arrows (1 straight, 2 slight
 *    right, 3 right, 4 sharp right, 5 U-turn, 6 sharp left, 7 left, 8 slight left);
 *    9 and up are pieces of combined arrows: the car's own "left and straight" lane is
 *    0x09 (the straight stem) with 0x0c (the left branch), drawn as one arrow.
 *  - a lane with nothing to show keeps its place as an empty cell (status 0).
 *
 * Colours (chosen on the Creta, 18 Nov): with one recommended lane its recommended directions
 * are blue; with several, white; the other directions grey; all white when Maps marks none.
 * Each piece of a combined arrow takes its own colour (second test, 19 Nov: S+L with
 * straight blue and left grey drew exactly so).
 *
 * Combined arrows: the piece codes come from the Korean stock navigation's table as
 * ch0iiih/HMG_Phone_Projection_TBT (AGPL-3.0, src/LaneGlyphs.java) reads it, and the
 * second parked test (19 Nov 2026, video of the cluster) drew each pair below correctly.
 * Three directions with straight among them use the stock three-way set (0x2f-0x37, all
 * drawn around one centre stem; six tested). Pairs not in the table (left + slight left
 * and right + sharp right drew badly; the rest are untested) and other lanes show the
 * recommended direction, else the first, as a whole arrow.
 *
 * On a US Ioniq 5's cluster (260507, parked tests sending frames, 7 Dec 2026, photos): S+R,
 * S+SL, S+SHL, S+SHR, S+UL, SR+R, SR+L, SR+SL and R+L drew as below; S+SR's 0x16 + 0x17 drew
 * a short branch down to the right (0x17 and 0x19 both point down), so it takes the three-way
 * set's straight and slight right (0x2f + 0x34), which drew as the mirror of 0x2f + 0x30.
 * Other pieces on the 0x16 stem there: 0x18 right, 0x1c left, 0x1d sharp left, 0x1f and 0x20
 * left and right near its top, 0x12-0x14 right turns curving off it.
 *
 * U-turn right (India's U-turn, Maps shape 9): 0x22 is its whole arrow (second test). The
 * third test (21 Nov) filmed the candidates: straight + U-turn right draws best as 0x16 +
 * 0x24 (0x24 hooks out of a centre stem, 0x23 out of a left one), right + U-turn right as
 * 0x14 + 0x23, and right + straight + U-turn right as the three-way 0x2f 0x35 0x37.
 *
 * Bytes 43-80 (third test, each set to 0xff): none removes the empty space the cluster
 * keeps right of the lanes; 71 draws BUS icons in the lanes, 73 "...", 75 and 79 hi-pass
 * chevrons (numbered with 77). Maps has no such data, so they stay 0.
 */
public final class LaneFrame {
    static final byte LANES = (byte) 0xF1;
    static final int LEN = 81, MAX_LANES = 8, MAX_ARROWS = 3;
    static final int HIDDEN = 0, WHITE = 1, BLUE = 2, GREY = 3;

    /** Android Auto's lane shapes */
    public static final int S = 1, SL = 2, SR = 3, L = 4, R = 5, SHL = 6, SHR = 7, UL = 8, UR = 9;
    /** whole arrows, by Android Auto shape (0: none known) */
    private static final int[] WHOLE = {0, 1, 8, 2, 7, 3, 6, 4, 5, 0x22};
    /** three-way pieces around one stem, by Android Auto shape (stock 0x2f-0x37) */
    private static final int[] THREE = {0, 0x2f, 0x30, 0x34, 0x31, 0x35, 0x32, 0x36, 0x33, 0x37};
    /** combined arrows of two directions: shapes, and their pieces in the same order */
    private static final int[][][] COMBOS = {
        {{S, L}, {0x09, 0x0c}},      // the car's own frame
        {{S, R}, {0x10, 0x12}},
        {{L, UL}, {0x0e, 0x0a}},
        {{S, SL}, {0x16, 0x1e}},
        {{S, SR}, {0x2f, 0x34}},     // US Ioniq 5 (7 Dec): 0x16 + 0x17 drew a short branch down to the right
        {{S, SHL}, {0x16, 0x1b}},
        {{S, SHR}, {0x16, 0x19}},
        {{S, UL}, {0x16, 0x1a}},
        {{SR, R}, {0x21, 0x18}},
        {{SR, L}, {0x21, 0x1f}},
        {{SR, SL}, {0x21, 0x1e}},
        {{R, L}, {0x20, 0x1f}},
        {{S, UR}, {0x16, 0x24}},     // third test: hook out of the stem, mirror of S+UL
        {{R, UR}, {0x14, 0x23}},     // third test
    };

    private LaneFrame() {}

    /** the frame for AaDump.lanes' {shapes, recommended}; null (no lanes): the empty frame */
    static byte[] of(int[][][] lanes) {
        if (lanes == null) return frame(null, null);
        int[][] shapes = lanes[0], rec = lanes[1];
        boolean[][] lit = new boolean[shapes.length][];
        for (int k = 0; k < shapes.length; k++) {
            lit[k] = new boolean[rec[k].length];
            for (int j = 0; j < rec[k].length; j++) lit[k][j] = rec[k][j] != 0;
        }
        return frame(shapes, lit);
    }

    static int whole(int shape) {
        return shape >= 0 && shape < WHOLE.length ? WHOLE[shape] : 0;
    }

    /**
     * shapes[k][j], lit[k][j]: lane k's directions as Maps sends them (left lane first).
     * Returns the cluster's 81-byte frame.
     */
    public static byte[] frame(int[][] shapes, boolean[][] lit) {
        byte[] f = new byte[LEN];
        f[0] = LANES;
        int n = shapes == null ? 0 : Math.min(shapes.length, MAX_LANES);
        f[1] = (byte) n;
        int litLanes = 0;
        for (int k = 0; k < n; k++) {
            if (shapes[k] == null || lit == null || lit[k] == null || lit[k].length != shapes[k].length) {
                shapes[k] = new int[0];
                if (lit != null) lit[k] = new boolean[0];
            }
            boolean laneLit = false;
            for (int j = 0; j < shapes[k].length; j++) laneLit |= lit[k][j] && whole(shapes[k][j]) != 0;
            if (laneLit) litLanes++;
        }
        for (int k = 0; k < n; k++) {
            int[] codes = new int[MAX_ARROWS], colour = new int[MAX_ARROWS];
            int m = lane(shapes[k], lit[k], litLanes, codes, colour);
            int status = 0;
            for (int j = 0; j < m; j++) {
                status |= colour[j] << (2 * j);
                f[19 + 3 * k + j] = (byte) codes[j];
            }
            f[3 + k] = (byte) status;
        }
        return f;
    }

    /** one lane's arrows and colours; returns how many */
    static int lane(int[] shapes, boolean[] lit, int litLanes, int[] codes, int[] colour) {
        // the drawable directions, each once
        int[] sh = new int[shapes.length];
        boolean[] on = new boolean[shapes.length];
        int d = 0;
        for (int j = 0; j < shapes.length; j++) {
            if (whole(shapes[j]) == 0) continue;
            int at = -1;
            for (int i = 0; i < d; i++) if (sh[i] == shapes[j]) at = i;
            if (at >= 0) {
                on[at] |= lit[j];
            } else {
                sh[d] = shapes[j];
                on[d++] = lit[j];
            }
        }
        if (d == 0) return 0;
        for (int[][] c : COMBOS) {
            if (c[0].length != d) continue;
            boolean all = true;
            for (int i = 0; i < d && all; i++) all = indexOf(sh, d, c[0][i]) >= 0;
            if (!all) continue;
            for (int i = 0; i < d; i++) {
                codes[i] = c[1][i];
                colour[i] = col(on[indexOf(sh, d, c[0][i])], litLanes);
            }
            return d;
        }
        if (d == 3 && indexOf(sh, d, S) >= 0) {
            // straight first, then the others as Maps sends them
            int s0 = indexOf(sh, d, S), i = 1;
            codes[0] = THREE[S];
            colour[0] = col(on[s0], litLanes);
            for (int j = 0; j < d; j++) {
                if (j == s0) continue;
                codes[i] = THREE[sh[j]];
                colour[i++] = col(on[j], litLanes);
            }
            return d;
        }
        int pick = 0;
        for (int i = 0; i < d; i++) {
            if (on[i]) {
                pick = i;
                break;
            }
        }
        codes[0] = whole(sh[pick]);
        colour[0] = col(on[pick], litLanes);
        return 1;
    }

    /** litLanes: how many lanes Maps recommends */
    private static int col(boolean lit, int litLanes) {
        if (litLanes == 0) return WHITE;
        if (!lit) return GREY;
        return litLanes == 1 ? BLUE : WHITE;
    }

    private static int indexOf(int[] a, int n, int v) {
        for (int i = 0; i < n; i++) if (a[i] == v) return i;
        return -1;
    }
}
