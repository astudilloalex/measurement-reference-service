package com.alexastudillo.measurementreference;

import org.junit.jupiter.api.Test;
import static org.hamcrest.Matchers.*;

public abstract class Scenario extends Requests {
    @Test void requiredContext() {
        for (String route : new String[]{RESOLVE,UNITS,KINDS,VALIDATE,CONVERT}) {
            String method=route.equals(VALIDATE)||route.equals(CONVERT)?"POST":"GET";
            request().request(method,route).then().statusCode(400).header("Process-Id",nullValue())
                .body("code",equalTo("process-id-invalid"),"status",equalTo(400));
            request().header("Process-Id",ID).request(method,route).then().statusCode(400)
                .header("Process-Id",ID).body("code",equalTo("user-id-invalid"));
        }
    }

    @Test void discover() {
        valid().get(KINDS).then().statusCode(200).body("totalElements",equalTo(9),
            "data[0].code",equalTo("COUNT"),"data[0].requiresValueType",equalTo(false));
        valid().get(UNITS+"?quantityKind=LENGTH&limit=2").then().statusCode(200)
            .body("totalElements",equalTo(3),"totalPages",equalTo(2),"data[0].preferredCoreCode",equalTo("KMT"));
        valid().get(UNITS+"?page=100").then().statusCode(200)
            .body("data",empty(),"totalElements",equalTo(21),"numberOfElements",equalTo(0),"$",not(hasKey("nextCursor")));
        valid().get(UNITS+"?quantityKind=OTHER").then().body("data",empty(),"totalPages",equalTo(0));
        valid().get(UNITS+"?quantityKind=MASS").then().body("data.preferredCoreCode",contains("GRM","KGM","LBR"));
        for (String q:new String[]{"page=-1","limit=0","limit=101","page=2147483647","limit=2&limit=3","isActive=x","quantityKind="})
            valid().get(UNITS+"?"+q).then().statusCode(400).body("code",equalTo("validation-error"));
    }

    @Test void resolve() {
        valid().get(RESOLVE+"?system=CORE&code=KG").then().statusCode(200).header("Process-Id",ID)
            .body("status",equalTo(200),"code",equalTo("MEASUREMENT_UNIT_RESOLVED"),"data.identifier.code",equalTo("KG"),
                "data.preferredCoreCode",equalTo("KGM"),"data.active",equalTo(true),"data.conversionAvailable",equalTo(true));
        valid().urlEncodingEnabled(false).get(RESOLVE+"?system=UCUM_CS&code=m%2Fs").then().statusCode(200)
            .body("data.identifier.code",equalTo("m/s"));
        for (String q:new String[]{"system=UCUM_CS&code=KG","system=X&code=KG","system=UCUM_CS&code=m%252Fs"})
            valid().urlEncodingEnabled(false).get(RESOLVE+"?"+q).then().statusCode(404).body("code",equalTo("UNKNOWN_UNIT"));
        valid().get(RESOLVE+"?system=CORE&code=A&code=B").then().statusCode(400).body("errors[0].field",equalTo("code"));
    }

    @Test void batch() {
        json("""
            {"items":[{"system":"CORE","code":"KG","expectedQuantityKind":"MASS"},
             {"system":"CORE","code":"KG","expectedQuantityKind":"TIME"},{"system":"UCUM_CS","code":"KG"}]}
            """).post(VALIDATE).then().statusCode(200).body("data.allValid",equalTo(false),
            "data.results.outcome",contains("VALID","QUANTITY_KIND_MISMATCH","UNKNOWN_UNIT"));
        json("{\"items\":[{}]}").post(VALIDATE).then().statusCode(400).body("errors[0].field",equalTo("items[0].system"));
        json("{").post(VALIDATE).then().statusCode(400).body("status",equalTo(400));
        valid().contentType("text/plain").body("x").post(VALIDATE).then().statusCode(415).body("status",equalTo(415));
        valid().get(VALIDATE).then().statusCode(405).body("status",equalTo(405));
    }

