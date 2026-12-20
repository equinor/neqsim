package neqsim.process.mechanicaldesign.reactor;

import neqsim.thermo.system.SystemInterface;
import neqsim.process.costestimation.reactor.ReactorCostEstimate;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.process.equipment.reactor.AmmoniaSynthesisReactor;
import neqsim.process.equipment.reactor.GibbsReactor;
import neqsim.process.equipment.reactor.GibbsReactorCO2;
import neqsim.process.equipment.reactor.SulfurOxidationReactor;
import neqsim.process.equipment.reactor.StirredTankReactor;
import neqsim.process.equipment.reactor.WaterGasShiftReactor;
import neqsim.process.equipment.reactor.sulfurrecovery.ClausCatalyticConverter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.MechanicalDesign;

/**
 * Mechanical design for reactor vessels per ASME VIII Div 1.
 *
 * <p>
 * Covers pressure vessel sizing for fixed-bed, CSTR, and packed-bed reactor vessels. Includes catalyst loading
 * calculation, bed pressure drop estimation (Ergun equation), internal distribution plate design, and weight/cost
 * estimation. Applicable to reactors modeled with {@link GibbsReactor} or similar equipment classes.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public class ReactorMechanicalDesign extends MechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  // ============================================================================
  // Design Parameters
  // ============================================================================

  /** Reactor type: "FIXED_BED", "CSTR", "PACKED_BED", "FLUIDIZED_BED". */
  private String reactorType = "FIXED_BED";

  /** Vessel inner diameter in meters (computed). */
  private double vesselDiameter = 0.0;

  /** Vessel tan-tan length in meters (computed). */
  private double vesselLength = 0.0;

  /** Shell wall thickness in mm (computed). */
  private double shellThickness = 0.0;

  /** Head wall thickness in mm (computed). */
  private double headThickness = 0.0;

  /** Design pressure in bara. */
  private double designPressureBara = 0.0;

  /** Design temperature in Celsius. */
  private double designTemperatureC = 0.0;

  /** Design pressure margin factor. */
  private double designPressureMargin = 1.10;

  /** Design temperature margin above max operating in Celsius. */
  private double designTemperatureMarginC = 25.0;

  /** Catalyst volume in m3. */
  private double catalystVolume = 0.0;

  /** Catalyst mass in kg. */
  private double catalystMass = 0.0;

  /** Catalyst bulk density in kg/m3 (default alumina-based). */
  private double catalystBulkDensity = 800.0;

  /** Catalyst particle diameter in mm. */
  private double catalystParticleDiameter = 3.0;

  /** Catalyst bed void fraction. */
  private double bedVoidFraction = 0.40;

  /** Bed pressure drop in bar (computed, Ergun equation). */
  private double bedPressureDrop = 0.0;

  /** Standard feed space velocity in Sm3/h per m3 of packed bed when explicitly selected. */
  private double standardGasHourlySpaceVelocity;

  /** Specified inlet space time for homogeneous reaction models, in seconds. */
  private double inletSpaceTimeSeconds;

  /** Selected vessel material stress at the applicable design temperature. */
  private boolean specifiedAllowableStress;

  /** Optional operating liquid volume fraction for residence-time based stirred tank sizing. */
  private double workingFillFraction = 1.0;

  /** Minimum L/D ratio for vessel. */
  private double minLDRatio = 2.0;

  /** Maximum L/D ratio for vessel. */
  private double maxLDRatio = 8.0;

  /** Gas hourly space velocity in 1/hr. */
  private double ghsv = 5000.0;

  /** Liquid hourly space velocity in 1/hr (for liquid-phase reactors). */
  private double lhsv = 1.0;

  /** Vessel empty weight in kg (computed). */
  private double emptyVesselWeight = 0.0;

  /** Total equipped weight in kg (computed). */
  private double totalEquippedWeight = 0.0;

  /** Allowable stress for vessel material in MPa. */
  private double allowableStressMPa = 137.9; // SA-516-70

  /** Number of catalyst beds. */
  private int numberOfBeds = 1;

  /** Distribution plate thickness in mm. */
  private double distributionPlateThickness = 12.0;

  /**
   * Constructor for ReactorMechanicalDesign.
   *
   * @param equipment the reactor equipment
   */
  public ReactorMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
    costEstimate = new ReactorCostEstimate(this);
    setVolumeTotal(0.0);
    if (equipment instanceof StirredTankReactor || isHomogeneous() || needsCatalystBasis()) {
      setMaxOperationPressure(0.0);
      setMaxOperationTemperature(0.0);
    }
    if (equipment instanceof StirredTankReactor || isHomogeneous()) {
      reactorType = "CSTR";
      numberOfBeds = 0;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    clearVesselResult();
    super.calcDesign();
    try {
      calculateVessel();
    } catch (RuntimeException failed) {
      clearVesselResult();
      throw failed;
    }
  }

  /** Calculates the vessel geometry, wall and inventories at the governing process conditions. */
  private void calculateVessel() {

    ProcessEquipmentInterface reactor = getProcessEquipment();

    StreamInterface inletStream = null;
    if (reactor instanceof TwoPortInterface) {
      inletStream = ((TwoPortInterface) reactor).getInletStream();
    }
    if (inletStream == null || inletStream.getThermoSystem() == null) {
      if (reactor instanceof StirredTankReactor || isHomogeneous() || needsCatalystBasis()) {
        throw new IllegalStateException("Vessel sizing requires an inlet stream");
      }
      return;
    }

    double operatingPressure = Math.max(inletStream.getPressure("bara"), getMaxOperationPressure());
    double operatingTemperatureC = Math.max(inletStream.getTemperature("C"),
        getMaxOperationTemperature() > 0 ? getMaxOperationTemperature() - 273.15 : 0);
    StreamInterface outlet = ((TwoPortInterface) reactor).getOutletStream();
    if (reactor.getCalculationIdentifier() != null && outlet != null) {
      operatingTemperatureC = Math.max(operatingTemperatureC, outlet.getTemperature("C"));
      operatingPressure = Math.max(operatingPressure, outlet.getPressure("bara"));
    }
    if (reactor instanceof StirredTankReactor) {
      StirredTankReactor tank = (StirredTankReactor) reactor;
      if (Double.isFinite(tank.getReactorTemperature())) {
        operatingTemperatureC = Math.max(operatingTemperatureC, tank.getReactorTemperature() - 273.15);
      }
      if (Double.isFinite(tank.getReactorPressure())) {
        operatingPressure = Math.max(operatingPressure, tank.getReactorPressure());
      }
    }
    SystemInterface feed = inletStream.getThermoSystem();
    feed.initPhysicalProperties("density");
    double feedFlowM3s = inletStream.getFlowRate("m3/hr") / 3600.0;
    double gasDensity = feed.getDensity("kg/m3");
    double gasViscosity = 1.5e-5; // legacy screening basis for the original Gibbs reactor
    if (standardGasHourlySpaceVelocity > 0.0) {
      feed.initPhysicalProperties("viscosity");
      gasViscosity = feed.getViscosity("kg/msec");
    }

    // === Design Conditions ===
    designPressureBara = operatingPressure * designPressureMargin;
    designTemperatureC = operatingTemperatureC + designTemperatureMarginC;

    double totalVolume = requiredVesselVolume(reactor, inletStream, feedFlowM3s);
    boolean stirredTank = reactor instanceof StirredTankReactor;
    double targetLD = stirredTank ? 2.0 : 4.0;
    catalystMass = catalystVolume * catalystBulkDensity;
    vesselDiameter = Math.cbrt(4.0 * totalVolume / (Math.PI * targetLD));
    if (!stirredTank && !isHomogeneous() && standardGasHourlySpaceVelocity <= 0.0) {
      vesselDiameter = Math.max(vesselDiameter, 0.5);
    }
    vesselLength = targetLD * vesselDiameter;
    setVolumeTotal(Math.PI * vesselDiameter * vesselDiameter * vesselLength / 4.0);

    // Check L/D limits
    double ldRatio = vesselLength / vesselDiameter;
    if (ldRatio < minLDRatio) {
      vesselLength = vesselDiameter * minLDRatio;
    } else if (ldRatio > maxLDRatio) {
      vesselDiameter = vesselLength / maxLDRatio;
    }

    // === Bed Pressure Drop (Ergun Equation) ===
    // dP/dL = (150 * mu * (1-eps)^2 * v) / (dp^2 * eps^3)
    // + (1.75 * rho * (1-eps) * v^2) / (dp * eps^3)
    double bedLength = catalystVolume / (Math.PI * vesselDiameter * vesselDiameter / 4.0);
    double velocity = feedFlowM3s / (Math.PI * vesselDiameter * vesselDiameter / 4.0);
    double dp = catalystParticleDiameter / 1000.0; // mm to m
    double eps = bedVoidFraction;

    double viscousTerm = 150.0 * gasViscosity * Math.pow(1.0 - eps, 2) * velocity / (dp * dp * Math.pow(eps, 3));
    double inertialTerm = 1.75 * gasDensity * (1.0 - eps) * velocity * velocity / (dp * Math.pow(eps, 3));
    double dPdL = viscousTerm + inertialTerm; // Pa/m
    bedPressureDrop = catalystVolume > 0.0 ? dPdL * bedLength / 1.0e5 : 0.0; // bar

    // === Shell Wall Thickness (ASME VIII Div 1) ===
    double pMPa = Math.max(0.0, designPressureBara - 1.01325) * 0.1;
    double rM = vesselDiameter / 2.0;
    double sMPa = allowableStressMPa;
    double e = getJointEfficiency();
    double caMm = getCorrosionAllowance();

    if (sMPa * e - 0.6 * pMPa <= 0.0) {
      throw new IllegalStateException("Design pressure exceeds the vessel equation range for the selected material");
    }
    shellThickness = (pMPa * rM * 1000.0) / (sMPa * e - 0.6 * pMPa) + caMm;
    shellThickness = Math.max(shellThickness, 6.0);

    // Head (2:1 ellipsoidal)
    double dM = vesselDiameter;
    headThickness = (pMPa * dM * 1000.0) / (2.0 * sMPa * e - 0.2 * pMPa) + caMm;
    headThickness = Math.max(headThickness, shellThickness);

    // === Weight Estimation ===
    double steelDensity = 7850.0;
    double shellArea = Math.PI * vesselDiameter * vesselLength;
    // Curved area of two 2:1 ellipsoidal heads, i.e. one oblate spheroid.
    double eccentricity = Math.sqrt(0.75);
    double headArea = 2.0 * Math.PI * rM * rM
        * (1.0 + 0.125 / eccentricity * Math.log((1.0 + eccentricity) / (1.0 - eccentricity)));
    emptyVesselWeight = (shellArea * shellThickness + headArea * headThickness) / 1000.0 * steelDensity;

    // Internals: distribution plates, support grids
    double internalsWeight = numberOfBeds * Math.PI * vesselDiameter * vesselDiameter / 4.0
        * (distributionPlateThickness / 1000.0) * steelDensity * 2.0; // top + bottom per bed
    double nozzleWeight = emptyVesselWeight * 0.10;

    totalEquippedWeight = emptyVesselWeight + catalystMass + internalsWeight + nozzleWeight;

    // === Set base class fields ===
    innerDiameter = vesselDiameter;
    outerDiameter = vesselDiameter + 2.0 * shellThickness / 1000.0;
    wallThickness = shellThickness;
    tantanLength = vesselLength;
    setWeightTotal(totalEquippedWeight);
    weigthInternals = internalsWeight + catalystMass;
    weightVessel = emptyVesselWeight;
    weightNozzle = nozzleWeight;
  }

  /**
   * Clears the previous dimensional result before a new sizing attempt.
   */
  private void clearVesselResult() {
    designPressureBara = 0.0;
    designTemperatureC = 0.0;
    vesselDiameter = 0.0;
    vesselLength = 0.0;
    innerDiameter = 0.0;
    outerDiameter = 0.0;
    tantanLength = 0.0;
    wallThickness = 0.0;
    shellThickness = 0.0;
    headThickness = 0.0;
    catalystMass = 0.0;
    catalystVolume = 0.0;
    bedPressureDrop = 0.0;
    emptyVesselWeight = 0.0;
    totalEquippedWeight = 0.0;
    weightVessel = 0.0;
    weightNozzle = 0.0;
    weigthInternals = 0.0;
    setWeightTotal(0.0);
    setVolumeTotal(0.0);
  }

  /**
   * Resolves explicit process geometry or a project space-time/space-velocity criterion.
   *
   * @param reactor modeled reactor
   * @param inletStream reaction feed
   * @param feedFlowM3s actual bulk feed flow in m3/s
   * @return required cylindrical volume in cubic metres
   */
  private double requiredVesselVolume(ProcessEquipmentInterface reactor, StreamInterface inletStream,
      double feedFlowM3s) {
    boolean stirredTank = reactor instanceof StirredTankReactor;
    double totalVolume;
    if (stirredTank) {
      StirredTankReactor tank = (StirredTankReactor) reactor;
      if (tank.hasSpecifiedVesselVolume()) {
        totalVolume = tank.getVesselVolume();
      } else if (tank.hasSpecifiedResidenceTime()) {
        totalVolume = feedFlowM3s * 3600.0 * tank.getResidenceTime() / workingFillFraction;
      } else {
        throw new IllegalStateException("Specify vessel volume or inlet residence time for stirred tank sizing");
      }
      requirePositive(totalVolume, "specified or residence-time vessel volume");
      catalystVolume = 0.0;
    } else if (isHomogeneous()) {
      if (inletSpaceTimeSeconds <= 0.0 || !specifiedAllowableStress) {
        throw new IllegalStateException("Specify inlet space time and allowable stress for homogeneous reactor sizing");
      }
      totalVolume = feedFlowM3s * inletSpaceTimeSeconds / workingFillFraction;
      requirePositive(totalVolume, "residence-time vessel volume");
      catalystVolume = 0.0;
    } else {
      if (needsCatalystBasis() && (standardGasHourlySpaceVelocity <= 0.0 || !specifiedAllowableStress)) {
        throw new IllegalStateException(
            "Specify standard GHSV and allowable stress at design temperature for catalytic vessel sizing");
      }
      double feedFlowM3hr = feedFlowM3s * 3600.0;
      if (standardGasHourlySpaceVelocity > 0.0) {
        if (inletStream.getThermoSystem().getNumberOfPhases() != 1
            || !inletStream.getThermoSystem().hasPhaseType("gas")) {
          throw new IllegalStateException("Standard GHSV sizing requires a single gas-phase feed");
        }
        catalystVolume = inletStream.getFlowRate("Sm3/hr") / standardGasHourlySpaceVelocity;
        requirePositive(catalystVolume, "standard gas feed volume divided by GHSV");
      } else if ("CSTR".equals(reactorType)) {
        catalystVolume = feedFlowM3hr / Math.max(lhsv, 0.01);
      } else {
        catalystVolume = feedFlowM3hr / Math.max(ghsv, 1.0);
      }
      // Keep the existing minimum on the legacy actual-volume design basis.
      if (standardGasHourlySpaceVelocity <= 0.0) {
        catalystVolume = Math.max(catalystVolume, 0.01);
      }
      totalVolume = catalystVolume / 0.70;
    }
    return totalVolume;
  }

  /**
   * Selects the inlet-volume space time for a homogeneous reaction vessel.
   *
   * @param seconds residence-time criterion in seconds based on bulk inlet volume flow
   */
  public void setInletSpaceTimeSeconds(double seconds) {
    requirePositive(seconds, "inlet space time");
    inletSpaceTimeSeconds = seconds;
  }

  /**
   * Identifies homogeneous reaction vessels without a catalyst bed.
   *
   * @return true for homogeneous CO2 or sulfur reaction models
   */
  private boolean isHomogeneous() {
    return getProcessEquipment() instanceof GibbsReactorCO2 || getProcessEquipment() instanceof SulfurOxidationReactor;
  }

  /**
   * Checks whether this equipment uses the explicitly qualified catalyst-bed basis.
   *
   * @return true for fixed-bed models that require a project-supplied gas catalyst basis
   */
  private boolean needsCatalystBasis() {
    return getProcessEquipment() instanceof AmmoniaSynthesisReactor
        || getProcessEquipment() instanceof WaterGasShiftReactor;
  }

  /**
   * Selects a standard-condition gas feed basis for the catalyst bed.
   *
   * @param spaceVelocity standard cubic metres of inlet gas per hour per cubic metre of packed bed
   */
  public void setStandardGasHourlySpaceVelocity(double spaceVelocity) {
    requirePositive(spaceVelocity, "standard gas hourly space velocity");
    standardGasHourlySpaceVelocity = spaceVelocity;
  }

  /**
   * Sets the material allowable stress evaluated at the vessel design temperature.
   *
   * @param stressMPa allowable stress in MPa from the project's material/code basis
   */
  public void setAllowableStressMPa(double stressMPa) {
    requirePositive(stressMPa, "allowable stress");
    allowableStressMPa = stressMPa;
    specifiedAllowableStress = true;
  }

  /**
   * Sets the working volume fraction for vessels sized from inlet residence time.
   *
   * @param fraction working liquid volume divided by shell volume, greater than zero and at most one
   */
  public void setWorkingFillFraction(double fraction) {
    requirePositive(fraction, "working fill fraction");
    if (fraction > 1.0) {
      throw new IllegalArgumentException("Working fill fraction must not exceed one");
    }
    workingFillFraction = fraction;
  }

  /**
   * Checks a design basis quantity.
   *
   * @param value input value
   * @param name quantity to identify in a validation error
   */
  private static void requirePositive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be positive and finite");
    }
  }

  /**
   * Gets the reactor type.
   *
   * @return reactor type string
   */
  public String getReactorType() {
    return reactorType;
  }

  /**
   * Sets the reactor type.
   *
   * @param reactorType "FIXED_BED", "CSTR", "PACKED_BED", or "FLUIDIZED_BED"
   */
  public void setReactorType(String reactorType) {
    this.reactorType = reactorType;
  }

  /**
   * Gets the catalyst volume.
   *
   * @return volume in m3
   */
  public double getCatalystVolume() {
    return catalystVolume;
  }

  /**
   * Gets the catalyst mass.
   *
   * @return mass in kg
   */
  public double getCatalystMass() {
    return catalystMass;
  }

  /**
   * Gets the bed pressure drop.
   *
   * @return pressure drop in bar
   */
  public double getBedPressureDrop() {
    return bedPressureDrop;
  }

  /**
   * Sets the catalyst bulk density.
   *
   * @param density density in kg/m3
   */
  public void setCatalystBulkDensity(double density) {
    requirePositive(density, "catalyst bulk density");
    this.catalystBulkDensity = density;
  }

  /**
   * Sets the catalyst particle diameter.
   *
   * @param diameter diameter in mm
   */
  public void setCatalystParticleDiameter(double diameter) {
    requirePositive(diameter, "catalyst particle diameter");
    this.catalystParticleDiameter = diameter;
  }

  /**
   * Sets the bed void fraction.
   *
   * @param voidFraction void fraction (0-1, typical 0.35-0.45)
   */
  public void setBedVoidFraction(double voidFraction) {
    requirePositive(voidFraction, "bed void fraction");
    if (voidFraction >= 1.0) {
      throw new IllegalArgumentException("Bed void fraction must be less than one");
    }
    this.bedVoidFraction = voidFraction;
  }

  /**
   * Sets the gas hourly space velocity.
   *
   * @param ghsv GHSV in 1/hr
   */
  public void setGHSV(double ghsv) {
    this.ghsv = ghsv;
  }

  /**
   * Sets the liquid hourly space velocity.
   *
   * @param lhsv LHSV in 1/hr
   */
  public void setLHSV(double lhsv) {
    this.lhsv = lhsv;
  }

  /**
   * Sets the number of catalyst beds.
   *
   * @param beds number of beds
   */
  public void setNumberOfBeds(int beds) {
    this.numberOfBeds = beds;
  }

  /**
   * Gets the number of catalyst beds.
   *
   * @return number of beds
   */
  public int getNumberOfBeds() {
    return numberOfBeds;
  }

  /**
   * Gets the vessel diameter.
   *
   * @return diameter in meters
   */
  public double getVesselDiameter() {
    return vesselDiameter;
  }

  /**
   * Gets the vessel length.
   *
   * @return length in meters
   */
  public double getVesselLength() {
    return vesselLength;
  }

  /**
   * Gets the shell wall thickness.
   *
   * @return thickness in mm
   */
  public double getShellThickness() {
    return shellThickness;
  }

  /**
   * Gets the head thickness.
   *
   * @return thickness in mm
   */
  public double getHeadThickness() {
    return headThickness;
  }

  /**
   * Gets the empty vessel weight.
   *
   * @return weight in kg
   */
  public double getEmptyVesselWeight() {
    return emptyVesselWeight;
  }

  /**
   * Gets the total equipped weight.
   *
   * @return weight in kg
   */
  public double getTotalEquippedWeight() {
    return totalEquippedWeight;
  }

  /**
   * Gets the design pressure.
   *
   * @return design pressure in bara
   */
  public double getDesignPressureBara() {
    return designPressureBara;
  }

  /**
   * Gets the design temperature.
   *
   * @return design temperature in Celsius
   */
  public double getDesignTemperatureC() {
    return designTemperatureC;
  }
}
