package hmgapi.mods.tbt.dipo;

import com.tcc.iap2.Iap2NotiMsg;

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

        currentCorrection();
        roundaboutDeltas();
        artworkRetirement();
        routeReplacement();
        Car.unit = unit;
    }

    static void currentCorrection() {
        CpTurns t = fixture();
        t.maneuver(detail(10, 3, ENUM, i(1)));
        expect("selected head: corrected type waits for a route tick");
        t.routeGuidance(msg(0, U16, i(1)));
        expect("selected head: corrected type keeps the 900 m startup measurement",
                "road [Head]", "tbt 70 0 0.0 900.0 0 0 0 0 0", "hud f201460000" + utf16("Head"),
                "2c 0 0 900 0 0 0 0 0 0");

        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(700)));
        c.calls.clear();
        t.maneuver(detail(10, 3, ENUM, i(2)));
        t.routeGuidance(msg(0, U16, i(1)));
        expect("selected head: corrected type uses available route metres ahead of startup distance",
                "road [Head]", "tbt 67 0 0.0 700.0 0 0 0 0 0", "hud f201430000" + utf16("Head"),
                "2c 0 0 700 0 0 0 0 0 0");
        t.maneuver(detail(10, 3, ENUM, i(1)));
        t.routeGuidance(msg(0, U16, i(1), 10, U32, i(600), 11, STR, s("0.5"), 12, ENUM, i(0)));
        check("selected head: a fresh formatted display tuple takes precedence",
                c.calls.contains("tbt 70 0 0.0 0.5 0 0 1 0 0"));
        c.calls.clear();
    }

    static void roundaboutDeltas() {
        CpTurns t = fixture();
        t.maneuver(maneuver(11, 6, 0, 1, 90, "Ring", 300));
        expect("future artwork: a confirmed roundabout supplies both displays", hud(99), row(99, "Ring", 300));

        t.maneuver(detail(11, 5, U32, i(350)));
        expect("future artwork: interval-only updates the typed distance while retaining the icon",
                row(99, "Ring", 350));
        CpTurns.Maneuver ring = t.maneuvers.get(1).get(11);
        check("future artwork: the packet-local exit still resets on a distance-only fragment",
                !ring.exitSent && ring.exit == 0);

        t.maneuver(detail(11, 4, STR, s("Renamed ring")));
        expect("future artwork: text-only updates the typed road while retaining the icon",
                row(99, "Renamed ring", 350));
        t.maneuver(detail(11, 4, STR, s("Renamed ring")));
        expect("future artwork: repeating a text-only fragment does not resend any channel");
        t.routeGuidance(msg(0, U16, i(1)));
        check("future artwork: the next regular route tick keeps the retained icon",
                c.calls.contains(row(99, "Renamed ring", 350)) && !c.calls.contains(hud(65)));
        c.calls.clear();

        t.maneuver(detail(11, 11, U8, i(-90)));
        expect("future artwork: an angle-bearing update replaces the icon in both displays",
                hud(105), row(105, "Renamed ring", 350));
        t.maneuver(detail(11, 11, U8, i(0)));
        expect("future artwork: #10 draws a straight-on roundabout for explicit zero",
                hud(96), row(96, "Renamed ring", 350));
        check("future artwork: explicit zero is recorded as present", ring.exitSent && ring.exit == 0);
        t.maneuver(detail(11, 5, U32, i(375)));
        expect("future artwork: a fragment with no angle keeps the confirmed #10 straight-on roundabout",
                row(96, "Renamed ring", 375));
        check("future artwork: omission remains observable in the packet", !ring.exitSent);

        t.maneuver(detail(11, 3, ENUM, i(7)));
        expect("future artwork: a changed type cannot reuse the old angle, interval or label", hud(65), "list");
        t.maneuver(detail(11, 5, U32, i(80)));
        expect("future artwork: the replacement starts with fresh distance and no angle", row(65, "", 80));

        t = fixture();
        t.maneuver(detail(11, 3, ENUM, i(6), 9, ENUM, i(1), 11, U8, i(90), 4, STR, s("Ring")));
        expect("future artwork: quantityless preview uses the observed angle", hud(99));
        t.maneuver(detail(11, 5, U32, i(300)));
        expect("future artwork: the first interval adds the typed row without demoting the preview",
                row(99, "Ring", 300));
    }

    static void artworkRetirement() {
        CpTurns t = fixture();
        t.maneuver(maneuver(11, 6, 0, 1, 90, "Ring", 300));
        c.calls.clear();

        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(10, 12)));
        check("future artwork: a changed selection removes the previous successor",
                c.calls.contains("hud f201430000" + utf16("Head")) && c.calls.contains("list"));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(10, 11)));
        check("future artwork: a reselected index cannot borrow the retired angle",
                c.calls.contains(hud(65)) && c.calls.contains(row(65, "Ring", 300)));
        c.calls.clear();

        t.maneuver(detail(11, 11, U8, i(90)));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i()));
        t.maneuver(detail(11, 4, STR, s("While withdrawn")));
        expect("future artwork: withdrawal removes both future outputs without late revival",
                "hud f201430000" + utf16("Head"), "list");
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(10, 11)));
        check("future artwork: a fresh selection after withdrawal has no prior angle",
                c.calls.contains(hud(65)) && c.calls.contains(row(65, "While withdrawn", 300)));
        c.calls.clear();

        t.maneuver(detail(11, 11, U8, i(90)));
        c.calls.clear();
        Car.carPlayGuiding = false;
        t.maneuver(detail(11, 11, U8, i(-90)));
        expect("future artwork: a packet under a different owner sends no late callback");
        Car.carPlayGuiding = true;
        t.maneuver(detail(11, 4, STR, s("After handover")));
        expect("future artwork: handover cannot reuse artwork from either prior owner",
                hud(65), row(65, "After handover", 300));

        t.maneuver(detail(11, 11, U8, i(90)));
        c.calls.clear();
        t.stop();
        c.calls.clear();
        t.maneuver(detail(11, 5, U32, i(325)));
        expect("future artwork: late interval alone leaves a stopped listener quiet");
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, 11)));
        check("future artwork: restarting a stopped route cannot reuse its old angle",
                c.calls.contains(hud(65)) && c.calls.contains(row(65, "After handover", 325)));
        c.calls.clear();

        t.maneuver(detail(11, 11, U8, i(90)));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 19, STR, s("Other source")));
        c.calls.clear();
        t.maneuver(detail(11, 4, STR, s("New source")));
        expect("future artwork: old source state is retired before a new selection");
        t.maneuver(maneuver(10, 2, 0, 0, 90, "Head", 900));
        t.maneuver(detail(11, 3, ENUM, i(6), 5, U32, i(200)));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, 11)));
        check("future artwork: the new source's unobserved angle falls back on both displays",
                c.calls.contains(hud(65)) && c.calls.contains(row(65, "New source", 200)));
        c.calls.clear();
    }

    static void routeReplacement() {
        CpTurns t = fixture();
        t.maneuver(maneuver(11, 2, 0, 0, 90, "Second", 240));
        t.maneuver(maneuver(12, 6, 0, 1, 90, "Ring", 300));
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(10, 11, 12)));
        c.calls.clear();
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(11, 12)));
        check("future artwork: advancing along the same selection preserves the remaining successor",
                c.calls.contains("hud f202436300" + utf16("Second"))
                        && c.calls.contains(row(99, "Ring", 300)));
        c.calls.clear();

        t.maneuver(maneuver(20, 2, 0, 0, 90, "Head", 200));
        t.routeGuidance(msg(0, U16, i(1), 13, U16, i(20, 12)));
        check("future artwork: a new route head cannot borrow an old route's angle at a reused index",
                c.calls.contains(hud(65)) && c.calls.contains(row(65, "Ring", 300)));
        c.calls.clear();
    }

    static CpTurns fixture() {
        c = new Cluster();
        CpTurns t = new CpTurns(new android.content.Context(), c, null);
        t.maneuver(maneuver(10, 2, 0, 0, 90, "Head", 900));
        t.routeGuidance(msg(0, U16, i(1), 1, ENUM, i(1), 13, U16, i(10, 11), 19, STR, s("Source")));
        c.calls.clear();
        return t;
    }

    static Iap2NotiMsg detail(int index, Object... items) {
        Object[] fields = new Object[6 + items.length];
        System.arraycopy(new Object[] {0, U16, i(1), 1, U16, i(index)}, 0, fields, 0, 6);
        System.arraycopy(items, 0, fields, 6, items.length);
        return msg(fields);
    }

    static String hud(int icon) {
        return String.format("hud f20243%02x00", icon) + utf16("Head");
    }

    static String row(int icon, String road, int metres) {
        return "list {1 " + icon + " 0 [" + road + "] [] " + metres + ".0 0}";
    }
}
