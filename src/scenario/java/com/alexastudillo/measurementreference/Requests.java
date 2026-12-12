package com.alexastudillo.measurementreference;

import io.restassured.specification.RequestSpecification;
import static io.restassured.RestAssured.given;

abstract class Requests {
    static final String ID = "01234567-89ab-4cde-8abc-0123456789ab";
    static final String ROOT = "/api/v1/";
    static final String RESOLVE = ROOT+"measurement-units/resolve";
    static final String UNITS = ROOT+"measurement-units/list";
    static final String KINDS = ROOT+"quantity-kinds/list";
    static final String VALIDATE = ROOT+"measurement-units/validate";
    static final String CONVERT = ROOT+"measurements/convert";
    static final String EXAMPLE = """
        {"value":"90","from":{"system":"CORE","code":"MIN"},"to":{"system":"CORE","code":"HUR"},
         "scale":2,"roundingMode":"UNNECESSARY"}
        """;

    RequestSpecification request() {
        var r = given();
        if (System.getProperty("service.port")!=null) r.port(Integer.getInteger("service.port"));
        return r;
    }

    RequestSpecification valid() { return request().header("Process-Id",ID).header("User-Id","test-actor"); }
    RequestSpecification json(String body) { return valid().contentType("application/json").body(body); }
}
