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
import java.util.Collection;
import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.spec.ContractConverter;
import sh.stubborn.contract.spec.internal.DslProperty;

/**
 * Loads every contract under a directory with the {@link ContractConverter}s on the
 * classpath (YAML, Groovy, Java, OpenAPI, AsyncAPI, ...). Shared by the OpenAPI and
 * AsyncAPI verifiers.
 */
final class ContractFiles {

	@SuppressWarnings("rawtypes")
	private static final List<ContractConverter> CONVERTERS = ServiceLoader.load(ContractConverter.class)
		.stream()
		.map(ServiceLoader.Provider::get)
		.collect(Collectors.toList());

	private ContractFiles() {
		throw new AssertionError("Utility class");
	}

	/**
	 * A contract and where it comes from.
	 *
	 * @param path the file the contract is in
	 * @param name the contract's name, or the file name and its position in the file
	 * @param contract the contract
	 */
	record Source(Path path, String name, Contract contract) {

		boolean skipped() {
			return contract.getIgnored() || contract.getInProgress();
		}

		boolean messaging() {
			return contract.getRequest() == null && contract.getOutputMessage() != null;
		}

	}

	/** Receives a problem found while loading contracts. */
	@FunctionalInterface
	interface Problems {

		void report(Path path, String name, String message);

	}

	static List<Source> load(Path contractsDir, Problems problems) {
		List<Source> contracts = new ArrayList<>();
		try (Stream<Path> paths = Files.walk(contractsDir)) {
			paths.filter(Files::isRegularFile).sorted().forEach((path) -> load(path, contracts, problems));
		}
		catch (Exception ex) {
			problems.report(contractsDir, "Contracts", "Failed to scan contracts directory: " + ex.getMessage());
		}
		return contracts;
	}

	@SuppressWarnings({ "unchecked", "rawtypes" })
	private static void load(Path path, List<Source> contracts, Problems problems) {
		for (ContractConverter converter : CONVERTERS) {
			if (!converter.isAccepted(path.toFile())) {
				continue;
			}
			List<Contract> parsed;
			try {
				parsed = List.copyOf((Collection<Contract>) converter.convertFrom(path.toFile()));
			}
			catch (Exception ex) {
				problems.report(path, path.getFileName().toString(),
						"Failed to parse contract file: " + ex.getMessage());
				return;
			}
			// Accepted but empty (e.g. Java contracts on a JDK the converter does not
			// support): skipped rather than reported.
			for (int i = 0; i < parsed.size(); i++) {
				Contract contract = parsed.get(i);
				String name = contract.getName();
				if (name == null || name.isBlank()) {
					name = path.getFileName().toString() + "#" + (i + 1);
				}
				contracts.add(new Source(path, name, contract));
			}
			return;
		}
	}

	/**
	 * The client (stub) side value of a contract property, or its server side value if it
	 * has no client side.
	 * @param property the property, or {@code null}
	 * @return the value, or {@code null}
	 */
	static @Nullable Object value(@Nullable DslProperty<?> property) {
		if (property == null) {
			return null;
		}
		@Nullable Object client = property.getClientValue();
		return (client != null) ? client : property.getServerValue();
	}

}
