package neqsim.process.mechanicaldesign.separator;

import java.awt.BorderLayout;
import java.awt.Container;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.costestimation.separator.SeparatorCostEstimate;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.SeparatorInterface;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.separator.entrainment.DropletSizeDistribution;
import neqsim.process.equipment.separator.entrainment.GradeEfficiencyCurve;
import neqsim.process.equipment.separator.entrainment.InletDeviceModel;
import neqsim.process.equipment.separator.entrainment.SeparatorPerformanceCalculator;
import neqsim.process.equipment.separator.sectiontype.SeparatorSection;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.data.ProcessDesignParameters;
import neqsim.process.mechanicaldesign.designstandards.JointEfficiencyPlateStandard;
import neqsim.process.mechanicaldesign.designstandards.MaterialPlateDesignStandard;
import neqsim.process.mechanicaldesign.designstandards.PressureVesselDesignStandard;
import neqsim.process.mechanicaldesign.designstandards.SeparatorDesignStandard;
import neqsim.process.mechanicaldesign.separator.internals.DemistingInternal;
import neqsim.thermo.system.SystemInterface;

/**
 * SeparatorMechanicalDesign class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class SeparatorMechanicalDesign extends MechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Basis for the last calculated wall, absent for imported geometry. */
  private WallThicknessBasis wallThicknessBasis;

  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(SeparatorMechanicalDesign.class);
  /**
   * Gas load factor (K-factor) for Souders-Brown equation [m/s]. Default 0.107 for mesh demister.
   */
  double gasLoadFactor = 0.107;
  /**
   * Volume safety factor for design flow calculations. Default 1.0 (no margin).
   */
  double volumeSafetyFactor = 1.0;
  /**
   * Gas area fraction (1 - liquid level fraction). Default 0.5 for 50% liquid level.
   */
  double Fg = 0.5;
  /** Liquid retention time in seconds. Default 120s (2 minutes). */
  double retentionTime = 120.0;

  // ============================================================================
  // Process Design Parameters (loaded from TechnicalRequirements_Process)
  // ============================================================================

  /** Design pressure margin factor (e.g., 1.10 for 10% margin). */
  private double designPressureMargin = 1.10;

  /** Design temperature margin above max operating in Celsius. */
  private double designTemperatureMarginC = 25.0;

  /** Minimum design temperature in Celsius (material limit). */
  private double minDesignTemperatureC = -46.0;

  /** Foam allowance factor for liquid level (1.0 = no foam, 1.5 = 50% foam). */
  private double foamAllowanceFactor = 1.0;

  /** Design droplet diameter for gas-liquid separation in micrometers. */
  private double dropletDiameterGasLiquid = 100.0;

  /** Design droplet diameter for liquid-liquid separation in micrometers. */
  private double dropletDiameterLiquidLiquid = 500.0;

  /** Maximum gas velocity limit in m/s. */
  private double maxGasVelocity = 3.0;

  /** Maximum liquid outlet velocity in m/s. */
  private double maxLiquidVelocity = 1.0;

  /** Minimum oil retention time in minutes. */
  private double minOilRetentionTime = 2.0;

  /** Minimum water retention time in minutes. */
  private double minWaterRetentionTime = 3.0;

  // ============================================================================
  // Demister/Mist Eliminator Parameters
  // ============================================================================

  /** Demister pad pressure drop in mbar. */
  private double demisterPressureDrop = 1.5;

  /** Wire mesh demister void fraction (typically 0.97-0.99). */
  private double demisterVoidFraction = 0.98;

  /** Demister pad thickness in mm. */
  private double demisterThickness = 150.0;

  /** Demister pad wire diameter in mm. */
  private double demisterWireDiameter = 0.28;

  /** Inlet device K-factor reduction (1.0 = no reduction). */
  private double inletDeviceKFactor = 0.85;

  /** Demister type: "wire_mesh", "vane_pack", "cyclone". */
  private String demisterType = "wire_mesh";

  /** Demister database sub-type description (e.g. "High Efficiency"). Empty selects the first record of the type. */
  private String demisterSubType = "";

  /**
   * Whether the physics-based separation-efficiency model (entrainment + carry-under from droplet physics and the
   * internals database) is applied during {@code run()}. Default false preserves the legacy behaviour of no entrainment
   * / manually specified entrainment.
   */
  private boolean efficiencyModelEnabled = false;

  // ============================================================================
  // Liquid level design parameters (as fraction of internal diameter for
  // horizontal separators)
  /** High-High Liquid Level (HHLL) as fraction of ID. Typically ~0.80-0.85. */
  private double hhllFraction = 0.80;
  /** High Liquid Level (HLL) as fraction of ID. Typically ~0.70-0.75. */
  private double hllFraction = 0.70;
  private String lastGeometryCalculation;

  /** Normal Liquid Level (NLL) as fraction of ID. Typically ~0.50-0.60. */
  private double nllFraction = 0.50;
  /** Low Liquid Level (LLL) as fraction of ID. Typically ~0.30-0.40. */
  private double lllFraction = 0.30;
  /** Low-Low Liquid Level (LLLL) as fraction of ID. Typically ~0.15-0.20. */
  private double llllFraction = 0.15;

  // Three-phase separator interface levels (as fraction of ID)
  /** High Interface Level (HIL) - oil/water interface. */
  private double hilFraction = 0.25;
  /** Normal Interface Level (NIL) - oil/water interface. */
  private double nilFraction = 0.20;
  /** Low Interface Level (LIL) - oil/water interface. */
  private double lilFraction = 0.15;
  /** Weir height as fraction of ID. */
  private double weirFraction = 0.25;

  // Effective lengths (calculated based on internals)
  /** Effective length for liquid separation/retention [m]. */
  private double effectiveLengthLiquid = 0.0;
  /** Effective length for gas separation/demisting [m]. */
  private double effectiveLengthGas = 0.0;
  /** Distance from inlet to perforated plate [m]. */
  private double inletToPerforatedPlate = 0.0;
  /** Distance from perforated plate to weir plate [m]. */
  private double perforatedPlateToWeir = 0.0;
  /** Distance from inlet to gas demister [m]. */
  private double inletToGasDemister = 0.0;

  // ============================================================================
  // Internals elevations.
  //
  // Reference frame: all elevations are in metres from the Bottom Tangent Line
  // (BTL) of the vessel, positive upward.
  //
  // For each internal we store the elevation of the GAS-FACING SURFACE that is
  // most relevant to free-path / vertical-distance calculations:
  // - Inlet nozzle: centreline elevation
  // - Inlet device: TOP face of the device (the surface gas leaves through)
  // - Mesh pad / vane pack: BOTTOM face (the surface gas enters through);
  // the corresponding TOP elevation is derived = bottom + thickness.
  // - Cyclones (in GasScrubberMechanicalDesign):
  // cycloneDeckElevation = BOTTOM of the cyclone tubes (= top face of the
  // deck plate, i.e. the gas-inlet face of the cyclones);
  // cycloneTopElevation = deck + cycloneLength.
  //
  // Defaults are 0.0, which means "not set" - callers must check before use.
  // ============================================================================
  /** Inlet nozzle centreline elevation from BTL [m]. */
  private double inletNozzleElevation = 0.0;
  /**
   * Inlet device top face elevation from BTL [m]. The free-path height for carry-over correlations is measured from
   * this surface up to the bottom of the next gas-side internal (mesh pad / vane pack / cyclone deck).
   */
  private double inletDeviceTopElevation = 0.0;
  /** Mesh pad bottom face elevation from BTL [m]. */
  private double meshPadBottomElevation = 0.0;

  // Nozzle sizes
  /** Inlet nozzle internal diameter [m]. */
  private double inletNozzleID = 0.0;
  /** Gas outlet nozzle internal diameter [m]. */
  private double gasOutletNozzleID = 0.0;
  /** Oil outlet nozzle internal diameter [m]. */
  private double oilOutletNozzleID = 0.0;
  /** Water outlet nozzle internal diameter [m]. */
  private double waterOutletNozzleID = 0.0;
  /** Positive water outlet bore supplied by the design basis. */
  private boolean waterOutletNozzleSpecified;

  // ============================================================================
  // Entrainment Performance Results (populated from
  // SeparatorPerformanceCalculator)
  // ============================================================================

  /** Whether detailed entrainment calculation was used. */
  private boolean detailedEntrainmentUsed = false;
  /** Oil-in-gas entrainment fraction (volume basis) [0-1]. */
  private double oilInGasFraction = 0.0;
  /** Water-in-gas entrainment fraction (volume basis) [0-1]. */
  private double waterInGasFraction = 0.0;
  /** Gas-in-oil carry-under fraction (volume basis) [0-1]. */
  private double gasInOilFraction = 0.0;
  /** Gas-in-water carry-under fraction (volume basis) [0-1]. */
  private double gasInWaterFraction = 0.0;
  /** Oil-in-water entrainment fraction (volume basis) [0-1]. */
  private double oilInWaterFraction = 0.0;
  /** Water-in-oil entrainment fraction (volume basis) [0-1]. */
  private double waterInOilFraction = 0.0;
  /** Overall gas-liquid separation efficiency [0-1]. */
  private double overallGasLiquidEfficiency = 0.0;
  /** Mist eliminator efficiency [0-1]. */
  private double mistEliminatorEfficiency = 0.0;
  /** K-factor utilization (actual/design) [0-1]. */
  private double kFactorUtilization = 0.0;
  /** Whether the mist eliminator is flooded. */
  private boolean mistEliminatorFlooded = false;
  /** Liquid-in-gas calibration factor. */
  private double liquidInGasCalibrationFactor = 1.0;
  /** Gas carry-under calibration factor. */
  private double gasCarryUnderCalibrationFactor = 1.0;
  /** Liquid-liquid calibration factor. */
  private double liquidLiquidCalibrationFactor = 1.0;
  /** JSON string from performance calculator toJson(). */
  private transient String entrainmentDetailJson = null;

  /**
   * Constructor for SeparatorMechanicalDesign.
   *
   * @param equipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public SeparatorMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
    costEstimate = new SeparatorCostEstimate(this);
  }

  /**
   * Returns the separator gas-outlet volumetric flow used by the generic mechanical-design capacity bridge.
   *
   * @return actual gas volumetric flow in cubic metres per hour, or {@link Double#NaN} when unavailable
   */
  @Override
  protected double getOperatingGasVolumeFlow() {
    if (!(getProcessEquipment() instanceof Separator)) {
      return Double.NaN;
    }
    try {
      return ((Separator) getProcessEquipment()).getGasOutStream().getFlowRate("m3/hr");
    } catch (RuntimeException ex) {
      return Double.NaN;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void readDesignSpecifications() {
    wallThicknessBasis = null;
    super.readDesignSpecifications();
    if (getDesignStandard().containsKey("material plate design codes")) {
      ((MaterialPlateDesignStandard) getDesignStandard().get("material plate design codes"))
          .readMaterialDesignStandard("Carbon Steel Plates and Sheets", "SA-516", "55", 1);
    } else {
      logger.info("no material plate design codes specified");
    }
    if (getDesignStandard().containsKey("pressure vessel design code")) {
      logger.info("pressure vessel code standard: {}",
          getDesignStandard().get("pressure vessel design code").getStandardName());
      wallThickness = ((PressureVesselDesignStandard) getDesignStandard().get("pressure vessel design code"))
          .calcWallThickness();
    } else {
      logger.info("no pressure vessel code standard specified");
    }

    loadProcessDesignParameters();

  }

  /** {@inheritDoc} */
  @Override
  public void displayResults() {
    JFrame dialog = new JFrame("Unit design " + getProcessEquipment().getName());
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new BorderLayout());

    String[] names = {"Name", "Value", "Unit"};
    String[][] table = new String[16][3]; // createTable(getProcessEquipment().getName());

    table[1][0] = "Separator Inner Diameter";
    table[1][1] = Double.toString(getInnerDiameter());
    table[1][2] = "m";

    table[2][0] = "Separator TanTan Length";
    table[2][1] = Double.toString(getTantanLength());
    table[2][2] = "m";

    table[3][0] = "Wall thickness";
    table[3][1] = Double.toString(getWallThickness());
    table[3][2] = "m";

    table[4][0] = "Empty Vessel Weight Weight";
    table[4][1] = Double.toString(getWeigthVesselShell());
    table[4][2] = "kg";

    table[5][0] = "Internals+Nozzle Weight";
    table[5][1] = Double.toString(getWeigthInternals());
    table[5][2] = "kg";

    table[8][0] = "Module Length";
    table[8][1] = Double.toString(getModuleLength());
    table[8][2] = "m";

    table[9][0] = "Module Height";
    table[9][1] = Double.toString(getModuleHeight());
    table[9][2] = "m";

    table[10][0] = "Module Width";
    table[10][1] = Double.toString(getModuleWidth());
    table[10][2] = "m";

    table[11][0] = "Module Total Weight";
    table[11][1] = Double.toString(getWeightTotal());
    table[11][2] = "kg";

    // table[5][0] = "Module Total Cost";
    // // table[5][1] = Double.toString(getMod());
    // table[5][2] = "kg";
    JTable Jtab = new JTable(table, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.setSize(800, 600); // pack();
    // dialog.pack();
    dialog.setVisible(true);
  }

  /**
   * Loads the mechanical design basis before applying equipment-specific hydraulics.
   */
  protected void prepareVesselDesign() {
    super.calcDesign();
  }

  /**
   * Reports the geometry policy of the last successful standard vessel calculation.
   *
   * @return sizing method or null before a calculation
   */
  public String getLastGeometryCalculation() {
    return lastGeometryCalculation;
  }

  /**
   * Resizes the shared process vessel and synchronizes the standard gas rating basis immediately. Use
   * {@link #calcDesignForSpecifiedGeometry()} to retain installed dimensions.
   */
  @Override
  public void calcDesign() {
    double oldDiameter = innerDiameter;
    double oldLength = tantanLength;
    calculateVesselDesign(true);
    Separator separator = (Separator) getProcessEquipment();
    if (getClass() == SeparatorMechanicalDesign.class && separator.getMechanicalDesign() == this) {
      CapacityConstraint normal = separator.getCapacityConstraints().get("gasLoadFactor");
      if (normal == null || normal.getSource() == CapacityConstraint.ConstraintSource.DEFAULT
          || normal.getSource() == CapacityConstraint.ConstraintSource.AUTO_SIZE) {
        separator.setDesignGasLoadFactor(gasLoadFactor);
        if (normal != null) {
          normal.setDataSource("mechanicalDesign").setSource(CapacityConstraint.ConstraintSource.AUTO_SIZE);
        }
      }
      separator.setDesignLiquidLevelFraction(1.0 - Fg);
      lastGeometryCalculation = "calcDesign sized and applied dimensions";
      if (oldDiameter != innerDiameter || oldLength != tantanLength) {
        logger.warn(
            "{} calcDesign replaced diameter and tangent length ({} x {} m) with {} x {} m. "
                + "Use calcDesignForSpecifiedGeometry() to retain supplied dimensions.",
            separator.getName(), oldDiameter, oldLength, innerDiameter, tantanLength);
      }
    }
  }

  /**
   * Calculates the pressure wall, weight and gas capacity using the current internal diameter and tangent length in
   * metres. Use this on a solved two- or three-phase separator with a specified operating envelope. The wall
   * calculation replaces any imported wall thickness. It does not verify liquid residence time or vessel fitness. A
   * subsequent {@link #calcDesign()} sizes the vessel again.
   *
   * @throws IllegalArgumentException for invalid dimensions or horizontal liquid area fraction
   * @throws UnsupportedOperationException for equipment with a specialized mechanical design
   */
  public void calcDesignForSpecifiedGeometry() {
    if (getClass() != SeparatorMechanicalDesign.class) {
      throw new UnsupportedOperationException("Specified geometry requires the standard separator design");
    }
    if (!Double.isFinite(innerDiameter) || innerDiameter <= 0.0 || !Double.isFinite(tantanLength)
        || tantanLength <= 0.0) {
      throw new IllegalArgumentException("Specify finite positive separator diameter and tangent length in metres");
    }
    Separator separator = (Separator) getProcessEquipment();
    double liquidFraction = separator.getDesignLiquidLevelFraction();
    if ("horizontal".equals(separator.getOrientation())
        && (!Double.isFinite(liquidFraction) || liquidFraction < 0.0 || liquidFraction > 1.0)) {
      throw new IllegalArgumentException("Horizontal separator design liquid area fraction must be in [0, 1]");
    }
    calculateVesselDesign(false);
    lastGeometryCalculation = "calcDesignForSpecifiedGeometry retained supplied dimensions";
  }

  /**
   * Uses one final geometry for the pressure wall, internals, volume and weight correlations.
   *
   * @param sizeGeometry true to determine dimensions hydraulically, false to retain the supplied dimensions
   */
  private void calculateVesselDesign(boolean sizeGeometry) {
    prepareVesselDesign();

    Separator separator = (Separator) getProcessEquipment();
    separator.getThermoSystem().initPhysicalProperties();
    if (sizeGeometry) {
      CapacityConstraint normal = separator.getCapacityConstraints().get("gasLoadFactor");
      if (getClass() == SeparatorMechanicalDesign.class && separator.getMechanicalDesign() == this && normal != null
          && normal.getSource() != CapacityConstraint.ConstraintSource.DEFAULT
          && normal.getSource() != CapacityConstraint.ConstraintSource.AUTO_SIZE
          && !isProcessDesignParameterOverridden("GasLoadFactor")) {
        gasLoadFactor = separator.getDesignGasLoadFactor();
      }
      separator.setDesignLiquidLevelFraction(1.0 - Fg);
    }

    double emptyVesselWeight = 0.0;
    double internalsWeight = 0.0;
    double externalNozzelsWeight = 0.0;
    double pipingWeight = 0.0;
    double structualWeight = 0.0;
    double electricalWeight = 0.0;
    double totalSkidWeight = 0.0;

    // double moduleWidth = 0.0, moduleHeight = 0.0, moduleLength = 0.0;
    double gasDensity = ((SeparatorInterface) getProcessEquipment()).getThermoSystem().getPhase(0)
        .getPhysicalProperties().getDensity();

    double liqDensity = ((SeparatorInterface) getProcessEquipment()).getThermoSystem().getPhase(1)
        .getPhysicalProperties().getDensity();
    double liqViscosity = ((SeparatorInterface) getProcessEquipment()).getThermoSystem().getPhase(1)
        .getPhysicalProperties().getViscosity();
    if (((SeparatorInterface) getProcessEquipment()).getThermoSystem().getNumberOfPhases() == 1) {
      liqDensity = getDefaultLiquidDensity();
      liqViscosity = getDefaultLiquidViscosity();
    }
    // Design gas volumetric flow used for Souders-Brown diameter sizing, stored in
    // m3/hr so the derived "design volume flow" capacity constraint is consistent with
    // getOperatingVolumeFlow() (also m3/hr). The diameter calculation below converts back
    // to m3/s. Use the same actual volume basis as the gas-load rating.
    maxDesignVolumeFlow = volumeSafetyFactor * separator.getThermoSystem().getPhase(0).getFlowRate("m3/hr");

    double allowableGasVelocity = Math.min(this.maxGasVelocity,
        gasLoadFactor * Math.sqrt((liqDensity - gasDensity) / gasDensity));
    double gasAreaFraction = "horizontal".equals(separator.getOrientation()) ? Fg : 1.0;
    double liquidAreaFraction = "horizontal".equals(separator.getOrientation()) ? 1.0 - Fg : 1.0;

    if (sizeGeometry) {
      innerDiameter = Math.sqrt(4.0 * (getMaxDesignVolumeFlow() / 3600.0)
          / (neqsim.thermo.ThermodynamicConstantsInterface.pi * allowableGasVelocity * gasAreaFraction));

      // Calculate max allowable gas volume flow based on sized diameter
      // This is the design capacity used for capacity utilization calculations
      double crossSectionalArea = Math.PI * Math.pow(innerDiameter / 2.0, 2);
      maxDesignGassVolumeFlow = allowableGasVelocity * crossSectionalArea * gasAreaFraction * 3600.0;

      // alternative design
      double bubbleDiameter = 250.0e-6;
      double bubVelocity = 9.82 * Math.pow(bubbleDiameter, 2.0) * (liqDensity - gasDensity) / 18.0 / liqViscosity;
      double Ar = ((SeparatorInterface) getProcessEquipment()).getThermoSystem().getLiquidVolume() / 1e5 / bubVelocity;
      double Daim = Math.sqrt(Ar / 4.0);
      double Length2 = 4.0 * Daim;

      if (Daim > innerDiameter) {
        innerDiameter = Daim;
        tantanLength = Length2;
      }
      gasAreaFraction = sizeForLiquidHoldup(separator, liquidAreaFraction, maxDesignVolumeFlow / 3600.0,
          allowableGasVelocity);
    } else {
      // The installed geometry supplies area. No liquid holdup sizing or level adjustment in this pass.
      sizedAsScrubber = false;
      scrubberCyclones = false;
      if ("horizontal".equals(separator.getOrientation())) {
        gasAreaFraction = 1.0 - separator.getDesignLiquidLevelFraction();
      }
    }
    maxDesignGassVolumeFlow = allowableGasVelocity * Math.PI * innerDiameter * innerDiameter / 4.0 * gasAreaFraction
        * 3600.0;
    maxDesignVolumeFlow = maxDesignGassVolumeFlow;
    updateWallThicknessForSizedDiameter();
    // calculating from standard codes
    // sepLength = innerDiameter * 2.0;
    emptyVesselWeight = 0.032 * getWallThickness() * 1e3 * innerDiameter * 1e3 * tantanLength;

    setOuterDiameter(innerDiameter + 2.0 * getWallThickness());
    for (SeparatorSection sep : separator.getSeparatorSections()) {
      sep.setOuterDiameter(getOuterDiameter());
      sep.getMechanicalDesign().calcDesign();
      internalsWeight += sep.getMechanicalDesign().getTotalWeight();
    }

    // System.out.println("internal weight " + internalsWeight);

    externalNozzelsWeight = 0.0; // need to be implemented
    double Wv = emptyVesselWeight + internalsWeight + externalNozzelsWeight;
    pipingWeight = Wv * 0.4;
    structualWeight = Wv * 0.1;
    electricalWeight = Wv * 0.08;
    totalSkidWeight = Wv + pipingWeight + structualWeight + electricalWeight;
    moduleWidth = innerDiameter * 2;
    moduleLength = tantanLength * 1.5;
    moduleHeight = innerDiameter * 2 + 1.0;
    // }

    /*
     * System.out.println("wall thickness: " + separator.getName() + " " + getWallThickness() + " m");
     * System.out.println("separator dry weigth: " + emptyVesselWeight + " kg");
     * System.out.println("total skid weigth: " + totalSkidWeight + " kg"); System.out.println("foot print: width:" +
     * moduleWidth + " length " + moduleLength + " height " + moduleHeight + " meter.");
     * System.out.println("mechanical price: " + materialsCost + " kNOK");
     */
    setWeigthVesselShell(emptyVesselWeight);

    // tantanLength = innerDiameter * 5;
    setInnerDiameter(innerDiameter);

    setOuterDiameter(outerDiameter);

    setWeightElectroInstrument(electricalWeight);

    setWeightNozzle(externalNozzelsWeight);

    setWeightPiping(pipingWeight);

    setWeightStructualSteel(structualWeight);

    setWeightTotal(totalSkidWeight);

    setWeigthInternals(internalsWeight);

    // Vessel internal volume (m3) - used as the Turton capacity basis for cost estimation.
    setVolumeTotal(
        neqsim.thermo.ThermodynamicConstantsInterface.pi * Math.pow(innerDiameter / 2.0, 2.0) * tantanLength);

    setWallThickness(wallThickness);

    setModuleHeight(moduleHeight);

    setModuleWidth(moduleWidth);

    setModuleLength(moduleLength);

    if (inletNozzleID <= 0.0) {
      calcInletNozzleID();
    }
    if (gasOutletNozzleID <= 0.0) {
      calcGasOutletNozzleID();
    }
    if (oilOutletNozzleID <= 0.0) {
      calcOilOutletNozzleID();
    }
    calcWaterOutletNozzleID();

    // Populate entrainment performance results if detailed calculation is enabled
    populateEntrainmentResults();
  }

  /**
   * Updates pressure-wall thickness and outside diameter after the final sizing decision, before calculating shell,
   * internals and module weights. Without a pressure-vessel standard, retains the specified wall thickness.
   */
  protected void updateWallThicknessForSizedDiameter() {
    wallThicknessBasis = null;
    if (getDesignStandard().containsKey("pressure vessel design code")) {
      PressureVesselDesignStandard code = (PressureVesselDesignStandard) getDesignStandard()
          .get("pressure vessel design code");
      double pressureWall = code.calcWallThickness(innerDiameter);
      double minimumWall = minimumPracticalWallThickness(innerDiameter);
      wallThickness = Math.max(pressureWall, minimumWall);
      // An override may use a different pressure or material model. Only describe the known implementation.
      if (code.getClass() == PressureVesselDesignStandard.class) {
        wallThicknessBasis = new WallThicknessBasis(code, "maxOperatingPressure", innerDiameter, pressureWall,
            minimumWall);
      }
    }
    outerDiameter = innerDiameter + 2.0 * wallThickness;
  }

  /**
   * Returns the sizing snapshot only while it still describes the reported shell geometry.
   *
   * @return captured basis or null for a specified or subsequently modified shell
   */
  WallThicknessBasis getWallThicknessBasis() {
    return wallThicknessBasis != null && wallThicknessBasis.innerDiameterM == innerDiameter && wallThickness == Math
        .max(wallThicknessBasis.pressureThicknessM, wallThicknessBasis.minimumPracticalThicknessM) ? wallThicknessBasis
            : null;
  }

  /**
   * Inputs and competing wall thicknesses at the final diameter. The design standards are mutable, so a later JSON
   * export cannot reliably reconstruct the calculation from their current settings.
   */
  static final class WallThicknessBasis implements java.io.Serializable {
    private static final long serialVersionUID = 1L;
    final String standard;
    final String pressureSource;
    final double pressureBar;
    final double innerDiameterM;
    final double allowableStressMPa;
    final double jointEfficiency;
    final double corrosionAllowanceMm;
    final double pressureThicknessM;
    final double minimumPracticalThicknessM;

    /**
     * Captures the values read by {@link PressureVesselDesignStandard#calcWallThickness(double)}. Its one-argument
     * overload passes maximum operating pressure directly to the differential-pressure calculation.
     *
     * @param code pressure vessel standard used for this sizing pass
     * @param pressureSource response field supplying pressure for this sizing path
     * @param diameter sized inside diameter in metres
     * @param pressureWall code result including corrosion allowance in metres
     * @param minimumWall practical lower bound in metres
     */
    WallThicknessBasis(PressureVesselDesignStandard code, String pressureSource, double diameter, double pressureWall,
        double minimumWall) {
      MechanicalDesign design = code.getEquipment();
      standard = code.getStandardName();
      this.pressureSource = pressureSource;
      pressureBar = design.getMaxOperationPressure();
      innerDiameterM = diameter;
      allowableStressMPa = ((MaterialPlateDesignStandard) design.getDesignStandard().get("material plate design codes"))
          .getDivisionClass();
      jointEfficiency = ((JointEfficiencyPlateStandard) design.getDesignStandard()
          .get("plate Joint Efficiency design codes")).getJEFactor();
      corrosionAllowanceMm = design.getCorrosionAllowance();
      pressureThicknessM = pressureWall;
      minimumPracticalThicknessM = minimumWall;
    }
  }

  /**
   * Returns the minimum practical wall thickness of a pressure vessel for rigidity and handling, including a 2 mm
   * corrosion allowance (Sinnott, Coulson and Richardson's Chemical Engineering Vol. 6, Section 13.5): 5 mm up to 1 m
   * diameter, 7 mm to 2 m, 9 mm to 2.5 m, 10 mm to 3 m and 12 mm above. The pressure thickness governs when larger.
   *
   * @param innerDiameter inside diameter in m
   * @return minimum wall thickness in m
   */
  public static double minimumPracticalWallThickness(double innerDiameter) {
    if (Double.isNaN(innerDiameter) || innerDiameter <= 0) {
      return 0.0;
    }
    double mm = innerDiameter <= 1.0 ? 5.0
        : innerDiameter <= 2.0 ? 7.0 : innerDiameter <= 2.5 ? 9.0 : innerDiameter <= 3.0 ? 10.0 : 12.0;
    return mm / 1000.0;
  }

  /**
   * Performs the sizing calculations without reading design specifications. This method is called by autoSize() after
   * design specs have been read and any user overrides have been applied.
   */
  public void performSizingCalculations() {
    lastGeometryCalculation = null;
    wallThicknessBasis = null;
    Separator separator = (Separator) getProcessEquipment();
    separator.getThermoSystem().initPhysicalProperties();

    double emptyVesselWeight = 0.0;
    double internalsWeight = 0.0;
    double externalNozzelsWeight = 0.0;
    double pipingWeight = 0.0;
    double structualWeight = 0.0;
    double electricalWeight = 0.0;
    double totalSkidWeight = 0.0;

    double gasDensity = separator.getThermoSystem().getPhase(0).getPhysicalProperties().getDensity();

    double liqDensity = getDefaultLiquidDensity();
    if (separator.getThermoSystem().getNumberOfPhases() > 1) {
      liqDensity = separator.getThermoSystem().getPhase(1).getPhysicalProperties().getDensity();
    }

    // Apply safety factor to flow. Stored in m3/hr (see calcDesign) so the derived
    // "design volume flow" capacity constraint uses consistent units; converted to m3/s
    // inside the diameter calculation below.
    maxDesignVolumeFlow = volumeSafetyFactor * separator.getThermoSystem().getPhase(0).getFlowRate("m3/hr");

    // Souders-Brown equation for max gas velocity
    double allowableGasVelocity = Math.min(this.maxGasVelocity,
        gasLoadFactor * Math.sqrt((liqDensity - gasDensity) / gasDensity));
    double gasAreaFraction = "horizontal".equals(separator.getOrientation()) ? Fg : 1.0;
    double liquidAreaFraction = "horizontal".equals(separator.getOrientation()) ? 1.0 - Fg : 1.0;

    // Calculate diameter based on the orientation-specific gas area.
    innerDiameter = Math.sqrt(4.0 * (maxDesignVolumeFlow / 3600.0)
        / (neqsim.thermo.ThermodynamicConstantsInterface.pi * allowableGasVelocity * gasAreaFraction));

    // Calculate max allowable gas volume flow based on sized diameter
    // This is the design capacity used for capacity utilization calculations
    double crossSectionalArea = Math.PI * Math.pow(innerDiameter / 2.0, 2);
    maxDesignGassVolumeFlow = allowableGasVelocity * crossSectionalArea * gasAreaFraction * 3600.0;

    gasAreaFraction = sizeForLiquidHoldup(separator, liquidAreaFraction, maxDesignVolumeFlow / 3600.0,
        allowableGasVelocity);
    maxDesignGassVolumeFlow = allowableGasVelocity * Math.PI * innerDiameter * innerDiameter / 4.0 * gasAreaFraction
        * 3600.0;
    maxDesignVolumeFlow = maxDesignGassVolumeFlow;
    updateWallThicknessForSizedDiameter();

    // Weight calculations
    emptyVesselWeight = 0.032 * getWallThickness() * 1e3 * innerDiameter * 1e3 * tantanLength;
    setOuterDiameter(innerDiameter + 2.0 * getWallThickness());

    // Calculate internals weight
    for (SeparatorSection sep : separator.getSeparatorSections()) {
      sep.setOuterDiameter(getOuterDiameter());
      sep.getMechanicalDesign().calcDesign();
      internalsWeight += sep.getMechanicalDesign().getTotalWeight();
    }

    externalNozzelsWeight = 0.0;
    double Wv = emptyVesselWeight + internalsWeight + externalNozzelsWeight;
    pipingWeight = Wv * 0.4;
    structualWeight = Wv * 0.1;
    electricalWeight = Wv * 0.08;
    totalSkidWeight = Wv + pipingWeight + structualWeight + electricalWeight;
    moduleWidth = innerDiameter * 2;
    moduleLength = tantanLength * 1.5;
    moduleHeight = innerDiameter * 2 + 1.0;

    setWeigthVesselShell(emptyVesselWeight);
    setInnerDiameter(innerDiameter);
    setWeigthInternals(internalsWeight);
    setOuterDiameter(outerDiameter);
    setWeightElectroInstrument(electricalWeight);
    setWeightNozzle(externalNozzelsWeight);
    setWeightPiping(pipingWeight);
    setWeightStructualSteel(structualWeight);
    setWeightTotal(totalSkidWeight);
    setModuleHeight(moduleHeight);
    setModuleWidth(moduleWidth);
    setModuleLength(moduleLength);

    // Calculate effective lengths based on typical internals layout
    // Inlet device typically occupies ~0.8m, weir plate near end
    effectiveLengthLiquid = tantanLength - 0.8; // Perforated plate to weir
    effectiveLengthGas = tantanLength * 0.64; // Perforated plate to demister

    // Calculate nozzle sizes
    calcInletNozzleID();
    calcGasOutletNozzleID();
    calcOilOutletNozzleID();
    calcWaterOutletNozzleID();

    // Set default liquid level fractions
    calculateDefaultLevelFractions();

    // Populate entrainment performance results if detailed calculation is enabled
    populateEntrainmentResults();
  }

  /** {@inheritDoc} */
  @Override
  public void setDesign() {
    Separator separator = (Separator) getProcessEquipment();
    // Geometry is stored in MechanicalDesign; Separator delegates to us.
    // We still call setInternalDiameter/setSeparatorLength to trigger side effects
    // (liquidLevel update, holdup volume recalculation).
    // The setters also mark a size as given by the user, so keep the origin it had before.
    boolean diameterSpecified = separator.isInternalDiameterSpecified();
    boolean lengthSpecified = separator.isSeparatorLengthSpecified();
    separator.setInternalDiameter(innerDiameter);
    separator.setSeparatorLength(tantanLength);
    separator.setGeometrySpecified(diameterSpecified, lengthSpecified);
    // Preserve existing provenance when calcDesign already synchronized the rating.
    if (separator.getDesignGasLoadFactor() != gasLoadFactor) {
      separator.setDesignGasLoadFactor(gasLoadFactor);
    }
    separator.setDesignLiquidLevelFraction(1.0 - Fg);
    // Synchronize inlet nozzle diameter if set
    if (inletNozzleID > 0) {
      separator.setInletPipeDiameter(inletNozzleID);
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns a separator-specific response with additional fields for vessel sizing, internals, and process design data.
   * </p>
   */
  @Override
  public SeparatorMechanicalDesignResponse getResponse() {
    return new SeparatorMechanicalDesignResponse(this);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns JSON with separator-specific fields.
   * </p>
   */
  @Override
  public String toJson() {
    return getResponse().toJson();
  }

  /**
   * Get gas load factor (K-factor).
   *
   * @return gas load factor
   */
  public double getGasLoadFactor() {
    return gasLoadFactor;
  }

  /**
   * Set gas load factor (K-factor).
   *
   * @param gasLoadFactor gas load factor [m/s], typically 0.07-0.15 for horizontal separators
   */
  public void setGasLoadFactor(double gasLoadFactor) {
    overrideProcessDesignParameter("GasLoadFactor");
    this.gasLoadFactor = gasLoadFactor;
  }

  /**
   * Get volume safety factor.
   *
   * @return volume safety factor
   */
  public double getVolumeSafetyFactor() {
    return volumeSafetyFactor;
  }

  /**
   * Set volume safety factor for design flow calculations.
   *
   * @param volumeSafetyFactor safety factor (typically 1.1-1.3)
   */
  public void setVolumeSafetyFactor(double volumeSafetyFactor) {
    overrideProcessDesignParameter("VolumetricDesignFactor");
    this.volumeSafetyFactor = volumeSafetyFactor;
  }

  /**
   * Get liquid level fraction (Fg).
   *
   * @return liquid level fraction
   */
  public double getFg() {
    return Fg;
  }

  /**
   * Set liquid level fraction (Fg = 1 - liquid level).
   *
   * @param fg gas area fraction
   */
  public void setFg(double fg) {
    overrideProcessDesignParameter("Fg");
    this.Fg = fg;
  }

  /**
   * Get retention time in seconds.
   *
   * @return retention time
   */
  public double getRetentionTime() {
    return retentionTime;
  }

  /**
   * Set retention time in seconds.
   *
   * @param retentionTime liquid retention time in seconds (typically 60-300s)
   */
  public void setRetentionTime(double retentionTime) {
    overrideProcessDesignParameter("LiquidRetentionTime");
    this.retentionTime = retentionTime;
  }

  // ==================== Liquid Level Calculations ====================

  /**
   * Calculate the High-High Liquid Level (HHLL) in meters. HHLL is the maximum safe operating level before emergency
   * shutdown.
   *
   * @return HHLL height in meters
   */
  public double getHHLL() {
    return hhllFraction * innerDiameter;
  }

  /**
   * Calculate the High Liquid Level (HLL) in meters. HLL triggers high level alarm.
   *
   * @return HLL height in meters
   */
  public double getHLL() {
    return hllFraction * innerDiameter;
  }

  /**
   * Calculate the Normal Liquid Level (NLL) in meters. NLL is the target operating level during normal operation.
   *
   * @return NLL height in meters
   */
  public double getNLL() {
    return nllFraction * innerDiameter;
  }

  /**
   * Calculate the Low Liquid Level (LLL) in meters. LLL triggers low level alarm.
   *
   * @return LLL height in meters
   */
  public double getLLL() {
    return lllFraction * innerDiameter;
  }

  /**
   * Calculate the Low-Low Liquid Level (LLLL) in meters. LLLL triggers emergency shutdown to prevent pump dry-running.
   *
   * @return LLLL height in meters
   */
  public double getLLLL() {
    return llllFraction * innerDiameter;
  }

  /**
   * Calculate the weir height in meters. The weir separates oil and water compartments in three-phase separators.
   *
   * @return weir height in meters
   */
  public double getWeirHeight() {
    return weirFraction * innerDiameter;
  }

  /**
   * Calculate the High Interface Level (HIL) in meters. HIL is the high oil/water interface level alarm point.
   *
   * @return HIL height in meters
   */
  public double getHIL() {
    return hilFraction * innerDiameter;
  }

  /**
   * Calculate the Normal Interface Level (NIL) in meters. NIL is the target oil/water interface level.
   *
   * @return NIL height in meters
   */
  public double getNIL() {
    return nilFraction * innerDiameter;
  }

  /**
   * Calculate the Low Interface Level (LIL) in meters. LIL is the low oil/water interface level alarm point.
   *
   * @return LIL height in meters
   */
  public double getLIL() {
    return lilFraction * innerDiameter;
  }

  // ==================== Effective Length Calculations ====================

  /**
   * Calculate effective length for liquid separation. This is typically: TanTan length - inlet device length - weir
   * plate distance.
   *
   * @return effective liquid separation length in meters
   */
  public double getEffectiveLengthLiquid() {
    if (effectiveLengthLiquid > 0) {
      return effectiveLengthLiquid;
    }
    // Default calculation: ~82% of tan-tan length
    // Accounts for inlet device (~0.8m) and weir plate position
    return tantanLength * 0.82;
  }

  /**
   * Calculate effective length for gas separation. This is typically: TanTan length - inlet device length - demister
   * position.
   *
   * @return effective gas separation length in meters
   */
  public double getEffectiveLengthGas() {
    if (effectiveLengthGas > 0) {
      return effectiveLengthGas;
    }
    // Default calculation: ~64% of tan-tan length
    // Accounts for inlet device and distance to demister
    return tantanLength * 0.64;
  }

  /**
   * Calculate liquid retention time based on effective length and NLL.
   *
   * @return liquid retention time in seconds
   */
  public double calcLiquidRetentionTime() {
    Separator separator = (Separator) getProcessEquipment();
    double liquidFlowRate = 0.0;
    if (separator.getThermoSystem().getNumberOfPhases() > 1) {
      liquidFlowRate = separator.getThermoSystem().getLiquidVolume() / 1e5; // m³/hr
    }
    if (liquidFlowRate < 1e-10) {
      return 0.0;
    }
    // Calculate liquid volume at NLL
    double liquidVolume = calcLiquidVolumeAtLevel(getNLL());
    return liquidVolume / (liquidFlowRate / 3600.0); // seconds
  }

  /**
   * Calculate liquid volume at a given level height for horizontal cylindrical vessel.
   *
   * @param levelHeight liquid level height in meters
   * @return liquid volume in m³
   */
  public double calcLiquidVolumeAtLevel(double levelHeight) {
    double r = innerDiameter / 2.0;
    double h = Math.min(levelHeight, innerDiameter);

    // Segment area of circular cross-section
    double theta = 2.0 * Math.acos((r - h) / r);
    double segmentArea = (r * r / 2.0) * (theta - Math.sin(theta));

    // Multiply by effective length
    return segmentArea * getEffectiveLengthLiquid();
  }

  /**
   * Calculate surge volume between NLL and HLL. This volume provides time buffer for control system response.
   *
   * @return surge volume in m³
   */
  public double calcSurgeVolume() {
    return calcLiquidVolumeAtLevel(getHLL()) - calcLiquidVolumeAtLevel(getNLL());
  }

  /**
   * Calculate surge time based on surge volume and liquid flow rate.
   *
   * @return surge time in seconds
   */
  public double calcSurgeTime() {
    Separator separator = (Separator) getProcessEquipment();
    double liquidFlowRate = 0.0;
    if (separator.getThermoSystem().getNumberOfPhases() > 1) {
      liquidFlowRate = separator.getThermoSystem().getLiquidVolume() / 1e5; // m³/hr
    }
    if (liquidFlowRate < 1e-10) {
      return 0.0;
    }
    return calcSurgeVolume() / (liquidFlowRate / 3600.0); // seconds
  }

  // ==================== Nozzle Size Calculations ====================

  /**
   * Calculate inlet nozzle diameter based on inlet momentum. Uses API 12J recommendations for maximum momentum.
   *
   * @return inlet nozzle ID in meters
   */
  public double calcInletNozzleID() {
    Separator separator = (Separator) getProcessEquipment();
    neqsim.thermo.system.SystemInterface thermoSystem = separator.getThermoSystem();

    if (thermoSystem == null) {
      inletNozzleID = 0.10; // Default 4" if no thermo system
      return inletNozzleID;
    }

    // Calculate total volumetric flow from all phases
    double totalVolumetricFlow = 0.0; // m³/hr
    double mixDensity = 0.0;
    double totalMassFlow = 0.0;

    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      double phaseFlowM3hr = thermoSystem.getPhase(i).getFlowRate("m3/hr");
      double phaseDensity = thermoSystem.getPhase(i).getDensity("kg/m3");
      double phaseMassFlow = phaseFlowM3hr * phaseDensity;

      totalVolumetricFlow += phaseFlowM3hr;
      totalMassFlow += phaseMassFlow;
    }

    if (totalVolumetricFlow > 0 && totalMassFlow > 0) {
      mixDensity = totalMassFlow / totalVolumetricFlow;
    } else {
      // Fallback to gas-only calculation
      if (thermoSystem.hasPhaseType("gas")) {
        int gasIdx = thermoSystem.getPhaseNumberOfPhase("gas");
        totalVolumetricFlow = thermoSystem.getPhase(gasIdx).getFlowRate("m3/hr");
        mixDensity = thermoSystem.getPhase(gasIdx).getDensity("kg/m3");
      }
    }

    if (totalVolumetricFlow <= 0 || mixDensity <= 0) {
      inletNozzleID = 0.10; // Default 4" if no flow
      return inletNozzleID;
    }

    // API 12J recommends ρv² < 8000 Pa for inlet devices
    // For revamp situations, use 16000 Pa
    double maxMomentum = 8000.0; // Pa (conservative)
    double maxVelocity = Math.sqrt(maxMomentum / mixDensity);

    // Calculate minimum nozzle area
    double minArea = (totalVolumetricFlow / 3600.0) / maxVelocity;
    inletNozzleID = Math.sqrt(4.0 * minArea / Math.PI);

    // Round up to nearest standard size (50mm increments)
    inletNozzleID = Math.max(0.05, Math.ceil(inletNozzleID / 0.05) * 0.05);

    return inletNozzleID;
  }

  /**
   * Calculate and store gas outlet nozzle diameter using actual gas flow in m3/s and a 20 m/s velocity limit. Selects
   * the gas phase by type, independently of its phase index. Rounds upward in 50 mm increments; absent gas or zero gas
   * flow gives a diameter of zero. Run the separator before sizing.
   *
   * @return gas outlet nozzle ID in meters
   */
  public double calcGasOutletNozzleID() {
    Separator separator = (Separator) getProcessEquipment();
    double gasFlowRate = getActualPhaseFlowRate(separator.getThermoSystem(), "gas");

    // Max gas velocity in outlet nozzle: 20 m/s
    double maxVelocity = 20.0;
    double minArea = gasFlowRate / maxVelocity;
    gasOutletNozzleID = Math.sqrt(4.0 * minArea / Math.PI);

    // Round the calculated diameter upward in 50 mm increments
    gasOutletNozzleID = Math.ceil(gasOutletNozzleID / 0.05) * 0.05;

    return gasOutletNozzleID;
  }

  /**
   * Calculate and store liquid outlet nozzle diameter using actual liquid flow in m3/s and a 1.5 m/s velocity limit.
   * For a two-outlet {@link Separator}, includes both oil and aqueous phases in the common liquid outlet. For a
   * {@link ThreePhaseSeparator}, includes only oil. Selects phases by type, independently of their indices. Rounds
   * upward in 25 mm increments with a 50 mm minimum, including absent liquid or zero flow. Run the separator before
   * sizing.
   *
   * @return oil outlet nozzle ID in meters
   */
  public double calcOilOutletNozzleID() {
    Separator separator = (Separator) getProcessEquipment();
    SystemInterface fluid = separator.getThermoSystem();
    double oilFlowRate = getActualPhaseFlowRate(fluid, "oil");
    if (!(separator instanceof ThreePhaseSeparator)) {
      oilFlowRate += getActualPhaseFlowRate(fluid, "aqueous");
    }

    // Max liquid velocity in outlet nozzle: 1.5 m/s
    double maxVelocity = 1.5;
    double minArea = oilFlowRate / maxVelocity;
    oilOutletNozzleID = Math.sqrt(4.0 * minArea / Math.PI);

    // Round the calculated diameter upward in 25 mm increments, minimum 50 mm
    oilOutletNozzleID = Math.max(0.05, Math.ceil(oilOutletNozzleID / 0.025) * 0.025);

    return oilOutletNozzleID;
  }

  /**
   * Screens the aqueous outlet bore of a three-phase separator for a 1.5 m/s liquid velocity. Positive specified
   * diameters are retained. Calculated bores are rounded upward in 25 mm increments with a 50 mm minimum.
   *
   * @return screened internal bore in metres, or zero when aqueous flow is absent
   */
  public double calcWaterOutletNozzleID() {
    if (waterOutletNozzleSpecified) {
      return waterOutletNozzleID;
    }
    double flow = 0.0;
    if (getProcessEquipment() instanceof ThreePhaseSeparator) {
      Separator separator = (Separator) getProcessEquipment();
      flow = getActualPhaseFlowRate(separator.getThermoSystem(), "aqueous");
    }
    waterOutletNozzleID = flow > 0.0
        ? Math.max(0.05, Math.ceil(Math.sqrt(4.0 * flow / (Math.PI * 1.5)) / 0.025) * 0.025)
        : 0.0;
    return waterOutletNozzleID;
  }

  /**
   * Get actual volumetric flow for a named phase without evaluating density for an empty phase.
   *
   * @param fluid the separator fluid after the process calculation
   * @param phaseType the phase type to select
   * @return actual volumetric flow in m3/s, or zero for an absent or empty phase
   */
  private double getActualPhaseFlowRate(SystemInterface fluid, String phaseType) {
    if (fluid == null || !fluid.hasPhaseType(phaseType) || fluid.getPhase(phaseType).getNumberOfMolesInPhase() == 0.0) {
      return 0.0;
    }
    return fluid.getPhase(phaseType).getFlowRate("m3/sec");
  }

  // ==================== Setters for Level Fractions ====================

  /**
   * Set HHLL fraction of internal diameter.
   *
   * @param fraction HHLL as fraction of ID (0-1)
   */
  public void setHHLLFraction(double fraction) {
    this.hhllFraction = fraction;
  }

  /**
   * Set HLL fraction of internal diameter.
   *
   * @param fraction HLL as fraction of ID (0-1)
   */
  public void setHLLFraction(double fraction) {
    this.hllFraction = fraction;
  }

  /**
   * Set NLL fraction of internal diameter.
   *
   * @param fraction NLL as fraction of ID (0-1)
   */
  public void setNLLFraction(double fraction) {
    this.nllFraction = fraction;
  }

  /**
   * Set LLL fraction of internal diameter.
   *
   * @param fraction LLL as fraction of ID (0-1)
   */
  public void setLLLFraction(double fraction) {
    this.lllFraction = fraction;
  }

  /**
   * Set LLLL fraction of internal diameter.
   *
   * @param fraction LLLL as fraction of ID (0-1)
   */
  public void setLLLLFraction(double fraction) {
    this.llllFraction = fraction;
  }

  /**
   * Set weir height fraction of internal diameter.
   *
   * @param fraction weir height as fraction of ID (0-1)
   */
  public void setWeirFraction(double fraction) {
    this.weirFraction = fraction;
  }

  /**
   * Set HIL fraction of internal diameter.
   *
   * @param fraction HIL as fraction of ID (0-1)
   */
  public void setHILFraction(double fraction) {
    this.hilFraction = fraction;
  }

  /**
   * Set NIL fraction of internal diameter.
   *
   * @param fraction NIL as fraction of ID (0-1)
   */
  public void setNILFraction(double fraction) {
    this.nilFraction = fraction;
  }

  /**
   * Set LIL fraction of internal diameter.
   *
   * @param fraction LIL as fraction of ID (0-1)
   */
  public void setLILFraction(double fraction) {
    this.lilFraction = fraction;
  }

  /**
   * Sets the vessel internal diameter and records it as given by the user when it changes an existing vessel. Sizing
   * calculations write the diameter field first and then set the same value, so they are not recorded.
   *
   * @param innerDiameter internal diameter in m
   */
  @Override
  public void setInnerDiameter(double innerDiameter) {
    double previousDiameter = this.innerDiameter;
    super.setInnerDiameter(innerDiameter);
    Separator separator = operatingSeparator();
    if (separator != null && isNewSize(previousDiameter, innerDiameter)) {
      separator.setGeometrySpecified(true, separator.isSeparatorLengthSpecified());
    }
  }

  /**
   * Finds the separator that operates with the dimensions of this design.
   *
   * @return the separator, or null when this design does not hold its geometry
   */
  private Separator operatingSeparator() {
    if (getProcessEquipment() instanceof Separator) {
      Separator separator = (Separator) getProcessEquipment();
      return separator.getMechanicalDesign() == this ? separator : null;
    }
    return null;
  }

  /**
   * Tells a new size from the first value of a new design, which is a default or is copied from an earlier design.
   *
   * @param previous dimension before the change in m, zero in a new design
   * @param current dimension after the change in m
   * @return true when an existing dimension was changed
   */
  private static boolean isNewSize(double previous, double current) {
    return previous > 0.0 && previous != current;
  }

  /**
   * Sets the tan-tan length and moves the effective lengths with it, so that retention times and other length-based
   * results follow a changed vessel length. The liquid section keeps its unused end length (inlet device and weir), and
   * the gas section keeps its fraction of the vessel length. Effective lengths set after this call are used as given.
   *
   * @param length tan-tan length in m
   */
  @Override
  public void setTantanLength(double length) {
    double oldLength = getTantanLength();
    super.setTantanLength(length);
    Separator separator = operatingSeparator();
    if (separator != null && isNewSize(oldLength, length)) {
      separator.setGeometrySpecified(separator.isInternalDiameterSpecified(), true);
    }
    if (oldLength > 0.0 && length > 0.0 && length != oldLength) {
      // Zero means "not set": the getters then derive the value from the tan-tan length.
      if (effectiveLengthLiquid > 0.0) {
        effectiveLengthLiquid = Math.max(0.0, effectiveLengthLiquid + length - oldLength);
      }
      if (effectiveLengthGas > 0.0) {
        effectiveLengthGas *= length / oldLength;
      }
    }
  }

  /**
   * Set effective length for liquid separation.
   *
   * @param length effective length in meters
   */
  public void setEffectiveLengthLiquid(double length) {
    this.effectiveLengthLiquid = length;
  }

  /**
   * Set effective length for gas separation.
   *
   * @param length effective length in meters
   */
  public void setEffectiveLengthGas(double length) {
    this.effectiveLengthGas = length;
  }

  /**
   * Set inlet nozzle ID.
   *
   * @param id inlet nozzle internal diameter in meters
   */
  public void setInletNozzleID(double id) {
    this.inletNozzleID = id;
  }

  // ============================================================================
  // Internals elevation accessors (see field block above for reference frame).
  // All values are metres from the Bottom Tangent Line (BTL), positive upward.
  // ============================================================================

  /**
   * Sets the inlet nozzle centreline elevation.
   *
   * @param elevationM centreline elevation from BTL [m]
   */
  public void setInletNozzleElevation(double elevationM) {
    this.inletNozzleElevation = elevationM;
  }

  /**
   * Gets the inlet nozzle centreline elevation.
   *
   * @return centreline elevation from BTL [m]; 0.0 if not set
   */
  public double getInletNozzleElevation() {
    return inletNozzleElevation;
  }

  /**
   * Sets the inlet device top face elevation. This is the surface gas leaves through (e.g. top of an inlet vane),
   * measured from the Bottom Tangent Line.
   *
   * @param elevationM top face elevation from BTL [m]
   */
  public void setInletDeviceTopElevation(double elevationM) {
    this.inletDeviceTopElevation = elevationM;
  }

  /**
   * Gets the inlet device top face elevation as explicitly stored. Returns 0.0 when not set; use
   * {@link #getInletDeviceTopElevationOrDefault()} to get the default-derived value.
   *
   * @return top face elevation from BTL [m]; 0.0 if not set
   */
  public double getInletDeviceTopElevation() {
    return inletDeviceTopElevation;
  }

  /**
   * Gets the inlet device top face elevation, falling back to a default when not explicitly set. The default assumes a
   * standard inlet vane that fills the upper half of the nozzle bore: top elevation = nozzle centreline + nozzle ID /
   * 2.
   *
   * @return top face elevation from BTL [m]; explicit value if set, else
   * {@code inletNozzleElevation + inletNozzleID / 2.0} when both are positive, else 0.0
   */
  public double getInletDeviceTopElevationOrDefault() {
    if (inletDeviceTopElevation > 0.0) {
      return inletDeviceTopElevation;
    }
    if (inletNozzleElevation > 0.0 && inletNozzleID > 0.0) {
      return inletNozzleElevation + inletNozzleID / 2.0;
    }
    return 0.0;
  }

  /**
   * Sets the mesh pad bottom face elevation. This is the surface gas enters through, measured from the Bottom Tangent
   * Line.
   *
   * @param elevationM bottom face elevation from BTL [m]
   */
  public void setMeshPadBottomElevation(double elevationM) {
    this.meshPadBottomElevation = elevationM;
  }

  /**
   * Gets the mesh pad bottom face elevation.
   *
   * @return bottom face elevation from BTL [m]; 0.0 if not set
   */
  public double getMeshPadBottomElevation() {
    return meshPadBottomElevation;
  }

  /**
   * Gets the mesh pad top face elevation, derived as bottom elevation plus mesh pad thickness (
   * {@link #getDemisterThickness()} , which is stored in mm).
   *
   * @return top face elevation from BTL [m]; 0.0 if bottom not set
   */
  public double getMeshPadTopElevation() {
    if (meshPadBottomElevation <= 0.0) {
      return 0.0;
    }
    return meshPadBottomElevation + getDemisterThickness() / 1000.0;
  }

  /**
   * Gets the free-path height between the inlet device top face and the mesh pad bottom face. This is the vertical
   * distance available for primary gravity separation and droplet entrainment / carry-over correlations.
   *
   * @return mesh pad bottom elevation minus inlet device top elevation [m]; 0.0 if either elevation is unset or the
   * result is non-positive
   */
  public double getFreePathHeightAboveInletDevice() {
    double topInlet = getInletDeviceTopElevationOrDefault();
    if (topInlet <= 0.0 || meshPadBottomElevation <= 0.0) {
      return 0.0;
    }
    double h = meshPadBottomElevation - topInlet;
    return h > 0.0 ? h : 0.0;
  }

  /**
   * Set gas outlet nozzle ID.
   *
   * @param id gas outlet nozzle internal diameter in meters
   */
  public void setGasOutletNozzleID(double id) {
    this.gasOutletNozzleID = id;
  }

  /**
   * Set oil outlet nozzle ID.
   *
   * @param id oil outlet nozzle internal diameter in meters
   */
  public void setOilOutletNozzleID(double id) {
    this.oilOutletNozzleID = id;
  }

  /**
   * Set water outlet nozzle ID.
   *
   * @param id water outlet nozzle internal diameter in meters
   */
  public void setWaterOutletNozzleID(double id) {
    this.waterOutletNozzleID = id;
    this.waterOutletNozzleSpecified = id > 0.0 && Double.isFinite(id);
  }

  // ==================== Getters for Fractions ====================

  /**
   * Get HHLL (High-High Liquid Level) fraction.
   *
   * @return HHLL fraction
   */
  public double getHHLLFraction() {
    return hhllFraction;
  }

  /**
   * Get HLL (High Liquid Level) fraction.
   *
   * @return HLL fraction
   */
  public double getHLLFraction() {
    return hllFraction;
  }

  /**
   * Get NLL (Normal Liquid Level) fraction.
   *
   * @return NLL fraction
   */
  public double getNLLFraction() {
    return nllFraction;
  }

  /**
   * Get LLL (Low Liquid Level) fraction.
   *
   * @return LLL fraction
   */
  public double getLLLFraction() {
    return lllFraction;
  }

  /**
   * Get LLLL (Low-Low Liquid Level) fraction.
   *
   * @return LLLL fraction
   */
  public double getLLLLFraction() {
    return llllFraction;
  }

  /**
   * Get weir fraction.
   *
   * @return weir fraction
   */
  public double getWeirFraction() {
    return weirFraction;
  }

  /**
   * Get HIL (High Interface Level) fraction.
   *
   * @return HIL fraction
   */
  public double getHILFraction() {
    return hilFraction;
  }

  /**
   * Get NIL (Normal Interface Level) fraction.
   *
   * @return NIL fraction
   */
  public double getNILFraction() {
    return nilFraction;
  }

  /**
   * Get LIL (Low Interface Level) fraction.
   *
   * @return LIL fraction
   */
  public double getLILFraction() {
    return lilFraction;
  }

  /**
   * Get inlet nozzle internal diameter.
   *
   * @return inlet nozzle ID in meters
   */
  public double getInletNozzleID() {
    return inletNozzleID;
  }

  /**
   * Get gas outlet nozzle internal diameter.
   *
   * @return gas outlet nozzle ID in meters
   */
  public double getGasOutletNozzleID() {
    return gasOutletNozzleID;
  }

  /**
   * Get oil outlet nozzle internal diameter.
   *
   * @return oil outlet nozzle ID in meters
   */
  public double getOilOutletNozzleID() {
    return oilOutletNozzleID;
  }

  /**
   * Get water outlet nozzle internal diameter.
   *
   * @return water outlet nozzle ID in meters
   */
  public double getWaterOutletNozzleID() {
    return waterOutletNozzleID;
  }

  /**
   * Configure liquid levels based on provided values (heights in meters). Automatically calculates fractions based on
   * internal diameter.
   *
   * @param hhll High-High Liquid Level in meters
   * @param hll High Liquid Level in meters
   * @param nll Normal Liquid Level in meters
   * @param lll Low Liquid Level in meters
   */
  public void setLiquidLevelsFromHeights(double hhll, double hll, double nll, double lll) {
    if (innerDiameter > 0) {
      this.hhllFraction = hhll / innerDiameter;
      this.hllFraction = hll / innerDiameter;
      this.nllFraction = nll / innerDiameter;
      this.lllFraction = lll / innerDiameter;
    }
  }

  /**
   * Configure interface levels for three-phase separator based on heights.
   *
   * @param hil High Interface Level in meters
   * @param nil Normal Interface Level in meters
   * @param lil Low Interface Level in meters
   * @param weir Weir height in meters
   */
  public void setInterfaceLevelsFromHeights(double hil, double nil, double lil, double weir) {
    if (innerDiameter > 0) {
      this.hilFraction = hil / innerDiameter;
      this.nilFraction = nil / innerDiameter;
      this.lilFraction = lil / innerDiameter;
      this.weirFraction = weir / innerDiameter;
    }
  }

  /**
   * Calculate all level fractions based on the actual internal diameter. Uses typical design ratios from API 12J and
   * NORSOK.
   */
  public void calculateDefaultLevelFractions() {
    // Typical level fractions for horizontal separator
    // Based on API 12J and NORSOK P-001 guidelines
    this.hhllFraction = 0.80; // Emergency shutdown level
    this.hllFraction = 0.70; // High alarm
    this.nllFraction = 0.50; // Normal operating level
    this.lllFraction = 0.30; // Low alarm
    this.llllFraction = 0.15; // Emergency shutdown (dry pump protection)

    // Interface levels for three-phase (below weir)
    this.weirFraction = 0.25;
    this.hilFraction = 0.24;
    this.nilFraction = 0.21;
    this.lilFraction = 0.14;
  }

  // ==================== Pre-Designed Separator Configuration
  // ====================

  /**
   * Configure all separator dimensions from an existing pre-designed separator. This allows importing a complete design
   * from external sources (e.g., vendor data).
   *
   * @param id Inner diameter in meters
   * @param tanTanLength Tan-tan length in meters
   * @param wallThick Wall thickness in meters
   */
  public void setFromExistingDesign(double id, double tanTanLength, double wallThick) {
    wallThicknessBasis = null;
    this.innerDiameter = id;
    this.tantanLength = tanTanLength;
    this.wallThickness = wallThick;
    this.outerDiameter = id + 2.0 * wallThick;
  }

  /**
   * Configure all separator dimensions and levels from an existing design. This is the comprehensive method for
   * importing a complete pre-designed separator.
   *
   * @param id Inner diameter in meters
   * @param tanTanLength Tan-tan length in meters
   * @param wallThick Wall thickness in meters
   * @param lEffLiquid Effective length for liquid separation in meters
   * @param lEffGas Effective length for gas separation in meters
   * @param inletNozzle Inlet nozzle ID in meters
   * @param gasNozzle Gas outlet nozzle ID in meters
   * @param oilNozzle Oil outlet nozzle ID in meters
   * @param waterNozzle Water outlet nozzle ID in meters (0 for two-phase)
   */
  public void setFromExistingDesign(double id, double tanTanLength, double wallThick, double lEffLiquid, double lEffGas,
      double inletNozzle, double gasNozzle, double oilNozzle, double waterNozzle) {
    setFromExistingDesign(id, tanTanLength, wallThick);
    this.effectiveLengthLiquid = lEffLiquid;
    this.effectiveLengthGas = lEffGas;
    this.inletNozzleID = inletNozzle;
    this.gasOutletNozzleID = gasNozzle;
    this.oilOutletNozzleID = oilNozzle;
    setWaterOutletNozzleID(waterNozzle);
  }

  /**
   * Configure all liquid levels from heights in meters. Automatically calculates fractions based on internal diameter.
   *
   * @param hhll High-High Liquid Level in meters
   * @param hll High Liquid Level in meters
   * @param nll Normal Liquid Level in meters
   * @param lll Low Liquid Level in meters
   * @param llll Low-Low Liquid Level in meters
   */
  public void setAllLiquidLevelsFromHeights(double hhll, double hll, double nll, double lll, double llll) {
    if (innerDiameter > 0) {
      this.hhllFraction = hhll / innerDiameter;
      this.hllFraction = hll / innerDiameter;
      this.nllFraction = nll / innerDiameter;
      this.lllFraction = lll / innerDiameter;
      this.llllFraction = llll / innerDiameter;
    }
  }

  /**
   * Set all design parameters from a Python-style dictionary-like specification. This method mirrors the Python dict
   * format: {'ID': 3.154, 'L': 13.1, ...}.
   *
   * @param id Inner diameter in meters
   * @param length Tan-tan length in meters
   * @param lEffLiquid Effective length for liquid separation in meters
   * @param lEffGas Effective length for gas separation in meters
   * @param inletNozzleId Inlet nozzle ID in meters
   * @param hhll HHLL height in meters
   * @param hll HLL height in meters
   * @param nll NLL height in meters
   * @param lll LLL height in meters
   * @param weir Weir height in meters
   * @param hil HIL height in meters
   * @param nil NIL height in meters
   * @param lil LIL height in meters
   */
  public void setFromDesignSpec(double id, double length, double lEffLiquid, double lEffGas, double inletNozzleId,
      double hhll, double hll, double nll, double lll, double weir, double hil, double nil, double lil) {
    this.innerDiameter = id;
    this.tantanLength = length;
    this.effectiveLengthLiquid = lEffLiquid;
    this.effectiveLengthGas = lEffGas;
    this.inletNozzleID = inletNozzleId;

    // Set liquid levels as fractions
    if (id > 0) {
      this.hhllFraction = hhll / id;
      this.hllFraction = hll / id;
      this.nllFraction = nll / id;
      this.lllFraction = lll / id;
      this.weirFraction = weir / id;
      this.hilFraction = hil / id;
      this.nilFraction = nil / id;
      this.lilFraction = lil / id;
    }
  }

  /**
   * Set distance from inlet to perforated plate.
   *
   * @param distance distance in meters
   */
  public void setInletToPerforatedPlate(double distance) {
    this.inletToPerforatedPlate = distance;
  }

  /**
   * Get distance from inlet to perforated plate.
   *
   * @return distance in meters
   */
  public double getInletToPerforatedPlate() {
    return inletToPerforatedPlate;
  }

  /**
   * Set distance from perforated plate to weir.
   *
   * @param distance distance in meters
   */
  public void setPerforatedPlateToWeir(double distance) {
    this.perforatedPlateToWeir = distance;
  }

  /**
   * Get distance from perforated plate to weir.
   *
   * @return distance in meters
   */
  public double getPerforatedPlateToWeir() {
    return perforatedPlateToWeir;
  }

  /**
   * Set distance from inlet to gas demister.
   *
   * @param distance distance in meters
   */
  public void setInletToGasDemister(double distance) {
    this.inletToGasDemister = distance;
  }

  /**
   * Get distance from inlet to gas demister.
   *
   * @return distance in meters
   */
  public double getInletToGasDemister() {
    return inletToGasDemister;
  }

  /**
   * Calculate effective lengths from internal positions. Call this after setting inlet-to-perforated-plate and
   * perforated-plate-to-weir distances.
   */
  public void calculateEffectiveLengthsFromInternals() {
    // L_eff_liquid = perforated plate to weir
    if (perforatedPlateToWeir > 0) {
      this.effectiveLengthLiquid = perforatedPlateToWeir;
    }
    // L_eff_gas = perforated plate to demister
    if (inletToGasDemister > 0 && inletToPerforatedPlate > 0) {
      this.effectiveLengthGas = inletToGasDemister - inletToPerforatedPlate;
    }
  }

  /**
   * Validate that the design parameters are within acceptable ranges.
   *
   * @return true if design is valid
   */
  public boolean validateDesign() {
    boolean valid = true;

    // Check L/D ratio (typically 3-6 for horizontal separators)
    if (innerDiameter > 0) {
      double ldRatio = tantanLength / innerDiameter;
      if (ldRatio < 2.5 || ldRatio > 7.0) {
        System.out.println("Warning: L/D ratio " + ldRatio + " outside typical range 3-6");
        valid = false;
      }
    }

    // Check level sequence
    if (hhllFraction <= hllFraction || hllFraction <= nllFraction || nllFraction <= lllFraction
        || lllFraction <= llllFraction) {
      // Levels should be in descending order
    } else {
      System.out.println("Warning: Liquid levels not in correct order");
      valid = false;
    }

    // Check interface levels below weir
    if (hilFraction > weirFraction) {
      System.out.println("Warning: HIL above weir height");
      valid = false;
    }

    return valid;
  }

  /**
   * Get a complete design summary as a formatted string.
   *
   * @return design summary
   */
  public String getDesignSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Separator Mechanical Design Summary ===\n");
    sb.append(String.format("ID: %.3f m%n", innerDiameter));
    sb.append(String.format("L (TanTan): %.3f m%n", tantanLength));
    sb.append(String.format("L_eff_liquid: %.3f m%n", getEffectiveLengthLiquid()));
    sb.append(String.format("L_eff_gas: %.3f m%n", getEffectiveLengthGas()));
    sb.append(String.format("Inlet Nozzle ID: %.3f m%n", inletNozzleID));
    sb.append("\n--- Liquid Levels ---\n");
    sb.append(String.format("HHLL: %.3f m (%.0f%% of ID)%n", getHHLL(), hhllFraction * 100));
    sb.append(String.format("HLL: %.3f m (%.0f%% of ID)%n", getHLL(), hllFraction * 100));
    sb.append(String.format("NLL: %.3f m (%.0f%% of ID)%n", getNLL(), nllFraction * 100));
    sb.append(String.format("LLL: %.3f m (%.0f%% of ID)%n", getLLL(), lllFraction * 100));
    sb.append(String.format("Weir: %.3f m (%.0f%% of ID)%n", getWeirHeight(), weirFraction * 100));
    sb.append("\n--- Interface Levels ---\n");
    sb.append(String.format("HIL: %.3f m (%.0f%% of ID)%n", getHIL(), hilFraction * 100));
    sb.append(String.format("NIL: %.3f m (%.0f%% of ID)%n", getNIL(), nilFraction * 100));
    sb.append(String.format("LIL: %.3f m (%.0f%% of ID)%n", getLIL(), lilFraction * 100));
    return sb.toString();
  }

  // ============================================================================
  // Process Design Parameter Getters/Setters
  // ============================================================================

  /**
   * Gets the design pressure margin factor.
   *
   * @return design pressure margin (e.g., 1.10 for 10% margin)
   */
  public double getDesignPressureMargin() {
    return designPressureMargin;
  }

  /**
   * Sets the design pressure margin factor.
   *
   * @param margin margin factor (e.g., 1.10 for 10%)
   */
  public void setDesignPressureMargin(double margin) {
    overrideProcessDesignParameter("DesignPressureMargin");
    this.designPressureMargin = margin;
  }

  /**
   * Gets the design temperature margin in Celsius.
   *
   * @return temperature margin in Celsius
   */
  public double getDesignTemperatureMarginC() {
    return designTemperatureMarginC;
  }

  /**
   * Sets the design temperature margin in Celsius.
   *
   * @param marginC temperature margin in Celsius
   */
  public void setDesignTemperatureMarginC(double marginC) {
    overrideProcessDesignParameter("DesignTemperatureMargin");
    this.designTemperatureMarginC = marginC;
  }

  /**
   * Gets the minimum design temperature in Celsius.
   *
   * @return minimum design temperature in Celsius
   */
  public double getMinDesignTemperatureC() {
    return minDesignTemperatureC;
  }

  /**
   * Sets the minimum design temperature in Celsius.
   *
   * @param tempC minimum design temperature in Celsius
   */
  public void setMinDesignTemperatureC(double tempC) {
    overrideProcessDesignParameter("MinDesignTemperature");
    this.minDesignTemperatureC = tempC;
  }

  /**
   * Gets the foam allowance factor.
   *
   * @return foam allowance factor (1.0 = no foam)
   */
  public double getFoamAllowanceFactor() {
    return foamAllowanceFactor;
  }

  /**
   * Sets the foam allowance factor.
   *
   * @param factor foam allowance factor (typically 1.0-1.5)
   */
  public void setFoamAllowanceFactor(double factor) {
    overrideProcessDesignParameter("FoamAllowanceFactor");
    this.foamAllowanceFactor = factor;
  }

  /**
   * Gets the design droplet diameter for gas-liquid separation.
   *
   * @return droplet diameter in micrometers
   */
  public double getDropletDiameterGasLiquid() {
    return dropletDiameterGasLiquid;
  }

  /**
   * Sets the design droplet diameter for gas-liquid separation.
   *
   * @param diameterUm droplet diameter in micrometers
   */
  public void setDropletDiameterGasLiquid(double diameterUm) {
    overrideProcessDesignParameter("DropletDiameterGas");
    this.dropletDiameterGasLiquid = diameterUm;
  }

  /**
   * Gets the design droplet diameter for liquid-liquid separation.
   *
   * @return droplet diameter in micrometers
   */
  public double getDropletDiameterLiquidLiquid() {
    return dropletDiameterLiquidLiquid;
  }

  /**
   * Sets the design droplet diameter for liquid-liquid separation.
   *
   * @param diameterUm droplet diameter in micrometers
   */
  public void setDropletDiameterLiquidLiquid(double diameterUm) {
    overrideProcessDesignParameter("DropletDiameterLiquid");
    this.dropletDiameterLiquidLiquid = diameterUm;
  }

  /**
   * Gets the maximum gas velocity limit.
   *
   * @return maximum gas velocity in m/s
   */
  public double getMaxGasVelocityLimit() {
    return maxGasVelocity;
  }

  /**
   * Sets the maximum gas velocity limit.
   *
   * @param velocity maximum velocity in m/s
   */
  public void setMaxGasVelocityLimit(double velocity) {
    overrideProcessDesignParameter("MaxGasVelocity");
    this.maxGasVelocity = velocity;
  }

  /**
   * Gets the maximum liquid outlet velocity.
   *
   * @return maximum liquid velocity in m/s
   */
  public double getMaxLiquidVelocity() {
    return maxLiquidVelocity;
  }

  /**
   * Sets the maximum liquid outlet velocity.
   *
   * @param velocity maximum velocity in m/s
   */
  public void setMaxLiquidVelocity(double velocity) {
    overrideProcessDesignParameter("MaxLiquidVelocity");
    this.maxLiquidVelocity = velocity;
  }

  /**
   * Gets the minimum oil retention time.
   *
   * @return retention time in minutes
   */
  public double getMinOilRetentionTime() {
    return minOilRetentionTime;
  }

  /**
   * Sets the minimum oil retention time.
   *
   * @param minutes retention time in minutes
   */
  public void setMinOilRetentionTime(double minutes) {
    overrideProcessDesignParameter("MinLiquidRetentionOil");
    this.minOilRetentionTime = minutes;
  }

  /**
   * Gets the minimum water retention time.
   *
   * @return retention time in minutes
   */
  public double getMinWaterRetentionTime() {
    return minWaterRetentionTime;
  }

  /**
   * Sets the minimum water retention time.
   *
   * @param minutes retention time in minutes
   */
  public void setMinWaterRetentionTime(double minutes) {
    overrideProcessDesignParameter("MinLiquidRetentionWater");
    this.minWaterRetentionTime = minutes;
  }

  // ============================================================================
  // Demister/Mist Eliminator Getters/Setters
  // ============================================================================

  /**
   * Gets the demister pressure drop.
   *
   * @return pressure drop in mbar
   */
  public double getDemisterPressureDrop() {
    return demisterPressureDrop;
  }

  /**
   * Sets the demister pressure drop.
   *
   * @param pressureDrop pressure drop in mbar
   */
  public void setDemisterPressureDrop(double pressureDrop) {
    overrideProcessDesignParameter("DemisterDeltaP");
    this.demisterPressureDrop = pressureDrop;
  }

  /**
   * Gets the demister void fraction.
   *
   * @return void fraction (0.0-1.0)
   */
  public double getDemisterVoidFraction() {
    return demisterVoidFraction;
  }

  /**
   * Sets the demister void fraction.
   *
   * @param voidFraction void fraction (typically 0.97-0.99)
   */
  public void setDemisterVoidFraction(double voidFraction) {
    overrideProcessDesignParameter("DemisterVoidFraction");
    this.demisterVoidFraction = voidFraction;
  }

  /**
   * Gets the demister pad thickness.
   *
   * @return thickness in mm
   */
  public double getDemisterThickness() {
    return demisterThickness;
  }

  /**
   * Sets the demister pad thickness.
   *
   * @param thickness thickness in mm
   */
  public void setDemisterThickness(double thickness) {
    this.demisterThickness = thickness;
  }

  /**
   * Gets the demister wire diameter.
   *
   * @return wire diameter in mm
   */
  public double getDemisterWireDiameter() {
    return demisterWireDiameter;
  }

  /**
   * Sets the demister wire diameter.
   *
   * @param diameter wire diameter in mm
   */
  public void setDemisterWireDiameter(double diameter) {
    this.demisterWireDiameter = diameter;
  }

  /**
   * Gets the inlet device K-factor reduction.
   *
   * @return K-factor reduction (1.0 = no reduction)
   */
  public double getInletDeviceKFactor() {
    return inletDeviceKFactor;
  }

  /**
   * Sets the inlet device K-factor reduction.
   *
   * @param factor K-factor reduction (typically 0.8-1.0)
   */
  public void setInletDeviceKFactor(double factor) {
    overrideProcessDesignParameter("InletDeviceKFactor");
    this.inletDeviceKFactor = factor;
  }

  /**
   * Gets the demister type.
   *
   * @return demister type ("wire_mesh", "vane_pack", or "cyclone")
   */
  public String getDemisterType() {
    return demisterType;
  }

  /**
   * Sets the demister type.
   *
   * @param type demister type ("wire_mesh", "vane_pack", or "cyclone")
   */
  public void setDemisterType(String type) {
    this.demisterType = type;
  }

  // ============================================================================
  // Bridge Methods — MechanicalDesign as gateway to Separator physical config
  // ============================================================================

  /**
   * Sets the inlet pipe diameter on the separator's performance calculator. This affects the droplet size distribution
   * generated from inlet pipe flow regime correlations.
   *
   * <p>
   * This is a bridge method: physical configuration should be set via MechanicalDesign, which delegates to the
   * separator's performance calculator.
   * </p>
   *
   * @param diameter inlet pipe internal diameter [m]
   */
  public void setInletPipeDiameter(double diameter) {
    this.inletNozzleID = diameter;
    if (getProcessEquipment() instanceof Separator) {
      ((Separator) getProcessEquipment()).setInletPipeDiameter(diameter);
    }
  }

  /**
   * Gets the inlet pipe diameter.
   *
   * @return inlet pipe internal diameter [m]
   */
  public double getInletPipeDiameter() {
    if (getProcessEquipment() instanceof Separator) {
      SeparatorPerformanceCalculator perf = ((Separator) getProcessEquipment()).getPerformanceCalculator();
      if (perf != null) {
        return perf.getInletPipeDiameter();
      }
    }
    return inletNozzleID;
  }

  /**
   * Sets the inlet device type for the separator's enhanced entrainment calculation.
   *
   * <p>
   * This is a bridge method: physical configuration should be set via MechanicalDesign, which delegates to the
   * separator's performance calculator.
   * </p>
   *
   * @param deviceType the inlet device type
   */
  public void setInletDeviceType(InletDeviceModel.InletDeviceType deviceType) {
    if (getProcessEquipment() instanceof Separator) {
      ((Separator) getProcessEquipment()).setInletDeviceType(deviceType);
    }
  }

  /**
   * Sets the gas-liquid interfacial tension for DSD generation in the enhanced model.
   *
   * <p>
   * This is a bridge method: physical configuration should be set via MechanicalDesign, which delegates to the
   * separator's performance calculator.
   * </p>
   *
   * @param sigma interfacial tension [N/m]
   */
  public void setGasLiquidSurfaceTension(double sigma) {
    if (getProcessEquipment() instanceof Separator) {
      ((Separator) getProcessEquipment()).setGasLiquidSurfaceTension(sigma);
    }
  }

  /**
   * Adds a separator section (e.g., vane pack, mesh pad, manway, valve, nozzle) to the underlying separator. Sections
   * define the internals of the separator vessel.
   *
   * <p>
   * This is a bridge method: separator internals should be configured via MechanicalDesign, which delegates to the
   * separator's section list.
   * </p>
   *
   * @param name section name
   * @param type section type ("vane", "meshpad", "manway", "valve", "nozzle")
   */
  public void addSeparatorSection(String name, String type) {
    if (getProcessEquipment() instanceof Separator) {
      ((Separator) getProcessEquipment()).addSeparatorSection(name, type);
    }
  }

  /**
   * Gets the separator sections from the underlying separator.
   *
   * @return list of separator sections
   */
  public java.util.ArrayList<SeparatorSection> getSeparatorSections() {
    if (getProcessEquipment() instanceof Separator) {
      return ((Separator) getProcessEquipment()).getSeparatorSections();
    }
    return new java.util.ArrayList<SeparatorSection>();
  }

  /**
   * Gets a separator section by index.
   *
   * @param index section index
   * @return the separator section at the given index
   */
  public SeparatorSection getSeparatorSection(int index) {
    if (getProcessEquipment() instanceof Separator) {
      return ((Separator) getProcessEquipment()).getSeparatorSection(index);
    }
    return null;
  }

  /**
   * Gets a separator section by name.
   *
   * @param name section name
   * @return the separator section with the given name, or null if not found
   */
  public SeparatorSection getSeparatorSection(String name) {
    if (getProcessEquipment() instanceof Separator) {
      return ((Separator) getProcessEquipment()).getSeparatorSection(name);
    }
    return null;
  }

  /**
   * Sets the weir height for dynamic liquid overflow control (Francis weir model). Also updates the internal
   * {@code weirFraction} to keep both representations in sync.
   *
   * <p>
   * This is a bridge method: physical configuration should be set via MechanicalDesign, which delegates to the
   * separator for dynamic simulation.
   * </p>
   *
   * @param height weir height in meters (must be positive)
   */
  public void setWeirHeightAbsolute(double height) {
    if (getProcessEquipment() instanceof Separator) {
      Separator sep = (Separator) getProcessEquipment();
      sep.setWeirHeight(height);
      double id = sep.getInternalDiameter();
      if (id > 0) {
        this.weirFraction = height / id;
      }
    } else {
      if (innerDiameter > 0) {
        this.weirFraction = height / innerDiameter;
      }
    }
  }

  /**
   * Gets the weir height from the separator (absolute value set for dynamic simulation).
   *
   * @return weir height in meters
   */
  public double getWeirHeightAbsolute() {
    if (getProcessEquipment() instanceof Separator) {
      return ((Separator) getProcessEquipment()).getWeirHeight();
    }
    return getWeirHeight();
  }

  /**
   * Sets the weir crest length for dynamic liquid overflow control (Francis weir model).
   *
   * <p>
   * This is a bridge method: physical configuration should be set via MechanicalDesign, which delegates to the
   * separator for dynamic simulation.
   * </p>
   *
   * @param length weir crest length in meters
   */
  public void setWeirLength(double length) {
    if (getProcessEquipment() instanceof Separator) {
      ((Separator) getProcessEquipment()).setWeirLength(length);
    }
  }

  /**
   * Gets the weir crest length from the separator.
   *
   * @return weir length in meters
   */
  public double getWeirLength() {
    if (getProcessEquipment() instanceof Separator) {
      return ((Separator) getProcessEquipment()).getWeirLength();
    }
    return 0.0;
  }

  /**
   * Sets the boot (sump) volume for water/heavy liquid collection.
   *
   * <p>
   * This is a bridge method: physical configuration should be set via MechanicalDesign, which delegates to the
   * separator for dynamic simulation.
   * </p>
   *
   * @param volume boot volume in cubic meters
   */
  public void setBootVolume(double volume) {
    if (getProcessEquipment() instanceof Separator) {
      ((Separator) getProcessEquipment()).setBootVolume(volume);
    }
  }

  /**
   * Gets the boot (sump) volume from the separator.
   *
   * @return boot volume in cubic meters
   */
  public double getBootVolume() {
    if (getProcessEquipment() instanceof Separator) {
      return ((Separator) getProcessEquipment()).getBootVolume();
    }
    return 0.0;
  }

  /**
   * Sets the mist eliminator pressure drop coefficient for dynamic simulation. The coefficient is used as: dP = coeff *
   * 0.5 * rho_gas * v_gas^2.
   *
   * <p>
   * This is a bridge method: physical configuration should be set via MechanicalDesign, which delegates to the
   * separator for dynamic simulation. The coefficient corresponds to the Euler number used in
   * {@link neqsim.process.mechanicaldesign.separator.internals.DemistingInternal}.
   * </p>
   *
   * @param coefficient the dimensionless pressure drop coefficient (Euler number)
   */
  public void setMistEliminatorDpCoeff(double coefficient) {
    if (getProcessEquipment() instanceof Separator) {
      ((Separator) getProcessEquipment()).setMistEliminatorDpCoeff(coefficient);
    }
  }

  /**
   * Gets the mist eliminator pressure drop coefficient from the separator.
   *
   * @return the dimensionless pressure drop coefficient
   */
  public double getMistEliminatorDpCoeff() {
    if (getProcessEquipment() instanceof Separator) {
      return ((Separator) getProcessEquipment()).getMistEliminatorDpCoeff();
    }
    return 0.0;
  }

  /**
   * Sets the mist eliminator thickness on the separator for dynamic simulation. Accepts thickness in meters. Also
   * updates the local {@code demisterThickness} field (stored in mm).
   *
   * <p>
   * This is a bridge method: physical configuration should be set via MechanicalDesign, which delegates to the
   * separator for dynamic simulation.
   * </p>
   *
   * @param thicknessMeters the mist eliminator thickness in meters
   */
  public void setMistEliminatorThickness(double thicknessMeters) {
    this.demisterThickness = thicknessMeters * 1000.0; // Store in mm locally
    if (getProcessEquipment() instanceof Separator) {
      ((Separator) getProcessEquipment()).setMistEliminatorThickness(thicknessMeters);
    }
  }

  /**
   * Gets the mist eliminator thickness from the separator.
   *
   * @return thickness in meters
   */
  public double getMistEliminatorThickness() {
    if (getProcessEquipment() instanceof Separator) {
      return ((Separator) getProcessEquipment()).getMistEliminatorThickness();
    }
    return demisterThickness / 1000.0; // Convert mm to m
  }

  /**
   * Configures the mist eliminator from a {@link neqsim.process.mechanicaldesign.separator.internals.DemistingInternal}
   * design object. Pushes the Euler number as the dynamic pressure drop coefficient and the thickness to the separator.
   *
   * <p>
   * This connects the design-phase demister model to the runtime dynamic simulation, keeping the two in sync.
   * </p>
   *
   * @param demistingInternal the demisting internal design object
   */
  public void applyDemistingInternal(
      neqsim.process.mechanicaldesign.separator.internals.DemistingInternal demistingInternal) {
    setMistEliminatorDpCoeff(demistingInternal.getEuNumber());
    setMistEliminatorThickness(demistingInternal.getThickness());
    this.demisterType = demistingInternal.getType();
  }

  // ============================================================================
  // Separation efficiency model (physics + internals database)
  // ============================================================================

  /**
   * Gets the demister database sub-type description used for K-factor window and grade-efficiency lookup.
   *
   * @return the demister sub-type (empty selects the first record of the demister type)
   */
  public String getDemisterSubType() {
    return demisterSubType;
  }

  /**
   * Sets the demister database sub-type description (e.g. "High Efficiency", "Standard Knitted").
   *
   * @param demisterSubType the demister sub-type; empty selects the first record of the demister type
   */
  public void setDemisterSubType(String demisterSubType) {
    this.demisterSubType = (demisterSubType == null) ? "" : demisterSubType;
  }

  /**
   * Returns whether the physics-based separation-efficiency model is applied during {@code run()}.
   *
   * @return true if the efficiency model is enabled
   */
  public boolean isEfficiencyModelEnabled() {
    return efficiencyModelEnabled;
  }

  /**
   * Enables or disables the physics-based separation-efficiency model (entrainment and carry-under computed from
   * droplet physics and the internals database) during {@code run()}.
   *
   * <p>
   * When disabled (default), the separator keeps its existing behaviour: no entrainment, or the entrainment fractions
   * supplied manually via {@code setEntrainment(...)}. When enabled, the underlying separator's detailed entrainment
   * calculation is switched on and its performance calculator is configured from the currently configured internals.
   * </p>
   *
   * @param enabled true to apply the physics efficiency model during {@code run()}, false to keep manual/no entrainment
   */
  public void setEfficiencyModelEnabled(boolean enabled) {
    this.efficiencyModelEnabled = enabled;
    if (getProcessEquipment() instanceof Separator) {
      Separator sep = (Separator) getProcessEquipment();
      sep.setDetailedEntrainmentCalculation(enabled);
      if (enabled) {
        configurePerformanceCalculatorFromInternals();
      }
    }
  }

  /**
   * Builds a mist-eliminator grade-efficiency curve from the configured demister type and sub-type using the internals
   * database.
   *
   * @return a grade-efficiency curve for the configured demister
   */
  private GradeEfficiencyCurve buildMistEliminatorCurve() {
    DemistingInternal demister = DemistingInternal.fromDatabase(demisterType, demisterSubType);
    double d50m = demister.getD50Um() * 1e-6;
    String demType = demister.getType();
    if ("vane_pack".equalsIgnoreCase(demType)) {
      return GradeEfficiencyCurve.vanePack(d50m, demister.getSharpness(), demister.getMaxEfficiency());
    } else if ("cyclone".equalsIgnoreCase(demType)) {
      return GradeEfficiencyCurve.axialCyclone(d50m, demister.getSharpness(), demister.getMaxEfficiency());
    }
    return GradeEfficiencyCurve.wireMesh(d50m, demister.getSharpness(), demister.getMaxEfficiency());
  }

  /**
   * Configures the underlying separator's performance calculator from the configured internals and the internals
   * database. Installs the mist-eliminator grade-efficiency curve and, where not already set by the user, default inlet
   * and (for three-phase systems) liquid-liquid and gas-bubble droplet size distributions.
   *
   * <p>
   * Existing user-configured droplet size distributions and curves are preserved; only unset (null) distributions are
   * populated with defaults so a bare configuration still produces a physics result.
   * </p>
   */
  public void configurePerformanceCalculatorFromInternals() {
    if (!(getProcessEquipment() instanceof Separator)) {
      return;
    }
    Separator sep = (Separator) getProcessEquipment();
    SeparatorPerformanceCalculator calc = sep.getPerformanceCalculator();

    calc.setMistEliminatorCurve(buildMistEliminatorCurve());

    if (calc.getGasLiquidDSD() == null) {
      calc.setGasLiquidDSD(DropletSizeDistribution.rosinRammler(100e-6, 2.6));
    }
    if (calc.getGasBubbleDSD() == null) {
      calc.setGasBubbleDSD(DropletSizeDistribution.rosinRammler(500e-6, 2.0));
    }

    if (isThreePhaseSystem(sep)) {
      if (calc.getWaterInOilDSD() == null) {
        calc.setWaterInOilDSD(DropletSizeDistribution.rosinRammler(250e-6, 2.2));
      }
      if (calc.getOilInWaterDSD() == null) {
        calc.setOilInWaterDSD(DropletSizeDistribution.rosinRammler(250e-6, 2.2));
      }
    }
  }

  /**
   * Calculates the complete separation-efficiency report for the separator or scrubber based on how its internals are
   * configured. Works for both two-phase (gas-liquid) and three-phase (gas-oil-water) separators.
   *
   * <p>
   * The report combines the physics-based entrainment and carry-under fractions (from the performance calculator) with
   * a per-internal Souders-Brown K-factor operating-window assessment (from the internals database min/max K-factors).
   * It is a read-only analysis: it does not change the entrainment applied during {@code run()}. Use
   * {@link #setEfficiencyModelEnabled(boolean)} to control whether the physics model is applied at run time.
   * </p>
   *
   * <p>
   * The separator should have been run and sized (via {@code calcDesign()} / {@code setDesign()}) so that a
   * representative operating K-factor is available; otherwise the operating K-factor is reported as zero with an
   * explanatory note.
   * </p>
   *
   * @return the separation-efficiency report
   */
  public SeparatorEfficiencyReport calculateSeparationEfficiency() {
    SeparatorEfficiencyReport report = new SeparatorEfficiencyReport();
    report.setDesignKFactor(gasLoadFactor);
    if (!(getProcessEquipment() instanceof Separator)) {
      report.addNote("Process equipment is not a Separator; efficiency report unavailable.");
      report.computeVerdict();
      return report;
    }
    Separator sep = (Separator) getProcessEquipment();
    report.setSeparatorName(sep.getName());
    report.setOrientation(sep.getOrientation());
    report.setEfficiencyModelEnabled(efficiencyModelEnabled);

    configurePerformanceCalculatorFromInternals();
    SeparatorPerformanceCalculator calc = sep.computeSeparationPerformance();

    // Operating Souders-Brown K-factor from the separator geometry and fluid densities. This is
    // independent of the (optional) enhanced calculator path, which may leave calc.getKFactor() unset.
    double operatingK = sep.getGasLoadFactor();
    if (Double.isNaN(operatingK) || Double.isInfinite(operatingK) || operatingK <= 0.0) {
      operatingK = calc.getKFactor();
    }
    report.setOperatingKFactor(operatingK);
    report.setOverallGasLiquidEfficiency(calc.getOverallGasLiquidEfficiency());
    report.setOilInGasFraction(calc.getOilInGasFraction());
    report.setWaterInGasFraction(calc.getWaterInGasFraction());
    report.setGasInOilFraction(calc.getGasInOilFraction());
    report.setGasInWaterFraction(calc.getGasInWaterFraction());
    report.setOilInWaterFraction(calc.getOilInWaterFraction());
    report.setWaterInOilFraction(calc.getWaterInOilFraction());
    report.setMistEliminatorFlooded(calc.isMistEliminatorFlooded());

    boolean threePhase = isThreePhaseSystem(sep);
    report.setThreePhase(threePhase);

    // Primary mist eliminator window
    DemistingInternal demister = DemistingInternal.fromDatabase(demisterType, demisterSubType);
    demister.setName("mist eliminator");
    report.addWindow(demister.getOperatingWindow(operatingK));

    // Additional demisting sections configured on the separator
    for (SeparatorSection section : sep.getSeparatorSections()) {
      String demType = mapSectionTypeToDemister(section.getType());
      if (demType != null) {
        DemistingInternal sectionInternal = DemistingInternal.fromDatabase(demType, "");
        sectionInternal.setName(section.getName());
        report.addWindow(sectionInternal.getOperatingWindow(operatingK));
      }
    }

    if (operatingK <= 0.0) {
      report.addNote(
          "Operating K-factor is zero — run and size the separator (calcDesign/setDesign) before assessing efficiency.");
    }
    if (!efficiencyModelEnabled) {
      report.addNote("Physics efficiency model is not applied during run(); this is a read-only assessment. "
          + "Enable with setEfficiencyModelEnabled(true) to apply entrainment/carry-under at run time.");
    }
    report.computeVerdict();
    return report;
  }

  /**
   * Maps a separator section type to a demister type for database lookup.
   *
   * @param sectionType the section type (e.g. "meshpad", "vane", "cyclone")
   * @return the demister type ("wire_mesh", "vane_pack", "cyclone"), or null if the section is not a demisting device
   */
  private String mapSectionTypeToDemister(String sectionType) {
    if (sectionType == null) {
      return null;
    }
    String t = sectionType.toLowerCase();
    if (t.contains("mesh")) {
      return "wire_mesh";
    }
    if (t.contains("vane")) {
      return "vane_pack";
    }
    if (t.contains("cyclone")) {
      return "cyclone";
    }
    return null;
  }

  /**
   * Determines whether the separator is operating on a three-phase (gas-oil-water) system.
   *
   * @param sep the separator
   * @return true if the separator is a three-phase separator or its fluid contains both oil and aqueous phases
   */
  private boolean isThreePhaseSystem(Separator sep) {
    if (sep instanceof ThreePhaseSeparator) {
      return true;
    }
    SystemInterface sys = sep.getThermoSystem();
    return sys != null && sys.hasPhaseType("oil") && sys.hasPhaseType("aqueous");
  }

  // ============================================================================
  // Design Calculation Methods
  // ============================================================================

  /**
   * Calculates the design pressure from maximum operating pressure.
   *
   * @return design pressure in barg
   */
  public double calculateDesignPressure() {
    return getMaxOperationPressure() * designPressureMargin;
  }

  /**
   * Calculates the design temperature from maximum operating temperature.
   *
   * @return design temperature in Celsius
   */
  public double calculateDesignTemperature() {
    double maxOpTemp = getMaxOperationTemperature() - 273.15; // Convert K to C
    return maxOpTemp + designTemperatureMarginC;
  }

  /**
   * Calculates the minimum design temperature considering material limits.
   *
   * @return minimum design temperature in Celsius
   */
  public double calculateMinDesignTemperature() {
    double minOpTemp = getMinOperationTemperature() - 273.15; // Convert K to C
    return Math.max(minOpTemp - 10.0, minDesignTemperatureC);
  }

  /**
   * Calculates the terminal settling velocity for a droplet using Stokes' law.
   *
   * @param dropletDiameterUm droplet diameter in micrometers
   * @param continuousDensity density of continuous phase in kg/m³
   * @param dispersedDensity density of dispersed phase in kg/m³
   * @param continuousViscosity viscosity of continuous phase in Pa·s
   * @return terminal velocity in m/s
   */
  public double calculateStokesVelocity(double dropletDiameterUm, double continuousDensity, double dispersedDensity,
      double continuousViscosity) {
    double diameterM = dropletDiameterUm * 1e-6;
    double g = 9.81;
    double deltaDensity = Math.abs(continuousDensity - dispersedDensity);
    return (g * diameterM * diameterM * deltaDensity) / (18.0 * continuousViscosity);
  }

  /**
   * Calculates the maximum allowable gas velocity using Souders-Brown equation.
   *
   * @param gasDensity gas density in kg/m³
   * @param liquidDensity liquid density in kg/m³
   * @return maximum gas velocity in m/s
   */
  public double calculateSoudersBrownVelocity(double gasDensity, double liquidDensity) {
    double kEffective = gasLoadFactor * inletDeviceKFactor;
    return kEffective * Math.sqrt((liquidDensity - gasDensity) / gasDensity);
  }

  /**
   * Calculates the adjusted liquid volume accounting for foam.
   *
   * @param baseLiquidVolume base liquid volume in m³
   * @return adjusted volume with foam allowance in m³
   */
  public double calculateFoamAdjustedVolume(double baseLiquidVolume) {
    return baseLiquidVolume * foamAllowanceFactor;
  }

  /** Largest liquid area fraction at the normal liquid level of a horizontal separator (half full). */
  public static final double MAX_HORIZONTAL_LIQUID_AREA_FRACTION = 0.5;

  /**
   * Liquid-to-gas actual volume flow ratio below which a vertical vessel is sized as a gas scrubber (NORSOK P-002
   * clause 9.3 and Equinor TR1965 liquid levels and internal distances) instead of with separator retention times.
   */
  private double scrubberLiquidToGasRatio = 0.01;

  /** Whether the last sizing treated the vessel as a vertical gas scrubber. */
  private boolean sizedAsScrubber = false;

  /** Whether the last sizing of a vertical scrubber selected demisting cyclones (vessel K above 0.11 m/s). */
  private boolean scrubberCyclones = false;

  /**
   * Sizes the liquid section and the tangent length.
   *
   * <p>
   * Horizontal: the liquid volume (actual liquid flow times retention time, foam allowance and design flow factor) is
   * held below the normal liquid level. When the gas area fraction Fg leaves too little liquid area, the level is
   * raised up to half the cross-section as long as the gas section still meets the allowable gas velocity, before the
   * diameter is increased; a user-set Fg is kept. Tangent length is at least 2D and at most 5D.
   * </p>
   *
   * <p>
   * Vertical: the height is built up from the liquid section and the gas section. The liquid section holds four level
   * intervals (LALL-LAL-NLL-LAH-LAHH), each the larger of 150 mm and 30 s of liquid rise (TR1965 SR-49360, NORSOK P-002
   * 9.3.5.1), above 150 mm to the bottom tangent, and at least the retention volume. The gas section adds the distance
   * from LAHH to the inlet nozzle (larger of 500 mm and the nozzle diameter), the nozzle, and the inlet-to- demister
   * distances of TR1965 SR-49319: mesh pad only (vessel K up to 0.11 m/s) the larger of 900 mm and 0.45D; mesh pad and
   * axial-flow cyclones (K above 0.11 m/s) the larger of 750 mm and 0.3D twice, a 0.6 m cyclone deck and the pad. A
   * vessel whose liquid flow is below 1 % of the gas flow is a gas scrubber with 60 s liquid residence (NORSOK P-002
   * 9.3.5.1) instead of the separator oil/water retention times.
   * </p>
   *
   * @param separator simulated separator supplying actual liquid flow
   * @param liquidAreaFraction liquid cross-section fraction from Fg (horizontal) or 1 (vertical)
   * @param gasFlow design gas flow in m3/s
   * @param allowableGasVelocity allowable gas velocity in m/s
   * @return gas cross-section fraction used (1 for vertical vessels)
   */
  private double sizeForLiquidHoldup(Separator separator, double liquidAreaFraction, double gasFlow,
      double allowableGasVelocity) {
    double liquidFlow = separator.getThermoSystem().getLiquidVolume() / 1.0e5;
    boolean vertical = !"horizontal".equals(separator.getOrientation());
    sizedAsScrubber = vertical && (gasFlow > 0.0 && liquidFlow < scrubberLiquidToGasRatio * gasFlow
        || separator instanceof neqsim.process.equipment.separator.GasScrubber);
    if (sizedAsScrubber && !isProcessDesignParameterOverridden("LiquidRetentionTime")) {
      retentionTime = 60.0;
    } else if (!isProcessDesignParameterOverridden("LiquidRetentionTime")) {
      retentionTime = Math.max(retentionTime, minOilRetentionTime * 60.0);
      if (separator.getThermoSystem().hasPhaseType("aqueous")) {
        retentionTime = Math.max(retentionTime, minWaterRetentionTime * 60.0);
      }
    }
    double requiredVolume = liquidFlow * retentionTime * foamAllowanceFactor * volumeSafetyFactor;
    if (!Double.isFinite(requiredVolume) || requiredVolume < 0.0 || !(liquidAreaFraction > 0.0)) {
      throw new IllegalStateException("Invalid separator liquid-volume design basis");
    }
    if (vertical) {
      innerDiameter = Math.max(innerDiameter, Math.cbrt(4.0 * requiredVolume / (5.0 * Math.PI)));
      tantanLength = verticalVesselTanTanLength(innerDiameter, liquidFlow * volumeSafetyFactor, requiredVolume,
          calcInletNozzleID(), gasLoadFactor > 0.11);
      scrubberCyclones = gasLoadFactor > 0.11;
      return 1.0;
    }
    // The HLL screen uses a height, not the normal liquid area fraction. For a fixed height ratio
    // its K scales as flow / D^2. Apply it before resolving the normal operating level and holdup.
    CapacityConstraint hll = separator.getCapacityConstraints().get("kValue");
    if (hll != null && hll.isEnabled() && separator.getMechanicalDesign() == this
        && separator.getThermoSystem().getNumberOfPhases() > 1 && separator.getThermoSystem().hasPhaseType("gas")) {
      double limit = hll.getApplicableLimit();
      double requiredK = separator.calcKValueAtHLL() * volumeSafetyFactor;
      if (!Double.isFinite(requiredK) || !Double.isFinite(limit) || limit <= 0.0) {
        throw new IllegalStateException("Cannot size separator with invalid gas area, density or K limit at HLL");
      }
      if (requiredK > limit) {
        innerDiameter *= Math.sqrt(requiredK / limit) * (1.0 + 1.0e-12);
      }
    }
    double fraction = liquidAreaFraction;
    boolean levelFree = !isProcessDesignParameterOverridden("Fg") && Double.isFinite(allowableGasVelocity)
        && allowableGasVelocity > 0.0 && gasFlow >= 0.0;
    double diameter = innerDiameter;
    if (levelFree && fraction < MAX_HORIZONTAL_LIQUID_AREA_FRACTION) {
      double area = Math.PI * diameter * diameter / 4.0;
      double level = Math.min(MAX_HORIZONTAL_LIQUID_AREA_FRACTION,
          Math.max(fraction, 1.0 - gasFlow / (allowableGasVelocity * area)));
      if (requiredVolume / (level * area) > 5.0 * diameter) {
        // liquid hold-up governs: smallest diameter at L = 5D with the level as high as the gas section allows (at
        // most half full), found by bisection of 5 D A f(D) - V, which increases with D
        double lo = diameter;
        double hi = Math.max(2.0 * diameter,
            Math.cbrt(4.0 * requiredVolume / (5.0 * Math.PI * Math.max(fraction, 1.0e-6))));
        for (int i = 0; i < 200; i++) {
          double mid = 0.5 * (lo + hi);
          if (holdupMargin(mid, requiredVolume, gasFlow, allowableGasVelocity, fraction) >= 0.0) {
            hi = mid;
          } else {
            lo = mid;
          }
        }
        diameter = hi;
        area = Math.PI * diameter * diameter / 4.0;
        level = Math.min(MAX_HORIZONTAL_LIQUID_AREA_FRACTION,
            Math.max(fraction, 1.0 - gasFlow / (allowableGasVelocity * area)));
      }
      fraction = Math.max(liquidAreaFraction, level);
      innerDiameter = diameter;
      Fg = 1.0 - fraction;
    } // At the maximum tangent length of 5D, capacity is 5*pi*D^3*liquidFraction/4.
    innerDiameter = Math.max(innerDiameter, Math.cbrt(4.0 * requiredVolume / (5.0 * Math.PI * fraction)));
    // Round the final gas area outward so equality does not trip a strict utilization > 1 check.
    innerDiameter *= 1.0 + 1.0e-12;
    double liquidArea = Math.PI * innerDiameter * innerDiameter * fraction / 4.0;
    tantanLength = Math.max(2.0 * innerDiameter, requiredVolume / liquidArea);
    return 1.0 - fraction;
  }

  /**
   * Liquid capacity margin of a horizontal vessel at L = 5D with the highest liquid level the gas section allows.
   *
   * @param diameter inside diameter in m
   * @param volume required liquid volume in m3
   * @param gasFlow design gas flow in m3/s
   * @param velocity allowable gas velocity in m/s
   * @param minFraction smallest liquid area fraction (from Fg)
   * @return capacity minus required volume in m3
   */
  private static double holdupMargin(double diameter, double volume, double gasFlow, double velocity,
      double minFraction) {
    double area = Math.PI * diameter * diameter / 4.0;
    double level = Math.min(MAX_HORIZONTAL_LIQUID_AREA_FRACTION,
        Math.max(minFraction, 1.0 - gasFlow / (velocity * area)));
    return 5.0 * diameter * level * area - volume;
  }

  /**
   * Tangent-to-tangent length of a vertical gas scrubber or separator built up from liquid levels and internal
   * distances (Equinor TR1965 v5.02 SR-49319 and SR-49360, NORSOK P-002:2023 clause 9.3.5.1, API 12J).
   *
   * @param innerDiameter vessel inside diameter in m
   * @param liquidFlow design liquid flow in m3/s
   * @param retentionVolume liquid volume to hold between bottom level and LAHH in m3
   * @param inletNozzleId inlet nozzle inside diameter in m
   * @param cyclones true for mesh pad plus axial-flow demisting cyclones, false for a mesh pad only
   * @return tangent-to-tangent length in m
   */
  public static double verticalVesselTanTanLength(double innerDiameter, double liquidFlow, double retentionVolume,
      double inletNozzleId, boolean cyclones) {
    double area = Math.PI * innerDiameter * innerDiameter / 4.0;
    double interval = Math.max(0.15, 30.0 * Math.max(0.0, liquidFlow) / area);
    double liquidSection = Math.max(4.0 * interval, Math.max(0.0, retentionVolume) / area);
    double bottom = 0.15;
    double nozzle = Math.max(0.05, inletNozzleId);
    double inletClearance = Math.max(0.5, nozzle);
    double demisting;
    if (cyclones) {
      double gap = Math.max(0.75, 0.3 * innerDiameter);
      demisting = gap + 0.15 + gap + 0.6;
    } else {
      demisting = Math.max(0.9, 0.45 * innerDiameter) + 0.15;
    }
    double top = 0.3;
    return bottom + liquidSection + inletClearance + nozzle + demisting + top;
  }

  /**
   * Returns whether the last sizing treated the vessel as a vertical gas scrubber (liquid below 1 % of gas flow).
   *
   * @return true when sized as a scrubber
   */
  public boolean isSizedAsScrubber() {
    return sizedAsScrubber;
  }

  /**
   * Returns the demisting internals assumed by the last vertical sizing.
   *
   * @return "mesh pad and axial-flow cyclones" or "mesh pad"
   */
  public String getScrubberInternals() {
    return scrubberCyclones ? "mesh pad and axial-flow cyclones" : "mesh pad";
  }

  /**
   * Sets the liquid-to-gas actual volume flow ratio below which a vertical vessel is sized as a gas scrubber.
   *
   * @param ratio ratio, default 0.01
   */
  public void setScrubberLiquidToGasRatio(double ratio) {
    this.scrubberLiquidToGasRatio = ratio;
  }

  /**
   * Loads process design parameters from the TechnicalRequirements_Process database.
   */
  public void loadProcessDesignParameters() {
    java.util.Map<String, ProcessDesignParameters.Value> parameters = ProcessDesignParameters.load("Separator",
        getProcessDesignCompanyIdentifier());
    validateProcessDesignParameters(parameters, "DesignPressureMargin", "DesignTemperatureMargin",
        "MinDesignTemperature", "FoamAllowanceFactor", "DropletDiameterGas", "DropletDiameterLiquid", "MaxGasVelocity",
        "MaxLiquidVelocity", "MinLiquidRetentionOil", "MinLiquidRetentionWater", "DemisterDeltaP",
        "DemisterVoidFraction", "InletDeviceKFactor", "GasLoadFactor", "Fg", "VolumetricDesignFactor");
    this.designPressureMargin = processDesignParameter(parameters, "DesignPressureMargin", this.designPressureMargin,
        1.0);
    this.designTemperatureMarginC = processDesignParameter(parameters, "DesignTemperatureMargin",
        this.designTemperatureMarginC, 1.0);
    this.minDesignTemperatureC = processDesignParameter(parameters, "MinDesignTemperature", this.minDesignTemperatureC,
        1.0);
    this.foamAllowanceFactor = processDesignParameter(parameters, "FoamAllowanceFactor", this.foamAllowanceFactor, 1.0);
    this.dropletDiameterGasLiquid = processDesignParameter(parameters, "DropletDiameterGas",
        this.dropletDiameterGasLiquid, 1.0);
    this.dropletDiameterLiquidLiquid = processDesignParameter(parameters, "DropletDiameterLiquid",
        this.dropletDiameterLiquidLiquid, 1.0);
    this.maxGasVelocity = processDesignParameter(parameters, "MaxGasVelocity", this.maxGasVelocity, 1.0);
    this.maxLiquidVelocity = processDesignParameter(parameters, "MaxLiquidVelocity", this.maxLiquidVelocity, 1.0);
    this.minOilRetentionTime = processDesignParameter(parameters, "MinLiquidRetentionOil", this.minOilRetentionTime,
        1.0);
    this.minWaterRetentionTime = processDesignParameter(parameters, "MinLiquidRetentionWater",
        this.minWaterRetentionTime, 1.0);
    this.demisterPressureDrop = processDesignParameter(parameters, "DemisterDeltaP", this.demisterPressureDrop, 1.0);
    this.demisterVoidFraction = processDesignParameter(parameters, "DemisterVoidFraction", this.demisterVoidFraction,
        1.0);
    this.inletDeviceKFactor = processDesignParameter(parameters, "InletDeviceKFactor", this.inletDeviceKFactor, 1.0);
    this.gasLoadFactor = processDesignParameter(parameters, "GasLoadFactor", this.gasLoadFactor, 1.0);
    this.Fg = processDesignParameter(parameters, "Fg", this.Fg, 1.0);
    this.volumeSafetyFactor = processDesignParameter(parameters, "VolumetricDesignFactor", this.volumeSafetyFactor,
        1.0);
    if (parameters.containsKey("LiquidRetentionTime") || isProcessDesignParameterOverridden("LiquidRetentionTime")) {
      this.retentionTime = processDesignParameter(parameters, "LiquidRetentionTime", this.retentionTime, 60.0);
    } else {
      this.retentionTime = minOilRetentionTime * 60.0;
      recordProcessDesignParameterSource("LiquidRetentionTime", "DERIVED:MinLiquidRetentionOil");
    }

    SeparatorDesignStandard standard = (SeparatorDesignStandard) getDesignStandard().get("separator process design");
    if (standard != null) {
      if (standard.isFgExplicitlySet() && !isProcessDesignParameterOverridden("Fg")) {
        Fg = standard.getFg();
        recordProcessDesignParameterSource("Fg", "STANDARD_OVERRIDE");
      }
      if (standard.isVolumetricDesignFactorExplicitlySet()
          && !isProcessDesignParameterOverridden("VolumetricDesignFactor")) {
        volumeSafetyFactor = standard.getVolumetricDesignFactor();
        recordProcessDesignParameterSource("VolumetricDesignFactor", "STANDARD_OVERRIDE");
      }
    }
  }

  // ============================================================================
  // Validation Methods
  // ============================================================================

  /**
   * Validates that the actual gas velocity is within acceptable limits.
   *
   * @param actualVelocity actual gas velocity in m/s
   * @return true if velocity is acceptable, false if too high
   */
  public boolean validateGasVelocity(double actualVelocity) {
    return actualVelocity <= maxGasVelocity;
  }

  /**
   * Validates that the actual liquid outlet velocity is within acceptable limits.
   *
   * @param actualVelocity actual liquid velocity in m/s
   * @return true if velocity is acceptable, false if too high
   */
  public boolean validateLiquidVelocity(double actualVelocity) {
    return actualVelocity <= maxLiquidVelocity;
  }

  /**
   * Validates that the actual retention time meets minimum requirements.
   *
   * @param actualRetentionMinutes actual retention time in minutes
   * @param isOil true for oil retention, false for water retention
   * @return true if retention time is sufficient
   */
  public boolean validateRetentionTime(double actualRetentionMinutes, boolean isOil) {
    double minRequired = isOil ? minOilRetentionTime : minWaterRetentionTime;
    return actualRetentionMinutes >= minRequired;
  }

  /**
   * Validates that the droplet diameter is appropriate for separation.
   *
   * @param actualDropletDiameterUm actual droplet diameter in micrometers
   * @param isGasLiquid true for gas-liquid separation, false for liquid-liquid
   * @return true if droplet diameter is at or above design diameter
   */
  public boolean validateDropletDiameter(double actualDropletDiameterUm, boolean isGasLiquid) {
    double designDiameter = isGasLiquid ? dropletDiameterGasLiquid : dropletDiameterLiquidLiquid;
    return actualDropletDiameterUm >= designDiameter;
  }

  // ============================================================================
  // Entrainment Performance Getters
  // ============================================================================

  /**
   * Checks if detailed entrainment calculation was used.
   *
   * @return true if detailed entrainment was used
   */
  public boolean isDetailedEntrainmentUsed() {
    return detailedEntrainmentUsed;
  }

  /**
   * Gets the oil-in-gas entrainment fraction (volume basis).
   *
   * @return oil-in-gas fraction [0-1]
   */
  public double getOilInGasFraction() {
    return oilInGasFraction;
  }

  /**
   * Gets the water-in-gas entrainment fraction (volume basis).
   *
   * @return water-in-gas fraction [0-1]
   */
  public double getWaterInGasFraction() {
    return waterInGasFraction;
  }

  /**
   * Gets the gas-in-oil carry-under fraction (volume basis).
   *
   * @return gas-in-oil fraction [0-1]
   */
  public double getGasInOilFraction() {
    return gasInOilFraction;
  }

  /**
   * Gets the gas-in-water carry-under fraction (volume basis).
   *
   * @return gas-in-water fraction [0-1]
   */
  public double getGasInWaterFraction() {
    return gasInWaterFraction;
  }

  /**
   * Gets the oil-in-water entrainment fraction (volume basis).
   *
   * @return oil-in-water fraction [0-1]
   */
  public double getOilInWaterFraction() {
    return oilInWaterFraction;
  }

  /**
   * Gets the water-in-oil entrainment fraction (volume basis).
   *
   * @return water-in-oil fraction [0-1]
   */
  public double getWaterInOilFraction() {
    return waterInOilFraction;
  }

  /**
   * Gets the overall gas-liquid separation efficiency.
   *
   * @return efficiency [0-1]
   */
  public double getOverallGasLiquidEfficiency() {
    return overallGasLiquidEfficiency;
  }

  /**
   * Gets the mist eliminator efficiency.
   *
   * @return efficiency [0-1]
   */
  public double getMistEliminatorEfficiency() {
    return mistEliminatorEfficiency;
  }

  /**
   * Gets the K-factor utilization (actual/design).
   *
   * @return utilization ratio [0-1]
   */
  public double getKFactorUtilization() {
    return kFactorUtilization;
  }

  /**
   * Checks if the mist eliminator is flooded.
   *
   * @return true if flooded
   */
  public boolean isMistEliminatorFlooded() {
    return mistEliminatorFlooded;
  }

  /**
   * Gets the liquid-in-gas calibration factor.
   *
   * @return calibration factor (1.0 = uncalibrated)
   */
  public double getLiquidInGasCalibrationFactor() {
    return liquidInGasCalibrationFactor;
  }

  /**
   * Gets the gas carry-under calibration factor.
   *
   * @return calibration factor (1.0 = uncalibrated)
   */
  public double getGasCarryUnderCalibrationFactor() {
    return gasCarryUnderCalibrationFactor;
  }

  /**
   * Gets the liquid-liquid calibration factor.
   *
   * @return calibration factor (1.0 = uncalibrated)
   */
  public double getLiquidLiquidCalibrationFactor() {
    return liquidLiquidCalibrationFactor;
  }

  /**
   * Gets the detailed entrainment JSON from the performance calculator.
   *
   * @return JSON string or null if not available
   */
  public String getEntrainmentDetailJson() {
    return entrainmentDetailJson;
  }

  // ============================================================================
  // Entrainment Population Method
  // ============================================================================

  /**
   * Populates entrainment performance fields from the Separator's PerformanceCalculator. Called automatically at the
   * end of {@link #calcDesign()} and {@link #performSizingCalculations()} if the separator has detailed entrainment
   * calculation enabled.
   *
   * <p>
   * If the separator does not have detailed entrainment enabled, all entrainment fields remain at their default values
   * (fractions = 0, calibration factors = 1, booleans = false).
   * </p>
   */
  private void populateEntrainmentResults() {
    if (!(getProcessEquipment() instanceof Separator)) {
      return;
    }
    Separator separator = (Separator) getProcessEquipment();
    if (!separator.isDetailedEntrainmentCalculation()) {
      detailedEntrainmentUsed = false;
      return;
    }
    try {
      SeparatorPerformanceCalculator perf = separator.getPerformanceCalculator();
      if (perf == null) {
        return;
      }
      detailedEntrainmentUsed = true;

      // Entrainment fractions
      oilInGasFraction = perf.getOilInGasFraction();
      waterInGasFraction = perf.getWaterInGasFraction();
      gasInOilFraction = perf.getGasInOilFraction();
      gasInWaterFraction = perf.getGasInWaterFraction();
      oilInWaterFraction = perf.getOilInWaterFraction();
      waterInOilFraction = perf.getWaterInOilFraction();

      // Performance metrics
      overallGasLiquidEfficiency = perf.getOverallGasLiquidEfficiency();
      mistEliminatorEfficiency = perf.getMistEliminatorEfficiency();
      kFactorUtilization = perf.getKFactorUtilization();
      mistEliminatorFlooded = perf.isMistEliminatorFlooded();

      // Calibration factors
      liquidInGasCalibrationFactor = perf.getLiquidInGasCalibrationFactor();
      gasCarryUnderCalibrationFactor = perf.getGasCarryUnderCalibrationFactor();
      liquidLiquidCalibrationFactor = perf.getLiquidLiquidCalibrationFactor();

      // Full detailed JSON
      entrainmentDetailJson = perf.toJson();
    } catch (Exception ex) {
      // Log but don't fail design calculation due to entrainment issues
      detailedEntrainmentUsed = false;
    }
  }

  /**
   * Performs comprehensive validation of separator design against process requirements.
   *
   * @return ValidationResult with status and any issues found
   */
  public SeparatorValidationResult validateDesignComprehensive() {
    SeparatorValidationResult result = new SeparatorValidationResult();

    // Compare actual gas flow (m3/hr) with the orientation-specific area in m2.
    double crossSectionalArea = Math.PI * Math.pow(innerDiameter / 2.0, 2);
    double gasArea = crossSectionalArea
        * ("horizontal".equals(((Separator) getProcessEquipment()).getOrientation()) ? Fg : 1.0);
    double actualGasVelocity = getOperatingGasVolumeFlow() / 3600.0 / gasArea;

    if (!validateGasVelocity(actualGasVelocity)) {
      result.addIssue("Gas velocity " + String.format("%.2f", actualGasVelocity) + " m/s exceeds maximum "
          + String.format("%.2f", maxGasVelocity) + " m/s");
    }

    // Validate retention time
    if (retentionTime < minOilRetentionTime * 60.0) {
      result.addIssue("Oil retention time " + String.format("%.1f", retentionTime / 60.0) + " min below minimum "
          + String.format("%.1f", minOilRetentionTime) + " min");
    }

    // Validate L/D ratio
    double ldRatio = tantanLength / innerDiameter;
    if (ldRatio < 2.0 || ldRatio > 6.0) {
      result.addIssue("L/D ratio " + String.format("%.1f", ldRatio) + " outside recommended range 2.0-6.0");
    }

    // Validate design pressure margin
    if (designPressureMargin < 1.05) {
      result.addIssue(
          "Design pressure margin " + String.format("%.2f", designPressureMargin) + " below recommended 1.05");
    }

    result.setValid(result.getIssues().isEmpty());
    return result;
  }

  /**
   * Inner class to hold validation results.
   */
  public static class SeparatorValidationResult {
    private boolean valid = true;
    private java.util.List<String> issues = new java.util.ArrayList<>();

    public boolean isValid() {
      return valid;
    }

    public void setValid(boolean valid) {
      this.valid = valid;
    }

    public java.util.List<String> getIssues() {
      return issues;
    }

    public void addIssue(String issue) {
      issues.add(issue);
    }
  }
}
