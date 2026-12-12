package com.alexastudillo.measurementreference.api;

import com.alexastudillo.measurementreference.domain.*;
import com.alexastudillo.measurementreference.application.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;
import com.fasterxml.jackson.databind.*;
import jakarta.ws.rs.core.MultivaluedMap;
import java.util.stream.IntStream;

final class Inputs {
    private final MultivaluedMap<String,String> params;

    Inputs(MultivaluedMap<String,String> params) { this.params=params; }

    String read(String key, String fallback) {
        var values = params.get(key);
        if (values == null) return fallback;
        if (values.size()!=1) throw Problem.invalid(key);
        return values.getFirst();
    }

    private int number(String name,String fallback) {
        var token = read(name,fallback);
        if (!token.matches("[0-9]{1,10}")) throw Problem.invalid(name);
        try { return Integer.parseInt(token); }
        catch (NumberFormatException e) { throw Problem.invalid(name); }
    }

    Store.Filter filter() {
        var active = read("isActive","true");
        if (!Set.of("true","false").contains(active)) throw Problem.invalid("isActive");
        return new Store.Filter(number("page","0"),number("limit","20"),
            kind(read("quantityKind",null),"quantityKind"),Boolean.parseBoolean(active));
    }

    private static String kind(String value,String field) {
        if (value!=null && !value.matches("[A-Z][A-Z0-9_]{0,63}")) throw Problem.invalid(field);
        return value;
    }
}
