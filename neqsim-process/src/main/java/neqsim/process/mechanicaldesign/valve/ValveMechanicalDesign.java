package neqsim.process.mechanicaldesign.valve;

import neqsim.process.sandmanagement.DnvO501ErosionModel;
import java.awt.BorderLayout;
import java.awt.Container;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.costestimation.valve.ValveCostEstimate;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.phase.PhaseType;
import neqsim.process.equipment.valve.ValveInterface;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.designstandards.ValveDesignStandard;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * ValveMechanicalDesign class provides mechanical design calculations for control valves.
 *
 * <p>
 * This class calculates valve sizing, weight, dimensions, and actuator requirements based on industry standards
 * including ANSI/ISA-75, IEC 60534, and API 6D.
 * </p>
 *
 * <p>
 * Design calculations include:
 * </p>
 * <ul>
 * <li>Valve body sizing and pressure rating selection</li>
 * <li>Body wall thickness estimation</li>
 * <li>Valve weight calculation based on size and rating</li>
 * <li>Face-to-face dimensions per ANSI/ISA standards</li>
 * <li>Actuator sizing for control valves</li>
 * <li>Module dimensions for installation planning</li>
 * </ul>
 *
 * @author esol
 * @version $Id: $Id
 */
public class ValveMechanicalDesign extends MechanicalDesign {
  private static final Logger logger = LogManager.getLogger(ValveMechanicalDesign.class);
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  // ============================================================================
  // Valve Design Constants
  // ============================================================================

  /** Design pressure margin factor. */
  private static final double DESIGN_PRESSURE_MARGIN = 1.10;

  /** Deterministic ordering used when selecting the smallest feasible relative trim. */
  private static final Comparator<ValveTrimOption> TRIM_OPTION_ORDER = new Comparator<ValveTrimOption>() {
    @Override
    public int compare(ValveTrimOption first, ValveTrimOption second) {
      int sizeComparison = Double.compare(first.getRelativeTrimSizePercent(), second.getRelativeTrimSizePercent());
      if (sizeComparison != 0) {
        return sizeComparison;
      }
      int cvComparison = Double.compare(first.getMaximumDesignCv(), second.getMaximumDesignCv());
      if (cvComparison != 0) {
        return cvComparison;
      }
      return first.getIdentifier().compareTo(second.getIdentifier());
    }
  };

  /** Deterministic ordering used to identify the largest available design Cv. */
  private static final Comparator<ValveTrimOption> TRIM_CAPACITY_ORDER = new Comparator<ValveTrimOption>() {
    @Override
    public int compare(ValveTrimOption first, ValveTrimOption second) {
      int cvComparison = Double.compare(first.getMaximumDesignCv(), second.getMaximumDesignCv());
      if (cvComparison != 0) {
        return cvComparison;
      }
      return TRIM_OPTION_ORDER.compare(first, second);
    }
  };

  /** ANSI Class 150 maximum pressure at ambient [bara]. */
  private static final double ANSI_150_MAX_PRESSURE = 19.6;

  /** ANSI Class 300 maximum pressure at ambient [bara]. */
  private static final double ANSI_300_MAX_PRESSURE = 51.1;

  /** ANSI Class 600 maximum pressure at ambient [bara]. */
  private static final double ANSI_600_MAX_PRESSURE = 102.1;

  /** ANSI Class 900 maximum pressure at ambient [bara]. */
  private static final double ANSI_900_MAX_PRESSURE = 153.2;

  /** ANSI Class 1500 maximum pressure at ambient [bara]. */
  private static final double ANSI_1500_MAX_PRESSURE = 255.3;

  /** ANSI Class 2500 maximum pressure at ambient [bara]. */
  private static final double ANSI_2500_MAX_PRESSURE = 425.5;

  // ============================================================================
  // Valve Parameters
  // ============================================================================

  double valveCvMax = 1.0;
  private double requiredCv = Double.NaN;
  private final List<ValveTrimOption> availableTrimOptions = new ArrayList<ValveTrimOption>();
  private double maximumAllowedTrimUtilization = 1.0;
  private ValveTrimSizingResult trimSizingResult = ValveTrimSizingResult.notEvaluated(Double.NaN,
      "No valve sizing case or trim catalog has been evaluated", maximumAllowedTrimUtilization);
  private boolean trimCatalogControlsMaxDesignCv = false;
  double valveWeight = 100.0;
  double inletPressure = 0.0;
  double outletPressure = 0.0;
  double dP = 0.0;
  double diameter = 8 * 0.0254;
  double diameterInlet = 8 * 0.0254;
  double diameterOutlet = 8 * 0.0254;
  double xT = 0.137;
  double FL = 1.0;
  double FD = 1.0;
  boolean allowChoked = false;
  boolean allowLaminar = true;
  boolean fullOutput = true;
  String valveSizingStandard = "default"; // IEC 60534";
  String valveCharacterization = "linear";
  ValveCharacteristic valveCharacterizationMethod = null;

  // ============================================================================
  // Mechanical Design Results
  // ============================================================================

  /** ANSI pressure class (150, 300, 600, 900, 1500, 2500). */
  private int ansiPressureClass = 300;

  /** Valve body nominal size in inches. */
  private double nominalSizeInches = 4.0;

  /** Face-to-face dimension [mm]. */
  private double faceToFace = 0.0;

  /** Valve body wall thickness [mm]. */
  private double bodyWallThickness = 0.0;

