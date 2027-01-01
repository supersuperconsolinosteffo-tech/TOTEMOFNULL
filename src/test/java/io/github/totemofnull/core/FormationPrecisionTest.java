package io.github.totemofnull.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Arrival tolerance, Citizens margins and the physical separation they allow. These are mathematical checks on the
 * tolerance rules; the live positions are checked by the functional harness (phase 16).
 */
class FormationPrecisionTest {

    private static final double EPS = 1e-9;

    @Test
    void arrivalAtDefaultSpacingIsBelowHalfTheSpacing() {
        // (2.5 - 0.6) / 2 = 0.95: two neighbours that each stop within 0.95 of their slot are at least 0.6 apart.
        assertEquals(0.95, FormationLayout.arrivalFor(2.5), EPS);
    }

    @Test
    void neighbourSeparationIsAtLeastOneBodyWidthForEverySupportedSpacing() {
        for (double spacing = 1.6; spacing <= 4.0 + EPS; spacing += 0.1) {
            double arrival = FormationLayout.arrivalFor(spacing);
            assertTrue(FormationLayout.minimumNeighbourSeparation(spacing, arrival) >= FormationLayout.BODY_WIDTH - EPS,
                    "spacing " + spacing);
        }
    }

    @Test
    void arrivalIsClampedAndNeverGrowsWithSpacing() {
        assertEquals(FormationLayout.MIN_ARRIVAL, FormationLayout.arrivalFor(1.0), EPS);
        assertEquals(FormationLayout.MAX_ARRIVAL, FormationLayout.arrivalFor(10.0), EPS);
        double previous = 0;
        for (double spacing = 1.0; spacing <= 4.0; spacing += 0.25) {
            double arrival = FormationLayout.arrivalFor(spacing);
            assertTrue(arrival >= previous - EPS);
            previous = arrival;
        }
    }

    @Test
    void formationPrecisionKeepsPathMarginWithinArrival() {
        UnitNavigator.Precision p = UnitNavigator.Precision.formation(FormationLayout.arrivalFor(2.5));
        assertEquals(0.95, p.arrival(), EPS);
        // The Citizens margins sit inside the arrival radius, so a path cannot end at the arrival boundary.
        assertEquals(0.25, p.distanceMargin(), EPS);
        assertEquals(0.75, p.pathMargin(), EPS);
        assertTrue(p.pathMargin() < p.arrival() && p.distanceMargin() < p.arrival());
        assertFalse(p.keepsNpcMargins());
        assertEquals(1.0, p.repath(), EPS);
    }

    @Test
    void formationPrecisionNeverExceedsItsArrivalForSmallArrivals() {
        UnitNavigator.Precision p = UnitNavigator.Precision.formation(0.5);
        assertEquals(0.5, p.pathMargin(), EPS);
        assertEquals(0.25, p.distanceMargin(), EPS);
        assertTrue(p.pathMargin() <= p.arrival() && p.distanceMargin() <= p.arrival());
    }

    @Test
    void pathMarginReachesANodeNextToTheGoalCorner() {
        // Citizens' A* goal is the block corner that the target floors to. The block centres around a corner are
        // 0.707 away, so the path margin must be at least that for the search to accept a node next to the goal.
        assertTrue(UnitNavigator.FORMATION_PATH_MARGIN >= Math.sqrt(0.5) - EPS);
        // The final approach starts well inside one segment, so the explicit slot path stays short.
        assertTrue(UnitNavigator.FINAL_APPROACH < PathSegments.SEGMENT_LENGTH);
        assertTrue(UnitNavigator.FINAL_APPROACH > UnitNavigator.FORMATION_STOP_MARGIN);
    }

    @Test
    void onlyFormationPrecisionSelectsCitizensAStar() {
        assertTrue(UnitNavigator.Precision.formation(FormationLayout.arrivalFor(2.5)).citizensPathfinder());
        assertFalse(UnitNavigator.Precision.standard(2.5).citizensPathfinder());
    }

    @Test
    void standardPrecisionKeepsTheNpcsOwnCitizensMargins() {
        UnitNavigator.Precision p = UnitNavigator.Precision.standard(2.5);
        assertEquals(2.5, p.arrival(), EPS);
        assertEquals(2.0, p.repath(), EPS);
        assertTrue(p.keepsNpcMargins());
    }

