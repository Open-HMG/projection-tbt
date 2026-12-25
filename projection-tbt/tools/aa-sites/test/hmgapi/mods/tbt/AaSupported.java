package hmgapi.mods.tbt;

import java.io.File;

/** For the mod's test.sh: does AaTbtSupport take this library, with HMG-API's results in this folder? */
public final class AaSupported {
    /** the mod's recipes folder, HMG-API's sites folder, the library */
    public static void main(String[] args) {
        AaTbtSupport.noteSites(new File(args[0]));
        System.out.println(AaTbtSupport.supports(new File(args[2]), new File(args[1]), "projection-tbt"));
    }
}
