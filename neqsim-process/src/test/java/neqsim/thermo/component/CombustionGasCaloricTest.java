package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks combustion-gas caloric properties against NIST WebBook Shomate values (Chase, 1998).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CombustionGasCaloricTest {
  /**
   * Verify the dilute gas reference data and the derivatives of the two ideal integrals.
   *
   * @param name component name
   * @param cp1000 molar heat capacity at 1000 K in J/(mol K)
   * @param cp1500 molar heat capacity at 1500 K in J/(mol K)
   * @param cp2000 molar heat capacity at 2000 K in J/(mol K)
   * @param cp2500 molar heat capacity at 2500 K in J/(mol K)
   */
  @ParameterizedTest
  @CsvSource({"nitrogen,32.691730,34.847212,35.975962,36.615388", "oxygen,34.863903,36.549466,37.746866,38.852354",
      "CO2,54.304689,58.404486,60.336311,61.465139", "water,41.265608,47.108636,51.204788,53.893654"})
  void caloricIdentities(String name, double cp1000, double cp1500, double cp2000, double cp2500) {
    ComponentInterface c = new ComponentSrk(name, 1, 1, 0);
    assertEquals(cp1000, c.getCp0(1000), 1e-5);
    assertEquals(cp1500, c.getCp0(1500), 1e-5);
    assertEquals(cp2000, c.getCp0(2000), 1e-5);
    assertEquals(cp2500, c.getCp0(2500), 1e-5);
    double step = 0.001;
    for (double t : new double[] {800, 850, 1000, 1200, 1250, 1300, 1500, 1700, 1750, 1800, 2000, 2050, 2100, 2500,
        6000, 6200}) {
      double cp = c.getCp0(t);
      assertEquals(ThermodynamicConstantsInterface.R, cp - c.getCv0(t), 1e-10);
      assertEquals(cp, (c.getHID(t + step, false) - c.getHID(t - step, false)) / (2 * step), 2e-5);
      assertEquals(cp, t * (c.getIdEntropy(t + step) - c.getIdEntropy(t - step)) / (2 * step), 2e-5);
    }
    double previous = cp1000;
    for (int t = 1010; t <= 2500; t += 10) {
      assertTrue(c.getCp0(t) > previous);
      previous = c.getCp0(t);
    }
  }

  /** Ensure a component edit overrides the database correlation and leaves the original independently usable. */
  @Test
  void respectsUserCoefficients() {
    ComponentInterface water = new ComponentSrk("water", 1, 1, 0);
    ComponentInterface edited = water.clone();
    edited.setCpA(40.0);
    edited.setCpB(0.0);
    edited.setCpC(0.0);
    edited.setCpD(0.0);
    edited.setCpE(0.0);
    assertEquals(40.0, edited.getCp0(2000));
    assertEquals(40000, edited.getHID(2000, false) - edited.getHID(1000, false), 1e-7);
    assertEquals(40 * Math.log(2.0), edited.getIdEntropy(2000) - edited.getIdEntropy(1000), 1e-9);
    assertEquals(51.204788, water.getCp0(2000), 1e-5);
  }

  /** Exercise the phase path and the pressure contribution at the reporter's low pressure. */
  @Test
  void dryAirAtHighTemperature() {
    SystemSrkEos air = new SystemSrkEos(1850.0, 0.01);
    air.addComponent("nitrogen", 0.7812);
    air.addComponent("oxygen", 0.2095);
    air.addComponent("argon", 0.0093);
    air.setMixingRule("classic");
    new neqsim.thermodynamicoperations.ThermodynamicOperations(air).TPflash();
    air.initProperties();
    assertEquals(1.24, air.getCp("kJ/kgK"), 0.01);
  }
}
