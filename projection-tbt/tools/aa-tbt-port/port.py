#!/usr/bin/env python3
"""aa-tbt-dbfe7bd2 at another build of libautoreceiver_infobank.so (tools/aa-tbt-port/README.md).

usage: port.py --dbfe <stock lib dbfe7bd2> --us <stock lib 48ee793a> <stock lib> [-o out.recipe]
               [--builds "<the builds it serves>"] [--check <recipe>]

Finds every site from the library's exported symbols and refuses unless each function
it touches or relies on has the same code as the dbfe7bd2 build's (instructions and
registers the same, branch targets the same symbol, literal-pool offsets aside), with
the site at the same place in it and the same stock bytes at each write. The recipe is
then aa-tbt-dbfe7bd2's: the same three writes, the same guards, the same parser with
its five import slots pointed at this build's functions. --check: compare with a
recipe already made (comments aside). Prints offsets and symbol names only, never
bytes of a library. Needs pyelftools and capstone.
"""
import argparse, hashlib, os, re, site, struct, sys
sys.path.append(site.getusersitepackages())   # with python3 -I: a pip --user capstone, last on the path
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_GRP_JUMP, CS_GRP_CALL
from capstone.arm import ARM_OP_IMM
from elftools.elf.elffile import ELFFile
from io import BytesIO

md = Cs(CS_ARCH_ARM, CS_MODE_THUMB); md.detail = True

SVR = '_ZN10Controller18sendVersionRequestEv'
RM = '_ZN24NavigationStatusEndpoint12routeMessageEhtRK10shared_ptrI8IoBufferE'
IV = '_Z45NavigationStatus_NavigationStatusEnum_IsValidi'
IV_ALIASES = ['_Z15RdsType_IsValidi', '_Z24VideoFocusReason_IsValidi', '_Z24HdAcquisionState_IsValidi']
MA = '_ZNSs9_M_assignEPKcS0_'
T_TURN = '_ZThn16_N25NavigationStatusCallbacks26navigationNextTurnCallbackERKSsiiS1_ii'
T_DIST = '_ZThn16_N25NavigationStatusCallbacks34navigationNextTurnDistanceCallbackEiii45NavigationNextTurnDistanceEvent_DistanceUnits'
T_STAT = '_ZThn16_N25NavigationStatusCallbacks24navigationStatusCallbackEi'
I_TURN = '_ZN25NavigationStatusCallbacks26navigationNextTurnCallbackERKSsiiS1_ii'
I_DIST = '_ZN25NavigationStatusCallbacks34navigationNextTurnDistanceCallbackEiii45NavigationNextTurnDistanceEvent_DistanceUnits'
I_STAT = '_ZN25NavigationStatusCallbacks24navigationStatusCallbackEi'
HN = '_ZN24NavigationStatusEndpoint22handleNavigationStatusERK16NavigationStatus'
PHONE = 'Java_com_google_android_projection_protocol_PhoneStatus_nativeReportAction'


