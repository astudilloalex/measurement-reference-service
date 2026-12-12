package com.alexastudillo.measurementreference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.*;
import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.hamcrest.Matchers.equalTo;

@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PublishedSchemaTest extends Requests {
    private final ObjectMapper mapper = new ObjectMapper();
    private JsonNode document;
    private PublishedSchemas schemas;

    @BeforeAll void loadDocument() throws IOException {
        var json = request().port(19001).get("/q/openapi?format=json").then().statusCode(200).extract().asString();
        document = mapper.readTree(json);
        schemas = new PublishedSchemas(document);
    }

    private ObjectNode key(String system, String code) {
        return mapper.createObjectNode().put("system", system).put("code", code);
    }

    private void rejects(String schema, JsonNode input) {
        var target = document.at("/components/schemas/" + schema);
        var errors = schemas.compile(target).validate(input);
        assertFalse(errors.isEmpty(), () -> schema + " incorrectly accepted " + input);
    }

    @Test void rejectLongCore() {
        rejects("UnitIdentifier", key("CORE", "X".repeat(17)));
    }

    @Test void rejectInvalidCore() {
        rejects("UnitIdentifier", key("CORE", "m/s"));
    }

    @Test void rejectSpaceAndControls() {
        assertAll(List.of(" kg", "kg ", "kg\u00a0", "\u2002kg", "kg\n", "k\tg", "k\u0080g")
            .stream().map(code -> () -> rejects("UnitIdentifier", key("UCUM_CS",code))));
    }

    @Test void rejectBadSystem() {
        rejects("UnitIdentifier", key(" UCUM_CS","kg"));
    }

    @Test void rejectInvalidBatchEntry() {
        var body = mapper.createObjectNode();
        body.putArray("items").add(key("CORE","[lb_av]"));
        rejects("BatchRequest", body);
    }

    @Test void rejectBadTarget() throws IOException {
        ObjectNode body = (ObjectNode) mapper.readTree(EXAMPLE);
        body.set("to", key("CORE","K G"));
        rejects("ConversionRequest", body);
    }

    @Test void rejectReservedFields() {
        assertAll(List.of("asOf", "sourceRuleId", "targetRuleId").stream().map(name -> () -> {
            ObjectNode body = (ObjectNode) mapper.readTree(EXAMPLE);
            body.put(name,"ignored");
            json(body.toString()).post(CONVERT).then().statusCode(400).body("errors[0].field",equalTo(name));
            rejects("ConversionRequest", body);
        }));
    }

    @Test void queryConstraints() {
        var resolution = document.path("paths").path(RESOLVE).path("get");
        assertEquals("#/components/schemas/UnitIdentifier",resolution.at("/x-query-schema/$ref").asText());
    }

    @Test void invalidActors() {
        var actor = schemas.compile(document.at("/components/parameters/UserId/schema"));
        assertFalse(actor.validate(mapper.getNodeFactory().textNode("actor, second")).isEmpty());
    }

    @Test void responseErrorsAreMatchedToStatus() {
        var error = document.at("/components/responses/404/content/application~1json/schema");
        assertFalse(schemas.compile(error).validate(mapper.createObjectNode().put("status",404).put("code","INTERNAL_ERROR")).isEmpty());
    }

    @Test void rejectBadKindWithTerminator() {
        var pattern = document.at("/components/schemas/ConversionRequest/properties/expectedQuantityKind");
        assertFalse(schemas.compile(pattern).validate(mapper.getNodeFactory().textNode("MASS\n")).isEmpty());
    }

    @Test void forbidUnknownNestedFields() {
        json(EXAMPLE.replace("\"MIN\"","\"MIN\",\"asOf\":null")).post(CONVERT).then().statusCode(400);
    }

    @Test void unexpectedBatchField() {
        json("{\"items\":[{\"system\":\"CORE\",\"code\":\"KG\",\"targetRuleId\":null}]}").post(VALIDATE).then().statusCode(400);
    }

    @Test void unrelatedUnitFiltersAreIgnoredByKinds() {
        valid().get(KINDS+"?quantityKind=&isActive=no").then().statusCode(200);
    }
    @Test void jsonMemberNamesDoNotLeak() throws Exception {
        var sensitive = "untrusted-member-key";
        ObjectNode convert = (ObjectNode) mapper.readTree(EXAMPLE);
        convert.putNull(sensitive);
        safeError(CONVERT, convert, "body");
        var batch = mapper.createObjectNode();
        batch.putArray("items").add(key("CORE", "KG"));
        batch.putNull(sensitive);
        safeError(VALIDATE, batch, "body");
    }

    private void safeError(String route, ObjectNode body, String field) {
        var response = json(body.toString()).post(route).then().statusCode(400)
            .body("code", equalTo("validation-error"), "errors[0].field", equalTo(field)).extract();
        assertFalse(response.asString().contains("untrusted-member-key"));
    }

    @Test void rejectNullReservation() throws Exception {
        for (String field : List.of("asOf", "sourceRuleId", "targetRuleId")) {
            var input = ((ObjectNode) mapper.readTree(EXAMPLE)).putNull(field);
            safeError(CONVERT, input, field);
            rejects("ConversionRequest", input);
        }
    }

    @Test void bothGetParametersRejectMalformedScalars() {
        var list = document.path("paths").path(RESOLVE).at("/get/parameters");
        for (var param : list) {
            if (!"query".equals(param.path("in").asText())) continue;
            var scalar = schemas.compile(param.required("schema"));
            assertFalse(scalar.validate(mapper.getNodeFactory().textNode(" trailing ")).isEmpty());
            assertFalse(scalar.validate(mapper.getNodeFactory().textNode("bad\u0003code")).isEmpty());
        }
    }

    @Test void enforceCoreInResponses() {
        var example = document.path("paths").path(RESOLVE)
            .at("/get/responses/200/content/application~1json/example/data");
        ObjectNode unit = example.deepCopy();
        rejects("ResolvedUnit",unit.put("preferredCoreCode","m/s"));
    }

    @Test void rejectUnknownResponseMembers() {
        var response = document.path("paths").path(UNITS).at("/get/responses/200/content/application~1json/example");
        ObjectNode page = response.deepCopy();
        rejects("listUnitsResponse", page.put("extra", true));
    }

    @Test void externalIdentifiersPreservePunctuationAndUnicode() throws Exception {
        for (var code : List.of("m/s", "[lb_av]", "[mi_i]", "[degF]", "km/h")) {
            roundTrip(key("UCUM_CS", code), 200);
        }
        roundTrip(key("external", "°C ≤ 1 [🔬]/unit"), 404);
        roundTrip(key("external", "🔬".repeat(255)), 404);
        roundTrip(key("CORE", "X".repeat(16)), 404);
    }

    private void roundTrip(ObjectNode identifier, int status) throws Exception {
        var schema = schemas.compile(document.at("/components/schemas/UnitIdentifier"));
        assertTrue(schema.validate(identifier).isEmpty(), identifier::toString);
        var lookup = valid().queryParam("system",identifier.get("system").asText())
            .queryParam("code",identifier.get("code").asText()).get(RESOLVE);
        assertEquals(status,lookup.statusCode(), identifier::toString);
        var batch = mapper.createObjectNode();
        batch.putArray("items").add(identifier);
        var results = json(batch.toString()).post(VALIDATE).then().statusCode(200).extract().asString();
        assertEquals(identifier,mapper.readTree(results).at("/data/results/0/identifier"));
        var conversion = (ObjectNode) mapper.readTree(EXAMPLE);
        conversion.set("from",identifier);
        conversion.set("to",identifier);
        if ("[degF]".equals(identifier.get("code").asText())) conversion.put("valueType", "INTERVAL");
        json(conversion.toString()).post(CONVERT).then().statusCode(status);
    }

    @Test void malformedIdentifiersFailAcrossAllOperations() throws Exception {
        for (var input : List.of(key("CORE","A".repeat(17)),key("CORE","[a]"),key("CORE","a/b"),
                key("UCUM_CS","m/s "),key("UCUM_CS"," kg"),key("UCUM_CS","k\tg"),key("UCUM_CS","m\u00a0"),
                key("foreign","a".repeat(256)),key("CORE ","KG"),key("a".repeat(33),"g"))) {
            malformed(input);
        }
    }

    private void malformed(ObjectNode input) throws Exception {
        rejects("UnitIdentifier",input);
        valid().queryParam("system",input.get("system").asText())
            .queryParam("code",input.get("code").asText()).get(RESOLVE)
            .then().statusCode(400).body("code",equalTo("validation-error"));
        var batch = mapper.createObjectNode();
        batch.putArray("items").add(input);
        rejects("BatchRequest",batch);
        json(batch.toString()).post(VALIDATE).then().statusCode(400).body("code",equalTo("validation-error"));
        for (String field : List.of("from","to")) {
            var conversion = (ObjectNode) mapper.readTree(EXAMPLE);
            conversion.set(field,input);
            rejects("ConversionRequest",conversion);
            json(conversion.toString()).post(CONVERT).then().statusCode(400).body("code",equalTo("validation-error"));
        }
    }

    @Test void strictEndOfToken() {
        for (var property : List.of("value", "expectedQuantityKind")) {
            var schema = document.at("/components/schemas/ConversionRequest/properties/" + property);
            var token = property.equals("value") ? "1.0\n" : "MASS\n";
            assertFalse(java.util.regex.Pattern.compile(schema.path("pattern").asText()).matcher(token).find());
        }
    }
}
