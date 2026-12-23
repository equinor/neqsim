package neqsim.process.chemistry.corrosion;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import neqsim.process.chemistry.util.StandardsRegistry;
import neqsim.process.corrosion.NorsokM506CorrosionRate;
import neqsim.process.corrosion.NorsokM506Rev2;

/**
 * CO2 corrosion screening model that combines a baseline rate, a CO2 diffusion limit and a Langmuir adsorption inhibitor
 * isotherm.
 *
 * <p>
 * Three serial resistances control the observed corrosion rate of carbon steel under sweet (CO2) service:
 *
 * <ol>
 * <li><b>Baseline rate</b> — the bare-steel correlation of NORSOK M-506 Rev. 2, section 5.2, when the pH is supplied.
 * Inputs outside its range are set to the nearest range limit. Without a pH, the legacy NeqSim de Waard-Milliams
 * screening rate is used. {@link #getRateModel()} names the correlation and {@link #getWarnings()} reports both
 * cases.</li>
 * <li><b>Boundary-layer mass transfer</b> — described by the Berger-Hau correlation for Sherwood number in turbulent
 * pipe flow, {@code Sh = 0.0165 * Re^0.86 * Sc^0.33}, giving a mass-transfer coefficient {@code k_m = Sh * D_CO2 / d}.
 * The CO2 flux to the wall {@code k_m * c_CO2} [mol/(m2 s)] is converted to wall loss with one mole of iron per mole of
 * CO2 (Fe + CO2 + H2O = FeCO3 + H2) and the molar mass and density of iron.</li>
 * <li><b>Inhibitor surface coverage</b> — governed by a Langmuir adsorption isotherm (see
 * {@link LangmuirInhibitorIsotherm}).</li>
 * </ol>
 *
 * <p>
 * The mixed-control rate before inhibition is
 *
 * <pre>
 * 1 / CR_mixed = 1 / CR_kinetic + 1 / CR_MT
 * </pre>
 *
 * <p>
 * and after inhibitor coverage theta:
 *
 * <pre>
 * CR_inhibited = CR_mixed * (1 - theta_max * theta)
 * </pre>
 *
 * <p>
 * NORSOK M-506 is fitted to flow-loop data, so its shear-stress term already contains the normal effect of flow and of
 * slow CO2 hydration. The diffusion limit is therefore only an upper bound that matters at low flow. A separate
 * hydration limit is not added, because it would count the same resistance twice.
 * </p>
 *
 * <p>
 * Standards: NORSOK M-506 Rev. 2 (2005) when that correlation is used, NACE SP0775 (corrosion coupon practice).
 *
 * @author ESOL
 * @version 1.1
 */
public class MechanisticCorrosionModel implements Serializable {

  private static final long serialVersionUID = 1001L;

  /** Rate model name when the baseline is the bare-steel correlation of NORSOK M-506 Rev. 2. */
  public static final String NORSOK_REV2_RATE_MODEL = "NORSOK M-506 Rev. 2 section 5.2";

  // Diffusion coefficient of CO2 in water at 25 C (m2/s)
  private static final double D_CO2_REF = 1.96e-9;
  // Molar mass of iron (kg/mol)
  private static final double IRON_MOLAR_MASS_KG_MOL = 55.845e-3;
  // Density of iron (kg/m3)
  private static final double IRON_DENSITY_KG_M3 = 7874.0;
  // Seconds in a year of 365.25 days
  private static final double SECONDS_PER_YEAR = 365.25 * 24.0 * 3600.0;
  // Wall loss for an iron flux of 1 mol/(m2 s): molar volume of iron times time, about 223 800 mm/yr. The value 11.6
  // mm/yr often seen in corrosion texts belongs to a current density of 1 mA/cm2 and must not be used for a molar flux.
  private static final double MM_YR_PER_MOL_M2_S = IRON_MOLAR_MASS_KG_MOL / IRON_DENSITY_KG_M3 * SECONDS_PER_YEAR
      * 1000.0;
  // Henry's constant for CO2 in water (bar*L/mol) at 25 C
  private static final double H_CO2_REF = 29.4;

