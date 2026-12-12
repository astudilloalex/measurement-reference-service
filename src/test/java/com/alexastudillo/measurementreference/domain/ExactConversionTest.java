package com.alexastudillo.measurementreference.domain;

import java.math.BigInteger;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.math.BigInteger.*;
import static org.junit.jupiter.api.Assertions.*;

class ExactConversionTest {
    private final Map<Identifier, Entry> catalog = Fixture.catalog();

    @Test void roundingIsDeferredUntilTheRequestedScale() {
        var minute = catalog.get(new Identifier("CORE", "MIN"));
        var hour = catalog.get(new Identifier("CORE", "HUR"));
        var rounded = new Conversion("1", Precision.parse(4, "HALF_UP"), null, null).apply(minute, hour);
        assertEquals("0.0167", rounded.value());
        assertTrue(rounded.rounded());
        var exact = new Conversion("90", Precision.parse(2, "UNNECESSARY"), null, null).apply(minute, hour);
        assertEquals("1.50", exact.value());
        assertFalse(exact.rounded());
        var impossible = new Conversion("1", Precision.parse(4, "UNNECESSARY"), null, null);
        assertEquals("ROUNDING_REQUIRED", assertThrows(Problem.class, () -> impossible.apply(minute, hour)).getMessage());
    }

    @Test void precisionRejectsMissingOrInvalidChoicesWithoutApplyingDefaults() {
        for (String mode : new String[] {null, "", "half_up", "UP ", "OTHER"}) {
            var problem = assertThrows(Problem.class, () -> Precision.parse(0, mode));
            assertEquals("roundingMode", problem.field);
        }
        for (int scale : new int[] {-1, 31, Integer.MAX_VALUE}) {
            var problem = assertThrows(Problem.class, () -> Precision.parse(scale, "DOWN"));
            assertEquals("scale", problem.field);
        }
    }

    @Test void maximalCoefficientsSurviveARecurringIntermediateWithoutPrecisionLoss() {
        var maximum = TEN.pow(60).subtract(ONE);
        var denominator = maximum.subtract(TWO);
        var first = speed("A", maximum, denominator);
        var second = speed("B", maximum.divide(BigInteger.valueOf(3)), denominator);
        var input = "9".repeat(60);
        var result = new Conversion(input, Precision.parse(30, "UNNECESSARY"), null, "SPEED").apply(first, second);
        assertEquals("2" + "9".repeat(59) + "7." + "0".repeat(30), result.value());
        assertFalse(result.rounded());
        assertEquals(first.rule().id(), result.sourceRuleId());
        assertEquals(second.rule().id(), result.targetRuleId());
    }

    @Test void writtenZerosCountTowardBothLimitsAndNegativeZeroIsCanonical() {
        var unit = catalog.get(new Identifier("CORE", "EA"));
        String zero = "-" + "0".repeat(30) + "." + "0".repeat(30);
        var exact = new Conversion(zero, Precision.parse(30, "UNNECESSARY"), null, null).apply(unit, unit);
        assertEquals("0." + "0".repeat(30), exact.value());
        assertFalse(exact.rounded());
        var rounded = new Conversion("-0.0001", Precision.parse(2, "DOWN"), null, null).apply(unit, unit);
        assertEquals("0.00", rounded.value());
        assertTrue(rounded.rounded());
        for (String text : new String[] {null, "", "Infinity", "1\n", "1" + zero.substring(1),
                "0." + "0".repeat(31), "0".repeat(100_000)}) {
            var error = assertThrows(Problem.class, () -> new Conversion(text, Precision.parse(0, "UP"), null, null));
            assertEquals("value", error.field);
        }
    }

    private Entry speed(String code, BigInteger multiplier, BigInteger denominator) {
        var kind = catalog.get(new Identifier("CORE", "KMH")).unit().kind();
        var unit = new Unit(UUID.randomUUID(), kind, code, code, null, true, false);
        var rule = new Revision(UUID.randomUUID(), Fixture.DATE, multiplier, ZERO, denominator);
        return new Entry(new Identifier("CORE", code), unit, true, rule);
    }
}
