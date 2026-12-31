package neqsim.process.corrosion;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Dense-phase CO2 corrosion assessment for CCS transport pipelines.
 *
 * <p>
 * Evaluates corrosion risk in dense-phase CO2 transport systems where impurities (H2O, O2, SO2, NOx, H2S) significantly
 * affect phase behavior and corrosion mechanisms. In dry dense-phase CO2, corrosion is negligible — but free water
 * formation from impurity interactions can cause severe attack.
 * </p>
 *
 * <h2>Related publications and implementation boundary</h2>
 *
 * <p>
 * This legacy heuristic embeds illustrative impurity thresholds and a pure-CO2 phase-state approximation. It is not an
 * exact-edition implementation of any publication in the table and must not be used as DNV-RP-F104 conformity evidence.
 * Project criteria, composition-specific thermodynamics, materials/corrosion qualification, and approval remain
 * external.
 * </p>
 *
 * <table>
 * <caption>Standards for dense-phase CO2 corrosion</caption>
 * <tr>
 * <th>Standard</th>
 * <th>Scope</th>
 * </tr>
 * <tr>
 * <td>DNV-RP-J202</td>
 * <td>Design and operation of CO2 pipelines</td>
 * </tr>
 * <tr>
 * <td>ISO 27913</td>
 * <td>CO2 capture, transportation, and geological storage — pipelines</td>
 * </tr>
 * <tr>
 * <td>DNV-RP-F104</td>
 * <td>Current CO2-pipeline framework; use the typed caller-controlled F104 envelope kernel for NeqSim screening</td>
 * </tr>
 * <tr>
 * <td>ASME B31.4</td>
 * <td>Pipeline transportation — supercritical CO2</td>
 * </tr>
 * </table>
 *
 * @author ESOL
 * @version 1.0
 */
