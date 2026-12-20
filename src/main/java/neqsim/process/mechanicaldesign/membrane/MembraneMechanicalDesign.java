package neqsim.process.mechanicaldesign.membrane;

import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.membrane.MembraneSeparator;
import neqsim.process.mechanicaldesign.MechanicalDesign;

/**
 * Mechanical design for membrane separation modules.
 *
 * <p>
 * Sizes hollow-fiber and spiral-wound modules from specified active area or solved permeate flow and a supplied net
 * permeate flux. Estimates pressure-housing thickness and installed skid weight for preliminary layout.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public class MembraneMechanicalDesign extends MechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  // ============================================================================
  // Design Parameters
  // ============================================================================

  /** Module configuration: "HOLLOW_FIBER" or "SPIRAL_WOUND". */
  private String moduleType = "HOLLOW_FIBER";

  /** Number of modules required. */
  private int numberOfModules = 0;

  /** Membrane area per module in m2. */
  private double areaPerModule = Double.NaN;

  /** Net measured or specified permeate flux, mol/(m2 s), for a fixed-recovery design. */
  private double designPermeateFlux = Double.NaN;

  /** Total required membrane area in m2. */
  private double totalMembraneArea = 0.0;

  /** Module housing inner diameter in meters. */
  private double housingDiameter = 0.2;

  /** Module housing length in meters. */
  private double housingLength = 1.2;

  /** Housing wall thickness in mm. */
  private double housingWallThickness = 0.0;

  /** Design pressure in bara. */
  private double designPressure = 0.0;

  /** Design pressure margin factor. */
  private double designPressureMargin = 1.10;

  /** Design temperature margin above max operating in Celsius. */
  private double designTemperatureMarginC = 25.0;

  /** Membrane replacement interval in months. */
  private int membraneLifeMonths = 60;

  /** Feed-side pressure drop in bar. */
  private double feedPressureDrop = 0.5;

  /** Permeate-side pressure drop in bar. */
  private double permeatePressureDrop = 0.2;

  /** Stage cut (permeate fraction). */
  private double stageCut = 0.0;

  /** Permeate purity (mole fraction of target component). */
  private double permeatePurity = 0.0;

  /** Total weight of all modules in kg. */
  private double totalModuleWeight = 0.0;

  /** Skid weight including frame in kg. */
  private double totalSkidWeight = 0.0;

  /** Skid footprint in m2. */
  private double skidFootprint = 0.0;

  /** Allowable stress for housing material in MPa. */
  private double allowableStressMPa = 137.9; // SA-516-70 at moderate temp

  /**
   * Constructor for MembraneMechanicalDesign.
   *
   * @param equipment the membrane separator equipment
   */
  public MembraneMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    super.calcDesign();

    MembraneSeparator membrane = (MembraneSeparator) getProcessEquipment();
    if (membrane.getInletStream() == null || membrane.getInletStream().getThermoSystem() == null) {
      throw new IllegalStateException("Membrane sizing requires a connected feed");
    }

    double feedPressure = membrane.getInletStream().getPressure("bara");
    double feedFlowMoleSec = membrane.getInletStream().getFlowRate("mole/sec");
    double permeateFlow = membrane.getPermeateStream().getFlowRate("mole/sec");
    stageCut = feedFlowMoleSec > 0 ? permeateFlow / feedFlowMoleSec : Double.NaN;

    double area = membrane.getMembraneArea();
    if (!(area > 0.0) && designPermeateFlux > 0.0 && permeateFlow > 0.0
        && membrane.getCalculationIdentifier() != null) {
      area = permeateFlow / designPermeateFlux;
    }
    if (!Double.isFinite(area) || area <= 0.0) {
      throw new IllegalStateException(
          "Specify active membrane area or a design permeate flux and solve a positive permeate duty");
    }
    boolean spiralWound = "SPIRAL_WOUND".equals(moduleType);
    double elementArea = Double.isFinite(areaPerModule) ? areaPerModule : (spiralWound ? 40.0 : 100.0);
    double requiredElements = Math.ceil(area / elementArea);
    if (requiredElements > Integer.MAX_VALUE) {
      throw new IllegalArgumentException("Required membrane element count exceeds supported range");
    }
    totalMembraneArea = area;
    numberOfModules = (int) requiredElements;
    int housings = spiralWound ? (int) Math.ceil(numberOfModules / 6.0) : numberOfModules;
    housingDiameter = spiralWound ? 0.2 : 0.3;
    housingLength = spiralWound ? 6.0 : 1.2;

    // === Design Pressure ===
    designPressure = feedPressure * designPressureMargin;

    // === Housing Wall Thickness (ASME VIII Div 1) ===
    // t = PR / (SE - 0.6P) + CA
    double pMPa = Math.max(0.0, designPressure - 1.01325) * 0.1;
    double denominator = allowableStressMPa * getJointEfficiency() - 0.6 * pMPa;
    if (!(denominator > 0.0) || !Double.isFinite(denominator)) {
      throw new IllegalArgumentException("Housing design pressure exceeds shell correlation range");
    }
    double structuralThicknessMm = pMPa * housingDiameter * 500.0 / denominator;
    housingWallThickness = Math.max(structuralThicknessMm, 4.0) + getCorrosionAllowance();

    // === Weight Estimation ===
    double steelDensity = 7850.0;
    double shellVolume = Math.PI * housingDiameter * housingLength * (housingWallThickness / 1000.0);
    double singleHousingWeight = shellVolume * steelDensity;

    // Module internals weight
    double internalsWeightPerModule;
    if ("SPIRAL_WOUND".equals(moduleType)) {
      internalsWeightPerModule = 15.0 * (elementArea / 40.0); // ~15 kg per element
    } else {
      internalsWeightPerModule = 25.0; // hollow fiber cartridge
    }

    totalModuleWeight = housings * singleHousingWeight + numberOfModules * internalsWeightPerModule;

    // Skid: frame, piping, instrumentation add ~40%
    totalSkidWeight = totalModuleWeight * 1.40;

    // === Dimensions ===
    // Modules arranged in rows
    int modulesPerRow = Math.min(housings, 6);
    int rows = (int) Math.ceil((double) housings / modulesPerRow);
    double skidLength = modulesPerRow * (housingLength + 0.3) + 1.0;
    double skidWidth = rows * (housingDiameter + 0.5) + 1.0;
    skidFootprint = skidLength * skidWidth;

    // === Set base class fields ===
    innerDiameter = housingDiameter;
    outerDiameter = housingDiameter + 2.0 * housingWallThickness / 1000.0;
    wallThickness = housingWallThickness / 1000.0;
    tantanLength = housingLength;
    moduleLength = skidLength;
    moduleWidth = skidWidth;
    moduleHeight = 2.5;
    setWeightTotal(totalSkidWeight);
  }

  /**
   * Gets the module configuration type.
   *
   * @return "HOLLOW_FIBER" or "SPIRAL_WOUND"
   */
  public String getModuleType() {
    return moduleType;
  }

  /**
   * Sets the module configuration type.
   *
   * @param moduleType "HOLLOW_FIBER" or "SPIRAL_WOUND"
   */
  public void setModuleType(String moduleType) {
    if (!"SPIRAL_WOUND".equals(moduleType) && !"HOLLOW_FIBER".equals(moduleType)) {
      throw new IllegalArgumentException("Choose HOLLOW_FIBER or SPIRAL_WOUND");
    }
    this.moduleType = moduleType;
  }

  /**
   * Gets the number of modules.
   *
   * @return number of modules
   */
  public int getNumberOfModules() {
    return numberOfModules;
  }

  /**
   * Gets the total membrane area.
   *
   * @return area in m2
   */
  public double getTotalMembraneArea() {
    return totalMembraneArea;
  }

  /**
   * Gets the stage cut.
   *
   * @return stage cut (0-1)
   */
  public double getStageCut() {
    return stageCut;
  }

  /**
   * Gets the housing wall thickness.
   *
   * @return wall thickness in mm
   */
  public double getHousingWallThickness() {
    return housingWallThickness;
  }

  /**
   * Gets the total skid weight.
   *
   * @return weight in kg
   */
  public double getTotalSkidWeight() {
    return totalSkidWeight;
  }

  /**
   * Gets the skid footprint.
   *
   * @return footprint in m2
   */
  public double getSkidFootprint() {
    return skidFootprint;
  }

  /**
   * Sets the membrane area per module.
   *
   * @param area area in m2
   */
  public void setAreaPerModule(double area) {
    if (!Double.isFinite(area) || area <= 0.0) {
      throw new IllegalArgumentException("Element area must be positive and finite in m2");
    }
    this.areaPerModule = area;
  }

  /**
   * Specifies the net permeate flux for area sizing from a solved permeate flow. Use a value measured or guaranteed for
   * the selected feed, pressures and separation duty.
   *
   * @param flux net permeate flux in mol/(m2 s)
   */
  public void setDesignPermeateFlux(double flux) {
    if (!Double.isFinite(flux) || flux <= 0.0) {
      throw new IllegalArgumentException("Permeate flux must be finite and positive in mol/(m2 s)");
    }
    designPermeateFlux = flux;
  }

  /**
   * Sets the membrane replacement interval.
   *
   * @param months replacement interval in months
   */
  public void setMembraneLifeMonths(int months) {
    this.membraneLifeMonths = months;
  }

  /**
   * Gets the membrane replacement interval.
   *
   * @return interval in months
   */
  public int getMembraneLifeMonths() {
    return membraneLifeMonths;
  }

  /**
   * Gets the total module weight.
   *
   * @return weight in kg
   */
  public double getTotalModuleWeight() {
    return totalModuleWeight;
  }
}
