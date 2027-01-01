package neqsim.pvtsimulation.flowassurance;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Scale tendency prediction for common oilfield mineral scales.
 *
 * <p>
 * Predicts the saturation index (SI) for common mineral scales encountered in oil and gas production systems:
 * </p>
 * <ul>
 * <li>Calcium carbonate (CaCO3 - calcite)</li>
 * <li>Barium sulphate (BaSO4 - barite)</li>
 * <li>Strontium sulphate (SrSO4 - celestite)</li>
 * <li>Calcium sulphate (CaSO4 - anhydrite/gypsum)</li>
 * <li>Iron carbonate (FeCO3 - siderite)</li>
 * </ul>
 *
 * <p>
 * The Saturation Index (SI) is defined as:
 * </p>
 *
 * <pre>
 * {@code
 * SI = log10(IAP / Ksp)
 * }
 * </pre>
 *
 * <p>
 * where IAP is the Ion Activity Product and Ksp is the temperature/pressure-dependent solubility product. SI greater
 * than 0 indicates supersaturation (scaling tendency), SI less than 0 indicates undersaturation (no scaling tendency).
 * </p>
 *
 * <p>
 * Up to an ionic strength of 0.3 mol/L, activities come from the Davies equation with ion pairs. From 0.5 mol/L they
 * come from the Pitzer model with the PHREEQC parameters, and between the two the index changes gradually.
 * {@link #getActivityModelName()} tells which one was used.
 * </p>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * {@code
 * ScalePredictionCalculator calc = new ScalePredictionCalculator();
 * calc.setTemperatureCelsius(80.0);
 * calc.setPressureBara(100.0);
 * calc.setCalciumConcentration(1000.0); // mg/L
 * calc.setBicarbonateConcentration(500.0); // mg/L
 * calc.setBariumConcentration(50.0); // mg/L
 * calc.setSulphateConcentration(200.0); // mg/L
 * calc.setCO2PartialPressure(2.0); // bar
 * calc.setTotalDissolvedSolids(50000.0); // mg/L
 * calc.calculate();
 * System.out.println(calc.getCaCO3SaturationIndex());
 * }
 * </pre>
 *
 * @author ESOL
 * @version 1.0
 */
public class ScalePredictionCalculator implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  // --- Input: Water Chemistry (mg/L) ---

  /** Calcium concentration in mg/L. */
  private double calciumMgL = 1000.0;

  /** Barium concentration in mg/L. */
  private double bariumMgL = 0.0;

  /** Strontium concentration in mg/L. */
  private double strontiumMgL = 0.0;

  /** Iron (Fe2+) concentration in mg/L. */
  private double ironMgL = 0.0;

  /** Magnesium concentration in mg/L. */
  private double magnesiumMgL = 0.0;

  /** Sodium concentration in mg/L. */
  private double sodiumMgL = 0.0;

  /** Bicarbonate (HCO3-) concentration in mg/L. */
  private double bicarbonateMgL = 500.0;

  /** Sulphate (SO4 2-) concentration in mg/L. */
  private double sulphateMgL = 100.0;

  /** Total dissolved solids in mg/L. */
  private double tdsMgL = 50000.0;

  /** Carbonate (CO3 2-) concentration in mg/L that is measured in addition to bicarbonate. */
  private double carbonateMgL = 0.0;

  /** Ionic strength in mol/L from the user, or NaN to estimate it from the dissolved solids. */
  private double givenIonicStrength = Double.NaN;

  /** Ionic strength in mol/L up to which the Davies equation is used alone. */
  private static final double DAVIES_LIMIT = 0.3;

  /** Ionic strength in mol/L from which the Pitzer model is used alone. */
  private static final double PITZER_START = 0.5;

  // --- Input: Conditions ---

  /** Temperature in Celsius. */
  private double temperatureC = 80.0;

  /** Pressure in bara. */
  private double pressureBara = 100.0;

  /** CO2 partial pressure in bar. */
  private double co2PartialPressure = 2.0;

  /** pH of the water. */
  private double pH = 6.5;

  /** Whether to auto-calculate pH from CO2 (override manual pH). */
  private boolean autoCalcPH = false;

  // --- Results ---

  /** CaCO3 saturation index. */
  private double siCaCO3 = Double.NaN;

  /** BaSO4 saturation index. */
  private double siBaSO4 = Double.NaN;

  /** SrSO4 saturation index. */
  private double siSrSO4 = Double.NaN;

  /** CaSO4 saturation index. */
  private double siCaSO4 = Double.NaN;

  /** FeCO3 saturation index. */
  private double siFeCO3 = Double.NaN;

  /** Free (ion-pairing corrected) calcium concentration in mol/L, set by {@link #calculate()}. */
  private double freeCaMolL = Double.NaN;

  /** Free (ion-pairing corrected) sulphate concentration in mol/L, set by {@link #calculate()}. */
  private double freeSO4MolL = Double.NaN;

  /** Free (ion-pairing corrected) carbonate concentration in mol/L, set by {@link #calculate()}. */
  private double freeCO3MolL = Double.NaN;

  /** Whether to include the second-order (compressibility) term in the Ksp pressure correction. */
  private boolean secondOrderPressure = false;

  /** Has been calculated. */
  private boolean calculated = false;

  /** Activities from the Pitzer model, or null when only the Davies equation was used. */
  private transient SaltyWaterActivities saltyWater;

  /** Reason why the Pitzer model gave no answer, or null. */
  private String saltyWaterFailure;

  /** Ion activity product divided by the product of the free amounts in (mol/L)^2, for each mineral. */
  private final Map<String, Double> activityProducts = new LinkedHashMap<String, Double>();

  /** Gypsum saturation index. */
  private double siGypsum = Double.NaN;

  /**
   * Creates a new ScalePredictionCalculator with default parameters.
   */
  public ScalePredictionCalculator() {
  }

  /**
   * Sets the temperature.
   *
   * @param tempC temperature in Celsius
   */
  public void setTemperatureCelsius(double tempC) {
    this.temperatureC = tempC;
    this.calculated = false;
  }

  /**
   * Sets the pressure.
   *
   * @param pressBar pressure in bara
   */
  public void setPressureBara(double pressBar) {
    this.pressureBara = pressBar;
    this.calculated = false;
  }

  /**
   * Sets the calcium concentration.
   *
   * @param mgPerL calcium in mg/L
   */
  public void setCalciumConcentration(double mgPerL) {
    this.calciumMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the barium concentration.
   *
   * @param mgPerL barium in mg/L
   */
  public void setBariumConcentration(double mgPerL) {
    this.bariumMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the strontium concentration.
   *
   * @param mgPerL strontium in mg/L
   */
  public void setStrontiumConcentration(double mgPerL) {
    this.strontiumMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the iron (Fe2+) concentration.
   *
   * @param mgPerL iron in mg/L
   */
  public void setIronConcentration(double mgPerL) {
    this.ironMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the magnesium concentration.
   *
   * @param mgPerL magnesium in mg/L
   */
  public void setMagnesiumConcentration(double mgPerL) {
    this.magnesiumMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the sodium concentration.
   *
   * @param mgPerL sodium in mg/L
   */
  public void setSodiumConcentration(double mgPerL) {
    this.sodiumMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the bicarbonate concentration.
   *
   * @param mgPerL bicarbonate in mg/L
   */
  public void setBicarbonateConcentration(double mgPerL) {
    this.bicarbonateMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the sulphate concentration.
   *
   * @param mgPerL sulphate in mg/L
   */
  public void setSulphateConcentration(double mgPerL) {
    this.sulphateMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the total dissolved solids.
   *
   * @param mgPerL TDS in mg/L
   */
  public void setTotalDissolvedSolids(double mgPerL) {
    this.tdsMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the CO2 partial pressure.
   *
   * @param pressBar CO2 partial pressure in bar
   */
  public void setCO2PartialPressure(double pressBar) {
    this.co2PartialPressure = pressBar;
    this.calculated = false;
  }

  /**
   * Sets the pH.
   *
   * @param pH pH value
   */
  public void setPH(double pH) {
    this.pH = pH;
    this.autoCalcPH = false;
    this.calculated = false;
  }

  /**
   * Enables automatic pH calculation from CO2 partial pressure and bicarbonate.
   */
  public void enableAutoPH() {
    this.autoCalcPH = true;
    this.calculated = false;
  }

  /**
   * Calculates saturation indices for all scale types.
   */
  public void calculate() {
    for (double concentration : new double[] {calciumMgL, bariumMgL, strontiumMgL, ironMgL, magnesiumMgL, sodiumMgL,
        sulphateMgL, bicarbonateMgL, carbonateMgL, tdsMgL}) {
      if (!Double.isFinite(concentration) || concentration < 0)
        throw new IllegalArgumentException("Concentrations must be finite and nonnegative");
    }
    // Ionic strength
    double ionicStrength = estimateIonicStrength();

    // Activity coefficients (Davies equation)
    double gammaDivalent = calculateActivityCoefficient(2, ionicStrength);
    double gammaMonovalent = calculateActivityCoefficient(1, ionicStrength);

    // Temperature in Kelvin
    double TK = temperatureC + 273.15;

    // Auto-calculate pH if requested
    if (autoCalcPH && co2PartialPressure > 0 && bicarbonateMgL > 0) {
      pH = estimatePH(TK);
    }

    // Concentrations in mol/L
    double cCa = calciumMgL / 40078.0; // MW Ca = 40.078
    double cBa = bariumMgL / 137327.0; // MW Ba = 137.327
    double cSr = strontiumMgL / 87620.0; // MW Sr = 87.62
    double cFe = ironMgL / 55845.0; // MW Fe = 55.845
    double cMg = getTotalMagnesiumMolPerL();
    double cNa = sodiumMgL / 22990.0; // MW Na = 22.990
    double cHCO3 = bicarbonateMgL / 61017.0; // MW HCO3 = 61.017
    double cSO4 = sulphateMgL / 96060.0; // MW SO4 = 96.06
    double cCO3 = carbonateMgL / 60009.0;

    // Apply ion pairing corrections to get free ion concentrations
    // Ion pairs: CaSO4⁰, MgSO4⁰, NaSO4⁻, CaHCO3⁺, MgHCO3⁺, CaCO3⁰
    double[] freeConc = correctForIonPairing(cCa, cMg, cNa, cBa, cSr, cFe, cSO4, cCO3, cHCO3, TK, gammaDivalent,
        gammaMonovalent);
    cCa = freeConc[0];
    cSO4 = freeConc[1];
    cCO3 = freeConc[2];
    cHCO3 = freeConc[3];

    // 1. CaCO3 (calcite) saturation index
    double kspCaCO3 = calciteKsp(TK);
    double iapCaCO3 = (cCa * gammaDivalent) * (cCO3 * gammaDivalent);
    siCaCO3 = (iapCaCO3 > 0 && kspCaCO3 > 0) ? Math.log10(iapCaCO3 / kspCaCO3) : Double.NaN;

    // 2. BaSO4 (barite) saturation index
    if (bariumMgL > 0 && sulphateMgL > 0) {
      double kspBaSO4 = bariteKsp(TK);
      double iapBaSO4 = (cBa * gammaDivalent) * (cSO4 * gammaDivalent);
      siBaSO4 = (iapBaSO4 > 0 && kspBaSO4 > 0) ? Math.log10(iapBaSO4 / kspBaSO4) : Double.NaN;
    } else {
      siBaSO4 = Double.NaN;
    }

    // 3. SrSO4 (celestite) saturation index
    if (strontiumMgL > 0 && sulphateMgL > 0) {
      double kspSrSO4 = celestiteKsp(TK);
      double iapSrSO4 = (cSr * gammaDivalent) * (cSO4 * gammaDivalent);
      siSrSO4 = (iapSrSO4 > 0 && kspSrSO4 > 0) ? Math.log10(iapSrSO4 / kspSrSO4) : Double.NaN;
    } else {
      siSrSO4 = Double.NaN;
    }

    // 4. CaSO4 (anhydrite) saturation index
    if (sulphateMgL > 0) {
      double kspCaSO4 = anhydriteKsp(TK);
      double iapCaSO4 = (cCa * gammaDivalent) * (cSO4 * gammaDivalent);
      siCaSO4 = (iapCaSO4 > 0 && kspCaSO4 > 0) ? Math.log10(iapCaSO4 / kspCaSO4) : Double.NaN;
    } else {
      siCaSO4 = Double.NaN;
    }

    // 5. FeCO3 (siderite) saturation index
    if (ironMgL > 0) {
      double kspFeCO3 = sideriteKsp(TK);
      double iapFeCO3 = (cFe * gammaDivalent) * (cCO3 * gammaDivalent);
      siFeCO3 = (iapFeCO3 > 0 && kspFeCO3 > 0) ? Math.log10(iapFeCO3 / kspFeCO3) : Double.NaN;
    } else {
      siFeCO3 = Double.NaN;
    }

    // Store free ion concentrations for the multi-mineral equilibrium solver.
    freeCaMolL = cCa;
    freeSO4MolL = cSO4;
    freeCO3MolL = cCO3;
    siGypsum = siCaSO4 + Math.log10(anhydriteKsp(TK) / getKspGypsum());
    activityProducts.clear();
    for (String mineral : new String[] {"CaCO3", "BaSO4", "SrSO4", "CaSO4", "FeCO3"}) {
      activityProducts.put(mineral, gammaDivalent * gammaDivalent);
    }
    saltyWater = null;
    saltyWaterFailure = null;
    if (ionicStrength > DAVIES_LIMIT) {
      calculateSaltyWater(ionicStrength, TK);
    }

    // log10(0) is minus infinity. Preserve the distinction from failed speciation.
    if (bariumMgL == 0 || sulphateMgL == 0)
      siBaSO4 = Double.NEGATIVE_INFINITY;
    if (strontiumMgL == 0 || sulphateMgL == 0)
      siSrSO4 = Double.NEGATIVE_INFINITY;
    if (calciumMgL == 0 || sulphateMgL == 0)
      siCaSO4 = Double.NEGATIVE_INFINITY;
    if (calciumMgL == 0 || bicarbonateMgL == 0)
      siCaCO3 = Double.NEGATIVE_INFINITY;
    if (ironMgL == 0 || bicarbonateMgL == 0)
      siFeCO3 = Double.NEGATIVE_INFINITY;
    calculated = true;
  }

  /**
   * Replaces the saturation indices with those of the Pitzer model, or mixes the two between the limits.
   *
   * @param ionicStrength ionic strength in mol/L, above the Davies limit
   * @param temperatureK temperature in K
   */
  private void calculateSaltyWater(double ionicStrength, double temperatureK) {
    double weight = Math.min(1.0, (ionicStrength - DAVIES_LIMIT) / (PITZER_START - DAVIES_LIMIT));
    double calcium = calciumMgL / 40078.0;
    double sulphate = sulphateMgL / 96060.0;
    double bicarbonate = bicarbonateMgL / 61017.0;
    double measuredCarbonate = carbonateMgL / 60009.0;
    Map<String, Double> ions = new LinkedHashMap<String, Double>();
    ions.put("Na+", sodiumMgL / 22990.0);
    ions.put("Ca++", calcium);
    ions.put("Mg++", getTotalMagnesiumMolPerL());
    ions.put("Ba++", bariumMgL / 137327.0);
    ions.put("Sr++", strontiumMgL / 87620.0);
    ions.put("Fe++", ironMgL / 55845.0);
    ions.put("SO4--", sulphate);
    ions.put("HCO3-", bicarbonate);
    ions.put("CO3--", measuredCarbonate);
    double known = calciumMgL + bariumMgL + strontiumMgL + ironMgL + magnesiumMgL + sodiumMgL + sulphateMgL
        + bicarbonateMgL + carbonateMgL;
    try {
      saltyWater = new SaltyWaterActivities(temperatureK, pressureBara, ions, known, tdsMgL);
    } catch (IllegalArgumentException | IllegalStateException ex) {
      saltyWaterFailure = ex.getMessage();
      siCaCO3 = Double.NaN;
      siBaSO4 = Double.NaN;
      siSrSO4 = Double.NaN;
      siCaSO4 = Double.NaN;
      siFeCO3 = Double.NaN;
      siGypsum = Double.NaN;
      return;
    }
    // pH is minus log10 of the activity of H+, so K2 gives the activity of carbonate.
    double carbonate = calcK2Carbonate(temperatureK) * Math.pow(10.0, pH) * bicarbonate
        * saltyWater.coefficient("HCO3-") / saltyWater.coefficient("CO3--") + measuredCarbonate;
    freeCaMolL = calcium;
    freeSO4MolL = sulphate;
    freeCO3MolL = carbonate;
    siCaCO3 = mixedIndex("CaCO3", siCaCO3, weight, calcium * carbonate, "Ca++", "CO3--", calciteKsp(temperatureK));
    siFeCO3 = mixedIndex("FeCO3", siFeCO3, weight, ions.get("Fe++") * carbonate, "Fe++", "CO3--",
        sideriteKsp(temperatureK));
    siBaSO4 = mixedIndex("BaSO4", siBaSO4, weight, ions.get("Ba++") * sulphate, "Ba++", "SO4--",
        bariteKsp(temperatureK));
    siSrSO4 = mixedIndex("SrSO4", siSrSO4, weight, ions.get("Sr++") * sulphate, "Sr++", "SO4--",
        celestiteKsp(temperatureK));
    siCaSO4 = mixedIndex("CaSO4", siCaSO4, weight, calcium * sulphate, "Ca++", "SO4--", anhydriteKsp(temperatureK));
    siGypsum = siCaSO4 + Math.log10(anhydriteKsp(temperatureK) / getKspGypsum())
        + 2.0 * weight * Math.log10(saltyWater.getWaterActivity());
  }

  /**
   * Mixes the index of the Davies equation with that of the Pitzer model, and stores the activity product that belongs
   * to the result.
   *
   * @param mineral formula of the mineral
   * @param dilute index from the Davies equation
   * @param weight weight of the Pitzer model
   * @param amounts product of the total amounts of the two ions in (mol/L)^2
   * @param cation cation of the mineral
   * @param anion anion of the mineral
   * @param ksp solubility product
   * @return saturation index
   */
  private double mixedIndex(String mineral, double dilute, double weight, double amounts, String cation, String anion,
      double ksp) {
    double product = saltyWater.activityProduct(cation, anion);
    if (!(amounts > 0.0)) {
      activityProducts.put(mineral, product);
      return Double.NaN;
    }
    double index = Math.log10(amounts * product / ksp);
    if (weight < 1.0 && Double.isFinite(dilute)) {
      index = weight * index + (1.0 - weight) * dilute;
    }
    activityProducts.put(mineral, Math.pow(10.0, index) * ksp / amounts);
    return index;
  }

  /**
   * Gets the factor between the product of the free amounts and the ion activity product of a mineral.
   *
   * @param mineral formula: CaCO3, BaSO4, SrSO4, CaSO4 or FeCO3
   * @return activity product of the last calculation in 1/(mol/L)^2 basis
   */
  double getActivityProduct(String mineral) {
    return activityProducts.get(mineral);
  }

  /**
   * Tells which model gave the activities in the last calculation.
   *
   * @return DAVIES, DAVIES_AND_PITZER, PITZER, or NOT_AVAILABLE when no model covers the water
   */
  public String getActivityModelName() {
    if (!calculated) {
      calculate();
    }
    double strength = estimateIonicStrength();
    if (strength <= DAVIES_LIMIT) {
      return "DAVIES";
    }
    if (saltyWaterFailure != null) {
      return "NOT_AVAILABLE";
    }
    return strength < PITZER_START ? "DAVIES_AND_PITZER" : "PITZER";
  }

  /**
   * Lists what a user must know about the activities in salty water.
   *
   * @return warnings, empty when the water analysis is covered
   */
  public List<String> getActivityWarnings() {
    String model = getActivityModelName();
    List<String> warnings = new ArrayList<String>();
    if ("NOT_AVAILABLE".equals(model)) {
      warnings.add("No activity model covers this water, so no saturation index is given: " + saltyWaterFailure);
    } else if (!"DAVIES".equals(model) && ironMgL > 0.0) {
      warnings.add("There are no Pitzer parameters for iron. The siderite index uses the activity of magnesium");
    }
    return warnings;
  }

  /**
   * Gets the activity coefficient of an ion from the Pitzer model.
   *
   * @param ion Na+, Ca++, Mg++, Ba++, Sr++, Fe++, Cl-, SO4--, HCO3- or CO3--
   * @return molal activity coefficient, or NaN when the Davies equation was used alone
   */
  public double getPitzerActivityCoefficient(String ion) {
    if (!calculated) {
      calculate();
    }
    if (saltyWater == null && saltyWaterFailure == null && estimateIonicStrength() > DAVIES_LIMIT) {
      calculate(); // The activities are not stored with a serialized copy.
    }
    return saltyWater == null ? Double.NaN : saltyWater.coefficient(ion);
  }

  /**
   * Returns the gypsum (CaSO4.2H2O) saturation index.
   *
   * @return SI value; positive means scaling tendency
   */
  public double getGypsumSaturationIndex() {
    if (!calculated) {
      calculate();
    }
    return calciumMgL == 0 || sulphateMgL == 0 ? Double.NEGATIVE_INFINITY : siGypsum;
  }

  /**
   * Sets the carbonate concentration that is measured in addition to bicarbonate.
   *
   * @param mgPerL carbonate in mg/L
   */
  public void setCarbonateConcentration(double mgPerL) {
    this.carbonateMgL = mgPerL;
    this.calculated = false;
  }

  /**
   * Sets the ionic strength when the full analysis is known. Without it, dissolved solids divided by 40000 is used.
   *
   * @param molPerL ionic strength in mol/L
   */
  public void setIonicStrength(double molPerL) {
    if (!(molPerL >= 0.0) || Double.isInfinite(molPerL)) {
      throw new IllegalArgumentException("Ionic strength must be finite and not negative");
    }
    this.givenIonicStrength = molPerL;
    this.calculated = false;
  }

  /**
   * Estimates ionic strength from TDS.
   *
   * <p>
   * Approximate relation: I = TDS(mg/L) / 40000 for typical oilfield brines.
   * </p>
   *
   * @return ionic strength in mol/L
   */
  private double estimateIonicStrength() {
    return Double.isNaN(givenIonicStrength) ? tdsMgL / 40000.0 : givenIonicStrength;
  }

  /**
   * Corrects total analytical concentrations for ion pairing.
   *
   * <p>
   * Accounts for aqueous complexes: CaSO4(aq), MgSO4(aq), NaSO4(-), CaHCO3(+), MgHCO3(+), CaCO3(aq). Uses association
   * constants from Garrels &amp; Thompson (1962) with T-corrections.
   * </p>
   *
   * @param cCa total calcium mol/L
   * @param cMg total magnesium mol/L
   * @param cNa total sodium mol/L
   * @param cBa total barium mol/L
   * @param cSr total strontium mol/L
   * @param cFe total iron mol/L
   * @param cSO4 total sulphate mol/L
   * @param cCO3 measured carbonate mol/L, in addition to that from bicarbonate and pH
   * @param cHCO3 total bicarbonate mol/L
   * @param TK temperature in Kelvin
   * @param gammaDival activity coefficient for divalent ions
   * @param gammaMono activity coefficient for monovalent ions
   * @return array [freeCa, freeSO4, freeCO3, freeHCO3]
   */
  private double[] correctForIonPairing(double cCa, double cMg, double cNa, double cBa, double cSr, double cFe,
      double cSO4, double cCO3, double cHCO3, double TK, double gammaDival, double gammaMono) {
    // Association constants at 25°C (Garrels & Thompson, 1962; Plummer et al., 1988)
    // K_assoc = [MX] / ([M²+]*[X²-]) for neutral pairs
    // log10(K) values at 25°C with simple T-correction: log10K(T) = log10K(25) +
    // dH/(2.303R)*(1/298-1/T)

    // CaSO4(aq): log10K = 2.31 at 25°C, ΔH = 6.1 kJ/mol
    double logKCaSO4 = 2.31 + 6100.0 / (2.303 * 8.314) * (1.0 / 298.15 - 1.0 / TK);
    double KCaSO4 = Math.pow(10.0, logKCaSO4);

    // MgSO4(aq): log10K = 2.37 at 25°C, ΔH = 5.6 kJ/mol
    double logKMgSO4 = 2.37 + 5600.0 / (2.303 * 8.314) * (1.0 / 298.15 - 1.0 / TK);
    double KMgSO4 = Math.pow(10.0, logKMgSO4);

    // NaSO4(-): log10K = 0.70 at 25°C, ΔH = 3.0 kJ/mol
    double logKNaSO4 = 0.70 + 3000.0 / (2.303 * 8.314) * (1.0 / 298.15 - 1.0 / TK);
    double KNaSO4 = Math.pow(10.0, logKNaSO4);

    // CaHCO3(+): log10K = 1.11 at 25°C, ΔH = 3.6 kJ/mol
    double logKCaHCO3 = 1.11 + 3600.0 / (2.303 * 8.314) * (1.0 / 298.15 - 1.0 / TK);
    double KCaHCO3 = Math.pow(10.0, logKCaHCO3);

    // MgHCO3(+): log10K = 1.16 at 25°C, ΔH = 2.9 kJ/mol
    double logKMgHCO3 = 1.16 + 2900.0 / (2.303 * 8.314) * (1.0 / 298.15 - 1.0 / TK);
    double KMgHCO3 = Math.pow(10.0, logKMgHCO3);

    // CaCO3(aq): log10K = 3.22 at 25°C, ΔH = 14.0 kJ/mol
    double logKCaCO3 = 3.22 + 14000.0 / (2.303 * 8.314) * (1.0 / 298.15 - 1.0 / TK);
    double KCaCO3 = Math.pow(10.0, logKCaCO3);

    // The activity product of the two free ions is K^-1 times the activity of the pair. A neutral pair has the activity
    // coefficient 1, and a pair with one charge that of a monovalent ion.
    // Iterative free ion calculation (3 iterations is sufficient for convergence)
    double freeCa = cCa;
    double freeMg = cMg;
    double freeNa = cNa;
    double freeSO4 = cSO4;
    double freeCO3 = cCO3;
    double freeHCO3 = cHCO3;
    double g2 = gammaDival * gammaDival; // γ²(divalent) for neutral product

    for (int iter = 0; iter < 5; iter++) {
      // Amount of SO4 complexed

      // Amount of CO3/HCO3 complexed

      // Free concentrations
      freeCa = cCa / (1.0 + KCaSO4 * g2 * freeSO4 + KCaHCO3 * gammaDival * freeHCO3 + KCaCO3 * g2 * freeCO3);
      if (freeCa < 0) {
        freeCa = cCa * 0.01;
      }

      freeMg = cMg / (1.0 + KMgSO4 * g2 * freeSO4 + KMgHCO3 * gammaDival * freeHCO3);
      if (freeMg < 0) {
        freeMg = cMg * 0.01;
      }

      freeNa = cNa / (1.0 + KNaSO4 * gammaDival * freeSO4);
      if (freeNa < 0) {
        freeNa = cNa * 0.01;
      }

      freeSO4 = cSO4 / (1.0 + KCaSO4 * freeCa * g2 + KMgSO4 * freeMg * g2 + KNaSO4 * freeNa * gammaDival);
      if (freeSO4 < 0) {
        freeSO4 = cSO4 * 0.01;
      }

      // The pH and the free bicarbonate give free carbonate, so only measured carbonate is shared with the pairs.
      freeCO3 = cCO3 / (1.0 + KCaCO3 * freeCa * g2)
          + estimateCarbonateFromBicarbonate(freeHCO3, TK, gammaMono, gammaDival);
      if (freeCO3 < 0) {
        freeCO3 = cCO3 * 0.01;
      }

      freeHCO3 = cHCO3 / (1.0 + KCaHCO3 * freeCa * gammaDival + KMgHCO3 * freeMg * gammaDival);
      if (freeHCO3 < 0) {
        freeHCO3 = cHCO3 * 0.01;
      }
    }

    return new double[] {freeCa, freeSO4, freeCO3, freeHCO3};
  }

  /**
   * Calculates activity coefficient using the Davies equation.
   *
   * <pre>
   * {@code
   * log10(gamma) = -A * z ^ 2 * (sqrt(I) / (1 + sqrt(I)) - 0.3 * I)
   * }
   * </pre>
   *
   * @param charge ion charge
   * @param ionicStrength ionic strength mol/L
   * @return activity coefficient
   */
  private double calculateActivityCoefficient(int charge, double ionicStrength) {
    // Debye-Hückel A parameter with proper T-dependence via water properties
    double A = debyeHuckelA(temperatureC + 273.15);
    double sqrtI = Math.sqrt(ionicStrength);
    double logGamma = -A * charge * charge * (sqrtI / (1.0 + sqrtI) - 0.3 * ionicStrength);
    return Math.pow(10, logGamma);
  }

  /**
   * Calculates the Debye-Hückel A parameter as a function of temperature.
   *
   * <p>
   * Uses the correlation from Robinson &amp; Stokes based on water density and dielectric constant: A = 1.8246e6 *
   * sqrt(ρ) / (ε*T)^(3/2) where ρ is water density in g/cm³ and ε is the static dielectric constant.
   * </p>
   *
   * @param TK temperature in Kelvin
   * @return Debye-Hückel A in log10 units (kg^0.5/mol^0.5)
   */
  private double debyeHuckelA(double TK) {
    // Water density (g/cm³) from Kell (1975) simplified correlation
    double TC = TK - 273.15;
    double rho = 0.99983 + 5.0948e-5 * TC - 7.5722e-6 * TC * TC + 3.8907e-8 * TC * TC * TC
        - 1.2e-10 * TC * TC * TC * TC;
    if (rho < 0.85) {
      rho = 0.85; // lower bound for high T
    }

    // Static dielectric constant of water from Archer & Wang (1990)
    double eps = 87.740 - 0.40008 * TC + 9.398e-4 * TC * TC - 1.410e-6 * TC * TC * TC;
    if (eps < 20.0) {
      eps = 20.0; // lower bound
    }

    // A = 1.8246e6 * sqrt(ρ) / (ε*T)^(3/2), converts to log10 base
    double epsT = eps * TK;
    double A = 1.8246e6 * Math.sqrt(rho) / Math.pow(epsT, 1.5);
    return A;
  }

  /**
   * Estimates the free CO3 2- concentration from the free HCO3- concentration and pH.
   *
   * <pre>
   * {@code
   *   [CO3 2-] = K2 * [HCO3-] * gamma1 / (a(H+) * gamma2)
   * }
   * </pre>
   *
   * @param cHCO3 free bicarbonate concentration in mol/L
   * @param TK temperature in Kelvin
   * @param gammaMonovalent activity coefficient for monovalent ions
   * @param gammaDivalent activity coefficient for divalent ions
   * @return free carbonate concentration in mol/L
   */
  private double estimateCarbonateFromBicarbonate(double cHCO3, double TK, double gammaMonovalent,
      double gammaDivalent) {
    return calcK2Carbonate(TK) * Math.pow(10, pH) * cHCO3 * gammaMonovalent / gammaDivalent;
  }

  /**
   * Estimate pH from positive CO2 partial pressure and bicarbonate on the dilute-water basis. Plummer and Busenberg
   * (1982), The solubilities of calcite, aragonite and vaterite in CO2-H2O solutions, doi:10.1016/0016-7037(82)90056-4.
   * Use the same log10 KH and K1 functions as the naphthenate screen. The ideal balance is [H+] = K1 KH pCO2 / [HCO3-].
   *
   * <p>
   * KH uses mol/(kg atm), so convert bar to atm. Dividing mg/L by 61017 mg/mol gives mol/L, approximated here as mol/kg
   * water. This screen neglects salting out and CO2 fugacity corrections.
   * </p>
   *
   * @param temperatureK temperature in kelvin
   * @return concentration-based pH estimate
   */
  private double estimatePH(double temperatureK) {
    double logKH = NaphthenatePrecipitationModel.log10HenryConstantCO2(temperatureK);
    double logK1 = NaphthenatePrecipitationModel.log10FirstDissociationConstantCO2(temperatureK);
    double bicarbonateMolPerL = bicarbonateMgL / 61017.0;
    return Math.log10(bicarbonateMolPerL) - logK1 - logKH - Math.log10(co2PartialPressure / 1.01325);
  }

  // --- Solubility Products (Ksp) ---

  /**
   * Applies pressure correction to a solubility product.
   *
   * <p>
   * Uses the partial molar volume change formula: ln(Ksp(P)/Ksp(P0)) = -ΔV°(P-P0)/(R*T) where ΔV° is in cm³/mol, P in
   * bara, R = 83.1446 cm³·bar/(mol·K).
   * </p>
   *
   * @param ksp0 solubility product at 1 atm
   * @param TK temperature in Kelvin
   * @param vDelta molar volume change in cm³/mol
   * @return pressure-corrected Ksp
   */
  private double applyPressureCorrection(double ksp0, double TK, double vDelta) {
    return applyPressureCorrection(ksp0, TK, vDelta, 0.0);
  }

  /**
   * Applies a pressure correction to a solubility product including an optional second-order (compressibility) term.
   *
   * <p>
   * ln(Ksp(P)/Ksp(P0)) = -ΔV°(P-P0)/(R*T) + 0.5*Δκ°*(P-P0)²/(R*T), where ΔV° is the molar volume change (cm³/mol) and
   * Δκ° is the compressibility change (cm³/(mol·bar)). The second-order term is only included when
   * {@link #setSecondOrderPressureCorrection(boolean)} is enabled; this extends the validity of the correction to
   * several hundred bar where the partial molar volume of reaction is no longer pressure-independent.
   * </p>
   *
   * @param ksp0 solubility product at 1 atm
   * @param TK temperature in Kelvin
   * @param vDelta molar volume change in cm³/mol
   * @param dKappa compressibility change in cm³/(mol·bar); ignored when the second-order term is off
   * @return pressure-corrected Ksp
   */
  private double applyPressureCorrection(double ksp0, double TK, double vDelta, double dKappa) {
    if (pressureBara <= 1.013 || Math.abs(vDelta) < 1e-10) {
      return ksp0;
    }
    double R_cm3bar = 83.1446;
    double deltaP = pressureBara - 1.01325;
    double lnCorr = -vDelta * deltaP / (R_cm3bar * TK);
    if (secondOrderPressure && Math.abs(dKappa) > 1e-12) {
      lnCorr += 0.5 * dKappa * deltaP * deltaP / (R_cm3bar * TK);
    }
    return ksp0 * Math.exp(lnCorr);
  }

  /**
   * Calculates calcite (CaCO3) solubility product.
   *
   * <p>
   * Based on Plummer and Busenberg (1982): log10(Ksp) = -171.9065 - 0.077993*T + 2839.319/T + 71.595*log10(T)
   * </p>
   *
   * @param TK temperature in Kelvin
   * @return Ksp in (mol/L)^2
   */
  private double calciteKsp(double TK) {
    double logKsp = -171.9065 - 0.077993 * TK + 2839.319 / TK + 71.595 * Math.log10(TK);
    return applyPressureCorrection(Math.pow(10, logKsp), TK, -58.4, -8.0e-3);
  }

  /**
   * Calculates barite (BaSO4) solubility product.
   *
   * <p>
   * Simplified temperature dependence: log10(Ksp) = -9.97 - 0.003 * (T - 298.15)
   * </p>
   *
   * @param TK temperature in Kelvin
   * @return Ksp in (mol/L)^2
   */
  private double bariteKsp(double TK) {
    // Monnin (1999): log10(Ksp) = 136.035 - 7680.41/T - 48.595*log10(T)
    double logKsp = 136.035 - 7680.41 / TK - 48.595 * Math.log10(TK);
    return applyPressureCorrection(Math.pow(10, logKsp), TK, -46.4, -6.0e-3);
  }

  /**
   * Calculates the celestite (SrSO4) activity product using the 10 to 90 C fit of Reardon and Armstrong (1987), DOI
   * 10.1016/0016-7037(87)90007-X. Values outside that interval extrapolate the temperature correlation.
   *
   * @param TK temperature in Kelvin
   * @return Ksp in (mol/L)^2
   */
  private double celestiteKsp(double TK) {
    double pKsp = -35.3106 + 0.00422837 * TK + 318312.0 / (TK * TK) + 14.99586 * Math.log10(TK);
    return applyPressureCorrection(Math.pow(10.0, -pKsp), TK, -47.0, -6.5e-3);
  }

  /**
   * Calculates anhydrite (CaSO4) solubility product.
   *
   * @param TK temperature in Kelvin
   * @return Ksp in (mol/L)^2
   */
  private double anhydriteKsp(double TK) {
    double lnKsp = -19966.8 / TK + 454.860 + Math.log(TK) * -69.840;
    return applyPressureCorrection(Math.exp(lnKsp), TK, -52.4, -7.0e-3);
  }

  /**
   * Calculates siderite (FeCO3) solubility product.
   *
   * @param TK temperature in Kelvin
   * @return Ksp in (mol/L)^2
   */
  private double sideriteKsp(double TK) {
    // Greenberg & Tomson (1992): log10(Ksp) = -59.3498 - 0.041377*T - 2.1963/T + 24.5724*log10(T)
    // (gives log10 Ksp = -10.89 at 25 C, matching published siderite solubility).
    double logKsp = -59.3498 - 0.041377 * TK - 2.1963 / TK + 24.5724 * Math.log10(TK);
    return applyPressureCorrection(Math.pow(10, logKsp), TK, -52.9, -7.5e-3);
  }

  // --- Carbonate Equilibrium Constants ---

  /**
   * Calculates the second dissociation constant of carbonic acid.
   *
   * @param TK temperature in Kelvin
   * @return K2 in mol/L
   */
  private double calcK2Carbonate(double TK) {
    double logK2 = -107.8871 - 0.03252849 * TK + 5151.79 / TK + 38.92561 * Math.log10(TK) - 563713.9 / (TK * TK);
    return Math.pow(10, logK2);
  }

  // --- Accessors for the multi-mineral scale equilibrium solver ---

  /**
   * Enables or disables the second-order (compressibility) term in the Ksp pressure correction.
   *
   * @param enabled true to include the compressibility term (better at several hundred bar)
   */
  public void setSecondOrderPressureCorrection(boolean enabled) {
    this.secondOrderPressure = enabled;
    this.calculated = false;
  }

  /**
   * Returns the temperature in Kelvin.
   *
   * @return temperature in Kelvin
   */
  public double getTemperatureKelvin() {
    return temperatureC + 273.15;
  }

  /**
   * Returns the absolute brine pressure.
   *
   * @return pressure in bar absolute
   */
  public double getPressureBara() {
    return pressureBara;
  }

  /**
   * Returns total analytical calcium before ion pairing.
   *
   * @return calcium concentration in moles per liter
   */
  public double getTotalCalciumMolPerL() {
    return calciumMgL / 40078.0;
  }

  /**
   * Returns total analytical magnesium before speciation.
   *
   * @return magnesium concentration in moles per liter
   */
  public double getTotalMagnesiumMolPerL() {
    return magnesiumMgL / 24305.0;
  }

  /**
   * Returns the prescribed pH for a fixed hydrogen-activity calculation.
   *
   * @return configured pH
   * @throws IllegalStateException if the CO2-based automatic pH estimate is selected
   */
  public double getFixedPH() {
    if (autoCalcPH) {
      throw new IllegalStateException("Use setPH to prescribe hydrogen activity for reactive brine equilibrium");
    }
    return pH;
  }

  /**
   * Returns total analytical sulfate before ion pairing.
   *
   * @return sulfate concentration in moles per liter
   */
  public double getTotalSulphateMolPerL() {
    return sulphateMgL / 96060.0;
  }

  /**
   * Checks whether the analytical brine contains species outside the chloride-sulfate screen.
   *
   * @return true if the brine contains magnesium, iron, bicarbonate, or dissolved carbon dioxide
   */
  boolean hasNonSulfateBrineSolutes() {
    return magnesiumMgL != 0.0 || ironMgL != 0.0 || bicarbonateMgL != 0.0 || co2PartialPressure != 0.0;
  }

  /**
   * Returns the COMPSALT CaSO4_G dissolution constant for gypsum at the current state. The saturation product is the
   * two molality-reference ion activities times squared pure-liquid-reference water activity. The water terms belong in
   * the activity product once.
   *
   * @return gypsum thermodynamic solubility product
   */
  public double getKspGypsum() {
    double t = getTemperatureKelvin();
    double lnKsp = -26309.9 / t + 815.978 - 138.361 * Math.log(t) + 0.167863 * t + 18.6143 / (t * t);
    return applyPressureCorrection(Math.exp(lnKsp), t, -33.0);
  }

  /**
   * Returns the anhydrite constant thermodynamically paired with {@link #getKspGypsum()}. At one atmosphere the ratio
   * K(anhydrite)/K(gypsum) is exp(deltaG(dehydration)/(RT)). The deltaG expression is the calorimetric function of
   * Robie et al. (1989) as tabulated in Voigt and Freyer (2023), Eq. 21, DOI 10.3389/fnuen.2023.1208582. Pressure
   * extrapolation uses the difference between the registered COMPSALT reaction volumes (-52.4 and -33.0 cm3/mol). The
   * historical standalone anhydrite estimate remains available in {@link #getKspAnhydrite()}.
   *
   * @return paired anhydrite molality-reference solubility product
   */
  public double getKspCalciumSulfateAnhydrite() {
    double t = getTemperatureKelvin();
    double dehydrationJPerMol = -11216.0 + 0.099 * t * t - 123.69 * t * Math.log(t) + 715.9 * t;
    double ratioAtOneAtm = Math.exp(dehydrationJPerMol / (8.314462618 * t));
    return getKspGypsum() * applyPressureCorrection(ratioAtOneAtm, t, -19.4);
  }

  /**
   * Returns the pressure/temperature-corrected calcite (CaCO3) solubility product.
   *
   * @return Ksp in (mol/L)^2
   */
  public double getKspCalcite() {
    return calciteKsp(getTemperatureKelvin());
  }

  /**
   * Returns the pressure/temperature-corrected barite (BaSO4) solubility product.
   *
   * @return Ksp in (mol/L)^2
   */
  public double getKspBarite() {
    return bariteKsp(getTemperatureKelvin());
  }

  /**
   * Returns the pressure/temperature-corrected celestite (SrSO4) solubility product.
   *
   * @return Ksp in (mol/L)^2
   */
  public double getKspCelestite() {
    return celestiteKsp(getTemperatureKelvin());
  }

  /**
   * Returns the pressure/temperature-corrected anhydrite (CaSO4) solubility product.
   *
   * @return Ksp in (mol/L)^2
   */
  public double getKspAnhydrite() {
    return anhydriteKsp(getTemperatureKelvin());
  }

  /**
   * Returns the pressure/temperature-corrected siderite (FeCO3) solubility product.
   *
   * @return Ksp in (mol/L)^2
   */
  public double getKspSiderite() {
    return sideriteKsp(getTemperatureKelvin());
  }

  /**
   * Returns the divalent-ion activity coefficient from the Davies equation at the current conditions.
   *
   * @return activity coefficient of a divalent ion
   */
  public double getDivalentActivityCoefficient() {
    return calculateActivityCoefficient(2, estimateIonicStrength());
  }

  /**
   * Returns the ionic strength estimated from total dissolved solids.
   *
   * @return ionic strength in mol/L
   */
  public double getIonicStrengthMolPerL() {
    return estimateIonicStrength();
  }

  /**
   * Returns the Debye-Hückel A parameter (log10 units) at the current temperature.
   *
   * @return Debye-Hückel A parameter
   */
  public double getDebyeHuckelAParameter() {
    return debyeHuckelA(getTemperatureKelvin());
  }

  /**
   * Returns the free (ion-pairing corrected) calcium concentration in mol/L.
   *
   * @return free calcium concentration in mol/L
   */
  public double getFreeCalciumMolPerL() {
    if (!calculated) {
      calculate();
    }
    return freeCaMolL;
  }

  /**
   * Returns the free (ion-pairing corrected) sulphate concentration in mol/L.
   *
   * @return free sulphate concentration in mol/L
   */
  public double getFreeSulphateMolPerL() {
    if (!calculated) {
      calculate();
    }
    return freeSO4MolL;
  }

  /**
   * Returns the free (ion-pairing corrected) carbonate concentration in mol/L.
   *
   * @return free carbonate concentration in mol/L
   */
  public double getFreeCarbonateMolPerL() {
    if (!calculated) {
      calculate();
    }
    return freeCO3MolL;
  }

  /**
   * Returns the total barium concentration in mol/L.
   *
   * @return total barium concentration in mol/L
   */
  public double getTotalBariumMolPerL() {
    return bariumMgL / 137327.0;
  }

  /**
   * Returns the total strontium concentration in mol/L.
   *
   * @return total strontium concentration in mol/L
   */
  public double getTotalStrontiumMolPerL() {
    return strontiumMgL / 87620.0;
  }

  /**
   * Returns the total iron (Fe2+) concentration in mol/L.
   *
   * @return total iron concentration in mol/L
   */
  public double getTotalIronMolPerL() {
    return ironMgL / 55845.0;
  }

  /**
   * Returns the analytical sodium concentration in mol/L.
   *
   * @return sodium concentration in mol/L
   */
  public double getTotalSodiumMolPerL() {
    return sodiumMgL / 22989.77;
  }

  /**
   * Returns the configured total dissolved solids concentration.
   *
   * @return total dissolved solids in mg/L
   */
  public double getTotalDissolvedSolidsMgPerL() {
    return tdsMgL;
  }

  // --- Getters ---

  /**
   * Returns the CaCO3 saturation index.
   *
   * @return SI value; positive means scaling tendency
   */
  public double getCaCO3SaturationIndex() {
    if (!calculated) {
      calculate();
    }
    return siCaCO3;
  }

  /**
   * Returns the BaSO4 saturation index.
   *
   * @return SI value; positive means scaling tendency, negative infinity if a required ion is absent
   */
  public double getBaSO4SaturationIndex() {
    if (!calculated) {
      calculate();
    }
    return siBaSO4;
  }

  /**
   * Returns the SrSO4 saturation index.
   *
   * @return SI value; positive means scaling tendency, negative infinity if a required ion is absent
   */
  public double getSrSO4SaturationIndex() {
    if (!calculated) {
      calculate();
    }
    return siSrSO4;
  }

  /**
   * Returns the CaSO4 saturation index.
   *
   * @return SI value; positive means scaling tendency
   */
  public double getCaSO4SaturationIndex() {
    if (!calculated) {
      calculate();
    }
    return siCaSO4;
  }

  /**
   * Returns the FeCO3 saturation index.
   *
   * @return SI value; positive means scaling tendency, negative infinity if a required ion is absent
   */
  public double getFeCO3SaturationIndex() {
    if (!calculated) {
      calculate();
    }
    return siFeCO3;
  }

  /**
   * Returns a list of scale types that show positive saturation index.
   *
   * @return list of scale types at risk
   */
  public List<String> getScaleRisks() {
    if (!calculated) {
      calculate();
    }
    List<String> risks = new ArrayList<String>();
    if (!Double.isNaN(siCaCO3) && siCaCO3 > 0) {
      risks.add(String.format("CaCO3 (calcite): SI=%.2f", siCaCO3));
    }
    if (!Double.isNaN(siBaSO4) && siBaSO4 > 0) {
      risks.add(String.format("BaSO4 (barite): SI=%.2f", siBaSO4));
    }
    if (!Double.isNaN(siSrSO4) && siSrSO4 > 0) {
      risks.add(String.format("SrSO4 (celestite): SI=%.2f", siSrSO4));
    }
    if (!Double.isNaN(siCaSO4) && siCaSO4 > 0) {
      risks.add(String.format("CaSO4 (anhydrite/gypsum): SI=%.2f", siCaSO4));
    }
    if (!Double.isNaN(siFeCO3) && siFeCO3 > 0) {
      risks.add(String.format("FeCO3 (siderite): SI=%.2f", siFeCO3));
    }
    return risks;
  }

  /**
   * Returns whether any scale type shows supersaturation.
   *
   * @return true if any SI is greater than 0
   */
  public boolean hasScalingRisk() {
    return !getScaleRisks().isEmpty();
  }

  /**
   * Describes the legacy aqueous stage shared by the standalone and competing-mineral screens.
   *
   * @param conditions reporting map to populate
   */
  void describeScreeningSpeciation(Map<String, Object> conditions) {
    String model = getActivityModelName();
    boolean dilute = "DAVIES".equals(model);
    String source = Double.isNaN(givenIonicStrength) ? "estimated from TDS / 40000" : "from the water analysis";
    conditions.put("aqueousSpeciation", dilute ? "LEGACY_FROZEN_ION_PAIRS" : "TOTAL_IONS");
    conditions.put("associationActivityConvention", dilute ? "Davies, ionic strength " + source
        : "Pitzer with the PHREEQC parameters, without separate ion pairs. Ionic strength " + source);
    conditions.put("associationApplicability", dilute ? "DILUTE_SCREEN" : model);
    if (saltyWater != null) {
      conditions.put("chlorideFromBalance_mgL", saltyWater.getChlorideMgPerL());
      conditions.put("addedSodiumChloride_mgL", saltyWater.getAddedSodiumChlorideMgPerL());
      conditions.put("solvent_kgL", saltyWater.getSolventKgPerL());
      conditions.put("waterActivity", saltyWater.getWaterActivity());
    }
    conditions.put("concentrationBasis", "analytical mg/L and free mol/L solution");
    conditions.put("standardState", "screening activities use mol/L as the numerical concentration standard");
  }

  /**
   * Returns a comprehensive JSON report.
   *
   * @return JSON string
   */
  public String toJson() {
    if (!calculated) {
      calculate();
    }

    Map<String, Object> result = new LinkedHashMap<String, Object>();

    // Water chemistry
    Map<String, Object> chemistry = new LinkedHashMap<String, Object>();
    chemistry.put("calcium_mgL", calciumMgL);
    chemistry.put("barium_mgL", bariumMgL);
    chemistry.put("strontium_mgL", strontiumMgL);
    chemistry.put("iron_mgL", ironMgL);
    chemistry.put("magnesium_mgL", magnesiumMgL);
    chemistry.put("sodium_mgL", sodiumMgL);
    chemistry.put("bicarbonate_mgL", bicarbonateMgL);
    chemistry.put("sulphate_mgL", sulphateMgL);
    chemistry.put("TDS_mgL", tdsMgL);
    chemistry.put("pH", pH);
    result.put("waterChemistry", chemistry);

    // Conditions
    Map<String, Object> cond = new LinkedHashMap<String, Object>();
    cond.put("temperature_C", temperatureC);
    cond.put("pressure_bara", pressureBara);
    cond.put("co2PartialPressure_bar", co2PartialPressure);
    cond.put("ionicStrength_molL", estimateIonicStrength());
    describeScreeningSpeciation(cond);
    cond.put("mineralActivityConvention", getActivityModelName());
    result.put("conditions", cond);

    // Saturation indices
    Map<String, Object> indices = new LinkedHashMap<String, Object>();
    addSI(indices, "CaCO3_calcite", siCaCO3);
    addSI(indices, "BaSO4_barite", siBaSO4);
    addSI(indices, "SrSO4_celestite", siSrSO4);
    addSI(indices, "CaSO4_anhydrite", siCaSO4);
    addSI(indices, "FeCO3_siderite", siFeCO3);
    result.put("saturationIndices", indices);

    // Risk summary
    result.put("scaleRisks", getScaleRisks());
    result.put("hasScalingRisk", hasScalingRisk());

    Gson gson = new GsonBuilder().serializeSpecialFloatingPointValues().setPrettyPrinting().create();
    return gson.toJson(result);
  }

  /**
   * Adds a saturation index entry to a map.
   *
   * @param map target map
   * @param name scale type name
   * @param si saturation index value
   */
  private void addSI(Map<String, Object> map, String name, double si) {
    Map<String, Object> entry = new LinkedHashMap<String, Object>();
    boolean absent = si == Double.NEGATIVE_INFINITY;
    entry.put("ionAbsent", absent);
    if (absent)
      entry.put("warning",
          "A required ion has zero analytical concentration. SI approaches minus infinity. Verify zero versus unmeasured.");
    entry.put("SI", Double.isFinite(si) ? si : "N/A");
    entry.put("tendency", Double.isNaN(si) ? "N/A" : (si > 0.5 ? "High" : (si > 0 ? "Moderate" : "None")));
    map.put(name, entry);
  }

  /**
   * Extracts measured species inventories in mg/L of solution from a solved aqueous phase. Missing species are omitted,
   * not inferred. Free species do not include dissolved complexes.
   *
   * @param fluid solved water-bearing fluid
   * @return species concentrations keyed by NeqSim component name
   */
  public static Map<String, Double> aqueousSpeciesMgL(neqsim.thermo.system.SystemInterface fluid) {
    if (!fluid.hasPhaseType("aqueous"))
      throw new IllegalArgumentException("No aqueous phase");
    neqsim.thermo.phase.PhaseInterface phase = fluid.getPhase("aqueous");
    double litres = phase.getCorrectedVolume() * 1000;
    if (!Double.isFinite(litres) || litres <= 0)
      throw new IllegalArgumentException("Missing aqueous volume");
    Map<String, Double> values = new LinkedHashMap<String, Double>();
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      neqsim.thermo.component.ComponentInterface species = phase.getComponent(i);
      values.put(species.getComponentName(), species.getNumberOfMolesInPhase() * species.getMolarMass() * 1e6 / litres);
    }
    return values;
  }
}
