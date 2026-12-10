#!/bin/sh
# Host test of the mod's Android Auto turn-by-turn (AaTurns), with stand-ins
# for Android and HMG-API's Cluster/Car that record every cluster call.
set -e
cd "$(dirname "$0")"
CP=$(mktemp -d); trap 'rm -rf "$CP"' EXIT
javac --release 8 -Xlint:-options -nowarn -d "$CP" $(find stubs test -name '*.java') $(for f in AaTurns AaDump NearWindow CarSide LaneFrame EndScreen TrapLevel RoadLine LaneWindow; do echo ../../src/hmgapi/mods/tbt/$f.java; done)
java -cp "$CP" hmgapi.mods.tbt.AaTurnsTest
