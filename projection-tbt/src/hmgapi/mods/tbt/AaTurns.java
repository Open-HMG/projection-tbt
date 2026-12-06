package hmgapi.mods.tbt;

import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.util.Log;

import java.util.Calendar;

import hmgapi.hook.Car;
import hmgapi.hook.Cluster;

/**
 * Android Auto turn-by-turn on the cluster and HUD, for one Android Auto connection.
 * GPM has its own (GpmNaviTBTManager), but makes it only when stepofspec is 999 or
 * more, and that one also claims the cluster (alive + status), which these cars never
 * give back. This is the turn-by-turn build's manager in Java, fed by the AA library's
 * callbacks (gpm.navigation_status.*) and sending through HMG-API's Cluster API: turn,
 * distance, HUD turn list and distance, lanes, the next turns, remaining distance and
 * arrival time, destination name. It never sends alive or operation status.
 *
 * The AA library (the Wireless mod's library delta) packs more than stock into the
 * callbacks: next-turn events 32 (destination name; number = destination point),
 * 33 (debug dump), 34 (lanes, hex string), 64..66 (turns ahead: road, side, angle,
 * number = event | exit << 8), 67 (end of the turns ahead, number = how many); and
 * distance flags 0x200 (a turn ahead, index in bits 10-11) and 0x100 (remaining trip:
 * meters, seconds, unit, 0x800 + point << 12).
 *
 * Everything runs on one thread (the handler's), in the order the callbacks came.
 */
final class AaTurns {
    // AA protocol numbers (Protos.NavigationNextTurnEvent)
    static final int UNKNOWN = 0, DEPART = 1, NAME_CHANGE = 2, SLIGHT_TURN = 3, TURN = 4, SHARP_TURN = 5, U_TURN = 6,
            ON_RAMP = 7, OFF_RAMP = 8, FORK = 9, MERGE = 10, ROUNDABOUT_ENTER = 11, ROUNDABOUT_EXIT = 12,
            ROUNDABOUT_ENTER_AND_EXIT = 13, STRAIGHT = 14, FERRY_BOAT = 16, FERRY_TRAIN = 17, DESTINATION = 19;
    static final int LEFT = 1, RIGHT = 2, UNSPECIFIED = 3;
    static final int METERS = 1, KILOMETERS = 2, KILOMETERS_P1 = 3, MILES = 4, MILES_P1 = 5, FEET = 6, YARDS = 7;
    // the library's extra events and flags
    static final int EV_DEST_NAME = 32, EV_DUMP = 33, EV_LANES = 34, EV_AHEAD = 64, EV_AHEAD_END = 67;
    static final int FLAG_TRIP = 0x100, FLAG_AHEAD = 0x200, FLAG_POINT = 0x800;
    static final byte HUD_LIST = (byte) 0xF2, LANES = (byte) 0xF1;
    /** the car navigation's main-display types (Navigation.DisplayType) */
    static final int TYPE_TURN = 13, TYPE_EXIT_RIGHT = 17, TYPE_EXIT_LEFT = 18, TYPE_FORK = 25, TYPE_U_TURN = 31,
            TYPE_BRANCH_RIGHT = 19, TYPE_BRANCH_LEFT = 20,
            TYPE_ROUNDABOUT_RIGHT = 32, TYPE_ROUNDABOUT_LEFT = 33;
    /** its destination icons: ahead, on the right, on the left */
    static final int DEST_AHEAD = 112, DEST_RIGHT = 113, DEST_LEFT = 114;
    /** how far before a maneuver the car's navigation switches to its turn format and starts the bar (m) */
    static final int GUIDE_WINDOW = 457;
    /** Android Auto's rerouting status; the cluster's "Recalculating..." type; how long a reroute runs before it shows */
    static final int STATUS_REROUTING = 3, TYPE_RECALCULATING = 10;
    static final long REROUTE_SHOW_MS = 1000;

    final Context context;
    final Cluster cluster;
    final Handler handler;
    final Runnable tick = new Runnable() {
        @Override
        public void run() {
            unitTick();
        }
    };
    /**
     * A new maneuver comes before its distance: the library calls back with the turn first and
     * its distance 10-30 ms later. Sent at once, the new maneuver would go out with the last
     * one's distance, often its last few meters (a "0 m" card, or with standard turns a moment
     * of "turn now" for the new turn). So its frame waits for its distance, at most
     * DISTANCE_WAIT_MS, then goes out with none (logged on a Creta Electric, India: 6 times in
     * 4 days of driving before this).
     */
    boolean awaitingDistance;
    static final long DISTANCE_WAIT_MS = 1000;
    /**
     * A step with no distance of its own: Maps' depart steps ("Head west") have none (its
     * message leaves the field out, which the library reads as 0 m: 5,458 of 5,498 depart
     * messages in a Creta Electric's logs), and a new maneuver's first distance during a
     * reroute is sometimes the depart's missing one. Sent, they showed a "0 m" straight card (for
     * 2.5 min parked at a route start) or a "0 m" near view for under a second. Such a distance
     * is dropped: what's on the cluster stays (the last turn, "Recalculating...", or at a
     * route's start the turn without a distance) until a real distance comes.
     */
    boolean distanceless;
    /** the next distance is the current maneuver's first */
    boolean firstDistance;
    final Runnable distanceLate = new Runnable() {
        @Override
        public void run() {
            if (!awaitingDistance) return;
            awaitingDistance = false;
            Log.i("HMG-API", "[projection-tbt] AA turn: a new maneuver's distance didn't come within "
                    + DISTANCE_WAIT_MS + " ms; it goes out without one");
            distance = -1f;
            meters = -1;
            sendTurn();
        }
    };

    // the next turn
    int event, turnSide, turnAngle, turnNumber, displayType, direction, unit;
    String road;
    /** to the next turn, in unit; -1: none yet (the cluster's no-distance form, not 0) */
    float distance = -1f;
    int meters = -1;
    boolean navLive;
    /**
     * A turn came in (and went to the cluster, or would have before guidance was active), for
     * this route: sent again when guidance becomes active, forgotten when the route ends.
     */
    boolean hasTurn;
    /** Android Auto's side for the turn, before U_TURN's default: whether a resent turn is the same one */
    int rawSide;
    /**
     * The roundabout being guided through: the exit icon and direction its
     * ROUNDABOUT_ENTER_AND_EXIT gave, kept for the ROUNDABOUT_EXIT Android Auto sends once the
     * car is in it (with no side and no angle). -1: none.
     */
    int roundaboutType = -1, roundaboutDir;
    /**
     * Android Auto's exact maneuver type for the step whose turn comes next (from the
     * navigation message's dump, which comes just before the turn; -1: none, as with a
     * recipe that sends no dump). The library folds clockwise roundabouts (left-hand
     * traffic: types 32, 33, 43, 44) into the same event as counterclockwise ones.
     */
    int stepType = -1;
    /**
     * This connection has guided through a clockwise roundabout: the roundabouts in the turns
     * ahead (which come with no exact type) are drawn clockwise too. Traffic keeps to one side
     * for a whole country.
     */
    boolean clockwiseSeen;
    /** a reroute is going on; "Recalculating..." is up (standard turns only) */
    boolean rerouting, rerouteShown;
    /**
     * Setting tbt_standard (off by default): the next maneuver as the car's own navigation sends it
     * (standard(), from its cluster code: libExSLNavi, Navi::CLUSTER::Turn::CInformation,
     * US Ioniq 5 260507). Within GUIDE_WINDOW of a maneuver: its type (TURN, U_TURN,
     * FORK_2, EXIT_*, roundabout) with the maneuver's angle and the distance bar counting
     * down; farther away, the projection icon with the bar off; destinations as its
     * destination icons. The HUD's turn list keeps the projection icons, as the car's does.
     */
    boolean standardTurns;
    /**
     * The car has an AR HUD (ArHud.present: yes, or not known). With standard turns it keeps
     * the format the AR HUD was tested with on a US Ioniq 5 (standard()): the car
     * navigation's 457 m window and its maneuver types. Without one (false), the near view is
     * timed by the car's speed (NearWindow), forks, ramps and exits take the types the cluster
     * draws as its own near views (ownNear), and the distance in the near view counts down
     * between Maps' messages (glide).
     */
    boolean arHud = true;
    /** the car's side: its speed (null: none, as on the host) */
    CarSide car;
    final NearWindow window = new NearWindow();
    /** the near view is what went out last (no AR HUD) */
    boolean nearNow;
    /** the phone gave this distance in meters (Maps' own rounding applies); when it came */
    boolean phoneMeters;
    long distanceAt;
    /** the last frame's type, side streets, direction, distance and bar level, which the glide sends again */
    int sentType = -1, sentSides, sentLevel = -1;
    float sentDir, sentDistance = -1f;
    /** the near view's last distance shown, so it never steps back up by less than one of Maps' steps (-1: none) */
    int shownM = -1;
    boolean gliding;
    /** the car's speed as last read */
    float speedValue = Float.NaN;
    long speedReadAt = Long.MIN_VALUE / 2, speedOkAt = Long.MIN_VALUE / 2;
    static final long SPEED_READ_MS = 500, SPEED_FRESH_MS = 3000;
    /**
     * The glide (no AR HUD, metric): between Maps' distance messages (one a second) the near
     * view's distance drops with the car's speed, in Maps' own steps, a frame at most every
     * GLIDE_TICK_MS and only on a change, for at most GLIDE_MAX_MS after Maps' last distance,
     * never above Maps' value or below 0. Over 11,683 logged pairs on a Creta Electric, Maps'
     * next distance was within 2 m of the glided one 9 times in 10 (Maps itself counts down
     * with the speed the car gives Android Auto). A step back up of up to BACKSTEP_M (one of
     * Maps' steps; 2% of messages) is held.
     */
    static final long GLIDE_TICK_MS = 250, GLIDE_MAX_MS = 1500;
    static final int BACKSTEP_M = 50;
    final Runnable glideTick = new Runnable() {
        @Override
        public void run() {
            gliding = false;
            glide();
        }
    };
    /**
     * Setting tbt_map_side_streets (with tbt_standard): where the side streets of a TURN come
     * from, since Android Auto sends no junction shape: the car navigation's map
     * (MapJunction, answered by NaviGraph in com.mnsoft.navi). null: none, 0 as before.
     */
    Junctions junctions;
    /** a maneuver's side streets: id (turnId), the phone's meters to it, the turn's angle (right positive) -> bits or 0 */
    interface Junctions {
        int sides(int id, int meters, int angle);

