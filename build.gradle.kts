plugins {
    java
    id("io.quarkus") version "3.40.2"
}

group = "com.alexastudillo"
version = "1.0.0"
java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))
repositories { mavenCentral() }

dependencies {
    implementation(enforcedPlatform("io.quarkus.platform:quarkus-bom:3.40.2"))
    implementation("com.alexastudillo.libraries:api-response-quarkus:1.0.0-SNAPSHOT")
    implementation("io.quarkus:quarkus-hibernate-reactive-panache")
    implementation("io.quarkus:quarkus-reactive-pg-client")
    implementation("io.quarkus:quarkus-flyway")
    implementation("io.quarkus:quarkus-jdbc-postgresql")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("io.quarkus:quarkus-reactive-routes")
    implementation("io.quarkus:quarkus-micrometer-registry-prometheus")
    listOf("rest-jackson", "hibernate-validator", "smallrye-context-propagation",
        "smallrye-openapi", "smallrye-health").forEach { implementation("io.quarkus:quarkus-$it") }
    testImplementation("io.quarkus:quarkus-junit")
    testImplementation("io.rest-assured:rest-assured")
    testImplementation("com.networknt:json-schema-validator:2.0.1")
    testImplementation("com.tngtech.archunit:archunit:1.4.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    systemProperty("java.util.logging.manager", "org.jboss.logmanager.LogManager")
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// Reproduce the previous release on disposable databases only.
val migrationFixture by sourceSets.creating { java.srcDir("tests") }
val integrationTest = sourceSets["integrationTest"]
configurations[integrationTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[integrationTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())
dependencies {
    add(migrationFixture.implementationConfigurationName, "org.flywaydb:flyway-database-postgresql:13.14.0")
    add(migrationFixture.implementationConfigurationName, "org.postgresql:postgresql:42.7.10")
}
tasks.register<JavaExec>("migrateFixture") {
    group = "verification"
    classpath = migrationFixture.runtimeClasspath
    mainClass.set("MigrationFixture")
}
tasks.register<Test>("integrationTest") {
    testClassesDirs = integrationTest.output.classesDirs
    classpath = integrationTest.runtimeClasspath
    outputs.upToDateWhen { false }
}
tasks.register<Exec>("contracts") { commandLine("python3", "tests/contracts.py") }
tasks.register<Exec>("bootstrapTest") { commandLine("python3", "tests/bootstrap.py") }
tasks.register<Exec>("releaseTest") { commandLine("python3", "-B", "tests/release.py") }
tasks.check { dependsOn("contracts", "bootstrapTest", "releaseTest") }
sourceSets.test { java.srcDir("src/scenario/java") }
integrationTest.java.srcDir("src/scenario/java")
tasks.named<Test>("integrationTest") {
    systemProperty("service.port", System.getenv("SERVICE_PORT") ?: "8080")
    systemProperty("management.port", System.getenv("MANAGEMENT_PORT") ?: "9000")
}

val verifyArtifact by tasks.registering(Exec::class) {
    dependsOn("quarkusBuild")
    commandLine("python3", "tests/artifact.py")
}
tasks.check { dependsOn(verifyArtifact) }
