package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentModifiedFurstElectrolyteEos;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;

/**
 * Finite-difference audit of the Furst short-range derivatives in the independent Kamps
 * CO2-KCl temperature, salt and loading envelope.
 *
 * <p>This is a numerical-semantics check. It does not fit a coefficient or qualify the
 * physical short-range formulation.</p>
 *
 * @author OpenAI
 * @version 1.0
 */
class FurstShortRangeDerivativeAuditTest {
  private static final double WATER_MOLES_PER_KILOGRAM = 1.0 / 0.01801528;

  /**
   * Checks amount, temperature, volume and Euler closure near the low- and high-KCl
   * Kamps families.
   *
   * @param temperature temperature in kelvin
   * @param pressure total pressure in bara
   * @param kclMolality KCl molality
   * @param co2Molality dissolved-CO2 molality used to construct the single aqueous state
   */
  @ParameterizedTest
  @CsvSource({"313.15, 4.0, 2.0, 0.05", "433.15, 94.0, 4.0, 1.0"})
  void shortRangeDerivativesCloseAcrossKampsEnvelope(double temperature, double pressure,
      double kclMolality, double co2Molality) {
    SystemInterface fluid = fluid(temperature, pressure, kclMolality, co2Molality);
    PhaseModifiedFurstElectrolyteEos phase = phase(fluid);
    byte[] snapshot = SerializationUtils.serialize(fluid);

    int co2 = phase.getComponent("CO2").getComponentNumber();
    int water = phase.getComponent("water").getComponentNumber();
    int potassium = phase.getComponent("K+").getComponentNumber();
    int chloride = phase.getComponent("Cl-").getComponentNumber();

    assertAmountDerivative(snapshot, phase, co2, -1, "CO2");
    assertAmountDerivative(snapshot, phase, water, -1, "water");
    assertAmountDerivative(snapshot, phase, potassium, chloride, "electroneutral KCl");
    assertTemperatureDerivative(snapshot, phase);
    assertVolumeDerivative(snapshot, phase);
    assertEulerIdentity(phase);
  }

  private static SystemInterface fluid(double temperature, double pressure, double kclMolality,
      double co2Molality) {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(temperature, pressure);
    fluid.addComponent("CO2", co2Molality);
    fluid.addComponent("water", WATER_MOLES_PER_KILOGRAM);
    fluid.addComponent("K+", kclMolality);
    fluid.addComponent("Cl-", kclMolality);
    fluid.setMixingRule(10);
    fluid.setForceSinglePhase(PhaseType.AQUEOUS);
    fluid.init(3);
    assertTrue(Double.isFinite(phase(fluid).FSR2()));
    return fluid;
  }

  private static void assertAmountDerivative(byte[] snapshot,
      PhaseModifiedFurstElectrolyteEos reference, int component, int pair, String label) {
    double amount = reference.getComponent(component).getNumberOfMolesInPhase();
    double step = 1.0e-6 * Math.max(1.0, amount);
    double coarse = centeredAmountDifference(snapshot, component, pair, step);
    double fine = centeredAmountDifference(snapshot, component, pair, step / 2.0);
    double analytic = shortRangeAmountDerivative(reference, component);
    if (pair >= 0) {
      analytic += shortRangeAmountDerivative(reference, pair);
    }
    assertDerivative(analytic, coarse, fine, label + " amount derivative");
  }

  private static double centeredAmountDifference(byte[] snapshot, int component, int pair,
      double step) {
    PhaseModifiedFurstElectrolyteEos plus = amountTrial(snapshot, component, pair, step);
    PhaseModifiedFurstElectrolyteEos minus = amountTrial(snapshot, component, pair, -step);
    return (plus.FSR2() - minus.FSR2()) / (2.0 * step);
  }

  private static PhaseModifiedFurstElectrolyteEos amountTrial(byte[] snapshot, int component,
      int pair, double change) {
    SystemInterface trial = SerializationUtils.deserialize(snapshot);
    double volume = phase(trial).getVolume();
    trial.addComponent(component, change, 0);
    if (pair >= 0) {
      trial.addComponent(pair, change, 0);
    }
    trial.initBeta();
    trial.init_x_y();
    return refreshAtVolume(trial, volume);
  }

