package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemNRTL;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemVanLaarActivitySRK;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * PH flash on the adiabatic mixing line between a sales gas at 30 °C and ethane at 5 °C, which passes close to the
 * critical point of the mixture. See EvenSol/NeqSim-Colab issue 1144. The gas composition is the invented one of the
 * issue.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PHflashNearCriticalTest {
  private static final String[] COMPONENTS = {"methane", "ethane", "propane", "n-butane", "nitrogen", "CO2"};
  private static final double[] SALES_GAS = {0.86, 0.075, 0.035, 0.01, 0.01, 0.01};
  private static final double[] ETHANE = {0.0, 1.0, 0.0, 0.0, 0.0, 0.0};
  private static final double GAS_TEMPERATURE = 303.15;
  private static final double ETHANE_TEMPERATURE = 278.15;

  /**
   * Create a fluid and flash it at temperature and pressure.
   *
   * @param model SRK or PR
   * @param moles amount of each component in mol
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param multiPhaseCheck whether to look for more than two phases
   * @return flashed fluid with enthalpy
   */
  private static SystemInterface flashed(String model, double[] moles, double temperature, double pressure,
      boolean multiPhaseCheck) {
    SystemInterface fluid = "PR".equals(model) ? new SystemPrEos(temperature, pressure)
        : new SystemSrkEos(temperature, pressure);
    for (int i = 0; i < COMPONENTS.length; i++) {
      if (moles[i] > 0.0) {
        fluid.addComponent(COMPONENTS[i], moles[i]);
      }
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(multiPhaseCheck);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(2);
    return fluid;
  }

  /**
   * Mix the two fluids without heat exchange and check the state that the PH flash returns.
   *
   * @param model SRK or PR
   * @param pressure pressure in bara
   * @param ethaneFraction mass fraction of added ethane in the mixture
   * @param multiPhaseCheck whether to look for more than two phases
   * @param expectedTemperature temperature in K from an independent search. Bisection on the enthalpy of separate TP
   * flashes, except for 70 bara and mass fraction 0.6. A separate flash stops there before equilibrium, and the value
   * comes from TP flashes that follow the stable split in steps of 0.002 K.
   */
  @ParameterizedTest
  @CsvSource({"SRK, 50.0, 0.80, true, 274.8648", "SRK, 65.0, 0.60, true, 273.0241", "SRK, 65.0, 0.70, true, 277.2978",
      "SRK, 70.0, 0.60, true, 275.2744", "SRK, 70.0, 0.54, true, 273.3288", "SRK, 45.0, 0.82, false, 272.9202",
      "SRK, 55.0, 0.74, false, 274.1785", "SRK, 55.0, 0.78, false, 276.5687", "PR, 55.0, 0.78, true, 276.5775",
      "PR, 65.0, 0.66, false, 275.2720", "PR, 65.0, 0.70, false, 277.1767"})
  void adiabaticMixingLineCloses(String model, double pressure, double ethaneFraction, boolean multiPhaseCheck,
      double expectedTemperature) {
    SystemInterface gas = flashed(model, SALES_GAS, GAS_TEMPERATURE, pressure, multiPhaseCheck);
    SystemInterface ethane = flashed(model, ETHANE, ETHANE_TEMPERATURE, pressure, multiPhaseCheck);
    double gasMass = (1.0 - ethaneFraction) / gas.getMass("kg");
    double ethaneMass = ethaneFraction / ethane.getMass("kg");
    double[] moles = new double[COMPONENTS.length];
    for (int i = 0; i < moles.length; i++) {
      moles[i] = gasMass * SALES_GAS[i] + ethaneMass * ETHANE[i];
    }
    double enthalpy = gasMass * gas.getEnthalpy() + ethaneMass * ethane.getEnthalpy();
    double start = (1.0 - ethaneFraction) * GAS_TEMPERATURE + ethaneFraction * ETHANE_TEMPERATURE;
    SystemInterface mixture = flashed(model, moles, start, pressure, multiPhaseCheck);
    boolean warmStart = ThermodynamicModelSettings.isUseWarmStartKValues();

    PHflash flash = new PHflash(mixture, enthalpy, 0);
    flash.run();

    assertEquals(expectedTemperature, mixture.getTemperature(), 2.0e-3);
    assertEquals(enthalpy, mixture.getEnthalpy(), 1.0e-7 * Math.abs(enthalpy));
    assertEquals(2, mixture.getNumberOfPhases());
    assertTrue(PHflashRecovery.isEquilibrated(mixture), "The phases must have equal fugacities");
    assertFalse(PHflashRecovery.hasOneDistinctPhase(mixture), "The phases must be different");
    SystemInterface independent = flashed(model, moles, mixture.getTemperature(), pressure, multiPhaseCheck);
    assertTrue(mixture.getGibbsEnergy() <= independent.getGibbsEnergy() + 1.0e-4,
        "A separate TP flash must not find a more stable state");
    assertTrue(flash.getLastIterationCount() < 60, "iterations " + flash.getLastIterationCount());
    assertEquals(warmStart, ThermodynamicModelSettings.isUseWarmStartKValues());
  }

  /** The mixer uses the PH flash, so a near-critical blend must give a closed energy balance. */
  @Test
  void mixerClosesEnergyBalanceNearCriticalPoint() {
    Stream gas = new Stream("gas", flashed("SRK", SALES_GAS, GAS_TEMPERATURE, 65.0, true));
    gas.setFlowRate(3000.0, "kg/hr");
    gas.run();
    Stream ethane = new Stream("ethane", flashed("SRK", ETHANE, ETHANE_TEMPERATURE, 65.0, true));
    ethane.setFlowRate(7000.0, "kg/hr");
    ethane.run();
    Mixer mixer = new Mixer("quill");
    mixer.addStream(gas);
    mixer.addStream(ethane);
    mixer.run();

    SystemInterface outlet = mixer.getOutletStream().getThermoSystem();
    double inletEnthalpy = gas.getThermoSystem().getEnthalpy() + ethane.getThermoSystem().getEnthalpy();
    assertEquals(inletEnthalpy, outlet.getEnthalpy(), 1.0e-6 * Math.abs(inletEnthalpy));
    assertEquals(277.2978, outlet.getTemperature(), 2.0e-3);
  }

  /** A mixture far from its critical point must not need the second attempt. */
  @Test
  void ordinaryMixtureKeepsFastIteration() {
    SystemInterface fluid = flashed("SRK", SALES_GAS, 250.0, 40.0, false);
    double enthalpy = fluid.getEnthalpy();
    fluid.setTemperature(280.0);
    PHflash flash = new PHflash(fluid, enthalpy, 0);
    flash.run();
    assertEquals(250.0, fluid.getTemperature(), 1.0e-5);
    assertTrue(flash.getLastIterationCount() < 15, "iterations " + flash.getLastIterationCount());
  }

  /** An enthalpy without a solution must fail, and must not leave the K-value policy changed. */
  @Test
  void impossibleEnthalpyIsNotAccepted() {
    SystemInterface fluid = flashed("SRK", SALES_GAS, 280.0, 50.0, false);
    boolean warmStart = ThermodynamicModelSettings.isUseWarmStartKValues();
    assertFalse(new PHflashRecovery(fluid, () -> 0.01).solve());
    assertFalse(new PHflashRecovery(fluid, () -> Double.NaN).solve());
    assertEquals(warmStart, ThermodynamicModelSettings.isUseWarmStartKValues());
  }

  /** An enthalpy that jumps over the specification has no solution and must end without using all trials. */
  @Test
  void enthalpyJumpIsNotAccepted() {
    SystemInterface fluid = flashed("SRK", SALES_GAS, 280.0, 50.0, false);
    assertFalse(new PHflashRecovery(fluid, () -> fluid.getTemperature() < 275.3 ? -0.01 : 0.02).solve());
    assertEquals(275.3, fluid.getTemperature(), 1.0e-6);
  }

  /** The recovery is limited to neutral SRK and PR mixtures of fluid phases. */
  @Test
  void unsupportedFluidsKeepOrdinaryIteration() {
    assertTrue(PHflashRecovery.supports(flashed("PR", SALES_GAS, 280.0, 50.0, true)));
    assertFalse(PHflashRecovery.supports(flashed("SRK", ETHANE, 280.0, 50.0, false)), "pure fluid");
    SystemInterface associating = new SystemSrkCPAstatoil(300.0, 50.0);
    associating.addComponent("methane", 0.9);
    associating.addComponent("water", 0.1);
    associating.setMixingRule(10);
    assertFalse(PHflashRecovery.supports(associating), "association model");
    SystemInterface solids = flashed("SRK", SALES_GAS, 280.0, 50.0, false);
    solids.setSolidPhaseCheck("CO2");
    assertFalse(PHflashRecovery.supports(solids), "solid phase");
  }

  /** A cubic vapour phase does not qualify an EOS-GE system for cubic-only recovery. */
  @Test
  void eosGeModelsKeepTheirOwnEquilibriumAcceptance() {
    SystemInterface acid = new SystemVanLaarActivitySRK(273.15, 1.0);
    acid.addComponent("CO2", 10.0);
    acid.addComponent("water", 0.70);
    acid.addComponent("nitric acid", 0.15);
    acid.addComponent("sulfuric acid", 0.15);
    acid.createDatabase(true);
    acid.setMixingRule("classic");
    assertFalse(PHflashRecovery.supports(acid), "direct gamma-phi");
    new ThermodynamicOperations(acid).TPflash();
    assertFalse(PHflashRecovery.supports(acid), "flashed gamma-phi");

    SystemNRTL hybrid = new SystemNRTL(300.0, 10.0);
    hybrid.addComponent("methane", 0.9);
    hybrid.addComponent("water", 0.1);
    hybrid.setMixingRule("classic");
    hybrid.enableHybridEosGeFlash();
    assertFalse(PHflashRecovery.supports(hybrid), "hybrid EOS-GE");
  }

  /** Two phases with different fugacities are not an equilibrium, and two equal phases are one phase. */
  @Test
  void equilibriumTestRejectsUnfinishedSplit() {
    SystemInterface split = flashed("SRK", SALES_GAS, 220.0, 40.0, false);
    assertEquals(2, split.getNumberOfPhases());
    assertTrue(PHflashRecovery.isEquilibrated(split));
    assertFalse(PHflashRecovery.hasOneDistinctPhase(split));

    split.setTemperature(221.0);
    split.init(1);
    assertFalse(PHflashRecovery.isEquilibrated(split), "The compositions belong to another temperature");

    for (int i = 0; i < COMPONENTS.length; i++) {
      split.getPhase(0).getComponent(i).setx(split.getPhase(0).getComponent(i).getz());
      split.getPhase(1).getComponent(i).setx(split.getPhase(0).getComponent(i).getz());
    }
    assertTrue(PHflashRecovery.hasOneDistinctPhase(split));
  }

  /** A trace of a vanishing phase at a dew point is one phase, although its fugacities need not match. */
  @Test
  void traceOfVanishingPhaseIsNotRejected() {
    SystemInterface split = flashed("SRK", SALES_GAS, 220.0, 40.0, false);
    split.setTemperature(221.0);
    split.init(1);
    assertFalse(PHflashRecovery.isEquilibrated(split));
    split.setBeta(0, 1.0 - 1.0e-12);
    split.setBeta(1, 1.0e-12);
    assertTrue(PHflashRecovery.isEquilibrated(split));
    assertTrue(PHflashRecovery.hasOneDistinctPhase(split));
  }

  /** A residual that never closes must still end in the documented exception. */
  @Test
  void failedRecoveryKeepsConvergenceException() {
    PHflash flash = new PHflash(flashed("SRK", SALES_GAS, 280.0, 50.0, false), 1.0, 0) {
      private static final long serialVersionUID = 1000L;

      /** {@inheritDoc} */
      @Override
      public double calcdQdT() {
        return 0.01;
      }
    };
    PHflash.ConvergenceException failure = assertThrows(PHflash.ConvergenceException.class, flash::solveQ);
    assertTrue(failure.getMessage().contains("relative enthalpy residual = 0.01"), failure.getMessage());
  }
}
