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
import java.util.Locale;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.parser.OpenAPIV3Parser;
import org.jspecify.annotations.Nullable;

import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.verifier.converter.YamlContractConverter;

/**
 * Validates Spring Cloud Contract DSL files against an OpenAPI specification. Supports
 * both file-based verification (from directories) and in-memory verification (from
 * strings).
 *
 * @since 5.0.2
 */
public class OpenApiContractsVerifier {

	/**
	 * Verifies contracts from a directory against an OpenAPI specification.
	 * @since 5.0.2
	 */
	public OpenApiVerificationReport verify(Path openApiSpec, Path contractsDir) {
		List<OpenApiContractViolation> violations = new ArrayList<>();

		if (!Files.isRegularFile(openApiSpec)) {
			violations
				.add(new OpenApiContractViolation(openApiSpec, "OpenAPI", "OpenAPI specification file does not exist"));
			return new OpenApiVerificationReport(List.copyOf(violations));
		}
		if (!Files.isDirectory(contractsDir)) {
			violations
				.add(new OpenApiContractViolation(contractsDir, "Contracts", "Contracts directory does not exist"));
			return new OpenApiVerificationReport(List.copyOf(violations));
		}

		OpenAPI openAPI = parseOpenApi(openApiSpec, violations);
		if (openAPI == null) {
			return new OpenApiVerificationReport(List.copyOf(violations));
		}

		OpenApiSpecIndex specIndex = OpenApiSpecIndex.from(openAPI);
		List<ContractFiles.Source> contracts = ContractFiles.load(contractsDir,
				(path, name, message) -> violations.add(new OpenApiContractViolation(path, name, message)));
		for (ContractFiles.Source contractSource : contracts) {
			// messaging contracts are checked against an AsyncAPI document instead
			if (contractSource.skipped() || contractSource.messaging()) {
				continue;
			}
			validateContract(specIndex, contractSource, violations);
		}

		return new OpenApiVerificationReport(List.copyOf(violations));
	}

	/**
	 * Verifies a single contract YAML string against an OpenAPI specification string.
	 * Used for runtime in-memory validation without requiring files on disk.
	 * @param openApiSpecContent the OpenAPI specification as a YAML or JSON string
	 * @param contractYaml the Spring Cloud Contract YAML content
	 * @return verification report with any violations found
	 * @since 5.0.2
	 */
	public OpenApiVerificationReport verifyInMemory(String openApiSpecContent, String contractYaml) {
		List<OpenApiContractViolation> violations = new ArrayList<>();

		OpenAPI openAPI = parseOpenApiFromString(openApiSpecContent, violations);
		if (openAPI == null) {
			return new OpenApiVerificationReport(List.copyOf(violations));
		}

		OpenApiSpecIndex specIndex = OpenApiSpecIndex.from(openAPI);
		List<Contract> contracts = parseContractYaml(contractYaml, violations);
		Path inMemoryPath = Path.of("in-memory");
		for (int i = 0; i < contracts.size(); i++) {
			Contract contract = contracts.get(i);
			String name = contract.getName();
			if (name == null || name.isBlank()) {
				name = "contract#" + (i + 1);
			}
			ContractFiles.Source source = new ContractFiles.Source(inMemoryPath, name, contract);
			if (source.skipped() || source.messaging()) {
				continue;
			}
			validateContract(specIndex, source, violations);
		}

		return new OpenApiVerificationReport(List.copyOf(violations));
	}

	@Nullable private OpenAPI parseOpenApi(Path openApiSpec, List<OpenApiContractViolation> violations) {
		try {
			OpenAPI openAPI = new OpenAPIV3Parser().read(openApiSpec.toString());
			if (openAPI == null || openAPI.getPaths() == null || openAPI.getPaths().isEmpty()) {
				violations.add(new OpenApiContractViolation(openApiSpec, "OpenAPI",
						"OpenAPI specification contains no paths"));
				return null;
			}
			return openAPI;
		}
		catch (Exception ex) {
			violations.add(new OpenApiContractViolation(openApiSpec, "OpenAPI",
					"Failed to read OpenAPI specification: " + ex.getMessage()));
			return null;
		}
	}

