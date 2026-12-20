package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionConcentrationBasis;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM.IonSolventModel;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Regressions for explicit CPA-MM reactive qualification without changes to model selection or nonreactive results.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ElectrolyteCPAMMReactiveQualificationTest extends neqsim.NeqSimTest {
  /** Carbonate and sulfide initialization expose the unchecked short-range model without claiming qualification. */
  @Test
  void reactionInitializationReportsUnqualifiedSpeciesAndAutomaticFallback() {
    for (String gas : Arrays.asList("CO2", "H2S")) {
      SystemElectrolyteCPAMM system = brine(gas);
      assertEquals(IonSolventModel.HURON_VIDAL, system.getIonSolventModel());
      ElectrolyteCPAMMReactiveQualification before = system.getReactiveEquilibriumQualification();
      assertFalse(before.isReactionsInitialized());
      assertTrue(before.getUnqualifiedIonSpecies().isEmpty());
      assertFalse(before.isQualifiedForReactiveEquilibrium());

      system.chemicalReactionInit();

      ElectrolyteCPAMMReactiveQualification after = system.getReactiveEquilibriumQualification();
      assertTrue(after.isReactionsInitialized(), gas);
      assertEquals(IonSolventModel.SHORT_RANGE, after.getIonSolventModel(), gas);
      assertTrue(after.getUnqualifiedIonSpecies().contains("H3O+"), gas);
      assertTrue(after.getUnqualifiedIonSpecies().contains("OH-"), gas);
      assertTrue(after.getUnqualifiedIonSpecies().contains("CO2".equals(gas) ? "HCO3-" : "HS-"), gas);
      assertEquals(ChemicalReactionDataSource.STANDARD, after.getReactionDataSource());
      assertEquals(ChemicalReactionConcentrationBasis.MOLE_FRACTION, after.getReactionConcentrationBasis());
      assertFalse(after.isQualifiedForReactiveEquilibrium());
      assertEquals(after.formatDiagnostic(),
          assertThrows(IllegalStateException.class, after::requireQualifiedForReactiveEquilibrium).getMessage());
      assertThrows(UnsupportedOperationException.class, () -> after.getUnqualifiedIonSpecies().add("invented"));
      assertTrue(before.getUnqualifiedIonSpecies().isEmpty(), "Earlier reports remain immutable snapshots");
      assertEquals(after.formatDiagnostic(), system.clone().getReactiveEquilibriumQualification().formatDiagnostic());
    }
  }

  /** Explicit Huron-Vidal selection retains its established unsupported-ion rejection. */
  @Test
  void pinnedHuronVidalModelStillRejectsReactiveIons() {
    SystemElectrolyteCPAMM system = brine("CO2");
    system.setIonSolventModel(IonSolventModel.HURON_VIDAL);
    int components = system.getNumberOfComponents();

    IllegalStateException error = assertThrows(IllegalStateException.class, system::chemicalReactionInit);

    assertTrue(error.getMessage().contains("No Huron-Vidal e-CPA parameters"));
    assertEquals(IonSolventModel.HURON_VIDAL, system.getIonSolventModel());
    assertEquals(components, system.getNumberOfComponents());
  }

  /** Present zero-amount reactive ions participate in the same topology check as the model selector. */
  @Test
  void reportsUnqualifiedIonsBeforeChemistryIsActivated() {
    SystemElectrolyteCPAMM system = brine("CO2");
    system.addComponent("HCO3-", 0.0);

    ElectrolyteCPAMMReactiveQualification qualification = system.getReactiveEquilibriumQualification();

    assertFalse(qualification.isReactionsInitialized());
    assertEquals(IonSolventModel.SHORT_RANGE, qualification.getIonSolventModel());
    assertEquals(Arrays.asList("HCO3-"), qualification.getUnqualifiedIonSpecies());
  }

  /** A subclass's metadata is reported accurately without treating its alternative convention as qualified. */
  @Test
  void capturesOverriddenReactionConvention() {
    ElectrolyteCPAMMReactiveQualification qualification = new AlternativeReactionBasisFluid()
        .getReactiveEquilibriumQualification();

    assertEquals(ChemicalReactionDataSource.PITZER, qualification.getReactionDataSource());
    assertEquals(ChemicalReactionConcentrationBasis.SOLUTE_MOLALITY, qualification.getReactionConcentrationBasis());
    assertFalse(qualification.isQualifiedForReactiveEquilibrium());
  }

  /** Reading qualification does not initialize reactions, alter phases or change a nonreactive flash result. */
  @Test
  void nonreactiveGasBrineFlashIsUnchangedByQualificationRead() {
    SystemElectrolyteCPAMM system = brine("methane");
    system.setMixingRule(10);
    system.setMultiPhaseCheck(true);
    new ThermodynamicOperations(system).TPflash();
    system.init(1);
    SystemElectrolyteCPAMM before = system.clone();

    ElectrolyteCPAMMReactiveQualification qualification = system.getReactiveEquilibriumQualification();

    assertFalse(system.isChemicalSystem());
    assertFalse(system.hasComponent("H3O+"));
    assertFalse(qualification.isReactionsInitialized());
    assertEquals(IonSolventModel.HURON_VIDAL, qualification.getIonSolventModel());
    assertEquals(before.getNumberOfPhases(), system.getNumberOfPhases());
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      assertEquals(before.getBeta(phase), system.getBeta(phase), 0.0);
      for (int component = 0; component < system.getNumberOfComponents(); component++) {
        assertEquals(before.getPhase(phase).getComponent(component).getx(),
            system.getPhase(phase).getComponent(component).getx(), 0.0);
        assertEquals(before.getPhase(phase).getComponent(component).getLogFugacityCoefficient(),
            system.getPhase(phase).getComponent(component).getLogFugacityCoefficient(), 0.0);
      }
    }
  }

  /**
   * Constructs the common gas and NaCl inventory without activating chemistry.
   *
   * @param gas molecular gas name
   * @return fluid at 298.15 K and 10 bara with approximately 1 mol/kg NaCl
   */
  private static SystemElectrolyteCPAMM brine(String gas) {
    SystemElectrolyteCPAMM system = new SystemElectrolyteCPAMM(298.15, 10.0);
    system.addComponent(gas, 0.2);
    system.addComponent("water", 55.508);
    system.addComponent("Na+", 1.0);
    system.addComponent("Cl-", 1.0);
    return system;
  }

  /** Metadata-only fixture; substituting Pitzer chemistry is not asserted to be scientifically valid for CPA-MM. */
  private static final class AlternativeReactionBasisFluid extends SystemElectrolyteCPAMM {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    /** {@inheritDoc} */
    @Override
    public ChemicalReactionDataSource getChemicalReactionDataSource() {
      return ChemicalReactionDataSource.PITZER;
    }

    /** {@inheritDoc} */
    @Override
    public ChemicalReactionConcentrationBasis getChemicalReactionConcentrationBasis() {
      return ChemicalReactionConcentrationBasis.SOLUTE_MOLALITY;
    }
  }
}
