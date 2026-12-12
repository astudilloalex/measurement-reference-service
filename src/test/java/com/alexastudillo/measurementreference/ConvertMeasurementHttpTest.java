package com.alexastudillo.measurementreference;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ConvertMeasurementHttpTest extends Requests {
    @Inject MemoryStore store;

    @Test void cannotSelectRevisions() {
        int calls=store.calls.get();
        for (String name : new String[]{"asOf","sourceRuleId","targetRuleId"}) {
            json(EXAMPLE.replaceFirst("[{]","{\""+name+"\":\"ignored\",")).post(CONVERT)
                .then().statusCode(400).body("errors[0].field",equalTo(name));
        }
        org.junit.jupiter.api.Assertions.assertEquals(calls,store.calls.get());
    }
    @Test void rejectBadPrecisionBeforeTheStore() {
        int before = store.calls.get();
        for (String bad : new String[]{EXAMPLE.replace(":2",":31"),EXAMPLE.replace("90","1e2"),
            EXAMPLE.replace("UNNECESSARY","down"),EXAMPLE.replace("90","1.2.3")})
            json(bad).post(CONVERT).then().statusCode(400).body("code",equalTo("validation-error"));
        org.junit.jupiter.api.Assertions.assertEquals(before,store.calls.get());
    }
}
