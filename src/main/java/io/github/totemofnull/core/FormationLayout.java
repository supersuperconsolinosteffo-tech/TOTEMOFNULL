package io.github.totemofnull.core;

/**
 * Pure geometry for NULL army formations. Positions are plain {x, z} pairs in blocks, so the layout can be
 * unit-tested without a server. {@link ArmyManager} turns a position into a navigation goal; units are never
 * teleported to these positions.
 *
 * <p>FOLLOW is a block of rows behind the leader, oriented to the leader's facing: row 0 sits at the configured
 * follow distance, each further row is one spacing step deeper, and each row is centred on the leader's line. A
 * partial last row is centred on its own units. GUARD is a centred grid around the guard point, clamped to a
 * maximum radius so no slot falls outside the guard area.
 */
public final class FormationLayout {

    private FormationLayout() {
    }

    /** Number of rows needed for {@code count} units with {@code rowWidth} units per row. */
    /** Width of one NPC body (the player collision box, 0.6 blocks). Two units closer than this overlap. */
    public static final double BODY_WIDTH = 0.6;
    /** Smallest and largest arrival radius a formation slot can use. */
    static final double MIN_ARRIVAL = 0.5;
    static final double MAX_ARRIVAL = 2.0;

    /**
     * Arrival radius for formation slots at the given spacing. If two neighbouring units each stop within this radius
     * of their own slot, they are at least {@code spacing - 2 * arrival} apart. Requiring that to be at least
     * {@link #BODY_WIDTH} gives {@code arrival = (spacing - BODY_WIDTH) / 2}. The result is clamped to
     * [{@link #MIN_ARRIVAL}, {@link #MAX_ARRIVAL}]; below a spacing of 1.6 the clamp makes the guarantee unreachable.
     */
    public static double arrivalFor(double spacing) {
        return Math.max(MIN_ARRIVAL, Math.min(MAX_ARRIVAL, (spacing - BODY_WIDTH) / 2.0));
    }

    /** Lower bound on the distance between two neighbouring units that both stopped within {@code arrival}. */
    public static double minimumNeighbourSeparation(double spacing, double arrival) {
        return spacing - 2.0 * arrival;
    }

    public static int rows(int count, int rowWidth) {
        if (count <= 0) {
            return 0;
        }
        return (count + rowWidth - 1) / rowWidth;
    }

    /** Row index of a unit (0 is the front row). */
    public static int rowOf(int index, int rowWidth) {
        return index / rowWidth;
    }

    /**
     * FOLLOW slot for one unit.
     *
     * @param leaderX  leader x
     * @param leaderZ  leader z
     * @param yawDeg   leader yaw in Minecraft convention (0 = south, 90 = west)
     * @param index    unit index in the army
     * @param count    army size
     * @param depth    distance from the leader to the front row
     * @param spacing  distance between neighbours in a row and between rows
     * @param rowWidth units per row
     * @param extra    extra distance behind the slot, used by retries; 0 for the normal slot
     * @return {x, z}
     */
    public static double[] follow(double leaderX, double leaderZ, double yawDeg, int index, int count, double depth,
                                  double spacing, int rowWidth, double extra) {
        int row = rowOf(index, rowWidth);
        int col = index % rowWidth;
        int rowStart = row * rowWidth;
        int rowCount = Math.min(rowWidth, count - rowStart);
        double lateral = (col - (rowCount - 1) / 2.0) * spacing;
        double behind = depth + row * spacing + extra;
        double yaw = Math.toRadians(yawDeg);
        // Minecraft forward for a yaw: (-sin, cos). Right of forward: (-forwardZ, forwardX).
        double fx = -Math.sin(yaw);
        double fz = Math.cos(yaw);
        double rx = -fz;
        double rz = fx;
        return new double[]{
                leaderX - fx * behind + rx * lateral,
                leaderZ - fz * behind + rz * lateral
        };
    }

    /**
     * GUARD slot for one unit: a centred grid of {@code rowWidth} columns around the guard point. A slot further
     * than {@code maxRadius} from the guard point is pulled in to that radius.
     *
     * @param extra extra distance from the centre, used by retries; 0 for the normal slot
     */
    public static double[] guard(double centerX, double centerZ, int index, int count, double spacing, int rowWidth,
                                 double maxRadius, double extra) {
        int row = rowOf(index, rowWidth);
        int col = index % rowWidth;
        int rowCount = Math.min(rowWidth, count - row * rowWidth);
        int rows = rows(count, rowWidth);
        double x = (col - (rowCount - 1) / 2.0) * spacing;
        double z = (row - (rows - 1) / 2.0) * spacing;
        double len = Math.hypot(x, z);
        if (len > 0 && extra > 0) {
            double scale = (len + extra) / len;
            x *= scale;
            z *= scale;
        }
        len = Math.hypot(x, z);
        if (maxRadius > 0 && len > maxRadius) {
            double scale = maxRadius / len;
            x *= scale;
            z *= scale;
        }
        return new double[]{centerX + x, centerZ + z};
    }
}
