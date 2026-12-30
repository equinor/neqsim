package neqsim.thermo.util.gerg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.netlib.util.doubleW;

/**
 * Tests that a GERG-2008 flash never uses the unphysical density root between the gas and the liquid branch, and that
 * the vapour pressure is found close to the critical temperature.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class GERG2008MiddleDensityRootTest {
  /** Fluid number of ethane in the GERG-2008 kernel. */
  private static final int ETHANE = 4;

  /**
   * Creates one mole of ethane.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return fluid that is not flashed
   */
  private static SystemInterface ethane(double temperature, double pressure) {
    SystemInterface fluid = new SystemGERG2008Eos(temperature, pressure);
    fluid.addComponent("ethane", 1.0);
    fluid.setTotalNumberOfMoles(1.0);
    return fluid;
  }

  /**
   * Flashes one mole of ethane at given temperature and pressure.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return flashed fluid with thermodynamic properties
   */
  private static SystemInterface flashEthane(double temperature, double pressure) {
    SystemInterface fluid = ethane(temperature, pressure);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(2);
    return fluid;
  }

  /**
   * Composition of a pure fluid in the kernel.
   *
   * @param fluid fluid number, from 1
   * @return mole fractions, with index 0 not in use
   */
  private static double[] pure(int fluid) {
    double[] composition = new double[22];
    composition[fluid] = 1.0;
    return composition;
  }

  /**
   * Checks if an isotherm has an unstable interval between two densities.
   *
   * @param model GERG-2008 kernel
   * @param temperature temperature in K
   * @param from lowest density in mol/L
   * @param to highest density in mol/L
   * @param composition mole fractions
   * @return true if the pressure falls with increasing density somewhere in the range
   */
  private static boolean hasUnstableInterval(GERG2008 model, double temperature, double from, double to,
      double[] composition) {
    for (double density = from; density < to; density *= 1.01) {
      model.PressureGERG(temperature, density, composition, new doubleW(0.0), new doubleW(0.0));
      if (model.dPdDsave < 0.0) {
        return true;
      }
    }
    return false;
  }

  /**
   * States from the issue reports. The liquid was replaced by a "gas" with twice its volume.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param entropy expected entropy in J/K, from the smooth curve through the neighbouring states
   */
  @ParameterizedTest
  @CsvSource({"253.0, 150.0, -80.505", "256.0, 150.0, -79.561", "250.0, 25.48, -78.833", "250.0, 26.85, -78.870",
      "250.0, 142.77, -81.328"})
  void compressedEthaneIsLiquid(double temperature, double pressure, double entropy) {
    SystemInterface fluid = flashEthane(temperature, pressure);
    assertEquals(1, fluid.getNumberOfPhases());
    assertFalse(fluid.hasPhaseType("gas"));
    assertEquals(entropy, fluid.getEntropy(), 0.01);
    assertTrue(fluid.getPhase(0).getMolarVolume() < 7.0, "Molar volume of the liquid, 1e-5 m3/mol");
  }

  /** Entropy falls with pressure on every isotherm, since (dS/dP)T = -(dV/dT)P and ethane expands when heated. */
  @Test
  void entropyFallsWithPressureOnEveryIsotherm() {
    for (double temperature = 160.0; temperature <= 450.0; temperature += 9.0) {
      double previous = Double.POSITIVE_INFINITY;
      for (double pressure = 1.0; pressure <= 500.0; pressure *= 1.09) {
        double entropy = flashEthane(temperature, pressure).getEntropy();
        assertTrue(entropy < previous + 1.0e-6, "T=" + temperature + " K, P=" + pressure + " bara");
        previous = entropy;
      }
    }
  }

  /** The same check for a mixture. Below 280 K the ethane and propane mixture is liquid at all these pressures. */
  @Test
  void entropyOfCompressedMixtureFallsWithPressure() {
    for (double temperature = 200.0; temperature <= 280.0; temperature += 4.0) {
      double previous = Double.POSITIVE_INFINITY;
      for (double pressure = 40.0; pressure <= 400.0; pressure *= 1.05) {
        SystemInterface fluid = new SystemGERG2008Eos(temperature, pressure);
        fluid.addComponent("ethane", 0.8);
        fluid.addComponent("propane", 0.2);
        fluid.setMixingRule(2);
        new ThermodynamicOperations(fluid).TPflash();
        fluid.init(2);
        assertEquals(1, fluid.getNumberOfPhases());
        assertTrue(fluid.getEntropy() < previous + 1.0e-6, "T=" + temperature + " K, P=" + pressure + " bara");
        previous = fluid.getEntropy();
      }
    }
  }

  /**
   * A gas request gives a root on the gas branch or on the liquid branch, never one in between.
   *
   * @param fluid fluid number: methane, nitrogen, CO2, ethane, propane, n-heptane, oxygen, water, H2S and argon
   */
  @ParameterizedTest
  @ValueSource(ints = {1, 2, 3, 4, 5, 11, 16, 18, 19, 21})
  void gasRequestNeverReturnsTheMiddleRoot(int fluid) {
    GERG2008 model = new GERG2008();
    model.SetupGERG();
    double[] composition = pure(fluid);
    doubleW criticalTemperature = new doubleW(0.0);
    doubleW criticalDensity = new doubleW(0.0);
    model.PseudoCriticalPointGERG(composition, criticalTemperature, criticalDensity);
    for (double reduced = 0.55; reduced < 1.0; reduced += 0.0137) {
      double temperature = reduced * criticalTemperature.val;
      for (double pressure = 45.0; pressure < 4.5e5; pressure *= 1.104) {
        double density = model.phaseDensity(0, temperature, pressure, composition, false);
        boolean belowIsUnstable = hasUnstableInterval(model, temperature, 0.001 * criticalDensity.val, density,
            composition);
        boolean aboveIsUnstable = hasUnstableInterval(model, temperature, density, 3.0 * criticalDensity.val,
            composition);
        assertFalse(belowIsUnstable && aboveIsUnstable,
            "Fluid " + fluid + ", T=" + temperature + " K, P=" + pressure + " kPa, density=" + density);
        assertEquals(pressure, model.pressureAt(temperature, density, composition), 2.0e-7 * pressure);
      }
    }
  }

  /** Below the gas spinodal pressure a real gas root exists, and a gas request keeps it. */
  @Test
  void metastableGasRootIsKept() {
    GERG2008 model = new GERG2008();
    model.SetupGERG();
    double gas = model.phaseDensity(0, 290.0, 3600.0, pure(ETHANE), false);
    double liquid = model.phaseDensity(2, 290.0, 3600.0, pure(ETHANE), false);
    assertTrue(gas < 3.5, "Gas density " + gas);
    assertTrue(liquid > 11.0, "Liquid density " + liquid);
  }

  /**
   * The bubble and dew pressure of ethane agree up to 2 mK below the critical temperature, 305.322 K.
   *
   * @param temperature temperature in K
   * @throws IsNaNException if no saturation pressure is found
   */
  @ParameterizedTest
  @ValueSource(doubles = {304.75, 305.0, 305.1, 305.25, 305.2914678, 305.3, 305.32})
  void saturationIsFoundCloseToTheCriticalTemperature(double temperature) throws IsNaNException {
    SystemInterface fluid = ethane(temperature, 1.0);
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    double gasDensity = 100.0 / fluid.getPhase(0).getMolarVolume();
    double liquidDensity = 100.0 / fluid.getPhase(1).getMolarVolume();
    assertTrue(liquidDensity > 1.01 * gasDensity, gasDensity + " and " + liquidDensity + " mol/L");

    // Equal pressure and equal chemical potential at the two densities, evaluated directly from the kernel.
    GERG2008 model = new GERG2008();
    model.SetupGERG();
    double[] composition = pure(ETHANE);
    assertEquals(fluid.getPressure() * 100.0, model.pressureAt(temperature, gasDensity, composition), 1.0e-4);
    assertEquals(fluid.getPressure() * 100.0, model.pressureAt(temperature, liquidDensity, composition), 1.0e-4);
    assertEquals(reducedChemicalPotential(model, temperature, gasDensity, composition),
        reducedChemicalPotential(model, temperature, liquidDensity, composition), 1.0e-8);
  }

  /**
   * Chemical potential of a pure fluid divided by RT, without the part that depends only on temperature.
   *
   * @param model GERG-2008 kernel
   * @param temperature temperature in K
   * @param density density in mol/L
   * @param composition mole fractions
   * @return reduced chemical potential
   */
  private static double reducedChemicalPotential(GERG2008 model, double temperature, double density,
      double[] composition) {
    double compressibility = model.pressureAt(temperature, density, composition)
        / (density * model.RGERG * temperature);
    return model.residualEnergy(temperature, density, composition) + compressibility + Math.log(density);
  }

  /** Above the critical temperature there is no vapour pressure, and the call says so. */
  @Test
  void supercriticalTemperatureIsRefused() {
    IsNaNException failure = assertThrows(IsNaNException.class,
        () -> new ThermodynamicOperations(ethane(305.33, 1.0)).bubblePointPressureFlash(false));
    assertTrue(failure.getMessage().contains("critical temperature"), failure.getMessage());
    assertThrows(IsNaNException.class,
        () -> new ThermodynamicOperations(ethane(350.0, 1.0)).bubblePointPressureFlash(false));
  }

  /**
   * The entropy rises fast but steadily through the critical temperature at the critical pressure. The change of 3.8
   * J/(mol K) over 0.04 K equals the integral of Cp/T, because Cp is above 10,000 J/(mol K) there.
   */
  @Test
  void entropyChangeAcrossTheCriticalTemperatureEqualsTheHeatCapacityIntegral() {
    int steps = 4000;
    double width = 0.04 / steps;
    SystemInterface previous = flashEthane(305.30, 48.72);
    double firstEntropy = previous.getEntropy();
    double integral = 0.0;
    for (int i = 1; i <= steps; i++) {
      SystemInterface next = flashEthane(305.30 + i * width, 48.72);
      integral += 0.5 * (previous.getCp() + next.getCp()) * width / next.getTemperature();
      previous = next;
    }
    assertEquals(previous.getEntropy() - firstEntropy, integral, 0.01);
  }
}
