package neqsim.process.equipment.heatexchanger;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.SolidFormationCheck;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * LNG cryogenic multi-stream heat exchanger model (plate-fin / brazed aluminium).
 *
 * <p>
 * Provides a comprehensive set of capabilities for MCHE design and analysis:
 * </p>
 * <ol>
 * <li><b>Rigorous H-T curves</b> &mdash; TP-flash along every stream; hot and cold side compared at equal heat
 * (P1).</li>
 * <li><b>Per-stream pressure drop</b> &mdash; linear or correlated P interpolation (P2).</li>
 * <li><b>Exergy analysis</b> &mdash; zone-by-zone entropy generation and eta-II (P3).</li>
 * <li><b>Adaptive zone refinement</b> &mdash; auto-refines near phase boundaries (P4).</li>
 * <li><b>Manglik-Bergles fin correlations</b> &mdash; offset-strip j/f factors (P5).</li>
 * <li><b>Two-phase pressure drop</b> &mdash; Lockhart-Martinelli separated flow (P6).</li>
 * <li><b>Dynamic cool-down transient</b> &mdash; lumped thermal mass, limited by the cooling gas flow (P7).</li>
 * <li><b>Core sizing</b> &mdash; BAHX L x W x H from duty and fin geometry (P8).</li>
 * <li><b>Freeze-out detection</b> &mdash; solid CO2 per zone at the composition of the stream (P9).</li>
 * <li><b>Flow maldistribution</b> &mdash; MITA correction factor (P10).</li>
 * </ol>
 *
 * @author NeqSim
 * @version 4.0
 */
public class LNGHeatExchanger extends MultiStreamHeatExchanger2 {
  private static final long serialVersionUID = 1004;
  private static final Logger logger = LogManager.getLogger(LNGHeatExchanger.class);

  /** Default reference temperature for exergy calculations: 15 deg C (288.15 K). */
  private static final double DEFAULT_REFERENCE_TEMP_K = 288.15;

  /** CO2 triple point temperature in deg C. No fluid gives solid CO2 above it at the pressures of an exchanger. */
  private static final double CO2_TRIPLE_POINT_C = -56.6;

  /** Largest share of the temperature difference to the cooling gas that one cool-down substep removes. */
  private static final double LARGEST_COOLDOWN_SUBSTEP = 0.05;

  /** Temperature difference in kelvin at which the core counts as being as cold as the cooling gas. */
  private static final double COOLDOWN_FINISHED_K = 1.0e-9;

  /** Temperature step in kelvin at which the search for a phase boundary along a stream stops. */
  private static final double PHASE_BOUNDARY_TOLERANCE_K = 0.05;

  /** Largest number of extra flashes per stream in the search for phase boundaries. */
  private static final int MAX_PHASE_BOUNDARY_FLASHES = 60;

  /** Shortest part of the exchanger that is evaluated, as share of the heat. Shorter parts are rounding errors. */
  private static final double SMALLEST_HEAT_SHARE = 1.0e-9;

  /** Chisholm constant for turbulent flow of both phases. It is the largest and gives the largest pressure drop. */
  private static final double CHISHOLM_TURBULENT = 20.0;

  /** Mercury safe limit in ppb for aluminium BAHX. */
  private static final double MERCURY_SAFE_LIMIT_PPB = 10.0;

  // ═══════════════════════════════════════════════════════════════════
  // Inner data classes
  // ═══════════════════════════════════════════════════════════════════

  /**
   * Plate-fin geometry for offset-strip, wavy, plain, or perforated fins.
   *
   * <p>
   * Used by the Manglik-Bergles correlations (P5) to compute heat-transfer (j) and friction (f) factors and by core
   * sizing (P8) to determine exchanger dimensions.
   * </p>
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class FinGeometry implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Fin type. */
    private String type = "offset-strip";
    /** Fin height in metres. */
    private double finHeight = 0.006;
    /** Fin thickness in metres. */
    private double finThickness = 0.0003;
    /** Fin pitch (centre-to-centre spacing) in metres. */
    private double finPitch = 0.0016;
    /** Offset strip length in metres (for offset-strip fins). */
    private double stripLength = 0.003;
    /** Plate (parting sheet) thickness in metres. */
    private double plateThickness = 0.0016;
    /** Fin thermal conductivity in W/(m K) — aluminium default. */
    private double finConductivity = 170.0;

    /**
     * Default constructor with standard BAHX fin geometry.
     */
    public FinGeometry() {
    }

    /**
     * Construct with key dimensions.
     *
     * @param finHeight fin height in m
     * @param finPitch fin pitch in m
     * @param finThickness fin thickness in m
     * @param stripLength offset strip length in m
     */
    public FinGeometry(double finHeight, double finPitch, double finThickness, double stripLength) {
      this.finHeight = finHeight;
      this.finPitch = finPitch;
      this.finThickness = finThickness;
      this.stripLength = stripLength;
    }

    /**
     * Get the hydraulic diameter.
     *
     * @return hydraulic diameter in m
     */
    public double getHydraulicDiameter() {
      double s = finPitch - finThickness;
      double h = finHeight - finThickness;
      return 4.0 * s * h * stripLength
          / (2.0 * (s * stripLength + h * stripLength + finThickness * h * s / stripLength) + finThickness * s);
    }

    /**
     * Get the free-flow area per unit frontal area.
     *
     * @return sigma ratio (dimensionless)
     */
    public double getSigma() {
      double s = finPitch - finThickness;
      double h = finHeight - finThickness;
      return s * h / (finPitch * (finHeight + plateThickness));
    }

    /**
     * Get surface area density (m2/m3).
     *
     * @return beta in m2/m3
     */
    public double getBeta() {
      return 4.0 * getSigma() / getHydraulicDiameter();
    }

    // ── Getters and setters ──

    /** @return fin type string */
    public String getType() {
      return type;
    }

    /** @param type fin type */
    public void setType(String type) {
      this.type = type;
    }

    /** @return fin height in m */
    public double getFinHeight() {
      return finHeight;
    }

    /** @param finHeight fin height in m */
    public void setFinHeight(double finHeight) {
      this.finHeight = finHeight;
    }

    /** @return fin thickness in m */
    public double getFinThickness() {
      return finThickness;
    }

    /** @param finThickness fin thickness in m */
    public void setFinThickness(double finThickness) {
      this.finThickness = finThickness;
    }

    /** @return fin pitch in m */
    public double getFinPitch() {
      return finPitch;
    }

    /** @param finPitch fin pitch in m */
    public void setFinPitch(double finPitch) {
      this.finPitch = finPitch;
    }

    /** @return strip length in m */
    public double getStripLength() {
      return stripLength;
    }

    /** @param stripLength strip length in m */
    public void setStripLength(double stripLength) {
      this.stripLength = stripLength;
    }

    /** @return plate thickness in m */
    public double getPlateThickness() {
      return plateThickness;
    }

    /** @param plateThickness plate thickness in m */
    public void setPlateThickness(double plateThickness) {
      this.plateThickness = plateThickness;
    }

    /** @return fin thermal conductivity in W/(m K) */
    public double getFinConductivity() {
      return finConductivity;
    }

