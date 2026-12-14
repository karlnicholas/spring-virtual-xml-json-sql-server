package com.example.spring_virtual_xml_json_sql_server;

/**
 * Result of server-side SQL Server XQuery {@code xml_payload.value(...)} inspection.
 */
public record XmlInfo(Integer id, String rootElement, Integer elementCount) {
}
