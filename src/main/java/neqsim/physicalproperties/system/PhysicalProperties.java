/*
 * PhysicalProperties.java
 *
 * Created on 29. oktober 2000, 16:13
 */

package neqsim.physicalproperties.system;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.CO2ConductivityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.ChungDenseConductivityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.FrictionTheoryConductivityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.HydrogenConductivityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.PFCTConductivityMethodMod86;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.WaterConductivityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.diffusivity.CorrespondingStatesDiffusivity;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.CO2ViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.FrictionTheoryViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.KTAViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.KTAViscosityMethodMod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.LBCViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.MethaneViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.MuznyModViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.MuznyViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.PFCTViscosityMethod;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.PFCTViscosityMethodHeavyOil;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.PFCTViscosityMethodMod86;
import neqsim.physicalproperties.methods.gasphysicalproperties.conductivity.ChungConductivityMethod;
import neqsim.physicalproperties.methods.gasphysicalproperties.diffusivity.FullerSchettlerGiddingsDiffusivity;
import neqsim.physicalproperties.methods.gasphysicalproperties.diffusivity.WilkeLeeDiffusivity;
import neqsim.physicalproperties.methods.liquidphysicalproperties.conductivity.FilippovConductivityMethod;
import neqsim.physicalproperties.methods.liquidphysicalproperties.density.Costald;
import neqsim.physicalproperties.methods.liquidphysicalproperties.diffusivity.AmineDiffusivity;
import neqsim.physicalproperties.methods.liquidphysicalproperties.diffusivity.HaydukMinhasDiffusivity;
import neqsim.physicalproperties.methods.liquidphysicalproperties.diffusivity.HighPressureDiffusivity;
import neqsim.physicalproperties.methods.liquidphysicalproperties.diffusivity.SiddiqiLucasMethod;
import neqsim.physicalproperties.methods.liquidphysicalproperties.diffusivity.TynCalusDiffusivity;
import neqsim.physicalproperties.methods.liquidphysicalproperties.diffusivity.WilkeChangDiffusivity;
import neqsim.physicalproperties.methods.liquidphysicalproperties.viscosity.LetsouStielViscosity;
import neqsim.physicalproperties.methods.methodinterface.ConductivityInterface;
import neqsim.physicalproperties.methods.methodinterface.DensityInterface;
import neqsim.physicalproperties.methods.methodinterface.DiffusivityInterface;
import neqsim.physicalproperties.methods.methodinterface.ViscosityInterface;
import neqsim.physicalproperties.mixingrule.PhysicalPropertyMixingRuleInterface;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseAmmoniaEos;
import neqsim.thermo.phase.PhaseGERG2004Eos;
import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseLeachmanEos;
import neqsim.thermo.phase.PhaseSpanWagnerEos;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PhaseVegaEos;
import neqsim.thermo.phase.PhaseWaterIAPWS;