        /** the session is over: let go of what it holds (receivers) */
        void close();
    }
    /** goes up with every new maneuver (event, side or road), so an answer for an old one isn't used */
    int turnId;
    /**
     * Setting tbt_lane_side_streets (with tbt_standard): a TURN's intersection drawn from its
     * lanes' arrows (laneDiagram), ahead of the map's. The lanes are the maneuver's they came
     * with: laneTurn is that maneuver's id. Each navigation-state message (its dump, "S ...",
     * comes first) starts with no lanes; lanes that came in it before its turn (lanesLast)
     * go with that turn, so a step without lanes never inherits the last step's.
     */
    boolean laneSideStreets;
    String lanesNow;
    int laneTurn = -1;
    boolean lanesLast;
    // destination and the remaining trip
    String destName;
    int estPoint;
    int tripMeters = -1, tripSeconds = -1, tripUnit, tripGen, sentGen;
    int lastUsm = -2;
    // HUD turn list (what was sent last)
    int hudType = -1, hudNext;
    /** the next turn's icon from the last turns ahead, and whether it's for the current turn */
    int nextIcon;
    boolean hudFresh;
    String hudRoad, laneKey;
    // the turns ahead (index 0..2)
    final String[] aheadName = new String[3];
    final int[] aheadEv = new int[3], aheadSide = new int[3], aheadAng = new int[3], aheadExit = new int[3];
    final int[] aheadMeters = new int[3], aheadUnit = new int[3], aheadE3 = new int[3];
    final boolean[] aheadOk = new boolean[3];

    AaTurns(Context context, Cluster cluster, Handler handler) {
        this.context = context;
        this.cluster = cluster;
        this.handler = handler;
    }

    // ---- from the AA library

    void nextTurn(String str, int side, int ev, int angle, int number) {
        if (ev == EV_DUMP) {
            Log.d("NAVDUMP", String.valueOf(str));
            hmgapi.hook.ProjectionHooks.navigationDump(str);   // to mods that asked for projection events (EGMP's route data)
            if (str != null && str.startsWith("S ")) {   // a new step message: its lanes, if any, come with it
                lanesNow = null;
                lanesLast = false;
                byte[] step = AaDump.step(AaDump.message(str, 'S'));
                stepType = AaDump.maneuverType(step);
                if (AaDump.clockwise(stepType)) clockwiseSeen = true;
                // the step's lanes with every arrow (LaneFrame), or none: what the lane strip shows for it
                laneFromDump = step != null;
                if (step != null) laneWant = LaneFrame.of(AaDump.lanes(step));
                remain(showLanes(SystemClock.elapsedRealtime()));
            }
            return;
        }
        if (ev == EV_LANES) {
            lanesNow = str;
            laneTurn = turnId;
            lanesLast = true;
            if (!laneFromDump) {   // no navigation message to read them from: the library's lane frame
                byte[] f = libraryLanes(str);
                if (f != null) laneWant = f;
            }
            remain(showLanes(SystemClock.elapsedRealtime()));
            return;
        }
        if (ev == EV_DEST_NAME) {
            if (str == null || str.length() == 0) {
                destName = "";
                sendDestName();
                destName = null;
                return;
            }
            if (number >= 0) estPoint = number;
            if (!str.equals(destName)) {
                destName = str;
                sendDestName();
            }
            return;
        }
        if (ev == EV_AHEAD_END) {
            if (number > 0) sendAhead(Math.min(number, 3));
            return;
        }
        if (ev >= EV_AHEAD && ev < EV_AHEAD_END) {
            int k = ev - EV_AHEAD;
            aheadName[k] = str == null ? "" : str;
            aheadSide[k] = side;
            aheadAng[k] = angle;
            aheadEv[k] = number & 0xff;
            aheadExit[k] = (number >> 8) & 0xff;
            aheadOk[k] = false;
            return;
        }
        if (rerouting) {   // the new route's first turn
            rerouting = false;
            rerouteShown = false;
            handler.removeCallbacks(rerouteShow);
        }
        // Android Auto sends the same maneuver again about every 1.3 s: the next turn's icon
        // stays for it, and goes only with a new maneuver
        if (road == null || ev != event || side != rawSide || angle != turnAngle || !road.equals(str)) hudFresh = false;
        boolean first = road == null;
        int was = event;
        // rawSide, not turnSide: a U-turn with no side is shown as LEFT, and would count as a new turn at every resend
        boolean newManeuver = ev != event || side != rawSide || (str == null ? road != null : !str.equals(road));
        if (newManeuver) {
            boolean carry = lanesLast && laneTurn == turnId;
            turnId++;
            if (carry) laneTurn = turnId;
            // the last maneuver's distance isn't this one's: its frame waits for its own
            distanceless = false;
            if (!first && hasTurn && distance >= 0f) awaitDistance();
            firstDistance = true;
        }
        lanesLast = false;
        event = ev;
        road = str;
        rawSide = side;
        turnSide = side;
        turnAngle = angle;
        turnNumber = number;
        if (!isRoundabout(ev)) roundaboutType = -1;
        switch (ev) {
            case DEPART:
                if (first) {
                    cluster.destinationName(0, road);
                    distance = -1f;
                } else {
                    sendRoad(road);
                    setTurnType(ev, turnSide);
                }
                break;
            case NAME_CHANGE: case SLIGHT_TURN: case TURN: case SHARP_TURN: case STRAIGHT: case MERGE:
                sendRoad(road);
                setTurnType(ev, turnSide);
                break;
            case U_TURN:
                if (side == UNSPECIFIED) turnSide = LEFT;
                sendRoad(road);
                setTurnType(ev, turnSide);
                break;
            case ON_RAMP: case OFF_RAMP: case FORK: case FERRY_BOAT:
                sendRoad(road);
                setRampType(ev, turnSide);
                break;
            case ROUNDABOUT_EXIT: case ROUNDABOUT_ENTER_AND_EXIT:
                sendRoad(road);
                setRoundaboutType(ev, turnSide, turnAngle);
                break;
            case DESTINATION:
                // the last maneuver, not the arrival (issue #70: "Arrived" miles out): the
                // destination icon on its side, as CarPlay's. ARRIVED (3) comes only from
                // standard(), within 20 m, so a new destination forgets the previous turn's
                // last distance until Android Auto sends its own (ch0iiih's 0.1.82)
                if (was != DESTINATION) meters = -1;
                // its text, not the last turn's road (ch0iiih's 0.1.84)
                sendRoad(road == null ? "" : road);
                displayType = side == RIGHT ? DEST_RIGHT : side == LEFT ? DEST_LEFT : DEST_AHEAD;
                direction = 0;
                break;
            case UNKNOWN:
                displayType = 65;   // straight: 64 is the cluster's spinner
                direction = 0;
                break;
            default:
                logTurn();
                return;   // ROUNDABOUT_ENTER, FERRY_TRAIN: not for the cluster
        }
        hasTurn = true;
        logTurn();
        sendTurn();
    }

    /**
     * One line per maneuver in HMG-API's log (and so in a Car Report): Android Auto's event,
     * side, angle and number, and the type and direction it became; with standard turns, also
     * what goes out near it. Numbers only, no road names. Issue #19: which side Android Auto
     * gives a roundabout, and which way the cluster then draws it.
     */
    void logTurn() {
        String s = "[projection-tbt] AA turn: event " + event + " side " + turnSide + " angle " + turnAngle
                + " number " + turnNumber + " -> type " + displayType + " dir " + direction;
        if (standardTurns) {
            int[] n = arHud || event == DESTINATION ? standard(event, turnSide, displayType, direction, GUIDE_WINDOW)
                    : ownNear(event, turnSide, displayType, direction);
            s += n == null ? ", near: none" : ", near: type " + n[0] + " dir " + n[1];
        }
        if (s.equals(lastLog)) return;   // Android Auto sends the same maneuver again about every 1.3 s
        lastLog = s;
        Log.i("HMG-API", s);
    }

