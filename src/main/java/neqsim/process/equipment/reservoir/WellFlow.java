package neqsim.process.equipment.reservoir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.mechanicaldesign.well.WellFlowMechanicalDesign;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.RateUnit;

/**
 * WellFlow class - Inflow Performance Relationship (IPR) model for reservoir-to-wellbore flow.
 *
 * <p>
 * This class models the reservoir inflow into the wellbore using various IPR correlations. It calculates either the
 * bottom-hole flowing pressure (Pwf) from a specified flow rate, or the flow rate from a specified Pwf, depending on
 * the operating mode.
 * </p>
 *
 * <h2>Supported IPR Models</h2>
 * <ul>
 * <li><b>PRODUCTION_INDEX</b> - Constant PI using squared-pressure drawdown: q = PI × (Pr² - Pwf²)</li>
 * <li><b>VOGEL</b> - Solution gas drive oil wells (1968): q/qmax = 1 - 0.2(Pwf/Pr) - 0.8(Pwf/Pr)²</li>
 * <li><b>FETKOVICH</b> - Gas well deliverability (1973): q = C × (Pr² - Pwf²)ⁿ</li>
 * <li><b>BACKPRESSURE</b> - Non-Darcy/turbulence effects: Pr² - Pwf² = a×q + b×q²</li>
 * <li><b>TABLE</b> - Tabulated IPR from well tests</li>
 * </ul>
 *
 * <h2>Usage Example 1 - Basic Gas Well</h2>
 *
 * <pre>{@code
 * // Create reservoir stream at reservoir conditions
 * Stream reservoirStream = new Stream("reservoir", reservoirFluid);
 * reservoirStream.setFlowRate(5.0, "MSm3/day");
 * reservoirStream.run();
 *
 * // Create WellFlow with production index
 * WellFlow well = new WellFlow("gas producer");
 * well.setInletStream(reservoirStream);
 * well.setWellProductionIndex(5.0e-4); // MSm3/day/bar²
 * well.run();
 *
 * System.out.println("BHP = " + well.getOutletStream().getPressure("bara") + " bara");
 * }</pre>
 *
 * <h2>Usage Example 2 - Vogel IPR for Oil Well</h2>
 *
 * <pre>{@code
 * WellFlow oilWell = new WellFlow("oil producer");
 * oilWell.setInletStream(reservoirStream);
 *
 * // Set Vogel parameters from well test
 * // qTest=3000 Sm3/day at Pwf=180 bara, Pr=250 bara
 * oilWell.setVogelParameters(3000, 180, 250);
 * oilWell.run();
 * }</pre>
 *
 * <h2>Usage Example 3 - Multi-Layer Commingled Well</h2>
 *
 * <pre>{@code
 * WellFlow commingledWell = new WellFlow("commingled producer");
 * commingledWell.setInletStream(mainReservoirStream);
 *
 * // Add multiple producing layers, with the index in MSm3/day/bar²
 * commingledWell.addLayer("Upper Sand", upperStream, 220.0, 3.0e-4);
 * commingledWell.addLayer("Middle Sand", middleStream, 200.0, 2.0e-4);
 * commingledWell.addLayer("Lower Sand", lowerStream, 180.0, 1.5e-4);
 *
 * // Solve for commingled production at specified BHP
 * commingledWell.setOutletPressure(150.0, "bara");
 * commingledWell.run();
 *
 * // Get individual layer contributions
 * double[] layerRates = commingledWell.getLayerFlowRates("MSm3/day");
 * }</pre>
 *
 * <p>
 * A well with layers is always solved from the bottom-hole pressure given with
 * {@link #setOutletPressure(double, String)} to the rate. A single-layer well is solved the other way by default: from
 * the rate of the inlet stream to the bottom-hole pressure. In a commingled producer the layer streams give the fluids,
 * and the outlet is their mixture in proportion to the calculated layer rates. The inlet stream only connects the well
 * to the flowsheet.
 * </p>
 *
 * <h2>Integration with Process Simulation</h2>
 *
 * <pre>{@code
 * // Create reservoir
 * SimpleReservoir reservoir = new SimpleReservoir("Field");
 * reservoir.setReservoirFluid(fluid, gasVol, oilVol, waterVol);
 * StreamInterface prodStream = reservoir.addGasProducer("PROD-1");
 * prodStream.setFlowRate(5.0, "MSm3/day");
 *
 * // Create well with IPR
 * WellFlow wellIPR = new WellFlow("PROD-1 IPR");
 * wellIPR.setInletStream(prodStream);
 * wellIPR.setWellProductionIndex(5.0e-4);
 *
 * // Create tubing (VLP)
 * PipeBeggsAndBrills tubing = new PipeBeggsAndBrills("tubing", wellIPR.getOutletStream());
 * tubing.setLength(2500);
 * tubing.setElevation(2500);
 * tubing.setDiameter(0.1016);
 *
 * // Add to process system
 * ProcessSystem process = new ProcessSystem();
 * process.add(reservoir);
 * process.add(wellIPR);
 * process.add(tubing);
 * process.run();
 * }</pre>
 *
 * @author asmund
 * @version $Id: $Id
 * @see TubingPerformance
 * @see WellSystem
 * @see SimpleReservoir
 */
