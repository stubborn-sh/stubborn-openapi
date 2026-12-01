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

import java.nio.file.Path;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * JUnit 5 extension behind {@link VerifyContractsAgainstAsyncApi}.
 *
 * @since 0.3.1
 */
public class AsyncApiContractsVerifierExtension implements BeforeAllCallback {

	static final String ASYNCAPI_DOCUMENT_PROPERTY = "scc.asyncapi.document";

	static final String CONTRACTS_DIR_PROPERTY = "scc.contracts.dir";

	private final AsyncApiContractsVerifier verifier = new AsyncApiContractsVerifier();

	/**
	 * Checks the contracts once, before all tests of the class.
	 * @param context the extension context
	 */
	@Override
	public void beforeAll(ExtensionContext context) {
		VerifyContractsAgainstAsyncApi annotation = context.getRequiredTestClass()
			.getAnnotation(VerifyContractsAgainstAsyncApi.class);
		String document = (annotation != null) ? annotation.asyncApiDocument() : "";
		String contractsDir = (annotation != null) ? annotation.contractsDir() : "";
		if (document.isBlank()) {
			document = System.getProperty(ASYNCAPI_DOCUMENT_PROPERTY, "");
		}
		if (contractsDir.isBlank()) {
			contractsDir = System.getProperty(CONTRACTS_DIR_PROPERTY, "");
		}
		if (document.isBlank() || contractsDir.isBlank()) {
			throw new IllegalStateException("The AsyncAPI document and the contracts directory must be configured "
					+ "via @VerifyContractsAgainstAsyncApi or the system properties " + ASYNCAPI_DOCUMENT_PROPERTY
					+ " and " + CONTRACTS_DIR_PROPERTY);
		}
		AsyncApiVerificationReport report = this.verifier.verify(Path.of(document), Path.of(contractsDir));
		if (report.hasViolations()) {
			throw new AssertionError(report.render());
		}
	}

}
