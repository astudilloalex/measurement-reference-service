package com.alexastudillo.measurementreference.infrastructure;

import org.junit.jupiter.api.Test;
import io.vertx.pgclient.PgException;
import static org.junit.jupiter.api.Assertions.*;

class AvailabilityTest {
    @Test void distinguishesSqlDefectsFromOutages() {
        assertFalse(CatalogRepository.unavailable(new PgException("test","ERROR","42601","ignored")));
        assertTrue(CatalogRepository.unavailable(new PgException("test","ERROR","08006","ignored")));
        assertTrue(CatalogRepository.unavailable(new RuntimeException(new java.net.ConnectException())));
        assertFalse(CatalogRepository.unavailable(new IllegalStateException("broken mapper")));
    }
}
