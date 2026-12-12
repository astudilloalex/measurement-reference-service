package com.alexastudillo.measurementreference.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

public record Precision(int scale, RoundingMode mode) {
    public Precision {
        if (scale < 0 || scale > 30) throw Problem.invalid("scale");
        if (mode == null) throw Problem.invalid("roundingMode");
    }

    public static Precision parse(int scale, String token) {
        try {
            return new Precision(scale, RoundingMode.valueOf(token));
        } catch (IllegalArgumentException | NullPointerException error) {
            throw Problem.invalid("roundingMode");
        }
    }

    BigDecimal divide(BigInteger numerator, BigInteger denominator) {
        try {
            return new BigDecimal(numerator).divide(new BigDecimal(denominator), scale, mode);
        } catch (ArithmeticException error) {
            throw new Problem("ROUNDING_REQUIRED");
        }
    }
}
