package com.alexastudillo.measurementreference.domain;

public record Entry(Identifier identifier, Unit unit, boolean codeActive, Revision rule) {
    public Entry {
        if (rule != null) rule.verify(unit);
    }

    public boolean active() { return codeActive && unit.active(); }

    public boolean conversionAvailable() { return active() && rule != null; }
}
