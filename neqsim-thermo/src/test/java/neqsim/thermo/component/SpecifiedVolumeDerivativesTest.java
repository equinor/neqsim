package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemSAFTVRMie;
import neqsim.thermo.system.SystemSrkCPA;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemUMRCPAEoS;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks the composition derivatives of the residual Helmholtz energy at specified temperature and volume.
 *
 * @author esol
 * @version 1.0
 */
public class SpecifiedVolumeDerivativesTest {
  /** Moles of the two components. */
  private static final double[] MOLES = {0.2, 0.8};
  /** Temperature in Kelvin. */
  private static final double TEMPERATURE = 390.0;

  /**
   * Initializes a phase at specified temperature and volume.
   *
   * @param phase the phase
   * @param volume total volume
   * @param moles moles of each component
   */
  private static void setState(PhaseInterface phase, double volume, double... moles) {
    setStateAtTemperature(phase, volume, TEMPERATURE, moles);
  }

  /**
   * Initializes a phase at specified temperature, volume and composition.
   *
   * @param phase the phase
   * @param volume total volume
   * @param temperature temperature in Kelvin
   * @param moles moles of each component
   */
  private static void setStateAtTemperature(PhaseInterface phase, double volume, double temperature, double... moles) {
    double sum = moles[0] + moles[1];
    phase.getComponent(0).setx(moles[0] / sum);
    phase.getComponent(1).setx(moles[1] / sum);
    phase.setConstantPhaseVolume(true);
    phase.calcMolarVolume(false);
    phase.setTemperature(temperature);
    phase.setTotalVolume(volume);
    phase.init(sum, 2, 3, PhaseType.GAS, 1.0);
  }

  /**
   * Returns the derivative of F with respect to the moles of a component.
   *
   * @param phase the phase
   * @param i component number
   * @return the derivative
   */
  private static double dFdN(PhaseInterface phase, int i) {
    return ((ComponentEosInterface) phase.getComponent(i)).dFdN(phase, 2, TEMPERATURE, phase.getPressure());
  }

  /**
   * Compares second derivatives with central differences of the first and with Euler's theorem.
   *
   * @param fluid empty fluid
   * @param first name of the first component
   * @param mixingRule mixing rule number, or a negative number for the UMR mixing rule
   */
  private static void check(SystemInterface fluid, String first, int mixingRule) {
    fluid.addComponent(first, MOLES[0]);
    fluid.addComponent("propane", MOLES[1]);
    if (mixingRule < 0) {
      fluid.setMixingRule("HV", "UNIFAC_UMRPRU");
    } else {
      fluid.setMixingRule(mixingRule);
    }
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    PhaseInterface phase = fluid.getPhase(0);
    setState(phase, 1000.0, MOLES);
    double volume = 4.0 * phase.getB();
    setState(phase, volume, MOLES);
    double[] dV = new double[2];
    double[][] dN = new double[2][2];
    for (int i = 0; i < 2; i++) {
      ComponentEosInterface component = (ComponentEosInterface) phase.getComponent(i);
      dV[i] = component.dFdNdV(phase, 2, TEMPERATURE, phase.getPressure());
      double euler = volume * dV[i];
      for (int j = 0; j < 2; j++) {
        dN[i][j] = component.dFdNdN(j, phase, 2, TEMPERATURE, phase.getPressure());
        euler += MOLES[j] * dN[i][j];
      }
      assertEquals(0.0, euler, 1.0e-7, "Euler's theorem for component " + i);
    }
    double h = 1.0e-4;
    double[] upper = new double[2];
    setState(phase, volume + h, MOLES);
    upper[0] = dFdN(phase, 0);
    upper[1] = dFdN(phase, 1);
    setState(phase, volume - h, MOLES);
    for (int i = 0; i < 2; i++) {
      assertEquals((upper[i] - dFdN(phase, i)) / (2.0 * h), dV[i], 1.0e-6, "dFdNdV " + i);
    }
    h = 1.0e-5;
    for (int j = 0; j < 2; j++) {
      setState(phase, volume, MOLES[0] + (j == 0 ? h : 0.0), MOLES[1] + (j == 1 ? h : 0.0));
      upper[0] = dFdN(phase, 0);
      upper[1] = dFdN(phase, 1);
      setState(phase, volume, MOLES[0] - (j == 0 ? h : 0.0), MOLES[1] - (j == 1 ? h : 0.0));
      for (int i = 0; i < 2; i++) {
        assertEquals((upper[i] - dFdN(phase, i)) / (2.0 * h), dN[i][j], 2.0e-6, "dFdNdN " + i + " " + j);
      }
    }
  }

