import org.flywaydb.core.Flyway;
import java.util.Objects;

public final class Migrate {
    public static void main(String[] args) {
        var config = Flyway.configure()
            .dataSource(Objects.requireNonNull(System.getenv("MIGRATION_URL")), "measurement_owner",
                Objects.requireNonNull(System.getenv("MIGRATION_PASSWORD")))
            .locations("filesystem:" + System.getenv().getOrDefault("MIGRATION_DIR", "src/main/resources/db/migration"))
            .validateMigrationNaming(true).validateOnMigrate(true).cleanDisabled(true).baselineOnMigrate(false);
        if (System.getenv("MIGRATION_TARGET") != null) config.target(System.getenv("MIGRATION_TARGET"));
        var flyway = config.load();
        flyway.migrate();
        flyway.validate();
    }
}
