package com.example.spring_virtual_xml_json_sql_server;

/**
 * One row of {@code dbo.documents}, including the JDBC SQL Server column type names
 * reported by {@code mssql-jdbc} for the XML and JSON columns.
 */
public record DocumentRecord(
		Integer id,
		String title,
		String xmlType,
		String xmlPayload,
		String jsonType,
		String jsonPayload) {
}
