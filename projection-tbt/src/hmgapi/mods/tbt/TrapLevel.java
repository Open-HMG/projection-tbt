package hmgapi.mods.tbt;

/**
 * The level for the car navigation's trap frame (TrapBar), from what the phone's turns show:
 * the bar of the car's own types near a maneuver, 0 otherwise. Sent (CarSide.bar) when it
 * changes and every RESEND_MS while it's on, so TrapBar's 5 s staleness never lets go of a
 * bar that's still shown. AaTurns and CpTurns keep one each.
 */
public final class TrapLevel {
    public static final long RESEND_MS = 2000;
    int level;
    long at;

    /** after each turn frame (type, bar, barErr as updateTBTInfo got them), at now (ms) */
    public void sent(CarSide car, int type, int bar, int barErr, long now) {
        int l = type < 64 && barErr == 0 && bar > 0 && bar <= 100 ? bar : 0;
        if (l == level && (l == 0 || now - at < RESEND_MS)) return;
        level = l;
        at = now;
        if (car != null) car.bar(l);
    }
}
