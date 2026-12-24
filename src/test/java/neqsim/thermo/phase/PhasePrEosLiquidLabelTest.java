package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrCPA;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemPrEos1978;
import neqsim.thermo.system.SystemPrEosvolcor;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemThermo;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the gas and liquid labels of Peng-Robinson phases near the critical temperature, where the saturated liquid
 * volume exceeds the generic cutoff V/b = 1.75.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PhasePrEosLiquidLabelTest {

  /**
   * Create a fluid with one of the tested models.
   *
   * @param model model name
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param component component name
   * @return fluid with one mole of the component
   */
  private static SystemInterface pureFluid(String model, double temperature, double pressure, String component) {
    SystemInterface fluid;
    switch (model) {
      case "SRK":
        fluid = new SystemSrkEos(temperature, pressure);
        break;
      case "PR78":
        fluid = new SystemPrEos1978(temperature, pressure);
        break;
      case "PR-volcor":
        fluid = new SystemPrEosvolcor(temperature, pressure);
        break;
      case "PR-CPA":
        fluid = new SystemPrCPA(temperature, pressure);
        break;
      default:
        fluid = new SystemPrEos(temperature, pressure);
        break;
    }
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Find the vapour pressure by bisection on the fugacity difference of the two roots, and check both labels there.
   *
   * @param model model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"SRK", "PR", "PR78", "PR-volcor", "PR-CPA"})
  void saturatedLiquidAndVapourKeepTheirLabelsUpToTheCriticalPoint(String model) {
    for (String component : new String[] {"CO2", "propane", "methane"}) {
      double criticalTemperature = pureFluid(model, 300.0, 1.0, component).getPhase(0).getComponent(0).getTC();
      for (double reduced : new double[] {0.7, 0.86, 0.9, 0.94, 0.98, 0.995}) {
        SystemInterface fluid = pureFluid(model, reduced * criticalTemperature, 1.0, component);
        fluid.init(0);
        double low = 0.01;
        double high = 100.0;
        double[] volume = new double[2];
        double[] logFugacity = new double[2];
        PhaseType[] label = new PhaseType[2];
        for (int iteration = 0; iteration < 60; iteration++) {
          double pressure = 0.5 * (low + high);
          fluid.setPressure(pressure);
          for (int root = 0; root < 2; root++) {
            fluid.setPhaseType(0, root == 0 ? PhaseType.LIQUID : PhaseType.GAS);
            fluid.init(1, 0);
            PhaseInterface phase = fluid.getPhase(0);
            volume[root] = phase.getVolume() / phase.getB();
            logFugacity[root] = phase.getComponent(0).getLogFugacityCoefficient();
            label[root] = phase.getType();
          }
          // With one root only, its side of the critical volume tells the direction.
          boolean oneRoot = Math.abs(volume[0] - volume[1]) < 1.0e-3;
          boolean belowSaturation = oneRoot ? volume[0] > 3.9 : logFugacity[0] > logFugacity[1];
          if (belowSaturation) {
            low = pressure;
          } else {
            high = pressure;
          }
        }
        String state = model + " " + component + " at " + reduced + " Tc";
        assertTrue(volume[1] > volume[0] + 0.1, state + " must have two roots");
        assertEquals(PhaseType.OIL, label[0], state + " liquid, V/b=" + volume[0]);
        assertEquals(PhaseType.GAS, label[1], state + " vapour, V/b=" + volume[1]);
      }
    }
  }

  /**
   * Check single-phase states on both sides of the phase boundary and above the critical temperature.
   *
   * @param component component name
   * @param celsius temperature in degrees Celsius
   * @param pressure pressure in bara
   * @param expected expected label
   */
  @ParameterizedTest
  @CsvSource({"CO2, 5.0, 45.0, OIL", "CO2, 5.0, 110.0, OIL", "CO2, 5.0, 30.0, GAS", "CO2, 40.0, 120.0, GAS",
      "propane, 60.0, 26.0, OIL", "propane, 60.0, 15.0, GAS", "ethane, 5.0, 32.0, OIL", "methane, 20.0, 100.0, GAS"})
  void flashedStateHasThePhysicalLabel(String component, double celsius, double pressure, PhaseType expected) {
    for (String model : new String[] {"PR", "PR78", "PR-volcor", "PR-CPA"}) {
      SystemInterface fluid = pureFluid(model, celsius + 273.15, pressure, component);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.init(1);
      assertEquals(1, fluid.getNumberOfPhases(), model);
      assertEquals(expected, fluid.getPhase(0).getType(), model);
    }
  }

  /** CO2 with 4 % light gases has no loop at fixed composition, so the composition test must find the liquid. */
  @Test
  void impureCarbonDioxideIsLiquidOnTheMonotoneIsotherm() {
    SystemInterface fluid = impureCarbonDioxide(288.15, 80.0);
    assertEquals(PhaseType.OIL, fluid.getPhase(0).getType());
    assertEquals(PhaseType.GAS, impureCarbonDioxide(318.15, 80.0).getPhase(0).getType());
  }

  /**
   * Flash CO2 with nitrogen and methane.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return flashed fluid
   */
  private static SystemInterface impureCarbonDioxide(double temperature, double pressure) {
    SystemInterface fluid = new SystemPrEos(temperature, pressure);
    fluid.addComponent("CO2", 0.96);
    fluid.addComponent("nitrogen", 0.02);
    fluid.addComponent("methane", 0.02);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    return fluid;
  }

  /** A wrong label must not move an already solved phase to the other volume root. */
  @Test
  void extractedPhaseKeepsItsSolvedRootWhenTheLabelIsWrong() {
    SystemInterface fluid = pureFluid("PR", 278.15, 39.8, "CO2");
    fluid.init(0);
    fluid.setPhaseType(0, PhaseType.LIQUID);
    fluid.init(3, 0);
    double solvedVolume = fluid.getPhase(0).getMolarVolume();
    fluid.getPhase(0).setType(PhaseType.GAS);

    SystemInterface extracted = fluid.phaseToSystem(0);

    assertEquals(solvedVolume, extracted.getPhase(0).getMolarVolume(), 1.0e-6 * solvedVolume);
    assertEquals(PhaseType.OIL, extracted.getPhase(0).getType());
  }

  /** The root check returns to the requested state when no root matches, and ignores unusable input. */
  @Test
  void rootCheckLeavesTheStateUnchangedWithoutABetterRoot() {
    SystemInterface fluid = pureFluid("PR", 278.15, 39.8, "CO2");
    fluid.setNumberOfPhases(1);
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    fluid.setPhaseType(0, PhaseType.GAS);
    fluid.init(2);
    double gasVolume = fluid.getPhase(0).getMolarVolume();
    for (double target : new double[] {Double.NaN, 0.0, -1.0, Double.POSITIVE_INFINITY, 10.0 * gasVolume}) {
      SystemThermo.keepSolvedVolumeRoot(fluid, PhaseType.GAS, target, 2);
      assertEquals(gasVolume, fluid.getPhase(0).getMolarVolume(), 1.0e-9 * gasVolume, "target " + target);
    }
    SystemThermo.keepSolvedVolumeRoot(fluid, PhaseType.SOLID, 0.1 * gasVolume, 2);
    assertEquals(gasVolume, fluid.getPhase(0).getMolarVolume(), 1.0e-9 * gasVolume);
  }
}
