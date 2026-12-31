package neqsim.process.mechanicaldesign.pipeline;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import neqsim.process.corrosion.HydrogenMaterialAssessment;
import neqsim.process.corrosion.HydrogenPerformanceFactor;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.thermo.ThermodynamicConstantsInterface;

/**
 * Hydrogen pipeline mechanical design per ASME B31.12 and DNV-ST-F101.
 *
 * <p>
 * Extends the standard pipeline mechanical design with hydrogen-specific considerations:
 * </p>
 * <ul>
 * <li>Hydrogen embrittlement derating factors per ASME B31.12</li>
 * <li>Material compatibility assessment for hydrogen service</li>
 * <li>Design factor reduction for hydrogen pipelines</li>
 * <li>Fatigue considerations for cyclic hydrogen loading</li>
 * <li>Permeation rate estimation</li>
 * </ul>
 *
 * <h2>Design Standards</h2>
 * <ul>
 * <li>ASME B31.12 — Hydrogen Piping and Pipelines (primary)</li>
 * <li>DNV-ST-F101 — Submarine Pipeline Systems</li>
 * <li>EIGA 121/14 — Hydrogen Pipeline Systems</li>
 * <li>CGA G-5.6 — Hydrogen Pipeline Systems</li>
 * </ul>
 *
 * <h2>Hydrogen derating factor</h2>
 *
 * <p>
 * The factor depends on the yield strength and the design pressure, see {@link HydrogenPerformanceFactor}. It does not
 * get smaller for a blend: 20 % hydrogen has the same factor as pure hydrogen.
 * </p>
 *
 * <table>
 * <caption>Hydrogen derating factor up to 2000 psig (139 bara) and at 3000 psig (208 bara)</caption>
 * <tr>
 * <th>Material Grade</th>
 * <th>Up to 2000 psig</th>
 * <th>3000 psig</th>
 * </tr>
 * <tr>
 * <td>API 5L X42, X46, X52</td>
 * <td>1.0</td>
 * <td>0.780</td>
 * </tr>
 * <tr>
 * <td>API 5L X56, X60</td>
 * <td>0.874</td>
 * <td>0.682</td>
 * </tr>
 * <tr>
 * <td>API 5L X65, X70</td>
 * <td>0.776</td>
 * <td>0.606</td>
 * </tr>
 * <tr>
 * <td>API 5L X80</td>
 * <td>0.694</td>
 * <td>0.542</td>
 * </tr>
 * </table>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * AdiabaticPipe pipe = new AdiabaticPipe("H2 Pipeline", stream);
 * pipe.setDiameter(0.508);
 * pipe.setLength(150000.0);
 *
 * HydrogenPipelineDesign design = new HydrogenPipelineDesign(pipe);
 * design.setMaxOperationPressure(100.0);
 * design.setDesignPressure(110.0);
 * design.setDesignTemperature(60.0);
 * design.setMaterialGrade("X52");
 * design.setHydrogenMoleFraction(1.0);
 * design.calcDesign();
 *
 * double wallThickness = design.getRequiredWallThickness();
 * boolean compatible = design.isMaterialCompatible();
 * }</pre>
 *
 * @author esol
 * @version 1.0
 */
