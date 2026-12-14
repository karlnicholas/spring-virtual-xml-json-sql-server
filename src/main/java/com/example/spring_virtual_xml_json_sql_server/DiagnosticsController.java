package com.example.spring_virtual_xml_json_sql_server;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lightweight runtime probes for database identity, SQL Server version,
 * {@code dbo.documents.json_payload} column type, TLS configuration,
 * virtual-thread execution, and HikariCP pool state.
 */
@RestController
@RequestMapping("/diagnostics")
public class DiagnosticsController {

	private final JdbcClient jdbcClient;
	private final DataSource dataSource;
	private final boolean encrypt;

	public DiagnosticsController(
			JdbcClient jdbcClient,
			DataSource dataSource,
			@Value("${app.db.encrypt:true}") boolean encrypt) {
		this.jdbcClient = jdbcClient;
		this.dataSource = dataSource;
		this.encrypt = encrypt;
	}

	@GetMapping("/db")
	public Map<String, Object> db() {
		return jdbcClient.sql("""
				SELECT SUSER_SNAME() AS principal,
				       DB_NAME() AS databaseName,
				       CAST(@@SPID AS INT) AS spid,
				       CAST(SERVERPROPERTY('ProductMajorVersion') AS INT) AS productMajorVersion,
				       (SELECT DATA_TYPE
				        FROM INFORMATION_SCHEMA.COLUMNS
				        WHERE TABLE_SCHEMA = 'dbo'
				          AND TABLE_NAME = 'documents'
				          AND COLUMN_NAME = 'json_payload') AS jsonColumnType,
				       @@VERSION AS serverVersion
				""")
			.query((rs, rowNum) -> {
				Map<String, Object> body = new LinkedHashMap<>();
				body.put("authMode", "SqlPassword");
				body.put("encrypt", encrypt);
				body.put("principal", rs.getString("principal"));
				body.put("databaseName", rs.getString("databaseName"));
				body.put("spid", rs.getInt("spid"));
				body.put("productMajorVersion", rs.getInt("productMajorVersion"));
				body.put("jsonColumnType", rs.getString("jsonColumnType"));
				body.put("serverVersion", firstLine(rs.getString("serverVersion")));
				body.put("virtualThread", Thread.currentThread().isVirtual());
				body.put("javaVersion", Runtime.version().toString());
				return body;
			})
			.single();
	}

	@GetMapping("/pool")
	public Map<String, Object> pool() {
		HikariDataSource hikari = unwrapHikari(dataSource);
		Map<String, Object> body = new LinkedHashMap<>();
		if (hikari == null) {
			body.put("pooled", false);
			body.put("virtualThread", Thread.currentThread().isVirtual());
			return body;
		}
		body.put("pooled", true);
		HikariPoolMXBean metrics = hikari.getHikariPoolMXBean();
		if (metrics != null) {
			body.put("allocatedSize", metrics.getTotalConnections());
			body.put("acquiredSize", metrics.getActiveConnections());
			body.put("idleSize", metrics.getIdleConnections());
			body.put("pendingAcquireSize", metrics.getThreadsAwaitingConnection());
		}
		else {
			body.put("allocatedSize", 0);
			body.put("acquiredSize", 0);
			body.put("idleSize", 0);
			body.put("pendingAcquireSize", 0);
		}
		body.put("maxAllocatedSize", hikari.getMaximumPoolSize());
		body.put("virtualThread", Thread.currentThread().isVirtual());
		return body;
	}

	private static HikariDataSource unwrapHikari(DataSource dataSource) {
		if (dataSource instanceof HikariDataSource hikari) {
			return hikari;
		}
		try {
			if (dataSource.isWrapperFor(HikariDataSource.class)) {
				return dataSource.unwrap(HikariDataSource.class);
			}
		}
		catch (SQLException ignored) {
			return null;
		}
		return null;
	}

	private static String firstLine(String text) {
		if (text == null) {
			return "";
		}
		int newline = text.indexOf('\n');
		return (newline >= 0 ? text.substring(0, newline) : text).trim();
	}

}