  /** Valve body weight [kg]. */
  private double bodyWeight = 0.0;

  /** Actuator weight [kg]. */
  private double actuatorWeight = 0.0;

  /** Required actuator thrust [N]. */
  private double requiredActuatorThrust = 0.0;

  /** Valve stem diameter [mm]. */
  private double stemDiameter = 10.0;

  /** Design pressure [bara]. */
  private double designPressure = 0.0;

  /** Design temperature [C]. */
  private double designTemperature = 0.0;

  /** Valve type description. */
  private String valveType = "Globe";

  /** Flange connection type. */
  private String flangeType = "RF"; // Raised Face

  /**
   * Getter for the field <code>valveCharacterization</code>.
   *
   * @return a {@link java.lang.String} object
   */
  public String getValveCharacterization() {
    return valveCharacterization;
  }

  /**
   * Getter for the field <code>valveCharacterizationMethod</code>.
   *
   * @return a {@link neqsim.process.mechanicaldesign.valve.ValveCharacteristic} object
   */
  public ValveCharacteristic getValveCharacterizationMethod() {
    return valveCharacterizationMethod;
  }

  /**
   * Setter for the field <code>valveCharacterizationMethod</code>.
   *
   * @param valveCharacterizationMethod a {@link neqsim.process.mechanicaldesign.valve.ValveCharacteristic} object
   */
  public void setValveCharacterizationMethod(ValveCharacteristic valveCharacterizationMethod) {
    this.valveCharacterizationMethod = valveCharacterizationMethod;
  }

  /**
   * Getter for the field <code>valveSizingStandard</code>.
   *
   * @return a {@link java.lang.String} object
   */
  public String getValveSizingStandard() {
    return valveSizingStandard;
  }

  /**
   * Setter for the field <code>valveSizingStandard</code>.
   *
   * <p>
   * Available sizing standards:
   * </p>
   * <ul>
   * <li><b>IEC 60534</b> - Standard control valve sizing (single-phase focus)</li>
   * <li><b>IEC 60534 full</b> - Full IEC 60534 implementation with all corrections</li>
   * <li><b>prod choke</b> - Simple production choke model</li>
   * <li><b>Sachdeva</b> - Sachdeva et al. (1986) mechanistic two-phase choke model</li>
   * <li><b>Gilbert</b> - Gilbert (1954) empirical correlation</li>
   * <li><b>Baxendell</b> - Baxendell (1958) empirical correlation</li>
   * <li><b>Ros</b> - Ros (1960) empirical correlation</li>
   * <li><b>Achong</b> - Achong (1961) empirical correlation</li>
   * </ul>
   *
   * @param valveSizingStandard a {@link java.lang.String} object
   */
  public void setValveSizingStandard(String valveSizingStandard) {
    this.valveSizingStandard = valveSizingStandard;
    // valveSizing.
    if (valveSizingStandard.equals("IEC 60534")) {
      valveSizingMethod = new ControlValveSizing_IEC_60534(this);
    } else if (valveSizingStandard.equals("IEC 60534 full")) {
      valveSizingMethod = new ControlValveSizing_IEC_60534_full(this);
    } else if (valveSizingStandard.equals("prod choke")) {
      valveSizingMethod = new ControlValveSizing_simple(this);
    } else if (valveSizingStandard.equalsIgnoreCase("Sachdeva")) {
      valveSizingMethod = new ControlValveSizing_MultiphaseChoke(this, "Sachdeva");
    } else if (valveSizingStandard.equalsIgnoreCase("Gilbert")) {
      valveSizingMethod = new ControlValveSizing_MultiphaseChoke(this, "Gilbert");
    } else if (valveSizingStandard.equalsIgnoreCase("Baxendell")) {
      valveSizingMethod = new ControlValveSizing_MultiphaseChoke(this, "Baxendell");
    } else if (valveSizingStandard.equalsIgnoreCase("Ros")) {
      valveSizingMethod = new ControlValveSizing_MultiphaseChoke(this, "Ros");
    } else if (valveSizingStandard.equalsIgnoreCase("Achong")) {
      valveSizingMethod = new ControlValveSizing_MultiphaseChoke(this, "Achong");
    } else {
      valveSizingMethod = new ControlValveSizing(this);
    }
  }

  /**
   * Sets the valve characterization type.
   *
   * <p>
   * Available valve characteristics:
   * </p>
   * <ul>
   * <li><b>linear</b> - Flow is directly proportional to valve opening. Best when pressure drop is constant.</li>
   * <li><b>equal percentage</b> - Equal increments produce equal percentage changes in flow. Most common for process
   * control.</li>
   * <li><b>quick opening</b> - Large flow change at small openings. Used for on/off and safety applications.</li>
   * <li><b>modified parabolic</b> - Compromise between linear and equal percentage.</li>
   * </ul>
   *
   * @param valveCharacterization the characterization type: "linear", "equal percentage", "quick opening", or "modified
   * parabolic"
   */
  public void setValveCharacterization(String valveCharacterization) {
    this.valveCharacterization = valveCharacterization;
    if (valveCharacterization.equals("linear")) {
      valveCharacterizationMethod = new LinearCharacteristic();
    } else if (valveCharacterization.equals("equal percentage")) {
      valveCharacterizationMethod = new EqualPercentageCharacteristic();
    } else if (valveCharacterization.equals("quick opening")) {
      valveCharacterizationMethod = new QuickOpeningCharacteristic();
    } else if (valveCharacterization.equals("modified parabolic")) {
      valveCharacterizationMethod = new ModifiedParabolicCharacteristic();
    } else {
      valveCharacterizationMethod = new LinearCharacteristic();
    }
  }

