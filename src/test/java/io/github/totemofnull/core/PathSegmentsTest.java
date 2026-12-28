package io.github.totemofnull.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathSegmentsTest {

    @Test
    void shortGoalIsAimedAtDirectly() {
        double[] from = {0, 64, 0};
        double[] goal = {10, 64, 10};
        assertArrayEquals(goal, PathSegments.aimFor(from, goal));
        assertFalse(PathSegments.needsWaypoint(PathSegments.SEGMENT_LENGTH));
    }

    @Test
    void longGoalIsAimedAtOneSegmentAlongTheLine() {
        double[] from = {0, 64, 0};
        double[] goal = {106, 64, 0};
        double[] aim = PathSegments.aimFor(from, goal);
        assertArrayEquals(new double[]{PathSegments.SEGMENT_LENGTH, 64, 0}, aim, 1e-9);
        assertTrue(PathSegments.needsWaypoint(106));
    }

    @Test
    void waypointStaysBelowCitizensDefaultRange() {
        double[] from = {0, 64, 0};
        double[] goal = {300, 70, -120};
        double[] aim = PathSegments.aimFor(from, goal);
        double dx = aim[0] - from[0];
        double dy = aim[1] - from[1];
        double dz = aim[2] - from[2];
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        assertEquals(PathSegments.SEGMENT_LENGTH, length, 1e-9);
        assertTrue(length < 100.0);
    }
}