  // Inputs
  private double temperatureC = 25.0;
  private double totalPressureBara = 1.0;
  private double co2MoleFraction = 0.0;
  private double h2sMoleFraction = 0.0;
  private double pH = -1.0; // -1 = use the equilibrium pH of the legacy screening model
  private double bicarbMgL = 0.0;
  private double ionicStrengthMolL = 0.0;
  private double velocityMs = 1.0;
  private double pipeDiameterM = 0.1;
  private double liquidDensityKgM3 = 1000.0;
  private double liquidViscosityPas = 1e-3;
  private double inhibitorDoseMgL = 0.0;
  private LangmuirInhibitorIsotherm inhibitor = new LangmuirInhibitorIsotherm();

  // Outputs
  private double kineticRateMmYr = 0.0;
  private double massTransferLimitedRateMmYr = 0.0;
  private double mixedControlRateMmYr = 0.0;
  private double inhibitedRateMmYr = 0.0;
  private double sherwoodNumber = 0.0;
  private double reynoldsNumber = 0.0;
  private double schmidtNumber = 0.0;
  private double inhibitorCoverage = 0.0;
  private double inhibitorEfficiency = 0.0;
  private double wallShearStressPa = 0.0;
  private String rateModel = null;
  private List<String> warnings = new ArrayList<String>();
  private boolean evaluated = false;

  /**
   * Default constructor.
   */
  public MechanisticCorrosionModel() {
  }

  // ─── Setters ────────────────────────────────────────────

  /**
   * Sets temperature in Celsius.
   *
   * @param tC temperature [C]
   * @return this for chaining
   */
  public MechanisticCorrosionModel setTemperatureCelsius(double tC) {
    this.temperatureC = tC;
    return this;
  }

  /**
   * Sets total system pressure in bara.
   *
   * @param p pressure [bara]
   * @return this for chaining
   */
  public MechanisticCorrosionModel setTotalPressureBara(double p) {
    this.totalPressureBara = p;
    return this;
  }

  /**
   * Sets CO2 and H2S mole fractions in the gas phase.
   *
   * @param co2 CO2 mole fraction
   * @param h2s H2S mole fraction
   * @return this for chaining
   */
  public MechanisticCorrosionModel setGasComposition(double co2, double h2s) {
    this.co2MoleFraction = co2;
    this.h2sMoleFraction = h2s;
    return this;
  }

  /**
   * Sets aqueous-phase chemistry.
   *
   * @param pH pH value (use -1 to compute equilibrium pH from CO2)
   * @param bicarbMgL bicarbonate concentration [mg/L]
   * @param ionicStrength ionic strength [mol/L]
   * @return this for chaining
   */
  public MechanisticCorrosionModel setWaterChemistry(double pH, double bicarbMgL, double ionicStrength) {
    this.pH = pH;
    this.bicarbMgL = bicarbMgL;
    this.ionicStrengthMolL = ionicStrength;
    return this;
  }

  /**
   * Sets pipe and flow geometry.
   *
   * @param velocityMs flow velocity [m/s]
   * @param diameterM pipe ID [m]
   * @param densityKgM3 liquid density [kg/m3]
   * @param viscosityPas dynamic viscosity [Pa.s]
   * @return this for chaining
   */
  public MechanisticCorrosionModel setFlow(double velocityMs, double diameterM, double densityKgM3,
      double viscosityPas) {
    this.velocityMs = velocityMs;
    this.pipeDiameterM = diameterM;
    this.liquidDensityKgM3 = densityKgM3;
    this.liquidViscosityPas = viscosityPas;
    return this;
  }

  /**
   * Sets the inhibitor model and dose.
   *
   * @param inhibitor Langmuir isotherm (use {@code null} to keep default imidazoline)
   * @param doseMgL inhibitor dose [mg/L]
   * @return this for chaining
   */
  public MechanisticCorrosionModel setInhibitor(LangmuirInhibitorIsotherm inhibitor, double doseMgL) {
    if (inhibitor != null) {
      this.inhibitor = inhibitor;
    }
    this.inhibitorDoseMgL = doseMgL;
    return this;
  }

  // ─── Calculation ────────────────────────────────────────

