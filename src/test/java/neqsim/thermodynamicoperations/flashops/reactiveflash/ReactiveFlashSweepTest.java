package neqsim.thermodynamicoperations.flashops.reactiveflash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermodynamicoperations.flashops.TPflash;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PhaseEos;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Solves random reactive electrolyte feeds and checks each converged state without using the solver.
 *
 * @author NeqSim
 * @version 1.0
 */
class ReactiveFlashSweepTest extends neqsim.NeqSimTest {
  /**
   * Create a fluid with its product species.
   *
   * @param model Furst, CPA or Pitzer
   * @param declared whether the reactions of the database define equilibrium
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param feed alternating component names and amounts in mol
   * @return fluid ready for a flash
   */
  private static SystemInterface create(String model, boolean declared, double temperature, double pressure,
      Object... feed) {
    SystemInterface fluid = "Furst".equals(model) ? new SystemFurstElectrolyteEos(temperature, pressure)
        : "Pitzer".equals(model) ? new SystemPitzer(temperature, pressure)
            : new SystemElectrolyteCPAstatoil(temperature, pressure);
    for (int i = 0; i < feed.length; i += 2) {
      fluid.addComponent((String) feed[i], ((Number) feed[i + 1]).doubleValue());
    }
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule("Furst".equals(model) ? 4 : 10);
    fluid.setMultiPhaseCheck(true);
    fluid.isChemicalSystem(declared);
    return fluid;
  }

  /**
   * Draw a feed with water, CO2 and, by chance, methane, heptane, salt and caustic.
   *
   * @param random random source
   * @return alternating component names and amounts in mol
   */
  private static Object[] drawFeed(Random random) {
    double water = 0.2 + 10.0 * random.nextDouble();
    double salt = random.nextInt(4) == 0 ? 0.0 : 0.05 * water * random.nextDouble();
    double caustic = random.nextInt(4) == 0 ? 0.02 * water * random.nextDouble() : 0.0;
    List<Object> feed = new ArrayList<Object>();
    add(feed, "water", water);
    add(feed, "CO2", Math.pow(10.0, -4.0 + 4.3 * random.nextDouble()));
    add(feed, "methane", random.nextInt(4) == 0 ? 0.0 : Math.pow(10.0, -2.0 + 3.0 * random.nextDouble()));
    add(feed, "n-heptane", random.nextInt(3) == 0 ? random.nextDouble() : 0.0);
    add(feed, "Na+", salt + caustic);
    add(feed, "Cl-", salt);
    add(feed, "OH-", caustic);
    return feed.toArray();
  }

  /**
   * Add a component that is present.
   *
   * @param feed feed description
   * @param name component name
   * @param moles amount in mol
   */
  private static void add(List<Object> feed, String name, double moles) {
    if (moles > 0.0) {
      feed.add(name);
      feed.add(moles);
    }
  }

