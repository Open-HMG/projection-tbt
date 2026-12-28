# Phone Turn-by-Turn for HMG-API (CarPlay + Android Auto)

A mod for [HMG-API](https://github.com/Open-HMG/HMG-API), the mod manager for Hyundai,
Kia and Genesis Gen5W head units. It puts your phone's directions on the instrument
cluster and the HUD: Google Maps, Waze and others over Android Auto, Apple Maps and
others over CarPlay, **wired or wireless**.

It is the turn-by-turn half of the
[Wireless CarPlay + Android Auto](https://github.com/Open-HMG/hmgapi-wireless-cp-aa)
mod, moved here with its history so that:

- cars with wired phones only (or without the head unit's Wi-Fi hardware) can have it;
- a car whose HMG-API hook map lacks one turn-by-turn point no longer loses the wireless
  connection with it, and the other way round.

> **Here for now; moving to [Open-HMG](https://github.com/Open-HMG)** once its maintainers have
> looked at it (links to this repository keep working after the move).
>
> **Status: set up, not released.** Needs HMG-API 2.0.0 or newer, as the Wireless mod 3.0
> it ships with does. Built and tested off-car only (HMG-API 2.0 SDK). Nothing in this
> repository has been on a car as its own mod yet. Until it is released, turn-by-turn ships
> inside the Wireless mod 2.x (HMG-API 1.1).

## What it does

| | Android Auto | CarPlay |
|---|---|---|
| Next turn, distance and road name on the cluster and HUD | ✅ on the Android Auto library builds below | ✅ |
| The HUD's turn list, lanes, destination and remaining distance | ✅ | ✅ where the phone sends them |
| Turns in the car's own format near a maneuver (AR HUD arrow, distance bar) | setting, off by default | setting, off by default |
| The intersection's side streets around the arrow | with the car's own format: from the lanes | — |
| The car's own navigation stays off the cluster while the phone guides | ✅ | ✅ |

Settings are in the HMG-API app (pick the mod in its list). The first time it starts, the
mod takes over the turn-by-turn settings you had in the Wireless mod 2.x ("Turn-by-turn on
the cluster and HUD", the car's own format), unless you've already
saved settings of its own: HMG-API doesn't carry settings from one mod to another. The
"Turn-by-turn on the cluster and HUD" switch is kept for that; turning the mod off in
HMG-API does the same.

How it works, in short:

- **Android Auto:** the car's Android Auto library is patched in memory (the file stays
  stock) so Maps' turn data reaches the mod, which sends it to the cluster through
  HMG-API (`AaTurns`). It only runs on library builds it has a verified patch for; on any
  other, Android Auto's turns stay off and the car's navigation keeps the cluster.
- **CarPlay:** the mod asks the iPhone for route guidance over iAP2 and sends it to the
  cluster (`CpTurns`). No file is patched.
- **Formats and findings:** [docs/cluster-turns.md](docs/cluster-turns.md),
  [docs/ar-hud.md](docs/ar-hud.md), [docs/intersections.md](docs/intersections.md).

## Cars

The list is `system` in [`projection-tbt/mod.json`](projection-tbt/mod.json): the same
models, regions and head unit software as the Wireless mod, without needing the
Wi-Fi hardware. It needs a hook map for the car in HMG-API
([Supported cars](https://github.com/Open-HMG/HMG-API/wiki/Supported-cars)). That is
52 of the 54 builds HMG-API has a map for, in the USA, Canada, Korea, Brazil, the Middle
East, India, Japan, Singapore and Indonesia; not yet the Kia EV6 in Korea (260902) and
India (260430). The builds were added from stock files; as the status above says, none of
them has run this mod on a car yet.

Android Auto's turns also need one of these library builds (`libautoreceiver_infobank.so`);
every build in the list has one:

| md5 starts | Cars it was built from |
|---|---|
| `48ee793a` | Ioniq 5 and EV6 US 260507, EV6 Canada 260206, Creta Electric India 260902 |
| `a0bea1c4` | Ioniq 5 Canada 260206 |
| `dbfe7bd2` | Ioniq 6 Canada 260206 and US 260903 |
| `c4fbccdf` | G70 Middle East 260326, Hyundai India 260430 (V010) |
| `90e39902` | G70 Canada and US 260903 |
| `7f8fbddd` | Hyundai Brazil 260415 (Creta, Kona Electric, Palisade) |
| `c35367d5` | Hyundai US 260507 (Elantra, Sonata, Santa Fe, Kona, Palisade 2020-22, Ioniq) |
| `e9002b05` | Kia Canada 260206 (Niro, Sportage, Seltos, Forte, Soul, Carnival, Telluride) |

For a library build without a fixed recipe, HMG-API 2.0 tries the relocatable ones
(`recipes/aa-tbt*.sites`), which find the patch's places by what the code looks like. They fit
four more builds from the firmware packages we've read, none of them a car on the list yet:
Middle East (Kona Electric, Tucson, Palisade and Kia Carnival, K8, Telluride) and two older
Canadian Ioniq 5 builds. [docs/aa-tbt-sites.md](docs/aa-tbt-sites.md) has which builds, and how
it was checked.

## Updating from the Wireless mod 2.x

Until 3.0, turn-by-turn was part of
[Wireless CarPlay + Android Auto](https://github.com/Open-HMG/hmgapi-wireless-cp-aa). To
keep your directions on the cluster and HUD:

1. **Update Wireless to 3.0 first.** It has no turn-by-turn of its own.
2. **Then install this mod.** Next to Wireless 2.x it turns the Wireless mod off (below).
3. Your turn-by-turn settings come with you: this mod takes them over the first time it
   starts.

Going back: remove this mod first, then install Wireless 2.2, which has turn-by-turn built in.

## With the Wireless mod

Neither mod requires the other.

- **Wired only:** install this mod alone.
- **Wireless:** install both, and **update Wireless to 3.0 first**. Wireless 2.x still
  carries these hooks, so the two conflict, and of two mods that conflict HMG-API loads the
  first in load order: this one (`projection-tbt` comes before `wireless-carplay-aa`).
  Installed next to 2.x, this mod turns the Wireless mod off (Wireless 2.2's hooks are also
  refused for `framework.navigation_cluster.update_tbt_info`, which this mod replaces).
- In the CarPlay app the two cooperate without a dependency: the Wireless mod keeps asking
  the iPhone for route guidance after its Bluetooth-to-Wi-Fi handover, and this mod ignores
  that handover's disconnects. The whole agreement is in the Wireless repository's
  [docs/tbt-contract.md](https://github.com/Open-HMG/hmgapi-wireless-cp-aa/blob/main/docs/tbt-contract.md).
- **NEMESIS:** HMG-API 2.0 is never installed alongside NEMESIS, so this mod has no NEMESIS
  package (NEMESIS's `projection.tbt` and `enhanced.projection` sent the phone's turns
  themselves).

## Building and testing

With the HMG-API mod SDK (`hmgapi-sdk.json` pins it; `./build.sh sdk` in HMG-API builds
one), a JDK and the Android SDK:

```sh
$HMGAPI_SDK/bin/build-mod.sh projection-tbt out
HMGAPI_SDK=$HMGAPI_SDK sh projection-tbt/test.sh          # the engine: plan, apply, restore
for t in aaturns cpturns aa-support aa-text settings-import dipo-part ceev-tbt recipes; do
    HMGAPI_SDK=$HMGAPI_SDK sh projection-tbt/tools/$t/test.sh
done
```

No car files or keys are needed; the recipe tests on real libraries skip without the
private stock trees. Hook points live in HMG-API: `hooks.points` here only names points
HMG-API already has, and a new one is a HMG-API pull request first.

Releases: a tag `v<version>` drafts a signed release
([CONTRIBUTING](CONTRIBUTING.md#releases-maintainers)).

### Hook points this mod is waiting for

A mod can only declare points HMG-API already maps on every car it lists: one missing
point turns all of a mod's hooks off on that car. So these stay out of `mod.json` until
HMG-API has them:

| For | Points | Where it stands |
|---|---|---|
| The distance bar under Android Auto, in the car navigation's own frame so its speed-limit sign stays ([docs/ar-hud.md](docs/ar-hud.md)) | `framework.navigation_cluster.update_tbt_trap_info`, `…update_tbt_trap_info_new`, `framework.navi_tbt_trap_info`, `.new`, `.bar_graph_level` | proposed in Open-HMG/HMG-API#546 (mapped on the Creta Electric India, missing elsewhere until a stock tree or Car Report maps them); meanwhile by name (below) |
| Whether the car has an AR HUD ([docs/cluster-turns.md](docs/cluster-turns.md#without-an-ar-hud)) | `framework.usm_manager.hud_ar_view` | proposed in Open-HMG/HMG-API#546, as above; meanwhile by name |

Until then these are reached by name, on classes HMG-API's points give, and fail safe (logged,
the feature off) where a name isn't there:

- `NavigationCluster.updateTBTTrapInfo` (17 ints) and `updateTBTTrapInfoNew` (one
  argument), hooked on the class of `framework.navigation_cluster.update_tbt_info`, in the car
  navigation (`TrapBar`);
- `NaviTbtTrapInfo`'s `Parcel` constructor and its `barGraphLevel` field (`TrapBar.copy`);
- `USMManager.getHUD_ARView()`, `getHUD_Type()` and `getHUD_ModeStatus()`, called on `framework.usm_manager.new` (`ArHud`).

### Still to come over

Two open pull requests on the Wireless repository are not merged here yet, because they
conflict with the ones that are: route details from the full navigation message
([#112](https://github.com/Open-HMG/hmgapi-wireless-cp-aa/pull/112), with
[#111](https://github.com/Open-HMG/hmgapi-wireless-cp-aa/pull/111)).

## Credits

This mod is many people's work. Thank you:

- **[VysseCodes](https://github.com/VysseCodes)**: [HMG-API](https://github.com/Open-HMG/HMG-API)
  and the Wireless CarPlay + Android Auto mod this came out of, including the first
  Android Auto and CarPlay turn-by-turn in it, and before that
  [HMG Leafia Plus](https://github.com/VysseCodes/HMG-Leafia-Plus).
- **[xwtk](https://github.com/xwtk)**: [NEMESIS](https://github.com/xwtk/hmg_nemesis) and
  its package *Turn-by-Turn Guidance for Phone Projection* (`projection.tbt`). The Android
  Auto library patch in `projection-tbt/recipes/aa-tbt-*.recipe` reproduces, in memory, the
  changes of that package's library build (see [NOTICE](NOTICE.md)).
- **[Isaac Wisdom](https://github.com/isaacwisdom)**: the CarPlay maneuver fix that made
  CarPlay's turns reach the cluster at all, later CarPlay turn fixes, and reviews.
- **[Weab-chan](https://github.com/Weab-chan)**: the Ioniq 6 Android Auto library patch
  (`aa-tbt-dbfe7bd2`) and its checks (`tools/ceev-tbt`).
- **[AwsomeFox](https://github.com/AwsomeFox)**: the car's own turn format and the AR HUD
  under Android Auto and CarPlay, side streets from the lanes, and the split into this
  repository.
- **[ch0iiih](https://github.com/ch0iiih)**:
  [HMG_Phone_Projection_TBT](https://github.com/ch0iiih/HMG_Phone_Projection_TBT) (AGPL-3.0).
  Several fixes here follow its findings (named in the commits).
- **[KSubedi](https://github.com/KSubedi)** and the testers of
  [Ultimate Wireless Projection](https://github.com/KSubedi/ultimate-wireless-projection)
  (formerly Evergreen's CarPlay AR builds): road-test findings on Apple Maps' highway exits,
  stale turns and late details, used in the CarPlay turn handling (no code taken).
- **[zpoon](https://github.com/zpoon)**: [Evergreen](https://github.com/zpoon/gen5w-Evergreen),
  and reviews and fixes across Open-HMG.
- **[hwjang1](https://github.com/hwjang1)**: checked the car's own turn format with CarPlay
  on a Korean EV6 with the AR HUD.
- **Bryan Lieberman, Narayan, lemoyneiv, SafariForest, mantene, Joshua Auger, Ian Fisher,
  DrTaru, Conor McBride** and everyone else in this repository's history
  (`git shortlog -sn`), and the owners who drove test builds and sent logs.
- References for the protocols: [aa-proxy-rs](https://github.com/aa-proxy/aa-proxy-rs) and
  [open-android-auto](https://github.com/mrmees/open-android-auto).

## Licence

[AGPL-3.0](LICENSE), as HMG-API and the Wireless mod. Not affiliated with or endorsed by
Hyundai, Kia, Genesis, Apple or Google. Modifying a head unit is at your own risk.
