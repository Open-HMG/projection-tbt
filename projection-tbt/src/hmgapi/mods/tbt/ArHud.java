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
 * A US Ioniq 5 with an AR HUD (260507) reports view 0x1f, though: the car has an AR HUD, only
 * no setting for its AR image. So for any other view value the HUD's type and display mode
 * decide, as in the same app (HeadUpUtils.isSupportHeadUpDisplay): type 2 (getHUD_Type) is the
 * HUD with display modes, and counts with a mode of 1-3 (getHUD_ModeStatus: conventional, AR,
 * off). That car sends 2 and 2 (dumpsys com.hkmc.micom.usm, 7 Dec 2026). Types 0 and 1 are
 * regular HUDs, anything else none.
 *
 * Before the car has answered (-1: the USM service has no value yet, as early after a start),
 * or when the call fails: treated as present for now, so the car keeps the format the AR HUD
 * was tested with, and read again (at most every 30 s) until it answers. With a view that isn't
 * an AR one but no type yet (they come in different messages): none for now, and read again.
 * Logged either way.
 */
public final class ArHud {
    private ArHud() {}

    /** AR view values the settings app counts as an AR HUD */
    static final int[] VIEWS = { 1, 2, 3, 4, 5, 6, 0x11, 0x12, 0x13, 0x14, 0x15 };
    /** getHUD_Type of the HUD with display modes (conventional, AR, off) */
    static final int AR_TYPE = 2;
    /** how long to wait before asking again when there was no answer (ms) */
    static final long RETRY_MS = 30000;

    private static Boolean known;
    private static long triedAt;
    private static boolean tried;
    /** what the last read without a final answer came to */
    private static boolean forNow = true;

    /** TRUE / FALSE for an AR view value, null before the car has one (negative) */
    static Boolean fromView(int v) {
        if (v < 0) return null;
        for (int x : VIEWS) if (x == v) return Boolean.TRUE;
        return Boolean.FALSE;
    }

    /** fromView, then for a view that isn't an AR one, the HUD's type and mode; null: no type yet */
    static Boolean fromHud(int v, int type, int mode) {
        if (fromView(v) == Boolean.TRUE) return Boolean.TRUE;
        if (type < 0 || (type == AR_TYPE && mode < 0)) return null;
        return type == AR_TYPE && mode >= 1 && mode <= 3;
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
        if (tried && now - triedAt < RETRY_MS && now >= triedAt) return forNow;
        tried = true;
        triedAt = now;
        forNow = true;
        Boolean b;
        try {
            Object usm = hmgapi.hook.Points.newInstance(null, "framework.usm_manager.new", c);
            int v = (Integer) usm.getClass().getMethod("getHUD_ARView").invoke(usm);
            why.append("AR HUD view ").append(v);
            if (fromView(v) == Boolean.TRUE) {
                b = Boolean.TRUE;
            } else {
                int type, mode;
                try {
                    type = (Integer) usm.getClass().getMethod("getHUD_Type").invoke(usm);
                    mode = (Integer) usm.getClass().getMethod("getHUD_ModeStatus").invoke(usm);
                    b = fromHud(v, type, mode);
                    why.append(", HUD type ").append(type).append(", mode ").append(mode);
                    if (b == null) forNow = v < 0;
                } catch (NoSuchMethodException t) {
                    b = fromView(v);   // not on this build: the view alone
                }
            }
            if (b != null) known = b;
            why.append(b != null ? b ? ": an AR HUD" : ": no AR HUD"
                    : ": no value yet, treated as " + (forNow ? "an" : "no") + " AR HUD until it has one");
        } catch (NoSuchMethodException t) {
            // this build has no AR HUD setting to ask: final, as before this check (an AR HUD)
            b = null;
            known = Boolean.TRUE;
            why.append("AR HUD: this build has no getHUD_ARView, treated as an AR HUD (not asked again)");
        } catch (Throwable t) {
            b = null;
            why.append("AR HUD: not readable (").append(t).append("), treated as an AR HUD (asked again in 30 s)");
        }
        return b == null ? forNow : b;
    }

    /** for the host tests: forget the answer */
    static synchronized void reset() {
        known = null;
        tried = false;
        forNow = true;
    }
}
