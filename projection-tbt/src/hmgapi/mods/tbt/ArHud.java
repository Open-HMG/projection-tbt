package hmgapi.mods.tbt;

import android.content.Context;

/**
 * Whether the car has an AR HUD, the way the car's own settings app decides whether to show
 * its AR HUD menu (HeadUpUtils.isSupportArHudView): USMManager.getHUD_ARView() is one of the
 * AR view kinds (1-6, 0x11-0x15). Every other value maps to its "default" view, which counts
 * as none: 0, 0x1f, and what a car without one sends (250 on a Creta Electric). Read by name on
 * the USMManager HMG-API makes (framework.usm_manager.new; there is no hook point for the
 * getter).
 *
 * A US Ioniq 5 with an AR HUD (260507) reports view 0x1f, the default, with its AR image's
 * left/right adjustment (getHUD_ARLeftRight) at 15 and HUD_TYPE 2 (dumpsys com.hkmc.micom.usm,
 * 7 Dec 2026). So any other view value falls back to that adjustment: a real one (0-249) is an
 * AR HUD, while 250 and up (the USM's "not supported", as the Creta's view) or none is not.
 *
 * Before the car has answered (-1: the USM service has no value yet, as early after a start),
 * or when the call fails: treated as present for now, so the car keeps the format the AR HUD
 * was tested with, and read again (at most every 30 s) until it answers. Logged either way.
 */
public final class ArHud {
    private ArHud() {}

    /** AR view values the settings app counts as an AR HUD */
    static final int[] VIEWS = { 1, 2, 3, 4, 5, 6, 0x11, 0x12, 0x13, 0x14, 0x15 };
    /** how long to wait before asking again when there was no answer (ms) */
    static final long RETRY_MS = 30000;

    private static Boolean known;
    private static long triedAt;
    private static boolean tried;

    /** TRUE / FALSE for an AR view value, null before the car has one (negative) */
    static Boolean fromView(int v) {
        if (v < 0) return null;
        for (int x : VIEWS) if (x == v) return Boolean.TRUE;
        return Boolean.FALSE;
    }

    /**
     * fromView, then for a view that isn't an AR one, the AR image's left/right adjustment
     * (leftRight; negative: not readable): 0-249 is an AR HUD's setting
     */
    static Boolean fromView(int v, int leftRight) {
        Boolean b = fromView(v);
        if (b == Boolean.FALSE && leftRight >= 0 && leftRight < 250) return Boolean.TRUE;
        return b;
    }

    /** the car has answered (or the answer is final): no need to ask again */
    public static synchronized boolean settled() {
        return known != null;
    }

    /**
     * true unless the car says it has no AR HUD. Why goes to {@code why}; empty only when the
     * car hasn't answered and was asked less than 30 s ago.
     */
    public static synchronized boolean present(Context c, StringBuilder why) {
        if (known != null) {
            why.append(known ? "an AR HUD (read before)" : "no AR HUD (read before)");
            return known;
        }
        long now = System.currentTimeMillis();
        if (tried && now - triedAt < RETRY_MS && now >= triedAt) return true;
        tried = true;
        triedAt = now;
        Boolean b;
        try {
            Object usm = hmgapi.hook.Points.newInstance(null, "framework.usm_manager.new", c);
            int v = (Integer) usm.getClass().getMethod("getHUD_ARView").invoke(usm);
            int lr = -1;
            if (fromView(v) == Boolean.FALSE) {
                try {
                    lr = (Integer) usm.getClass().getMethod("getHUD_ARLeftRight").invoke(usm);
                } catch (Throwable ignored) {
                    // not on this build: the view alone
                }
            }
            b = fromView(v, lr);
            if (b != null) known = b;
            why.append("AR HUD view ").append(v);
            if (lr >= 0) why.append(", AR left/right ").append(lr);
            why.append(b == null ? ": no value yet, treated as an AR HUD until it has one"
                    : b ? ": an AR HUD" : ": no AR HUD");
        } catch (NoSuchMethodException t) {
            // this build has no AR HUD setting to ask: final, as before this check (an AR HUD)
            b = null;
            known = Boolean.TRUE;
            why.append("AR HUD: this build has no getHUD_ARView, treated as an AR HUD (not asked again)");
        } catch (Throwable t) {
            b = null;
            why.append("AR HUD: not readable (").append(t).append("), treated as an AR HUD (asked again in 30 s)");
        }
        return b == null || b;
    }

    /** for the host tests: forget the answer */
    static synchronized void reset() {
        known = null;
        tried = false;
    }
}
