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

package sh.stubborn.contract.openapi.asyncapi;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.jspecify.annotations.NullUnmarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@NullUnmarked
class AsyncApiDocumentTest {

	private static final Path PRODUCT_EVENTS = Path.of("src/test/resources/asyncapi/product-events/asyncapi.yaml");

	private static final ObjectMapper MAPPER = new ObjectMapper();

	@TempDir
	Path dir;

	private Path write(String name, String content) {
		try {
			Path file = this.dir.resolve(name);
			Files.createDirectories(file.getParent());
			return Files.writeString(file, content);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static JsonNode json(String json) {
		try {
			return MAPPER.readTree(json);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	@Test
	void reads_a_document_split_over_many_files() {
		AsyncApiDocument document = AsyncApiDocument.read(PRODUCT_EVENTS);

		assertThat(document.channels()).singleElement().satisfies((channel) -> {
			assertThat(channel.id()).isEqualTo("product.events");
			assertThat(channel.address()).isEqualTo("product.events");
			assertThat(channel.messages()).extracting(AsyncApiMessage::name)
				.containsExactly("ProductRecord", "ProductTombstone");
		});
		AsyncApiOperation operation = document.operations().get(0);
		assertThat(operation.id()).isEqualTo("publishProductEvents");
		assertThat(operation.sends()).isTrue();
		// the operation references the root file, which references the channel file:
		// both resolve to the same channel and messages
		assertThat(operation.channel()).isEqualTo(document.channels().get(0));
		assertThat(operation.messages()).isEqualTo(document.channels().get(0).messages());
		assertThat(operation.contracts()).extracting((contract) -> contract.get("triggeredBy"))
			.containsExactly("createProduct()", "deleteProduct()");
	}

	@Test
	void merges_traits_and_resolves_openapi_payloads_and_kafka_keys() {
		AsyncApiMessage record = AsyncApiDocument.read(PRODUCT_EVENTS).channels().get(0).messages().get(0);

		assertThat(record.tombstone()).isFalse();
		assertThat(record.contracts()).singleElement()
			.satisfies((c) -> assertThat(c).containsEntry("key", "SKU-12345"));
		// headers come from the CommonHeaders trait
		assertThat(record.headers().validate(json("{\"eventType\":\"PRODUCT_DELETED\"}"))).isEmpty();
		assertThat(record.headers().validate(json("{}"))).singleElement().asString().contains("eventType");
		// the payload is an OpenAPI 3.0 schema in another file, with a nested $ref and
		// a nullable property
		assertThat(record.payload()
			.validate(json("{\"sku\":\"SKU-1\",\"name\":\"Mug\",\"description\":null,"
					+ "\"price\":{\"amount\":1,\"currency\":\"EUR\"}}")))
			.isEmpty();
		assertThat(record.payload().validate(json("{\"sku\":\"SKU-1\",\"name\":\"Mug\",\"price\":{\"amount\":1}}")))
			.singleElement()
			.asString()
			.contains("currency");
		assertThat(record.key().type()).isEqualTo("string");
		assertThat(record.key().validate(TextNode.valueOf("SKU-12345"))).isEmpty();
		assertThat(record.key().validate(TextNode.valueOf("ORDER-1"))).isNotEmpty();
	}

	@Test
	void recognizes_a_tombstone_message() {
		AsyncApiMessage tombstone = AsyncApiDocument.read(PRODUCT_EVENTS).channels().get(0).messages().get(1);

		assertThat(tombstone.tombstone()).isTrue();
		assertThat(tombstone.payload().validate(NullNode.getInstance())).isEmpty();
		assertThat(tombstone.payload().validate(json("{}"))).isNotEmpty();
	}

	@Test
	void rejects_documents_that_are_not_asyncapi_3() {
		Path v2 = write("v2.yaml", "asyncapi: 2.6.0\n");
		Path openApi = write("openapi.yaml", "openapi: 3.0.0\n");

		assertThatThrownBy(() -> AsyncApiDocument.read(v2)).hasMessageContaining("Not an AsyncAPI 3 document")
			.hasMessageContaining("2.6.0");
		assertThatThrownBy(() -> AsyncApiDocument.read(openApi)).hasMessageContaining("asyncapi: ''");
		assertThatThrownBy(() -> AsyncApiDocument.read(this.dir.resolve("missing.yaml")))
			.hasMessageContaining("Cannot read AsyncAPI file");
	}

	@Test
	void reads_a_document_without_channels_or_operations() {
		AsyncApiDocument document = AsyncApiDocument.read(write("empty.yaml", "asyncapi: 3.0.0\n"));

		assertThat(document.channels()).isEmpty();
		assertThat(document.operations()).isEmpty();
	}

	@Test
	void fails_on_references_that_cannot_be_resolved() {
		assertThatThrownBy(() -> AsyncApiDocument.read(write("remote.yaml",
				"asyncapi: 3.0.0\nchannels:\n  a:\n    $ref: 'https://example.com/channel.yaml'\n")))
			.hasMessageContaining("Remote $ref is not supported");
		assertThatThrownBy(() -> AsyncApiDocument
			.read(write("dangling.yaml", "asyncapi: 3.0.0\nchannels:\n  a:\n    $ref: '#/components/channels/b'\n")))
			.hasMessageContaining("points at nothing");
		assertThatThrownBy(() -> AsyncApiDocument.read(write("circular.yaml",
				"asyncapi: 3.0.0\nchannels:\n  a:\n    $ref: '#/channels/b'\n  b:\n    $ref: '#/channels/a'\n")))
			.hasMessageContaining("Circular $ref");
	}

	@Test
	void fails_on_operations_without_a_root_channel() {
		assertThatThrownBy(() -> AsyncApiDocument
			.read(write("no-channel.yaml", "asyncapi: 3.0.0\noperations:\n  op:\n    action: send\n")))
			.hasMessageContaining("Operation 'op' has no channel");
		assertThatThrownBy(() -> AsyncApiDocument.read(write("component-channel.yaml", """
				asyncapi: 3.0.0
				operations:
				  op:
				    action: send
				    channel:
				      $ref: '#/components/channels/c'
				components:
				  channels:
				    c:
				      address: c
				"""))).hasMessageContaining("must reference a channel of the root 'channels' object");
	}

	@Test
	void resolves_escaped_pointers_array_elements_and_messages_without_a_name() {
		AsyncApiDocument document = AsyncApiDocument.read(write("pointers.yaml", """
				asyncapi: 3.0.0
				channels:
				  'orders/{region}':
				    address: 'orders.{region}'
				    messages:
				      Order:
				        payload:
				          $ref: '#/components/schemas/list/0'
				  unknown:
				    address: null
				operations:
				  send-order:
				    action: send
				    channel:
				      $ref: '#/channels/orders~1%7Bregion%7D'
				  receive-order:
				    action: receive
				    channel:
				      $ref: '#/channels/orders~1{region}'
				    messages: []
				components:
				  schemas:
				    list:
				      - type: integer
				"""));

		AsyncApiChannel orders = document.channels().get(0);
		assertThat(orders.id()).isEqualTo("orders/{region}");
		assertThat(orders.hasAddress("orders.eu")).isTrue();
		assertThat(orders.hasAddress("orders.")).isFalse();
		assertThat(orders.hasAddress("payments.eu")).isFalse();
		assertThat(document.channels().get(1).address()).isNull();
		assertThat(document.channels().get(1).hasAddress("unknown")).isFalse();
		assertThat(orders.messages()).singleElement().satisfies((message) -> {
			assertThat(message.name()).isEqualTo("Order");
			assertThat(message.payload().validate(json("1"))).isEmpty();
			assertThat(message.headers()).isNull();
			assertThat(message.key()).isNull();
			assertThat(message.contracts()).isEmpty();
		});
		// an operation that lists no messages sends all messages of its channel
		assertThat(document.operations()).extracting(AsyncApiOperation::messages).containsOnly(orders.messages());
		assertThat(document.operations().get(1).sends()).isFalse();
	}

	@Test
	void inlines_recursive_schemas_and_ignores_contracts_that_are_not_a_list() {
		AsyncApiMessage node = AsyncApiDocument.read(write("recursive.yaml", """
				asyncapi: 3.0.0
				channels:
				  tree:
				    address: tree
				    messages:
				      Node:
				        name: TreeNode
				        x-contracts: not-a-list
				        payload:
				          $ref: '#/components/schemas/Node'
				components:
				  schemas:
				    Node:
				      type: object
				      required: [value]
				      properties:
				        value:
				          type: string
				        children:
				          type: array
				          items:
				            $ref: '#/components/schemas/Node'
				""")).channels().get(0).messages().get(0);

		assertThat(node.name()).isEqualTo("TreeNode");
		assertThat(node.contracts()).isEmpty();
		assertThat(node.payload().validate(json("{\"value\":\"a\",\"children\":[{\"anything\":1}]}"))).isEmpty();
		assertThat(node.payload().validate(json("{\"children\":[]}"))).isNotEmpty();
	}

	@Test
	void skips_null_entries_and_lets_a_message_override_its_traits() {
		AsyncApiDocument document = AsyncApiDocument.read(write("traits.yaml", """
				asyncapi: 3.0.0
				channels:
				  removed: null
				  users:
				    address: users
				    messages:
				      User:
				        traits:
				          - name: FromTrait
				            headers:
				              type: object
				              required: [tenant]
				            bindings:
				              kafka:
				                key:
				                  type: string
				                  pattern: '^u-'
				        bindings:
				          kafka:
				            bindingVersion: 0.5.0
				        headers:
				          type: object
				          required: [userId]
				"""));

		assertThat(document.channels()).extracting(AsyncApiChannel::id).containsExactly("users");
		AsyncApiMessage user = document.channels().get(0).messages().get(0);
		assertThat(user.name()).isEqualTo("FromTrait");
		// objects are merged: the key comes from the trait, the version from the message
		assertThat(user.key().validate(TextNode.valueOf("u-1"))).isEmpty();
		assertThat(user.key().validate(TextNode.valueOf("x-1"))).isNotEmpty();
		// a field set by both is the message's: its required list replaces the trait's
		assertThat(user.headers().validate(json("{\"userId\":\"1\"}"))).isEmpty();
		assertThat(user.payload()).isNull();
	}

	@Test
	void replaces_a_trait_object_the_message_sets_to_something_else() {
		AsyncApiMessage message = AsyncApiDocument.read(write("replace.yaml", """
				asyncapi: 3.0.0
				channels:
				  c:
				    address: c
				    messages:
				      M:
				        traits:
				          - bindings:
				              kafka:
				                key: {type: string}
				        bindings: none
				""")).channels().get(0).messages().get(0);

		assertThat(message.key()).isNull();
	}

	@Test
	void reads_a_schema_with_a_schema_format_but_no_schema_as_a_plain_schema() {
		MessageSchema schema = MessageSchema.of(json("{\"schemaFormat\":\"x\",\"type\":[\"string\",\"null\"]}"));

		assertThat(schema.type()).isNull();
		assertThat(schema.validate(NullNode.getInstance())).isEmpty();
		assertThat(schema.validate(json("1"))).isNotEmpty();
	}

	@Test
	void keeps_unsupported_payload_formats_without_a_schema() {
		AsyncApiMessage avro = AsyncApiDocument.read(write("avro.yaml", """
				asyncapi: 3.0.0
				channels:
				  users:
				    address: users
				    messages:
				      User:
				        payload:
				          schemaFormat: application/vnd.apache.avro;version=1.9.0
				          schema:
				            type: record
				""")).channels().get(0).messages().get(0);

		assertThat(avro.payload()).isNull();
		assertThat(avro.unsupportedPayloadFormat()).isEqualTo("application/vnd.apache.avro;version=1.9.0");
		assertThat(avro.tombstone()).isFalse();
	}

	@Test
	void validates_every_supported_schema_format() {
		JsonNode nullableName = json(
				"{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\",\"nullable\":true}}}");
		JsonNode nullName = json("{\"name\":null}");
		for (String format : List.of("application/vnd.oai.openapi;version=3.0.0", "application/vnd.oai.openapi")) {
			assertThat(MessageSchema.of(multiFormat(format, nullableName)).validate(nullName)).as(format).isEmpty();
		}
		JsonNode stringName = json("{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}");
		for (String format : List.of("application/vnd.oai.openapi;version=3.1.0",
				"application/vnd.aai.asyncapi+json;version=3.0.0", "application/schema+json;version=draft-04",
				"application/schema+json;version=draft-07", "application/schema+json;version=2019-09",
				"application/schema+json;version=2020-12")) {
			MessageSchema schema = MessageSchema.of(multiFormat(format, stringName));
			assertThat(schema.validate(json("{\"name\":\"a\"}"))).as(format).isEmpty();
			assertThat(schema.validate(nullName)).as(format).isNotEmpty();
		}
		assertThatThrownBy(() -> MessageSchema.of(multiFormat("application/schema+json;version=draft-03", stringName)))
			.isInstanceOf(MessageSchema.UnsupportedSchemaFormatException.class)
			.hasMessage("Unsupported schemaFormat: application/schema+json;version=draft-03");
	}

	@Test
	void converts_nullable_only_where_a_type_is_given() {
		MessageSchema schema = MessageSchema.of(multiFormat("application/vnd.oai.openapi;version=3.0.0",
				json("{\"type\":\"object\",\"properties\":{\"any\":{\"nullable\":true},"
						+ "\"tags\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"nullable\":false}},"
						+ "\"choice\":{\"anyOf\":[{\"type\":\"integer\",\"nullable\":true}]}}}")));

		assertThat(schema.validate(json("{\"any\":null,\"tags\":[\"a\"],\"choice\":null}"))).isEmpty();
		assertThat(schema.validate(json("{\"tags\":[null]}"))).isNotEmpty();
		assertThat(schema.property("tags").type()).isEqualTo("array");
		assertThat(schema.property("missing")).isNull();
		assertThat(schema.property("choice").type()).isNull();
		assertThat(schema.onlyNull()).isFalse();
	}

	private static JsonNode multiFormat(String format, JsonNode schema) {
		return MAPPER.createObjectNode().put("schemaFormat", format).set("schema", schema);
	}

}
