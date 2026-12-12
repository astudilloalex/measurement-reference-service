package com.alexastudillo.measurementreference.domain;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.math.BigInteger.*;
import static org.junit.jupiter.api.Assertions.*;

class UnitResolutionTest {
    private final Map<Identifier, Entry> catalog = Fixture.catalog();
    private final Entry kg = catalog.get(new Identifier("CORE", "KG"));

    @Test void namespacesRemainDistinctEvenWhenTheTextMatches() {
        var local = catalog.get(new Identifier("CORE", "KGM"));
        var external = catalog.get(new Identifier("UNECE_REC20", "KGM"));
        var ucum = catalog.get(new Identifier("UCUM_CS", "kg"));
        assertNotEquals(local.identifier(), external.identifier());
        for (var spelling : List.of(kg, external, ucum)) {
            assertEquals(local.unit(), spelling.unit());
            assertEquals(local.rule(), spelling.rule());
            assertTrue(spelling.conversionAvailable());
        }
        assertNull(catalog.get(new Identifier("CORE", "kg")));
        assertNull(catalog.get(new Identifier("OTHER", "KGM")));
    }

    @Test void limitsCountUnicodeScalarsAndRejectMalformedSurrogatePairs() {
        String letter = Character.toString(0x1D400);
        var key = new Identifier(letter.repeat(32), letter.repeat(255));
        assertEquals(510, key.code().length());
        assertThrows(Problem.class, () -> new Identifier(key.system() + letter, key.code()));
        assertThrows(Problem.class, () -> new Identifier(key.system(), key.code() + letter));
        for (String text : List.of("\u00a0kg", "kg\u2009", "x\ty", "a\u007fb", "\ud800", "m\udc00")) {
            assertEquals("code", assertThrows(Problem.class, () -> new Identifier("OTHER", text)).field);
            assertEquals("system", assertThrows(Problem.class, () -> new Identifier(text, "kg")).field);
        }
    }

    @Test void coreCodesInDefinitionsObeyTheSameGrammarAsLookupKeys() {
        var id = kg.unit().id();
        var kind = kg.unit().kind();
        assertThrows(Problem.class, () -> new Kind(kind.id(), "MASS", "Mass", false, "m/s"));
        assertThrows(Problem.class, () -> new Unit(id, kind, "a b", "Mass", null, true, false));
    }

    @Test void inactiveUnitsAndFutureRulesRemainResolvable() {
        var unit = new Unit(UUID.randomUUID(), kg.unit().kind(), "OLD", "old unit", null, false, false);
        var retired = new Entry(new Identifier("CORE", "OLD"), unit, true, kg.rule());
        assertFalse(retired.active());
        assertFalse(retired.conversionAvailable());
        var future = Revision.at(List.of(kg.rule()), Fixture.DATE.minusNanos(1));
        var pending = new Entry(kg.identifier(), kg.unit(), true, future);
        assertTrue(pending.active());
        assertFalse(pending.conversionAvailable());
    }

    @Test void invalidFactorsAndOffsetsCannotBecomeEffective() {
        var overflow = TEN.pow(60);
        for (var invalid : List.of(ZERO, ONE.negate(), overflow)) {
            assertThrows(IllegalArgumentException.class, () -> rule(invalid, ZERO, ONE));
            assertThrows(IllegalArgumentException.class, () -> rule(ONE, ZERO, invalid));
        }
        assertThrows(IllegalArgumentException.class, () -> rule(ONE, overflow.negate(), ONE));
        var gram = catalog.get(new Identifier("CORE", "GRM"));
        assertThrows(IllegalArgumentException.class, () ->
            new Entry(gram.identifier(), gram.unit(), true, rule(ONE, ONE, ONE)));
        assertThrows(IllegalArgumentException.class, () ->
            new Entry(kg.identifier(), kg.unit(), true, rule(TWO, ZERO, TWO)));
    }

    private Revision rule(BigInteger a, BigInteger b, BigInteger d) {
        return new Revision(UUID.randomUUID(), Fixture.DATE, a, b, d);
    }
}
