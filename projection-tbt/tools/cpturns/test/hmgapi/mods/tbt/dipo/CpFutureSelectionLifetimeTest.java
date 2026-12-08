package hmgapi.mods.tbt.dipo;

import android.content.Context;
import hmgapi.hook.Car;
import hmgapi.hook.Cluster;

import static hmgapi.mods.tbt.dipo.CpFutureTest.detail;
import static hmgapi.mods.tbt.dipo.CpFutureTest.row;
import static hmgapi.mods.tbt.dipo.CpTurnsTest.*;

/** Synthetic route callbacks at the boundary of an upcoming selection. */
final class CpFutureSelectionLifetimeTest {
    static void run() {
        int unit = Car.unit;
        boolean owner = Car.carPlayGuiding;
        Car.unit = Car.DISTANCE_KM;
        Car.carPlayGuiding = true;
        try {
            directStop();
            fragmentedResume(false);
            fragmentedResume(true);
            withdrawal();
            disconnect();
            componentTicks();
            componentHandoff();
            ownership();
        } finally {
            Car.carPlayGuiding = owner;
            Car.unit = unit;
        }
    }

    private static void directStop() {
        CpTurns turns = active();
        turns.stop();
        checkCalls("direct stop blanks both future channels",
                c.calls.contains("hud f2") && c.calls.contains("list") && noFuture());

        turns.routeGuidance(msg(0, U16, i(1), 7, U32, i(2100)));
        checkCalls("metadata before staging preserves cached Main and 2C without future output",
                current("Old head", 900) && noFuture());

        stage(turns, "Staged exit");
        checkCalls("owned fragments stay quiet after cached Main is sent", c.calls.isEmpty());
        turns.routeGuidance(msg(0, U16, i(1), 10, U32, i(875)));
        checkCalls("quantity after staging changes Main and 2C without future output",
                current("Old head", 875) && noFuture());

        turns.maneuver(detail(11, 4, STR, s("Next exit")));
        checkCalls("late details cannot revive the old selection", c.calls.isEmpty());
        turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1)));
        checkCalls("guiding state alone cannot reuse the retired list", noFuture());

        turns.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 11), 10, U32, i(800)));
        resumed("list fragment selects a new head with the staged exit", 99);
        turns.maneuver(detail(11, 11, U8, i(90)));
        checkCalls("duplicate angle after resume stays quiet", c.calls.isEmpty());
    }

    private static void fragmentedResume(boolean listFirst) {
        CpTurns turns = active();
        turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        c.calls.clear();
        stage(turns, "Next exit");

        if (listFirst) {
            turns.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 11), 10, U32, i(800)));
            checkCalls("list fragment while state is stopped is quiet on both future channels", noFuture());
            turns.routeGuidance(msg(0, U16, i(1), 7, U32, i(2400)));
            checkCalls("metadata cannot promote the waiting list", noFuture());
            turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1)));
            resumed("guiding state completes the fragmented selection", 99);
        } else {
            turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1)));
            checkCalls("state-first resume waits for a new list", noFuture());
            turns.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 11), 10, U32, i(800)));
            resumed("a fresh list completes state-first resume", 99);
        }
    }

    private static void withdrawal() {
        CpTurns turns = active();
        turns.stop();
        turns.routeGuidance(msg(0, U16, i(1), 13, U16, i()));
        c.calls.clear();
        stage(turns, "Next exit");
        turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(800)));
        checkCalls("state and quantity do not select after a list withdrawal", noFuture());
        turns.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 11), 10, U32, i(800)));
        resumed("fresh list after withdrawal keeps newly staged artwork", 99);
    }

    private static void disconnect() {
        CpTurns turns = active();
        turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        turns.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 11)));
        turns.disconnected();
        c.calls.clear();
        turns.maneuver(maneuver(20, 2, 0, 0, 90, "New head", 900));
        stage(turns, "Next exit");
        turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(800)));
        checkCalls("disconnect drops a list fragment waiting for guiding state", noFuture());
        turns.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 11), 10, U32, i(800)));
        resumed("new connection selects with its own list fragment", 99);
    }

    private static void componentTicks() {
        CpTurns turns = active();
        selectSecondComponent(turns);
        turns.stop();
        c.calls.clear();
        stage(turns, "Next exit");
        turns.routeGuidance(msg(7, U32, i(2100)));
        checkCalls("an unaddressed tick can update both cached heads without a future selection",
                current("Old head", 900) && current("Second head", 700) && noFuture());
        turns.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 11), 10, U32, i(800)));
        resumed("another component's cached Main does not retire staged artwork", 99);
    }

    private static void componentHandoff() {
        CpTurns turns = active();
        turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        c.calls.clear();
        stage(turns, "Next exit");
        selectSecondComponent(turns);
        checkCalls("the other component can establish its own live selection",
                current("Second head", 700) && c.calls.contains(row(67, "Second exit", 350)));
        turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(20, 11), 10, U32, i(800)));
        resumed("another component's live selection does not retire post-stop staging", 99);
    }

    private static void selectSecondComponent(CpTurns turns) {
        turns.maneuver(msg(0, U16, i(2), 1, U16, i(30), 3, ENUM, i(2), 4, STR, s("Second head"),
                5, U32, i(700), 8, ENUM, i(0), 9, ENUM, i(0), 11, U8, i(90)));
        turns.maneuver(msg(0, U16, i(2), 1, U16, i(31), 3, ENUM, i(2), 4, STR, s("Second exit"),
                5, U32, i(350), 8, ENUM, i(0), 9, ENUM, i(0), 11, U8, i(90)));
        turns.routeGuidance(msg(0, U16, i(2), 1, ENUM, i(1), 13, U16, i(30, 31), 10, U32, i(700)));
    }

    private static void ownership() {
        CpTurns turns = active();
        turns.stop();
        c.calls.clear();
        Car.carPlayGuiding = false;
        stage(turns, "Next exit");
        checkCalls("unowned fragments stay quiet", c.calls.isEmpty());
        Car.carPlayGuiding = true;
        turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(20, 11), 10, U32, i(800)));
        resumed("unowned angle falls back after resume", 65);
    }

    private static CpTurns active() {
        c = new Cluster();
        CpTurns turns = new CpTurns(new Context(), c, null);
        turns.maneuver(maneuver(10, 2, 0, 0, 90, "Old head", 900));
        turns.maneuver(maneuver(11, 6, 0, 0, 135, "Old exit", 560));
        turns.maneuver(maneuver(20, 2, 0, 0, 90, "New head", 900));
        turns.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, 11), 10, U32, i(900)));
        checkCalls("fixture confirms old upcoming artwork", c.calls.contains(hud(100, "Old head"))
                && c.calls.contains(row(100, "Old exit", 560)));
        return turns;
    }

    private static void stage(CpTurns turns, String name) {
        turns.maneuver(detail(11, 11, U8, i(90)));
        turns.maneuver(detail(11, 3, ENUM, i(6), 8, ENUM, i(0), 9, ENUM, i(1), 4, STR, s(name), 5, U32, i(400)));
    }

    private static boolean current(String name, int meters) {
        return c.calls.contains("road [" + name + "]")
                && c.calls.contains("tbt 67 0 0.0 " + meters + ".0 0 0 0 0 0")
                && c.calls.contains("2c 0 0 " + meters + " 0 0 0 0 0 0");
    }

    private static boolean noFuture() {
        for (String call : c.calls) {
            if (call.startsWith("hud f202") || call.startsWith("list {")) return false;
        }
        return true;
    }

    private static void resumed(String label, int icon) {
        checkCalls(label, current("New head", 800) && c.calls.contains(hud(icon, "New head"))
                && c.calls.contains(row(icon, "Next exit", 400)));
    }

    private static String hud(int icon, String head) {
        return "hud f20243" + String.format("%02x", icon) + "00" + utf16(head);
    }

    private static void checkCalls(String label, boolean ok) {
        check("selection lifetime: " + label + (ok ? "" : " " + c.calls), ok);
        c.calls.clear();
    }
}
