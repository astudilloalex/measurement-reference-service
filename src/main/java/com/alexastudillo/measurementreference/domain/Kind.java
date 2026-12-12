package com.alexastudillo.measurementreference.domain;

import java.util.UUID;
import java.util.Objects;

public record Kind(UUID id, String code, String name, boolean requiresValueType, String referenceCoreCode) {
    public Kind {
        Objects.requireNonNull(id);
        Identifier.requireCore(referenceCoreCode);
    }
}
