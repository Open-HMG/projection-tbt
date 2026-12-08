package hmgapi.mods.tbt.dipo;

import com.tcc.iap2.Iap2NotiMsg;

import java.util.Calendar;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import hmgapi.hook.Car;
import hmgapi.hook.Cluster;

/**
 * Host test of CpTurns: a drive through iAP2 route guidance messages, checking every
 * cluster call against what the turn-by-turn build's DiPO manager (e/u, e/c, e/v)
 * sends for the same input (worked out from its smali).
 */
public final class CpTurnsTest {
    static int fail;
    static Cluster c;

    static void expect(String what, String... want) {
        List<String> got = c.calls;
        String w = String.join("\n", want), g = String.join("\n", got);
        if (w.equals(g)) {
            System.out.println("ok    " + what);
        } else {
            System.out.println("FAIL  " + what + "\n  wanted:\n    " + w.replace("\n", "\n    ") + "\n  got:\n    " + g.replace("\n", "\n    "));
            fail = 1;
        }
        got.clear();
    }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) fail = 1;
    }

    static String utf16(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) b.append(String.format("%02x%02x", ch & 0xff, ch >> 8));
        String r = b.toString();
        while (r.endsWith("00")) r = r.substring(0, r.length() - 2);
        return r;
    }

    /** iAP2 types: 1/5 small ints, 6 uint32, 7 uint64, 8 enum, 10 string, 13 groups */
    static final int U8 = 1, U16 = 5, U32 = 6, U64 = 7, ENUM = 8, STR = 10, GROUPS = 13;

    static Iap2NotiMsg msg(Object... items) {
        Iap2NotiMsg m = new Iap2NotiMsg();
        for (int i = 0; i < items.length; i += 3) m.getItemGroup().add((Integer) items[i], (Integer) items[i + 1], items[i + 2]);
        return m;
    }

    static int[] i(int... v) {
        return v;
    }

    static long[] l(long... v) {
        return v;
    }

    static String[] s(String v) {
        return new String[] { v };
    }

    /** a RouteGuidanceManeuverUpdate for component 1 */
    static Iap2NotiMsg maneuver(int index, int type, int side, int junction, int exit, String after, int distance) {
        return msg(0, U16, i(1), 1, U16, i(index), 3, ENUM, i(type), 4, STR, s(after), 5, U32, i(distance),
                8, ENUM, i(side), 9, ENUM, i(junction), 11, U8, i(exit));
    }

    /**
     * HMG-API's log, with standard turns off (issue #24): the source, each route change and
     * each maneuver with its icon, 0 included, so a Car Report shows whether a navigation
     * app's maneuvers came and why nothing reached the cluster. Numbers and the app's name
     * only, no road names; nothing repeated.
     */
    static void routeLogs() {
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        Dipo.lines.clear();
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("0.5"), 12, ENUM, i(1), 13, U16, i(0, 1), 19, STR, s("Google Maps")));
        t.maneuver(maneuver(0, 1, 0, 0, -87, "Secret Rd", 800));
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("0.4")));
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("0.3")));
        t.maneuver(maneuver(1, 2, 0, 0, 90, "Other Rd", 900));
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("0.1"), 13, U16, i(1)));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        String want = String.join("\n",
                "CarPlay: route guidance source Google Maps",
                "CarPlay route: component 1 state 1, maneuver 0 (no details yet) of 2, distance sent",
                "CarPlay route: component 1 state 1, maneuver 0 of 2, distance sent",
                "CarPlay turn: type 1 side 0 junction 0 exit -87 -> icon 0",
                "CarPlay route: component 1 state 1, maneuver 1 of 1, distance sent",
                "CarPlay turn: type 2 side 0 junction 0 exit 90 -> icon 67",
                "CarPlay: hud list type 67 next 0",
                "CarPlay route: component 1 state 0, maneuver 1 of 1, distance sent");
        String got = String.join("\n", Dipo.lines);
        check("log: source, route changes and every maneuver with its icon (0 too), once each, no road names"
                + (got.equals(want) ? "" : "\n  wanted:\n    " + want.replace("\n", "\n    ") + "\n  got:\n    " + got.replace("\n", "\n    ")),
                got.equals(want) && !got.contains("Rd"));
        Dipo.lines.clear();
    }

    /** Public, synthetic fixtures for the ordinary turns observed on India 260430.
     * No car dumps or private route strings are needed for this regression. */
    static void indiaTurns() {
        check("India Apple Maps left/right and straight", CpTurns.icon(1, 1, 0, -90, 1) == 70
                && CpTurns.icon(2, 1, 0, 90, 1) == 67 && CpTurns.icon(3, 1, 0, 0, 1) == 65);
        for (int side = 0; side <= 1; side++) {
            check("explicit ordinary turns without optional angle, side " + side,
                    CpTurns.icon(1, side, 0, 0, 1) == 70 && CpTurns.icon(2, side, 0, 0, 1) == 67);
            check("departure is NO_INFO, not a straight arrow, side " + side,
                    CpTurns.icon(11, side, 0, 0, 1) == 1);
        }
        check("invalid traffic sides do not gain ordinary turn/departure fallbacks",
                CpTurns.icon(1, 2, 0, 0, 1) == 0 && CpTurns.icon(2, -1, 0, 0, 1) == 0
                        && CpTurns.icon(3, 2, 0, 0, 1) == 0 && CpTurns.icon(11, 2, 0, 0, 1) == 0);
        check("unrecognized angles and junctions stay unsupported",
                CpTurns.icon(1, 1, 0, -91, 1) == 0 && CpTurns.icon(2, 1, 0, 91, 1) == 0
                        && CpTurns.icon(11, 1, 0, 90, 1) == 0 && CpTurns.icon(11, 1, 1, 0, 1) == 0);
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(0, 2, 1, 0, 90, "Test Road", 100));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("100"),
                12, ENUM, i(2), 13, U16, i(0)));
        expect("India Apple right turn reaches cluster and HUD",
                "road [Test Road]", "tbt 67 0 0.0 100.0 0 0 0 0 0",
                "hud f201430000" + utf16("Test Road"), "2c 0 0 100 0 0 0 0 0 0");
        t.maneuver(msg(0, U16, i(1), 1, U16, i(0), 3, ENUM, i(11)));
        t.routeGuidance(msg(0, U16, i(1)));
        expect("Google departure clears prior HUD turn and sends non-directional NO_INFO",
                "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2",
                "tbt 1 0 0.0 100.0 0 0 0 0 0", "2c 0 0 100 0 0 0 0 0 0");
        t.maneuver(msg(0, U16, i(1), 1, U16, i(0), 3, ENUM, i(2)));
        t.routeGuidance(msg(0, U16, i(1)));
        expect("Google right without angle reaches cluster and HUD after departure",
                "tbt 67 0 0.0 100.0 0 0 0 0 0",
                "hud f201430000" + utf16("Test Road"), "2c 0 0 100 0 0 0 0 0 0");
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        expect("India route stop still clears HUD", "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");
    }

    public static void main(String[] a) throws Exception {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        Car.unit = Car.DISTANCE_MILES;
        c = new Cluster();
        final CountDownLatch restarted = new CountDownLatch(1);
        CpTurns t = new CpTurns(new android.content.Context(), c, new Runnable() {
            @Override
            public void run() {
                restarted.countDown();
            }
        });
        final int RIGHT = 2, LEFT = 1, STRAIGHT = 3, UTURN = 4, ARRIVE = 12, MILES = 1, KM = 0, FEET = 4;

        t.maneuver(maneuver(0, RIGHT, 0, 0, 90, "Main St", 300));
        t.maneuver(maneuver(1, LEFT, 0, 0, -90, "Oak Ave", 800));
        t.maneuver(maneuver(2, STRAIGHT, 0, 0, 0, "Elm St", 0));
        t.maneuver(maneuver(3, UTURN, 0, 0, 0, "Pine St", 2000));
        expect("maneuvers alone: nothing sent");

        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 7, U32, i(5000), 9, ENUM, i(MILES), 11, STR, s("0.2"),
                12, ENUM, i(MILES), 13, U16, i(0, 1, 2, 3), 5, U64, l(1700000000L), 19, STR, s("Maps")));
        expect("right turn in 0.2 mi: crossroad, turn, HUD list with the next turn, HUD distance, trip, turns ahead",
                "road [Main St]", "tbt 67 0 0.0 0.2 0 0 2 0 0", "hud f202434600" + utf16("Main St"), "2c 2 2 0 0 0 0 0 0 0",
                "sub 3.1 0 2 22 13 1 1 0.0 -1 0",
                "list {1 70 0 [Oak Ave] [] " + (800 / 1609f) + " 2} {2 72 0 [Pine St] [] " + (2000 / 1609f) + " 2}");

        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("0.1")));
        expect("partial update (distance only): same HUD list not resent",
                "tbt 67 0 0.0 0.1 0 0 2 0 0", "2c 2 1 0 0 0 0 0 0 0", "sub 3.1 0 2 22 13 1 1 0.0 -1 0",
                "list {1 70 0 [Oak Ave] [] " + (800 / 1609f) + " 2} {2 72 0 [Pine St] [] " + (2000 / 1609f) + " 2}");

        Iap2NotiMsg lanes = new Iap2NotiMsg();
        Iap2NotiMsg.Iap2ObjGroup l1 = lanes.new Iap2ObjGroup(), l2 = lanes.new Iap2ObjGroup();
        l1.add(1, U16, i(1)).add(2, U16, i(0));
        l2.add(2, U16, i(90, 45)).add(3, U16, i(90));
        lanes.getItemGroup().add(0, U16, i(1)).add(2, GROUPS, new Iap2NotiMsg.Iap2ObjGroup[] { l1, l2 });
        t.lanes(lanes);
        StringBuilder z = new StringBuilder();
        for (int k = 0; k < 14; k++) z.append("00");
        expect("lanes, every arrow (LaneFrame): straight grey; right + slight right as one arrow, right (highlighted, the one"
                + " recommended lane) blue, slight right grey",
                "lanes " + Cluster.hex(hmgapi.mods.tbt.LaneFrame.frame(new int[][] { { 1 }, { 5, 3 } }, new boolean[][] { { false }, { true, false } })));
        check("...that frame: two lanes, status 3 and 0b1011 (slight right grey, right blue), arrows 01 and 21 18",
                Cluster.hex(hmgapi.mods.tbt.LaneFrame.frame(new int[][] { { 1 }, { 5, 3 } }, new boolean[][] { { false }, { true, false } }))
                        .equals("f10200030b" + z + "0100002118"));

        Car.unit = Car.DISTANCE_KM;
        t.routeGuidance(msg(0, U16, i(1), 7, U32, i(800), 11, STR, s("1.5"), 12, ENUM, i(KM)));
        expect("km: turn in the phone's km, trip in m (owner's km, under 1 km), turns ahead in m/km",
                "tbt 67 0 0.0 1.5 0 0 1 0 0", "2c 1 5 1 0 0 0 0 0 0", "sub 800.0 0 0 22 13 1 1 0.0 -1 0",
                "list {1 70 0 [Oak Ave] [] 800.0 0} {2 72 0 [Pine St] [] 2.0 1}");
        Car.unit = Car.DISTANCE_MILES;

        t.maneuver(msg(0, U16, i(1), 1, U16, i(0), 5, U32, i(250)));
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("0.1"), 12, ENUM, i(MILES)));
        expect("maneuver update without optional angle retains its explicit right-turn direction",
                "tbt 67 0 0.0 0.1 0 0 2 0 0", "2c 2 1 0 0 0 0 0 0 0", "sub 0.4 0 2 22 13 1 1 0.0 -1 0",
                "list {1 70 0 [Oak Ave] [] " + (800 / 1609f) + " 2} {2 72 0 [Pine St] [] " + (2000 / 1609f) + " 2}");
        t.maneuver(maneuver(0, RIGHT, 0, 0, 90, "Main St", 250));

        t.routeGuidance(msg(0, U16, i(1), 7, U32, i(100), 6, U64, l(0), 5, U64, l(0)));
        expect("trip under 161 m with miles: feet; no arrival time",
                "tbt 67 0 0.0 0.1 0 0 2 0 0", "2c 2 1 0 0 0 0 0 0 0", "sub 328.0 0 3 -1 -1 -1 -1 0.0 -1 0",
                "list {1 70 0 [Oak Ave] [] " + (800 / 1609f) + " 2} {2 72 0 [Pine St] [] " + (2000 / 1609f) + " 2}");

        t.routeGuidance(msg(0, U16, i(1), 7, U32, i(0), 6, U64, l(600)));
        Calendar in10 = Calendar.getInstance();
        in10.add(Calendar.SECOND, 600);
        expect("arrival from the time remaining (no distance)",
                "tbt 67 0 0.0 0.1 0 0 2 0 0", "2c 2 1 0 0 0 0 0 0 0",
                "sub 0.0 -1 0 " + in10.get(Calendar.HOUR_OF_DAY) + " " + in10.get(Calendar.MINUTE) + " 1 1 0.0 -1 0",
                "list {1 70 0 [Oak Ave] [] " + (800 / 1609f) + " 2} {2 72 0 [Pine St] [] " + (2000 / 1609f) + " 2}");

        t.routeGuidance(msg(0, U16, i(1), 6, U64, l(0), 5, U64, l(600000000L)));
        expect("arrival as seconds since 2001 (Apple's epoch): 2020-01-06 10:40",
                "tbt 67 0 0.0 0.1 0 0 2 0 0", "2c 2 1 0 0 0 0 0 0 0", "sub 0.0 -1 0 10 40 1 1 0.0 -1 0",
                "list {1 70 0 [Oak Ave] [] " + (800 / 1609f) + " 2} {2 72 0 [Pine St] [] " + (2000 / 1609f) + " 2}");

        t.routeGuidance(msg(0, U16, i(1), 19, STR, s("Waze"), 5, U64, l(0)));
        check("source change: route guidance restarted", restarted.await(2, TimeUnit.SECONDS));
        expect("source change (Maps to Waze): HUD cleared; the reset state is 0 until the phone resends it, so cleared again",
                "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2", "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");

        t.maneuver(maneuver(5, ARRIVE, 0, 0, 0, "Home Rd", 100));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(6), 4, STR, s("Home"), 11, STR, s("300"), 12, ENUM, i(FEET), 13, U16, i(5)));
        expect("state 6 with destination, arrival maneuver in 300 ft",
                "dest 0 [Home]", "road [Home Rd]", "tbt 112 0 0.0 300.0 0 0 3 0 0", "hud f201700000" + utf16("Home Rd"),
                "2c 3 0 300 0 0 0 0 0 0");

        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(2)));
        expect("arrived (state 2): icon 3, no HUD list for it", "tbt 3 0 0.0 300.0 0 0 3 0 0", "2c 3 0 300 0 0 0 0 0 0");

        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        expect("state 0: HUD cleared", "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");

        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1)));
        t.stop();
        c.calls.clear();
        t.stop();
        expect("route guidance stopped (car took turn-by-turn back): HUD cleared", "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");

        t.disconnected();
        expect("iAP2 session ended: HUD cleared", "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("0.5"), 12, ENUM, i(MILES), 13, U16, i(5), 19, STR, s("Maps")));
        expect("after the session ended: maneuvers gone, a new source isn't a change", "");
        c.calls.clear();

        t.maneuver(msg(0, U16, i(7), 1, U16, i(0), 3, ENUM, i(LEFT), 4, STR, s("Comp 7 Rd"), 8, ENUM, i(0), 9, ENUM, i(0), 11, U8, i(-60)));
        t.routeGuidance(msg(0, U16, i(7), 1, ENUM, i(1), 11, STR, s("0.3"), 12, ENUM, i(MILES), 13, U16, i(0)));
        expect("a second component keeps its own state", "road [Comp 7 Rd]", "tbt 71 0 0.0 0.3 0 0 2 0 0",
                "hud f201470000" + utf16("Comp 7 Rd"), "2c 2 3 0 0 0 0 0 0 0");

        t.maneuver(msg(1, U16, i(0), 3, ENUM, i(STRAIGHT), 4, STR, s("Any Rd"), 8, ENUM, i(0), 9, ENUM, i(0)));
        t.routeGuidance(msg(1, ENUM, i(1), 11, STR, s("0.4"), 13, U16, i(0)));
        expect("no component ids: every known component gets it",
                "road [Any Rd]", "tbt 65 0 0.0 0.4 0 0 2 0 0", "hud f201410000" + utf16("Any Rd"), "2c 2 4 0 0 0 0 0 0 0",
                "tbt 65 0 0.0 0.4 0 0 2 0 0", "2c 2 4 0 0 0 0 0 0 0");

        t.routeGuidance(msg(0, U16, i(0), 1, ENUM, i(1), 11, STR, s("0.4"), 13, U16, i(0)));
        expect("component 0's first update: DiPO starts it empty (state 0), so the HUD is cleared",
                "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");

        check("icons: sharp left 69, slight right 66, roundabout exit 96 (192 clockwise, left-hand traffic), U-turn left-hand traffic 73",
                CpTurns.icon(1, 0, 0, -120, 1) == 69 && CpTurns.icon(2, 0, 0, 60, 1) == 66 && CpTurns.icon(2, 0, 1, 0, 1) == 96
                        && CpTurns.icon(31, 1, 1, 0, 1) == 192 && CpTurns.icon(4, 1, 0, 0, 1) == 73 && CpTurns.icon(47, 0, 0, -140, 1) == 69
                        && CpTurns.icon(99, 0, 0, 0, 1) == 0);
        check("lane angles: 0 straight, 90 right, -45 slight left, 180 back",
                CpTurns.laneIcon(0) == 1 && CpTurns.laneIcon(90) == 3 && CpTurns.laneIcon(-45) == 8 && CpTurns.laneIcon(180) == 5
                        && CpTurns.laneIcon(270) == 7);
        routeLogs();
        indiaTurns();
        standardTurns();
        missingDistance();
        evergreenFixes();
        sideStreets();
        iconFallbacks();
        noArHud();
        trapBar();
        noDistance();
        roadLine();
        lanesWindow();
        endOfGuidance();
        System.exit(fail);
    }

    /**
     * Issue #24 ("0 ft"): a route update with no formatted distance (item 11) used to go out as 0.
     * Now: the route's meters (item 10), else the maneuver's own distance, else nothing yet.
     */
    static void missingDistance() {
        Car.unit = Car.DISTANCE_MILES;
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(0, 2, 0, 0, 90, "Main St", 800));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 12, ENUM, i(1), 13, U16, i(0)));
        expect("no item 11 or 10: the maneuver's own 800 m, in the owner's miles, not 0",
                "road [Main St]", "tbt 67 0 0.0 " + (800 / 1609f) + " 0 0 2 0 0",
                "hud f201430000" + utf16("Main St"), "2c 2 5 0 0 0 0 0 0 0");
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(100)));
        expect("item 10 (100 m) and no item 11: the route's meters, in feet under 161 m",
                "tbt 67 0 0.0 " + (100 * 3.28084f) + " 0 0 3 0 0", "2c 3 0 328 0 0 0 0 0 0");
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(90), 11, STR, s("300"), 12, ENUM, i(4)));
        expect("item 11 again: the phone's own figure and units, as before",
                "tbt 67 0 0.0 300.0 0 0 3 0 0", "2c 3 0 300 0 0 0 0 0 0");

        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(msg(0, U16, i(1), 1, U16, i(0), 3, ENUM, i(1), 4, STR, s("Oak Ave"), 8, ENUM, i(0), 9, ENUM, i(0)));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s(""), 12, ENUM, i(0), 13, U16, i(0)));
        expect("no distance anywhere (empty item 11, none in the maneuver): the road only, no 0 turn",
                "road [Oak Ave]");
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(1500)));
        expect("then item 10 (1500 m) with the owner's km: 1.5 km",
                "tbt 70 0 0.0 1.5 0 0 1 0 0", "hud f201460000" + utf16("Oak Ave"), "2c 1 5 1 0 0 0 0 0 0");
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(400), 11, STR, s("abc")));
        expect("item 11 not a number: the route's meters (400 m), not 0",
                "tbt 70 0 0.0 400.0 0 0 0 0 0", "2c 0 0 400 0 0 0 0 0 0");
        Car.unit = Car.DISTANCE_MILES;

        // standard turns: only item 10 counts as the distance to the maneuver
        c = new Cluster();
        t = new CpTurns(new android.content.Context(), c, null);
        t.standardTurns = true;
        t.maneuver(maneuver(0, 12, 0, 0, 0, "Home Rd", 3000));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("2"), 12, ENUM, i(1), 13, U16, i(0)));
        expect("standard turns, item 11 without item 10: the destination's icon (112), not ARRIVED from a 0 m it never sent",
                "road [Home Rd]", "tbt 112 0 0.0 2.0 0 0 2 0 0", "hud f201700000" + utf16("Home Rd"), "2c 2 0 2 0 0 0 0 0 0");
        check("startupMeters: item 10, else the maneuver's, else -1", startupCase());

        // the list moves on to the next maneuver without new meters (item 10): the old turn's
        // last 15 m aren't the new one's, so its own 1200 m go out, not near-turn mode
        c = new Cluster();
        t = new CpTurns(new android.content.Context(), c, null);
        t.standardTurns = true;
        t.maneuver(maneuver(0, 2, 0, 0, 90, "First St", 300));
        t.maneuver(maneuver(1, 1, 0, 0, -90, "Second St", 1200));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(15), 12, ENUM, i(1), 13, U16, i(0, 1)));
        check("standard turns: 15 m before the first turn it's near-turn (TURN 90): " + c.calls,
                c.calls.contains("tbt 13 0 90.0 " + (15 * 3.28084f) + " 0 0 3 10 0"));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(1)));
        check("next maneuver without item 10: its own 1200 m and its icon (70), not the old 15 m: " + c.calls,
                c.calls.contains("tbt 70 0 0.0 " + (1200 / 1609f) + " 0 0 2 0 0"));
    }

    static boolean startupCase() {
        CpTurns.Update u = new CpTurns.Update(1, msg(0, U16, i(1), 1, ENUM, i(1)));
        CpTurns.Maneuver x = new CpTurns.Maneuver(0, 1, msg(0, U16, i(1), 1, U16, i(0), 3, ENUM, i(2)));
        if (CpTurns.startupMeters(u, x) != -1) return false;
        x.read(0, 1, msg(0, U16, i(1), 1, U16, i(0), 5, U32, i(250)));
        if (CpTurns.startupMeters(u, x) != 250) return false;
        u.read(1, msg(0, U16, i(1), 10, U32, i(0)));
        return CpTurns.startupMeters(u, x) == 0;
    }

    /**
     * Fixes ported from Evergreen's CarPlay AR builds (1.2.0.103-1.2.0.112, a US EV6 on
     * 260507): maneuver types the build's icon table left without an icon, the previous turn
     * cleared when the next maneuver has none, and a turn sent once its late details arrive.
     */
    static void evergreenFixes() {
        check("off ramp with no side (8): the exit angle's side, else the traffic side",
                CpTurns.icon(8, 0, 0, 0, 1) == 81 && CpTurns.icon(8, 1, 0, 0, 1) == 82
                        && CpTurns.icon(8, 0, 0, -30, 1) == 82 && CpTurns.icon(8, 1, 0, 45, 1) == 81
                        && CpTurns.icon(8, 0, 0, 180, 1) == 81 && CpTurns.icon(8, 0, 1, 0, 1) == 0
                        && CpTurns.icon(8, 2, 0, 0, 1) == 0);
        check("exitSide: 5-175 right, 185-355 left (negative angles too), else the traffic side",
                CpTurns.exitSide(0, 5) == 1 && CpTurns.exitSide(0, 175) == 1 && CpTurns.exitSide(0, -5) == -1
                        && CpTurns.exitSide(0, 4) == 1 && CpTurns.exitSide(1, 4) == -1 && CpTurns.exitSide(1, 0) == -1
                        && CpTurns.exitSide(0, 270) == -1);
        check("highway off-ramps 22/23 with an exit angle, and in left-hand traffic",
                CpTurns.icon(22, 0, 0, -30, 1) == 82 && CpTurns.icon(23, 0, 0, 30, 1) == 81
                        && CpTurns.icon(22, 1, 0, 0, 1) == 82 && CpTurns.icon(23, 0, 1, 0, 1) == 0);
        check("keep left/right (13/14) and change highway (52/53) are forks, either traffic side",
                CpTurns.icon(13, 0, 0, 0, 1) == 174 && CpTurns.icon(14, 1, 0, 0, 1) == 173
                        && CpTurns.icon(52, 1, 0, 0, 1) == 174 && CpTurns.icon(53, 0, 0, 20, 1) == 173
                        && CpTurns.icon(13, 0, 1, 0, 1) == 0);
        check("left/right at the end of the road (20/21) and U-turn when possible (26)",
                CpTurns.icon(20, 0, 0, 0, 1) == 70 && CpTurns.icon(21, 0, 0, 0, 1) == 67 && CpTurns.icon(21, 0, 0, 120, 1) == 68
                        && CpTurns.icon(26, 0, 0, 0, 1) == 72 && CpTurns.icon(26, 1, 0, 0, 1) == 73);
        check("standard: off ramp 8 as EXIT_RIGHT/EXIT_LEFT, keep left/right as forks, 20/21/26 as turns",
                is(CpTurns.standard(8, 0, 0, 0, 81, 200), 17, 90, 40) && is(CpTurns.standard(8, 0, 0, -30, 82, 200), 18, 270, 40)
                        && is(CpTurns.standard(8, 0, 0, 0, 81, 600), 81, 0, 0)
                        && is(CpTurns.standard(13, 0, 0, 0, 174, 200), 25, 270, 40) && is(CpTurns.standard(14, 0, 0, 0, 173, 200), 25, 90, 40)
                        && is(CpTurns.standard(20, 0, 0, 0, 70, 200), 13, 270, 40) && is(CpTurns.standard(21, 0, 0, 0, 67, 200), 13, 90, 40)
                        && is(CpTurns.standard(26, 1, 0, 0, 73, 200), 31, 90, 40));

        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(0, 3, 0, 0, 0, "Hwy 1", 10));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("10"), 12, ENUM, i(4), 13, U16, i(0)));
        expect("straight 10 ft", "road [Hwy 1]", "tbt 65 0 0.0 10.0 0 0 3 0 0", "hud f201410000" + utf16("Hwy 1"),
                "2c 3 0 10 0 0 0 0 0 0");
        t.maneuver(maneuver(1, 9, 0, 1, 0, "Ramp", 1600));
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("1"), 12, ENUM, i(1), 13, U16, i(1)));
        expect("next maneuver has no icon (on-ramp at a roundabout): the previous turn and the HUD are cleared",
                "road [Ramp]", "tbt 0 0 0.0 0.0 -1 0 0 0 -1", "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("0.9")));
        expect("cleared once, not on every update (the road line only when it changes)");
        t.maneuver(maneuver(2, 19, 0, 1, -180, "Loop", 300));
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("300"), 12, ENUM, i(4), 13, U16, i(2)));
        c.calls.clear();
        t.maneuver(msg(0, U16, i(1), 1, U16, i(2), 5, U32, i(250)));
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("250")));
        expect("the same maneuver losing its icon (no exit angle in this update) keeps what it showed");

        t.maneuver(maneuver(3, 8, 0, 0, 0, "Exit 12", 1600));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("1"), 12, ENUM, i(1), 13, U16, i(3)));
        expect("off ramp with no side, 1 mi out: the exit right icon",
                "road [Exit 12]", "tbt 81 0 0.0 1.0 0 0 2 0 0", "hud f201510000" + utf16("Exit 12"), "2c 2 0 1 0 0 0 0 0 0");

        c = new Cluster();
        t = new CpTurns(new android.content.Context(), c, null);
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(6), 4, STR, s("Home"), 11, STR, s("0.5"), 12, ENUM, i(1), 13, U16, i(0)));
        expect("route update before its maneuver's details: only the destination", "dest 0 [Home]");
        t.maneuver(maneuver(4, 2, 0, 0, 90, "Other Rd", 900));
        expect("details of another maneuver: still waiting");
        t.maneuver(maneuver(0, 2, 0, 0, 90, "First St", 800));
        expect("the current maneuver's details arrive: the turn goes out without another route update",
                "dest 0 [Home]", "road [First St]", "tbt 67 0 0.0 0.5 0 0 2 0 0", "hud f201430000" + utf16("First St"),
                "2c 2 5 0 0 0 0 0 0 0");
        t.maneuver(maneuver(0, 2, 0, 0, 90, "First St", 700));
        expect("later details of a maneuver already sent: nothing extra (the next route update sends them)");

        // the same, with details that name no component (index only): the waiting component has no
        // maneuvers yet, and still gets its turn
        Cluster c0 = c;
        c = new Cluster();
        CpTurns w = new CpTurns(new android.content.Context(), c, null);
        w.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("0.5"), 12, ENUM, i(1), 13, U16, i(0)));
        expect("first route update before any details: nothing yet");
        w.maneuver(msg(1, U16, i(0), 3, ENUM, i(2), 4, STR, s("First St"), 5, U32, i(800),
                8, ENUM, i(0), 9, ENUM, i(0), 11, U8, i(90)));
        expect("index-only details of the waited-for maneuver: the turn goes out",
                "road [First St]", "tbt 67 0 0.0 0.5 0 0 2 0 0", "hud f201430000" + utf16("First St"),
                "2c 2 5 0 0 0 0 0 0 0");
        c = c0;

        // after a reset (another app, a disconnect) a no-icon maneuver at the same index and type
        // still clears what the old route left on the main display
        t.reset();
        t.maneuver(maneuver(0, 2, 0, 1, 77, "Circle", 300));   // a roundabout angle with no icon
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("300"), 12, ENUM, i(4), 13, U16, i(0)));
        check("after a reset, a no-icon maneuver at the old index clears the old turn: " + c.calls,
                c.calls.contains("tbt 0 0 0.0 0.0 -1 0 0 0 -1"));
    }

    /**
     * From ch0iiih's Phone Projection TBT 0.1.58: roundabouts (6/7) with no junction flag or
     * exit angle (Kakao Navi), slight and sharp turns off the build's exact angles, and the
     * upcoming slot, which sent 64 (the cluster's loading spinner) for everything but plain
     * turns, straight and U-turns.
     */
    static void iconFallbacks() {
        check("enter/exit roundabout (6/7): the exit's icon from its angle, junction flag or not; straight (65) with none",
                CpTurns.icon(6, 0, 0, 0, 1) == 65 && CpTurns.icon(7, 0, 0, 0, 1) == 65 && CpTurns.icon(6, 0, 1, 90, 1) == 99
                        && CpTurns.icon(7, 0, 0, -90, 1) == 105 && CpTurns.icon(6, 1, 1, 180, 1) == 198
                        && CpTurns.icon(6, 0, 1, 40, 1) == 97 && CpTurns.icon(6, 0, 1, -40, 1) == 107);
        check("roundabout (6/7) with an angle of 0 the phone sent: its straight-on exit (96; 192 in left-hand traffic), not a plain straight arrow",
                CpTurns.icon(6, 0, 1, 0, true, 1) == 96 && CpTurns.icon(7, 0, 0, 0, true, 1) == 96
                        && CpTurns.icon(6, 1, 1, 0, true, 1) == 192 && CpTurns.icon(6, 0, 1, 0, false, 1) == 65
                        && CpTurns.aheadIcon(6, 0, 1, 0, true) == 96 && CpTurns.aheadIcon(6, 0, 1, 0, false) == 65);
        check("roundaboutIcon: one icon per 45 degrees, as roundaboutDir pairs them",
                CpTurns.roundaboutDir(CpTurns.roundaboutIcon(0)) == 0 && CpTurns.roundaboutDir(CpTurns.roundaboutIcon(90)) == 90
                        && CpTurns.roundaboutDir(CpTurns.roundaboutIcon(-135)) == 225 && CpTurns.roundaboutDir(CpTurns.roundaboutIcon(350)) == 0
                        && CpTurns.roundaboutDir(CpTurns.roundaboutIcon(-60)) == 315);
        check("sharp/slight turns (47-50) off the exact angles: the type's icon; not at a roundabout",
                CpTurns.icon(47, 0, 0, -130, 1) == 69 && CpTurns.icon(48, 0, 0, 0, 1) == 68 && CpTurns.icon(49, 0, 0, -30, 1) == 71
                        && CpTurns.icon(50, 1, 0, 20, 1) == 66 && CpTurns.icon(49, 0, 1, -45, 1) == 0
                        && CpTurns.icon(47, 0, 0, -30, 1) == 71 && CpTurns.icon(48, 0, 0, 30, 1) == 66);
        check("upcoming slot: slight, sharp, end of the road, keep, exits, roundabouts and destinations as the turn",
                CpTurns.aheadIcon(50, 0, 0, 45) == 66 && CpTurns.aheadIcon(49, 0, 0, -45) == 71 && CpTurns.aheadIcon(48, 0, 0, 140) == 68
                        && CpTurns.aheadIcon(47, 0, 0, -140) == 69 && CpTurns.aheadIcon(21, 0, 0, 0) == 67 && CpTurns.aheadIcon(20, 0, 0, 0) == 70
                        && CpTurns.aheadIcon(13, 0, 0, 0) == 174 && CpTurns.aheadIcon(23, 0, 0, 0) == 81 && CpTurns.aheadIcon(12, 0, 0, 0) == 112
                        && CpTurns.aheadIcon(6, 0, 1, 90) == 99 && CpTurns.aheadIcon(29, 0, 1, 90) == 99);
        boolean lht = true;
        int[][] rb = { { 2, 1, 0 }, { 2, 1, 90 }, { 2, 1, 120 }, { 2, 1, 180 }, { 1, 1, -120 }, { 1, 1, -90 }, { 1, 1, -30 },
                { 31, 1, 0 }, { 6, 1, 90 }, { 7, 0, -45 }, { 6, 0, 135 } };
        for (int[] x : rb) {
            int right = CpTurns.icon(x[0], 0, x[1], x[2], 1), left = CpTurns.icon(x[0], 1, x[1], x[2], 1);
            // right-hand traffic: the counterclockwise set; left-hand: its clockwise twin, never 202
            if (right != 0 && CpTurns.roundaboutDir(right) >= 0 && right > 107) lht = false;
            if (CpTurns.roundaboutDir(left) < 0 || left < 192 || left == 202) lht = false;
            if (CpTurns.aheadIcon(x[0], 1, x[1], x[2]) >= 64 && x[0] > 4 && CpTurns.aheadIcon(x[0], 1, x[1], x[2]) != left) lht = false;
            int[] near = CpTurns.standard(x[0], 1, x[1], x[2], left, 200);
            if (near[0] != 33 || near[1] != CpTurns.roundaboutDir(left)) lht = false;
        }
        check("left-hand traffic roundabouts: the clockwise icons (192-203) in the turn, the turns ahead and the car's format", lht);
        check("clockwise: only the roundabout icons move, 106 never",
                CpTurns.clockwise(99) == 195 && CpTurns.clockwise(107) == 203 && CpTurns.clockwise(67) == 67
                        && CpTurns.clockwise(106) == 106 && CpTurns.clockwise(195) == 195);
        boolean never64 = true;
        for (int type = 0; type <= 60; type++)
            for (int side = 0; side <= 2; side++)
                for (int junction = 0; junction <= 1; junction++)
                    for (int exit = -180; exit <= 180; exit += 15) {
                        int a = CpTurns.aheadIcon(type, side, junction, exit);
                        if (a == 64 || a < 65) never64 = false;
                    }
        check("upcoming slot: never 64 (the spinner) or below, for any type, side, junction or angle", never64);
        check("standard turns: a roundabout entered with an angle is the roundabout type with the exit's direction",
                is(CpTurns.standard(6, 0, 1, 90, 99, 200), 32, 90, 40) && is(CpTurns.standard(7, 1, 0, -90, 201, 200), 33, 270, 40));

        int unit = Car.unit;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(0, 2, 0, 0, 90, "Main St", 300));
        t.maneuver(maneuver(1, 50, 0, 0, 45, "Slight Rd", 900));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("300"), 12, ENUM, i(2), 13, U16, i(0, 1)));
        expect("a slight right next: its icon (66) in the HUD list and the turn list, not 64",
                "road [Main St]", "tbt 67 0 0.0 300.0 0 0 0 0 0", "hud f202434200" + utf16("Main St"), "2c 0 0 300 0 0 0 0 0 0",
                "list {1 66 0 [Slight Rd] [] 900.0 0}");
        // Kakao Navi's roundabout: type 6 with no junction flag and no exit angle
        t.maneuver(msg(0, U16, i(1), 1, U16, i(2), 3, ENUM, i(6), 4, STR, s("Ring Rd"), 5, U32, i(600)));
        t.routeGuidance(msg(0, U16, i(1), 11, STR, s("600"), 13, U16, i(2)));
        expect("enter roundabout with no junction or angle: text and distance live (straight), not nothing",
                "road [Ring Rd]", "tbt 65 0 0.0 600.0 0 0 0 0 0", "hud f201410000" + utf16("Ring Rd"), "2c 0 0 600 0 0 0 0 0 0");
        Car.unit = unit;
    }

    static boolean is(int[] got, int type, int dir, int bar) {
        return got[0] == type && got[1] == dir && got[2] == bar;
    }

    /** setting tbt_standard: the car navigation's own format near a maneuver (docs/ar-hud.md) */
    static void standardTurns() {
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.standardTurns = true;
        t.maneuver(maneuver(0, 2, 0, 0, 0, "Test Road", 900));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(900), 11, STR, s("900"), 12, ENUM, i(2), 13, U16, i(0)));
        expect("standard turns: a right turn 900 m out is the icon, bar off",
                "road [Test Road]", "tbt 67 0 0.0 900.0 0 0 0 0 0",
                "hud f201430000" + utf16("Test Road"), "2c 0 0 900 0 0 0 0 0 0");
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(300), 11, STR, s("300")));
        expect("standard turns: 300 m out it's TURN 90 with the bar at 60; the HUD list keeps the icon",
                "tbt 13 0 90.0 300.0 0 0 0 60 0", "2c 0 0 300 0 0 0 0 0 0");
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(5), 11, STR, s("5")));
        expect("standard turns: 5 m out the bar is 10 at least",
                "tbt 13 0 90.0 5.0 0 0 0 10 0", "2c 0 0 5 0 0 0 0 0 0");
        check("standard turns: off by default", !new CpTurns(new android.content.Context(), new Cluster(), null).standardTurns);

        // type, side, junction, exit, icon, meters -> {type, direction, bar}
        check("standard: the window is 457 m (bar 90 at its edge), the icon beyond it and with no distance",
                is(CpTurns.standard(2, 0, 0, 0, 67, 457), 13, 90, 90) && is(CpTurns.standard(2, 0, 0, 0, 67, 458), 67, 0, 0)
                        && is(CpTurns.standard(2, 0, 0, 0, 67, -1), 67, 0, 0) && is(CpTurns.standard(1, 0, 0, 0, 70, 0), 13, 270, 10));
        check("standard: straight TURN 0; exit angles in 45 degree steps (-60 315, -120 225, 120 135, 45 45)",
                is(CpTurns.standard(3, 0, 0, 0, 65, 200), 13, 0, 40) && is(CpTurns.standard(1, 0, 0, -60, 71, 200), 13, 315, 40)
                        && is(CpTurns.standard(1, 0, 0, -120, 69, 200), 13, 225, 40) && is(CpTurns.standard(2, 0, 0, 120, 68, 200), 13, 135, 40)
                        && is(CpTurns.standard(2, 0, 0, 45, 144, 200), 13, 45, 40));
        check("standard: slight and sharp turns by type (49 315, 50 45, 47 225, 48 135)",
                is(CpTurns.standard(49, 0, 0, -45, 71, 200), 13, 315, 40) && is(CpTurns.standard(50, 0, 0, 45, 66, 200), 13, 45, 40)
                        && is(CpTurns.standard(47, 0, 0, -140, 69, 200), 13, 225, 40) && is(CpTurns.standard(48, 0, 0, 140, 68, 200), 13, 135, 40));
        check("standard: U-turn 270 (90 for left-hand traffic), forks, highway exits",
                is(CpTurns.standard(4, 0, 0, 0, 72, 200), 31, 270, 40) && is(CpTurns.standard(4, 1, 0, 0, 73, 200), 31, 90, 40)
                        && is(CpTurns.standard(52, 0, 0, 0, 174, 200), 25, 270, 40) && is(CpTurns.standard(53, 0, 0, 0, 173, 200), 25, 90, 40)
                        && is(CpTurns.standard(22, 0, 0, 0, 82, 200), 18, 270, 40) && is(CpTurns.standard(23, 0, 0, 0, 81, 200), 17, 90, 40));
        check("standard: roundabout exit icons as 32 (33 left-hand traffic) with the icon's direction",
                is(CpTurns.standard(29, 0, 1, 90, 99, 200), 32, 90, 40) && is(CpTurns.standard(32, 0, 1, -45, 104, 200), 32, 225, 40)
                        && is(CpTurns.standard(1, 1, 1, -90, 105, 200), 33, 270, 40) && is(CpTurns.standard(2, 0, 1, 0, 96, 200), 32, 0, 40));
        check("standard: on-ramps and ferries keep their icon with the bar",
                is(CpTurns.standard(9, 0, 0, 0, 172, 200), 172, 0, 40) && is(CpTurns.standard(15, 0, 0, 0, 176, 200), 176, 0, 40));
        check("standard: destinations keep their icon, no bar; ARRIVED within 20 m and in state 2; NO_INFO left alone",
                is(CpTurns.standard(12, 0, 0, 0, 112, 300), 112, 0, 0) && is(CpTurns.standard(25, 0, 0, 0, 113, 100), 113, 0, 0)
                        && is(CpTurns.standard(12, 0, 0, 0, 112, 15), 3, 0, 0) && is(CpTurns.standard(12, 0, 0, 0, 3, -1), 3, 0, 0)
                        && is(CpTurns.standard(11, 0, 0, 0, 1, 200), 1, 0, 0));
        check("turnDir: an angle pointing the other way keeps the plain turn",
                CpTurns.turnDir(-90, true) == 90 && CpTurns.turnDir(90, false) == 270 && CpTurns.turnDir(-90, false) == 270);
        check("roundaboutDir: the clockwise set (+96), and -1 for 103, 106 and turn icons",
                CpTurns.roundaboutDir(195) == 90 && CpTurns.roundaboutDir(103) == -1 && CpTurns.roundaboutDir(106) == -1
                        && CpTurns.roundaboutDir(67) == -1);
    }

    // ---- the Android Auto behaviours, mirrored (the shared classes in hmgapi.mods.tbt)

    static float kmh = Float.NaN;
    static int heading = -1;
    static final java.util.List<Integer> bars = new java.util.ArrayList<Integer>();

    /** the car's side as CarLink gives it in DiPO (only the host test implements it; the part never does, issue #6) */
    static hmgapi.mods.tbt.CarSide side() {
        return new hmgapi.mods.tbt.CarSide() {
            @Override
            public float speedKmh() {
                return kmh;
            }

            @Override
            public void bar(int level) {
                bars.add(level);
            }

            @Override
            public void remainDis(int distance, int unit, int decimal, int junction) {
                c.calls.add("remain " + distance + " " + unit + " " + decimal + " " + junction);
            }

            @Override
            public int heading() {
                return heading;
            }

            @Override
            public void arrivalHold(long ms) {
                c.calls.add("hold " + ms);
            }
        };
    }

    /** CpTurns as Dipo makes it, standard turns on; arHud as ArHud said */
    static CpTurns cp(boolean arHud, android.os.Handler h) {
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.standardTurns = true;
        t.arHud = arHud;
        t.car = side();
        t.handler = h;
        return t;
    }

    /** a route update for component 1: state 1, meters to the maneuver (item 10), the phone's figure in meters (item 11), list */
    static Iap2NotiMsg at(int meters, int... list) {
        Iap2NotiMsg m = msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(meters), 11, STR, s(String.valueOf(meters)), 12, ENUM, i(2));
        if (list.length > 0) m.getItemGroup().add(13, U16, list);
        return m;
    }

    static String tbt() {
        String last = null;
        for (String x : c.calls) if (x.startsWith("tbt ")) last = x;
        c.calls.clear();
        if (System.getenv("CPDEBUG") != null) System.out.println("      tbt: " + last);
        return last;
    }

    /** without an AR HUD: the near view as AaTurns' (speed-timed, latched, the car's near views); with one, upstream's */
    static void noArHud() {
        Car.unit = Car.DISTANCE_KM;
        android.os.Handler h = new android.os.Handler();
        kmh = 72f;
        CpTurns t = cp(false, h);
        t.maneuver(maneuver(0, 2, 0, 0, 90, "Oak Ave", 900));
        t.routeGuidance(at(900, 0));
        check("no AR HUD: 900 m at 72 km/h: the card, the bar off (-1)", "tbt 67 0 0.0 900.0 0 0 0 0 -1".equals(tbt()));
        t.routeGuidance(at(450));
        check("450 m: still the card (AR HUD cars: near from 457 m)", "tbt 67 0 0.0 450.0 0 0 0 0 -1".equals(tbt()));
        t.routeGuidance(at(300));
        check("300 m (15 s at 72 km/h): TURN 90, the bar full over the view", "tbt 13 0 90.0 300.0 0 0 0 100 0".equals(tbt()));
        kmh = 10f;
        t.routeGuidance(at(150));
        check("slowing (the window would be 150 m): stays near, bar stretched over 300 m (150 m: 50)",
                "tbt 13 0 90.0 150.0 0 0 0 50 0".equals(tbt()));
        t.routeGuidance(at(171));
        check("a 21 m rise above its lowest (150): decided afresh: at 10 km/h the view starts at 150 m, so the card",
                "tbt 67 0 0.0 171.0 0 0 0 0 -1".equals(tbt()));
        t.routeGuidance(at(140));
        check("back within 150 m: near again", "tbt 13 0 90.0 140.0 0 0 0 100 0".equals(tbt()));

        kmh = Float.NaN;
        t = cp(false, h);
        t.maneuver(maneuver(0, 2, 0, 0, 90, "Oak Ave", 900));
        t.routeGuidance(at(310, 0));
        check("no speed: the card at 310 m", tbt().startsWith("tbt 67 "));
        t.routeGuidance(at(300));
        check("no speed: the fixed 300 m", tbt().startsWith("tbt 13 0 90.0 300.0 "));

        kmh = 72f;
        int[][] cases = {
            // type, side, junction, exit, icon in, near type, near dir
            { 14, 0, 0, 0, 19, 0 },     // keep right: take-the-branch right
            { 52, 0, 0, 0, 20, 0 },     // change highway left
            { 23, 0, 0, 0, 17, 0 },     // highway off-ramp right
            { 22, 0, 0, 0, 18, 0 },     // highway off-ramp left
            { 4, 1, 0, 0, 31, 90 },     // U-turn, left-hand traffic
            { 2, 1, 1, 90, 33, 90 },    // roundabout right exit, left-hand traffic: clockwise
            { 49, 0, 0, -45, 13, 315 }, // slight left
        };
        for (int[] k : cases) {
            t = cp(false, h);
            t.maneuver(maneuver(0, k[0], k[1], k[2], k[3], "R", 900));
            t.routeGuidance(at(100, 0));
            String g = tbt();
            check("no AR HUD near view: type " + k[0] + " side " + k[1] + " -> " + k[4] + " at " + k[5] + ": " + g,
                    g != null && g.startsWith("tbt " + k[4] + " 0 " + (float) k[5] + " 100.0 "));
        }
        t = cp(false, h);
        t.maneuver(maneuver(0, 3, 0, 0, 0, "R", 900));
        t.routeGuidance(at(100, 0));
        check("no AR HUD: straight keeps the card, bar off", "tbt 65 0 0.0 100.0 0 0 0 0 -1".equals(tbt()));
        t = cp(false, h);
        t.maneuver(maneuver(0, 12, 0, 0, 0, "Home", 900));
        t.routeGuidance(at(100, 0));
        check("no AR HUD: a destination as standard() (its icon)", tbt().startsWith("tbt 112 0 0.0 100.0 0 0 0 0 -1"));

        t = cp(true, h);
        t.maneuver(maneuver(0, 14, 0, 0, 0, "R", 900));
        t.routeGuidance(at(440, 0));
        check("AR HUD (or not known): upstream's: 440 m in the 457 m window, keep right is FORK_2 25 at 90, bar 90",
                "tbt 25 0 90.0 440.0 0 0 0 90 0".equals(tbt()));
        Car.unit = Car.DISTANCE_MILES;
        kmh = Float.NaN;
    }

    /** the bar's level to the car navigation's trap frame (TrapBar): on change, every 2 s while on, 0 at the end */
    static void trapBar() {
        Car.unit = Car.DISTANCE_KM;
        android.os.Handler h = new android.os.Handler();
        kmh = 72f;
        bars.clear();
        CpTurns t = cp(false, h);
        t.maneuver(maneuver(0, 2, 0, 0, 90, "Oak Ave", 900));
        t.routeGuidance(at(900, 0));
        check("far: no level sent (none was on): " + bars, bars.isEmpty());
        t.routeGuidance(at(300));
        check("near: 100: " + bars, bars.equals(java.util.Arrays.asList(100)));
        h.advance(1000);
        t.routeGuidance(at(290));
        check("same level within 2 s: not again: " + bars, bars.size() == 1);
        h.advance(1100);
        t.routeGuidance(at(285));
        check("2 s on: again: " + bars, bars.equals(java.util.Arrays.asList(100, 100)));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        check("route over: 0: " + bars, bars.get(bars.size() - 1) == 0);
        bars.clear();
        t = cp(true, h);
        t.maneuver(maneuver(0, 2, 0, 0, 90, "Oak Ave", 900));
        t.routeGuidance(at(440, 0));
        check("AR HUD: standard()'s bar (90) goes to the trap frame too: " + bars, bars.equals(java.util.Arrays.asList(90)));
        bars.clear();
        t.standardTurns = false;
        t.routeGuidance(at(100));
        check("standard turns off (the icons): 0 once, nothing after: " + bars, bars.equals(java.util.Arrays.asList(0)));
        Car.unit = Car.DISTANCE_MILES;
        kmh = Float.NaN;
    }

    /** no "0" card for a step without a distance; a new maneuver doesn't take the last one's figure */
    static void noDistance() {
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(0, 11, 0, 0, 0, "Start Rd", 0));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("0"), 12, ENUM, i(2), 13, U16, i(0)));
        check("start of route with \"0\": no turn frame", tbt() == null);
        t.maneuver(maneuver(1, 2, 0, 0, 90, "Oak Ave", 400));
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(0), 11, STR, s("0"), 13, U16, i(1)));
        check("the first turn with 0 (the start's): not shown", tbt() == null);
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(380), 11, STR, s("380")));
        check("then its own distance: shown", "tbt 67 0 0.0 380.0 0 0 0 0 0".equals(tbt()));
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(0), 11, STR, s("0")));
        check("a later 0 (at the turn): shown, it's real", "tbt 67 0 0.0 0.0 0 0 0 0 0".equals(tbt()));
        t.maneuver(maneuver(2, 1, 0, 0, -90, "Elm St", 700));
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(2)));
        String g = tbt();
        check("the list moves on with no new figure (item 11): the new turn's own 700 m, not the old 0: " + g,
                "tbt 70 0 0.0 700.0 0 0 0 0 0".equals(g));
        Car.unit = Car.DISTANCE_MILES;
    }

    /** the road line only when it changes, again every 10 s (RoadLine) */
    static void roadLine() {
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(0, 2, 0, 0, 90, "Oak Ave", 900));
        t.routeGuidance(at(900, 0));
        check("first: the road line", c.calls.contains("road [Oak Ave]"));
        c.calls.clear();
        t.routeGuidance(at(800));
        check("unchanged: not resent", !c.calls.toString().contains("road"));
        android.os.SystemClock.now += 10000;
        t.routeGuidance(at(700));
        check("10 s on: again", c.calls.contains("road [Oak Ave]"));
        Car.unit = Car.DISTANCE_MILES;
    }

    static Iap2NotiMsg laneMsg(int[]... lanes) {
        Iap2NotiMsg m = new Iap2NotiMsg();
        Iap2NotiMsg.Iap2ObjGroup[] g = new Iap2NotiMsg.Iap2ObjGroup[lanes.length / 2];
        for (int k = 0; k < g.length; k++) {
            g[k] = m.new Iap2ObjGroup();
            g[k].add(2, U16, lanes[2 * k]);
            if (lanes[2 * k + 1].length > 0) g[k].add(3, U16, lanes[2 * k + 1]);
        }
        m.getItemGroup().add(0, U16, i(1)).add(2, GROUPS, g);
        return m;
    }

    /** lanes from 25 s ahead at the car's speed, with the distance beside them (LaneWindow, updateRemainDis) */
    static void lanesWindow() {
        Car.unit = Car.DISTANCE_KM;
        android.os.Handler h = new android.os.Handler();
        kmh = 72f;
        CpTurns t = cp(true, h);
        t.standardTurns = false;   // every car, whatever the setting
        t.maneuver(maneuver(0, 1, 0, 0, -90, "Oak Ave", 900));
        t.routeGuidance(at(900, 0));
        c.calls.clear();
        t.lanes(laneMsg(i(-90), i(-90), i(0), i()));
        check("lanes 900 m out at 72 km/h: held back (25 s: 500 m): " + c.calls, c.calls.isEmpty());
        t.routeGuidance(at(500));
        String g = c.calls.toString();
        check("500 m: the lanes, with 500 beside them: " + g, g.contains("lanes f102") && g.endsWith("remain 500 0 0 0]"));
        c.calls.clear();
        t.routeGuidance(at(450));
        g = c.calls.toString();
        check("450 m: the distance beside them follows, the lanes aren't resent: " + g, g.contains("remain 450 0 0 0") && !g.contains("lanes"));
        t.maneuver(maneuver(1, 2, 0, 0, 90, "Elm St", 1500));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(1500), 11, STR, s("1.5"), 12, ENUM, i(0), 13, U16, i(1)));
        g = c.calls.toString();
        check("the next maneuver 1.5 km out (km): the strip and its distance go: " + g, g.contains("lanes f1,") && g.contains("remain 65535 15 15 0"));
        c = new Cluster();
        t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(0, 1, 0, 0, -90, "Oak Ave", 900));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 11, STR, s("0.5"), 12, ENUM, i(1), 13, U16, i(0)));
        c.calls.clear();
        t.lanes(laneMsg(i(-90), i(-90)));
        check("no meters from the phone (item 10): the lanes at once, as before: " + c.calls, c.calls.toString().contains("lanes f101"));
        check("left-hand traffic: a U-turn lane is the right-hand U-turn arrow (0x22), else the left one (5): " + laneU(1) + " " + laneU(0),
                laneU(1).endsWith("22") && laneU(0).endsWith("05"));
        Car.unit = Car.DISTANCE_MILES;
        kmh = Float.NaN;
    }

    static String laneU(int side) {
        int[][] sh = new int[1][];
        boolean[][] lit = new boolean[1][];
        Iap2NotiMsg m = new Iap2NotiMsg();
        Iap2NotiMsg.Iap2ObjGroup g = m.new Iap2ObjGroup();
        g.add(2, U16, i(180));
        CpTurns.lane(g, side, sh, lit, 0);
        return Cluster.hex(hmgapi.mods.tbt.LaneFrame.frame(sh, lit));
    }

    /** the end of guidance with standard turns: the arrival screen after arriving, then the compass */
    static void endOfGuidance() {
        Car.unit = Car.DISTANCE_KM;
        android.os.Handler h = new android.os.Handler();
        heading = 250;
        CpTurns t = cp(false, h);
        t.maneuver(maneuver(0, 12, 0, 0, 0, "Home Rd", 100));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 7, U32, i(60), 10, U32, i(60), 11, STR, s("60"), 12, ENUM, i(2), 13, U16, i(0)));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(2)));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        String g = c.calls.toString();
        check("arrived (state 2), then the route ends: the arrival screen, the navigation's compass held 9 s: " + g,
                g.contains("tbt 3 65535 0.0 0.0 -3 0 15 0 -1") && g.contains("hold 9000"));
        c.calls.clear();
        h.advance(8000);
        g = c.calls.toString();
        check("8 s on: the hold ends, the compass (heading 250: 112.5): " + g, g.contains("hold 0") && g.contains("tbt 8 0 112.5 0.0 0 0 0 0 -1"));
        h.advance(5000);
        t = cp(true, h);
        t.maneuver(maneuver(0, 2, 0, 0, 90, "Oak Ave", 900));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 7, U32, i(5000), 10, U32, i(800), 11, STR, s("800"), 12, ENUM, i(2), 13, U16, i(0)));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        g = c.calls.toString();
        check("ended 5 km out (an AR HUD car too): no arrival screen, the compass: " + g, !g.contains("tbt 3 ") && g.contains("tbt 8 0 112.5"));
        heading = -1;
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(800), 11, STR, s("800"), 13, U16, i(0)));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        g = c.calls.toString();
        check("no heading: what's shown stays, as before: " + g, !g.contains("tbt "));
        heading = 250;
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(800), 11, STR, s("800"), 13, U16, i(0)));
        t.stop();
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        h.advance(5000);
        check("DiPO's stop (the car took turn-by-turn back): no compass after: " + c.calls, !c.calls.toString().contains("tbt 8"));
        t.standardTurns = false;
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(800), 11, STR, s("800"), 13, U16, i(0)));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        h.advance(5000);
        check("standard turns off: as before: " + c.calls, !c.calls.toString().contains("tbt "));
        heading = -1;
        Car.unit = Car.DISTANCE_MILES;
    }

    /** a RouteGuidanceManeuverUpdate for component 1 with the junction's angles (item 10); exit null: no item 11 */
    static Iap2NotiMsg junction(int index, int type, Integer exit, int[] angles, String after) {
        Iap2NotiMsg m = msg(0, U16, i(1), 1, U16, i(index), 3, ENUM, i(type), 4, STR, s(after), 8, ENUM, i(0), 9, ENUM, i(0));
        if (angles != null) m.getItemGroup().add(10, U8, angles);
        if (exit != null) m.getItemGroup().add(11, U8, i(exit));
        return m;
    }

    /** setting tbt_side_streets: the iPhone's junction as the cluster's side streets */
    static void sideStreets() {
        check("roadBit: ahead within 12, right 90 bit 4, left 270 bit 11, behind none, sector edges",
                CpTurns.roadBit(0) == 1 && CpTurns.roadBit(11) == 1 && CpTurns.roadBit(-11) == 1 && CpTurns.roadBit(12) == 2
                        && CpTurns.roadBit(90) == 1 << 4 && CpTurns.roadBit(-90) == 1 << 11 && CpTurns.roadBit(270) == 1 << 11
                        && CpTurns.roadBit(180) == 0 && CpTurns.roadBit(-180) == 0 && CpTurns.roadBit(170) == 0
                        && CpTurns.roadBit(168) == 1 << 7 && CpTurns.roadBit(192) == 1 << 8 && CpTurns.roadBit(-12) == 1 << 14);
        check("a 4-way crossroad, right turn: 0x811 (ahead, right, left; Korean cars' own navigation)",
                CpTurns.sideStreets(2, 0, true, 90, i(0, 90, -90, 180)) == 0x811);
        check("a T junction, left turn: the left road and the road ahead, the exit included",
                CpTurns.sideStreets(1, 0, true, -90, i(0, -90)) == (1 | 1 << 11));
        check("slight right with a road ahead and a sharp left",
                CpTurns.sideStreets(50, 0, true, 45, i(0, 45, -135)) == (1 | 1 << 2 | 1 << 9));
        check("straight through a crossroad (exit within 22 degrees)",
                CpTurns.sideStreets(3, 0, true, 5, i(5, 90, -90)) == 0x811);
        check("no junction angles, no exit angle in this update, a roundabout: 0",
                CpTurns.sideStreets(2, 0, true, 90, null) == 0 && CpTurns.sideStreets(2, 0, true, 90, new int[0]) == 0
                        && CpTurns.sideStreets(2, 0, false, 0, i(0, 90)) == 0 && CpTurns.sideStreets(2, 1, true, 90, i(0, 90)) == 0);
        check("an exit on the wrong side, straight with a turning exit, an angle out of range, other types: 0",
                CpTurns.sideStreets(2, 0, true, -90, i(0, -90)) == 0 && CpTurns.sideStreets(1, 0, true, 0, i(0, 90)) == 0
                        && CpTurns.sideStreets(3, 0, true, 45, i(0, 45)) == 0 && CpTurns.sideStreets(2, 0, true, 90, i(0, 200)) == 0
                        && CpTurns.sideStreets(4, 0, true, 180, i(0, 180)) == 0 && CpTurns.sideStreets(23, 0, true, 30, i(0, 30)) == 0);

        // a drive: standard turns with side streets on
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.standardTurns = true;
        t.sideStreets = true;
        t.maneuver(junction(0, 2, 90, i(0, 90, -90, 180), "Main St"));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(900), 11, STR, s("900"), 12, ENUM, i(2), 13, U16, i(0)));
        expect("side streets: 900 m out it's the icon, no side streets",
                "road [Main St]", "tbt 67 0 0.0 900.0 0 0 0 0 0",
                "hud f201430000" + utf16("Main St"), "2c 0 0 900 0 0 0 0 0 0");
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(300), 11, STR, s("300")));
        expect("side streets: 300 m out, TURN 90 with the crossroad's side streets (0x811 = 2065)",
                "tbt 13 2065 90.0 300.0 0 0 0 60 0", "2c 0 0 300 0 0 0 0 0 0");
        t.maneuver(junction(0, 2, null, i(0, 90, -90, 180), "Main St"));
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(250), 11, STR, s("250")));
        expect("side streets: an update without the exit angle draws the plain turn",
                "tbt 13 0 90.0 250.0 0 0 0 50 0", "2c 0 0 250 0 0 0 0 0 0");
        t.maneuver(junction(1, 1, -90, null, "Oak Ave"));
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(200), 11, STR, s("200"), 13, U16, i(1)));
        expect("side streets: a turn without junction angles (Google Maps) draws the plain turn",
                "road [Oak Ave]", "tbt 13 0 270.0 200.0 0 0 0 40 0",
                "hud f201460000" + utf16("Oak Ave"), "2c 0 0 200 0 0 0 0 0 0");

        c = new Cluster();
        t = new CpTurns(new android.content.Context(), c, null);
        t.standardTurns = true;
        t.maneuver(junction(0, 2, 90, i(0, 90, -90, 180), "Main St"));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(300), 11, STR, s("300"), 12, ENUM, i(2), 13, U16, i(0)));
        check("side streets off (the default): standard turns send 0: " + c.calls, c.calls.contains("tbt 13 0 90.0 300.0 0 0 0 60 0"));
        check("side streets: off by default", !new CpTurns(new android.content.Context(), new Cluster(), null).sideStreets);
    }
}
