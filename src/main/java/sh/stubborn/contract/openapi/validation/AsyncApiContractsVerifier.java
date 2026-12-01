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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import sh.stubborn.contract.openapi.asyncapi.AsyncApiChannel;
import sh.stubborn.contract.openapi.asyncapi.AsyncApiDocument;
import sh.stubborn.contract.openapi.asyncapi.AsyncApiMessage;
import sh.stubborn.contract.openapi.asyncapi.AsyncApiOperation;

/**
 * Checks messaging contracts against an AsyncAPI 3 document. A contract matches if:
 * <ul>
 * <li>its {@code sentTo} is the {@code address} of a channel,</li>
 * <li>a {@code send} operation on that channel exists, and</li>
 * <li>one of the operation's messages accepts it: its Kafka key
 * ({@code metadata.kafka.outputMessage.key}) matches {@code bindings.kafka.key}, its body
 * matches the payload schema (or it is a tombstone and the payload is
 * {@code type: 'null'}), and its headers match the headers schema.</li>
 * </ul>
 * HTTP contracts in the directory are skipped (check them against OpenAPI with
 * {@link OpenApiContractsVerifier}), as are ignored and in-progress contracts. The body
 * checked is the one the stub sends (a stub-side regular expression is replaced by a
 * value that matches it). A binary body ({@code bodyFromFileAsBytes}) is not checked, nor
 * is a payload in an unsupported {@code schemaFormat} (Avro, Protobuf, ...).
 *
 * @since 0.3.1
 */
public class AsyncApiContractsVerifier {

	/**
	 * Checks every messaging contract under a directory against an AsyncAPI document.
	 * @param asyncApiDocument the root file of the document
	 * @param contractsDir the contracts directory
	 * @return the report
	 */
	public AsyncApiVerificationReport verify(Path asyncApiDocument, Path contractsDir) {
		List<AsyncApiContractViolation> violations = new ArrayList<>();
		if (!Files.isRegularFile(asyncApiDocument)) {
			violations
				.add(new AsyncApiContractViolation(asyncApiDocument, "AsyncAPI", "AsyncAPI document does not exist"));
			return new AsyncApiVerificationReport(List.copyOf(violations));
		}
		if (!Files.isDirectory(contractsDir)) {
			violations
				.add(new AsyncApiContractViolation(contractsDir, "Contracts", "Contracts directory does not exist"));
			return new AsyncApiVerificationReport(List.copyOf(violations));
		}
		AsyncApiDocument document;
		try {
			document = AsyncApiDocument.read(asyncApiDocument);
		}
		catch (IllegalArgumentException ex) {
			violations.add(new AsyncApiContractViolation(asyncApiDocument, "AsyncAPI",
					"Failed to read AsyncAPI document: " + ex.getMessage()));
			return new AsyncApiVerificationReport(List.copyOf(violations));
		}
		for (ContractFiles.Source source : ContractFiles.load(contractsDir,
				(path, name, message) -> violations.add(new AsyncApiContractViolation(path, name, message)))) {
			if (!source.skipped() && source.messaging()) {
				String problem = check(document, MessagingContract.of(source.contract()));
				if (problem != null) {
					violations.add(new AsyncApiContractViolation(source.path(), source.name(), problem));
				}
			}
		}
		return new AsyncApiVerificationReport(List.copyOf(violations));
	}

	private static @Nullable String check(AsyncApiDocument document, MessagingContract contract) {
		String sentTo = contract.sentTo();
		if (sentTo == null) {
			return "Messaging contract must define outputMessage.sentTo";
		}
		List<AsyncApiChannel> channels = document.channels()
			.stream()
			.filter((channel) -> channel.hasAddress(sentTo))
			.toList();
		if (channels.isEmpty()) {
			return "No AsyncAPI channel has the address '" + sentTo + "'";
		}
		List<AsyncApiOperation> operations = document.operations()
			.stream()
			.filter((operation) -> operation.sends() && channels.contains(operation.channel()))
			.toList();
		if (operations.isEmpty()) {
			return "No AsyncAPI operation with action 'send' publishes to '" + sentTo + "' (channel "
					+ channels.stream().map(AsyncApiChannel::id).collect(Collectors.joining(", ")) + ")";
		}
		Map<String, AsyncApiMessage> messages = new LinkedHashMap<>();
		operations.forEach((operation) -> operation.messages()
			.forEach((message) -> messages.putIfAbsent(message.location(), message)));
		List<String> rejections = new ArrayList<>();
		for (AsyncApiMessage message : messages.values()) {
			List<String> problems = MessageCheck.problems(contract, message);
			if (problems.isEmpty()) {
				return null;
			}
			rejections.add(message.name() + ": " + String.join("; ", problems));
		}
		return "Contract matches no message that operation "
				+ operations.stream().map(AsyncApiOperation::id).collect(Collectors.joining(", ")) + " sends to '"
				+ sentTo + "': " + String.join(" | ", rejections);
	}

}
