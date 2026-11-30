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

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Checks the messaging contracts in a directory against an AsyncAPI 3 document before the
 * tests of the annotated class run, and fails them if any contract does not match.
 *
 * <pre>
 * &#64;VerifyContractsAgainstAsyncApi(asyncApiDocument = "src/main/resources/asyncapi.yaml",
 *         contractsDir = "src/test/resources/contracts")
 * class ContractsMatchAsyncApiTest {
 * }
 * </pre>
 *
 * @since 0.3.1
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(AsyncApiContractsVerifierExtension.class)
public @interface VerifyContractsAgainstAsyncApi {

	/**
	 * The root file of the AsyncAPI document; if empty, the {@code scc.asyncapi.document}
	 * system property.
	 * @return the document path
	 */
	String asyncApiDocument()

	default "";

	/**
	 * The contracts directory; if empty, the {@code scc.contracts.dir} system property.
	 * @return the contracts directory
	 */
	String contractsDir() default "";

}
