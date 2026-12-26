package io.github.totemofnull.npc;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class NullNameGeneratorTest {

    private final NullNameGenerator gen = new NullNameGenerator(new Random(42));

    @Test
    void soldierNamesAreValidAndLowercaseAlnum() {
        for (int i = 0; i < 500; i++) {
            String name = gen.generateSoldierName();
            assertTrue(name.matches("[a-z0-9]{12,16}"), name);
            assertTrue(NullNameGenerator.isValidUsername(name, NullRank.SOLDIER));
        }
    }

    @Test
    void generalNamesHaveUnderscoresAndSurvivors() {
        for (int i = 0; i < 500; i++) {
            String name = gen.generateGeneralName();
            assertTrue(name.length() >= 8 && name.length() <= 12, name);
            assertTrue(name.contains("_"), name);
            assertTrue(name.matches(".*[a-z0-9].*"), name);
            assertTrue(name.matches("[a-z0-9_]+"), name);
            assertTrue(NullNameGenerator.isValidUsername(name, NullRank.GENERAL));
        }
    }

    @Test
    void commanderNamesAreExactlyNineCharsSymmetric() {
        for (int i = 0; i < 200; i++) {
            String name = gen.generateCommanderName();
            assertEquals(9, name.length(), name);
            assertTrue(name.matches("____[A-Z]____"), name);
        }
    }

    @Test
    void apexNamesAreUnderscoresOnly() {
        assertEquals("_________", gen.generateApexName());
        assertEquals("________", new NullNameGenerator(new Random(1), 8).generateApexName());
        assertEquals("__________", new NullNameGenerator(new Random(1), 10).generateApexName());
        assertThrows(IllegalArgumentException.class, () -> new NullNameGenerator(new Random(1), 11));
    }

    @Test
    void validationRejectsCrossRankAndInvalidInput() {
        assertFalse(NullNameGenerator.isValidUsername("ABCDEFGHIJKL", NullRank.SOLDIER));
        assertFalse(NullNameGenerator.isValidUsername("abc_def_ghi", NullRank.SOLDIER));
        assertFalse(NullNameGenerator.isValidUsername("_________", NullRank.GENERAL));
        assertFalse(NullNameGenerator.isValidUsername("__x", NullRank.GENERAL));
        assertFalse(NullNameGenerator.isValidUsername("____AB____", NullRank.COMMANDER));
        assertFalse(NullNameGenerator.isValidUsername("____a____", NullRank.COMMANDER));
        assertFalse(NullNameGenerator.isValidUsername("________x", NullRank.APEX));
        assertFalse(NullNameGenerator.isValidUsername("_______", NullRank.APEX));
        assertFalse(NullNameGenerator.isValidUsername(null, NullRank.APEX));
    }

    @Test
    void duplicatesAreAvoidedWhereTheSpaceAllows() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 300; i++) {
            assertTrue(seen.add(gen.generateUnique(NullRank.SOLDIER, seen)));
        }
    }

    @Test
    void exhaustedUniqueSpaceFailsWithinBoundedAttempts() {
        Set<String> taken = new HashSet<>();
        // Commander space has 26 names; occupy all of them.
        for (char c = 'A'; c <= 'Z'; c++) {
            taken.add("____" + c + "____");
        }
        assertThrows(IllegalStateException.class, () -> gen.generateUnique(NullRank.COMMANDER, taken));
    }

    @Test
    void promotionChainIsCorrect() {
        assertEquals(NullRank.GENERAL, NullRank.SOLDIER.next());
        assertEquals(NullRank.COMMANDER, NullRank.GENERAL.next());
        assertEquals(NullRank.APEX, NullRank.COMMANDER.next());
        assertNull(NullRank.APEX.next());
    }
}
