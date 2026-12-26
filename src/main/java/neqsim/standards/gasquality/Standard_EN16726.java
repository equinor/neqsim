package neqsim.standards.gasquality;

import java.util.Arrays;
import java.util.List;
import neqsim.standards.SpecificationLimit;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;

/**
 * Implementation of EN 16726 - Gas infrastructure - Quality of gas - Group H.
 *
 * <p>
 * EN 16726 defines the quality requirements for high-calorific natural gas (Group H) in the European gas grid. It
 * specifies limits for Wobbe index, relative density, total sulfur, H2S, mercaptan sulfur, oxygen, CO2, water dew
 * point, hydrocarbon dew point, and hydrogen content.
 * </p>
 *
 * <p>
 * The standard defines a quality corridor within which gas must fall for cross-border transmission:
 * </p>
 * <ul>
 * <li>Wobbe Index: 46.44 to 54.72 MJ/m3 (at 25/0 degrees C combustion/metering)</li>
 * <li>Relative density: 0.555 to 0.700</li>
 * <li>Total sulfur: max 30 mg/m3</li>
 * <li>H2S + COS: max 5 mg/m3</li>
 * <li>CO2: max 2.5 mol%</li>
 * <li>O2: max 0.001 mol% (transmission), max 0.01 mol% (distribution)</li>
 * <li>H2: max 2 mol% (default, can vary by national annex)</li>
 * <li>Water dew point: max -8 degrees C at 70 bar (default)</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.0
 */
public class Standard_EN16726 extends neqsim.standards.Standard {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(Standard_EN16726.class);

  /** ISO 6976 calculator for Wobbe index. */
  private Standard_ISO6976 iso6976;

  /** Calculated Wobbe index in MJ/m3. */
  private double wobbeIndex = 0.0;

  /** Calculated relative density. */
  private double relativeDensity = 0.0;

  /** Calculated GCV in MJ/m3. */
  private double grossCalorificValue = 0.0;

  /** CO2 content in mol%. */
  private double co2Content = 0.0;

  /** H2S content in mg/m3. */
  private double h2sContent = 0.0;

  /** Carbonyl sulfide compound concentration in mg/m3. */
  private double cosContent = 0.0;

  /** Total sulfur content in mg/m3. */
  private double totalSulfur = 0.0;

  /** O2 content in mol%. */
  private double o2Content = 0.0;

  /** H2 content in mol%. */
  private double h2Content = 0.0;

  /** Water content in mg/m3. */
  private double waterContent = 0.0;

  /** Specification limits - Wobbe index min in MJ/m3. */
  private double wobbeIndexMin = 46.44;

  /** Specification limits - Wobbe index max in MJ/m3. */
  private double wobbeIndexMax = 54.72;

  /** Specification limits - relative density min. */
  private double relativeDensityMin = 0.555;

  /** Specification limits - relative density max. */
  private double relativeDensityMax = 0.700;

  /** Specification limits - max total sulfur in mg/m3. */
  private double totalSulfurMax = 30.0;

  /** Specification limits - max H2S + COS in mg/m3. */
  private double h2sMax = 5.0;

  /** Specification limits - max CO2 in mol%. */
  private double co2Max = 2.5;

  /** Specification limits - max O2 in mol% (transmission). */
  private double o2MaxTransmission = 0.001;

  /** Specification limits - max O2 in mol% (distribution). */
  private double o2MaxDistribution = 0.01;

  /** Specification limits - max H2 in mol%. */
  private double h2Max = 2.0;

  /** Network type: "transmission" or "distribution". */
  private String networkType = "transmission";

  /**
   * Constructor for Standard_EN16726.
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public Standard_EN16726(SystemInterface thermoSystem) {
    super("Standard_EN16726", "Gas infrastructure - Quality of gas - Group H", thermoSystem);
    // EN 16726 uses 25C combustion reference, 0C metering reference for Wobbe
    this.iso6976 = new Standard_ISO6976(thermoSystem, 0, 25, "volume");
  }

  /**
   * Sets the network type for O2 limit selection.
   *
   * @param type "transmission" or "distribution"
   */
  public void setNetworkType(String type) {
    this.networkType = type;
  }

  /**
   * Gets the network type.
   *
   * @return the network type
   */
  public String getNetworkType() {
    return networkType;
  }

  /**
   * Sets a custom H2 limit (may vary by national annex).
   *
   * @param maxH2MolPercent maximum hydrogen content in mol%
   */
  public void setH2Limit(double maxH2MolPercent) {
    this.h2Max = maxH2MolPercent;
  }

