package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.util.gerg.NeqSimGERG2008;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Pure-fluid pressure regressions from EvenSol/NeqSim-Colab issue 448. Rounded pressures are model regression values.
 * Check the two roots independently of those values.
 *
 * @author EvenSol
 * @version 1.0
 */
class ReferenceBubblePressureTest {
  /**
   * Check both sides of the propane pressure jump, a near-critical state and two other pure gases.
   *
   * @param component GERG component name
   * @param temperature temperature in K
   * @param expected pressure in bara
   * @throws Exception on flash failure
   */
  @ParameterizedTest
  @CsvSource({"propane,303.15,10.78163", "propane,308.15,12.16998", "propane,313.15,13.68486",
      "propane,323.15,17.12300", "propane,333.15,21.15750", "propane,369.46,42.19084", "methane,152.448,11.59894",
      "ethane,244.256,11.00053"})
  void gergPressure(String component, double temperature, double expected) throws Exception {
    for (double seed : new double[] {5.0, 20.0}) {
      SystemInterface fluid = new SystemGERG2008Eos(temperature, seed);
      fluid.addComponent(component, 2.5);
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      ops.bubblePointPressureFlash(false);
      checkRoots(fluid, expected, 1e-9);
      for (int i = 0; i < 2; i++) {
        // PressureGERG returns kPa. Check each density against the kernel pressure equation.
        assertEquals(fluid.getPressure(), new NeqSimGERG2008(fluid.getPhase(i)).getPressure() / 100.0, 1e-6);
      }
      assertEquals(2.5, fluid.getTotalNumberOfMoles(), 1e-12);
    }
  }

  /**
   * The Span-Wagner ancillary and TP selector must locate the same boundary, including dense vapor.
   *
   * @param temperature temperature in K
   * @param expected pressure in bara
   * @throws Exception on flash failure
   */
  @ParameterizedTest
  @CsvSource({"233.15,10.04513", "263.15,26.48570", "273.15,34.85028", "298.15,64.34316", "303.15,72.13568"})
  void spanWagnerCarbonDioxide(double temperature, double expected) throws Exception {
    SystemInterface fluid = new SystemSpanWagnerEos(temperature, 5.0);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.bubblePointPressureFlash();
    checkRoots(fluid, expected, 5e-5);
    fluid.setPressure(80.0);
    ops.TPflash();
    ops.bubblePointPressureFlash(true);
    checkRoots(fluid, expected, 5e-5);
  }

  /**
   * EOS-CG near-critical CO2 pressures. Check coexistence and the phase change independently of the rounded pressure
   * regression targets.
   *
   * @param temperature temperature in K
   * @param expected saturation pressure in bara
   * @throws Exception if the bubble point fails
   */
  @ParameterizedTest
  @CsvSource({"289.15,52.10212", "293.15,57.28245", "297.15,62.86719", "299.15,65.82586", "301.15,68.90760"})
  void eosCgCarbonDioxide(double temperature, double expected) throws Exception {
    SystemInterface fluid = new SystemEOSCGEos(temperature, 10.0);
    fluid.addComponent("CO2", 1.0);
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    checkRoots(fluid, expected, 1e-9);
    for (double offset : new double[] {-0.02, 0.02}) {
      SystemInterface trial = new SystemEOSCGEos(temperature, fluid.getPressure() + offset);
      trial.addComponent("CO2", 1.0);
      new ThermodynamicOperations(trial).TPflash();
      trial.initProperties();
      assertEquals(1, trial.getNumberOfPhases());
      double density = trial.getDensity("kg/m3");
      assertTrue(offset < 0.0 ? density < 350.0 : density > 600.0);
    }
  }

