# Stubborn OpenAPI Validator

Validates [Spring Cloud Contract](https://spring.io/projects/spring-cloud-contract) DSL files against OpenAPI specifications, and messaging contracts against AsyncAPI 3 documents.

**No Stubborn dependency required** -- use this standalone with any Spring Cloud Contract project.

## Features

- Validate SCC contracts (YAML, Groovy, Java) against an OpenAPI spec
- Convert OpenAPI 3.x specs to SCC contract DSL
- JUnit 5 extension for automated validation in tests
- Detect missing endpoints, invalid status codes, schema mismatches
- Convert `x-contracts` in AsyncAPI 3 documents to messaging contracts, including Kafka record keys and tombstones
- Validate messaging contracts against an AsyncAPI 3 document: destination, Kafka key, payload and headers

## Usage

Requires Java 17 or later.

Add the dependency:

```xml
<dependency>
    <groupId>sh.stubborn</groupId>
    <artifactId>stubborn-openapi-validator</artifactId>
    <version>0.2.0-SNAPSHOT</version>
    <scope>test</scope>
</dependency>
```

Snapshots are published to Maven Central. To resolve them, add:

```xml
<repositories>
    <repository>
        <id>central-snapshots</id>
        <url>https://central.sonatype.com/repository/maven-snapshots/</url>
        <snapshots><enabled>true</enabled></snapshots>
        <releases><enabled>false</enabled></releases>
    </repository>
</repositories>
```

Use the JUnit 5 extension. The annotation is meta-annotated with
`@ExtendWith`, so applying it registers the extension. Both the OpenAPI spec
and the contracts directory are required:

```java
@VerifyContractsAgainstOpenApi(
        openApiSpec = "src/test/resources/openapi/my-service.yml",
        contractsDir = "src/test/resources/contracts")
class ContractValidationTest {
    // Every contract under contractsDir is validated against the OpenAPI spec
}
```

## AsyncAPI 3

A Kafka topic described in AsyncAPI can carry its contracts in `x-contracts`, like an
OpenAPI operation. The document can be split over many files; an operation references its
channel in the root file, as AsyncAPI requires.

```yaml
# asyncapi.yaml
asyncapi: 3.0.0
info: { title: Product events, version: 1.0.0 }
channels:
  product.events:
    $ref: ./async/channels/product-events.yaml
operations:
  publishProductEvents:
    $ref: ./async/operations/publishProductEvents.yaml
```

```yaml
# async/operations/publishProductEvents.yaml
action: send
channel:
  $ref: '../../asyncapi.yaml#/channels/product.events'
messages:
  - $ref: '../../asyncapi.yaml#/channels/product.events/messages/ProductRecord'
  - $ref: '../../asyncapi.yaml#/channels/product.events/messages/ProductTombstone'
x-contracts:
  - contractId: 1
    name: publishProductEvents-created
    serviceName: product-service
    triggeredBy: createProduct()
  - contractId: 2
    name: publishProductEvents-deleted
    serviceName: product-service
    triggeredBy: deleteProduct()
```

```yaml
# async/messages/ProductRecord.yaml (ProductTombstone.yaml has `payload: { type: 'null' }`)
name: ProductRecord
payload:
  schemaFormat: application/vnd.oai.openapi;version=3.0.0
  schema:
    $ref: ../../components/schemas/Product.yaml
bindings:
  kafka:
    key:
      $ref: ../schemas/ProductKey.yaml
x-contracts:
  - contractId: 1
    key: SKU-12345
    body:
      sku: SKU-12345
      name: Coffee mug
```

**Conversion.** With this library on the Stubborn Contract plugin's classpath, the root
file in the contracts directory becomes one messaging contract per `x-contracts` entry of
a `send` operation. `sentTo` is the channel's `address`. The message's `key` (and an
optional `keyMatcher`) go to the contract's `metadata.kafka.outputMessage`, and a message
whose payload is `type: 'null'` becomes a tombstone (`tombstone: true`, no body). Stubborn
Contract uses that metadata from the version that supports Kafka keys and tombstones
(stubborn-sh/stubborn-contract#277).

**Validation.** Messaging contracts written by hand are checked against the document:

```java
@VerifyContractsAgainstAsyncApi(
        asyncApiDocument = "src/main/resources/asyncapi.yaml",
        contractsDir = "src/test/resources/contracts")
class ContractsMatchAsyncApiTest {
}
```

or from the command line:

```bash
java -cp ... sh.stubborn.contract.openapi.validation.AsyncApiContractsVerifierMain asyncapi.yaml src/test/resources/contracts
```

A contract matches if its `sentTo` is a channel's `address`, a `send` operation publishes
to that channel, and one of the operation's messages accepts it: the Kafka key matches
`bindings.kafka.key`, the body matches the payload schema (or the contract is a tombstone
and the payload is `type: 'null'`), and the headers match the headers schema (including
headers from message traits). HTTP contracts in the same directory are skipped, and the
OpenAPI validator skips messaging contracts, so one directory can hold both. Payloads in
Avro or Protobuf `schemaFormat`s are not checked. See
[the feature spec](docs/specs/006-asyncapi-contracts.md) for every rule.

## Multi-service specifications

When a single OpenAPI 3 or AsyncAPI 3 specification carries `x-contracts` for multiple
services (e.g. `orders-service` and `inventory-service`), two workflows produce isolated
`contracts/<serviceName>/` and `mappings/<serviceName>/` directories in the stubs jar:

1. **Export from one specification file** (recommended when one bundled spec serves
   several services):

   ```bash
   java -cp ... sh.stubborn.contract.openapi.converter.ExportContractsMain \
       api.yaml \
       target/generated-contracts \
       orders-service,inventory-service
   ```

   This parses the specification once and writes SCC YAML contracts to
   `target/generated-contracts/orders-service/*.yml` and
   `target/generated-contracts/inventory-service/*.yml` (copying any referenced
   `bodyFromFile` payloads alongside them), ready for the Stubborn Contract Maven or
   Gradle plugin. The third argument is optional (`scc.enabled.service-names` is used
   when omitted, or all services when unset). The same functionality is available from
   Java via `ContractsExporter`.

2. **Directory-scoped SPI conversion** (when specs sit directly under `src/contracts/`):

   ```
   src/contracts/orders-service/api.yaml
   src/contracts/inventory-service/api.yaml
   ```

   With `-Dscc.enabled.service-names=orders-service,inventory-service` (or unset),
   `OpenApiContractConverter` and `AsyncApiContractConverter` scope each file to its
   immediate parent directory's service name, so each directory receives only its own
   contracts and WireMock mappings.

See [the feature spec](docs/specs/007-service-grouped-contracts.md) for every rule.

## Links

- [Stubborn](https://stubborn.sh) -- contract governance platform
- [Spring Cloud Contract](https://spring.io/projects/spring-cloud-contract)
