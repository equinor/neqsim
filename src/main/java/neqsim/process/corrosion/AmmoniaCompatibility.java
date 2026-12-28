package neqsim.process.corrosion;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Ammonia compatibility assessment for materials in ammonia service.
 *
 * <p>
 * Evaluates material suitability for anhydrous ammonia, aqueous ammonia, and ammonia as a hydrogen carrier. Covers SCC
 * of carbon steel in anhydrous NH3, copper alloy incompatibility, and temperature/stress limits.
 * </p>
 *
 * <h2>Key Failure Mechanisms</h2>
 * <ul>
 * <li>SCC of carbon steel in anhydrous NH3. Oxygen (air) causes it, and at least 0.2 wt% water inhibits it</li>
 * <li>Copper and copper alloy dissolution and SCC in ammonia environments</li>
 * <li>Nitridation at elevated temperatures (&gt;300°C)</li>
 * <li>Caustic embrittlement in concentrated aqueous NH3</li>
 * </ul>
 *
 * <p>
 * The IGC Code, 17.12, asks for at least 0.1 wt% water as one of its measures, and advises less than 2.5 ppm by weight
 * dissolved oxygen. 49 CFR 173.315 asks for at least 0.2 wt% water for quenched and tempered steel. The class uses 0.2
 * wt% and 2.5 ppm. Water protects the steel in contact with the liquid. It may not protect the vapor space.
 * </p>
 *
 * <h2>Standards</h2>
 *
 * <table>
 * <caption>Standards for ammonia service assessment</caption>
 * <tr>
 * <th>Standard</th>
 * <th>Scope</th>
 * </tr>
 * <tr>
 * <td>CGA G-2</td>
 * <td>Anhydrous ammonia hose connections</td>
 * </tr>
 * <tr>
 * <td>CGA G-2.1</td>
 * <td>Safety requirements for ammonia storage</td>
 * </tr>
 * <tr>
 * <td>ASME B31.3</td>
 * <td>Process piping — ammonia service</td>
 * </tr>
 * <tr>
 * <td>IGC Code</td>
 * <td>Gas carriers — ammonia compatibility</td>
 * </tr>
 * <tr>
 * <td>49 CFR 173.315</td>
 * <td>DOT requirements — anhydrous ammonia</td>
 * </tr>
 * <tr>
 * <td>API 660</td>
 * <td>Shell-and-tube HX — ammonia considerations</td>
 * </tr>
 * </table>
 *
 * @author ESOL
 * @version 1.0
 */
