package neqsim.process.chemistry.scale;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator;
import neqsim.process.chemistry.util.StandardsRegistry;

/**
 * Activity-coefficient-corrected scale prediction calculator that bridges electrolyte thermodynamics into the
 * saturation index calculation.
 *
 * <p>
 * Computes ionic strength rigorously from the brine composition, {@code I = 0.5 * sum(c_i * z_i^2)} in mol/kgw, then
 * applies the Davies extension of Debye-Hueckel theory to obtain activity coefficients for each ion:
 *
 * <pre>
 * log10(gamma_i) = -A * z_i ^ 2 * (sqrt(I) / (1 + sqrt(I)) - 0.3 * I)
 * </pre>
 *
 * <p>
 * where {@code A} is the Debye-Hueckel constant for water at the operating temperature (computed from the
 * Helgeson-Kirkham-Flowers correlation, A = 0.5092 + 8.5e-4*(T-298.15) for 0..100 C). The activity-corrected saturation
 * index for a 1:1 mineral {@code MX(s) <-> M^z+(aq) + X^-z(aq)} is then
 *
 * <pre>
 * SI_activity = log10((gamma_M * c_M) * (gamma_X * c_X) / Ksp(T))
 * </pre>
 *
 * <p>
 * Solubility products and ion pairs are those of {@link ScalePredictionCalculator}. The Davies equation is used up to
 * an ionic strength of 0.3 mol/kg, and the Pitzer model of that class from 0.5 mol/kg. {@link #getActivityModel()}
 * tells which one was used.
 *
 * <p>
 * Standards informational: NACE TM0374 (CaSO4 stability), NORSOK M-001 (mineral scale), Plummer &amp; Busenberg (1982)
 * "The solubilities of calcite, aragonite and vaterite in CO2-H2O".
 *
 * @author ESOL
 * @version 1.0
 */
public class ElectrolyteScaleCalculator implements Serializable {

  private static final long serialVersionUID = 1000L;

  // ─── Inputs ─────────────────────────────────────────────
  private double temperatureC = 25.0;
  private double pressureBara = 1.0;
  private double calciumMgL = 0.0;
  private double bariumMgL = 0.0;
  private double strontiumMgL = 0.0;
  private double magnesiumMgL = 0.0;
  private double sodiumMgL = 0.0;
  private double potassiumMgL = 0.0;
  private double ironMgL = 0.0;
  private double chlorideMgL = 0.0;
  private double sulphateMgL = 0.0;
  private double bicarbonateMgL = 0.0;
  private double carbonateMgL = 0.0;
  private double pH = 7.0;
  private double co2PartialPressureBar = 0.0;

  // ─── Outputs ────────────────────────────────────────────
  private double ionicStrengthMolKg = 0.0;
  private double debyeHueckelA = 0.5092;
  private final Map<String, Double> activityCoefficients = new LinkedHashMap<String, Double>();
  private double caco3SaturationIndex = 0.0;
  private double baso4SaturationIndex = 0.0;
  private double caso4SaturationIndex = 0.0;
  private double srso4SaturationIndex = 0.0;
  private String activityModel = "DAVIES";
  private String calciumSulfateMineral = "gypsum";
  private List<String> warnings = java.util.Collections.emptyList();
  private double bruciteSaturationIndex = 0.0;
  private double hydroxideActivity = 0.0;
  private boolean evaluated = false;

  // Molar masses (g/mol)
  private static final double MM_CA = 40.08;
  private static final double MM_BA = 137.33;
  private static final double MM_SR = 87.62;
  private static final double MM_MG = 24.31;
  private static final double MM_NA = 22.99;
  private static final double MM_K = 39.10;
  private static final double MM_FE = 55.85;
  private static final double MM_CL = 35.45;
  private static final double MM_SO4 = 96.06;
  private static final double MM_HCO3 = 61.02;
  private static final double MM_CO3 = 60.01;

  /**
   * Default constructor.
   */
  public ElectrolyteScaleCalculator() {
  }

  // ─── Setters ────────────────────────────────────────────

