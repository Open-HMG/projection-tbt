package hmgapi.mods.tbt;

/**
 * When a maneuver's near view (the car's own turn types, with the distance bar) starts, on
 * cars without an AR HUD, and the bar level in it. Pure Java: AaTurns and CpTurns keep one
 * each.
 *
 * The car's own navigation switches from the card to its near view at a fixed distance
 * whatever the speed: 457 m (1,500 ft) on a US Ioniq 5, 300 m for a turn and 400 m for a
 * roundabout on a Creta Electric (India). That is 23-120 s ahead in town and 10 s at 100 km/h.
 * Here it is a time ahead at the car's speed instead: 15 s for a turn, 20 s for a roundabout,
 * which is the Creta's own 300 m and 400 m at 72 km/h, within 150-600 m (roundabouts
 * 200-800 m) so a slow approach in town doesn't start too late and a highway one stays under
 * Maps' 1 km. With no speed: those fixed 300 m / 400 m. These are the Creta Electric's
 * numbers, the defaults for every car without an AR HUD; on the Creta, 67 near views on the
 * road (26-28 Nov 2026) started 15 s (turns) and 19 s (roundabouts) ahead at the median, none
 * under 8 s.
 *
 * Once on, the view stays on for its maneuver (latched): the car slows for the turn, which
 * would otherwise shrink the window and flip back to the card (74 of 230 logged approaches).
 * It lets go when the distance jumps up past where it started by more than one of Maps' 50 m
 * steps (a missed turn, the same maneuver's next one on a highway), and is decided afresh.
 * It also lets go when Maps' distance has risen AWAY_M above the lowest it gave since the view
 * started, at once or slowly (a missed turn crept away from at walking pace, or reversed
 * from: the bar sat at 20% for 65 s while the distance rose from 30 to 116 m in 3-40 m
 * steps; Creta Electric, 6 Dec 2026). AWAY_M is two of Maps' 10 m steps, three times the most
 * it drifted up while the car stood (6 m), and over the slow creeps logged in traffic
 * (10-16 m over 30 s); a false release costs little, as the view is decided afresh at once
 * and shows Maps' own distance.
 *
 * The bar is the car's own table (from its frames: 10% up to 60 m ... 100% up to 400 m),
 * stretched over the distance the view started at when that came from the speed, so it runs
 * from full to empty over the view whatever its length.
 */
public final class NearWindow {
    static final float TURN_S = 15f, ROUNDABOUT_S = 20f;
    static final int TURN_MIN_M = 150, TURN_MAX_M = 600, ROUNDABOUT_MIN_M = 200, ROUNDABOUT_MAX_M = 800;
    /** the car's own fixed distances (Creta Electric), with no speed */
    static final int TURN_M = 300, ROUNDABOUT_M = 400;
    public static final int REARM_M = 50;
    public static final int AWAY_M = 20;
    public static final float SPEED_MAX_KMH = 250f;
    /** the upper bound (m) of each 10% step of the car's bar, which runs over BAR_SPAN_M */
    static final int[] BAR_M = { 60, 100, 130, 170, 200, 240, 270, 300, 350, 400 };
    static final int BAR_SPAN_M = 400;

    /** the maneuver whose view is on (null: none), where it started (m), whether that came from the speed */
    Object key;
    public int span;
    public boolean bySpeed;
    /** the last call started the view (for the caller's log) */
    public boolean started;
    /** the lowest of Maps' raw distances since the view started (-1: none) */
    int lowest = -1;

    /** where the view starts at this speed (km/h; NaN or out of range: the fixed distances) */
    public static int span(boolean roundabout, float kmh) {
        if (!(kmh >= 0f && kmh <= SPEED_MAX_KMH)) return roundabout ? ROUNDABOUT_M : TURN_M;
        float m = kmh / 3.6f * (roundabout ? ROUNDABOUT_S : TURN_S);
        int lo = roundabout ? ROUNDABOUT_MIN_M : TURN_MIN_M, hi = roundabout ? ROUNDABOUT_MAX_M : TURN_MAX_M;
        return Math.max(lo, Math.min(hi, Math.round(m)));
    }

    /**
     * Whether maneuver key's view is on at m meters to it, at this speed (NaN: unknown).
     * Latches as described above. m < 0 (no distance) lets go.
     */
    public boolean near(Object key, boolean roundabout, int m, float kmh) {
        started = false;
        if (key == null || m < 0) {
            release();
            return false;
        }
        if (key.equals(this.key) && m <= span + REARM_M) return true;
        int s = span(roundabout, kmh);
        if (m > s) {
            release();
            return false;
        }
        started = !key.equals(this.key);
        if (started) lowest = -1;
        this.key = key;
        span = s;
        bySpeed = kmh >= 0f && kmh <= SPEED_MAX_KMH;
        return true;
    }

    public void release() {
        key = null;
        lowest = -1;
    }

    /**
     * Call with each of Maps' raw distances (m) before near(): true (and the view let go) when
     * the view on for key has seen the distance rise AWAY_M above its lowest since it started.
     */
    public boolean away(Object key, int raw) {
        if (this.key == null || !this.key.equals(key) || raw < 0) return false;
        if (lowest < 0 || raw < lowest) lowest = raw;
        if (raw - lowest < AWAY_M) return false;
        release();
        return true;
    }

    /** the bar level (10-100) at m meters into the view on now */
    public int bar(int m) {
        int x = bySpeed && span > 0 ? Math.round(m * (float) BAR_SPAN_M / span) : m;
        for (int i = 0; i < BAR_M.length; i++) {
            if (x <= BAR_M[i]) return (i + 1) * 10;
        }
        return 100;
    }

    /**
     * Maps' own rounding of meters (Android Auto, logged drives: 10 m steps below 295 m, 50 m
     * steps from there to 975 m; it matched every logged pair).
     */
    static int mapsShown(int m) {
        if (m < 0) return 0;
        return m < 295 ? (m + 5) / 10 * 10 : (m + 25) / 50 * 50;
    }
}
