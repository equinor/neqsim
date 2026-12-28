package neqsim.thermo.system;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.ejml.simple.SimpleMatrix;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReaction;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.atomelement.Element;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;

/**
 * Standard chemical potentials, enthalpies and entropies of the species in a reacting fluid.
 *
 * <p>
 * A Gibbs-energy flash writes the potential of species i in phase j as mu_ji/RT = g0_i + ln(x_ji) + ln(phi_ji). This
 * class supplies g0, the phase that can hold ions, and the matching caloric reference, so the flash algorithm needs no
 * knowledge of the thermodynamic model. All species use the same datum, H - T*S with formation enthalpies and absolute
 * entropies at 298.15 K and 1 bar:
 * </p>
 * <ul>
 * <li>neutral species, ideal gas: g0 = (h(T) - T*s(T))/RT + ln(P/1 bar);</li>
 * <li>ions, infinite dilution in water at 1 mol/kg: g0 = (Hf - T*S)/RT - ln(phi_inf(T,P)) + ln(1/Mw), with the molar
 * mass Mw of water in kg/mol. The last term converts the molality scale of the tabulated ion properties to the mole
 * fraction scale of the equation of state.</li>
 * </ul>
 *
 * <p>
 * The Gibbs energy of formation must not be used for ions next to H - T*S for neutral species. The two differ by the
 * entropies of the elements, which do not cancel in a reaction between neutral and ionic species. The standard heat
 * capacity and volume of an ion are taken as zero, which gives a van 't Hoff extrapolation in temperature.
 * </p>
 *
 * <p>
 * Reactions declared on the fluid with {@code chemicalReactionInit()} have their own equilibrium constants. The ion
 * potentials are then shifted so that ln(Q/K) = 0 for each declared reaction. Values at one temperature and pressure
 * are stored, so one instance should serve all iterations of a flash. An instance is not safe for use by several
 * threads.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see SystemInterface#createReactionStandardState(boolean[])
 */
public class ReactionStandardState {
  /** Gas constant in J/(mol K). */
  private static final double R = ThermodynamicConstantsInterface.R;

  /** Temperature of the tabulated standard properties in K. */
  private static final double T0 = 298.15;

  /** Pressure of the tabulated standard properties in bara. */
  private static final double P0 = 1.0;

  /** Smallest magnitude of a tabulated property that counts as data. */
  private static final double NO_DATA = 1.0e-10;

  /** Largest accepted difference between tabulated and recalculated Gibbs energy of formation in J/mol. */
  private static final double GIBBS_TOLERANCE = 2000.0;

  /** Half temperature step for the reference-state derivatives in K. */
  private static final double TEMPERATURE_STEP = 0.1;

  /** Largest contradiction accepted between declared equilibrium constants, in ln(K). */
  private static final double REACTION_DATA_TOLERANCE = 1.0e-7;

  /** CODATA standard entropy per atom of the elements that can occur in reactive ions, in J/(mol K). */
  private static final Map<String, Double> ELEMENT_ENTROPY = new HashMap<String, Double>();

  static {
    ELEMENT_ENTROPY.put("H", 65.340);
    ELEMENT_ENTROPY.put("C", 5.740);
    ELEMENT_ENTROPY.put("O", 102.576);
    ELEMENT_ENTROPY.put("N", 95.804);
    ELEMENT_ENTROPY.put("S", 32.054);
    ELEMENT_ENTROPY.put("Cl", 111.540);
    ELEMENT_ENTROPY.put("F", 101.396);
  }

  /** Fluid supplying component data, temperature, pressure and declared reactions. */
  private final SystemInterface system;

  /** Species whose amounts can change by reaction. */
  private final boolean[] reactive;

  /** Species with a charge. */
  private final boolean[] ion;

  /** True when at least one species is an ion, and the index of the first one. */
  private final boolean ionic;
  private final int firstIon;

  /** Component index of water, or -1. */
  private final int waterIndex;

