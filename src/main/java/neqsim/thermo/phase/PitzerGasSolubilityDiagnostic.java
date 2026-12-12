package neqsim.thermo.phase;

import java.io.Serializable;
import neqsim.thermo.component.ComponentGePitzer;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.IapwsHenryLaw;
import neqsim.thermo.util.humidair.HumidAir;

/**
 * Immutable diagnostic for one neutral solute's Pitzer aqueous reference and gas-solubility evidence.
 *
 * <p>
 * A fitted pure-water Henry correlation, complete interaction rows and a converged flash are different evidence levels.
 * In particular, the IAPWS reference is defined at water saturation and the current Pitzer implementation applies no
 * aqueous gas pressure correction. This report does not qualify a temperature-pressure-composition state.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class PitzerGasSolubilityDiagnostic implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Reference family actually selected by the Pitzer component, independently of its numerical capping. */
  public enum HenryReference {
    /** IAPWS pure-water saturation reference, converted from mole fraction to molality. */
    IAPWS_WATER_SATURATION,
    /** Historical database reference retained by the compatibility path. */
    LEGACY_DATABASE,
    /** MEG-specific reference of the explicit mixed-solvent parameter family. */
    MEG_MIXED_SOLVENT
  }

  /** Requested component's canonical NeqSim name. */
  private final String componentName;
  /** Temperature at the time of assessment, K. */
  private final double temperature;
  /** Absolute pressure at the time of assessment, bar. */
  private final double pressure;
  /** Reference family used by the component. */
  private final HenryReference henryReference;
  /** Independent pure-water correlation status; not the status of the selected compatibility reference. */
  private final IapwsHenryLaw.Status iapwsStatus;
  /** Whether the selected reference is replaced by the effectively insoluble limit. */
  private final boolean insolubleReference;
  /** Whether the current neutral-coverage audit includes this gas. */
  private final boolean gasIncludedInNeutralAudit;
  /** Selected dataset's scientific qualification. */
  private final PitzerParameterQualification datasetQualification;
  /** Active ionic-parameter coverage. */
  private final PitzerParameterCoverage ionicCoverage;
  /** Active neutral-parameter coverage. */
  private final PitzerNeutralParameterCoverage neutralCoverage;

  /**
   * Captures the selected references and interaction coverage.
   *
   * @param phase aqueous Pitzer role after lazy parameter selection
   * @param component requested neutral solute
   * @param ionicCoverage current primary-salt coverage
   */
  private PitzerGasSolubilityDiagnostic(PhasePitzer phase, ComponentGePitzer component,
      PitzerParameterCoverage ionicCoverage) {
    componentName = component.getComponentName();
    temperature = phase.getTemperature();
    pressure = phase.getPressure();
    henryReference = component.getHenryReferenceType(phase);
    iapwsStatus = IapwsHenryLaw.assess(componentName, temperature).getStatus();
    insolubleReference = component.isUsingInsolubleHenryLimit(phase);
    this.ionicCoverage = ionicCoverage;
    neutralCoverage = phase.auditNeutralPitzerParameterCoverage();
    gasIncludedInNeutralAudit = neutralCoverage.getActiveNeutralSolutes().contains(componentName);
    datasetQualification = PitzerParameterDatasets.getQualification(phase.getParameterDatasetId());
  }

  /**
   * Assesses a neutral solute without flashing or changing any interaction value.
   *
   * <p>
   * The same lazy parameter selection as the ordinary coverage API is completed first. After changing component
   * amounts, initialize composition with {@code init(0)} before requesting coverage. Existing unsupported ionic
   * topologies retain their normal selection error. Zero-amount and excluded EOS hydrocarbons are not silently treated
   * as covered gases when the neutral audit omits them.
   * </p>
   *
   * @param phase aqueous Pitzer role
   * @param componentName name of a present non-water neutral solute
   * @return immutable reference and qualification snapshot
   * @throws IllegalArgumentException when water or the requested neutral solute is absent
   * @throws IllegalStateException when automatic parameter selection rejects an unsupported topology
   */
  public static PitzerGasSolubilityDiagnostic assess(PhasePitzer phase, String componentName) {
    if (phase == null || componentName == null || !phase.hasComponent("water") || !phase.hasComponent(componentName)) {
      throw new IllegalArgumentException(
          "Pitzer gas-solubility assessment requires water and a present neutral solute");
    }
    ComponentInterface component = phase.getComponent(componentName);
    if (component.getIonicCharge() != 0 || "water".equalsIgnoreCase(component.getComponentName())) {
      throw new IllegalArgumentException("Pitzer gas-solubility assessment requires a non-water neutral solute");
    }
    PitzerParameterCoverage ionicCoverage = phase.getPitzerParameterCoverage();
    return new PitzerGasSolubilityDiagnostic(phase, (ComponentGePitzer) component, ionicCoverage);
  }

  /** @return canonical NeqSim name of the assessed solute */
  public String getComponentName() {
    return componentName;
  }

  /** @return assessed temperature in K */
  public double getTemperature() {
    return temperature;
  }

  /** @return assessed absolute pressure in bar */
  public double getPressure() {
    return pressure;
  }

  /** @return selected Henry-reference family, independently of numerical capping */
  public HenryReference getHenryReference() {
    return henryReference;
  }

  /**
   * Returns the separate IAPWS pure-water temperature assessment.
   *
   * @return IAPWS status; a fitted-range result does not mean IAPWS is selected or brine solubility is validated
   */
  public IapwsHenryLaw.Status getIapwsStatus() {
    return iapwsStatus;
  }

  /** @return true when the selected reference uses the effectively insoluble numerical limit */
  public boolean isUsingInsolubleReference() {
    return insolubleReference;
  }

  /** @return true only when this gas participates in the reported active neutral-coverage audit */
  public boolean isGasIncludedInNeutralAudit() {
    return gasIncludedInNeutralAudit;
  }

  /** @return immutable scientific qualification of the selected parameter dataset */
  public PitzerParameterQualification getDatasetQualification() {
    return datasetQualification;
  }

  /** @return immutable primary-salt coverage using the existing active-amount threshold */
  public PitzerParameterCoverage getIonicCoverage() {
    return ionicCoverage;
  }

  /** @return immutable neutral coverage using the existing active topology */
  public PitzerNeutralParameterCoverage getNeutralCoverage() {
    return neutralCoverage;
  }

  /**
   * Reports whether the aqueous neutral reference includes a pressure/Poynting correction.
   *
   * @return false; the explicit fugacity-coefficient factor 1/P is not a pressure correction
   */
  public boolean hasAqueousPressureCorrection() {
    return false;
  }

  /**
   * Reports independent gas-solubility qualification at the assessed state.
   *
   * @return false because no current Pitzer gas-solubility temperature-pressure-composition envelope is qualified
   */
  public boolean isValidatedAtCurrentState() {
    return false;
  }

  /**
   * Formats the reference choice, numerical support and observable-specific evidence boundary.
   *
   * @return deterministic diagnostic suitable for Java and JPype callers
   */
  public String formatDiagnostic() {
    return "Pitzer gas-solubility assessment: component='" + componentName + "', T=" + temperature + " K, P=" + pressure
        + " bara, HenryReference=" + henryReference + ", IAPWSStatus=" + iapwsStatus + ", insolubleReference="
        + insolubleReference + ", aqueousPressureCorrection=NONE"
        + ", standardState='molality; IAPWS references are defined at pure-water saturation'"
        + ", gasIncludedInNeutralAudit=" + gasIncludedInNeutralAudit + ", ionicCoverageComplete="
        + ionicCoverage.isComplete() + ", neutralCoverageComplete=" + neutralCoverage.isComplete()
        + ", currentStateValidated=false, " + datasetQualification.formatDiagnostic();
  }

  /**
   * Requires independent gas-solubility evidence at the requested state.
   *
   * @throws IllegalStateException because the current gas-solubility state has no qualified envelope
   */
  public void requireValidatedAtCurrentState() {
    throw new IllegalStateException(formatDiagnostic());
  }

  /**
   * Estimates molecular gas molality at a specified gas fugacity for comparison with a flash.
   *
   * <p>
   * This independent estimate uses the IAPWS Henry reference. It leaves Pitzer activities and the flash unchanged.
   * </p>
   *
   * @param gas hydrogen or methane
   * @param temperatureK temperature in kelvin
   * @param pressureBar total pressure in bara
   * @param fugacityBar molecular gas fugacity in bar
   * @param saltMolality NaCl formula units per kg water
   * @return screening estimate in mol per kg water
   * @throws IllegalArgumentException if the state is outside the diagnostic window
   */
  public static double estimateGasMolalityInNaCl(String gas, double temperatureK, double pressureBar,
      double fugacityBar, double saltMolality) {
    checkWindow(gas, temperatureK, pressureBar, saltMolality);
    if (!(fugacityBar >= 0.0) || !Double.isFinite(fugacityBar)) {
      throw new IllegalArgumentException("Expected finite nonnegative fugacity");
    }
    double henry = IapwsHenryLaw.getHenryCoefficientBar(gas, temperatureK) * IapwsHenryLaw.WATER_MOLAR_MASS_KG_PER_MOL;
    return fugacityBar / henry * Math.exp(-logPressureFactor(gas, temperatureK, pressureBar)
        - saltSlope(gas, temperatureK) * saltMolality);
  }

  /**
   * Checks the screening envelope shared with the experimental isothermal solver.
   *
   * @param gas canonical component
   * @param temperatureK temperature in kelvin
   * @param pressureBar absolute pressure in bar
   * @param saltMolality NaCl molality in mol/kg water
   */
  static void checkWindow(String gas, double temperatureK, double pressureBar, double saltMolality) {
    boolean hydrogen = "hydrogen".equals(gas);
    boolean inWindow;
    if (hydrogen) {
      inWindow = temperatureK >= 298.15 && temperatureK <= 423.15 && pressureBar <= 460.0 && saltMolality <= 2.5;
    } else {
      inWindow = "methane".equals(gas) && temperatureK == 298.15 && pressureBar <= 52.0 && saltMolality <= 4.0;
    }
    if (!inWindow || !(saltMolality >= 0.0) || !IapwsHenryLaw.isUsable(gas, temperatureK)) {
      throw new IllegalArgumentException("Unsupported gas, temperature, pressure or NaCl molality");
    }
    double saturationBar = HumidAir.saturationPressureWater(temperatureK) / 1.0e5;
    if (!(pressureBar >= saturationBar)) {
      throw new IllegalArgumentException("Expected at least the saturation pressure of water");
    }
  }

  /**
   * Evaluates the natural-log salt slope.
   *
   * @param gas canonical component
   * @param temperatureK temperature in kelvin
   * @return slope in kg/mol
   */
  static double saltSlope(String gas, double temperatureK) {
    if ("hydrogen".equals(gas)) {
      // Frontiers in Energy Research 2024, doi:10.3389/fenrg.2024.1356491, Eqs. 4 and 9.
      double theta = temperatureK / 273.15 - 1.0;
      return 0.2898 + theta * (-1.4330 + theta * (3.9584 - 3.1666 * theta));
    }
    // Interpolate the Morrison-Billett decimal salt slopes and convert to natural logs.
    return Math.log(10.0) * (0.153 + (0.127 - 0.153) * (temperatureK - 285.75) / (303.15 - 285.75));
  }

  /**
   * Evaluates the pressure integral from water saturation on one isotherm.
   *
   * @param gas canonical component
   * @param temperatureK temperature in kelvin
   * @param pressureBar absolute pressure in bar
   * @return dimensionless natural logarithm of the Poynting factor
   */
  static double logPressureFactor(String gas, double temperatureK, double pressureBar) {
    double saturationBar = HumidAir.saturationPressureWater(temperatureK) / 1.0e5;
    double theta = temperatureK / 273.15 - 1.0;
    // Frontiers Eq. 10 for H2 and Wilhelm et al. Table XI for methane, both in cubic centimetres per mole.
    double volume = "hydrogen".equals(gas) ? 19.615 + theta * (-7.64 + 33.425 * theta) : 37.3;
    return 0.1 * volume * (pressureBar - saturationBar) / (8.314462618 * temperatureK);
  }
}
