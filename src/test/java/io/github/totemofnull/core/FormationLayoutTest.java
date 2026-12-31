package io.github.totemofnull.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FormationLayoutTest {

    private static final double SPACING = 1.5;
    private static final int WIDTH = 5;

    private static List<double[]> followAll(double yaw, int count) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(FormationLayout.follow(0, 0, yaw, i, count, 3.0, SPACING, WIDTH, 0));
        }
        return out;
    }

    private static double minPairDistance(List<double[]> points) {
        double min = Double.MAX_VALUE;
        for (int i = 0; i < points.size(); i++) {
            for (int j = i + 1; j < points.size(); j++) {
                double[] a = points.get(i);
                double[] b = points.get(j);
                min = Math.min(min, Math.hypot(a[0] - b[0], a[1] - b[1]));
            }
        }
        return min;
    }

    @Test
    void rowsAreCountedFromRowWidth() {
        assertEquals(0, FormationLayout.rows(0, 5));
        assertEquals(1, FormationLayout.rows(5, 5));
        assertEquals(2, FormationLayout.rows(6, 5));
        assertEquals(4, FormationLayout.rows(20, 5));
        assertEquals(0, FormationLayout.rowOf(4, 5));
        assertEquals(1, FormationLayout.rowOf(5, 5));
    }

    @Test
    void followSlotsAreBehindTheLeaderForEveryFacing() {
        for (double yaw : new double[]{0, 45, 90, -90, 180, 270}) {
            double fx = -Math.sin(Math.toRadians(yaw));
            double fz = Math.cos(Math.toRadians(yaw));
            for (double[] p : followAll(yaw, 12)) {
                // Dot product with the leader's forward vector must be negative: every slot is behind the leader.
                assertTrue(p[0] * fx + p[1] * fz < -2.9, "yaw " + yaw + " slot " + p[0] + "," + p[1]);
            }
        }
    }

    @Test
    void followFormationRotatesWithTheLeader() {
        double[] south = FormationLayout.follow(0, 0, 0, 0, 1, 3.0, SPACING, WIDTH, 0);
        assertEquals(-3.0, south[1], 1e-9, "facing south, the slot is north of the leader");
        assertEquals(0.0, south[0], 1e-9);
        double[] west = FormationLayout.follow(0, 0, 90, 0, 1, 3.0, SPACING, WIDTH, 0);
        assertEquals(3.0, west[0], 1e-9, "facing west, the slot is east of the leader");
    }

    @Test
    void unitsNeverOverlapInAnyArmySize() {
        for (int count = 2; count <= 20; count++) {
            assertTrue(minPairDistance(followAll(37, count)) >= SPACING - 1e-9, "count " + count);
        }
    }

    @Test
    void largeArmiesUseSeveralRowsAtDistinctDepths() {
        List<double[]> points = followAll(0, 12); // 3 rows of 5, 5, 2
        java.util.Set<Long> depths = new java.util.HashSet<>();
        for (double[] p : points) {
            depths.add(Math.round(-p[1] * 10));
        }
        assertEquals(3, depths.size(), "three rows expected for 12 units with width 5");
    }

    @Test
    void rowsAreCentredOnTheLeaderLine() {
        double lateralSum = 0;
        for (double[] p : followAll(0, 5)) {
            lateralSum += p[0];
        }
        assertEquals(0.0, lateralSum, 1e-9, "one full row is symmetric around the leader");
        double partialSum = 0;
        for (double[] p : followAll(0, 7)) { // second row holds 2 units, centred on its own pair
            partialSum += p[0];
        }
        assertEquals(0.0, partialSum, 1e-9);
    }

    @Test
    void retryExtraMovesTheSlotFurtherBack() {
        double[] normal = FormationLayout.follow(0, 0, 0, 0, 1, 3.0, SPACING, WIDTH, 0);
        double[] retry = FormationLayout.follow(0, 0, 0, 0, 1, 3.0, SPACING, WIDTH, 1.0);
        assertEquals(-4.0, retry[1], 1e-9);
        assertTrue(Math.abs(normal[1]) < Math.abs(retry[1]));
    }

    @Test
    void guardGridDistributesUnitsWithoutStacking() {
        List<double[]> points = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            points.add(FormationLayout.guard(100, 100, i, 20, SPACING, WIDTH, 12.0, 0));
        }
        assertTrue(minPairDistance(points) >= SPACING - 1e-9);
        double cx = 0;
        double cz = 0;
        for (double[] p : points) {
            cx += p[0];
            cz += p[1];
        }
        assertEquals(100.0, cx / 20, 1e-9, "the grid is centred on the guard point");
        assertEquals(100.0, cz / 20, 1e-9);
    }

    @Test
    void guardSlotsStayWithinTheGuardRadius() {
        for (int i = 0; i < 20; i++) {
            double[] p = FormationLayout.guard(0, 0, i, 20, 4.0, WIDTH, 5.0, 0);
            assertTrue(Math.hypot(p[0], p[1]) <= 5.0 + 1e-9, "slot " + i);
        }
    }

    @Test
    void singleGuardUnitStandsOnTheGuardPoint() {
        double[] p = FormationLayout.guard(7, -3, 0, 1, SPACING, WIDTH, 12.0, 0);
        assertEquals(7.0, p[0], 1e-9);
        assertEquals(-3.0, p[1], 1e-9);
    }
}
