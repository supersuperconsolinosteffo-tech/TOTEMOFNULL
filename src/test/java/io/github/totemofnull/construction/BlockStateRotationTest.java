package io.github.totemofnull.construction;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlockStateRotationTest {

    @Test
    void facingRotatesClockwiseFromAbove() {
        assertEquals("minecraft:oak_stairs[facing=east,half=bottom]",
                BlockStateRotation.rotate("minecraft:oak_stairs[facing=north,half=bottom]", 1));
        assertEquals("minecraft:oak_stairs[facing=south,half=bottom]",
                BlockStateRotation.rotate("minecraft:oak_stairs[facing=north,half=bottom]", 2));
        assertEquals("minecraft:oak_stairs[facing=west,half=bottom]",
                BlockStateRotation.rotate("minecraft:oak_stairs[facing=north,half=bottom]", 3));
        assertEquals("minecraft:oak_stairs[facing=north,half=bottom]",
                BlockStateRotation.rotate("minecraft:oak_stairs[facing=north,half=bottom]", 4));
    }

    @Test
    void verticalFacingIsUnchanged() {
        assertEquals("minecraft:dispenser[facing=up]", BlockStateRotation.rotate("minecraft:dispenser[facing=up]", 1));
        assertEquals("minecraft:hopper[facing=down]", BlockStateRotation.rotate("minecraft:hopper[facing=down]", 3));
    }

    @Test
    void axisSwapsOnOddTurnsOnly() {
        assertEquals("minecraft:oak_log[axis=z]", BlockStateRotation.rotate("minecraft:oak_log[axis=x]", 1));
        assertEquals("minecraft:oak_log[axis=x]", BlockStateRotation.rotate("minecraft:oak_log[axis=x]", 2));
        assertEquals("minecraft:oak_log[axis=y]", BlockStateRotation.rotate("minecraft:oak_log[axis=y]", 1));
    }

    @Test
    void rotationPropertyAdvancesByFourSteps() {
        assertEquals("minecraft:oak_sign[rotation=4]", BlockStateRotation.rotate("minecraft:oak_sign[rotation=0]", 1));
        assertEquals("minecraft:oak_sign[rotation=3]", BlockStateRotation.rotate("minecraft:oak_sign[rotation=15]", 1));
    }

    @Test
    void sidePropertiesMoveWithTheRotation() {
        String rotated = BlockStateRotation.rotate("minecraft:oak_fence[east=true,north=false,south=false,west=false]", 1);
        assertTrue(rotated.contains("south=true"), rotated);
        assertTrue(rotated.contains("east=false"), rotated);
    }

    @Test
    void stairShapeAndHalfAreRelativeAndKept() {
        assertEquals("minecraft:stone_stairs[facing=east,half=top,shape=inner_left]",
                BlockStateRotation.rotate("minecraft:stone_stairs[facing=north,half=top,shape=inner_left]", 1));
    }

    @Test
    void zeroTurnsReturnTheSameString() {
        assertSame("minecraft:stone", BlockStateRotation.rotate("minecraft:stone", 0));
    }

    @Test
    void railShapesAreRejectedWhenRotated() {
        assertThrows(IllegalArgumentException.class,
                () -> BlockStateRotation.rotate("minecraft:rail[shape=north_south]", 1));
        assertEquals("minecraft:rail[shape=north_south]", BlockStateRotation.rotate("minecraft:rail[shape=north_south]", 0));
    }
}