public class WellFlow extends TwoPortEquipment {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ThrottlingValve.class);
  SystemInterface thermoSystem;
  private double wellProductionIndex = 0;
  /** Last physical interval charged to the well clock; algebraic passes may repeat its identifier. */
  private UUID lastTransientInterval;
  double pressureOut = 1.0;
  String pressureUnit = "bara";
  boolean useWellProductionIndex = false;
  boolean calcpressure = true;

  /** Mechanical design carrying the rough well CAPEX. */
  private WellFlowMechanicalDesign wellFlowMechanicalDesign = null;

  // ----------------------------------------------------------------
  // Subsurface capacity-constraint support (drawdown / min BHP)
  // ----------------------------------------------------------------
  /** Default maximum allowable reservoir drawdown (Pr - Pwf), bar. */
  private static final double DEFAULT_MAX_DRAWDOWN_BAR = 9999.0;
  /** Maximum allowable reservoir drawdown (Pr - Pwf), bar. */
  private double maxDrawdownBar = DEFAULT_MAX_DRAWDOWN_BAR;
  /**
   * Minimum allowable flowing bottom-hole pressure (Pwf), bara. A value of 0 disables the minimum BHP constraint.
   */
  private double minBottomHolePressureBara = 0.0;
  /** Whether the subsurface capacity constraints participate in capacity analysis. */
  private boolean wellConstraintsEnabled = false;

  /**
   * Flow direction mode for the well.
   */
  public enum FlowMode {
    /** Standard production mode (fluid flows from reservoir to wellbore). */
    PRODUCTION,
    /** Injection mode (fluid flows from wellbore to reservoir). */
    INJECTION
  }

  /** Inflow performance models supported by the well. */
  public enum InflowPerformanceModel {
    /** Constant production index. */
    PRODUCTION_INDEX,
    /** Vogel correlation for solution gas drive wells. */
    VOGEL,
    /** Fetkovich correlation for gas wells. */
    FETKOVICH,
    /** Backpressure equation with optional non-Darcy term. */
    BACKPRESSURE,
    /** Table-driven inflow curve (flow vs. bottom-hole pressure). */
    TABLE,
    /**
     * Liquid inflow relationship supplied as an {@link InflowPerformance} object: linear, Vogel, composite or Joshi
     * horizontal, in Sm3/day against a drawdown in bar rather than against a difference of squared pressures.
     */
    LIQUID_INFLOW
  }

  InflowPerformanceModel inflowModel = InflowPerformanceModel.PRODUCTION_INDEX;
  /** Liquid inflow relationship, used when the model is {@link InflowPerformanceModel#LIQUID_INFLOW}. */
  private InflowPerformance inflowPerformance = null;
  /** Stock-tank liquid rate for the liquid inflow model, Sm3/day. */
  private double liquidRateSm3PerDay = 0.0;
  /** Produced-stream mass per stock-tank liquid volume, kg/Sm3, or NaN when not configured. */
  private volatile double producedMassPerStockTankVolumeKgPerSm3 = Double.NaN;
  // Vogel parameters
  double vogelQmax = 0.0;
  double vogelRefPres = 0.0;
  // Fetkovich parameters
  double fetkovichC = 0.0;
  double fetkovichN = 1.0;
  // Backpressure parameters
  double backpressureA = 0.0;
  double backpressureB = 0.0;
  // Table-driven inflow parameters
  double[] inflowTablePwf = new double[0];
  double[] inflowTableRate = new double[0];

  // Multi-layer support
  private List<ReservoirLayer> layers = new ArrayList<>();
  private boolean isMultiLayer = false;
  private FlowMode flowMode = FlowMode.PRODUCTION;
  private String targetZoneName = null;
  /** Opt-in linear liquid injection with mass coefficients; absent in old streams means false. */
  private boolean liquidMassInjection = false;

  /**
   * Restore persisted layer definitions, with an explicit diagnostic for old streams that omitted them.
   *
   * @param input serialized well input
   * @throws IOException if the stream cannot be read or a layered definition is missing
   * @throws ClassNotFoundException if a serialized class is unavailable
   */
  private void readObject(ObjectInputStream input) throws IOException, ClassNotFoundException {
    input.defaultReadObject();
    if (!Double.isFinite(producedMassPerStockTankVolumeKgPerSm3) || producedMassPerStockTankVolumeKgPerSm3 <= 0.0) {
      producedMassPerStockTankVolumeKgPerSm3 = Double.NaN;
    }
    if (isMultiLayer && (layers == null || layers.isEmpty())) {
      throw new InvalidObjectException(
          "Layered WellFlow has no persisted zones. Rebuild from the original model inputs; "
              + "older serialized wells omitted the layer definitions.");
    }
    if (layers == null) {
      layers = new ArrayList<>();
    }
  }

  /**
   * Represents a single reservoir layer for commingled well production or injection.
   *
   * <p>
   * Layer definitions and calculated rates participate in the enclosing well's serialization-based deep copy. Stream
   * aliases are preserved within that serialized object graph; copied fluids are independent of the source.
   * </p>
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static class ReservoirLayer implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    /** Layer name. */
    public String name;
    /** Stream from this layer. */
    public StreamInterface stream;
    /** Reservoir pressure for this layer (bara). */
    public double reservoirPressure;
    /** Legacy coefficient, or kg/(s bar) for explicitly configured liquid mass injection. */
    public double productivityIndex;
    /** Calculated legacy MSm3/day rate, or kg/s for explicitly configured liquid mass injection. */
    public double calculatedRate;
    /** Fracture pressure for this layer (bara). -1 means not set. */
    public double fracturePressure = -1.0;
    /** Stress contrast at caprock/barrier boundary (bar). */
    public double barrierStressContrast = 0.0;
    /** Whether this is the target zone for injection. */
    public boolean isTargetZone = false;
    /** Optional pressure-dependent radial-Darcy pure-water law. */
    private RadialDarcyWaterInjectivity radialDarcyWaterInjectivity;
    /** Evidence from the most recent accepted radial-Darcy evaluation. */
    private RadialDarcyWaterInjectivity.Result radialDarcyWaterInjectivityResult;

    /**
     * Create a reservoir layer.
     *
     * @param name layer identifier
     * @param stream fluid stream from layer
     * @param reservoirPressure layer reservoir pressure (bara)
     * @param pi layer productivity index
     */
    public ReservoirLayer(String name, StreamInterface stream, double reservoirPressure, double pi) {
      this.name = name;
      this.stream = stream;
      this.reservoirPressure = reservoirPressure;
      this.productivityIndex = pi;
    }

    /**
     * Update the reservoir pressure owned by this layer.
     *
     * <p>
     * The layer pressure and its reservoir stream are updated together so repeated coupled field-network calculations
     * do not carry contradictory lifecycle state. This method changes only the reservoir boundary; it does not alter
     * injectivity/productivity, fracture pressure, fluid composition, or network topology.
     * </p>
     *
     * @param pressure new absolute reservoir pressure
     * @param unit pressure unit accepted by {@link PressureUnit}
     */
    public void setReservoirPressure(double pressure, String unit) {
      double pressureBara = new PressureUnit(pressure, unit).getValue("bara");
      if (!Double.isFinite(pressureBara) || pressureBara <= 0.0) {
        throw new IllegalArgumentException("Reservoir pressure must be finite and positive");
      }
      this.reservoirPressure = pressureBara;
      if (stream != null) {
        stream.setPressure(pressureBara, "bara");
      }
    }

    /**
     * Get the reservoir pressure owned by this layer.
     *
     * @param unit requested pressure unit accepted by {@link PressureUnit}
     * @return reservoir pressure in the requested unit
     */
    public double getReservoirPressure(String unit) {
      return new PressureUnit(reservoirPressure, "bara").getValue(unit);
    }

    /**
     * Set the fracture pressure for this layer.
     *
     * @param pressure fracture pressure
     * @param unit pressure unit ("bara", "psia")
     */
    public void setFracturePressure(double pressure, String unit) {
      if ("psia".equalsIgnoreCase(unit)) {
        this.fracturePressure = pressure * 0.0689476;
      } else {
        this.fracturePressure = pressure;
      }
    }

    /**
     * Set the stress contrast at the barrier/caprock boundary of this layer.
     *
     * @param contrast stress contrast value
     * @param unit stress unit ("bar", "psi", "MPa")
     */
    public void setBarrierStressContrast(double contrast, String unit) {
      if ("psi".equalsIgnoreCase(unit)) {
        this.barrierStressContrast = contrast * 0.0689476;
      } else if ("MPa".equalsIgnoreCase(unit)) {
        this.barrierStressContrast = contrast * 10.0;
      } else {
        this.barrierStressContrast = contrast;
      }
    }

    /**
     * Check whether an induced fracture at the given BHP would be contained within this zone.
     *
     * <p>
     * Containment condition: net pressure must be below the stress contrast at zone boundary plus any tensile strength
     * of the barrier rock.
     * </p>
     *
     * @param bhp bottom-hole pressure (bara)
     * @return true if fracture is expected to remain contained
     */
    public boolean isFractureContained(double bhp) {
      if (fracturePressure < 0) {
        return true; // No fracture data set - assume contained
      }
      double netPressure = bhp - fracturePressure;
      return netPressure < barrierStressContrast;
    }

    /**
     * Get the fracture containment safety margin at the given BHP.
     *
     * @param bhp bottom-hole pressure (bara)
     * @return margin (bar); positive means contained, negative means breach risk
     */
    public double getFractureContainmentMargin(double bhp) {
      if (fracturePressure < 0) {
        return Double.MAX_VALUE;
      }
      double netPressure = bhp - fracturePressure;
      return barrierStressContrast - netPressure;
    }

    /**
     * Gets the configured pressure-dependent water-injectivity law.
     *
     * @return radial-Darcy law, or null for a constant mass coefficient
     */
    public RadialDarcyWaterInjectivity getRadialDarcyWaterInjectivity() {
      return radialDarcyWaterInjectivity;
    }

    /**
     * Gets evidence from the most recent accepted pressure-dependent evaluation.
     *
     * @return immutable evidence, or null before a successful radial-Darcy solve
     */
    public RadialDarcyWaterInjectivity.Result getRadialDarcyWaterInjectivityResult() {
      return radialDarcyWaterInjectivityResult;
    }
  }

  /**
   * Constructor for WellFlow.
   *
   * @param name a {@link java.lang.String} object
   */
  public WellFlow(String name) {
    super(name);
  }

  /** {@inheritDoc} */
  @Override
  public WellFlowMechanicalDesign getMechanicalDesign() {
    if (wellFlowMechanicalDesign == null) {
      initMechanicalDesign();
    }
    return wellFlowMechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    wellFlowMechanicalDesign = new WellFlowMechanicalDesign(this);
  }

  /**
   * Set the rough all-in well CAPEX (drilling + completion + wellhead) used by the cost rollups.
   *
   * @param wellCapexUsd well CAPEX in USD
   */
  public void setWellCapex(double wellCapexUsd) {
    getMechanicalDesign().setWellCapexUsd(wellCapexUsd);
  }

  /**
   * Get the rough all-in well CAPEX (drilling + completion + wellhead).
   *
   * @return well CAPEX in USD
   */
  public double getWellCapex() {
    return getMechanicalDesign().getWellCapexUsd();
  }

  /**
   * Add a reservoir layer for commingled production.
   *
   * <p>
   * Multiple layers can contribute to the total well flow. Each layer has its own reservoir pressure and productivity
   * index. The flow from each layer is calculated based on the common bottom-hole pressure as q = PI * (Pr² - Pwf²),
   * and a layer below the bottom-hole pressure does not flow. The index has the same basis as
   * {@link #setWellProductionIndex(double)}. An index in Sm3/day/bar² must be divided by 1.0e6 first.
   * </p>
   *
   * @param name layer identifier
   * @param stream stream representing the layer fluid
   * @param reservoirPressure layer reservoir pressure (bara)
   * @param pi layer productivity index (gas-equivalent MSm3/day/bar², absolute pressures)
   */
  public void addLayer(String name, StreamInterface stream, double reservoirPressure, double pi) {
    requireLegacyLayerBasis();
    layers.add(new ReservoirLayer(name, stream, reservoirPressure, pi));
    isMultiLayer = true;
  }

  /**
   * Add an injection zone with fracture pressure limit.
   *
   * <p>
   * For injection wells, each zone has a reservoir pressure, injectivity index, and a fracture pressure that limits the
   * maximum allowable BHP. This legacy API uses q_i = II_i * (Pwf² - Pres_i²) for every fluid and sets the total in
   * gas-standard MSm3/day. It does not select a liquid law from the fluid phase. Use {@link #addLiquidInjectionZone}
   * for an explicit linear mass-basis liquid model.
   * </p>
   *
   * @param name zone identifier
   * @param zoneFluid stream representing the zone fluid
   * @param reservoirPressure zone reservoir pressure (bara)
   * @param injectivityIndex legacy zone injectivity index (MSm3/day/bar²)
   * @param fracturePressure zone fracture pressure (bara)
   */
  public void addInjectionZone(String name, StreamInterface zoneFluid, double reservoirPressure,
      double injectivityIndex, double fracturePressure) {
    requireLegacyLayerBasis();
    ReservoirLayer layer = new ReservoirLayer(name, zoneFluid, reservoirPressure, injectivityIndex);
    layer.fracturePressure = fracturePressure;
    layers.add(layer);
    isMultiLayer = true;
    flowMode = FlowMode.INJECTION;
    refreshWellCapacityConstraints();
  }

  /**
   * Add a liquid injection zone with explicit mass injectivity, without reinterpreting legacy coefficients.
   *
   * <p>
   * The rate is Jm * max(Pbh - Pr, 0), in kg/s, with pressures in bara and Jm in kg/(s bar). For an incompressible
   * volume-based index Jv in m3/(day bar), a caller-declared reference density rho gives Jm = rho * Jv / 86400. No
   * standard-gas-volume conversion or automatic density/calibration assumption is made. All zones in this well must use
   * this API. The inlet stream owns injected composition and temperature; zone streams are reservoir boundary metadata.
   * Each solve requires a single liquid phase at the imposed BHP and inlet temperature. Fracture limits are reported,
   * not used to clip the rate. This steady linear model excludes crossflow, pressure-dependent injectivity, fracture
   * growth and transient reservoir response.
   * </p>
   *
   * @param name unique non-empty zone name
   * @param zoneFluid reservoir boundary stream, not the injected composition
   * @param reservoirPressure positive finite reservoir pressure in bara
   * @param massInjectivity non-negative finite mass injectivity in kg/(s bar)
   * @param fracturePressure positive finite fracture pressure in bara, or -1 when unspecified
   * @throws IllegalArgumentException if a zone input is invalid
   * @throws IllegalStateException if legacy zones are already configured
   */
  public void addLiquidInjectionZone(String name, StreamInterface zoneFluid, double reservoirPressure,
      double massInjectivity, double fracturePressure) {
    if (!layers.isEmpty() && !liquidMassInjection) {
      throw new IllegalStateException("Cannot mix liquid mass injectivity with legacy zone coefficients");
    }
    if (name == null || name.trim().isEmpty() || zoneFluid == null) {
      throw new IllegalArgumentException("Liquid injection requires a zone name and reservoir boundary stream");
    }
    for (ReservoirLayer existing : layers) {
      if (name.equals(existing.name)) {
        throw new IllegalArgumentException("Duplicate liquid injection zone: " + name);
      }
    }
    ReservoirLayer layer = new ReservoirLayer(name, zoneFluid, reservoirPressure, massInjectivity);
    layer.fracturePressure = fracturePressure;
    validateLiquidInjectionLayer(layer);
    layer.isTargetZone = name.equals(targetZoneName);
    layer.calculatedRate = Double.NaN;
    layers.add(layer);
    liquidMassInjection = true;
    isMultiLayer = true;
    flowMode = FlowMode.INJECTION;
    refreshWellCapacityConstraints();
  }

  /**
   * Adds a live pure-water zone using the shared pressure-dependent radial-Darcy law.
   *
   * <p>
   * The law returns standard water volume in Sm3/day and its IF97 standard density. This well converts that evidence to
   * kg/s for the canonical network boundary. The injected inlet fluid must contain ordinary water only and remain a
   * single liquid at the imposed BHP. Formation PVT is refreshed at the zone's current reservoir pressure on every
   * solve. Fracture limits are reported and remain fail-closed in the network coupler; this method does not calibrate
   * permeability, skin, relative permeability or fracture behavior.
   * </p>
   *
   * @param name unique non-empty zone name
   * @param zoneFluid reservoir boundary stream, not the injected composition
   * @param reservoirPressure positive finite reservoir pressure (bara)
   * @param injectivity pressure-dependent IAPWS pure-water radial-Darcy law
   * @param fracturePressure positive finite fracture pressure (bara), or -1 when unspecified
   * @throws IllegalArgumentException if a zone input or injectivity basis is invalid
   * @throws IllegalStateException if legacy zones are already configured
   */
  public void addRadialDarcyWaterInjectionZone(String name, StreamInterface zoneFluid, double reservoirPressure,
      RadialDarcyWaterInjectivity injectivity, double fracturePressure) {
    if (!layers.isEmpty() && !liquidMassInjection) {
      throw new IllegalStateException("Cannot mix radial-Darcy water injectivity with legacy zone coefficients");
    }
    if (name == null || name.trim().isEmpty() || zoneFluid == null || injectivity == null) {
      throw new IllegalArgumentException("Radial-Darcy water injection requires a zone name, stream and law");
    }
    if (injectivity.getPvtMode() != RadialDarcyWaterInjectivity.PvtMode.IAPWS_IF97_PURE_WATER) {
      throw new IllegalArgumentException("Live radial-Darcy water injection requires the IAPWS pure-water basis");
    }
    for (ReservoirLayer existing : layers) {
      if (name.equals(existing.name)) {
        throw new IllegalArgumentException("Duplicate liquid injection zone: " + name);
      }
    }
    ReservoirLayer layer = new ReservoirLayer(name, zoneFluid, reservoirPressure, Double.NaN);
    layer.fracturePressure = fracturePressure;
    layer.radialDarcyWaterInjectivity = injectivity;
    validateLiquidInjectionLayer(layer);
    layer.isTargetZone = name.equals(targetZoneName);
    layer.calculatedRate = Double.NaN;
    layers.add(layer);
    liquidMassInjection = true;
    isMultiLayer = true;
    flowMode = FlowMode.INJECTION;
    refreshWellCapacityConstraints();
  }

  /**
   * Whether zones use the explicit linear kg/(s bar) liquid-injection basis.
   *
   * @return true for explicit mass-basis liquid zones; false for legacy models
   */
  public boolean isLiquidMassInjection() {
    return liquidMassInjection;
  }

  /**
   * Prevent mixing units in one zone allocation.
   *
   * @throws IllegalStateException if the well already uses liquid mass injectivity
   */
  private void requireLegacyLayerBasis() {
    if (liquidMassInjection) {
      throw new IllegalStateException("Cannot add legacy layers to a liquid mass-injection well");
    }
  }

  /**
   * Validate mutable layer inputs again at every liquid solve.
   *
   * @param layer reservoir boundary and mass coefficient
   * @throws IllegalArgumentException if pressure, coefficient or fracture limit is invalid
   */
  private void validateLiquidInjectionLayer(ReservoirLayer layer) {
    boolean invalidInjectivity = layer.radialDarcyWaterInjectivity == null
        ? !Double.isFinite(layer.productivityIndex) || layer.productivityIndex < 0.0
        : layer.radialDarcyWaterInjectivity.getPvtMode() != RadialDarcyWaterInjectivity.PvtMode.IAPWS_IF97_PURE_WATER;
    if (!Double.isFinite(layer.reservoirPressure) || layer.reservoirPressure <= 0.0 || invalidInjectivity
        || !Double.isFinite(layer.fracturePressure)
        || (layer.fracturePressure <= 0.0 && layer.fracturePressure != -1.0)) {
      throw new IllegalArgumentException("Liquid injection requires positive pressure, a valid mass/radial-Darcy "
          + "injectivity basis and positive fracture pressure (or -1 when unspecified)");
    }
  }

  /**
   * Set the flow mode (production or injection).
   *
   * @param mode flow mode
   */
  public void setFlowMode(FlowMode mode) {
    this.flowMode = mode;
    refreshWellCapacityConstraints();
  }

  /**
   * Get the current flow mode.
   *
   * @return current flow mode
   */
  public FlowMode getFlowMode() {
    return flowMode;
  }

  /**
   * Set the name of the target zone for injection efficiency calculation.
   *
   * @param name target zone name
   */
  public void setTargetZone(String name) {
    this.targetZoneName = name;
    for (ReservoirLayer layer : layers) {
      layer.isTargetZone = layer.name.equals(name);
    }
  }

  /**
   * Get allocation fractions showing how injected fluid distributes across zones.
   *
   * @return array of zone allocation fractions (sum to 1.0)
   */
  public double[] getZoneAllocationFractions() {
    requireLiquidRateEvidence();
    if (layers.isEmpty()) {
      return new double[0];
    }
    double totalRate = 0.0;
    for (ReservoirLayer layer : layers) {
      totalRate += Math.abs(layer.calculatedRate);
    }
    double[] fractions = new double[layers.size()];
    for (int i = 0; i < layers.size(); i++) {
      fractions[i] = totalRate > 0 ? Math.abs(layers.get(i).calculatedRate) / totalRate : 0.0;
    }
    return fractions;
  }

  /**
   * Check fracture risk for each zone at the current BHP.
   *
   * @return array of booleans; true if BHP exceeds fracture pressure for that zone
   */
  public boolean[] getZoneFractureRisk() {
    boolean[] risks = new boolean[layers.size()];
    double bhp = getSpecifiedBottomHolePressureBara();
    for (int i = 0; i < layers.size(); i++) {
      ReservoirLayer layer = layers.get(i);
      if (layer.fracturePressure > 0) {
        risks[i] = bhp > layer.fracturePressure;
      }
    }
    return risks;
  }

  /**
   * Get injection efficiency: fraction of total rate entering the target zone.
   *
   * @return injection efficiency (0.0 to 1.0); 1.0 means all fluid enters target
   */
  public double getInjectionEfficiency() {
    requireLiquidRateEvidence();
    double totalRate = 0.0;
    double targetRate = 0.0;
    for (ReservoirLayer layer : layers) {
      double absRate = Math.abs(layer.calculatedRate);
      totalRate += absRate;
      if (layer.isTargetZone) {
        targetRate += absRate;
      }
    }
    return totalRate > 0 ? targetRate / totalRate : 0.0;
  }

  /**
   * Get total out-of-zone injection rate (sum of rates into non-target zones).
   *
   * @param unit a unit accepted by {@link #getLayerFlowRates(String)}
   * @return out-of-zone rate
   * @throws IllegalArgumentException if the unit is not supported
   */
  public double getOutOfZoneRate(String unit) {
    requireLiquidRateEvidence();
    double[] rates = getLayerFlowRates(unit);
    double oozRate = 0.0;
    for (int i = 0; i < rates.length; i++) {
      if (!layers.get(i).isTargetZone && rates[i] > 0.0) {
        oozRate += rates[i];
      }
    }
    return oozRate;
  }

  /**
   * Get the number of reservoir layers.
   *
   * @return number of layers
   */
  public int getNumberOfLayers() {
    return layers.size();
  }

  /**
   * Get flow rates from individual layers.
   *
   * <p>
   * Layers with an index in MSm3/day/bar² accept standard volume, molar and mass units, for example "MSm3/day",
   * "Sm3/day", "kmol/hr" and "kg/hr". Mass uses the molar mass of the layer fluid, or of the injected fluid for an
   * injector. Explicit liquid injection accepts only mass units.
   * </p>
   *
   * @param unit flow unit; only "kg/sec", "kg/s", "kg/hr" or "kg/day" for liquid mass injection
   * @return array of layer flow rates
   * @throws IllegalArgumentException if the unit is not supported
   */
  public double[] getLayerFlowRates(String unit) {
    double[] rates = new double[layers.size()];
    for (int i = 0; i < layers.size(); i++) {
      ReservoirLayer layer = layers.get(i);
      rates[i] = liquidMassInjection ? convertLiquidMassRate(layer.calculatedRate, unit)
          : convertStandardVolumeRate(layer, unit);
    }
    return rates;
  }

  /**
   * Convert the rate of a layer with a squared-pressure index, which is stored in MSm3/day.
   *
   * <p>
   * Units that need a density at flowing conditions are refused. The layer rate alone does not define one, and
   * {@link RateUnit} would return zero or infinity.
   * </p>
   *
   * @param layer layer with a calculated rate
   * @param unit requested standard volume, molar or mass unit
   * @return converted rate
   * @throws IllegalArgumentException if the unit is null or not supported
   */
  private double convertStandardVolumeRate(ReservoirLayer layer, String unit) {
    // Both volume labels were accepted in any letter case before, so keep that.
    if ("MSm3/day".equalsIgnoreCase(unit)) {
      return layer.calculatedRate;
    }
    if ("Sm3/day".equalsIgnoreCase(unit)) {
      return layer.calculatedRate * 1.0e6;
    }
    if (unit == null || !unit.matches("(M?Sm\\^?3|k?mole?|kg)/.+")) {
      throw new IllegalArgumentException("Layer rates of well '" + getName() + "' are available in standard volume, "
          + "molar and mass units, for example MSm3/day, Sm3/day, kmol/hr or kg/hr, not in '" + unit + "'");
    }
    String rateUnit = "kg/s".equals(unit) ? "kg/sec" : unit;
    double molarMass = unit.startsWith("kg") ? getLayerFluidStream(layer).getThermoSystem().getMolarMass() : 0.0;
    return RateUnit.convert(layer.calculatedRate, "MSm3/day", rateUnit, molarMass, 0.0, 0.0);
  }

  /**
   * Get the stream with the fluid that flows through a layer: the layer fluid for a producer, and the injected fluid
   * for an injector.
   *
   * @param layer reservoir layer
   * @return stream with the flowing fluid
   */
  private StreamInterface getLayerFluidStream(ReservoirLayer layer) {
    return flowMode == FlowMode.INJECTION && getInletStream() != null ? getInletStream() : layer.stream;
  }

  /**
   * Get the specified bottom-hole pressure in the unit of the layer pressures.
   *
   * @return specified bottom-hole pressure in bara
   */
  private double getSpecifiedBottomHolePressureBara() {
    return new PressureUnit(pressureOut, pressureUnit).getValue("bara");
  }

  /**
   * Convert an explicit liquid mass rate without accepting ambiguous volume units.
   *
   * @param rate rate in kg/s
   * @param unit requested mass unit
   * @return converted rate
   * @throws IllegalArgumentException if the unit is not supported
   */
  private double convertLiquidMassRate(double rate, String unit) {
    if ("kg/sec".equals(unit) || "kg/s".equals(unit)) {
      return rate;
    }
    if ("kg/hr".equals(unit)) {
      return rate * 3600.0;
    }
    if ("kg/day".equals(unit)) {
      return rate * 86400.0;
    }
    throw new IllegalArgumentException("Liquid injection rates require kg/sec, kg/s, kg/hr or kg/day; "
        + "no implicit standard-volume basis is available");
  }

  /**
   * Prevent an unrun or rejected liquid solve from reporting apparently valid zero allocation.
   *
   * @throws IllegalStateException if calculated liquid zone rates are unavailable
   */
  private void requireLiquidRateEvidence() {
    if (liquidMassInjection) {
      for (ReservoirLayer layer : layers) {
        if (!Double.isFinite(layer.calculatedRate)) {
          throw new IllegalStateException("Liquid injection allocation requires a successful well solve");
        }
      }
    }
  }

  /**
   * Get a specific layer by index.
   *
   * @param index layer index
   * @return ReservoirLayer object
   */
  public ReservoirLayer getLayer(int index) {
    return layers.get(index);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (isMultiLayer) {
      runMultiLayer(id);
      return;
    }

    thermoSystem = getInletStream().getThermoSystem().clone();
    thermoSystem.setPressure(pressureOut, pressureUnit);
    outStream.setThermoSystem(thermoSystem);

    double presRes = getInletStream().getPressure("bara");

    switch (inflowModel) {
    case VOGEL:
      if (calcpressure) {
        double q = getInletStream().getFlowRate("MSm3/day");
        double term = q / vogelQmax;
        double a = 0.8;
        double b = 0.2;
        double c = term - 1.0;
        double disc = b * b - 4.0 * a * c;
        if (disc < 0) {
          logger.error("pressure lower that 0");
          throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow",
              "run:calcOutletPressure", "pressure", "- Outlet pressure is negative" + pressureOut));
        }
        double x = (-b + Math.sqrt(disc)) / (2.0 * a);
        outStream.setPressure(presRes * x, "bara");
      } else {
        outStream.setFlowRate(calculateProducedRate(thermoSystem.getPressure("bara"), presRes), "MSm3/day");
      }
      break;
    case FETKOVICH:
      if (calcpressure) {
        double q = getInletStream().getFlowRate("MSm3/day");
        double delta = Math.pow(q / fetkovichC, 1.0 / fetkovichN);
        if (Math.pow(presRes, 2.0) - delta < 0) {
          logger.error("pressure lower that 0");
          throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow",
              "run:calcOutletPressure", "pressure", "- Outlet pressure is negative" + pressureOut));
        }
        outStream.setPressure(Math.sqrt(Math.pow(presRes, 2.0) - delta), "bara");
      } else {
        outStream.setFlowRate(calculateProducedRate(thermoSystem.getPressure("bara"), presRes), "MSm3/day");
      }
      break;
    case BACKPRESSURE:
      if (calcpressure) {
        double q = getInletStream().getFlowRate("MSm3/day");
        double delta = backpressureA * q + backpressureB * Math.pow(q, 2.0);
        if (Math.pow(presRes, 2.0) - delta < 0) {
          logger.error("pressure lower that 0");
          throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow",
              "run:calcOutletPressure", "pressure", "- Outlet pressure is negative" + pressureOut));
        }
        outStream.setPressure(Math.sqrt(Math.pow(presRes, 2.0) - delta), "bara");
      } else {
        outStream.setFlowRate(calculateProducedRate(thermoSystem.getPressure("bara"), presRes), "MSm3/day");
      }
      break;
    case TABLE:
      if (inflowTablePwf.length < 2 || inflowTableRate.length < 2) {
        throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow", "run", "table",
            "- Table-driven inflow requires at least two points"));
      }
      if (calcpressure) {
        double q = getInletStream().getFlowRate("MSm3/day");
        outStream.setPressure(interpolatePressureForFlow(q), "bara");
      } else {
        outStream.setFlowRate(calculateProducedRate(thermoSystem.getPressure("bara"), presRes), "MSm3/day");
      }
      break;
    case LIQUID_INFLOW:
      if (inflowPerformance == null) {
        throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow", "run",
            "inflowPerformance", "- a liquid inflow relationship must be set first"));
      }
      inflowPerformance.setReservoirPressure(presRes);
      if (calcpressure) {
        outStream.setPressure(inflowPerformance.bottomHolePressure(liquidRateSm3PerDay), "bara");
      } else {
        liquidRateSm3PerDay = inflowPerformance.rate(thermoSystem.getPressure("bara"));
        if (hasProducedMassPerStockTankVolume()) {
          outStream.setFlowRate(Math.max(0.0, liquidRateSm3PerDay) * producedMassPerStockTankVolumeKgPerSm3 / 86400.0,
              "kg/sec");
        }
      }
      break;
    case PRODUCTION_INDEX:
    default:
      if (useWellProductionIndex) {
        if (calcpressure) {
          double presout;
          if (Math.pow(presRes, 2.0) - getInletStream().getFlowRate("MSm3/day") / wellProductionIndex > 0) {
            presout = Math
                .sqrt(Math.pow(presRes, 2.0) - getInletStream().getFlowRate("MSm3/day") / wellProductionIndex);
          } else {
            logger.error("pressure lower that 0");
            throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow",
                "run:calcOutletPressure", "pressure", "- Outlet pressure is negative" + pressureOut));
          }
          outStream.setPressure(presout, "bara");
        } else {
          outStream.setFlowRate(calculateProducedRate(thermoSystem.getPressure("bara"), presRes), "MSm3/day");
        }
      } else {
        wellProductionIndex = getInletStream().getFlowRate("MSm3/day")
            / (Math.pow(presRes, 2.0) - Math.pow(thermoSystem.getPressure("bara"), 2.0));
      }
      break;
    }
    outStream.run();
  }

  /**
   * Calculate the rate that the outlet stream gets. A well with a bottom-hole pressure at or above the reservoir
   * pressure does not flow. The inflow models are negative there, or not a number for Fetkovich, because crossflow into
   * the reservoir is not modelled.
   *
   * @param pwf flowing bottom-hole pressure in bara
   * @param presRes reservoir pressure in bara
   * @return rate in MSm3/day, zero when the reservoir can not deliver
   */
  private double calculateProducedRate(double pwf, double presRes) {
    if (inflowModel == InflowPerformanceModel.FETKOVICH && pwf >= presRes) {
      return 0.0;
    }
    return Math.max(0.0, calculateStreamInflow(pwf, presRes));
  }

  /**
   * Evaluate the single-layer inflow models that give the rate of the complete well stream.
   *
   * @param pwf flowing bottom-hole pressure in bara
   * @param presRes reservoir pressure in bara
   * @return rate in MSm3/day
   */
  private double calculateStreamInflow(double pwf, double presRes) {
    double squaredDrawdown = Math.pow(presRes, 2.0) - Math.pow(pwf, 2.0);
    switch (inflowModel) {
    case VOGEL:
      return vogelQmax * (1.0 - 0.2 * (pwf / presRes) - 0.8 * Math.pow(pwf / presRes, 2.0));
    case FETKOVICH:
      return fetkovichC * Math.pow(squaredDrawdown, fetkovichN);
    case BACKPRESSURE:
      return computeBackpressureFlow(squaredDrawdown);
    case TABLE:
      return interpolateFlowForPressure(pwf);
    default:
      return wellProductionIndex * squaredDrawdown;
    }
  }

  /**
   * Calculate how much the reservoir delivers at a flowing bottom-hole pressure, with the inflow model that is set. No
   * stream is changed or flashed, so this is fast enough for use inside an iteration. A liquid inflow model needs
   * {@link #setProducedMassPerStockTankVolume(double)}, because the stock-tank volume alone does not give the rate of
   * the complete well stream.
   *
   * @param pressure flowing bottom-hole pressure
   * @param unit pressure unit
   * @return standard gas-equivalent rate of the complete well stream in Sm3/day, zero at or above reservoir pressure
   * @throws IllegalStateException if the well is an injector, or if no usable inflow model is set
   */
  public double calculateInflowRate(double pressure, String unit) {
    if (flowMode == FlowMode.INJECTION) {
      throw new IllegalStateException("Well '" + getName() + "' is an injector and has no inflow from the reservoir");
    }
    double pwf = PressureUnit.convert(pressure, unit, "bara");
    double reservoirPressure = getShutInBottomHolePressure();
    if (pwf >= reservoirPressure) {
      return 0.0;
    }
    if (isMultiLayer) {
      double rate = 0.0;
      for (ReservoirLayer layer : layers) {
        rate += Math.max(0.0, layer.productivityIndex * (Math.pow(layer.reservoirPressure, 2.0) - Math.pow(pwf, 2.0)));
      }
      return rate * 1.0e6;
    }
    if (inflowModel == InflowPerformanceModel.LIQUID_INFLOW) {
      if (!hasProducedMassPerStockTankVolume()) {
        throw new IllegalStateException("Well '" + getName()
            + "' has a liquid inflow model. Use setProducedMassPerStockTankVolume to give the rate of the well stream");
      }
      inflowPerformance.setReservoirPressure(reservoirPressure);
      double massRate = Math.max(0.0, inflowPerformance.rate(pwf)) * producedMassPerStockTankVolumeKgPerSm3 / 86400.0;
      return RateUnit.convert(massRate, "kg/sec", "Sm3/day", getInletStream().getThermoSystem().getMolarMass(), 0.0,
          0.0);
    }
    if (inflowModel == InflowPerformanceModel.PRODUCTION_INDEX && !(wellProductionIndex > 0.0)) {
      throw new IllegalStateException("Well '" + getName()
          + "' has no inflow model. Use setWellProductionIndex, setVogelParameters or one of the other models");
    }
    return Math.max(0.0, calculateStreamInflow(pwf, reservoirPressure)) * 1.0e6;
  }

  /**
   * Get the bottom-hole pressure where the inflow stops: the reservoir pressure, or the highest one when the well has
   * several layers.
   *
   * @return pressure in bara
   */
  double getShutInBottomHolePressure() {
    if (!isMultiLayer) {
      return getInletStream().getPressure("bara");
    }
    double highest = 0.0;
    for (ReservoirLayer layer : layers) {
      highest = Math.max(highest, layer.reservoirPressure);
    }
    return highest;
  }

  /**
   * Run multi-layer commingled production or injection calculation.
   *
   * <p>
   * For commingled wells, the flow from each layer is calculated based on the common bottom-hole pressure. In
   * production and legacy injection, rates use squared-pressure differences. Explicit liquid injection uses linear
   * pressure difference and kg/s. Fluid phase alone never changes the coefficient basis.
   * </p>
   *
   * @param id calculation UUID
   */
  private void runMultiLayer(UUID id) {
    if (liquidMassInjection) {
      runLiquidMassInjection(id);
      return;
    }
    if (layers.isEmpty()) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow", "runMultiLayer", "layers",
          "- No layers defined for multi-layer well"));
    }

    if (getInletStream() == null || outStream == null) {
      throw new IllegalStateException(
          "Well '" + getName() + "' has layers but no inlet stream. Call setInletStream before run");
    }

    double pwf = getSpecifiedBottomHolePressureBara(); // Common bottom-hole pressure
    if (!Double.isFinite(pwf) || pwf <= 0.0) {
      throw new IllegalArgumentException(
          "Well '" + getName() + "' needs a positive bottom-hole pressure, not " + pressureOut + " " + pressureUnit);
    }

    if (flowMode == FlowMode.INJECTION) {
      runMultiLayerInjection(pwf, id);
    } else {
      runMultiLayerProduction(pwf, id);
    }
  }

  /**
   * Evaluate explicitly configured liquid mass injectivity on the existing well and stream objects.
   *
   * @param id calculation identifier
   * @throws IllegalStateException if the well mode or fluid is outside the declared single-liquid scope
   * @throws IllegalArgumentException if a boundary, mass coefficient or calculated rate is invalid
   */
  private void runLiquidMassInjection(UUID id) {
    for (ReservoirLayer layer : layers) {
      layer.calculatedRate = Double.NaN;
      layer.radialDarcyWaterInjectivityResult = null;
    }
    if (flowMode != FlowMode.INJECTION || layers.isEmpty() || getInletStream() == null) {
      throw new IllegalStateException("Liquid mass injection requires injection mode, zones and an inlet stream");
    }
    double pwf = getSpecifiedBottomHolePressureBara();
    if (!Double.isFinite(pwf) || pwf <= 0.0) {
      throw new IllegalArgumentException("Liquid injection BHP must be positive and finite");
    }
    SystemInterface fluid = getInletStream().getThermoSystem().clone();
    fluid.setPressure(pwf, "bara");
    // Use a finite reference amount for the phase check, including shut-in. Never flash a zero inventory.
    fluid.setTotalFlowRate(1.0, "kg/sec");
    new ThermodynamicOperations(fluid).TPflash();
    PhaseType phase = fluid.getPhase(0).getType();
    if (fluid.getNumberOfPhases() != 1
        || (phase != PhaseType.AQUEOUS && phase != PhaseType.OIL && phase != PhaseType.LIQUID)) {
      throw new IllegalStateException("Liquid injectivity requires a single liquid phase at BHP");
    }
    boolean usesRadialDarcyWater = false;
    for (ReservoirLayer layer : layers) {
      usesRadialDarcyWater |= layer.radialDarcyWaterInjectivity != null;
    }
    if (usesRadialDarcyWater && (fluid.getNumberOfComponents() != 1 || !fluid.hasComponent("water"))) {
      throw new IllegalStateException("IAPWS radial-Darcy injectivity requires an ordinary pure-water inlet");
    }
    double[] rates = new double[layers.size()];
    RadialDarcyWaterInjectivity.Result[] radialEvidence = new RadialDarcyWaterInjectivity.Result[layers.size()];
    double total = 0.0;
    for (int i = 0; i < layers.size(); i++) {
      ReservoirLayer layer = layers.get(i);
      validateLiquidInjectionLayer(layer);
      if (layer.radialDarcyWaterInjectivity == null) {
        rates[i] = layer.productivityIndex * Math.max(pwf - layer.reservoirPressure, 0.0);
      } else {
        RadialDarcyWaterInjectivity.Result evidence = layer.radialDarcyWaterInjectivity
            .evaluate(layer.reservoirPressure, pwf);
        rates[i] = evidence.getStandardVolumeRateSm3PerDay() * evidence.getStandardDensityKgPerSm3() / 86400.0;
        radialEvidence[i] = evidence;
      }
      total += rates[i];
    }
    if (!Double.isFinite(total)) {
      throw new IllegalArgumentException("Liquid injection mass rate overflow");
    }
    thermoSystem = fluid;
    outStream.setThermoSystem(fluid);
    outStream.setFlowRate(total, "kg/sec");
    outStream.run(id);
    for (int i = 0; i < layers.size(); i++) {
      layers.get(i).calculatedRate = rates[i];
      layers.get(i).radialDarcyWaterInjectivityResult = radialEvidence[i];
    }
    setCalculationIdentifier(id);
  }

  /**
   * Run multi-layer production calculation.
   *
   * @param pwf common bottom-hole pressure (bara)
   * @param id calculation UUID
   */
  private void runMultiLayerProduction(double pwf, UUID id) {
    double totalFlow = 0.0;
    for (ReservoirLayer layer : layers) {
      totalFlow += calculateLayerRate(layer, layer.reservoirPressure, pwf);
    }
    publishLayeredOutlet(mixProducingLayers(pwf), pwf, totalFlow, id);
  }

  /**
   * Run multi-layer injection allocation calculation.
   *
   * <p>
   * For injection, fluid enters the wellbore from the surface and distributes across open zones based on each zone's
   * injectivity and pressure differential. This legacy path uses q_i = II_i * (Pwf² - Pres_i²) in MSm3/day for every
   * fluid. Explicit liquid mass injection is handled separately without changing this compatibility path. The outlet
   * has the composition and temperature of the injected fluid, which is the inlet stream. The zone streams describe
   * what is already in the reservoir.
   * </p>
   *
   * @param pwf common bottom-hole pressure (bara)
   * @param id calculation UUID
   */
  private void runMultiLayerInjection(double pwf, UUID id) {
    double totalFlow = 0.0;
    for (ReservoirLayer layer : layers) {
      // Injection: flow from wellbore into reservoir (Pwf > Pres)
      totalFlow += calculateLayerRate(layer, pwf, layer.reservoirPressure);
    }
    publishLayeredOutlet(getInletStream().getThermoSystem().clone(), pwf, totalFlow, id);
  }

  /**
   * Calculate and store the rate of one layer from its squared-pressure index. The fluid flows from the upstream to the
   * downstream pressure. A layer with the opposite pressure difference is closed, because crossflow is not modelled.
   *
   * @param layer layer to update
   * @param upstreamPressure pressure where the fluid comes from (bara)
   * @param downstreamPressure pressure where the fluid goes to (bara)
   * @return rate in MSm3/day, zero or greater
   * @throws IllegalArgumentException if the index or the layer pressure gives no finite rate
   */
  private double calculateLayerRate(ReservoirLayer layer, double upstreamPressure, double downstreamPressure) {
    double rate = layer.productivityIndex * (Math.pow(upstreamPressure, 2.0) - Math.pow(downstreamPressure, 2.0));
    if (!Double.isFinite(rate)) {
      throw new IllegalArgumentException(
          "Layer '" + layer.name + "' of well '" + getName() + "' needs a finite index and reservoir pressure, not "
              + layer.productivityIndex + " MSm3/day/bar2 and " + layer.reservoirPressure + " bara");
    }
    layer.calculatedRate = Math.max(0.0, rate);
    return layer.calculatedRate;
  }

  /**
   * Mix the fluids of the flowing layers at the bottom-hole pressure, in proportion to their calculated rates.
   *
   * <p>
   * Each fluid is brought to the bottom-hole pressure at its reservoir temperature, as in a single-layer well. The
   * mixer then adds the component amounts and finds the temperature where the mixture has the sum of the enthalpies.
   * Closed layers are left out, so their composition does not reach the wellbore. With one flowing layer there is
   * nothing to mix and no extra flash is done.
   * </p>
   *
   * @param pwf common bottom-hole pressure (bara)
   * @return new fluid with the composition and temperature of the well stream
   */
  private SystemInterface mixProducingLayers(double pwf) {
    List<ReservoirLayer> flowingLayers = new ArrayList<>();
    for (ReservoirLayer layer : layers) {
      if (layer.calculatedRate > 0.0) {
        flowingLayers.add(layer);
      }
    }
    if (flowingLayers.size() < 2) {
      // A shut-in well has no mixture. Its outlet keeps the first layer fluid at zero flow.
      ReservoirLayer source = flowingLayers.isEmpty() ? layers.get(0) : flowingLayers.get(0);
      return source.stream.getThermoSystem().clone();
    }
    Mixer mixer = new Mixer(getName() + " layer mixer");
    for (ReservoirLayer layer : flowingLayers) {
      Stream layerFlow = new Stream(layer.name, layer.stream.getThermoSystem().clone());
      layerFlow.setPressure(pwf, "bara");
      layerFlow.setFlowRate(layer.calculatedRate, "MSm3/day");
      layerFlow.run();
      mixer.addStream(layerFlow);
    }
    mixer.run();
    return mixer.getOutletStream().getThermoSystem();
  }

  /**
   * Put the calculated well stream in the outlet and flash it.
   *
   * @param fluid fluid with the composition and temperature of the well stream; it is owned by the outlet afterwards
   * @param pwf common bottom-hole pressure (bara)
   * @param totalFlow sum of the layer rates (MSm3/day)
   * @param id calculation UUID
   */
  private void publishLayeredOutlet(SystemInterface fluid, double pwf, double totalFlow, UUID id) {
    fluid.setPressure(pwf, "bara");
    thermoSystem = fluid;
    outStream.setThermoSystem(thermoSystem);
    outStream.setFlowRate(totalFlow, "MSm3/day");
    outStream.run(id);
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (liquidMassInjection && !getCalculateSteadyState()) {
      throw new UnsupportedOperationException("Liquid mass injectivity supports steady/quasi-steady evaluation only");
    }
    if (getCalculateSteadyState() || isMultiLayer || inflowModel != InflowPerformanceModel.PRODUCTION_INDEX
        || useWellProductionIndex && !calcpressure || thermoSystem == null) {
      // Re-evaluate the configured algebraic inflow relationship and rate/pressure specification.
      run(id);
    } else {
      // Preserve the calibrated PI boundary: downstream equipment may supply the flowing pressure.
      double flow = wellProductionIndex
          * (Math.pow(getInletStream().getPressure("bara"), 2.0) - Math.pow(thermoSystem.getPressure("bara"), 2.0));
      outStream.setFlowRate(Math.max(0.0, flow), "MSm3/day");
      outStream.run(id);
    }
    if (dt > 0.0 && (id == null || !id.equals(lastTransientInterval))) {
      increaseTime(dt);
      lastTransientInterval = id;
    }
    setCalculationIdentifier(id);
  }

  /**
   * Getter for the field <code>wellProductionIndex</code>.
   *
   * @return a double
   */
  public double getWellProductionIndex() {
    return wellProductionIndex;
  }

  // ================================================================
  // Subsurface capacity constraints (drawdown / minimum BHP)
  // ================================================================

  /**
   * Returns the live reservoir drawdown across the well inflow.
   *
   * <p>
   * Drawdown is defined as the difference between the reservoir pressure at the inlet (Pr) and the flowing bottom-hole
   * pressure at the outlet (Pwf): {@code drawdown = Pr - Pwf}. Excessive drawdown can cause sand production, water/gas
   * coning and near-wellbore damage, so it is a fundamental subsurface deliverability limit.
   * </p>
   *
   * @return the current drawdown in bar, or 0.0 if the streams are not yet available
   */
  public double getDrawdown() {
    try {
      double pr = getInletStream().getPressure("bara");
      double pwf = getOutletStream().getPressure("bara");
      double dd = pr - pwf;
      return dd > 0.0 ? dd : 0.0;
    } catch (RuntimeException ex) {
      return 0.0;
    }
  }

  /**
   * Returns the live flowing bottom-hole pressure (Pwf) at the well outlet.
   *
   * @return the current bottom-hole pressure in bara, or a large value if not yet available
   */
  public double getBottomHolePressure() {
    try {
      return getOutletStream().getPressure("bara");
    } catch (RuntimeException ex) {
      return Double.MAX_VALUE;
    }
  }

  /**
   * Sets the maximum allowable reservoir drawdown (Pr - Pwf) for this well.
   *
   * <p>
   * When the subsurface constraints are enabled (see {@link #useWellConstraints()}), the {@code "well drawdown"}
   * capacity constraint reports a utilization of {@code drawdown / maxDrawdown} so the well participates in
   * {@code findBottleneck()} and utilization analysis.
   * </p>
   *
   * @param maxDrawdown the maximum allowable drawdown
   * @param unit the pressure unit ("bara", "bar" or "psia")
   */
  public void setMaxDrawdown(double maxDrawdown, String unit) {
    if ("psia".equalsIgnoreCase(unit) || "psi".equalsIgnoreCase(unit)) {
      this.maxDrawdownBar = maxDrawdown * 0.0689476;
    } else {
      this.maxDrawdownBar = maxDrawdown;
    }
    refreshWellCapacityConstraints();
  }

  /**
   * Gets the maximum allowable reservoir drawdown (Pr - Pwf).
   *
   * @return the maximum drawdown in bar
   */
  public double getMaxDrawdown() {
    return maxDrawdownBar;
  }

  /**
   * Sets the minimum allowable flowing bottom-hole pressure (Pwf) for this well.
   *
   * <p>
   * A minimum BHP is commonly imposed to avoid liquid loading, to stay above the reservoir bubble point, or to respect
   * artificial-lift envelopes. When enabled, the {@code "min BHP"} constraint reports a utilization of
   * {@code minBHP / Pwf} (a minimum-type constraint) so approaching the lower limit drives utilization toward 100%.
   * </p>
   *
   * @param minPressure the minimum bottom-hole pressure (use 0 to disable)
   * @param unit the pressure unit ("bara", "bar" or "psia")
   */
  public void setMinBottomHolePressure(double minPressure, String unit) {
    if ("psia".equalsIgnoreCase(unit) || "psi".equalsIgnoreCase(unit)) {
      this.minBottomHolePressureBara = minPressure * 0.0689476;
    } else {
      this.minBottomHolePressureBara = minPressure;
    }
    refreshWellCapacityConstraints();
  }

  /**
   * Gets the minimum allowable flowing bottom-hole pressure (Pwf).
   *
   * @return the minimum bottom-hole pressure in bara
   */
  public double getMinBottomHolePressure() {
    return minBottomHolePressureBara;
  }

  /**
   * Enables the applicable subsurface capacity constraints for this well.
   *
   * <p>
   * The constraints are disabled by default so existing behaviour is unchanged. Production wells publish drawdown and
   * minimum-BHP constraints. Injection wells publish one maximum-BHP constraint for every zone with a configured
   * fracture pressure. Configure source, confidence, validity and any conservative operating override on the returned
   * {@link #getCapacityConstraints()} entry after enabling the constraints. This makes the same live well physics a
   * first-class participant in {@code findBottleneck()} and capacity-utilization analysis.
   * </p>
   *
   * @return this well for method chaining
   */
  public WellFlow useWellConstraints() {
    this.wellConstraintsEnabled = true;
    refreshWellCapacityConstraints();
    return this;
  }

  /**
   * Indicates whether the subsurface capacity constraints are enabled for this well.
   *
   * @return true if the applicable production or injection constraints participate in capacity analysis
   */
  public boolean isWellConstraintsEnabled() {
    return wellConstraintsEnabled;
  }

  /** {@inheritDoc} */
  @Override
  protected void initializeDefaultConstraints() {
    addWellCapacityConstraints();
  }

  /**
   * (Re)builds and registers the subsurface capacity constraints with the current limits and enabled state. Re-adding a
   * constraint with the same name overwrites the previous definition, so this method is idempotent and safe to call
   * from setters.
   */
  private void refreshWellCapacityConstraints() {
    // getCapacityConstraints() lazily triggers initializeDefaultConstraints(); calling the helper
    // directly here keeps the constraint design values and enabled flags in sync with the setters.
    addWellCapacityConstraints();
  }

  /**
   * Adds production drawdown/minimum-BHP and injection fracture-BHP constraints using live suppliers.
   */
  private void addWellCapacityConstraints() {
    // Reservoir drawdown constraint (Pr - Pwf). Maximum-type: utilization = drawdown / maxDrawdown.
    addCapacityConstraint(new CapacityConstraint("well drawdown", "bar", ConstraintType.SOFT)
        .setDesignValue(maxDrawdownBar).setWarningThreshold(0.9).setDataSource("equipment")
        .setDescription("Reservoir drawdown Pr - Pwf (sand/coning deliverability limit)")
        .setEnabled(wellConstraintsEnabled && flowMode == FlowMode.PRODUCTION)
        .setValueSupplier(new java.util.function.DoubleSupplier() {
          @Override
          public double getAsDouble() {
            return getDrawdown();
          }
        }));

    // Minimum bottom-hole pressure constraint. Minimum-type: utilization = minBHP / Pwf.
    addCapacityConstraint(new CapacityConstraint("min BHP", "bara", ConstraintType.SOFT)
        .setMinValue(minBottomHolePressureBara).setWarningThreshold(1.1).setDataSource("equipment")
        .setDescription("Minimum flowing bottom-hole pressure (liquid loading / bubble point limit)")
        .setEnabled(wellConstraintsEnabled && flowMode == FlowMode.PRODUCTION && minBottomHolePressureBara > 0.0)
        .setValueSupplier(new java.util.function.DoubleSupplier() {
          @Override
          public double getAsDouble() {
            return getBottomHolePressure();
          }
        }));

    for (final ReservoirLayer layer : layers) {
      if (!(layer.fracturePressure > 0.0)) {
        continue;
      }
      addCapacityConstraint(new CapacityConstraint("fracture BHP/" + layer.name, "bara", ConstraintType.HARD)
          .setDesignValue(layer.fracturePressure).setMaxValue(layer.fracturePressure).setWarningThreshold(0.9)
          .setDataSource("equipment").setDescription("Maximum injection BHP before the configured zone fracture limit")
          .setEnabled(wellConstraintsEnabled && flowMode == FlowMode.INJECTION)
          .setValueSupplier(new java.util.function.DoubleSupplier() {
            @Override
            public double getAsDouble() {
              return getBottomHolePressure();
            }
          }));
    }
  }

  /**
   * Setter for the field <code>wellProductionIndex</code>.
   *
   * @param wellProductionIndex gas-equivalent MSm3/day per bar squared, using absolute pressures
   */
  public void setWellProductionIndex(double wellProductionIndex) {
    useWellProductionIndex = true;
    this.wellProductionIndex = wellProductionIndex;
  }

  /**
   * Specify the well outlet pressure in bara. This is the same as {@link #setOutletPressure(double, String)} with
   * "bara". An existing outlet stream also gets the pressure at once.
   *
   * @param pressure outlet pressure in bara
   */
  @Override
  public void setOutletPressure(double pressure) {
    setOutletPressure(pressure, "bara");
    if (outStream != null) {
      outStream.setPressure(pressure, "bara");
    }
  }

  /**
   * Specify the well outlet pressure to be used when solving for flow from backpressure (i.e.
   * {@link #solveFlowFromOutletPressure(boolean)} set to true).
   *
   * @param pressure outlet pressure
   * @param unit pressure unit
   */
  @Override
  public void setOutletPressure(double pressure, String unit) {
    this.pressureOut = pressure;
    this.pressureUnit = unit;
  }

  /**
   * Select pressure-driven production and set the flowing bottom-hole pressure together. Call run after setting the
   * pressure. Use setInflowPerformance and setProducedMassPerStockTankVolume for an oil rate on a stock-tank basis.
   *
   * @param pressure absolute flowing pressure
   * @param unit pressure unit
   */
  public void setFlowingBottomHolePressure(double pressure, String unit) {
    setOutletPressure(pressure, unit);
    solveFlowFromOutletPressure(true);
  }

  /**
   * Enable solving for flow rate from a specified outlet pressure instead of solving for outlet pressure from a
   * specified flow rate.
   *
   * @param solve true to compute flow from the set outlet pressure
   */
  public void solveFlowFromOutletPressure(boolean solve) {
    this.calcpressure = !solve;
  }

  /**
   * Check if the well is set to compute outlet pressure from inlet flowrate.
   *
   * @return true if the well is set to compute outlet pressure from the inlet stream flowrate.
   */
  public boolean isCalculatingOutletPressure() {
    return calcpressure;
  }

  /**
   * Use Vogel inflow performance relationship.
   *
   * @param qTest test rate in legacy gas-equivalent MSm3/day. For stock-tank liquid use setInflowPerformance.
   * @param pwfTest bottom-hole pressure at test conditions in bara
   * @param reservoirPressure reservoir pressure in bara
   */
  public void setVogelParameters(double qTest, double pwfTest, double reservoirPressure) {
    this.inflowModel = InflowPerformanceModel.VOGEL;
    this.useWellProductionIndex = false;
    this.vogelRefPres = reservoirPressure;
    this.vogelQmax = qTest
        / (1.0 - 0.2 * (pwfTest / reservoirPressure) - 0.8 * Math.pow(pwfTest / reservoirPressure, 2.0));
  }

  /**
   * Use Fetkovich inflow performance relationship.
   *
   * @param c Fetkovich constant C
   * @param n Fetkovich exponent n
   * @param reservoirPressure reservoir pressure in bara
   */
  public void setFetkovichParameters(double c, double n, double reservoirPressure) {
    this.inflowModel = InflowPerformanceModel.FETKOVICH;
    this.useWellProductionIndex = false;
    this.fetkovichC = c;
    this.fetkovichN = n;
    this.vogelRefPres = reservoirPressure;
  }

  /**
   * Use backpressure equation for gas wells: p<sub>res</sub><sup>2</sup> - p<sub>wf</sub><sup>2</sup> = a·q + b·q².
   * Parameter {@code b} captures non-Darcy (turbulence) effects.
   *
   * @param a deliverability coefficient a
   * @param b deliverability coefficient b (non-Darcy component)
   * @param reservoirPressure reservoir pressure in bara (stored for reference)
   */
  public void setBackpressureParameters(double a, double b, double reservoirPressure) {
    this.inflowModel = InflowPerformanceModel.BACKPRESSURE;
    this.useWellProductionIndex = false;
    this.backpressureA = a;
    this.backpressureB = b;
    this.vogelRefPres = reservoirPressure;
  }

  /**
   * Set a liquid inflow performance relationship and switch the well to {@link InflowPerformanceModel#LIQUID_INFLOW}.
   *
   * <p>
   * The other inflow models on this class all work in squared pressures and MSm3/day, which suits a gas well and
   * misrepresents an oil well. This one takes the rate as a stock-tank liquid volume in Sm3/day and the drawdown in
   * bar. Supply the rate with {@link #setLiquidRate(double)}; the well then solves for the bottom-hole flowing
   * pressure. In that pressure-from-rate mode the stream flow is not modified, because the inflow relationship
   * determines pressure rather than composition. In reverse pressure-to-rate mode, configure
   * {@link #setProducedMassPerStockTankVolume(double)} when a downstream mass-flow consumer such as
   * {@code FieldWellNetworkCoupler} must receive the calculated liquid rate. The conversion is explicit because a
   * stock-tank oil volume alone does not determine the mass of the complete produced wellstream; the factor must come
   * from the applicable separator/PVT/recombination basis.
   * </p>
   *
   * @param inflowPerformance the liquid inflow relationship, must not be null
   * @throws RuntimeException if the inflow relationship is null
   */
  public void setInflowPerformance(InflowPerformance inflowPerformance) {
    if (inflowPerformance == null) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow", "setInflowPerformance",
          "inflowPerformance", "- must not be null"));
    }
    this.inflowPerformance = inflowPerformance;
    this.inflowModel = InflowPerformanceModel.LIQUID_INFLOW;
    this.useWellProductionIndex = false;
  }

  /**
   * Get the liquid inflow performance relationship.
   *
   * @return the inflow relationship, or null when no liquid model has been set
   */
  public InflowPerformance getInflowPerformance() {
    return inflowPerformance;
  }

  /**
   * Check whether the active single-layer well calculation uses stock-tank liquid inflow.
   *
   * @return true when the selected calculation uses the liquid inflow relationship
   */
  public boolean usesLiquidInflowPerformance() {
    return !isMultiLayer && inflowModel == InflowPerformanceModel.LIQUID_INFLOW;
  }

  /**
   * Set the stock-tank liquid rate used by the liquid inflow model.
   *
   * @param liquidRateSm3PerDay stock-tank liquid rate in Sm3/day, zero or greater
   */
  public void setLiquidRate(double liquidRateSm3PerDay) {
    this.liquidRateSm3PerDay = liquidRateSm3PerDay;
  }

  /**
   * Get the stock-tank liquid rate of the liquid inflow model.
   *
   * <p>
   * When the well was run in the reverse direction, with {@link #solveFlowFromOutletPressure(boolean)}, this is the
   * rate the inflow relationship delivered at the specified bottom-hole pressure.
   * </p>
   *
   * @return stock-tank liquid rate in Sm3/day
   */
  public double getLiquidRate() {
    return liquidRateSm3PerDay;
  }

  /**
   * Set the complete produced-stream mass represented by one stock-tank liquid volume.
   *
   * <p>
   * This factor maps the stock-tank rate returned by {@link InflowPerformance} to the mass-rate boundary required by a
   * hydraulic network. It may include the mass of associated gas and water when that is how the supplied PVT/separator
   * basis was defined. NeqSim deliberately does not infer the factor from the reservoir stream because doing so would
   * silently invent a stock-tank separation path.
   * </p>
   *
   * @param massPerStockTankVolumeKgPerSm3 produced-stream mass per stock-tank liquid volume in kg/Sm3
   * @throws IllegalArgumentException when the factor is not positive and finite
   */
  public void setProducedMassPerStockTankVolume(double massPerStockTankVolumeKgPerSm3) {
    if (!Double.isFinite(massPerStockTankVolumeKgPerSm3) || massPerStockTankVolumeKgPerSm3 <= 0.0) {
      throw new IllegalArgumentException("Produced mass per stock-tank volume must be positive and finite");
    }
    this.producedMassPerStockTankVolumeKgPerSm3 = massPerStockTankVolumeKgPerSm3;
  }

  /**
   * Get the explicit stock-tank-liquid to produced-stream mass conversion.
   *
   * @return produced-stream mass in kg/Sm3, or NaN when not configured
   */
  public double getProducedMassPerStockTankVolume() {
    return producedMassPerStockTankVolumeKgPerSm3;
  }

  /**
   * Check whether the liquid inflow rate has an explicit mass-flow basis.
   *
   * @return true when a positive finite conversion has been configured
   */
  public boolean hasProducedMassPerStockTankVolume() {
    return Double.isFinite(producedMassPerStockTankVolumeKgPerSm3) && producedMassPerStockTankVolumeKgPerSm3 > 0.0;
  }

  /**
   * Provide tabulated inflow data (flow rate vs. bottom-hole pressure). Arrays are sorted by pressure internally to
   * allow monotonic interpolation.
   *
   * @param bottomHolePressures bottom-hole flowing pressures in bara
   * @param flowRates flow rates corresponding to each pressure point (same unit as stream)
   */
  public void setTableInflow(double[] bottomHolePressures, double[] flowRates) {
    if (bottomHolePressures == null || flowRates == null || bottomHolePressures.length != flowRates.length
        || bottomHolePressures.length < 2) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow", "setTableInflow", "table",
          "- Provide matching pressure/flow arrays with at least two entries"));
    }

    this.inflowModel = InflowPerformanceModel.TABLE;
    this.useWellProductionIndex = false;

    // copy and sort by pressure to support interpolation in either direction
    inflowTablePwf = java.util.Arrays.copyOf(bottomHolePressures, bottomHolePressures.length);
    inflowTableRate = java.util.Arrays.copyOf(flowRates, flowRates.length);
    sortTableByPressure();
  }

  /**
   * Estimate the gas pressure-squared production index from steady radial Darcy flow using the inlet temperature and
   * gas compressibility factor. The inlet must be a single gas phase; its state is flashed on a private copy. Use the
   * overload with explicit temperature and Z when representative gas properties are known independently.
   *
   * @param permeability reservoir permeability in mD
   * @param thickness net reservoir thickness in m
   * @param viscosity representative gas viscosity in cP
   * @param reservoirRadius drainage radius in m
   * @param wellRadius wellbore radius in m
   * @param skinFactor dimensionless skin factor
   * @throws IllegalArgumentException if the inlet is missing, is not single-phase gas or inputs are invalid
   */
  public void setDarcyLawParameters(double permeability, double thickness, double viscosity, double reservoirRadius,
      double wellRadius, double skinFactor) {
    if (getInletStream() == null || getInletStream().getThermoSystem() == null) {
      throw new IllegalArgumentException("Set the gas inlet stream first or supply temperature and Z explicitly");
    }
    SystemInterface fluid = getInletStream().getThermoSystem().clone();
    new ThermodynamicOperations(fluid).TPflash();
    if (fluid.getNumberOfPhases() != 1 || fluid.getPhase(0).getType() != PhaseType.GAS) {
      throw new IllegalArgumentException(
          "Radial gas Darcy index requires a single gas phase or explicit gas properties");
    }
    setDarcyLawParameters(permeability, thickness, viscosity, reservoirRadius, wellRadius, skinFactor,
        fluid.getTemperature("K"), fluid.getPhase(0).getZ());
  }

  /**
   * Estimate the constant gas production index J in MSm3/day/bar squared from steady radial Darcy flow, assuming
   * constant viscosity and Z over the drawdown. Integration of Darcy's law with ideal standard-volume conversion gives
   * q = pi*k*h*Tsc*(Pr^2-Pwf^2)/(mu*Z*T*Psc*(ln(re/rw)+skin)). This is a local pressure-squared approximation, not a
   * real-gas pseudopressure or non-Darcy model.
   *
   * @param permeability reservoir permeability in mD
   * @param thickness net reservoir thickness in m
   * @param viscosity representative gas viscosity in cP
   * @param reservoirRadius drainage radius in m
   * @param wellRadius wellbore radius in m
   * @param skinFactor dimensionless skin factor
   * @param temperature representative reservoir gas temperature in K
   * @param z representative dimensionless gas compressibility factor
   * @throws IllegalArgumentException if any input or the effective radial resistance is invalid
   */
  public void setDarcyLawParameters(double permeability, double thickness, double viscosity, double reservoirRadius,
      double wellRadius, double skinFactor, double temperature, double z) {
    if (!Double.isFinite(permeability) || permeability <= 0.0 || !Double.isFinite(thickness) || thickness <= 0.0
        || !Double.isFinite(viscosity) || viscosity <= 0.0 || !Double.isFinite(wellRadius) || wellRadius <= 0.0
        || !Double.isFinite(reservoirRadius) || reservoirRadius <= wellRadius || !Double.isFinite(skinFactor)
        || !Double.isFinite(temperature) || temperature <= 0.0 || !Double.isFinite(z) || z <= 0.0) {
      throw new IllegalArgumentException("Radial gas Darcy parameters must be finite, positive and re > rw");
    }
    double resistance = Math.log(reservoirRadius / wellRadius) + skinFactor;
    if (!Double.isFinite(resistance) || resistance <= 0.0) {
      throw new IllegalArgumentException("Radial gas Darcy resistance ln(re/rw) + skin must be positive");
    }
    // Convert mD to m2, cP to Pa s, bar squared to Pa squared and m3/s to MSm3/day.
    // Standard rate uses the same ideal reference as RateUnit (288.15 K, 101325 Pa).
    double conversion = Math.PI * 9.869233e-16 * 1.0e10 * 86400.0 / (1.0e-3 * 1.0e6)
        * neqsim.thermo.ThermodynamicConstantsInterface.standardStateTemperature
        / neqsim.thermo.ThermodynamicConstantsInterface.atm;
    double index = conversion * permeability * thickness / (viscosity * z * temperature * resistance);
    if (!Double.isFinite(index) || index <= 0.0) {
      throw new IllegalArgumentException("Radial gas Darcy production index is not finite and positive");
    }
    inflowModel = InflowPerformanceModel.PRODUCTION_INDEX;
    setWellProductionIndex(index);
  }

  private double computeBackpressureFlow(double drawdown) {
    if (backpressureA == 0.0 && backpressureB == 0.0) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow", "run:calcFlow", "flow",
          "- Backpressure parameters a and b must be specified"));
    }
    if (backpressureB == 0.0) {
      return drawdown / backpressureA;
    }
    double discriminant = Math.pow(backpressureA, 2.0) + 4.0 * backpressureB * drawdown;
    if (discriminant < 0) {
      logger.error("pressure lower that 0");
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("WellFlow", "run:calcFlow", "flow",
          "- Drawdown is insufficient for backpressure calculation"));
    }
    return (-backpressureA + Math.sqrt(discriminant)) / (2.0 * backpressureB);
  }

  private double interpolateFlowForPressure(double pwf) {
    if (pwf <= inflowTablePwf[0]) {
      return inflowTableRate[0];
    }
    int lastIndex = inflowTablePwf.length - 1;
    if (pwf >= inflowTablePwf[lastIndex]) {
      return inflowTableRate[lastIndex];
    }
    for (int i = 0; i < lastIndex; i++) {
      double lowP = inflowTablePwf[i];
      double highP = inflowTablePwf[i + 1];
      if (pwf >= lowP && pwf <= highP) {
        double fraction = (pwf - lowP) / (highP - lowP);
        return inflowTableRate[i] + fraction * (inflowTableRate[i + 1] - inflowTableRate[i]);
      }
    }
    return inflowTableRate[lastIndex];
  }

  private double interpolatePressureForFlow(double flow) {
    if (flow <= inflowTableRate[0]) {
      return inflowTablePwf[0];
    }
    int lastIndex = inflowTableRate.length - 1;
    if (flow >= inflowTableRate[lastIndex]) {
      return inflowTablePwf[lastIndex];
    }
    for (int i = 0; i < lastIndex; i++) {
      double lowQ = inflowTableRate[i];
      double highQ = inflowTableRate[i + 1];
      if (flow >= lowQ && flow <= highQ) {
        double fraction = (flow - lowQ) / (highQ - lowQ);
        return inflowTablePwf[i] + fraction * (inflowTablePwf[i + 1] - inflowTablePwf[i]);
      }
    }
    return inflowTablePwf[lastIndex];
  }

  private void sortTableByPressure() {
    for (int i = 0; i < inflowTablePwf.length - 1; i++) {
      for (int j = 0; j < inflowTablePwf.length - i - 1; j++) {
        if (inflowTablePwf[j] > inflowTablePwf[j + 1]) {
          double tempP = inflowTablePwf[j];
          inflowTablePwf[j] = inflowTablePwf[j + 1];
          inflowTablePwf[j + 1] = tempP;

          double tempQ = inflowTableRate[j];
          inflowTableRate[j] = inflowTableRate[j + 1];
          inflowTableRate[j + 1] = tempQ;
        }
      }
    }
  }

  /**
   * Load IPR curve from a CSV file.
   *
   * <p>
   * The CSV file should have two columns: bottom-hole pressure (bara) and flow rate. The first row can be a header
   * (will be skipped if non-numeric). Columns can be separated by comma, semicolon, or tab.
   * </p>
   *
   * <p>
   * Example CSV format:
   * </p>
   *
   * <pre>
   * Pwf(bara),Rate(MSm3/day)
   * 50,5.2
   * 80,4.1
   * 100,3.2
   * 120,2.4
   * 150,1.5
   * 180,0.8
   * 200,0.2
   * </pre>
   *
   * @param filePath path to the CSV file
   * @throws IOException if file cannot be read
   */
  public void loadIPRFromFile(String filePath) throws IOException {
    loadIPRFromFile(java.nio.file.Paths.get(filePath));
  }

  /**
   * Load IPR curve from a CSV file.
   *
   * @param filePath path to the CSV file
   * @throws IOException if file cannot be read
   * @see #loadIPRFromFile(String)
   */
  public void loadIPRFromFile(Path filePath) throws IOException {
    List<Double> pressures = new ArrayList<>();
    List<Double> rates = new ArrayList<>();

    try (BufferedReader reader = Files.newBufferedReader(filePath)) {
      String line;
      boolean firstLine = true;

      while ((line = reader.readLine()) != null) {
        line = line.trim();
        if (line.isEmpty() || line.startsWith("#")) {
          continue; // Skip empty lines and comments
        }

        // Split by comma, semicolon, or tab
        String[] parts = line.split("[,;\t]+");
        if (parts.length < 2) {
          continue;
        }

        try {
          double pressure = Double.parseDouble(parts[0].trim());
          double rate = Double.parseDouble(parts[1].trim());
          pressures.add(pressure);
          rates.add(rate);
        } catch (NumberFormatException e) {
          if (firstLine) {
            // Skip header row
            firstLine = false;
            continue;
          }
          logger.warn("Skipping invalid line in IPR file: {}", line);
        }
        firstLine = false;
      }
    }

    if (pressures.size() < 2) {
      throw new IOException("IPR file must contain at least 2 valid data points: " + filePath);
    }

    double[] pwfArray = pressures.stream().mapToDouble(Double::doubleValue).toArray();
    double[] rateArray = rates.stream().mapToDouble(Double::doubleValue).toArray();
    setTableInflow(pwfArray, rateArray);

    logger.info("Loaded IPR curve with {} points from {}", pressures.size(), filePath);
  }

  /**
   * Get the current IPR table pressures.
   *
   * @return array of bottom-hole pressures (bara), or empty array if not using table IPR
   */
  public double[] getIPRTablePressures() {
    return java.util.Arrays.copyOf(inflowTablePwf, inflowTablePwf.length);
  }

  /**
   * Get the current IPR table flow rates.
   *
   * @return array of flow rates, or empty array if not using table IPR
   */
  public double[] getIPRTableRates() {
    return java.util.Arrays.copyOf(inflowTableRate, inflowTableRate.length);
  }
}