  /**
   * Runs the full calculation: baseline rate, mass-transfer-limited rate, mixed control and Langmuir inhibition.
   *
   * @return this for chaining
   * @throws IllegalArgumentException if an input is not finite or not physical
   */
  public MechanisticCorrosionModel evaluate() {
    evaluated = false;
    validateInputs();

    // 1. Baseline rate
    kineticRateMmYr = calculateBaselineRate();

    // 2. Mass-transfer limit (Nesic / Berger-Hau)
    double tK = temperatureC + 273.15;
    double dCo2 = D_CO2_REF * Math.pow(tK / 298.15, 1.5);
    reynoldsNumber = liquidDensityKgM3 * velocityMs * pipeDiameterM / liquidViscosityPas;
    schmidtNumber = liquidViscosityPas / (liquidDensityKgM3 * dCo2);
    if (reynoldsNumber > 4000.0) {
      sherwoodNumber = 0.0165 * Math.pow(reynoldsNumber, 0.86) * Math.pow(schmidtNumber, 0.33);
    } else {
      // Laminar fully developed Sh = 3.66
      sherwoodNumber = 3.66;
    }
    double kM = sherwoodNumber * dCo2 / pipeDiameterM; // m/s
    double pco2 = co2MoleFraction * totalPressureBara;
    double cco2BulkMolL = pco2 / H_CO2_REF; // simple Henry
    double co2FluxMolM2S = kM * cco2BulkMolL * 1000.0; // 1000 L/m3 gives mol/(m2 s)
    massTransferLimitedRateMmYr = co2FluxMolM2S * MM_YR_PER_MOL_M2_S;

    // 3. Mixed control (serial resistances)
    if (kineticRateMmYr <= 0.0) {
      mixedControlRateMmYr = 0.0;
    } else if (massTransferLimitedRateMmYr <= 0.0) {
      mixedControlRateMmYr = kineticRateMmYr;
    } else {
      mixedControlRateMmYr = 1.0 / (1.0 / kineticRateMmYr + 1.0 / massTransferLimitedRateMmYr);
    }

    // 4. Langmuir inhibition
    inhibitorCoverage = inhibitor.getCoverage(inhibitorDoseMgL, temperatureC);
    inhibitorEfficiency = inhibitor.getEfficiency(inhibitorDoseMgL, temperatureC);
    inhibitedRateMmYr = mixedControlRateMmYr * (1.0 - inhibitorEfficiency);

    evaluated = true;
    return this;
  }

  /**
   * Calculates the baseline rate and records which correlation was used.
   *
   * @return baseline rate before mass-transfer limitation and inhibition [mm/yr]
   */
  private double calculateBaselineRate() {
    warnings = new ArrayList<String>();
    NorsokM506CorrosionRate screeningModel = createScreeningModel();
    wallShearStressPa = screeningModel.calculateWallShearStress();
    if (pH > 0.0) {
      return calculateNorsokRev2Rate();
    }
    rateModel = NorsokM506CorrosionRate.LEGACY_RATE_MODEL;
    if (co2MoleFraction == 0.0) {
      return 0.0;
    }
    warnings.add("No in-situ pH was supplied, so NORSOK M-506 Rev. 2 was not used. The baseline is the legacy screening "
        + "rate (" + rateModel + "), which can differ from NORSOK M-506 by an order of magnitude.");
    screeningModel.calculate();
    return screeningModel.getCorrectedCorrosionRate();
  }

  /**
   * Evaluates NORSOK M-506 Rev. 2 with the supplied pH.
   *
   * <p>
   * The correlation depends on temperature, CO2 fugacity, in-situ pH and wall shear stress only. Bicarbonate acts through
   * the pH, so the rate does not change with bicarbonate when the pH is supplied. An input outside the range of the
   * correlation is replaced by the nearest range limit and reported in the warnings. This keeps the rate continuous at
   * the limits and avoids extrapolation of the fitted polynomials.
   * </p>
   *
   * @return bare-steel rate [mm/yr]
   */
  private double calculateNorsokRev2Rate() {
    rateModel = NORSOK_REV2_RATE_MODEL;
    if (co2MoleFraction == 0.0) {
      return 0.0; // no CO2, no CO2 corrosion
    }
    double temperature = limitToNorsokRange(temperatureC, 5.0, 150.0, "temperature [C]");
    double pressure = limitToNorsokRange(totalPressureBara, 1.0, 1000.0, "total pressure [bara]");
    double fugacity = limitToNorsokRange(NorsokM506Rev2.fugacityBar(temperature, pressure, co2MoleFraction), 0.1, 10.0,
        "CO2 fugacity [bar]");
    double inSituPH = limitToNorsokRange(pH, 3.5, 6.5, "in-situ pH");
    double shearStress = limitToNorsokRange(wallShearStressPa, 1.0, 150.0, "wall shear stress [Pa]");
    return NorsokM506Rev2.rateMmPerYear(temperature, fugacity, inSituPH, shearStress);
  }

