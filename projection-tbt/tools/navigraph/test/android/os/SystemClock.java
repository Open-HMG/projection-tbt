package android.os;

/** host stand-in (now: a test's own clock, as the aaturns stand-in's; -1: the host's) */
public final class SystemClock {
    public static long now = -1;
    public static long elapsedRealtime() { return now >= 0 ? now : System.nanoTime() / 1000000; }
}
