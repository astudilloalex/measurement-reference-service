package com.alexastudillo.measurementreference;

import com.alexastudillo.measurementreference.api.CorrelationProbe;
import com.alexastudillo.measurementreference.api.Resources;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import org.jboss.jandex.Index;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class RouteInventoryTest extends Requests {
    @Test void rejectAdditionalResource() throws Exception {
        // Deliberately include a live test resource in the production index.
        valid().get(ROOT+"context-probe").then().statusCode(200);
        var spec = request().port(19001).get("/q/openapi?format=json").then().statusCode(200).extract().asString();
        var paths = new ObjectMapper().readTree(spec).required("paths");
        ResourceInventory.verify(paths);
        var extra = Index.of(Resources.class, CorrelationProbe.class);
        var error = assertThrows(AssertionError.class, () -> ResourceInventory.verify(paths, extra));
        assertTrue(error.getMessage().contains("context-probe"));
    }
}
