package hmgapi.mods.tbt.dipo;

import android.content.Context;
import android.text.format.DateFormat;

import com.tcc.iap2.Iap2NotiMsg;

import java.util.Arrays;
import java.util.Calendar;
import java.util.LinkedHashMap;

import hmgapi.hook.Car;
import hmgapi.hook.Cluster;

/**
 * CarPlay turn-by-turn on the cluster and HUD: a port of the turn-by-turn build's DiPO
 * route guidance manager (e/u, with its route update e/c and maneuver e/v), fed by
 * HMG-API's own iAP2 listener instead of DiPO's, and sending through HMG-API's Cluster API.
 * DiPO's own manager only exists when stepofspec is 999 or more, and stays off.
 *
 * The iPhone sends RouteGuidanceUpdate (120: state, distances, the current maneuver
 * list), RouteGuidanceManeuverUpdate (121: one maneuver by index) and LaneGuidance
 * (122), each for a display component, often field by field. Kept per component as in
 * DiPO. What it sends, as the build did:
 *   - the turn (updateTBTInfo: icon, distance in the phone's units), crossroad name and,
 *     when state is 6, the destination name
 *   - the HUD list (0xF2 frame: icon, next icon, road) and the HUD distance (2C)
 *   - remaining distance and arrival time (updateTBTSubInfo, in the owner's units)
 *   - up to 3 upcoming turns (updateTPTurnList, owner's units) and lanes (0xF1 frame)
 * Never the cluster's alive or operation status: phone guidance doesn't claim the
 * cluster (the cluster doesn't come back from that on these cars).
 * Also from the build: when the source app changes (Apple Maps to Waze, say), what the
 * old app left is cleared and route guidance restarted, so the phone resends all of it.
 * Not ported: DiPO's per-region icon filters (China, Europe, Middle East, Australia,
 * Brazil); on US and Canada cars the build sends every icon.
 * With setting tbt_standard (off by default, shared with Android Auto's AaTurns), the
 * turn near a maneuver goes out in the car navigation's own format instead (standard()),
 * which the AR HUD animates; see docs/ar-hud.md.
 * One thread: every call comes from the same handler.
 */
final class CpTurns {
    final Context context;
    final Cluster cluster;
    /** restarts the phone's route guidance updates (Stop, then Start) on a thread of its own */
    final Runnable restart;
    /** component id -> its route guidance state (DiPO e/u.Al) */
    final LinkedHashMap<Integer, Update> updates = new LinkedHashMap<Integer, Update>();
    /** component id -> maneuver index -> maneuver (DiPO e/u.Am) */
    final LinkedHashMap<Integer, LinkedHashMap<Integer, Maneuver>> maneuvers = new LinkedHashMap<Integer, LinkedHashMap<Integer, Maneuver>>();
    String source;
    /** the last route line logged (logRoute), so an unchanged route isn't logged again */
    String lastRouteLog;
    /** last HUD list sent (type, next, road), so an unchanged one isn't resent */
    int hudType, hudNext;
    String hudRoad;
    /**
     * Setting tbt_standard: within GUIDE_WINDOW of a maneuver, the turn as the car's own
     * navigation sends it (standard()); farther away, and in the HUD's turn list, the icons.
     */
    boolean standardTurns;
    /**
     * Setting tbt_side_streets (with tbt_standard): a TURN near a maneuver carries the side
     * streets of the iPhone's junction (sideStreets()), so the cluster draws the intersection
     * around the arrow as the car's own navigation does in Korea. Off: 0, no roads drawn.
     */
    boolean sideStreets;
    /** the last maneuver line logged, so a resent maneuver isn't logged again */
    String lastLog;
    /**
     * What the main display shows: the component, maneuver index and type last sent with an
     * icon (shownId -1: nothing). A new current maneuver with no icon clears it, so the
     * previous turn doesn't stay up (Apple Maps' "straight, 10 ft" while it guided to an exit).
     */
    int shownId = -1, shownIndex = -1, shownType = -1;
    /** Upcoming rows last supplied by this listener, and the component that selected them. */
    Cluster.Turn[] aheadRows;
    int aheadId = -1;
    /** Most recently observed guidance ownership, used to retire upcoming artwork. */
    boolean ownedGuidance;
    /** The component whose upcoming artwork must retire at the next handoff. */
    int artworkId = -1;
    /**
     * component id -> the current maneuver's index, for a route update that came before that
     * maneuver's details: when they arrive the turn goes out then, instead of at the next route
     * update (none comes while the car stands, so a route started parked stayed blank).
     */
    final LinkedHashMap<Integer, Integer> waiting = new LinkedHashMap<Integer, Integer>();
    /** the car navigation's main-display types (Navigation.DisplayType), as AaTurns sends them */
    static final int TYPE_ARRIVED = 3, TYPE_TURN = 13, TYPE_EXIT_RIGHT = 17, TYPE_EXIT_LEFT = 18, TYPE_FORK = 25,
            TYPE_U_TURN = 31, TYPE_ROUNDABOUT_RIGHT = 32, TYPE_ROUNDABOUT_LEFT = 33;
    /** its destination icons: ahead, on the right, on the left */
    static final int DEST_AHEAD = 112, DEST_RIGHT = 113, DEST_LEFT = 114;
    /** how far before a maneuver the car's navigation switches to its turn format and starts the bar (m) */
    static final int GUIDE_WINDOW = 457;

    CpTurns(Context context, Cluster cluster, Runnable restart) {
        this.context = context;
        this.cluster = cluster;
        this.restart = restart;
    }

    /** RouteGuidanceUpdate (DiPO e/u.c) */
    void routeGuidance(Iap2NotiMsg msg) {
        if (msg == null) return;
        checkArtworkOwner();
        sourceCheck(msg);
        int[] ids = componentIds(msg);
        if (ids == null) {
            for (Integer id : updates.keySet()) readRoute(id, msg);
            return;
        }
        for (int id : ids) readRoute(id, msg);
    }

    void readRoute(int id, Iap2NotiMsg msg) {
        Update u = updates.get(id);
        int[] previous = u != null && u.hasFutureSelection() ? u.list : null;
        if (u == null) {
            u = new Update(id, msg);
            updates.put(id, u);
        } else {
            u.read(id, msg);
        }
        LinkedHashMap<Integer, Maneuver> m = maneuvers.get(id);
        if (u.retiresArtwork) {
            forgetAheadArtwork(m);
            if (artworkId == id) artworkId = -1;
        } else if (m != null && u.hasFutureSelection() && previous != null && previous != u.list) {
            // Retire a departing head and the old successors that left their role.
            // An unrelated head retires the whole old selection, including reused indices.
            // Independently addressed details can arrive before their new selection.
            boolean headChanged = previous[0] != u.list[0];
            boolean newRoute = headChanged && !selectedAhead(previous, u.list[0]);
            for (int k = headChanged ? 0 : 1; k < previous.length; k++) {
                int index = previous[k];
                Maneuver x = m.get(index);
                if (x != null && (k == 0 || newRoute || !selectedAhead(u.list, index))) x.retireArtwork();
            }
        }
        turn(id, u);
    }

    static boolean selectedAhead(int[] list, int index) {
        if (list[0] == index) return false;
        for (int k = 1; k < list.length; k++) {
            if (list[k] == index) return true;
        }
        return false;
    }

    boolean checkArtworkOwner() {
        boolean owns = Car.carPlayGuiding(context);
        if (ownedGuidance && !owns) forgetAllAheadArtwork();
        ownedGuidance = owns;
        return owns;
    }

    static void forgetAheadArtwork(LinkedHashMap<Integer, Maneuver> m) {
        if (m != null) {
            for (Maneuver x : m.values()) x.retireArtwork();
        }
    }