  /** Liquid phase used only for infinite-dilution evaluations, or null when the model has no such reference. */
  private PhaseInterface aqueousReference;

  /** Temperature in K and pressure in bara of the stored values. */
  private double storedTemperature = Double.NaN;
  private double storedPressure = Double.NaN;

  /** Stored infinite-dilution logarithmic fugacity coefficients, zero for neutral species. */
  private double[] logReferenceFugacities;

  /** Stored standard potentials from formation data. */
  private double[] formationPotentials;

  /** Stoichiometry of the ions in the declared reactions and its pseudo-inverse. */
  private SimpleMatrix ionStoichiometry;
  private SimpleMatrix ionStoichiometryInverse;

  /**
   * Create the standard state of a fluid.
   *
   * @param system fluid with its species and, optionally, declared reactions
   * @param reactive for each component, whether its amount can change by reaction
   */
  public ReactionStandardState(SystemInterface system, boolean[] reactive) {
    this.system = system;
    this.reactive = reactive.clone();
    PhaseInterface first = system.getPhase(0);
    ion = new boolean[first.getNumberOfComponents()];
    int ionIndex = -1;
    int water = -1;
    for (int i = 0; i < ion.length; i++) {
      ion[i] = first.getComponent(i).getIonicCharge() != 0;
      ionIndex = ionIndex < 0 && ion[i] ? i : ionIndex;
      if ("water".equals(first.getComponent(i).getComponentName())) {
        water = i;
      }
    }
    ionic = ionIndex >= 0;
    firstIon = ionIndex;
    waterIndex = water;
  }

  /**
   * Check whether the fluid carries reactions with their own equilibrium constants.
   *
   * @return true after a chemical reaction initialization that found reactions
   */
  public boolean hasDeclaredReactions() {
    return system.isChemicalSystem() && system.getChemicalReactionOperations() != null
        && system.getChemicalReactionOperations().hasReactions();
  }

  /**
   * Check that the species taking part in reactions have a defined standard state. Declared reactions of a fluid with
   * ions supply their own constants and need no formation data. Species that cannot react need no data either.
   *
   * @throws IllegalStateException if the model, the solvent or the tabulated data cannot define the state
   */
  public void validate() {
    if (ionic && hasDeclaredReactions()) {
      return;
    }
    for (int i = 0; i < ion.length; i++) {
      if (!reactive[i]) {
        continue;
      }
      if (!ion[i]) {
        if (!hasNeutralFormationData(system.getPhase(0).getComponent(i))) {
          throw new IllegalStateException("The formation data of the reactive species "
              + system.getPhase(0).getComponent(i).getComponentName() + " have no entropy or Gibbs energy");
        }
        continue;
      }
      String name = system.getPhase(0).getComponent(i).getComponentName();
      if (!system.hasAqueousIonReference()) {
        throw new IllegalStateException(
            system.getClass().getSimpleName() + " has no reference state for the reactive ion " + name
                + ". Call chemicalReactionInit() to use the reaction database.");
      }
      if (waterIndex < 0) {
        throw new IllegalStateException("Reactive ion " + name + " needs water for its aqueous reference state");
      }
      if (!hasConsistentFormationData(system.getPhase(0).getComponent(i))) {
        throw new IllegalStateException("Formation enthalpy, entropy and Gibbs energy of reactive ion " + name
            + " are missing or inconsistent. Call chemicalReactionInit() to use the reaction database.");
      }
    }
  }

  /**
   * Check that a neutral species has a potential. No substance has zero absolute entropy, so a zero is a missing value,
   * and an enthalpy alone gives a potential that is wrong by the temperature times the entropy. A Gibbs energy alone is
   * accepted; it has no temperature dependence. Elements have zero enthalpy and Gibbs energy but a tabulated entropy.
   *
   * @param component neutral species
   * @return true if the tabulated values define the potential
   */
  private static boolean hasNeutralFormationData(ComponentInterface component) {
    return Math.abs(component.getIdealGasAbsoluteEntropy()) > NO_DATA
        || Math.abs(component.getIdealGasEnthalpyOfFormation()) <= NO_DATA
            && Math.abs(component.getGibbsEnergyOfFormation()) > NO_DATA;
  }

