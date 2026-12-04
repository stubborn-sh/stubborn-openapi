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

package sh.stubborn.contract.openapi.converter;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.StringUtils;
import sh.stubborn.contract.openapi.asyncapi.AsyncApiDocument;
import sh.stubborn.contract.openapi.asyncapi.AsyncApiMessage;
import sh.stubborn.contract.openapi.asyncapi.AsyncApiOperation;
import sh.stubborn.contract.verifier.converter.YamlContract;

import static sh.stubborn.contract.openapi.converter.Utils.get;
import static sh.stubborn.contract.openapi.converter.Utils.getOrDefault;

/**
 * Turns the {@code x-contracts} of an AsyncAPI 3 document into messaging contracts.
 *
 * <p>
 * An {@code x-contracts} entry on a {@code send} operation declares a contract
 * ({@code contractId}, {@code name}, {@code serviceName}, {@code triggeredBy}, ...). The
 * entry with the same {@code contractId} on one of the operation's messages gives the
 * message: {@code headers}, {@code body} (or {@code bodyFromFile}/
 * {@code bodyFromFileAsBytes}), {@code matchers}, and the Kafka {@code key} and
 * {@code keyMatcher}, which go to the contract's {@code metadata.kafka.outputMessage}. A
 * message whose payload is {@code type: 'null'} becomes a tombstone contract. The
 * contract's {@code sentTo} is the channel's {@code address}.
 */
class AsyncApiToContracts {

	private static final String CONTRACT_ID = "contractId";

	private static final String SERVICE_NAME = "serviceName";

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final ServiceNameVerifier serviceNameVerifier = new ServiceNameVerifier();

	Stream<YamlContract> convert(AsyncApiDocument document) {
		return convertWithServiceName(document, serviceNameVerifier::checkServiceEnabled)
			.map(NamedYamlContract::contract);
	}

	Stream<YamlContract> convert(AsyncApiDocument document, File sourceFile) {
		Predicate<String> filter = serviceNameVerifier.filterFor(sourceFile, declaredServiceNames(document));
		return convertWithServiceName(document, filter).map(NamedYamlContract::contract);
	}

	Stream<NamedYamlContract> convertWithServiceName(AsyncApiDocument document, Predicate<String> serviceFilter) {
		return document.operations()
			.stream()
			.filter(AsyncApiOperation::sends)
			.flatMap((operation) -> operation.contracts()
				.stream()
				.filter((contract) -> serviceFilter.test(get(contract, SERVICE_NAME)))
				.map((contract) -> new NamedYamlContract(get(contract, SERVICE_NAME),
						toContract(operation, contract))));
	}

	Set<String> declaredServiceNames(AsyncApiDocument document) {
		return document.operations()
			.stream()
			.filter(AsyncApiOperation::sends)
			.flatMap((operation) -> operation.contracts().stream())
			.map((contract) -> (String) get(contract, SERVICE_NAME))
			.filter(StringUtils::isNotBlank)
			.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	private YamlContract toContract(AsyncApiOperation operation, Map<String, Object> contract) {
		Object contractId = get(contract, CONTRACT_ID);
		YamlContract yaml = new YamlContract();
		yaml.name = getOrDefault(contract, "name", operation.id() + "-" + contractId);
		yaml.description = get(contract, "description");
		yaml.label = get(contract, "label");
		yaml.priority = get(contract, "priority");
		yaml.ignored = getOrDefault(contract, "ignored", false);
		yaml.input = new YamlContract.Input();
		yaml.input.triggeredBy = get(contract, "triggeredBy");
		yaml.outputMessage = new YamlContract.OutputMessage();
		yaml.outputMessage.sentTo = (operation.channel().address() != null) ? operation.channel().address()
				: operation.channel().id();
		AsyncApiMessage message = message(operation, contractId, yaml.name);
		Map<String, Object> details = messageContract(message, contractId);
		yaml.outputMessage.headers = get(details, "headers");
		yaml.outputMessage.body = get(details, "body");
		yaml.outputMessage.bodyFromFile = get(details, "bodyFromFile");
		yaml.outputMessage.bodyFromFileAsBytes = get(details, "bodyFromFileAsBytes");
		Object matchers = get(details, "matchers");
		if (matchers != null) {
			yaml.outputMessage.matchers = MAPPER.convertValue(matchers, YamlContract.TestMatchers.class);
		}
		yaml.metadata = kafkaMetadata(message, details, yaml.name);
		return yaml;
	}

	/**
	 * The operation's message for the contract: the one whose {@code x-contracts} has the
	 * contract's {@code contractId}, or the operation's only message.
	 */
	private static AsyncApiMessage message(AsyncApiOperation operation, Object contractId, String name) {
		List<AsyncApiMessage> withContract = operation.messages()
			.stream()
			.filter((message) -> !messageContract(message, contractId).isEmpty())
			.toList();
		if (withContract.size() == 1) {
			return withContract.get(0);
		}
		if (withContract.isEmpty() && operation.messages().size() == 1) {
			return operation.messages().get(0);
		}
		throw new IllegalStateException(("Contract '%s' (contractId %s) of operation '%s' needs exactly one of the "
				+ "operation's messages to have an x-contracts entry with that contractId, but found %d")
			.formatted(name, contractId, operation.id(), withContract.size()));
	}

	private static Map<String, Object> messageContract(AsyncApiMessage message, Object contractId) {
		return message.contracts()
			.stream()
			.filter((entry) -> Objects.equals(String.valueOf((Object) get(entry, CONTRACT_ID)),
					String.valueOf(contractId)))
			.findFirst()
			.orElse(Map.of());
	}

	private static Map<String, Object> kafkaMetadata(AsyncApiMessage message, Map<String, Object> details,
			String name) {
		Map<String, Object> outputMessage = new LinkedHashMap<>();
		Object key = get(details, "key");
		if (key != null) {
			outputMessage.put("key", String.valueOf(key));
		}
		Object keyMatcher = get(details, "keyMatcher");
		if (keyMatcher != null) {
			outputMessage.put("keyMatcher", keyMatcher);
		}
		if (message.tombstone()) {
			if (details.containsKey("body") || details.containsKey("bodyFromFile")
					|| details.containsKey("bodyFromFileAsBytes")) {
				throw new IllegalStateException(
						("Contract '%s' sets a body, but message '%s' is a tombstone " + "(its payload is type 'null')")
							.formatted(name, message.name()));
			}
			outputMessage.put("tombstone", true);
		}
		Map<String, Object> metadata = new LinkedHashMap<>();
		if (!outputMessage.isEmpty()) {
			metadata.put("kafka", Map.of("outputMessage", outputMessage));
		}
		return metadata;
	}

}
