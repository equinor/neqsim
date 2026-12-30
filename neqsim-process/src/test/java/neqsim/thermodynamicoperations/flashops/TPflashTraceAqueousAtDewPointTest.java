package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Regression tests for the aqueous phase of a rich gas just below its water dew point.
 *
 * <p>
 * An oil trial phase that does not exist at the solution used to remove the aqueous phase when it held less than some
 * 1e-5 of the fluid. The enthalpy then jumped at the dew point, and a PH flash inside the jump did not converge.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TPflashTraceAqueousAtDewPointTest {
  private static final String[] HYDROCARBON_GAS = {"nitrogen", "CO2", "methane", "ethane", "propane", "n-butane",
      "n-pentane", "n-hexane", "n-heptane"};
  private static final double[] RICH_GAS = {0.01, 0.02, 0.80, 0.07, 0.05, 0.02, 0.01, 0.005, 0.005};

  /**
   * Create a rich gas with water and an optional trace of a hydrate inhibitor.
   *
   * @param model SRK, PR or CPA
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param water amount of water in mol, for 0.99 mol of gas
   * @param inhibitor component name, or none
   * @param inhibitorMoles amount of inhibitor in mol
   * @return fluid with the multiphase check on
   */
  private static SystemInterface richGas(String model, double temperature, double pressure, double water,
      String inhibitor, double inhibitorMoles) {
    SystemInterface fluid;
    if ("CPA".equals(model)) {
      fluid = new SystemSrkCPAstatoil(temperature, pressure);
    } else if ("PR".equals(model)) {
      fluid = new SystemPrEos(temperature, pressure);
    } else {
      fluid = new SystemSrkEos(temperature, pressure);
    }
    for (int i = 0; i < HYDROCARBON_GAS.length; i++) {
      fluid.addComponent(HYDROCARBON_GAS[i], RICH_GAS[i]);
    }
    if (!"none".equals(inhibitor)) {
      fluid.addComponent(inhibitor, inhibitorMoles);
    }
    fluid.addComponent("water", water);
    fluid.setMixingRule("CPA".equals(model) ? 10 : 2);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Flash a fluid at its temperature and pressure and calculate its enthalpy.
   *
   * @param fluid fluid to flash
   * @return total enthalpy in J
   */
  private static double flashedEnthalpy(SystemInterface fluid) {
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(2);
    return fluid.getEnthalpy();
  }

  /**
   * Calculate the fugacity of pure liquid water with the same equation of state.
   *
   * @param model SRK, PR or CPA
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return fugacity in bara
   */
  private static double liquidWaterFugacity(String model, double temperature, double pressure) {
    SystemInterface water = "CPA".equals(model) ? new SystemSrkCPAstatoil(temperature, pressure)
        : "PR".equals(model) ? new SystemPrEos(temperature, pressure) : new SystemSrkEos(temperature, pressure);
    water.addComponent("water", 1.0);
    water.setMixingRule("CPA".equals(model) ? 10 : 2);
    water.setForceSinglePhase(PhaseType.AQUEOUS);
    water.init(1);
    return water.getPhase(0).getFugacity(0);
  }

  /**
   * The gas must never hold more water than liquid water allows, on both sides of the dew point, and the enthalpy must
   * rise without a jump. Before the fix, the gas was up to 0.4 % supersaturated.
   *
   * @param model SRK, PR or CPA
   * @param pressure pressure in bara
   * @param water amount of water in mol
   * @param dewPoint water dew point in K
   */
  @ParameterizedTest
  @CsvSource({"SRK, 42.0, 0.005, 334.76838", "SRK, 42.0, 0.01, 350.08842", "PR, 5.0, 0.005, 296.95329",
      "CPA, 5.0, 0.005, 293.84746"})
  void gasIsNotSupersaturatedAndEnthalpyIsContinuousAtWaterDewPoint(String model, double pressure, double water,
      double dewPoint) {
    double previousEnthalpy = Double.NaN;
    double step = 0.005;
    for (int i = -20; i <= 4; i++) {
      double temperature = dewPoint + (i + 0.5) * step;
      SystemInterface fluid = richGas(model, temperature, pressure, water, "none", 0.0);
      double enthalpy = flashedEnthalpy(fluid);

      assertEquals(i < 0, fluid.hasPhaseType(PhaseType.AQUEOUS), "aqueous phase at " + temperature + " K");
      double gasFugacity = fluid.getPhase(PhaseType.GAS).getFugacity(fluid.getComponent("water").getComponentNumber());
      double saturation = gasFugacity / liquidWaterFugacity(model, temperature, pressure);
      assertTrue(saturation < 1.0 + 1.0e-5, "saturation " + saturation + " at " + temperature + " K");
      if (i > -20) {
        // Some 0.1 kJ/K with condensing water, so 0.005 K gives well below 1 J. The old jump was 4 J.
        double rise = enthalpy - previousEnthalpy;
        assertTrue(rise > 0.0 && rise < 1.5, "enthalpy rise " + rise + " J at " + temperature + " K");
      }
      previousEnthalpy = enthalpy;
    }
  }

  /**
   * The PH flash must return the temperature of a state in the range where it used to stop with an error.
   *
   * @param model SRK, PR or CPA
   * @param pressure pressure in bara
   * @param water amount of water in mol
   * @param inhibitor component name, or none
   * @param inhibitorMoles amount of inhibitor in mol
   * @param temperature temperature of the state in K
   */
  @ParameterizedTest
  @CsvSource({"SRK, 42.0, 0.005, none, 0.0, 334.73", "SRK, 42.0, 0.01, none, 0.0, 350.06",
      "PR, 5.0, 0.005, none, 0.0, 296.94", "CPA, 5.0, 0.005, none, 0.0, 293.83",
      "CPA, 5.0, 0.005, methanol, 0.001, 294.34", "SRK, 5.0, 0.002, MEG, 0.00001, 288.5"})
  void phFlashFindsStateWithTraceAqueousPhase(String model, double pressure, double water, String inhibitor,
      double inhibitorMoles, double temperature) {
    SystemInterface expected = richGas(model, temperature, pressure, water, inhibitor, inhibitorMoles);
    double enthalpy = flashedEnthalpy(expected);
    assertTrue(expected.hasPhaseType(PhaseType.AQUEOUS));
    double aqueousFraction = expected.getBeta(expected.getPhaseNumberOfPhase("aqueous"));
    assertTrue(aqueousFraction > 1.0e-6 && aqueousFraction < 2.0e-5, "aqueous fraction " + aqueousFraction);

    SystemInterface fluid = richGas(model, temperature + 20.0, pressure, water, inhibitor, inhibitorMoles);
    new ThermodynamicOperations(fluid).PHflash(enthalpy, 0);

    assertEquals(temperature, fluid.getTemperature(), 1.0e-4);
    assertEquals(enthalpy, fluid.getEnthalpy(), Math.abs(enthalpy) * 1.0e-6);
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
  }

  /** A valve whose outlet ends just below the water dew point must solve, as in the reported transient. */
  @Test
  void valveSolvesWhenOutletHasTraceAqueousPhase() {
    double outletTemperature = 334.73;
    SystemInterface outlet = richGas("SRK", outletTemperature, 42.0, 0.005, "none", 0.0);
    double enthalpy = flashedEnthalpy(outlet);
    SystemInterface inlet = richGas("SRK", outletTemperature + 5.0, 55.0, 0.005, "none", 0.0);
    new ThermodynamicOperations(inlet).PHflash(enthalpy, 0);

    Stream feed = new Stream("feed", inlet);
    feed.run();
    ThrottlingValve valve = new ThrottlingValve("gas valve", feed);
    valve.setOutletPressure(42.0);
    valve.run();

    assertEquals(outletTemperature, valve.getOutletStream().getTemperature("K"), 1.0e-3);
    assertTrue(valve.getOutletStream().getFluid().hasPhaseType(PhaseType.AQUEOUS));
    assertEquals(feed.getFlowRate("kg/hr"), valve.getOutletStream().getFlowRate("kg/hr"), 1.0e-9);
  }

  /** The fix must not add an aqueous phase to a dry gas, and must keep a real condensate phase. */
  @Test
  void dryGasAndThreePhaseGasKeepTheirPhases() {
    SystemInterface dryGas = richGas("SRK", 334.9, 42.0, 0.005, "none", 0.0);
    flashedEnthalpy(dryGas);
    assertEquals(1, dryGas.getNumberOfPhases());
    assertFalse(dryGas.hasPhaseType(PhaseType.AQUEOUS));

    SystemInterface wetGas = richGas("SRK", 300.0, 42.0, 0.005, "none", 0.0);
    flashedEnthalpy(wetGas);
    assertEquals(3, wetGas.getNumberOfPhases());
    assertTrue(wetGas.hasPhaseType(PhaseType.OIL));
    assertTrue(wetGas.hasPhaseType(PhaseType.AQUEOUS));
  }
}
