package neqsim.standards.gasquality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Regression tests for the UK gas-quality calculation basis and result access.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class UKspecificationsICFSITest {
  /**
   * Builds the reported dry sales gas at a selected molar basis.
   *
   * @param moles total moles of gas
   * @return flashed SRK fluid
   */
  private SystemInterface salesGas(double moles) {
    SystemInterface gas = new SystemSrkEos(288.15, 1.01325);
    gas.addComponent("methane", 0.90 * moles);
    gas.addComponent("ethane", 0.05 * moles);
    gas.addComponent("propane", 0.02 * moles);
    gas.addComponent("nitrogen", 0.02 * moles);
    gas.addComponent("CO2", 0.01 * moles);
    gas.setMixingRule("classic");
    new ThermodynamicOperations(gas).TPflash();
    return gas;
  }

  /** Results depend on composition and the selected volume basis, not the number of moles. */
  @Test
  void resultsAreInvariantToMolarBasis() {
    UKspecifications_ICF_SI reference = new UKspecifications_ICF_SI(salesGas(1.0));
    reference.calculate();
    assertTrue(reference.getValue("PropaneNumber", "-") > 0.0);
    assertTrue(reference.getValue("PropaneNumber", "-") < 1.0);
    for (double moles : new double[] {0.1, 10.0, 100.0}) {
      UKspecifications_ICF_SI standard = new UKspecifications_ICF_SI(salesGas(moles));
      standard.calculate();
      for (String name : new String[] {"PropaneNumber", "IncompleteCombustionFactor", "SootIndex"}) {
        assertEquals(reference.getValue(name, "-"), standard.getValue(name, "-"), 1.0e-8, name);
      }
    }
  }

  /** The ICF coefficient 0.03 multiplies propane number in percentage points. */
  @Test
  void incompleteCombustionFactorUsesPercentagePoints() {
    SystemInterface gas = salesGas(1.0);
    UKspecifications_ICF_SI standard = new UKspecifications_ICF_SI(gas);
    Standard_ISO6976 reference = new Standard_ISO6976(gas.clone(), 15, 15, "volume");
    standard.calculate();
    reference.calculate();
    double wobbeMjPerCubicMetre = reference.getValue("SuperiorWobbeIndex") / 1000.0;
    double propaneNumberPercent = 100.0 * standard.getValue("PropaneNumber", "-");
    double expectedIcf = (wobbeMjPerCubicMetre - 50.73 + 0.03 * propaneNumberPercent) / 1.56;
    assertEquals(expectedIcf, standard.getValue("IncompleteCombustionFactor", "-"), 1.0e-12);
  }

  /** Both getters expose the same result names and reject an unsupported result explicitly. */
  @Test
  void getterOverloadsUseTheSameResultNames() {
    UKspecifications_ICF_SI standard = new UKspecifications_ICF_SI(salesGas(1.0));
    standard.calculate();
    for (String name : new String[] {"PropaneNumber", "IncompleteCombustionFactor", "SootIndex"}) {
      assertEquals(standard.getValue(name, "-"), standard.getValue(name), 0.0);
    }
    assertTrue(assertThrows(IllegalArgumentException.class, () -> standard.getValue("unknown", "-")).getMessage()
        .contains("unknown"));
    assertThrows(IllegalArgumentException.class, () -> standard.getValue(null));
  }
}