    /** @param finConductivity fin conductivity in W/(m K) */
    public void setFinConductivity(double finConductivity) {
      this.finConductivity = finConductivity;
    }
  }

  /**
   * BAHX core geometry for sizing results (P8).
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class CoreGeometry implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Core length in metres (flow direction). */
    private double length = 0.0;
    /** Core width in metres (perpendicular to flow, header direction). */
    private double width = 0.0;
    /** Core height (stack-up) in metres. */
    private double height = 0.0;
    /** Number of layers per stream. */
    private int numberOfLayers = 10;
    /** Core weight in kg. */
    private double weight = 0.0;

    /**
     * Default constructor.
     */
    public CoreGeometry() {
    }

    /** @return core length in m */
    public double getLength() {
      return length;
    }

    /** @param length core length in m */
    public void setLength(double length) {
      this.length = length;
    }

    /** @return core width in m */
    public double getWidth() {
      return width;
    }

    /** @param width core width in m */
    public void setWidth(double width) {
      this.width = width;
    }

    /** @return core height in m */
    public double getHeight() {
      return height;
    }

    /** @param height core height in m */
    public void setHeight(double height) {
      this.height = height;
    }

    /** @return number of layers */
    public int getNumberOfLayers() {
      return numberOfLayers;
    }

    /** @param numberOfLayers number of layers */
    public void setNumberOfLayers(int numberOfLayers) {
      this.numberOfLayers = numberOfLayers;
    }

    /** @return weight in kg */
    public double getWeight() {
      return weight;
    }

    /** @param weight core weight in kg */
    public void setWeight(double weight) {
      this.weight = weight;
    }

    /** @return core volume in m3 */
    public double getVolume() {
      return length * width * height;
    }
  }

  /**
   * State of one stream at one position along its own path through the exchanger.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class StreamState {
    /** Position as share of the temperature change, 0 at the inlet and 1 at the outlet. */
    private final double position;
    /** Temperature in degrees Celsius. */
    private final double temperatureC;
    /** Specific enthalpy in kJ/kg. */
    private final double enthalpy;
    /** Specific entropy in kJ/(kg K). */
    private final double entropy;
    /** Types of the phases that are present. A change between two states shows a phase boundary. */
    private final String phases;
    /** Phase split and transport properties, or null when the pressure drop is not calculated. */
    private final PassageFluid passageFluid;
    /** Fugacity of CO2 divided by that of solid CO2. Solid forms at 1. NaN when it is not calculated. */
    private final double co2SaturationRatio;

    /**
     * Read the state from an initialized fluid.
     *
     * @param position share of the temperature change, 0 at the inlet and 1 at the outlet
     * @param temperatureC temperature in degrees Celsius
     * @param fluid initialized fluid
     * @param passageFluid phase split and transport properties, or null
     * @param co2SaturationRatio fugacity of CO2 divided by that of solid CO2, or NaN
     */
    private StreamState(double position, double temperatureC, SystemInterface fluid, PassageFluid passageFluid,
        double co2SaturationRatio) {
      this.position = position;
      this.temperatureC = temperatureC;
      this.enthalpy = fluid.getEnthalpy("kJ/kg");
      this.entropy = fluid.getEntropy("kJ/kgK");
      this.passageFluid = passageFluid;
      this.co2SaturationRatio = co2SaturationRatio;
      StringBuilder types = new StringBuilder();
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        types.append(fluid.getPhase(phase).getPhaseTypeName()).append(';');
      }
      this.phases = types.toString();
    }
  }

  /**
   * Gas and liquid in a passage. A phase that is absent has NaN for density and viscosity.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class PassageFluid {
    /** Mass fraction of gas. */
    private final double quality;
    /** Liquid density in kg/m3. */
    private final double liquidDensity;
    /** Liquid viscosity in Pa s. */
    private final double liquidViscosity;
    /** Gas density in kg/m3. */
    private final double gasDensity;
    /** Gas viscosity in Pa s. */
    private final double gasViscosity;

    /**
     * Create a passage state.
     *
     * @param quality mass fraction of gas
     * @param liquidDensity liquid density in kg/m3, or NaN
     * @param liquidViscosity liquid viscosity in Pa s, or NaN
     * @param gasDensity gas density in kg/m3, or NaN
     * @param gasViscosity gas viscosity in Pa s, or NaN
     */
    private PassageFluid(double quality, double liquidDensity, double liquidViscosity, double gasDensity,
        double gasViscosity) {
      this.quality = quality;
      this.liquidDensity = liquidDensity;
      this.liquidViscosity = liquidViscosity;
      this.gasDensity = gasDensity;
      this.gasViscosity = gasViscosity;
    }

    /**
     * Read the phase split and the transport properties of a flashed fluid. All phases that are not gas are treated as
     * one liquid, with volumes added and viscosities weighted by mass.
     *
     * @param fluid flashed fluid with thermodynamic properties
     * @return passage state
     */
    private static PassageFluid of(SystemInterface fluid) {
      fluid.initPhysicalProperties();
      double gasMass = 0.0;
      double gasDensity = Double.NaN;
      double gasViscosity = Double.NaN;
      double liquidMass = 0.0;
      double liquidVolume = 0.0;
      double liquidMassViscosity = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        double massFraction = fluid.getWtFraction(phase);
        double density = fluid.getPhase(phase).getDensity("kg/m3");
        double viscosity = fluid.getPhase(phase).getViscosity("kg/msec");
        if (fluid.getPhase(phase).getType() == PhaseType.GAS) {
          gasMass += massFraction;
          gasDensity = density;
          gasViscosity = viscosity;
        } else {
          liquidMass += massFraction;
          liquidVolume += massFraction / density;
          liquidMassViscosity += massFraction * viscosity;
        }
      }
      boolean hasLiquid = liquidMass > 0.0;
      return new PassageFluid(gasMass / (gasMass + liquidMass), hasLiquid ? liquidMass / liquidVolume : Double.NaN,
          hasLiquid ? liquidMassViscosity / liquidMass : Double.NaN, gasDensity, gasViscosity);
    }

    /**
     * Interpolate between two passage states. A property of a phase that exists at one end only is taken from that end.
     *
     * @param next state at the other end
     * @param share share of the way to the other end, 0 to 1
     * @return state in between
     */
    private PassageFluid towards(PassageFluid next, double share) {
      return new PassageFluid(quality + share * (next.quality - quality),
          between(liquidDensity, next.liquidDensity, share), between(liquidViscosity, next.liquidViscosity, share),
          between(gasDensity, next.gasDensity, share), between(gasViscosity, next.gasViscosity, share));
    }

    /**
     * Interpolate one property that can be absent at either end.
     *
     * @param first value at the start, or NaN
     * @param second value at the end, or NaN
     * @param share share of the way to the end, 0 to 1
     * @return interpolated value, or NaN when it is absent at both ends
     */
    private static double between(double first, double second, double share) {
      if (Double.isNaN(first)) {
        return second;
      }
      return Double.isNaN(second) ? first : first + share * (second - first);
    }
  }

  /**
   * Snapshot of a single time step in a cool-down transient (P7).
   *
   * @author NeqSim
   * @version 1.0
   */
  public static class TransientPoint implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Time in hours. */
    public final double timeHours;
    /** Average metal temperature in deg C. */
    public final double metalTempC;
    /** Fluid outlet temperature in deg C. */
    public final double fluidOutTempC;
    /** Instantaneous duty in kW. */
    public final double dutyKW;

    /**
     * Construct a transient data point.
     *
     * @param timeHours time in hours
     * @param metalTempC average metal temperature in deg C
     * @param fluidOutTempC fluid outlet temperature in deg C
     * @param dutyKW instantaneous duty in kW
     */
    public TransientPoint(double timeHours, double metalTempC, double fluidOutTempC, double dutyKW) {
      this.timeHours = timeHours;
      this.metalTempC = metalTempC;
      this.fluidOutTempC = fluidOutTempC;
      this.dutyKW = dutyKW;
    }
  }

  // ── Configuration fields ─────────────────────────────────────────────

  /** Number of axial zones for discretisation. */
  private int numberOfZones = 20;

  /** Exchanger type description. */
  private String exchangerType = "BAHX";

  /** Reference temperature for exergy calculations (K). */
  private double referenceTemperatureK = DEFAULT_REFERENCE_TEMP_K;

  /** Whether to enable adaptive zone refinement (P4). */
  private boolean adaptiveRefinement = false;

  /** Maximum zones after adaptive refinement (P4). */
  private int maxAdaptiveZones = 100;

  /** Enthalpy gradient threshold for adaptive refinement (P4). */
  private double adaptiveThresholdFactor = 2.0;

  /** Whether one thermodynamic state is reused while scanning each stream's zones. */
  private boolean reuseZoneFlashState = true;

  /** Flow maldistribution factor applied to MITA (P10). 1.0 = ideal. */
  private double flowMaldistributionFactor = 1.0;

  /** Maximum allowable thermal gradient in deg C per meter (thermal stress). */
  private double maxAllowableThermalGradient = 5.0;

  /** Fin geometry per stream (P5), null entries use no fin correlation. */
  private List<FinGeometry> streamFinGeometry = new ArrayList<>();

  /** Core geometry for sizing (P8). */
  private CoreGeometry coreGeometry = new CoreGeometry();

  /** Core thermal mass in kJ/K for transient model (P7). */
  private double coreThermalMassKJK = 0.0;

  // ── Stream tracking ──────────────────────────────────────────────────

  /** Whether each registered stream is hot (true) or cold (false). */
  private List<Boolean> registeredIsHot = new ArrayList<>();

  /** Pressure drop per registered stream (bar). Zero means isobaric. */
  private List<Double> streamPressureDrops = new ArrayList<>();

  /** Manual hot/cold hints for pending streams (before registration). */
  private List<Boolean> pendingIsHot = new ArrayList<>();

  /** Number of registered streams (tracked because parent has no accessor). */
  private int streamCount = 0;

  /** Pending streams from addInStream() or list constructor. */
  private transient List<StreamInterface> pendingStreams = new ArrayList<>();

  // ── Result fields ────────────────────────────────────────────────────

  /** Minimum internal temperature approach across all zones (deg C). */
  private double minimumInternalTemperatureApproach = Double.MAX_VALUE;

  /** Zone index (0-based from cold end) where MITA occurs. */
  private int mitaZoneIndex = -1;

  /** Per-zone UA values (W/K). */
  private double[] uaPerZone;

  /** Per-zone minimum temperature approach (deg C). */
  private double[] mitaPerZone;

  /** Hot composite curve [nPoints][2]: col 0 = cumulative duty (kW), col 1 = temp (deg C). */
  private double[][] hotCompositeCurve;

  /** Cold composite curve [nPoints][2]: col 0 = cumulative duty (kW), col 1 = temp (deg C). */
  private double[][] coldCompositeCurve;

  /** Per-zone exergy destruction (kW). */
  private double[] exergyDestructionPerZone;

  /** Total exergy destruction across all zones (kW). */
  private double totalExergyDestruction = 0.0;

  /** Energy balance residual at the solved exchanger state (kW). */
  private double solverEnergyBalanceResidualKW = Double.NaN;

  /** Whether zone duties close on both solved stream-side duties without profile correction. */
  private boolean compositeCurveClosureValid;

  /** Largest absolute composite-curve endpoint residual against the solved duty (kW). */
  private double compositeCurveDutyResidualKW = Double.NaN;

  /** Largest relative correction applied to match the solved per-stream loads. */
  private double compositeCurveProfileCorrectionFraction = Double.NaN;

  /** Whether the adiabatic exchanger boundary has nonnegative exergy destruction. */
  private boolean exergyBalanceValid;

  /** Second-law (exergetic) efficiency, dimensionless 0&ndash;1. */
  private double secondLawEfficiency = 0.0;

  /** Per-zone CO2 freeze-out risk flag (P9). */
  private boolean[] freezeOutRiskPerZone;

  /** Largest ratio of the CO2 fugacity to that of solid CO2 per zone (P9). */
  private double[] co2SaturationRatioPerZone;

  /** Warmest temperature per stream at which solid CO2 forms, in deg C (P9). */
  private double[] co2FreezeOutTemperatureC;

  /** Per-zone temperature in deg C for freeze-out assessment (P9). */
  private double[] zoneTempProfileHotC;

  /** Per-zone temperature in deg C for freeze-out assessment - cold side (P9). */
  private double[] zoneTempProfileColdC;

  /** Per-zone thermal gradient in deg C per metre (thermal stress). */
  private double[] thermalGradientPerZone;

  /** Whether any thermal-stress warning was triggered. */
  private boolean thermalStressWarning = false;

  /** Per-stream detailed pressure drop from correlations in bar (P5/P6). */
  private double[] computedStreamDP;

  /** Per-stream j-factor results (P5). */
  private double[] streamJFactor;

  /** Per-stream f-factor results (P5). */
  private double[] streamFFactor;

  /** Cool-down transient results (P7). */
  private List<TransientPoint> transientResults = new ArrayList<>();

  /** Time at which the last cool-down with a cooling gas reached its target in hours, or NaN (P7). */
  private double cooldownTimeHours = Double.NaN;

  /** Mercury risk assessment result. */
  private boolean mercuryRiskPresent = false;

  /** Mercury risk detail message. */
  private String mercuryRiskMessage = "";

  // ════════════════════════════════════════════════════════════════════
  // Constructors
  // ════════════════════════════════════════════════════════════════════

  /**
   * Constructor for LNGHeatExchanger.
   *
   * @param name name of the heat exchanger
   */
  public LNGHeatExchanger(String name) {
    super(name);
  }

  /**
   * Constructor for LNGHeatExchanger with initial streams.
   *
   * <p>
   * Streams are auto-classified as hot or cold based on inlet temperature when {@link #run(UUID)} is called. The hotter
   * stream(s) become hot and the colder one(s) become cold.
   * </p>
   *
   * @param name name of the heat exchanger
   * @param inStreams list of inlet streams
   */
  public LNGHeatExchanger(String name, List<StreamInterface> inStreams) {
    super(name);
    if (pendingStreams == null) {
      pendingStreams = new ArrayList<>();
    }
    for (StreamInterface s : inStreams) {
      pendingStreams.add(s);
    }
  }

  // ════════════════════════════════════════════════════════════════════
  // Stream management
  // ════════════════════════════════════════════════════════════════════

  /**
   * {@inheritDoc}
   *
   * <p>
   * Stores the stream for deferred registration. The stream will be auto-classified as hot or cold based on its inlet
   * temperature when {@link #run(UUID)} is called.
   * </p>
   */
  @Override
  public void addInStream(StreamInterface inStream) {
    if (pendingStreams == null) {
      pendingStreams = new ArrayList<>();
    }
    pendingStreams.add(inStream);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Also tracks the stream type and initialises pressure drop to zero.
   * </p>
   */
  @Override
  public void addInStreamMSHE(StreamInterface inStream, String streamType, Double outletTemp) {
    super.addInStreamMSHE(inStream, streamType, outletTemp);
    registeredIsHot.add("hot".equals(streamType));
    streamPressureDrops.add(0.0);
    streamCount++;
  }

  /**
   * Classify a pending stream as hot (being cooled) or cold (being heated).
   *
   * <p>
   * Must be called after {@link #addInStream(StreamInterface)} and before {@link #run(UUID)}. If not called, the
   * exchanger will auto-classify based on inlet temperatures.
   * </p>
   *
   * @param streamIndex 0-based index in the pending stream list
   * @param isHot true if the stream is hot (will be cooled)
   */
  public void setStreamIsHot(int streamIndex, boolean isHot) {
    while (pendingIsHot.size() <= streamIndex) {
      pendingIsHot.add(null);
    }
    pendingIsHot.set(streamIndex, isHot);
  }

  // ════════════════════════════════════════════════════════════════════
  // Configuration setters / getters
  // ════════════════════════════════════════════════════════════════════

  /**
   * Set the number of axial zones for discretisation.
   *
   * @param zones number of zones (must be &gt; 0)
   */
  public void setNumberOfZones(int zones) {
    if (zones < 1) {
      throw new IllegalArgumentException("numberOfZones must be positive, got " + zones);
    }
    this.numberOfZones = zones;
  }

  /**
   * Get the number of axial zones.
   *
   * @return number of zones
   */
  public int getNumberOfZones() {
    return numberOfZones;
  }

  /**
   * Set the exchanger type description.
   *
   * @param type exchanger type (e.g. "BAHX", "PCHE", "CWHE")
   */
  public void setExchangerType(String type) {
    this.exchangerType = type;
  }

  /**
   * Get the exchanger type description.
   *
   * @return exchanger type string
   */
  public String getExchangerType() {
    return exchangerType;
  }

  /**
   * Set the pressure drop for a specific stream (Priority 2).
   *
   * <p>
   * Pressure is linearly interpolated from inlet to outlet during the rigorous zone analysis. This shifts saturation
   * temperatures and affects pinch location, typically by 1&ndash;3 deg C for LNG exchangers.
   * </p>
   *
   * @param streamIndex 0-based index of the registered stream
   * @param deltaPBar pressure drop in bar (positive value)
   */
  public void setStreamPressureDrop(int streamIndex, double deltaPBar) {
    while (streamPressureDrops.size() <= streamIndex) {
      streamPressureDrops.add(0.0);
    }
    streamPressureDrops.set(streamIndex, deltaPBar);
  }

  /**
   * Get the pressure drop for a specific stream.
   *
   * @param streamIndex 0-based index
   * @return pressure drop in bar
   */
  public double getStreamPressureDrop(int streamIndex) {
    if (streamIndex < 0 || streamIndex >= streamPressureDrops.size()) {
      return 0.0;
    }
    return streamPressureDrops.get(streamIndex);
  }

  /**
   * Set the reference (dead-state) temperature for exergy calculations.
   *
   * @param tempC reference temperature in degrees Celsius (default 15 deg C)
   */
  public void setReferenceTemperature(double tempC) {
    if (!Double.isFinite(tempC) || tempC <= -273.15) {
      throw new IllegalArgumentException("reference temperature must be finite and above absolute zero");
    }
    this.referenceTemperatureK = tempC + 273.15;
  }

  /**
   * Get the reference temperature for exergy calculations.
   *
   * @return reference temperature in degrees Celsius
   */
  public double getReferenceTemperature() {
    return referenceTemperatureK - 273.15;
  }

  /**
   * Enable or disable adaptive zone refinement near phase boundaries (P4).
   *
   * <p>
   * When enabled, zones where the enthalpy gradient changes by more than {@link #setAdaptiveThresholdFactor(double)}
   * times the average are automatically subdivided.
   * </p>
   *
   * @param enabled true to enable adaptive refinement
   */
  public void setAdaptiveRefinement(boolean enabled) {
    this.adaptiveRefinement = enabled;
  }

  /**
   * Get whether adaptive zone refinement is enabled.
   *
   * @return true if adaptive refinement is enabled
   */
  public boolean getAdaptiveRefinement() {
    return adaptiveRefinement;
  }

  /**
   * Set the maximum number of zones after adaptive refinement (P4).
   *
   * @param max maximum zone count (must be greater than numberOfZones)
   */
  public void setMaxAdaptiveZones(int max) {
    this.maxAdaptiveZones = max;
  }

  /**
   * Get the maximum number of zones after adaptive refinement.
   *
   * @return maximum adaptive zone count
   */
  public int getMaxAdaptiveZones() {
    return maxAdaptiveZones;
  }

  /**
   * Set the threshold factor for adaptive zone refinement (P4).
   *
   * <p>
   * A zone is refined when its enthalpy gradient exceeds this factor times the average gradient. Default is 2.0.
   * </p>
   *
   * @param factor threshold factor (must be &gt; 1.0)
   */
  public void setAdaptiveThresholdFactor(double factor) {
    this.adaptiveThresholdFactor = factor;
  }

  /**
   * Get the adaptive threshold factor.
   *
   * @return threshold factor
   */
  public double getAdaptiveThresholdFactor() {
    return adaptiveThresholdFactor;
  }

  /**
   * Configure reuse of the thermodynamic state between adjacent zone flashes.
   *
   * <p>
   * Reuse is enabled by default. It avoids a fluid clone and a {@link ThermodynamicOperations} allocation at every zone
   * boundary and also supplies the previous zone solution as the initial state for the next TP flash. Disable it for
   * regression comparisons with the independent-zone implementation.
   * </p>
   *
   * @param enabled true to reuse one flash state per stream
   */
  public void setReuseZoneFlashState(boolean enabled) {
    this.reuseZoneFlashState = enabled;
  }

  /**
   * Get whether adjacent zone flashes reuse a thermodynamic state.
   *
   * @return true when one flash state is reused per stream
   */
  public boolean getReuseZoneFlashState() {
    return reuseZoneFlashState;
  }

  /**
   * Set the flow maldistribution correction factor (P10).
   *
   * <p>
   * Applies a penalty factor to the effective UA per zone and adjusts the computed MITA. A value of 1.0 means ideal (no
   * maldistribution). Typical BAHX maldistribution factors range from 0.85 to 0.95.
   * </p>
   *
   * @param factor correction factor, 0 &lt; factor &lt;= 1.0
   */
  public void setFlowMaldistributionFactor(double factor) {
    this.flowMaldistributionFactor = factor;
  }

  /**
   * Get the flow maldistribution correction factor.
   *
   * @return correction factor (1.0 = ideal)
   */
  public double getFlowMaldistributionFactor() {
    return flowMaldistributionFactor;
  }

  /**
   * Set the maximum allowable thermal gradient for stress assessment.
   *
   * <p>
   * Typical limit for aluminium BAHX is 5 deg C/m per API 662 Part II guidelines. The assessment compares the actual
   * zone-by-zone gradient against this limit and flags warnings.
   * </p>
   *
   * @param gradientCPerM maximum gradient in deg C per metre of core length
   */
  public void setMaxAllowableThermalGradient(double gradientCPerM) {
    this.maxAllowableThermalGradient = gradientCPerM;
  }

  /**
   * Get the maximum allowable thermal gradient.
   *
   * @return limit in deg C per metre
   */
  public double getMaxAllowableThermalGradient() {
    return maxAllowableThermalGradient;
  }

  /**
   * Set the fin geometry for a specific stream (P5).
   *
   * <p>
   * When fin geometry is set, the Manglik-Bergles correlations for offset-strip fins are used to compute heat-transfer
   * and friction factors. These are also used by core sizing (P8).
   * </p>
   *
   * @param streamIndex 0-based stream index
   * @param fin fin geometry object
   */
  public void setStreamFinGeometry(int streamIndex, FinGeometry fin) {
    while (streamFinGeometry.size() <= streamIndex) {
      streamFinGeometry.add(null);
    }
    streamFinGeometry.set(streamIndex, fin);
  }

  /**
   * Get the fin geometry for a specific stream.
   *
   * @param streamIndex 0-based stream index
   * @return fin geometry, or null if not set
   */
  public FinGeometry getStreamFinGeometry(int streamIndex) {
    if (streamIndex < 0 || streamIndex >= streamFinGeometry.size()) {
      return null;
    }
    return streamFinGeometry.get(streamIndex);
  }

  /**
   * Set the core geometry for sizing and transient analysis (P8, P7).
   *
   * @param geom core geometry object
   */
  public void setCoreGeometry(CoreGeometry geom) {
    this.coreGeometry = geom;
  }

  /**
   * Get the core geometry (may be populated by {@link #sizeCore()}).
   *
   * @return core geometry object
   */
  public CoreGeometry getCoreGeometry() {
    return coreGeometry;
  }

  /**
   * Set the core thermal mass for transient cool-down analysis (P7).
   *
   * <p>
   * The thermal mass is the product of core metal mass and specific heat capacity (m * Cp). Typical aluminium BAHX:
   * ~2700 kg/m3 * 0.9 kJ/(kg K) = 2430 kJ/(m3 K).
   * </p>
   *
   * @param thermalMassKJK core thermal mass in kJ/K
   */
  public void setCoreThermalMass(double thermalMassKJK) {
    this.coreThermalMassKJK = thermalMassKJK;
  }

  /**
   * Get the core thermal mass.
   *
   * @return thermal mass in kJ/K
   */
  public double getCoreThermalMass() {
    return coreThermalMassKJK;
  }

  // ════════════════════════════════════════════════════════════════════
  // Result getters
  // ════════════════════════════════════════════════════════════════════

  /**
   * Get the minimum internal temperature approach (MITA).
   *
   * <p>
   * This is the smallest difference between the hot and the cold composite curve at equal heat. It is read at every
   * kink of the two curves, also between the zone boundaries, so it can be smaller than the difference at any zone
   * boundary. A negative value is a temperature cross: the exchanger cannot work with these outlet temperatures.
   * </p>
   *
   * @return MITA in degrees (same value in K and C for a temperature difference)
   */
  public double getMITA() {
    return minimumInternalTemperatureApproach;
  }

  /**
   * Get the MITA in the specified unit.
   *
   * @param unit temperature unit ("K", "C") &mdash; delta-T is identical in both
   * @return MITA value
   */
  public double getMITA(String unit) {
    return minimumInternalTemperatureApproach;
  }

  /**
   * Check whether the hot side is colder than the cold side somewhere in the exchanger.
   *
   * @return true when {@link #getMITA()} is negative after a run
   */
  public boolean hasTemperatureCross() {
    return minimumInternalTemperatureApproach < 0.0;
  }

  /**
   * Get the zone index (0-based from cold end) where MITA occurs.
   *
   * @return zone index, or -1 if not yet computed
   */
  public int getMITAZoneIndex() {
    return mitaZoneIndex;
  }

  /**
   * Get the per-zone UA values. All zones transfer the same heat.
   *
   * @return array of UA values (W/K), length = numberOfZones. NaN in a zone where the temperature difference is zero or
   * negative, because no area can transfer that heat
   */
  public double[] getUAPerZone() {
    return uaPerZone != null ? uaPerZone.clone() : new double[0];
  }

  /**
   * Get the per-zone MITA values.
   *
   * @return array of temperature approaches (deg C), length = numberOfZones
   */
  public double[] getMITAPerZone() {
    return mitaPerZone != null ? mitaPerZone.clone() : new double[0];
  }

  /**
   * Get the hot composite curve data (from rigorous zone-by-zone flash).
   *
   * @return 2D array [numberOfZones+1][2] where col 0 = cumulative duty (kW) from cold end and col 1 = temperature (deg
   * C). Rows with the same index have the same heat on both curves
   */
  public double[][] getHotCompositeCurve() {
    return hotCompositeCurve;
  }

  /**
   * Get the cold composite curve data (from rigorous zone-by-zone flash).
   *
   * @return 2D array [numberOfZones+1][2] where col 0 = cumulative duty (kW) from cold end and col 1 = temperature (deg
   * C). Rows with the same index have the same heat on both curves
   */
  public double[][] getColdCompositeCurve() {
    return coldCompositeCurve;
  }

  /**
   * Get the per-zone exergy destruction (Priority 3).
   *
   * @return array of exergy destruction values (kW), length = numberOfZones
   */
  public double[] getExergyDestructionPerZone() {
    return exergyDestructionPerZone != null ? exergyDestructionPerZone.clone() : new double[0];
  }

  /**
   * Get the total exergy destruction across all zones.
   *
   * @return total exergy destruction in kW
   */
  public double getTotalExergyDestruction() {
    return totalExergyDestruction;
  }

  /**
   * Get the multi-stream solver's energy balance residual at the last exchanger run.
   *
   * @return signed solver energy balance residual in kW, or NaN before a run
   */
  public double getSolverEnergyBalanceResidualKW() {
    return solverEnergyBalanceResidualKW;
  }

  /**
   * Check whether the rigorous composite-curve duties agree with the solved stream loads without profile correction.
   *
   * @return true when both composite curves close on the solved exchanger duty
   */
  public boolean isCompositeCurveClosureValid() {
    return compositeCurveClosureValid;
  }

  /**
   * Get the largest terminal-duty residual among the two composite curves and solved exchanger duty.
   *
   * @return absolute terminal-duty residual in kW, or NaN before a run
   */
  public double getCompositeCurveDutyResidualKW() {
    return compositeCurveDutyResidualKW;
  }

  /**
   * Get the largest relative adjustment between TP-flashed profile duties and solved stream loads.
   *
   * @return maximum relative profile correction, or NaN before a run
   */
  public double getCompositeCurveProfileCorrectionFraction() {
    return compositeCurveProfileCorrectionFraction;
  }

  /**
   * Check whether the latest adiabatic exchanger boundary has nonnegative exergy destruction.
   *
   * @return true for a solved, balanced exchanger with no temperature cross and valid exergy and efficiency
   */
  public boolean isExergyBalanceValid() {
    return exergyBalanceValid;
  }

  /**
   * Get the second-law (exergetic) efficiency.
   *
   * <p>
   * Defined as the ratio of exergy gained by cold streams to exergy released by hot streams:
   * </p>
   *
   * <p>
   * {@code eta_II = (exergy_gained_cold) / (exergy_released_hot)}
   * </p>
   *
   * @return second-law efficiency, dimensionless (0 to 1). Typical LNG MCHE: 0.85&ndash;0.95.
   */
  public double getSecondLawEfficiency() {
    return secondLawEfficiency;
  }

  /**
   * Get the per-zone CO2 freeze-out risk flags (P9).
   *
   * <p>
   * A zone is flagged when solid CO2 is stable somewhere in it, at the composition, temperature and pressure of a
   * stream with CO2. There is no margin in this flag. {@link #getCO2SaturationRatioPerZone()} tells how close the other
   * zones are.
   * </p>
   *
   * @return boolean array; true if freeze-out risk exists in that zone
   */
  public boolean[] getFreezeOutRiskPerZone() {
    return freezeOutRiskPerZone != null ? freezeOutRiskPerZone.clone() : new boolean[0];
  }

  /**
   * Check if any zone has a freeze-out risk.
   *
   * @return true if at least one zone has freeze-out risk
   */
  public boolean hasFreezeOutRisk() {
    if (freezeOutRiskPerZone == null) {
      return false;
    }
    for (boolean risk : freezeOutRiskPerZone) {
      if (risk) {
        return true;
      }
    }
    return false;
  }

  /**
   * Get how close each zone is to forming solid CO2 (P9).
   *
   * <p>
   * The value is the fugacity of CO2 in the stream divided by the fugacity of solid CO2, at the worst place in the
   * zone. Solid forms at 1. At 0.5 a stream with little CO2 could hold about twice as much. Zero means that no stream
   * with CO2 is below the triple point there. NaN means that the fluid model could not give a value. Such a zone is
   * flagged by {@link #getFreezeOutRiskPerZone()} because it is colder than the triple point.
   * </p>
   *
   * @return array of ratios, one per zone from the cold end
   */
  public double[] getCO2SaturationRatioPerZone() {
    return co2SaturationRatioPerZone != null ? co2SaturationRatioPerZone.clone() : new double[0];
  }

  /**
   * Get the temperature at which solid CO2 starts to form when a stream is cooled along the exchanger (P9).
   *
   * @param streamIndex index of the stream (0-based, in order of registration)
   * @return warmest temperature with solid CO2 in deg C, or NaN when none forms between inlet and outlet or the fluid
   * model could not tell
   * @throws IndexOutOfBoundsException if the exchanger has not been run or has no such stream
   */
  public double getCO2FreezeOutTemperatureC(int streamIndex) {
    int streams = co2FreezeOutTemperatureC == null ? 0 : co2FreezeOutTemperatureC.length;
    if (streamIndex < 0 || streamIndex >= streams) {
      throw new IndexOutOfBoundsException(
          getName() + " has CO2 results for " + streams + " streams, not for stream index " + streamIndex);
    }
    return co2FreezeOutTemperatureC[streamIndex];
  }

  /**
   * Get the per-zone thermal gradient in deg C per metre of core length.
   *
   * @return array of thermal gradients (deg C/m), length = numberOfZones
   */
  public double[] getThermalGradientPerZone() {
    return thermalGradientPerZone != null ? thermalGradientPerZone.clone() : new double[0];
  }

  /**
   * Check if any zone exceeds the allowable thermal gradient.
   *
   * @return true if a thermal stress warning was triggered
   */
  public boolean hasThermalStressWarning() {
    return thermalStressWarning;
  }

  /**
   * Get the computed detailed pressure drop per stream from correlations (P5/P6).
   *
   * <p>
   * Only populated when fin geometry is set for a stream. Returns the sum of single-phase (Manglik-Bergles) and
   * two-phase (Lockhart-Martinelli) contributions.
   * </p>
   *
   * @return array of computed pressure drops (bar), one per stream
   */
  public double[] getComputedStreamDP() {
    return computedStreamDP != null ? computedStreamDP.clone() : new double[0];
  }

  /**
   * Get the average Colburn j-factor per stream from Manglik-Bergles correlation (P5).
   *
   * @return array of j-factors, one per stream (0.0 if fin geometry not set)
   */
  public double[] getStreamJFactor() {
    return streamJFactor != null ? streamJFactor.clone() : new double[0];
  }

  /**
   * Get the average Fanning friction factor per stream from Manglik-Bergles (P5).
   *
   * @return array of f-factors, one per stream (0.0 if fin geometry not set)
   */
  public double[] getStreamFFactor() {
    return streamFFactor != null ? streamFFactor.clone() : new double[0];
  }

  /**
   * Get the cool-down transient results (P7).
   *
   * @return list of transient data points (time, metal temp, fluid temp, duty)
   */
  public List<TransientPoint> getTransientResults() {
    return new ArrayList<>(transientResults);
  }

  /**
   * Get the time at which the last cool-down with a cooling gas reached its target (P7).
   *
   * @return time in hours, or NaN when the target was not reached or no such cool-down was calculated
   */
  public double getCooldownTimeHours() {
    return cooldownTimeHours;
  }

  /**
   * Check if a mercury risk was flagged for aluminium BAHX.
   *
   * @return true if mercury concentration exceeds the safe limit
   */
  public boolean isMercuryRiskPresent() {
    return mercuryRiskPresent;
  }

  /**
   * Get the mercury risk assessment message.
   *
   * @return message string (empty if no risk)
   */
  public String getMercuryRiskMessage() {
    return mercuryRiskMessage;
  }

  /**
   * Generate a complete design feasibility report for this BAHX.
   *
   * <p>
   * The report includes mechanical design (ASME VIII Div.1, ALPEMA), cost estimation (CAPEX, OPEX), supplier matching,
   * and feasibility checks (temperature, pressure, mercury, freeze-out, thermal stress, MITA, exergy efficiency).
   * </p>
   *
   * @return the feasibility report with verdict, issues, suppliers, cost, and mechanical design
   */
  public neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerDesignFeasibilityReport generateFeasibilityReport() {
    neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerDesignFeasibilityReport report = new neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerDesignFeasibilityReport(
        this);
    report.generateReport();
    return report;
  }

  /**
   * Get the hot-side zone temperature profile in deg C (P9).
   *
   * @return array of temperatures per zone boundary, from cold end to hot end
   */
  public double[] getZoneTempProfileHotC() {
    return zoneTempProfileHotC != null ? zoneTempProfileHotC.clone() : new double[0];
  }

  /**
   * Get the cold-side zone temperature profile in deg C (P9).
   *
   * @return array of temperatures per zone boundary, from cold end to hot end
   */
  public double[] getZoneTempProfileColdC() {
    return zoneTempProfileColdC != null ? zoneTempProfileColdC.clone() : new double[0];
  }

  // ════════════════════════════════════════════════════════════════════
  // Run
  // ════════════════════════════════════════════════════════════════════

  /**
   * Sizes the thermal duty constraint from the last solved multi-stream heat load. Run the flowsheet after changing
   * streams or specifications and before sizing. The inherited single-stream heater sizing path requires a utility
   * inlet that a cryogenic exchanger does not have. The duty is the larger absolute side load in watts, as defined by
   * {@link #getDuty()}. Use {@link #sizeCore()} separately for fin and core geometry.
   *
   * @param safetyFactor finite design duty multiplier greater than one
   * @throws IllegalArgumentException for an invalid multiplier
   * @throws IllegalStateException if the exchanger cannot supply a valid positive design duty
   */
  @Override
  public void autoSize(double safetyFactor) {
    if (!Double.isFinite(safetyFactor) || safetyFactor <= 1.0) {
      throw new IllegalArgumentException("safetyFactor must be finite and greater than 1.0");
    }
    // Re-running just this unit during plant sizing would mix new upstream conditions with old recycle streams.
    if (streamCount < 2 || (pendingStreams != null && !pendingStreams.isEmpty()) || !isSpecificationMet()) {
      throw new IllegalStateException("Solve the connected streams before sizing " + getName() + ": "
          + getSolverStatus() + " " + getSolverMessage());
    }
    double designDuty = safetyFactor * getDuty();
    if (!Double.isFinite(designDuty) || designDuty <= 0.0) {
      throw new IllegalStateException("A finite positive design duty is required for " + getName());
    }
    recordAutoSizedDuty(designDuty);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (pendingStreams != null && !pendingStreams.isEmpty()) {
      registerPendingStreams();
    }

    // Parent's NR solver determines outlet temperatures
    super.run(id);
    solverEnergyBalanceResidualKW = energyDiff();

    // Rigorous zone-by-zone flash for composite curves, MITA, UA, and exergy
    computeRigorousZoneData();
  }

  // ════════════════════════════════════════════════════════════════════
  // Internal methods
  // ════════════════════════════════════════════════════════════════════

  /**
   * Register pending streams with the parent, auto-classifying as hot or cold.
   */
  private void registerPendingStreams() {
    while (pendingIsHot.size() < pendingStreams.size()) {
      pendingIsHot.add(null);
    }

    List<Double> temps = new ArrayList<>();
    for (StreamInterface s : pendingStreams) {
      temps.add(s.getFluid().getTemperature("C"));
    }

    double avgTemp = 0.0;
    for (double t : temps) {
      avgTemp += t;
    }
    avgTemp /= temps.size();

    for (int i = 0; i < pendingStreams.size(); i++) {
      String type;
      if (pendingIsHot.get(i) != null) {
        type = pendingIsHot.get(i) ? "hot" : "cold";
      } else {
        type = temps.get(i) >= avgTemp ? "hot" : "cold";
        if (pendingStreams.size() == 2 && Math.abs(temps.get(0) - temps.get(1)) < 0.01) {
          type = (i == 0) ? "hot" : "cold";
        }
      }
      addInStreamMSHE(pendingStreams.get(i), type, null);
    }
    pendingStreams.clear();
    pendingIsHot.clear();
  }

  /**
   * Calculates states of one stream along its path. The positions divide the temperature change of the stream.
   *
   * @author NeqSim
   * @version 1.0
   */
  private final class StreamSampler {
    /** Stream index. */
    private final int index;
    /** Whether phase split and transport properties are needed for the pressure drop. */
    private final boolean withPassageFluid;
    /** Captured inlet state. */
    private final SystemInterface inlet;
    /** Fluid that is flashed again and again, or null when every flash starts from the inlet state. */
    private final SystemInterface scratch;
    /** Flash operations of the scratch fluid, or null. */
    private final ThermodynamicOperations scratchOperations;
    /** Closeness to solid CO2, or null when the stream has no CO2 or stays above the CO2 triple point. */
    private final SolidFormationCheck.SaturationRatio co2Saturation;
    /** Number of flashes spent on phase boundaries. */
    private int phaseBoundaryFlashes = 0;

    /**
     * Create a sampler for the solved stream.
     *
     * @param index stream index
     * @param withPassageFluid true to read phase split and transport properties
     */
    private StreamSampler(int index, boolean withPassageFluid) {
      this.index = index;
      this.withPassageFluid = withPassageFluid;
      this.inlet = getInletFluidForCalculation(index);
      this.scratch = reuseZoneFlashState ? inlet.clone() : null;
      this.scratchOperations = reuseZoneFlashState ? new ThermodynamicOperations(scratch) : null;
      boolean co2CanFreeze = getMassFlowForCalculation(index) > 0.0 && inlet.hasComponent("CO2")
          && inlet.getComponent("CO2").getz() > 0.0
          && Math.min(getInTemperature(index), getOutTemperature(index)) < CO2_TRIPLE_POINT_C;
      this.co2Saturation = co2CanFreeze ? new SolidFormationCheck.SaturationRatio(inlet, "CO2") : null;
    }

    /**
     * Calculate the state at one position.
     *
     * @param position share of the temperature change, 0 at the inlet and 1 at the outlet
     * @return stream state
     */
    private StreamState stateAt(double position) {
      double temperature = getInTemperature(index) + position * (getOutTemperature(index) - getInTemperature(index));
      SystemInterface fluid = fluidAt(position, temperature);
      double co2Ratio = co2Saturation == null ? Double.NaN : co2Saturation.of(fluid);
      return new StreamState(position, temperature, fluid, withPassageFluid ? PassageFluid.of(fluid) : null, co2Ratio);
    }

    /**
     * Get the initialized fluid at one position. The solved inlet and outlet states are used as they are. A TP flash
     * cannot recover the vapor fraction of a saturated pure fluid, and a warm start can follow a different phase branch
     * at the outlet.
     *
     * @param position share of the temperature change, 0 at the inlet and 1 at the outlet
     * @param temperature temperature in degrees Celsius
     * @return initialized fluid for immediate use
     */
    private SystemInterface fluidAt(double position, double temperature) {
      if (position <= 0.0) {
        return inlet;
      }
      double pressureDrop = getStreamPressureDrop(index);
      // A specified profile pressure drop is not applied by the parent outlet solver.
      if (position >= 1.0 && pressureDrop == 0.0) {
        SystemInterface outlet = getOutStream(index).getFluid().clone();
        outlet.initThermoProperties();
        return outlet;
      }
      SystemInterface fluid = scratch == null ? inlet.clone() : scratch;
      fluid.setTemperature(temperature, "C");
      fluid.setPressure(Math.max(0.01, getInletPressureForCalculation(index) - position * pressureDrop), "bara");
      ThermodynamicOperations flash = scratchOperations == null ? new ThermodynamicOperations(fluid)
          : scratchOperations;
      flash.TPflash();
      fluid.initThermoProperties();
      return fluid;
    }

    /**
     * Calculate the states at the given positions and close to every phase boundary between them.
     *
     * <p>
     * The curve of heat against temperature has a kink at the dew point and the bubble point, and the smallest
     * temperature difference of an exchanger is normally at such a kink. Fixed positions miss it. A pure fluid even
     * takes up all its latent heat between two neighbouring positions.
     * </p>
     *
     * @param positions increasing positions from 0 to 1
     * @return states in flow direction
     */
    private List<StreamState> statesAt(List<Double> positions) {
      List<StreamState> states = new ArrayList<>();
      StreamState previous = stateAt(positions.get(0));
      states.add(previous);
      for (int i = 1; i < positions.size(); i++) {
        StreamState next = stateAt(positions.get(i));
        addPhaseBoundaries(previous, next, states);
        states.add(next);
        previous = next;
      }
      return states;
    }

    /**
     * Halve an interval with different phases at its ends until the phase boundary is enclosed closely.
     *
     * @param first state at the start of the interval
     * @param second state at the end of the interval
     * @param states list that receives the new states in flow direction
     */
    private void addPhaseBoundaries(StreamState first, StreamState second, List<StreamState> states) {
      if (first.phases.equals(second.phases)
          || Math.abs(second.temperatureC - first.temperatureC) <= PHASE_BOUNDARY_TOLERANCE_K
          || phaseBoundaryFlashes >= MAX_PHASE_BOUNDARY_FLASHES) {
        return;
      }
      phaseBoundaryFlashes++;
      StreamState middle = stateAt(0.5 * (first.position + second.position));
      addPhaseBoundaries(first, middle, states);
      states.add(middle);
      addPhaseBoundaries(middle, second, states);
    }
  }

  /**
   * Zone analysis of the solved exchanger: composite curves, temperature approach, UA, exergy and risk screens.
   *
   * <p>
   * The states of each stream are calculated along its own temperature change. The heat of all hot streams is added at
   * equal temperature, and the same is done for the cold streams. The two composite curves are then read at the same
   * heat, because that is what the two sides have in common at one place in the exchanger. The zones divide the heat in
   * equal parts.
   * </p>
   */
  private void computeRigorousZoneData() {
    compositeCurveClosureValid = false;
    compositeCurveDutyResidualKW = Double.NaN;
    compositeCurveProfileCorrectionFraction = Double.NaN;
    exergyBalanceValid = false;
    if (streamCount < 2) {
      return;
    }

    List<Double> positions = buildUniformFractions(numberOfZones);
    if (adaptiveRefinement) {
      List<Double> refined = computeAdaptiveFractions(positions);
      if (refined.size() - 1 <= maxAdaptiveZones) {
        positions = refined;
      }
    }

    List<List<StreamState>> streamStates = new ArrayList<>();
    Co2FreezeOutCurve[] freezeOutCurves = new Co2FreezeOutCurve[streamCount];
    for (int i = 0; i < streamCount; i++) {
      boolean hasFins = i < streamFinGeometry.size() && streamFinGeometry.get(i) != null;
      StreamSampler sampler = new StreamSampler(i, hasFins);
      streamStates.add(sampler.statesAt(positions));
      freezeOutCurves[i] = sampler.co2Saturation != null ? freezeOutCurve(streamStates.get(i)) : null;
    }

    StreamHeatProfile[] profiles = new StreamHeatProfile[streamCount];
    boolean profilesMatchSolvedLoads = buildHeatProfiles(streamStates, profiles);
    CompositeHeatCurve hotCurve = buildCompositeCurve(profiles, true);
    CompositeHeatCurve coldCurve = buildCompositeCurve(profiles, false);

    int zones = positions.size() - 1;
    readCurvesAtZoneBoundaries(hotCurve, coldCurve, zones);
    calculateApproachAndUA(hotCurve, coldCurve, zones);
    calculateExergy(streamStates, hotCurve, coldCurve, zones);
    screenFreezeOut(freezeOutCurves, zones);
    screenThermalStress(zones);
    checkCurveClosure(profilesMatchSolvedLoads);
    computeDetailedPressureDrop(streamStates);

    if (hasTemperatureCross()) {
      logger.warn(
          "{}: temperature cross. The hot side is {} C colder than the cold side in zone {} from the cold end, "
              + "so the exchanger cannot work with these outlet temperatures",
          getName(), -minimumInternalTemperatureApproach, mitaZoneIndex);
    }
    logger.debug("{}: zones={}, MITA={} C (zone {}), eta_II={}, exergy destruction={} kW", getName(), zones,
        minimumInternalTemperatureApproach, mitaZoneIndex, secondLawEfficiency, totalExergyDestruction);
  }

  /**
   * Convert the stream states to heat profiles from the cold end, scaled to the solved stream loads.
   *
   * @param streamStates states per stream in flow direction
   * @param profiles array that receives one profile per stream, null for a stream without heat
   * @return true when no profile needed a correction to match the solved load
   */
  private boolean buildHeatProfiles(List<List<StreamState>> streamStates, StreamHeatProfile[] profiles) {
    boolean matchSolvedLoads = true;
    compositeCurveProfileCorrectionFraction = 0.0;
    for (int i = 0; i < streamCount; i++) {
      double solvedLoadKW = getStreamLoadForCalculationKW(i);
      if (solvedLoadKW == 0.0) {
        continue;
      }
      // A stream that takes up heat enters at its cold end. A stream that gives off heat leaves there.
      List<StreamState> fromColdEnd = new ArrayList<>(streamStates.get(i));
      if (solvedLoadKW < 0.0) {
        Collections.reverse(fromColdEnd);
      }
      int points = fromColdEnd.size();
      double massFlow = getMassFlowForCalculation(i);
      double coldEnthalpy = fromColdEnd.get(0).enthalpy;
      double coldEntropy = fromColdEnd.get(0).entropy;
      double sampledLoadKW = massFlow * (fromColdEnd.get(points - 1).enthalpy - coldEnthalpy);
      double scale = Math.abs(solvedLoadKW) / sampledLoadKW;
      if (!Double.isFinite(scale) || scale <= 0.0) {
        // The sampled states do not describe the solved load. Use a straight line and report the curve as not closed.
        logger.warn("{}: the states of stream {} do not add up to its solved load of {} kW", getName(), i,
            solvedLoadKW);
        fromColdEnd = List.of(fromColdEnd.get(0), fromColdEnd.get(points - 1));
        points = 2;
        scale = Double.NaN;
        matchSolvedLoads = false;
      } else {
        compositeCurveProfileCorrectionFraction = Math.max(compositeCurveProfileCorrectionFraction,
            Math.abs(scale - 1.0));
        matchSolvedLoads &= Math.abs(scale - 1.0) <= 1.0e-3;
      }

      double[] temperature = new double[points];
      double[] heat = new double[points];
      double[] entropy = new double[points];
      for (int point = 0; point < points; point++) {
        StreamState state = fromColdEnd.get(point);
        // Guard against reversed temperatures, which only occur within rounding for a solved stream.
        temperature[point] = point == 0 ? state.temperatureC : Math.max(temperature[point - 1], state.temperatureC);
        heat[point] = scale * massFlow * (state.enthalpy - coldEnthalpy);
        entropy[point] = massFlow * (state.entropy - coldEntropy);
      }
      heat[0] = 0.0;
      heat[points - 1] = Math.abs(solvedLoadKW);
      profiles[i] = new StreamHeatProfile(temperature, heat, entropy);
      if (profiles[i].getLargestHeatCorrectionKW() > 1.0e-3 * Math.abs(solvedLoadKW)) {
        logger.warn(
            "{}: stream {} has a state that is out of order by {} kW of {} kW. A flash probably missed a phase, "
                + "for example at the inlet, so MITA and UA are uncertain",
            getName(), i, profiles[i].getLargestHeatCorrectionKW(), Math.abs(solvedLoadKW));
      }
      if (registeredIsHot.get(i) != (solvedLoadKW < 0.0)) {
        logger.warn("{}: stream {} is registered as {} but {} heat", getName(), i,
            registeredIsHot.get(i) ? "hot" : "cold", solvedLoadKW < 0.0 ? "gives off" : "takes up");
      }
    }
    return matchSolvedLoads;
  }

  /**
   * Build the composite curve of one side. The sign of the solved load decides the side, not the registered type.
   *
   * @param profiles heat profiles per stream, null for a stream without heat
   * @param hotSide true for the streams that give off heat
   * @return composite curve; at constant temperature when the side exchanges no heat
   */
  private CompositeHeatCurve buildCompositeCurve(StreamHeatProfile[] profiles, boolean hotSide) {
    List<StreamHeatProfile> selected = new ArrayList<>();
    double limitingTemperature = hotSide ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
    for (int i = 0; i < streamCount; i++) {
      if (profiles[i] != null && getStreamLoadForCalculationKW(i) < 0.0 == hotSide) {
        selected.add(profiles[i]);
      }
      if (registeredIsHot.get(i) == hotSide) {
        limitingTemperature = hotSide ? Math.min(limitingTemperature, getInTemperature(i))
            : Math.max(limitingTemperature, getInTemperature(i));
      }
    }
    return selected.isEmpty() ? CompositeHeatCurve.withoutHeat(limitingTemperature)
        : CompositeHeatCurve.combine(selected);
  }

  /**
   * Store both composite curves at the zone boundaries.
   *
   * @param hotCurve hot composite curve
   * @param coldCurve cold composite curve
   * @param zones number of zones with equal heat
   */
  private void readCurvesAtZoneBoundaries(CompositeHeatCurve hotCurve, CompositeHeatCurve coldCurve, int zones) {
    hotCompositeCurve = new double[zones + 1][2];
    coldCompositeCurve = new double[zones + 1][2];
    zoneTempProfileHotC = new double[zones + 1];
    zoneTempProfileColdC = new double[zones + 1];
    for (int boundary = 0; boundary <= zones; boundary++) {
      double share = (double) boundary / zones;
      // Where a curve jumps, the colder value of the hot side and the warmer value of the cold side limit the design.
      hotCompositeCurve[boundary][0] = share * hotCurve.getTotalHeatKW();
      hotCompositeCurve[boundary][1] = hotCurve.getTemperatureC(share, boundary == 0);
      coldCompositeCurve[boundary][0] = share * coldCurve.getTotalHeatKW();
      coldCompositeCurve[boundary][1] = coldCurve.getTemperatureC(share, boundary < zones);
      zoneTempProfileHotC[boundary] = hotCompositeCurve[boundary][1];
      zoneTempProfileColdC[boundary] = coldCompositeCurve[boundary][1];
    }
  }

  /**
   * Calculate the smallest temperature difference and UA of every zone.
   *
   * <p>
   * The exchanger is divided at every kink of the two curves and at every zone boundary. Within such a part both
   * temperatures are linear in heat, so the logarithmic mean difference is exact and the smallest difference is at one
   * of its ends. The result therefore does not depend on where the zone boundaries are.
   * </p>
   *
   * @param hotCurve hot composite curve
   * @param coldCurve cold composite curve
   * @param zones number of zones with equal heat
   */
  private void calculateApproachAndUA(CompositeHeatCurve hotCurve, CompositeHeatCurve coldCurve, int zones) {
    uaPerZone = new double[zones];
    mitaPerZone = new double[zones];
    Arrays.fill(mitaPerZone, Double.POSITIVE_INFINITY);
    double dutyW = 1000.0 * Math.max(hotCurve.getTotalHeatKW(), coldCurve.getTotalHeatKW());

    TreeSet<Double> positions = new TreeSet<>();
    hotCurve.addPositionsTo(positions);
    coldCurve.addPositionsTo(positions);
    for (int boundary = 0; boundary <= zones; boundary++) {
      positions.add((double) boundary / zones);
    }

    double start = positions.first();
    for (double end : positions.tailSet(start, false)) {
      if (end - start >= SMALLEST_HEAT_SHARE) {
        int zone = Math.min(zones - 1, (int) (0.5 * (start + end) * zones));
        double coldEndDifference = hotCurve.getTemperatureC(start, true) - coldCurve.getTemperatureC(start, true);
        double warmEndDifference = hotCurve.getTemperatureC(end, false) - coldCurve.getTemperatureC(end, false);
        mitaPerZone[zone] = Math.min(mitaPerZone[zone], Math.min(coldEndDifference, warmEndDifference));
        if (dutyW > 0.0) {
          uaPerZone[zone] += (end - start) * dutyW / logMeanDifference(coldEndDifference, warmEndDifference);
        }
      }
      start = end;
    }

    minimumInternalTemperatureApproach = Double.POSITIVE_INFINITY;
    mitaZoneIndex = -1;
    for (int zone = 0; zone < zones; zone++) {
      // P10: maldistribution penalty on UA and on a positive approach
      uaPerZone[zone] *= flowMaldistributionFactor;
      if (mitaPerZone[zone] > 0.0 && flowMaldistributionFactor < 1.0) {
        mitaPerZone[zone] *= flowMaldistributionFactor;
      }
      if (mitaPerZone[zone] < minimumInternalTemperatureApproach) {
        minimumInternalTemperatureApproach = mitaPerZone[zone];
        mitaZoneIndex = zone;
      }
    }
  }

  /**
   * Logarithmic mean of the temperature differences at the two ends of a part with linear temperatures.
   *
   * @param first temperature difference at one end in kelvin
   * @param second temperature difference at the other end in kelvin
   * @return logarithmic mean in kelvin, or NaN when a difference is not positive and no area can transfer the heat
   */
  private static double logMeanDifference(double first, double second) {
    if (!(first > 0.0) || !(second > 0.0)) {
      return Double.NaN;
    }
    // The logarithm loses its precision for equal differences, where the mean value is exact enough.
    double relativeDifference = Math.abs(first - second) / Math.max(first, second);
    return relativeDifference < 1.0e-6 ? 0.5 * (first + second) : (first - second) / Math.log(first / second);
  }

  /**
   * Calculate exergy destruction per zone and the second-law efficiency (P3).
   *
   * @param streamStates states per stream in flow direction
   * @param hotCurve hot composite curve
   * @param coldCurve cold composite curve
   * @param zones number of zones with equal heat
   */
  private void calculateExergy(List<List<StreamState>> streamStates, CompositeHeatCurve hotCurve,
      CompositeHeatCurve coldCurve, int zones) {
    // The entropy that the cold side gains and the hot side loses in a zone. The difference is generated.
    exergyDestructionPerZone = new double[zones];
    totalExergyDestruction = 0.0;
    double previousEntropy = 0.0;
    for (int zone = 0; zone < zones; zone++) {
      double share = (double) (zone + 1) / zones;
      double entropy = coldCurve.getEntropyKWPerK(share) - hotCurve.getEntropyKWPerK(share);
      exergyDestructionPerZone[zone] = referenceTemperatureK * (entropy - previousEntropy);
      totalExergyDestruction += exergyDestructionPerZone[zone];
      previousEntropy = entropy;
    }

    double exergyInput = 0.0;
    double exergyOutput = 0.0;
    for (int i = 0; i < streamCount; i++) {
      StreamState inlet = streamStates.get(i).get(0);
      StreamState outlet = streamStates.get(i).get(streamStates.get(i).size() - 1);
      double exergyChange = getMassFlowForCalculation(i)
          * (outlet.enthalpy - inlet.enthalpy - referenceTemperatureK * (outlet.entropy - inlet.entropy));
      if (exergyChange < 0.0) {
        exergyInput -= exergyChange;
      } else {
        exergyOutput += exergyChange;
      }
    }
    secondLawEfficiency = exergyInput > 1.0e-6 ? exergyOutput / exergyInput : 0.0;

    double exergyToleranceKW = 1.0e-6 * Math.max(1.0, Math.abs(totalExergyDestruction));
    boolean efficiencyValid = Double.isFinite(secondLawEfficiency) && secondLawEfficiency >= 0.0
        && secondLawEfficiency <= 1.0 + 1.0e-6;
    exergyBalanceValid = Double.isFinite(totalExergyDestruction) && totalExergyDestruction >= -exergyToleranceKW
        && Double.isFinite(solverEnergyBalanceResidualKW) && Math.abs(solverEnergyBalanceResidualKW) <= 1.0e-3
        && efficiencyValid && isSpecificationMet() && minimumInternalTemperatureApproach >= 0.0;
  }

  /**
   * Collect the CO2 saturation of one stream against its temperature.
   *
   * @param states states in flow direction
   * @return curve from the cold end to the warm end
   */
  private static Co2FreezeOutCurve freezeOutCurve(List<StreamState> states) {
    List<StreamState> fromColdEnd = new ArrayList<>(states);
    if (states.get(0).temperatureC > states.get(states.size() - 1).temperatureC) {
      Collections.reverse(fromColdEnd);
    }
    double[] temperature = new double[fromColdEnd.size()];
    double[] ratio = new double[fromColdEnd.size()];
    for (int point = 0; point < temperature.length; point++) {
      temperature[point] = fromColdEnd.get(point).temperatureC;
      ratio[point] = fromColdEnd.get(point).co2SaturationRatio;
    }
    return new Co2FreezeOutCurve(temperature, ratio, CO2_TRIPLE_POINT_C);
  }

  /**
   * Flag zones where solid CO2 is stable at the composition, temperature and pressure of a stream (P9).
   *
   * <p>
   * A stream with little CO2 freezes far below the triple point, and one with much CO2 close to it. The fugacities of
   * the calculated states already contain that, so no extra flash is needed. When the fluid model has no solid CO2, the
   * triple point is used instead, because freezing cannot be excluded below it.
   * </p>
   *
   * @param curves CO2 saturation per stream, null for a stream that cannot freeze
   * @param zones number of zones with equal heat
   */
  private void screenFreezeOut(Co2FreezeOutCurve[] curves, int zones) {
    freezeOutRiskPerZone = new boolean[zones];
    co2SaturationRatioPerZone = new double[zones];
    co2FreezeOutTemperatureC = new double[streamCount];
    Arrays.fill(co2FreezeOutTemperatureC, Double.NaN);
    for (int i = 0; i < streamCount; i++) {
      if (curves[i] == null) {
        continue;
      }
      co2FreezeOutTemperatureC[i] = curves[i].getFreezeOutTemperatureC();
      if (!curves[i].isComplete()) {
        logger.warn("{}: the fluid model of stream {} gives no value for solid CO2. Zones below the triple point at "
            + "{} C are flagged without a calculation", getName(), i, CO2_TRIPLE_POINT_C);
      }
      boolean withoutHeat = getStreamLoadForCalculationKW(i) == 0.0;
      double[] side = getStreamLoadForCalculationKW(i) < 0.0 ? zoneTempProfileHotC : zoneTempProfileColdC;
      for (int zone = 0; zone < zones; zone++) {
        // Without heat the stream has the same temperature in all zones.
        double ratio = withoutHeat ? curves[i].largestRatio(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)
            : curves[i].largestRatio(side[zone], side[zone + 1]);
        // Math.max keeps NaN, so one stream without a value is not hidden by another one.
        co2SaturationRatioPerZone[zone] = Math.max(co2SaturationRatioPerZone[zone], ratio);
        freezeOutRiskPerZone[zone] = !(co2SaturationRatioPerZone[zone] < 1.0);
      }
    }
  }

  /**
   * Compare the temperature change per metre with the allowed gradient. All zones are taken to have the same length.
   *
   * @param zones number of zones with equal heat
   */
  private void screenThermalStress(int zones) {
    thermalGradientPerZone = new double[zones];
    thermalStressWarning = false;
    if (coreGeometry == null || coreGeometry.getLength() <= 0.0) {
      return;
    }
    double zoneLength = coreGeometry.getLength() / zones;
    for (int zone = 0; zone < zones; zone++) {
      double largestChange = Math.max(Math.abs(zoneTempProfileHotC[zone + 1] - zoneTempProfileHotC[zone]),
          Math.abs(zoneTempProfileColdC[zone + 1] - zoneTempProfileColdC[zone]));
      thermalGradientPerZone[zone] = largestChange / zoneLength;
      thermalStressWarning |= thermalGradientPerZone[zone] > maxAllowableThermalGradient;
    }
  }

  /**
   * Compare the end points of both curves with the solved duty.
   *
   * @param profilesMatchSolvedLoads whether the stream states reproduce the solved loads without correction
   */
  private void checkCurveClosure(boolean profilesMatchSolvedLoads) {
    int lastPoint = hotCompositeCurve.length - 1;
    double solvedDutyKW = getDuty() / 1000.0;
    compositeCurveDutyResidualKW = Math.max(Math.abs(hotCompositeCurve[lastPoint][0] - solvedDutyKW),
        Math.abs(coldCompositeCurve[lastPoint][0] - solvedDutyKW));
    double closureToleranceKW = Math.max(1.0e-3, Math.abs(solvedDutyKW) * 1.0e-6);
    compositeCurveClosureValid = profilesMatchSolvedLoads && compositeCurveDutyResidualKW <= closureToleranceKW;
  }

  // ════════════════════════════════════════════════════════════════════
  // P4: Adaptive zone refinement
  // ════════════════════════════════════════════════════════════════════

  /**
   * Build uniform fractional positions from 0.0 to 1.0.
   *
   * @param zones number of zones
   * @return list of nPoints = zones+1 fraction values
   */
  private List<Double> buildUniformFractions(int zones) {
    List<Double> fracs = new ArrayList<>();
    for (int z = 0; z <= zones; z++) {
      fracs.add((double) z / zones);
    }
    return fracs;
  }

  /**
   * Refine zone fractions near phase boundaries where enthalpy gradient is steep (P4).
   *
   * <p>
   * Uses a first-pass enthalpy scan on every registered stream to detect zones where |dH/dT| exceeds
   * {@link #adaptiveThresholdFactor} times that stream's average gradient. Such zones are bisected to improve
   * resolution near phase transitions on either the process or refrigerant side.
   * </p>
   *
   * @param uniformFracs initial uniform fraction list
   * @return refined fraction list with additional points near phase boundaries
   */
  private List<Double> computeAdaptiveFractions(List<Double> uniformFracs) {
    if (streamCount < 1) {
      return uniformFracs;
    }

    int numberOfPoints = uniformFracs.size();
    int numberOfIntervals = numberOfPoints - 1;
    boolean[] refineInterval = new boolean[numberOfIntervals];

    // Scan every registered stream so refrigerant phase transitions can trigger refinement.
    for (int i = 0; i < streamCount; i++) {
      StreamSampler sampler = new StreamSampler(i, false);
      double[] enthalpy = new double[numberOfPoints];
      for (int z = 0; z < numberOfPoints; z++) {
        enthalpy[z] = sampler.stateAt(uniformFracs.get(z)).enthalpy;
      }

      double[] gradients = new double[numberOfIntervals];
      double averageGradient = 0.0;
      for (int z = 0; z < numberOfIntervals; z++) {
        gradients[z] = Math.abs(enthalpy[z + 1] - enthalpy[z]);
        averageGradient += gradients[z];
      }
      averageGradient /= numberOfIntervals;
      if (averageGradient <= 1.0e-12) {
        continue;
      }

      for (int z = 0; z < numberOfIntervals; z++) {
        if (gradients[z] > adaptiveThresholdFactor * averageGradient) {
          refineInterval[z] = true;
        }
      }
    }

    List<Double> refined = new ArrayList<>();
    refined.add(uniformFracs.get(0));
    for (int z = 0; z < numberOfIntervals; z++) {
      int requiredPointCount = refined.size() + numberOfPoints - z;
      if (refineInterval[z] && requiredPointCount <= maxAdaptiveZones + 1) {
        refined.add((uniformFracs.get(z) + uniformFracs.get(z + 1)) / 2.0);
      }
      refined.add(uniformFracs.get(z + 1));
    }
    return refined;
  }

  // ════════════════════════════════════════════════════════════════════
  // P5: Manglik-Bergles offset-strip fin correlations
  // ════════════════════════════════════════════════════════════════════

  /**
   * Compute Colburn j-factor and Fanning f-factor for offset-strip fins.
   *
   * <p>
   * Manglik and Bergles (1995) correlations valid for 120 &lt; Re &lt; 10,000. Parameters are dimensionless ratios
   * derived from fin geometry.
   * </p>
   *
   * @param re Reynolds number based on hydraulic diameter
   * @param fin fin geometry
   * @return double array [j, f] where j = Colburn factor, f = Fanning friction factor
   */
  private double[] manglikBerglesOSF(double re, FinGeometry fin) {
    if (re < 1.0) {
      re = 1.0;
    }
    double s = fin.getFinPitch() - fin.getFinThickness();
    double h = fin.getFinHeight() - fin.getFinThickness();
    double t = fin.getFinThickness();
    double ls = fin.getStripLength();

    // Dimensionless ratios
    double alpha = s / h;
    double delta = t / ls;
    double gamma = t / s;

    // j-factor correlation (Manglik & Bergles 1995, Eq. 1)
    double j = 0.6522 * Math.pow(re, -0.5403) * Math.pow(alpha, -0.1541) * Math.pow(delta, 0.1499)
        * Math.pow(gamma, -0.0678) * Math.pow(1.0 + 5.269e-5 * Math.pow(re, 1.340) * Math.pow(alpha, 0.504)
            * Math.pow(delta, 0.456) * Math.pow(gamma, -1.055), 0.1);

    // f-factor correlation (Manglik & Bergles 1995, Eq. 2)
    double f = 9.6243 * Math.pow(re, -0.7422) * Math.pow(alpha, -0.1856) * Math.pow(delta, 0.3053)
        * Math.pow(gamma, -0.2659)
        * Math.pow(1.0
            + 7.669e-8 * Math.pow(re, 4.429) * Math.pow(alpha, 0.920) * Math.pow(delta, 3.767) * Math.pow(gamma, 0.236),
            0.1);

    return new double[] {j, f};
  }

  // ════════════════════════════════════════════════════════════════════
  // P6: Two-phase pressure drop — Lockhart-Martinelli
  // ════════════════════════════════════════════════════════════════════

  /**
   * Friction pressure gradient of gas and liquid that flow together, by Lockhart, Martinelli and Chisholm.
   *
   * <p>
   * The gradient is first calculated for the liquid flowing alone and for the gas flowing alone, each with its own
   * share of the mass flow. With the Martinelli parameter X&sup2; = liquid gradient / gas gradient, the Chisholm
   * multiplier 1 + C/X + 1/X&sup2; on the liquid gradient equals liquid + C sqrt(liquid gas) + gas. The sum is used
   * here because it has no singularity: it goes to the pure liquid and the pure gas value at the two ends.
   * </p>
   *
   * @param fluid gas and liquid in the passage
   * @param massFlux total mass flux in kg/(m2 s)
   * @param fin fin geometry
   * @return pressure gradient in Pa/m
   */
  private double frictionGradient(PassageFluid fluid, double massFlux, FinGeometry fin) {
    double liquid = fluid.quality < 1.0
        ? singlePhaseGradient(massFlux * (1.0 - fluid.quality), fluid.liquidDensity, fluid.liquidViscosity, fin)
        : 0.0;
    double gas = fluid.quality > 0.0
        ? singlePhaseGradient(massFlux * fluid.quality, fluid.gasDensity, fluid.gasViscosity, fin)
        : 0.0;
    return liquid + CHISHOLM_TURBULENT * Math.sqrt(liquid * gas) + gas;
  }

  /**
   * Friction pressure gradient of one phase that flows alone in the passage.
   *
   * @param massFlux mass flux of the phase in kg/(m2 s)
   * @param density density in kg/m3
   * @param viscosity viscosity in Pa s
   * @param fin fin geometry
   * @return pressure gradient in Pa/m
   */
  private double singlePhaseGradient(double massFlux, double density, double viscosity, FinGeometry fin) {
    double diameter = fin.getHydraulicDiameter();
    double friction = manglikBerglesOSF(massFlux * diameter / viscosity, fin)[1];
    return 2.0 * friction * massFlux * massFlux / (diameter * density);
  }

  /**
   * Compute detailed pressure drop per stream using Manglik-Bergles (P5) and Lockhart-Martinelli (P6) correlations.
   *
   * <p>
   * The heat of a stream is taken to be spread evenly over the core length. The gradient is integrated between the
   * sampled states with Simpson's rule on the gas fraction, because a pure fluid can change from gas to liquid between
   * two states. Only friction is included, not acceleration, gravity, headers or distributors.
   * </p>
   *
   * @param streamStates states per stream in flow direction
   */
  private void computeDetailedPressureDrop(List<List<StreamState>> streamStates) {
    computedStreamDP = new double[streamCount];
    streamJFactor = new double[streamCount];
    streamFFactor = new double[streamCount];
    // Weights of Simpson's rule on four equal steps, divided by their sum.
    final double[] weights = {1.0 / 12.0, 4.0 / 12.0, 2.0 / 12.0, 4.0 / 12.0, 1.0 / 12.0};

    for (int i = 0; i < streamCount; i++) {
      FinGeometry fin = i < streamFinGeometry.size() ? streamFinGeometry.get(i) : null;
      double massFlow = getMassFlowForCalculation(i);
      if (fin == null || massFlow <= 0.0) {
        continue; // No fin geometry set, skip correlation-based DP
      }
      // Core frontal area and length from core geometry if available, else 1 m2 and 1 m
      double frontalArea = 1.0;
      if (coreGeometry.getWidth() > 0 && coreGeometry.getHeight() > 0) {
        frontalArea = coreGeometry.getWidth() * coreGeometry.getHeight();
      }
      double length = coreGeometry.getLength() > 0 ? coreGeometry.getLength() : 1.0;
      double massFlux = massFlow / (fin.getSigma() * frontalArea);

      List<StreamState> states = streamStates.get(i);
      double[] lengthShare = lengthShares(states);
      for (int part = 0; part < lengthShare.length; part++) {
        PassageFluid start = states.get(part).passageFluid;
        PassageFluid end = states.get(part + 1).passageFluid;
        for (int step = 0; step < weights.length; step++) {
          PassageFluid fluid = start.towards(end, step / 4.0);
          double weight = weights[step] * lengthShare[part];
          computedStreamDP[i] += weight * length * frictionGradient(fluid, massFlux, fin) / 1.0e5; // Pa to bar
          double[] factors = manglikBerglesOSF(massFlux * fin.getHydraulicDiameter() / mixtureViscosity(fluid), fin);
          streamJFactor[i] += weight * factors[0];
          streamFFactor[i] += weight * factors[1];
        }
      }
    }
  }

  /**
   * Divide the core length over the parts between the states of a stream, in proportion to their heat.
   *
   * @param states states in flow direction
   * @return share of the length for each part, with sum one
   */
  private static double[] lengthShares(List<StreamState> states) {
    double[] shares = new double[states.size() - 1];
    double total = 0.0;
    for (int part = 0; part < shares.length; part++) {
      shares[part] = Math.abs(states.get(part + 1).enthalpy - states.get(part).enthalpy);
      total += shares[part];
    }
    for (int part = 0; part < shares.length; part++) {
      // Without heat the state is the same everywhere, and any division gives the same result.
      shares[part] = total > 0.0 ? shares[part] / total : 1.0 / shares.length;
    }
    return shares;
  }

  /**
   * Viscosity of the gas and liquid mixture by McAdams, for the average j and f factors of a passage.
   *
   * @param fluid gas and liquid in the passage
   * @return viscosity in Pa s
   */
  private static double mixtureViscosity(PassageFluid fluid) {
    double gasPart = fluid.quality > 0.0 ? fluid.quality / fluid.gasViscosity : 0.0;
    double liquidPart = fluid.quality < 1.0 ? (1.0 - fluid.quality) / fluid.liquidViscosity : 0.0;
    return 1.0 / (gasPart + liquidPart);
  }

  // ════════════════════════════════════════════════════════════════════
  // P7: Dynamic cool-down transient model
  // ════════════════════════════════════════════════════════════════════

  /**
   * Run a simplified cool-down transient analysis (P7).
   *
   * <p>
   * Uses a lumped thermal mass model: the core metal temperature decreases from ambient toward the cold fluid
   * temperature as the cooling utility flows through the exchanger. The energy balance at each time step is:
   * </p>
   *
   * <pre>
   *   m_metal * Cp_metal * dT_metal/dt = -UA * (T_metal - T_fluid)
   * </pre>
   *
   * <p>
   * The constant-utility balance is integrated analytically. The core thermal mass and UA must be set before calling
   * this method. The utility temperature is imposed everywhere in the core, as if the cooling flow had no limit. The
   * time is therefore a lower bound, often seconds where the real cool-down takes hours. Use
   * {@link #runCooldownTransient(StreamInterface, double, double, int, double)} to include the flow.
   * </p>
   *
   * @param targetTempC target metal temperature in deg C
   * @param ambientTempC initial metal temperature (ambient) in deg C
   * @param timeSteps number of time steps for the simulation
   * @param totalTimeHours total simulation duration in hours
   */
  public void runCooldownTransient(double targetTempC, double ambientTempC, int timeSteps, double totalTimeHours) {
    transientResults.clear();
    cooldownTimeHours = Double.NaN;

    if (timeSteps <= 0 || !Double.isFinite(totalTimeHours) || totalTimeHours <= 0.0 || !Double.isFinite(targetTempC)
        || !Double.isFinite(ambientTempC) || targetTempC > ambientTempC) {
      throw new IllegalArgumentException(
          "Cool-down requires finite temperatures, a non-warmer utility and positive time");
    }
    if (!Double.isFinite(coreThermalMassKJK) || coreThermalMassKJK <= 0.0) {
      logger.warn("Core thermal mass not set for transient analysis. " + "Use setCoreThermalMass(kJ/K).");
      return;
    }

    // Total UA from steady-state analysis
    double totalUA_WK = 0.0;
    if (uaPerZone != null) {
      for (double ua : uaPerZone) {
        totalUA_WK += ua;
      }
    }
    if (!Double.isFinite(totalUA_WK) || totalUA_WK <= 0.0) {
      logger.warn(
          "UA not available for transient analysis of {}. Run steady-state first and remove any temperature cross.",
          getName());
      return;
    }

    logger.warn("{}: this cool-down assumes an unlimited flow of cooling gas, so the time is a lower bound. "
        + "Give the cooling gas stream to include its flow", getName());
    double totalUA_kWK = totalUA_WK / 1000.0;
    double dtHours = totalTimeHours / timeSteps;
    double dtSeconds = dtHours * 3600.0;
    double metalTemp = ambientTempC;

    // Cold fluid temperature (cold end composite)
    double fluidTempC = targetTempC;

    transientResults.add(new TransientPoint(0.0, metalTemp, fluidTempC, 0.0));

    for (int step = 1; step <= timeSteps; step++) {
      double approach = (ambientTempC - fluidTempC) * Math.exp(-totalUA_kWK / coreThermalMassKJK * dtSeconds * step);
      metalTemp = fluidTempC + approach;
      double duty = totalUA_kWK * approach;
      // Same lumped outlet screening assumption as the temperature balance.
      double fluidOutTemp = metalTemp;

      transientResults.add(new TransientPoint(step * dtHours, metalTemp, fluidOutTemp, duty));

      if (metalTemp <= targetTempC + 1.0) {
        break; // Converged to target
      }
    }
  }

  /**
   * Cool the core with a gas of limited flow (P7).
   *
   * <p>
   * The gas enters at its own temperature, warms up along the core and leaves at most as warm as the metal. The heat it
   * takes up cools the metal:
   * </p>
   *
   * <pre>
   *   m_metal * Cp_metal * dT_metal/dt = -m_gas * (h_gas,out - h_gas,in)
   * </pre>
   *
   * <p>
   * The metal has one temperature, the pressure of the gas is constant, and the heat transfer capacity is the UA of the
   * last solved exchanger. A cool-down flow is normally much smaller than the design flow. UA then matters little,
   * because the gas leaves almost as warm as the metal. Heat leakage, the other passages and the limit for the cooling
   * rate of the core are not included.
   * </p>
   *
   * <p>
   * The calculation stops when the metal reaches the target. {@link #getCooldownTimeHours()} gives that time, and
   * {@link #getTransientResults()} the points until then.
   * </p>
   *
   * @param coolingGas calculated stream of cooling gas, with its flow rate, inlet temperature and pressure
   * @param targetTempC metal temperature at which the cool-down is finished in deg C, not below the gas temperature
   * @param ambientTempC initial metal temperature in deg C, above the gas temperature
   * @param timeSteps number of reported time steps; the accuracy does not depend on it
   * @param totalTimeHours longest time in hours
   * @throws IllegalArgumentException if the temperatures, the time or the flow of the gas cannot give a cool-down
   * @throws IllegalStateException if the thermal mass or a valid UA is missing
   */
  public void runCooldownTransient(StreamInterface coolingGas, double targetTempC, double ambientTempC, int timeSteps,
      double totalTimeHours) {
    transientResults.clear();
    cooldownTimeHours = Double.NaN;
    SystemInterface gas = coolingGas.getFluid();
    double inletC = gas.getTemperature("C");
    double massFlow = gas.getFlowRate("kg/sec");
    if (timeSteps <= 0 || !Double.isFinite(totalTimeHours) || totalTimeHours <= 0.0) {
      throw new IllegalArgumentException("Cool-down requires a positive time and at least one time step");
    }
    if (!Double.isFinite(ambientTempC) || !(inletC <= targetTempC) || !(targetTempC < ambientTempC)) {
      throw new IllegalArgumentException(String.format(java.util.Locale.ROOT,
          "Cool-down from %.1f to %.1f C is not possible with gas of %.1f C", ambientTempC, targetTempC, inletC));
    }
    if (!Double.isFinite(massFlow) || massFlow <= 0.0) {
      throw new IllegalArgumentException("Cool-down requires a flow of cooling gas in " + coolingGas.getName());
    }
    double totalUA = uaPerZone == null ? 0.0 : Arrays.stream(uaPerZone).sum() / 1000.0;
    if (!Double.isFinite(coreThermalMassKJK) || coreThermalMassKJK <= 0.0 || !Double.isFinite(totalUA)
        || totalUA <= 0.0) {
      throw new IllegalStateException(
          "Cool-down of " + getName() + " needs a core thermal mass above zero, now " + coreThermalMassKJK
              + " kJ/K, and the UA of a solved exchanger without temperature cross, now " + totalUA + " kW/K");
    }

    CoolingGasHeatCurve curve = CoolingGasHeatCurve.of(gas, massFlow, ambientTempC);
    double metalC = ambientTempC;
    double stepSeconds = totalTimeHours * 3600.0 / timeSteps;
    addCooldownPoint(curve, 0.0, metalC, totalUA);
    for (int step = 1; step <= timeSteps && Double.isNaN(cooldownTimeHours); step++) {
      double elapsed = 0.0;
      while (elapsed < stepSeconds && metalC > targetTempC && metalC - inletC > COOLDOWN_FINISHED_K) {
        double difference = metalC - inletC;
        // The heat flow is written as rate * difference. The rate changes slowly, so an exponential step is stable.
        double rate = curve.outletAt(metalC, totalUA)[1] / difference / coreThermalMassKJK;
        double substep = Math.min(stepSeconds - elapsed, LARGEST_COOLDOWN_SUBSTEP / rate);
        double middleC = inletC + difference * Math.exp(-0.5 * rate * substep);
        rate = curve.outletAt(middleC, totalUA)[1] / (middleC - inletC) / coreThermalMassKJK;
        double nextC = inletC + difference * Math.exp(-rate * substep);
        if (nextC <= targetTempC) {
          // Find the moment inside the substep at which the target is reached.
          substep = targetTempC > inletC ? Math.log(difference / (targetTempC - inletC)) / rate : substep;
          nextC = targetTempC;
        }
        metalC = nextC;
        elapsed += substep;
      }
      double hours = ((step - 1) * stepSeconds + Math.min(elapsed, stepSeconds)) / 3600.0;
      if (metalC <= targetTempC) {
        cooldownTimeHours = hours;
      } else {
        hours = step * stepSeconds / 3600.0;
      }
      addCooldownPoint(curve, hours, metalC, totalUA);
    }
    if (Double.isNaN(cooldownTimeHours)) {
      logger.warn("{}: the core is at {} C after {} hours and has not reached the target of {} C", getName(), metalC,
          totalTimeHours, targetTempC);
    }
  }

  /**
   * Store one point of a cool-down with a cooling gas.
   *
   * @param curve heat curve of the cooling gas
   * @param hours time in hours
   * @param metalC metal temperature in deg C
   * @param totalUA heat transfer capacity in kW/K
   */
  private void addCooldownPoint(CoolingGasHeatCurve curve, double hours, double metalC, double totalUA) {
    double[] outlet = curve.outletAt(metalC, totalUA);
    transientResults.add(new TransientPoint(hours, metalC, outlet[0], outlet[1]));
  }

  // ════════════════════════════════════════════════════════════════════
  // P8: Core sizing (BAHX L × W × H)
  // ════════════════════════════════════════════════════════════════════

  /**
   * Size the BAHX core from total UA and fin geometry (P8).
   *
   * <p>
   * Calculates the required core dimensions (Length x Width x Height) from the total UA requirement and fin geometry.
   * The method assumes the Manglik-Bergles heat-transfer coefficient for the first stream with fin geometry set.
   * </p>
   *
   * <p>
   * The design procedure follows Chart Industries and Linde BAHX sizing guidelines:
   * </p>
   * <ol>
   * <li>Compute total UA from zone analysis</li>
   * <li>Estimate average h from j-factor and fluid properties</li>
   * <li>Required area A = UA / h</li>
   * <li>Core volume = A / beta (surface area density)</li>
   * <li>Distribute volume into L x W x H with aspect ratio constraints</li>
   * </ol>
   *
   * <p>
   * Also computes core weight assuming aluminium 3003 alloy density (2730 kg/m3) and typical void fraction of 0.3 (70%
   * metal fraction including headers and bars).
   * </p>
   *
   * @throws IllegalStateException if the temperature difference is zero or negative somewhere, because no finite core
   * can transfer the heat
   */
  public void sizeCore() {
    // Total UA
    double totalUA_WK = 0.0;
    if (uaPerZone != null) {
      for (double ua : uaPerZone) {
        totalUA_WK += ua;
      }
    }
    if (Double.isNaN(totalUA_WK)) {
      throw new IllegalStateException(
          "Cannot size the core of " + getName() + ": the smallest temperature difference is "
              + String.format(java.util.Locale.ROOT, "%.2f", minimumInternalTemperatureApproach)
              + " C. Change flow rates or outlet temperatures first.");
    }
    if (totalUA_WK <= 0.0) {
      logger.warn("Cannot size core: run steady-state first to get UA.");
      return;
    }

    // Find first stream with fin geometry
    FinGeometry refFin = null;
    int refIdx = -1;
    for (int i = 0; i < streamFinGeometry.size(); i++) {
      if (streamFinGeometry.get(i) != null) {
        refFin = streamFinGeometry.get(i);
        refIdx = i;
        break;
      }
    }
    if (refFin == null) {
      refFin = new FinGeometry(); // Use default BAHX fin geometry
    }

    // Average heat-transfer coefficient from j-factor
    double jAvg = (streamJFactor != null && refIdx >= 0 && refIdx < streamJFactor.length) ? streamJFactor[refIdx]
        : 0.003; // default engineering estimate for BAHX
    if (jAvg < 1e-6) {
      jAvg = 0.003;
    }

    // Rough average fluid properties for h = j * G * Cp * Pr^(-2/3)
    // Use representative BAHX value: h ~ 200-800 W/(m2 K) for LNG applications
    double hEst = 400.0; // W/(m2·K) typical for mixed refrigerant in BAHX

    // Required area
    double requiredArea = totalUA_WK / hEst; // m2

    // Core volume from surface area density
    double beta = refFin.getBeta(); // m2/m3
    if (beta < 1.0) {
      beta = 1000.0; // typical BAHX value
    }
    double coreVolume = requiredArea / beta; // m3

    // Aspect ratio: typical BAHX is 6:1:1 (L:W:H) for large MCHE
    // L = flow direction, typically 6-8 m for large LNG MCHE
    double aspectRatio = 6.0;
    double wh = Math.pow(coreVolume / aspectRatio, 1.0 / 3.0);
    double coreLength = aspectRatio * wh;
    double coreWidth = wh;
    double coreHeight = wh;

    // Weight: aluminium 3003 density = 2730 kg/m3, metal fraction ~0.3
    double metalFraction = 0.30;
    double alDensity = 2730.0;
    double weight = coreVolume * metalFraction * alDensity;

    // Number of layers per stream (assuming equal distribution)
    int nLayers = Math.max(1, (int) (coreHeight / (refFin.getFinHeight() + refFin.getPlateThickness())));

    coreGeometry.setLength(coreLength);
    coreGeometry.setWidth(coreWidth);
    coreGeometry.setHeight(coreHeight);
    coreGeometry.setWeight(weight);
    coreGeometry.setNumberOfLayers(nLayers);

    // Compute core thermal mass for transient analysis
    double cpAluminium = 0.9; // kJ/(kg·K)
    coreThermalMassKJK = weight * cpAluminium;

    logger.info(
        String.format("BAHX core sized: L=%.2f m, W=%.2f m, H=%.2f m, weight=%.0f kg, " + "area=%.0f m2, layers=%d",
            coreLength, coreWidth, coreHeight, weight, requiredArea, nLayers));
  }

  // ════════════════════════════════════════════════════════════════════
  // Mercury risk assessment
  // ════════════════════════════════════════════════════════════════════

  /**
   * Assess mercury attack risk for aluminium BAHX.
   *
   * <p>
   * Mercury attacks aluminium through liquid metal embrittlement (LME), forming amalgam that destroys the brazed
   * joints. The industry limit for mercury in feed gas to aluminium BAHX is typically less than 0.01 microg/Nm3 (10
   * nanogram/Nm3 or ~10 ppt).
   * </p>
   *
   * <p>
   * This method checks the mercury concentration against the safe limit and flags a warning if the BAHX material is
   * aluminium.
   * </p>
   *
   * @param mercuryPPB mercury concentration in ppb (parts per billion by volume)
   */
  public void assessMercuryRisk(double mercuryPPB) {
    if ("BAHX".equalsIgnoreCase(exchangerType) && mercuryPPB > MERCURY_SAFE_LIMIT_PPB) {
      mercuryRiskPresent = true;
      mercuryRiskMessage = String.format("CRITICAL: Mercury concentration %.1f ppb exceeds safe limit %.1f ppb for "
          + "aluminium BAHX. Risk of liquid metal embrittlement (LME). "
          + "Install mercury removal unit (activated carbon or metal sulfide bed) "
          + "upstream, or consider stainless steel PCHE alternative.", mercuryPPB, MERCURY_SAFE_LIMIT_PPB);
      logger.warn(mercuryRiskMessage);
    } else {
      mercuryRiskPresent = false;
      mercuryRiskMessage = "";
    }
  }
}