    void forgetAllAheadArtwork() {
        for (LinkedHashMap<Integer, Maneuver> m : maneuvers.values()) forgetAheadArtwork(m);
        artworkId = -1;
    }

    /** the components a RouteGuidanceUpdate is for (item 0); null if it doesn't say */
    static int[] componentIds(Iap2NotiMsg msg) {
        Iap2NotiMsg.Iap2ObjGroup g = msg.getItemGroup();
        if (g == null) return null;
        int[] ids = null;
        for (int k = 0; k < g.getItemCnt(); k++) {
            Iap2NotiMsg.Iap2ObjItem it = g.getObjItem(k);
            if (it == null) return null;
            if (it.getItemParamType() == 5 && it.getItemId() == 0 && it.getItemObjCount() > 0) ids = it.getItemIntArray();
        }
        return ids;
    }

    /**
     * RouteGuidanceManeuverUpdate (DiPO e/u.d): item 0 the components, item 1 the index.
     * Stored under the index the message carries (the build's fix, by Isaac Wisdom: stock
     * wrote the index into a copy and stored every maneuver under -1, so none was found).
     */
    void maneuver(Iap2NotiMsg msg) {
        if (msg == null) return;
        int index = -1;
        int[] ids = null;
        Iap2NotiMsg.Iap2ObjGroup g = msg.getItemGroup();
        if (g != null) {
            int[] found = null;
            boolean whole = true;
            for (int k = 0; k < g.getItemCnt(); k++) {
                Iap2NotiMsg.Iap2ObjItem it = g.getObjItem(k);
                if (it == null) {
                    whole = false;
                    break;
                }
                int id = it.getItemId();
                if (it.getItemObjCount() <= 0 || (id != 0 && id != 1)) continue;
                int[] v = it.getItemIntArray();
                if (v == null || v.length == 0) continue;
                if (id == 0) found = v;
                else index = v[0];
            }
            if (whole) ids = found;
        }
        if (index < 0) return;
        boolean owns = checkArtworkOwner();
        boolean identified = ids != null && ids.length == 1
                && uniqueU16(g, 0) == ids[0] && uniqueU16(g, 1) == index;
        if (ids == null) {
            // a component waiting for this maneuver may have no maneuvers yet (its first route
            // update came first): give it a map, or its turn stays blank until another update
            for (Integer id : waiting.keySet()) {
                if (maneuvers.get(id) == null) maneuvers.put(id, new LinkedHashMap<Integer, Maneuver>());
            }
            for (Integer id : maneuvers.keySet()) readManeuver(id, index, msg, false);
            for (Integer id : maneuvers.keySet().toArray(new Integer[0])) arrived(id, index, false);
            return;
        }
        for (int id : ids) readManeuver(id, index, msg, identified && owns);
        for (int id : ids) arrived(id, index, identified && owns);
    }

    void readManeuver(int id, int index, Iap2NotiMsg msg, boolean retainArtwork) {
        LinkedHashMap<Integer, Maneuver> m = maneuvers.get(id);
        if (m == null) {
            m = new LinkedHashMap<Integer, Maneuver>();
            maneuvers.put(id, m);
        }
        Maneuver x = m.get(index);
        if (x == null) {
            x = new Maneuver(index, msg);
            m.put(index, x);
        } else {
            Update u = updates.get(id);
            boolean current = u != null && u.state != 0 && u.list != null && u.list.length > 0 && u.list[0] == index;
            x.read(index, msg, current);
        }
        if (retainArtwork && x.exitSent) x.aheadExit = x.exit;
    }

    static int uniqueU16(Iap2NotiMsg.Iap2ObjGroup group, int field) {
        int value = -1;
        for (int k = 0; k < group.getItemCnt(); k++) {
            Iap2NotiMsg.Iap2ObjItem item = group.getObjItem(k);
            if (item == null) return -1;
            if (item.getItemId() != field) continue;
            if (value >= 0 || item.getItemParamType() != 5 || item.getItemObjCount() != 1) return -1;
            int[] values = item.getItemIntArray();
            if (values == null || values.length != 1 || values[0] < 0 || values[0] > 65535) return -1;
            value = values[0];
        }
        return value;
    }

    /**
     * A maneuver's details came in: if a route update for that component was waiting for this
     * maneuver (it was the current one, with no details yet), send the turn now. Evergreen's
     * 1.2.0.103 found the same wait in DiPO's own manager.
     */
    void arrived(Integer id, int index, boolean mayRefreshAhead) {
        Integer want = waiting.get(id);
        Update u = updates.get(id);
        if (want != null && want == index) {
            waiting.remove(id);
            turn(id, u);
            return;
        }
        // Refresh only the displays which use a future maneuver. A 121 alone does
        // not select a route, change the current distance, or take over guidance.
        if (!mayRefreshAhead || shownId != id || u == null || !u.hasFutureSelection() || u.list.length < 2
                || shownIndex != u.list[0]) return;
        for (int k = 1; k < u.list.length; k++) {
            if (u.list[k] != index || index == shownIndex) continue;
            if (k == 1) refreshHudAhead(id, u);
            sendAhead(id, u, true);
            return;
        }
    }

    /** LaneGuidance (the build's applyLanes): up to 8 lanes as the cluster's 0xF1 frame */
    void lanes(Iap2NotiMsg msg) {
        Iap2NotiMsg.Iap2ObjGroup g = msg == null ? null : msg.getItemGroup();
        if (g == null) return;
        int[] status = new int[8], a = new int[8], b = new int[8], c = new int[8];
        int n = 0;
        Iap2NotiMsg.Iap2ObjGroup[] lanes = null;
        for (int k = 0; k < g.getItemCnt(); k++) {
            Iap2NotiMsg.Iap2ObjItem it = g.getObjItem(k);
            if (it != null && it.getItemParamType() == 13 && it.getItemId() == 2) lanes = it.getItemGroupArray();
        }
        if (lanes != null) {
            for (int k = 0; k < lanes.length && n < 8; k++) {
                int[] one = laneOne(lanes[k]);
                status[n] = one[0];
                a[n] = one[1];
                b[n] = one[2];
                c[n] = one[3];
                n++;
            }
        }
        byte[] f = new byte[81];
        f[0] = (byte) 0xF1;
        f[1] = (byte) n;
        for (int k = 0; k < n; k++) {
            f[k + 3] = (byte) status[k];
            f[k * 3 + 19] = (byte) a[k];
            f[k * 3 + 20] = (byte) b[k];
            f[k * 3 + 21] = (byte) c[k];
        }
        cluster.laneInfo(f);
    }

    /** one lane: {status (1, or 2 highlighted), up to 3 arrow icons} */
    static int[] laneOne(Iap2NotiMsg.Iap2ObjGroup g) {
        int[] r = new int[4];
        r[0] = 1;
        if (g == null) return r;
        int[] angles = null, highlight = null;
        for (int k = 0; k < g.getItemCnt(); k++) {
            Iap2NotiMsg.Iap2ObjItem it = g.getObjItem(k);
            if (it == null) continue;
            int t = it.getItemParamType();
            if (t != 5 && t != 8) continue;
            int[] v = it.getItemIntArray();
            if (v == null || v.length == 0) continue;
            int id = it.getItemId();
            if (id == 1) {
                if (v[0] == 2) r[0] = 2;
            } else if (id == 2) {
                angles = v;
            } else if (id == 3) {
                highlight = v;
            }
        }
        if (highlight != null && highlight.length > 0) r[0] = 2;
        if (angles != null) {
            int n = 0;
            for (int k = 0; k < angles.length && n < 3; k++) {
                int icon = laneIcon(angles[k]);
                if (icon != 0) r[1 + n++] = icon;
            }
        }
        return r;
    }

