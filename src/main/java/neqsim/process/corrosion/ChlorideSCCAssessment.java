package neqsim.process.corrosion;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import neqsim.process.corrosion.SourServiceLimits.AlloyFamily;

/**
 * Chloride stress corrosion cracking (Cl-SCC) assessment for austenitic and duplex stainless steels.
 *
 * <p>
 * Evaluates whether an alloy is susceptible to chloride-induced SCC based on temperature, chloride concentration, and
 * material type. Each alloy family has a defined temperature-chloride envelope beyond which SCC risk is unacceptable.
 * </p>
 *
 * <p>
 * With dissolved oxygen the limits for 22Cr and 25Cr duplex are at most 100 C and 110 C, and 6Mo has 120 C with and
 * without oxygen. These are the safe limits for the worst conditions offshore in Drugli and Rogne, "Application limits
 * for high alloy stainless steels with respect to chloride stress corrosion cracking". They were found for salt and air
 * on the outside of equipment. Check the final selection against the project standard.
 * </p>
 *
 * <h2>Standards</h2>
 *
 * <table>
 * <caption>Standards for chloride SCC assessment</caption>
 * <tr>
 * <th>Standard</th>
 * <th>Scope</th>
 * </tr>
 * <tr>
 * <td>NORSOK M-001 Rev 6</td>
 * <td>Material selection — Table A-3 temperature limits</td>
 * </tr>
 * <tr>
 * <td>ISO 15156-3</td>
 * <td>CRA limits in sour/chloride environments</td>
 * </tr>
 * <tr>
 * <td>EFC 17</td>
 * <td>CRA guidelines for oilfield service</td>
 * </tr>
 * <tr>
 * <td>MTI Publication 15</td>
 * <td>SCC guidelines for SS</td>
 * </tr>
 * </table>
 *
 * @author ESOL
 * @version 1.0
 * @see NorsokM001MaterialSelection
 */
