package neqsim.pvtsimulation.flowassurance;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PitzerParameterDatasets;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemPitzer;

/**
 * Aqueous species activities and water activity for a single chloride-sulfate or carbonate brine at specified T and P.
 * The caller supplies the free-species molalities. Dissolved solutes use the 1 mol/kg infinite-dilution standard. Water
 * uses the pure liquid at the same T and P.
 *
 * @author ESOL
 * @version 1.0
 */
public final class ScaleBrineActivities {
  /** Supported aqueous thermodynamic models. */
  public enum Model {
    /** Maribo-Mogensen electrolyte CPA with the short-range ion-solvent term. */
    ELECTROLYTE_CPA,
    /** Full Pitzer GE equation with the USGS sulfate or carbonate dataset for the selected calculation. */
    PITZER
  }

  private static final List<String> SULFATE_SPECIES = Arrays.asList("Na+", "Ca++", "Ba++", "Sr++", "Cl-", "SO4--");
  private static final List<String> REACTIVE_SPECIES = Arrays.asList("Na+", "Ca++", "Mg++", "Cl-", "SO4--", "CO2",
      "HCO3-", "CO3--", "H3O+", "OH-", "HSO4-", "MgOH+", "MgCO3");
  private final boolean reactive;
  private final Model model;
  private final String datasetId;
  private final List<String> omittedSourceRows;
  private final double waterActivity;
  private final double chargeResidualMolKg;
  private final Map<String, Double> activities = new LinkedHashMap<>();
  private final Map<String, Double> coefficients = new LinkedHashMap<>();

  /**
   * Evaluates aqueous ion activities for a charge-balanced mixture of Na+, Ca++, Ba++, Sr++, Cl- and SO4--. For the
   * explicit Pitzer dataset the omitted source interaction terms have the PHREEQC zero convention.
   *
   * @param model aqueous activity model
   * @param temperatureK temperature in kelvin
   * @param pressureBara absolute pressure in bar
   * @param ionMolalities free-ion molalities in mol/kg water, with absent ions omitted or specified as zero
   * @return activities at the supplied liquid composition
   * @throws IllegalArgumentException for invalid state, species, molality or charge imbalance
   * @throws IllegalStateException for invalid activity coefficients
   */
  public static ScaleBrineActivities evaluate(Model model, double temperatureK, double pressureBara,
      Map<String, Double> ionMolalities) {
    return evaluate(model, temperatureK, pressureBara, ionMolalities, false);
  }

  /**
   * Evaluates a free-species trial state for aqueous carbonate/sulfate association and mineral SI. Signed charge
   * residual is returned so a calling electroneutrality or fixed-pH iteration can use this operation. Supported species
   * are Na+, Ca++, Mg++, Cl-, SO4--, HCO3-, CO3--, CO2, H3O+, OH-, and HSO4-. The full Pitzer route also supports
   * MgCO3(aq) (key MgCO3) and MgOH+. The EOS has no species parameters for these two complexes. Positive amounts of
   * either require a data assessment; they cannot be evaluated by the EOS.
   *
   * @param model aqueous activity model
   * @param temperatureK temperature in kelvin
   * @param pressureBara absolute pressure in bar
   * @param speciesMolalities free species in mol/kg solvent water
   * @return molal solute activities, water activity and free charge imbalance
   * @throws IllegalArgumentException for invalid model, species, molalities, T or P
   */
  public static ScaleBrineActivities evaluateReactive(Model model, double temperatureK, double pressureBara,
      Map<String, Double> speciesMolalities) {
    return evaluate(model, temperatureK, pressureBara, speciesMolalities, true);
  }

