package com.alexastudillo.measurementreference;

import com.alexastudillo.measurementreference.domain.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReferenceCatalogSeedTest {
    @Test void mappingsAreUnambiguous() {
        var entries=Fixture.catalog();
        var grouped=entries.values().stream().map(Entry::unit).distinct().toList();
        assertEquals(21,grouped.size());
        assertEquals(9,grouped.stream().filter(Unit::reference).count());
        assertEquals(9,grouped.stream().map(Unit::kind).distinct().count());
        assertEquals(62,entries.size());
        for(var unit:grouped) {
            var key=new Identifier("UNECE_REC20",unit.preferredCoreCode());
            assertEquals(unit,entries.get(key).unit());
            assertEquals(7,unit.id().version());
            assertEquals(7,entries.get(key).rule().id().version());
            assertEquals(unit.kind().code().equals("TEMPERATURE"),unit.kind().requiresValueType());
        }
        assertEquals("SMI",entries.get(new Identifier("UCUM_CS","[mi_i]")).unit().preferredCoreCode());
        assertFalse(entries.containsKey(new Identifier("UCUM_CS","1")));
    }
}