  /**
   * Check that enthalpy and entropy of the reacting species belong to the data that supply their potentials.
   *
   * @throws IllegalStateException for a model whose ion reference has no matching enthalpy and entropy, or for a
   * neutral species without tabulated enthalpy and entropy
   */
  public void validateCaloric() {
    for (int i = 0; i < ion.length; i++) {
      ComponentInterface component = system.getPhase(0).getComponent(i);
      if (!ion[i] && reactive[i] && Math.abs(component.getIdealGasEnthalpyOfFormation()) <= NO_DATA
          && Math.abs(component.getIdealGasAbsoluteEntropy()) <= NO_DATA) {
        throw new IllegalStateException(
            "The reactive species " + component.getComponentName() + " has no tabulated enthalpy and entropy");
      }
      if (ion[i] && reactive[i] && (!system.hasAqueousIonReference() || waterIndex < 0)) {
        throw new IllegalStateException(system.getClass().getSimpleName()
            + " has no enthalpy and entropy consistent with its ion activities, or the fluid has no water");
      }
    }
  }

  /**
   * Recalculate the Gibbs energy of formation of an ion from its enthalpy, entropy and elements. The electron carries
   * the entropy of half a mole of hydrogen because H+(aq) has zero entropy and zero formation properties by convention.
   *
   * @param component ion to check
   * @return true if the three tabulated values describe the same aqueous species
   */
  private static boolean hasConsistentFormationData(ComponentInterface component) {
    Element elements = component.getElements();
    if (elements == null || elements.getElementNames() == null || elements.getElementNames().length == 0) {
      return false;
    }
    double formationEntropy = component.getIdealGasAbsoluteEntropy()
        + component.getIonicCharge() * ELEMENT_ENTROPY.get("H");
    for (int k = 0; k < elements.getElementNames().length; k++) {
      Double entropy = ELEMENT_ENTROPY.get(elements.getElementNames()[k]);
      if (entropy == null) {
        return false;
      }
      formationEntropy -= elements.getElementCoefs()[k] * entropy;
    }
    double gibbsEnergy = component.getIdealGasEnthalpyOfFormation() - T0 * formationEntropy;
    return Math.abs(gibbsEnergy - component.getGibbsEnergyOfFormation()) < GIBBS_TOLERANCE;
  }

  /**
   * Get the component that defines the ionic phase.
   *
   * @return component index of water, or -1 without water
   */
  public int getWaterIndex() {
    return waterIndex;
  }

  /**
   * Find the phase that may hold ions: the phase other than a gas with the highest water fraction.
   *
   * <p>
   * With ions in one phase only, conservation of total charge is the electroneutrality condition of that phase. With
   * ions in two phases, a solver could return phases with opposite net charges.
   * </p>
   *
   * @return phase index, or -1 when every phase is a gas
   */
  public int findIonicPhase() {
    int ionicPhase = -1;
    double highestWater = -1.0;
    for (int j = 0; j < system.getNumberOfPhases(); j++) {
      PhaseInterface phase = system.getPhase(j);
      double water = waterIndex < 0 ? 0.0 : phase.getComponent(waterIndex).getx();
      if (phase.getType() != PhaseType.GAS && water > highestWater) {
        ionicPhase = j;
        highestWater = water;
      }
    }
    return ionicPhase;
  }

  /**
   * Get the infinite-dilution logarithmic fugacity coefficients of the ions at system temperature and pressure.
   *
   * @return values on the mole fraction scale, zero for neutral species and for models without an aqueous ion reference
   */
  public double[] getLogReferenceFugacities() {
    update();
    return logReferenceFugacities.clone();
  }

