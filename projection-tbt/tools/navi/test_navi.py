#!/usr/bin/env python3
"""Host test of tools/navi on synthetic inputs (no car files): side-streets-recipe.py on a
small ELF laid out like the engine's CInformation code, engine-check.py on the same, and
adasis-study.py on a made-up log. Writes the synthetic library, its patched build and
recipe to the directory given, for MemRecipeTest."""
import importlib.util, io, json, os, struct, subprocess, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = sys.argv[1]
fail = 0


def load(name):
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), os.path.join(HERE, name + ".py"))
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


def check(what, ok):
    global fail
    print(("ok    " if ok else "FAIL  ") + what)
    if not ok:
        fail = 1


ssr = load("side-streets-recipe")
ads = load("adasis-study")

# ---- instruction decoding (encodings from the ARM manual)
check("bl_target: a backward BL", ssr.bl_target(0x2b1345a, (0xf7fd, 0xffbc)) == 0x2b113d6)
check("bl_target: not a BL", ssr.bl_target(0x1000, (0xf890, 0x3139)) is None and ssr.bl_target(0x1000, (0x2000,)) is None)
check("ldrb.w r3, [r0, #0x139] and strb.w r0, [r4, #0x139]",
      ssr.ldrb_strb_imm((0xf890, 0x3139), True) == (3, 0, 0x139) and ssr.ldrb_strb_imm((0xf884, 0x0139), False) == (0, 4, 0x139)
      and ssr.ldrb_strb_imm((0xf884, 0x0139), True) is None)
check("tests of r3: cbz r3, cbnz r3, cmp r3 #0; not cbz r2 or cmp r3 #1",
      ssr.tests_r3((0xb193,)) and ssr.tests_r3((0xb9b3,)) and ssr.tests_r3((0x2b00,))
      and not ssr.tests_r3((0xb192,)) and not ssr.tests_r3((0x2b01,)))


def bl(at, target):
    off = target - (at + 4)
    s = 1 if off < 0 else 0
    off &= (1 << 25) - 1
    i1, i2 = (off >> 23) & 1, (off >> 22) & 1
    j1, j2 = (1 - i1) ^ s, (1 - i2) ^ s
    return struct.pack("<HH", 0xf000 | (s << 10) | ((off >> 12) & 0x3ff), 0xd000 | (j1 << 13) | (j2 << 11) | ((off >> 1) & 0x7ff))


def h(*v):
    return b"".join(struct.pack("<H", x) for x in v)


def elf(funcs, code_size=0x2000):
    """a 32-bit ARM ELF: one PT_LOAD at 0, code at given addresses, .dynsym for funcs {name: (addr, bytes)}"""
    code = bytearray(code_size)
    for name, (at, body) in funcs.items():
        code[at:at + len(body)] = body
    strtab = b"\0" + b"".join(n.encode() + b"\0" for n in funcs)
    syms = b"\0" * 16
    p = 1
    for name, (at, body) in funcs.items():
        syms += struct.pack("<IIIBBH", p, at | 1, len(body), 0x12, 0, 1)
        p += len(name) + 1
    dynsym_off = len(code)
    dynstr_off = dynsym_off + len(syms)
    shoff = dynstr_off + len(strtab)
    shoff += (4 - shoff % 4) % 4
    body = bytes(code) + syms + strtab
    body += b"\0" * (shoff - len(body))
    sh = b"\0" * 40
    sh += struct.pack("<10I", 0, 11, 2, dynsym_off, dynsym_off, len(syms), 2, 1, 4, 16)
    sh += struct.pack("<10I", 0, 3, 2, dynstr_off, dynstr_off, len(strtab), 0, 0, 1, 0)
    b = bytearray(body + sh)
    hdr = b"\x7fELF\x01\x01\x01" + b"\0" * 9 + struct.pack("<HHIIIIIHHHHHH", 3, 40, 1, 0, 52, shoff, 0x5000000, 52, 32, 1, 40, 3, 0)
    b[:52] = hdr
    b[52:84] = struct.pack("<8I", 1, 0, 0, 0, len(code), len(code), 5, 0x1000)
    return bytes(b)


