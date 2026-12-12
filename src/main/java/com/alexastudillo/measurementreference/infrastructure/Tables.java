package com.alexastudillo.measurementreference.infrastructure;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import java.math.BigInteger;
import java.time.Instant;
import java.util.UUID;

final class Tables {
    @MappedSuperclass static class Identity {
        @Id UUID id;
        Instant createdAt;
        String createdBy;
    }

    @Entity @Immutable @Table(name="quantity_kinds")
    static class Family extends Identity {
        String code;
        String name;
        boolean requiresValueType;
    }

    @Entity @Immutable @Table(name="measurement_units")
    static class Measure extends Identity {
        UUID quantityKindId;
        String name;
        String symbol;
        boolean isReference;
        boolean isActive;
    }

    @Entity @Immutable @Table(name="unit_codes")
    static class Spelling extends Identity {
        UUID unitId;
        String codeSystem;
        String code;
        boolean isPreferred;
        boolean isActive;
        String sourceReference;
    }

    @Entity @Immutable @Table(name="unit_conversion_rules")
    static class Rule extends Identity {
        UUID unitId;
        Instant validFrom;
        @Column(columnDefinition="numeric") BigInteger multiplierNumerator;
        @Column(columnDefinition="numeric") BigInteger offsetNumerator;
        @Column(columnDefinition="numeric") BigInteger denominator;
        String sourceReference;
    }
}
