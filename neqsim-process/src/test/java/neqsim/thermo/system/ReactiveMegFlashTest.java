package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PitzerParameterQualification.ValidationTarget;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphasePHflash;
import neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphaseTPflash;

/**
 * Mixed-solvent reactive separator regressions for the two independent electrolyte models.
 *
 * @author NeqSim
 * @version 1.0
 */
class ReactiveMegFlashTest {
  private static final String[] NAMES = {"methane", "ethane", "propane", "i-butane", "CO2", "n-decane", "water", "MEG",
      "Na+", "Cl-", "Ca++"};
  private static final double[] HP = {86, 7, 3, 2, 2, 20, .75 / .01801528, .20 / .06206784, .05 / .05844277,
      .05 / .05844277 + .015, .0075};
  // Independent nonreactive stage splits: carry all oil and 10% of the aqueous outlet. Units are mol.
  private static final double[] MP = {12.739457139254, 2.599953242663, 1.785462339607, 1.435202600907, .702253995484,
      19.931333317358, 4.177495440337, .322915086408, .085553781931, .087053781931, .00075};
  private static final double[] LP = {3.046427703220, 1.598949308218, 1.504736828143, 1.322627467389, .396288155099,
      19.928875303550, .427698366087, .032746679416, .008555378193, .008705378193, .000075};

  /** Both alkalinity bases and the undosed control reject the invalid HP endpoint without consuming the feed. */
  @Tag("slow")
  @Test
  void cpaPreservesFeedOnFailedFlash() {
    for (String basis : new String[] {"OH-", "HCO3-", ""}) {
      SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(308.15, 100.0);
      configure(fluid, HP, basis, true);
      assertRejectedWithoutMutation(fluid);
    }
  }

  /**
   * The molal carbonate option must also reject an invalid ordinary endpoint without consuming the feed. The coupled
   * RAND flash solves the same feed, so its result must hold the whole feed in three phases at equilibrium.
   */
  @Test
  void alternateSolversCannotAcceptInvalidState() {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(308.15, 100.0);
    fluid.setUseMolalCarbonateChemistry(true);
    configure(fluid, HP, "HCO3-", true);
    assertRejectedWithoutMutation(fluid);

    SystemInterface feed = fluid.clone();
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    operations.reactiveTPflash();
    assertTrue(((ReactiveMultiphaseTPflash) operations.getOperation()).isConverged());
    assertEquals(3, fluid.getNumberOfPhases());
    ReactiveMegFlash.validate(feed, fluid);
    for (String name : new String[] {"methane", "MEG", "Na+", "Cl-", "Ca++"}) {
      double amount = 0.0;
      for (int phase = 0; phase < 3; phase++) {
        amount += fluid.getPhase(phase).getComponent(name).getNumberOfMolesInPhase();
      }
      double expected = feed.getPhase(0).getComponent(name).getNumberOfmoles();
      assertEquals(expected, amount, 1.0e-8 * expected, name);
    }
    double hydrocarbon = fluid.getPhase("oil").getFugacity("methane");
    assertEquals(hydrocarbon, fluid.getPhase("gas").getFugacity("methane"), 1.0e-5 * hydrocarbon);
    assertEquals(hydrocarbon, fluid.getPhase("aqueous").getFugacity("methane"), 1.0e-5 * hydrocarbon);
  }

  /** The energy flash solves MEG feeds on a copy, which needs a standard state of that copy. */
  @Test
  void energyFlashRecoversTheTemperature() {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(308.15, 100.0);
    fluid.setUseMolalCarbonateChemistry(true);
    configure(fluid, HP, "HCO3-", true);
    ReactiveMultiphaseTPflash equilibrium = new ReactiveMultiphaseTPflash(fluid);
    equilibrium.run();
    assertTrue(equilibrium.isConverged());
    fluid.init(2);
    SystemInterface cooled = fluid.clone();
    cooled.setTemperature(306.15);
    ReactiveMultiphasePHflash flash = new ReactiveMultiphasePHflash(cooled, fluid.getEnthalpy());
    flash.run();
    assertTrue(flash.isConverged());
    assertEquals(308.15, cooled.getTemperature(), 1.0e-3);
  }

  /** Reduced water carry-under at MP and LP exercises a fresh flash without propagating a rejected HP solution. */
  @Tag("slow")
  @Test
  void downstreamStageFeedsAreChecked() {
    SystemElectrolyteCPAstatoil mp = new SystemElectrolyteCPAstatoil(303.15, 30.0);
    configure(mp, MP, "OH-", true);
    assertRejectedWithoutMutation(mp);
    SystemElectrolyteCPAstatoil lp = new SystemElectrolyteCPAstatoil(298.15, 5.0);
    configure(lp, LP, "HCO3-", true);
    assertRejectedWithoutMutation(lp);
  }

