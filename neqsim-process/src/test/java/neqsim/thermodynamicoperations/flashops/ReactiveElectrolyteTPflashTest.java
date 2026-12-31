package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.ReactiveIonicFlashRecovery;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphaseTPflash;

/**
 * Checks that the ordinary TP flash of reactive electrolyte fluids conserves the feed and reaches phase equilibrium.
 *
 * <p>
 * All balances are summed from the returned phases, so they do not depend on the overall amounts kept by the solver.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ReactiveElectrolyteTPflashTest {
  /** Species containing one inorganic carbon atom. */
  private static final String[] CARBON = {"CO2", "HCO3-", "CO3--"};

  /** Molecular and protonated amine. */
  private static final String[] AMINE = {"MDEA", "MDEA+"};

  /** Molecular and dissociated hydrogen sulfide. */
  private static final String[] SULFUR = {"H2S", "HS-", "S--"};

  /**
   * Create a fluid with initialized reactions.
   *
   * @param model CPA, CPA-molal, FURST or PITZER
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param multiphase whether to search for more than two phases
   * @param feed component names and amounts in mol, as "name=amount" separated by blanks
   * @return fluid ready for a flash
   */
  private static SystemInterface create(String model, double temperature, double pressure, boolean multiphase,
      String feed) {
    SystemInterface fluid;
    if ("PITZER".equals(model)) {
      fluid = new SystemPitzer(temperature, pressure);
    } else if ("FURST".equals(model)) {
      fluid = new SystemFurstElectrolyteEos(temperature, pressure);
    } else {
      SystemElectrolyteCPAstatoil cpa = new SystemElectrolyteCPAstatoil(temperature, pressure);
      cpa.setUseMolalCarbonateChemistry("CPA-molal".equals(model));
      fluid = cpa;
    }
    for (String entry : feed.split(" ")) {
      String[] parts = entry.split("=");
      fluid.addComponent(parts[0], Double.parseDouble(parts[1]));
    }
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    if ("PITZER".equals(model)) {
      fluid.setMixingRule("classic");
    } else {
      fluid.setMixingRule("FURST".equals(model) ? 4 : 10);
    }
    fluid.setMultiPhaseCheck(multiphase);
    return fluid;
  }

  /**
   * Sum species amounts over the returned phases.
   *
   * @param fluid flashed fluid
   * @param names species to sum, absent names are skipped
   * @return amount in mol
   */
  private static double amount(SystemInterface fluid, String... names) {
    double sum = 0.0;
    for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
      for (String name : names) {
        if (fluid.getPhase(j).hasComponent(name)) {
          sum += fluid.getPhase(j).getComponent(name).getNumberOfMolesInPhase();
        }
      }
    }
    return sum;
  }

  /**
   * Read one amount from a feed description.
   *
   * @param feed component names and amounts
   * @param name component to read
   * @return amount in mol, or zero for an absent component
   */
  private static double fed(String feed, String name) {
    for (String entry : feed.split(" ")) {
      if (entry.startsWith(name + "=")) {
        return Double.parseDouble(entry.substring(name.length() + 1));
      }
    }
    return 0.0;
  }

  /**
   * Check the returned phases against the feed, the phase equilibrium and the declared reactions.
   *
   * @param fluid flashed fluid
   * @param feed component names and amounts in mol
   */
  private static void assertEquilibrium(SystemInterface fluid, String feed) {
    assertTrue(fluid.hasPhaseType(PhaseType.GAS) && fluid.hasPhaseType(PhaseType.AQUEOUS));
    for (String name : new String[] {"methane", "n-heptane", "Na+", "Cl-"}) {
      double expected = fed(feed, name);
      assertEquals(expected, amount(fluid, name), 1.0e-7 * Math.max(expected, 0.01), name);
    }
    assertEquals(fed(feed, "CO2"), amount(fluid, CARBON), 1.0e-7, "carbon");
    assertEquals(fed(feed, "MDEA"), amount(fluid, AMINE), 1.0e-7, "amine");
    assertEquals(fed(feed, "H2S"), amount(fluid, SULFUR), 1.0e-7, "sulfur");
    PhaseInterface reference = fluid.getPhase(0);
    double charge = 0.0;
    for (int i = 0; i < reference.getNumberOfComponents(); i++) {
      double ionicCharge = reference.getComponent(i).getIonicCharge();
      for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
        PhaseInterface phase = fluid.getPhase(j);
        String label = phase.getComponent(i).getComponentName() + " in " + phase.getType();
        if (ionicCharge == 0.0) {
          assertEquals(0.0, Math.log(phase.getFugacity(i) / reference.getFugacity(i)), 1.0e-4, label);
        } else {
          double moles = phase.getComponent(i).getNumberOfMolesInPhase();
          charge += ionicCharge * moles;
          if (phase.getType() != PhaseType.AQUEOUS) {
            assertEquals(0.0, moles, 1.0e-20, label);
          }
        }
      }
    }
    assertEquals(0.0, charge, 1.0e-9, "charge");
    assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 3.0e-3);
  }

  /**
   * The ordinary flash must hold the whole feed in phases at equilibrium, and agree with the independent coupled flash
   * started from the feed.
   *
   * @param model fluid model
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param multiphase whether to search for more than two phases
   * @param feed component names and amounts in mol
   */
  @Tag("slow")
  @ParameterizedTest
  @CsvSource({"FURST, 303.15, 14, true, methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.1",
      "FURST, 303.15, 14, false, methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.1",
      "FURST, 323.15, 30, true, n-heptane=0.5 methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.1",
      "FURST, 313.15, 10, true, methane=5 CO2=0.3 water=9 MDEA=1",
      "CPA, 303.15, 14, false, methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.1",
      "CPA, 303.15, 14, true, methane=7 CO2=0.5 water=2.3",
      "CPA, 323.15, 30, true, n-heptane=0.5 methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.1",
      "CPA, 313.15, 20, true, methane=7 CO2=0.3 H2S=0.1 water=3 Na+=0.05 Cl-=0.05",
      "CPA, 313.15, 10, true, methane=5 CO2=0.3 water=9 MDEA=1",
      "CPA, 313.15, 10, false, methane=5 CO2=0.3 water=9 MDEA=1",
      "CPA, 323.15, 30, true, methane=5 CO2=0.3 water=9 MDEA=1 n-heptane=0.5",
      "CPA, 313.15, 20, true, methane=5 CO2=0.2 H2S=0.1 water=9 MDEA=1",
      "CPA-molal, 313.15, 10, true, methane=5 CO2=0.3 water=9 MDEA=1",
      "PITZER, 303.15, 14, false, methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.1"})
  void conservesFeedAndReachesPhaseEquilibrium(String model, double temperature, double pressure, boolean multiphase,
      String feed) {
    SystemInterface fluid = create(model, temperature, pressure, multiphase, feed);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    assertEquilibrium(fluid, feed);

    SystemInterface coupled = create(model, temperature, pressure, multiphase, feed);
    ThermodynamicOperations coupledOperations = new ThermodynamicOperations(coupled);
    coupledOperations.reactiveTPflash();
    assertTrue(((ReactiveMultiphaseTPflash) coupledOperations.getOperation()).isConverged());
    assertEquals(coupled.getNumberOfPhases(), fluid.getNumberOfPhases());
    PhaseInterface expected = coupled.getPhase("aqueous");
    PhaseInterface actual = fluid.getPhase("aqueous");
    assertEquals(coupled.getBeta(coupled.getPhaseNumberOfPhase("aqueous")),
        fluid.getBeta(fluid.getPhaseNumberOfPhase("aqueous")), 1.0e-6);
    for (String name : new String[] {"CO2", "HCO3-", "H3O+"}) {
      double value = expected.getComponent(name).getx();
      assertEquals(value, actual.getComponent(name).getx(), 1.0e-3 * value, name);
    }

    operations.TPflash();
    assertEquilibrium(fluid, feed);
    assertEquals(expected.getComponent("CO2").getx(), fluid.getPhase("aqueous").getComponent("CO2").getx(),
        1.0e-3 * expected.getComponent("CO2").getx());
  }

  /**
   * Feeds for which the ordinary solver throws must return the coupled solution instead.
   *
   * @param model fluid model
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param feed component names and amounts in mol
   */
  @ParameterizedTest
  @CsvSource({"CPA, 313.15, 10, CO2=0.3 water=9 MDEA=1", "CPA-molal, 298.15, 50, CO2=0.001 water=1 Na+=0.01 Cl-=0.01"})
  void recoversFromFailedOrdinarySolve(String model, double temperature, double pressure, String feed) {
    SystemInterface fluid = create(model, temperature, pressure, true, feed);
    assertDoesNotThrow(() -> new ThermodynamicOperations(fluid).TPflash());
    assertEquals(fed(feed, "CO2"), amount(fluid, CARBON), 1.0e-7);
    assertEquals(fed(feed, "MDEA"), amount(fluid, AMINE), 1.0e-7);
    assertEquals(fed(feed, "Na+"), amount(fluid, "Na+"), 1.0e-9);
    assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 2.0e-6);
  }

  /** A water analysis with a rounded charge balance must keep its salt and its net charge. */
  @Test
  void conservesSaltOfSlightlyChargedFeed() {
    SystemInterface fluid = create("FURST", 303.15, 14.0, true, "methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.0999");
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(0.1, amount(fluid, "Na+"), 1.0e-9);
    assertEquals(0.0999, amount(fluid, "Cl-"), 1.0e-9);
    assertEquals(0.5, amount(fluid, CARBON), 1.0e-7);
    assertEquals(1.0e-4, fluid.getChemicalReactionOperations().getReactivePhaseChargeMoles(), 1.0e-9);
  }

  /** No neutral aqueous phase can hold a feed dosed with one ion only, so the coupled solver must not be started. */
  @Test
  void rejectsStronglyChargedFeedWithoutSolving() {
    SystemInterface fluid = create("CPA", 303.15, 14.0, true, "methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.05");
    double[] feed = ReactiveIonicFlashRecovery.readInventory(fluid);
    assertFalse(ReactiveIonicFlashRecovery.recover(fluid, feed, candidate -> {
      throw new AssertionError("The solver was started for a charged feed");
    }).isEmpty());
    assertEquals(0.1, fluid.getComponent("Na+").getNumberOfmoles(), 1.0e-12);
  }

  /** The check must notice missing salt and unequal fugacities, and a failed recovery must not change the fluid. */
  @Test
  void detectsInconsistentEndpointAndKeepsItWhenRecoveryFails() {
    SystemInterface fluid = create("FURST", 303.15, 14.0, true, "methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.1");
    double[] feed = ReactiveIonicFlashRecovery.readInventory(fluid);
    new ThermodynamicOperations(fluid).TPflash();
    assertTrue(ReactiveIonicFlashRecovery.isConsistent(fluid, feed));

    double[] saltier = feed.clone();
    saltier[fluid.getPhase(0).getComponent("Na+").getComponentNumber()] += 0.01;
    saltier[fluid.getPhase(0).getComponent("Cl-").getComponentNumber()] += 0.01;
    assertFalse(ReactiveIonicFlashRecovery.isConsistent(fluid, saltier));

    PhaseInterface aqueous = fluid.getPhase("aqueous");
    double sodium = aqueous.getComponent("Na+").getNumberOfMolesInPhase();
    assertFalse(ReactiveIonicFlashRecovery.recover(fluid, saltier, candidate -> false).isEmpty());
    // A solver that claims success without solving anything must be rejected by the acceptance checks.
    assertFalse(ReactiveIonicFlashRecovery.recover(fluid, saltier, candidate -> true).isEmpty());
    assertEquals(aqueous, fluid.getPhase("aqueous"));
    assertEquals(sodium, fluid.getPhase("aqueous").getComponent("Na+").getNumberOfMolesInPhase(), 0.0);

    aqueous.getComponent("CO2").setx(2.0 * aqueous.getComponent("CO2").getx());
    assertFalse(ReactiveIonicFlashRecovery.isConsistent(fluid, feed));
  }

  /** Requests with their own solver or acceptance rules are left alone. */
  @Test
  void excludesOtherReactiveWorkflows() {
    SystemInterface fluid = create("CPA", 303.15, 14.0, true, "methane=7 CO2=0.5 water=2.3 Na+=0.1 Cl-=0.1");
    assertTrue(ReactiveIonicFlashRecovery.appliesTo(fluid));
    fluid.setHydrateCheck(true);
    assertFalse(ReactiveIonicFlashRecovery.appliesTo(fluid));
    SystemInterface glycol = create("CPA", 303.15, 14.0, true, "methane=7 CO2=0.5 water=2.3 MEG=0.2 Na+=0.1 Cl-=0.1");
    assertFalse(ReactiveIonicFlashRecovery.appliesTo(glycol));
  }
}
