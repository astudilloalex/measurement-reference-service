package com.alexastudillo.measurementreference.application;

import com.alexastudillo.measurementreference.domain.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;
import java.time.temporal.ChronoUnit;
import java.util.stream.*;

public final class Measurements {
    private final Store store;
    private final Clock clock;

    public Measurements(Store store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public record Item(Identifier identifier, String expectedQuantityKind) {}
    public record Check(int index, Identifier identifier, boolean valid, String outcome, String quantityKind,
                        String preferredCoreCode, Boolean active) {}
    public record Batch(boolean allValid, List<Check> results) {}

    public Uni<Store.Page<Kind>> kinds(Store.Filter filter) {
        return store.kinds(filter);
    }

    public Uni<Store.Page<Entry>> units(Store.Filter filter) {
        return store.units(filter, now());
    }

    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }

    public Uni<Entry> resolve(Identifier key) {
        return store.lookup(Set.of(key), now()).map(found -> {
            if (!found.containsKey(key)) throw new Problem("UNKNOWN_UNIT");
            return found.get(key);
        });
    }

    public Uni<Conversion.Result> convert(Identifier from, Identifier to, Conversion calculation) {
        return store.lookup(Set.copyOf(List.of(from,to)),now())
            .map(found -> calculation.apply(found.get(from),found.get(to)));
    }

    public Uni<Batch> validate(List<Item> items) {
        if (items.isEmpty() || items.size() > 100) throw Problem.invalid("items");
        var keys = items.stream().map(Item::identifier).collect(Collectors.toUnmodifiableSet());
        return store.lookup(keys,now()).map(found -> {
            var results = IntStream.range(0,items.size())
                .mapToObj(i -> check(i,items.get(i),found.get(items.get(i).identifier()))).toList();
            return new Batch(results.stream().allMatch(Check::valid),results);
        });
    }

    private Check check(int index, Item item, Entry entry) {
        if (entry == null) return new Check(index,item.identifier(),false,"UNKNOWN_UNIT",null,null,null);
        var unit = entry.unit();
        var kind = unit.kind().code();
        String outcome = "VALID";
        if (!entry.active()) outcome = "INACTIVE_UNIT";
        else if (item.expectedQuantityKind() != null && !kind.equals(item.expectedQuantityKind()))
            outcome = "QUANTITY_KIND_MISMATCH";
        return new Check(index,item.identifier(),outcome.equals("VALID"),outcome,kind,unit.preferredCoreCode(),entry.active());
    }
}
