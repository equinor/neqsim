package neqsim.pvtsimulation.flowassurance;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PitzerParameterDatasets;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPitzer;

/**
 * Aqueous free-ion activities and solvent activity for a specified chloride-sulfate brine at temperature and pressure.
 * The input is the composition of a single liquid on a kg-water basis, with no gas partition or aqueous ion pairing.
 * Ionic activities use the 1 mol/kg infinite-dilution standard. Water uses the pure liquid at the same T and P.
 *
 * @author ESOL
 * @version 1.0
 */
public final class ScaleBrineActivities {
  /** Supported aqueous thermodynamic models. */
  public enum Model {
    /** Maribo-Mogensen electrolyte CPA with the short-range ion-solvent term. */
    ELECTROLYTE_CPA,
    /** Full Pitzer GE equation using the explicitly selected USGS sulfate dataset. */
    PITZER
  }

  private final Model model;
  private final String datasetId;
  private final List<String> omittedSourceRows;
  private final double waterActivity;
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
    if (model == null || ionMolalities == null || !Double.isFinite(temperatureK) || temperatureK <= 0.0
        || !Double.isFinite(pressureBara) || pressureBara <= 0.0) {
      throw new IllegalArgumentException("A model, brine composition, positive finite Kelvin and bara are required");
    }
    double chargeBalance = 0.0;
    double equivalents = 0.0;
    for (Map.Entry<String, Double> entry : ionMolalities.entrySet()) {
      int charge = charge(entry.getKey());
      Double molality = entry.getValue();
      if (molality == null || !Double.isFinite(molality) || molality < 0.0) {
        throw new IllegalArgumentException("Expected finite nonnegative molality for " + entry.getKey());
      }
      chargeBalance += charge * molality;
      equivalents += Math.abs(charge) * molality;
    }
    if (!Double.isFinite(equivalents) || Math.abs(chargeBalance) > 1e-12 * equivalents) {
      throw new IllegalArgumentException("Unbalanced brine, charge residual (mol/kg water): " + chargeBalance);
    }
    return new ScaleBrineActivities(model, temperatureK, pressureBara, ionMolalities);
  }

  /**
   * Evaluates the requested aqueous phase at the prescribed composition.
   *
   * @param model equation family
   * @param temperatureK temperature in kelvin
   * @param pressureBara absolute pressure in bar
   * @param molalities checked free-ion composition
   */
  private ScaleBrineActivities(Model model, double temperatureK, double pressureBara, Map<String, Double> molalities) {
    this.model = model;
    SystemInterface brine = model == Model.PITZER ? new SystemPitzer(temperatureK, pressureBara)
        : new SystemElectrolyteCPAMM(temperatureK, pressureBara);
    brine.addComponent("water", 1.0);
    brine.addComponent("water", 1.0 / brine.getComponent("water").getMolarMass() - 1.0);
    for (Map.Entry<String, Double> ion : molalities.entrySet()) {
      if (ion.getValue() > 0.0) {
        brine.addComponent(ion.getKey(), ion.getValue());
      }
    }
    if (model == Model.PITZER) {
      brine.setMixingRule("classic");
    } else {
      ((SystemElectrolyteCPAMM) brine).setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE);
      brine.setMixingRule(10);
    }
    brine.init(0);
    PhaseInterface aqueous = brine.getPhase(1);
    if (model == Model.PITZER) {
      PhasePitzer phase = (PhasePitzer) aqueous;
      omittedSourceRows = PitzerParameterDatasets.getMissingPhreeqcPitzerCatalogRows(phase);
      PitzerParameterDatasets.applyPhreeqcScaleSulfate(phase);
      datasetId = phase.getParameterDatasetId();
    } else {
      omittedSourceRows = Collections.emptyList();
      datasetId = "SystemElectrolyteCPAMM/SHORT_RANGE";
    }
    brine.init(1, 1);
    int water = aqueous.getComponent("water").getComponentNumber();
    double xWater = aqueous.getComponent(water).getx();
    waterActivity = positive(model == Model.PITZER ? ((PhasePitzer) aqueous).getPitzerActivity(water)
        : xWater * aqueous.getActivityCoefficient(water, water), "water activity");
    for (int i = 0; i < aqueous.getNumberOfComponents(); i++) {
      if (i != water) {
        String name = aqueous.getComponent(i).getComponentName();
        // Unsymmetric EOS fugacity ratio is on a mole-fraction scale. Pitzer already supplies molal gamma.
        double gamma = positive(model == Model.PITZER ? aqueous.getActivityCoefficient(i)
            : xWater * aqueous.getActivityCoefficient(i, water), name);
        coefficients.put(name, gamma);
        activities.put(name, positive(gamma * molalities.get(name), name + " activity"));
      }
    }
  }

  /**
   * Finds the charge of an ion supported by both models.
   *
   * @param ion canonical component name
   * @return signed charge
   */
  private static int charge(String ion) {
    if ("Na+".equals(ion)) {
      return 1;
    }
    if ("Cl-".equals(ion)) {
      return -1;
    }
    if ("SO4--".equals(ion)) {
      return -2;
    }
    if ("Ca++".equals(ion) || "Ba++".equals(ion) || "Sr++".equals(ion)) {
      return 2;
    }
    throw new IllegalArgumentException("Unsupported sulfate scale ion: " + ion);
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
   * Returns the dimensionless ion activity, zero for an absent supported ion.
   *
   * @param ion canonical component name
   * @return molality-standard-state activity
   */
  public double getActivity(String ion) {
    charge(ion);
    return activities.getOrDefault(ion, 0.0);
  }

  /**
   * Returns the molal activity coefficient of a present ion.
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