F = ssr.FUNCS
G, C = 0x1000, 0x1010
R = [0x1030, 0x1050, 0x1070]
funcs = {
    F["gate"]: (G, h(0x2000, 0x4770)),                                           # movs r0, #0; bx lr
    F["ctor"]: (C, h(0xb510) + bl(C + 2, G) + h(0xf884, 0x0139, 0xbd10)),         # push; bl gate; strb.w r0, [r4, #0x139]; pop
    F["readers"][0]: (R[0], h(0xf890, 0x3139, 0xb10b, 0x2001, 0x4770, 0x2000, 0x4770)),   # ldrb.w r3, [r0, #0x139]; cbz r3
    F["readers"][1]: (R[1], h(0xf892, 0x3139, 0x2200, 0x2b00, 0x4770)),                  # ldrb.w r3, [r2, #...]; movs r2, #0; cmp r3, #0
    F["readers"][2]: (R[2], h(0xf890, 0x3139, 0x2b00, 0x4770)),                          # ldrb.w; cmp r3, #0
}
lib = os.path.join(OUT, "navi-synthetic.so")
open(lib, "wb").write(elf(funcs))
r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "side-streets-recipe.py"), lib, "--out", os.path.join(OUT, "navi-synthetic.recipe"),
                    "--patched", os.path.join(OUT, "navi-synthetic.patched.so")], capture_output=True, text=True)
check("recipe: the flag from the constructor, one read in each of the three: " + r.stderr.strip(),
      r.returncode == 0 and "flag +0x139, reads at 0x1030, 0x1050, 0x1070" in r.stderr)
rec = open(os.path.join(OUT, "navi-synthetic.recipe")).read() if r.returncode == 0 else ""
check("recipe: three verify regions and three 4-byte patches, movs r3 #1; nop",
      rec.count("\nverify ") == 3 and rec.count("\npatch ") == 3 and rec.count(" 012300bf") == 3)
p = open(os.path.join(OUT, "navi-synthetic.patched.so"), "rb").read() if r.returncode == 0 else b""
s = open(lib, "rb").read()
check("patched build: only the 12 bytes of the reads differ",
      len(p) == len(s) and sum(1 for a, b in zip(s, p) if a != b) <= 12
      and all(p[at:at + 4] == bytes.fromhex("012300bf") for at in R))

bad = dict(funcs)
bad[F["readers"][2]] = (R[2], h(0xf890, 0x3139, 0x2b00, 0xf890, 0x3139, 0x2b00, 0x4770))
open(os.path.join(OUT, "bad.so"), "wb").write(elf(bad))
r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "side-streets-recipe.py"), os.path.join(OUT, "bad.so")], capture_output=True, text=True)
check("recipe: two reads in one function: no recipe, an error", r.returncode != 0 and "2 reads" in r.stderr and r.stdout == "")
nogate = {k: v for k, v in funcs.items() if k != F["gate"]}
open(os.path.join(OUT, "nogate.so"), "wb").write(elf(nogate))
r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "side-streets-recipe.py"), os.path.join(OUT, "nogate.so")], capture_output=True, text=True)
check("recipe: no IsSupportSideStreet: no recipe", r.returncode != 0 and r.stdout == "")

# ---- recipe-refuses: a recipe made for one build of the engine writes nothing on another
moved = {k: (at, code.replace(struct.pack("<H", 0x0139), struct.pack("<H", 0x0147))
                     .replace(struct.pack("<H", 0x3139), struct.pack("<H", 0x3147))) for k, (at, code) in funcs.items()}
