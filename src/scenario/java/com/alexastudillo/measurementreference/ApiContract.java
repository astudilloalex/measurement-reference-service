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

/** Exercise the published OpenAPI examples and the published JSON Schemas. */
final class ApiContract {
    private static final Map<String,String> OPERATIONS = Map.of(
        KINDS, "listQuantityKinds", UNITS, "listUnits", RESOLVE, "resolveUnit",
        VALIDATE, "validateUnits", CONVERT, "convertMeasurement");
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Scenario http;
    private final PublishedSchemas schemas;
    private final ObjectNode document;

    ApiContract(Scenario http, String spec) throws IOException {
        this.http = http;
        this.document = (ObjectNode) JSON.readTree(spec);
        this.schemas = new PublishedSchemas(document);
    }

    void verify() throws IOException {
        routes(document.path("paths"));
        ResourceInventory.verify(document.path("paths"));
        rejectDrift();
        rejectWireDrift();
        verifyInputs();
        verifyErrors();
        rejectedRequests();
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
                var name = field.path("name").asText();
                assertTrue(headers.add(name));
                validate(field.required("schema"),JSON.getNodeFactory().textNode(name.equals("Process-Id") ? ID : "test-actor"));
            }
            assertEquals(Set.of("Process-Id", "User-Id"), headers);
        });
    }

    private void rejectDrift() {
        ObjectNode absent = document.path("paths").deepCopy();
        absent.remove(KINDS);
        assertThrows(AssertionError.class, () -> routes(absent));
        ObjectNode renamed = document.path("paths").deepCopy();
        var resolve = (ObjectNode) renamed.path(RESOLVE);
        resolve.set("post", resolve.remove("get"));
        assertThrows(AssertionError.class, () -> routes(renamed));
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

    private void rejectWireDrift() {
        var page = media(operation(UNITS).at("/responses/200"));
        ObjectNode counts = page.required("example").deepCopy();
        counts.put("totalPages", 3.0);
        var result = media(operation(CONVERT).at("/responses/200"));
        ObjectNode conversion = result.required("example").deepCopy();
        ((ObjectNode) conversion.required("data")).put("sourceRuleId", ID.toUpperCase(Locale.ROOT));
        assertAll(
            () -> assertThrows(AssertionError.class, () -> validate(page.required("schema"), counts), "Floating page count"),
            () -> assertThrows(AssertionError.class, () -> validate(result.required("schema"), conversion), "Uppercase rule ID"));
    }

    private void rejectedRequests() throws IOException {
        var resolver = operation(RESOLVE);
        var badCode = JSON.createObjectNode().put("system","CORE").put("code","m/s");
        assertThrows(AssertionError.class, () -> validate(resolver.required("x-query-schema"),badCode));
        check(resolver,400,http.valid().queryParam("system","CORE").queryParam("code","m/s").get(RESOLVE));

        var batch = JSON.createObjectNode();
        batch.putArray("items").add(badCode);
        rejectedBody(VALIDATE, batch);
        var conversion = (ObjectNode) JSON.readTree(EXAMPLE);
        rejectedBody(CONVERT, conversion.putNull("asOf"));
    }

    private void rejectedBody(String path, JsonNode body) throws IOException {
        var operation = operation(path);
        var schema = media(operation.path("requestBody")).required("schema");
        assertThrows(AssertionError.class, () -> validate(schema,body));
        check(operation,400,http.json(body.toString()).post(path));
    }

    private Response exampleRequest(String path, JsonNode operation) {
        if (operation.has("requestBody")) {
            var content = media(operation.path("requestBody"));
            var example = content.required("example");
            validate(content.required("schema"), example);
            return http.json(example.toString()).post(path);
        }
        var request = http.valid();
        var query = JSON.createObjectNode();
        for (var param : operation.path("parameters")) {
            if (!"query".equals(param.path("in").asText())) continue;
            assertTrue(param.has("example"), "Missing query example for " + param.path("name"));
            validate(param.required("schema"), param.get("example"));
            query.set(param.get("name").asText(), param.get("example"));
            request.queryParam(param.get("name").asText(), param.get("example").asText());
        }
        if (path.equals(RESOLVE)) validate(operation.required("x-query-schema"), query);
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
        var errors = schemas.compile(source).validate(value);
        assertTrue(errors.isEmpty(), errors::toString);
        verifyWireFormat(value);
    }

    // JSON Schema accepts 3.0 as an integer and UUIDs in either case.
    // Preserve the service's stricter serialization guarantees.
    private void verifyWireFormat(JsonNode value) {
        assertFalse(value.isFloatingPointNumber(), "Expected an integer token or decimal string");
        for (var field : List.of("sourceRuleId", "targetRuleId")) {
            if (value.has(field)) {
                var id = value.get(field).asText();
                assertEquals(UUID.fromString(id).toString(), id);
            }
        }
        value.forEach(this::verifyWireFormat);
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
