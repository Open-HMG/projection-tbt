#!/usr/bin/env python3
"""recipe-refuses.py - what a memory recipe does on each of a list of libraries, worked out
the way hmgapi.engine.MemRecipe does it on the car, without writing anything.

usage: recipe-refuses.py <recipe> <library>...

For each library, every verify region is hashed: all of them the stock bytes is "applies",
all of them the patched bytes is "already", anything else is "mismatch" (the engine writes
nothing). A region past the library's code segment (its first PT_LOAD, whole pages) counts
as other bytes. Prints one line per library and exits 0 only if every one is "mismatch":
the control that a recipe made for one build of a library refuses the others.
"""
import hashlib, struct, sys


def recipe(path):
    rid, regions = None, []
    for line in open(path):
        w = line.split()
        if not w or w[0].startswith("#"):
            continue
        if w[0] == "id":
            rid = w[1]
        elif w[0] == "verify":
            regions.append((int(w[1], 0), int(w[2], 0), w[3], w[4]))
    if not regions:
        sys.exit("recipe-refuses: %s has no verify lines" % path)
    return rid, regions


def text_end(b):
    if b[:4] != b"\x7fELF" or b[4] != 1:
        sys.exit("recipe-refuses: not a 32-bit ELF")
    phoff, = struct.unpack_from("<I", b, 0x1c)
    phnum, = struct.unpack_from("<H", b, 0x2c)
    for k in range(phnum):
        t, off, va, pa, fsz = struct.unpack_from("<5I", b, phoff + 32 * k)
        if t == 1:
            return (fsz + 0xfff) & ~0xfff
    sys.exit("recipe-refuses: no PT_LOAD")


def verdict(regions, b):
    end = min(text_end(b), len(b))
    before = after = 0
    for off, n, h0, h1 in regions:
        if off + n > end:
            continue
        h = hashlib.md5(b[off:off + n]).hexdigest()
        if h == h0:
            before += 1
        elif h == h1:
            after += 1
    if after == len(regions):
        return "already"
    if before == len(regions):
        return "applies"
    return "mismatch"


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__.split("\n\n")[1])
    rid, regions = recipe(sys.argv[1])
    ok = True
    for lib in sys.argv[2:]:
        b = open(lib, "rb").read()
        v = verdict(regions, b)
        ok &= v == "mismatch"
        print("%-9s %s on engine md5 %s" % (v, rid, hashlib.md5(b).hexdigest()[:8]))
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
