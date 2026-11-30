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

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jspecify.annotations.Nullable;

/**
 * An AsyncAPI 3 document, read from its root file and every file it references.
 *
 * <pre>{@code
 * AsyncApiDocument document = AsyncApiDocument.read(Path.of("asyncapi.yaml"));
 * for (AsyncApiOperation operation : document.operations()) { ... }
 * }</pre>
 *
 * @since 0.3.1
 */
public final class AsyncApiDocument {

	/**
	 * The vendor extension holding contracts.
	 */
	public static final String X_CONTRACTS = "x-contracts";

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static final TypeReference<List<Map<String, Object>>> CONTRACTS = new TypeReference<>() {
	};

	private final References references = new References();

	private final Inliner inliner = new Inliner(this.references);

	private final Map<String, AsyncApiMessage> messages = new LinkedHashMap<>();

	private final Map<String, AsyncApiChannel> channels = new LinkedHashMap<>();

	private final List<AsyncApiOperation> operations = new ArrayList<>();

	private AsyncApiDocument() {
	}

	/**
	 * Reads an AsyncAPI 3 document.
	 * @param file the root file of the document
	 * @return the document
	 * @throws IllegalArgumentException if the file is not an AsyncAPI 3 document, or a
	 * {@code $ref} in it cannot be resolved
	 */
	public static AsyncApiDocument read(Path file) {
		AsyncApiDocument document = new AsyncApiDocument();
		References.Node root = document.references.root(file);
		String version = root.json().path("asyncapi").asText("");
		if (!version.startsWith("3.")) {
			throw new IllegalArgumentException(
					"Not an AsyncAPI 3 document (asyncapi: '" + version + "'): " + file.toAbsolutePath());
		}
		document.forEachField(root, "channels",
				(id, node) -> document.channels.put(node.location(), document.channel(id, node)));
		document.forEachField(root, "operations", (id, node) -> document.operations.add(document.operation(id, node)));
		return document;
	}

	/**
	 * The channels declared in the root {@code channels}.
	 * @return the channels
	 */
	public List<AsyncApiChannel> channels() {
		return List.copyOf(this.channels.values());
	}

	/**
	 * The operations declared in the root {@code operations}.
	 * @return the operations
	 */
	public List<AsyncApiOperation> operations() {
		return List.copyOf(this.operations);
	}

	private AsyncApiChannel channel(String id, References.Node node) {
		List<AsyncApiMessage> channelMessages = new ArrayList<>();
		forEachField(node, "messages", (name, message) -> channelMessages.add(message(name, message)));
		JsonNode address = node.json().get("address");
		return new AsyncApiChannel(id, (address != null && address.isTextual()) ? address.asText() : null,
				List.copyOf(channelMessages));
	}

	private AsyncApiOperation operation(String id, References.Node node) {
		References.Node channelNode = this.references.field(node, "channel");
		if (channelNode == null) {
			throw new IllegalArgumentException("Operation '" + id + "' has no channel");
		}
		AsyncApiChannel channel = this.channels.get(channelNode.location());
		if (channel == null) {
			throw new IllegalArgumentException("Operation '" + id + "' must reference a channel of the root "
					+ "'channels' object, but references " + channelNode.location());
		}
		List<AsyncApiMessage> operationMessages = new ArrayList<>();
		References.Node list = this.references.field(node, "messages");
		if (list != null) {
			for (int i = 0; i < list.json().size(); i++) {
				References.Node message = this.references.element(list, i);
				operationMessages.add(message(lastSegment(list.json().get(i).path("$ref").asText()), message));
			}
		}
		return new AsyncApiOperation(id, node.json().path("action").asText(""), channel,
				operationMessages.isEmpty() ? channel.messages() : List.copyOf(operationMessages), contracts(node));
	}

	private AsyncApiMessage message(String key, References.Node node) {
		AsyncApiMessage known = this.messages.get(node.location());
		if (known != null) {
			return known;
		}
		ObjectNode merged = JsonNodeFactory.instance.objectNode();
		References.Node traits = this.references.field(node, "traits");
		if (traits != null) {
			for (int i = 0; i < traits.json().size(); i++) {
				merge(merged, this.inliner.inline(this.references.element(traits, i)));
			}
		}
		ObjectNode own = (ObjectNode) this.inliner.inline(node);
		own.remove("traits");
		merge(merged, own);
		AsyncApiMessage message = toMessage(node.location(), merged.path("name").asText(key), merged);
		this.messages.put(node.location(), message);
		return message;
	}

	private static AsyncApiMessage toMessage(String location, String name, ObjectNode message) {
		MessageSchema payload = null;
		String unsupported = null;
		JsonNode payloadNode = message.get("payload");
		if (payloadNode != null) {
			try {
				payload = MessageSchema.of(payloadNode);
			}
			catch (MessageSchema.UnsupportedSchemaFormatException ex) {
				unsupported = payloadNode.path("schemaFormat").asText();
			}
		}
		JsonNode headers = message.get("headers");
		JsonNode key = message.path("bindings").path("kafka").get("key");
		return new AsyncApiMessage(location, name, payload, unsupported,
				(headers != null) ? MessageSchema.of(headers) : null, (key != null) ? MessageSchema.of(key) : null,
				toContracts(message.get(X_CONTRACTS)));
	}

	private List<Map<String, Object>> contracts(References.Node node) {
		References.Node contracts = this.references.field(node, X_CONTRACTS);
		return (contracts != null) ? toContracts(this.inliner.inline(contracts)) : List.of();
	}

	private static List<Map<String, Object>> toContracts(@Nullable JsonNode contracts) {
		if (contracts == null || !contracts.isArray()) {
			return List.of();
		}
		return MAPPER.convertValue(contracts, CONTRACTS);
	}

	private void forEachField(References.Node parent, String name, FieldConsumer consumer) {
		References.Node object = this.references.field(parent, name);
		if (object == null) {
			return;
		}
		for (Iterator<String> it = object.json().fieldNames(); it.hasNext();) {
			String field = it.next();
			References.Node child = this.references.field(object, field);
			if (child != null) {
				consumer.accept(field, child);
			}
		}
	}

	private static String lastSegment(String ref) {
		return ref.substring(ref.lastIndexOf('/') + 1).replace("~1", "/").replace("~0", "~");
	}

	/** JSON merge: objects are merged field by field, anything else is replaced. */
	private static void merge(ObjectNode target, JsonNode patch) {
		for (Iterator<Map.Entry<String, JsonNode>> it = patch.fields(); it.hasNext();) {
			Map.Entry<String, JsonNode> field = it.next();
			JsonNode existing = target.get(field.getKey());
			if (existing instanceof ObjectNode existingObject && field.getValue().isObject()) {
				merge(existingObject, field.getValue());
			}
			else {
				target.set(field.getKey(), field.getValue());
			}
		}
	}

	@FunctionalInterface
	private interface FieldConsumer {

		void accept(String name, References.Node node);

	}

}