  /**
   * Sets temperature in Celsius.
   *
   * @param tC temperature [C]
   * @return this for chaining
   */
  public ElectrolyteScaleCalculator setTemperatureCelsius(double tC) {
    this.temperatureC = tC;
    return this;
  }

  /**
   * Sets system pressure in bara.
   *
   * @param p pressure [bara]
   * @return this for chaining
   */
  public ElectrolyteScaleCalculator setPressureBara(double p) {
    this.pressureBara = p;
    return this;
  }

  /**
   * Sets pH of aqueous phase.
   *
   * @param pH pH value
   * @return this for chaining
   */
  public ElectrolyteScaleCalculator setPH(double pH) {
    this.pH = pH;
    return this;
  }

  /**
   * Sets CO2 partial pressure in bar.
   *
   * @param pco2 CO2 partial pressure [bar]
   * @return this for chaining
   */
  public ElectrolyteScaleCalculator setCO2PartialPressureBar(double pco2) {
    this.co2PartialPressureBar = pco2;
    return this;
  }

  /**
   * Sets cation concentrations in mg/L.
   *
   * @param ca calcium [mg/L]
   * @param ba barium [mg/L]
   * @param sr strontium [mg/L]
   * @param mg magnesium [mg/L]
   * @param na sodium [mg/L]
   * @param k potassium [mg/L]
   * @param fe iron(II) [mg/L]
   * @return this for chaining
   */
  public ElectrolyteScaleCalculator setCations(double ca, double ba, double sr, double mg, double na, double k,
      double fe) {
    this.calciumMgL = ca;
    this.bariumMgL = ba;
    this.strontiumMgL = sr;
    this.magnesiumMgL = mg;
    this.sodiumMgL = na;
    this.potassiumMgL = k;
    this.ironMgL = fe;
    return this;
  }

  /**
   * Sets anion concentrations in mg/L.
   *
   * @param cl chloride [mg/L]
   * @param so4 sulphate [mg/L]
   * @param hco3 bicarbonate [mg/L]
   * @param co3 carbonate [mg/L]
   * @return this for chaining
   */
  public ElectrolyteScaleCalculator setAnions(double cl, double so4, double hco3, double co3) {
    this.chlorideMgL = cl;
    this.sulphateMgL = so4;
    this.bicarbonateMgL = hco3;
    this.carbonateMgL = co3;
    return this;
  }

  // ─── Calculation ────────────────────────────────────────

