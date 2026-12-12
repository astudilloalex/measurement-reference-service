package com.alexastudillo.measurementreference.domain;

import java.math.BigInteger;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CatalogTest {
    @Test void scopedSpellings() {
        var catalog = Fixture.catalog();
        var alias = catalog.get(new Identifier("CORE","KG"));
        var preferred = catalog.get(new Identifier("CORE","KGM"));
        assertEquals(preferred.unit().id(), alias.unit().id());
        assertNotEquals(preferred.identifier(), alias.identifier());
        assertEquals("KGM", alias.unit().preferredCoreCode());
        assertNull(catalog.get(new Identifier("UCUM_CS","KG")));
        assertEquals("MTS", catalog.get(new Identifier("UCUM_CS","m/s")).unit().preferredCoreCode());
        new Identifier("CORE","a".repeat(16));
        for (var code : List.of("a".repeat(17)," kg","kg ","m/s","kg\n",""))
            assertThrows(Problem.class, () -> new Identifier("CORE",code));
        assertThrows(Problem.class, () -> new Identifier("a".repeat(33),"kg"));
    }

    @Test void effectiveRevision() {
        var now = Instant.EPOCH;
        var one = BigInteger.ONE;
        var rule = new Revision(UUID.randomUUID(), now, one, BigInteger.ZERO, one);
        var past = new Revision(UUID.randomUUID(), now.minusSeconds(1), one, BigInteger.ZERO, one);
        assertNull(Revision.at(List.of(rule), now.minusNanos(1)));
        assertEquals(rule, Revision.at(List.of(rule,past), now));
        assertEquals(past, Revision.at(List.of(rule,past), now.minusNanos(1)));
        assertThrows(IllegalArgumentException.class, () -> new Revision(rule.id(), now, one, one, BigInteger.ZERO));
        var entry = Fixture.catalog().get(new Identifier("CORE","KG"));
        assertFalse(new Entry(entry.identifier(),entry.unit(),false,rule).active());
        assertFalse(new Entry(entry.identifier(),entry.unit(),true,null).conversionAvailable());
    }
}
