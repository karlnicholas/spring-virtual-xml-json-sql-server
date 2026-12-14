package com.example.spring_virtual_xml_json_sql_server;

import java.io.IOException;
import java.io.Reader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Blocking JDBC access to {@code dbo.documents} executed on Java 21 virtual threads
 * through Spring's {@link JdbcClient}, {@link JdbcTemplate}, and {@code mssql-jdbc}.
 *
 * <p>With {@code responseBuffering=adaptive}, SQL Server {@code XML} and {@code JSON}
 * columns stream over TDS PLP as {@link Reader} streams without buffering full documents:
 * <ul>
 *   <li>Outbound {@code INSERT} parameters bind {@code XML} via {@link SQLXML} /
 *       {@link Types#SQLXML} and {@code JSON} via {@link microsoft.sql.Types#JSON} on SQL
 *       Server 2025 / Azure SQL Database (falling back to {@link Types#NVARCHAR} on SQL
 *       Server 2022 and earlier).</li>
 *   <li>Streaming uploads pass the HTTP request {@link Reader} straight to
 *       {@link PreparedStatement#setNCharacterStream(int, Reader)} so {@code mssql-jdbc}
 *       streams TDS PLP chunks without materializing the full body.</li>
 *   <li>When one row contains multiple LOB columns ({@code xml_payload} then
 *       {@code json_payload}), each column is drained in column order before reading the next.</li>
 * </ul>
 */
@Repository
public class DocumentRepository {

	@FunctionalInterface
	public interface ReaderConsumer {
		void accept(Reader reader) throws IOException;
	}

	private final JdbcClient jdbcClient;
	private final JdbcTemplate jdbcTemplate;
	private final DataSource dataSource;
	private volatile Boolean nativeJsonColumn;

	public DocumentRepository(JdbcClient jdbcClient, JdbcTemplate jdbcTemplate, DataSource dataSource) {
		this.jdbcClient = jdbcClient;
		this.jdbcTemplate = jdbcTemplate;
		this.dataSource = dataSource;
	}

	public List<DocumentSummary> findAll() {
		return jdbcClient.sql("""
				SELECT id,
				       title,
				       CASE WHEN xml_payload IS NOT NULL THEN 1 ELSE 0 END AS has_xml,
				       CASE WHEN json_payload IS NOT NULL THEN 1 ELSE 0 END AS has_json
				FROM dbo.documents
				ORDER BY id
				""")
			.query((rs, rowNum) -> new DocumentSummary(
				rs.getInt("id"),
				rs.getString("title"),
				rs.getInt("has_xml") == 1,
				rs.getInt("has_json") == 1))
			.list();
	}

	public Optional<DocumentRecord> findById(int id) {
		return jdbcTemplate.execute((ConnectionCallback<Optional<DocumentRecord>>) connection -> {
			try (PreparedStatement ps = connection.prepareStatement("""
					SELECT id, title, xml_payload, json_payload
					FROM dbo.documents
					WHERE id = ?
					""")) {
				ps.setInt(1, id);
				try (ResultSet rs = ps.executeQuery()) {
					if (!rs.next()) {
						return Optional.empty();
					}
					ResultSetMetaData meta = rs.getMetaData();
					String xmlType = meta.getColumnTypeName(3);
					String jsonType = meta.getColumnTypeName(4);

					// Drain streaming LOBs in column order under responseBuffering=adaptive.
					int rowId = rs.getInt(1);
					String title = rs.getString(2);
					String xmlPayload = readCharacterStream(rs, 3);
					String jsonPayload = readCharacterStream(rs, 4);
					return Optional.of(new DocumentRecord(
						rowId, title, xmlType, xmlPayload, jsonType, jsonPayload));
				}
			}
		});
	}

	/**
	 * Inserts one row with explicit {@code XML} and {@code JSON} parameter bindings
	 * (including typed NULLs) and reads the assigned identity via {@code OUTPUT INSERTED.id}.
	 */
	public DocumentRecord insert(String title, String xmlPayload, String jsonPayload) {
		Integer insertedId = jdbcTemplate.execute((ConnectionCallback<Integer>) connection -> {
			boolean useNativeJson = isNativeJsonColumn(connection);
			SQLXML sqlXml = null;
			try (PreparedStatement ps = connection.prepareStatement("""
					INSERT INTO dbo.documents (title, xml_payload, json_payload)
					OUTPUT INSERTED.id
					VALUES (?, ?, ?)
					""")) {
				ps.setString(1, title);
				if (xmlPayload == null) {
					ps.setNull(2, Types.SQLXML);
				}
				else {
					sqlXml = connection.createSQLXML();
					sqlXml.setString(xmlPayload);
					ps.setSQLXML(2, sqlXml);
				}
				if (jsonPayload == null) {
					ps.setNull(3, useNativeJson ? microsoft.sql.Types.JSON : Types.NVARCHAR);
				}
				else if (useNativeJson) {
					ps.setObject(3, jsonPayload, microsoft.sql.Types.JSON);
				}
				else {
					ps.setNString(3, jsonPayload);
				}
				try (ResultSet rs = ps.executeQuery()) {
					if (!rs.next()) {
						throw new SQLException("INSERT did not return generated id");
					}
					return rs.getInt("id");
				}
			}
			finally {
				if (sqlXml != null) {
					sqlXml.free();
				}
			}
		});
		return findById(insertedId).orElseThrow();
	}

	/**
	 * Streams the {@code XML} column straight from TDS PLP chunks without buffering the whole
	 * document in memory. Returns {@code false} when the row does not exist or {@code xml_payload}
	 * is NULL.
	 */
	public boolean streamXml(int id, ReaderConsumer consumer) throws IOException {
		return streamColumn(id, "xml_payload", consumer);
	}

	/**
	 * Streams the {@code JSON} column straight from TDS PLP chunks without buffering the whole
	 * document in memory. Returns {@code false} when the row does not exist or {@code json_payload}
	 * is NULL.
	 */
	public boolean streamJson(int id, ReaderConsumer consumer) throws IOException {
		return streamColumn(id, "json_payload", consumer);
	}

	/**
	 * Streams an incoming character reader directly into the {@code XML} column via TDS PLP chunks.
	 */
	public boolean updateXmlStream(int id, Reader xmlReader) {
		return updateStreamColumn(id, "xml_payload", xmlReader);
	}

	/**
	 * Streams an incoming character reader directly into the {@code JSON} column via TDS PLP chunks.
	 */
	public boolean updateJsonStream(int id, Reader jsonReader) {
		return updateStreamColumn(id, "json_payload", jsonReader);
	}

	/**
	 * Runs SQL Server XQuery {@code .value(...)} against the native {@code XML} column.
	 */
	public Optional<XmlInfo> queryXmlInfo(int id) {
		return jdbcClient.sql("""
				SELECT id,
				       xml_payload.value('local-name(/*[1])', 'NVARCHAR(200)') AS root_element,
				       xml_payload.value('count(//*)', 'INT') AS element_count
				FROM dbo.documents
				WHERE id = :id AND xml_payload IS NOT NULL
				""")
			.param("id", id)
			.query((rs, rowNum) -> new XmlInfo(
				rs.getInt("id"),
				rs.getString("root_element"),
				rs.getInt("element_count")))
			.optional();
	}

	/**
	 * Runs parameterized {@code JSON_VALUE(json_payload, :path)} against the {@code JSON} column.
	 */
	public Optional<JsonValueResult> queryJsonValue(int id, String path) {
		return jdbcClient.sql("""
				SELECT id, JSON_VALUE(json_payload, :path) AS extracted
				FROM dbo.documents
				WHERE id = :id AND json_payload IS NOT NULL
				""")
			.param("id", id)
			.param("path", path)
			.query((rs, rowNum) -> new JsonValueResult(
				rs.getInt("id"),
				path,
				rs.getString("extracted")))
			.optional();
	}

	public boolean deleteById(int id) {
		return jdbcClient.sql("DELETE FROM dbo.documents WHERE id = :id")
			.param("id", id)
			.update() > 0;
	}

	private boolean streamColumn(int id, String columnName, ReaderConsumer consumer) throws IOException {
		String sql = "SELECT " + columnName + " FROM dbo.documents WHERE id = ?";
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(sql)) {
			ps.setInt(1, id);
			try (ResultSet rs = ps.executeQuery()) {
				if (!rs.next()) {
					return false;
				}
				try (Reader reader = rs.getCharacterStream(1)) {
					if (reader == null) {
						return false;
					}
					consumer.accept(reader);
					return true;
				}
			}
		}
		catch (SQLException ex) {
			DataAccessException translated = jdbcTemplate.getExceptionTranslator()
				.translate("stream " + columnName, sql, ex);
			throw translated != null
				? translated
				: new UncategorizedSQLException("stream " + columnName, sql, ex);
		}
	}

	private boolean updateStreamColumn(int id, String columnName, Reader reader) {
		String sql = "UPDATE dbo.documents SET " + columnName + " = ? WHERE id = ?";
		return Boolean.TRUE.equals(jdbcTemplate.execute((ConnectionCallback<Boolean>) connection -> {
			try (PreparedStatement ps = connection.prepareStatement(sql)) {
				ps.setNCharacterStream(1, reader);
				ps.setInt(2, id);
				return ps.executeUpdate() > 0;
			}
		}));
	}

	private boolean isNativeJsonColumn(Connection connection) throws SQLException {
		Boolean cached = nativeJsonColumn;
		if (cached != null) {
			return cached;
		}
		try (PreparedStatement ps = connection.prepareStatement("""
				SELECT DATA_TYPE
				FROM INFORMATION_SCHEMA.COLUMNS
				WHERE TABLE_SCHEMA = 'dbo'
				  AND TABLE_NAME = 'documents'
				  AND COLUMN_NAME = 'json_payload'
				""");
				ResultSet rs = ps.executeQuery()) {
			boolean supported = rs.next() && "json".equalsIgnoreCase(rs.getString(1));
			nativeJsonColumn = supported;
			return supported;
		}
	}

	private static String readCharacterStream(ResultSet rs, int columnIndex) throws SQLException {
		try (Reader reader = rs.getCharacterStream(columnIndex)) {
			if (reader == null) {
				return null;
			}
			StringBuilder sb = new StringBuilder();
			char[] buffer = new char[8192];
			int read;
			while ((read = reader.read(buffer)) != -1) {
				sb.append(buffer, 0, read);
			}
			return sb.toString();
		}
		catch (IOException ex) {
			throw new SQLException("Failed to read character stream for column " + columnIndex, ex);
		}
	}

}
