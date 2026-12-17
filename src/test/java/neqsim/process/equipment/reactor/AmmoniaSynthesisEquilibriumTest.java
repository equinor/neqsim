package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks the forward synthesis limit against ideal-gas equilibria and outlet balances.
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
      double argon) {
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
    reactor.setIsothermal(true);
    reactor.run();
    return reactor;
  }

  /** For fresh 3:1 gas the analytic conversion is 1 - (1 + 3 sqrt(3) K P_atm / 4)^(-1/2). */
  @Test
  void followsTemperatureAndPressureBeyondBothFormerClamps() {
    assertEquals(0.45899532, runCase(673.15, 150, 3, 1e-6, 0).getConversion(), 1e-6);
    assertEquals(0.23773839, runCase(773.15, 150, 3, 1e-6, 0).getConversion(), 1e-6);
    assertEquals(0.03267002, runCase(1073.15, 150, 3, 1e-6, 0).getConversion(), 1e-6);
    assertEquals(0.00228175, runCase(1073.15, 10, 3, 1e-6, 0).getConversion(), 1e-6);
    assertEquals(0.69968769, runCase(623.15, 300, 3, 0, 0).getConversion(), 1e-8);
  }

  /** Reconstruct the reaction quotient from the actual outlet partial pressures in atmospheres. */
  @Test
  void includesInertsAndRecycledAmmoniaInHydrogenLeanGas() {
    AmmoniaSynthesisReactor reactor = runCase(673.15, 150, 2, 0.1, 0.7);
    SystemInterface gas = reactor.getOutletStream().getThermoSystem();
    double n2 = gas.getComponent("nitrogen").getNumberOfmoles();
    double h2 = gas.getComponent("hydrogen").getNumberOfmoles();
    double nh3 = gas.getComponent("ammonia").getNumberOfmoles();
    double pressurePerMole = gas.getPressure() / (1.01325 * gas.getTotalNumberOfMoles());
    double quotient = nh3 * pressurePerMole / Math.sqrt(n2 * pressurePerMole * Math.pow(h2 * pressurePerMole, 3));
    assertEquals(0.01256647952576, quotient, 1e-11);
    assertEquals(2.1, 2 * n2 + nh3, 1e-10);
    assertEquals(4.3, 2 * h2 + 3 * nh3, 1e-10);
    assertEquals(0.7, gas.getComponent("argon").getNumberOfmoles(), 1e-10);
    assertEquals(1.0 - n2, reactor.getConversion(), 1e-10);
    assertEquals(-92400.0 * (1 - n2), reactor.getHeatDuty(), 1e-7);
  }

  /** A synthesis-only model cannot make more product when the inlet exceeds equilibrium. */
  @Test
  void doesNotForceConversionInAmmoniaRichFeed() {
    AmmoniaSynthesisReactor reactor = runCase(1073.15, 10, 3, 0.2, 0);
    assertEquals(0.0, reactor.getConversion(), 0.0);
    assertEquals(0.0, reactor.getAmmoniaProductionRate("mol/s"), 0.0);
    assertEquals(0.0, reactor.getHeatDuty(), 0.0);
  }
}