lib2 = os.path.join(OUT, "navi-synthetic-147.so")
open(lib2, "wb").write(elf(moved))
rec2 = os.path.join(OUT, "navi-synthetic-147.recipe")
r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "side-streets-recipe.py"), lib2, "--out", rec2], capture_output=True, text=True)
check("recipe: the same code with the flag at +0x147", r.returncode == 0 and "flag +0x147" in r.stderr)
refuses = lambda rc, *libs: subprocess.run([sys.executable, "-I", os.path.join(HERE, "recipe-refuses.py"), rc] + list(libs),
                                          capture_output=True, text=True)
rec1 = os.path.join(OUT, "navi-synthetic.recipe")
r = refuses(rec1, lib2)
check("refuses: the +0x139 recipe on the +0x147 build: mismatch", r.returncode == 0 and r.stdout.startswith("mismatch"))
r = refuses(rec2, lib)
check("refuses: the +0x147 recipe on the +0x139 build: mismatch", r.returncode == 0 and r.stdout.startswith("mismatch"))
r = refuses(rec1, lib)
check("refuses: a recipe on its own build applies, and that fails the control",
      r.returncode == 1 and r.stdout.startswith("applies"))
r = refuses(rec1, os.path.join(OUT, "navi-synthetic.patched.so"))
check("refuses: on its own patched build: already, and that fails the control",
      r.returncode == 1 and r.stdout.startswith("already"))

r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "engine-check.py"), lib], capture_output=True, text=True)
try:
    prof = json.loads(r.stdout)
except ValueError:
    prof = {}
check("engine-check: side streets found, the stock-graph symbols all missing here",
      prof.get("side_streets", {}).get("recipe") is True and len(prof.get("stock_graph", {}).get("missing", [])) == 28
      and prof["stock_graph"]["anchor_new_component"] is None)
r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "engine-check.py"), os.path.join(OUT, "bad.so")], capture_output=True, text=True)
check("engine-check: says why there's no recipe", '"recipe": false' in r.stdout and "2 reads" in r.stdout)


# ---- adasis-study on a made-up drive (coordinates and names invented)
def pb(n, v):
    if isinstance(v, int):
        return varint(n << 3) + varint(v)
    return varint(n << 3 | 2) + varint(len(v)) + v


def varint(v):
    out = b""
    while True:
        c = v & 0x7f
        v >>= 7
        out += bytes([c | (0x80 if v else 0)])
        if not v:
            return out


def state(t):
    return pb(1, pb(1, pb(1, t)) + pb(2, pb(1, b"Nowhere St")))


def position(m):
    return pb(1, pb(1, pb(1, m) + pb(2, b"300") + pb(3, 6)))


def dump(ts, kind, b):
    return "11-03 10:00:%06.3f D/NAVDUMP (  1): %s %d %s" % (ts, kind, len(b), b.hex())


def pos(ts, off):
    return "11-03 10:00:%06.3f I/CoNA    ( 2): W [1][x] [ENGINE][POS] \t(1, 2)\tOff : %d \tCyc : 0 \tLane : 1" % (ts, off)


def stub(ts, off, raw):
    return ("11-03 10:00:%06.3f I/CoNA    ( 2): W [1][x] [ENGINE][STUB] \t(1, 2)\tOff : %d \tCyc : 0 \tpathid : 8 \tsubid : 8 \t"
            "repro : 21 \tLane : 1 \tOnRoute : 0 \tRoadClass: 6 \tLinkClass: 1 \tTurnAngle: %d \tRightOfWay: 3" % (ts, off, raw))


log = [pos(1, 50), dump(1.1, "S", state(8)), dump(1.2, "P", position(150)), stub(2, 200, 64), stub(2.1, 200, 192),
       stub(2.2, 201, 2), pos(10, 150), dump(10.1, "P", position(50)), pos(12, 195), dump(12.1, "P", position(5)),
       dump(15, "S", state(7)), pos(16, 210), dump(16.1, "P", position(300)), stub(17, 900, 250)]
