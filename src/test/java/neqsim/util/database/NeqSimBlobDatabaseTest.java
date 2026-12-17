package neqsim.util.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Tests the blob database wrapper against an embedded H2 database.
 *
 * @author asmf
 * @version 1.0
 */
class NeqSimBlobDatabaseTest {
  /** Verifies H2 configuration, SQL execution, query, and temporary-table settings. */
  @Test
  void connectsAndExecutesAgainstConfiguredH2Database() throws Exception {
    String previousType = NeqSimBlobDatabase.getDataBaseType();
    String previousConnectionString = NeqSimBlobDatabase.getConnectionString();
    String connectionString = "jdbc:h2:mem:blob_" + UUID.randomUUID().toString().replace("-", "");
    NeqSimBlobDatabase.setDataBaseType("H2", connectionString);

    NeqSimBlobDatabase database = new NeqSimBlobDatabase();
    try (Connection connection = database.getConnection(); Statement statement = database.getStatement()) {
      assertTrue(connection.isValid(1));
      assertSame(connection, statement.getConnection());
      database.execute("CREATE TABLE blob_test (payload VARCHAR(20))");
      database.execute("INSERT INTO blob_test VALUES ('stored')");
      try (ResultSet result = database.getResultSet("SELECT payload FROM blob_test")) {
        assertTrue(result.next());
        assertEquals("stored", result.getString("payload"));
      }

      boolean previousTemporaryTableSetting = database.createTemporaryTables();
      try {
        database.setCreateTemporaryTables(!previousTemporaryTableSetting);
        assertEquals(!previousTemporaryTableSetting, database.createTemporaryTables());
      } finally {
        database.setCreateTemporaryTables(previousTemporaryTableSetting);
      }
    } finally {
      NeqSimBlobDatabase.setDataBaseType(previousType, previousConnectionString);
    }
  }
}
