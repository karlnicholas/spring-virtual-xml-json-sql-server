package com.example.spring_virtual_xml_json_sql_server;

/**
 * Lightweight list entry for {@code dbo.documents} without pulling LOB bodies.
 */
public record DocumentSummary(Integer id, String title, boolean hasXml, boolean hasJson) {
}