    /** a lane angle (degrees, right positive) as the cluster's arrow: 1 straight, 2-4 right, 5 back, 6-8 left */
    static int laneIcon(int a) {
        if (a > 180) a -= 360;
        else if (a < -180) a += 360;
        if (a >= 0) {
            if (a <= 22) return 1;
            if (a <= 67) return 2;
            if (a <= 112) return 3;
            return a <= 157 ? 4 : 5;
        }
        a = -a;
        if (a <= 22) return 1;
        if (a <= 67) return 8;
        if (a <= 112) return 7;
        return a <= 157 ? 6 : 5;
    }

    /** the iAP2 session ended (DiPO e/u.disconnected) */
    void disconnected() {
        reset();
        hudBlank();
        source = null;
    }

    /** route guidance stopped (DiPO e/u.nS: the car's navigation took turn-by-turn back, or state 0) */
    void stop() {
        waiting.clear();
        shownIndex = -1;
        for (Update u : updates.values()) u.hasFreshSelection = false;
        forgetAllAheadArtwork();
        clearAhead(-1);
        hudBlank();
    }

    /** forget every component's state and maneuvers (DiPO e/u.nT) */
    void reset() {
        clearAhead(-1);
        for (LinkedHashMap<Integer, Maneuver> m : maneuvers.values()) {
            if (m != null) m.clear();
        }
        for (Update u : updates.values()) {
            if (u != null) u.clear();
        }
        waiting.clear();
        artworkId = -1;
        // what's shown stays (reset doesn't clear the main display), but no maneuver is the
        // shown one any more: the next maneuver with no icon clears it, even at the same index
        shownIndex = -1;
        shownType = -1;
    }

    /** SourceName (item 19) changed: clear the old app's leftovers and have the phone resend */
    void sourceCheck(Iap2NotiMsg msg) {
        Iap2NotiMsg.Iap2ObjGroup g = msg.getItemGroup();
        if (g == null) return;
        for (int k = 0; k < g.getItemCnt(); k++) {
            Iap2NotiMsg.Iap2ObjItem it = g.getObjItem(k);
            if (it == null || it.getItemId() != 19 || it.getItemParamType() != 10 || it.getItemObjCount() <= 0) continue;
            String[] v = it.getItemStringArray();
            String s = v == null || v.length == 0 ? null : v[0];
            if (s == null || s.length() == 0) continue;
            String was = source;
            source = s;
            if (was == null) Dipo.log("CarPlay: route guidance source " + s);
            if (was == null || was.equals(s)) return;
            Dipo.log("CarPlay: route guidance source changed from " + was + " to " + s + ", clearing turn-by-turn");
            reset();
            hudBlank();
            if (restart != null) new Thread(restart, "hmgapi-cp-rg-restart").start();
            return;
        }
    }

    /** one component's update to the cluster (DiPO e/u.a(Integer, Object), with the build's changes) */
    void turn(Integer id, Update u) {
        if (id < 0 || u == null) return;
        logRoute(id, u);
        if (u.state == 0) {
            waiting.remove(id);
            clearAhead(id);
            hudBlank();
            return;
        }
        int[] list = u.list == null ? null : u.list.clone();
        if (u.state == 6) cluster.destinationName(0, u.destination);
        LinkedHashMap<Integer, Maneuver> m = maneuvers.get(id);
        if (list == null || list.length == 0) {
            waiting.remove(id);
            retireAhead(id);
            return;
        }
        Maneuver x = m == null ? null : m.get(list[0]);
        if (x == null) {
            waiting.put(id, list[0]);
            retireAhead(id);
            return;
        }
        waiting.remove(id);
        int icon = icon(x.type, x.side, x.junction, x.exit, x.exitSent, u.state);
        logTurn(x, icon);
        // StartRoute has no direction: clear the previous app's HUD arrow.
        if (x.type == 11 && icon == 1) hudBlank();
        cluster.crossroadName(x.afterRoad);
        if (icon == 0) {
            clearShown(id, list[0], x.type);
            retireAhead(id);
            return;
        }
        // the distance to it: the phone's own figure (item 11) in its units; without one, its
        // meters (item 10), else the maneuver's own distance (its item 5), in the owner's
        // units; with none of them, wait. A missing distance went out as 0 ("0 ft", issue #24)
        float dist = parse(u.nextStr);
        int unit;
        if (!Float.isNaN(dist)) {
            switch (u.nextUnits) {
                case 0: unit = Cluster.UNIT_KM; break;
                case 1: unit = Cluster.UNIT_MI; break;
                case 3: unit = Cluster.UNIT_YD; break;
                case 4: unit = Cluster.UNIT_FT; break;
                default: unit = Cluster.UNIT_M; break;
            }
        } else {
            int meters = startupMeters(u, x);
            if (meters < 0) {
                if (shownId == id && shownIndex == list[0] && u.hasFutureSelection() && Car.carPlayGuiding(context)) {
                    refreshHudAhead(id, u);
                    sendAhead(id, u, true);
                } else retireAhead(id);
                return;
            }
            unit = meterUnit(meters, Car.distanceUnit(context));
            dist = inUnit(meters, unit);
        }
        // A cached Main update after stop cannot take over the upcoming displays.
        if (u.hasFutureSelection() && artworkId != id) {
            forgetAheadArtwork(maneuvers.get(artworkId));
            artworkId = id;
        }
        shownId = id;
        shownIndex = list[0];
        shownType = x.type;
        int type = icon, dir = 0, bar = 0, sides = 0;
        if (standardTurns) {
            // the phone's distance to this maneuver in meters (item 10), once it has sent one
            int meters = u.hasNext ? u.distNext : -1;
            int[] s = standard(x.type, x.side, x.junction, x.exit, icon, meters);
            type = s[0];
            dir = s[1];
            bar = s[2];
            if (sideStreets && type == TYPE_TURN) sides = sideStreets(x.type, x.junction, x.exitSent, x.exit, x.angles);
        }
        cluster.tbtInfo(type, sides, dir, dist, 0, 0, unit, bar, 0);
        sendHud(icon, id, u);
        sendHudDist(dist, unit);
        sendTrip(u);
        if (u.hasFutureSelection()) sendAhead(id, u, false);
        else retireAhead(id);
    }

    static boolean guiding(Update u) {
        return u.state == 1 || u.state == 6;
    }

    void retireAhead(int id) {
        if (id == shownId && hudNext != 0 && Car.carPlayGuiding(context)) sendHudFrame(hudType, 0, hudRoad);
        clearAhead(id);
    }

    // A newer stock or Android Auto update can already own the same list. Forget
    // the old CarPlay rows at that boundary without sending a late blank.
    void clearAhead(int id) {
        if (aheadRows == null || (id >= 0 && id != aheadId)) return;
        aheadRows = null;
        aheadId = -1;
        if (Car.carPlayGuiding(context)) cluster.turnList(new Cluster.Turn[0]);
    }

