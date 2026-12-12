package com.alexastudillo.measurementreference.api;

import io.quarkus.test.junit.QuarkusTest;
import java.util.*;
import java.util.concurrent.*;
import java.net.URI;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.inject.Inject;
import java.net.http.*;
import io.quarkus.test.common.http.TestHTTPResource;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.hamcrest.Matchers.*;
import static io.restassured.RestAssured.given;

@QuarkusTest
class BusinessContextHttpTest {
    static final String ID = "01234567-89ab-4cde-8abc-0123456789ab";
    static final String TARGET = "/api/v1/measurement-units/list";
    @Inject MeterRegistry metrics;

    @Test void missingOrInvalidHeaders() {
        given().get(TARGET).then().statusCode(400).header("Process-Id",nullValue())
            .body("code",equalTo("process-id-invalid"),"status",equalTo(400));
        given().header("Process-Id",ID).header("User-Id","  ").get(TARGET).then().statusCode(400)
            .header("Process-Id",ID).body("code",equalTo("user-id-invalid"),"status",equalTo(400));
        for (String value:List.of("", "not-a-uuid", ID.toUpperCase(Locale.ROOT), ID+", "+ID)) {
            given().header("Process-Id",value).header("User-Id","alice").get(TARGET).then()
                .statusCode(400).header("Process-Id",nullValue()).body("code",equalTo("process-id-invalid"));
        }
        given().header("Process-Id",ID,ID).header("User-Id","alice").get(TARGET).then()
            .statusCode(400).header("Process-Id",nullValue()).body("code",equalTo("process-id-invalid"));
        given().header("Process-Id",ID).header("User-Id","alice","bob").get(TARGET).then()
            .statusCode(400).header("Process-Id",ID).body("code",equalTo("user-id-invalid"));
        given().header("Process-Id",ID).header("User-Id","alice, bob").get(TARGET).then()
            .statusCode(400).header("Process-Id",ID).body("code",equalTo("user-id-invalid"));
    }

    @Test void unicodeActors() {
        assertTrue(BusinessContext.validActor("😀".repeat(128)));
        assertFalse(BusinessContext.validActor("😀".repeat(129)));
        assertTrue(BusinessContext.validActor(" x "));
        assertFalse(BusinessContext.validActor("x\u007fy"));
        assertFalse(BusinessContext.validActor("x\ny"));
        assertFalse(BusinessContext.validActor("\u00a0"));
    }
    @TestHTTPResource URI base;

    private CompletableFuture<HttpResponse<String>> send(HttpClient client,String id,String mode) {
        var request = HttpRequest.newBuilder(base.resolve("/api/v1/context-probe?mode="+mode))
            .header("Process-Id",id).header("User-Id","actor-"+id)
            .header("Authorization","Bearer test-secret").header("Tenant-Id","test-secret")
            .timeout(Duration.ofSeconds(15)).GET().build();
        return client.sendAsync(request,HttpResponse.BodyHandlers.ofString());
    }

    @Test void asyncRetriesAreIsolatedAndCancellationHasNoInventedStatus() throws Exception {
        try (var events=new RequestEvents(); var client=HttpClient.newHttpClient()) {
            String cancel=UUID.randomUUID().toString();
            CorrelationProbe.waiting=new CountDownLatch(1);
            var hanging=send(client,cancel,"cancel");
            try {
                assertTrue(CorrelationProbe.waiting.await(5,TimeUnit.SECONDS));
                interleave(events, client);
            } finally { hanging.cancel(true); }
            events.awaitCompletion(cancel);
            assertEquals(1,completed(events,cancel).size());
            String message=completed(events,cancel).getFirst().message();
            assertTrue(message.contains("cancelled method=GET durationMs="),message);
            assertFalse(message.contains("status="));
            assertNotNull(metrics.find("measurement.operation").tag("outcome","cancelled").timer());
            assertFalse(events.events.toString().contains("test-secret"));
        }
    }

    private void interleave(RequestEvents events, HttpClient client) throws Exception {
        var requests = new LinkedHashMap<String,CompletableFuture<HttpResponse<String>>>();
        for(int i=0;i<10;i++) {
            String id=UUID.randomUUID().toString();
            requests.put(id,send(client,id,i%2==0?"fail":"normal"));
        }
        int n=0;
        for (var entry:requests.entrySet()) {
            verifyResponse(events,entry.getKey(),entry.getValue().get(10,TimeUnit.SECONDS),n++%2==0?503:200);
        }
    }

    private List<RequestEvents.Event> completed(RequestEvents events,String id) {
        return events.forId(id).stream().filter(e -> e.message().startsWith("HTTP ")).toList();
    }

    private void verifyResponse(RequestEvents events,String id,HttpResponse<String> response,int status) {
        assertEquals(status,response.statusCode(),response.body());
        assertEquals(id,response.headers().firstValue("Process-Id").orElseThrow());
        assertTrue(response.headers().allValues("User-Id").isEmpty());
        events.awaitCompletion(id);
        assertEquals(1,completed(events,id).size());
        assertTrue(completed(events,id).getFirst().message().contains("method=GET status="+status+" durationMs="));
        var records=events.forId(id);
        assertTrue(records.stream().allMatch(e->("actor-"+id).equals(e.actor())));
        assertEquals(2,records.stream().filter(e->e.message().equals("Worker attempt")).count(),records.toString());
        assertTrue(records.stream().map(RequestEvents.Event::thread).distinct().count()>=2);
    }
    @Test void untrustedContextAndIdentifiersNeverEnterLogsOrMetricLabels() {
        try (var events = new RequestEvents()) {
            given().header("Process-Id","secret-invalid").header("User-Id","secret-actor")
                .get(TARGET+"?Process-Id="+ID).then().statusCode(400);
            given().header("Process-Id",ID).header("User-Id","secret-actor, secret-duplicate")
                .get(TARGET).then().statusCode(400).header("Process-Id",ID);
            events.awaitCompletion(ID);
            assertNull(completed(events,ID).getFirst().actor());
            assertFalse(events.events.toString().contains("secret-"));
        }
        unknown(0);
        var count=metrics.find("measurement.operation").timers().size();
        for (int i=1; i<=12; i++) unknown(i);
        assertEquals(count,metrics.find("measurement.operation").timers().size());
        for (var timer:metrics.find("measurement.operation").timers()) {
            var tags=timer.getId().getTags().toString();
            assertFalse(tags.contains("unknown-") || tags.contains(ID) || tags.contains("test-actor"));
        }
    }

    private void unknown(int i) {
        String id=UUID.randomUUID().toString();
        try (var events=new RequestEvents()) {
            given().header("Process-Id",id).header("User-Id","test-actor")
                .get("/api/v1/measurement-units/resolve?system=CORE&code=unknown-"+i)
                .then().statusCode(404).header("Process-Id",id);
            events.awaitCompletion(id);
        }
    }
}
