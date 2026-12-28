package hmgapi.hook;

public final class Points {
    public static final Object IMAGE = new Object(), ENUM = new Object();
    public static final int FOCUS_NATIVE = 17;
    public static final java.util.Map<Object, Object> receivers = new java.util.IdentityHashMap<Object, Object>();
    public static Object get(ClassLoader cl, String point, Object target) {
        if ("gpm.cluster_type.image".equals(point)) return IMAGE;
        if ("gpm.cluster_type.enum".equals(point)) return ENUM;
        if ("gpm.receiver.focus_native".equals(point)) return FOCUS_NATIVE;
        if ("gpm.navigation_status.receiver".equals(point)) {
            if (!receivers.containsKey(target)) throw new AssertionError("unregistered navigation status");
            return receivers.get(target);
        }
        throw new AssertionError("unexpected field: " + point);
    }
    public static Object call(ClassLoader cl, String point, Object target, Object... args) { return null; }
    public static java.lang.reflect.Field field(ClassLoader cl, String point) { return null; }
    /** no framework on the host: every framework object is missing */
    public static int made;
    /** the USMManager, for ArHud; null: none (not readable) */
    public static Object usm;
    public static Object newInstance(ClassLoader cl, String point, Object... args) {
        if (usm != null && "framework.usm_manager.new".equals(point)) return usm;
        if (!"framework.navigation_cluster.new".equals(point)) throw new IllegalStateException("no " + point);
        made++;
        return new FakeNavigationCluster();
    }
    public static java.lang.reflect.Method method(ClassLoader cl, String point) {
        if ("framework.navigation_cluster.update_tbt_info".equals(point)) {
            for (java.lang.reflect.Method m : FakeNavigationCluster.class.getDeclaredMethods()) if (m.getName().equals("updateTBTInfo")) return m;
        }
        throw new IllegalStateException("no " + point);
    }
}
