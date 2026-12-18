package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Measured methane I-H-V boundary and public API contracts.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class MethaneIceHydrateEquilibriumTest {
  /**
   * Creates a binary feed without initialising hydrate or phase options.
   *
   * @return example methane-water feed
   */
  private static SystemInterface fluid() {
    SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 9.71);
    fluid.addComponent("water", 55.5);
    fluid.addComponent("methane", 5.0);
    return fluid;
  }

  /**
   * Checks all ice rows of parameterfitting PR 20, including the two quality-C observations.
   *
   * @throws Exception on fixture read failure
   */
  @Test
  void measuredIceBoundary() throws Exception {
    SystemInterface fluid = fluid();
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    Set<Integer> ids = new HashSet<>();
    double absolute = 0;
    double signed = 0;
    int bCount = 0;
    int pressureCount = 0;
    double relative = 0;
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(
        Objects.requireNonNull(getClass().getResourceAsStream("methane-ice-hydrate.csv")), StandardCharsets.UTF_8))) {
      assertEquals("id,temperature_K,pressure_bar,reference,quality_flag", reader.readLine());
      String line;
      while ((line = reader.readLine()) != null) {
        String[] row = line.split(",");
        int id = Integer.parseInt(row[0]);
        double measured = Double.parseDouble(row[1]);
        double pressure = Double.parseDouble(row[2]);
        assertTrue(ids.add(id));
        boolean b = id >= 420 && id <= 436;
        assertTrue(b || id == 119 || id == 120);
        assertEquals(b ? "YasudaOhmura2008" : "Hachikubo2002", row[3]);
        assertEquals(b ? "B" : "C", row[4]);
        bCount += b ? 1 : 0;
        fluid.setTemperature(298.15);
        fluid.setPressure(pressure);
        double predicted = ops.calcIceHydrateFormationTemperature();
        double error = predicted - measured;
        assertEquals(measured, predicted, b ? 0.55 : 1.6, line);
        absolute += Math.abs(error);
        signed += error;
        fluid.setTemperature(predicted);
        assertEquals(pressure, ops.calcIceHydrateFormationPressure(), 1.e-7, line);
        fluid.setTemperature(measured);
        if (id == 436) {
          assertThrows(IllegalArgumentException.class, ops::calcIceHydrateFormationPressure);
        } else {
          relative += Math.abs(ops.calcIceHydrateFormationPressure() / pressure - 1);
          pressureCount++;
        }
      }
    }
    assertEquals(19, ids.size());
    assertEquals(17, bCount);
    assertEquals(18, pressureCount);
    assertTrue(relative / pressureCount < 0.015);
    assertTrue(absolute / 19 < 0.40, "AADT = " + absolute / 19);
    assertEquals(0, signed / 19, 0.12);
  }

  /** Checks monotonicity, numerical closure, and both endpoints. */
  @Test
  void continuousIncreasingBoundary() {
    double previous = 0;
    for (double t : new double[] {240.0, 244.0, 250.0, 260.0, 270.0, 272.849, 272.85}) {
      double p = MethaneIceHydrateEquilibrium.pressure(t);
      assertTrue(p > previous);
      assertEquals(t, MethaneIceHydrateEquilibrium.temperature(p), 1.e-7);
      assertEquals(0, MethaneIceHydrateEquilibrium.residual(t, p), 1.e-10);
      previous = p;
    }
    assertEquals(25.5, previous, 1.e-9);
  }

  /** Checks the documented facade example and verifies that it leaves the feed alone. */
  @Test
  void scalarQueriesLeaveFeedAlone() {
    SystemInterface fluid = fluid();
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    int phases = fluid.getNumberOfPhases();
    double boundary = ops.calcIceHydrateFormationTemperature();
    assertEquals(244.2, boundary, 0.55);
    assertEquals(298.15, fluid.getTemperature());
    fluid.setTemperature(boundary);
    fluid.setPressure(100);
    assertEquals(9.71, ops.calcIceHydrateFormationPressure(), 1.e-7);
    assertEquals(100.0, fluid.getPressure());
    assertEquals(boundary, fluid.getTemperature());
    assertEquals(60.5, fluid.getTotalNumberOfMoles());
    assertEquals(phases, fluid.getNumberOfPhases());
    assertFalse(fluid.getHydrateCheck());
  }

  /** Unsupported feeds and coordinates must not silently switch branches. */
  @Test
  void rejectsOutsideDomain() {
    for (double p : new double[] {Double.NaN, Double.POSITIVE_INFINITY, -1, 0, 2, 25.501}) {
      assertThrows(IllegalArgumentException.class, () -> MethaneIceHydrateEquilibrium.temperature(p));
    }
    for (double t : new double[] {Double.NaN, Double.NEGATIVE_INFINITY, 0, 239.99, 272.851}) {
      assertThrows(IllegalArgumentException.class, () -> MethaneIceHydrateEquilibrium.pressure(t));
    }
    for (String extra : new String[] {"ethane", "MEG", "methanol", "Na+"}) {
      SystemInterface fluid = fluid();
      fluid.addComponent(extra, 0.001);
      fluid.setTemperature(255);
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      assertThrows(IllegalArgumentException.class, ops::calcIceHydrateFormationTemperature);
      assertThrows(IllegalArgumentException.class, ops::calcIceHydrateFormationPressure);
    }
    SystemInterface dry = new SystemSrkCPAstatoil(260, 15);
    dry.addComponent("methane", 1);
    assertThrows(IllegalArgumentException.class, new ThermodynamicOperations(dry)::calcIceHydrateFormationTemperature);
  }

  /** Checks both in-domain points from Makogon and Sloan (1994), Table 1, DOI 10.1021/je00014a035. */
  @Test
  void independentMeasurements() {
    assertEquals(243.15, MethaneIceHydrateEquilibrium.temperature(9.550), 1.0);
    assertEquals(262.40, MethaneIceHydrateEquilibrium.temperature(17.98), 0.6);
  }
}
