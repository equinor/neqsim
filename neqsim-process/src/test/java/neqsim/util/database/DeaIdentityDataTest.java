package neqsim.util.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Neutral DEA identity must agree across supported database modes.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class DeaIdentityDataTest {
  /**
   * Both database modes and the raw extended table must supply consistent DEA species identities and masses.
   *
   * @throws Exception if the bundled database cannot be queried
   */
  @Test
  void identityAndMassConversionAreConsistent() throws Exception {
    try {
      for (boolean extended : new boolean[] {false, true}) {
        NeqSimDataBase.useExtendedComponentDatabase(extended);
        assertSpeciesIdentity("DEA", "111-42-2", "C4H11NO2", 105.1356);
        assertSpeciesIdentity("DEA+", "0-0-0-0", "C4H12NO2", 106.145);
        assertSpeciesIdentity("DEACOO-", "0-0-0-0", "C5H10NO4", 148.138);
        assertSpeciesIdentity("MDEA+", "0-0-0-0", "C5H14NO2", 120.172);
        SystemSrkEos fluid = new SystemSrkEos(298.15, 1.01325);
        fluid.addComponent("DEA", 2.0);
        fluid.init(0);
        assertEquals(0.1051356, fluid.getComponent("DEA").getMolarMass(), 1.0e-10);
        assertEquals(0.2102712, fluid.getMass("kg"), 1.0e-10);
      }
      NeqSimDataBase.updateTable("COMP", "data/COMP_EXT.csv.gz");
      assertSpeciesIdentity("DEA", "111-42-2", "C4H11NO2", 105.1356);
      assertSpeciesIdentity("DEA+", "0-0-0-0", "C4H12NO2", 106.145);
      assertSpeciesIdentity("DEACOO-", "0-0-0-0", "C5H10NO4", 148.138);
      assertSpeciesIdentity("MDEA+", "0-0-0-0", "C5H14NO2", 120.172);
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }

  /**
   * Verify the registered identity fields and molar mass for one component row.
   *
   * @param name component name
   * @param cas expected CAS number
   * @param formula expected molecular formula
   * @param molarMass expected molar mass in g/mol
   * @throws Exception if the component database cannot be queried
   */
  private static void assertSpeciesIdentity(String name, String cas, String formula, double molarMass)
      throws Exception {
    try (NeqSimDataBase database = new NeqSimDataBase();
        ResultSet row = database.getResultSet("SELECT * FROM comp WHERE name='" + name + "'")) {
      assertTrue(row.next(), "Missing component row for " + name);
      assertEquals(cas, row.getString("CASnumber"), name);
      assertEquals(formula, row.getString("FORMULA"), name);
      assertEquals(molarMass, row.getDouble("MOLARMASS"), 1.0e-8, name);
      if ("DEA".equals(name) && hasColumn(row.getMetaData(), "InChIKey")) {
        assertEquals("ZBCBWPMODOFKDW-UHFFFAOYSA-N", row.getString("InChIKey"));
      }
    }
  }

  /**
   * Check whether a result set contains a column, including optional extended-database metadata.
   *
   * @param metadata result-set metadata
   * @param column column label to find
   * @return true if the column is present
   * @throws SQLException if metadata cannot be read
   */
  private static boolean hasColumn(ResultSetMetaData metadata, String column) throws SQLException {
    for (int i = 1; i <= metadata.getColumnCount(); i++) {
      if (column.equalsIgnoreCase(metadata.getColumnLabel(i))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Correcting a molecular identity must refresh its Henry source disposition without admitting unqualified data.
   *
   * @throws Exception if the bundled manifest cannot be read
   */
  @Test
  void henryDispositionUsesTheCorrectedIdentity() throws Exception {
    JsonObject source;
    try (InputStreamReader reader = new InputStreamReader(
        getClass().getResourceAsStream("/data/HenryWaterCandidateDispositions.json"), StandardCharsets.UTF_8)) {
      source = JsonParser.parseReader(reader).getAsJsonObject();
    }
    JsonObject dea = null;
    for (JsonElement entry : source.getAsJsonArray("rows")) {
      JsonObject row = entry.getAsJsonObject();
      if ("DEA".equals(row.get("name").getAsString())) {
        dea = row;
      }
    }
    assertNotNull(dea, "An exact-CAS source record must not remain classified as unmatched");
    assertEquals("111-42-2", dea.get("cas").getAsString());
    assertEquals("M Q V", dea.get("source_types").getAsString());
    assertEquals("held_reactive_amine_joint_model_requalification", dea.get("coverage_status").getAsString());
    SystemSrkEos fluid = new SystemSrkEos(298.15, 1.01325);
    fluid.addComponent("DEA", 1.0);
    assertFalse(fluid.getComponent("DEA").hasHenryCorrelation(),
        "Source discovery must not silently activate an unqualified reactive-amine correlation");
  }
}