	@Nullable private OpenAPI parseOpenApiFromString(String content, List<OpenApiContractViolation> violations) {
		try {
			OpenAPI openAPI = new OpenAPIV3Parser().readContents(content).getOpenAPI();
			if (openAPI == null || openAPI.getPaths() == null || openAPI.getPaths().isEmpty()) {
				violations.add(new OpenApiContractViolation(Path.of("in-memory"), "OpenAPI",
						"OpenAPI specification contains no paths"));
				return null;
			}
			return openAPI;
		}
		catch (Exception ex) {
			violations.add(new OpenApiContractViolation(Path.of("in-memory"), "OpenAPI",
					"Failed to parse OpenAPI specification: " + ex.getMessage()));
			return null;
		}
	}

	private List<Contract> parseContractYaml(String contractYaml, List<OpenApiContractViolation> violations) {
		try {
			Path tempFile = Files.createTempFile("contract-", ".yml");
			try {
				Files.writeString(tempFile, contractYaml);
				YamlContractConverter converter = YamlContractConverter.INSTANCE;
				Collection<Contract> contracts = converter.convertFrom(tempFile.toFile());
				return List.copyOf(contracts);
			}
			finally {
				Files.deleteIfExists(tempFile);
			}
		}
		catch (Exception ex) {
			violations.add(new OpenApiContractViolation(Path.of("in-memory"), "contract",
					"Failed to parse contract YAML: " + ex.getMessage()));
			return List.of();
		}
	}

	private void validateContract(OpenApiSpecIndex specIndex, ContractFiles.Source contractSource,
			List<OpenApiContractViolation> violations) {
		Contract contract = contractSource.contract();
		@Nullable String method = ContractDetails.method(contract);
		@Nullable String path = ContractDetails.path(contract);
		@Nullable Integer status = ContractDetails.status(contract);

		if (method == null || path == null || status == null) {
			violations.add(new OpenApiContractViolation(contractSource.path(), contractSource.name(),
					"Contract must define request method, request URL, and response status"));
			return;
		}

		String requestSignature = method + " " + path;
		List<String> matchingPaths = specIndex.matchingPaths(path);
		if (matchingPaths.isEmpty()) {
			violations.add(new OpenApiContractViolation(contractSource.path(), contractSource.name(),
					"No OpenAPI path matches contract request " + requestSignature));
			return;
		}

		boolean methodExists = matchingPaths.stream().anyMatch(specPath -> specIndex.hasMethod(specPath, method));
		if (!methodExists) {
			violations.add(new OpenApiContractViolation(contractSource.path(), contractSource.name(),
					"No OpenAPI operation matches contract request " + requestSignature));
			return;
		}

		String statusCode = status.toString();
		boolean responseExists = matchingPaths.stream()
			.anyMatch(specPath -> specIndex.hasResponse(specPath, method, statusCode));
		if (!responseExists) {
			violations.add(new OpenApiContractViolation(contractSource.path(), contractSource.name(),
					"No OpenAPI response status " + statusCode + " for contract request " + requestSignature));
		}
	}

	private static final class ContractDetails {

		private ContractDetails() {
			throw new AssertionError("Utility class");
		}

		@Nullable private static String method(Contract contract) {
			if (contract.getRequest() == null || contract.getRequest().getMethod() == null) {
				return null;
			}
			@Nullable Object value = ContractFiles.value(contract.getRequest().getMethod());
			return value != null ? value.toString().toUpperCase(Locale.ROOT) : null;
		}

		@Nullable private static String path(Contract contract) {
			if (contract.getRequest() == null) {
				return null;
			}
			@Nullable Object urlPath = ContractFiles.value(contract.getRequest().getUrlPath());
			if (urlPath != null) {
				return urlPath.toString();
			}
			@Nullable Object url = ContractFiles.value(contract.getRequest().getUrl());
			return url != null ? url.toString() : null;
		}

		@Nullable private static Integer status(Contract contract) {
			if (contract.getResponse() == null || contract.getResponse().getStatus() == null) {
				return null;
			}
			@Nullable Object value = ContractFiles.value(contract.getResponse().getStatus());
			if (value == null) {
				return null;
			}
			if (value instanceof Number number) {
				return number.intValue();
			}
			String asString = value.toString();
			String digits = asString.replaceAll("[^0-9]", "");
			return digits.isEmpty() ? null : Integer.parseInt(digits);
		}

	}

}
