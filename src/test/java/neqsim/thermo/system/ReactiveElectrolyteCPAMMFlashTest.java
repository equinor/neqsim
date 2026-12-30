package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphaseTPflash;

/**
 * Conservative endpoint and transaction regressions for reactive CPA-MM.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ReactiveElectrolyteCPAMMFlashTest extends neqsim.NeqSimTest {
  /** Reaction closure alone previously allowed loss of NaCl and gain of spectator methane in both acid-gas cases. */
  @Test
  void rejectsNonconservativeAcidGasSplitsWithoutChangingTheCaller() {
    for (String gas : new String[] {"CO2", "H2S"}) {
      SystemElectrolyteCPAMM fluid = reactiveFeed(gas, 5.0, "CO2".equals(gas) ? 0.5 : 0.05, 1.0);
      assertRejectedWithoutMutation(fluid, false);
      fluid.setTemperature(318.15);
      fluid.setPressure(50.0);
      assertRejectedWithoutMutation(fluid, false);
    }
  }

  /** Low-flow normalization must not consume the caller before the isolated candidate is checked. */
  @Test
  void lowFlowFailureAndCloneRetainIndependentInputStates() {
    SystemElectrolyteCPAMM fluid = reactiveFeed("CO2", 5.0, 0.5, 1.0);
    fluid.setTotalNumberOfMoles(1.0e-7);
    SystemElectrolyteCPAMM copy = fluid.clone();
    PhaseInterface original = fluid.getPhase(0);

    assertRejectedWithoutMutation(copy, false);
    assertEquals(1.0e-7, fluid.getTotalNumberOfMoles(), 1.0e-22);
    assertSame(original, fluid.getPhase(0));
    assertRejectedWithoutMutation(fluid, false);
  }

  /** The modified RAND entry point applies the same acceptance and rollback to an initialized CPA-MM fluid. */
  @Test
  void alternateReactiveSolverRetainsTheSameAcceptanceBoundary() {
    assertRejectedWithoutMutation(largeCarbonFeed(), true);
  }

  /** With mole-fraction carbonate constants, two independent solvers accept the same state of the original feed. */
  @Test
  void bothReactiveSolversAgreeOnTheOriginalCarbonDioxideFeed() {
    SystemElectrolyteCPAMM rand = reactiveFeed("CO2", 5.0, 0.5, 1.0);
    new ThermodynamicOperations(rand).reactiveTPflash();
    SystemElectrolyteCPAMM coupled = reactiveFeed("CO2", 5.0, 0.5, 1.0);
    ReactiveElectrolyteCPAMMFlash.solveCoupled(coupled);
    for (String name : new String[] {"CO2", "HCO3-", "CO3--", "H3O+"}) {
      double expected = coupled.getPhase("aqueous").getComponent(name).getNumberOfMolesInPhase();
      double actual = rand.getPhase("aqueous").getComponent(name).getNumberOfMolesInPhase();
      assertTrue(expected > 0.0, name);
      assertEquals(1.0, actual / expected, 1.0e-4, name);
    }
    for (SystemElectrolyteCPAMM fluid : new SystemElectrolyteCPAMM[] {rand, coupled}) {
      double carbon = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        for (String name : new String[] {"CO2", "HCO3-", "CO3--"}) {
          carbon += fluid.getPhase(phase).getComponent(name).getNumberOfMolesInPhase();
        }
      }
      assertEquals(0.5, carbon, 1.0e-8);
    }
  }

  /** Explicit reactive operations require a complete reaction basis before the transaction starts. */
  @Test
  void uninitializedAlternateSolverRejectsBeforeReactionDiscoveryOrMutation() {
    for (boolean automaticDiscovery : new boolean[] {false, true}) {
      SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 10.0);
      fluid.addComponent("methane", 5.0);
      fluid.addComponent("CO2", 0.5);
      fluid.addComponent("water", 55.508);
      fluid.addComponent("Na+", 1.0);
      fluid.addComponent("Cl-", 1.0);
      fluid.createDatabase(true);
      fluid.setMixingRule(10);
      String[] components = fluid.getComponentNames();
      PhaseInterface[] phases = fluid.getPhases().clone();
      double total = fluid.getTotalNumberOfMoles();
      ReactiveMultiphaseTPflash operation = new ReactiveMultiphaseTPflash(fluid);
      operation.setUseChemicalReactionInit(automaticDiscovery);

      IllegalStateException error = assertThrows(IllegalStateException.class, operation::run);
      assertTrue(error.getMessage().contains("requires initialized reactions"));
      assertFalse(operation.isConverged());
      assertFalse(fluid.isChemicalSystem());
      assertArrayEquals(components, fluid.getComponentNames());
      assertEquals(total, fluid.getTotalNumberOfMoles(), 0.0);
      for (int phase = 0; phase < phases.length; phase++) {
        assertSame(phases[phase], fluid.getPhases()[phase]);
      }
    }
  }

  /** A conservative single aqueous state is accepted and can be reflashed without claiming experimental accuracy. */
  @Test
  void acceptsAndReflashesConservativeAqueousState() {
    for (double saltMoles : new double[] {0.0, 1.0e-8, 0.1, 0.5}) {
      SystemElectrolyteCPAMM fluid = reactiveFeed("CO2", 1.0e-6, 0.001, saltMoles);
      fluid.setTemperature(303.15);
      fluid.setPressure(20.0);
      assertTrue(fluid.getReactionInitializationChargeAllowance() > 0.0);
      ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
      for (int attempt = 0; attempt < 2; attempt++) {
        operations.TPflash();
        assertEquals(1, fluid.getNumberOfPhases());
        assertTrue(fluid.hasPhaseType("aqueous"));
        assertEquals(saltMoles, fluid.getPhase("aqueous").getComponent("Na+").getNumberOfMolesInPhase(), 2.0e-9);
        assertEquals(1.0e-6, fluid.getPhase("aqueous").getComponent("methane").getNumberOfMolesInPhase(), 1.0e-12);
        assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2.0e-6);
        assertFalse(fluid.getReactiveEquilibriumQualification().isQualifiedForReactiveEquilibrium());
        assertFalse(fluid.reactiveFlashTrial);
        assertEquals(0.0, fluid.getReactionInitializationChargeAllowance(), 0.0);
      }
    }
  }

  /** Physical charge imbalance must not be confused with numerical reaction initialization. */
  @Test
  void initializationAllowanceDoesNotHideAnUnbalancedElectrolyteFeed() {
    SystemElectrolyteCPAMM fluid = reactiveFeed("CO2", 1.0e-6, 0.001, 1.0e-8);
    fluid.addComponent("Na+", 1.0e-3);
    fluid.setTemperature(303.15);
    fluid.setPressure(20.0);
    assertTrue(fluid.getReactionInitializationChargeAllowance() < 1.0e-8);
    assertRejectedWithoutMutation(fluid, false);
  }

  /** Positive spectator inventories require finite positive fugacity even when no second phase exists. */
  @Test
  void rejectsInvalidSpectatorFugacityInASingleAqueousPhase() {
    SystemElectrolyteCPAMM fluid = reactiveFeed("CO2", 1.0e-6, 0.001, 0.1);
    fluid.setTemperature(303.15);
    fluid.setPressure(20.0);
    new ThermodynamicOperations(fluid).TPflash();
    for (double invalidCoefficient : new double[] {Double.NaN, 0.0, -1.0, Double.POSITIVE_INFINITY}) {
      SystemElectrolyteCPAMM candidate = fluid.clone();
      candidate.init(1);
      candidate.getPhase("aqueous").getComponent("methane").setFugacityCoefficient(invalidCoefficient);
      IllegalStateException error = assertThrows(IllegalStateException.class,
          () -> ReactiveFlashAcceptance.validate(fluid, candidate, "Reactive CPA-MM flash", 0.0));
      assertTrue(error.getMessage().contains("invalid fugacity for methane"), error.getMessage());
    }
  }

  /**
   * Checks repeatable failure while preserving phase objects, overall amounts and reaction helpers.
   *
   * @param fluid initialized feed
   * @param alternate whether to use the modified RAND operation
   */
  private static void assertRejectedWithoutMutation(SystemElectrolyteCPAMM fluid, boolean alternate) {
    PhaseInterface[] phases = fluid.getPhases().clone();
    Object chemistry = fluid.getChemicalReactionOperations();
    double total = fluid.getTotalNumberOfMoles();
    double[] amounts = new double[fluid.getNumberOfComponents()];
    for (int index = 0; index < amounts.length; index++) {
      amounts[index] = fluid.getComponent(index).getNumberOfmoles();
    }
    int numberOfPhases = fluid.getNumberOfPhases();
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    for (int attempt = 0; attempt < 2; attempt++) {
      if (alternate) {
        assertThrows(IllegalStateException.class, operations::reactiveTPflash);
        assertFalse(((ReactiveMultiphaseTPflash) operations.getOperation()).isConverged());
      } else {
        IllegalStateException error = assertThrows(IllegalStateException.class, operations::TPflash);
        assertTrue(error.getMessage().contains("Reactive CPA-MM flash"), error.getMessage());
      }
      assertEquals(total, fluid.getTotalNumberOfMoles(), 0.0);
      assertEquals(numberOfPhases, fluid.getNumberOfPhases());
      assertSame(chemistry, fluid.getChemicalReactionOperations());
      for (int phase = 0; phase < phases.length; phase++) {
        assertSame(phases[phase], fluid.getPhases()[phase]);
      }
      for (int index = 0; index < amounts.length; index++) {
        assertEquals(amounts[index], fluid.getComponent(index).getNumberOfmoles(), 0.0);
      }
      assertFalse(fluid.reactiveFlashTrial);
    }
  }

  /**
   * Constructs an initialized synthetic gas-water-NaCl feed.
   *
   * @param gas acid gas name
   * @param methaneMoles spectator methane inventory
   * @param acidMoles molecular acid-gas inventory
   * @param saltMoles sodium chloride formula inventory
   * @return reactive CPA-MM fluid at 298.15 K and 10 bara
   */
  private static SystemElectrolyteCPAMM reactiveFeed(String gas, double methaneMoles, double acidMoles,
      double saltMoles) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, 10.0);
    fluid.addComponent("methane", methaneMoles);
    fluid.addComponent(gas, acidMoles);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Na+", saltMoles);
    fluid.addComponent("Cl-", saltMoles);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /** Recheck a coupled state and a changed-state clone against independent spectator inventories. */
  @Test
  void coupledGasBrinePreservesSpectators() {
    for (String gas : new String[] {"CO2", "H2S"}) {
      SystemElectrolyteCPAMM original = reactiveFeed(gas, 5.0, 0.05, 1.0);
      double sulfur = "H2S".equals(gas) ? sulfurInventory(original) : 0.0;
      ReactiveElectrolyteCPAMMFlash.solveCoupled(original);
      if ("H2S".equals(gas)) {
        assertEquals(sulfur, sulfurInventory(original), 5.0e-10);
      }
      SystemElectrolyteCPAMM copy = original.clone();
      for (int step = 0; step < 2; step++) {
        if (step == 1) {
          copy.setTemperature(318.15);
          copy.setPressure(50.0);
        }
        ReactiveElectrolyteCPAMMFlash.solveCoupled(copy);
        PhaseInterface liquid = copy.getPhase("aqueous");
        PhaseInterface vapor = copy.getPhase("gas");
        assertEquals(1.0, liquid.getComponent("Na+").getNumberOfMolesInPhase(), 1.0e-10);
        assertEquals(1.0, liquid.getComponent("Cl-").getNumberOfMolesInPhase(), 1.0e-10);
        assertEquals(0.0, liquid.getChargeResidualPerKgWater(), 1.0e-10);
        double methane = liquid.getComponent("methane").getNumberOfMolesInPhase()
            + vapor.getComponent("methane").getNumberOfMolesInPhase();
        assertEquals(5.0, methane, 1.0e-10);
        int index = liquid.getComponent(gas).getComponentNumber();
        assertEquals(0.0, Math.log(vapor.getFugacity(index) / liquid.getFugacity(index)), 1.0e-8);
        assertTrue(copy.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2.0e-6);
      }
      assertEquals(298.15, original.getTemperature(), 1.0e-12);
      assertEquals(10.0, original.getPressure(), 1.0e-12);
    }
  }

  /** Check the sulfur inventory in the individual phases at low H2S loading. */
  @Test
  void coupledFlashConservesSulfurAtLowLoading() {
    for (double loading : new double[] {0.01, 0.05}) {
      SystemElectrolyteCPAMM fluid = reactiveFeed("H2S", 5.0, loading, 1.0);
      double initial = sulfurInventory(fluid);
      ReactiveElectrolyteCPAMMFlash.solveCoupled(fluid);
      double actual = 0.0;
      for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
        for (String name : new String[] {"H2S", "HS-", "S--"}) {
          actual += fluid.getPhase(i).getComponent(name).getNumberOfMolesInPhase();
        }
      }
      assertEquals(initial, actual, 1e-10);
      assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= 2e-6);
    }
  }

  /**
   * Counts every sulfur-bearing species in the overall feed or the committed two-phase solution.
   *
   * @param fluid initialized hydrogen sulfide feed
   * @return total moles of sulfur
   */
  private static double sulfurInventory(SystemElectrolyteCPAMM fluid) {
    return fluid.getComponent("H2S").getNumberOfmoles() + fluid.getComponent("HS-").getNumberOfmoles()
        + fluid.getComponent("S--").getNumberOfmoles();
  }

  /** A large carbonic acid extent exceeds the mass tolerance and must roll back. */
  @Test
  void coupledFailureRollsBack() {
    SystemElectrolyteCPAMM fluid = largeCarbonFeed();
    PhaseInterface original = fluid.getPhase(0);
    assertThrows(IllegalStateException.class, () -> ReactiveElectrolyteCPAMMFlash.solveCoupled(fluid));
    assertSame(original, fluid.getPhase(0));
    assertEquals(5.0, fluid.getComponent("CO2").getNumberOfmoles(), 1.0e-14);
  }

  /**
   * Constructs a feed whose reaction extent exceeds the mass tolerance, because database molar masses are rounded.
   *
   * @return reactive CPA-MM fluid with 5 mol CO2 at 298.15 K and 50 bara
   */
  private static SystemElectrolyteCPAMM largeCarbonFeed() {
    SystemElectrolyteCPAMM fluid = reactiveFeed("CO2", 5.0, 5.0, 1.0);
    fluid.setPressure(50.0);
    return fluid;
  }

  /** Exercise the original loading in both orders with reaction-consistent product masses. */
  @Test
  void stoichiometricFeedClosesOriginalCase() {
    for (String acid : new String[] {"CO2", "H2S"}) {
      String[] names = {"methane", acid, "water", "Na+", "Cl-"};
      double[] amounts = {5.0, "CO2".equals(acid) ? 0.5 : 0.05, 55.508, 1.0, 1.0};
      double first = Double.NaN;
      for (int order = 0; order < 2; order++) {
        SystemElectrolyteCPAMM input = new SystemElectrolyteCPAMM(298.15, 10.0);
        for (int i = 0; i < names.length; i++) {
          int index = order == 0 ? i : names.length - 1 - i;
          input.addComponent(names[index], amounts[index]);
        }
        SystemElectrolyteCPAMM fluid = ReactiveElectrolyteCPAMMFlash.prepareStoichiometricFeed(input);
        assertFalse(input.isChemicalSystem());
        assertEquals(5, input.getNumberOfComponents());
        fluid.createDatabase(true);
        fluid.setMixingRule(10);
        fluid.setMultiPhaseCheck(true);
        double before = inventoryMass(fluid);
        ReactiveElectrolyteCPAMMFlash.solveCoupled(fluid);
        assertEquals(before, inventoryMass(fluid), 1.0e-10);
        PhaseInterface liquid = fluid.getPhase("aqueous");
        double dissolved = liquid.getComponent(acid).getMolalityPerKgWater(liquid);
        assertTrue(dissolved > 0.0);
        if (order == 0) {
          first = dissolved;
        } else {
          assertEquals(first, dissolved, 1.0e-9);
        }
      }
    }
  }

  /**
   * Computes mass from the overall reactive inventory.
   *
   * @param fluid candidate fluid
   * @return total mass in kg
   */
  private static double inventoryMass(SystemElectrolyteCPAMM fluid) {
    double mass = 0.0;
    for (int index = 0; index < fluid.getNumberOfComponents(); index++) {
      mass += fluid.getComponent(index).getNumberOfmoles() * fluid.getComponent(index).getMolarMass();
    }
    return mass;
  }
}
