package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks that the molar-volume iteration of the electrolyte CPA-MM model solves the pressure equation of the current
 * state.
 *
 * <p>
 * The Debye-Hückel and short-range terms enter the volume derivatives through cached quantities. They have to be
 * refreshed at every trial volume; with the values of an earlier call the liquid root was off by up to half the system
 * pressure, the gas root of a brine could not be found and a low-pressure gas/brine flash returned a single aqueous
 * phase.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PhaseElectrolyteCPAMMVolumeRootTest {
  /**
   * Creates a sodium chloride solution in one kilogram of water with the short-range ion-solvent form, whose
   * derivatives several tests of this class check.
   *
   * @param molality sodium chloride molality in mol/kg
   * @return fluid with mixing rule 10 selected
   */
  private static SystemElectrolyteCPAMM brine(double molality) {
    return brine(molality, PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE);
  }

  /**
   * Creates a sodium chloride solution in one kilogram of water.
   *
   * @param molality sodium chloride molality in mol/kg
   * @param model ion-solvent interaction model
   * @return fluid with mixing rule 10 selected
   */
  private static SystemElectrolyteCPAMM brine(double molality, PhaseElectrolyteCPAMM.IonSolventModel model) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 1.0);
    fluid.setIonSolventModel(model);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Na+", molality);
    fluid.addComponent("Cl-", molality);
    fluid.setMixingRule(10);
    return fluid;
  }

  /**
   * Creates a gas and brine mixture.
   *
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @return fluid with mixing rule 10 selected
   */
  private static SystemElectrolyteCPAMM gasAndBrine(double temperature, double pressure) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(temperature, pressure);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("CO2", 2.0);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Cl-", 1.0);
    fluid.setMixingRule(10);
    return fluid;
  }

  /**
   * Evaluates a central fourth-order finite difference in total volume.
   *
   * @param phase phase whose molar volume is perturbed and restored
   * @param relativeStep step relative to the molar volume
   * @param function value to differentiate, evaluated after the phase state has been refreshed
   * @return derivative with respect to total volume in NeqSim volume units
   */
  private static double volumeDerivative(PhaseSrkCPA phase, double relativeStep, PhaseFunction function) {
    double molarVolume = phase.getMolarVolume();
    double step = relativeStep * molarVolume;
    double[] values = new double[5];
    for (int k = -2; k <= 2; k++) {
      phase.setMolarVolume(molarVolume + k * step);
      phase.calcPressure();
      values[k + 2] = function.value();
    }
    phase.setMolarVolume(molarVolume);
    phase.calcPressure();
    return (-values[4] + 8.0 * values[3] - 8.0 * values[1] + values[0])
        / (12.0 * step * phase.getNumberOfMolesInPhase());
  }

  /**
   * Value read from a phase at its current state.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private interface PhaseFunction {
    /**
     * Reads the value.
     *
     * @return current value
     */
    double value();
  }

  /**
   * Checks that the liquid volume returned after a flash satisfies the pressure equation from dilute to concentrated
   * solution. The residual grew with molality and reached 47 percent of the pressure at 3 mol/kg.
   *
   * @throws Exception if the flash fails
   */
  @Test
  void liquidVolumeSatisfiesPressureEquation() throws Exception {
    for (PhaseElectrolyteCPAMM.IonSolventModel model : PhaseElectrolyteCPAMM.IonSolventModel.values()) {
      for (double molality : new double[] {0.1, 1.0, 3.0}) {
        SystemElectrolyteCPAMM fluid = brine(molality, model);
        new ThermodynamicOperations(fluid).TPflash();
        fluid.init(1);
        PhaseSrkCPA phase = (PhaseSrkCPA) fluid.getPhase(0);
        assertEquals(fluid.getPressure(), phase.calcPressure(), 1.0e-6 * fluid.getPressure(),
            "Pressure equation at " + molality + " mol/kg with " + model);
      }
    }
  }

  /**
   * Checks the second and third volume derivative of the Helmholtz function, and of the short-range term alone, against
   * finite differences. The short-range term returned zero for both.
   *
   * @throws Exception if the flash fails
   */
  @Test
  void volumeDerivativesAgreeWithFiniteDifferences() throws Exception {
    SystemElectrolyteCPAMM fluid = brine(1.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    final PhaseElectrolyteCPAMM phase = (PhaseElectrolyteCPAMM) fluid.getPhase(0);

    double second = volumeDerivative(phase, 1.0e-4, new PhaseFunction() {
      @Override
      public double value() {
        return phase.dFdV();
      }
    });
    double third = volumeDerivative(phase, 1.0e-4, new PhaseFunction() {
      @Override
      public double value() {
        return phase.dFdVdV();
      }
    });
    double shortRangeSecond = volumeDerivative(phase, 1.0e-4, new PhaseFunction() {
      @Override
      public double value() {
        return phase.dFShortRangedV();
      }
    });
    double shortRangeThird = volumeDerivative(phase, 1.0e-4, new PhaseFunction() {
      @Override
      public double value() {
        return phase.dFShortRangedVdV();
      }
    });

    assertEquals(second, phase.dFdVdV(), 1.0e-6 * Math.abs(second), "Second volume derivative");
    assertEquals(third, phase.dFdVdVdV(), 1.0e-6 * Math.abs(third), "Third volume derivative");
    assertTrue(Math.abs(shortRangeSecond) > 1.0e-4, "Short-range term must contribute at 1 mol/kg");
    assertEquals(shortRangeSecond, phase.dFShortRangedVdV(), 1.0e-6 * Math.abs(shortRangeSecond),
        "Short-range second volume derivative");
    assertEquals(shortRangeThird, phase.dFShortRangedVdVdV(), 1.0e-6 * Math.abs(shortRangeThird),
        "Short-range third volume derivative");
  }

  /**
   * Checks that the state built for a trial volume of the iteration reproduces the complete Debye-Hückel state.
   *
   * @throws Exception if the flash fails
   */
  @Test
  void volumeOnlyDebyeHuckelStateMatchesCompleteState() throws Exception {
    SystemElectrolyteCPAMM fluid = brine(1.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    PhaseElectrolyteCPAMM phase = (PhaseElectrolyteCPAMM) fluid.getPhase(0);
    double molarVolume = phase.getMolarVolume();
    DebyeHuckelDerivativeState.VolumeBasis basis = new DebyeHuckelDerivativeState.VolumeBasis(phase);

    for (double factor : new double[] {0.9, 1.0, 1.5, 300.0}) {
      phase.setMolarVolume(factor * molarVolume);
      DebyeHuckelDerivativeState complete = new DebyeHuckelDerivativeState(phase);
      DebyeHuckelDerivativeState volumeOnly = new DebyeHuckelDerivativeState(basis,
          phase.getMolarVolume() * phase.getNumberOfMolesInPhase() * 1.0e-5);
      String state = " at " + factor + " times the liquid volume";
      assertTrue(complete.getValue() < 0.0, "Debye-Hückel term must be active" + state);
      assertEquals(complete.getValue(), volumeOnly.getValue(), 1.0e-12 * Math.abs(complete.getValue()),
          "Value" + state);
      assertEquals(complete.getDV(), volumeOnly.getDV(), 1.0e-12 * Math.abs(complete.getDV()), "dV" + state);
      assertEquals(complete.getDVV(), volumeOnly.getDVV(), 1.0e-12 * Math.abs(complete.getDVV()), "dVV" + state);
      assertEquals(complete.getDVVV(), volumeOnly.getDVVV(), 1.0e-12 * Math.abs(complete.getDVVV()), "dVVV" + state);
    }
    phase.setMolarVolume(molarVolume);
  }

  /**
   * Checks that a gas phase is found for methane and CO2 over brine at 20 bara, and that the result does not depend on
   * the state the fluid was flashed at before. A fresh fluid returned a single aqueous phase holding all the gas.
   *
   * @throws Exception if a flash fails
   */
  @Test
  void lowPressureGasBrineFlashFindsGasPhaseIndependentOfHistory() throws Exception {
    SystemElectrolyteCPAMM fresh = gasAndBrine(300.0, 20.0);
    new ThermodynamicOperations(fresh).TPflash();
    assertEquals(2, fresh.getNumberOfPhases(), "Gas and aqueous phase");
    assertTrue(fresh.hasPhaseType(PhaseType.GAS), "Gas phase present");
    assertTrue(fresh.hasPhaseType(PhaseType.AQUEOUS), "Aqueous phase present");
    double gasFraction = fresh.getBeta(fresh.getPhaseNumberOfPhase(PhaseType.GAS));
    assertEquals(7.0 / 63.508, gasFraction, 0.01, "Nearly all methane and CO2 stay in the gas");
    assertTrue(fresh.getPhase(PhaseType.AQUEOUS).getComponent("CO2").getx() < 0.01, "CO2 solubility at 20 bara");

    SystemElectrolyteCPAMM reused = gasAndBrine(313.15, 50.0);
    ThermodynamicOperations operations = new ThermodynamicOperations(reused);
    operations.TPflash();
    reused.setTemperature(300.0);
    reused.setPressure(20.0);
    operations.TPflash();
    assertEquals(2, reused.getNumberOfPhases(), "Gas and aqueous phase after an earlier flash");
    assertEquals(gasFraction, reused.getBeta(reused.getPhaseNumberOfPhase(PhaseType.GAS)), 1.0e-8,
        "Gas fraction independent of the earlier state");
  }

  /**
   * Evaluates a central fourth-order finite difference in temperature at fixed volume and amounts.
   *
   * @param phase phase whose temperature is perturbed and restored
   * @param step temperature step in kelvin
   * @param function value to differentiate, evaluated after the electrolyte state has been refreshed
   * @return derivative with respect to temperature
   */
  private static double temperatureDerivative(PhaseElectrolyteCPAMM phase, double step, PhaseFunction function) {
    double temperature = phase.getTemperature();
    double[] values = new double[5];
    for (int k = -2; k <= 2; k++) {
      phase.setTemperature(temperature + k * step);
      phase.initElectrolyteProperties();
      values[k + 2] = function.value();
    }
    phase.setTemperature(temperature);
    phase.initElectrolyteProperties();
    return (-values[4] + 8.0 * values[3] - 8.0 * values[1] + values[0]) / (12.0 * step);
  }

  /**
   * Checks the temperature derivatives of the short-range term against finite differences. The second temperature
   * derivative was the approximation 2F/T², which drops the temperature dependence of the ion-solvent energy, and the
   * mixed temperature-volume derivative returned zero.
   *
   * @throws Exception if the flash fails
   */
  @Test
  void shortRangeTemperatureDerivativesAgreeWithFiniteDifferences() throws Exception {
    SystemElectrolyteCPAMM fluid = brine(1.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);
    final PhaseElectrolyteCPAMM phase = (PhaseElectrolyteCPAMM) fluid.getPhase(0);

    double first = temperatureDerivative(phase, 0.01, new PhaseFunction() {
      @Override
      public double value() {
        return phase.FShortRange();
      }
    });
    double second = temperatureDerivative(phase, 0.01, new PhaseFunction() {
      @Override
      public double value() {
        return phase.dFShortRangedT();
      }
    });
    double mixed = temperatureDerivative(phase, 0.01, new PhaseFunction() {
      @Override
      public double value() {
        return phase.dFShortRangedV();
      }
    });

    assertTrue(Math.abs(first) > 1.0e-3, "Short-range term must depend on temperature at 1 mol/kg");
    assertEquals(first, phase.dFShortRangedT(), 1.0e-7 * Math.abs(first), "Short-range dF/dT");
    assertEquals(second, phase.dFShortRangedTdT(), 1.0e-6 * Math.abs(second), "Short-range d2F/dT2");
    assertTrue(Math.abs(mixed) > 1.0e-7, "Short-range pressure term must depend on temperature");
    assertEquals(mixed, phase.dFShortRangedTdV(), 1.0e-6 * Math.abs(mixed), "Short-range d2F/dTdV");
  }

  /**
   * Checks that the pressure of SRK-CPA at a volume changed since the last call uses the association strength of that
   * volume. A second call, which found the strength already refreshed, gave another pressure.
   *
   * @throws Exception if the flash fails
   */
  @Test
  void calcPressureUsesAssociationStrengthOfCurrentVolume() throws Exception {
    SystemInterface water = new SystemSrkCPAstatoil(298.15, 1.0);
    water.addComponent("water", 1.0);
    water.setMixingRule(10);
    new ThermodynamicOperations(water).TPflash();
    water.init(1);
    PhaseSrkCPA phase = (PhaseSrkCPA) water.getPhase(0);
    double molarVolume = phase.getMolarVolume();

    phase.setMolarVolume(0.999 * molarVolume);
    double first = phase.calcPressure();
    double second = phase.calcPressure();
    assertTrue(first > 5.0, "A liquid compressed by 0.1 percent is above the system pressure");
    assertEquals(second, first, 1.0e-9 * Math.abs(second), "Pressure at a changed volume");
    phase.setMolarVolume(molarVolume);
  }
}
