package com.alexastudillo.measurementreference.api;

import com.alexastudillo.measurementreference.domain.*;
import com.alexastudillo.measurementreference.application.*;
import java.util.*;
import com.fasterxml.jackson.databind.*;
import jakarta.ws.rs.core.MultivaluedMap;
import java.util.stream.IntStream;

final class Inputs {
    private static final Set<String> IDENTIFIER = Set.of("system", "code");
    private static final Set<String> BATCH_ITEM = Set.of("system", "code", "expectedQuantityKind");
    private static final Set<String> CONVERSION = Set.of("from", "to", "value", "scale", "roundingMode",
        "valueType", "expectedQuantityKind");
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

    Store.Filter kindFilter() {
        return new Store.Filter(number("page", "0"), number("limit", "20"), null, true);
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

    static Identifier key(JsonNode object,String prefix) {
        fields(object, IDENTIFIER, prefix.substring(0, prefix.length()-1));
        return identifier(object, prefix);
    }

    private static void fields(JsonNode node, Set<String> allowed, String location) {
        // Unrecognized property names are untrusted input. Report the containing object only.
        for (var entry : node.properties()) {
            if (!allowed.contains(entry.getKey())) throw Problem.invalid(location);
        }
    }

    private static Identifier identifier(JsonNode object, String prefix) {
        try { return new Identifier(text(object,"system"),text(object,"code")); }
        catch (Problem ex) { throw Problem.invalid(prefix+ex.field); }
    }

    static String text(JsonNode node,String field) {
        return node.path(field).textValue();
    }

    private static String optional(JsonNode node, String name, String prefix) {
        if (!node.has(name)) return null;
        if (!node.get(name).isTextual()) throw Problem.invalid(prefix+name);
        return text(node,name);
    }

    private static String expected(JsonNode node,String prefix) {
        return kind(optional(node,"expectedQuantityKind",prefix),prefix+"expectedQuantityKind");
    }

    static List<Measurements.Item> items(JsonNode body) {
        fields(body, Set.of("items"), "body");
        var items=body.path("items");
        if (!items.isArray() || items.isEmpty() || items.size()>100) throw Problem.invalid("items");
        return IntStream.range(0,items.size()).mapToObj(i -> {
            String location = "items[" + i + "]";
            fields(items.get(i), BATCH_ITEM, location);
            var prefix = location + ".";
            return new Measurements.Item(identifier(items.get(i), prefix), expected(items.get(i), prefix));
        }).toList();
    }

    static Conversion calculation(JsonNode body) {
        for (String reserved : List.of("asOf", "sourceRuleId", "targetRuleId")) {
            if (body.has(reserved)) throw Problem.invalid(reserved);
        }
        fields(body, CONVERSION, "body");
        var scale=body.path("scale");
        if (!scale.isIntegralNumber() || !scale.canConvertToInt()) throw Problem.invalid("scale");
        return new Conversion(text(body,"value"),Precision.parse(scale.intValue(),text(body,"roundingMode")),
            optional(body,"valueType",""),expected(body,""));
    }
}
