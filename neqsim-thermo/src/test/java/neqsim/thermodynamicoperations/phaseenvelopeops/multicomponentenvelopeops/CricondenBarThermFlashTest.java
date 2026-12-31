package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for the direct cricondenbar (CricondenBarFlash) and cricondentherm (CricondenThermFlash) calculation
 * algorithms.
 *
 * <p>
 * These tests verify that the direct Newton refinement produces results consistent with the incremental tracking from
 * phase envelope tracing (which serves as ground truth).
 * </p>
 */
public class CricondenBarThermFlashTest {
  @Test
  void directExtremaWithoutTrace() {
    SystemInterface gas = new SystemSrkEos(300, 10);
    gas.addComponent("methane", 80);
    gas.addComponent("ethane", 10);
    gas.addComponent("propane", 5);
    gas.addComponent("n-butane", 3);
    gas.addComponent("n-pentane", 2);
    gas.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(gas);
    double[] point = {279, 107};
    ops.calcCricoP(point, true);
    assertEquals(112.35186, point[1], 1e-4);
    assertStationaryEquilibrium(gas, true);
    point = new double[] {310, 59};
    ops.calcCricoT(point, true);
    assertEquals(304.48010, point[0], 1e-4);
    assertStationaryEquilibrium(gas, false);
    assertThrows(IllegalArgumentException.class, () -> ops.calcCricoT(new double[] {Double.NaN, 60}, true));
    assertEquals(point[0], gas.getTemperature(), 1e-9);
  }

