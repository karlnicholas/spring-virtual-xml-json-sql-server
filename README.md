# spring-virtual-xml-json-sql-server

A Java 21 virtual-thread Spring Boot (Spring MVC + JDBC) REST demonstration for SQL Server **`XML`** and native SQL Server 2025 **`JSON`** columns, built as a functionally equivalent counterpart to `spring-reactive-xml-json-sql-server` for side-by-side inspection and performance comparisons.

## What the demo does

The HTTP stack is Spring MVC on embedded Tomcat (`spring-boot-starter-webmvc`) with `spring.threads.virtual.enabled=true` so every HTTP request runs on a Java 21 virtual thread. Queries go through `JdbcClient` / `DataSource` (`spring-boot-starter-jdbc` + HikariCP) and the Microsoft SQL Server JDBC driver (`mssql-jdbc`) with `responseBuffering=adaptive` for streaming LOB reads.

`src/main/resources/db/migration/V1__create_documents.sql` creates `dbo.documents` (identical to the reactive demo):

- `id INT IDENTITY(1, 1) PRIMARY KEY`
- `title VARCHAR(200) NOT NULL`
- `xml_payload XML NULL` — native SQL Server `XML` (`java.sql.Types.SQLXML`)
- `json_payload JSON NULL` — native SQL Server 2025 `JSON` (`microsoft.sql.Types.JSON`, TDS `0xF4`) on SQL Server 2025 / Azure SQL Database; automatically falls back to `NVARCHAR(MAX)` on SQL Server 2022 and earlier.

The REST API listens on port `8080` (pass `--server.port=8081` if running alongside `spring-reactive-xml-json-sql-server`) and exposes the exact same endpoints and semantics:

- Typed parameter binding with `SQLXML` / `Types.SQLXML` and `microsoft.sql.Types.JSON` (including typed `NULL`s, with `NVARCHAR` fallback on SQL Server 2022 and earlier).
- Column metadata inspection (`ResultSetMetaData.getColumnTypeName(...)` returning `"xml"` and `"json"`).
- End-to-end streaming XML and JSON download/upload (`GET`/`PUT /documents/{id}/xml` and `/json`) straight between the HTTP servlet stream and SQL Server TDS PLP chunks without buffering full documents.
- Column-order streaming LOB draining (`xml_payload` then `json_payload`) under `responseBuffering=adaptive`.
- Server-side SQL Server XQuery (`xml_payload.value(...)`) and `JSON_VALUE(json_payload, :path)`.
- Native SQL Server validation of malformed XML and JSON mapped to HTTP `400 Bad Request`.
- Pool sizing (`minimum-idle=0`, `maximum-pool-size=32`) and full-session TLS (`encrypt=true`) matched to `spring-reactive-xml-json-sql-server`, with `/diagnostics/db` and `/diagnostics/pool` also reporting `"encrypt": true` and `"virtualThread": true`.

## Prerequisites

- Java 21
- Docker Desktop (for `mvnw spring-boot:test-run` and `mvnw verify -Pit`, which start `mcr.microsoft.com/mssql/server:2025-latest` via Testcontainers) or an existing SQL Server 2025 (or 2022) instance for `mvnw spring-boot:run`

## Run with Docker (zero setup — recommended)

With Docker Desktop running, start the application backed by an automatic SQL Server 2025 Testcontainer:

```text
mvnw spring-boot:test-run
```

On Windows:

```text
mvnw.cmd spring-boot:test-run
```

Or run `TestSpringVirtualXmlJsonSqlServerApplication` directly from IntelliJ. Stopping the process (`Ctrl+C` or Stop in IntelliJ) automatically stops and removes the Docker container.

## Build & integration tests

`mvnw package` (and `mvnw test`) compiles and packages the application **without** starting Docker or requiring a running SQL Server:

```text
mvnw.cmd package
```

To run the SQL Server 2025 Testcontainers integration suite (`SpringVirtualXmlJsonSqlServerIT`) with Docker Desktop running:

```text
mvnw.cmd verify -Pit
```

## Run against a standalone SQL Server

The local `application.properties` demo login matches `spring-reactive-xml-json-sql-server`:

| | |
| --- | --- |
| Database | `demoxmljson` |
| Login | `demoxmljsonuser` |
| Password | `demoxmljsonpassword` |

Run `sql/create-database.sql` once against your SQL Server instance (override `spring.datasource.url` if pointing to a remote laptop):

```text
sqlcmd -S localhost,1433 -U sa -P "<YourStrongPassword>" -C -b -i sql/create-database.sql
```

Then start the application (or run the packaged JAR directly for cleaner benchmark runs):

```text
mvnw.cmd spring-boot:run
```

Shared runtime overrides work identically on both the reactive and virtual-thread JARs:

```text
java -Xms1g -Xmx1g -jar target/spring-virtual-xml-json-sql-server-0.0.1-SNAPSHOT.jar ^
  --app.db.host=localhost --app.db.encrypt=true --app.pool.min-idle=8 --app.pool.max-size=32
```

To inspect Java 21 virtual-thread carrier pinning during diagnostic runs (avoid during timed throughput runs):

```text
mvnw.cmd spring-boot:run -Ptrace-pinning
# or on the JAR directly:
java -Djdk.tracePinnedThreads=short -jar target/spring-virtual-xml-json-sql-server-0.0.1-SNAPSHOT.jar
```