  /**
   * Validates free-species inventory and constructs the selected aqueous role.
   *
   * @param model activity model
   * @param temperatureK temperature in kelvin
   * @param pressureBara absolute pressure in bar
   * @param ionMolalities free concentrations in mol/kg water
   * @param reactive true for carbonate speciation trials that can have a charge residual
   * @return evaluated water and solute activities
   */
  private static ScaleBrineActivities evaluate(Model model, double temperatureK, double pressureBara,
      Map<String, Double> ionMolalities, boolean reactive) {
    if (model == null || ionMolalities == null || !Double.isFinite(temperatureK) || temperatureK <= 0.0
        || !Double.isFinite(pressureBara) || pressureBara <= 0.0) {
      throw new IllegalArgumentException("A model, brine composition, positive finite Kelvin and bara are required");
    }
    double chargeBalance = 0.0;
    double equivalents = 0.0;
    for (Map.Entry<String, Double> entry : ionMolalities.entrySet()) {
      String name = entry.getKey();
      int charge = charge(name, reactive);
      Double molality = entry.getValue();
      if (molality == null || !Double.isFinite(molality) || molality < 0.0) {
        throw new IllegalArgumentException("Expected finite nonnegative molality for " + entry.getKey());
      }
      if (reactive && model == Model.ELECTROLYTE_CPA && molality > 0.0 && isMagnesiumComplex(name)) {
        throw new IllegalArgumentException("CPA-MM has no aqueous species parameters for " + name);
      }
      chargeBalance += charge * molality;
      equivalents += Math.abs(charge) * molality;
    }
    if (!Double.isFinite(equivalents) || (!reactive && Math.abs(chargeBalance) > 1e-12 * equivalents)) {
      throw new IllegalArgumentException("Unbalanced brine, charge residual (mol/kg water): " + chargeBalance);
    }
    return new ScaleBrineActivities(model, temperatureK, pressureBara, ionMolalities, reactive, chargeBalance);
  }

  /**
   * Evaluates the requested aqueous phase at the prescribed composition.
   *
   * @param model equation family
   * @param temperatureK temperature in kelvin
   * @param pressureBara absolute pressure in bar
   * @param molalities checked free-species composition
   * @param reactive carbonate speciation mode
   * @param chargeBalance signed dissolved charge residual (mol/kg)
   */
  private ScaleBrineActivities(Model model, double temperatureK, double pressureBara, Map<String, Double> molalities,
      boolean reactive, double chargeBalance) {
    this.model = model;
    this.reactive = reactive;
    this.chargeResidualMolKg = chargeBalance;
    PhaseInterface aqueous;
    if (model == Model.PITZER) {
      PhasePitzer phase = pitzerBrine(temperatureK, pressureBara, molalities);
      omittedSourceRows = PitzerParameterDatasets.getMissingPhreeqcPitzerCatalogRows(phase);
      if (reactive) {
        PitzerParameterDatasets.applyPhreeqcScaleCarbonate(phase);
      } else {
        PitzerParameterDatasets.applyPhreeqcScaleSulfate(phase);
      }
      // Aqueous-only complexes have Pitzer activities and do not need fictitious gas Henry references.
      phase.init(phase.getNumberOfMolesInPhase(), phase.getNumberOfComponents(), 1, PhaseType.AQUEOUS, 1.0);
      aqueous = phase;
      datasetId = phase.getParameterDatasetId();
    } else {
      aqueous = eosBrine(temperatureK, pressureBara, molalities);
      omittedSourceRows = Collections.emptyList();
      datasetId = "SystemElectrolyteCPAMM/SHORT_RANGE";
    }
    int water = aqueous.getComponent("water").getComponentNumber();
    double xWater = aqueous.getComponent(water).getx();
    waterActivity = positive(model == Model.PITZER ? ((PhasePitzer) aqueous).getPitzerActivity(water)
        : xWater * aqueous.getActivityCoefficient(water, water), "water activity");
    for (int i = 0; i < aqueous.getNumberOfComponents(); i++) {
      if (i != water) {
        String name = aqueous.getComponent(i).getComponentName();
        if ("H+".equals(name)) {
          name = "H3O+";
        }
        // Unsymmetric EOS fugacity ratio is on a mole-fraction scale. Pitzer already supplies molal gamma.
        double gamma = positive(model == Model.PITZER ? aqueous.getActivityCoefficient(i)
            : xWater * aqueous.getActivityCoefficient(i, water), name);
        coefficients.put(name, gamma);
        activities.put(name, positive(gamma * molalities.get(name), name + " activity"));
      }
    }
  }

  /**
   * Prepares the GE aqueous role alone, including complexes that only have an aqueous standard state.
   *
   * @param temperatureK temperature in kelvin
   * @param pressureBara pressure in bar absolute
   * @param molalities free-species molalities
   * @return phase at the specified composition, before installing source interactions
   */
  private static PhasePitzer pitzerBrine(double temperatureK, double pressureBara, Map<String, Double> molalities) {
    PhasePitzer phase = (PhasePitzer) new SystemPitzer(temperatureK, pressureBara).getPhase(1);
    phase.addComponent("water", 1.0, 1.0, 0);
    double waterKg = phase.getComponent(0).getMolarMass();
    for (Map.Entry<String, Double> entry : molalities.entrySet()) {
      if (entry.getValue() > 0.0) {
        String name = entry.getKey();
        double moles = entry.getValue() * waterKg;
        if (isMagnesiumComplex(name)) {
          phase.addAqueousMagnesiumComplex(name, moles);
        } else {
          int index = phase.getNumberOfComponents();
          phase.addComponent(name, moles, moles, index);
          if ("H3O+".equals(name)) {
            phase.getComponent(index).setComponentName("H+");
          }
        }
      }
    }
    phase.init(phase.getNumberOfMolesInPhase(), phase.getNumberOfComponents(), 0, PhaseType.AQUEOUS, 1.0);
    return phase;
  }

