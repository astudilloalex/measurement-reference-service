package com.alexastudillo.measurementreference.domain;

import java.util.regex.Pattern;

public record Identifier(String system, String code) {
    private static final Pattern CORE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]{0,15}");

    public Identifier {
        if (!valid(system, 32)) throw Problem.invalid("system");
        if (!valid(code, 255)) throw Problem.invalid("code");
        if (system.equals("CORE")) requireCore(code);
    }

    static void requireCore(String value) {
        if (value == null || !CORE.matcher(value).matches()) throw Problem.invalid("code");
    }

    private static boolean valid(String s, int max) {
        if (s == null || s.isEmpty()) return false;
        if (s.codePointCount(0, s.length()) > max) return false;
        return validCharacters(s);
    }

    private static boolean validCharacters(String s) {
        return !edge(s.codePointAt(0)) && !edge(s.codePointBefore(s.length()))
            && s.codePoints().noneMatch(Identifier::forbidden);
    }

    private static boolean forbidden(int point) {
        return Character.isISOControl(point) || Character.getType(point) == Character.SURROGATE;
    }

    private static boolean edge(int point) {
        return Character.isWhitespace(point) || Character.isSpaceChar(point);
    }
}
