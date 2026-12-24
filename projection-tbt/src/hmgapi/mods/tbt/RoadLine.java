package hmgapi.mods.tbt;

/**
 * The road line (updateTPCrossroadName), as the car's own navigation sends it: only when it
 * changes, and again every REFRESH_MS (a cluster that missed one gets it), not with every
 * resend of the maneuver (about every 1.3 s under Android Auto). AaTurns and CpTurns keep one each.
 */
public final class RoadLine {
    public static final long REFRESH_MS = 10000;
    static final String ROUNDABOUT_PREFIX = "At the roundabout, ";
    String sent;
    long at;

    /** whether this road line goes out now; then line() is its text (text()) */
    public boolean due(String road, long now) {
        String r = text(road);
        if (r != null && r.equals(sent) && now - at < REFRESH_MS) return false;
        sent = r;
        at = now;
        return true;
    }

    /** the line due() let through */
    public String line() {
        return sent;
    }

    /** the next line goes out whatever it is (a new route) */
    public void forget() {
        sent = null;
    }

    /**
     * Maps' roundabout line "At the roundabout, take the 2nd exit" is cut off by the cluster
     * before the exit (a Creta Electric's): "Take the 2nd exit" fits, and the icon shows the
     * roundabout. Any other text as it is.
     */
    public static String text(String road) {
        if (road == null || road.length() <= ROUNDABOUT_PREFIX.length()
                || !road.regionMatches(true, 0, ROUNDABOUT_PREFIX, 0, ROUNDABOUT_PREFIX.length())) return road;
        String rest = road.substring(ROUNDABOUT_PREFIX.length()).trim();
        return rest.isEmpty() ? road : Character.toUpperCase(rest.charAt(0)) + rest.substring(1);
    }
}