  /**
   * Sets the choke diameter for multiphase choke models.
   *
   * <p>
   * This method is only applicable when using multiphase choke sizing methods (Sachdeva, Gilbert, Baxendell, Ros, or
   * Achong). For other sizing methods, this has no effect.
   * </p>
   *
   * @param diameter the choke diameter value
   * @param unit the unit: "m", "mm", "in", or "64ths"
   */
  public void setChokeDiameter(double diameter, String unit) {
    if (valveSizingMethod instanceof ControlValveSizing_MultiphaseChoke) {
      ((ControlValveSizing_MultiphaseChoke) valveSizingMethod).setChokeDiameter(diameter, unit);
    }
  }

  /**
   * Gets the choke diameter in meters.
   *
   * <p>
   * This method is only applicable when using multiphase choke sizing methods.
   * </p>
   *
   * @return choke diameter in meters, or 0 if not using a choke model
   */
  public double getChokeDiameter() {
    if (valveSizingMethod instanceof ControlValveSizing_MultiphaseChoke) {
      return ((ControlValveSizing_MultiphaseChoke) valveSizingMethod).getChokeDiameter();
    }
    return 0.0;
  }

  /**
   * Sets the discharge coefficient for multiphase choke models.
   *
   * @param cd discharge coefficient (typically 0.75-0.90)
   */
  public void setChokeDischargeCoefficient(double cd) {
    if (valveSizingMethod instanceof ControlValveSizing_MultiphaseChoke) {
      ((ControlValveSizing_MultiphaseChoke) valveSizingMethod).setDischargeCoefficient(cd);
    }
  }

  /**
   * Sets the nominal choke from a data-sheet flow coefficient and a discharge coefficient.
   *
   * <p>
   * Only applicable with a multiphase choke sizing method; the orifice diameter follows from the Cv and Cd so that the
   * choke model has the capacity of the data-sheet Cv.
   * </p>
   *
   * @param cv flow coefficient at full opening [US Cv], positive
   * @param dischargeCoefficient discharge coefficient Cd [-], greater than zero and at most one
   * @throws IllegalArgumentException if cv is not positive or Cd is outside (0, 1]
   */
  public void setChokeFlowCoefficient(double cv, double dischargeCoefficient) {
    if (valveSizingMethod instanceof ControlValveSizing_MultiphaseChoke) {
      ((ControlValveSizing_MultiphaseChoke) valveSizingMethod).setChokeFlowCoefficient(cv, dischargeCoefficient);
    }
  }

  /**
   * Gets the flow coefficient equivalent to the choke diameter and discharge coefficient at an opening.
   *
   * @param percentOpening valve opening [percent], 0 to 100
   * @return equivalent Cv [US Cv], or 0 if a multiphase choke sizing method is not in use
   */
  public double getChokeEquivalentCv(double percentOpening) {
    if (valveSizingMethod instanceof ControlValveSizing_MultiphaseChoke) {
      return ((ControlValveSizing_MultiphaseChoke) valveSizingMethod).getEquivalentCv(percentOpening);
    }
    return 0.0;
  }

  ControlValveSizingInterface valveSizingMethod = null;

  /**
   * Constructor for ValveMechanicalDesign.
   *
   * @param equipment a {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public ValveMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
    costEstimate = new ValveCostEstimate(this);
    valveSizingMethod = new ControlValveSizing(this);
    valveCharacterizationMethod = new LinearCharacteristic();
  }

  /**
   * getValveSizingMethod.
   *
   * @return a {@link neqsim.process.mechanicaldesign.valve.ControlValveSizingInterface} object
   */
  public ControlValveSizingInterface getValveSizingMethod() {
    return valveSizingMethod;
  }

  /**
   * Basis of the current required-Cv screening for the basic IEC gas sizing method. The same gas-phase dispatch as the
   * native sizing method is used. Do not label the inherited factor as vendor data, or apply this diagnostic to liquid,
   * no-flow, no-pressure-drop, proprietary or different sizing methods. No additional flash or sizing solve is needed
   * to obtain the basis.
   *
   * @return current IEC gas sizing basis, or an empty map when the diagnostic is not applicable
   */
  public Map<String, Object> getCurrentIecGasSizingBasis() {
    if (!(getProcessEquipment() instanceof ThrottlingValve)) {
      return java.util.Collections.emptyMap();
    }
    ControlValveSizingInterface sizing = getValveSizingMethod();
    if (sizing == null || sizing.getClass() != ControlValveSizing_IEC_60534.class) {
      return java.util.Collections.emptyMap();
    }
    ThrottlingValve valve = (ThrottlingValve) getProcessEquipment();
    if (valve.getInletStream() == null || valve.getOutletStream() == null || valve.getInletStream().getFluid() == null
        || valve.getOutletStream().getFluid() == null || !(valve.getInletStream().getFlowRate("kg/hr") > 1e-6)
        || !(valve.getInletStream().getPressure("bara") > valve.getOutletStream().getPressure("bara"))
        || !valve.getInletStream().getFluid().hasPhaseType(PhaseType.GAS)) {
      return java.util.Collections.emptyMap();
    }
    ControlValveSizing_IEC_60534 iec = (ControlValveSizing_IEC_60534) sizing;
    Map<String, Object> basis = new java.util.LinkedHashMap<>();
    basis.put("xT", iec.getxT());
    basis.put("xTFromDefault", iec.usesLegacyDefaultXt());
    String warning = iec.getDefaultXtWarning();
    if (warning != null) {
      basis.put("xTWarning", warning);
    }
    return basis;
  }

