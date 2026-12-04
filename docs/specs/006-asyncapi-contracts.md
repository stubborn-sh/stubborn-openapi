# Feature 6: AsyncAPI 3 Contracts (Conversion and Validation)

## What

Two things for AsyncAPI 3.0 documents, mirroring what the library does for OpenAPI:

1. **Converter** — `x-contracts` in an AsyncAPI document become messaging contracts
   (`AsyncApiContractConverter`, a `ContractConverter` registered through the SPI).
2. **Validator** — messaging contracts written by hand are checked against an AsyncAPI
   document (`AsyncApiContractsVerifier`, the `AsyncApiContractsVerifierMain` CLI and the
   `@VerifyContractsAgainstAsyncApi` JUnit 5 extension).

Kafka record keys and tombstones are carried in the contract's
`metadata.kafka.outputMessage` section (`key`, `keyMatcher`, `tombstone`), as defined by
Stubborn Contract (stubborn-sh/stubborn-contract#277). The core contract format is not
changed.

## Why

A project often describes its REST API in OpenAPI and its Kafka topics in AsyncAPI.
Messaging contracts had to be written apart from the AsyncAPI document, and nothing
checked that the two agree (stubborn-sh/stubborn-openapi#45).

## How (High Level)

`AsyncApiDocument` reads the root file and every file it references. `$ref`s are resolved
relative to the file they are in (`./x.yaml`, `#/a/b`, `../../asyncapi.yaml#/channels/c`),
so an operation can reference its channel in the root file, as AsyncAPI requires. Two
references to one definition resolve to the same message. Message traits are merged into
the message (JSON merge: objects field by field, the message wins). Schemas are inlined
(no `$ref` left) and validated with networknt `json-schema-validator`.

## API

```java
// Converter: automatic through the ContractConverter SPI (Maven/Gradle plugins), or
Collection<Contract> contracts = new AsyncApiContractConverter().convertFrom(new File("asyncapi.yaml"));

// Validator
AsyncApiVerificationReport report = new AsyncApiContractsVerifier()
    .verify(Path.of("asyncapi.yaml"), Path.of("src/test/resources/contracts"));

@VerifyContractsAgainstAsyncApi(asyncApiDocument = "src/main/resources/asyncapi.yaml",
        contractsDir = "src/test/resources/contracts")
class ContractsMatchAsyncApiTest { }
```

```bash
java -cp ... sh.stubborn.contract.openapi.validation.AsyncApiContractsVerifierMain asyncapi.yaml contracts/
```

### x-contracts

```yaml
# on an operation with action: send
x-contracts:
  - contractId: 1
    name: publishProductEvents-created   # default: <operationId>-<contractId>
    serviceName: product-service         # filtered by scc.enabled.service-names
    triggeredBy: createProduct()
    description: ...                     # also label, priority, ignored

# on a message of that operation, same contractId
x-contracts:
  - contractId: 1
    key: SKU-12345                       # -> metadata.kafka.outputMessage.key
    keyMatcher: { regex: 'SKU-[0-9]+' }  # -> metadata.kafka.outputMessage.keyMatcher
    headers: { eventType: PRODUCT_UPSERTED }
    body: { sku: SKU-12345, name: Coffee mug }   # or bodyFromFile / bodyFromFileAsBytes
    matchers: { body: [ { path: $.sku, type: by_regex, value: 'SKU-[0-9]+' } ] }
```

## Business Rules

### Converter

1. Only the root file of a document is accepted: a `.yml`, `.yaml` or `.json` file whose first entry is `asyncapi`; the files it is split into are read through it
2. Only `asyncapi: 3.x` documents are read; anything else fails with "Not an AsyncAPI 3 document"
3. Each `x-contracts` entry of an operation with `action: send` is a contract; `receive` operations are ignored
4. The contract's message is the operation's message whose `x-contracts` has the same `contractId` (compared as text); if none has, and the operation has exactly one message, that message
5. An operation that lists no `messages` has all messages of its channel
6. `sentTo` is the channel's `address`, or the channel's id if it has no address
7. A message whose payload is `type: 'null'` gives a tombstone contract (`metadata.kafka.outputMessage.tombstone: true`, no body)
8. `key` and `keyMatcher` go to `metadata.kafka.outputMessage`; a key schema's `pattern` is **not** turned into a `keyMatcher` on its own: an exact key is the stronger check
9. `bodyFromFile` and `bodyFromFileAsBytes` are relative to the document's directory and must be inside it
10. Contracts are selected by `serviceName` with the `scc.enabled.service-names` system property (and scoped to the immediate parent directory when it matches a service name, see [Feature 7](007-service-grouped-contracts.md)), as for OpenAPI

### Validator

11. HTTP contracts, and ignored or in-progress contracts, are skipped
12. A contract's `sentTo` must be the `address` of a channel; a parameter in an address (`orders.{region}`) matches any non-empty value; a channel without an address matches nothing
13. A `send` operation must exist on that channel
14. One of the messages of those operations must accept the contract; for each message:
    - if the message declares `bindings.kafka.key`, the contract must set a key, and the key must match the key schema (a numeric or boolean key schema reads the key as a number or boolean)
    - if the message is a tombstone (`payload: { type: 'null' }`), the contract must be a tombstone
    - a tombstone contract must not have a body, and `null` must match the payload schema
    - the body must match the payload schema
    - the headers must match the headers schema (a header is read as a number or boolean if its schema says so)
15. The body checked is the one the stub sends: a stub-side regular expression is replaced by a matching value; a binary body (`bodyFromFileAsBytes`) is not checked
16. Payload `schemaFormat`s: the AsyncAPI schema (default), `application/vnd.aai.asyncapi`, `application/schema+json` (`draft-04`, `draft-07`, `2019-09`, `2020-12`), `application/vnd.oai.openapi` 3.0 (`nullable` is supported) and 3.1; a payload in any other format (Avro, Protobuf, ...) is not checked
17. Remote (`http:`) `$ref`s are not followed

## Acceptance Criteria

### Multi-File Document

**Given** the document from stubborn-sh/stubborn-openapi#45, split over `asyncapi.yaml`, channel, operation, message, trait, key schema and OpenAPI component schema files
**When** it is read
**Then** the operation's channel and messages resolve to the channel and messages of the root `channels`
**And** the `CommonHeaders` trait's headers schema is part of both messages

### Record and Tombstone Contracts

**Given** that document with `x-contracts` for contract 1 (record) and contract 2 (tombstone)
**When** the converter processes it
**Then** contract 1 has `sentTo: product.events`, the body, `eventType` header and `metadata.kafka.outputMessage.key: SKU-12345`
**And** contract 2 has no body and `metadata.kafka.outputMessage` `key: SKU-12345`, `tombstone: true`

### Converted Contracts Validate

**Given** the contracts converted from a document
**When** they are validated against the same document
**Then** there are no violations

### Wrong Key, Header or Body

**Given** a contract with key `ORDER-1`, header `eventType: SOMETHING_ELSE` and a body without `name`
**When** it is validated against the document
**Then** the violation names each message of the operation and why it rejects the contract

### Mixed Contracts Directory

**Given** HTTP and messaging contracts in one directory
**When** the OpenAPI and the AsyncAPI validators check it
**Then** each checks only its own kind of contract

## Error Cases

| Situation | Result |
|---|---|
| AsyncAPI document missing | Violation: "AsyncAPI document does not exist" |
| Contracts directory missing | Violation: "Contracts directory does not exist" |
| Not AsyncAPI 3, unresolvable/remote/circular `$ref`, operation without a root channel | Violation: "Failed to read AsyncAPI document: ..." (validator); `IllegalStateException` naming the file (converter) |
| Contract without `sentTo` | Violation: "Messaging contract must define outputMessage.sentTo" |
| No channel with the address | Violation: "No AsyncAPI channel has the address '...'" |
| No `send` operation on the channel | Violation: "No AsyncAPI operation with action 'send' publishes to '...'" |
| No message accepts the contract | Violation: "Contract matches no message that operation ... sends to '...': <message>: <problems> \| ..." |
| Not exactly one message for a contract | `IllegalStateException`: "... needs exactly one of the operation's messages to have an x-contracts entry with that contractId, but found N" |
| Body on a tombstone message | `IllegalStateException`: "Contract '...' sets a body, but message '...' is a tombstone" |
| `bodyFromFile` missing or outside the document's directory | `IllegalStateException`: "File [...] is not present in ..." / "must be inside the directory of the document" |
