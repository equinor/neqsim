package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks that dry SRK equilibrium and separator routing agree on both sides of a mixture bubble point.
 *
 * @author NeqSim
 * @version 1.0
 */
class TPflashSrkBubbleBoundaryTest {
  /**
   * Prepare the CO2-rich feed from NeqSim-Colab issue 359, part B.
   *
   * @param temperature temperature in K
   * @param pressure absolute pressure in bar
   * @return unflashed feed with amounts in mol
   */
  private static SystemSrkEos carbonDioxideFeed(double temperature, double pressure) {
    SystemSrkEos fluid = new SystemSrkEos(temperature, pressure);
    fluid.addComponent("CO2", 96.0);
    fluid.addComponent("nitrogen", 1.5);
    fluid.addComponent("hydrogen", 1.5);
    fluid.addComponent("methane", 1.0);
    return fluid;
  }

  /**
   * Select the two binary splits in issue 6015 and the CO2-rich split at 80 bara.
   *
   * @return dry feeds with vapour fractions from about 0.0004 to 0.39
   */
  private static Arguments[] dryFeeds() {
    SystemSrkEos propane = new SystemSrkEos(188.98, 29.533);
    propane.addComponent("methane", 0.67321748);
    propane.addComponent("propane", 0.32678252);
    SystemSrkEos carbonDioxide = new SystemSrkEos(200.56, 44.06940591);
    carbonDioxide.addComponent("methane", 0.695);
    carbonDioxide.addComponent("CO2", 0.305);
    return new Arguments[] {Arguments.of(propane), Arguments.of(carbonDioxide),
        Arguments.of(carbonDioxideFeed(301.48, 80.0))};
  }

  /**
   * Adding a component slot with zero feed inventory must leave the dry stability decision unchanged.
   *
   * @param dry feed without a water entry
   */
  @ParameterizedTest
  @MethodSource("dryFeeds")
  void zeroWaterPreservesDrySplit(SystemSrkEos dry) {
    SystemSrkEos padded = dry.clone();
    padded.addComponent("water", 0.0);
    double reference = gasOutlet(dry, true);
    assertTrue(reference > 0.0 && reference < 1000.0);
    assertEquals(reference, gasOutlet(padded, true), 1.0e-5, "gas flow in kg/h");
  }

  /**
   * An independent fixed-liquid-composition solve of the four SRK fugacity equalities gives bubble pressures of
   * 79.60022835, 80.95381084, 80.95101681 and 80.94429622 bara in row order. Below each boundary, a finite-difference
   * Newton solve for four log K values and the Rachford-Rice vapour fraction gives the tabulated gas rates using 1000
   * beta M_v / M_feed. Both roots have negative dP/dV and the largest absolute log fugacity ratio is below 3e-14. These
   * are numerical references for the same EOS with classic mixing, independent of TPflash.
   *
   * @param temperature temperature in K
   * @param below pressure below saturation in bara
   * @param above pressure above saturation in bara
   * @param gasRate reference gas outlet in kg/h at the lower pressure
   */
  @ParameterizedTest
  @CsvSource({"299.00,79.600,79.601,0.021174", "301.48,80.94,80.96,7.014729", "301.55,80.94,80.96,6.492403",
      "301.60,80.94,80.96,2.873513"})
  void followsLiquidBranchAcrossBubblePoint(double temperature, double below, double above, double gasRate) {
    // A cold start above the boundary has no preceding liquid label to inherit.
    assertAll(() -> assertEquals(0.0, gasOutlet(carbonDioxideFeed(temperature, above), false), 1.0e-9),
        () -> assertEquals(gasRate, gasOutlet(carbonDioxideFeed(temperature, below), true), 0.002));

    SystemSrkEos fluid = carbonDioxideFeed(temperature, below);
    setMixingRuleOfTheReference(fluid);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    for (double pressure : new double[] {below, above, below}) {
      fluid.setPressure(pressure);
      operations.TPflash();
      fluid.init(3);
      assertEquilibrium(fluid, pressure == below);
      if (pressure == below) {
        double gasFraction = fluid.getPhase(PhaseType.GAS).getFlowRate("kg/hr") / fluid.getFlowRate("kg/hr");
        assertEquals(gasRate, 1000.0 * gasFraction, 0.002);
      }
    }
  }

  /**
   * Sets the mixing rule, with the CO2-hydrogen parameter that the reference values were calculated with. The database
   * value has changed since then.
   *
   * @param fluid fluid with components
   */
  private static void setMixingRuleOfTheReference(SystemInterface fluid) {
    fluid.setMixingRule("classic");
    if (fluid.hasComponent("hydrogen")) {
      fluid.setBinaryInteractionParameter("CO2", "hydrogen", 0.0362);
    }
  }

  /**
   * Exercise the actual equipment boundary because mass closure alone also passes for an all-gas misclassification.
   *
   * @param fluid unflashed feed
   * @param split whether vapour should be present
   * @return gas outlet in kg/h
   */
  private static double gasOutlet(SystemInterface fluid, boolean split) {
    setMixingRuleOfTheReference(fluid);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    assertEquilibrium(feed.getFluid(), split);
    Separator separator = new Separator("separator", feed);
    separator.run();
    double gas = separator.getGasOutStream().getFlowRate("kg/hr");
    assertEquals(1000.0, gas + separator.getLiquidOutStream().getFlowRate("kg/hr"), 1.0e-6);
    return gas;
  }

  /**
   * Check the active material balances and equal fugacities, excluding the log of a zero mole fraction.
   *
   * @param fluid flashed system
   * @param split whether both phases should exist
   */
  private static void assertEquilibrium(SystemInterface fluid, boolean split) {
    String state = fluid.getTemperature() + " K, " + fluid.getPressure() + " bara";
    assertEquals(split ? 2 : 1, fluid.getNumberOfPhases(), state);
    assertTrue(fluid.hasPhaseType(PhaseType.OIL), "Missing liquid at " + state);
    if (!split) {
      return;
    }
    assertTrue(fluid.hasPhaseType(PhaseType.GAS), "Missing vapour at " + state);
    PhaseInterface gas = fluid.getPhase(PhaseType.GAS);
    PhaseInterface liquid = fluid.getPhase(PhaseType.OIL);
    assertTrue(gas.getDensity() < liquid.getDensity(), state);
    double beta = fluid.getPhaseFraction("gas", "mole");
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      double z = fluid.getComponent(i).getz();
      double x = liquid.getComponent(i).getx();
      double y = gas.getComponent(i).getx();
      assertEquals(z, beta * y + (1.0 - beta) * x, 1.0e-10, state);
      if (z == 0.0) {
        assertEquals(0.0, x, 1.0e-20, state);
        assertEquals(0.0, y, 1.0e-20, state);
      } else {
        assertEquals(Math.log(x) + liquid.getComponent(i).getLogFugacityCoefficient(),
            Math.log(y) + gas.getComponent(i).getLogFugacityCoefficient(), 1.0e-8, state);
      }
    }
  }
}
