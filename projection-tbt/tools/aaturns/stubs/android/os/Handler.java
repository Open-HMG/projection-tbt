package android.os;

import java.util.ArrayList;
import java.util.List;

/**
 * host stand-in: post runs at once; postDelayed records the runnable (delayed: the latest one
 * still pending) with its due time on SystemClock's clock, for the test to run (advance)
 */
public class Handler {
    public Runnable delayed;
    public final List<Runnable> pending = new ArrayList<Runnable>();
    final List<Long> due = new ArrayList<Long>();

    public boolean post(Runnable r) { r.run(); return true; }

    public boolean postDelayed(Runnable r, long ms) {
        pending.add(r);
        due.add(SystemClock.now + ms);
        delayed = r;
        return true;
    }

    public void removeCallbacks(Runnable r) {
        for (int i = pending.size() - 1; i >= 0; i--) {
            if (pending.get(i) == r) {
                pending.remove(i);
                due.remove(i);
            }
        }
        if (delayed == r) delayed = pending.isEmpty() ? null : pending.get(pending.size() - 1);
    }

    /** moves the clock on by ms, running what falls due on the way, in time order */
    public void advance(long ms) {
        long end = SystemClock.now + ms;
        while (true) {
            int k = -1;
            for (int i = 0; i < pending.size(); i++) if (due.get(i) <= end && (k < 0 || due.get(i) < due.get(k))) k = i;
            if (k < 0) break;
            Runnable r = pending.remove(k);
            long t = due.remove(k);
            if (delayed == r) delayed = pending.isEmpty() ? null : pending.get(pending.size() - 1);
            if (t > SystemClock.now) SystemClock.now = t;
            r.run();
        }
        SystemClock.now = end;
    }
}
