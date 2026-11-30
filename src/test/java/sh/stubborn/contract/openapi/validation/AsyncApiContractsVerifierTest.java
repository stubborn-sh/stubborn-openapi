/*
 * Copyright 2026-present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package sh.stubborn.contract.openapi.validation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jspecify.annotations.NullUnmarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

@NullUnmarked
class AsyncApiContractsVerifierTest {

	static final Path PRODUCT_EVENTS = Path.of("src/test/resources/asyncapi/product-events/asyncapi.yaml");

	private final AsyncApiContractsVerifier verifier = new AsyncApiContractsVerifier();

	@TempDir
	Path contracts;

	private Path write(String name, String content) {
		try {
			Path file = this.contracts.resolve(name);
			Files.createDirectories(file.getParent());
			return Files.writeString(file, content);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private List<String> violations() {
		return violations(PRODUCT_EVENTS);
	}

	private List<String> violations(Path document) {
		return this.verifier.verify(document, this.contracts)
			.violations()
			.stream()
			.map((violation) -> violation.contractName() + ": " + violation.message())
			.toList();
	}

	/** A record contract; {@code key}, {@code headers} and {@code body} are YAML. */
	private static String record(String sentTo, String key, String headers, String body) {
		return """
				label: product
				input:
				  triggeredBy: createProduct()
				outputMessage:
				  sentTo: %s
				  headers:
				    %s
				  body:
				    %s
				metadata:
				  kafka:
				    outputMessage:
				      %s
				""".formatted(sentTo, headers, body, key);
	}

	private static String validRecord() {
		return record("product.events", "key: SKU-12345", "eventType: PRODUCT_UPSERTED",
				"sku: SKU-12345\n    name: Coffee mug");
	}

	private static String tombstone(String key, String headers) {
		return """
				label: deleted
				input:
				  triggeredBy: deleteProduct()
				outputMessage:
				  sentTo: product.events
				  headers:
				    %s
				metadata:
				  kafka:
				    outputMessage:
				      %s
				      tombstone: true
				""".formatted(headers, key);
	}

	@Test
	void accepts_contracts_that_match_a_message_of_the_operation() {
		write("created.yml", validRecord());
		write("deleted.yml", tombstone("key: SKU-12345", "eventType: PRODUCT_DELETED"));

		AsyncApiVerificationReport report = this.verifier.verify(PRODUCT_EVENTS, this.contracts);

		assertThat(report.hasViolations()).isFalse();
		assertThat(report.render()).isEqualTo("✅ All messaging contracts match the AsyncAPI document.");
	}

	@Test
	void reports_a_destination_without_a_channel() {
		write("wrong-topic.yml",
				record("orders", "key: SKU-1", "eventType: PRODUCT_UPSERTED", "sku: SKU-1\n    name: Mug"));

		assertThat(violations()).containsExactly("wrong-topic: No AsyncAPI channel has the address 'orders'");
	}

	@Test
	void reports_every_message_a_contract_does_not_match() {
		write("bad.yml", record("product.events", "key: ORDER-1", "eventType: SOMETHING_ELSE", "sku: SKU-1"));

		assertThat(violations()).singleElement()
			.asString()
			.startsWith("bad: Contract matches no message that operation publishProductEvents sends to "
					+ "'product.events': ProductRecord: ")
			// the key does not match the key pattern
			.contains("ProductRecord: key: $: does not match the regex pattern ^SKU-[0-9]+$")
			// the header is not one of the enum values
			.containsPattern("ProductRecord: [^|]*headers: [^|]*eventType")
			// the body lacks the required name
			.containsPattern("ProductRecord: [^|]*payload: [^|]*name")
			.contains("| ProductTombstone: ")
			.containsPattern("ProductTombstone: .*the message is a tombstone \\(payload type 'null'\\), but the "
					+ "contract is not");
	}

	@Test
	void reports_a_missing_key_and_a_tombstone_the_document_does_not_allow() {
		write("no-key.yml",
				record("product.events", "{}", "eventType: PRODUCT_UPSERTED", "sku: SKU-12345\n    name: Coffee mug"));
		write("tombstone-with-body.yml", tombstone("key: SKU-12345", "eventType: PRODUCT_DELETED").replace("  headers:",
				"  body:\n    sku: SKU-1\n  headers:"));

		List<String> violations = violations();

		assertThat(violations).hasSize(2);
		assertThat(violations.get(0)).startsWith("no-key: ")
			.contains("ProductRecord: the message has a Kafka key (bindings.kafka.key), but the contract sets none "
					+ "(metadata.kafka.outputMessage.key)");
		assertThat(violations.get(1)).startsWith("tombstone-with-body: ")
			.contains("ProductTombstone: a tombstone contract must not have a body")
			.containsPattern("ProductRecord: .*payload: ");
	}

	@Test
	void skips_http_ignored_and_in_progress_contracts_and_reports_unparsable_files() {
		write("http.yml", """
				request:
				  method: GET
				  url: /products
				response:
				  status: 200
				""");
		write("ignored.yml", "ignored: true\n" + record("nowhere", "{}", "{}", "{}"));
		write("in-progress.yml", "inProgress: true\n" + record("nowhere", "{}", "{}", "{}"));
		write("broken.groovy", "this is not a contract {");

		assertThat(violations()).singleElement().asString().startsWith("broken.groovy: Failed to parse contract file");
	}

	@Test
	void reports_a_messaging_contract_without_a_destination() {
		write("no-destination.groovy", """
				org.springframework.cloud.contract.spec.Contract.make {
				    label 'no_destination'
				    input { triggeredBy('send()') }
				    outputMessage { body(id: 1) }
				}
				""");

		assertThat(violations()).containsExactly("no-destination: Messaging contract must define outputMessage.sentTo");
	}

	@Test
	void reports_a_channel_nobody_sends_to(@TempDir Path documents) throws IOException {
		Path document = Files.writeString(documents.resolve("asyncapi.yaml"), """
				asyncapi: 3.0.0
				channels:
				  product.events:
				    address: product.events
				operations:
				  consume:
				    action: receive
				    channel:
				      $ref: '#/channels/product.events'
				""");
		write("created.yml", validRecord());

		assertThat(violations(document)).containsExactly("created: No AsyncAPI operation with action 'send' "
				+ "publishes to 'product.events' (channel product.events)");
	}

	@Test
	void does_not_check_bodies_it_cannot_read_as_json(@TempDir Path documents) throws IOException {
		Path document = Files.writeString(documents.resolve("asyncapi.yaml"), """
				asyncapi: 3.0.0
				channels:
				  numbers:
				    address: numbers
				    messages:
				      Number:
				        payload:
				          type: integer
				      Avro:
				        payload:
				          schemaFormat: application/vnd.apache.avro;version=1.9.0
				          schema: {type: record}
				  texts:
				    address: texts
				    messages:
				      Text:
				        headers:
				          type: object
				          properties:
				            count: {type: integer}
				            flag: {type: boolean}
				            name: {type: string}
				        payload:
				          type: object
				          properties:
				            id: {type: integer}
				operations:
				  sendNumbers:
				    action: send
				    channel:
				      $ref: '#/channels/numbers'
				    messages:
				      - $ref: '#/channels/numbers/messages/Number'
				  sendAvro:
				    action: send
				    channel:
				      $ref: '#/channels/numbers'
				    messages:
				      - $ref: '#/channels/numbers/messages/Avro'
				  sendTexts:
				    action: send
				    channel:
				      $ref: '#/channels/texts'
				""");
		// a body with a regular expression on the stub side cannot be checked
		write("regex.groovy", """
				org.springframework.cloud.contract.spec.Contract.make {
				    input { triggeredBy('send()') }
				    outputMessage {
				        sentTo('numbers')
				        body(value: $(consumer(regex('[0-9]+')), producer('1')))
				    }
				}
				""");
		// a body in an unsupported format is not checked: the Avro message accepts it
		write("text.yml", """
				input:
				  triggeredBy: send()
				outputMessage:
				  sentTo: numbers
				  body: not a number
				""");
		// JSON text bodies are parsed; headers are typed as the schema declares
		write("json-text.yml", """
				input:
				  triggeredBy: send()
				outputMessage:
				  sentTo: texts
				  headers:
				    count: "3"
				    flag: "true"
				    name: "7"
				  body: '{"id": 1}'
				""");
		write("broken-json-text.yml", """
				input:
				  triggeredBy: send()
				outputMessage:
				  sentTo: texts
				  headers:
				    count: three
				  body: '{"id": '
				""");

		List<String> violations = violations(document);

		assertThat(violations).singleElement()
			.asString()
			.startsWith("broken-json-text: Contract matches no message that operation sendTexts sends to "
					+ "'texts': Text: ")
			.contains("headers: ")
			.contains("payload: ");
	}

	@Test
	void checks_the_values_the_stub_sends(@TempDir Path documents) throws IOException {
		Path document = Files.writeString(documents.resolve("asyncapi.yaml"), """
				asyncapi: 3.0.0
				channels:
				  items:
				    address: items
				    messages:
				      Items:
				        headers:
				          type: object
				          properties:
				            count: {type: integer}
				        payload:
				          type: array
				          items:
				            type: object
				            properties:
				              id: {type: integer}
				              active: {type: boolean}
				              note: {type: ['string', 'null']}
				operations:
				  sendItems:
				    action: send
				    channel:
				      $ref: '#/channels/items'
				""");
		Files.writeString(this.contracts.resolve("payload.bin"), "binary");
		// a list body with numbers, booleans and nulls; a numeric header; a header the
		// schema does not declare
		write("list.yml", """
				input:
				  triggeredBy: send()
				outputMessage:
				  sentTo: items
				  headers:
				    count: 2
				    traceId: abc
				  body:
				    - id: 1
				      active: true
				      note: null
				""");
		// no body to check, and a binary body that is not checked
		write("no-body.yml", "input:\n  triggeredBy: send()\noutputMessage:\n  sentTo: items\n");
		write("binary.yml", "input:\n  triggeredBy: send()\noutputMessage:\n  sentTo: items\n"
				+ "  bodyFromFileAsBytes: payload.bin\n");
		// a destination that is a regular expression on the stub side is checked by its
		// concrete side
		write("regex-destination.groovy", """
				org.springframework.cloud.contract.spec.Contract.make {
				    input { triggeredBy('send()') }
				    outputMessage {
				        sentTo($(consumer(regex('it.*')), producer('items')))
				        body([[id: 2]])
				    }
				}
				""");
		// header values that are not integers: empty, an array, text
		write("bad-headers.yml", """
				input:
				  triggeredBy: send()
				outputMessage:
				  sentTo: items
				  headers:
				    count: ''
				  body: []
				""");
		write("array-header.yml", """
				input:
				  triggeredBy: send()
				outputMessage:
				  sentTo: items
				  headers:
				    count: '[1]'
				  body: [{id: x}]
				""");

		List<String> violations = violations(document);

		assertThat(violations).hasSize(2);
		assertThat(violations.get(0)).startsWith("array-header: ").contains("headers: $.count").contains("payload: ");
		assertThat(violations.get(1)).startsWith("bad-headers: ").contains("headers: $.count");
	}

	@Test
	void reports_documents_and_directories_that_cannot_be_read(@TempDir Path documents) throws IOException {
		Path missing = documents.resolve("missing.yaml");
		Path broken = Files.writeString(documents.resolve("broken.yaml"), "asyncapi: 2.6.0\n");

		assertThat(this.verifier.verify(missing, this.contracts).violations()).singleElement()
			.satisfies((violation) -> {
				assertThat(violation.sourcePath()).isEqualTo(missing);
				assertThat(violation.contractName()).isEqualTo("AsyncAPI");
				assertThat(violation.message()).isEqualTo("AsyncAPI document does not exist");
			});
		assertThat(this.verifier.verify(PRODUCT_EVENTS, this.contracts.resolve("missing")).violations())
			.extracting(AsyncApiContractViolation::message)
			.containsExactly("Contracts directory does not exist");
		assertThat(violations(broken)).singleElement()
			.asString()
			.startsWith("AsyncAPI: Failed to read AsyncAPI document: Not an AsyncAPI 3 document");
	}

	@Test
	void checks_the_contracts_converted_from_the_document_itself() throws IOException {
		Path documentDir = PRODUCT_EVENTS.getParent();
		try (var files = Files.walk(documentDir)) {
			for (Path file : files.filter(Files::isRegularFile).toList()) {
				Path target = this.contracts.resolve(documentDir.relativize(file).toString());
				Files.createDirectories(target.getParent());
				Files.copy(file, target);
			}
		}

		// the AsyncAPI converter turns the document's x-contracts into contracts, which
		// match the document; the split files are not contracts
		assertThat(violations()).isEmpty();
	}

}
