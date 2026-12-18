#!/bin/sh
# The aa-tbt recipes port.py made (README.md). Public checks always; with AA_STOCK_LIBS (a
# folder of private stock copies of libautoreceiver_infobank.so, any names), also: port.py
# makes each recipe again from its library; the SDK's MemRecipe applies every aa-tbt
# recipe on its own library only (every other library refused, nothing written); and the
# ARM emulation runs each port's parser on its library's own code.
set -eu
HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
R=$HERE/../../recipes
python3 "$HERE/check.py"
if [ -z "${AA_STOCK_LIBS:-}" ]; then
    echo 'aa-tbt ports: stock-library checks skipped (set AA_STOCK_LIBS)'
    exit 0
fi
: "${HMGAPI_SDK:?set HMGAPI_SDK to the mod SDK}"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
# each library by its md5
for f in "$AA_STOCK_LIBS"/*; do
    [ -f "$f" ] || continue
    m=$(md5sum "$f" | cut -c1-8)
    [ -e "$TMP/$m.so" ] || ln -s "$f" "$TMP/$m.so"
done
for m in dbfe7bd2 48ee793a; do
    [ -e "$TMP/$m.so" ] || { echo "AA_STOCK_LIBS has no $m library (port.py's references)" >&2; exit 1; }
done
ported=""
for m in $(python3 "$HERE/check.py" --ports); do
    [ -e "$TMP/$m.so" ] || { echo "skip  aa-tbt-$m: no library with that md5 in AA_STOCK_LIBS"; continue; }
    python3 -I "$HERE/port.py" --dbfe "$TMP/dbfe7bd2.so" --us "$TMP/48ee793a.so" "$TMP/$m.so" --check "$R/aa-tbt-$m.recipe" 2>&1 | tail -1
    ported="$ported $TMP/$m.so"
done
javac -cp "$HMGAPI_SDK/lib/hmgapi-engine.jar" -d "$TMP" "$HERE/RecipeMatrixTest.java"
java -cp "$TMP:$HMGAPI_SDK/lib/hmgapi-engine.jar" RecipeMatrixTest "$R"/aa-tbt-*.recipe -- "$TMP"/*.so
[ -z "$ported" ] || python3 -I "$HERE/emulate.py" "$TMP/dbfe7bd2.so" $ported
