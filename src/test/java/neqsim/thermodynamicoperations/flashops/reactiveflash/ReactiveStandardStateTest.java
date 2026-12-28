package neqsim.thermodynamicoperations.flashops.reactiveflash;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.ReactionStandardState;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReaction;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAAdvanced;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemFurstElectrolyteEosMod2004;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks standard potentials, energy balances and phase amounts of reactive electrolyte flashes (issue #6305).
 *
 * <p>
 * A model name ending in "Declared" keeps the reactions of the reaction database, so their constants define
 * equilibrium. Otherwise formation data define equilibrium. The literature constants are checked only for formation
 * data.
 * </p>
 *
 * <p>
 * Aqueous constants are compared with literature values that are not used by the solver: pKw from Harned and Owen,
 * carbonic acid pKa1 = 6.35 and pKa2 = 10.33 at 25 C, and the heat of neutralization of strong acid and base.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
class ReactiveStandardStateTest extends neqsim.NeqSimTest {
  /** Molar mass of water in kg/mol. */
  private static final double WATER_MOLAR_MASS = 0.018015;

  /**
   * Create an empty system.
   *
   * @param model model name
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return system without components
   */
  private static SystemInterface createModel(String model, double temperature, double pressure) {
    SystemInterface system;
    switch (model.replace("Declared", "")) {
    case "Furst":
      system = new SystemFurstElectrolyteEos(temperature, pressure);
      break;
    case "Mod2004":
      system = new SystemFurstElectrolyteEosMod2004(temperature, pressure);
      break;
    case "Pitzer":
      system = new SystemPitzer(temperature, pressure);
      break;
    case "Advanced":
      system = new SystemElectrolyteCPAAdvanced(temperature, pressure);
      break;
    default:
      system = new SystemElectrolyteCPAstatoil(temperature, pressure);
      break;
    }
    system.setFluidName(model);
    return system;
  }

  /**
   * Add a molecular or ionic feed and its reaction products.
   *
   * @param system empty system
   * @param feed alternating component names and amounts in mol
   * @return the same system, ready for a flash
   */
  private static SystemInterface fill(SystemInterface system, Object... feed) {
    for (int i = 0; i < feed.length; i += 2) {
      system.addComponent((String) feed[i], ((Number) feed[i + 1]).doubleValue());
    }
    // The initialization also adds the product species.
    system.chemicalReactionInit();
    system.isChemicalSystem(system.getFluidName().endsWith("Declared"));
    system.createDatabase(true);
    system.setMixingRule(system.getClass() == SystemFurstElectrolyteEos.class ? 4 : 10);
    system.setMultiPhaseCheck(true);
    return system;
  }

  /**
   * Run a reactive TP flash and require convergence.
   *
   * @param system prepared system
   * @param maxPhases phase limit
   * @return finished flash
   */
  private static ReactiveMultiphaseTPflash solve(SystemInterface system, int maxPhases) {
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
    flash.setMaxNumberOfPhases(maxPhases);
    flash.run();
    assertTrue(flash.isConverged());
    assertTrue(flash.getFinalResidual() < 1.0e-5);
    assertTrue(flash.getFinalElementResidual() < 1.0e-8);
    return flash;
  }

  /**
   * Get the molality of an aqueous species.
   *
   * @param phase aqueous phase
   * @param name species name
   * @return molality in mol/kg water
   */
  private static double molality(PhaseInterface phase, String name) {
    return phase.getComponent(name).getx() / (phase.getComponent("water").getx() * WATER_MOLAR_MASS);
  }

  /**
   * Check phase amounts, charge, ion exclusion, equal neutral fugacities and the aqueous equilibrium constant.
   *
   * @param system converged gas and aqueous state
   */
  private static void checkGasAqueousState(SystemInterface system) {
    assertEquals(2, system.getNumberOfPhases());
    assertEquals(PhaseType.GAS, system.getPhase(0).getType());
    assertEquals(PhaseType.AQUEOUS, system.getPhase(1).getType());
    assertEquals(1.0, system.getBeta(0) + system.getBeta(1), 1.0e-10);
    double charge = 0.0;
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      ComponentInterface gas = system.getPhase(0).getComponent(i);
      ComponentInterface aqueous = system.getPhase(1).getComponent(i);
      charge += aqueous.getNumberOfMolesInPhase() * aqueous.getIonicCharge();
      if (gas.getIonicCharge() != 0) {
        assertTrue(gas.getx() < 1.0e-25, "Ions must stay out of the gas");
      } else {
        assertEquals(0.0, Math.log(gas.getx()) + gas.getLogFugacityCoefficient() - Math.log(aqueous.getx())
            - aqueous.getLogFugacityCoefficient(), 2.0e-5, gas.getComponentName());
      }
    }
    assertEquals(0.0, charge, 1.0e-7);
  }

  /**
   * The self-ionization constant follows from formation data, the aqueous infinite-dilution root and the molality
   * scale. An error in any of them shifts pKw by several units.
   *
   * @param model model name
   * @param temperature temperature in K
   * @param expected literature pKw
   */
  @ParameterizedTest
  @CsvSource({"Furst,298.15,13.995", "Statoil,298.15,13.995", "Advanced,298.15,13.995", "Furst,333.15,13.017",
      "Statoil,333.15,13.017"})
  void pureWaterReproducesIonProduct(String model, double temperature, double expected) {
    SystemInterface water = fill(createModel(model, temperature, 1.0), "water", 10.0);
    solve(water, 1);
    PhaseInterface aqueous = water.getPhase(0);
    assertEquals(PhaseType.AQUEOUS, aqueous.getType(), "A phase holding reactive ions cannot be a gas");
    assertEquals(expected, -Math.log10(molality(aqueous, "H3O+") * molality(aqueous, "OH-")), 0.05);
  }

  /**
   * Speciation of dilute carbonic acid must agree with both dissociation constants.
   *
   * @param model model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"Furst", "Statoil", "Advanced"})
  void diluteCarbonicAcidReproducesDissociation(String model) {
    SystemInterface fluid = fill(createModel(model, 298.15, 1.0), "CO2", 0.005, "water", 10.0);
    solve(fluid, 1);
    PhaseInterface aqueous = fluid.getPhase(0);
    double hydronium = molality(aqueous, "H3O+");
    // The ionic strength is 1e-4 mol/kg, so activity corrections are about 0.01 units.
    assertEquals(6.35, -Math.log10(hydronium * molality(aqueous, "HCO3-") / molality(aqueous, "CO2")), 0.1);
    assertEquals(10.33, -Math.log10(hydronium * molality(aqueous, "CO3--") / molality(aqueous, "HCO3-")), 0.1);
  }

  /**
   * A salt-free feed holds only trace ions. It must be solved, not returned as two copies of the feed.
   *
   * @param model model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"Furst", "Statoil"})
  void traceIonFeedIsSolved(String model) {
    SystemInterface fluid = fill(createModel(model, 303.15, 14.0), "methane", 7.0, "CO2", 0.5, "water", 2.3);
    ReactiveMultiphaseTPflash flash = solve(fluid, 2);
    assertTrue(flash.getTotalIterations() > 0);
    checkGasAqueousState(fluid);
    // Published pKw at 30 C is 13.833.
    assertEquals(13.833, -Math.log10(molality(fluid.getPhase(1), "H3O+") * molality(fluid.getPhase(1), "OH-")), 0.05);
  }

  /**
   * Cold start, repeat and restart from another temperature must return the same unique state. A conventional flash at
   * the resulting species amounts must keep the same phases, so no nonreactive split lowers the Gibbs energy.
   *
   * @param model model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"Furst", "Statoil", "FurstDeclared", "StatoilDeclared", "PitzerDeclared"})
  void brineStateDoesNotDependOnHistory(String model) {
    SystemInterface cold = fill(createModel(model, 303.15, 14.0), "methane", 7.0, "CO2", 0.5, "water", 2.3, "Na+", 0.1,
        "Cl-", 0.1);
    solve(cold, 2);
    checkGasAqueousState(cold);

    SystemInterface warm = cold.clone();
    solve(warm, 2);
    SystemInterface restarted = cold.clone();
    restarted.setTemperature(333.15);
    solve(restarted, 2);
    restarted.setTemperature(303.15);
    solve(restarted, 2);
    SystemInterface frozen = cold.clone();
    frozen.isChemicalSystem(false);
    new ThermodynamicOperations(frozen).TPflash();

    for (SystemInterface other : new SystemInterface[] {warm, restarted, frozen}) {
      assertEquals(2, other.getNumberOfPhases());
      assertEquals(cold.getBeta(0), other.getBeta(0), 1.0e-6);
      for (int i = 0; i < cold.getNumberOfComponents(); i++) {
        double expected = cold.getPhase(1).getComponent(i).getx();
        assertEquals(expected, other.getPhase(1).getComponent(i).getx(), 1.0e-4 * expected,
            cold.getComponent(i).getComponentName());
      }
    }
  }

  /**
   * Caustic absorbs the carbon dioxide that a conventional flash puts in a gas phase. The gas must vanish and leave one
   * neutral aqueous phase equal to the homogeneous solution. Excess carbon dioxide must keep its gas phase.
   *
   * @param model model name
   * @param carbonDioxide feed amount in mol
   * @param phases expected number of phases
   */
  @ParameterizedTest
  @CsvSource({"Furst,0.05,1", "Furst,0.1,1", "Furst,0.4,2", "Statoil,0.05,1", "Statoil,0.1,1", "Statoil,0.4,2",
      "FurstDeclared,0.05,1", "FurstDeclared,0.4,2", "StatoilDeclared,0.05,1", "StatoilDeclared,0.4,2"})
  void causticConsumesCarbonDioxidePhase(String model, double carbonDioxide, int phases) {
    SystemInterface fluid = fill(createModel(model, 303.15, 5.0), "CO2", carbonDioxide, "water", 10.0, "Na+", 0.2,
        "OH-", 0.2);
    solve(fluid, 2);
    assertEquals(phases, fluid.getNumberOfPhases());
    PhaseInterface aqueous = fluid.getPhase(phases - 1);
    assertEquals(PhaseType.AQUEOUS, aqueous.getType());
    double charge = 0.0;
    for (int i = 0; i < aqueous.getNumberOfComponents(); i++) {
      charge += aqueous.getComponent(i).getx() * aqueous.getComponent(i).getIonicCharge();
    }
    assertEquals(0.0, charge, 1.0e-9, "The ionic phase itself must be neutral");
    if (phases == 1) {
      SystemInterface homogeneous = fill(createModel(model, 303.15, 5.0), "CO2", carbonDioxide, "water", 10.0, "Na+",
          0.2, "OH-", 0.2);
      solve(homogeneous, 1);
      for (String name : new String[] {"CO2", "HCO3-", "CO3--", "OH-"}) {
        double expected = homogeneous.getPhase(0).getComponent(name).getx();
        assertEquals(expected, aqueous.getComponent(name).getx(), 1.0e-4 * expected, name);
      }
    }
  }

  /** The numerical ion floor in the gas must not change the neutral fugacities. */
  @Test
  void gasFugacityDoesNotDependOnIonFloor() {
    SystemInterface fluid = fill(createModel("Statoil", 303.15, 14.0), "methane", 7.0, "CO2", 0.5, "water", 2.3, "Na+",
        0.1, "Cl-", 0.1);
    solve(fluid, 2);
    SystemInterface neutral = createModel("Statoil", 303.15, 14.0);
    String[] names = {"methane", "CO2", "water"};
    for (String name : names) {
      neutral.addComponent(name, fluid.getPhase(0).getComponent(name).getx());
    }
    neutral.createDatabase(true);
    neutral.setMixingRule(10);
    neutral.init(0);
    neutral.init(1);
    for (String name : names) {
      assertEquals(neutral.getPhase(0).getComponent(name).getLogFugacityCoefficient(),
          fluid.getPhase(0).getComponent(name).getLogFugacityCoefficient(), 1.0e-8, name);
    }
  }

  /** Ions that cannot react still need a phase split. */
  @Test
  void nonreactiveBrineIsSplit() {
    SystemInterface fluid = createModel("Statoil", 303.15, 14.0);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", 5.0);
    fluid.addComponent("Na+", 0.1);
    fluid.addComponent("Cl-", 0.1);
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(0, flash.getNumberOfReactions());
    checkGasAqueousState(fluid);
  }

  /**
   * Models and ions without a defined reference state must be refused without touching the feed.
   *
   * @param model model name
   * @param solute dissolved molecular component
   */
  @ParameterizedTest
  @CsvSource({"Pitzer,CO2", "Mod2004,CO2", "Statoil,MDEA"})
  void undefinedReferenceStateIsRefused(String model, String solute) {
    SystemInterface fluid = fill(createModel(model, 303.15, 5.0), "CO2", 0.1, "water", 10.0);
    if (!"CO2".equals(solute)) {
      fluid = fill(createModel(model, 303.15, 5.0), "CO2", 0.1, solute, 0.5, "water", 10.0);
    }
    fluid.init(0);
    fluid.init(1);
    double before = fluid.getComponent("CO2").getNumberOfmoles();
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertFalse(flash.isConverged());
    assertEquals(0, flash.getTotalIterations());
    assertEquals(before, fluid.getComponent("CO2").getNumberOfmoles(), 0.0);

    ReactiveMultiphasePHflash energyFlash = new ReactiveMultiphasePHflash(fluid, 0.0);
    energyFlash.run();
    assertFalse(energyFlash.isConverged(), "An energy balance cannot close on a failed equilibrium");
  }

  /**
   * Ethylene has a tabulated enthalpy but no entropy, which would give a potential that is wrong by about 65 kJ/mol. It
   * is refused when it can react, and accepted when no reaction involves it.
   */
  @Test
  void neutralSpeciesWithoutEntropyIsRefused() {
    SystemInterface reacting = gas(false, 900.0, 5.0, "ethylene", 1.0, "hydrogen", 1.0, "ethane", 0.1);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(reacting);
    flash.run();
    assertFalse(flash.isConverged());
    assertTrue(flash.getFailureReason().contains("ethylene"));
    assertEquals(1.0, reacting.getComponent("ethylene").getNumberOfmoles(), 0.0);

    SystemInterface inert = gas(false, 900.0, 5.0, "ethylene", 1.0, "CO", 1.0, "water", 1.0, "CO2", 0.1, "hydrogen",
        0.1);
    boolean[] reactive = new FormulaMatrix(inert).getReactiveSpecies();
    reactive[inert.getComponent("ethylene").getComponentNumber()] = false;
    inert.createReactionStandardState(reactive).validate();
  }

  /**
   * The caloric reference is a derivative in temperature. Its evaluation must not change the reference phases that the
   * standard state shares with the fluid.
   *
   * @param model fluid model
   */
  @ParameterizedTest
  @ValueSource(strings = {"Furst", "FurstDeclared", "StatoilDeclared"})
  void caloricReferenceLeavesTheStateUnchanged(String model) {
    SystemInterface fluid = fill(createModel(model, 303.15, 5.0), "CO2", 0.1, "water", 10.0, "Na+", 0.2, "OH-", 0.2);
    solve(fluid, 1);
    ReactionStandardState state = fluid.createReactionStandardState(new FormulaMatrix(fluid).getReactiveSpecies());
    double[] before = state.getStandardPotentials();
    state.getCaloricReference();
    assertArrayEquals(before, state.getStandardPotentials(), 0.0);
    int ion = fluid.getComponent("HCO3-").getComponentNumber();
    assertEquals(303.15, fluid.getPhase(0).getRefPhase()[ion].getTemperature(), 0.0);
  }

  /** The description must give the constants with which a reader can reproduce the declared equilibrium. */
  @Test
  void descriptionIdentifiesTheReference() {
    SystemInterface fluid = fill(createModel("StatoilDeclared", 298.15, 1.0), "CO2", 0.005, "water", 10.0);
    ReactiveMultiphaseTPflash flash = solve(fluid, 1);
    String text = flash.getStandardState().getDescription();
    for (ChemicalReaction reaction : fluid.getChemicalReactionOperations().getReactionList()
        .getChemicalReactionList()) {
      assertTrue(text.contains("Reaction " + reaction.getName()), text);
      assertTrue(text.contains("ln(K) = " + Math.log(reaction.getK(fluid.getPhase(0)))), text);
    }
    assertTrue(text.contains("infinite dilution in water"), text);
    assertTrue(text.contains("Species HCO3-: g0/RT = "), text);
  }

  /**
   * Ions in a gas are a numerical floor and not a solubility. The fugacities of the neutral species must not depend on
   * its value.
   *
   * @param floor mole fraction of each ion in the gas
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.0e-40, 1.0e-30, 1.0e-20, 1.0e-16})
  void gasFugacityIsTheSameForAnyIonFloor(double floor) {
    SystemInterface fluid = fill(createModel("Statoil", 303.15, 14.0), "methane", 7.0, "CO2", 0.5, "water", 2.3, "Na+",
        0.1, "Cl-", 0.1);
    solve(fluid, 2);
    PhaseInterface gas = fluid.getPhase("gas");
    double[] reference = new double[gas.getNumberOfComponents()];
    for (int i = 0; i < reference.length; i++) {
      reference[i] = gas.getComponent(i).getLogFugacityCoefficient();
      if (gas.getComponent(i).getIonicCharge() != 0) {
        gas.getComponent(i).setx(floor);
      }
    }
    fluid.init(1);
    for (int i = 0; i < reference.length; i++) {
      if (gas.getComponent(i).getIonicCharge() == 0) {
        assertEquals(reference[i], gas.getComponent(i).getLogFugacityCoefficient(), 1.0e-9);
      }
    }
  }

  /**
   * The seeds of the stability test are not at reaction equilibrium. The converged trial must be, which shows that the
   * tangent-plane iteration also moves along the reaction N2 + 3 H2 = 2 NH3.
   */
  @Test
  void stabilityTrialMovesAlongTheReaction() {
    SystemInterface fluid = gas(false, 300.0, 150.0, "nitrogen", 3.0, "hydrogen", 3.0, "ammonia", 0.0);
    solve(fluid, 1);
    FormulaMatrix formula = new FormulaMatrix(fluid);
    ReactiveStabilityAnalysis stability = new ReactiveStabilityAnalysis(fluid, formula);
    stability.setEquilibrated(true);
    assertTrue(stability.run());
    double[] trial = stability.getUnstableTrialCompositions().get(0);
    double[] standard = fluid.createReactionStandardState(formula.getReactiveSpecies()).getStandardPotentials();
    SystemInterface liquid = fluid.clone();
    for (int i = 0; i < trial.length; i++) {
      liquid.getPhase(0).getComponent(i).setx(trial[i]);
    }
    liquid.setPhaseType(0, stability.getMostUnstableRoot());
    liquid.init(1);
    int nitrogen = fluid.getComponent("nitrogen").getComponentNumber();
    int hydrogen = fluid.getComponent("hydrogen").getComponentNumber();
    int ammonia = fluid.getComponent("ammonia").getComponentNumber();
    double[] difference = new double[trial.length];
    double[] potential = new double[trial.length];
    for (int i = 0; i < trial.length; i++) {
      double own = Math.log(trial[i]) + liquid.getPhase(0).getComponent(i).getLogFugacityCoefficient();
      potential[i] = standard[i] + own;
      difference[i] = own - Math.log(fluid.getPhase(0).getComponent(i).getx())
          - fluid.getPhase(0).getComponent(i).getLogFugacityCoefficient();
    }
    // The normalized trial lies below the tangent plane by the same amount for every species.
    assertTrue(difference[nitrogen] < 0.0);
    assertEquals(difference[nitrogen], difference[ammonia], 1.0e-5);
    double affinity = 2.0 * potential[ammonia] - potential[nitrogen] - 3.0 * potential[hydrogen];
    assertEquals(-2.0 * difference[nitrogen], affinity, 1.0e-4);
    assertTrue(trial[ammonia] > 0.9);
  }

  /** A repeated declared reaction changes nothing. A repeated reaction with another constant has no equilibrium. */
  @Test
  void contradictingConstantsAreRefused() {
    SystemInterface reference = fill(createModel("StatoilDeclared", 298.15, 1.0), "CO2", 0.005, "water", 10.0);
    SystemInterface repeated = reference.clone();
    SystemInterface contradicting = reference.clone();
    solve(reference, 1);

    declareAgain(repeated, 0.0);
    solve(repeated, 1);
    double acidity = reference.getPhase(0).getComponent("H3O+").getx();
    assertEquals(acidity, repeated.getPhase(0).getComponent("H3O+").getx(), 1.0e-6 * acidity);

    declareAgain(contradicting, 0.1);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(contradicting);
    flash.setMaxNumberOfPhases(1);
    flash.run();
    assertFalse(flash.isConverged());
    assertEquals(0.005, contradicting.getComponent("CO2").getNumberOfmoles(), 0.0);
  }

  /**
   * Declare the first reaction of a fluid once more.
   *
   * @param system fluid with declared reactions
   * @param change change of ln(K) in the second declaration
   */
  private static void declareAgain(SystemInterface system, double change) {
    ChemicalReaction reaction = system.getChemicalReactionOperations().getReactionList().getReaction(0);
    double[] constants = reaction.getK().clone();
    constants[0] += change;
    system.getChemicalReactionOperations().getReactionList().getChemicalReactionList()
        .add(new ChemicalReaction(reaction.getName(), reaction.getNames(), reaction.getStocCoefs(), constants,
            reaction.getRateFactor(), reaction.getActivationEnergy(), reaction.getReferenceTemperature()));
  }

  /**
   * Create an equilibrium gas state.
   *
   * @param formationReference whether the system enthalpy includes formation enthalpies
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param feed alternating component names and amounts in mol
   * @return single-phase gas
   */
  private static SystemInterface gas(boolean formationReference, double temperature, double pressure, Object... feed) {
    SystemInterface system = new SystemSrkEos(temperature, pressure);
    system.setUseIdealGasEnthalpyOfFormation(formationReference);
    for (int i = 0; i < feed.length; i += 2) {
      system.addComponent((String) feed[i], ((Number) feed[i + 1]).doubleValue());
    }
    system.setMixingRule("classic");
    system.init(0);
    system.setMaxNumberOfPhases(1);
    system.setNumberOfPhases(1);
    system.init(2);
    return system;
  }

  /**
   * Check dH = T dS at constant pressure along the equilibrium path, and the PH and PS round trips.
   *
   * <p>
   * Heat is added in a PH flash and the final temperature is found again by a PS flash with the entropy increase Q/T.
   * The identity holds only if enthalpy, entropy and chemical potential share one reference state.
   * </p>
   *
   * @param state equilibrium state
   * @param maxPhases phase limit
   */
  private static void checkCaloricConsistency(SystemInterface state, int maxPhases) {
    state.init(2);
    double heat = 200.0;
    double start = state.getTemperature();
    SystemInterface heated = state.clone();
    ReactiveMultiphasePHflash enthalpyFlash = new ReactiveMultiphasePHflash(heated, state.getEnthalpy() + heat);
    enthalpyFlash.setMaxNumberOfPhases(maxPhases);
    enthalpyFlash.run();
    assertTrue(enthalpyFlash.isConverged());
    double rise = heated.getTemperature() - start;
    assertTrue(rise > 0.0);

    SystemInterface entropyState = state.clone();
    ReactiveMultiphasePHflash entropyFlash = new ReactiveMultiphasePHflash(entropyState, 0.0);
    entropyFlash.setMaxNumberOfPhases(maxPhases);
    entropyFlash.setEntropySpec(state.getEntropy() + heat * Math.log(heated.getTemperature() / start) / rise);
    entropyFlash.run();
    assertTrue(entropyFlash.isConverged());
    assertEquals(rise, entropyState.getTemperature() - start, 2.0e-3 * rise);

    SystemInterface roundTrip = state.clone();
    roundTrip.setTemperature(start + 20.0);
    ReactiveMultiphasePHflash back = new ReactiveMultiphasePHflash(roundTrip, state.getEnthalpy());
    back.setMaxNumberOfPhases(maxPhases);
    back.run();
    assertTrue(back.isConverged());
    assertEquals(start, roundTrip.getTemperature(), 5.0e-3);
  }

  /** Enthalpy and entropy balances of gas reactions, with and without a change in total moles. */
  @Test
  void gasReactionsSatisfyGibbsRelation() {
    SystemInterface shift = gas(false, 600.0, 10.0, "CO", 1.0, "water", 1.0, "CO2", 0.1, "hydrogen", 0.1);
    solveGas(shift);
    checkCaloricConsistency(shift, 1);
    SystemInterface ammonia = gas(false, 700.0, 50.0, "nitrogen", 1.0, "hydrogen", 3.0, "ammonia", 0.1);
    solveGas(ammonia);
    checkCaloricConsistency(ammonia, 1);
  }

  /**
   * Bring a gas to equilibrium.
   *
   * @param system single-phase gas
   */
  private static void solveGas(SystemInterface system) {
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
    flash.setMaxNumberOfPhases(1);
    flash.run();
    assertTrue(flash.isConverged());
  }

  /** The adiabatic temperature must not depend on the enthalpy reference selected for the streams. */
  @Test
  void adiabaticTemperatureIsIndependentOfEnthalpyReference() {
    double[] temperature = new double[2];
    for (int i = 0; i < 2; i++) {
      SystemInterface feed = gas(i == 1, 600.0, 10.0, "CO", 1.0, "water", 1.0, "CO2", 0.1, "hydrogen", 0.1);
      ReactiveMultiphasePHflash flash = new ReactiveMultiphasePHflash(feed, feed.getEnthalpy());
      flash.setMaxNumberOfPhases(1);
      flash.run();
      assertTrue(flash.isConverged());
      temperature[i] = feed.getTemperature();
    }
    assertEquals(temperature[1], temperature[0], 1.0e-4);
  }

  /**
   * Enthalpy and entropy balances with reacting ions.
   *
   * @param model model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"Furst", "Statoil", "FurstDeclared", "StatoilDeclared"})
  void ionicReactionsSatisfyGibbsRelation(String model) {
    SystemInterface brine = fill(createModel(model, 303.15, 14.0), "methane", 7.0, "CO2", 0.5, "water", 2.3, "Na+", 0.1,
        "Cl-", 0.1);
    solve(brine, 2);
    checkCaloricConsistency(brine, 2);
    SystemInterface bicarbonate = fill(createModel(model, 303.15, 5.0), "CO2", 0.1, "water", 10.0, "Na+", 0.2, "OH-",
        0.2);
    solve(bicarbonate, 1);
    checkCaloricConsistency(bicarbonate, 1);
  }

  /**
   * Adiabatic neutralization of 0.1 mol/kg strong acid and base releases 55.8 kJ/mol at 25 C.
   *
   * @param model model name
   */
  @ParameterizedTest
  @ValueSource(strings = {"Furst", "Statoil"})
  void neutralizationReleasesReactionHeat(String model) {
    SystemInterface fluid = fill(createModel(model, 298.15, 1.0), "water", 55.5, "Na+", 0.1, "Cl-", 0.1, "H3O+", 0.1,
        "OH-", 0.1);
    fluid.init(0);
    fluid.setMaxNumberOfPhases(1);
    fluid.setNumberOfPhases(1);
    fluid.setPhaseType(0, PhaseType.LIQUID);
    fluid.init(2);
    ReactiveMultiphasePHflash flash = new ReactiveMultiphasePHflash(fluid, fluid.getEnthalpy());
    flash.setMaxNumberOfPhases(1);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(55.8, (fluid.getTemperature() - 298.15) * fluid.getCp() / 0.1 / 1000.0, 3.5);
  }

  /** The convergence check shown in docs/thermo/reactive_flash.md must run and give carbonic acid equilibrium. */
  @Test
  void documentedConvergenceCheck() {
    SystemInterface brine = new SystemElectrolyteCPAstatoil(298.15, 1.0);
    brine.addComponent("CO2", 0.028);
    brine.addComponent("water", 55.5);
    brine.addComponent("H3O+", 1.0e-7);
    brine.addComponent("OH-", 1.0e-7);
    brine.addComponent("HCO3-", 0.0);
    brine.addComponent("CO3--", 0.0);
    brine.setMixingRule(10);

    ThermodynamicOperations operations = new ThermodynamicOperations(brine);
    operations.reactiveTPflash();
    ReactiveMultiphaseTPflash flash = (ReactiveMultiphaseTPflash) operations.getOperation();
    if (!flash.isConverged()) {
      throw new IllegalStateException("Reactive flash failed, residual " + flash.getFinalResidual());
    }

    PhaseInterface aqueous = brine.getPhase(brine.getNumberOfPhases() - 1);
    double hydronium = aqueous.getComponent("H3O+").getx() / aqueous.getComponent("water").getx() / WATER_MOLAR_MASS;
    assertEquals(3.95, -Math.log10(hydronium), 0.1);
  }
}