  /**
   * Only pure CO2 pressure flashes use the EOS-CG coexistence calculation.
   *
   * @throws Exception on unexpected flash failure
   */
  @Test
  void eosCgScope() throws Exception {
    SystemEOSCGEos fluid = new SystemEOSCGEos(300.0, 20.0);
    fluid.addComponent("nitrogen", 1.0);
    assertFalse(fluid.tryDirectBubblePoint(true));
    fluid.addComponent("CO2", 1.0);
    assertFalse(fluid.tryDirectBubblePoint(true));
    assertEquals(20.0, fluid.getPressure(), 1e-12);
    SystemEOSCGEos pure = new SystemEOSCGEos(310.0, 20.0);
    pure.addComponent("CO2", 1.0);
    assertFalse(pure.tryDirectBubblePoint(false));
    assertThrows(IsNaNException.class, () -> pure.tryDirectBubblePoint(true));
    assertEquals(20.0, pure.getPressure(), 1e-12);
  }

  /**
   * Verify phase inventories, fugacities and TP states immediately on either side.
   *
   * @param fluid flashed system
   * @param expected pressure in bara
   * @param tolerance allowed absolute difference of log fugacity coefficients
   */
  private void checkRoots(SystemInterface fluid, double expected, double tolerance) {
    assertEquals(expected, fluid.getPressure(), 1e-4);
    assertEquals(2, fluid.getNumberOfPhases());
    fluid.initProperties();
    PhaseInterface vapor = fluid.getPhase(0);
    PhaseInterface liquid = fluid.getPhase(1);
    assertEquals(PhaseType.GAS, vapor.getType());
    assertEquals(PhaseType.LIQUID, liquid.getType());
    assertTrue(vapor.getMolarVolume() > liquid.getMolarVolume());
    assertTrue(vapor.getdPdVTn() < 0.0 && liquid.getdPdVTn() < 0.0);
    assertEquals(1e-10, fluid.getBeta(0), 1e-14);
    assertEquals(fluid.getTotalNumberOfMoles(), vapor.getNumberOfMolesInPhase() + liquid.getNumberOfMolesInPhase(),
        1e-12);
    assertEquals(vapor.getComponent(0).getLogFugacityCoefficient(), liquid.getComponent(0).getLogFugacityCoefficient(),
        tolerance);
    for (double factor : new double[] {0.9999, 1.0001}) {
      SystemInterface trial = fluid.clone();
      trial.setPressure(fluid.getPressure() * factor);
      new ThermodynamicOperations(trial).TPflash();
      assertEquals(1, trial.getNumberOfPhases());
      assertEquals(factor < 1.0 ? PhaseType.GAS : PhaseType.LIQUID, trial.getPhase(0).getType());
    }
  }

  /** The ancillary clamps inputs, but a bubble pressure outside its fluid domain must fail. */
  @Test
  void rejectsClampedEndpoints() {
    for (double temperature : new double[] {216.59, 304.1282, 320.0}) {
      ThermodynamicOperations ops = new ThermodynamicOperations(new SystemSpanWagnerEos(temperature, 5.0));
      assertThrows(IsNaNException.class, () -> ops.bubblePointPressureFlash(false));
    }
  }

  /**
   * GERG must still delegate unsupported requests; the supported Span-Wagner inverse must reject
   * a pressure outside its domain without mutating state.
   *
   * @throws Exception if delegation fails
   */
  @Test
  void preservesOtherRoutes() throws Exception {
    SystemGERG2008Eos fluid = new SystemGERG2008Eos(250.0, 5.0);
    fluid.addComponent("ethane", 1.0);
    assertFalse(fluid.tryDirectBubblePoint(false));
    fluid.useHydrogenEnhancedModel();
    assertFalse(fluid.tryDirectBubblePoint(true));
    SystemGERG2008Eos mixture = new SystemGERG2008Eos(250.0, 5.0);
    mixture.addComponent("ethane", 0.5);
    mixture.addComponent("propane", 0.5);
    assertFalse(mixture.tryDirectBubblePoint(true));
    assertEquals(5.0, mixture.getPressure(), 1e-12);
    SystemSpanWagnerEos spanWagner = new SystemSpanWagnerEos(270.0, 5.0);
    assertThrows(IsNaNException.class, () -> spanWagner.tryDirectBubblePoint(false));
    assertEquals(270.0, spanWagner.getTemperature(), 0.0);
    assertEquals(5.0, spanWagner.getPressure(), 0.0);
  }
}