To capture a JFR profile (including `jdk.VirtualThreadPinned`, GC, and allocation events):

```text
java -Xms1g -Xmx1g -XX:StartFlightRecording=filename=virtual.jfr,settings=profile ^
  -jar target/spring-virtual-xml-json-sql-server-0.0.1-SNAPSHOT.jar
```

Or run on port `8081` alongside the reactive app (or pass `--spring.threads.virtual.enabled=false` for a platform-thread baseline):

```text
mvnw.cmd spring-boot:run -Dspring-boot.run.arguments="--server.port=8081"
```

### Try the endpoints

#### Windows PowerShell

Use `curl.exe` (since `curl` is an alias for `Invoke-WebRequest` in Windows PowerShell) and pipe single-quoted request bodies via `--data-binary "@-"` so PowerShell 5.1 does not strip quotes:

```powershell
# Create a document with both XML and JSON payloads
'{"title":"Catalog","xmlPayload":"<catalog><book id=\"1\"><title>TDS</title></book></catalog>","jsonPayload":"{\"author\":\"Karl\",\"year\":2026}"}' |
  curl.exe -i -X POST http://localhost:8080/documents -H "Content-Type: application/json" --data-binary "@-"

# List summaries (without pulling full LOBs)
curl.exe http://localhost:8080/documents

# Read full document + JDBC column types (xml / json)
curl.exe http://localhost:8080/documents/1

# Stream raw XML and raw JSON directly from SQL Server
curl.exe http://localhost:8080/documents/1/xml
curl.exe http://localhost:8080/documents/1/json

# Stream raw XML and raw JSON uploads directly into SQL Server
'<catalog><book id="2"><title>Streamed</title></book></catalog>' |
  curl.exe -i -X PUT http://localhost:8080/documents/1/xml -H "Content-Type: application/xml" --data-binary "@-"
'{"author":"Karl","streamed":true}' |
  curl.exe -i -X PUT http://localhost:8080/documents/1/json -H "Content-Type: application/json" --data-binary "@-"

# Server-side SQL Server XQuery and JSON_VALUE
curl.exe http://localhost:8080/documents/1/xml/info
curl.exe 'http://localhost:8080/documents/1/json/value?path=$.author'

# Delete
curl.exe -i -X DELETE http://localhost:8080/documents/1

# Diagnostics & health (confirms virtualThread=true and HikariCP pool state)
curl.exe http://localhost:8080/diagnostics/db
curl.exe http://localhost:8080/diagnostics/pool
curl.exe http://localhost:8080/actuator/health
```

#### Git Bash / Linux / macOS

```bash
# Create a document with both XML and JSON payloads
curl -i -X POST http://localhost:8080/documents \
  -H 'Content-Type: application/json' \
  -d '{"title":"Catalog","xmlPayload":"<catalog><book id=\"1\"><title>TDS</title></book></catalog>","jsonPayload":"{\"author\":\"Karl\",\"year\":2026}"}'

# List summaries (without pulling full LOBs)
curl http://localhost:8080/documents

# Read full document + JDBC column types (xml / json)
curl http://localhost:8080/documents/1

# Stream raw XML and raw JSON directly from SQL Server
curl http://localhost:8080/documents/1/xml
curl http://localhost:8080/documents/1/json

# Stream raw XML and raw JSON uploads directly into SQL Server
curl -i -X PUT http://localhost:8080/documents/1/xml \
  -H 'Content-Type: application/xml' \
  -d '<catalog><book id="2"><title>Streamed</title></book></catalog>'
curl -i -X PUT http://localhost:8080/documents/1/json \
  -H 'Content-Type: application/json' \
  -d '{"author":"Karl","streamed":true}'

# Server-side SQL Server XQuery and JSON_VALUE
curl http://localhost:8080/documents/1/xml/info
curl 'http://localhost:8080/documents/1/json/value?path=$.author'

# Delete
curl -i -X DELETE http://localhost:8080/documents/1

# Diagnostics & health (confirms virtualThread=true and HikariCP pool state)
curl http://localhost:8080/diagnostics/db
curl http://localhost:8080/diagnostics/pool
curl http://localhost:8080/actuator/health
```

## Key differences from `spring-reactive-xml-json-sql-server`

| Aspect | Reactive (`spring-reactive-xml-json-sql-server`) | Virtual Threads (`spring-virtual-xml-json-sql-server`) |
| --- | --- | --- |
| Java version | Java 21 | Java 21 (`spring.threads.virtual.enabled=true`) |
| Web server | Spring WebFlux (Netty event loop) | Spring MVC (Tomcat virtual-thread-per-request) |
| DB client / driver | R2DBC `DatabaseClient` + `r2dbc-mssql` (`encrypt=true`, `materializeLobs=false`) | JDBC `JdbcClient` / `DataSource` + `mssql-jdbc` (`encrypt=true`, `responseBuffering=adaptive`) |
| Connection pool | `r2dbc-pool` (`0`..`32`) | HikariCP (`0`..`32`) |
| Streaming download | `Flux<DataBuffer>` from R2DBC `Clob.stream()` | `Reader.transferTo(OutputStreamWriter)` to `HttpServletResponse` on virtual thread |
| Streaming upload | `Flux<DataBuffer>` -> `Clob.from(...)` (`MssqlType.XML`/`JSON`) | `InputStreamReader` (strict UTF-8) -> `PreparedStatement.setNCharacterStream(...)` |