    /** the last maneuver line logged */
    String lastLog;

    // ---- the road line

    static final String ROUNDABOUT_PREFIX = "At the roundabout, ";
    /** the road line as last sent, and when (a slow refresh covers a cluster that missed one) */
    String roadSent;
    long roadAt;
    static final long ROAD_REFRESH_MS = 10000;

    /**
     * The road line, as the car's own navigation sends it: only when it changes (and again
     * every ROAD_REFRESH_MS), not with every resend of the maneuver (about every 1.3 s).
     */
    void sendRoad(String r) {
        r = roadText(r);
        long n = SystemClock.elapsedRealtime();
        if (r != null && r.equals(roadSent) && n - roadAt < ROAD_REFRESH_MS) return;
        roadSent = r;
        roadAt = n;
        cluster.crossroadName(r);
    }

    /**
     * Maps' roundabout line "At the roundabout, take the 2nd exit" is cut off by the cluster
     * before the exit (a Creta Electric's): "Take the 2nd exit" fits, and the icon shows the
     * roundabout. Any other text as it is.
     */
    static String roadText(String road) {
        if (road == null || road.length() <= ROUNDABOUT_PREFIX.length()
                || !road.regionMatches(true, 0, ROUNDABOUT_PREFIX, 0, ROUNDABOUT_PREFIX.length())) return road;
        String rest = road.substring(ROUNDABOUT_PREFIX.length()).trim();
        return rest.isEmpty() ? road : Character.toUpperCase(rest.charAt(0)) + rest.substring(1);
    }

    void nextTurnDistance(int meters, int seconds, int e3, int unitFlags) {
        if ((unitFlags & FLAG_AHEAD) != 0) {
            int k = (unitFlags >> 10) & 3;
            if (k > 2) return;
            aheadMeters[k] = meters;
            aheadE3[k] = e3;
            aheadUnit[k] = unitFlags & 0xff;
            aheadOk[k] = true;
            return;
        }
        if ((unitFlags & FLAG_TRIP) != 0) {
            if ((unitFlags & FLAG_POINT) != 0) {
                int p = (unitFlags >> 12) & 15;
                estPoint = p > 4 ? 0 : p;
            }
            tripMeters = meters;
            tripAt = SystemClock.elapsedRealtime();
            tripSeconds = seconds;
            tripUnit = unitFlags & 0xff;
            tripGen++;
            sendRemain();
            return;
        }
        lanesLast = false;
        boolean firstOne = firstDistance;
        firstDistance = false;
        if (meters == 0 && (event == DEPART || firstOne)) {
            // no distance of its own (distanceless): what's shown stays
            if (!distanceless) Log.i("HMG-API", "[projection-tbt] AA turn: a " + (event == DEPART ? "depart step" : "new maneuver")
                    + " with no distance (0 m): what's on the cluster stays until a real one");
            distanceless = true;
            distanceCame();
            return;
        }
        distanceless = false;
        distanceCame();
        phoneMeters = (unitFlags & 0xff) == METERS;
        distanceAt = SystemClock.elapsedRealtime();
        setDistance(meters, e3, unitFlags);
        setTurnType(event, turnSide);
        sendTurn();
    }

    /** a new maneuver's frame waits for its distance (distanceLate) */
    void awaitDistance() {
        awaitingDistance = true;
        handler.removeCallbacks(distanceLate);
        handler.postDelayed(distanceLate, DISTANCE_WAIT_MS);
    }

    /** the distance for the current maneuver came, or the route is over: nothing waits any more */
    void distanceCame() {
        if (!awaitingDistance) return;
        awaitingDistance = false;
        handler.removeCallbacks(distanceLate);
    }

    void status(int s) {
        if (s == 1 || s == STATUS_REROUTING) {   // active, rerouting
            boolean starting = !navLive;
            navLive = true;
            if (s == STATUS_REROUTING) {
                reroute();
            } else if (rerouting) {
                endReroute();
            }
            // the turn and trip can come before the status: they go out now, not at Android
            // Auto's next resend (ch0iiih's 0.1.56)
            if (starting) {
                cancelEnd();
                if (hasTurn) sendTurn();
                sendRemain();
            }
            return;
        }
        boolean wasLive = navLive;
        boolean arrived = wasLive && arrivedAtEnd(event == DESTINATION, tripMeters, SystemClock.elapsedRealtime() - tripAt);
        rerouting = false;
        rerouteShown = false;
        handler.removeCallbacks(rerouteShow);
        handler.removeCallbacks(tick);
        destName = null;
        navLive = false;
        tripMeters = -1;
        tripSeconds = -1;
        estPoint = 0;
        roundaboutType = -1;
        release(wasLive && standardTurns && !ending, arrived);
        // the route is over: its turn mustn't come back with the next route's first distance
        // (or as its DEPART), and the turns ahead go with it
        stop();
        for (int k = 0; k < 3; k++) aheadOk[k] = false;
    }

    /**
     * Android Auto is rerouting (status 3). With standard turns, a reroute still going after
     * REROUTE_SHOW_MS shows the cluster's "Recalculating..." (type 10, RECALC ROUTE: the
     * cluster draws it with a spinner, on a US Ioniq 5 and on the Creta Electric), until the
     * new route's first turn or the end of the reroute. A short one leaves the turn as it is.
     * Without it the AR HUD broke for about a minute after a missed exit on a US EV6.
     */
    void reroute() {
        if (!standardTurns || rerouting) return;
        rerouting = true;
        handler.removeCallbacks(rerouteShow);
        handler.postDelayed(rerouteShow, REROUTE_SHOW_MS);
    }

    final Runnable rerouteShow = new Runnable() {
        @Override
        public void run() {
            if (!rerouting || !navLive) return;
            rerouteShown = true;
            cluster.tbtInfo(TYPE_RECALCULATING, 65535, 0f, 0f, -3, 0, 15, 0, -1);
            trap(TYPE_RECALCULATING, 0, -1, SystemClock.elapsedRealtime());
        }
    };

    /** The reroute is over: the turn goes back up if "Recalculating..." replaced it. */
    void endReroute() {
        boolean shown = rerouteShown;
        rerouting = false;
        rerouteShown = false;
        handler.removeCallbacks(rerouteShow);
        if (shown && road != null) sendTurn();
    }

    /** The car's navigation took over (focus native), or the route ended: forget the turn. */
    void stop() {
        distanceCame();
        distanceless = false;
        trap(0, 0, -1, SystemClock.elapsedRealtime());
        roadSent = null;
        window.release();
        nearNow = false;
        shownM = -1;
        sentType = -1;
        stopGlide();
        hasTurn = false;
        event = 0;
        road = null;
        rawSide = 0;
        distance = -1f;
        turnSide = 0;
        turnAngle = 0;
        turnNumber = 0;
        unit = 0;
        meters = -1;
        displayType = 0;
        direction = 0;
        roundaboutType = -1;
        rerouting = false;
        rerouteShown = false;
        handler.removeCallbacks(rerouteShow);
    }

    /** The connection ended: clear what we showed, if a route was on. */
    void end() {
        handler.removeCallbacks(tick);
        distanceCame();
        stopGlide();
        if (junctions != null) {
            junctions.close();
            junctions = null;
        }
        cancelEnd();
        ending = true;   // the phone is gone: the blank, no arrival screen or compass from here
        try {
            if (navLive) status(2);
        } finally {
            ending = false;
        }
    }

    // ---- the next turn

    void sendTurn() {
        if (!navLive || rerouteShown) return;   // "Recalculating..." stays until the new route's turn
        cancelEnd();
        if (awaitingDistance) return;   // a new maneuver: its own distance comes in a moment
        if (distanceless) return;   // a step without a distance: what's shown stays
        if (!hasTurn) return;   // a distance before this route's first turn: nothing to put it on
        int type = displayType, dir = direction, bar = 32, barErr = 0, sides = 65535;
        float dist = distance;
        boolean nr = false;
        long n = SystemClock.elapsedRealtime();
        if (distance < 0f) {
            bar = 254;
            barErr = -2;
            if (displayType < 64) displayType = type = 2;
        } else if (standardTurns) {
            int[] s;
            if (arHud) {
                s = standard(event, turnSide, displayType, direction, meters);
            } else {
                s = own(n);
                nr = nearNow;
                barErr = nr ? 0 : BAR_OFF;
                if (nr && metric()) dist = shownM;
            }
            type = s[0];
            dir = s[1];
            bar = s[2];
            // the car's own types draw the intersection from the side-street bits (one per
            // 22.5 degrees): 65535 is a road every way. The car's navigation sends 0 (the
            // phone has no intersection shape either); the icons keep 65535. Without an AR
            // HUD, 0 also with destination and roundabout icons, as the car's navigation sends them
            if (type < 64 || (!arHud && (isDestIcon(type) || roundaboutIconType(type)))) sides = 0;
            // ...but the car's map has it: the junction's roads around the arrow; or else the
            // roads its lanes lead to
            if (type == TYPE_TURN) {
                int a = junctionAngle(event, turnSide);
                if (a != NO_ANGLE) {
                    int[] lane = laneSideStreets && laneTurn == turnId ? laneDiagram(lanesNow, a) : null;
                    if (lane != null) {
                        // the lanes say what the intersection is, and the arrow follows them
                        // where Maps' instruction and its lanes disagree ("turn right" with
                        // only a slight-right lane)
                        sides = lane[0];
                        dir = (lane[1] + 360) % 360;
                    } else if (junctions != null) {
                        sides = junctions.sides(turnId, meters, a);
                    }
                }
            }
        }
        if (!nr && !arHud && metric()) dist = NearWindow.mapsShown(meters);   // the far card in Maps' own steps too
        if (!nr) nearNow = false;
        cluster.tbtInfo(type, sides, dir, dist, 0, 0, unit, bar, barErr);
        trap(type, bar, barErr, n);
        sentTurn = dist >= 0f ? turnId : -1;
        sentUnit = unit;
        sentType = type;
        sentSides = sides;
        sentDir = dir;
        sentDistance = dist;
        sentLevel = bar;
        sendHudList();
        sendHudDistance(dist);
        remain(showLanes(n));
        if (nr) glide();
        else stopGlide();
    }

