package neqsim.process.equipment.compressor;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Screening estimates of bearing losses, lube oil demand and seal gas consumption for centrifugal compressors.
 *
 * <p>
 * The formulas are simple engineering estimates. They are not taken from API 617, API 692 or API 614; those standards
 * define the equipment, not a loss formula. Use supplier data for design.
 * </p>
 * <ul>
 * <li><b>Bearings:</b> Petroff's formula for the drag in a thin laminar oil film between shaft and pads. With the real
 * geometry it is within about 20 % of a Miba DIN 31657 example (60 mm, 28,650 rpm, 12.3 kW) and of the calculation by
 * Brockwell et al. (98 mm, 16,500 rpm, 13.2 kW).</li>
 * <li><b>Dry gas seals:</b> a power law through the two leakage values given by Pennink (Proc. 14th Turbomachinery
 * Symposium, 1985), scaled with gas viscosity, temperature and compressibility.</li>
 * </ul>
 *
 * <p>
 * Results are never moved into a "typical" range. {@link #getWarnings()} tells when an input is outside the range where
 * the formulas are reasonable.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class CompressorMechanicalLosses implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1001L;
  /** Logger for this class. */
  private static final Logger logger = LogManager.getLogger(CompressorMechanicalLosses.class);

  /** Part of the shaft circumference that is covered by the pads of a tilting pad bearing (5 pads of 54 degrees). */
  private static final double TILTING_PAD_COVERAGE = 0.75;

  /** Loss of one thrust bearing divided by the loss of one radial bearing (larger area at a larger radius). */
  private static final double THRUST_TO_RADIAL_LOSS_RATIO = 1.75;

  /** Default oil viscosity [cP], about ISO VG 32 at 50 °C. */
  private static final double DEFAULT_OIL_VISCOSITY_CP = 18.0;

  /** Default bearing length divided by shaft diameter. */
  private static final double DEFAULT_LENGTH_TO_DIAMETER = 0.5;

  /** Default radial clearance divided by shaft diameter (diametral clearance 0.15 % of the diameter). */
  private static final double DEFAULT_CLEARANCE_TO_DIAMETER = 0.00075;

  /** Oil density [kg/m³]. */
  private static final double OIL_DENSITY = 860.0;

  /** Oil heat capacity [kJ/(kg K)]. */
  private static final double OIL_HEAT_CAPACITY = 2.0;

  /** Highest normal surface speed of the shaft in an oil film bearing [m/s]. */
  private static final double MAX_SURFACE_SPEED = 100.0;

  /** Reference leakage [Nm³/hr]: 1.5 scfm of air for a 4 inch shaft and 600 psi (Pennink, 1985). */
  private static final double REFERENCE_LEAKAGE = 2.4;

  /** Shaft diameter of the reference leakage [mm]. */
  private static final double REFERENCE_SHAFT_DIAMETER = 101.6;

  /** Pressure difference of the reference leakage [bar]. */
  private static final double REFERENCE_SEAL_DIFFERENTIAL = 41.4;

  /** Air viscosity of the reference leakage [cP]. */
  private static final double REFERENCE_GAS_VISCOSITY_CP = 0.0185;

  /** Air temperature of the reference leakage [K]. */
  private static final double REFERENCE_GAS_TEMPERATURE = 294.0;

  /**
   * Pressure exponent of the leakage. It follows from the second value of Pennink, 0.2 scfm for a 2 inch shaft and 200
   * psi, when the leakage is proportional to the shaft diameter: ln(7.5 / 2) / ln(3) = 1.2.
   */
  private static final double SEAL_PRESSURE_EXPONENT = 1.2;

  /** Default seal gas viscosity [cP], about natural gas at 40 °C. */
  private static final double DEFAULT_GAS_VISCOSITY_CP = 0.012;

  /** Pressure difference above which the leakage is a long extrapolation [bar]. */
  private static final double MAX_SEAL_DIFFERENTIAL = 100.0;

  /** Default vent pressure of the primary seal [bara]. */
  private static final double DEFAULT_VENT_PRESSURE = 1.01325;

  // ============================================================================
  // Seal Configuration
  // ============================================================================

  /**
   * Seal type enumeration.
   */
  public enum SealType {
    /** Dry gas seal - tandem arrangement (most common). */
    DRY_GAS_TANDEM,
    /** Dry gas seal - double opposed arrangement. */
    DRY_GAS_DOUBLE,
    /** Dry gas seal - single seal. */
    DRY_GAS_SINGLE,
    /** Oil film seal (legacy). */
    OIL_FILM,
    /** Labyrinth seal (non-contacting). */
    LABYRINTH
  }

  /**
   * Bearing type enumeration.
   */
  public enum BearingType {
    /** Tilting pad journal bearing (most common). */
    TILTING_PAD,
    /** Plain sleeve bearing. */
    PLAIN_SLEEVE,
    /** Magnetic bearing (active). */
    MAGNETIC_ACTIVE,
    /** Gas foil bearing. */
    GAS_FOIL
  }

  // ============================================================================
  // Seal Parameters
  // ============================================================================

  /** Seal type (default: tandem dry gas seal). */
  private SealType sealType = SealType.DRY_GAS_TANDEM;

  /** Shaft diameter at seal location [mm]. */
  private double shaftDiameter = 100.0;

  /** Seal gas supply pressure [bara]. */
  private double sealGasSupplyPressure = 0.0;

  /** Pressure at the seal [bara]; zero means suction pressure. */
  private double sealCavityPressure = 0.0;

  /** Vent pressure behind the primary seal [bara]; zero means atmospheric pressure. */
  private double primaryVentPressure = 0.0;

  /** Seal gas viscosity [cP]; zero means the default value. */
  private double sealGasViscosity = 0.0;

  /** Seal gas supply temperature [°C]. */
  private double sealGasSupplyTemperature = 40.0;

  /** Primary seal leakage rate [Nm³/hr per seal]. */
  private double primarySealLeakage = 0.0;

  /** Secondary seal leakage rate [Nm³/hr per seal]. */
  private double secondarySealLeakage = 0.0;

  /** Number of seal assemblies (typically 2 for single shaft). */
  private int numberOfSeals = 2;

  /** Buffer gas flow rate [Nm³/hr per seal]. */
  private double bufferGasFlow = 0.0;

  /** Separation gas (nitrogen) flow rate [Nm³/hr per seal]. */
  private double separationGasFlow = 0.0;

  // ============================================================================
  // Bearing Parameters
  // ============================================================================

  /** Bearing type. */
  private BearingType bearingType = BearingType.TILTING_PAD;

  /** Number of radial bearings. */
  private int numberOfRadialBearings = 2;

  /** Number of thrust bearings. */
  private int numberOfThrustBearings = 1;

  /** Radial bearing power loss [kW per bearing]. */
  private double radialBearingLoss = 0.0;

  /** Thrust bearing power loss [kW]. */
  private double thrustBearingLoss = 0.0;

  /** Lube oil viscosity in the bearing film [cP]; zero means the default value. */
  private double lubeOilViscosity = 0.0;

  /** Radial bearing length [mm]; zero means half the shaft diameter. */
  private double bearingLength = 0.0;

  /** Radial bearing clearance on the radius [mm]; zero means 0.075 % of the shaft diameter. */
  private double bearingRadialClearance = 0.0;

  /** Last warnings written to the log, so that the same text is not repeated in every calculation. */
  private transient String lastLoggedWarnings;

  /** Lube oil flow rate [L/min]. */
  private double lubeOilFlowRate = 0.0;

  /** Lube oil inlet temperature [°C]. */
  private double lubeOilInletTemp = 40.0;

  /** Lube oil outlet temperature [°C]. */
  private double lubeOilOutletTemp = 55.0;

  // ============================================================================
  // Operating Conditions (set from Compressor)
  // ============================================================================

  /** Compressor suction pressure [bara]. */
  private double suctionPressure = 1.0;

  /** Compressor discharge pressure [bara]. */
  private double dischargePressure = 10.0;

  /** Shaft speed [rpm]. */
  private double shaftSpeed = 10000.0;

  /** Gas molecular weight [kg/kmol]. */
  private double gasMolecularWeight = 18.0;

  /** Gas compressibility factor at seal conditions. */
  private double gasCompressibilityZ = 0.95;

  // ============================================================================
  // Constructors
  // ============================================================================

  /**
   * Default constructor with typical values for medium-sized compressor.
   */
  public CompressorMechanicalLosses() {
    // Default initialization
  }

  /**
   * Constructor with shaft diameter specification.
   *
   * @param shaftDiameterMm shaft diameter in mm
   */
  public CompressorMechanicalLosses(double shaftDiameterMm) {
    this.shaftDiameter = shaftDiameterMm;
  }

  // ============================================================================
  // Dry Gas Seal Calculations
  // ============================================================================

  /**
   * Calculate the leakage of the primary seals.
   *
   * <p>
   * A dry gas seal leaks through a gas film of a few micrometre between two flat faces. The driving pressure is the
   * pressure at the seal minus the vent pressure. Both ends of a compressor are normally connected to suction pressure,
   * so the discharge pressure has no direct effect.
   * </p>
   *
   * <p>
   * leakage = 2.4 Nm³/hr · (D / 101.6 mm) · (Δp / 41.4 bar)^1.2 · (0.0185 cP / μ) · (294 K / T) / Z · type factor. The
   * first three terms go through two published values. The film flow is laminar, so the normal volume flow is inversely
   * proportional to viscosity, temperature and compressibility. The type factors are rough ratios.
   * </p>
   *
   * @return primary seal leakage rate in Nm³/hr (total for all seals), zero if the vent pressure is above the seal
   * pressure
   */
  public double calculatePrimarySealLeakage() {
    double differentialPressure = getSealDifferentialPressure();
    if (differentialPressure <= 0.0) {
      primarySealLeakage = 0.0;
      return primarySealLeakage;
    }
    double temperatureK = sealGasSupplyTemperature + 273.15;
    double compressibility = isPositive(gasCompressibilityZ) ? gasCompressibilityZ : 1.0;
    double gasFactor = REFERENCE_GAS_VISCOSITY_CP / getSealGasViscosity() * REFERENCE_GAS_TEMPERATURE / temperatureK
        / compressibility;
    primarySealLeakage = REFERENCE_LEAKAGE * getSealTypeFactor() * shaftDiameter / REFERENCE_SHAFT_DIAMETER
        * Math.pow(differentialPressure / REFERENCE_SEAL_DIFFERENTIAL, SEAL_PRESSURE_EXPONENT) * gasFactor;
    return primarySealLeakage * numberOfSeals;
  }

  /**
   * Get the leakage of the selected seal type relative to a tandem dry gas seal.
   *
   * @return leakage ratio, zero for an oil film seal
   */
  private double getSealTypeFactor() {
    switch (sealType) {
    case DRY_GAS_SINGLE:
      return 1.5;
    case DRY_GAS_DOUBLE:
      return 0.75;
    case LABYRINTH:
      return 10.0;
    case OIL_FILM:
      return 0.0;
    case DRY_GAS_TANDEM:
    default:
      return 1.0;
    }
  }

  /**
   * Calculate secondary seal leakage for tandem arrangements.
   *
   * <p>
   * Secondary seal operates at lower pressure differential (typically to flare/vent).
   * </p>
   *
   * @return secondary seal leakage in Nm³/hr (total)
   */
  public double calculateSecondarySealLeakage() {
    if (sealType == SealType.DRY_GAS_TANDEM || sealType == SealType.DRY_GAS_DOUBLE) {
      // Secondary seal leakage is typically 10-30% of primary. Update the primary value first.
      calculatePrimarySealLeakage();
      secondarySealLeakage = primarySealLeakage * 0.2;
    } else {
      secondarySealLeakage = 0.0;
    }
    return secondarySealLeakage * numberOfSeals;
  }

  /**
   * Calculate required buffer gas flow rate.
   *
   * <p>
   * Buffer gas is injected between primary and secondary seals to prevent process gas contamination of the secondary
   * seal and bearing area.
   * </p>
   *
   * @return buffer gas flow rate in Nm³/hr (total)
   */
  public double calculateBufferGasFlow() {
    if (sealType == SealType.DRY_GAS_TANDEM || sealType == SealType.DRY_GAS_DOUBLE) {
      // Buffer gas flow typically 2-5 Nm³/hr per seal
      // Higher for larger shafts and higher pressures
      bufferGasFlow = 2.0 + 0.02 * shaftDiameter;
      bufferGasFlow = Math.max(2.0, Math.min(10.0, bufferGasFlow));
    } else {
      bufferGasFlow = 0.0;
    }
    return bufferGasFlow * numberOfSeals;
  }

  /**
   * Calculate separation gas (nitrogen) flow rate.
   *
   * <p>
   * Separation gas prevents bearing oil mist from entering the seal area.
   * </p>
   *
   * @return separation gas flow rate in Nm³/hr (total)
   */
  public double calculateSeparationGasFlow() {
    // Separation gas flow typically 1-3 Nm³/hr per seal
    separationGasFlow = 1.5 + 0.01 * shaftDiameter;
    separationGasFlow = Math.max(1.0, Math.min(5.0, separationGasFlow));
    return separationGasFlow * numberOfSeals;
  }

  /**
   * Get seal gas supply pressure requirement.
   *
   * <p>
   * The seal gas must flow from the seal through the inner labyrinth into the machine, so its pressure must be above
   * the pressure at the seal.
   * </p>
   *
   * @return required seal gas supply pressure in bara, 2 bar above the pressure at the seal
   */
  public double getRequiredSealGasSupplyPressure() {
    return getSealCavityPressure() + 2.0;
  }

  /**
   * Get the pressure difference that drives the primary seal leakage: pressure at the seal minus vent pressure.
   *
   * @return differential pressure across primary seal [bar]
   */
  public double getSealDifferentialPressure() {
    return getSealCavityPressure() - getPrimaryVentPressure();
  }

  /**
   * Get total seal gas consumption (all flows combined).
   *
   * @return total seal gas consumption in Nm³/hr
   */
  public double getTotalSealGasConsumption() {
    double primary = calculatePrimarySealLeakage();
    double secondary = calculateSecondarySealLeakage();
    double buffer = calculateBufferGasFlow();
    return primary + secondary + buffer;
  }

  // ============================================================================
  // Bearing Loss Calculations
  // ============================================================================

  /**
   * Calculate radial bearing power loss.
   *
   * <p>
   * See {@link #calculateSingleRadialBearingLoss()} for the formula.
   * </p>
   *
   * @return radial bearing power loss in kW (total for all radial bearings)
   */
  public double calculateRadialBearingLoss() {
    radialBearingLoss = calculateSingleRadialBearingLoss();
    return radialBearingLoss * numberOfRadialBearings;
  }

  /**
   * Calculate the loss of one radial bearing with Petroff's formula.
   *
   * <p>
   * The oil between shaft and pad is sheared from standstill to the surface speed U over the clearance c. The shear
   * stress is μ U / c. Stress times covered area times speed gives the loss: P = coverage · μ · U² · π · D · L / c. The
   * loss is therefore proportional to speed squared, and to diameter cubed for a constant shape. The formula assumes a
   * centred shaft and a laminar film. Turbulence and high load give a higher loss.
   * </p>
   *
   * @return power loss of one radial bearing in kW
   */
  private double calculateSingleRadialBearingLoss() {
    double diameter = shaftDiameter / 1000.0;
    double length = getBearingLength() / 1000.0;
    double clearance = getBearingRadialClearance() / 1000.0;
    double viscosity = getLubeOilViscosity() / 1000.0;
    double surfaceSpeed = getShaftSurfaceSpeed();
    double shearStress = viscosity * surfaceSpeed / clearance;
    double fullCircleLoss = shearStress * Math.PI * diameter * length * surfaceSpeed / 1000.0;
    return getBearingTypeFactor() * fullCircleLoss;
  }

  /**
   * Get the loss of the selected bearing type relative to an oil film around the full circumference.
   *
   * @return loss factor; for bearings without oil a rough fraction of the tilting pad loss
   */
  private double getBearingTypeFactor() {
    switch (bearingType) {
    case PLAIN_SLEEVE:
      return 1.0;
    case MAGNETIC_ACTIVE:
      return TILTING_PAD_COVERAGE / 8.0;
    case GAS_FOIL:
      return TILTING_PAD_COVERAGE / 4.0;
    case TILTING_PAD:
    default:
      return TILTING_PAD_COVERAGE;
    }
  }

  /**
   * Get the surface speed of the shaft in the radial bearings.
   *
   * @return surface speed in m/s
   */
  private double getShaftSurfaceSpeed() {
    return Math.PI * shaftDiameter / 1000.0 * shaftSpeed / 60.0;
  }

  /**
   * Calculate thrust bearing power loss, taken as 1.75 times the loss of one radial bearing.
   *
   * @return thrust bearing power loss in kW
   */
  public double calculateThrustBearingLoss() {
    thrustBearingLoss = THRUST_TO_RADIAL_LOSS_RATIO * calculateSingleRadialBearingLoss();
    return thrustBearingLoss * numberOfThrustBearings;
  }

  /**
   * Calculate total bearing power loss.
   *
   * @return total bearing mechanical loss in kW
   */
  public double getTotalBearingLoss() {
    return calculateRadialBearingLoss() + calculateThrustBearingLoss();
  }

  /**
   * Calculate lube oil flow rate requirement.
   *
   * <p>
   * The oil removes the whole bearing loss with the given temperature rise: flow = loss / (density · heat capacity ·
   * temperature rise).
   * </p>
   *
   * @return lube oil flow rate in L/min, zero for bearings without oil, or NaN if the outlet temperature is not above
   * the inlet temperature
   */
  public double calculateLubeOilFlowRate() {
    double temperatureRise = lubeOilOutletTemp - lubeOilInletTemp;
    if (!usesLubeOil()) {
      lubeOilFlowRate = 0.0;
    } else if (temperatureRise > 0.0) {
      double volumeFlow = getTotalBearingLoss() / (OIL_DENSITY * OIL_HEAT_CAPACITY * temperatureRise); // m³/s
      lubeOilFlowRate = volumeFlow * 60.0 * 1000.0;
    } else {
      lubeOilFlowRate = Double.NaN;
    }
    return lubeOilFlowRate;
  }

  /**
   * Tell if the selected bearing type is lubricated with oil.
   *
   * @return true for tilting pad and plain sleeve bearings
   */
  private boolean usesLubeOil() {
    return bearingType != BearingType.MAGNETIC_ACTIVE && bearingType != BearingType.GAS_FOIL;
  }

  /**
   * Calculate lube oil cooler heat duty.
   *
   * @return heat duty in kW, zero for bearings without oil
   */
  public double calculateLubeOilCoolerDuty() {
    if (!usesLubeOil()) {
      return 0.0;
    }
    // All bearing losses must be removed by the lube oil cooler
    // Plus some margin for oil pump losses
    return getTotalBearingLoss() * 1.1;
  }

  // ============================================================================
  // Total Mechanical Losses
  // ============================================================================

  /**
   * Calculate total mechanical power loss (bearings + seals).
   *
   * <p>
   * This represents the additional power required beyond the gas compression power to account for mechanical friction.
   * </p>
   *
   * @return total mechanical loss in kW
   */
  public double getTotalMechanicalLoss() {
    double bearingLoss = getTotalBearingLoss();

    // Seal friction is typically small for DGS (non-contact)
    double sealFriction = 0.0;
    if (sealType == SealType.OIL_FILM) {
      // Oil seals have significant friction
      sealFriction = 0.0001 * shaftDiameter * shaftDiameter * Math.pow(shaftSpeed / 1000.0, 1.5) / 1000.0
          * numberOfSeals;
    }

    return bearingLoss + sealFriction;
  }

  /**
   * Calculate mechanical efficiency.
   *
   * <p>
   * Mechanical efficiency = 1 - (mechanical losses / shaft power). The value is not limited to a typical range. A small
   * machine with a large shaft can get a low value, and this is written to the log.
   * </p>
   *
   * @param shaftPowerKW shaft power in kW
   * @return mechanical efficiency (0-1); 0.98 without shaft power, and zero if the losses are above the shaft power
   */
  public double getMechanicalEfficiency(double shaftPowerKW) {
    if (shaftPowerKW <= 0) {
      return 0.98; // Default for idle
    }
    double mechanicalLoss = getTotalMechanicalLoss();
    double efficiency = 1.0 - mechanicalLoss / shaftPowerKW;
    if (efficiency < 0.90) {
      logger.warn("Mechanical loss {} kW is more than 10 % of the shaft power {} kW. Check shaft diameter and speed.",
          mechanicalLoss, shaftPowerKW);
    }
    return Math.max(0.0, efficiency);
  }

  /**
   * Get warnings about inputs outside the range where the estimates are reasonable.
   *
   * @return warnings, empty if there are none
   */
  public List<String> getWarnings() {
    List<String> warnings = new ArrayList<String>();
    addBearingWarnings(warnings);
    addSealWarnings(warnings);
    return warnings;
  }

  /**
   * Add warnings for the oil film bearings.
   *
   * <p>
   * The film becomes unstable (Taylor vortices) when the Reynolds number ρ U c / μ is above 41.2 · sqrt(R / c). The
   * real loss then rises faster than in the laminar formula.
   * </p>
   *
   * @param warnings list to add to
   */
  private void addBearingWarnings(List<String> warnings) {
    if (!isPositive(shaftDiameter) || !Double.isFinite(shaftSpeed) || shaftSpeed < 0.0) {
      warnings.add("Shaft diameter must be positive and speed not negative; the bearing loss is not valid.");
      return;
    }
    if (!usesLubeOil()) {
      return;
    }
    double surfaceSpeed = getShaftSurfaceSpeed();
    if (surfaceSpeed > MAX_SURFACE_SPEED) {
      warnings.add(String.format("Shaft surface speed %.0f m/s is above the normal limit of about %.0f m/s.",
          surfaceSpeed, MAX_SURFACE_SPEED));
    }
    double clearance = getBearingRadialClearance() / 1000.0;
    double reynolds = OIL_DENSITY * surfaceSpeed * clearance / (getLubeOilViscosity() / 1000.0);
    double laminarLimit = 41.2 * Math.sqrt(shaftDiameter / 2000.0 / clearance);
    if (reynolds > laminarLimit) {
      warnings.add("The bearing oil film is not laminar; the real bearing loss is higher than calculated.");
    }
    if (lubeOilOutletTemp <= lubeOilInletTemp) {
      warnings.add("Lube oil outlet temperature must be above inlet temperature; the oil flow is not calculated.");
    }
  }

  /**
   * Add warnings for the shaft seals.
   *
   * @param warnings list to add to
   */
  private void addSealWarnings(List<String> warnings) {
    double differentialPressure = getSealDifferentialPressure();
    if (differentialPressure <= 0.0) {
      warnings.add("Pressure at the seal is not above the vent pressure; the primary seal leakage is set to zero.");
    } else if (differentialPressure > MAX_SEAL_DIFFERENTIAL) {
      warnings.add(String.format(
          "Seal pressure difference %.0f bar is far above the data behind the leakage estimate (14 to 41 bar).",
          differentialPressure));
    }
    if (sealGasSupplyPressure > 0.0 && sealGasSupplyPressure <= getSealCavityPressure()) {
      warnings.add("Seal gas supply pressure is not above the pressure at the seal; process gas can reach the seal.");
    }
    if (!isPositive(gasCompressibilityZ)) {
      warnings.add("Gas compressibility factor is not positive; 1.0 is used for the seal leakage.");
    }
  }

  /** Write the warnings to the log if they have changed since the last call. */
  void logNewWarnings() {
    String warnings = String.join(" ", getWarnings());
    if (!warnings.isEmpty() && !warnings.equals(lastLoggedWarnings)) {
      logger.warn("Compressor mechanical losses: {}", warnings);
    }
    lastLoggedWarnings = warnings;
  }

  /**
   * Check that a value is finite and above zero.
   *
   * @param value value to check
   * @return true if the value is finite and positive
   */
  private static boolean isPositive(double value) {
    return Double.isFinite(value) && value > 0.0;
  }

  /**
   * Check a value given by the user.
   *
   * @param value value to check
   * @param name name used in the error message
   * @return the value
   * @throws IllegalArgumentException if the value is not finite and positive
   */
  private static double requirePositive(double value, String name) {
    if (!isPositive(value)) {
      throw new IllegalArgumentException(name + " must be finite and positive, but was " + value);
    }
    return value;
  }

  // ============================================================================
  // Update from Compressor
  // ============================================================================

  /**
   * Update operating conditions from compressor.
   *
   * @param suctionPressure suction pressure [bara]
   * @param dischargePressure discharge pressure [bara]
   * @param shaftSpeed shaft speed [rpm]
   * @param gasMW gas molecular weight [kg/kmol]
   * @param gasZ gas compressibility factor
   */
  public void setOperatingConditions(double suctionPressure, double dischargePressure, double shaftSpeed, double gasMW,
      double gasZ) {
    this.suctionPressure = suctionPressure;
    this.dischargePressure = dischargePressure;
    this.shaftSpeed = shaftSpeed;
    this.gasMolecularWeight = gasMW;
    this.gasCompressibilityZ = gasZ;
  }

  // ============================================================================
  // Getters and Setters
  // ============================================================================

  /**
   * Get the seal type.
   *
   * @return seal type
   */
  public SealType getSealType() {
    return sealType;
  }

  /**
   * Set the seal type.
   *
   * @param sealType seal type
   */
  public void setSealType(SealType sealType) {
    this.sealType = sealType;
  }

  /**
   * Get the bearing type.
   *
   * @return bearing type
   */
  public BearingType getBearingType() {
    return bearingType;
  }

  /**
   * Set the bearing type.
   *
   * @param bearingType bearing type
   */
  public void setBearingType(BearingType bearingType) {
    this.bearingType = bearingType;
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
   * Set shaft diameter.
   *
   * @param shaftDiameter shaft diameter in mm
   */
  public void setShaftDiameter(double shaftDiameter) {
    this.shaftDiameter = shaftDiameter;
  }

  /**
   * Get number of seals.
   *
   * @return number of seal assemblies
   */
  public int getNumberOfSeals() {
    return numberOfSeals;
  }

  /**
   * Set number of seals.
   *
   * @param numberOfSeals number of seal assemblies
   */
  public void setNumberOfSeals(int numberOfSeals) {
    this.numberOfSeals = numberOfSeals;
  }

  /**
   * Get number of radial bearings.
   *
   * @return number of radial bearings
   */
  public int getNumberOfRadialBearings() {
    return numberOfRadialBearings;
  }

  /**
   * Set number of radial bearings.
   *
   * @param numberOfRadialBearings number of radial bearings
   */
  public void setNumberOfRadialBearings(int numberOfRadialBearings) {
    this.numberOfRadialBearings = numberOfRadialBearings;
  }

  /**
   * Get seal gas supply pressure.
   *
   * @return seal gas supply pressure in bara
   */
  public double getSealGasSupplyPressure() {
    return sealGasSupplyPressure;
  }

  /**
   * Set seal gas supply pressure.
   *
   * @param pressure seal gas supply pressure in bara
   */
  public void setSealGasSupplyPressure(double pressure) {
    this.sealGasSupplyPressure = pressure;
  }

  /**
   * Get seal gas supply temperature.
   *
   * @return temperature in °C
   */
  public double getSealGasSupplyTemperature() {
    return sealGasSupplyTemperature;
  }

  /**
   * Set seal gas supply temperature.
   *
   * @param temperature temperature in °C
   */
  public void setSealGasSupplyTemperature(double temperature) {
    this.sealGasSupplyTemperature = temperature;
  }

  /**
   * Get lube oil inlet temperature.
   *
   * @return temperature in °C
   */
  public double getLubeOilInletTemp() {
    return lubeOilInletTemp;
  }

  /**
   * Set lube oil inlet temperature.
   *
   * @param temperature temperature in °C
   */
  public void setLubeOilInletTemp(double temperature) {
    this.lubeOilInletTemp = temperature;
  }

  /**
   * Get lube oil outlet temperature.
   *
   * @return temperature in °C
   */
  public double getLubeOilOutletTemp() {
    return lubeOilOutletTemp;
  }

  /**
   * Set lube oil outlet temperature.
   *
   * @param temperature temperature in °C
   */
  public void setLubeOilOutletTemp(double temperature) {
    this.lubeOilOutletTemp = temperature;
  }

  /**
   * Get the pressure at the seal.
   *
   * @return the pressure at the seal in bara
   */
  public double getSealCavityPressure() {
    return sealCavityPressure > 0.0 ? sealCavityPressure : suctionPressure;
  }

  /**
   * Set the pressure at the seal.
   *
   * @param value the pressure at the seal in bara
   * @throws IllegalArgumentException if the value is not finite and positive
   */
  public void setSealCavityPressure(double value) {
    this.sealCavityPressure = requirePositive(value, "Pressure at the seal");
  }

  /**
   * Get the vent pressure behind the primary seal.
   *
   * @return the vent pressure behind the primary seal in bara
   */
  public double getPrimaryVentPressure() {
    return primaryVentPressure > 0.0 ? primaryVentPressure : DEFAULT_VENT_PRESSURE;
  }

  /**
   * Set the vent pressure behind the primary seal.
   *
   * @param value the vent pressure behind the primary seal in bara
   * @throws IllegalArgumentException if the value is not finite and positive
   */
  public void setPrimaryVentPressure(double value) {
    this.primaryVentPressure = requirePositive(value, "Vent pressure behind the primary seal");
  }

  /**
   * Get the seal gas viscosity.
   *
   * @return the seal gas viscosity in cP
   */
  public double getSealGasViscosity() {
    return sealGasViscosity > 0.0 ? sealGasViscosity : DEFAULT_GAS_VISCOSITY_CP;
  }

  /**
   * Set the seal gas viscosity.
   *
   * @param value the seal gas viscosity in cP
   * @throws IllegalArgumentException if the value is not finite and positive
   */
  public void setSealGasViscosity(double value) {
    this.sealGasViscosity = requirePositive(value, "Seal gas viscosity");
  }

  /**
   * Get the lube oil viscosity in the bearing film.
   *
   * @return the lube oil viscosity in the bearing film in cP
   */
  public double getLubeOilViscosity() {
    return lubeOilViscosity > 0.0 ? lubeOilViscosity : DEFAULT_OIL_VISCOSITY_CP;
  }

  /**
   * Set the lube oil viscosity in the bearing film.
   *
   * @param value the lube oil viscosity in the bearing film in cP
   * @throws IllegalArgumentException if the value is not finite and positive
   */
  public void setLubeOilViscosity(double value) {
    this.lubeOilViscosity = requirePositive(value, "Lube oil viscosity in the bearing film");
  }

  /**
   * Get the length of a radial bearing.
   *
   * @return the length of a radial bearing in mm
   */
  public double getBearingLength() {
    return bearingLength > 0.0 ? bearingLength : DEFAULT_LENGTH_TO_DIAMETER * shaftDiameter;
  }

  /**
   * Set the length of a radial bearing.
   *
   * @param value the length of a radial bearing in mm
   * @throws IllegalArgumentException if the value is not finite and positive
   */
  public void setBearingLength(double value) {
    this.bearingLength = requirePositive(value, "Length of a radial bearing");
  }

  /**
   * Get the clearance of a radial bearing, measured on the radius.
   *
   * @return the clearance of a radial bearing, measured on the radius, in mm
   */
  public double getBearingRadialClearance() {
    return bearingRadialClearance > 0.0 ? bearingRadialClearance : DEFAULT_CLEARANCE_TO_DIAMETER * shaftDiameter;
  }

  /**
   * Set the clearance of a radial bearing, measured on the radius.
   *
   * @param value the clearance of a radial bearing, measured on the radius, in mm
   * @throws IllegalArgumentException if the value is not finite and positive
   */
  public void setBearingRadialClearance(double value) {
    this.bearingRadialClearance = requirePositive(value, "Clearance of a radial bearing");
  }

  /**
   * Print summary of mechanical losses and seal gas consumption.
   */
  public void printSummary() {
    logger.info("=== Compressor Mechanical Losses Summary ===");
    logger.info("Seal Type: " + sealType);
    logger.info("Bearing Type: " + bearingType);
    logger.info("Shaft Diameter: " + shaftDiameter + " mm");
    logger.info("Shaft Speed: " + shaftSpeed + " rpm");
    logger.info("");
    logger.info("--- Seal Gas Consumption ---");
    logger.info("Primary Seal Leakage: " + String.format("%.2f", calculatePrimarySealLeakage()) + " Nm³/hr");
    logger.info("Secondary Seal Leakage: " + String.format("%.2f", calculateSecondarySealLeakage()) + " Nm³/hr");
    logger.info("Buffer Gas Flow: " + String.format("%.2f", calculateBufferGasFlow()) + " Nm³/hr");
    logger.info("Separation Gas Flow: " + String.format("%.2f", calculateSeparationGasFlow()) + " Nm³/hr");
    logger.info("Total Seal Gas: " + String.format("%.2f", getTotalSealGasConsumption()) + " Nm³/hr");
    logger.info("");
    logger.info("--- Bearing Losses ---");
    logger.info("Radial Bearing Loss: " + String.format("%.2f", calculateRadialBearingLoss()) + " kW");
    logger.info("Thrust Bearing Loss: " + String.format("%.2f", calculateThrustBearingLoss()) + " kW");
    logger.info("Total Bearing Loss: " + String.format("%.2f", getTotalBearingLoss()) + " kW");
    logger.info("");
    logger.info("--- Lube Oil System ---");
    logger.info("Lube Oil Flow: " + String.format("%.1f", calculateLubeOilFlowRate()) + " L/min");
    logger.info("Lube Oil Cooler Duty: " + String.format("%.2f", calculateLubeOilCoolerDuty()) + " kW");
    logger.info("");
    logger.info("Total Mechanical Loss: " + String.format("%.2f", getTotalMechanicalLoss()) + " kW");
    for (String warning : getWarnings()) {
      logger.warn(warning);
    }
  }
}
