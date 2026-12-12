package com.alexastudillo.measurementreference;

import com.alexastudillo.measurementreference.domain.*;
import com.alexastudillo.measurementreference.application.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReferenceReadPortTest {
    @Test void deduplicatesOnlyTheLookup() {
        var store = new MemoryStore();
        var reads = new Measurements(store,Clock.fixed(Fixture.DATE.plusNanos(999),ZoneOffset.UTC));
        var kg = new Identifier("CORE","KGM");
        var list = List.of(new Measurements.Item(kg,"MASS"),new Measurements.Item(kg,"LENGTH"),
            new Measurements.Item(new Identifier("UCUM_CS","KG"),null));
        var batch = reads.validate(list).await().atMost(Duration.ofSeconds(2));
        assertEquals(List.of("VALID","QUANTITY_KIND_MISMATCH","UNKNOWN_UNIT"),
            batch.results().stream().map(Measurements.Check::outcome).toList());
        assertEquals(1,store.calls.get());
        assertEquals(2,store.size);
        assertEquals(Fixture.DATE,store.instant);
        var pair = reads.convert(kg,kg,new Conversion("1",Precision.parse(0,"DOWN"),null,null)).await().atMost(Duration.ofSeconds(2));
        assertEquals(pair.sourceRuleId(),pair.targetRuleId());
        assertEquals(1,store.size);
    }
    @Test void bothRevisionsUseOneClockSample() {
        var store = new MemoryStore();
        var ticks = new java.util.concurrent.atomic.AtomicInteger();
        var clock = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return Clock.fixed(Fixture.DATE,zone); }
            public Instant instant() { return Fixture.DATE.plusSeconds(ticks.getAndIncrement()).plusNanos(999); }
        };
        var min = new Identifier("CORE","MIN");
        var hour = new Identifier("CORE","HUR");
        var calculation = new Conversion("90",Precision.parse(2,"UNNECESSARY"),null,null);
        var result = new Measurements(store,clock).convert(min,hour,calculation).await().atMost(Duration.ofSeconds(2));
        assertEquals("1.50",result.value());
        assertEquals(1,ticks.get());
        assertEquals(1,store.calls.get());
        assertEquals(Fixture.DATE,store.instant);
        assertEquals(store.data.get(min).rule().id(),result.sourceRuleId());
        assertEquals(store.data.get(hour).rule().id(),result.targetRuleId());
    }
    @Test void applicationDoesNotExposeItsDependencies() {
        for (var method : Measurements.class.getDeclaredMethods()) {
            if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) continue;
            assertNotEquals(Store.class, method.getReturnType(), method.getName());
            assertNotEquals(Clock.class, method.getReturnType(), method.getName());
        }
    }
}