  /**
   * Limits one input to the range of NORSOK M-506 Rev. 2 and adds a warning when the value is changed.
   *
   * @param value input value
   * @param minimum lower range limit
   * @param maximum upper range limit
   * @param name input name with unit
   * @return the value, or the nearest range limit
   */
  private double limitToNorsokRange(double value, double minimum, double maximum, String name) {
    double limited = Math.max(minimum, Math.min(maximum, value));
    if (limited != value) {
      warnings.add("Outside the NORSOK M-506 Rev. 2 range: " + name + " is " + value + ", and the rate was evaluated at "
          + limited + ". The actual rate can be higher or lower.");
    }
    return limited;
  }

  /**
   * Creates the legacy screening model with the inputs of this case. It gives the wall shear stress, and the rate when no
   * pH is supplied. Inhibition is left out here because it is applied later from the Langmuir isotherm.
   *
   * @return configured screening model
   */
  private NorsokM506CorrosionRate createScreeningModel() {
    NorsokM506CorrosionRate norsok = new NorsokM506CorrosionRate();
    norsok.setTemperatureCelsius(temperatureC);
    norsok.setTotalPressureBara(totalPressureBara);
    norsok.setCO2MoleFraction(co2MoleFraction);
    norsok.setH2SMoleFraction(h2sMoleFraction);
    norsok.setBicarbonateConcentrationMgL(bicarbMgL);
    norsok.setIonicStrengthMolL(ionicStrengthMolL);
    norsok.setFlowVelocityMs(velocityMs);
    norsok.setPipeDiameterM(pipeDiameterM);
    norsok.setLiquidDensityKgM3(liquidDensityKgM3);
    norsok.setLiquidViscosityPas(liquidViscosityPas);
    norsok.setInhibitorEfficiency(0.0);
    return norsok;
  }

  /**
   * Rejects inputs that would give a meaningless rate, such as NaN, a zero diameter or a mole fraction above one.
   *
   * @throws IllegalArgumentException if an input is not finite or not physical
   */
  private void validateInputs() {
    requireInput(temperatureC > -273.15, "temperature [C]", temperatureC);
    requireInput(totalPressureBara > 0.0, "total pressure [bara]", totalPressureBara);
    requireInput(co2MoleFraction >= 0.0 && co2MoleFraction <= 1.0, "CO2 mole fraction", co2MoleFraction);
    requireInput(h2sMoleFraction >= 0.0 && h2sMoleFraction <= 1.0, "H2S mole fraction", h2sMoleFraction);
    requireInput(pH <= 14.0, "pH", pH);
    requireInput(bicarbMgL >= 0.0, "bicarbonate [mg/L]", bicarbMgL);
    requireInput(ionicStrengthMolL >= 0.0, "ionic strength [mol/L]", ionicStrengthMolL);
    requireInput(velocityMs >= 0.0, "flow velocity [m/s]", velocityMs);
    requireInput(pipeDiameterM > 0.0, "pipe diameter [m]", pipeDiameterM);
    requireInput(liquidDensityKgM3 > 0.0, "liquid density [kg/m3]", liquidDensityKgM3);
    requireInput(liquidViscosityPas > 0.0, "liquid viscosity [Pa.s]", liquidViscosityPas);
    requireInput(inhibitorDoseMgL >= 0.0, "inhibitor dose [mg/L]", inhibitorDoseMgL);
  }

  /**
   * Checks one input. NaN fails every range comparison, so only infinity needs a separate test.
   *
   * @param inRange true if the value is inside its physical range
   * @param name input name with unit
   * @param value input value
   * @throws IllegalArgumentException if the value is out of range or infinite
   */
  private static void requireInput(boolean inRange, String name, double value) {
    if (!inRange || Double.isInfinite(value)) {
      throw new IllegalArgumentException("Invalid " + name + ": " + value);
    }
  }

  // ─── Getters ────────────────────────────────────────────

  /**
   * Returns the baseline rate before mass-transfer limitation and inhibition. {@link #getRateModel()} names the
   * correlation behind it.
   *
   * @return rate [mm/yr]
   */
  public double getKineticRateMmYr() {
    return kineticRateMmYr;
  }

  /**
   * Returns the name of the correlation behind the baseline rate.
   *
   * @return {@link #NORSOK_REV2_RATE_MODEL} or {@link NorsokM506CorrosionRate#LEGACY_RATE_MODEL}; null before
   * {@link #evaluate()}
   */
  public String getRateModel() {
    return rateModel;
  }

