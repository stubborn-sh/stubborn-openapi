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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.jspecify.annotations.Nullable;

import sh.stubborn.contract.openapi.asyncapi.AsyncApiMessage;
import sh.stubborn.contract.openapi.asyncapi.MessageSchema;

/**
 * Checks a messaging contract against one AsyncAPI message: its Kafka key against
 * {@code bindings.kafka.key}, its body (or tombstone) against the payload, and its
 * headers against the headers schema.
 */
final class MessageCheck {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static final Set<String> SCALAR_TYPES = Set.of("integer", "number", "boolean");

	private MessageCheck() {
		throw new AssertionError("Utility class");
	}

	/**
	 * What does not match.
	 * @param contract the contract
	 * @param message the message
	 * @return the problems; empty if the contract matches the message
	 */
	static List<String> problems(MessagingContract contract, AsyncApiMessage message) {
		List<String> problems = new ArrayList<>();
		key(contract, message.key(), problems);
		payload(contract, message, problems);
		MessageSchema headers = message.headers();
		if (headers != null) {
			prefixed("headers", headers.validate(headers(contract.headers(), headers)), problems);
		}
		return problems;
	}

	private static void key(MessagingContract contract, @Nullable MessageSchema schema, List<String> problems) {
		if (schema == null) {
			return;
		}
		String key = contract.key();
		if (key == null) {
			problems.add("the message has a Kafka key (bindings.kafka.key), but the contract sets none "
					+ "(metadata.kafka.outputMessage.key)");
			return;
		}
		prefixed("key", schema.validate(scalar(key, schema.type())), problems);
	}

	private static void payload(MessagingContract contract, AsyncApiMessage message, List<String> problems) {
		if (contract.tombstone() && contract.hasBody()) {
			problems.add("a tombstone contract must not have a body");
		}
		MessageSchema payload = message.payload();
		if (message.tombstone() && !contract.tombstone()) {
			problems.add("the message is a tombstone (payload type 'null'), but the contract is not "
					+ "(metadata.kafka.outputMessage.tombstone)");
			return;
		}
		if (payload == null) {
			return;
		}
		JsonNode body = contract.tombstone() ? NullNode.getInstance() : contract.body();
		if (body != null) {
			prefixed("payload", payload.validate(body), problems);
		}
	}

	/** The headers as a JSON object, typed as the schema's properties declare them. */
	private static ObjectNode headers(Map<String, Object> headers, MessageSchema schema) {
		ObjectNode json = JsonNodeFactory.instance.objectNode();
		headers.forEach((name, value) -> {
			MessageSchema property = schema.property(name);
			json.set(name, (value instanceof String text) ? scalar(text, (property != null) ? property.type() : null)
					: MAPPER.valueToTree(value));
		});
		return json;
	}

	/**
	 * A text value (a header, a key) as the JSON value the schema expects: a number or
	 * boolean if the schema's type is one and the text parses as it, otherwise text.
	 */
	private static JsonNode scalar(String text, @Nullable String type) {
		if (type != null && SCALAR_TYPES.contains(type)) {
			try {
				JsonNode parsed = MAPPER.readTree(text);
				if (parsed.isNumber() || parsed.isBoolean()) {
					return parsed;
				}
			}
			catch (JsonProcessingException ex) {
				// not a number or boolean: validated as text, so the schema reports it
			}
		}
		return TextNode.valueOf(text);
	}

	private static void prefixed(String prefix, List<String> messages, List<String> problems) {
		messages.forEach((message) -> problems.add(prefix + ": " + message));
	}

}
