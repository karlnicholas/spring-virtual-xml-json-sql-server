package com.example.spring_virtual_xml_json_sql_server;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * End-to-end virtual-thread Spring MVC + JDBC integration test backed by the SQL Server 2025
 * Testcontainer from {@link TestcontainersConfiguration}. Flyway creates {@code dbo.documents}
 * with native {@code XML} and {@code JSON} columns before the first HTTP request.
 *
 * <p>Named {@code *IT} so default {@code mvn package} / {@code mvn test} stays free of Docker.
 * Run with {@code mvn verify -Pit} or directly from IntelliJ.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class SpringVirtualXmlJsonSqlServerIT {

	@Autowired
	private RestTestClient client;

	@Test
	void createsReadsStreamsQueriesAndDeletesXmlAndJsonDocument() {
		String xml = "<catalog><book id=\"1\"><title>TDS &amp; Virtual Threads</title></book></catalog>";
		String json = "{\"author\":\"Karl\",\"tags\":[\"jdbc\",\"mssql\",\"café € 日本語 🚀\"]}";

		DocumentRecord created = client.post()
			.uri("/documents")
			.body(new DocumentCreateRequest("First Doc", xml, json))
			.exchange()
			.expectStatus().isCreated()
			.expectHeader().valueMatches("Location", ".*/documents/\\d+")
			.expectBody(DocumentRecord.class)
			.returnResult()
			.getResponseBody();

		assertThat(created).isNotNull();
		assertThat(created.id()).isPositive();
		assertThat(created.title()).isEqualTo("First Doc");
		assertThat(created.xmlType()).isEqualTo("xml");
		assertThat(created.jsonType()).isEqualTo("json");
		assertThat(created.xmlPayload()).isEqualTo(xml);
		assertThat(created.jsonPayload()).isEqualTo(json);

		client.get()
			.uri("/documents/{id}", created.id())
			.exchange()
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.id").isEqualTo(created.id())
			.jsonPath("$.xmlType").isEqualTo("xml")
			.jsonPath("$.jsonType").isEqualTo("json")
			.jsonPath("$.xmlPayload").isEqualTo(xml)
			.jsonPath("$.jsonPayload").isEqualTo(json);

		client.get()
			.uri("/documents/{id}/xml/info", created.id())
			.exchange()
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.id").isEqualTo(created.id())
			.jsonPath("$.rootElement").isEqualTo("catalog")
			.jsonPath("$.elementCount").isEqualTo(3);

		client.get()
			.uri(uriBuilder -> uriBuilder
				.path("/documents/{id}/json/value")
				.queryParam("path", "$.author")
				.build(created.id()))
			.exchange()
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.id").isEqualTo(created.id())
			.jsonPath("$.path").isEqualTo("$.author")
			.jsonPath("$.value").isEqualTo("Karl");

		// Stream multi-chunk (>64 KB) XML and JSON payloads in and back out.
		String largeXml = buildLargeXml(700);
		String largeJson = buildLargeJson(700);

		client.put()
			.uri("/documents/{id}/xml", created.id())
			.contentType(MediaType.APPLICATION_XML)
			.body(largeXml.getBytes(StandardCharsets.UTF_8))
			.exchange()
			.expectStatus().isNoContent();

		String streamedXml = new String(
			client.get()
				.uri("/documents/{id}/xml", created.id())
				.accept(MediaType.APPLICATION_XML)
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_XML)
				.expectBody()
				.returnResult()
				.getResponseBody(),
			StandardCharsets.UTF_8);
		assertThat(streamedXml).isEqualTo(largeXml);

		client.put()
			.uri("/documents/{id}/json", created.id())
			.contentType(MediaType.APPLICATION_JSON)
			.body(largeJson.getBytes(StandardCharsets.UTF_8))
			.exchange()
			.expectStatus().isNoContent();

		String streamedJson = new String(
			client.get()
				.uri("/documents/{id}/json", created.id())
				.accept(MediaType.APPLICATION_JSON)
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody()
				.returnResult()
				.getResponseBody(),
			StandardCharsets.UTF_8);
		assertThat(streamedJson).isEqualTo(largeJson);

		client.delete()
			.uri("/documents/{id}", created.id())
			.exchange()
			.expectStatus().isNoContent();

		client.get()
			.uri("/documents/{id}", created.id())
			.exchange()
			.expectStatus().isNotFound();
	}

	@Test
	void supportsNullXmlAndNullJsonAndRejectsInvalidPayloads() {
		DocumentRecord empty = client.post()
			.uri("/documents")
			.body(new DocumentCreateRequest("Empty Payloads", null, null))
			.exchange()
			.expectStatus().isCreated()
			.expectBody(DocumentRecord.class)
			.returnResult()
			.getResponseBody();

		assertThat(empty).isNotNull();
		assertThat(empty.xmlPayload()).isNull();
		assertThat(empty.jsonPayload()).isNull();

		client.get().uri("/documents/{id}/xml", empty.id()).exchange().expectStatus().isNotFound();
		client.get().uri("/documents/{id}/json", empty.id()).exchange().expectStatus().isNotFound();

		// Invalid JSON is rejected natively by SQL Server 2025.
		client.post()
			.uri("/documents")
			.body(new DocumentCreateRequest("Bad JSON", null, "{not valid json"))
			.exchange()
			.expectStatus().isBadRequest();

		// Invalid XML is rejected natively by SQL Server.
		client.post()
			.uri("/documents")
			.body(new DocumentCreateRequest("Bad XML", "<unclosed>", null))
			.exchange()
			.expectStatus().isBadRequest();

		// Missing title is rejected before touching the database.
		client.post()
			.uri("/documents")
			.body(new DocumentCreateRequest(null, null, null))
			.exchange()
			.expectStatus().isBadRequest();

		client.delete().uri("/documents/{id}", empty.id()).exchange().expectStatus().isNoContent();
	}

	@Test
	void missingDocumentIsNotFound() {
		client.get().uri("/documents/{id}", -1).exchange().expectStatus().isNotFound();
		client.get().uri("/documents/{id}/xml", -1).exchange().expectStatus().isNotFound();
		client.get().uri("/documents/{id}/json", -1).exchange().expectStatus().isNotFound();
		client.delete().uri("/documents/{id}", -1).exchange().expectStatus().isNotFound();
	}

	@Test
	void exposesActuatorHealthAndDiagnostics() {
		client.get()
			.uri("/actuator/health")
			.exchange()
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.status").isEqualTo("UP");

		client.get()
			.uri("/diagnostics/db")
			.exchange()
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.authMode").isEqualTo("SqlPassword")
			.jsonPath("$.encrypt").isEqualTo(true)
			.jsonPath("$.productMajorVersion").value(v -> assertThat(((Number) v).intValue()).isGreaterThanOrEqualTo(17))
			.jsonPath("$.jsonColumnType").isEqualTo("json")
			.jsonPath("$.spid").isNumber()
			.jsonPath("$.virtualThread").isEqualTo(true);

		client.get()
			.uri("/diagnostics/pool")
			.exchange()
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.pooled").isEqualTo(true)
			.jsonPath("$.maxAllocatedSize").isEqualTo(32)
			.jsonPath("$.virtualThread").isEqualTo(true);
	}

	private static String buildLargeXml(int items) {
		StringBuilder sb = new StringBuilder(items * 120);
		sb.append("<catalog utf8=\"café € 日本語 🚀\">");
		for (int i = 0; i < items; i++) {
			sb.append("<item id=\"").append(i).append("\">")
				.append("0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_xml_stream")
				.append("</item>");
		}
		sb.append("</catalog>");
		return sb.toString();
	}

	private static String buildLargeJson(int items) {
		StringBuilder sb = new StringBuilder(items * 120);
		sb.append("{\"utf8\":\"café € 日本語 🚀\",\"items\":[");
		for (int i = 0; i < items; i++) {
			if (i > 0) {
				sb.append(',');
			}
			sb.append("{\"index\":").append(i)
				.append(",\"payload\":\"0123456789abcdefghijklmnopqrstuvwxyz")
				.append("ABCDEFGHIJKLMNOPQRSTUVWXYZ_json_stream\"}");
		}
		sb.append("]}");
		return sb.toString();
	}

}
