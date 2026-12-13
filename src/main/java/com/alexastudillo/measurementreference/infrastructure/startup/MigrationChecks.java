package com.alexastudillo.measurementreference.infrastructure.startup;

import io.quarkus.flyway.FlywayConfigurationCustomizer;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.eclipse.microprofile.config.ConfigProvider;
import org.flywaydb.core.api.configuration.FluentConfiguration;

/** Fail before Flyway can use the runtime login or accept a changed SQL baseline. */
@Singleton
public class MigrationChecks implements FlywayConfigurationCustomizer {
    private static final String BASELINE = "/db/migration/B1__create_measurement_reference.sql";
    private static final String DIGEST = "443a4221b356f24fd889791377250dcd8dc791d718050fc418f476e83f169cba";

    @Override
    public void customize(FluentConfiguration configuration) {
        requireDistinct("username");
        requireDistinct("password");
        verifyBaseline();
    }

    private void requireDistinct(String field) {
        var config = ConfigProvider.getConfig();
        String reader = config.getOptionalValue("quarkus.datasource." + field, String.class).orElse("");
        String writer = config.getOptionalValue("quarkus.flyway." + field, String.class).orElse("");
        if (reader.isBlank() || writer.isBlank() || reader.equals(writer)) {
            throw new IllegalStateException("Distinct database logins and passwords required");
        }
    }

    private void verifyBaseline() {
        try (var sql = MigrationChecks.class.getResourceAsStream(BASELINE)) {
            if (sql == null) throw new IllegalStateException("Missing " + BASELINE);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sql.readAllBytes());
            if (!DIGEST.equals(HexFormat.of().formatHex(digest))) {
                throw new IllegalStateException("Baseline checksum mismatch for " + BASELINE);
            }
        } catch (IOException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Cannot verify " + BASELINE, failure);
        }
    }
}
