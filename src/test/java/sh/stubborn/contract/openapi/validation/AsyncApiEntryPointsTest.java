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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import org.jspecify.annotations.NullUnmarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The command line, the JUnit extension and the report of the AsyncAPI check.
 */
@NullUnmarked
class AsyncApiEntryPointsTest {

	private static final String DOCUMENT = AsyncApiContractsVerifierTest.PRODUCT_EVENTS.toString();

	@TempDir
	Path contracts;

	private final ByteArrayOutputStream out = new ByteArrayOutputStream();

	private final ByteArrayOutputStream err = new ByteArrayOutputStream();

	@AfterEach
	void clearProperties() {
		System.clearProperty(AsyncApiContractsVerifierExtension.ASYNCAPI_DOCUMENT_PROPERTY);
		System.clearProperty(AsyncApiContractsVerifierExtension.CONTRACTS_DIR_PROPERTY);
	}

	private int run(String... args) {
		return AsyncApiContractsVerifierMain.run(args, new PrintStream(this.out, true, StandardCharsets.UTF_8),
				new PrintStream(this.err, true, StandardCharsets.UTF_8));
	}

	private void writeWrongTopicContract() throws IOException {
		Files.writeString(this.contracts.resolve("wrong.yml"),
				"input:\n  triggeredBy: send()\noutputMessage:\n  sentTo: orders\n  body: {}\n");
	}

	@Test
	void the_command_line_exits_0_1_or_2() throws IOException {
		assertThat(run(DOCUMENT, this.contracts.toString())).isZero();
		assertThat(this.out.toString(StandardCharsets.UTF_8)).contains("All messaging contracts match");

		writeWrongTopicContract();
		assertThat(run(DOCUMENT, this.contracts.toString())).isEqualTo(1);
		assertThat(this.err.toString(StandardCharsets.UTF_8)).contains("No AsyncAPI channel has the address 'orders'");

		assertThat(run(DOCUMENT)).isEqualTo(2);
		assertThat(this.err.toString(StandardCharsets.UTF_8))
			.contains("Usage: <asyncapi-document-path> <contracts-directory>");
	}

	@Test
	void main_exits_only_when_a_contract_does_not_match() throws IOException {
		List<Integer> exits = new ArrayList<>();
		IntConsumer exit = AsyncApiContractsVerifierMain.exit;
		AsyncApiContractsVerifierMain.exit = exits::add;
		try {
			AsyncApiContractsVerifierMain.main(new String[] { DOCUMENT, this.contracts.toString() });
			writeWrongTopicContract();
			AsyncApiContractsVerifierMain.main(new String[] { DOCUMENT, this.contracts.toString() });
		}
		finally {
			AsyncApiContractsVerifierMain.exit = exit;
		}

		assertThat(exits).containsExactly(1);
	}

	@Test
	void the_report_lists_every_violation() {
		AsyncApiVerificationReport report = new AsyncApiVerificationReport(
				List.of(new AsyncApiContractViolation(Path.of("a.yml"), "a", "first"),
						new AsyncApiContractViolation(Path.of("b.yml"), "b", "second")));

		assertThat(report.render()).isEqualTo("❌ Found 2 contract violations:" + System.lineSeparator()
				+ "1) a - first [a.yml]" + System.lineSeparator() + "2) b - second [b.yml]");
	}

	@VerifyContractsAgainstAsyncApi(asyncApiDocument = "src/test/resources/asyncapi/product-events/asyncapi.yaml",
			contractsDir = "src/test/resources/asyncapi/product-events")
	static class Annotated {

	}

	@VerifyContractsAgainstAsyncApi
	static class FromProperties {

	}

	/** An extension context that only knows its test class. */
	private static ExtensionContext context(Class<?> testClass) {
		return (ExtensionContext) Proxy.newProxyInstance(AsyncApiEntryPointsTest.class.getClassLoader(),
				new Class<?>[] { ExtensionContext.class }, (proxy, method, args) -> {
					if ("getRequiredTestClass".equals(method.getName())) {
						return testClass;
					}
					throw new UnsupportedOperationException(method.getName());
				});
	}

	@Test
	void the_extension_checks_the_annotated_document_and_contracts() {
		new AsyncApiContractsVerifierExtension().beforeAll(context(Annotated.class));
	}

	@Test
	void the_extension_falls_back_to_system_properties_and_fails_on_violations() throws IOException {
		AsyncApiContractsVerifierExtension extension = new AsyncApiContractsVerifierExtension();
		assertThatThrownBy(() -> extension.beforeAll(context(FromProperties.class)))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("scc.asyncapi.document and scc.contracts.dir");
		assertThatThrownBy(() -> extension.beforeAll(context(Object.class))).isInstanceOf(IllegalStateException.class);
		System.setProperty(AsyncApiContractsVerifierExtension.ASYNCAPI_DOCUMENT_PROPERTY, DOCUMENT);
		assertThatThrownBy(() -> extension.beforeAll(context(FromProperties.class)))
			.isInstanceOf(IllegalStateException.class);

		System.setProperty(AsyncApiContractsVerifierExtension.CONTRACTS_DIR_PROPERTY, this.contracts.toString());
		extension.beforeAll(context(FromProperties.class));

		writeWrongTopicContract();
		assertThatThrownBy(() -> extension.beforeAll(context(FromProperties.class))).isInstanceOf(AssertionError.class)
			.hasMessageContaining("No AsyncAPI channel has the address 'orders'");
	}

}
