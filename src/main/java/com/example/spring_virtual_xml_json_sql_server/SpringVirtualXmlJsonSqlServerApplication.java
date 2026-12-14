package com.example.spring_virtual_xml_json_sql_server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Java 21 virtual-thread REST demo of SQL Server {@code XML} and native SQL Server 2025
 * {@code JSON} columns using Spring MVC, JDBC, and {@code mssql-jdbc}.
 *
 * <p>Flyway migrates {@code dbo.documents} through the shared JDBC {@code DataSource} during
 * startup. After that, {@link DocumentController} handles HTTP requests on Tomcat virtual
 * threads and streams XML and JSON payloads directly between the servlet stream and SQL Server.
 */
@SpringBootApplication
public class SpringVirtualXmlJsonSqlServerApplication {

	public static void main(String[] args) {
		SpringApplication.run(SpringVirtualXmlJsonSqlServerApplication.class, args);
	}

}
