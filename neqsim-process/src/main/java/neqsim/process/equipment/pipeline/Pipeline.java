/*
 * Pipeline.java
 *
 * Created on 14. mars 2001, 22:30
 */

package neqsim.process.equipment.pipeline;

import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.fluidmechanics.flowsystem.FlowSystemInterface;
import neqsim.fluidmechanics.geometrydefinitions.GeometryDefinitionInterface;
import neqsim.fluidmechanics.geometrydefinitions.pipe.PipeData;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.pipeline.PipeMechanicalDesignCalculator;
import neqsim.process.mechanicaldesign.pipeline.PipelineMechanicalDesign;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Base class for pipeline simulation models.
 *
 * <p>
 * This class provides the foundation for all pipeline models in NeqSim. It implements the {@link PipeLineInterface}
 * with default implementations that can be overridden by specialized subclasses.
 * </p>
 *
 * <h2>Subclasses</h2>
 * <ul>
 * <li>{@link AdiabaticPipe} - Single-phase adiabatic pipe</li>
 * <li>{@link AdiabaticTwoPhasePipe} - Two-phase adiabatic pipe</li>
 * <li>{@link PipeBeggsAndBrills} - Beggs and Brill multiphase correlation</li>
 * <li>{@link OnePhasePipeLine} - One-phase flow with compositional tracking</li>
 * <li>{@link TwoPhasePipeLine} - Two-phase flow model</li>
 * <li>{@link TwoFluidPipe} - Two-fluid transient model</li>
 * <li>{@link WaterHammerPipe} - Water hammer transient model</li>
 * <li>{@link TubingPerformance} - Wellbore vertical lift performance</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 2.0
 */