public class ChlorideSCCAssessment implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1006L;

  /** Highest temperature for 22Cr duplex with oxygen in C. */
  private static final double MAX_DUPLEX_WITH_OXYGEN_C = 100.0;

  /** Highest temperature for 25Cr super duplex with oxygen in C. */
  private static final double MAX_SUPER_DUPLEX_WITH_OXYGEN_C = 110.0;

  /** Highest temperature for 6Mo in C, found with oxygen and used also without it. */
  private static final double MAX_6MO_C = 120.0;

  /** Reduction of the limit for 304 and 316 type steels with oxygen in C. */
  private static final double AUSTENITIC_OXYGEN_REDUCTION_C = 25.0;

  // ─── Input Parameters ───────────────────────────────────

  /** Temperature in degrees Celsius. */
  private double temperatureC = 60.0;

  /** Chloride concentration in mg/L. */
  private double chlorideConcentrationMgL = 0.0;

  /** Material type. */
  private String materialType = "316L";

  /** Applied stress as fraction of yield (0-1). */
  private double stressRatio = 0.8;

  /** Whether dissolved oxygen is present (&gt; 10 ppb). */
  private boolean oxygenPresent = false;

  /** pH of the aqueous phase. */
  private double aqueousPH = 7.0;

  // ─── Results ────────────────────────────────────────────

  /** Whether SCC risk is acceptable. */
  private boolean sccAcceptable = true;

  /** Whether the material has a limit here, or is known not to be susceptible. */
  private boolean assessed = true;

  /** Risk level. */
  private String riskLevel = "";

  /** Maximum allowable temperature for this alloy at the given Cl⁻. */
  private double maxAllowableTemperatureC = 0.0;

  /** Maximum allowable Cl⁻ at the given temperature. */
  private double maxAllowableChlorideMgL = 0.0;

  /** Temperature margin (positive = unsafe). */
  private double temperatureMarginC = 0.0;

  /** Recommended alloy upgrade if current is insufficient. */
  private String recommendedUpgrade = "";

  /** Notes. */
  private List<String> notes = new ArrayList<String>();

  /** Evaluated flag. */
  private boolean evaluated = false;

  /**
   * Default constructor.
   */
  public ChlorideSCCAssessment() {
  }

  // ─── Setters ────────────────────────────────────────────

  /**
   * Sets temperature.
   *
   * @param tempC temperature in degrees Celsius
   */
  public void setTemperatureC(double tempC) {
    this.temperatureC = tempC;
  }

  /**
   * Sets chloride concentration.
   *
   * @param mgL chloride in mg/L
   */
  public void setChlorideConcentrationMgL(double mgL) {
    this.chlorideConcentrationMgL = mgL;
  }

  /**
   * Sets material type.
   *
   * @param type material type (e.g., "316L", "13Cr", "Super 13Cr", "6Mo", "22Cr duplex", "25Cr super duplex", "Alloy
   * 625", "Titanium")
   */
  public void setMaterialType(String type) {
    this.materialType = type;
  }

  /**
   * Sets applied stress ratio.
   *
   * @param ratio stress as fraction of yield (0-1)
   */
  public void setStressRatio(double ratio) {
    this.stressRatio = ratio;
  }

  /**
   * Sets oxygen presence.
   *
   * @param present true if dissolved O2 is present (&gt; 10 ppb)
   */
  public void setOxygenPresent(boolean present) {
    this.oxygenPresent = present;
  }

  /**
   * Sets aqueous pH.
   *
   * @param pH pH value
   */
  public void setAqueousPH(double pH) {
    this.aqueousPH = pH;
  }

  // ─── Evaluation ─────────────────────────────────────────

  /**
   * Performs chloride SCC assessment.
   *
   * <p>
   * The name gives the alloy family, and the family gives the highest temperature at the chloride content. A material
   * without a limit here is not assessed: {@link #isAssessed()} is then false, the limits are NaN, and
   * {@link #isSCCAcceptable()} is false, because nothing shows that the material is suitable.
   * </p>
   */
  public void evaluate() {
    notes.clear();
    assessed = true;
    recommendedUpgrade = "";
    AlloyFamily family = SourServiceLimits.familyOf(materialType);

    if (family == AlloyFamily.TITANIUM) {
      setNotSusceptible("Titanium is resistant to chloride SCC in water. Crevice corrosion is possible above about "
          + "80°C for unalloyed titanium and is not assessed here.");
    } else if (SourServiceLimits.isKnownCarbonOrLowAlloySteel(materialType)) {
      // Chloride SCC is a stainless-steel and nickel-alloy mechanism, so the austenitic limits must not be applied.
      setNotSusceptible("Carbon and low-alloy steels are not susceptible to chloride SCC; assess CO2 corrosion, sour "
          + "cracking (ISO 15156-2) and pitting instead.");
    } else if (family == AlloyFamily.CARBON_STEEL) {
      setNotAssessed("The material name \"" + materialType + "\" is not recognised.");
    } else if (family == AlloyFamily.ALLOY_825 || family == AlloyFamily.ALLOY_904L) {
      setNotAssessed("No verified chloride SCC limit is available here for " + materialType + ".");
    } else {
      assessAgainstLimit(family);
    }
    evaluated = true;
  }

  /**
   * Compares the temperature with the limit of an alloy family.
   *
   * @param family alloy family with a limit
   */
  private void assessAgainstLimit(AlloyFamily family) {
    maxAllowableTemperatureC = maxTemperatureC(family, chlorideConcentrationMgL, oxygenPresent);
    maxAllowableChlorideMgL = maxChlorideMgL(family);
    temperatureMarginC = temperatureC - maxAllowableTemperatureC;
    recommendedUpgrade = findUpgrade(family);
    if (family == AlloyFamily.NICKEL_ALLOY) {
      notes.add("Nickel alloys are essentially immune to chloride SCC.");
    }
    if (family == AlloyFamily.SUPER_13CR) {
      notes.add("Super 13Cr uses the limits of 13Cr, because no chloride limit of its own is verified here.");
    }
    if (oxygenPresent) {
      notes.add(oxygenNote(family));
    }
    determineRisk();
  }

  /**
   * Sets the result for a material that does not get chloride SCC.
   *
   * @param reason explanation for the user
   */
  private void setNotSusceptible(String reason) {
    sccAcceptable = true;
    riskLevel = "Not susceptible";
    clearLimits();
    notes.add(reason);
  }

  /**
   * Sets the result for a material that has no limit here. The limits of another steel are never used instead.
   *
   * @param reason explanation for the user
   */
  private void setNotAssessed(String reason) {
    assessed = false;
    sccAcceptable = false;
    riskLevel = "Not assessed";
    clearLimits();
    notes.add(reason + " Chloride SCC is not assessed. Use the limits of ISO 21457, NORSOK M-001 or the supplier.");
  }

  /** Marks the limits as not available. */
  private void clearLimits() {
    maxAllowableTemperatureC = Double.NaN;
    maxAllowableChlorideMgL = Double.NaN;
    temperatureMarginC = Double.NaN;
  }

  /**
   * Checks whether a material designation is a carbon or low-alloy steel, which is not susceptible to chloride SCC.
   *
   * @param upperType material designation in upper case
   * @return true for carbon and low-alloy steels
   */
  static boolean isCarbonOrLowAlloySteel(String upperType) {
    return SourServiceLimits.isKnownCarbonOrLowAlloySteel(upperType);
  }

  /**
   * Finds the highest temperature of an alloy family. The temperature falls in steps with the chloride content.
   *
   * @param family alloy family
   * @param chlorideMgL chloride in mg/L
   * @param oxygen true when the water has dissolved oxygen
   * @return highest temperature in C, NaN when no limit is available here
   */
  private static double maxTemperatureC(AlloyFamily family, double chlorideMgL, boolean oxygen) {
    switch (family) {
    case NICKEL_ALLOY:
      return 350.0;
    case SUPER_AUSTENITIC_6MO:
      return MAX_6MO_C;
    case SUPER_DUPLEX:
      double superDuplex = chlorideMgL <= 120000 ? 232.0 : 200.0;
      return oxygen ? Math.min(superDuplex, MAX_SUPER_DUPLEX_WITH_OXYGEN_C) : superDuplex;
    case DUPLEX:
      // Per EFC 17 and NORSOK M-001
      double duplex = chlorideMgL <= 50000 ? 232.0 : chlorideMgL <= 120000 ? 200.0 : 150.0;
      return oxygen ? Math.min(duplex, MAX_DUPLEX_WITH_OXYGEN_C) : duplex;
    case MARTENSITIC_13CR:
    case SUPER_13CR:
      return chlorideMgL <= 50000 ? 150.0 : chlorideMgL <= 100000 ? 120.0 : 90.0;
    case AUSTENITIC:
      return maxAusteniticTemperatureC(chlorideMgL) - (oxygen ? AUSTENITIC_OXYGEN_REDUCTION_C : 0.0);
    default:
      return Double.NaN;
    }
  }

  /**
   * Finds the highest temperature of 304 and 316 type steels without oxygen (NORSOK M-001 / MTI).
   *
   * @param chlorideMgL chloride in mg/L
   * @return highest temperature in C
   */
  private static double maxAusteniticTemperatureC(double chlorideMgL) {
    if (chlorideMgL <= 50) {
      return 100.0;
    } else if (chlorideMgL <= 200) {
      return 80.0;
    } else if (chlorideMgL <= 1000) {
      return 60.0;
    } else if (chlorideMgL <= 10000) {
      return 50.0;
    }
    return 40.0;
  }

  /**
   * Finds the highest chloride content at the present temperature.
   *
   * @param family alloy family with a limit
   * @return chloride in mg/L, zero when the temperature is too high with oxygen at any chloride content
   */
  private double maxChlorideMgL(AlloyFamily family) {
    switch (family) {
    case NICKEL_ALLOY:
      return 300000;
    case SUPER_AUSTENITIC_6MO:
      return temperatureC < MAX_6MO_C ? 200000 : 0;
    case SUPER_DUPLEX:
      return oxygenPresent && temperatureC >= MAX_SUPER_DUPLEX_WITH_OXYGEN_C ? 0 : 200000;
    case DUPLEX:
      return oxygenPresent && temperatureC >= MAX_DUPLEX_WITH_OXYGEN_C ? 0 : getMaxChlorideFor22Cr(temperatureC);
    case MARTENSITIC_13CR:
    case SUPER_13CR:
      return getMaxChlorideFor13Cr(temperatureC);
    default:
      return getMaxChlorideForAustenitic(temperatureC + (oxygenPresent ? AUSTENITIC_OXYGEN_REDUCTION_C : 0.0));
    }
  }

  /**
   * Finds the first stronger alloy that is suitable in this service. An alloy that would fail too is never returned.
   *
   * @param family present alloy family
   * @return name of the alloy
   */
  private String findUpgrade(AlloyFamily family) {
    if (family == AlloyFamily.NICKEL_ALLOY) {
      return "N/A — highest resistance alloy";
    }
    boolean below22Cr = family == AlloyFamily.AUSTENITIC || family == AlloyFamily.MARTENSITIC_13CR
        || family == AlloyFamily.SUPER_13CR;
    if (below22Cr && isBelowLimit(AlloyFamily.DUPLEX)) {
      return "22Cr duplex stainless steel";
    }
    if ((below22Cr || family == AlloyFamily.DUPLEX) && isBelowLimit(AlloyFamily.SUPER_DUPLEX)) {
      return "25Cr super duplex stainless steel";
    }
    return "Nickel alloy (Alloy 625 or C-276)";
  }

  /**
   * Tells whether an alloy family is below its limit in the present service.
   *
   * @param family alloy family
   * @return true when the temperature is below the limit
   */
  private boolean isBelowLimit(AlloyFamily family) {
    return temperatureC < maxTemperatureC(family, chlorideConcentrationMgL, oxygenPresent);
  }

  /**
   * Explains what dissolved oxygen does to the limit.
   *
   * @param family alloy family with a limit
   * @return note for the user
   */
  private static String oxygenNote(AlloyFamily family) {
    String start = "WARNING: Dissolved oxygen present — ";
    String crevice = " Pitting and crevice corrosion can start at a much lower temperature and are not assessed here.";
    switch (family) {
    case AUSTENITIC:
      return start + "the limit for 304 and 316 type steels is reduced by 25°C." + crevice;
    case DUPLEX:
      return start + "the limit for 22Cr duplex is at most 100°C." + crevice;
    case SUPER_DUPLEX:
      return start + "the limit for 25Cr super duplex is at most 110°C." + crevice;
    case MARTENSITIC_13CR:
    case SUPER_13CR:
      return start + "the limits for 13Cr steels are for water without oxygen, and no lower limit is available here."
          + crevice;
    default:
      return start + "the limit is the same with and without oxygen." + crevice;
    }
  }

  /**
   * Determines risk level from temperature margin.
   */
  private void determineRisk() {
    if (temperatureMarginC < -30) {
      sccAcceptable = true;
      riskLevel = "Low";
    } else if (temperatureMarginC < -10) {
      sccAcceptable = true;
      riskLevel = "Medium";
      notes.add("Operating within 30°C of SCC limit — monitor closely.");
    } else if (temperatureMarginC < 0) {
      sccAcceptable = true;
      riskLevel = "High";
      notes.add("Within 10°C of SCC limit — consider upgrade to " + recommendedUpgrade);
    } else {
      sccAcceptable = false;
      riskLevel = "Very High";
      notes.add("ABOVE Cl-SCC limit by " + String.format("%.0f", temperatureMarginC) + "°C — upgrade to "
          + recommendedUpgrade);
    }
  }

  /**
   * Gets max Cl⁻ for austenitic at given temperature.
   *
   * @param tempC temperature in Celsius
   * @return max chloride in mg/L
   */
  private double getMaxChlorideForAustenitic(double tempC) {
    if (tempC <= 40) {
      return 100000;
    } else if (tempC <= 50) {
      return 10000;
    } else if (tempC <= 60) {
      return 1000;
    } else if (tempC <= 80) {
      return 200;
    } else if (tempC <= 100) {
      return 50;
    } else {
      return 10;
    }
  }

  /**
   * Gets max Cl⁻ for 13Cr at given temperature.
   *
   * @param tempC temperature in Celsius
   * @return max chloride in mg/L
   */
  private double getMaxChlorideFor13Cr(double tempC) {
    if (tempC <= 90) {
      return 150000;
    } else if (tempC <= 120) {
      return 100000;
    } else if (tempC <= 150) {
      return 50000;
    } else {
      return 10000;
    }
  }

  /**
   * Gets max Cl⁻ for 22Cr duplex at given temperature.
   *
   * @param tempC temperature in Celsius
   * @return max chloride in mg/L
   */
  private double getMaxChlorideFor22Cr(double tempC) {
    if (tempC <= 150) {
      return 200000;
    } else if (tempC <= 200) {
      return 120000;
    } else if (tempC <= 232) {
      return 50000;
    } else {
      return 10000;
    }
  }

  // ─── Getters ────────────────────────────────────────────

  /**
   * Tells whether chloride SCC was assessed. It is not for an unknown name, 904L or alloy 825.
   *
   * @return false when {@link #isSCCAcceptable()} is false because of a missing limit
   */
  public boolean isAssessed() {
    return assessed;
  }

  /**
   * Checks if SCC risk is acceptable.
   *
   * @return true if acceptable, false if not or if the material is not assessed
   */
  public boolean isSCCAcceptable() {
    return sccAcceptable;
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
   * Gets max allowable temperature.
   *
   * @return max temperature in Celsius
   */
  public double getMaxAllowableTemperatureC() {
    return maxAllowableTemperatureC;
  }

  /**
   * Gets max allowable chloride at current temperature.
   *
   * @return max chloride in mg/L
   */
  public double getMaxAllowableChlorideMgL() {
    return maxAllowableChlorideMgL;
  }

  /**
   * Gets temperature margin (positive = unsafe).
   *
   * @return margin in Celsius
   */
  public double getTemperatureMarginC() {
    return temperatureMarginC;
  }

  /**
   * Gets recommended upgrade.
   *
   * @return recommended alloy
   */
  public String getRecommendedUpgrade() {
    return recommendedUpgrade;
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
    map.put("standard", "NORSOK M-001 / EFC 17 / ISO 15156-3");
    map.put("materialType", materialType);
    map.put("temperature_C", temperatureC);
    map.put("chlorideConcentration_mgL", chlorideConcentrationMgL);
    map.put("oxygenPresent", oxygenPresent);
    map.put("assessed", assessed);
    map.put("sccAcceptable", sccAcceptable);
    map.put("riskLevel", riskLevel);
    map.put("maxAllowableTemperature_C", maxAllowableTemperatureC);
    map.put("maxAllowableChloride_mgL", maxAllowableChlorideMgL);
    map.put("temperatureMargin_C", temperatureMarginC);
    map.put("recommendedUpgrade", recommendedUpgrade);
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