/**
 * Abstract PhysicalProperties class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public abstract class PhysicalProperties implements Cloneable, ThermodynamicConstantsInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PhysicalProperties.class);

  protected PhaseInterface phase;
  protected int binaryDiffusionCoefficientMethod;
  protected int multicomponentDiffusionMethod;
  private PhysicalPropertyMixingRuleInterface mixingRule = null;
  public ConductivityInterface conductivityCalc;
  public ViscosityInterface viscosityCalc;
  public DiffusivityInterface diffusivityCalc;
  public DensityInterface densityCalc;
  public double kinematicViscosity = 0;
  public double density = 0;
  public double viscosity = 0;
  public double conductivity = 0;
  private double[] waxViscosityParameter = {37.82, 83.96, 8.559e6};
  /** Temperature in K above which the CO2 conductivity polynomial deviates more than about 7 % from its reference. */
  private static final double CO2_CONDUCTIVITY_FIT_LIMIT = 320.0;
  /** Last requested viscosity model name if it is not known, otherwise null. */
  private String unknownViscosityModel;
  /** Last requested conductivity model name if it is not known, otherwise null. */
  private String unknownConductivityModel;

  /**
   * Constructor for PhysicalProperties.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public PhysicalProperties(PhaseInterface phase) {
    setPhase(phase);
  }

  /**
   * Constructor for PhysicalProperties.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param binaryDiffusionCoefficientMethod a int
   * @param multicomponentDiffusionMethod a int
   */
  public PhysicalProperties(PhaseInterface phase, int binaryDiffusionCoefficientMethod,
      int multicomponentDiffusionMethod) {
    this(phase);
    this.binaryDiffusionCoefficientMethod = binaryDiffusionCoefficientMethod;
    this.multicomponentDiffusionMethod = multicomponentDiffusionMethod;
  }

  /** {@inheritDoc} */
  @Override
  public PhysicalProperties clone() {
    PhysicalProperties properties = null;

    try {
      properties = (PhysicalProperties) super.clone();
    } catch (CloneNotSupportedException ex) {
      throw new AssertionError("Clone failed for PhysicalProperties", ex);
    }
    properties.densityCalc = densityCalc.clone();
    properties.diffusivityCalc = diffusivityCalc.clone();
    properties.viscosityCalc = viscosityCalc.clone();
    properties.conductivityCalc = conductivityCalc.clone();
    if (mixingRule != null) {
      properties.mixingRule = mixingRule.clone();
    }
    // Method clones initially retain their source family. Rebind every method now,
    // including those that a later partial property initialization does not visit.
    properties.setPhases();
    return properties;
  }

  /**
   * Getter for property <code>phase</code>.
   *
   * @return a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public PhaseInterface getPhase() {
    return phase;
  }

  /**
   * getMixingRule.
   *
   * @return a {@link neqsim.physicalproperties.mixingrule.PhysicalPropertyMixingRuleInterface} object
   */
  public PhysicalPropertyMixingRuleInterface getMixingRule() {
    return mixingRule;
  }

  /**
   * setMixingRule.
   *
   * @param mixingRule a {@link neqsim.physicalproperties.mixingrule.PhysicalPropertyMixingRuleInterface} object
   */
  public void setMixingRule(PhysicalPropertyMixingRuleInterface mixingRule) {
    this.mixingRule = mixingRule;
  }

  /**
   * setMixingRuleNull.
   */
  public void setMixingRuleNull() {
    setMixingRule(null);
  }

  /**
   * getViscosityModel.
   *
   * @return a {@link neqsim.physicalproperties.methods.methodinterface.ViscosityInterface} object
   */
  public ViscosityInterface getViscosityModel() {
    return viscosityCalc;
  }

  /**
   * setDensityModel.
   *
   * @param model a {@link java.lang.String} object
   */
  public void setDensityModel(String model) {
    if ("Peneloux volume shift".equals(model)) {
      densityCalc = new neqsim.physicalproperties.methods.liquidphysicalproperties.density.Density(this);
    } else if ("Costald".equals(model)) {
      densityCalc = new Costald(this);
    } else if ("Costald polar".equals(model)) {
      Costald costald = new Costald(this);
      costald.setUsePolarCorrection(true);
      densityCalc = costald;
    } else if ("Rackett".equals(model)) {
      densityCalc = new neqsim.physicalproperties.methods.liquidphysicalproperties.density.Rackett(this);
    }
  }

  /**
   * Selects the thermal conductivity method. Check {@link #getConductivityModelWarning()} after the flash when the
   * phase is unknown at selection time or logging is disabled. An unknown name selects PFCT and is reported there.
   *
   * @param model conductivity model name, case-sensitive
   */
  public void setConductivityModel(String model) {
    unknownConductivityModel = null;
    if ("PFCT".equals(model)) {
      conductivityCalc = new PFCTConductivityMethodMod86(this);
    } else if ("polynom".equals(model)) {
      conductivityCalc = new neqsim.physicalproperties.methods.liquidphysicalproperties.conductivity.Conductivity(this);
    } else if ("Chung".equals(model)) {
      conductivityCalc = new ChungConductivityMethod(this);
    } else if ("Chung-dense".equals(model)) {
      conductivityCalc = new ChungDenseConductivityMethod(this);
    } else if ("CO2Model".equals(model)) {
      conductivityCalc = new CO2ConductivityMethod(this);
    } else if ("friction theory".equals(model)) {
      conductivityCalc = new FrictionTheoryConductivityMethod(this);
    } else if ("Filippov".equals(model)) {
      conductivityCalc = new FilippovConductivityMethod(this);
    } else if ("WaterModel".equals(model)) {
      conductivityCalc = new WaterConductivityMethod(this);
    } else if ("H2Model".equals(model)) {
      conductivityCalc = new HydrogenConductivityMethod(this);
    } else {
      unknownConductivityModel = String.valueOf(model);
      conductivityCalc = new PFCTConductivityMethodMod86(this);
    }
    String warning = getConductivityModelWarning();
    if (!warning.isEmpty()) {
      logger.warn("{}", warning);
    }
  }

  /**
   * Reports an unknown model name, or a known limitation of the selected conductivity method for the current phase.
   * This check reads the phase label, temperature and composition without a flash or property calculation. An empty
   * result does not certify accuracy.
   *
   * @return warning for the selected model and phase, or an empty string when no warning applies
   */
  public String getConductivityModelWarning() {
    if (unknownConductivityModel != null) {
      return "Unknown thermal conductivity model '" + unknownConductivityModel + "'. PFCT is used instead.";
    }
    if (conductivityCalc instanceof CO2ConductivityMethod && phase != null
        && phase.getTemperature() > CO2_CONDUCTIVITY_FIT_LIMIT) {
      return "The CO2Model thermal conductivity is a fit for temperatures up to about " + CO2_CONDUCTIVITY_FIT_LIMIT
          + " K. It is 17 % low at 400 K and 200 bara, and has no meaning at 500 K. Use PFCT for hot CO2.";
    }
    if (phase == null || (phase.getType() != PhaseType.OIL && phase.getType() != PhaseType.LIQUID)) {
      return "";
    }
    String model;
    if (conductivityCalc instanceof ChungDenseConductivityMethod) {
      model = "Chung-dense";
    } else if (conductivityCalc instanceof FrictionTheoryConductivityMethod) {
      model = "friction theory";
    } else {
      return "";
    }

    // This is a NeqSim qualification warning, not a published phase cutoff. For SRK n-heptane at 300 K
    // and 10 bara the two models give 0.0392 and 0.7382 W/(m K). See the saturated-liquid comparison
    // in ThermalConductivityTest and docs/physical_properties/thermal_conductivity_models.md.
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      if (phase.getComponent(i).isHydrocarbon() && phase.getComponent(i).getx() > 0.0) {
        return model + " thermal conductivity is outside the validated range for liquid hydrocarbons in NeqSim. "
            + "Check independent liquid data before using this estimate for heat transfer.";
      }
    }
    return "";
  }

  /**
   * Selects the viscosity method. An unknown name keeps the current method. Check {@link #getViscosityModelWarning()}
   * after the flash, because logging can be disabled and the phase can be unknown at selection time.
   *
   * @param model case-sensitive model name; Letsou-Stiel requires an initialized pure liquid with 0.76 &lt;= T/Tc &lt;=
   * 0.98
   * @throws IllegalArgumentException if Letsou-Stiel is selected for an unsupported state
   */
  public void setViscosityModel(String model) {
    unknownViscosityModel = null;
    if ("Letsou-Stiel".equals(model)) {
      LetsouStielViscosity candidate = new LetsouStielViscosity(this);
      candidate.calcViscosity();
      viscosityCalc = candidate;
    } else if ("polynom".equals(model)) {
      viscosityCalc = new neqsim.physicalproperties.methods.liquidphysicalproperties.viscosity.Viscosity(this);
    } else if ("friction theory".equals(model)) {
      viscosityCalc = new FrictionTheoryViscosityMethod(this);
    } else if ("LBC".equals(model)) {
      viscosityCalc = new LBCViscosityMethod(this);
    } else if ("PFCT".equals(model) || "CSP".equals(model)) {
      viscosityCalc = new PFCTViscosityMethodMod86(this);
    } else if ("PFCT-Heavy-Oil".equals(model)) {
      viscosityCalc = new PFCTViscosityMethodHeavyOil(this);
    } else if ("KTA".equals(model)) {
      viscosityCalc = new KTAViscosityMethod(this);
    } else if ("KTA_mod".equals(model)) {
      viscosityCalc = new KTAViscosityMethodMod(this);
    } else if ("Muzny".equals(model)) {
      viscosityCalc = new MuznyViscosityMethod(this);
    } else if ("Muzny_mod".equals(model)) {
      viscosityCalc = new MuznyModViscosityMethod(this);
    } else if ("MethaneModel".equals(model)) {
      viscosityCalc = new MethaneViscosityMethod(this);
    } else if ("CO2Model".equals(model)) {
      viscosityCalc = new CO2ViscosityMethod(this);
    } else if ("Salt Water".equals(model)) {
      viscosityCalc = new neqsim.physicalproperties.methods.liquidphysicalproperties.viscosity.Water(this);
    } else {
      unknownViscosityModel = String.valueOf(model);
    }
    String warning = getViscosityModelWarning();
    if (!warning.isEmpty()) {
      logger.warn("{}", warning);
    }
  }

  /**
   * Reports an unknown model name, or a known mismatch between the selected viscosity method and the current phase.
   * This check reads the phase without a flash or property calculation. An empty result does not certify accuracy.
   *
   * @return warning for the selected model and phase, or an empty string when no warning applies
   */
  public String getViscosityModelWarning() {
    if (unknownViscosityModel != null) {
      return "Unknown viscosity model '" + unknownViscosityModel + "'. The model was not changed; "
          + viscosityCalc.getClass().getSimpleName() + " is still used.";
    }
    if (phase == null) {
      return "";
    }
    if (viscosityCalc instanceof FrictionTheoryViscosityMethod frictionTheory) {
      String warning = frictionTheory.getApplicabilityWarning();
      if (!warning.isEmpty()) {
        return warning;
      }
    }
    if (viscosityCalc instanceof FrictionTheoryViscosityMethod && isMultiparameterEos(phase)) {
      // The method scales on the repulsive and attractive pressure of a cubic equation. For CO2 at 10 C with
      // GERG-2008 it is 43 % low at 80 bara and 59 % low at 200 bara, but only 4 % off with SRK.
      return "The friction theory viscosity is fitted to the repulsive and attractive pressure of cubic equations of "
          + "state and can be more than 50 % low for a dense phase with " + phase.getClass().getSimpleName()
          + ". Use a density-based model or a cubic equation of state.";
    }
    if (viscosityCalc instanceof CO2ViscosityMethod && !isPureCarbonDioxide(phase)) {
      return "The CO2Model viscosity supports pure CO2 only and is not calculated for this phase.";
    }
    return "";
  }

  /**
   * Tells whether a phase uses a multiparameter Helmholtz equation, which has no repulsive and attractive cubic terms.
   *
   * @param phase phase to check
   * @return true for the GERG, EOS-CG and single-fluid reference equations
   */
  private static boolean isMultiparameterEos(PhaseInterface phase) {
    // EOS-CG is a subclass of the GERG-2008 phase.
    return phase instanceof PhaseGERG2008Eos || phase instanceof PhaseGERG2004Eos || phase instanceof PhaseSpanWagnerEos
        || phase instanceof PhaseLeachmanEos || phase instanceof PhaseVegaEos || phase instanceof PhaseAmmoniaEos
        || phase instanceof PhaseWaterIAPWS;
  }

  /**
   * Tells whether CO2 is the only component of a phase.
   *
   * @param phase phase to check
   * @return true for pure CO2
   */
  private static boolean isPureCarbonDioxide(PhaseInterface phase) {
    return phase.getNumberOfComponents() == 1 && "CO2".equalsIgnoreCase(phase.getComponent(0).getName());
  }

  /**
   * Set LBC dense-fluid contribution coefficients for tuning the viscosity correlation.
   *
   * @param parameters array of five LBC dense contribution parameters
   */
  public void setLbcParameters(double[] parameters) {
    if (viscosityCalc instanceof LBCViscosityMethod) {
      ((LBCViscosityMethod) viscosityCalc).setDenseContributionParameters(parameters);
    } else {
      throw new IllegalStateException("Current viscosity model is not LBC");
    }
  }

  /**
   * Set an individual LBC dense-fluid contribution parameter.
   *
   * @param index parameter index (0-4)
   * @param value parameter value
   */
  public void setLbcParameter(int index, double value) {
    if (viscosityCalc instanceof LBCViscosityMethod) {
      ((LBCViscosityMethod) viscosityCalc).setDenseContributionParameter(index, value);
    } else {
      throw new IllegalStateException("Current viscosity model is not LBC");
    }
  }

  /**
   * Get LBC dense-fluid contribution coefficients from the viscosity correlation.
   *
   * @return array of five LBC dense contribution parameters, or null if not using LBC model
   */
  public double[] getLbcParameters() {
    if (viscosityCalc instanceof LBCViscosityMethod) {
      return ((LBCViscosityMethod) viscosityCalc).getDenseContributionParameters();
    }
    return null;
  }

  /**
   * Check if the current viscosity model is LBC.
   *
   * @return true if using LBC viscosity model
   */
  public boolean isLBCViscosityModel() {
    return viscosityCalc instanceof LBCViscosityMethod;
  }

  /**
   * Check if the current viscosity model is PFCT (Pedersen corresponding states).
   *
   * @return true if using PFCT viscosity model
   */
  public boolean isPFCTViscosityModel() {
    return viscosityCalc instanceof PFCTViscosityMethod || viscosityCalc instanceof PFCTViscosityMethodMod86
        || viscosityCalc instanceof PFCTViscosityMethodHeavyOil;
  }

  /**
   * Set CSP viscosity correction factors for the active PFCT/Pedersen viscosity model.
   *
   * @param correctionFactors array of four correction factors for temperature, pressure, molar mass and alpha terms
   * @throws IllegalStateException if the current viscosity model is not PFCT/CSP
   * @throws IllegalArgumentException if the array does not contain four finite values
   */
  public void setCspViscosityCorrectionFactors(double[] correctionFactors) {
    if (viscosityCalc instanceof PFCTViscosityMethod) {
      ((PFCTViscosityMethod) viscosityCalc).setCspViscosityCorrectionFactors(correctionFactors);
    } else if (viscosityCalc instanceof PFCTViscosityMethodMod86) {
      ((PFCTViscosityMethodMod86) viscosityCalc).setCspViscosityCorrectionFactors(correctionFactors);
    } else if (viscosityCalc instanceof PFCTViscosityMethodHeavyOil) {
      ((PFCTViscosityMethodHeavyOil) viscosityCalc).setCspViscosityCorrectionFactors(correctionFactors);
    } else {
      throw new IllegalStateException("Current viscosity model is not PFCT/CSP");
    }
  }

  /**
   * Set CSP viscosity parameters for the active PFCT/Pedersen viscosity model.
   *
   * @param parameters array of four CSP viscosity parameters
   * @throws IllegalStateException if the current viscosity model is not PFCT/CSP
   * @throws IllegalArgumentException if the array does not contain four finite values
   */
  public void setCspViscosityParameters(double[] parameters) {
    setCspViscosityCorrectionFactors(parameters);
  }

  /**
   * Set one CSP viscosity correction factor for the active PFCT/Pedersen viscosity model.
   *
   * @param index correction factor index, from 0 to 3
   * @param value finite correction factor value
   * @throws IllegalStateException if the current viscosity model is not PFCT/CSP
   * @throws IllegalArgumentException if the index is outside 0 to 3 or the value is not finite
   */
  public void setCspViscosityCorrectionFactor(int index, double value) {
    if (viscosityCalc instanceof PFCTViscosityMethod) {
      ((PFCTViscosityMethod) viscosityCalc).setCspViscosityCorrectionFactor(index, value);
    } else if (viscosityCalc instanceof PFCTViscosityMethodMod86) {
      ((PFCTViscosityMethodMod86) viscosityCalc).setCspViscosityCorrectionFactor(index, value);
    } else if (viscosityCalc instanceof PFCTViscosityMethodHeavyOil) {
      ((PFCTViscosityMethodHeavyOil) viscosityCalc).setCspViscosityCorrectionFactor(index, value);
    } else {
      throw new IllegalStateException("Current viscosity model is not PFCT/CSP");
    }
  }

  /**
   * Set one CSP viscosity parameter for the active PFCT/Pedersen viscosity model.
   *
   * @param index parameter index, from 0 to 3
   * @param value finite parameter value
   * @throws IllegalStateException if the current viscosity model is not PFCT/CSP
   * @throws IllegalArgumentException if the index is outside 0 to 3 or the value is not finite
   */
  public void setCspViscosityParameter(int index, double value) {
    setCspViscosityCorrectionFactor(index, value);
  }

  /**
   * Get CSP viscosity correction factors from the active PFCT/Pedersen viscosity model.
   *
   * @return array of four correction factors, or null if the current model is not PFCT/CSP
   */
  public double[] getCspViscosityCorrectionFactors() {
    if (viscosityCalc instanceof PFCTViscosityMethod) {
      return ((PFCTViscosityMethod) viscosityCalc).getCspViscosityCorrectionFactors();
    } else if (viscosityCalc instanceof PFCTViscosityMethodMod86) {
      return ((PFCTViscosityMethodMod86) viscosityCalc).getCspViscosityCorrectionFactors();
    } else if (viscosityCalc instanceof PFCTViscosityMethodHeavyOil) {
      return ((PFCTViscosityMethodHeavyOil) viscosityCalc).getCspViscosityCorrectionFactors();
    }
    return null;
  }

  /**
   * Get CSP viscosity parameters from the active PFCT/Pedersen viscosity model.
   *
   * @return array of four CSP viscosity parameters, or null if the current model is not PFCT/CSP
   */
  public double[] getCspViscosityParameters() {
    return getCspViscosityCorrectionFactors();
  }

  /**
   * setDiffusionCoefficientModel.
   *
   * @param model a {@link java.lang.String} object
   */
  public void setDiffusionCoefficientModel(String model) {
    if ("CSP".equals(model)) {
      diffusivityCalc = new CorrespondingStatesDiffusivity(this);
    } else if ("Chapman-Enskog".equals(model)) {
      neqsim.physicalproperties.methods.gasphysicalproperties.diffusivity.Diffusivity ceModel = new neqsim.physicalproperties.methods.gasphysicalproperties.diffusivity.Diffusivity(
          this);
      ceModel.setUseDiffusionLJOverride(true);
      diffusivityCalc = ceModel;
    } else if ("Wilke Lee".equals(model)) {
      WilkeLeeDiffusivity wlModel = new WilkeLeeDiffusivity(this);
      wlModel.setUseDiffusionLJOverride(true);
      diffusivityCalc = wlModel;
    } else if ("Siddiqi Lucas".equals(model)) {
      SiddiqiLucasMethod slModel = new SiddiqiLucasMethod(this);
      slModel.setAutoSelectCorrelation(true);
      diffusivityCalc = slModel;
    } else if ("Alkanol amine".equals(model)) {
      diffusivityCalc = new AmineDiffusivity(this);
    } else if ("Fuller-Schettler-Giddings".equals(model)) {
      diffusivityCalc = new FullerSchettlerGiddingsDiffusivity(this);
    } else if ("Wilke-Chang".equals(model)) {
      diffusivityCalc = new WilkeChangDiffusivity(this);
    } else if ("Tyn-Calus".equals(model)) {
      diffusivityCalc = new TynCalusDiffusivity(this);
    } else if ("Hayduk-Minhas".equals(model)) {
      diffusivityCalc = new HaydukMinhasDiffusivity(this);
    } else if ("High Pressure".equals(model)) {
      diffusivityCalc = new HighPressureDiffusivity(this);
    }
  }

  /**
   * getConductivityModel.
   *
   * @return a {@link neqsim.physicalproperties.methods.methodinterface.ConductivityInterface} object
   */
  public ConductivityInterface getConductivityModel() {
    return conductivityCalc;
  }

  /**
   * setBinaryDiffusionCoefficientMethod.
   *
   * @param i a int
   */
  public void setBinaryDiffusionCoefficientMethod(int i) {
    binaryDiffusionCoefficientMethod = i;
  }

  /**
   * setMulticomponentDiffusionMethod.
   *
   * @param i a int
   */
  public void setMulticomponentDiffusionMethod(int i) {
    multicomponentDiffusionMethod = i;
  }

  /**
   * Calculate kinematic viscosity using the initialized dynamic viscosity and physical-property density.
   *
   * @return kinematic viscosity in m2/s
   */
  public double calcKinematicViscosity() {
    kinematicViscosity = viscosity / getDensity();
    return kinematicViscosity;
  }

  /**
   * Set phase information for all physical property calc methods, i.e., subclasses of physicalpropertymethods using
   * setPhase(this). NB! Safe even if calc methods are null, e.g., from constructors.
   */
  public void setPhases() {
    // Check for null to make it safe to call this function from subclass constructors.
    if (conductivityCalc != null) {
      conductivityCalc.setPhase(this);
    }
    if (densityCalc != null) {
      densityCalc.setPhase(this);
    }
    if (viscosityCalc != null) {
      viscosityCalc.setPhase(this);
    }
    if (diffusivityCalc != null) {
      diffusivityCalc.setPhase(this);
    }
  }

  /**
   * Setter for property <code>phase</code>. Will also set the phase for all physicalpropertymethods using setPhases.
   * Safe to call from constructor.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public void setPhase(PhaseInterface phase) {
    this.phase = phase;
    this.setPhases();
  }

  /**
   * Initialize / calculate all physical properties of phase.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public void init(PhaseInterface phase) {
    this.setPhase(phase);
    try {
      density = densityCalc.calcDensity();
      viscosity = viscosityCalc.calcViscosity();
      warnIfNegativeViscosity(viscosity);
      kinematicViscosity = this.calcKinematicViscosity();
      diffusivityCalc.calcDiffusionCoefficients(binaryDiffusionCoefficientMethod, multicomponentDiffusionMethod);
      // diffusivityCalc.calcEffectiveDiffusionCoefficients();
      conductivity = conductivityCalc.calcConductivity();
      warnIfNegativeConductivity(conductivity);
    } catch (Exception ex) {
      // Log the error but do not retry to avoid infinite recursion.
      // Previous code called phase.resetPhysicalProperties() and phase.initPhysicalProperties()
      // which caused stack overflow when the exception kept occurring.
      logger.debug("Physical property calculation failed: " + ex.getMessage());
    }
  }

  /**
   * Initialize / calculate a specific physical property of phase.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param ppt PhysicalPropertyType enum object.
   */
  public void init(PhaseInterface phase, PhysicalPropertyType ppt) {
    switch (ppt) {
    case MASS_DENSITY:
      densityCalc.setPhase(this);
      density = densityCalc.calcDensity();
      break;
    case DYNAMIC_VISCOSITY:
      viscosityCalc.setPhase(this);
      viscosity = viscosityCalc.calcViscosity();
      warnIfNegativeViscosity(viscosity);
      break;
    case THERMAL_CONDUCTIVITY:
      conductivityCalc.setPhase(this);
      conductivity = conductivityCalc.calcConductivity();
      warnIfNegativeConductivity(conductivity);
      break;
    // case DIFFUSIVITY:
    // diffusivityCalc.setPhase(this);
    // diffusivity = diffusivityCalc.calcDiffusionCoefficients();
    default:
      init(phase);
      break;
    }
  }

  /**
   * Initialize / calculate a specific physical property of phase.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param name Name of physical property.
   */
  public void init(PhaseInterface phase, String name) {
    init(phase, PhysicalPropertyType.byName(name));
  }

  /**
   * getViscosityOfWaxyOil.
   *
   * @param waxVolumeFraction a double
   * @param shareRate a double
   * @return a double
   */
  public double getViscosityOfWaxyOil(double waxVolumeFraction, double shareRate) {
    return viscosity * (Math.exp(waxViscosityParameter[0] * waxVolumeFraction)
        + waxViscosityParameter[1] * waxVolumeFraction / Math.sqrt(shareRate)
        + waxViscosityParameter[2] * Math.pow(waxVolumeFraction, 4.0) / shareRate);
  }

  /**
   * getViscosity.
   *
   * @return a double
   */
  public double getViscosity() {
    if (viscosity < 0) {
      return 1e-5;
    }
    return viscosity;
  }

  /**
   * getPureComponentViscosity.
   *
   * @param i a int
   * @return a double
   */
  public double getPureComponentViscosity(int i) {
    return viscosityCalc.getPureComponentViscosity(i);
  }

  /**
   * Logs a warning when the viscosity model gives a negative value, which {@link #getViscosity()} replaces.
   *
   * @param value calculated viscosity in Pa*s
   */
  private void warnIfNegativeViscosity(double value) {
    if (value < 0.0) {
      logger.warn("{} gives a negative viscosity at {} K and {} bara; 1e-5 Pa*s is used",
          viscosityCalc.getClass().getSimpleName(), getPhase().getTemperature(), getPhase().getPressure());
    }
  }

  /**
   * Logs a warning when the conductivity model gives a negative value, which {@link #getConductivity()} replaces.
   *
   * @param value calculated conductivity in W/(m*K)
   */
  private void warnIfNegativeConductivity(double value) {
    if (value < 0.0) {
      logger.warn("{} gives a negative thermal conductivity at {} K and {} bara; 1e-5 W/(m*K) is used",
          conductivityCalc.getClass().getSimpleName(), getPhase().getTemperature(), getPhase().getPressure());
    }
  }

  /**
   * getConductivity.
   *
   * @return a double
   */
  public double getConductivity() {
    if (conductivity < 0) {
      return 1e-5;
    }
    return conductivity;
  }

  /**
   * calcDensity.
   *
   * @return a double
   */
  public double calcDensity() {
    return densityCalc.calcDensity();
  }

  /**
   * getDensity.
   *
   * @return a double
   */
  public double getDensity() {
    return density;
  }

  /**
   * getKinematicViscosity.
   *
   * @return a double
   */
  public double getKinematicViscosity() {
    if (kinematicViscosity < 0) {
      return 1e-5;
    }
    return kinematicViscosity;
  }

  /**
   * getDiffusionCoefficient.
   *
   * @param i a int
   * @param j a int
   * @return a double
   */
  public double getDiffusionCoefficient(int i, int j) {
    return diffusivityCalc.getMaxwellStefanBinaryDiffusionCoefficient(i, j);
  }

  /**
   * getDiffusionCoefficient.
   *
   * @param comp1 a {@link java.lang.String} object
   * @param comp2 a {@link java.lang.String} object
   * @return a double
   */
  public double getDiffusionCoefficient(String comp1, String comp2) {
    return diffusivityCalc.getMaxwellStefanBinaryDiffusionCoefficient(phase.getComponent(comp1).getComponentNumber(),
        phase.getComponent(comp2).getComponentNumber());
  }

  /**
   * Get the model-specific pair Fick diffusivity. Liquid models using Vignes pair mixing apply the reduced
   * thermodynamic factor for exchanging i with j at fixed other mole fractions. Initialize composition derivatives
   * (system init level 3) and physical properties at the current phase state before calling.
   *
   * @param i transported species
   * @param j displaced species
   * @return pair coefficient in m2/s
   */
  public double getFickDiffusionCoefficient(int i, int j) {
    return diffusivityCalc.getFickBinaryDiffusionCoefficient(i, j);
  }

  /**
   * calcEffectiveDiffusionCoefficients.
   */
  public void calcEffectiveDiffusionCoefficients() {
    this.init(phase);
    diffusivityCalc.calcEffectiveDiffusionCoefficients();
  }

  /**
   * getEffectiveDiffusionCoefficient.
   *
   * @param i a int
   * @return a double
   */
  public double getEffectiveDiffusionCoefficient(int i) {
    return diffusivityCalc.getEffectiveDiffusionCoefficient(i);
  }

  /**
   * getEffectiveDiffusionCoefficient.
   *
   * @param compName a {@link java.lang.String} object
   * @return a double
   */
  public double getEffectiveDiffusionCoefficient(String compName) {
    return diffusivityCalc.getEffectiveDiffusionCoefficient(phase.getComponent(compName).getComponentNumber());
  }

  /**
   * getEffectiveSchmidtNumber.
   *
   * @param i a int
   * @return a double
   */
  public double getEffectiveSchmidtNumber(int i) {
    return getKinematicViscosity() / diffusivityCalc.getEffectiveDiffusionCoefficient(i);
  }

  /**
   * Getter for the field <code>waxViscosityParameter</code>.
   *
   * @return the waxViscosityParameter
   */
  public double[] getWaxViscosityParameter() {
    return waxViscosityParameter;
  }

  /**
   * Setter for the field <code>waxViscosityParameter</code>.
   *
   * @param waxViscosityParameter the waxViscosityParameter to set
   */
  public void setWaxViscosityParameter(double[] waxViscosityParameter) {
    this.waxViscosityParameter = waxViscosityParameter;
  }

  /**
   * Setter for the field <code>waxViscosityParameter</code>.
   *
   * @param paramNumber a int
   * @param waxViscosityParameter a double
   */
  public void setWaxViscosityParameter(int paramNumber, double waxViscosityParameter) {
    this.waxViscosityParameter[paramNumber] = waxViscosityParameter;
  }
}
