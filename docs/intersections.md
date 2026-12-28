# Intersections on the cluster: side streets from Android Auto's lanes

Korean cars' own navigation draws each turn's intersection on the cluster: the roads around
the turn arrow ("side streets", the 16-bit `sideStreet` of `updateTBTInfo`;
[cluster-turns.md](cluster-turns.md) has the bits). US and Canadian cars send 0, no roads.
With "Turns in the car's own format" (`tbt_standard`) on, this mod draws them under Android
Auto from the lanes Maps sends. There's no separate setting: it's part of that switch.
Nothing here is the car's code; it describes what it does.

## Why US cars send no side streets

The navigation engine (`libExSLNavi.so` in `com.mnsoft.navi`, the same MnSoft engine as in
Korea) works the side streets out for every turn:
`Navi::CLUSTER::Turn::CInformation::MakeSideStreet` and its roundabout and "normal"
variants, from the road graph around the turn point. But at start `CInformation` asks
`IsSupportSideStreet()`, which is "the nation is Korea", and keeps the answer in a flag that
all three read first. Everywhere else they return at once, and the turn goes out with 0. On
the US Ioniq 5 (NEEV23, 260507), the engine's `FrameCluster::sendTurnData` sent `TURN` 39
times on a drive, every time with side streets 0.

## From the lanes

Android Auto sends the lanes before many turns, each lane with the ways its arrows point
and whether it's recommended (the highlighted lanes on Maps' screen). For any maneuver the
cluster shows as a `TURN` near it (turns, slight and sharp turns, straight on, name changes,
merges and on-ramps), `AaTurns.laneDiagram` draws the intersection from them:
- **The roads are the lanes' arrows**, and only those: ahead 0, slight ±45, turn ±90, sharp
  ±135. U-turn arrows add nothing (the road behind has no bit). Maps' instruction adds no
  road of its own: at a T where Maps says "straight on", the cluster draws the T.
- **The way out is the highlighted lane's arrow**, and the cluster's arrow (the blue path)
  turns to it, whatever Maps' instruction says: a "turn right" with only a slight-right
  lane points at 45; a "straight on" whose highlighted lanes turn right points right. A
  highlighted lane with several arrows (straight + right), or highlighted lanes pointing
  different ways: the arrow nearest the instruction's angle. No lane highlighted: the
  arrow nearest the instruction.
- Only with two roads or more. A single road is just the arrow, so it sends 0.
- **The lanes must be the step's own.** Each navigation-state message (its dump, `S …`,
  comes first) starts with none, and lanes that came in it before its turn go with that
  turn, so a step without lanes never shows the last step's. Lanes that come after the
  turn redraw it at once; lanes that come before it don't touch the turn still shown.
- **Until a turn's lanes come, the cluster keeps the plain instruction** (the projection
  icon, bar off), not the car's `TURN` without its roads: Maps often sends a turn some
  hundreds of meters before its lanes, and the junction was drawn bare, then redrawn.
  A turn with no lanes by `LANE_WAIT_M` (150 m) goes out as the car's `TURN` without side
  streets, so turns that never get lanes still have the AR HUD arrow and the distance bar.
  Only with an AR HUD: without one, the near view keeps its own timing (15 s ahead at the
  car's speed, with the distance gliding between Maps' messages, [cluster-turns.md](cluster-turns.md)),
  and a turn whose lanes come late is redrawn with its roads when they do.

