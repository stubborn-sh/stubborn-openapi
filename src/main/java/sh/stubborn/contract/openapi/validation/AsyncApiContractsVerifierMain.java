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

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.function.IntConsumer;

/**
 * Command line entry point: checks the messaging contracts in a directory against an
 * AsyncAPI 3 document.
 *
 * <pre>
 * java -cp ... sh.stubborn.contract.openapi.validation.AsyncApiContractsVerifierMain asyncapi.yaml src/test/resources/contracts
 * </pre>
 *
 * Exits with {@code 0} if every contract matches, {@code 1} if any does not, and
 * {@code 2} on wrong arguments.
 *
 * @since 0.3.1
 */
public final class AsyncApiContractsVerifierMain {

	/** Exits the JVM; replaced in tests. */
	static IntConsumer exit = System::exit;

	private AsyncApiContractsVerifierMain() {
		throw new AssertionError("Utility class");
	}

	/**
	 * Runs the check.
	 * @param args the AsyncAPI document and the contracts directory
	 */
	public static void main(String[] args) {
		int status = run(args, System.out, System.err);
		if (status != 0) {
			exit.accept(status);
		}
	}

	static int run(String[] args, PrintStream out, PrintStream err) {
		if (args.length != 2) {
			err.println("Usage: <asyncapi-document-path> <contracts-directory>");
			return 2;
		}
		AsyncApiVerificationReport report = new AsyncApiContractsVerifier().verify(Path.of(args[0]), Path.of(args[1]));
		if (report.hasViolations()) {
			err.println(report.render());
			return 1;
		}
		out.println(report.render());
		return 0;
	}

}