class Lib:
    def __init__(self, path):
        self.b = open(path, 'rb').read()
        self.md5 = hashlib.md5(self.b).hexdigest()
        e = ELFFile(BytesIO(self.b))
        self.byname, self.byaddr = {}, {}
        for s in e.get_section_by_name('.dynsym').iter_symbols():
            if s['st_value'] and s['st_info']['type'] == 'STT_FUNC':
                a = s['st_value'] & ~1
                self.byname[s.name] = (a, s['st_size'])
                self.byaddr.setdefault(a, []).append(s.name)
        self.text_end = max(seg['p_vaddr'] + seg['p_filesz'] for seg in e.iter_segments()
                            if seg['p_type'] == 'PT_LOAD' and seg['p_flags'] & 1)
        # PLT stubs (ARM: add ip,pc,#a; add ip,ip,#b; ldr pc,[ip,#c]!) as their import's name
        got = {}
        for sec in e.iter_sections():
            if sec.name == '.rel.plt':
                symtab = e.get_section(sec['sh_link'])
                for r in sec.iter_relocations():
                    got[r['r_offset']] = symtab.get_symbol(r['r_info_sym']).name
        plt = e.get_section_by_name('.plt')
        for a in range(plt['sh_addr'] + 0x14, plt['sh_addr'] + plt['sh_size'], 12):
            w = struct.unpack_from('<3I', self.b, a)
            assert [x & 0x0ffff000 for x in w] == [0x028fc000, 0x028cc000, 0x05bcf000], 'PLT entry %#x' % a
            rot = lambda x: ((x & 0xff) >> (2 * ((x >> 8) & 15))) | ((x & 0xff) << (32 - 2 * ((x >> 8) & 15))) & 0xffffffff
            slot = (a + 8 + rot(w[0]) + rot(w[1]) + (w[2] & 0xfff)) & 0xffffffff
            self.byaddr.setdefault(a, []).append('plt:' + got[slot])
        loads = [(seg['p_offset'], seg['p_vaddr']) for seg in e.iter_segments() if seg['p_type'] == 'PT_LOAD']
        assert loads[0] == (0, 0), 'first PT_LOAD not at offset 0: file offsets would not be addresses'

    def fn(self, name):
        return self.byname[name]

    def norm(self, start, size, internal=None):
        """instructions up to the literal pool, branch targets as symbols or offsets inside
        [internal) (default: this window), pc-relative loads without their offsets"""
        lo, hi = internal or (start, start + size)
        out, pool = [], start + size
        for i in md.disasm(self.b[start:start + size], start):
            if i.address >= pool:
                break
            m, ops = i.mnemonic, i.op_str
            if (i.group(CS_GRP_JUMP) or i.group(CS_GRP_CALL)) and i.operands and i.operands[-1].type == ARM_OP_IMM:
                t = i.operands[-1].imm
                if lo <= t < hi:
                    rep = '+%#x' % (t - lo)
                elif t in self.byaddr:
                    rep = sorted(self.byaddr[t])[0]
                else:
                    rep = 'local'
                ops = re.sub(r'#0x[0-9a-f]+$', rep, ops)
            elif m.startswith('ldr') and '[pc' in ops:
                t = ((i.address + 4) & ~3) + i.operands[1].mem.disp
                if start < t < pool:
                    pool = t
                ops = re.sub(r'#0x[0-9a-f]+\]', 'LIT]', ops)
            elif m == 'adr':
                ops = re.sub(r'#0x[0-9a-f]+', 'LIT', ops)
            out.append((i.address - start, m + ' ' + ops))
        return out, pool - start

    def calls(self, start, size):
        """(offset in window, target) of every bl/blx in the window's code"""
        out = []
        code, pool = self.norm(start, size)
        for i in md.disasm(self.b[start:start + pool], start):
            if i.mnemonic in ('bl', 'blx') and i.operands[-1].type == ARM_OP_IMM:
                out.append((i.address - start, i.operands[-1].imm))
        return out


def same(ref, ra, new, na, size, what, internal_ref=None, internal_new=None):
    A = ref.norm(ra, size, internal_ref); B = new.norm(na, size, internal_new)
    if A != B:
        for x, y in zip(A[0], B[0]):
            if x != y:
                print('   ref %#x %s | new %#x %s' % (ra + x[0], x[1], na + y[0], y[1]), file=sys.stderr)
        sys.exit('%s: the code differs from the reference build (%#x vs %#x)' % (what, ra, na))
    print('ok  %-34s same code as the reference (%d instructions)' % (what, len(A[0])), file=sys.stderr)