    /**
     * The bar the cluster draws is the trap frame's (TrapBar, in the car navigation), not the
     * turn frame's: the level of the car's own types near a maneuver goes there, 0 otherwise,
     * when it changes and every TRAP_RESEND_MS while it's on.
     */
    int trapLevel;
    long trapAt;
    static final long TRAP_RESEND_MS = 2000;

    void trap(int type, int bar, int barErr, long n) {
        int level = type < 64 && barErr == 0 && bar > 0 && bar <= 100 ? bar : 0;
        if (level == trapLevel && (level == 0 || n - trapAt < TRAP_RESEND_MS)) return;
        trapLevel = level;
        trapAt = n;
        if (car != null) car.bar(level);
    }

    /** the bar's off form (the car's: no bar outside its near views) */
    static final int BAR_OFF = -1;

    static boolean isDestIcon(int type) {
        return type == DEST_AHEAD || type == DEST_RIGHT || type == DEST_LEFT;
    }

    static boolean roundaboutIconType(int type) {
        return (type >= 96 && type <= 107) || (type >= 192 && type <= 203);
    }

    /** the distance is Maps' meters, shown in meters: its own rounding and the glide apply */
    boolean metric() {
        return phoneMeters && unit == Cluster.UNIT_M && meters >= 0 && meters < 1000;
    }

    /**
     * {type, direction, bar} with standard turns and no AR HUD: the car's near view for this
     * maneuver while NearWindow says so (nearNow), else the icon with the bar off. Destinations
     * as standard().
     */
    int[] own(long n) {
        if (event == DESTINATION) {
            window.release();
            nearNow = false;
            return standard(event, turnSide, displayType, direction, meters);
        }
        int[] f = ownNear(event, turnSide, displayType, direction);
        int m = nearMeters(n);
        boolean rb = f != null && (f[0] == TYPE_ROUNDABOUT_LEFT || f[0] == TYPE_ROUNDABOUT_RIGHT);
        float v = speed(n);
        if (window.away(turnId, meters)) {
            shownM = -1;
            Log.i("HMG-API", "[projection-tbt] AA near view: the distance rose " + NearWindow.AWAY_M
                    + " m above its lowest (" + meters + " m now): decided afresh");
        }
        nearNow = f != null && window.near(turnId, rb, m, v);
        if (!nearNow) {
            shownM = -1;
            return new int[] { displayType, direction, 0 };
        }
        if (window.started) {
            shownM = -1;
            Log.i("HMG-API", "[projection-tbt] AA near view from " + m + " m (" + (window.bySpeed ? Math.round(v) + " km/h: starts at "
                    + window.span + " m" : "no car speed: the fixed " + window.span + " m") + ")");
        }
        int shown = shownM >= 0 && m > shownM && m - shownM <= BACKSTEP_M ? shownM : m;
        shownM = shown;
        return new int[] { f[0], f[1], window.bar(shown) };
    }

    /**
     * Meters to the maneuver now: Maps' own rounding of its last distance, gliding down with the
     * car's speed for up to GLIDE_MAX_MS after it (metric only; otherwise the phone's meters).
     */
    int nearMeters(long n) {
        if (meters < 0 || !phoneMeters) return meters;
        int maps = NearWindow.mapsShown(meters);
        long dt = Math.min(Math.max(0L, n - distanceAt), GLIDE_MAX_MS);
        float v = speed(n);
        if (dt == 0 || !(v > 0f)) return maps;
        return Math.min(maps, NearWindow.mapsShown(Math.max(0, Math.round(meters - v / 3.6f * dt / 1000f))));
    }

    /** the car's speed in km/h, NaN while it can't be read (read at most every SPEED_READ_MS) */
    float speed(long n) {
        if (car == null) return Float.NaN;
        if (n - speedReadAt >= SPEED_READ_MS) {
            speedReadAt = n;
            float v = car.speedKmh();
            if (v >= 0f && v <= NearWindow.SPEED_MAX_KMH) {
                speedValue = v;
                speedOkAt = n;
            }
        }
        return n - speedOkAt <= SPEED_FRESH_MS ? speedValue : Float.NaN;
    }

    /** the near view's next glide frame, while Maps' last distance is recent and the car moves */
    void glide() {
        long n = SystemClock.elapsedRealtime();
        if (!nearNow || !metric() || n - distanceAt >= GLIDE_MAX_MS || !(speed(n) > 0f) || !navLive || awaitingDistance) {
            stopGlide();
            return;
        }
        if (gliding) {
            return;
        }
        if (sentType >= 0 && n > distanceAt) {
            int m = nearMeters(n);
            int shown = shownM >= 0 && m > shownM && m - shownM <= BACKSTEP_M ? shownM : m;
            int level = window.bar(shown);
            if (shown != sentDistance || level != sentLevel) {
                shownM = shown;
                sentDistance = shown;
                sentLevel = level;
                cluster.tbtInfo(sentType, sentSides, sentDir, shown, 0, 0, unit, level, 0);
                trap(sentType, level, 0, n);
                sendHudDistance(shown);
                remain(showLanes(n));
            }
        }
        gliding = true;
        handler.postDelayed(glideTick, GLIDE_TICK_MS);
    }

    void stopGlide() {
        if (!gliding) return;
        gliding = false;
        handler.removeCallbacks(glideTick);
    }

    /**
     * The near view's {type, direction} for a maneuver on a car without an AR HUD (null: it has
     * none, the card stays): as the car's own near views on a Creta Electric (India), from a
     * parked sweep of every type and angle and its navigation's own frames on the road.
     * - Turns (slight, normal, sharp; a name change with a side): TURN (13) at 45/90/135 to
     *   the side, as standard().
     * - U-turns: U_TURN (31), 90 right, 270 left, as standard().
     * - Forks and on-ramps: the cluster's take-the-branch views, 19 right and 20 left, at 0.
     *   (standard(), for the AR HUD: FORK_2 25 at 90/270, on-ramps TURN 45/315.)
     * - Off-ramps: EXIT_RIGHT/EXIT_LEFT (17/18) at 0 (standard(): at 90/270). The car's own
     *   navigation drew its highway exit so.
     * - Roundabouts: 32, or 33 for the clockwise icons, at the exit's direction, as standard().
     * - Straight, merge, ferries and anything without a side: none; the card has no bar.
     *   (standard(): TURN 0 for straight and merge, the icon with the bar for the rest.)
     */
    static int[] ownNear(int ev, int side, int icon, int iconDir) {
        boolean r = side == RIGHT, l = side == LEFT;
        switch (ev) {
            case NAME_CHANGE: case TURN:
                return r || l ? new int[] { TYPE_TURN, r ? 90 : 270 } : null;
            case SLIGHT_TURN:
                return r || l ? new int[] { TYPE_TURN, r ? 45 : 315 } : null;
            case SHARP_TURN:
                return r || l ? new int[] { TYPE_TURN, r ? 135 : 225 } : null;
            case U_TURN:
                return new int[] { TYPE_U_TURN, r ? 90 : 270 };
            case ON_RAMP: case FORK:
                return r || l ? new int[] { r ? TYPE_BRANCH_RIGHT : TYPE_BRANCH_LEFT, 0 } : null;
            case OFF_RAMP:
                return r || l ? new int[] { r ? TYPE_EXIT_RIGHT : TYPE_EXIT_LEFT, 0 } : null;
            case ROUNDABOUT_EXIT: case ROUNDABOUT_ENTER_AND_EXIT:
                if (!roundaboutIconType(icon)) return null;
                return new int[] { clockwiseIcon(icon) ? TYPE_ROUNDABOUT_LEFT : TYPE_ROUNDABOUT_RIGHT, iconDir };
            default:
                return null;
        }
    }

    static final int NO_ANGLE = 999;

