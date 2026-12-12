package com.alexastudillo.measurementreference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.restassured.response.Response;
import java.io.IOException;
import java.util.*;

import static com.alexastudillo.measurementreference.Scenario.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise the published OpenAPI examples and the schema subset used by this service. */
final class ApiContract {
    private static final Map<String,String> OPERATIONS = Map.of(
        KINDS, "listQuantityKinds", UNITS, "listUnits", RESOLVE, "resolveUnit",
        VALIDATE, "validateUnits", CONVERT, "convertMeasurement");
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Scenario http;
    private final ObjectNode document;

    ApiContract(Scenario http, String spec) throws IOException {
        this.http = http;
        this.document = (ObjectNode) JSON.readTree(spec);
    }

    void verify() throws IOException {
        routes(document.path("paths"));
        rejectDrift();
        verifyInputs();
        verifyErrors();
        for (var path : OPERATIONS.keySet()) {
            var operation = operation(path);
            var response = exampleRequest(path, operation);
            var actual = check(operation, 200, response);
            assertEquals(media(operation.at("/responses/200")).required("example"), actual, path);
            check(operation, 400, http.request().request(method(path), path));
        }
        check(operation(UNITS), 200, http.valid().get(UNITS+"?page=100"));
        check(operation(RESOLVE), 404, http.valid().get(RESOLVE+"?system=CORE&code=X"));
        check(operation(VALIDATE), 400, http.json("{\"items\":[{}]}").post(VALIDATE));
        check(operation(CONVERT), 422, http.json(EXAMPLE.replace("90","1")).post(CONVERT));
    }

    private String method(String path) {
        return path.equals(VALIDATE) || path.equals(CONVERT) ? "post" : "get";
    }

    private JsonNode operation(String path) {
        return document.path("paths").path(path).path(method(path));
    }

    private Set<String> names(JsonNode object) {
        return object.properties().stream().map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
    }

    private void routes(JsonNode paths) {
        assertEquals(OPERATIONS.keySet(), names(paths));
        OPERATIONS.forEach((path,id) -> {
            var route = paths.path(path);
            assertEquals(Set.of(method(path)), names(route), path);
            var operation = route.path(method(path));
            assertEquals(id, operation.path("operationId").asText());
            var headers = new HashSet<String>();
            for (var node : operation.path("parameters")) {
                var field = resolve(node);
                if (!field.path("in").asText().equals("header")) continue;
                assertTrue(field.path("required").asBoolean());
                assertTrue(headers.add(field.path("name").asText()));
            }
            assertEquals(Set.of("Process-Id", "User-Id"), headers);
        });
    }

    private void rejectDrift() {
        ObjectNode extra = document.path("paths").deepCopy();
        extra.putObject(ROOT+"unexpected");
        assertThrows(AssertionError.class, () -> routes(extra));
        ObjectNode missing = document.path("paths").deepCopy();
        ((ArrayNode) missing.path(RESOLVE).at("/get/parameters")).remove(0);
        assertThrows(AssertionError.class, () -> routes(missing));
        var success = media(operation(CONVERT).at("/responses/200"));
        ObjectNode corrupt = success.path("example").deepCopy();
        ((ObjectNode) corrupt.path("data")).put("value", 1.5);
        assertThrows(AssertionError.class, () -> validate(success.path("schema"), corrupt));
        assertThrows(AssertionError.class, () -> validate(success.path("schema"), corrupt.path("data")));
    }

    private Response exampleRequest(String path, JsonNode operation) {
        if (operation.has("requestBody")) {
            var content = media(operation.path("requestBody"));
            var example = content.required("example");
            validate(content.required("schema"), example);
            return http.json(example.toString()).post(path);
        }
        var request = http.valid();
        for (var param : operation.path("parameters")) {
            if (!"query".equals(param.path("in").asText())) continue;
            assertTrue(param.has("example"), "Missing query example for " + param.path("name"));
            validate(param.required("schema"), param.get("example"));
            request.queryParam(param.get("name").asText(), param.get("example").asText());
        }
        return request.get(path);
    }

