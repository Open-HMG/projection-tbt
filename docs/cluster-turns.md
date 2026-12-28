# The cluster's turn display: what the car's navigation sends

How the stock navigation (`com.mnsoft.navi`, its native engine) fills
`NavigationCluster.updateTBTInfo`, worked out from its cluster code and two drives on a
US Ioniq 5 (NEEV23, 260507, 2026-11-03). This mod's Android Auto turn-by-turn
(`AaTurns`, setting `tbt_standard`; the Wireless mod's before 3.0) follows it. Nothing here is the car's code; it
describes what the car does.

## Two formats

- **The main display** (`updateTBTInfo`: type, side streets, direction, distance, bar):
  near a maneuver the engine sends a standard type from `Navigation.DisplayType` with
  the maneuver's angle and a distance bar. Farther away it sends the projection icon
  (the same codes as below) with the bar off, or `DIRECT_TO_DEST` (2, the destination
  compass) when no maneuver is near.
- **The HUD's turn list and the upcoming turns** (`updateTPTurnListNew`,
  `updateTPTurnList`): the projection icons, 64 and up. HMG-API's codes are the same
  as the car's: straight 65; slight right/left 66/71; right/left 67/70; sharp right/left
  68/69; U-turn 72/73; merges (an S-curve onto a road beside) 81/82; roundabouts 96-107
  (192-203 for left-hand traffic); destinations 112-114; Y forks 144/145; keep right/left
  (bear off, the road going on) 147/149; ramps leaving, on and off, 172-174; ferry 176.
  See [Cluster cards](#cluster-cards) for where the newer ones come from.

## Near a maneuver

The engine tries, in order: destination or waypoint, highway exit, turn point, service
area, roundabout, overpass, underpass, tunnel/toll. The first that applies sets the
main display:

| Maneuver | Type (`DisplayType`) | Direction |
|---|---|---|
| straight, turn, slight, sharp | `TURN` 13 | 0; slight 45/315; turn 90/270; sharp 135/225 |
| U-turn | `U_TURN` 31 | 270 (90 for left-hand traffic) |
| on-ramp (Android Auto's ON_RAMP; the car's navigation has no ramp type, it's a turn point) | `TURN` 13 | 45 / 315 (0 with no side) |
| fork | `FORK_2` 25 | 90 / 270 |
| highway exit right / left | `EXIT_RIGHT` 17 / `EXIT_LEFT` 18 (`EXIT_RIGHT_COMBI_1` 19 / `EXIT_RIGHT_COMBI_2` 20 when another maneuver follows; 21, `EXIT_LEFT_COMBI_1`, draws only a loading ring on a US Ioniq 5) | 90 / 270 |
| roundabout | `EXIT_ROUNDABOUT_TRS_RIGHT` 32 (33 for left-hand traffic) | the exit's direction |
| destination ahead / right / left | icon 112 / 113 / 114, no bar | 0 |
| arrived | `ARRIVED` 3 | 0 |

Angles are in 45 degree steps (the engine works in 7.5 degree units: 0, 6, 12 ... 42).

Android Auto's `DESTINATION` maneuver is the last turn of the route, not the arrival: the mod
sends the destination icon on its side, in both formats. `ARRIVED` goes out only in the car's
own format, within 20 m, and a new destination maneuver doesn't count the previous turn's last
distance (issue #70: "Arrived" was shown miles out).

**The distance bar** is `(100 - progress) / 10`, at least 1, where the progress runs
from the start of the maneuver's guidance to the maneuver. On the drives that start
was about 457 m (1,500 ft) out: 0.3 mi 9, 900 ft 6, 800 ft 5, 300 ft 2, 30 ft 1. The
cluster shows it ×10 (90 ... 10). The navigation also sends the same bar in its trap
data (`updateTBTTrapInfo`, `barGraphLevel`), with the speed limit and cameras. The
cluster's bar is drawn from that trap data, which also sets the speed-limit sign, so
this mod never sends trap data from the phone's side: the bar goes into the car
navigation's own trap frames, its speed limit kept ([ar-hud.md](ar-hud.md#the-bar-in-the-car-navigations-own-frame)).

**Side streets** (the 16-bit `sideStreet`, one bit per 22.5 degrees) are the roads
the cluster draws around a `TURN` arrow. The car's navigation sent 0 (none) on every
turn of the drive. `dumpsys` prints 0 as every index "0 1 ... 15" and 65535 as "None",
its check is inverted. 65535 is what the projection icons always carried, and with a
`TURN` type it draws a road in every direction, so the mod sends 0 with the car's own
types and 65535 with the icons.

The bits, from the engine's `SetSideStreetBit`: bit 0 a road ahead (within 12 degrees),
bits 1-7 the right side in 22.5 degree sectors from 12 degrees, bits 8-14 the left side
from 192 degrees, and no bit for the road the car comes in on (169-192). Every road
leaving the junction gets its bit, **the one the route takes included**: Korean cars' own
navigation sends 0x811 (ahead, right, left) for an ordinary crossroad. The US engine has
the same code, but it's switched off outside Korea (`IsSupportSideStreet()` is "the
nation is Korea"), which is why the US car sent 0.

**Android Auto's side streets** (with `tbt_standard`): from Maps' lanes, the cluster's arrow
along the highlighted lane ([intersections.md](intersections.md)). CarPlay's standard turns
send 0.

**Android Auto's exits, forks and keep left/right** (with `tbt_standard`): their lanes can pick
another row of these tables than Maps' maneuver type does, with or without an AR HUD: an exit
drawn as a fork, a fork as an exit, a keep as either or as straight on
([intersections.md](intersections.md#highway-exits-forks-and-keep-leftright)).

CarPlay's turns follow the same format with the setting on; [ar-hud.md](ar-hud.md#carplay) has its mapping from iAP2 maneuvers.

## Without an AR HUD

With the car's own format on (`tbt_standard`), a car without an AR HUD (`ArHud`, below) gets
its near views as a Creta Electric's (India) own navigation sends them; a car with one, or
where it can't be told, keeps the table above, which the AR HUD was tested with.

| Maneuver | Type | Direction |
|---|---|---|
| turn, slight, sharp | `TURN` 13 | as above |
| U-turn | `U_TURN` 31 | as above |
| fork, on-ramp | take-the-branch, 19 right / 20 left | 0 |
| off-ramp | `EXIT_RIGHT` 17 / `EXIT_LEFT` 18 | 0 |
| roundabout | 32 / 33 | the exit's direction |
| straight, merge, no side | none: the card, no bar | |

- **When:** 15 s ahead of a turn, 20 s of a roundabout, at the car's speed (CAN, through
  HMG-API's `framework.hscan_*` points), within 150-600 m (roundabouts 200-800 m); 300 m /
  400 m with no speed, the Creta's own fixed distances. Once on, it stays on for the
  maneuver as the car slows. It lets go, and is decided afresh, when the distance jumps more
  than 50 m past where it started, or rises 20 m above the lowest Maps gave since
  (`NearWindow`). The AR HUD's 457 m comes from the car navigation it was tested against;
  nothing showed that the AR HUD needs that length, but it stays as tested there.
- **The bar** is the Creta's table (10% to 60 m ... 100% to 400 m), stretched over the
  view's start when that came from the speed.
- **The distance** in meters is Maps' own rounding (10 m steps below 295 m, 50 m to 975 m),
  counting down with the car's speed between Maps' messages (250 ms, at most 1.5 s), never
  back up by less than one of its steps.
- Side streets are 0 with the destination and roundabout icons too, as the car sends them.

**CarPlay** (`CpTurns.own()`) does the same on the iPhone's meters to the maneuver
(RouteGuidanceUpdate item 10): keep left / right and change highway (13 / 14, 52 / 53) as
take-the-branch 20 / 19 at 0, highway off-ramps (8, 22, 23) as `EXIT_LEFT` / `EXIT_RIGHT` at 0,
turns, U-turns and roundabouts as its standard table, straight, on-ramps and ferries the card.
The distance is the iPhone's own figure (item 11), with no countdown: its rounding isn't
known here, and a countdown in other steps could disagree with the phone's screen.

`ArHud` reads `USMManager.getHUD_ARView()` (by name, on HMG-API's `framework.usm_manager.new`):
1-6 and 0x11-0x15 an AR HUD, every other value none, as the car's own settings app decides
whether to show its AR HUD menu (a Creta Electric, which has none, sends 250). Before the car has
a value (-1, early after a start) or when the call fails, it counts as one for now and is read
again, at most every 30 s, until the car answers. The log says which.
A US Ioniq 5 with an AR HUD (260507) reports view 0x1f, though, so with any other view value
the HUD's type and display mode decide, as in the same settings app: `getHUD_Type()` 2 with
`getHUD_ModeStatus()` 1-3 (conventional, AR, off) is an AR HUD (2 and 2 on that car); types 0
and 1 are regular HUDs. With no type yet it counts as none for now, and is read again.

## Steps without a distance

Maps' depart steps ("Head west") have no distance: the library reads 0 m. That 0 m, and a new
maneuver's first distance of 0 m (a reroute's first turn gets the depart's), never go out:
what's on the cluster stays until a real distance comes. A new maneuver's frame also waits up
to 1 s for its own distance, which the library sends 10-30 ms after the maneuver; before, it
went out with the last one's few meters.

CarPlay: a start of route with "0", or a new current maneuver whose first figure is 0, isn't
sent either, and a new current maneuver no longer keeps the last one's formatted distance
(item 11): its own comes, or its meters, as for the meters before (issue #24).

## Head this way

With the car's own format, at a route's start before the car is on the route, Maps' first
step is "Head west" (one of 8 directions; once the car is on it, "toward <road>" and gone
within 2 s). The car's navigation shows "Head this way" then: its type 2, no distance, the
bar off, the arrow the way to head relative to the car, turning as the car turns (a Creta
Electric, 8 Dec 2026: 270 with the car facing west for a route south, then 292.5, 315,
337.5 and 0 as it turned, then the first maneuver). The mod sends the same: Maps' direction
less the car's heading (its `NAVI_GPS_CHANGED` broadcast), on 22.5 degree steps, checked each
second, until Maps' first maneuver. Android Auto's library passes the step on as a straight
with 0 m, so before this the cluster showed a straight card, whichever way the route went
(154 s at one parked start). Maps in another language, or no heading from the car: as before.
AR HUD cars get it too (the car's navigation sends the same type to its turn display); not
tested on one.

## The end of guidance

With the car's own format: when Maps ends guidance within 100 m of the destination (it does
so 20-60 m out, so `ARRIVED` never came), the car's arrival screen (type 3) shows for 8 s,
and the car navigation's compass frame becomes it meanwhile (`NaviArrival`). Then, or at once
when guidance ends elsewhere, the compass goes out 3 times in the car's form (type 8, the
car's heading from its `NAVI_GPS_CHANGED` broadcast, mirrored onto 22.5 degree steps): the
car navigation resumes its compass but only sends it when the heading moves. With no heading,
the blank as before. Measured on a Creta Electric.

CarPlay: when the iPhone's route ends (state 0), the arrival screen if it had arrived (state 2)
or ended within 100 m of the destination (item 7), then the compass; with no heading, what's
shown stays, as before. Not when DiPO stops route guidance (the car took it back). Not tested
on a car with CarPlay.

Android Auto says "not navigating" as it connects, with no route. That leaves the cluster
alone, as does a second "not navigating" after a blank: only a route Android Auto has sent
something of is cleared. The car's own navigation may be guiding when the phone connects: on
a Creta Electric (8 Dec 2026) the blank at that first status took its turn for 20 s and its
destination name for the rest of the drive, which it sends once per route.

## Roundabouts

Android Auto guides a roundabout in two steps: `ROUNDABOUT_ENTER_AND_EXIT` with the exit's
angle before it, then `ROUNDABOUT_EXIT` once the car is in it, usually with no side and no
angle. This mod keeps the exit icon from the first for the second, until the next
maneuver.

The exit icons are the car navigation's own, one per 45 degrees: 96 (straight on), 97, 99,
100, 102, 104, 105, 107. It never uses 103 or 106, and on a Creta Electric 106's
left-hand traffic twin (0xca) draws the loading spinner, so the mod doesn't send them either.
Roundabouts in the turns ahead get the same icons, with the cluster's direction rather than
Android Auto's angle.

**Which way round.** Measured on a US Ioniq 5 (issue #19), parked, by sending each code to the
cluster service over adb:

- In the car's own format, `EXIT_ROUNDABOUT_TRS_RIGHT` (32) draws a counterclockwise roundabout
  (right-hand traffic) and `EXIT_ROUNDABOUT_TRS_LEFT` (33) a clockwise one. The exit is drawn
  at the direction sent, in both.
- The icons 96-107 are counterclockwise, and 192-203 (each + 96) clockwise, with the exit at
  the same place for the same position in the set (0xc3 is a right exit, like 99).
- 103 and 106 draw the same as 104 and 107 on this car.

Android Auto's side isn't the way round: it marked a US (counterclockwise) roundabout LEFT, and
33 drew it clockwise. So the mod picks 32 or 33 from the icon's set, and inside a roundabout it
keeps the exit icon whatever side Android Auto gives.

**Left-hand traffic.** The library folds Maps' clockwise roundabout types (32, 33, 43, 44 in
Android Auto's `NavigationManeuver`) into the counterclockwise ones. The mod reads the type from
the navigation message (`AaDump`) and, for a clockwise one, mirrors the exit angle (360 - a)
and sends the clockwise twin (+96), and 33 near it. Turns ahead have no type: they go
clockwise once the route has had a clockwise roundabout. An angle of 0 is "none" (Maps sends
it for an exit with no angle), not straight on. Measured on a Creta Electric (India), where
Maps sent only clockwise types (57 roundabouts).

## Never 64

The mod never sends 64 (0x40, "no direction"). The cluster draws its loading spinner for
it, in the turn and in the HUD list, measured on a Creta Electric
([sirishant/HMG-API, `docs/creta/cluster-turn-by-turn.md`](https://github.com/sirishant/HMG-API/blob/creta-su2iev/docs/creta/cluster-turn-by-turn.md)),
and on the road it stayed on through a roundabout until the next instruction. Far from a
turn the cluster draws its card from the turn list, so the turns ahead matter as much as
the turn itself.

- A roundabout with no exit to show, an unknown maneuver and a turn with no side: straight (65).
- A fork with no side: the plain fork icon (172). Before, it kept the previous maneuver's icon.
- The turns ahead get the same icons as the turn itself: ramps and exits 172-174, forks
  144/145, merges 81/82, ferries 176, destinations 112-114, straight for the rest.

## Cluster cards

[gen5w-garage's cluster-icons](https://gen5w-garage.github.io/cluster-icons/) filmed every
display value 0-255 on a parked US Ioniq 5 (260903) while Google Maps guided. From it:

| Maneuver | Before | Now | What the card shows |
|---|---|---|---|
| Fork right / left (Android Auto) | 173 / 174 (the ramp cards) | 144 / 145 | a Y fork, the branch taken |
| Keep right / left (Android Auto's exact type 4 / 3, CarPlay 14 / 13) | 66 / 71 (slight turn); CarPlay 173 / 174 | 147 / 149 | bear off, the road going on in grey (the car navigation's own) |
| Exit right / left (Android Auto, CarPlay 8, 22, 23) | 81 / 82 (86 with no side) | 173 / 174 (172) | a ramp leaving the road |
| Merge right / left (Android Auto) | 65 (straight) | 81 / 82 | an S-curve onto the road beside |
| On-ramp U-turn / sharp (Android Auto's exact 19-20 / 17-18) | 173 / 174 | 72 / 73, 68 / 69 | the U-turn, the sharp turn |
| Train ferry (Android Auto, as the next turn) | nothing | 176 | the ferry |
| CarPlay left / right at exactly -45 / 45 | 145 / 144 (the Y fork) | 71 / 66 | a slight turn |
| CarPlay roundabout exits 1-19 (28-46) | one exact angle each (4th at 0 as 97, 5th at -45 as 104) | by the angle, as 6 / 7 | the exit taken |
| CarPlay arrive, ferries, follow the road, on-ramp in left-hand traffic; arrive at the end, change ferry, start with a U-turn, change highway | nothing | 112-114, 176, 172, 72 / 73 | |

Near a keep with no lanes to draw it, the `TURN` carries the road going on and the branch
taken (5 at 45, 8193 at 315: the site's "slight turns get the road going on").

Not changed, for a car check first: 0 and 1 draw a loading ring there, not a blank (the end
of guidance and CarPlay's departure send them); roundabouts at 22.5 degrees (32 / 33 draw an
exit every 22.5, a bare ring off that grid).

## Rerouting

Android Auto reports a reroute as status 3. With the car's own format on (`tbt_standard`),
a reroute still going after 1 second shows the cluster's "Recalculating..." (type 10,
`RECALC ROUTE`: drawn with a spinner on a US Ioniq 5, sent parked over adb, and on a Creta
Electric), until the new route's first turn, or the turn it had when Android Auto goes back
to guiding on the same route. Distances for the old turn don't replace it. A shorter reroute
leaves the turn as it is. Without it, the AR HUD broke for about a minute after a missed exit
on a US EV6 while Android Auto's new route settled.

## Lanes

The car navigation keeps running under a phone's guidance with no route, and sends the
lanes of each intersection it passes (`updateLaneInfo`, none marked). This mod
skips that call while a phone guides; Android Auto's lanes (with its recommended lanes
marked) go to the cluster alone.

The lane frame (`0xF1`, 81 bytes) has two status bits per arrow (0 hidden, 1 white, 2 blue, 3
grey) and up to three arrows per lane. The library's frame gave each lane one status, so only
its first arrow showed ("left + straight" as left). From the navigation message (`LaneFrame`),
every arrow shows, two directions as the car navigation's combined arrows (straight + left is
0x09 + 0x0c), with one recommended lane blue, several white, the rest grey. The strip shows
from 25 s ahead at the car's speed (200-1000 m, 500 m with no speed, metric only under 1 km),
stays for the maneuver, and goes with the step; the distance beside it is
`updateRemainDis` (HMG-API's `framework.navigation_cluster.update_remain_dis`), without which
the cluster draws an empty box there. Measured in parked tests on a Creta Electric.

CarPlay's lanes (LaneGuidance, each lane's angles and the highlighted ones) go through the same
frame and window, on the iPhone's meters to the maneuver; a U-turn lane is the U-turn arrow for
the traffic side. When the iPhone sends no meters, the lanes show at once, as before.

All of this is with "Turns in the car's own format" on. Off, both phones' lanes go out as before:
the library's frame (Android Auto) and the build's (CarPlay), one status per lane (1, or 2
recommended) with the first arrow shown, at once. That frame has been on US and Korean cars;
the two-bit frame has only been checked on a Creta Electric's cluster so far.

## Checking on a car

`adb shell dumpsys com.hkmc.micom.cluster` prints the last values the cluster service
was sent (type by name, direction, distance, bar, trap data). Once a second during a
drive, with the car's navigation and then Android Auto on the same route, it shows any
difference.
