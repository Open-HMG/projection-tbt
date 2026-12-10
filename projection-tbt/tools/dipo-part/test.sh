#!/bin/sh
# The DiPO part shares the mod's classes only by calling them (check.py, issue #6).
cd "$(dirname "$0")"
python3 -I check.py ../../src hmgapi.mods.tbt.dipo
