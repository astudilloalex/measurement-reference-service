package com.alexastudillo.measurementreference.domain;

public final class Problem extends RuntimeException {
    public final String field;

    public Problem(String code) {
        this(code, null);
    }

    private Problem(String code, String field) {
        super(code);
        this.field = field;
    }

    public static Problem invalid(String field) {
        return new Problem("validation-error", field);
    }
}
