package com.alexastudillo.measurementreference.api;

import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.vertx.web.RouteFilter;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jboss.logging.Logger;
import org.jboss.logging.MDC;

@ApplicationScoped
public class BusinessContext {
    static final Logger LOG = Logger.getLogger(BusinessContext.class);
    static final String PROCESS="Process-Id";
    static final Set<String> ROUTES = Set.of("/api/v1/measurement-units/resolve","/api/v1/measurement-units/list",
        "/api/v1/quantity-kinds/list","/api/v1/measurement-units/validate","/api/v1/measurements/convert");
    @Inject Envelopes responses;
    @Inject MeterRegistry metrics;

    @RouteFilter(100)
    void guard(RoutingContext ctx) {
        if (!ctx.normalizedPath().startsWith("/api/v1/")) { ctx.next(); return; }
        long start = System.nanoTime();
        var context = validate(ctx);
        context.install();
        ctx.addEndHandler(result -> finish(ctx, context, start));
        if (context.process() == null) {
            reject(ctx, "process-id-invalid");
            return;
        }
        ctx.response().putHeader(PROCESS, context.process());
        if (context.actor() == null) {
            reject(ctx, "user-id-invalid");
            return;
        }
        ctx.put("businessContext", context);
        ctx.next();
    }

    private static Validated validate(RoutingContext ctx) {
        String process = single(ctx, PROCESS);
        if (!validProcess(process)) return new Validated(null, null);
        String actor = single(ctx, "User-Id");
        return new Validated(process, validActor(actor) ? actor : null);
    }

    record Validated(String process, String actor) {
        void install() {
            clear();
            if (process != null) MDC.put("processId", process);
            if (actor != null) MDC.put("userId", actor);
        }
        void clear() {
            MDC.remove("processId");
            MDC.remove("userId");
        }
    }

    private static String single(RoutingContext ctx, String name) {
        var values = ctx.request().headers().getAll(name);
        return values.size() == 1 ? values.getFirst() : null;
    }

    static boolean validProcess(String id) {
        return id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    static boolean validActor(String actor) {
        if (actor == null || actor.codePoints().allMatch(Character::isSpaceChar) || actor.contains(",")) return false;
        return actor.codePointCount(0, actor.length()) <= 128 && actor.codePoints().noneMatch(Character::isISOControl);
    }

    private void reject(RoutingContext ctx, String code) {
        ctx.response().setStatusCode(400);
        ctx.json(responses.error(400, code, null));
    }

    private void finish(RoutingContext ctx, Validated context, long start) {
        context.install();
        try {
            long duration = System.nanoTime() - start;
            String method = ctx.request().method().name();
            if (!ctx.response().headWritten()) {
                recordDuration(ctx, duration, "cancelled");
                LOG.infof("HTTP cancelled method=%s durationMs=%.3f", method, duration / 1e6);
                return;
            }
            int status = ctx.response().getStatusCode();
            recordDuration(ctx, duration, status / 100 + "xx");
            LOG.infof("HTTP completed method=%s status=%d durationMs=%.3f", method, status, duration / 1e6);
        } finally {
            context.clear();
        }
    }

    private void recordDuration(RoutingContext ctx, long duration, String outcome) {
        String route = ROUTES.contains(ctx.normalizedPath()) ? ctx.normalizedPath() : "other";
        metrics.timer("measurement.operation", "operation", route, "outcome", outcome)
            .record(duration, TimeUnit.NANOSECONDS);
        if (route.endsWith("/convert")) metrics.counter("measurement.conversion", "outcome", outcome).increment();
    }
}