  /**
   * Helper to get mole fraction safely.
   *
   * @param componentName the component name
   * @return mole fraction or 0 if component not present
   */
  private double getMoleFraction(String componentName) {
    if (thermoSystem.getPhase(0).hasComponent(componentName)) {
      return thermoSystem.getPhase(0).getComponent(componentName).getz();
    }
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void calculate() {
    try {
      // Calculate Wobbe index and GCV via ISO 6976
      iso6976.setReferenceState("real");
      iso6976.setReferenceType("volume");
      iso6976.calculate();

      wobbeIndex = iso6976.getValue("SuperiorWobbeIndex") / 1000.0; // kJ/m3 to MJ/m3
      grossCalorificValue = iso6976.getValue("SuperiorCalorificValue") / 1000.0;
      relativeDensity = iso6976.getValue("RelativeDensity");

      // Component contents
      co2Content = getMoleFraction("CO2") * 100.0; // mol%
      o2Content = getMoleFraction("oxygen") * 100.0;
      h2Content = getMoleFraction("hydrogen") * 100.0;

      // H2S in mg/m3 (approximate: ppmv * MW_H2S / molar_volume_at_STP)
      double h2sMolFrac = getMoleFraction("H2S");
      double molarVolumeStd = 22.414; // L/mol at 0C, 1 atm
      h2sContent = h2sMolFrac * 34.08 / molarVolumeStd * 1e6; // mg/m3 at 0C

      // Preserve the existing sum of compound masses at 0 C and 1 atm. COS uses
      // the same mole fraction to mg/m3 conversion as H2S with 60.07 g/mol.
      cosContent = getMoleFraction("COS") * 60.07 / molarVolumeStd * 1e6;
      totalSulfur = h2sContent + cosContent;

      // Water content in mg/m3
      double waterMolFrac = getMoleFraction("water");
      waterContent = waterMolFrac * 18.015 / molarVolumeStd * 1e6;

    } catch (Exception ex) {
      logger.error("EN 16726 calculation failed", ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getValue(String returnParameter, String returnUnit) {
    return getValue(returnParameter);
  }

  /**
   * Resolve aliases identically for values and units. Keep existing keys case-sensitive.
   *
   * @param key requested result name
   * @return canonical result key
   * @throws IllegalArgumentException for a missing key
   */
  private static String resultKey(String key) {
    if (key == null) {
      throw new IllegalArgumentException("Missing EN 16726 result key");
    }
    switch (key) {
    case "WI":
    case "SuperiorWobbeIndex":
      return "WobbeIndex";
    case "grossCalorificValue":
    case "SuperiorCalorificValue":
      return "GCV";
    case "RelativeDensity":
      return "relativeDensity";
    case "oxygen":
      return "O2";
    default:
      return key;
    }
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException for an unknown result key
   */
  @Override
  public double getValue(String returnParameter) {
    switch (resultKey(returnParameter)) {
    case "WobbeIndex":
      return wobbeIndex;
    case "GCV":
      return grossCalorificValue;
    case "relativeDensity":
      return relativeDensity;
    case "CO2":
      return co2Content;
    case "H2S":
      return h2sContent;
    case "COS":
      return cosContent;
    case "totalSulfur":
      return totalSulfur;
    case "O2":
      return o2Content;
    case "H2":
      return h2Content;
    case "water":
      return waterContent;
    default:
      throw new IllegalArgumentException("Unknown EN 16726 result key: " + returnParameter);
    }
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException for an unknown result key
   */
  @Override
  public String getUnit(String returnParameter) {
    switch (resultKey(returnParameter)) {
    case "WobbeIndex":
    case "GCV":
      return "MJ/m3";
    case "relativeDensity":
      return "-";
    case "CO2":
    case "O2":
    case "H2":
      return "mol%";
    case "H2S":
    case "COS":
    case "totalSulfur":
    case "water":
      return "mg/m3";
    default:
      throw new IllegalArgumentException("Unknown EN 16726 result key: " + returnParameter);
    }
  }

  /** {@inheritDoc} */
  @Override
  public List<SpecificationLimit> getSpecificationLimits() {
    double oxygenMax = "transmission".equals(networkType) ? o2MaxTransmission : o2MaxDistribution;
    return Arrays.asList(
        new SpecificationLimit("superiorWobbeIndex", wobbeIndex, "MJ/m3", wobbeIndexMin, wobbeIndexMax),
        new SpecificationLimit("relativeDensity", relativeDensity, "-", relativeDensityMin, relativeDensityMax),
        new SpecificationLimit("CO2", co2Content, "mol%", Double.NaN, co2Max),
        new SpecificationLimit("H2S", h2sContent, "mg/m3", Double.NaN, h2sMax),
        new SpecificationLimit("totalSulfur", totalSulfur, "mg/m3", Double.NaN, totalSulfurMax),
        new SpecificationLimit("oxygen", o2Content, "mol%", Double.NaN, oxygenMax),
        new SpecificationLimit("hydrogen", h2Content, "mol%", Double.NaN, h2Max));
  }

  /** {@inheritDoc} */
  @Override
  public boolean isOnSpec() {
    double o2Max = "transmission".equals(networkType) ? o2MaxTransmission : o2MaxDistribution;

    boolean wobbeOk = wobbeIndex >= wobbeIndexMin && wobbeIndex <= wobbeIndexMax;
    boolean rdOk = relativeDensity >= relativeDensityMin && relativeDensity <= relativeDensityMax;
    boolean co2Ok = co2Content <= co2Max;
    boolean h2sOk = h2sContent <= h2sMax;
    boolean sulfurOk = totalSulfur <= totalSulfurMax;
    boolean o2Ok = o2Content <= o2Max;
    boolean h2Ok = h2Content <= h2Max;

    return wobbeOk && rdOk && co2Ok && h2sOk && sulfurOk && o2Ok && h2Ok;
  }

  /**
   * Gets the Wobbe index minimum limit.
   *
   * @return min Wobbe in MJ/m3
   */
  public double getWobbeIndexMin() {
    return wobbeIndexMin;
  }

  /**
   * Gets the Wobbe index maximum limit.
   *
   * @return max Wobbe in MJ/m3
   */
  public double getWobbeIndexMax() {
    return wobbeIndexMax;
  }
}
