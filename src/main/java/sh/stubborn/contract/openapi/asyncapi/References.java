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
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.jspecify.annotations.Nullable;

/**
 * Reads AsyncAPI documents split over many files and resolves {@code $ref}s between them:
 * a reference to another file ({@code ./channels/x.yaml}), to a place in a file
 * ({@code #/components/...}) or both ({@code ../../asyncapi.yaml#/channels/x}). Every
 * node keeps the file and JSON pointer it was found at, so a reference inside it is
 * resolved relative to its own file, and two references to the same definition resolve to
 * the same {@link Node#location() location}. Only local files are read; a remote
 * ({@code http:}) reference is rejected.
 */
final class References {

	private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

	private static final String REF = "$ref";

	private final Map<Path, JsonNode> files = new HashMap<>();

	private final Set<String> resolving = new LinkedHashSet<>();

	/**
	 * A JSON node with the file and JSON pointer it comes from.
	 *
	 * @param file the file the node is defined in
	 * @param pointer the JSON pointer of the node in that file
	 * @param json the node
	 */
	record Node(Path file, String pointer, JsonNode json) {

		String location() {
			return file + "#" + pointer;
		}

	}

	Node root(Path file) {
		Path normalized = file.toAbsolutePath().normalize();
		return new Node(normalized, "", load(normalized));
	}

	/**
	 * The field of an object node, with any {@code $ref} resolved.
	 * @param parent the object node
	 * @param name the field name
	 * @return the field, or {@code null} if the object has no such field
	 */
	@Nullable Node field(Node parent, String name) {
		JsonNode child = parent.json().get(name);
		if (child == null || child.isNull()) {
			return null;
		}
		return resolve(new Node(parent.file(), parent.pointer() + "/" + escape(name), child));
	}

	/**
	 * The element of an array node, with any {@code $ref} resolved.
	 * @param parent the array node
	 * @param index the element index
	 * @return the element
	 */
	Node element(Node parent, int index) {
		return resolve(new Node(parent.file(), parent.pointer() + "/" + index, parent.json().get(index)));
	}

	/**
	 * Follows the node's {@code $ref} (and the {@code $ref} it lands on, and so on).
	 * @param node a node that may be a reference
	 * @return the node the reference points at, or the node itself if it is none
	 */
	Node resolve(Node node) {
		if (!isReference(node.json())) {
			return node;
		}
		// a reference may land on a path that goes through other references, so the
		// references being resolved are tracked across nested calls
		if (!this.resolving.add(node.location())) {
			throw new IllegalArgumentException(
					"Circular $ref: " + String.join(" -> ", this.resolving) + " -> " + node.location());
		}
		try {
			return resolve(target(node.file(), node.json().get(REF).asText()));
		}
		finally {
			this.resolving.remove(node.location());
		}
	}

	static boolean isReference(JsonNode json) {
		return json.isObject() && json.path(REF).isTextual();
	}

	private Node target(Path base, String ref) {
		if (ref.contains("://")) {
			throw new IllegalArgumentException("Remote $ref is not supported: " + ref);
		}
		int hash = ref.indexOf('#');
		String filePart = (hash < 0) ? ref : ref.substring(0, hash);
		String pointer = (hash < 0) ? "" : ref.substring(hash + 1);
		Path file = filePart.isEmpty() ? base : base.resolveSibling(filePart).normalize();
		Node current = root(file);
		for (String segment : pointer.split("/", -1)) {
			if (segment.isEmpty()) {
				continue;
			}
			String name = unescape(segment);
			Node next = current.json().isArray() ? element(current, Integer.parseInt(name)) : field(current, name);
			if (next == null) {
				throw new IllegalArgumentException("$ref " + ref + " in " + base + " points at nothing");
			}
			current = next;
		}
		return current;
	}

	private JsonNode load(Path file) {
		return files.computeIfAbsent(file, (path) -> {
			try {
				return YAML.readTree(path.toFile());
			}
			catch (IOException ex) {
				throw new IllegalArgumentException("Cannot read AsyncAPI file " + path + ": " + ex.getMessage(), ex);
			}
		});
	}

	static String escape(String name) {
		return name.replace("~", "~0").replace("/", "~1");
	}

	private static String unescape(String segment) {
		String decoded = URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8);
		return decoded.replace("~1", "/").replace("~0", "~");
	}

}
