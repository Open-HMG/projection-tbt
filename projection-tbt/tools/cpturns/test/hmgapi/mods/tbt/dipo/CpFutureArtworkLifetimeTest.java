package hmgapi.mods.tbt.dipo;

import hmgapi.hook.Car;
import hmgapi.hook.Cluster;

import static hmgapi.mods.tbt.dipo.CpFutureTest.detail;
import static hmgapi.mods.tbt.dipo.CpFutureTest.hud;
import static hmgapi.mods.tbt.dipo.CpFutureTest.row;
import static hmgapi.mods.tbt.dipo.CpTurnsTest.*;

/** Synthetic guidance callbacks for the lifetime of upcoming artwork at a reused index. */
final class CpFutureArtworkLifetimeTest {
    private enum Arrival { ANGLE_FIRST, TYPE_FIRST, WITHOUT_ANGLE }

    static void run() {
        int unit = Car.unit;
        boolean owner = Car.carPlayGuiding;
        Car.unit = Car.DISTANCE_KM;
        Car.carPlayGuiding = true;
        try {
            postStop("reused index, new type and junction", 2, 0, 0, 11, Arrival.ANGLE_FIRST);
            postStop("reused index, new type only", 2, 0, 1, 11, Arrival.ANGLE_FIRST);
            postStop("reused index, new junction only", 6, 0, 0, 11, Arrival.ANGLE_FIRST);
            postStop("reused index, new traffic side only", 6, 1, 1, 11, Arrival.ANGLE_FIRST);
            postStop("reused index, unchanged interpretation", 6, 0, 1, 11, Arrival.ANGLE_FIRST);
            postStop("reused index, interpretation first", 2, 0, 0, 11, Arrival.TYPE_FIRST);
            postStop("unused index, angle first", 2, 0, 0, 21, Arrival.ANGLE_FIRST);
            postStop("reused index, no fresh angle", 6, 0, 1, 11, Arrival.WITHOUT_ANGLE);
            splitInterpretation();
            resumedRoute();
            liveDefaultInterpretation();
            ambiguousAddressing();
            withdrawal();
            disconnect();
        } finally {
            Car.carPlayGuiding = owner;
            Car.unit = unit;
        }
    }

    private static void postStop(String label, int oldType, int oldSide, int oldJunction,
                                 int future, Arrival order) {
        CpTurns t = active(oldType, oldSide, oldJunction);
        if (order == Arrival.WITHOUT_ANGLE) artwork("old roundabout shows its confirmed angle", 99, "Old");
        stop(t);
        if (order == Arrival.ANGLE_FIRST) t.maneuver(detail(future, 11, U8, i(90)));
        successor(t, future);
        if (order == Arrival.TYPE_FIRST) t.maneuver(detail(future, 11, U8, i(90)));
        expect("artwork lifetime: stopped fragments stay quiet (" + label + ")");
        resume(t, future);
        artwork(label, order == Arrival.WITHOUT_ANGLE ? 65 : 99, "New");
        if (order == Arrival.WITHOUT_ANGLE) {
            t.maneuver(detail(future, 11, U8, i(90)));
            expect("artwork lifetime: retransmission after fallback refreshes both channels",
                    hud(99), row(99, "New", 400));
        }
    }

    private static void splitInterpretation() {
        CpTurns t = active(2, 1, 0);
        stop(t);
        t.maneuver(detail(11, 11, U8, i(90)));
        t.maneuver(detail(11, 3, ENUM, i(6)));
        t.maneuver(detail(11, 9, ENUM, i(1)));
        t.maneuver(detail(11, 8, ENUM, i(0)));
        t.maneuver(detail(11, 4, STR, s("New"), 5, U32, i(400)));
        expect("artwork lifetime: separately staged type, junction, side and interval stay quiet");
        resume(t, 11);
        artwork("new interpretation can complete field by field after its angle", 99, "New");

        t.maneuver(detail(11, 11, U8, i(-90)));
        expect("artwork lifetime: an explicitly sent angle refreshes the live interpretation",
                hud(105), row(105, "New", 400));
        t.maneuver(detail(11, 9, ENUM, i(0)));
        expect("artwork lifetime: a later change to the live junction retires artwork",
                hud(65), row(65, "New", 400));
        t.maneuver(detail(11, 8, ENUM, i(1), 11, U8, i(-90)));
        expect("artwork lifetime: a live side change can carry its own artwork",
                hud(201), row(201, "New", 400));
    }

