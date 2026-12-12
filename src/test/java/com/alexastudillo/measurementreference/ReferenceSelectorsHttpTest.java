package com.alexastudillo.measurementreference;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ReferenceSelectorsHttpTest extends Requests {
    @Test void preferOneSpellingForEveryPhysicalUnit() {
        valid().get(UNITS+"?limit=100").then().statusCode(200).body("data",hasSize(21),
            "data.identifier.code",not(hasItem("KG")),"data.identifier.system",everyItem(equalTo("CORE")));
        valid().get(UNITS+"?quantityKind=LENGTH&isActive=true&limit=1&page=2").then()
            .body("totalPages",equalTo(3),"data.identifier.code",contains("SMI"));
        valid().get(KINDS+"?page=0&page=1").then().statusCode(400).body("errors[0].field",equalTo("page"));
        valid().get(UNITS+"?isActive=false").then().body("totalElements",equalTo(1),"data[0].active",equalTo(false));
    }
}