  private static double shortRangeAmountDerivative(PhaseModifiedFurstElectrolyteEos phase,
      int component) {
    ComponentModifiedFurstElectrolyteEos species =
        (ComponentModifiedFurstElectrolyteEos) phase.getComponent(component);
    return species.dFSR2dN(phase, phase.getNumberOfComponents(), phase.getTemperature(),
        phase.getPressure());
  }

  private static void assertTemperatureDerivative(byte[] snapshot,
      PhaseModifiedFurstElectrolyteEos reference) {
    double step = 0.01;
    double coarse = centeredTemperatureDifference(snapshot, step);
    double fine = centeredTemperatureDifference(snapshot, step / 2.0);
    assertDerivative(reference.dFSR2dT(), coarse, fine, "temperature derivative");
  }

  private static double centeredTemperatureDifference(byte[] snapshot, double step) {
    PhaseModifiedFurstElectrolyteEos plus = temperatureTrial(snapshot, step);
    PhaseModifiedFurstElectrolyteEos minus = temperatureTrial(snapshot, -step);
    return (plus.FSR2() - minus.FSR2()) / (2.0 * step);
  }

  private static PhaseModifiedFurstElectrolyteEos temperatureTrial(byte[] snapshot,
      double change) {
    SystemInterface trial = SerializationUtils.deserialize(snapshot);
    PhaseModifiedFurstElectrolyteEos phase = phase(trial);
    double volume = phase.getVolume();
    trial.setTemperature(trial.getTemperature() + change);
    return refreshAtVolume(trial, volume);
  }

  private static void assertVolumeDerivative(byte[] snapshot,
      PhaseModifiedFurstElectrolyteEos reference) {
    double step = 1.0e-5 * reference.getVolume();
    double coarse = centeredVolumeDifference(snapshot, step);
    double fine = centeredVolumeDifference(snapshot, step / 2.0);
    assertDerivative(reference.dFSR2dV(), coarse, fine, "volume derivative");
  }

  private static double centeredVolumeDifference(byte[] snapshot, double step) {
    SystemInterface plusFluid = SerializationUtils.deserialize(snapshot);
    SystemInterface minusFluid = SerializationUtils.deserialize(snapshot);
    PhaseModifiedFurstElectrolyteEos plus =
        refreshAtVolume(plusFluid, phase(plusFluid).getVolume() + step);
    PhaseModifiedFurstElectrolyteEos minus =
        refreshAtVolume(minusFluid, phase(minusFluid).getVolume() - step);
    return (plus.FSR2() - minus.FSR2()) / (2.0 * step);
  }

  private static void assertEulerIdentity(PhaseModifiedFurstElectrolyteEos phase) {
    double amountContribution = 0.0;
    for (int component = 0; component < phase.getNumberOfComponents(); component++) {
      amountContribution += phase.getComponent(component).getNumberOfMolesInPhase()
          * shortRangeAmountDerivative(phase, component);
    }
    double euler = amountContribution + phase.getVolume() * phase.dFSR2dV();
    assertEquals(phase.FSR2(), euler, 1.0e-10 * Math.max(1.0, Math.abs(phase.FSR2())),
        "short-range Helmholtz Euler identity");
  }

  private static PhaseModifiedFurstElectrolyteEos refreshAtVolume(SystemInterface fluid,
      double volume) {
    PhaseModifiedFurstElectrolyteEos phase = phase(fluid);
    phase.setMolarVolume(volume / phase.getNumberOfMolesInPhase());
    phase.volInit();
    for (int component = 0; component < phase.getNumberOfComponents(); component++) {
      phase.getComponent(component).Finit(phase, phase.getTemperature(), phase.getPressure(),
          fluid.getTotalNumberOfMoles(), 1.0, phase.getNumberOfComponents(), 3);
    }
    return phase;
  }

  private static PhaseModifiedFurstElectrolyteEos phase(SystemInterface fluid) {
    return (PhaseModifiedFurstElectrolyteEos) fluid.getPhase(0);
  }

  private static void assertDerivative(double analytic, double coarse, double fine,
      String label) {
    assertTrue(Double.isFinite(analytic) && Double.isFinite(coarse) && Double.isFinite(fine),
        label + " finite");
    double tolerance = 1.0e-9 + 2.0e-6 * Math.max(Math.abs(analytic), Math.abs(fine));
    assertEquals(fine, coarse, tolerance, label + " step convergence");
    assertEquals(fine, analytic, tolerance, label + " analytic closure");
  }
}
