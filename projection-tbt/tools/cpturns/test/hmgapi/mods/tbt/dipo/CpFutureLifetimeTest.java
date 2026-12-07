package hmgapi.mods.tbt.dipo;

import hmgapi.hook.Car;
import hmgapi.hook.Cluster;

import static hmgapi.mods.tbt.dipo.CpFutureTest.detail;
import static hmgapi.mods.tbt.dipo.CpFutureTest.row;
import static hmgapi.mods.tbt.dipo.CpTurnsTest.*;

/** Callback checks for promotion, rerouting and component handoff. */
final class CpFutureLifetimeTest {
    static void run() {
        int unit = Car.unit;
        boolean owner = Car.carPlayGuiding;
        Car.unit = Car.DISTANCE_KM;
        Car.carPlayGuiding = true;
        promotion();
        reroute();
        previousHeadRetires();
        handoff();
        Car.carPlayGuiding = owner;
        Car.unit = unit;
    }

    private static void promotion() {
        CpTurns t = replacedFuture();
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(11)));
        check("future lifetime: a future type replacement cannot publish Main or 2C at promotion without a current quantity",
                !called("tbt ") && !called("2c "));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(95)));
        check("future lifetime: a fresh route measurement after promotion publishes 95 m",
                mainMeters(70, 95));

        t = replacedFuture();
        t.maneuver(detail(11, 5, U32, i(125)));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(11)));
        check("future lifetime: a fresh interval for the replacement is available after promotion",
                mainMeters(70, 125));

        t = replacedFuture();
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(11), 10, U32, i(95),
                11, STR, s("0.2"), 12, ENUM, i(0)));
        check("future lifetime: a fresh phone display tuple takes precedence at promotion",
                called("tbt 70 0 0.0 0.2 0 0 1 ") && called("2c 1 2 0 "));
        c.calls.clear();
    }

    private static CpTurns replacedFuture() {
        CpTurns t = listener();
        t.maneuver(maneuver(10, 2, 0, 0, 90, "Head", 900));
        t.maneuver(maneuver(11, 2, 0, 0, 90, "Old", 300));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, 11)));
        t.maneuver(detail(11, 3, ENUM, i(1)));
        c.calls.clear();
        return t;
    }

    private static void reroute() {
        CpTurns t = listener();
        t.maneuver(maneuver(10, 2, 0, 0, 90, "Head", 900));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, 11)));
        c.calls.clear();
        t.maneuver(maneuver(20, 2, 0, 0, 90, "New head", 800));
        t.maneuver(maneuver(21, 6, 0, 1, 90, "New ring", 400));
        check("future lifetime: staging unselected indices does not publish", c.calls.isEmpty());
        c.calls.clear();

        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 21)));
        check("future lifetime: reroute uses the staged +90 degree artwork and 400 m interval",
                artwork(99, "New head", "New ring", 400));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(725)));
        check("future lifetime: a reroute tick retains the staged artwork and updates the head distance",
                mainMeters(67, 725) && c.calls.contains(row(99, "New ring", 400)) && !called("hud "));
        c.calls.clear();
        t.maneuver(detail(21, 4, STR, s("New ring renamed")));
        check("future lifetime: a text fragment only updates the row label and keeps the staged artwork",
                c.calls.size() == 1 && c.calls.contains(row(99, "New ring renamed", 400)));
        c.calls.clear();
    }

    private static void handoff() {
        CpTurns t = clearedComponent();
        t.maneuver(msg(0, U16, i(2), 1, U16, i(20), 3, ENUM, i(2),
                4, STR, s("Other component"), 5, U32, i(800)));
        t.routeGuidance(msg(0, U16, i(2), 1, ENUM, i(1), 13, U16, i(20)));
        check("future lifetime: the second component publishes its own turn", mainMeters(67, 800));
        c.calls.clear();

        recoverComponent(t);
        check("future lifetime: actual handoff after Main clears retires both old upcoming icons",
                artwork(65, "Head", "Ring after returning", 300));
        c.calls.clear();
        t.maneuver(detail(11, 11, U8, i(-90)));
        check("future lifetime: a fresh angle after return restores both upcoming icons",
                artwork(105, "Head", "Ring after returning", 300));
        c.calls.clear();

        t = clearedComponent();
        recoverComponent(t);
        check("future lifetime: recovery on the same component keeps its confirmed upcoming artwork",
                artwork(99, "Head", "Ring after returning", 300));
        c.calls.clear();
    }

    private static void previousHeadRetires() {
        CpTurns t = listener();
        t.maneuver(maneuver(10, 6, 0, 1, 90, "Old head", 900));
        t.maneuver(maneuver(11, 2, 0, 0, 90, "Second", 300));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, 11)));
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(11)));
        t.maneuver(maneuver(20, 2, 0, 0, 90, "New head", 800));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 10)));
        check("future lifetime: an old head retired during progression cannot lend artwork to a reroute",
                artwork(65, "New head", "Old head", 900));
        c.calls.clear();
    }

    private static CpTurns clearedComponent() {
        CpTurns t = listener();
        t.maneuver(maneuver(10, 2, 0, 0, 90, "Head", 900));
        t.maneuver(maneuver(11, 6, 0, 1, 90, "Old ring", 300));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, 11)));
        c.calls.clear();
        t.maneuver(detail(10, 3, ENUM, i(255)));
        t.routeGuidance(msg(0, U16, i(1)));
        check("future lifetime: an unsupported current type clears Main", called("tbt 0 0 0.0 0.0 -1 "));
        c.calls.clear();
        return t;
    }

    private static void recoverComponent(CpTurns t) {
        t.maneuver(detail(11, 4, STR, s("Ring after returning")));
        t.maneuver(detail(10, 3, ENUM, i(2), 5, U32, i(860)));
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(10, 11)));
    }

    private static CpTurns listener() {
        c = new Cluster();
        return new CpTurns(new android.content.Context(), c, null);
    }

    private static boolean artwork(int icon, String head, String road, int metres) {
        return c.calls.contains(String.format("hud f20243%02x00", icon) + utf16(head))
                && c.calls.contains(row(icon, road, metres));
    }

    private static boolean mainMeters(int icon, int metres) {
        return called("tbt " + icon + " 0 0.0 " + metres + ".0 ") && called("2c 0 0 " + metres + " ");
    }

    private static boolean called(String prefix) {
        return c.calls.stream().anyMatch(call -> call.startsWith(prefix));
    }
}
