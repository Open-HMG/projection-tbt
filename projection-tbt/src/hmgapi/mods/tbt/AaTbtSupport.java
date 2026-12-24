package hmgapi.mods.tbt;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Set;

/**
 * Stock libraries this mod's Android Auto turn-by-turn patch is known to go on: the Java
 * hooks depend on it, and nativePatch is asynchronous and reports nothing back.
 *
 * Two ways a library qualifies:
 *  - a build with a fixed recipe (recipes/aa-tbt-<md5>.recipe), by its md5;
 *  - a build HMG-API has resolved one of the mod's relocatable recipes for
 *    (recipes/aa-tbt*.sites, hooks.native_sites): its engine keeps each result in
 *    /data/hmgapi/public/sites/<mod>/<recipe name, '/' made '_'>.<recipe md5, 8>.<library md5>.recipe
 *    (hmgapi.engine.SiteRecipes) and applies it at nativePatch. Only an HMG-API that applies
 *    native_sites (2.0) writes those, so on an older one only the fixed builds qualify, as before.
 *    A result for another version of the recipe (the mod was updated, and the engine hasn't
 *    resolved the new one yet) doesn't count, where the zygote noted the shipped recipes' md5s.
 */
final class AaTbtSupport {
    private AaTbtSupport() {}

    static final File SITES = new File("/data/hmgapi/public/sites");
    /** the relocatable recipes' file names (HMG-API's result names start with "recipes_" and this) */
    static final String SITES_PREFIX = "aa-tbt";

    /** md5 prefixes (8) of the shipped aa-tbt*.sites, noted in the zygote; empty: not noted (any counts) */
    private static final Set<String> sSiteMd5s = new HashSet<String>();

    static boolean supportsDigest(String digest) {
        return "48ee793af8b86052503b8c952b034731".equals(digest)
                || "a0bea1c4992ea983a8190c4e032d7190".equals(digest)
                || "dbfe7bd2e36152a50f97fed612cf6326".equals(digest)
                || "c4fbccdf63f7d823f24010afec43c937".equals(digest)
                || "90e39902f4c577cf10cd5b9afa299419".equals(digest)
                || "7f8fbddd1622690bc259dfeb730ccd64".equals(digest)
                || "c35367d5b2861590e4af4bd76c65ff27".equals(digest)
                || "e9002b058cd5e7388b295bee038f05e8".equals(digest);
    }

    /** In the zygote (the mod's folder is readable there): the md5s of its relocatable recipes. */
    static synchronized void noteSites(File recipes) {
        File[] fs = recipes == null ? null : recipes.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (!n.startsWith(SITES_PREFIX) || !n.endsWith(".sites")) continue;
            try {
                sSiteMd5s.add(md5(f).substring(0, 8));
            } catch (Exception e) {
                // unreadable: not noted
            }
        }
    }

    /** Has HMG-API resolved one of this mod's relocatable recipes for the library with this md5? */
    static synchronized boolean resolved(File sites, String mod, String digest) {
        if (sites == null || mod == null || digest == null || digest.isEmpty()) return false;
        File[] fs = new File(sites, mod.replaceAll("[^A-Za-z0-9._-]", "_")).listFiles();
        if (fs == null) return false;
        String head = "recipes_" + SITES_PREFIX, tail = "." + digest + ".recipe";
        for (File f : fs) {
            String n = f.getName();
            if (!n.startsWith(head) || !n.endsWith(tail) || f.length() == 0) continue;
            // <name>.sites.<recipe md5, 8>.<library md5>.recipe
            String rest = n.substring(0, n.length() - tail.length());
            int dot = rest.lastIndexOf('.');
            String recipeMd5 = dot < 0 ? "" : rest.substring(dot + 1);
            if (sSiteMd5s.isEmpty() || sSiteMd5s.contains(recipeMd5)) return true;
        }
        return false;
    }

    /** test hook */
    static synchronized void resetForTest() {
        sSiteMd5s.clear();
    }

    /** A library this mod's patch goes on: a fixed recipe's build, or one HMG-API resolved a relocatable recipe for. */
    static boolean supports(File library, File sites, String mod) {
        String digest = digest(library);
        return digest != null && (supportsDigest(digest) || resolved(sites, mod, digest));
    }

    /** The fixed recipes' builds only (no relocatable recipe results looked at). */
    static boolean supports(File library) {
        return supports(library, null, null);
    }

    /** the library's md5, or null when it can't be read */
    static String digest(File library) {
        if (library == null) return null;
        try {
            return md5(library);
        } catch (IOException e) {
            return null;
        } catch (NoSuchAlgorithmException e) {
            return null;
        } catch (SecurityException e) {
            return null;
        }
    }

    static String md5(File f) throws IOException, NoSuchAlgorithmException {
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) md5.update(buffer, 0, count);
        } finally {
            in.close();
        }
        StringBuilder digest = new StringBuilder(32);
        for (byte b : md5.digest()) {
            digest.append(Character.forDigit((b & 0xff) >>> 4, 16));
            digest.append(Character.forDigit(b & 0xf, 16));
        }
        return digest.toString();
    }
}
