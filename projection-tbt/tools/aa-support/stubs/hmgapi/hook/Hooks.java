package hmgapi.hook;

/** host stand-in: records what was hooked by name */
public final class Hooks {
    public static final java.util.List<String> hooked = new java.util.ArrayList<String>();
    public static java.lang.reflect.Method findAndHookMethod(Class<?> cls, String name, Object... typesAndHook) {
        hooked.add(cls.getSimpleName() + "." + name + "/" + (typesAndHook.length - 1));
        for (java.lang.reflect.Method m : cls.getDeclaredMethods()) if (m.getName().equals(name)) return m;
        throw new IllegalArgumentException("no method " + name);
    }
}