  @Test
  void srkCpa() {
    check(new SystemSrkCPAstatoil(300.0, 50.0), "methanol", 10);
    check(new SystemSrkCPA(300.0, 50.0), "methanol", 10);
  }

  @Test
  void electrolyteCpa() {
    check(new SystemElectrolyteCPAstatoil(300.0, 50.0), "methanol", 10);
  }

  @Test
  void umrCpa() {
    check(new SystemUMRCPAEoS(300.0, 50.0), "methanol", -1);
  }

  @Test
  void pcSaft() {
    check(new SystemPCSAFT(300.0, 50.0), "ethane", 1);
  }

  /**
   * The reported methane/propane case uses nested numerical derivatives. This finite-difference control is deliberately
   * limited to the reported state and is not an analytic-derivative qualification.
   */
  @Test
  void saftVrMieSecondDerivativeRoundoff() {
    SystemInterface fluid = new SystemSAFTVRMie(330.0, 50.0);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("propane", 0.5);
    fluid.setMixingRule(2);
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    PhaseInterface phase = fluid.getPhase(0);
    setStateAtTemperature(phase, 1000.0, 330.0, 0.5, 0.5);
    double volume = 4.0 * phase.getB();
    setStateAtTemperature(phase, volume, 330.0, 0.5, 0.5);
    assertEquals(volume, phase.getMolarVolume(), 1.0e-9);
    double methaneSelfDerivative = 0.0;
    for (int i = 0; i < 2; i++) {
      ComponentEosInterface component = (ComponentEosInterface) phase.getComponent(i);
      double pressure = phase.getPressure();
      double euler = volume * component.dFdNdV(phase, 2, 330.0, pressure);
      for (int j = 0; j < 2; j++) {
        double derivative = component.dFdNdN(j, phase, 2, 330.0, pressure);
        euler += 0.5 * derivative;
        if (i == 0 && j == 0) {
          methaneSelfDerivative = derivative;
        }
      }
      // The nested derivative is still approximate, so this bound is not the analytic CPA tolerance.
      assertEquals(0.0, euler, 2.0e-3, "SAFT-VR Mie Euler residual for component " + i);
    }
    double h = 1.0e-3;
    setStateAtTemperature(phase, volume, 330.0, 0.5 + h, 0.5);
    double upper = ((ComponentEosInterface) phase.getComponent(0)).dFdN(phase, 2, 330.0, phase.getPressure());
    setStateAtTemperature(phase, volume, 330.0, 0.5 - h, 0.5);
    double lower = ((ComponentEosInterface) phase.getComponent(0)).dFdN(phase, 2, 330.0, phase.getPressure());
    assertEquals((upper - lower) / (2.0 * h), methaneSelfDerivative, 3.0e-3);
  }

  @Test
  void saftVrMieCriticalPointIsNotReportedWithoutConsistentDerivatives() {
    SystemInterface fluid = new SystemSAFTVRMie(330.0, 50.0);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("propane", 0.5);
    fluid.setMixingRule(2);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    assertThrows(UnsupportedOperationException.class, () -> operations.criticalPointFlash());
    assertEquals(330.0, fluid.getTemperature(), 0.0);
    assertEquals(50.0, fluid.getPressure(), 0.0);
  }
}
