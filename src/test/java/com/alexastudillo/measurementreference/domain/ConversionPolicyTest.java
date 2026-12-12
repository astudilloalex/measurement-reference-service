package com.alexastudillo.measurementreference.domain;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConversionPolicyTest {
    private final Map<Identifier, Entry> catalog = Fixture.catalog();

    private Entry get(String code) {
        return catalog.get(new Identifier("CORE", code));
    }

    @Test void pointsAndIntervalsAreInverseUnderDifferentTransforms() {
        var point = new Conversion("20", Precision.parse(0, "UNNECESSARY"), "POINT", "TEMPERATURE");
        var interval = new Conversion("20", Precision.parse(0, "UNNECESSARY"), "INTERVAL", "TEMPERATURE");
        var celsius = get("CEL");
        var fahrenheit = get("FAH");
        assertEquals("68", point.apply(celsius, fahrenheit).value());
        assertEquals("36", interval.apply(celsius, fahrenheit).value());
        var inversePoint = new Conversion("68", Precision.parse(0, "UNNECESSARY"), "POINT", null);
        var inverseInterval = new Conversion("36", Precision.parse(0, "UNNECESSARY"), "INTERVAL", null);
        assertEquals("20", inversePoint.apply(fahrenheit, celsius).value());
        assertEquals("20", inverseInterval.apply(fahrenheit, celsius).value());
    }

    @Test void absoluteZeroIsCheckedBeforeRoundingEvenWhenUnitDoesNotChange() {
        var zero = new Conversion("0", Precision.parse(2, "UNNECESSARY"), "POINT", "TEMPERATURE");
        var kelvin = get("KEL");
        assertEquals("-273.15", zero.apply(kelvin, get("CEL")).value());
        assertEquals("-459.67", zero.apply(kelvin, get("FAH")).value());
        var below = new Conversion("-0.000000000000000000000000000001", Precision.parse(0, "DOWN"), "POINT", null);
        rejects(below, kelvin, kelvin, "VALUE_OUT_OF_RANGE");
        var missing = new Conversion("0", Precision.parse(0, "DOWN"), null, null);
        assertEquals("valueType", assertThrows(Problem.class, () -> missing.apply(kelvin, kelvin)).field);
        assertEquals("valueType", assertThrows(Problem.class, () ->
            new Conversion("0", Precision.parse(0, "DOWN"), "point", null)).field);
    }

    @Test void equalLabelsAndTransformsDoNotAuthorizeDistinctSemanticFamilies() {
        var energy = get("JOU");
        var other = new Kind(UUID.randomUUID(), "ENERGY", "Energy", false, "JOU");
        var unit = new Unit(UUID.randomUUID(), other, "JOU", "joule", "J", true, true);
        var duplicate = new Entry(new Identifier("EXTERNAL", "JOU"), unit, true, energy.rule());
        var amount = new Conversion("2", Precision.parse(0, "DOWN"), null, "ENERGY");
        rejects(amount, energy, duplicate, "INCOMPATIBLE_QUANTITY_KINDS");
        rejects(amount, get("KG"), get("KGM"), "INCOMPATIBLE_QUANTITY_KINDS");
        assertThrows(NullPointerException.class, () -> new Kind(null, "ENERGY", "Energy", false, "JOU"));
    }

    @Test void precedenceSurvivesAliasesMissingRulesAndInactiveHistory() {
        var kg = get("KG");
        var missing = new Entry(kg.identifier(), kg.unit(), true, null);
        var inactive = new Entry(kg.identifier(), kg.unit(), false, null);
        var amount = new Conversion("1", Precision.parse(0, "DOWN"), null, "MASS");
        rejects(amount, inactive, null, "UNKNOWN_UNIT");
        rejects(amount, get("JOU"), inactive, "INACTIVE_UNIT");
        rejects(amount, missing, get("JOU"), "INCOMPATIBLE_QUANTITY_KINDS");
        rejects(amount, kg, missing, "UNSUPPORTED_CONVERSION");
        rejects(amount, missing, missing, "UNSUPPORTED_CONVERSION");
        var alias = amount.apply(get("KGM"), kg);
        assertEquals(kg.identifier(), alias.unit());
        assertEquals(alias.sourceRuleId(), alias.targetRuleId());
    }

    private void rejects(Conversion conversion, Entry source, Entry target, String code) {
        assertEquals(code, assertThrows(Problem.class, () -> conversion.apply(source, target)).getMessage());
    }
}
