package neqsim.standards.oilquality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that the amount of free water does not change the true vapor pressure (TVP), also when it is so small that the
 * bubble point flash, which sees one liquid, still converges. All fluids are synthetic and all pressures are in bara.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class LittleFreeWaterTvpTest {
  /** Components of all test fluids, without water. */
  private static final String[] NAMES = {"nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane",
      "i-pentane", "n-pentane", "n-hexane", "n-heptane", "n-octane", "n-decane", "nC12"};

  /** Moles of an oil with much dissolved gas. */
  private static final double[] LIVE_OIL = {0.006, 0.015, 0.330, 0.055, 0.040, 0.010, 0.022, 0.011, 0.014, 0.020, 0.025,
      0.030, 0.040, 0.050};

  /** Moles of a natural gas liquid. */
  private static final double[] NGL = {0.0, 0.0, 0.05, 0.08, 0.35, 0.15, 0.25, 0.05, 0.05, 0.02, 0.0, 0.0, 0.0, 0.0};

  /** Moles of CO2 with a little methane. */
  private static final double[] CO2 = {0.0, 0.98, 0.02, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0};

  /** Moles of a gas condensate, which has a dew point but no bubble point at the test temperature. */
  private static final double[] CONDENSATE = {0.01, 0.02, 0.75, 0.08, 0.04, 0.01, 0.015, 0.006, 0.006, 0.007, 0.01,
      0.01, 0.01, 0.01};

  /** With one liquid the TVP was up to 4 % too low for 0.01 to 0.1 mol water, and up to 1 % too high above that. */
  @Test
  void amountOfFreeWaterDoesNotChangeTvp() {
    for (boolean cpa : new boolean[] {true, false}) {
      for (double temperature : new double[] {310.95, 333.15}) {
        double expected = tvp(createFluid(cpa, LIVE_OIL, 0.332), temperature);
        for (double water : new double[] {0.01, 0.05, 0.07, 0.10, 0.15}) {
          String name = (cpa ? "CPA " : "SRK ") + temperature + " K, water " + water;
          SystemInterface fluid = createFluid(cpa, LIVE_OIL, water);
          double pressure = tvp(fluid, temperature);
          assertEquals(expected, pressure, 0.002 * expected, name);
          assertTrue(gasShare(fluid, temperature, 0.999 * pressure) > 0.0, name);
          assertEquals(0.0, gasShare(fluid, temperature, 1.001 * pressure), 0.0, name);
        }
      }
    }
  }

  /** Water that is all dissolved in the oil still gives exactly the pressure of the bubble point flash. */
  @Test
  void dissolvedWaterKeepsBubblePointFlash() throws Exception {
    SystemInterface fluid = createFluid(true, LIVE_OIL, 1.0e-4);
    SystemInterface copy = fluid.clone();
    copy.setTemperature(310.95);
    copy.setPressure(1.01325);
    new ThermodynamicOperations(copy).bubblePointPressureFlash(false);
    assertEquals(copy.getPressure(), tvp(fluid, 310.95), 0.0);
  }

  /**
   * Beside free water, SRK names the dense liquid gas up to 46 bara (NGL) and 143 bara (CO2). The TVP is the bubble
   * point near that of the dry fluid, not the pressure where the name changes.
   */
  @Test
  void changedNameOfDensePhaseIsNotBubblePoint() {
    double dryNgl = tvp(createFluid(false, NGL, 0.0), 353.15);
    for (double water : new double[] {0.01, 0.15, 2.0}) {
      assertEquals(dryNgl, tvp(createFluid(false, NGL, water), 353.15), 0.02 * dryNgl, "NGL, water " + water);
    }
    double dryCo2 = tvp(createFluid(false, CO2, 0.0), 283.15);
    assertEquals(dryCo2, tvp(createFluid(false, CO2, 0.07), 283.15), 0.005 * dryCo2);
  }

  /** A gas condensate with free water has no bubble point. It must not get a pressure where a phase changes name. */
  @Test
  void gasCondensateHasNoTvp() {
    assertTrue(Double.isNaN(tvp(createFluid(true, CONDENSATE, 0.5), 353.15)));
  }

  /** Without hydrocarbons the TVP is the vapor pressure of water, 0.0656 bara at 37.8 C. */
  @Test
  void pureWaterGivesItsOwnVaporPressure() {
    assertEquals(0.0656, tvp(createFluid(true, new double[NAMES.length], 1.0), 310.95), 0.001);
  }

  /** The search does not change the fluid of the caller. */
  @Test
  void fluidOfCallerIsNotChanged() {
    SystemInterface fluid = createFluid(true, LIVE_OIL, 0.05);
    tvp(fluid, 333.15);
    assertEquals(293.15, fluid.getTemperature(), 0.0);
    assertEquals(50.0, fluid.getPressure(), 0.0);
  }

  /**
   * Calculates the true vapor pressure.
   *
   * @param fluid fluid
   * @param temperature temperature in Kelvin
   * @return pressure in bara, NaN when there is no bubble point
   */
  private static double tvp(SystemInterface fluid, double temperature) {
    return VaporPressureSolver.bubblePressure(fluid, temperature);
  }

  /**
   * Calculates the share of the volume that is gas.
   *
   * @param fluid fluid
   * @param temperature temperature in Kelvin
   * @param pressure pressure in bara
   * @return gas volume divided by total volume
   */
  private static double gasShare(SystemInterface fluid, double temperature, double pressure) {
    return VaporPressureSolver.gasVolumeFraction(fluid, temperature, pressure);
  }

  /**
   * Creates a fluid at 20 C and 50 bara.
   *
   * @param cpa true for CPA, false for SRK
   * @param moles moles of the components in {@link #NAMES}; components with zero moles are left out
   * @param water moles of water, zero for a dry fluid
   * @return fluid with mixing rule and multiphase check
   */
  private static SystemInterface createFluid(boolean cpa, double[] moles, double water) {
    SystemInterface fluid = cpa ? new SystemSrkCPAstatoil(293.15, 50.0) : new SystemSrkEos(293.15, 50.0);
    for (int i = 0; i < NAMES.length; i++) {
      if (moles[i] > 0.0) {
        fluid.addComponent(NAMES[i], moles[i]);
      }
    }
    if (water > 0.0) {
      fluid.addComponent("water", water);
    }
    fluid.setMixingRule(cpa ? 10 : 2);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }
}
