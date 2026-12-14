package com.example.spring_virtual_xml_json_sql_server;

/**
 * Request body for creating a document with optional XML and JSON payloads.
 */
public record DocumentCreateRequest(String title, String xmlPayload, String jsonPayload) {
}
