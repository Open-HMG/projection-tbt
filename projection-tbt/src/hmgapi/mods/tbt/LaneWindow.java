package hmgapi.mods.tbt;

import hmgapi.hook.Cluster;

/**
 * When the lane strip shows, and the distance beside it. AaTurns and CpTurns keep one each.
 *
 * Maps adds a step's lanes about 30 s ahead of it (195-312 m in town, 421-1,413 m on highways
 * in the logged drives on a Creta Electric) and keeps them to the maneuver. The car's own
 * navigation shows its strip only for the last few hundred meters. Here it is timed like the
 * near view: from LANES_S ahead at the car's speed, within LANES_MIN_M-LANES_MAX_M (LANES_M
 * with no speed, the 25 s at 72 km/h). The caller passes no distance (-1) while the turn's
 * distance is in km, so the number beside the strip is never in km. Once open it stays open
 * for the maneuver until its distance jumps up past where it opened by more than
 * NearWindow.REARM_M; lanes added later show at once. The strip goes out only while the turn
 * frame carries this maneuver's own distance, and the distance beside it (remainOf, through
 * NavigationCluster.updateRemainDis) always with it: a strip without one leaves an empty box
 * beside it on the Creta's cluster.
 */
public final class LaneWindow {
    public static final float LANES_S = 25f;
    public static final int LANES_MIN_M = 200, LANES_MAX_M = 1000, LANES_M = 500;
    public static final byte[] NO_LANES = LaneFrame.frame(null, null);

    /** the maneuver it's open for (null: none), up to this distance */
    Object key;
    int span;

    public static int span(float kmh) {
        if (!(kmh >= 0f && kmh <= NearWindow.SPEED_MAX_KMH)) return LANES_M;
        return Math.max(LANES_MIN_M, Math.min(LANES_MAX_M, Math.round(kmh / 3.6f * LANES_S)));
    }

    /** whether maneuver key's lanes may show at m meters to it (-1: none) at this speed; near: its near view is on */
    public boolean open(Object key, int m, float kmh, boolean near) {
        if (key == null) return false;
        if (key.equals(this.key)) {
            if (near) return true;
            if (m >= 0 && m <= span + NearWindow.REARM_M) return true;
            this.key = null;
        }
        int s = span(kmh);
        if (!near && !(m >= 0 && m <= s)) return false;
        this.key = key;
        span = Math.max(s, m);
        return true;
    }

    public void release() {
        key = null;
    }

    // ---- the distance beside the lanes: NavigationCluster.updateRemainDis(distance, unit, decimal, TG)

    /**
     * The cluster draws it right of the lane strip, only while a strip shows (parked lane test
     * on a Creta Electric, 29 Nov 2026). Units as the turn frame's; for km and mi the decimal
     * is the tenths digit (15: none); meters from 1000 aren't drawn (sent as km). 65535 15 15 0
     * clears it. TG 1 swaps the turn card for a junction picture, so it's always 0. The car's
     * own navigation sends it with its lanes; here it is the turn frame's own distance.
     */
    public static final int REMAIN_CLEAR = 0xffff, REMAIN_NO_DECIMAL = 15, REMAIN_MAX = 65533;

    /** updateRemainDis's values for a distance in a cluster unit, or null (none) */
    public static int[] remainOf(float distance, int unit) {
        if (!(distance >= 0f) || Float.isInfinite(distance)) return null;
        if (unit == Cluster.UNIT_M) {
            int m = Math.round(distance);
            if (m < 1000) return new int[] { m, Cluster.UNIT_M, 0, 0 };
            return tenths((m + 50) / 100, Cluster.UNIT_KM);
        }
        if (unit == Cluster.UNIT_KM || unit == Cluster.UNIT_MI) return tenths(Math.round(distance * 10f), unit);
        if (unit == Cluster.UNIT_FT || unit == Cluster.UNIT_YD) return new int[] { Math.min(REMAIN_MAX, Math.round(distance)), unit, 0, 0 };
        return null;
    }

    private static int[] tenths(int t, int unit) {
        if (t < 100) return new int[] { t / 10, unit, t % 10, 0 };
        return new int[] { Math.min(REMAIN_MAX, (t + 5) / 10), unit, REMAIN_NO_DECIMAL, 0 };
    }
}
