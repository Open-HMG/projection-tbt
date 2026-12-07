package hmgapi.mods.tbt.dipo;

import hmgapi.hook.Car;
import hmgapi.hook.Cluster;

import static hmgapi.mods.tbt.dipo.CpTurnsTest.*;

/** Synthetic sequence for the independently updated CarPlay upcoming displays. */
final class CpFutureTest {
    static void run() {
        int unit = Car.unit;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(10, 2, 0, 0, 90, "Head", 900));
        t.maneuver(maneuver(99, 2, 0, 0, 90, "Unlisted", 100));
        expect("future list: envelopes before selection only stage observations");
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 10, U32, i(80), 13, U16, i(10, 11, 12)));
        expect("future list: current can render before either successor arrives",
                "road [Head]", "tbt 67 0 0.0 80.0 0 0 0 0 0", "hud f201430000" + utf16("Head"), "2c 0 0 80 0 0 0 0 0 0");

        t.maneuver(maneuver(12, 2, 0, 0, 90, "Far", 450));
        expect("future list: a sparse late turn supplies a typed row without taking the first HUD slot",
                "list {1 67 0 [Far] [] 450.0 0}");
        t.maneuver(msg(0, U16, i(1), 1, U16, i(10), 4, STR, s("Pending head label")));
        expect("future list: a current detail update still waits for the normal route refresh");
        t.maneuver(msg(0, U16, i(1), 1, U16, i(11), 3, ENUM, i(1), 4, STR, s("Near")));
        expect("future list: a preview needs no future interval and retains the HUD's current label",
                "hud f202434600" + utf16("Head"));
        t.maneuver(msg(0, U16, i(1), 1, U16, i(11), 5, U32, i(450)));
        expect("future list: each future keeps its own interval, including equal numbers",
                "list {1 70 0 [Near] [] 450.0 0} {2 67 0 [Far] [] 450.0 0}");
        t.maneuver(msg(0, U16, i(1), 1, U16, i(11), 5, U32, i(450)));
        expect("future list: unchanged late details do not resend any channel");
        t.maneuver(maneuver(99, 1, 0, 0, -90, "Unlisted", 80));
        t.maneuver(msg(0, U16, i(7), 1, U16, i(11), 5, U32, i(100)));
        expect("future list: unselected index and another component cannot update the display");
        t.maneuver(msg(1, U16, i(11), 5, U32, i(100)));
        t.maneuver(msg(0, U16, i(1), 1, U16, i(11), 1, U16, i(11), 5, U32, i(200)));
        expect("future list: omitted component and duplicate index do not independently trigger publication");

        t.maneuver(msg(0, U16, i(1), 1, U16, i(11), 3, ENUM, i(2)));
        expect("future list: replacement changes the HUD icon but cannot borrow the old step's interval",
                "hud f202434300" + utf16("Head"), "list {1 67 0 [Far] [] 450.0 0}");
        t.maneuver(msg(0, U16, i(1), 1, U16, i(11), 5, U32, i(65)));
        expect("future list: replacement can publish after its interval arrives",
                "list {1 67 0 [] [] 65.0 0} {2 67 0 [Far] [] 450.0 0}");

        t.routeGuidance(msg(0, U16, i(1), 13, U16, i()));
        expect("future list: an explicit empty selection retires future output on both displays",
                "hud f201430000" + utf16("Head"), "list");
        t.maneuver(maneuver(11, 1, 0, 0, -90, "Removed", 350));
        expect("future list: late packet cannot restore a withdrawn selection");
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(75), 13, U16, i(10, 11, 12)));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(73)));
        check("future list: omitted selection keeps the previously selected successors",
                c.calls.contains("list {1 70 0 [Removed] [] 350.0 0} {2 67 0 [Far] [] 450.0 0}"));
        c.calls.clear();

        Car.carPlayGuiding = false;
        t.maneuver(maneuver(11, 2, 0, 0, 90, "Late", 10));
        expect("future list: a late detail cannot replace stock or Android Auto guidance");
        t.stop();
        expect("future list: DiPO stop after ownership changes skips a late typed blank",
                "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");
        Car.carPlayGuiding = true;
        t.maneuver(maneuver(11, 2, 0, 0, 90, "Late", 15));
        expect("future list: stopped selection cannot resume on a future packet");
        Car.unit = unit;
    }
}
