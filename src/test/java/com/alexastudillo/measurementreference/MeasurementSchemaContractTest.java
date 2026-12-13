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
        assertFalse(runtime.contains("measurement_reference_migration"));
        assertTrue(runtime.contains("postgresql://localhost:5432/measurement_reference_service}"));
        assertTrue(runtime.contains("quarkus.datasource.db-version=18"));
        assertFalse(runtime.contains("measurement_reader"));
        assertFalse(runtime.contains("measurement_owner"));
        String migration=Files.readString(Path.of("src/migration/java/Migrate.java"));
        for (String safeguard : new String[]{"validateMigrationNaming(true)","validateOnMigrate(true)",
            "cleanDisabled(true)","baselineOnMigrate(false)","measurement_reference_migration","flyway.validate()"})
            assertTrue(migration.contains(safeguard),safeguard);
        assertFalse(migration.contains("measurement_owner"));
        assertFalse(migration.contains("measurement_reference_runtime"));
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
