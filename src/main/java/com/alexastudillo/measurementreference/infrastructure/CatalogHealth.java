package com.alexastudillo.measurementreference.infrastructure;

import com.alexastudillo.measurementreference.application.Store;
import io.smallrye.health.api.AsyncHealthCheck;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import org.eclipse.microprofile.health.*;

@ApplicationScoped @Readiness
public class CatalogHealth implements AsyncHealthCheck {
    @Inject Store store;

    @Override public Uni<HealthCheckResponse> call() {
        return Uni.createFrom().deferred(store::ready).ifNoItem().after(Duration.ofSeconds(3)).fail()
            .onFailure().recoverWithItem(false)
            .map(ok -> HealthCheckResponse.named("reference-catalog").status(ok).build());
    }
}