  /**
   * Calculates the valve size based on the fluid properties and operating conditions.
   *
   * @return a map containing the calculated valve size and related parameters. If fullOutput is false, the map will be
   * null.
   */
  public Map<String, Object> calcValveSize() {
    Map<String, Object> result = fullOutput ? new HashMap<>() : null;

    result = valveSizingMethod.calcValveSize(((ValveInterface) getProcessEquipment()).getPercentValveOpening());

    return result;
  }

  /** {@inheritDoc} */
  @Override
  public void readDesignSpecifications() {
    super.readDesignSpecifications();

    if (getDesignStandard().containsKey("valve design codes")) {
      logger.info("valve code standard: {}", getDesignStandard().get("valve design codes").getStandardName());
      valveCvMax = ((ValveDesignStandard) getDesignStandard().get("valve design codes")).getValveCvMax();
    } else {
      logger.info("no valve code standard specified; using default");
    }
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    super.calcDesign();
    ThrottlingValve valve1 = (ThrottlingValve) getProcessEquipment();

    // Ensure valve has been run
    if (valve1.getInletStream() == null || valve1.getOutletStream() == null) {
      return;
    }

    // Get operating conditions
    inletPressure = valve1.getInletPressure();
    outletPressure = valve1.getOutletPressure();
    dP = inletPressure - outletPressure;

    double inletTemperature = valve1.getInletStream().getTemperature("C");

    // Calculate design pressure and temperature
    designPressure = inletPressure * DESIGN_PRESSURE_MARGIN;
    designTemperature = inletTemperature + 30.0;

    // Calculate valve sizing
    Map<String, Object> result = calcValveSize();
    this.requiredCv = (double) result.get("Cv");
    this.valveCvMax = requiredCv;
    evaluateAvailableTrimOptions();

    // Select ANSI pressure class
    selectPressureClass(designPressure);

    // Calculate nominal valve size from Cv
    calculateNominalSize(requiredCv);

    // Calculate face-to-face dimension
    calculateFaceToFace();

    // Calculate body wall thickness
    calculateBodyWallThickness();

    // Calculate actuator requirements
    calculateActuatorSizing();

    // Calculate weights
    calculateWeights();

    // Calculate module dimensions
    calculateModuleDimensions();
  }

  /**
   * Select ANSI pressure class based on design pressure.
   *
   * @param pressure design pressure in bara
   */
  private void selectPressureClass(double pressure) {
    if (pressure <= ANSI_150_MAX_PRESSURE) {
      ansiPressureClass = 150;
    } else if (pressure <= ANSI_300_MAX_PRESSURE) {
      ansiPressureClass = 300;
    } else if (pressure <= ANSI_600_MAX_PRESSURE) {
      ansiPressureClass = 600;
    } else if (pressure <= ANSI_900_MAX_PRESSURE) {
      ansiPressureClass = 900;
    } else if (pressure <= ANSI_1500_MAX_PRESSURE) {
      ansiPressureClass = 1500;
    } else {
      ansiPressureClass = 2500;
    }
  }

  /**
   * Calculate nominal valve size from Cv using ISA correlation.
   *
   * <p>
   * For globe valves: Cv ≈ 10 × d² (approximate for full-ported valves).
   * </p>
   *
   * @param cv valve Cv coefficient
   */
  private void calculateNominalSize(double cv) {
    // For globe valves, Cv ≈ 10 × d² where d is in inches
    // Rearranging: d = sqrt(Cv / 10)
    double calculatedSize = Math.sqrt(cv / 10.0);

    // Round to standard pipe sizes
    double[] standardSizes = {0.5, 0.75, 1.0, 1.5, 2.0, 3.0, 4.0, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0, 20.0, 24.0};

    nominalSizeInches = standardSizes[0];
    for (double size : standardSizes) {
      if (calculatedSize <= size * 1.2) {
        nominalSizeInches = size;
        break;
      }
      nominalSizeInches = size;
    }

    // Update diameter fields
    diameter = nominalSizeInches * 0.0254; // Convert to meters
    diameterInlet = diameter;
    diameterOutlet = diameter;

    // Estimate stem diameter from valve size
    stemDiameter = 6.0 + nominalSizeInches * 1.5; // mm
  }

  /**
   * Calculate face-to-face dimension per ANSI/ISA-75.08.
   */
  private void calculateFaceToFace() {
    // Face-to-face dimensions for globe valves per ISA-75.08 (approximate)
    // Values in mm for ANSI Class 150-600
    if (nominalSizeInches <= 1.0) {
      faceToFace = 108.0;
    } else if (nominalSizeInches <= 1.5) {
      faceToFace = 117.0;
    } else if (nominalSizeInches <= 2.0) {
      faceToFace = 152.0;
    } else if (nominalSizeInches <= 3.0) {
      faceToFace = 203.0;
    } else if (nominalSizeInches <= 4.0) {
      faceToFace = 241.0;
    } else if (nominalSizeInches <= 6.0) {
      faceToFace = 292.0;
    } else if (nominalSizeInches <= 8.0) {
      faceToFace = 356.0;
    } else if (nominalSizeInches <= 10.0) {
      faceToFace = 432.0;
    } else if (nominalSizeInches <= 12.0) {
      faceToFace = 495.0;
    } else {
      faceToFace = 508.0 + (nominalSizeInches - 12.0) * 30.0;
    }

    // Increase for higher pressure classes
    if (ansiPressureClass >= 900) {
      faceToFace = faceToFace * 1.15;
    } else if (ansiPressureClass >= 600) {
      faceToFace = faceToFace * 1.05;
    }
  }

