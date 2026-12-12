package com.alexastudillo.measurementreference;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ManagementAndContractTest extends Scenario {
    @Inject MemoryStore store;

    @Test void health() {
        try {
            store.down=true;
            request().port(19001).get("/q/health/live").then().statusCode(200);
            request().port(19001).get("/q/health/ready").then().statusCode(503);
        } finally { store.down=false; }
        request().port(19001).get("/q/health/ready").then().statusCode(200);
    }
}
