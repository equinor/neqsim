package neqsim.thermodynamicoperations.flashops.reactiveflash;

import java.util.HashMap;
import java.util.Map;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemInterface;

/**
 * Standard chemical potentials shared by the reactive TP, PH and PS flashes.
 *
 * <p>
 * The chemical potential of species i in phase j is written as mu_ji/RT = g0_i + ln(x_ji) + ln(phi_ji) for every
 * species, so g0 has to carry the reference state. All species use the same datum, H - T*S with formation enthalpies
 * and absolute entropies at 298.15 K and 1 bar:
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
 * entropies of the elements, which do not cancel in a reaction between neutral and ionic species.
 * </p>
 *
 * <p>
 * The standard-state heat capacity and volume of an ion are taken as zero. Extrapolation in temperature is therefore a
 * van 't Hoff extrapolation with constant ion enthalpy.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class ReactiveStandardState {
  /** Gas constant in J/(mol K). */
  private static final double R = ThermodynamicConstantsInterface.R;

  /** Temperature of the tabulated standard properties in K. */
  private static final double T0 = 298.15;

  /** Pressure of the tabulated standard properties in bara. */
  private static final double P0 = 1.0;

  /** Largest accepted difference between tabulated and recalculated Gibbs energy of formation in J/mol. */
  private static final double GIBBS_TOLERANCE = 2000.0;

  /** Half temperature step for the reference-state derivative in K. */
  private static final double TEMPERATURE_STEP = 0.1;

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

  /** Thermodynamic system supplying component data, temperature and pressure. */
  private final SystemInterface system;

  /** Element and charge balances. */
  private final FormulaMatrix formula;

  /** Phase used to evaluate the aqueous reference of the ions, or null without ions or an electrolyte EOS. */
  private final PhaseInterface aqueousReference;

  /** Component index of water, or -1. */
  private final int waterIndex;

  /**
   * Create the standard state for the current species, temperature and pressure.
   *
   * @param system thermodynamic system
   * @param formula element and charge balances of the same system
   */
  ReactiveStandardState(SystemInterface system, FormulaMatrix formula) {
    this.system = system;
    this.formula = formula;
    PhaseInterface first = system.getPhase(0);
    int water = -1;
    for (int i = 0; i < first.getNumberOfComponents(); i++) {
      if ("water".equals(first.getComponent(i).getComponentName())) {
        water = i;
      }
    }
    waterIndex = water;
    aqueousReference = formula.hasIonicSpecies() && isElectrolyteModel(system) && water >= 0 ? selectAqueousPhase()
        : null;
  }

  /**
   * Check whether ion fugacity coefficients of the model can be tied to the aqueous infinite-dilution reference.
   *
   * @param system thermodynamic system
   * @return true for the electrolyte equations of state derived from the Furst model
   */
  static boolean isElectrolyteModel(SystemInterface system) {
    return system instanceof SystemFurstElectrolyteEos;
  }

  /**
   * Select the phase for the infinite-dilution evaluation. The reference is a property of the liquid root. A gas-like
   * phase zero must not supply it.
   *
   * @return non-gas phase with the highest water fraction, or a liquid copy of the first phase
   */
  private PhaseInterface selectAqueousPhase() {
    PhaseInterface best = null;
    for (int j = 0; j < system.getNumberOfPhases(); j++) {
      PhaseInterface phase = system.getPhase(j);
      if (phase.getType() != PhaseType.GAS
          && (best == null || phase.getComponent(waterIndex).getx() > best.getComponent(waterIndex).getx())) {
        best = phase;
      }
    }
    if (best == null) {
      best = system.getPhase(0).clone();
      best.setType(PhaseType.LIQUID);
    }
    return best;
  }

  /**
   * Check that the ions taking part in reactions have a defined reference state in this model.
   *
   * @throws IllegalStateException if the model, the solvent or the tabulated ion data cannot define the state
   */
  void validateReactiveIons() {
    for (int i = 0; i < formula.getNumberOfComponents(); i++) {
      if (!formula.isIon(i) || !formula.isReactive(i)) {
        continue;
      }
      String name = formula.getComponentNames()[i];
      if (!isElectrolyteModel(system)) {
        throw new IllegalStateException("The Modified RAND reactive flash has no ion reference state for "
            + system.getClass().getSimpleName() + " (reactive ion " + name
            + "). Use an electrolyte EOS based on SystemFurstElectrolyteEos, or TPflash() with chemicalReactionInit().");
      }
      if (waterIndex < 0) {
        throw new IllegalStateException("Reactive ion " + name + " needs water for its aqueous reference state");
      }
      if (!hasConsistentFormationData(i)) {
        throw new IllegalStateException("Formation enthalpy, entropy and Gibbs energy of reactive ion " + name
            + " are missing or inconsistent. Use TPflash() with chemicalReactionInit() for this chemistry.");
      }
    }
  }

  /**
   * Recalculate the Gibbs energy of formation of an ion from its enthalpy, entropy and elements. The electron carries
   * the entropy of half a mole of hydrogen because H+(aq) has zero entropy and zero formation properties by convention.
   *
   * @param index component index
   * @return true if the three tabulated values describe the same aqueous species
   */
  private boolean hasConsistentFormationData(int index) {
    ComponentInterface component = system.getPhase(0).getComponent(index);
    double formationEntropy = component.getIdealGasAbsoluteEntropy();
    String[] elements = formula.getElementNames();
    for (int k = 0; k < elements.length; k++) {
      double coefficient = formula.get(k, index);
      if (coefficient == 0.0) {
        continue;
      }
      if ("Charge".equals(elements[k])) {
        formationEntropy += coefficient * ELEMENT_ENTROPY.get("H");
      } else if (ELEMENT_ENTROPY.containsKey(elements[k])) {
        formationEntropy -= coefficient * ELEMENT_ENTROPY.get(elements[k]);
      } else {
        return false;
      }
    }
    double gibbsEnergy = component.getIdealGasEnthalpyOfFormation() - T0 * formationEntropy;
    return Math.abs(gibbsEnergy - component.getGibbsEnergyOfFormation()) < GIBBS_TOLERANCE;
  }

  /**
   * Calculate the infinite-dilution logarithmic fugacity coefficient of an ion in water.
   *
   * @param index component index
   * @return natural logarithm on the mole fraction scale, or zero when the model has no aqueous ion reference
   */
  double getLogReferenceFugacity(int index) {
    return aqueousReference == null || !formula.isIon(index) ? 0.0
        : aqueousReference.getLogInfiniteDiluteFugacity(index, waterIndex);
  }

  /**
   * Calculate the dimensionless standard chemical potential of an ion.
   *
   * @param index component index of the ion
   * @param logReferenceFugacity value from {@link #getLogReferenceFugacity(int)}
   * @return standard chemical potential divided by RT
   */
  double getIonPotential(int index, double logReferenceFugacity) {
    double temperature = system.getTemperature();
    ComponentInterface ion = system.getPhase(0).getComponent(index);
    double standard = (ion.getIdealGasEnthalpyOfFormation() - temperature * ion.getIdealGasAbsoluteEntropy())
        / (R * temperature);
    return standard - logReferenceFugacity + getLogMolalityConversion();
  }

  /**
   * Get the conversion from 1 mol/kg to the infinitely dilute mole fraction scale.
   *
   * @return ln(1/Mw) with the molar mass of water in kg/mol, or zero without an aqueous reference
   */
  private double getLogMolalityConversion() {
    return aqueousReference == null ? 0.0 : -Math.log(system.getPhase(0).getComponent(waterIndex).getMolarMass());
  }

  /**
   * Calculate the reaction reference missing from the system enthalpy and entropy.
   *
   * <p>
   * The caloric properties of a system omit the formation terms, and the model values of ions refer to the ideal gas.
   * Only differences between species matter, so the returned values are multiplied by the change in amounts from the
   * feed. Species that cannot react have a zero reference. The values follow from g0 by H = -T^2 d(G/T)/dT and S =
   * -dG/dT. The entropy also converts the reference pressure of the system entropy to 1 bar.
   * </p>
   *
   * @return array with molar enthalpies in J/mol in row 0 and molar entropies in J/(mol K) in row 1
   */
  double[][] getCaloricReference() {
    int count = formula.getNumberOfComponents();
    double[][] reference = new double[2][count];
    double temperature = system.getTemperature();
    double pressureTerm = R * Math.log(P0 / ThermodynamicConstantsInterface.referencePressure);
    for (int i = 0; i < count; i++) {
      if (!formula.isReactive(i)) {
        continue;
      }
      ComponentInterface component = system.getPhase(0).getComponent(i);
      double formationEnthalpy = component.getIdealGasEnthalpyOfFormation() - component.getHID(T0, false);
      reference[0][i] = system.isUsingIdealGasEnthalpyOfFormation() ? 0.0 : formationEnthalpy;
      reference[1][i] = component.getIdealGasAbsoluteEntropy() - component.getIdEntropy(T0) + pressureTerm;
    }
    if (aqueousReference != null) {
      PhaseInterface phase = aqueousReference.clone();
      double logPressure = Math.log(system.getPressure() / P0);
      for (int i = 0; i < count; i++) {
        if (!formula.isIon(i) || !formula.isReactive(i)) {
          continue;
        }
        double logFugacity = getLogReferenceFugacity(i);
        phase.setTemperature(temperature + TEMPERATURE_STEP);
        double derivative = phase.getLogInfiniteDiluteFugacity(i, waterIndex);
        phase.setTemperature(temperature - TEMPERATURE_STEP);
        derivative = (derivative - phase.getLogInfiniteDiluteFugacity(i, waterIndex)) / (2.0 * TEMPERATURE_STEP);
        reference[0][i] += R * temperature * temperature * derivative;
        // The ion potential has no ln(P) term, whereas the system entropy contains -R ln(P).
        reference[1][i] += R * (logFugacity + temperature * derivative - getLogMolalityConversion() + logPressure);
      }
    }
    return reference;
  }
}