  /**
   * Calculate body wall thickness based on pressure rating.
   */
  private void calculateBodyWallThickness() {
    // Simplified calculation based on ASME B16.34 for steel bodies
    // t = P × R / (S × E - 0.6 × P)
    // where P = pressure (MPa), R = inner radius (mm), S = allowable stress, E = joint efficiency

    double pressureMPa = designPressure / 10.0;
    double innerRadiusMm = (nominalSizeInches * 25.4) / 2.0;
    double allowableStressMPa = 138.0; // Typical for carbon steel at ambient
    double jointEfficiency = 1.0;

    bodyWallThickness = (pressureMPa * innerRadiusMm) / (allowableStressMPa * jointEfficiency - 0.6 * pressureMPa);

    // Add corrosion allowance
    bodyWallThickness += getCorrosionAllowance();

    // Minimum wall thickness
    bodyWallThickness = Math.max(3.0, bodyWallThickness);
  }

  /**
   * Calculate actuator sizing requirements.
   */
  private void calculateActuatorSizing() {
    // Seat area calculation
    double seatDiameterMm = nominalSizeInches * 25.4 * 0.85; // 85% of nominal
    double seatAreaMm2 = Math.PI * Math.pow(seatDiameterMm / 2.0, 2);

    // Thrust to overcome fluid forces
    double fluidForceN = designPressure * 0.1 * seatAreaMm2; // MPa × mm² = N

    // Packing friction (typical 10-20% of fluid force)
    double packingFrictionN = fluidForceN * 0.15;

    // Seat load for tight shutoff (typical 5-10 N/mm of seat perimeter)
    double seatPerimeterMm = Math.PI * seatDiameterMm;
    double seatLoadN = seatPerimeterMm * 7.0;

    // Total required thrust
    requiredActuatorThrust = fluidForceN + packingFrictionN + seatLoadN;

    // Safety factor
    requiredActuatorThrust = requiredActuatorThrust * 1.25;

    // Estimate actuator weight from thrust
    // Typical pneumatic spring-diaphragm actuators: ~0.1 kg per N of thrust (rough estimate)
    actuatorWeight = requiredActuatorThrust * 0.015 + 5.0;

    // Minimum actuator weight
    actuatorWeight = Math.max(10.0, actuatorWeight);
  }

  /**
   * Calculate valve weights.
   */
  private void calculateWeights() {
    // Body weight correlation based on size and pressure class
    // Empirical formula: W = k × d^n × (Class/150)^m
    // where k, n, m are empirical constants

    double sizeFactor = Math.pow(nominalSizeInches, 2.5);
    double classFactor = Math.pow(ansiPressureClass / 150.0, 0.5);

    // Globe valve body weight (empirical, kg)
    bodyWeight = 2.5 * sizeFactor * classFactor;

    // Trim and bonnet (approximately 30% of body)
    double trimWeight = bodyWeight * 0.3;

    // Total valve weight
    valveWeight = bodyWeight + trimWeight + actuatorWeight;

    // Store results in base class
    setWeigthVesselShell(bodyWeight);
    setWeigthInternals(trimWeight);
    setWeightTotal(valveWeight);
  }

  /**
   * Calculate module dimensions for installation.
   */
  private void calculateModuleDimensions() {
    // Valve body length
    tantanLength = faceToFace / 1000.0; // Convert to meters

    // Body diameter (approximate)
    innerDiameter = nominalSizeInches * 0.0254; // Nominal pipe size
    outerDiameter = innerDiameter + 2.0 * bodyWallThickness / 1000.0;

    // Module dimensions including actuator
    double valveHeight = faceToFace * 1.5 + 300.0; // Actuator adds height
    setModuleHeight(valveHeight / 1000.0);
    setModuleWidth(faceToFace / 1000.0);
    setModuleLength(faceToFace / 1000.0);

    // Wall thickness
    wallThickness = bodyWallThickness / 1000.0;
  }

  // ============================================================================
  // Vendor Trim Capacity Assessment
  // ============================================================================

  /**
   * Adds an available trim capacity option without material or construction metadata.
   *
   * @param identifier unique option identifier or catalog label
   * @param relativeTrimSizePercent relative trim size in percent of the vendor reference trim
   * @param maximumDesignCv vendor-qualified maximum design Cv
   * @throws IllegalArgumentException when the option data is invalid or the identifier is duplicated
   */
  public void addAvailableTrimOption(String identifier, double relativeTrimSizePercent, double maximumDesignCv) {
    addAvailableTrimOption(identifier, relativeTrimSizePercent, maximumDesignCv, "", "");
  }

