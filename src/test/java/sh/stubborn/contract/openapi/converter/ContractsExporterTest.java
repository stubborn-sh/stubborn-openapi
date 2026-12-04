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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sh.stubborn.contract.openapi.converter.ContractsExporter.ExportResult;
import sh.stubborn.contract.openapi.validation.AsyncApiContractsVerifier;
import sh.stubborn.contract.openapi.validation.OpenApiContractsVerifier;
import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.verifier.converter.RecursiveFilesConverter;
import sh.stubborn.contract.verifier.converter.YamlContractConverter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContractsExporterTest {

	private static final String MULTI_SERVICE_OPENAPI = """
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

	private static final String MULTI_SERVICE_ASYNCAPI = """
			asyncapi: 3.0.0
			info:
			  title: Platform Events
			  version: 1.0.0
			channels:
			  orders.events:
			    address: orders.events
			    messages:
			      OrderCreated:
			        payload:
			          type: object
			          properties:
			            id: { type: string }
			          required: [id]
			        bindings:
			          kafka:
			            key: { type: string }
			        x-contracts:
			          - contractId: 1
			            key: ORD-1
			            bodyFromFile: payloads/order.json
			  inventory.events:
			    address: inventory.events
			    messages:
			      StockCleared:
			        payload: { type: 'null' }
			        bindings:
			          kafka:
			            key: { type: string }
			        x-contracts:
			          - contractId: 1
			            key: SKU-1
			operations:
			  publishOrder:
			    action: send
			    channel:
			      $ref: '#/channels/orders.events'
			    x-contracts:
			      - contractId: 1
			        name: publishOrder-created
			        serviceName: orders-service
			        triggeredBy: createOrder()
			  publishStockCleared:
			    action: send
			    channel:
			      $ref: '#/channels/inventory.events'
			    x-contracts:
			      - contractId: 1
			        name: publishStockCleared-tombstone
			        serviceName: inventory-service
			        triggeredBy: clearStock()
			""";

	private final ContractsExporter exporter = new ContractsExporter();

	@TempDir
	Path dir;

	@AfterEach
	void clearServiceNames() {
		System.clearProperty(ServiceNameVerifier.SERVICE_NAME_KEY);
	}

	private Path write(String relativePath, String content) {
		try {
			Path target = this.dir.resolve(relativePath);
			Files.createDirectories(target.getParent());
			return Files.writeString(target, content);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	@Test
	void exports_openapi_contracts_grouped_by_service_and_validates_against_spec() {
		Path spec = write("api.yaml", MULTI_SERVICE_OPENAPI);
		Path out = this.dir.resolve("exported");
		Path mappings = this.dir.resolve("mappings");

		ExportResult result = this.exporter.export(spec, out);

		assertThat(result.totalCount()).isEqualTo(3);
		assertThat(result.countsByService()).containsExactly(Map.entry("orders-service", 1),
				Map.entry("inventory-service", 1));
		Path orderContract = out.resolve("orders-service/getOrder-success.yml");
		Path inventoryContract = out.resolve("inventory-service/getInventory-success.yml");
		Path healthContract = out.resolve("getHealth-success.yml");
		assertThat(orderContract).isRegularFile();
		assertThat(inventoryContract).isRegularFile();
		assertThat(healthContract).isRegularFile();

		Contract parsedOrder = YamlContractConverter.INSTANCE.convertFrom(orderContract.toFile()).iterator().next();
		assertThat(parsedOrder.getName()).isEqualTo("getOrder-success");
		assertThat(parsedOrder.getRequest().getUrlPath().getClientValue()).isEqualTo("/orders/42");
		assertThat(new OpenApiContractsVerifier().verify(spec, out).hasViolations()).isFalse();

		new RecursiveFilesConverter(mappings.toFile(), out.toFile(), List.of(), ".*", true).processFiles();
		assertThat(mappings.resolve("orders-service/getOrder-success.json")).isRegularFile();
		assertThat(mappings.resolve("inventory-service/getInventory-success.json")).isRegularFile();
		assertThat(mappings.resolve("getHealth-success.json")).isRegularFile();
	}

	@Test
	void filters_exported_contracts_by_enabled_services() {
		Path spec = write("api.yaml", MULTI_SERVICE_OPENAPI);
		Path out = this.dir.resolve("filtered");

		ExportResult result = this.exporter.export(spec, out, Set.of("orders-service"));

		assertThat(result.countsByService()).containsExactly(Map.entry("orders-service", 1));
		assertThat(out.resolve("orders-service/getOrder-success.yml")).isRegularFile();
		assertThat(out.resolve("inventory-service")).doesNotExist();
	}

	@Test
	void exports_asyncapi_contracts_grouped_by_service_and_copies_referenced_files() {
		Path spec = write("events/asyncapi.yaml", MULTI_SERVICE_ASYNCAPI);
		write("events/payloads/order.json", "{\"id\":\"ORD-1\"}");
		Path out = this.dir.resolve("exported-async");

		ExportResult result = this.exporter.export(spec, out);

		assertThat(result.totalCount()).isEqualTo(2);
		assertThat(result.countsByService()).containsExactly(Map.entry("orders-service", 1),
				Map.entry("inventory-service", 1));
		assertThat(out.resolve("orders-service/publishOrder-created.yml")).isRegularFile();
		assertThat(out.resolve("orders-service/payloads/order.json")).isRegularFile();
		assertThat(out.resolve("inventory-service/publishStockCleared-tombstone.yml")).isRegularFile();
		assertThat(new AsyncApiContractsVerifier().verify(spec, out).hasViolations()).isFalse();
	}

	@Test
	void rejects_invalid_paths_and_duplicate_contract_names() {
		Path escapeService = write("escape-service.yaml",
				MULTI_SERVICE_OPENAPI.replace("serviceName: orders-service", "serviceName: ../escape"));
		Path escapeName = write("escape-name.yaml",
				MULTI_SERVICE_OPENAPI.replace("name: getOrder-success", "name: nested/getOrder"));
		Path duplicate = write("duplicate.yaml", """
				openapi: 3.0.3
				info: { title: Dup, version: 1.0.0 }
				paths:
				  /a:
				    get:
				      x-contracts:
				        - { contractId: 1, name: same-name, serviceName: orders-service }
				      responses:
				        "200":
				          description: ok
				          x-contracts: [{ contractId: 1 }]
				  /b:
				    get:
				      x-contracts:
				        - { contractId: 1, name: same-name, serviceName: orders-service }
				      responses:
				        "200":
				          description: ok
				          x-contracts: [{ contractId: 1 }]
				""");
		Path unsupported = write("plain.yaml", "spring:\n  application:\n    name: demo\n");

		assertThatThrownBy(() -> this.exporter.export(escapeService, this.dir.resolve("o1")))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("Invalid serviceName");
		assertThatThrownBy(() -> this.exporter.export(escapeName, this.dir.resolve("o2")))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("Invalid contract name");
		assertThatThrownBy(() -> this.exporter.export(duplicate, this.dir.resolve("o3")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("Duplicate contract output path");
		assertThatThrownBy(() -> this.exporter.export(this.dir.resolve("missing.yaml"), this.dir.resolve("o4")))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("does not exist");
		assertThatThrownBy(() -> this.exporter.export(unsupported, this.dir.resolve("o5")))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("Unsupported specification file");
	}

	@Test
	void cli_exports_services_and_reports_usage_and_missing_services() {
		Path spec = write("api.yaml", MULTI_SERVICE_OPENAPI);
		Path out = this.dir.resolve("cli-out");
		ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
		ByteArrayOutputStream errBuf = new ByteArrayOutputStream();

		int ok = ExportContractsMain.run(
				new String[] { spec.toString(), out.toString(), "orders-service,inventory-service" },
				new PrintStream(outBuf, true, StandardCharsets.UTF_8),
				new PrintStream(errBuf, true, StandardCharsets.UTF_8));
		assertThat(ok).isZero();
		assertThat(outBuf.toString(StandardCharsets.UTF_8)).contains("orders-service: 1")
			.contains("inventory-service: 1");
		assertThat(out.resolve("orders-service/getOrder-success.yml")).isRegularFile();
		assertThat(out.resolve("inventory-service/getInventory-success.yml")).isRegularFile();

		errBuf.reset();
		int missingService = ExportContractsMain.run(
				new String[] { spec.toString(), this.dir.resolve("cli-missing").toString(), "orders-service,unknown" },
				new PrintStream(outBuf, true, StandardCharsets.UTF_8),
				new PrintStream(errBuf, true, StandardCharsets.UTF_8));
		assertThat(missingService).isEqualTo(1);
		assertThat(errBuf.toString(StandardCharsets.UTF_8)).contains("unknown");

		errBuf.reset();
		int badArgs = ExportContractsMain.run(new String[] { spec.toString() },
				new PrintStream(outBuf, true, StandardCharsets.UTF_8),
				new PrintStream(errBuf, true, StandardCharsets.UTF_8));
		assertThat(badArgs).isEqualTo(2);
		assertThat(errBuf.toString(StandardCharsets.UTF_8)).contains("Usage:");
	}

	@Test
	void cli_main_calls_exit_on_failure_and_succeeds_without_exit() {
		Path spec = write("api.yaml", MULTI_SERVICE_OPENAPI);
		IntConsumer original = ExportContractsMain.exit;
		AtomicInteger exitCode = new AtomicInteger(-1);
		ExportContractsMain.exit = exitCode::set;
		try {
			ExportContractsMain.main(new String[] { spec.toString(), this.dir.resolve("main-ok").toString() });
			assertThat(exitCode.get()).isEqualTo(-1);

			ExportContractsMain.main(new String[] { spec.toString() });
			assertThat(exitCode.get()).isEqualTo(2);
		}
		finally {
			ExportContractsMain.exit = original;
		}
	}

}
