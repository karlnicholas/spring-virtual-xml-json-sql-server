package com.example.spring_virtual_xml_json_sql_server;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.MSSQLServerContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Starts a local SQL Server 2025 Docker container via Testcontainers and wires the shared
 * JDBC {@code spring.datasource.*} (used by both application queries and Flyway migrations)
 * to it with {@code responseBuffering=adaptive}. Used by both
 * {@link TestSpringVirtualXmlJsonSqlServerApplication} ({@code mvnw spring-boot:test-run})
 * and {@link SpringVirtualXmlJsonSqlServerIT}.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

	@Bean(initMethod = "start", destroyMethod = "stop")
	MSSQLServerContainer<?> sqlServerContainer() {
		return new MSSQLServerContainer<>(
				DockerImageName.parse("mcr.microsoft.com/mssql/server:2025-latest"))
				.acceptLicense();
	}

	@Bean
	DynamicPropertyRegistrar sqlServerProperties(MSSQLServerContainer<?> sqlServer) {
		return registry -> {
			registry.add("spring.datasource.url", () -> String.format(
					"jdbc:sqlserver://%s:%d;databaseName=master;encrypt=true;"
						+ "trustServerCertificate=true;responseBuffering=adaptive",
					sqlServer.getHost(),
					sqlServer.getMappedPort(MSSQLServerContainer.MS_SQL_SERVER_PORT)));
			registry.add("spring.datasource.username", sqlServer::getUsername);
			registry.add("spring.datasource.password", sqlServer::getPassword);
		};
	}

}
