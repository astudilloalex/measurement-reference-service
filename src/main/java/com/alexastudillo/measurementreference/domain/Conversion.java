package com.alexastudillo.measurementreference.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public record Conversion(String value, Precision precision, String valueType, String expectedKind) {
    private static final Pattern DECIMAL = Pattern.compile("-?[0-9]{1,60}(?:[.][0-9]{1,30})?");

    public record Result(String value, Identifier unit, String quantityKind, boolean rounded,
                         UUID sourceRuleId, UUID targetRuleId) {}

    public Conversion {
        checkValue(value);
        if (precision == null) throw Problem.invalid("scale");
        if (valueType != null && !Set.of("POINT", "INTERVAL").contains(valueType))
            throw Problem.invalid("valueType");
    }

    private static void checkValue(String value) {
        if (value == null || value.length() > 62) throw Problem.invalid("value");
        if (!DECIMAL.matcher(value).matches()) throw Problem.invalid("value");
        if (value.chars().filter(Character::isDigit).count() > 60) throw Problem.invalid("value");
    }

    public Result apply(Entry source, Entry target) {
        validate(source, target);
        var number = new BigDecimal(value);
        var q = BigInteger.TEN.pow(number.scale());
        var s = source.rule();
        var t = target.rule();
        // Reference quantity is referenceNumerator / (q * Ds). Keep both integers until final division.
        var referenceNumerator = s.a().multiply(number.unscaledValue()).add(offset(s).multiply(q));
        if ("POINT".equals(valueType) && referenceNumerator.signum() < 0) throw new Problem("VALUE_OUT_OF_RANGE");
        var base = q.multiply(s.d());
        var numerator = referenceNumerator.multiply(t.d()).subtract(offset(t).multiply(base));
        var denominator = base.multiply(t.a());
        var result = precision.divide(numerator, denominator);
        boolean rounded = !result.unscaledValue().multiply(denominator)
            .equals(numerator.multiply(BigInteger.TEN.pow(precision.scale())));
        return new Result(result.toPlainString(), target.identifier(), target.unit().kind().code(), rounded, s.id(), t.id());
    }

    private BigInteger offset(Revision rule) {
        return "INTERVAL".equals(valueType) ? BigInteger.ZERO : rule.b();
    }

    private void validate(Entry source, Entry target) {
        validateActivity(source, target);
        validateKind(source.unit().kind(), target.unit().kind());
        if (source.rule() == null || target.rule() == null) throw new Problem("UNSUPPORTED_CONVERSION");
    }

    private static void validateActivity(Entry source, Entry target) {
        if (source == null || target == null) throw new Problem("UNKNOWN_UNIT");
        if (!source.active() || !target.active()) throw new Problem("INACTIVE_UNIT");
    }

    private void validateKind(Kind source, Kind target) {
        if (!source.id().equals(target.id()) || expectedKind != null && !source.code().equals(expectedKind))
            throw new Problem("INCOMPATIBLE_QUANTITY_KINDS");
        if (source.requiresValueType() != (valueType != null)) throw Problem.invalid("valueType");
    }
}
