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
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * A channel of an AsyncAPI 3 document.
 *
 * @param id the key the channel is declared under in the root {@code channels}
 * @param address the channel's {@code address} (the topic, queue, ...), or {@code null}
 * if it is not known
 * @param messages the channel's messages
 * @since 0.3.1
 */
public record AsyncApiChannel(String id, @Nullable String address, List<AsyncApiMessage> messages) {

	/**
	 * Whether a destination is this channel's address. A parameter in the address
	 * ({@code orders.{region}}) matches any non-empty value.
	 * @param destination the destination, e.g. a contract's {@code sentTo}
	 * @return {@code true} if the destination is this channel's address
	 */
	public boolean hasAddress(String destination) {
		if (address == null) {
			return false;
		}
		StringBuilder regex = new StringBuilder();
		for (String part : address.split("\\{[^}]*}", -1)) {
			if (!regex.isEmpty()) {
				regex.append(".+");
			}
			regex.append(Pattern.quote(part));
		}
		return destination.matches(regex.toString());
	}

}
