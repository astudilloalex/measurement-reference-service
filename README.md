# Measurement Reference Service

A private Quarkus API for discovering physical quantity kinds, resolving unit identifiers and converting decimal values. It owns a global catalog of 9 kinds and 21 units. A spelling belongs to a namespace. A physical unit can have many spellings and a history of conversion rules. No request changes that history or stores a measurement.

## Quickstart

Use Linux, Git, Bash, flock (util-linux), Python 3.10+ and JDK 25 with `JAVA_HOME` set. The first build downloads the checksummed Gradle 9.2.1 distribution, Quarkus 3.40.2 dependencies and a public Git revision. No PostgreSQL, container engine, Notion connection or package token is needed for default checks.

```bash
git clone https://github.com/astudilloalex/measurement-reference-service.git
cd measurement-reference-service
./scripts/verify.sh test --tests '*ArchitectureBoundaryTest'
./scripts/verify.sh
```

The default command runs `check quarkusBuild`, including domain, application, HTTP, architecture, migration and deployment checks. Look in `build/reports/tests/test` and `build/quarkus-app`. Keep the entire fast JAR directory together. The build also prepares `build/migration` for the same service image.

For a complete local smoke test, provide Docker, curl and OpenSSL. Each command manages its own fixtures. The PostgreSQL test uses loopback ports 18083 and 19083 by default. Set `SMOKE_PORT` and `SMOKE_MANAGEMENT_PORT` to select free alternatives. Default HTTP tests reserve management port 19001.

```bash
./scripts/verify.sh postgres
./scripts/rollback.sh
./scripts/verify.sh native
```

The first command exercises clean installation, upgrade, replay, validation failure, permissions, restore and the packaged application against PostgreSQL 19. Set `POSTGRES_VERSION=18` to run on PostgreSQL 18. CI tests both versions and runs `bash tests/role-upgrade.sh` to check pgAdmin provisioning and upgrades from the original V1 history. The second checks a compatible container rollback. The third is a separate resource-intensive Linux native build and smoke run. See [deployment and recovery](deploy/README.md) for private rootless Podman examples and the JVM fallback.

