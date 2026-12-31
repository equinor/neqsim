package neqsim.thermo;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Verifies that the thermodynamics artifact can load its resources and perform a flash.
 *
 * @author NeqSim
 * @version 1.0
 */
public class ThermoModuleSmokeTest {
  /**
   * Checks that an SRK TP flash can use the database and thermodynamic operations independently.
   */
  @Test
  public void shouldLoadDatabaseAndRunTpFlash() {
    SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("ethane", 0.2);
    fluid.setMixingRule(2);
    fluid.createDatabase(true);
    new ThermodynamicOperations(fluid).TPflash();
    assertTrue(fluid.getNumberOfPhases() > 0);
    assertTrue(fluid.getPhase(0).getNumberOfMolesInPhase() > 0.0);
  }
}