public class AmmoniaCompatibility implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1009L;

  /** Lowest water content for quenched and tempered steel in 49 CFR 173.315, in wt%. */
  private static final double DEFAULT_REQUIRED_WATER = 0.2;

  /** Highest advised dissolved oxygen in the IGC Code, 17.12, in ppm by weight. */
  private static final double MAX_DISSOLVED_O2_PPM = 2.5;

  // ─── Input Parameters ───────────────────────────────────

  /** Temperature in Celsius. */
  private double temperatureC = 25.0;

  /** Pressure in bara. */
  private double pressureBara = 10.0;

  /** Ammonia concentration in wt%. */
  private double nh3ConcentrationWtPct = 99.5;

  /** Whether this is anhydrous ammonia service. */
  private boolean anhydrous = true;

  /** Water content in wt%, NaN when it is not known. */
  private double waterContentWtPct = Double.NaN;

  /** Dissolved oxygen in ppm by weight, NaN when it is not known. */
  private double dissolvedO2Ppm = Double.NaN;

  /** Lowest water content that inhibits SCC in wt%. */
  private double requiredWaterWtPct = DEFAULT_REQUIRED_WATER;

  /** Material type. */
  private String materialType = "Carbon steel";

  /** Applied stress as fraction of yield. */
  private double stressRatio = 0.8;

  /** Whether PWHT has been applied. */
  private boolean pwhtApplied = false;

  /** Hardness in HRC. */
  private double hardnessHRC = 20.0;

  // ─── Results ────────────────────────────────────────────

  /** Whether material is compatible. */
  private boolean compatible = true;

  /** Risk level. */
  private String riskLevel = "";

  /** Primary failure mechanism. */
  private String primaryMechanism = "";

  /** Whether there is enough water to inhibit SCC, or none is needed. */
  private boolean waterInhibitorAdequate = true;

  /** Whether the dissolved oxygen is low enough, or does not matter. */
  private boolean oxygenAcceptable = true;

  /** Inputs that are needed for the assessment and are not given. */
  private List<String> missingInputs = new ArrayList<String>();

  /** Maximum allowable temperature for material. */
  private double maxAllowableTempC = 0.0;

  /** Maximum allowable hardness. */
  private double maxAllowableHRC = 0.0;

  /** Recommended material. */
  private String recommendedMaterial = "";

  /** Notes. */
  private List<String> notes = new ArrayList<String>();

  /** Evaluated flag. */
  private boolean evaluated = false;

  /**
   * Default constructor.
   */
  public AmmoniaCompatibility() {
  }

  // ─── Setters ────────────────────────────────────────────

  /**
   * Sets temperature.
   *
   * @param tempC temperature in Celsius
   */
  public void setTemperatureC(double tempC) {
    this.temperatureC = tempC;
  }

  /**
   * Sets pressure.
   *
   * @param bara pressure in bara
   */
  public void setPressureBara(double bara) {
    this.pressureBara = bara;
  }

  /**
   * Sets NH3 concentration.
   *
   * @param wtPct NH3 weight percent
   */
  public void setNh3ConcentrationWtPct(double wtPct) {
    this.nh3ConcentrationWtPct = wtPct;
  }

  /**
   * Sets anhydrous flag.
   *
   * @param anhydrous true for anhydrous ammonia
   */
  public void setAnhydrous(boolean anhydrous) {
    this.anhydrous = anhydrous;
  }

  /**
   * Sets water content. It is needed for carbon steel in anhydrous ammonia.
   *
   * @param wtPct water in wt%
   */
  public void setWaterContentWtPct(double wtPct) {
    this.waterContentWtPct = wtPct;
  }

  /**
   * Sets the lowest water content that is accepted as inhibitor.
   *
   * @param wtPct water in wt%, default 0.2. The IGC Code uses 0.1
   * @throws IllegalArgumentException if the value is not above zero
   */
  public void setRequiredWaterWtPct(double wtPct) {
    if (!(wtPct > 0.0)) {
      throw new IllegalArgumentException("The required water content must be above zero, not " + wtPct);
    }
    this.requiredWaterWtPct = wtPct;
  }

  /**
   * Sets the dissolved oxygen in the ammonia.
   *
   * @param ppm oxygen in ppm by weight
   */
  public void setDissolvedO2Ppm(double ppm) {
    this.dissolvedO2Ppm = ppm;
  }

  /**
   * Sets the dissolved oxygen in the ammonia.
   *
   * @param wtPct O2 in wt%
   * @deprecated oxygen is not an inhibitor, it causes the cracking. Use {@link #setDissolvedO2Ppm(double)}
   */
  @Deprecated
  public void setO2InhibitorWtPct(double wtPct) {
    setDissolvedO2Ppm(wtPct * 1.0e4);
  }

  /**
   * Sets material type.
   *
   * @param type material type string
   */
  public void setMaterialType(String type) {
    this.materialType = type;
  }

  /**
   * Sets stress ratio. It is kept with the input, and is not used in the rating.
   *
   * @param ratio stress as fraction of yield (0-1)
   */
  public void setStressRatio(double ratio) {
    this.stressRatio = ratio;
  }

  /**
   * Sets PWHT flag.
   *
   * @param applied true if PWHT applied
   */
  public void setPwhtApplied(boolean applied) {
    this.pwhtApplied = applied;
  }

  /**
   * Sets hardness.
   *
   * @param hrc hardness in HRC
   */
  public void setHardnessHRC(double hrc) {
    this.hardnessHRC = hrc;
  }

  // ─── Evaluation ─────────────────────────────────────────

  /**
   * Performs ammonia compatibility assessment.
   */
  public void evaluate() {
    notes.clear();
    missingInputs.clear();
    waterInhibitorAdequate = true;
    oxygenAcceptable = true;

    String upperType = materialType.toUpperCase().trim();

    if (upperType.contains("COPPER") || upperType.contains("BRASS") || upperType.contains("BRONZE")
        || upperType.contains("CU")) {
      evaluateCopperAlloy();
    } else if (upperType.contains("316") || upperType.contains("304") || upperType.contains("AUSTENITIC")) {
      evaluateAusteniticSS();
    } else if (upperType.contains("22CR") || upperType.contains("DUPLEX")) {
      evaluateDuplexSS();
    } else if (upperType.contains("625") || upperType.contains("C276") || upperType.contains("C-276")
        || upperType.contains("NICKEL")) {
      evaluateNickelAlloy();
    } else {
      evaluateCarbonSteel();
    }

    if (temperatureC > 300.0 && !upperType.contains("625") && !upperType.contains("C276")
        && !upperType.contains("C-276")) {
      notes.add("WARNING: Nitridation risk at T > 300°C. "
          + "Consider alloy 625 or specialized nitridation-resistant material.");
      if (primaryMechanism.isEmpty()) {
        primaryMechanism = "Nitridation";
      }
    }

    evaluated = true;
  }

  /**
   * Evaluates carbon steel in ammonia service.
   */
  private void evaluateCarbonSteel() {
    maxAllowableTempC = 150.0;
    maxAllowableHRC = 22.0;

    if (anhydrous) {
      evaluateCarbonSteelAnhydrous();
    } else {
      evaluateCarbonSteelAqueous();
    }
  }

  /**
   * Evaluates CS in anhydrous NH3 — SCC is the primary concern.
   */
  private void evaluateCarbonSteelAnhydrous() {
    primaryMechanism = "SCC (anhydrous ammonia)";

    boolean waterKnown = Double.isFinite(waterContentWtPct);
    boolean oxygenKnown = Double.isFinite(dissolvedO2Ppm);
    waterInhibitorAdequate = waterKnown && waterContentWtPct >= requiredWaterWtPct;
    oxygenAcceptable = !oxygenKnown || dissolvedO2Ppm <= MAX_DISSOLVED_O2_PPM;
    if (!waterKnown) {
      missingInputs.add("water content");
    }
    if (!oxygenKnown) {
      missingInputs.add("dissolved oxygen");
    }

    boolean hardnessOk = hardnessHRC <= maxAllowableHRC;
    boolean tempOk = temperatureC <= maxAllowableTempC;

    if (waterKnown && !waterInhibitorAdequate || !oxygenAcceptable) {
      compatible = false;
      riskLevel = "Very High";
      if (waterKnown && !waterInhibitorAdequate) {
        notes.add("CRITICAL: carbon steel in anhydrous NH3 needs at least " + requiredWaterWtPct
            + " wt% water to inhibit SCC. Current: " + waterContentWtPct + " wt%.");
      }
      if (!oxygenAcceptable) {
        notes.add(
            "CRITICAL: oxygen causes SCC in anhydrous NH3. Keep dissolved oxygen at or below " + MAX_DISSOLVED_O2_PPM
                + " ppm by weight, and purge air before filling. Current: " + dissolvedO2Ppm + " ppm.");
      }
    } else if (!waterKnown) {
      compatible = false;
      riskLevel = "High";
      notes.add("The water content is not given. At least " + requiredWaterWtPct + " wt% is needed to inhibit SCC.");
    } else if (!hardnessOk) {
      compatible = false;
      riskLevel = "High";
      notes.add("Hardness " + hardnessHRC + " HRC exceeds " + maxAllowableHRC + " HRC limit for NH3 SCC resistance.");
    } else if (!tempOk) {
      compatible = false;
      riskLevel = "High";
      notes.add("Temperature " + temperatureC + "°C exceeds " + maxAllowableTempC + "°C limit.");
    } else if (!pwhtApplied) {
      compatible = true;
      riskLevel = "High";
      notes.add(
          "PWHT strongly recommended for CS in anhydrous NH3 to reduce " + "residual stress and SCC susceptibility.");
    } else {
      compatible = true;
      riskLevel = oxygenKnown ? "Low" : "Medium";
    }
    if (!oxygenKnown) {
      notes.add("The dissolved oxygen is not given. Confirm that it is at or below " + MAX_DISSOLVED_O2_PPM
          + " ppm by weight.");
    }
    if (compatible) {
      notes.add("Water protects the steel in contact with the liquid. It may not protect the vapor space.");
    }

    recommendedMaterial = compatible
        ? "Carbon steel with at least " + requiredWaterWtPct + " wt% water, low oxygen and PWHT"
        : "Carbon steel with enough water, low oxygen and PWHT, or 316L stainless steel (immune to NH3 SCC)";
  }

  /**
   * Evaluates CS in aqueous NH3.
   */
  private void evaluateCarbonSteelAqueous() {
    primaryMechanism = "General corrosion / alkaline SCC";

    if (nh3ConcentrationWtPct > 25.0 && temperatureC > 60.0) {
      compatible = false;
      riskLevel = "High";
      notes.add("Concentrated aqueous NH3 at elevated temperature — " + "caustic embrittlement risk.");
      recommendedMaterial = "316L stainless steel";
    } else {
      compatible = true;
      riskLevel = "Low";
      notes.add("Aqueous ammonia at moderate concentration — CS acceptable.");
      recommendedMaterial = "Carbon steel";
    }
  }

  /**
   * Evaluates copper alloy — NEVER compatible with ammonia.
   */
  private void evaluateCopperAlloy() {
    compatible = false;
    riskLevel = "Very High";
    primaryMechanism = "SCC + dissolution (copper-ammonia complex)";
    maxAllowableTempC = -273.15; // Not allowed at any temperature
    maxAllowableHRC = 0;
    recommendedMaterial = "316L stainless steel or carbon steel";
    notes.add("PROHIBITED: Copper and copper alloys are incompatible with ammonia. "
        + "NH3 forms soluble copper-ammine complexes causing rapid dissolution and SCC. "
        + "Replace with stainless steel or carbon steel.");
  }

  /**
   * Evaluates austenitic SS — generally excellent in NH3.
   */
  private void evaluateAusteniticSS() {
    compatible = true;
    riskLevel = "Low";
    primaryMechanism = "None (immune to NH3 SCC)";
    maxAllowableTempC = 400.0;
    maxAllowableHRC = 35.0;
    recommendedMaterial = materialType;
    notes.add("Austenitic stainless steel is immune to ammonia SCC and " + "is an excellent choice for NH3 service.");

    if (temperatureC > 400.0) {
      compatible = false;
      riskLevel = "Medium";
      notes.add("Above 400°C — nitridation/sensitization concern.");
    }
  }

  /**
   * Evaluates duplex SS.
   */
  private void evaluateDuplexSS() {
    compatible = true;
    riskLevel = "Low";
    primaryMechanism = "None";
    maxAllowableTempC = 300.0;
    maxAllowableHRC = 32.0;
    recommendedMaterial = materialType;
    notes.add("Duplex SS is suitable for ammonia service up to 300°C.");

    if (temperatureC > 300.0) {
      compatible = false;
      riskLevel = "Medium";
      notes.add("475°C embrittlement concerns for duplex above 300°C.");
    }
  }

  /**
   * Evaluates nickel alloy — best choice for high-temp NH3.
   */
  private void evaluateNickelAlloy() {
    compatible = true;
    riskLevel = "Low";
    primaryMechanism = "None";
    maxAllowableTempC = 600.0;
    maxAllowableHRC = 40.0;
    recommendedMaterial = materialType;
    notes.add("Nickel alloys provide excellent ammonia compatibility " + "including high-temperature service.");
  }

  // ─── Getters ────────────────────────────────────────────

  /**
   * Checks if material is compatible.
   *
   * @return true if compatible
   */
  public boolean isCompatible() {
    return compatible;
  }

  /**
   * Gets risk level.
   *
   * @return risk level string
   */
  public String getRiskLevel() {
    return riskLevel;
  }

  /**
   * Gets primary failure mechanism.
   *
   * @return mechanism description
   */
  public String getPrimaryMechanism() {
    return primaryMechanism;
  }

  /**
   * Checks if there is enough water to inhibit SCC of carbon steel in anhydrous ammonia.
   *
   * @return true if there is enough water, or none is needed for the material and service
   */
  public boolean isWaterInhibitorAdequate() {
    return waterInhibitorAdequate;
  }

  /**
   * Checks if the dissolved oxygen is low enough.
   *
   * @return false when it is above 2.5 ppm for carbon steel in anhydrous ammonia. An unknown content gives true, and is
   * in {@link #getMissingInputs()}
   */
  public boolean isOxygenAcceptable() {
    return oxygenAcceptable;
  }

  /**
   * Gets the lowest accepted water content for carbon steel in anhydrous ammonia.
   *
   * @return water in wt%
   */
  public double getRequiredWaterWtPct() {
    return requiredWaterWtPct;
  }

  /**
   * Gets the highest accepted dissolved oxygen for carbon steel in anhydrous ammonia.
   *
   * @return oxygen in ppm by weight
   */
  public double getMaxDissolvedO2Ppm() {
    return MAX_DISSOLVED_O2_PPM;
  }

  /**
   * Gets the inputs that the assessment needs and that are not given.
   *
   * @return names of the inputs, empty when nothing is missing
   */
  public List<String> getMissingInputs() {
    return new ArrayList<String>(missingInputs);
  }

  /**
   * Checks if the inhibitor is adequate.
   *
   * @return the same as {@link #isWaterInhibitorAdequate()}
   * @deprecated the inhibitor is water, not oxygen. Use {@link #isWaterInhibitorAdequate()}
   */
  @Deprecated
  public boolean isO2InhibitorAdequate() {
    return waterInhibitorAdequate;
  }

  /**
   * Gets required O2 inhibitor level.
   *
   * @return always 0, since no oxygen is required
   * @deprecated the inhibitor is water, not oxygen. Use {@link #getRequiredWaterWtPct()}
   */
  @Deprecated
  public double getRequiredO2InhibitorWtPct() {
    return 0.0;
  }

  /**
   * Gets max allowable temperature.
   *
   * @return max temp in Celsius
   */
  public double getMaxAllowableTempC() {
    return maxAllowableTempC;
  }

  /**
   * Gets max allowable hardness.
   *
   * @return max HRC
   */
  public double getMaxAllowableHRC() {
    return maxAllowableHRC;
  }

  /**
   * Gets recommended material.
   *
   * @return recommended material string
   */
  public String getRecommendedMaterial() {
    return recommendedMaterial;
  }

  /**
   * Gets notes.
   *
   * @return list of notes
   */
  public List<String> getNotes() {
    return notes;
  }

  /**
   * Converts results to a map.
   *
   * @return ordered map of results
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("standard", "CGA G-2 / CGA G-2.1 / ASME B31.3 / IGC Code");
    map.put("materialType", materialType);
    map.put("anhydrous", anhydrous);
    map.put("nh3Concentration_wtPct", nh3ConcentrationWtPct);
    map.put("temperature_C", temperatureC);
    map.put("pressure_bara", pressureBara);
    map.put("waterContent_wtPct", Double.isFinite(waterContentWtPct) ? waterContentWtPct : null);
    map.put("dissolvedO2_ppm", Double.isFinite(dissolvedO2Ppm) ? dissolvedO2Ppm : null);
    map.put("hardness_HRC", hardnessHRC);
    map.put("pwhtApplied", pwhtApplied);
    map.put("compatible", compatible);
    map.put("riskLevel", riskLevel);
    map.put("primaryMechanism", primaryMechanism);
    map.put("waterInhibitorAdequate", waterInhibitorAdequate);
    map.put("requiredWater_wtPct", requiredWaterWtPct);
    map.put("oxygenAcceptable", oxygenAcceptable);
    map.put("maxDissolvedO2_ppm", MAX_DISSOLVED_O2_PPM);
    map.put("missingInputs", getMissingInputs());
    map.put("maxAllowableTemperature_C", maxAllowableTempC);
    map.put("maxAllowableHardness_HRC", maxAllowableHRC);
    map.put("recommendedMaterial", recommendedMaterial);
    map.put("notes", notes);
    return map;
  }

  /**
   * Converts results to JSON string.
   *
   * @return JSON representation
   */
  public String toJson() {
    Gson gson = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
    return gson.toJson(toMap());
  }
}