  /**
   * Get the standard potentials for the current temperature, pressure and declared reactions.
   *
   * @return standard chemical potential divided by RT for each component
   * @throws IllegalStateException if the declared reactions cannot be evaluated or contradict each other
   */
  public double[] getStandardPotentials() {
    update();
    double[] potentials = formationPotentials.clone();
    double[] shift = calculateReactionShift(system, potentials);
    for (int i = 0; i < potentials.length; i++) {
      potentials[i] += shift[i];
      if (!Double.isFinite(potentials[i])) {
        throw new IllegalStateException("The model gives no finite standard potential for "
            + system.getPhase(0).getComponent(i).getComponentName());
      }
    }
    return potentials;
  }

  /** Recalculate the stored values after a change of temperature or pressure. */
  private void update() {
    double temperature = system.getTemperature();
    double pressure = system.getPressure();
    if (temperature == storedTemperature && pressure == storedPressure) {
      return;
    }
    logReferenceFugacities = calculateReferenceFugacities(temperature, pressure);
    formationPotentials = calculateFormationPotentials(temperature, pressure, logReferenceFugacities);
    storedTemperature = temperature;
    storedPressure = pressure;
  }

  /**
   * Evaluate the ions at infinite dilution in water on the liquid root.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return logarithmic fugacity coefficients, zero for neutral species
   */
  private double[] calculateReferenceFugacities(double temperature, double pressure) {
    double[] logFugacities = new double[ion.length];
    if (!ionic || waterIndex < 0 || !system.hasAqueousIonReference()) {
      return logFugacities;
    }
    if (aqueousReference == null) {
      // A copy keeps the reference on the liquid root whatever happens to the phases of the fluid. It shares the binary
      // reference phases, which the declared reactions also use and which are expensive to build.
      PhaseInterface source = system.getPhase(Math.max(0, findIonicPhase()));
      aqueousReference = source.clone();
      aqueousReference.setType(PhaseType.LIQUID);
      if (source.getType() != PhaseType.GAS) {
        source.getLogInfiniteDiluteFugacity(firstIon, waterIndex);
        aqueousReference.setRefPhase(source.getRefPhase());
      }
    }
    aqueousReference.setTemperature(temperature);
    aqueousReference.setPressure(pressure);
    for (int i = 0; i < ion.length; i++) {
      if (ion[i]) {
        logFugacities[i] = aqueousReference.getLogInfiniteDiluteFugacity(i, waterIndex);
      }
    }
    return logFugacities;
  }

  /**
   * Calculate the standard potentials from formation data.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param logFugacities infinite-dilution logarithmic fugacity coefficients
   * @return standard chemical potential divided by RT for each component
   */
  private double[] calculateFormationPotentials(double temperature, double pressure, double[] logFugacities) {
    double[] potentials = new double[ion.length];
    double logPressure = Math.log(pressure / P0);
    for (int i = 0; i < ion.length; i++) {
      ComponentInterface component = system.getPhase(0).getComponent(i);
      potentials[i] = ion[i]
          ? (component.getIdealGasEnthalpyOfFormation() - temperature * component.getIdealGasAbsoluteEntropy())
              / (R * temperature) - logFugacities[i] + getLogMolalityConversion()
          : calculateIdealGasPotential(component, temperature) + logPressure;
    }
    return potentials;
  }

