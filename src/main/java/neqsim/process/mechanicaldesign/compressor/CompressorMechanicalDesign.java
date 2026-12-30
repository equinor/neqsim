package neqsim.process.mechanicaldesign.compressor;

import java.awt.BorderLayout;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.costestimation.compressor.CompressorCostEstimate;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorMechanicalLosses;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.data.ProcessDesignParameters;
import neqsim.process.mechanicaldesign.designstandards.CompressorDesignStandard;
import neqsim.process.mechanicaldesign.motor.MotorMechanicalDesign;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Mechanical design calculations for compressors. The design is centrifugal unless
 * {@link Compressor#setCompressorType(String)} asks for a screw or reciprocating compressor, or for an automatic
 * choice.
 *
 * <p>
 * This class provides sizing and design calculations for centrifugal compressors based on API 617 and industry
 * practice. Calculations include:
 * <ul>
 * <li>Number of stages based on pressure ratio and head per stage limits</li>
 * <li>Impeller diameter sizing based on flow coefficient</li>
 * <li>Driver power sizing with mechanical losses margin</li>
 * <li>Casing design pressure and temperature</li>
 * <li>Shaft diameter estimation</li>
 * <li>Module footprint and weight estimation</li>
 * </ul>
 *
 * <p>
 * References:
 * <ul>
 * <li>API 617 - Axial and Centrifugal Compressors and Expander-compressors</li>
 * <li>API 672 - Packaged, Integrally Geared Centrifugal Air Compressors</li>
 * </ul>
 *
 * @author NeqSim Development Team
 * @version 2.0
 */
public class CompressorMechanicalDesign extends MechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001L;
  private static final Logger logger = LogManager.getLogger(CompressorMechanicalDesign.class);

  /** Suppress repeated log entries when equipment, system and cost passes size the same duty. */
  private transient String lastSizingWarning;

  // ============================================================================
  // Design Constants (API 617 / Industry Practice)
  // ============================================================================

  /** Maximum polytropic head per stage [kJ/kg] - typical for process gas. */
  private static final double MAX_HEAD_PER_STAGE = 30.0;

  /** Maximum impeller tip speed [m/s] - material limit for steel impellers. */
  private static final double MAX_TIP_SPEED = 350.0;

  /** Typical flow coefficient range for centrifugal impellers. */
  private static final double FLOW_COEFFICIENT_MIN = 0.01;
  private static final double FLOW_COEFFICIENT_MAX = 0.15;
  /** Preliminary head coefficient H [J/kg] / U squared [m2/s2]. */
  private static final double WORK_COEFFICIENT = 0.50;

  /** Preliminary impeller diameter bounds [mm]. */
  private static final double MIN_IMPELLER_DIAMETER = 100.0;
  private static final double MAX_IMPELLER_DIAMETER = 1500.0;

  /** Driver sizing margin per API 617. */
  private static final double DRIVER_MARGIN_SMALL = 1.25; // For power < 150 kW
  private static final double DRIVER_MARGIN_MEDIUM = 1.15; // For 150-750 kW
  private static final double DRIVER_MARGIN_LARGE = 1.10; // For power > 750 kW

  /** Design pressure margin. */
  private static final double DESIGN_PRESSURE_MARGIN = 1.10;

  /** Design temperature margin [C]. */
  private static final double DESIGN_TEMPERATURE_MARGIN = 30.0;

  // ============================================================================
  // Compressor Design Parameters
  // ============================================================================

  /** Compressor design factor from design standard. */
  private double compressorFactor = 1.0;

  /** Number of compression stages. */
  private int numberOfStages = 1;

  /** Impeller outer diameter [mm]. */
  private double impellerDiameter = 300.0;

  /** Shaft diameter at impeller [mm]. */
  private double shaftDiameter = 80.0;

  /** Impeller tip speed [m/s]. */
  private double tipSpeed = 250.0;

  /** Inlet flow coefficient Q / (D squared * U), using actual m3/s and diameter in m. */
  private double flowCoefficient = Double.NaN;

  /** Shaft speed used for the last impeller sizing [rpm]. */
  private double impellerSizingSpeedRPM = Double.NaN;
  /** Whether the shaft speed is a mechanical screening choice independent of the process speed. */
  private boolean automaticSizingSpeed;
  /** Configured speed limits at selection, used to detect stale results. */
  private double sizingMinimumRPM;
  /** Upper speed limit at selection in rpm. */
  private double sizingMaximumRPM;

  /** Actual inlet volume flow used for the last sizing [m3/hr]. */
  private double impellerSizingFlowM3hr = Double.NaN;

  /** Required total polytropic head used for the last sizing [kJ/kg]. */
  private double impellerSizingHead = Double.NaN;

  /** Whether impeller sizing has run since a manual geometry override. */
  private boolean impellerSizingCalculated = false;

  /** Required driver power [kW]. */
  private double driverPower = 0.0;

  /** Driver power margin factor. */
  private double driverMargin = 1.10;

  /** Design pressure [bara]. */
  private double designPressure = 0.0;

  /** Design temperature [C]. */
  private double designTemperature = 0.0;

  /** Maximum continuous speed [rpm]. */
  private double maxContinuousSpeed = 0.0;

  /** Trip speed (typically 105% of max continuous) [rpm]. */
  private double tripSpeed = 0.0;

  /** First ideal bare-shaft bending frequency [Hz]. */
  private double bareShaftFirstBendingFrequencyHz = Double.NaN;

  /** Polytropic head per stage [kJ/kg]. */
  private double headPerStage = 0.0;

  /** Casing type. */
  private CasingType casingType = CasingType.HORIZONTALLY_SPLIT;

  /** Casing weight [kg]. */
  private double casingWeight = 0.0;

  /** Rotor weight [kg]. */
  private double rotorWeight = 0.0;

  /** Bearing span [mm]. */
  private double bearingSpan = 0.0;

  /** Bundle (rotor + internals) weight [kg]. */
  private double bundleWeight = 0.0;

  /** Shaft power below which the automatic choice tries screw and reciprocating compressors first [kW]. */
  private static final double POSITIVE_DISPLACEMENT_POWER_LIMIT = 1500.0;

  /** Type that was asked for in the last design, or null when none was. */
  private CompressorType requestedType = null;

  /** Reason for the type of the last design; empty when no type was asked for. */
  private String compressorTypeReason = "";

  /** Size of a screw or reciprocating compressor, or null for a centrifugal design. */
  private PositiveDisplacementSizing positiveDisplacementSizing = null;

  /** Mechanical losses model reference. */
  private CompressorMechanicalLosses mechanicalLosses = null;

  /** Casing design calculator per API 617 / ASME VIII. */
  private CompressorCasingDesignCalculator casingDesignCalculator = null;

  /** Material grade for casing design. */
  private String casingMaterialGrade = "SA-516-70";

  /** Corrosion allowance for casing [mm]. */
  private double casingCorrosionAllowanceMm = 1.5;

  /** H2S partial pressure for NACE assessment [kPa]. */
  private double h2sPartialPressureKPa = 0.0;

  // ============================================================================
  // Process Design Parameters (Industry Standards)
  // ============================================================================

  /** Surge margin minimum requirement [%]. */
  private double surgeMarginPercent = 10.0;

  /** Stonewall margin minimum requirement [%]. */
  private double stonewallMarginPercent = 10.0;

  /** Minimum turndown requirement [%]. */
  private double minTurndownPercent = 70.0;

  /** Target polytropic efficiency [%]. */
  private double targetPolytropicEfficiency = 80.0;

  /** Minimum polytropic efficiency [%]. */
  private double minPolytropicEfficiency = 75.0;

  /** Design flow margin factor. */
  private double flowMarginFactor = 1.10;

  /** Recycle valve capacity margin [%]. */
  private double recycleValveMarginPercent = 20.0;

  /** Design suction pressure margin [bara]. */
  private double suctionPressureMargin = 0.0;

  /** Maximum discharge temperature [C]. */
  private double maxDischargeTemperatureC = 150.0;

  /** Speed range requirement - minimum [% of rated]. */
  private double minSpeedPercent = 70.0;

  /** Speed range requirement - maximum [% of rated]. */
  private double maxSpeedPercent = 105.0;

  /** Anti-surge control response time requirement [seconds]. */
  private double antiSurgeResponseTimeSec = 2.0;

  /** Maximum allowable suction strainer pressure drop [bar]. */
  private double maxSuctionStrainerDPBar = 0.05;

  /** Seal gas consumption allowance [% of design flow]. */
  private double sealGasConsumptionPercent = 1.0;

  /** Vibration limit at bearing [mm/s RMS]. */
  private double maxBearingVibrationMmS = 2.5;

  /** Calculated surge flow rate [m3/hr]. */
  private double surgeFlowM3hr = 0.0;

  /** Calculated stonewall flow rate [m3/hr]. */
  private double stonewallFlowM3hr = 0.0;

  /** Calculated turndown flow rate [m3/hr]. */
  private double turndownFlowM3hr = 0.0;

  /** Maximum pressure ratio per stage. */
  private double maxPressureRatioPerStage = 3.0;

  /** Design flow margin factor. */
  private double designFlowMargin = 1.10;

  /** Maximum allowable vibration [mm/s RMS]. */
  private double maxVibrationMmPerSec = 5.0;

  /** Minimum seal gas differential pressure [bar]. */
  private double minSealGasDifferentialPressureBar = 2.0;

  /** Maximum number of stages per casing. */
  private int maxStagesPerCasing = 10;

  /** Seal type. */
  private String sealType = "dry_gas";

  /** Bearing type. */
  private String bearingType = "tilting_pad";

  /** Material class. */
  private String materialClass = "carbon_steel";

  /** NACE MR0175 compliance required. */
  private boolean naceCompliance = false;

  /**
   * Casing type enumeration per API 617.
   */
  public enum CasingType {
    /** Horizontally split (barrel type for high pressure). */
    HORIZONTALLY_SPLIT,
    /** Vertically split (most common for process compressors). */
    VERTICALLY_SPLIT,
    /** Barrel type (for high pressure, sour gas). */
    BARREL
  }

  /**
   * Constructor for CompressorMechanicalDesign.
   *
   * @param equipment the compressor equipment
   */
  public CompressorMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
    costEstimate = new CompressorCostEstimate(this);
  }

  /** {@inheritDoc} */
  @Override
  public void readDesignSpecifications() {
    super.readDesignSpecifications();

    if (getDesignStandard().containsKey("compressor design codes")) {
      CompressorDesignStandard compStandard = (CompressorDesignStandard) getDesignStandard()
          .get("compressor design codes");
      compressorFactor = compStandard.getCompressorFactor();
    }
    loadProcessDesignParameters();
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    clearCalculatedDesign();
    Compressor compressor = (Compressor) getProcessEquipment();
    // Ensure compressor has been run
    if (compressor == null || compressor.getThermoSystem() == null || compressor.getInletStream() == null
        || compressor.getOutletStream() == null) {
      return;
    }
    super.calcDesign();

    // Get operating conditions
    compressor.getInletStream().getPressure("bara");
    double dischargePressure = compressor.getOutletStream().getPressure("bara");
    compressor.getInletStream().getTemperature("C");
    double dischargeTemperature = compressor.getOutletStream().getTemperature("C");
    double massFlowRate = compressor.getInletStream().getFlowRate("kg/hr");
    double volumeFlowRate = compressor.getInletStream().getFlowRate("m3/hr");
    double shaftPowerKW = compressor.getPower("kW");
    double polytropicHead = compressor.getPolytropicFluidHead(); // kJ/kg

    // Calculate design pressure and temperature
    designPressure = dischargePressure * DESIGN_PRESSURE_MARGIN;
    designTemperature = dischargeTemperature + DESIGN_TEMPERATURE_MARGIN;

    // A screw or reciprocating compressor has no impeller, so it leaves the centrifugal calculation here
    selectCompressorType(compressor);
    if (positiveDisplacementSizing != null) {
      applyPositiveDisplacementSizing(shaftPowerKW);
      logSizingWarning();
      return;
    }

    // Select casing type based on pressure
    selectCasingType(designPressure);

    // Calculate number of stages and impeller sizing
    sizeImpeller(compressor, volumeFlowRate, polytropicHead);
    logSizingWarning();
    if (!Double.isFinite(impellerDiameter)) {
      return;
    }

    // Calculate shaft diameter
    calculateShaftDiameter(shaftPowerKW, impellerSizingSpeedRPM);

    // The driver must also cover the mechanical losses, so update them for this shaft and operating point first
    mechanicalLosses = compressor.getMechanicalLosses();
    if (mechanicalLosses != null) {
      if (automaticSizingSpeed) {
        // A preliminary selection must not change the process operating point or its loss model.
        mechanicalLosses = org.apache.commons.lang3.SerializationUtils.clone(mechanicalLosses);
        mechanicalLosses.setShaftDiameter(shaftDiameter);
        mechanicalLosses.setOperatingConditions(compressor.getInletStream().getPressure("bara"), dischargePressure,
            impellerSizingSpeedRPM, compressor.getInletStream().getFluid().getMolarMass() * 1000.0,
            compressor.getInletStream().getFluid().getZ());
      } else {
        mechanicalLosses.setShaftDiameter(shaftDiameter);
        compressor.updateMechanicalLosses();
      }
    }

    // Calculate driver sizing
    calculateDriverSizing(shaftPowerKW);

    // Calculate rotor dynamics (critical speeds)
    calculateShaftScreening(impellerSizingSpeedRPM);

    // Calculate weights
    calculateWeights(massFlowRate, designPressure);

    // Calculate module dimensions
    calculateModuleDimensions();

    // Run casing mechanical design per API 617 / ASME Section VIII
    calculateCasingDesign(compressor, shaftPowerKW);
  }

  /** Log the sizing warning, once for each new text. */
  private void logSizingWarning() {
    String warning = getImpellerSizingWarning();
    if (!warning.isEmpty() && !warning.equals(lastSizingWarning)) {
      logger.warn("{}", warning);
    }
    lastSizingWarning = warning;
  }

  /**
   * Calculate the number of stages and the impeller of a centrifugal compressor.
   *
   * @param compressor solved compressor
   * @param volumeFlowRate inlet volume flow in m3/hr
   * @param polytropicHead total polytropic head in kJ/kg
   */
  private void sizeImpeller(Compressor compressor, double volumeFlowRate, double polytropicHead) {
    calculateNumberOfStages(polytropicHead);
    automaticSizingSpeed = compressor.canSelectMechanicalDesignSpeed();
    sizingMinimumRPM = compressor.getMinimumSpeed();
    sizingMaximumRPM = compressor.getMaximumSpeed();
    calculateImpellerSizing(volumeFlowRate, polytropicHead, compressor.getSpeed());
  }

  /**
   * Select the compressor type, with the size of a screw or reciprocating compressor and the reason.
   *
   * <p>
   * Without a requested type the design stays centrifugal. The automatic choice takes the first type that fits. Below
   * 1500 kW the order is screw, reciprocating, centrifugal, because small centrifugal impellers need a high-speed gear
   * and have narrow flow passages. From 1500 kW centrifugal comes first. The limit is a screening value. A compressor
   * with an active performance map stays centrifugal, because the map describes such a machine.
   * </p>
   *
   * @param compressor solved compressor
   */
  private void selectCompressorType(Compressor compressor) {
    requestedType = compressor.getCompressorType() == null ? null
        : CompressorType.fromName(compressor.getCompressorType());
    if (requestedType == null) {
      return;
    }
    if (requestedType != CompressorType.AUTO) {
      compressorTypeReason = "Set by the user.";
      usePositiveDisplacement(sizePositiveDisplacement(requestedType, CompressorDuty.of(compressor)));
      return;
    }
    if (compressor.getCompressorChart() != null && compressor.getCompressorChart().isUseCompressorChart()) {
      compressorTypeReason = "centrifugal: the compressor has an active performance map.";
      return;
    }
    CompressorDuty duty = CompressorDuty.of(compressor);
    boolean small = duty.shaftPower < POSITIVE_DISPLACEMENT_POWER_LIMIT;
    CompressorType[] order = small
        ? new CompressorType[] {CompressorType.SCREW, CompressorType.RECIPROCATING, CompressorType.CENTRIFUGAL}
        : new CompressorType[] {CompressorType.CENTRIFUGAL, CompressorType.SCREW, CompressorType.RECIPROCATING};
    selectFirstFeasibleType(compressor, duty, order);
  }

  /**
   * Try the types in order and keep the first that fits. When none fits, the design stays centrifugal and reports its
   * own sizing issues.
   *
   * @param compressor solved compressor
   * @param duty operating point
   * @param order types to try
   */
  private void selectFirstFeasibleType(Compressor compressor, CompressorDuty duty, CompressorType[] order) {
    StringBuilder rejected = new StringBuilder();
    for (CompressorType type : order) {
      PositiveDisplacementSizing candidate = sizePositiveDisplacement(type, duty);
      List<String> candidateIssues;
      if (candidate == null) {
        sizeImpeller(compressor, compressor.getInletStream().getFlowRate("m3/hr"), compressor.getPolytropicFluidHead());
        candidateIssues = getImpellerSizingIssues();
      } else {
        candidateIssues = candidate.getIssues();
      }
      if (candidateIssues.isEmpty()) {
        compressorTypeReason = String.format(java.util.Locale.ROOT,
            "%s: first type that fits %.3f m3/s at the inlet, pressure ratio %.2f and %.0f kW.", type.getLabel(),
            duty.inletFlow, duty.getPressureRatio(), duty.shaftPower) + rejected;
        usePositiveDisplacement(candidate);
        return;
      }
      rejected.append(" Not ").append(type.getLabel()).append(": ").append(String.join(" ", candidateIssues));
    }
    compressorTypeReason = "No type fits, so the centrifugal result is shown." + rejected;
  }

  /**
   * Size a screw or reciprocating compressor.
   *
   * @param type compressor type
   * @param duty operating point
   * @return the size, or null for other types
   */
  private static PositiveDisplacementSizing sizePositiveDisplacement(CompressorType type, CompressorDuty duty) {
    if (type == CompressorType.SCREW) {
      return new ScrewCompressorSizing(duty);
    }
    return type == CompressorType.RECIPROCATING ? new ReciprocatingCompressorSizing(duty) : null;
  }

  /**
   * Use a screw or reciprocating size, and remove what a centrifugal trial has left behind.
   *
   * @param sizing selected size, or null for a centrifugal design
   */
  private void usePositiveDisplacement(PositiveDisplacementSizing sizing) {
    if (sizing == null) {
      return;
    }
    double keptPressure = designPressure;
    double keptTemperature = designTemperature;
    String keptReason = compressorTypeReason;
    clearCalculatedDesign();
    designPressure = keptPressure;
    designTemperature = keptTemperature;
    compressorTypeReason = keptReason;
    positiveDisplacementSizing = sizing;
  }

  /**
   * Calculate driver, weights and footprint around a screw or reciprocating compressor.
   *
   * <p>
   * The skid shares and the access space are the same screening factors as for a centrifugal compressor. Unlike the
   * centrifugal weight, the total here includes the electric motor.
   * </p>
   *
   * @param shaftPowerKW shaft power in kW
   */
  private void applyPositiveDisplacementSizing(double shaftPowerKW) {
    PositiveDisplacementSizing sizing = positiveDisplacementSizing;
    if (!sizing.isFeasible()) {
      return;
    }
    // The driver margin covers the friction of these machines. The loss model describes a centrifugal shaft.
    mechanicalLosses = null;
    calculateDriverSizing(shaftPowerKW);
    MotorMechanicalDesign motor = new MotorMechanicalDesign(driverPower);
    motor.setPoles(sizing.motorPoles);
    motor.setRatedSpeedRPM(sizing.speed);
    motor.calcDesign();

    numberOfStages = sizing.getStages();
    casingWeight = sizing.getMachineWeight();
    double driveTrainWeight = casingWeight + motor.getMotorWeightKg();
    double pipingWeight = casingWeight * 0.2;
    double electricalWeight = motor.getMotorWeightKg() + driverPower * 0.5;
    double structuralWeight = driveTrainWeight * (0.3 + 0.15);
    double oilSystemWeight = 200.0 + driverPower * 0.1;
    setWeigthVesselShell(casingWeight);
    setWeigthInternals(oilSystemWeight);
    setWeightNozzle(0.0);
    setWeightPiping(pipingWeight);
    setWeightElectroInstrument(electricalWeight);
    setWeightStructualSteel(structuralWeight);
    setWeightTotal(casingWeight + oilSystemWeight + pipingWeight + electricalWeight + structuralWeight);

    double couplingSpace = 0.5;
    double auxiliarySpace = 2.0;
    double accessWidth = 3.0;
    double pipingHeight = 2.0;
    setModuleLength(
        Math.max(4.0, sizing.machineLength + motor.getMotorLengthMm() / 1000.0 + couplingSpace + auxiliarySpace));
    setModuleWidth(Math.max(3.0, sizing.machineWidth + accessWidth));
    setModuleHeight(Math.max(3.0, sizing.machineHeight + pipingHeight));
  }

  /**
   * List what prevents the use of a screw or reciprocating size.
   *
   * @return sizing issues, and a message when the process or the requested type changed after sizing
   */
  private List<String> getPositiveDisplacementIssues() {
    List<String> issues = new ArrayList<String>(positiveDisplacementSizing.getIssues());
    Compressor compressor = (Compressor) getProcessEquipment();
    if (compressor.getInletStream() == null || compressor.getOutletStream() == null
        || compressor.getThermoSystem() == null
        || !positiveDisplacementSizing.duty.isSameAs(CompressorDuty.of(compressor))) {
      issues.add("Compressor operating point changed after sizing; rerun the process and calcDesign().");
    }
    return issues;
  }

  /**
   * Check whether another compressor type was asked for after the last design.
   *
   * @return true when the design is out of date
   */
  private boolean isRequestedTypeChanged() {
    Compressor compressor = (Compressor) getProcessEquipment();
    String current = compressor == null ? null : compressor.getCompressorType();
    return requestedType != (current == null ? null : CompressorType.fromName(current));
  }

  /**
   * Clear calculated results before sizing so an incomplete run cannot expose geometry or weights from an earlier run.
   * Configured design limits, materials and the process mechanical-loss model are preserved.
   */
  private void clearCalculatedDesign() {
    positiveDisplacementSizing = null;
    compressorTypeReason = "";
    impellerSizingCalculated = false;
    automaticSizingSpeed = false;
    casingDesignCalculator = null;
    impellerSizingSpeedRPM = Double.NaN;
    impellerSizingFlowM3hr = Double.NaN;
    impellerSizingHead = Double.NaN;
    numberOfStages = 0;
    headPerStage = Double.NaN;
    impellerDiameter = Double.NaN;
    tipSpeed = Double.NaN;
    flowCoefficient = Double.NaN;
    shaftDiameter = Double.NaN;
    driverPower = Double.NaN;
    driverMargin = Double.NaN;
    setMaxDesignPower(Double.NaN);
    designPressure = Double.NaN;
    designTemperature = Double.NaN;
    maxContinuousSpeed = Double.NaN;
    tripSpeed = Double.NaN;
    bareShaftFirstBendingFrequencyHz = Double.NaN;
    bearingSpan = Double.NaN;
    casingWeight = Double.NaN;
    rotorWeight = Double.NaN;
    bundleWeight = Double.NaN;
    innerDiameter = Double.NaN;
    outerDiameter = Double.NaN;
    wallThickness = Double.NaN;
    tantanLength = Double.NaN;
    setWeigthVesselShell(Double.NaN);
    setWeigthInternals(Double.NaN);
    setWeightNozzle(Double.NaN);
    setWeightPiping(Double.NaN);
    setWeightElectroInstrument(Double.NaN);
    setWeightStructualSteel(Double.NaN);
    setWeightTotal(Double.NaN);
    moduleLength = Double.NaN;
    moduleWidth = Double.NaN;
    moduleHeight = Double.NaN;
  }

  /**
   * Run detailed casing mechanical design using the CompressorCasingDesignCalculator.
   *
   * <p>
   * Transfers operating conditions from the compressor to the calculator and runs all casing design checks per API 617,
   * ASME VIII, ASME B16.5, and NACE MR0175.
   * </p>
   *
   * @param compressor the compressor equipment
   * @param shaftPowerKW shaft power in kW
   */
  private void calculateCasingDesign(Compressor compressor, double shaftPowerKW) {
    casingDesignCalculator = new CompressorCasingDesignCalculator();

    // Transfer operating conditions
    casingDesignCalculator.setDesignPressureBara(designPressure);
    casingDesignCalculator.setDesignTemperatureC(designTemperature);
    casingDesignCalculator.setMaxOperatingPressureMPa(compressor.getOutletStream().getPressure("bara") / 10.0);
    casingDesignCalculator.setMaxOperatingTemperatureC(compressor.getOutletStream().getTemperature("C"));
    casingDesignCalculator.setMinOperatingTemperatureC(compressor.getInletStream().getTemperature("C"));

    // Transfer geometry from process design
    double casingID = impellerDiameter * 1.3; // Casing ID ~1.3x impeller OD
    casingDesignCalculator.setCasingInnerDiameterMm(casingID);
    casingDesignCalculator.setCasingLengthMm(bearingSpan * 1.3);
    casingDesignCalculator.setNumberOfStages(numberOfStages);
    casingDesignCalculator.setImpellerDiameterMm(impellerDiameter);

    // Transfer casing type
    casingDesignCalculator.setCasingType(casingType);

    // Transfer material and corrosion settings
    casingDesignCalculator.setMaterialGrade(casingMaterialGrade);
    casingDesignCalculator.setCorrosionAllowanceMm(casingCorrosionAllowanceMm);

    // NACE settings
    casingDesignCalculator.setSourService(naceCompliance);
    casingDesignCalculator.setH2sPartialPressureKPa(h2sPartialPressureKPa);

    // Nozzle sizes - estimate from volume flow
    double volumeFlowM3s = compressor.getInletStream().getFlowRate("m3/hr") / 3600.0;
    double suctionNozzleMm = Math.max(100.0, Math.sqrt(volumeFlowM3s / (Math.PI * 15.0)) * 2000.0); // ~15
                                                                                                    // m/s
                                                                                                    // velocity
    double dischargeNozzleMm = suctionNozzleMm * 0.8; // Typically smaller
    casingDesignCalculator.setSuctionNozzleSizeMm(suctionNozzleMm);
    casingDesignCalculator.setDischargeNozzleSizeMm(dischargeNozzleMm);

    // Run all calculations
    casingDesignCalculator.calculate();
  }

  /**
   * Select casing type based on design pressure per API 617 guidelines.
   *
   * @param pressure design pressure in bara
   */
  private void selectCasingType(double pressure) {
    if (pressure > 100.0) {
      casingType = CasingType.BARREL;
    } else if (pressure > 40.0) {
      casingType = CasingType.HORIZONTALLY_SPLIT;
    } else {
      casingType = CasingType.VERTICALLY_SPLIT;
    }
  }

  /**
   * Calculate number of compression stages based on total head and max head per stage.
   *
   * @param totalPolytropicHead total polytropic head in kJ/kg
   */
  private void calculateNumberOfStages(double totalPolytropicHead) {
    if (!Double.isFinite(totalPolytropicHead) || totalPolytropicHead <= 0) {
      numberOfStages = 1;
      headPerStage = 0;
      return;
    }

    // Number of stages = ceiling(total head / max head per stage)
    numberOfStages = (int) Math.ceil(totalPolytropicHead / MAX_HEAD_PER_STAGE);
    numberOfStages = Math.max(1, numberOfStages);

    // Actual head per stage
    headPerStage = totalPolytropicHead / numberOfStages;
  }

  /**
   * Size equal-head stages at a fixed or selected shaft speed using a preliminary work coefficient.
   *
   * <p>
   * For fixed speeds, additional stages may satisfy the diameter, tip-speed and inlet-flow limits. If no stage count up
   * to {@link #getMaxStagesPerCasing()} is feasible, retain the head-based candidate without clamping its dimensions;
   * {@link #getImpellerSizingIssues()} reports the violated limits. This is a preliminary inlet-stage screen, not an
   * aerodynamic performance map or an API 617 qualification.
   * </p>
   *
   * @param volumeFlowM3hr inlet volume flow rate in m3/hr
   * @param polytropicHead total polytropic head in kJ/kg
   * @param speedRPM shaft speed in rpm
   */
  private void calculateImpellerSizing(double volumeFlowM3hr, double polytropicHead, double speedRPM) {
    impellerSizingCalculated = true;
    impellerSizingSpeedRPM = automaticSizingSpeed ? Double.NaN : speedRPM;
    impellerSizingFlowM3hr = volumeFlowM3hr;
    impellerSizingHead = polytropicHead;
    impellerDiameter = Double.NaN;
    tipSpeed = Double.NaN;
    flowCoefficient = Double.NaN;
    if (!Double.isFinite(speedRPM) || speedRPM <= 0.0 || !Double.isFinite(volumeFlowM3hr) || volumeFlowM3hr <= 0.0
        || !Double.isFinite(polytropicHead) || polytropicHead <= 0.0) {
      numberOfStages = 0;
      headPerStage = Double.NaN;
      return;
    }

    if (automaticSizingSpeed) {
      selectImpellerSpeed();
      return;
    }
    int headBasedStages = numberOfStages;
    // Larger stage counts decrease D and U and increase the inlet flow coefficient monotonically.
    for (int stages = headBasedStages; stages > 0 && stages <= maxStagesPerCasing; stages++) {
      setImpellerCandidate(stages);
      if (getImpellerSizingIssues().isEmpty()) {
        return;
      }
      if (impellerDiameter < MIN_IMPELLER_DIAMETER || flowCoefficient > FLOW_COEFFICIENT_MAX) {
        break;
      }
    }
    setImpellerCandidate(headBasedStages);
  }

  /**
   * Intersect the diameter and inlet-flow intervals for each equal-head stage count. At fixed tip speed U, the flow
   * coefficient is Q/(D^2 U), so both diameter bounds map directly to rpm. Use the geometric midpoint to leave equal
   * multiplicative margins to the limiting speeds. This is a screening choice, not an optimum.
   */
  private void selectImpellerSpeed() {
    if (Double.isFinite(sizingMinimumRPM) && Double.isFinite(sizingMaximumRPM) && sizingMinimumRPM >= 0.0
        && sizingMaximumRPM > 0.0 && sizingMinimumRPM <= sizingMaximumRPM) {
      double flow = impellerSizingFlowM3hr / 3600.0;
      for (int stages = numberOfStages; stages > 0 && stages <= maxStagesPerCasing; stages++) {
        double tip = Math.sqrt(impellerSizingHead / stages * 1000.0 / WORK_COEFFICIENT);
        double minDiameter = Math.max(MIN_IMPELLER_DIAMETER / 1000.0, Math.sqrt(flow / (tip * FLOW_COEFFICIENT_MAX)));
        double maxDiameter = Math.min(MAX_IMPELLER_DIAMETER / 1000.0, Math.sqrt(flow / (tip * FLOW_COEFFICIENT_MIN)));
        double lower = Math.max(sizingMinimumRPM, 60.0 * tip / (Math.PI * maxDiameter));
        double upper = Math.min(sizingMaximumRPM, 60.0 * tip / (Math.PI * minDiameter));
        if (upper < sizingMinimumRPM || minDiameter > MAX_IMPELLER_DIAMETER / 1000.0) {
          break;
        }
        if (tip <= MAX_TIP_SPEED && lower <= upper) {
          impellerSizingSpeedRPM = lower == upper ? lower : Math.sqrt(lower * upper);
          setImpellerCandidate(stages);
          if (getImpellerSizingIssues().isEmpty()) {
            return;
          }
        }
      }
    }
    numberOfStages = 0;
    headPerStage = Double.NaN;
    impellerSizingSpeedRPM = Double.NaN;
    impellerDiameter = Double.NaN;
    flowCoefficient = Double.NaN;
    tipSpeed = Double.NaN;
  }

  /**
   * Recompute all coupled quantities for one equal-head stage count, without clipping.
   *
   * @param stages number of stages
   */
  private void setImpellerCandidate(int stages) {
    numberOfStages = stages;
    headPerStage = impellerSizingHead / stages;
    double requiredTipSpeed = Math.sqrt(headPerStage * 1000.0 / WORK_COEFFICIENT);
    impellerDiameter = requiredTipSpeed * 60.0 / (Math.PI * impellerSizingSpeedRPM) * 1000.0;
    tipSpeed = Math.PI * (impellerDiameter / 1000.0) * impellerSizingSpeedRPM / 60.0;
    flowCoefficient = (impellerSizingFlowM3hr / 3600.0) / (Math.pow(impellerDiameter / 1000.0, 2) * tipSpeed);
  }

  /**
   * Calculate shaft diameter based on torque requirements.
   *
   * @param powerKW shaft power in kW
   * @param speedRPM shaft speed in rpm
   */
  private void calculateShaftDiameter(double powerKW, double speedRPM) {
    if (speedRPM <= 0 || powerKW <= 0) {
      shaftDiameter = 50.0; // Default minimum
      return;
    }

    // Torque = Power / angular velocity
    // T [Nm] = P [W] / omega [rad/s] = P [kW] * 1000 / (2pi * N/60)
    double torqueNm = (powerKW * 1000.0 * 60.0) / (2.0 * Math.PI * speedRPM);

    // Shaft diameter from allowable shear stress (typical: 40-60 MPa for alloy steel)
    // tau = 16T / (pi * d^3) => d = (16T / (pi * tau))^(1/3)
    double allowableShearMPa = 50.0;
    double allowableShearPa = allowableShearMPa * 1e6;

    shaftDiameter = Math.pow((16.0 * torqueNm) / (Math.PI * allowableShearPa), 1.0 / 3.0) * 1000.0;

    // Apply safety factor and round up
    shaftDiameter = shaftDiameter * 1.5;

    // Ensure reasonable range (30-300 mm typical)
    shaftDiameter = Math.max(30.0, Math.min(300.0, shaftDiameter));
  }

  /**
   * Calculate driver power requirement with API 617 margins.
   *
   * @param shaftPowerKW required shaft power in kW
   */
  private void calculateDriverSizing(double shaftPowerKW) {
    // Determine margin based on power level per API 617
    if (shaftPowerKW < 150.0) {
      driverMargin = DRIVER_MARGIN_SMALL;
    } else if (shaftPowerKW < 750.0) {
      driverMargin = DRIVER_MARGIN_MEDIUM;
    } else {
      driverMargin = DRIVER_MARGIN_LARGE;
    }

    // Add mechanical losses if available
    double mechanicalLossKW = 0.0;
    if (mechanicalLosses != null) {
      mechanicalLossKW = mechanicalLosses.getTotalMechanicalLoss();
    }

    // Total driver power
    driverPower = (shaftPowerKW + mechanicalLossKW) * driverMargin;

    // Store in base class
    setMaxDesignPower(driverPower);
  }

  /**
   * Estimate the speed envelope, bearing span and ideal bare-shaft bending frequency.
   *
   * @param operatingSpeedRPM operating speed in rpm
   */
  private void calculateShaftScreening(double operatingSpeedRPM) {
    // Maximum continuous speed (typically 105% of rated)
    maxContinuousSpeed = operatingSpeedRPM * 1.05;

    // Trip speed (typically 110% of max continuous per API 617)
    tripSpeed = maxContinuousSpeed * 1.05;

    // Estimate bearing span based on number of stages and impeller diameter
    bearingSpan = numberOfStages * (impellerDiameter * 0.8) + impellerDiameter;

    // Egle (1969), NASA CR-1317, p. 6 (https://ntrs.nasa.gov/citations/19690014678):
    // omega_1 = (pi / L)^2 sqrt(EI / (rho A)), L [m], E [Pa], I [m^4], rho A [kg/m].
    // The idealized uniform, non-rotating bare shaft excludes disk masses, bearing dynamics and seals.
    double diameterM = shaftDiameter / 1000.0;
    double spanM = bearingSpan / 1000.0;
    if (Double.isFinite(diameterM) && diameterM > 0.0 && Double.isFinite(spanM) && spanM > 0.0) {
      double area = Math.PI * diameterM * diameterM / 4.0;
      double secondMoment = Math.PI * Math.pow(diameterM, 4) / 64.0;
      double massPerLength = 7850.0 * area;
      double angularFrequency = Math.pow(Math.PI / spanM, 2) * Math.sqrt(2.1e11 * secondMoment / massPerLength);
      bareShaftFirstBendingFrequencyHz = angularFrequency / (2.0 * Math.PI);
    }
  }

  /**
   * Calculate compressor weights.
   *
   * @param massFlowKghr mass flow rate in kg/hr
   * @param designPressureBara design pressure in bara
   */
  private void calculateWeights(double massFlowKghr, double designPressureBara) {
    // Empirical weight correlations based on industry data

    // Rotor weight (impellers + shaft)
    double impellerWeight = numberOfStages * 0.5 * Math.pow(impellerDiameter / 100.0, 2.5);
    double shaftWeight = bearingSpan / 1000.0 * 7850.0 * Math.PI * Math.pow(shaftDiameter / 2000.0, 2);
    rotorWeight = impellerWeight + shaftWeight;

    // Casing weight based on pressure and size
    // Thin-wall hoop stress t = P D / (2 S): pressure in MPa (bara / 10), allowable stress 150 MPa, D in mm.
    double casingThickness = designPressureBara / 10.0 * impellerDiameter / (2.0 * 150.0); // mm
    casingThickness = Math.max(10.0, casingThickness); // minimum 10mm
    double casingLength = bearingSpan * 1.3;
    double casingOuterDiameter = impellerDiameter * 1.5;

    // Casing weight = pi * D * L * t * rho
    casingWeight = Math.PI * (casingOuterDiameter / 1000.0) * (casingLength / 1000.0) * (casingThickness / 1000.0)
        * 7850.0;

    // Add end caps (approximately 20% of shell)
    casingWeight = casingWeight * 1.2;

    // For barrel type, add extra 30%
    if (casingType == CasingType.BARREL) {
      casingWeight = casingWeight * 1.3;
    }

    // Bundle weight (rotor + internals like diaphragms, seals)
    double internalsWeight = numberOfStages * 20.0 * Math.pow(impellerDiameter / 300.0, 2);
    bundleWeight = rotorWeight + internalsWeight;

    // Total equipment weight
    double sealSystemWeight = 100.0 * (shaftDiameter / 100.0); // Dry gas seal panels etc.
    double lubeSystemWeight = 200.0 + driverPower * 0.1; // Lube oil console
    double baseWeight = casingWeight * 0.3; // Baseplate

    double emptyVesselWeight = casingWeight + baseWeight;
    double pipingWeight = emptyVesselWeight * 0.2;
    double electricalWeight = driverPower * 0.5; // Cables, junction boxes
    double structuralWeight = emptyVesselWeight * 0.15;

    double totalSkidWeight = emptyVesselWeight + bundleWeight + sealSystemWeight + lubeSystemWeight + pipingWeight
        + electricalWeight + structuralWeight;

    // Store results
    setWeigthVesselShell(casingWeight);
    setWeigthInternals(bundleWeight);
    setWeightNozzle(0.0); // Included in casing
    setWeightPiping(pipingWeight);
    setWeightElectroInstrument(electricalWeight);
    setWeightStructualSteel(structuralWeight);
    setWeightTotal(totalSkidWeight);
    weigthVesselShell = casingWeight;
    weigthInternals = bundleWeight;

    // Set dimensions for base class
    outerDiameter = impellerDiameter * 1.5 / 1000.0; // m
    innerDiameter = impellerDiameter / 1000.0; // m
    tantanLength = bearingSpan * 1.3 / 1000.0; // m
    wallThickness = (outerDiameter - innerDiameter) / 2.0;
  }

  /**
   * Calculate module dimensions for plot plan.
   */
  private void calculateModuleDimensions() {
    // Module dimensions based on compressor train layout
    // Length: compressor + driver + coupling + auxiliaries
    double compressorLength = bearingSpan * 1.5 / 1000.0; // m
    double driverLength = 0.5 + driverPower * 0.001; // Rough motor length estimate
    double couplingSpace = 0.5; // Guard and coupling space
    double auxiliarySpace = 2.0; // Lube oil console, seal gas panel

    moduleLength = compressorLength + driverLength + couplingSpace + auxiliarySpace;
    moduleLength = Math.max(4.0, moduleLength); // Minimum 4m

    // Width: compressor casing + piping + access
    moduleWidth = outerDiameter + 3.0; // 1.5m access each side
    moduleWidth = Math.max(3.0, moduleWidth);

    // Height: compressor centerline + piping + lifting
    moduleHeight = outerDiameter + 2.0;
    moduleHeight = Math.max(3.0, moduleHeight);

    setModuleLength(moduleLength);
    setModuleWidth(moduleWidth);
    setModuleHeight(moduleHeight);
  }

  /** {@inheritDoc} */
  @Override
  public void setDesign() {
    // Apply calculated design parameters back to compressor
    Compressor compressor = (Compressor) getProcessEquipment();
    if (positiveDisplacementSizing != null) {
      maxDesignPower = driverPower;
      return;
    }

    // Initialize mechanical losses with calculated shaft diameter
    if (compressor.getMechanicalLosses() == null) {
      compressor.initMechanicalLosses(shaftDiameter);
    } else {
      compressor.getMechanicalLosses().setShaftDiameter(shaftDiameter);
    }

    // Set max design power
    maxDesignPower = driverPower;
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResults() {
    JFrame dialog = new JFrame("Compressor Design: " + getProcessEquipment().getName());
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new BorderLayout());

    String[] names = {"Parameter", "Value", "Unit"};
    String[][] table = new String[22][3];

    int row = 0;
    table[row][0] = "Number of Stages";
    table[row][1] = String.valueOf(numberOfStages);
    table[row][2] = "-";

    row++;
    table[row][0] = "Head per Stage";
    table[row][1] = String.format("%.1f", headPerStage);
    table[row][2] = "kJ/kg";

    row++;
    table[row][0] = "Impeller Diameter";
    table[row][1] = String.format("%.0f", impellerDiameter);
    table[row][2] = "mm";

    row++;
    table[row][0] = "Tip Speed";
    table[row][1] = String.format("%.1f", tipSpeed);
    table[row][2] = "m/s";

    row++;
    table[row][0] = "Shaft Diameter";
    table[row][1] = String.format("%.0f", shaftDiameter);
    table[row][2] = "mm";

    row++;
    table[row][0] = "Bearing Span";
    table[row][1] = String.format("%.0f", bearingSpan);
    table[row][2] = "mm";

    row++;
    table[row][0] = "Design Pressure";
    table[row][1] = String.format("%.1f", designPressure);
    table[row][2] = "bara";

    row++;
    table[row][0] = "Design Temperature";
    table[row][1] = String.format("%.1f", designTemperature);
    table[row][2] = "C";

    row++;
    table[row][0] = "Casing Type";
    table[row][1] = casingType.toString();
    table[row][2] = "-";

    row++;
    table[row][0] = "Driver Power (with margin)";
    table[row][1] = String.format("%.1f", driverPower);
    table[row][2] = "kW";

    row++;
    table[row][0] = "Driver Margin";
    table[row][1] = String.format("%.0f", driverMargin * 100);
    table[row][2] = "%";

    row++;
    table[row][0] = "Max Continuous Speed";
    table[row][1] = String.format("%.0f", maxContinuousSpeed);
    table[row][2] = "rpm";

    row++;
    table[row][0] = "Trip Speed";
    table[row][1] = String.format("%.0f", tripSpeed);
    table[row][2] = "rpm";

    row++;
    table[row][0] = "Bare-shaft first bending frequency (screening)";
    double bareShaftFrequency = getBareShaftFirstBendingFrequencyHz();
    table[row][1] = Double.isFinite(bareShaftFrequency) ? String.format("%.1f", bareShaftFrequency) : "Unavailable";
    table[row][2] = "Hz";

    row++;
    table[row][0] = "Casing Weight";
    table[row][1] = String.format("%.0f", casingWeight);
    table[row][2] = "kg";

    row++;
    table[row][0] = "Bundle Weight";
    table[row][1] = String.format("%.0f", bundleWeight);
    table[row][2] = "kg";

    row++;
    table[row][0] = "Total Skid Weight";
    table[row][1] = String.format("%.0f", getWeightTotal());
    table[row][2] = "kg";

    row++;
    table[row][0] = "Module Length";
    table[row][1] = String.format("%.1f", moduleLength);
    table[row][2] = "m";

    row++;
    table[row][0] = "Module Width";
    table[row][1] = String.format("%.1f", moduleWidth);
    table[row][2] = "m";

    row++;
    table[row][0] = "Module Height";
    table[row][1] = String.format("%.1f", moduleHeight);
    table[row][2] = "m";

    JTable jTable = new JTable(table, names);
    JScrollPane scrollPane = new JScrollPane(jTable);
    dialogContentPane.add(scrollPane);
    dialog.setSize(500, 500);
    dialog.setVisible(true);
  }

  // ============================================================================
  // Getters and Setters
  // ============================================================================

  /**
   * Get the compressor type of the last design.
   *
   * @return centrifugal, screw or reciprocating
   */
  public CompressorType getDesignedType() {
    return positiveDisplacementSizing == null ? CompressorType.CENTRIFUGAL : positiveDisplacementSizing.getType();
  }

  /**
   * Get the reason for the compressor type.
   *
   * @return reason, or an empty string when no type was asked for
   */
  public String getCompressorTypeReason() {
    return compressorTypeReason == null ? "" : compressorTypeReason;
  }

  /**
   * Get the size of a screw or reciprocating compressor.
   *
   * @return the size, or null for a centrifugal design
   */
  public PositiveDisplacementSizing getPositiveDisplacementSizing() {
    return positiveDisplacementSizing;
  }

  /**
   * Get the calculated number of stages.
   *
   * @return number of compression stages
   */
  public int getNumberOfStages() {
    return numberOfStages;
  }

  /**
   * Set the number of stages (override calculated value).
   *
   * @param numberOfStages number of stages
   */
  public void setNumberOfStages(int numberOfStages) {
    this.numberOfStages = numberOfStages;
    impellerSizingCalculated = false;
  }

  /**
   * Get impeller diameter.
   *
   * @return impeller outer diameter in mm
   */
  public double getImpellerDiameter() {
    return impellerDiameter;
  }

  /**
   * Set impeller diameter (override calculated value).
   *
   * @param impellerDiameter diameter in mm
   */
  public void setImpellerDiameter(double impellerDiameter) {
    this.impellerDiameter = impellerDiameter;
    impellerSizingCalculated = false;
  }

  /**
   * Get shaft diameter.
   *
   * @return shaft diameter in mm
   */
  public double getShaftDiameter() {
    return shaftDiameter;
  }

  /**
   * Set shaft diameter (override calculated value).
   *
   * @param shaftDiameter diameter in mm
   */
  public void setShaftDiameter(double shaftDiameter) {
    this.shaftDiameter = shaftDiameter;
  }

  /**
   * Get impeller tip speed.
   *
   * @return tip speed in m/s
   */
  public double getTipSpeed() {
    return tipSpeed;
  }

  /**
   * Get the inlet flow coefficient of the last sizing candidate.
   *
   * @return dimensionless Q / (D squared * U), or NaN for unavailable sizing inputs
   */
  public double getFlowCoefficient() {
    return flowCoefficient;
  }

  /**
   * Check whether mechanical sizing selected a preliminary shaft speed independently of the process.
   *
   * @return true for a selected speed, false for fixed or unavailable speed
   */
  public boolean isImpellerSpeedSelected() {
    return impellerSizingCalculated && automaticSizingSpeed && Double.isFinite(impellerSizingSpeedRPM);
  }

  /**
   * Check whether the impeller screen supports using the preliminary dimensions and weight.
   *
   * @return true only for a current feasible screen with calculated shaft and skid weight
   */
  public boolean isGeometryAndWeightValid() {
    boolean shaftValid = positiveDisplacementSizing != null || Double.isFinite(shaftDiameter) && shaftDiameter > 0.0;
    return isImpellerSizingFeasible() && shaftValid && Double.isFinite(getWeightTotal()) && getWeightTotal() > 0.0;
  }

  /**
   * Get the implied multiplier from a synchronous two-pole motor to the compressor shaft.
   *
   * @param frequencyHz positive supply frequency in Hz
   * @return shaft rpm divided by synchronous motor rpm, or NaN for invalid inputs or infeasible sizing
   */
  public double getTwoPoleGearRatio(double frequencyHz) {
    return Double.isFinite(frequencyHz) && frequencyHz > 0.0 && isImpellerSizingFeasible()
        ? impellerSizingSpeedRPM / (60.0 * frequencyHz)
        : Double.NaN;
  }

  /**
   * Get the fixed or selected shaft speed used to size the impeller.
   *
   * @return sizing speed in rpm, or NaN before sizing
   */
  public double getImpellerSizingSpeedRPM() {
    return impellerSizingSpeedRPM;
  }

  /**
   * Check the coupled preliminary impeller sizing, including input freshness.
   *
   * @return true only when head, speed, flow, diameter and stage-count checks pass
   */
  public boolean isImpellerSizingFeasible() {
    return getImpellerSizingIssues().isEmpty();
  }

  /**
   * Qualify the geometry and weight from the last preliminary impeller screen.
   *
   * @return equipment, sizing speed and violated limits, or an empty string when the inlet screen passes
   */
  public String getImpellerSizingWarning() {
    List<String> issues = getImpellerSizingIssues();
    if (issues.isEmpty()) {
      return "";
    }
    String name = getProcessEquipment() == null ? "Compressor" : getProcessEquipment().getName();
    if (positiveDisplacementSizing != null) {
      return name + ": sizing as a " + getDesignedType().getLabel() + " compressor failed. " + String.join(" ", issues);
    }
    if (automaticSizingSpeed && !isImpellerSpeedSelected()) {
      return name + ": impeller sizing failed. Geometry and weight unavailable. " + String.join(" ", issues);
    }
    return name + ": impeller sizing failed at " + impellerSizingSpeedRPM
        + " rpm. Verify shaft speed before using the skid weight or weight-based estimates. " + String.join(" ", issues)
        + (requestedType == null ? " Set compressorType to auto to also try screw and reciprocating compressors." : "");
  }

  /**
   * Describe why the last impeller candidate is infeasible or unavailable.
   *
   * <p>
   * An empty list only qualifies the equal-head, fixed-work-coefficient inlet-stage sizing screen. It does not qualify
   * downstream-stage aerodynamics, rotor dynamics, casing design or a vendor compressor map.
   * </p>
   *
   * <p>
   * For a screw or reciprocating design the list holds the sizing issues of that machine, so that one check covers all
   * types.
   * </p>
   *
   * @return independent list of violated limits and stale-input diagnostics
   */
  public List<String> getImpellerSizingIssues() {
    List<String> issues = new ArrayList<String>();
    if ((impellerSizingCalculated || positiveDisplacementSizing != null) && isRequestedTypeChanged()) {
      issues.add("Compressor type changed after sizing; rerun calcDesign().");
      return issues;
    }
    if (positiveDisplacementSizing != null) {
      return getPositiveDisplacementIssues();
    }
    if (!impellerSizingCalculated) {
      issues.add("Impeller sizing has not been calculated or geometry was overridden; run calcDesign().");
      return issues;
    }
    if (automaticSizingSpeed && !isImpellerSpeedSelected() && Double.isFinite(impellerSizingFlowM3hr)
        && impellerSizingFlowM3hr > 0.0 && Double.isFinite(impellerSizingHead) && impellerSizingHead > 0.0) {
      issues.add("No feasible stage count and shaft speed within the configured speed, casing and impeller limits.");
      return issues;
    }
    if (!Double.isFinite(impellerSizingSpeedRPM) || impellerSizingSpeedRPM <= 0.0
        || !Double.isFinite(impellerSizingFlowM3hr) || impellerSizingFlowM3hr <= 0.0
        || !Double.isFinite(impellerSizingHead) || impellerSizingHead <= 0.0) {
      issues.add("Impeller sizing requires finite positive shaft speed, inlet volume flow and polytropic head.");
      return issues;
    }
    Compressor compressor = (Compressor) getProcessEquipment();
    if (compressor == null || compressor.getThermoSystem() == null || compressor.getInletStream() == null
        || compressor.getOutletStream() == null) {
      issues.add("Compressor is missing or not properly initialized; rerun the process and calcDesign().");
      return issues;
    }
    boolean speedChanged = automaticSizingSpeed
        ? !compressor.canSelectMechanicalDesignSpeed() || compressor.getMinimumSpeed() != sizingMinimumRPM
            || compressor.getMaximumSpeed() != sizingMaximumRPM
        : Double.compare(compressor.getSpeed(), impellerSizingSpeedRPM) != 0;
    if (speedChanged || Double.compare(compressor.getInletStream().getFlowRate("m3/hr"), impellerSizingFlowM3hr) != 0
        || Double.compare(compressor.getPolytropicFluidHead(), impellerSizingHead) != 0) {
      issues.add("Compressor speed, inlet flow or head changed after sizing; rerun the process and calcDesign().");
    }
    if (numberOfStages < 1 || numberOfStages > maxStagesPerCasing) {
      issues.add("Impeller stage count " + numberOfStages + " exceeds the configured casing limit " + maxStagesPerCasing
          + " or is not positive.");
    }
    if (!Double.isFinite(headPerStage) || headPerStage <= 0.0 || headPerStage > MAX_HEAD_PER_STAGE) {
      issues.add("Impeller head per stage must be positive and at most " + MAX_HEAD_PER_STAGE + " kJ/kg.");
    }
    if (!Double.isFinite(impellerDiameter) || impellerDiameter < MIN_IMPELLER_DIAMETER
        || impellerDiameter > MAX_IMPELLER_DIAMETER) {
      issues.add("Impeller diameter " + impellerDiameter + " mm is outside " + MIN_IMPELLER_DIAMETER + "-"
          + MAX_IMPELLER_DIAMETER + " mm.");
    }
    if (!Double.isFinite(tipSpeed) || tipSpeed <= 0.0 || tipSpeed > MAX_TIP_SPEED) {
      issues.add("Impeller tip speed must be positive and at most " + MAX_TIP_SPEED + " m/s.");
    }
    if (!Double.isFinite(flowCoefficient) || flowCoefficient < FLOW_COEFFICIENT_MIN
        || flowCoefficient > FLOW_COEFFICIENT_MAX) {
      issues.add("Impeller inlet flow coefficient " + flowCoefficient + " is outside " + FLOW_COEFFICIENT_MIN + "-"
          + FLOW_COEFFICIENT_MAX + " at the specified shaft speed.");
    }
    return issues;
  }

  /**
   * Get required driver power with margin.
   *
   * @return driver power in kW
   */
  public double getDriverPower() {
    return driverPower;
  }

  /**
   * Get design pressure.
   *
   * @return design pressure in bara
   */
  public double getDesignPressure() {
    return designPressure;
  }

  /**
   * Get design temperature.
   *
   * @return design temperature in C
   */
  public double getDesignTemperature() {
    return designTemperature;
  }

  /**
   * Get driver margin factor.
   *
   * @return driver margin factor
   */
  public double getDriverMargin() {
    return driverMargin;
  }

  /**
   * Get maximum continuous speed.
   *
   * @return max continuous speed in rpm
   */
  public double getMaxContinuousSpeed() {
    return maxContinuousSpeed;
  }

  /**
   * Get trip speed.
   *
   * @return trip speed in rpm
   */
  public double getTripSpeed() {
    return tripSpeed;
  }

  /**
   * Gets the assembled rotor's first lateral critical speed.
   *
   * @return NaN, because this mechanical design has no assembled rotor-bearing model
   */
  public double getFirstCriticalSpeed() {
    return Double.NaN;
  }

  /**
   * Gets the first bending frequency of an ideal uniform, simply supported and non-rotating bare shaft.
   *
   * @return shaft screening frequency in Hz, or NaN for unavailable geometry
   */
  public double getBareShaftFirstBendingFrequencyHz() {
    return Double.isFinite(bareShaftFirstBendingFrequencyHz) && bareShaftFirstBendingFrequencyHz > 0.0
        ? bareShaftFirstBendingFrequencyHz
        : Double.NaN;
  }

  /**
   * Get casing type.
   *
   * @return casing type
   */
  public CasingType getCasingType() {
    return casingType;
  }

  /**
   * Set casing type.
   *
   * @param casingType casing type
   */
  public void setCasingType(CasingType casingType) {
    this.casingType = casingType;
  }

  /**
   * Get head per stage.
   *
   * @return polytropic head per stage in kJ/kg
   */
  public double getHeadPerStage() {
    return headPerStage;
  }

  /**
   * Get bearing span.
   *
   * @return bearing span in mm
   */
  public double getBearingSpan() {
    return bearingSpan;
  }

  /**
   * Get casing weight.
   *
   * @return casing weight in kg
   */
  public double getCasingWeight() {
    return casingWeight;
  }

  /**
   * Get bundle (rotor + internals) weight.
   *
   * @return bundle weight in kg
   */
  public double getBundleWeight() {
    return bundleWeight;
  }

  /**
   * Get rotor weight.
   *
   * @return rotor weight in kg
   */
  public double getRotorWeight() {
    return rotorWeight;
  }

  /** {@inheritDoc} */
  @Override
  public double getOuterDiameter() {
    return outerDiameter;
  }

  /** {@inheritDoc} */
  @Override
  public double getWallThickness() {
    return wallThickness;
  }

  /** {@inheritDoc} */
  @Override
  public void setWallThickness(double wallThickness) {
    this.wallThickness = wallThickness;
  }

  /** {@inheritDoc} */
  @Override
  public void setOuterDiameter(double outerDiameter) {
    this.outerDiameter = outerDiameter;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns a compressor-specific response with additional fields for staging, driver sizing, and rotordynamic data.
   * </p>
   */
  @Override
  public CompressorMechanicalDesignResponse getResponse() {
    return new CompressorMechanicalDesignResponse(this);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns JSON with compressor-specific fields.
   * </p>
   */
  @Override
  public String toJson() {
    return getResponse().toJson();
  }

  // ============================================================================
  // Process Design Parameter Getters/Setters
  // ============================================================================

  /**
   * Gets the surge margin requirement.
   *
   * @return surge margin as percentage
   */
  public double getSurgeMarginPercent() {
    return surgeMarginPercent;
  }

  /**
   * Sets the surge margin requirement.
   *
   * @param margin surge margin as percentage (typically 10-25%)
   */
  public void setSurgeMarginPercent(double margin) {
    overrideProcessDesignParameter("SurgeMargin");
    this.surgeMarginPercent = margin;
  }

  /**
   * Gets the stonewall margin requirement.
   *
   * @return stonewall margin as percentage
   */
  public double getStonewallMarginPercent() {
    return stonewallMarginPercent;
  }

  /**
   * Sets the stonewall margin requirement.
   *
   * @param margin stonewall margin as percentage
   */
  public void setStonewallMarginPercent(double margin) {
    overrideProcessDesignParameter("StonewallMargin");
    this.stonewallMarginPercent = margin;
  }

  /**
   * Gets the turndown requirement.
   *
   * @return turndown as percentage of design flow
   */
  public double getTurndownPercent() {
    return minTurndownPercent;
  }

  /**
   * Sets the turndown requirement.
   *
   * @param turndown turndown as percentage of design flow (typically 70-100%)
   */
  public void setTurndownPercent(double turndown) {
    overrideProcessDesignParameter("MinTurndown");
    this.minTurndownPercent = turndown;
  }

  /**
   * Gets the target polytropic efficiency.
   *
   * @return polytropic efficiency in percent (0-100)
   */
  public double getTargetPolytropicEfficiency() {
    return targetPolytropicEfficiency;
  }

  /**
   * Sets the target polytropic efficiency.
   *
   * @param efficiency polytropic efficiency in percent (typically 75-85)
   */
  public void setTargetPolytropicEfficiency(double efficiency) {
    this.targetPolytropicEfficiency = efficiency;
  }

  /**
   * Gets the minimum polytropic efficiency.
   *
   * @return minimum polytropic efficiency in percent
   */
  public double getMinPolytropicEfficiency() {
    return minPolytropicEfficiency;
  }

  /**
   * Sets the minimum polytropic efficiency.
   *
   * @param efficiency minimum polytropic efficiency in percent
   */
  public void setMinPolytropicEfficiency(double efficiency) {
    overrideProcessDesignParameter("MinPolytropicEfficiency");
    this.minPolytropicEfficiency = efficiency;
  }

  /**
   * Gets the maximum pressure ratio per stage.
   *
   * @return max pressure ratio per stage
   */
  public double getMaxPressureRatioPerStage() {
    return maxPressureRatioPerStage;
  }

  /**
   * Sets the maximum pressure ratio per stage.
   *
   * @param ratio max pressure ratio per stage (typically 2.5-4.0)
   */
  public void setMaxPressureRatioPerStage(double ratio) {
    overrideProcessDesignParameter("MaxPressureRatioPerStage");
    this.maxPressureRatioPerStage = ratio;
  }

  /**
   * Gets the design flow margin.
   *
   * @return design flow margin factor
   */
  public double getDesignFlowMargin() {
    return designFlowMargin;
  }

  /**
   * Sets the design flow margin.
   *
   * @param margin design flow margin factor (typically 1.05-1.15)
   */
  public void setDesignFlowMargin(double margin) {
    this.designFlowMargin = margin;
  }

  /**
   * Gets the maximum allowable vibration.
   *
   * @return max vibration in mm/s RMS
   */
  public double getMaxVibrationMmPerSec() {
    return maxVibrationMmPerSec;
  }

  /**
   * Sets the maximum allowable vibration.
   *
   * @param vibration max vibration in mm/s RMS
   */
  public void setMaxVibrationMmPerSec(double vibration) {
    overrideProcessDesignParameter("VibrationLimitCasing");
    this.maxVibrationMmPerSec = vibration;
  }

  /**
   * Gets the maximum discharge temperature.
   *
   * @return max discharge temperature in Celsius
   */
  public double getMaxDischargeTemperatureC() {
    return maxDischargeTemperatureC;
  }

  /**
   * Sets the maximum discharge temperature.
   *
   * @param tempC max discharge temperature in Celsius
   */
  public void setMaxDischargeTemperatureC(double tempC) {
    overrideProcessDesignParameter("MaxDischargeTemperature");
    this.maxDischargeTemperatureC = tempC;
  }

  /**
   * Gets the minimum seal gas differential pressure.
   *
   * @return min seal gas differential in bar
   */
  public double getMinSealGasDifferentialPressureBar() {
    return minSealGasDifferentialPressureBar;
  }

  /**
   * Sets the minimum seal gas differential pressure.
   *
   * @param pressure min seal gas differential in bar
   */
  public void setMinSealGasDifferentialPressureBar(double pressure) {
    this.minSealGasDifferentialPressureBar = pressure;
  }

  /**
   * Gets the maximum stages per casing.
   *
   * @return max stages per casing
   */
  public int getMaxStagesPerCasing() {
    return maxStagesPerCasing;
  }

  /**
   * Sets the maximum stages per casing.
   *
   * @param stages max stages per casing
   */
  public void setMaxStagesPerCasing(int stages) {
    this.maxStagesPerCasing = stages;
  }

  /**
   * Gets the seal type.
   *
   * @return seal type description
   */
  public String getSealType() {
    return sealType;
  }

  /**
   * Sets the seal type.
   *
   * @param sealType seal type ("dry_gas", "labyrinth", "oil_film")
   */
  public void setSealType(String sealType) {
    this.sealType = sealType;
  }

  /**
   * Gets the bearing type.
   *
   * @return bearing type description
   */
  public String getBearingType() {
    return bearingType;
  }

  /**
   * Sets the bearing type.
   *
   * @param bearingType bearing type ("tilting_pad", "magnetic", "ball")
   */
  public void setBearingType(String bearingType) {
    this.bearingType = bearingType;
  }

  /**
   * Gets the material class.
   *
   * @return material class
   */
  public String getMaterialClass() {
    return materialClass;
  }

  /**
   * Sets the material class.
   *
   * @param materialClass material class for casing and internals
   */
  public void setMaterialClass(String materialClass) {
    this.materialClass = materialClass;
  }

  /**
   * Checks if NACE MR0175 compliance is required.
   *
   * @return true if NACE compliance required
   */
  public boolean isNaceCompliance() {
    return naceCompliance;
  }

  /**
   * Sets NACE MR0175 compliance requirement.
   *
   * @param naceCompliance true if NACE compliance required
   */
  public void setNaceCompliance(boolean naceCompliance) {
    this.naceCompliance = naceCompliance;
  }

  /**
   * Calculates the surge flow rate based on design flow and surge margin.
   *
   * @param designFlowM3hr design volumetric flow rate in m3/hr
   * @return surge flow rate in m3/hr
   */
  public double calculateSurgeFlow(double designFlowM3hr) {
    return designFlowM3hr * (1.0 - surgeMarginPercent / 100.0);
  }

  /**
   * Calculates the stonewall flow rate based on design flow and stonewall margin.
   *
   * @param designFlowM3hr design volumetric flow rate in m3/hr
   * @return stonewall flow rate in m3/hr
   */
  public double calculateStonewallFlow(double designFlowM3hr) {
    return designFlowM3hr * (1.0 + stonewallMarginPercent / 100.0);
  }

  /**
   * Calculates the minimum turndown flow rate.
   *
   * @param designFlowM3hr design volumetric flow rate in m3/hr
   * @return minimum turndown flow rate in m3/hr
   */
  public double calculateTurndownFlow(double designFlowM3hr) {
    return designFlowM3hr * minTurndownPercent / 100.0;
  }

  /**
   * Validates that design operating point is within acceptable margins.
   *
   * @param actualFlowM3hr actual operating flow in m3/hr
   * @param surgeFlowM3hr calculated surge flow in m3/hr
   * @param stonewallFlowM3hr calculated stonewall flow in m3/hr
   * @return true if operating point is acceptable
   */
  public boolean validateOperatingPoint(double actualFlowM3hr, double surgeFlowM3hr, double stonewallFlowM3hr) {
    return actualFlowM3hr > surgeFlowM3hr && actualFlowM3hr < stonewallFlowM3hr;
  }

  /**
   * Loads compressor design parameters from the database based on company standards.
   */
  public void loadProcessDesignParameters() {
    java.util.Map<String, ProcessDesignParameters.Value> parameters = ProcessDesignParameters.load("Compressor",
        getProcessDesignCompanyIdentifier());
    validateProcessDesignParameters(parameters, "SurgeMargin", "StonewallMargin", "MinTurndown",
        "MinPolytropicEfficiency", "MaxPressureRatioPerStage", "VibrationLimitCasing", "MaxDischargeTemperature");
    this.surgeMarginPercent = processDesignParameter(parameters, "SurgeMargin", this.surgeMarginPercent, 1.0);
    this.stonewallMarginPercent = processDesignParameter(parameters, "StonewallMargin", this.stonewallMarginPercent,
        1.0);
    this.minTurndownPercent = processDesignParameter(parameters, "MinTurndown", this.minTurndownPercent, 100.0);
    this.minPolytropicEfficiency = processDesignParameter(parameters, "MinPolytropicEfficiency",
        this.minPolytropicEfficiency, 100.0);
    this.maxPressureRatioPerStage = processDesignParameter(parameters, "MaxPressureRatioPerStage",
        this.maxPressureRatioPerStage, 1.0);
    this.maxVibrationMmPerSec = processDesignParameter(parameters, "VibrationLimitCasing", this.maxVibrationMmPerSec,
        1.0);
    this.maxDischargeTemperatureC = processDesignParameter(parameters, "MaxDischargeTemperature",
        this.maxDischargeTemperatureC, 1.0);
  }

  // ============================================================================
  // Validation Methods
  // ============================================================================

  /**
   * Validates that the actual polytropic efficiency meets minimum requirements.
   *
   * @param actualEfficiency actual polytropic efficiency in percent (0-100)
   * @return true if efficiency is acceptable
   */
  public boolean validateEfficiency(double actualEfficiency) {
    return Double.isFinite(actualEfficiency) && actualEfficiency >= minPolytropicEfficiency
        && actualEfficiency <= 100.0;
  }

  /**
   * Validates that the discharge temperature is within acceptable limits.
   *
   * @param actualTemperatureC actual discharge temperature in Celsius
   * @return true if temperature is acceptable
   */
  public boolean validateDischargeTemperature(double actualTemperatureC) {
    return actualTemperatureC <= maxDischargeTemperatureC;
  }

  /**
   * Validates that the pressure ratio per stage is within acceptable limits.
   *
   * @param actualPressureRatio actual pressure ratio per stage
   * @return true if pressure ratio is acceptable
   */
  public boolean validatePressureRatioPerStage(double actualPressureRatio) {
    return actualPressureRatio <= maxPressureRatioPerStage;
  }

  /**
   * Validates that vibration levels are within acceptable limits.
   *
   * @param actualVibrationMmS actual vibration in mm/s RMS
   * @return true if vibration is acceptable
   */
  public boolean validateVibration(double actualVibrationMmS) {
    return actualVibrationMmS <= maxVibrationMmPerSec;
  }

  /**
   * Performs comprehensive validation of compressor design.
   *
   * @return CompressorValidationResult with status and any issues found
   */
  public CompressorValidationResult validateDesign() {
    CompressorValidationResult result = new CompressorValidationResult();
    for (String issue : getImpellerSizingIssues()) {
      result.addIssue(issue);
    }

    Compressor compressor = (Compressor) getProcessEquipment();
    if (compressor == null || compressor.getThermoSystem() == null || compressor.getInletStream() == null
        || compressor.getOutletStream() == null) {
      result.addIssue("Compressor not properly initialized");
      result.setValid(false);
      return result;
    }

    // Validate discharge temperature
    double dischargeTemp = compressor.getOutletStream().getTemperature("C");
    if (!validateDischargeTemperature(dischargeTemp)) {
      result.addIssue("Discharge temperature " + String.format("%.1f", dischargeTemp) + " °C exceeds maximum "
          + String.format("%.1f", maxDischargeTemperatureC) + " °C");
    }

    // Validate polytropic efficiency
    double actualEfficiency = compressor.getPolytropicEfficiency();
    if (actualEfficiency > 0 && !validateEfficiency(actualEfficiency * 100.0)) {
      result.addIssue("Polytropic efficiency " + String.format("%.1f", actualEfficiency * 100) + "% below minimum "
          + String.format("%.1f", minPolytropicEfficiency) + "%");
    }

    // Validate pressure ratio per stage
    double suctionPressure = compressor.getInletStream().getPressure("bara");
    double dischargePressure = compressor.getOutletStream().getPressure("bara");
    double totalPressureRatio = dischargePressure / suctionPressure;
    // The limits for pressure ratio per stage and surge apply to centrifugal compressors only
    boolean centrifugal = positiveDisplacementSizing == null;
    if (centrifugal && numberOfStages > 0) {
      double pressureRatioPerStage = Math.pow(totalPressureRatio, 1.0 / numberOfStages);
      if (!validatePressureRatioPerStage(pressureRatioPerStage)) {
        result.addIssue("Pressure ratio per stage " + String.format("%.2f", pressureRatioPerStage) + " exceeds maximum "
            + String.format("%.2f", maxPressureRatioPerStage));
      }
    }

    // Validate surge margin
    if (centrifugal && surgeMarginPercent < 10.0) {
      result.addIssue("Surge margin " + String.format("%.1f", surgeMarginPercent) + "% below recommended minimum 10%");
    }

    result.setValid(result.getIssues().isEmpty());
    return result;
  }

  /**
   * Gets the casing design calculator.
   *
   * @return casing design calculator with all results, or null if not yet calculated
   */
  public CompressorCasingDesignCalculator getCasingDesignCalculator() {
    return casingDesignCalculator;
  }

  /**
   * Gets the casing material grade.
   *
   * @return material grade string (e.g., "SA-516-70")
   */
  public String getCasingMaterialGrade() {
    return casingMaterialGrade;
  }

  /**
   * Sets the casing material grade for mechanical design.
   *
   * @param grade material grade per ASME II (e.g., "SA-516-70", "SA-182-F316L", "Inconel-718")
   */
  public void setCasingMaterialGrade(String grade) {
    this.casingMaterialGrade = grade;
  }

  /**
   * Gets the casing corrosion allowance.
   *
   * @return corrosion allowance in mm
   */
  public double getCasingCorrosionAllowanceMm() {
    return casingCorrosionAllowanceMm;
  }

  /**
   * Sets the casing corrosion allowance.
   *
   * @param mm corrosion allowance in mm (typically 1.5-3.0 mm)
   */
  public void setCasingCorrosionAllowanceMm(double mm) {
    this.casingCorrosionAllowanceMm = mm;
  }

  /**
   * Gets the H2S partial pressure for NACE assessment.
   *
   * @return H2S partial pressure in kPa
   */
  public double getH2sPartialPressureKPa() {
    return h2sPartialPressureKPa;
  }

  /**
   * Sets the H2S partial pressure for NACE assessment.
   *
   * @param kpa H2S partial pressure in kPa
   */
  public void setH2sPartialPressureKPa(double kpa) {
    this.h2sPartialPressureKPa = kpa;
  }

  /**
   * Inner class to hold validation results.
   */
  public static class CompressorValidationResult {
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
