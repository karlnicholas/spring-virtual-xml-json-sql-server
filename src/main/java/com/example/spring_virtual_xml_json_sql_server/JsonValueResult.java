package com.example.spring_virtual_xml_json_sql_server;

/**
 * Result of server-side SQL Server {@code JSON_VALUE(json_payload, @path)}.
 */
public record JsonValueResult(Integer id, String path, String value) {
}