  /**
   * Calculate the ideal-gas standard potential of a neutral species at 1 bar.
   *
   * @param component neutral species
   * @param temperature temperature in K
   * @return standard chemical potential divided by RT
   */
  private static double calculateIdealGasPotential(ComponentInterface component, double temperature) {
    double enthalpy = component.getIdealGasEnthalpyOfFormation();
    double entropy = component.getIdealGasAbsoluteEntropy();
    if (Math.abs(enthalpy) <= NO_DATA && Math.abs(entropy) <= NO_DATA) {
      double gibbsEnergy = component.getGibbsEnergyOfFormation();
      return Math.abs(gibbsEnergy) > NO_DATA ? gibbsEnergy / (R * temperature) : 0.0;
    }
    double a = component.getCpA();
    double b = component.getCpB();
    if (Math.abs(a) > NO_DATA || Math.abs(b) > NO_DATA) {
      double c = component.getCpC();
      double d = component.getCpD();
      double e = component.getCpE();
      double difference = temperature - T0;
      double square = temperature * temperature - T0 * T0;
      double cube = Math.pow(temperature, 3) - Math.pow(T0, 3);
      double fourth = Math.pow(temperature, 4) - Math.pow(T0, 4);
      double fifth = Math.pow(temperature, 5) - Math.pow(T0, 5);
      enthalpy += a * difference + b / 2.0 * square + c / 3.0 * cube + d / 4.0 * fourth + e / 5.0 * fifth;
      entropy += a * Math.log(temperature / T0) + b * difference + c / 2.0 * square + d / 3.0 * cube + e / 4.0 * fourth;
    }
    return (enthalpy - temperature * entropy) / (R * temperature);
  }

  /**
   * Get the conversion from 1 mol/kg to the infinitely dilute mole fraction scale.
   *
   * @return ln(1/Mw) with the molar mass of water in kg/mol, or zero without an aqueous reference
   */
  private double getLogMolalityConversion() {
    return waterIndex < 0 || !system.hasAqueousIonReference() ? 0.0
        : -Math.log(system.getPhase(0).getComponent(waterIndex).getMolarMass());
  }

  /**
   * Calculate the shift of the ion potentials that brings the declared reactions to equilibrium at their own constants.
   *
   * <p>
   * For reaction r, the affinity sum(nu_ri*(g0_i + ln x_i + ln phi_i)) and ln(Q/K) contain the same activities, so
   * their difference is a constant at fixed temperature and pressure. On the molality basis it also contains the water
   * fraction, and the caller must repeat the solution from the new state. Only the sum over each reaction has meaning.
   * Its division between the ions is the smallest-norm choice and does not affect the equilibrium.
   * </p>
   *
   * @param state fluid at the temperature of the potentials
   * @param potentials standard potentials from formation data
   * @return shift divided by RT for each component, zero without declared reactions
   */
  private double[] calculateReactionShift(SystemInterface state, double[] potentials) {
    double[] shift = new double[potentials.length];
    int phaseIndex = ionic && hasDeclaredReactions() ? findIonicPhase() : -1;
    if (phaseIndex < 0) {
      return shift;
    }
    List<ChemicalReaction> reactions = state.getChemicalReactionOperations().getReactionList()
        .getChemicalReactionList();
    PhaseInterface phase = state.getPhase(phaseIndex);
    if (ionStoichiometry == null) {
      ionStoichiometry = new SimpleMatrix(reactions.size(), ion.length);
      for (int r = 0; r < reactions.size(); r++) {
        ChemicalReaction reaction = reactions.get(r);
        for (int s = 0; s < reaction.getNames().length; s++) {
          int i = phase.getComponent(reaction.getNames()[s]).getComponentNumber();
          if (ion[i]) {
            ionStoichiometry.set(r, i, ionStoichiometry.get(r, i) + reaction.getStocCoefs()[s]);
          }
        }
      }
      ionStoichiometryInverse = ionStoichiometry.pseudoInverse();
    }
    SimpleMatrix offset = new SimpleMatrix(reactions.size(), 1);
    for (int r = 0; r < reactions.size(); r++) {
      ChemicalReaction reaction = reactions.get(r);
      double affinity = 0.0;
      for (int s = 0; s < reaction.getNames().length; s++) {
        ComponentInterface component = phase.getComponent(reaction.getNames()[s]);
        affinity += reaction.getStocCoefs()[s] * (potentials[component.getComponentNumber()]
            + Math.log(component.getx()) + component.getLogFugacityCoefficient());
      }
      double difference = reaction.calcLogReactionResidual(state, phaseIndex) - affinity;
      if (!Double.isFinite(difference)) {
        throw new IllegalStateException("Cannot evaluate reaction " + reaction.getName() + " at the current state");
      }
      offset.set(r, 0, difference);
    }
    SimpleMatrix solution = ionStoichiometryInverse.mult(offset);
    double contradiction = ionStoichiometry.mult(solution).minus(offset).elementMaxAbs();
    if (!(contradiction <= REACTION_DATA_TOLERANCE)) {
      throw new IllegalStateException(
          "The declared equilibrium constants contradict each other or the formation data of "
              + "the neutral species by " + contradiction + " in ln(K)");
    }
    for (int i = 0; i < shift.length; i++) {
      shift[i] = solution.get(i, 0);
    }
    return shift;
  }

