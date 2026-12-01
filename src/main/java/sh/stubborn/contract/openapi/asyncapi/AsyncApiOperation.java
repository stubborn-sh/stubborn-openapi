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

/**
 * An operation of an AsyncAPI 3 document.
 *
 * @param id the key the operation is declared under in the root {@code operations}
 * @param action {@code send} or {@code receive}
 * @param channel the operation's channel
 * @param messages the operation's messages; all messages of the channel if the operation
 * lists none
 * @param contracts the operation's {@code x-contracts} entries
 * @since 0.3.1
 */
public record AsyncApiOperation(String id, String action, AsyncApiChannel channel, List<AsyncApiMessage> messages,
		List<Map<String, Object>> contracts) {

	/**
	 * Whether the application sends the operation's messages.
	 * @return {@code true} for {@code action: send}
	 */
	public boolean sends() {
		return "send".equals(action);
	}

}
