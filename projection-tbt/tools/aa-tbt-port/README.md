# Android Auto turn-by-turn on the other library builds

`aa-tbt-dbfe7bd2` (`tools/ceev-tbt`) carried to every other build of
`libautoreceiver_infobank.so` on a build HMG-API has a map for. Each recipe targets only
the stock library with its MD5 and patches process memory, not the file. No car has run
them yet: these are off-car results only.

| Recipe | Stock MD5 | Builds (HMG-API maps) |
| --- | --- | --- |
| `aa-tbt-c4fbccdf` | `c4fbccdf63f7d823f24010afec43c937` | `genesis/ikfl/mes/260326`, `hyundai/su2ifl/ind/260430` |
| `aa-tbt-90e39902` | `90e39902f4c577cf10cd5b9afa299419` | `genesis/ikfl/can/260903` |
| `aa-tbt-7f8fbddd` | `7f8fbddd1622690bc259dfeb730ccd64` | `hyundai/hmc/bra/260415` |
| `aa-tbt-c35367d5` | `c35367d5b2861590e4af4bd76c65ff27` | `hyundai/hmc/usa/260507` |
| `aa-tbt-e9002b05` | `e9002b058cd5e7388b295bee038f05e8` | `kia/sg2ev/can/260206` |

## How they're made

`port.py` finds every site from the library's exported symbols and refuses unless the
code there is the dbfe7bd2 build's: the same instructions and registers, branch and call
targets reaching the same symbol (imports by name, through the PLT), literal-pool offsets
aside, each site at the same place in its function, the same stock bytes at each write.
It checks, against the dbfe7bd2 build:

| What | Why |
| --- | --- |
| `Controller::sendVersionRequest` | the minor-version immediate at +0x12 (`movs r6,#4` → `#6`) |
| `NavigationStatusEndpoint::routeMessage` | the unknown-type fallback at +0xe8 (`mvn r4,#0xfc`) becomes the branch to the parser, which returns to +0xec with the endpoint in r4, type in r2, data in r6, length in r5 |
| `NavigationStatus_NavigationStatusEnum_IsValid` | `cmp r0,#2` → `#3` (rerouting); still folded with the RdsType, VideoFocusReason and HdAcquisionState validators, the same 33 bytes |
| `NavigationStatusCallbacks` distance, status and next-turn callbacks and their thunks | one 240-byte block in the same layout; the thunks subtract 16 and reach their callbacks |
| `std::string::_M_assign` | the parser's string assign (STLport layout: end at +0x10, begin at +0x14) |
| `PhoneStatus.nativeReportAction` | its cleanup calls the string destructor helper the parser uses |
| `NavigationStatusEndpoint` handlers before `routeMessage` | the callback interface at +0x2c |

The string destructor helper is compiled one of two ways: as in dbfe7bd2 (freeing through
a local helper), or as in 48ee793a (freeing inline: `operator delete` above 0x80 bytes,
else the node allocator). All five builds here have the 48ee793a form; `port.py` checks it
against that build's, so it needs both libraries.

The recipe is then aa-tbt-dbfe7bd2's: the same three writes, the same eight guards at the
same places (the destructor guard is the helper's own length, 40 bytes here), and the same
parser segment, byte for byte except its five import slots (next-turn thunk, distance
thunk, `_M_assign`, the destructor helper, the return into `routeMessage`). The sites:

| Recipe | Version imm | Fallback | IsValid | Imports |
| --- | --- | --- | --- | --- |
| `aa-tbt-c4fbccdf` | `0xb8702` | `0xbe57c` | `0x144eda` | `0xaaf11 0xaae5b 0xaa005 0xa9321 0xbe581` |
| `aa-tbt-90e39902` | `0xb87da` | `0xb868c` | `0x144f1a` | `0xa9945 0xa988f 0xaa9b9 0xa6f59 0xb8691` |
| `aa-tbt-7f8fbddd` | `0xb6162` | `0xb5b24` | `0x144f1a` | `0xa8bd5 0xa8b1f 0xade8d 0xa6411 0xb5b29` |
| `aa-tbt-c35367d5` | `0xbccee` | `0xb7818` | `0x144efa` | `0xa69bd 0xa6907 0xad265 0xa6131 0xb781d` |
| `aa-tbt-e9002b05` | `0xaff6e` | `0xba670` | `0x144eda` | `0xadf45 0xade8f 0xad181 0xa72b9 0xba675` |

The recipes hold only hashes, offsets and the bytes they write; `port.py` prints offsets
and symbol names, never library bytes.

```sh
python3 -I projection-tbt/tools/aa-tbt-port/port.py --dbfe <dbfe7bd2 library> \
    --us <48ee793a library> <library> -o projection-tbt/recipes/aa-tbt-<md5>.recipe
```

A new build of the library gets its recipe the same way; then add it to `PORTS` in
`check.py`, `hooks.native` in `mod.json`, and its MD5 to `AaTbtSupport`. `port.py` makes
`aa-tbt-dbfe7bd2` itself again from the dbfe7bd2 library, which is how it was checked.

## Tests

```sh
sh projection-tbt/tools/aa-tbt-port/test.sh
```

Without stock files, `check.py`: each port is aa-tbt-dbfe7bd2's parser but its import
slots, every write inside its guard, the imports where the guards say, and every aa-tbt
recipe in `hooks.native` with its MD5 in `AaTbtSupport`.

With `AA_STOCK_LIBS` (a folder of private stock copies of the library, any names) and
`HMGAPI_SDK`, also:

- `port.py --check`: each recipe comes out the same from its library;
- `RecipeMatrixTest`: the SDK's own `MemRecipe` applies every aa-tbt recipe on its own
  library (three code placements, only its sites written, imports resolved, each guard
  refusing when changed) and refuses it, writing nothing, on every other library;
- `emulate.py`: as `tools/ceev-tbt/emulate.py`, each library's own `sendVersionRequest`,
  `routeMessage`, string helpers and callback thunks run in Unicorn with the recipe in
  emulated memory: the version request, statuses 0-4 (3 only patched), legacy and modern
  turns and distances, long and multi-byte road names, four code placements, unknown
  types, truncated and malformed messages, registers and stack kept. Addresses come from
  each library's symbols.

Needs Python 3 with `pyelftools`, `capstone` and `unicorn`, and a JDK.
