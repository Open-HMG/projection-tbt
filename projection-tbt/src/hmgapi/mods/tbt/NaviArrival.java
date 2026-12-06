package hmgapi.mods.tbt;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;

import hmgapi.hook.ModContext;

/**
 * In the car navigation: while the phone's arrival screen shows at the end of guidance
 * (AaTurns.endScreen, ARRIVAL broadcast with how long), the navigation's compass frame
 * (updateTBTInfo type 8) becomes the arrival frame, so the cluster keeps that screen. The
 * navigation, no longer held back once the phone's route ends, put its compass over it in 3
 * of 5 arrivals logged on a Creta Electric (India). Any other frame goes through, and the
 * hold lapses by itself.
 */
final class NaviArrival {
    static final String ACTION = "hmgapi.mods.tbt.ARRIVAL";
    static final int TYPE_COMPASS = 8;
    /** the car's own arrival frame (updateTBTInfo) */
    static final Object[] ARRIVED_FRAME = { 3, 0xffff, 0f, 0f, -3, 0, 15, 0, -1 };
    private static volatile long holdUntil;

    private NaviArrival() {}

    static void install(final ModContext mod, Context context) {
        if (context == null) return;
        try {
            context.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    long ms = i.getLongExtra("ms", 0L);
                    holdUntil = ms > 0 ? SystemClock.elapsedRealtime() + ms : 0L;
                }
            }, new IntentFilter(ACTION));
        } catch (Throwable t) {
            mod.error("navigation: the phone's arrival screen (its compass may cover it)", t);
        }
    }

    /** the navigation's updateTBTInfo arguments: its compass becomes the arrival frame while held */
    static boolean hold(Object[] args) {
        long until = holdUntil;
        return until != 0L && hold(args, SystemClock.elapsedRealtime(), until);
    }

    static boolean hold(Object[] args, long now, long until) {
        if (now >= until || args == null || args.length != ARRIVED_FRAME.length
                || !(args[0] instanceof Integer) || (Integer) args[0] != TYPE_COMPASS) return false;
        System.arraycopy(ARRIVED_FRAME, 0, args, 0, ARRIVED_FRAME.length);
        return true;
    }
}
