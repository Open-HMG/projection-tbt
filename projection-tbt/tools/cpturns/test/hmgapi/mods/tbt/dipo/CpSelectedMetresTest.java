package hmgapi.mods.tbt.dipo;

import hmgapi.hook.Car;
import hmgapi.hook.Cluster;

import static hmgapi.mods.tbt.dipo.CpTurnsTest.*;

/** Synthetic sequence for complete metric-only updates and partial phone display tuples. */
final class CpSelectedMetresTest {
    static void run() {
        int unit = Car.unit;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(87), 13, U16, i(10)));
        expect("selected metres: no icon before the head's details arrive");
        t.maneuver(maneuver(10, 2, 0, 0, 90, "Head", 900));
        expect("selected metres: late head uses the selected route's own 87 m",
                "road [Head]", "tbt 67 0 0.0 87.0 0 0 0 0 0", "hud f201430000" + utf16("Head"), "2c 0 0 87 0 0 0 0 0 0");

        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(600), 11, STR, s("0.6"), 12, ENUM, i(0), 13, U16, i(10)));
        expect("selected metres: a phone display tuple in the same packet takes precedence",
                "road [Head]", "tbt 67 0 0.0 0.6 0 0 1 0 0", "2c 1 6 0 0 0 0 0 0 0");
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(73)));
        check("selected metres: an unselected distance fragment keeps the phone's display tuple",
                c.calls.contains("tbt 67 0 0.0 0.6 0 0 1 0 0"));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1, 7), 1, ENUM, i(1), 10, U32, i(74), 13, U16, i(10)));
        check("selected metres: a shared-component packet cannot replace the phone's formatted value",
                c.calls.contains("tbt 67 0 0.0 0.6 0 0 1 0 0"));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(90), 10, U32, i(2), 13, U16, i(10)));
        check("selected metres: a duplicate distance cannot overwrite the prior raw or formatted distance",
                t.updates.get(1).distNext == 74 && c.calls.contains("tbt 67 0 0.0 0.6 0 0 1 0 0"));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(-1), 13, U16, i(10)));
        check("selected metres: an invalid negative value cannot replace the prior distance",
                t.updates.get(1).distNext == 74 && c.calls.contains("tbt 67 0 0.0 0.6 0 0 1 0 0"));
        c.calls.clear();

        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(72), 13, U16, i(10)));
        expect("selected metres: a fresh explicit observation replaces the cached text on both displays",
                "road [Head]", "tbt 67 0 0.0 72.0 0 0 0 0 0", "2c 0 0 72 0 0 0 0 0 0");
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(0), 13, U16, i(10)));
        expect("selected metres: an explicit zero remains a known current distance",
                "road [Head]", "tbt 67 0 0.0 0.0 0 0 0 0 0", "2c 0 0 0 0 0 0 0 0 0");
        Car.unit = unit;
    }
}
