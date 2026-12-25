package neqsim.thermodynamicoperations.flashops.reactiveflash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests of the state returned by a reactive electrolyte flash (issue #6305).
 *
 * <p>
 * The checks use the returned fluid, its declared reaction constants and published constants. They do not use the
 * residuals reported by the solver, which cannot reveal an error in the standard potentials or in the reaction space.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
class ReactiveElectrolyteContractTest extends neqsim.NeqSimTest {
  /** Carbonate ions formed from CO2 and water. */
  private static final String[] ANIONS = {"HCO3-", "OH-", "CO3--"};

  /**
   * The modified RAND flash and the ordinary reaction-coupled TP flash are independent algorithms. On the same declared
   * reactions they must give the same salt brine speciation, from a cold start, a warm start and a restart.
   */
  @Test
  void saltBrineMatchesTheOrdinaryFlashFromEveryStart() {
    SystemInterface expected = createBrine(new SystemElectrolyteCPAstatoil(303.15, 14.0), 0.1);
    new ThermodynamicOperations(expected).TPflash();

    SystemInterface warm = expected.clone();
    solveAndCheck(warm);
    assertSameAqueousPhase(expected, warm);

    SystemInterface cold = createBrine(new SystemElectrolyteCPAstatoil(303.15, 14.0), 0.1);
    solveAndCheck(cold);
    assertSameAqueousPhase(expected, cold);

    cold.init(0);
    solveAndCheck(cold);
    assertSameAqueousPhase(expected, cold);
  }

  /** The Furst model uses the liquid root for its ionic reference even when phase 0 is a gas. */
  @Test
  void furstBrineReachesDeclaredEquilibrium() {
    SystemInterface fluid = createBrine(new SystemFurstElectrolyteEos(303.15, 14.0), 0.1);
    solveAndCheck(fluid);
    assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
  }

  /** Pitzer uses molality constants and an activity model for the liquid. The same conditions must hold. */
  @Test
  void pitzerBrineReachesDeclaredEquilibrium() {
    SystemInterface fluid = new SystemPitzer(303.15, 14.0);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("CO2", 0.3);
    fluid.addComponent("water", 9.0);
    fluid.addComponent("Na+", 0.1);
    fluid.addComponent("Cl-", 0.1);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    solveAndCheck(fluid);
  }

  /**
   * The database holds only placeholder formation data for protonated MDEA, so its potential must come from the
   * declared reaction.
   *
   * @param electrolyteCpa true for electrolyte CPA, false for the Furst model
   */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void amineSolutionReachesDeclaredEquilibrium(boolean electrolyteCpa) {
    SystemInterface fluid = electrolyteCpa ? new SystemElectrolyteCPAstatoil(313.15, 10.0)
        : new SystemFurstElectrolyteEos(313.15, 10.0);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("CO2", 0.3);
    fluid.addComponent("water", 9.0);
    fluid.addComponent("MDEA", 1.0);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(electrolyteCpa ? 10 : 4);
    fluid.setMultiPhaseCheck(true);
    solveAndCheck(fluid);
    assertTrue(amount(fluid, "MDEA+") > 1.0e-4);
  }

  /**
   * Without salt, a cold start holds two identical copies of the feed. This state was returned as converged.
   *
   * @param electrolyteCpa true for electrolyte CPA, false for the Furst model
   */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void saltFreeColdStartFindsThePhaseSplit(boolean electrolyteCpa) {
    SystemInterface fluid = createBrine(
        electrolyteCpa ? new SystemElectrolyteCPAstatoil(303.15, 14.0) : new SystemFurstElectrolyteEos(303.15, 14.0),
        0.0);
    solveAndCheck(fluid);
    assertEquals(2, fluid.getNumberOfPhases());
    assertTrue(fluid.getPhase("aqueous").getComponent("water").getx() > 0.99);
  }

  /**
   * Only declared reactions are allowed. Element conservation alone also admits hydrocarbon reforming, which used to
   * convert these species to methane and CO2.
   *
   * @param species spectator hydrocarbon
   * @param phases expected number of phases
   */
  @ParameterizedTest
  @CsvSource({"ethane, 2", "n-heptane, 3"})
  void undeclaredSpeciesAreConserved(String species, int phases) {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(323.15, 30.0);
    fluid.addComponent(species, 0.5);
    declareBrine(fluid, 0.1);
    solveAndCheck(fluid);
    assertEquals(phases, fluid.getNumberOfPhases());
    assertEquals(0.5, amount(fluid, species), 1.0e-8);
    assertEquals(7.0, amount(fluid, "methane"), 1.0e-7);
  }

  /** The solver must follow the reaction data selected on the fluid, including the molality standard state. */
  @Test
  void selectedMolalityDataDefineEquilibrium() {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(303.15, 14.0);
    fluid.setUseMolalCarbonateChemistry(true);
    solveAndCheck(createBrine(fluid, 0.1));
  }

  /**
   * Without declared reactions, formation data alone must reproduce the mole-fraction constants of Edwards et al.
   * (1978), AIChE J. 24, 966-976. Mixing the scales of ions and neutral species gave errors of 28 to 82 log units.
   *
   * @param temperature temperature in K
   * @param tolerance accepted deviation in ln(K). It is wider away from 298 K because the ionic heat capacity is
   * neglected
   */
  @ParameterizedTest
  @CsvSource({"278.15, 0.45", "298.15, 0.25", "323.15, 0.10", "348.15, 0.30"})
  void formationDataReproducePublishedConstants(double temperature, double tolerance) {
    SystemInterface fluid = createUndeclaredCarbonatedWater(temperature, 10.0);
    solveSinglePhase(fluid);
    double hydronium = logActivity(fluid, "H3O+");
    double water = logActivity(fluid, "water");
    double bicarbonate = logActivity(fluid, "HCO3-");
    double logT = Math.log(temperature);
    assertEquals(132.899 - 13445.9 / temperature - 22.4773 * logT, hydronium + logActivity(fluid, "OH-") - 2.0 * water,
        tolerance, "ln Kw");
    assertEquals(231.465 - 12092.1 / temperature - 36.7816 * logT,
        hydronium + bicarbonate - 2.0 * water - logActivity(fluid, "CO2"), tolerance, "ln K1");
    assertEquals(216.049 - 12431.7 / temperature - 35.4819 * logT,
        hydronium + logActivity(fluid, "CO3--") - bicarbonate - water, tolerance, "ln K2");
  }

  /** Liquid water at 1 bar was left on its gas root, where the ions are removed, and reported as converged. */
  @Test
  void singlePhaseLimitSelectsTheLiquidRoot() {
    SystemInterface fluid = createUndeclaredCarbonatedWater(298.15, 1.0);
    solveSinglePhase(fluid);
    assertEquals(PhaseType.AQUEOUS, fluid.getPhase(0).getType());
    assertEquals(amount(fluid, "HCO3-"), amount(fluid, "H3O+"), 1.0e-9);
  }

  /** A gas without liquid has no ionic chemistry. It must stay one phase and keep its composition. */
  @Test
  void dryGasKeepsItsComposition() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(373.15, 14.0);
    fluid.addComponent("methane", 9.5);
    fluid.addComponent("CO2", 0.5);
    fluid.addComponent("water", 0.3);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
    assertEquals(0.5, amount(fluid, "CO2"), 1.0e-8);
  }

  /** Reaction discovery inside the flash must work after the caller has limited the fluid to one phase. */
  @Test
  void discoveredReactionsWorkWithOnePhase() {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(298.15, 1.0);
    fluid.addComponent("CO2", 6.0e-4);
    fluid.addComponent("water", 1.0 - 6.0e-4);
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.setMaxNumberOfPhases(1);
    fluid.setNumberOfPhases(1);
    fluid.init(1);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.setUseChemicalReactionInit(true);
    flash.setMaxNumberOfPhases(1);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(1, fluid.getNumberOfPhases());
    assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 1.0e-5);
  }

  /** The numerical ion floor in the gas must not affect the fugacities of the neutral species. */
  @Test
  void gasFugacitiesAreIndependentOfTheIonFloor() {
    SystemInterface fluid = createBrine(new SystemElectrolyteCPAstatoil(303.15, 14.0), 0.1);
    solveAndCheck(fluid);
    PhaseInterface gas = fluid.getPhase("gas");
    SystemInterface ionFree = new SystemElectrolyteCPAstatoil(303.15, 14.0);
    String[] neutrals = {"methane", "CO2", "water"};
    for (String name : neutrals) {
      ionFree.addComponent(name, gas.getComponent(name).getx());
    }
    ionFree.setMixingRule(10);
    ionFree.init(0);
    ionFree.init(1);
    assertEquals(PhaseType.GAS, ionFree.getPhase(0).getType());
    for (String name : neutrals) {
      assertEquals(ionFree.getPhase(0).getComponent(name).getLogFugacityCoefficient(),
          gas.getComponent(name).getLogFugacityCoefficient(), 1.0e-10, name);
    }
  }

  /**
   * The energy and entropy specifications must return the temperature at which the same functions were evaluated.
   *
   * @param entropy true for PS, false for PH
   */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void energySpecificationsRecoverTheTemperature(boolean entropy) {
    SystemInterface fluid = createBrine(new SystemElectrolyteCPAstatoil(303.15, 14.0), 0.1);
    solveAndCheck(fluid);
    fluid.init(2);
    ReactiveMultiphasePHflash flash = new ReactiveMultiphasePHflash(fluid, fluid.getEnthalpy());
    if (entropy) {
      flash.setEntropySpec(fluid.getEntropy());
    }
    fluid.setTemperature(313.15);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(303.15, fluid.getTemperature(), 1.0e-4);
  }

  /**
   * Create a methane, CO2 and water feed with declared carbonate reactions.
   *
   * @param fluid empty electrolyte fluid
   * @param salt sodium chloride amount in mol
   * @return prepared feed
   */
  private static SystemInterface createBrine(SystemInterface fluid, double salt) {
    declareBrine(fluid, salt);
    return fluid;
  }

  /**
   * Add the brine species, discover the reactions and set the model mixing rule.
   *
   * @param fluid electrolyte fluid, possibly holding spectator species
   * @param salt sodium chloride amount in mol
   */
  private static void declareBrine(SystemInterface fluid, double salt) {
    fluid.addComponent("methane", 7.0);
    fluid.addComponent("CO2", 0.5);
    fluid.addComponent("water", 2.3);
    if (salt > 0.0) {
      fluid.addComponent("Na+", salt);
      fluid.addComponent("Cl-", salt);
    }
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(fluid instanceof SystemElectrolyteCPAstatoil ? 10 : 4);
    fluid.setMultiPhaseCheck(true);
  }

  /**
   * Create CO2 in water with explicit ions and no initialized reactions.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return feed limited to one phase
   */
  private static SystemInterface createUndeclaredCarbonatedWater(double temperature, double pressure) {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(temperature, pressure);
    fluid.addComponent("CO2", 6.0e-4);
    fluid.addComponent("water", 1.0 - 6.0e-4);
    for (String name : ANIONS) {
      fluid.addComponent(name, 1.0e-10);
    }
    fluid.addComponent("H3O+", 4.0e-10);
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.init(1);
    return fluid;
  }

  /**
   * Solve a homogeneous chemical equilibrium and require convergence.
   *
   * @param fluid feed to solve
   */
  private static void solveSinglePhase(SystemInterface fluid) {
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.setMaxNumberOfPhases(1);
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(1, fluid.getNumberOfPhases());
  }

  /**
   * Run the flash, then check conservation, reaction equilibrium, phase equilibrium and ion confinement from the
   * returned phases.
   *
   * @param fluid feed with declared reactions
   */
  private static void solveAndCheck(SystemInterface fluid) {
    FormulaMatrix formula = new FormulaMatrix(fluid);
    double[] feed = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < feed.length; i++) {
      feed[i] = fluid.getPhase(0).getComponent(i).getNumberOfmoles();
    }
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();
    assertTrue(flash.isConverged());

    double betaSum = 0.0;
    double[] returned = new double[feed.length];
    for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
      PhaseInterface phase = fluid.getPhase(j);
      betaSum += fluid.getBeta(j);
      double charge = 0.0;
      for (int i = 0; i < feed.length; i++) {
        ComponentInterface component = phase.getComponent(i);
        returned[i] += component.getNumberOfMolesInPhase();
        charge += component.getNumberOfMolesInPhase() * component.getIonicCharge();
        if (component.getIonicCharge() != 0 && phase.getType() == PhaseType.GAS) {
          assertTrue(component.getNumberOfMolesInPhase() < 1.0e-20, "Ions must not enter the gas");
        }
        if (component.getIonicCharge() == 0 && component.getz() > 1.0e-20) {
          assertEquals(Math.log(fluid.getPhase(0).getFugacity(i)), Math.log(phase.getFugacity(i)), 2.0e-5,
              "Fugacity of " + component.getComponentName());
        }
      }
      assertEquals(0.0, charge, 1.0e-8, "Charge of phase " + j);
    }
    assertEquals(1.0, betaSum, 1.0e-10);
    double[] expectedElements = formula.computeElementVector(feed);
    double[] returnedElements = formula.computeElementVector(returned);
    for (int k = 0; k < expectedElements.length; k++) {
      assertEquals(expectedElements[k], returnedElements[k], 1.0e-7, formula.getElementNames()[k]);
    }
    assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 1.0e-5,
        "ln(Q/K) = " + fluid.getChemicalReactionOperations().getReactionLogResiduals());
  }

  /**
   * Compare the aqueous amount and composition of two results.
   *
   * @param expected independent result
   * @param actual reactive flash result
   */
  private static void assertSameAqueousPhase(SystemInterface expected, SystemInterface actual) {
    PhaseInterface reference = expected.getPhase("aqueous");
    PhaseInterface aqueous = actual.getPhase("aqueous");
    assertEquals(reference.getBeta(), aqueous.getBeta(), 1.0e-5);
    for (int i = 0; i < reference.getNumberOfComponents(); i++) {
      double x = reference.getComponent(i).getx();
      assertEquals(x, aqueous.getComponent(i).getx(), 1.0e-3 * x, reference.getComponent(i).getComponentName());
    }
  }

  /**
   * Sum the amount of a species over the active phases.
   *
   * @param fluid flashed fluid
   * @param name species name
   * @return amount in mol
   */
  private static double amount(SystemInterface fluid, String name) {
    double moles = 0.0;
    for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
      moles += fluid.getPhase(j).getComponent(name).getNumberOfMolesInPhase();
    }
    return moles;
  }

  /**
   * Evaluate the mole-fraction activity relative to infinite dilution in water, or to pure water for the solvent.
   *
   * @param fluid single-phase fluid
   * @param name species name
   * @return natural logarithm of the activity
   */
  private static double logActivity(SystemInterface fluid, String name) {
    PhaseInterface phase = fluid.getPhase(0);
    ComponentInterface component = phase.getComponent(name);
    return Math.log(component.getx()) + phase.getLogActivityCoefficient(component.getComponentNumber(),
        phase.getComponent("water").getComponentNumber());
  }
}
