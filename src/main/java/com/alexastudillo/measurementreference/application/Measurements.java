package com.alexastudillo.measurementreference.application;

import com.alexastudillo.measurementreference.domain.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;
import java.time.temporal.ChronoUnit;
import java.util.stream.*;

public record Measurements(Store store, Clock clock) {
    public record Item(Identifier identifier, String expectedQuantityKind) {}
    public record Check(int index, Identifier identifier, boolean valid, String outcome, String quantityKind,
                        String preferredCoreCode, Boolean active) {}
    public record Batch(boolean allValid, List<Check> results) {}

    public Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }

    public Uni<Entry> resolve(Identifier key) {
        return store.lookup(Set.of(key), now()).map(found -> {
            if (!found.containsKey(key)) throw new Problem("UNKNOWN_UNIT");
            return found.get(key);
        });
    }
}