  /**
   * Adds an available trim capacity option with engineering provenance.
   *
   * <p>
   * Material and construction are descriptive metadata. NeqSim does not apply a universal Cv correction for terms such
   * as tungsten carbide or brickstopper; the supplied maximum design Cv remains authoritative.
   * </p>
   *
   * @param identifier unique option identifier or catalog label
   * @param relativeTrimSizePercent relative trim size in percent of the vendor reference trim
   * @param maximumDesignCv vendor-qualified maximum design Cv
   * @param material trim material description
   * @param construction trim construction or protection description
   * @throws IllegalArgumentException when the option data is invalid or the identifier is duplicated
   */
  public void addAvailableTrimOption(String identifier, double relativeTrimSizePercent, double maximumDesignCv,
      String material, String construction) {
    ValveTrimOption option = new ValveTrimOption(identifier, relativeTrimSizePercent, maximumDesignCv, material,
        construction);
    for (ValveTrimOption existing : availableTrimOptions) {
      if (existing.getIdentifier().equals(option.getIdentifier())) {
        throw new IllegalArgumentException("Duplicate trim option identifier: " + option.getIdentifier());
      }
    }
    availableTrimOptions.add(option);
    evaluateAvailableTrimOptions();
  }

  /**
   * Removes all available trim capacity options.
   */
  public void clearAvailableTrimOptions() {
    availableTrimOptions.clear();
    trimSizingResult = ValveTrimSizingResult.notEvaluated(requiredCv, "No vendor trim capacity options were supplied",
        maximumAllowedTrimUtilization);
    if (trimCatalogControlsMaxDesignCv) {
      setMaxDesignCv(0.0);
      trimCatalogControlsMaxDesignCv = false;
    }
  }

  /**
   * Gets an immutable snapshot of the available trim options.
   *
   * @return trim options in insertion order
   */
  public List<ValveTrimOption> getAvailableTrimOptions() {
    return Collections.unmodifiableList(new ArrayList<ValveTrimOption>(availableTrimOptions));
  }

  /**
   * Sets the maximum Cv utilization allowed when automatically selecting a trim.
   *
   * <p>
   * A value of {@code 1.0} permits selection up to the vendor-qualified maximum design Cv. A lower value reserves
   * capacity margin, for example {@code 0.8} limits the design case to 80% of the option's maximum Cv.
   * </p>
   *
   * @param maximumAllowedTrimUtilization utilization fraction in the interval (0, 1]
   * @throws IllegalArgumentException when the value is non-finite or outside the permitted interval
   */
  public void setMaximumAllowedTrimUtilization(double maximumAllowedTrimUtilization) {
    if (!Double.isFinite(maximumAllowedTrimUtilization) || maximumAllowedTrimUtilization <= 0.0
        || maximumAllowedTrimUtilization > 1.0) {
      throw new IllegalArgumentException("Maximum allowed trim utilization must be finite and in the interval (0, 1]");
    }
    this.maximumAllowedTrimUtilization = maximumAllowedTrimUtilization;
    evaluateAvailableTrimOptions();
  }

  /**
   * Gets the maximum Cv utilization allowed for automatic trim selection.
   *
   * @return allowed utilization fraction
   */
  public double getMaximumAllowedTrimUtilization() {
    return maximumAllowedTrimUtilization;
  }

  /**
   * Compares the calculated required Cv with the available trim catalog.
   *
   * <p>
   * The smallest relative trim satisfying {@code requiredCv / maximumDesignCv <=
   * maximumAllowedTrimUtilization} is selected. Equal-size options are ordered by maximum design Cv and then
   * identifier. When none is feasible, no option is selected and utilization is reported against the largest supplied
   * maximum design Cv so overload remains visible.
   * </p>
   *
   * @return trim sizing result
   */
  public ValveTrimSizingResult evaluateAvailableTrimOptions() {
    if (!Double.isFinite(requiredCv) || requiredCv <= 0.0) {
      trimSizingResult = ValveTrimSizingResult.notEvaluated(requiredCv,
          "A positive finite required Cv is needed before trim selection", maximumAllowedTrimUtilization);
      return trimSizingResult;
    }
    if (availableTrimOptions.isEmpty()) {
      trimSizingResult = ValveTrimSizingResult.notEvaluated(requiredCv, "No vendor trim capacity options were supplied",
          maximumAllowedTrimUtilization);
      return trimSizingResult;
    }

    List<ValveTrimOption> orderedOptions = new ArrayList<ValveTrimOption>(availableTrimOptions);
    Collections.sort(orderedOptions, TRIM_OPTION_ORDER);
    ValveTrimOption largestOption = Collections.max(orderedOptions, TRIM_CAPACITY_ORDER);
    ValveTrimOption selectedOption = null;
    for (ValveTrimOption option : orderedOptions) {
      double utilization = requiredCv / option.getMaximumDesignCv();
      if (utilization <= maximumAllowedTrimUtilization) {
        selectedOption = option;
        break;
      }
    }

    if (selectedOption != null) {
      trimSizingResult = ValveTrimSizingResult.feasible(requiredCv, selectedOption, largestOption.getMaximumDesignCv(),
          maximumAllowedTrimUtilization);
    } else {
      trimSizingResult = ValveTrimSizingResult.infeasible(requiredCv, largestOption, maximumAllowedTrimUtilization);
    }

    setMaxDesignCv(trimSizingResult.getLimitingTrimOption().getMaximumDesignCv());
    trimCatalogControlsMaxDesignCv = true;
    return trimSizingResult;
  }