    @Test void convert() {
        json(EXAMPLE).post(CONVERT).then().statusCode(200).body("data.value",equalTo("1.50"),
            "data.rounded",equalTo(false),"data.quantityKind",equalTo("TIME"),"data.unit.code",equalTo("HUR"),
            "data.sourceRuleId",equalTo("019b76da-a800-7000-8007-000000000011"),
            "data.targetRuleId",equalTo("019b76da-a800-7000-8007-000000000012"));
        json(EXAMPLE.replace("90","1")).post(CONVERT).then().statusCode(422).body("code",equalTo("ROUNDING_REQUIRED"));
        json(EXAMPLE.replace("MIN","KG")).post(CONVERT).then().statusCode(422).body("code",equalTo("INCOMPATIBLE_QUANTITY_KINDS"));
        for(String s:new String[]{EXAMPLE.replace("\"90\"","90"),EXAMPLE.replace(":2",":2.0"),EXAMPLE.replace(":2",":\"2\"")})
            json(s).post(CONVERT).then().statusCode(400).header("Process-Id",ID).body("code",equalTo("validation-error"));
    }
    @Test void telemetry() {
        valid().get(UNITS).then().statusCode(200);
        request().port(Integer.getInteger("management.port",19001)).get("/q/metrics").then().statusCode(200)
            .body(containsString("measurement_operation"),not(containsString(ID)));
    }
    @Test void openApi() {
        var spec = request().port(Integer.getInteger("management.port",19001)).get("/q/openapi?format=json").then().statusCode(200).extract().jsonPath();
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Set.of(UNITS,KINDS,RESOLVE,VALIDATE,CONVERT),
            spec.getMap("paths").keySet());
        for (String path : new String[]{UNITS,KINDS,RESOLVE,VALIDATE,CONVERT}) {
            String verb=path.equals(VALIDATE)||path.equals(CONVERT)?"post":"get";
            String op="paths.'"+path+"'."+verb;
            org.junit.jupiter.api.Assertions.assertNotNull(spec.getString(op+".operationId"));
            org.junit.jupiter.api.Assertions.assertTrue(spec.getList(op+".parameters").size()>=2);
        }
        org.junit.jupiter.api.Assertions.assertEquals("string",spec.getString("components.schemas.ConversionResult.properties.value.type"));
    }

    @Test void publishedContract() throws Exception {
        var spec = request().port(Integer.getInteger("management.port",19001))
            .get("/q/openapi?format=json").then().statusCode(200).extract().asString();
        new ApiContract(this, spec).verify();
    }
    @Test void stablePages() {
        var expected = java.util.List.of("EA","JOU","KWH","KMT","MTR","SMI","GRM","KGM","LBR","KWT","WTT",
            "KMH","MTS","CEL","FAH","KEL","HUR","MIN","SEC","LTR","MLT");
        for (int visit=0;visit<2;visit++) {
            var codes = new java.util.ArrayList<String>();
            for (int page=0;page<6;page++) {
                var result=valid().get(UNITS+"?limit=4&page="+page).then().statusCode(200)
                    .body("totalPages",equalTo(6),"numberOfElements",equalTo(page==5?1:4)).extract().jsonPath();
                codes.addAll(result.getList("data.preferredCoreCode",String.class));
            }
            org.junit.jupiter.api.Assertions.assertEquals(expected,codes);
        }
    }

    @Test void affineAndCrossNamespace() {
        String temperature=EXAMPLE.replace("MIN","CEL").replace("HUR","FAH").replace("90","20");
        json(temperature).post(CONVERT).then().statusCode(400).body("errors[0].field",equalTo("valueType"));
        String point=temperature.replaceFirst("[{]","{\"valueType\":\"POINT\",");
        json(point).post(CONVERT).then().statusCode(200).body("data.value",equalTo("68.00"));
        json(point.replace("POINT","INTERVAL")).post(CONVERT).then().statusCode(200).body("data.value",equalTo("36.00"));
        json(point.replace("\"20\"","\"-273.15001\"")).post(CONVERT).then().statusCode(422)
            .body("code",equalTo("VALUE_OUT_OF_RANGE"));
        String mixed=EXAMPLE.replaceFirst("CORE","UCUM_CS").replace("MIN","min").replace("90","1")
            .replace("UNNECESSARY","HALF_UP");
        json(mixed).post(CONVERT).then().statusCode(200).body("data.value",equalTo("0.02"),"data.rounded",equalTo(true));
        json(EXAMPLE.replace("HUR","X")).post(CONVERT).then().statusCode(404).body("code",equalTo("UNKNOWN_UNIT"));
    }
}
