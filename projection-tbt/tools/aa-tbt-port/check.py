#!/usr/bin/env python3
"""Public, dependency-free checks of the aa-tbt recipes port.py made; no stock files.

Each one is aa-tbt-dbfe7bd2 at its own build: the same parser byte for byte but its five
import slots, the same three writes each inside its guard, the same eight guards at the
same places around them, its imports where the guards are. And every aa-tbt recipe is in
mod.json's hooks.native and its library's MD5 in AaTbtSupport.
"""
from pathlib import Path
import json, re, struct, sys

MOD = Path(__file__).resolve().parents[2]
RECIPES = MOD / 'recipes'
PORTS = ['c4fbccdf', '90e39902', '7f8fbddd', 'c35367d5', 'e9002b05']
SEG = 0x1c4120
if sys.argv[1:] == ['--ports']:
    print(' '.join(PORTS))
    sys.exit(0)


def lines(name):
    return [x.split() for x in (RECIPES / name).read_text().splitlines() if x and not x.startswith('#')]


ref = lines('aa-tbt-dbfe7bd2.recipe')
ref_code = bytes.fromhex(next(x[2] for x in ref if x[0] == 'segment'))
checks = 0
for m8 in PORTS:
    name = 'aa-tbt-%s.recipe' % m8
    text = (RECIPES / name).read_text()
    new = lines(name)
    assert ['id', 'aa-tbt-' + m8] in new and ['file', '/system/lib/libautoreceiver_infobank.so'] in new
    assert re.search(r'^# Stock MD5 %s[0-9a-f]{24}\.' % m8, text, re.M), name + ': header names its stock MD5'
    seg = next(x for x in new if x[0] == 'segment')
    code = bytes.fromhex(seg[2])
    assert int(seg[1], 0) == SEG and len(code) == len(ref_code) == 5546
    assert code[:0x40] == ref_code[:0x40] and code[0x54:] == ref_code[0x54:], name + ': the parser is not dbfe7bd2\'s'
    rel = [(int(x[1], 0), int(x[2], 0), int(x[3], 0)) for x in new if x[0] == 'rel32']
    assert [r[:2] for r in rel] == [(0x40 + 4 * k, 0x40) for k in range(5)], name + ': import slots'
    for at, base, target in rel:
        assert target & 1, name + ': imports are Thumb entries'
        assert struct.unpack_from('<i', code, at)[0] + SEG + base == target, name + ': slot word and rel32 line disagree'
    ver = [x for x in new if x[0] == 'verify']
    sizes = [int(v[2]) for v in ver]
    assert len(ver) == 8 and sizes[:4] == [33, 36, 33, 240] and sizes[4] in (24, 40) and sizes[5:] == [80, 204, 60], (name, sizes)
    vo = [int(v[1], 0) for v in ver]
    patches = [x for x in new if x[0] == 'patch']
    branches = [x for x in new if x[0] == 'branch']
    assert [(p[2]) for p in patches] == ['06', '03'] and len(branches) == 1 and branches[0][2] == '0x0'
    version, isvalid, fallback = int(patches[0][1], 0), int(patches[1][1], 0), int(branches[0][1], 0)
    # each write 0x10 into its 33/36/33-byte guard, as in aa-tbt-dbfe7bd2
    assert (version - vo[0], fallback - vo[1], isvalid - vo[2]) == (0x10, 0x10, 0x10), name + ': writes inside their guards'
    assert ver[1][4] == '-' and all(v[3] != v[4] for v in ver[0:3:2]), name + ': written guards change'
    assert all(v[3] == v[4] for v in ver[3:]), name + ': ABI guards are unchanged regions'
    # imports: both callback thunks in the callback block, the string helpers on their guards,
    # the return right after the fallback instruction
    turn, dist, assign, dtor, back = [r[2] & ~1 for r in rel]
    assert vo[3] <= dist < turn < vo[3] + 240 and turn + 8 == vo[3] + 240, name + ': thunks in the callback guard'
    assert dtor == vo[4] and assign == vo[5], name + ': string helpers are their guards'
    assert back == fallback + 4 and vo[7] < fallback < vo[7] + 0x150, name + ': return into routeMessage'
    assert vo[6] + 204 == vo[7], name + ': handlers run up to routeMessage'
    checks += 1

# every aa-tbt recipe is in hooks.native, and its library's MD5 in the Java support gate
mod = json.loads((MOD / 'mod.json').read_text())
native = mod['hooks']['native']['libautoreceiver_infobank.so']
support = next(MOD.glob('src/hmgapi/mods/*/AaTbtSupport.java')).read_text()
for f in sorted(RECIPES.glob('aa-tbt-*.recipe')):
    assert 'recipes/' + f.name in native, f.name + ' not in mod.json hooks.native'
    m = re.search(r'(?:Stock MD5|from stock) ([0-9a-f]{32})', f.read_text())
    assert m and m.group(1).startswith(f.stem[len('aa-tbt-'):]), f.name + ': no stock MD5 in its header'
    assert '"%s"' % m.group(1) in support, f.name + ': its MD5 is not in AaTbtSupport'
    checks += 1
print('aa-tbt ports: %d checks passed (%d recipes from aa-tbt-dbfe7bd2)' % (checks, len(PORTS)))
