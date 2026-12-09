#!/bin/sh
# The release files for one tag: the mod signed with the author key, its NEMESIS
# packages and SHA256SUMS, in out/assets. Run by .github/workflows/release.yml; runs
# the same on a computer:
#   HMGAPI_SDK=<unpacked SDK> .github/release.sh <tag> <author key>
# The tag must be v<mod.json version>. The key must be the author key below
# (.github/mod-key.pub): Phone Turn-by-Turn's own key, used for no other mod (one key per
# mod, HMG-API's docs/mod-repos.md). Changing it later needs a key handover signed by
# this key (key-handover.json, the mod reference's "Moving to a new key").
set -e
MOD=projection-tbt
UUID=e5b72fe0-5b85-8d49-9a2f-cd175f08e9cb
TAG=${1:?usage: release.sh <tag> <author key>}; KEY=${2:?usage: release.sh <tag> <author key>}
SDK=$(cd "${HMGAPI_SDK:?set HMGAPI_SDK to the unpacked HMG-API mod SDK}" && pwd)
cd "$(dirname "$0")/.."
case $KEY in /*) ;; *) KEY=$PWD/$KEY ;; esac
V=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["version"])' "$MOD/mod.json")
[ "$TAG" = "v$V" ] || { echo "tag $TAG, but $MOD/mod.json's version is $V: tag v$V"; exit 1; }
# the catalogue entry's repo and download come from mod.json's "repo" (where this repository is)
REPO=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1])).get("repo", ""))' "$MOD/mod.json")
case $REPO in https://github.com/*/*) ;; *) echo "$MOD/mod.json: \"repo\" is $REPO, wanted https://github.com/<owner>/<repo>"; exit 1 ;; esac
# signing reads <key>.pub beside the key: the committed one (a .pub already there must be it)
ENG="java -cp $SDK/lib/hmgapi-engine.jar hmgapi.engine.Signing"
p=$($ENG uuid .github/mod-key.pub)
[ "$p" = "$UUID" ] || { echo ".github/mod-key.pub is author key $p, wanted $UUID"; exit 1; }
if [ -f "$KEY.pub" ]; then cmp -s "$KEY.pub" .github/mod-key.pub || { echo "$KEY.pub isn't .github/mod-key.pub: wrong key?"; exit 1; }
else cp .github/mod-key.pub "$KEY.pub"; fi
rm -rf out/build out/work out/packages out/dist out/assets
# the road-graph reader is built from its source for the release (files/ holds the last build)
sh "$MOD/native/navigraph/build.sh"
sh "$SDK/bin/build-mod.sh" "$MOD" "out/build/$MOD" "out/work/$MOD"
Z=$(HMGAPI_MOD_BUILD="$PWD/out/build/$MOD" sh "$SDK/bin/mkmodpkg.sh" "$MOD" "$KEY" | tail -1)
[ "$(basename "$Z")" = "$MOD-$V.zip" ] || { echo "$Z"; echo "signing failed: is the key (MOD_KEY) the private half of .github/mod-key.pub, author $UUID?"; exit 1; }
# the signature must check out with the author's UUID, as the engine checks it on the car
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
unzip -q "$Z" -d "$W"
$ENG verify "$W" "$UUID"
sh "$SDK/bin/mknemesismod.sh" "$Z" out/dist
mkdir -p out/assets
cp "$Z" out/dist/"$MOD-$V"-nemesis.zip out/dist/"$MOD-$V"-nemesis-package.zip out/assets/
(cd out/assets && sha256sum *.zip > SHA256SUMS && cat SHA256SUMS)
# for the catalogue PR in HMG-API, once the release is published (a maintainer's); the
# catalogue lists finals only, so for a pre-release the line a HMG-API pre-release pins it
# with (tools/release-mods.txt), which needs a catalogue entry for projection-tbt first
D=$REPO/releases/download/$TAG/$MOD-$V.zip
case $V in
    *-*) echo "$MOD $V $D $(sha256sum < "$Z" | cut -d' ' -f1)" > out/catalog-command.txt
         echo "Pre-release: not for the catalogue. tools/release-mods.txt line, for a HMG-API pre-release (only once $MOD has a catalogue entry):" ;;
    *) printf '%s\n' "curl -fLO $D" "tools/catalog.py add $MOD-$V.zip --download $D --repo $REPO" > out/catalog-command.txt
       echo "Catalogue (in HMG-API, after publishing):" ;;
esac
cat out/catalog-command.txt
