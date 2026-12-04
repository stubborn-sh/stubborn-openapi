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

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

import sh.stubborn.contract.openapi.converter.ContractsExporter.ExportResult;

/**
 * Command line entry point: exports {@code x-contracts} from an OpenAPI 3 or AsyncAPI 3
 * specification into YAML contract files grouped by {@code serviceName}.
 *
 * <pre>
 * java -cp ... sh.stubborn.contract.openapi.converter.ExportContractsMain api.yaml target/contracts [service1,service2]
 * </pre>
 *
 * Exits with {@code 0} on success, {@code 1} when no contracts are exported (or an
 * explicitly requested service has no contracts) or export fails, and {@code 2} on wrong
 * arguments.
 *
 * @since 0.3.1
 */
public final class ExportContractsMain {

	/** Exits the JVM; replaced in tests. */
	static IntConsumer exit = System::exit;

	private ExportContractsMain() {
		throw new AssertionError("Utility class");
	}

	/**
	 * Runs the export.
	 * @param args specification path, output directory, and optional comma-separated
	 * service names
	 */
	public static void main(String[] args) {
		int status = run(args, System.out, System.err);
		if (status != 0) {
			exit.accept(status);
		}
	}

	static int run(String[] args, PrintStream out, PrintStream err) {
		if (args.length < 2 || args.length > 3) {
			err.println("Usage: <spec-path> <output-directory> [service1,service2,...]");
			return 2;
		}
		Path specPath = Path.of(args[0]);
		Path outputDir = Path.of(args[1]);
		Set<String> services = (args.length == 3) ? ServiceNameVerifier.parseServiceNames(args[2])
				: ServiceNameVerifier.enabledServiceNames();
		try {
			ExportResult result = new ContractsExporter().export(specPath, outputDir, services);
			return reportResult(specPath, outputDir, services, result, out, err);
		}
		catch (RuntimeException ex) {
			err.println("Failed to export contracts: " + ex.getMessage());
			return 1;
		}
	}

	private static int reportResult(Path specPath, Path outputDir, Set<String> requestedServices, ExportResult result,
			PrintStream out, PrintStream err) {
		List<String> missingServices = requestedServices.stream()
			.filter((service) -> result.countsByService().getOrDefault(service, 0) == 0)
			.toList();
		if (!missingServices.isEmpty()) {
			err.println("No contracts found in " + specPath + " for requested service(s): "
					+ String.join(", ", missingServices));
			return 1;
		}
		if (result.totalCount() == 0) {
			err.println("No contracts found in " + specPath);
			return 1;
		}
		out.println(formatSummary(outputDir, result));
		return 0;
	}

	private static String formatSummary(Path outputDir, ExportResult result) {
		if (result.countsByService().isEmpty()) {
			return "Exported %d contract(s) to %s".formatted(result.totalCount(), outputDir);
		}
		String breakdown = result.countsByService()
			.entrySet()
			.stream()
			.map((entry) -> entry.getKey() + ": " + entry.getValue())
			.collect(Collectors.joining(", "));
		return "Exported %d contract(s) to %s (%s)".formatted(result.totalCount(), outputDir, breakdown);
	}

}
