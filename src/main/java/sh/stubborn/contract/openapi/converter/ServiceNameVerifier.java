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
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;

import org.apache.commons.lang3.StringUtils;

class ServiceNameVerifier {

	static final String SERVICE_NAME_KEY = "scc.enabled.service-names";

	boolean checkServiceEnabled(String serviceName) {
		return filterForServices(enabledServiceNames()).test(serviceName);
	}

	Predicate<String> filterFor(File sourceFile, Set<String> declaredServices) {
		return filterFor(parentDirectoryName(sourceFile), enabledServiceNames(), declaredServices);
	}

	static Predicate<String> filterFor(String parentDir, Set<String> enabledServices, Set<String> declaredServices) {
		if (!enabledServices.isEmpty()) {
			return filterWithEnabledServices(parentDir, enabledServices, declaredServices);
		}
		if (parentDir != null && declaredServices.size() > 1 && declaredServices.contains(parentDir)) {
			return (serviceName) -> parentDir.equals(serviceName);
		}
		return (serviceName) -> true;
	}

	private static Predicate<String> filterWithEnabledServices(String parentDir, Set<String> enabledServices,
			Set<String> declaredServices) {
		if (parentDir != null && enabledServices.contains(parentDir)) {
			if (enabledServices.size() == 1) {
				return (serviceName) -> StringUtils.isBlank(serviceName) || parentDir.equals(serviceName);
			}
			return (serviceName) -> parentDir.equals(serviceName);
		}
		if (parentDir != null && declaredServices.contains(parentDir)) {
			return (serviceName) -> false;
		}
		return filterForServices(enabledServices);
	}

	static Predicate<String> filterForServices(Set<String> enabledServices) {
		if (enabledServices.isEmpty()) {
			return (serviceName) -> true;
		}
		return (serviceName) -> StringUtils.isBlank(serviceName) || enabledServices.contains(serviceName);
	}

	static Set<String> enabledServiceNames() {
		return parseServiceNames(System.getProperty(SERVICE_NAME_KEY));
	}

	static Set<String> parseServiceNames(String raw) {
		if (StringUtils.isBlank(raw)) {
			return Set.of();
		}
		Set<String> services = new LinkedHashSet<>();
		for (String part : StringUtils.split(raw, ',')) {
			String trimmed = StringUtils.trim(part);
			if (StringUtils.isNotBlank(trimmed)) {
				services.add(trimmed);
			}
		}
		return Collections.unmodifiableSet(services);
	}

	private static String parentDirectoryName(File sourceFile) {
		if (sourceFile == null) {
			return null;
		}
		Path parent = sourceFile.toPath().toAbsolutePath().normalize().getParent();
		Path fileName = (parent != null) ? parent.getFileName() : null;
		return (fileName != null) ? fileName.toString() : null;
	}

}
