package neqsim.mcp.runners;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.UUID;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Operator-enabled, append-only project definitions for a single server. Uses the bundled H2 driver, a private database
 * and the same caller scope as the working registry. Never opens caller paths, resolves assets, deserializes Java
 * objects or runs a simulation.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ModelProjectStore {
  /** Server-only absolute directory. No default disk writes. */
  private static final String DIRECTORY = "neqsim.mcp.projectDirectory";

  /** Versioned schema. The primary key also protects against competing revision inserts. */
  private static final String SCHEMA = "CREATE TABLE IF NOT EXISTS model_revision_v1 ("
      + "scope_id VARCHAR(64) NOT NULL, project_id VARCHAR(36) NOT NULL, rev INTEGER NOT NULL,"
      + "model_name VARCHAR(128) NOT NULL, model_version VARCHAR(128) NOT NULL,"
      + "sha256 VARCHAR(64) NOT NULL, definition VARBINARY(4194304) NOT NULL,"
      + "PRIMARY KEY(scope_id,project_id,rev))";

  /** No instances. */
  private ModelProjectStore() {
  }

  /**
   * Serializes local store operations, including the capacity check and insert. Each append is one auto-committed
   * insert. Working models may continue to run while their immutable snapshots are saved.
   *
   * @param input client command
   * @param action project operation
   * @param definition pinned JSON for a save
   * @param name working model name for a save
   * @param version working version label for a save
   * @return MCP registry response
   */
  static synchronized String execute(JsonObject input, String action, String definition, String name, String version) {
    String directory = System.getProperty(DIRECTORY, "");
    if (directory.trim().isEmpty() || (!McpRequestContext.current().isAuthenticated()
        && !Boolean.getBoolean("neqsim.mcp.allowAnonymousProjects"))) {
      return ModelRegistry.errorJson("PROJECTS_DISABLED", "Project storage unavailable for this caller",
          "Use export and import or ask the server operator to configure project storage");
    }
    if (!valid(input, action)) {
      return ModelRegistry.errorJson("INVALID_PROJECT", "Invalid project command",
          "Use listProjects for projectId and projectRevision. Save requires modelId and baseRevision.");
    }
    String scope = ModelRegistry.currentScope();
    try (Connection connection = connect(directory); Statement setup = connection.createStatement()) {
      setup.execute(SCHEMA);
      if ("listProjects".equals(action)) {
        return list(connection, scope);
      }
      String project = input.has("projectId") ? input.get("projectId").getAsString() : UUID.randomUUID().toString();
      int revision = ModelRegistry.pageNumber(input, "projectRevision", 0);
      if ("openProject".equals(action)) {
        return open(connection, scope, project, revision);
      }
      return save(connection, scope, project, revision, definition, name, version);
    } catch (IOException | SQLException | IllegalArgumentException | SecurityException e) {
      return ModelRegistry.errorJson("PROJECT_STORE_ERROR", "Project store unavailable",
          "Check the server's private storage directory and database access");
    }
  }

  /**
   * Checks action-specific fields. The client never supplies the database location or identity.
   *
   * @param input command
   * @param action operation
   * @return true only for the exact required fields
   */
  private static boolean valid(JsonObject input, String action) {
    if ("listProjects".equals(action)) {
      return input.size() == 1;
    }
    boolean save = "saveProject".equals(action);
    if (save && (!input.has("modelId") || !input.has("baseRevision") || !input.get("modelId").isJsonPrimitive()
        || !input.getAsJsonPrimitive("modelId").isString())) {
      return false;
    }
    if (save && input.size() == 3) {
      return true;
    }
    return input.size() == (save ? 5 : 3) && input.has("projectId") && input.get("projectId").isJsonPrimitive()
        && input.getAsJsonPrimitive("projectId").isString()
        && input.get("projectId").getAsString().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        && ModelRegistry.pageNumber(input, "projectRevision", -1) > 0;
  }

  /**
   * Uses only an existing, operator-owned directory and a fixed database basename.
   *
   * @param directory configured private directory
   * @return connection to the embedded project database
   * @throws IOException if the directory is unsafe
   * @throws SQLException if the database cannot be opened
   */
  private static Connection connect(String directory) throws IOException, SQLException {
    Path root = Paths.get(directory);
    if (!root.isAbsolute() || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("Expected an absolute project directory");
    }
    Path real = root.toRealPath();
    if (real.toString().contains(";") || Files.isSymbolicLink(real.resolve("models.mv.db"))) {
      throw new IOException("Invalid project directory");
    }
    return DriverManager.getConnection("jdbc:h2:file:" + real.resolve("models") + ";TRACE_LEVEL_FILE=0");
  }

  /**
   * Appends a new immutable revision, checking both ownership and the previous durable revision.
   *
   * @param connection private store
   * @param scope principal digest
   * @param project server-issued project ID
   * @param previous expected head, zero for create
   * @param definition exact JSON
   * @param name label
   * @param version version label
   * @return receipt without definition text
   * @throws SQLException on database failure
   */
  private static String save(Connection connection, String scope, String project, int previous, String definition,
      String name, String version) throws SQLException {
    if (previous > 0) {
      try (PreparedStatement check = connection
          .prepareStatement("SELECT MAX(rev) FROM model_revision_v1 WHERE scope_id=? AND project_id=?")) {
        check.setString(1, scope);
        check.setString(2, project);
        try (ResultSet rows = check.executeQuery()) {
          rows.next();
          int latest = rows.getInt(1);
          if (latest == 0) {
            return unknown();
          }
          if (previous != latest) {
            return ModelRegistry.errorJson("PROJECT_CONFLICT", "Project revision changed",
                "Use listProjects and inspect the new revision before appending");
          }
        }
      }
    }
    if (definition.length() > 4194304 || name.length() > 128 || version.length() > 128) {
      return limit();
    }
    byte[] bytes = definition.getBytes(StandardCharsets.UTF_8);
    if (bytes.length > 4194304 || !capacity(connection, scope, bytes.length, previous == 0)) {
      return limit();
    }
    if (hasExternalDeck(definition)) {
      return external();
    }
    String digest = ModelRegistry.contentHash(definition);
    try (PreparedStatement insert = connection.prepareStatement(
        "INSERT INTO model_revision_v1 (scope_id,project_id,rev,model_name,model_version,sha256,definition)"
            + " VALUES (?,?,?,?,?,?,?)")) {
      insert.setString(1, scope);
      insert.setString(2, project);
      insert.setInt(3, previous + 1);
      insert.setString(4, name);
      insert.setString(5, version);
      insert.setString(6, digest);
      insert.setBytes(7, bytes);
      insert.executeUpdate();
    }
    return ModelRegistry.envelope("saveProject", metadata(project, previous + 1, name, version, digest),
        "Saved an immutable definition without results or restart state.");
  }

  /**
   * Checks aggregate logical quotas before insertion, under the store monitor.
   *
   * @param connection private store
   * @param scope principal digest
   * @param bytes size of the candidate revision
   * @param create whether a new project is being created
   * @return true if both owner and server have capacity
   * @throws SQLException on database failure
   */
  private static boolean capacity(Connection connection, String scope, int bytes, boolean create) throws SQLException {
    try (PreparedStatement query = connection
        .prepareStatement("SELECT scope_id, COUNT(*), COUNT(DISTINCT project_id), SUM(OCTET_LENGTH(definition))"
            + " FROM model_revision_v1 GROUP BY scope_id");
        ResultSet rows = query.executeQuery()) {
      long total = bytes;
      int revisions = 0;
      while (rows.next()) {
        revisions += rows.getInt(2);
        total += rows.getLong(4);
        if (scope.equals(rows.getString(1)) && (rows.getInt(2) >= 128 || (create && rows.getInt(3) >= 32)
            || rows.getLong(4) + bytes > 32L * 1024 * 1024)) {
          return false;
        }
      }
      return revisions < 1024 && total <= 256L * 1024 * 1024;
    }
  }

  /**
   * Lists only the latest revision metadata for the caller.
   *
   * @param connection private store
   * @param scope principal digest
   * @return metadata in project ID order
   * @throws SQLException on database failure
   */
  private static String list(Connection connection, String scope) throws SQLException {
    JsonArray items = new JsonArray();
    try (PreparedStatement query = connection.prepareStatement(
        "SELECT project_id,rev,model_name,model_version,sha256 FROM model_revision_v1 a WHERE scope_id=?"
            + " AND rev=(SELECT MAX(b.rev) FROM model_revision_v1 b WHERE b.project_id=a.project_id"
            + " AND b.scope_id=a.scope_id) ORDER BY project_id")) {
      query.setString(1, scope);
      try (ResultSet rows = query.executeQuery()) {
        while (rows.next()) {
          items.add(
              metadata(rows.getString(1), rows.getInt(2), rows.getString(3), rows.getString(4), rows.getString(5)));
        }
      }
    }
    JsonObject result = new JsonObject();
    result.addProperty("count", items.size());
    result.add("projects", items);
    return ModelRegistry.envelope("listProjects", result, "Latest saved revisions");
  }

  /**
   * Checks exact bytes and asset requirements before issuing a new working handle.
   *
   * @param connection private store
   * @param scope principal digest
   * @param project project ID
   * @param revision exact saved revision
   * @return new working handle or an opaque error
   * @throws SQLException on database failure
   */
  private static String open(Connection connection, String scope, String project, int revision) throws SQLException {
    try (PreparedStatement query = connection
        .prepareStatement("SELECT model_name,model_version,sha256,definition FROM model_revision_v1"
            + " WHERE scope_id=? AND project_id=? AND rev=?")) {
      query.setString(1, scope);
      query.setString(2, project);
      query.setInt(3, revision);
      try (ResultSet rows = query.executeQuery()) {
        if (!rows.next()) {
          return unknown();
        }
        byte[] bytes = rows.getBytes(4);
        String definition = new String(bytes, StandardCharsets.UTF_8);
        String digest = rows.getString(3);
        if (!Arrays.equals(bytes, definition.getBytes(StandardCharsets.UTF_8))
            || !ModelRegistry.contentHash(definition).equals(digest)) {
          return ModelRegistry.errorJson("PROJECT_CORRUPT", "Stored definition failed its checksum",
              "Restore the project database from a trusted backup");
        }
        if (hasExternalDeck(definition)) {
          return external();
        }
        return ModelRegistry.openDefinition(definition,
            metadata(project, revision, rows.getString(1), rows.getString(2), digest));
      }
    }
  }

  /**
   * Rejects external references even inside named fluids and multi-area definitions.
   *
   * @param definition registered process JSON
   * @return true if replay would require a host deck
   */
  private static boolean hasExternalDeck(String definition) {
    ArrayDeque<JsonElement> pending = new ArrayDeque<JsonElement>();
    pending.push(JsonParser.parseString(definition));
    while (!pending.isEmpty()) {
      JsonElement item = pending.pop();
      if (item.isJsonObject()) {
        JsonObject object = item.getAsJsonObject();
        if (object.has("e300FilePath")) {
          return true;
        }
        for (String key : object.keySet()) {
          pending.push(object.get(key));
        }
      } else if (item.isJsonArray()) {
        for (JsonElement child : item.getAsJsonArray()) {
          pending.push(child);
        }
      }
    }
    return false;
  }

  /**
   * Builds public metadata without exposing the storage location or scope digest.
   *
   * @param id project identifier
   * @param revision durable revision
   * @param name model label
   * @param version version label
   * @param digest checksum of the stored UTF-8 text
   * @return metadata
   */
  private static JsonObject metadata(String id, int revision, String name, String version, String digest) {
    JsonObject result = new JsonObject();
    result.addProperty("projectId", id);
    result.addProperty("projectRevision", revision);
    result.addProperty("name", name);
    result.addProperty("version", version);
    result.addProperty("definitionSha256", digest);
    return result;
  }

  /**
   * Reports a missing, foreign or unavailable revision uniformly.
   *
   * @return error envelope
   */
  private static String unknown() {
    return ModelRegistry.errorJson("UNKNOWN_PROJECT", "No such project revision for this caller", "Use listProjects");
  }

  /**
   * Reports a storage or metadata limit.
   *
   * @return error envelope
   */
  private static String limit() {
    return ModelRegistry.errorJson("PROJECT_LIMIT", "Project size, label or storage quota exceeded",
        "Export the definition and check the documented limits");
  }

  /**
   * Refuses unresolved assets without touching the referenced file.
   *
   * @return error envelope
   */
  private static String external() {
    return ModelRegistry.errorJson("EXTERNAL_ASSET_REQUIRED", "E300 file references require a portable case",
        "Transfer the deck explicitly with the portable E300 case workflow");
  }
}