    /**
     * A maneuver's intersection from its lanes (the library's lane string, as sendLanes reads
     * it), for when Maps' instruction and its lanes disagree: {side streets, the way out
     * (degrees, right positive)}, or null.
     * - A road for every way an arrow points (ahead, slight, turn, sharp; U-turns add none,
     *   the road behind has no bit).
     * - The way out is the arrow on the instruction's side (for straight on, within 45
     *   degrees) nearest the instruction's angle, from the recommended lanes first, then
     *   any lane. With no arrow that way, the instruction's own angle, and its road added.
     * - Only with two roads or more; one road is just the arrow.
     * The library marks a lane recommended, not which of its arrows (ch0iiih-fixes #9), so
     * a straight+right lane on a right turn counts as recommending the right. Lanes show
     * only the roads a lane may turn into: a one-way street or a banned left isn't drawn.
     */
    static int[] laneDiagram(String s, int angle) {
        if (s == null || angle == NO_ANGLE || s.length() < 2) return null;
        int n = hexByte(s, 0);
        if (n <= 0 || n > 8) return null;
        int roads = 0, best = NO_ANGLE, bestAny = NO_ANGLE;
        for (int k = 0; k < n; k++) {
            int at = k * 8 + 2;
            int type = hexByte(s, at);
            if (type < 0) return null;
            for (int j = 0; j < 3; j++) {
                int b = hexByte(s, at + 2 + j * 2);
                if (b < 0) return null;
                int a = laneAngle(b);
                if (a == NO_ANGLE) continue;
                roads |= roadBit(a);
                if (!sameWay(a, angle)) continue;
                if (nearer(a, bestAny, angle)) bestAny = a;
                if (type == 2 && nearer(a, best, angle)) best = a;
            }
        }
        int out = best != NO_ANGLE ? best : bestAny != NO_ANGLE ? bestAny : angle;
        roads |= roadBit(out);
        return Integer.bitCount(roads) >= 2 ? new int[] { roads, out } : null;
    }

    /** an arrow at a goes the instruction's way: its side, or within 45 degrees of straight on */
    static boolean sameWay(int a, int angle) {
        if (angle == 0) return Math.abs(a) <= 45;
        return a != 0 && (a > 0) == (angle > 0);
    }

    /** a is nearer the instruction's angle than the best so far (on a tie, the one first sent) */
    static boolean nearer(int a, int best, int angle) {
        return best == NO_ANGLE || Math.abs(a - angle) < Math.abs(best - angle);
    }

    /** a lane arrow (the cluster's: 1 straight, 2-4 right slight to sharp, 5 U-turn, 6-8 left sharp to slight) as an angle */
    static int laneAngle(int arrow) {
        switch (arrow) {
            case 1: return 0;
            case 2: return 45;
            case 3: return 90;
            case 4: return 135;
            case 6: return -135;
            case 7: return -90;
            case 8: return -45;
            default: return NO_ANGLE;
        }
    }

