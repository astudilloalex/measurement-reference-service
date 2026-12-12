package com.alexastudillo.measurementreference;

import java.io.IOException;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MeasurementSchemaContractTest {
    @Test void migrationsAreSeparateFromReads() throws IOException {
        String runtime=Files.readString(Path.of("src/main/resources/application.properties"));
        assertTrue(runtime.contains("quarkus.hibernate-orm.schema-management.strategy=none"));
        assertTrue(runtime.contains("quarkus.datasource.username=measurement_reader"));
        assertFalse(runtime.contains("measurement_owner"));
        String migration=Files.readString(Path.of("src/migration/java/Migrate.java"));
        for (String safeguard : new String[]{"validateMigrationNaming(true)","validateOnMigrate(true)",
            "cleanDisabled(true)","baselineOnMigrate(false)","measurement_owner","flyway.validate()"})
            assertTrue(migration.contains(safeguard),safeguard);
        var directory=Path.of("src/main/resources/db/migration");
        try (var files=Files.list(directory)) {
            for (var path:files.toList()) {
                assertTrue(path.getFileName().toString().matches("V[0-9]+__[a-z_0-9]+[.]sql"));
                assertTrue(Files.readString(path).strip().endsWith("SELECT validate_catalog();"));
            }
        }
    }
}
