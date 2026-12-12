package com.alexastudillo.measurementreference;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ResolveMeasurementUnitHttpTest extends Requests {

    @Test void historicalSpellings() {
        for (String code : new String[]{"OLD","RETIRED","BARE"}) {
            valid().queryParam("system","CORE").queryParam("code",code).get(RESOLVE).then().statusCode(200)
                .body("data.active",equalTo(code.equals("BARE")),"data.conversionAvailable",equalTo(false));
            json(EXAMPLE.replace("MIN",code).replace("HUR","KG")).post(CONVERT).then().statusCode(422)
                .body("code",equalTo(code.equals("BARE")?"UNSUPPORTED_CONVERSION":"INACTIVE_UNIT"));
        }
        valid().get(UNITS+"?isActive=false").then().body("data.preferredCoreCode",contains("RETIRED"));
        valid().get(RESOLVE+"?system=CORE&code=EA").then().body("data",not(hasKey("symbol")));
    }
}
