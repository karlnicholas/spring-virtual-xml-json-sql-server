package com.example.spring_virtual_xml_json_sql_server;

import org.springframework.boot.SpringApplication;

/**
 * Starts the application on {@code http://localhost:8080} backed by an automatic
 * SQL Server 2025 Docker container (via Testcontainers) and runs Flyway migrations
 * before serving HTTP traffic on Java 21 virtual threads.
 *
 * <p>Run from IntelliJ or with {@code mvnw spring-boot:test-run}. Stopping the process
 * automatically stops and removes the Docker container.
 */
public class TestSpringVirtualXmlJsonSqlServerApplication {

	public static void main(String[] args) {
		SpringApplication.from(SpringVirtualXmlJsonSqlServerApplication::main)
			.with(TestcontainersConfiguration.class)
			.run(args);
	}

}