  /**
   * Computes ionic strength, Davies-equation activity coefficients, and activity-corrected saturation indices for
   * CaCO3, BaSO4, CaSO4, SrSO4.
   *
   * @return this for chaining
   */
  public ElectrolyteScaleCalculator calculate() {
    activityCoefficients.clear();

    // Convert mg/L to molality (assume density ≈ 1 kg/L, dilute solution approximation)
    double mCa = calciumMgL / MM_CA / 1000.0;
    double mBa = bariumMgL / MM_BA / 1000.0;
    double mSr = strontiumMgL / MM_SR / 1000.0;
    double mMg = magnesiumMgL / MM_MG / 1000.0;
    double mNa = sodiumMgL / MM_NA / 1000.0;
    double mK = potassiumMgL / MM_K / 1000.0;
    double mFe = ironMgL / MM_FE / 1000.0;
    double mCl = chlorideMgL / MM_CL / 1000.0;
    double mSO4 = sulphateMgL / MM_SO4 / 1000.0;
    double mHCO3 = bicarbonateMgL / MM_HCO3 / 1000.0;
    double mCO3 = carbonateMgL / MM_CO3 / 1000.0;

    // Ionic strength I = 0.5 * sum(m_i * z_i^2)
    ionicStrengthMolKg = 0.5 * (mCa * 4 + mBa * 4 + mSr * 4 + mMg * 4 + mNa * 1 + mK * 1 + mFe * 4 + mCl * 1 + mSO4 * 4
        + mHCO3 * 1 + mCO3 * 4);

    // Debye-Hueckel constant A(T) — linear approximation 0..100 C
    debyeHueckelA = 0.5092 + 8.5e-4 * (temperatureC - 25.0);
    if (debyeHueckelA < 0.5) {
      debyeHueckelA = 0.5;
    }

    // Davies activity coefficients
    double logG1 = daviesLogGamma(1);
    double logG2 = daviesLogGamma(2);
    double g1 = Math.pow(10.0, logG1);
    double g2 = Math.pow(10.0, logG2);
    activityCoefficients.put("Ca2+", g2);
    activityCoefficients.put("Ba2+", g2);
    activityCoefficients.put("Sr2+", g2);
    activityCoefficients.put("Mg2+", g2);
    activityCoefficients.put("Fe2+", g2);
    activityCoefficients.put("Na+", g1);
    activityCoefficients.put("K+", g1);
    activityCoefficients.put("HCO3-", g1);
    activityCoefficients.put("Cl-", g1);
    activityCoefficients.put("SO42-", g2);
    activityCoefficients.put("CO32-", g2);

    ScalePredictionCalculator indices = scaleIndices();
    activityModel = indices.getActivityModelName();
    warnings = indices.getActivityWarnings();
    if (!"DAVIES".equals(activityModel)) {
      String[][] names = {{"Ca2+", "Ca++"}, {"Ba2+", "Ba++"}, {"Sr2+", "Sr++"}, {"Mg2+", "Mg++"}, {"Fe2+", "Fe++"},
          {"Na+", "Na+"}, {"K+", "Na+"}, {"HCO3-", "HCO3-"}, {"Cl-", "Cl-"}, {"SO42-", "SO4--"}, {"CO32-", "CO3--"}};
      for (String[] name : names) {
        activityCoefficients.put(name[0], indices.getPitzerActivityCoefficient(name[1]));
      }
      g2 = activityCoefficients.get("Mg2+");
    }
    caco3SaturationIndex = finiteIndex(indices.getCaCO3SaturationIndex());
    baso4SaturationIndex = finiteIndex(indices.getBaSO4SaturationIndex());
    // Gypsum is the stable calcium sulfate in cold water, and anhydrite in hot water.
    double anhydrite = indices.getCaSO4SaturationIndex();
    double gypsum = indices.getGypsumSaturationIndex();
    calciumSulfateMineral = gypsum > anhydrite ? "gypsum" : "anhydrite";
    caso4SaturationIndex = finiteIndex(Math.max(anhydrite, gypsum));
    srso4SaturationIndex = finiteIndex(indices.getSrSO4SaturationIndex());

    double tK = temperatureC + 273.15;
    // Brucite Mg(OH)2: OH- activity follows from pH via the ion product of water at T.
    // a(OH-) = Kw(T) / a(H+); the Mg2+ activity uses the same Davies gamma as the other divalents.
    hydroxideActivity = Math.pow(10.0, -pKw(tK) + pH);
    double pKspBrucite = ksPBrucite(tK);
    bruciteSaturationIndex = saturationIndex(g2 * Math.max(mMg, 1e-15), hydroxideActivity * hydroxideActivity,
        pKspBrucite);

    evaluated = true;
    return this;
  }

  /**
   * Sets up the calculator that has the solubility products, ion pairs and the model for salty water.
   *
   * @return calculator with this water
   */
  private ScalePredictionCalculator scaleIndices() {
    ScalePredictionCalculator indices = new ScalePredictionCalculator();
    indices.setTemperatureCelsius(temperatureC);
    indices.setPressureBara(pressureBara);
    indices.setPH(pH);
    indices.setCalciumConcentration(calciumMgL);
    indices.setBariumConcentration(bariumMgL);
    indices.setStrontiumConcentration(strontiumMgL);
    indices.setIronConcentration(ironMgL);
    indices.setMagnesiumConcentration(magnesiumMgL);
    // Potassium has the same charge as sodium and is counted as sodium.
    indices.setSodiumConcentration(sodiumMgL + potassiumMgL * MM_NA / MM_K);
    indices.setBicarbonateConcentration(bicarbonateMgL);
    indices.setCarbonateConcentration(carbonateMgL);
    indices.setSulphateConcentration(sulphateMgL);
    indices.setTotalDissolvedSolids(calciumMgL + bariumMgL + strontiumMgL + ironMgL + magnesiumMgL + sodiumMgL
        + potassiumMgL + chlorideMgL + sulphateMgL + bicarbonateMgL + carbonateMgL);
    indices.setIonicStrength(ionicStrengthMolKg);
    indices.calculate();
    return indices;
  }