HERE = os.path.dirname(os.path.abspath(__file__))
RECIPE = os.path.join(HERE, '..', '..', 'recipes', 'aa-tbt-dbfe7bd2.recipe')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--dbfe', required=True, help='the stock dbfe7bd2 library (the reference)')
    ap.add_argument('--us', required=True, help='the stock 48ee793a library (the second reference)')
    ap.add_argument('lib')
    ap.add_argument('-o', dest='out')
    ap.add_argument('--builds', help='the builds this library is on, for the header')
    ap.add_argument('--check', help='a recipe made before: must come out the same')
    args = ap.parse_args()
    global ALT
    ref, recipe, ALT, new = Lib(args.dbfe), open(RECIPE).read(), args.us, Lib(args.lib)
    assert ref.md5 == 'dbfe7bd2e36152a50f97fed612cf6326', 'reference must be the dbfe7bd2 build'
    lines = [l.split() for l in recipe.splitlines() if l and not l.startswith('#')]
    seg_hex = next(l for l in lines if l[0] == 'segment')
    seg_at, code = int(seg_hex[1], 0), bytearray.fromhex(seg_hex[2])

    # 1. sendVersionRequest: the minor version immediate (movs r6,#4)
    r_svr, n_svr = ref.fn(SVR), new.fn(SVR)
    assert r_svr[1] == n_svr[1], 'sendVersionRequest size'
    same(ref, r_svr[0], new, n_svr[0], r_svr[1], 'Controller::sendVersionRequest')
    VER = 0x12
    assert new.b[n_svr[0] + VER:n_svr[0] + VER + 2] == bytes.fromhex('0426'), 'movs r6,#4 not at +0x12'
    ver = n_svr[0] + VER

    # 2. routeMessage: the unknown-type fallback (mvn r4,#0xfc), returning to the epilogue
    r_rm, n_rm = ref.fn(RM), new.fn(RM)
    assert r_rm[1] == n_rm[1], 'routeMessage size'
    same(ref, r_rm[0], new, n_rm[0], r_rm[1], 'NavigationStatusEndpoint::routeMessage')
    FB = 0xe8
    assert new.b[n_rm[0] + FB:n_rm[0] + FB + 4] == bytes.fromhex('6ff0fc04'), 'mvn r4,#0xfc not at +0xe8'
    fb = n_rm[0] + FB

    # 3. NavigationStatusEnum_IsValid (cmp r0,#2), still folded with the same three validators
    n_iv = new.fn(IV)
    assert n_iv[1] == ref.fn(IV)[1] == 0xa
    for a in IV_ALIASES:
        assert new.fn(a)[0] == n_iv[0], a + ' no longer folded with NavigationStatusEnum_IsValid'
    w_ref = ref.b[ref.fn(IV)[0] - 0x10:ref.fn(IV)[0] + 0x11]
    w_new = new.b[n_iv[0] - 0x10:n_iv[0] + 0x11]
    assert w_new == w_ref, 'the 33 bytes around NavigationStatusEnum_IsValid differ'
    print('ok  %-34s the same 33 bytes as the reference' % 'NavigationStatusEnum_IsValid', file=sys.stderr)
    iv = n_iv[0]

    # 4. the callbacks: distance impl .. next-turn thunk (one block of 240 bytes in both)
    def block(lib):
        a = lib.fn(I_DIST)[0]; t = lib.fn(T_TURN)
        return a, t[0] + t[1] - a
    rb, nb = block(ref), block(new)
    assert rb[1] == nb[1] == 240, ('callback block', rb, nb)
    for name in (I_DIST, T_DIST, I_STAT, T_STAT, I_TURN, T_TURN):
        assert ref.fn(name)[0] - rb[0] == new.fn(name)[0] - nb[0], name + ' moved in the block'
    same(ref, rb[0], new, nb[0], 240, 'NavigationStatusCallbacks block')
    # thunks: sub r0,#16 then b.w the implementation
    for t, impl in ((T_TURN, I_TURN), (T_DIST, I_DIST)):
        a, z = new.fn(t)
        ins = list(md.disasm(new.b[a:a + z], a))
        assert ins[0].mnemonic.startswith('sub') and ins[0].op_str.endswith('#0x10'), (t, ins[0].op_str)
        assert ins[1].operands[-1].imm == new.fn(impl)[0], t + ' does not reach its implementation'

    # 5. std::string::_M_assign
    r_ma, n_ma = ref.fn(MA), new.fn(MA)
    assert r_ma[1] == n_ma[1] == 80
    same(ref, r_ma[0], new, n_ma[0], 80, 'std::string::_M_assign')

    # 6. the string destructor helper: the call PhoneStatus.nativeReportAction makes after
    # each string it built (dbfe7bd2: 0xa5e68). Builds compile it one of two ways: dbfe7bd2's
    # (frees through a local helper) or 48ee793a's (frees inline: operator delete above 0x80
    # bytes, else the node allocator); either matches one of the two reference builds.
    r_ph, n_ph = ref.fn(PHONE), new.fn(PHONE)
    assert r_ph[1] == n_ph[1]
    same(ref, r_ph[0], new, n_ph[0], r_ph[1], 'PhoneStatus.nativeReportAction')
    rc, nc = ref.calls(*r_ph), new.calls(*n_ph)
    assert [o for o, t in rc] == [o for o, t in nc]
    idx = [k for k, (o, t) in enumerate(rc) if t == 0xa5e68]
    assert idx, 'reference: destructor helper not called'
    dtors = set(nc[k][1] for k in idx)
    assert len(dtors) == 1, 'new build: those calls reach different functions'
    dtor = dtors.pop()
    if ref.norm(0xa5e68, 24) == new.norm(dtor, 24):
        dtor_len = 24
        print('ok  %-34s same code as dbfe7bd2\'s' % 'string destructor helper', file=sys.stderr)
    else:
        old = Lib(ALT)
        assert old.md5 == '48ee793af8b86052503b8c952b034731', 'second reference must be the 48ee793a build'
        o_ph = old.fn(PHONE)
        same(ref, r_ph[0], old, o_ph[0], r_ph[1], 'PhoneStatus.nativeReportAction (48ee793a)')
        oc = old.calls(*o_ph)
        o_dt = set(oc[k][1] for k in idx)
        assert len(o_dt) == 1
        o_dt = o_dt.pop()
        dtor_len = 40
        same(old, o_dt, new, dtor, dtor_len, 'string destructor helper (as 48ee793a)')
        code_n = new.norm(dtor, dtor_len)[0]
        assert code_n[-1][1] == 'pop {r4, pc}' and code_n[-1][0] == dtor_len - 2, 'helper length'
        calls = sorted(x[1].split()[-1] for x in code_n if x[1].startswith('blx'))
        assert calls == ['plt:_ZNSt12__node_alloc13_M_deallocateEPvj', 'plt:_ZdlPv'], calls

    # 7. the endpoint's handlers before routeMessage (callback interface at +0x2c)
    r_hn, n_hn = ref.fn(HN)[0], new.fn(HN)[0]
    assert r_rm[0] - r_hn == n_rm[0] - n_hn == 204
    same(ref, r_hn, new, n_hn, 204, 'NavigationStatusEndpoint handlers', (r_hn, r_rm[0] + r_rm[1]), (n_hn, n_rm[0] + n_rm[1]))

    assert seg_at > new.text_end, 'preferred segment inside the text'

    # the recipe
    imports = [new.fn(T_TURN)[0] | 1, new.fn(T_DIST)[0] | 1, n_ma[0] | 1, dtor | 1, (fb + 4) | 1]
    for k, t in enumerate(imports):
        struct.pack_into('<i', code, 0x40 + 4 * k, t - (seg_at + 0x40))
    patched = bytearray(new.b)
    patched[ver] = 6
    patched[iv] = 3

    def md5(b): return hashlib.md5(b).hexdigest()

    def verify(off, n, after=True):
        return 'verify %#x %d %s %s' % (off, n, md5(new.b[off:off + n]), md5(bytes(patched[off:off + n])) if after else '-')
    m8 = new.md5[:8]
    out = [
        '# Android Auto TBT for the library build %s%s; memory only.' % (m8, args.builds and " (%s)" % args.builds or ""),
        '# Stock MD5 %s. Ported from aa-tbt-dbfe7bd2 (tools/aa-tbt-port).' % new.md5,
        '# Reuses the existing aa-tbt-48ee793a navigation parser; only its five import slots change.',
        "# segment +0x17a, the parser's string cut: fixed (was in NEMESIS projection.tbt too); see tools/aa-text",
        'id aa-tbt-' + m8,
        'file /system/lib/libautoreceiver_infobank.so',
        verify(ver - 0x10, 33),
        verify(fb - 0x10, 36, after=False),
        verify(iv - 0x10, 33),
        verify(nb[0], 240),
        verify(dtor, dtor_len),
        verify(n_ma[0], 80),
        verify(n_hn, 204),
        verify(n_rm[0], 60),
        'segment %#x %s' % (seg_at, code.hex()),
    ]
    for k, t in enumerate(imports):
        out.append('rel32 %#x 0x40 %#x' % (0x40 + 4 * k, t))
    out += ['patch %#x 06' % ver, 'branch %#x 0x0' % fb, 'patch %#x 03' % iv]
    text = '\n'.join(out) + '\n'
    print('sites: version %#x, fallback %#x, IsValid %#x; imports %s; text end %#x'
          % (ver, fb, iv, ' '.join('%#x' % t for t in imports), new.text_end), file=sys.stderr)
    if args.check:
        body = lambda t: [l for l in t.splitlines() if not l.startswith('#')]
        if body(open(args.check).read()) != body(text):
            sys.exit("%s: not what port.py makes from this library" % args.check)
        print('ok  %s: port.py makes it again from this library' % os.path.basename(args.check), file=sys.stderr)
    elif args.out:
        open(args.out, "w").write(text)
    else:
        sys.stdout.write(text)


if __name__ == '__main__':
    main()
