package hmgapi.hook;

/** host stand-in for the framework's NavigationCluster: the methods TrapBar looks up by name */
public final class FakeNavigationCluster {
    public void updateTBTInfo(int a, int b, float c, float d, int e, int f, int g, int h, int i) {}
    public void updateTBTTrapInfo(int a, int b, int c, int d, int e, int f, int g, int h, int i, int j, int k, int l, int m,
            int n, int o, int p, int q) {
        bars.add(l);
    }
    /** the bar (field 12) of every 17-int trap frame sent to an instance */
    public static final java.util.List<Integer> bars = new java.util.ArrayList<Integer>();
    public void updateTBTTrapInfoNew(android.os.Parcelable info) {}
}
