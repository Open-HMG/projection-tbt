package android.os;
/** host stand-in: the test's clock */
public final class SystemClock {
    public static long now = 1000000L;
    public static long elapsedRealtime() { return now; }
}
