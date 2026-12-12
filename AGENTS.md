# Measurement Reference Service

This service provides reusable measurement systems, physical quantities, units,
equivalences and conversions. Keep product-specific rules in the consuming service.

## Consult architecture decisions in Notion

The [enterprise ADR registry](https://app.notion.com/p/434f269f32d681dba508dde7445bced9)
is the source of truth for architecture decisions. Use an authorized Notion
connector or MCP server with read access. Keep the records in Notion. Do not
commit copies, credentials, access tokens or private decision text here.

Before designing, implementing or reviewing a change:

1. Open the linked database and identify its data source. Query all rows where
   `Estado` is `Aceptada`. Follow pagination until the result is complete.
   Do not rely on a saved view, a keyword search or a fixed list of ADR IDs.
2. Assess each decision using `Alcance`. Evaluate every `Transversal` decision
   and check the conditions of each `Tecnológico` decision. For `Proyecto` and
   `Servicio`, check `Proyectos` and `Servicios` against the actual scope.
   Filtering only by `measurement-reference-service` can miss shared rules.
3. For initial design, read every accepted record in full. For later changes,
   read all relevant or uncertain records, including their conditions, exceptions
   and verification criteria. Distinguish accepted requirements from examples,
   proposed options and open questions. Follow `Sustituida por` to the current
   decision and verify its status before applying it.
4. Apply the decisions to the requested scope. When a rule is conditional,
   explain whether the condition holds before adding infrastructure or dependencies.
   If a conflict remains, cite the affected `Código ADR`, describe the impact
   and flag the specific choice that needs resolution. Continue independent work.
5. If Notion is unavailable or results are incomplete, report what could not be
   verified. Continue work that does not depend on those decisions. Do not infer
   missing requirements or claim architectural compliance.

## Implementation and verification

- Write code, tests, API contracts, logs and project documentation in English.
- Use TDD for behavior changes. Start with a failing test, implement the smallest
  change that passes, then refactor.
- For conversions, test compatible and incompatible quantities, precision and
  rounding according to the contract. Cover relevant failure cases.
- In the task summary or review, cite applicable ADR IDs and connect each to a
  design choice, code path or test. For initial design, account for every accepted
  ADR, including the reason for any exclusion. Report tests actually run and
  checks still pending. Acceptance in Notion alone does not establish compliance.
