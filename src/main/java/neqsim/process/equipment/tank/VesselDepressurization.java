package neqsim.process.equipment.tank;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.util.fire.TransientWallHeatTransfer;
import neqsim.process.util.fire.VesselHeatTransferCalculator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * VesselDepressurization models dynamic filling and depressurization of pressure vessels.
 *
 * <p>
 * This class provides a comprehensive model for vessel dynamics including:
 * <ul>
 * <li>Isothermal process (constant temperature)</li>
 * <li>Isenthalpic/Adiabatic process (constant enthalpy)</li>
 * <li>Isentropic process (constant entropy, with PV work)</li>
 * <li>Isenergetic process (constant internal energy)</li>
 * <li>Energy balance (full heat transfer modeling)</li>
 * </ul>
 *
 * <p>
 * The implementation follows the approach of HydDown for hydrogen vessel calculations but extends it to support
 * multi-component mixtures using NeqSim's thermodynamic backend.
 * </p>
 *
 * <p>
 * Reference: Andreasen, A. (2021). HydDown: A Python package for calculation of hydrogen (or other gas) pressure vessel
 * filling and discharge. Journal of Open Source Software, 6(66), 3695.
 * </p>
 *
 * @see <a href="https://doi.org/10.21105/joss.03695">HydDown - JOSS Paper</a>
 *
 * Usage example:
 *
 * <pre>
 * SystemInterface gas = new SystemSrkEos(298.0, 100.0);
 * gas.addComponent("hydrogen", 1.0);
 * gas.setMixingRule("classic");
 *
 * Stream feed = new Stream("feed", gas);
 * feed.setFlowRate(0.0, "kg/hr"); // Closed vessel
 * feed.run();
 *
 * VesselDepressurization vessel = new VesselDepressurization("HP Vessel", feed);
 * vessel.setVolume(0.1); // 100 liters
 * vessel.setCalculationType(CalculationType.ENERGY_BALANCE);
 * vessel.setVesselProperties(0.01, 7800.0, 500.0, 45.0); // Steel vessel
 * vessel.setOrificeDiameter(0.005); // 5mm orifice
 * vessel.setBackPressure(1.0); // 1 bara
 * vessel.run();
 *
 * // Transient simulation
 * for (double t = 0; t &lt;= 100; t += 0.5) {
 *   vessel.runTransient(0.5, UUID.randomUUID());
 *   System.out.println(vessel.getPressure() + " " + vessel.getTemperature());
 * }
 * </pre>
 *
 * @author ESOL
 * @see <a href="https://github.com/andr1976/HydDown">HydDown</a>
 */
