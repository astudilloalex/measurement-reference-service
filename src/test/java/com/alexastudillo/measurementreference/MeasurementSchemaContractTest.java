package com.alexastudillo.measurementreference;

import java.io.IOException;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MeasurementSchemaContractTest {
    @Test void migrationsAreSeparateFromReads() throws IOException {
        String runtime=Files.readString(Path.of("src/main/resources/application.properties"));
        assertTrue(runtime.contains("quarkus.hibernate-orm.schema-management.strategy=none"));
        assertTrue(runtime.contains("quarkus.datasource.username=${DB_USERNAME:measurement_reference_runtime}"));
        assertTrue(runtime.contains("quarkus.flyway.username=${FLYWAY_DB_USERNAME:measurement_reference_migration}"));
        assertTrue(runtime.contains("postgresql://localhost:5432/measurement_reference_service}"));
        assertTrue(runtime.contains("quarkus.datasource.db-version=18"));
        assertFalse(runtime.contains("measurement_reader"));
        assertFalse(runtime.contains("measurement_owner"));
        for (String setting : new String[]{"migrate-at-start=true", "validate-migration-naming=true",
            "ignore-migration-patterns=versioned:future",
            "validate-on-migrate=true", "clean-disabled=true", "baseline-on-migrate=false"}) {
            assertTrue(runtime.contains("\nquarkus.flyway." + setting + "\n"), setting);
        }
        assertTrue(runtime.contains("%test.quarkus.flyway.migrate-at-start=false"));
        assertTrue(runtime.contains("quarkus.datasource.jdbc.url=${DB_JDBC_URL:"));
        assertTrue(runtime.contains("quarkus.flyway.password=${FLYWAY_DB_PASSWORD:"));
    }

    @Test void checkVersionedSqlAndInitialBaseline() throws IOException {
        var directory=Path.of("src/main/resources/db/migration");
        try (var files=Files.list(directory)) {
            for (var path:files.toList()) {
                var name = path.getFileName().toString();
                assertTrue(name.equals("B1__create_measurement_reference.sql")
                    || name.matches("V[0-9]+__[a-z_0-9]+[.]sql"), name);
                assertTrue(Files.readString(path).strip().endsWith("SELECT validate_catalog();"));
            }
        }
    }
}
