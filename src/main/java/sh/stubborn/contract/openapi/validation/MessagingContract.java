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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jspecify.annotations.Nullable;

import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.spec.internal.DslProperty;
import sh.stubborn.contract.spec.internal.OutputMessage;
import sh.stubborn.contract.verifier.util.BodyExtractor;

/**
 * What an AsyncAPI document is checked against: a messaging contract's destination, body,
 * headers, and Kafka key and tombstone ({@code metadata.kafka.outputMessage}), all on the
 * stub side (the message the consumer gets).
 *
 * @param sentTo the destination, or {@code null} if the contract has none
 * @param hasBody whether the contract has a body
 * @param body the body as JSON, or {@code null} if it has none or it is binary
 * ({@code bodyFromFileAsBytes})
 * @param headers the headers
 * @param key the Kafka record key, or {@code null}
 * @param tombstone whether the contract is a Kafka tombstone
 */
record MessagingContract(@Nullable String sentTo, boolean hasBody, @Nullable JsonNode body, Map<String, Object> headers,
		@Nullable String key, boolean tombstone) {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	static MessagingContract of(Contract contract) {
		OutputMessage output = Objects.requireNonNull(contract.getOutputMessage(), "not a messaging contract");
		DslProperty<?> body = output.getBody();
		Map<String, Object> headers = (output.getHeaders() != null) ? output.getHeaders().asStubSideMap() : Map.of();
		Map<?, ?> kafka = map(map(contract.getMetadata().get("kafka")).get("outputMessage"));
		Object key = kafka.get("key");
		return new MessagingContract(destination(output.getSentTo()), body != null, (body != null) ? json(body) : null,
				new LinkedHashMap<>(headers), (key != null) ? key.toString() : null,
				Boolean.TRUE.equals(kafka.get("tombstone")));
	}

	private static Map<?, ?> map(@Nullable Object value) {
		return (value instanceof Map<?, ?> map) ? map : Map.of();
	}

	/**
	 * The body the stub sends, as JSON. Stubborn has already parsed a JSON text body and
	 * replaced a stub-side regular expression with a value that matches it; only a binary
	 * body ({@code bodyFromFileAsBytes}) is left, which is not JSON.
	 */
	private static @Nullable JsonNode json(DslProperty<?> body) {
		Object value = BodyExtractor.extractClientValueFromBody(body.getClientValue());
		return plainJson(value) ? MAPPER.valueToTree(value) : null;
	}

	/** The destination: the side of {@code sentTo} that is a name, not a pattern. */
	private static @Nullable String destination(@Nullable DslProperty<String> sentTo) {
		if (sentTo == null) {
			return null;
		}
		Object client = sentTo.getClientValue();
		return (client instanceof String name) ? name : String.valueOf(sentTo.getServerValue());
	}

	private static boolean plainJson(@Nullable Object value) {
		if (value instanceof Map<?, ?> map) {
			return map.values().stream().allMatch(MessagingContract::plainJson);
		}
		if (value instanceof List<?> list) {
			return list.stream().allMatch(MessagingContract::plainJson);
		}
		return value == null || value instanceof String || value instanceof Number || value instanceof Boolean;
	}

}