    private static void resumedRoute() {
        CpTurns t = active(6, 0, 1);
        stop(t);
        t.maneuver(detail(11, 11, U8, i(90)));
        t.routeGuidance(msg(0, U16, i(1), 7, U32, i(2000)));
        c.calls.clear();
        successor(t, 11);
        t.maneuver(maneuver(20, 2, 0, 0, 90, "Next head", 900));
        expect("artwork lifetime: a stopped measurement tick does not permit publication");
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(20, 11), 10, U32, i(800)));
        check("artwork lifetime: a new head keeps fresh successor artwork staged across a stopped tick",
                c.calls.contains("hud f202436300" + utf16("Next head"))
                        && c.calls.contains(row(99, "New", 400)));
        c.calls.clear();
    }

    private static void liveDefaultInterpretation() {
        CpTurns t = active(2, 0, 0);
        stop(t);
        t.maneuver(detail(21, 3, ENUM, i(6), 11, U8, i(90), 4, STR, s("New"), 5, U32, i(400)));
        resume(t, 21);
        artwork("published roundabout can use artwork with its default traffic side", 99, "New");
        t.maneuver(detail(21, 8, ENUM, i(1)));
        expect("artwork lifetime: changing a published default traffic side retires its old angle",
                hud(65), row(65, "New", 400));
    }

    private static void ambiguousAddressing() {
        CpTurns t = active(6, 0, 1);
        stop(t);
        t.maneuver(msg(1, U16, i(11), 11, U8, i(90)));
        t.maneuver(msg(0, U16, i(1), 1, U16, i(11), 1, U16, i(11), 11, U8, i(90)));
        successor(t, 11);
        expect("artwork lifetime: ambiguously addressed angles do not publish during stop");
        resume(t, 11);
        artwork("the new selection has no qualifying angle after ambiguous packets", 65, "New");
    }

    private static void withdrawal() {
        CpTurns t = active(2, 0, 0);
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i()));
        c.calls.clear();
        t.maneuver(detail(11, 11, U8, i(90)));
        successor(t, 11);
        expect("artwork lifetime: withdrawn selection stays quiet while fragments stage");
        resume(t, 11);
        artwork("the new interpretation keeps its fresh angle after explicit withdrawal", 99, "New");
    }

    private static void disconnect() {
        CpTurns t = active(6, 0, 1);
        t.disconnected();
        c.calls.clear();
        t.maneuver(maneuver(10, 2, 0, 0, 90, "Head", 900));
        successor(t, 11);
        expect("artwork lifetime: disconnect requires a fresh selection");
        resume(t, 11);
        artwork("the same indices after reconnect cannot revive the old angle", 65, "New");
    }

    private static CpTurns active(int type, int side, int junction) {
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(10, 2, 0, 0, 90, "Head", 900));
        t.maneuver(maneuver(11, type, side, junction, 90, "Old", 400));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, 11)));
        return t;
    }

    private static void stop(CpTurns t) {
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(0)));
        c.calls.clear();
    }

    private static void resume(CpTurns t, int future) {
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, future), 10, U32, i(800)));
    }

    private static void successor(CpTurns t, int future) {
        t.maneuver(detail(future, 3, ENUM, i(6), 8, ENUM, i(0), 9, ENUM, i(1),
                4, STR, s("New"), 5, U32, i(400)));
    }

    private static void artwork(String label, int icon, String road) {
        check("artwork lifetime: " + label + " uses " + icon + " on both channels",
                c.calls.contains(hud(icon)) && c.calls.contains(row(icon, road, 400)));
        c.calls.clear();
    }
}