public class Pipeline extends TwoPortEquipment
    implements PipeLineInterface, neqsim.process.equipment.capacity.CapacityConstrainedEquipment {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Pipeline.class);

  // ============ File output ============
  protected String fileName = "c:/test5.nc";

  // ============ Flow system (for advanced models) ============
  protected FlowSystemInterface pipe;
  protected SystemInterface system;

  // ============ Common geometry parameters ============
  /** Total pipe length in meters. */
  protected double length = 1000.0;
  /** Pipe inner diameter in meters. */
  protected double diameter = 0.1;
  /** Pipe wall roughness in meters. */
  protected double roughness = 1e-5;
  /** Pipe wall thickness in meters. */
  protected double wallThickness = 0.01;
  /** Elevation change from inlet to outlet in meters. */
  protected double elevation = 0.0;
  /** Inlet elevation above reference in meters. */
  protected double inletElevation = 0.0;
  /** Outlet elevation above reference in meters. */
  protected double outletElevation = 0.0;
  /** Pipe angle from horizontal in degrees. */
  protected double angle = 0.0;

  // ============ Heat transfer parameters ============
  /** Overall heat transfer coefficient in W/(m²·K). */
  protected double heatTransferCoefficient = 0.0;
  /** Constant surface temperature in Kelvin. */
  protected double surfaceTemperature = 288.15;
  /** Flag for adiabatic operation. */
  protected boolean adiabatic = true;
  /** Ambient temperature in Kelvin. */
  protected double ambientTemperature = 288.15;
  /** Inner (fluid-side) heat transfer coefficient in W/(m²·K). */
  protected double innerHeatTransferCoefficient = 1000.0;
  /** Outer (external) heat transfer coefficient in W/(m²·K). */
  protected double outerHeatTransferCoefficient = 10.0;

  // ============ Mechanical buildup parameters ============
  /** Pipe material. */
  protected String pipeMaterial = "carbon steel";
  /** Pipe schedule. */
  protected String pipeSchedule = "STD";
  /** Pipe wall thermal conductivity in W/(m·K). */
  protected double pipeWallConductivity = 45.0; // Carbon steel
  /** Insulation thickness in meters. */
  protected double insulationThickness = 0.0;
  /** Insulation thermal conductivity in W/(m·K). */
  protected double insulationConductivity = 0.04; // Typical PU foam
  /** Insulation type/material. */
  protected String insulationType = "none";
  /** Coating thickness in meters. */
  protected double coatingThickness = 0.0;
  /** Coating thermal conductivity in W/(m·K). */
  protected double coatingConductivity = 0.2; // Typical epoxy
  /** Burial depth in meters. */
  protected double burialDepth = 0.0;
  /** Soil thermal conductivity in W/(m·K). */
  protected double soilConductivity = 1.5;
  /** Flag for buried pipe. */
  protected boolean buried = false;

  // ============ Mechanical Design Parameters ============
  /** Design pressure in MPa. */
  protected double designPressure = 10.0;
  /** Design temperature in Celsius. */
  protected double designTemperature = 50.0;
  /** Material grade per API 5L. */
  protected String materialGrade = "X65";
  /** Design code (e.g., ASME_B31_8). */
  protected String designCode = PipeMechanicalDesignCalculator.ASME_B31_8;
  /** Location class per ASME B31.8. */
  protected int locationClass = 1;
  /** Corrosion allowance in meters. */
  protected double corrosionAllowance = 0.003;
  /** Mechanical design calculator. */
  protected transient PipeMechanicalDesignCalculator mechanicalDesignCalculator = null;

  // ============ Results ============
  /** Calculated pressure drop in bar. */
  protected double pressureDrop = 0.0;
  /** Flow regime string. */
  protected String flowRegime = "unknown";
  /** Liquid holdup fraction. */
  protected double liquidHoldup = 0.0;
  /** Reynolds number. */
  protected double reynoldsNumber = 0.0;
  /** Friction factor. */
  protected double frictionFactor = 0.0;
  /** Flow velocity in m/s. */
  protected double velocity = 0.0;

  // ============ Profile arrays ============
  /** Pressure profile along pipe. */
  protected double[] pressureProfile;
  /** Temperature profile along pipe. */
  protected double[] temperatureProfile;
  /** Liquid holdup profile along pipe. */
  protected double[] liquidHoldupProfile;

  // ============ Number of increments ============
  /** Number of computational increments. */
  protected int numberOfIncrements = 10;

  // ============ Pipe Fittings (bends, valves, etc.) ============
  /**
   * Collection of pipe fittings for equivalent length calculations.
   *
   * <p>
   * Fittings such as bends, valves, tees, and reducers contribute additional pressure drop beyond the straight pipe
   * friction loss. This is accounted for using the equivalent length method, where each fitting is assigned an L/D
   * ratio representing the length of straight pipe (in diameters) that would produce the same pressure drop.
   * </p>
   */
  protected Fittings fittings = new Fittings();

  /**
   * Flag to enable/disable fittings in pressure drop calculations.
   *
   * <p>
   * When true (default), the equivalent length from fittings is added to the physical pipe length in pressure drop
   * calculations. Set to false to temporarily exclude fittings.
   * </p>
   */
  protected boolean useFittings = true;

  // ============ Legacy segmented geometry ============
  String flowPattern = "stratified";
  double[] times;
  boolean equilibriumHeatTransfer = true;
  boolean equilibriumMassTransfer = false;
  int numberOfLegs = 1;
  int numberOfNodesInLeg = 30;
  double[] legHeights = {0, 0};
  double[] legPositions = {0.0, 1.0};
  double[] pipeDiameters = {0.1507588, 0.1507588};
  double[] outerTemperature = {278.0, 278.0};
  double[] pipeWallRoughness = {1e-5, 1e-5};
  double[] outerHeatTransferCoeffs = {1e-5, 1e-5};
  double[] wallHeatTransferCoeffs = {1e-5, 1e-5};

  PipelineMechanicalDesign pipelineMechanicalDesign = null;

  /**
   * Constructor for Pipeline.
   *
   * @param name the equipment name
   */
  public Pipeline(String name) {
    super(name);
  }

  /**
   * Constructor for Pipeline with inlet stream.
   *
   * @param name the equipment name
   * @param inStream the inlet stream
   */
  public Pipeline(String name, StreamInterface inStream) {
    super(name, inStream);
  }

  // ============================================================================
  // GEOMETRY METHODS - Common to all pipeline models
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void setLength(double length) {
    this.length = length;
  }

  /** {@inheritDoc} */
  @Override
  public double getLength() {
    return length;
  }

  /** {@inheritDoc} */
  @Override
  public void setDiameter(double diameter) {
    this.diameter = diameter;
  }

  /** {@inheritDoc} */
  @Override
  public double getDiameter() {
    return diameter;
  }

  /** {@inheritDoc} */
  @Override
  public void setPipeWallRoughness(double roughness) {
    this.roughness = roughness;
  }

  /** {@inheritDoc} */
  @Override
  public double getPipeWallRoughness() {
    return roughness;
  }

  /** {@inheritDoc} */
  @Override
  public void setElevation(double elevation) {
    this.elevation = elevation;
  }

  /** {@inheritDoc} */
  @Override
  public double getElevation() {
    return elevation;
  }

  /** {@inheritDoc} */
  @Override
  public void setInletElevation(double inletElevation) {
    this.inletElevation = inletElevation;
  }

  /** {@inheritDoc} */
  @Override
  public double getInletElevation() {
    return inletElevation;
  }

  /** {@inheritDoc} */
  @Override
  public void setOutletElevation(double outletElevation) {
    this.outletElevation = outletElevation;
  }

  /** {@inheritDoc} */
  @Override
  public double getOutletElevation() {
    return outletElevation;
  }

  /** {@inheritDoc} */
  @Override
  public void setAngle(double angle) {
    this.angle = angle;
  }

  /** {@inheritDoc} */
  @Override
  public double getAngle() {
    return angle;
  }

  /** {@inheritDoc} */
  @Override
  public void setWallThickness(double thickness) {
    this.wallThickness = thickness;
  }

  /** {@inheritDoc} */
  @Override
  public double getWallThickness() {
    return wallThickness;
  }

  // ============================================================================
  // SEGMENTED GEOMETRY - For multi-leg pipeline models
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void setNumberOfLegs(int number) {
    this.numberOfLegs = number;
  }

  /** {@inheritDoc} */
  @Override
  public int getNumberOfLegs() {
    return numberOfLegs;
  }

  /** {@inheritDoc} */
  @Override
  public void setNumberOfNodesInLeg(int number) {
    this.numberOfNodesInLeg = number;
  }

  /** {@inheritDoc} */
  @Override
  public void setNumberOfIncrements(int numberOfIncrements) {
    this.numberOfIncrements = numberOfIncrements;
  }

  /** {@inheritDoc} */
  @Override
  public int getNumberOfIncrements() {
    return numberOfIncrements;
  }

  /** {@inheritDoc} */
  @Override
  public void setHeightProfile(double[] heights) {
    if (heights.length != this.numberOfLegs + 1) {
      logger.warn("Wrong number of heights specified. Expected {}, got {}", numberOfLegs + 1, heights.length);
      return;
    }
    legHeights = new double[heights.length];
    System.arraycopy(heights, 0, legHeights, 0, legHeights.length);
  }

  /** {@inheritDoc} */
  @Override
  public void setLegPositions(double[] positions) {
    if (positions.length != this.numberOfLegs + 1) {
      logger.warn("Wrong number of leg positions specified. Expected {}, got {}", numberOfLegs + 1, positions.length);
      return;
    }
    legPositions = new double[positions.length];
    System.arraycopy(positions, 0, legPositions, 0, legPositions.length);
  }

  /** {@inheritDoc} */
  @Override
  public void setPipeDiameters(double[] diameters) {
    if (diameters.length != this.numberOfLegs + 1) {
      logger.warn("Wrong number of diameters specified. Expected {}, got {}", numberOfLegs + 1, diameters.length);
      return;
    }
    pipeDiameters = new double[diameters.length];
    System.arraycopy(diameters, 0, pipeDiameters, 0, pipeDiameters.length);
  }

  /** {@inheritDoc} */
  @Override
  public void setPipeWallRoughness(double[] rough) {
    if (rough.length != this.numberOfLegs + 1) {
      logger.warn("Wrong number of roughness points specified. Expected {}, got {}", numberOfLegs + 1, rough.length);
      return;
    }
    pipeWallRoughness = new double[rough.length];
    System.arraycopy(rough, 0, pipeWallRoughness, 0, pipeWallRoughness.length);
  }

  /** {@inheritDoc} */
  @Override
  public void setOuterTemperatures(double[] outerTemp) {
    if (outerTemp.length != this.numberOfLegs + 1) {
      logger.warn("Wrong number of outer temperatures specified. Expected {}, got {}", numberOfLegs + 1,
          outerTemp.length);
      return;
    }
    outerTemperature = new double[outerTemp.length];
    System.arraycopy(outerTemp, 0, outerTemperature, 0, outerTemperature.length);
  }

  // ============================================================================
  // CALCULATION MODE METHODS
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void setOutletPressure(double pressure) {
    // Default implementation - subclasses may override
  }

  /** {@inheritDoc} */
  @Override
  public void setOutletTemperature(double temperature) {
    // Default implementation - subclasses may override
  }

  // ============================================================================
  // RESULTS METHODS
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public double getPressureDrop() {
    return pressureDrop;
  }

  /** {@inheritDoc} */
  @Override
  public double getOutletPressure(String unit) {
    return outStream.getPressure(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double getOutletTemperature(String unit) {
    return outStream.getTemperature(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double getVelocity() {
    return velocity;
  }

  /** {@inheritDoc} */
  @Override
  public double getSuperficialVelocity(int phaseNumber) {
    return getSuperficialVelocity(phaseNumber, 0);
  }

  /**
   * Get superficial velocity for a phase at a specific node.
   *
   * @param phaseNum phase index (0=gas, 1=liquid)
   * @param node node index
   * @return superficial velocity in m/s
   */
  public double getSuperficialVelocity(int phaseNum, int node) {
    try {
      double d = (pipeDiameters != null && node < pipeDiameters.length) ? pipeDiameters[node] : diameter;
      return outStream.getThermoSystem().getPhase(phaseNum).getNumberOfMolesInPhase()
          * outStream.getThermoSystem().getPhase(phaseNum).getMolarMass()
          / outStream.getThermoSystem().getPhase(phaseNum).getPhysicalProperties().getDensity()
          / (Math.PI * d * d / 4.0);
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public String getFlowRegime() {
    return flowRegime;
  }

  /** {@inheritDoc} */
  @Override
  public double getLiquidHoldup() {
    return liquidHoldup;
  }

  /** {@inheritDoc} */
  @Override
  public double getReynoldsNumber() {
    return reynoldsNumber;
  }

  /** {@inheritDoc} */
  @Override
  public double getFrictionFactor() {
    return frictionFactor;
  }

  // ============================================================================
  // PROFILE METHODS
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public double[] getPressureProfile() {
    return pressureProfile;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getTemperatureProfile() {
    return temperatureProfile;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getLiquidHoldupProfile() {
    return liquidHoldupProfile;
  }

  // ============================================================================
  // HEAT TRANSFER METHODS
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void setHeatTransferCoefficient(double coefficient) {
    this.heatTransferCoefficient = coefficient;
    this.adiabatic = (coefficient <= 0);
  }

  /** {@inheritDoc} */
  @Override
  public double getHeatTransferCoefficient() {
    return heatTransferCoefficient;
  }

  /** {@inheritDoc} */
  @Override
  public void setConstantSurfaceTemperature(double temperature) {
    this.surfaceTemperature = temperature;
    this.adiabatic = false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAdiabatic() {
    return adiabatic;
  }

  /** {@inheritDoc} */
  @Override
  public void setAdiabatic(boolean adiabatic) {
    this.adiabatic = adiabatic;
  }

  // ============================================================================
  // MECHANICAL BUILDUP METHODS
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void setPipeMaterial(String material) {
    this.pipeMaterial = material;
    // Set typical conductivity based on material
    if (material.toLowerCase().contains("carbon steel")) {
      this.pipeWallConductivity = 45.0;
    } else if (material.toLowerCase().contains("stainless")) {
      this.pipeWallConductivity = 16.0;
    } else if (material.toLowerCase().contains("duplex")) {
      this.pipeWallConductivity = 15.0;
    } else if (material.toLowerCase().contains("copper")) {
      this.pipeWallConductivity = 400.0;
    } else if (material.toLowerCase().contains("titanium")) {
      this.pipeWallConductivity = 22.0;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getPipeMaterial() {
    return pipeMaterial;
  }

  /** {@inheritDoc} */
  @Override
  public void setPipeSchedule(String schedule) {
    this.pipeSchedule = schedule;
  }

  /** {@inheritDoc} */
  @Override
  public String getPipeSchedule() {
    return pipeSchedule;
  }

  /** {@inheritDoc} */
  @Override
  public void setInsulationThickness(double thickness) {
    this.insulationThickness = thickness;
  }

  /** {@inheritDoc} */
  @Override
  public double getInsulationThickness() {
    return insulationThickness;
  }

  /** {@inheritDoc} */
  @Override
  public void setInsulationConductivity(double conductivity) {
    this.insulationConductivity = conductivity;
  }

  /** {@inheritDoc} */
  @Override
  public double getInsulationConductivity() {
    return insulationConductivity;
  }

  /** {@inheritDoc} */
  @Override
  public void setInsulationType(String insulationType) {
    this.insulationType = insulationType;
    // Set typical conductivity based on type
    if (insulationType.toLowerCase().contains("polyurethane") || insulationType.toLowerCase().contains("pu")) {
      this.insulationConductivity = 0.025;
    } else if (insulationType.toLowerCase().contains("mineral wool")) {
      this.insulationConductivity = 0.04;
    } else if (insulationType.toLowerCase().contains("aerogel")) {
      this.insulationConductivity = 0.015;
    } else if (insulationType.toLowerCase().contains("polypropylene") || insulationType.toLowerCase().contains("pp")) {
      this.insulationConductivity = 0.22;
    } else if (insulationType.toLowerCase().contains("syntactic foam")) {
      this.insulationConductivity = 0.12;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getInsulationType() {
    return insulationType;
  }

  /** {@inheritDoc} */
  @Override
  public void setCoatingThickness(double thickness) {
    this.coatingThickness = thickness;
  }

  /** {@inheritDoc} */
  @Override
  public double getCoatingThickness() {
    return coatingThickness;
  }

  /** {@inheritDoc} */
  @Override
  public void setCoatingConductivity(double conductivity) {
    this.coatingConductivity = conductivity;
  }

  /** {@inheritDoc} */
  @Override
  public double getCoatingConductivity() {
    return coatingConductivity;
  }

  /** {@inheritDoc} */
  @Override
  public void setPipeWallConductivity(double conductivity) {
    this.pipeWallConductivity = conductivity;
  }

  /** {@inheritDoc} */
  @Override
  public double getPipeWallConductivity() {
    return pipeWallConductivity;
  }

  // ============================================================================
  // OUTER HEAT TRANSFER METHODS
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void setOuterHeatTransferCoefficient(double coefficient) {
    this.outerHeatTransferCoefficient = coefficient;
  }

  /** {@inheritDoc} */
  @Override
  public double getOuterHeatTransferCoefficient() {
    return outerHeatTransferCoefficient;
  }

  /** {@inheritDoc} */
  @Override
  public void setInnerHeatTransferCoefficient(double coefficient) {
    this.innerHeatTransferCoefficient = coefficient;
  }

  /** {@inheritDoc} */
  @Override
  public double getInnerHeatTransferCoefficient() {
    return innerHeatTransferCoefficient;
  }

  /** {@inheritDoc} */
  @Override
  public void setOuterHeatTransferCoefficients(double[] coefficients) {
    setPipeOuterHeatTransferCoefficients(coefficients);
  }

  /** {@inheritDoc} */
  @Override
  public void setWallHeatTransferCoefficients(double[] coefficients) {
    setPipeWallHeatTransferCoefficients(coefficients);
  }

  /** {@inheritDoc} */
  @Override
  public void setAmbientTemperatures(double[] temperatures) {
    setOuterTemperatures(temperatures);
  }

  /** {@inheritDoc} */
  @Override
  public void setAmbientTemperature(double temperature) {
    this.ambientTemperature = temperature;
    this.surfaceTemperature = temperature;
  }

  /** {@inheritDoc} */
  @Override
  public double getAmbientTemperature() {
    return ambientTemperature;
  }

  /** {@inheritDoc} */
  @Override
  public double calculateOverallHeatTransferCoefficient() {
    // Calculate overall U-value using resistance analogy for cylindrical geometry
    // U_overall = 1 / (R_inner + R_wall + R_coating + R_insulation + R_outer)

    double ri = diameter / 2.0; // Inner radius
    double ro = ri + wallThickness; // Outer radius of pipe wall
    double rc = ro + coatingThickness; // Outer radius of coating
    double rins = rc + insulationThickness; // Outer radius of insulation

    // Thermal resistances per unit length (multiply by ri to get per inner area)
    double R_inner = 1.0 / innerHeatTransferCoefficient;

    // Wall conduction resistance: ln(ro/ri) / (2*pi*k) per unit length
    // Per inner area: ri * ln(ro/ri) / k
    double R_wall = (wallThickness > 0 && pipeWallConductivity > 0) ? ri * Math.log(ro / ri) / pipeWallConductivity
        : 0.0;

    // Coating conduction resistance
    double R_coating = (coatingThickness > 0 && coatingConductivity > 0) ? ri * Math.log(rc / ro) / coatingConductivity
        : 0.0;

    // Insulation conduction resistance
    double R_insulation = (insulationThickness > 0 && insulationConductivity > 0)
        ? ri * Math.log(rins / rc) / insulationConductivity
        : 0.0;

    // Outer convection resistance (based on outer diameter)
    double R_outer = (outerHeatTransferCoefficient > 0) ? ri / (rins * outerHeatTransferCoefficient) : 0.0;

    // If buried, add soil resistance
    double R_soil = 0.0;
    if (buried && burialDepth > 0 && soilConductivity > 0) {
      // Approximate formula for buried pipe: R = ln(2*H/r_outer) / (2*pi*k_soil)
      // Per inner area: ri * ln(2*H/r_outer) / k_soil
      R_soil = ri * Math.log(2.0 * burialDepth / rins) / soilConductivity;
    }

    double R_total = R_inner + R_wall + R_coating + R_insulation + R_outer + R_soil;

    return (R_total > 0) ? 1.0 / R_total : 0.0;
  }

  // ============================================================================
  // BURIAL CONDITIONS
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void setBurialDepth(double depth) {
    this.burialDepth = depth;
    if (depth > 0) {
      this.buried = true;
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getBurialDepth() {
    return burialDepth;
  }

  /** {@inheritDoc} */
  @Override
  public void setSoilConductivity(double conductivity) {
    this.soilConductivity = conductivity;
  }

  /** {@inheritDoc} */
  @Override
  public double getSoilConductivity() {
    return soilConductivity;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isBuried() {
    return buried;
  }

  /** {@inheritDoc} */
  @Override
  public void setBuried(boolean buried) {
    this.buried = buried;
  }

  // ============================================================================
  // PIPE FITTINGS - Equivalent Length Method
  // ============================================================================
  //
  // The equivalent length method accounts for pressure losses through pipe fittings
  // (bends, valves, tees, reducers, etc.) by converting each fitting's resistance
  // into an equivalent length of straight pipe.
  //
  // MATHEMATICAL BASIS:
  // -------------------
  // For fully turbulent flow, the pressure drop through a fitting can be expressed as:
  //
  // ΔP_fitting = K × (ρV²/2)
  //
  // where K is the resistance coefficient (K-factor).
  //
  // The equivalent length method relates K to pipe friction factor f:
  //
  // K = f × (L/D)_eq
  //
  // where (L/D)_eq is the equivalent length ratio.
  //
  // The total pressure drop becomes:
  //
  // ΔP_total = f × (L_eff/D) × (ρV²/2)
  //
  // where:
  // L_eff = L_physical + Σ(L/D)_i × D
  //
  // ADVANTAGES:
  // - Simple to apply: just add equivalent lengths
  // - Works for both single-phase and multiphase flow
  // - Industry-standard values available (Crane TP-410)
  // - Compatible with all friction factor correlations
  //
  // REFERENCE:
  // Crane Technical Paper 410 - "Flow of Fluids Through Valves, Fittings, and Pipe"
  //
  // ============================================================================

  /**
   * Add a fitting with a specified L/D ratio.
   *
   * <p>
   * The L/D ratio represents the equivalent length of the fitting in terms of pipe diameters. For example, a standard
   * 90° elbow has L/D ≈ 30, meaning it causes the same pressure drop as 30 diameters of straight pipe.
   * </p>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * pipe.addFitting("90-degree elbow", 30.0);
   * pipe.addFitting("gate valve", 8.0);
   * </pre>
   *
   * @param name descriptive name for the fitting
   * @param LdivD equivalent length ratio (L/D), dimensionless
   */
  public void addFitting(String name, double LdivD) {
    fittings.add(name, LdivD);
  }

  /**
   * Add a fitting by name, loading L/D from database.
   *
   * <p>
   * The fitting name must exist in the 'fittings' database table. Standard fitting names include:
   * </p>
   * <ul>
   * <li>"Standard elbow (R=1.5D), 90deg" - L/D = 16</li>
   * <li>"Standard elbow (R=1D), 90deg" - L/D = 30</li>
   * <li>"Gate Valve, full bore, full open" - L/D = 8</li>
   * <li>"Globe Valve, full bore, full open" - L/D = 340</li>
   * </ul>
   *
   * @param name fitting name as stored in database
   * @throws IllegalArgumentException if the name is null, blank or unknown
   * @throws IllegalStateException if the process-design database lookup fails
   */
  public void addFittingFromDatabase(String name) {
    fittings.add(name);
  }

  /**
   * Add a standard fitting type with predefined L/D value.
   *
   * <p>
   * Uses NeqSim's built-in equivalent-length defaults and approximations. See {@link Fittings#addStandard(String)} for
   * available types and their basis.
   * </p>
   *
   * @param type standard fitting type
   * @return true if fitting was added, false if type not recognized
   */
  public boolean addStandardFitting(String type) {
    return fittings.addStandard(type);
  }

  /**
   * Add multiple identical fittings with specified L/D ratio.
   *
   * <p>
   * Convenience method for adding several fittings of the same type. For example, adding 6 elbows with L/D = 30:
   * </p>
   *
   * <pre>
   * pipe.addFittings("90-degree elbow", 30.0, 6);
   * </pre>
   *
   * @param name fitting name
   * @param LdivD L/D ratio for each fitting
   * @param count number of fittings to add
   */
  public void addFittings(String name, double LdivD, int count) {
    fittings.addMultiple(name, LdivD, count);
  }

  /**
   * Add multiple standard fittings of the same type.
   *
   * @param type standard fitting type (e.g., "elbow_90_standard", "valve_gate_open")
   * @param count number of fittings to add
   * @return true if fittings were added, false if type not recognized
   */
  public boolean addStandardFittings(String type, int count) {
    return fittings.addStandardMultiple(type, count);
  }

  /**
   * Get the fittings collection.
   *
   * @return Fittings object containing all added fittings
   */
  public Fittings getFittings() {
    return fittings;
  }

  /**
   * Clear all fittings from the pipe.
   */
  public void clearFittings() {
    fittings.clear();
  }

  /**
   * Get the total L/D ratio of all fittings.
   *
   * <p>
   * This is the sum of all individual fitting L/D ratios.
   * </p>
   *
   * @return total L/D ratio (dimensionless)
   */
  public double getTotalFittingsLdRatio() {
    return fittings.getTotalLdRatio();
  }

  /**
   * Calculate the total equivalent length from all fittings.
   *
   * <p>
   * The equivalent length is calculated as:
   * </p>
   *
   * <pre>
   * L_eq = Σ(L/D)_i × D
   * </pre>
   * <p>
   * where D is the pipe internal diameter.
   * </p>
   *
   * @return equivalent length from fittings in meters
   */
  public double getEquivalentLength() {
    if (!useFittings || fittings.isEmpty()) {
      return 0.0;
    }
    return fittings.getTotalEquivalentLength(diameter);
  }

  /**
   * Get the effective pipe length for pressure drop calculations.
   *
   * <p>
   * The effective length includes both the physical pipe length and the equivalent length from all fittings:
   * </p>
   *
   * <pre>
   * L_eff = L_physical + L_equivalent
   *       = L_physical + Σ(L/D)_i × D
   * </pre>
   *
   * <p>
   * This effective length should be used in the Darcy-Weisbach equation:
   * </p>
   *
   * <pre>
   * ΔP = f × (L_eff / D) × (ρV² / 2)
   * </pre>
   *
   * @return effective pipe length in meters
   */
  public double getEffectiveLength() {
    return length + getEquivalentLength();
  }

  /**
   * Enable or disable fittings in pressure drop calculations.
   *
   * <p>
   * When disabled, the equivalent length from fittings is not added to the physical pipe length. This is useful for
   * comparing pressure drop with and without fittings.
   * </p>
   *
   * @param enable true to include fittings (default), false to exclude
   */
  public void setUseFittings(boolean enable) {
    this.useFittings = enable;
  }

  /**
   * Check if fittings are enabled in pressure drop calculations.
   *
   * @return true if fittings are included, false if excluded
   */
  public boolean isUseFittings() {
    return useFittings;
  }

  /**
   * Get the number of fittings added to this pipe.
   *
   * @return number of fittings
   */
  public int getNumberOfFittings() {
    return fittings.size();
  }

  /**
   * Print a summary of all fittings to the console.
   */
  public void printFittingsSummary() {
    System.out.println(fittings.getSummary());
    System.out.println(String.format("Pipe diameter: %.4f m", diameter));
    System.out.println(String.format("Physical length: %.2f m", length));
    System.out.println(String.format("Equivalent length (fittings): %.2f m", getEquivalentLength()));
    System.out.println(String.format("Effective length (total): %.2f m", getEffectiveLength()));
  }

  // ============================================================================
  // ADVANCED CONFIGURATION
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void setOutputFileName(String name) {
    this.fileName = name;
  }

  /** {@inheritDoc} */
  @Override
  public void setInitialFlowPattern(String flowPattern) {
    this.flowPattern = flowPattern;
  }

  /** {@inheritDoc} */
  @Override
  public FlowSystemInterface getPipe() {
    return pipe;
  }

  /** {@inheritDoc} */
  @Override
  public void setPipeSpecification(double nominalDiameter, String specification) {
    // Default implementation - subclasses may load from database
    this.diameter = nominalDiameter / 1000.0; // Assume mm input
  }

  // ============================================================================
  // MECHANICAL DESIGN
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    pipelineMechanicalDesign = new PipelineMechanicalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public PipelineMechanicalDesign getMechanicalDesign() {
    return pipelineMechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public PipeMechanicalDesignCalculator getMechanicalDesignCalculator() {
    if (mechanicalDesignCalculator == null) {
      mechanicalDesignCalculator = new PipeMechanicalDesignCalculator();
      // Initialize from current pipe settings
      mechanicalDesignCalculator.setOuterDiameter(diameter + 2 * wallThickness);
      mechanicalDesignCalculator.setDesignPressure(designPressure);
      mechanicalDesignCalculator.setDesignTemperature(designTemperature);
      mechanicalDesignCalculator.setMaterialGrade(materialGrade);
      mechanicalDesignCalculator.setDesignCode(designCode);
      mechanicalDesignCalculator.setLocationClass(locationClass);
      mechanicalDesignCalculator.setCorrosionAllowance(corrosionAllowance);
      if (wallThickness > 0) {
        mechanicalDesignCalculator.setNominalWallThickness(wallThickness);
      }
    }
    return mechanicalDesignCalculator;
  }

  /** {@inheritDoc} */
  @Override
  public void setDesignPressure(double pressure) {
    this.designPressure = pressure;
    if (mechanicalDesignCalculator != null) {
      mechanicalDesignCalculator.setDesignPressure(pressure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getDesignPressure() {
    return designPressure;
  }

  /** {@inheritDoc} */
  @Override
  public void setDesignPressure(double pressure, String unit) {
    String lowerUnit = unit.toLowerCase().trim();
    if ("mpa".equals(lowerUnit)) {
      this.designPressure = pressure;
    } else if ("bar".equals(lowerUnit) || "bara".equals(lowerUnit)) {
      this.designPressure = pressure * 0.1;
    } else if ("psi".equals(lowerUnit) || "psig".equals(lowerUnit)) {
      this.designPressure = pressure * 0.00689476;
    } else {
      this.designPressure = pressure;
    }
    if (mechanicalDesignCalculator != null) {
      mechanicalDesignCalculator.setDesignPressure(this.designPressure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setDesignTemperature(double temperature) {
    this.designTemperature = temperature;
    if (mechanicalDesignCalculator != null) {
      mechanicalDesignCalculator.setDesignTemperature(temperature);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getDesignTemperature() {
    return designTemperature;
  }

  /** {@inheritDoc} */
  @Override
  public void setMaterialGrade(String grade) {
    this.materialGrade = grade;
    if (mechanicalDesignCalculator != null) {
      mechanicalDesignCalculator.setMaterialGrade(grade);
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getMaterialGrade() {
    return materialGrade;
  }

  /** {@inheritDoc} */
  @Override
  public void setDesignCode(String code) {
    this.designCode = code;
    if (mechanicalDesignCalculator != null) {
      mechanicalDesignCalculator.setDesignCode(code);
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getDesignCode() {
    return designCode;
  }

  /** {@inheritDoc} */
  @Override
  public void setLocationClass(int locationClass) {
    this.locationClass = Math.max(1, Math.min(4, locationClass));
    if (mechanicalDesignCalculator != null) {
      mechanicalDesignCalculator.setLocationClass(this.locationClass);
    }
  }

  /** {@inheritDoc} */
  @Override
  public int getLocationClass() {
    return locationClass;
  }

  /** {@inheritDoc} */
  @Override
  public void setCorrosionAllowance(double allowance) {
    this.corrosionAllowance = allowance;
    if (mechanicalDesignCalculator != null) {
      mechanicalDesignCalculator.setCorrosionAllowance(allowance);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getCorrosionAllowance() {
    return corrosionAllowance;
  }

  /** {@inheritDoc} */
  @Override
  public double calculateMinimumWallThickness() {
    return getMechanicalDesignCalculator().calculateMinimumWallThickness();
  }

  /** {@inheritDoc} */
  @Override
  public double calculateMAOP() {
    return getMechanicalDesignCalculator().calculateMAOP();
  }

  /** {@inheritDoc} */
  @Override
  public double getMAOP(String unit) {
    return getMechanicalDesignCalculator().getMaop(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double calculateTestPressure() {
    return getMechanicalDesignCalculator().calculateTestPressure();
  }

  /** {@inheritDoc} */
  @Override
  public double calculateHoopStress() {
    return getMechanicalDesignCalculator().calculateHoopStress(designPressure);
  }

  /** {@inheritDoc} */
  @Override
  public double calculateVonMisesStress(double deltaT) {
    return getMechanicalDesignCalculator().calculateVonMisesStress(designPressure, deltaT, buried);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isMechanicalDesignSafe() {
    return getMechanicalDesignCalculator().isDesignSafe();
  }

  /** {@inheritDoc} */
  @Override
  public String generateMechanicalDesignReport() {
    return getMechanicalDesignCalculator().generateDesignReport();
  }

  // ============================================================================
  // CORROSION ANALYSIS (NORSOK M-506 / M-001)
  // ============================================================================

  /**
   * Run corrosion analysis using NORSOK M-506 and M-001 standards.
   *
   * <p>
   * Automatically extracts temperature, pressure, fluid composition, and flow data from the pipeline's inlet stream and
   * runs the corrosion rate model and material selection. The calculated corrosion allowance is applied to the
   * mechanical design.
   * </p>
   *
   * <p>
   * Requires that the pipeline has been run (i.e., the inlet stream has valid fluid data). If the mechanical design has
   * not been initialised, it will be created automatically.
   * </p>
   */
  public void runCorrosionAnalysis() {
    if (pipelineMechanicalDesign == null) {
      initMechanicalDesign();
    }
    pipelineMechanicalDesign.runCorrosionAnalysis();
  }

  /**
   * Set the design life used for corrosion allowance calculation.
   *
   * @param years design life in years (default 25)
   */
  public void setDesignLifeYears(double years) {
    if (pipelineMechanicalDesign == null) {
      initMechanicalDesign();
    }
    pipelineMechanicalDesign.setDesignLifeYears(years);
  }

  /**
   * Set the corrosion inhibitor efficiency.
   *
   * @param efficiency inhibitor efficiency as a fraction 0.0 to 1.0
   */
  public void setInhibitorEfficiency(double efficiency) {
    if (pipelineMechanicalDesign == null) {
      initMechanicalDesign();
    }
    pipelineMechanicalDesign.setInhibitorEfficiency(efficiency);
  }

  /**
   * Set the glycol weight fraction for glycol correction factor.
   *
   * @param fraction glycol weight fraction 0.0 to 1.0
   */
  public void setGlycolWeightFraction(double fraction) {
    if (pipelineMechanicalDesign == null) {
      initMechanicalDesign();
    }
    pipelineMechanicalDesign.setGlycolWeightFraction(fraction);
  }

  /**
   * Get the calculated corrosion rate from the last corrosion analysis.
   *
   * @return corrosion rate in mm/year, or 0.0 if no analysis has been run
   */
  public double getCorrosionRate() {
    if (pipelineMechanicalDesign == null) {
      return 0.0;
    }
    return pipelineMechanicalDesign.getCorrosionRate();
  }

  /**
   * Get the recommended material grade from the last corrosion analysis.
   *
   * @return recommended material grade string, or "Not evaluated" if no analysis has been run
   */
  public String getRecommendedMaterial() {
    if (pipelineMechanicalDesign == null) {
      return "Not evaluated";
    }
    return pipelineMechanicalDesign.getRecommendedMaterial();
  }

  /**
   * Get the recommended corrosion allowance from the last corrosion analysis.
   *
   * @return corrosion allowance in mm, or 0.0 if no analysis has been run
   */
  public double getRecommendedCorrosionAllowanceMm() {
    if (pipelineMechanicalDesign == null) {
      return 0.0;
    }
    return pipelineMechanicalDesign.getRecommendedCorrosionAllowanceMm();
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityDuty() {
    return getOutStream().getFlowRate("m3/hr");
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityMax() {
    return getMechanicalDesign().maxDesignVolumeFlow;
  }

  // ============================================================================
  // HEAT/MASS TRANSFER SETTINGS
  // ============================================================================

  /**
   * Set pipe outer heat transfer coefficients for each leg.
   *
   * @param heatCoefs array of heat transfer coefficients
   */
  public void setPipeOuterHeatTransferCoefficients(double[] heatCoefs) {
    if (heatCoefs.length != this.numberOfLegs + 1) {
      logger.warn("Wrong number of heat coefficients specified. Expected {}, got {}", numberOfLegs + 1,
          heatCoefs.length);
      return;
    }
    outerHeatTransferCoeffs = new double[heatCoefs.length];
    System.arraycopy(heatCoefs, 0, outerHeatTransferCoeffs, 0, outerHeatTransferCoeffs.length);
  }

  /**
   * Set pipe wall heat transfer coefficients for each leg.
   *
   * @param heatCoefs array of heat transfer coefficients
   */
  public void setPipeWallHeatTransferCoefficients(double[] heatCoefs) {
    if (heatCoefs.length != this.numberOfLegs + 1) {
      logger.warn("Wrong number of heat coefficients specified. Expected {}, got {}", numberOfLegs + 1,
          heatCoefs.length);
      return;
    }
    wallHeatTransferCoeffs = new double[heatCoefs.length];
    System.arraycopy(heatCoefs, 0, wallHeatTransferCoeffs, 0, wallHeatTransferCoeffs.length);
  }

  /**
   * Set equilibrium mass transfer flag.
   *
   * @param equilibriumMassTransfer true to enable equilibrium mass transfer
   */
  public void setEquilibriumMassTransfer(boolean equilibriumMassTransfer) {
    this.equilibriumMassTransfer = equilibriumMassTransfer;
  }

  /**
   * Set equilibrium heat transfer flag.
   *
   * @param equilibriumHeatTransfer true to enable equilibrium heat transfer
   */
  public void setEquilibriumHeatTransfer(boolean equilibriumHeatTransfer) {
    this.equilibriumHeatTransfer = equilibriumHeatTransfer;
  }

  // ============================================================================
  // RUN METHODS
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    system = inStream.getThermoSystem().clone();
    GeometryDefinitionInterface[] pipeGemometry = new PipeData[numberOfLegs + 1];
    for (int i = 0; i < pipeDiameters.length; i++) {
      pipeGemometry[i] = new PipeData(pipeDiameters[i], pipeWallRoughness[i]);
    }
    pipe.setInletThermoSystem(system);
    pipe.setNumberOfLegs(numberOfLegs);
    pipe.setNumberOfNodesInLeg(numberOfNodesInLeg);
    pipe.setEquipmentGeometry(pipeGemometry);
    pipe.setLegOuterTemperatures(outerTemperature);
    pipe.setLegHeights(legHeights);
    pipe.setLegOuterHeatTransferCoefficients(outerHeatTransferCoeffs);
    pipe.setLegWallHeatTransferCoefficients(wallHeatTransferCoeffs);
    pipe.setLegPositions(legPositions);
    pipe.setInitialFlowPattern(flowPattern);
    pipe.createSystem();
    pipe.setEquilibriumMassTransfer(equilibriumMassTransfer);
    pipe.setEquilibriumHeatTransfer(equilibriumHeatTransfer);
    pipe.init();
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    pipe.solveTransient(2, id);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    system.display(name);
  }

  // ============================================================================
  // TIME SERIES (for transient simulations)
  // ============================================================================

  /**
   * Get the time array for transient simulations.
   *
   * @return array of times in seconds
   */
  public double[] getTimes() {
    return this.times;
  }

  /**
   * Set time series for transient simulation.
   *
   * @param times array of times
   * @param systems array of thermodynamic systems at each time
   * @param timestepininterval number of time steps in each interval
   */
  public void setTimeSeries(double[] times, SystemInterface[] systems, int timestepininterval) {
    this.times = times;
    pipe.getTimeSeries().setTimes(times);
    pipe.getTimeSeries().setInletThermoSystems(systems);
    pipe.getTimeSeries().setNumberOfTimeStepsInInterval(timestepininterval);
  }

  // ============================================================================
  // THERMODYNAMIC PROPERTIES
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    return outStream.getThermoSystem().getEntropy(unit) - inStream.getThermoSystem().getEntropy(unit);
  }

  // ============================================================================
  // JSON SERIALIZATION
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create()
        .toJson(new neqsim.process.util.monitor.PipelineResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(neqsim.process.util.report.ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == neqsim.process.util.report.ReportConfig.DetailLevel.HIDE) {
      return null;
    }
    neqsim.process.util.monitor.PipelineResponse res = new neqsim.process.util.monitor.PipelineResponse(this);
    res.applyConfig(cfg);
    return new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  // ============================================================================
  // CapacityConstrainedEquipment Implementation
  // ============================================================================

  /** Storage for capacity constraints. */
  private final java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> capacityConstraints = new java.util.LinkedHashMap<>();

  /** Thermowells installed in this pipe, keyed by name; null until one is registered. */
  private java.util.Map<String, neqsim.process.mechanicaldesign.thermowell.ThermowellDesignCalculator> thermowells;

  /** Thermowell constraints; rebuilt after deserialization because value suppliers are not serialized. */
  private transient java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> thermowellConstraints;

  /**
   * Checks for mutable pipeline attachments without creating default constraints during a coverage audit.
   *
   * @return true when a checkpoint must account for constraints or thermowell state
   */
  protected final boolean hasPipelineConstraintState() {
    return pressureDropLimitSet || !capacityConstraints.isEmpty() || (thermowells != null && !thermowells.isEmpty());
  }

  /**
   * Registers a thermowell installed in this pipe, adding frequency and stress capacity constraints that follow the
   * pipe outlet flow.
   *
   * @param thermowellName unique name of the thermowell, for example its tag number
   * @param calculator thermowell geometry and material; its process conditions are overwritten from the pipe
   * @throws IllegalArgumentException if the name or the calculator is missing
   */
  public void registerThermowell(String thermowellName,
      neqsim.process.mechanicaldesign.thermowell.ThermowellDesignCalculator calculator) {
    if (thermowellName == null || thermowellName.trim().isEmpty() || calculator == null) {
      throw new IllegalArgumentException("thermowell name and calculator are required");
    }
    if (thermowells == null) {
      thermowells = new java.util.LinkedHashMap<>();
    }
    thermowells.put(thermowellName, calculator);
    thermowellConstraints = null;
  }

  /**
   * Removes a registered thermowell and its capacity constraints.
   *
   * @param thermowellName name used at registration
   * @return true if a thermowell was removed
   */
  public boolean removeThermowell(String thermowellName) {
    thermowellConstraints = null;
    return thermowells != null && thermowells.remove(thermowellName) != null;
  }

  /**
   * Initializes default capacity constraints for the pipeline.
   *
   * <p>
   * NOTE: All constraints are disabled by default for backwards compatibility. Enable specific constraints when
   * pipeline capacity analysis is needed (e.g., after sizing).
   * </p>
   */
  protected void initializeCapacityConstraints() {
    if (getMechanicalDesign() == null) {
      // Pipe models that do not create their mechanical design in the constructor, such as the two-fluid pipe, are
      // otherwise unusable in capacity and utilization reporting.
      initMechanicalDesign();
    }
    // Velocity constraint (SOFT limit - erosional is a guideline) - disabled by
    // default
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("velocity", "m/s",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT)
        .setDesignValue(getMechanicalDesign().maxDesignVelocity > 0 ? getMechanicalDesign().maxDesignVelocity : 20.0)
        .setWarningThreshold(0.9).setValueSupplier(() -> getVelocity()).setEnabled(false));

    // Volume flow constraint (DESIGN limit) - disabled by default
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("volumeFlow", "m3/hr",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN)
        .setDesignValue(getMechanicalDesign().maxDesignVolumeFlow).setWarningThreshold(0.9)
        .setValueSupplier(() -> outStream != null ? outStream.getFlowRate("m3/hr") : 0.0).setEnabled(false));

    // Pressure drop constraint (DESIGN limit) - disabled by default
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("pressureDrop", "bara",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN)
        .setDesignValue(getMechanicalDesign().maxDesignPressureDrop).setWarningThreshold(0.9)
        .setValueSupplier(() -> getPressureDrop()).setEnabled(pressureDropLimitSet));
  }

  /**
   * Applies a changed design limit to a constraint that has already been built. Constraints that are not built yet pick
   * up the new value when they are.
   *
   * @param name capacity constraint name
   * @param designValue new design value
   */
  protected void updateDesignValue(String name, double designValue) {
    neqsim.process.equipment.capacity.CapacityConstraint constraint = capacityConstraints.get(name);
    if (constraint != null) {
      constraint.setDesignValue(designValue);
    }
  }

  /** Whether a design pressure drop has been set with {@link #setMaxDesignPressureDrop(double)}. */
  private boolean pressureDropLimitSet = false;

  /**
   * Set the design pressure drop of the pipeline and use it as an active capacity constraint. A value of zero or less
   * removes the limit. The value is stored as the mechanical design maximum pressure drop, so auto-sizing sees it too.
   *
   * @param pressureDrop design pressure drop in bar
   */
  public void setMaxDesignPressureDrop(double pressureDrop) {
    if (getMechanicalDesign() == null) {
      initMechanicalDesign();
    }
    getMechanicalDesign().setMaxDesignPressureDrop(Math.max(pressureDrop, 0.0));
    pressureDropLimitSet = pressureDrop > 0;
    // Constraints that are not built yet pick up the limit when they are.
    if (capacityConstraints.isEmpty()) {
      return;
    }
    capacityConstraints.remove("pressureDrop");
    if (pressureDropLimitSet) {
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("pressureDrop", "bar",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN).setDesignValue(pressureDrop)
          .setWarningThreshold(0.9).setDescription("Pressure drop vs design limit")
          .setValueSupplier(() -> getPressureDrop()));
    }
  }

  /** {@inheritDoc} */
  @Override
  public java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> getCapacityConstraints() {
    if (capacityConstraints.isEmpty()) {
      initializeCapacityConstraints();
    }
    if (thermowells == null || thermowells.isEmpty()) {
      return java.util.Collections.unmodifiableMap(capacityConstraints);
    }
    if (thermowellConstraints == null) {
      thermowellConstraints = new java.util.LinkedHashMap<>();
      thermowells.forEach((key, value) -> thermowellConstraints.putAll(value.createCapacityConstraints(key, this)));
    }
    java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> all = new java.util.LinkedHashMap<>(
        capacityConstraints);
    all.putAll(thermowellConstraints);
    return java.util.Collections.unmodifiableMap(all);
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.process.equipment.capacity.CapacityConstraint getBottleneckConstraint() {
    neqsim.process.equipment.capacity.CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint c : getCapacityConstraints().values()) {
      if (!c.isEnabled()) {
        continue;
      }
      double util = c.getUtilization();
      if (!Double.isNaN(util) && util > maxUtil) {
        maxUtil = util;
        bottleneck = c;
      }
    }
    return bottleneck;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint c : getCapacityConstraints().values()) {
      if (!c.isEnabled()) {
        continue;
      }
      if (c.isViolated()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint c : getCapacityConstraints().values()) {
      if (!c.isEnabled()) {
        continue;
      }
      if (c.isHardLimitExceeded()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxUtilization() {
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint c : getCapacityConstraints().values()) {
      if (!c.isEnabled()) {
        continue;
      }
      double util = c.getUtilization();
      if (!Double.isNaN(util)) {
        maxUtil = Math.max(maxUtil, util);
      }
    }
    return maxUtil;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(neqsim.process.equipment.capacity.CapacityConstraint constraint) {
    if (constraint != null) {
      capacityConstraints.put(constraint.getName(), constraint);
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    return capacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    capacityConstraints.clear();
  }
}
