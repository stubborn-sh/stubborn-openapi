# ADR 0004: AsyncAPI 3 Support Without an AsyncAPI Parser Library

## Status

Accepted

## Context

stubborn-sh/stubborn-openapi#45 asks for AsyncAPI 3.0 documents to be converted into
messaging contracts and for contracts to be checked against them. Real documents are split
over many files, and AsyncAPI requires an operation to reference its channel in the root
file (`../../asyncapi.yaml#/channels/...`), so references go back and forth between files.
Payloads are often OpenAPI 3.0 schemas (`schemaFormat: application/vnd.oai.openapi`)
shared with the REST API. Kafka record keys and tombstones have to be expressed in a
contract.

There is no maintained Java AsyncAPI 3 parser that resolves references across files: the
reference parser is JavaScript, and `com.asyncapi:asyncapi-core` is a data model without
reference resolution or schema validation.

## Decision

- **Read AsyncAPI documents with Jackson 2** (already used by swagger-parser) and a small
  `$ref` resolver that keeps, for every node, the file and JSON pointer it comes from. A
  reference is resolved relative to the file it is in; two references to one definition
  resolve to the same location, which is how "the message is one of the operation's
  messages" is decided. Remote (`http:`) references are rejected.
- **Validate schemas with networknt `json-schema-validator`** (already on the classpath
  through swagger-parser, now declared explicitly at the same version). Schemas are inlined
  first; OpenAPI 3.0 schemas are converted to JSON Schema (`nullable` becomes a `"null"`
  type) and validated as draft 4; AsyncAPI schemas as draft 7.
- **Kafka keys and tombstones go in the contract's `metadata.kafka.outputMessage`**
  (`key`, `keyMatcher`, `tombstone`), as Stubborn Contract defines them
  (stubborn-sh/stubborn-contract#277), not in new contract fields.
- **The OpenAPI and AsyncAPI validators share one contracts directory**: each skips the
  other's contracts (HTTP vs messaging).

## Consequences

- **Positive**: No new third-party dependency; multi-file documents work as AsyncAPI
  prescribes them
- **Positive**: The contract format stays the same; the generated contracts work with any
  Stubborn Contract version, and the key and tombstone take effect from the version that
  reads `metadata.kafka.outputMessage`
- **Positive**: One schema per definition: an OpenAPI component schema is checked for both
  the REST API and the Kafka payload
- **Negative**: Only the AsyncAPI features listed in Feature 6 are supported; payloads in
  Avro or Protobuf `schemaFormat`s are not checked
- **Negative**: The OpenAPI validator no longer reports messaging contracts as violations
  ("Contract must define request method ..."), which it did before