  /**
   * Check phase fractions, elements, charge, neutral fugacities and declared constants of a state.
   *
   * @param fluid flashed fluid
   * @param formula balances of the fluid
   * @param balance element and charge amounts of the feed
   * @param label case description
   */
  private static void verify(SystemInterface fluid, FormulaMatrix formula, double[] balance, String label) {
    int count = fluid.getNumberOfComponents();
    double[] moles = new double[count];
    double total = 0.0;
    double fractions = 0.0;
    for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
      fractions += fluid.getBeta(j);
      for (int i = 0; i < count; i++) {
        moles[i] += fluid.getPhase(j).getComponent(i).getNumberOfMolesInPhase();
        total += fluid.getPhase(j).getComponent(i).getNumberOfMolesInPhase();
      }
    }
    assertEquals(1.0, fractions, 1.0e-8, label);
    for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
      if (fluid.getPhase(j) instanceof PhaseEos) {
        double pressure = ((PhaseEos) fluid.getPhase(j)).calcPressure();
        assertEquals(1.0, pressure / fluid.getPressure(), 1.0e-5, label + " volume root of phase " + j);
      }
    }
    double[] held = formula.computeElementVector(moles);
    for (int k = 0; k < balance.length; k++) {
      assertEquals(balance[k], held[k], 1.0e-6 * total, label + " " + formula.getElementNames()[k]);
    }
    for (int i = 0; i < count; i++) {
      double reference = Double.NaN;
      for (int j = 0; j < fluid.getNumberOfPhases() && !formula.isIon(i); j++) {
        double x = fluid.getPhase(j).getComponent(i).getx();
        if (x < 1.0e-14) {
          continue;
        }
        double potential = Math.log(x) + fluid.getPhase(j).getComponent(i).getLogFugacityCoefficient();
        reference = Double.isNaN(reference) ? potential : reference;
        assertEquals(reference, potential, 1.0e-3, label + " fugacity of " + formula.getComponentNames()[i]);
      }
    }
    if (fluid.isChemicalSystem() && fluid.hasPhaseType("aqueous")) {
      assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 1.0e-5, label);
    }
  }

  /**
   * Nearly all feeds must converge, and every converged state must be a true equilibrium.
   *
   * @param model fluid model
   * @param declared whether declared constants define equilibrium
   */
  @ParameterizedTest
  @CsvSource({"Furst,true", "Furst,false", "CPA,true", "CPA,false", "Pitzer,true"})
  void convergedStatesAreEquilibria(String model, boolean declared) {
    Random random = new Random(6305);
    int converged = 0;
    for (int sample = 0; sample < 25; sample++) {
      double temperature = 278.0 + 115.0 * random.nextDouble();
      double pressure = Math.exp(Math.log(200.0) * random.nextDouble());
      Object[] feed = drawFeed(random);
      SystemInterface fluid = create(model, declared, temperature, pressure, feed);
      FormulaMatrix formula = new FormulaMatrix(fluid);
      double[] moles = new double[fluid.getNumberOfComponents()];
      for (int i = 0; i < moles.length; i++) {
        moles[i] = fluid.getComponent(i).getNumberOfmoles();
      }
      double[] balance = formula.computeElementVector(moles);
      ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
      flash.run();
      if (flash.isConverged()) {
        converged++;
        verify(fluid, formula, balance,
            model + " " + temperature + " K " + pressure + " bara " + java.util.Arrays.toString(feed));
      }
    }
    assertTrue(converged >= 23, "Only " + converged + " of 25 feeds converged");
  }

  /** The ordinary flash loses the salt of this feed. The reactive flash must not depend on it. */
  @Test
  void sourBrineKeepsItsSalt() {
    SystemInterface fluid = create("CPA", true, 313.15, 20.0, "methane", 7.0, "CO2", 0.3, "H2S", 0.1, "water", 3.0,
        "Na+", 0.05, "Cl-", 0.05);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(0.05, fluid.getPhase("aqueous").getComponent("Na+").getNumberOfMolesInPhase(), 1.0e-8);
  }

  /** A gas that takes up all water holds no ions, so it must be accepted as a gas without a forced liquid. */
  @Test
  void evaporatedWaterGivesOneGas() {
    SystemInterface fluid = create("CPA", true, 374.5, 1.91, "water", 6.9, "CO2", 0.0074, "methane", 9.86);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(1, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType("gas"));
  }

  /** A model without enthalpy and entropy for its ion activities must refuse an energy flash. */
  @Test
  void energyFlashNeedsMatchingEnthalpy() {
    SystemInterface fluid = create("Pitzer", true, 303.15, 14.0, "methane", 7.0, "CO2", 0.5, "water", 2.3, "Na+", 0.1,
        "Cl-", 0.1);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.reactiveTPflash();
    fluid.init(2);
    ReactiveMultiphasePHflash flash = new ReactiveMultiphasePHflash(fluid, fluid.getEnthalpy());
    flash.run();
    assertFalse(flash.isConverged());
  }

  /** A copy must keep reactions frozen when the original has them frozen. */
  @Test
  void cloneKeepsReactionsFrozen() {
    SystemInterface fluid = create("Furst", false, 303.15, 5.0, "CO2", 0.1, "water", 10.0);
    assertFalse(fluid.clone().isChemicalSystem());
    fluid.isChemicalSystem(true);
    assertTrue(fluid.clone().isChemicalSystem());
  }

  /** The carbonate ion has ln(phi) near -745 at low temperature, where the coefficient itself underflows to zero. */
  @Test
  void logarithmicFugacityDoesNotUnderflow() {
    SystemInterface fluid = create("Furst", false, 278.4, 61.46, "CO2", 0.001, "water", 5.0);
    double[] reference = fluid.createReactionStandardState(new FormulaMatrix(fluid).getReactiveSpecies())
        .getLogReferenceFugacities();
    for (double value : reference) {
      assertTrue(Double.isFinite(value));
    }
    double warmer = create("Furst", false, 280.0, 61.46, "CO2", 0.001, "water", 5.0)
        .createReactionStandardState(new FormulaMatrix(fluid).getReactiveSpecies()).getLogReferenceFugacities()[5];
    assertEquals(warmer, reference[5], 6.0);
  }

  /**
   * Solve a fluid and return the overall amounts it should still hold.
   *
   * @param fluid fluid with its feed
   * @return overall amounts in mol before the flash
   */
  private static double[] readFeed(SystemInterface fluid) {
    double[] moles = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < moles.length; i++) {
      moles[i] = fluid.getComponent(i).getNumberOfmoles();
    }
    return moles;
  }

  /**
   * Check the phase inventory and caloric state without reinitializing the fluid.
   *
   * @param fluid returned feed
   * @param feed original component amounts in mol
   */
  private static void assertRestoredFeed(SystemInterface fluid, double[] feed) {
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(1.0, fluid.getBeta(0), 1.0e-14);
    double total = 0.0;
    for (int i = 0; i < feed.length; i++) {
      total += feed[i];
      assertEquals(feed[i], fluid.getPhase(0).getComponent(i).getNumberOfMolesInPhase(), 1.0e-12 * (1.0 + feed[i]));
    }
    assertEquals(total, fluid.getTotalNumberOfMoles(), 1.0e-12 * total);
    assertEquals(total, fluid.getPhase(0).getNumberOfMolesInPhase(), 1.0e-12 * total);
    assertTrue(Double.isFinite(fluid.getEnthalpy()));
    assertTrue(Double.isFinite(fluid.getEntropy()));
  }

  /** Recover the CPA equilibrium from a starting temperature above the brine boiling point. */
  @Test
  void hotCpaEnergySearch() {
    SystemInterface base = create("CPA", true, 340.0, 1.013, "CO2", 0.05, "water", 10.0, "Na+", 0.05, "Cl-", 0.05);
    ReactiveMultiphaseTPflash initial = new ReactiveMultiphaseTPflash(base);
    initial.run();
    assertTrue(initial.isConverged(), initial.getFailureReason());
    base.init(2);
    for (boolean useEntropy : new boolean[] {false, true}) {
      SystemInterface fluid = base.clone();
      fluid.setTemperature(390.0);
      ReactiveMultiphasePHflash flash = new ReactiveMultiphasePHflash(fluid, base.getEnthalpy());
      if (useEntropy) {
        flash.setEntropySpec(base.getEntropy());
      }
      flash.run();
      assertTrue(flash.isConverged());
      assertEquals(340.0, fluid.getTemperature(), 1.0e-3);
      assertEquals(base.getBeta(0), fluid.getBeta(0), 1.0e-7);
    }
  }

  /** Dissociating water must not expel a trace of dissolved methane into a new gas phase. */
  @Test
  void waterDissociationKeepsTraceMethaneDissolved() {
    SystemPitzer fluid = (SystemPitzer) create("Pitzer", true, 298.15, 1.013, "water", 10.0, "methane", 1.0e-8);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged(), flash.getFailureReason());
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(PhaseType.AQUEOUS, fluid.getPhase(0).getType());
    assertEquals(1.0e-8, fluid.getPhase(0).getComponent("methane").getNumberOfMolesInPhase(), 1.0e-15);
    assertEquals(neqsim.thermo.phase.PitzerGasSolubilityDiagnostic.HenryReference.IAPWS_WATER_SATURATION,
        fluid.getGasSolubilityDiagnostic("methane").getHenryReference());
  }

  /** A less unstable aqueous trial cannot displace a stronger gas trial or change its root. */
  @Test
  void aqueousTrialRespectsMostUnstableRoot() {
    SystemInterface fluid = create("Pitzer", true, 320.0, 40.0, "water", 10.0, "methane", 1.0);
    ReactiveStabilityAnalysis stability = new ReactiveStabilityAnalysis(fluid, new FormulaMatrix(fluid));
    stability.setEquilibrated(true);
    double[] gas = {0.1, 0.9};
    double[] liquid = {0.9, 0.1};
    stability.recordUnstableTrial(gas, PhaseType.GAS, -0.2);
    stability.recordUnstableTrial(liquid, PhaseType.LIQUID, -0.1);
    assertEquals(PhaseType.GAS, stability.getMostUnstableRoot());
    assertEquals(-0.2, stability.getTpdValues().get(0), 1.0e-14);
    assertEquals(0.1, stability.getUnstableTrialCompositions().get(0)[0], 1.0e-14);
    stability.recordUnstableTrial(liquid, PhaseType.LIQUID, -0.3);
    assertEquals(PhaseType.LIQUID, stability.getMostUnstableRoot());
    assertEquals(-0.3, stability.getTpdValues().get(0), 1.0e-14);
  }

  /** A hot, unsolved CPA trial must not corrupt the next temperature trial. */
  @Test
  void hotCpaTrialCanBeRetried() {
    SystemInterface base = create("CPA", true, 340.0, 1.013, "CO2", 0.05, "water", 10.0, "Na+", 0.05, "Cl-", 0.05);
    ReactiveMultiphaseTPflash initial = new ReactiveMultiphaseTPflash(base);
    initial.run();
    assertTrue(initial.isConverged(), initial.getFailureReason());
    assertEquals(2, base.getNumberOfPhases());
    base.init(2);
    SystemInterface retry = base.clone();
    double[] feed = readFeed(retry);
    retry.setTemperature(390.0);
    ReactiveMultiphaseTPflash hot = new ReactiveMultiphaseTPflash(retry);
    hot.run();
    assertFalse(hot.isConverged());
    assertRestoredFeed(retry, feed);

    SystemInterface fresh = base.clone();
    for (SystemInterface fluid : new SystemInterface[] {fresh, retry}) {
      fluid.setTemperature(370.0);
      ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
      flash.run();
      assertTrue(flash.isConverged(), flash.getFailureReason());
      fluid.init(2);
    }
    assertEquals(fresh.getNumberOfPhases(), retry.getNumberOfPhases());
    assertEquals(fresh.getBeta(0), retry.getBeta(0), 1.0e-7);
    assertEquals(fresh.getEnthalpy(), retry.getEnthalpy(), 1.0e-2);
  }

  /**
   * All water of this brine evaporates, so no phase can hold the salt. The failed flash must leave the feed, because
   * the next flash would otherwise converge for another feed.
   */
  @Test
  void failedFlashKeepsTheFeed() {
    SystemInterface fluid = create("Furst", true, 387.507, 1.0295, "water", 6.341, "CO2", 0.235, "methane", 0.0447,
        "Na+", 0.0073, "Cl-", 0.0073);
    double[] feed = readFeed(fluid);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertFalse(flash.isConverged());
    assertFalse(flash.getFailureReason().isEmpty());
    assertEquals(ReactiveStabilityStatus.NOT_TESTED, flash.getStabilityStatus());
    assertRestoredFeed(fluid, feed);
    for (int i = 0; i < feed.length; i++) {
      assertEquals(feed[i], fluid.getComponent(i).getNumberOfmoles(), 1.0e-12 * (1.0 + feed[i]));
    }

    fluid.setTemperature(310.0);
    FormulaMatrix formula = new FormulaMatrix(fluid);
    flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertTrue(flash.getFailureReason().isEmpty());
    verify(fluid, formula, formula.computeElementVector(feed), "after a failed flash");
  }

  /** Just below the critical temperature of CO2 every trial starts as a liquid, but the third phase is a gas. */
  @Test
  void carbonDioxideGasIsFoundBelowItsCriticalTemperature() {
    SystemInterface fluid = create("Furst", true, 298.745, 7.788, "water", 1.0955, "CO2", 0.31734, "n-heptane", 0.4998);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(3, fluid.getNumberOfPhases());
    assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
    assertTrue(fluid.getPhase(0).getComponent("CO2").getx() > 0.9);
  }

  /** A nearly salt-free mixture of water and heptane must not be accepted as one liquid. */
  @Test
  void waterAndHeptaneSeparate() {
    SystemInterface fluid = create("Furst", true, 380.469, 8.3836, "water", 1.5361, "CO2", 4.65e-4, "n-heptane",
        0.93676, "Na+", 9.94e-4, "Cl-", 9.94e-4);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(ReactiveStabilityStatus.NO_INSTABILITY_FOUND, flash.getStabilityStatus());
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.getPhase("aqueous").getComponent("water").getx() > 0.99);
  }

  /**
   * A restart from a warmer state used to keep a gas whose volume did not satisfy the pressure equation, with a lower
   * Gibbs energy than the true state. Cold start and restart must agree.
   */
  @Test
  void restartKeepsNoFalseVolumeRoot() {
    Object[] feed = {"water", 4.94465, "CO2", 0.124403, "methane", 0.508219, "n-heptane", 0.796758, "Na+", 0.142912,
        "Cl-", 0.0595112, "OH-", 0.0834008};
    SystemInterface cold = create("Furst", true, 387.767, 168.8915, feed);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(cold);
    flash.run();
    assertTrue(flash.isConverged());

    SystemInterface restarted = create("Furst", true, 402.767, 168.8915, feed);
    FormulaMatrix formula = new FormulaMatrix(restarted);
    double[] balance = formula.computeElementVector(readFeed(restarted));
    new ReactiveMultiphaseTPflash(restarted).run();
    restarted.setTemperature(387.767);
    ReactiveMultiphaseTPflash second = new ReactiveMultiphaseTPflash(restarted);
    second.run();
    assertTrue(second.isConverged());
    verify(restarted, formula, balance, "restart");
    assertEquals(cold.getNumberOfPhases(), restarted.getNumberOfPhases());
    assertEquals(flash.getFinalGibbsEnergy(), second.getFinalGibbsEnergy(), 1.0e-6);
  }

  /** The ordinary flash must tell the caller when it returns a state that failed the equilibrium check. */
  @Test
  void ordinaryFlashReportsAnUnverifiedResult() {
    SystemInterface charged = create("Furst", true, 303.15, 14.0, "methane", 7.0, "CO2", 0.5, "water", 2.3, "Na+", 0.1);
    ThermodynamicOperations operations = new ThermodynamicOperations(charged);
    operations.TPflash();
    assertTrue(((TPflash) operations.getOperation()).getReactiveEndpointWarning().contains("net charge"));

    SystemInterface neutral = create("Furst", true, 303.15, 14.0, "methane", 7.0, "CO2", 0.5, "water", 2.3, "Na+", 0.1,
        "Cl-", 0.1);
    operations = new ThermodynamicOperations(neutral);
    operations.TPflash();
    assertTrue(((TPflash) operations.getOperation()).getReactiveEndpointWarning().isEmpty());
  }

  /**
   * Vapor and liquid of nearly pure water have the same composition, so the stability test must compare the volume too.
   *
   * @param model fluid model
   * @param temperature temperature in K at 1.013 bara
   * @param type expected phase
   */
  @ParameterizedTest
  @CsvSource({"Furst,298.15,AQUEOUS", "Furst,400.0,GAS", "CPA,298.15,AQUEOUS", "CPA,372.0,AQUEOUS", "CPA,400.0,GAS",
      "Pitzer,298.15,AQUEOUS", "Pitzer,372.0,AQUEOUS", "Pitzer,400.0,GAS"})
  void pureWaterTakesTheStableVolumeRoot(String model, double temperature, PhaseType type) {
    SystemInterface fluid = create(model, true, temperature, 1.013, "water", 10.0);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(type, fluid.getPhase(0).getType());
  }

  /**
   * A brine whose species cannot react still needs equal fugacities and a closed balance.
   *
   * @param model fluid model
   */
  @ParameterizedTest
  @CsvSource({"Furst", "CPA"})
  void brineWithoutReactionsIsInEquilibrium(String model) {
    SystemInterface fluid = "Furst".equals(model) ? new SystemFurstElectrolyteEos(320.0, 40.0)
        : new SystemElectrolyteCPAstatoil(320.0, 40.0);
    fluid.addComponent("methane", 3.0);
    fluid.addComponent("n-heptane", 1.0);
    fluid.addComponent("water", 5.0);
    fluid.addComponent("Na+", 0.2);
    fluid.addComponent("Cl-", 0.2);
    fluid.createDatabase(true);
    fluid.setMixingRule("Furst".equals(model) ? 4 : 10);
    fluid.setMultiPhaseCheck(true);
    FormulaMatrix formula = new FormulaMatrix(fluid);
    double[] balance = formula.computeElementVector(readFeed(fluid));
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertEquals(0, flash.getNumberOfReactions());
    assertTrue(flash.isConverged());
    assertEquals(3, fluid.getNumberOfPhases());
    verify(fluid, formula, balance, model + " without reactions");
  }

  /**
   * A feed with one ion only has no electroneutral phase. The trace seeds of the reaction species are not such a feed.
   */
  @Test
  void chargedFeedIsRefusedButTraceSeedsAreNot() {
    SystemInterface charged = create("Furst", true, 303.15, 14.0, "methane", 7.0, "CO2", 0.5, "water", 2.3, "Na+", 0.5);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(charged);
    flash.run();
    assertFalse(flash.isConverged());
    assertTrue(flash.getFailureReason().contains("net charge"));

    SystemInterface small = create("Furst", true, 303.15, 14.0, "methane", 7.0e-4, "CO2", 5.0e-5, "water", 2.3e-4);
    flash = new ReactiveMultiphaseTPflash(small);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(2, small.getNumberOfPhases());
  }

  /** The specification of an energy flash refers to the feed, so a failure must return amounts and temperature. */
  @Test
  void failedEnergyFlashReturnsTheFeed() {
    SystemInterface fluid = create("Furst", true, 303.15, 5.0, "CO2", 0.05, "water", 10.0, "Na+", 0.05, "OH-", 0.05);
    double[] feed = readFeed(fluid);
    ReactiveMultiphasePHflash flash = new ReactiveMultiphasePHflash(fluid, 1.0e9);
    flash.run();
    assertFalse(flash.isConverged());
    assertEquals(303.15, fluid.getTemperature(), 0.0);
    assertRestoredFeed(fluid, feed);
    for (int i = 0; i < feed.length; i++) {
      assertEquals(feed[i], fluid.getComponent(i).getNumberOfmoles(), 1.0e-12 * (1.0 + feed[i]));
    }
  }

  /**
   * With a limit of one phase and no reactions the fluid must hold its feed once, on the stable root.
   *
   * @param model fluid model
   */
  @ParameterizedTest
  @CsvSource({"Furst", "CPA", "Pitzer"})
  void onePhaseLimitHoldsTheFeedOnce(String model) {
    SystemInterface fluid = "Furst".equals(model) ? new SystemFurstElectrolyteEos(298.15, 1.013)
        : "Pitzer".equals(model) ? new SystemPitzer(298.15, 1.013) : new SystemElectrolyteCPAstatoil(298.15, 1.013);
    fluid.addComponent("water", 10.0);
    fluid.addComponent("Na+", 0.1);
    fluid.addComponent("Cl-", 0.1);
    fluid.createDatabase(true);
    fluid.setMixingRule("Furst".equals(model) ? 4 : 10);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.setMaxNumberOfPhases(1);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(PhaseType.AQUEOUS, fluid.getPhase(0).getType());
    assertEquals(10.0, fluid.getPhase(0).getComponent("water").getNumberOfMolesInPhase(), 1.0e-6);
  }

  /** At 400 K all water of this brine evaporates, so the start has no solution. The search must still find 340 K. */
  @Test
  void energyFlashStartsWhereNoEquilibriumExists() {
    SystemInterface fluid = create("Furst", true, 340.0, 1.013, "water", 10.0, "Na+", 0.1, "Cl-", 0.1);
    ReactiveMultiphaseTPflash equilibrium = new ReactiveMultiphaseTPflash(fluid);
    equilibrium.run();
    assertTrue(equilibrium.isConverged());
    fluid.init(2);
    double enthalpy = fluid.getEnthalpy();
    double entropy = fluid.getEntropy();
    for (boolean useEntropy : new boolean[] {false, true}) {
      SystemInterface hot = fluid.clone();
      hot.setTemperature(400.0);
      ReactiveMultiphasePHflash flash = new ReactiveMultiphasePHflash(hot, enthalpy);
      if (useEntropy) {
        flash.setEntropySpec(entropy);
      }
      flash.run();
      assertTrue(flash.isConverged());
      assertEquals(340.0, hot.getTemperature(), 1.0e-3);
    }
  }

  /** Species added by the reaction discovery must keep their trace amount after a failure, or a retry cannot start. */
  @Test
  void failedEnergyFlashWithDiscoveryCanBeRetried() {
    SystemInterface fluid = new SystemFurstElectrolyteEos(303.15, 5.0);
    fluid.addComponent("CO2", 0.05);
    fluid.addComponent("water", 10.0);
    fluid.addComponent("Na+", 0.1);
    fluid.addComponent("Cl-", 0.1);
    fluid.createDatabase(true);
    fluid.setMixingRule(4);
    ReactiveMultiphasePHflash failed = new ReactiveMultiphasePHflash(fluid, 1.0e9);
    failed.setUseChemicalReactionInit(true);
    failed.setMaxNumberOfPhases(1);
    failed.run();
    assertFalse(failed.isConverged());
    ReactiveMultiphaseTPflash retry = new ReactiveMultiphaseTPflash(fluid);
    retry.setMaxNumberOfPhases(1);
    retry.run();
    assertTrue(retry.isConverged());
  }

  /** The Pitzer equation describes water-rich liquids only, so a single phase of dry gas must use the gas equation. */
  @Test
  void onePhasePitzerGasIsNotALiquid() {
    SystemInterface gas = create("Pitzer", true, 350.0, 10.0, "methane", 10.0, "water", 0.01);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(gas);
    flash.setMaxNumberOfPhases(1);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(PhaseType.GAS, gas.getPhase(0).getType());
    assertEquals(9.9, gas.getPhase(0).getFugacity("methane"), 0.2);

    SystemInterface salty = create("Pitzer", true, 350.0, 10.0, "methane", 10.0, "water", 1.0, "Na+", 0.1, "Cl-", 0.1);
    flash = new ReactiveMultiphaseTPflash(salty);
    flash.setMaxNumberOfPhases(1);
    flash.run();
    assertFalse(flash.isConverged());
    assertTrue(flash.getFailureReason().contains("water is not its main component"));
  }
}
