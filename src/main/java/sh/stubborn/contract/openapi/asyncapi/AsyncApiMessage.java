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

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * A message of an AsyncAPI 3 document, with its traits merged in.
 *
 * @param location where the message is defined (file and JSON pointer); two references to
 * the same message have the same location
 * @param name the message's {@code name}, or the key it is declared under
 * @param payload the payload schema, or {@code null} if the message declares none or
 * declares it in an unsupported {@code schemaFormat}
 * @param unsupportedPayloadFormat the payload's {@code schemaFormat} if it is not
 * supported, otherwise {@code null}
 * @param headers the headers schema, or {@code null}
 * @param key the Kafka key schema ({@code bindings.kafka.key}), or {@code null}
 * @param contracts the message's {@code x-contracts} entries
 * @since 0.3.1
 */
public record AsyncApiMessage(String location, String name, @Nullable MessageSchema payload,
		@Nullable String unsupportedPayloadFormat, @Nullable MessageSchema headers, @Nullable MessageSchema key,
		List<Map<String, Object>> contracts) {

	/**
	 * Whether this is a tombstone message: its payload only accepts {@code null}.
	 * @return {@code true} for a tombstone message
	 */
	public boolean tombstone() {
		return payload != null && payload.onlyNull();
	}

}
