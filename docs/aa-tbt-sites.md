# The Android Auto patch as a relocatable recipe

`projection-tbt/recipes/aa-tbt.sites` is the turn-by-turn patch of
`libautoreceiver_infobank.so`, the same writes and added code as the fixed
`aa-tbt-48ee793a.recipe`, at places HMG-API finds on each library build by what the code looks
like (`hmgapi.engine.SiteFind`, `hooks.native_sites`, HMG-API 2.0). HMG-API tries it after the
fixed recipes, so a build with a fixed recipe keeps using that one.

## Where it fits

Checked against every Gen5W build of the library in the firmware packages we have (one build per
package, 10 builds in all; packages the server hadn't read yet aren't counted):

| md5 starts | Packages | Fixed recipe | `aa-tbt.sites` | Cars |
|---|---|---|---|---|
| `48ee793a` | 156 | yes | fits (same writes as the fixed one) | most US, Canadian and Korean cars, EV6 US 260903 |
| `c35367d5` | 14 | no | **fits** | US 2020–21: Ioniq Electric, Ioniq Hybrid and Plug-in, Kona Electric, Palisade, Santa Fe PHEV |
| `139270c8` | 8 | no | **fits** | Middle East: Kona Electric, Tucson, Elantra N, Kona N, Palisade |
| `7f8fbddd` | 5 | no | **fits** | Brazil: Creta, Kona Electric, Palisade |
| `08779e22` | 1 | no | **fits** | Ioniq 5 Canada (an older build) |
| `a0bea1c4` | 1 | yes | no (its string constructor differs) | Ioniq 5 Canada 260206 |
| `c4fbccdf` | 8 | no | no (string helpers differ) | Middle East and India: G70, Tucson, Venue, Exter, i20 |
| `9ee6c1d4` | 8 | no | no (string helpers differ) | Middle East: Carnival, K8, Telluride |
| `90e39902` | 2 | no | no (its string destructor differs) | G70 US and Canada 260903 |
| `4833dde6` | 1 | no | no (its string constructor differs) | Ioniq 5 Canada (an old build) |

`dbfe7bd2` (Ioniq 6 Canada 260206, US 260903) wasn't among the packages read; it has its fixed
recipe.

## How it was checked

- On `48ee793a`, the recipe `SiteFind` resolves is the fixed recipe line for line: the same
  verify regions and md5s, the same writes, the same five import slots and the same added code.
- Each site matches exactly once on every build it fits, with only the PC-relative calls in it
  left out of the comparison. The branch point in `NavigationStatusEndpoint::routeMessage()`,
  stack offsets included, is byte for byte the same on all ten builds.
- Where a site isn't there, `SiteFind` refuses the whole recipe: it never writes on a partial
  match.
- Not yet checked on a car with one of the four new builds: if you have one, a drive with
  Android Auto directions on the cluster is the test.

## The rest

The five builds it doesn't fit have different copies of the two STLport string helpers the
added code calls. A second relocatable recipe with sites for those copies would cover them;
HMG-API tries the recipes in order, so it can sit beside this one.
