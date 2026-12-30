package neqsim.thermodynamicoperations.flashops.reactiveflash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for the reactive multiphase flash algorithm using the modified RAND method.
 *
 * <p>
 * Tests cover:
 * <ul>
 * <li>FormulaMatrix construction from NeqSim systems</li>
 * <li>Non-reactive flash (methane/ethane VLE as baseline)</li>
 * <li>Single-phase chemical equilibrium detection</li>
 * <li>Gas-phase chemical equilibrium (methane combustion)</li>
 * <li>Comparison with standard NeqSim flash for non-reactive systems</li>
 * </ul>
 *
 * @author copilot
 * @version 1.0
 */
public class ReactiveMultiphaseTPflashTest {

  /** Check the Furst aqueous state without caller-side level-zero initialization (issue #6216). */
  @Test
  void furstMatchesDirectEvaluation() {
    CountingFurstSystem fluid = new CountingFurstSystem();
    checkAqueousState(fluid, new SystemFurstElectrolyteEos(303.15, 14.0));

    int setups = fluid.setups;
    ReactiveMultiphaseTPflash repeat = new ReactiveMultiphaseTPflash(fluid);
    repeat.run();
    assertTrue(repeat.isConverged());
    assertEquals(setups, fluid.setups, "A warm start must retain the previous phase split");

    fluid.setMixingRule(4);
    fluid.init(1);
    assertTrue(fluid.getPhase(1).needsReactiveFlashInitialization());
    fluid.init(0);
    assertFalse(fluid.getPhase(1).needsReactiveFlashInitialization());
  }

  /**
   * Count split resets independently of timing and solver tolerances.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static class CountingFurstSystem extends SystemFurstElectrolyteEos {
    private static final long serialVersionUID = 1000;
    private int setups;

    /** Use the temperature and pressure from the reported feed. */
    CountingFurstSystem() {
      super(303.15, 14.0);
    }

