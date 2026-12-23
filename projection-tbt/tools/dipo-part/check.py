"""The DiPO part (package hmgapi.mods.tbt.dipo) is loaded as a second copy of the mod's
jar (issue #6). A class there that implements or extends one of the mod's own types from outside that
package gets pre-verified against the part's copy, and Dalvik refuses to link it at runtime
("Class resolved by unexpected DEX"; the Wireless mod's DiPO part on a Creta Electric, 29 Nov
2026: Dipo.start stopped before binding iAP2). This fails if any source in the part does that.
  python3 -I tools/dipo-part/check.py <src root> [part package]"""
import os, re, sys

root = sys.argv[1]
part = sys.argv[2] if len(sys.argv) > 2 else 'hmgapi.mods.tbt.dipo'
MOD = 'hmgapi.mods.tbt.'
bad = []
pdir = os.path.join(root, *part.split('.'))
for dp, _, fs in os.walk(pdir):
    for f in fs:
        if not f.endswith('.java'):
            continue
        path = os.path.join(dp, f)
        src = open(path, encoding='utf-8').read()
        src = re.sub(r'//[^\n]*|/\*.*?\*/', '', src, flags=re.S)
        imports = dict((m.group(2), m.group(1) + m.group(2))
                       for m in re.finditer(r'^import\s+([\w.]+\.)(\w+)\s*;', src, re.M))
        def fqn(name):
            name = name.strip()
            if '.' in name:
                return name
            return imports.get(name.split('.')[0], part + '.' + name)
        uses = []
        for m in re.finditer(r'\b(?:implements|extends)\s+([\w.,\s<>]+?)\s*\{', src):
            uses += [t for t in re.split(r'[,\s]+', re.sub(r'<[^>]*>', '', m.group(1))) if t and t not in ('implements', 'extends')]
        uses += [m.group(1) for m in re.finditer(r'\bnew\s+([\w.]+)\s*(?:<[^>]*>)?\s*\([^)]*\)\s*\{', src)]
        for u in uses:
            q = fqn(u)
            if q.startswith(MOD) and not q.startswith(part + '.'):
                bad.append('%s: %s' % (os.path.relpath(path, root), q))
if bad:
    print('FAIL  DiPO part: classes implementing/extending the mod\'s types from outside the part (Dalvik "unexpected DEX"):')
    for b in bad:
        print('      ' + b)
    sys.exit(1)
print('ok    DiPO part: no class implements or extends the mod\'s types from outside the part')
