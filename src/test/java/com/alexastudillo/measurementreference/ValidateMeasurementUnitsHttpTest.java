package com.alexastudillo.measurementreference;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ValidateMeasurementUnitsHttpTest extends Requests {
    @Inject MemoryStore store;

    @Test void boundedBatches() {
        int calls=store.calls.get();
        String entry="{\"system\":\"CORE\",\"code\":\"KG\"}";
        String hundred=String.join(",",java.util.Collections.nCopies(100,entry));
        for (String bad : new String[]{"null","{}","{\"items\":null}","{\"items\":[]}","{\"items\":["+hundred+","+entry+"]}"})
            json(bad).post(VALIDATE).then().statusCode(400).body("code",equalTo("validation-error"));
        org.junit.jupiter.api.Assertions.assertEquals(calls,store.calls.get());
        json("{\"items\":["+hundred+"]}").post(VALIDATE).then().statusCode(200)
            .body("data.results",hasSize(100),"data.results[99].index",equalTo(99),"data.allValid",equalTo(true));
        org.junit.jupiter.api.Assertions.assertEquals(calls+1,store.calls.get());
        json("{\"items\":["+entry.replace("KG","OLD")+","+entry.replace("KG","BARE")+"]}").post(VALIDATE)
            .then().body("data.results.outcome",contains("INACTIVE_UNIT","VALID"));
    }
    @Test void repeatedValidationPreservesPositionAndExpectations() {
        var body = """
            {"items":[{"system":"CORE","code":"KGM","expectedQuantityKind":"MASS"},
                      {"system":"CORE","code":"KGM","expectedQuantityKind":"LENGTH"}]}
            """;
        for (int attempt=0;attempt<2;attempt++) {
            int calls=store.calls.get();
            json(body).post(VALIDATE).then().statusCode(200).body("data.results.valid",contains(true,false),
                "data.results.outcome",contains("VALID","QUANTITY_KIND_MISMATCH"));
            org.junit.jupiter.api.Assertions.assertEquals(calls+1,store.calls.get());
            org.junit.jupiter.api.Assertions.assertEquals(1,store.size);
        }
    }
}
