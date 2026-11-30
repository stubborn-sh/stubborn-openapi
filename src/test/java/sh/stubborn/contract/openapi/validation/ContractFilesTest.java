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

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.NullUnmarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sh.stubborn.contract.spec.internal.DslProperty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@NullUnmarked
class ContractFilesTest {

	@TempDir
	Path dir;

	@Test
	void names_a_contract_without_a_name_after_its_file_and_position() throws IOException {
		Files.writeString(this.dir.resolve("events.unnamed"), "");

		assertThat(ContractFiles.load(this.dir, (path, name, message) -> {
		})).extracting(ContractFiles.Source::name).containsExactly("events.unnamed#1", "events.unnamed#2");
	}

	@Test
	void reports_a_directory_that_cannot_be_scanned() {
		List<String> problems = new ArrayList<>();

		assertThat(ContractFiles.load(this.dir.resolve("missing"),
				(path, name, message) -> problems.add(name + ": " + message)))
			.isEmpty();
		assertThat(problems).singleElement().asString().startsWith("Contracts: Failed to scan contracts directory: ");
	}

	@Test
	void reads_the_server_side_value_when_there_is_no_client_side() {
		assertThat(ContractFiles.value(new DslProperty<>(null, "server"))).isEqualTo("server");
		assertThat(ContractFiles.value(new DslProperty<>("client", "server"))).isEqualTo("client");
		assertThat(ContractFiles.value(null)).isNull();
	}

	@Test
	void utility_classes_cannot_be_instantiated() throws ReflectiveOperationException {
		for (Class<?> type : List.of(ContractFiles.class, MessageCheck.class, AsyncApiContractsVerifierMain.class)) {
			Constructor<?> constructor = type.getDeclaredConstructor();
			constructor.setAccessible(true);
			assertThatThrownBy(constructor::newInstance).as(type.getSimpleName())
				.isInstanceOf(InvocationTargetException.class)
				.cause()
				.isInstanceOf(AssertionError.class);
		}
	}

}