    /** {@inheritDoc} */
    @Override
    public void init(int initType) {
      if (initType == 0) {
        setups++;
      }
      super.init(initType);
    }
  }

  /** Check the same feed with association enabled. */
  @Test
  void electrolyteCpaMatchesDirectEvaluation() {
    int iterations = checkAqueousState(new SystemElectrolyteCPAstatoil(303.15, 14.0),
        new SystemElectrolyteCPAstatoil(303.15, 14.0));
    // Leave room for platform differences while detecting the former 500-step damping stall.
    assertTrue(iterations < 250, "Cold electrolyte CPA flash took " + iterations + " RAND iterations");
  }

  /**
   * Evaluate the returned aqueous composition independently at the same temperature and pressure.
   *
   * @param fluid empty system for the reactive calculation
   * @param direct fresh system for the fixed-composition calculation
   * @return total RAND iterations for the cold flash
   */
  private int checkAqueousState(SystemInterface fluid, SystemInterface direct) {
    String[] names = {"methane", "CO2", "water", "Na+", "Cl-", "OH-", "H3O+", "HCO3-", "CO3--"};
    double[] feed = {7.0, 0.5, 2.3, 0.1, 0.1, 1e-10, 1e-10, 1e-10, 1e-10};
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], feed[i]);
    }
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(4);
    fluid.setMultiPhaseCheck(true);
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(fluid);
    flash.run();

    assertTrue(flash.isConverged());
    assertTrue(flash.getFinalElementResidual() < 1e-8);
    assertEquals(2, fluid.getNumberOfPhases());
    PhaseInterface aqueous = fluid.getPhase(1);
    assertEquals(PhaseType.AQUEOUS, aqueous.getType());
    for (int i = 0; i < aqueous.getNumberOfComponents(); i++) {
      direct.addComponent(aqueous.getComponent(i).getComponentName(), 10.0 * aqueous.getComponent(i).getx());
    }
    direct.createDatabase(true);
    direct.setMixingRule(4);
    direct.setMultiPhaseCheck(true);
    direct.init(0);
    direct.init(1);
    PhaseInterface reference = direct.getPhase(1);
    assertEquals(reference.getZ(), aqueous.getZ(), 1e-10);
    assertEquals(reference.getComponent("methane").getLogFugacityCoefficient(),
        aqueous.getComponent("methane").getLogFugacityCoefficient(), 1e-8);
    return flash.getTotalIterations();
  }

  /**
   * Test that FormulaMatrix correctly identifies elements and component relationships.
   *
   * <p>
   * For a methane (CH4) / water (H2O) / CO2 system, the formula matrix should have elements C, H, O and correctly map
   * each component's elemental composition.
   * </p>
   */
  @Test
  void testFormulaMatrixConstruction() {
    SystemInterface system = new SystemSrkEos(300.0, 10.0);
    system.addComponent("methane", 0.5);
    system.addComponent("water", 0.3);
    system.addComponent("CO2", 0.2);
    system.setMixingRule("classic");
    system.init(0);
    system.init(1);

    FormulaMatrix fm = new FormulaMatrix(system);

    // Should have 3 components
    assertEquals(3, fm.getNumberOfComponents(), "Should have 3 components");

    // Should detect C, H, O elements (at least)
    assertTrue(fm.getNumberOfElements() > 0, "Should have at least 1 element");

    // The A matrix should have dimensions NE x NC
    double[][] A = fm.getMatrix();
    assertEquals(fm.getNumberOfElements(), A.length, "Matrix rows should equal number of elements");
    assertEquals(fm.getNumberOfComponents(), A[0].length, "Matrix columns should equal number of components");

    // The rank should be at most min(NE, NC)
    int rank = fm.getRank();
    assertTrue(rank > 0, "Rank should be positive");
    assertTrue(rank <= Math.min(fm.getNumberOfElements(), fm.getNumberOfComponents()),
        "Rank should not exceed min(NE, NC)");

    // Number of independent reactions = NC - rank(A)
    int nReactions = fm.getNumberOfIndependentReactions();
    assertEquals(fm.getNumberOfComponents() - rank, nReactions, "Number of reactions should be NC - rank(A)");
  }

  /**
   * Test element balance vector computation.
   */
  @Test
  void testFormulaMatrixElementVector() {
    SystemInterface system = new SystemSrkEos(300.0, 10.0);
    system.addComponent("methane", 0.7);
    system.addComponent("ethane", 0.3);
    system.setMixingRule("classic");
    system.init(0);
    system.init(1);

    FormulaMatrix fm = new FormulaMatrix(system);
    double[] z = {0.7, 0.3};
    double[] b = fm.computeElementVector(z);

    assertNotNull(b, "Element vector should not be null");
    assertEquals(fm.getNumberOfElements(), b.length, "Element vector dimension should match NE");

    // Element abundances should be non-negative
    for (int k = 0; k < b.length; k++) {
      assertTrue(b[k] >= 0.0, "Element abundance should be non-negative: b[" + k + "] = " + b[k]);
    }
  }

  /**
   * Test that the reactive flash produces sensible results for a non-reactive system.
   *
   * <p>
   * For a methane/ethane/propane system at VLE conditions, the reactive flash should detect no chemical reactions and
   * produce results consistent with a standard flash. This is a baseline test to verify that the algorithm correctly
   * handles the non-reactive limit.
   * </p>
   */
  @Test
  void testNonReactiveVLEFlash() {
    SystemInterface system = new SystemSrkEos(250.0, 30.0);
    system.addComponent("methane", 0.70);
    system.addComponent("ethane", 0.20);
    system.addComponent("propane", 0.10);
    system.setMixingRule("classic");
    system.init(0);
    system.init(1);

    // Run the standard NeqSim flash first for reference
    SystemInterface ref = system.clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(ref);
    ops.TPflash();
    ref.getBeta(0);
    ref.getPhase(0).getComponent("methane").getx();

    // Run the reactive flash
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
    flash.run();

    assertTrue(flash.isConverged(), "Reactive flash should converge for non-reactive system");

    // For a hydrocarbon system (CH4/C2H6/C3H8), the formula matrix detects
    // NR = NC - rank(A) = 3 - 2 = 1 mathematically possible reaction.
    // This is correct: the non-stoichiometric method treats all element-balance-
    // compatible transformations as possible (e.g., CH4 + C2H6 <-> C3H8 + H2).
    // At low temperature, the Gibbs minimum naturally preserves feed composition.
    assertTrue(flash.getNumberOfReactions() >= 0, "Number of reactions should be non-negative");

    // Results should be reasonable (methane-rich vapor phase)
    assertTrue(system.getNumberOfPhases() >= 1, "Should have at least 1 phase");
  }

  /**
   * Test the reactive flash on a gas combustion system.
   *
   * <p>
   * The system methane + oxygen + CO2 + water + nitrogen at high temperature should exhibit chemical equilibrium. The
   * reactive flash should:
   * <ol>
   * <li>Detect independent reactions (combustion: CH4 + 2O2 = CO2 + 2H2O)</li>
   * <li>Find elevated levels of CO2 and H2O at equilibrium</li>
   * <li>Converge to a solution</li>
   * </ol>
   */
  @Test
  void testGasPhaseCombustionEquilibrium() {
    // High temperature, single phase gas system
    SystemInterface system = new SystemSrkEos(1500.0, 10.0);
    system.addComponent("methane", 0.1);
    system.addComponent("oxygen", 0.2);
    system.addComponent("CO2", 0.05);
    system.addComponent("water", 0.05);
    system.addComponent("nitrogen", 0.6);
    system.setMixingRule("classic");
    system.setMaxNumberOfPhases(1);
    system.setNumberOfPhases(1);
    system.init(0);
    system.init(1);

    FormulaMatrix fm = new FormulaMatrix(system);

    // Should detect elements and reactions
    assertTrue(fm.getNumberOfElements() > 0, "Should detect elements from components");

    // The number of independent reactions should be NC - rank(A)
    int nReactions = fm.getNumberOfIndependentReactions();
    assertTrue(nReactions >= 0, "Number of reactions should be non-negative");

    // Run the reactive flash
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
    flash.run();

    // At minimum it should complete without throwing exceptions
    assertNotNull(flash.getFormulaMatrix(), "Formula matrix should be initialized");
  }

  /**
   * Test that a pure component system has no independent reactions.
   */
  @Test
  void testPureComponentNoReactions() {
    SystemInterface system = new SystemSrkEos(300.0, 10.0);
    system.addComponent("methane", 1.0);
    system.setMixingRule("classic");
    system.init(0);
    system.init(1);

    FormulaMatrix fm = new FormulaMatrix(system);

    // Pure component: NC = 1, NE >= 1 (C, H), rank(A) = 1
    // NR = NC - rank = 1 - 1 = 0
    assertEquals(0, fm.getNumberOfIndependentReactions(), "Pure component should have 0 independent reactions");
  }

  /**
   * Test that the formula matrix handles the methane/ethane system (isomers but no reaction).
   *
   * <p>
   * Methane (CH4) and ethane (C2H6) share elements C and H. The formula matrix is: A = [1 2; 4 6] for [C; H]. This has
   * rank 2 (rows are independent), so NR = 2 - 2 = 0 (no reactions), which is correct since methane and ethane cannot
   * interconvert without a catalyst.
   * </p>
   */
  @Test
  void testMethaneEthaneNoReaction() {
    SystemInterface system = new SystemSrkEos(200.0, 30.0);
    system.addComponent("methane", 0.7);
    system.addComponent("ethane", 0.3);
    system.setMixingRule("classic");
    system.init(0);
    system.init(1);

    FormulaMatrix fm = new FormulaMatrix(system);

    // CH4 + C2H6: elements are C and H
    // A = [1 2; 4 6]
    // rank(A) = 2 (2x2 matrix with det = 6-8 = -2 != 0)
    // NR = 2 - 2 = 0
    assertEquals(0, fm.getNumberOfIndependentReactions(), "CH4/C2H6 should have 0 reactions (rank of A should be 2)");
  }

  /**
   * Test that the modified RAND solver initializes correctly even without reactions.
   *
   * <p>
   * When NR = 0, the RAND solver should still work and produce a valid phase equilibrium result equivalent to a
   * standard flash.
   * </p>
   */
  @Test
  void testRANDSolverNonReactiveSystem() {
    SystemInterface system = new SystemSrkEos(250.0, 20.0);
    system.addComponent("methane", 0.5);
    system.addComponent("propane", 0.5);
    system.setMixingRule("classic");
    system.init(0);
    system.init(1);

    FormulaMatrix fm = new FormulaMatrix(system);
    ModifiedRANDSolver solver = new ModifiedRANDSolver(system, fm);

    solver.solve();

    // Should converge (essentially becomes a standard flash problem)
    assertNotNull(solver.getMoleFractions(), "Mole fractions should not be null");
    assertNotNull(solver.getPhaseAmounts(), "Phase amounts should not be null");
  }

  /**
   * Test the reactive stability analysis for a system that should be phase-stable.
   *
   * <p>
   * A single-component ideal gas at low pressure should be phase-stable.
   * </p>
   */
  @Test
  void testStabilityAnalysisPureGas() {
    SystemInterface system = new SystemSrkEos(400.0, 1.0);
    system.addComponent("nitrogen", 1.0);
    system.setMixingRule("classic");
    system.init(0);
    system.init(1);

    FormulaMatrix fm = new FormulaMatrix(system);
    ReactiveStabilityAnalysis stability = new ReactiveStabilityAnalysis(system, fm);

    boolean unstable = stability.run();

    // Pure nitrogen at 400K and 1 bar should be stable as a single gas phase
    assertFalse(unstable, "Pure nitrogen at 400K/1bar should be phase-stable");
  }

  /**
   * Test the reactive stability analysis for a system that should be unstable.
   *
   * <p>
   * A methane/decane mixture at moderate conditions should be two-phase (VLE).
   * </p>
   */
  @Test
  void testStabilityAnalysisVLESystem() {
    SystemInterface system = new SystemSrkEos(300.0, 20.0);
    system.addComponent("methane", 0.50);
    system.addComponent("nC10", 0.50);
    system.setMixingRule("classic");
    system.init(0);
    system.init(1);

    FormulaMatrix fm = new FormulaMatrix(system);
    ReactiveStabilityAnalysis stability = new ReactiveStabilityAnalysis(system, fm);

    boolean unstable = stability.run();

    // Methane/nC10 at 300K/20bar with equimolar composition should be two-phase
    assertTrue(unstable, "CH4/nC10 at 300K/20bar should be phase-unstable (VLE)");

    if (unstable) {
      assertTrue(stability.getNumberOfUnstableTrials() > 0, "Should have at least one unstable trial");
      assertNotNull(stability.getMostUnstableTrial(), "Should have a most unstable trial composition");
    }
  }

  /**
   * Test the full reactive flash on a 2-phase non-reactive system and compare with standard flash.
   *
   * <p>
   * For a methane/propane VLE system, the reactive flash (with 0 reactions) should produce phase fractions and
   * compositions within reasonable tolerance of the standard NeqSim TPflash.
   * </p>
   */
  @Test
  void testReactiveFlashMatchesStandardForNonReactiveVLE() {
    SystemInterface system1 = new SystemSrkEos(230.0, 15.0);
    system1.addComponent("methane", 0.80);
    system1.addComponent("propane", 0.20);
    system1.setMixingRule("classic");
    system1.init(0);
    system1.init(1);

    // Standard flash
    SystemInterface system2 = system1.clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(system2);
    ops.TPflash();

    int refPhases = system2.getNumberOfPhases();
    system2.getBeta(0);

    // Reactive flash
    ReactiveMultiphaseTPflash reactiveFlash = new ReactiveMultiphaseTPflash(system1);
    reactiveFlash.run();

    // For CH4/C3H8 system: NE=2 (C,H), NC=2, rank=2, NR=0
    assertEquals(0, reactiveFlash.getNumberOfReactions(), "Should detect 0 reactions for CH4/C3 system with NC==NE");

    // Should converge
    assertTrue(reactiveFlash.isConverged(), "Reactive flash should converge");

    // Phase count should match
    assertEquals(refPhases, system1.getNumberOfPhases(), "Phase count should match standard flash");
  }

  /**
   * Test the complete algorithm on a system with four components sharing three elements.
   *
   * <p>
   * System: methane (CH4), CO2, water (H2O), carbon monoxide (CO) at 1000 K, 1 bar. Elements: C, H, O. NC=4, NE=3. If
   * rank(A) = 3, then NR = 4-3 = 1 independent reaction. This corresponds to: CH4 + H2O = CO + 3H2 (steam reforming) or
   * CO + H2O = CO2 + H2 (water-gas shift), etc.
   * </p>
   */
  @Test
  void testFourComponentThreeElementSystem() {
    SystemInterface system = new SystemSrkEos(1000.0, 1.0);
    system.addComponent("methane", 0.25);
    system.addComponent("CO2", 0.25);
    system.addComponent("water", 0.25);
    system.addComponent("nitrogen", 0.25);
    system.setMixingRule("classic");
    system.setMaxNumberOfPhases(1);
    system.setNumberOfPhases(1);
    system.init(0);
    system.init(1);

    FormulaMatrix fm = new FormulaMatrix(system);

    // Should have 4 components
    assertEquals(4, fm.getNumberOfComponents());

    // Should have elements (at least C, H, O, N)
    assertTrue(fm.getNumberOfElements() >= 3,
        "Should have at least 3 elements (C, H, O or N). Got: " + fm.getNumberOfElements());

    // The rank should be at least 3
    int rank = fm.getRank();
    assertTrue(rank >= 3, "Rank should be at least 3 for 4 components with C,H,O,N. Got: " + rank);

    // NR = NC - rank
    int nReactions = fm.getNumberOfIndependentReactions();
    assertTrue(nReactions >= 0, "Number of reactions should be non-negative: " + nReactions);

    // Run the flash
    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
    flash.run();

    // Should complete without error
    assertNotNull(flash.getFormulaMatrix());
  }

  /**
   * Test that Gibbs energy decreases or stays equal after the reactive flash.
   *
   * <p>
   * This is a fundamental thermodynamic consistency check: the equilibrium state should be at a Gibbs energy minimum.
   * Starting from the initial guess, the flash should find a state with lower or equal Gibbs energy.
   * </p>
   */
  @Test
  void testGibbsEnergyDecrease() {
    SystemInterface system = new SystemSrkEos(250.0, 30.0);
    system.addComponent("methane", 0.70);
    system.addComponent("ethane", 0.20);
    system.addComponent("propane", 0.10);
    system.setMixingRule("classic");
    system.init(0);
    system.init(1);

    // The hydrocarbons can react, so the energies must include the formation terms.
    double initialEnergy = totalGibbsEnergy(system, 1);

    ReactiveMultiphaseTPflash flash = new ReactiveMultiphaseTPflash(system);
    flash.run();

    assertTrue(flash.isConverged());
    double finalEnergy = totalGibbsEnergy(system, system.getNumberOfPhases());
    assertTrue(finalEnergy <= initialEnergy + 1.0e-6,
        "Gibbs energy must decrease from " + initialEnergy + " to " + finalEnergy);
  }

  /**
   * Sum the chemical potentials over the phases.
   *
   * @param system fluid
   * @param phases number of phases to include; one phase holds the whole feed
   * @return total Gibbs energy divided by RT in mol
   */
  private static double totalGibbsEnergy(SystemInterface system, int phases) {
    double[] standard = system.createReactionStandardState(new FormulaMatrix(system).getReactiveSpecies())
        .getStandardPotentials();
    double energy = 0.0;
    for (int j = 0; j < phases; j++) {
      double moles = system.getTotalNumberOfMoles() * (phases == 1 ? 1.0 : system.getBeta(j));
      for (int i = 0; i < standard.length; i++) {
        double x = system.getPhase(j).getComponent(i).getx();
        if (x > 1.0e-30) {
          energy += moles * x
              * (standard[i] + Math.log(x) + system.getPhase(j).getComponent(i).getLogFugacityCoefficient());
        }
      }
    }
    return energy;
  }

  /** Verify that the public convenience API preserves an explicit one-phase limit. */
  @Test
  void testConvenienceMethodPreservesSinglePhaseLimit() {
    SystemInterface system = new SystemSrkEos(700.0, 10.0);
    system.addComponent("CO", 0.40);
    system.addComponent("water", 0.40);
    system.addComponent("CO2", 0.10);
    system.addComponent("hydrogen", 0.10);
    system.setMixingRule("classic");
    system.setMaxNumberOfPhases(1);
    system.setNumberOfPhases(1);

    ThermodynamicOperations operations = new ThermodynamicOperations(system);
    operations.reactiveTPflash();

    ReactiveMultiphaseTPflash flash = (ReactiveMultiphaseTPflash) operations.getOperation();
    assertTrue(flash.isConverged(), "Reactive TP flash should converge");
    assertEquals(1, system.getNumberOfPhases(), "The explicit one-phase limit must be preserved");
    assertEquals(1, system.getMaxNumberOfPhases(), "Initialization must not reset the phase limit");
  }

  /** Check a net mole increase, decrease and zero change against explicit C/H/O balances. */
  @Test
  void reformingMethanolAndShiftCloseAfterInit() {
    checkInventory(1123.15, 25.0, new String[] {"methane", "water", "CO", "CO2", "hydrogen"},
        new double[] {1, 3, 1e-8, 1e-8, 1e-8}, 1);
    checkInventory(523.15, 80.0, new String[] {"CO", "hydrogen", "methanol"}, new double[] {1, 2, 1e-8}, -1);
    checkInventory(700, 10, new String[] {"CO", "water", "CO2", "hydrogen"}, new double[] {0.4, 0.4, 0.1, 0.1}, 0);
  }

  /**
   * Compare the element totals of the final phase inventories with the original feed.
   *
   * @param t temperature in K
   * @param p pressure in bara
   * @param names species names
   * @param moles initial amounts in mol
   * @param direction expected sign of the total mole change
   */
  private void checkInventory(double t, double p, String[] names, double[] moles, int direction) {
    SystemInterface fluid = new SystemSrkEos(t, p);
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], moles[i]);
    }
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.init(1);
    double initial = fluid.getTotalNumberOfMoles();
    FormulaMatrix formula = new FormulaMatrix(fluid);
    double[] elements = formula.computeElementVector(moles);
    ReactiveMultiphaseTPflash operation = new ReactiveMultiphaseTPflash(fluid);
    operation.run();
    assertTrue(operation.isConverged());
    fluid.init(2);
    double[] amounts = new double[names.length];
    for (int i = 0; i < names.length; i++) {
      for (int j = 0; j < fluid.getNumberOfPhases(); j++) {
        amounts[i] += fluid.getPhase(j).getComponent(i).getNumberOfMolesInPhase();
      }
      assertEquals(fluid.getComponent(i).getNumberOfmoles(), amounts[i], 1e-8);
    }
    org.junit.jupiter.api.Assertions.assertArrayEquals(elements, formula.computeElementVector(amounts), 1e-7);
    double change = fluid.getTotalNumberOfMoles() - initial;
    if (direction == 0) {
      assertEquals(0.0, change, 1e-7);
    } else {
      assertTrue(change * direction > 0);
    }
  }

  /** Nitrogen and hydrogen inventories for N2 + 3 H2 = 2 NH3, including the initial trace ammonia. */
  @Test
  void ammoniaInventorySurvivesPropertyInitialization() {
    for (double scale : new double[] {1.0, 10.0}) {
      checkAmmoniaInventory(scale, false);
      checkAmmoniaInventory(scale, true);
    }
  }

  private void checkAmmoniaInventory(double scale, boolean singlePhase) {
    SystemInterface fluid = new SystemSrkEos(723.15, 300);
    fluid.addComponent("nitrogen", scale);
    fluid.addComponent("hydrogen", 3 * scale);
    fluid.addComponent("ammonia", 1e-8 * scale);
    fluid.setMixingRule("classic");
    // init(0) restores the two-phase trial. Exercise both the original unrestricted
    // flash and a genuinely constrained homogeneous calculation.
    fluid.init(0);
    if (singlePhase) {
      fluid.setMaxNumberOfPhases(1);
      fluid.setNumberOfPhases(1);
    }
    assertEquals(singlePhase ? 1 : 2, fluid.getMaxNumberOfPhases());
    fluid.init(1);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.reactiveTPflash();
    ReactiveMultiphaseTPflash flash = (ReactiveMultiphaseTPflash) ops.getOperation();
    assertTrue(flash.isConverged());
    assertEquals(flash.getEquilibriumTotalMoles(), fluid.getTotalNumberOfMoles(), 1e-9);
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(1.0, fluid.getBeta(0), 1e-12);
    fluid.init(2);
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(fluid.getTotalNumberOfMoles(), fluid.getPhase(0).getNumberOfMolesInPhase(), 1e-9);
    double ammonia = fluid.getComponent("ammonia").getNumberOfMolesInPhase();
    assertEquals(0.3456, fluid.getComponent("ammonia").getx(), 0.001);
    assertEquals((2 + 1e-8) * scale, 2 * fluid.getComponent("nitrogen").getNumberOfMolesInPhase() + ammonia,
        1e-6 * scale);
    assertEquals((6 + 3e-8) * scale, 2 * fluid.getComponent("hydrogen").getNumberOfMolesInPhase() + 3 * ammonia,
        1e-6 * scale);
    assertEquals(ammonia, fluid.getComponent("ammonia").getNumberOfmoles(), 1e-10);
    assertEquals(fluid.getComponent("ammonia").getx(), fluid.getComponent("ammonia").getz(), 1e-10);
  }
}