public class DensePhaseCO2Corrosion implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1008L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(DensePhaseCO2Corrosion.class);

  /** Critical temperature of CO2 in K (Span and Wagner). */
  private static final double CRITICAL_TEMPERATURE = 304.1282;

  /** Critical pressure of CO2 in bara (Span and Wagner). */
  private static final double CRITICAL_PRESSURE = 73.773;

  /** Highest water content in the specification in ppmv. */
  private static final double WATER_SPECIFICATION = 500.0;

  // ─── Input Parameters ───────────────────────────────────

  /** Temperature in Celsius. */
  private double temperatureC = 25.0;

  /** Pressure in bara. */
  private double pressureBara = 100.0;

  /** CO2 purity in mol%. */
  private double co2PurityMolPct = 99.0;

  /** Water content in ppmv. */
  private double waterContentPpmv = 0.0;

  /** O2 content in ppmv. */
  private double o2ContentPpmv = 0.0;

  /** SO2 content in ppmv. */
  private double so2ContentPpmv = 0.0;

  /** NOx content in ppmv. */
  private double noxContentPpmv = 0.0;

  /** H2S content in ppmv. */
  private double h2sContentPpmv = 0.0;

  /** H2 content in mol%. */
  private double h2ContentMolPct = 0.0;

  /** N2 content in mol%. */
  private double n2ContentMolPct = 0.0;

  /** Ar content in mol%. */
  private double arContentMolPct = 0.0;

  /** Pipeline material. */
  private String materialType = "Carbon steel X65";

  // ─── Results ────────────────────────────────────────────

  /** Whether free water can form. */
  private boolean freeWaterRisk = false;

  /** Water solubility limit in the CO2 at conditions (ppmv). */
  private double waterSolubilityLimitPpmv = 0.0;

  /** Where the water limit comes from. */
  private String waterLimitSource = "";

  /** Safety margin above water solubility (ppmv). */
  private double waterMarginPpmv = 0.0;

  /** Corrosion risk level. */
  private String riskLevel = "";

  /** Estimated corrosion rate if free water forms (mm/yr). */
  private double wetCorrosionRateMmYr = 0.0;

  /** Whether impurity levels meet typical CCS pipeline specs. */
  private boolean meetsImpuritySpecs = true;

  /** Impurity specification issues. */
  private List<String> impurityIssues = new ArrayList<String>();

  /** Overall recommendation. */
  private String recommendation = "";

  /** Phase state of CO2 at conditions. */
  private String co2PhaseState = "";

  /** Notes. */
  private List<String> notes = new ArrayList<String>();

  /** Evaluated flag. */
  private boolean evaluated = false;

  /**
   * Default constructor.
   */
  public DensePhaseCO2Corrosion() {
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
   * Sets CO2 purity.
   *
   * @param molPct CO2 purity in mol%
   */
  public void setCo2PurityMolPct(double molPct) {
    this.co2PurityMolPct = molPct;
  }

  /**
   * Sets water content.
   *
   * @param ppmv water in ppmv
   */
  public void setWaterContentPpmv(double ppmv) {
    this.waterContentPpmv = ppmv;
  }

  /**
   * Sets O2 content.
   *
   * @param ppmv O2 in ppmv
   */
  public void setO2ContentPpmv(double ppmv) {
    this.o2ContentPpmv = ppmv;
  }

  /**
   * Sets SO2 content.
   *
   * @param ppmv SO2 in ppmv
   */
  public void setSo2ContentPpmv(double ppmv) {
    this.so2ContentPpmv = ppmv;
  }

  /**
   * Sets NOx content.
   *
   * @param ppmv NOx in ppmv
   */
  public void setNoxContentPpmv(double ppmv) {
    this.noxContentPpmv = ppmv;
  }

  /**
   * Sets H2S content.
   *
   * @param ppmv H2S in ppmv
   */
  public void setH2sContentPpmv(double ppmv) {
    this.h2sContentPpmv = ppmv;
  }

  /**
   * Sets H2 content.
   *
   * @param molPct H2 in mol%
   */
  public void setH2ContentMolPct(double molPct) {
    this.h2ContentMolPct = molPct;
  }

  /**
   * Sets N2 content.
   *
   * @param molPct N2 in mol%
   */
  public void setN2ContentMolPct(double molPct) {
    this.n2ContentMolPct = molPct;
  }

  /**
   * Sets Ar content.
   *
   * @param molPct Ar in mol%
   */
  public void setArContentMolPct(double molPct) {
    this.arContentMolPct = molPct;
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
   * Reads temperature, pressure and composition from a fluid: CO2, water, oxygen, SO2, NO, NO2, H2S, hydrogen, nitrogen
   * and argon. All these inputs are replaced, also when a component is missing in the fluid. A setter that is called
   * afterwards replaces the value from the fluid.
   *
   * @param system fluid, which is not changed; it does not have to be flashed
   */
  public void setFluid(SystemInterface system) {
    temperatureC = system.getTemperature() - 273.15;
    pressureBara = system.getPressure();
    co2PurityMolPct = 100.0 * moleFraction(system, "CO2");
    waterContentPpmv = 1.0e6 * moleFraction(system, "water");
    o2ContentPpmv = 1.0e6 * moleFraction(system, "oxygen");
    so2ContentPpmv = 1.0e6 * moleFraction(system, "SO2");
    noxContentPpmv = 1.0e6 * (moleFraction(system, "NO") + moleFraction(system, "NO2"));
    h2sContentPpmv = 1.0e6 * moleFraction(system, "H2S");
    h2ContentMolPct = 100.0 * moleFraction(system, "hydrogen");
    n2ContentMolPct = 100.0 * moleFraction(system, "nitrogen");
    arContentMolPct = 100.0 * moleFraction(system, "argon");
  }

  /**
   * Finds the overall mole fraction of a component.
   *
   * @param system fluid
   * @param component component name
   * @return mole fraction, zero when the component is not in the fluid
   */
  private static double moleFraction(SystemInterface system, String component) {
    return system.hasComponent(component)
        ? system.getComponent(component).getNumberOfmoles() / system.getTotalNumberOfMoles()
        : 0.0;
  }

  // ─── Evaluation ─────────────────────────────────────────

  /**
   * Performs dense-phase CO2 corrosion assessment.
   */
  public void evaluate() {
    notes.clear();
    impurityIssues.clear();

    determineCO2Phase();
    estimateWaterSolubility();
    checkImpuritySpecs();
    assessCorrosionRisk();
    generateRecommendation();

    evaluated = true;
  }

  /**
   * Determines the phase of pure CO2.
   */
  private void determineCO2Phase() {
    double temperature = temperatureC + 273.15;
    if (temperature >= CRITICAL_TEMPERATURE) {
      co2PhaseState = pressureBara > CRITICAL_PRESSURE ? "Supercritical" : "Gas";
    } else if (pressureBara > CRITICAL_PRESSURE) {
      co2PhaseState = "Dense liquid";
    } else {
      co2PhaseState = pressureBara > calcBoilingPressure(temperature) ? "Liquid" : "Gas";
    }
    notes.add("Pure CO2 at " + temperatureC + "°C, " + pressureBara + " bara: " + co2PhaseState);
  }

  /**
   * Calculates the boiling pressure of pure CO2 (Span and Wagner, 1996).
   *
   * @param temperature temperature in K, from 216.6 to 304.1282
   * @return boiling pressure in bara
   */
  private static double calcBoilingPressure(double temperature) {
    double x = 1.0 - temperature / CRITICAL_TEMPERATURE;
    double sum = -7.0602087 * x + 1.9391218 * Math.pow(x, 1.5) - 1.6463597 * x * x - 3.2995634 * Math.pow(x, 4.0);
    return CRITICAL_PRESSURE * Math.exp(CRITICAL_TEMPERATURE / temperature * sum);
  }

  /**
   * Calculates how much water the CO2 can hold: a flash with SRK-CPA and more water than can be dissolved. Nitrogen,
   * argon (as nitrogen) and hydrogen are included. With both gas and liquid CO2 the lowest value is used.
   *
   * @return water limit in ppmv, or NaN when the flash does not give a water phase
   */
  private double calcWaterLimit() {
    try {
      SystemInterface system = new SystemSrkCPAstatoil(temperatureC + 273.15, pressureBara);
      double inert = Math.max(0.0, n2ContentMolPct + arContentMolPct);
      double hydrogen = Math.max(0.0, h2ContentMolPct);
      system.addComponent("CO2", Math.max(1.0, 100.0 - inert - hydrogen));
      if (inert > 0.0) {
        system.addComponent("nitrogen", inert);
      }
      if (hydrogen > 0.0) {
        system.addComponent("hydrogen", hydrogen);
      }
      system.addComponent("water", 10.0);
      system.setMixingRule(10);
      system.setMultiPhaseCheck(true);
      new ThermodynamicOperations(system).TPflash();
      if (!system.hasPhaseType(PhaseType.AQUEOUS)) {
        return Double.NaN;
      }
      double limit = Double.NaN;
      for (int i = 0; i < system.getNumberOfPhases(); i++) {
        if (system.getPhase(i).getType() != PhaseType.AQUEOUS) {
          double water = 1.0e6 * system.getPhase(i).getComponent("water").getx();
          limit = Double.isNaN(limit) ? water : Math.min(limit, water);
        }
      }
      return limit;
    } catch (RuntimeException e) {
      logger.warn("Water limit flash failed at {} C and {} bara", temperatureC, pressureBara, e);
      return Double.NaN;
    }
  }

  /**
   * Estimates the water limit in the CO2 and compares it with the water content.
   */
  private void estimateWaterSolubility() {
    double baseSolubility = calcWaterLimit();
    if (baseSolubility > 0.0) {
      waterLimitSource = "SRK-CPA flash with excess water";
    } else {
      // Vapour pressure of water (Buck) divided by the pressure. CO2 holds more water than this.
      double vapourPressure = 6.1121e-3
          * Math.exp((18.678 - temperatureC / 234.5) * temperatureC / (257.14 + temperatureC));
      baseSolubility = 1.0e6 * Math.min(1.0, vapourPressure / pressureBara);
      waterLimitSource = "Vapour pressure of water divided by the pressure (low estimate), the flash gave no water phase";
    }

    // Impurity reduction factor
    double impurityReduction = 1.0;
    if (so2ContentPpmv > 0) {
      impurityReduction -= 0.1 * Math.min(so2ContentPpmv / 100.0, 0.3);
    }
    if (noxContentPpmv > 0) {
      impurityReduction -= 0.05 * Math.min(noxContentPpmv / 100.0, 0.2);
    }
    if (h2sContentPpmv > 0) {
      impurityReduction -= 0.05 * Math.min(h2sContentPpmv / 100.0, 0.2);
    }
    if (impurityReduction < 0.5) {
      impurityReduction = 0.5;
    }

    waterSolubilityLimitPpmv = baseSolubility * impurityReduction;
    waterMarginPpmv = waterSolubilityLimitPpmv - waterContentPpmv;
    freeWaterRisk = waterMarginPpmv <= 0;

    if (freeWaterRisk) {
      notes.add("CRITICAL: Water content exceeds estimated solubility — free water expected.");
    } else if (waterMarginPpmv < 500) {
      notes.add("WARNING: Water content within 500 ppmv of solubility limit.");
    }
  }

  /**
   * Checks impurity levels against typical CCS pipeline specifications.
   */
  private void checkImpuritySpecs() {
    // DNV-RP-J202 / ISO 27913 typical limits
    meetsImpuritySpecs = true;

    if (waterContentPpmv > WATER_SPECIFICATION) {
      impurityIssues.add("H2O: " + waterContentPpmv + " ppmv exceeds 500 ppmv limit");
      meetsImpuritySpecs = false;
    }
    if (o2ContentPpmv > 100) {
      impurityIssues.add("O2: " + o2ContentPpmv + " ppmv exceeds 100 ppmv limit (10 ppmv" + " preferred for CS)");
      meetsImpuritySpecs = false;
    } else if (o2ContentPpmv > 10) {
      impurityIssues
          .add("O2: " + o2ContentPpmv + " ppmv — acceptable with dehydration but" + " above 10 ppmv preferred limit");
    }
    if (so2ContentPpmv > 100) {
      impurityIssues.add("SO2: " + so2ContentPpmv + " ppmv exceeds 100 ppmv limit");
      meetsImpuritySpecs = false;
    }
    if (noxContentPpmv > 100) {
      impurityIssues.add("NOx: " + noxContentPpmv + " ppmv exceeds 100 ppmv limit");
      meetsImpuritySpecs = false;
    }
    if (h2sContentPpmv > 200) {
      impurityIssues.add("H2S: " + h2sContentPpmv + " ppmv exceeds 200 ppmv limit");
      meetsImpuritySpecs = false;
    }
    if (h2ContentMolPct > 2.0) {
      impurityIssues.add("H2: " + h2ContentMolPct + " mol% may affect dense phase properties");
    }
    if (n2ContentMolPct + arContentMolPct > 4.0) {
      impurityIssues.add(
          "N2+Ar: " + (n2ContentMolPct + arContentMolPct) + " mol% — may affect critical point and two-phase region");
    }
  }

  /**
   * Assesses overall corrosion risk.
   */
  private void assessCorrosionRisk() {
    if (!freeWaterRisk && meetsImpuritySpecs) {
      riskLevel = "Low";
      wetCorrosionRateMmYr = 0.001; // Negligible in dry CO2
      notes.add("Dry CO2 — corrosion risk negligible for carbon steel.");
    } else if (freeWaterRisk) {
      // CO2 corrosion rate when free water present (de Waard-Milliams type)
      double pCO2 = pressureBara * co2PurityMolPct / 100.0;
      // Simplified de Waard-Milliams: log(Vcor) = 5.8 - 1710/(T+273) + 0.67 * log(pCO2)
      double tK = temperatureC + 273.15;
      double logRate = 5.8 - 1710.0 / tK + 0.67 * Math.log10(pCO2);
      wetCorrosionRateMmYr = Math.pow(10, logRate);

      // SO2 and O2 synergistic effects
      if (so2ContentPpmv > 50 && o2ContentPpmv > 50) {
        wetCorrosionRateMmYr *= 2.0;
        notes.add("SO2 + O2 synergy increases corrosion from sulfuric acid formation.");
      }

      if (wetCorrosionRateMmYr > 10.0) {
        riskLevel = "Very High";
      } else if (wetCorrosionRateMmYr > 1.0) {
        riskLevel = "High";
      } else {
        riskLevel = "Medium";
      }
    } else {
      riskLevel = "Medium";
      wetCorrosionRateMmYr = 0.05;
      notes.add("Impurity specs exceeded but no free water — localized corrosion risk.");
    }
  }

  /**
   * Generates overall recommendation.
   */
  private void generateRecommendation() {
    StringBuilder sb = new StringBuilder();
    double waterTarget = Math.min(0.6 * waterSolubilityLimitPpmv, WATER_SPECIFICATION);

    if (riskLevel.equals("Low")) {
      sb.append("Carbon steel pipeline acceptable. ");
      sb.append("Maintain dehydration to keep water below ");
      sb.append(String.format("%.0f", waterTarget));
      sb.append(waterTarget < WATER_SPECIFICATION ? " ppmv (60% of solubility limit)." : " ppmv (specification).");
    } else if (freeWaterRisk) {
      sb.append("CRITICAL: Must dehydrate CO2 stream to below ");
      sb.append(String.format("%.0f", waterTarget));
      sb.append(" ppmv. ");
      sb.append("If dehydration not possible, use CRA pipeline (316L minimum). ");
      sb.append("Estimated wet corrosion rate: ");
      sb.append(String.format("%.1f", wetCorrosionRateMmYr));
      sb.append(" mm/yr = unacceptable for CS.");
    } else {
      sb.append("Address impurity exceedances: ");
      for (String issue : impurityIssues) {
        sb.append(issue).append("; ");
      }
    }

    recommendation = sb.toString();
  }

  // ─── Getters ────────────────────────────────────────────

  /**
   * Checks if free water can form.
   *
   * @return true if free water risk exists
   */
  public boolean isFreeWaterRisk() {
    return freeWaterRisk;
  }

  /**
   * Gets water solubility limit.
   *
   * @return limit in ppmv
   */
  public double getWaterSolubilityLimitPpmv() {
    return waterSolubilityLimitPpmv;
  }

  /**
   * Gets the source of the water limit.
   *
   * @return name of the method
   */
  public String getWaterLimitSource() {
    return waterLimitSource;
  }

  /**
   * Gets water margin.
   *
   * @return margin in ppmv (negative = exceeded)
   */
  public double getWaterMarginPpmv() {
    return waterMarginPpmv;
  }

  /**
   * Gets corrosion risk level.
   *
   * @return risk level string
   */
  public String getRiskLevel() {
    return riskLevel;
  }

  /**
   * Gets wet corrosion rate.
   *
   * @return rate in mm/yr
   */
  public double getWetCorrosionRateMmYr() {
    return wetCorrosionRateMmYr;
  }

  /**
   * Checks if impurity specs are met.
   *
   * @return true if all within limits
   */
  public boolean isMeetsImpuritySpecs() {
    return meetsImpuritySpecs;
  }

  /**
   * Gets impurity issues.
   *
   * @return list of issues
   */
  public List<String> getImpurityIssues() {
    return impurityIssues;
  }

  /**
   * Gets recommendation.
   *
   * @return recommendation string
   */
  public String getRecommendation() {
    return recommendation;
  }

  /**
   * Gets CO2 phase state.
   *
   * @return phase state string
   */
  public String getCo2PhaseState() {
    return co2PhaseState;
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
    map.put("standard", "Legacy dense-CO2 heuristic; project criteria required");
    map.put("temperature_C", temperatureC);
    map.put("pressure_bara", pressureBara);
    map.put("co2Purity_molPct", co2PurityMolPct);
    map.put("co2PhaseState", co2PhaseState);
    map.put("materialType", materialType);

    Map<String, Object> impurities = new LinkedHashMap<String, Object>();
    impurities.put("H2O_ppmv", waterContentPpmv);
    impurities.put("O2_ppmv", o2ContentPpmv);
    impurities.put("SO2_ppmv", so2ContentPpmv);
    impurities.put("NOx_ppmv", noxContentPpmv);
    impurities.put("H2S_ppmv", h2sContentPpmv);
    impurities.put("H2_molPct", h2ContentMolPct);
    impurities.put("N2_molPct", n2ContentMolPct);
    impurities.put("Ar_molPct", arContentMolPct);
    map.put("impurities", impurities);

    map.put("waterSolubilityLimit_ppmv", Math.round(waterSolubilityLimitPpmv * 10.0) / 10.0);
    map.put("waterLimitSource", waterLimitSource);
    map.put("waterMargin_ppmv", Math.round(waterMarginPpmv * 10.0) / 10.0);
    map.put("freeWaterRisk", freeWaterRisk);
    map.put("meetsImpuritySpecs", meetsImpuritySpecs);
    map.put("impurityIssues", impurityIssues);
    map.put("wetCorrosionRate_mmyr", Math.round(wetCorrosionRateMmYr * 1000.0) / 1000.0);
    map.put("riskLevel", riskLevel);
    map.put("recommendation", recommendation);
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
