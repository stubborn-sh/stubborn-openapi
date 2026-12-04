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
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.verifier.converter.RecursiveFilesConverter;
import sh.stubborn.contract.verifier.converter.ToYamlConverter;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiContractConverterTest {

	private static final String MULTI_SERVICE_SPEC = """
			openapi: 3.0.3
			info:
			  title: Platform API
			  version: 1.0.0
			paths:
			  /orders/{id}:
			    get:
			      operationId: getOrder
			      x-contracts:
			        - contractId: 1
			          name: getOrder-success
			          serviceName: orders-service
			          contractPath: /orders/42
			      responses:
			        "200":
			          description: Order found
			          content:
			            application/json:
			              schema:
			                type: object
			          x-contracts:
			            - contractId: 1
			              body:
			                id: "42"
			                status: OPEN
			  /inventory/{sku}:
			    get:
			      operationId: getInventory
			      x-contracts:
			        - contractId: 1
			          name: getInventory-success
			          serviceName: inventory-service
			          contractPath: /inventory/SKU-123
			      responses:
			        "200":
			          description: Inventory found
			          content:
			            application/json:
			              schema:
			                type: object
			          x-contracts:
			            - contractId: 1
			              body:
			                sku: SKU-123
			                available: 10
			  /billing/{id}:
			    get:
			      operationId: getInvoice
			      x-contracts:
			        - contractId: 1
			          name: getInvoice-success
			          serviceName: billing-service
			          contractPath: /billing/99
			      responses:
			        "200":
			          description: Invoice found
			          content:
			            application/json:
			              schema:
			                type: object
			          x-contracts:
			            - contractId: 1
			              body:
			                id: "99"
			  /health:
			    get:
			      operationId: getHealth
			      x-contracts:
			        - contractId: 1
			          name: getHealth-success
			      responses:
			        "200":
			          description: Healthy
			          content:
			            application/json:
			              schema:
			                type: object
			          x-contracts:
			            - contractId: 1
			              body:
			                status: UP
			""";

	private final OpenApiContractConverter converter = new OpenApiContractConverter();

	@TempDir
	Path dir;

	@AfterEach
	void clearServiceNames() {
		System.clearProperty(ServiceNameVerifier.SERVICE_NAME_KEY);
	}

	private File write(Path relativePath, String content) {
		try {
			Path target = this.dir.resolve(relativePath);
			Files.createDirectories(target.getParent());
			return Files.writeString(target, content).toFile();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	@Test
	void scopes_contracts_to_parent_directory_when_multiple_services_are_enabled() {
		System.setProperty(ServiceNameVerifier.SERVICE_NAME_KEY, "orders-service,inventory-service");
		File ordersSpec = write(Path.of("orders-service/api.yaml"), MULTI_SERVICE_SPEC);
		File inventorySpec = write(Path.of("inventory-service/api.yaml"), MULTI_SERVICE_SPEC);

		assertThat(this.converter.convertFrom(ordersSpec)).extracting(Contract::getName)
			.containsExactly("getOrder-success");
		assertThat(this.converter.convertFrom(inventorySpec)).extracting(Contract::getName)
			.containsExactly("getInventory-success");
	}

	@Test
	void returns_no_contracts_for_a_declared_service_directory_that_is_not_enabled() {
		System.setProperty(ServiceNameVerifier.SERVICE_NAME_KEY, "orders-service,inventory-service");
		File billingSpec = write(Path.of("billing-service/api.yaml"), MULTI_SERVICE_SPEC);

		assertThat(this.converter.isAccepted(billingSpec)).isTrue();
		assertThat(this.converter.convertFrom(billingSpec)).isEmpty();
	}

	@Test
	void scopes_multi_service_spec_to_parent_directory_even_when_system_property_is_unset() {
		File ordersSpec = write(Path.of("orders-service/api.yaml"), MULTI_SERVICE_SPEC);
		File inventorySpec = write(Path.of("inventory-service/api.yaml"), MULTI_SERVICE_SPEC);

		assertThat(this.converter.convertFrom(ordersSpec)).extracting(Contract::getName)
			.containsExactly("getOrder-success");
		assertThat(this.converter.convertFrom(inventorySpec)).extracting(Contract::getName)
			.containsExactly("getInventory-success");
	}

	@Test
	void converts_all_enabled_services_when_spec_is_in_a_neutral_directory() {
		System.setProperty(ServiceNameVerifier.SERVICE_NAME_KEY, "orders-service,inventory-service");
		File neutralSpec = write(Path.of("contracts/api.yaml"), MULTI_SERVICE_SPEC);

		assertThat(this.converter.convertFrom(neutralSpec)).extracting(Contract::getName)
			.containsExactlyInAnyOrder("getOrder-success", "getInventory-success", "getHealth-success");
	}

	@Test
	void preserves_unlabelled_contracts_when_a_single_service_is_enabled() {
		System.setProperty(ServiceNameVerifier.SERVICE_NAME_KEY, "orders-service");
		File ordersSpec = write(Path.of("orders-service/api.yaml"), MULTI_SERVICE_SPEC);

		assertThat(this.converter.convertFrom(ordersSpec)).extracting(Contract::getName)
			.containsExactlyInAnyOrder("getOrder-success", "getHealth-success");
	}

	@Test
	void rejects_openapi_without_x_contracts() {
		File noContracts = new File("src/test/resources/openapi/verify_swagger_petstore_without_contracts.yml");

		assertThat(this.converter.isAccepted(noContracts)).isFalse();
	}

	@Test
	void generates_isolated_yaml_contracts_and_wiremock_mappings_per_service() {
		System.setProperty(ServiceNameVerifier.SERVICE_NAME_KEY, "orders-service,inventory-service");
		Path contractsDir = this.dir.resolve("contracts");
		Path mappingsDir = this.dir.resolve("mappings");
		write(Path.of("contracts/orders-service/api.yaml"), MULTI_SERVICE_SPEC);
		write(Path.of("contracts/inventory-service/api.yaml"), MULTI_SERVICE_SPEC);
		write(Path.of("contracts/billing-service/api.yaml"), MULTI_SERVICE_SPEC);

		ToYamlConverter.replaceContractWithYaml(contractsDir.toFile());
		new RecursiveFilesConverter(mappingsDir.toFile(), contractsDir.toFile(), List.of(), ".*", true).processFiles();

		assertThat(contractsDir.resolve("orders-service/getOrder-success.yml")).isRegularFile();
		assertThat(contractsDir.resolve("orders-service/getInventory-success.yml")).doesNotExist();
		assertThat(contractsDir.resolve("orders-service/api.yaml")).doesNotExist();
		assertThat(contractsDir.resolve("inventory-service/getInventory-success.yml")).isRegularFile();
		assertThat(contractsDir.resolve("inventory-service/getOrder-success.yml")).doesNotExist();
		assertThat(contractsDir.resolve("inventory-service/api.yaml")).doesNotExist();
		assertThat(contractsDir.resolve("billing-service/api.yaml")).doesNotExist();
		assertThat(contractsDir.resolve("billing-service/getInvoice-success.yml")).doesNotExist();

		assertThat(mappingsDir.resolve("orders-service/getOrder-success.json")).isRegularFile();
		assertThat(mappingsDir.resolve("orders-service/getInventory-success.json")).doesNotExist();
		assertThat(mappingsDir.resolve("inventory-service/getInventory-success.json")).isRegularFile();
		assertThat(mappingsDir.resolve("inventory-service/getOrder-success.json")).doesNotExist();
	}

}
