package neqsim.standards.salescontract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemGERGwaterEos;
import neqsim.thermo.system.SystemInterface;

/**
 * Tests a sales contract check against a reference result.
 *
 * @author ESOL
 * @version 1.0
 */
class BaseContractTest extends neqsim.NeqSimTest {
  private static SystemInterface testSystem;

  /**
   * Builds the gas sample used for the sales contract check.
   */
  @BeforeAll
  static void setUp() {
    testSystem = new SystemGERGwaterEos(273.15 - 5.0, 20.0);
    testSystem.addComponent("methane", 0.9);
    testSystem.addComponent("ethane", 0.04);
    testSystem.addComponent("propane", 0.02);
    testSystem.addComponent("n-heptane", 0.00012);
    testSystem.addComponent("H2S", 0.000012);
    testSystem.addComponent("water", 0.000071);
    testSystem.addComponent("oxygen", 0.0012);
    testSystem.addComponent("CO2", 0.022);
    testSystem.addComponent("nitrogen", 0.022);
    testSystem.setMixingRule(8);
    testSystem.init(0);
  }

  /**
   * Checks the reported value for the central terminal sales contract.
   */
  @Test
  void testUKGSMR19962() {
    ContractInterface standard = new BaseContract(testSystem, "central", "Brazil");
    standard.runCheck();
    assertEquals(2.18817727816606, Double.parseDouble(standard.getResultTable()[1][1]), 1e-6);
  }
}
