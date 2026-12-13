# Private deployment and recovery

Deploy one rootless container named `measurement-reference-service`. Its image contains the API and the versioned Flyway distribution. PostgreSQL and the private networks already exist on the host. The service does not provision either network or start a database.

## Startup

1. Podman reads the protected environment file. [start.sh](start.sh) checks the two passwords and starts Flyway with only the migration login. The container always uses its packaged scripts and migrates to the latest version.
2. Flyway validates and applies pending migrations. Failure stops the container before the API starts. Check the journal and restore the reviewed migration if a checksum changed. Never repair history automatically.
3. The launcher removes migration credentials and JDBC configuration from the environment. It replaces itself with the native executable or JVM API. The API runs as PID 1 and queries PostgreSQL reactively with the read-only login.
4. Quadlet reports a healthy service after [ready.sh](ready.sh) receives HTTP 200 from the private management endpoint. Only the business API is published, on the host's IPv4 loopback interface.

The deployment account and container administrators can access both secrets through the environment file and container configuration. Restrict that access. The HTTP process receives only the runtime secret. The JVM and native images both include the pinned Temurin 25 JRE for the short Flyway step. This adds image size to the native build. Only the native executable remains running after native startup.

## GitHub Actions deployment

**Merging to main starts a production rollout.** [Deploy native image to VPS](../.github/workflows/deploy-native-vps.yml) also accepts a manual dispatch on `main`. A pull request only runs validation. The deploy job alone uses the GitHub environment `production`. Restrict this environment to the `main` branch.

The validation job runs the default checks, original-history upgrades, native HTTP scenarios and container rollback tests with disposable infrastructure. The same Linux AMD64 image runs against PostgreSQL 18 and 19. For a release, GitHub transfers the tested image to a separate job with package write permission. That job checks the image ID and current main commit, then publishes `ghcr.io/astudilloalex/measurement-reference-service` with the tags `sha-<commit>` and `latest`. The installer uses the exact registry digest. It checks the main commit again before connecting to the VPS. A manual run from another branch can only validate.

### Environment secrets

| Name | Value |
| --- | --- |
| `VPS_HOST` | SSH host name or IPv4 address without a scheme, port or user |
| `VPS_USER` | Existing rootless deployment account |
| `VPS_SSH_PRIVATE_KEY` | Multiline private key for noninteractive deployment |
| `VPS_SSH_KNOWN_HOSTS` | Independently verified OpenSSH known_hosts entry for the exact host on port 22 |
| `DB_PASSWORD` | Password for the read-only runtime login |
| `FLYWAY_DB_PASSWORD` | Distinct password for the migration login |

### Environment variables

The following defaults match the [environment template](measurement-reference-service.env.example). Keep the login names fixed. Override the two URLs together if the private database alias differs. `POSTGRES_CONTAINER` is used only for deployment checks.

| Name | Default |
| --- | --- |
| `DB_USERNAME` | `measurement_reference_runtime` |
| `FLYWAY_DB_USERNAME` | `measurement_reference_migration` |
| `DB_REACTIVE_URL` | `postgresql://postgresql:5432/measurement_reference_service` |
| `DB_JDBC_URL` | `jdbc:postgresql://postgresql:5432/measurement_reference_service` |
| `POSTGRES_CONTAINER` | `postgresql` |

### Before the first release

