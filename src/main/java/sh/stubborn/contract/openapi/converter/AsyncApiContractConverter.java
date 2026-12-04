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
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Locale;
import java.util.stream.Stream;

import sh.stubborn.contract.openapi.asyncapi.AsyncApiDocument;
import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.spec.ContractConverter;

/**
 * Converts the {@code x-contracts} of an AsyncAPI 3 document into messaging contracts.
 * Registered as a {@link ContractConverter}, so the Stubborn Contract Maven and Gradle
 * plugins pick up an AsyncAPI document in the contracts directory, as they do an OpenAPI
 * one. See {@link AsyncApiToContracts} for the {@code x-contracts} format.
 *
 * @since 0.3.1
 */
public class AsyncApiContractConverter implements ContractConverter<Collection<AsyncApiDocument>> {

	private final TempYamlToContracts tempYamlToContracts = new TempYamlToContracts();

	private final AsyncApiToContracts asyncApiToContracts = new AsyncApiToContracts();

	/**
	 * Accepts a YAML or JSON file whose first entry is {@code asyncapi}. The files a
	 * document is split into are not accepted: they are read through the root file.
	 */
	@Override
	public boolean isAccepted(File file) {
		String name = file.getName().toLowerCase(Locale.ROOT);
		if (!name.endsWith(".yml") && !name.endsWith(".yaml") && !name.endsWith(".json")) {
			return false;
		}
		String first = "";
		try (Stream<String> lines = Files.lines(file.toPath(), StandardCharsets.UTF_8)) {
			first = lines.map(String::trim)
				.filter((line) -> !line.isEmpty() && !line.startsWith("#") && !"{".equals(line))
				.findFirst()
				.orElse("");
		}
		catch (IOException | UncheckedIOException ex) {
			// unreadable: not an AsyncAPI document
		}
		return first.startsWith("asyncapi") || first.startsWith("{\"asyncapi\"") || first.startsWith("\"asyncapi\"");
	}

	/**
	 * Converts the document's {@code x-contracts}. A {@code bodyFromFile} is relative to
	 * the document's directory.
	 * @throws IllegalStateException if the document cannot be read or its
	 * {@code x-contracts} do not make a valid contract, naming the file and the reason
	 */
	@Override
	public Collection<Contract> convertFrom(File file) {
		try {
			Path documentDir = file.toPath().toAbsolutePath().getParent();
			return asyncApiToContracts.convert(AsyncApiDocument.read(file.toPath()), file)
				.map((yaml) -> tempYamlToContracts.convertFromYaml(yaml, documentDir))
				.flatMap(Collection::stream)
				.toList();
		}
		catch (RuntimeException ex) {
			throw new IllegalStateException(
					"Cannot convert AsyncAPI document %s to contracts: %s".formatted(file, ex.getMessage()), ex);
		}
	}

	@Override
	public Collection<AsyncApiDocument> convertTo(Collection<Contract> contracts) {
		throw new UnsupportedOperationException("Cannot convert contracts into AsyncAPI");
	}

}
