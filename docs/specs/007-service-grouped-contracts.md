# Feature 7: Service-Grouped Contract Conversion and Export

## What

Two ways to turn a single OpenAPI 3 or AsyncAPI 3 specification that serves multiple
services (`serviceName` on `x-contracts`) into isolated per-service contract directories
(`contracts/<serviceName>/` and `mappings/<serviceName>/`):

1. **Directory-scoped `serviceName` selection** in `OpenApiContractConverter` and
   `AsyncApiContractConverter` — when a specification sits directly inside a directory
   named after one of its services (e.g. `src/contracts/orders-service/api.yaml`), only
   that service's contracts are converted for that directory.
2. **Service-grouped contract exporter** (`ContractsExporter` and the
   `ExportContractsMain` CLI) — parses a specification once and writes SCC YAML contracts
   directly to `<outputDir>/<serviceName>/<name>.yml` (copying referenced `bodyFromFile`
   and `bodyFromFileAsBytes` payloads alongside them).

## Why

Teams sharing one OpenAPI or AsyncAPI specification across several services declare
`serviceName` on each `x-contracts` entry and enable all of them with
`-Dscc.enabled.service-names=orders-service,inventory-service`. Previously, converting
that specification in one stubs build wrote every YAML contract and WireMock mapping flat
into the specification's directory, preventing provider services from unpacking only their
own contracts by directory and preventing clients from distinguishing mappings per service
(stubborn-sh/stubborn-openapi#49).

## How (High Level)

`Oa3ToScc` and `AsyncApiToContracts` preserve each entry's `serviceName` alongside the
converted `YamlContract` (`NamedYamlContract`) and expose `declaredServiceNames(...)` for
the document.

- **SPI converters:** `ServiceNameVerifier.filterFor(sourceFile, declaredServices)`
  inspects the immediate parent directory of the specification file. When the parent
  directory names an enabled service (or, with `scc.enabled.service-names` unset, one of
  several services declared in the document), conversion of that file is scoped to that
  service. When the parent directory names a declared service that is not enabled, no
  contracts are converted for that directory. `OpenApiContractConverter.isAccepted` checks
  whether the specification declares any `x-contracts`, so filtered-out copies are still
  accepted as empty and removed by `ToYamlConverter` instead of being left as raw OpenAPI
  files in `contracts/`.
- **Exporter:** `ContractsExporter` auto-detects OpenAPI 3 or AsyncAPI 3, parses the
  specification once, validates `serviceName` and contract filenames as single path
  segments, rejects duplicate output paths, copies referenced payload files safely within
  the specification directory, and writes SCC YAML with `YamlContractConverter`.

## API

### SPI (directory-scoped conversion)

Place the specification in one subdirectory per service under `src/contracts/`:

```
src/contracts/orders-service/api.yaml
src/contracts/inventory-service/api.yaml
```

Build with `-Dscc.enabled.service-names=orders-service,inventory-service` (or without it):
`stubborn-contract-maven-plugin` produces `contracts/orders-service/*.yml`,
`contracts/inventory-service/*.yml`, `mappings/orders-service/*.json`, and
`mappings/inventory-service/*.json`.

### Java API

```java
ContractsExporter exporter = new ContractsExporter();

// Uses scc.enabled.service-names (or all services when unset):
ContractsExporter.ExportResult result = exporter.export(
        Path.of("api.yaml"),
        Path.of("target/generated-contracts"));

// Explicit service filter:
ContractsExporter.ExportResult filtered = exporter.export(
        Path.of("api.yaml"),
        Path.of("target/generated-contracts"),
        Set.of("orders-service", "inventory-service"));
```

### CLI

```bash
java -cp ... sh.stubborn.contract.openapi.converter.ExportContractsMain \
    api.yaml \
    target/generated-contracts \
    orders-service,inventory-service
```

The third argument is optional; when omitted, `scc.enabled.service-names` is used (or all
services when unset).

## Business Rules

### Directory-scoped selection (`ServiceNameVerifier`)

1. Only the immediate parent directory name of the specification file is inspected;
   ancestor directory names (such as a repository checkout folder) are never matched.
2. When `scc.enabled.service-names` has more than one service and the parent directory
   matches one of them, only contracts whose `serviceName` equals that directory name are
   selected (other services and contracts without `serviceName` are excluded).
3. When `scc.enabled.service-names` has exactly one service and the parent directory
   matches it, contracts with that `serviceName` or blank `serviceName` are selected
   (preserving backwards compatibility).
4. When `scc.enabled.service-names` is set and the parent directory matches a service
   declared in the specification that is not in `scc.enabled.service-names`, zero
   contracts are selected.
5. When `scc.enabled.service-names` is unset and the specification declares more than one
   distinct `serviceName`, a file inside a directory matching one of those names is scoped
   to that service.
6. In any neutral directory (such as `contracts/` or `openapi/`), filtering behaves
   identically to the flat `scc.enabled.service-names` rule.
7. `OpenApiContractConverter.isAccepted` returns `true` whenever a valid OpenAPI file
   declares at least one `x-contracts` entry, even if all entries are filtered out by
   `serviceName`, so `ToYamlConverter` removes the raw OpenAPI file instead of leaving it
   in the contracts output directory.

### Exporter (`ContractsExporter` and `ExportContractsMain`)

8. Auto-detects AsyncAPI 3 and OpenAPI 3 specifications; rejects other files.
9. Contracts with a non-blank `serviceName` are written to
   `<outputDir>/<serviceName>/<name>.yml`; contracts without `serviceName` are written to
   `<outputDir>/<name>.yml`.
10. If a contract omits `name`, the filename falls back to `Math.abs((long) hashCode())`,
    matching `YamlContractConverter`.
11. `serviceName` and contract filenames must be single path segments (no `/`, `\`, `.`,
    `..`, or NUL characters).
12. Duplicate output paths fail with `IllegalStateException`.
13. Referenced `bodyFromFile` and `bodyFromFileAsBytes` files (HTTP request/response or
    AsyncAPI `outputMessage`) must reside inside the specification's directory and are
    copied to the corresponding relative path inside the target directory.
14. `ExportContractsMain` exits with `0` on success, `1` if export fails, if zero
    contracts were exported, or if any explicitly requested service produced zero
    contracts, and `2` on invalid arguments.

## Acceptance Criteria

### Directory-Scoped OpenAPI Conversion

**Given** a multi-service OpenAPI spec with contracts for `orders-service` and `inventory-service`
**And** copies at `contracts/orders-service/api.yaml` and `contracts/inventory-service/api.yaml`
**And** `scc.enabled.service-names` set to `orders-service,inventory-service`
**When** `ToYamlConverter` and `RecursiveFilesConverter` process `contracts/`
**Then** `contracts/orders-service/` and `mappings/orders-service/` contain only `orders-service` artifacts
**And** `contracts/inventory-service/` and `mappings/inventory-service/` contain only `inventory-service` artifacts

### Single-Spec Export Grouped by Service

**Given** a single OpenAPI 3 or AsyncAPI 3 specification with contracts for `orders-service` and `inventory-service`
**When** `ContractsExporter.export(spec, outputDir)` runs
**Then** YAML contracts are written under `<outputDir>/orders-service/` and `<outputDir>/inventory-service/`
**And** the exported directory passes `OpenApiContractsVerifier` / `AsyncApiContractsVerifier` with zero violations

### CLI Fails Fast on Missing Service

**Given** an OpenAPI spec containing only `orders-service` contracts
**When** `ExportContractsMain` is invoked with `orders-service,unknown`
**Then** it prints an error naming `unknown` and exits with status `1`

## Error Cases

| Situation | Result |
|---|---|
| Specification file does not exist | `IllegalArgumentException` (CLI exit `1`) |
| File is neither OpenAPI 3 nor AsyncAPI 3 | `IllegalArgumentException` (CLI exit `1`) |
| `serviceName` or contract `name` contains path separators or `..` | `IllegalArgumentException` (CLI exit `1`) |
| Two contracts resolve to the same output file path | `IllegalStateException` (CLI exit `1`) |
| Referenced `bodyFromFile` missing or escapes spec directory | `IllegalStateException` (CLI exit `1`) |
| Explicitly requested service has zero contracts (CLI) | Error message naming missing service(s), exit `1` |
| Wrong CLI argument count | Usage printed to stderr, exit `2` |
