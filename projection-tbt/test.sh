#!/bin/sh
# Off-car test of the turn-by-turn mod on the patch engine. It changes no stock file (its
# hooks and its library patches are in memory), so no car files are needed: the plan must be
# clean and the apply changes nothing on /system.
# Runs with the HMG-API mod SDK (HMGAPI_SDK, set by the mod workflow).
#   HMGAPI_SDK=<sdk> projection-tbt/test.sh [product] [onebin]
set -e
M=$(cd "$(dirname "$0")" && pwd)
export HMGAPI_PRODUCT=${1:-CVEV.USA.0000.V015.012.260507}
export HMGAPI_ONEBIN=${2:-cvev_us}
PRODUCT=$HMGAPI_PRODUCT ONEBIN=$HMGAPI_ONEBIN
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
R=$T/root
. "${HMGAPI_SDK:?set HMGAPI_SDK to the unpacked HMG-API mod SDK}/test/lib.sh"

mkdir -p $R/system/app $R/system/lib $R/system/etc/permissions $R/system/onebin/$ONEBIN $R/data/hmgapi/mods $R/data/hmgapi/settings
: > $R/system/onebin/$ONEBIN/featurexml.cfg
printf 'ro.build.product=%s\n' "$PRODUCT" > $R/system/build.prop
printf 'ro.build.product=%s\nro.board.platform=tcc803x\nro.build.version.release=4.4.2\nro.mobis.onebindir=%s\n' "$PRODUCT" "$ONEBIN" > $R/props.txt
install_mod "$M"
BEFORE=$(tree)

eng plan
check "plan has no problems" 0 $rc
[ $rc = 0 ] || echo "$out"
eng apply
check "apply" 0 $rc
[ $rc = 0 ] || echo "$out"
# a "sites" line names a library this made-up unit doesn't have (HMG-API 2.0 says so for a
# relocatable recipe): a note, not a change
check "nothing on /system changes" "" "$(echo "$out" | grep '/system/' | grep -v '^sites ' || true)"
check "no props, no feature files" "" "$(cat $R/settings.txt 2>/dev/null; ls $R/system/etc/permissions)"

eng restore
check "restore exit" 0 $rc
check "/system byte-identical to before" "$BEFORE" "$(tree)"

# ---- the relocatable Android Auto recipes: the names HMG-API's engine gives its results are the
# ones AaTbtSupport looks for. A made-up library (random code, no stock file) at the real one's
# path: no shipped recipe fits it, so the engine keeps a .why for each, named as the .recipe
# would be. One more recipe, made for this library, does fit.
AA=$R/system/lib/libautoreceiver_infobank.so
MOD=$R/data/hmgapi/mods/$(basename "$M")
SITES=$R/data/hmgapi/public/sites
mkdir -p "$T/aa"
javac --release 8 -Xlint:-options -nowarn -d "$T/aa" "$M/src/hmgapi/mods/tbt/AaTbtSupport.java" \
    "$M/tools/aa-sites/test/hmgapi/mods/tbt/AaSupported.java"
# does AaTbtSupport take the made-up library with the results in this folder?
supported() { java -cp "$T/aa" hmgapi.mods.tbt.AaSupported "$MOD/recipes" "$1" "$AA" 2>&1 | grep -v '^Picked up '; }
java -cp "$ENGINE:$HMGAPI_SDK/test/hmgapi-engine-test.jar" hmgapi.engine.SiteFindTest --elf "$AA" 1 0
python3 - "$MOD" "$AA" <<'PY'
import hashlib, json, sys
mod, lib = sys.argv[1:]
window = hashlib.md5(open(lib, 'rb').read()[0x2100:0x2120]).hexdigest()
open(mod + '/recipes/aa-tbt-made-up.sites', 'w').write(
    'id aa-tbt-made-up\nfile /system/lib/libautoreceiver_infobank.so\nsite s 32 %s\nverify s 32\npatch s+0x10 00bf\n' % window)
m = json.load(open(mod + '/mod.json'))
m['hooks']['native_sites']['libautoreceiver_infobank.so'].append('recipes/aa-tbt-made-up.sites')
json.dump(m, open(mod + '/mod.json', 'w'))
PY
check "no results yet: the made-up library isn't supported" false "$(supported "$SITES")"
eng sites
check "engine sites" 0 $rc
KEPT=$SITES/$(basename "$M")
check "a result for the recipe that fits" 1 "$(ls "$KEPT" | grep -c '\.recipe$')"
check "AaTbtSupport finds it under the engine's name" true "$(supported "$SITES")"
rm -f "$KEPT"/*.recipe
check "a reason for each shipped recipe, which none fits" "$(ls "$M"/recipes/aa-tbt*.sites | wc -l | tr -d ' ')" "$(ls "$KEPT" | grep -c '\.why$')"
check "... and with only reasons, not supported" false "$(supported "$SITES")"
for w in "$KEPT"/*.why; do
    n=$(basename "$w" .why)
    rm -rf "$T/one" && mkdir -p "$T/one/$(basename "$M")"
    cp "$w" "$T/one/$(basename "$M")/$n.recipe"
    check "AaTbtSupport looks for the engine's name: $n" true "$(supported "$T/one")"
done
exit $fail