    private JsonNode check(JsonNode operation, int status, Response response) throws IOException {
        assertEquals(status, response.statusCode(), response.asString());
        assertTrue(response.contentType().startsWith("application/json"));
        var actual = JSON.readTree(response.asString());
        assertEquals(status, actual.path("status").intValue());
        var content = media(operation.path("responses").required(String.valueOf(status)));
        validate(content.required("schema"), content.required("example"));
        validate(content.required("schema"), actual);
        return actual;
    }

    private JsonNode media(JsonNode node) {
        return resolve(node).path("content").required("application/json");
    }

    private JsonNode resolve(JsonNode node) {
        if (!node.has("$ref")) return node;
        return document.at(node.get("$ref").asText().substring(1));
    }

    private void validate(JsonNode source, JsonNode value) {
        var schema = resolve(source);
        if (schema.has("enum")) assertTrue(schema.get("enum").valueStream().anyMatch(value::equals), value.toString());
        switch (schema.path("type").asText()) {
            case "object" -> object(schema, value);
            case "array" -> array(schema, value);
            default -> primitive(schema, value);
        }
    }

    private void object(JsonNode schema, JsonNode value) {
        assertTrue(value.isObject());
        for (var field : schema.path("required")) {
            assertTrue(value.hasNonNull(field.asText()), "Missing " + field);
        }
        for (var entry : value.properties()) {
            validate(schema.path("properties").required(entry.getKey()), entry.getValue());
        }
    }

    private void array(JsonNode schema, JsonNode value) {
        assertTrue(value.isArray());
        assertTrue(value.size() >= schema.path("minItems").asInt(0));
        assertTrue(value.size() <= schema.path("maxItems").asInt(Integer.MAX_VALUE));
        for (var item : value) validate(schema.required("items"), item);
    }

    private void primitive(JsonNode schema, JsonNode value) {
        switch (schema.path("type").asText()) {
            case "boolean" -> assertTrue(value.isBoolean());
            case "integer" -> {
                assertTrue(value.isIntegralNumber());
                assertTrue(value.longValue() >= schema.path("minimum").asLong(Long.MIN_VALUE));
                assertTrue(value.longValue() <= schema.path("maximum").asLong(Long.MAX_VALUE));
            }
            case "string" -> string(schema, value);
            default -> fail("Unknown schema " + schema);
        }
    }

    private void string(JsonNode schema, JsonNode value) {
        assertTrue(value.isTextual(), value.toString());
        String text = value.textValue();
        int length = text.codePointCount(0, text.length());
        assertTrue(length >= schema.path("minLength").asInt(0));
        assertTrue(length <= schema.path("maxLength").asInt(Integer.MAX_VALUE));
        if (schema.has("pattern")) assertTrue(text.matches(schema.get("pattern").asText()));
        if ("uuid".equals(schema.path("format").asText())) assertEquals(UUID.fromString(text).toString(), text);
    }

    private void verifyInputs() {
        var schemas = document.at("/components/schemas");
        var batch = schemas.at("/BatchRequest/properties/items");
        assertEquals(1, batch.path("minItems").asInt());
        assertEquals(100, batch.path("maxItems").asInt());
        var conversion = schemas.at("/ConversionRequest/properties");
        assertEquals(0, conversion.at("/scale/minimum").asInt(-1));
        assertEquals(30, conversion.at("/scale/maximum").asInt());
        for (var mode : java.math.RoundingMode.values()) {
            assertTrue(conversion.at("/roundingMode/enum").valueStream().anyMatch(n -> mode.name().equals(n.asText())));
        }
        var decimal = conversion.at("/value/pattern").asText();
        assertTrue("-3.25".matches(decimal));
        assertFalse(("9".repeat(60)+".0").matches(decimal));
        assertEquals(32, schemas.at("/UnitIdentifier/properties/system/maxLength").asInt());
        assertEquals(255, schemas.at("/UnitIdentifier/properties/code/maxLength").asInt());
        assertEquals(128, document.at("/components/parameters/UserId/schema/maxLength").asInt());
    }

    private void verifyErrors() {
        var responses = document.at("/components/responses");
        for (String status : List.of("400","404","405","415","422","500","503")) {
            assertEquals("uuid", responses.path(status).at("/headers/Process-Id/schema/format").asText());
            var content = media(responses.path(status));
            validate(content.required("schema"), content.required("example"));
        }
        assertEquals("items[0].system", media(responses.path("400")).at("/example/errors/0/field").asText());
    }

}
