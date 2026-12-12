package com.alexastudillo.measurementreference.domain;

import java.math.BigInteger;
import java.time.Instant;
import java.util.*;

public record Revision(UUID id, Instant validFrom, BigInteger a, BigInteger b, BigInteger d) {
    public Revision {
        Objects.requireNonNull(id);
        Objects.requireNonNull(validFrom);
        if (a.signum() <= 0 || d.signum() <= 0) throw new IllegalArgumentException("Nonpositive factor");
        if (List.of(a,b,d).stream().anyMatch(n -> n.abs().toString().length() > 60))
            throw new IllegalArgumentException("Oversized factor");
    }

    public static Revision at(Collection<Revision> rules, Instant instant) {
        return rules.stream().filter(r -> !r.validFrom.isAfter(instant))
            .max(Comparator.comparing(Revision::validFrom)).orElse(null);
    }

    void verify(Unit unit) {
        if (!unit.kind().requiresValueType() && b.signum() != 0) throw new IllegalArgumentException("Offset");
        if (unit.reference() && !identity()) throw new IllegalArgumentException("Invalid reference");
    }

    private boolean identity() {
        return a.equals(BigInteger.ONE) && b.signum() == 0 && d.equals(BigInteger.ONE);
    }
}
