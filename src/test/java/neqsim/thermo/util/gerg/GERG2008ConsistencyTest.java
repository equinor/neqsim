package neqsim.thermo.util.gerg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.ThermodynamicModelTest;
import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemGERG2008Eos;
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

  /**
   * Return a binary gas with initialized analytical derivatives.
   *
   * @param eosCg true to use EOS-CG, false to use GERG-2008
   * @param methane methane mole fraction
   * @return initialized fluid at 300 K and 20 bara
   */
  private static SystemInterface binaryGas(boolean eosCg, double methane) {
    SystemInterface gas = eosCg ? new SystemEOSCGEos(300.0, 20.0) : new SystemGERG2008Eos(300.0, 20.0);
    gas.addComponent("methane", methane);
    gas.addComponent("CO2", 1.0 - methane);
    gas.init(0);
    gas.init(3);
    return gas;
  }

  /** At fixed temperature, pressure and composition the mole-number derivatives scale as 1/n. */
  @Test
  void cachedDerivativesFollowPhaseAmount() {
    for (boolean eosCg : new boolean[] {false, true}) {
      SystemInterface gas = binaryGas(eosCg, 0.75);
      PhaseGERG2008Eos reference = (PhaseGERG2008Eos) binaryGas(eosCg, 0.75).getPhase(0);
      double n0 = reference.getNumberOfMolesInPhase();
      for (double amount : new double[] {8.0, 0.25, 1.0}) {
        gas.setTotalNumberOfMoles(amount);
        gas.init(3);
        PhaseGERG2008Eos phase = (PhaseGERG2008Eos) gas.getPhase(0);
        double n = phase.getNumberOfMolesInPhase();
        assertEquals(amount * n0, n, 1e-12);
        for (int i = 0; i < 2; i++) {
          assertEquals(reference.getLogFugacityCoefficient(i), phase.getLogFugacityCoefficient(i), 1e-12);
          for (int j = 0; j < 2; j++) {
            assertEquals(n0 * reference.getResidualChemicalPotentialdN(i, j),
                n * phase.getResidualChemicalPotentialdN(i, j), 1e-12);
            assertEquals(n0 * reference.getComponent(i).logfugcoefdNi(reference, j),
                n * phase.getComponent(i).logfugcoefdNi(phase, j), 1e-12);
          }
        }
      }
    }
  }

  /** Reinitializing a clone at a new composition must leave the original phase's cache key intact. */
  @Test
  void clonedPhaseHasIndependentCompositionCache() {
    for (boolean eosCg : new boolean[] {false, true}) {
      SystemInterface gas = binaryGas(eosCg, 0.75);
      SystemInterface copy = gas.clone();
      PhaseGERG2008Eos reference = (PhaseGERG2008Eos) binaryGas(eosCg, 0.5).getPhase(0);
      for (SystemInterface fluid : new SystemInterface[] {copy, gas}) {
        fluid.setMolarComposition(new double[] {0.5, 0.5});
        fluid.init(3);
        PhaseGERG2008Eos phase = (PhaseGERG2008Eos) fluid.getPhase(0);
        assertEquals(reference.getLogFugacityCoefficient(0), phase.getLogFugacityCoefficient(0), 1e-12);
        assertEquals(reference.getResidualChemicalPotentialdN(0, 1), phase.getResidualChemicalPotentialdN(0, 1), 1e-12);
      }
    }
  }
}
