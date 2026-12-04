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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import org.apache.commons.lang3.StringUtils;
import sh.stubborn.contract.openapi.asyncapi.AsyncApiDocument;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.converter.YamlContractConverter;

/**
 * Exports {@code x-contracts} from an OpenAPI 3 or AsyncAPI 3 specification into YAML
 * contract files grouped by {@code serviceName}.
 *
 * <p>
 * Each contract that declares a {@code serviceName} is written to
 * {@code <outputDir>/<serviceName>/<name>.yml}; contracts without a {@code serviceName}
 * are written directly under {@code <outputDir>/<name>.yml}. Referenced
 * {@code bodyFromFile} and {@code bodyFromFileAsBytes} payloads are copied alongside the
 * written YAML contract so the resulting directory can be handed straight to the Stubborn
 * Contract Maven or Gradle plugin.
 *
 * @since 0.3.1
 */
public final class ContractsExporter {

	private final Oa3Parser oa3Parser = new Oa3Parser();

	private final Oa3ToScc oa3ToScc = new Oa3ToScc();

	private final AsyncApiContractConverter asyncApiConverter = new AsyncApiContractConverter();

	private final AsyncApiToContracts asyncApiToContracts = new AsyncApiToContracts();

	/**
	 * Creates a new {@code ContractsExporter}.
	 */
	public ContractsExporter() {
	}

	/**
	 * Exports enabled contracts using the {@code scc.enabled.service-names} system
	 * property (or all contracts when the property is unset).
	 * @param specPath path to the OpenAPI 3 or AsyncAPI 3 specification
	 * @param outputDir target directory where YAML contracts are written
	 * @return summary of exported files and per-service counts
	 */
	public ExportResult export(Path specPath, Path outputDir) {
		return export(specPath, outputDir, ServiceNameVerifier.enabledServiceNames());
	}

	/**
	 * Exports contracts from {@code specPath} into {@code outputDir}, filtered by
	 * {@code enabledServices} (an empty set exports all contracts).
	 * @param specPath path to the OpenAPI 3 or AsyncAPI 3 specification
	 * @param outputDir target directory where YAML contracts are written
	 * @param enabledServices service names to include, or an empty set for all services
	 * @return summary of exported files and per-service counts
	 */
	public ExportResult export(Path specPath, Path outputDir, Set<String> enabledServices) {
		Objects.requireNonNull(specPath, "specPath must not be null");
		Objects.requireNonNull(outputDir, "outputDir must not be null");
		Objects.requireNonNull(enabledServices, "enabledServices must not be null");
		Path normalizedSpec = specPath.toAbsolutePath().normalize();
		if (!Files.isRegularFile(normalizedSpec)) {
			throw new IllegalArgumentException("Specification file does not exist: " + specPath);
		}
		List<NamedYamlContract> contracts = extractContracts(normalizedSpec, enabledServices);
		return writeContracts(contracts, normalizedSpec.getParent(), outputDir.toAbsolutePath().normalize());
	}

	private List<NamedYamlContract> extractContracts(Path specPath, Set<String> enabledServices) {
		Predicate<String> filter = ServiceNameVerifier.filterForServices(enabledServices);
		File file = specPath.toFile();
		if (this.asyncApiConverter.isAccepted(file)) {
			return this.asyncApiToContracts.convertWithServiceName(AsyncApiDocument.read(specPath), filter).toList();
		}
		if (OpenApiContractConverter.looksLikeOpenApi(file)) {
			return this.oa3ToScc.convertWithServiceName(this.oa3Parser.parseOpenAPI(file), filter).toList();
		}
		throw new IllegalArgumentException(
				"Unsupported specification file (expected OpenAPI 3 or AsyncAPI 3): " + specPath);
	}

	private ExportResult writeContracts(List<NamedYamlContract> contracts, Path specDir, Path outputDir) {
		List<Path> writtenFiles = new ArrayList<>();
		Set<Path> uniquePaths = new LinkedHashSet<>();
		Map<String, Integer> countsByService = new LinkedHashMap<>();
		for (NamedYamlContract named : contracts) {
			Path targetDir = resolveServiceDir(outputDir, named.serviceName());
			Path written = writeSingleContract(named.contract(), specDir, targetDir, uniquePaths);
			writtenFiles.add(written);
			if (StringUtils.isNotBlank(named.serviceName())) {
				countsByService.merge(named.serviceName().trim(), 1, Integer::sum);
			}
		}
		return new ExportResult(writtenFiles, countsByService);
	}

