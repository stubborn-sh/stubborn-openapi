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
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.swagger.v3.oas.models.OpenAPI;
import org.apache.commons.lang3.StringUtils;
import sh.stubborn.contract.verifier.converter.YamlContract;

import static sh.stubborn.contract.openapi.converter.Oa3Spec.CONTRACT_ID;
import static sh.stubborn.contract.openapi.converter.Oa3Spec.DESCRIPTION;
import static sh.stubborn.contract.openapi.converter.Oa3Spec.IGNORED;
import static sh.stubborn.contract.openapi.converter.Oa3Spec.LABEL;
import static sh.stubborn.contract.openapi.converter.Oa3Spec.NAME;
import static sh.stubborn.contract.openapi.converter.Oa3Spec.PRIORITY;
import static sh.stubborn.contract.openapi.converter.Oa3Spec.SERVICE_NAME;
import static sh.stubborn.contract.openapi.converter.Oa3Spec.X_CONTRACTS;
import static sh.stubborn.contract.openapi.converter.Utils.EMPTY_LIST;
import static sh.stubborn.contract.openapi.converter.Utils.get;
import static sh.stubborn.contract.openapi.converter.Utils.getOrDefault;

class Oa3ToScc {

	private final ServiceNameVerifier serviceNameVerifier = new ServiceNameVerifier();

	Stream<YamlContract> convert(OpenAPI openApi) {
		return convertWithServiceName(openApi, serviceNameVerifier::checkServiceEnabled)
			.map(NamedYamlContract::contract);
	}

	Stream<YamlContract> convert(OpenAPI openApi, File sourceFile) {
		Predicate<String> filter = serviceNameVerifier.filterFor(sourceFile, declaredServiceNames(openApi));
		return convertWithServiceName(openApi, filter).map(NamedYamlContract::contract);
	}

	Stream<NamedYamlContract> convertWithServiceName(OpenAPI openApi, Predicate<String> serviceFilter) {
		return contractEntries(openApi).filter((entry) -> serviceFilter.test(get(entry.contract(), SERVICE_NAME)))
			.map((entry) -> new NamedYamlContract(get(entry.contract(), SERVICE_NAME),
					getYamlContract(entry.spec(), entry.contract())));
	}

	boolean hasContracts(OpenAPI openApi) {
		return contractEntries(openApi).findAny().isPresent();
	}

	Set<String> declaredServiceNames(OpenAPI openApi) {
		return contractEntries(openApi).map((entry) -> (String) get(entry.contract(), SERVICE_NAME))
			.filter(StringUtils::isNotBlank)
			.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	private Stream<ContractEntry> contractEntries(OpenAPI openApi) {
		if (openApi.getPaths() == null) {
			return Stream.empty();
		}
		return openApi.getPaths()
			.entrySet()
			.stream()
			.flatMap((path) -> path.getValue()
				.readOperations()
				.stream()
				.filter((operation) -> operation.getExtensions() != null
						&& operation.getExtensions().get(X_CONTRACTS) != null)
				.flatMap((operation) -> {
					Oa3Spec spec = new Oa3Spec(path.getKey(), path.getValue(), operation);
					return getOrDefault(operation.getExtensions(), X_CONTRACTS, EMPTY_LIST).stream()
						.map((contract) -> new ContractEntry(spec, contract));
				}));
	}

	private YamlContract getYamlContract(Oa3Spec spec, Map<String, Object> contract) {
		Object contractId = get(contract, CONTRACT_ID);
		YamlContract yaml = new YamlContract();
		yaml.name = get(contract, NAME);
		yaml.description = get(contract, DESCRIPTION);
		yaml.priority = get(contract, PRIORITY);
		yaml.label = get(contract, LABEL);
		yaml.ignored = getOrDefault(contract, IGNORED, false);
		yaml.request = new Oa3ToSccRequest(spec, contractId).convert(contract);
		yaml.response = new Oa3ToSccResponse(spec, contractId).convert();
		return yaml;
	}

	private record ContractEntry(Oa3Spec spec, Map<String, Object> contract) {
	}

}
