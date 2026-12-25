package hmgapi.mods.tbt;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stock libraries this mod's Android Auto turn-by-turn patch is known to go on: the Java
 * hooks depend on it, and nativePatch is asynchronous and reports nothing back.
 *
 * Two ways a library qualifies:
 *  - a build with a fixed recipe (recipes/aa-tbt-<md5>.recipe), by its md5;
 *  - a build HMG-API has resolved one of the mod's relocatable recipes for
 *    (recipes/aa-tbt*.sites, hooks.native_sites): its engine keeps each result in
 *    /data/hmgapi/public/sites/<mod>/<recipe name>.<recipe md5, 8>.<library md5>.recipe, both
 *    names as safe() writes them (hmgapi.engine.SiteRecipes), and applies it at nativePatch.
 *    Only that exact file counts, for a recipe the zygote noted: not a result for another
 *    version of it (the mod was updated, and the engine hasn't resolved the new one yet).
 */
final class AaTbtSupport {
    private AaTbtSupport() {}

    static final File SITES = new File("/data/hmgapi/public/sites");
    /** the relocatable recipes: recipes/<this>*.sites in the mod */
    static final String SITES_PREFIX = "aa-tbt";

    /** the shipped recipes/aa-tbt*.sites and their md5s, noted in the zygote; one not noted never counts */
    private static final Map<String, String> sSites = new LinkedHashMap<String, String>();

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
                sSites.put("recipes/" + n, md5(f));
            } catch (Exception e) {
                // unreadable: not noted, so no result of it counts
            }
        }
    }

    /** Has HMG-API resolved one of this mod's relocatable recipes for the library with this md5? */
    static synchronized boolean resolved(File sites, String mod, String digest) {
        if (sites == null || mod == null || digest == null || digest.isEmpty()) return false;
        File dir = new File(sites, safe(mod));
        for (Map.Entry<String, String> s : sSites.entrySet()) {
            File f = new File(dir, safe(s.getKey()) + "." + s.getValue().substring(0, 8) + "." + digest + ".recipe");
            if (f.isFile() && f.length() > 0) return true;
        }
        return false;
    }

    /**
     * A name in HMG-API's sites folder, as HMG-API 2.0 writes it (hmgapi.engine.SiteRecipes.safe,
     * which isn't public): letters, digits, '.' and '-' as they are, every other byte of the
     * UTF-8 name ('/' and '_' too) as _xx, so recipes/aa-tbt.sites is recipes_2faa-tbt.sites.
     * Keep the two in step: the mod's test.sh compares them with the SDK's engine.
     */
    static String safe(String name) {
        byte[] bytes;
        try {
            bytes = name.getBytes("UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        StringBuilder b = new StringBuilder();
        for (byte c : bytes) {
            char ch = (char) (c & 0xff);
            if (ch < 0x80 && (Character.isLetterOrDigit(ch) || ch == '.' || ch == '-')) b.append(ch);
            else b.append('_').append(String.format("%02x", c & 0xff));
        }
        return b.toString();
    }

    /** test hook */
    static synchronized void resetForTest() {
        sSites.clear();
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