public class VesselDepressurization extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(VesselDepressurization.class);

  /** Liquid film coefficient used when the liquid correlation cannot be evaluated [W/(m2*K)]. */
  private static final double LIQUID_HTC_FALLBACK = 100.0;

  /** Vent the gas phase only when gas and liquid are both present (blowdown valve on top of the vessel). */
  private volatile boolean vapourOnlyDischarge = true;

  /** True once {@link #run(UUID)} has scaled the inventory to the vessel volume. */
  private volatile boolean inventoryInitialized = false;

  /**
   * Calculation type for vessel thermodynamics.
   */
  public enum CalculationType {
    /** Constant temperature process. */
    ISOTHERMAL,
    /** Constant enthalpy process (adiabatic, no PV work). */
    ISENTHALPIC,
    /** Constant entropy process (adiabatic, with PV work). */
    ISENTROPIC,
    /** Constant internal energy process. */
    ISENERGETIC,
    /** Full energy balance with heat transfer. */
    ENERGY_BALANCE
  }

  /**
   * Heat transfer type for energy balance calculations.
   */
  public enum HeatTransferType {
    /** No heat transfer (adiabatic). */
    ADIABATIC,
    /** Fixed overall U-value. */
    FIXED_U,
    /** Fixed heat rate. */
    FIXED_Q,
    /** Calculated natural/mixed convection. */
    CALCULATED,
    /** Transient wall temperature with 1-D conduction. */
    TRANSIENT_WALL
  }

  /**
   * Vessel orientation.
   */
  public enum VesselOrientation {
    /** Vertical vessel (height is characteristic length). */
    VERTICAL,
    /** Horizontal vessel (diameter is characteristic length). */
    HORIZONTAL
  }

  /**
   * Flow direction.
   */
  public enum FlowDirection {
    /** Discharge (blowdown). */
    DISCHARGE,
    /** Filling (pressurization). */
    FILLING,
    /**
     * Idle (no flow). The vessel holds its contents with zero mass flow while still exchanging heat with the ambient
     * environment. Use this mode to simulate transport or storage phases where the tank is disconnected from supply and
     * delivery lines.
     */
    IDLE
  }

  /**
   * Fire model type for external fire heat transfer.
   */
  public enum FireModelType {
    /** No fire model. */
    NONE,
    /** Constant heat flux applied directly to gas (legacy API 521 approach). */
    CONSTANT_FLUX,
    /**
     * Stefan-Boltzmann radiation model applied to outer wall boundary.
     *
     * <p>
     * Net fire flux as function of outer wall temperature: q_fire = absorptivity * flameEmissivity * sigma * T_flame^4
     * + fireConvectionCoeff * (T_flame - T_wall) - surfaceEmissivity * sigma * T_wall^4
     * </p>
     */
    STEFAN_BOLTZMANN
  }

  /**
   * Preset fire type configurations per industry standards.
   *
   * <p>
   * Parameters based on Scandpower (Gexcon) guidelines and API 521.
   * </p>
   */
  public enum FireType {
    /** Scandpower jet fire: high convection, full flame emissivity. */
    SCANDPOWER_JET(0.85, 1.0, 0.85, 100.0, 100000.0),
    /** Scandpower pool fire: lower convection coefficient. */
    SCANDPOWER_POOL(0.85, 1.0, 0.85, 30.0, 100000.0),
    /** API 521 jet fire. */
    API_JET(0.75, 0.33, 0.75, 40.0, 100000.0),
    /** API 521 pool fire. */
    API_POOL(0.75, 0.3, 0.75, 15.0, 43200.0),
    /** Custom parameters set by user. */
    CUSTOM(0.85, 1.0, 0.85, 100.0, 100000.0);

    private final double absorptivity;
    private final double flameEmissivity;
    private final double surfaceEmissivity;
    private final double convectionCoeff;
    private final double incidentFlux;

    FireType(double absorptivity, double flameEmissivity, double surfaceEmissivity, double convectionCoeff,
        double incidentFlux) {
      this.absorptivity = absorptivity;
      this.flameEmissivity = flameEmissivity;
      this.surfaceEmissivity = surfaceEmissivity;
      this.convectionCoeff = convectionCoeff;
      this.incidentFlux = incidentFlux;
    }

    /** @return Surface absorptivity [-] */
    public double getAbsorptivity() {
      return absorptivity;
    }

    /** @return Flame emissivity [-] */
    public double getFlameEmissivity() {
      return flameEmissivity;
    }

    /** @return Surface emissivity [-] */
    public double getSurfaceEmissivity() {
      return surfaceEmissivity;
    }

    /** @return Fire convection coefficient [W/(m^2*K)] */
    public double getConvectionCoeff() {
      return convectionCoeff;
    }

    /** @return Incident heat flux [W/m^2] */
    public double getIncidentFlux() {
      return incidentFlux;
    }
  }

  /**
   * Preset material properties for common vessel constructions.
   *
   * <p>
   * Usage:
   *
   * <pre>
   * vessel.setVesselMaterial(VesselMaterial.CARBON_STEEL);
   * </pre>
   */
  public enum VesselMaterial {
    /** Carbon steel (SA-516 Gr. 70). */
    CARBON_STEEL(7850.0, 490.0, 45.0),
    /** Stainless steel 304. */
    STAINLESS_304(8000.0, 500.0, 16.2),
    /** Stainless steel 316. */
    STAINLESS_316(8000.0, 500.0, 16.3),
    /** Duplex stainless steel (22Cr). */
    DUPLEX_22CR(7800.0, 500.0, 19.0),
    /** Aluminum 6061-T6. */
    ALUMINUM_6061(2700.0, 896.0, 167.0),
    /** Titanium Grade 2. */
    TITANIUM_GR2(4510.0, 520.0, 16.4),
    /** CFRP (Carbon Fiber Reinforced Polymer) for Type IV vessels. */
    CFRP(1600.0, 1000.0, 1.0),
    /** Fiberglass/GRP. */
    FIBERGLASS(1900.0, 900.0, 0.3);

    private final double density; // kg/m³
    private final double heatCapacity; // J/(kg·K)
    private final double thermalConductivity; // W/(m·K)

    VesselMaterial(double density, double heatCapacity, double thermalConductivity) {
      this.density = density;
      this.heatCapacity = heatCapacity;
      this.thermalConductivity = thermalConductivity;
    }

    /** @return Material density [kg/m³] */
    public double getDensity() {
      return density;
    }

    /** @return Material heat capacity [J/(kg·K)] */
    public double getHeatCapacity() {
      return heatCapacity;
    }

    /** @return Material thermal conductivity [W/(m·K)] */
    public double getThermalConductivity() {
      return thermalConductivity;
    }
  }

  /**
   * Preset liner materials for Type III/IV composite vessels.
   */
  public enum LinerMaterial {
    /** High-density polyethylene (HDPE). */
    HDPE(945.0, 1584.0, 0.385),
    /** Nylon (PA6). */
    NYLON(1130.0, 1700.0, 0.25),
    /** Aluminum liner for Type III. */
    ALUMINUM(2700.0, 896.0, 167.0);

    private final double density;
    private final double heatCapacity;
    private final double thermalConductivity;

    LinerMaterial(double density, double heatCapacity, double thermalConductivity) {
      this.density = density;
      this.heatCapacity = heatCapacity;
      this.thermalConductivity = thermalConductivity;
    }

    /** @return Material density [kg/m³] */
    public double getDensity() {
      return density;
    }

    /** @return Material heat capacity [J/(kg·K)] */
    public double getHeatCapacity() {
      return heatCapacity;
    }

    /** @return Material thermal conductivity [W/(m·K)] */
    public double getThermalConductivity() {
      return thermalConductivity;
    }
  }

  // Vessel geometry
  private double volume = 1.0; // m³
  private double vesselLength = 2.0; // m
  private double vesselDiameter = 0.8; // m
  private VesselOrientation orientation = VesselOrientation.VERTICAL;

  // Vessel wall properties
  private double wallThickness = 0.015; // m
  private double wallDensity = 7800.0; // kg/m³ (steel)
  private double wallHeatCapacity = 500.0; // J/(kg*K)
  private double wallThermalConductivity = 45.0; // W/(m*K) (carbon steel)

  // Composite wall (liner + shell for Type III/IV vessels)
  private boolean hasLiner = false;
  private double linerThickness = 0.005; // m
  private double linerDensity = 950.0; // kg/m³ (HDPE)
  private double linerHeatCapacity = 1800.0; // J/(kg*K)
  private double linerThermalConductivity = 0.4; // W/(m*K)

  // Operating conditions
  private double backPressure = 101325.0; // Pa (atmospheric)
  private double ambientTemperature = 298.15; // K
  private double externalHeatTransferCoeff = 10.0; // W/(m²*K) (natural convection in air)

  // Fire case (API 521)
  private boolean fireCase = false;
  private double fireHeatFlux = 0.0; // W/m² incident heat flux
  private double wetSurfaceFraction = 1.0; // Fraction of surface wetted (for fire relief)

  // Stefan-Boltzmann fire model
  private FireModelType fireModelType = FireModelType.NONE;
  private FireType fireType = FireType.SCANDPOWER_JET;
  /** Stefan-Boltzmann constant [W/(m^2*K^4)]. */
  private static final double STEFAN_BOLTZMANN = 5.670374419e-8;
  private double surfaceAbsorptivity = 0.85;
  private double flameEmissivity = 1.0;
  private double surfaceEmissivity = 0.85;
  private double fireConvectionCoeff = 100.0; // W/(m²*K)
  private double flameTemperature = Double.NaN; // K, calculated from incident flux
  private double incidentHeatFlux = 100000.0; // W/m² (100 kW/m²)

  // Orifice/valve parameters
  private double orificeDiameter = 0.01; // m
  private double dischargeCoefficient = 0.61; // Sharp-edge orifice
  private double valveOpeningTime = 0.0; // s, time for valve to fully open (0 = instant)
  private double valveOpeningFraction = 1.0; // Current valve opening (0-1)

  // Fixed flow rate parameters (overrides orifice calculation when set)
  private boolean useFixedFlowRate = false;
  private double fixedMassFlowRate = 0.0; // kg/s (positive value, sign applied by flow direction)

  // Filling parameters
  private double inletTemperature = Double.NaN; // K, temperature of incoming gas during filling
  private SystemInterface inletFluid = null; // Clone of feed fluid for computing inlet enthalpy

  // Target pressure for filling stop condition
  private double targetPressure = Double.NaN; // Pa, simulation stops when reached
  private boolean targetPressureReached = false;
  /** Largest relative error in vessel volume, and in internal energy or entropy, of an accepted time step. */
  private static final double STATE_TOLERANCE = 2.0e-3;
  /** Number of time steps since {@link #run(UUID)} where the new state could not be solved. */
  private int failedFlashSteps = 0;

  // External HTC calculation
  private boolean calculateExternalHTC = false;

  // Calculation settings
  private CalculationType calculationType = CalculationType.ENERGY_BALANCE;
  private HeatTransferType heatTransferType = HeatTransferType.CALCULATED;
  private FlowDirection flowDirection = FlowDirection.DISCHARGE;

  // Fixed heat transfer parameters
  private double fixedU = 10.0; // W/(m²*K)
  private double fixedQ = 0.0; // W
  private double fixedInternalHTC = Double.NaN; // W/(m²*K), NaN = auto-calculate

  // State variables
  private SystemInterface thermoSystem;
  private StreamInterface outletStream;
  private double wallTemperature;
  private transient TransientWallHeatTransfer wallModel;
  private double currentTime = 0.0;

  // Two-phase modeling support
  private boolean twoPhaseHeatTransfer = false;
  private double initialLiquidLevel = 0.0; // fraction of vessel height (0-1)
  private double initialBeta = 1.0; // Initial vapor fraction from feed stream
  private double gasWallTemperature;
  private double liquidWallTemperature;
  private transient TransientWallHeatTransfer gasWallModel;
  private transient TransientWallHeatTransfer liquidWallModel;
  private double liquidVolumeFraction = 0.0;

  // History for output
  private List<Double> timeHistory = new ArrayList<>();
  private List<Double> pressureHistory = new ArrayList<>();
  private List<Double> temperatureHistory = new ArrayList<>();
  private List<Double> massHistory = new ArrayList<>();
  private List<Double> wallTemperatureHistory = new ArrayList<>();
  private List<Double> massFlowHistory = new ArrayList<>();
  private List<Double> heatRateHistory = new ArrayList<>();
  private List<Double> gasWallTemperatureHistory = new ArrayList<>();
  private List<Double> liquidWallTemperatureHistory = new ArrayList<>();
  private List<Double> liquidLevelHistory = new ArrayList<>();

  /**
   * Constructor for VesselDepressurization.
   *
   * @param name Name of the vessel
   */
  public VesselDepressurization(String name) {
    super(name);
    setCalculateSteadyState(false);
  }

  /**
   * Constructor for VesselDepressurization with inlet stream.
   *
   * @param name Name of the vessel
   * @param inletStream Initial fluid stream
   */
  public VesselDepressurization(String name, StreamInterface inletStream) {
    this(name);
    setInletStream(inletStream);
  }

  /**
   * Sets the inlet stream and initializes the vessel.
   *
   * @param inletStream Inlet stream
   */
  public void setInletStream(StreamInterface inletStream) {
    this.thermoSystem = inletStream.getThermoSystem().clone();
    this.initialBeta = inletStream.getThermoSystem().getBeta();
    this.inletFluid = inletStream.getThermoSystem().clone();
    this.outletStream = new Stream(getName() + "_outlet", thermoSystem.clone());
    this.wallTemperature = thermoSystem.getTemperature();
    initializeWallModel();
  }

  /**
   * Initializes the transient wall heat transfer model.
   */
  private void initializeWallModel() {
    if (hasLiner) {
      wallModel = new TransientWallHeatTransfer(linerThickness, linerThermalConductivity, linerDensity,
          linerHeatCapacity, wallThickness, wallThermalConductivity, wallDensity, wallHeatCapacity, wallTemperature,
          11);
    } else {
      wallModel = new TransientWallHeatTransfer(wallThickness, wallThermalConductivity, wallDensity, wallHeatCapacity,
          wallTemperature, 11);
    }

    // Initialize two-phase wall models if enabled
    if (twoPhaseHeatTransfer) {
      gasWallTemperature = wallTemperature;
      liquidWallTemperature = wallTemperature;

      if (hasLiner) {
        gasWallModel = new TransientWallHeatTransfer(linerThickness, linerThermalConductivity, linerDensity,
            linerHeatCapacity, wallThickness, wallThermalConductivity, wallDensity, wallHeatCapacity,
            gasWallTemperature, 11);
        liquidWallModel = new TransientWallHeatTransfer(linerThickness, linerThermalConductivity, linerDensity,
            linerHeatCapacity, wallThickness, wallThermalConductivity, wallDensity, wallHeatCapacity,
            liquidWallTemperature, 11);
      } else {
        gasWallModel = new TransientWallHeatTransfer(wallThickness, wallThermalConductivity, wallDensity,
            wallHeatCapacity, gasWallTemperature, 11);
        liquidWallModel = new TransientWallHeatTransfer(wallThickness, wallThermalConductivity, wallDensity,
            wallHeatCapacity, liquidWallTemperature, 11);
      }
    }
  }

  /**
   * Enables two-phase heat transfer modeling with separate gas and liquid wall zones.
   *
   * <p>
   * When enabled, the model tracks separate wall temperatures for the gas-wetted and liquid-wetted portions of the
   * vessel. Heat transfer to the gas phase uses natural convection, while heat transfer to the liquid phase uses
   * natural convection or nucleate boiling correlations.
   * </p>
   *
   * @param enabled true to enable two-phase heat transfer modeling
   */
  public void setTwoPhaseHeatTransfer(boolean enabled) {
    this.twoPhaseHeatTransfer = enabled;
    if (thermoSystem != null) {
      initializeWallModel();
    }
  }

  /**
   * Sets the initial liquid level as a fraction of vessel height.
   *
   * <p>
   * For a vertical vessel, this is the fraction of the height filled with liquid. For a horizontal vessel, this is the
   * fraction of the diameter filled with liquid (from bottom).
   * </p>
   *
   * @param level Liquid level fraction (0.0 = empty, 1.0 = full)
   */
  public void setInitialLiquidLevel(double level) {
    if (level < 0.0 || level > 1.0) {
      throw new IllegalArgumentException("Liquid level must be between 0 and 1");
    }
    this.initialLiquidLevel = level;
  }

  /**
   * Gets the current liquid level as a fraction of vessel height.
   *
   * @return Liquid level fraction (0-1)
   */
  public double getLiquidLevel() {
    return calculateLiquidLevel();
  }

  /**
   * Gets the gas-wetted wall temperature.
   *
   * @return Gas wall temperature [K]
   */
  public double getGasWallTemperature() {
    if (twoPhaseHeatTransfer && gasWallModel != null) {
      return gasWallModel.getInnerWallTemperature();
    }
    return getWallTemperature();
  }

  /**
   * Gets the liquid-wetted wall temperature.
   *
   * @return Liquid wall temperature [K]
   */
  public double getLiquidWallTemperature() {
    if (twoPhaseHeatTransfer && liquidWallModel != null) {
      return liquidWallModel.getInnerWallTemperature();
    }
    return getWallTemperature();
  }

  /**
   * Gets the gas wall temperature history.
   *
   * @return List of gas wall temperatures [K]
   */
  public List<Double> getGasWallTemperatureHistory() {
    return gasWallTemperatureHistory;
  }

  /**
   * Gets the liquid wall temperature history.
   *
   * @return List of liquid wall temperatures [K]
   */
  public List<Double> getLiquidWallTemperatureHistory() {
    return liquidWallTemperatureHistory;
  }

  /**
   * Gets the liquid level history.
   *
   * @return List of liquid level fractions (0-1)
   */
  public List<Double> getLiquidLevelHistory() {
    return liquidLevelHistory;
  }

  /**
   * Calculates the current liquid level based on phase volumes.
   *
   * @return Liquid level fraction (0-1)
   */
  private double calculateLiquidLevel() {
    if (thermoSystem.getNumberOfPhases() < 2) {
      // Single phase
      if (thermoSystem.getPhase(0).getType().equals(neqsim.thermo.phase.PhaseType.GAS)) {
        return 0.0;
      } else {
        return 1.0;
      }
    }

    // Two-phase: calculate liquid volume fraction
    double liquidMoles = 0.0;
    double gasMoles = 0.0;

    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      if (thermoSystem.getPhase(i).getType().equals(neqsim.thermo.phase.PhaseType.GAS)) {
        gasMoles = thermoSystem.getPhase(i).getNumberOfMolesInPhase();
      } else {
        liquidMoles = thermoSystem.getPhase(i).getNumberOfMolesInPhase();
      }
    }

    if (liquidMoles + gasMoles == 0) {
      return 0.0;
    }

    // Calculate liquid volume fraction
    double liquidVolume = 0.0;
    double totalVolume = 0.0;

    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      double phaseVolume = thermoSystem.getPhase(i).getVolume() * 1e-5; // L to m³
      totalVolume += phaseVolume;
      if (!thermoSystem.getPhase(i).getType().equals(neqsim.thermo.phase.PhaseType.GAS)) {
        liquidVolume += phaseVolume;
      }
    }

    this.liquidVolumeFraction = liquidVolume / totalVolume;

    // Convert volume fraction to level (height fraction)
    // For vertical vessel: level ≈ volume fraction
    // For horizontal vessel: need to solve for level given volume fraction in a cylinder
    if (orientation == VesselOrientation.VERTICAL) {
      return liquidVolumeFraction;
    } else {
      // Horizontal cylinder: solve V/V_total = f(h/D) where h is liquid height
      // Using iterative approximation
      return calculateHorizontalLiquidLevel(liquidVolumeFraction);
    }
  }

  /**
   * Calculates liquid level for horizontal cylinder given volume fraction.
   *
   * @param volumeFraction Liquid volume fraction (0-1)
   * @return Liquid level fraction (0-1) based on height
   */
  private double calculateHorizontalLiquidLevel(double volumeFraction) {
    // For a horizontal cylinder, liquid level (h/D) relates to volume fraction through:
    // V_liquid / V_total = (1/pi) * [arccos(1-2*x) - (1-2*x)*sqrt(4*x - 4*x^2)]
    // where x = h/D (level fraction)
    // Use Newton-Raphson iteration to solve for x given V_liquid/V_total

    if (volumeFraction <= 0.0) {
      return 0.0;
    }
    if (volumeFraction >= 1.0) {
      return 1.0;
    }

    double x = volumeFraction; // Initial guess
    for (int i = 0; i < 20; i++) {
      double term1 = 1.0 - 2.0 * x;
      double sqrtTerm = Math.sqrt(Math.max(0, 4.0 * x - 4.0 * x * x));
      double f = (Math.acos(term1) - term1 * sqrtTerm) / Math.PI - volumeFraction;

      // Derivative df/dx
      double dfNum = 2.0 / Math.sqrt(1.0 - term1 * term1) + 2.0 * sqrtTerm + term1 * (4.0 - 8.0 * x) / (2.0 * sqrtTerm);
      double df = dfNum / Math.PI;

      if (Math.abs(df) < 1e-10) {
        break;
      }
      double xNew = x - f / df;
      if (Math.abs(xNew - x) < 1e-8) {
        break;
      }
      x = Math.max(0.0, Math.min(1.0, xNew));
    }
    return x;
  }

  /**
   * Calculates the wetted (liquid contact) wall area.
   *
   * @return Wetted wall area [m²]
   */
  private double getWettedWallArea() {
    double level = calculateLiquidLevel();
    if (level <= 0.0) {
      return 0.0;
    }
    if (level >= 1.0) {
      return getWallArea();
    }

    if (orientation == VesselOrientation.VERTICAL) {
      // Vertical cylinder: wetted area is proportional to level
      double cylinderArea = Math.PI * vesselDiameter * vesselLength * level;
      // Bottom end is always wetted if there's liquid
      double bottomArea = Math.PI * vesselDiameter * vesselDiameter / 4.0;
      return cylinderArea + bottomArea;
    } else {
      // Horizontal cylinder: wetted perimeter * length
      // Wetted angle theta where cos(theta/2) = 1 - 2*level
      double theta = 2.0 * Math.acos(1.0 - 2.0 * level);
      double wettedPerimeter = vesselDiameter * theta / 2.0;
      return wettedPerimeter * vesselLength;
    }
  }

  /**
   * Calculates the unwetted (gas contact) wall area.
   *
   * @return Unwetted wall area [m²]
   */
  private double getUnwettedWallArea() {
    return getWallArea() - getWettedWallArea();
  }

  /**
   * Sets the vessel volume.
   *
   * @param volume Volume [m³]
   */
  public void setVolume(double volume) {
    this.volume = volume;
  }

  /**
   * Gets the vessel volume.
   *
   * @return Volume [m³]
   */
  public double getVolume() {
    return this.volume;
  }

  /**
   * Sets the vessel geometry.
   *
   * <p>
   * Volume is calculated as cylinder + two hemispheres (one full sphere): V = pi/4 * D^2 * L + pi/6 * D^3
   * </p>
   *
   * @param length Vessel cylindrical length [m] (excluding hemispheric caps)
   * @param diameter Vessel inner diameter [m]
   * @param orientation Vessel orientation
   */
  public void setVesselGeometry(double length, double diameter, VesselOrientation orientation) {
    this.vesselLength = length;
    this.vesselDiameter = diameter;
    this.orientation = orientation;
    // Cylinder volume + two hemispheres (= one sphere)
    double cylinderVolume = Math.PI * diameter * diameter / 4.0 * length;
    double hemisphereVolume = Math.PI * diameter * diameter * diameter / 6.0;
    this.volume = cylinderVolume + hemisphereVolume;
  }

  /**
   * Sets the vessel wall properties.
   *
   * @param thickness Wall thickness [m]
   * @param density Wall material density [kg/m³]
   * @param heatCapacity Wall material heat capacity [J/(kg*K)]
   * @param thermalConductivity Wall thermal conductivity [W/(m*K)]
   */
  public void setVesselProperties(double thickness, double density, double heatCapacity, double thermalConductivity) {
    this.wallThickness = thickness;
    this.wallDensity = density;
    this.wallHeatCapacity = heatCapacity;
    this.wallThermalConductivity = thermalConductivity;
    initializeWallModel();
  }

  /**
   * Sets the vessel wall properties using a preset material.
   *
   * <p>
   * Example:
   *
   * <pre>
   * vessel.setVesselMaterial(0.015, VesselMaterial.CARBON_STEEL);
   * </pre>
   *
   * @param thickness Wall thickness [m]
   * @param material Preset material from {@link VesselMaterial}
   */
  public void setVesselMaterial(double thickness, VesselMaterial material) {
    setVesselProperties(thickness, material.getDensity(), material.getHeatCapacity(),
        material.getThermalConductivity());
  }

  /**
   * Sets the liner properties for Type III/IV vessels.
   *
   * @param thickness Liner thickness [m]
   * @param density Liner density [kg/m³]
   * @param heatCapacity Liner heat capacity [J/(kg*K)]
   * @param thermalConductivity Liner thermal conductivity [W/(m*K)]
   */
  public void setLinerProperties(double thickness, double density, double heatCapacity, double thermalConductivity) {
    this.hasLiner = true;
    this.linerThickness = thickness;
    this.linerDensity = density;
    this.linerHeatCapacity = heatCapacity;
    this.linerThermalConductivity = thermalConductivity;
    initializeWallModel();
  }

  /**
   * Sets the liner properties using a preset material.
   *
   * <p>
   * Example for Type IV vessel (CFRP shell with HDPE liner):
   *
   * <pre>
   * vessel.setVesselMaterial(0.017, VesselMaterial.CFRP);
   * vessel.setLinerMaterial(0.007, LinerMaterial.HDPE);
   * </pre>
   *
   * @param thickness Liner thickness [m]
   * @param material Preset liner material from {@link LinerMaterial}
   */
  public void setLinerMaterial(double thickness, LinerMaterial material) {
    setLinerProperties(thickness, material.getDensity(), material.getHeatCapacity(), material.getThermalConductivity());
  }

  /**
   * Sets the orifice diameter for flow calculations.
   *
   * @param diameter Orifice diameter [m]
   * @throws IllegalArgumentException if the diameter is negative or not finite
   */
  public void setOrificeDiameter(double diameter) {
    requireNotNegative(diameter, "Orifice diameter");
    this.orificeDiameter = diameter;
  }

  /**
   * Sets the discharge coefficient.
   *
   * @param cd Discharge coefficient (typically 0.6-0.65 for sharp-edge orifice)
   * @throws IllegalArgumentException if the coefficient is negative or not finite
   */
  public void setDischargeCoefficient(double cd) {
    requireNotNegative(cd, "Discharge coefficient");
    this.dischargeCoefficient = cd;
  }

  private static void requireNotNegative(double value, String name) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException(name + " must be finite and not negative, got " + value);
    }
  }

  /**
   * Selects whether a discharge with gas and liquid present vents the gas phase only.
   *
   * <p>
   * A blowdown valve sits on top of the vessel, so with a liquid level it vents vapour. When enabled (default), the
   * orifice flow uses the Z, molar mass and Cp/Cv of the gas phase, only gas-phase moles leave the vessel, and the
   * energy balance removes the gas-phase specific enthalpy. Before this option existed the orifice used mixture
   * properties and removed every phase in proportion, which for a separator at 40 bara with 45 % level gave about three
   * times the real vapour rate and drained the liquid through the blowdown valve. Set false to discharge the bulk
   * (homogeneous) mixture, for example for a bottom drain.
   * </p>
   *
   * @param enabled true to vent the gas phase only (default), false to discharge the bulk mixture
   */
  public void setVapourOnlyDischarge(boolean enabled) {
    this.vapourOnlyDischarge = enabled;
  }

  /**
   * Returns whether a two-phase discharge vents the gas phase only.
   *
   * @return true if only the gas phase is vented when gas and liquid are present
   */
  public boolean isVapourOnlyDischarge() {
    return vapourOnlyDischarge;
  }

  /**
   * Returns the index of the phase that is vented, or -1 when the bulk mixture is discharged.
   *
   * @return gas-phase index for a vapour-only discharge with liquid present, else -1
   */
  private int ventedGasPhaseIndex() {
    if (!vapourOnlyDischarge || flowDirection != FlowDirection.DISCHARGE || thermoSystem.getNumberOfPhases() < 2) {
      return -1;
    }
    for (int j = 0; j < thermoSystem.getNumberOfPhases(); j++) {
      if (thermoSystem.getPhase(j).getType().equals(neqsim.thermo.phase.PhaseType.GAS)) {
        return j;
      }
    }
    return -1;
  }

  /**
   * Sets the back pressure for discharge calculations.
   *
   * @param pressure Back pressure [bara]
   */
  public void setBackPressure(double pressure) {
    this.backPressure = pressure * 1e5; // Convert to Pa
  }

  /**
   * Sets the ambient temperature.
   *
   * @param temperature Ambient temperature [K]
   */
  public void setAmbientTemperature(double temperature) {
    this.ambientTemperature = temperature;
  }

  /**
   * Sets the external heat transfer coefficient.
   *
   * @param h External film coefficient [W/(m²*K)]
   */
  public void setExternalHeatTransferCoefficient(double h) {
    this.externalHeatTransferCoeff = h;
  }

  /**
   * Enables fire case simulation per API 521.
   *
   * <p>
   * In fire case, external heat flux is applied to the vessel surface, representing pool fire or jet fire scenarios.
   * The heat input is calculated as: Q = fireHeatFlux * wetSurfaceFraction * wallArea
   * </p>
   *
   * @param enable True to enable fire case
   */
  public void setFireCase(boolean enable) {
    this.fireCase = enable;
  }

  /**
   * Sets the fire heat flux per API 521.
   *
   * <p>
   * Typical values per API 521:
   * <ul>
   * <li>Pool fire (adequate drainage): 25,000 W/m² (25 kW/m²)</li>
   * <li>Pool fire (inadequate drainage): 43,200 W/m² (43.2 kW/m²)</li>
   * <li>Jet fire: 100,000+ W/m² (100+ kW/m²)</li>
   * </ul>
   *
   * @param heatFlux Heat flux [W/m²]
   */
  public void setFireHeatFlux(double heatFlux) {
    this.fireHeatFlux = heatFlux;
    this.fireCase = true;
  }

  /**
   * Sets the fire heat flux with unit.
   *
   * @param heatFlux Heat flux value
   * @param unit Unit ("W/m2", "kW/m2", "BTU/hr/ft2")
   */
  public void setFireHeatFlux(double heatFlux, String unit) {
    double flux = heatFlux;
    if ("kW/m2".equalsIgnoreCase(unit)) {
      flux = heatFlux * 1000.0;
    } else if ("BTU/hr/ft2".equalsIgnoreCase(unit)) {
      flux = heatFlux * 3.15459; // BTU/hr/ft² to W/m²
    }
    setFireHeatFlux(flux);
  }

  /**
   * Sets the wetted surface fraction for fire relief calculations.
   *
   * <p>
   * This is the fraction of vessel surface that is wetted by liquid and can absorb fire heat. Per API 521, only wetted
   * surface should be considered for relief valve sizing.
   * </p>
   *
   * @param fraction Wetted fraction (0-1), typically 0.25-0.5 for horizontal vessels
   */
  public void setWettedSurfaceFraction(double fraction) {
    this.wetSurfaceFraction = Math.max(0.0, Math.min(1.0, fraction));
  }

  /**
   * Checks if fire case is enabled.
   *
   * @return True if fire case simulation is active
   */
  public boolean isFireCase() {
    return fireCase;
  }

  /**
   * Gets the current fire heat input rate.
   *
   * @param unit Unit ("W", "kW", "MW")
   * @return Fire heat input rate
   */
  public double getFireHeatInput(String unit) {
    double qFire = fireHeatFlux * wetSurfaceFraction * getWallArea();
    if ("kW".equalsIgnoreCase(unit)) {
      return qFire / 1000.0;
    } else if ("MW".equalsIgnoreCase(unit)) {
      return qFire / 1e6;
    }
    return qFire;
  }

  /**
   * Sets the fire model type.
   *
   * <p>
   * CONSTANT_FLUX: Legacy model that applies fire heat directly to gas (existing behavior). STEFAN_BOLTZMANN:
   * Physically correct model that applies fire heat to the outer wall surface. The wall then conducts heat inward to
   * the gas via the normal heat transfer path.
   * </p>
   *
   * @param type Fire model type
   */
  public void setFireModelType(FireModelType type) {
    this.fireModelType = type;
    if (type != FireModelType.NONE) {
      this.fireCase = true;
    }
  }

  /**
   * Gets the fire model type.
   *
   * @return Current fire model type
   */
  public FireModelType getFireModelType() {
    return fireModelType;
  }

  /**
   * Sets a preset fire type with standard parameters.
   *
   * <p>
   * Automatically configures the Stefan-Boltzmann fire model with industry-standard parameters and calculates the flame
   * temperature from the incident heat flux.
   * </p>
   *
   * @param type Preset fire type (SCANDPOWER_JET, SCANDPOWER_POOL, API_JET, API_POOL)
   */
  public void setFireType(FireType type) {
    this.fireType = type;
    this.fireModelType = FireModelType.STEFAN_BOLTZMANN;
    this.fireCase = true;
    this.surfaceAbsorptivity = type.getAbsorptivity();
    this.flameEmissivity = type.getFlameEmissivity();
    this.surfaceEmissivity = type.getSurfaceEmissivity();
    this.fireConvectionCoeff = type.getConvectionCoeff();
    this.incidentHeatFlux = type.getIncidentFlux();
    calculateFlameTemperature();
  }

  /**
   * Gets the current fire type.
   *
   * @return Current fire type
   */
  public FireType getFireType() {
    return fireType;
  }

  /**
   * Sets the incident heat flux for the Stefan-Boltzmann fire model.
   *
   * <p>
   * The flame temperature is back-calculated from this flux assuming the initial wall temperature equals ambient
   * temperature. This is standard practice for Scandpower-type fire models.
   * </p>
   *
   * @param flux Incident heat flux [W/m^2]
   */
  public void setIncidentHeatFlux(double flux) {
    this.incidentHeatFlux = flux;
    calculateFlameTemperature();
  }

  /**
   * Sets the incident heat flux with unit.
   *
   * @param flux Heat flux value
   * @param unit Unit ("W/m2", "kW/m2", "BTU/hr/ft2")
   */
  public void setIncidentHeatFlux(double flux, String unit) {
    double fluxWm2 = flux;
    if ("kW/m2".equalsIgnoreCase(unit)) {
      fluxWm2 = flux * 1000.0;
    } else if ("BTU/hr/ft2".equalsIgnoreCase(unit)) {
      fluxWm2 = flux * 3.15459;
    }
    setIncidentHeatFlux(fluxWm2);
  }

  /**
   * Sets the Stefan-Boltzmann fire model parameters directly.
   *
   * @param absorptivity Surface absorptivity [-], typically 0.75-0.90
   * @param flameEmissivity Flame emissivity [-], typically 0.3-1.0
   * @param surfaceEmissivity Surface emissivity [-], typically 0.75-0.90
   * @param convCoeff Fire convection coefficient [W/(m^2*K)], typically 30-100
   */
  public void setSBFireParameters(double absorptivity, double flameEmissivity, double surfaceEmissivity,
      double convCoeff) {
    this.surfaceAbsorptivity = absorptivity;
    this.flameEmissivity = flameEmissivity;
    this.surfaceEmissivity = surfaceEmissivity;
    this.fireConvectionCoeff = convCoeff;
    this.fireType = FireType.CUSTOM;
    calculateFlameTemperature();
  }

  /**
   * Sets the flame temperature directly for the Stefan-Boltzmann fire model.
   *
   * @param temperatureK Flame temperature [K]
   */
  public void setFlameTemperature(double temperatureK) {
    this.flameTemperature = temperatureK;
  }

  /**
   * Gets the flame temperature used by the Stefan-Boltzmann fire model.
   *
   * @return Flame temperature [K]
   */
  public double getFlameTemperature() {
    return flameTemperature;
  }

  /**
   * Calculates the net fire heat flux at the outer wall surface using the Stefan-Boltzmann model.
   *
   * <p>
   * The net heat flux is: q_fire = alpha_s * epsilon_f * sigma * T_f^4 + h_f * (T_f - T_wall) - epsilon_s * sigma *
   * T_wall^4
   * </p>
   *
   * <p>
   * This models the combined radiation from the fire (absorbed by the wall), convection from the fire, and re-radiation
   * from the hot wall surface back to the surroundings.
   * </p>
   *
   * @param outerWallTemperatureK Outer wall surface temperature [K]
   * @return Net fire heat flux [W/m^2], positive into wall
   */
  public double calculateSBFireFlux(double outerWallTemperatureK) {
    if (Double.isNaN(flameTemperature)) {
      calculateFlameTemperature();
    }
    double radiationIn = surfaceAbsorptivity * flameEmissivity * STEFAN_BOLTZMANN * Math.pow(flameTemperature, 4);
    double convectionIn = fireConvectionCoeff * (flameTemperature - outerWallTemperatureK);
    double reRadiation = surfaceEmissivity * STEFAN_BOLTZMANN * Math.pow(outerWallTemperatureK, 4);
    return radiationIn + convectionIn - reRadiation;
  }

  /**
   * Calculates the flame temperature from the incident heat flux.
   *
   * <p>
   * Uses Newton-Raphson iteration to solve: q_incident = alpha_s * epsilon_f * sigma * T_f^4 + h_f * (T_f - T_ref) for
   * T_f, where T_ref is the ambient temperature.
   * </p>
   */
  private void calculateFlameTemperature() {
    double Tref = ambientTemperature;
    double Tf = 900.0; // Initial guess [K]
    for (int iter = 0; iter < 100; iter++) {
      double f = surfaceAbsorptivity * flameEmissivity * STEFAN_BOLTZMANN * Math.pow(Tf, 4)
          + fireConvectionCoeff * (Tf - Tref) - incidentHeatFlux;
      double df = 4.0 * surfaceAbsorptivity * flameEmissivity * STEFAN_BOLTZMANN * Math.pow(Tf, 3)
          + fireConvectionCoeff;
      double dT = f / df;
      Tf -= dT;
      if (Math.abs(dT) < 0.01) {
        break;
      }
    }
    this.flameTemperature = Tf;
  }

  /**
   * Sets the valve opening time for ESD valve dynamics.
   *
   * <p>
   * Models gradual valve opening at start of blowdown. The effective orifice area ramps from 0 to full over this time
   * period.
   * </p>
   *
   * @param time Opening time [s], 0 for instant opening
   */
  public void setValveOpeningTime(double time) {
    this.valveOpeningTime = time;
  }

  /**
   * Sets the calculation type.
   *
   * @param type Calculation type
   */
  public void setCalculationType(CalculationType type) {
    this.calculationType = type;
  }

  /**
   * Sets the heat transfer type.
   *
   * @param type Heat transfer type
   */
  public void setHeatTransferType(HeatTransferType type) {
    this.heatTransferType = type;
  }

  /**
   * Sets the flow direction.
   *
   * @param direction Flow direction
   */
  public void setFlowDirection(FlowDirection direction) {
    this.flowDirection = direction;
  }

  /**
   * Sets a fixed mass flow rate, overriding the orifice-based calculation.
   *
   * <p>
   * When set, the specified mass flow rate is used instead of computing flow from pressure difference across an
   * orifice. The sign convention is handled automatically based on the flow direction.
   * </p>
   *
   * @param rate Mass flow rate [kg/s] (positive value)
   */
  public void setFixedMassFlowRate(double rate) {
    this.fixedMassFlowRate = Math.abs(rate);
    this.useFixedFlowRate = true;
  }

  /**
   * Sets a fixed volumetric flow rate at standard conditions, overriding the orifice calculation.
   *
   * <p>
   * The volumetric rate at standard conditions is converted to mass flow rate using the standard gas density derived
   * from the fluid molar mass and ideal gas law at 15 deg C, 1 atm.
   * </p>
   *
   * @param rate Volumetric flow rate (positive value)
   * @param unit Unit string, e.g. "Sm3/day", "Sm3/hr", "Sm3/sec"
   */
  public void setFixedVolumetricFlowRate(double rate, String unit) {
    double rateSm3PerSec;
    if (unit.equalsIgnoreCase("Sm3/day")) {
      rateSm3PerSec = rate / 86400.0;
    } else if (unit.equalsIgnoreCase("Sm3/hr")) {
      rateSm3PerSec = rate / 3600.0;
    } else if (unit.equalsIgnoreCase("Sm3/sec") || unit.equalsIgnoreCase("Sm3/s")) {
      rateSm3PerSec = rate;
    } else {
      throw new IllegalArgumentException(
          "Unknown volumetric flow unit: " + unit + ". Use Sm3/day, Sm3/hr, or Sm3/sec.");
    }
    // Standard conditions: 15 deg C (288.15 K), 1 atm (101325 Pa)
    // rho_std = P * MW / (Z * R * T) where Z ~ 1.0 for ideal gas at std conditions
    double molarMass = thermoSystem.getMolarMass(); // kg/mol
    double rhoStd = 101325.0 * molarMass / (8.314 * 288.15); // kg/m3 at std
    this.fixedMassFlowRate = rateSm3PerSec * rhoStd;
    this.useFixedFlowRate = true;
  }

  /**
   * Clears the fixed flow rate setting, reverting to orifice-based flow calculation.
   */
  public void clearFixedFlowRate() {
    this.useFixedFlowRate = false;
    this.fixedMassFlowRate = 0.0;
  }

  /**
   * Sets the inlet gas temperature for filling operations.
   *
   * <p>
   * During filling, incoming gas enters at this temperature. The energy balance uses the enthalpy of the incoming gas
   * at the inlet temperature and vessel pressure. If not set, the vessel gas temperature is used (less accurate).
   * </p>
   *
   * @param temperature Inlet temperature [K]
   */
  public void setInletTemperature(double temperature) {
    this.inletTemperature = temperature;
  }

  /**
   * Sets the inlet gas temperature for filling operations.
   *
   * @param temperature Inlet temperature
   * @param unit Temperature unit ("K", "C")
   */
  public void setInletTemperature(double temperature, String unit) {
    if (unit.equalsIgnoreCase("C") || unit.equalsIgnoreCase("Celsius")) {
      this.inletTemperature = temperature + 273.15;
    } else {
      this.inletTemperature = temperature;
    }
  }

  /**
   * Sets the target pressure for stopping the simulation.
   *
   * <p>
   * For filling: simulation stops when vessel pressure reaches or exceeds the target. For discharge: simulation stops
   * when vessel pressure drops to or below the target.
   * </p>
   *
   * @param pressure Target pressure [bar]
   */
  public void setTargetPressure(double pressure) {
    this.targetPressure = pressure * 1e5; // Convert bar to Pa
    this.targetPressureReached = false;
  }

  /**
   * Returns whether the target pressure has been reached.
   *
   * @return true if target pressure was reached
   */
  public boolean isTargetPressureReached() {
    return targetPressureReached;
  }

  /**
   * Enables or disables automatic calculation of external heat transfer coefficient.
   *
   * <p>
   * When enabled, the external HTC is calculated using Churchill-Chu natural convection correlation for a vertical or
   * horizontal cylinder, based on the outer wall temperature and ambient air properties. When disabled, the fixed value
   * from {@link #setExternalHeatTransferCoefficient(double)} is used.
   * </p>
   *
   * @param calculate true to enable automatic calculation
   */
  public void setCalculateExternalHTC(boolean calculate) {
    this.calculateExternalHTC = calculate;
  }

  /**
   * Sets a fixed overall heat transfer coefficient.
   *
   * @param u U-value [W/(m²*K)]
   */
  public void setFixedU(double u) {
    this.fixedU = u;
    this.heatTransferType = HeatTransferType.FIXED_U;
  }

  /**
   * Sets a fixed internal (gas-side) heat transfer coefficient.
   *
   * <p>
   * When set (non-NaN), this value overrides the Churchill-Chu / mixed-convection correlation in CALCULATED and
   * TRANSIENT_WALL modes. Use with TRANSIENT_WALL to keep transient wall conduction while fixing the internal film
   * coefficient.
   * </p>
   *
   * @param h Internal film coefficient [W/(m2*K)], or NaN to auto-calculate
   */
  public void setFixedInternalHTC(double h) {
    this.fixedInternalHTC = h;
  }

  /**
   * Sets a fixed heat rate.
   *
   * @param q Heat rate [W] (positive = heat into vessel)
   */
  public void setFixedQ(double q) {
    this.fixedQ = q;
    this.heatTransferType = HeatTransferType.FIXED_Q;
  }

  /**
   * Gets the current vessel pressure.
   *
   * @return Pressure [Pa]
   */
  @Override
  public double getPressure() {
    return thermoSystem.getPressure() * 1e5; // bar to Pa
  }

  /**
   * Gets the current vessel pressure in specified unit.
   *
   * @param unit Pressure unit ("Pa", "bar", "bara", "barg", "psi")
   * @return Pressure in specified unit
   */
  @Override
  public double getPressure(String unit) {
    double pPa = getPressure();
    switch (unit.toLowerCase()) {
    case "bar":
    case "bara":
      return pPa / 1e5;
    case "barg":
      return pPa / 1e5 - 1.01325;
    case "psi":
      return pPa / 6894.76;
    default:
      return pPa;
    }
  }

  /**
   * Gets the current fluid temperature.
   *
   * @return Temperature [K]
   */
  @Override
  public double getTemperature() {
    return thermoSystem.getTemperature();
  }

  /**
   * Gets the current fluid temperature in specified unit.
   *
   * @param unit Temperature unit ("K", "C", "F")
   * @return Temperature in specified unit
   */
  @Override
  public double getTemperature(String unit) {
    double tK = getTemperature();
    switch (unit.toUpperCase()) {
    case "C":
      return tK - 273.15;
    case "F":
      return (tK - 273.15) * 9.0 / 5.0 + 32.0;
    default:
      return tK;
    }
  }

  /**
   * Gets the current wall temperature.
   *
   * @return Wall temperature [K]
   */
  public double getWallTemperature() {
    if (heatTransferType == HeatTransferType.TRANSIENT_WALL && wallModel != null) {
      return wallModel.getInnerWallTemperature();
    }
    return wallTemperature;
  }

  /**
   * Sets the initial wall temperature and re-initializes the wall model. Use this method to chain consecutive
   * simulations (e.g. filling &rarr; transport &rarr; emptying) where the wall temperature at the start of one phase
   * equals the wall temperature at the end of the previous phase.
   *
   * @param temperatureK Initial wall temperature [K]
   */
  public void setInitialWallTemperature(double temperatureK) {
    this.wallTemperature = temperatureK;
    this.gasWallTemperature = temperatureK;
    this.liquidWallTemperature = temperatureK;
    initializeWallModel();
  }

  /**
   * Returns the current inventory. Read it after {@link #run(UUID)} for the initialized mass and after
   * {@link #runSimulation(double, double)} for the remaining mass. The first entry of
   * {@link SimulationResult#getMass()} retains the mass at the start of that simulation.
   *
   * @return current vessel mass in kg
   */
  public double getMass() {
    return thermoSystem.getTotalNumberOfMoles() * thermoSystem.getMolarMass();
  }

  /**
   * Gets the current density.
   *
   * @return Density [kg/m³]
   */
  public double getDensity() {
    return getMass() / volume;
  }

  /**
   * Gets the outlet stream.
   *
   * <p>
   * The outlet stream represents the gas leaving the vessel through the orifice. It can be connected to downstream
   * equipment like a Flare or Mixer (flare header).
   * </p>
   *
   * <p>
   * Example integration with flare system:
   *
   * <pre>
   * VesselDepressurization vessel = new VesselDepressurization("Tank", feed);
   * vessel.run();
   *
   * // Connect to flare
   * Flare flare = new Flare("Emergency Flare", vessel.getOutletStream());
   * flare.setFlameHeight(50.0);
   *
   * // Or connect via flare header
   * Mixer flareHeader = new Mixer("Flare Header");
   * flareHeader.addStream(vessel.getOutletStream());
   * Flare flare = new Flare("Flare", flareHeader.getOutletStream());
   * </pre>
   *
   * @return Outlet stream with current discharge conditions
   */
  public StreamInterface getOutletStream() {
    return outletStream;
  }

  /**
   * Gets the current mass discharge rate.
   *
   * <p>
   * This is the instantaneous mass flow rate through the orifice, useful for flare capacity checks and header sizing.
   * </p>
   *
   * @param unit Flow rate unit ("kg/s", "kg/hr", "kg/min")
   * @return Mass discharge rate in specified unit
   */
  public double getDischargeRate(String unit) {
    double mdot = massFlowHistory.isEmpty() ? 0.0 : massFlowHistory.get(massFlowHistory.size() - 1);
    switch (unit.toLowerCase()) {
    case "kg/hr":
      return mdot * 3600.0;
    case "kg/min":
      return mdot * 60.0;
    case "kg/s":
    default:
      return mdot;
    }
  }

  /**
   * Gets the peak mass discharge rate from simulation history.
   *
   * <p>
   * This is critical for flare header sizing - the maximum flow rate determines the required capacity.
   * </p>
   *
   * @param unit Flow rate unit ("kg/s", "kg/hr", "kg/min")
   * @return Peak mass discharge rate in specified unit
   */
  public double getPeakDischargeRate(String unit) {
    double peakMdot = massFlowHistory.stream().max(Double::compare).orElse(0.0);
    switch (unit.toLowerCase()) {
    case "kg/hr":
      return peakMdot * 3600.0;
    case "kg/min":
      return peakMdot * 60.0;
    case "kg/s":
    default:
      return peakMdot;
    }
  }

  /**
   * Gets the total mass discharged from simulation history.
   *
   * @param unit Mass unit ("kg", "tonnes")
   * @return Total mass discharged
   */
  public double getTotalMassDischarged(String unit) {
    if (massHistory.isEmpty()) {
      return 0.0;
    }
    double totalKg = massHistory.get(0) - massHistory.get(massHistory.size() - 1);
    switch (unit.toLowerCase()) {
    case "tonnes":
      return totalKg / 1000.0;
    case "kg":
    default:
      return totalKg;
    }
  }

  /**
   * Gets the time to reach a target pressure.
   *
   * <p>
   * Useful for blowdown time calculations per API 521.
   * </p>
   *
   * @param targetPressure Target pressure [bar]
   * @return Time to reach target pressure [s], or -1 if not reached
   */
  public double getTimeToReachPressure(double targetPressure) {
    double targetPa = targetPressure * 1e5;
    for (int i = 0; i < pressureHistory.size(); i++) {
      if (pressureHistory.get(i) <= targetPa) {
        return timeHistory.get(i);
      }
    }
    return -1.0; // Not reached
  }

  /**
   * Gets the minimum temperature reached during blowdown.
   *
   * <p>
   * Critical for MDMT (Minimum Design Metal Temperature) assessment.
   * </p>
   *
   * @param unit Temperature unit ("K", "C")
   * @return Minimum temperature reached
   */
  public double getMinimumTemperatureReached(String unit) {
    double minK = temperatureHistory.stream().min(Double::compare).orElse(0.0);
    if ("C".equalsIgnoreCase(unit)) {
      return minK - 273.15;
    }
    return minK;
  }

  /**
   * Gets the minimum wall temperature reached during blowdown.
   *
   * <p>
   * Critical for MDMT assessment - wall temperature may be limiting for brittle fracture.
   * </p>
   *
   * @param unit Temperature unit ("K", "C")
   * @return Minimum wall temperature reached
   */
  public double getMinimumWallTemperatureReached(String unit) {
    double minK = wallTemperatureHistory.stream().min(Double::compare).orElse(0.0);
    if (twoPhaseHeatTransfer && !liquidWallTemperatureHistory.isEmpty()) {
      double minLiqWall = liquidWallTemperatureHistory.stream().min(Double::compare).orElse(0.0);
      minK = Math.min(minK, minLiqWall);
    }
    if ("C".equalsIgnoreCase(unit)) {
      return minK - 273.15;
    }
    return minK;
  }

  /**
   * Gets the time history.
   *
   * @return List of time values [s]
   */
  public List<Double> getTimeHistory() {
    return timeHistory;
  }

  /**
   * Gets the pressure history.
   *
   * @return List of pressure values [Pa]
   */
  public List<Double> getPressureHistory() {
    return pressureHistory;
  }

  /**
   * Gets the temperature history.
   *
   * @return List of temperature values [K]
   */
  public List<Double> getTemperatureHistory() {
    return temperatureHistory;
  }

  /**
   * Gets the mass history.
   *
   * @return List of mass values [kg]
   */
  public List<Double> getMassHistory() {
    return massHistory;
  }

  /**
   * Clears the history arrays.
   */
  public void clearHistory() {
    timeHistory.clear();
    pressureHistory.clear();
    temperatureHistory.clear();
    massHistory.clear();
    wallTemperatureHistory.clear();
    massFlowHistory.clear();
    heatRateHistory.clear();
    gasWallTemperatureHistory.clear();
    liquidWallTemperatureHistory.clear();
    liquidLevelHistory.clear();
    currentTime = 0.0;
  }

  /**
   * Calculates the mass flow rate through the orifice.
   *
   * @return Mass flow rate [kg/s] (positive for discharge)
   */
  private double calculateMassFlowRate() {
    // IDLE mode: no mass flow, only heat exchange with ambient
    if (flowDirection == FlowDirection.IDLE) {
      return 0.0;
    }

    // If a fixed flow rate is specified, use it directly
    if (useFixedFlowRate) {
      return (flowDirection == FlowDirection.DISCHARGE) ? fixedMassFlowRate : -fixedMassFlowRate;
    }

    double P1 = thermoSystem.getPressure() * 1e5; // Pa
    double P2 = backPressure; // Pa
    double T = thermoSystem.getTemperature();
    double Z = thermoSystem.getZ();
    double MW = thermoSystem.getMolarMass(); // kg/mol
    double gamma = thermoSystem.getGamma(); // Cp/Cv
    int ventPhase = ventedGasPhaseIndex();
    if (ventPhase >= 0) {
      neqsim.thermo.phase.PhaseInterface gas = thermoSystem.getPhase(ventPhase);
      Z = gas.getZ();
      MW = gas.getMolarMass();
      gamma = gas.getGamma();
    }

    // No flow if pressure difference is negligible
    if (Math.abs(P1 - P2) < 1.0) {
      return 0.0;
    }

    double pUpstream, pDownstream;
    if (flowDirection == FlowDirection.DISCHARGE) {
      pUpstream = P1;
      pDownstream = P2;
    } else {
      pUpstream = P2;
      pDownstream = P1;
    }

    // No flow if upstream <= downstream
    if (pUpstream <= pDownstream) {
      return 0.0;
    }

    // Critical pressure ratio
    double criticalRatio = Math.pow(2.0 / (gamma + 1.0), gamma / (gamma - 1.0));
    double pressureRatio = pDownstream / pUpstream;

    double orificeArea = Math.PI * orificeDiameter * orificeDiameter / 4.0;
    double massFlowRate;

    // Gas constant R = 8.314 J/(mol·K) - MW is in kg/mol from NeqSim
    double R = 8.314; // J/(mol·K)

    if (pressureRatio <= criticalRatio) {
      // Choked (sonic) flow
      double factor = Math.sqrt(gamma * (2.0 / (gamma + 1.0)) * Math.pow(2.0 / (gamma + 1.0), 2.0 / (gamma - 1.0)));
      massFlowRate = dischargeCoefficient * orificeArea * pUpstream * Math.sqrt(MW / (Z * R * T)) * factor;
    } else {
      // Subsonic flow
      double factor = Math.sqrt(2.0 * gamma / (gamma - 1.0)
          * (Math.pow(pressureRatio, 2.0 / gamma) - Math.pow(pressureRatio, (gamma + 1.0) / gamma)));
      massFlowRate = dischargeCoefficient * orificeArea * pUpstream * Math.sqrt(MW / (Z * R * T)) * factor;
    }

    // Apply valve opening dynamics (if opening time is specified)
    if (valveOpeningTime > 0 && currentTime < valveOpeningTime) {
      // Linear ramp from 0 to full opening
      valveOpeningFraction = currentTime / valveOpeningTime;
      massFlowRate *= valveOpeningFraction;
    } else {
      valveOpeningFraction = 1.0;
    }

    return (flowDirection == FlowDirection.DISCHARGE) ? massFlowRate : -massFlowRate;
  }

  /**
   * Computes the volumetric thermal expansion coefficient from the equation of state.
   *
   * <p>
   * The real-gas thermal expansion coefficient is defined as:
   * </p>
   *
   * <pre>
   * beta = -(1 / rho) * (drho / dT)_P
   * </pre>
   *
   * <p>
   * At high pressures this can deviate significantly from the ideal-gas value 1/T, which directly affects the Grashof
   * number used in natural-convection correlations.
   * </p>
   *
   * @param phase The thermodynamic phase to evaluate
   * @param density Phase density [kg/m^3]
   * @param temperatureK Phase temperature [K]
   * @return Thermal expansion coefficient [1/K], falls back to 1/T if EoS derivative is unavailable
   */
  private double computeThermalExpansionCoeff(neqsim.thermo.phase.PhaseInterface phase, double density,
      double temperatureK) {
    try {
      double drhodT = phase.getdrhodT(); // kg/(m^3 * K)
      if (Double.isFinite(drhodT) && density > 0.0) {
        double beta = -drhodT / density;
        // Sanity: beta should be positive for normal fluids and not excessively large
        if (beta > 0.0 && beta < 1.0) {
          return beta;
        }
      }
    } catch (Exception e) {
      // EoS derivative not available; use ideal-gas approximation
    }
    return 1.0 / temperatureK;
  }

  /**
   * Calculates the internal heat transfer coefficient.
   *
   * @return Internal film coefficient [W/(m²*K)]
   */
  private double calculateInternalHeatTransferCoeff() {
    if (heatTransferType == HeatTransferType.ADIABATIC) {
      return 0.0;
    }
    if (!Double.isNaN(fixedInternalHTC)) {
      return fixedInternalHTC;
    }

    double L = (orientation == VesselOrientation.VERTICAL) ? vesselLength : vesselDiameter;
    double Twall = getWallTemperature();
    double Tfluid = thermoSystem.getTemperature();

    // Guard against non-physical temperatures from flash convergence issues
    if (Twall <= 0.0 || Tfluid <= 0.0 || !Double.isFinite(Twall) || !Double.isFinite(Tfluid)) {
      return 5.0; // Reasonable fallback [W/(m2*K)]
    }

    // Get fluid properties
    double k, Cp, mu, rho;
    try {
      // Assuming gas phase dominates
      k = thermoSystem.getPhase(0).getThermalConductivity();
      Cp = thermoSystem.getPhase(0).getCp() / thermoSystem.getPhase(0).getNumberOfMolesInPhase()
          / thermoSystem.getPhase(0).getMolarMass(); // J/(kg*K)
      mu = thermoSystem.getPhase(0).getViscosity();
      rho = thermoSystem.getPhase(0).getDensity("kg/m3");
    } catch (Exception e) {
      // Fallback to typical gas values
      k = 0.02;
      Cp = 1000.0;
      mu = 1e-5;
      rho = 10.0;
    }

    // Guard against non-physical fluid properties
    if (k <= 0.0 || mu <= 0.0 || rho <= 0.0 || !Double.isFinite(k) || !Double.isFinite(mu) || !Double.isFinite(rho)) {
      return 5.0;
    }

    boolean isVertical = (orientation == VesselOrientation.VERTICAL);

    // Compute real-gas thermal expansion coefficient: beta = -(1/rho)*(drho/dT)_P
    double beta = computeThermalExpansionCoeff(thermoSystem.getPhase(0), rho, Tfluid);

    // Maximum physically reasonable HTC for gas [W/(m2*K)]
    double maxGasHtc = 500.0;

    try {
      double h;
      if (flowDirection == FlowDirection.FILLING) {
        double massFlowRate = Math.abs(calculateMassFlowRate());
        h = VesselHeatTransferCalculator.calculateMixedConvectionCoefficient(L, Twall, Tfluid, massFlowRate,
            orificeDiameter, vesselDiameter, k, Cp, mu, rho, isVertical, beta);
      } else {
        // During discharge the outflow jet creates internal circulation
        double massFlowRate = Math.abs(calculateMassFlowRate());
        h = VesselHeatTransferCalculator.calculateDischargeConvectionCoefficient(L, Twall, Tfluid, massFlowRate,
            orificeDiameter, vesselDiameter, k, Cp, mu, rho, isVertical, beta);
      }
      return Math.min(h, maxGasHtc);
    } catch (Exception e) {
      logger.warn("Internal HTC calculation failed, using fallback: " + e.getMessage());
      return 5.0; // Reasonable fallback [W/(m2*K)]
    }
  }

  /**
   * Calculates the gas phase heat transfer coefficient.
   *
   * @return Gas phase film coefficient [W/(m²*K)]
   */
  private double calculateGasHeatTransferCoeff() {
    if (heatTransferType == HeatTransferType.ADIABATIC) {
      return 0.0;
    }

    double L = (orientation == VesselOrientation.VERTICAL) ? vesselLength : vesselDiameter;
    double Twall = twoPhaseHeatTransfer ? gasWallTemperature : getWallTemperature();
    double Tfluid = thermoSystem.getTemperature();

    // Guard against non-physical temperatures
    if (Twall <= 0.0 || Tfluid <= 0.0 || !Double.isFinite(Twall) || !Double.isFinite(Tfluid)) {
      return 5.0;
    }

    // Get gas phase properties
    double k = 0.02, Cp = 1000.0, mu = 1e-5, rho = 10.0;
    try {
      for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
        if (thermoSystem.getPhase(i).getType().equals(neqsim.thermo.phase.PhaseType.GAS)) {
          k = thermoSystem.getPhase(i).getThermalConductivity();
          Cp = thermoSystem.getPhase(i).getCp() / thermoSystem.getPhase(i).getNumberOfMolesInPhase()
              / thermoSystem.getPhase(i).getMolarMass(); // J/(kg*K)
          mu = thermoSystem.getPhase(i).getViscosity();
          rho = thermoSystem.getPhase(i).getDensity("kg/m3");
          break;
        }
      }
    } catch (Exception e) {
      // Use fallback values
    }

    // Guard against non-physical fluid properties
    if (k <= 0.0 || mu <= 0.0 || rho <= 0.0 || !Double.isFinite(k) || !Double.isFinite(mu) || !Double.isFinite(rho)) {
      return 5.0;
    }

    boolean isVertical = (orientation == VesselOrientation.VERTICAL);

    // Compute real-gas thermal expansion coefficient from gas phase
    double beta = 1.0 / Tfluid; // default ideal-gas fallback
    try {
      for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
        if (thermoSystem.getPhase(i).getType().equals(neqsim.thermo.phase.PhaseType.GAS)) {
          beta = computeThermalExpansionCoeff(thermoSystem.getPhase(i), rho, Tfluid);
          break;
        }
      }
    } catch (Exception e) {
      // Keep ideal-gas fallback
    }

    // Maximum physically reasonable HTC for gas [W/(m2*K)]
    double maxGasHtc = 500.0;

    try {
      double h;
      if (flowDirection == FlowDirection.FILLING) {
        double massFlowRate = Math.abs(calculateMassFlowRate());
        h = VesselHeatTransferCalculator.calculateMixedConvectionCoefficient(L, Twall, Tfluid, massFlowRate,
            orificeDiameter, vesselDiameter, k, Cp, mu, rho, isVertical, beta);
      } else {
        double massFlowRate = Math.abs(calculateMassFlowRate());
        h = VesselHeatTransferCalculator.calculateDischargeConvectionCoefficient(L, Twall, Tfluid, massFlowRate,
            orificeDiameter, vesselDiameter, k, Cp, mu, rho, isVertical, beta);
      }
      return Math.min(h, maxGasHtc);
    } catch (Exception e) {
      logger.warn("Gas HTC calculation failed, using fallback: " + e.getMessage());
      return 5.0;
    }
  }

  /**
   * Calculates the liquid phase heat transfer coefficient.
   *
   * <p>
   * Uses natural convection or nucleate boiling correlation depending on wall superheat.
   * </p>
   *
   * @return Liquid phase film coefficient [W/(m²*K)]
   */
  private double calculateLiquidHeatTransferCoeff() {
    if (heatTransferType == HeatTransferType.ADIABATIC) {
      return 0.0;
    }

    double L = (orientation == VesselOrientation.VERTICAL) ? vesselLength * calculateLiquidLevel() : vesselDiameter;
    if (L <= 0.01) {
      L = 0.01; // Minimum characteristic length
    }
    double Twall = twoPhaseHeatTransfer ? liquidWallTemperature : getWallTemperature();
    double Tfluid = thermoSystem.getTemperature();

    double satTemp = Tfluid; // Assume at saturation for two-phase

    // Liquid properties: mass-weighted over every non-gas phase, so a vessel with both oil and water uses the
    // combined liquid pool rather than whichever liquid phase happens to be listed first.
    double[] props = getLiquidPoolProperties();
    double k = props[0];
    double Cp = props[1];
    double mu = props[2];
    double rho = props[3];

    boolean isVertical = (orientation == VesselOrientation.VERTICAL);

    try {
      // Check for boiling conditions (wall above saturation)
      if (Twall > satTemp + 1.0) {
        // Use wetted wall correlation (includes boiling)
        return VesselHeatTransferCalculator.calculateWettedWallFilmCoefficient(Twall, Tfluid, satTemp, L, k, Cp, mu,
            rho, isVertical);
      }
      // Use natural convection for liquid
      return VesselHeatTransferCalculator.calculateInternalFilmCoefficient(L, Twall, Tfluid, k, Cp, mu, rho,
          isVertical);
    } catch (RuntimeException e) {
      logger.warn("Liquid HTC calculation failed, using fallback {} W/(m2*K): {}", LIQUID_HTC_FALLBACK, e.getMessage());
      return LIQUID_HTC_FALLBACK;
    }
  }

  /**
   * Returns the mass-weighted transport and caloric properties of the liquid pool (all non-gas phases).
   *
   * <p>
   * Any property that is missing, zero or not finite falls back to a typical hydrocarbon-liquid value (k = 0.1 W/(m*K),
   * Cp = 2000 J/(kg*K), mu = 1e-3 Pa*s, rho = 500 kg/m3) so that a heat transfer coefficient can always be computed.
   * </p>
   *
   * @return array {thermal conductivity [W/(m*K)], Cp [J/(kg*K)], viscosity [Pa*s], density [kg/m3]}
   */
  private double[] getLiquidPoolProperties() {
    double[] fallback = {0.1, 2000.0, 1e-3, 500.0};
    double[] sum = new double[4];
    double totalMass = 0.0;
    try {
      for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
        neqsim.thermo.phase.PhaseInterface phase = thermoSystem.getPhase(i);
        if (phase.getType().equals(neqsim.thermo.phase.PhaseType.GAS)) {
          continue;
        }
        double mass = phase.getNumberOfMolesInPhase() * phase.getMolarMass();
        if (!(mass > 0.0)) {
          continue;
        }
        double conductivity = phase.getThermalConductivity();
        double specificHeat = phase.getCp() / mass;
        double viscosity = phase.getViscosity();
        double density = phase.getDensity("kg/m3");
        double[] values = {conductivity, specificHeat, viscosity, density};
        for (int j = 0; j < 4; j++) {
          if (!(values[j] > 0.0) || !Double.isFinite(values[j])) {
            values[j] = fallback[j];
          }
          sum[j] += mass * values[j];
        }
        totalMass += mass;
      }
    } catch (RuntimeException e) {
      logger.debug("Liquid property lookup failed, using fallback values: {}", e.getMessage());
      return fallback;
    }
    if (!(totalMass > 0.0)) {
      return fallback;
    }
    for (int j = 0; j < 4; j++) {
      sum[j] /= totalMass;
    }
    return sum;
  }

  /**
   * Recomputes the transport properties (viscosity, thermal conductivity, density) of every phase.
   *
   * <p>
   * The transient step only re-initialises the thermodynamics. Without this call the film-coefficient correlations read
   * viscosities and conductivities left over from an earlier state, or zero for a phase that has just appeared.
   * </p>
   */
  private void refreshTransportProperties() {
    try {
      thermoSystem.initPhysicalProperties();
    } catch (RuntimeException e) {
      logger.debug("Transport property update failed, keeping previous values: {}", e.getMessage());
    }
  }

  /**
   * Calculates the specific enthalpy of the incoming gas during filling.
   *
   * <p>
   * If an inlet temperature is set, the enthalpy is computed at the inlet temperature and the current vessel pressure
   * using a clone of the feed fluid. Otherwise, the vessel gas enthalpy is used as a fallback.
   * </p>
   *
   * @return Specific enthalpy of incoming gas [J/kg]
   */
  private double calculateInletSpecificEnthalpy() {
    if (!Double.isNaN(inletTemperature) && inletFluid != null) {
      try {
        SystemInterface inletCalc = inletFluid.clone();
        inletCalc.setTemperature(inletTemperature);
        inletCalc.setPressure(thermoSystem.getPressure());
        inletCalc.init(0);
        inletCalc.init(1);
        ThermodynamicOperations opsInlet = new ThermodynamicOperations(inletCalc);
        opsInlet.TPflash();
        inletCalc.init(3);
        inletCalc.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
        double inletH = inletCalc.getEnthalpy(); // J
        double inletMass = inletCalc.getTotalNumberOfMoles() * inletCalc.getMolarMass(); // kg
        return inletH / inletMass; // J/kg
      } catch (Exception e) {
        logger.warn(
            "Failed to compute inlet enthalpy at inlet temperature, " + "using vessel gas enthalpy: " + e.getMessage());
      }
    }
    // Fallback: use vessel gas specific enthalpy
    double mass = thermoSystem.getTotalNumberOfMoles() * thermoSystem.getMolarMass();
    if (mass > 0.0) {
      return thermoSystem.getEnthalpy() / mass;
    }
    return 0.0;
  }

  /**
   * Calculates the external heat transfer coefficient using natural convection correlations.
   *
   * <p>
   * Uses Churchill-Chu correlation for natural convection on a vertical or horizontal cylinder in still air. Air
   * properties are evaluated at the film temperature (average of outer wall and ambient temperatures).
   * </p>
   *
   * @return External heat transfer coefficient [W/(m2*K)]
   */
  private double calculateExternalHeatTransferCoefficient() {
    if (!calculateExternalHTC) {
      return externalHeatTransferCoeff;
    }

    double Twall_outer;
    if (wallModel != null && heatTransferType == HeatTransferType.TRANSIENT_WALL) {
      Twall_outer = wallModel.getOuterWallTemperature();
    } else {
      Twall_outer = wallTemperature;
    }

    // Guard against non-physical wall temperatures
    if (Twall_outer <= 0.0 || !Double.isFinite(Twall_outer) || ambientTemperature <= 0.0) {
      return 5.0; // Reasonable fallback for external natural convection
    }

    double deltaT = Math.abs(Twall_outer - ambientTemperature);
    if (deltaT < 0.1) {
      return 3.0; // Minimum natural convection in still air
    }

    double Tfilm = (Twall_outer + ambientTemperature) / 2.0;

    // Air properties at film temperature (approximate correlations)
    // Density from ideal gas law at 1 atm
    double rhoAir = 101325.0 * 0.0289 / (8.314 * Tfilm); // kg/m3
    // Dynamic viscosity (Sutherland's law approximation)
    double muAir = 1.716e-5 * Math.pow(Tfilm / 273.15, 1.5) * (273.15 + 110.4) / (Tfilm + 110.4);
    // Thermal conductivity of air
    double kAir = 0.0241 * Math.pow(Tfilm / 273.15, 0.81);
    // Specific heat of air
    double CpAir = 1005.0; // J/(kg*K), roughly constant
    // Thermal expansion coefficient (ideal gas)
    double beta = 1.0 / Tfilm;

    double L = (orientation == VesselOrientation.VERTICAL) ? vesselLength : vesselDiameter;
    boolean isVertical = (orientation == VesselOrientation.VERTICAL);

    double nuAir = muAir / rhoAir; // kinematic viscosity [m2/s]
    double Pr = VesselHeatTransferCalculator.calculatePrandtlNumber(CpAir, muAir, kAir);
    double Gr = VesselHeatTransferCalculator.calculateGrashofNumber(L, ambientTemperature, Twall_outer, beta, nuAir);
    double Ra = VesselHeatTransferCalculator.calculateRayleighNumber(Gr, Pr);

    double Nu;
    if (isVertical) {
      Nu = VesselHeatTransferCalculator.calculateNusseltVerticalSurface(Ra, Pr);
    } else {
      Nu = VesselHeatTransferCalculator.calculateNusseltHorizontalCylinder(Ra, Pr);
    }

    double hExt = Nu * kAir / L;
    // Clamp to reasonable range
    return Math.max(2.0, Math.min(hExt, 50.0));
  }

  /**
   * Checks that a flash gave the vessel volume and the wanted energy.
   *
   * @param internalEnergy wanted internal energy in J
   * @throws IllegalStateException if the volume or the energy is wrong
   */
  private void checkVolumeAndEnergy(double internalEnergy) {
    double energyScale = Math.max(Math.abs(internalEnergy), thermoSystem.getTotalNumberOfMoles()
        * neqsim.thermo.ThermodynamicConstantsInterface.R * thermoSystem.getTemperature());
    double volumeError = Math.abs(thermoSystem.getVolume("m3") - volume) / volume;
    double energyError = Math.abs(thermoSystem.getInternalEnergy() - internalEnergy) / energyScale;
    if (!(volumeError <= STATE_TOLERANCE) || !(energyError <= STATE_TOLERANCE)) {
      throw new IllegalStateException(
          "relative error " + volumeError + " in vessel volume and " + energyError + " in internal energy");
    }
  }

  /**
   * Checks that a flash gave the vessel volume and the wanted entropy.
   *
   * @param entropy wanted entropy in J/K
   * @throws IllegalStateException if the volume or the entropy is wrong
   */
  private void checkVolumeAndEntropy(double entropy) {
    double entropyScale = Math.max(Math.abs(entropy),
        thermoSystem.getTotalNumberOfMoles() * neqsim.thermo.ThermodynamicConstantsInterface.R);
    double volumeError = Math.abs(thermoSystem.getVolume("m3") - volume) / volume;
    double entropyError = Math.abs(thermoSystem.getEntropy() - entropy) / entropyScale;
    if (!(volumeError <= STATE_TOLERANCE) || !(entropyError <= STATE_TOLERANCE)) {
      throw new IllegalStateException(
          "relative error " + volumeError + " in vessel volume and " + entropyError + " in entropy");
    }
  }

  /**
   * Returns the number of time steps where the new vessel state could not be solved.
   *
   * <p>
   * The simulation continues from an approximate state after such a step. The pressures after it, and any
   * depressurization time read from them, should not be used. The count starts at zero in {@link #run(UUID)}.
   * </p>
   *
   * @return number of failed steps, 0 for a reliable simulation
   */
  public int getFailedFlashSteps() {
    return failedFlashSteps;
  }

  /**
   * Calculates the heat transfer rate to the fluid.
   *
   * @return Heat rate [W] (positive = heat into fluid)
   */
  private double calculateHeatRate() {
    // Update external HTC if auto-calculation is enabled
    calculateExternalHeatTransferCoefficient();

    double Q = 0.0;

    switch (heatTransferType) {
    case ADIABATIC:
      Q = 0.0;
      break;
    case FIXED_Q:
      Q = fixedQ;
      break;
    case FIXED_U:
      double area = getWallArea();
      Q = fixedU * area * (ambientTemperature - thermoSystem.getTemperature());
      break;
    case CALCULATED:
    case TRANSIENT_WALL:
      refreshTransportProperties();
      if (twoPhaseHeatTransfer && thermoSystem.getNumberOfPhases() > 1) {
        Q = calculateTwoPhaseHeatRate();
      } else {
        double hInner = calculateInternalHeatTransferCoeff();
        double wallArea = getWallArea();
        double Twall = getWallTemperature();
        Q = hInner * wallArea * (Twall - thermoSystem.getTemperature());
      }
      break;
    default:
      Q = 0.0;
    }

    // Add fire heat input if fire case is enabled (API 521)
    // Only for CONSTANT_FLUX mode (legacy). STEFAN_BOLTZMANN mode routes heat through the wall.
    if (fireCase && fireHeatFlux > 0 && fireModelType != FireModelType.STEFAN_BOLTZMANN) {
      double fireHeat = fireHeatFlux * wetSurfaceFraction * getWallArea();
      Q += fireHeat;
    }

    return Q;
  }

  /**
   * Calculates heat transfer rate for two-phase conditions.
   *
   * <p>
   * Computes separate heat transfer rates for the gas-wetted and liquid-wetted wall areas, using appropriate
   * correlations for each phase.
   * </p>
   *
   * @return Total heat rate [W] (positive = heat into fluid)
   */
  private double calculateTwoPhaseHeatRate() {
    double Tfluid = thermoSystem.getTemperature();

    // Heat from gas-wetted wall
    double hGas = calculateGasHeatTransferCoeff();
    double gasArea = getUnwettedWallArea();
    double TwallGas = twoPhaseHeatTransfer ? gasWallTemperature : getWallTemperature();
    double Qgas = hGas * gasArea * (TwallGas - Tfluid);

    // Heat from liquid-wetted wall
    double hLiquid = calculateLiquidHeatTransferCoeff();
    double liquidArea = getWettedWallArea();
    double TwallLiquid = twoPhaseHeatTransfer ? liquidWallTemperature : getWallTemperature();
    double Qliquid = hLiquid * liquidArea * (TwallLiquid - Tfluid);

    return Qgas + Qliquid;
  }

  /**
   * Gets the total inner wall surface area.
   *
   * @return Wall area [m²]
   */
  private double getWallArea() {
    // Cylindrical vessel with hemispherical ends
    // Cylinder lateral area = pi * D * L
    // Two hemispheres = one complete sphere = pi * D^2
    double cylinderArea = Math.PI * vesselDiameter * vesselLength;
    double hemisphereArea = Math.PI * vesselDiameter * vesselDiameter;
    return cylinderArea + hemisphereArea;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    failedFlashSteps = 0;
    // Initialize vessel at current state - use init(1) to preserve phase structure
    thermoSystem.init(1);
    thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);

    // Adjust total moles to match specified volume
    double currentVolume = thermoSystem.getVolume() * 1e-5; // L to m³
    double scaleFactor = volume / currentVolume;
    thermoSystem.setTotalNumberOfMoles(thermoSystem.getTotalNumberOfMoles() * scaleFactor);
    thermoSystem.init(1);

    // If initial liquid level is specified, set up two-phase system
    // For pure components, check if feed was two-phase (initialBeta < 1.0)
    // For mixtures, check current number of phases
    boolean shouldInitializeTwoPhase = initialLiquidLevel > 0.0
        && (thermoSystem.getNumberOfPhases() > 1 || (thermoSystem.getNumberOfComponents() == 1 && initialBeta < 1.0));

    if (shouldInitializeTwoPhase) {
      // For pure components, ensure we have two phases before initializing liquid level
      if (thermoSystem.getNumberOfComponents() == 1 && thermoSystem.getNumberOfPhases() == 1) {
        thermoSystem.setNumberOfPhases(2);
        thermoSystem.setBeta(initialBeta);
        thermoSystem.init(1);
      }
      initializeWithLiquidLevel();
    } else {
      // Final initialization with full property calculations
      thermoSystem.init(3);
    }

    // Record initial state
    recordState(0.0, 0.0);

    // Update outlet stream
    updateOutletStream();

    inventoryInitialized = true;
    setCalculationIdentifier(id);
  }

  /**
   * Initializes the vessel with the specified initial liquid level.
   *
   * <p>
   * This method adjusts the moles in each phase to match the target liquid and gas volumes based on the specified
   * initial liquid level fraction. Similar to the approach used in Separator.
   * </p>
   */
  private void initializeWithLiquidLevel() {
    // Calculate target liquid and gas volumes based on level
    double targetLiquidVolume = calculateLiquidVolumeFromLevel(initialLiquidLevel);
    double targetGasVolume = volume - targetLiquidVolume;

    if (targetLiquidVolume <= 0.0 || targetGasVolume <= 0.0) {
      return; // Can't have valid two-phase with specified level
    }

    thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);

    // Total volume of all liquid phases (oil and aqueous) at the feed state. The target liquid volume is shared
    // between them in proportion to these volumes, so a gas/oil/water feed fills the level once, not once per
    // liquid phase.
    double currentLiquidVolume = 0.0;
    for (int j = 0; j < thermoSystem.getNumberOfPhases(); j++) {
      if (!thermoSystem.getPhase(j).getType().equals(neqsim.thermo.phase.PhaseType.GAS)) {
        currentLiquidVolume += thermoSystem.getPhase(j).getVolume() * 1e-5; // L to m³
      }
    }

    // Scale moles in each phase to match target volumes
    for (int j = 0; j < thermoSystem.getNumberOfPhases(); j++) {
      double currentPhaseVolume = thermoSystem.getPhase(j).getVolume() * 1e-5; // L to m³
      double targetVolume;

      if (thermoSystem.getPhase(j).getType().equals(neqsim.thermo.phase.PhaseType.GAS)) {
        targetVolume = targetGasVolume;
      } else if (currentLiquidVolume > 0.0) {
        targetVolume = targetLiquidVolume * currentPhaseVolume / currentLiquidVolume;
      } else {
        targetVolume = targetLiquidVolume;
      }

      if (currentPhaseVolume > 0.0) {
        double relFact = targetVolume / currentPhaseVolume;
        for (int i = 0; i < thermoSystem.getPhase(j).getNumberOfComponents(); i++) {
          double molesInPhase = thermoSystem.getPhase(j).getComponent(i).getNumberOfMolesInPhase();
          thermoSystem.addComponent(i, (relFact - 1.0) * molesInPhase, j);
        }
      }
    }

    // Re-flash at constant T, P to equilibrate phases
    ThermodynamicOperations ops = new ThermodynamicOperations(thermoSystem);
    if (thermoSystem.getNumberOfComponents() > 1) {
      ops.TPflash();
    } else {
      // For pure components, preserve the vapor fraction from the feed
      // TPflash won't change phase distribution for pure components at saturation
      thermoSystem.setBeta(initialBeta);
    }
    thermoSystem.init(3);
    thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
  }

  /**
   * Calculates the liquid volume corresponding to a given liquid level fraction.
   *
   * @param levelFraction Liquid level fraction (0-1)
   * @return Liquid volume [m³]
   */
  private double calculateLiquidVolumeFromLevel(double levelFraction) {
    if (levelFraction <= 0.0) {
      return 0.0;
    }
    if (levelFraction >= 1.0) {
      return volume;
    }

    if (orientation == VesselOrientation.VERTICAL) {
      // Vertical cylinder: liquid volume is proportional to level
      return volume * levelFraction;
    } else {
      // Horizontal cylinder: liquid volume from segment formula
      // V_liquid / V_total = (1/pi) * [arccos(1-2*h) - (1-2*h)*sqrt(4*h - 4*h^2)]
      // where h is the level fraction (height/diameter)
      double h = levelFraction;
      double term1 = 1.0 - 2.0 * h;
      double sqrtTerm = Math.sqrt(Math.max(0, 4.0 * h - 4.0 * h * h));
      double volumeFraction = (Math.acos(term1) - term1 * sqrtTerm) / Math.PI;
      return volume * volumeFraction;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (dt <= 0.0) {
      return;
    }

    // Store initial state for energy balance
    double initialMass = getMass();
    double initialU = thermoSystem.getInternalEnergy();
    double initialH = thermoSystem.getEnthalpy();
    double initialS = thermoSystem.getEntropy();
    double initialT = thermoSystem.getTemperature();

    // Calculate mass flow
    double massFlowRate = calculateMassFlowRate();
    double deltaMass = massFlowRate * dt;
    int ventPhase = ventedGasPhaseIndex();
    double ventMass = initialMass;
    double ventSpecificEnthalpy = initialH / initialMass;
    if (ventPhase >= 0) {
      neqsim.thermo.phase.PhaseInterface gas = thermoSystem.getPhase(ventPhase);
      ventMass = gas.getNumberOfMolesInPhase() * gas.getMolarMass();
      ventSpecificEnthalpy = gas.getEnthalpy() / ventMass;
    }

    // Don't remove more mass than the vented inventory holds
    if (deltaMass > ventMass * 0.99) {
      deltaMass = ventMass * 0.99;
      massFlowRate = deltaMass / dt;
    }

    double newMass = initialMass - deltaMass;
    if (ventPhase >= 0) {
      // Vapour-only discharge: remove the vented moles from the gas phase only
      double fraction = deltaMass / ventMass;
      for (int i = 0; i < thermoSystem.getNumberOfComponents(); i++) {
        double gasMoles = thermoSystem.getPhase(ventPhase).getComponent(i).getNumberOfMolesInPhase();
        thermoSystem.addComponent(i, -fraction * gasMoles, ventPhase);
      }
    } else {
      // Bulk discharge: the composition is unchanged. This call scales the component amounts of every phase slot,
      // also a slot that is not in use now. A slot left with old amounts gives wrong mole fractions in the next flash.
      thermoSystem.setTotalNumberOfMoles(thermoSystem.getTotalNumberOfMoles() * newMass / initialMass);
    }

    // Reinitialize with new moles before flash
    thermoSystem.init(0);
    thermoSystem.init(1);

    // Calculate new density

    // Calculate heat transfer
    double Q = calculateHeatRate();
    double heatInput = Q * dt;

    // Update thermodynamic state based on calculation type
    ThermodynamicOperations ops = new ThermodynamicOperations(thermoSystem);

    try {
      switch (calculationType) {
      case ISOTHERMAL:
        // Constant temperature - solve for new pressure at fixed T and V
        thermoSystem.setTemperature(initialT);
        ops.TVflash(volume, "m3");
        break;

      case ISENTHALPIC:
        // Constant enthalpy (per unit mass) - specific h stays constant
        double targetH = initialH / initialMass * newMass;
        ops.VHflash(volume, targetH, "m3", "J");
        break;

      case ISENTROPIC:
        // Constant entropy (per unit mass) - specific s stays constant
        double targetS = initialS / initialMass * newMass;
        ops.VSflash(volume, targetS, "m3", "J/K");
        checkVolumeAndEntropy(targetS);
        break;

      case ISENERGETIC:
        // Constant internal energy
        ops.VUflash(volume, initialU, "m3", "J");
        checkVolumeAndEnergy(initialU);
        break;

      case ENERGY_BALANCE:
        // Full energy balance: U_new = U_old - mdot*h_out*dt + Q*dt
        double hOut;
        if (flowDirection == FlowDirection.IDLE) {
          // IDLE: no mass flow, only heat exchange
          hOut = 0.0;
        } else if (flowDirection == FlowDirection.DISCHARGE) {
          // Fluid leaving carries its own specific enthalpy (gas phase only for a vapour-only discharge)
          hOut = ventSpecificEnthalpy;
        } else {
          // FILLING: incoming gas enthalpy at inlet temperature and vessel pressure
          hOut = calculateInletSpecificEnthalpy();
        }
        double newU = initialU - massFlowRate * hOut * dt + heatInput;
        ops.VUflash(volume, newU, "m3", "J");
        checkVolumeAndEnergy(newU);
        break;
      }
    } catch (Exception e) {
      failedFlashSteps++;
      logger.warn("Flash calculation failed, the vessel state is not reliable: " + e.getMessage());
      // Fallback to TPflash at current conditions
      try {
        ops.TPflash();
      } catch (Exception e2) {
        logger.error("TPflash also failed: " + e2.getMessage());
      }
    }

    try {
      thermoSystem.init(3);
    } catch (Exception e) {
      logger.warn(
          "init(3) failed after flash: " + e.getMessage() + ", reverting to previous temperature " + initialT + " K");
      thermoSystem.setTemperature(initialT);
      try {
        ThermodynamicOperations opsRecover = new ThermodynamicOperations(thermoSystem);
        opsRecover.TPflash();
        thermoSystem.init(3);
      } catch (Exception e2) {
        logger.error("Recovery TPflash also failed after init: " + e2.getMessage());
      }
    }

    // Sanity check: if flash produced a non-physical temperature, clamp it
    double flashedT = thermoSystem.getTemperature();
    if (flashedT < 50.0 || flashedT > 2000.0 || !Double.isFinite(flashedT)) {
      logger.warn("VU flash produced non-physical temperature " + flashedT + " K, clamping to previous temperature "
          + initialT + " K");
      thermoSystem.setTemperature(initialT);
      try {
        ThermodynamicOperations opsRecover = new ThermodynamicOperations(thermoSystem);
        opsRecover.TVflash(volume, "m3");
        thermoSystem.init(3);
      } catch (Exception e) {
        logger.error("Recovery TVflash also failed: " + e.getMessage());
      }
    }

    // Update wall temperature
    double hExternal = calculateExternalHeatTransferCoefficient();

    // Calculate S-B fire flux for outer wall boundary (if applicable)
    double sbFireFlux = 0.0;
    if (fireModelType == FireModelType.STEFAN_BOLTZMANN && fireCase) {
      double outerWallT;
      if (heatTransferType == HeatTransferType.TRANSIENT_WALL && wallModel != null) {
        outerWallT = wallModel.getOuterWallTemperature();
      } else {
        outerWallT = wallTemperature;
      }
      sbFireFlux = calculateSBFireFlux(outerWallT) * wetSurfaceFraction;
    }

    if (heatTransferType == HeatTransferType.TRANSIENT_WALL && wallModel != null) {
      if (twoPhaseHeatTransfer && thermoSystem.getNumberOfPhases() > 1) {
        // Calculate S-B fire flux for each wall model
        double sbFluxGas = 0.0;
        double sbFluxLiquid = 0.0;
        if (fireModelType == FireModelType.STEFAN_BOLTZMANN && fireCase) {
          sbFluxGas = calculateSBFireFlux(gasWallModel.getOuterWallTemperature()) * wetSurfaceFraction;
          sbFluxLiquid = calculateSBFireFlux(liquidWallModel.getOuterWallTemperature()) * wetSurfaceFraction;
        }

        // Update gas wall model
        double hGas = calculateGasHeatTransferCoeff();
        gasWallModel.advanceTimeStep(dt, thermoSystem.getTemperature(), hGas, ambientTemperature, hExternal, sbFluxGas);
        gasWallTemperature = gasWallModel.getMeanWallTemperature();

        // Update liquid wall model
        double hLiquid = calculateLiquidHeatTransferCoeff();
        liquidWallModel.advanceTimeStep(dt, thermoSystem.getTemperature(), hLiquid, ambientTemperature, hExternal,
            sbFluxLiquid);
        liquidWallTemperature = liquidWallModel.getMeanWallTemperature();

        // Average wall temperature weighted by area
        double gasArea = getUnwettedWallArea();
        double liquidArea = getWettedWallArea();
        double totalArea = gasArea + liquidArea;
        if (totalArea > 0) {
          wallTemperature = (gasWallTemperature * gasArea + liquidWallTemperature * liquidArea) / totalArea;
        }
      } else {
        double hInner = calculateInternalHeatTransferCoeff();
        wallModel.advanceTimeStep(dt, thermoSystem.getTemperature(), hInner, ambientTemperature, hExternal, sbFireFlux);
        wallTemperature = wallModel.getMeanWallTemperature();
      }
    } else if (calculationType == CalculationType.ENERGY_BALANCE) {
      if (twoPhaseHeatTransfer && thermoSystem.getNumberOfPhases() > 1) {
        // Two-phase wall energy balance
        double gasArea = getUnwettedWallArea();
        double liquidArea = getWettedWallArea();
        double wallThicknessTotal = hasLiner ? wallThickness + linerThickness : wallThickness;

        // Gas wall energy balance with Biot correction
        double gasWallMass = wallDensity * gasArea * wallThicknessTotal;
        if (gasWallMass > 0) {
          double hGasInner = calculateGasHeatTransferCoeff();
          double effectiveThicknessGas = hasLiner
              ? linerThickness / linerThermalConductivity + wallThickness / (2.0 * wallThermalConductivity)
              : wallThickness / (2.0 * wallThermalConductivity);
          double hGasEff = 1.0 / (1.0 / hGasInner + effectiveThicknessGas);
          double QinGas = hExternal * gasArea * (ambientTemperature - gasWallTemperature);
          // Add S-B fire heat to outer wall
          if (fireModelType == FireModelType.STEFAN_BOLTZMANN && fireCase) {
            QinGas += calculateSBFireFlux(gasWallTemperature) * wetSurfaceFraction * gasArea;
          }
          double QoutGas = hGasEff * gasArea * (gasWallTemperature - thermoSystem.getTemperature());
          gasWallTemperature += (QinGas - QoutGas) * dt / (gasWallMass * wallHeatCapacity);
        }

        // Liquid wall energy balance with Biot correction
        double liquidWallMass = wallDensity * liquidArea * wallThicknessTotal;
        if (liquidWallMass > 0) {
          double hLiqInner = calculateLiquidHeatTransferCoeff();
          double effectiveThicknessLiq = hasLiner
              ? linerThickness / linerThermalConductivity + wallThickness / (2.0 * wallThermalConductivity)
              : wallThickness / (2.0 * wallThermalConductivity);
          double hLiqEff = 1.0 / (1.0 / hLiqInner + effectiveThicknessLiq);
          double QinLiquid = hExternal * liquidArea * (ambientTemperature - liquidWallTemperature);
          // Add S-B fire heat to outer wall
          if (fireModelType == FireModelType.STEFAN_BOLTZMANN && fireCase) {
            QinLiquid += calculateSBFireFlux(liquidWallTemperature) * wetSurfaceFraction * liquidArea;
          }
          double QoutLiquid = hLiqEff * liquidArea * (liquidWallTemperature - thermoSystem.getTemperature());
          liquidWallTemperature += (QinLiquid - QoutLiquid) * dt / (liquidWallMass * wallHeatCapacity);
        }

        // Average wall temperature
        double totalArea = gasArea + liquidArea;
        if (totalArea > 0) {
          wallTemperature = (gasWallTemperature * gasArea + liquidWallTemperature * liquidArea) / totalArea;
        }
      } else {
        // Simple wall energy balance with Biot-number correction.
        double wallMass = wallDensity * getWallArea() * (hasLiner ? wallThickness + linerThickness : wallThickness);
        double hInner = calculateInternalHeatTransferCoeff();
        double effectiveThickness = hasLiner
            ? linerThickness / linerThermalConductivity + wallThickness / (2.0 * wallThermalConductivity)
            : wallThickness / (2.0 * wallThermalConductivity);
        double hEffective = 1.0 / (1.0 / hInner + effectiveThickness);
        double Qin = hExternal * getWallArea() * (ambientTemperature - wallTemperature);
        // Add S-B fire heat to outer wall
        if (fireModelType == FireModelType.STEFAN_BOLTZMANN && fireCase) {
          Qin += calculateSBFireFlux(wallTemperature) * wetSurfaceFraction * getWallArea();
        }
        double Qout = hEffective * getWallArea() * (wallTemperature - thermoSystem.getTemperature());
        wallTemperature += (Qin - Qout) * dt / (wallMass * wallHeatCapacity);
      }
    }

    // Update time and record state
    currentTime += dt;
    recordState(massFlowRate, Q);

    // Update outlet stream
    updateOutletStream();

    setCalculationIdentifier(id);
  }

  /**
   * Records the current state to history arrays.
   *
   * @param massFlowRate Current mass flow rate [kg/s]
   * @param heatRate Current heat rate [W]
   */
  private void recordState(double massFlowRate, double heatRate) {
    timeHistory.add(currentTime);
    pressureHistory.add(getPressure());
    temperatureHistory.add(getTemperature());
    massHistory.add(getMass());
    wallTemperatureHistory.add(getWallTemperature());
    massFlowHistory.add(massFlowRate);
    heatRateHistory.add(heatRate);

    // Two-phase specific data
    if (twoPhaseHeatTransfer) {
      gasWallTemperatureHistory.add(getGasWallTemperature());
      liquidWallTemperatureHistory.add(getLiquidWallTemperature());
      liquidLevelHistory.add(calculateLiquidLevel());
    }
  }

  /**
   * Updates the outlet stream with current conditions.
   */
  private void updateOutletStream() {
    // The vented fluid is the gas phase for a vapour-only discharge, otherwise the bulk inventory. Its total
    // enthalpy is kept through the orifice (isenthalpic expansion to the back pressure).
    thermoSystem.init(2);
    int ventPhase = ventedGasPhaseIndex();
    SystemInterface outSystem = ventPhase >= 0 ? thermoSystem.phaseToSystem(ventPhase) : thermoSystem.clone();
    double ventEnthalpy = ventPhase >= 0 ? thermoSystem.getPhase(ventPhase).getEnthalpy() : thermoSystem.getEnthalpy();
    outSystem.setMultiPhaseCheck(thermoSystem.doMultiPhaseCheck());
    outSystem.setPressure(backPressure / 1e5);
    ThermodynamicOperations ops = new ThermodynamicOperations(outSystem);
    try {
      // Isenthalpic expansion through orifice (total enthalpy of the vented fluid, J)
      ops.PHflash(ventEnthalpy, 0);
    } catch (Exception e) {
      logger.warn("Outlet flash failed: " + e.getMessage());
    }
    outletStream.setThermoSystem(outSystem);
    outletStream.setFlowRate(Math.abs(calculateMassFlowRate()), "kg/sec");
  }

  /**
   * Gets the vent temperature (temperature after expansion through orifice).
   *
   * @return Vent temperature [K]
   */
  public double getVentTemperature() {
    return outletStream.getTemperature();
  }

  /**
   * Gets the current vapor fraction.
   *
   * @return Vapor mole fraction (0-1)
   */
  public double getVaporFraction() {
    if (thermoSystem.getNumberOfPhases() == 1) {
      return thermoSystem.getPhase(0).getType().equals(neqsim.thermo.phase.PhaseType.GAS) ? 1.0 : 0.0;
    }
    return thermoSystem.getBeta();
  }

  /**
   * Gets the current internal energy.
   *
   * @return Internal energy [J]
   */
  public double getInternalEnergy() {
    return thermoSystem.getInternalEnergy();
  }

  /**
   * Gets the current enthalpy.
   *
   * @return Enthalpy [J]
   */
  public double getEnthalpy() {
    return thermoSystem.getEnthalpy();
  }

  /**
   * Gets the current entropy.
   *
   * @return Entropy [J/K]
   */
  public double getEntropy() {
    return thermoSystem.getEntropy();
  }

  /**
   * Gets the thermoSystem.
   *
   * @return The thermodynamic system
   */
  @Override
  public SystemInterface getThermoSystem() {
    return thermoSystem;
  }

  // ============================================================================
  // SIMULATION HELPERS AND VALIDATION
  // ============================================================================

  /**
   * Result object containing simulation history data.
   *
   * <p>
   * This provides a structured way to access all simulation results after running
   * {@link #runSimulation(double, double)}.
   * </p>
   */
  public static class SimulationResult {
    private final List<Double> time;
    private final List<Double> pressure;
    private final List<Double> temperature;
    private final List<Double> mass;
    private final List<Double> wallTemperature;
    private final List<Double> massFlowRate;
    private final List<Double> gasWallTemperature;
    private final List<Double> liquidWallTemperature;
    private final List<Double> liquidLevel;
    private final double endTime;
    private final double timeStep;
    private final int failedFlashSteps;

    SimulationResult(List<Double> time, List<Double> pressure, List<Double> temperature, List<Double> mass,
        List<Double> wallTemperature, List<Double> massFlowRate, List<Double> gasWallTemperature,
        List<Double> liquidWallTemperature, List<Double> liquidLevel, double endTime, double timeStep,
        int failedFlashSteps) {
      this.time = time;
      this.pressure = pressure;
      this.temperature = temperature;
      this.mass = mass;
      this.wallTemperature = wallTemperature;
      this.massFlowRate = massFlowRate;
      this.gasWallTemperature = gasWallTemperature;
      this.liquidWallTemperature = liquidWallTemperature;
      this.liquidLevel = liquidLevel;
      this.endTime = endTime;
      this.timeStep = timeStep;
      this.failedFlashSteps = failedFlashSteps;
    }

    /**
     * Returns the number of time steps where the vessel state could not be solved. The results after such a step should
     * not be used.
     *
     * @return number of failed steps, 0 for a reliable simulation
     */
    public int getFailedFlashSteps() {
      return failedFlashSteps;
    }

    /** @return Time history [s] */
    public List<Double> getTime() {
      return time;
    }

    /** @return Pressure history [bar] */
    public List<Double> getPressure() {
      return pressure;
    }

    /** @return Temperature history [K] */
    public List<Double> getTemperature() {
      return temperature;
    }

    /**
     * Returns the initial inventory for this simulation followed by samples at the requested recording interval.
     *
     * @return recorded vessel masses in kg, starting at time zero
     */
    public List<Double> getMass() {
      return mass;
    }

    /** @return Wall temperature history [K] */
    public List<Double> getWallTemperature() {
      return wallTemperature;
    }

    /** @return Mass flow rate history [kg/s] */
    public List<Double> getMassFlowRate() {
      return massFlowRate;
    }

    /** @return Gas wall temperature history [K] (two-phase only) */
    public List<Double> getGasWallTemperature() {
      return gasWallTemperature;
    }

    /** @return Liquid wall temperature history [K] (two-phase only) */
    public List<Double> getLiquidWallTemperature() {
      return liquidWallTemperature;
    }

    /** @return Liquid level history [0-1] (two-phase only) */
    public List<Double> getLiquidLevel() {
      return liquidLevel;
    }

    /** @return Simulation end time [s] */
    public double getEndTime() {
      return endTime;
    }

    /** @return Time step used [s] */
    public double getTimeStep() {
      return timeStep;
    }

    /** @return Number of data points */
    public int size() {
      return time.size();
    }

    /** @return Initial pressure [bar] */
    public double getInitialPressure() {
      return pressure.get(0);
    }

    /** @return Final pressure [bar] */
    public double getFinalPressure() {
      return pressure.get(pressure.size() - 1);
    }

    /** @return Initial temperature [K] */
    public double getInitialTemperature() {
      return temperature.get(0);
    }

    /** @return Final temperature [K] */
    public double getFinalTemperature() {
      return temperature.get(temperature.size() - 1);
    }

    /** @return Total mass discharged [kg] */
    public double getMassDischarged() {
      return mass.get(0) - mass.get(mass.size() - 1);
    }

    /** @return Fraction of mass discharged [0-1] */
    public double getMassDischargedFraction() {
      return 1.0 - mass.get(mass.size() - 1) / mass.get(0);
    }

    /** @return Minimum temperature reached [K] */
    public double getMinTemperature() {
      return temperature.stream().min(Double::compare).orElse(0.0);
    }

    /** @return Minimum wall temperature reached [K] */
    public double getMinWallTemperature() {
      return wallTemperature.stream().min(Double::compare).orElse(0.0);
    }
  }

  /**
   * Runs a complete simulation and returns structured results.
   *
   * <p>
   * This is a convenience method that handles the time loop and data collection internally. It provides a cleaner API
   * compared to manually calling {@link #runTransient(double, UUID)} in a loop.
   * </p>
   *
   * <p>
   * Example:
   *
   * <pre>
   * vessel.run();
   * SimulationResult result = vessel.runSimulation(300.0, 0.5); // 5 min, 0.5s steps
   * System.out.println("Min temp: " + result.getMinTemperature());
   * System.out.println("Mass discharged: " + result.getMassDischarged() + " kg");
   * </pre>
   *
   * @param endTime Total simulation time [s]
   * @param dt Time step [s]
   * @return SimulationResult containing all history data
   */
  public SimulationResult runSimulation(double endTime, double dt) {
    return runSimulation(endTime, dt, 1);
  }

  /**
   * Runs a complete simulation with configurable output interval.
   *
   * <p>
   * If {@link #run(UUID)} has not been called yet, it is called first so that the inventory is scaled to the vessel
   * volume (and liquid level) before the first time step.
   * </p>
   *
   * @param endTime Total simulation time [s]
   * @param dt Time step [s]
   * @param recordInterval Record data every N steps (1 = every step)
   * @return SimulationResult containing history data
   */
  public SimulationResult runSimulation(double endTime, double dt, int recordInterval) {
    if (!inventoryInitialized) {
      // Without run() the inventory is the feed stream's flow-rate moles, not the vessel volume, and the first
      // step collapses the pressure to almost zero.
      logger.info("runSimulation called before run(); initialising the vessel inventory first");
      run(UUID.randomUUID());
    }
    List<Double> timeData = new ArrayList<>();
    List<Double> pressureData = new ArrayList<>();
    List<Double> temperatureData = new ArrayList<>();
    List<Double> massData = new ArrayList<>();
    List<Double> wallTempData = new ArrayList<>();
    List<Double> massFlowData = new ArrayList<>();
    List<Double> gasWallData = new ArrayList<>();
    List<Double> liqWallData = new ArrayList<>();
    List<Double> liquidLevelData = new ArrayList<>();

    UUID uuid = UUID.randomUUID();
    int step = 0;
    int earlierFailedSteps = failedFlashSteps;

    // Record initial state
    timeData.add(0.0);
    pressureData.add(getPressure("bar"));
    temperatureData.add(getTemperature());
    massData.add(getMass());
    wallTempData.add(getWallTemperature());
    massFlowData.add(0.0);
    gasWallData.add(getGasWallTemperature());
    liqWallData.add(getLiquidWallTemperature());
    liquidLevelData.add(getLiquidLevel());

    double prevMass = getMass();

    for (double t = dt; t <= endTime + dt / 2; t += dt) {
      // Check target pressure stop condition
      if (!Double.isNaN(targetPressure) && flowDirection != FlowDirection.IDLE) {
        double currentP = thermoSystem.getPressure() * 1e5;
        if (flowDirection == FlowDirection.FILLING && currentP >= targetPressure) {
          targetPressureReached = true;
          break;
        } else if (flowDirection == FlowDirection.DISCHARGE && currentP <= targetPressure) {
          targetPressureReached = true;
          break;
        }
      }

      runTransient(dt, uuid);
      step++;

      if (step % recordInterval == 0) {
        timeData.add(t);
        pressureData.add(getPressure("bar"));
        temperatureData.add(getTemperature());
        double currentMass = getMass();
        massData.add(currentMass);
        wallTempData.add(getWallTemperature());
        massFlowData.add((prevMass - currentMass) / dt);
        gasWallData.add(getGasWallTemperature());
        liqWallData.add(getLiquidWallTemperature());
        liquidLevelData.add(getLiquidLevel());
        prevMass = currentMass;
      }
    }

    return new SimulationResult(timeData, pressureData, temperatureData, massData, wallTempData, massFlowData,
        gasWallData, liqWallData, liquidLevelData, endTime, dt, failedFlashSteps - earlierFailedSteps);
  }

  /**
   * Validates the vessel configuration and throws exceptions for invalid setups.
   *
   * <p>
   * Call this method before running a simulation to catch common configuration errors:
   * <ul>
   * <li>Back pressure higher than initial pressure</li>
   * <li>Unreasonably large orifice compared to vessel</li>
   * <li>Invalid liquid level settings</li>
   * <li>Missing heat transfer configuration for ENERGY_BALANCE mode</li>
   * </ul>
   *
   * @throws IllegalStateException if configuration is invalid
   */
  public void validate() {
    List<String> errors = new ArrayList<>();
    List<String> warnings = collectConfigurationWarnings();

    // Check basic setup
    if (thermoSystem == null) {
      errors.add("No fluid system set. Call setInletStream() first.");
    }

    // Check pressure logic
    double initialPressureBar = thermoSystem != null ? thermoSystem.getPressure() : 0;
    double backPressureBar = backPressure / 1e5;
    if (backPressureBar >= initialPressureBar) {
      errors.add(String.format("Back pressure (%.1f bar) >= initial pressure (%.1f bar). No flow will occur.",
          backPressureBar, initialPressureBar));
    }

    // Check heat transfer settings
    if (calculationType == CalculationType.ENERGY_BALANCE) {
      if (heatTransferType == HeatTransferType.CALCULATED || heatTransferType == HeatTransferType.TRANSIENT_WALL) {
        if (vesselLength <= 0 || vesselDiameter <= 0) {
          errors.add("Vessel geometry required for calculated heat transfer. " + "Call setVesselGeometry().");
        }
      }
    }

    // Log warnings
    for (String warning : warnings) {
      logger.warn("Validation warning: {}", warning);
    }

    // Throw on errors
    if (!errors.isEmpty()) {
      throw new IllegalStateException("Vessel configuration errors:\n- " + String.join("\n- ", errors));
    }
  }

  /**
   * Collects non-critical configuration warnings shared by both validation entry points.
   *
   * @return configuration warning messages
   */
  private List<String> collectConfigurationWarnings() {
    List<String> warnings = new ArrayList<>();

    // Check orifice size
    double orificeArea = Math.PI * orificeDiameter * orificeDiameter / 4.0;
    double vesselCrossSection = Math.PI * vesselDiameter * vesselDiameter / 4.0;
    if (orificeArea > vesselCrossSection * 0.5) {
      warnings.add(String.format("Orifice area (%.1f%% of vessel cross-section) is very large. "
          + "Results may not represent realistic orifice flow.", 100 * orificeArea / vesselCrossSection));
    }

    // Check two-phase settings
    if (initialLiquidLevel > 0 && !twoPhaseHeatTransfer) {
      warnings.add("Initial liquid level is set but two-phase heat transfer is disabled. "
          + "Consider calling setTwoPhaseHeatTransfer(true).");
    }

    if (twoPhaseHeatTransfer && initialLiquidLevel <= 0) {
      warnings.add("Two-phase heat transfer is enabled but initial liquid level is 0. "
          + "Gas and liquid wall temperatures will be identical.");
    }

    // Check volume consistency
    double calculatedVolume = Math.PI * vesselDiameter * vesselDiameter / 4.0 * vesselLength;
    if (Math.abs(calculatedVolume - volume) / volume > 0.01) {
      warnings.add(String.format("Vessel volume (%.3f m³) differs from geometry-calculated volume (%.3f m³). "
          + "Heat transfer area may be inconsistent.", volume, calculatedVolume));
    }

    return warnings;
  }

  /**
   * Validates configuration and returns warnings without throwing exceptions.
   *
   * @return List of warning messages (empty if no issues)
   */
  public List<String> validateWithWarnings() {
    List<String> warnings = new ArrayList<>();

    try {
      validate();
    } catch (IllegalStateException e) {
      warnings.add("ERROR: " + e.getMessage());
    }

    warnings.addAll(collectConfigurationWarnings());

    // Additional non-critical warnings
    if (thermoSystem != null) {
      double initialPressureBar = thermoSystem.getPressure();
      if (initialPressureBar > 700) {
        warnings.add(String.format("Very high pressure (%.0f bar). Ensure equation of state is valid for this range.",
            initialPressureBar));
      }

      double temperature = thermoSystem.getTemperature();
      if (temperature < 100) {
        warnings.add(String.format("Very low temperature (%.1f K). Check for cryogenic validity.", temperature));
      }
    }

    return warnings;
  }

  /**
   * Creates a two-phase pure component system at its saturation conditions.
   *
   * <p>
   * This is a convenience method that handles the bubble point calculation and phase setup automatically. For pure
   * components, a simple TPflash won't produce two phases - you need to be exactly at saturation and explicitly set the
   * phase fraction.
   * </p>
   *
   * <p>
   * Example:
   *
   * <pre>
   * // Create CO2 at 250K with 60% vapor, 40% liquid
   * SystemInterface co2 = VesselDepressurization.createTwoPhaseFluid("CO2", 250.0, 0.6);
   * Stream feed = new Stream("feed", co2);
   * </pre>
   *
   * @param componentName Component name (e.g., "CO2", "propane", "methane")
   * @param temperature Temperature [K]
   * @param vaporFraction Desired vapor mole fraction (0 = all liquid, 1 = all vapor)
   * @return Configured two-phase thermodynamic system
   */
  public static SystemInterface createTwoPhaseFluid(String componentName, double temperature, double vaporFraction) {
    // Create initial system to find bubble point
    SystemInterface init = new neqsim.thermo.system.SystemSrkEos(temperature, 1.0);
    init.addComponent(componentName, 1.0);
    init.setMixingRule("classic");
    init.createDatabase(true);

    // Calculate bubble point pressure
    ThermodynamicOperations ops = new ThermodynamicOperations(init);
    try {
      ops.bubblePointPressureFlash(false);
    } catch (Exception e) {
      throw new IllegalArgumentException(
          "Could not find saturation pressure for " + componentName + " at " + temperature + " K", e);
    }

    double saturationPressure = init.getPressure();

    // Create final system at saturation
    SystemInterface system = new neqsim.thermo.system.SystemSrkEos(temperature, saturationPressure);
    system.addComponent(componentName, 1.0);
    system.setMixingRule("classic");
    system.createDatabase(true);

    // Force two-phase and set vapor fraction
    system.setNumberOfPhases(2);
    system.setBeta(vaporFraction);
    system.init(0);
    system.init(1);

    return system;
  }

  /**
   * Creates a two-phase pure component system at specified pressure.
   *
   * <p>
   * If the specified pressure corresponds to saturation conditions, two phases will form. The temperature will be the
   * saturation temperature at the given pressure.
   * </p>
   *
   * @param componentName Component name
   * @param pressure Pressure [bar]
   * @param vaporFraction Desired vapor mole fraction (0 = all liquid, 1 = all vapor)
   * @return Configured two-phase thermodynamic system
   */
  public static SystemInterface createTwoPhaseFluidAtPressure(String componentName, double pressure,
      double vaporFraction) {
    // Create initial system to find dew point temperature
    SystemInterface init = new neqsim.thermo.system.SystemSrkEos(300.0, pressure);
    init.addComponent(componentName, 1.0);
    init.setMixingRule("classic");
    init.createDatabase(true);

    // Calculate dew point temperature (same as bubble point for pure component)
    ThermodynamicOperations ops = new ThermodynamicOperations(init);
    try {
      ops.dewPointTemperatureFlash();
    } catch (Exception e) {
      throw new IllegalArgumentException(
          "Could not find saturation temperature for " + componentName + " at " + pressure + " bar", e);
    }

    double saturationTemp = init.getTemperature();

    // Create final system at saturation
    SystemInterface system = new neqsim.thermo.system.SystemSrkEos(saturationTemp, pressure);
    system.addComponent(componentName, 1.0);
    system.setMixingRule("classic");
    system.createDatabase(true);

    // Force two-phase and set vapor fraction
    system.setNumberOfPhases(2);
    system.setBeta(vaporFraction);
    system.init(0);
    system.init(1);

    return system;
  }

  // ================================================================================
  // Export and Analysis Methods
  // ================================================================================

  /**
   * Exports transient simulation results to CSV format.
   *
   * <p>
   * The CSV includes time, pressure, temperature, mass, wall temperature, mass flow rate, and heat rate. This can be
   * used for post-processing in Excel, Python pandas, or other tools.
   * </p>
   *
   * @return CSV formatted string with header row
   */
  public String exportToCSV() {
    StringBuilder csv = new StringBuilder();

    // Header
    csv.append("Time[s],Pressure[bar],Temperature[K],Temperature[C],Mass[kg],WallTemp[K],MassFlow[kg/s],HeatRate[W]");
    if (twoPhaseHeatTransfer) {
      csv.append(",GasWallTemp[K],LiquidWallTemp[K],LiquidLevel[-]");
    }
    csv.append("\n");

    // Data rows
    int n = timeHistory.size();
    for (int i = 0; i < n; i++) {
      csv.append(String.format(Locale.ROOT, "%.2f,%.4f,%.2f,%.2f,%.4f,%.2f,%.6f,%.2f", timeHistory.get(i),
          pressureHistory.get(i) / 1e5, // Pa
          // to
          // bar
          temperatureHistory.get(i), temperatureHistory.get(i) - 273.15, massHistory.get(i),
          wallTemperatureHistory.size() > i ? wallTemperatureHistory.get(i) : 0.0,
          massFlowHistory.size() > i ? massFlowHistory.get(i) : 0.0,
          heatRateHistory.size() > i ? heatRateHistory.get(i) : 0.0));

      if (twoPhaseHeatTransfer) {
        csv.append(String.format(Locale.ROOT, ",%.2f,%.2f,%.4f",
            gasWallTemperatureHistory.size() > i ? gasWallTemperatureHistory.get(i) : 0.0,
            liquidWallTemperatureHistory.size() > i ? liquidWallTemperatureHistory.get(i) : 0.0,
            liquidLevelHistory.size() > i ? liquidLevelHistory.get(i) : 0.0));
      }
      csv.append("\n");
    }

    return csv.toString();
  }

  /**
   * Exports transient results to JSON format.
   *
   * @return JSON formatted string
   */
  public String exportToJSON() {
    StringBuilder json = new StringBuilder();
    json.append("{\n");
    json.append("  \"vessel\": \"").append(getName()).append("\",\n");
    json.append("  \"volume_m3\": ").append(String.format(Locale.ROOT, "%.4f", volume)).append(",\n");
    json.append("  \"orifice_mm\": ").append(String.format(Locale.ROOT, "%.2f", orificeDiameter * 1000)).append(",\n");
    json.append("  \"failed_flash_steps\": ").append(failedFlashSteps).append(",\n");
    json.append("  \"data\": [\n");

    int n = timeHistory.size();
    for (int i = 0; i < n; i++) {
      json.append("    {");
      json.append("\"t\": ").append(String.format(Locale.ROOT, "%.2f", timeHistory.get(i))).append(", ");
      json.append("\"P_bar\": ").append(String.format(Locale.ROOT, "%.4f", pressureHistory.get(i) / 1e5)).append(", ");
      json.append("\"T_K\": ").append(String.format(Locale.ROOT, "%.2f", temperatureHistory.get(i))).append(", ");
      json.append("\"m_kg\": ").append(String.format(Locale.ROOT, "%.4f", massHistory.get(i))).append(", ");
      json.append("\"mdot_kgs\": ")
          .append(String.format(Locale.ROOT, "%.6f", massFlowHistory.size() > i ? massFlowHistory.get(i) : 0.0));
      json.append("}");
      if (i < n - 1) {
        json.append(",");
      }
      json.append("\n");
    }
    json.append("  ]\n");
    json.append("}\n");

    return json.toString();
  }

  // ================================================================================
  // Orifice Sizing and Optimization Methods
  // ================================================================================

  /**
   * Estimates the discharge orifice diameter for a fractional reduction in absolute pressure.
   *
   * <p>
   * The fraction is the pressure removed. For example, from 85 bara to 7.913 bara use {@code 1.0 - 7.913 / 85.0}. To
   * specify the final pressure directly, use {@link #calculateRequiredOrificeDiameterForPressure(double, double)}.
   * </p>
   *
   * @param targetTime maximum discharge time [s]
   * @param pressureReduction fraction removed, strictly between zero and one
   * @return tested orifice diameter [m]
   * @throws IllegalArgumentException for invalid inputs or a target outside the discharge range
   * @throws IllegalStateException if the vessel cannot be sized within the search range
   */
  public double calculateRequiredOrificeDiameter(double targetTime, double pressureReduction) {
    if (!(pressureReduction > 0.0 && pressureReduction < 1.0)) {
      throw new IllegalArgumentException(
          "Use a reduction fraction in (0, 1) or calculateRequiredOrificeDiameterForPressure for bara");
    }
    return calculateRequiredOrificeDiameterForPressure(targetTime, getPressure("bara") * (1.0 - pressureReduction));
  }

  /**
   * Estimates the orifice diameter to reach a specified absolute pressure by a deadline.
   *
   * <p>
   * Each trial starts from the same vessel state and advances the configured discharge model in one-second steps,
   * shortening the last step at a fractional deadline. Bisection assumes that a larger diameter reaches the target no
   * later. Within the 1 to 200 mm search range the returned diameter has passed the simulation and the bracket width is
   * at most 0.1 mm. Verify the selected diameter with a time-step sensitivity study.
   * </p>
   *
   * @param targetTime maximum discharge time [s]
   * @param targetPressureBar final absolute pressure [bara], above back pressure and below vessel pressure
   * @return tested orifice diameter [m]
   * @throws IllegalArgumentException for invalid time or pressure
   * @throws IllegalStateException for fixed flow, non-discharge mode or an unreachable target at 200 mm
   */
  public double calculateRequiredOrificeDiameterForPressure(double targetTime, double targetPressureBar) {
    if (!Double.isFinite(targetTime) || targetTime <= 0.0) {
      throw new IllegalArgumentException("Target time must be finite and positive in seconds");
    }
    validateDischargeTarget(targetPressureBar);
    double low = 0.001;
    double high = 0.2;
    if (dischargeTime(high, targetPressureBar, targetTime) < 0.0) {
      throw new IllegalStateException("Target pressure was not reached by the deadline with a 200 mm orifice");
    }
    while (high - low > 0.0001) {
      double diameter = (low + high) / 2.0;
      if (dischargeTime(diameter, targetPressureBar, targetTime) >= 0.0) {
        high = diameter;
      } else {
        low = diameter;
      }
    }
    // Only the upper end of the bracket has demonstrated the requested pressure drop.
    if (low <= 0.001 && dischargeTime(low, targetPressureBar, targetTime) >= 0.0) {
      return low;
    }
    return high;
  }

  /**
   * Checks the pressure interval for an orifice discharge trial.
   *
   * @param targetPressureBar final absolute pressure [bara]
   * @throws IllegalStateException if the vessel is not discharging
   * @throws IllegalArgumentException if the pressure is outside the discharge range
   */
  private void validateDischargeTarget(double targetPressureBar) {
    if (flowDirection != FlowDirection.DISCHARGE) {
      throw new IllegalStateException("Orifice sizing requires discharge mode");
    }
    if (useFixedFlowRate) {
      throw new IllegalStateException("Clear the fixed flow rate before sizing an orifice");
    }
    if (!(targetPressureBar > backPressure / 1e5 && targetPressureBar < getPressure("bara"))) {
      throw new IllegalArgumentException(
          "Target pressure in bara must be above back pressure and below vessel pressure");
    }
  }

  /**
   * Runs a trial on an independent vessel so wall temperatures, outlet streams, time and histories cannot carry over to
   * the next diameter or to the caller.
   *
   * @param diameter orifice diameter [m]
   * @param targetPressureBar target absolute pressure [bara]
   * @param deadline maximum elapsed time [s]
   * @return elapsed time [s] or -1 if the target was not reached
   */
  private double dischargeTime(double diameter, double targetPressureBar, double deadline) {
    VesselDepressurization trial = (VesselDepressurization) copy();
    // Equipment copy uses serialization. The three transient wall fields need their own snapshots so that
    // a warm start retains the actual temperature gradients instead of reverting to a lumped wall.
    if (heatTransferType == HeatTransferType.TRANSIENT_WALL) {
      trial.wallModel = wallModel == null ? null : new TransientWallHeatTransfer(wallModel);
      trial.gasWallModel = gasWallModel == null ? null : new TransientWallHeatTransfer(gasWallModel);
      trial.liquidWallModel = liquidWallModel == null ? null : new TransientWallHeatTransfer(liquidWallModel);
    }
    // Keep currentTime so a partially opened valve continues its existing ramp.
    trial.setOrificeDiameter(diameter);
    trial.setTargetPressure(targetPressureBar);
    UUID id = UUID.randomUUID();
    if (!trial.inventoryInitialized) {
      trial.run(id);
    }
    double elapsed = 0.0;
    while (elapsed < deadline) {
      double step = Math.min(1.0, deadline - elapsed);
      trial.runTransient(step, id);
      elapsed += step;
      if (trial.getPressure() <= trial.targetPressure) {
        return elapsed;
      }
    }
    return -1.0;
  }

  /**
   * Simulates independent discharge times from the current state for a series of orifices.
   *
   * @param orificeSizes finite positive orifice diameters [m]
   * @param targetPressure target absolute pressure [bara]
   * @return times [s] in input order, with -1 for targets not reached within 7200 s
   * @throws IllegalArgumentException for invalid diameters or a target outside the discharge range
   * @throws IllegalStateException if fixed flow overrides the orifice or the vessel is not discharging
   */
  public double[] runOrificeSensitivity(double[] orificeSizes, double targetPressure) {
    validateDischargeTarget(targetPressure);
    double[] times = new double[orificeSizes.length];
    for (int i = 0; i < orificeSizes.length; i++) {
      if (!Double.isFinite(orificeSizes[i]) || orificeSizes[i] <= 0.0) {
        throw new IllegalArgumentException("Orifice diameters must be finite and positive in metres");
      }
      times[i] = dischargeTime(orificeSizes[i], targetPressure, 7200.0);
    }
    return times;
  }

  // ================================================================================
  // Two-Phase Flow Analysis
  // ================================================================================

  /**
   * Checks for liquid rainout conditions in the outlet stream.
   *
   * <p>
   * Liquid rainout can occur when two-phase flow exits the vessel during depressurization. This can cause problems in
   * flare headers (liquid accumulation) and at the flare tip (unstable burning).
   * </p>
   *
   * @return True if outlet stream contains liquid phase
   */
  public boolean hasLiquidRainout() {
    if (outletStream == null || outletStream.getFluid() == null) {
      return false;
    }
    return outletStream.getFluid().hasPhaseType("aqueous") || outletStream.getFluid().hasPhaseType("oil")
        || outletStream.getFluid().hasPhaseType("liquid");
  }

  /**
   * Gets the liquid mass fraction in the outlet stream.
   *
   * @return Liquid mass fraction (0-1), 0 if all vapor
   */
  public double getOutletLiquidFraction() {
    if (outletStream == null || outletStream.getFluid() == null) {
      return 0.0;
    }
    SystemInterface fluid = outletStream.getFluid();
    if (!fluid.hasPhaseType("gas")) {
      return 1.0;
    }

    double totalMass = 0;
    double liquidMass = 0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      double phaseMass = fluid.getPhase(i).getMass();
      totalMass += phaseMass;
      if (!fluid.getPhase(i).getPhaseTypeName().equals("gas")) {
        liquidMass += phaseMass;
      }
    }

    return totalMass > 0 ? liquidMass / totalMass : 0.0;
  }

  /**
   * Gets the peak liquid fraction observed during blowdown.
   *
   * <p>
   * This indicates the worst-case liquid loading on the flare header. Values above 0.1 (10%) may require liquid
   * knockout facilities.
   * </p>
   *
   * @return Peak liquid mass fraction in outlet
   */
  public double getPeakOutletLiquidFraction() {
    if (liquidLevelHistory.isEmpty()) {
      return 0.0;
    }
    return liquidLevelHistory.stream().max(Double::compare).orElse(0.0);
  }

  /**
   * Estimates flare header velocity.
   *
   * <p>
   * Typical design limits:
   * <ul>
   * <li>Flare headers: 0.3-0.6 Mach (approximately 100-200 m/s)</li>
   * <li>Relief valve outlets: 0.5 Mach max</li>
   * </ul>
   *
   * @param headerDiameter Flare header internal diameter [m]
   * @param unit Velocity unit ("m/s", "ft/s")
   * @return Gas velocity in header at current flow rate
   */
  public double getFlareHeaderVelocity(double headerDiameter, String unit) {
    if (outletStream == null || outletStream.getFluid() == null) {
      return 0.0;
    }

    SystemInterface fluid = outletStream.getFluid();
    if (!fluid.hasPhaseType("gas")) {
      return 0.0;
    }

    double gasDensity = fluid.getPhase("gas").getDensity("kg/m3");
    double massFlow = getDischargeRate("kg/s");
    double headerArea = Math.PI * headerDiameter * headerDiameter / 4.0;

    double volumetricFlow = massFlow / gasDensity;
    double velocity = volumetricFlow / headerArea;

    if ("ft/s".equalsIgnoreCase(unit)) {
      return velocity * 3.281;
    }
    return velocity;
  }

  /**
   * Estimates Mach number in flare header.
   *
   * @param headerDiameter Flare header internal diameter [m]
   * @return Mach number
   */
  public double getFlareHeaderMach(double headerDiameter) {
    if (outletStream == null || outletStream.getFluid() == null) {
      return 0.0;
    }

    SystemInterface fluid = outletStream.getFluid();
    if (!fluid.hasPhaseType("gas")) {
      return 0.0;
    }

    double velocity = getFlareHeaderVelocity(headerDiameter, "m/s");
    double sonicVelocity = fluid.getPhase("gas").getSoundSpeed();

    return velocity / sonicVelocity;
  }

  // ================================================================================
  // Hydrate and CO2 Freezing Risk Assessment
  // ================================================================================

  /**
   * Calculates hydrate formation temperature at current vessel conditions.
   *
   * <p>
   * Hydrate formation during depressurization can occur when temperature drops below the hydrate equilibrium
   * temperature. This can cause flow restrictions in blowdown lines and safety hazards.
   * </p>
   *
   * @return Hydrate formation temperature [K], or -1 if calculation fails or no hydrate formers
   */
  public double getHydrateFormationTemperature() {
    if (thermoSystem == null) {
      return -1.0;
    }

    // Check if water is present - required for hydrate formation
    boolean hasWater = false;
    for (int i = 0; i < thermoSystem.getNumberOfComponents(); i++) {
      String name = thermoSystem.getComponent(i).getComponentName().toLowerCase();
      if (name.equals("water") || name.equals("h2o")) {
        if (thermoSystem.getComponent(i).getz() > 0.0001) {
          hasWater = true;
          break;
        }
      }
    }

    if (!hasWater) {
      return -1.0; // No water = no hydrate risk
    }

    try {
      // Clone system to avoid modifying the vessel state
      SystemInterface testSystem = thermoSystem.clone();
      testSystem.setHydrateCheck(true);

      ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
      ops.hydrateFormationTemperature();

      return testSystem.getTemperature();
    } catch (Exception e) {
      logger.debug("Hydrate temperature calculation failed: " + e.getMessage());
      return -1.0;
    }
  }

  /**
   * Calculates hydrate formation temperature at current conditions with unit conversion.
   *
   * @param unit Temperature unit ("K", "C")
   * @return Hydrate formation temperature in specified unit
   */
  public double getHydrateFormationTemperature(String unit) {
    double tempK = getHydrateFormationTemperature();
    if (tempK < 0) {
      return tempK;
    }
    if ("C".equalsIgnoreCase(unit)) {
      return tempK - 273.15;
    }
    return tempK;
  }

  /**
   * Checks if current vessel temperature is below hydrate formation temperature.
   *
   * @return True if hydrate formation risk exists (T_vessel &lt; T_hydrate)
   */
  public boolean hasHydrateRisk() {
    double hydrateTemp = getHydrateFormationTemperature();
    if (hydrateTemp < 0) {
      return false; // Could not calculate, assume no risk
    }
    return thermoSystem.getTemperature() < hydrateTemp;
  }

  /**
   * Gets the hydrate subcooling (margin below hydrate temperature).
   *
   * <p>
   * Positive values indicate hydrate risk. Negative values indicate safety margin.
   * </p>
   *
   * @param unit Temperature unit ("K", "C")
   * @return Subcooling = T_hydrate - T_vessel
   */
  public double getHydrateSubcooling(String unit) {
    double hydrateTemp = getHydrateFormationTemperature();
    if (hydrateTemp < 0) {
      return 0.0;
    }
    double subcooling = hydrateTemp - thermoSystem.getTemperature();
    // Subcooling is already in K (same magnitude as C difference)
    return subcooling;
  }

  /**
   * Gets the minimum hydrate subcooling (maximum risk) observed during blowdown history.
   *
   * <p>
   * Tracks the point where temperature was furthest below hydrate curve during the entire depressurization.
   * </p>
   *
   * @return Maximum subcooling observed [K or C]
   */
  public double getMaxHydrateSubcoolingDuringBlowdown() {
    double maxSubcooling = 0.0;

    // Check each history point
    for (int i = 0; i < temperatureHistory.size() && i < pressureHistory.size(); i++) {
      double T = temperatureHistory.get(i);
      double P = pressureHistory.get(i) / 1e5; // Pa to bar

      // Calculate hydrate temp at this P, T
      try {
        SystemInterface testSystem = thermoSystem.clone();
        testSystem.setTemperature(T);
        testSystem.setPressure(P);
        testSystem.setHydrateCheck(true);

        ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
        ops.hydrateFormationTemperature();

        double hydrateTemp = testSystem.getTemperature();
        double subcooling = hydrateTemp - T;
        if (subcooling > maxSubcooling) {
          maxSubcooling = subcooling;
        }
      } catch (Exception e) {
        // Skip this point
      }
    }
    return maxSubcooling;
  }

  /**
   * Gets the CO2 freezing (dry ice) temperature at current pressure.
   *
   * <p>
   * CO2 triple point is at 5.18 bar, -56.6°C (216.55 K). Below this pressure, CO2 sublimates directly from solid to
   * vapor. At higher pressures, the solid-liquid melting line applies.
   * </p>
   *
   * <p>
   * Key points on CO2 phase diagram:
   * <ul>
   * <li>Sublimation at 1 bar: -78.5°C (194.7 K)</li>
   * <li>Triple point: 5.18 bar, -56.6°C (216.55 K)</li>
   * <li>Melting at 100 bar: approx -55°C (218 K)</li>
   * <li>Melting at 500 bar: approx -45°C (228 K)</li>
   * </ul>
   * The CO2 melting curve has a very small slope (~0.02 K/bar).
   *
   * @return CO2 freezing temperature [K], or -1 if no CO2 in system
   */
  public double getCO2FreezingTemperature() {
    if (thermoSystem == null) {
      return -1.0;
    }

    // Check if CO2 is present
    double co2MoleFrac = 0.0;
    for (int i = 0; i < thermoSystem.getNumberOfComponents(); i++) {
      String name = thermoSystem.getComponent(i).getComponentName().toLowerCase();
      if (name.equals("co2") || name.equals("carbon dioxide")) {
        co2MoleFrac = thermoSystem.getComponent(i).getz();
        break;
      }
    }

    if (co2MoleFrac < 0.0001) {
      return -1.0; // No significant CO2
    }

    double P = thermoSystem.getPressure(); // bar

    // CO2 phase diagram - accurate approximations
    double triplePointP = 5.18; // bar
    double triplePointT = 216.55; // K (-56.6°C)

    if (P < triplePointP) {
      // Below triple point - sublimation curve (solid-vapor)
      // Using Antoine-like equation fitted to CO2 sublimation data
      // ln(P) = 15.96 - 1512/T approximately
      // Solving for T: T = 1512 / (15.96 - ln(P))
      if (P <= 0.001) {
        P = 0.001; // Prevent log of zero
      }
      double T_sublim = 1512.0 / (15.96 - Math.log(P));
      // Clamp to reasonable range
      T_sublim = Math.max(150.0, Math.min(T_sublim, triplePointT));
      return T_sublim;
    } else {
      // Above triple point - melting curve (solid-liquid)
      // CO2 melting curve: very small slope, approximately 0.02 K/bar
      // T_melt ≈ 216.55 + 0.02 * (P - 5.18)
      double T_melt = triplePointT + 0.02 * (P - triplePointP);
      return T_melt;
    }
  }

  /**
   * Gets the CO2 freezing temperature with unit conversion.
   *
   * @param unit Temperature unit ("K", "C")
   * @return CO2 freezing temperature
   */
  public double getCO2FreezingTemperature(String unit) {
    double tempK = getCO2FreezingTemperature();
    if (tempK < 0) {
      return tempK;
    }
    if ("C".equalsIgnoreCase(unit)) {
      return tempK - 273.15;
    }
    return tempK;
  }

  /**
   * Checks if current temperature is below CO2 freezing point.
   *
   * @return True if CO2 freezing (dry ice) risk exists
   */
  public boolean hasCO2FreezingRisk() {
    double freezeTemp = getCO2FreezingTemperature();
    if (freezeTemp < 0) {
      return false; // No CO2 or could not calculate
    }
    return thermoSystem.getTemperature() < freezeTemp;
  }

  /**
   * Gets the CO2 freezing subcooling (margin below freezing point).
   *
   * @return Subcooling [K] = T_freeze - T_vessel (positive = freezing risk)
   */
  public double getCO2FreezingSubcooling() {
    double freezeTemp = getCO2FreezingTemperature();
    if (freezeTemp < 0) {
      return 0.0;
    }
    return freezeTemp - thermoSystem.getTemperature();
  }

  /**
   * Comprehensive flow assurance risk assessment during blowdown.
   *
   * <p>
   * Returns a summary of all flow assurance risks including:
   * <ul>
   * <li>Hydrate formation risk</li>
   * <li>CO2 freezing (dry ice) risk</li>
   * <li>MDMT (minimum design metal temperature) concerns</li>
   * <li>Liquid rainout in flare header</li>
   * </ul>
   *
   * @return Map of risk assessments with descriptions
   */
  public java.util.Map<String, String> assessFlowAssuranceRisks() {
    java.util.Map<String, String> risks = new java.util.LinkedHashMap<>();

    // Hydrate risk
    double hydrateTemp = getHydrateFormationTemperature("C");
    double fluidTemp = thermoSystem.getTemperature() - 273.15;
    if (hydrateTemp > -200) {
      double subcooling = hydrateTemp - fluidTemp;
      if (subcooling > 0) {
        risks.put("HYDRATE", String.format("RISK: Fluid (%.1f°C) is %.1f°C below hydrate temp (%.1f°C)", fluidTemp,
            subcooling, hydrateTemp));
      } else {
        risks.put("HYDRATE", String.format("OK: %.1f°C margin above hydrate temp (%.1f°C)", -subcooling, hydrateTemp));
      }
    } else {
      risks.put("HYDRATE", "N/A: No hydrate formers or calculation failed");
    }

    // CO2 freezing risk
    double freezeTemp = getCO2FreezingTemperature("C");
    if (freezeTemp > -200) {
      double subcooling = freezeTemp - fluidTemp;
      if (subcooling > 0) {
        risks.put("CO2_FREEZING", String.format("RISK: Fluid (%.1f°C) is %.1f°C below CO2 freeze (%.1f°C)", fluidTemp,
            subcooling, freezeTemp));
      } else {
        risks.put("CO2_FREEZING",
            String.format("OK: %.1f°C margin above CO2 freeze (%.1f°C)", -subcooling, freezeTemp));
      }
    } else {
      risks.put("CO2_FREEZING", "N/A: No CO2 in system");
    }

    // MDMT assessment
    getMinimumTemperatureReached("C");
    double minWallTemp = getMinimumWallTemperatureReached("C");
    if (minWallTemp < -29) {
      risks.put("MDMT",
          String.format("CRITICAL: Wall temp (%.1f°C) requires special materials (CS limit -29°C)", minWallTemp));
    } else if (minWallTemp < 0) {
      risks.put("MDMT",
          String.format("WARNING: Wall temp (%.1f°C) below 0°C - verify CS impact properties", minWallTemp));
    } else {
      risks.put("MDMT", String.format("OK: Wall temp (%.1f°C) within normal CS range", minWallTemp));
    }

    // Liquid rainout
    if (hasLiquidRainout()) {
      double liqFrac = getOutletLiquidFraction() * 100;
      risks.put("LIQUID_RAINOUT", String.format("WARNING: %.1f%% liquid in outlet - consider knockout drum", liqFrac));
    } else {
      risks.put("LIQUID_RAINOUT", "OK: No liquid in outlet stream");
    }

    return risks;
  }
}
