package com.alexastudillo.measurementreference;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ApiResponseContractTest extends Requests {
    @Inject MemoryStore store;

    @Test void availability() {
        try {
            store.down=true;
            valid().get(RESOLVE+"?system=CORE&code=KG").then().statusCode(503)
                .body("code",equalTo("REFERENCE_STORE_UNAVAILABLE"));
            store.down=false;
            store.bug=true;
            valid().get(RESOLVE+"?system=CORE&code=KG").then().statusCode(500)
                .body("status",equalTo(500)).body(not(containsString("secret")));
        } finally { store.down=false; store.bug=false; }
    }

    @Test void unavailableForEveryOperation() {
        try {
            store.down=true;
            for (var route:java.util.List.of(KINDS,UNITS))
                valid().get(route).then().statusCode(503).body("code",equalTo("REFERENCE_STORE_UNAVAILABLE"));
            json(EXAMPLE).post(CONVERT).then().statusCode(503).header("Process-Id",ID);
            json("{\"items\":[{\"system\":\"CORE\",\"code\":\"X\"}]}").post(VALIDATE).then().statusCode(503)
                .body("$",not(hasKey("data")));
        } finally { store.down=false; }
    }
}
