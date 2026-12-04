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

package sh.stubborn.contract.openapi.converter;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.spec.ContractConverter;
import sh.stubborn.contract.spec.ContractVerifierException;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.converter.YamlContractConverter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncApiContractConverterTest {

	private static final File PRODUCT_EVENTS = new File("src/test/resources/asyncapi/product-events/asyncapi.yaml");

	private final AsyncApiContractConverter converter = new AsyncApiContractConverter();

	@TempDir
	Path dir;

	@AfterEach
	void clearServiceNames() {
		System.clearProperty(ServiceNameVerifier.SERVICE_NAME_KEY);
	}

	private File write(String name, String content) {
		try {
			return Files.writeString(this.dir.resolve(name), content).toFile();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static Map<String, Object> kafka(Contract contract) {
		return (Map<String, Object>) ((Map<String, Object>) contract.getMetadata().get("kafka")).get("outputMessage");
	}

	@Test
	void is_registered_as_a_contract_converter() {
		assertThat(ServiceLoader.load(ContractConverter.class).stream().map(ServiceLoader.Provider::type))
			.contains(AsyncApiContractConverter.class, OpenApiContractConverter.class);
	}

	@Test
	void accepts_only_the_root_file_of_an_asyncapi_document() {
		assertThat(this.converter.isAccepted(PRODUCT_EVENTS)).isTrue();
		assertThat(this.converter.isAccepted(write("doc.json", "{\n  \"asyncapi\": \"3.0.0\"\n}"))).isTrue();
		assertThat(this.converter.isAccepted(write("inline.json", "{\"asyncapi\": \"3.0.0\"}"))).isTrue();
		assertThat(this.converter.isAccepted(write("commented.yml", "# events\n\nasyncapi: 3.0.0\n"))).isTrue();
		// the files the document is split into
		assertThat(this.converter
			.isAccepted(new File("src/test/resources/asyncapi/product-events/async/channels/product-events.yaml")))
			.isFalse();
		assertThat(this.converter.isAccepted(write("openapi.yaml", "openapi: 3.0.0\n"))).isFalse();
		assertThat(this.converter.isAccepted(write("empty.yaml", ""))).isFalse();
		assertThat(this.converter.isAccepted(write("contract.groovy", "asyncapi"))).isFalse();
		assertThat(this.converter.isAccepted(this.dir.resolve("missing.yaml").toFile())).isFalse();
		File notUtf8 = this.dir.resolve("binary.yaml").toFile();
		try {
			Files.write(notUtf8.toPath(), new byte[] { (byte) 0xC3, (byte) 0x28, '\n' });
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		assertThat(this.converter.isAccepted(notUtf8)).isFalse();
	}

	@Test
	void converts_the_issue_example_into_a_record_and_a_tombstone_contract() {
		List<Contract> contracts = List.copyOf(this.converter.convertFrom(PRODUCT_EVENTS));

		assertThat(contracts).hasSize(2);
		Contract created = contracts.get(0);
		assertThat(created.getName()).isEqualTo("publishProductEvents-created");
		assertThat(created.getInput().getTriggeredBy().getExecutionCommand()).isEqualTo("createProduct()");
		assertThat(created.getOutputMessage().getSentTo().getClientValue()).isEqualTo("product.events");
		assertThat(created.getOutputMessage().getHeaders().asStubSideMap()).containsEntry("eventType",
				"PRODUCT_UPSERTED");
		assertThat(created.getOutputMessage().getBody()).isNotNull();
		assertThat(kafka(created)).containsExactly(Map.entry("key", "SKU-12345"));
		Contract deleted = contracts.get(1);
		assertThat(deleted.getName()).isEqualTo("publishProductEvents-deleted");
		assertThat(deleted.getOutputMessage().getBody()).isNull();
		assertThat(kafka(deleted)).containsEntry("key", "SKU-12345").containsEntry("tombstone", true);
	}

	@Test
	void selects_contracts_by_service_name() {
		System.setProperty(ServiceNameVerifier.SERVICE_NAME_KEY, "other-service");

		assertThat(this.converter.convertFrom(PRODUCT_EVENTS)).isEmpty();
	}

	@Test
	void scopes_multi_service_asyncapi_contracts_to_parent_directory() throws IOException {
		String multiServiceDoc = """
				asyncapi: 3.0.0
				channels:
				  orders:
				    address: orders.events
				    messages:
				      OrderEvent:
				        x-contracts: [{ contractId: 1, key: ORD-1 }]
				  inventory:
				    address: inventory.events
				    messages:
				      InventoryEvent:
				        x-contracts: [{ contractId: 1, key: SKU-1 }]
				operations:
				  publishOrder:
				    action: send
				    channel: { $ref: '#/channels/orders' }
				    x-contracts:
				      - { contractId: 1, name: publishOrder-created, serviceName: orders-service, triggeredBy: order() }
				  publishInventory:
				    action: send
				    channel: { $ref: '#/channels/inventory' }
				    x-contracts:
				      - { contractId: 1, name: publishInventory-updated, serviceName: inventory-service, triggeredBy: stock() }
				""";
		Path ordersDir = Files.createDirectories(this.dir.resolve("orders-service"));
		Path inventoryDir = Files.createDirectories(this.dir.resolve("inventory-service"));
		File ordersDoc = Files.writeString(ordersDir.resolve("asyncapi.yaml"), multiServiceDoc).toFile();
		File inventoryDoc = Files.writeString(inventoryDir.resolve("asyncapi.yaml"), multiServiceDoc).toFile();
		System.setProperty(ServiceNameVerifier.SERVICE_NAME_KEY, "orders-service,inventory-service");

		assertThat(this.converter.convertFrom(ordersDoc)).extracting(Contract::getName)
			.containsExactly("publishOrder-created");
		assertThat(this.converter.convertFrom(inventoryDoc)).extracting(Contract::getName)
			.containsExactly("publishInventory-updated");
	}

	@Test
	void is_not_mistaken_for_a_yaml_contract() {
		assertThat(YamlContractConverter.INSTANCE.isAccepted(PRODUCT_EVENTS)).isFalse();
	}

	@Test
	void uses_the_only_message_and_passes_matchers_key_matcher_and_bodies_from_files_through() {
		File document = write("orders.yaml", """
				asyncapi: 3.0.0
				channels:
				  orders:
				    messages:
				      Order:
				        x-contracts:
				          - contractId: 2
				            key: 3f2b6c1e-8d4a-4f7b-9c2e-1a5d6e7f8a9b
				            keyMatcher:
				              predefined: uuid
				            bodyFromFile: order.json
				            matchers:
				              body:
				                - path: $.id
				                  type: by_regex
				                  predefined: uuid
				operations:
				  sendOrder:
				    action: send
				    channel:
				      $ref: '#/channels/orders'
				    x-contracts:
				      - contractId: 1
				        triggeredBy: createOrder()
				        description: an order
				        label: order_created
				        priority: 3
				        ignored: true
				      - contractId: 2
				        triggeredBy: createOrder()
				  receiveOrder:
				    action: receive
				    channel:
				      $ref: '#/channels/orders'
				    x-contracts:
				      - contractId: 3
				""");
		write("order.json", "{\"id\":\"3f2b6c1e-8d4a-4f7b-9c2e-1a5d6e7f8a9b\"}");

		List<Contract> contracts = List.copyOf(this.converter.convertFrom(document));

		// only the send operation's contracts; the channel has no address, so its id is
		// the destination
		assertThat(contracts).extracting(Contract::getName).containsExactly("sendOrder-1", "sendOrder-2");
		Contract first = contracts.get(0);
		assertThat(first.getDescription()).isEqualTo("an order");
		assertThat(first.getLabel()).isEqualTo("order_created");
		assertThat(first.getPriority()).isEqualTo(3);
		assertThat(first.getIgnored()).isTrue();
		assertThat(first.getOutputMessage().getSentTo().getClientValue()).isEqualTo("orders");
		assertThat(first.getMetadata()).isEmpty();
		Contract second = contracts.get(1);
		assertThat(kafka(second)).containsEntry("key", "3f2b6c1e-8d4a-4f7b-9c2e-1a5d6e7f8a9b")
			.containsEntry("keyMatcher", Map.of("predefined", "uuid"));
		assertThat(second.getOutputMessage().getBodyMatchers().matchers()).hasSize(1);
		assertThat(second.getOutputMessage().getBody()).isNotNull();
	}

	@Test
	void fails_when_the_message_of_a_contract_is_ambiguous_or_a_tombstone_has_a_body() {
		File ambiguous = write("ambiguous.yaml", """
				asyncapi: 3.0.0
				channels:
				  c:
				    address: c
				    messages:
				      A:
				        payload: {type: string}
				      B:
				        payload: {type: string}
				operations:
				  op:
				    action: send
				    channel:
				      $ref: '#/channels/c'
				    x-contracts:
				      - contractId: 1
				        name: no-message
				""");
		File tombstone = write("tombstone.yaml", """
				asyncapi: 3.0.0
				channels:
				  c:
				    address: c
				    messages:
				      Deleted:
				        payload: {type: 'null'}
				        x-contracts:
				          - contractId: 1
				            body: {id: 1}
				operations:
				  op:
				    action: send
				    channel:
				      $ref: '#/channels/c'
				    x-contracts:
				      - contractId: 1
				        name: deleted
				""");

		assertThatThrownBy(() -> this.converter.convertFrom(ambiguous)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("ambiguous.yaml")
			.hasMessageContaining("Contract 'no-message' (contractId 1) of operation 'op' needs exactly one");
		for (String body : List.of("body: {id: 1}", "bodyFromFile: x.json", "bodyFromFileAsBytes: x.bin")) {
			File file = write("tombstone-" + body.substring(0, 6) + ".yaml",
					read(tombstone).replace("body: {id: 1}", body));
			assertThatThrownBy(() -> this.converter.convertFrom(file)).as(body)
				.hasMessageContaining("Contract 'deleted' sets a body, but message 'Deleted' is a tombstone");
		}
		assertThatThrownBy(() -> this.converter.convertFrom(write("v2.yaml", "asyncapi: 2.6.0\n")))
			.hasMessageContaining("Not an AsyncAPI 3 document");
	}

	@Test
	void reads_bodies_from_files_in_the_document_directory_only() {
		String document = """
				asyncapi: 3.0.0
				channels:
				  c:
				    address: c
				    messages:
				      M:
				        x-contracts:
				          - contractId: 1
				            BODY
				operations:
				  op:
				    action: send
				    channel:
				      $ref: '#/channels/c'
				    x-contracts:
				      - contractId: 1
				        name: from-file
				""";
		write("payload.bin", "bytes");
		Contract bytes = List
			.copyOf(this.converter
				.convertFrom(write("bytes.yaml", document.replace("BODY", "bodyFromFileAsBytes: payload.bin"))))
			.get(0);
		assertThat(bytes.getOutputMessage().getBody()).isNotNull();

		assertThatThrownBy(() -> this.converter
			.convertFrom(write("missing.yaml", document.replace("BODY", "bodyFromFile: missing.json"))))
			.hasMessageContaining("File [missing.json] is not present");
		assertThatThrownBy(() -> this.converter
			.convertFrom(write("outside.yaml", document.replace("BODY", "bodyFromFile: ../outside.json"))))
			.hasMessageContaining("File [../outside.json] must be inside the directory of the document");
	}

	@Test
	void fails_when_two_messages_have_the_contract() {
		File twice = write("twice.yaml", """
				asyncapi: 3.0.0
				channels:
				  c:
				    address: c
				    messages:
				      A:
				        x-contracts: [{contractId: 1}]
				      B:
				        x-contracts: [{contractId: '1'}]
				operations:
				  op:
				    action: send
				    channel:
				      $ref: '#/channels/c'
				    x-contracts:
				      - contractId: 1
				""");

		assertThatThrownBy(() -> this.converter.convertFrom(twice))
			.hasMessageContaining("Contract 'op-1' (contractId 1) of operation 'op' needs exactly one of the "
					+ "operation's messages to have an x-contracts entry with that contractId, but found 2");
	}

	@Test
	void reports_a_temporary_directory_that_cannot_be_created() {
		TempYamlToContracts temp = new TempYamlToContracts(this.dir.resolve("missing").resolve("root"));
		YamlContract yaml = new YamlContract();
		yaml.name = "broken";
		yaml.outputMessage = new YamlContract.OutputMessage();

		assertThatThrownBy(() -> temp.convertFromYaml(yaml, this.dir)).isInstanceOf(ContractVerifierException.class)
			.hasMessage("Cannot convert contract broken");
	}

	@Test
	void cannot_convert_contracts_into_asyncapi() {
		assertThatThrownBy(() -> this.converter.convertTo(List.of())).isInstanceOf(UnsupportedOperationException.class);
	}

	private static String read(File file) {
		try {
			return Files.readString(file.toPath());
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