public class HydrogenPipelineDesign extends MechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Outer diameter [m]. */
  private double outerDiameter = 0.508;

  /** Design pressure [bara]. */
  private double designPressure = 100.0;

  /** Design temperature [C]. */
  private double designTemperature = 60.0;

  /** Material grade per API 5L. */
  private String materialGrade = "X52";

  /** SMYS of selected material [MPa]. */
  private double smys = 358.0;

  /** SMTS of selected material [MPa]. */
  private double smts = 455.0;

  /** Hydrogen mole fraction in transported gas [0-1]. */
  private double hydrogenMoleFraction = 1.0;

  /** Design factor per ASME B31.12 (lower than natural gas). */
  private double designFactor = 0.50;

  /** Joint factor (1.0 for seamless or SAW). */
  private double jointFactor = 1.0;

  /** Temperature derating factor. */
  private double temperatureDeratingFactor = 1.0;

  /** Hydrogen derating factor based on material grade. */
  private double hydrogenDeratingFactor = 1.0;

  /** Corrosion allowance [mm]. */
  private double corrosionAllowance = 1.0;

  /** Required wall thickness [mm]. */
  private double requiredWallThickness = 0.0;

  /** Pipeline length [m]. */
  private double pipelineLength = 50000.0;

  /** Water depth for subsea pipelines [m], 0 for onshore. */
  private double waterDepth = 0.0;

  /** Calculated hydrogen permeation rate [mol/(m2 s)]. */
  private double permeationRate = 0.0;

  /** Whether the material is compatible with hydrogen. */
  private boolean materialCompatible = true;

  /** API 5L grades that can be used. */
  private static final String[] GRADES = {"X42", "X46", "X52", "X56", "X60", "X65", "X70", "X80"};

  /** Specified minimum tensile strength of each grade in MPa. */
  private static final double[] TENSILE_STRENGTH = {414.0, 434.0, 455.0, 490.0, 517.0, 531.0, 565.0, 621.0};

  /** Finds a grade in a text such as API 5L X65. */
  private static final Pattern GRADE_PATTERN = Pattern.compile("X(42|46|52|56|60|65|70|80)(?!\\d)");

  /** Maximum hardness for hydrogen service per ASME B31.12 [HRC]. */
  private static final double MAX_HARDNESS_HRC = 22.0;

  /** Maximum SMYS for hydrogen service per ASME B31.12 [MPa]. */
  private static final double MAX_SMYS_H2_MPA = 480.0;

  /**
   * Constructor for HydrogenPipelineDesign.
   *
   * @param equipment the pipeline equipment
   */
  public HydrogenPipelineDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the hydrogen fraction is outside 0 to 1, the design pressure is not positive,
   * or the design temperature is above 232 °C
   */
  @Override
  public void calcDesign() {
    // 1. Check the input
    if (!(hydrogenMoleFraction >= 0.0 && hydrogenMoleFraction <= 1.0)) {
      throw new IllegalArgumentException("Hydrogen mole fraction must be from 0 to 1, was " + hydrogenMoleFraction);
    }
    if (!(designPressure > 0.0)) {
      throw new IllegalArgumentException("Design pressure must be above zero, was " + designPressure + " bara");
    }

    // 2. Calculate derating factors
    hydrogenDeratingFactor = hydrogenMoleFraction < HydrogenPerformanceFactor.LOWEST_HYDROGEN_FRACTION ? 1.0
        : HydrogenPerformanceFactor.calculate(smys, designPressure);
    temperatureDeratingFactor = calculateTemperatureDeratingFactor(designTemperature);

    // 3. Check material compatibility
    materialCompatible = checkMaterialCompatibility();

    // 4. Calculate wall thickness per ASME B31.12 / Barlow's formula
    double designPressurePa = designPressure * 1.0e5;
    double outerDiameterMm = outerDiameter * 1000.0;
    double smysPa = smys * 1.0e6;

    // t = P * D / (2 * S * F * E * T * Hf)
    double effectiveStress = smysPa * designFactor * jointFactor * temperatureDeratingFactor * hydrogenDeratingFactor;

    double tMinMm = 0.0;
    if (effectiveStress > 0.0) {
      tMinMm = (designPressurePa * outerDiameterMm) / (2.0 * effectiveStress);
    }

    // Add corrosion allowance
    requiredWallThickness = tMinMm + corrosionAllowance;

    // 5. Set on parent class
    setWallThickness(requiredWallThickness / 1000.0);

    // 6. Calculate hydrogen permeation
    permeationRate = calculatePermeationRate();
  }

  /**
   * Finds the temperature derating factor of steel pipe (ASME B31.8 Table 841.1.8-1, the same in B31.12).
   *
   * @param temperature design temperature in °C
   * @return factor, one up to 121 °C and linear between the values of the table
   * @throws IllegalArgumentException if the temperature is above the table, 232 °C
   */
  private static double calculateTemperatureDeratingFactor(double temperature) {
    double fahrenheit = temperature * 1.8 + 32.0;
    double[] temperatures = {250.0, 300.0, 350.0, 400.0, 450.0};
    double[] factors = {1.0, 0.967, 0.933, 0.900, 0.867};
    if (fahrenheit <= temperatures[0]) {
      return factors[0];
    }
    for (int i = 1; i < temperatures.length; i++) {
      if (fahrenheit <= temperatures[i] + 1e-9) {
        double share = (fahrenheit - temperatures[i - 1]) / (temperatures[i] - temperatures[i - 1]);
        return factors[i - 1] + share * (factors[i] - factors[i - 1]);
      }
    }
    throw new IllegalArgumentException("Design temperature " + temperature + " °C is above 232 °C, the limit of the "
        + "temperature derating table for steel pipe");
  }

  /**
   * Check material compatibility with hydrogen service.
   *
   * <p>
   * Without hydrogen every grade is compatible. The strength limit applies from the hydrogen partial pressure where
   * {@link HydrogenMaterialAssessment} starts to rate embrittlement, also for a blend below 10 mol% hydrogen, where no
   * derating factor is used.
   * </p>
   *
   * @return true if material is compatible
   */
  private boolean checkMaterialCompatibility() {
    if (designPressure * hydrogenMoleFraction < HydrogenMaterialAssessment.NEGLIGIBLE_H2_PRESSURE_BAR) {
      return true;
    }
    // ASME B31.12: max SMYS 480 MPa for hydrogen service
    if (smys > MAX_SMYS_H2_MPA) {
      return false;
    }
    return hydrogenMoleFraction < HydrogenPerformanceFactor.LOWEST_HYDROGEN_FRACTION
        || HydrogenPerformanceFactor.isInsideTable(smys, designPressure);
  }

  /**
   * Calculate hydrogen permeation rate through pipe wall.
   *
   * <p>
   * Sieverts' law: J = Phi * sqrt(pH2) / t. The permeability 1.5e-4 exp(-39300 / (R T)) mol/(m s MPa^0.5) is for A517
   * steel (Sandia Technical Reference on Hydrogen Compatibility of Materials). It is for clean steel at steady state,
   * with hydrogen pressure on one side only.
   * </p>
   *
   * @return permeation rate [mol/(m2 s)]
   */
  private double calculatePermeationRate() {
    if (requiredWallThickness <= 0.0) {
      return 0.0;
    }
    double permeability = 1.5e-4
        * Math.exp(-39300.0 / (ThermodynamicConstantsInterface.R * (designTemperature + 273.15)));
    double hydrogenPressureMPa = designPressure * hydrogenMoleFraction * 0.1;
    return permeability * Math.sqrt(hydrogenPressureMPa) / (requiredWallThickness / 1000.0);
  }

  /**
   * Get required wall thickness [mm].
   *
   * @return required wall thickness including corrosion allowance [mm]
   */
  public double getRequiredWallThickness() {
    return requiredWallThickness;
  }

  /**
   * Get hydrogen derating factor.
   *
   * @return derating factor [0-1]
   */
  public double getHydrogenDeratingFactor() {
    return hydrogenDeratingFactor;
  }

  /**
   * Check if material is compatible with hydrogen service.
   *
   * @return true if compatible
   */
  public boolean isMaterialCompatible() {
    return materialCompatible;
  }

  /**
   * Get hydrogen permeation rate.
   *
   * @return permeation rate [mol/(m2 s)]
   */
  public double getPermeationRate() {
    return permeationRate;
  }

  /**
   * Set outer diameter [m].
   *
   * @param od outer diameter [m]
   */
  @Override
  public void setOuterDiameter(double od) {
    this.outerDiameter = od;
  }

  /**
   * Get outer diameter [m].
   *
   * @return outer diameter [m]
   */
  @Override
  public double getOuterDiameter() {
    return outerDiameter;
  }

  /**
   * Set design pressure [bara].
   *
   * @param pressure design pressure [bara]
   */
  public void setDesignPressure(double pressure) {
    this.designPressure = pressure;
  }

  /**
   * Set design temperature [C].
   *
   * @param temperature design temperature [C]
   */
  public void setDesignTemperature(double temperature) {
    this.designTemperature = temperature;
  }

  /**
   * Set material grade per API 5L.
   *
   * @param grade material grade from X42 to X80, for example "X52", "x65" or "API 5L X65"
   * @throws IllegalArgumentException if the text has no known grade
   */
  public void setMaterialGrade(String grade) {
    Matcher matcher = GRADE_PATTERN.matcher(grade == null ? "" : grade.toUpperCase(Locale.ROOT));
    if (!matcher.find()) {
      throw new IllegalArgumentException(
          "Unknown material grade '" + grade + "'. Use X42, X46, X52, X56, X60, X65, X70 or X80");
    }
    this.materialGrade = grade;
    this.smys = HydrogenMaterialAssessment.findYieldStrength(matcher.group());
    this.smts = TENSILE_STRENGTH[Arrays.asList(GRADES).indexOf(matcher.group())];
  }

  /**
   * Get material grade.
   *
   * @return material grade
   */
  public String getMaterialGrade() {
    return materialGrade;
  }

  /**
   * Set hydrogen mole fraction [0-1].
   *
   * @param fraction hydrogen mole fraction
   */
  public void setHydrogenMoleFraction(double fraction) {
    this.hydrogenMoleFraction = fraction;
  }

  /**
   * Set design factor per ASME B31.12 (default 0.50 for hydrogen).
   *
   * @param factor design factor
   */
  public void setDesignFactor(double factor) {
    this.designFactor = factor;
  }

  /**
   * Set corrosion allowance [mm].
   *
   * @param ca corrosion allowance [mm]
   */
  @Override
  public void setCorrosionAllowance(double ca) {
    this.corrosionAllowance = ca;
  }

  /**
   * Set pipeline length [m].
   *
   * @param length pipeline length [m]
   */
  public void setPipelineLength(double length) {
    this.pipelineLength = length;
  }

  /**
   * Get pipeline length [m].
   *
   * @return pipeline length [m]
   */
  public double getPipelineLength() {
    return pipelineLength;
  }

  /**
   * Set water depth for subsea pipelines [m].
   *
   * @param depth water depth [m], 0 for onshore
   */
  public void setWaterDepth(double depth) {
    this.waterDepth = depth;
  }

  /**
   * Get SMYS [MPa].
   *
   * @return specified minimum yield strength [MPa]
   */
  public double getSmys() {
    return smys;
  }

  /**
   * Get design factor.
   *
   * @return design factor
   */
  public double getDesignFactor() {
    return designFactor;
  }

  /**
   * Get design results as a map.
   *
   * @return design results
   */
  public Map<String, Object> getDesignResults() {
    Map<String, Object> results = new LinkedHashMap<String, Object>();
    results.put("materialGrade", materialGrade);
    results.put("outerDiameter_m", outerDiameter);
    results.put("outerDiameter_inch", outerDiameter / 0.0254);
    results.put("requiredWallThickness_mm", requiredWallThickness);
    results.put("designPressure_bara", designPressure);
    results.put("designTemperature_C", designTemperature);
    results.put("SMYS_MPa", smys);
    results.put("SMTS_MPa", smts);
    results.put("designFactor", designFactor);
    results.put("hydrogenDeratingFactor", hydrogenDeratingFactor);
    results.put("hydrogenDeratingFactorSource",
        hydrogenMoleFraction < HydrogenPerformanceFactor.LOWEST_HYDROGEN_FRACTION
            ? "Not used below 10 mol% hydrogen. The limit is a choice in NeqSim, not from ASME B31.12"
            : HydrogenPerformanceFactor.SOURCE);
    results.put("temperatureDeratingFactor", temperatureDeratingFactor);
    results.put("materialCompatible", materialCompatible);
    results.put("corrosionAllowance_mm", corrosionAllowance);
    results.put("pipelineLength_m", pipelineLength);
    results.put("hydrogenMoleFraction", hydrogenMoleFraction);
    results.put("permeationRate_mol_per_m2s", permeationRate);
    results.put("designStandard", "ASME B31.12");
    return results;
  }
}
