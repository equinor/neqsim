package neqsim.thermo.util.Vega;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemVegaEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Phase-level unit and caloric consistency tests for the helium Vega EOS.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class VegaPhaseJouleThomsonTest {
  /**
   * Creates and initializes a pure helium phase. SystemVegaEos supplies one mole of helium by default.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param amount total amount in mol (at least one)
   * @return initialized single phase
   */
  private static PhaseInterface helium(double temperature, double pressure, double amount) {
    SystemVegaEos system = new SystemVegaEos(temperature, pressure);
    if (amount > 1.0) {
      system.addComponent("helium", amount - 1.0);
    }
    system.setMixingRule(2);
    new ThermodynamicOperations(system).TPflash();
    system.init(3);
    return system.getPhase(0);
  }

  /** Reported CoolProp HEOS d(T)/d(P)|H values, in K/bar, from EvenSol/NeqSim-Colab#1117. */
  @Test
  void matchesFiveHeliumReferenceStatesAndExplicitUnits() {
    double[][] anchors = {{298.15, 1.0, -0.062926}, {298.15, 50.0, -0.062429}, {298.15, 200.0, -0.061037},
        {223.15, 50.0, -0.061111}, {373.15, 100.0, -0.062036}};
    for (double[] state : anchors) {
      PhaseInterface phase = helium(state[0], state[1], 1.0);
      double jt = phase.getJouleThomsonCoefficient();
      assertEquals(state[2], jt, 2e-6, "T=" + state[0] + " K, P=" + state[1] + " bara");
      assertEquals(jt, phase.getJouleThomsonCoefficient("K/bar"), 1e-12);
      assertEquals(jt * 1e-5, phase.getJouleThomsonCoefficient("K/Pa"), 1e-12);
      assertEquals(jt * 1.8 / 14.503773773, phase.getJouleThomsonCoefficient("F/psi"), 1e-12);
    }
  }

  /** From dH = Cp dT + (dH/dP)_T dP, muJT = -(dH/dP)_T/Cp on the same molar basis. */
  @Test
  void agreesWithIndependentEnthalpyFiniteDifferenceAboveAndBelowInversion() {
    double pressure = 10.0;
    double step = 0.01;
    for (double temperature : new double[] {20.0, 298.15}) {
      PhaseInterface phase = helium(temperature, pressure, 1.0);
      double hHigh = helium(temperature, pressure + step, 1.0).getEnthalpy("J/mol");
      double hLow = helium(temperature, pressure - step, 1.0).getEnthalpy("J/mol");
      double mu = -(hHigh - hLow) / (2.0 * step * phase.getCp("J/molK"));
      assertTrue(temperature < 50.0 ? mu > 0.0 : mu < 0.0, "Inversion sign: " + mu);
      assertEquals(mu, phase.getJouleThomsonCoefficient(), Math.max(1e-6, Math.abs(mu) * 1e-4));
    }
  }

  /** Neighbouring caloric quantities are extensive while the Joule-Thomson coefficient is intensive. */
  @Test
  void caloricPropertiesRespectAmountAndEnthalpyIdentity() {
    for (double temperature : new double[] {20.0, 298.15}) {
      PhaseInterface one = helium(temperature, 10.0, 1.0);
      PhaseInterface three = helium(temperature, 10.0, 3.0);
      assertEquals(3.0 * one.getEnthalpy(), three.getEnthalpy(), 1e-5);
      assertEquals(3.0 * one.getEntropy(), three.getEntropy(), 1e-5);
      assertEquals(3.0 * one.getInternalEnergy(), three.getInternalEnergy(), 1e-5);
      assertEquals(3.0 * one.getGibbsEnergy(), three.getGibbsEnergy(), 1e-5);
      assertEquals(3.0 * one.getCp(), three.getCp(), 1e-5);
      assertEquals(3.0 * one.getCv(), three.getCv(), 1e-5);
      assertEquals(one.getJouleThomsonCoefficient(), three.getJouleThomsonCoefficient(), 1e-8);
      // Use thermodynamic EOS density, not an uninitialized physical-property density cache.
      double volume = three.getMolarMass() / three.getDensity() * three.getNumberOfMolesInPhase();
      assertEquals(three.getEnthalpy(), three.getInternalEnergy() + 10.0e5 * volume, 1e-3);
      assertEquals(three.getGibbsEnergy(), three.getEnthalpy() - temperature * three.getEntropy(), 1e-5);
      double step = 0.01;
      double hHigh = helium(temperature + step, 10.0, 1.0).getEnthalpy("J/mol");
      double hLow = helium(temperature - step, 10.0, 1.0).getEnthalpy("J/mol");
      assertEquals((hHigh - hLow) / (2.0 * step), one.getCp("J/molK"), 1e-3);
    }
  }
}
