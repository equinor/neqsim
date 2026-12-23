package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Regression tests for live oil with water, where the TP flash returned a wrong phase split at isolated pressures.
 *
 * <p>
 * An untested Newton half-step left a phase with a negative water amount. The next step was negligibly small, so the
 * iteration stopped on a split that violated the material balance. In a second group of states the restart for a
 * missing vapour phase found the correct split and rejected it because the vapour still carried a liquid label.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
class TPflashWetOilNewtonFeasibilityTest {
  private static final String[] NAMES = {"CO2", "methane", "ethane", "propane", "n-butane", "n-hexane", "nC10", "nC16",
      "water"};
  /** Reported case: 20 % water cut at a gas-liquid ratio of 198 Sm3/Sm3, in full precision since rounding hides it. */
  private static final double[] REPORTED = {0.0056173079630845670, 0.26449381019096820, 0.039244663161653930,
      0.030474497160502430, 0.021393767677550378, 0.030642677012679104, 0.067616146957860390, 0.063083502123396430,
      0.47743362775230450};
  /** Live oil recombined with 10.5 % water cut at a gas-liquid ratio of 326 Sm3/Sm3. */
  private static final double[] WET_OIL = {0.008996, 0.424582, 0.062692, 0.047933, 0.032033, 0.036908, 0.073792,
      0.068781, 0.244282};
  /** Live oil recombined with 20.5 % water cut at a gas-liquid ratio of 288 Sm3/Sm3. */
  private static final double[] MISSED_VAPOUR = {0.006928, 0.326977, 0.048284, 0.036926, 0.024698, 0.028574, 0.057255,
      0.053368, 0.416990};

  /**
   * Creates an unflashed SRK fluid with the multiphase check on.
   *
   * @param composition mole fractions in the order of {@link #NAMES}
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @return new fluid
   */
  private static SystemInterface createFluid(double[] composition, double temperatureC, double pressureBara) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressureBara);
    for (int i = 0; i < NAMES.length; i++) {
      fluid.addComponent(NAMES[i], composition[i]);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Checks material balance and equal component fugacities over all phases.
   *
   * @param fluid flashed fluid
   * @param label state description for the failure message
   */
  private static void assertEquilibrium(SystemInterface fluid, String label) {
    for (int i = 0; i < NAMES.length; i++) {
      double recovered = 0.0;
      double reference = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        ComponentInterface component = fluid.getPhase(phase).getComponent(i);
        recovered += fluid.getBeta(phase) * component.getx();
        double logFugacity = Math.log(component.getx()) + Math.log(component.getFugacityCoefficient());
        if (phase == 0) {
          reference = logFugacity;
        }
        assertEquals(reference, logFugacity, 1.0e-8, label + " fugacity of " + NAMES[i]);
      }
      assertEquals(fluid.getPhase(0).getComponent(i).getz(), recovered, 1.0e-10, label + " balance of " + NAMES[i]);
    }
  }

  /** The split at 170.0 bara lies between the splits at the neighbouring pressures. */
  @Test
  void reportedSplitIsContinuousInPressure() {
    double[] pressures = {169.5, 170.0, 170.5};
    double[] gasFractions = new double[pressures.length];
    for (int i = 0; i < pressures.length; i++) {
      SystemInterface fluid = createFluid(REPORTED, 96.5, pressures[i]);
      new ThermodynamicOperations(fluid).TPflash();
      assertEquals(3, fluid.getNumberOfPhases());
      assertEquilibrium(fluid, pressures[i] + " bara");
      gasFractions[i] = fluid.getBeta(0);
    }
    assertTrue(gasFractions[0] > gasFractions[1] && gasFractions[1] > gasFractions[2]);
  }

  /**
   * No pressure between 100 and 220 bara gives an unbalanced split. Before the fix, nine of these pressures did.
   *
   * @param temperatureC flash temperature in Celsius
   */
  @ParameterizedTest
  @ValueSource(doubles = {20.0, 32.0})
  void wetOilPressureScanClosesMaterialBalance(double temperatureC) {
    for (double pressure = 100.0; pressure <= 220.0; pressure += 1.0) {
      SystemInterface fluid = createFluid(WET_OIL, temperatureC, pressure);
      new ThermodynamicOperations(fluid).TPflash();
      String label = temperatureC + " C, " + pressure + " bara";
      assertEquilibrium(fluid, label);
      assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS), label);
      assertTrue(fluid.getPhase("aqueous").getComponent("water").getx() > 0.999, label);
    }
  }

  /** The vapour found by the fresh restart is kept although its storage slot carried a liquid label. */
  @Test
  void keepsRecoveredVapourWithLiquidLabel() {
    for (double pressure : new double[] {123.0, 123.49, 124.0}) {
      SystemInterface fluid = createFluid(MISSED_VAPOUR, 75.6, pressure);
      new ThermodynamicOperations(fluid).TPflash();
      assertEquals(3, fluid.getNumberOfPhases());
      assertEquilibrium(fluid, pressure + " bara");
      assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
      assertEquals(0.2376, fluid.getBeta(0), 0.002);
    }
  }

  /**
   * A PH flash started from another temperature returns to the state that defined the enthalpy.
   *
   * @param temperatureC temperature that defines the enthalpy, in Celsius
   * @param pressureBara pressure in bara
   * @param offset start temperature minus the solution, in K
   */
  @ParameterizedTest
  @CsvSource({"75.62261764185305, 123.4897881003142, 5.0", "75.6, 123.0, -10.0", "84.0, 133.0, 8.0"})
  void enthalpyFlashReturnsToWetOilState(double temperatureC, double pressureBara, double offset) {
    SystemInterface fluid = createFluid(MISSED_VAPOUR, temperatureC, pressureBara);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    fluid.init(2);
    double enthalpy = fluid.getEnthalpy();

    fluid.setTemperature(273.15 + temperatureC + offset);
    operations.PHflash(enthalpy);

    assertEquals(273.15 + temperatureC, fluid.getTemperature(), 1.0e-3);
  }

  /** The convergence message states the last temperature and the phase split. */
  @Test
  void enthalpyFlashFailureReportsLastState() {
    SystemInterface fluid = createFluid(WET_OIL, 60.0, 80.0);
    PHflash flash = new PHflash(fluid, 1.0, 0) {
      private static final long serialVersionUID = 1L;

      /** {@inheritDoc} */
      @Override
      public double calcdQdT() {
        return 1.0e-3;
      }
    };

    IllegalStateException failure = assertThrows(IllegalStateException.class, flash::run);

    assertTrue(failure.getMessage().contains("last trial temperature"), failure.getMessage());
    assertTrue(failure.getMessage().contains("phase mole fractions: "), failure.getMessage());
  }
}
