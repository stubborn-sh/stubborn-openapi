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

import java.util.List;

/**
 * The result of checking contracts against an AsyncAPI document.
 *
 * @param violations the contracts that do not match
 * @since 0.3.1
 */
public record AsyncApiVerificationReport(List<AsyncApiContractViolation> violations) {

	/**
	 * Whether any contract does not match.
	 * @return {@code true} if there are violations
	 */
	public boolean hasViolations() {
		return !violations.isEmpty();
	}

	/**
	 * The report as text.
	 * @return the rendered report
	 */
	public String render() {
		if (violations.isEmpty()) {
			return "✅ All messaging contracts match the AsyncAPI document.";
		}
		StringBuilder builder = new StringBuilder();
		builder.append("❌ Found ")
			.append(violations.size())
			.append(" contract violations:")
			.append(System.lineSeparator());
		for (int i = 0; i < violations.size(); i++) {
			AsyncApiContractViolation violation = violations.get(i);
			builder.append(i + 1)
				.append(") ")
				.append(violation.contractName())
				.append(" - ")
				.append(violation.message())
				.append(" [")
				.append(violation.sourcePath())
				.append(']')
				.append(System.lineSeparator());
		}
		return builder.toString().trim();
	}

}
