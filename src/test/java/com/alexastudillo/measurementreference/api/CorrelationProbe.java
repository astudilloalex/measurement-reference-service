package com.alexastudillo.measurementreference.api;

import com.alexastudillo.measurementreference.domain.Problem;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.microprofile.context.ManagedExecutor;
import org.jboss.logging.Logger;

@Path("/api/v1/context-probe")
public class CorrelationProbe {
    static volatile CountDownLatch waiting;
    static final Logger LOG = Logger.getLogger(CorrelationProbe.class);
    @Inject ManagedExecutor workers;

    @GET public Uni<String> retry(@QueryParam("mode") String mode) {
        LOG.info("Before thread switch");
        if ("cancel".equals(mode)) {
            return Uni.createFrom().<String>nothing().onSubscription().invoke(() -> waiting.countDown());
        }
        var attempts = new AtomicInteger();
        return Uni.createFrom().item(() -> {
            LOG.info("Worker attempt");
            if (attempts.incrementAndGet()==1) throw new IllegalStateException("retry");
            if ("fail".equals(mode)) throw new Problem("REFERENCE_STORE_UNAVAILABLE");
            return "OK";
        }).runSubscriptionOn(workers).onFailure(IllegalStateException.class).retry().atMost(1);
    }
}
