package neqsim.thermodynamicoperations.propertygenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Check the exported OpenFOAM matrices against separate SRK calculations using the public phase API.
 *
 * @author NeqSim
 * @version 1.0
 */
class OpenFoamPropertyTableTest {
  private final OpenFoamPropertyTable grid = new OpenFoamPropertyTable(2.8e6, 3.2e6, 3, 300, 320, 5);

  /**
   * Test asymmetric dimensions, pressure order, units, interpolation errors and input preservation.
   *
   * @param dir output directory
   * @throws IOException on file error
   */
  @Test
  void singleGas(@TempDir Path dir) throws IOException {
    SystemInterface gas = new SystemSrkEos(310, 30);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    Map<String, Double> errors = grid.writeSingle(gas, dir);
    assertEquals(310, gas.getTemperature(), 1e-10);
    assertEquals(30, gas.getPressure(), 1e-10);
    assertTrue(errors.get("rho") > 0 && errors.get("rho") < 0.001);
    assertTrue(errors.get("hs") < 10);
    String text = Files.readString(dir.resolve("physicalProperties"));
    assertTrue(text.contains("object physicalProperties;"));
    assertTrue(text.contains("thermo hTabulated;"));
    assertTrue(text.contains("equationOfState rhoTabulated;"));
    assertTrue(text.contains("transport tabulated;"));
    assertTrue(text.contains("energy sensibleEnthalpy;"));
    gas.setTemperature(315);
    gas.setPressure(28);
    new ThermodynamicOperations(gas).TPflash();
    gas.init(3);
    gas.initPhysicalProperties();
    checkNode(text, gas.getPhase(0), 0, 3);
    assertThrows(FileAlreadyExistsException.class, () -> grid.writeSingle(gas, dir));
    assertEquals(text, Files.readString(dir.resolve("physicalProperties")));
    grid.writePhase(gas, dir, "fuelGas");
    assertTrue(
        Files.readString(dir.resolve("physicalProperties.fuelGas")).contains("object physicalProperties.fuelGas;"));
  }

  /**
   * Compare gas, oil and aqueous reference nodes with an independent flash before extraction or root forcing.
   *
   * @param dir output directory
   * @throws IOException on file error
   */
  @Test
  void threePhases(@TempDir Path dir) throws IOException {
    SystemInterface feed = new SystemSrkEos(310, 30);
    feed.addComponent("methane", 0.65);
    feed.addComponent("n-decane", 0.25);
    feed.addComponent("water", 0.10);
    feed.setMixingRule("classic");
    feed.setMultiPhaseCheck(true);
    Map<String, Map<String, Double>> errors = grid.writeFrozenPhases(feed, dir);
    assertEquals(Set.of("gas", "oil", "aqueous"), errors.keySet());
    assertFalse(feed.isForcePhaseTypes());
    new ThermodynamicOperations(feed).TPflash();
    feed.init(3);
    feed.initPhysicalProperties();
    assertEquals(3, feed.getNumberOfPhases());
    for (int i = 0; i < 3; i++) {
      PhaseInterface phase = feed.getPhase(i);
      String object = "physicalProperties." + phase.getType().getDesc();
      String text = Files.readString(dir.resolve(object));
      assertTrue(text.contains("object " + object + ";"));
      checkNode(text, phase, 1, 2);
    }
  }

  /**
   * A gas-oil split should never be silently exported as a bulk single phase.
   *
   * @param dir output directory
   * @throws IOException on write error
   */
  @Test
  void rejectSplitAndAcceptSeparatePhases(@TempDir Path dir) throws IOException {
    SystemInterface feed = new SystemSrkEos(310, 30);
    feed.addComponent("methane", 0.7);
    feed.addComponent("n-decane", 0.3);
    feed.setMixingRule("classic");
    assertThrows(IllegalArgumentException.class, () -> grid.writeSingle(feed, dir));
    assertFalse(Files.exists(dir.resolve("physicalProperties")));
    assertEquals(Set.of("gas", "oil"), grid.writeFrozenPhases(feed, dir).keySet());
    assertThrows(IllegalArgumentException.class, () -> grid.writePhase(feed, dir, "../outside"));
  }

  /** UniformTable2 requires finite increasing bounds and at least two points along each dimension. */
  @Test
  void invalidGrid() {
    assertThrows(IllegalArgumentException.class, () -> new OpenFoamPropertyTable(1e5, 2e5, 1, 300, 310, 2));
    assertThrows(IllegalArgumentException.class, () -> new OpenFoamPropertyTable(1e5, 2e5, 2, 300, 300, 3));
    assertThrows(IllegalArgumentException.class, () -> new OpenFoamPropertyTable(1e5, Double.NaN, 2, 300, 310, 3));
  }

  /**
   * Read the emitted pressure-major matrix without using the writer. Compare mass-specific quantities and SI transport.
   *
   * @param text ASCII dictionary
   * @param phase direct reference state
   * @param row pressure index
   * @param column temperature index
   */
  private static void checkNode(String text, PhaseInterface phase, int row, int column) {
    Matcher mass = Pattern.compile("molWeight ([^;]+);").matcher(text);
    assertTrue(mass.find());
    assertEquals(phase.getMolarMass() * 1000, Double.parseDouble(mass.group(1)), 1e-8);
    double kg = phase.getNumberOfMolesInPhase() * phase.getMolarMass();
    Map<String, Double> expected = Map.of("rho", phase.getDensity("kg/m3"), "hs", phase.getEnthalpy() / kg, "Cp",
        phase.getCp() / kg, "Cv", phase.getCv() / kg, "mu", phase.getViscosity(), "kappa",
        phase.getThermalConductivity());
    expected.forEach((key, reference) -> {
      int start = text.indexOf(key + "\n");
      assertTrue(start >= 0, key);
      String block = text.substring(start, text.indexOf('}', start));
      assertTrue(block.contains("low (2800000.0 300.0);"));
      assertTrue(block.contains("high (3200000.0 320.0);"));
      assertTrue(block.contains("values 3 5"));
      Matcher rows = Pattern.compile("\\(([^()]+)\\)").matcher(block.substring(block.indexOf("values")));
      for (int i = 0; i < 3; i++) {
        assertTrue(rows.find());
        String[] values = rows.group(1).trim().split("\\s+");
        assertEquals(5, values.length);
        if (i == row) {
          assertEquals(reference, Double.parseDouble(values[column]), 1e-6 * Math.abs(reference), key);
        }
      }
      assertFalse(rows.find());
    });
  }
}