check("adasis: maneuver types and meters from the NAVDUMP messages",
      ads.maneuver_type(state(8)) == 8 and ads.step_meters(position(150)) == 150 and ads.step_meters(pb(1, pb(1, pb(2, b"0")))) == 0)
check("adasis: turn angles in degrees (64 right 90, 192 left 90, 250 about -8)",
      ads.angle(64) == 90 and ads.angle(192) == -90 and round(ads.angle(250)) == -8)
rows, stubs = ads.study(log, 25)
check("adasis: the right turn at 200 m has the crossroad's branches, the next turn none",
      len(rows) == 2 and rows[0][0] == 8 and rows[0][1] == 200 and sorted(round(s["angle"]) for s in rows[0][2]) == [-90, 3, 90]
      and rows[1][0] == 7 and rows[1][2] == [])
buf = io.StringIO()
sys.stdout, out = buf, sys.stdout
sys.argv = ["adasis-study.py", os.path.join(OUT, "drive.log")]
open(os.path.join(OUT, "drive.log"), "w").write("\n".join(log) + "\n")
ads.main()
sys.stdout = out
text = buf.getvalue()
check("adasis: the output has no coordinates and no road names",
      "Nowhere" not in text and "(1, 2)" not in text and "side branches [-90, 90]" in text)

# ---- road-graph-study on a made-up drive: a right turn at a crossroad, the phone reading 12 m long
rgs = load("road-graph-study")
check("road graph study: the window and the fit follow NaviGraph",
      rgs.window(50) == 25 and rgs.window(280) == 35 and rgs.window(600) == 45
      and rgs.fits([-90, 0, 90], 90) and rgs.fits([-81, -18, 101], -90) and not rgs.fits([-81, -40, 101], -90)
      and not rgs.fits([0, 60, 120], 90) and not rgs.fits([-85], -90) and rgs.fits([-90, 0, 90], 0) and not rgs.fits([-5, 150], -90))
lines = []
for k in range(12):                         # 10 m/s along a 200 m link, then a 100 m one to the crossroad
    t = "11-21 10:00:%02d.000 I/HMG-API ( 1): [projection-tbt] road graph: " % k
    on, pos = (200, 100 + k * 10) if k < 10 else (100, (k - 10) * 10)
    left = (200 - pos) + 100 if k < 10 else 100 - pos
    node = "2 roads, angles [0, 45], side streets 0x3" if k < 10 else "3 roads, angles [-90, 0, 90], side streets 0x811"
    lines.append(t + "on a link of %d m, %d m along, heading backward, node ahead in %d m: %s" % (on, pos, on - pos, node))
    lines.append(t + "junction %d m, turn 90: %s" % (left + 12, "no junction near %d m" % (left + 12) if k != 11 else "matched, side streets 0x811 at 90 m"))
open(os.path.join(OUT, "graph.log"), "w").write("\n".join(lines) + "\n")
probes, questions = rgs.read(os.path.join(OUT, "graph.log"))
rgs.speeds(probes)
rows, offsets = rgs.study(probes, questions)
check("road graph study: one approach, 12 answers, 1 matched then; the node ahead now: 2 matched, 10 beyond: %r" % (rows,),
      rows == [(90, 12, 212, 102, 1, 2, 10, 0, 0)])
check("road graph study: the phone reads 12 m long at 10 m/s: %r" % (offsets,),
      [o for o, _, _, _ in offsets] == [12, 12] and all(v is not None and abs(v - 10) < 0.5 for _, v, _, _ in offsets))
buf = io.StringIO()
sys.stdout, out = buf, sys.stdout
sys.argv = ["road-graph-study.py", os.path.join(OUT, "graph.log")]
rgs.main()
sys.stdout = out
check("road graph study: prints the totals", "matched then 1; node ahead now: matched 2, beyond 10" in buf.getvalue())

sys.exit(fail)
