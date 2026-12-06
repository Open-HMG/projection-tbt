package hmgapi.mods.tbt;

/**
 * What the turn-by-turn needs from the car beyond HMG-API's Cluster, given to AaTurns and
 * CpTurns by the app they run in (Tbt, Dipo); host tests give their own.
 */
public interface CarSide {
    /** the car's speed in km/h, NaN when it can't be read */
    float speedKmh();

    /** the distance bar's level (10-100, 0: none) for the car navigation's trap frame (TrapBar) */
    void bar(int level);

    /**
     * NavigationCluster.updateRemainDis: the distance beside the lane strip (distance, unit,
     * tenths or 15, TG); 65535 15 15 0 clears it
     */
    void remainDis(int distance, int unit, int decimal, int junction);

    /** the car's heading, whole degrees clockwise from north, -1 when none is fresh */
    int heading();

    /**
     * the car navigation sends the arrival frame in place of its compass for this long (0: no
     * longer): our arrival screen at the end of guidance (NaviArrival)
     */
    void arrivalHold(long ms);
}
