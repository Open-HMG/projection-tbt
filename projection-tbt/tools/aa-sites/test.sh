#!/bin/sh
# The generated relocatable Android Auto recipes match aa-tbt.sites (gen.py): no stock files needed.
set -e
python3 "$(dirname "$0")/gen.py" --check