  private static double finiteIndex(double index) {
    return Double.isNaN(index) ? Double.NaN : Math.max(index, -10.0);
  }

  /**
   * Tells which model gave the activity coefficients.
   *
   * @return DAVIES, DAVIES_AND_PITZER, PITZER or NOT_AVAILABLE
   */
  public String getActivityModel() {
    return activityModel;
  }

  /**
   * Tells which calcium sulfate the index of {@link #getCaSO4SaturationIndex()} is for.
   *
   * @return gypsum or anhydrite, the one with the highest index
   */
  public String getCalciumSulfateMineral() {
    return calciumSulfateMineral;
  }

  /**
   * Lists what a user must know about the activities.
   *
   * @return warnings, empty when the water is covered
   */
  public List<String> getWarnings() {
    return new java.util.ArrayList<String>(warnings);
  }

  /**
   * Davies equation log10(gamma) for an ion of charge magnitude z.
   *
   * @param z charge magnitude
   * @return log10(activity coefficient)
   */
  private double daviesLogGamma(int z) {
    if (ionicStrengthMolKg <= 0.0) {
      return 0.0;
    }
    double sqrtI = Math.sqrt(ionicStrengthMolKg);
    return -debyeHueckelA * z * z * (sqrtI / (1.0 + sqrtI) - 0.3 * ionicStrengthMolKg);
  }

  private double saturationIndex(double aM, double aX, double pKsp) {
    if (aM <= 0.0 || aX <= 0.0) {
      return -10.0;
    }
    double iap = aM * aX;
    return Math.log10(iap) + pKsp;
  }

  private double applyPressureCorrection(double ksp0, double tK, double vDelta) {
    if (pressureBara <= 1.013 || Math.abs(vDelta) < 1.0e-10) {
      return ksp0;
    }
    double gasConstantCm3Bar = 83.1446;
    double deltaPbar = pressureBara - 1.01325;
    double lnCorrection = -vDelta * deltaPbar / (gasConstantCm3Bar * tK);
    return ksp0 * Math.exp(lnCorrection);
  }

  private double pKsp(double ksp0, double tK, double vDelta) {
    return -Math.log10(applyPressureCorrection(ksp0, tK, vDelta));
  }

  /**
   * Solubility product of brucite, {@code Mg(OH)2(s) = Mg2+ + 2 OH-}.
   *
   * <p>
   * Van't Hoff form anchored on log10 Ksp(25 C) = -11.16 with a standard reaction enthalpy of -113.4 kJ/mol (retrograde
   * solubility), consistent with the CODATA/Wagman thermodynamic data used for brucite in seawater and
   * electrochlorination scaling work.
   * </p>
   *
   * @param tK temperature [K]
   * @return pKsp (i.e. -log10 Ksp) including the pressure correction
   */
  private double ksPBrucite(double tK) {
    double log10Ksp25 = -11.16;
    double deltaHkJ = -113.4;
    double gasConstantKJ = 0.0083145;
    double log10Ksp = log10Ksp25 - (deltaHkJ / (2.302585093 * gasConstantKJ)) * (1.0 / tK - 1.0 / 298.15);
    return pKsp(Math.pow(10.0, log10Ksp), tK, -20.0);
  }

  /**
   * Ion product of water, {@code pKw = -log10 Kw}, as a function of temperature.
   *
   * <p>
   * Marshall-Franck style fit for liquid water at saturation pressure; pKw(25 C) = 14.00, pKw(0 C) = 14.94, pKw(60 C) =
   * 13.02.
   * </p>
   *
   * @param tK temperature [K]
   * @return pKw [-]
   */
  private double pKw(double tK) {
    return 4470.99 / tK - 6.0875 + 0.01706 * tK;
  }

  // ─── Getters ────────────────────────────────────────────

  /**
   * Returns the calculated ionic strength.
   *
   * @return ionic strength [mol/kg]
   */
  public double getIonicStrength() {
    return ionicStrengthMolKg;
  }

