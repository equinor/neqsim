package neqsim.thermo.system;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionConcentrationBasis;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM.IonSolventModel;

/**
 * Immutable report of the reactive qualification boundary of an electrolyte CPA-MM system.
 *
 * <p>
 * Reaction initialization and numerical convergence do not establish experimental accuracy. CPA-MM has no qualified
 * reactive parameter family or declared reactive temperature, pressure and composition envelope. This report preserves
 * that distinction without disabling the existing experimental reaction path.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class ElectrolyteCPAMMReactiveQualification implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Unresolved scientific boundaries, independent of numerical convergence. */
  private static final List<String> LIMITATIONS = Collections.unmodifiableList(Arrays.asList(
      "Reactive CO2/H2S solubility, speciation and pH have no independent CPA-MM qualification envelope.",
      "H3O+, OH-, HCO3-, CO3-- and HS- have no Huron-Vidal parameters; their short-range parameters are unqualified.",
      "Automatic selection changes the whole fluid to SHORT_RANGE when an unsupported Huron-Vidal ion is added.",
      "Default CPA-MM retains STANDARD reaction data and the MOLE_FRACTION convention; alternative conventions require separate qualification.",
      "Reaction and material-balance closure alone do not validate molecular gas solubility, total carbon/sulfur or pH."));

  /** Whether an active reaction set has been initialized. */
  private final boolean reactionsInitialized;
  /** Ion-solvent form selected by the current component topology. */
  private final IonSolventModel ionSolventModel;
  /** Reaction-data family selected by the inspected system. */
  private final ChemicalReactionDataSource reactionDataSource;
  /** Reaction concentration convention selected by the inspected system. */
  private final ChemicalReactionConcentrationBasis reactionConcentrationBasis;
  /** Present ions without the independently checked chloride Huron-Vidal family. */
  private final List<String> unqualifiedIonSpecies;

  /**
   * Creates a snapshot of the current reactive setup.
   *
   * @param reactionsInitialized whether a reaction set is active
   * @param ionSolventModel current ion-solvent form
   * @param reactionDataSource selected reaction-data family
   * @param reactionConcentrationBasis selected reaction concentration convention
   * @param unqualifiedIonSpecies present ions outside the checked Huron-Vidal family
   */
  ElectrolyteCPAMMReactiveQualification(boolean reactionsInitialized, IonSolventModel ionSolventModel,
      ChemicalReactionDataSource reactionDataSource, ChemicalReactionConcentrationBasis reactionConcentrationBasis,
      List<String> unqualifiedIonSpecies) {
    this.reactionsInitialized = reactionsInitialized;
    this.ionSolventModel = ionSolventModel;
    this.reactionDataSource = reactionDataSource;
    this.reactionConcentrationBasis = reactionConcentrationBasis;
    List<String> copy = new ArrayList<String>(unqualifiedIonSpecies);
    Collections.sort(copy);
    this.unqualifiedIonSpecies = Collections.unmodifiableList(copy);
  }

  /**
   * Reports whether chemical initialization found an active reaction set.
   *
   * @return true when reactions are initialized, without any convergence or accuracy claim
   */
  public boolean isReactionsInitialized() {
    return reactionsInitialized;
  }

  /**
   * Returns the ion-solvent form in the inspected system.
   *
   * @return current ion-solvent model
   */
  public IonSolventModel getIonSolventModel() {
    return ionSolventModel;
  }

  /**
   * Lists present ions whose CPA-MM short-range parameters are unqualified.
   *
   * <p>
   * The inventory includes zero-amount components because model selection follows component identities. An empty list
   * describes the checked chloride inventory only; it does not qualify a future reactive calculation.
   * </p>
   *
   * @return immutable sorted species names
   */
  public List<String> getUnqualifiedIonSpecies() {
    return unqualifiedIonSpecies;
  }

  /**
   * Returns the reaction-data family selected by the inspected system.
   *
   * @return the selected reaction database, STANDARD for the default CPA-MM class
   */
  public ChemicalReactionDataSource getReactionDataSource() {
    return reactionDataSource;
  }

  /**
   * Returns the reaction concentration convention selected by the inspected system.
   *
   * @return the selected convention, MOLE_FRACTION for the default CPA-MM class
   */
  public ChemicalReactionConcentrationBasis getReactionConcentrationBasis() {
    return reactionConcentrationBasis;
  }

  /**
   * Reports experimental qualification for coupled reactive gas-brine equilibrium.
   *
   * @return false until a reactive parameter family and independent validation envelope are established
   */
  public boolean isQualifiedForReactiveEquilibrium() {
    return false;
  }

  /**
   * Returns the unresolved reactive validation boundaries.
   *
   * @return immutable limitations
   */
  public List<String> getLimitations() {
    return LIMITATIONS;
  }

  /**
   * Formats the setup and scientific boundary for logs and downstream consumers.
   *
   * @return deterministic qualification diagnostic
   */
  public String formatDiagnostic() {
    return "CPA-MM reactive equilibrium is unqualified: reactionsInitialized=" + reactionsInitialized
        + ", ionSolventModel=" + ionSolventModel + ", unqualifiedIonSpecies=" + unqualifiedIonSpecies
        + ", reactionData=" + getReactionDataSource() + ", concentrationBasis=" + getReactionConcentrationBasis()
        + ", limitations=" + LIMITATIONS;
  }

  /**
   * Requires independent qualification before publishing reactive CPA-MM results.
   *
   * @throws IllegalStateException because the reactive CPA-MM family is currently unqualified
   */
  public void requireQualifiedForReactiveEquilibrium() {
    throw new IllegalStateException(formatDiagnostic());
  }
}
