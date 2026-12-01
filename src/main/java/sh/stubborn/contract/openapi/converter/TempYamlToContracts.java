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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.spec.ContractVerifierException;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.converter.YamlContractConverter;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;

class TempYamlToContracts {

	private static final Logger log = LoggerFactory.getLogger(TempYamlToContracts.class);

	private final YamlContractConverter yamlToContracts = new YamlContractConverter();

	private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory().disable(YAMLGenerator.Feature.SPLIT_LINES)
		.enable(YAMLGenerator.Feature.LITERAL_BLOCK_STYLE));

	private final Path tempRoot;

	TempYamlToContracts() {
		this(Path.of(System.getProperty("java.io.tmpdir")));
	}

	TempYamlToContracts(Path tempRoot) {
		this.tempRoot = tempRoot;
		mapper.setSerializationInclusion(JsonInclude.Include.ALWAYS);
	}

	/**
	 * Converts a messaging contract whose {@code outputMessage} may read its body from a
	 * file relative to {@code baseDir}. The contract is written to its own temporary
	 * directory with those files copied next to it, because a contract's files are looked
	 * up relative to the contract file.
	 */
	Collection<Contract> convertFromYaml(YamlContract yaml, Path baseDir) {
		try {
			Path dir = Files.createTempDirectory(this.tempRoot, "sccasyncapi");
			copy(yaml.outputMessage.bodyFromFile, baseDir, dir);
			copy(yaml.outputMessage.bodyFromFileAsBytes, baseDir, dir);
			File contract = dir.resolve("contract.yml").toFile();
			mapper.writeValue(contract, yaml);
			return yamlToContracts.convertFrom(contract);
		}
		catch (IOException ex) {
			throw new ContractVerifierException("Cannot convert contract %s".formatted(yaml.name), ex);
		}
	}

	private static void copy(String relativePath, Path baseDir, Path dir) throws IOException {
		if (relativePath == null) {
			return;
		}
		Path target = dir.resolve(relativePath).normalize();
		if (!target.startsWith(dir)) {
			throw new IllegalStateException(
					"File [%s] must be inside the directory of the document, %s".formatted(relativePath, baseDir));
		}
		Path source = baseDir.resolve(relativePath).normalize();
		if (!Files.isRegularFile(source)) {
			throw new IllegalStateException("File [%s] is not present in %s".formatted(relativePath, baseDir));
		}
		Files.createDirectories(target.getParent());
		Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
	}

	Collection<Contract> convertFromYaml(YamlContract yaml) {
		try {
			File tempFile = File.createTempFile("sccoa3", ".yml");
			mapper.writeValue(tempFile, yaml);
			log.info(tempFile.getAbsolutePath());
			return yamlToContracts.convertFrom(tempFile);
		}
		catch (Exception e) {
			throw new ContractVerifierException("Cannot convert contract %s".formatted(yaml.name), e);
		}
	}

}
