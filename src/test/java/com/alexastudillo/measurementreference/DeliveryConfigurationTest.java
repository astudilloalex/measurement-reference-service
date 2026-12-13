package com.alexastudillo.measurementreference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DeliveryConfigurationTest {
    @Test void automateBothSmokeModes() throws IOException {
        var workflow = Path.of(".github/workflows/verify.yml");
        assertTrue(Files.exists(workflow), "Missing automatic JVM and native checks");
        String source = Files.readString(workflow);
        validateWorkflow(source);
        assertThrows(AssertionError.class, () -> validateWorkflow(source.replace("verify.sh postgres","verify.sh")));
        assertThrows(IOException.class, () -> validateWorkflow(source+"\ninvalid: ["));
    }

    private void validateWorkflow(String source) throws IOException {
        var document = new YAMLMapper().readTree(source);
        assertEquals("read",document.at("/permissions/contents").asText());
        for (String trigger : List.of("push","pull_request","schedule"))
            assertTrue(document.get("on").has(trigger),trigger);
        assertTrue(document.at("/concurrency/cancel-in-progress").asBoolean());
        var jobs = document.get("jobs");
        checkJob(jobs.get("default"), "./scripts/verify.sh");
        checkJob(jobs.get("postgres"), "./scripts/verify.sh postgres");
        checkJob(jobs.get("native"), "./scripts/verify.sh native");
        assertTrue(jobs.at("/native/if").asText().contains("schedule"));
    }

    private void checkJob(JsonNode job,String command) {
        assertNotNull(job);
        assertTrue(job.path("timeout-minutes").asInt()>0);
        var steps = job.path("steps");
        assertTrue(StreamSupport.stream(steps.spliterator(),false)
            .anyMatch(step -> command.equals(step.path("run").asText())),command);
        steps.forEach(step -> {
            if (step.has("uses")) assertTrue(step.get("uses").asText().matches("[^@]+@[a-f0-9]{40}"));
        });
    }

    @Test void singlePrivateService() throws IOException {
        String service = "measurement-reference-service";
        try (var files = Files.list(Path.of("deploy"))) {
            assertEquals(List.of(Path.of("deploy", service + ".container")),
                files.filter(path -> path.toString().endsWith(".container")).toList());
        }
        String unit = read("deploy/" + service + ".container");
        assertTrue(unit.contains("ContainerName=" + service + "\n"));
        assertTrue(unit.contains("NetworkAlias=" + service + "\n"));
        assertTrue(unit.contains("Image=localhost/" + service + ":1.0.0-"));
        assertTrue(unit.contains("Network=internal-services.network"));
        assertTrue(unit.contains("Network=postgresql.network"));
        assertEquals(List.of("PublishPort=127.0.0.1:8085:8080/tcp"),
            unit.lines().map(String::strip).filter(line -> line.startsWith("PublishPort")).toList());
        assertFalse(unit.contains("measurement-migrate"));
        assertTrue(unit.contains("User=1001:1001"));
        assertTrue(unit.contains("NoNewPrivileges=true"));
        assertTrue(unit.contains("DropCapability=all"));
    }

    @Test void distinctDatabaseSecrets() throws IOException {
        String unit = read("deploy/measurement-reference-service.container");
        assertTrue(unit.contains("EnvironmentFile=%h/deployment/env/measurement-reference-service.env"));
        assertTrue(unit.contains("ReadOnly=true"));
        assertTrue(unit.contains("Notify=healthy"));
        assertTrue(unit.contains("HealthCmd=/usr/bin/curl --fail --silent --show-error --max-time 3"
            + " --output /dev/null http://127.0.0.1:9000/q/health/ready\n"));
        assertFalse(unit.contains("PASSWORD="));
        String env = read("deploy/measurement-reference-service.env.example");
        String url = "postgresql://postgresql:5432/measurement_reference_service";
        assertTrue(env.contains("DB_REACTIVE_URL=" + url));
        assertTrue(env.contains("DB_JDBC_URL=jdbc:" + url));
        assertTrue(env.contains("DB_USERNAME=measurement_reference_runtime"));
        assertTrue(env.contains("FLYWAY_DB_USERNAME=measurement_reference_migration"));
        assertTrue(env.contains("DB_PASSWORD=\n"));
        assertTrue(env.contains("FLYWAY_DB_PASSWORD=\n"));
    }

    @Test void startQuarkusDirectlyInBothImages() throws IOException {
        assertFalse(Files.exists(Path.of("deploy/Containerfile.migrate")));
        assertFalse(Files.exists(Path.of("deploy/start.sh")));
        String rollback = read("scripts/rollback.sh");
        assertFalse(rollback.contains("Containerfile.migrate"));
        assertFalse(rollback.contains("$name-migrate"));
        for (String mode : List.of("jvm", "native")) {
            String file = read("deploy/Containerfile." + mode);
            assertFalse(file.contains("/migration"));
            assertFalse(file.contains("start.sh"));
            assertFalse(file.contains("CMD "));
            assertTrue(file.contains("EXPOSE 8080 9000"));
        }
        assertTrue(read("deploy/Containerfile.jvm").contains("ENTRYPOINT [\"java\", \"-jar\", \"quarkus-run.jar\"]"));
    }

    @Test void nativeImageMatchesProductCatalog() throws IOException {
        String file = read("deploy/Containerfile.native");
        assertTrue(file.startsWith("FROM registry.access.redhat.com/ubi9/ubi-minimal:9.7@sha256:"));
        assertTrue(file.contains("WORKDIR /work"));
        assertEquals(List.of("COPY --chown=1001:0 build/*-runner /work/application"),
            file.lines().filter(line -> line.startsWith("COPY ")).toList());
        assertTrue(file.contains("ENTRYPOINT [\"/work/application\", \"-Dquarkus.http.host=0.0.0.0\"]"));
    }

    @Test void inspectImagesAndArtifacts() throws IOException {
        for (String mode : List.of("jvm","native")) {
            String instructions = read("deploy/Containerfile."+mode);
            assertTrue(instructions.startsWith("FROM "));
            assertTrue(instructions.lines().findFirst().orElseThrow().matches(".*@sha256:[0-9a-f]{64}"));
            assertTrue(instructions.contains("USER 1001"));
            assertFalse(instructions.contains("COPY . "));
        }
        assertTrue(read(".containerignore").startsWith("**"));
        assertTrue(read("scripts/native.sh").contains("jdk-25@sha256:"));
        assertTrue(read("scripts/native.sh").contains("NATIVE_SMOKE=true"));
        assertTrue(read("scripts/native.sh").contains("scripts/rollback.sh native"));
        assertTrue(read("scripts/rollback.sh").contains("deploy/provision.sql"));
        assertTrue(read("build.gradle.kts").contains("verifyArtifact"));
    }

    private String read(String path) throws IOException {
        assertTrue(Files.isRegularFile(Path.of(path)), "Missing "+path);
        return Files.readString(Path.of(path));
    }
}