  /**
   * Describe the reference used at the present temperature, pressure and composition, so that a result can be
   * reproduced and compared. The text gives the source of the equilibrium constants, the ionic phase, ln(K) of each
   * declared reaction, and for each reacting species the standard potential and the reference fugacity.
   *
   * @return description with one item on each line
   * @throws IllegalStateException if the standard potentials cannot be evaluated
   */
  public String getDescription() {
    StringBuilder text = new StringBuilder();
    int ionicPhase = ionic ? findIonicPhase() : -1;
    boolean declared = ionic && hasDeclaredReactions();
    text.append("Model: ").append(system.getClass().getSimpleName()).append('\n');
    text.append("Temperature: ").append(system.getTemperature()).append(" K, pressure: ").append(system.getPressure())
        .append(" bara\n");
    text.append("Equilibrium defined by: ")
        .append(declared
            ? "declared reactions, data source " + system.getChemicalReactionOperations().getReactionDataSource()
                + ", concentration basis " + system.getChemicalReactionConcentrationBasis()
            : "formation enthalpy and entropy at 298.15 K and 1 bar")
        .append('\n');
    text.append("Neutral reference: ideal gas at 1 bar\n");
    if (ionic) {
      text.append("Ion reference: ")
          .append(waterIndex >= 0 && system.hasAqueousIonReference() ? "infinite dilution in water, 1 mol/kg"
              : "supplied by the declared reactions only")
          .append('\n');
      text.append("Ionic phase: ")
          .append(ionicPhase < 0 ? "none" : ionicPhase + " " + system.getPhase(ionicPhase).getType()).append('\n');
    }
    if (declared && ionicPhase >= 0) {
      for (ChemicalReaction reaction : system.getChemicalReactionOperations().getReactionList()
          .getChemicalReactionList()) {
        text.append("Reaction ").append(reaction.getName()).append(": ").append(Arrays.toString(reaction.getNames()))
            .append(' ').append(Arrays.toString(reaction.getStocCoefs())).append(", ln(K) = ")
            .append(Math.log(reaction.getK(system.getPhase(ionicPhase)))).append(", source: ")
            .append(reaction.getReference()).append('\n');
      }
    }
    double[] potentials = getStandardPotentials();
    for (int i = 0; i < ion.length; i++) {
      if (reactive[i]) {
        text.append("Species ").append(system.getPhase(0).getComponent(i).getComponentName()).append(": g0/RT = ")
            .append(potentials[i]).append(", ln(phi) reference = ").append(logReferenceFugacities[i]).append('\n');
      }
    }
    return text.toString();
  }

  /**
   * Check the declared reactions against their own equilibrium constants. They take place in a liquid, so they do not
   * apply to a gas without liquid.
   *
   * @param tolerance largest accepted |ln(Q/K)|
   * @return true when every declared reaction is at equilibrium, or when no declared reaction applies
   */
  public boolean isDeclaredEquilibrium(double tolerance) {
    return !ionic || !hasDeclaredReactions() || findIonicPhase() < 0
        || system.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual() <= tolerance;
  }

  /**
   * Check whether every declared reaction involves an ion, so that none can proceed in a gas.
   *
   * @return true when there are declared reactions and all of them are ionic
   */
  public boolean hasOnlyIonicReactions() {
    if (!hasDeclaredReactions()) {
      return false;
    }
    for (ChemicalReaction reaction : system.getChemicalReactionOperations().getReactionList()
        .getChemicalReactionList()) {
      if (Arrays.stream(reaction.getNames())
          .noneMatch(name -> ion[system.getPhase(0).getComponent(name).getComponentNumber()])) {
        return false;
      }
    }
    return true;
  }

