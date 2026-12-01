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

import java.io.File;
import java.util.Collection;
import java.util.List;

import sh.stubborn.contract.spec.Contract;
import sh.stubborn.contract.spec.ContractConverter;

/**
 * A test-only converter (registered in the test classpath's {@code META-INF/services})
 * for {@code *.unnamed} files: it produces contracts without a name, as a third-party
 * converter may.
 */
public class UnnamedContractConverter implements ContractConverter<Collection<Contract>> {

	@Override
	public boolean isAccepted(File file) {
		return file.getName().endsWith(".unnamed");
	}

	@Override
	public Collection<Contract> convertFrom(File file) {
		return List.of(Contract.make((contract) -> {
			contract.input((input) -> input.triggeredBy("send()"));
			contract.outputMessage((output) -> output.sentTo("nowhere"));
		}), Contract.make((contract) -> {
			contract.name(" ");
			contract.input((input) -> input.triggeredBy("send()"));
			contract.outputMessage((output) -> output.sentTo("nowhere"));
		}));
	}

	@Override
	public Collection<Contract> convertTo(Collection<Contract> contracts) {
		throw new UnsupportedOperationException();
	}

}
