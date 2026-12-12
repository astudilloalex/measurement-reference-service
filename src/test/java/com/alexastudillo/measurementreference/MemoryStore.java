package com.alexastudillo.measurementreference;

import com.alexastudillo.measurementreference.domain.*;
import com.alexastudillo.measurementreference.application.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import jakarta.enterprise.inject.Alternative;
import jakarta.annotation.Priority;
import jakarta.inject.Singleton;

@Singleton @Alternative @Priority(1)
public class MemoryStore implements Store {
    final Map<Identifier,Entry> data = Fixture.catalog();
    final AtomicInteger calls = new AtomicInteger();
    volatile boolean down;
    volatile boolean bug;
    volatile int size;
    volatile Instant instant;

    public MemoryStore() {
        var kg = data.get(new Identifier("CORE","KG"));
        var alias = new Identifier("CORE","OLD");
        data.put(alias,new Entry(alias,kg.unit(),false,kg.rule()));
        var bare = new Identifier("CORE","BARE");
        data.put(bare,new Entry(bare,kg.unit(),true,null));
        var key = new Identifier("CORE","RETIRED");
        var unit = new Unit(UUID.randomUUID(),kg.unit().kind(),"RETIRED","retired",null,false,false);
        data.put(key,new Entry(key,unit,true,null));
    }

    <T> Uni<T> result(T value) {
        if (bug) return Uni.createFrom().failure(new IllegalStateException("sensitive-test-secret"));
        if (down) return Uni.createFrom().failure(new Problem("REFERENCE_STORE_UNAVAILABLE"));
        return Uni.createFrom().item(value);
    }

    public Uni<Boolean> ready() { return result(true); }

    public Uni<Map<Identifier,Entry>> lookup(Set<Identifier> keys, Instant now) {
        calls.incrementAndGet();
        size=keys.size();
        instant=now;
        return result(keys.stream().filter(data::containsKey).collect(Collectors.toMap(k->k,k->effective(data.get(k),now))));
    }

    Entry effective(Entry e, Instant now) {
        return e.rule()!=null && e.rule().validFrom().isAfter(now)
            ? new Entry(e.identifier(),e.unit(),e.codeActive(),null) : e;
    }

    <T> Uni<Page<T>> page(List<T> list,Filter f) {
        return result(new Page<>(list.stream().skip(f.offset()).limit(f.limit()).toList(),list.size(),f.limit()));
    }

    public Uni<Page<Entry>> units(Filter f,Instant now) {
        return page(data.values().stream().filter(e->e.identifier().equals(new Identifier("CORE",e.unit().preferredCoreCode())))
            .filter(e->f.kind()==null || f.kind().equals(e.unit().kind().code())).filter(e->e.active()==f.active())
            .sorted(Comparator.comparing((Entry e)->e.unit().kind().code()).thenComparing(e->e.identifier().code()))
            .map(e->effective(e,now)).toList(),f);
    }

    public Uni<Page<Kind>> kinds(Filter f) {
        return page(data.values().stream().map(e->e.unit().kind()).distinct().sorted(Comparator.comparing(Kind::code)).toList(),f);
    }
}
