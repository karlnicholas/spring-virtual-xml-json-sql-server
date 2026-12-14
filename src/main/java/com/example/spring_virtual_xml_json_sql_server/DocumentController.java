package com.example.spring_virtual_xml_json_sql_server;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Virtual-thread Spring MVC REST endpoints for SQL Server {@code XML} and native SQL Server
 * 2025 {@code JSON} columns on {@code dbo.documents}.
 */
@RestController
@RequestMapping("/documents")
public class DocumentController {

	private static final int TITLE_MAX_LENGTH = 200;

	private final DocumentRepository repository;

	public DocumentController(DocumentRepository repository) {
		this.repository = repository;
	}

	@GetMapping
	public List<DocumentSummary> list() {
		return repository.findAll();
	}

	@PostMapping
	public ResponseEntity<DocumentRecord> create(@RequestBody DocumentCreateRequest request) {
		String title = requiredTitle(request);
		try {
			DocumentRecord saved = repository.insert(title, request.xmlPayload(), request.jsonPayload());
			return ResponseEntity.created(URI.create("/documents/" + saved.id())).body(saved);
		}
		catch (DataAccessException ex) {
			throw badPayload(ex);
		}
	}

	@GetMapping("/{id}")
	public DocumentRecord get(@PathVariable int id) {
		return repository.findById(id).orElseThrow(() -> notFound(id));
	}

	/**
	 * Streams the {@code XML} column straight from SQL Server over HTTP chunked transfer
	 * directly on the Tomcat virtual thread.
	 */
	@GetMapping(value = "/{id}/xml", produces = MediaType.APPLICATION_XML_VALUE)
	public void streamXml(@PathVariable int id, HttpServletResponse response) throws IOException {
		boolean found = repository.streamXml(
			id, reader -> writeStream(response, MediaType.APPLICATION_XML_VALUE, reader));
		if (!found) {
			throw new ResponseStatusException(
				HttpStatus.NOT_FOUND, "no XML payload for document " + id);
		}
	}

	/**
	 * Streams an incoming {@code application/xml} HTTP request body directly into SQL Server
	 * via JDBC character streaming without buffering the full payload.
	 */
	@PutMapping(value = "/{id}/xml", consumes = {MediaType.APPLICATION_XML_VALUE, MediaType.TEXT_XML_VALUE})
	public ResponseEntity<Void> updateXml(@PathVariable int id, HttpServletRequest request)
			throws IOException {
		try (Reader reader = newStrictUtf8Reader(request.getInputStream())) {
			boolean updated = repository.updateXmlStream(id, reader);
			if (!updated) {
				throw notFound(id);
			}
			return ResponseEntity.noContent().build();
		}
		catch (DataAccessException | CharacterCodingException ex) {
			throw badPayload(ex);
		}
	}

	/**
	 * Streams the {@code JSON} column straight from SQL Server over HTTP chunked transfer
	 * directly on the Tomcat virtual thread.
	 */
	@GetMapping(value = "/{id}/json", produces = MediaType.APPLICATION_JSON_VALUE)
	public void streamJson(@PathVariable int id, HttpServletResponse response) throws IOException {
		boolean found = repository.streamJson(
			id, reader -> writeStream(response, MediaType.APPLICATION_JSON_VALUE, reader));
		if (!found) {
			throw new ResponseStatusException(
				HttpStatus.NOT_FOUND, "no JSON payload for document " + id);
		}
	}

	/**
	 * Streams an incoming {@code application/json} HTTP request body directly into SQL Server
	 * via JDBC character streaming without buffering the full payload.
	 */
	@PutMapping(value = "/{id}/json", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<Void> updateJson(@PathVariable int id, HttpServletRequest request)
			throws IOException {
		try (Reader reader = newStrictUtf8Reader(request.getInputStream())) {
			boolean updated = repository.updateJsonStream(id, reader);
			if (!updated) {
				throw notFound(id);
			}
			return ResponseEntity.noContent().build();
		}
		catch (DataAccessException | CharacterCodingException ex) {
			throw badPayload(ex);
		}
	}

	@GetMapping("/{id}/xml/info")
	public XmlInfo xmlInfo(@PathVariable int id) {
		return repository.queryXmlInfo(id)
			.orElseThrow(() -> new ResponseStatusException(
				HttpStatus.NOT_FOUND, "no XML payload for document " + id));
	}

	@GetMapping("/{id}/json/value")
	public JsonValueResult jsonValue(@PathVariable int id, @RequestParam String path) {
		if (path == null || path.isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is required");
		}
		try {
			return repository.queryJsonValue(id, path)
				.orElseThrow(() -> new ResponseStatusException(
					HttpStatus.NOT_FOUND, "no JSON payload for document " + id));
		}
		catch (DataAccessException ex) {
			throw badPayload(ex);
		}
	}

	@DeleteMapping("/{id}")
	public ResponseEntity<Void> delete(@PathVariable int id) {
		if (!repository.deleteById(id)) {
			throw notFound(id);
		}
		return ResponseEntity.noContent().build();
	}

	private static String requiredTitle(DocumentCreateRequest request) {
		if (request == null || request.title() == null || request.title().isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "title is required");
		}
		if (request.title().length() > TITLE_MAX_LENGTH) {
			throw new ResponseStatusException(
				HttpStatus.BAD_REQUEST, "title must be at most " + TITLE_MAX_LENGTH + " characters");
		}
		return request.title();
	}

	private static ResponseStatusException badPayload(Throwable ex) {
		Throwable root = ex.getCause() instanceof SQLException ? ex.getCause() : ex;
		return new ResponseStatusException(HttpStatus.BAD_REQUEST, root.getMessage(), ex);
	}

	private static ResponseStatusException notFound(int id) {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "no document " + id);
	}

	private static void writeStream(HttpServletResponse response, String mediaType, Reader reader)
			throws IOException {
		response.setStatus(HttpServletResponse.SC_OK);
		response.setContentType(mediaType);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		OutputStreamWriter writer = new OutputStreamWriter(
			response.getOutputStream(), StandardCharsets.UTF_8);
		reader.transferTo(writer);
		writer.flush();
	}

	private static Reader newStrictUtf8Reader(InputStream inputStream) {
		CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
			.onMalformedInput(CodingErrorAction.REPORT)
			.onUnmappableCharacter(CodingErrorAction.REPORT);
		return new InputStreamReader(inputStream, decoder);
	}

}