    /** a road's side-street bit, as NaviGraph.roadBit and CpTurns.roadBit (the engine's SetSideStreetBit) */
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
     * The angle a turn takes at its junction, for matching it to the map's roads (degrees,
     * right positive): straight 0, slight 45, turn 90, sharp 135; NO_ANGLE for anything else
     * (ramps, forks, U-turns, roundabouts) or a turn with no side.
     */
    static int junctionAngle(int ev, int side) {
        if (ev == STRAIGHT) return 0;
        int a = ev == SLIGHT_TURN ? 45 : ev == TURN ? 90 : ev == SHARP_TURN ? 135 : NO_ANGLE;
        if (a == NO_ANGLE) return NO_ANGLE;
        return side == RIGHT ? a : side == LEFT ? -a : NO_ANGLE;
    }

    /**
     * {type, direction, bar} for the main display, as the car's navigation sends them: its
     * cluster code (Navi::CLUSTER::Turn::CInformation) picks a type per maneuver near it
     * (SetCaseTurnPoint, SetCaseRotary, SetCaseExpExit, SetCaseDestWayPoint), the angle
     * in 45 degree steps (convertRGIconIDToClusterAngle) and the bar from the progress to
     * the maneuver: (100 - progress%) / 10, at least 1. The progress runs over about 457 m
     * (two drives: 0.3 mi 9, 900 ft 6, 300 ft 2, 30 ft 1). Farther away it keeps the icon
     * (RGIconIDToClusterDispType, the same codes as ours) with the bar off.
     * icon: our projection type for this maneuver; iconDir: its direction.
     */
    static int[] standard(int ev, int side, int icon, int iconDir, int m) {
        if (ev == DESTINATION) {
            if (m >= 0 && m < 20) return new int[] { 3, 0, 0 };   // ARRIVED
            int d = side == RIGHT ? DEST_RIGHT : side == LEFT ? DEST_LEFT : DEST_AHEAD;
            return new int[] { d, 0, 0 };
        }
        if (m < 0 || m > GUIDE_WINDOW) return new int[] { icon, iconDir, 0 };
        int bar = Math.max(1, Math.min(9, m * 10 / GUIDE_WINDOW)) * 10;
        boolean r = side == RIGHT, l = side == LEFT;
        switch (ev) {
            case STRAIGHT: case MERGE:
                return new int[] { TYPE_TURN, 0, bar };
            case NAME_CHANGE:
                return r || l ? new int[] { TYPE_TURN, r ? 90 : 270, bar } : new int[] { TYPE_TURN, 0, bar };
            case SLIGHT_TURN:
                if (r || l) return new int[] { TYPE_TURN, r ? 45 : 315, bar };
                break;
            case TURN:
                if (r || l) return new int[] { TYPE_TURN, r ? 90 : 270, bar };
                break;
            case SHARP_TURN:
                if (r || l) return new int[] { TYPE_TURN, r ? 135 : 225, bar };
                break;
            case U_TURN:
                return new int[] { TYPE_U_TURN, r ? 90 : 270, bar };
            case ON_RAMP:
                // the car's navigation has no ramp type: entering a ramp is one of its turn
                // points (TURN, at the ramp's angle), which the AR HUD animates; the icon doesn't
                return new int[] { TYPE_TURN, r ? 45 : l ? 315 : 0, bar };
            case FORK:
                if (r || l) return new int[] { TYPE_FORK, r ? 90 : 270, bar };
                break;
            case OFF_RAMP:
                if (r || l) return new int[] { r ? TYPE_EXIT_RIGHT : TYPE_EXIT_LEFT, r ? 90 : 270, bar };
                break;
            case ROUNDABOUT_EXIT: case ROUNDABOUT_ENTER_AND_EXIT:
                // the exit's direction. 32 draws a counterclockwise roundabout, 33 a clockwise one
                // (measured on a US Ioniq 5, issue #19), so the icon's set picks it, not Android
                // Auto's side: it marked a US (counterclockwise) roundabout LEFT, drawn clockwise
                return new int[] { clockwiseIcon(icon) ? TYPE_ROUNDABOUT_LEFT : TYPE_ROUNDABOUT_RIGHT, iconDir, bar };
            default:
                break;
        }
        return new int[] { icon, iconDir, bar };   // ferries, no side: the icon, with the bar
    }

    /** Distance to the next turn, in the owner's unit (Settings) where the phone's differs. */
    void setDistance(int meters, int e3, int u) {
        this.meters = meters;
        int usm = Car.distanceUnit(context);
        if (meters >= 0) {
            if (usm == Car.DISTANCE_KM) {
                if (u >= MILES) {
                    if (meters < 1000) {
                        u = METERS;
                    } else {
                        e3 = meters;
                        u = KILOMETERS;
                    }
                }
            } else if (usm == Car.DISTANCE_MILES) {
                if (meters >= 161) {
                    if (u < MILES) {
                        e3 = meters * 1000 / 1609;
                        u = MILES_P1;
                    }
                } else if (u != FEET && u != YARDS) {
                    e3 = meters * 3281;
                    u = FEET;
                }
            }
        }
        distance = (float) (e3 / 1000.0d);
        if (u == METERS) {
            if (meters >= 1000) {
                distance = (float) (meters / 1000.0d);
                unit = Cluster.UNIT_KM;
            } else {
                distance = meters;
                unit = Cluster.UNIT_M;
            }
        } else if (u == KILOMETERS || u == KILOMETERS_P1) {
            unit = Cluster.UNIT_KM;
        } else if (u == MILES || u == MILES_P1) {
            unit = Cluster.UNIT_MI;
        } else if (u == FEET) {
            unit = Cluster.UNIT_FT;
        } else if (u == YARDS) {
            unit = Cluster.UNIT_YD;
        } else {
            unit = 15;
        }
    }

    void setTurnType(int ev, int side) {
        switch (ev) {
            case STRAIGHT: case MERGE:
                displayType = 65;
                direction = 0;
                break;
            case SLIGHT_TURN:
                set(side, 66, 30, 71, 330);
                break;
            case TURN:
                set(side, 67, 90, 70, 270);
                break;
            case SHARP_TURN:
                set(side, 68, 135, 69, 225);
                break;
            case U_TURN:
                displayType = side == RIGHT ? 73 : 72;
                direction = 270;
                break;
            case NAME_CHANGE:
                if (side == RIGHT || side == LEFT) {
                    set(side, 67, 90, 70, 270);
                } else {
                    displayType = 65;
                    direction = 0;
                }
                break;
            default:
                break;   // ramps, roundabouts, destination: set by their own
        }
    }

    /**
     * right type/direction, left type/direction, otherwise straight (65). Never 64 ("no
     * direction"): the cluster draws its loading spinner for it.
     */
    private void set(int side, int rType, int rDir, int lType, int lDir) {
        if (side == RIGHT) {
            displayType = rType;
            direction = rDir;
        } else if (side == LEFT) {
            displayType = lType;
            direction = lDir;
        } else {
            displayType = 65;
            direction = 0;
        }
    }

    void setRampType(int ev, int side) {
        if (ev == ON_RAMP) {
            if (side == RIGHT) {
                displayType = 173;
                direction = 30;
            } else if (side == LEFT) {
                displayType = 174;
                direction = 330;
            } else {
                displayType = 172;
                direction = 0;
            }
        } else if (ev == OFF_RAMP) {
            if (side == RIGHT) {
                displayType = 81;
                direction = 30;
            } else if (side == LEFT) {
                displayType = 82;
                direction = 330;
            } else {
                displayType = 86;
                direction = 0;
            }
        } else if (ev == FORK) {
            // no side: the plain one (otherwise the last maneuver's icon stayed on)
            displayType = side == RIGHT ? 173 : side == LEFT ? 174 : 172;
            direction = 0;
        } else if (ev == FERRY_BOAT) {
            displayType = 176;
            direction = 0;
        }
    }

    /**
     * Roundabouts: the exit's angle picks the icon (the cluster draws them for right-hand traffic).
     * Once the car is in the roundabout, Android Auto sends ROUNDABOUT_EXIT, usually with no side
     * and no angle: the exit its ROUNDABOUT_ENTER_AND_EXIT gave stays on until the next
     * maneuver. Never type 64 ("no direction"): the cluster draws its loading spinner for it, in
     * the turn and in the HUD list (Creta Electric symbol sweep; on the road it stayed until
     * the next turn). Straight (65) where there's no exit to show.
     */
    void setRoundaboutType(int ev, int side, int a) {
        if (ev == ROUNDABOUT_EXIT) {
            // with or without a side: Android Auto's side doesn't say which way the roundabout
            // goes (issue #19: a US roundabout marked LEFT, drawn clockwise as 33)
            if (roundaboutType >= 0) {
                displayType = roundaboutType;
                direction = roundaboutDir;
            } else {
                // an angle of 0 here is Android Auto's "none" (a field left out), not a
                // turn-around exit (102): straight, as with no angle
                int[] r = roundabout(a <= 0 ? -1 : a);
                displayType = r[0];
                direction = r[1];
            }
            return;
        }
        int[] r = roundaboutIcon(a, AaDump.clockwise(stepType));
        displayType = r[0];
        direction = r[1];
        roundaboutType = r[0] == 65 ? -1 : r[0];
        roundaboutDir = r[1];
    }

    /**
     * {icon, direction} for a roundabout exit at Android Auto's angle a, in the car's clockwise
     * set (192-203) for a clockwise roundabout (left-hand traffic). Android Auto counts the
     * angle the way the traffic goes round, so a clockwise roundabout's angle is mirrored
     * (360 - a) onto the table first: its exit at 90 is the first exit, on the left. The car's
     * own navigation on a Creta Electric (India) drew 0xc0 0, 0xc1 45, 0xc3 90, 0xc4 135,
     * 0xc6 180, 0xc9 270 and 0xcb 315 for the same exits, which this reproduces.
     */
    static int[] roundaboutIcon(int a, boolean clockwise) {
        if (!clockwise) return roundabout(a);
        int[] r = roundabout(a > 0 ? 360 - a : a);
        r[0] = clockwiseTwin(r[0]);
        return r;
    }

    /** a counterclockwise roundabout icon (96-107) as its clockwise twin (192-203); anything else as it is */
    static int clockwiseTwin(int icon) {
        return icon >= 96 && icon <= 107 ? icon + 96 : icon;
    }

    /** The car's clockwise (left-hand traffic) roundabout icons, 192-203: the counterclockwise 96-107 + 96. */
    static boolean clockwiseIcon(int type) {
        return type >= 192 && type <= 203;
    }

    /**
     * {icon, direction} for a roundabout exit at Android Auto's turn angle a; straight (65) without one.
     * The icons are the ones the car's own navigation uses, one per 45 degrees: 96 97 99 100 102
     * 104 105 107. Never 103 or 106: the car doesn't use them, and the Creta Electric's sweep saw
     * 106's left-hand traffic twin (0xca) draw the loading spinner.
     */
    static int[] roundabout(int a) {
        if (a == 180) return new int[] { 96, 0 };
        if (a >= 135 && a < 180) return new int[] { 97, 45 };
        if (a >= 90 && a < 135) return new int[] { 99, 90 };
        if (a >= 45 && a < 90) return new int[] { 100, 135 };
        if ((a >= 0 && a < 45) || (a > 315 && a <= 360)) return new int[] { 102, 180 };
        if (a > 270 && a <= 315) return new int[] { 104, 225 };
        if (a > 225 && a <= 270) return new int[] { 105, 270 };
        if (a > 180 && a <= 225) return new int[] { 107, 315 };
        return new int[] { 65, 0 };
    }

    // ---- HUD

    /** The HUD's turn list: this turn's icon, the next one's (if known) and the road name, when one of them changed. */
    void sendHudList() {
        int type = displayType;
        if (type < 64) return;
        int next = 0;
        if (aheadOk[0]) {
            next = nextIcon = ahead(0);
            hudFresh = true;
        } else if (hudFresh) {
            next = nextIcon;
        }
        String r = road == null ? "" : road;
        if (hudType == type && hudNext == next && r.equals(hudRoad)) return;
        byte[] name;
        try {
            name = r.getBytes("UTF-16LE");
        } catch (java.io.UnsupportedEncodingException e) {
            return;
        }
        int n = Math.min(name.length, 78);
        byte[] f = new byte[n + 5];
        f[0] = HUD_LIST;
        f[1] = (byte) (next != 0 ? 2 : 1);
        f[2] = (byte) type;
        f[3] = (byte) next;
        System.arraycopy(name, 0, f, 5, n);
        cluster.turnListNew(f);
        hudType = type;
        hudNext = next;
        hudRoad = r;
    }

    /** The HUD's distance: whole number (up to 4095) and tenths for km/mi. */
    void sendHudDistance(float d) {
        int u = unit;
        if (d < 0f || u < 0 || u > 4) return;
        int whole = Math.min((int) d, 4095);
        int tenths = 0;
        if (u == Cluster.UNIT_KM || u == Cluster.UNIT_MI) tenths = Math.max(0, Math.min(9, (int) ((d - whole) * 10f + 0.5f)));
        cluster.tbtSubInfo2C(u, tenths, whole, 0, 0, 0, 0, 0, 0);
    }

    void hudBlank() {
        laneKey = "";
        lanesNow = null;
        laneWant = null;
        laneOpenTurn = -1;
        lanesOn = false;
        clearRemain();
        cluster.tbtSubInfo2C(0, 0, 0, 0, 0, 0, 0, 0, 0);
        byte[] lanes = new byte[81];
        lanes[0] = LANES;
        cluster.laneInfo(lanes);
        hudType = -1;
        hudNext = 0;
        nextIcon = 0;
        hudFresh = false;
        hudRoad = null;
        cluster.turnListNew(new byte[] { HUD_LIST });
        cluster.turnListNew(new byte[] { HUD_LIST });
    }

    /**
     * Clears the turn, the remaining trip, the destination and the HUD. With standard turns, at
     * the end of guidance the turn display gets the car's own end instead of the blank: the
     * arrival screen when Maps ended it at the destination, then the compass (endScreen).
     */
    void release(boolean carEnd, boolean arrived) {
        destName = "";
        sendDestName();
        destName = null;
        if (!carEnd || !endScreen(arrived)) {
            cluster.tbtInfo(0, 0, 0f, 0f, -1, 0, 0, 0, -1);
            cluster.tbtSubInfo(0f, -1, 0, 0, 0, 0, 0, 0f, -1, 0);
        }
        hudBlank();
    }

    // ---- the end of guidance: the arrival screen and the compass

    /**
     * Maps ends guidance itself 20-60 m before the destination (10 of 10 logged arrivals on a
     * Creta Electric), so ARRIVED (within 20 m) never came. Guidance ending within
     * ROUTE_END_ARRIVED_M of the destination, on the way to it (its last maneuver), with Maps'
     * distance to it at most ROUTE_END_FRESH_MS old, shows the car's own arrival screen for
     * ARRIVED_HOLD_MS, sent again each second. Meanwhile the car navigation, no longer held
     * back, would put its compass over it (3 of 5 arrivals): it is told to send the arrival
     * frame in its place (NaviArrival).
     */
    static final int ROUTE_END_ARRIVED_M = 100, TYPE_ARRIVED = 3, TYPE_COMPASS = 8;
    static final long ROUTE_END_FRESH_MS = 10000, ARRIVED_HOLD_MS = 8000, ARRIVED_PERIOD_MS = 1000, ARRIVED_HOLD_MARGIN_MS = 1000;
    /**
     * The car's navigation resumes its compass when a phone's route ends but sends a frame only
     * when the heading moves, so the cluster kept the blank. The compass goes out in its form
     * (type 8, the heading mirrored onto its 22.5 degree steps, as the car's navigation sends
     * it) COMPASS_FRAMES times a second apart, then the navigation has it. Only with the car's
     * heading at most HEADING_FRESH_MS old; without one, the blank as before.
     */
    static final int COMPASS_FRAMES = 3;
    static final long COMPASS_PERIOD_MS = 1000;
    static final float COMPASS_STEP = 22.5f;
    long tripAt;
    /** goes up to stop an arrival screen or compass sequence (a new route) */
    int endId;
    boolean holding, ending;

    static boolean arrivedAtEnd(boolean toDest, int destMeters, long sinceMs) {
        return toDest && destMeters >= 0 && destMeters <= ROUTE_END_ARRIVED_M && sinceMs <= ROUTE_END_FRESH_MS;
    }

    /** the compass direction for a heading (degrees clockwise from north): mirrored, on 22.5 degree steps */
    static float compassDeg(int heading) {
        return Math.round((360f - heading) / COMPASS_STEP) * COMPASS_STEP % 360f;
    }

    /** starts the end of guidance on the turn display; false: nothing to show (the blank goes out) */
    boolean endScreen(boolean arrived) {
        cancelEnd();
        final int id = endId;
        if (arrived) {
            Log.i("HMG-API", "[projection-tbt] AA: guidance ended at the destination: the arrival screen for "
                    + ARRIVED_HOLD_MS / 1000 + " s, the car navigation's compass held back");
            handler.post(new Runnable() {
                long shown;

                @Override
                public void run() {
                    if (id != endId) return;
                    if (shown >= ARRIVED_HOLD_MS) {
                        endHold();
                        if (!compass(id)) {
                            cluster.tbtInfo(0, 0, 0f, 0f, -1, 0, 0, 0, -1);
                            cluster.tbtSubInfo(0f, -1, 0, 0, 0, 0, 0, 0f, -1, 0);
                        }
                        return;
                    }
                    cluster.tbtInfo(TYPE_ARRIVED, 0xffff, 0f, 0f, -3, 0, 15, 0, -1);
                    holding = true;
                    if (car != null) car.arrivalHold(ARRIVED_HOLD_MS - shown + ARRIVED_HOLD_MARGIN_MS);
                    shown += ARRIVED_PERIOD_MS;
                    handler.postDelayed(this, ARRIVED_PERIOD_MS);
                }
            });
            return true;
        }
        return compass(id);
    }

    /** the compass frames, if the car's heading is known; false if not */
    boolean compass(final int id) {
        if (car == null || car.heading() < 0) return false;
        handler.post(new Runnable() {
            int sent;

            @Override
            public void run() {
                if (id != endId || sent >= COMPASS_FRAMES) return;
                int h = car.heading();
                if (h < 0) return;
                float deg = compassDeg(h);
                cluster.tbtInfo(TYPE_COMPASS, 0, deg, 0f, 0, 0, 0, 0, -1);
                if (sent == 0) cluster.tbtSubInfo(0f, -3, 15, -1, -1, -1, -1, deg, 0, -1);
                sent++;
                handler.postDelayed(this, COMPASS_PERIOD_MS);
            }
        });
        return true;
    }

    /** a new route, or the connection's end: no arrival screen or compass from the last one */
    void cancelEnd() {
        endId++;
        endHold();
    }

    void endHold() {
        if (!holding) return;
        holding = false;
        if (car != null) car.arrivalHold(0);
    }

    void sendDestName() {
        if (destName != null) cluster.destinationName(0, destName);
    }

    // ---- lanes: "nn" lane count, then per lane 8 hex digits (type, then 3 arrow bytes)

    /** the library's lane frame for its lane string (one status per lane, its first arrow shown); null if bad */
    static byte[] libraryLanes(String s) {
        if (s == null) s = "";
        int n = 0;
        if (s.length() >= 2) {
            n = hexByte(s, 0);
            if (n < 0 || n > 8) return null;
        }
        byte[] f = new byte[81];
        f[0] = LANES;
        f[1] = (byte) n;
        for (int k = 0; k < n; k++) {
            int at = k * 8 + 2;
            int b = hexByte(s, at);
            if (b < 0) return null;
            f[k + 3] = (byte) b;
            for (int j = 0; j < 3; j++) {
                b = hexByte(s, at + 2 + j * 2);
                if (b < 0) return null;
                f[k * 3 + 19 + j] = (byte) b;
            }
        }
        return f;
    }

    /**
     * When the lane strip shows. Maps adds a step's lanes about 30 s ahead of it (195-312 m in
     * town, 421-1,413 m on highways in the logged drives on a Creta Electric) and keeps them to
     * the maneuver. The car's own navigation shows its strip only for the last few hundred
     * meters. Here it is timed like the near view: from LANES_S ahead at the car's speed,
     * within LANES_MIN_M-LANES_MAX_M (LANES_M with no speed, the 25 s at 72 km/h), metric
     * distances only once Maps' distance is in meters, so the number beside them is never in
     * km. Once open it stays open for the maneuver until its distance jumps up past where it
     * opened by more than NearWindow.REARM_M; lanes Maps adds later show at once. The strip
     * goes out only while the turn frame carries this maneuver's own distance, and the
     * distance beside it (remain) always with it: a strip without one leaves an empty box
     * beside it on the Creta's cluster.
     */
    static final float LANES_S = 25f;
    static final int LANES_MIN_M = 200, LANES_MAX_M = 1000, LANES_M = 500;
    static final byte[] NO_LANES = LaneFrame.frame(null, null);
    /** the lane frame the current step wants (null: none known yet); whether it came from the navigation message */
    byte[] laneWant;
    boolean laneFromDump;
    /** the lane window: open for this maneuver (turnId; -1 none), up to this distance */
    int laneOpenTurn = -1, laneOpenSpan;
    /** a lane strip is on the cluster now; the distance beside it as last sent (null: none) */
    boolean lanesOn;
    int[] remainSent;
    /** the maneuver (turnId) whose own distance the last frame carried (-1: none), and its unit */
    int sentTurn = -1, sentUnit;

    static int lanesSpan(float kmh) {
        if (!(kmh >= 0f && kmh <= NearWindow.SPEED_MAX_KMH)) return LANES_M;
        return Math.max(LANES_MIN_M, Math.min(LANES_MAX_M, Math.round(kmh / 3.6f * LANES_S)));
    }

    /** whether this maneuver's lanes may show now (see LANES_S) */
    boolean laneWindow(long n) {
        if (!hasTurn || meters < 0) return false;
        if (laneOpenTurn == turnId) {
            if (nearNow) return true;
            int m = laneMeters(n);
            if (m >= 0 && m <= laneOpenSpan + NearWindow.REARM_M) return true;
            laneOpenTurn = -1;
        }
        int m = laneMeters(n);
        int span = lanesSpan(speed(n));
        if (!nearNow && !(m >= 0 && m <= span)) return false;
        laneOpenTurn = turnId;
        laneOpenSpan = Math.max(span, m);
        return true;
    }

    /** meters to the maneuver for the lane window: metric only once Maps' distance is in meters */
    int laneMeters(long n) {
        if (phoneMeters && meters >= 1000) return -1;
        return nearMeters(n);
    }

    /** sends the lane frame the window allows when it changed; true if one went out */
    boolean showLanes(long n) {
        if (laneWant == null || !navLive) return false;
        boolean open = laneWindow(n);
        boolean show = open && laneWant[1] != 0 && sentTurn == turnId && !awaitingDistance && remainOf(sentDistance, sentUnit) != null;
        byte[] f = show ? laneWant : NO_LANES;
        String key = java.util.Arrays.toString(f);
        if (key.equals(laneKey)) return false;
        boolean blank = laneKey == null || "".equals(laneKey);   // nothing shown yet, or the HUD's blank cleared it
        laneKey = key;
        lanesOn = f[1] != 0;
        if (blank && !lanesOn) return false;
        cluster.laneInfo(f);
        return true;
    }

    // ---- the distance beside the lanes: NavigationCluster.updateRemainDis(distance, unit, decimal, TG)

    /**
     * The cluster draws it right of the lane strip, only while a strip shows (parked lane test
     * on a Creta Electric, 29 Nov 2026). Units as the turn frame's; for km and mi the decimal
     * is the tenths digit (15: none); meters from 1000 aren't drawn (sent as km). 65535 15 15 0
     * clears it. TG 1 swaps the turn card for a junction picture, so it's always 0. The car's
     * own navigation sends it with its lanes; here it is the turn frame's own distance.
     */
    static final int REMAIN_CLEAR = 0xffff, REMAIN_NO_DECIMAL = 15, REMAIN_MAX = 65533;

    /** updateRemainDis's values for a distance in a cluster unit, or null (none) */
    static int[] remainOf(float distance, int unit) {
        if (!(distance >= 0f) || Float.isInfinite(distance)) return null;
        if (unit == Cluster.UNIT_M) {
            int m = Math.round(distance);
            if (m < 1000) return new int[] { m, Cluster.UNIT_M, 0, 0 };
            return tenths((m + 50) / 100, Cluster.UNIT_KM);
        }
        if (unit == Cluster.UNIT_KM || unit == Cluster.UNIT_MI) return tenths(Math.round(distance * 10f), unit);
        if (unit == Cluster.UNIT_FT || unit == Cluster.UNIT_YD) return new int[] { Math.min(REMAIN_MAX, Math.round(distance)), unit, 0, 0 };
        return null;
    }

    private static int[] tenths(int t, int unit) {
        if (t < 100) return new int[] { t / 10, unit, t % 10, 0 };
        return new int[] { Math.min(REMAIN_MAX, (t + 5) / 10), unit, REMAIN_NO_DECIMAL, 0 };
    }

    /** the distance beside the lanes while they show: with a lane frame always (force), else when it changed */
    void remain(boolean force) {
        int[] r = lanesOn && sentTurn == turnId ? remainOf(sentDistance, sentUnit) : null;
        if (r == null) {
            clearRemain();
            return;
        }
        if (!force && java.util.Arrays.equals(r, remainSent)) return;
        remainSent = r;
        if (car != null) car.remainDis(r[0], r[1], r[2], r[3]);
    }

    void clearRemain() {
        if (remainSent == null) return;
        remainSent = null;
        if (car != null) car.remainDis(REMAIN_CLEAR, REMAIN_NO_DECIMAL, REMAIN_NO_DECIMAL, 0);
    }

    static int hexByte(String s, int at) {
        if (at + 1 >= s.length()) return -1;
        int hi = hex(s.charAt(at)), lo = hex(s.charAt(at + 1));
        return hi < 0 || lo < 0 ? -1 : hi << 4 | lo;
    }

    static int hex(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }

    // ---- the turns ahead (cluster turn list)

    /**
     * A turn ahead's icon: the same as the next turn's (setTurnType, setRampType,
     * setRoundaboutType), destinations as their icons, straight (65) for the rest. Never 64:
     * the cluster draws its card from this list far from a turn, and 64 is its spinner.
     */
    static int aheadType(int ev, int side, int angle) {
        boolean r = side == RIGHT, l = side == LEFT;
        switch (ev) {
            case ROUNDABOUT_ENTER: case ROUNDABOUT_EXIT: case ROUNDABOUT_ENTER_AND_EXIT: return aheadRoundabout(ev, angle, false)[0];
            case SLIGHT_TURN: return r ? 66 : l ? 71 : 65;
            case TURN: case NAME_CHANGE: return r ? 67 : l ? 70 : 65;
            case SHARP_TURN: return r ? 68 : l ? 69 : 65;
            case U_TURN: return r ? 73 : 72;
            case ON_RAMP: case FORK: return r ? 173 : l ? 174 : 172;
            case OFF_RAMP: return r ? 81 : l ? 82 : 86;
            case FERRY_BOAT: case FERRY_TRAIN: return 176;
            case DESTINATION: return r ? DEST_RIGHT : l ? DEST_LEFT : DEST_AHEAD;
            default: return 65;   // straight, merge, depart, unknown
        }
    }

    /** a roundabout ahead's angle: 0 is none (straight) except on ROUNDABOUT_ENTER_AND_EXIT, as for the next turn */
    static int aheadAngle(int ev, int angle) {
        return ev != ROUNDABOUT_ENTER_AND_EXIT && angle <= 0 ? -1 : angle;
    }

    /** {icon, direction} of a roundabout ahead, clockwise once this connection has seen one */
    static int[] aheadRoundabout(int ev, int angle, boolean clockwise) {
        return roundaboutIcon(aheadAngle(ev, angle), clockwise);
    }

    /** turn ahead k's icon (aheadType), its roundabouts clockwise once this connection has seen one */
    int ahead(int k) {
        int ev = aheadEv[k];
        return isRoundabout(ev) ? aheadRoundabout(ev, aheadAng[k], clockwiseSeen)[0] : aheadType(ev, aheadSide[k], aheadAng[k]);
    }

    static boolean isRoundabout(int ev) {
        return ev == ROUNDABOUT_ENTER || ev == ROUNDABOUT_EXIT || ev == ROUNDABOUT_ENTER_AND_EXIT;
    }

    void sendAhead(int n) {
        int count = 0;
        for (int k = 0; k < n; k++) if (aheadOk[k]) count++;
        if (count == 0) return;
        int usm = Car.distanceUnit(context);
        Cluster.Turn[] list = new Cluster.Turn[count];
        int i = 0;
        for (int k = 0; k < n && i < count; k++) {
            if (!aheadOk[k]) continue;
            Cluster.Turn t = new Cluster.Turn();
            t.type = ahead(k);
            t.direction = isRoundabout(aheadEv[k]) ? aheadRoundabout(aheadEv[k], aheadAng[k], clockwiseSeen)[1] : Math.max(aheadAng[k], 0);
            t.traffic = 0;
            t.no = i + 1;
            t.name = aheadName[k] == null ? "" : aheadName[k];
            t.exitNumber = aheadExit[k] == 255 || aheadExit[k] < 0 ? "" : String.valueOf(aheadExit[k]);
            int m = aheadMeters[k], e3 = aheadE3[k], u = aheadUnit[k];
            int cu = Cluster.UNIT_M;
            float d = m;
            if (e3 >= 0) {
                if (u == KILOMETERS || u == KILOMETERS_P1) { cu = Cluster.UNIT_KM; d = e3 / 1000f; }
                else if (u == MILES || u == MILES_P1) { cu = Cluster.UNIT_MI; d = e3 / 1000f; }
                else if (u == FEET) { cu = Cluster.UNIT_FT; d = e3 / 1000f; }
                else if (u == YARDS) { cu = Cluster.UNIT_FT; d = e3 / 1000f * 3f; }
            }
            if (usm == Car.DISTANCE_KM) {
                if (m < 1000) { cu = Cluster.UNIT_M; d = m; }
                else { cu = Cluster.UNIT_KM; d = m / 1000f; }
            } else if (usm == Car.DISTANCE_MILES) {
                if (m < 161) { cu = Cluster.UNIT_FT; d = m * 3.28084f; }
                else { cu = Cluster.UNIT_MI; d = m / 1609f; }
            }
            t.distance = Math.max(0f, Math.min(65535f, d));
            t.unit = cu;
            list[i++] = t;
        }
        cluster.turnList(list);
        // the HUD list gets the next turn now: the library sends the current turn and its
        // distance before the turns ahead, so nothing else would send it (hudNext is what was
        // sent, and stays so until sendHudList sends)
        boolean first = aheadOk[0];
        if (first) {
            nextIcon = ahead(0);
            hudFresh = true;
        }
        for (int k = 0; k < 3; k++) aheadOk[k] = false;
        if (first && navLive && hasTurn && !rerouteShown) sendHudList();
    }

    // ---- remaining distance and arrival time

    /** Sends the remaining trip when it changed or the owner changed units; then checks again every 250 ms. */
    void sendRemain() {
        if (!navLive || tripMeters < 0) return;
        if (tripGen == sentGen) {
            int usm = Car.distanceUnit(context);
            if (usm == -1 || usm == lastUsm) return;
        }
        sentGen = tripGen;
        int m = tripMeters, u = tripUnit;
        int usm = Car.distanceUnit(context);
        lastUsm = usm;
        if (usm == Car.DISTANCE_KM) u = m < 1000 ? METERS : KILOMETERS;
        else if (usm == Car.DISTANCE_MILES) u = m < 161 ? FEET : MILES;
        int whole, tenths = 0, cu;
        if (u == KILOMETERS || u == KILOMETERS_P1 || (u != MILES && u != MILES_P1 && u != FEET && u != YARDS && m >= 1000)) {
            whole = m / 1000;
            tenths = m % 1000 / 100;
            cu = Cluster.UNIT_KM;
        } else if (u == MILES || u == MILES_P1) {
            int t = m * 10 / 1609;
            tenths = t % 10;
            whole = t / 10;
            cu = Cluster.UNIT_MI;
        } else if (u == FEET) {
            whole = m * 3281 / 1000;
            cu = Cluster.UNIT_FT;
        } else if (u == YARDS) {
            whole = m * 1094 / 1000;
            cu = Cluster.UNIT_YD;
        } else {
            whole = m;
            cu = Cluster.UNIT_M;
        }
        int hour = -1, minute = -1, timeType = -1, timeFormat = -1;
        int s = tripSeconds;
        Calendar c = null;
        if (s >= 500000000) {   // a clock time (seconds since 1970)
            c = Calendar.getInstance();
            c.setTimeInMillis(s * 1000L);
        } else if (s >= 0 && s <= 604800) {   // seconds from now
            c = Calendar.getInstance();
            c.add(Calendar.SECOND, s);
        }
        if (c != null) {
            hour = c.get(Calendar.HOUR_OF_DAY);
            minute = c.get(Calendar.MINUTE);
            timeType = 1;
            timeFormat = context == null || DateFormat.is24HourFormat(context) ? 2 : 1;
        }
        cluster.tbtSubInfo(whole + tenths / 10f, 0, cu, hour, minute, timeType, timeFormat, 0f, -1, estPoint);
        scheduleTick();
    }

    void scheduleTick() {
        if (tripMeters < 0) return;
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 250);
    }

    void unitTick() {
        if (tripMeters < 0) return;
        sendRemain();
        scheduleTick();
    }
}
