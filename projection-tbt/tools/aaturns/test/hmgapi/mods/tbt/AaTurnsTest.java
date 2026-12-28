package hmgapi.mods.tbt;

import android.os.Handler;

import java.util.List;

import hmgapi.hook.Car;
import hmgapi.hook.Cluster;

/**
 * Host test of AaTurns: a drive through the AA library's callbacks, checking every
 * cluster call against what the turn-by-turn build's GpmNaviTBTManager sends for the
 * same input (worked out from its code).
 */
public final class AaTurnsTest {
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

    static String utf16(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) b.append(String.format("%02x%02x", ch & 0xff, ch >> 8));
        String r = b.toString();
        while (r.endsWith("00")) r = r.substring(0, r.length() - 2);
        return r;
    }

    public static void main(String[] a) {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        Car.unit = Car.DISTANCE_MILES;
        c = new Cluster();
        Handler h = new Handler();
        AaTurns t = new AaTurns(new android.content.Context(), c, h);
        final int RIGHT = 2, LEFT = 1, TURN = 4, MILES = 4, MILES_P1 = 5, METERS = 1, FEET = 6;

        // Android Auto connects while the car's own navigation guides (Creta Electric, 8 Dec
        // 2026): its first status, "not navigating", must leave the car's turn and destination
        AaTurns idle = new AaTurns(new android.content.Context(), c, h);
        idle.status(2);
        idle.status(2);
        expect("not navigating, nothing of a route sent yet: the cluster left as it is");
        idle.nextTurnDistance(200, 20, 200, METERS);
        idle.status(2);
        check("a distance came first: cleared as before", c.calls.contains("tbt 0 0 0.0 0.0 -1 0 0 0 -1"));
        c.calls.clear();
        idle.status(2);
        expect("not navigating again after that blank: nothing more");

        t.nextTurn("Main St", RIGHT, TURN, -1, 0);
        expect("no route yet: road name only", "road [Main St]");
        t.status(1);
        expect("guidance active: the turn that came before it goes out, with no distance yet (not 0)",
                "tbt 67 65535 90.0 -1.0 0 0 0 254 -2", "hud f201430000" + utf16("Main St"));
        t.nextTurn("Main St", RIGHT, TURN, -1, 0);
        expect("the same right turn again: turn; road line and HUD list not resent", "tbt 67 65535 90.0 -1.0 0 0 0 254 -2");
        t.nextTurnDistance(320, 30, 200, MILES_P1);
        expect("0.2 mi: HUD list unchanged, not resent", "tbt 67 65535 90.0 0.2 0 0 2 32 0", "2c 2 2 0 0 0 0 0 0 0");
        t.nextTurnDistance(100, 10, 100, METERS);
        expect("100 m with miles set: feet", "tbt 67 65535 90.0 328.1 0 0 3 32 0", "2c 3 0 328 0 0 0 0 0 0");
        Car.unit = Car.DISTANCE_KM;
        t.nextTurnDistance(1500, 60, 932, MILES);
        expect("0.9 mi with km set: 1.5 km", "tbt 67 65535 90.0 1.5 0 0 1 32 0", "2c 1 5 1 0 0 0 0 0 0");
        Car.unit = Car.DISTANCE_MILES;

        String lanes = "02" + "01aabbcc" + "02000000";
        t.nextTurn(lanes, 0, 34, 0, 0);
        expect("lanes, the car's own format off: the library's frame at once, as before (count, a free byte, lane types; arrows from byte 19)",
                "lanes f102000102" + "0000000000000000000000000000" + "aabbcc");
        t.nextTurn(lanes, 0, 34, 0, 0);
        expect("same lanes: not resent");
        t.nextTurn("02zz", 0, 34, 0, 0);
        expect("bad lane string: nothing sent");

        t.nextTurn("Oak Ave", LEFT, 64, 270, TURN | 255 << 8);
        t.nextTurnDistance(800, 0, 500, MILES | 0x200);
        t.nextTurnDistance(90, 9, 295000, FEET);
        expect("distance between the turns ahead and their end: HUD list gets the next turn",
                "tbt 67 65535 90.0 295.0 0 0 3 32 0", "hud f202434600" + utf16("Main St"), "2c 3 0 295 0 0 0 0 0 0");
        t.nextTurn(null, 0, 67, 0, 1);
        expect("end of the turns ahead: the cluster's list", "list {1 70 270 [Oak Ave] [] " + (800 / 1609f) + " 2}");
        t.nextTurnDistance(80, 8, 262000, FEET);
        expect("next distance: HUD list already has it, not resent", "tbt 67 65535 90.0 262.0 0 0 3 32 0", "2c 3 0 262 0 0 0 0 0 0");

        t.nextTurnDistance(16093, 1800000000, 0, 0x100 | MILES_P1 | 0x800 | 1 << 12);
        expect("trip: 10.0 mi, arrival 8:00, point 1", "sub 10.0 0 2 8 0 1 1 0.0 -1 1");
        check("unit check scheduled", h.delayed != null);
        h.delayed.run();
        expect("tick, nothing changed: nothing sent");
        Car.unit = Car.DISTANCE_KM;
        h.delayed.run();
        expect("owner switched to km: resent", "sub 16.0 0 1 8 0 1 1 0.0 -1 1");
        Car.unit = Car.DISTANCE_MILES;

        t.status(2);
        expect("guidance ends: everything cleared", "dest 0 []", "tbt 0 0 0.0 0.0 -1 0 0 0 -1",
                "sub 0.0 -1 0 0 0 0 0 0.0 -1 0", "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");
        check("unit check stopped", h.delayed == null);
        t.status(2);
        expect("not navigating again: the blank isn't sent twice");

        t.status(1);
        t.nextTurn("Home", 0, 32, 0, 2);
        expect("destination name", "dest 0 [Home]");
        t.nextTurn("Home", 0, 32, 0, 3);
        expect("same destination: not resent");
        check("destination point kept", t.estPoint == 3);

        // issue #70: Android Auto's destination maneuver is the last turn, not the arrival
        final int DESTINATION = 19;
        AaTurns ds = new AaTurns(new android.content.Context(), c, new Handler());
        ds.status(1);
        ds.nextTurn("Pine St", RIGHT, TURN, -1, 0);
        ds.nextTurnDistance(9, 1, 29529, FEET);
        c.calls.clear();
        ds.nextTurn("Home", RIGHT, DESTINATION, -1, 0);
        expect("destination on the right, just after a turn: the road; the frame waits for the destination's own distance",
                "road [Home]");
        ds.nextTurnDistance(4828, 300, 3000, MILES_P1);
        expect("destination 3 mi out: its icon (113), not ARRIVED (3), never with the last turn's 9 m",
                "tbt 113 65535 0.0 3.0 0 0 2 32 0", "hud f201710000" + utf16("Home"), "2c 2 0 3 0 0 0 0 0 0");
        ds.nextTurnDistance(10, 1, 32808, FEET);
        expect("destination 10 m out, standard turns off: still its icon (ARRIVED is only the car's own format)",
                "tbt 113 65535 0.0 32.808 0 0 3 32 0", "2c 3 0 32 0 0 0 0 0 0");
        ds.nextTurn("Home", LEFT, DESTINATION, -1, 0);
        ds.nextTurnDistance(10, 1, 32808, FEET);
        ds.nextTurn("Home", 0, DESTINATION, -1, 0);
        ds.nextTurnDistance(10, 1, 32808, FEET);
        expect("destination on the left 114, ahead 112 (its text, already sent, not again)",
                "tbt 114 65535 0.0 32.808 0 0 3 32 0", "hud f201720000" + utf16("Home"), "2c 3 0 32 0 0 0 0 0 0",
                "tbt 112 65535 0.0 32.808 0 0 3 32 0", "hud f201700000" + utf16("Home"), "2c 3 0 32 0 0 0 0 0 0");
        AaTurns da = new AaTurns(new android.content.Context(), c, new Handler());
        da.standardTurns = true;
        da.status(1);
        da.nextTurn("Pine St", RIGHT, TURN, -1, 0);
        da.nextTurnDistance(9, 1, 29529, FEET);
        c.calls.clear();
        Handler dh = new Handler();
        AaTurns db = new AaTurns(new android.content.Context(), c, dh);
        db.standardTurns = true;
        db.status(1);
        db.nextTurn("Pine St", RIGHT, TURN, -1, 0);
        db.nextTurnDistance(9, 1, 29529, FEET);
        c.calls.clear();
        db.nextTurn("Home", LEFT, DESTINATION, -1, 0);
        expect("standard turns: a new destination waits for its distance", "road [Home]");
        dh.advance(1000);
        expect("standard turns: no distance within 1 s: its icon (114) with none, not ARRIVED from the last turn's 9 m",
                "tbt 114 65535 0.0 -1.0 0 0 3 254 -2", "hud f201720000" + utf16("Home"));
        da.nextTurn("Home", LEFT, DESTINATION, -1, 0);
        da.nextTurnDistance(4828, 300, 3000, MILES_P1);
        expect("standard turns: destination 3 mi out: its icon", "road [Home]", "tbt 114 65535 0.0 3.0 0 0 2 0 0",
                "hud f201720000" + utf16("Home"), "2c 2 0 3 0 0 0 0 0 0");
        da.nextTurnDistance(15, 1, 49213, FEET);
        expect("standard turns: destination within 20 m: ARRIVED (3)", "tbt 3 0 0.0 49.213 0 0 3 0 0", "2c 3 0 49 0 0 0 0 0 0");
        da.nextTurn("Home", LEFT, DESTINATION, -1, 0);
        expect("standard turns: the same destination again keeps its distance: still ARRIVED",
                "tbt 3 0 0.0 49.213 0 0 3 0 0", "2c 3 0 49 0 0 0 0 0 0");
        da.status(2);
        c.calls.clear();

        AaTurns d = new AaTurns(new android.content.Context(), c, new Handler());
        d.status(1);
        d.nextTurn("Start Rd", 0, 1, 0, 0);
        expect("depart (first): road as destination, no distance yet", "dest 0 [Start Rd]", "tbt 2 65535 0.0 -1.0 0 0 0 254 -2");
        d.nextTurn("Circle", RIGHT, 13, 100, 0);
        expect("roundabout, exit at 100 degrees", "road [Circle]", "tbt 99 65535 90.0 -1.0 0 0 0 254 -2", "hud f201630000" + utf16("Circle"));
        check("maneuver log: event, side, angle, number, what it became",
                "HMG-API [projection-tbt] AA turn: event 13 side 2 angle 100 number 0 -> type 99 dir 90".equals(android.util.Log.last));
        int logged = android.util.Log.count;
        d.nextTurn("Circle", RIGHT, 13, 100, 0);
        d.nextTurn("Circle", RIGHT, 13, 100, 0);
        check("maneuver log: the same maneuver again (Android Auto resends it) isn't logged again", android.util.Log.count == logged);
        c.calls.clear();
        d.nextTurn("Old Rd", 0, 11, 0, 0);
        expect("roundabout enter: not for the cluster");
        final int UNSPECIFIED = 3;
        d.nextTurn("Old Rd", UNSPECIFIED, 12, -1, 0);
        expect("in the roundabout (exit, no side, no angle): its exit stays on, not 64 (the cluster's spinner)",
                "road [Old Rd]", "tbt 99 65535 90.0 -1.0 0 0 0 254 -2", "hud f201630000" + utf16("Old Rd"));
        d.nextTurn("Old Rd", LEFT, 12, -1, 0);
        expect("in the roundabout with a side (LEFT, as for a US one): its exit stays on, not 33 (clockwise)",
                "tbt 99 65535 90.0 -1.0 0 0 0 254 -2");
        d.nextTurn("Pine St", RIGHT, TURN, -1, 0);
        expect("after the roundabout: the next turn", "road [Pine St]", "tbt 67 65535 90.0 -1.0 0 0 0 254 -2", "hud f201430000" + utf16("Pine St"));
        d.nextTurn("Ring Rd", UNSPECIFIED, 12, -1, 0);
        expect("roundabout exit with no roundabout before it: straight (65), not 64",
                "road [Ring Rd]", "tbt 65 65535 0.0 -1.0 0 0 0 254 -2", "hud f201410000" + utf16("Ring Rd"));
        d.nextTurn("Ring Rd", UNSPECIFIED, 12, 0, 0);
        expect("roundabout exit with an angle of 0 (Android Auto's none) and no roundabout before it: straight (65), not 102",
                "tbt 65 65535 0.0 -1.0 0 0 0 254 -2");
        check("turns ahead: a roundabout exit with angle 0: straight (65); enter-and-exit with 0 keeps 102",
                AaTurns.aheadType(12, 0, 0) == 65 && AaTurns.aheadType(11, 0, 0) == 65 && AaTurns.aheadType(13, 0, 0) == 102);
        d.nextTurn("Loop", RIGHT, 13, -1, 0);
        expect("roundabout with no angle: straight (65), not 64",
                "road [Loop]", "tbt 65 65535 0.0 -1.0 0 0 0 254 -2", "hud f201410000" + utf16("Loop"));
        d.nextTurn("Circle Dr", RIGHT, 64, 100, 13 | 2 << 8);
        d.nextTurnDistance(800, 0, 500, MILES | 0x200);
        d.nextTurn(null, 0, 67, 0, 1);
        expect("a roundabout in the turns ahead: its exit icon and direction (99, 90), not 64 and the raw angle; the HUD list gets it",
                "list {1 99 90 [Circle Dr] [2] " + (800 / 1609f) + " 2}", "hud f2024163" + "00" + utf16("Loop"));
        d.nextTurn("Hill Rd", RIGHT, 13, 300, 0);
        expect("roundabout, exit at 225: 104 (the car's own icon), not 103",
                "road [Hill Rd]", "tbt 104 65535 225.0 -1.0 0 0 0 254 -2", "hud f201680000" + utf16("Hill Rd"));
        d.nextTurn("Lake Rd", RIGHT, 13, 200, 0);
        expect("roundabout, exit at 315: 107 (the car's own icon), not 106",
                "road [Lake Rd]", "tbt 107 65535 315.0 -1.0 0 0 0 254 -2", "hud f2016b0000" + utf16("Lake Rd"));
        d.nextTurn("Ash St", UNSPECIFIED, TURN, -1, 0);
        expect("turn with no side: straight (65), not 64 (the cluster's spinner)",
                "road [Ash St]", "tbt 65 65535 0.0 -1.0 0 0 0 254 -2", "hud f201410000" + utf16("Ash St"));
        d.nextTurn("Somewhere", 0, 0, -1, 0);
        expect("unknown maneuver: straight (65), not 64",
                "tbt 65 65535 0.0 -1.0 0 0 0 254 -2", "hud f201410000" + utf16("Somewhere"));
        d.nextTurn("Oak Rd", RIGHT, TURN, -1, 0);
        expect("a right turn before the fork", "road [Oak Rd]", "tbt 67 65535 90.0 -1.0 0 0 0 254 -2", "hud f201430000" + utf16("Oak Rd"));
        d.nextTurn("Split", UNSPECIFIED, 9, -1, 0);
        expect("fork with no side: the plain fork (172), not the last turn's arrow",
                "road [Split]", "tbt 172 65535 0.0 -1.0 0 0 0 254 -2", "hud f201ac0000" + utf16("Split"));
        d.nextTurn("Exit 5", RIGHT, 64, -1, 8 | 255 << 8);
        d.nextTurn("Y", UNSPECIFIED, 65, -1, 9 | 255 << 8);
        d.nextTurn("Home", RIGHT, 66, -1, 19 | 255 << 8);
        d.nextTurnDistance(800, 0, 500, MILES | 0x200);
        d.nextTurnDistance(1600, 0, 1000, MILES | 0x200 | 1 << 10);
        d.nextTurnDistance(3200, 0, 2000, MILES | 0x200 | 2 << 10);
        d.nextTurn(null, 0, 67, 0, 3);
        expect("turns ahead: exit right 173 (the ramp leaving), fork with no side 172, destination on the right 113 (none 64)",
                "list {1 173 0 [Exit 5] [] " + (800 / 1609f) + " 2} {2 172 0 [Y] [] " + (1600 / 1609f) + " 2} {3 113 0 [Home] [] "
                        + (3200 / 1609f) + " 2}", "hud f202acad00" + utf16("Split"));
        check("turns ahead: unknown, merge, depart: straight (65)",
                AaTurns.aheadType(0, 0, -1) == 65 && AaTurns.aheadType(10, 0, -1) == 65 && AaTurns.aheadType(1, 0, -1) == 65);
        check("turns ahead: on-ramp right 173, left 174; ferry 176; name change left 70",
                AaTurns.aheadType(7, RIGHT, -1) == 173 && AaTurns.aheadType(7, LEFT, -1) == 174
                        && AaTurns.aheadType(16, 0, -1) == 176 && AaTurns.aheadType(2, LEFT, -1) == 70);
        d.stop();
        d.end();
        expect("connection ends during a route: cleared", "dest 0 []", "tbt 0 0 0.0 0.0 -1 0 0 0 -1",
                "sub 0.0 -1 0 0 0 0 0 0.0 -1 0", "2c 0 0 0 0 0 0 0 0 0", "lanes f1", "hud f2", "hud f2");
        d.nextTurn("S 3 0a0102", 0, 33, 0, 0);
        expect("navigation message: nothing to the cluster");
        check("... passed on to mods that asked (projection events)", "S 3 0a0102".equals(hmgapi.hook.ProjectionHooks.last));

        // tbt_standard: the car navigation's own format near a maneuver (its cluster code)
        AaTurns s = new AaTurns(new android.content.Context(), c, new Handler());
        s.standardTurns = true;
        s.status(1);
        s.nextTurn("Elm St", LEFT, TURN, -1, 0);
        c.calls.clear();
        s.nextTurnDistance(1200, 90, 700, MILES_P1);
        expect("standard: 0.7 mi out: the icon (70 left), bar off", "tbt 70 65535 270.0 0.7 0 0 2 0 0", "2c 2 7 0 0 0 0 0 0 0");
        s.nextTurnDistance(440, 40, 273, MILES_P1);
        expect("standard: 440 m, its lanes not in: the instruction (70), bar off, until they come; HUD keeps its icon", "tbt 70 65535 270.0 0.273 0 0 2 0 0", "2c 2 3 0 0 0 0 0 0 0");
        s.nextTurnDistance(274, 25, 900000, FEET);
        expect("standard: 900 ft (274 m), still no lanes: the instruction", "tbt 70 65535 270.0 900.0 0 0 3 0 0", "2c 3 0 900 0 0 0 0 0 0");
        s.nextTurnDistance(9, 1, 29529, FEET);
        expect("standard: 29 ft, no lanes by then: TURN without them, bar 10 (at least 1)", "tbt 13 0 270.0 29.529 0 0 3 10 0", "2c 3 0 29 0 0 0 0 0 0");
        s.nextTurn("Hwy 9", 0, 14, -1, 0);
        check("maneuver log, standard turns: also what goes out near it",
                "HMG-API [projection-tbt] AA turn: event 14 side 0 angle -1 number 0 -> type 65 dir 0, near: type 13 dir 0".equals(android.util.Log.last));
        expect("standard: a new maneuver (straight): the road; its frame waits for its distance, not the last turn's 29 ft",
                "road [Hwy 9]");
        s.nextTurnDistance(9, 1, 29529, FEET);
        expect("standard: straight near: TURN 0", "tbt 13 0 0.0 29.529 0 0 3 10 0",
                "hud f201410000" + utf16("Hwy 9"), "2c 3 0 29 0 0 0 0 0 0");

        final int SLIGHT = 3, SHARP = 5, UTURN = 6, ON_RAMP = 7, OFF_RAMP = 8, FORK = 9, MERGE = 10, RB_EXIT = 12, RB_BOTH = 13, DEST = 19, FERRY = 16;
        stdCase("right turn", TURN, RIGHT, 67, 90, 100, "13 90 20");
        stdCase("slight right: 45 (the car's), not the icon's 30", SLIGHT, RIGHT, 66, 30, 100, "13 45 20");
        stdCase("slight left: 315", SLIGHT, LEFT, 71, 330, 100, "13 315 20");
        stdCase("sharp right: 135", SHARP, RIGHT, 68, 135, 100, "13 135 20");
        stdCase("sharp left: 225", SHARP, LEFT, 69, 225, 100, "13 225 20");
        stdCase("U-turn (left): U_TURN 270", UTURN, LEFT, 72, 270, 100, "31 270 20");
        stdCase("fork right: FORK_2 90", FORK, RIGHT, 173, 0, 100, "25 90 20");
        stdCase("exit right: EXIT_RIGHT 90", OFF_RAMP, RIGHT, 81, 30, 300, "17 90 60");
        stdCase("exit left: EXIT_LEFT 270", OFF_RAMP, LEFT, 82, 330, 300, "18 270 60");
        stdCase("merge: TURN 0", MERGE, 0, 65, 0, 100, "13 0 20");
        stdCase("roundabout, exit at 90: roundabout (32), the exit's direction", RB_BOTH, RIGHT, 99, 90, 200, "32 90 40");
        stdCase("roundabout marked LEFT (a US one, issue #19): 32, counterclockwise, not 33", RB_EXIT, LEFT, 99, 90, 200, "32 90 40");
        stdCase("roundabout marked RIGHT: 32", RB_BOTH, RIGHT, 105, 270, 200, "32 270 40");
        stdCase("a clockwise icon (192-203): 33", RB_BOTH, 0, 195, 90, 200, "33 90 40");
        stdCase("on-ramp right: TURN 45 (the car's turn point; the AR HUD animates it), not the icon", ON_RAMP, RIGHT, 173, 30, 200, "13 45 40");
        stdCase("on-ramp left: TURN 315", ON_RAMP, LEFT, 174, 330, 200, "13 315 40");
        stdCase("on-ramp without a side: TURN 0", ON_RAMP, 0, 172, 0, 200, "13 0 40");
        stdCase("on-ramp far out: the icon, bar off", ON_RAMP, RIGHT, 173, 30, 600, "173 30 0");
        stdCase("ferry: the icon, with the bar", FERRY, 0, 176, 0, 200, "176 0 40");
        stdCase("turn without a side: the icon (straight), with the bar", TURN, 0, 65, 0, 200, "65 0 40");
        stdCase("fork without a side: the icon (172), with the bar", FORK, 0, 172, 0, 200, "172 0 40");
        stdCase("destination on the right: 113, no bar", DEST, RIGHT, 3, 0, 100, "113 0 0");
        stdCase("destination on the left: 114", DEST, LEFT, 3, 0, 100, "114 0 0");
        stdCase("destination ahead: 112, also far out", DEST, 0, 3, 0, 5000, "112 0 0");
        stdCase("destination within 20 m: ARRIVED (3)", DEST, RIGHT, 3, 0, 19, "3 0 0");
        stdCase("457 m: in, bar 90", TURN, RIGHT, 67, 90, 457, "13 90 90");
        stdCase("458 m: out, the icon, bar off", TURN, RIGHT, 67, 90, 458, "67 90 0");
        stdCase("no distance yet: the icon, bar off", TURN, RIGHT, 67, 90, -1, "67 90 0");

        // rerouting (status 3): "Recalculating..." (10) with standard turns, after 1 s
        Handler rh = new Handler();
        AaTurns rr = new AaTurns(new android.content.Context(), c, rh);
        rr.standardTurns = true;
        rr.status(1);
        rr.nextTurn("Elm St", RIGHT, TURN, -1, 0);
        c.calls.clear();
        rr.status(3);
        expect("reroute: nothing at once");
        check("reroute: Recalculating waits 1 s", rh.delayed == rr.rerouteShow);
        rr.status(1);
        check("a short reroute: nothing shown, the wait cancelled", rh.delayed == null && c.calls.isEmpty());
        rr.status(3);
        rh.delayed.run();
        expect("reroute over 1 s: Recalculating (10)", "tbt 10 65535 0.0 0.0 -3 0 15 0 -1");
        rr.nextTurnDistance(300, 20, 186, MILES_P1);
        expect("a distance during the reroute: Recalculating stays");
        rh.delayed = null;   // the stand-in keeps a run runnable
        rr.status(3);
        check("rerouting again while it shows: no second wait", rh.delayed == null);
        rr.nextTurn("Oak Ave", LEFT, TURN, -1, 0);
        expect("the new route's first turn: its road; Recalculating stays until its distance", "road [Oak Ave]");
        rr.nextTurnDistance(300, 20, 186, MILES_P1);
        expect("the new route's first turn replaces it (its lanes not in: the instruction)", "tbt 70 65535 270.0 0.186 0 0 2 0 0",
                "hud f201460000" + utf16("Oak Ave"), "2c 2 2 0 0 0 0 0 0 0");
        rr.status(3);
        rh.delayed.run();
        c.calls.clear();
        rr.status(1);
        expect("reroute over with the same route: the turn comes back", "tbt 70 65535 270.0 0.186 0 0 2 0 0", "2c 2 2 0 0 0 0 0 0 0");
        Handler oh = new Handler();
        AaTurns off = new AaTurns(new android.content.Context(), c, oh);
        off.status(1);
        off.status(3);
        check("standard turns off: no Recalculating", oh.delayed == null);
        routeState();
        leftHandTraffic();
        exitAsEnterAndExit();
        // a field-2 length of 2^32 - 6 wrapped the read back to the start: it never ended (review of #7)
        byte[] bad = { 0x12, (byte) 0xfa, (byte) 0xff, (byte) 0xff, (byte) 0xff, 0x0f };
        check("a length past the end ends the read: " + AaDump.varint(bad, 1, -7), AaDump.varint(bad, 1, -7) == -7 && AaDump.maneuverType(bad) == -1);
        roadLine();
        noArHud();
        trapBar();
        lanes();
        clusterIcons();
        highwayLanes();
        noDistance();
        headThisWay();
        awayFromTurn();
        endOfGuidance();
        hudNextTurn();
        laneSideStreets();
        stepIdentity();
        System.exit(fail);
    }

    /**
     * A step message tells a new maneuver by its maneuver and road, not the whole message: Maps
     * changes the cue, the lanes and the rest on the way to the same turn (a Creta Electric's logs).
     */
    static void stepIdentity() {
        AaTurns k = new AaTurns(new android.content.Context(), new Cluster(), new Handler());
        k.standardTurns = true;
        k.status(1);
        k.nextTurn(Dumps.step(13, "Oak Ave"), 0, 33, 0, 0);
        int id = k.turnId;
        k.nextTurn(Dumps.step(13, "Oak Ave", new int[] { 3, 1 }), 0, 33, 0, 0);
        check("the same maneuver with its lanes now in: the same id", k.turnId == id);
        k.nextTurn(Dumps.step(14, "Oak Ave"), 0, 33, 0, 0);
        check("another maneuver type on the same road: a new id", k.turnId == id + 1);
        k.nextTurn(Dumps.step(14, "Elm St"), 0, 33, 0, 0);
        check("the same type onto another road: a new id", k.turnId == id + 2);
        k.nextTurn("S 2 0a00", 0, 33, 0, 0);
        k.nextTurn("S 2 0a01", 0, 33, 0, 0);
        check("a message with no maneuver or road: told apart as a whole", k.turnId == id + 4);
    }

    /**
     * Left-hand traffic: Android Auto's clockwise roundabouts (types 32, 33, 43, 44 in the
     * navigation message) in the car's clockwise set, the angle mirrored. The icons are the car
     * navigation's own on a Creta Electric (India) for the same exits.
     */
    /**
     * A Creta Electric (India), 8 Dec 2026: Maps' clockwise "exit the roundabout" (44) came
     * from the library as ROUNDABOUT_ENTER_AND_EXIT with its side and no angle, after the
     * roundabout's own step (33, straight on at 180). It showed a plain straight arrow.
     */
    static void exitAsEnterAndExit() {
        final int RB_BOTH = 13, METERS = 1, RIGHT = 2;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        AaTurns t = new AaTurns(new android.content.Context(), c, new Handler());
        t.standardTurns = true;
        t.arHud = false;
        t.status(1);
        t.nextTurn(Dumps.step(33, "Khanapur Rd"), 0, 33, 0, 0);
        t.nextTurn("Khanapur Rd", RIGHT, RB_BOTH, 180, 0);
        t.nextTurnDistance(350, 30, 350, METERS);
        check("the roundabout, straight on (180): 0xc0 at 0: " + c.calls, c.calls.toString().contains("tbt 192 65535 0.0"));
        c.calls.clear();
        t.nextTurn(Dumps.step(44, "Khanapur Rd"), 0, 33, 0, 0);
        t.nextTurn("Khanapur Rd", RIGHT, RB_BOTH, -1, 0);
        t.nextTurnDistance(80, 8, 80, METERS);
        String got = c.calls.toString();
        check("44 as ENTER_AND_EXIT with no angle: still the roundabout, not straight (65): " + got,
                !got.contains("tbt 65 ") && (got.contains("tbt 192 ") || got.contains("tbt 33 ")));
        c.calls.clear();
        t.nextTurn(Dumps.step(33, "Ring Rd"), 0, 33, 0, 0);
        t.nextTurn("Ring Rd", RIGHT, RB_BOTH, -1, 0);
        t.nextTurnDistance(400, 30, 400, METERS);
        check("33 itself with no angle: straight as before: " + c.calls, c.calls.toString().contains("tbt 65 "));
    }

    static void leftHandTraffic() {
        final int RB_BOTH = 13, RB_EXIT = 12, METERS = 1, RIGHT = 2, UNSPECIFIED = 3;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        AaTurns t = new AaTurns(new android.content.Context(), c, new Handler());
        t.standardTurns = true;
        t.status(1);
        t.nextTurn(Dumps.step(33, "Ring Rd"), 0, 33, 0, 0);
        t.nextTurn("Ring Rd", RIGHT, RB_BOTH, 90, 0);
        t.nextTurnDistance(900, 60, 900, METERS);
        check("clockwise roundabout (33), exit at 90 (the first, on the left): 0xc9 (201) at 270, as the car's own: " + c.calls,
                c.calls.contains("tbt 201 65535 270.0 900.0 0 0 0 0 0"));
        int[][] want = { { 180, 192, 0 }, { 135, 203, 315 }, { 270, 195, 90 }, { 315, 196, 135 }, { 45, 200, 225 }, { 90, 201, 270 } };
        boolean all = true;
        String got = "";
        for (int[] w : want) {
            int[] r = AaTurns.roundaboutIcon(w[0], true);
            got += " " + w[0] + "->" + r[0] + "/" + r[1];
            all &= r[0] == w[1] && r[1] == w[2];
        }
        check("clockwise exits: 180 0xc0, 135 0xcb (never 0xca), 270 0xc3, 315 0xc4, 45 0xc8, 90 0xc9:" + got, all);
        check("counterclockwise as before: 90 -> 99 at 90", AaTurns.roundaboutIcon(90, false)[0] == 99 && AaTurns.roundaboutIcon(90, false)[1] == 90);
        c.calls.clear();
        t.nextTurn(Dumps.step(44, "Ring Rd"), 0, 33, 0, 0);
        t.nextTurn("Ring Rd", UNSPECIFIED, RB_EXIT, -1, 0);
        t.nextTurnDistance(600, 40, 600, METERS);
        check("in it (44, no side, no angle): its clockwise exit stays: " + c.calls, c.calls.toString().contains("tbt 201 65535 270.0 600.0"));
        t.nextTurnDistance(200, 15, 200, METERS);
        check("near it, standard turns: the car's clockwise roundabout (33) at the exit's direction: " + c.calls,
                c.calls.toString().contains("tbt 33 0 270.0 200.0"));
        t.nextTurn("Circle Dr", RIGHT, 64, 90, 13 | 1 << 8);
        t.nextTurnDistance(800, 0, 800, METERS | 0x200);
        c.calls.clear();
        t.nextTurn(null, 0, 67, 0, 1);
        check("a roundabout ahead, once the connection has seen a clockwise one: clockwise too (201 at 270): " + c.calls,
                c.calls.toString().contains("list {1 201 270 [Circle Dr]"));
        AaTurns u = new AaTurns(new android.content.Context(), c, new Handler());
        u.status(1);
        u.nextTurn(Dumps.step(35, "Loop"), 0, 33, 0, 0);
        u.nextTurn("Loop", 1, RB_BOTH, 90, 0);
        c.calls.clear();
        u.nextTurnDistance(900, 60, 900, METERS);
        check("counterclockwise (35): as before, 99 at 90: " + c.calls, c.calls.toString().contains("tbt 99 65535 90.0 900.0"));
        Car.unit = Car.DISTANCE_MILES;
    }

    static float kmh = Float.NaN;
    static int heading = -1;
    static final java.util.List<Integer> bars = new java.util.ArrayList<Integer>();

    static CarSide side() {
        return new CarSide() {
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

    static AaTurns own(Handler h, boolean withSpeed) {
        AaTurns t = new AaTurns(new android.content.Context(), c, h);
        t.standardTurns = true;
        t.arHud = false;
        if (withSpeed) t.car = side();
        t.status(1);
        return t;
    }

    static String calls() {
        String r = c.calls.toString();
        c.calls.clear();
        return r;
    }

    /**
     * No AR HUD: the near view timed by the car's speed (15 s turns, 20 s roundabouts; 300 / 400 m
     * with no speed), latched, its bar the car's table stretched over it; the cluster's own near
     * views for forks, ramps and exits; the distance gliding between Maps' messages. The
     * numbers are the Creta Electric's (CretaRhdTest in sirishant/HMG-API).
     */
    static void noArHud() {
        final int RIGHT = 2, LEFT = 1, TURN = 4, METERS = 1;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        Handler h = new Handler();
        AaTurns t = own(h, false);
        t.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(900, 60, 900, METERS);
        String g = calls();
        check("no AR HUD, far: the icon, bar off (-1, as the car's card): " + g, g.contains("tbt 67 65535 90.0 900.0 0 0 0 0 -1"));
        t.nextTurnDistance(337, 25, 337, METERS);
        g = calls();
        check("337 m in Maps' steps (350), no speed: still the card (the fixed 300 m): " + g, g.contains("tbt 67 65535 90.0 350.0 0 0 0 0 -1"));
        t.nextTurnDistance(303, 22, 303, METERS);
        g = calls();
        check("300 m, no speed: TURN 90, bar 80 (the car's table at 300 m): " + g, g.contains("tbt 13 0 90.0 300.0 0 0 0 80 0"));
        t.nextTurnDistance(150, 10, 150, METERS);
        g = calls();
        check("150 m: bar 40: " + g, g.contains("tbt 13 0 90.0 150.0 0 0 0 40 0"));

        kmh = 72f;
        c = new Cluster();
        t = own(h, true);
        t.nextTurn("Elm St", LEFT, TURN, -1, 0);
        t.nextTurnDistance(320, 16, 320, METERS);
        g = calls();
        check("72 km/h: the view starts at 300 m (15 s): 320 m (Maps' 300) is in, bar full (100): " + g,
                g.contains("tbt 13 0 270.0 300.0 0 0 0 100 0"));
        kmh = 18f;
        h.advance(2000);
        t.nextTurnDistance(200, 30, 200, METERS);
        g = calls();
        check("slowed to 18 km/h at 200 m: stays on (latched), bar stretched over the 300 m it started at (70): " + g,
                g.contains("tbt 13 0 270.0 200.0 0 0 0 70 0"));
        kmh = 72f;
        h.advance(2000);
        t.nextTurnDistance(420, 21, 420, METERS);
        g = calls();
        check("Maps' distance jumps up past 300 + 50 m: let go, the card: " + g, g.contains("tbt 70 65535 270.0 400.0 0 0 0 0 -1"));
        check("span: 36 km/h turn 150, 100 km/h 417, 250 km/h 600, 10 km/h 150; roundabouts 72 km/h 400, 10 km/h 200; none 300/400",
                NearWindow.span(false, 36f) == 150 && NearWindow.span(false, 100f) == 417 && NearWindow.span(false, 250f) == 600
                        && NearWindow.span(false, 10f) == 150 && NearWindow.span(true, 72f) == 400 && NearWindow.span(true, 10f) == 200
                        && NearWindow.span(false, Float.NaN) == 300 && NearWindow.span(true, Float.NaN) == 400);
        check("Maps' steps: 287 290, 294 290, 295 300, 312 300, 326 350, 974 950",
                NearWindow.mapsShown(287) == 290 && NearWindow.mapsShown(294) == 290 && NearWindow.mapsShown(295) == 300
                        && NearWindow.mapsShown(312) == 300 && NearWindow.mapsShown(326) == 350 && NearWindow.mapsShown(974) == 950);

        // the near views for each maneuver
        own("fork right: take the right branch (19) at 0", AaTurns.FORK, RIGHT, 173, 0, "19 0");
        own("fork left: 20 at 0", AaTurns.FORK, LEFT, 174, 0, "20 0");
        own("on-ramp right: 19 at 0", AaTurns.ON_RAMP, RIGHT, 173, 30, "19 0");
        own("off-ramp right: EXIT_RIGHT (17) at 0", AaTurns.OFF_RAMP, RIGHT, 81, 30, "17 0");
        own("off-ramp left: EXIT_LEFT (18) at 0", AaTurns.OFF_RAMP, LEFT, 82, 330, "18 0");
        own("U-turn right: 31 at 90", AaTurns.U_TURN, RIGHT, 73, 270, "31 90");
        own("U-turn left: 31 at 270", AaTurns.U_TURN, LEFT, 72, 270, "31 270");
        own("slight left: TURN 315", AaTurns.SLIGHT_TURN, LEFT, 71, 330, "13 315");
        own("sharp right: TURN 135", AaTurns.SHARP_TURN, RIGHT, 68, 135, "13 135");
        own("clockwise roundabout: 33 at the exit's direction", AaTurns.ROUNDABOUT_ENTER_AND_EXIT, RIGHT, 201, 270, "33 270");
        own("roundabout with no exit (straight): none", AaTurns.ROUNDABOUT_EXIT, 0, 65, 0, "none");
        own("straight: none (the card)", AaTurns.STRAIGHT, 0, 65, 0, "none");
        own("fork with no side: none", AaTurns.FORK, 3, 172, 0, "none");

        kmh = 72f;
        c = new Cluster();
        t = own(h, true);
        t.nextTurn("Ring Rd", RIGHT, 13, 100, 0);
        t.nextTurnDistance(410, 20, 410, METERS);
        g = calls();
        check("roundabout at 72 km/h: from 400 m (20 s): roundabout 32 at the exit, bar 100: " + g, g.contains("tbt 32 0 90.0 400.0 0 0 0 100 0"));

        // the glide
        kmh = 72f;
        c = new Cluster();
        h = new Handler();
        t = own(h, true);
        t.nextTurn("Pine St", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(300, 15, 300, METERS);
        g = calls();
        check("glide: near at 300 m: " + g, g.contains("tbt 13 0 90.0 300.0 0 0 0 100 0"));
        h.advance(250);
        check("250 ms at 20 m/s: 295 m, Maps' step still 300: no frame: " + c.calls, c.calls.isEmpty());
        h.advance(250);
        g = calls();
        check("500 ms: 290 m: a frame with the HUD's distance: " + g, g.equals("[tbt 13 0 90.0 290.0 0 0 0 100 0, 2c 0 0 290 0 0 0 0 0 0]"));
        h.advance(500);
        g = calls();
        check("1 s: 280: " + g, g.equals("[tbt 13 0 90.0 280.0 0 0 0 100 0, 2c 0 0 280 0 0 0 0 0 0]"));
        h.advance(1000);
        g = calls();
        check("1.5 s after Maps' last distance the glide stops (no frame for 270): " + g, !g.contains("270.0") && h.pending.isEmpty());
        t.nextTurnDistance(271, 13, 271, METERS);
        g = calls();
        check("Maps' next distance: 270 (bar: 270 of 300 m is 360 of the table's 400: 100): " + g, g.contains("tbt 13 0 90.0 270.0 0 0 0 100 0"));
        t.nextTurnDistance(285, 15, 285, METERS);
        g = calls();
        check("a step back up by 14 m (Maps: 290): held at 270: " + g, g.contains("tbt 13 0 90.0 270.0 "));
        t.nextTurnDistance(291, 15, 291, METERS);
        g = calls();
        check("20 m above the lowest (271): moving away, decided afresh: 290 shown, its bar from the start (100): " + g,
                g.contains("tbt 13 0 90.0 290.0 0 0 0 100 0"));
        kmh = 0f;
        h.advance(250);
        check("stopped: no glide: " + c.calls, c.calls.isEmpty());
        t.status(2);
        check("route over: nothing pending: " + h.pending, h.pending.isEmpty());

        // the AR HUD keeps standard(): the 457 m window
        c = new Cluster();
        AaTurns a = new AaTurns(new android.content.Context(), c, new Handler());
        a.standardTurns = true;
        a.status(1);
        // its lanes in (one right lane: no side streets), so the AR HUD doesn't wait for them (LANE_WAIT_M)
        a.nextTurn("S 2 0a00", 0, 33, 0, 0);
        a.nextTurn("01" + "02030000", 0, 34, 0, 0);
        a.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        a.nextTurnDistance(440, 30, 440, METERS);
        g = calls();
        check("AR HUD (or not known): 440 m is in its 457 m window, its bar (90), exact meters: " + g, g.contains("tbt 13 0 90.0 440.0 0 0 0 90 0"));
        a.nextTurn("Fork", RIGHT, AaTurns.FORK, -1, 0);
        a.nextTurnDistance(300, 20, 300, METERS);
        g = calls();
        check("AR HUD: a fork is FORK_2 (25) at 90: " + g, g.contains("tbt 25 0 90.0 300.0 0 0 0 60 0"));
        Car.unit = Car.DISTANCE_MILES;
    }

    /**
     * A step with no distance: Maps' depart steps leave it out (the library reads 0 m), and a
     * reroute's first maneuver sometimes comes with the depart's. Never a "0 m" card or near view.
     */
    /** Maps' depart step before the car is on the route ("Head west"): the car's "Head this way" */
    static void headThisWay() {
        final int RIGHT = 2, TURN = 4, STRAIGHT = 14, METERS = 1, DEPART = 1, TURN_RIGHT = 8;
        check("Head: the 8 directions, clockwise from north", AaDump.headBearing("Head north") == 0
                && AaDump.headBearing("Head northeast") == 45 && AaDump.headBearing("Head southeast") == 135
                && AaDump.headBearing("Head west") == 270 && AaDump.headBearing("Head northwest on MG Rd") == 315);
        check("Head: anything else isn't one", AaDump.headBearing("toward Double Rd") == -1
                && AaDump.headBearing("Head westward") == -1 && AaDump.headBearing("Dirigete al oeste") == -1
                && AaDump.headBearing(null) == -1);
        check("the arrow: Maps' direction less the car's heading, on 22.5 steps",
                AaTurns.headDir(180, 270) == 270f && AaTurns.headDir(180, 250) == 292.5f
                        && AaTurns.headDir(180, 185) == 0f && AaTurns.headDir(0, 350) == 0f && AaTurns.headDir(90, 0) == 90f);
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        Handler h = new Handler();
        kmh = 0f;
        heading = 270;   // parked facing west, the route heads south (as on the Creta, 8 Dec 2026)
        AaTurns t = own(h, true);
        calls();
        t.nextTurn(Dumps.step(DEPART, "Head south"), 0, 33, 0, 0);
        t.nextTurn("Head south", 3, STRAIGHT, -1, -1);   // the library's form of the step
        t.nextTurnDistance(0, 0, 0, METERS);
        String g = calls();
        check("route start, facing west for a route south: Head this way to the left (270), no distance, bar off: " + g,
                g.contains("tbt 2 0 270.0 0.0 0 0 0 0 -1") && !g.contains("tbt 65") && !g.contains("tbt 13"));
        h.advance(1000);
        g = calls();
        check("the car hasn't moved: nothing again: " + g, !g.contains("tbt"));
        heading = 250;
        h.advance(1000);
        g = calls();
        check("the car turns left: the arrow follows (292.5): " + g, g.contains("tbt 2 0 292.5 0.0"));
        t.nextTurn(Dumps.step(DEPART, "Head south"), 0, 33, 0, 0);
        t.nextTurn("Head south", 3, STRAIGHT, -1, -1);
        t.nextTurnDistance(0, 0, 0, METERS);
        g = calls();
        check("Android Auto's resend: nothing again: " + g, !g.contains("tbt"));
        heading = 180;
        h.advance(1000);
        g = calls();
        check("on the route's heading: straight on (0): " + g, g.contains("tbt 2 0 0.0 0.0"));
        t.nextTurn(Dumps.step(TURN_RIGHT, "Oak Ave"), 0, 33, 0, 0);
        t.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(120, 10, 120, METERS);
        g = calls();
        check("Maps' first maneuver: shown as before (near at 120 m): " + g, g.contains("tbt 13 0 90.0 120.0 0 0 0"));
        heading = 90;
        h.advance(3000);
        g = calls();
        check("...and Head this way is over: " + g, !g.contains("tbt 2 "));
        t.status(2);

        // on the route already ("toward ..."), no heading, or not the car's own format: as before
        c = new Cluster();
        t = own(h, true);
        calls();
        t.nextTurn(Dumps.step(DEPART, "toward Double Rd"), 0, 33, 0, 0);
        t.nextTurn("toward Double Rd", 3, STRAIGHT, -1, -1);
        t.nextTurnDistance(0, 0, 0, METERS);
        h.advance(2000);
        g = calls();
        check("toward a road (on the route): the straight card with no distance, as before: " + g, g.contains("tbt 65 65535 0.0 -1.0") && !g.contains("tbt 2 "));
        t.status(2);
        heading = -1;
        t = own(h, true);
        calls();
        t.nextTurn(Dumps.step(DEPART, "Head south"), 0, 33, 0, 0);
        t.nextTurn("Head south", 3, STRAIGHT, -1, -1);
        t.nextTurnDistance(0, 0, 0, METERS);
        g = calls();
        check("no heading from the car: the straight card with no distance, as before: " + g, g.contains("tbt 65 65535 0.0 -1.0") && !g.contains("tbt 2 "));
        heading = 0;
        h.advance(1000);
        check("...until it comes: then Head this way (180)", calls().contains("tbt 2 0 180.0 0.0"));
        t.status(2);
        AaTurns p = new AaTurns(new android.content.Context(), c, h);
        p.car = side();
        p.status(1);
        calls();
        p.nextTurn(Dumps.step(DEPART, "Head south"), 0, 33, 0, 0);
        p.nextTurn("Head south", 3, STRAIGHT, -1, -1);
        p.nextTurnDistance(0, 0, 0, METERS);
        h.advance(1000);
        check("projection icons (not the car's own format): no Head this way", !calls().contains("tbt 2 "));
        p.status(2);
        heading = -1;
        kmh = Float.NaN;
        Car.unit = Car.DISTANCE_MILES;
    }

    static void noDistance() {
        final int RIGHT = 2, TURN = 4, METERS = 1, DEPART = 1;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        Handler h = new Handler();
        kmh = 0f;
        AaTurns t = own(h, true);
        t.nextTurn("Head west", 3, DEPART, -1, 0);
        String g = calls();
        t.nextTurnDistance(0, 0, 0, METERS);
        g = calls();
        check("route start, parked: the depart step's 0 m isn't shown: " + g, !g.contains("tbt"));
        h.advance(2000);
        for (int i = 0; i < 5; i++) t.nextTurnDistance(0, 0, 0, METERS);
        g = calls();
        check("...however long it lasts: " + g, !g.contains("tbt"));
        t.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(120, 10, 120, METERS);
        g = calls();
        check("the first turn with its distance: shown (near at 120 m): " + g, g.contains("tbt 13 0 90.0 120.0 0 0 0"));
        // a reroute: depart, then the first turn with the depart's missing distance, then its own
        t.status(3);
        t.status(1);
        t.nextTurn("Head north", 3, DEPART, -1, 0);
        t.nextTurnDistance(0, 0, 0, METERS);
        h.advance(1500);
        g = calls();
        check("reroute: the depart step's 0 m over the old route's turn: the straight card without a distance, not that turn (review of #7): " + g,
                g.contains("tbt 65 65535 0.0 -1.0") && !g.contains("tbt 13 "));
        t.nextTurn("Elm St", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(0, 0, 0, METERS);
        h.advance(500);
        g = calls();
        check("its first turn with 0 m (the depart's): the turn without a distance, never 0 m: " + g,
                g.contains("tbt 67 65535 90.0 -1.0") && !g.contains(" 0.0 0 0 0"));
        t.nextTurnDistance(30, 3, 30, METERS);
        g = calls();
        check("then its own distance: shown: " + g, g.contains("tbt 13 0 90.0 30.0 0 0 0"));
        t.nextTurnDistance(0, 0, 0, METERS);
        g = calls();
        check("a later 0 m (at the turn): shown, it's real: " + g, g.contains("tbt 13 0 90.0 0.0 0 0 0"));
        t.status(2);
        Car.unit = Car.DISTANCE_MILES;
    }

    /** the end of guidance with standard turns: the arrival screen when Maps ends it at the destination, then the compass */
    static void endOfGuidance() {
        final int METERS = 1, DESTINATION = 19, TRIP = AaTurns.FLAG_TRIP, RIGHT = 2, TURN = 4;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        Handler h = new Handler();
        kmh = 10f;
        heading = 250;
        AaTurns t = own(h, true);
        t.nextTurn("Destination", RIGHT, DESTINATION, -1, 0);
        t.nextTurnDistance(40, 5, 40, METERS);
        t.nextTurnDistance(40, 5, 40, METERS | TRIP);
        calls();
        t.status(2);
        h.advance(0);
        String g = calls();
        check("ended 40 m from the destination: the arrival screen, the car navigation's compass held 9 s: " + g,
                g.contains("tbt 3 65535 0.0 0.0 -3 0 15 0 -1") && g.contains("hold 9000") && !g.contains("tbt 0 0 0.0 0.0 -1"));
        h.advance(3000);
        g = calls();
        check("...sent again each second: " + g, g.split("tbt 3 65535").length - 1 == 3);
        h.advance(5000);
        g = calls();
        check("8 s on: the hold ends, the compass (heading 250: mirrored on 22.5 steps, 112.5) and its sub frame once: " + g,
                g.contains("hold 0") && g.contains("tbt 8 0 112.5 0.0 0 0 0 0 -1") && g.contains("sub 0.0 -3 15 -1 -1 -1 -1 112.5 0 -1"));
        h.advance(5000);
        g = calls();
        check("the compass 3 times a second apart, then the car navigation has it: " + g, g.split("tbt 8 0").length - 1 == 2);
        check("compassDeg: 0 -> 0, 90 -> 270, 100 -> 270, 359 -> 0, 180 -> 180",
                EndScreen.compassDeg(0) == 0f && EndScreen.compassDeg(90) == 270f && EndScreen.compassDeg(100) == 270f
                        && EndScreen.compassDeg(359) == 0f && EndScreen.compassDeg(180) == 180f);
        // ended away from the destination (or long after Maps' last distance): the compass at once
        t = own(h, true);
        t.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(400, 30, 400, METERS);
        t.nextTurnDistance(3000, 300, 3000, METERS | TRIP);
        calls();
        t.status(2);
        h.advance(0);
        g = calls();
        check("route cancelled 3 km out: no arrival screen, the compass: " + g, !g.contains("tbt 3 ") && g.contains("tbt 8 0 112.5"));
        t.status(1);
        t.nextTurn("Elm St", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(900, 60, 900, METERS);
        h.advance(3000);
        g = calls();
        check("a new route: the compass stops: " + g, !g.contains("tbt 8 "));
        // no heading: the blank, as before
        heading = -1;
        t.status(2);
        h.advance(3000);
        g = calls();
        check("no heading from the car: the blank: " + g, g.contains("tbt 0 0 0.0 0.0 -1 0 0 0 -1") && !g.contains("tbt 8 "));
        // the connection ends: the blank, nothing after
        heading = 250;
        t.status(1);
        t.nextTurn("Destination", RIGHT, DESTINATION, -1, 0);
        t.nextTurnDistance(30, 3, 30, METERS);
        t.nextTurnDistance(30, 3, 30, METERS | TRIP);
        calls();
        t.end();
        h.advance(10000);
        g = calls();
        check("connection end: the blank, no arrival screen or compass: " + g, g.contains("tbt 0 0 0.0 0.0 -1") && !g.contains("tbt 3 ") && !g.contains("tbt 8 "));
        // without standard turns (the icons): as before
        c = new Cluster();
        AaTurns i = new AaTurns(new android.content.Context(), c, h);
        i.car = side();
        i.status(1);
        i.nextTurn("Destination", RIGHT, DESTINATION, -1, 0);
        i.nextTurnDistance(30, 3, 30, METERS);
        i.nextTurnDistance(30, 3, 30, METERS | TRIP);
        calls();
        i.status(2);
        h.advance(10000);
        g = calls();
        check("standard turns off: the blank only: " + g, !g.contains("tbt 3 ") && !g.contains("tbt 8 "));
        heading = -1;
        Car.unit = Car.DISTANCE_MILES;
    }

    /** a missed turn crept away from: the near view is decided afresh, not held at its last bar (6 Dec log) */
    static void awayFromTurn() {
        final int RIGHT = 2, TURN = 4, METERS = 1;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        Handler h = new Handler();
        kmh = 15f;
        bars.clear();
        AaTurns t = own(h, true);
        t.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        int[] logged = { 34, 29, 28, 67, 62, 56, 48, 44, 42, 43, 45, 47, 50, 52, 56, 60, 58, 49, 41, 116 };
        StringBuilder shown = new StringBuilder();
        for (int m : logged) {
            h.advance(1000);
            t.nextTurnDistance(m, 10, m, METERS);
            String g = calls();
            int at = g.lastIndexOf("tbt 13 0 90.0 ");
            shown.append(at < 0 ? "-" : g.substring(at + 14, g.indexOf('.', at + 14))).append(' ');
        }
        String s = shown.toString().trim();
        check("near view decided afresh when the distance rises 20 m above its lowest (28 -> 67, 42 -> 116), held within it: " + s,
                s.equals("30 30 30 70 60 60 50 40 40 40 40 40 40 40 40 40 40 40 40 120"));
        check("and the bar with it (trap levels sent): " + bars, bars.contains(20) && bars.size() >= 3 && bars.get(bars.size() - 1) > 20);
        kmh = 5f;
        c = new Cluster();
        t = own(h, true);
        t.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        int[] still = { 114, 115, 116, 117, 117, 118, 118, 119, 119, 120, 119, 118 };
        shown.setLength(0);
        for (int m : still) {
            h.advance(1000);
            t.nextTurnDistance(m, 10, m, METERS);
            String g = calls();
            int at = g.lastIndexOf("tbt 13 0 90.0 ");
            shown.append(at < 0 ? "-" : g.substring(at + 14, g.indexOf('.', at + 14))).append(' ');
        }
        check("standing at a light (GPS drift +6 m, logged): held: " + shown, shown.toString().trim().equals("110 110 110 110 110 110 110 110 110 110 110 110"));
        Car.unit = Car.DISTANCE_MILES;
    }

    /** the bar's level for the car navigation's trap frame (TrapBar): on change, again every 2 s, 0 at the end */
    static void trapBar() {
        final int RIGHT = 2, TURN = 4, METERS = 1;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        Handler h = new Handler();
        kmh = 72f;
        bars.clear();
        AaTurns t = own(h, true);
        t.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(900, 45, 900, METERS);
        check("far: no bar sent (none was on): " + bars, bars.isEmpty());
        t.nextTurnDistance(300, 15, 300, METERS);
        check("near: its level (100) to the trap frame: " + bars, bars.equals(java.util.Arrays.asList(100)));
        kmh = 0f;   // stopped at a light: no glide in between
        h.advance(1000);
        t.nextTurnDistance(280, 14, 280, METERS);
        check("the same level within 2 s: not again: " + bars, bars.equals(java.util.Arrays.asList(100)));
        h.advance(1100);
        t.nextTurnDistance(271, 13, 271, METERS);
        check("the same level 2 s on: again (the navigation's side lets a level go after 5 s): " + bars, bars.equals(java.util.Arrays.asList(100, 100)));
        t.nextTurnDistance(150, 8, 150, METERS);
        check("a new level at once (150 of 300 m: 50): " + bars, bars.get(bars.size() - 1) == 50);
        t.status(2);
        check("route over: 0: " + bars, bars.get(bars.size() - 1) == 0);
        bars.clear();
        c = new Cluster();
        AaTurns a = new AaTurns(new android.content.Context(), c, new Handler());
        a.standardTurns = true;
        a.car = side();
        a.status(1);
        // its lanes in (one right lane: no side streets), so the AR HUD doesn't wait for them (LANE_WAIT_M)
        a.nextTurn("S 2 0a00", 0, 33, 0, 0);
        a.nextTurn("01" + "02030000", 0, 34, 0, 0);
        a.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        a.nextTurnDistance(440, 30, 440, METERS);
        check("AR HUD: standard()'s own bar (90) goes to the trap frame too: " + bars, bars.equals(java.util.Arrays.asList(90)));
        bars.clear();
        AaTurns i = new AaTurns(new android.content.Context(), c, new Handler());
        i.car = side();
        i.status(1);
        i.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        i.nextTurnDistance(100, 10, 100, METERS);
        check("standard turns off (the icons): never a bar: " + bars, bars.isEmpty());
        Car.unit = Car.DISTANCE_MILES;
    }

    /**
     * Lanes from the navigation message with every arrow (LaneFrame), from 25 s ahead, with
     * the distance beside them (remain). The frames are the ones a Creta Electric's cluster
     * drew in parked tests.
     */
    static void lanes() {
        final int RIGHT = 2, LEFT = 1, TURN = 4, METERS = 1, S = 1, L = 4, R = 5;
        String frame = Cluster.hex(LaneFrame.of(new int[][][] { { { L }, { S, L }, { S }, { R } }, { { 1 }, { 1, 0 }, { 0 }, { 0 } } }));
        check("lane frame: left (white: two lanes recommended), straight+left as one arrow (0x09 0x0c, straight white, left grey),"
                + " straight and right grey: " + frame,
                frame.equals("f10400010d0303" + "00000000" + "0000000000000000" + "070000" + "090c00" + "010000" + "03"));
        String one = Cluster.hex(LaneFrame.of(new int[][][] { { { L }, { S } }, { { 1 }, { 0 } } }));
        check("one lane recommended: blue (2): " + one, one.startsWith("f1020002"));
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        Handler h = new Handler();
        kmh = 72f;
        AaTurns t = own(h, true);
        t.nextTurn(Dumps.step(7, "Oak Ave", new int[] { L, 1 }, new int[] { S, 1, L, 0 }, new int[] { S, 0 }, new int[] { R, 0 }), 0, 33, 0, 0);
        t.nextTurn("Oak Ave", LEFT, TURN, -1, 0);
        t.nextTurnDistance(900, 45, 900, METERS);
        String g = calls();
        check("lanes 900 m out at 72 km/h: held back (they show from 25 s ahead: 500 m): " + g, !g.contains("lanes") && !g.contains("remain"));
        t.nextTurnDistance(520, 26, 520, METERS);
        g = calls();
        check("500 m (Maps' step): the lanes with the turn's distance beside them: " + g,
                g.endsWith("lanes " + frame + ", remain 500 0 0 0]"));
        t.nextTurnDistance(451, 23, 451, METERS);
        g = calls();
        check("450 m: the distance beside them follows, the lanes aren't resent: " + g, g.contains("remain 450 0 0 0") && !g.contains("lanes"));
        kmh = 18f;
        h.advance(2000);
        t.nextTurnDistance(380, 40, 380, METERS);
        g = calls();
        check("slower (the window would be 200 m): they stay for the step: " + g, g.contains("remain 400 0 0 0") && !g.contains("lanes"));
        t.nextTurn(Dumps.step(8, "Elm St"), 0, 33, 0, 0);
        g = calls();
        check("the next step's message, without lanes: the strip and its distance go at once: " + g,
                g.equals("[lanes f1, remain 65535 15 15 0]"));
        kmh = 72f;
        h.advance(2000);
        t.nextTurn("Elm St", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(1500, 80, 1500, METERS);
        t.nextTurn(Dumps.step(8, "Elm St", new int[] { S, 0 }, new int[] { R, 1 }), 0, 33, 0, 0);
        t.nextTurn("Elm St", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(1200, 60, 1200, METERS);
        g = calls();
        check("lanes 1.2 km out (km): never, whatever the speed: " + g, !g.contains("lanes f102"));
        t.nextTurnDistance(300, 15, 300, METERS);
        g = calls();
        check("300 m: on, 300 beside them: " + g, g.contains("lanes f102") && g.contains("remain 300 0 0 0"));
        t.status(2);
        g = calls();
        check("guidance over: the strip and the distance beside it cleared: " + g, g.contains("lanes f1,") && g.contains("remain 65535 15 15 0"));
        check("remainOf: 999 m, 1000 m as 1.0 km, 2.3 km, 25 km (no tenths from 10), 0.3 mi, 450 ft",
                java.util.Arrays.toString(AaTurns.remainOf(999, Cluster.UNIT_M)).equals("[999, 0, 0, 0]")
                        && java.util.Arrays.toString(AaTurns.remainOf(1000, Cluster.UNIT_M)).equals("[1, 1, 0, 0]")
                        && java.util.Arrays.toString(AaTurns.remainOf(2.3f, Cluster.UNIT_KM)).equals("[2, 1, 3, 0]")
                        && java.util.Arrays.toString(AaTurns.remainOf(25f, Cluster.UNIT_KM)).equals("[25, 1, 15, 0]")
                        && java.util.Arrays.toString(AaTurns.remainOf(0.3f, Cluster.UNIT_MI)).equals("[0, 2, 3, 0]")
                        && java.util.Arrays.toString(AaTurns.remainOf(450f, Cluster.UNIT_FT)).equals("[450, 3, 0, 0]"));
        // the car's own format on, but no navigation message (a recipe that sends no dump): the
        // library's frame, in the lane window with the distance beside it
        c.calls.clear();
        AaTurns nd = own(new Handler(), true);
        nd.nextTurn("Pine Rd", LEFT, TURN, -1, 0);
        nd.nextTurn("02" + "01aabbcc" + "02000000", 0, 34, 0, 0);
        g = calls();
        check("no navigation message, 1 km out: the library's lanes held back: " + g, !g.contains("lanes f102"));
        nd.nextTurnDistance(300, 15, 300, METERS);
        g = calls();
        check("300 m: the library's frame, 300 beside it: " + g,
                g.contains("lanes f102000102" + "0000000000000000000000000000" + "aabbcc") && g.contains("remain 300 0 0 0"));
        // and off, with a navigation message: the library's frame at once, the message's lanes unused
        c.calls.clear();
        AaTurns off = own(new Handler(), true);
        off.standardTurns = false;
        off.nextTurn(Dumps.step(7, "Oak Ave", new int[] { L, 1 }, new int[] { S, 1, L, 0 }), 0, 33, 0, 0);
        off.nextTurn("Oak Ave", LEFT, TURN, -1, 0);
        off.nextTurnDistance(900, 45, 900, METERS);
        off.nextTurn("02" + "01070000" + "02010700", 0, 34, 0, 0);
        g = calls();
        check("the car's own format off: no LaneFrame, no distance beside the lanes, the library's frame as it comes: " + g,
                g.contains("lanes f102000102" + "0000000000000000000000000000" + "0700000107") && !g.contains("remain") && !g.contains("090c"));
        check("lanesSpan: 72 km/h 500, 18 km/h 200, 200 km/h 1000, none 500",
                AaTurns.lanesSpan(72f) == 500 && AaTurns.lanesSpan(18f) == 200 && AaTurns.lanesSpan(200f) == 1000
                        && AaTurns.lanesSpan(Float.NaN) == 500);
        Car.unit = Car.DISTANCE_MILES;
    }

    /** the far card for one maneuver, as nextTurn sets it: "type dir" */
    static String card(int ev, int side, int stepType) {
        AaTurns t = new AaTurns(new android.content.Context(), new Cluster(), new Handler());
        t.event = ev;
        t.stepType = stepType;
        if (ev == AaTurns.ON_RAMP || ev == AaTurns.OFF_RAMP || ev == AaTurns.FORK || ev == AaTurns.FERRY_BOAT || ev == AaTurns.FERRY_TRAIN) t.setRampType(ev, side);
        else t.setTurnType(ev, side);
        return t.displayType + " " + t.direction;
    }

    static void card(String what, int ev, int side, int stepType, String want) {
        String got = card(ev, side, stepType);
        check("cluster card: " + what + (got.equals(want) ? "" : " (got " + got + ")"), got.equals(want));
    }

    /**
     * The far cards from gen5w-garage's cluster-icons (a US Ioniq 5 on 260903, filmed parked):
     * forks the Y cards, exits the ramp leaving, keeps the bear-off cards, merges the S-curve.
     */
    static void clusterIcons() {
        final int RIGHT = 2, LEFT = 1, METERS = 1;
        card("fork right: the Y, right (144)", AaTurns.FORK, RIGHT, 26, "144 0");
        card("fork left: the Y, left (145)", AaTurns.FORK, LEFT, 25, "145 0");
        card("fork with no side: 172", AaTurns.FORK, 3, -1, "172 0");
        card("exit right: the ramp leaving right (173)", AaTurns.OFF_RAMP, RIGHT, 22, "173 30");
        card("exit left: 174", AaTurns.OFF_RAMP, LEFT, 21, "174 330");
        card("exit with no side: 172", AaTurns.OFF_RAMP, 3, -1, "172 0");
        card("on-ramp right: 173, as before", AaTurns.ON_RAMP, RIGHT, 14, "173 30");
        card("on-ramp U-turn left (19): 72", AaTurns.ON_RAMP, LEFT, 19, "72 270");
        card("on-ramp U-turn right (20): 73", AaTurns.ON_RAMP, RIGHT, 20, "73 270");
        card("on-ramp sharp right (18): 68", AaTurns.ON_RAMP, RIGHT, 18, "68 135");
        card("keep right (4): bear right, the road going on (147)", AaTurns.SLIGHT_TURN, RIGHT, 4, "147 30");
        card("keep left (3): 149", AaTurns.SLIGHT_TURN, LEFT, 3, "149 330");
        card("a slight turn (6): 66, as before", AaTurns.SLIGHT_TURN, RIGHT, 6, "66 30");
        card("a slight turn with no dump: 71, as before", AaTurns.SLIGHT_TURN, LEFT, -1, "71 330");
        card("merge right: the S-curve onto the road on the right (81)", AaTurns.MERGE, RIGHT, 28, "81 30");
        card("merge left: 82", AaTurns.MERGE, LEFT, 27, "82 330");
        card("merge with no side: straight", AaTurns.MERGE, 3, 29, "65 0");
        card("train ferry: 176, as the boat", AaTurns.FERRY_TRAIN, 0, -1, "176 0");
        check("turns ahead: fork right 144, left 145; exit left 174; merge right 81, none 65",
                AaTurns.aheadType(AaTurns.FORK, RIGHT, -1) == 144 && AaTurns.aheadType(AaTurns.FORK, LEFT, -1) == 145
                        && AaTurns.aheadType(AaTurns.OFF_RAMP, LEFT, -1) == 174 && AaTurns.aheadType(AaTurns.MERGE, RIGHT, -1) == 81
                        && AaTurns.aheadType(AaTurns.MERGE, 0, -1) == 65);

        // the near view of a keep (no AR HUD): TURN at 45 with the road going on (5), not a bare arrow
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        Handler h = new Handler();
        kmh = 100f;
        AaTurns t = own(h, true);
        t.nextTurn(Dumps.step(4, "I-85 N"), 0, 33, 0, 0);
        t.nextTurn("I-85 N", RIGHT, AaTurns.SLIGHT_TURN, -1, 0);
        t.nextTurnDistance(300, 10, 300, METERS);
        String g = calls();
        check("keep right near: TURN 13 with ahead + right (5) at 45: " + g, g.contains("tbt 13 5 45.0"));
        t.nextTurn(Dumps.step(3, "I-285 W"), 0, 33, 0, 0);
        t.nextTurn("I-285 W", LEFT, AaTurns.SLIGHT_TURN, -1, 0);
        h.advance(2000);
        t.nextTurnDistance(300, 10, 300, METERS);
        g = calls();
        check("keep left near: 8193 at 315: " + g, g.contains("tbt 13 8193 315.0"));
        t.nextTurn(Dumps.step(5, "Oak Ave"), 0, 33, 0, 0);
        t.nextTurn("Oak Ave", LEFT, AaTurns.SLIGHT_TURN, -1, 0);
        h.advance(2000);
        t.nextTurnDistance(300, 10, 300, METERS);
        g = calls();
        check("a plain slight left near: no side streets, as before: " + g, g.contains("tbt 13 0 315.0"));
        Car.unit = Car.DISTANCE_MILES;
    }

    /** {shape, recommended, ...} per lane, left first, as AaDump.lanes reads them */
    static int[][][] laneSet(int[]... lanes) {
        int[][] sh = new int[lanes.length][], rec = new int[lanes.length][];
        for (int k = 0; k < lanes.length; k++) {
            sh[k] = new int[lanes[k].length / 2];
            rec[k] = new int[lanes[k].length / 2];
            for (int j = 0; j < sh[k].length; j++) {
                sh[k][j] = lanes[k][2 * j];
                rec[k][j] = lanes[k][2 * j + 1];
            }
        }
        return new int[][][] { sh, rec };
    }

    /** the library's lane string (event 34) for lanes as laneSet's: per lane 2 (recommended) or 1, then up to three arrows */
    static String laneString(int[]... lanes) {
        StringBuilder b = new StringBuilder(String.format("%02x", lanes.length));
        for (int[] l : lanes) {
            boolean rec = false;
            for (int j = 1; j < l.length; j += 2) rec |= l[j] != 0;
            b.append(rec ? "02" : "01");
            for (int j = 0; j < 3; j++) b.append(String.format("%02x", 2 * j < l.length ? LaneFrame.whole(l[2 * j]) : 0));
        }
        return b.toString();
    }

    /** one step as the library sends it, 300 m out: its frame without and with an AR HUD */
    static void near(String what, String want, String wantAr, int stepType, int ev, int side, int[]... lanes) {
        for (int hud = 0; hud < 2; hud++) {
            c = new Cluster();
            AaTurns t = own(new Handler(), true);
            t.arHud = hud == 1;
            t.nextTurn(Dumps.step(stepType, "X", lanes), 0, 33, 0, 0);
            t.nextTurn(laneString(lanes), 0, 34, 0, 0);
            t.nextTurn("X", side, ev, -1, 0);
            t.nextTurnDistance(300, 10, 300, 1);
            String g = calls();
            check((hud == 1 ? "AR HUD: " : "no AR HUD: ") + what + ": " + g, g.contains((hud == 1 ? wantAr : want) + " "));
        }
    }

    static void hw(String what, int ev, int stepType, String want, int[]... lanes) {
        int[] r = AaTurns.highway(ev, stepType, laneSet(lanes));
        String got = r == null ? "none" : r[0] + " " + r[1];
        check("highway from the lanes: " + what + (got.equals(want) ? "" : " (got " + got + ")"), got.equals(want));
    }

    /**
     * Exits, forks and keep left/right drawn as the lanes say, not as Maps' maneuver type says
     * (event 8 OFF_RAMP, 9 FORK, 14 STRAIGHT; side 1 left, 2 right).
     */
    static void highwayLanes() {
        final int S = 1, SL = 2, SR = 3, L = 4, R = 5, RIGHT = 2, LEFT = 1, METERS = 1;
        // the library's events (the table in the aa-tbt recipes): keeps and slight exits are slight turns
        final int FORK = AaTurns.FORK, OFF = AaTurns.OFF_RAMP, SLIGHT = AaTurns.SLIGHT_TURN,
                KEEP_L = 3, KEEP_R = 4, OFF_SLIGHT_R = 22, OFF_R = 24, FORK_R = 26, TURN_R = 8;
        int[] s = { S, 0 }, sr1 = { SR, 1 }, sl1 = { SL, 1 }, s1 = { S, 1 }, sr = { SR, 0 }, sl = { SL, 0 };
        hw("Maps' fork, one lane of five leaving right: an exit right", FORK, FORK_R, "8 2", s, s, s, s, sr1);
        hw("Maps' exit, two and two split: a fork right", OFF, OFF_R, "9 2", s, s, sr1, sr1);
        hw("an option lane goes on too: three go on, one only leaves: an exit", OFF, OFF_R, "8 2", s, s, new int[] { S, 0, SR, 1 }, sr1);
        hw("three go on (one an option lane), two only leave: an exit", FORK, FORK_R, "8 2", s, s, new int[] { S, 0, SR, 1 }, sr1, sr1);
        hw("left lanes veer left, the rest go on, more of them: an exit left", SLIGHT, KEEP_L, "8 1", sl1, s, s, s);
        hw("two veer left, two veer right: a fork left", SLIGHT, KEEP_L, "9 1", sl1, sl1, sr, sr);
        hw("Maps says exit right, the lanes leave left: left", OFF, OFF_R, "8 1", sl1, s, s);
        hw("keep left past an exit: straight on, the exit right", SLIGHT, KEEP_L, "14 2", s1, s1, new int[] { S, 1, SR, 0 }, sr);
        hw("keep right with the left lanes leaving: straight on, the road left", SLIGHT, KEEP_R, "14 1", sl, s1, s1);
        hw("Maps' exit, its lane straight, the road bends left: Maps'", OFF, OFF_R, "none", sl, sl, s1);
        hw("Maps' exit, the lanes stay on: Maps'", OFF, OFF_R, "none", s1, s1, sr);
        hw("Maps' fork, its lane straight: Maps'", FORK, FORK_R, "none", sl, s1);
        hw("one lane goes on, one leaves: the exit Maps calls it", OFF, OFF_R, "8 2", s, sr1);
        hw("... and the fork Maps calls it", FORK, FORK_R, "9 2", s, sr1);
        hw("the road bends left, one lane of four leaves right: an exit", OFF, OFF_R, "8 2", sl, sl, sl, sr1);
        hw("a lane without arrows isn't another lane: Maps'", OFF, OFF_R, "none", sr1, sr1, new int[] {});
        hw("a lane with an arrow we don't know isn't one either: Maps'", OFF, OFF_R, "none", sr1, sr1, new int[] { 0, 0 });
        hw("keep right into a street's right-turn lane: the intersection", SLIGHT, KEEP_R, "none", s, s, new int[] { R, 1 });
        hw("keep right at a T: the intersection", SLIGHT, KEEP_R, "none", new int[] { L, 0 }, new int[] { R, 1 });
        hw("keep left beside a right-turn lane: the intersection", SLIGHT, KEEP_L, "none", s1, s1, new int[] { R, 0 });
        // two or three lanes: a street's Y-split as much as a highway's
        hw("keep right, S|sr*: the slight turn", SLIGHT, KEEP_R, "none", s, sr1);
        hw("keep right, S|S|sr*: the slight turn", SLIGHT, KEEP_R, "none", s, s, sr1);
        hw("keep right, S|sr*|sr*: the slight turn", SLIGHT, KEEP_R, "none", s, sr1, sr1);
        hw("keep right, an option lane among three: the slight turn", SLIGHT, KEEP_R, "none", s, new int[] { S, 0, SR, 1 }, sr1);
        hw("keep left, sl*|S: the slight turn", SLIGHT, KEEP_L, "none", sl1, s);
        hw("a lane without arrows doesn't make it four", SLIGHT, KEEP_R, "none", s, s, new int[] {}, sr1);
        hw("keep left, S*|sr: straight on, the road right", SLIGHT, KEEP_L, "14 2", s1, sr);
        hw("keep right, one lane of four leaving: an exit", SLIGHT, KEEP_R, "8 2", s, s, s, sr1);
        hw("keep right, one lane of five leaving: an exit", SLIGHT, KEEP_R, "8 2", s, s, s, s, sr1);
        hw("keep right, two and two: a fork", SLIGHT, KEEP_R, "9 2", s, s, sr1, sr1);
        // a branch lane that isn't recommended leaves too
        hw("Maps' fork, two and two, one branch lane recommended: a fork", FORK, FORK_R, "9 2", s, s, sr, sr1);
        hw("... Maps' exit: a fork", OFF, OFF_R, "9 2", s, s, sr, sr1);
        hw("... a keep: a fork", SLIGHT, KEEP_R, "9 2", s, s, sr, sr1);
        hw("three go on, two leave, one of them recommended: an exit", FORK, FORK_R, "8 2", s, s, s, sr, sr1);
        hw("every lane leaves: Maps'", OFF, OFF_R, "none", sr, sr1);
        // Maps' slight exit, or a fork whose text starts "Keep right": slight turns to the library
        hw("a slight exit, one lane goes on, one leaves: the exit Maps calls it", SLIGHT, OFF_SLIGHT_R, "8 2", s, sr1);
        hw("a slight exit, two and two: a fork", SLIGHT, OFF_SLIGHT_R, "9 2", s, s, sr1, sr1);
        hw("a fork as a slight turn, one lane of four leaving: an exit", SLIGHT, FORK_R, "8 2", s, s, s, sr1);
        hw("a slight turn (6) with an exit's lanes: never", SLIGHT, 6, "none", s, s, s, sr1);
        hw("lanes taken lean both ways: Maps'", FORK, FORK_R, "none", sl1, s, sr1);
        hw("every lane recommended: Maps'", OFF, OFF_R, "none", sr1, sr1);
        hw("none recommended: Maps'", OFF, OFF_R, "none", s, sr);
        hw("a city turn: never", AaTurns.TURN, TURN_R, "none", s, new int[] { R, 1 });
        check("no lanes: Maps'", AaTurns.highway(OFF, OFF_R, null) == null);
        check("the log's lanes: left first, * recommended, / within a lane",
                "S|S|S/sr*|sr*".equals(AaTurns.laneText(laneSet(s, s, new int[] { S, 0, SR, 1 }, sr1))) && "none".equals(AaTurns.laneText(null)));
        check("... sharp arrows are hl and hr, not slight's sl and sr: " + AaTurns.laneText(laneSet(new int[] { LaneFrame.SHL, 0 }, sl, sr, new int[] { LaneFrame.SHR, 1 })),
                "hl|sl|sr|hr*".equals(AaTurns.laneText(laneSet(new int[] { LaneFrame.SHL, 0 }, sl, sr, new int[] { LaneFrame.SHR, 1 }))));

        // on the cluster, no AR HUD: Maps sends a fork, the lanes make it an exit
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        Handler h = new Handler();
        kmh = 100f;
        AaTurns t = own(h, true);
        t.nextTurn(Dumps.step(FORK_R, "I-85 N", s, s, s, sr1), 0, 33, 0, 0);
        t.nextTurn("I-85 N", RIGHT, FORK, -1, 0);
        t.nextTurnDistance(300, 10, 300, METERS);
        String g = calls();
        check("no AR HUD: Maps' fork right with one exit lane is the exit's near view (17 at 0): " + g, g.contains("tbt 17 0 0.0"));
        // the next step, its lanes say nothing: Maps' fork
        t.nextTurn(Dumps.step(FORK_R, "I-285 E", s, s), 0, 33, 0, 0);
        t.nextTurn("I-285 E", RIGHT, FORK, -1, 0);
        h.advance(2000);
        t.nextTurnDistance(300, 10, 300, METERS);
        g = calls();
        check("the next step without a recommended lane: Maps' fork (19 at 0): " + g, g.contains("tbt 19 0 0.0"));

        // a street's keep right, which the library calls a slight turn: the lanes' intersection, as before
        String street = AaTurns.laneText(laneSet(s, s, new int[] { R, 1 }));
        t.nextTurn(Dumps.step(KEEP_R, "Elm St", s, s, new int[] { R, 1 }), 0, 33, 0, 0);
        t.nextTurn("Elm St", RIGHT, AaTurns.SLIGHT_TURN, -1, 0);
        h.advance(2000);
        t.nextTurnDistance(300, 10, 300, METERS);
        g = calls();
        check("keep right with lanes " + street + ": a turn (13), not an exit: " + g, g.contains("tbt 13 ") && !g.contains("tbt 17 "));
        // Maps' exit with a straight lane: still the exit
        t.nextTurn(Dumps.step(OFF_R, "Exit 5", sl, sl, s1), 0, 33, 0, 0);
        t.nextTurn("Exit 5", RIGHT, OFF, -1, 0);
        h.advance(2000);
        t.nextTurnDistance(300, 10, 300, METERS);
        g = calls();
        check("Maps' exit right with a straight lane: the exit's near view (17): " + g, g.contains("tbt 17 0 0.0"));
        // staying on past an exit: the log says the near view that's sent
        t.nextTurn(Dumps.step(KEEP_L, "I-75 N", s1, s1, sr), 0, 33, 0, 0);
        t.nextTurn("I-75 N", LEFT, SLIGHT, -1, 0);
        h.advance(2000);
        t.nextTurnDistance(300, 10, 300, METERS);
        g = calls();
        check("staying on: a straight-on turn: " + g, g.contains("tbt 13 "));
        check("... and the log says so: " + t.lastLog, t.lastLog.contains("lanes: event 14 side 2") && t.lastLog.endsWith("near: type 13 dir 0"));

        // the AR HUD: Maps' exit at a two-and-two split is FORK_2 (25) at 90
        c = new Cluster();
        AaTurns a = new AaTurns(new android.content.Context(), c, new Handler());
        a.standardTurns = true;
        a.status(1);
        a.nextTurn(Dumps.step(OFF_R, "GA-400 N", s, s, sr1, sr1), 0, 33, 0, 0);
        a.nextTurn("GA-400 N", RIGHT, OFF, -1, 0);
        a.nextTurnDistance(300, 20, 300, METERS);
        g = calls();
        check("AR HUD: Maps' exit, lanes two and two: FORK_2 (25) at 90: " + g, g.contains("tbt 25 0 90.0 300.0"));

        // whole steps as the library sends them: message, lane string (34), turn, distance
        near("street keep right S|sr*: a slight turn, the road ahead beside it (5)", "tbt 13 5 45.0", "tbt 13 5 45.0", KEEP_R, SLIGHT, RIGHT, s, sr1);
        near("street keep right S|S|sr*: the same", "tbt 13 5 45.0", "tbt 13 5 45.0", KEEP_R, SLIGHT, RIGHT, s, s, sr1);
        near("street keep left sl*|S: slight left", "tbt 13 8193 315.0", "tbt 13 8193 315.0", KEEP_L, SLIGHT, LEFT, sl1, s);
        near("street keep right with a right-turn lane: the turn", "tbt 13 17 90.0", "tbt 13 17 90.0", KEEP_R, SLIGHT, RIGHT, s, s, new int[] { R, 1 });
        near("highway keep right, one lane of five leaving: the exit", "tbt 17 0 0.0", "tbt 17 0 90.0", KEEP_R, SLIGHT, RIGHT, s, s, s, s, sr1);
        near("highway keep right, two and two: the branch", "tbt 19 0 0.0", "tbt 25 0 90.0", KEEP_R, SLIGHT, RIGHT, s, s, sr1, sr1);
        near("keep left past an exit: straight on, the exit beside it", "tbt 13 5 0.0", "tbt 13 5 0.0", KEEP_L, SLIGHT, LEFT, s1, s1, sr);
        near("Maps' fork S|S|sr|sr*: the branch, not an exit", "tbt 19 0 0.0", "tbt 25 0 90.0", FORK_R, FORK, RIGHT, s, s, sr, sr1);
        near("a slight exit S|S|sr*: the exit", "tbt 17 0 0.0", "tbt 17 0 90.0", OFF_SLIGHT_R, SLIGHT, RIGHT, s, s, sr1);
        near("a slight exit, its lane straight, the road bends left: still the exit", "tbt 17 0 0.0", "tbt 17 0 90.0", OFF_SLIGHT_R, SLIGHT, RIGHT, sl, sl, s1);
        // a street's turn onto a highway: Maps says ramp, exit or fork, the lanes taken turn (US-19 South,
        // lanes left | left | straight | straight, drawn as a branch off a road going on)
        final int ON = AaTurns.ON_RAMP, ON_L = 15, OFF_L = 23, FORK_L = 25;
        int[] l1 = { L, 1 }, l0 = { L, 0 }, r1 = { R, 1 }, hl1 = { LaneFrame.SHL, 1 }, hr1 = { LaneFrame.SHR, 1 };
        near("an on-ramp L*|L*|S|S: a left turn, the road ahead beside it", "tbt 13 2049 270.0", "tbt 13 2049 270.0", ON_L, ON, LEFT, l1, l1, s, s);
        near("Maps' exit L*|L*|S|S: the exit", "tbt 18 0 0.0", "tbt 18 0 270.0", OFF_L, OFF, LEFT, l1, l1, s, s);
        near("Maps' fork L*|L*|S|S: the same turn", "tbt 13 2049 270.0", "tbt 13 2049 270.0", FORK_L, FORK, LEFT, l1, l1, s, s);
        near("an on-ramp S|S|R*: a right turn", "tbt 13 17 90.0", "tbt 13 17 90.0", 16, ON, RIGHT, s, s, r1);
        near("an on-ramp with every lane turning: the turn, no other road", "tbt 13 0 270.0", "tbt 13 0 270.0", ON_L, ON, LEFT, l1, l1);
        near("an on-ramp S|S|sr*: the branch without an AR HUD, as before", "tbt 19 0 0.0", "tbt 13 5 45.0", 16, ON, RIGHT, s, s, sr1);
        hw("an on-ramp, its lanes turn left: a turn", ON, ON_L, "4 1", l1, l1, s, s);
        hw("... an option lane counts the way it's taken", ON, 16, "4 2", s, new int[] { S, 0, R, 1 });
        hw("... a slight and a normal arrow taken: a turn", ON, 16, "4 2", s, sr1, r1);
        hw("... only sharp arrows: a sharp turn", ON, 17, "5 1", hl1, s);
        hw("... sharp right", FORK, FORK_R, "5 2", s, hr1);
        hw("an exit with turn arrows: still the exit", OFF, OFF_R, "8 2", s, r1);
        hw("... on the side the lanes go, two lanes of four", OFF, OFF_R, "8 1", l1, l1, s, s);
        hw("an exit beside a left-turn lane, its own lane slight: still the exit", OFF, OFF_R, "8 2", l0, s, sr1);
        hw("a ramp whose lanes turn both ways: Maps'", ON, ON_L, "none", l1, r1);
        hw("a ramp's lane straight on: Maps'", ON, ON_L, "none", l0, s1);
        hw("no lane recommended: Maps'", ON, ON_L, "none", l0, s);
        check("no lanes: Maps' ramp", AaTurns.highway(ON, ON_L, null) == null);
        near("a slight turn (6) S|sr*: a slight turn", "tbt 13 5 45.0", "tbt 13 5 45.0", 6, SLIGHT, RIGHT, s, sr1);

        // the next step's message and lanes come before its turn: the turn on the cluster isn't drawn with them
        for (int hud = 0; hud < 2; hud++) {
            String car = hud == 1 ? "AR HUD: " : "no AR HUD: ";
            c = new Cluster();
            h = new Handler();
            t = own(h, true);
            t.arHud = hud == 1;
            int[][] city = { { L, 0 }, s, { R, 1 } }, exit = { s, s, s, sr1 };
            t.nextTurn(Dumps.step(TURN_R, "Oak Ave", city), 0, 33, 0, 0);
            t.nextTurn(laneString(city), 0, 34, 0, 0);
            t.nextTurn("Oak Ave", RIGHT, AaTurns.TURN, -1, 0);
            t.nextTurnDistance(120, 10, 120, METERS);
            g = calls();
            check(car + "a city right turn, its own lanes: " + g, g.contains("tbt 13 2065 90.0"));
            t.nextTurn(Dumps.step(FORK_R, "I-85 N", exit), 0, 33, 0, 0);
            t.nextTurnDistance(100, 8, 100, METERS);
            g = calls();
            check(car + "the next step's message is in, not its turn: still the right turn, not the exit: " + g,
                    g.contains("tbt 13 0 90.0") && !g.contains("tbt 17 "));
            t.nextTurn(laneString(exit), 0, 34, 0, 0);
            t.nextTurnDistance(90, 7, 90, METERS);
            g = calls();
            check(car + "... and its lanes: still the right turn, without them: " + g, g.contains("tbt 13 0 90.0") && !g.contains("tbt 17 "));
            t.nextTurn("I-85 N", RIGHT, FORK, -1, 0);
            t.nextTurnDistance(300, 10, 300, METERS);
            g = calls();
            check(car + "its turn: the exit from its lanes: " + g, g.contains(hud == 1 ? "tbt 17 0 90.0" : "tbt 17 0 0.0"));
        }
        Car.unit = Car.DISTANCE_MILES;
    }

    static void own(String what, int ev, int side, int icon, int dir, String want) {
        int[] r = AaTurns.ownNear(ev, side, icon, dir);
        String got = r == null ? "none" : r[0] + " " + r[1];
        check("no AR HUD near view: " + what + (got.equals(want) ? "" : " (got " + got + ")"), got.equals(want));
    }

    /** the road line: only when it changes (and every 10 s); Maps' roundabout line without "At the roundabout, " */
    static void roadLine() {
        c = new Cluster();
        Handler h = new Handler();
        AaTurns t = new AaTurns(new android.content.Context(), c, h);
        t.status(1);
        t.nextTurn("At the roundabout, take the 2nd exit", 2, 13, 90, 0);
        check("roundabout line: \"Take the 2nd exit\": " + c.calls, c.calls.get(0).equals("road [Take the 2nd exit]"));
        c.calls.clear();
        t.nextTurn("At the roundabout, take the 2nd exit", 2, 13, 90, 0);
        check("the same line again within 10 s: not resent: " + c.calls, !c.calls.toString().contains("road"));
        h.advance(10000);
        c.calls.clear();
        t.nextTurn("At the roundabout, take the 2nd exit", 2, 13, 90, 0);
        check("after 10 s: sent again: " + c.calls, c.calls.toString().contains("road [Take the 2nd exit]"));
        check("roadText: other text, the prefix alone, another case",
                "Main St".equals(AaTurns.roadText("Main St")) && "At the roundabout, ".equals(AaTurns.roadText("At the roundabout, "))
                        && "Exit onto Main St".equals(AaTurns.roadText("at the roundabout, exit onto Main St")) && AaTurns.roadText(null) == null);
        t.status(2);
        c.calls.clear();
        t.status(1);
        t.nextTurn("At the roundabout, take the 2nd exit", 2, 13, 90, 0);
        check("a new route sends it again: " + c.calls, c.calls.toString().contains("road [Take the 2nd exit]"));
    }

    /**
     * tbt_standard with Android Auto: a TURN's intersection from its lanes, the arrow along the
     * recommended lane; until its lanes come, the plain instruction (LANE_WAIT_M).
     */
    static void laneSideStreets() {
        final int RIGHT = AaTurns.RIGHT, LEFT = AaTurns.LEFT, TURN = AaTurns.TURN, M = AaTurns.MILES_P1;
        AaTurns j = new AaTurns(new android.content.Context(), c, new Handler());
        j.standardTurns = true;
        j.status(1);
        // left | straight | right (recommended) + straight, as the library sends them
        String cross = "03" + "01070000" + "01010000" + "02030100";
        j.nextTurn("S 2 0a00", 0, 33, 0, 0);
        j.nextTurn(cross, 0, 34, 0, 0);
        j.nextTurn("Oak Ave", RIGHT, TURN, -1, 0);
        c.calls.clear();
        j.nextTurnDistance(300, 25, 186, M);
        check("lanes before the turn: left, ahead and right (0x811 = 2065), out right: " + c.calls,
                c.calls.toString().contains("tbt 13 2065 90.0 0.186 "));

        j.nextTurn("S 2 0a01", 0, 33, 0, 0);
        j.nextTurn("Pine St", LEFT, TURN, -1, 0);
        c.calls.clear();
        j.nextTurnDistance(300, 25, 186, M);
        check("no lanes yet, 300 m out: the plain instruction (icon 70, bar off), not the turn without its roads: " + c.calls,
                c.calls.toString().contains("tbt 70 65535 270.0 0.186 0 0 2 0 0"));
        c.calls.clear();
        j.nextTurn("02" + "02070000" + "01010000", 0, 34, 0, 0);
        check("its lanes come: the junction at once, left and ahead (0x801 = 2049): " + c.calls,
                c.calls.toString().contains("tbt 13 2049 270.0 0.186 "));

        j.nextTurn("S 2 0a02", 0, 33, 0, 0);
        j.nextTurn("Elm St", RIGHT, TURN, -1, 0);
        c.calls.clear();
        j.nextTurnDistance(200, 20, 124, M);
        check("a step without lanes doesn't get the last one's: the instruction while it waits: " + c.calls,
                c.calls.toString().contains("tbt 67 65535 90.0 0.124 0 0 2 0 0"));
        c.calls.clear();
        j.nextTurnDistance(140, 14, 87, M);
        check("no lanes by " + AaTurns.LANE_WAIT_M + " m: the turn without side streets: " + c.calls,
                c.calls.toString().contains("tbt 13 0 90.0 "));

        // a T: two lanes left, two right (recommended); Maps says straight on (photo, Ashford Dunwoody)
        j.nextTurn("S 2 0a03", 0, 33, 0, 0);
        j.nextTurn("04" + "01070000" + "01070000" + "02030000" + "02030000", 0, 34, 0, 0);
        j.nextTurn("Ashford Dunwoody", 0, AaTurns.STRAIGHT, -1, 0);
        c.calls.clear();
        j.nextTurnDistance(300, 25, 186, M);
        check("a T with Maps saying straight on: left and right only (0x810 = 2064), the arrow along the highlighted right: " + c.calls,
                c.calls.toString().contains("tbt 13 2064 90.0 "));

        // an on-ramp with lanes (photo, I-285 W): left | straight | right (recommended)
        j.nextTurn("S 2 0a04", 0, 33, 0, 0);
        j.nextTurn("03" + "01070000" + "01010000" + "02030000", 0, 34, 0, 0);
        j.nextTurn("I-285 W", RIGHT, AaTurns.ON_RAMP, -1, 0);
        c.calls.clear();
        j.nextTurnDistance(60, 6, 200, AaTurns.FEET);
        check("an on-ramp with lanes: its intersection too (2065), out right: " + c.calls,
                c.calls.toString().contains("tbt 13 2065 90.0 "));

        j.nextTurn("S 2 0a05", 0, 33, 0, 0);
        j.nextTurn("Birch Rd", RIGHT, TURN, -1, 0);
        j.nextTurn("02" + "01010000" + "02020000", 0, 34, 0, 0);
        c.calls.clear();
        j.nextTurnDistance(150, 15, 93, M);
        check("\"turn right\" with only a slight-right lane: ahead and slight right (5), the arrow at 45: " + c.calls,
                c.calls.toString().contains("tbt 13 5 45.0 "));

        j.nextTurn("S 2 0a06", 0, 33, 0, 0);
        j.nextTurn("Cedar Ln", RIGHT, TURN, -1, 0);
        j.nextTurn("02" + "01070000" + "01010000", 0, 34, 0, 0);
        c.calls.clear();
        j.nextTurnDistance(150, 15, 93, M);
        check("no lane recommended and none to the right: the lanes' roads only (2049), the arrow nearest the turn: " + c.calls,
                c.calls.toString().contains("tbt 13 2049 0.0 "));

        // two maneuvers alike (event, side, road) in two step messages with no maneuver or road of
        // their own (compared whole, stepKey): each its own id and lanes
        j.nextTurn("S 2 0c01", 0, 33, 0, 0);
        j.nextTurn(cross, 0, 34, 0, 0);
        j.nextTurn("Main St", RIGHT, TURN, -1, 0);
        int one = j.turnId;
        j.nextTurnDistance(120, 12, 75, M);
        j.nextTurn("S 2 0c02", 0, 33, 0, 0);
        j.nextTurn("Main St", RIGHT, TURN, -1, 0);
        c.calls.clear();
        j.nextTurnDistance(300, 25, 186, M);
        check("the next maneuver alike, its own message: a new id (" + one + " -> " + j.turnId + "), not the last one's lanes: " + c.calls,
                j.turnId == one + 1 && c.calls.toString().contains("tbt 67 65535 90.0 "));
        j.nextTurn("S 2 0c02", 0, 33, 0, 0);
        j.nextTurn("Main St", RIGHT, TURN, -1, 0);
        check("the same message again: the same maneuver, the same id", j.turnId == one + 1);
        c.calls.clear();
        j.nextTurn(cross, 0, 34, 0, 0);
        check("lanes after its turn: the junction drawn from them at once, no distance update needed: " + c.calls,
                c.calls.toString().contains("tbt 13 2065 90.0 "));
        // real step messages: two maneuvers alike (type 13, Main St) share an id, but the lanes
        // are the message's: the second, without lanes, doesn't get the first one's
        j.nextTurn(Dumps.step(13, "Main St", new int[] { 7, 0 }, new int[] { 1, 0 }, new int[] { 3, 1 }), 0, 33, 0, 0);
        j.nextTurn(cross, 0, 34, 0, 0);
        j.nextTurn("Main St", RIGHT, TURN, -1, 0);
        int alike = j.turnId;
        c.calls.clear();
        j.nextTurnDistance(120, 12, 75, M);
        check("real dumps, the first with lanes: its junction (2065): " + c.calls, c.calls.toString().contains("tbt 13 2065 90.0 "));
        j.nextTurn(Dumps.step(13, "Main St"), 0, 33, 0, 0);
        j.nextTurn("Main St", RIGHT, TURN, -1, 0);
        c.calls.clear();
        j.nextTurnDistance(300, 25, 186, M);
        check("real dumps, the second alike without lanes: the same id (" + alike + " -> " + j.turnId
                + "), the icon with an AR HUD, not the first's 2065: " + c.calls,
                j.turnId == alike && c.calls.toString().contains("tbt 67 65535 90.0 ") && !c.calls.toString().contains("2065"));
        j.arHud = false;
        j.nextTurn(Dumps.step(13, "Main St", new int[] { 7, 0 }, new int[] { 1, 0 }, new int[] { 3, 1 }), 0, 33, 0, 0);
        j.nextTurn(cross, 0, 34, 0, 0);
        j.nextTurn("Main St", RIGHT, TURN, -1, 0);
        j.nextTurnDistance(120, 12, 75, M);
        j.nextTurn(Dumps.step(13, "Main St"), 0, 33, 0, 0);
        j.nextTurn("Main St", RIGHT, TURN, -1, 0);
        c.calls.clear();
        j.nextTurnDistance(300, 25, 186, M);
        check("the same without an AR HUD: the turn with sides 0, not the first's 2065: " + c.calls,
                c.calls.toString().contains("tbt 13 0 90.0 ") && !c.calls.toString().contains("2065"));
        j.arHud = true;
        // lanes late for a turn don't go to the next one with another road
        j.nextTurn("S 2 0d01", 0, 33, 0, 0);
        j.nextTurn("Fir St", RIGHT, TURN, -1, 0);
        j.nextTurn(cross, 0, 34, 0, 0);
        j.nextTurn("Spruce St", RIGHT, TURN, -1, 0);
        c.calls.clear();
        j.nextTurnDistance(120, 12, 75, M);
        check("another road in the same message: the lanes stay Fir St's: " + c.calls, c.calls.toString().contains("tbt 13 0 90.0 "));

        j.standardTurns = false;
        c.calls.clear();
        j.nextTurnDistance(90, 9, 56, M);
        check("the car's own format off: the icons, no intersection: " + c.calls, c.calls.toString().contains("tbt 67 65535 90.0 "));

        lane("a right with slight-right and right lanes: both roads, plus ahead; out at the right",
                AaTurns.laneDiagram("02" + "01020000" + "01030100", 90), 1 | 1 << 2 | 1 << 4, 90);
        lane("a right where the recommended lane is the slight right: out at 45",
                AaTurns.laneDiagram("03" + "01030000" + "02020000" + "01010000", 90), 1 | 1 << 2 | 1 << 4, 45);
        lane("straight on with left and right lanes: all three, out ahead",
                AaTurns.laneDiagram("03" + "01070000" + "02010000" + "01030000", 0), 0x811, 0);
        lane("a sharp left with a straight lane: behind-left and ahead",
                AaTurns.laneDiagram("02" + "02060000" + "01010000", -135), 1 | 1 << 9, -135);
        check("laneDiagram: one road only, or a U-turn arrow besides: none",
                AaTurns.laneDiagram("01" + "02030000", 90) == null && AaTurns.laneDiagram("02" + "01050000" + "02030000", 90) == null);
        check("laneDiagram: no lanes, a bad string, no angle: none",
                AaTurns.laneDiagram(null, 90) == null && AaTurns.laneDiagram("00", 90) == null && AaTurns.laneDiagram("02zz", 90) == null
                        && AaTurns.laneDiagram("02" + "01030000", 90) == null);
        lane("a T, Maps saying straight on: left and right, no road ahead; out along the recommended right",
                AaTurns.laneDiagram("04" + "01070000" + "01070000" + "02030000" + "02030000", 0), 0x810, 90);
        lane("a recommended straight+right lane, Maps saying straight: out ahead, its arrow nearest the instruction",
                AaTurns.laneDiagram("02" + "01070000" + "02010300", 0), 0x811, 0);
        lane("recommended lanes win over the instruction's side: out left",
                AaTurns.laneDiagram("02" + "02070000" + "01030000", 90), 0x810, -90);
        check("roadBit: ahead 1, right 0x10, left 0x800, back 0",
                AaTurns.roadBit(0) == 1 && AaTurns.roadBit(90) == 0x10 && AaTurns.roadBit(-90) == 0x800 && AaTurns.roadBit(180) == 0);
    }

    static void lane(String what, int[] got, int sides, int out) {
        boolean ok = got != null && got[0] == sides && got[1] == out;
        check("laneDiagram: " + what + (ok ? "" : " (got " + (got == null ? "none" : "0x" + Integer.toHexString(got[0]) + " out " + got[1]) + ")"), ok);
    }

    static void stdCase(String what, int ev, int side, int icon, int iconDir, int m, String want) {
        int[] r = AaTurns.standard(ev, side, icon, iconDir, m);
        String got = r[0] + " " + r[1] + " " + r[2];
        check("standard: " + what + (got.equals(want) ? "" : " (got " + got + ", wanted " + want + ")"), got.equals(want));
    }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) fail = 1;
    }

    /**
     * A route that ended leaves nothing behind for the next one on the same connection
     * (ch0iiih's 0.1.56): its turn neither comes back with the next route's first distance
     * nor stands in for its DEPART; and what came before the status goes out with it.
     */
    static void routeState() {
        final int RIGHT = 2, LEFT = 1, TURN = 4, DEPART = 1, METERS = 1;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        AaTurns t = new AaTurns(new android.content.Context(), c, new Handler());
        t.status(1);
        t.nextTurn("First Rd", 0, DEPART, 0, 0);
        t.nextTurn("Main St", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(300, 20, 300, METERS);
        t.status(2);
        c.calls.clear();
        t.nextTurnDistance(150, 10, 150, METERS);
        expect("route over: a distance alone sends nothing");
        t.status(1);
        expect("next route active, nothing of its own yet: nothing sent (not the last route's turn)");
        t.nextTurnDistance(900, 60, 900, METERS);
        expect("its first callback a distance: still nothing (no turn to put it on)");
        t.nextTurn("Second Rd", 0, DEPART, 0, 0);
        expect("its DEPART: the road as the destination line and the no-distance turn (not route 1's right turn and 300 m)",
                "dest 0 [Second Rd]", "tbt 2 65535 0.0 -1.0 0 0 0 254 -2");
        t.nextTurn("Oak Ave", LEFT, TURN, -1, 0);
        expect("its first turn, distance not sent yet: no distance (not route 1's)", "road [Oak Ave]",
                "tbt 70 65535 270.0 -1.0 0 0 0 254 -2", "hud f201460000" + utf16("Oak Ave"));

        c = new Cluster();
        AaTurns u = new AaTurns(new android.content.Context(), c, new Handler());
        u.nextTurn("Oak Ave", LEFT, TURN, -1, 0);
        u.nextTurnDistance(400, 30, 400, METERS);
        u.nextTurnDistance(5000, 600, 0, 0x100 | 3);
        expect("turn, distance and trip before guidance is active: the road name only", "road [Oak Ave]");
        u.status(1);
        check("guidance active: the turn with its distance, the HUD, and the trip go out at once",
                c.calls.size() == 4 && c.calls.get(0).equals("tbt 70 65535 270.0 400.0 0 0 0 32 0")
                        && c.calls.get(1).equals("hud f201460000" + utf16("Oak Ave")) && c.calls.get(2).equals("2c 0 0 400 0 0 0 0 0 0")
                        && c.calls.get(3).startsWith("sub 5.0 0 1 "));
        c.calls.clear();
        u.status(1);
        expect("active again (Android Auto repeats it): nothing resent");
        Car.unit = Car.DISTANCE_MILES;
    }

    /**
     * The HUD list's second icon, in the order the AA library sends a NavigationState: the
     * current turn, its distance, then each turn ahead with its distance, then their end
     * (recipe segment 0x12a8, 0x1146, 0x115e-0x1338, 0x116e). Before, the end only marked the
     * next icon as sent, so it never reached the HUD; and every resend of the current turn
     * (about every 1.3 s) dropped it.
     */
    static void hudNextTurn() {
        final int RIGHT = 2, LEFT = 1, TURN = 4, METERS = 1;
        Car.unit = Car.DISTANCE_KM;
        c = new Cluster();
        AaTurns t = new AaTurns(new android.content.Context(), c, new Handler());
        t.status(1);
        t.nextTurn("Main St", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(800, 60, 800, METERS);
        c.calls.clear();
        t.nextTurn("Oak Ave", LEFT, 64, 270, TURN);
        t.nextTurnDistance(1200, 0, 1200, METERS | 0x200);
        t.nextTurn(null, 0, 67, 0, 1);
        expect("end of the turns ahead: the list, and the HUD list gets the next turn (70)",
                "list {1 70 270 [Oak Ave] [0] 1.2 1}", "hud f202434600" + utf16("Main St"));
        t.nextTurn("Main St", RIGHT, TURN, -1, 0);
        t.nextTurnDistance(790, 59, 790, METERS);
        expect("the same turn again, and its distance: the HUD list keeps the next turn (not resent without it)",
                "tbt 67 65535 90.0 800.0 0 0 0 32 0", "2c 0 0 800 0 0 0 0 0 0",
                "tbt 67 65535 90.0 790.0 0 0 0 32 0", "2c 0 0 790 0 0 0 0 0 0");
        t.nextTurn("Oak Ave", LEFT, TURN, -1, 0);
        expect("a new turn: its road; its frame waits for its own distance (not the last turn's 790 m)", "road [Oak Ave]");
        t.nextTurnDistance(1200, 90, 1200, METERS);
        expect("a new turn: the old next turn goes from the HUD list",
                "tbt 70 65535 270.0 1.2 0 0 1 32 0", "hud f201460000" + utf16("Oak Ave"), "2c 1 2 1 0 0 0 0 0 0");
        Car.unit = Car.DISTANCE_MILES;
    }
}
