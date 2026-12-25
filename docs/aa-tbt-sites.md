# The Android Auto patch as relocatable recipes

`projection-tbt/recipes/aa-tbt.sites` is the turn-by-turn patch of
`libautoreceiver_infobank.so`, the same writes and added code as the fixed
`aa-tbt-48ee793a.recipe`, at places HMG-API finds on each library build by what the code looks
like (`hmgapi.engine.SiteFind`, `hooks.native_sites`, HMG-API 2.0). HMG-API tries the fixed
recipes first, so a build with a fixed recipe keeps using that one, then the relocatable ones in
order, and uses the first that fits.

The added code calls two of the library's STLport string helpers: the constructor from a range
and the destructor. Builds carry one of two or three copies of each (the compiler inlined them
differently), and a site matches one shape of code, so each combination in use is a recipe of
its own:

| Recipe | Constructor | Destructor |
|---|---|---|
| `aa-tbt.sites` | the `48ee793a` copy | the `48ee793a` copy |
| `aa-tbt-dtor2.sites` | the `48ee793a` copy | the other copy |
| `aa-tbt-ctor2.sites` | the other copy | the `48ee793a` copy |
| `aa-tbt-both2.sites` | the other copy | the other copy |
| `aa-tbt-ctor3.sites` | a third copy | the `48ee793a` copy |

The last four are generated from `aa-tbt.sites` by `projection-tbt/tools/aa-sites/gen.py`
(edit `aa-tbt.sites`, then run it; its `test.sh` fails if they're out of date). The other copies
take the same arguments and leave the string the same way: the constructor is
`(this, first, last)` into a string whose buffer pointers the caller has already set, the
destructor `(this)` frees a heap buffer and leaves the short one. The third constructor is the
`48ee793a` one with its small/large allocation as one `bl` to a local allocator, instead of the
inline size check and two calls (found and checked by VysseCodes).

## Where they fit

Checked against every Gen5W build of the library in the firmware packages we have (one build per
package, 10 builds in all; packages the server hadn't read yet aren't counted), plus two more
builds VysseCodes checked. Exactly one relocatable recipe fits each build; the others are
refused.

| md5 starts | Packages | Fixed recipe | Relocatable recipe | Cars |
|---|---|---|---|---|
| `48ee793a` | 156 | yes | `aa-tbt.sites` (same writes as the fixed one) | most US, Canadian and Korean cars, EV6 US 260903 |
| `c35367d5` | 14 | yes | `aa-tbt.sites` | US 2020–21: Ioniq Electric, Ioniq Hybrid and Plug-in, Kona Electric, Palisade, Santa Fe PHEV |
| `139270c8` | 8 | no | **`aa-tbt.sites`** | Middle East: Kona Electric, Tucson, Elantra N, Kona N, Palisade |
| `7f8fbddd` | 5 | yes | `aa-tbt.sites` | Brazil: Creta, Kona Electric, Palisade |
| `08779e22` | 1 | no | **`aa-tbt.sites`** | Ioniq 5 Canada (an older build) |
| `c4fbccdf` | 8 | yes | `aa-tbt-both2.sites` | Middle East and India: G70, Tucson, Venue, Exter, i20 |
| `9ee6c1d4` | 8 | no | **`aa-tbt-both2.sites`** | Middle East: Carnival, K8, Telluride |
| `90e39902` | 2 | yes | `aa-tbt-dtor2.sites` | G70 US and Canada 260903 |
| `4833dde6` | 1 | no | **`aa-tbt-ctor2.sites`** | Ioniq 5 Canada (an old build) |
| `a0bea1c4` | 1 | yes | `aa-tbt-ctor2.sites` | Ioniq 5 Canada 260206 |
| `e9002b05` | – | yes | `aa-tbt-ctor3.sites` (checked by VysseCodes) | Kia US and Canada 260206 |
| `dbfe7bd2` | – | yes | `aa-tbt-both2.sites` (checked by VysseCodes) | Ioniq 6 Canada 260206, US 260903 |

Where the fixed recipe says yes, that one is used; the bold ones are the builds only a relocatable
recipe covers. None of those four is a car on the mod's list yet.

`e9002b05` and `dbfe7bd2` weren't among the packages read; the Packages column counts only
those. Three older system images that some packages carry beside the current one also resolve,
each with one recipe.

## How it was checked

- On `48ee793a`, the recipe `SiteFind` resolves is the fixed recipe line for line: the same
  verify regions and md5s, the same writes, the same five import slots and the same added code.
- On `a0bea1c4`, the resolved recipe matches the hand-ported fixed one in every write and slot
  but the constructor: the hand port carries its own copy of the `48ee793a` constructor in the
  added code, the relocatable recipe calls the library's own.
- On all 13 copies of the library we read, and on `e9002b05`, the constructor and destructor each recipe resolves to are the
  ones the library's own `std::string` copy constructor and `RadioUtil::releaseRadioStationInfo()`
  call.
- Each site matches exactly once on every build it fits, with only the PC-relative calls in it
  left out of the comparison. The branch point in `NavigationStatusEndpoint::routeMessage()`,
  stack offsets included, is byte for byte the same on all ten builds.
- Where a site isn't there, `SiteFind` refuses the whole recipe: it never writes on a partial
  match.
- Not yet checked on a car with one of the new builds: if you have one, a drive with Android
  Auto directions on the cluster is the test.

The mod's Java side turns on only where the native patch is known to go on
(`AaTbtSupport`): a build with a fixed recipe, by its md5, or a build HMG-API has resolved one
of these recipes for. HMG-API 2.0 keeps each result in `/data/hmgapi/public/sites/projection-tbt/`,
named by the recipe, its md5 and the library's md5, and the mod looks for exactly the names of
the recipes it ships (noted in the zygote) for this library.

These recipes search the whole library for the string helpers, so HMG-API resolves them in the
background after an install or an update of the mod, and again a minute after a start if that
didn't finish. On a build only a relocatable recipe covers, Android Auto's first start after an
install can come before the result: its directions then stay off the cluster and HUD until the
head unit's next start. Builds with a fixed recipe don't wait.

Which cars can use it also depends on HMG-API's hook maps for their firmware and on the mod's
`system` list; a build covered here still needs those.