  /**
   * Returns the temperature-corrected Debye-Hueckel constant A.
   *
   * @return A [kg^0.5/mol^0.5]
   */
  public double getDebyeHueckelA() {
    return debyeHueckelA;
  }

  /**
   * Returns activity coefficients keyed by species.
   *
   * @return map of species name to activity coefficient
   */
  public Map<String, Double> getActivityCoefficients() {
    return new LinkedHashMap<String, Double>(activityCoefficients);
  }

  /**
   * Returns the activity-corrected CaCO3 (calcite) saturation index.
   *
   * @return SI value
   */
  public double getCaCO3SaturationIndex() {
    return caco3SaturationIndex;
  }

  /**
   * Returns the activity-corrected BaSO4 (barite) saturation index.
   *
   * @return SI value
   */
  public double getBaSO4SaturationIndex() {
    return baso4SaturationIndex;
  }

  /**
   * Returns the activity-corrected CaSO4 saturation index, for gypsum or anhydrite, whichever is higher.
   *
   * @return SI value
   */
  public double getCaSO4SaturationIndex() {
    return caso4SaturationIndex;
  }

  /**
   * Returns the activity-corrected SrSO4 (celestite) saturation index.
   *
   * @return SI value
   */
  public double getSrSO4SaturationIndex() {
    return srso4SaturationIndex;
  }

  /**
   * Returns the activity-corrected Mg(OH)2 (brucite) saturation index.
   *
   * <p>
   * Brucite is the dominant cathodic deposit in seawater electrolysis (electrochlorination, cathodic protection,
   * seawater electrolysers), where hydrogen evolution raises the pH inside the cathode boundary layer far above the
   * bulk seawater value of about 8.1. The index is therefore strongly pH-driven: set the boundary-layer pH with
   * {@link #setPH(double)} rather than the bulk pH when screening cathodic scaling.
   * </p>
   *
   * @return SI value; positive means supersaturated with respect to brucite
   */
  public double getBruciteSaturationIndex() {
    return bruciteSaturationIndex;
  }

  /**
   * Returns the hydroxide-ion activity derived from the specified pH and the temperature-dependent ion product of
   * water.
   *
   * @return a(OH-) [-]
   */
  public double getHydroxideActivity() {
    return hydroxideActivity;
  }

  /**
   * Returns true once {@link #calculate()} has been invoked.
   *
   * @return true if evaluated
   */
  public boolean isEvaluated() {
    return evaluated;
  }

  /**
   * Returns the standards used by this calculator.
   *
   * @return list of standard reference maps
   */
  public List<Map<String, Object>> getStandardsApplied() {
    return StandardsRegistry.toMapList(StandardsRegistry.NACE_TM0374, StandardsRegistry.NORSOK_M001);
  }

  /**
   * Returns a structured map representation suitable for JSON serialisation.
   *
   * @return ordered map
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("temperatureC", temperatureC);
    map.put("pressureBara", pressureBara);
    map.put("pH", pH);
    map.put("ionicStrengthMolKg", ionicStrengthMolKg);
    map.put("debyeHueckelA", debyeHueckelA);
    map.put("activityModel", activityModel);
    map.put("calciumSulfateMineral", calciumSulfateMineral);
    map.put("warnings", getWarnings());
    map.put("activityCoefficients", new LinkedHashMap<String, Double>(activityCoefficients));
    map.put("caco3SaturationIndex", caco3SaturationIndex);
    map.put("baso4SaturationIndex", baso4SaturationIndex);
    map.put("caso4SaturationIndex", caso4SaturationIndex);
    map.put("srso4SaturationIndex", srso4SaturationIndex);
    map.put("bruciteSaturationIndex", bruciteSaturationIndex);
    map.put("hydroxideActivity", hydroxideActivity);
    map.put("standardsApplied", getStandardsApplied());
    return map;
  }

  /**
   * Returns a JSON representation of the calculator state.
   *
   * @return pretty-printed JSON string
   */
  public String toJson() {
    Gson gson = new GsonBuilder().setPrettyPrinting().serializeNulls().serializeSpecialFloatingPointValues().create();
    return gson.toJson(toMap());
  }
}