What it can't show: a road no lane may turn into (a one-way street, a banned left), and the
intersection at turns that come without lanes. On the 2026-11-03 captures about a third of
the steps had lanes. The library marks a lane recommended, not which of its arrows (see
ch0iiih-fixes #9), so the instruction only chooses among the recommended lane's arrows.
Only the main display's arrow follows the lanes: the HUD's turn list keeps Maps' icon.
U-turns and roundabouts keep the car's own types, with no side streets.

## Highway exits, forks and keep left/right

Maps' maneuver type alone drew some interstate junctions wrong: a "keep right" where one
lane of five leaves drawn as a fork, an "exit" where the road splits two and two drawn as an
exit. For Maps' exits, forks and keep left/right that come with their lanes in the step
message (each lane's arrows, each arrow marked recommended or not), and on-ramps where they turn, the lanes decide
(`AaTurns.highway`):
- **The side** is the way the lanes taken lean, not Maps' side. The lanes taken are those
  with a recommended arrow; an option lane counts only the way it's taken.
- **Exit or fork:** a lane "goes on" if it has an arrow, not the one taken, that goes
  straight or leans away from the exit (the road may bend); a lane whose arrows all lean to
  the exit leaves, recommended or not. More lanes going on than leaving: the road goes on and
  this leaves it, the car's exit (`EXIT_RIGHT`/`EXIT_LEFT`). Otherwise the road splits: its
  fork (`FORK_2` with an AR HUD, the take-the-branch views without). One lane leaving beside
  one going on stays the exit Maps calls it.
- **Staying on:** a keep left/right whose lanes taken go straight only while the rest all
  lean one way (keep left past an exit): a straight-on `TURN` with the leaving road beside
  it, from the lanes. Maps' exits and forks stay what they are: an exit's own lane may run
  straight while the road bends away.
- **A turn at an intersection:** Maps also says on-ramp or fork for a turn from a street onto
  a highway. When the lanes taken all go one way and at least one of them has a normal turn
  arrow, it's drawn as a turn (`TURN` at 90/270) with the lanes' roads; when they're all sharp
  arrows, as a sharp turn. On-ramps too, which nothing else here covers
  (`AaTurns.streetTurn`). Seen on a US Ioniq 5: a left onto US-19 with lanes left | left |
  straight | straight was drawn as a branch off a road going on. An exit whose lanes have turn
  arrows stays an exit, on that side: the turn at the end of the ramp is Maps' next step.
- **Streets:** Maps says keep left/right on streets too. With a normal or sharp turn arrow
  on any lane, a keep is drawn as an intersection from its lanes, as before. So is a keep that
  leaves with fewer than four lanes: straight | slight right, or two straight and one slight
  right, can be a street's Y-split or a highway's, and the lanes don't say which. It's a
  slight turn (`TURN` at 45) with the road going on beside it. Maps' exits and forks need no
  such count.
- Anything else (no lanes, none or all recommended, no lane going on, the lanes taken leaning
  both ways): Maps' maneuver, as before; with lanes, a slight exit is an exit, not the slight
  turn the library makes it. The far icon is always Maps'.
- A new step's lanes come before its turn. Until the turn is in, the maneuver still shown is
  drawn without them.

Which event each arrives as is the library's (the table in the `aa-tbt` recipes' parser, the
same in all eight): keep left/right and slight exits are `SLIGHT_TURN`, other exits `OFF_RAMP`,
forks `FORK`, and any step whose text starts "keep", "slight", "bear" or "stay" left/right is
`SLIGHT_TURN` too. So the rule goes by the message's exact type (keeps 3 and 4, exits 21-24,
forks 25 and 26), not the event.

The rule is from how Maps lays out lanes, not yet from highway captures: the 2026-11-03
drives have none. HMG-API's log line for each maneuver has `lanes: event … side …` when
this rule decided it, and the step's lanes (`sl`/`sr` slight, `L`/`R` normal, `hl`/`hr` sharp).

Tested in `tools/aaturns/test.sh`.

CarPlay's standard turns send side streets 0: the lanes method is Android Auto's.

## Removed

Earlier test settings drew side streets other ways: the car navigation's own (an engine
patch, `navi_side_streets`), its road graph read for Android Auto's turns (`navi_road_graph`,
`tbt_map_side_streets`, ported from ch0iiih's native helper), and the iPhone's junction
angles for CarPlay (`tbt_side_streets`). They went in favour of the lanes, the one method
that matched what the driver sees on Maps; see this file's history for them.