The wrapper script fetches `com.alexastudillo.libraries:api-response-quarkus:1.0.0-SNAPSHOT` from [this exact source](https://github.com/astudilloalex/java-shared-libraries/tree/fbcca024bbd9c61d5fc2dd877355ce1823316638/api-response) into ignored `.deps/`. The Gradle composite builds the adapter and its contract/core dependencies. To reuse a local clone set `API_RESPONSE_CHECKOUT` to its absolute repository root. A dirty or different revision fails verification. The script serializes cache initialization and publishes only a verified checkout by rename. Rerun after an interrupted download to recover automatically. Explicit checkout paths are read-only inputs. The service BOM selects runtime versions. The pinned development snapshot has no production certification. Adopt a tested immutable release before production rollout.

## Start on a private network

A push to main triggers the [native deployment workflow](deploy/README.md#github-actions-deployment). Configure the production environment and provision the dedicated database before merging. Pull requests validate the release without publishing or deploying.

Provision `measurement_reference_service` with the [pgAdmin scripts or psql](docs/database.md#provision-and-migrate). There are two logins. `measurement_reference_migration` owns the database and runs Flyway. `measurement_reference_runtime` can read the four catalog tables. An existing installation should follow the [upgrade procedure](docs/database.md#upgrade-the-original-database) before switching credentials.

For Podman, deploy the single [measurement-reference-service Quadlet](deploy/README.md#rootless-quadlet) with its [environment file](deploy/measurement-reference-service.env.example). Flyway runs automatically before the API starts. No separate migration container or manual migration command is needed.

For local development outside the container, set `DB_JDBC_URL=jdbc:postgresql://127.0.0.1:5432/measurement_reference_service` and inject `FLYWAY_DB_PASSWORD` in an isolated migration shell. Run `./scripts/verify.sh migrate`. Start the API only after a successful exit, in a separate environment containing only the read credentials.

```bash
export DB_REACTIVE_URL=postgresql://127.0.0.1:5432/measurement_reference_service
# Inject DB_PASSWORD for measurement_reference_runtime through the runtime secret manager.
QUARKUS_HTTP_HOST=127.0.0.1 QUARKUS_MANAGEMENT_HOST=127.0.0.1 \
  java -jar build/quarkus-app/quarkus-run.jar
```

See [database operations](docs/database.md) for verification and recovery. The database model is in [catalog.dbml](docs/catalog.dbml). Flyway owns [ordered SQL migrations](src/main/resources/db/migration). Never edit applied versions. Add a forward migration with stable UUIDv7 IDs, explicit UTC timestamps, provenance and integer coefficient tokens validated by `check_coefficient` before numeric assignment. End each publication with `SELECT validate_catalog()`. Keep historical unit families, code assignments and revisions immutable. A correction appends a new effective revision. Hibernate performs only reactive reads under the runtime role.

## Private HTTP contract

Only a trusted ingress or authorized technical caller may reach the application. Ingress authenticates the actor, removes caller-supplied internal context and supplies one canonical lowercase UUID in `Process-Id` and one nonblank opaque `User-Id` of 1–128 Unicode code points. Avoid controls and comma-folded values. The service echoes a valid process ID even on subsequent errors. Actor identity is never echoed. Tenant and company scope have no effect. Clients should use the [published OpenAPI contract](src/main/resources/META-INF/openapi.yaml) and adapt their own lookup routes and headers before rollout.

| Method | Path under /api/v1 | Result |
| --- | --- | --- |
| GET | /quantity-kinds/list | Quantity kinds with reference codes and value type requirements |
| GET | /measurement-units/list | Preferred CORE spelling per unit, active by default |
| GET | /measurement-units/resolve | Requested identifier, preferred spelling, activity and conversion availability |
| POST | /measurement-units/validate | Ordered per-position outcomes for 1–100 items, including duplicates |
| POST | /measurements/convert | Decimal string, rounding flag and both effective rule IDs |

These examples use the Quadlet's loopback port on the VPS. For the standalone JVM command above, use `http://127.0.0.1:8080/api/v1` instead.

```bash
base=http://127.0.0.1:8085/api/v1
headers=(-H 'Process-Id: 01234567-89ab-4cde-8abc-0123456789ab' -H 'User-Id: example-actor')
curl -sS "${headers[@]}" "$base/quantity-kinds/list?page=0&limit=20"
curl -sS "${headers[@]}" "$base/measurement-units/list?quantityKind=LENGTH&isActive=true"
curl -sS "${headers[@]}" "$base/measurement-units/resolve?system=CORE&code=KGM"
curl -sS "${headers[@]}" "$base/measurement-units/resolve?system=UCUM_CS&code=m%2Fs"
curl -sS "${headers[@]}" "$base/measurement-units/validate" \
  -H 'Content-Type: application/json' -d '{"items":[{"system":"CORE","code":"KG","expectedQuantityKind":"MASS"},{"system":"UCUM_CS","code":"KG"}]}'
curl -sS "${headers[@]}" "$base/measurements/convert" \
  -H 'Content-Type: application/json' \
  -d '{"value":"90","from":{"system":"CORE","code":"MIN"},"to":{"system":"CORE","code":"HUR"},"scale":2,"roundingMode":"UNNECESSARY"}'
```

The validation example accepts CORE:KG and rejects UCUM_CS:KG. UCUM_CS:kg, CORE:KG and UNECE_REC20:KGM resolve to CORE:KGM. Symbols are for display. List pages start at zero, default to 20 entries and allow 1–100. Totals remain in the envelope even beyond the last page. Historical inactive spellings remain resolvable. A missing conversion rule does not invalidate a unit.

## Exact decimal policy

The conversion above returns `"1.50"` with `rounded=false`. Supply a plain decimal string of at most 60 digits including up to 30 fractional digits. An optional leading minus is allowed. Supply an integer scale from 0 through 30 and an explicit Java rounding mode. A calculation reads both revisions in one statement at one UTC instant truncated to microseconds. Each transform is `reference = (A × value + B) / D`. The engine combines the rational transforms with integers and rounds only at final division. Padding zeros is exact.

Use `valueType` only for temperature. A `POINT` uses both offsets and must be at or above absolute zero before rounding. An `INTERVAL` ignores both offsets and may be negative. For example, 20 CEL becomes 68 FAH as a point and 36 FAH as an interval. Different semantic kinds remain incompatible even when their dimensions match. No density, packaging, elapsed time or product rules are inferred.

## Operations and troubleshooting

The private management interface on port 9000 exposes `/q/health/live`, `/q/health/ready`, `/q/metrics` and `/q/openapi?format=json` without business headers. Readiness checks the effective reference set and all three validated V3 coefficient constraints under the read-only role with a deadline. It does not need access to Flyway history. Check migration success, connectivity and grants if readiness fails. Liveness is independent of PostgreSQL. Use the validated process ID to correlate completion events. Operation and conversion metrics use fixed route and outcome categories.

JSON envelopes include numeric `status` matching HTTP, stable `code` and optional `data` or field-level `errors`. The API omits nulls and preserves false and empty arrays. Fix context or field errors on 400, review the namespace for 404 UNKNOWN_UNIT, and check method and media type on 405 or 415. For 422 review activity, family, rule availability, absolute zero or precision. ROUNDING_REQUIRED means the selected scale cannot express the exact result under UNNECESSARY. A 503 REFERENCE_STORE_UNAVAILABLE warrants a bounded retry after recovery. Investigate 500 with the process ID. Avoid logging bodies or credentials.