    @Test
    void neighbouringSlotsAreExactlyOneSpacingApart() {
        double spacing = 2.5;
        List<double[]> slots = followSlots(9, spacing, 5, 0.0);
        for (int i = 0; i < slots.size(); i++) {
            // Lateral and depth neighbours in a centred row, and the row in front of the unit, are one spacing away.
            double nearest = Double.MAX_VALUE;
            for (int j = 0; j < slots.size(); j++) {
                if (i != j) {
                    nearest = Math.min(nearest, dist(slots.get(i), slots.get(j)));
                }
            }
            assertEquals(spacing, nearest, 1e-6, "slot " + i);
        }
    }

    @Test
    void unitsWithinTheArrivalRadiusOfTheirSlotsNeverOverlap() {
        double spacing = 2.5;
        double arrival = FormationLayout.arrivalFor(spacing);
        List<double[]> slots = followSlots(9, spacing, 5, 0.0);
        Random random = new Random(42L);
        for (int trial = 0; trial < 20_000; trial++) {
            List<double[]> at = new ArrayList<>();
            for (double[] slot : slots) {
                // A point uniformly inside the arrival disc around the slot, the worst case for stopping.
                double r = arrival * Math.sqrt(random.nextDouble());
                double a = random.nextDouble() * 2 * Math.PI;
                at.add(new double[]{slot[0] + r * Math.cos(a), slot[1] + r * Math.sin(a)});
            }
            double min = Double.MAX_VALUE;
            for (int i = 0; i < at.size(); i++) {
                for (int j = i + 1; j < at.size(); j++) {
                    min = Math.min(min, dist(at.get(i), at.get(j)));
                }
            }
            assertTrue(min >= FormationLayout.BODY_WIDTH - 1e-9, "trial " + trial + " min=" + min);
        }
    }

    @Test
    void formationGeometryTurnsWithTheLeaderWithoutChangingSpacing() {
        double spacing = 2.5;
        List<double[]> north = followSlots(9, spacing, 5, 0.0);
        for (double yaw = -180; yaw <= 180; yaw += 30) {
            List<double[]> turned = followSlotsAt(9, spacing, 5, yaw);
            for (int i = 0; i < 9; i++) {
                for (int j = i + 1; j < 9; j++) {
                    assertEquals(dist(north.get(i), north.get(j)), dist(turned.get(i), turned.get(j)), 1e-6,
                            "yaw " + yaw + " pair " + i + "-" + j);
                }
            }
        }
    }

    private static List<double[]> followSlots(int count, double spacing, int rowWidth, double yaw) {
        return followSlotsAt(count, spacing, rowWidth, yaw);
    }

    private static List<double[]> followSlotsAt(int count, double spacing, int rowWidth, double yaw) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(FormationLayout.follow(0, 0, yaw, i, count, 3.0, spacing, rowWidth, 0));
        }
        return out;
    }

    private static double dist(double[] a, double[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    @Test
    void formationArrivalIsMeasuredToTheSlotOtherOwnersAreNot() {
        assertTrue(UnitNavigator.Precision.formation(0.95).slotArrival());
        assertFalse(UnitNavigator.Precision.standard(2.5).slotArrival());
    }

    @Test
    void formationStopMarginIsConfigurableAndCappedByArrival() {
        UnitNavigator.Precision tight = UnitNavigator.Precision.formation(1.45, 0.05);
        assertEquals(0.05, tight.distanceMargin(), EPS);
        assertEquals(0.05, tight.distanceMargin(), EPS);
        assertEquals(0.3, UnitNavigator.Precision.formation(0.3, 0.5).distanceMargin(), EPS);
    }

    @Test
    void settleAimMakesTheFirstCompletionPointTheSlot() {
        // Citizens completes a single-node path at the first point within the margin of that node. Walking the straight
        // line from the unit, that first point must be the slot.
        double px = 1.0, pz = 2.0, gx = 1.3, gz = 2.4, m = 0.1;
        double[] n = UnitNavigator.settleAim(px, pz, gx, gz, m);
        assertEquals(m, Math.hypot(n[0] - gx, n[1] - gz), EPS);
        double length = Math.hypot(n[0] - px, n[1] - pz);
        double firstX = Double.NaN;
        double firstZ = Double.NaN;
        for (double step = 0; step <= length; step += 1e-5) {
            double qx = px + step * (n[0] - px) / length;
            double qz = pz + step * (n[1] - pz) / length;
            if (Math.hypot(qx - n[0], qz - n[1]) <= m) {
                firstX = qx;
                firstZ = qz;
                break;
            }
        }
        assertEquals(gx, firstX, 1e-3);
        assertEquals(gz, firstZ, 1e-3);
    }
}