  /**
   * Assesses the available trim catalog for an explicitly supplied required Cv.
   *
   * <p>
   * This is useful when the required Cv includes a project-specific design opening, flow case, or safety factor
   * calculated outside {@link #calcDesign()}. The supplied value becomes the current required Cv used by
   * mechanical-design utilization.
   * </p>
   *
   * @param requiredCv required full-open Cv for the design case
   * @return trim sizing result
   * @throws IllegalArgumentException when required Cv is non-finite or not greater than zero
   */
  public ValveTrimSizingResult assessTrimOptionsForRequiredCv(double requiredCv) {
    if (!Double.isFinite(requiredCv) || requiredCv <= 0.0) {
      throw new IllegalArgumentException("Required Cv must be finite and greater than zero");
    }
    this.requiredCv = requiredCv;
    this.valveCvMax = requiredCv;
    return evaluateAvailableTrimOptions();
  }

  /**
   * Gets the latest trim capacity assessment.
   *
   * @return trim sizing result
   */
  public ValveTrimSizingResult getTrimSizingResult() {
    return trimSizingResult;
  }

  /**
   * Gets the selected trim option.
   *
   * @return selected option, or {@code null} when no feasible option was found
   */
  public ValveTrimOption getSelectedTrimOption() {
    return trimSizingResult.getSelectedTrimOption();
  }

  /**
   * Gets the Cv utilization reported by the trim assessment.
   *
   * @return required Cv divided by the limiting option maximum Cv, or zero when not evaluated
   */
  public double getTrimCvUtilization() {
    return trimSizingResult.getUtilization();
  }

  /**
   * Gets the largest maximum design Cv in the supplied trim catalog.
   *
   * @return maximum available Cv, or zero when not evaluated
   */
  public double getMaximumAvailableTrimCv() {
    return trimSizingResult.getMaximumAvailableCv();
  }

  /**
   * Returns the required Cv as the operating value for mechanical-design utilization.
   *
   * @return required Cv, or {@link Double#NaN} before a valid sizing calculation
   */
  @Override
  protected double getOperatingCv() {
    return Double.isFinite(requiredCv) && requiredCv > 0.0 ? requiredCv : Double.NaN;
  }

  // ============================================================================
  // Getters for Design Results
  // ============================================================================

  /**
   * Get the ANSI pressure class.
   *
   * @return ANSI class (150, 300, 600, 900, 1500, or 2500)
   */
  public int getAnsiPressureClass() {
    return ansiPressureClass;
  }

  /**
   * Get the nominal valve size in inches.
   *
   * @return nominal size in inches
   */
  public double getNominalSizeInches() {
    return nominalSizeInches;
  }

  /**
   * Get the face-to-face dimension.
   *
   * @return face-to-face in mm
   */
  public double getFaceToFace() {
    return faceToFace;
  }

  /**
   * Get the body wall thickness.
   *
   * @return wall thickness in mm
   */
  public double getBodyWallThickness() {
    return bodyWallThickness;
  }

  /**
   * Get the required actuator thrust.
   *
   * @return thrust in Newtons
   */
  public double getRequiredActuatorThrust() {
    return requiredActuatorThrust;
  }

  /**
   * Get the actuator weight.
   *
   * @return weight in kg
   */
  public double getActuatorWeight() {
    return actuatorWeight;
  }

  /**
   * Get the design pressure.
   *
   * @return design pressure in bara
   */
  public double getDesignPressure() {
    return designPressure;
  }

  /**
   * Get the design temperature.
   *
   * @return design temperature in Celsius
   */
  public double getDesignTemperature() {
    return designTemperature;
  }

  /**
   * Get the valve type description.
   *
   * @return valve type (Globe, Ball, Butterfly, etc.)
   */
  public String getValveType() {
    return valveType;
  }

  /**
   * Gets the calculated required full-open Cv for the current sizing case.
   *
   * <p>
   * This legacy method retains its historical behavior. Use {@link #getRequiredCv()} for explicit semantics and
   * {@link #getTrimSizingResult()} for the selected trim maximum Cv.
   * </p>
   *
   * @return required full-open Cv
   */
  public double getValveCvMax() {
    return valveCvMax;
  }

  /**
   * Gets the calculated required full-open Cv for the current sizing case.
   *
   * @return required Cv, or {@link Double#NaN} before sizing
   */
  public double getRequiredCv() {
    return requiredCv;
  }

  /**
   * Get the body weight.
   *
   * @return body weight in kg
   */
  public double getBodyWeight() {
    return bodyWeight;
  }

  /**
   * Get the stem diameter.
   *
   * @return stem diameter in mm
   */
  public double getStemDiameter() {
    return stemDiameter;
  }

  /**
   * Get the flange type.
   *
   * @return flange type (RF, RTJ, FF)
   */
  public String getFlangeType() {
    return flangeType;
  }

  /**
   * Get the inlet pressure.
   *
   * @return inlet pressure in bara
   */
  public double getInletPressure() {
    return inletPressure;
  }

  /**
   * Get the outlet pressure.
   *
   * @return outlet pressure in bara
   */
  public double getOutletPressure() {
    return outletPressure;
  }

  /**
   * Get the pressure drop across the valve.
   *
   * @return pressure drop in bar
   */
  public double getDp() {
    return dP;
  }

  /**
   * Get the pressure recovery factor (FL).
   *
   * @return active IEC liquid recovery factor, or the legacy reporting value for other strategies
   */
  public double getFL() {
    if (valveSizingMethod instanceof ControlValveSizing_IEC_60534) {
      return ((ControlValveSizing_IEC_60534) valveSizingMethod).getFL();
    }
    return FL;
  }

