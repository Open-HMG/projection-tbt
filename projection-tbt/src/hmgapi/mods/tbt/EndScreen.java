package hmgapi.mods.tbt;

import android.os.Handler;
import android.util.Log;

import hmgapi.hook.Cluster;

/**
 * The end of a phone's guidance on the turn display, with standard turns (AaTurns and the
 * DiPO part's CpTurns, one each): the car's arrival screen when the route ended at the
 * destination, then the compass.
 *
 * Arrival: Maps ends Android Auto's guidance itself 20-60 m before the destination (10 of 10
 * logged arrivals on a Creta Electric), so ARRIVED (within 20 m) never came. Guidance ending
 * within ROUTE_END_ARRIVED_M of the destination, on the way to it, with the phone's distance
 * to it at most ROUTE_END_FRESH_MS old, shows the car's own arrival screen for
 * ARRIVED_HOLD_MS, sent again each second. Meanwhile the car navigation, no longer held back,
 * would put its compass over it (3 of 5 arrivals): it is told to send the arrival frame in
 * its place (NaviArrival).
 *
 * Compass: the car's navigation resumes its compass when a phone's route ends but sends a
 * frame only when the heading moves, so the cluster kept the last frame. The compass goes out
 * in its form (type 8, the heading mirrored onto its 22.5 degree steps, as the car's navigation
 * sends it) COMPASS_FRAMES times a second apart, then the navigation has it. Only with the
 * car's heading (CarSide.heading); without one, nothing.
 */
public final class EndScreen {
    public static final int ROUTE_END_ARRIVED_M = 100, TYPE_ARRIVED = 3, TYPE_COMPASS = 8;
    public static final long ROUTE_END_FRESH_MS = 10000, ARRIVED_HOLD_MS = 8000, ARRIVED_PERIOD_MS = 1000, ARRIVED_HOLD_MARGIN_MS = 1000;
    public static final int COMPASS_FRAMES = 3;
    public static final long COMPASS_PERIOD_MS = 1000;
    public static final float COMPASS_STEP = 22.5f;

    final Cluster cluster;
    final Handler handler;
    final String who;
    /** goes up to stop an arrival screen or compass sequence (a new route) */
    int id;
    boolean holding;
    CarSide car;

    /** who: for the log ("AA", "CarPlay") */
    public EndScreen(Cluster cluster, Handler handler, String who) {
        this.cluster = cluster;
        this.handler = handler;
        this.who = who;
    }

    public static boolean arrivedAtEnd(boolean toDest, int destMeters, long sinceMs) {
        return toDest && destMeters >= 0 && destMeters <= ROUTE_END_ARRIVED_M && sinceMs <= ROUTE_END_FRESH_MS;
    }

    /** the compass direction for a heading (degrees clockwise from north): mirrored, on 22.5 degree steps */
    public static float compassDeg(int heading) {
        return Math.round((360f - heading) / COMPASS_STEP) * COMPASS_STEP % 360f;
    }

    /**
     * Starts the end of guidance on the turn display. After the arrival screen with no heading,
     * the blank. False: nothing to show (no arrival, no heading).
     */
    public boolean start(boolean arrived, CarSide car) {
        cancel();
        this.car = car;
        final int me = id;
        if (arrived) {
            Log.i("HMG-API", "[projection-tbt] " + who + ": guidance ended at the destination: the arrival screen for "
                    + ARRIVED_HOLD_MS / 1000 + " s, the car navigation's compass held back");
            handler.post(new Runnable() {
                long shown;

                @Override
                public void run() {
                    if (me != id) return;
                    if (shown >= ARRIVED_HOLD_MS) {
                        endHold();
                        if (!compass(me)) {
                            cluster.tbtInfo(0, 0, 0f, 0f, -1, 0, 0, 0, -1);
                            cluster.tbtSubInfo(0f, -1, 0, 0, 0, 0, 0, 0f, -1, 0);
                        }
                        return;
                    }
                    cluster.tbtInfo(TYPE_ARRIVED, 0xffff, 0f, 0f, -3, 0, 15, 0, -1);
                    holding = true;
                    if (EndScreen.this.car != null) EndScreen.this.car.arrivalHold(ARRIVED_HOLD_MS - shown + ARRIVED_HOLD_MARGIN_MS);
                    shown += ARRIVED_PERIOD_MS;
                    handler.postDelayed(this, ARRIVED_PERIOD_MS);
                }
            });
            return true;
        }
        return compass(me);
    }

    /** the compass frames, if the car's heading is known; false if not */
    boolean compass(final int me) {
        final CarSide c = car;
        if (c == null || c.heading() < 0) return false;
        handler.post(new Runnable() {
            int sent;

            @Override
            public void run() {
                if (me != id || sent >= COMPASS_FRAMES) return;
                int h = c.heading();
                if (h < 0) return;
                float deg = compassDeg(h);
                cluster.tbtInfo(TYPE_COMPASS, 0, deg, 0f, 0, 0, 0, 0, -1);
                if (sent == 0) cluster.tbtSubInfo(0f, -3, 15, -1, -1, -1, -1, deg, 0, -1);
                sent++;
                handler.postDelayed(this, COMPASS_PERIOD_MS);
            }
        });
        return true;
    }

    /** a new route, or the connection's end: no arrival screen or compass from the last one */
    public void cancel() {
        id++;
        endHold();
    }

    void endHold() {
        if (!holding) return;
        holding = false;
        if (car != null) car.arrivalHold(0);
    }
}