  /** The material balance derivative must retain the contribution of a small K at the dew end. */
  @Test
  void dewEndTraceComponentJacobian() {
    SystemInterface fluid = new SystemSrkEos(300.0, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.addComponent("n-decane", 1e-10);
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.setBeta(1.0 - 1e-10);
    double k = 1e-16;
    fluid.getPhase(0).getComponent(1).setK(k);
    fluid.getPhase(1).getComponent(1).setK(k);
    SysNewtonRhapsonPhaseEnvelope solver = new SysNewtonRhapsonPhaseEnvelope(fluid, 2, 2);
    solver.setJac();
    double denominator = (1.0 - fluid.getBeta()) + fluid.getBeta() * k;
    double expected = fluid.getComponent(1).getz() * k / (denominator * denominator);
    assertEquals(expected, solver.Jac[2][1], 1e-12 * expected);
  }

  /**
   * Test cricondenbar for a simple lean natural gas with SRK EOS. The envelope tracing should produce a cricondenbar
   * around 47 bar for this methane-dominated mixture.
   */
  @Test
  void testCricondenBarSimpleGas() {
    SystemInterface fluid = new SystemSrkEos(298.0, 50.0);
    fluid.addComponent("nitrogen", 0.01);
    fluid.addComponent("CO2", 0.01);
    fluid.addComponent("methane", 0.98);
    fluid.setMixingRule("classic");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.calcPTphaseEnvelope();

    double[] cricondenbar = ops.get("cricondenbar");
    assertNotNull(cricondenbar, "cricondenbar should not be null");
    assertTrue(cricondenbar[1] > 40.0,
        "Cricondenbar pressure should be > 40 bar for methane-dominated gas, got: " + cricondenbar[1]);
    assertTrue(cricondenbar[0] > 150.0, "Cricondenbar temperature should be > 150 K, got: " + cricondenbar[0]);
  }

  /**
   * Test cricondenbar and cricondentherm for a rich natural gas with SRK EOS. The mixture contains significant C2+
   * fractions, giving a well-defined phase envelope.
   */
  @Test
  void testCricondenBarThermRichGas() {
    SystemInterface fluid = new SystemSrkEos(273.15, 50.0);
    fluid.addComponent("nitrogen", 3.43);
    fluid.addComponent("CO2", 0.34);
    fluid.addComponent("methane", 62.51);
    fluid.addComponent("ethane", 15.65);
    fluid.addComponent("propane", 13.22);
    fluid.addComponent("i-butane", 1.61);
    fluid.addComponent("n-butane", 2.48);
    fluid.addComponent("i-pentane", 0.35);
    fluid.addComponent("n-pentane", 0.29);
    fluid.addComponent("n-hexane", 0.12);
    fluid.setMixingRule(2);
    fluid.init(0);

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.calcPTphaseEnvelope();

    double[] cricondenbar = ops.get("cricondenbar");
    double[] cricondentherm = ops.get("cricondentherm");

    assertNotNull(cricondenbar, "cricondenbar should not be null");
    assertNotNull(cricondentherm, "cricondentherm should not be null");

    // Rich gas cricondenbar should be > 80 bar
    assertTrue(cricondenbar[1] > 80.0, "Cricondenbar pressure should be > 80 bar, got: " + cricondenbar[1]);

    // Cricondentherm should be > 270 K (close to 0 C) for this composition
    assertTrue(cricondentherm[0] > 250.0, "Cricondentherm temperature should be > 250 K, got: " + cricondentherm[0]);

    // Cricondentherm temperature > cricondenbar temperature (therm is the max T)
    assertTrue(cricondentherm[0] >= cricondenbar[0],
        "Cricondentherm T (" + cricondentherm[0] + ") should be >= cricondenbar T (" + cricondenbar[0] + ")");

    // Cricondenbar pressure > cricondentherm pressure (bar is the max P)
    assertTrue(cricondenbar[1] >= cricondentherm[1],
        "Cricondenbar P (" + cricondenbar[1] + ") should be >= cricondentherm P (" + cricondentherm[1] + ")");
  }

  /**
   * Test cricondenbar refinement via calcCricoP. First compute the phase envelope to get estimates, then run the direct
   * cricondenbar flash and verify it refines to a similar or better result.
   */
  @Test
  void testCalcCricoPRefinement() {
    SystemInterface fluid = new SystemSrkEos(273.15, 50.0);
    fluid.addComponent("methane", 80.0);
    fluid.addComponent("ethane", 10.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("n-butane", 3.0);
    fluid.addComponent("n-pentane", 2.0);
    fluid.setMixingRule("classic");

    // First get envelope estimate
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.calcPTphaseEnvelope();

    double[] cricondenbar = ops.get("cricondenbar");
    double[] cricondenbarX = ops.get("cricondenbarX");
    double[] cricondenbarY = ops.get("cricondenbarY");

    assertNotNull(cricondenbar, "cricondenbar from envelope should not be null");
    double envelopeT = cricondenbar[0];
    double envelopeP = cricondenbar[1];
    assertTrue(envelopeP > 50.0, "Envelope cricondenbar should be > 50 bar, got: " + envelopeP);

    // Now refine with direct cricondenbar flash
    double[] cricoInput = new double[] {envelopeT, envelopeP, 0.0};
    ops.calcCricoP(cricoInput, cricondenbarX, cricondenbarY);

    assertTrue(cricoInput[1] >= envelopeP - 1e-8);
    assertEquals(112.35186, cricoInput[1], 1e-3);
    assertStationaryEquilibrium(fluid, true);
  }

  /**
   * Test cricondentherm refinement via calcCricoT. First compute the phase envelope to get estimates, then run the
   * direct cricondentherm flash and verify it refines to a similar or better result.
   */
  @Test
  void testCalcCricoTRefinement() {
    SystemInterface fluid = new SystemSrkEos(273.15, 50.0);
    fluid.addComponent("methane", 80.0);
    fluid.addComponent("ethane", 10.0);
    fluid.addComponent("propane", 5.0);
    fluid.addComponent("n-butane", 3.0);
    fluid.addComponent("n-pentane", 2.0);
    fluid.setMixingRule("classic");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.calcPTphaseEnvelope();

    double[] cricondentherm = ops.get("cricondentherm");
    double[] cricondenthermX = ops.get("cricondenthermX");
    double[] cricondenthermY = ops.get("cricondenthermY");

    assertNotNull(cricondentherm, "cricondentherm from envelope should not be null");
    double envelopeT = cricondentherm[0];
    double envelopeP = cricondentherm[1];
    assertTrue(envelopeT > 200.0, "Envelope cricondentherm T should be > 200 K, got: " + envelopeT);

    // Now refine with direct cricondentherm flash
    double[] cricoInput = new double[] {envelopeT, envelopeP, 0.0};
    ops.calcCricoT(cricoInput, cricondenthermX, cricondenthermY);

    assertTrue(cricoInput[0] >= envelopeT - 1e-8);
    assertEquals(304.48010, cricoInput[0], 1e-3);
    assertStationaryEquilibrium(fluid, false);
  }

  /** Check both ends of the PR tie line and require refinement to recover from a perturbed seed. */
  @Test
  void prBinaryAndTernaryExtrema() {
    for (boolean ternary : new boolean[] {false, true}) {
      SystemInterface fluid = new SystemPrEos(300, 1);
      fluid.addComponent("methane", ternary ? 0.4 : 0.5);
      fluid.addComponent("n-butane", ternary ? 0.3 : 0.5);
      if (ternary) {
        fluid.addComponent("n-heptane", 0.3);
      }
      fluid.setMixingRule("classic");
      ThermodynamicOperations trace = new ThermodynamicOperations(fluid.clone());
      trace.calcPTphaseEnvelope();
      for (boolean pressureMaximum : new boolean[] {true, false}) {
        String key = pressureMaximum ? "cricondenbar" : "cricondentherm";
        double[] estimate = trace.get(key);
        double[] point = {estimate[0] + 1.0, estimate[1] - 1.0};
        double[] x = trace.get(key + "X").clone();
        double[] y = trace.get(key + "Y").clone();
        ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
        if (pressureMaximum) {
          ops.calcCricoP(point, x, y);
          assertEquals(ternary ? 112.80258 : 109.96131, point[1], 1e-3);
          assertEquals(point[1], ops.calcCricondenBar(), 1e-5);
        } else {
          ops.calcCricoT(point, x, y);
          assertEquals(ternary ? 475.85747 : 384.13761, point[0], 1e-3);
        }
        assertStationaryEquilibrium(fluid, pressureMaximum);
        SystemInterface direct = fluid.clone();
        direct.setTemperature(300);
        direct.setPressure(1);
        ThermodynamicOperations local = new ThermodynamicOperations(direct);
        double[] seed = {estimate[0] + 5, estimate[1] - 5};
        if (pressureMaximum) {
          local.calcCricoP(seed, false);
        } else {
          local.calcCricoT(seed, true);
        }
        assertEquals(point[0], seed[0], 1e-4);
        assertEquals(point[1], seed[1], 1e-4);
        assertStationaryEquilibrium(direct, pressureMaximum);
      }
      double[] point = {350.0, 100.0};
      double[] same = fluid.getMolarComposition();
      assertThrows(IllegalArgumentException.class,
          () -> new ThermodynamicOperations(fluid).calcCricoP(point, same, same));
      assertEquals(350.0, point[0], 0.0);
      assertEquals(100.0, point[1], 0.0);
    }
  }

  /** A zero feed component can be omitted in the tracer arrays without shifting the nonzero tie line. */
  @Test
  void compactedSeedSurvivesBothTraceDirections() {
    SystemInterface fluid = new SystemSrkEos(300.0, 10.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("propane", 0.0);
    fluid.addComponent("n-butane", 0.2);
    fluid.setMixingRule("classic");
    for (boolean bubbleFirst : new boolean[] {false, true}) {
      ThermodynamicOperations trace = new ThermodynamicOperations(fluid.clone());
      trace.calcPTphaseEnvelope(bubbleFirst);
      double[] point = trace.get("cricondenbar");
      new ThermodynamicOperations(fluid).calcCricoP(point, trace.get("cricondenbarX"), trace.get("cricondenbarY"));
      assertEquals(141.17082, point[1], 1e-3);
      assertEquals(0.0, fluid.getPhase(0).getComponent("propane").getx(), 0.0);
      assertEquals(0.0, fluid.getPhase(1).getComponent("propane").getx(), 0.0);
      assertStationaryEquilibrium(fluid, true);
    }
  }

  /**
   * Check fugacity equality and the incipient-phase Gibbs-Duhem stationarity condition, independently of the
   * continuation Jacobian.
   *
   * @param fluid refined two-phase state
   * @param maxPressure true for zero pressure slope, false for zero temperature slope
   */
  private static void assertStationaryEquilibrium(SystemInterface fluid, boolean maxPressure) {
    int incipient = fluid.getBeta(0) < 0.5 ? 0 : 1;
    double slopeResidual = 0.0;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      if (fluid.getComponent(i).getz() == 0.0) {
        continue;
      }
      ComponentInterface bulk = fluid.getPhase(1 - incipient).getComponent(i);
      ComponentInterface trace = fluid.getPhase(incipient).getComponent(i);
      assertEquals(Math.log(bulk.getx()) + bulk.getLogFugacityCoefficient(),
          Math.log(trace.getx()) + trace.getLogFugacityCoefficient(), 1e-7);
      slopeResidual += trace.getx() * (maxPressure ? fluid.getTemperature() * (trace.getdfugdt() - bulk.getdfugdt())
          : fluid.getPressure() * (trace.getdfugdp() - bulk.getdfugdp()));
    }
    assertEquals(0.0, slopeResidual, 1e-6);
  }

  /**
   * Test with the NJA 24-component natural gas composition using UMRPRU EOS. This is the challenging case from the
   * integration tests with cricondenbar around 107-110 bar.
   */
  @Tag("slow")
  @Test
  void testCricondenBarNJAFluid() {
    SystemInterface fluid = new SystemUMRPRUMCEos(280.0, 10.0);
    fluid.addComponent("nitrogen", 0.006857943);
    fluid.addComponent("CO2", 0.016177945);
    fluid.addComponent("methane", 0.784699957);
    fluid.addComponent("ethane", 0.095835435);
    fluid.addComponent("propane", 0.058808079);
    fluid.addComponent("i-butane", 0.007946427);
    fluid.addComponent("n-butane", 0.018245426);
    fluid.addComponent("i-pentane", 0.003795847);
    fluid.addComponent("n-pentane", 0.003870575);
    fluid.addComponent("2-m-C5", 0.000556670);
    fluid.addComponent("3-m-C5", 0.000284215);
    fluid.addComponent("n-hexane", 0.000755472);
    fluid.addComponent("c-hexane", 0.000783208);
    fluid.addComponent("n-heptane", 0.000334932);
    fluid.addComponent("benzene", 0.000156906);
    fluid.addComponent("n-octane", 6.321321e-05);
    fluid.addComponent("c-C7", 2.968081e-04);
    fluid.addComponent("toluene", 7.374866e-05);
    fluid.addComponent("n-nonane", 1.558264e-05);
    fluid.addComponent("c-C8", 2.366789e-05);
    fluid.addComponent("m-Xylene", 2.170802e-05);
    fluid.addComponent("nC10", 1.768925e-05);
    fluid.addComponent("nC11", 9.800553e-08);
    fluid.addComponent("nC12", 4.900277e-07);
    fluid.setMixingRule("HV", "UNIFAC_UMRPRU");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.calcPTphaseEnvelope();

    double[] cricondenbar = ops.get("cricondenbar");
    double[] cricondentherm = ops.get("cricondentherm");

    assertNotNull(cricondenbar, "cricondenbar should not be null for NJA fluid");
    assertTrue(cricondenbar[1] > 100.0, "NJA fluid cricondenbar should be > 100 bar, got: " + cricondenbar[1]);

    assertNotNull(cricondentherm, "cricondentherm should not be null for NJA fluid");
    assertTrue(cricondentherm[0] > 250.0, "NJA fluid cricondentherm T should be > 250 K, got: " + cricondentherm[0]);
  }

  /**
   * Test that cricondenbar pressure is indeed the maximum dew-point pressure. Compare the cricondenbar value against
   * all dew-point pressures from the envelope.
   */
  @Test
  void testCricondenBarIsMaxDewPressure() {
    SystemInterface fluid = new SystemSrkEos(298.0, 50.0);
    fluid.addComponent("methane", 85.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 4.0);
    fluid.addComponent("i-butane", 1.5);
    fluid.addComponent("n-butane", 1.5);
    fluid.setMixingRule("classic");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.calcPTphaseEnvelope();

    double[] cricondenbar = ops.get("cricondenbar");
    double[] dewP = ops.get("dewP");
    double[] bubP = ops.get("bubP");

    assertNotNull(cricondenbar, "cricondenbar should not be null");
    assertNotNull(dewP, "dewP should not be null");

    // Find max of all dew-point pressures
    double maxDewP = Double.NEGATIVE_INFINITY;
    for (double p : dewP) {
      if (p > maxDewP) {
        maxDewP = p;
      }
    }

    // Also check bubble-point pressures if available
    double maxBubP = Double.NEGATIVE_INFINITY;
    if (bubP != null) {
      for (double p : bubP) {
        if (p > maxBubP) {
          maxBubP = p;
        }
      }
    }

    double maxEnvelopeP = Math.max(maxDewP, maxBubP);

    // Cricondenbar should be close to the maximum envelope pressure
    assertEquals(maxEnvelopeP, cricondenbar[1], maxEnvelopeP * 0.02,
        "Cricondenbar pressure should match max envelope pressure within 2%");
  }

  /**
   * Test that cricondentherm temperature is indeed the maximum dew-point temperature. Compare the cricondentherm value
   * against all dew-point temperatures from the envelope.
   */
  @Test
  void testCricondenThermIsMaxDewTemperature() {
    SystemInterface fluid = new SystemSrkEos(298.0, 50.0);
    fluid.addComponent("methane", 85.0);
    fluid.addComponent("ethane", 8.0);
    fluid.addComponent("propane", 4.0);
    fluid.addComponent("i-butane", 1.5);
    fluid.addComponent("n-butane", 1.5);
    fluid.setMixingRule("classic");

    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.calcPTphaseEnvelope();

    double[] cricondentherm = ops.get("cricondentherm");
    double[] dewT = ops.get("dewT");
    double[] bubT = ops.get("bubT");

    assertNotNull(cricondentherm, "cricondentherm should not be null");
    assertNotNull(dewT, "dewT should not be null");

    // Find max temperature across both branches
    double maxDewT = Double.NEGATIVE_INFINITY;
    for (double t : dewT) {
      if (t > maxDewT) {
        maxDewT = t;
      }
    }

    double maxBubT = Double.NEGATIVE_INFINITY;
    if (bubT != null) {
      for (double t : bubT) {
        if (t > maxBubT) {
          maxBubT = t;
        }
      }
    }

    double maxEnvelopeT = Math.max(maxDewT, maxBubT);

    // Cricondentherm should be close to the maximum envelope temperature
    assertEquals(maxEnvelopeT, cricondentherm[0], maxEnvelopeT * 0.02,
        "Cricondentherm temperature should match max envelope temperature within 2%");
  }
}