  /** A dissolved-gas brine that meets all checks can be flashed again on the live system. */
  @Test
  void acceptsAndReflashesAConservativeAqueousEndpoint() {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(303.15, 20.0);
    fluid.addComponent("water", 55.5);
    fluid.addComponent("MEG", 0.2);
    fluid.addComponent("methane", 1.0e-6);
    fluid.addComponent("CO2", 0.001);
    fluid.addComponent("Na+", 0.2);
    fluid.addComponent("Cl-", 0.2);
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    for (int attempt = 0; attempt < 2; attempt++) {
      operations.TPflash();
      assertTrue(fluid.hasPhaseType("aqueous"));
      assertEquals(1, fluid.getNumberOfPhases());
      assertEquals(0.2, fluid.getPhase("aqueous").getComponent("MEG").getNumberOfMolesInPhase(), 2e-9);
      assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 2.0e-6);
    }
  }

  /** Pitzer uses the aqueous source family and lists the same missing MEG interactions for either alkalinity basis. */
  @Test
  void pitzerDistinguishesCarrierSaltsFromReactiveMeg() {
    for (boolean calcium : new boolean[] {true, false}) {
      String previous = null;
      for (String basis : new String[] {"OH-", "HCO3-"}) {
        SystemPitzer fluid = new SystemPitzer(308.15, 100.0);
        configure(fluid, HP, basis, calcium);
        ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
        String error = assertThrows(IllegalStateException.class, ops::TPflash).getMessage();
        assertTrue(error.contains("reactive-nakca-clso4-carbonate-sulfide"), error);
        assertTrue(error.contains("MEG") && error.contains("OH-") && error.contains("HCO3-"), error);
        assertTrue(error.contains("missingZeta"), error);
        if (previous != null) {
          assertEquals(previous, error);
        }
        previous = error;
        PhasePitzer aqueous = (PhasePitzer) fluid.getGeLiquidPhase();
        assertTrue(aqueous.getPitzerParameterCoverage().isComplete());
        assertFalse(aqueous.auditNeutralPitzerParameterCoverage().isComplete());
        assertEquals(error,
            assertThrows(IllegalStateException.class, fluid::requireCompletePitzerDatasetQualification).getMessage());
        assertEquals(error, assertThrows(IllegalStateException.class,
            () -> fluid.requirePitzerDatasetValidationFor(ValidationTarget.REACTIVE_SPECIATION)).getMessage());
        assertThrows(IllegalStateException.class, ops::TPflash);
      }
    }
  }

  /** The MEG-free calcium brine gives the same three-phase endpoint on either alkalinity basis. */
  @Test
  void pitzerMegFreeCalciumControlClosesOnBothBases() {
    double[] brine = HP.clone();
    brine[7] = 0.0;
    double firstPH = Double.NaN;
    double firstFugacity = Double.NaN;
    for (String basis : new String[] {"OH-", "HCO3-"}) {
      SystemPitzer fluid = new SystemPitzer(308.15, 100.0);
      configure(fluid, brine, basis, true);
      new ThermodynamicOperations(fluid).TPflash();
      assertEquals(3, fluid.getNumberOfPhases());
      PhasePitzer aqueous = (PhasePitzer) fluid.getPhase("aqueous");
      double pH = aqueous.getPitzerPH();
      double fugacity = fluid.getPhase("gas").getFugacity("CO2");
      assertTrue(pH > 5.0 && pH < 7.0);
      assertTrue(fugacity > 1.0 && fugacity < 2.0);
      assertEquals(fugacity, aqueous.getFugacity("CO2"), 1.0e-7);
      assertEquals(brine[10], aqueous.getComponent("Ca++").getNumberOfMolesInPhase(), 1.0e-9);
      assertTrue(fluid.getChemicalReactionOperations().getNormalizedReactivePhaseChargeResidual() < 1.0e-9);
      assertTrue(fluid.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() < 2.0e-6);
      if (Double.isFinite(firstPH)) {
        assertEquals(firstPH, pH, 1.0e-6);
        assertEquals(firstFugacity, fugacity, 1.0e-7);
      }
      firstPH = pH;
      firstFugacity = fugacity;
    }
  }

  /**
   * Records the live phase and chemistry objects as well as every overall species amount before invoking the solver.
   *
   * @param fluid initialized reactive feed
   */
  private static void assertRejectedWithoutMutation(SystemInterface fluid) {
    assertTrue(ReactiveMegFlash.appliesTo(fluid));
    int phases = fluid.getNumberOfPhases();
    PhaseInterface original = fluid.getPhase(0);
    Object chemistry = fluid.getChemicalReactionOperations();
    double total = fluid.getTotalNumberOfMoles();
    double[] moles = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < moles.length; i++) {
      moles[i] = original.getComponent(i).getNumberOfmoles();
    }
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    assertThrows(IllegalStateException.class, operations::TPflash);
    assertEquals(total, fluid.getTotalNumberOfMoles(), 0.0);
    assertEquals(phases, fluid.getNumberOfPhases());
    assertSame(original, fluid.getPhase(0));
    assertSame(chemistry, fluid.getChemicalReactionOperations());
    for (int i = 0; i < moles.length; i++) {
      assertEquals(moles[i], original.getComponent(i).getNumberOfmoles(), 0.0);
    }
  }

  /**
   * Builds the stage feed with equivalent strong-ion, carbon, oxygen and hydrogen inventories on either basis.
   *
   * @param fluid new model instance at the stage temperature and pressure
   * @param amounts stage component moles
   * @param basis OH-, HCO3-, or the empty string for no dose
   * @param calcium include calcium chloride
   */
  private static void configure(SystemInterface fluid, double[] amounts, String basis, boolean calcium) {
    for (int i = 0; i < NAMES.length; i++) {
      double value = amounts[i];
      if (value == 0.0) {
        continue;
      }
      if (!calcium && "Ca++".equals(NAMES[i])) {
        continue;
      }
      if (!calcium && "Cl-".equals(NAMES[i])) {
        value = amounts[8];
      }
      fluid.addComponent(NAMES[i], value);
    }
    if (!basis.isEmpty()) {
      double dose = .02 * amounts[6] * .01801528;
      fluid.addComponent("Na+", dose);
      fluid.addComponent(basis, dose);
      if ("HCO3-".equals(basis)) {
        fluid.addComponent("CO2", -dose);
      }
    }
    fluid.chemicalReactionInit();
    fluid.createDatabase(true);
    if (fluid instanceof SystemPitzer) {
      fluid.setMixingRule("classic");
    } else {
      fluid.setMixingRule(10);
    }
    fluid.setMultiPhaseCheck(true);
  }
}
