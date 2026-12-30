package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos1978;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Check throttling against temperatures determined by independently bisecting cold TP flashes.
 *
 * @author NeqSim
 * @version 1.0
 */
class PHFlashValveClosureTest {
  /** Two-phase PR78 inlet and outlet from issue 6013, case 1. */
  @Test
  void pentaneMixtureClosesNearTheDewPoint() {
    SystemInterface fluid = new SystemPrEos1978(377.0, 14.3);
    fluid.addComponent("n-pentane", 0.199);
    fluid.addComponent("i-pentane", 0.14);
    fluid.addComponent("n-butane", 0.302);
    fluid.addComponent("methane", 0.248);
    fluid.addComponent("ethane", 0.064);
    fluid.addComponent("n-hexane", 0.047);
    checkValve(fluid, 1000.0, 9.37, 362.161665149);
  }

  /** A small pressure change starts boiling the SRK liquid in issue 6013, case 2. */
  @Test
  void propaneRichLiquidClosesAcrossTheBubblePoint() {
    SystemInterface fluid = new SystemSrkEos(265.77, 3.03725);
    fluid.addComponent("i-butane", 0.17635386);
    fluid.addComponent("i-pentane", 0.072912934);
    fluid.addComponent("propane", 0.75073321);
    checkValve(fluid, 1145.0, 1.9739, 253.750334759);
  }

  /** The water-bearing PR78 mixture in issue 6013, case 3, switches phases during the PH iteration. */
  @Test
  void wetFeedClosesWithMultiphaseCheckEnabled() {
    SystemInterface fluid = new SystemPrEos1978(385.24, 2.4054);
    fluid.addComponent("n-pentane", 0.051988256);
    fluid.addComponent("i-butane", 0.0104965);
    fluid.addComponent("propane", 0.055317667);
    fluid.addComponent("i-pentane", 0.023680098);
    fluid.addComponent("methane", 0.19185081);
    fluid.addComponent("water", 0.66666667);
    fluid.setMultiPhaseCheck(true);
    checkValve(fluid, 180.5, 1.071, 363.589401667);
  }

  /**
   * Verify both the actual valve outlet and the cost of the underlying PH solve. Reference temperatures come from
   * bisecting the interval from 40 K below the inlet to the inlet temperature, using fresh TP flashes at the outlet
   * pressure and the sign of H(T) minus inlet enthalpy. This checks the caloric solve independently of its step rule.
   *
   * @param fluid feed with component amounts in moles
   * @param flow inlet mass flow in kg/h
   * @param pressure specified outlet pressure in bara
   * @param temperature reference outlet temperature in K
   */
  private static void checkValve(SystemInterface fluid, double flow, double pressure, double temperature) {
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(flow, "kg/hr");
    feed.run();
    double target = feed.getFluid().getEnthalpy();
    ThrottlingValve valve = new ThrottlingValve("valve", feed);
    valve.setOutletPressure(pressure, "bara");
    valve.run();
    SystemInterface outlet = valve.getOutletStream().getFluid();
    assertEquals(pressure, outlet.getPressure(), 1e-10);
    assertEquals(flow, outlet.getFlowRate("kg/hr"), 1e-7);
    assertEquals(2, outlet.getNumberOfPhases());
    assertEquals(temperature, outlet.getTemperature(), 1e-5);
    assertEquals(target, outlet.getEnthalpy(), 1e-8 * Math.abs(target));

    SystemInterface trial = feed.getFluid().clone();
    trial.setPressure(pressure);
    PHflash flash = new PHflash(trial, target, 0);
    flash.run();
    assertEquals(target, trial.getEnthalpy(), 1e-8 * Math.abs(target));
    assertTrue(flash.getLastIterationCount() < PHflash.BRACKET_TAKEOVER_ITERATIONS,
        "The mixture should converge before the delayed fallback, iterations = " + flash.getLastIterationCount());
  }

  /** Verify phase fractions and component partitioning for a flashing LPG feed. */
  @Test
  void flashingLiquidValveConservesEnthalpyAndMatchesEquilibriumSplit() {
    SystemInterface fluid = new SystemSrkEos(310.0, 30.0);
    fluid.addComponent("propane", 65.0, "mol/sec");
    fluid.addComponent("n-butane", 35.0, "mol/sec");
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(false);
    Stream feed = new Stream("LPG feed", fluid);
    feed.run();
    SystemInterface inlet = feed.getThermoSystem();
    inlet.init(2);
    double inletEnthalpy = inlet.getEnthalpy();

    ThrottlingValve valve = new ThrottlingValve("LPG valve", feed);
    valve.setOutletPressure(4.0);
    valve.run();
    SystemInterface outlet = valve.getOutletStream().getThermoSystem();
    outlet.init(2);

    // Independent reference: bisect cold SRK TP flashes at 4 bara until H(T) equals the inlet enthalpy.
    assertEquals(4.0, outlet.getPressure(), 1e-8, "Outlet pressure (bara)");
    assertEquals(2, outlet.getNumberOfPhases(), "Flashed LPG should contain gas and oil");
    assertAll(
        () -> assertEquals(0.0, outlet.getEnthalpy() - inletEnthalpy, 1e-7 * Math.abs(inletEnthalpy),
            "Outlet minus inlet enthalpy flow (W)"),
        () -> assertEquals(280.532286305, outlet.getTemperature(), 1e-4, "Outlet temperature (K)"),
        () -> assertEquals(0.219330502, outlet.getPhase("gas").getBeta(), 1e-6, "Gas mole fraction"),
        () -> assertEquals(0.780669498, outlet.getPhase("oil").getBeta(), 1e-6, "Oil mole fraction"),
        () -> assertEquals(0.848490530, outlet.getPhase("gas").getComponent("propane").getx(), 1e-6, "Gas propane"),
        () -> assertEquals(0.594233728, outlet.getPhase("oil").getComponent("propane").getx(), 1e-6, "Oil propane"));
  }
}
