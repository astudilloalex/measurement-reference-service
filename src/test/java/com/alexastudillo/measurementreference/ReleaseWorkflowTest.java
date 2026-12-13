package com.alexastudillo.measurementreference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReleaseWorkflowTest {
    private static final String MAIN = "github.repository == 'astudilloalex/measurement-reference-service' && "
        + "github.ref == 'refs/heads/main' && (github.event_name == 'push' || github.event_name == 'workflow_dispatch')";

    @Test void pullRequestsCanOnlyValidate() throws IOException {
        String source = source();
        validatePolicy(source);
        assertThrows(AssertionError.class, () -> validatePolicy(source.replace("refs/heads/main", "refs/heads/test")));
        assertThrows(AssertionError.class, () -> validatePolicy(source.replace("contents: read", "contents: write")));
        assertThrows(AssertionError.class, () -> validatePolicy(source.replace("environment: production", "environment: test")));
    }

    private void validatePolicy(String source) throws IOException {
        JsonNode workflow = new YAMLMapper().readTree(source);
        assertEquals("read", workflow.at("/permissions/contents").asText());
        assertEquals(1, workflow.path("permissions").size());
        assertEquals("main", workflow.at("/on/push/branches/0").asText());
        assertEquals("main", workflow.at("/on/pull_request/branches/0").asText());
        assertTrue(workflow.path("on").has("workflow_dispatch"));
        assertEquals(3, workflow.path("on").size());
        assertEquals("${{ github.event_name == 'pull_request' }}",
            workflow.at("/concurrency/cancel-in-progress").asText());
        JsonNode jobs = workflow.get("jobs");
        assertEquals(3, jobs.size());
        assertTrue(jobs.path("validate").path("permissions").isMissingNode());
        assertFalse(jobs.path("validate").toString().contains("secrets."));
        assertFalse(jobs.path("publish").toString().contains("secrets."));
        assertEquals("write", jobs.at("/publish/permissions/packages").asText());
        assertEquals("production", jobs.at("/deploy/environment").asText());
        assertEquals("validate", jobs.at("/publish/needs").asText());
        assertEquals("publish", jobs.at("/deploy/needs").asText());
        checkJobs(jobs);
    }

    private void checkJobs(JsonNode jobs) {
        for (String name : List.of("validate", "publish", "deploy")) {
            var job = jobs.get(name);
            assertTrue(job.path("timeout-minutes").asInt() > 0);
            assertEquals(name.equals("deploy"), job.has("environment"));
            if (!name.equals("validate")) {
                assertEquals(MAIN, job.path("if").asText());
                assertTrue(job.toString().contains("git/ref/heads/main"));
            }
            job.get("steps").forEach(step -> {
                if (step.has("uses")) assertTrue(step.get("uses").asText().matches("[^@]+@[a-f0-9]{40}"));
            });
        }
    }

    @Test void publishTheValidatedImageAndDeployByDigest() throws IOException {
        var jobs = new YAMLMapper().readTree(source()).get("jobs");
        String validate = jobs.get("validate").toString();
        assertTrue(validate.contains("./scripts/verify.sh native"));
        assertTrue(validate.contains("NATIVE_RELEASE"));
        assertTrue(validate.contains("docker save"));
        String publish = jobs.get("publish").toString();
        assertTrue(publish.contains("docker load"));
        assertTrue(publish.contains("needs.validate.outputs.image_id"));
        assertTrue(publish.contains("docker push"));
        assertFalse(publish.contains("docker build"));
        assertTrue(publish.contains("@$digest"));
        String deploy = jobs.get("deploy").toString();
        assertTrue(deploy.contains("needs.publish.outputs.image"));
        assertTrue(deploy.contains("bash deploy/vps/deliver.sh"));
        for (String secret : List.of("DB_PASSWORD", "FLYWAY_DB_PASSWORD", "VPS_HOST", "VPS_USER",
            "VPS_SSH_PRIVATE_KEY", "VPS_SSH_KNOWN_HOSTS")) assertTrue(deploy.contains("secrets." + secret));
        for (String key : List.of("DB_USERNAME","FLYWAY_DB_USERNAME","DB_REACTIVE_URL","DB_JDBC_URL",
            "POSTGRES_CONTAINER")) assertTrue(deploy.contains("vars." + key));
    }

    private String source() throws IOException {
        var workflow = Path.of(".github/workflows/deploy-native-vps.yml");
        assertTrue(Files.exists(workflow), "Missing native VPS workflow");
        return Files.readString(workflow);
    }
}