  /**
   * Calculate the reaction reference missing from the system enthalpy and entropy.
   *
   * <p>
   * The caloric properties of a system omit the formation terms, and the model values of ions refer to the ideal gas.
   * Only differences between species matter, so the returned values are multiplied by the change in amounts from the
   * feed. Species that cannot react have a zero reference. The values follow from g0 by H = -T^2 d(G/T)/dT and S =
   * -dG/dT, including the temperature dependence of declared constants. The entropy also converts the reference
   * pressure of the system entropy to 1 bar.
   * </p>
   *
   * @return array with molar enthalpies in J/mol in row 0 and molar entropies in J/(mol K) in row 1
   */
  public double[][] getCaloricReference() {
    double[][] reference = new double[2][ion.length];
    double temperature = system.getTemperature();
    double pressure = system.getPressure();
    double pressureTerm = R * Math.log(P0 / ThermodynamicConstantsInterface.referencePressure);
    boolean reactiveIon = false;
    for (int i = 0; i < ion.length; i++) {
      if (!reactive[i]) {
        continue;
      }
      reactiveIon |= ion[i];
      ComponentInterface component = system.getPhase(0).getComponent(i);
      double formationEnthalpy = component.getIdealGasEnthalpyOfFormation() - component.getHID(T0, false);
      reference[0][i] = system.isUsingIdealGasEnthalpyOfFormation() ? 0.0 : formationEnthalpy;
      reference[1][i] = component.getIdealGasAbsoluteEntropy() - component.getIdEntropy(T0) + pressureTerm;
    }
    if (!reactiveIon) {
      return reference;
    }
    update();
    double[] warmFugacities = calculateReferenceFugacities(temperature + TEMPERATURE_STEP, pressure);
    double[] coldFugacities = calculateReferenceFugacities(temperature - TEMPERATURE_STEP, pressure);
    double[] shift = new double[ion.length];
    double[] warmShift = shift;
    double[] coldShift = shift;
    if (hasDeclaredReactions()) {
      shift = calculateReactionShift(system, formationPotentials);
      SystemInterface state = system.clone();
      warmShift = calculateShiftAt(state, temperature + TEMPERATURE_STEP, warmFugacities);
      coldShift = calculateShiftAt(state, temperature - TEMPERATURE_STEP, coldFugacities);
    }
    // The reference phases are shared with the fluid, so return them to its temperature.
    calculateReferenceFugacities(temperature, pressure);
    // The ion potential has no ln(P) term, whereas the system entropy contains -R ln(P).
    double constant = Math.log(pressure / P0) - getLogMolalityConversion();
    for (int i = 0; i < ion.length; i++) {
      if (!ion[i] || !reactive[i]) {
        continue;
      }
      double value = shift[i] - logReferenceFugacities[i];
      double derivative = (warmShift[i] - warmFugacities[i] - coldShift[i] + coldFugacities[i])
          / (2.0 * TEMPERATURE_STEP);
      reference[0][i] -= R * temperature * temperature * derivative;
      reference[1][i] -= R * (value + temperature * derivative - constant);
    }
    return reference;
  }

  /**
   * Evaluate the shift from the declared reactions at another temperature and the current composition.
   *
   * @param state copy of the fluid, changed to the given temperature
   * @param temperature temperature in K
   * @param logFugacities infinite-dilution logarithmic fugacity coefficients at that temperature
   * @return shift divided by RT for each component
   */
  private double[] calculateShiftAt(SystemInterface state, double temperature, double[] logFugacities) {
    state.setTemperature(temperature);
    state.init(1);
    return calculateReactionShift(state, calculateFormationPotentials(temperature, state.getPressure(), logFugacities));
  }
}
