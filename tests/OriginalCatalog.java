import org.flywaydb.core.Flyway;

/** Recreate the pre-baseline history only in the disposable upgrade fixture. */
class OriginalCatalog {
    public static void main(String[] args) {
        Flyway.configure()
            .dataSource("jdbc:postgresql://127.0.0.1:" + args[0] + "/measurement",
                "measurement_owner", System.getenv("FLYWAY_DB_PASSWORD"))
            .locations("filesystem:" + args[1])
            .cleanDisabled(true).baselineOnMigrate(false).validateOnMigrate(true)
            .load().migrate();
    }
}
