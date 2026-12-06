package hmgapi.mods.tbt;

import android.content.Context;

/**
 * Whether the car has an AR HUD, the way the car's own settings app decides whether to show
 * its AR HUD menu: the HUD's AR view value from USMManager.getHUD_ARView() is one of the AR
 * view kinds (1-6, 0x11-0x15); 0 and 0x1f are "none". Read once per process, by name on the
 * USMManager HMG-API makes (framework.usm_manager.new; there is no hook point for the getter).
 *
 * Not known (the call fails, or another value): treated as present, so the car keeps the
 * format the AR HUD was tested with. Logged either way.
 */
public final class ArHud {
    private ArHud() {}

    /** AR view values the settings app counts as an AR HUD */
    static final int[] VIEWS = { 1, 2, 3, 4, 5, 6, 0x11, 0x12, 0x13, 0x14, 0x15 };
    static final int NONE = 0, OFF = 0x1f;

    private static Boolean known;

    /** TRUE / FALSE for an AR view value, null when it says neither */
    static Boolean fromView(int v) {
        for (int x : VIEWS) if (x == v) return Boolean.TRUE;
        return v == NONE || v == OFF ? Boolean.FALSE : null;
    }

    /** true unless the car says it has no AR HUD; why goes to the log once per answer */
    public static synchronized boolean present(Context c, StringBuilder why) {
        if (known != null) {
            why.append(known ? "an AR HUD (read before)" : "no AR HUD (read before)");
            return known;
        }
        Boolean b;
        try {
            Object usm = hmgapi.hook.Points.newInstance(null, "framework.usm_manager.new", c);
            int v = (Integer) usm.getClass().getMethod("getHUD_ARView").invoke(usm);
            b = fromView(v);
            if (b != null) known = b;
            why.append("AR HUD view ").append(v).append(b == null ? ": not known, treated as an AR HUD" : b ? ": an AR HUD" : ": no AR HUD");
        } catch (Throwable t) {
            b = null;
            why.append("AR HUD: not readable (").append(t).append("), treated as an AR HUD");
        }
        return b == null || b;
    }
}