    /** the phone's formatted distance (item 11) as a number; NaN when absent or not a number */
    static float parse(String s) {
        if (s == null || s.length() == 0) return Float.NaN;
        try {
            float f = Float.parseFloat(s);
            return Float.isInfinite(f) || f < 0f ? Float.NaN : f;
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    /**
     * Meters to the maneuver when the phone sent no formatted distance (item 11): the route's
     * (item 10) if it sent one, else the maneuver's own (its item 5) if that carried one, else
     * -1 (wait). From ch0iiih/HMG_Phone_Projection_TBT's startupMeters (0.1.47, 0.1.57).
     */
    static int startupMeters(Update u, Maneuver x) {
        if (u.hasNext && u.distNext >= 0) return u.distNext;
        if (x.hasDistance && x.distance >= 0) return x.distance;
        return -1;
    }

    /** the unit for meters in the owner's units (Settings): ft / mi with miles, else m / km, as the turns ahead */
    static int meterUnit(int m, int owner) {
        if (owner == Car.DISTANCE_MILES) return m < 161 ? Cluster.UNIT_FT : Cluster.UNIT_MI;
        return m >= 1000 ? Cluster.UNIT_KM : Cluster.UNIT_M;
    }

    static float inUnit(int m, int unit) {
        if (unit == Cluster.UNIT_FT) return m * 3.28084f;
        if (unit == Cluster.UNIT_MI) return m / 1609f;
        if (unit == Cluster.UNIT_KM) return m / 1000f;
        return m;
    }

    /**
     * The current maneuver has no icon: if the main display still shows another maneuver of
     * this component, clear it and the HUD (once). The same maneuver losing its icon (an update
     * without its optional exit angle, say) keeps what it showed.
     */
    void clearShown(int id, int index, int type) {
        if (shownId != id || (shownIndex == index && shownType == type)) return;
        Dipo.log("CarPlay: maneuver type " + type + " has no icon, clearing the previous turn");
        shownId = -1;
        shownIndex = -1;
        shownType = -1;
        cluster.tbtInfo(0, 0, 0f, 0f, -1, 0, 0, 0, -1);
        hudBlank();
    }

    /**
     * A highway exit with no side (ManeuverType 8, "off ramp"): the exit angle's side when it
     * has one, else the side traffic keeps to (right, or left in left-hand traffic).
     * 1 right, -1 left. From Evergreen 1.2.0.108 (its exitSide), where Apple Maps sent the
     * highway exits of a US EV6 drive this way.
     */
    static int exitSide(int side, int exit) {
        int a = ((exit % 360) + 360) % 360;
        if (a >= 5 && a <= 175) return 1;
        if (a >= 185 && a <= 355) return -1;
        return side == 1 ? -1 : 1;
    }

    /**
     * The cluster icon for a maneuver: iAP2 ManeuverType, driving side (0 right-hand
     * traffic, 1 left), junction type (0 intersection, 1 roundabout) and exit angle, as
     * the turn-by-turn build maps them (0: nothing to show). In left-hand traffic a
     * roundabout's icon is from the car's clockwise set (192-203), here, so the turn, the
     * HUD list, the turns ahead and the car's own format all draw the same circulation.
     */
    static int icon(int type, int side, int junction, int exit, int state) {
        return icon(type, side, junction, exit, false, state);
    }

    /**
     * exitSent: the phone sent the exit angle (item 10), so an exit of 0 is "straight on" and not
     * "no angle" (the parser resets it to 0 on every update): at a roundabout that's its
     * straight-on exit, not a plain straight arrow.
     */
    static int icon(int type, int side, int junction, int exit, boolean exitSent, int state) {
        int i = tableIcon(type, side, junction, exit, exitSent, state);
        return side == 1 ? clockwise(i) : i;
    }

    /**
     * A counterclockwise roundabout icon (96-107) as its clockwise twin (192-203, + 96), for
     * left-hand traffic; any other icon as it is. 106 (twin 202, the loading spinner on the
     * Creta Electric) is never made.
     */
    static int clockwise(int icon) {
        return icon >= 96 && icon <= 107 && roundaboutDir(icon) >= 0 ? icon + 96 : icon;
    }

    /** icon(), in the counterclockwise set (the build's table, and the fallbacks added to it) */
    private static int tableIcon(int type, int side, int junction, int exit, boolean exitSent, int state) {
        switch (type) {
            // Ordinary left/right types carry the direction even when the optional
            // exit angle is absent (the parser resets it to zero on every update).
            case 20:  // left at the end of the road: a left turn
            case 1:   // left turn
                if (junction == 0 && exit == -120) return 69;
                if ((side == 0 || side == 1) && junction == 0 && (exit == -90 || exit == 0)) return 70;
                if (junction == 0 && exit == -60) return 71;
                if (junction == 0 && exit == -45) return 145;
                if (side == 1 && junction == 1 && exit == -120) return 104;
                if (side == 1 && junction == 1 && exit == -90) return 105;
                if (side == 1 && junction == 1 && exit == -30) return 107;
                return 0;
            case 21:  // right at the end of the road: a right turn
            case 2:   // right turn
                if (junction == 0 && exit == 60) return 66;
                if ((side == 0 || side == 1) && junction == 0 && (exit == 90 || exit == 0)) return 67;
                if (junction == 0 && exit == 120) return 68;
                if (side == 0 && junction == 1 && exit == 0) return 96;
                if (side == 1 && junction == 1 && exit == 0) return 97;
                if (side == 1 && junction == 1 && exit == 90) return 99;
                if (side == 1 && junction == 1 && exit == 120) return 100;
                if (side == 1 && junction == 1 && exit == 180) return 102;
                if (side == 0 && junction == 0 && exit == 45) return 144;
                return 0;
            case 3:   // straight
                return (side == 0 || side == 1) && junction == 0 && exit == 0 ? 65 : 0;
            case 26:  // U-turn when possible: a U-turn
            case 4:   // U-turn
                if (side == 0 && junction == 0) return 72;
                if (side == 1 && junction == 0) return 73;
                return 0;
            case 8:   // off ramp, no side given: the side from exitSide()
                if ((side != 0 && side != 1) || junction != 0) return 0;
                return exitSide(side, exit) > 0 ? 81 : 82;
            case 13:  // keep left / right: a fork, as 52/53
                return (side == 0 || side == 1) && junction == 0 ? 174 : 0;
            case 14:
                return (side == 0 || side == 1) && junction == 0 ? 173 : 0;
            case 5:
            case 9:
                return side == 0 && junction == 0 && exit == 0 ? 172 : 0;
            // enter / exit a roundabout: the exit's icon from its angle, with or without the
            // junction flag (Kakao Navi sends neither), an angle of 0 the phone sent included
            // (straight on through it); straight (65) only with no angle, so the text and
            // distance stay live (it showed nothing). ch0iiih's 0.1.58
            case 6:
            case 7:
                return exit == 0 && !exitSent ? 65 : roundaboutIcon(exit);
            case 12: {   // arrive; state 2 (arrived): 3
                int i = side == 0 && junction == 0 ? 112 : 0;
                return state == 2 ? 3 : i;
            }
            case 11:  // departure: NO_INFO, not a turn inferred from missing geometry
                return (side == 0 || side == 1) && junction == 0 && exit == 0 ? 1 : 0;
            case 15: return side == 0 && junction == 0 && exit == 0 ? 176 : 0;
            case 19: return side == 0 && junction == 1 && exit == -180 ? 102 : 0;
            // highway off-ramps: with or without an exit angle, either traffic side (the build
            // took only exit 0 in right-hand traffic, so an exit with an angle showed nothing)
            case 22: return (side == 0 || side == 1) && junction == 0 ? 82 : 0;
            case 23: return (side == 0 || side == 1) && junction == 0 ? 81 : 0;
            case 24: return side == 0 && junction == 0 && exit == 0 ? 114 : 0;
            case 25: return side == 0 && junction == 0 && exit == 0 ? 113 : 0;
            case 28: return side == 0 && junction == 1 && exit == 135 ? 100 : 0;
            case 29: return side == 0 && junction == 1 && exit == 90 ? 99 : 0;
            case 31:
                if (side == 0 && junction == 1 && exit == 0) return 97;
                if (side == 1 && junction == 1 && exit == 0) return 96;
                return 0;
            case 32: return side == 0 && junction == 1 && exit == -45 ? 104 : 0;
            case 33: return side == 0 && junction == 1 && exit == -90 ? 105 : 0;
            case 34: return side == 0 && junction == 1 && exit == -135 ? 104 : 0;
            case 35: return side == 0 && junction == 1 && exit == -180 ? 102 : 0;
            // sharp and slight turns: the type says which; an exit angle other than the
            // build's exact ones showed nothing (sharp left at -130, say)
            case 47:
                if (junction == 0 && exit == -30) return 71;
                return junction == 0 ? 69 : 0;
            case 48:
                if (junction == 0 && exit == 30) return 66;
                return junction == 0 ? 68 : 0;
            case 49: return junction == 0 ? 71 : 0;
            case 50: return junction == 0 ? 66 : 0;
            case 52: return (side == 0 || side == 1) && junction == 0 ? 174 : 0;
            case 53: return (side == 0 || side == 1) && junction == 0 ? 173 : 0;
            default: return 0;
        }
    }

    /**
     * One line per maneuver in HMG-API's log: the iAP2 maneuver and its icon (0: nothing goes
     * to the cluster for it), and with standard turns what goes out near it. Numbers only, no
     * road names; the phone resends a maneuver field by field, so a line equal to the last one
     * isn't logged again. Issue #24: with Google Maps nothing reached the cluster, and the log
     * couldn't say whether its maneuvers had no icon or never came.
     */
    void logTurn(Maneuver x, int icon) {
        String s = "CarPlay turn: type " + x.type + " side " + x.side + " junction " + x.junction + " exit ";
        if (standardTurns) {
            // the junction's angles are logged whether side streets are on or not: which apps send them
            s += (x.exitSent ? String.valueOf(x.exit) : "none")
                    + " angles " + (x.angles == null ? "none" : java.util.Arrays.toString(x.angles));
        } else {
            s += x.exit;
        }
        s += " -> icon " + icon;
        if (standardTurns) {
            int[] n = standard(x.type, x.side, x.junction, x.exit, icon, GUIDE_WINDOW);
            s += ", near: type " + n[0] + " dir " + n[1];
            if (n[0] == TYPE_TURN) {
                s += " sides 0x" + Integer.toHexString(sideStreets(x.type, x.junction, x.exitSent, x.exit, x.angles))
                        + (sideStreets ? "" : " (off)");
            }
        }
        if (s.equals(lastLog)) return;
        lastLog = s;
        Dipo.log(s);
    }

    /**
     * One line when a component's route changes: its state (RouteGuidanceState: 0 none, 1
     * active, 2 arrived, 3 loading, 4 locating, 5 rerouting, 6 proceed to route), the
     * current maneuver's index, whether its details have come, how many maneuvers the list
     * has, and whether the phone sent a distance to it. Numbers only.
     */
    void logRoute(Integer id, Update u) {
        int[] list = u.list;
        LinkedHashMap<Integer, Maneuver> m = maneuvers.get(id);
        String now;
        if (list == null || list.length == 0) {
            now = "no maneuver";
        } else {
            now = "maneuver " + list[0] + (m != null && m.get(list[0]) != null ? "" : " (no details yet)") + " of " + list.length;
        }
        String s = "CarPlay route: component " + id + " state " + u.state + ", " + now + ", distance "
                + (u.nextStr == null || u.nextStr.length() == 0 ? "none" : "sent");
        if (s.equals(lastRouteLog)) return;
        lastRouteLog = s;
        Dipo.log(s);
    }

    /**
     * {type, direction, bar} for the main display, as the car's navigation sends them (the same
     * format as AaTurns.standard(), docs/cluster-turns.md): within GUIDE_WINDOW of a maneuver
     * its type (TURN with the angle in 45 degree steps, U_TURN, FORK_2, EXIT_*, roundabout) and
     * the distance bar, (100 - progress) / 10, at least 1, sent x10; farther away the icon with
     * the bar off; destinations as their icons, ARRIVED within 20 m.
     * type, side, junction, exit: the iAP2 maneuver (ManeuverType, driving side 0 right-hand
     * traffic / 1 left, junction 0 intersection / 1 roundabout, exit angle in degrees, right
     * positive, 0 when absent); icon: its icon (icon()); meters: the distance to it, -1 unknown.
     */
    static int[] standard(int type, int side, int junction, int exit, int icon, int meters) {
        if (icon < 64) return new int[] { icon, 0, 0 };   // ARRIVED (state 2), departure's NO_INFO
        if (icon == DEST_AHEAD || icon == DEST_RIGHT || icon == DEST_LEFT) {
            if (meters >= 0 && meters < 20) return new int[] { TYPE_ARRIVED, 0, 0 };
            return new int[] { icon, 0, 0 };
        }
        if (meters < 0 || meters > GUIDE_WINDOW) return new int[] { icon, 0, 0 };
        int bar = Math.max(1, Math.min(9, meters * 10 / GUIDE_WINDOW)) * 10;
        // a roundabout exit icon: its exit's direction. 32 draws a counterclockwise roundabout
        // (right-hand traffic), 33 a clockwise one (measured on a US Ioniq 5, issue #19)
        int r = roundaboutDir(icon);
        if (r >= 0) return new int[] { side == 1 ? TYPE_ROUNDABOUT_LEFT : TYPE_ROUNDABOUT_RIGHT, r, bar };
        switch (type) {
            case 3:            // straight ahead
                return new int[] { TYPE_TURN, 0, bar };
            case 1:            // left turn: the exit angle's step, if it has one
            case 20:
                return new int[] { TYPE_TURN, turnDir(exit, false), bar };
            case 2:            // right turn
            case 21:
                return new int[] { TYPE_TURN, turnDir(exit, true), bar };
            case 49:           // slight left / right
                return new int[] { TYPE_TURN, 315, bar };
            case 50:
                return new int[] { TYPE_TURN, 45, bar };
            case 47:           // sharp left / right
                return new int[] { TYPE_TURN, 225, bar };
            case 48:
                return new int[] { TYPE_TURN, 135, bar };
            case 4:            // U-turn: toward the middle of the road
            case 26:
                return new int[] { TYPE_U_TURN, side == 1 ? 90 : 270, bar };
            case 52:           // change highway left / right, keep left / right: a fork
            case 13:
                return new int[] { TYPE_FORK, 270, bar };
            case 53:
            case 14:
                return new int[] { TYPE_FORK, 90, bar };
            case 8:            // off ramp: the side icon() gave it
                return icon == 82 ? new int[] { TYPE_EXIT_LEFT, 270, bar } : new int[] { TYPE_EXIT_RIGHT, 90, bar };
            case 22:           // highway off-ramp left / right
                return new int[] { TYPE_EXIT_LEFT, 270, bar };
            case 23:
                return new int[] { TYPE_EXIT_RIGHT, 90, bar };
            default:           // on-ramps, ferries: the icon, with the bar
                return new int[] { icon, 0, bar };
        }
    }

    /**
     * The side streets (updateTBTInfo's 16-bit sideStreet) for a TURN at an intersection, from
     * the iPhone's junction: one bit per road leaving it, the exit included, as the car's own
     * navigation sets them (libExSLNavi SetSideStreetBit; Korean cars' 4-way crossroad is 0x811:
     * ahead, right, left). 0 (no roads drawn) unless every part is there and agrees: an
     * intersection (junction 0), an exit angle this update carried on the maneuver's side
     * (|exit| <= 22 going straight), and junction angles all in -180..180.
     * type: iAP2 ManeuverType (1/20/47/49 left, 2/21/48/50 right, 3 straight); exit and angles
     * in degrees, right positive.
     * Sector algorithm after ch0iiih/HMG_Phone_Projection_TBT PhoneJunction (AGPL-3.0), itself
     * adapted from BeegSchmooze/Lambda-Carplay-AA-Bridge LeafiaCpTurn (GPL-3.0).
     */
    static int sideStreets(int type, int junction, boolean exitSent, int exit, int[] angles) {
        if (junction != 0 || !exitSent || angles == null || angles.length == 0 || exit < -180 || exit > 180) return 0;
        boolean left = type == 1 || type == 20 || type == 47 || type == 49;
        boolean right = type == 2 || type == 21 || type == 48 || type == 50;
        if (left ? exit >= 0 : right ? exit <= 0 : type != 3 || Math.abs(exit) > 22) return 0;
        int roads = roadBit(exit);
        for (int a : angles) {
            if (a < -180 || a > 180) return 0;
            roads |= roadBit(a);
        }
        return roads;
    }

    /**
     * A road's side-street bit, from its angle (degrees clockwise from straight ahead): bit 0
     * ahead (within 12 degrees), bits 1-7 the right side and 8-14 the left in 22.5 degree
     * sectors from 12 and 192 degrees, none for the road behind (169-192, the one we come in on).
     */
    static int roadBit(int angle) {
        int cw = ((angle % 360) + 360) % 360;
        if (cw < 12 || cw > 348) return 1;
        int lo = 12, bit = 1;
        for (int k = 0; k < 15; k++) {
            int hi = lo + (k % 2 == 0 ? 22 : 23);
            if (k != 7) {
                if (cw >= lo && cw < hi) return 1 << bit;
                bit++;
            }
            lo = hi;
        }
        return 0;
    }

    /**
     * A turn's direction from its exit angle, in 45 degree steps (right 45/90/135, left
     * 315/270/225); a plain right or left (90/270) when the angle is absent or points the
     * other way.
     */
    static int turnDir(int exit, boolean right) {
        int plain = right ? 90 : 270;
        if (exit == 0) return plain;
        int a = ((exit % 360) + 360) % 360;
        int d = ((a + 22) / 45) * 45 % 360;
        if (right) return d >= 45 && d <= 135 ? d : plain;
        return d >= 225 && d <= 315 ? d : plain;
    }

    /**
     * A roundabout exit icon's direction, as AaTurns.roundabout() pairs them (the car's icons,
     * one per 45 degrees: 96 straight on, 97, 99, 100, 102, 104, 105, 107; 192-203 the
     * clockwise set); -1 for any other icon.
     */
    static int roundaboutDir(int icon) {
        int i = icon >= 192 && icon <= 203 ? icon - 96 : icon;
        switch (i) {
            case 96: return 0;
            case 97: return 45;
            case 99: return 90;
            case 100: return 135;
            case 102: return 180;
            case 104: return 225;
            case 105: return 270;
            case 107: return 315;
            default: return -1;
        }
    }

    /** an upcoming turn's icon (HUD list and turn list): 65 straight, 66-68 right, 69-71 left, 72/73 U-turn, the rest as icon() */
    static int aheadIcon(int type, int side, int junction, int exit) {
        return aheadIcon(type, side, junction, exit, false);
    }

    static int aheadIcon(int type, int side, int junction, int exit, boolean exitSent) {
        if (type == 1) {
            if (exit == -120 && junction == 0) return 69;
            if (exit == -90 && side == 0 && junction == 0) return 70;
            if (exit == -60 && junction == 0) return 71;
            return 70;
        }
        if (type == 2) {
            if (exit == 60 && junction == 0) return 66;
            if (exit == 90 && side == 0 && junction == 0) return 67;
            if (exit == 120 && junction == 0) return 68;
            return 67;
        }
        if (type == 3) return 65;
        if (type == 4) return side == 0 ? 72 : 73;
        // the rest as the turn itself (slight, sharp, end of the road, keep left/right, ramps,
        // roundabouts, destinations); straight (65) without one. Never 64: the cluster draws
        // its loading spinner for it, in the turn list and the HUD list (AaTurns.aheadType).
        // ch0iiih's 0.1.58
        int i = icon(type, side, junction, exit, exitSent, 1);
        return i >= 64 ? i : 65;
    }

    /**
     * A roundabout exit's icon from its angle (degrees, right positive), one per 45 degrees
     * as roundaboutDir() pairs them: 96 straight on, 97, 99 right, 100, 102 back, 104, 105
     * left, 107.
     */
    static int roundaboutIcon(int exit) {
        int a = ((exit % 360) + 360) % 360;
        int[] icons = { 96, 97, 99, 100, 102, 104, 105, 107 };
        return icons[(a + 22) / 45 % 8];
    }

    /** the HUD's list frame (0xF2): count, this icon, the next turn's icon, 0, road after this turn (UTF-16LE) */
    void sendHud(int type, Integer id, Update u) {
        if (type < 64) return;
        String road = "";
        LinkedHashMap<Integer, Maneuver> m = maneuvers.get(id);
        int[] list = u == null ? null : u.list;
        if (m != null && list != null && list.length > 0) {
            Maneuver x = m.get(list[0]);
            if (x != null && x.afterRoad != null) road = x.afterRoad;
        }
        sendHudFrame(type, hudAhead(u, m), road);
    }

    void refreshHudAhead(Integer id, Update u) {
        if (hudType >= 64 && hudRoad != null) sendHudFrame(hudType, hudAhead(u, maneuvers.get(id)), hudRoad);
    }

    static int hudAhead(Update u, LinkedHashMap<Integer, Maneuver> maneuvers) {
        if (u == null || !u.hasFutureSelection() || u.list.length < 2 || u.list[1] == u.list[0]
                || maneuvers == null) return 0;
        Maneuver next = maneuvers.get(u.list[1]);
        // Unlike the typed row, the HUD icon carries no quantity. An
        // independently recognizable turn need not wait for its interval.
        if (isUpcoming(next) || (next != null && next.hasType && next.aheadDistance < 0
                && icon(next.type, next.side, next.junction, next.aheadAngle(), next.aheadExit != null, 1) >= 64))
            return next.artworkIcon();
        return 0;
    }

    void sendHudFrame(int type, int next, String road) {
        if (hudType == type && hudNext == next && hudRoad != null && hudRoad.equals(road)) return;
        byte[] r;
        try {
            r = road.getBytes("UTF-16LE");
        } catch (java.io.UnsupportedEncodingException e) {
            return;
        }
        int n = Math.min(r.length, 78);
        byte[] f = new byte[n + 5];
        f[0] = (byte) 0xF2;
        f[1] = (byte) (next != 0 ? 2 : 1);
        f[2] = (byte) type;
        f[3] = (byte) next;
        System.arraycopy(r, 0, f, 5, n);
        Dipo.log("CarPlay: hud list type " + type + " next " + next);
        cluster.turnListNew(f);
        hudType = type;
        hudNext = next;
        hudRoad = road;
    }

    /** the HUD's distance (updateTBTSubInfo2C: unit, tenths for km/mi, whole up to 4095) */
    void sendHudDist(float f, int unit) {
        if (f < 0f || unit < 0 || unit > 4) return;
        int whole = (int) f;
        if (whole > 4095) whole = 4095;
        int tenths = 0;
        if (unit == Cluster.UNIT_KM || unit == Cluster.UNIT_MI) {
            tenths = (int) ((f - whole) * 10f + 0.5f);
            if (tenths < 0) tenths = 0;
            if (tenths > 9) tenths = 9;
        }
        cluster.tbtSubInfo2C(unit, tenths, whole, 0, 0, 0, 0, 0, 0);
    }

    /** HUD list and extras cleared (the build's sendHudBlank) */
    void hudBlank() {
        cluster.tbtSubInfo2C(0, 0, 0, 0, 0, 0, 0, 0, 0);
        byte[] lanes = new byte[81];
        lanes[0] = (byte) 0xF1;
        cluster.laneInfo(lanes);
        hudType = -1;
        hudNext = 0;
        hudRoad = null;
        byte[] empty = { (byte) 0xF2 };
        cluster.turnListNew(empty);
        cluster.turnListNew(empty);
    }

    /**
     * Remaining distance and arrival time (updateTBTSubInfo). Distance in the owner's
     * units (Settings), else the phone's. Arrival: a clock time (seconds since 2001 or
     * 1970) or, failing that, now + the time remaining (up to a week).
     */
    void sendTrip(Update u) {
        int d = u.distLeft, units = u.distLeftUnits;
        int whole = 0, tenths = 0, unit = Cluster.UNIT_M;
        if (d > 0) {
            whole = d;
            int owner = Car.distanceUnit(context);
            if (owner == Car.DISTANCE_KM) units = d < 1000 ? 2 : 0;
            else if (owner == Car.DISTANCE_MILES) units = d < 161 ? 4 : 1;
            switch (units) {
                case 0:
                    whole = d / 1000;
                    tenths = (d % 1000) / 100;
                    unit = Cluster.UNIT_KM;
                    break;
                case 1: {
                    int t = d * 10 / 1609;
                    tenths = t % 10;
                    whole = t / 10;
                    unit = Cluster.UNIT_MI;
                    break;
                }
                case 2:
                    break;
                case 3:
                    whole = d * 1094 / 1000;
                    unit = Cluster.UNIT_YD;
                    break;
                case 4:
                    whole = d * 3281 / 1000;
                    unit = Cluster.UNIT_FT;
                    break;
                default:
                    if (d >= 1000) {
                        whole = d / 1000;
                        tenths = (d % 1000) / 100;
                        unit = Cluster.UNIT_KM;
                    }
                    break;
            }
        }
        int hour = -1, minute = -1, timeType = -1, timeFormat;
        Calendar cal = null;
        long eta = u.eta;
        if (eta < 500000000L) {
            long left = u.timeLeft;
            if (left > 0 && left <= 604800L) {
                cal = Calendar.getInstance();
                cal.add(Calendar.SECOND, (int) left);
            }
        } else {
            if (eta < 1500000000L) eta += 978307200L;   // Apple's 2001 epoch
            cal = Calendar.getInstance();
            cal.setTimeInMillis(eta * 1000L);
        }
        if (cal != null) {
            hour = cal.get(Calendar.HOUR_OF_DAY);
            minute = cal.get(Calendar.MINUTE);
            timeType = 1;
            timeFormat = context == null || DateFormat.is24HourFormat(context) ? 2 : 1;
        } else {
            timeFormat = -1;
        }
        if (d <= 0 && timeType < 0) return;
        cluster.tbtSubInfo(whole + tenths / 10f, d > 0 ? 0 : -1, unit, hour, minute, timeType, timeType < 0 ? -1 : timeFormat, 0f, -1, 0);
    }

    static boolean isUpcoming(Maneuver x) {
        return x != null && x.hasType && x.aheadDistance > 0;
    }

    /** Up to 3 upcoming turns, each with its own interval (item 5), in the owner's units. */
    void sendAhead(Integer id, Update u, boolean changedOnly) {
        int[] list = u.list;
        LinkedHashMap<Integer, Maneuver> m = maneuvers.get(id);
        if (m == null || list.length <= 1) {
            clearAhead(-1);
            return;
        }
        int owner = Car.distanceUnit(context);
        Cluster.Turn[] turns = new Cluster.Turn[Math.min(3, list.length - 1)];
        int n = 0;
        for (int k = 1; k < list.length && n < turns.length; k++) {
            Maneuver x = m.get(list[k]);
            if (list[k] == list[0] || !isUpcoming(x)) continue;
            Cluster.Turn t = new Cluster.Turn();
            t.type = x.artworkIcon();
            t.direction = 0;
            t.traffic = 0;
            t.no = n + 1;
            t.name = x.hasAheadRoad && x.afterRoad != null ? x.afterRoad : "";
            t.exitNumber = "";
            int d = x.aheadDistance;
            float f = d;
            int unit = Cluster.UNIT_M;
            if (owner == Car.DISTANCE_KM) {
                if (d >= 1000) {
                    unit = Cluster.UNIT_KM;
                    f = d / 1000f;
                }
            } else if (owner == Car.DISTANCE_MILES) {
                if (d < 161) {
                    unit = Cluster.UNIT_FT;
                    f = d * 3.28084f;
                } else {
                    unit = Cluster.UNIT_MI;
                    f = d / 1609f;
                }
            }
            if (f < 0f) f = 0f;
            if (f > 65535f) f = 65535f;
            t.distance = f;
            t.unit = unit;
            turns[n++] = t;
        }
        if (n == 0) {
            clearAhead(-1);
            return;
        }
        Cluster.Turn[] rows = n == turns.length ? turns : Arrays.copyOf(turns, n);
        if (changedOnly && aheadId == id && sameAhead(rows, aheadRows)) return;
        cluster.turnList(rows);
        aheadId = id;
        aheadRows = rows;
    }

    private static boolean sameAhead(Cluster.Turn[] a, Cluster.Turn[] b) {
        if (b == null || a.length != b.length) return false;
        for (int k = 0; k < a.length; k++) {
            if (a[k].type != b[k].type || a[k].distance != b[k].distance || a[k].unit != b[k].unit
                    || !a[k].name.equals(b[k].name)) return false;
        }
        return true;
    }

    /** one display component's route guidance state (DiPO e/c) */
    static final class Update {
        int state, maneuverState, distLeft, distLeftUnits, distNext, nextUnits, count, laneIndex, laneCount;
        String road, destination, distLeftStr, nextStr, sourceName;
        long eta, timeLeft;
        int[] list;
        boolean visible, lanesShown, supports;
        /** the phone sent its meters to the next maneuver (item 10) */
        boolean hasNext;
        /** This packet explicitly ended guidance or withdrew the selection. */
        boolean retiresArtwork;
        /** A nonempty list was supplied since the last stop or withdrawal. */
        boolean hasFreshSelection;

        /** as DiPO: a component id of 0 or less starts with nothing set (not even the defaults) */
        Update(int id, Iap2NotiMsg msg) {
            if (msg == null || id <= 0) return;
            clear();
            read(id, msg);
        }

        void clear() {
            state = 0;
            maneuverState = 1;
            road = "";
            destination = "";
            eta = 0;
            timeLeft = 0;
            distLeft = 0;
            distLeftStr = "";
            distLeftUnits = 0;
            distNext = 0;
            hasNext = false;
            retiresArtwork = false;
            hasFreshSelection = false;
            nextStr = "";
            nextUnits = 0;
            list = null;
            count = 0;
            visible = false;
            laneIndex = 0;
            laneCount = 0;
            lanesShown = false;
            sourceName = "";
            supports = false;
        }

        boolean hasFutureSelection() {
            return hasFreshSelection && guiding(this);
        }

        /** the fields this message carries (by iAP2 type: 1/5 uint8/16, 2/6 uint32, 3/7 uint64, 8 enum, 9 bool, 10 string) */
        void read(int id, Iap2NotiMsg msg) {
            retiresArtwork = false;
            Iap2NotiMsg.Iap2ObjGroup g = msg == null ? null : msg.getItemGroup();
            if (g == null) return;
            int head = list == null || list.length == 0 ? -1 : list[0];
            boolean next = false;
            boolean stateSent = false, selectionSent = false;
            for (int k = 0; k < g.getItemCnt(); k++) {
                Iap2NotiMsg.Iap2ObjItem it = g.getObjItem(k);
                int item = it.getItemId(), n = it.getItemObjCount();
                switch (it.getItemParamType()) {
                    case 1:
                    case 5: {
                        int[] v = n > 0 ? it.getItemIntArray() : null;
                        switch (item) {
                            case 13:
                                selectionSent = true;
                                if (v != null) {
                                    list = new int[n];
                                    for (int j = 0; j < n; j++) list[j] = v[j];
                                } else {
                                    list = null;
                                }
                                break;
                            case 14: count = v != null ? v[0] : 0; break;
                            case 16: laneIndex = v != null ? v[0] : 0; break;
                            case 17: laneCount = v != null ? v[0] : 0; break;
                        }
                        break;
                    }
                    case 2:
                    case 6: {
                        int[] v = n > 0 ? it.getItemIntArray() : null;
                        if (v == null) break;
                        if (item == 7) distLeft = v[0];
                        else if (item == 10) {
                            distNext = v[0];
                            hasNext = true;
                            next = true;
                        }
                        break;
                    }
                    case 3:
                    case 7: {
                        long[] v = n > 0 ? it.getItemLongArray() : null;
                        if (v == null) break;
                        if (item == 5) eta = v[0];
                        else if (item == 6) timeLeft = v[0];
                        break;
                    }
                    case 8: {
                        int[] v = it.getItemIntArray();
                        if (v == null) break;
                        switch (item) {
                            case 1: state = v[0]; stateSent = true; break;
                            case 2: maneuverState = v[0]; break;
                            case 9: distLeftUnits = v[0]; break;
                            case 12: nextUnits = v[0]; break;
                        }
                        break;
                    }
                    case 9: {
                        int[] v = n > 0 ? it.getItemIntArray() : null;
                        if (v == null) break;
                        if (item == 15) visible = v[0] != 0;
                        else if (item == 18) lanesShown = v[0] != 0;
                        else if (item == 20) supports = v[0] != 0;
                        break;
                    }
                    case 10: {
                        String[] v = n > 0 ? it.getItemStringArray() : null;
                        if (v == null) break;
                        switch (item) {
                            case 3: road = v[0]; break;
                            case 4: destination = v[0]; break;
                            case 8: distLeftStr = v[0]; break;
                            case 11: nextStr = v[0]; break;
                            case 19: sourceName = v[0]; break;
                        }
                        break;
                    }
                }
            }
            // the current maneuver changed (item 13) with no new meters to it: the old ones were the
            // previous maneuver's, so they no longer count (else a new turn starts at the old
            // turn's last few meters, near-turn already)
            int now = list == null || list.length == 0 ? -1 : list[0];
            retiresArtwork = (stateSent && !guiding(this)) || (selectionSent && (list == null || list.length == 0));
            // A list and guiding state can arrive separately. Only a list supplied since
            // the boundary can select future maneuvers; Main retains the ordinary cache.
            if (retiresArtwork) hasFreshSelection = false;
            else if (selectionSent) hasFreshSelection = true;
            if (now != head && !next) {
                distNext = 0;
                hasNext = false;
            }
        }
    }

    /** one maneuver (DiPO e/v) */
    static final class Maneuver {
        private static final int ARTWORK_TYPE = 1, ARTWORK_SIDE = 2, ARTWORK_JUNCTION = 4;

        int index, type, distance, distUnits, side, junction, exit, linkedLane;
        String description, afterRoad, distStr;
        int[] angles;
        /** A valid item 5 for Main, retained across a correction of the selected head. */
        boolean hasDistance;
        /** Item 5 for this upcoming interpretation; -1 until supplied. */
        int aheadDistance;
        /** Confirmed exit angle for upcoming artwork, including an explicit zero. */
        Integer aheadExit;
        /** Interpretation fields established for artwork in this lifetime. */
        private int artworkFields;
        /** a message carried a maneuver type (item 3) */
        boolean hasType;
        /** the upcoming label still belongs to this maneuver's interpretation */
        boolean hasAheadRoad;
        /** this update carried JunctionElementExitAngle (item 11): exit 0 is then straight on, not absent */
        boolean exitSent;

        Maneuver(int index, Iap2NotiMsg msg) {
            if (msg == null) return;
            clear();
            read(index, msg, false);
        }

        void clear() {
            index = -1;
            description = "";
            type = 0;
            hasType = false;
            afterRoad = "";
            hasAheadRoad = false;
            distance = 0;
            hasDistance = false;
            aheadDistance = -1;
            retireArtwork();
            distStr = "";
            distUnits = 2;
            side = 0;
            junction = 0;
            angles = null;
            exit = 0;
            exitSent = false;
            linkedLane = 0;
        }

        void retireArtwork() {
            aheadExit = null;
            artworkFields = 0;
        }

        /** as DiPO, the exit angle resets with every update (it's only kept if this one carries it) */
        void read(int index, Iap2NotiMsg msg, boolean current) {
            Iap2NotiMsg.Iap2ObjGroup g = msg.getItemGroup();
            this.index = index;
            int previousType = type, previousSide = side, previousJunction = junction;
            boolean hadType = hasType, distanceUpdated = false, roadUpdated = false;
            int previousArtworkFields = artworkFields;
            exit = 0;
            exitSent = false;
            for (int k = 0; k < g.getItemCnt(); k++) {
                Iap2NotiMsg.Iap2ObjItem it = g.getObjItem(k);
                int item = it.getItemId(), n = it.getItemObjCount();
                switch (it.getItemParamType()) {
                    case 1: {
                        int[] v = n > 0 ? it.getItemIntArray() : null;
                        if (item == 10) {
                            if (v != null) {
                                angles = new int[n];
                                for (int j = 0; j < n; j++) angles[j] = v[j];
                            } else {
                                angles = null;
                            }
                        } else if (item == 11 && v != null) {
                            exit = v[0];
                            exitSent = true;
                        }
                        break;
                    }
                    case 5: {
                        int[] v = it.getItemIntArray();
                        if (item == 12 && v != null) linkedLane = v[0];
                        break;
                    }
                    case 6: {
                        if (item == 5) {
                            int[] v = n == 1 ? it.getItemIntArray() : null;
                            hasDistance = v != null && v.length == 1 && v[0] >= 0;
                            distance = hasDistance ? v[0] : 0;
                            aheadDistance = hasDistance ? distance : -1;
                            distanceUpdated = true;
                        }
                        break;
                    }
                    case 8: {
                        int[] v = n > 0 ? it.getItemIntArray() : null;
                        if (v == null) break;
                        switch (item) {
                            case 3: type = v[0]; hasType = true; artworkFields |= ARTWORK_TYPE; break;
                            case 7: distUnits = v[0]; break;
                            case 8: side = v[0]; artworkFields |= ARTWORK_SIDE; break;
                            case 9: junction = v[0]; artworkFields |= ARTWORK_JUNCTION; break;
                        }
                        break;
                    }
                    case 10: {
                        String[] v = it.getItemStringArray();
                        if (v == null) break;
                        switch (item) {
                            case 2: description = v[0]; break;
                            case 4: afterRoad = v[0]; roadUpdated = true; break;
                            case 6: distStr = v[0]; break;
                        }
                        break;
                    }
                }
            }
            // Keep the head's startup fallback across its type correction. Off the head,
            // a replacement must receive its own interval before it can supply that fallback.
            if (hadType && previousType != type) {
                if (!distanceUpdated) {
                    aheadDistance = -1;
                    if (!current) hasDistance = false;
                }
                hasAheadRoad = false;
            }
            if ((previousType != type && (previousArtworkFields & ARTWORK_TYPE) != 0)
                    || (previousSide != side && (previousArtworkFields & ARTWORK_SIDE) != 0)
                    || (previousJunction != junction && (previousArtworkFields & ARTWORK_JUNCTION) != 0))
                aheadExit = null;
            if (roadUpdated) hasAheadRoad = true;
        }

        int aheadAngle() {
            return aheadExit == null ? 0 : aheadExit;
        }

        int artworkIcon() {
            // Once used for display, even a defaulted field is part of the live interpretation.
            artworkFields = ARTWORK_TYPE | ARTWORK_SIDE | ARTWORK_JUNCTION;
            return aheadIcon(type, side, junction, aheadAngle(), aheadExit != null);
        }
    }
}
