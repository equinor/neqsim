package neqsim.process.equipment.reservoir;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.fluidmechanics.util.FrictionFactorCalculator;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * WellSystem class - Integrated well model combining IPR (Inflow Performance Relationship) and VLP (Vertical Lift
 * Performance) for complete well modeling.
 *
 * <p>
 * This class represents a complete producing well system including:
 * </p>
 * <ul>
 * <li>Reservoir inflow (IPR) via {@link WellFlow}</li>
 * <li>Wellbore hydraulics (VLP) via {@link TubingPerformance}</li>
 * <li>Optional production choke</li>
 * <li>Operating point calculation (IPR-VLP intersection)</li>
 * <li>Lift curve generation for reservoir simulator coupling</li>
 * <li>Multi-layer/commingled production support</li>
 * </ul>
 *
 * <h2>Architecture Overview</h2>
 *
 * <pre>
 * ┌─────────────┐    ┌──────────┐    ┌─────────────────┐    ┌───────┐    ┌────────┐
 * │  Reservoir  │───►│ WellFlow │───►│TubingPerformance│───►│ Choke │───►│ Output │
 * │   (IPR)     │    │  (IPR)   │    │     (VLP)       │    │(opt.) │    │ Stream │
 * └─────────────┘    └──────────┘    └─────────────────┘    └───────┘    └────────┘
 *       Pr              Pwf                                    WHP         Outlet
 * </pre>
 *
 * <h2>Usage Example 1 - Basic Well Setup</h2>
 *
 * <pre>{@code
 * // Create reservoir fluid at reservoir conditions
 * SystemInterface resFluid = new SystemSrkEos(373.15, 250.0);
 * resFluid.addComponent("methane", 85.0);
 * resFluid.addComponent("ethane", 5.0);
 * resFluid.addComponent("propane", 3.0);
 * resFluid.addComponent("n-heptane", 7.0);
 * resFluid.setMixingRule("classic");
 * resFluid.setMultiPhaseCheck(true);
 *
 * // Create reservoir stream
 * Stream reservoirStream = new Stream("reservoir", resFluid);
 * reservoirStream.setFlowRate(5000, "Sm3/day");
 * reservoirStream.run();
 *
 * // Create integrated well system
 * WellSystem well = new WellSystem("Producer-1");
 * well.setReservoirStream(reservoirStream);
 *
 * // Configure IPR (Vogel model)
 * well.setIPRModel(WellSystem.IPRModel.VOGEL);
 * well.setVogelParameters(8000, 180, 250); // qMax at AOF, test Pwf, Pr
 *
 * // Configure VLP (tubing)
 * well.setTubingLength(2500, "m");
 * well.setTubingDiameter(4.0, "in");
 * well.setPressureDropCorrelation(TubingPerformance.PressureDropCorrelation.BEGGS_BRILL);
 *
 * // Set wellhead pressure and solve for operating point
 * well.setWellheadPressure(50.0, "bara");
 * well.run();
 *
 * // Get results
 * double opRate = well.getOperatingFlowRate("Sm3/day");
 * double bhp = well.getBottomHolePressure("bara");
 * double whp = well.getWellheadPressure("bara");
 * }</pre>
 *
 * <h2>Usage Example 2 - Lift Curve Generation for Reservoir Simulator</h2>
 *
 * <pre>{@code
 * // Setup well as above, then generate lift curves
 * double[] whPressures = {30, 40, 50, 60, 70}; // bara
 * double[] waterCuts = {0.0, 0.2, 0.4, 0.6, 0.8};
 *
 * // Generate lift curve table
 * LiftCurveTable liftTable = well.generateLiftCurves(whPressures, waterCuts);
 *
 * // Export for Eclipse/OPM/tNavigator
 * liftTable.exportToEclipseVFP("producer1_vfp.inc");
 * }</pre>
 *
 * <h2>Usage Example 3 - Multi-Layer Commingled Well</h2>
 *
 * <pre>{@code
 * WellSystem multilayerWell = new WellSystem("Commingled-1");
 *
 * // Add multiple reservoir layers
 * multilayerWell.addLayer("Layer-1", layer1Stream, 0.6, 220, 0.0005); // kh fraction, Pi, PI
 * multilayerWell.addLayer("Layer-2", layer2Stream, 0.3, 200, 0.0003);
 * multilayerWell.addLayer("Layer-3", layer3Stream, 0.1, 180, 0.0002);
 *
 * // Configure common tubing
 * multilayerWell.setTubingLength(3000, "m");
 * multilayerWell.setTubingDiameter(5.5, "in");
 *
 * // Solve for commingled production
 * multilayerWell.setWellheadPressure(45.0, "bara");
 * multilayerWell.run();
 *
 * // Get individual layer contributions
 * double[] layerRates = multilayerWell.getLayerFlowRates("Sm3/day");
 * }</pre>
 *
 * <h2>Integration with SimpleReservoir</h2>
 *
 * <pre>{@code
 * // Create reservoir
 * SimpleReservoir reservoir = new SimpleReservoir("Field Reservoir");
 * reservoir.setReservoirFluid(resFluid, gasVolume, oilVolume, waterVolume);
 *
 * // Add producer as WellSystem
 * StreamInterface prodStream = reservoir.addOilProducer("PROD-1");
 *
 * WellSystem prodWell = new WellSystem("PROD-1 System");
 * prodWell.setReservoirStream(prodStream);
 * prodWell.setIPRModel(WellSystem.IPRModel.PRODUCTION_INDEX);
 * prodWell.setProductionIndex(0.0005, "Sm3/day/bar2");
 * prodWell.setTubingLength(2500, "m");
 * prodWell.setTubingDiameter(4.5, "in");
 * prodWell.setWellheadPressure(50.0, "bara");
 *
 * // Add to process system
 * ProcessSystem process = new ProcessSystem();
 * process.add(reservoir);
 * process.add(prodWell);
 *
 * // Run transient depletion
 * for (int year = 0; year < 10; year++) {
 *   reservoir.runTransient(365 * 24 * 3600); // 1 year
 *   prodWell.run();
 *   System.out.println("Year " + year + ": Rate=" + prodWell.getOperatingFlowRate("Sm3/day"));
 * }
 * }</pre>
 *
 * @author Even Solbraa
 * @version 1.0
 * @see WellFlow
 * @see TubingPerformance
 * @see SimpleReservoir
 */
