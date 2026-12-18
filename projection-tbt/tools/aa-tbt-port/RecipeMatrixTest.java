import hmgapi.engine.MemRecipe;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The SDK's own recipe applicator (hmgapi.engine.MemRecipe) on private stock copies of
 * libautoreceiver_infobank.so, every recipe against every library:
 *
 *   RecipeMatrixTest <recipe>... -- <stock library>...
 *
 * A recipe named after a library's md5 (<family>-<first 8 hex>) applies there, at three
 * code placements, writing only its own sites, with its imports resolved; each of its
 * guards, flipped, refuses with nothing written. On every other library it refuses
 * (MISMATCH) and writes nothing. No library file is changed.
 */
public final class RecipeMatrixTest {
    private static int checks;

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }

    private static final class Memory implements MemRecipe.Memory {
        final long base, codeAddress;
        final byte[] library;
        byte[] code;
        int writes;
        Memory(byte[] stock, long base, long codeAddress) {
            this.library = stock.clone(); this.base = base; this.codeAddress = codeAddress;
        }
        public byte[] peek(long address, int length) {
            if (code != null && address >= codeAddress && address + length <= codeAddress + code.length)
                return Arrays.copyOfRange(code, (int) (address - codeAddress), (int) (address - codeAddress) + length);
            return Arrays.copyOfRange(library, (int) (address - base), (int) (address - base) + length);
        }
        public boolean poke(long address, byte[] bytes) {
            writes++;
            if (address == codeAddress) code = bytes.clone();
            else System.arraycopy(bytes, 0, library, (int) (address - base), bytes.length);
            return true;
        }
        public long mapCode(long hint, int length) {
            return codeAddress - 0x120;   // MemRecipe keeps the preferred segment's page offset
        }
    }

    private static int word(byte[] b, int o) {
        return (b[o] & 255) | (b[o + 1] & 255) << 8 | (b[o + 2] & 255) << 16 | b[o + 3] << 24;
    }

    /** the end of the library's executable PT_LOAD (its text) */
    private static long textEnd(byte[] b) {
        int phoff = word(b, 0x1c), phnum = (b[0x2c] & 255) | (b[0x2d] & 255) << 8;
        long end = 0;
        for (int k = 0; k < phnum; k++) {
            int p = phoff + 32 * k;
            if (word(b, p) == 1 && (word(b, p + 24) & 1) != 0) end = Math.max(end, (word(b, p + 8) & 0xffffffffL) + (word(b, p + 16) & 0xffffffffL));
        }
        return end;
    }

    public static void main(String[] args) throws Exception {
        List<File> recipes = new ArrayList<File>(), libs = new ArrayList<File>();
        List<File> into = recipes;
        for (String a : args) {
            if (a.equals("--")) into = libs;
            else into.add(new File(a));
        }
        check(!recipes.isEmpty() && !libs.isEmpty(), "usage: RecipeMatrixTest <recipe>... -- <library>...");
        final long base = 0x10000000L;
        for (File rf : recipes) {
            MemRecipe recipe = MemRecipe.parse(new String(Files.readAllBytes(rf.toPath()), "UTF-8"));
            String built = recipe.id.substring(recipe.id.lastIndexOf('-') + 1);
            int applied = 0, refused = 0;
            for (File lf : libs) {
                byte[] stock = Files.readAllBytes(lf.toPath());
                String md5 = MemRecipe.md5(stock);
                long end = textEnd(stock);
                if (!md5.startsWith(built)) {
                    Memory m = new Memory(stock, base, base + 0x300120);
                    MemRecipe.Result r = recipe.apply(m, base, end, md5);
                    check(r.status == MemRecipe.Result.MISMATCH, recipe.id + " on " + md5 + ": " + r.message);
                    check(m.writes == 0 && Arrays.equals(stock, m.library), recipe.id + " wrote on " + md5);
                    refused++;
                    continue;
                }
                // the writes this recipe may make: its patches and branches
                boolean[] may = new boolean[stock.length];
                for (int i = 0; i < recipe.patchAt.size(); i++)
                    for (int k = 0; k < recipe.patchBytes.get(i).length; k++) may[(int) recipe.patchAt.get(i)[0] + k] = true;
                for (long[] b : recipe.branches)
                    for (int k = 0; k < 4; k++) may[(int) b[0] + k] = true;
                long[] placements = recipe.segment != null ? new long[] {0x1c4120L, 0x300120L, -0x100ee0L} : new long[] {0x300120L};
                for (long offset : placements) {
                    Memory m = new Memory(stock, base, base + offset);
                    MemRecipe.Result r = recipe.apply(m, base, end, md5);
                    check(r.status == MemRecipe.Result.APPLIED, recipe.id + " on its own library: " + r.message);
                    check(m.writes == recipe.patchAt.size() + recipe.branches.size() + (recipe.segment != null ? 1 : 0), recipe.id + ": write count");
                    for (long[] rel : recipe.rel32)
                        check(word(m.code, (int) rel[0]) == (int) ((base + rel[2]) - (r.segment + rel[1])), recipe.id + ": import resolved");
                    for (int i = 0; i < stock.length; i++)
                        if (!may[i] && stock[i] != m.library[i]) throw new AssertionError(recipe.id + ": wrote 0x" + Integer.toHexString(i));
                    for (long[] b : recipe.branches)
                        check(Arrays.equals(Arrays.copyOfRange(m.library, (int) b[0], (int) b[0] + 4), MemRecipe.branchW(base + b[0], r.segment + b[1])), recipe.id + ": branch");
                }
                for (MemRecipe.Verify v : recipe.verifies) {
                    Memory m = new Memory(stock, base, base + 0x300120);
                    m.library[(int) v.off] ^= 1;
                    check(recipe.apply(m, base, end, null).status == MemRecipe.Result.MISMATCH, recipe.id + ": a changed guard at 0x" + Long.toHexString(v.off) + " still applies");
                    check(m.writes == 0, recipe.id + ": guard mismatch wrote");
                }
                check(Arrays.equals(stock, Files.readAllBytes(lf.toPath())), "library file changed");
                applied++;
            }
            check(applied == 1, recipe.id + ": its own library (md5 " + built + "...) given " + applied + " times");
            System.out.println("ok    " + recipe.id + ": applies on its library, refused on the other " + refused);
        }
        System.out.println("RecipeMatrixTest: " + checks + " checks passed");
    }
}