	private Path writeSingleContract(YamlContract yaml, Path specDir, Path targetDir, Set<Path> uniquePaths) {
		String fileName = contractFileName(yaml);
		Path targetFile = targetDir.resolve(fileName).normalize();
		if (!targetFile.startsWith(targetDir)) {
			throw new IllegalArgumentException("Contract name escapes target directory: " + yaml.name);
		}
		if (!uniquePaths.add(targetFile)) {
			throw new IllegalStateException("Duplicate contract output path: " + targetFile);
		}
		try {
			Files.createDirectories(targetDir);
			copyReferencedFiles(yaml, specDir, targetDir);
			byte[] bytes = serializeYaml(yaml);
			Files.write(targetFile, bytes);
			return targetFile;
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Failed to write contract to " + targetFile, ex);
		}
	}

	private static byte[] serializeYaml(YamlContract yaml) {
		Map<String, byte[]> stored = YamlContractConverter.INSTANCE.store(List.of(yaml));
		return stored.values().iterator().next();
	}

	private static Path resolveServiceDir(Path outputDir, String serviceName) {
		if (StringUtils.isBlank(serviceName)) {
			return outputDir;
		}
		String trimmed = serviceName.trim();
		validatePathSegment(trimmed, "serviceName");
		Path serviceDir = outputDir.resolve(trimmed).normalize();
		if (!serviceDir.startsWith(outputDir)) {
			throw new IllegalArgumentException("Invalid serviceName: " + serviceName);
		}
		return serviceDir;
	}

	private static String contractFileName(YamlContract yaml) {
		String base = StringUtils.isNotBlank(yaml.name) ? yaml.name.trim()
				: String.valueOf(Math.abs((long) yaml.hashCode()));
		validatePathSegment(base, "contract name");
		String lower = base.toLowerCase(Locale.ROOT);
		if (lower.endsWith(".yml") || lower.endsWith(".yaml")) {
			return base;
		}
		return base + ".yml";
	}

	private static void validatePathSegment(String value, String label) {
		if (".".equals(value) || "..".equals(value) || value.contains("/") || value.contains("\\")
				|| value.indexOf('\0') >= 0) {
			throw new IllegalArgumentException(
					"Invalid %s '%s': must be a single path segment without path separators".formatted(label, value));
		}
	}

	private static void copyReferencedFiles(YamlContract yaml, Path specDir, Path targetDir) throws IOException {
		if (specDir == null) {
			return;
		}
		if (yaml.request != null) {
			copyIfPresent(yaml.request.bodyFromFile, specDir, targetDir);
			copyIfPresent(yaml.request.bodyFromFileAsBytes, specDir, targetDir);
		}
		if (yaml.response != null) {
			copyIfPresent(yaml.response.bodyFromFile, specDir, targetDir);
			copyIfPresent(yaml.response.bodyFromFileAsBytes, specDir, targetDir);
		}
		if (yaml.outputMessage != null) {
			copyIfPresent(yaml.outputMessage.bodyFromFile, specDir, targetDir);
			copyIfPresent(yaml.outputMessage.bodyFromFileAsBytes, specDir, targetDir);
		}
	}

	private static void copyIfPresent(String relativePath, Path specDir, Path targetDir) throws IOException {
		if (StringUtils.isBlank(relativePath)) {
			return;
		}
		Path source = specDir.resolve(relativePath).normalize();
		if (!source.startsWith(specDir)) {
			throw new IllegalStateException(
					"File [%s] must be inside the directory of the document, %s".formatted(relativePath, specDir));
		}
		if (!Files.isRegularFile(source)) {
			throw new IllegalStateException("File [%s] is not present in %s".formatted(relativePath, specDir));
		}
		Path target = targetDir.resolve(relativePath).normalize();
		if (!target.startsWith(targetDir)) {
			throw new IllegalStateException(
					"File [%s] must stay inside the target directory, %s".formatted(relativePath, targetDir));
		}
		Path parent = target.getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
		Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
	}

	/**
	 * Summary of contracts written by {@link ContractsExporter}.
	 *
	 * @param files paths of the written YAML contract files, in export order
	 * @param countsByService number of contracts exported per declared
	 * {@code serviceName}
	 * @since 0.3.1
	 */
	public record ExportResult(List<Path> files, Map<String, Integer> countsByService) {

		/**
		 * Creates an immutable {@code ExportResult}.
		 */
		public ExportResult {
			files = List.copyOf(files);
			countsByService = Collections.unmodifiableMap(new LinkedHashMap<>(countsByService));
		}

		/**
		 * Total number of exported contract files.
		 * @return total number of written contracts
		 */
		public int totalCount() {
			return this.files.size();
		}

	}

}