public class WellSystem extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(WellSystem.class);

  /**
   * IPR model types supported by WellSystem.
   */
  public enum IPRModel {
    /** Constant productivity index (Darcy linear or squared-pressure). */
    PRODUCTION_INDEX,
    /** Vogel (1968) - Solution gas drive oil wells. */
    VOGEL,
    /** Fetkovich (1973) - Gas wells and high-rate oil wells. */
    FETKOVICH,
    /** Backpressure with non-Darcy (turbulence) term. */
    BACKPRESSURE,
    /** Jones, Blount &amp; Glaze (1976) - Accounts for rate-dependent skin. */
    JONES_BLOUNT_GLAZE,
    /** Table-driven IPR from well test data. */
    TABLE
  }

  /**
   * VLP solver modes for different accuracy/speed trade-offs.
   *
   * <p>
   * Empirical correlations (steady-state):
   * </p>
   * <ul>
   * <li>{@link #SIMPLIFIED} - Fast hydrostatic + friction</li>
   * <li>{@link #BEGGS_BRILL} - Beggs-Brill (1973) - all inclinations</li>
   * <li>{@link #HAGEDORN_BROWN} - Hagedorn-Brown (1965) - vertical oil wells</li>
   * <li>{@link #GRAY} - Gray (1974) - gas wells</li>
   * <li>{@link #HASAN_KABIR} - Hasan-Kabir (2002) - mechanistic</li>
   * <li>{@link #DUNS_ROS} - Duns-Ros (1963) - gas wells</li>
   * </ul>
   *
   * <p>
   * Mechanistic models:
   * </p>
   * <ul>
   * <li>{@link #DRIFT_FLUX} - Drift-flux model for gas-liquid flow</li>
   * <li>{@link #TWO_FLUID} - Full two-fluid model (most accurate, slowest)</li>
   * </ul>
   */
  public enum VLPSolverMode {
    /** Fast simplified solver using hydrostatic + friction (default). */
    SIMPLIFIED,
    /** Full TubingPerformance with Beggs-Brill correlation. */
    BEGGS_BRILL,
    /** Full TubingPerformance with Hagedorn-Brown correlation. */
    HAGEDORN_BROWN,
    /** Full TubingPerformance with Gray correlation (gas wells). */
    GRAY,
    /** Full TubingPerformance with Hasan-Kabir mechanistic model. */
    HASAN_KABIR,
    /** Full TubingPerformance with Duns-Ros correlation. */
    DUNS_ROS,
    /** Drift-flux model - accounts for slip between phases. */
    DRIFT_FLUX,
    /** Two-fluid model - separate momentum equations for each phase (most accurate). */
    TWO_FLUID
  }

  /**
   * Represents a single reservoir layer for commingled wells.
   */
  public static class ReservoirLayer {
    String name;
    StreamInterface stream;
    double khFraction; // Fraction of total kh
    double reservoirPressure; // bara
    double productivityIndex; // Sm3/day/bar² (or per bar for liquid)
    IPRModel iprModel = IPRModel.PRODUCTION_INDEX;
    double calculatedRate; // Calculated flow rate

    /**
     * Create a reservoir layer.
     *
     * @param name layer name
     * @param stream fluid stream from layer
     * @param khFraction fraction of total kh (permeability × thickness)
     * @param reservoirPressure initial reservoir pressure (bara)
     * @param pi productivity index
     */
    public ReservoirLayer(String name, StreamInterface stream, double khFraction, double reservoirPressure, double pi) {
      this.name = name;
      this.stream = stream;
      this.khFraction = khFraction;
      this.reservoirPressure = reservoirPressure;
      this.productivityIndex = pi;
    }
  }

  // Well components
  private WellFlow wellFlowIPR;
  private TubingPerformance tubingVLP;
  private ThrottlingValve productionChoke;
  private StreamInterface reservoirStream;
  private StreamInterface outletStream;
  private StreamInterface inletStream; // Alias for reservoirStream for ProcessSystem compatibility

  // Multi-layer support
  private transient List<ReservoirLayer> layers = new ArrayList<>();
  private boolean isMultiLayer = false;

  // IPR configuration
  private IPRModel iprModel = IPRModel.PRODUCTION_INDEX;
  private double reservoirPressure = 250.0; // bara
  private double productivityIndex = 0.0005; // Sm3/day/bar²
  private boolean linearProductivityIndex = false;
  private boolean massProductivityIndex;
  private double vogelQmax = 10000.0;
  private double fetkovichC = 0.001;
  private double fetkovichN = 0.8;
  private double backpressureA = 0.0;
  private double backpressureB = 0.0;

  // Operating conditions
  private double targetWellheadPressure = 50.0; // bara
  private double operatingFlowRate = Double.NaN;
  private double operatingBHP = Double.NaN;
  private double chokeOpening = 100.0; // percent

  // Tubing configuration (passed to TubingPerformance)
  private double tubingLength = 2500.0;
  private double tubingDiameter = 0.1016;
  private double tubingRoughness = 2.5e-5;
  private double tubingInclination = 90.0;
  private TubingPerformance.PressureDropCorrelation pdCorrelation = TubingPerformance.PressureDropCorrelation.BEGGS_BRILL;
  private TubingPerformance.TemperatureModel tempModel = TubingPerformance.TemperatureModel.LINEAR_GRADIENT;
  private double bhTemperature = 373.15;
  private double whTemperature = 313.15;

  // Solver settings
  private double tolerance = 0.1; // bara
  private int maxIterations = 50;
  private VLPSolverMode vlpSolverMode = VLPSolverMode.SIMPLIFIED;
  private boolean operatingPointConverged = false;
  private double operatingPointResidual = Double.NaN; // IPR BHP minus VLP BHP, bara
  private int operatingPointIterations = 0;

  /**
   * Constructor for WellSystem.
   *
   * @param name well name
   */
  public WellSystem(String name) {
    super(name);
  }

  /**
   * Constructor for WellSystem with inlet stream.
   *
   * <p>
   * This constructor allows WellSystem to be created like other process equipment, making it compatible with
   * ProcessSystem sequential building.
   * </p>
   *
   * @param name well name
   * @param inletStream reservoir/inlet stream
   */
  public WellSystem(String name, StreamInterface inletStream) {
    super(name);
    setInletStream(inletStream);
  }

  /**
   * Set the reservoir stream (inlet from reservoir).
   *
   * @param stream reservoir stream
   */
  public void setReservoirStream(StreamInterface stream) {
    this.reservoirStream = stream;
    this.inletStream = stream;
    this.reservoirPressure = stream.getPressure("bara");

    // Initialize outlet stream with a clone of the reservoir stream
    // This ensures getOutletStream() returns a valid stream before run() is called
    // The outlet stream will be updated with correct wellhead conditions when run() is called
    if (stream != null && stream.getFluid() != null) {
      SystemInterface outFluid = stream.getFluid().clone();
      this.outletStream = new Stream(getName() + "_outlet", outFluid);
      // Set initial conditions to wellhead targets
      outFluid.setPressure(targetWellheadPressure, "bara");
      if (tempModel == TubingPerformance.TemperatureModel.LINEAR_GRADIENT) {
        outFluid.setTemperature(whTemperature, "K");
      }
    }
  }

  /**
   * Set the inlet stream (alias for setReservoirStream for ProcessSystem compatibility).
   *
   * <p>
   * This method allows WellSystem to be used in a ProcessSystem like other equipment.
   * </p>
   *
   * @param stream inlet stream from reservoir
   */
  public void setInletStream(StreamInterface stream) {
    setReservoirStream(stream);
  }

  /**
   * Get the inlet stream.
   *
   * @return inlet stream (same as reservoir stream)
   */
  public StreamInterface getInletStream() {
    return reservoirStream;
  }

  /**
   * Set the IPR model type.
   *
   * @param model IPR model to use
   */
  public void setIPRModel(IPRModel model) {
    this.iprModel = model;
  }

  /**
   * Set productivity index for PI model.
   *
   * @param pi productivity index
   * @param unit PI unit ("Sm3/day/bar2", "bbl/day/psi2", "Sm3/day/bar", "kg/hr/bar")
   * @throws IllegalArgumentException for an unsupported unit
   */
  @SuppressFBWarnings(value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE", justification = "WellSystem configuration and run are a caller-serialized process-equipment lifecycle")
  public void setProductionIndex(double pi, String unit) {
    String key = unit.trim().toLowerCase(java.util.Locale.ROOT);
    switch (key) {
    case "bbl/day/psi2":
      this.productivityIndex = pi * 0.158987 * Math.pow(14.5038, 2);
      break;
    case "sm3/day/bar2":
    case "sm3/day/bar²":
    case "sm3/day/bar":
    case "kg/hr/bar":
      this.productivityIndex = pi;
      break;
    default:
      throw new IllegalArgumentException("Unsupported productivity index unit: " + unit);
    }
    massProductivityIndex = "kg/hr/bar".equals(key);
    linearProductivityIndex = massProductivityIndex || "sm3/day/bar".equals(key);
  }

  /**
   * Convert only after the reservoir fluid has been supplied, using its current composition.
   *
   * @return linear productivity in Sm3/day/bar
   */
  private double linearIndex() {
    return massProductivityIndex ? convertRate(productivityIndex, "kg/hr", "Sm3/day") : productivityIndex;
  }

  /**
   * Convert mass and standard gas rates on the same basis as the outlet stream.
   *
   * @param rate flow rate
   * @param from source unit
   * @param to target unit
   * @return converted flow rate
   */
  private double convertRate(double rate, String from, String to) {
    double molarMass = reservoirStream.getThermoSystem().getMolarMass();
    return neqsim.util.unit.RateUnit.convert(rate, from, to, molarMass, 0.0, 0.0);
  }

  /**
   * Set reservoir pressure without replacing the configured inlet stream identity.
   *
   * <p>
   * This is intended for reservoir-state proxies and other time-varying boundaries. In contrast to
   * {@link #setReservoirStream(StreamInterface)}, it keeps the inlet stream object connected to its surrounding model.
   * </p>
   *
   * @param pressure reservoir pressure
   * @param unit pressure unit accepted by the inlet stream
   * @throws IllegalArgumentException if pressure is not positive and finite
   */
  @SuppressFBWarnings(value = "AT_NONATOMIC_64BIT_PRIMITIVE", justification = "WellSystem boundary updates and run are a caller-serialized process-equipment lifecycle")
  public void setReservoirPressure(double pressure, String unit) {
    if (!(pressure > 0.0) || !Double.isFinite(pressure)) {
      throw new IllegalArgumentException("Reservoir pressure must be positive and finite");
    }
    if (reservoirStream != null) {
      reservoirStream.setPressure(pressure, unit);
      this.reservoirPressure = reservoirStream.getPressure("bara");
    } else {
      switch (unit.toLowerCase()) {
      case "psia":
        this.reservoirPressure = pressure / 14.5038;
        break;
      case "barg":
        this.reservoirPressure = pressure + 1.01325;
        break;
      default:
        this.reservoirPressure = pressure;
      }
    }
  }

  /**
   * Set Vogel IPR parameters.
   *
   * @param qTest test flow rate (same unit as stream)
   * @param pwfTest test BHP (bara)
   * @param pRes reservoir pressure (bara)
   */
  public void setVogelParameters(double qTest, double pwfTest, double pRes) {
    this.iprModel = IPRModel.VOGEL;
    this.reservoirPressure = pRes;
    // Calculate qMax from test point
    double ratio = pwfTest / pRes;
    this.vogelQmax = qTest / (1.0 - 0.2 * ratio - 0.8 * ratio * ratio);
  }

  /**
   * Set Fetkovich IPR parameters.
   *
   * @param c Fetkovich C coefficient
   * @param n Fetkovich exponent (typically 0.5-1.0)
   * @param pRes reservoir pressure (bara)
   */
  public void setFetkovichParameters(double c, double n, double pRes) {
    this.iprModel = IPRModel.FETKOVICH;
    this.fetkovichC = c;
    this.fetkovichN = n;
    this.reservoirPressure = pRes;
  }

  /**
   * Set backpressure equation parameters with non-Darcy term.
   *
   * <p>
   * Equation: Pr² - Pwf² = a·q + b·q² where b captures turbulence.
   * </p>
   *
   * @param a Darcy coefficient
   * @param b non-Darcy coefficient
   * @param pRes reservoir pressure (bara)
   */
  public void setBackpressureParameters(double a, double b, double pRes) {
    this.iprModel = IPRModel.BACKPRESSURE;
    this.backpressureA = a;
    this.backpressureB = b;
    this.reservoirPressure = pRes;
  }

  /**
   * Set tubing length (measured depth).
   *
   * @param length tubing length
   * @param unit length unit ("m", "ft")
   */
  public void setTubingLength(double length, String unit) {
    if (unit.equalsIgnoreCase("ft")) {
      this.tubingLength = length * 0.3048;
    } else {
      this.tubingLength = length;
    }
  }

  /**
   * Set tubing inner diameter.
   *
   * @param diameter inner diameter
   * @param unit diameter unit ("m", "in", "mm")
   */
  public void setTubingDiameter(double diameter, String unit) {
    switch (unit.toLowerCase()) {
    case "in":
      this.tubingDiameter = diameter * 0.0254;
      break;
    case "mm":
      this.tubingDiameter = diameter / 1000.0;
      break;
    default:
      this.tubingDiameter = diameter;
    }
  }

  /**
   * Set tubing wall roughness.
   *
   * @param roughness wall roughness (m)
   */
  public void setTubingRoughness(double roughness) {
    this.tubingRoughness = roughness;
  }

  /**
   * Set well inclination.
   *
   * @param degrees inclination from horizontal (90 = vertical)
   */
  public void setInclination(double degrees) {
    this.tubingInclination = degrees;
  }

  /**
   * Set pressure-drop correlation for VLP.
   *
   * <p>
   * This configures the correlation used by a full {@link TubingPerformance} solve but does not change
   * {@link #getVLPSolverMode()}. The default {@link VLPSolverMode#SIMPLIFIED} mode does not use this setting. Call
   * {@link #setVLPSolverMode(VLPSolverMode)} with the matching full solver mode to activate the correlation.
   * </p>
   *
   * @param correlation pressure-drop correlation
   */
  public void setPressureDropCorrelation(TubingPerformance.PressureDropCorrelation correlation) {
    this.pdCorrelation = correlation;
  }

  /**
   * Set the VLP solver mode.
   *
   * <p>
   * Available modes:
   * <ul>
   * <li>{@link VLPSolverMode#SIMPLIFIED} - Fast simplified solver (default)</li>
   * <li>{@link VLPSolverMode#BEGGS_BRILL} - Full Beggs-Brill correlation</li>
   * <li>{@link VLPSolverMode#HAGEDORN_BROWN} - Hagedorn-Brown (vertical oil wells)</li>
   * <li>{@link VLPSolverMode#GRAY} - Gray correlation (gas wells)</li>
   * <li>{@link VLPSolverMode#HASAN_KABIR} - Hasan-Kabir mechanistic model</li>
   * <li>{@link VLPSolverMode#DUNS_ROS} - Duns-Ros correlation</li>
   * </ul>
   *
   * @param mode VLP solver mode
   */
  public void setVLPSolverMode(VLPSolverMode mode) {
    this.vlpSolverMode = mode;
    // Map to TubingPerformance correlation when using full solver
    switch (mode) {
    case BEGGS_BRILL:
      this.pdCorrelation = TubingPerformance.PressureDropCorrelation.BEGGS_BRILL;
      break;
    case HAGEDORN_BROWN:
      this.pdCorrelation = TubingPerformance.PressureDropCorrelation.HAGEDORN_BROWN;
      break;
    case GRAY:
      this.pdCorrelation = TubingPerformance.PressureDropCorrelation.GRAY;
      break;
    case HASAN_KABIR:
      this.pdCorrelation = TubingPerformance.PressureDropCorrelation.HASAN_KABIR;
      break;
    case DUNS_ROS:
      this.pdCorrelation = TubingPerformance.PressureDropCorrelation.DUNS_ROS;
      break;
    default:
      // SIMPLIFIED mode doesn't use TubingPerformance
      break;
    }
  }

  /**
   * Get the current VLP solver mode.
   *
   * @return VLP solver mode
   */
  public VLPSolverMode getVLPSolverMode() {
    return vlpSolverMode;
  }

  /**
   * Set temperature model for VLP.
   *
   * @param model temperature model
   */
  public void setTemperatureModel(TubingPerformance.TemperatureModel model) {
    this.tempModel = model;
  }

  /**
   * Set bottom-hole temperature.
   *
   * @param temperature temperature
   * @param unit temperature unit ("K", "C", "F")
   */
  public void setBottomHoleTemperature(double temperature, String unit) {
    switch (unit.toUpperCase()) {
    case "C":
      this.bhTemperature = temperature + 273.15;
      break;
    case "F":
      this.bhTemperature = (temperature - 32.0) / 1.8 + 273.15;
      break;
    default:
      this.bhTemperature = temperature;
    }
  }

  /**
   * Set wellhead temperature.
   *
   * @param temperature temperature
   * @param unit temperature unit ("K", "C", "F")
   */
  public void setWellheadTemperature(double temperature, String unit) {
    switch (unit.toUpperCase()) {
    case "C":
      this.whTemperature = temperature + 273.15;
      break;
    case "F":
      this.whTemperature = (temperature - 32.0) / 1.8 + 273.15;
      break;
    default:
      this.whTemperature = temperature;
    }
  }

  /**
   * Set target wellhead pressure (back-pressure constraint).
   *
   * @param pressure wellhead pressure
   * @param unit pressure unit ("bara", "barg", "psia")
   */
  public void setWellheadPressure(double pressure, String unit) {
    switch (unit.toLowerCase()) {
    case "psia":
      this.targetWellheadPressure = pressure / 14.5038;
      break;
    case "barg":
      this.targetWellheadPressure = pressure + 1.01325;
      break;
    default:
      this.targetWellheadPressure = pressure;
    }
  }

  /**
   * Set choke opening (for choked wells).
   *
   * @param opening choke opening percentage (0-100)
   */
  public void setChokeOpening(double opening) {
    this.chokeOpening = opening;
  }

  /**
   * Add a reservoir layer for commingled production.
   *
   * @param name layer name
   * @param stream stream from this layer
   * @param khFraction fraction of total kh
   * @param reservoirPressure initial reservoir pressure (bara)
   * @param pi productivity index
   */
  public void addLayer(String name, StreamInterface stream, double khFraction, double reservoirPressure, double pi) {
    layers.add(new ReservoirLayer(name, stream, khFraction, reservoirPressure, pi));
    isMultiLayer = true;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Solves for the operating point where IPR and VLP intersect at the specified wellhead pressure constraint.
   * </p>
   */
  @Override
  public void run(UUID id) {
    if (reservoirStream == null && layers.isEmpty()) {
      throw new RuntimeException("No reservoir stream or layers defined for well " + getName());
    }

    if (isMultiLayer) {
      runMultiLayer(id);
    } else {
      runSingleLayer(id);
    }

    setCalculationIdentifier(id);
  }

  /**
   * Run single-layer well (standard case).
   *
   * @param id calculation identifier UUID
   */
  private void runSingleLayer(UUID id) {
    // Update reservoir pressure from stream
    reservoirPressure = reservoirStream.getPressure("bara");

    // Use bisection method for robust convergence
    double qLow = 0.0; // Shut-in boundary, Sm3/day
    double qHigh = Math.max(0.0, estimateMaxFlowRate()); // Maximum feasible flow rate
    double flowGuess = estimateInitialFlowRate();

    // Clamp initial guess
    flowGuess = Math.max(qLow, Math.min(flowGuess, qHigh));

    operatingPointConverged = false;
    operatingPointResidual = Double.NaN;
    operatingPointIterations = 0;

    // Bracket the signed pressure mismatch at the two feasible rate limits.
    double bhpIprLow = calculateIPR_BHP(qLow);
    double errorLow = pressureResidual(qLow, bhpIprLow);
    double bhpIprHigh = calculateIPR_BHP(qHigh);
    double errorHigh = pressureResidual(qHigh, bhpIprHigh);

    if (!Double.isFinite(errorLow) || !Double.isFinite(errorHigh)) {
      operatingFlowRate = qLow;
      operatingBHP = bhpIprLow;
      operatingPointResidual = errorLow;
    } else if (Math.abs(errorLow) < pressureTolerance()) {
      operatingFlowRate = qLow;
      operatingBHP = bhpIprLow;
      operatingPointResidual = errorLow;
      operatingPointConverged = true;
    } else if (Math.abs(errorHigh) < pressureTolerance()) {
      operatingFlowRate = qHigh;
      operatingBHP = bhpIprHigh;
      operatingPointResidual = errorHigh;
      operatingPointConverged = true;
    } else if (errorLow * errorHigh > 0.0 || qHigh <= qLow) {
      // No physical IPR/VLP crossing exists inside the feasible rate interval.
      if (Math.abs(errorLow) <= Math.abs(errorHigh)) {
        operatingFlowRate = qLow;
        operatingBHP = bhpIprLow;
        operatingPointResidual = errorLow;
      } else {
        operatingFlowRate = qHigh;
        operatingBHP = bhpIprHigh;
        operatingPointResidual = errorHigh;
      }
    } else {
      // Iterative solution using pressure residual as the only convergence criterion.
      for (int iter = 0; iter < maxIterations; iter++) {
        double bhpFromIPR = calculateIPR_BHP(flowGuess);
        double error = pressureResidual(flowGuess, bhpFromIPR);

        // Store only values evaluated at this exact rate.
        operatingFlowRate = flowGuess;
        operatingBHP = bhpFromIPR;
        operatingPointResidual = error;
        operatingPointIterations = iter + 1;

        if (!Double.isFinite(error)) {
          break;
        }

        // A narrow rate bracket alone is not evidence of pressure convergence.
        if (Math.abs(error) < pressureTolerance()) {
          operatingPointConverged = true;
          break;
        }

        if (error * errorLow < 0.0) {
          qHigh = flowGuess;
        } else {
          qLow = flowGuess;
          errorLow = error;
        }

        double nextFlowGuess = (qLow + qHigh) / 2.0;
        if (nextFlowGuess == qLow || nextFlowGuess == qHigh) {
          // Floating-point resolution has collapsed the bracket. The stored point remains
          // unconverged unless its pressure residual already met the configured tolerance.
          break;
        }
        flowGuess = nextFlowGuess;
      }
    }

    if (!operatingPointConverged) {
      logger.warn(
          "WellSystem {} did not find a converged IPR/VLP operating point. Q={} Sm3/day, BHP={} bara, residual={} bar, iterations={}",
          getName(), operatingFlowRate, operatingBHP, operatingPointResidual, operatingPointIterations);
    }

    // Create output stream at wellhead conditions
    outletStream = new Stream(getName() + " outlet");
    SystemInterface outFluid = reservoirStream.getThermoSystem().clone();
    outFluid.setPressure(targetWellheadPressure, "bara");
    outFluid.setTemperature(whTemperature, "K");
    outFluid.setTotalFlowRate(operatingFlowRate / 86400.0, "Sm3/sec");
    ThermodynamicOperations ops = new ThermodynamicOperations(outFluid);
    ops.TPflash();
    outFluid.initProperties();
    outletStream.setThermoSystem(outFluid);
    outletStream.run(id);
  }

  /**
   * Estimate maximum flow rate based on IPR model (AOF - Absolute Open Flow).
   *
   * @return estimated maximum flow rate in Sm3/day
   */
  private double estimateMaxFlowRate() {
    switch (iprModel) {
    case VOGEL:
      return vogelQmax;
    case FETKOVICH:
      return fetkovichC * Math.pow(Math.pow(reservoirPressure, 2), fetkovichN);
    case PRODUCTION_INDEX:
    default:
      return linearProductivityIndex ? linearIndex() * reservoirPressure
          : productivityIndex * Math.pow(reservoirPressure, 2);
    }
  }

  /**
   * Run multi-layer commingled well.
   *
   * @param id calculation identifier UUID
   */
  private void runMultiLayer(UUID id) {
    // For commingled wells, all layers produce to a common BHP
    // Total rate = sum of individual layer rates

    // Initial estimate of common BHP
    double commonBHP = 0.0;
    for (ReservoirLayer layer : layers) {
      commonBHP += layer.reservoirPressure * layer.khFraction;
    }
    commonBHP *= 0.7; // Start at 70% of weighted average Pr

    double totalRate;
    operatingPointConverged = false;
    operatingPointResidual = Double.NaN;
    operatingPointIterations = 0;

    // Iterate to find common BHP that satisfies VLP
    for (int iter = 0; iter < maxIterations; iter++) {
      // Calculate rate from each layer at common BHP
      totalRate = 0.0;
      for (ReservoirLayer layer : layers) {
        double layerRate = layer.productivityIndex * (Math.pow(layer.reservoirPressure, 2) - Math.pow(commonBHP, 2));
        if (layerRate < 0)
          layerRate = 0;
        layer.calculatedRate = layerRate;
        totalRate += layerRate;
      }

      // Calculate VLP BHP for total rate
      double vlpBHP = calculateVLP_BHP(totalRate);

      // Check convergence
      double error = commonBHP - vlpBHP;
      operatingFlowRate = totalRate;
      operatingBHP = commonBHP;
      operatingPointResidual = error;
      operatingPointIterations = iter + 1;
      if (Math.abs(error) < pressureTolerance()) {
        operatingPointConverged = true;
        break;
      }

      // Adjust common BHP
      commonBHP = (commonBHP + vlpBHP) / 2.0;
    }

    if (!operatingPointConverged) {
      logger.warn(
          "WellSystem {} did not find a converged commingled operating point. Q={} Sm3/day, BHP={} bara, residual={} bar, iterations={}",
          getName(), operatingFlowRate, operatingBHP, operatingPointResidual, operatingPointIterations);
    }

    // Create blended output stream
    // For simplicity, use first layer's fluid composition
    outletStream = new Stream(getName() + " outlet");
    if (!layers.isEmpty()) {
      SystemInterface outFluid = layers.get(0).stream.getThermoSystem().clone();
      outFluid.setPressure(targetWellheadPressure, "bara");
      outFluid.setTemperature(whTemperature, "K");
      outFluid.setTotalFlowRate(operatingFlowRate / 86400.0, "Sm3/sec");
      ThermodynamicOperations ops = new ThermodynamicOperations(outFluid);
      ops.TPflash();
      outFluid.initProperties();
      outletStream.setThermoSystem(outFluid);
      outletStream.run(id);
    }
  }

  /**
   * Calculate bottom-hole pressure from IPR at a given flow rate.
   *
   * @param flowRate flow rate in Sm3/day
   * @return bottom-hole pressure in bara
   */
  private double calculateIPR_BHP(double flowRate) {
    switch (iprModel) {
    case VOGEL:
      // Vogel: q/qmax = 1 - 0.2*(Pwf/Pr) - 0.8*(Pwf/Pr)²
      // Solve quadratic for Pwf
      double ratio = flowRate / vogelQmax;
      double a = 0.8;
      double b = 0.2;
      double c = ratio - 1.0;
      double disc = b * b - 4 * a * c;
      if (disc < 0)
        return 0.0;
      double x = (-b + Math.sqrt(disc)) / (2 * a);
      return x * reservoirPressure;

    case FETKOVICH:
      // q = C * (Pr² - Pwf²)^n
      double delta = Math.pow(flowRate / fetkovichC, 1.0 / fetkovichN);
      double pwf2 = Math.pow(reservoirPressure, 2) - delta;
      return pwf2 > 0 ? Math.sqrt(pwf2) : 0.0;

    case BACKPRESSURE:
      // Pr² - Pwf² = a*q + b*q²
      double drawdown = backpressureA * flowRate + backpressureB * Math.pow(flowRate, 2);
      double pwf2bp = Math.pow(reservoirPressure, 2) - drawdown;
      return pwf2bp > 0 ? Math.sqrt(pwf2bp) : 0.0;

    case PRODUCTION_INDEX:
    default:
      if (linearProductivityIndex) {
        // q = PI * (Pr - Pwf)
        return Math.max(0.0, reservoirPressure - flowRate / linearIndex());
      }
      // q = PI * (Pr² - Pwf²)
      double pwf2pi = Math.pow(reservoirPressure, 2) - flowRate / productivityIndex;
      return pwf2pi > 0 ? Math.sqrt(pwf2pi) : 0.0;
    }
  }

  /**
   * Calculate required bottom-hole pressure from VLP to achieve target WHP. Uses either simplified or full multiphase
   * correlation based on vlpSolverMode.
   *
   * @param flowRate flow rate in Sm3/day
   * @return bottom-hole pressure in bara
   */
  private double calculateVLP_BHP(double flowRate) {
    if (flowRate <= 0.0) {
      if (flowRate == 0.0
          && (vlpSolverMode == VLPSolverMode.HAGEDORN_BROWN || vlpSolverMode == VLPSolverMode.BEGGS_BRILL)) {
        return calculateVLP_BHP_Full(1e-6);
      }
      return targetWellheadPressure;
    }

    switch (vlpSolverMode) {
    case SIMPLIFIED:
    case DRIFT_FLUX:
      return fastTubingPressure(flowRate, vlpSolverMode == VLPSolverMode.DRIFT_FLUX);
    case TWO_FLUID:
      return calculateVLP_BHP_TwoFluid(flowRate);
    default:
      // All TubingPerformance correlations use the full solver
      return calculateVLP_BHP_Full(flowRate);
    }
  }

  /**
   * Predict the midpoint pressure from the wellhead, then integrate the full length with properties at the predicted
   * midpoint. This costs two flashes at mean tubing temperature per trial rate.
   *
   * @param flowRate standard gas volume in Sm3/day
   * @param drift whether to include slip in the hydrostatic term when gas and liquid coexist
   * @return estimated flowing bottom-hole pressure in bara
   */
  private double fastTubingPressure(double flowRate, boolean drift) {
    SystemInterface fluid = reservoirStream.getThermoSystem().clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    double area = Math.PI * tubingDiameter * tubingDiameter / 4.0;
    double massFlux = convertRate(flowRate, "Sm3/day", "kg/sec") / area;
    double gravity = 9.81 * Math.sin(Math.toRadians(tubingInclination));
    double pressure = targetWellheadPressure * 1e5;
    double sample = pressure;
    fluid.setTemperature((whTemperature + bhTemperature) / 2.0, "K");
    for (int pass = 0; pass < 2; pass++) {
      double length = pass == 0 ? tubingLength / 2.0 : tubingLength;
      if (!(sample > 0.0) || !Double.isFinite(sample)) {
        return Double.NaN;
      }
      fluid.setPressure(sample / 1e5, "bara");
      ops.TPflash();
      fluid.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      fluid.initPhysicalProperties(PhysicalPropertyType.DYNAMIC_VISCOSITY);
      double density = fluid.getDensity("kg/m3");
      double velocity = massFlux / density;
      double reynolds = massFlux * tubingDiameter / fluid.getViscosity("kg/msec");
      double darcy = FrictionFactorCalculator.calcDarcyFrictionFactor(reynolds, tubingRoughness / tubingDiameter);
      double friction = darcy * massFlux * velocity / (2.0 * tubingDiameter);
      double next;
      if (fluid.getNumberOfPhases() == 1 && fluid.hasPhaseType("gas")) {
        // Approximate rho = k p within this interval (constant Z and T). Multiplying Darcy-Weisbach by
        // 2p gives d(p^2)/ds = 2 k g sin(theta) p^2 + f G^2/(D k). Integrate in Pa to avoid
        // extrapolating the large low-pressure velocity down the whole well. expm1 handles shallow wells.
        double exponent = 2.0 * density / sample * gravity * length;
        double weight = exponent == 0.0 ? 1.0 : Math.expm1(exponent) / exponent;
        next = Math.sqrt(pressure * pressure * Math.exp(exponent) + 2.0 * sample * friction * length * weight);
      } else {
        double headDensity = drift ? driftDensity(fluid, density, velocity) : density;
        next = pressure + length * (headDensity * gravity + friction);
      }
      sample = next;
    }
    return sample / 1e5;
  }

  /**
   * Apply Zuber-Findlay slip only where both phases exist. Use the no-slip gas volume fraction for the superficial
   * velocity and combine the liquid volumes when water and oil coexist.
   *
   * @param fluid flashed tubing sample
   * @param density homogeneous mixture density in kg/m3
   * @param velocity mixture velocity in m/s
   * @return hydrostatic density in kg/m3
   */
  private double driftDensity(SystemInterface fluid, double density, double velocity) {
    if (fluid.getNumberOfPhases() < 2 || !fluid.hasPhaseType("gas")) {
      return density;
    }
    double gasFraction = fluid.getCorrectedVolumeFraction(fluid.getPhaseIndex("gas"));
    if (gasFraction <= 0.0 || gasFraction >= 1.0) {
      return density;
    }
    double gas = fluid.getPhase("gas").getDensity("kg/m3");
    double liquid = (density - gasFraction * gas) / (1.0 - gasFraction);
    if (liquid <= gas) {
      return density;
    }
    // Retain the bubbly-flow screening assumptions C0 = 1.2 and sigma = 0.02 N/m in the Harmathy drift speed.
    double drift = 1.53 * Math.pow(0.02 * 9.81 * (liquid - gas) / (liquid * liquid), 0.25);
    double voidFraction = gasFraction * velocity / (1.2 * velocity + drift);
    return voidFraction * gas + (1.0 - voidFraction) * liquid;
  }

  /**
   * Evaluate full correlations once at the IPR pressure instead of nesting an inverse tubing solve.
   *
   * @param rate flow in Sm3/day
   * @param bhp inflow pressure in bara
   * @return signed pressure mismatch in bar
   */
  private double pressureResidual(double rate, double bhp) {
    switch (vlpSolverMode) {
    case SIMPLIFIED:
    case TWO_FLUID:
    case DRIFT_FLUX:
      return bhp - calculateVLP_BHP(rate);
    default:
      if (targetWellheadPressure <= 1.0) {
        return Double.NaN;
      }
      if (bhp <= 0.0) {
        return -targetWellheadPressure;
      }
      // Use the flowing limit at shut-in so that the hydrostatic column is retained.
      return tubingPressure(Math.max(rate, 1e-6), bhp) - targetWellheadPressure;
    }
  }

  /**
   * Invert the forward tubing calculation for standalone curves and multilayer wells.
   *
   * @param flowRate rate in Sm3/day
   * @return required bottom-hole pressure in bara or NaN if no root was resolved
   */
  private double calculateVLP_BHP_Full(double flowRate) {
    if (targetWellheadPressure <= 1.0) {
      return Double.NaN;
    }
    double low = 1.0;
    double high = Math.max(reservoirPressure, targetWellheadPressure + 50.0);
    for (int i = 0; i < 8 && tubingPressure(flowRate, high) < targetWellheadPressure; i++) {
      high *= 1.5;
    }
    for (int i = 0; i < 40; i++) {
      double bhp = (low + high) / 2.0;
      double error = tubingPressure(flowRate, bhp) - targetWellheadPressure;
      if (!Double.isFinite(error)) {
        return Double.NaN;
      }
      if (Math.abs(error) < pressureTolerance()) {
        return bhp;
      }
      if (error < 0.0) {
        low = bhp;
      } else {
        high = bhp;
      }
    }
    return Double.NaN;
  }

  /**
   * Integrate from the specified bottom-hole state to the wellhead.
   *
   * @param flowRate rate in Sm3/day
   * @param bhp bottom-hole pressure in bara
   * @return wellhead pressure in bara
   */
  private double tubingPressure(double flowRate, double bhp) {
    // Create temporary tubing model
    SystemInterface tempFluid = reservoirStream.getThermoSystem().clone();
    tempFluid.setTotalFlowRate(flowRate / 86400.0, "Sm3/sec");

    Stream tempStream = new Stream("temp", tempFluid);
    tempFluid.setPressure(bhp, "bara");
    tempFluid.setTemperature(bhTemperature, "K");
    tempStream.run();

    TubingPerformance tempTubing = new TubingPerformance("temp VLP", tempStream);
    tempTubing.setTubingLength(tubingLength, "m");
    tempTubing.setTubingDiameter(tubingDiameter, "m");
    tempTubing.setWallRoughness(tubingRoughness, "m");
    tempTubing.setInclination(tubingInclination);
    tempTubing.setPressureDropCorrelation(pdCorrelation);
    tempTubing.setTemperatureModel(tempModel);
    tempTubing.setBottomHoleTemperature(bhTemperature, "K");
    tempTubing.setWellheadTemperature(whTemperature, "K");

    tempTubing.run(UUID.randomUUID());
    return tempTubing.getWellheadPressure("bara");
  }

  /**
   * Keep clipped tubing pressures outside the acceptance interval. TubingPerformance floors pressure at 1 bara.
   *
   * @return allowable residual in bar, zero if the target is outside the full solver range
   */
  private double pressureTolerance() {
    switch (vlpSolverMode) {
    case SIMPLIFIED:
    case DRIFT_FLUX:
    case TWO_FLUID:
      return tolerance;
    default:
      return Math.max(0.0, Math.min(tolerance, targetWellheadPressure - 1.0));
    }
  }

  /**
   * Two-fluid VLP calculation.
   *
   * <p>
   * Uses a simplified two-fluid model with separate momentum balances for each phase. This is the most accurate
   * approach for complex flow patterns but also the slowest.
   * </p>
   *
   * <p>
   * Solves coupled gas and liquid momentum equations accounting for:
   * </p>
   * <ul>
   * <li>Interfacial friction between phases</li>
   * <li>Wall friction for each phase</li>
   * <li>Gravitational effects</li>
   * <li>Phase acceleration</li>
   * </ul>
   *
   * @param flowRate flow rate in Sm3/day
   * @return calculated bottom-hole pressure in bara
   */
  private double calculateVLP_BHP_TwoFluid(double flowRate) {
    // VLP uses intensive properties; apply the requested rate only to the velocities below.
    // Retain the reference inventory to avoid roundoff at shut-in and near-zero trial rates.
    SystemInterface tempFluid = reservoirStream.getThermoSystem().clone();

    // March up the tubing from wellhead to bottomhole
    int numSegments = 20;
    double segmentLength = tubingLength / numSegments;
    double currentPressure = targetWellheadPressure;
    double currentTemp = whTemperature;
    double tempGradient = (bhTemperature - whTemperature) / tubingLength;
    double area = Math.PI * Math.pow(tubingDiameter / 2.0, 2);

    for (int seg = 0; seg < numSegments; seg++) {
      // Update fluid properties at current conditions
      tempFluid.setPressure(currentPressure, "bara");
      tempFluid.setTemperature(currentTemp, "K");
      ThermodynamicOperations ops = new ThermodynamicOperations(tempFluid);
      ops.TPflash();
      tempFluid.initProperties();

      // Get phase properties
      double rhoL = 800.0;
      double rhoG = 50.0;
      double muL = 0.001;
      double alphaL = 0.5;
      double alphaG = 0.5;

      if (tempFluid.hasPhaseType("gas")) {
        rhoG = tempFluid.getPhase("gas").getDensity("kg/m3");
        alphaG = tempFluid.getPhase("gas").getBeta();
      }
      if (tempFluid.hasPhaseType("oil")) {
        rhoL = tempFluid.getPhase("oil").getDensity("kg/m3");
        muL = tempFluid.getPhase("oil").getViscosity("kg/msec");
        alphaL = 1.0 - alphaG;
      } else if (tempFluid.hasPhaseType("aqueous")) {
        rhoL = tempFluid.getPhase("aqueous").getDensity("kg/m3");
        muL = tempFluid.getPhase("aqueous").getViscosity("kg/msec");
        alphaL = 1.0 - alphaG;
      }

      // Superficial velocities
      double massFlow = flowRate / 86400.0 * tempFluid.getDensity("kg/m3");
      double vsg = alphaG * massFlow / (rhoG * area + 1e-10);
      double vsl = alphaL * massFlow / (rhoL * area + 1e-10);

      // Wall shear stress (simplified)
      double tauWG = 0.5 * 0.02 * rhoG * vsg * vsg;
      double tauWL = 0.5 * 0.02 * rhoL * vsl * vsl;

      // Interfacial friction factor (for future extension)
      // double fi = 0.005;

      // Gravitational term
      double sinTheta = Math.sin(Math.toRadians(tubingInclination));
      double rhoMix = alphaG * rhoG + alphaL * rhoL;
      double gravityDP = rhoMix * 9.81 * sinTheta * segmentLength / 1e5;

      // Friction pressure drop
      double frictionDP = (alphaG * tauWG + alphaL * tauWL) * 4.0 / tubingDiameter * segmentLength / 1e5;

      // Total pressure change for segment (bara)
      double dP = gravityDP + frictionDP;
      currentPressure += dP;
      currentTemp += tempGradient * segmentLength;
    }

    return Math.max(targetWellheadPressure, Math.min(currentPressure, reservoirPressure * 1.5));
  }

  /**
   * Estimate initial flow rate for iteration.
   *
   * @return estimated initial flow rate in Sm3/day
   */
  private double estimateInitialFlowRate() {
    switch (iprModel) {
    case VOGEL:
      return vogelQmax * 0.5;
    case FETKOVICH:
      return fetkovichC * Math.pow(Math.pow(reservoirPressure, 2) * 0.5, fetkovichN);
    case PRODUCTION_INDEX:
    default:
      return (linearProductivityIndex ? linearIndex() * reservoirPressure
          : productivityIndex * Math.pow(reservoirPressure, 2)) * 0.3;
    }
  }

  /**
   * Generate IPR curve (Inflow Performance Relationship).
   *
   * @param pressurePoints number of pressure points
   * @return 2D array: [0]=flow rates (Sm3/day), [1]=bottom-hole pressures (bara)
   */
  public double[][] generateIPRCurve(int pressurePoints) {
    double[] flows = new double[pressurePoints];
    double[] bhps = new double[pressurePoints];

    for (int i = 0; i < pressurePoints; i++) {
      double bhp = reservoirPressure * (1.0 - (double) i / (pressurePoints - 1));
      bhps[i] = bhp;
      flows[i] = calculateFlowFromIPR(bhp);
    }

    return new double[][] {flows, bhps};
  }

  /**
   * Calculate flow rate from IPR at a given BHP.
   *
   * @param bhp bottom-hole pressure in bara
   * @return calculated flow rate in Sm3/day
   */
  private double calculateFlowFromIPR(double bhp) {
    switch (iprModel) {
    case VOGEL:
      double ratio = bhp / reservoirPressure;
      return vogelQmax * (1.0 - 0.2 * ratio - 0.8 * ratio * ratio);
    case FETKOVICH:
      return fetkovichC * Math.pow(Math.pow(reservoirPressure, 2) - Math.pow(bhp, 2), fetkovichN);
    case BACKPRESSURE:
      double drawdown = Math.pow(reservoirPressure, 2) - Math.pow(bhp, 2);
      // Solve a*q + b*q² = drawdown
      if (backpressureB == 0)
        return drawdown / backpressureA;
      double disc = Math.pow(backpressureA, 2) + 4 * backpressureB * drawdown;
      return (-backpressureA + Math.sqrt(disc)) / (2 * backpressureB);
    case PRODUCTION_INDEX:
    default:
      return linearProductivityIndex ? linearIndex() * (reservoirPressure - bhp)
          : productivityIndex * (Math.pow(reservoirPressure, 2) - Math.pow(bhp, 2));
    }
  }

  /**
   * Generate VLP curve for a range of flow rates.
   *
   * @param flowRates array of flow rates (Sm3/day)
   * @return 2D array: [0]=flow rates, [1]=required BHP (bara)
   */
  public double[][] generateVLPCurve(double[] flowRates) {
    double[] bhps = new double[flowRates.length];

    for (int i = 0; i < flowRates.length; i++) {
      bhps[i] = calculateVLP_BHP(flowRates[i]);
    }

    return new double[][] {flowRates, bhps};
  }

  // Getters for results

  /**
   * Get the calculated operating flow rate.
   *
   * @param unit flow rate unit (Sm3/day, MSm3/day, kg/hr, bbl/day or Mscf/day)
   * @return operating flow rate
   * @throws IllegalArgumentException for an unsupported unit
   */
  public double getOperatingFlowRate(String unit) {
    double sm3day = operatingFlowRate;
    switch (unit.toLowerCase()) {
    case "bbl/day":
      return sm3day / 0.158987;
    case "msm3/day":
      return sm3day / 1.0e6;
    case "mscf/day":
      return sm3day / 28.3168;
    case "kg/hr":
      return convertRate(sm3day, "Sm3/day", "kg/hr");
    case "sm3/day":
      return sm3day;
    default:
      throw new IllegalArgumentException("Unsupported operating flow unit: " + unit);
    }
  }

  /**
   * Check whether the latest IPR/VLP operating-point solve met the pressure tolerance.
   *
   * @return {@code true} when the latest solve converged
   */
  public boolean isOperatingPointConverged() {
    return operatingPointConverged;
  }

  /**
   * Get the signed pressure residual from the latest operating-point solve.
   *
   * <p>
   * Full single-well tubing modes report calculated minus target wellhead pressure. Other modes report
   * {@code BHP_IPR - BHP_VLP} at the stored operating flow rate.
   * </p>
   *
   * @param unit pressure-difference unit ("bar" or "psi")
   * @return signed operating-point pressure residual
   */
  public double getOperatingPointResidual(String unit) {
    if (unit.equalsIgnoreCase("psi")) {
      return operatingPointResidual * 14.5038;
    }
    return operatingPointResidual;
  }

  /**
   * Get the number of iterations used by the latest operating-point solve.
   *
   * @return operating-point solver iterations
   */
  public int getOperatingPointIterations() {
    return operatingPointIterations;
  }

  /**
   * Get the calculated bottom-hole pressure.
   *
   * @param unit pressure unit
   * @return bottom-hole pressure
   */
  public double getBottomHolePressure(String unit) {
    switch (unit.toLowerCase()) {
    case "psia":
      return operatingBHP * 14.5038;
    case "barg":
      return operatingBHP - 1.01325;
    default:
      return operatingBHP;
    }
  }

  /**
   * Get the target wellhead pressure.
   *
   * @param unit pressure unit
   * @return wellhead pressure
   */
  public double getWellheadPressure(String unit) {
    switch (unit.toLowerCase()) {
    case "psia":
      return targetWellheadPressure * 14.5038;
    case "barg":
      return targetWellheadPressure - 1.01325;
    default:
      return targetWellheadPressure;
    }
  }

  /**
   * Get reservoir pressure.
   *
   * @param unit pressure unit
   * @return reservoir pressure
   */
  public double getReservoirPressure(String unit) {
    switch (unit.toLowerCase()) {
    case "psia":
      return reservoirPressure * 14.5038;
    case "barg":
      return reservoirPressure - 1.01325;
    default:
      return reservoirPressure;
    }
  }

  /**
   * Get outlet stream.
   *
   * @return outlet stream at wellhead conditions
   */
  public StreamInterface getOutletStream() {
    return outletStream;
  }

  /**
   * Get flow rates from individual layers (for commingled wells).
   *
   * @param unit flow rate unit
   * @return array of layer flow rates
   */
  public double[] getLayerFlowRates(String unit) {
    double[] rates = new double[layers.size()];
    for (int i = 0; i < layers.size(); i++) {
      double sm3day = layers.get(i).calculatedRate;
      switch (unit.toLowerCase()) {
      case "bbl/day":
        rates[i] = sm3day / 0.158987;
        break;
      case "msm3/day":
        rates[i] = sm3day / 1.0e6;
        break;
      default:
        rates[i] = sm3day;
      }
    }
    return rates;
  }

  /**
   * Get the internal WellFlow (IPR) component.
   *
   * @return WellFlow instance
   */
  public WellFlow getWellFlowIPR() {
    return wellFlowIPR;
  }

  /**
   * Get the internal TubingPerformance (VLP) component.
   *
   * @return TubingPerformance instance
   */
  public TubingPerformance getTubingVLP() {
    return tubingVLP;
  }

  /**
   * Get drawdown (reservoir pressure - BHP).
   *
   * @param unit pressure unit
   * @return drawdown (always non-negative)
   */
  public double getDrawdown(String unit) {
    double dd = Math.max(0.0, reservoirPressure - operatingBHP);
    switch (unit.toLowerCase()) {
    case "psia":
      return dd * 14.5038;
    case "barg":
      return dd;
    default:
      return dd;
    }
  }

  /**
   * Get productivity index from last calculation.
   *
   * @return effective PI in the configured pressure basis (Sm3/day/bar for linear PI, otherwise Sm3/day/bar²)
   */
  public double getEffectiveProductivityIndex() {
    if (!Double.isNaN(operatingFlowRate) && !Double.isNaN(operatingBHP)) {
      return linearProductivityIndex ? operatingFlowRate / (reservoirPressure - operatingBHP)
          : operatingFlowRate / (Math.pow(reservoirPressure, 2) - Math.pow(operatingBHP, 2));
    }
    return linearProductivityIndex ? linearIndex() : productivityIndex;
  }
}
