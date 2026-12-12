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

    @Test void runMigrationsBeforeServing() throws IOException {
        String runtime = read("deploy/measurement.container");
        assertTrue(runtime.contains("Requires=measurement-migrate.service"));
        assertTrue(runtime.contains("After=measurement-migrate.service"));
        assertTrue(runtime.contains("target=DATABASE_PASSWORD"));
        assertTrue(runtime.contains("postgresql://measurement-db:5432/measurement_reference_service"));
        assertTrue(runtime.contains("Secret=measurement-reference-runtime,type=env,target=DATABASE_PASSWORD"));
        assertFalse(runtime.contains("MIGRATION"));
        assertFalse(runtime.contains("PublishPort"));
        String migration = read("deploy/measurement-migrate.container");
        assertTrue(migration.contains("Type=oneshot"));
        assertTrue(migration.contains("target=MIGRATION_PASSWORD"));
        assertTrue(migration.contains("jdbc:postgresql://measurement-db:5432/measurement_reference_service"));
        assertTrue(migration.contains("Secret=measurement-reference-migration,type=env,target=MIGRATION_PASSWORD"));
        assertFalse(migration.contains("DATABASE_PASSWORD"));
        assertTrue(read("deploy/measurement.network").contains("Internal=true"));
    }

    @Test void inspectImagesAndArtifacts() throws IOException {
        for (String mode : List.of("jvm","native","migrate")) {
            String instructions = read("deploy/Containerfile."+mode);
            assertTrue(instructions.startsWith("FROM "));
            assertTrue(instructions.lines().findFirst().orElseThrow().matches(".*@sha256:[0-9a-f]{64}"));
            assertTrue(instructions.contains("USER 10001"));
            assertFalse(instructions.contains("COPY . "));
        }
        assertTrue(read(".containerignore").startsWith("**"));
        assertTrue(read("scripts/native.sh").contains("jdk-25@sha256:"));
        assertTrue(read("scripts/native.sh").contains("NATIVE_SMOKE=true"));
        assertTrue(read("scripts/rollback.sh").contains("deploy/provision.sql"));
        assertTrue(read("build.gradle.kts").contains("verifyArtifact"));
    }

    private String read(String path) throws IOException {
        assertTrue(Files.isRegularFile(Path.of(path)), "Missing "+path);
        return Files.readString(Path.of(path));
    }
}
