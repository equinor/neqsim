package neqsim.thermo.util.gerg;

import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.ThermodynamicModelTest;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

class GERG2008ConsistencyTest {
  @Test
  void testThermodynamicConsistency() {
    SystemInterface system = new neqsim.thermo.system.SystemGERG2008Eos(298.15, 10.0);
    system.addComponent("methane", 0.8);
    system.addComponent("ethane", 0.2);
    ThermodynamicOperations ops = new ThermodynamicOperations(system);
    system.init(0);
    ops.TPflash();
    system.init(3);

    ThermodynamicModelTest modelTest = new ThermodynamicModelTest(system);
    assertTrue(modelTest.checkFugacityCoefficientsDP());
    assertTrue(modelTest.checkFugacityCoefficientsDT());
  }

  @Test
  void testCompositionalDerivatives() {
    SystemInterface system = new neqsim.thermo.system.SystemGERG2008Eos(293.15, 50.0);
    system.addComponent("methane", 0.7);
    system.addComponent("CO2", 0.2);
    system.addComponent("ethane", 0.1);
    ThermodynamicOperations ops = new ThermodynamicOperations(system);
    system.init(0);
    ops.TPflash();
    system.init(3);

    ThermodynamicModelTest modelTest = new ThermodynamicModelTest(system);
    assertTrue(modelTest.checkFugacityCoefficientsDn());
  }

  @Test
  void testZeroMoleFractionDerivative() {
    SystemInterface system = new neqsim.thermo.system.SystemGERG2008Eos(293.15, 50.0);
    system.addComponent("methane", 0.7);
    system.addComponent("CO2", 0.2);
    system.addComponent("ethane", 0.1);
    ThermodynamicOperations ops = new ThermodynamicOperations(system);
    system.init(0);
    ops.TPflash();
    system.init(3);

    system.getPhase(0).getComponent("ethane").setNumberOfMolesInPhase(0.0);
    system.getPhase(0).getComponent("ethane").setx(0.0);

    double[] vals = system.getPhase(0).getComponent("ethane").logfugcoefdN(system.getPhase(0));
    for (double v : vals) {
      assertTrue(Double.isFinite(v));
    }
  }

  /**
   * The declared temperature, pressure and mole-number derivatives of the fugacity coefficients of both phases of a
   * two-phase state equal finite differences of the fugacity coefficients.
   */
  @Test
  void fugacityDerivativesMatchFiniteDifferencesInBothPhases() {
    SystemInterface system = new neqsim.thermo.system.SystemGERG2008Eos(220.0, 30.0);
    system.addComponent("methane", 0.85);
    system.addComponent("ethane", 0.07);
    system.addComponent("propane", 0.04);
    system.addComponent("n-butane", 0.02);
    system.addComponent("nitrogen", 0.01);
    system.addComponent("CO2", 0.01);
    new ThermodynamicOperations(system).TPflash();
    system.init(3);
    org.junit.jupiter.api.Assertions.assertEquals(2, system.getNumberOfPhases());

    ThermodynamicModelTest modelTest = new ThermodynamicModelTest(system);
    // The pressure derivative uses the gas constant of NeqSim, 1.2e-6 from that of GERG-2008.
    modelTest.setMaxError(1.0e-5);
    assertTrue(modelTest.checkNumerically());
  }

  /** The same check for EOS-CG, which shares the mixture structure and has its own kernel. */
  @Test
  void eosCgFugacityDerivativesMatchFiniteDifferencesInBothPhases() {
    SystemInterface system = new neqsim.thermo.system.SystemEOSCGEos(250.0, 30.0);
    system.addComponent("CO2", 0.90);
    system.addComponent("nitrogen", 0.05);
    system.addComponent("methane", 0.05);
    new ThermodynamicOperations(system).TPflash();
    system.init(3);
    org.junit.jupiter.api.Assertions.assertEquals(2, system.getNumberOfPhases());

    ThermodynamicModelTest modelTest = new ThermodynamicModelTest(system);
    modelTest.setMaxError(1.0e-5);
    assertTrue(modelTest.checkNumerically());
  }
}
