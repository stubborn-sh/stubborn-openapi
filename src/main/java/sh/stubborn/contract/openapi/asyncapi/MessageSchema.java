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

import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.jspecify.annotations.Nullable;

/**
 * A schema of a message's payload, headers or Kafka key, self-contained (no {@code $ref})
 * and in plain JSON Schema, with the dialect to validate it with.
 *
 * <p>
 * Supported {@code schemaFormat}s: the AsyncAPI schema (the default, JSON Schema draft
 * 7), JSON Schema
 * ({@code application/schema+json;version=draft-04|draft-07|2019-09|2020-12}) and OpenAPI
 * schemas ({@code application/vnd.oai.openapi;version=3.0.x}, whose {@code nullable} is
 * turned into a {@code "null"} type, and {@code 3.1.x}). Other formats (Avro, Protobuf,
 * ...) are not supported.
 *
 * @since 0.3.1
 */
public final class MessageSchema {

	private static final String TYPE = "type";

	private final JsonNode schema;

	private final SpecVersion.VersionFlag dialect;

	private MessageSchema(JsonNode schema, SpecVersion.VersionFlag dialect) {
		this.schema = schema;
		this.dialect = dialect;
	}

	/**
	 * Builds the schema of an inlined payload, headers or key definition: a schema, or a
	 * multi-format schema ({@code schemaFormat} + {@code schema}).
	 * @param definition the inlined definition
	 * @return the schema
	 * @throws UnsupportedSchemaFormatException if the {@code schemaFormat} is not
	 * supported
	 */
	static MessageSchema of(JsonNode definition) {
		if (definition.has("schemaFormat") && definition.has("schema")) {
			String format = definition.get("schemaFormat").asText();
			JsonNode schema = definition.get("schema");
			String normalized = format.toLowerCase(Locale.ROOT).replace(" ", "");
			if (normalized.startsWith("application/vnd.oai.openapi")) {
				return normalized.contains("version=3.1") ? new MessageSchema(schema, SpecVersion.VersionFlag.V202012)
						: new MessageSchema(fromOpenApi30(schema), SpecVersion.VersionFlag.V4);
			}
			if (normalized.startsWith("application/vnd.aai.asyncapi")) {
				return new MessageSchema(schema, SpecVersion.VersionFlag.V7);
			}
			if (normalized.startsWith("application/schema+json")) {
				return new MessageSchema(schema, jsonSchemaVersion(format, normalized));
			}
			throw new UnsupportedSchemaFormatException(format);
		}
		return new MessageSchema(definition, SpecVersion.VersionFlag.V7);
	}

	private static SpecVersion.VersionFlag jsonSchemaVersion(String format, String normalized) {
		if (normalized.contains("draft-04")) {
			return SpecVersion.VersionFlag.V4;
		}
		if (normalized.contains("draft-07")) {
			return SpecVersion.VersionFlag.V7;
		}
		if (normalized.contains("2019-09")) {
			return SpecVersion.VersionFlag.V201909;
		}
		if (normalized.contains("2020-12")) {
			return SpecVersion.VersionFlag.V202012;
		}
		throw new UnsupportedSchemaFormatException(format);
	}

	/**
	 * Converts an OpenAPI 3.0 schema to JSON Schema: {@code nullable: true} adds
	 * {@code "null"} to the {@code type}.
	 */
	private static JsonNode fromOpenApi30(JsonNode schema) {
		if (schema.isArray()) {
			var copy = JsonNodeFactory.instance.arrayNode();
			schema.forEach((element) -> copy.add(fromOpenApi30(element)));
			return copy;
		}
		if (!schema.isObject()) {
			return schema;
		}
		ObjectNode copy = JsonNodeFactory.instance.objectNode();
		for (Iterator<Map.Entry<String, JsonNode>> it = schema.fields(); it.hasNext();) {
			Map.Entry<String, JsonNode> field = it.next();
			copy.set(field.getKey(), fromOpenApi30(field.getValue()));
		}
		if (copy.path("nullable").asBoolean(false)) {
			copy.remove("nullable");
			if (copy.path(TYPE).isTextual()) {
				copy.set(TYPE, JsonNodeFactory.instance.arrayNode().add(copy.get(TYPE).asText()).add("null"));
			}
		}
		return copy;
	}

	/**
	 * Validates a value against the schema.
	 * @param instance the value, {@link com.fasterxml.jackson.databind.node.NullNode} for
	 * {@code null}
	 * @return what is wrong with the value; empty if it is valid
	 */
	public List<String> validate(JsonNode instance) {
		return JsonSchemaFactory.getInstance(this.dialect)
			.getSchema(this.schema)
			.validate(instance)
			.stream()
			.map(ValidationMessage::getMessage)
			.sorted()
			.toList();
	}

	/**
	 * Whether the schema only accepts {@code null} ({@code type: 'null'}), as for a
	 * tombstone.
	 * @return {@code true} for a {@code null}-only schema
	 */
	public boolean onlyNull() {
		return "null".equals(this.schema.path(TYPE).asText(null));
	}

	/**
	 * The schema's {@code type}, if it has a single one.
	 * @return the type, or {@code null}
	 */
	public @Nullable String type() {
		JsonNode type = this.schema.get(TYPE);
		return (type != null && type.isTextual()) ? type.asText() : null;
	}

	/**
	 * The schema of an object property.
	 * @param name the property name
	 * @return the property's schema, or {@code null} if the schema does not declare it
	 */
	public @Nullable MessageSchema property(String name) {
		JsonNode property = this.schema.path("properties").get(name);
		return (property != null) ? new MessageSchema(property, this.dialect) : null;
	}

	/**
	 * Thrown for a {@code schemaFormat} that cannot be validated.
	 */
	public static final class UnsupportedSchemaFormatException extends IllegalArgumentException {

		private static final long serialVersionUID = 1L;

		UnsupportedSchemaFormatException(String format) {
			super("Unsupported schemaFormat: " + format);
		}

	}

}
