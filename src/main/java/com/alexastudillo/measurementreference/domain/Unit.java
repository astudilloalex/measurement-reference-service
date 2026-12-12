package com.alexastudillo.measurementreference.domain;

import java.util.UUID;

public record Unit(UUID id, Kind kind, String preferredCoreCode, String name, String symbol,
                   boolean active, boolean reference) {
    public Unit {
        Identifier.requireCore(preferredCoreCode);
    }
}
