import org.flywaydb.core.Flyway;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Test-only reconstruction of pre-Quarkus histories and hypothetical catalog revisions. */
public final class MigrationFixture {
    public static void main(String[] args) throws IOException, NoSuchAlgorithmException {
        var environment = System.getenv();
        var directory = Path.of(environment.getOrDefault("MIGRATION_DIR", "src/main/resources/db/migration"));
        String url = required("DB_JDBC_URL", "MIGRATION_URL");
        if (!url.matches("jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/[a-z_]+")) {
            throw new IllegalArgumentException("Expected a disposable loopback database");
        }
        String user = environment.getOrDefault("FLYWAY_DB_USERNAME", "measurement_reference_migration");
        if (!user.equals("measurement_owner")) verifyBaseline(directory);
        var config = Flyway.configure()
            .dataSource(url, user, required("FLYWAY_DB_PASSWORD", "MIGRATION_PASSWORD"))
            .locations("filesystem:" + directory)
            .validateMigrationNaming(true).validateOnMigrate(true).cleanDisabled(true).baselineOnMigrate(false);
        if (environment.containsKey("MIGRATION_TARGET")) config.target(environment.get("MIGRATION_TARGET"));
        var flyway = config.load();
        flyway.migrate();
        flyway.validate();
    }

    // Flyway 13 validates applied V migrations but accepts a changed SQL baseline.
    private static void verifyBaseline(Path directory) throws IOException, NoSuchAlgorithmException {
        var script = directory.resolve("B1__create_measurement_reference.sql");
        var digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(script));
        if (!HexFormat.of().formatHex(digest).equals("443a4221b356f24fd889791377250dcd8dc791d718050fc418f476e83f169cba")) {
            throw new IllegalStateException("Baseline checksum mismatch for " + script.getFileName());
        }
    }

    private static String required(String name, String fallback) {
        return Objects.requireNonNull(System.getenv().getOrDefault(name, System.getenv(fallback)), name);
    }
}
