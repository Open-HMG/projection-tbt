package hmgapi.mods.tbt;

import hmgapi.hook.Car;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import hmgapi.hook.Points;
import hmgapi.hook.Cluster;
import android.os.Handler;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashSet;

public final class AaSupportTest {
    private static int checks;

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }

    private static ModContext enabled() {
        ModContext mod = new ModContext();
        mod.settings.put("tbt_standard", true);
        return mod;
    }

    private static void rejectsGpm(File library) {
        ModContext mod = enabled();
        new Tbt(library).appLoaded(mod, new LoadedApp(Tbt.GPM));
        check(mod.natives.isEmpty(), "unverified AA must not request a native patch");
        check(mod.hooks.isEmpty(), "unverified AA gets no navigation/callback hooks");
        check(mod.logs.toString().contains("no recipe for this library build"), "owner gets a reason AA TBT is off");
    }

    private static void navigation(File library, int step, boolean aa, boolean cp, boolean skip) throws Throwable {
        Car.step = step;
        Car.aaGuiding = aa;
        Car.cpGuiding = cp;
        ModContext mod = enabled();
        new Tbt(library).appLoaded(mod, new LoadedApp(Tbt.NAVIGATION));
        check(mod.hooks.size() == Tbt.NAVI_TBT.length, "all navigation arbitration hooks remain");
        for (MethodHook hook : mod.hooks.values()) {
            check(hook.skipsOriginal() == skip, "navigation yields only to available phone guidance");
        }
    }

    /** Exercises the actual Tbt callback hooks, not only their declarations. */
    private static void supportedGpm(File library) throws Throwable {
        Car.step = 105;
        ModContext mod = enabled();
        new Tbt(library).appLoaded(mod, new LoadedApp(Tbt.GPM));
        check(mod.natives.equals(Arrays.asList("libautoreceiver_infobank.so")), "supported AA requests its native recipe once");
        check(mod.hooks.keySet().equals(new LinkedHashSet<String>(Arrays.asList(
                "gpm.navigation_status.init",
                "gpm.navigation_status.next_turn", "gpm.navigation_status.next_turn_distance",
                "gpm.navigation_status.status", "gpm.receiver.send_navigation_focus", "gpm.receiver.destroy"))),
                "supported AA installs all dependent hooks");
        Object receiver = new Object(), status = new Object();
        Object receiver2 = new Object(), status2 = new Object();
        Points.receivers.put(status, receiver);
        Points.receivers.put(status2, receiver2);
        AaTurns.instances.clear();

        MethodHook init = mod.hooks.get("gpm.navigation_status.init");
        MethodHook.Param p = init.before(status, 9, 123L, 500, Points.IMAGE, 480, 480, 16);
        check(p.args[3] == Points.ENUM && p.args[0].equals(9) && p.args[1].equals(123L)
                && p.args[2].equals(500) && p.args[4].equals(480) && p.args[5].equals(480) && p.args[6].equals(16),
                "navigation init changes only IMAGE to ENUM at Java argument 3");
        Object otherClusterType = new Object();
        p = init.before(status, 9, 123L, 500, otherClusterType, 480, 480, 16);
        check(p.args[3] == otherClusterType, "non-IMAGE cluster type is preserved");

        MethodHook focus = mod.hooks.get("gpm.receiver.send_navigation_focus");
        MethodHook route = mod.hooks.get("gpm.navigation_status.status");
        MethodHook turn = mod.hooks.get("gpm.navigation_status.next_turn");
        MethodHook distance = mod.hooks.get("gpm.navigation_status.next_turn_distance");
        MethodHook destroy = mod.hooks.get("gpm.receiver.destroy");
        focus.after(receiver, Points.FOCUS_NATIVE);
        Handler.drain();
        check(AaTurns.instances.isEmpty(), "focus alone never creates a turn manager");

        Cluster.available = false;
        route.after(status, 1);
        Handler.drain();
        check(AaTurns.instances.isEmpty(), "unavailable cluster is harmless and creates no manager");
        Cluster.available = true;
        route.after(status, 1);
        Object[] turnArgs = { "Road", 2, 4, new byte[] { 9 }, 90, 7 };
        turn.after(status, turnArgs);
        turnArgs[0] = "changed after callback";
        distance.after(status, 120, 10, 120000, 1);
        check(AaTurns.instances.isEmpty(), "callbacks are posted before being dispatched");
        Handler.drain();
        check(AaTurns.instances.size() == 1, "callbacks share one manager per receiver");
        AaTurns first = AaTurns.instances.get(0);
        check(first.standardTurns, "saved standard-turn preference is copied into the manager");
        check(first.calls.equals(Arrays.asList("status 1", "turn Road 2 4 90 7", "distance 120 10 120000 1")),
                "dispatch preserves callback order, argument snapshot, field positions and distance flags");

        mod.settings.put("tbt_standard", false);
        route.after(status2, 3);
        Handler.drain();
        check(AaTurns.instances.size() == 2 && !AaTurns.instances.get(1).standardTurns,
                "a second receiver gets an independent manager and current preference");
        AaTurns second = AaTurns.instances.get(1);
        focus.after(receiver, Points.FOCUS_NATIVE + 1);
        Handler.drain();
        check(first.calls.size() == 3, "non-native navigation focus does not stop phone guidance");
        focus.after(receiver, Points.FOCUS_NATIVE);
        Handler.drain();
        check(first.calls.get(first.calls.size() - 1).equals("stop") && second.calls.equals(Arrays.asList("status 3")),
                "native navigation focus stops only the matching receiver");
        route.after(status, 2);
        destroy.before(receiver);
        destroy.after(receiver);
        Handler.drain();
        check(first.calls.subList(4, first.calls.size()).equals(Arrays.asList("status 2", "end")),
                "route end and receiver destruction dispatch once and in order");
        focus.after(receiver, Points.FOCUS_NATIVE);
        Handler.drain();
        check(first.calls.size() == 6 && AaTurns.instances.size() == 2,
                "destroy removes the receiver and later focus cannot revive it");
        route.after(status, 1);
        Handler.drain();
        check(AaTurns.instances.size() == 3 && AaTurns.instances.get(2).calls.equals(Arrays.asList("status 1")),
                "later connection callbacks get a fresh manager after destruction");

        navigation(library, 105, true, false, true);
        navigation(library, 105, false, true, true);
        navigation(library, 105, false, false, false);
        ModContext own = enabled();
        Car.step = 999;
        new Tbt(library).appLoaded(own, new LoadedApp(Tbt.GPM));
        check(own.natives.isEmpty() && own.hooks.isEmpty(),
                "supported library leaves step999 stock turn manager alone");
        Car.step = 105;
        Points.receivers.clear();
        AaTurns.instances.clear();
    }

    public static void main(String[] args) throws Throwable {
        check(AaTbtSupport.supportsDigest("48ee793af8b86052503b8c952b034731"), "existing US library retained");
        check(AaTbtSupport.supportsDigest("a0bea1c4992ea983a8190c4e032d7190"), "existing Canadian library retained");
        check(AaTbtSupport.supportsDigest("dbfe7bd2e36152a50f97fed612cf6326"), "CEEV library has an exact recipe");
        for (String digest : new String[] {"c4fbccdf63f7d823f24010afec43c937", "90e39902f4c577cf10cd5b9afa299419",
                "7f8fbddd1622690bc259dfeb730ccd64", "c35367d5b2861590e4af4bd76c65ff27", "e9002b058cd5e7388b295bee038f05e8"})
            check(AaTbtSupport.supportsDigest(digest), digest + ": ported library has an exact recipe");
        check(!AaTbtSupport.supportsDigest(null), "unknown digest rejected");
        check(!AaTbtSupport.supportsDigest(""), "empty digest rejected");
        check(!AaTbtSupport.supportsDigest("48ee793af8b86052503b8c952b034730"), "different library rejected");

        File directory = Files.createTempDirectory("aa-support-").toFile();
        File unknown = new File(directory, "unknown.so");
        File missing = new File(directory, "missing.so");
        try {
            Files.write(unknown.toPath(), new byte[] { 1, 2, 3, 4 });
            check(!AaTbtSupport.supports(unknown), "unknown file rejected");
            check(!AaTbtSupport.supports(missing), "missing file rejected");
            check(!AaTbtSupport.supports(directory), "file read failure rejected");
            check(!AaTbtSupport.supports(null), "missing path rejected");

            // the names HMG-API 2.0 gives (hmgapi.engine.SiteRecipes.safe): each byte but letters, digits, '.' and '-' as _xx
            check(AaTbtSupport.safe("recipes/aa-tbt.sites").equals("recipes_2faa-tbt.sites"), "result names as HMG-API writes them: '/' is _2f");
            check(AaTbtSupport.safe("recipes/a_b.sites").equals("recipes_2fa_5fb.sites"), "'_' is _5f, so two names never share one");
            check(AaTbtSupport.safe("projection-tbt").equals("projection-tbt"), "a mod id with only letters and '-' unchanged");
            check(AaTbtSupport.safe("\u00e9").equals("_c3_a9"), "a byte past ASCII: each UTF-8 byte");

            // a build only a relocatable recipe covers: HMG-API 2.0's resolved result for it counts
            String d = AaTbtSupport.digest(unknown);
            File extra = Files.createTempDirectory("aa-sites-").toFile();
            File sites = new File(extra, "sites"), mine = new File(sites, "projection-tbt"), recipes = new File(extra, "recipes");
            mine.mkdirs();
            recipes.mkdirs();
            Files.write(new File(recipes, "aa-tbt.sites").toPath(), "id aa-tbt\n".getBytes("UTF-8"));
            Files.write(new File(recipes, "aa-tbt-both2.sites").toPath(), "id aa-tbt-both2\n# new\n".getBytes("UTF-8"));
            Files.write(new File(recipes, "ev-sensor.sites").toPath(), "id ev\n".getBytes("UTF-8"));
            String one = AaTbtSupport.md5(new File(recipes, "aa-tbt.sites")).substring(0, 8);
            String both2 = AaTbtSupport.md5(new File(recipes, "aa-tbt-both2.sites")).substring(0, 8);
            String ev = AaTbtSupport.md5(new File(recipes, "ev-sensor.sites")).substring(0, 8);
            File ok = new File(mine, "recipes_2faa-tbt-both2.sites." + both2 + "." + d + ".recipe");
            Files.write(ok.toPath(), "id aa-tbt-both2\n".getBytes("UTF-8"));
            check(!AaTbtSupport.supports(unknown, sites, "projection-tbt"), "the shipped recipes not noted: no result counts");
            ok.delete();
            AaTbtSupport.noteSites(recipes);
            check(!AaTbtSupport.supports(unknown, sites, "projection-tbt"), "no resolved result: rejected");
            Files.write(new File(mine, "recipes_2faa-tbt-both2.sites." + both2 + "." + d + ".why").toPath(), "site ctor: no match\n".getBytes("UTF-8"));
            check(!AaTbtSupport.supports(unknown, sites, "projection-tbt"), "the engine's reason it doesn't fit: rejected");
            Files.write(new File(mine, "recipes_2faa-tbt.sites." + one + ".0123456789abcdef0123456789abcdef.recipe").toPath(), "id aa-tbt\n".getBytes("UTF-8"));
            check(!AaTbtSupport.supports(unknown, sites, "projection-tbt"), "a result for another library: rejected");
            Files.write(new File(mine, "recipes_2fev-sensor.sites." + ev + "." + d + ".recipe").toPath(), "id ev\n".getBytes("UTF-8"));
            check(!AaTbtSupport.supports(unknown, sites, "projection-tbt"), "another recipe's result: rejected");
            Files.write(new File(mine, "recipes_2faa-tbt-both2.sites.abcdef12." + d + ".recipe").toPath(), "id aa-tbt-both2\n".getBytes("UTF-8"));
            check(!AaTbtSupport.supports(unknown, sites, "projection-tbt"), "a result for an older recipe (mod updated, not resolved yet): rejected");
            Files.write(new File(mine, "recipes_2faa-tbt.sites." + both2 + "." + d + ".recipe").toPath(), "id aa-tbt\n".getBytes("UTF-8"));
            check(!AaTbtSupport.supports(unknown, sites, "projection-tbt"), "one recipe's name with another's md5: rejected");
            Files.write(new File(mine, "recipes_aa-tbt-both2.sites." + both2 + "." + d + ".recipe").toPath(), "id aa-tbt-both2\n".getBytes("UTF-8"));
            check(!AaTbtSupport.supports(unknown, sites, "projection-tbt"), "a name HMG-API 2.0 doesn't write ('/' made '_'): rejected");
            Files.write(ok.toPath(), new byte[0]);
            check(!AaTbtSupport.supports(unknown, sites, "projection-tbt"), "an empty result: rejected");
            Files.write(ok.toPath(), "id aa-tbt-both2\n".getBytes("UTF-8"));
            check(AaTbtSupport.supports(unknown, sites, "projection-tbt"), "the shipped recipe resolved by HMG-API for this library: supported");
            check(!AaTbtSupport.supports(unknown, null, "projection-tbt") && !AaTbtSupport.supports(unknown),
                    "no resolved results looked at: fixed builds only");
            check(!AaTbtSupport.supports(unknown, sites, "egmp-aa-ev"), "another mod's results don't count");
            ModContext gpm = enabled();
            new Tbt(unknown, sites).appLoaded(gpm, new LoadedApp(Tbt.GPM));
            check(gpm.natives.contains("libautoreceiver_infobank.so") && !gpm.hooks.isEmpty(),
                    "resolved build: the native patch and the turn hooks go on");
            AaTbtSupport.resetForTest();
            for (File f : new File[] { mine, sites, recipes }) {
                File[] in = f.listFiles();
                if (in != null) for (File x : in) x.delete();
                f.delete();
            }
            extra.delete();
            rejectsGpm(unknown);
            rejectsGpm(missing);
            rejectsGpm(directory);
            navigation(unknown, 105, true, false, false);
            navigation(unknown, 105, false, true, true);
            navigation(unknown, 105, true, true, true);
            navigation(unknown, 105, false, false, false);
            navigation(unknown, 999, true, false, true);

            Car.step = 105;
            Tbt wireless = new Tbt(unknown);
            ModContext cp = enabled();
            wireless.appLoaded(cp, new LoadedApp(Tbt.DIPO));
            check(cp.cpStarts == 1, "unknown AA library does not block CarPlay's app part");
            ModContext iap2 = enabled();
            wireless.appLoaded(iap2, new LoadedApp(Tbt.IAP2));
            check(iap2.hooks.keySet().equals(java.util.Collections.singleton("iap2.init_info.check_supports_features")),
                    "CarPlay route guidance remains enabled, and nothing else is hooked in the iAP2 server (the bridge is the Wireless mod's)");
            ModContext other = enabled();
            wireless.appLoaded(other, new LoadedApp("com.android.btsettings"));
            check(other.hooks.isEmpty() && other.natives.isEmpty(), "apps that aren't turn-by-turn's get no hooks");
            ModContext stock = enabled();
            Car.step = 999;
            wireless.appLoaded(stock, new LoadedApp(Tbt.GPM));
            check(stock.natives.isEmpty() && stock.hooks.isEmpty(), "native GPM TBT is preserved at step 999");
            Car.step = 105;
            // the "tbt" switch (the Wireless mod 2.x's, taken over): off, nothing anywhere
            for (String pkg : new String[] { Tbt.GPM, Tbt.DIPO, Tbt.IAP2, Tbt.NAVIGATION }) {
                ModContext off = enabled();
                off.settings.put("tbt", false);
                wireless.appLoaded(off, new LoadedApp(pkg));
                check(off.hooks.isEmpty() && off.natives.isEmpty() && off.cpStarts == 0, "tbt=false: nothing in " + pkg);
            }
            // a value taken over from the Wireless mod this start wins over the default
            WirelessImport.values = new java.util.LinkedHashMap<String, Boolean>();
            WirelessImport.values.put("tbt", false);
            ModContext imported = enabled();
            wireless.appLoaded(imported, new LoadedApp(Tbt.DIPO));
            check(imported.cpStarts == 0, "tbt=false taken over from the Wireless mod: no CarPlay part");
            WirelessImport.values = new java.util.LinkedHashMap<String, Boolean>();
            if (args.length > 0) {
                File ceev = new File(args[0]);
                check(ceev.isFile(), "private CEEV library exists");
                check(AaTbtSupport.supports(ceev), "private CEEV library matches the allowlist");
                supportedGpm(ceev);
            }
        } finally {
            Files.deleteIfExists(unknown.toPath());
            Files.deleteIfExists(directory.toPath());
        }
        System.out.println("ok    AA native support: " + checks + " checks (no car access)");
        arHud();
    }

    /** a USMManager that answers these */
    public static final class Usm {
        final int view, type, mode;
        Usm(int view, int type, int mode) { this.view = view; this.type = type; this.mode = mode; }
        public int getHUD_ARView() { return view; }
        public int getHUD_Type() { return type; }
        public int getHUD_ModeStatus() { return mode; }
    }

    /** ... of a build with the view alone */
    public static final class OldUsm {
        final int view;
        OldUsm(int view) { this.view = view; }
        public int getHUD_ARView() { return view; }
    }

    /** what ArHud says of a car, twice (the second time within 30 s), whether it's final, and what it logs */
    static void usm(Object usm, boolean present, boolean settled, String log) {
        ArHud.reset();
        hmgapi.hook.Points.usm = usm;
        StringBuilder why = new StringBuilder();
        check(ArHud.present(null, why) == present && ArHud.settled() == settled, "the car's answer: " + why);
        check(why.toString().contains(log), "... logged: " + why);
        check(ArHud.present(null, new StringBuilder()) == present, "... and the same when asked again at once");
    }

    /** ArHud: the settings app's rule for the AR view value; no value yet counts as an AR HUD for now */
    static void arHud() {
        int before = checks;
        for (int v : new int[] { 1, 2, 3, 4, 5, 6, 0x11, 0x12, 0x13, 0x14, 0x15 }) {
            check(ArHud.fromView(v) == Boolean.TRUE, "AR view " + v + ": an AR HUD");
        }
        check(ArHud.fromView(0) == Boolean.FALSE && ArHud.fromView(0x1f) == Boolean.FALSE, "AR view 0 and 0x1f: none");
        // the settings app maps every other value to its default view, which is none
        check(ArHud.fromView(250) == Boolean.FALSE, "AR view 250 (a Creta Electric, which has none): none");
        check(ArHud.fromView(7) == Boolean.FALSE && ArHud.fromView(255) == Boolean.FALSE, "other values: none");
        check(ArHud.fromView(-1) == null, "-1 (no value yet): not known");
        check(ArHud.fromHud(0x1f, 2, 2) == Boolean.TRUE, "view 0x1f, HUD type 2 in AR mode (a US Ioniq 5's AR HUD): an AR HUD");
        check(ArHud.fromHud(0x1f, 2, 1) == Boolean.TRUE && ArHud.fromHud(0x1f, 2, 3) == Boolean.TRUE, "... also shown as a conventional one, or off");
        check(ArHud.fromHud(0x1f, 0, 2) == Boolean.FALSE && ArHud.fromHud(0x1f, 1, 2) == Boolean.FALSE, "types 0 and 1 (a regular HUD): none");
        check(ArHud.fromHud(0x1f, 2, 0) == Boolean.FALSE && ArHud.fromHud(0x1f, 2, 15) == Boolean.FALSE && ArHud.fromHud(250, 250, 250) == Boolean.FALSE,
                "type 2 without a mode, or not supported: none");
        check(ArHud.fromHud(3, -1, -1) == Boolean.TRUE && ArHud.fromHud(3, 1, 1) == Boolean.TRUE, "an AR view: enough");
        check(ArHud.fromHud(-1, 2, 2) == Boolean.TRUE && ArHud.fromHud(-1, 1, 1) == Boolean.FALSE, "no view yet: the type decides");
        check(ArHud.fromHud(250, -1, -1) == null && ArHud.fromHud(0x1f, 2, -1) == null && ArHud.fromHud(-1, -1, -1) == null, "no type or mode yet: not known");
        ArHud.reset();
        StringBuilder why = new StringBuilder();
        check(ArHud.present(null, why), "not readable: treated as an AR HUD");
        check(why.toString().contains("treated as an AR HUD"), "... and says so: " + why);
        check(!ArHud.settled(), "... and isn't kept, so it's asked again");
        why.setLength(0);
        check(ArHud.present(null, why) && why.length() == 0, "... not again within 30 s, and nothing to log");
        usm(new Usm(0x1f, 2, 2), true, true, "HUD type 2, mode 2: an AR HUD");
        usm(new Usm(3, -1, -1), true, true, "AR HUD view 3: an AR HUD");
        usm(new Usm(0x1f, 1, 1), false, true, "HUD type 1, mode 1: no AR HUD");
        usm(new Usm(-1, -1, -1), true, false, "no value yet, treated as an AR HUD");
        usm(new Usm(250, -1, -1), false, false, "no value yet, treated as no AR HUD");
        usm(new OldUsm(0x1f), false, true, "AR HUD view 31: no AR HUD");
        hmgapi.hook.Points.usm = null;
        ArHud.reset();
        System.out.println("ok    AR HUD detection: " + (checks - before) + " checks");
        before = checks;
        check(hmgapi.hook.Hooks.hooked.contains("FakeNavigationCluster.updateTBTTrapInfo/17")
                && hmgapi.hook.Hooks.hooked.contains("FakeNavigationCluster.updateTBTTrapInfoNew/1"),
                "the car navigation's two trap calls hooked by name: " + hmgapi.hook.Hooks.hooked);
        int[] nav = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 0, 60, 14, 15, 16, 17 };
        int[] w = TrapBar.withBar(nav, 70);
        check(w[TrapBar.BAR] == 70 && w[12] == 60 && nav[TrapBar.BAR] == 0, "withBar: the level in, the speed limit (60) kept, the original as it was");
        check(TrapBar.withBar(null, 40)[12] == 255 && TrapBar.withBar(null, 40)[TrapBar.BAR] == 40, "no navigation frame yet: the empty one (no limit) with the level");
        check(TrapBar.active(50, 1000, 6000, true) && !TrapBar.active(50, 1000, 6001, true), "a level is good for 5 s");
        check(!TrapBar.active(50, 1000, 2000, false) && !TrapBar.active(0, 1000, 2000, true), "not without a phone guiding, nor at 0");
        hmgapi.hook.FakeNavigationCluster.bars.clear();
        TrapBar.resend(null, 50);
        TrapBar.resend(null, 10);
        TrapBar.resend(null, 0);
        check(hmgapi.hook.FakeNavigationCluster.bars.equals(java.util.Arrays.asList(50, 10, 0)) && hmgapi.hook.Points.made == 1,
                "before the navigation's first frame: 50, 10, then 0 too, on one NavigationCluster made here (review of #7): "
                        + hmgapi.hook.FakeNavigationCluster.bars + ", made " + hmgapi.hook.Points.made);
        System.out.println("ok    distance bar in the trap frame: " + (checks - before) + " checks");
        before = checks;
        Object[] compass = { 8, 0, 112.5f, 0f, 0, 0, 0, 0, -1 };
        check(NaviArrival.hold(compass, 1000, 2000) && Integer.valueOf(3).equals(compass[0]) && Integer.valueOf(-3).equals(compass[4]),
                "the navigation's compass becomes the arrival frame while held");
        Object[] late = { 8, 0, 112.5f, 0f, 0, 0, 0, 0, -1 };
        check(!NaviArrival.hold(late, 2000, 2000) && Integer.valueOf(8).equals(late[0]), "the hold lapses by itself");
        Object[] turn = { 13, 0, 90f, 100f, 0, 0, 0, 30, 0 };
        check(!NaviArrival.hold(turn, 1000, 2000) && Integer.valueOf(13).equals(turn[0]), "its other frames go through");
        System.out.println("ok    arrival screen hold in the navigation: " + (checks - before) + " checks");
    }
}