  /**
   * Returns the warnings of the last evaluation, for example an input outside the NORSOK M-506 Rev. 2 range.
   *
   * @return copy of the warnings, empty if there are none
   */
  public List<String> getWarnings() {
    return new ArrayList<String>(warnings);
  }

  /**
   * Returns the wall shear stress used by the baseline correlation.
   *
   * @return wall shear stress [Pa]
   */
  public double getWallShearStressPa() {
    return wallShearStressPa;
  }

  /**
   * Returns the mass-transfer-limited rate (Nesic / Berger-Hau).
   *
   * @return rate [mm/yr]
   */
  public double getMassTransferLimitedRateMmYr() {
    return massTransferLimitedRateMmYr;
  }

  /**
   * Returns the mixed-control rate before inhibition.
   *
   * @return rate [mm/yr]
   */
  public double getMixedControlRateMmYr() {
    return mixedControlRateMmYr;
  }

  /**
   * Returns the final inhibited rate.
   *
   * @return rate [mm/yr]
   */
  public double getInhibitedRateMmYr() {
    return inhibitedRateMmYr;
  }

  /**
   * Returns the Sherwood number from Berger-Hau (or 3.66 if laminar).
   *
   * @return Sherwood number
   */
  public double getSherwoodNumber() {
    return sherwoodNumber;
  }

  /**
   * Returns the Reynolds number.
   *
   * @return Reynolds number
   */
  public double getReynoldsNumber() {
    return reynoldsNumber;
  }

  /**
   * Returns the Schmidt number.
   *
   * @return Schmidt number
   */
  public double getSchmidtNumber() {
    return schmidtNumber;
  }

  /**
   * Returns the Langmuir surface coverage.
   *
   * @return theta in [0,1]
   */
  public double getInhibitorCoverage() {
    return inhibitorCoverage;
  }

  /**
   * Returns the inhibition efficiency theta_max * theta.
   *
   * @return efficiency in [0, thetaMax]
   */
  public double getInhibitorEfficiency() {
    return inhibitorEfficiency;
  }

  /**
   * Returns true once {@link #evaluate()} has been invoked.
   *
   * @return true if evaluated
   */
  public boolean isEvaluated() {
    return evaluated;
  }

  /**
   * Returns standards used by this model. NORSOK M-506 is listed only when its Rev. 2 correlation gave the
   * baseline rate and all inputs were inside its range.
   *
   * @return list of standard reference maps
   */
  public List<Map<String, Object>> getStandardsApplied() {
    if (NORSOK_REV2_RATE_MODEL.equals(rateModel) && warnings.isEmpty()) {
      return StandardsRegistry.toMapList(StandardsRegistry.NORSOK_M506, StandardsRegistry.NACE_SP0775);
    }
    return StandardsRegistry.toMapList(StandardsRegistry.NACE_SP0775);
  }

  /**
   * Returns a structured map representation.
   *
   * @return ordered map
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("temperatureC", temperatureC);
    map.put("totalPressureBara", totalPressureBara);
    map.put("co2MoleFraction", co2MoleFraction);
    map.put("velocityMs", velocityMs);
    map.put("pipeDiameterM", pipeDiameterM);
    map.put("inhibitorDoseMgL", inhibitorDoseMgL);
    map.put("reynoldsNumber", reynoldsNumber);
    map.put("schmidtNumber", schmidtNumber);
    map.put("sherwoodNumber", sherwoodNumber);
    map.put("wallShearStressPa", wallShearStressPa);
    map.put("rateModel", rateModel);
    map.put("kineticRateMmYr", kineticRateMmYr);
    map.put("massTransferLimitedRateMmYr", massTransferLimitedRateMmYr);
    map.put("mixedControlRateMmYr", mixedControlRateMmYr);
    map.put("inhibitorCoverage", inhibitorCoverage);
    map.put("inhibitorEfficiency", inhibitorEfficiency);
    map.put("inhibitedRateMmYr", inhibitedRateMmYr);
    map.put("warnings", getWarnings());
    map.put("standardsApplied", getStandardsApplied());
    return map;
  }

  /**
   * Returns a JSON representation.
   *
   * @return pretty-printed JSON string
   */
  public String toJson() {
    Gson gson = new GsonBuilder().setPrettyPrinting().serializeNulls().serializeSpecialFloatingPointValues().create();
    return gson.toJson(toMap());
  }
}