  /**
   * Set the liquid pressure recovery factor on the current IEC sizing method. Select the standard first because
   * switching standards creates a new sizing method.
   *
   * @param factor dimensionless liquid recovery factor from the valve data sheet
   * @throws IllegalArgumentException if the factor is outside (0, 1] or non-finite
   * @throws IllegalStateException if the selected method does not support this factor
   */
  public void setFL(double factor) {
    if (!Double.isFinite(factor) || factor <= 0.0 || factor > 1.0) {
      throw new IllegalArgumentException("FL must be finite and in (0, 1]");
    }
    if (!(valveSizingMethod instanceof ControlValveSizing_IEC_60534)) {
      throw new IllegalStateException("Select IEC 60534 or IEC 60534 full before setting FL");
    }
    ((ControlValveSizing_IEC_60534) valveSizingMethod).setFL(factor);
  }

  /**
   * Get the pressure ratio factor (xT).
   *
   * @return pressure ratio factor of the active sizing method
   */
  public double getxT() {
    return valveSizingMethod == null ? xT : valveSizingMethod.getxT();
  }

  /**
   * Set the terminal pressure drop ratio factor on the current sizing method. This controls the gas expansion factor
   * and the pressure drop at which the choked flow limit applies. Select the sizing standard first.
   *
   * @param factor dimensionless xT from the valve data sheet
   * @throws IllegalArgumentException if the factor is outside (0, 1] or non-finite
   */
  public void setxT(double factor) {
    if (!Double.isFinite(factor) || factor <= 0.0 || factor > 1.0) {
      throw new IllegalArgumentException("xT must be finite and in (0, 1]");
    }
    valveSizingMethod.setxT(factor);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResults() {
    JFrame dialog = new JFrame("Unit design " + getProcessEquipment().getName());
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new BorderLayout());

    String[] names = {"Name", "Value", "Unit"};

    String[][] table = new String[20][3];

    int row = 0;
    table[row][0] = "Valve Name";
    table[row][1] = getProcessEquipment().getName();
    table[row][2] = "";
    row++;

    table[row][0] = "Valve Cv";
    table[row][1] = String.format("%.2f", valveCvMax);
    table[row][2] = "-";
    row++;

    table[row][0] = "Nominal Size";
    table[row][1] = String.format("%.1f", nominalSizeInches);
    table[row][2] = "inches";
    row++;

    table[row][0] = "ANSI Pressure Class";
    table[row][1] = Integer.toString(ansiPressureClass);
    table[row][2] = "";
    row++;

    table[row][0] = "Design Pressure";
    table[row][1] = String.format("%.1f", designPressure);
    table[row][2] = "bara";
    row++;

    table[row][0] = "Design Temperature";
    table[row][1] = String.format("%.1f", designTemperature);
    table[row][2] = "°C";
    row++;

    table[row][0] = "Inlet Pressure";
    table[row][1] = String.format("%.2f", inletPressure);
    table[row][2] = "bara";
    row++;

    table[row][0] = "Outlet Pressure";
    table[row][1] = String.format("%.2f", outletPressure);
    table[row][2] = "bara";
    row++;

    table[row][0] = "Face-to-Face";
    table[row][1] = String.format("%.0f", faceToFace);
    table[row][2] = "mm";
    row++;

    table[row][0] = "Body Wall Thickness";
    table[row][1] = String.format("%.1f", bodyWallThickness);
    table[row][2] = "mm";
    row++;

    table[row][0] = "Body Weight";
    table[row][1] = String.format("%.1f", bodyWeight);
    table[row][2] = "kg";
    row++;

    table[row][0] = "Actuator Thrust Required";
    table[row][1] = String.format("%.0f", requiredActuatorThrust);
    table[row][2] = "N";
    row++;

    table[row][0] = "Actuator Weight";
    table[row][1] = String.format("%.1f", actuatorWeight);
    table[row][2] = "kg";
    row++;

    table[row][0] = "Total Valve Weight";
    table[row][1] = String.format("%.1f", valveWeight);
    table[row][2] = "kg";
    row++;

    table[row][0] = "Module Height";
    table[row][1] = String.format("%.3f", getModuleHeight());
    table[row][2] = "m";
    row++;

    table[row][0] = "Module Width";
    table[row][1] = String.format("%.3f", getModuleWidth());
    table[row][2] = "m";

    JTable Jtab = new JTable(table, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.setSize(800, 600);
    dialog.setVisible(true);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns a valve-specific response with additional fields for sizing data, actuator requirements, and flow
   * characteristics.
   * </p>
   */
  @Override
  public ValveMechanicalDesignResponse getResponse() {
    return new ValveMechanicalDesignResponse(this);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns JSON with valve-specific fields.
   * </p>
   */
  @Override
  public String toJson() {
    return getResponse().toJson();
  }

  /** {@inheritDoc} */
  @Override
  protected double calcErosionRate(DnvO501ErosionModel model) {
    // A choke has no straight pipe of its own: it needs the gallery geometry or an explicit bend radius.
    if (hasErosionChokeGallery()) {
      return super.calcErosionRate(model);
    }
    if (Double.isFinite(getErosionBendRadiusRatio())) {
      return model.bend(getErosionBendRadiusRatio()).getAnnualLossMmPerYear();
    }
    return Double.NaN;
  }
}
