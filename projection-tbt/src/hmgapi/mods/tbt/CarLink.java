package hmgapi.mods.tbt;

import android.content.Context;
import android.os.SystemClock;

import hmgapi.hook.ModContext;
import hmgapi.hook.Points;

/**
 * The car's side for AaTurns and CpTurns in the app they run in: the car's speed from its
 * telematics CAN service, through HMG-API's hook map (framework.hscan_*), as HMG-API's own
 * vehicle readings do.
 */
public class CarLink implements CarSide {
    static final String HCAN_JAR = "/system/framework/com.hkmc.ext.hcan.jar";
    static final long RETRY_MS = 30000;

    final ModContext mod;
    final Context context;
    final String who;
    private Object service;
    private ClassLoader hcan;
    private long retryAt;
    private boolean told;

    /** the car navigation's GPS broadcast: its heading, whole degrees clockwise from north, about once a second */
    static final String GPS_ACTION = "com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED";
    static final String HEADING_EXTRA = "com.hkmc.telematics.gis.extra.HEADING";
    static final long HEADING_FRESH_MS = 5000;
    private volatile int headingDeg = -1;
    private volatile long headingAt;

    public CarLink(ModContext mod, Context context, String who) {
        this.mod = mod;
        this.context = context;
        this.who = who;
        if (context == null) return;
        try {
            context.registerReceiver(new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, android.content.Intent i) {
                    int d = i.getIntExtra(HEADING_EXTRA, -1);
                    if (d < 0 || d > 360) return;
                    headingDeg = d % 360;
                    headingAt = SystemClock.elapsedRealtime();
                }
            }, new android.content.IntentFilter(GPS_ACTION));
        } catch (Throwable t) {
            mod.error(who + ": the car's heading (no compass at the end of guidance)", t);
        }
    }

    @Override
    public int heading() {
        return headingDeg >= 0 && SystemClock.elapsedRealtime() - headingAt <= HEADING_FRESH_MS ? headingDeg : -1;
    }

    @Override
    public void arrivalHold(long ms) {
        try {
            context.sendBroadcast(new android.content.Intent(NaviArrival.ACTION).setPackage(TrapBar.NAVIGATION).putExtra("ms", ms));
        } catch (Throwable t) {
            mod.error(who + ": arrival screen", t);
        }
    }

    @Override
    public void bar(int level) {
        try {
            context.sendBroadcast(new android.content.Intent(TrapBar.ACTION).setPackage(TrapBar.NAVIGATION).putExtra("level", level));
        } catch (Throwable t) {
            mod.error(who + ": distance bar", t);
        }
    }

    private Object nc;
    private boolean remainFailed;

    @Override
    public void remainDis(int distance, int unit, int decimal, int junction) {
        try {
            if (nc == null) nc = Points.newInstance(null, "framework.navigation_cluster.new", context);
            Points.call(null, "framework.navigation_cluster.update_remain_dis", nc, distance, unit, decimal, junction);
        } catch (Throwable t) {
            if (!remainFailed) mod.error(who + ": the distance beside the lanes", t);
            remainFailed = true;
        }
    }

    @Override
    public float speedKmh() {
        long n = SystemClock.elapsedRealtime();
        try {
            if (service == null) {
                if (n < retryAt) return Float.NaN;
                if (hcan == null) hcan = new dalvik.system.PathClassLoader(HCAN_JAR, CarLink.class.getClassLoader());
                String name = (String) Points.get(hcan, "framework.hscan_adapter.service_name", null);
                Object b = Points.call(null, "framework.service_manager.get_service", null, name);
                if (b != null) service = Points.call(hcan, "framework.hscan_service_stub.as_interface", null, b);
                if (service == null) {
                    retryAt = n + RETRY_MS;
                    if (!told) mod.log(who + ": no car speed yet; near views at the fixed 300 m (roundabouts 400 m)");
                    told = true;
                    return Float.NaN;
                }
            }
            Object v = Points.call(service.getClass().getClassLoader(), "framework.hscan_service.car_speed", service, (byte) 0);
            return v instanceof Number ? ((Number) v).floatValue() : Float.NaN;
        } catch (Throwable t) {
            service = null;
            retryAt = n + RETRY_MS;
            if (!told) mod.error(who + ": car speed", t);
            told = true;
            return Float.NaN;
        }
    }
}
