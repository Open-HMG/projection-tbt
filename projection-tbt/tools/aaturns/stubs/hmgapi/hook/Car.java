package hmgapi.hook;
/** host stand-in: the owner's unit is set by the test */
public final class Car {
    public static final int DISTANCE_KM = 0, DISTANCE_MILES = 1;
    public static int unit = DISTANCE_MILES;
    public static boolean carPlayGuiding = true;
    public static int distanceUnit(android.content.Context c) { return unit; }
    public static boolean carPlayGuiding(android.content.Context c) { return carPlayGuiding; }
}