- Use a Linux AMD64 host with Python 3.10+, tar, rootless Podman with Quadlet and a running systemd user manager with lingering enabled. Reserve `127.0.0.1:8085` for trusted local callers. Keep the private management port off the host.
- Provision the [database and roles](../docs/database.md#provision-and-migrate) first. The deployment account needs access to the existing PostgreSQL container and both network units described below. The deployment runs read-only checks using psql inside that container through the same private DNS alias as the service. Require password authentication on that network. It never creates or restarts PostgreSQL.
- Grant the repository's Actions token package write access to its GHCR package. If the package is private, provide read-only registry credentials for the deployment account in `~/.config/containers/auth.json` with mode 0600. The job token stays on GitHub.
- Back up the database and test a restore before a schema change. Only deploy backward-compatible migrations when expecting automatic image rollback.

SSH transfers the private environment and installation files over a verified connection. The installer locks the service, checks both database logins, pulls the digest, and replaces the two files below atomically per file. It restarts only `measurement-reference-service.service`, checks the running image, networks, ports, readiness and a correlated CORE KG lookup. A failed activation restores the previous files and restarts the previous unit. On first-install failure it removes the unsuccessful installation. A failed rollback reports the private recovery directory in the job log. Database migrations remain in place.

For automatic deployments, use the workflow in place of the manual image build and installation below. Use `python3 -B tests/release.py` for the database-free release tests.

## Build one image

Run from the repository root. The tested target is Linux AMD64 with Java 25. Use a matching target build and verification before deploying to another architecture. The Quadlet selects the native tag. Keep the project version and the selected tag aligned.

```bash
./scripts/verify.sh
./scripts/verify.sh native
podman build -f deploy/Containerfile.native -t localhost/measurement-reference-service:1.0.0-native .
```

The native command uses a pinned Mandrel JDK 25 builder, a default native-image heap of 5 GiB and parallelism of two. Set `NATIVE_XMX` if needed. It exercises all five HTTP operations against disposable PostgreSQL and tests the packaged native container. Keep the JVM fallback for targets without a verified native build. Compare startup time, memory, throughput, errors and tail latency under the same resource limits before switching.

For the JVM fallback, build the following image and change the Quadlet's `Image` line to the JVM tag.

```bash
./scripts/verify.sh
./scripts/verify.sh postgres
./scripts/rollback.sh
podman build -f deploy/Containerfile.jvm -t localhost/measurement-reference-service:1.0.0-jvm .
```

The default checks require no database. Integration and rollback checks use disposable Docker infrastructure, random names and loopback-only test ports. The rollback exercise checks a tampered baseline, fresh startup, the HTTP process environment, an image containing an additive index migration and a return to the previous image with the index intact.

## Rootless Quadlet

1. Follow [database provisioning and upgrades](../docs/database.md#provision-and-migrate). Use the existing `internal-services.network` and `postgresql.network` Quadlets under the same unprivileged account as the service. PostgreSQL must be reachable under its private alias `postgresql`. Adjust both URLs together if the alias differs.
2. Use [measurement-reference-service.env.example](measurement-reference-service.env.example) as the template for `%h/deployment/env/measurement-reference-service.env` under the service account's home directory. Set the two distinct passwords through your secret manager. Limit the file to its owner with mode 0600. Keep values out of image layers, shell arguments, version control and logs.
3. Load the selected image locally. Install [measurement-reference-service.container](measurement-reference-service.container) in the account's user Quadlet directory. If an earlier example was installed, stop and retire its old service units before switching. Preserve existing networks used by other services.
4. Run the following commands as the rootless service account.

```bash
systemctl --user daemon-reload
systemctl --user restart measurement-reference-service.service
systemctl --user status measurement-reference-service.service
```

On the VPS, use `http://localhost:8085/api/v1`. Quadlet forwards `127.0.0.1:8085` to container port `8080/tcp`. Other containers on the trusted service network use `http://measurement-reference-service:8080/api/v1`. Management port 9000 stays unpublished. Only trusted callers may supply verified actor and process headers.

## Upgrade and recovery

1. Before a rollout capture a protected backup with `pg_dump -Fc` and verify a restore into an isolated database with the expected roles and permissions.
2. Use additive migrations. Update the single image reference, reload and restart. Verify readiness and the HTTP contract before routing calls.
3. For a compatible rollback restore the previous image reference and restart against the current schema. Confirm health and representative lookups. Flyway leaves newer compatible changes in place.
4. For incompatible changes stop traffic, restore the backup into a new private database and start the matching image. Confirm reference IDs before switching back. Preserve the failed database for diagnosis. Never run destructive cleanup on a shared database.
