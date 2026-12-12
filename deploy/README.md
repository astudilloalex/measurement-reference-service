# Private deployment and recovery

Build from the repository root. The following commands use Java 25 on Linux AMD64. Keep the Gradle project version, image tags and Quadlet references aligned. The JVM and migration images use the same pinned Temurin 25 JRE digest. The native builder uses a pinned Mandrel JDK 25 image with a UBI 9 runtime.

## Build and test

```bash
./scripts/verify.sh
./scripts/verify.sh postgres
./scripts/rollback.sh
podman build -f deploy/Containerfile.jvm -t localhost/measurement-reference:1.0.0-jvm .
podman build -f deploy/Containerfile.migrate -t localhost/measurement-reference:1.0.0-migrate .
```

The default build verifies the fast JAR, separate Flyway distribution and static deployment safeguards without a database. The PostgreSQL check starts an isolated container, validates migrations, exercises backup and restore, and tests the packaged JVM using the five-operation HTTP suite. The rollback check uses Docker, random names and loopback-only test ports. It installs a fresh database using the migration image and checks the previous application image before and after a compatible index addition. This first release simulates the candidate with a changed JVM configuration. The test verifies that reverting the image retains the added index.

For native verification use a Linux host with Docker and enough memory for native-image, Gradle and the operating system. The default native-image heap is 5 GiB and parallelism is two. Increase the heap with `NATIVE_XMX` if needed.

```bash
./scripts/verify.sh native
podman build -f deploy/Containerfile.native -t localhost/measurement-reference:1.0.0-native .
```

This path compiles and exercises the native runner against disposable PostgreSQL. Rebuild the JVM distribution before building JVM images again. Use a native image only after the suite passes on the intended OS and architecture. Repeat on ARM64 for an ARM64 deployment. Until then keep the JVM fallback. When revisiting the choice compare startup, memory, throughput, errors and tail latency with identical resource limits and traffic.

## Rootless Quadlet example

Use a dedicated unprivileged service account. Install the three example files ending in `.network` and `.container` under its user Quadlet directory. Customize the image references, database host and Podman secret names before enabling the service. Attach a private PostgreSQL 19 instance with network alias `measurement-db` to the generated internal network. Allow only trusted internal callers and monitoring on this network. The examples publish no host ports. Supply verified actor and process headers at a trusted entry point.

For initial provisioning run `psql -X -f deploy/provision.sql` against that instance's administrative database as its administrator with `MIGRATION_PASSWORD` and `DATABASE_PASSWORD` supplied by a secret manager. Set the Podman secrets `measurement-owner` and `measurement-reader` to the corresponding values. Keep their values out of image layers, shell arguments, environment files in version control and logs. The reader needs only the global catalog. The owner runs Flyway in a separate one-shot container. Its exit status gates API startup. Application containers receive only the reader secret.

After provisioning, start or restart `measurement.service` through the user systemd manager following a daemon reload. Check private readiness at `http://measurement-reference:9000/q/health/ready`. A failed migration blocks activation. Inspect validation and network errors before retrying. Correct an altered migration by restoring the reviewed artifact and delivering any changes in a new migration. Never repair history automatically.

## Upgrade and recovery

1. Before a rollout capture a protected backup with `pg_dump -Fc` and verify that it restores to a new isolated database with the expected roles and permissions.
2. Apply additive changes first. Advance the migration and runtime image references together. Verify readiness and the HTTP contract before routing calls.
3. For a compatible rollback keep the current migration image and schema. Restore the previous runtime image reference and restart. Confirm that both health checks and representative lookups pass.
4. For incompatible changes, stop traffic, restore the backup into a new private database, run validation with the corresponding migration image and confirm reference IDs before switching back. Preserve the failed database for diagnosis. Never run destructive cleanup on a shared database.
