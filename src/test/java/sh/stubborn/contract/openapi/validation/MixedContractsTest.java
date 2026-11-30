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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A service with a REST API (OpenAPI) and Kafka topics (AsyncAPI) keeps both kinds of
 * contracts in one directory: each verifier checks its own kind and skips the other.
 */
class MixedContractsTest {

	private static final Path OPENAPI = Path.of("src/test/resources/openapi/verify_contract_validation.yml");

	private static final String MESSAGING_CONTRACT = """
			label: created
			input:
			  triggeredBy: createProduct()
			outputMessage:
			  sentTo: product.events
			  headers:
			    eventType: PRODUCT_UPSERTED
			  body:
			    sku: SKU-12345
			    name: Coffee mug
			metadata:
			  kafka:
			    outputMessage:
			      key: SKU-12345
			""";

	@Test
	void each_verifier_checks_only_its_own_contracts(@TempDir Path contracts) throws IOException {
		try (var valid = Files.list(Path.of("src/test/resources/contracts/validation/valid"))) {
			for (Path file : valid.toList()) {
				Files.copy(file, contracts.resolve(file.getFileName()));
			}
		}
		Files.writeString(contracts.resolve("created.yml"), MESSAGING_CONTRACT);

		assertThat(new OpenApiContractsVerifier().verify(OPENAPI, contracts).violations()).isEmpty();
		assertThat(new AsyncApiContractsVerifier().verify(AsyncApiContractsVerifierTest.PRODUCT_EVENTS, contracts)
			.violations()).isEmpty();
	}

	@Test
	void the_openapi_check_reports_files_it_cannot_parse_and_contracts_without_a_request(@TempDir Path contracts)
			throws IOException {
		Files.writeString(contracts.resolve("broken.groovy"), "this is not a contract {");
		Files.writeString(contracts.resolve("ignored.yml"),
				"ignored: true\nrequest:\n  method: GET\n  url: /nowhere\nresponse:\n  status: 200\n");
		Files.writeString(contracts.resolve("by-url.yml"),
				"request:\n  method: GET\n  url: /nowhere\nresponse:\n  status: 200\n");
		Files.writeString(contracts.resolve("trigger-only.groovy"),
				"org.springframework.cloud.contract.spec.Contract.make { input { triggeredBy('x()') } }");

		assertThat(new OpenApiContractsVerifier().verify(OPENAPI, contracts).violations())
			.extracting((violation) -> violation.contractName() + ": " + violation.message())
			.satisfiesExactly(
					(broken) -> assertThat(broken).startsWith("broken.groovy: Failed to parse contract file: "),
					(byUrl) -> assertThat(byUrl)
						.isEqualTo("by-url: No OpenAPI path matches contract request GET /nowhere"),
					(triggerOnly) -> assertThat(triggerOnly).isEqualTo(
							"trigger-only: Contract must define request method, request URL, and response status"));
	}

	@Test
	void the_in_memory_openapi_check_skips_messaging_contracts() throws IOException {
		String openApi = Files.readString(OPENAPI);

		assertThat(new OpenApiContractsVerifier().verifyInMemory(openApi, MESSAGING_CONTRACT).violations()).isEmpty();
		assertThat(new OpenApiContractsVerifier()
			.verifyInMemory(openApi,
					"ignored: true\nrequest:\n  method: GET\n  url: /nowhere\nresponse:\n  status: 200\n")
			.violations()).isEmpty();
	}

}
