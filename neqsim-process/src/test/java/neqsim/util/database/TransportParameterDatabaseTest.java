package neqsim.util.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Checks that no component has the dipole moment and hydrogen bonding factor of water as a placeholder.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TransportParameterDatabaseTest {
  /** Rows that are water, or salts that are only used in water. */
  private static final List<String> WATER_ROWS = Arrays.asList("water", "ice", "seawater", "NaCl", "CaCl2");

  /**
   * Restores the standard component table.
   */
  @AfterEach
  void restoreStandardDatabase() {
    NeqSimDataBase.useExtendedComponentDatabase(false);
  }

  /**
   * Reads one text column for all rows that match a condition.
   *
   * @param column column to read
   * @param condition SQL condition
   * @return values in table order
   * @throws Exception if the table cannot be read
   */
  private static List<String> read(String column, String condition) throws Exception {
    List<String> values = new ArrayList<>();
    try (NeqSimDataBase database = new NeqSimDataBase();
        ResultSet rows = database.getResultSet("SELECT " + column + " FROM COMP WHERE " + condition)) {
      while (rows.next()) {
        values.add(rows.getString(1));
      }
    }
    return values;
  }

  @Test
  void onlyWaterHasTheDipoleMomentOfWater() throws Exception {
    List<String> names = new ArrayList<>(read("NAME", "CAST(DIPOLEMOMENT AS DOUBLE)=1.8"));
    names.removeAll(WATER_ROWS);
    assertTrue(names.isEmpty(), "rows with the dipole moment of water: " + names);
  }

  @ParameterizedTest
  @CsvSource({"helium, 0.0", "neon, 0.0", "argon, 0.0", "para-hydrogen, 0.0", "ortho-hydrogen, 0.0", "3-M-C6, 0.0",
      "c-C7, 0.0", "p-Xylene, 0.0", "m-Xylene, 0.3", "o-Xylene, 0.63", "water, 1.8"})
  void componentHasItsOwnDipoleMoment(String name, double expected) throws Exception {
    assertEquals(expected, Double.parseDouble(read("DIPOLEMOMENT", "NAME='" + name + "'").get(0)), 1e-12);
  }

  @Test
  void extendedDatabaseHasNoCopiesOfWater() throws Exception {
    NeqSimDataBase.useExtendedComponentDatabase(true);
    List<String> names = new ArrayList<>(
        read("NAME", "CAST(DIPOLEMOMENT AS DOUBLE)=1.8 AND CAST(VISCFACT AS DOUBLE)=0.076"));
    names.removeAll(WATER_ROWS);
    assertTrue(names.isEmpty(), names.size() + " rows with the values of water");
    assertEquals(1.8, Double.parseDouble(read("DIPOLEMOMENT", "NAME='water'").get(0)), 1e-12);
    // Values that belong to the component itself are kept
    assertEquals(0.629564341476, Double.parseDouble(read("DIPOLEMOMENT", "NAME='o-xylene'").get(0)), 1e-12);
  }
}
