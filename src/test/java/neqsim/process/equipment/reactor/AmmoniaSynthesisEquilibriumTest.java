package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks the forward synthesis limit against gas fugacities, heat balances and ideal-gas references.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class AmmoniaSynthesisEquilibriumTest extends neqsim.NeqSimTest {

  /**
   * Run one isothermal case with one mole per second of nitrogen.
   *
   * @param temperature inlet temperature in K
   * @param pressure inlet pressure in bara
   * @param hydrogen hydrogen feed in mol/s
   * @param ammonia ammonia feed in mol/s
   * @param argon inert feed in mol/s
   * @return solved reactor
   */
  private AmmoniaSynthesisReactor runCase(double temperature, double pressure, double hydrogen, double ammonia,
      double argon, boolean isothermal) {
    SystemInterface gas = new SystemSrkEos(temperature, pressure);
    gas.addComponent("hydrogen", hydrogen);
    gas.addComponent("nitrogen", 1.0);
    if (ammonia > 0.0) {
      gas.addComponent("ammonia", ammonia);
    }
    if (argon > 0.0) {
      gas.addComponent("argon", argon);
    }
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.run();
    AmmoniaSynthesisReactor reactor = new AmmoniaSynthesisReactor("synthesis", feed);
    reactor.setUseEquilibriumConversion(true);
    reactor.setIsothermal(isothermal);
    reactor.run();
    return reactor;
  }

  /** Sweep isothermal temperature and pressure and verify the independent gas reaction quotient. */
  @Test
  void followsTemperatureAndPressureBeyondBothFormerClamps() {
    for (double[] state : new double[][] {{673.15, 150}, {773.15, 150}, {1073.15, 150}, {1073.15, 10}, {623.15, 300}}) {
      AmmoniaSynthesisReactor reactor = runCase(state[0], state[1], 3, 1e-6, 0, true);
      assertEquilibrium(reactor.getOutletStream().getThermoSystem());
    }
    AmmoniaSynthesisReactor lowPressure = runCase(673.15, 10.1325, 3, 0, 0, true);
    assertEquals(0.038, lowPressure.getOutletStream().getFluid().getComponent("ammonia").getz(), 0.001);
    assertEquals(-105.0, lowPressure.getHeatDuty("kW") / lowPressure.getConversion(), 3.0);
  }

  /** Adiabatic conversion is solved at the outlet temperature, close to the reported ideal-gas reference. */
  @Test
  void couplesAdiabaticEnergyAndEquilibrium() {
    double[][] references = {{673.15, 150.0, 552.0, 0.092}, {573.15, 150.0, 509.0, 0.131},
        {723.15, 300.0, 617.0, 0.102}};
    for (double[] reference : references) {
      AmmoniaSynthesisReactor reactor = runCase(reference[0], reference[1], 3, 0, 0, false);
      SystemInterface gas = reactor.getOutletStream().getThermoSystem();
      assertEquilibrium(gas);
      assertEquals(reference[2], gas.getTemperature() - 273.15, 10.0);
      assertEquals(reference[3], gas.getComponent("ammonia").getz(), 0.008);
      assertEquals(reactor.getInletStream().getThermoSystem().getEnthalpy(), gas.getEnthalpy() + reactor.getHeatDuty(),
          1.0);
      AmmoniaSynthesisReactor isothermal = runCase(gas.getTemperature(), reference[1], 3, 0, 0, true);
      assertEquals(gas.getComponent("ammonia").getz(),
          isothermal.getOutletStream().getThermoSystem().getComponent("ammonia").getz(), 1.0e-7);
    }
  }

  /** A specified conversion must be a finite fraction. */
  @Test
  void rejectsInvalidSpecifiedConversion() {
    AmmoniaSynthesisReactor reactor = new AmmoniaSynthesisReactor("synthesis");
    for (double conversion : new double[] {-0.2, 1.5, Double.NaN}) {
      assertThrows(IllegalArgumentException.class, () -> reactor.setPerPassConversion(conversion));
    }
  }

  /**
   * Reconstruct the quotient from the gas fugacities in atmospheres.
   *
   * @param gas solved outlet state
   */
  private static void assertEquilibrium(SystemInterface gas) {
    double t = gas.getTemperature();
    double k = Math.pow(10.0, -2.691122 * Math.log10(t) - 5.519265e-5 * t + 1.848863e-7 * t * t + 2001.6 / t
        + 2.6899);
    double[] f = new double[3];
    String[] names = {"nitrogen", "hydrogen", "ammonia"};
    for (int i = 0; i < names.length; i++) {
      var component = gas.getPhase("gas").getComponent(names[i]);
      f[i] = component.getx() * component.getFugacityCoefficient() * gas.getPressure() / 1.01325;
    }
    assertEquals(k, f[2] / Math.sqrt(f[0] * Math.pow(f[1], 3)), 1.0e-8 * k);
  }

  /** Reconstruct the reaction quotient from the actual outlet fugacities in atmospheres. */
  @Test
  void includesInertsAndRecycledAmmoniaInHydrogenLeanGas() {
    AmmoniaSynthesisReactor reactor = runCase(673.15, 150, 2, 0.1, 0.7, true);
    SystemInterface gas = reactor.getOutletStream().getThermoSystem();
    double n2 = gas.getComponent("nitrogen").getNumberOfmoles();
    double h2 = gas.getComponent("hydrogen").getNumberOfmoles();
    double nh3 = gas.getComponent("ammonia").getNumberOfmoles();
    assertEquilibrium(gas);
    assertEquals(2.1, 2 * n2 + nh3, 1e-10);
    assertEquals(4.3, 2 * h2 + 3 * nh3, 1e-10);
    assertEquals(0.7, gas.getComponent("argon").getNumberOfmoles(), 1e-10);
    assertEquals(1.0 - n2, reactor.getConversion(), 1e-10);
    double enthalpyChange = gas.getEnthalpy() - reactor.getInletStream().getThermoSystem().getEnthalpy();
    assertEquals(-92400.0 * (1 - n2) + enthalpyChange, reactor.getHeatDuty(), 1.0e-7);
    assertTrue(reactor.getHeatDuty() < 0.0);
  }

  /** A synthesis-only model cannot make more product when the inlet exceeds equilibrium. */
  @Test
  void doesNotForceConversionInAmmoniaRichFeed() {
    AmmoniaSynthesisReactor reactor = runCase(1073.15, 10, 3, 0.2, 0, true);
    assertEquals(0.0, reactor.getConversion(), 0.0);
    assertEquals(0.0, reactor.getAmmoniaProductionRate("mol/s"), 0.0);
    assertEquals(0.0, reactor.getHeatDuty(), 0.0);
  }
}