  /**
   * Builds the electrolyte CPA liquid and initializes the fugacities needed by the infinite-dilution reference.
   *
   * @param temperatureK temperature in kelvin
   * @param pressureBara pressure in bar absolute
   * @param molalities free-species molalities
   * @return evaluated liquid phase
   */
  private static PhaseInterface eosBrine(double temperatureK, double pressureBara, Map<String, Double> molalities) {
    SystemElectrolyteCPAMM brine = new SystemElectrolyteCPAMM(temperatureK, pressureBara);
    brine.addComponent("water", 1.0);
    brine.addComponent("water", 1.0 / brine.getComponent("water").getMolarMass() - 1.0);
    for (Map.Entry<String, Double> entry : molalities.entrySet()) {
      if (entry.getValue() > 0.0) {
        brine.addComponent(entry.getKey(), entry.getValue());
      }
    }
    brine.setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE);
    brine.setMixingRule(10);
    brine.init(0);
    brine.init(1, 1);
    return brine.getPhase(1);
  }

  /**
   * Finds the charge of an ion supported by both models.
   *
   * @param ion canonical component name
   * @param reactive use the carbonate reaction species
   * @return signed charge
   */
  private static int charge(String ion, boolean reactive) {
    if (!(reactive ? REACTIVE_SPECIES : SULFATE_SPECIES).contains(ion)) {
      throw new IllegalArgumentException("Unsupported aqueous scale species: " + ion);
    }
    if (ion.endsWith("++")) {
      return 2;
    }
    if (ion.endsWith("--")) {
      return -2;
    }
    if (ion.endsWith("+")) {
      return 1;
    }
    return ion.endsWith("-") ? -1 : 0;
  }

  /**
   * Identifies Pitzer-only aqueous complexes.
   *
   * @param name species
   * @return true for MgCO3 and MgOH+
   */
  private static boolean isMagnesiumComplex(String name) {
    return "MgOH+".equals(name) || "MgCO3".equals(name);
  }

  /**
   * Rejects numerical failures in the selected thermodynamic model.
   *
   * @param value calculated activity or coefficient
   * @param property diagnostic identity
   * @return finite positive value
   */
  private static double positive(double value, String property) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalStateException("Invalid " + property + ": " + value);
    }
    return value;
  }

  /**
   * Returns the dimensionless solute activity, zero for an absent supported species.
   *
   * @param ion canonical component name
   * @return molality-standard-state activity
   */
  public double getActivity(String ion) {
    charge(ion, reactive);
    return activities.getOrDefault(ion, 0.0);
  }

  /**
   * Returns the molal activity coefficient of a present solute.
   *
   * @param ion canonical component name
   * @return activity coefficient
   * @throws IllegalArgumentException if the species has zero molality or is absent
   */
  public double getActivityCoefficient(String ion) {
    Double gamma = coefficients.get(ion);
    if (gamma == null) {
      throw new IllegalArgumentException("No coefficient evaluated for " + ion);
    }
    return gamma;
  }

  /**
   * Reports the charge of the supplied species, summing each molality times its signed charge.
   *
   * @return net equivalents per kg solvent water
   */
  public double getChargeResidualMolKg() {
    return chargeResidualMolKg;
  }

  /**
   * Returns pure-liquid-referenced water activity.
   *
   * @return water activity
   */
  public double getWaterActivity() {
    return waterActivity;
  }

  /**
   * Returns the selected thermodynamic model.
   *
   * @return equation family
   */
  public Model getModel() {
    return model;
  }

  /**
   * Returns the identity of the parameterization used in the calculation.
   *
   * @return parameterization identity
   */
  public String getDatasetId() {
    return datasetId;
  }

  /**
   * Lists required source rows that the explicit Pitzer convention treated as zero. Optional beta2 terms are excluded.
   *
   * @return read-only sorted source omissions, empty for the EOS
   */
  public List<String> getOmittedSourceRows() {
    return Collections.unmodifiableList(omittedSourceRows);
  }
}
