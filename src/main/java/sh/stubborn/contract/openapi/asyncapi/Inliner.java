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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Copies a node with every {@code $ref} in it replaced by what it points at, so the copy
 * no longer depends on the files it came from. A reference back into a definition that is
 * being copied (a recursive schema) becomes {@code {}}, which accepts any value.
 */
final class Inliner {

	private final References references;

	private final Deque<String> path = new ArrayDeque<>();

	Inliner(References references) {
		this.references = references;
	}

	JsonNode inline(References.Node node) {
		References.Node resolved = references.resolve(node);
		if (path.contains(resolved.location())) {
			return JsonNodeFactory.instance.objectNode();
		}
		path.push(resolved.location());
		try {
			return copy(resolved);
		}
		finally {
			path.pop();
		}
	}

	private JsonNode copy(References.Node node) {
		JsonNode json = node.json();
		if (json.isObject()) {
			ObjectNode copy = JsonNodeFactory.instance.objectNode();
			for (Iterator<Map.Entry<String, JsonNode>> it = json.fields(); it.hasNext();) {
				String name = it.next().getKey();
				References.Node child = new References.Node(node.file(), node.pointer() + "/" + References.escape(name),
						json.get(name));
				copy.set(name, inline(child));
			}
			return copy;
		}
		if (json.isArray()) {
			ArrayNode copy = JsonNodeFactory.instance.arrayNode();
			for (int i = 0; i < json.size(); i++) {
				copy.add(inline(new References.Node(node.file(), node.pointer() + "/" + i, json.get(i))));
			}
			return copy;
		}
		return json;
	}

}
