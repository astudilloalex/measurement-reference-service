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
}
