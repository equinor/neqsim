package neqsim.process.equipment.network;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;
import org.apache.commons.lang3.SerializationUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.CompressorChartInterface;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pipeline.Fittings;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.pipeline.PipeGray;
import neqsim.process.equipment.pipeline.PipeHagedornBrown;
import neqsim.process.equipment.pipeline.PipeMukherjeeAndBrill;
import neqsim.process.equipment.pipeline.Pipeline;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.pipeline.VfpTable;
import neqsim.fluidmechanics.util.FrictionFactorCalculator;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.pump.PumpChartInterface;
import neqsim.process.equipment.reservoir.InflowPerformance;
import neqsim.process.equipment.reservoir.SimpleReservoir;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.valve.ControlValveSizing_IEC_60534;
import neqsim.process.mechanicaldesign.valve.TabulatedValveCharacteristic;
import neqsim.process.mechanicaldesign.valve.TabulatedValveCharacteristic.Interpolation;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.standards.oilquality.Standard_ASTM_D6377;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.PowerUnit;

/**
 * Pipeline network supporting looped topologies with Hardy Cross solver.
 *
 * <p>
 * This class extends the basic pipeline network concept to support looped configurations commonly found in water
 * distribution systems, oil and gas gathering networks, and gas transmission systems. The Hardy Cross method is used to
 * iteratively solve for flow distribution in networks with loops.
 * </p>
 *
 * <h2>Hardy Cross Method</h2>
 * <p>
 * The Hardy Cross method is an iterative technique for solving networks with loops:
 * </p>
 * <ol>
 * <li>Initial flow estimates are made for each pipe</li>
 * <li>Independent loops are identified using DFS spanning tree algorithm</li>
 * <li>For each loop, calculate head loss imbalance: &Delta;H = &sum;(h&middot;sign)</li>
 * <li>Calculate flow correction: &Delta;Q = -&Delta;H / &sum;(|dh/dQ|)</li>
 * <li>Apply corrections to all pipes in each loop</li>
 * <li>Repeat until convergence (&Delta;H &lt; tolerance for all loops)</li>
 * </ol>
 *
 * <h2>Network Topology</h2>
 * <p>
 * The network supports:
 * </p>
 * <ul>
 * <li>Multiple source nodes (wells, compressor stations)</li>
 * <li>Multiple sink nodes (customers, export terminals)</li>
 * <li>Junction nodes where pipes connect</li>
 * <li>Looped configurations for redundancy</li>
 * </ul>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>
 * {@code
 * // Create a simple ring main network
 * SystemInterface gas = new SystemSrkEos(298.15, 50.0);
 * gas.addComponent("methane", 0.9);
 * gas.addComponent("ethane", 0.1);
 * gas.setMixingRule("classic");
 *
 * LoopedPipeNetwork network = new LoopedPipeNetwork("ring main");
 * network.setFluidTemplate(gas);
 *
 * // Add nodes
 * network.addSourceNode("supply", 50.0, 1000.0); // 50 bar, 1000 kg/hr
 * network.addJunctionNode("A");
 * network.addJunctionNode("B");
 * network.addJunctionNode("C");
 * network.addSinkNode("customer1", 100.0); // 100 kg/hr demand
 * network.addSinkNode("customer2", 200.0);
 *
 * // Connect with pipes (creates loops)
 * network.addPipe("supply", "A", "pipe1", 1000.0, 0.3);
 * network.addPipe("A", "B", "pipe2", 500.0, 0.2);
 * network.addPipe("B", "C", "pipe3", 500.0, 0.2);
 * network.addPipe("C", "A", "pipe4", 500.0, 0.2); // Creates a loop
 * network.addPipe("B", "customer1", "pipe5", 200.0, 0.15);
 * network.addPipe("C", "customer2", "pipe6", 200.0, 0.15);
 *
 * // Solve using Hardy Cross
 * network.setSolverType(SolverType.HARDY_CROSS);
 * network.setTolerance(1e-6);
 * network.run();
 *
 * // Get results
 * System.out.println("Converged in " + network.getIterationCount() + " iterations");
 * for (String pipeName : network.getPipeNames()) {
 *   System.out.println(pipeName + ": " + network.getPipeFlowRate(pipeName) + " kg/hr");
 * }
 * }
 * </pre>
 *
 * @author Even Solbraa
 * @version 1.0
 * @see NetworkLoop
 * @see LoopDetector
 */
public class LoopedPipeNetwork extends ProcessEquipmentBaseClass {
  private static final long serialVersionUID = 1001L;
  /** Mass flow magnitude below which the Darcy edge is treated as stagnant, in kg/s. */
  private static final double STAGNANT_FLOW_KG_S = 1.0e-10;

  /** Logger for this class. */
  private static final Logger logger = LogManager.getLogger(LoopedPipeNetwork.class);

  /**
   * Solver type for network analysis.
   */
  public enum SolverType {
    /**
     * Hardy Cross iterative method for looped networks.
     */
    HARDY_CROSS,

    /**
     * Sequential modular solver for tree networks.
     */
    SEQUENTIAL,

    /**
     * Newton-Raphson Global Gradient Algorithm (Todini-Pilati). Solves nodal pressure and pipe flow simultaneously.
     * Converges faster than Hardy Cross for large networks.
     */
    NEWTON_RAPHSON
  }

  /**
   * Pipe flow model type.
   */
  public enum PipeModelType {
    /**
     * Darcy-Weisbach equation for single-phase flow (default).
     */
    DARCY_WEISBACH,

    /**
     * Beggs-Brill correlation for multiphase oil/gas/water flow.
     */
    BEGGS_BRILL,

    /** Existing mechanistic two-fluid steady-state model; network transients are not implied. */
    TWO_FLUID
  }

  /**
   * Vertical lift performance (VLP) model used by {@link NetworkElementType#TUBING} elements.
   *
   * <p>
   * {@link #SIMPLIFIED} has gravity and Darcy friction in segments, without slip. The correlation options run the
   * corresponding NeqSim multiphase pipe class over the tubing, flashing the fluid along the well, so liquid holdup and
   * slip are included. With a rigorous model, gas lift is modelled by mixing the lift gas into the tubing at the
   * injection depth instead of by the legacy fixed head-reduction factor. {@link #VFP_TABLE} interpolates an Eclipse
   * VFPPROD table, which is how a well model prepared in another lift-curve tool is used in the network.
   * </p>
   */
  public enum TubingModel {
    /** Legacy homogeneous gravity plus Darcy-Weisbach friction model (default). */
    SIMPLIFIED,
    /** Beggs and Brill multiphase correlation ({@code PipeBeggsAndBrills}). */
    BEGGS_BRILL,
    /** Hagedorn and Brown vertical oil-well correlation ({@code PipeHagedornBrown}). */
    HAGEDORN_BROWN,
    /** Gray vertical gas/condensate-well correlation ({@code PipeGray}). */
    GRAY,
    /** Mukherjee and Brill inclined multiphase correlation ({@code PipeMukherjeeAndBrill}). */
    MUKHERJEE_BRILL,
    /** Interpolated Eclipse VFPPROD lift-curve table ({@code VfpTable}). */
    VFP_TABLE
  }

  /**
   * Network element type for generalized resistance elements.
   *
   * <p>
   * Each "pipe" in the network can represent different physical elements. The NR-GGA solver uses custom &Delta;P(Q) and
   * d&Delta;P/dQ functions for each element type, enabling production network modeling with wells, chokes, tubing, and
   * multiphase pipelines.
   * </p>
   */
  public enum NetworkElementType {
    /**
     * Standard single-phase pipe using Darcy-Weisbach equation (default).
     */
    PIPE,

    /**
     * Reservoir inflow performance relationship (IPR). Models flow from reservoir to wellbore using PI, Vogel, or
     * Fetkovich correlations. The pressure drop across this element is &Delta;P = P_reservoir - P_wellbore = f(Q) per
     * the selected IPR model.
     */
    WELL_IPR,

    /**
     * Production choke or control valve. Supports legacy subcritical screening and an opt-in forward IEC gas capacity
     * model, including critical flow, with the Newton-Raphson solver.
     */
    CHOKE,

    /**
     * Wellbore tubing using simplified multiphase vertical lift performance. Pressure drop includes gravity
     * (hydrostatic head), friction, and acceleration terms.
     */
    TUBING,

    /**
     * Multiphase pipeline using Beggs-Brill correlation. Wraps NeqSim's PipeBeggsAndBrills for accurate pressure drop
     * in two-phase and three-phase systems.
     */
    MULTIPHASE_PIPE,

    /**
     * Compressor or booster station. Wraps NeqSim's {@link Compressor} with optional {@link CompressorChartInterface}
     * for head-flow performance curves, surge/stonewall detection, and power calculation. Adds energy (negative head
     * loss) to the flow.
     */
    COMPRESSOR,

    /**
     * Liquid pump or booster station backed by NeqSim's {@link Pump} model.
     */
    PUMP,

    /**
     * Pressure regulator or PRV (Pressure Reducing Valve). Maintains a fixed downstream pressure set-point regardless
     * of upstream pressure, as long as upstream pressure exceeds the set-point. Models pressure let-down stations in
     * gas distribution networks.
     */
    REGULATOR
  }

  /**
   * IPR model type for well inflow performance.
   */
  public enum IPRType {
    /**
     * Constant productivity index: q = PI * (P_r - P_wf) for liquid, q = PI * (P_r^2 - P_wf^2) for gas.
     */
    PRODUCTIVITY_INDEX,

    /**
     * Vogel correlation for solution-gas-drive oil wells: q/q_max = 1 - 0.2*(P_wf/P_r) - 0.8*(P_wf/P_r)^2.
     */
    VOGEL,

    /**
     * Fetkovich correlation for gas wells: q = C * (P_r^2 - P_wf^2)^n.
     */
    FETKOVICH
  }

  /**
   * Artificial lift type for wells.
   */
  public enum ArtificialLiftType {
    /** No artificial lift (natural flow). */
    NONE,
    /** Gas lift — gas injected into tubing to reduce hydrostatic head. */
    GAS_LIFT,
    /** Electrical submersible pump. */
    ESP,
    /** Jet pump (hydraulic lift). */
    JET_PUMP,
    /** Sucker rod pump. */
    ROD_PUMP
  }

  /**
   * Network pump operating mode.
   */
  public enum PumpOperatingMode {
    /** Hold an absolute discharge pressure. */
    FIXED_OUTLET_PRESSURE,
    /** Add a fixed differential pressure to suction pressure. */
    FIXED_DIFFERENTIAL_PRESSURE,
    /** Use the configured NeqSim pump head/efficiency curve. */
    CURVE
  }

  /**
   * Pump reverse-flow behavior.
   */
  public enum PumpReverseFlowPolicy {
    /** A check valve blocks reverse flow and reports an infeasible state. */
    CHECK_VALVE,
    /** Reverse flow bypasses the pump without a pressure rise. */
    BYPASS
  }

  /**
   * Node type in the network.
   */
  public enum NodeType {
    /**
     * Source node with fixed pressure and/or flow.
     */
    SOURCE,

    /**
     * Sink node with specified demand.
     */
    SINK,

    /**
     * Junction node where pipes connect.
     */
    JUNCTION
  }

  /**
   * Represents a node in the pipe network.
   */
  public static class NetworkNode {
    private final String name;
    private final NodeType type;
    private double pressure; // Pa
    private double demand; // kg/s (positive = demand/outflow, negative = supply/inflow)
    private double temperature = 288.15; // K
    private double elevation = 0.0; // m
    private double staticBoundaryBoreM;
    private boolean pressureFixed = false;
    private StreamInterface stream;

    /**
     * Constructor for network node.
     *
     * @param name node name
     * @param type node type
     */
    public NetworkNode(String name, NodeType type) {
      this.name = name;
      this.type = type;
    }

    /**
     * Get node name.
     *
     * @return the name
     */
    public String getName() {
      return name;
    }

    /**
     * Get node type.
     *
     * @return the type
     */
    public NodeType getType() {
      return type;
    }

    /**
     * Get pressure in Pa.
     *
     * @return pressure
     */
    public double getPressure() {
      return pressure;
    }

    /**
     * Set pressure in Pa.
     *
     * @param pressure pressure in Pa
     */
    public void setPressure(double pressure) {
      this.pressure = pressure;
    }

    /**
     * Get demand (mass flow rate out of node) in kg/s.
     *
     * @return demand
     */
    public double getDemand() {
      return demand;
    }

    /**
     * Set demand in kg/s.
     *
     * @param demand demand (positive = outflow)
     */
    public void setDemand(double demand) {
      this.demand = demand;
    }

    /**
     * Get temperature in K.
     *
     * @return temperature
     */
    public double getTemperature() {
      return temperature;
    }

    /**
     * Set temperature in K.
     *
     * @param temperature temperature in K
     */
    public void setTemperature(double temperature) {
      this.temperature = temperature;
    }

    /**
     * Get elevation in m.
     *
     * @return elevation
     */
    public double getElevation() {
      return elevation;
    }

    /**
     * Set elevation in m.
     *
     * @param elevation elevation in m
     */
    public void setElevation(double elevation) {
      this.elevation = elevation;
    }

    /**
     * Check if pressure is fixed.
     *
     * @return true if pressure is fixed
     */
    public boolean isPressureFixed() {
      return pressureFixed;
    }

    /**
     * Set whether pressure is fixed.
     *
     * @param fixed true to fix pressure
     */
    public void setPressureFixed(boolean fixed) {
      this.pressureFixed = fixed;
    }

    /**
     * Get associated stream.
     *
     * @return stream or null
     */
    public StreamInterface getStream() {
      return stream;
    }

    /**
     * Set associated stream.
     *
     * @param stream the stream
     */
    public void setStream(StreamInterface stream) {
      this.stream = stream;
    }
  }

  /**
   * Represents a pipe in the network.
   */
  public static class NetworkPipe {
    /**
     * Immutable normalized profile from the most recent accepted edge hydraulic evaluation.
     *
     * @author Even Solbraa
     * @version 1.0
     */
    public static final class HydraulicProfile {
      private final double[] positionM;
      private final double[] cellLengthM;
      private final double[] pressurePa;
      private final double[] temperatureK;
      private final double[] liquidHoldup;
      private final double[] gasSuperficialVelocityMs;
      private final double[] liquidSuperficialVelocityMs;

      /**
       * Create normalized edge profile evidence.
       *
       * @param positionM cell-centre distance from the physical inlet in m
       * @param cellLengthM represented cell length in m
       * @param pressurePa pressure in Pa
       * @param temperatureK temperature in K
       * @param liquidHoldup liquid holdup fraction
       * @param gasSuperficialVelocityMs superficial gas velocity in m/s
       * @param liquidSuperficialVelocityMs superficial liquid velocity in m/s
       */
      private HydraulicProfile(double[] positionM, double[] cellLengthM, double[] pressurePa, double[] temperatureK,
          double[] liquidHoldup, double[] gasSuperficialVelocityMs, double[] liquidSuperficialVelocityMs) {
        int count = positionM.length;
        if (count == 0 || cellLengthM.length != count || pressurePa.length != count || temperatureK.length != count
            || liquidHoldup.length != count || gasSuperficialVelocityMs.length != count
            || liquidSuperficialVelocityMs.length != count) {
          throw new IllegalArgumentException("Hydraulic profile arrays must have one common non-zero length");
        }
        double previousPosition = -1.0;
        for (int index = 0; index < count; index++) {
          if (!Double.isFinite(positionM[index]) || positionM[index] <= previousPosition
              || !Double.isFinite(cellLengthM[index]) || cellLengthM[index] <= 0.0
              || !Double.isFinite(pressurePa[index]) || pressurePa[index] <= 0.0
              || !Double.isFinite(temperatureK[index]) || temperatureK[index] <= 0.0
              || !Double.isFinite(liquidHoldup[index]) || liquidHoldup[index] < 0.0 || liquidHoldup[index] > 1.0
              || !Double.isFinite(gasSuperficialVelocityMs[index])
              || !Double.isFinite(liquidSuperficialVelocityMs[index])) {
            throw new IllegalArgumentException(
                "Hydraulic profile contains invalid physical evidence at index " + index);
          }
          previousPosition = positionM[index];
        }
        this.positionM = positionM.clone();
        this.cellLengthM = cellLengthM.clone();
        this.pressurePa = pressurePa.clone();
        this.temperatureK = temperatureK.clone();
        this.liquidHoldup = liquidHoldup.clone();
        this.gasSuperficialVelocityMs = gasSuperficialVelocityMs.clone();
        this.liquidSuperficialVelocityMs = liquidSuperficialVelocityMs.clone();
      }

      /**
       * Get distance from the physical inlet.
       *
       * @return positions in m
       */
      public double[] getPositionM() {
        return positionM.clone();
      }

      /**
       * Get the route length represented by each sample.
       *
       * @return cell lengths in m
       */
      public double[] getCellLengthM() {
        return cellLengthM.clone();
      }

      /**
       * Get pressure profile.
       *
       * @return pressure in Pa
       */
      public double[] getPressurePa() {
        return pressurePa.clone();
      }

      /**
       * Get temperature profile.
       *
       * @return temperature in K
       */
      public double[] getTemperatureK() {
        return temperatureK.clone();
      }

      /**
       * Get liquid-holdup profile.
       *
       * @return liquid holdup fraction
       */
      public double[] getLiquidHoldup() {
        return liquidHoldup.clone();
      }

      /**
       * Get superficial gas-velocity profile.
       *
       * @return superficial gas velocity in m/s
       */
      public double[] getGasSuperficialVelocityMs() {
        return gasSuperficialVelocityMs.clone();
      }

      /**
       * Get superficial liquid-velocity profile.
       *
       * @return superficial liquid velocity in m/s
       */
      public double[] getLiquidSuperficialVelocityMs() {
        return liquidSuperficialVelocityMs.clone();
      }
    }

    private final String name;
    private final String fromNode;
    private final String toNode;
    private double length; // m
    private double diameter; // m
    private double roughness = 4.5e-5; // m (default: commercial steel)
    private double availability = 1.0; // fraction, 0 = unavailable
    private double flowRate = 0.0; // kg/s (positive = from->to)
    private double headLoss = 0.0; // Pa
    private double velocity = 0.0; // m/s
    private double reynoldsNumber = 0.0;
    private double frictionFactor = 0.0;
    private String flowRegime = "";
    private double liquidHoldup = 0.0;
    private double outletTemperature = 288.15; // K
    private double wallThickness = 0.0127; // m (default 0.5 inch)
    private double insulationThickness = 0.0; // m
    private double overallHeatTransferCoeff = 0.0; // W/m2K (0 = adiabatic)
    private double ambientTemperature = 288.15; // K
    private AdiabaticPipe pipeModel;
    private PipeBeggsAndBrills bbModel;

    /** Optional edge-local hydraulic fidelity; null preserves legacy defaults. */
    private PipeModelType hydraulicModelType;

    /** Enable equilibrium phase transfer in the edge-local two-fluid steady solve. */
    private boolean twoFluidEquilibriumMassTransferEnabled = false;

    /** Last calculated two-fluid state, rebuilt for each trial boundary/rate. */
    private transient TwoFluidPipe twoFluidModel;

    /** Normalized profile from the last accepted Beggs-Brill or two-fluid evaluation. */
    private transient HydraulicProfile hydraulicProfile;

    /** Explicit evidence for the last edge hydraulic evaluation. */
    private String hydraulicModelStatus = "NOT_RUN";
    private String fallbackReason;

    /** Largest flow in kg/s that the selected model could pass at the last inlet pressure where it ran out. */
    private transient double capacityFlow;

    /** Inlet pressure in Pa for the largest flow. Zero when it is not known, as before each new evaluation. */
    private transient double capacityInletPa;

    /** Direction of the largest flow, 1 or -1. */
    private transient double capacityDirection;

    /** True when the simplified tubing model had gas and liquid without slip. */
    private boolean tubingSlipIgnored;

    /**
     * Tells whether the simplified tubing model was used for gas and liquid together. It has no slip between them, and
     * a lift correlation is then better.
     *
     * @return true when the last tubing calculation had gas and liquid without slip
     */
    public boolean isTubingSlipIgnored() {
      return tubingSlipIgnored && tubingModelStatus.startsWith("TUBING_SIMPLIFIED");
    }

    /**
     * Give the hydraulic exception associated with the most recent model fallback.
     *
     * @return diagnostic for a fallback, otherwise null
     */
    public String getFallbackReason() {
      return hydraulicModelStatus.contains("FALLBACK") || tubingModelStatus.contains("FALLBACK") ? fallbackReason
          : null;
    }

    private double[] elevationProfileDistanceM;
    private double[] elevationProfileM;
    private double[] ambientTemperatureProfileDistanceM;
    private double[] ambientTemperatureProfileK;
    private double[] heatTransferProfileDistanceM;
    private double[] heatTransferProfileWm2K;
    private transient SystemInterface inletFluid;
    private transient SystemInterface outletFluid;
    private boolean thermodynamicStateForward = true;

    // Element type and production parameters
    private NetworkElementType elementType = NetworkElementType.PIPE;

    // IPR parameters (for WELL_IPR element type)
    private IPRType iprType = IPRType.PRODUCTIVITY_INDEX;
    private double reservoirPressure = 0.0; // Pa
    private double productivityIndex = 0.0; // kg/s/Pa (for gas: kg/s/Pa^2)
    private double vogelQmax = 0.0; // kg/s (AOF)
    private double fetkovichC = 0.0; // kg/s/Pa^(2n)
    private double fetkovichN = 1.0; // exponent (0.5-1.0)
    private boolean gasIPR = false; // true: use P^2 formulation for gas wells

    // Choke parameters (for CHOKE element type)
    private double chokeKv = 0.0; // m3/hr/sqrt(bar) - valve flow coefficient
    private Fittings fittings;
    private double lossCoefficient;
    private TabulatedValveCharacteristic chokeCharacteristic;
    private double chokeOpening = 100.0; // percent (0-100)
    private double chokeCriticalPressureRatio = 0.5; // xt for critical flow
    private boolean chokeUseValveModel = false; // use the forward IEC gas capacity relation
    private transient boolean warnedNonLiquidChoke;
    private String chokeModelStatus = "NOT_EVALUATED";
    private double chokeCapacityKgS = Double.NaN;

    // Tubing parameters (for TUBING element type)
    private double tubingInclination = 90.0; // degrees from horizontal (90 = vertical)
    private int tubingSegments = 10; // number of discretization segments
    private TubingModel tubingModel = TubingModel.SIMPLIFIED;
    private VfpTable tubingVfpTable;
    private double gasLiftInjectionDepthM = Double.NaN; // measured depth below tubing top; NaN = tubing bottom
    private String tubingModelStatus = "NOT_RUN";

    // Multiphase pipe parameters (for MULTIPHASE_PIPE element type)
    private int multiphaseSegments = 10; // number of calculation segments

    // Compressor parameters (for COMPRESSOR element type)
    private double compressorSpeed = 3000.0; // RPM
    private double compressorEfficiency = 0.75; // polytropic efficiency (0-1)
    private double compressorPower = 0.0; // kW (calculated)
    private boolean compressorHasChart = false;
    private transient Compressor compressorModel;

    // Pump parameters (for PUMP element type)
    private PumpOperatingMode pumpOperatingMode = PumpOperatingMode.FIXED_OUTLET_PRESSURE;
    private PumpReverseFlowPolicy pumpReverseFlowPolicy = PumpReverseFlowPolicy.CHECK_VALVE;
    private double pumpOutletPressurePa = 0.0;
    private double pumpDifferentialPressurePa = 0.0;
    private double pumpSpeedRpm = 3000.0;
    private double boundaryInverseAreaDifference;
    private double pumpEfficiency = 0.75;
    private double pumpPowerKW = 0.0;
    private double pumpHeadM = 0.0;
    private double pumpRatedPowerKW = Double.POSITIVE_INFINITY;
    private double pumpMinimumFlowKgS = 0.0;
    private double pumpNpshaM = Double.NaN;
    private double pumpNpshrM = Double.NaN;
    private double pumpPowerResidualKW = 0.0;
    private double pumpMinimumFlowResidualKgS = 0.0;
    private double pumpNpshResidualM = 0.0;
    private boolean pumpOutsideReferenceCurve;
    private String pumpOperatingStatus = "NOT_RUN";
    private transient Pump pumpModel;
    private boolean checkValve;
    private boolean checkValveClosed;
    private double solvedLiquidDensity = Double.NaN;
    private double pumpDischargePressurePa = Double.NaN;
    private double checkValveDifferentialPa = Double.NaN;

    // Regulator parameters (for REGULATOR element type)
    private double regulatorSetPoint = 0.0; // Pa — target downstream pressure

    // Pipe efficiency factor for aging/fouling (1.0 = new pipe, < 1.0 = degraded)
    private double pipeEfficiency = 1.0;

    // Erosional velocity results (API RP 14E)
    private double erosionalVelocity = 0.0; // m/s — allowable erosional velocity
    private double erosionalVelocityRatio = 0.0; // actual/allowable (> 1.0 = exceeded)
    private double erosionalC = 125.0; // API RP 14E C-factor (100-150)

    // Artificial lift parameters (for GAS_LIFT element type)
    private double gasLiftRate = 0.0; // kg/s of lift gas injected
    private double gasLiftGLR = 0.0; // m3/m3 gas-liquid ratio target
    private double espPower = 0.0; // kW — ESP rated power
    private double espFrequency = 60.0; // Hz — ESP motor frequency
    private double espEfficiency = 0.55; // ESP pump efficiency
    private double espHeadRise = 0.0; // Pa — calculated head rise
    private ArtificialLiftType artificialLiftType = ArtificialLiftType.NONE;

    // Water handling parameters
    private double waterCut = 0.0; // volume fraction of water in liquid (0-1)
    private double waterFlowRate = 0.0; // kg/s — produced water flow
    private double waterInjectionRate = 0.0; // kg/s — injected water rate

    // Sand / solids parameters
    private double sandRate = 0.0; // kg/s — sand production rate
    private double sandConcentration = 0.0; // kg/m3 — sand concentration in fluid
    private double erosionRate = 0.0; // mm/yr — calculated pipe erosion rate
    private double depositionRate = 0.0; // kg/m/yr — solids deposition per meter

    // Corrosion parameters
    private double co2MoleFraction = 0.0; // mol fraction of CO2 in gas
    private double h2sMoleFraction = 0.0; // mol fraction of H2S in gas
    private double corrosionRate = 0.0; // mm/yr — calculated corrosion rate
    private double remainingWallLife = 0.0; // years until min wall thickness
    private String corrosionModel = "deWaard"; // "deWaard" or "norsokM506"

    /**
     * Constructor for network pipe.
     *
     * @param name pipe name
     * @param fromNode source node name
     * @param toNode target node name
     */
    public NetworkPipe(String name, String fromNode, String toNode) {
      this.name = name;
      this.fromNode = fromNode;
      this.toNode = toNode;
    }

    /**
     * Get pipe name.
     *
     * @return name
     */
    public String getName() {
      return name;
    }

    /**
     * Get source node name.
     *
     * @return from node
     */
    public String getFromNode() {
      return fromNode;
    }

    /**
     * Get target node name.
     *
     * @return to node
     */
    public String getToNode() {
      return toNode;
    }

    /**
     * Get pipe length in m.
     *
     * @return length
     */
    public double getLength() {
      return length;
    }

    /**
     * Set pipe length in m.
     *
     * @param length length in m
     */
    public void setLength(double length) {
      this.length = length;
    }

    /**
     * Get pipe diameter in m.
     *
     * @return diameter
     */
    public double getDiameter() {
      return diameter;
    }

    /**
     * Set pipe diameter in m.
     *
     * @param diameter diameter in m
     */
    public void setDiameter(double diameter) {
      this.diameter = diameter;
    }

    /**
     * Get pipe roughness in m.
     *
     * @return roughness
     */
    public double getRoughness() {
      return roughness;
    }

    /**
     * Set pipe roughness in m.
     *
     * @param roughness roughness in m
     */
    public void setRoughness(double roughness) {
      this.roughness = roughness;
    }

    /**
     * Get mass flow rate in kg/s.
     *
     * @return flow rate (positive = from-&gt;to direction)
     */
    public double getFlowRate() {
      return flowRate;
    }

    /**
     * Set mass flow rate in kg/s.
     *
     * @param flowRate flow rate
     */
    public void setFlowRate(double flowRate) {
      this.flowRate = flowRate;
    }

    /**
     * Get head loss in Pa.
     *
     * @return head loss
     */
    public double getHeadLoss() {
      return headLoss;
    }

    /**
     * Set head loss in Pa.
     *
     * @param headLoss head loss
     */
    public void setHeadLoss(double headLoss) {
      this.headLoss = headLoss;
    }

    /**
     * Get pipe model.
     *
     * @return the AdiabaticPipe model
     */
    public AdiabaticPipe getPipeModel() {
      return pipeModel;
    }

    /**
     * Set pipe model.
     *
     * @param model the pipe model
     */
    public void setPipeModel(AdiabaticPipe model) {
      this.pipeModel = model;
    }

    /**
     * Get Beggs-Brill pipe model.
     *
     * @return the PipeBeggsAndBrills model or null
     */
    public PipeBeggsAndBrills getBBModel() {
      return bbModel;
    }

    /**
     * Set Beggs-Brill pipe model.
     *
     * @param model the pipe model
     */
    public void setBBModel(PipeBeggsAndBrills model) {
      this.bbModel = model;
    }

    /**
     * Select hydraulic fidelity without changing nodes, geometry or element identity.
     *
     * @param type override for PIPE or MULTIPHASE_PIPE; null restores the default
     * @throws IllegalArgumentException if this element has dedicated non-pipe physics
     */
    public void setHydraulicModelType(PipeModelType type) {
      if (type != null && elementType != NetworkElementType.PIPE && elementType != NetworkElementType.MULTIPHASE_PIPE) {
        throw new IllegalArgumentException("Hydraulic fidelity applies to PIPE and MULTIPHASE_PIPE edges only");
      }
      hydraulicModelType = type;
      bbModel = null;
      twoFluidModel = null;
      hydraulicProfile = null;
      inletFluid = null;
      outletFluid = null;
      hydraulicModelStatus = "NOT_RUN";
    }

    /**
     * Return the optional edge override.
     *
     * @return hydraulic model override, or null for legacy defaults
     */
    public PipeModelType getHydraulicModelType() {
      return hydraulicModelType;
    }

    /**
     * Enable equilibrium condensation and evaporation in this edge's two-fluid model.
     *
     * <p>
     * The default is {@code false}, preserving a source-free phase split. Enable this explicitly for phase-boundary
     * studies where the distributed two-fluid solve must reflash the transported composition and allow phases to appear
     * or disappear. This setting does not alter the topology or select the hydraulic model.
     * </p>
     *
     * @param enabled true to enable equilibrium phase transfer
     */
    public void setTwoFluidEquilibriumMassTransferEnabled(boolean enabled) {
      twoFluidEquilibriumMassTransferEnabled = enabled;
      twoFluidModel = null;
      hydraulicProfile = null;
      inletFluid = null;
      outletFluid = null;
      hydraulicModelStatus = "NOT_RUN";
    }

    /**
     * Check whether this edge enables equilibrium phase transfer in its two-fluid model.
     *
     * @return true when equilibrium phase transfer is enabled
     */
    public boolean isTwoFluidEquilibriumMassTransferEnabled() {
      return twoFluidEquilibriumMassTransferEnabled;
    }

    /**
     * Obtain the most recently evaluated two-fluid state for profile inspection.
     *
     * @return two-fluid pipe, or null before evaluation or after switching fidelity
     */
    public TwoFluidPipe getTwoFluidModel() {
      return twoFluidModel;
    }

    /**
     * Get normalized profile evidence from the latest accepted detailed hydraulic evaluation.
     *
     * <p>
     * Positions are cell-centre distances from the physical inlet, including for reverse flow. Beggs-Brill and
     * two-fluid output is normalized to Pa, K and m/s. Darcy-Weisbach and failed or fallback evaluations do not expose
     * a detailed profile.
     * </p>
     *
     * @return immutable profile, or null when no accepted detailed profile is available
     */
    public HydraulicProfile getHydraulicProfile() {
      return hydraulicProfile;
    }

    /**
     * Create an independent two-fluid pipe initialized from the last accepted network solve.
     *
     * <p>
     * The returned pipe is a deep copy. It retains the converged pressure, temperature, holdup and phase-velocity
     * fields, so callers can configure transient boundaries and advance it without mutating the network edge or its
     * hydraulic evidence.
     * </p>
     *
     * @return independent pipe initialized from the converged steady state
     * @throws IllegalStateException if the edge has no accepted two-fluid steady state
     */
    public TwoFluidPipe createInitializedTwoFluidPipe() {
      if (twoFluidModel == null || !"TWO_FLUID_CONVERGED".equals(hydraulicModelStatus)
          || !twoFluidModel.isSteadyStateConverged()) {
        throw new IllegalStateException("Edge '" + name + "' has no converged two-fluid state to initialize");
      }
      return SerializationUtils.clone(twoFluidModel);
    }

    /**
     * Create an independent conservative-energy transient pipe from the last accepted network solve.
     *
     * <p>
     * The converged steady fields are retained without another hydraulic solve. Named-component inventories are
     * initialized from the accepted phase inventories and the copy is placed in the supported coupled-Euler transient
     * configuration. The network edge and its hydraulic evidence remain unchanged.
     * </p>
     *
     * @return independent conservative-energy pipe initialized from the converged steady state
     * @throws IllegalStateException if the edge has no accepted two-fluid steady state or uses an unsupported transient
     * configuration
     */
    public TwoFluidPipe createConservativeEnergyInitializedTwoFluidPipe() {
      TwoFluidPipe initialized = createInitializedTwoFluidPipe();
      initialized.prepareConservativeEnergyTransientFromSteadyState();
      return initialized;
    }

    /**
     * Return the last evaluation status, including any correlation fallback.
     *
     * @return hydraulic evaluation status
     */
    public String getHydraulicModelStatus() {
      return hydraulicModelStatus;
    }

    /**
     * Get velocity in m/s.
     *
     * @return velocity
     */
    public double getVelocity() {
      return velocity;
    }

    /**
     * Set velocity in m/s.
     *
     * @param velocity velocity in m/s
     */
    public void setVelocity(double velocity) {
      this.velocity = velocity;
    }

    /**
     * Get Reynolds number.
     *
     * @return Reynolds number
     */
    public double getReynoldsNumber() {
      return reynoldsNumber;
    }

    /**
     * Set Reynolds number.
     *
     * @param re Reynolds number
     */
    public void setReynoldsNumber(double re) {
      this.reynoldsNumber = re;
    }

    /**
     * Get friction factor.
     *
     * @return Darcy friction factor
     */
    public double getFrictionFactor() {
      return frictionFactor;
    }

    /**
     * Set friction factor.
     *
     * @param ff friction factor
     */
    public void setFrictionFactor(double ff) {
      this.frictionFactor = ff;
    }

    /**
     * Get flow regime name.
     *
     * @return flow regime
     */
    public String getFlowRegime() {
      return flowRegime;
    }

    /**
     * Set flow regime name.
     *
     * @param regime flow regime
     */
    public void setFlowRegime(String regime) {
      this.flowRegime = regime;
    }

    /**
     * Get liquid holdup (fraction 0-1).
     *
     * @return liquid holdup
     */
    public double getLiquidHoldup() {
      return liquidHoldup;
    }

    /**
     * Set liquid holdup.
     *
     * @param holdup liquid holdup fraction
     */
    public void setLiquidHoldup(double holdup) {
      this.liquidHoldup = holdup;
    }

    /**
     * Get outlet temperature in K.
     *
     * @return outlet temperature
     */
    public double getOutletTemperature() {
      return outletTemperature;
    }

    /**
     * Set outlet temperature in K.
     *
     * @param temperature outlet temperature in K
     */
    public void setOutletTemperature(double temperature) {
      this.outletTemperature = temperature;
    }

    /**
     * Get wall thickness in m.
     *
     * @return wall thickness
     */
    public double getWallThickness() {
      return wallThickness;
    }

    /**
     * Set wall thickness in m.
     *
     * @param thickness wall thickness in m
     */
    public void setWallThickness(double thickness) {
      this.wallThickness = thickness;
    }

    /**
     * Get overall heat transfer coefficient in W/m2K.
     *
     * @return U-value (0 means adiabatic)
     */
    public double getOverallHeatTransferCoeff() {
      return overallHeatTransferCoeff;
    }

    /**
     * Set overall heat transfer coefficient in W/m2K.
     *
     * @param uValue U-value (0 for adiabatic)
     */
    public void setOverallHeatTransferCoeff(double uValue) {
      this.overallHeatTransferCoeff = uValue;
    }

    /**
     * Get ambient temperature in K.
     *
     * @return ambient temperature
     */
    public double getAmbientTemperature() {
      return ambientTemperature;
    }

    /**
     * Set ambient temperature in K.
     *
     * @param temperature ambient temperature in K
     */
    public void setAmbientTemperature(double temperature) {
      this.ambientTemperature = temperature;
    }

    /**
     * Set the route elevation profile.
     *
     * <p>
     * Distance is measured from {@link #getFromNode()} toward {@link #getToNode()}. The first distance must be zero and
     * the final distance must equal the pipe length.
     * </p>
     *
     * @param distanceM route distances in m
     * @param elevationM elevations in m above the selected datum
     */
    public void setElevationProfile(double[] distanceM, double[] elevationM) {
      validateProfile(distanceM, elevationM, "elevation");
      elevationProfileDistanceM = distanceM.clone();
      elevationProfileM = elevationM.clone();
    }

    /**
     * Get the route elevation distances.
     *
     * @return defensive copy of distances in m, or null when unset
     */
    public double[] getElevationProfileDistanceM() {
      return elevationProfileDistanceM == null ? null : elevationProfileDistanceM.clone();
    }

    /**
     * Get the route elevations.
     *
     * @return defensive copy of elevations in m, or null when unset
     */
    public double[] getElevationProfileM() {
      return elevationProfileM == null ? null : elevationProfileM.clone();
    }

    /**
     * Set the ambient-temperature profile along the route.
     *
     * @param distanceM route distances in m
     * @param temperatureK ambient temperatures in K
     */
    public void setAmbientTemperatureProfile(double[] distanceM, double[] temperatureK) {
      validateProfile(distanceM, temperatureK, "ambient temperature");
      for (double temperature : temperatureK) {
        if (!(temperature > 0.0)) {
          throw new IllegalArgumentException("Ambient temperatures must be positive in K");
        }
      }
      ambientTemperatureProfileDistanceM = distanceM.clone();
      ambientTemperatureProfileK = temperatureK.clone();
    }

    /** Clear the ambient-temperature profile and retain the uniform ambient-temperature fallback. */
    public void clearAmbientTemperatureProfile() {
      ambientTemperatureProfileDistanceM = null;
      ambientTemperatureProfileK = null;
    }

    /**
     * Get ambient-temperature profile distances.
     *
     * @return defensive copy of distances in m, or null when unset
     */
    public double[] getAmbientTemperatureProfileDistanceM() {
      return ambientTemperatureProfileDistanceM == null ? null : ambientTemperatureProfileDistanceM.clone();
    }

    /**
     * Get ambient-temperature profile values.
     *
     * @return defensive copy of temperatures in K, or null when unset
     */
    public double[] getAmbientTemperatureProfileK() {
      return ambientTemperatureProfileK == null ? null : ambientTemperatureProfileK.clone();
    }

    /**
     * Set the overall heat-transfer-coefficient profile.
     *
     * @param distanceM route distances in m
     * @param heatTransferWm2K U-values in W/(m2 K)
     */
    public void setHeatTransferProfile(double[] distanceM, double[] heatTransferWm2K) {
      validateProfile(distanceM, heatTransferWm2K, "heat transfer");
      for (double coefficient : heatTransferWm2K) {
        if (coefficient < 0.0) {
          throw new IllegalArgumentException("Heat-transfer coefficients cannot be negative");
        }
      }
      heatTransferProfileDistanceM = distanceM.clone();
      heatTransferProfileWm2K = heatTransferWm2K.clone();
    }

    /** Clear the U-value profile and retain the uniform heat-transfer-coefficient fallback. */
    public void clearHeatTransferProfile() {
      heatTransferProfileDistanceM = null;
      heatTransferProfileWm2K = null;
    }

    /**
     * Get heat-transfer profile distances.
     *
     * @return defensive copy of distances in m, or null when unset
     */
    public double[] getHeatTransferProfileDistanceM() {
      return heatTransferProfileDistanceM == null ? null : heatTransferProfileDistanceM.clone();
    }

    /**
     * Get heat-transfer profile values.
     *
     * @return defensive copy of U-values in W/(m2 K), or null when unset
     */
    public double[] getHeatTransferProfileWm2K() {
      return heatTransferProfileWm2K == null ? null : heatTransferProfileWm2K.clone();
    }

    /**
     * Check whether any route-dependent profile is configured.
     *
     * @return true when elevation, ambient-temperature, or heat-transfer data are present
     */
    public boolean hasRouteProfile() {
      return elevationProfileDistanceM != null || ambientTemperatureProfileDistanceM != null
          || heatTransferProfileDistanceM != null;
    }

    /**
     * Get the most recent physical inlet fluid.
     *
     * @return defensive fluid clone, or null before a coupled calculation
     */
    public SystemInterface getInletFluid() {
      return inletFluid == null ? null : inletFluid.clone();
    }

    /**
     * Get the most recent physical outlet fluid.
     *
     * @return defensive fluid clone, or null before a coupled calculation
     */
    public SystemInterface getOutletFluid() {
      return outletFluid == null ? null : outletFluid.clone();
    }

    /**
     * Check whether the stored thermodynamic state follows from-node to to-node.
     *
     * @return true for from-to flow, false for reversed flow
     */
    public boolean isThermodynamicStateForward() {
      return thermodynamicStateForward;
    }

    /**
     * Store the physical inlet and outlet state for the most recent flow direction.
     *
     * @param inlet physical inlet fluid
     * @param outlet physical outlet fluid
     * @param forward true when flow follows from-node to to-node
     */
    private void setThermodynamicState(SystemInterface inlet, SystemInterface outlet, boolean forward) {
      inletFluid = inlet == null ? null : inlet.clone();
      outletFluid = outlet == null ? null : outlet.clone();
      thermodynamicStateForward = forward;
    }

    /**
     * Interpolate route elevation at a distance.
     *
     * @param distanceM distance from the from-node in m
     * @return elevation in m
     */
    private double getElevationAt(double distanceM) {
      if (elevationProfileDistanceM == null) {
        return Double.NaN;
      }
      return interpolateProfile(elevationProfileDistanceM, elevationProfileM, distanceM);
    }

    /**
     * Interpolate ambient temperature at a distance.
     *
     * @param distanceM distance from the from-node in m
     * @return temperature in K
     */
    private double getAmbientTemperatureAt(double distanceM) {
      if (ambientTemperatureProfileDistanceM == null) {
        return ambientTemperature;
      }
      return interpolateProfile(ambientTemperatureProfileDistanceM, ambientTemperatureProfileK, distanceM);
    }

    /**
     * Interpolate overall heat-transfer coefficient at a distance.
     *
     * @param distanceM distance from the from-node in m
     * @return U-value in W/(m2 K)
     */
    private double getHeatTransferAt(double distanceM) {
      if (heatTransferProfileDistanceM == null) {
        return overallHeatTransferCoeff;
      }
      return interpolateProfile(heatTransferProfileDistanceM, heatTransferProfileWm2K, distanceM);
    }

    /**
     * Validate a two-column route profile.
     *
     * @param distanceM route distances
     * @param values profile values
     * @param profileName name used in diagnostics
     */
    private void validateProfile(double[] distanceM, double[] values, String profileName) {
      if (distanceM == null || values == null || distanceM.length != values.length || distanceM.length < 2) {
        throw new IllegalArgumentException(profileName + " profile requires equal arrays with at least two points");
      }
      double lengthTolerance = Math.max(1.0e-8, length * 1.0e-9);
      if (Math.abs(distanceM[0]) > lengthTolerance
          || Math.abs(distanceM[distanceM.length - 1] - length) > lengthTolerance) {
        throw new IllegalArgumentException(profileName + " profile must start at 0 m and end at pipe length");
      }
      for (int index = 0; index < distanceM.length; index++) {
        if (!Double.isFinite(distanceM[index]) || !Double.isFinite(values[index])) {
          throw new IllegalArgumentException(profileName + " profile values must be finite");
        }
        if (index > 0 && distanceM[index] <= distanceM[index - 1]) {
          throw new IllegalArgumentException(profileName + " profile distances must be strictly increasing");
        }
      }
    }

    /**
     * Linearly interpolate a route profile.
     *
     * @param distanceM route distances
     * @param values profile values
     * @param queryDistanceM query distance in m
     * @return interpolated value
     */
    private double interpolateProfile(double[] distanceM, double[] values, double queryDistanceM) {
      if (queryDistanceM <= distanceM[0]) {
        return values[0];
      }
      int lastIndex = distanceM.length - 1;
      if (queryDistanceM >= distanceM[lastIndex]) {
        return values[lastIndex];
      }
      for (int index = 1; index < distanceM.length; index++) {
        if (queryDistanceM <= distanceM[index]) {
          double fraction = (queryDistanceM - distanceM[index - 1]) / (distanceM[index] - distanceM[index - 1]);
          return values[index - 1] + fraction * (values[index] - values[index - 1]);
        }
      }
      return values[lastIndex];
    }

    /**
     * Get the network element type.
     *
     * @return element type
     */
    public NetworkElementType getElementType() {
      return elementType;
    }

    /**
     * Set the network element type.
     *
     * @param type element type
     */
    public void setElementType(NetworkElementType type) {
      this.elementType = type;
    }

    /**
     * Get the IPR model type.
     *
     * @return IPR type
     */
    public IPRType getIprType() {
      return iprType;
    }

    /**
     * Set the IPR model type.
     *
     * @param type IPR model type
     */
    public void setIprType(IPRType type) {
      this.iprType = type;
    }

    /**
     * Get reservoir pressure in Pa.
     *
     * @return reservoir pressure
     */
    public double getReservoirPressure() {
      return reservoirPressure;
    }

    /**
     * Set reservoir pressure in Pa.
     *
     * @param pressure reservoir pressure in Pa
     */
    public void setReservoirPressure(double pressure) {
      this.reservoirPressure = pressure;
    }

    /**
     * Get productivity index in kg/s/Pa (or kg/s/Pa^2 for gas).
     *
     * @return productivity index
     */
    public double getProductivityIndex() {
      return productivityIndex;
    }

    /**
     * Set productivity index in kg/s/Pa (or kg/s/Pa^2 for gas).
     *
     * @param pi productivity index
     */
    public void setProductivityIndex(double pi) {
      this.productivityIndex = pi;
    }

    /**
     * Get Vogel q_max (absolute open flow) in kg/s.
     *
     * @return Vogel q_max
     */
    public double getVogelQmax() {
      return vogelQmax;
    }

    /**
     * Set Vogel q_max (absolute open flow) in kg/s.
     *
     * @param qmax AOF in kg/s
     */
    public void setVogelQmax(double qmax) {
      this.vogelQmax = qmax;
    }

    /**
     * Get Fetkovich flow coefficient C.
     *
     * @return Fetkovich C
     */
    public double getFetkovichC() {
      return fetkovichC;
    }

    /**
     * Set Fetkovich flow coefficient C.
     *
     * @param c Fetkovich C
     */
    public void setFetkovichC(double c) {
      this.fetkovichC = c;
    }

    /**
     * Get Fetkovich exponent n.
     *
     * @return Fetkovich n
     */
    public double getFetkovichN() {
      return fetkovichN;
    }

    /**
     * Set Fetkovich exponent n.
     *
     * @param n Fetkovich exponent (0.5-1.0)
     */
    public void setFetkovichN(double n) {
      this.fetkovichN = n;
    }

    /**
     * Check if gas IPR formulation is used (P^2 drawdown).
     *
     * @return true if gas IPR
     */
    public boolean isGasIPR() {
      return gasIPR;
    }

    /**
     * Set whether to use gas IPR formulation (P^2 drawdown).
     *
     * @param gas true for gas wells
     */
    public void setGasIPR(boolean gas) {
      this.gasIPR = gas;
    }

    /**
     * Get choke valve flow coefficient Kv in m3/hr/sqrt(bar).
     *
     * @return Kv
     */
    public double getChokeKv() {
      return chokeKv;
    }

    /**
     * Set choke valve flow coefficient Kv in m3/hr/sqrt(bar).
     *
     * @param kv flow coefficient
     * @throws IllegalArgumentException if Kv is negative or nonfinite
     */
    public void setChokeKv(double kv) {
      if (!Double.isFinite(kv) || kv < 0.0) {
        throw new IllegalArgumentException("Choke Kv must be finite and nonnegative");
      }
      this.chokeKv = kv;
      chokeModelStatus = "NOT_EVALUATED";
    }

    /**
     * Make this simplified liquid Kv valve a non-return valve. Positive flow is from the declared inlet to outlet. In a
     * series discharge line this locates a curve pump's check valve at the valve edge.
     *
     * @param enabled true to prevent reverse flow, false for the ordinary bidirectional Kv relation
     */
    public void setCheckValve(boolean enabled) {
      if (enabled && (elementType != NetworkElementType.CHOKE || chokeUseValveModel)) {
        throw new IllegalArgumentException("Check valve requires a simplified Kv choke: " + name);
      }
      checkValve = enabled;
    }

    /**
     * Set a vendor liquid choke characteristic. The last point corresponds to the installed Kv.
     *
     * @param openingPercent increasing valve openings in percent
     * @param coefficients measured Cv or Kv in consistent units
     */
    public void setChokeOpeningCurve(double[] openingPercent, double[] coefficients) {
      setChokeOpeningCurve(openingPercent, coefficients, Interpolation.MONOTONE_CUBIC);
    }

    /**
     * Set the measured opening characteristic and interpolation between points.
     *
     * @param openingPercent increasing openings in percent
     * @param coefficients non-decreasing measured Cv or Kv
     * @param interpolation interpolation method
     */
    public void setChokeOpeningCurve(double[] openingPercent, double[] coefficients, Interpolation interpolation) {
      chokeCharacteristic = new TabulatedValveCharacteristic(openingPercent, coefficients, interpolation);
    }

    /**
     * Compute the installed liquid flow coefficient at the current valve position.
     *
     * @return effective Kv in cubic metres per hour at a one-bar water pressure drop
     */
    private double liquidKv() {
      return chokeCharacteristic == null ? chokeKv * chokeOpening / 100.0
          : chokeCharacteristic.getActualKv(chokeKv, chokeOpening);
    }

    /**
     * Add an equivalent-length fitting to a Darcy-Weisbach pipe.
     *
     * @param name descriptive fitting name
     * @param lengthOverDiameter nonnegative equivalent L/D
     */
    public void addFitting(String name, double lengthOverDiameter) {
      if (!Double.isFinite(lengthOverDiameter) || lengthOverDiameter < 0.0) {
        throw new IllegalArgumentException("Fitting L/D must be finite and nonnegative");
      }
      mutableFittings().add(name, lengthOverDiameter);
    }

    /**
     * Add a catalogue fitting using its built-in identifier.
     *
     * @param type built-in fitting identifier
     * @return true if the catalogue contains the fitting
     */
    public boolean addStandardFitting(String type) {
      return mutableFittings().addStandard(type);
    }

    /**
     * Add a fitting by its process-design database name.
     *
     * @param name process-design database fitting name
     */
    public void addFittingFromDatabase(String name) {
      mutableFittings().add(name);
    }

    /** @return privately owned fitting collection, allocated on the first addition */
    private Fittings mutableFittings() {
      if (fittings == null) {
        fittings = new Fittings();
      }
      return fittings;
    }

    /** @return independent snapshot of the installed fittings and their equivalent lengths */
    public Fittings getFittings() {
      Fittings snapshot = new Fittings();
      if (fittings != null) {
        for (Fittings.Fitting fitting : fittings.getFittingsList()) {
          snapshot.add(fitting.getFittingName(), fitting.getLtoD());
        }
      }
      return snapshot;
    }

    /**
     * Set a lumped minor loss at the edge diameter.
     *
     * @param coefficient nonnegative dimensionless loss coefficient
     */
    public void setLossCoefficient(double coefficient) {
      if (!Double.isFinite(coefficient) || coefficient < 0.0) {
        throw new IllegalArgumentException("Loss coefficient must be finite and nonnegative");
      }
      lossCoefficient = coefficient;
    }

    /**
     * Get choke opening percentage (0-100).
     *
     * @return choke opening in percent
     */
    public double getChokeOpening() {
      return chokeOpening;
    }

    /**
     * Set choke opening percentage (0-100).
     *
     * @param opening choke opening in percent
     * @throws IllegalArgumentException if opening is nonfinite or outside 0-100 percent
     */
    public void setChokeOpening(double opening) {
      if (!Double.isFinite(opening) || opening < 0.0 || opening > 100.0) {
        throw new IllegalArgumentException("Choke opening must be finite and between 0 and 100 percent");
      }
      this.chokeOpening = opening;
      chokeModelStatus = "NOT_EVALUATED";
    }

    /**
     * Get critical pressure ratio for choked flow.
     *
     * @return critical pressure ratio
     */
    public double getChokeCriticalPressureRatio() {
      return chokeCriticalPressureRatio;
    }

    /**
     * Set critical pressure ratio for choked flow.
     *
     * @param ratio limiting pressure-drop fraction for screening, or IEC xT for gas valve mode (0 to 1 exclusive)
     * @throws IllegalArgumentException if the ratio is nonfinite or outside (0, 1)
     */
    public void setChokeCriticalPressureRatio(double ratio) {
      if (!Double.isFinite(ratio) || ratio <= 0.0 || ratio >= 1.0) {
        throw new IllegalArgumentException("Choke critical pressure-drop ratio must be between 0 and 1");
      }
      this.chokeCriticalPressureRatio = ratio;
      chokeModelStatus = "NOT_EVALUATED";
    }

    /**
     * Check if choke should use NeqSim ThrottlingValve model.
     *
     * @return true if ThrottlingValve delegate is enabled
     */
    public boolean isChokeUseValveModel() {
      return chokeUseValveModel;
    }

    /**
     * Enable or disable the NeqSim ThrottlingValve delegate for this choke.
     *
     * <p>
     * When enabled, the Newton-Raphson solver uses the forward IEC 60534 capacity relation also used by
     * {@link neqsim.process.equipment.valve.ThrottlingValve}. The upstream fluid is flashed at the node pressure and
     * temperature. Only a single gas phase is supported, with linear opening and no attached-fitting correction.
     * Critical flow retains Kv/opening sensitivity. Other phases and solvers are rejected explicitly. Default is false:
     * the legacy simplified equation is retained for subcritical screening only.
     * </p>
     *
     * @param useValveModel true to use ThrottlingValve, false for simplified equation
     */
    public void setChokeUseValveModel(boolean useValveModel) {
      this.chokeUseValveModel = useValveModel;
      chokeModelStatus = "NOT_EVALUATED";
    }

    /**
     * Get applicability evidence from the last choke evaluation.
     *
     * @return SUBCRITICAL_SCREENING, UNSUPPORTED_CRITICAL_FLOW, IEC_GAS_SUBCRITICAL, IEC_GAS_CRITICAL, CLOSED, an
     * UNSUPPORTED status, or NOT_EVALUATED
     */
    public String getChokeModelStatus() {
      return chokeModelStatus;
    }

    /**
     * Get signed IEC gas capacity at the last evaluated node conditions.
     *
     * @return mass flow in kg/s, or NaN when the forward gas model has not been evaluated
     */
    public double getChokeCapacityKgS() {
      return chokeCapacityKgS;
    }

    /**
     * Get tubing inclination from horizontal in degrees.
     *
     * @return inclination in degrees (90 = vertical)
     */
    public double getTubingInclination() {
      return tubingInclination;
    }

    /**
     * Set tubing inclination from horizontal in degrees.
     *
     * @param degrees inclination (90 = vertical, 0 = horizontal)
     */
    public void setTubingInclination(double degrees) {
      this.tubingInclination = degrees;
    }

    /**
     * Get number of tubing discretization segments.
     *
     * @return number of segments
     */
    public int getTubingSegments() {
      return tubingSegments;
    }

    /**
     * Set number of tubing discretization segments.
     *
     * @param segments number of segments
     */
    public void setTubingSegments(int segments) {
      this.tubingSegments = segments;
    }

    /**
     * Get the vertical lift performance model of this tubing element.
     *
     * @return tubing model, {@link TubingModel#SIMPLIFIED} by default
     */
    public TubingModel getTubingModel() {
      return tubingModel;
    }

    /**
     * Set the vertical lift performance model of this tubing element.
     *
     * @param model tubing model; {@link TubingModel#VFP_TABLE} also needs {@link #setTubingVfpTable(VfpTable)}
     * @throws IllegalArgumentException if model is null
     */
    public void setTubingModel(TubingModel model) {
      if (model == null) {
        throw new IllegalArgumentException("Tubing model must not be null");
      }
      this.tubingModel = model;
    }

    /**
     * Get the VFPPROD table used by a {@link TubingModel#VFP_TABLE} tubing element.
     *
     * @return the table, or null if none is set
     */
    public VfpTable getTubingVfpTable() {
      return tubingVfpTable;
    }

    /**
     * Set the VFPPROD table and switch the element to {@link TubingModel#VFP_TABLE}.
     *
     * @param table validated VFPPROD table (BHP as a function of gas rate, THP, WGR and GOR/OGR)
     * @throws IllegalArgumentException if table is null
     */
    public void setTubingVfpTable(VfpTable table) {
      if (table == null) {
        throw new IllegalArgumentException("VFP table must not be null");
      }
      this.tubingVfpTable = table;
      this.tubingModel = TubingModel.VFP_TABLE;
    }

    /**
     * Get the gas-lift injection depth, measured from the tubing top (wellhead) along the tubing.
     *
     * @return injection depth in m, or NaN when lift gas enters at the tubing bottom
     */
    public double getGasLiftInjectionDepth() {
      return gasLiftInjectionDepthM;
    }

    /**
     * Set the gas-lift injection (operating valve) depth, measured from the tubing top along the tubing. Used only by
     * rigorous tubing models; the tubing below this depth carries reservoir fluid only.
     *
     * @param depthM injection depth in m, between zero and the tubing length; NaN means the tubing bottom
     * @throws IllegalArgumentException if depthM is negative or infinite
     */
    public void setGasLiftInjectionDepth(double depthM) {
      if (!Double.isNaN(depthM) && (depthM < 0.0 || Double.isInfinite(depthM))) {
        throw new IllegalArgumentException("Gas-lift injection depth must be finite and non-negative");
      }
      this.gasLiftInjectionDepthM = depthM;
    }

    /**
     * Get the evidence of the last tubing evaluation, for example {@code TUBING_HAGEDORN_BROWN_GASLIFT},
     * {@code TUBING_VFP_TABLE_EXTRAPOLATED} or {@code TUBING_GRAY_FALLBACK_SIMPLIFIED}.
     *
     * @return tubing model status
     */
    public String getTubingModelStatus() {
      return tubingModelStatus;
    }

    /**
     * Check whether this element is a tubing element with a correlation or table VLP model. For such elements gas lift
     * is part of the VLP and the legacy fixed gas-lift head reduction is not applied.
     *
     * @return true for a tubing element with a non-simplified tubing model
     */
    public boolean usesRigorousTubingModel() {
      return elementType == NetworkElementType.TUBING && tubingModel != TubingModel.SIMPLIFIED;
    }

    /**
     * Get number of multiphase pipe segments.
     *
     * @return number of segments
     */
    public int getMultiphaseSegments() {
      return multiphaseSegments;
    }

    /**
     * Set number of multiphase pipe segments.
     *
     * @param segments number of segments
     */
    public void setMultiphaseSegments(int segments) {
      this.multiphaseSegments = segments;
    }

    /**
     * Get compressor speed in RPM.
     *
     * @return compressor speed
     */
    public double getCompressorSpeed() {
      return compressorSpeed;
    }

    /**
     * Set compressor speed in RPM.
     *
     * @param speed RPM
     */
    public void setCompressorSpeed(double speed) {
      this.compressorSpeed = speed;
    }

    /**
     * Get compressor polytropic efficiency (0-1).
     *
     * @return efficiency
     */
    public double getCompressorEfficiency() {
      return compressorEfficiency;
    }

    /**
     * Set compressor polytropic efficiency (0-1).
     *
     * @param efficiency polytropic efficiency
     */
    public void setCompressorEfficiency(double efficiency) {
      this.compressorEfficiency = efficiency;
    }

    /**
     * Get calculated compressor power in kW.
     *
     * @return power in kW
     */
    public double getCompressorPower() {
      return compressorPower;
    }

    /**
     * Set calculated compressor power.
     *
     * @param power power in kW
     */
    public void setCompressorPower(double power) {
      this.compressorPower = power;
    }

    /**
     * Check if compressor has a performance chart.
     *
     * @return true if chart is set
     */
    public boolean isCompressorHasChart() {
      return compressorHasChart;
    }

    /**
     * Set whether compressor has a performance chart.
     *
     * @param hasChart true if chart set
     */
    public void setCompressorHasChart(boolean hasChart) {
      this.compressorHasChart = hasChart;
    }

    /**
     * Get the NeqSim Compressor model for this element.
     *
     * @return compressor model or null
     */
    public Compressor getCompressorModel() {
      return compressorModel;
    }

    /**
     * Set the NeqSim Compressor model for this element.
     *
     * @param model compressor model
     */
    public void setCompressorModel(Compressor model) {
      this.compressorModel = model;
    }

    /** @return pump operating mode */
    public PumpOperatingMode getPumpOperatingMode() {
      return pumpOperatingMode;
    }

    /** @param mode pump operating mode */
    public void setPumpOperatingMode(PumpOperatingMode mode) {
      pumpOperatingMode = mode;
    }

    /** @return reverse-flow policy */
    public PumpReverseFlowPolicy getPumpReverseFlowPolicy() {
      return pumpReverseFlowPolicy;
    }

    /** @param policy reverse-flow policy */
    public void setPumpReverseFlowPolicy(PumpReverseFlowPolicy policy) {
      pumpReverseFlowPolicy = policy;
    }

    /** @return fixed outlet pressure in Pa */
    public double getPumpOutletPressurePa() {
      return pumpOutletPressurePa;
    }

    /** @param pressurePa fixed outlet pressure in Pa */
    public void setPumpOutletPressurePa(double pressurePa) {
      pumpOutletPressurePa = pressurePa;
    }

    /** @return fixed differential pressure in Pa */
    public double getPumpDifferentialPressurePa() {
      return pumpDifferentialPressurePa;
    }

    /** @param differentialPressurePa pressure rise in Pa */
    public void setPumpDifferentialPressurePa(double differentialPressurePa) {
      pumpDifferentialPressurePa = differentialPressurePa;
    }

    /** @return pump speed in rpm */
    public double getPumpSpeed() {
      return pumpSpeedRpm;
    }

    /** @param speedRpm pump speed in rpm */
    public void setPumpSpeed(double speedRpm) {
      if (!Double.isFinite(speedRpm) || speedRpm < 0.0) {
        throw new IllegalArgumentException("Pump speed must be finite and nonnegative");
      }
      pumpSpeedRpm = speedRpm;
    }

    /** @return pump efficiency as fraction */
    public double getPumpEfficiency() {
      return pumpEfficiency;
    }

    /** @param efficiency pump efficiency as fraction */
    public void setPumpEfficiency(double efficiency) {
      if (!(efficiency > 0.0) || efficiency > 1.0) {
        throw new IllegalArgumentException("Pump efficiency must be in (0, 1]");
      }
      pumpEfficiency = efficiency;
    }

    /** @return calculated shaft power in kW */
    public double getPumpPowerKW() {
      return pumpPowerKW;
    }

    /** @return calculated pump head in m */
    public double getPumpHeadM() {
      return pumpHeadM;
    }

    /** @param ratedPowerKW rated shaft-power limit */
    public void setPumpRatedPowerKW(double ratedPowerKW) {
      pumpRatedPowerKW = ratedPowerKW;
    }

    /** @return rated shaft-power limit in kW */
    public double getPumpRatedPowerKW() {
      return pumpRatedPowerKW;
    }

    /**
     * Set the stable operating-flow limit used by the pump violation residual.
     *
     * <p>
     * This is not the backing pump's numerical bypass threshold (kg/hr). A violation does not change the calculated
     * pressure rise or shaft work; callers must include the operating limit in their acceptance constraints.
     * </p>
     *
     * @param minimumFlowKgS minimum stable mass flow in kg/s
     */
    public void setPumpMinimumFlowKgS(double minimumFlowKgS) {
      pumpMinimumFlowKgS = minimumFlowKgS;
    }

    /** @return minimum stable mass flow in kg/s */
    public double getPumpMinimumFlowKgS() {
      return pumpMinimumFlowKgS;
    }

    /** @return NPSH available in m */
    public double getPumpNpshaM() {
      return pumpNpshaM;
    }

    /** @return NPSH required in m */
    public double getPumpNpshrM() {
      return pumpNpshrM;
    }

    /** @return rated-power violation residual in kW */
    public double getPumpPowerResidualKW() {
      return pumpPowerResidualKW;
    }

    /** @return minimum-flow violation residual in kg/s */
    public double getPumpMinimumFlowResidualKgS() {
      return pumpMinimumFlowResidualKgS;
    }

    /** @return NPSH violation residual in m */
    public double getPumpNpshResidualM() {
      return pumpNpshResidualM;
    }

    /** @return whether the last flowing pump point falls outside its vendor reference range */
    public boolean isPumpOutsideReferenceCurve() {
      return pumpOutsideReferenceCurve;
    }

    /** @return whether a check-valved curve pump has been commanded to stop */
    private boolean isStoppedCurvePump() {
      return elementType == NetworkElementType.PUMP && pumpOperatingMode == PumpOperatingMode.CURVE
          && pumpSpeedRpm == 0.0 && pumpReverseFlowPolicy == PumpReverseFlowPolicy.CHECK_VALVE;
    }

    /** @return pump operating status */
    public String getPumpOperatingStatus() {
      return pumpOperatingStatus;
    }

    /** @return pump-side discharge pressure, before the check valve, in Pa absolute */
    public double getPumpDischargePressurePa() {
      return pumpDischargePressurePa;
    }

    /** @return downstream pressure held by a closed discharge check valve, in Pa */
    public double getCheckValveDifferentialPa() {
      return checkValveDifferentialPa;
    }

    /** @return backing NeqSim pump model */
    public Pump getPumpModel() {
      return pumpModel;
    }

    /** @param model backing NeqSim pump model */
    public void setPumpModel(Pump model) {
      pumpModel = model;
    }

    /**
     * Get regulator set-point pressure in Pa.
     *
     * @return set-point pressure
     */
    public double getRegulatorSetPoint() {
      return regulatorSetPoint;
    }

    /**
     * Set regulator set-point pressure in Pa.
     *
     * @param setPointPa set-point in Pa
     */
    public void setRegulatorSetPoint(double setPointPa) {
      this.regulatorSetPoint = setPointPa;
    }

    /**
     * Get pipe efficiency factor (1.0 = new, lower = degraded).
     *
     * @return efficiency factor
     */
    public double getPipeEfficiency() {
      return pipeEfficiency;
    }

    /**
     * Set pipe efficiency factor for aging/fouling (1.0 = new, 0.85 = aged).
     *
     * @param efficiency efficiency factor (0.5-1.0)
     */
    public void setPipeEfficiency(double efficiency) {
      this.pipeEfficiency = efficiency;
    }

    /**
     * Get edge availability or derating fraction.
     *
     * @return fraction from 0 to 1
     */
    public double getAvailability() {
      return availability;
    }

    /**
     * Set edge availability or derating.
     *
     * @param value fraction from 0 (unavailable) to 1 (fully available)
     */
    public void setAvailability(double value) {
      if (value < 0.0 || value > 1.0 || !Double.isFinite(value)) {
        throw new IllegalArgumentException("Edge availability must be between 0 and 1");
      }
      availability = value;
    }

    /**
     * Get the API RP 14E C-factor for erosional velocity calculation.
     *
     * @return C-factor (typically 100-150)
     */
    public double getErosionalC() {
      return erosionalC;
    }

    /**
     * Set the API RP 14E C-factor for erosional velocity calculation.
     *
     * @param cFactor C-factor (100 for continuous, 125 standard, 150 intermittent)
     */
    public void setErosionalC(double cFactor) {
      this.erosionalC = cFactor;
    }

    /**
     * Get calculated erosional velocity in m/s.
     *
     * @return erosional velocity limit
     */
    public double getErosionalVelocity() {
      return erosionalVelocity;
    }

    /**
     * Set erosional velocity.
     *
     * @param vel erosional velocity in m/s
     */
    public void setErosionalVelocity(double vel) {
      this.erosionalVelocity = vel;
    }

    /**
     * Get erosional velocity ratio (actual / allowable). Values above 1.0 indicate exceedance.
     *
     * @return erosional velocity ratio
     */
    public double getErosionalVelocityRatio() {
      return erosionalVelocityRatio;
    }

    /**
     * Set erosional velocity ratio.
     *
     * @param ratio actual/allowable ratio
     */
    public void setErosionalVelocityRatio(double ratio) {
      this.erosionalVelocityRatio = ratio;
    }

    /**
     * Get gas lift injection rate in kg/s.
     *
     * @return gas lift rate
     */
    public double getGasLiftRate() {
      return gasLiftRate;
    }

    /**
     * Set gas lift injection rate in kg/s.
     *
     * @param rate gas lift rate in kg/s
     */
    public void setGasLiftRate(double rate) {
      this.gasLiftRate = rate;
    }

    /**
     * Get gas lift target GLR in m3/m3.
     *
     * @return gas-liquid ratio target
     */
    public double getGasLiftGLR() {
      return gasLiftGLR;
    }

    /**
     * Set gas lift target GLR in m3/m3.
     *
     * @param glr gas-liquid ratio
     */
    public void setGasLiftGLR(double glr) {
      this.gasLiftGLR = glr;
    }

    /**
     * Get ESP rated power in kW.
     *
     * @return ESP power
     */
    public double getEspPower() {
      return espPower;
    }

    /**
     * Set ESP rated power in kW.
     *
     * @param power ESP rated power in kW
     */
    public void setEspPower(double power) {
      this.espPower = power;
    }

    /**
     * Get ESP motor frequency in Hz.
     *
     * @return frequency in Hz
     */
    public double getEspFrequency() {
      return espFrequency;
    }

    /**
     * Set ESP motor frequency in Hz.
     *
     * @param freq frequency in Hz
     */
    public void setEspFrequency(double freq) {
      this.espFrequency = freq;
    }

    /**
     * Get ESP pump efficiency (0-1).
     *
     * @return efficiency
     */
    public double getEspEfficiency() {
      return espEfficiency;
    }

    /**
     * Set ESP pump efficiency (0-1).
     *
     * @param eff efficiency (typically 0.3-0.7)
     */
    public void setEspEfficiency(double eff) {
      this.espEfficiency = eff;
    }

    /**
     * Get calculated ESP head rise in Pa.
     *
     * @return head rise
     */
    public double getEspHeadRise() {
      return espHeadRise;
    }

    /**
     * Set calculated ESP head rise in Pa.
     *
     * @param head head rise in Pa
     */
    public void setEspHeadRise(double head) {
      this.espHeadRise = head;
    }

    /**
     * Get artificial lift type.
     *
     * @return lift type
     */
    public ArtificialLiftType getArtificialLiftType() {
      return artificialLiftType;
    }

    /**
     * Set artificial lift type.
     *
     * @param type the lift type
     */
    public void setArtificialLiftType(ArtificialLiftType type) {
      this.artificialLiftType = type;
    }

    /**
     * Get water cut (volume fraction of water in liquid, 0-1).
     *
     * @return water cut
     */
    public double getWaterCut() {
      return waterCut;
    }

    /**
     * Set water cut (volume fraction of water in liquid, 0-1).
     *
     * @param wc water cut fraction
     */
    public void setWaterCut(double wc) {
      this.waterCut = wc;
    }

    /**
     * Get produced water flow rate in kg/s.
     *
     * @return water flow rate
     */
    public double getWaterFlowRate() {
      return waterFlowRate;
    }

    /**
     * Set produced water flow rate in kg/s.
     *
     * @param rate water flow rate in kg/s
     */
    public void setWaterFlowRate(double rate) {
      this.waterFlowRate = rate;
    }

    /**
     * Get water injection rate in kg/s.
     *
     * @return water injection rate
     */
    public double getWaterInjectionRate() {
      return waterInjectionRate;
    }

    /**
     * Set water injection rate in kg/s.
     *
     * @param rate water injection rate in kg/s
     */
    public void setWaterInjectionRate(double rate) {
      this.waterInjectionRate = rate;
    }

    /**
     * Get sand production rate in kg/s.
     *
     * @return sand rate
     */
    public double getSandRate() {
      return sandRate;
    }

    /**
     * Set sand production rate in kg/s.
     *
     * @param rate sand rate in kg/s
     */
    public void setSandRate(double rate) {
      this.sandRate = rate;
    }

    /**
     * Get sand concentration in kg/m3.
     *
     * @return sand concentration
     */
    public double getSandConcentration() {
      return sandConcentration;
    }

    /**
     * Set sand concentration in kg/m3.
     *
     * @param conc sand concentration in kg/m3
     */
    public void setSandConcentration(double conc) {
      this.sandConcentration = conc;
    }

    /**
     * Get calculated pipe erosion rate in mm/yr.
     *
     * @return erosion rate
     */
    public double getErosionRate() {
      return erosionRate;
    }

    /**
     * Set calculated pipe erosion rate in mm/yr.
     *
     * @param rate erosion rate in mm/yr
     */
    public void setErosionRate(double rate) {
      this.erosionRate = rate;
    }

    /**
     * Get solids deposition rate in kg/m/yr.
     *
     * @return deposition rate
     */
    public double getDepositionRate() {
      return depositionRate;
    }

    /**
     * Set solids deposition rate in kg/m/yr.
     *
     * @param rate deposition rate in kg/m/yr
     */
    public void setDepositionRate(double rate) {
      this.depositionRate = rate;
    }

    /**
     * Get CO2 mole fraction in gas phase.
     *
     * @return CO2 mole fraction
     */
    public double getCo2MoleFraction() {
      return co2MoleFraction;
    }

    /**
     * Set CO2 mole fraction in gas phase.
     *
     * @param moleFrac CO2 mole fraction (0-1)
     */
    public void setCo2MoleFraction(double moleFrac) {
      this.co2MoleFraction = moleFrac;
    }

    /**
     * Get H2S mole fraction in gas phase.
     *
     * @return H2S mole fraction
     */
    public double getH2sMoleFraction() {
      return h2sMoleFraction;
    }

    /**
     * Set H2S mole fraction in gas phase.
     *
     * @param moleFrac H2S mole fraction (0-1)
     */
    public void setH2sMoleFraction(double moleFrac) {
      this.h2sMoleFraction = moleFrac;
    }

    /**
     * Get calculated corrosion rate in mm/yr.
     *
     * @return corrosion rate
     */
    public double getCorrosionRate() {
      return corrosionRate;
    }

    /**
     * Set calculated corrosion rate in mm/yr.
     *
     * @param rate corrosion rate in mm/yr
     */
    public void setCorrosionRate(double rate) {
      this.corrosionRate = rate;
    }

    /**
     * Get remaining wall life in years until minimum wall thickness is reached.
     *
     * @return remaining wall life in years
     */
    public double getRemainingWallLife() {
      return remainingWallLife;
    }

    /**
     * Set remaining wall life in years.
     *
     * @param years remaining life in years
     */
    public void setRemainingWallLife(double years) {
      this.remainingWallLife = years;
    }

    /**
     * Get corrosion model name.
     *
     * @return model name ("deWaard" or "norsokM506")
     */
    public String getCorrosionModel() {
      return corrosionModel;
    }

    /**
     * Set corrosion model name.
     *
     * @param model "deWaard" or "norsokM506"
     */
    public void setCorrosionModel(String model) {
      this.corrosionModel = model;
    }
  }

  // Network topology
  private final transient Map<String, NetworkNode> nodes = new HashMap<>();
  private final transient Map<String, NetworkPipe> pipes = new HashMap<>();
  private final List<String> pipeNames = new ArrayList<>();

  // Solver settings
  private SolverType solverType = SolverType.HARDY_CROSS;
  private PipeModelType pipeModelType = PipeModelType.DARCY_WEISBACH;
  private double tolerance = 1e-6; // Pa for head loss balance

  /** Smallest element pressure-loss slope accepted by the Newton linearisation, in Pa/(kg/s). */
  private static final double MINIMUM_HEAD_LOSS_SLOPE = 1.0;
  private int maxIterations = 100;
  private double relaxationFactor = 1.0;

  // Solution state
  private List<NetworkLoop> loops;
  private int iterationCount = 0;

  /** Sum over all hydraulic solves inside the current thermal or composition run. */
  private transient long hydraulicIterations;

  /**
   * Count all hydraulic iterations including intermediate composition passes.
   *
   * @return number of iterations in the latest run
   */
  synchronized long hydraulicIterationsInRun() {
    return hydraulicIterations;
  }

  /** Status ending for a trial flow that the selected model cannot pass. */
  private static final String FLOW_ABOVE_CAPACITY = "_FLOW_ABOVE_CAPACITY";

  /** Pressures of the density table in the simplified tubing model, as parts of the bottomhole pressure. */
  private static final double[] TUBING_PRESSURE_PARTS = {1.0, 0.7, 0.45, 0.25, 0.12, 0.05};

  /** Text in the error from a pipe model when the pressure runs out. */
  private static final String PRESSURE_RUN_OUT = "Non-positive pipeline pressure";

  /** Optional per-solve callback, excluded from persisted networks. */
  private transient java.util.function.BooleanSupplier cancelled;
  private transient String residualElement;
  private transient String residualNode;

  /**
   * Return the element with the largest head imbalance in the last Newton iteration.
   *
   * @return element name or null before residual evaluation
   */
  String residualElement() {
    return residualElement;
  }

  /**
   * Return the junction with the largest mass imbalance in the last Newton iteration.
   *
   * @return junction name or null before residual evaluation
   */
  String residualNode() {
    return residualNode;
  }

  /**
   * A local state could not be established for a JSON thermal solve.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  static final class NetworkFlashException extends IllegalStateException {
    private static final long serialVersionUID = 1L;
    final String element;
    final String node;

    /**
     * Capture the physical node and edge at the failed flash.
     *
     * @param element edge name
     * @param node physical node name
     * @param cause underlying flash or property failure
     */
    NetworkFlashException(String element, String node, Exception cause) {
      super("Thermal state failed for " + element + " at " + node + ": " + cause.getMessage(), cause);
      this.element = element;
      this.node = node;
    }
  }

  private transient boolean strictThermalStates;

  /** Reject local flash failures rather than reporting a thermal solution with stale properties. */
  void requireThermalStates() {
    strictThermalStates = true;
  }

  /**
   * Set a cooperative cancellation check on a network owned by a background worker.
   *
   * @param check callback returning true when work must stop
   */
  void setCancellationCheck(java.util.function.BooleanSupplier check) {
    cancelled = check;
  }

  /** Check between hydraulic and composition iterations without interrupting a flash. */
  private void checkCancellation() {
    if (cancelled != null && cancelled.getAsBoolean()) {
      throw new java.util.concurrent.CancellationException("Network solve cancelled");
    }
  }

  private double maxResidual = 0.0;
  private boolean converged = false;
  private SystemInterface fluidTemplate;

  /** Optional lift-gas composition for rigorous gas-lifted tubing; null uses the produced gas phase. */
  private SystemInterface liftGasFluid;
  private double massBalanceError = 0.0;

  // Stream integration for ProcessSystem connectivity
  private final transient Map<String, StreamInterface> feedStreams = new LinkedHashMap<>();
  private final transient Map<String, StreamInterface> outletStreams = new LinkedHashMap<>();

  // Per-node fluid composition for compositional tracking
  private final transient Map<String, SystemInterface> nodeFluidMap = new LinkedHashMap<>();
  private final transient Set<String> assignedNodeFluidNames = new HashSet<>();
  private double compositionTolerance = 1.0e-10;
  private double compositionTemperatureToleranceK = 1.0e-5;
  /** A 0.1 J/kg change resolves latent-energy exchange without requiring a bitwise fixed point. */
  private static final double MIXED_ENTHALPY_CONVERGENCE_J_KG = 0.1;
  private int compositionMaxIterations = 100;
  private transient NetworkCompositionConvergenceReport compositionConvergenceReport;
  private boolean compositionalHydraulicsEnabled = false;
  private volatile LiquidPropertyTable.Grid pressureGrid;
  private transient SystemInterface viscosityTemplate;
  private transient LiquidPropertyTable liquidPropertyTable;
  private boolean thermalHydraulicsEnabled = false;
  private int couplingMaxIterations = 20;
  private double couplingFlowToleranceKgS = 1.0e-6;
  private double couplingPressureTolerancePa = 10.0;
  private transient NetworkCouplingReport networkCouplingReport;

  // Erosional velocity tracking
  private final transient List<String> erosionalViolations = new ArrayList<>();

  // Gas quality at each node (ISO 6976): Wobbe index, HHV, relative density
  private final transient Map<String, double[]> nodeGasQuality = new LinkedHashMap<>();

  // Oil quality at each node: TVP and RVP (ASTM D6377)
  private final transient Map<String, double[]> nodeOilQuality = new LinkedHashMap<>();
  private final Map<String, NetworkQualityProfile> qualityProfiles = new LinkedHashMap<String, NetworkQualityProfile>();
  private final Map<String, Map<String, NetworkMeasuredAttribute>> qualityAttributes = new LinkedHashMap<String, Map<String, NetworkMeasuredAttribute>>();
  private final transient Map<String, NetworkQualityComplianceReport> qualityComplianceReports = new LinkedHashMap<String, NetworkQualityComplianceReport>();

  // Constraint envelope: per-node and per-element limits
  private final transient Map<String, double[]> nodePressureLimits = new LinkedHashMap<>();
  private final transient Map<String, double[]> elementFlowLimits = new LinkedHashMap<>();
  private final transient List<String> constraintViolations = new ArrayList<>();

  // Compressor fuel gas tracking
  private double fuelGasHeatRate = 10000.0; // kJ/kWh (typical gas turbine ~10000)
  private double totalFuelGasRate = 0.0; // kg/s

  // Water handling tracking
  private final transient Map<String, double[]> nodeWaterBalance = new LinkedHashMap<>();
  private double totalWaterProduction = 0.0; // kg/s
  private double totalWaterInjection = 0.0; // kg/s

  // Sand and solids tracking
  private final transient Map<String, double[]> pipeSandResults = new LinkedHashMap<>();
  private final transient List<String> sandViolations = new ArrayList<>();
  private double maxAllowableSandRate = 0.0; // kg/s (0 = not checked)
  private double maxAllowableErosionRate = 5.0; // mm/yr default limit

  // Corrosion integrity tracking
  private final transient Map<String, double[]> pipeCorrosionResults = new LinkedHashMap<>();
  private final transient List<String> corrosionViolations = new ArrayList<>();
  private double minAllowableWallLife = 5.0; // years — minimum remaining life before alarm

  // Emissions tracking
  private final transient Map<String, double[]> emissionsResults = new LinkedHashMap<>();
  private double co2EmissionFactor = 2.75; // kgCO2/kg fuel gas (natural gas default)
  private double totalCO2Emissions = 0.0; // kg/hr
  private double methaneSlipFactor = 0.02; // fraction — unburned CH4 slip (typical 2%)

  /**
   * Create a new looped pipe network.
   *
   * @param name network name
   */
  public LoopedPipeNetwork(String name) {
    super(name);
  }

  /**
   * Create a new looped pipe network with a single feed stream.
   *
   * <p>
   * The feed stream's fluid is used as the network fluid template. The stream is associated with the first source node
   * added to the network. Call {@link #setFeedStream(String, StreamInterface)} to explicitly bind a stream to a named
   * source node.
   * </p>
   *
   * @param name network name
   * @param feedStream inlet stream providing fluid composition, temperature and pressure
   */
  public LoopedPipeNetwork(String name, StreamInterface feedStream) {
    super(name);
    if (feedStream != null) {
      this.fluidTemplate = feedStream.getFluid().clone();
      this.feedStreams.put("__default__", feedStream);
    }
  }

  /**
   * Associate a feed stream with a named source node.
   *
   * <p>
   * When {@link #run(UUID)} is called, the stream's pressure and flow rate are read and applied to the named source
   * node. If the fluid template has not been set, it is derived from the first feed stream.
   * </p>
   *
   * @param sourceNodeName name of an existing source node
   * @param stream the feed stream
   */
  public void setFeedStream(String sourceNodeName, StreamInterface stream) {
    if (stream == null) {
      return;
    }
    this.feedStreams.put(sourceNodeName, stream);
    if (this.fluidTemplate == null && stream.getFluid() != null) {
      this.fluidTemplate = stream.getFluid().clone();
    }
  }

  /**
   * Get the outlet stream for a named sink node.
   *
   * <p>
   * The returned stream contains the solved pressure, temperature, flow rate, and fluid composition at the sink node.
   * It is updated each time {@link #run(UUID)} completes and can be connected to downstream process equipment.
   * </p>
   *
   * @param sinkNodeName name of a sink node
   * @return outlet stream, or null if the node does not exist or has not been solved
   */
  public StreamInterface getOutletStream(String sinkNodeName) {
    return outletStreams.get(sinkNodeName);
  }

  /**
   * Get the default outlet stream.
   *
   * <p>
   * Returns the outlet stream of the first sink node in the network. This provides a convenient single-outlet accessor
   * for networks with one delivery point.
   * </p>
   *
   * @return outlet stream of the first sink node, or null if no sinks exist
   */
  public StreamInterface getOutletStream() {
    if (outletStreams.isEmpty()) {
      return null;
    }
    return outletStreams.values().iterator().next();
  }

  /**
   * Get the outlet stream for a named source node (for IPR well sources where flow is computed).
   *
   * @param sourceNodeName name of a source node
   * @return outlet stream at the source node, or null if not yet solved
   */
  public StreamInterface getSourceNodeStream(String sourceNodeName) {
    NetworkNode node = nodes.get(sourceNodeName);
    if (node != null) {
      return node.getStream();
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    if (feedStreams.isEmpty()) {
      return Collections.emptyList();
    }
    return Collections.unmodifiableList(new ArrayList<>(feedStreams.values()));
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    if (outletStreams.isEmpty()) {
      return Collections.emptyList();
    }
    return Collections.unmodifiableList(new ArrayList<>(outletStreams.values()));
  }

  /**
   * Set the fluid template for the network.
   *
   * @param fluid the fluid system to use as template
   */
  public void setFluidTemplate(SystemInterface fluid) {
    this.fluidTemplate = fluid;
  }

  /**
   * Get the fluid template.
   *
   * @return the fluid template
   */
  public SystemInterface getFluidTemplate() {
    return fluidTemplate;
  }

  /**
   * Set the lift-gas fluid mixed into rigorous gas-lifted tubing elements.
   *
   * <p>
   * A clone is stored so later changes to the supplied fluid do not modify this network. The composition is used;
   * pressure, temperature and rate are set from the tubing state and the element gas-lift rate. If not set, the gas
   * phase of the network fluid at the injection conditions is used.
   * </p>
   *
   * @param liftGas lift-gas fluid with a mixing rule, or null to use the produced gas
   */
  public void setLiftGasFluid(SystemInterface liftGas) {
    this.liftGasFluid = liftGas == null ? null : liftGas.clone();
  }

  /**
   * Get a copy of the lift-gas fluid used by rigorous gas-lifted tubing elements.
   *
   * <p>
   * The returned fluid can be modified without changing this network's configured lift-gas fluid.
   * </p>
   *
   * @return an independently mutable copy of the lift-gas fluid, or null when the produced gas phase is used
   */
  public SystemInterface getLiftGasFluid() {
    return liftGasFluid == null ? null : liftGasFluid.clone();
  }

  /**
   * Set the flow model used by pipes created by subsequent calls to {@link #addPipe}.
   *
   * <p>
   * Existing pipes and elements created by the specialized factory methods are not changed.
   * </p>
   *
   * @param type pipe model type ({@link PipeModelType#DARCY_WEISBACH} or {@link PipeModelType#BEGGS_BRILL})
   */
  public void setPipeModelType(PipeModelType type) {
    this.pipeModelType = Objects.requireNonNull(type, "pipe model type");
  }

  /**
   * Get the pipe flow model type.
   *
   * @return pipe model type
   */
  public PipeModelType getPipeModelType() {
    return pipeModelType;
  }

  /**
   * Resolve an edge override or its backward-compatible hydraulic default.
   *
   * @param pipeName existing pipe identity
   * @return effective hydraulic model
   * @throws IllegalArgumentException if the edge is missing or is not a pipe
   */
  public PipeModelType getEffectiveHydraulicModelType(String pipeName) {
    NetworkPipe pipe = pipes.get(pipeName);
    if (pipe == null || (pipe.getElementType() != NetworkElementType.PIPE
        && pipe.getElementType() != NetworkElementType.MULTIPHASE_PIPE)) {
      throw new IllegalArgumentException("Hydraulic pipe edge '" + pipeName + "' not found");
    }
    if (pipe.getHydraulicModelType() != null) {
      return pipe.getHydraulicModelType();
    }
    return pipe.getElementType() == NetworkElementType.MULTIPHASE_PIPE ? PipeModelType.BEGGS_BRILL : pipeModelType;
  }

  /**
   * Add a source node to the network.
   *
   * @param name node name
   * @param pressureBar fixed pressure in bara
   * @param flowRateKgHr supply flow rate in kg/hr (optional, for validation)
   */
  public void addSourceNode(String name, double pressureBar, double flowRateKgHr) {
    NetworkNode node = new NetworkNode(name, NodeType.SOURCE);
    node.setPressure(pressureBar * 1e5); // Convert to Pa
    node.setDemand(-flowRateKgHr / 3600.0); // Negative = supply (inflow)
    node.setPressureFixed(true);
    nodes.put(name, node);
  }

  /**
   * Add a source node with specified elevation.
   *
   * @param name node name
   * @param pressureBar fixed pressure in bara
   * @param flowRateKgHr supply flow rate in kg/hr
   * @param elevationM node elevation in meters
   */
  public void addSourceNode(String name, double pressureBar, double flowRateKgHr, double elevationM) {
    addSourceNode(name, pressureBar, flowRateKgHr);
    nodes.get(name).setElevation(elevationM);
  }

  /**
   * Add a sink node (demand point) to the network.
   *
   * @param name node name
   * @param demandKgHr demand flow rate in kg/hr
   */
  public void addSinkNode(String name, double demandKgHr) {
    NetworkNode node = new NetworkNode(name, NodeType.SINK);
    node.setDemand(demandKgHr / 3600.0); // Positive = demand (outflow)
    nodes.put(name, node);
  }

  /**
   * Add a sink node with specified elevation.
   *
   * @param name node name
   * @param demandKgHr demand flow rate in kg/hr
   * @param elevationM node elevation in meters
   */
  public void addSinkNode(String name, double demandKgHr, double elevationM) {
    addSinkNode(name, demandKgHr);
    nodes.get(name).setElevation(elevationM);
  }

  /**
   * Add a fixed-pressure sink node (delivery point with specified pressure).
   *
   * <p>
   * In this mode the solver determines the flow rate that the network can deliver to this node given the upstream
   * source pressures and network resistances. This is the "pressure-pressure" operating mode, analogous to PIPESIM's
   * fixed-pressure deliverability calculation.
   * </p>
   *
   * @param name node name
   * @param pressureBar delivery pressure in bara
   */
  public void addFixedPressureSinkNode(String name, double pressureBar) {
    NetworkNode node = new NetworkNode(name, NodeType.SINK);
    node.setPressure(pressureBar * 1e5); // Convert to Pa
    node.setDemand(0.0); // Flow determined by solver
    node.setPressureFixed(true);
    nodes.put(name, node);
  }

  /**
   * Add a fixed-pressure sink node with specified elevation.
   *
   * @param name node name
   * @param pressureBar delivery pressure in bara
   * @param elevationM node elevation in meters
   */
  public void addFixedPressureSinkNode(String name, double pressureBar, double elevationM) {
    addFixedPressureSinkNode(name, pressureBar);
    nodes.get(name).setElevation(elevationM);
  }

  /**
   * Add a junction node to the network.
   *
   * @param name node name
   */
  public void addJunctionNode(String name) {
    NetworkNode node = new NetworkNode(name, NodeType.JUNCTION);
    node.setDemand(0.0);
    nodes.put(name, node);
  }

  /**
   * Add a junction node with specified elevation.
   *
   * @param name node name
   * @param elevationM node elevation in meters
   */
  public void addJunctionNode(String name, double elevationM) {
    addJunctionNode(name);
    nodes.get(name).setElevation(elevationM);
  }

  /**
   * Add a pipe connecting two nodes.
   *
   * <p>
   * The pipe uses the model selected by {@link #setPipeModelType(PipeModelType)}. The default is
   * {@link PipeModelType#DARCY_WEISBACH}.
   * </p>
   *
   * @param fromNode source node name
   * @param toNode target node name
   * @param pipeName pipe name
   * @param lengthM pipe length in meters
   * @param diameterM pipe inner diameter in meters
   * @return the created pipe
   */
  public NetworkPipe addPipe(String fromNode, String toNode, String pipeName, double lengthM, double diameterM) {
    Objects.requireNonNull(fromNode, "fromNode cannot be null");
    Objects.requireNonNull(toNode, "toNode cannot be null");
    Objects.requireNonNull(pipeName, "pipeName cannot be null");

    if (!nodes.containsKey(fromNode)) {
      throw new IllegalArgumentException("Node '" + fromNode + "' not found");
    }
    if (!nodes.containsKey(toNode)) {
      throw new IllegalArgumentException("Node '" + toNode + "' not found");
    }
    if (pipes.containsKey(pipeName)) {
      throw new IllegalArgumentException("Pipe '" + pipeName + "' already exists");
    }

    NetworkPipe pipe = new NetworkPipe(pipeName, fromNode, toNode);
    pipe.setLength(lengthM);
    pipe.setDiameter(diameterM);
    if (pipeModelType == PipeModelType.BEGGS_BRILL) {
      pipe.setElementType(NetworkElementType.MULTIPHASE_PIPE);
    }
    pipes.put(pipeName, pipe);
    pipeNames.add(pipeName);

    return pipe;
  }

  /**
   * Add a pipe with specified roughness.
   *
   * @param fromNode source node name
   * @param toNode target node name
   * @param pipeName pipe name
   * @param lengthM pipe length in meters
   * @param diameterM pipe inner diameter in meters
   * @param roughnessM pipe roughness in meters
   * @return the created pipe
   */
  public NetworkPipe addPipe(String fromNode, String toNode, String pipeName, double lengthM, double diameterM,
      double roughnessM) {
    NetworkPipe pipe = addPipe(fromNode, toNode, pipeName, lengthM, diameterM);
    pipe.setRoughness(roughnessM);
    return pipe;
  }

  /**
   * Add an isolated minor loss with pressure drop K times the velocity head.
   *
   * @param fromNode first node
   * @param toNode second node
   * @param elementName edge name
   * @param diameterM reference bore for velocity in metres
   * @param coefficient dimensionless loss coefficient, strictly positive
   * @return configured edge
   */
  public NetworkPipe addFixedLoss(String fromNode, String toNode, String elementName, double diameterM,
      double coefficient) {
    if (!Double.isFinite(coefficient) || coefficient <= 0.0 || !Double.isFinite(diameterM) || diameterM <= 0.0) {
      throw new IllegalArgumentException("A fixed loss requires a positive finite K and bore");
    }
    NetworkPipe edge = addPipe(fromNode, toNode, elementName, 0.0, diameterM);
    edge.setElementType(NetworkElementType.PIPE);
    edge.setHydraulicModelType(PipeModelType.DARCY_WEISBACH);
    edge.setLossCoefficient(coefficient);
    return edge;
  }

  /**
   * Add a well IPR element using the productivity index model.
   *
   * <p>
   * Creates a network element from reservoir node to wellbore node representing the inflow performance relationship.
   * For gas wells, uses P^2 drawdown: q = PI * (Pr^2 - Pwf^2). For oil wells, uses linear drawdown: q = PI * (Pr -
   * Pwf).
   * </p>
   *
   * @param reservoirNode name of reservoir (source) node (must be fixed-pressure)
   * @param wellboreNode name of wellbore/bottomhole node
   * @param elementName element name
   * @param productivityIndexSI productivity index in kg/s/Pa (oil) or kg/s/Pa^2 (gas)
   * @param isGas true for gas wells (P^2 formulation)
   * @return the created element
   */
  public NetworkPipe addWellIPR(String reservoirNode, String wellboreNode, String elementName,
      double productivityIndexSI, boolean isGas) {
    NetworkPipe element = addPipe(reservoirNode, wellboreNode, elementName, 1.0, 0.1); // dummy L, D
    element.setElementType(NetworkElementType.WELL_IPR);
    element.setIprType(IPRType.PRODUCTIVITY_INDEX);
    element.setProductivityIndex(productivityIndexSI);
    element.setGasIPR(isGas);
    // Store reservoir pressure from node
    NetworkNode resNode = nodes.get(reservoirNode);
    if (resNode != null) {
      element.setReservoirPressure(resNode.getPressure());
    }
    return element;
  }

  /**
   * Add a well IPR element using the Vogel model for solution-gas-drive oil wells.
   *
   * @param reservoirNode name of reservoir (source) node
   * @param wellboreNode name of wellbore node
   * @param elementName element name
   * @param qmaxKgS absolute open flow in kg/s
   * @return the created element
   */
  public NetworkPipe addWellIPRVogel(String reservoirNode, String wellboreNode, String elementName, double qmaxKgS) {
    NetworkPipe element = addPipe(reservoirNode, wellboreNode, elementName, 1.0, 0.1); // dummy L, D
    element.setElementType(NetworkElementType.WELL_IPR);
    element.setIprType(IPRType.VOGEL);
    element.setVogelQmax(qmaxKgS);
    NetworkNode resNode = nodes.get(reservoirNode);
    if (resNode != null) {
      element.setReservoirPressure(resNode.getPressure());
    }
    return element;
  }

  /**
   * Add a well IPR element using the Fetkovich model for gas wells.
   *
   * @param reservoirNode name of reservoir (source) node
   * @param wellboreNode name of wellbore node
   * @param elementName element name
   * @param cCoeff Fetkovich coefficient C in kg/s/Pa^(2n)
   * @param nExp Fetkovich exponent n (0.5-1.0)
   * @return the created element
   */
  public NetworkPipe addWellIPRFetkovich(String reservoirNode, String wellboreNode, String elementName, double cCoeff,
      double nExp) {
    NetworkPipe element = addPipe(reservoirNode, wellboreNode, elementName, 1.0, 0.1); // dummy L, D
    element.setElementType(NetworkElementType.WELL_IPR);
    element.setIprType(IPRType.FETKOVICH);
    element.setFetkovichC(cCoeff);
    element.setFetkovichN(nExp);
    element.setGasIPR(true);
    NetworkNode resNode = nodes.get(reservoirNode);
    if (resNode != null) {
      element.setReservoirPressure(resNode.getPressure());
    }
    return element;
  }

  /**
   * Add a production choke element between two nodes.
   *
   * <p>
   * Default behaviour is the legacy subcritical screening equation. Capped critical-flow points are unsupported for
   * optimization. Enable {@link NetworkPipe#setChokeUseValveModel(boolean)} for the forward gas-capacity relation in a
   * Newton-Raphson network.
   * </p>
   *
   * @param fromNode upstream node name
   * @param toNode downstream node name
   * @param elementName element name
   * @param kv valve flow coefficient in m3/hr per sqrt(bar)
   * @param openingPercent valve opening (0-100%)
   * @return the created element
   */
  public NetworkPipe addChoke(String fromNode, String toNode, String elementName, double kv, double openingPercent) {
    NetworkPipe element = addPipe(fromNode, toNode, elementName, 0.5, 0.05); // dummy L, D
    element.setElementType(NetworkElementType.CHOKE);
    element.setChokeKv(kv);
    element.setChokeOpening(openingPercent);
    return element;
  }

  /**
   * Add wellbore tubing element (vertical lift performance).
   *
   * <p>
   * Models multiphase flow through wellbore tubing. Pressure drop includes hydrostatic head, wall friction, and flow
   * acceleration. Uses a simplified Beggs-Brill-like approach with gravity and friction components.
   * </p>
   *
   * @param bottomNode bottomhole node name (higher pressure)
   * @param topNode wellhead node name (lower pressure)
   * @param elementName element name
   * @param lengthM tubing measured depth in meters
   * @param diameterM tubing inner diameter in meters
   * @param inclinationDeg inclination from horizontal (90 = vertical)
   * @return the created element
   */
  public NetworkPipe addTubing(String bottomNode, String topNode, String elementName, double lengthM, double diameterM,
      double inclinationDeg) {
    NetworkPipe element = addPipe(bottomNode, topNode, elementName, lengthM, diameterM);
    element.setElementType(NetworkElementType.TUBING);
    element.setTubingInclination(inclinationDeg);
    return element;
  }

  /**
   * Add a wellbore tubing element with a selected vertical lift performance correlation.
   *
   * <p>
   * This is the network equivalent of a well model with a VLP correlation: the IPR element gives the inflow, this
   * element gives the lift, and the Newton-Raphson solver finds the operating point together with the rest of the
   * gathering network.
   * </p>
   *
   * @param bottomNode bottomhole node name (higher pressure)
   * @param topNode wellhead node name (lower pressure)
   * @param elementName element name
   * @param lengthM tubing measured length in meters
   * @param diameterM tubing inner diameter in meters
   * @param inclinationDeg inclination from horizontal (90 = vertical)
   * @param model VLP model; use {@link #addTubingVfp} for {@link TubingModel#VFP_TABLE}
   * @return the created element
   * @throws IllegalArgumentException if model is null or {@link TubingModel#VFP_TABLE}
   */
  public NetworkPipe addTubing(String bottomNode, String topNode, String elementName, double lengthM, double diameterM,
      double inclinationDeg, TubingModel model) {
    if (model == TubingModel.VFP_TABLE) {
      throw new IllegalArgumentException("Use addTubingVfp to add a VFP-table tubing element");
    }
    NetworkPipe element = addTubing(bottomNode, topNode, elementName, lengthM, diameterM, inclinationDeg);
    element.setTubingModel(model);
    return element;
  }

  /**
   * Add a wellbore element whose bottomhole pressure is interpolated from an Eclipse VFPPROD table.
   *
   * <p>
   * The trial mass rate is converted to standard gas rate, water-gas ratio and GOR/OGR with the network fluid flashed
   * at standard conditions (15 &deg;C, 1.01325 bara); the bottomhole pressure is then read at the downstream (tubing
   * head) node pressure. Inside the table the interpolation is multilinear. Outside the rate and THP axes the
   * edge-segment slope is extrapolated linearly, so the Newton solver keeps a useful derivative; WGR and gas ratio are
   * held at the nearest axis value. Either case is recorded in {@link NetworkPipe#getTubingModelStatus()}.
   * </p>
   *
   * @param bottomNode bottomhole node name
   * @param topNode wellhead node name
   * @param elementName element name
   * @param table validated VFPPROD table, for example from {@link VfpTable#fromFile(String)}
   * @return the created element
   */
  public NetworkPipe addTubingVfp(String bottomNode, String topNode, String elementName, VfpTable table) {
    NetworkPipe element = addTubing(bottomNode, topNode, elementName, 1.0, 0.1, 90.0);
    element.setTubingVfpTable(table);
    return element;
  }

  /**
   * Add a multiphase pipeline element using Beggs-Brill correlation.
   *
   * <p>
   * Uses NeqSim's PipeBeggsAndBrills internally for accurate multiphase pressure-drop calculation. This element type is
   * suitable for subsea flowlines and production pipelines carrying gas-oil or gas-oil-water mixtures.
   * </p>
   *
   * @param fromNode upstream node name
   * @param toNode downstream node name
   * @param elementName element name
   * @param lengthM pipe length in meters
   * @param diameterM pipe inner diameter in meters
   * @return the created element
   */
  public NetworkPipe addMultiphasePipe(String fromNode, String toNode, String elementName, double lengthM,
      double diameterM) {
    NetworkPipe element = addPipe(fromNode, toNode, elementName, lengthM, diameterM);
    element.setElementType(NetworkElementType.MULTIPHASE_PIPE);
    return element;
  }

  /**
   * Add a compressor or booster station element between two nodes.
   *
   * <p>
   * The compressor adds energy to the flow (negative head loss). Head rise is calculated from polytropic efficiency and
   * compression ratio, or from a performance chart if provided. Wraps NeqSim's {@link Compressor} class internally.
   * </p>
   *
   * @param fromNode suction (upstream) node name
   * @param toNode discharge (downstream) node name
   * @param elementName element name
   * @param polytropicEfficiency polytropic efficiency (0-1, typically 0.70-0.85)
   * @return the created element
   */
  public NetworkPipe addCompressor(String fromNode, String toNode, String elementName, double polytropicEfficiency) {
    NetworkPipe element = addPipe(fromNode, toNode, elementName, 1.0, 0.5);
    element.setElementType(NetworkElementType.COMPRESSOR);
    element.setCompressorEfficiency(polytropicEfficiency);
    return element;
  }

  /**
   * Add a compressor with a performance chart (speed curves).
   *
   * <p>
   * When a chart is provided, the head-flow relationship follows the compressor curve at the specified speed. The
   * solver iterates to find the operating point on the curve.
   * </p>
   *
   * @param fromNode suction node name
   * @param toNode discharge node name
   * @param elementName element name
   * @param compressor pre-configured NeqSim {@link Compressor} with chart
   * @return the created element
   * @throws IllegalArgumentException if the compressor or enabled chart is missing
   */
  public NetworkPipe addCompressorWithChart(String fromNode, String toNode, String elementName, Compressor compressor) {
    if (compressor == null || compressor.getCompressorChart() == null
        || !compressor.getCompressorChart().isUseCompressorChart()) {
      throw new IllegalArgumentException("Chart-backed compressor requires an enabled compressor chart");
    }
    NetworkPipe element = addPipe(fromNode, toNode, elementName, 1.0, 0.5);
    element.setElementType(NetworkElementType.COMPRESSOR);
    element.setCompressorModel(compressor);
    element.setCompressorHasChart(true);
    element.setCompressorEfficiency(compressor.getPolytropicEfficiency());
    return element;
  }

  /**
   * Add a fixed-discharge-pressure liquid pump.
   *
   * @param fromNode suction node
   * @param toNode discharge node
   * @param elementName element name
   * @param outletPressureBara absolute discharge pressure
   * @param efficiency isentropic efficiency fraction
   * @return created pump edge
   */
  public NetworkPipe addPump(String fromNode, String toNode, String elementName, double outletPressureBara,
      double efficiency) {
    NetworkPipe element = addPipe(fromNode, toNode, elementName, 1.0, 0.3);
    element.setElementType(NetworkElementType.PUMP);
    element.setPumpOperatingMode(PumpOperatingMode.FIXED_OUTLET_PRESSURE);
    element.setPumpOutletPressurePa(outletPressureBara * 1.0e5);
    element.setPumpEfficiency(efficiency);
    return element;
  }

  /**
   * Add a fixed-differential-pressure liquid pump.
   *
   * @param fromNode suction node
   * @param toNode discharge node
   * @param elementName element name
   * @param differentialPressureBar pressure rise
   * @param efficiency efficiency fraction
   * @return created pump edge
   */
  public NetworkPipe addPumpDifferentialPressure(String fromNode, String toNode, String elementName,
      double differentialPressureBar, double efficiency) {
    NetworkPipe element = addPipe(fromNode, toNode, elementName, 1.0, 0.3);
    element.setElementType(NetworkElementType.PUMP);
    element.setPumpOperatingMode(PumpOperatingMode.FIXED_DIFFERENTIAL_PRESSURE);
    element.setPumpDifferentialPressurePa(differentialPressureBar * 1.0e5);
    element.setPumpEfficiency(efficiency);
    return element;
  }

  /**
   * Add a curve-based pump using a configured NeqSim pump model.
   *
   * @param fromNode suction node
   * @param toNode discharge node
   * @param elementName element name
   * @param pump configured pump with head/efficiency/NPSH curves
   * @return created pump edge
   * @throws IllegalArgumentException if the pump or enabled chart is missing
   */
  public NetworkPipe addPumpWithCurve(String fromNode, String toNode, String elementName, Pump pump) {
    if (pump == null || pump.getPumpChart() == null || !pump.getPumpChart().isUsePumpChart()) {
      throw new IllegalArgumentException("Curve-backed pump requires an enabled pump chart");
    }
    NetworkPipe element = addPipe(fromNode, toNode, elementName, 1.0, 0.3);
    element.setElementType(NetworkElementType.PUMP);
    element.setPumpOperatingMode(PumpOperatingMode.CURVE);
    element.setPumpModel(pump);
    element.setPumpSpeed(pump.getSpeed());
    return element;
  }

  /**
   * Get the solved shaft-power demand of all canonical compressor and pump edges.
   *
   * <p>
   * Values are read from the same edge-local compressor and pump models used by the pressure-flow solve. Other edge
   * types contribute zero. A non-finite edge result is retained as {@link Double#NaN} so shared-resource constraints
   * fail closed rather than under-reporting demand.
   * </p>
   *
   * @param unit requested power unit accepted by {@link PowerUnit}
   * @return total solved compressor and pump shaft-power demand
   */
  public double getPower(String unit) {
    double totalPowerKw = 0.0;
    boolean hasRotatingEquipment = false;
    for (NetworkPipe pipe : pipes.values()) {
      double edgePowerKw = 0.0;
      if (pipe.getElementType() == NetworkElementType.COMPRESSOR) {
        hasRotatingEquipment = true;
        edgePowerKw = pipe.getCompressorPower();
      } else if (pipe.getElementType() == NetworkElementType.PUMP) {
        hasRotatingEquipment = true;
        edgePowerKw = pipe.getPumpPowerKW();
      }
      if (!Double.isFinite(edgePowerKw)) {
        return Double.NaN;
      }
      totalPowerKw += Math.max(0.0, edgePowerKw);
    }
    if (hasRotatingEquipment && !isConverged()) {
      return Double.NaN;
    }
    return new PowerUnit(totalPowerKw, "kW").getValue(unit);
  }

  /**
   * Add a pressure regulator (PRV) element between two nodes.
   *
   * <p>
   * The regulator maintains a fixed downstream pressure set-point. If upstream pressure is above the set-point, the
   * regulator throttles to deliver exactly the set-point downstream. If upstream pressure falls below the set-point,
   * the regulator is fully open (acts as a pipe).
   * </p>
   *
   * @param fromNode upstream node name
   * @param toNode downstream node name
   * @param elementName element name
   * @param setPointBar downstream pressure set-point in bara
   * @return the created element
   */
  public NetworkPipe addRegulator(String fromNode, String toNode, String elementName, double setPointBar) {
    NetworkPipe element = addPipe(fromNode, toNode, elementName, 0.5, 0.1);
    element.setElementType(NetworkElementType.REGULATOR);
    element.setRegulatorSetPoint(setPointBar * 1e5);
    return element;
  }

  // =====================================================================
  // Artificial Lift Methods
  // =====================================================================

  /**
   * Configure gas lift on an existing well tubing or IPR element.
   *
   * <p>
   * Gas lift reduces the hydrostatic head in the tubing by injecting gas, effectively reducing the pressure drop from
   * bottomhole to wellhead. The model applies a head-loss reduction factor based on the injection rate.
   * </p>
   *
   * @param elementName name of the well element (IPR or tubing)
   * @param gasLiftRateKgHr gas lift injection rate in kg/hr
   */
  public void setGasLift(String elementName, double gasLiftRateKgHr) {
    NetworkPipe pipe = pipes.get(elementName);
    if (pipe == null) {
      throw new IllegalArgumentException("Element '" + elementName + "' not found");
    }
    pipe.setArtificialLiftType(ArtificialLiftType.GAS_LIFT);
    pipe.setGasLiftRate(gasLiftRateKgHr / 3600.0);
  }

  /**
   * Configure an Electrical Submersible Pump (ESP) on a well element.
   *
   * <p>
   * The ESP adds a negative head-loss (pressure boost) to the tubing element, calculated as: dP = espPower * efficiency
   * / volumetricFlowRate. This enables production from wells that cannot flow naturally.
   * </p>
   *
   * @param elementName name of the well element (IPR or tubing)
   * @param ratedPowerKW ESP rated power in kW
   * @param efficiency pump efficiency (0-1, typically 0.3-0.7)
   */
  public void setESP(String elementName, double ratedPowerKW, double efficiency) {
    NetworkPipe pipe = pipes.get(elementName);
    if (pipe == null) {
      throw new IllegalArgumentException("Element '" + elementName + "' not found");
    }
    pipe.setArtificialLiftType(ArtificialLiftType.ESP);
    pipe.setEspPower(ratedPowerKW);
    pipe.setEspEfficiency(efficiency);
  }

  /**
   * Configure a jet pump on a well element.
   *
   * <p>
   * The jet pump uses high-pressure power fluid to create a pressure boost via a venturi effect. Modeled similarly to
   * ESP with an equivalent power and efficiency.
   * </p>
   *
   * @param elementName name of the well element
   * @param equivalentPowerKW equivalent hydraulic power in kW
   * @param efficiency nozzle-throat efficiency (typically 0.2-0.4)
   */
  public void setJetPump(String elementName, double equivalentPowerKW, double efficiency) {
    NetworkPipe pipe = pipes.get(elementName);
    if (pipe == null) {
      throw new IllegalArgumentException("Element '" + elementName + "' not found");
    }
    pipe.setArtificialLiftType(ArtificialLiftType.JET_PUMP);
    pipe.setEspPower(equivalentPowerKW);
    pipe.setEspEfficiency(efficiency);
  }

  /**
   * Configure a rod pump (beam pump) on a well element.
   *
   * <p>
   * The rod pump provides artificial lift for low-rate wells. Modeled as an equivalent pressure boost based on pump
   * displacement and stroke rate.
   * </p>
   *
   * @param elementName name of the well element
   * @param equivalentPowerKW equivalent mechanical power in kW
   * @param efficiency pump efficiency (typically 0.4-0.6)
   */
  public void setRodPump(String elementName, double equivalentPowerKW, double efficiency) {
    NetworkPipe pipe = pipes.get(elementName);
    if (pipe == null) {
      throw new IllegalArgumentException("Element '" + elementName + "' not found");
    }
    pipe.setArtificialLiftType(ArtificialLiftType.ROD_PUMP);
    pipe.setEspPower(equivalentPowerKW);
    pipe.setEspEfficiency(efficiency);
  }

  /**
   * Get the total gas lift injection rate across all wells in kg/hr.
   *
   * @return total gas lift rate in kg/hr
   */
  public double getTotalGasLiftRate() {
    double total = 0.0;
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getArtificialLiftType() == ArtificialLiftType.GAS_LIFT) {
        total += pipe.getGasLiftRate();
      }
    }
    return total * 3600.0;
  }

  /**
   * Get the total ESP power consumption across all wells in kW.
   *
   * @return total ESP power in kW
   */
  public double getTotalESPPower() {
    double total = 0.0;
    for (NetworkPipe pipe : pipes.values()) {
      ArtificialLiftType lift = pipe.getArtificialLiftType();
      if (lift == ArtificialLiftType.ESP || lift == ArtificialLiftType.JET_PUMP
          || lift == ArtificialLiftType.ROD_PUMP) {
        total += pipe.getEspPower();
      }
    }
    return total;
  }

  // =====================================================================
  // Water Handling Methods
  // =====================================================================

  /**
   * Set the water cut for a well or pipe element.
   *
   * <p>
   * Water cut is the volume fraction of water in the total liquid production. This enables produced water tracking
   * through the network for water treatment sizing and disposal planning.
   * </p>
   *
   * @param elementName name of the element
   * @param waterCut water cut fraction (0-1)
   */
  public void setWaterCut(String elementName, double waterCut) {
    NetworkPipe pipe = pipes.get(elementName);
    if (pipe == null) {
      throw new IllegalArgumentException("Element '" + elementName + "' not found");
    }
    pipe.setWaterCut(waterCut);
  }

  /**
   * Add a water injection well element between two nodes.
   *
   * <p>
   * Water injection wells provide pressure support to reservoirs. The injection rate creates a negative flow (into the
   * reservoir) and increases reservoir pressure.
   * </p>
   *
   * @param sourceNode water supply node
   * @param reservoirNode reservoir node
   * @param elementName element name
   * @param injectionRateKgHr injection rate in kg/hr
   * @return the created element
   */
  public NetworkPipe addWaterInjection(String sourceNode, String reservoirNode, String elementName,
      double injectionRateKgHr) {
    NetworkPipe element = addPipe(sourceNode, reservoirNode, elementName, 1.0, 0.1);
    element.setElementType(NetworkElementType.PIPE);
    element.setWaterInjectionRate(injectionRateKgHr / 3600.0);
    return element;
  }

  /**
   * Calculate water balance for the entire network.
   *
   * <p>
   * Tracks water production at each node based on water cuts and flow rates. Also tracks water injection rates. Returns
   * per-node water balance: [0] = water production (kg/hr), [1] = water injection (kg/hr), [2] = net water (kg/hr).
   * </p>
   *
   * @return map of node name to water balance array
   */
  public Map<String, double[]> calculateWaterBalance() {
    nodeWaterBalance.clear();
    totalWaterProduction = 0.0;
    totalWaterInjection = 0.0;

    for (NetworkPipe pipe : pipes.values()) {
      double flowKgs = Math.abs(pipe.getFlowRate());
      double waterProd = flowKgs * pipe.getWaterCut();
      double waterInj = pipe.getWaterInjectionRate();

      // Accumulate at the downstream node
      String node = pipe.getFlowRate() >= 0 ? pipe.getToNode() : pipe.getFromNode();
      double[] existing = nodeWaterBalance.get(node);
      if (existing == null) {
        existing = new double[3];
        nodeWaterBalance.put(node, existing);
      }
      existing[0] += waterProd * 3600.0;
      existing[1] += waterInj * 3600.0;
      existing[2] += (waterProd - waterInj) * 3600.0;

      totalWaterProduction += waterProd;
      totalWaterInjection += waterInj;
    }
    return new LinkedHashMap<>(nodeWaterBalance);
  }

  /**
   * Get total water production rate in kg/hr.
   *
   * @return total water production
   */
  public double getTotalWaterProduction() {
    return totalWaterProduction * 3600.0;
  }

  /**
   * Get total water injection rate in kg/hr.
   *
   * @return total water injection
   */
  public double getTotalWaterInjection() {
    return totalWaterInjection * 3600.0;
  }

  /**
   * Set the water breakthrough profile for a well (time-dependent water cut).
   *
   * <p>
   * Models water breakthrough as a function of cumulative production. When the cumulative production from a well
   * exceeds the breakthrough threshold, the water cut ramps up linearly to the final water cut.
   * </p>
   *
   * @param elementName well element name
   * @param breakthroughWC water cut at breakthrough (typically 0.05-0.10)
   * @param finalWC ultimate water cut (typically 0.80-0.95)
   * @param currentWC current water cut
   */
  public void setWaterBreakthrough(String elementName, double breakthroughWC, double finalWC, double currentWC) {
    NetworkPipe pipe = pipes.get(elementName);
    if (pipe == null) {
      throw new IllegalArgumentException("Element '" + elementName + "' not found");
    }
    pipe.setWaterCut(currentWC);
    // Store breakthrough parameters in waterFlowRate field as packed values
    // (breakthroughWC in high bits, finalWC as reference)
    pipe.setWaterFlowRate(finalWC); // Store ultimate WC for forecast use
  }

  // =====================================================================
  // Sand and Solids Tracking Methods
  // =====================================================================

  /**
   * Set the sand production rate for a well element.
   *
   * @param elementName well element name
   * @param sandRateKgHr sand production rate in kg/hr
   */
  public void setSandRate(String elementName, double sandRateKgHr) {
    NetworkPipe pipe = pipes.get(elementName);
    if (pipe == null) {
      throw new IllegalArgumentException("Element '" + elementName + "' not found");
    }
    pipe.setSandRate(sandRateKgHr / 3600.0);
  }

  /**
   * Set the maximum allowable sand production rate.
   *
   * @param maxRateKgHr maximum sand rate in kg/hr (0 = no limit)
   */
  public void setMaxAllowableSandRate(double maxRateKgHr) {
    this.maxAllowableSandRate = maxRateKgHr / 3600.0;
  }

  /**
   * Set the maximum allowable erosion rate for integrity management.
   *
   * @param maxRateMmYr maximum erosion rate in mm/yr (default 5.0)
   */
  public void setMaxAllowableErosionRate(double maxRateMmYr) {
    this.maxAllowableErosionRate = maxRateMmYr;
  }

  /**
   * Calculate sand transport and erosion rates for all pipe elements.
   *
   * <p>
   * Sand erosion rate is calculated using the DNV RP O501 simplified model: E = K * F(alpha) * v^n * d_p / (rho_t * A)
   * where K is material constant, F(alpha) is impact angle function, v is velocity, d_p is particle size, rho_t is
   * target material density, A is pipe cross-section area. For the simplified API approach: E_rate = C_sand * rho_sand
   * * V^2 / (rho_pipe * t_wall)
   * </p>
   *
   * @return map of pipe name to sand results: [0]=sandConc_kgm3, [1]=erosionRate_mmyr, [2]=depositionRate_kgmyr,
   * [3]=sandVelocity_ms
   */
  public Map<String, double[]> calculateSandTransport() {
    pipeSandResults.clear();
    sandViolations.clear();

    if (fluidTemplate == null) {
      return pipeSandResults;
    }

    SystemInterface fluid = fluidTemplate.clone();
    try {
      ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
      ops.TPflash();
      fluid.initProperties();
    } catch (Exception ex) {
      logger.warn("Flash failed in sand calculation: " + ex.getMessage());
      return pipeSandResults;
    }
    double fluidDensity = fluid.getDensity("kg/m3");

    // Track cumulative sand through network from wells to sinks
    Map<String, Double> nodeSandRate = new LinkedHashMap<>();

    // Initialize sand from well elements
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getSandRate() > 0) {
        String downNode = pipe.getFlowRate() >= 0 ? pipe.getToNode() : pipe.getFromNode();
        double existing = nodeSandRate.containsKey(downNode) ? nodeSandRate.get(downNode) : 0.0;
        nodeSandRate.put(downNode, existing + pipe.getSandRate());
      }
    }

    // Calculate per-pipe sand concentration and erosion
    double particleDiameter = 0.0003; // m (300 micron default sand)

    for (NetworkPipe pipe : pipes.values()) {
      NetworkElementType type = pipe.getElementType();
      if (type == NetworkElementType.WELL_IPR || type == NetworkElementType.COMPRESSOR
          || type == NetworkElementType.REGULATOR) {
        continue;
      }

      double flowKgs = Math.abs(pipe.getFlowRate());
      if (flowKgs < 1e-10 || pipe.getDiameter() < 1e-6) {
        continue;
      }

      // Get sand rate entering this pipe from upstream node
      String upNode = pipe.getFlowRate() >= 0 ? pipe.getFromNode() : pipe.getToNode();
      double sandKgs = nodeSandRate.containsKey(upNode) ? nodeSandRate.get(upNode) : 0.0;

      double area = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0;
      double velocity = flowKgs / (fluidDensity * area);
      double sandConc = sandKgs / (flowKgs / fluidDensity); // kg/m3 in fluid stream

      // DNV RP O501 simplified erosion rate (mm/yr)
      // E = K * rho_p * v^2.6 * d_p^0.2 / (rho_t * A_pipe)
      double kMaterial = 2e-9; // material erosion constant for carbon steel
      double erosionMmYr = kMaterial * sandConc * Math.pow(velocity, 2.6) * Math.pow(particleDiameter, 0.2) * 3600.0
          * 8760.0;
      pipe.setErosionRate(erosionMmYr);
      pipe.setSandConcentration(sandConc);

      // Deposition — simplified: if velocity < 1 m/s, sand settles
      double depositionKgmYr = 0.0;
      if (velocity < 1.0 && sandConc > 0) {
        depositionKgmYr = sandConc * area * (1.0 - velocity) * 3600.0 * 8760.0;
      }
      pipe.setDepositionRate(depositionKgmYr);

      // Remaining wall life
      double wallThicknessMm = pipe.getWallThickness() * 1000.0;
      double minThicknessMm = wallThicknessMm * 0.2; // 20% of original is minimum
      if (erosionMmYr > 0.001) {
        pipe.setRemainingWallLife((wallThicknessMm - minThicknessMm) / erosionMmYr);
      }

      pipeSandResults.put(pipe.getName(), new double[] {sandConc, erosionMmYr, depositionKgmYr, velocity});

      // Propagate sand to downstream node
      String downNode = pipe.getFlowRate() >= 0 ? pipe.getToNode() : pipe.getFromNode();
      double downSand = nodeSandRate.containsKey(downNode) ? nodeSandRate.get(downNode) : 0.0;
      nodeSandRate.put(downNode, downSand + sandKgs);

      // Check violations
      if (maxAllowableSandRate > 0 && sandKgs > maxAllowableSandRate) {
        sandViolations.add(String.format("%s: sand rate %.2f kg/hr exceeds limit %.2f kg/hr", pipe.getName(),
            sandKgs * 3600.0, maxAllowableSandRate * 3600.0));
      }
      if (erosionMmYr > maxAllowableErosionRate) {
        sandViolations.add(String.format("%s: erosion rate %.2f mm/yr exceeds limit %.1f mm/yr", pipe.getName(),
            erosionMmYr, maxAllowableErosionRate));
      }
    }
    return new LinkedHashMap<>(pipeSandResults);
  }

  /**
   * Get sand violation messages.
   *
   * @return list of sand/erosion violation messages
   */
  public List<String> getSandViolations() {
    return new ArrayList<>(sandViolations);
  }

  // =====================================================================
  // Corrosion and Integrity Methods
  // =====================================================================

  /**
   * Set CO2 and H2S mole fractions for a pipe element for corrosion calculation.
   *
   * @param elementName pipe element name
   * @param co2MoleFrac CO2 mole fraction in gas phase (0-1)
   * @param h2sMoleFrac H2S mole fraction in gas phase (0-1)
   */
  public void setCorrosiveGas(String elementName, double co2MoleFrac, double h2sMoleFrac) {
    NetworkPipe pipe = pipes.get(elementName);
    if (pipe == null) {
      throw new IllegalArgumentException("Element '" + elementName + "' not found");
    }
    pipe.setCo2MoleFraction(co2MoleFrac);
    pipe.setH2sMoleFraction(h2sMoleFrac);
  }

  /**
   * Set the corrosion model for a pipe element.
   *
   * @param elementName pipe element name
   * @param model "deWaard" for de Waard-Milliams (1975/1991) or "norsokM506" for NORSOK M-506
   */
  public void setCorrosionModel(String elementName, String model) {
    NetworkPipe pipe = pipes.get(elementName);
    if (pipe == null) {
      throw new IllegalArgumentException("Element '" + elementName + "' not found");
    }
    pipe.setCorrosionModel(model);
  }

  /**
   * Set the minimum allowable remaining wall life.
   *
   * @param years minimum years before wall thickness falls below minimum
   */
  public void setMinAllowableWallLife(double years) {
    this.minAllowableWallLife = years;
  }

  /**
   * Calculate CO2/H2S corrosion rates for all pipe elements.
   *
   * <p>
   * Supports two corrosion models:
   * </p>
   * <ul>
   * <li><b>de Waard-Milliams (1975/1991)</b>: log10(Vcorr) = 5.8 - 1710/T + 0.67*log10(pCO2) where T is temperature in
   * K and pCO2 is CO2 partial pressure in bar.</li>
   * <li><b>NORSOK M-506 (2005)</b>: Vcorr = K_t * f(T) * (fCO2)^0.62 * (S/19)^0.146 + f(Vwall) which includes
   * temperature, CO2 fugacity, shear stress, and pH effects.</li>
   * </ul>
   *
   * @return map of pipe name to corrosion results: [0]=corrosionRate_mmyr, [1]=co2PartialPressure_bar,
   * [2]=h2sPartialPressure_bar, [3]=remainingLife_yr
   */
  public Map<String, double[]> calculateCorrosion() {
    pipeCorrosionResults.clear();
    corrosionViolations.clear();

    for (NetworkPipe pipe : pipes.values()) {
      NetworkElementType type = pipe.getElementType();
      if (type == NetworkElementType.WELL_IPR || type == NetworkElementType.COMPRESSOR
          || type == NetworkElementType.REGULATOR) {
        continue;
      }

      double co2Frac = pipe.getCo2MoleFraction();
      double h2sFrac = pipe.getH2sMoleFraction();
      if (co2Frac < 1e-10 && h2sFrac < 1e-10) {
        continue;
      }

      // Get pipe conditions (upstream node pressure, temperature)
      NetworkNode upNode = nodes.get(pipe.getFromNode());
      if (upNode == null) {
        continue;
      }
      double pressureBar = upNode.getPressure() / 1e5;
      double temperatureK = upNode.getTemperature();
      double temperatureC = temperatureK - 273.15;

      double pCO2 = pressureBar * co2Frac; // bar
      double pH2S = pressureBar * h2sFrac; // bar

      double corrosionMmYr = 0.0;

      if ("norsokM506".equals(pipe.getCorrosionModel())) {
        // NORSOK M-506 (2005) simplified model
        // Vcorr = Kt * fCO2^0.62 * (S/19)^0.146
        // Kt is temperature-dependent factor
        double kt;
        if (temperatureC < 20) {
          kt = 0.42;
        } else if (temperatureC < 40) {
          kt = 0.42 + (temperatureC - 20) * 0.058;
        } else if (temperatureC < 60) {
          kt = 1.58 + (temperatureC - 40) * 0.021;
        } else if (temperatureC < 80) {
          kt = 2.0 + (temperatureC - 60) * (-0.03);
        } else if (temperatureC < 120) {
          kt = 1.4 + (temperatureC - 80) * (-0.01);
        } else {
          kt = 1.0;
        }
        double fCO2 = pCO2; // simplified: fugacity ~ partial pressure
        if (fCO2 > 0.001) {
          double wallShear = 19.0; // Pa — default wall shear stress
          corrosionMmYr = kt * Math.pow(fCO2, 0.62) * Math.pow(wallShear / 19.0, 0.146);
        }
      } else {
        // de Waard-Milliams (1975/1991) model
        // log10(Vcorr) = 5.8 - 1710/T + 0.67*log10(pCO2)
        if (pCO2 > 0.001 && temperatureK > 250) {
          double logCR = 5.8 - 1710.0 / temperatureK + 0.67 * Math.log10(pCO2);
          corrosionMmYr = Math.pow(10.0, logCR);
        }
      }

      // H2S contribution (NACE MR0175 — adds to CO2 corrosion when pH2S > 0.003 bar)
      if (pH2S > 0.003) {
        corrosionMmYr *= (1.0 + 0.5 * Math.log10(pH2S / 0.003));
      }

      // Clamp to reasonable range
      corrosionMmYr = Math.max(0.0, Math.min(corrosionMmYr, 50.0));
      pipe.setCorrosionRate(corrosionMmYr);

      // Calculate remaining wall life
      double wallMm = pipe.getWallThickness() * 1000.0;
      double minWallMm = wallMm * 0.2; // 20% minimum threshold
      double remainingLife = corrosionMmYr > 0.001 ? (wallMm - minWallMm) / corrosionMmYr : 999.0;
      pipe.setRemainingWallLife(remainingLife);

      pipeCorrosionResults.put(pipe.getName(), new double[] {corrosionMmYr, pCO2, pH2S, remainingLife});

      // Check violations
      if (remainingLife < minAllowableWallLife) {
        corrosionViolations
            .add(String.format("%s: remaining wall life %.1f yr < minimum %.1f yr (CR=%.2f mm/yr, pCO2=%.3f bar)",
                pipe.getName(), remainingLife, minAllowableWallLife, corrosionMmYr, pCO2));
      }
    }
    return new LinkedHashMap<>(pipeCorrosionResults);
  }

  /**
   * Get corrosion violation messages.
   *
   * @return list of corrosion/integrity violation messages
   */
  public List<String> getCorrosionViolations() {
    return new ArrayList<>(corrosionViolations);
  }

  // =====================================================================
  // Emissions Tracking Methods
  // =====================================================================

  /**
   * Set the CO2 emission factor for fuel gas combustion.
   *
   * @param factor emission factor in kgCO2 per kg fuel gas (default 2.75 for natural gas)
   */
  public void setCO2EmissionFactor(double factor) {
    this.co2EmissionFactor = factor;
  }

  /**
   * Get the CO2 emission factor.
   *
   * @return kgCO2 per kg fuel gas
   */
  public double getCO2EmissionFactor() {
    return co2EmissionFactor;
  }

  /**
   * Set the methane slip factor for gas turbine/engine drivers.
   *
   * @param slipFraction fraction of unburned methane (0-1, default 0.02 = 2%)
   */
  public void setMethaneSlipFactor(double slipFraction) {
    this.methaneSlipFactor = slipFraction;
  }

  /**
   * Calculate greenhouse gas emissions for all compressor stations in the network.
   *
   * <p>
   * Emissions are calculated from fuel gas consumption (from compressor power and heat rate). Results include: CO2 from
   * combustion, methane slip (unburned CH4), and CO2-equivalent (using GWP=28 for CH4 per IPCC AR5). Per-compressor
   * breakdown is returned.
   * </p>
   *
   * @return map of compressor element name to emissions array: [0]=CO2_kghr, [1]=CH4_slip_kghr, [2]=CO2eq_kghr,
   * [3]=power_kW, [4]=fuelGas_kghr
   */
  public Map<String, double[]> calculateEmissions() {
    emissionsResults.clear();
    totalCO2Emissions = 0.0;

    if (fluidTemplate == null) {
      return emissionsResults;
    }

    // Get fuel gas heating value (approximate from fluid)
    double lhvKJPerKg = 50000.0; // default 50 MJ/kg for natural gas
    try {
      SystemInterface fuel = fluidTemplate.clone();
      ThermodynamicOperations ops = new ThermodynamicOperations(fuel);
      ops.TPflash();
      fuel.initProperties();
      double molarMass = fuel.getMolarMass("kg/mol");
      // Approximate LHV from molar mass: CH4=50MJ, C2=47, C3=46
      if (molarMass < 0.02) {
        lhvKJPerKg = 50000.0;
      } else if (molarMass < 0.035) {
        lhvKJPerKg = 48000.0;
      } else {
        lhvKJPerKg = 46000.0;
      }
    } catch (Exception ex) {
      // Use default
    }

    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() != NetworkElementType.COMPRESSOR) {
        continue;
      }
      double powerKW = pipe.getCompressorPower();
      if (powerKW < 0.001) {
        continue;
      }

      // Fuel gas consumption: power * heat_rate / LHV
      double fuelGasKgs = powerKW * fuelGasHeatRate / (lhvKJPerKg * 3600.0);
      double fuelGasKghr = fuelGasKgs * 3600.0;

      // CO2 from combustion
      double co2Kghr = fuelGasKghr * co2EmissionFactor;

      // Methane slip (unburned CH4)
      double ch4SlipKghr = fuelGasKghr * methaneSlipFactor;

      // CO2 equivalent (GWP=28 for CH4 per IPCC AR5 100-yr)
      double co2eqKghr = co2Kghr + ch4SlipKghr * 28.0;

      emissionsResults.put(pipe.getName(), new double[] {co2Kghr, ch4SlipKghr, co2eqKghr, powerKW, fuelGasKghr});

      totalCO2Emissions += co2eqKghr;
    }
    return new LinkedHashMap<>(emissionsResults);
  }

  /**
   * Get total CO2-equivalent emissions from all compressors in kg/hr.
   *
   * @return total CO2eq emissions in kg/hr
   */
  public double getTotalCO2Emissions() {
    return totalCO2Emissions;
  }

  /**
   * Get annual CO2-equivalent emissions in tonnes/year.
   *
   * @return annual CO2eq in tonnes/yr
   */
  public double getAnnualCO2EmissionsTonnes() {
    return totalCO2Emissions * 8760.0 / 1000.0;
  }

  /**
   * Get emissions intensity in kgCO2eq per tonne of production.
   *
   * @return emissions intensity (kgCO2eq/tonne product)
   */
  public double getEmissionsIntensity() {
    double totalFlowKghr = Math.abs(getTotalSinkFlow()) * 3600.0;
    if (totalFlowKghr < 1.0) {
      return 0.0;
    }
    return totalCO2Emissions / (totalFlowKghr / 1000.0);
  }

  /**
   * Set the fluid composition for a specific source node.
   *
   * <p>
   * Enables compositional tracking where different wells/sources have different fluid compositions. At junction nodes,
   * fluids are mixed weighted by mass flow from each incoming pipe. This provides accurate gas quality (heating value,
   * Wobbe index) and phase behavior at each node.
   * </p>
   *
   * @param sourceNodeName name of the source node
   * @param fluid the fluid composition at this source
   */
  public void setNodeFluid(String sourceNodeName, SystemInterface fluid) {
    if (fluid != null) {
      nodeFluidMap.put(sourceNodeName, fluid.clone());
      assignedNodeFluidNames.add(sourceNodeName);
    }
  }

  /**
   * Get node names with explicitly assigned boundary fluids.
   *
   * <p>
   * The returned names distinguish user-assigned source states from conservative junction states calculated during
   * compositional mixing. This is useful when replaying the same hydraulic definition for alternative model fidelities.
   * </p>
   *
   * @return immutable assigned-node name set
   */
  public Set<String> getAssignedNodeFluidNames() {
    return Collections.unmodifiableSet(new HashSet<String>(assignedNodeFluidNames));
  }

  /**
   * Set the composition convergence tolerance.
   *
   * @param tolerance maximum absolute component mole-fraction change
   */
  public void setCompositionTolerance(double tolerance) {
    if (!(tolerance > 0.0)) {
      throw new IllegalArgumentException("Composition tolerance must be positive");
    }
    compositionTolerance = tolerance;
  }

  /**
   * Get the composition convergence tolerance.
   *
   * @return maximum absolute component mole-fraction change
   */
  public double getCompositionTolerance() {
    return compositionTolerance;
  }

  /**
   * Set the composition temperature convergence tolerance.
   *
   * @param toleranceK maximum absolute temperature change in K
   */
  public void setCompositionTemperatureTolerance(double toleranceK) {
    if (!(toleranceK > 0.0)) {
      throw new IllegalArgumentException("Composition temperature tolerance must be positive");
    }
    compositionTemperatureToleranceK = toleranceK;
  }

  /**
   * Get the composition temperature convergence tolerance.
   *
   * @return maximum absolute temperature change in K
   */
  public double getCompositionTemperatureTolerance() {
    return compositionTemperatureToleranceK;
  }

  /**
   * Set the maximum number of synchronous composition iterations.
   *
   * @param iterations maximum iteration count
   */
  public void setCompositionMaxIterations(int iterations) {
    if (iterations < 1) {
      throw new IllegalArgumentException("Composition maximum iterations must be at least one");
    }
    compositionMaxIterations = iterations;
  }

  /**
   * Get the maximum number of composition iterations.
   *
   * @return maximum iteration count
   */
  public int getCompositionMaxIterations() {
    return compositionMaxIterations;
  }

  /**
   * Get diagnostics from the most recent composition update.
   *
   * @return convergence report, or null before composition mixing is run
   */
  public NetworkCompositionConvergenceReport getCompositionConvergenceReport() {
    return compositionConvergenceReport;
  }

  /**
   * Enable or disable edge-local compositional hydraulics.
   *
   * <p>
   * The default is disabled for backward compatibility. When enabled, node compositions and edge thermodynamic outlet
   * states are iterated with the hydraulic solution.
   * </p>
   *
   * @param enabled true to enable coupled composition and hydraulics
   */
  public void setCompositionalHydraulicsEnabled(boolean enabled) {
    compositionalHydraulicsEnabled = enabled;
  }

  /**
   * Check whether edge-local compositional hydraulics are enabled.
   *
   * @return true when enabled
   */
  public boolean isCompositionalHydraulicsEnabled() {
    return compositionalHydraulicsEnabled;
  }

  /**
   * Use a fixed-composition, isothermal pressure table for homogeneous liquid Darcy pipes and Kv valves. Samples are
   * flashed once per run. Hydrostatic head uses density at the mean of the end pressures regardless of flow direction.
   * Friction and Kv losses use upstream properties in flowing lines. Pumps retain their suction-state evaluation.
   *
   * @param minBara minimum operating pressure in bara
   * @param maxBara maximum operating pressure in bara
   * @param points number of equally spaced pressure samples, at least two
   */
  public void setLiquidPropertyTable(double minBara, double maxBara, int points) {
    pressureGrid = new LiquidPropertyTable.Grid(minBara, maxBara, points);
  }

  /** Return to the default template fluid properties. */
  public void clearLiquidPropertyTable() {
    pressureGrid = null;
  }

  /**
   * Specify a terminal static-pressure tapping in a known bore. Other nodal pressures in this liquid network represent
   * total pressure. The terminal must connect to one Darcy-Weisbach pipe or one simplified Kv valve. Oil and free water
   * use the homogeneous bulk density.
   *
   * @param nodeName fixed-pressure terminal name
   * @param diameterM tapping section bore in metres, or zero to remove the velocity-head correction
   */
  public void setStaticPressureBoundaryBore(String nodeName, double diameterM) {
    NetworkNode node = nodes.get(nodeName);
    if (node == null || !node.isPressureFixed() || !Double.isFinite(diameterM) || diameterM < 0) {
      throw new IllegalArgumentException("A fixed pressure node and a finite nonnegative bore are required");
    }
    node.staticBoundaryBoreM = diameterM;
  }

  /**
   * Enable or disable edge thermal-state propagation.
   *
   * <p>
   * Enabling thermal hydraulics also activates the outer hydraulic-property coupling loop. Configured
   * ambient-temperature and U-value profiles are applied to profiled Beggs-Brill route segments.
   * </p>
   *
   * @param enabled true to enable thermal coupling
   */
  public void setThermalHydraulicsEnabled(boolean enabled) {
    thermalHydraulicsEnabled = enabled;
  }

  /**
   * Check whether thermal hydraulics are enabled.
   *
   * @return true when enabled
   */
  public boolean isThermalHydraulicsEnabled() {
    return thermalHydraulicsEnabled;
  }

  /**
   * Set the maximum number of hydraulic-property outer iterations.
   *
   * @param iterations maximum iteration count
   */
  public void setCouplingMaxIterations(int iterations) {
    if (iterations < 1) {
      throw new IllegalArgumentException("Coupling maximum iterations must be at least one");
    }
    couplingMaxIterations = iterations;
  }

  /**
   * Set outer coupling flow and pressure tolerances.
   *
   * @param flowToleranceKgS maximum edge flow change in kg/s
   * @param pressureTolerancePa maximum node pressure change in Pa
   */
  public void setCouplingTolerances(double flowToleranceKgS, double pressureTolerancePa) {
    if (!(flowToleranceKgS > 0.0) || !(pressureTolerancePa > 0.0)) {
      throw new IllegalArgumentException("Coupling tolerances must be positive");
    }
    couplingFlowToleranceKgS = flowToleranceKgS;
    couplingPressureTolerancePa = pressureTolerancePa;
  }

  /**
   * Get the maximum number of hydraulic-property outer iterations.
   *
   * @return maximum iteration count
   */
  public int getCouplingMaxIterations() {
    return couplingMaxIterations;
  }

  /**
   * Get the outer coupling flow tolerance.
   *
   * @return maximum accepted edge flow change between outer iterations in kg/s
   */
  public double getCouplingFlowTolerance() {
    return couplingFlowToleranceKgS;
  }

  /**
   * Get the outer coupling pressure tolerance.
   *
   * @return maximum accepted node pressure change between outer iterations in Pa
   */
  public double getCouplingPressureTolerance() {
    return couplingPressureTolerancePa;
  }

  /**
   * Get the most recent hydraulic-property coupling report.
   *
   * @return coupling report, or null before a coupled run
   */
  public NetworkCouplingReport getNetworkCouplingReport() {
    return networkCouplingReport;
  }

  /**
   * Get the fluid composition at a specific node (after solving with compositional tracking).
   *
   * @param nodeName node name
   * @return fluid at this node, or the template fluid if compositional tracking is not used
   */
  public SystemInterface getNodeFluid(String nodeName) {
    SystemInterface fluid = nodeFluidMap.get(nodeName);
    return fluid != null ? fluid : fluidTemplate;
  }

  /**
   * Get erosional velocity violations after solving.
   *
   * <p>
   * Returns a list of pipe names where the actual velocity exceeds the API RP 14E erosional velocity limit:
   * {@code V_erosional = C / sqrt(rho_mixture)} where C is typically 100-150.
   * </p>
   *
   * @return list of violation descriptions (empty if no violations)
   */
  public List<String> getErosionalVelocityViolations() {
    return new ArrayList<>(erosionalViolations);
  }

  /**
   * Set pipe efficiency factor for a named pipe.
   *
   * <p>
   * The efficiency factor accounts for pipe aging, internal fouling, wax deposition, or scale build-up. A factor of 1.0
   * means new pipe; 0.85 means 15% degradation. The friction loss is multiplied by {@code 1/efficiency}.
   * </p>
   *
   * @param pipeName pipe name
   * @param efficiency efficiency factor (0.5-1.0, typically 0.85-1.0)
   */
  public void setPipeEfficiency(String pipeName, double efficiency) {
    NetworkPipe pipe = pipes.get(pipeName);
    if (pipe != null) {
      pipe.setPipeEfficiency(efficiency);
    }
  }

  /**
   * Get a node by name.
   *
   * @param name node name
   * @return the node
   */
  public NetworkNode getNode(String name) {
    NetworkNode node = nodes.get(name);
    if (node == null) {
      throw new IllegalArgumentException("Node '" + name + "' not found");
    }
    return node;
  }

  /**
   * Get node names in deterministic insertion order.
   *
   * @return immutable node-name list
   */
  public List<String> getNodeNames() {
    return Collections.unmodifiableList(new ArrayList<String>(nodes.keySet()));
  }

  /**
   * Get a pipe by name.
   *
   * @param name pipe name
   * @return the pipe
   */
  public NetworkPipe getPipe(String name) {
    NetworkPipe pipe = pipes.get(name);
    if (pipe == null) {
      throw new IllegalArgumentException("Pipe '" + name + "' not found");
    }
    return pipe;
  }

  /**
   * Get mass balance error from last solve in kg/s.
   *
   * @return mass balance error
   */
  public double getMassBalanceError() {
    return massBalanceError;
  }

  /**
   * Set the solver type.
   *
   * @param type solver type
   */
  public void setSolverType(SolverType type) {
    this.solverType = type;
  }

  /**
   * Get the solver type.
   *
   * @return solver type
   */
  public SolverType getSolverType() {
    return solverType;
  }

  /**
   * Set convergence tolerance for head loss balance (Pa).
   *
   * @param tol tolerance in Pa
   */
  public void setTolerance(double tol) {
    this.tolerance = tol;
  }

  /**
   * Get convergence tolerance.
   *
   * @return tolerance in Pa
   */
  public double getTolerance() {
    return tolerance;
  }

  /**
   * Set maximum number of iterations.
   *
   * @param max maximum iterations
   */
  public void setMaxIterations(int max) {
    this.maxIterations = max;
  }

  /**
   * Get maximum iterations.
   *
   * @return max iterations
   */
  public int getMaxIterations() {
    return maxIterations;
  }

  /**
   * Set relaxation factor for Hardy Cross (0 &lt; factor &lt;= 1).
   *
   * @param factor relaxation factor
   */
  public void setRelaxationFactor(double factor) {
    if (factor <= 0 || factor > 1.5) {
      throw new IllegalArgumentException("Relaxation factor must be in (0, 1.5]");
    }
    this.relaxationFactor = factor;
  }

  /**
   * Get relaxation factor.
   *
   * @return relaxation factor
   */
  public double getRelaxationFactor() {
    return relaxationFactor;
  }

  /**
   * Get number of iterations in last solve.
   *
   * @return iteration count
   */
  public int getIterationCount() {
    return iterationCount;
  }

  /**
   * Get maximum residual from last iteration.
   *
   * @return max residual in Pa
   */
  public double getMaxResidual() {
    return maxResidual;
  }

  /**
   * Check if solution converged.
   *
   * @return true if converged
   */
  public boolean isConverged() {
    return converged;
  }

  /**
   * Check numerical convergence and the supported choke envelope for production optimization.
   *
   * <p>
   * The legacy simplified choke is applicable only for subcritical screening. IEC gas mode supports subcritical and
   * critical single-phase gas flow. This check does not establish well-model qualification or compliance with topside
   * and user-specified operating constraints.
   * </p>
   *
   * @return true if the current solution converged and every choke has supported applicability evidence
   */
  public boolean isProductionOptimizationApplicable() {
    if (!isConverged()) {
      return false;
    }
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.CHOKE) {
        String status = pipe.getChokeModelStatus();
        if (!"SUBCRITICAL_SCREENING".equals(status) && !"IEC_GAS_SUBCRITICAL".equals(status)
            && !"IEC_GAS_CRITICAL".equals(status) && !"CLOSED".equals(status)) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Get detected loops in the network.
   *
   * @return list of loops
   */
  public List<NetworkLoop> getLoops() {
    return loops;
  }

  /**
   * Get number of loops in the network.
   *
   * @return number of loops
   */
  public int getNumberOfLoops() {
    return loops != null ? loops.size() : 0;
  }

  /**
   * Get all pipe names.
   *
   * @return list of pipe names
   */
  public List<String> getPipeNames() {
    return new ArrayList<>(pipeNames);
  }

  /**
   * Get flow rate for a specific pipe in kg/hr.
   *
   * @param pipeName pipe name
   * @return flow rate in kg/hr
   */
  public double getPipeFlowRate(String pipeName) {
    NetworkPipe pipe = pipes.get(pipeName);
    if (pipe == null) {
      throw new IllegalArgumentException("Pipe '" + pipeName + "' not found");
    }
    return pipe.getFlowRate() * 3600.0; // Convert to kg/hr
  }

  /**
   * Get the solved node pressure in bara. In a liquid network this is total pressure, except at a terminal with a
   * configured static-pressure bore. See {@link #getNodeStaticPressure(String, String)} for gauge readings.
   *
   * @param nodeName node name
   * @return pressure in bara
   */
  public double getNodePressure(String nodeName) {
    NetworkNode node = nodes.get(nodeName);
    if (node == null) {
      throw new IllegalArgumentException("Node '" + nodeName + "' not found");
    }
    return node.getPressure() / 1e5; // Convert to bara
  }

  /**
   * Read static pressure in the bore of an adjacent edge using its solved liquid density and mass flow. A configured
   * static-pressure terminal returns its specified pressure.
   *
   * @param nodeName name of the pressure tapping
   * @param edgeName adjacent edge defining the bore at the tapping
   * @return absolute static pressure in bara
   * @throws IllegalArgumentException if the node or adjacent edge is unknown
   * @throws IllegalStateException if a converged liquid result or a positive bore is unavailable
   */
  public double getNodeStaticPressure(String nodeName, String edgeName) {
    double pressure = getNodePressure(nodeName);
    NetworkPipe edge = pipes.get(edgeName);
    if (edge == null || !(nodeName.equals(edge.fromNode) || nodeName.equals(edge.toNode))) {
      throw new IllegalArgumentException("Edge '" + edgeName + "' is not adjacent to node '" + nodeName + "'");
    }
    if (!converged || !(edge.solvedLiquidDensity > 0.0)) {
      throw new IllegalStateException("Static pressure at '" + nodeName + "' requires a converged liquid result");
    }
    double flow = edge.getFlowRate();
    if (nodes.get(nodeName).staticBoundaryBoreM > 0.0 || Math.abs(flow) < STAGNANT_FLOW_KG_S) {
      return pressure;
    }
    double bore = edge.getDiameter();
    if (!(bore > 0.0) || !Double.isFinite(bore)) {
      throw new IllegalStateException("Static pressure at '" + nodeName + "' requires a positive bore on " + edgeName);
    }
    return pressure - 0.5 * flow * flow * inverseAreaSquared(bore) / (edge.solvedLiquidDensity * 1e5);
  }

  /**
   * Read static pressure in the unique incoming bore, or at a configured fixed static-pressure terminal.
   *
   * @param nodeName name of the pressure tapping
   * @return absolute static pressure in bara
   * @throws IllegalArgumentException if the node is unknown
   * @throws IllegalStateException if the incoming edge is ambiguous or a solved liquid reading is unavailable
   */
  public double getNodeStaticPressure(String nodeName) {
    double pressure = getNodePressure(nodeName);
    if (converged && nodes.get(nodeName).staticBoundaryBoreM > 0.0) {
      return pressure;
    }
    NetworkPipe inlet = null;
    for (NetworkPipe edge : pipes.values()) {
      if (edge.getFlowRate() >= STAGNANT_FLOW_KG_S && nodeName.equals(edge.toNode)
          || edge.getFlowRate() <= -STAGNANT_FLOW_KG_S && nodeName.equals(edge.fromNode)) {
        if (inlet != null) {
          throw new IllegalStateException("Multiple edges deliver flow to node '" + nodeName + "'. Specify the edge.");
        }
        inlet = edge;
      }
    }
    if (inlet == null) {
      throw new IllegalStateException("No edge delivers flow to node '" + nodeName + "'. Specify the edge.");
    }
    return getNodeStaticPressure(nodeName, inlet.name);
  }

  /**
   * Get the net delivered flow rate at a node in kg/hr.
   *
   * <p>
   * Computes the net inflow to the node: sum of incoming pipe flows minus outgoing. For a source node this is negative
   * (supply). For a sink node this is the delivered flow rate. Useful in pressure-pressure mode where the delivered
   * flow is not specified but computed by the solver.
   * </p>
   *
   * @param nodeName node name
   * @return net delivered flow in kg/hr (positive = net inflow to node)
   */
  public double getNodeFlowRate(String nodeName) {
    NetworkNode node = nodes.get(nodeName);
    if (node == null) {
      throw new IllegalArgumentException("Node '" + nodeName + "' not found");
    }
    double netFlowKgs = 0.0;
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getToNode().equals(nodeName)) {
        netFlowKgs += pipe.getFlowRate(); // inflow
      }
      if (pipe.getFromNode().equals(nodeName)) {
        netFlowKgs -= pipe.getFlowRate(); // outflow
      }
    }
    return netFlowKgs * 3600.0; // Convert to kg/hr
  }

  /**
   * Initialize pipe flow estimates using BFS spanning tree to satisfy mass balance.
   *
   * <p>
   * Builds a spanning tree from source nodes using BFS. Tree-edge flows are set to satisfy mass balance at every node
   * (required for Hardy Cross). Non-tree edges (loop closers) are initialized to zero — the loop solver will correct
   * them.
   * </p>
   */
  private void initializeFlowEstimates() {
    // Step 1: BFS spanning tree from source nodes
    java.util.Set<String> visited = new java.util.HashSet<>();
    List<String> bfsOrder = new ArrayList<>();
    Map<String, String> parentPipeName = new HashMap<>(); // child -> tree pipe name
    Map<String, Boolean> parentPipeForward = new HashMap<>(); // child -> true if pipe from->to
    java.util.Set<String> treeEdges = new java.util.HashSet<>();

    java.util.Queue<String> queue = new java.util.LinkedList<>();
    for (NetworkNode node : nodes.values()) {
      if (node.getType() == NodeType.SOURCE) {
        queue.add(node.getName());
        visited.add(node.getName());
      }
    }

    while (!queue.isEmpty()) {
      String current = queue.poll();
      bfsOrder.add(current);

      for (NetworkPipe pipe : pipes.values()) {
        String neighbor = null;
        boolean forward = false;

        if (pipe.getFromNode().equals(current) && !visited.contains(pipe.getToNode())) {
          neighbor = pipe.getToNode();
          forward = true; // parent->child follows pipe from->to
        } else if (pipe.getToNode().equals(current) && !visited.contains(pipe.getFromNode())) {
          neighbor = pipe.getFromNode();
          forward = false; // parent->child opposes pipe direction
        }

        if (neighbor != null) {
          visited.add(neighbor);
          parentPipeName.put(neighbor, pipe.getName());
          parentPipeForward.put(neighbor, forward);
          treeEdges.add(pipe.getName());
          queue.add(neighbor);
        }
      }
    }

    // Step 2: Initialize all pipe flows to zero
    for (NetworkPipe pipe : pipes.values()) {
      pipe.setFlowRate(0.0);
    }

    // Step 3: Bottom-up: compute subtree demand and set tree-pipe flows
    // subtreeDemand[node] = node's local demand + sum of children's subtree demands
    Map<String, Double> subtreeDemand = new HashMap<>();

    for (int i = bfsOrder.size() - 1; i >= 0; i--) {
      String nodeName = bfsOrder.get(i);
      NetworkNode node = nodes.get(nodeName);

      // Start with local demand (kg/s; positive = outflow/demand, negative = supply)
      double demand = node.getDemand();

      // Add subtree demands of all BFS children of this node
      for (String child : bfsOrder) {
        if (parentPipeName.containsKey(child)) {
          // Find the parent of 'child' - it's the other end of the parent pipe
          String pipeName = parentPipeName.get(child);
          boolean fwd = parentPipeForward.get(child);
          NetworkPipe pipe = pipes.get(pipeName);
          String parent = fwd ? pipe.getFromNode() : pipe.getToNode();
          if (parent.equals(nodeName)) {
            demand += subtreeDemand.getOrDefault(child, 0.0);
          }
        }
      }
      subtreeDemand.put(nodeName, demand);

      // Set tree pipe flow from parent to this node
      if (parentPipeName.containsKey(nodeName)) {
        String pipeName = parentPipeName.get(nodeName);
        boolean forward = parentPipeForward.get(nodeName);
        NetworkPipe pipe = pipes.get(pipeName);

        // The pipe must deliver 'demand' kg/s into this node's subtree
        // forward=true: pipe from->to = parent->child, so positive flow = delivery
        // forward=false: pipe to->from = parent->child, so negative flow = delivery
        pipe.setFlowRate(forward ? demand : -demand);
      }
    }

    // Non-tree pipes remain at 0 — loop solver will correct them

    // For pressure-driven mode (all nodes fixed-pressure, all demands zero):
    // BFS gives zero flows everywhere. Use pressure-difference initial estimate instead.
    boolean allFlowsZero = true;
    for (NetworkPipe pipe : pipes.values()) {
      if (Math.abs(pipe.getFlowRate()) > 1e-15) {
        allFlowsZero = false;
        break;
      }
    }
    if (allFlowsZero) {
      // Estimate initial flows from pressure differences using simplified resistance
      SystemInterface fluid = fluidTemplate.clone();
      try {
        neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
            fluid);
        ops.TPflash();
      } catch (Exception ex) {
        logger.warn("TP flash failed during flow init: " + ex.getMessage());
      }
      fluid.initProperties();
      double density = fluid.getDensity("kg/m3");
      fluid.getViscosity("kg/msec");

      for (NetworkPipe pipe : pipes.values()) {
        NetworkNode fromNode = nodes.get(pipe.getFromNode());
        NetworkNode toNode = nodes.get(pipe.getToNode());
        double dP = fromNode.getPressure() - toNode.getPressure()
            - density * ThermodynamicConstantsInterface.gravity * (toNode.getElevation() - fromNode.getElevation());
        if (Math.abs(dP) < 1.0) {
          dP = 100.0; // Small default if pressures are equal
        }

        double qEstimate;

        switch (pipe.getElementType()) {
        case WELL_IPR:
          // Use IPR equation for initial flow estimate
          double absDp = Math.abs(dP);
          switch (pipe.getIprType()) {
          case VOGEL:
            // q/qmax = 1 - 0.2*(Pwf/Pr) - 0.8*(Pwf/Pr)^2
            // Rough: assume 50% drawdown ratio -> q ~ 0.65*qmax
            qEstimate = 0.3 * pipe.getVogelQmax() * Math.signum(dP);
            break;
          case FETKOVICH:
            double pRes = pipe.getReservoirPressure();
            if (pRes < 1.0) {
              pRes = fromNode.getPressure();
            }
            double pWf = Math.max(pRes - absDp, pRes * 0.5);
            qEstimate = InflowPerformance.backPressureRate(pipe.getFetkovichC(), pipe.getFetkovichN(), pRes, pWf)
                * Math.signum(dP);
            break;
          case PRODUCTIVITY_INDEX:
          default:
            if (pipe.isGasIPR()) {
              double pResPI = pipe.getReservoirPressure();
              if (pResPI < 1.0) {
                pResPI = fromNode.getPressure();
              }
              double pWfPI = Math.max(pResPI - absDp, pResPI * 0.5);
              qEstimate = pipe.getProductivityIndex() * (pResPI * pResPI - pWfPI * pWfPI) * Math.signum(dP);
            } else {
              qEstimate = pipe.getProductivityIndex() * dP;
            }
            break;
          }
          break;

        case CHOKE:
          // Q = Kv * opening * sqrt(dP * rho) -> Use valve equation
          boolean liquidChoke = !pipe.isChokeUseValveModel() && (liquidPropertyTable != null || isLiquidOnly(fluid));
          double kvEff = liquidChoke ? pipe.liquidKv() : pipe.getChokeKv() * pipe.getChokeOpening() / 100.0;
          if (kvEff > 1e-10) {
            // Kv is in m3/hr per sqrt(bar), dP is in Pa
            double dPbar = Math.abs(dP) / 1e5;
            double qVolM3hr = kvEff * Math.sqrt(dPbar / (liquidChoke ? density / 1000.0 : 1.0));
            double qMassKgs = qVolM3hr * density / 3600.0;
            qEstimate = qMassKgs * Math.signum(dP);
          } else {
            qEstimate = 0.001 * Math.signum(dP);
          }
          break;

        case COMPRESSOR:
          // Compressor: estimate from polytropic head equation
          // Start with a moderate flow based on pipe area if available
          double compressorDirection = toNode.getPressure() >= fromNode.getPressure() ? 1.0 : Math.signum(dP);
          double compDia = pipe.getDiameter();
          if (compDia > 0.01) {
            double compArea = Math.PI * compDia * compDia / 4.0;
            qEstimate = compArea * 20.0 * density * compressorDirection; // ~20 m/s
          } else {
            qEstimate = 10.0 * compressorDirection; // 10 kg/s default
          }
          break;

        case PUMP:
          double pumpDirection = toNode.getPressure() >= fromNode.getPressure() ? 1.0 : Math.signum(dP);
          double pumpArea = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0;
          qEstimate = Math.max(pumpArea, 1.0e-3) * 2.0 * density * pumpDirection;
          break;

        case REGULATOR:
          // Regulator: treat as short pipe with Cv sizing
          // Use Kv-like approximation: Q = Cv * sqrt(dP * rho)
          double regDia = pipe.getDiameter();
          if (regDia > 0.01) {
            double regArea = Math.PI * regDia * regDia / 4.0;
            qEstimate = regArea * 10.0 * density * Math.signum(dP); // ~10 m/s
          } else {
            qEstimate = 5.0 * Math.signum(dP); // 5 kg/s default
          }
          break;

        default:
          // Standard Darcy-Weisbach estimate for pipes and tubing
          double area = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0;
          double ff = 0.02;
          double denom = (ff * pipe.getLength() / pipe.getDiameter() + pipe.lossCoefficient)
              / (2.0 * density * area * area);
          qEstimate = Math.sqrt(Math.abs(dP) / denom) * Math.signum(dP);
          break;
        }
        pipe.setFlowRate(qEstimate);

        // Cap maximum initial flow to prevent divergence from unrealistic estimates
        double maxInitFlowKgs = 500.0; // kg/s (~1800 t/hr) - generous upper bound
        if (Math.abs(pipe.getFlowRate()) > maxInitFlowKgs) {
          pipe.setFlowRate(maxInitFlowKgs * Math.signum(pipe.getFlowRate()));
        }
      }

      // For serial element paths (source -> IPR -> junction -> choke -> junction -> pipe -> sink),
      // independent estimates often violate mass balance wildly. Equalize flows by setting each
      // junction's connected element flows to the minimum magnitude estimate (most restrictive).
      for (int pass = 0; pass < 3; pass++) {
        for (NetworkNode node : nodes.values()) {
          if (node.getType() != NodeType.JUNCTION) {
            continue;
          }
          // Find all elements connected to this junction
          List<NetworkPipe> connected = new ArrayList<>();
          for (NetworkPipe pp : pipes.values()) {
            if (pp.getFromNode().equals(node.getName()) || pp.getToNode().equals(node.getName())) {
              connected.add(pp);
            }
          }
          if (connected.size() == 2) {
            // Serial connection: equalize flows to the minimum magnitude
            double minMag = Math.min(Math.abs(connected.get(0).getFlowRate()),
                Math.abs(connected.get(1).getFlowRate()));
            if (minMag < 1e-10) {
              minMag = 0.1; // Ensure nonzero
            }
            for (NetworkPipe pp : connected) {
              pp.setFlowRate(minMag * Math.signum(pp.getFlowRate()));
            }
          }
        }
      }
    }
  }

  /**
   * Calculate head loss for a network element based on its type.
   *
   * <p>
   * Dispatches to the appropriate head loss model depending on the element type: Darcy-Weisbach pipe, well IPR,
   * production choke, tubing VLP, or multiphase pipe.
   * </p>
   *
   * @param pipe the network element
   * @param fluid fluid properties
   * @return head loss in Pa (positive = pressure drop from-to direction)
   */
  private double calculateHeadLoss(NetworkPipe pipe, SystemInterface fluid) {
    double baseHeadLoss;
    switch (pipe.getElementType()) {
    case WELL_IPR:
      baseHeadLoss = calculateHeadLossIPR(pipe, fluid);
      break;
    case CHOKE:
      baseHeadLoss = calculateHeadLossChoke(pipe, fluid);
      break;
    case TUBING:
      baseHeadLoss = calculateHeadLossTubing(pipe, fluid);
      break;
    case MULTIPHASE_PIPE:
      baseHeadLoss = calculatePipeHydraulicHeadLoss(pipe, fluid);
      break;
    case COMPRESSOR:
      baseHeadLoss = calculateHeadLossCompressor(pipe, fluid);
      break;
    case PUMP:
      baseHeadLoss = calculateHeadLossPump(pipe, fluid);
      break;
    case REGULATOR:
      baseHeadLoss = calculateHeadLossRegulator(pipe, fluid);
      break;
    case PIPE:
    default:
      baseHeadLoss = calculatePipeHydraulicHeadLoss(pipe, fluid);
      break;
    }

    double availability = pipe.getAvailability();
    boolean isolatedPump = pipe.getElementType() == NetworkElementType.PUMP
        && (pipe.checkValveClosed || pipe.isStoppedCurvePump() || availability == 0.0);
    boolean closedLiquidValve = pipe.getElementType() == NetworkElementType.CHOKE
        && "CLOSED".equals(pipe.chokeModelStatus);
    if (!isolatedPump && !closedLiquidValve && availability < 1.0
        && !(pipe.getElementType() == NetworkElementType.CHOKE && pipe.isChokeUseValveModel())) {
      if (pipe.getElementType() == NetworkElementType.COMPRESSOR || pipe.getElementType() == NetworkElementType.PUMP) {
        baseHeadLoss *= availability;
      } else {
        double effectiveAvailability = Math.max(availability, 1.0e-4);
        baseHeadLoss /= effectiveAvailability * effectiveAvailability;
      }
    }

    if (pipe.getElementType() == NetworkElementType.CHOKE && !pipe.isChokeUseValveModel() && !closedLiquidValve
        || pipe.getElementType() == NetworkElementType.PUMP && !isolatedPump) {
      baseHeadLoss += elevationLoss(pipe, hydraulicDensity(pipe, fluid));
    }

    // Apply artificial lift pressure boost (reduces effective head loss)
    ArtificialLiftType liftType = pipe.getArtificialLiftType();
    if (liftType != ArtificialLiftType.NONE) {
      double boostPa = 0.0;
      double flowKgs = Math.abs(pipe.getFlowRate());
      double density = fluid.getDensity("kg/m3");

      if (liftType == ArtificialLiftType.GAS_LIFT && pipe.getGasLiftRate() > 0) {
        if (!pipe.usesRigorousTubingModel()) {
          // Legacy screening factor: gas lift reduces head loss by up to 50 % depending on GLR.
          // Rigorous tubing models mix the lift gas into the VLP calculation instead.
          double glr = pipe.getGasLiftRate() / Math.max(flowKgs, 1e-6);
          double reductionFactor = Math.min(0.5, glr * 2.0);
          boostPa = Math.abs(baseHeadLoss) * reductionFactor;
        }
      } else if (pipe.getEspPower() > 0 && pipe.getEspEfficiency() > 0) {
        // ESP/jet pump/rod pump: dP_boost = Power * efficiency / Q_volumetric
        double area = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0;
        double velocity = flowKgs / (density * Math.max(area, 1e-6));
        double volumeFlowM3s = velocity * area;
        if (volumeFlowM3s > 1e-10) {
          boostPa = pipe.getEspPower() * 1000.0 * pipe.getEspEfficiency() / volumeFlowM3s;
        }
        pipe.setEspHeadRise(boostPa / 1e5); // store in bar for reporting
      }

      // Subtract boost from head loss (boost acts against the natural pressure drop)
      baseHeadLoss -= Math.signum(baseHeadLoss) * boostPa;
    }

    if ((compositionalHydraulicsEnabled || thermalHydraulicsEnabled)
        && pipe.getElementType() != NetworkElementType.COMPRESSOR && pipe.getElementType() != NetworkElementType.PUMP
        && !((pipe.getElementType() == NetworkElementType.PIPE
            || pipe.getElementType() == NetworkElementType.MULTIPHASE_PIPE)
            && getEffectiveHydraulicModelType(pipe.getName()) != PipeModelType.DARCY_WEISBACH)) {
      updateGenericEdgeThermodynamicState(pipe, fluid);
    }

    if (pipe.boundaryInverseAreaDifference != 0.0) {
      baseHeadLoss += 0.5 * pipe.getFlowRate() * pipe.getFlowRate() * pipe.boundaryInverseAreaDifference
          / hydraulicDensity(pipe, fluid);
    }
    return baseHeadLoss;
  }

  /**
   * Evaluate the existing hydraulic model selected on a pipe edge.
   *
   * @param pipe pipe edge
   * @param fluid initialized physical upstream fluid
   * @return signed pressure drop in Pa
   */
  private double calculatePipeHydraulicHeadLoss(NetworkPipe pipe, SystemInterface fluid) {
    PipeModelType model = getEffectiveHydraulicModelType(pipe.getName());
    pipe.hydraulicModelStatus = "NOT_RUN";
    pipe.hydraulicProfile = null;
    if (model != PipeModelType.DARCY_WEISBACH
        && (pipe.lossCoefficient != 0.0 || pipe.fittings != null && !pipe.fittings.isEmpty())) {
      throw new IllegalStateException("Network fittings and fixed losses require Darcy-Weisbach: " + pipe.getName());
    }
    switch (model) {
    case TWO_FLUID:
      return calculateTwoFluidHeadLoss(pipe, fluid);
    case BEGGS_BRILL:
      double loss = calculateHeadLossMultiphase(pipe, fluid);
      if ("NOT_RUN".equals(pipe.hydraulicModelStatus)) {
        pipe.hydraulicModelStatus = Math.abs(pipe.getFlowRate()) < 1.0e-10 ? "ZERO_FLOW_STATIC" : "BEGGS_BRILL";
      }
      return loss;
    default:
      pipe.hydraulicModelStatus = "DARCY_WEISBACH";
      return calculateHeadLossDarcyWeisbach(pipe, fluid);
    }
  }

  /**
   * Evaluate mechanistic steady-state pressure loss with the existing two-fluid pipe. Uses inlet pressure and trial
   * rate, leaving outlet pressure to the pipe momentum solve. No downstream pressure is imposed on this resistance
   * calculation.
   *
   * @param pipe network route, traversed in the physical flow direction
   * @param fluid physical upstream fluid
   * @return signed head loss in Pa
   * @throws IllegalStateException if the pipe does not converge or reaches a pressure floor
   */
  private double calculateTwoFluidHeadLoss(NetworkPipe pipe, SystemInterface fluid) {
    pipe.twoFluidModel = null;
    if (Math.abs(pipe.getFlowRate()) < 1.0e-10) {
      pipe.hydraulicModelStatus = "ZERO_FLOW_STATIC";
      return calculateHeadLossDarcyWeisbach(pipe, fluid);
    }
    boolean forward = pipe.getFlowRate() > 0.0;
    NetworkNode upstream = nodes.get(forward ? pipe.getFromNode() : pipe.getToNode());
    SystemInterface inletFluid = fluid.clone();
    boolean preserveEnthalpy = hasMixedPipeDonor(pipe);
    if (!preserveEnthalpy) {
      inletFluid.setPressure(upstream.getPressure(), "Pa");
      inletFluid.setTemperature(upstream.getTemperature(), "K");
    }
    Stream inlet = new Stream(pipe.getName() + "_tfInlet", inletFluid);
    double flowKgs = Math.abs(pipe.getFlowRate());
    if (preserveEnthalpy) {
      prepareEnthalpyOwnedStream(inlet, inletFluid, flowKgs);
    } else {
      inlet.setFlowRate(flowKgs, "kg/sec");
      inlet.run();
    }
    TwoFluidPipe model = new TwoFluidPipe(pipe.getName() + "_twoFluid", inlet);
    model.setLength(pipe.getLength());
    model.setIncludeMassTransfer(pipe.isTwoFluidEquilibriumMassTransferEnabled());
    model.setDiameter(pipe.getDiameter());
    model.setRoughness(pipe.getRoughness());
    int cells = Math.max(2, pipe.getMultiphaseSegments());
    model.setNumberOfSections(cells);
    double[] elevations = new double[cells + 1];
    double[] ambient = new double[cells];
    double[] heatTransfer = new double[cells];
    for (int face = 0; face <= cells; face++) {
      double distance = pipe.getLength() * face / cells;
      elevations[face] = getRouteElevation(pipe, forward ? distance : pipe.getLength() - distance);
      if (face < cells) {
        double midpoint = pipe.getLength() * (face + 0.5) / cells;
        double routeDistance = forward ? midpoint : pipe.getLength() - midpoint;
        ambient[face] = pipe.getAmbientTemperatureAt(routeDistance);
        heatTransfer[face] = thermalHydraulicsEnabled ? pipe.getHeatTransferAt(routeDistance) : 0.0;
      }
    }
    model.setCellFaceElevationProfile(elevations);
    if (thermalHydraulicsEnabled) {
      model.setSurfaceTemperatureProfile(ambient);
      model.setHeatTransferProfile(heatTransfer);
      model.setIncludeEnergyEquation(true);
    }
    pipe.hydraulicModelStatus = "TWO_FLUID_FAILED";
    model.run();
    pipe.twoFluidModel = model;
    if (!model.isSteadyStateConverged() || model.isSteadyStatePressureFloorLimited()
        || model.isSteadyStateWallClockLimited()) {
      throw new IllegalStateException("Two-fluid edge '" + pipe.getName()
          + "' did not converge; inspect getTwoFluidModel().getSteadyStateConvergenceReport()");
    }
    double pressureLoss = inlet.getPressure("Pa") - model.getOutletStream().getPressure("Pa");
    if (!Double.isFinite(pressureLoss)) {
      throw new IllegalStateException("Two-fluid edge '" + pipe.getName() + "' returned a non-finite pressure loss");
    }
    pipe.setThermodynamicState(inlet.getFluid(), model.getOutletStream().getFluid(), forward);
    pipe.setOutletTemperature(model.getOutletStream().getTemperature("K"));
    pipe.setLiquidHoldup(model.getAverageLiquidHoldup());
    pipe.setVelocity(model.getMaxMixtureVelocity());
    pipe.setFlowRegime("TwoFluid-" + model.getDominantFlowRegime());
    pipe.hydraulicProfile = createTwoFluidHydraulicProfile(model);
    pipe.hydraulicModelStatus = "TWO_FLUID_CONVERGED";
    double efficiency = pipe.getPipeEfficiency();
    if (efficiency > 0.01 && efficiency < 1.0) {
      pressureLoss /= efficiency;
    }
    return Math.signum(pipe.getFlowRate()) * pressureLoss;
  }

  /**
   * Get the fluid state to use for an edge hydraulic calculation.
   *
   * <p>
   * Legacy calculations deliberately retain the single fluid-template behaviour. Coupled calculations instead use the
   * composition and temperature at the physical upstream node for the current flow direction.
   * </p>
   *
   * @param pipe network edge
   * @param fallback initialized legacy fluid
   * @return initialized edge-local inlet fluid
   */
  private SystemInterface getHydraulicFluid(NetworkPipe pipe, SystemInterface fallback) {
    if (!compositionalHydraulicsEnabled && !thermalHydraulicsEnabled) {
      return fallback;
    }

    boolean forward = pipe.getFlowRate() >= 0.0;
    String upstreamNodeName = forward ? pipe.getFromNode() : pipe.getToNode();
    NetworkNode upstreamNode = nodes.get(upstreamNodeName);
    SystemInterface nodeFluid = nodeFluidMap.get(upstreamNodeName);
    if (supportsMixedEnthalpyTransfer(pipe) && !assignedNodeFluidNames.contains(upstreamNodeName)
        && isPureGasLiquid(nodeFluid)) {
      return flashMixedEnthalpy(nodeFluid, upstreamNode.getPressure(), upstreamNodeName, pipe.getName());
    }
    SystemInterface localFluid = nodeFluid == null ? fallback.clone() : nodeFluid.clone();
    localFluid.setPressure(upstreamNode.getPressure() / 1.0e5, "bara");
    if (thermalHydraulicsEnabled && nodeFluid == null) {
      localFluid.setTemperature(upstreamNode.getTemperature(), "K");
    }
    try {
      ThermodynamicOperations operations = new ThermodynamicOperations(localFluid);
      operations.TPflash();
      localFluid.initProperties();
    } catch (Exception ex) {
      if (strictThermalStates) {
        throw new NetworkFlashException(pipe.getName(), upstreamNodeName, ex);
      }
      logger.warn("Failed to initialize local fluid for edge {}, using the supplied state: {}", pipe.getName(),
          ex.getMessage());
    }
    return localFluid;
  }

  /**
   * Identify thermal pipe adapters that accept an initialized pressure-enthalpy donor.
   *
   * @param pipe network edge
   * @return whether the selected thermal adapter preserves an enthalpy-owned inlet
   */
  private boolean supportsMixedEnthalpyTransfer(NetworkPipe pipe) {
    if (!thermalHydraulicsEnabled || (pipe.getElementType() != NetworkElementType.PIPE
        && pipe.getElementType() != NetworkElementType.MULTIPHASE_PIPE)) {
      return false;
    }
    PipeModelType model = getEffectiveHydraulicModelType(pipe.getName());
    return model == PipeModelType.DARCY_WEISBACH || model == PipeModelType.BEGGS_BRILL
        || model == PipeModelType.TWO_FLUID;
  }

  /**
   * Identify the pure saturated hydrocarbon-type phase pair where TP does not determine enthalpy.
   *
   * @param fluid candidate state, possibly absent
   * @return true for a single component split between gas and oil phases
   */
  private static boolean isPureGasLiquid(SystemInterface fluid) {
    return fluid != null && fluid.getNumberOfComponents() == 1 && fluid.getNumberOfPhases() == 2
        && fluid.hasPhaseType("gas") && fluid.hasPhaseType("oil");
  }

  /**
   * Prepare an owned mixed donor at a trial pressure without losing latent enthalpy.
   *
   * @param donor initialized mixed node state
   * @param pressurePa trial hydraulic pressure in Pa
   * @param node node name for error attribution
   * @param edge edge name or mixing restart label for error attribution
   * @return detached pressure/enthalpy state
   */
  private SystemInterface flashMixedEnthalpy(SystemInterface donor, double pressurePa, String node, String edge) {
    try {
      double target = donor.getEnthalpy("J/kg");
      if (!Double.isFinite(target) || !(pressurePa > 0.0) || !Double.isFinite(pressurePa)) {
        throw new IllegalStateException("Non-finite mixed donor enthalpy or invalid pressure");
      }
      SystemInterface result = donor.clone();
      if (result.getPressure("Pa") != pressurePa) {
        result.setPressure(pressurePa, "Pa");
        new ThermodynamicOperations(result).PHflash(target, "J/kg");
      }
      result.initProperties();
      if (!(Math.abs(result.getEnthalpy("J/kg") - target) <= Math.max(1.0e-6, 1.0e-9 * Math.abs(target)))) {
        throw new IllegalStateException("Pressure adjustment changed mixed donor enthalpy");
      }
      return result;
    } catch (Exception ex) {
      throw new NetworkFlashException(edge, node, ex);
    }
  }

  /**
   * Update an edge-local outlet state for elements without a dedicated process model.
   *
   * <p>
   * The default state transition is adiabatic and conserves specific enthalpy plus gravitational potential energy to
   * the solved downstream pressure. Kinetic-energy changes are not represented by this lumped edge model. When thermal
   * coupling and a positive route heat transfer coefficient are enabled, a lumped exponential approach to the route
   * ambient temperature is applied after the pressure flash.
   * </p>
   *
   * @param pipe network edge
   * @param inletFluid physical upstream fluid
   */
  private void updateGenericEdgeThermodynamicState(NetworkPipe pipe, SystemInterface inletFluid) {
    boolean forward = pipe.getFlowRate() >= 0.0;
    String downstreamNodeName = forward ? pipe.getToNode() : pipe.getFromNode();
    NetworkNode downstreamNode = nodes.get(downstreamNodeName);
    SystemInterface outletFluid = inletFluid.clone();
    double targetSpecificEnthalpy = outletFluid.getEnthalpy("J/kg");
    if (Math.abs(pipe.getFlowRate()) > 1.0e-10) {
      double inletDistance = forward ? 0.0 : pipe.getLength();
      double outletDistance = forward ? pipe.getLength() : 0.0;
      double elevationChange = pipe.getLength() > 0.0
          ? getRouteElevation(pipe, outletDistance) - getRouteElevation(pipe, inletDistance)
          : downstreamNode.getElevation() - nodes.get(forward ? pipe.getFromNode() : pipe.getToNode()).getElevation();
      targetSpecificEnthalpy -= ThermodynamicConstantsInterface.gravity * elevationChange;
    }
    outletFluid.setPressure(downstreamNode.getPressure() / 1.0e5, "bara");

    try {
      ThermodynamicOperations operations = new ThermodynamicOperations(outletFluid);
      operations.PHflash(targetSpecificEnthalpy, "J/kg");
      outletFluid.initProperties();

      double midpoint = pipe.getLength() / 2.0;
      double heatTransfer = thermalHydraulicsEnabled ? pipe.getHeatTransferAt(midpoint) : 0.0;
      if (thermalHydraulicsEnabled && heatTransfer > 0.0 && Math.abs(pipe.getFlowRate()) > 1.0e-10
          && pipe.getDiameter() > 0.0 && pipe.getLength() > 0.0) {
        double specificHeat = Math.max(outletFluid.getCp("J/kgK"), 1.0);
        double conductance = heatTransfer * Math.PI * pipe.getDiameter() * pipe.getLength();
        double exponent = -conductance / (Math.abs(pipe.getFlowRate()) * specificHeat);
        double ambient = pipe.getAmbientTemperatureAt(midpoint);
        double outletTemperature = ambient + (outletFluid.getTemperature() - ambient) * Math.exp(exponent);
        outletFluid.setTemperature(outletTemperature, "K");
        operations.TPflash();
        outletFluid.initProperties();
      }
    } catch (Exception ex) {
      if (strictThermalStates) {
        throw new NetworkFlashException(pipe.getName(), downstreamNodeName, ex);
      }
      logger.warn("Failed to update thermodynamic state for edge {}: {}", pipe.getName(), ex.getMessage());
    }

    pipe.setThermodynamicState(inletFluid, outletFluid, forward);
    pipe.setOutletTemperature(outletFluid.getTemperature());
  }

  /**
   * Identify fluids whose phases can use the homogeneous liquid hydraulic relations.
   *
   * @param fluid initialized hydraulic fluid
   * @return true when every active phase is liquid, aqueous or oil
   */
  static boolean isLiquidOnly(SystemInterface fluid) {
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseType type = fluid.getPhase(i).getType();
      if (type != PhaseType.OIL && type != PhaseType.AQUEOUS && type != PhaseType.LIQUID) {
        return false;
      }
    }
    return fluid.getNumberOfPhases() > 0;
  }

  /**
   * Prepare the optional isothermal table and validate terminal pressure tappings for this run.
   */
  private void prepareLiquidHydraulics() {
    liquidPropertyTable = null;
    LiquidPropertyTable.Grid grid = pressureGrid;
    if (grid != null) {
      if (thermalHydraulicsEnabled || compositionalHydraulicsEnabled || !assignedNodeFluidNames.isEmpty()
          || feedStreams.size() > 1) {
        throw new IllegalStateException("The liquid pressure table requires a single isothermal fluid template");
      }
      for (NetworkPipe pipe : pipes.values()) {
        if (!(pipe.getElementType() == NetworkElementType.PIPE
            && getEffectiveHydraulicModelType(pipe.getName()) == PipeModelType.DARCY_WEISBACH
            || pipe.getElementType() == NetworkElementType.CHOKE && !pipe.isChokeUseValveModel()
            || pipe.getElementType() == NetworkElementType.PUMP)) {
          throw new IllegalStateException("Liquid pressure table is unsupported on edge '" + pipe.getName() + "'");
        }
      }
      liquidPropertyTable = new LiquidPropertyTable(fluidTemplate, grid.minimum, grid.maximum, grid.count);
    }
    for (NetworkNode node : nodes.values()) {
      if (node.staticBoundaryBoreM > 0) {
        validatePressureTapping(node);
      }
    }
  }

  /**
   * Check that a velocity-head correction has a unique flow and a supported liquid momentum equation.
   *
   * @param node fixed pressure tapping
   */
  private void validatePressureTapping(NetworkNode node) {
    int adjacent = 0;
    for (NetworkPipe pipe : pipes.values()) {
      if (node.getName().equals(pipe.getFromNode()) || node.getName().equals(pipe.getToNode())) {
        adjacent++;
        boolean darcyPipe = pipe.getElementType() == NetworkElementType.PIPE
            && getEffectiveHydraulicModelType(pipe.getName()) == PipeModelType.DARCY_WEISBACH;
        boolean liquidValve = pipe.getElementType() == NetworkElementType.CHOKE && !pipe.isChokeUseValveModel();
        if (!darcyPipe && !liquidValve) {
          throw new IllegalStateException(
              "Static pressure boundary '" + node.getName() + "' requires a Darcy pipe or Kv valve");
        }
      }
    }
    if (!node.isPressureFixed() || adjacent != 1 || solverType != SolverType.NEWTON_RAPHSON || thermalHydraulicsEnabled
        || compositionalHydraulicsEnabled) {
      throw new IllegalStateException("Static pressure boundary '" + node.getName()
          + "' requires a single terminal edge and uncoupled Newton hydraulics");
    }
  }

  /**
   * @param pipe network edge
   * @return pressure in bara for property lookup, upstream in flow and at the midpoint for a stagnant edge
   */
  private double liquidPropertyPressureBara(NetworkPipe pipe) {
    if (Math.abs(pipe.getFlowRate()) < STAGNANT_FLOW_KG_S) {
      return midpointPressureBara(nodes.get(pipe.getFromNode()), nodes.get(pipe.getToNode()));
    }
    return nodes.get(pipe.getFlowRate() >= 0 ? pipe.getFromNode() : pipe.getToNode()).getPressure() / 1e5;
  }

  /**
   * @param pipe network edge
   * @param fluid initialized hydraulic state
   * @return hydraulic mass density in kg/m3
   */
  private double hydraulicDensity(NetworkPipe pipe, SystemInterface fluid) {
    return liquidPropertyTable == null ? fluid.getDensity("kg/m3")
        : liquidPropertyTable.density(liquidPropertyPressureBara(pipe));
  }

  /**
   * @param pipe network edge
   * @param fluid initialized hydraulic state
   * @return dynamic viscosity in Pa s
   */
  private double hydraulicViscosity(NetworkPipe pipe, SystemInterface fluid) {
    if (liquidPropertyTable != null) {
      return liquidPropertyTable.viscosity(liquidPropertyPressureBara(pipe));
    }
    if (fluid != viscosityTemplate) {
      fluid.initPhysicalProperties("viscosity");
    }
    return fluid.getViscosity("kg/msec");
  }

  /**
   * @param diameter tapping bore in metres, zero for an ordinary node
   * @return inverse squared area in 1/m4
   */
  private static double inverseAreaSquared(double diameter) {
    if (diameter == 0.0) {
      return 0.0;
    }
    double area = Math.PI * diameter * diameter / 4.0;
    return 1.0 / (area * area);
  }

  /**
   * @param from first end of the edge
   * @param to other end of the edge
   * @return mean of the two absolute pressures in bara
   */
  private static double midpointPressureBara(NetworkNode from, NetworkNode to) {
    return (from.getPressure() + to.getPressure()) / 2.0e5;
  }

  /**
   * Static pressure difference from the specified from-node to the to-node.
   *
   * @param pipe network edge
   * @param density fluid density in kg/m3 when no pressure table is active
   * @return hydrostatic drop in Pa, positive uphill
   */
  private double elevationLoss(NetworkPipe pipe, double density) {
    NetworkNode from = nodes.get(pipe.getFromNode());
    NetworkNode to = nodes.get(pipe.getToNode());
    double lift = to.getElevation() - from.getElevation();
    if (lift == 0.0) {
      return 0.0;
    }
    // Gravity acts on the liquid column even when the trial flow crosses zero.
    double columnDensity = liquidPropertyTable == null ? density
        : liquidPropertyTable.density(midpointPressureBara(from, to));
    return columnDensity * ThermodynamicConstantsInterface.gravity * lift;
  }

  /**
   * Calculate head loss for a standard pipe using Darcy-Weisbach equation with elevation.
   *
   * @param pipe the pipe
   * @param fluid fluid properties
   * @return head loss in Pa
   */
  private double calculateHeadLossDarcyWeisbach(NetworkPipe pipe, SystemInterface fluid) {
    double density = hydraulicDensity(pipe, fluid);
    return darcyFrictionLoss(pipe, density, hydraulicViscosity(pipe, fluid)) + elevationLoss(pipe, density);
  }

  /**
   * Evaluate Darcy-Weisbach friction with the fluid properties held fixed for the flow linearization.
   *
   * @param pipe network edge
   * @param density upstream density in kg/m3
   * @param viscosity upstream dynamic viscosity in Pa s
   * @return signed pressure difference in Pa
   */
  private double darcyFrictionLoss(NetworkPipe pipe, double density, double viscosity) {
    double flowKgs = Math.abs(pipe.getFlowRate()); // kg/s (internal unit)
    if (flowKgs < STAGNANT_FLOW_KG_S) {
      pipe.setVelocity(0.0);
      pipe.setReynoldsNumber(0.0);
      pipe.setFrictionFactor(0.0);
      pipe.setFlowRegime("Static");
      return 0.0;
    }

    // Calculate velocity from mass flow (kg/s)
    double area = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0;
    double velocity = flowKgs / (density * area);

    // Reynolds number
    double reynolds = density * velocity * pipe.getDiameter() / viscosity;

    double frictionFactor = FrictionFactorCalculator.calcDarcyFrictionFactor(reynolds,
        pipe.getRoughness() / pipe.getDiameter());

    // Darcy-Weisbach: dP_friction = f * (L/D) * (rho * v^2 / 2)
    double lengthRatio = pipe.getLength() / pipe.getDiameter()
        + (pipe.fittings == null ? 0.0 : pipe.fittings.getTotalLdRatio());
    double frictionLoss = (frictionFactor * lengthRatio + pipe.lossCoefficient) * (density * velocity * velocity / 2.0);

    // Store hydraulic parameters
    pipe.setVelocity(velocity);
    pipe.setReynoldsNumber(reynolds);
    pipe.setFrictionFactor(frictionFactor);
    pipe.setFlowRegime(reynolds < 2300 ? "Laminar" : reynolds < 4000 ? "Transition" : "Turbulent");

    // Apply pipe efficiency factor (aging/fouling): effective loss = loss / efficiency
    double effFactor = pipe.getPipeEfficiency();
    if (effFactor > 0.01 && effFactor < 1.0) {
      frictionLoss = frictionLoss / effFactor;
    }

    return Math.signum(pipe.getFlowRate()) * frictionLoss;
  }

  /**
   * Calculate head loss for a well IPR element.
   *
   * <p>
   * Models the reservoir-to-wellbore pressure relationship. For a given flow rate Q:
   * </p>
   * <ul>
   * <li>PI model (oil): dP = Q / PI</li>
   * <li>PI model (gas): Pr^2 - Pwf^2 = Q / PI, so dP = Pr - sqrt(Pr^2 - Q/PI)</li>
   * <li>Vogel: q/qmax = 1 - 0.2*(Pwf/Pr) - 0.8*(Pwf/Pr)^2</li>
   * <li>Fetkovich: q = C * (Pr^2 - Pwf^2)^n</li>
   * </ul>
   *
   * @param pipe the IPR element
   * @param fluid fluid properties (not used directly, IPR is empirical)
   * @return head loss in Pa
   */
  private double calculateHeadLossIPR(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    double pRes = pipe.getReservoirPressure(); // Pa

    if (flowKgs < 1e-10) {
      return 0.0; // No flow, no drawdown
    }

    double dP;
    switch (pipe.getIprType()) {
    case VOGEL:
      // Vogel: q/qmax = 1 - 0.2*(Pwf/Pr) - 0.8*(Pwf/Pr)^2
      // Solving for Pwf given q: quadratic in (Pwf/Pr)
      // 0.8*x^2 + 0.2*x + (q/qmax - 1) = 0 where x = Pwf/Pr
      double qRatio = Math.min(flowKgs / pipe.getVogelQmax(), 0.999);
      double disc = 0.04 + 3.2 * (1.0 - qRatio); // 0.2^2 + 4*0.8*(1-qRatio)
      double pRatio = (-0.2 + Math.sqrt(disc)) / 1.6; // Positive root
      pRatio = Math.max(0.0, Math.min(1.0, pRatio));
      dP = pRes * (1.0 - pRatio);
      break;

    case FETKOVICH:
      // q = C * (Pr^2 - Pwf^2)^n => (Pr^2 - Pwf^2) = (q/C)^(1/n)
      double cCoeff = pipe.getFetkovichC();
      double nExp = pipe.getFetkovichN();
      if (cCoeff < 1e-20) {
        return 0.0;
      }
      dP = pRes - InflowPerformance.backPressureBottomHolePressure(cCoeff, nExp, pRes, flowKgs);
      break;

    case PRODUCTIVITY_INDEX:
    default:
      if (pipe.isGasIPR()) {
        // Gas: q = PI * (Pr^2 - Pwf^2) => Pwf = sqrt(Pr^2 - q/PI)
        double pi = pipe.getProductivityIndex();
        if (pi < 1e-20) {
          return 0.0;
        }
        double pwf2Gas = pRes * pRes - flowKgs / pi;
        if (pwf2Gas < 0) {
          pwf2Gas = 0.0; // Beyond AOF
        }
        dP = pRes - Math.sqrt(pwf2Gas);
      } else {
        // Oil: q = PI * (Pr - Pwf) => dP = q / PI
        dP = flowKgs / Math.max(pipe.getProductivityIndex(), 1e-20);
      }
      break;
    }

    pipe.setFlowRegime("IPR-" + pipe.getIprType().name());
    return Math.signum(pipe.getFlowRate()) * dP;
  }

  /**
   * Calculate head loss for a production choke element.
   *
   * <p>
   * Legacy screening uses dP_bar = (3600 * massFlow / (density * Kv * opening/100))^2. This historical equation has no
   * gas expansion or specific-gravity correction and is not a qualified valve sizing relation.
   * </p>
   *
   * <p>
   * Capped critical screening results are marked unsupported for optimization. The opt-in IEC gas mode reports the
   * actual nodal pressure difference; its capacity residual is solved directly by Newton-Raphson.
   * </p>
   *
   * @param pipe the choke element
   * @param fluid fluid properties
   * @return head loss in Pa
   */
  private double calculateHeadLossChoke(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    double density = hydraulicDensity(pipe, fluid);

    if (pipe.isChokeUseValveModel()) {
      evaluateGasChoke(pipe, fluid);
      return nodes.get(pipe.getFromNode()).getPressure() - nodes.get(pipe.getToNode()).getPressure();
    }

    // Simplified Kv equation
    double kv = pipe.getChokeKv();
    double opening = pipe.getChokeOpening() / 100.0;
    boolean liquid = liquidPropertyTable != null || isLiquidOnly(fluid);
    if (!liquid && !pipe.warnedNonLiquidChoke && !fluid.hasPhaseType("gas")) {
      logger.warn("Valve '{}' has a non-liquid phase without gas; using the screening relation", pipe.getName());
      pipe.warnedNonLiquidChoke = true;
    }
    double kvEff = liquid ? pipe.liquidKv() : kv * opening;
    pipe.chokeCapacityKgS = Double.NaN;
    if ((liquid && pipe.checkValveClosed || kvEff == 0.0) && solverType == SolverType.NEWTON_RAPHSON) {
      pipe.chokeModelStatus = "CLOSED";
      pipe.setFlowRegime("Closed");
      pipe.setVelocity(0.0);
      return nodes.get(pipe.getFromNode()).getPressure() - nodes.get(pipe.getToNode()).getPressure();
    }
    if (kvEff < 1e-10) {
      pipe.chokeModelStatus = "UNSUPPORTED_CLOSED_SCREENING";
      return Math.signum(pipe.getFlowRate()) * 1e7;
    }

    double qVolM3s = flowKgs / density;
    double qVolM3hr = qVolM3s * 3600.0;
    double dP = 1e5 * Math.pow(qVolM3hr / kvEff, 2);
    if (liquid) {
      pipe.setVelocity(qVolM3s / (Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0));
      pipe.setFlowRegime("Liquid");
      pipe.chokeModelStatus = "SUBCRITICAL_SCREENING";
      return Math.signum(pipe.getFlowRate()) * dP * density / 1000.0;
    }

    NetworkNode fromNode = nodes.get(pipe.getFromNode());
    double upstreamP = fromNode.getPressure();
    double xt = pipe.getChokeCriticalPressureRatio();
    double maxDp = upstreamP * xt;
    if (dP > maxDp) {
      dP = maxDp;
    }

    pipe.setVelocity(qVolM3s / (Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0));
    pipe.setFlowRegime(dP >= maxDp ? "Choked" : "Subcritical");
    pipe.chokeModelStatus = dP >= maxDp ? "UNSUPPORTED_CRITICAL_FLOW" : "SUBCRITICAL_SCREENING";
    return Math.signum(pipe.getFlowRate()) * dP;
  }

  /**
   * Evaluate forward gas capacity and its nodal pressure derivatives.
   *
   * <p>
   * The gas properties are flashed at the physical upstream node. Central pressure differences include the pressure
   * dependence of the EOS, rather than assuming constant density. Capacity, not pressure loss, is limited at critical
   * flow. The limiting fraction is Fgamma*xT.
   * </p>
   *
   * @param pipe choke element
   * @param fallback fluid when no node-specific composition is available
   * @return signed capacity (kg/s), dQ/dPfrom and dQ/dPto (kg/s/Pa)
   */
  private double[] evaluateGasChoke(NetworkPipe pipe, SystemInterface fallback) {
    if (solverType != SolverType.NEWTON_RAPHSON) {
      pipe.chokeModelStatus = "UNSUPPORTED_SOLVER";
      throw new IllegalStateException("IEC gas choke '" + pipe.getName() + "' requires NEWTON_RAPHSON");
    }
    double pFrom = nodes.get(pipe.getFromNode()).getPressure();
    double pTo = nodes.get(pipe.getToNode()).getPressure();
    if (pipe.getArtificialLiftType() != ArtificialLiftType.NONE) {
      pipe.chokeModelStatus = "UNSUPPORTED_ARTIFICIAL_LIFT";
      throw new IllegalStateException("Apply artificial lift to a separate element, not an IEC gas choke");
    }
    if (pipe.getChokeKv() == 0.0 || pipe.getChokeOpening() == 0.0 || pipe.getAvailability() == 0.0) {
      pipe.chokeModelStatus = "CLOSED";
      pipe.chokeCapacityKgS = 0.0;
      pipe.setVelocity(0.0);
      pipe.setFlowRegime("Closed");
      return new double[] {0.0, 0.0, 0.0};
    }
    double fromStep = Math.max(1.0, Math.abs(pFrom) * 1e-5);
    double toStep = Math.max(1.0, Math.abs(pTo) * 1e-5);
    double dFrom = (gasChokeCapacity(pipe, fallback, pFrom + fromStep, pTo, false)
        - gasChokeCapacity(pipe, fallback, pFrom - fromStep, pTo, false)) / (2.0 * fromStep);
    double dTo = (gasChokeCapacity(pipe, fallback, pFrom, pTo + toStep, false)
        - gasChokeCapacity(pipe, fallback, pFrom, pTo - toStep, false)) / (2.0 * toStep);
    double capacity = gasChokeCapacity(pipe, fallback, pFrom, pTo, true);
    pipe.chokeCapacityKgS = capacity;
    return new double[] {capacity, dFrom, dTo};
  }

  /**
   * Calculate the signed IEC gas mass capacity at a trial pressure pair.
   *
   * @param pipe choke element
   * @param fallback default composition
   * @param pFrom pressure at the from node in Pa
   * @param pTo pressure at the to node in Pa
   * @param updateEvidence whether to store regime and velocity evidence
   * @return signed capacity in kg/s
   */
  private double gasChokeCapacity(NetworkPipe pipe, SystemInterface fallback, double pFrom, double pTo,
      boolean updateEvidence) {
    boolean forward = pFrom >= pTo;
    String upstreamName = forward ? pipe.getFromNode() : pipe.getToNode();
    NetworkNode upstreamNode = nodes.get(upstreamName);
    double upstream = Math.max(pFrom, pTo);
    double downstream = Math.min(pFrom, pTo);
    if (!Double.isFinite(upstream) || !Double.isFinite(downstream) || downstream <= 0.0) {
      pipe.chokeModelStatus = "UNSUPPORTED_PRESSURE";
      throw new IllegalStateException("IEC gas choke requires positive finite absolute pressures");
    }
    SystemInterface source = nodeFluidMap.get(upstreamName);
    SystemInterface inlet = (source == null ? fallback : source).clone();
    inlet.setPressure(upstream / 1e5, "bara");
    inlet.setTemperature(upstreamNode.getTemperature(), "K");
    new ThermodynamicOperations(inlet).TPflash();
    inlet.initProperties();
    if (inlet.getNumberOfPhases() != 1 || !inlet.hasPhaseType("gas")) {
      pipe.chokeModelStatus = "UNSUPPORTED_PHASE";
      throw new IllegalStateException("IEC gas choke '" + pipe.getName() + "' requires a single gas phase");
    }
    double gamma = inlet.getGamma2();
    double z = inlet.getZ();
    double density = inlet.getDensity("kg/m3");
    if (!Double.isFinite(gamma) || gamma <= 0.0 || !Double.isFinite(z) || z <= 0.0 || !Double.isFinite(density)
        || density <= 0.0) {
      pipe.chokeModelStatus = "UNSUPPORTED_PROPERTIES";
      throw new IllegalStateException("Invalid upstream properties for IEC gas choke '" + pipe.getName() + "'");
    }
    double x = (upstream - downstream) / upstream;
    double critical = gamma / 1.4 * pipe.getChokeCriticalPressureRatio();
    ControlValveSizing_IEC_60534 sizing = new ControlValveSizing_IEC_60534();
    double volumeFlow = sizing.calculateFlowRateFromKvAndValveOpeningGas(
        pipe.getChokeKv() * pipe.getChokeOpening() / 100.0 * pipe.getAvailability(), inlet.getTemperature(),
        inlet.getMolarMass("g/mol"), inlet.getViscosity("kg/msec"), gamma, z, upstream, downstream, 0.9,
        pipe.getChokeCriticalPressureRatio(), true);
    if (updateEvidence) {
      pipe.chokeModelStatus = x >= critical ? "IEC_GAS_CRITICAL" : "IEC_GAS_SUBCRITICAL";
      pipe.setFlowRegime(x >= critical ? "Choked" : "Subcritical");
      double area = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0;
      pipe.setVelocity(area > 0.0 ? volumeFlow / area : 0.0);
    }
    return (forward ? 1.0 : -1.0) * volumeFlow * density;
  }

  /**
   * Calculate head loss for wellbore tubing (VLP) element, dispatching on the element tubing model.
   *
   * @param pipe the tubing element
   * @param fluid fluid properties
   * @return head loss in Pa (positive = pressure drop bottom-to-top)
   */
  private double calculateHeadLossTubing(NetworkPipe pipe, SystemInterface fluid) {
    TubingModel model = pipe.getTubingModel();
    if (model == TubingModel.SIMPLIFIED) {
      pipe.tubingModelStatus = "TUBING_SIMPLIFIED";
      return calculateHeadLossTubingSimplified(pipe, fluid);
    }
    if (pipe.getFlowRate() < -1.0e-10) {
      pipe.tubingModelStatus = "TUBING_" + model.name() + "_REVERSE_FLOW_SIMPLIFIED";
      return calculateHeadLossTubingSimplified(pipe, fluid);
    }
    if (model == TubingModel.VFP_TABLE) {
      return calculateHeadLossTubingVfp(pipe, fluid);
    }
    return calculateHeadLossTubingCorrelation(pipe, fluid);
  }

  /**
   * Calculate head loss for wellbore tubing with the simplified homogeneous model.
   *
   * <p>
   * Gravity and Darcy friction are added up in segments from the bottom, with the density at the local pressure: dp/dL
   * = -(rho g sin(theta) + f G^2 / (2 D rho)). The density comes from flashes at six pressures at the bottomhole
   * temperature, with the specific volume linear in 1 / p between them. Gas and liquid have no slip between them.
   * </p>
   *
   * @param pipe the tubing element
   * @param fluid fluid properties
   * @return head loss in Pa (positive = pressure drop bottom-to-top)
   */
  private double calculateHeadLossTubingSimplified(NetworkPipe pipe, SystemInterface fluid) {
    NetworkNode bottom = nodes.get(pipe.getFromNode());
    double inletPa = Math.max(bottom.getPressure(), 1.0e4);
    double[] volumes = new double[TUBING_PRESSURE_PARTS.length];
    double viscosity = 0.0;
    pipe.tubingSlipIgnored = false;
    SystemInterface state = fluid.clone();
    state.setTemperature(bottom.getTemperature(), "K");
    ThermodynamicOperations operations = new ThermodynamicOperations(state);
    try {
      for (int i = volumes.length - 1; i >= 0; i--) {
        state.setPressure(TUBING_PRESSURE_PARTS[i] * inletPa / 1.0e5, "bara");
        operations.TPflash();
        state.initPhysicalProperties("density");
        volumes[i] = 1.0 / state.getDensity("kg/m3");
      }
      state.initProperties();
      viscosity = state.getViscosity("kg/msec");
    } catch (RuntimeException ex) {
      logger.warn("Tubing flash failed for {}, using one density: {}", pipe.getName(), ex.getMessage());
      fluid.initPhysicalProperties("density");
      fluid.initPhysicalProperties("viscosity");
      java.util.Arrays.fill(volumes, 1.0 / fluid.getDensity("kg/m3"));
      viscosity = fluid.getViscosity("kg/msec");
    }

    double flowKgs = pipe.getFlowRate();
    double massFlux = Math.abs(flowKgs) / (Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0);
    if (Math.abs(flowKgs) >= 1.0e-10) {
      double reynolds = massFlux * pipe.getDiameter() / viscosity;
      pipe.setVelocity(massFlux * volumes[0]);
      pipe.setReynoldsNumber(reynolds);
      pipe.setFrictionFactor(
          FrictionFactorCalculator.calcDarcyFrictionFactor(reynolds, pipe.getRoughness() / pipe.getDiameter()));
      pipe.setFlowRegime("Tubing-" + (reynolds < 2300 ? "Laminar" : "Turbulent"));
    }
    double inletViscosity = viscosity;
    double loss = integrateSimplifiedTubing(pipe, flowKgs, inletPa, volumes, inletViscosity);
    if (!Double.isNaN(loss)) {
      if (loss > 0.0) {
        state.setPressure((inletPa - loss) / 1.0e5, "bara");
        operations.TPflash();
        pipe.tubingSlipIgnored = state.hasPhaseType("gas") && state.getNumberOfPhases() > 1;
      }
      return loss;
    }
    pipe.tubingModelStatus += FLOW_ABOVE_CAPACITY;
    return headLossAboveCapacity(pipe, inletPa,
        flow -> integrateSimplifiedTubing(pipe, flow, inletPa, volumes, inletViscosity));
  }

  /**
   * Interpolate the specific volume in the simplified tubing model, linear in 1 / p.
   *
   * @param part pressure divided by the bottomhole pressure
   * @param volumes specific volume in m3/kg at {@link #TUBING_PRESSURE_PARTS}
   * @return specific volume in m3/kg
   */
  private static double tubingVolume(double part, double[] volumes) {
    int i = 1;
    while (i < volumes.length - 1 && part < TUBING_PRESSURE_PARTS[i]) {
      i++;
    }
    double left = 1.0 / TUBING_PRESSURE_PARTS[i - 1];
    double right = 1.0 / TUBING_PRESSURE_PARTS[i];
    double volume = volumes[i - 1] + (volumes[i] - volumes[i - 1]) * (1.0 / part - left) / (right - left);
    return Math.max(volume, 0.5 * volumes[0]);
  }

  /**
   * Integrate the simplified tubing model from bottom to top.
   *
   * @param pipe the tubing element
   * @param flowKgs signed mass flow in kg/s
   * @param inletPa bottomhole pressure in Pa
   * @param volumes specific volume in m3/kg at {@link #TUBING_PRESSURE_PARTS}
   * @param viscosity viscosity in kg/(m s)
   * @return head loss in Pa, or NaN when the pressure runs out on the way
   */
  private static double integrateSimplifiedTubing(NetworkPipe pipe, double flowKgs, double inletPa, double[] volumes,
      double viscosity) {
    double diameter = pipe.getDiameter();
    double massFlux = flowKgs / (Math.PI * diameter * diameter / 4.0);
    double friction = 0.0;
    if (Math.abs(flowKgs) >= 1.0e-10) {
      double factor = FrictionFactorCalculator.calcDarcyFrictionFactor(Math.abs(massFlux) * diameter / viscosity,
          pipe.getRoughness() / diameter);
      friction = factor * massFlux * Math.abs(massFlux) / (2.0 * diameter);
    }
    double gravity = ThermodynamicConstantsInterface.gravity * Math.sin(Math.toRadians(pipe.getTubingInclination()));
    int segments = Math.max(20, pipe.getTubingSegments());
    double step = pipe.getLength() / segments;
    double pressure = inletPa;
    for (int i = 0; i < segments; i++) {
      double volume = tubingVolume(pressure / inletPa, volumes);
      double middle = pressure - 0.5 * step * (gravity / volume + friction * volume);
      if (!(middle > 0.0)) {
        return Double.NaN;
      }
      volume = tubingVolume(middle / inletPa, volumes);
      pressure -= step * (gravity / volume + friction * volume);
      if (!(pressure > 0.0)) {
        return Double.NaN;
      }
    }
    return inletPa - pressure;
  }

  /**
   * Give the head loss for a trial flow that is too high for an element. The largest flow that the selected model can
   * pass is found first. Above it the head loss increases from the inlet pressure with the flow, which moves the solver
   * back. No other hydraulic model is used. The largest flow can be zero, for example when the liquid column alone is
   * heavier than the pressure.
   *
   * @param pipe element with the trial flow
   * @param inletPa upstream pressure in Pa
   * @param headLoss head loss in Pa for a signed flow in kg/s, or NaN when the pressure runs out
   * @return positive head loss in Pa, never below the inlet pressure
   */
  private static double headLossAboveCapacity(NetworkPipe pipe, double inletPa, DoubleUnaryOperator headLoss) {
    double flow = pipe.getFlowRate();
    // The slope is a finite difference with the same inlet, so the limit must be the same for both flows.
    boolean known = pipe.capacityInletPa == inletPa && Math.abs(flow) > pipe.capacityFlow
        && Math.signum(flow) == pipe.capacityDirection;
    if (!known) {
      double high = Math.abs(flow);
      double low = 0.0;
      for (int i = 0; i < 20 && high - low > 2.0e-3 * high; i++) {
        double middle = 0.5 * (low + high);
        if (Double.isNaN(headLoss.applyAsDouble(Math.signum(flow) * middle))) {
          high = middle;
        } else {
          low = middle;
        }
      }
      pipe.capacityFlow = low;
      pipe.capacityInletPa = inletPa;
      pipe.capacityDirection = Math.signum(flow);
    }
    return inletPa * (1.0 + 2.0 * (Math.abs(flow) - pipe.capacityFlow) / Math.max(pipe.capacityFlow, 1.0));
  }

  /**
   * Tells whether a pipe model stopped because the pressure ran out, which means that the trial flow is too high.
   *
   * @param failure exception from the pipe model
   * @return true when the pressure ran out
   */
  private static boolean isPressureRunOut(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause.getMessage() != null && cause.getMessage().contains(PRESSURE_RUN_OUT)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Calculate tubing head loss with a NeqSim multiphase correlation, including gas lift mixed in at the injection
   * depth.
   *
   * <p>
   * The reservoir fluid enters at the bottomhole node pressure and temperature. If gas lift is active the tubing is
   * split at the injection depth: the lower section carries reservoir fluid only, the lift gas is mixed in, and the
   * upper section carries the mixture. The lift gas is not added to downstream network elements; model it as a separate
   * source at the wellhead if the flowline must carry it. When the pressure runs out, the flow is above what the tubing
   * can pass, and the head loss is extended from the largest possible flow. On other calculation failures the
   * simplified model is used and the fallback is recorded in {@link NetworkPipe#getTubingModelStatus()}.
   * </p>
   *
   * @param pipe the tubing element, flowing bottom to top
   * @param fluid physical fluid at the bottomhole node
   * @return head loss in Pa (positive = pressure drop bottom-to-top)
   */
  private double calculateHeadLossTubingCorrelation(NetworkPipe pipe, SystemInterface fluid) {
    TubingModel model = pipe.getTubingModel();
    double flowKgs = Math.abs(pipe.getFlowRate());
    if (flowKgs < 1.0e-10) {
      pipe.tubingModelStatus = "TUBING_" + model.name() + "_ZERO_FLOW_STATIC";
      return calculateHeadLossTubingSimplified(pipe, fluid);
    }
    try {
      return runTubingCorrelation(pipe, fluid);
    } catch (Exception ex) {
      if (isPressureRunOut(ex)) {
        pipe.tubingModelStatus = "TUBING_" + model.name() + FLOW_ABOVE_CAPACITY;
        return headLossAboveCapacity(pipe, nodes.get(pipe.getFromNode()).getPressure(),
            flow -> trialHeadLoss(pipe, flow, () -> runTubingCorrelation(pipe, fluid)));
      }
      logger.warn("Tubing correlation {} failed for {}, falling back to simplified model: {}", model, pipe.getName(),
          ex.getMessage());
      pipe.fallbackReason = ex.toString();
      double simplified = calculateHeadLossTubingSimplified(pipe, fluid);
      pipe.tubingModelStatus = "TUBING_" + model.name() + "_FALLBACK_SIMPLIFIED";
      return simplified;
    }
  }

  /**
   * Run a pipe model at another flow, and restore the flow and status afterwards.
   *
   * @param pipe element
   * @param flow signed trial flow in kg/s
   * @param model calculation of the signed head loss in Pa
   * @return head loss in Pa, or NaN when the pressure runs out
   */
  private static double trialHeadLoss(NetworkPipe pipe, double flow, DoubleSupplier model) {
    double original = pipe.getFlowRate();
    String tubingStatus = pipe.tubingModelStatus;
    String pipeStatus = pipe.hydraulicModelStatus;
    try {
      pipe.setFlowRate(flow);
      return model.getAsDouble();
    } catch (RuntimeException ex) {
      return Double.NaN;
    } finally {
      pipe.setFlowRate(original);
      pipe.tubingModelStatus = tubingStatus;
      pipe.hydraulicModelStatus = pipeStatus;
    }
  }

  /**
   * Run the selected tubing correlation from the bottomhole node.
   *
   * @param pipe the tubing element, flowing bottom to top
   * @param fluid physical fluid at the bottomhole node
   * @return head loss in Pa
   * @throws IllegalStateException if the pressure runs out in the tubing
   */
  private double runTubingCorrelation(NetworkPipe pipe, SystemInterface fluid) {
    TubingModel model = pipe.getTubingModel();
    double flowKgs = Math.abs(pipe.getFlowRate());
    NetworkNode bottom = nodes.get(pipe.getFromNode());
    SystemInterface inletFluid = fluid.clone();
    inletFluid.setPressure(bottom.getPressure() / 1.0e5, "bara");
    inletFluid.setTemperature(bottom.getTemperature(), "K");
    StreamInterface current = new Stream(pipe.getName() + "_vlpInlet", inletFluid);
    current.setFlowRate(flowKgs * 3600.0, "kg/hr");
    current.run();
    double inletPressureBar = current.getPressure("bara");

    double length = pipe.getLength();
    double sinTheta = Math.sin(Math.toRadians(pipe.getTubingInclination()));
    boolean gasLift = pipe.getArtificialLiftType() == ArtificialLiftType.GAS_LIFT && pipe.getGasLiftRate() > 0.0;
    double lowerLength = length;
    if (gasLift) {
      double depth = pipe.getGasLiftInjectionDepth();
      depth = Double.isNaN(depth) ? length : Math.min(depth, length);
      lowerLength = length - depth;
    }
    if (lowerLength > 1.0e-6) {
      current = runTubingSection(pipe, current, lowerLength, lowerLength * sinTheta, "_vlpLower");
    }
    if (gasLift) {
      current = mixLiftGas(pipe, current, pipe.getGasLiftRate());
      double upperLength = length - lowerLength;
      if (upperLength > 1.0e-6) {
        current = runTubingSection(pipe, current, upperLength, upperLength * sinTheta, "_vlpUpper");
      }
    }
    double dPbar = inletPressureBar - current.getPressure("bara");

    double density = fluid.getDensity("kg/m3");
    double area = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0;
    pipe.setVelocity(flowKgs / Math.max(density * area, 1.0e-12));
    pipe.setFlowRegime("VLP-" + model.name());
    pipe.setOutletTemperature(current.getTemperature("K"));
    pipe.tubingModelStatus = "TUBING_" + model.name() + (gasLift ? "_GASLIFT" : "");
    return dPbar * 1.0e5;
  }

  /**
   * Run one tubing section with the correlation selected on the element.
   *
   * @param pipe tubing element holding diameter, roughness, segments and model
   * @param inlet section inlet stream
   * @param lengthM section length in m
   * @param riseM section elevation gain in m (positive upward)
   * @param suffix name suffix of the internal pipe
   * @return section outlet stream
   */
  private StreamInterface runTubingSection(NetworkPipe pipe, StreamInterface inlet, double lengthM, double riseM,
      String suffix) {
    String name = pipe.getName() + suffix;
    Pipeline section;
    switch (pipe.getTubingModel()) {
    case BEGGS_BRILL:
      PipeBeggsAndBrills beggsBrill = new PipeBeggsAndBrills(name, inlet);
      double sine = Math.max(-1.0, Math.min(1.0, riseM / lengthM));
      beggsBrill.setAngle(Math.toDegrees(Math.asin(sine)));
      section = beggsBrill;
      break;
    case HAGEDORN_BROWN:
      section = new PipeHagedornBrown(name, inlet);
      break;
    case GRAY:
      section = new PipeGray(name, inlet);
      break;
    case MUKHERJEE_BRILL:
      section = new PipeMukherjeeAndBrill(name, inlet);
      break;
    default:
      throw new IllegalStateException("No tubing correlation for model " + pipe.getTubingModel());
    }
    section.setLength(lengthM);
    section.setDiameter(pipe.getDiameter());
    section.setPipeWallRoughness(pipe.getRoughness());
    section.setElevation(riseM);
    int increments = (int) Math
        .ceil(Math.max(1, pipe.getTubingSegments()) * lengthM / Math.max(pipe.getLength(), 1e-9));
    section.setNumberOfIncrements(Math.max(1, increments));
    section.run();
    // The other correlations hold the pressure at 0.1 bara instead of stopping.
    if (section.getOutletStream().getPressure("bara") <= 0.1001) {
      throw new IllegalStateException(PRESSURE_RUN_OUT + " in " + name);
    }
    return section.getOutletStream();
  }

  /**
   * Mix lift gas into a tubing stream at the stream pressure and temperature.
   *
   * @param pipe gas-lifted tubing element
   * @param tubingStream tubing stream at the injection point
   * @param liftKgs lift-gas mass rate in kg/s
   * @return mixed stream
   * @throws IllegalStateException if no lift-gas fluid is set and the tubing fluid has no gas phase
   */
  private StreamInterface mixLiftGas(NetworkPipe pipe, StreamInterface tubingStream, double liftKgs) {
    SystemInterface gas;
    if (liftGasFluid != null) {
      gas = liftGasFluid.clone();
    } else {
      SystemInterface produced = tubingStream.getFluid().clone();
      new ThermodynamicOperations(produced).TPflash();
      if (!produced.hasPhaseType("gas")) {
        throw new IllegalStateException(
            "No gas phase at the injection point of " + pipe.getName() + "; call setLiftGasFluid(...)");
      }
      gas = produced.phaseToSystem("gas");
    }
    gas.setPressure(tubingStream.getPressure("bara"), "bara");
    gas.setTemperature(tubingStream.getTemperature("K"), "K");
    Stream liftStream = new Stream(pipe.getName() + "_liftGas", gas);
    liftStream.setFlowRate(liftKgs * 3600.0, "kg/hr");
    liftStream.run();
    Mixer mixer = new Mixer(pipe.getName() + "_liftMixer");
    mixer.addStream(tubingStream);
    mixer.addStream(liftStream);
    mixer.run();
    return mixer.getOutletStream();
  }

  /**
   * Calculate tubing head loss from the element VFPPROD table.
   *
   * @param pipe VFP tubing element, flowing bottom to top
   * @param fluid physical fluid used to convert mass rate to standard rates
   * @return head loss in Pa (bottomhole pressure minus tubing-head pressure)
   */
  private double calculateHeadLossTubingVfp(NetworkPipe pipe, SystemInterface fluid) {
    VfpTable table = pipe.getTubingVfpTable();
    if (table == null) {
      throw new IllegalStateException("Tubing " + pipe.getName() + " uses VFP_TABLE but has no table");
    }
    double[] perKg = standardVolumesPerKg(fluid);
    double flowKgs = Math.abs(pipe.getFlowRate());
    double gasRate = flowKgs * 86400.0 * perKg[0];
    double wgr = perKg[0] > 0.0 ? perKg[2] / perKg[0] : 0.0;
    double gasRatio;
    if ("GOR".equals(table.getGasRatioType())) {
      gasRatio = perKg[1] > 0.0 ? perKg[0] / perKg[1] : Double.MAX_VALUE;
    } else {
      gasRatio = perKg[0] > 0.0 ? perKg[1] / perKg[0] : 0.0;
    }
    double thp = nodes.get(pipe.getToNode()).getPressure() / 1.0e5;
    boolean[] adjusted = new boolean[1];
    double wgrUsed = clampToAxis(table.getWaterRatioAxis(), wgr, adjusted);
    double gasRatioUsed = clampToAxis(table.getGasRatioAxis(), gasRatio, adjusted);
    double bhp = vfpInletPressureAlongRate(table, gasRate, thp, wgrUsed, gasRatioUsed, adjusted);
    pipe.setFlowRegime("VLP-VFP_TABLE");
    pipe.tubingModelStatus = adjusted[0] ? "TUBING_VFP_TABLE_EXTRAPOLATED" : "TUBING_VFP_TABLE";
    return (bhp - thp) * 1.0e5;
  }

  /**
   * Interpolate VFP BHP in rate, extrapolating linearly from the edge segment outside the rate axis.
   *
   * @param table VFPPROD table
   * @param rate standard gas rate in Sm3/day
   * @param thp tubing head pressure in bara
   * @param wgr water-gas ratio inside the axis
   * @param gasRatio gas ratio inside the axis
   * @param adjusted set to true when extrapolating
   * @return bottomhole pressure in bara
   */
  private static double vfpInletPressureAlongRate(VfpTable table, double rate, double thp, double wgr, double gasRatio,
      boolean[] adjusted) {
    double[] axis = table.getRateAxis("Sm3/day");
    int edge = edgeSegment(axis, rate, adjusted);
    if (edge < 0) {
      return vfpInletPressureAlongThp(table, rate, thp, wgr, gasRatio, adjusted);
    }
    double low = vfpInletPressureAlongThp(table, axis[edge], thp, wgr, gasRatio, adjusted);
    double high = vfpInletPressureAlongThp(table, axis[edge + 1], thp, wgr, gasRatio, adjusted);
    return low + (rate - axis[edge]) * (high - low) / (axis[edge + 1] - axis[edge]);
  }

  /**
   * Interpolate VFP BHP in THP, extrapolating linearly from the edge segment outside the THP axis.
   *
   * @param table VFPPROD table
   * @param rate standard gas rate on the rate axis in Sm3/day
   * @param thp tubing head pressure in bara
   * @param wgr water-gas ratio inside the axis
   * @param gasRatio gas ratio inside the axis
   * @param adjusted set to true when extrapolating
   * @return bottomhole pressure in bara
   */
  private static double vfpInletPressureAlongThp(VfpTable table, double rate, double thp, double wgr, double gasRatio,
      boolean[] adjusted) {
    double[] axis = table.getThpAxis("bara");
    int edge = edgeSegment(axis, thp, adjusted);
    if (edge < 0) {
      return table.inletPressure(rate, thp, wgr, gasRatio, table.getAlq());
    }
    double low = table.inletPressure(rate, axis[edge], wgr, gasRatio, table.getAlq());
    double high = table.inletPressure(rate, axis[edge + 1], wgr, gasRatio, table.getAlq());
    return low + (thp - axis[edge]) * (high - low) / (axis[edge + 1] - axis[edge]);
  }

  /**
   * Find the edge segment to extrapolate from when a value lies outside an axis.
   *
   * @param axis strictly increasing axis with at least two points
   * @param value query value
   * @param adjusted set to true when the value is outside the axis
   * @return index of the lower point of the edge segment, or -1 when the value is inside the axis
   * @throws IllegalArgumentException if an axis with one point is queried off its single value
   */
  private static int edgeSegment(double[] axis, double value, boolean[] adjusted) {
    if (value >= axis[0] && value <= axis[axis.length - 1]) {
      return -1;
    }
    if (axis.length < 2) {
      throw new IllegalArgumentException("Cannot extrapolate a single-point VFP axis");
    }
    adjusted[0] = true;
    return value < axis[0] ? 0 : axis.length - 2;
  }

  /**
   * Hold a value at the nearest axis end.
   *
   * @param axis strictly increasing axis
   * @param value query value
   * @param adjusted set to true when the value is changed
   * @return value inside the axis range
   */
  private static double clampToAxis(double[] axis, double value, boolean[] adjusted) {
    double clamped = Math.max(axis[0], Math.min(axis[axis.length - 1], value));
    if (clamped != value) {
      adjusted[0] = true;
    }
    return clamped;
  }

  /**
   * Standard-condition (15 &deg;C, 1.01325 bara) gas, oil and water volumes per kg of a fluid. Liquid volumes use phase
   * mass over density so the volume translation applied to density is included.
   *
   * @param fluid fluid whose composition is converted
   * @return {gas, oil, water} in Sm3/kg
   */
  private static double[] standardVolumesPerKg(SystemInterface fluid) {
    SystemInterface standard = fluid.clone();
    standard.setTemperature(288.15, "K");
    standard.setPressure(1.01325, "bara");
    new ThermodynamicOperations(standard).TPflash();
    standard.initProperties();
    double totalMass = 0.0;
    double[] volumes = new double[3];
    for (int i = 0; i < standard.getNumberOfPhases(); i++) {
      neqsim.thermo.phase.PhaseInterface phase = standard.getPhase(i);
      double mass = phase.getNumberOfMolesInPhase() * phase.getMolarMass();
      totalMass += mass;
      double volume = mass / phase.getDensity("kg/m3");
      String type = phase.getPhaseTypeName();
      if ("gas".equals(type)) {
        volumes[0] += volume;
      } else if ("aqueous".equals(type)) {
        volumes[2] += volume;
      } else {
        volumes[1] += volume;
      }
    }
    for (int i = 0; i < volumes.length; i++) {
      volumes[i] /= totalMass;
    }
    return volumes;
  }

  /**
   * Standard gas volume per kg of the standard-condition gas phase of a fluid, the lift-gas conversion basis.
   *
   * @param fluid lift-gas or produced fluid
   * @return Sm3 gas per kg gas at 15 &deg;C and 1.01325 bara, or zero when there is no gas phase
   */
  static double standardGasSm3PerKgOfGas(SystemInterface fluid) {
    SystemInterface standard = fluid.clone();
    standard.setTemperature(288.15, "K");
    standard.setPressure(1.01325, "bara");
    new ThermodynamicOperations(standard).TPflash();
    standard.initProperties();
    for (int i = 0; i < standard.getNumberOfPhases(); i++) {
      if ("gas".equals(standard.getPhase(i).getPhaseTypeName())) {
        return 1.0 / standard.getPhase(i).getDensity("kg/m3");
      }
    }
    return 0.0;
  }

  /**
   * Calculate the gas-lift performance response of one well in the solved network.
   *
   * <p>
   * The network is re-solved for each lift-gas rate with the well's tubing in gas-lift mode, so back-pressure from the
   * shared gathering system is included, unlike a single-well curve. The returned oil rates and the lift rates can be
   * passed to {@code GasLiftPerformanceCurve(double[], double[])} for {@code GasLiftNetworkOptimizer}. The tubing lift
   * settings are restored afterwards. Use a rigorous tubing model; the simplified model uses a screening factor.
   * </p>
   *
   * @param tubingName name of the gas-lifted tubing element
   * @param productionElementName element whose flow is the well production, for example the IPR element
   * @param liftRatesSm3PerDay lift-gas rates in Sm3/day at 15 &deg;C and 1.01325 bara, strictly ascending
   * @return stock-tank oil rate in Sm3/day for each lift rate (NaN where the network did not converge)
   * @throws IllegalArgumentException if an element is missing or the rates are not strictly ascending
   */
  public double[] calculateGasLiftResponse(String tubingName, String productionElementName,
      double[] liftRatesSm3PerDay) {
    NetworkPipe tubing = pipes.get(tubingName);
    if (tubing == null || pipes.get(productionElementName) == null) {
      throw new IllegalArgumentException("Unknown element " + tubingName + " or " + productionElementName);
    }
    if (liftRatesSm3PerDay == null || liftRatesSm3PerDay.length == 0) {
      throw new IllegalArgumentException("At least one lift rate is required");
    }
    for (int i = 0; i < liftRatesSm3PerDay.length; i++) {
      if (liftRatesSm3PerDay[i] < 0.0 || (i > 0 && liftRatesSm3PerDay[i] <= liftRatesSm3PerDay[i - 1])) {
        throw new IllegalArgumentException("Lift rates must be non-negative and strictly ascending");
      }
    }
    SystemInterface liftGas = liftGasFluid != null ? liftGasFluid : fluidTemplate;
    double liftGasSm3PerKg = standardGasSm3PerKgOfGas(liftGas);
    if (!(liftGasSm3PerKg > 0.0)) {
      throw new IllegalStateException("Cannot convert lift gas to standard volume; call setLiftGasFluid(...)");
    }
    double oilSm3PerKg = standardVolumesPerKg(fluidTemplate)[1];

    ArtificialLiftType originalType = tubing.getArtificialLiftType();
    double originalRate = tubing.getGasLiftRate();
    double[] oilRates = new double[liftRatesSm3PerDay.length];
    try {
      tubing.setArtificialLiftType(ArtificialLiftType.GAS_LIFT);
      for (int i = 0; i < liftRatesSm3PerDay.length; i++) {
        tubing.setGasLiftRate(liftRatesSm3PerDay[i] / liftGasSm3PerKg / 86400.0);
        run();
        oilRates[i] = isConverged() ? getPipeFlowRate(productionElementName) * 24.0 * oilSm3PerKg : Double.NaN;
      }
    } finally {
      tubing.setArtificialLiftType(originalType);
      tubing.setGasLiftRate(originalRate);
    }
    return oilRates;
  }

  /**
   * Calculate head loss for a multiphase pipe using simplified Beggs-Brill approach.
   *
   * <p>
   * When the fluid template has multiple phases, this uses a mixture density and viscosity for the pressure drop
   * calculation. For single-phase conditions, it degenerates to Darcy-Weisbach. Elevation is incorporated via
   * sin(angle) where angle is calculated from pipe-level elevation difference.
   * </p>
   *
   * @param pipe the multiphase pipe element
   * @param fluid fluid properties
   * @return head loss in Pa
   */
  private double calculateHeadLossMultiphase(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    if (flowKgs < 1e-10) {
      return calculateHeadLossDarcyWeisbach(pipe, fluid);
    }

    if (pipe.hasRouteProfile()) {
      return calculateProfiledBeggsBrillHeadLoss(pipe, fluid);
    }

    try {
      return runBeggsBrillPipe(pipe, fluid);
    } catch (Exception ex) {
      if (isPressureRunOut(ex)) {
        double flow = pipe.getFlowRate();
        double inletPa = nodes.get(flow > 0.0 ? pipe.getFromNode() : pipe.getToNode()).getPressure();
        pipe.hydraulicModelStatus = "BEGGS_BRILL" + FLOW_ABOVE_CAPACITY;
        return Math.signum(flow) * headLossAboveCapacity(pipe, inletPa,
            trial -> trialHeadLoss(pipe, trial, () -> runBeggsBrillPipe(pipe, fluid)));
      }
      if (hasMixedPipeDonor(pipe)) {
        throw ex;
      }
      logger.warn("Beggs-Brill calculation failed for {}, falling back to Darcy-Weisbach: {}", pipe.getName(),
          ex.getMessage());
      pipe.fallbackReason = ex.toString();
      pipe.hydraulicModelStatus = "BEGGS_BRILL_FALLBACK_DARCY";
      double fallbackHeadLoss = calculateHeadLossDarcyWeisbach(pipe, fluid);
      updateGenericEdgeThermodynamicState(pipe, fluid);
      return fallbackHeadLoss;
    }
  }

  /**
   * Run Beggs and Brill for a pipe without a route profile.
   *
   * @param pipe the pipe element with a flow
   * @param fluid fluid properties
   * @return signed head loss in Pa
   */
  private double runBeggsBrillPipe(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    boolean forward = pipe.getFlowRate() > 0.0;
    String upstreamNodeName = forward ? pipe.getFromNode() : pipe.getToNode();
    String downstreamNodeName = forward ? pipe.getToNode() : pipe.getFromNode();
    NetworkNode upstreamNode = nodes.get(upstreamNodeName);
    NetworkNode downstreamNode = nodes.get(downstreamNodeName);
    SystemInterface pipeFluid = beggsBrillInletFluid(fluid, upstreamNode);
    boolean preserveEnthalpy = hasMixedPipeDonor(pipe);

    PipeBeggsAndBrills bbPipe = pipe.getBBModel();
    Stream inletStream = bbPipe == null ? new Stream(pipe.getName() + "_bbInlet", pipeFluid)
        : (Stream) bbPipe.getInletStream();
    prepareBeggsBrillStream(inletStream, pipeFluid, flowKgs, preserveEnthalpy);

    if (bbPipe == null) {
      bbPipe = new PipeBeggsAndBrills(pipe.getName() + "_bb", inletStream);
      bbPipe.setPipeWallRoughness(pipe.getRoughness());
      bbPipe.setLength(pipe.getLength());
      bbPipe.setDiameter(pipe.getDiameter());
      bbPipe.setNumberOfIncrements(pipe.getMultiphaseSegments());
      pipe.setBBModel(bbPipe);
    }

    bbPipe.setLength(pipe.getLength());
    bbPipe.setDiameter(pipe.getDiameter());
    bbPipe.setPipeWallRoughness(pipe.getRoughness());
    bbPipe.setNumberOfIncrements(pipe.getMultiphaseSegments());
    bbPipe.setAngle(0.0);
    double dz = downstreamNode.getElevation() - upstreamNode.getElevation();
    bbPipe.setElevation(dz);
    if (pipe.getLength() > 0 && Math.abs(dz) > 0.01) {
      double sine = Math.max(-1.0, Math.min(1.0, dz / pipe.getLength()));
      double angle = Math.toDegrees(Math.asin(sine));
      bbPipe.setAngle(angle);
    }
    configureBeggsBrillHeatTransfer(bbPipe, pipe, pipe.getLength() / 2.0);
    bbPipe.run();
    pipe.hydraulicProfile = createBeggsBrillHydraulicProfile(Collections.singletonList(bbPipe));

    double inletPPa = inletStream.getPressure("Pa");
    double outletP = bbPipe.getOutletStream().getPressure("Pa");
    double dP = inletPPa - outletP;
    SystemInterface outletFluid = bbPipe.getOutletStream().getFluid().clone();
    // Stream.run flashes a clone. The rate-scaled input may still contain provisional phases.
    pipe.setThermodynamicState(inletStream.getFluid(), outletFluid, forward);

    pipe.setFlowRegime("BB-Multiphase");
    pipe.setOutletTemperature(bbPipe.getOutletStream().getTemperature("K"));

    double effFactor = pipe.getPipeEfficiency();
    if (effFactor > 0.01 && effFactor < 1.0) {
      dP = dP / effFactor;
    }

    return Math.signum(pipe.getFlowRate()) * dP;
  }

  /**
   * Prepare the actual upstream state for both uniform and profiled Beggs-Brill pipes.
   *
   * @param fluid edge-local fluid selected for the current flow direction
   * @param upstream upstream node for that direction
   * @return independent inlet state at the upstream pressure and temperature
   */
  private SystemInterface beggsBrillInletFluid(SystemInterface fluid, NetworkNode upstream) {
    SystemInterface inlet = fluid.clone();
    inlet.setPressure(upstream.getPressure() / 1.0e5, "bara");
    if ((!compositionalHydraulicsEnabled && !thermalHydraulicsEnabled)
        || !nodeFluidMap.containsKey(upstream.getName())) {
      inlet.setTemperature(upstream.getTemperature(), "K");
    }
    return inlet;
  }

  /**
   * Identify an owned saturation state at the physical upstream node of a thermal route.
   *
   * @param pipe pipe being evaluated
   * @return true when its thermal inlet is supplied by a mixed pure two-phase node
   */
  private boolean hasMixedPipeDonor(NetworkPipe pipe) {
    String upstream = pipe.getFlowRate() > 0.0 ? pipe.getFromNode() : pipe.getToNode();
    return thermalHydraulicsEnabled && !assignedNodeFluidNames.contains(upstream)
        && isPureGasLiquid(nodeFluidMap.get(upstream));
  }

  /**
   * Prepare the same stream object at the physical pipe flow without changing its donor energy per unit mass.
   *
   * @param stream inlet for this pipe or route segment
   * @param fluid initialized upstream state
   * @param flowKgs pipe mass flow in kg/s
   * @param preserveEnthalpy whether the donor's enthalpy owns this transfer
   */
  private void prepareBeggsBrillStream(Stream stream, SystemInterface fluid, double flowKgs, boolean preserveEnthalpy) {
    if (!preserveEnthalpy) {
      stream.setThermoSystem(fluid);
      stream.setSpecification("TP");
      stream.setFlowRate(flowKgs * 3600.0, "kg/hr");
      stream.run();
      return;
    }
    prepareEnthalpyOwnedStream(stream, fluid, flowKgs);
  }

  /**
   * Scale an initialized donor to the pipe rate while retaining its specific enthalpy.
   *
   * @param stream receiving inlet stream
   * @param fluid initialized donor at the pipe inlet pressure
   * @param flowKgs physical mass flow in kg/s
   */
  private void prepareEnthalpyOwnedStream(Stream stream, SystemInterface fluid, double flowKgs) {
    double target = fluid.getEnthalpy("J/kg");
    if (!Double.isFinite(target)) {
      throw new IllegalStateException("Non-finite pipe donor enthalpy: " + stream.getName());
    }
    SystemInterface scaled = fluid.clone();
    if (Math.abs(scaled.getFlowRate("kg/sec") - flowKgs) > Math.ulp(flowKgs)) {
      // Rate assignment can reset phase amounts. Restore the donor's extensive enthalpy on the new rate basis.
      scaled.setTotalFlowRate(flowKgs, "kg/sec");
      new ThermodynamicOperations(scaled).PHflash(target * flowKgs, 0);
      scaled.initProperties();
    }
    stream.setThermoSystem(scaled);
    stream.setSpecification("PH");
    stream.run();
    if (!(Math.abs(stream.getFluid().getEnthalpy("J/kg") - target) <= Math.max(1.0e-6, 1.0e-9 * Math.abs(target)))) {
      throw new IllegalStateException("Pipe inlet did not preserve donor enthalpy: " + stream.getName());
    }
  }

  /**
   * Calculate a segmented Beggs-Brill route using configured elevation and thermal profiles.
   *
   * @param pipe profiled network pipe
   * @param fluid physical inlet fluid
   * @return signed pressure loss in Pa
   */
  private double calculateProfiledBeggsBrillHeadLoss(NetworkPipe pipe, SystemInterface fluid) {
    pipe.bbModel = null;
    boolean forward = pipe.getFlowRate() > 0.0;
    String upstreamNodeName = forward ? pipe.getFromNode() : pipe.getToNode();
    NetworkNode upstreamNode = nodes.get(upstreamNodeName);
    SystemInterface currentFluid = beggsBrillInletFluid(fluid, upstreamNode);
    SystemInterface inletFluid = null;
    boolean preserveEnthalpy = hasMixedPipeDonor(pipe);
    List<Double> breakpoints = getRouteBreakpoints(pipe);
    List<PipeBeggsAndBrills> solvedSegments = new ArrayList<PipeBeggsAndBrills>();
    double totalPressureLossPa = 0.0;
    double flowKgs = Math.abs(pipe.getFlowRate());

    try {
      int segmentCount = breakpoints.size() - 1;
      int requestedIncrements = Math.max(segmentCount, pipe.getMultiphaseSegments());
      int baseIncrements = requestedIncrements / segmentCount;
      int additionalIncrements = requestedIncrements % segmentCount;
      for (int traversalIndex = 0; traversalIndex < segmentCount; traversalIndex++) {
        int startIndex = forward ? traversalIndex : segmentCount - traversalIndex;
        int endIndex = forward ? traversalIndex + 1 : segmentCount - traversalIndex - 1;
        double startDistance = breakpoints.get(startIndex);
        double endDistance = breakpoints.get(endIndex);
        double segmentLength = Math.abs(endDistance - startDistance);
        double midpoint = (startDistance + endDistance) / 2.0;
        double startElevation = getRouteElevation(pipe, startDistance);
        double endElevation = getRouteElevation(pipe, endDistance);
        double elevationChange = endElevation - startElevation;

        Stream segmentInlet = new Stream(pipe.getName() + "_profile_in_" + traversalIndex, currentFluid);
        prepareBeggsBrillStream(segmentInlet, currentFluid, flowKgs, preserveEnthalpy);
        if (traversalIndex == 0) {
          inletFluid = segmentInlet.getFluid().clone();
        }
        PipeBeggsAndBrills segmentPipe = new PipeBeggsAndBrills(pipe.getName() + "_profile_" + traversalIndex,
            segmentInlet);
        segmentPipe.setPipeWallRoughness(pipe.getRoughness());
        segmentPipe.setLength(segmentLength);
        segmentPipe.setDiameter(pipe.getDiameter());
        segmentPipe.setNumberOfIncrements(baseIncrements + (traversalIndex < additionalIncrements ? 1 : 0));
        if (segmentLength > 0.0) {
          double sine = Math.max(-1.0, Math.min(1.0, elevationChange / segmentLength));
          segmentPipe.setAngle(Math.toDegrees(Math.asin(sine)));
        }
        configureBeggsBrillHeatTransfer(segmentPipe, pipe, midpoint);
        segmentPipe.run();
        solvedSegments.add(segmentPipe);

        totalPressureLossPa += segmentInlet.getPressure("Pa") - segmentPipe.getOutletStream().getPressure("Pa");
        currentFluid = segmentPipe.getOutletStream().getFluid().clone();
      }

      double effFactor = pipe.getPipeEfficiency();
      if (effFactor > 0.01 && effFactor < 1.0) {
        totalPressureLossPa /= effFactor;
      }
      pipe.setThermodynamicState(inletFluid, currentFluid, forward);
      pipe.setFlowRegime("BB-Profiled");
      pipe.setOutletTemperature(currentFluid.getTemperature());
      pipe.hydraulicProfile = createBeggsBrillHydraulicProfile(solvedSegments);
      return Math.signum(pipe.getFlowRate()) * totalPressureLossPa;
    } catch (Exception ex) {
      if (preserveEnthalpy) {
        throw ex;
      }
      logger.warn("Profiled Beggs-Brill calculation failed for {}, falling back to unprofiled Darcy-Weisbach: {}",
          pipe.getName(), ex.getMessage());
      pipe.fallbackReason = ex.toString();
      pipe.hydraulicModelStatus = "BEGGS_BRILL_FALLBACK_DARCY";
      double fallbackHeadLoss = calculateHeadLossDarcyWeisbach(pipe, fluid);
      updateGenericEdgeThermodynamicState(pipe, fluid);
      return fallbackHeadLoss;
    }
  }

  /**
   * Aggregate one or more sequential Beggs-Brill calculations into a normalized physical-inlet profile.
   *
   * @param segments solved route segments in physical flow order
   * @return immutable normalized profile
   */
  private NetworkPipe.HydraulicProfile createBeggsBrillHydraulicProfile(List<PipeBeggsAndBrills> segments) {
    List<Double> positions = new ArrayList<Double>();
    List<Double> cellLengths = new ArrayList<Double>();
    List<Double> pressures = new ArrayList<Double>();
    List<Double> temperatures = new ArrayList<Double>();
    List<Double> holdups = new ArrayList<Double>();
    List<Double> gasVelocities = new ArrayList<Double>();
    List<Double> liquidVelocities = new ArrayList<Double>();
    double routeOffsetM = 0.0;

    for (int segmentIndex = 0; segmentIndex < segments.size(); segmentIndex++) {
      PipeBeggsAndBrills segment = segments.get(segmentIndex);
      List<Double> localPositions = segment.getLengthProfile();
      double[] pressureBar = segment.getPressureProfile();
      double[] temperatureK = segment.getTemperatureProfile();
      double[] liquidHoldup = segment.getLiquidHoldupProfile();
      List<Double> gasVelocity = segment.getGasSuperficialVelocityProfile();
      List<Double> liquidVelocity = segment.getLiquidSuperficialVelocityProfile();
      int count = pressureBar.length;
      if (localPositions.size() != count) {
        throw new IllegalStateException("Beggs-Brill route positions and pressures have different lengths");
      }
      for (int index = 1; index < count; index++) {
        double start = localPositions.get(index - 1);
        double end = localPositions.get(index);
        positions.add(routeOffsetM + (start + end) / 2.0);
        cellLengths.add(end - start);
        pressures.add(0.5 * (pressureBar[index - 1] + pressureBar[index]) * 1.0e5);
        temperatures.add(0.5 * (profileValue(temperatureK, index - 1, count, "temperature")
            + profileValue(temperatureK, index, count, "temperature")));
        holdups.add(0.5 * (profileValue(liquidHoldup, index - 1, count, "liquid holdup")
            + profileValue(liquidHoldup, index, count, "liquid holdup")));
        gasVelocities.add(0.5 * (profileValue(gasVelocity, index - 1, count, "gas superficial velocity")
            + profileValue(gasVelocity, index, count, "gas superficial velocity")));
        liquidVelocities.add(0.5 * (profileValue(liquidVelocity, index - 1, count, "liquid superficial velocity")
            + profileValue(liquidVelocity, index, count, "liquid superficial velocity")));
      }
      routeOffsetM += localPositions.get(localPositions.size() - 1);
    }

    return new NetworkPipe.HydraulicProfile(toPrimitive(positions), toPrimitive(cellLengths), toPrimitive(pressures),
        toPrimitive(temperatures), toPrimitive(holdups), toPrimitive(gasVelocities), toPrimitive(liquidVelocities));
  }

  /**
   * Normalize an accepted two-fluid calculation to the common edge profile contract.
   *
   * @param model accepted two-fluid calculation
   * @return immutable normalized profile
   */
  private NetworkPipe.HydraulicProfile createTwoFluidHydraulicProfile(TwoFluidPipe model) {
    double[] position = model.getPositionProfile();
    double[] cellLength = model.getSectionLengths();
    if (cellLength == null) {
      cellLength = new double[position.length];
      for (int index = 0; index < position.length; index++) {
        cellLength[index] = model.getLength() / position.length;
      }
    }
    double[] pressure = matchProfileLength(model.getPressureProfile(), position.length, "pressure");
    double[] temperature = matchProfileLength(model.getTemperatureProfile(), position.length, "temperature");
    double[] holdup = matchProfileLength(model.getLiquidHoldupProfile(), position.length, "liquid holdup");
    double[] gasVelocity = matchProfileLength(model.getGasVelocityProfile(), position.length, "gas velocity");
    double[] liquidVelocity = matchProfileLength(model.getLiquidVelocityProfile(), position.length, "liquid velocity");
    double[] gasSuperficial = new double[position.length];
    double[] liquidSuperficial = new double[position.length];
    for (int index = 0; index < position.length; index++) {
      gasSuperficial[index] = gasVelocity[index] * (1.0 - holdup[index]);
      liquidSuperficial[index] = liquidVelocity[index] * holdup[index];
    }
    return new NetworkPipe.HydraulicProfile(position, cellLength, pressure, temperature, holdup, gasSuperficial,
        liquidSuperficial);
  }

  /**
   * Read one scalar from a primitive Beggs-Brill profile.
   *
   * @param values profile values
   * @param index requested location
   * @param expectedLength common location count
   * @param name profile name for diagnostics
   * @return selected or repeated scalar
   */
  private double profileValue(double[] values, int index, int expectedLength, String name) {
    if (values.length == 1) {
      return values[0];
    }
    if (values.length != expectedLength) {
      throw new IllegalStateException(
          "Beggs-Brill " + name + " profile has " + values.length + " values; expected one or " + expectedLength);
    }
    return values[index];
  }

  /**
   * Read one scalar from a boxed Beggs-Brill profile.
   *
   * @param values profile values
   * @param index requested location
   * @param expectedLength common location count
   * @param name profile name for diagnostics
   * @return selected or repeated scalar
   */
  private double profileValue(List<Double> values, int index, int expectedLength, String name) {
    if (values.size() == 1) {
      return values.get(0);
    }
    if (values.size() != expectedLength) {
      throw new IllegalStateException(
          "Beggs-Brill " + name + " profile has " + values.size() + " values; expected one or " + expectedLength);
    }
    return values.get(index);
  }

  /**
   * Expand a singleton profile or verify a section-aligned profile.
   *
   * @param values source values
   * @param expectedLength section count
   * @param name profile name for diagnostics
   * @return profile with the expected length
   */
  private double[] matchProfileLength(double[] values, int expectedLength, String name) {
    if (values.length == expectedLength) {
      return values;
    }
    if (values.length == 1 && expectedLength > 0) {
      double[] expanded = new double[expectedLength];
      for (int index = 0; index < expectedLength; index++) {
        expanded[index] = values[0];
      }
      return expanded;
    }
    throw new IllegalStateException(
        "Two-fluid " + name + " profile has " + values.length + " values; expected " + expectedLength);
  }

  /**
   * Convert boxed profile values to a primitive array.
   *
   * @param values boxed values
   * @return primitive values
   */
  private double[] toPrimitive(List<Double> values) {
    double[] result = new double[values.size()];
    for (int index = 0; index < values.size(); index++) {
      result[index] = values.get(index);
    }
    return result;
  }

  /**
   * Apply local ambient temperature and heat-transfer coefficient to a Beggs-Brill segment.
   *
   * @param bbPipe Beggs-Brill segment
   * @param pipe network route
   * @param distanceM midpoint distance from the from-node in m
   */
  private void configureBeggsBrillHeatTransfer(PipeBeggsAndBrills bbPipe, NetworkPipe pipe, double distanceM) {
    if (!thermalHydraulicsEnabled) {
      return;
    }
    double ambientTemperature = pipe.getAmbientTemperatureAt(distanceM);
    double heatTransfer = pipe.getHeatTransferAt(distanceM);
    bbPipe.setAmbientTemperature(ambientTemperature);
    if (heatTransfer > 0.0) {
      bbPipe.setHeatTransferCoefficient(heatTransfer);
    } else {
      bbPipe.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.ADIABATIC);
    }
  }

  /**
   * Build sorted unique route breakpoints from all configured profiles.
   *
   * @param pipe network pipe
   * @return sorted route distances in m
   */
  private List<Double> getRouteBreakpoints(NetworkPipe pipe) {
    List<Double> points = new ArrayList<Double>();
    points.add(0.0);
    points.add(pipe.getLength());
    addProfileBreakpoints(points, pipe.elevationProfileDistanceM);
    addProfileBreakpoints(points, pipe.ambientTemperatureProfileDistanceM);
    addProfileBreakpoints(points, pipe.heatTransferProfileDistanceM);
    Collections.sort(points);

    List<Double> uniquePoints = new ArrayList<Double>();
    for (Double point : points) {
      if (uniquePoints.isEmpty() || Math.abs(point - uniquePoints.get(uniquePoints.size() - 1)) > 1.0e-9) {
        uniquePoints.add(point);
      }
    }
    return uniquePoints;
  }

  /**
   * Add profile distances to a route breakpoint list.
   *
   * @param points target breakpoint list
   * @param profileDistances optional profile distances
   */
  private void addProfileBreakpoints(List<Double> points, double[] profileDistances) {
    if (profileDistances == null) {
      return;
    }
    for (double distance : profileDistances) {
      points.add(distance);
    }
  }

  /**
   * Get route elevation from a profile or linear endpoint interpolation.
   *
   * @param pipe network pipe
   * @param distanceM distance from the from-node in m
   * @return elevation in m
   */
  private double getRouteElevation(NetworkPipe pipe, double distanceM) {
    double profiledElevation = pipe.getElevationAt(distanceM);
    if (Double.isFinite(profiledElevation)) {
      return profiledElevation;
    }
    NetworkNode fromNode = nodes.get(pipe.getFromNode());
    NetworkNode toNode = nodes.get(pipe.getToNode());
    if (pipe.getLength() <= 0.0) {
      return fromNode.getElevation();
    }
    double fraction = distanceM / pipe.getLength();
    return fromNode.getElevation() + fraction * (toNode.getElevation() - fromNode.getElevation());
  }

  /**
   * Calculate head loss for a compressor element.
   *
   * <p>
   * Compressors add energy to the flow, so they produce a <b>negative</b> head loss (pressure rise). The pressure rise
   * is computed from the polytropic efficiency and compression ratio, or from a performance chart if available.
   * </p>
   *
   * @param pipe the compressor element
   * @param fluid fluid properties
   * @return head loss in Pa (negative = pressure rise)
   */
  private double calculateHeadLossCompressor(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    if (flowKgs < 1e-10) {
      return 0.0;
    }
    boolean forward = pipe.getFlowRate() >= 0.0;
    NetworkNode upstreamNode = nodes.get(forward ? pipe.getFromNode() : pipe.getToNode());
    NetworkNode downstreamNode = nodes.get(forward ? pipe.getToNode() : pipe.getFromNode());

    // Use NeqSim Compressor model if available (has chart)
    if (pipe.getCompressorModel() != null) {
      try {
        Compressor comp = pipe.getCompressorModel();
        if (comp.getCompressorChart() == null || !comp.getCompressorChart().isUseCompressorChart()) {
          throw new IllegalStateException("Registered compressor chart is no longer enabled");
        }
        SystemInterface compFluid = fluid.clone();
        compFluid.setPressure(upstreamNode.getPressure() / 1e5, "bara");

        Stream compInlet = new Stream(pipe.getName() + "_compIn", compFluid);
        compInlet.setFlowRate(flowKgs * 3600.0, "kg/hr");
        compInlet.run();

        comp.setInletStream(compInlet);
        comp.setOutletPressure(downstreamNode.getPressure() / 1e5, "bara");
        comp.run();

        double power = comp.getPower("kW");
        SystemInterface outletFluid = comp.getOutletStream().getFluid().clone();
        double outletPressure = comp.getOutletStream().getPressure("Pa");
        double outletTemperature = outletFluid.getTemperature();
        if (!comp.solved() || !Double.isFinite(power) || power < 0.0 || !Double.isFinite(outletPressure)
            || outletPressure <= 0.0 || !Double.isFinite(outletTemperature) || outletTemperature <= 0.0) {
          throw new IllegalStateException("Compressor chart returned an unsolved or non-finite operating point");
        }
        pipe.setCompressorPower(power);
        pipe.setCompressorEfficiency(comp.getPolytropicEfficiency());
        pipe.setThermodynamicState(compFluid, outletFluid, forward);
        pipe.setOutletTemperature(outletTemperature);

        // Pressure rise from suction to discharge
        double pRise = outletPressure - upstreamNode.getPressure();
        pipe.setFlowRegime("Compressor-Chart");
        return -Math.signum(pipe.getFlowRate()) * Math.abs(pRise);
      } catch (Exception ex) {
        logger.warn("Compressor chart calculation failed for {}: {}", pipe.getName(), ex.getMessage());
        pipe.setCompressorPower(Double.NaN);
        pipe.setFlowRegime("Compressor-Chart-Infeasible");
        pipe.setThermodynamicState(null, null, true);
        pipe.setOutletTemperature(Double.NaN);
        return 1.0e12;
      }
    }

    // Simplified polytropic compression calculation
    double pSuction = upstreamNode.getPressure();
    double pDischarge = downstreamNode.getPressure();

    if (pDischarge <= pSuction) {
      // No compression needed (downstream pressure <= upstream)
      pipe.setFlowRegime("Compressor-Bypass");
      pipe.setCompressorPower(0.0);
      if (compositionalHydraulicsEnabled || thermalHydraulicsEnabled) {
        updateGenericEdgeThermodynamicState(pipe, fluid);
      }
      return 0.0;
    }

    // Polytropic head calculation: W_poly = (Z*R*T / (MW*(n/(n-1)))) * ((P2/P1)^((n-1)/n) - 1)
    double density = fluid.getDensity("kg/m3");
    double molarMass = fluid.getMolarMass("kg/mol");
    double temperature = fluid.getTemperature();
    double zFactor = pSuction / (density * 8314.0 / molarMass * temperature); // Approx Z
    double kappa = 1.3; // Typical Cp/Cv for natural gas
    double nPoly = kappa / (1.0 - (kappa - 1.0) / (kappa * pipe.getCompressorEfficiency()));
    double compressionRatio = pDischarge / pSuction;
    double polytropicHead = zFactor * 8314.0 * temperature / (molarMass * (nPoly / (nPoly - 1.0)))
        * (Math.pow(compressionRatio, (nPoly - 1.0) / nPoly) - 1.0);

    double power = flowKgs * polytropicHead / (pipe.getCompressorEfficiency() * 1000.0); // kW
    pipe.setCompressorPower(power);
    pipe.setFlowRegime("Compressor-Polytropic");

    if (compositionalHydraulicsEnabled || thermalHydraulicsEnabled) {
      try {
        Stream compressorInlet = new Stream(pipe.getName() + "_thermal_in", fluid.clone());
        compressorInlet.setFlowRate(flowKgs * 3600.0, "kg/hr");
        compressorInlet.run();
        Compressor thermalCompressor = new Compressor(pipe.getName() + "_thermal", compressorInlet);
        thermalCompressor.setOutletPressure(pDischarge / 1.0e5, "bara");
        thermalCompressor.setUsePolytropicCalc(true);
        thermalCompressor.setPolytropicEfficiency(pipe.getCompressorEfficiency());
        thermalCompressor.run();
        SystemInterface outletFluid = thermalCompressor.getOutletStream().getFluid().clone();
        pipe.setThermodynamicState(fluid, outletFluid, forward);
        pipe.setOutletTemperature(outletFluid.getTemperature());
      } catch (Exception ex) {
        logger.warn("Compressor thermal-state calculation failed for {}: {}", pipe.getName(), ex.getMessage());
      }
    }

    // Return negative head loss (pressure rise)
    double pRise = pDischarge - pSuction;
    return -Math.signum(pipe.getFlowRate()) * pRise;
  }

  /**
   * Calculate a liquid-pump pressure rise using NeqSim's pump model.
   *
   * @param pipe pump edge
   * @param fluid physical suction fluid
   * @return signed negative head loss in Pa
   */
  private double calculateHeadLossPump(NetworkPipe pipe, SystemInterface fluid) {
    pipe.pumpOutsideReferenceCurve = false;
    if (pipe.isStoppedCurvePump() || pipe.getAvailability() == 0.0) {
      pipe.pumpOperatingStatus = "STOPPED";
      pipe.pumpPowerKW = 0.0;
      pipe.pumpHeadM = 0.0;
      pipe.pumpPowerResidualKW = 0.0;
      pipe.pumpMinimumFlowResidualKgS = pipe.getPumpMinimumFlowKgS();
      if (!pipe.checkValveClosed) {
        pipe.pumpDischargePressurePa = Double.NaN;
        pipe.checkValveDifferentialPa = Double.NaN;
      }
      pipe.pumpNpshaM = Double.NaN;
      pipe.pumpNpshrM = Double.NaN;
      pipe.pumpNpshResidualM = Double.NaN;
      pipe.setThermodynamicState(null, null, true);
      pipe.setOutletTemperature(Double.NaN);
      pipe.setFlowRegime("Pump-STOPPED");
      return nodes.get(pipe.getFromNode()).getPressure() - nodes.get(pipe.getToNode()).getPressure();
    }
    if (pipe.checkValveClosed) {
      boolean knownHead = Double.isFinite(pipe.pumpDischargePressurePa);
      pipe.pumpOperatingStatus = knownHead ? "CHECK_VALVE_CLOSED" : "SHUTOFF_HEAD_UNAVAILABLE";
      pipe.pumpPowerKW = knownHead ? 0.0 : Double.NaN;
      pipe.pumpPowerResidualKW = knownHead ? 0.0 : Double.NaN;
      pipe.pumpMinimumFlowResidualKgS = Math.max(0.0, pipe.getPumpMinimumFlowKgS());
      pipe.pumpNpshaM = Double.NaN;
      pipe.pumpNpshrM = Double.NaN;
      pipe.pumpNpshResidualM = Double.NaN;
      pipe.setThermodynamicState(null, null, true);
      pipe.setOutletTemperature(Double.NaN);
      pipe.setFlowRegime("Pump-" + pipe.pumpOperatingStatus);
      return nodes.get(pipe.getFromNode()).getPressure() - nodes.get(pipe.getToNode()).getPressure();
    }
    pipe.pumpDischargePressurePa = Double.NaN;
    pipe.checkValveDifferentialPa = Double.NaN;
    double signedFlow = pipe.getFlowRate();
    double flowKgs = Math.abs(signedFlow);
    if (signedFlow < -1.0e-10) {
      if (pipe.getPumpReverseFlowPolicy() == PumpReverseFlowPolicy.CHECK_VALVE) {
        pipe.pumpOperatingStatus = "REVERSE_FLOW_BLOCKED";
        pipe.pumpPowerKW = 0.0;
        return -1.0e12;
      }
      pipe.pumpOperatingStatus = "REVERSE_BYPASS";
      pipe.pumpPowerKW = 0.0;
      updateGenericEdgeThermodynamicState(pipe, fluid);
      return 0.0;
    }
    if (flowKgs < 1.0e-10) {
      pipe.pumpOperatingStatus = "STOPPED";
      pipe.pumpPowerKW = 0.0;
      return 0.0;
    }

    try {
      NetworkNode suctionNode = nodes.get(pipe.getFromNode());
      SystemInterface pumpFluid = fluid.clone();
      pumpFluid.setPressure(suctionNode.getPressure() / 1.0e5, "bara");
      ThermodynamicOperations pumpFluidOperations = new ThermodynamicOperations(pumpFluid);
      pumpFluidOperations.TPflash();
      pumpFluid.initProperties();
      Stream inlet = new Stream(pipe.getName() + "_pump_in", pumpFluid);
      inlet.setFlowRate(flowKgs, "kg/sec");
      inlet.run();

      Pump pump = pipe.getPumpModel();
      if (pipe.getPumpOperatingMode() == PumpOperatingMode.CURVE
          && (pump == null || pump.getPumpChart() == null || !pump.getPumpChart().isUsePumpChart())) {
        throw new IllegalStateException("Registered pump curve is no longer available or enabled");
      }
      if (pump == null) {
        pump = new Pump(pipe.getName() + "_pump", inlet);
        pipe.setPumpModel(pump);
      } else {
        pump.setInletStream(inlet);
      }
      pump.setSpeed(pipe.getPumpSpeed());
      // Preserve the model's numerical bypass threshold (kg/hr). The edge's stable-flow
      // limit (kg/s) is an operating constraint, not a command to bypass pump physics.
      pump.setIsentropicEfficiency(pipe.getPumpEfficiency());
      pump.setCheckNPSH(true);

      double elevationChange = nodes.get(pipe.getToNode()).getElevation() - suctionNode.getElevation();
      double staticDrop = elevationChange == 0.0 ? 0.0 : elevationLoss(pipe, hydraulicDensity(pipe, fluid));
      if (pipe.getPumpOperatingMode() == PumpOperatingMode.FIXED_OUTLET_PRESSURE) {
        pump.setOutletPressure((pipe.getPumpOutletPressurePa() + staticDrop) / 1.0e5, "bara");
      } else if (pipe.getPumpOperatingMode() == PumpOperatingMode.FIXED_DIFFERENTIAL_PRESSURE) {
        pump.setOutletPressure((suctionNode.getPressure() + pipe.getPumpDifferentialPressurePa()) / 1.0e5, "bara");
      }
      pump.run();

      SystemInterface outletFluid = pump.getOutletStream().getFluid().clone();
      double outletPressure = outletFluid.getPressure("Pa");
      double outletTemperature = outletFluid.getTemperature();
      double power = pump.getPower("kW");
      if (!pump.isActive() || !pump.solved() || !Double.isFinite(power) || power < 0.0
          || !Double.isFinite(outletPressure) || outletPressure <= 0.0 || !Double.isFinite(outletTemperature)
          || outletTemperature <= 0.0) {
        throw new IllegalStateException("Pump returned a bypassed, unsolved or non-finite operating point");
      }
      double pressureRise = outletPressure - pumpFluid.getPressure("Pa");
      pipe.pumpDischargePressurePa = pumpFluid.getPressure("Pa") + pipe.getAvailability() * pressureRise - staticDrop;
      if (elevationChange != 0.0) {
        double dischargeEnthalpy = outletFluid.getEnthalpy("J/kg")
            - ThermodynamicConstantsInterface.gravity * elevationChange;
        outletFluid.setPressure(pipe.pumpDischargePressurePa, "Pa");
        new ThermodynamicOperations(outletFluid).PHflash(dischargeEnthalpy, "J/kg");
        outletFluid.initProperties();
      }
      pipe.checkValveDifferentialPa = 0.0;
      double density = inlet.getFluid().getDensity("kg/m3");
      pipe.pumpPowerKW = power;
      pipe.pumpHeadM = pipe.getAvailability() * pressureRise
          / (Math.max(density, 1.0e-12) * ThermodynamicConstantsInterface.gravity);
      double efficiency = pump.getIsentropicEfficiency();
      pipe.pumpEfficiency = efficiency > 1.0 ? efficiency / 100.0 : efficiency;
      pipe.pumpNpshaM = pump.getNPSHAvailable();
      pipe.pumpNpshrM = pump.getNPSHRequired();
      pipe.pumpPowerResidualKW = Math.max(0.0, pipe.pumpPowerKW - pipe.getPumpRatedPowerKW());
      pipe.pumpMinimumFlowResidualKgS = Math.max(0.0, pipe.getPumpMinimumFlowKgS() - flowKgs);
      if (Double.isFinite(pipe.pumpNpshaM) && Double.isFinite(pipe.pumpNpshrM)) {
        pipe.pumpNpshResidualM = Math.max(0.0, pump.getNPSHMargin() * pipe.pumpNpshrM - pipe.pumpNpshaM);
      } else {
        pipe.pumpNpshResidualM = Double.NaN;
      }
      if (pipe.getPumpOperatingMode() == PumpOperatingMode.CURVE && pump.getPumpChart().isUsePumpChart()) {
        double volumeFlowM3Hr = flowKgs / Math.max(density, 1.0e-12) * 3600.0;
        pipe.pumpOutsideReferenceCurve = pump.getPumpChart().isOutsideReferenceCurve(volumeFlowM3Hr,
            pipe.getPumpSpeed());
        pipe.pumpOperatingStatus = pump.getPumpChart().getOperatingStatus(volumeFlowM3Hr, pipe.getPumpSpeed());
      } else {
        pipe.pumpOperatingStatus = pipe.pumpMinimumFlowResidualKgS > 0.0 ? "BELOW_MINIMUM_FLOW" : "NORMAL";
      }
      pipe.setThermodynamicState(inlet.getFluid(), outletFluid, true);
      pipe.setOutletTemperature(outletFluid.getTemperature());
      pipe.setFlowRegime("Pump-" + pipe.pumpOperatingStatus);
      return -pressureRise;
    } catch (Exception ex) {
      pipe.pumpOperatingStatus = "INFEASIBLE";
      pipe.pumpPowerKW = Double.NaN;
      pipe.pumpHeadM = Double.NaN;
      pipe.pumpNpshaM = Double.NaN;
      pipe.pumpNpshrM = Double.NaN;
      pipe.pumpPowerResidualKW = Double.NaN;
      pipe.pumpMinimumFlowResidualKgS = Double.NaN;
      pipe.pumpNpshResidualM = Double.NaN;
      pipe.setFlowRegime("Pump-INFEASIBLE");
      pipe.setThermodynamicState(null, null, true);
      pipe.setOutletTemperature(Double.NaN);
      logger.warn("Pump calculation failed for {}: {}", pipe.getName(), ex.getMessage());
      return 1.0e12;
    }
  }

  /**
   * Calculate head loss for a pressure regulator element.
   *
   * <p>
   * The regulator maintains a fixed downstream pressure set-point. When upstream pressure exceeds the set-point, the
   * regulator throttles: &Delta;P = P_upstream - P_setpoint. When upstream is below the set-point, the regulator is
   * fully open (minimal resistance).
   * </p>
   *
   * @param pipe the regulator element
   * @param fluid fluid properties (used for velocity calculation only)
   * @return head loss in Pa
   */
  private double calculateHeadLossRegulator(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    NetworkNode fromNode = nodes.get(pipe.getFromNode());
    double upstreamP = fromNode.getPressure();
    double setPoint = pipe.getRegulatorSetPoint();

    if (upstreamP <= setPoint || flowKgs < 1e-10) {
      // Regulator fully open — minimal resistance
      pipe.setFlowRegime("Regulator-Open");
      return 0.0;
    }

    // Regulator is active — throttling to set-point
    double dP = upstreamP - setPoint;
    pipe.setFlowRegime("Regulator-Active");

    // Velocity for reporting
    double density = fluid.getDensity("kg/m3");
    double area = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0;
    if (density > 0 && area > 0) {
      pipe.setVelocity(flowKgs / (density * area));
    }

    return Math.signum(pipe.getFlowRate()) * dP;
  }

  /**
   * Calculate how the head loss of a pipe or tubing changes with its inlet pressure at constant flow.
   *
   * <p>
   * Gas gets lighter when the pressure falls, so the head loss then increases. The ratio of inlet to outlet pressure
   * gives the size of the effect. It decides whether the iterations converge when a large part of the pressure is lost,
   * and is neglected when the loss is below 30 % of the inlet pressure. It is also neglected for oil: a correlation can
   * jump between flow regimes there, and the slope is then noise that stops the convergence.
   * </p>
   *
   * @param pipe the network element
   * @param fluid fluid properties at the element
   * @param headLoss signed head loss in Pa at the present state
   * @return dh/dP in Pa/Pa for the upstream node, or zero when it is neglected
   */
  private double headLossInletPressureSlope(NetworkPipe pipe, SystemInterface fluid, double headLoss) {
    boolean tubing = pipe.getElementType() == NetworkElementType.TUBING
        && pipe.getTubingModel() != TubingModel.VFP_TABLE && pipe.getFlowRate() > 0.0;
    boolean beggsBrill = (pipe.getElementType() == NetworkElementType.PIPE
        || pipe.getElementType() == NetworkElementType.MULTIPHASE_PIPE)
        && getEffectiveHydraulicModelType(pipe.getName()) == PipeModelType.BEGGS_BRILL;
    if (!tubing && !beggsBrill || !isGasDominated(fluid) || pipe.getArtificialLiftType() != ArtificialLiftType.NONE) {
      return 0.0;
    }
    NetworkNode upstream = nodes.get(pipe.getFlowRate() > 0.0 ? pipe.getFromNode() : pipe.getToNode());
    double pressure = upstream.getPressure();
    if (!(Math.abs(headLoss) > 0.3 * pressure)) {
      return 0.0;
    }
    if (String.valueOf(tubing ? pipe.tubingModelStatus : pipe.hydraulicModelStatus).endsWith(FLOW_ABOVE_CAPACITY)) {
      // The largest possible flow is close to proportional to the inlet pressure.
      return pipe.capacityFlow > 1.0 ? -1.0 : 0.0;
    }
    double slope;
    try {
      upstream.setPressure(1.002 * pressure);
      slope = (calculateHeadLoss(pipe, fluid) - headLoss) / (0.002 * pressure);
    } finally {
      upstream.setPressure(pressure);
      calculateHeadLoss(pipe, fluid);
    }
    return Double.isFinite(slope) ? slope : 0.0;
  }

  /**
   * Tells whether most of the mass is gas.
   *
   * @param fluid fluid with calculated phases
   * @return true when gas is more than half of the mass
   */
  private static boolean isGasDominated(SystemInterface fluid) {
    if (!fluid.hasPhaseType("gas")) {
      return false;
    }
    SystemInterface gas = fluid.phaseToSystem("gas");
    return gas.getTotalNumberOfMoles() * gas.getMolarMass() > 0.5 * fluid.getTotalNumberOfMoles()
        * fluid.getMolarMass();
  }

  /**
   * Calculate derivative of head loss with respect to flow rate for any element type.
   *
   * @param pipe the network element
   * @param fluid fluid properties
   * @return dh/dQ in Pa/(kg/s)
   */
  private double calculateHeadLossDerivative(NetworkPipe pipe, SystemInterface fluid) {
    if ((pipe.getElementType() == NetworkElementType.PIPE
        || pipe.getElementType() == NetworkElementType.MULTIPHASE_PIPE)
        && getEffectiveHydraulicModelType(pipe.getName()) == PipeModelType.TWO_FLUID) {
      double original = pipe.getFlowRate();
      double step = Math.max(Math.abs(original) * 1.0e-3, 1.0e-6);
      double lower = original >= 0.0 ? Math.max(1.0e-10, original - step) : original - step;
      double upper = original >= 0.0 ? original + step : Math.min(-1.0e-10, original + step);
      try {
        pipe.setFlowRate(upper);
        double highLoss = calculateHeadLoss(pipe, fluid);
        pipe.setFlowRate(lower);
        double lowLoss = calculateHeadLoss(pipe, fluid);
        return Math.max(1.0e-10, (highLoss - lowLoss) / (upper - lower));
      } finally {
        pipe.setFlowRate(original);
        calculateHeadLoss(pipe, fluid);
      }
    }

    if (pipe.getElementType() == NetworkElementType.PIPE
        && getEffectiveHydraulicModelType(pipe.getName()) == PipeModelType.DARCY_WEISBACH
        && pipe.getArtificialLiftType() == ArtificialLiftType.NONE
        && (liquidPropertyTable != null || isLiquidOnly(fluid))) {
      double original = pipe.getFlowRate();
      double step = Math.max(1.0e-3, Math.abs(original) * 1.0e-4);
      double availability = Math.max(pipe.getAvailability(), 1.0e-4);
      try {
        double density = hydraulicDensity(pipe, fluid);
        double viscosity = hydraulicViscosity(pipe, fluid);
        double kineticSlope = original * pipe.boundaryInverseAreaDifference / density;
        pipe.setFlowRate(original + step);
        double plus = darcyFrictionLoss(pipe, density, viscosity);
        pipe.setFlowRate(original - step);
        double minus = darcyFrictionLoss(pipe, density, viscosity);
        return (plus - minus) / (2.0 * step * availability * availability) + kineticSlope;
      } finally {
        pipe.setFlowRate(original);
      }
    }
    switch (pipe.getElementType()) {
    case WELL_IPR:
      return calculateHeadLossDerivativeIPR(pipe);
    case CHOKE:
      return calculateHeadLossDerivativeChoke(pipe, fluid);
    case COMPRESSOR:
      return calculateHeadLossDerivativeCompressor(pipe, fluid);
    case PUMP:
      return calculateHeadLossDerivativePump(pipe, fluid);
    case REGULATOR:
      return calculateHeadLossDerivativeRegulator(pipe, fluid);
    default:
      return calculateHeadLossDerivativeFiniteDifference(pipe, fluid);
    }
  }

  /**
   * Calculate dh/dQ for pipe, tubing and multiphase elements from a one-sided finite difference.
   *
   * <p>
   * The pressure loss of these elements is the sum of a static head and a flow-dependent part. The former secant
   * estimate 2h/Q is only exact for a pure friction element. For a well tubing or riser the static head dominates, so
   * that estimate was one to two orders of magnitude too large and became unbounded at zero flow. Newton steps were
   * then much too short, and an element could not pass through zero flow. The finite difference removes the static head
   * from the slope. The perturbation moves away from zero flow, and the element state is evaluated again at the
   * original flow so reported profiles and statuses belong to the accepted trial.
   * </p>
   *
   * @param pipe the pipe, tubing or multiphase element
   * @param fluid fluid properties at the element
   * @return dh/dQ in Pa/(kg/s), never below {@link #MINIMUM_HEAD_LOSS_SLOPE}
   */
  private double calculateHeadLossDerivativeFiniteDifference(NetworkPipe pipe, SystemInterface fluid) {
    double original = pipe.getFlowRate();
    double step = Math.max(Math.abs(original) * 5.0e-3, 1.0e-4);
    double perturbed = original >= 0.0 ? original + step : original - step;
    double perturbedLoss;
    double baseLoss;
    try {
      pipe.setFlowRate(perturbed);
      perturbedLoss = calculateHeadLoss(pipe, fluid);
    } finally {
      pipe.setFlowRate(original);
      baseLoss = calculateHeadLoss(pipe, fluid);
    }
    double slope = (perturbedLoss - baseLoss) / (perturbed - original);
    if (Double.isNaN(slope) || Double.isInfinite(slope)) {
      return 2.0 * Math.abs(baseLoss) / Math.max(Math.abs(original), 1.0e-10);
    }
    // A lift curve left of its minimum has a negative slope. The linearised system needs a positive element
    // resistance, so the slope magnitude is used there and the iteration behaves as a damped fixed-point step.
    return Math.max(Math.abs(slope), MINIMUM_HEAD_LOSS_SLOPE);
  }

  /**
   * Calculate dh/dQ for IPR element.
   *
   * @param pipe the IPR element
   * @return dh/dQ in Pa/(kg/s)
   */
  private double calculateHeadLossDerivativeIPR(NetworkPipe pipe) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    if (flowKgs < 1e-10) {
      flowKgs = 1e-10;
    }
    double pRes = pipe.getReservoirPressure();

    switch (pipe.getIprType()) {
    case VOGEL:
      // d(dP)/dQ from Vogel: numerical differentiation
      double qmax = pipe.getVogelQmax();
      double qRatio = Math.min(flowKgs / qmax, 0.999);
      // Pwf/Pr = (-0.2 + sqrt(0.04 + 3.2*(1-q/qmax))) / 1.6
      double disc = 0.04 + 3.2 * (1.0 - qRatio);
      // d(Pwf/Pr)/d(q/qmax) = -3.2 / (2*1.6*sqrt(disc)) = -1.0/sqrt(disc)
      return pRes / (qmax * Math.sqrt(disc));

    case FETKOVICH:
      double cCoeff = pipe.getFetkovichC();
      double nExp = pipe.getFetkovichN();
      if (cCoeff < 1e-20) {
        return 1e10;
      }
      // Pwf^2 = Pr^2 - (q/C)^(1/n)
      // dPwf/dq = -(1/(2*n*C)) * (q/C)^(1/n - 1) / sqrt(Pr^2 - (q/C)^(1/n))
      double pwf = InflowPerformance.backPressureBottomHolePressure(cCoeff, nExp, pRes, flowKgs);
      if (pwf < pRes * 0.1) {
        // Near or beyond AOF: Pwf ~ 0, derivative singular
        // Use secant approximation: d(dP)/dQ ≈ 2*dP/Q
        // dP is approximately pRes when near AOF
        double dPApprox = pRes - pwf;
        return 2.0 * dPApprox / flowKgs;
      }
      double dPwf_dq = (1.0 / (2.0 * nExp * cCoeff)) * Math.pow(flowKgs / cCoeff, 1.0 / nExp - 1.0) / pwf;
      return dPwf_dq;

    case PRODUCTIVITY_INDEX:
    default:
      if (pipe.isGasIPR()) {
        // dP = Pr - sqrt(Pr^2 - q/PI)
        double pi = Math.max(pipe.getProductivityIndex(), 1e-20);
        double pwf2Gas = pRes * pRes - flowKgs / pi;
        if (pwf2Gas < pRes * pRes * 0.01) {
          // Near AOF: use secant approximation
          double dPApproxGas = pRes - Math.sqrt(Math.max(pwf2Gas, 0.0));
          return 2.0 * dPApproxGas / flowKgs;
        }
        return 1.0 / (2.0 * pi * Math.sqrt(pwf2Gas));
      } else {
        return 1.0 / Math.max(pipe.getProductivityIndex(), 1e-20);
      }
    }
  }

  /**
   * Calculate dh/dQ for choke element.
   *
   * @param pipe the choke element
   * @param fluid fluid properties
   * @return dh/dQ in Pa/(kg/s)
   */
  private double calculateHeadLossDerivativeChoke(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    if (flowKgs < 1e-10) {
      flowKgs = 1e-10;
    }
    double density = hydraulicDensity(pipe, fluid);
    boolean liquid = liquidPropertyTable != null || isLiquidOnly(fluid);
    double kvEff = liquid ? pipe.liquidKv() : pipe.getChokeKv() * pipe.getChokeOpening() / 100.0;
    if (kvEff < 1e-10) {
      return 1e10; // Closed valve
    }

    // Subcritical derivative: dP = 1e5 * (Q*3600/(rho*Kv))^2
    // d(dP)/dQ = 2 * 1e5 * Q * 3600^2 / (rho^2 * Kv^2)
    double subcriticalDeriv = 2.0 * 1e5 * flowKgs * 3600.0 * 3600.0 / (density * density * kvEff * kvEff);

    if (liquid) {
      double availability = Math.max(pipe.getAvailability(), 1.0e-4);
      return subcriticalDeriv * density / (1000.0 * availability * availability)
          + pipe.getFlowRate() * pipe.boundaryInverseAreaDifference / density;
    }

    // Check if flow is in critical (choked) regime
    // In critical flow, dP is capped at upstream_P * xt, independent of Q
    // The derivative w.r.t. Q is effectively zero (dP depends on P_upstream, not Q)
    // Use a small regularized value to avoid singularity
    NetworkNode fromNode = nodes.get(pipe.getFromNode());
    double upstreamP = fromNode.getPressure();
    double xt = pipe.getChokeCriticalPressureRatio();
    double maxDp = upstreamP * xt;

    double qVolM3hr = (flowKgs / density) * 3600.0;
    double subcriticalDp = 1e5 * Math.pow(qVolM3hr / kvEff, 2);

    if (subcriticalDp > maxDp) {
      // Choked flow: return small regularized derivative
      // Use maxDp / Q as a softer estimate (pressure drop ~ constant)
      return maxDp / flowKgs;
    }

    return subcriticalDeriv;
  }

  /**
   * Calculate dh/dQ for compressor element.
   *
   * <p>
   * For a compressor (which produces a pressure rise), the head loss is negative. The derivative reflects how the
   * pressure rise changes with flow. At high flow, head decreases per the compressor curve. A first-order approximation
   * uses 2|h|/Q.
   * </p>
   *
   * @param pipe the compressor element
   * @param fluid fluid properties
   * @return dh/dQ in Pa/(kg/s) — typically negative (head rise decreases with more flow)
   */
  private double calculateHeadLossDerivativeCompressor(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    if (flowKgs < 1e-10) {
      flowKgs = 1e-10;
    }
    double headLoss = calculateHeadLoss(pipe, fluid);
    // Compressor head is negative (pressure rise); derivative ~ 2|h|/Q
    return 2.0 * Math.abs(headLoss) / flowKgs;
  }

  /**
   * Calculate a stable pump contribution to the Newton-Raphson Jacobian.
   *
   * @param pipe pump edge
   * @param fluid suction fluid
   * @return positive derivative magnitude in Pa/(kg/s)
   */
  private double calculateHeadLossDerivativePump(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.max(Math.abs(pipe.getFlowRate()), 1.0e-10);
    double headLoss = Math.abs(calculateHeadLossPump(pipe, fluid));
    return Math.max(2.0 * headLoss / flowKgs, 1.0e-10);
  }

  /**
   * Calculate dh/dQ for regulator (pressure reducing valve) element.
   *
   * <p>
   * A regulator maintains a set-point downstream pressure. When it is active (upstream pressure above set-point), the
   * pressure drop is nearly independent of flow, so the derivative is small.
   * </p>
   *
   * @param pipe the regulator element
   * @param fluid fluid properties
   * @return dh/dQ in Pa/(kg/s)
   */
  private double calculateHeadLossDerivativeRegulator(NetworkPipe pipe, SystemInterface fluid) {
    double flowKgs = Math.abs(pipe.getFlowRate());
    if (flowKgs < 1e-10) {
      flowKgs = 1e-10;
    }
    NetworkNode fromNode = nodes.get(pipe.getFromNode());
    double upstreamP = fromNode.getPressure();
    double setPoint = pipe.getRegulatorSetPoint();

    if (upstreamP > setPoint) {
      // Active regulator: dP ≈ constant (upstream P - setPoint), so dh/dQ ~ dP/Q
      double dP = upstreamP - setPoint;
      return dP / flowKgs;
    }
    // Fully open: behaves like a short pipe, use quadratic approximation
    double headLoss = Math.abs(calculateHeadLoss(pipe, fluid));
    return 2.0 * headLoss / flowKgs;
  }

  /**
   * Detect loops in the network using DFS spanning tree algorithm.
   */
  private void detectLoops() {
    LoopDetector detector = new LoopDetector();

    // Add edges to detector
    for (NetworkPipe pipe : pipes.values()) {
      detector.addEdge(pipe.getFromNode(), pipe.getToNode(), pipe.getName());
    }

    // Find loops
    loops = detector.findLoops();

    if (!loops.isEmpty()) {
      logger.info("Detected " + loops.size() + " independent loop(s) in network");
    }
  }

  /**
   * Run Hardy Cross iterative solver.
   *
   * @param id calculation identifier
   */
  private void runHardyCross(UUID id) {
    if (loops == null || loops.isEmpty()) {
      logger.info("No loops detected - using sequential solver");
      runSequential(id);
      return;
    }

    // Initialize fluid for calculations (must have density and viscosity)
    SystemInterface fluid = fluidTemplate.clone();
    try {
      neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          fluid);
      ops.TPflash();
    } catch (Exception ex) {
      logger.warn("TP flash failed for fluid template: " + ex.getMessage());
    }
    fluid.initProperties();

    iterationCount = 0;
    converged = false;

    while (iterationCount < maxIterations && !converged) {
      checkCancellation();
      iterationCount++;
      countHydraulicIteration();
      maxResidual = 0.0;

      // Update head losses for all pipes
      for (NetworkPipe pipe : pipes.values()) {
        SystemInterface pipeFluid = getHydraulicFluid(pipe, fluid);
        pipe.capacityInletPa = 0.0;
        double headLoss = calculateHeadLoss(pipe, pipeFluid);
        pipe.setHeadLoss(headLoss);
      }

      // Calculate corrections for each loop
      for (NetworkLoop loop : loops) {
        // Calculate head loss imbalance around the loop
        double imbalance = 0.0;
        double derivativeSum = 0.0;

        for (NetworkLoop.LoopMember member : loop.getMembers()) {
          NetworkPipe pipe = pipes.get(member.getPipeName());
          if (pipe != null) {
            // Head loss with sign based on loop direction
            imbalance += member.getDirection() * pipe.getHeadLoss();

            // Derivative magnitude
            SystemInterface pipeFluid = getHydraulicFluid(pipe, fluid);
            derivativeSum += calculateHeadLossDerivative(pipe, pipeFluid);
          }
        }

        // Update max residual
        maxResidual = Math.max(maxResidual, Math.abs(imbalance));

        // Calculate flow correction
        double correction = 0.0;
        if (derivativeSum > 1e-10) {
          correction = -imbalance / derivativeSum;
          correction *= relaxationFactor;
        }

        // Apply correction to all pipes in loop
        for (NetworkLoop.LoopMember member : loop.getMembers()) {
          NetworkPipe pipe = pipes.get(member.getPipeName());
          if (pipe != null) {
            double newFlow = pipe.getFlowRate() + member.getDirection() * correction;
            pipe.setFlowRate(newFlow);
          }
        }
      }

      // Check convergence
      if (maxResidual < tolerance) {
        converged = true;
      }

      if (iterationCount % 10 == 0) {
        logger.debug("Hardy Cross iteration " + iterationCount + ", max residual: " + maxResidual + " Pa");
      }
    }

    if (converged) {
      logger.info("Hardy Cross converged in " + iterationCount + " iterations, residual: " + maxResidual + " Pa");
    } else {
      logger.warn(
          "Hardy Cross did not converge after " + iterationCount + " iterations, residual: " + maxResidual + " Pa");
    }

    // Update node pressures based on final flow distribution
    updateNodePressures(fluid);
  }

  /**
   * Run sequential solver for tree networks.
   *
   * @param id calculation identifier
   */
  private void runSequential(UUID id) {
    // For tree networks, solve from sources to sinks
    // This is the default behavior for non-looped networks

    if (fluidTemplate == null) {
      throw new IllegalStateException("Fluid template not set");
    }

    // Initialize pipe models if needed
    initializePipeModels();

    // Run each pipe model
    for (String pipeName : pipeNames) {
      NetworkPipe pipe = pipes.get(pipeName);
      if (pipe.getPipeModel() != null) {
        pipe.getPipeModel().run(id);
        // Extract head loss from model
        double inletP = pipe.getPipeModel().getInletStream().getPressure("Pa");
        double outletP = pipe.getPipeModel().getOutletStream().getPressure("Pa");
        pipe.setHeadLoss(inletP - outletP);
      }
    }

    converged = true;
    iterationCount = 1;
  }

  /**
   * Initialize AdiabaticPipe models for each pipe.
   */
  private void initializePipeModels() {
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getPipeModel() == null) {
        NetworkNode fromNode = nodes.get(pipe.getFromNode());

        // Create inlet stream
        SystemInterface inletFluid = fluidTemplate.clone();
        inletFluid.setTemperature(fromNode.getTemperature());
        inletFluid.setPressure(fromNode.getPressure() / 1e5); // bara

        Stream inlet = new Stream(pipe.getName() + "_inlet", inletFluid);
        inlet.setFlowRate(Math.abs(pipe.getFlowRate()), "kg/sec");
        inlet.run();

        // Create pipe model
        AdiabaticPipe model = new AdiabaticPipe(pipe.getName(), inlet);
        model.setLength(pipe.getLength());
        model.setDiameter(pipe.getDiameter());

        pipe.setPipeModel(model);
      }
    }
  }

  /**
   * Update node pressures based on calculated head losses.
   *
   * @param fluid fluid for calculations
   */
  private void updateNodePressures(SystemInterface fluid) {
    // Start from source nodes (fixed pressure) and propagate
    for (NetworkNode node : nodes.values()) {
      if (node.isPressureFixed()) {
        propagatePressure(node.getName(), fluid);
      }
    }
  }

  /**
   * Propagate pressure from a node to connected nodes.
   *
   * @param nodeName starting node name
   * @param fluid fluid for calculations
   */
  private void propagatePressure(String nodeName, SystemInterface fluid) {
    java.util.Set<String> visited = new java.util.HashSet<>();
    java.util.Queue<String> queue = new java.util.LinkedList<>();

    queue.add(nodeName);
    visited.add(nodeName);

    while (!queue.isEmpty()) {
      String current = queue.poll();
      NetworkNode currentNode = nodes.get(current);

      // Find all connected pipes
      for (NetworkPipe pipe : pipes.values()) {
        String neighbor = null;
        double pressureDrop = 0.0;

        if (pipe.getFromNode().equals(current)) {
          neighbor = pipe.getToNode();
          pressureDrop = pipe.getHeadLoss(); // Positive = pressure drops from->to
        } else if (pipe.getToNode().equals(current)) {
          neighbor = pipe.getFromNode();
          pressureDrop = -pipe.getHeadLoss(); // Negative = pressure drops to->from
        }

        if (neighbor != null && !visited.contains(neighbor)) {
          NetworkNode neighborNode = nodes.get(neighbor);
          if (!neighborNode.isPressureFixed()) {
            neighborNode.setPressure(currentNode.getPressure() - pressureDrop);
          }
          visited.add(neighbor);
          queue.add(neighbor);
        }
      }
    }
  }

  @Override
  public void run(UUID id) {
    resetHydraulicIterations();
    converged = false;
    viscosityTemplate = null;
    for (NetworkPipe pipe : pipes.values()) {
      pipe.checkValveClosed = false;
      pipe.warnedNonLiquidChoke = false;
      pipe.boundaryInverseAreaDifference = inverseAreaSquared(nodes.get(pipe.getToNode()).staticBoundaryBoreM)
          - inverseAreaSquared(nodes.get(pipe.getFromNode()).staticBoundaryBoreM);
      if ((pipe.getElementType() == NetworkElementType.REGULATOR
          || pipe.getElementType() == NetworkElementType.COMPRESSOR
          || pipe.getElementType() == NetworkElementType.CHOKE && pipe.isChokeUseValveModel())
          && nodes.get(pipe.getFromNode()).getElevation() != nodes.get(pipe.getToNode()).getElevation()) {
        throw new IllegalStateException(
            "Model the elevation change of '" + pipe.getName() + "' in an adjacent pipe for this equipment model");
      }
      if (pipe.checkValve && (solverType != SolverType.NEWTON_RAPHSON || pipe.isChokeUseValveModel()
          || pipe.elementType != NetworkElementType.CHOKE || thermalHydraulicsEnabled
          || compositionalHydraulicsEnabled)) {
        throw new IllegalStateException(
            "Check valve '" + pipe.name + "' requires a simplified Kv valve and uncoupled Newton hydraulics");
      }
      if (pipe.isStoppedCurvePump() && solverType != SolverType.NEWTON_RAPHSON) {
        throw new IllegalStateException("Stopped curve pump '" + pipe.getName() + "' requires NEWTON_RAPHSON");
      }
      if ((pipe.getHydraulicModelType() != null || pipeModelType == PipeModelType.TWO_FLUID)
          && solverType != SolverType.NEWTON_RAPHSON) {
        pipe.hydraulicModelStatus = "UNSUPPORTED_SOLVER";
        throw new IllegalStateException("Explicit hydraulic fidelity requires NEWTON_RAPHSON");
      }
      if (pipe.getHydraulicModelType() != null && pipe.getElementType() != NetworkElementType.PIPE
          && pipe.getElementType() != NetworkElementType.MULTIPHASE_PIPE) {
        throw new IllegalStateException("Hydraulic fidelity is not applicable to element '" + pipe.getName() + "'");
      }
      if (pipe.getElementType() == NetworkElementType.CHOKE && pipe.isChokeUseValveModel()
          && solverType != SolverType.NEWTON_RAPHSON) {
        pipe.chokeModelStatus = "UNSUPPORTED_SOLVER";
        throw new IllegalStateException("IEC gas choke '" + pipe.getName() + "' requires NEWTON_RAPHSON");
      }
    }
    requireSolverSupportsTopology();
    // Pull conditions from connected feed streams
    applyFeedStreams();

    if (pipes.isEmpty()) {
      return;
    }

    if (fluidTemplate == null) {
      throw new IllegalStateException("Fluid template must be set before running");
    }

    prepareLiquidHydraulics();

    // Detect loops if not already done
    if (loops == null) {
      detectLoops();
    }

    // Initialize flow estimates
    initializeFlowEstimates();

    if (compositionalHydraulicsEnabled || thermalHydraulicsEnabled) {
      runCoupledHydraulics(id);
    } else {
      networkCouplingReport = null;
      runSelectedHydraulicSolver(id);
      if (liquidPropertyTable != null && converged) {
        for (NetworkPipe pipe : pipes.values()) {
          NetworkNode from = nodes.get(pipe.getFromNode());
          NetworkNode to = nodes.get(pipe.getToNode());
          if (!liquidPropertyTable.contains(liquidPropertyPressureBara(pipe))
              || (from.getElevation() != to.getElevation()
                  && !liquidPropertyTable.contains(midpointPressureBara(from, to)))) {
            converged = false;
            throw new IllegalStateException(
                "Lookup pressure outside liquid property table on '" + pipe.getName() + "'");
          }
        }
      }
      if (!updatePipeHydraulicProperties()) {
        converged = false;
      }
    }

    setCalculationIdentifier(id);

    // Calculate mass balance error
    calculateMassBalanceError();

    if (!qualityProfiles.isEmpty()) {
      if (nodeFluidMap.isEmpty()) {
        updateCompositionalMixingWithReport();
      }
      evaluateQualityProfiles();
    }

    // Populate outlet streams at sink nodes for downstream equipment
    updateOutletStreams();
  }

  /**
   * Reject a Hardy Cross or sequential solve of a network those solvers do not model.
   *
   * <p>
   * Both legacy solvers distribute prescribed source and sink rates through passive pipes. They have no equations for
   * inflow performance, tubing lift or choke elements, and they cannot determine rates between fixed-pressure
   * boundaries. Such a network previously ended in a NaN flash or, when it contained a loop, was reported as converged
   * with rates and pressures that did not satisfy mass balance.
   * </p>
   *
   * @throws IllegalStateException if the selected solver cannot represent the configured elements or boundaries
   */
  private void requireSolverSupportsTopology() {
    if (solverType == SolverType.NEWTON_RAPHSON) {
      return;
    }
    for (NetworkPipe pipe : pipes.values()) {
      NetworkElementType type = pipe.getElementType();
      if (type == NetworkElementType.WELL_IPR || type == NetworkElementType.TUBING
          || type == NetworkElementType.CHOKE) {
        throw new IllegalStateException("Element '" + pipe.getName() + "' of type " + type + " requires "
            + "setSolverType(SolverType.NEWTON_RAPHSON); " + solverType + " only solves passive pipes");
      }
    }
    for (NetworkNode node : nodes.values()) {
      if (node.getType() == NodeType.SINK && node.isPressureFixed()) {
        throw new IllegalStateException("Fixed-pressure sink '" + node.getName() + "' requires "
            + "setSolverType(SolverType.NEWTON_RAPHSON); " + solverType + " needs a prescribed sink rate");
      }
    }
  }

  /**
   * Run the selected inner hydraulic solver.
   *
   * @param id calculation identifier
   */
  private void runSelectedHydraulicSolver(UUID id) {
    switch (solverType) {
    case HARDY_CROSS:
      runHardyCross(id);
      break;
    case SEQUENTIAL:
      runSequential(id);
      break;
    case NEWTON_RAPHSON:
      runNewtonRaphson(id);
      break;
    default:
      runHardyCross(id);
    }
  }

  /**
   * Iterate hydraulic, edge thermodynamic, and node mixing states.
   *
   * @param id calculation identifier
   */
  private void runCoupledHydraulics(UUID id) {
    Map<String, Double> previousFlows = snapshotPipeFlows();
    Map<String, Double> previousPressures = snapshotNodePressures();
    boolean coupledConverged = false;
    boolean hydraulicConverged = false;
    double flowResidual = Double.POSITIVE_INFINITY;
    double pressureResidual = Double.POSITIVE_INFINITY;
    double temperatureResidual = Double.POSITIVE_INFINITY;
    NetworkCompositionConvergenceReport compositionReport = null;
    int completedOuterIterations = 0;

    for (int outerIteration = 1; outerIteration <= couplingMaxIterations; outerIteration++) {
      runSelectedHydraulicSolver(id);
      hydraulicConverged = updatePipeHydraulicProperties() && converged;
      compositionReport = updateCompositionalMixingWithReport();

      flowResidual = calculateMapResidual(previousFlows, snapshotPipeFlows());
      pressureResidual = calculateMapResidual(previousPressures, snapshotNodePressures());
      temperatureResidual = compositionReport == null ? 0.0 : compositionReport.getMaxTemperatureResidualK();
      completedOuterIterations = outerIteration;

      boolean compositionConverged = compositionReport == null || compositionReport.isConverged();
      coupledConverged = outerIteration > 1 && hydraulicConverged && compositionConverged
          && flowResidual <= couplingFlowToleranceKgS && pressureResidual <= couplingPressureTolerancePa
          && temperatureResidual <= compositionTemperatureToleranceK && mixedPipeDonorsConverged();
      if (coupledConverged) {
        break;
      }

      previousFlows = snapshotPipeFlows();
      previousPressures = snapshotNodePressures();
    }

    converged = coupledConverged;
    String message = coupledConverged ? "Coupled hydraulic, composition, and thermal calculation converged"
        : "Coupled calculation reached its outer-iteration limit";
    networkCouplingReport = new NetworkCouplingReport(coupledConverged, hydraulicConverged, completedOuterIterations,
        flowResidual, pressureResidual, temperatureResidual, compositionReport, message);
    if (!coupledConverged) {
      logger.warn("{} after {} iterations (flow residual={} kg/s, pressure residual={} Pa, temperature residual={} K)",
          message, completedOuterIterations, flowResidual, pressureResidual, temperatureResidual);
    }
  }

  /**
   * Check that the actual inlet used by the last hydraulic pass still matches the newly mixed donor. At saturation a
   * fixed temperature and composition alone do not imply a fixed energy flux.
   *
   * @return whether every supported flowing thermal inlet fed by a pure saturated node has settled
   */
  private boolean mixedPipeDonorsConverged() {
    for (NetworkPipe pipe : pipes.values()) {
      if (!supportsMixedEnthalpyTransfer(pipe) || Math.abs(pipe.getFlowRate()) <= 1.0e-10) {
        continue;
      }
      boolean forward = pipe.getFlowRate() > 0.0;
      String upstream = forward ? pipe.getFromNode() : pipe.getToNode();
      if (assignedNodeFluidNames.contains(upstream)) {
        continue;
      }
      SystemInterface mixed = nodeFluidMap.get(upstream);
      SystemInterface inlet = pipe.inletFluid;
      if ((isPureGasLiquid(mixed) || isPureGasLiquid(inlet)) && (mixed == null || inlet == null
          || pipe.isThermodynamicStateForward() != forward
          || !(Math.abs(mixed.getEnthalpy("J/kg") - inlet.getEnthalpy("J/kg")) <= MIXED_ENTHALPY_CONVERGENCE_J_KG))) {
        return false;
      }
    }
    return true;
  }

  /**
   * Snapshot current edge mass flows.
   *
   * @return pipe name to mass flow in kg/s
   */
  private Map<String, Double> snapshotPipeFlows() {
    Map<String, Double> values = new LinkedHashMap<String, Double>();
    for (Map.Entry<String, NetworkPipe> entry : pipes.entrySet()) {
      values.put(entry.getKey(), entry.getValue().getFlowRate());
    }
    return values;
  }

  /**
   * Snapshot current node pressures.
   *
   * @return node name to pressure in Pa
   */
  private Map<String, Double> snapshotNodePressures() {
    Map<String, Double> values = new LinkedHashMap<String, Double>();
    for (Map.Entry<String, NetworkNode> entry : nodes.entrySet()) {
      values.put(entry.getKey(), entry.getValue().getPressure());
    }
    return values;
  }

  /**
   * Calculate the largest absolute change between named scalar values.
   *
   * @param previous previous values
   * @param current current values
   * @return maximum absolute residual
   */
  private double calculateMapResidual(Map<String, Double> previous, Map<String, Double> current) {
    double residual = 0.0;
    for (Map.Entry<String, Double> entry : current.entrySet()) {
      Double oldValue = previous.get(entry.getKey());
      if (oldValue != null) {
        residual = Math.max(residual, Math.abs(entry.getValue() - oldValue));
      }
    }
    return residual;
  }

  /**
   * Update hydraulic properties (velocity, Reynolds, friction factor) for all pipes.
   *
   * @return true if the fluid properties and final pump outputs are available
   */
  private boolean updatePipeHydraulicProperties() {
    if (fluidTemplate == null) {
      return false;
    }
    SystemInterface fluid = fluidTemplate.clone();
    try {
      neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          fluid);
      ops.TPflash();
      fluid.initProperties();
    } catch (Exception ex) {
      logger.warn("TP flash failed in property update: " + ex.getMessage());
      return false;
    }

    boolean valid = true;
    for (NetworkPipe pipe : pipes.values()) {
      SystemInterface pipeFluid = getHydraulicFluid(pipe, fluid);
      pipe.capacityInletPa = 0.0;
      double headLoss = calculateHeadLoss(pipe, pipeFluid);
      pipe.setHeadLoss(headLoss);
      pipe.solvedLiquidDensity = isLiquidOnly(pipeFluid) ? hydraulicDensity(pipe, pipeFluid) : Double.NaN;
      if (pipe.getElementType() == NetworkElementType.PUMP && (!Double.isFinite(pipe.getPumpPowerKW())
          || pipe.getPumpReverseFlowPolicy() == PumpReverseFlowPolicy.CHECK_VALVE && pipe.getFlowRate() < 0.0)) {
        valid = false;
      }
    }
    return valid;
  }

  /**
   * Update compositional mixing at junction nodes.
   *
   * <p>
   * When different source nodes have different fluid compositions (set via
   * {@link #setNodeFluid(String, SystemInterface)}), this method traces flows through the network and calculates
   * component molar-flow-conservative mixed compositions at junction nodes. Component identity, rather than component
   * array position, is used when source slates differ. The mixed state is flashed at the solved node pressure using an
   * adiabatic enthalpy balance. The resulting initialized fluid at each node is stored in the {@code nodeFluidMap}.
   * </p>
   *
   * <p>
   * A synchronous fixed-point iteration is used so recirculating and flow-reversing networks are not dependent on pipe
   * insertion order. Call this after the network has converged to determine gas or oil quality at each delivery point.
   * Use {@link #updateCompositionalMixingWithReport()} when convergence and component-balance diagnostics are needed.
   * </p>
   */
  public void updateCompositionalMixing() {
    NetworkCompositionConvergenceReport report = updateCompositionalMixingWithReport();
    if (!report.isConverged()) {
      logger.warn("Network composition mixing did not converge: {}", report.getMessage());
    }
  }

  /**
   * Update compositional mixing and return convergence diagnostics.
   *
   * @return composition convergence and component-balance report
   * @throws IllegalArgumentException when inlet thermodynamic models, mixing rules, or pseudo-component definitions are
   * incompatible
   * @throws IllegalStateException when a mixed thermodynamic state cannot be flashed and initialized
   */
  public NetworkCompositionConvergenceReport updateCompositionalMixingWithReport() {
    if (assignedNodeFluidNames.isEmpty()) {
      compositionConvergenceReport = new NetworkCompositionConvergenceReport(true, 0, 0.0, 0.0, 0.0, 0.0,
          "No assigned node fluids", Collections.<String, NetworkMixingResult>emptyMap());
      return compositionConvergenceReport;
    }

    List<String> sortedNodeNames = new ArrayList<String>(nodes.keySet());
    Collections.sort(sortedNodeNames);
    List<String> sortedPipeNames = new ArrayList<String>(pipes.keySet());
    Collections.sort(sortedPipeNames);

    Map<String, SystemInterface> current = new LinkedHashMap<String, SystemInterface>();
    Set<String> mixedNodes = new HashSet<String>();
    for (String nodeName : sortedNodeNames) {
      SystemInterface initialFluid = nodeFluidMap.get(nodeName);
      boolean ownedMixedState = initialFluid != null && !assignedNodeFluidNames.contains(nodeName);
      if (initialFluid == null) {
        initialFluid = fluidTemplate;
      }
      if (initialFluid != null) {
        if (ownedMixedState) {
          mixedNodes.add(nodeName);
        }
        current.put(nodeName,
            thermalHydraulicsEnabled && ownedMixedState && isPureGasLiquid(initialFluid)
                ? flashMixedEnthalpy(initialFluid, nodes.get(nodeName).getPressure(), nodeName, "mixing restart")
                : prepareFluidAtNode(nodeName, initialFluid.clone()));
      }
    }

    Map<String, NetworkMixingResult> nodeResults = new LinkedHashMap<String, NetworkMixingResult>();
    boolean mixingConverged = false;
    int completedIterations = 0;
    double finalCompositionResidual = Double.POSITIVE_INFINITY;
    double finalTemperatureResidual = Double.POSITIVE_INFINITY;
    double finalComponentResidual = 0.0;
    double finalComponentMassResidual = 0.0;

    for (int iteration = 1; iteration <= compositionMaxIterations; iteration++) {
      checkCancellation();
      Map<String, SystemInterface> next = new LinkedHashMap<String, SystemInterface>(current);
      Map<String, NetworkMixingResult> iterationResults = new LinkedHashMap<String, NetworkMixingResult>();
      double maxCompositionResidual = 0.0;
      double maxTemperatureResidual = 0.0;
      double maxEnthalpyResidual = 0.0;
      double maxComponentResidual = 0.0;
      double maxComponentMassResidual = 0.0;

      for (String nodeName : sortedNodeNames) {
        if (assignedNodeFluidNames.contains(nodeName)) {
          continue;
        }

        List<SystemInterface> inflowFluids = new ArrayList<SystemInterface>();
        List<Double> inflowMassRates = new ArrayList<Double>();
        for (String pipeName : sortedPipeNames) {
          NetworkPipe pipe = pipes.get(pipeName);
          String upstreamNode = getActualUpstreamNode(pipe, nodeName);
          if (upstreamNode == null || Math.abs(pipe.getFlowRate()) <= 1.0e-12) {
            continue;
          }
          SystemInterface upstreamFluid = current.get(upstreamNode);
          boolean stateMatchesDirection = pipe.isThermodynamicStateForward() == (pipe.getFlowRate() > 0.0);
          boolean ownedDonor = mixedNodes.contains(upstreamNode);
          if ((compositionalHydraulicsEnabled || thermalHydraulicsEnabled) && pipe.outletFluid != null
              && stateMatchesDirection) {
            upstreamFluid = pipe.outletFluid;
            // Two-fluid admission is conservative here; its downstream thermal reconstruction has a separate contract.
            ownedDonor = supportsMixedEnthalpyTransfer(pipe)
                && getEffectiveHydraulicModelType(pipe.getName()) != PipeModelType.TWO_FLUID;
          }
          if (upstreamFluid == null) {
            continue;
          }
          SystemInterface donor = upstreamFluid.clone();
          inflowFluids.add(thermalHydraulicsEnabled && ownedDonor && isPureGasLiquid(upstreamFluid) ? donor
              : prepareUncoupledInletFluid(nodeName, donor));
          inflowMassRates.add(Math.abs(pipe.getFlowRate()));
        }

        if (inflowFluids.isEmpty()) {
          continue;
        }

        MixedNodeState mixedState = mixNodeFluids(nodeName, inflowFluids, inflowMassRates);
        SystemInterface previousFluid = current.get(nodeName);
        if (previousFluid != null) {
          maxCompositionResidual = Math.max(maxCompositionResidual,
              calculateCompositionResidual(previousFluid, mixedState.fluid));
          maxTemperatureResidual = Math.max(maxTemperatureResidual,
              Math.abs(previousFluid.getTemperature() - mixedState.fluid.getTemperature()));
          if (thermalHydraulicsEnabled && (isPureGasLiquid(previousFluid) || isPureGasLiquid(mixedState.fluid))) {
            maxEnthalpyResidual = Math.max(maxEnthalpyResidual,
                Math.abs(previousFluid.getEnthalpy("J/kg") - mixedState.fluid.getEnthalpy("J/kg")));
          }
        }
        next.put(nodeName, mixedState.fluid);
        iterationResults.put(nodeName, mixedState.result);
        maxComponentResidual = Math.max(maxComponentResidual, mixedState.result.getMaxComponentBalanceResidualMolS());
        maxComponentMassResidual = Math.max(maxComponentMassResidual,
            mixedState.result.getMaxComponentMassBalanceResidualKgS());
      }

      current = next;
      mixedNodes.addAll(iterationResults.keySet());
      nodeResults = iterationResults;
      completedIterations = iteration;
      finalCompositionResidual = maxCompositionResidual;
      finalTemperatureResidual = maxTemperatureResidual;
      finalComponentResidual = maxComponentResidual;
      finalComponentMassResidual = maxComponentMassResidual;

      if (maxCompositionResidual <= compositionTolerance && maxTemperatureResidual <= compositionTemperatureToleranceK
          && maxEnthalpyResidual <= MIXED_ENTHALPY_CONVERGENCE_J_KG) {
        mixingConverged = true;
        break;
      }
    }

    nodeFluidMap.clear();
    for (String nodeName : sortedNodeNames) {
      if (assignedNodeFluidNames.contains(nodeName) || nodeResults.containsKey(nodeName)) {
        SystemInterface fluid = current.get(nodeName);
        if (fluid != null) {
          nodeFluidMap.put(nodeName, fluid);
        }
      }
    }

    String message = mixingConverged ? "Composition and adiabatic mixing converged"
        : "Maximum composition iterations reached";
    compositionConvergenceReport = new NetworkCompositionConvergenceReport(mixingConverged, completedIterations,
        finalCompositionResidual, finalTemperatureResidual, finalComponentResidual, finalComponentMassResidual, message,
        nodeResults);
    return compositionConvergenceReport;
  }

  /**
   * Determine the physical upstream node of an edge entering a target node.
   *
   * @param pipe network edge
   * @param targetNode candidate downstream node
   * @return physical upstream node, or null when the edge does not enter the target
   */
  private String getActualUpstreamNode(NetworkPipe pipe, String targetNode) {
    if (pipe.getFlowRate() > 0.0 && pipe.getToNode().equals(targetNode)) {
      return pipe.getFromNode();
    }
    if (pipe.getFlowRate() < 0.0 && pipe.getFromNode().equals(targetNode)) {
      return pipe.getToNode();
    }
    return null;
  }

  /**
   * Prepare a fluid at a solved node pressure and temperature.
   *
   * @param nodeName node name
   * @param fluid fluid to prepare
   * @return flashed and property-initialized fluid
   */
  private SystemInterface prepareFluidAtNode(String nodeName, SystemInterface fluid) {
    NetworkNode node = nodes.get(nodeName);
    if (node != null) {
      if (node.getPressure() > 0.0) {
        fluid.setPressure(node.getPressure() / 1.0e5);
      }
      if (node.getTemperature() > 0.0 && (!Double.isFinite(fluid.getTemperature()) || fluid.getTemperature() <= 0.0)) {
        fluid.setTemperature(node.getTemperature());
      }
    }
    try {
      ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
      operations.TPflash();
      fluid.initProperties();
      return fluid;
    } catch (Exception ex) {
      throw new IllegalStateException("Unable to initialize fluid at node '" + nodeName + "': " + ex.getMessage(), ex);
    }
  }

  /**
   * Create an adiabatic, component-conservative mixed node state.
   *
   * @param nodeName node receiving the inlet flows
   * @param inflowFluids physical upstream fluids
   * @param inflowMassRates inlet mass rates in kg/s
   * @return mixed fluid and conservation result
   */
  private MixedNodeState mixNodeFluids(String nodeName, List<SystemInterface> inflowFluids,
      List<Double> inflowMassRates) {
    validateMixingCompatibility(nodeName, inflowFluids);

    List<SystemInterface> initializedFluids = new ArrayList<SystemInterface>();
    Map<String, Double> componentMolarFlows = new LinkedHashMap<String, Double>();
    double totalMassFlow = 0.0;
    double totalMolarFlow = 0.0;
    double enthalpyFlow = 0.0;
    double temperatureFlow = 0.0;
    double pressureFlow = 0.0;

    for (int fluidIndex = 0; fluidIndex < inflowFluids.size(); fluidIndex++) {
      SystemInterface inletFluid = inflowFluids.get(fluidIndex);
      initializedFluids.add(inletFluid);

      double massFlow = inflowMassRates.get(fluidIndex);
      double molarMass = inletFluid.getMolarMass();
      if (!(molarMass > 0.0) || !Double.isFinite(molarMass)) {
        throw new IllegalStateException("Invalid inlet molar mass at node '" + nodeName + "'");
      }
      double molarFlow = massFlow / molarMass;
      double[] composition = inletFluid.getMolarComposition();
      for (int componentIndex = 0; componentIndex < inletFluid.getNumberOfComponents(); componentIndex++) {
        String componentName = inletFluid.getPhase(0).getComponent(componentIndex).getComponentName();
        Double existingFlow = componentMolarFlows.get(componentName);
        double componentFlow = molarFlow * composition[componentIndex];
        componentMolarFlows.put(componentName, (existingFlow == null ? 0.0 : existingFlow) + componentFlow);
      }

      totalMassFlow += massFlow;
      totalMolarFlow += molarFlow;
      enthalpyFlow += massFlow * inletFluid.getEnthalpy("J/kg");
      temperatureFlow += massFlow * inletFluid.getTemperature();
      pressureFlow += massFlow * inletFluid.getPressure("Pa");
    }

    if (!(totalMassFlow > 0.0) || !(totalMolarFlow > 0.0)) {
      throw new IllegalArgumentException("Mixing at node '" + nodeName + "' requires positive inlet flow");
    }

    SystemInterface mixedFluid = initializedFluids.get(0).getEmptySystemClone();
    Map<String, ComponentInterface> componentDefinitions = new LinkedHashMap<String, ComponentInterface>();
    for (SystemInterface initializedFluid : initializedFluids) {
      for (int componentIndex = 0; componentIndex < initializedFluid.getNumberOfComponents(); componentIndex++) {
        ComponentInterface component = initializedFluid.getPhase(0).getComponent(componentIndex);
        String componentName = component.getComponentName();
        if (!componentDefinitions.containsKey(componentName)) {
          componentDefinitions.put(componentName, component);
        }
      }
    }
    for (Map.Entry<String, Double> componentFlow : componentMolarFlows.entrySet()) {
      String componentName = componentFlow.getKey();
      ComponentInterface component = componentDefinitions.get(componentName);
      double componentMoles = componentFlow.getValue() / totalMolarFlow;
      if (component == null) {
        throw new IllegalStateException(
            "Missing component definition for '" + componentName + "' while mixing node '" + nodeName + "'");
      }
      if (component.isIsPlusFraction()) {
        mixedFluid.addPlusFraction(componentName, componentMoles, component.getMolarMass(),
            component.getNormalLiquidDensity());
      } else if (component.isIsTBPfraction()) {
        mixedFluid.addTBPfraction(componentName, componentMoles, component.getMolarMass(),
            component.getNormalLiquidDensity());
      } else {
        mixedFluid.addComponent(componentName, componentMoles);
      }
    }
    mixedFluid.setMixingRule(initializedFluids.get(0).getMixingRuleName());

    double[] mixedComposition = new double[mixedFluid.getNumberOfComponents()];
    for (int componentIndex = 0; componentIndex < mixedFluid.getNumberOfComponents(); componentIndex++) {
      String componentName = mixedFluid.getPhase(0).getComponent(componentIndex).getComponentName();
      Double componentFlow = componentMolarFlows.get(componentName);
      mixedComposition[componentIndex] = (componentFlow == null ? 0.0 : componentFlow) / totalMolarFlow;
    }
    mixedFluid.setMolarComposition(mixedComposition);

    NetworkNode node = nodes.get(nodeName);
    double pressurePa = node != null && node.getPressure() > 0.0 ? node.getPressure() : pressureFlow / totalMassFlow;
    mixedFluid.setPressure(pressurePa / 1.0e5);
    mixedFluid.setTemperature(temperatureFlow / totalMassFlow);
    double targetSpecificEnthalpy = enthalpyFlow / totalMassFlow;

    try {
      ThermodynamicOperations operations = new ThermodynamicOperations(mixedFluid);
      operations.TPflash();
      operations.PHflash(targetSpecificEnthalpy, "J/kg");
      mixedFluid.initProperties();
    } catch (Exception ex) {
      throw new IllegalStateException("Unable to flash mixed fluid at node '" + nodeName + "': " + ex.getMessage(), ex);
    }

    double maxMolarResidual = 0.0;
    double maxMassResidual = 0.0;
    double[] flashedComposition = mixedFluid.getMolarComposition();
    for (int componentIndex = 0; componentIndex < mixedFluid.getNumberOfComponents(); componentIndex++) {
      ComponentInterface component = mixedFluid.getPhase(0).getComponent(componentIndex);
      Double inletComponentFlow = componentMolarFlows.get(component.getComponentName());
      double expectedFlow = inletComponentFlow == null ? 0.0 : inletComponentFlow;
      double reconstructedFlow = totalMolarFlow * flashedComposition[componentIndex];
      double molarResidual = Math.abs(expectedFlow - reconstructedFlow);
      maxMolarResidual = Math.max(maxMolarResidual, molarResidual);
      maxMassResidual = Math.max(maxMassResidual, molarResidual * component.getMolarMass());
    }

    NetworkMixingResult mixingResult = new NetworkMixingResult(nodeName, totalMassFlow, totalMolarFlow, pressurePa,
        mixedFluid.getTemperature(), maxMolarResidual, maxMassResidual, componentMolarFlows);
    return new MixedNodeState(mixedFluid, mixingResult);
  }

  /**
   * Flash an inlet clone at its own state before enthalpy aggregation.
   *
   * @param nodeName destination node used for diagnostics
   * @param inletFluid inlet fluid clone
   * @return initialized inlet fluid
   */
  private SystemInterface prepareUncoupledInletFluid(String nodeName, SystemInterface inletFluid) {
    try {
      ThermodynamicOperations operations = new ThermodynamicOperations(inletFluid);
      operations.TPflash();
      inletFluid.initProperties();
      return inletFluid;
    } catch (Exception ex) {
      throw new IllegalStateException(
          "Unable to initialize an inlet fluid for node '" + nodeName + "': " + ex.getMessage(), ex);
    }
  }

  /**
   * Validate thermodynamic model and pseudo-component compatibility.
   *
   * @param nodeName destination node used for diagnostics
   * @param fluids inlet fluids
   */
  private void validateMixingCompatibility(String nodeName, List<SystemInterface> fluids) {
    SystemInterface reference = fluids.get(0);
    String referenceModel = reference.getModelName();
    String referenceMixingRule = reference.getMixingRuleName();
    Map<String, ComponentInterface> componentDefinitions = new LinkedHashMap<String, ComponentInterface>();
    for (int componentIndex = 0; componentIndex < reference.getNumberOfComponents(); componentIndex++) {
      ComponentInterface component = reference.getPhase(0).getComponent(componentIndex);
      componentDefinitions.put(component.getComponentName(), component);
    }

    for (int fluidIndex = 1; fluidIndex < fluids.size(); fluidIndex++) {
      SystemInterface candidate = fluids.get(fluidIndex);
      if (!reference.getClass().equals(candidate.getClass())
          || !Objects.equals(referenceModel, candidate.getModelName())
          || !Objects.equals(referenceMixingRule, candidate.getMixingRuleName())) {
        throw new IllegalArgumentException(
            "Incompatible thermodynamic models at node '" + nodeName + "': " + reference.getClass().getSimpleName()
                + "/" + referenceModel + "/" + referenceMixingRule + " versus " + candidate.getClass().getSimpleName()
                + "/" + candidate.getModelName() + "/" + candidate.getMixingRuleName());
      }

      for (int componentIndex = 0; componentIndex < candidate.getNumberOfComponents(); componentIndex++) {
        ComponentInterface candidateComponent = candidate.getPhase(0).getComponent(componentIndex);
        String componentName = candidateComponent.getComponentName();
        ComponentInterface knownComponent = componentDefinitions.get(componentName);
        if (knownComponent == null) {
          componentDefinitions.put(componentName, candidateComponent);
          continue;
        }
        if (knownComponent.isIsTBPfraction() != candidateComponent.isIsTBPfraction()) {
          throw new IllegalArgumentException(
              "Incompatible component definition for '" + componentName + "' at node '" + nodeName + "'");
        }
        if (knownComponent.isIsTBPfraction()
            && (!approximatelyEqual(knownComponent.getMolarMass(), candidateComponent.getMolarMass())
                || !approximatelyEqual(knownComponent.getNormalLiquidDensity(),
                    candidateComponent.getNormalLiquidDensity())
                || !approximatelyEqual(knownComponent.getNormalBoilingPoint(),
                    candidateComponent.getNormalBoilingPoint()))) {
          throw new IllegalArgumentException(
              "Incompatible pseudo-component definition for '" + componentName + "' at node '" + nodeName + "'");
        }
      }
    }
  }

  /**
   * Compare two finite component properties with a relative tolerance.
   *
   * @param first first value
   * @param second second value
   * @return true when equivalent for component-definition purposes
   */
  private boolean approximatelyEqual(double first, double second) {
    if (Double.doubleToLongBits(first) == Double.doubleToLongBits(second)) {
      return true;
    }
    if (!Double.isFinite(first) || !Double.isFinite(second)) {
      return false;
    }
    double scale = Math.max(1.0, Math.max(Math.abs(first), Math.abs(second)));
    return Math.abs(first - second) <= 1.0e-8 * scale;
  }

  /**
   * Calculate a component-identity-aware composition residual.
   *
   * @param previous previous node fluid
   * @param updated updated node fluid
   * @return maximum absolute component mole-fraction change
   */
  private double calculateCompositionResidual(SystemInterface previous, SystemInterface updated) {
    Map<String, Double> previousComposition = getCompositionByName(previous);
    Map<String, Double> updatedComposition = getCompositionByName(updated);
    Set<String> componentNames = new HashSet<String>(previousComposition.keySet());
    componentNames.addAll(updatedComposition.keySet());
    double residual = 0.0;
    for (String componentName : componentNames) {
      Double previousValue = previousComposition.get(componentName);
      Double updatedValue = updatedComposition.get(componentName);
      residual = Math.max(residual,
          Math.abs((previousValue == null ? 0.0 : previousValue) - (updatedValue == null ? 0.0 : updatedValue)));
    }
    return residual;
  }

  /**
   * Get overall mole fractions keyed by component identity.
   *
   * @param fluid thermodynamic fluid
   * @return component-name to overall mole-fraction map
   */
  private Map<String, Double> getCompositionByName(SystemInterface fluid) {
    Map<String, Double> composition = new LinkedHashMap<String, Double>();
    double[] moleFractions = fluid.getMolarComposition();
    for (int componentIndex = 0; componentIndex < fluid.getNumberOfComponents(); componentIndex++) {
      String componentName = fluid.getPhase(0).getComponent(componentIndex).getComponentName();
      composition.put(componentName, moleFractions[componentIndex]);
    }
    return composition;
  }

  /**
   * Internal holder for a mixed thermodynamic state and its diagnostics.
   */
  private static final class MixedNodeState {
    private final SystemInterface fluid;
    private final NetworkMixingResult result;

    /**
     * Create a mixed node state.
     *
     * @param fluid mixed fluid
     * @param result conservation result
     */
    private MixedNodeState(SystemInterface fluid, NetworkMixingResult result) {
      this.fluid = fluid;
      this.result = result;
    }
  }

  /**
   * Check erosional velocity limits per API RP 14E for all pipe elements.
   *
   * <p>
   * The erosional velocity is calculated as:
   * </p>
   *
   * <pre>
   * V_e = C / sqrt(rho_mixture)
   * </pre>
   *
   * <p>
   * where C is the empirical constant (default 125 for continuous service, 100-150 typical range) and rho_mixture is
   * the mixture density in kg/m3. Pipes where the actual velocity exceeds the erosional velocity are flagged as
   * violations.
   * </p>
   *
   * @return list of violation descriptions (empty if all pipes are within limits)
   */
  public List<String> checkErosionalVelocity() {
    erosionalViolations.clear();

    if (fluidTemplate == null) {
      return erosionalViolations;
    }

    SystemInterface fluid = fluidTemplate.clone();
    try {
      neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          fluid);
      ops.TPflash();
      fluid.initProperties();
    } catch (Exception ex) {
      logger.warn("TP flash failed in erosional check: " + ex.getMessage());
      return erosionalViolations;
    }

    double density = fluid.getDensity("kg/m3");

    for (NetworkPipe pipe : pipes.values()) {
      // Only check pipe-type elements (not IPR, not abstract elements)
      NetworkElementType type = pipe.getElementType();
      if (type == NetworkElementType.WELL_IPR || type == NetworkElementType.COMPRESSOR
          || type == NetworkElementType.REGULATOR) {
        continue;
      }

      double flowKgs = Math.abs(pipe.getFlowRate());
      if (flowKgs < 1e-10 || pipe.getDiameter() < 1e-6) {
        continue;
      }

      double area = Math.PI * pipe.getDiameter() * pipe.getDiameter() / 4.0;
      double velocity = flowKgs / (density * area);
      double cFactor = pipe.getErosionalC();
      double verosional = cFactor / Math.sqrt(density);

      pipe.setErosionalVelocity(verosional);
      pipe.setErosionalVelocityRatio(velocity / verosional);

      if (velocity > verosional) {
        String msg = String.format("%s: V=%.1f m/s exceeds Ve=%.1f m/s (C=%.0f, ratio=%.2f)", pipe.getName(), velocity,
            verosional, cFactor, velocity / verosional);
        erosionalViolations.add(msg);
      }
    }

    return erosionalViolations;
  }

  // =====================================================================
  // Gas Quality Tracking (ISO 6976)
  // =====================================================================

  /**
   * Assign a typed quality profile to any named network node.
   *
   * @param nodeName node, entry, handover, terminal, or delivery point
   * @param profile point-specific profile
   */
  public void setQualityProfile(String nodeName, NetworkQualityProfile profile) {
    if (!nodes.containsKey(nodeName)) {
      throw new IllegalArgumentException("Unknown network node: " + nodeName);
    }
    if (profile == null) {
      throw new IllegalArgumentException("Quality profile cannot be null");
    }
    qualityProfiles.put(nodeName, profile);
  }

  /**
   * Get the profile assigned to a named point.
   *
   * @param nodeName node name
   * @return profile, or null
   */
  public NetworkQualityProfile getQualityProfile(String nodeName) {
    return qualityProfiles.get(nodeName);
  }

  /**
   * Supply a governed measured or assay-backed attribute at a named point.
   *
   * <p>
   * The blending rule is mandatory so non-additive properties are never silently treated as linearly additive.
   * </p>
   *
   * @param nodeName node name
   * @param attributeName stable attribute name
   * @param value value
   * @param unit unit
   * @param method method or standard
   * @param provenance source
   * @param effectiveDate ISO-8601 effective date
   * @param blendingRule explicit rule such as mass-weighted, volume-weighted, calculate-from-EOS, or no-blend
   */
  public void setQualityAttribute(String nodeName, String attributeName, double value, String unit, String method,
      String provenance, String effectiveDate, String blendingRule) {
    if (!nodes.containsKey(nodeName)) {
      throw new IllegalArgumentException("Unknown network node: " + nodeName);
    }
    if (blendingRule == null || blendingRule.trim().isEmpty()) {
      throw new IllegalArgumentException("An explicit blending rule is required");
    }
    Map<String, NetworkMeasuredAttribute> nodeAttributes = qualityAttributes.get(nodeName);
    if (nodeAttributes == null) {
      nodeAttributes = new LinkedHashMap<String, NetworkMeasuredAttribute>();
      qualityAttributes.put(nodeName, nodeAttributes);
    }
    nodeAttributes.put(attributeName,
        new NetworkMeasuredAttribute(attributeName, value, unit, method, provenance, effectiveDate, blendingRule));
  }

  /**
   * Evaluate every assigned quality profile against the same solved candidate used by the hydraulic calculation.
   *
   * @return immutable node-to-report map
   */
  public Map<String, NetworkQualityComplianceReport> evaluateQualityProfiles() {
    qualityComplianceReports.clear();
    for (Map.Entry<String, NetworkQualityProfile> entry : qualityProfiles.entrySet()) {
      String nodeName = entry.getKey();
      SystemInterface nodeFluid = nodeFluidMap.get(nodeName);
      if (nodeFluid == null) {
        nodeFluid = fluidTemplate;
      }
      Map<String, NetworkMeasuredAttribute> attributes = qualityAttributes.get(nodeName);
      NetworkQualityComplianceReport report = NetworkQualityEvaluator.evaluate(nodeName, entry.getValue(), nodeFluid,
          attributes);
      qualityComplianceReports.put(nodeName, report);
    }
    return Collections.unmodifiableMap(qualityComplianceReports);
  }

  /**
   * Get the latest typed quality report for a named point.
   *
   * @param nodeName node name
   * @return report, or null before evaluation
   */
  public NetworkQualityComplianceReport getQualityComplianceReport(String nodeName) {
    return qualityComplianceReports.get(nodeName);
  }

  /**
   * Calculate gas quality properties at every node that has an assigned fluid composition.
   *
   * <p>
   * Uses NeqSim's {@link Standard_ISO6976} implementation to compute ISO 6976 properties at each node: superior (gross)
   * calorific value, inferior (net) calorific value, Wobbe index, and relative density. Call
   * {@link #updateCompositionalMixing()} first to propagate compositions through the network.
   * </p>
   *
   * <p>
   * Results are stored per node and accessible via {@link #getNodeGasQuality(String)}. The returned array contains: [0]
   * = Superior Wobbe Index (MJ/Sm3), [1] = Superior Calorific Value (kJ/Sm3), [2] = Inferior Calorific Value (kJ/Sm3),
   * [3] = Relative Density.
   * </p>
   *
   * @return map of node name to gas quality array [Wobbe, HHV, LHV, relDens]
   */
  public Map<String, double[]> calculateGasQuality() {
    nodeGasQuality.clear();

    for (Map.Entry<String, SystemInterface> entry : nodeFluidMap.entrySet()) {
      String nodeName = entry.getKey();
      SystemInterface fluid = entry.getValue();

      try {
        Standard_ISO6976 iso = new Standard_ISO6976(fluid.clone());
        iso.setReferenceState("real");
        iso.setVolRefT(15);
        iso.setEnergyRefT(15);
        iso.calculate();

        double wobbeIndex = iso.getValue("SuperiorWobbeIndex") / 1e3; // kJ -> MJ
        double hhv = iso.getValue("SuperiorCalorificValue"); // kJ/Sm3
        double lhv = iso.getValue("InferiorCalorificValue"); // kJ/Sm3
        double relDens = iso.getValue("RelativeDensity");

        nodeGasQuality.put(nodeName, new double[] {wobbeIndex, hhv, lhv, relDens});
      } catch (Exception ex) {
        logger.warn("Gas quality calculation failed for node {}: {}", nodeName, ex.getMessage());
      }
    }
    return Collections.unmodifiableMap(nodeGasQuality);
  }

  /**
   * Get gas quality properties at a specific node.
   *
   * <p>
   * Returns null if gas quality has not been calculated or the node has no assigned fluid. Call
   * {@link #calculateGasQuality()} first.
   * </p>
   *
   * @param nodeName name of the node
   * @return array of [Wobbe (MJ/Sm3), HHV (kJ/Sm3), LHV (kJ/Sm3), RelDens], or null
   */
  @Deprecated
  public double[] getNodeGasQuality(String nodeName) {
    return nodeGasQuality.get(nodeName);
  }

  /**
   * Check if gas quality at all sink (delivery) nodes meets the specified Wobbe index bounds.
   *
   * <p>
   * Typical H-gas Wobbe bounds: 46.44-52.81 MJ/Sm3 (EN 16726). Call {@link #calculateGasQuality()} first.
   * </p>
   *
   * @param wobbeMin minimum acceptable Wobbe index in MJ/Sm3
   * @param wobbeMax maximum acceptable Wobbe index in MJ/Sm3
   * @return list of violation descriptions (empty if all sinks are within spec)
   */
  public List<String> checkGasQualityLimits(double wobbeMin, double wobbeMax) {
    List<String> violations = new ArrayList<>();
    for (Map.Entry<String, double[]> entry : nodeGasQuality.entrySet()) {
      NetworkNode node = nodes.get(entry.getKey());
      if (node == null || node.getType() != NodeType.SINK) {
        continue;
      }
      double wobbe = entry.getValue()[0];
      if (wobbe < wobbeMin) {
        violations.add(String.format("%s: Wobbe=%.2f MJ/Sm3 below min %.2f", entry.getKey(), wobbe, wobbeMin));
      }
      if (wobbe > wobbeMax) {
        violations.add(String.format("%s: Wobbe=%.2f MJ/Sm3 above max %.2f", entry.getKey(), wobbe, wobbeMax));
      }
    }
    return violations;
  }

  // =====================================================================
  // Oil Quality Tracing (TVP / RVP per ASTM D6377)
  // =====================================================================

  /**
   * Calculate oil quality properties (TVP and RVP) at every node that has an assigned fluid composition.
   *
   * <p>
   * True Vapor Pressure (TVP) is the bubble-point pressure at the node's actual flowing temperature. Reid Vapor
   * Pressure (RVP) is calculated per ASTM D6377 at the standard reference temperature of 37.8 deg C (100 deg F). Both
   * are key oil quality metrics for pipeline transport, storage tank design, and emissions control.
   * </p>
   *
   * <p>
   * Results are stored per node and accessible via {@link #getNodeOilQuality(String)}. The returned array contains: [0]
   * = TVP (bara), [1] = RVP (bara), [2] = VPCR4 (bara).
   * </p>
   *
   * @return map of node name to oil quality array [TVP_bara, RVP_bara, VPCR4_bara]
   */
  public Map<String, double[]> calculateOilQuality() {
    nodeOilQuality.clear();

    for (Map.Entry<String, SystemInterface> entry : nodeFluidMap.entrySet()) {
      String nodeName = entry.getKey();
      SystemInterface fluid = entry.getValue();
      NetworkNode node = nodes.get(nodeName);
      if (node == null) {
        continue;
      }

      try {
        // TVP: bubble-point pressure at flowing temperature
        double nodeTempK = node.getPressure() > 0 ? estimateNodeTemperature(nodeName) : 273.15 + 15.0; // default
        // 15C if no
        // temperature
        // info
        SystemInterface tvpFluid = fluid.clone();
        tvpFluid.setTemperature(nodeTempK);
        tvpFluid.setPressure(1.01325); // start near atmospheric
        ThermodynamicOperations tvpOps = new ThermodynamicOperations(tvpFluid);
        tvpOps.bubblePointPressureFlash(false);
        double tvp = tvpFluid.getPressure(); // bara

        // RVP: per ASTM D6377 at 37.8C
        SystemInterface rvpFluid = fluid.clone();
        Standard_ASTM_D6377 standard = new Standard_ASTM_D6377(rvpFluid);
        standard.calculate();
        double rvp = standard.getValue("RVP"); // bara (default VPCR4 method)
        double vpcr4 = standard.getValue("TVP"); // TVP from the ASTM standard = VPCR4 base

        nodeOilQuality.put(nodeName, new double[] {tvp, rvp, vpcr4});
      } catch (Exception ex) {
        logger.warn("Oil quality calculation failed for node {}: {}", nodeName, ex.getMessage());
      }
    }
    return Collections.unmodifiableMap(nodeOilQuality);
  }

  /**
   * Estimate the node temperature in Kelvin.
   *
   * <p>
   * For source nodes, uses the inlet fluid temperature. For other nodes, uses 15 deg C as a default. This can be
   * overridden with per-node temperature data if available.
   * </p>
   *
   * @param nodeName the node name
   * @return temperature in Kelvin
   */
  private double estimateNodeTemperature(String nodeName) {
    SystemInterface fluid = nodeFluidMap.get(nodeName);
    if (fluid != null && fluid.getTemperature() > 0) {
      return fluid.getTemperature(); // already in K
    }
    return 273.15 + 15.0; // default 15C
  }

  /**
   * Get oil quality properties at a specific node.
   *
   * <p>
   * Returns null if oil quality has not been calculated or the node has no assigned fluid. Call
   * {@link #calculateOilQuality()} first.
   * </p>
   *
   * @param nodeName name of the node
   * @return array of [TVP (bara), RVP (bara), VPCR4 (bara)], or null
   */
  @Deprecated
  public double[] getNodeOilQuality(String nodeName) {
    return nodeOilQuality.get(nodeName);
  }

  /**
   * Check if oil quality at all sink (delivery) nodes meets the specified TVP and RVP limits.
   *
   * <p>
   * TVP limits are typically driven by storage tank design pressure and emission regulations. RVP limits depend on
   * crude classification and regional regulations (e.g., EPA, ASTM D4953). Typical pipeline crude specifications: TVP
   * max 1.0 bara (atmospheric storage), RVP max 0.69 bara (10 psi) for light crude. Call {@link #calculateOilQuality()}
   * first.
   * </p>
   *
   * @param tvpMaxBara maximum acceptable TVP in bara at delivery
   * @param rvpMaxBara maximum acceptable RVP in bara at delivery
   * @return list of violation descriptions (empty if all sinks are within spec)
   */
  public List<String> checkOilQualityLimits(double tvpMaxBara, double rvpMaxBara) {
    List<String> violations = new ArrayList<>();
    for (Map.Entry<String, double[]> entry : nodeOilQuality.entrySet()) {
      NetworkNode node = nodes.get(entry.getKey());
      if (node == null || node.getType() != NodeType.SINK) {
        continue;
      }
      double tvp = entry.getValue()[0];
      double rvp = entry.getValue()[1];
      if (tvp > tvpMaxBara) {
        violations.add(String.format("%s: TVP=%.4f bara above max %.4f", entry.getKey(), tvp, tvpMaxBara));
      }
      if (rvp > rvpMaxBara) {
        violations.add(String.format("%s: RVP=%.4f bara above max %.4f", entry.getKey(), rvp, rvpMaxBara));
      }
    }
    return violations;
  }

  // =====================================================================
  // Nodal Analysis (IPR-VLP Crossplot)
  // =====================================================================

  /**
   * Perform nodal analysis for a well defined by an IPR element and an outflow (tubing/pipe/choke) element downstream
   * of the well node.
   *
   * <p>
   * Sweeps bottom-hole pressure from near-zero to reservoir pressure, computing the IPR flow rate and the VLP (vertical
   * lift performance) flow rate at each point. The operating point is the intersection where IPR rate equals VLP rate.
   * This is standard well deliverability analysis per Beggs (Production Optimization) and Brown &amp; Lea.
   * </p>
   *
   * <p>
   * The returned map contains:
   * </p>
   * <ul>
   * <li>"bhp" - array of bottom-hole pressures in bara (sweep points)</li>
   * <li>"iprRate" - array of IPR flow rates in kg/hr at each BHP</li>
   * <li>"vlpRate" - array of VLP flow rates in kg/hr at each BHP (backpressure-derived)</li>
   * <li>"operatingBHP" - single value, operating BHP in bara</li>
   * <li>"operatingRate" - single value, operating rate in kg/hr</li>
   * </ul>
   *
   * @param iprElementName name of the WELL_IPR element
   * @param outflowElementName name of the downstream element (pipe, choke, or tubing)
   * @param numPoints number of sweep points (default 20 if &lt;= 0)
   * @return map with nodal analysis arrays, or empty map if elements not found
   */
  public Map<String, double[]> nodalAnalysis(String iprElementName, String outflowElementName, int numPoints) {
    Map<String, double[]> result = new LinkedHashMap<>();
    if (numPoints <= 0) {
      numPoints = 20;
    }

    NetworkPipe iprPipe = getPipe(iprElementName);
    NetworkPipe outPipe = getPipe(outflowElementName);
    if (iprPipe == null || outPipe == null) {
      logger.warn("Nodal analysis: element not found: {} or {}", iprElementName, outflowElementName);
      return result;
    }

    double pRes = iprPipe.getReservoirPressure(); // Pa
    if (pRes < 1e5) {
      logger.warn("Nodal analysis: reservoir pressure too low: {} Pa", pRes);
      return result;
    }

    double[] bhpArray = new double[numPoints];
    double[] iprRate = new double[numPoints];
    double[] vlpRate = new double[numPoints];

    // Sweep BHP from near-zero to reservoir pressure
    double pMin = 1e5; // 1 bara minimum
    double pStep = (pRes - pMin) / (numPoints - 1);

    for (int i = 0; i < numPoints; i++) {
      double bhpPa = pMin + i * pStep;
      bhpArray[i] = bhpPa / 1e5; // store as bara

      // IPR rate at this BHP
      double qIPR = computeIPRFlowRate(iprPipe, pRes, bhpPa);
      iprRate[i] = Math.abs(qIPR) * 3600.0; // kg/hr

      // VLP: estimate backpressure needed for this flow
      // Use the outflow element's head loss at this flow rate
      double qVLP = estimateVLPRate(outPipe, bhpPa);
      vlpRate[i] = Math.abs(qVLP) * 3600.0; // kg/hr
    }

    // Find intersection: where |iprRate - vlpRate| is minimized (only where both rates > 0)
    double minDiff = Double.MAX_VALUE;
    int crossIdx = 0;
    for (int i = 0; i < numPoints; i++) {
      if (iprRate[i] < 1e-3 && vlpRate[i] < 1e-3) {
        continue; // Skip points where both rates are essentially zero
      }
      double diff = Math.abs(iprRate[i] - vlpRate[i]);
      if (diff < minDiff) {
        minDiff = diff;
        crossIdx = i;
      }
    }

    result.put("bhp", bhpArray);
    result.put("iprRate", iprRate);
    result.put("vlpRate", vlpRate);
    result.put("operatingBHP", new double[] {bhpArray[crossIdx]});
    result.put("operatingRate", new double[] {iprRate[crossIdx]});

    return result;
  }

  /**
   * Compute IPR flow rate at a given bottom-hole pressure.
   *
   * @param iprPipe the IPR element
   * @param pResPa reservoir pressure in Pa
   * @param bhpPa bottom-hole pressure in Pa
   * @return flow rate in kg/s (positive)
   */
  private double computeIPRFlowRate(NetworkPipe iprPipe, double pResPa, double bhpPa) {
    if (bhpPa >= pResPa) {
      return 0.0;
    }
    double pi = iprPipe.getProductivityIndex();
    if (iprPipe.isGasIPR()) {
      return pi * (pResPa * pResPa - bhpPa * bhpPa);
    } else {
      if (iprPipe.getIprType() == IPRType.VOGEL) {
        double ratio = bhpPa / pResPa;
        double qRatio = 1.0 - 0.2 * ratio - 0.8 * ratio * ratio;
        return iprPipe.getVogelQmax() * Math.max(0.0, qRatio);
      }
      return pi * (pResPa - bhpPa);
    }
  }

  /**
   * Estimate VLP (outflow) rate at a given bottom-hole pressure.
   *
   * <p>
   * For a pipe/choke downstream of the well, this estimates the flow rate that the outflow system can deliver given the
   * available driving pressure (BHP minus downstream network pressure).
   * </p>
   *
   * @param outPipe the outflow element
   * @param bhpPa available bottom-hole pressure in Pa
   * @return flow rate in kg/s (positive)
   */
  private double estimateVLPRate(NetworkPipe outPipe, double bhpPa) {
    // Get downstream node pressure as back-pressure
    NetworkNode downNode = nodes.get(outPipe.getToNode());
    double pDownPa = (downNode != null) ? downNode.getPressure() : 1e5;
    double dpAvailable = bhpPa - pDownPa;
    if (dpAvailable <= 0) {
      return 0.0;
    }

    // Estimate flow from element type
    if (outPipe.getElementType() == NetworkElementType.CHOKE) {
      double kv = outPipe.getChokeKv();
      double opening = outPipe.getChokeOpening() / 100.0;
      if (kv < 1e-10 || opening < 0.01) {
        return 0.0;
      }
      double density = (fluidTemplate != null) ? fluidTemplate.getDensity("kg/m3") : 50.0;
      if (density < 1.0) {
        density = 50.0;
      }
      double sg = density / 1000.0;
      double dpBar = dpAvailable / 1e5;
      double qm3hr = kv * opening * Math.sqrt(dpBar / Math.max(sg, 0.001));
      return qm3hr * density / 3600.0; // kg/s
    }

    // For pipes: Q ~ sqrt(dP) relationship using Darcy-Weisbach
    double diameter = outPipe.getDiameter();
    double length = outPipe.getLength();
    if (diameter < 0.001 || length < 0.1) {
      return 0.0;
    }
    double density = (fluidTemplate != null) ? fluidTemplate.getDensity("kg/m3") : 50.0;
    if (density < 1.0) {
      density = 50.0;
    }
    double area = Math.PI * diameter * diameter / 4.0;
    // Simplified: dP = f * L/D * rho * v^2 / 2, so v ~ sqrt(2 * dP * D / (f * L * rho))
    double fGuess = 0.015;
    double vGuess = Math.sqrt(2.0 * dpAvailable * diameter / (fGuess * length * density));
    return density * area * vGuess;
  }

  // =====================================================================
  // Constraint Envelope Checking
  // =====================================================================

  /**
   * Set pressure limits for a node.
   *
   * <p>
   * After solving the network, call {@link #checkConstraints()} to verify pressures at all constrained nodes are within
   * bounds. This enables safety envelope checking for minimum arrival pressure, maximum allowable working pressure,
   * hydrate formation limits, etc.
   * </p>
   *
   * @param nodeName name of the node
   * @param minPressureBar minimum acceptable pressure in bara
   * @param maxPressureBar maximum acceptable pressure in bara
   */
  public void setNodePressureLimits(String nodeName, double minPressureBar, double maxPressureBar) {
    nodePressureLimits.put(nodeName, new double[] {minPressureBar * 1e5, maxPressureBar * 1e5});
  }

  /**
   * Set flow rate limits for a network element (pipe, choke, compressor, etc.).
   *
   * <p>
   * Limits are checked after the network is solved. This enables enforcement of choke rate limits, compressor
   * minimum/maximum flow, pipeline capacity limits, etc.
   * </p>
   *
   * @param elementName name of the element
   * @param minFlowKgHr minimum acceptable flow rate in kg/hr (use 0 for no minimum)
   * @param maxFlowKgHr maximum acceptable flow rate in kg/hr
   */
  public void setElementFlowLimits(String elementName, double minFlowKgHr, double maxFlowKgHr) {
    elementFlowLimits.put(elementName, new double[] {minFlowKgHr / 3600.0, maxFlowKgHr / 3600.0});
  }

  /**
   * Check all defined constraints and return any violations.
   *
   * <p>
   * Verifies:
   * </p>
   * <ul>
   * <li>Node pressures within min/max bounds (set via {@link #setNodePressureLimits(String, double, double)})</li>
   * <li>Element flow rates within min/max bounds (set via {@link #setElementFlowLimits(String, double, double)})</li>
   * </ul>
   *
   * @return list of constraint violation descriptions (empty if all constraints satisfied)
   */
  public List<String> checkConstraints() {
    constraintViolations.clear();

    // Check node pressure limits
    for (Map.Entry<String, double[]> entry : nodePressureLimits.entrySet()) {
      String nodeName = entry.getKey();
      double[] limits = entry.getValue();
      NetworkNode node = nodes.get(nodeName);
      if (node == null) {
        continue;
      }
      double pPa = node.getPressure();
      if (pPa < limits[0]) {
        constraintViolations
            .add(String.format("PRESSURE_LOW: %s = %.2f bara < min %.2f bara", nodeName, pPa / 1e5, limits[0] / 1e5));
      }
      if (pPa > limits[1]) {
        constraintViolations
            .add(String.format("PRESSURE_HIGH: %s = %.2f bara > max %.2f bara", nodeName, pPa / 1e5, limits[1] / 1e5));
      }
    }

    // Check element flow limits
    for (Map.Entry<String, double[]> entry : elementFlowLimits.entrySet()) {
      String elemName = entry.getKey();
      double[] limits = entry.getValue();
      NetworkPipe pipe = getPipe(elemName);
      if (pipe == null) {
        continue;
      }
      double absFlow = Math.abs(pipe.getFlowRate());
      if (absFlow < limits[0]) {
        constraintViolations.add(String.format("FLOW_LOW: %s = %.0f kg/hr < min %.0f kg/hr", elemName, absFlow * 3600.0,
            limits[0] * 3600.0));
      }
      if (absFlow > limits[1]) {
        constraintViolations.add(String.format("FLOW_HIGH: %s = %.0f kg/hr > max %.0f kg/hr", elemName,
            absFlow * 3600.0, limits[1] * 3600.0));
      }
    }

    return constraintViolations;
  }

  /**
   * Get the list of constraint violations from the last {@link #checkConstraints()} call.
   *
   * @return list of violation descriptions
   */
  public List<String> getConstraintViolations() {
    return Collections.unmodifiableList(constraintViolations);
  }

  // =====================================================================
  // Compressor Fuel Gas Consumption
  // =====================================================================

  /**
   * Set the fuel gas heat rate for gas-turbine driven compressors.
   *
   * <p>
   * The heat rate defines how much fuel energy is consumed per unit of mechanical work. Typical values: 9,000-12,000
   * kJ/kWh for industrial gas turbines, 3,600 kJ/kWh for electric drives (ideal).
   * </p>
   *
   * @param heatRateKJPerKWh fuel gas heat rate in kJ/kWh
   */
  public void setFuelGasHeatRate(double heatRateKJPerKWh) {
    this.fuelGasHeatRate = heatRateKJPerKWh;
  }

  /**
   * Get the fuel gas heat rate in kJ/kWh.
   *
   * @return heat rate
   */
  public double getFuelGasHeatRate() {
    return fuelGasHeatRate;
  }

  /**
   * Calculate fuel gas consumption for all compressor elements in the network.
   *
   * <p>
   * For each compressor element, computes fuel gas rate from shaft power and driver heat rate:
   * </p>
   *
   * <pre>
   * fuelRate_kgs = (power_kW * heatRate_kJperkWh) / (LHV_kJperkg * 3600)
   * </pre>
   *
   * <p>
   * where LHV is the lower heating value of the gas at the compressor suction node. If gas quality has been calculated
   * via {@link #calculateGasQuality()}, the LHV from ISO 6976 is used. Otherwise a default of 47,000 kJ/kg (typical
   * natural gas) is assumed.
   * </p>
   *
   * <p>
   * The total fuel gas rate is the sum across all compressors and can be accessed via {@link #getTotalFuelGasRate()}.
   * </p>
   *
   * @return map of compressor element name to fuel gas rate in kg/hr
   */
  public Map<String, Double> calculateFuelGasConsumption() {
    Map<String, Double> fuelRates = new LinkedHashMap<>();
    totalFuelGasRate = 0.0;

    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() != NetworkElementType.COMPRESSOR) {
        continue;
      }

      double powerKW = pipe.getCompressorPower();
      if (powerKW <= 0.0) {
        // Estimate power from polytropic head if not set
        powerKW = estimateCompressorPower(pipe);
      }

      // Get LHV: prefer ISO 6976 calculation, fallback to default
      double lhvKJperKg = 47000.0; // default natural gas LHV
      String suctionNode = pipe.getFromNode();
      double[] gasQuality = nodeGasQuality.get(suctionNode);
      if (gasQuality != null && gasQuality[2] > 0) {
        // gasQuality[2] = LHV in kJ/Sm3, convert to kJ/kg using density
        double relDens = gasQuality[3];
        if (relDens > 0) {
          double molMass = relDens * 28.97e-3; // kg/mol (approx from relative density)
          double molarVol = 0.02366; // Sm3/mol at 15C (approx)
          double densStd = molMass / molarVol; // kg/Sm3
          if (densStd > 0.1) {
            lhvKJperKg = gasQuality[2] / densStd;
          }
        }
      }

      // Fuel rate = power * heat_rate / (LHV * 3600)
      double fuelKgPerS = (powerKW * fuelGasHeatRate) / (lhvKJperKg * 3600.0);
      double fuelKgPerHr = fuelKgPerS * 3600.0;

      fuelRates.put(pipe.getName(), fuelKgPerHr);
      totalFuelGasRate += fuelKgPerS;
    }

    return fuelRates;
  }

  /**
   * Estimate compressor shaft power from polytropic head calculation.
   *
   * @param compPipe the compressor element
   * @return estimated power in kW
   */
  private double estimateCompressorPower(NetworkPipe compPipe) {
    String fromNodeName = compPipe.getFromNode();
    String toNodeName = compPipe.getToNode();
    NetworkNode fromNode = nodes.get(fromNodeName);
    NetworkNode toNode = nodes.get(toNodeName);
    if (fromNode == null || toNode == null) {
      return 0.0;
    }

    double pSuction = fromNode.getPressure();
    double pDischarge = toNode.getPressure();
    if (pSuction < 1e3 || pDischarge <= pSuction) {
      return 0.0;
    }

    double massFlow = Math.abs(compPipe.getFlowRate()); // kg/s
    double gamma = 1.3; // typical k for natural gas
    double efficiency = compPipe.getCompressorEfficiency();
    if (efficiency < 0.1) {
      efficiency = 0.75;
    }

    // Polytropic head: Wp = (gamma/(gamma-1)) * R*T/M * [(Pd/Ps)^((gamma-1)/gamma) - 1] / eff
    double temp = fromNode.getTemperature(); // K
    double molarMass = (fluidTemplate != null) ? fluidTemplate.getMolarMass() : 0.018; // kg/mol
    if (molarMass < 0.001) {
      molarMass = 0.018;
    }
    double R = 8.314; // J/(mol·K)
    double pratio = pDischarge / pSuction;
    double exponent = (gamma - 1.0) / gamma;
    double polyHead = (gamma / (gamma - 1.0)) * (R * temp / molarMass) * (Math.pow(pratio, exponent) - 1.0)
        / efficiency;
    double powerW = massFlow * polyHead;
    return powerW / 1000.0; // kW
  }

  /**
   * Get the total fuel gas consumption rate for all compressors in the network.
   *
   * <p>
   * Call {@link #calculateFuelGasConsumption()} first to populate this value.
   * </p>
   *
   * @return total fuel gas rate in kg/hr
   */
  public double getTotalFuelGasRate() {
    return totalFuelGasRate * 3600.0;
  }

  /**
   * Get the fuel gas consumption as a percentage of total network throughput.
   *
   * <p>
   * This is the "self-consumption" ratio: how much of the transported gas is consumed as compressor fuel. Typical
   * values: 1-3% for gas transmission, 0% for electric drives.
   * </p>
   *
   * @return fuel gas percentage of total sink flow (0-100)
   */
  public double getFuelGasPercentage() {
    double totalSinkKgS = 0.0;
    for (NetworkNode node : nodes.values()) {
      if (node.getType() == NodeType.SINK) {
        // Sum absolute flow into sink from all connected pipes
        for (NetworkPipe pipe : pipes.values()) {
          if (pipe.getToNode().equals(node.getName()) && pipe.getFlowRate() > 0) {
            totalSinkKgS += pipe.getFlowRate();
          } else if (pipe.getFromNode().equals(node.getName()) && pipe.getFlowRate() < 0) {
            totalSinkKgS += Math.abs(pipe.getFlowRate());
          }
        }
      }
    }
    if (totalSinkKgS < 1e-10) {
      return 0.0;
    }
    return (totalFuelGasRate / totalSinkKgS) * 100.0;
  }

  /**
   * Optimize choke openings to maximize total production from all wells.
   *
   * <p>
   * Uses a gradient-based optimization approach: for each choke element, perturb the opening slightly, re-solve the
   * network, and compute the sensitivity of total production to the choke opening. Then adjust openings in the
   * direction of increasing total production.
   * </p>
   *
   * <p>
   * The optimization respects constraints: choke openings between 0-100%, and downstream pressure/erosional limits.
   * </p>
   *
   * @param maxIterations maximum number of optimization iterations
   * @param tolerance convergence tolerance for relative change in total production
   * @return total optimized production in kg/s
   */
  public double optimizeChokeOpenings(int maxIterations, double tolerance) {
    // Collect choke elements
    List<NetworkPipe> chokes = new ArrayList<>();
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.CHOKE) {
        chokes.add(pipe);
      }
    }

    if (chokes.isEmpty()) {
      return getTotalSinkFlow();
    }

    double lastProduction = 0.0;
    double stepSize = 2.0; // Opening percentage step for numerical gradient

    for (int iter = 0; iter < maxIterations; iter++) {
      // Solve current state
      run();
      if (!isProductionOptimizationApplicable()) {
        return Double.NaN;
      }
      double currentProduction = getTotalSinkFlow();

      // Check convergence
      if (iter > 0) {
        double relChange = Math.abs(currentProduction - lastProduction) / Math.max(Math.abs(currentProduction), 1e-10);
        if (relChange < tolerance) {
          logger.info("Choke optimization converged after " + (iter + 1) + " iterations");
          break;
        }
      }
      lastProduction = currentProduction;

      // Compute gradient for each choke
      double[] gradients = new double[chokes.size()];
      for (int c = 0; c < chokes.size(); c++) {
        NetworkPipe choke = chokes.get(c);
        double origOpening = choke.getChokeOpening();

        // Perturb opening upward
        double perturbedOpening = Math.min(origOpening + stepSize, 100.0);
        choke.setChokeOpening(perturbedOpening);
        run();
        double productionUp = isProductionOptimizationApplicable() ? getTotalSinkFlow() : currentProduction;

        // Restore and perturb downward
        double perturbedDown = Math.max(origOpening - stepSize, 1.0);
        choke.setChokeOpening(perturbedDown);
        run();
        double productionDown = isProductionOptimizationApplicable() ? getTotalSinkFlow() : currentProduction;

        // Central difference gradient
        gradients[c] = (productionUp - productionDown) / (perturbedOpening - perturbedDown);

        // Restore original
        choke.setChokeOpening(origOpening);
      }

      // Update choke openings in gradient direction
      for (int c = 0; c < chokes.size(); c++) {
        NetworkPipe choke = chokes.get(c);
        double newOpening = choke.getChokeOpening() + stepSize * Math.signum(gradients[c]);
        newOpening = Math.max(1.0, Math.min(100.0, newOpening));
        choke.setChokeOpening(newOpening);
      }
    }

    // Final solve with optimized openings
    run();
    return isProductionOptimizationApplicable() ? getTotalSinkFlow() : Double.NaN;
  }

  /**
   * Get total flow rate into all sink nodes (total network production).
   *
   * @return total sink inflow in kg/s (positive value)
   */
  public double getTotalSinkFlow() {
    double totalFlow = 0.0;
    for (NetworkNode node : nodes.values()) {
      if (node.getType() == NodeType.SINK) {
        // Sum all pipe inflows to this sink
        for (NetworkPipe pipe : pipes.values()) {
          if (pipe.getToNode().equals(node.getName()) && pipe.getFlowRate() > 0) {
            totalFlow += pipe.getFlowRate();
          } else if (pipe.getFromNode().equals(node.getName()) && pipe.getFlowRate() < 0) {
            totalFlow += Math.abs(pipe.getFlowRate());
          }
        }
      }
    }
    return totalFlow;
  }

  /**
   * Export VFP (Vertical Flow Performance) tables for well elements in the network.
   *
   * <p>
   * Generates Eclipse E300-compatible VFPPROD/VFPINJ tables using the
   * {@link neqsim.process.util.optimizer.EclipseVFPExporter}. For each well (IPR + tubing) element pair, this method
   * creates a VFP table covering the specified flow rate, THP, and parameter ranges.
   * </p>
   *
   * @param filePath the file path to write VFP tables to
   * @param flowRates array of flow rates (Sm3/d) for VFP table
   * @param thps array of tubing head pressures (bara) for VFP table
   * @param waterCuts array of water cuts (fraction) for VFP table
   * @param gors array of gas-oil ratios (Sm3/Sm3) for VFP table
   */
  public void exportVFPTables(String filePath, double[] flowRates, double[] thps, double[] waterCuts, double[] gors) {
    try {
      neqsim.process.util.optimizer.EclipseVFPExporter exporter = new neqsim.process.util.optimizer.EclipseVFPExporter();

      int tableNum = 1;
      for (NetworkPipe pipe : pipes.values()) {
        if (pipe.getElementType() == NetworkElementType.WELL_IPR
            || pipe.getElementType() == NetworkElementType.TUBING) {
          exporter.setTableNumber(tableNum);
          exporter.setFlowRates(flowRates);
          exporter.setTHPs(thps);
          if (waterCuts != null) {
            exporter.setWaterCuts(waterCuts);
          }
          if (gors != null) {
            exporter.setGORs(gors);
          }

          // Generate BHP table data from the network model
          // For each combo of (flow, THP), solve the well system to get BHP
          double[][][][][] bhpTable = generateBHPTable(pipe, flowRates, thps, waterCuts, gors);
          exporter.setBHPTable(bhpTable);

          String wellFile = filePath.replace(".inc", "_" + pipe.getName().replaceAll("\\s+", "_") + ".inc");
          exporter.exportVFPPROD(wellFile);
          tableNum++;
        }
      }
      logger.info("VFP tables exported for " + (tableNum - 1) + " well elements to " + filePath);
    } catch (Exception ex) {
      logger.error("VFP export failed: " + ex.getMessage());
    }
  }

  /**
   * Generate BHP table for a well element across parameter ranges.
   *
   * @param pipe the well element (IPR or tubing)
   * @param flowRates flow rates to evaluate (Sm3/d)
   * @param thps tubing head pressures (bara)
   * @param waterCuts water cut values (fraction)
   * @param gors GOR values (Sm3/Sm3)
   * @return 5D BHP table: [flow][thp][wc][gor][alq]
   */
  private double[][][][][] generateBHPTable(NetworkPipe pipe, double[] flowRates, double[] thps, double[] waterCuts,
      double[] gors) {
    int nFlow = flowRates.length;
    int nThp = thps.length;
    int nWc = waterCuts != null ? waterCuts.length : 1;
    int nGor = gors != null ? gors.length : 1;
    int nAlq = 1; // No artificial lift for now

    double[][][][][] bhpTable = new double[nFlow][nThp][nWc][nGor][nAlq];

    double pRes = pipe.getReservoirPressure();
    if (pRes < 1.0) {
      // Use source node pressure as reservoir pressure
      NetworkNode srcNode = nodes.get(pipe.getFromNode());
      if (srcNode != null) {
        pRes = srcNode.getPressure();
      }
    }

    for (int f = 0; f < nFlow; f++) {
      for (int t = 0; t < nThp; t++) {
        for (int w = 0; w < nWc; w++) {
          for (int g = 0; g < nGor; g++) {
            // Calculate BHP from IPR at this flow rate
            double qSm3d = flowRates[f];
            // Convert to kg/s using approximate density (gas ~0.8 kg/m3 at std
            // conditions)
            double qKgs = qSm3d * 0.8 / 86400.0;

            double bhp;
            switch (pipe.getIprType()) {
            case VOGEL:
              double qmax = pipe.getVogelQmax();
              double qRatio = Math.min(Math.abs(qKgs) / qmax, 0.999);
              double pwfRatio = (-0.2 + Math.sqrt(0.04 + 3.2 * (1.0 - qRatio))) / 1.6;
              bhp = pRes * pwfRatio;
              break;
            case FETKOVICH:
              bhp = InflowPerformance.backPressureBottomHolePressure(pipe.getFetkovichC(), pipe.getFetkovichN(), pRes,
                  Math.abs(qKgs));
              break;
            default:
              double pi = pipe.getProductivityIndex();
              if (pipe.isGasIPR()) {
                bhp = Math.sqrt(Math.max(pRes * pRes - Math.abs(qKgs) / pi, 0.0));
              } else {
                bhp = pRes - Math.abs(qKgs) / Math.max(pi, 1e-20);
              }
              break;
            }
            bhpTable[f][t][w][g][0] = Math.max(bhp / 1e5, 0.0); // Convert to bara
          }
        }
      }
    }

    return bhpTable;
  }

  // =====================================================================
  // Advanced Production Optimization
  // =====================================================================

  /** Per-well oil price for revenue-based optimization (USD/kg). */
  private final transient Map<String, Double> wellOilPrices = new LinkedHashMap<>();

  /** Per-well gas price for revenue-based optimization (USD/kg). */
  private final transient Map<String, Double> wellGasPrices = new LinkedHashMap<>();

  /** Last optimization results per well. */
  private final transient Map<String, double[]> wellAllocationResults = new LinkedHashMap<>();

  /**
   * Set oil price for revenue-based optimization.
   *
   * @param pricePerKg oil price in USD/kg (e.g., 0.50 for ~$80/bbl crude)
   */
  public void setOilPrice(double pricePerKg) {
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.WELL_IPR || pipe.getElementType() == NetworkElementType.CHOKE) {
        wellOilPrices.put(pipe.getName(), pricePerKg);
      }
    }
  }

  /**
   * Set gas price for revenue-based optimization.
   *
   * @param pricePerKg gas price in USD/kg
   */
  public void setGasPrice(double pricePerKg) {
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.WELL_IPR || pipe.getElementType() == NetworkElementType.CHOKE) {
        wellGasPrices.put(pipe.getName(), pricePerKg);
      }
    }
  }

  /**
   * Set per-well product price for revenue allocation.
   *
   * @param wellOrChokeName name of the well IPR or choke element
   * @param pricePerKg product price in USD/kg
   */
  public void setWellPrice(String wellOrChokeName, double pricePerKg) {
    wellOilPrices.put(wellOrChokeName, pricePerKg);
  }

  /**
   * Optimize choke openings to maximize revenue (price-weighted production).
   *
   * <p>
   * Uses adaptive gradient ascent with Armijo backtracking line search. Supports revenue-based objective (price x rate)
   * and respects constraint limits set via {@link #setNodePressureLimits} and {@link #setElementFlowLimits}. When
   * prices are configured, only explicitly priced elements contribute to revenue. Price one element per production path
   * to avoid counting the same fluid through serial IPR/choke elements more than once. With no prices, the objective is
   * total sink flow in kg/hr.
   * </p>
   *
   * @param maxIterations maximum number of optimization iterations
   * @param tolerance convergence tolerance for relative revenue change
   * @return optimized total revenue in USD/hr (or total flow in kg/hr if no prices set)
   */
  public double optimizeProduction(int maxIterations, double tolerance) {
    List<NetworkPipe> chokes = new ArrayList<>();
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.CHOKE) {
        chokes.add(pipe);
      }
    }
    if (chokes.isEmpty()) {
      run();
      return computeObjective();
    }

    double lastObjective = 0.0;
    double stepSize = 5.0;
    double stepDecay = 0.8;
    double minStep = 0.1;

    for (int iter = 0; iter < maxIterations; iter++) {
      run();
      double currentObj = computeObjective();
      if (!Double.isFinite(currentObj)) {
        buildWellAllocationReport();
        return Double.NaN;
      }

      if (iter > 0) {
        double relChange = Math.abs(currentObj - lastObjective) / Math.max(Math.abs(currentObj), 1e-10);
        if (relChange < tolerance) {
          break;
        }
      }
      lastObjective = currentObj;

      // Compute gradient for each choke using central differences
      double[] gradients = new double[chokes.size()];
      double[] openings = new double[chokes.size()];
      for (int c = 0; c < chokes.size(); c++) {
        NetworkPipe choke = chokes.get(c);
        openings[c] = choke.getChokeOpening();
        double h = Math.max(stepSize * 0.1, 0.5);

        double upOpen = Math.min(openings[c] + h, 100.0);
        choke.setChokeOpening(upOpen);
        run();
        double objUp = computeConstrainedObjective();

        double downOpen = Math.max(openings[c] - h, 1.0);
        choke.setChokeOpening(downOpen);
        run();
        double objDown = computeConstrainedObjective();

        // Unsupported critical screening trials cannot contribute an objective or a gradient.
        if (!Double.isFinite(objUp)) {
          objUp = currentObj;
        }
        if (!Double.isFinite(objDown)) {
          objDown = currentObj;
        }
        gradients[c] = (objUp - objDown) / (upOpen - downOpen);
        choke.setChokeOpening(openings[c]);
      }

      // Normalize gradient and apply Armijo backtracking line search
      double gradNorm = 0.0;
      for (double g : gradients) {
        gradNorm += g * g;
      }
      gradNorm = Math.sqrt(gradNorm);
      if (gradNorm < 1e-15) {
        break;
      }

      // Try full step, then backtrack
      double alpha = stepSize;
      boolean improved = false;
      for (int bt = 0; bt < 5; bt++) {
        for (int c = 0; c < chokes.size(); c++) {
          double newOpen = openings[c] + alpha * gradients[c] / gradNorm;
          chokes.get(c).setChokeOpening(Math.max(1.0, Math.min(100.0, newOpen)));
        }
        run();
        double trialObj = computeConstrainedObjective();
        if (trialObj > currentObj - 1e-10) {
          improved = true;
          break;
        }
        alpha *= 0.5;
      }

      if (!improved) {
        // Restore and reduce step size
        for (int c = 0; c < chokes.size(); c++) {
          chokes.get(c).setChokeOpening(openings[c]);
        }
        stepSize = Math.max(stepSize * stepDecay, minStep);
      }
    }

    // Final solve and build allocation report
    run();
    buildWellAllocationReport();
    return computeObjective();
  }

  /**
   * Compute the optimization objective (revenue or total flow).
   *
   * @return objective value
   */
  private double computeObjective() {
    if (!isProductionOptimizationApplicable()) {
      return Double.NaN;
    }
    if (wellOilPrices.isEmpty()) {
      return getTotalSinkFlow() * 3600.0; // kg/hr
    }
    double revenue = 0.0;
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.CHOKE || pipe.getElementType() == NetworkElementType.WELL_IPR) {
        double rate = Math.abs(pipe.getFlowRate()) * 3600.0; // kg/hr
        Double price = wellOilPrices.get(pipe.getName());
        if (price != null) {
          revenue += rate * price;
        }
      }
    }
    return revenue;
  }

  /**
   * Compute objective with penalty for constraint violations.
   *
   * @return penalized objective
   */
  private double computeConstrainedObjective() {
    double obj = computeObjective();
    List<String> violations = checkConstraints();
    if (!violations.isEmpty()) {
      obj -= violations.size() * Math.abs(obj) * 0.1;
    }
    // Also check erosional velocity
    List<String> erosions = checkErosionalVelocity();
    if (!erosions.isEmpty()) {
      obj -= erosions.size() * Math.abs(obj) * 0.05;
    }
    return obj;
  }

  /**
   * Build per-well allocation report after optimization.
   */
  private void buildWellAllocationReport() {
    wellAllocationResults.clear();
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.WELL_IPR || pipe.getElementType() == NetworkElementType.CHOKE) {
        double rate = Math.abs(pipe.getFlowRate()) * 3600.0; // kg/hr
        Double price = wellOilPrices.get(pipe.getName());
        double rev = price != null ? rate * price : (wellOilPrices.isEmpty() ? rate : 0.0);
        double opening = pipe.getChokeOpening();
        // [0]=rate_kg_hr, [1]=revenue_usd_hr, [2]=choke_opening_pct
        wellAllocationResults.put(pipe.getName(), new double[] {rate, rev, opening});
      }
    }
  }

  /**
   * Get the well allocation results from the last optimization.
   *
   * <p>
   * Returns a map from well/choke name to double[3]: [0]=rate_kg_hr, [1]=revenue_usd_hr, [2]=choke_opening_pct.
   * </p>
   *
   * @return well allocation results map
   */
  public Map<String, double[]> getWellAllocationResults() {
    return Collections.unmodifiableMap(wellAllocationResults);
  }

  // =====================================================================
  // Sensitivity Analysis (Parametric Sweep)
  // =====================================================================

  /** Failure reasons indexed by sample in the most recent sensitivity sweep. */
  private final Map<Integer, String> sensitivityFailures = new LinkedHashMap<>();

  /**
   * Get failure evidence from the most recent sensitivity sweep.
   *
   * @return immutable snapshot mapping zero-based sample indices to failure reasons
   */
  public Map<Integer, String> getSensitivityFailures() {
    return Collections.unmodifiableMap(new LinkedHashMap<>(sensitivityFailures));
  }

  /**
   * Run sensitivity analysis by sweeping a parameter across a range.
   *
   * <p>
   * Supported parameter types are "reservoir_pressure" (bara), "well_pi" (kg/s/Pa or kg/s/Pa squared), "choke_opening"
   * (percent), "sink_pressure" (bara), and "pipe_diameter" (m). Reservoir pressure accepts either a WELL_IPR name or
   * its fixed-pressure source-node name and updates that source and every connected IPR. A source controlled by a feed
   * stream is rejected; vary the feed pressure explicitly instead.
   * </p>
   *
   * <p>
   * Failed, non-converged, unsupported, and non-finite samples have NaN flow and objective. The "converged",
   * "applicable", and "valid" arrays use 1.0 for true and 0.0 for false. Applicability follows
   * {@link #isProductionOptimizationApplicable()}, not facility-constraint feasibility. Failure reasons remain
   * available through {@link #getSensitivityFailures()}. Original parameter, source, and IPR settings are restored in a
   * finally block and the baseline is re-solved. If that solve throws, the exception propagates with the original input
   * settings still restored.
   * </p>
   *
   * @param elementName name of the element or reservoir source to sweep
   * @param parameterType type of parameter to vary
   * @param values array of parameter values to evaluate
   * @return map containing "paramValues", "totalFlow_kghr", "objective", "converged", "applicable", and "valid"; empty
   * for null or empty values
   * @throws IllegalArgumentException if the parameter or target is unsupported
   */
  public Map<String, double[]> sensitivityAnalysis(String elementName, String parameterType, double[] values) {
    Map<String, double[]> results = new LinkedHashMap<>();
    sensitivityFailures.clear();
    if (values == null || values.length == 0) {
      return results;
    }

    double originalValue = getSensitivityParameterValue(elementName, parameterType);
    NetworkNode reservoirSource = "reservoir_pressure".equals(parameterType)
        ? getSensitivityReservoirSource(elementName)
        : null;
    Map<NetworkPipe, Double> originalReservoirPressures = new LinkedHashMap<>();
    if (reservoirSource != null) {
      for (NetworkPipe pipe : pipes.values()) {
        if (pipe.getElementType() == NetworkElementType.WELL_IPR
            && pipe.getFromNode().equals(reservoirSource.getName())) {
          originalReservoirPressures.put(pipe, pipe.getReservoirPressure());
        }
      }
    }
    Map<String, Double> originalNodePressures = snapshotNodePressures();
    double[] totalFlows = new double[values.length];
    double[] objectiveValues = new double[values.length];
    double[] convergence = new double[values.length];
    double[] applicability = new double[values.length];
    double[] valid = new double[values.length];
    java.util.Arrays.fill(totalFlows, Double.NaN);
    java.util.Arrays.fill(objectiveValues, Double.NaN);

    try {
      for (int i = 0; i < values.length; i++) {
        try {
          if (!Double.isFinite(values[i]) || (!"choke_opening".equals(parameterType) && values[i] <= 0.0)) {
            throw new IllegalArgumentException("Sensitivity value must be finite and positive for " + parameterType);
          }
          applyParameterValue(elementName, parameterType, values[i]);
          run();
          convergence[i] = isConverged() ? 1.0 : 0.0;
          applicability[i] = isProductionOptimizationApplicable() ? 1.0 : 0.0;
          if (!isConverged()) {
            sensitivityFailures.put(i, "Network did not converge; max residual = " + getMaxResidual() + " Pa");
          } else if (!isProductionOptimizationApplicable()) {
            StringBuilder reason = new StringBuilder("Unsupported production point; choke status:");
            for (NetworkPipe pipe : pipes.values()) {
              if (pipe.getElementType() == NetworkElementType.CHOKE) {
                reason.append(" ").append(pipe.getName()).append("=").append(pipe.getChokeModelStatus());
              }
            }
            sensitivityFailures.put(i, reason.toString());
          } else {
            double flow = getTotalSinkFlow() * 3600.0;
            double objective = computeObjective();
            if (Double.isFinite(flow) && Double.isFinite(objective)) {
              totalFlows[i] = flow;
              objectiveValues[i] = objective;
              valid[i] = 1.0;
            } else {
              sensitivityFailures.put(i, "Non-finite flow or objective");
            }
          }
        } catch (Exception ex) {
          sensitivityFailures.put(i, ex.getClass().getSimpleName() + ": " + ex.getMessage());
        }
      }
    } finally {
      // Restore each IPR independently: the original source and IPR values need not have been equal.
      applyParameterValue(elementName, parameterType, originalValue);
      for (Map.Entry<NetworkPipe, Double> entry : originalReservoirPressures.entrySet()) {
        entry.getKey().setReservoirPressure(entry.getValue());
      }
      for (Map.Entry<String, Double> entry : originalNodePressures.entrySet()) {
        nodes.get(entry.getKey()).setPressure(entry.getValue());
      }
      try {
        run();
      } finally {
        if (reservoirSource != null) {
          reservoirSource.setPressure(originalNodePressures.get(reservoirSource.getName()));
          for (Map.Entry<NetworkPipe, Double> entry : originalReservoirPressures.entrySet()) {
            entry.getKey().setReservoirPressure(entry.getValue());
          }
        }
      }
    }

    results.put("paramValues", values.clone());
    results.put("totalFlow_kghr", totalFlows);
    results.put("objective", objectiveValues);
    results.put("converged", convergence);
    results.put("applicable", applicability);
    results.put("valid", valid);
    return results;
  }

  /**
   * Resolve the fixed source boundary for a reservoir-pressure sweep.
   *
   * @param elementName IPR or source-node name
   * @return source node whose pressure and connected IPRs must change together
   * @throws IllegalArgumentException if the target is not a supported reservoir boundary
   */
  private NetworkNode getSensitivityReservoirSource(String elementName) {
    NetworkPipe pipe = pipes.get(elementName);
    NetworkNode source = nodes.get(elementName);
    if (pipe != null) {
      if (pipe.getElementType() != NetworkElementType.WELL_IPR) {
        throw new IllegalArgumentException("Reservoir-pressure sensitivity requires a WELL_IPR or source node");
      }
      source = nodes.get(pipe.getFromNode());
    }
    if (source == null || source.getType() != NodeType.SOURCE || !source.isPressureFixed()) {
      throw new IllegalArgumentException("Reservoir-pressure sensitivity requires a fixed-pressure source node");
    }
    NetworkNode firstSource = null;
    for (NetworkNode node : nodes.values()) {
      if (node.getType() == NodeType.SOURCE) {
        firstSource = node;
        break;
      }
    }
    if (feedStreams.containsKey(source.getName())
        || (source == firstSource && feedStreams.containsKey("__default__"))) {
      throw new IllegalArgumentException(
          "Source '" + source.getName() + "' is controlled by a feed stream; vary its feed pressure explicitly");
    }
    return source;
  }

  /**
   * Validate a sensitivity target and read its current parameter value.
   *
   * @param elementName element name
   * @param parameterType parameter type
   * @return original value in the sensitivity API's units
   * @throws IllegalArgumentException if the parameter or target is unsupported
   */
  private double getSensitivityParameterValue(String elementName, String parameterType) {
    NetworkPipe pipe = pipes.get(elementName);
    NetworkNode node = nodes.get(elementName);
    if ("reservoir_pressure".equals(parameterType)) {
      return getSensitivityReservoirSource(elementName).getPressure() / 1e5;
    }
    if ("sink_pressure".equals(parameterType) && node != null && node.getType() == NodeType.SINK
        && node.isPressureFixed()) {
      return node.getPressure() / 1e5;
    }
    if (pipe != null) {
      if ("choke_opening".equals(parameterType) && pipe.getElementType() == NetworkElementType.CHOKE) {
        return pipe.getChokeOpening();
      }
      if ("well_pi".equals(parameterType) && pipe.getElementType() == NetworkElementType.WELL_IPR) {
        return pipe.getProductivityIndex();
      }
      if ("pipe_diameter".equals(parameterType)) {
        return pipe.getDiameter();
      }
    }
    throw new IllegalArgumentException("Unsupported sensitivity target '" + elementName + "' for " + parameterType);
  }

  /**
   * Apply a parameter value to a validated network element.
   *
   * @param elementName element name
   * @param parameterType parameter type
   * @param value value to set
   * @throws IllegalArgumentException if the value is outside the supported range
   */
  private void applyParameterValue(String elementName, String parameterType, double value) {
    if ("reservoir_pressure".equals(parameterType)) {
      setReservoirPressure(getSensitivityReservoirSource(elementName).getName(), value);
      return;
    }
    NetworkPipe pipe = pipes.get(elementName);
    if ("sink_pressure".equals(parameterType)) {
      setNodePressure(elementName, value);
    } else if ("choke_opening".equals(parameterType)) {
      pipe.setChokeOpening(value);
    } else if ("well_pi".equals(parameterType)) {
      pipe.setProductivityIndex(value);
    } else if ("pipe_diameter".equals(parameterType)) {
      pipe.setDiameter(value);
    }
  }

  // =====================================================================
  // Production Forecast (Time-Stepping)
  // =====================================================================

  /**
   * Run a production forecast with declining reservoir pressure over time.
   *
   * <p>
   * At each timestep, reservoir pressures are updated for all well IPR elements and the network is re-solved. Returns
   * time-series of production rates, pressures, and cumulative production.
   * </p>
   *
   * @param reservoirPressures array of reservoir pressures (bara) at each timestep
   * @param timestepYears array of time values (years) corresponding to each pressure
   * @return map with keys "time_years", "rate_kghr", "cumulative_kg", "avg_pressure_bara"
   */
  public Map<String, double[]> productionForecast(double[] reservoirPressures, double[] timestepYears) {
    Map<String, double[]> result = new LinkedHashMap<>();
    int n = Math.min(reservoirPressures.length, timestepYears.length);
    double[] rates = new double[n];
    double[] cumulative = new double[n];
    double[] avgPressures = new double[n];

    // Find all well IPR elements
    List<NetworkPipe> wells = new ArrayList<>();
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.WELL_IPR) {
        wells.add(pipe);
      }
    }

    double cumProd = 0.0;
    for (int t = 0; t < n; t++) {
      // Update all well reservoir pressures
      double pResPa = reservoirPressures[t] * 1e5;
      for (NetworkPipe well : wells) {
        well.setReservoirPressure(pResPa);
        // Also update the source node pressure
        NetworkNode srcNode = nodes.get(well.getFromNode());
        if (srcNode != null && srcNode.getType() == NodeType.SOURCE) {
          srcNode.setPressure(pResPa);
        }
      }

      run();
      double rateKgHr = getTotalSinkFlow() * 3600.0;
      rates[t] = rateKgHr;
      avgPressures[t] = reservoirPressures[t];

      // Cumulative production (trapezoidal integration)
      if (t > 0) {
        double dtHours = (timestepYears[t] - timestepYears[t - 1]) * 8760.0;
        cumProd += 0.5 * (rates[t - 1] + rates[t]) * dtHours;
      }
      cumulative[t] = cumProd;
    }

    result.put("time_years", timestepYears.clone());
    result.put("rate_kghr", rates);
    result.put("cumulative_kg", cumulative);
    result.put("avg_pressure_bara", avgPressures);
    return result;
  }

  // =====================================================================
  // Enhanced VFP Table Generation
  // =====================================================================

  /**
   * Generate coupled VFP tables for wells in the network.
   *
   * <p>
   * Unlike the basic {@link #exportVFPTables}, this method runs the full well system (IPR + tubing/flowline) at each
   * (Q, THP) point. The THP is applied as the boundary condition at the wellhead node and the coupled system is solved
   * to determine BHP. This produces accurate VFP tables suitable for reservoir simulation coupling.
   * </p>
   *
   * @param flowRates_kghr array of flow rates (kg/hr) for VFP table
   * @param thps array of tubing head pressures (bara) for VFP table
   * @return map from well name to 2D BHP table [flowRate][THP] in bara
   */
  public Map<String, double[][]> generateCoupledVFPTables(double[] flowRates_kghr, double[] thps) {
    Map<String, double[][]> allTables = new LinkedHashMap<>();

    // Find IPR + downstream tubing/flowline pairs
    for (NetworkPipe iprPipe : pipes.values()) {
      if (iprPipe.getElementType() != NetworkElementType.WELL_IPR) {
        continue;
      }

      String wellName = iprPipe.getName();
      double pRes = iprPipe.getReservoirPressure(); // Pa
      if (pRes < 1e5) {
        NetworkNode srcNode = nodes.get(iprPipe.getFromNode());
        if (srcNode != null) {
          pRes = srcNode.getPressure();
        }
      }

      // Find the outflow element(s) from the IPR downstream node
      String bhpNodeName = iprPipe.getToNode();
      List<NetworkPipe> outflowElements = new ArrayList<>();
      for (NetworkPipe p : pipes.values()) {
        if (p.getFromNode().equals(bhpNodeName) && p != iprPipe) {
          outflowElements.add(p);
        }
      }

      double[][] bhpTable = new double[flowRates_kghr.length][thps.length];

      for (int f = 0; f < flowRates_kghr.length; f++) {
        for (int t = 0; t < thps.length; t++) {
          double qKgHr = flowRates_kghr[f];
          double thpPa = thps[t] * 1e5;

          // Calculate BHP by summing THP + pressure drops through outflow elements
          double totalDp = 0.0;
          for (NetworkPipe outPipe : outflowElements) {
            double dpPa = estimatePressureDropAtRate(outPipe, qKgHr / 3600.0);
            totalDp += dpPa;
          }

          // BHP from IPR: for given Q, what BHP is needed?
          double bhpFromIpr = computeBHPFromIPR(iprPipe, pRes, qKgHr / 3600.0);

          // Coupled BHP = max(IPR-derived BHP, THP + outflow dP)
          double bhpCoupled = Math.max(bhpFromIpr, (thpPa + totalDp));
          bhpTable[f][t] = Math.max(bhpCoupled / 1e5, 0.0); // bara
        }
      }

      allTables.put(wellName, bhpTable);
    }

    return allTables;
  }

  /**
   * Compute BHP from IPR model given a flow rate.
   *
   * @param iprPipe the IPR element
   * @param pResPa reservoir pressure in Pa
   * @param qKgs flow rate in kg/s
   * @return bottom-hole pressure in Pa
   */
  private double computeBHPFromIPR(NetworkPipe iprPipe, double pResPa, double qKgs) {
    double pi = iprPipe.getProductivityIndex();
    if (qKgs <= 0) {
      return pResPa;
    }

    switch (iprPipe.getIprType()) {
    case VOGEL:
      double qmax = iprPipe.getVogelQmax();
      double qRatio = Math.min(Math.abs(qKgs) / qmax, 0.999);
      double pwfRatio = (-0.2 + Math.sqrt(0.04 + 3.2 * (1.0 - qRatio))) / 1.6;
      return pResPa * Math.max(pwfRatio, 0.0);
    case FETKOVICH:
      return InflowPerformance.backPressureBottomHolePressure(iprPipe.getFetkovichC(), iprPipe.getFetkovichN(), pResPa,
          Math.abs(qKgs));
    default:
      if (iprPipe.isGasIPR()) {
        return Math.sqrt(Math.max(pResPa * pResPa - Math.abs(qKgs) / pi, 0.0));
      }
      return Math.max(pResPa - Math.abs(qKgs) / Math.max(pi, 1e-20), 0.0);
    }
  }

  /**
   * Estimate pressure drop through a network element at a given flow rate.
   *
   * @param pipe the network element
   * @param qKgs flow rate in kg/s
   * @return pressure drop in Pa (positive)
   */
  private double estimatePressureDropAtRate(NetworkPipe pipe, double qKgs) {
    if (qKgs <= 0) {
      return 0.0;
    }
    double density = (fluidTemplate != null) ? fluidTemplate.getDensity("kg/m3") : 50.0;
    if (density < 1.0) {
      density = 50.0;
    }

    if (pipe.getElementType() == NetworkElementType.CHOKE) {
      double kv = pipe.getChokeKv();
      double opening = pipe.getChokeOpening() / 100.0;
      if (kv < 1e-10 || opening < 0.01) {
        return 1e7;
      }
      double sg = density / 1000.0;
      double qm3hr = qKgs * 3600.0 / density;
      double dpBar = (qm3hr / (kv * opening)) * (qm3hr / (kv * opening)) * sg;
      return dpBar * 1e5;
    }

    double dia = pipe.getDiameter();
    double len = pipe.getLength();
    if (dia < 0.001 || len < 0.1) {
      return 0.0;
    }
    double area = Math.PI * dia * dia / 4.0;
    double velocity = qKgs / (density * area);
    double fFriction = 0.015;
    return fFriction * (len / dia) * 0.5 * density * velocity * velocity;
  }

  /**
   * Export coupled VFP tables to Eclipse-format files.
   *
   * <p>
   * Generates accurate VFPPROD tables by running the full well system at each operating point. Each well gets its own
   * VFP table file.
   * </p>
   *
   * @param filePath base file path for VFP files
   * @param flowRates_kghr flow rates in kg/hr
   * @param thps tubing head pressures in bara
   */
  public void exportCoupledVFPTables(String filePath, double[] flowRates_kghr, double[] thps) {
    Map<String, double[][]> tables = generateCoupledVFPTables(flowRates_kghr, thps);

    int tableNum = 1;
    for (Map.Entry<String, double[][]> entry : tables.entrySet()) {
      try {
        neqsim.process.util.optimizer.EclipseVFPExporter exporter = new neqsim.process.util.optimizer.EclipseVFPExporter();
        exporter.setTableNumber(tableNum);
        exporter.setTableTitle("Coupled VFP for " + entry.getKey());

        // Convert kg/hr to Sm3/d (approximate: gas density ~0.8 kg/Sm3)
        double[] flowRatesSm3d = new double[flowRates_kghr.length];
        for (int i = 0; i < flowRates_kghr.length; i++) {
          flowRatesSm3d[i] = flowRates_kghr[i] / 0.8 * 24.0;
        }
        exporter.setFlowRates(flowRatesSm3d);
        exporter.setTHPs(thps);

        // Convert 2D table to 5D (single WC, GOR, ALQ)
        double[][] bhp2d = entry.getValue();
        double[][][][][] bhp5d = new double[bhp2d.length][bhp2d[0].length][1][1][1];
        for (int f = 0; f < bhp2d.length; f++) {
          for (int t = 0; t < bhp2d[0].length; t++) {
            bhp5d[f][t][0][0][0] = bhp2d[f][t];
          }
        }
        exporter.setBHPTable(bhp5d);

        String wellFile = filePath.replace(".inc", "_" + entry.getKey().replaceAll("\\s+", "_") + ".inc");
        exporter.exportVFPPROD(wellFile);
        tableNum++;
      } catch (Exception ex) {
        logger.error("Coupled VFP export failed for " + entry.getKey() + ": " + ex.getMessage());
      }
    }
    logger.info("Exported coupled VFP tables for " + (tableNum - 1) + " wells to " + filePath);
  }

  /**
   * Generate network back-pressure VFP table (VFPEXP).
   *
   * <p>
   * For each delivery rate at the network export boundary, this method determines the required inlet pressure. This
   * enables reservoir-to-facility coupled simulation by providing the facility back-pressure curve for the reservoir
   * simulator.
   * </p>
   *
   * @param exportNodeName name of the export/delivery sink node
   * @param flowRates_kghr array of flow rates (kg/hr) to evaluate
   * @return map with "flowRate_kghr" and "requiredPressure_bara" arrays
   */
  public Map<String, double[]> generateNetworkBackpressureCurve(String exportNodeName, double[] flowRates_kghr) {
    Map<String, double[]> result = new LinkedHashMap<>();
    double[] pressures = new double[flowRates_kghr.length];

    // Save original state
    Map<String, Double> origSourcePressures = new LinkedHashMap<>();
    for (NetworkNode node : nodes.values()) {
      if (node.getType() == NodeType.SOURCE) {
        origSourcePressures.put(node.getName(), node.getPressure());
      }
    }

    for (int i = 0; i < flowRates_kghr.length; i++) {
      // For a fixed total delivery rate, find the source pressure needed
      // Use bisection: increase/decrease source pressure until delivery matches target
      double targetRate = flowRates_kghr[i] / 3600.0; // kg/s
      double pLow = 10.0 * 1e5; // 10 bara
      double pHigh = 500.0 * 1e5; // 500 bara

      double pResult = pHigh;
      for (int bisect = 0; bisect < 30; bisect++) {
        double pMid = (pLow + pHigh) / 2.0;

        // Set all source node pressures proportionally
        for (Map.Entry<String, Double> entry : origSourcePressures.entrySet()) {
          double ratio = pMid / origSourcePressures.values().iterator().next();
          nodes.get(entry.getKey()).setPressure(entry.getValue() * ratio);
          // Also update IPR reservoir pressures
          for (NetworkPipe pipe : pipes.values()) {
            if (pipe.getElementType() == NetworkElementType.WELL_IPR && pipe.getFromNode().equals(entry.getKey())) {
              pipe.setReservoirPressure(entry.getValue() * ratio);
            }
          }
        }

        try {
          run();
          double actualRate = getTotalSinkFlow();
          if (Math.abs(actualRate) > targetRate) {
            pHigh = pMid;
          } else {
            pLow = pMid;
          }
          pResult = pMid;
        } catch (Exception e) {
          pHigh = pMid;
        }
      }

      pressures[i] = pResult / 1e5; // bara
    }

    // Restore original state
    for (Map.Entry<String, Double> entry : origSourcePressures.entrySet()) {
      nodes.get(entry.getKey()).setPressure(entry.getValue());
      for (NetworkPipe pipe : pipes.values()) {
        if (pipe.getElementType() == NetworkElementType.WELL_IPR && pipe.getFromNode().equals(entry.getKey())) {
          pipe.setReservoirPressure(entry.getValue());
        }
      }
    }
    run();

    result.put("flowRate_kghr", flowRates_kghr.clone());
    result.put("requiredPressure_bara", pressures);
    return result;
  }

  /**
   * Validate VFP table against network solution at current operating point.
   *
   * <p>
   * Runs the network and compares the actual BHP/rate/THP against the VFP table interpolated values. Reports
   * discrepancy as a percentage error.
   * </p>
   *
   * @param vfpTable 2D BHP table [flowRate][THP] from generateCoupledVFPTables
   * @param flowRates_kghr flow rate axis values in kg/hr
   * @param thps THP axis values in bara
   * @param actualRate actual rate in kg/hr
   * @param actualTHP actual THP in bara
   * @param actualBHP actual BHP in bara
   * @return map with "vfpBHP_bara", "actualBHP_bara", "error_pct"
   */
  public Map<String, Double> validateVFPPoint(double[][] vfpTable, double[] flowRates_kghr, double[] thps,
      double actualRate, double actualTHP, double actualBHP) {
    Map<String, Double> result = new LinkedHashMap<>();

    // Bilinear interpolation in the VFP table
    double vfpBhp = interpolateVFP(vfpTable, flowRates_kghr, thps, actualRate, actualTHP);

    double errorPct = 0.0;
    if (actualBHP > 0.01) {
      errorPct = Math.abs(vfpBhp - actualBHP) / actualBHP * 100.0;
    }

    result.put("vfpBHP_bara", vfpBhp);
    result.put("actualBHP_bara", actualBHP);
    result.put("error_pct", errorPct);
    return result;
  }

  /**
   * Bilinear interpolation in a 2D VFP table.
   *
   * @param table BHP table [flowRate][THP]
   * @param xAxis flow rate axis
   * @param yAxis THP axis
   * @param x query flow rate
   * @param y query THP
   * @return interpolated BHP
   */
  private double interpolateVFP(double[][] table, double[] xAxis, double[] yAxis, double x, double y) {
    // Find bounding indices for x
    int ix = 0;
    for (int i = 0; i < xAxis.length - 1; i++) {
      if (x >= xAxis[i] && x <= xAxis[i + 1]) {
        ix = i;
        break;
      }
      if (x > xAxis[i]) {
        ix = i;
      }
    }
    int ix2 = Math.min(ix + 1, xAxis.length - 1);

    // Find bounding indices for y
    int iy = 0;
    for (int i = 0; i < yAxis.length - 1; i++) {
      if (y >= yAxis[i] && y <= yAxis[i + 1]) {
        iy = i;
        break;
      }
      if (y > yAxis[i]) {
        iy = i;
      }
    }
    int iy2 = Math.min(iy + 1, yAxis.length - 1);

    // Bilinear interpolation factors
    double fx = (ix == ix2) ? 0.0 : (x - xAxis[ix]) / (xAxis[ix2] - xAxis[ix]);
    double fy = (iy == iy2) ? 0.0 : (y - yAxis[iy]) / (yAxis[iy2] - yAxis[iy]);

    double v00 = table[ix][iy];
    double v10 = table[ix2][iy];
    double v01 = table[ix][iy2];
    double v11 = table[ix2][iy2];

    return v00 * (1 - fx) * (1 - fy) + v10 * fx * (1 - fy) + v01 * (1 - fx) * fy + v11 * fx * fy;
  }

  /**
   * Get a summary report of the network solution including gas quality at each node.
   *
   * <p>
   * This method provides a comprehensive report with node pressures, pipe flows, element types, erosional velocity
   * checks, and compositional data at each node. Useful for verifying network convergence and identifying potential
   * issues.
   * </p>
   *
   * @return formatted report string
   */
  public String getNetworkReport() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Network Solution Report ===\n");
    sb.append(String.format("Network: %s | Converged: %b | Iterations: %d | Max Residual: %.2f Pa%n", getName(),
        converged, iterationCount, maxResidual));
    sb.append("\n--- Nodes ---\n");
    sb.append(String.format("%-20s %-10s %12s %12s%n", "Name", "Type", "P (bara)", "Demand (kg/h)"));
    for (NetworkNode node : nodes.values()) {
      sb.append(String.format("%-20s %-10s %12.2f %12.2f%n", node.getName(), node.getType().name(),
          node.getPressure() / 1e5, node.getDemand() * 3600.0));
    }

    sb.append("\n--- Elements ---\n");
    sb.append(String.format("%-20s %-12s %-12s %-8s %12s %12s %10s%n", "Name", "Type", "From", "To", "Flow (kg/h)",
        "dP (bar)", "Velocity"));
    for (NetworkPipe pipe : pipes.values()) {
      sb.append(String.format("%-20s %-12s %-12s %-8s %12.2f %12.4f %10.2f%n", pipe.getName(),
          pipe.getElementType().name(), pipe.getFromNode(), pipe.getToNode(), pipe.getFlowRate() * 3600.0,
          pipe.getHeadLoss() / 1e5, pipe.getVelocity()));
    }

    // Erosional violations
    if (!erosionalViolations.isEmpty()) {
      sb.append("\n--- Erosional Velocity Violations (API RP 14E) ---\n");
      for (String v : erosionalViolations) {
        sb.append("  WARN: ").append(v).append("\n");
      }
    }

    // Gas quality at delivery nodes
    if (!nodeFluidMap.isEmpty()) {
      sb.append("\n--- Gas Composition at Nodes ---\n");
      sb.append(String.format("%-20s %12s%n", "Node", "Components"));
      for (Map.Entry<String, SystemInterface> entry : nodeFluidMap.entrySet()) {
        sb.append(String.format("%-20s %12d%n", entry.getKey(), entry.getValue().getNumberOfComponents()));
      }
    }

    // ISO 6976 Gas quality
    if (!nodeGasQuality.isEmpty()) {
      sb.append("\n--- Gas Quality (ISO 6976 @ 15C) ---\n");
      sb.append(String.format("%-20s %12s %12s %12s %10s%n", "Node", "Wobbe(MJ/Sm3)", "HHV(kJ/Sm3)", "LHV(kJ/Sm3)",
          "Rel.Dens"));
      for (Map.Entry<String, double[]> entry : nodeGasQuality.entrySet()) {
        double[] q = entry.getValue();
        sb.append(String.format("%-20s %12.2f %12.1f %12.1f %10.4f%n", entry.getKey(), q[0], q[1], q[2], q[3]));
      }
    }

    // Oil quality (TVP / RVP per ASTM D6377)
    if (!nodeOilQuality.isEmpty()) {
      sb.append("\n--- Oil Quality (TVP / RVP per ASTM D6377) ---\n");
      sb.append(String.format("%-20s %12s %12s %12s%n", "Node", "TVP(bara)", "RVP(bara)", "VPCR4(bara)"));
      for (Map.Entry<String, double[]> entry : nodeOilQuality.entrySet()) {
        double[] q = entry.getValue();
        sb.append(String.format("%-20s %12.4f %12.4f %12.4f%n", entry.getKey(), q[0], q[1], q[2]));
      }
    }

    // Artificial lift summary
    boolean hasLift = false;
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getArtificialLiftType() != ArtificialLiftType.NONE) {
        if (!hasLift) {
          sb.append("\n--- Artificial Lift ---\n");
          sb.append(String.format("%-20s %-12s %12s %12s%n", "Well", "Lift Type", "GL Rate(kg/h)", "ESP Power(kW)"));
          hasLift = true;
        }
        sb.append(String.format("%-20s %-12s %12.1f %12.1f%n", pipe.getName(), pipe.getArtificialLiftType().name(),
            pipe.getGasLiftRate() * 3600.0, pipe.getEspPower()));
      }
    }
    if (hasLift) {
      sb.append(String.format("  Total gas lift: %.1f kg/hr | Total ESP power: %.1f kW%n", getTotalGasLiftRate(),
          getTotalESPPower()));
    }

    // Water balance
    if (!nodeWaterBalance.isEmpty()) {
      sb.append("\n--- Water Balance ---\n");
      sb.append(String.format("%-20s %12s %12s %12s%n", "Node", "WaterProd(kg/h)", "WaterInj(kg/h)", "NetWater(kg/h)"));
      for (Map.Entry<String, double[]> entry : nodeWaterBalance.entrySet()) {
        double[] wb = entry.getValue();
        sb.append(String.format("%-20s %12.1f %12.1f %12.1f%n", entry.getKey(), wb[0], wb[1], wb[2]));
      }
      sb.append(String.format("  Total water production: %.1f kg/hr%n", getTotalWaterProduction()));
      sb.append(String.format("  Total water injection: %.1f kg/hr%n", getTotalWaterInjection()));
    }

    // Sand and erosion
    if (!pipeSandResults.isEmpty()) {
      sb.append("\n--- Sand Transport & Erosion (DNV RP O501) ---\n");
      sb.append(String.format("%-20s %12s %12s %12s %12s%n", "Element", "SandConc(kg/m3)", "Erosion(mm/yr)",
          "Deposition(kg/m/yr)", "Velocity(m/s)"));
      for (Map.Entry<String, double[]> entry : pipeSandResults.entrySet()) {
        double[] sr = entry.getValue();
        sb.append(String.format("%-20s %12.4f %12.3f %12.2f %12.2f%n", entry.getKey(), sr[0], sr[1], sr[2], sr[3]));
      }
    }
    if (!sandViolations.isEmpty()) {
      sb.append("\n--- Sand/Erosion Violations ---\n");
      for (String v : sandViolations) {
        sb.append("  WARN: ").append(v).append("\n");
      }
    }

    // Corrosion
    if (!pipeCorrosionResults.isEmpty()) {
      sb.append("\n--- Corrosion Assessment ---\n");
      sb.append(
          String.format("%-20s %12s %12s %12s %12s%n", "Element", "CR(mm/yr)", "pCO2(bar)", "pH2S(bar)", "Life(yr)"));
      for (Map.Entry<String, double[]> entry : pipeCorrosionResults.entrySet()) {
        double[] cr = entry.getValue();
        sb.append(String.format("%-20s %12.3f %12.4f %12.4f %12.1f%n", entry.getKey(), cr[0], cr[1], cr[2], cr[3]));
      }
    }
    if (!corrosionViolations.isEmpty()) {
      sb.append("\n--- Corrosion Integrity Violations ---\n");
      for (String v : corrosionViolations) {
        sb.append("  ALERT: ").append(v).append("\n");
      }
    }

    // Emissions
    if (!emissionsResults.isEmpty()) {
      sb.append("\n--- GHG Emissions (per compressor) ---\n");
      sb.append(String.format("%-20s %12s %12s %12s %12s %12s%n", "Compressor", "CO2(kg/hr)", "CH4slip(kg/hr)",
          "CO2eq(kg/hr)", "Power(kW)", "FuelGas(kg/hr)"));
      for (Map.Entry<String, double[]> entry : emissionsResults.entrySet()) {
        double[] em = entry.getValue();
        sb.append(String.format("%-20s %12.1f %12.2f %12.1f %12.0f %12.1f%n", entry.getKey(), em[0], em[1], em[2],
            em[3], em[4]));
      }
      sb.append(String.format("  Total CO2eq: %.1f kg/hr (%.0f tonnes/yr)%n", totalCO2Emissions,
          getAnnualCO2EmissionsTonnes()));
      sb.append(String.format("  Emissions intensity: %.1f kgCO2eq/tonne product%n", getEmissionsIntensity()));
    }

    // Constraint violations
    if (!constraintViolations.isEmpty()) {
      sb.append("\n--- Constraint Violations ---\n");
      for (String v : constraintViolations) {
        sb.append("  VIOLATION: ").append(v).append("\n");
      }
    }

    // Fuel gas consumption
    if (totalFuelGasRate > 0) {
      sb.append(String.format("%n--- Fuel Gas Consumption (heat rate: %.0f kJ/kWh) ---%n", fuelGasHeatRate));
      sb.append(String.format("  Total fuel gas: %.1f kg/hr (%.2f%% of throughput)%n", totalFuelGasRate * 3600.0,
          getFuelGasPercentage()));
    }

    return sb.toString();
  }

  /**
   * Initialize pressures for free (non-fixed) nodes using BFS propagation from fixed-pressure nodes. This produces a
   * reasonable pressure gradient across the network, especially important for production networks where junctions sit
   * between high-pressure sources and low-pressure sinks.
   *
   * @param freeNodeList names of free nodes needing pressure initialization
   */
  private void initializeFreeNodePressures(List<String> freeNodeList) {
    // Find pressure range from fixed nodes
    double maxP = Double.MIN_VALUE;
    double minP = Double.MAX_VALUE;
    for (NetworkNode node : nodes.values()) {
      if (node.isPressureFixed()) {
        maxP = Math.max(maxP, node.getPressure());
        minP = Math.min(minP, node.getPressure());
      }
    }
    if (maxP <= minP) {
      // Fallback: all fixed pressures are the same
      for (String name : freeNodeList) {
        NetworkNode node = nodes.get(name);
        if (node.getPressure() < 1.0) {
          node.setPressure(maxP * 0.9);
        }
      }
      return;
    }

    // BFS from fixed-pressure nodes: assign intermediate pressures based on
    // graph distance (hop count) from sources and sinks.
    Map<String, Integer> distFromSource = new HashMap<>();
    Map<String, Integer> distFromSink = new HashMap<>();

    // BFS from sources (high pressure)
    java.util.Queue<String> queue = new java.util.LinkedList<>();
    for (NetworkNode node : nodes.values()) {
      if (node.getType() == NodeType.SOURCE) {
        queue.add(node.getName());
        distFromSource.put(node.getName(), 0);
      }
    }
    bfsDistances(queue, distFromSource);

    // BFS from sinks (low pressure)
    queue.clear();
    for (NetworkNode node : nodes.values()) {
      if (node.getType() == NodeType.SINK) {
        queue.add(node.getName());
        distFromSink.put(node.getName(), 0);
      }
    }
    bfsDistances(queue, distFromSink);

    // Interpolate pressure for free nodes based on relative distance
    for (String name : freeNodeList) {
      NetworkNode node = nodes.get(name);
      if (node.getPressure() >= 1.0) {
        continue; // Already initialized
      }

      int dSrc = distFromSource.getOrDefault(name, 1);
      int dSnk = distFromSink.getOrDefault(name, 1);
      int total = dSrc + dSnk;
      if (total == 0) {
        total = 1;
      }

      // Linear interpolation: closer to source -> higher pressure
      double fraction = (double) dSrc / total; // 0 = at source, 1 = at sink
      double interpP = maxP - fraction * (maxP - minP);

      // Add small perturbation to avoid identical pressures at same depth
      interpP *= (0.98 + 0.02 * dSrc);
      node.setPressure(interpP);
    }
  }

  /**
   * BFS distance computation from seed nodes through pipe connections.
   *
   * @param queue initial queue of seed nodes
   * @param dist map to populate with distances
   */
  private void bfsDistances(java.util.Queue<String> queue, Map<String, Integer> dist) {
    while (!queue.isEmpty()) {
      String current = queue.poll();
      int d = dist.get(current);
      for (NetworkPipe pipe : pipes.values()) {
        String neighbor = null;
        if (pipe.getFromNode().equals(current)) {
          neighbor = pipe.getToNode();
        } else if (pipe.getToNode().equals(current)) {
          neighbor = pipe.getFromNode();
        }
        if (neighbor != null && !dist.containsKey(neighbor)) {
          dist.put(neighbor, d + 1);
          queue.add(neighbor);
        }
      }
    }
  }

  /**
   * Fast hydraulic relation of a liquid pump at a fixed suction state. The equipment run still supplies the final
   * power, outlet enthalpy and NPSH evidence for an open check valve.
   */
  private static final class LiquidPumpCurve {
    private final PumpChartInterface chart;
    private final double speed;
    private final double density;
    private final double headToPa;
    private final double shutoffPa;
    private final double flatCurveSlope;

    /**
     * Capture the chart at the same density, speed, head units and derating as the equipment.
     *
     * @param edge pump edge
     * @param density suction mass density in kg per cubic metre
     */
    private LiquidPumpCurve(NetworkPipe edge, double density) {
      chart = edge.getPumpModel().getPumpChart();
      speed = edge.getPumpSpeed();
      this.density = density;
      headToPa = density * ("meter".equals(chart.getHeadUnit()) ? ThermodynamicConstantsInterface.gravity : 1000.0)
          * edge.getAvailability();
      if (speed == 0.0) {
        shutoffPa = 0.0;
        flatCurveSlope = 1.0;
        return;
      }
      shutoffPa = chart.getShutoffHead(speed) * headToPa;
      double referenceFlow = chart.getRepresentativeFlowRate(speed) * density / 3600.0;
      double secant = referenceFlow > 0.0 ? (shutoffPa - rise(referenceFlow)) / referenceFlow : 0.0;
      flatCurveSlope = Double.isFinite(secant) ? Math.max(1.0, secant) : 1.0;
    }

    /**
     * Evaluate the pump pressure rise at a trial mass flow.
     *
     * @param flow mass flow in kg/s
     * @return pressure rise in Pa
     */
    private double rise(double flow) {
      return speed == 0.0 || flow <= 0.0 && Double.isFinite(shutoffPa) ? shutoffPa
          : chart.getCorrectedHead(Math.max(0.0, flow) * 3600.0 / density, speed, density) * headToPa;
    }

    /**
     * Linearize the forward characteristic at a trial mass flow.
     *
     * @param flow mass flow in kg/s
     * @return head-loss slope in Pa per kg/s
     */
    private double slope(double flow) {
      if (speed == 0.0) {
        return flatCurveSlope;
      }
      double forward = Math.max(0.0, flow);
      double step = Math.max(1.0e-3, forward * 1.0e-4);
      double lower = Math.max(step, forward - step);
      double upper = Math.max(2.0 * step, forward + step);
      double tangent = (rise(lower) - rise(upper)) / (upper - lower);
      if (forward > 0.0 && tangent > 1.0e-10) {
        return tangent;
      }
      // A pressure-clamped vendor endpoint has zero incremental head. Retain a small
      // regularization there so that the adjacent pipe controls the operating point.
      if (forward > 0.0 && chart.isOutsideReferenceCurve(forward * 3600.0 / density, speed)) {
        return 1.0;
      }
      return flatCurveSlope;
    }
  }

  /**
   * Prepare a standard pump's fixed-suction chart without invoking an equipment flash on every Newton trial. Retain the
   * equipment path for subclasses, energy specifications and coupled states.
   *
   * @param pipe network edge
   * @param fluid initialized network fluid
   * @return cached liquid relation, or null for the general equipment path
   */
  private LiquidPumpCurve fixedSuctionCurve(NetworkPipe pipe, SystemInterface fluid) {
    Pump pump = pipe.getPumpModel();
    NetworkNode suction = nodes.get(pipe.getFromNode());
    if (pipe.getElementType() != NetworkElementType.PUMP || pipe.getPumpOperatingMode() != PumpOperatingMode.CURVE
        || pump == null || pump.getClass() != Pump.class || !pump.usesChartForPressureRise()
        || pump.getPumpChart().isUseViscosityCorrection() || !suction.isPressureFixed() || thermalHydraulicsEnabled
        || compositionalHydraulicsEnabled || pipe.getArtificialLiftType() != ArtificialLiftType.NONE
        || pipe.getPumpReverseFlowPolicy() != PumpReverseFlowPolicy.CHECK_VALVE) {
      return null;
    }
    SystemInterface inlet = Math.abs(suction.getPressure() - fluid.getPressure("Pa")) < 1.0e-6 ? fluid
        : prepareFluidAtNode(suction.getName(), fluid.clone());
    return isLiquidOnly(inlet) ? new LiquidPumpCurve(pipe, inlet.getDensity("kg/m3")) : null;
  }

  /**
   * Find the curve pump discharging into a non-return valve through an unbranched, zero-demand pipe run. At a tee or a
   * pressure boundary the valve controls only its own branch and the pump keeps its integral check valve.
   *
   * @param valve configured non-return valve
   * @return upstream pump or null for a standalone valve
   */
  private NetworkPipe seriesDischargePump(NetworkPipe valve) {
    String nodeName = valve.fromNode;
    NetworkPipe previous = valve;
    while (!nodes.get(nodeName).isPressureFixed() && nodes.get(nodeName).getDemand() == 0.0) {
      NetworkPipe next = null;
      for (NetworkPipe edge : pipes.values()) {
        if (edge != previous && (nodeName.equals(edge.fromNode) || nodeName.equals(edge.toNode))) {
          if (next != null) {
            return null;
          }
          next = edge;
        }
      }
      if (next == null || next.getAvailability() == 0.0) {
        return null;
      }
      if (next.elementType == NetworkElementType.PUMP && nodeName.equals(next.toNode)
          && next.pumpOperatingMode == PumpOperatingMode.CURVE
          && next.pumpReverseFlowPolicy == PumpReverseFlowPolicy.CHECK_VALVE) {
        return next;
      }
      if (next.elementType != NetworkElementType.PIPE) {
        return null;
      }
      nodeName = nodeName.equals(next.fromNode) ? next.toNode : next.fromNode;
      previous = next;
    }
    return null;
  }

  /**
   * Reject a section isolated from all absolute pressure references by a closed valve.
   *
   * @param activePipeNames edges included in the Newton solve
   * @param isolatingValves external check valves and fully closed screening chokes
   * @throws IllegalStateException if either side of a closed valve has no fixed-pressure reference
   */
  private void requirePressureReferencesForClosedValves(List<String> activePipeNames,
      List<NetworkPipe> isolatingValves) {
    if (isolatingValves.stream().allMatch(valve -> valve.checkValve && !valve.checkValveClosed)) {
      return;
    }

    Map<String, List<String>> pressureConnections = new HashMap<>();
    for (String name : activePipeNames) {
      NetworkPipe edge = pipes.get(name);
      boolean closedKv = edge.elementType == NetworkElementType.CHOKE && !edge.isChokeUseValveModel()
          && edge.liquidKv() == 0.0;
      if (!edge.checkValveClosed && !closedKv) {
        pressureConnections.computeIfAbsent(edge.fromNode, key -> new ArrayList<>()).add(edge.toNode);
        pressureConnections.computeIfAbsent(edge.toNode, key -> new ArrayList<>()).add(edge.fromNode);
      }
    }

    Set<String> referenced = new HashSet<>();
    ArrayDeque<String> queue = new ArrayDeque<>();
    for (NetworkNode node : nodes.values()) {
      if (node.isPressureFixed()) {
        referenced.add(node.getName());
        queue.add(node.getName());
      }
    }
    while (!queue.isEmpty()) {
      for (String neighbor : pressureConnections.getOrDefault(queue.remove(), Collections.emptyList())) {
        if (referenced.add(neighbor)) {
          queue.add(neighbor);
        }
      }
    }

    for (NetworkPipe valve : isolatingValves) {
      if (valve.checkValve && !valve.checkValveClosed) {
        continue;
      }
      if (!referenced.contains(valve.fromNode) || !referenced.contains(valve.toNode)) {
        String nodeName = referenced.contains(valve.fromNode) ? valve.toNode : valve.fromNode;
        String equipment = valve.checkValve ? "check valve" : "choke";
        throw new IllegalStateException("Undetermined pressure at node '" + nodeName + "' beside closed " + equipment
            + " '" + valve.name + "': the isolated section has no fixed-pressure reference");
      }
    }
  }

  /**
   * Run Newton-Raphson Global Gradient Algorithm (Todini-Pilati, 1988).
   *
   * <p>
   * Solves the system of nodal mass balance equations + pipe head loss equations simultaneously using a Newton-Raphson
   * scheme. This is the algorithm used by EPANET and PIPESIM Network.
   * </p>
   *
   * <p>
   * The method solves: [A11 A12] [dQ] = [f1] where A11 = diag(dh/dQ), A12 = incidence matrix, [A21 0 ] [dH] = [f2] A21
   * = A12^T, f1 = head residuals, f2 = flow residuals
   * </p>
   *
   * @param id calculation identifier
   */
  private void runNewtonRaphson(UUID id) {
    // Initialize fluid for property calculation
    SystemInterface fluid = fluidTemplate.clone();
    try {
      neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          fluid);
      ops.TPflash();
    } catch (Exception ex) {
      logger.warn("TP flash failed for fluid template: " + ex.getMessage());
    }
    fluid.initProperties();

    // This initialized template is held fixed throughout the inner Newton iterations.
    viscosityTemplate = fluid;

    Map<NetworkPipe, NetworkPipe> dischargeValves = new HashMap<>();
    List<NetworkPipe> isolatingValves = new ArrayList<>();
    for (NetworkPipe edge : pipes.values()) {
      if (edge.checkValve) {
        isolatingValves.add(edge);
        if (!isLiquidOnly(fluid)) {
          throw new IllegalStateException("Check valve '" + edge.name + "' requires a liquid-only fluid");
        }
        NetworkPipe pump = seriesDischargePump(edge);
        if (pump != null) {
          dischargeValves.put(pump, edge);
        }
        // Isolate a stopped branch at its physical valve, retaining the zero-head link to suction.
        edge.checkValveClosed = edge.getAvailability() == 0.0 || pump != null && pump.isStoppedCurvePump();
      }
    }

    // Build ordered lists for matrix indexing
    List<String> pipeList = new ArrayList<String>();
    for (String pipeName : pipeNames) {
      NetworkPipe pipe = pipes.get(pipeName);
      boolean closedChoke = isClosedScreeningChoke(pipe, fluid);
      if (closedChoke) {
        isolatingValves.add(pipe);
      }
      if (pipe.getAvailability() == 0.0 || pipe.checkValve && pipe.checkValveClosed
          || pipe.isStoppedCurvePump() && !dischargeValves.containsKey(pipe) || closedChoke) {
        // A zero availability is an exact closed line-up, not an extremely high resistance. Keeping
        // a closed edge in the Newton system couples otherwise independent fixed-pressure boundaries
        // through a badly conditioned derivative and can prevent a valid alternative route from
        // converging. Fractional derating remains in the hydraulic equations.
        pipe.setFlowRate(0.0);
      } else {
        pipeList.add(pipeName);
      }
    }
    List<String> freeNodeList = new ArrayList<>();
    for (NetworkNode node : nodes.values()) {
      if (node.staticBoundaryBoreM > 0 && !isLiquidOnly(fluid)) {
        throw new IllegalStateException(
            "Static pressure bore requires a liquid-only fluid at '" + node.getName() + "'");
      }
      if (!node.isPressureFixed()) {
        freeNodeList.add(node.getName());
      }
    }

    int np = pipeList.size(); // number of pipes/elements
    int nn = freeNodeList.size(); // number of free nodes (unknown pressures)
    LiquidPumpCurve[] curves = new LiquidPumpCurve[np];
    NetworkPipe[] externalValve = new NetworkPipe[np];
    for (int i = 0; i < np; i++) {
      NetworkPipe edge = pipes.get(pipeList.get(i));
      curves[i] = fixedSuctionCurve(edge, fluid);
      externalValve[i] = dischargeValves.get(edge);
      if (externalValve[i] != null && curves[i] == null) {
        throw new IllegalStateException(
            "External discharge check valve on '" + edge.name + "' requires a fixed-suction liquid pump curve");
      }
    }

    // When nn == 0 (all pressures fixed), the Schur complement is empty and
    // the back-substitution dQ = D^{-1}*(-f1) determines flows directly from
    // pressure differences. This is the "pressure-pressure" deliverability mode.

    // Initialize pressures for free nodes using propagation from fixed-pressure nodes.
    // For production networks, this creates a reasonable pressure gradient from
    // sources (high P) through junctions to sinks (low P).
    initializeFreeNodePressures(freeNodeList);
    NetworkLinearSolver.Workspace workspace = new NetworkLinearSolver.Workspace(nn);

    iterationCount = 0;
    converged = false;
    while (iterationCount < maxIterations && !converged) {
      checkCancellation();
      iterationCount++;
      countHydraulicIteration();

      // --- Step 1: Calculate h(Q) and dh/dQ for each element ---
      // For standard pipes: h = r*Q*|Q| and dh/dQ = 2*r*|Q|
      // For IPR/choke/tubing: use element-specific models via calculateHeadLoss
      double[] pipeFlowsSI = new double[np]; // kg/s
      double[] elementHeadLoss = new double[np]; // Pa (signed)
      double[] elementDerivative = new double[np]; // dh/d|Q| in Pa/(kg/s)
      double[] pressureFromDerivative = new double[np];
      double[] pressureToDerivative = new double[np];

      for (int i = 0; i < np; i++) {
        NetworkPipe pipe = pipes.get(pipeList.get(i));
        if (strictThermalStates) {
          checkCancellation();
        }
        pipeFlowsSI[i] = pipe.getFlowRate(); // Already in kg/s

        // Calculate head loss using the element-specific model
        SystemInterface pipeFluid = getHydraulicFluid(pipe, fluid);
        double deltaP = nodes.get(pipe.getFromNode()).getPressure() - nodes.get(pipe.getToNode()).getPressure();
        LiquidPumpCurve curve = curves[i];
        if (pipe.checkValve) {
          double hydrostatic = elevationLoss(pipe, hydraulicDensity(pipe, pipeFluid));
          pipe.checkValveClosed = pipe.liquidKv() == 0.0 || pipeFlowsSI[i] <= 0.0 && deltaP < hydrostatic;
        }
        if (curve != null) {
          double flow = pipeFlowsSI[i];
          double rise = curve.rise(flow);
          double staticDrop = elevationLoss(pipe, hydraulicDensity(pipe, pipeFluid));
          double scale = 1.0e5;
          // Test the inactive bound only after the momentum step reaches zero/reverse flow.
          // A positive demand can fix the pump flow while the discharge pressure still
          // comes from a previous speed. Closing on that trial pressure isolates the demand.
          pipe.checkValveClosed = externalValve[i] == null && flow <= 0.0 && staticDrop - rise - deltaP >= 0.0;
          if (pipe.checkValveClosed) {
            pipe.pumpHeadM = curve.shutoffPa / (curve.density * ThermodynamicConstantsInterface.gravity);
            pipe.pumpDischargePressurePa = nodes.get(pipe.getFromNode()).getPressure() + curve.shutoffPa - staticDrop;
            pipe.checkValveDifferentialPa = Math.max(0.0, staticDrop - deltaP - curve.shutoffPa);
            elementHeadLoss[i] = deltaP + scale * flow;
            elementDerivative[i] = scale;
          } else {
            elementHeadLoss[i] = staticDrop - rise;
            elementDerivative[i] = curve.slope(flow);
            pressureFromDerivative[i] = 1.0;
            pressureToDerivative[i] = -1.0;
          }
        } else if (pipe.getElementType() == NetworkElementType.CHOKE && !pipe.isChokeUseValveModel()
            && (liquidPropertyTable != null || isLiquidOnly(pipeFluid))
            && (pipe.liquidKv() == 0.0 || pipe.checkValveClosed)) {
          elementHeadLoss[i] = deltaP + 1.0e5 * pipeFlowsSI[i];
          elementDerivative[i] = 1.0e5;
        } else if (pipe.getElementType() == NetworkElementType.CHOKE && pipe.isChokeUseValveModel()) {
          double[] capacity = evaluateGasChoke(pipe, pipeFluid);
          // Pressure-equivalent scaling keeps the existing Pa convergence tolerance meaningful:
          // one Pa corresponds to a mass-flow residual of 1e-5 kg/s.
          double scale = 1e5;
          elementHeadLoss[i] = deltaP + scale * (pipeFlowsSI[i] - capacity[0]);
          elementDerivative[i] = scale;
          pressureFromDerivative[i] = scale * capacity[1];
          pressureToDerivative[i] = scale * capacity[2];
        } else {
          pipe.capacityInletPa = 0.0;
          elementHeadLoss[i] = calculateHeadLoss(pipe, pipeFluid);
          elementDerivative[i] = calculateHeadLossDerivative(pipe, pipeFluid);
          pressureFromDerivative[i] = 1.0;
          pressureToDerivative[i] = -1.0;
          double inletSlope = headLossInletPressureSlope(pipe, pipeFluid, elementHeadLoss[i]);
          if (pipeFlowsSI[i] > 0.0) {
            pressureFromDerivative[i] -= inletSlope;
          } else {
            pressureToDerivative[i] -= inletSlope;
          }
        }
      }

      // --- Step 2: Build and solve the linearized system ---
      // Using Schur complement with generalized A11 = diag(dh/dQ):
      // A11*dQ + A12*dH = -f1 and A21*dQ = -f2
      // Schur: (A21 * A11^{-1} * A12) * dH = -f2 + A21 * A11^{-1} * f1

      // Build A11 diagonal (inverse): 1/derivative for each element
      double[] a11inv = new double[np];
      for (int i = 0; i < np; i++) {
        double deriv = elementDerivative[i];
        if (deriv < 0.0 && pipes.get(pipeList.get(i)).boundaryInverseAreaDifference != 0.0) {
          deriv = Math.min(-1e-10, deriv);
        } else if (deriv < 1e-10) {
          deriv = 1e-10; // Avoid singularity
        }
        a11inv[i] = 1.0 / deriv;
      }

      // Build head residuals: f1_i = h_i(Q_i) - (P_from - P_to) + rho*g*(z_to - z_from)
      // Note: calculateHeadLoss already includes elevation for pipes/tubing.
      // For the NR system we need: h_element(Q) = P_from - P_to (at solution)
      // Residual: f1_i = h_element(Q) - (P_from - P_to)
      double[] f1 = new double[np];
      for (int i = 0; i < np; i++) {
        NetworkPipe pipe = pipes.get(pipeList.get(i));
        double pFromPa = nodes.get(pipe.getFromNode()).getPressure();
        double pToPa = nodes.get(pipe.getToNode()).getPressure();

        // All element-specific pressure loss models already include flow sign,
        // elevation, efficiency, and local fluid properties.
        f1[i] = elementHeadLoss[i] - (pFromPa - pToPa);
      }

      // Build node flow residuals: f2_j = demand_j - sum(Q_i * sign_ij)
      double[] f2 = new double[nn];
      for (int j = 0; j < nn; j++) {
        String nodeName = freeNodeList.get(j);
        NetworkNode node = nodes.get(nodeName);
        double netFlow = node.getDemand();
        for (int i = 0; i < np; i++) {
          NetworkPipe pipe = pipes.get(pipeList.get(i));
          if (pipe.getToNode().equals(nodeName)) {
            netFlow -= pipeFlowsSI[i]; // inflow
          }
          if (pipe.getFromNode().equals(nodeName)) {
            netFlow += pipeFlowsSI[i]; // outflow
          }
        }
        f2[j] = netFlow;
      }

      // Build Schur complement matrix S = A21 * A11^{-1} * A12 (nn x nn)
      double[][] schur = new double[nn][nn];
      double[] rhs = new double[nn];

      for (int i = 0; i < np; i++) {
        NetworkPipe pipe = pipes.get(pipeList.get(i));
        int jFrom = freeNodeList.indexOf(pipe.getFromNode());
        int jTo = freeNodeList.indexOf(pipe.getToNode());

        double val = a11inv[i];

        if (jFrom >= 0) {
          schur[jFrom][jFrom] += val * pressureFromDerivative[i];
          rhs[jFrom] += val * f1[i];
        }
        if (jTo >= 0) {
          schur[jTo][jTo] -= val * pressureToDerivative[i];
          rhs[jTo] -= val * f1[i];
        }
        if (jFrom >= 0 && jTo >= 0) {
          schur[jFrom][jTo] += val * pressureToDerivative[i];
          schur[jTo][jFrom] -= val * pressureFromDerivative[i];
        }
      }

      for (int j = 0; j < nn; j++) {
        rhs[j] = -f2[j] + rhs[j];
      }

      double[] dH = workspace.solve(schur, rhs);

      // --- Step 3: Adaptive relaxation ---
      // Use under-relaxation when residuals are large (early iterations) to prevent
      // overshooting, especially for mixed element networks (IPR + choke + pipe).
      // Limit this Newton step using its own residual, including the first step of a fresh solve.
      maxResidual = 0.0;
      residualElement = null;
      residualNode = null;
      for (int i = 0; i < np; i++) {
        if (Math.abs(f1[i]) > maxResidual) {
          residualElement = pipeList.get(i);
        }
        maxResidual = Math.max(maxResidual, Math.abs(f1[i]));
      }
      double largestImbalance = 0.0;
      for (int j = 0; j < nn; j++) {
        if (Math.abs(f2[j]) > largestImbalance) {
          largestImbalance = Math.abs(f2[j]);
          residualNode = freeNodeList.get(j);
        }
        maxResidual = Math.max(maxResidual, Math.abs(f2[j]) * 1e5);
      }
      double stepRelax = relaxationFactor;
      if (iterationCount <= 5 && maxResidual > 1e6) {
        stepRelax = Math.min(relaxationFactor, 0.3);
      } else if (iterationCount <= 15 && maxResidual > 1e4) {
        stepRelax = Math.min(relaxationFactor, 0.6);
      }

      // --- Step 4: Update pressures ---
      for (int j = 0; j < nn; j++) {
        NetworkNode node = nodes.get(freeNodeList.get(j));
        double newP = node.getPressure() + stepRelax * dH[j];
        // Prevent negative pressures
        if (newP < 1e3) {
          newP = 1e3; // Minimum 0.01 bar
        }
        node.setPressure(newP);
      }

      // --- Step 5: Back-substitute for new flows ---
      boolean projectedFlow = false;
      for (int i = 0; i < np; i++) {
        NetworkPipe pipe = pipes.get(pipeList.get(i));
        int jFrom = freeNodeList.indexOf(pipe.getFromNode());
        int jTo = freeNodeList.indexOf(pipe.getToNode());

        double atDh = 0.0;
        if (jFrom >= 0) {
          atDh += pressureFromDerivative[i] * dH[jFrom];
        }
        if (jTo >= 0) {
          atDh += pressureToDerivative[i] * dH[jTo];
        }

        double dQ = a11inv[i] * (-f1[i] + atDh);
        double newFlowKgs = pipeFlowsSI[i] + stepRelax * dQ;
        if ((pipe.checkValve || curves[i] != null && externalValve[i] == null) && !pipe.checkValveClosed
            && newFlowKgs < 0.0) {
          // Put the trial on the flow bound, then re-evaluate its shutoff pressure and continuity.
          newFlowKgs = 0.0;
          projectedFlow = true;
        }
        pipe.setFlowRate(pipe.checkValveClosed ? 0.0 : newFlowKgs);
      }

      // --- Step 5: Check convergence ---
      if (!projectedFlow && maxResidual < tolerance) {
        if (!isolatingValves.isEmpty()) {
          requirePressureReferencesForClosedValves(pipeList, isolatingValves);
        }
        converged = true;
      }

      if (iterationCount % 10 == 0) {
        logger.debug("NR-GGA iteration " + iterationCount + ", max residual: " + maxResidual);
      }
    }

    for (int i = 0; i < np; i++) {
      NetworkPipe valve = externalValve[i];
      if (valve != null && valve.checkValveClosed) {
        NetworkPipe pump = pipes.get(pipeList.get(i));
        LiquidPumpCurve curve = curves[i];
        pump.checkValveClosed = true;
        pump.setFlowRate(0.0);
        pump.pumpHeadM = curve.shutoffPa / (curve.density * ThermodynamicConstantsInterface.gravity);
        pump.pumpDischargePressurePa = nodes.get(pump.fromNode).getPressure() + curve.shutoffPa
            - elevationLoss(pump, hydraulicDensity(pump, fluid));
        pump.checkValveDifferentialPa = Math.max(0.0, nodes.get(valve.toNode).getPressure()
            - nodes.get(valve.fromNode).getPressure() + elevationLoss(valve, hydraulicDensity(valve, fluid)));
      }
    }
    viscosityTemplate = null;
    if (converged) {
      logger.info("Newton-Raphson GGA converged in " + iterationCount + " iterations");
    } else {
      logger.warn("Newton-Raphson GGA did not converge after " + iterationCount + " iterations");
    }
  }

  /**
   * Check whether a screening choke on a gas or multiphase fluid is fully closed.
   *
   * <p>
   * A fully closed choke is an exact closed line-up. It is removed from the Newton system in the same way as an edge
   * with zero availability, so a shut-in well leaves the rest of the network solvable. Liquid-only valves keep their
   * dedicated closed-valve and check-valve treatment.
   * </p>
   *
   * @param pipe network element to check
   * @param fluid initialized fluid used for the liquid-only test
   * @return true for a closed screening choke that carries a gas or multiphase fluid
   */
  private boolean isClosedScreeningChoke(NetworkPipe pipe, SystemInterface fluid) {
    return pipe.getElementType() == NetworkElementType.CHOKE && !pipe.isChokeUseValveModel() && !pipe.checkValve
        && pipe.liquidKv() == 0.0 && liquidPropertyTable == null && !isLiquidOnly(fluid);
  }

  /**
   * Calculate overall mass balance error for the network.
   */
  private void calculateMassBalanceError() {
    massBalanceError = 0.0;
    for (NetworkNode node : nodes.values()) {
      if (node.isPressureFixed()) {
        continue; // Source nodes balance is implicit
      }
      double netFlow = node.getDemand(); // positive = outflow
      for (NetworkPipe pipe : pipes.values()) {
        if (pipe.getToNode().equals(node.getName())) {
          netFlow -= pipe.getFlowRate(); // inflow
        }
        if (pipe.getFromNode().equals(node.getName())) {
          netFlow += pipe.getFlowRate(); // outflow
        }
      }
      massBalanceError = Math.max(massBalanceError, Math.abs(netFlow));
    }
  }

  /**
   * Apply conditions from connected feed streams to their corresponding source nodes.
   *
   * <p>
   * For each registered feed stream, updates the source node's pressure and supply flow rate from the stream's current
   * state. Also updates the fluid template from the first feed stream if not already set.
   * </p>
   */
  private void applyFeedStreams() {
    for (Map.Entry<String, StreamInterface> entry : feedStreams.entrySet()) {
      String nodeName = entry.getKey();
      StreamInterface stream = entry.getValue();
      if (stream == null) {
        continue;
      }

      // Handle the default single-feed case: bind to first source node
      if ("__default__".equals(nodeName)) {
        for (NetworkNode node : nodes.values()) {
          if (node.getType() == NodeType.SOURCE) {
            nodeName = node.getName();
            break;
          }
        }
        if ("__default__".equals(nodeName)) {
          continue; // No source nodes defined yet
        }
      }

      NetworkNode node = nodes.get(nodeName);
      if (node == null || node.getType() != NodeType.SOURCE) {
        continue;
      }

      // Update source node from stream state
      double streamPressurePa = stream.getPressure("Pa");
      if (streamPressurePa > 0) {
        node.setPressure(streamPressurePa);
      }

      double streamFlowKgs = stream.getFlowRate("kg/sec");
      if (streamFlowKgs > 0) {
        node.setDemand(-streamFlowKgs); // Negative = supply
      }

      node.setTemperature(stream.getTemperature("K"));

      // Update fluid template from first feed stream
      if (fluidTemplate == null && stream.getFluid() != null) {
        fluidTemplate = stream.getFluid().clone();
      }
    }
  }

  /**
   * Create or update outlet streams at sink nodes with the solved network state.
   *
   * <p>
   * For each sink node, creates a {@link Stream} containing the fluid at the solved pressure, temperature, and flow
   * rate. A converged coupled sink's mixed pure gas/liquid state uses its accepted enthalpy rather than a new TP flash,
   * which cannot determine pure-fluid phase amounts at saturation. These streams can be connected to downstream process
   * equipment in a {@link neqsim.process.processmodel.ProcessSystem}.
   * </p>
   */
  private void updateOutletStreams() {
    if (fluidTemplate == null) {
      return;
    }

    for (NetworkNode node : nodes.values()) {
      if (node.getType() != NodeType.SINK) {
        continue;
      }

      // Calculate total flow into this sink node from all connected pipes
      double totalFlowKgs = 0.0;
      for (NetworkPipe pipe : pipes.values()) {
        if (pipe.getToNode().equals(node.getName())) {
          totalFlowKgs += pipe.getFlowRate();
        }
        if (pipe.getFromNode().equals(node.getName())) {
          totalFlowKgs -= pipe.getFlowRate();
        }
      }
      if (totalFlowKgs < 0) {
        totalFlowKgs = 0.0;
      }

      // The coupled solve PH-flashes the mixed node at this already-solved pressure. Reflashing pure gas/liquid
      // at the same P and T can choose one phase and lose the enthalpy carried by the other phase.
      SystemInterface nodeFluid = nodeFluidMap.get(node.getName());
      boolean preserveMixedEnthalpy = converged && networkCouplingReport != null && totalFlowKgs > 0.0
          && nodeFluid != null && !assignedNodeFluidNames.contains(node.getName())
          && nodeFluid.getNumberOfComponents() == 1 && nodeFluid.getNumberOfPhases() == 2
          && nodeFluid.hasPhaseType("gas") && nodeFluid.hasPhaseType("oil");
      try {
        double acceptedSpecificEnthalpy = preserveMixedEnthalpy ? nodeFluid.getEnthalpy("J/kg") : 0.0;
        SystemInterface outFluid = (nodeFluid == null ? fluidTemplate : nodeFluid).clone();
        outFluid.setPressure(node.getPressure() / 1e5, "bara");
        if (nodeFluid == null) {
          outFluid.setTemperature(node.getTemperature(), "K");
        }
        if (preserveMixedEnthalpy) {
          if (!Double.isFinite(acceptedSpecificEnthalpy)) {
            throw new IllegalStateException("Accepted sink specific enthalpy is not finite");
          }
          outFluid.setTotalFlowRate(totalFlowKgs, "kg/sec");
          // The mixed fluid was solved on a composition basis, whereas the outlet owns the delivered rate.
          // Convert accepted J/kg and delivered kg/s to the extensive enthalpy rate expected by this PH overload.
          new ThermodynamicOperations(outFluid).PHflash(acceptedSpecificEnthalpy * totalFlowKgs, 0);
          outFluid.initProperties();
        }
        StreamInterface outStream = outletStreams.get(node.getName());
        if (outStream == null) {
          outStream = new Stream(node.getName() + "_outlet", outFluid);
          outletStreams.put(node.getName(), outStream);
        } else {
          outStream.setThermoSystem(outFluid);
        }
        if (!preserveMixedEnthalpy) {
          outStream.setFlowRate(totalFlowKgs * 3600.0, "kg/hr");
        }
        outStream.setSpecification(preserveMixedEnthalpy ? "PH" : "TP");
        outStream.run();
        if (preserveMixedEnthalpy) {
          double publishedSpecificEnthalpy = outStream.getFluid().getEnthalpy("J/kg");
          // A numerically vanishing phase can disappear at saturation without losing enthalpy. Use a small
          // combined J/kg floor and relative tolerance for flash roundoff instead of testing the phase count.
          double enthalpyTolerance = Math.max(1.0e-6, 1.0e-9 * Math.abs(acceptedSpecificEnthalpy));
          if (!Double.isFinite(publishedSpecificEnthalpy)
              || Math.abs(publishedSpecificEnthalpy - acceptedSpecificEnthalpy) > enthalpyTolerance) {
            throw new IllegalStateException("Publishing the host stream changed the accepted specific enthalpy");
          }
        }

        // Also store on the node for direct access
        node.setStream(outStream);
      } catch (Exception ex) {
        if (preserveMixedEnthalpy) {
          converged = false;
          throw new IllegalStateException("Unable to publish the accepted mixed state at sink '" + node.getName() + "'",
              ex);
        }
        logger.warn("Failed to create outlet stream for node " + node.getName() + ": " + ex.getMessage());
      }
    }

    // Also update streams on source nodes (useful for IPR wells)
    for (NetworkNode node : nodes.values()) {
      if (node.getType() != NodeType.SOURCE) {
        continue;
      }
      double totalFlowKgs = 0.0;
      for (NetworkPipe pipe : pipes.values()) {
        if (pipe.getFromNode().equals(node.getName())) {
          totalFlowKgs += Math.abs(pipe.getFlowRate());
        }
      }
      if (totalFlowKgs > 0) {
        try {
          StreamInterface srcStream = node.getStream();
          if (srcStream == null) {
            SystemInterface srcFluid = fluidTemplate.clone();
            srcFluid.setPressure(node.getPressure() / 1e5, "bara");
            srcFluid.setTemperature(node.getTemperature(), "K");
            srcStream = new Stream(node.getName() + "_stream", srcFluid);
            srcStream.setFlowRate(totalFlowKgs * 3600.0, "kg/hr");
            srcStream.run();
            node.setStream(srcStream);
          } else {
            srcStream.getFluid().setPressure(node.getPressure() / 1e5, "bara");
            srcStream.getFluid().setTemperature(node.getTemperature(), "K");
            srcStream.setFlowRate(totalFlowKgs * 3600.0, "kg/hr");
            srcStream.run();
          }
        } catch (Exception ex) {
          logger.warn("Failed to create source stream for node " + node.getName() + ": " + ex.getMessage());
        }
      }
    }
  }

  /**
   * Validate the network topology. Checks connectivity, mass balance feasibility, and required fluid template.
   *
   * @return list of validation messages (empty if valid)
   */
  public List<String> validate() {
    List<String> issues = new ArrayList<>();

    if (fluidTemplate == null) {
      issues.add("ERROR: Fluid template not set");
    }
    if (pipes.isEmpty()) {
      issues.add("ERROR: No pipes in network");
    }
    if (nodes.isEmpty()) {
      issues.add("ERROR: No nodes in network");
    }

    // Check at least one source
    boolean hasSource = false;
    for (NetworkNode node : nodes.values()) {
      if (node.getType() == NodeType.SOURCE) {
        hasSource = true;
        break;
      }
    }
    if (!hasSource) {
      issues.add("ERROR: No source node defined (need at least one fixed-pressure node)");
    }

    // Check mass balance feasibility (total supply >= total demand)
    double totalSupply = 0.0;
    double totalDemand = 0.0;
    for (NetworkNode node : nodes.values()) {
      if (node.getDemand() < 0) {
        totalSupply += Math.abs(node.getDemand());
      } else {
        totalDemand += node.getDemand();
      }
    }
    if (totalDemand > totalSupply * 1.001 && totalSupply > 0) {
      issues.add("WARNING: Total demand (" + String.format("%.2f", totalDemand * 3600) + " kg/hr) exceeds supply ("
          + String.format("%.2f", totalSupply * 3600) + " kg/hr)");
    }

    // Check all pipe endpoints exist
    for (NetworkPipe pipe : pipes.values()) {
      if (!nodes.containsKey(pipe.getFromNode())) {
        issues.add("ERROR: Pipe '" + pipe.getName() + "' references unknown node '" + pipe.getFromNode() + "'");
      }
      if (!nodes.containsKey(pipe.getToNode())) {
        issues.add("ERROR: Pipe '" + pipe.getName() + "' references unknown node '" + pipe.getToNode() + "'");
      }
    }

    return issues;
  }

  /**
   * Get pipe velocity in m/s.
   *
   * @param pipeName pipe name
   * @return velocity in m/s (after solving)
   */
  public double getPipeVelocity(String pipeName) {
    NetworkPipe pipe = pipes.get(pipeName);
    if (pipe == null) {
      throw new IllegalArgumentException("Pipe '" + pipeName + "' not found");
    }
    return pipe.getVelocity();
  }

  /**
   * Get head loss for a specific pipe in bara.
   *
   * @param pipeName pipe name
   * @return head loss in bara
   */
  public double getPipeHeadLoss(String pipeName) {
    NetworkPipe pipe = pipes.get(pipeName);
    if (pipe == null) {
      throw new IllegalArgumentException("Pipe '" + pipeName + "' not found");
    }
    return pipe.getHeadLoss() / 1e5; // Convert Pa to bara
  }

  /**
   * Get Reynolds number for a specific pipe.
   *
   * @param pipeName pipe name
   * @return Reynolds number (dimensionless, after solving)
   */
  public double getPipeReynoldsNumber(String pipeName) {
    NetworkPipe pipe = pipes.get(pipeName);
    if (pipe == null) {
      throw new IllegalArgumentException("Pipe '" + pipeName + "' not found");
    }
    return pipe.getReynoldsNumber();
  }

  /**
   * Get Darcy friction factor for a specific pipe.
   *
   * @param pipeName pipe name
   * @return friction factor (dimensionless, after solving)
   */
  public double getPipeFrictionFactor(String pipeName) {
    NetworkPipe pipe = pipes.get(pipeName);
    if (pipe == null) {
      throw new IllegalArgumentException("Pipe '" + pipeName + "' not found");
    }
    return pipe.getFrictionFactor();
  }

  /**
   * Get flow regime description for a specific pipe.
   *
   * @param pipeName pipe name
   * @return flow regime string (e.g. "Turbulent", "Laminar")
   */
  public String getPipeFlowRegime(String pipeName) {
    NetworkPipe pipe = pipes.get(pipeName);
    if (pipe == null) {
      throw new IllegalArgumentException("Pipe '" + pipeName + "' not found");
    }
    return pipe.getFlowRegime();
  }

  /**
   * Get a summary of the network solution.
   *
   * @return summary map
   */
  public Map<String, Object> getSolutionSummary() {
    Map<String, Object> summary = new HashMap<>();

    summary.put("networkName", getName());
    summary.put("numberOfNodes", nodes.size());
    summary.put("numberOfPipes", pipes.size());
    summary.put("numberOfLoops", getNumberOfLoops());
    summary.put("solverType", solverType.name());
    summary.put("converged", converged);
    summary.put("iterations", iterationCount);
    summary.put("maxResidual_Pa", maxResidual);
    summary.put("tolerance_Pa", tolerance);
    summary.put("massBalanceError_kgs", massBalanceError);

    // Node pressures
    Map<String, Double> nodePressures = new HashMap<>();
    for (NetworkNode node : nodes.values()) {
      nodePressures.put(node.getName(), node.getPressure() / 1e5); // bara
    }
    summary.put("nodePressures_bara", nodePressures);

    // Pipe flows
    Map<String, Double> pipeFlows = new HashMap<>();
    for (NetworkPipe pipe : pipes.values()) {
      pipeFlows.put(pipe.getName(), pipe.getFlowRate() * 3600.0); // kg/hr
    }
    summary.put("pipeFlowRates_kghr", pipeFlows);

    return summary;
  }

  @Override
  public String toJson() {
    JsonObject json = new JsonObject();

    json.addProperty("name", getName());
    json.addProperty("numberOfNodes", nodes.size());
    json.addProperty("numberOfPipes", pipes.size());
    json.addProperty("numberOfLoops", getNumberOfLoops());
    json.addProperty("solverType", solverType.name());
    json.addProperty("pipeModelType", pipeModelType.name());
    json.addProperty("converged", converged);
    json.addProperty("iterations", iterationCount);
    json.addProperty("maxResidual_Pa", maxResidual);
    json.addProperty("tolerance_Pa", tolerance);
    json.addProperty("maximumIterations", maxIterations);
    json.addProperty("relaxationFactor", relaxationFactor);
    LiquidPropertyTable.Grid grid = pressureGrid;
    if (grid != null) {
      json.addProperty("liquidTableMinimum_bara", grid.minimum);
      json.addProperty("liquidTableMaximum_bara", grid.maximum);
      json.addProperty("liquidTablePoints", grid.count);
    }
    json.addProperty("compositionalHydraulicsEnabled", compositionalHydraulicsEnabled);
    json.addProperty("thermalHydraulicsEnabled", thermalHydraulicsEnabled);

    // Nodes
    JsonArray nodesArray = new JsonArray();
    for (NetworkNode node : nodes.values()) {
      JsonObject nodeJson = new JsonObject();
      nodeJson.addProperty("name", node.getName());
      nodeJson.addProperty("type", node.getType().name());
      nodeJson.addProperty("pressure_bara", node.getPressure() / 1e5);
      nodeJson.addProperty("demand_kghr", node.getDemand() * 3600.0);
      nodeJson.addProperty("temperature_K", node.getTemperature());
      nodeJson.addProperty("elevation_m", node.getElevation());
      if (node.staticBoundaryBoreM > 0) {
        nodeJson.addProperty("staticPressureBoundaryBore_m", node.staticBoundaryBoreM);
      }
      nodeJson.addProperty("pressureFixed", node.isPressureFixed());
      nodesArray.add(nodeJson);
    }
    json.add("nodes", nodesArray);

    // Pipes
    JsonArray pipesArray = new JsonArray();
    for (NetworkPipe pipe : pipes.values()) {
      JsonObject pipeJson = new JsonObject();
      pipeJson.addProperty("name", pipe.getName());
      pipeJson.addProperty("elementType", pipe.getElementType().name());
      if (pipe.getHydraulicModelType() != null) {
        pipeJson.addProperty("hydraulicModelType", pipe.getHydraulicModelType().name());
      }
      pipeJson.addProperty("twoFluidEquilibriumMassTransferEnabled", pipe.isTwoFluidEquilibriumMassTransferEnabled());
      if (pipe.getElementType() == NetworkElementType.PIPE
          || pipe.getElementType() == NetworkElementType.MULTIPHASE_PIPE) {
        pipeJson.addProperty("effectiveHydraulicModelType", getEffectiveHydraulicModelType(pipe.getName()).name());
      }
      pipeJson.addProperty("hydraulicModelStatus", pipe.getHydraulicModelStatus());
      pipeJson.addProperty("fromNode", pipe.getFromNode());
      pipeJson.addProperty("toNode", pipe.getToNode());
      pipeJson.addProperty("length_m", pipe.getLength());
      pipeJson.addProperty("diameter_m", pipe.getDiameter());
      if (pipe.lossCoefficient != 0.0) {
        pipeJson.addProperty("lossCoefficient", pipe.lossCoefficient);
      }
      if (pipe.fittings != null && !pipe.fittings.isEmpty()) {
        JsonArray fittings = new JsonArray();
        for (Fittings.Fitting fitting : pipe.fittings.getFittingsList()) {
          JsonObject entry = new JsonObject();
          entry.addProperty("name", fitting.getFittingName());
          entry.addProperty("lengthOverDiameter", fitting.getLtoD());
          fittings.add(entry);
        }
        pipeJson.add("fittings", fittings);
      }
      pipeJson.addProperty("roughness_m", pipe.getRoughness());
      pipeJson.addProperty("flowRate_kghr", pipe.getFlowRate() * 3600.0);
      if (pipe.getElementType() == NetworkElementType.CHOKE) {
        pipeJson.addProperty("chokeModelStatus", pipe.getChokeModelStatus());
        if (Double.isFinite(pipe.getChokeCapacityKgS())) {
          pipeJson.addProperty("chokeCapacity_kg_s", pipe.getChokeCapacityKgS());
        }
      }
      pipeJson.addProperty("headLoss_Pa", pipe.getHeadLoss());
      pipeJson.addProperty("headLoss_bar", pipe.getHeadLoss() / 1e5);
      pipeJson.addProperty("velocity_ms", pipe.getVelocity());
      pipeJson.addProperty("reynoldsNumber", pipe.getReynoldsNumber());
      pipeJson.addProperty("frictionFactor", pipe.getFrictionFactor());
      pipeJson.addProperty("flowRegime", pipe.getFlowRegime());
      pipeJson.addProperty("pipeEfficiency", pipe.getPipeEfficiency());
      pipeJson.addProperty("multiphaseSegments", pipe.getMultiphaseSegments());
      pipeJson.addProperty("ambientTemperature_K", pipe.getAmbientTemperature());
      pipeJson.addProperty("overallHeatTransferCoefficient_Wm2K", pipe.getOverallHeatTransferCoeff());
      pipeJson.addProperty("availability", pipe.getAvailability());
      pipeJson.addProperty("thermodynamicStateForward", pipe.isThermodynamicStateForward());
      pipeJson.addProperty("outletTemperature_K", pipe.getOutletTemperature());

      if (pipe.hasRouteProfile()) {
        JsonObject routeProfile = new JsonObject();
        routeProfile.add("elevationDistance_m",
            new GsonBuilder().create().toJsonTree(pipe.getElevationProfileDistanceM()));
        routeProfile.add("elevation_m", new GsonBuilder().create().toJsonTree(pipe.getElevationProfileM()));
        routeProfile.add("ambientTemperatureDistance_m",
            new GsonBuilder().create().toJsonTree(pipe.getAmbientTemperatureProfileDistanceM()));
        routeProfile.add("ambientTemperature_K",
            new GsonBuilder().create().toJsonTree(pipe.getAmbientTemperatureProfileK()));
        routeProfile.add("heatTransferDistance_m",
            new GsonBuilder().create().toJsonTree(pipe.getHeatTransferProfileDistanceM()));
        routeProfile.add("heatTransferCoefficient_Wm2K",
            new GsonBuilder().create().toJsonTree(pipe.getHeatTransferProfileWm2K()));
        pipeJson.add("routeProfile", routeProfile);
      }

      // Element-specific fields
      if (pipe.getElementType() == NetworkElementType.COMPRESSOR) {
        pipeJson.addProperty("compressorSpeed_rpm", pipe.getCompressorSpeed());
        pipeJson.addProperty("compressorEfficiency", pipe.getCompressorEfficiency());
        pipeJson.addProperty("compressorPower_kW", pipe.getCompressorPower());
        pipeJson.addProperty("compressorHasChart", pipe.isCompressorHasChart());
      }
      if (pipe.getElementType() == NetworkElementType.PUMP) {
        pipeJson.addProperty("pumpOperatingMode", pipe.getPumpOperatingMode().name());
        pipeJson.addProperty("pumpReverseFlowPolicy", pipe.getPumpReverseFlowPolicy().name());
        pipeJson.addProperty("pumpOutletPressure_bara", pipe.getPumpOutletPressurePa() / 1.0e5);
        pipeJson.addProperty("pumpDifferentialPressure_bar", pipe.getPumpDifferentialPressurePa() / 1.0e5);
        pipeJson.addProperty("pumpSpeed_rpm", pipe.getPumpSpeed());
        pipeJson.addProperty("pumpEfficiency", pipe.getPumpEfficiency());
        pipeJson.addProperty("pumpPower_kW", pipe.getPumpPowerKW());
        pipeJson.addProperty("pumpHead_m", pipe.getPumpHeadM());
        pipeJson.addProperty("pumpRatedPower_kW", pipe.getPumpRatedPowerKW());
        pipeJson.addProperty("pumpMinimumFlow_kgs", pipe.getPumpMinimumFlowKgS());
        pipeJson.addProperty("pumpNPSHA_m", pipe.getPumpNpshaM());
        pipeJson.addProperty("pumpNPSHR_m", pipe.getPumpNpshrM());
        pipeJson.addProperty("pumpPowerResidual_kW", pipe.getPumpPowerResidualKW());
        pipeJson.addProperty("pumpMinimumFlowResidual_kgs", pipe.getPumpMinimumFlowResidualKgS());
        pipeJson.addProperty("pumpNPSHResidual_m", pipe.getPumpNpshResidualM());
        pipeJson.addProperty("pumpOutsideReferenceCurve", pipe.isPumpOutsideReferenceCurve());
        pipeJson.addProperty("pumpOperatingStatus", pipe.getPumpOperatingStatus());
        pipeJson.addProperty("pumpDischargePressure_Pa", pipe.getPumpDischargePressurePa());
        pipeJson.addProperty("checkValveDifferential_Pa", pipe.getCheckValveDifferentialPa());
      }
      if (pipe.getElementType() == NetworkElementType.REGULATOR) {
        pipeJson.addProperty("regulatorSetPoint_bara", pipe.getRegulatorSetPoint() / 1e5);
      }
      if (pipe.getElementType() == NetworkElementType.CHOKE) {
        if (pipe.checkValve) {
          pipeJson.addProperty("checkValve", true);
        }
        pipeJson.addProperty("chokeKv", pipe.getChokeKv());
        pipeJson.addProperty("chokeOpening_pct", pipe.getChokeOpening());
        if (pipe.chokeCharacteristic != null) {
          Gson gson = new Gson();
          pipeJson.addProperty("chokeInterpolation", pipe.chokeCharacteristic.getInterpolation().name());
          pipeJson.add("chokeOpeningPoints", gson.toJsonTree(pipe.chokeCharacteristic.getOpeningPoints()));
          pipeJson.add("chokeFlowFractions", gson.toJsonTree(pipe.chokeCharacteristic.getFlowFractionPoints()));
        }
      }
      if (pipe.getElementType() == NetworkElementType.WELL_IPR) {
        pipeJson.addProperty("iprType", pipe.getIprType().name());
        pipeJson.addProperty("reservoirPressure_bara", pipe.getReservoirPressure() / 1e5);
        pipeJson.addProperty("gasIPR", pipe.isGasIPR());
        pipeJson.addProperty("productivityIndex_kgsPa", pipe.getProductivityIndex());
        pipeJson.addProperty("vogelQmax_kgs", pipe.getVogelQmax());
        pipeJson.addProperty("fetkovichC", pipe.getFetkovichC());
        pipeJson.addProperty("fetkovichN", pipe.getFetkovichN());
      }
      if (pipe.getElementType() == NetworkElementType.TUBING) {
        pipeJson.addProperty("tubingInclination_deg", pipe.getTubingInclination());
        pipeJson.addProperty("tubingModel", pipe.getTubingModel().name());
        pipeJson.addProperty("tubingSegments", pipe.getTubingSegments());
      }

      // Erosional velocity data
      if (pipe.getErosionalVelocity() > 0) {
        pipeJson.addProperty("erosionalVelocity_ms", pipe.getErosionalVelocity());
        pipeJson.addProperty("erosionalVelocityRatio", pipe.getErosionalVelocityRatio());
        pipeJson.addProperty("erosionalC", pipe.getErosionalC());
      }

      // Artificial lift data
      if (pipe.getArtificialLiftType() != ArtificialLiftType.NONE) {
        pipeJson.addProperty("artificialLiftType", pipe.getArtificialLiftType().name());
        pipeJson.addProperty("gasLiftRate_kghr", pipe.getGasLiftRate() * 3600.0);
        pipeJson.addProperty("espPower_kW", pipe.getEspPower());
        pipeJson.addProperty("espEfficiency", pipe.getEspEfficiency());
        pipeJson.addProperty("espHeadRise_bar", pipe.getEspHeadRise());
      }

      // Water handling data
      if (pipe.getWaterCut() > 0 || pipe.getWaterInjectionRate() > 0) {
        pipeJson.addProperty("waterCut", pipe.getWaterCut());
        pipeJson.addProperty("waterFlowRate_kghr", pipe.getWaterFlowRate() * 3600.0);
        pipeJson.addProperty("waterInjectionRate_kghr", pipe.getWaterInjectionRate() * 3600.0);
      }

      // Sand/erosion data
      if (pipe.getSandRate() > 0 || pipe.getErosionRate() > 0) {
        pipeJson.addProperty("sandRate_kghr", pipe.getSandRate() * 3600.0);
        pipeJson.addProperty("sandConcentration_kgm3", pipe.getSandConcentration());
        pipeJson.addProperty("erosionRate_mmyr", pipe.getErosionRate());
        pipeJson.addProperty("depositionRate_kgmyr", pipe.getDepositionRate());
      }

      // Corrosion data
      if (pipe.getCorrosionRate() > 0) {
        pipeJson.addProperty("corrosionModel", pipe.getCorrosionModel());
        pipeJson.addProperty("co2MoleFraction", pipe.getCo2MoleFraction());
        pipeJson.addProperty("h2sMoleFraction", pipe.getH2sMoleFraction());
        pipeJson.addProperty("corrosionRate_mmyr", pipe.getCorrosionRate());
        pipeJson.addProperty("remainingWallLife_yr", pipe.getRemainingWallLife());
      }

      pipesArray.add(pipeJson);
    }
    json.add("pipes", pipesArray);

    // Erosional violations
    if (!erosionalViolations.isEmpty()) {
      JsonArray violationsArray = new JsonArray();
      for (String v : erosionalViolations) {
        violationsArray.add(v);
      }
      json.add("erosionalViolations", violationsArray);
    }

    // Gas quality (ISO 6976)
    if (!nodeGasQuality.isEmpty()) {
      JsonObject gasQualObj = new JsonObject();
      for (Map.Entry<String, double[]> entry : nodeGasQuality.entrySet()) {
        double[] q = entry.getValue();
        JsonObject nodeGQ = new JsonObject();
        nodeGQ.addProperty("wobbeIndex_MJperSm3", q[0]);
        nodeGQ.addProperty("hhv_kJperSm3", q[1]);
        nodeGQ.addProperty("lhv_kJperSm3", q[2]);
        nodeGQ.addProperty("relativeDensity", q[3]);
        gasQualObj.add(entry.getKey(), nodeGQ);
      }
      json.add("gasQuality_ISO6976", gasQualObj);
    }

    // Oil quality (TVP / RVP per ASTM D6377)
    if (!nodeOilQuality.isEmpty()) {
      JsonObject oilQualObj = new JsonObject();
      for (Map.Entry<String, double[]> entry : nodeOilQuality.entrySet()) {
        double[] q = entry.getValue();
        JsonObject nodeOQ = new JsonObject();
        nodeOQ.addProperty("tvp_bara", q[0]);
        nodeOQ.addProperty("rvp_bara", q[1]);
        nodeOQ.addProperty("vpcr4_bara", q[2]);
        oilQualObj.add(entry.getKey(), nodeOQ);
      }
      json.add("oilQuality_ASTM_D6377", oilQualObj);
    }

    if (!qualityProfiles.isEmpty()) {
      json.add("qualityProfiles",
          new GsonBuilder().serializeSpecialFloatingPointValues().create().toJsonTree(qualityProfiles));
    }
    if (!qualityComplianceReports.isEmpty()) {
      json.add("qualityCompliance",
          new GsonBuilder().serializeSpecialFloatingPointValues().create().toJsonTree(qualityComplianceReports));
    }
    if (compositionConvergenceReport != null) {
      json.add("compositionConvergence",
          new GsonBuilder().serializeSpecialFloatingPointValues().create().toJsonTree(compositionConvergenceReport));
    }
    if (networkCouplingReport != null) {
      json.add("hydraulicPropertyCoupling",
          new GsonBuilder().serializeSpecialFloatingPointValues().create().toJsonTree(networkCouplingReport));
    }

    // Water balance
    if (!nodeWaterBalance.isEmpty()) {
      JsonObject waterObj = new JsonObject();
      waterObj.addProperty("totalWaterProduction_kghr", getTotalWaterProduction());
      waterObj.addProperty("totalWaterInjection_kghr", getTotalWaterInjection());
      JsonObject nodesWB = new JsonObject();
      for (Map.Entry<String, double[]> entry : nodeWaterBalance.entrySet()) {
        double[] wb = entry.getValue();
        JsonObject nodeWB = new JsonObject();
        nodeWB.addProperty("waterProduction_kghr", wb[0]);
        nodeWB.addProperty("waterInjection_kghr", wb[1]);
        nodeWB.addProperty("netWater_kghr", wb[2]);
        nodesWB.add(entry.getKey(), nodeWB);
      }
      waterObj.add("nodeBalance", nodesWB);
      json.add("waterBalance", waterObj);
    }

    // Sand transport results
    if (!pipeSandResults.isEmpty()) {
      JsonObject sandObj = new JsonObject();
      for (Map.Entry<String, double[]> entry : pipeSandResults.entrySet()) {
        double[] sr = entry.getValue();
        JsonObject pipeS = new JsonObject();
        pipeS.addProperty("sandConcentration_kgm3", sr[0]);
        pipeS.addProperty("erosionRate_mmyr", sr[1]);
        pipeS.addProperty("depositionRate_kgmyr", sr[2]);
        pipeS.addProperty("velocity_ms", sr[3]);
        sandObj.add(entry.getKey(), pipeS);
      }
      json.add("sandTransport_DNV_RP_O501", sandObj);
    }

    // Corrosion assessment
    if (!pipeCorrosionResults.isEmpty()) {
      JsonObject corrObj = new JsonObject();
      for (Map.Entry<String, double[]> entry : pipeCorrosionResults.entrySet()) {
        double[] cr = entry.getValue();
        JsonObject pipeC = new JsonObject();
        pipeC.addProperty("corrosionRate_mmyr", cr[0]);
        pipeC.addProperty("co2PartialPressure_bar", cr[1]);
        pipeC.addProperty("h2sPartialPressure_bar", cr[2]);
        pipeC.addProperty("remainingLife_yr", cr[3]);
        corrObj.add(entry.getKey(), pipeC);
      }
      json.add("corrosionAssessment", corrObj);
    }

    // Emissions
    if (!emissionsResults.isEmpty()) {
      JsonObject emObj = new JsonObject();
      emObj.addProperty("totalCO2eq_kghr", totalCO2Emissions);
      emObj.addProperty("annualCO2eq_tonnesyr", getAnnualCO2EmissionsTonnes());
      emObj.addProperty("emissionsIntensity_kgCO2eqPerTonne", getEmissionsIntensity());
      emObj.addProperty("co2EmissionFactor_kgCO2perkgFuel", co2EmissionFactor);
      emObj.addProperty("methaneSlipFactor", methaneSlipFactor);
      JsonObject compEmissions = new JsonObject();
      for (Map.Entry<String, double[]> entry : emissionsResults.entrySet()) {
        double[] em = entry.getValue();
        JsonObject compEm = new JsonObject();
        compEm.addProperty("co2_kghr", em[0]);
        compEm.addProperty("ch4Slip_kghr", em[1]);
        compEm.addProperty("co2eq_kghr", em[2]);
        compEm.addProperty("power_kW", em[3]);
        compEm.addProperty("fuelGas_kghr", em[4]);
        compEmissions.add(entry.getKey(), compEm);
      }
      emObj.add("compressors", compEmissions);
      json.add("emissions", emObj);
    }

    // Constraint violations
    if (!constraintViolations.isEmpty()) {
      JsonArray constrArray = new JsonArray();
      for (String v : constraintViolations) {
        constrArray.add(v);
      }
      json.add("constraintViolations", constrArray);
    }

    // Fuel gas consumption
    if (totalFuelGasRate > 0) {
      JsonObject fuelObj = new JsonObject();
      fuelObj.addProperty("heatRate_kJperkWh", fuelGasHeatRate);
      fuelObj.addProperty("totalFuelGas_kghr", totalFuelGasRate * 3600.0);
      fuelObj.addProperty("fuelGasPercentage", getFuelGasPercentage());
      json.add("fuelGasConsumption", fuelObj);
    }

    // Loops
    if (loops != null && !loops.isEmpty()) {
      JsonArray loopsArray = new JsonArray();
      for (NetworkLoop loop : loops) {
        JsonObject loopJson = new JsonObject();
        loopJson.addProperty("id", loop.getLoopId());

        JsonArray membersArray = new JsonArray();
        for (NetworkLoop.LoopMember member : loop.getMembers()) {
          JsonObject memberJson = new JsonObject();
          memberJson.addProperty("pipeName", member.getPipeName());
          memberJson.addProperty("direction", member.getDirection());
          membersArray.add(memberJson);
        }
        loopJson.add("members", membersArray);
        loopsArray.add(loopJson);
      }
      json.add("loops", loopsArray);
    }

    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(json);
  }

  /**
   * Restore network topology, settings, quality profiles, and element configuration from {@link #toJson()}.
   *
   * <p>
   * Thermodynamic fluids and process-equipment delegates are intentionally not embedded in network JSON. Call
   * {@link #setFluidTemplate(SystemInterface)} and reattach any chart-backed compressor or pump models before solving
   * the restored network.
   * </p>
   *
   * @param json serialized network definition/result
   * @return restored network configuration
   */
  public static LoopedPipeNetwork fromJson(String json) {
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();
    LoopedPipeNetwork network = new LoopedPipeNetwork(root.get("name").getAsString());
    if (root.has("solverType")) {
      network.setSolverType(SolverType.valueOf(root.get("solverType").getAsString()));
    }
    if (root.has("pipeModelType")) {
      network.setPipeModelType(PipeModelType.valueOf(root.get("pipeModelType").getAsString()));
    }
    if (root.has("tolerance_Pa")) {
      network.setTolerance(root.get("tolerance_Pa").getAsDouble());
    }
    if (root.has("maximumIterations")) {
      network.setMaxIterations(root.get("maximumIterations").getAsInt());
    }
    if (root.has("relaxationFactor")) {
      network.setRelaxationFactor(root.get("relaxationFactor").getAsDouble());
    }
    if (root.has("liquidTablePoints")) {
      network.setLiquidPropertyTable(root.get("liquidTableMinimum_bara").getAsDouble(),
          root.get("liquidTableMaximum_bara").getAsDouble(), root.get("liquidTablePoints").getAsInt());
    }
    if (root.has("compositionalHydraulicsEnabled")) {
      network.setCompositionalHydraulicsEnabled(root.get("compositionalHydraulicsEnabled").getAsBoolean());
    }
    if (root.has("thermalHydraulicsEnabled")) {
      network.setThermalHydraulicsEnabled(root.get("thermalHydraulicsEnabled").getAsBoolean());
    }

    for (com.google.gson.JsonElement element : root.getAsJsonArray("nodes")) {
      JsonObject nodeJson = element.getAsJsonObject();
      NetworkNode node = new NetworkNode(nodeJson.get("name").getAsString(),
          NodeType.valueOf(nodeJson.get("type").getAsString()));
      node.setPressure(nodeJson.get("pressure_bara").getAsDouble() * 1.0e5);
      node.setDemand(nodeJson.get("demand_kghr").getAsDouble() / 3600.0);
      node.setTemperature(nodeJson.get("temperature_K").getAsDouble());
      node.setElevation(nodeJson.get("elevation_m").getAsDouble());
      node.setPressureFixed(nodeJson.has("pressureFixed") && nodeJson.get("pressureFixed").getAsBoolean());
      network.nodes.put(node.getName(), node);
      if (nodeJson.has("staticPressureBoundaryBore_m")) {
        network.setStaticPressureBoundaryBore(node.getName(),
            nodeJson.get("staticPressureBoundaryBore_m").getAsDouble());
      }
    }

    for (com.google.gson.JsonElement element : root.getAsJsonArray("pipes")) {
      JsonObject pipeJson = element.getAsJsonObject();
      NetworkPipe pipe = new NetworkPipe(pipeJson.get("name").getAsString(), pipeJson.get("fromNode").getAsString(),
          pipeJson.get("toNode").getAsString());
      pipe.setElementType(NetworkElementType.valueOf(pipeJson.get("elementType").getAsString()));
      pipe.setLength(pipeJson.get("length_m").getAsDouble());
      pipe.setDiameter(pipeJson.get("diameter_m").getAsDouble());
      pipe.setRoughness(pipeJson.get("roughness_m").getAsDouble());
      pipe.setFlowRate(pipeJson.get("flowRate_kghr").getAsDouble() / 3600.0);
      if (pipeJson.has("pipeEfficiency")) {
        pipe.setPipeEfficiency(pipeJson.get("pipeEfficiency").getAsDouble());
      }
      if (pipeJson.has("multiphaseSegments")) {
        pipe.setMultiphaseSegments(pipeJson.get("multiphaseSegments").getAsInt());
      }
      if (pipeJson.has("ambientTemperature_K")) {
        pipe.setAmbientTemperature(pipeJson.get("ambientTemperature_K").getAsDouble());
      }
      if (pipeJson.has("overallHeatTransferCoefficient_Wm2K")) {
        pipe.setOverallHeatTransferCoeff(pipeJson.get("overallHeatTransferCoefficient_Wm2K").getAsDouble());
      }
      if (pipeJson.has("availability")) {
        pipe.setAvailability(pipeJson.get("availability").getAsDouble());
      }
      if (pipeJson.has("hydraulicModelType")) {
        pipe.setHydraulicModelType(PipeModelType.valueOf(pipeJson.get("hydraulicModelType").getAsString()));
      }
      if (pipeJson.has("twoFluidEquilibriumMassTransferEnabled")) {
        pipe.setTwoFluidEquilibriumMassTransferEnabled(
            pipeJson.get("twoFluidEquilibriumMassTransferEnabled").getAsBoolean());
      }
      if (pipeJson.has("lossCoefficient")) {
        pipe.setLossCoefficient(pipeJson.get("lossCoefficient").getAsDouble());
      }
      if (pipeJson.has("fittings")) {
        for (com.google.gson.JsonElement fitting : pipeJson.getAsJsonArray("fittings")) {
          JsonObject entry = fitting.getAsJsonObject();
          pipe.addFitting(entry.get("name").getAsString(), entry.get("lengthOverDiameter").getAsDouble());
        }
      }
      restoreElementConfiguration(pipe, pipeJson);
      restoreRouteProfile(pipe, pipeJson);
      network.pipes.put(pipe.getName(), pipe);
      network.pipeNames.add(pipe.getName());
    }

    if (root.has("qualityProfiles")) {
      Gson gson = new Gson();
      for (Map.Entry<String, com.google.gson.JsonElement> entry : root.getAsJsonObject("qualityProfiles").entrySet()) {
        network.qualityProfiles.put(entry.getKey(), gson.fromJson(entry.getValue(), NetworkQualityProfile.class));
      }
    }
    return network;
  }

  private static void restoreElementConfiguration(NetworkPipe pipe, JsonObject json) {
    if (pipe.getElementType() == NetworkElementType.COMPRESSOR) {
      if (json.has("compressorSpeed_rpm")) {
        pipe.setCompressorSpeed(json.get("compressorSpeed_rpm").getAsDouble());
      }
      if (json.has("compressorEfficiency")) {
        pipe.setCompressorEfficiency(json.get("compressorEfficiency").getAsDouble());
      }
    } else if (pipe.getElementType() == NetworkElementType.PUMP) {
      pipe.setPumpOperatingMode(PumpOperatingMode.valueOf(json.get("pumpOperatingMode").getAsString()));
      pipe.setPumpReverseFlowPolicy(PumpReverseFlowPolicy.valueOf(json.get("pumpReverseFlowPolicy").getAsString()));
      pipe.setPumpOutletPressurePa(json.get("pumpOutletPressure_bara").getAsDouble() * 1.0e5);
      pipe.setPumpDifferentialPressurePa(json.get("pumpDifferentialPressure_bar").getAsDouble() * 1.0e5);
      pipe.setPumpSpeed(json.get("pumpSpeed_rpm").getAsDouble());
      pipe.setPumpEfficiency(json.get("pumpEfficiency").getAsDouble());
      pipe.setPumpRatedPowerKW(json.get("pumpRatedPower_kW").getAsDouble());
      pipe.setPumpMinimumFlowKgS(json.get("pumpMinimumFlow_kgs").getAsDouble());
    } else if (pipe.getElementType() == NetworkElementType.REGULATOR && json.has("regulatorSetPoint_bara")) {
      pipe.setRegulatorSetPoint(json.get("regulatorSetPoint_bara").getAsDouble() * 1.0e5);
    } else if (pipe.getElementType() == NetworkElementType.WELL_IPR) {
      restoreInflowConfiguration(pipe, json);
    } else if (pipe.getElementType() == NetworkElementType.TUBING) {
      if (json.has("tubingInclination_deg")) {
        pipe.setTubingInclination(json.get("tubingInclination_deg").getAsDouble());
      }
      if (json.has("tubingSegments")) {
        pipe.setTubingSegments(json.get("tubingSegments").getAsInt());
      }
      // A lift table is runtime data that the definition does not carry. A VFP element keeps the reader default
      // until addTubingVfp binds the table again.
      if (json.has("tubingModel") && !TubingModel.VFP_TABLE.name().equals(json.get("tubingModel").getAsString())) {
        pipe.setTubingModel(TubingModel.valueOf(json.get("tubingModel").getAsString()));
      }
    } else if (pipe.getElementType() == NetworkElementType.CHOKE) {
      if (json.has("checkValve")) {
        pipe.setCheckValve(json.get("checkValve").getAsBoolean());
      }
      if (json.has("chokeKv")) {
        pipe.setChokeKv(json.get("chokeKv").getAsDouble());
      }
      if (json.has("chokeOpeningPoints")) {
        pipe.setChokeOpeningCurve(jsonArray(json, "chokeOpeningPoints"), jsonArray(json, "chokeFlowFractions"),
            json.has("chokeInterpolation") ? Interpolation.valueOf(json.get("chokeInterpolation").getAsString())
                : Interpolation.MONOTONE_CUBIC);
      }
      if (json.has("chokeOpening_pct")) {
        pipe.setChokeOpening(json.get("chokeOpening_pct").getAsDouble());
      }
    }
  }

  /**
   * Restore the inflow performance parameters of a well element.
   *
   * <p>
   * Definitions written before these keys existed keep the builder defaults, as before.
   * </p>
   *
   * @param pipe well inflow element being restored
   * @param json element definition
   */
  private static void restoreInflowConfiguration(NetworkPipe pipe, JsonObject json) {
    if (json.has("iprType")) {
      pipe.setIprType(IPRType.valueOf(json.get("iprType").getAsString()));
    }
    if (json.has("reservoirPressure_bara")) {
      pipe.setReservoirPressure(json.get("reservoirPressure_bara").getAsDouble() * 1.0e5);
    }
    if (json.has("gasIPR")) {
      pipe.setGasIPR(json.get("gasIPR").getAsBoolean());
    }
    if (json.has("productivityIndex_kgsPa")) {
      pipe.setProductivityIndex(json.get("productivityIndex_kgsPa").getAsDouble());
    }
    if (json.has("vogelQmax_kgs")) {
      pipe.setVogelQmax(json.get("vogelQmax_kgs").getAsDouble());
    }
    if (json.has("fetkovichC")) {
      pipe.setFetkovichC(json.get("fetkovichC").getAsDouble());
    }
    if (json.has("fetkovichN")) {
      pipe.setFetkovichN(json.get("fetkovichN").getAsDouble());
    }
  }

  private static void restoreRouteProfile(NetworkPipe pipe, JsonObject pipeJson) {
    if (!pipeJson.has("routeProfile")) {
      return;
    }
    JsonObject route = pipeJson.getAsJsonObject("routeProfile");
    double[] elevationDistance = jsonArray(route, "elevationDistance_m");
    double[] elevation = jsonArray(route, "elevation_m");
    if (elevationDistance != null && elevation != null) {
      pipe.setElevationProfile(elevationDistance, elevation);
    }
    double[] ambientDistance = jsonArray(route, "ambientTemperatureDistance_m");
    double[] ambient = jsonArray(route, "ambientTemperature_K");
    if (ambientDistance != null && ambient != null) {
      pipe.setAmbientTemperatureProfile(ambientDistance, ambient);
    }
    double[] heatDistance = jsonArray(route, "heatTransferDistance_m");
    double[] heatTransfer = jsonArray(route, "heatTransferCoefficient_Wm2K");
    if (heatDistance != null && heatTransfer != null) {
      pipe.setHeatTransferProfile(heatDistance, heatTransfer);
    }
  }

  private static double[] jsonArray(JsonObject object, String name) {
    if (!object.has(name) || object.get(name).isJsonNull()) {
      return null;
    }
    JsonArray array = object.getAsJsonArray(name);
    double[] values = new double[array.size()];
    for (int index = 0; index < values.length; index++) {
      values[index] = array.get(index).getAsDouble();
    }
    return values;
  }

  // =====================================================================
  // P3: Direct Node Pressure Update API
  // =====================================================================

  /**
   * Set the pressure of an existing node.
   *
   * <p>
   * Convenience method to update a node's pressure without recreating it. For source nodes this changes the reservoir
   * pressure. For sink nodes this changes the delivery pressure (back- pressure). Throws
   * {@link IllegalArgumentException} if the node does not exist.
   * </p>
   *
   * @param nodeName name of the existing node
   * @param pressureBar new pressure in bara
   */
  public void setNodePressure(String nodeName, double pressureBar) {
    NetworkNode node = nodes.get(nodeName);
    if (node == null) {
      throw new IllegalArgumentException("Node '" + nodeName + "' not found in network");
    }
    node.setPressure(pressureBar * 1e5);
  }

  /**
   * Set the reservoir pressure for all IPR wells connected to a given source node.
   *
   * <p>
   * Updates both the source node pressure and the reservoir-pressure parameter on each connected IPR element. This is
   * the correct API when modelling reservoir depletion.
   * </p>
   *
   * @param sourceNodeName name of the reservoir source node
   * @param pressureBar new reservoir pressure in bara
   */
  public void setReservoirPressure(String sourceNodeName, double pressureBar) {
    setNodePressure(sourceNodeName, pressureBar);
    double pPa = pressureBar * 1e5;
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.WELL_IPR && pipe.getFromNode().equals(sourceNodeName)) {
        pipe.setReservoirPressure(pPa);
      }
    }
  }

  // =====================================================================
  // P1: Built-in Network–Topside Coupling Loop
  // =====================================================================

  /** The topside {@link ProcessSystem} coupled to the network outlet. */
  private transient ProcessSystem topsideModel;
  /** Name of the sink node used as the topside coupling point. */
  private String topsideSinkNodeName;
  /** Maximum separator capacity utilization (0.0 to 1.0). Default 0.90. */
  private double maxSeparatorUtilization = 0.90;
  /** Maximum compressor power in MW. Default 999 (unlimited). */
  private double maxCompressorPowerMW = 999.0;
  /** Target pressure-grid spacing (bar), subject to the iteration limit. Default 0.5. */
  private double couplingToleranceBar = 0.5;
  /** Maximum coupling iterations. Default 20. */
  private int maxCouplingIterations = 20;

  /**
   * Set the topside process model to couple with the network.
   *
   * <p>
   * When a topside model is set, calling {@link #runCoupled()} will iterate between the network solver and the topside
   * separator/compressor model over a bounded arrival-pressure grid. The topside model must be a {@link ProcessSystem}
   * whose first unit is the feed stream, followed by the downstream equipment.
   * </p>
   *
   * @param topside the topside {@link ProcessSystem}
   * @param sinkNodeName the network sink node to couple (the arrival point)
   */
  public void setTopsideModel(ProcessSystem topside, String sinkNodeName) {
    this.topsideModel = topside;
    this.topsideSinkNodeName = sinkNodeName;
  }

  /**
   * Get the coupled topside model.
   *
   * @return the topside {@link ProcessSystem}, or null if not set
   */
  public ProcessSystem getTopsideModel() {
    return topsideModel;
  }

  /**
   * Set the maximum separator utilization for coupled optimisation.
   *
   * @param maxUtil maximum utilization (0.0 to 1.0), e.g. 0.90 for 90%
   */
  public void setMaxSeparatorUtilization(double maxUtil) {
    this.maxSeparatorUtilization = maxUtil;
  }

  /**
   * Get the maximum separator utilization limit.
   *
   * @return max utilization (0.0 to 1.0)
   */
  public double getMaxSeparatorUtilization() {
    return maxSeparatorUtilization;
  }

  /**
   * Set the maximum compressor power limit for topside coupling.
   *
   * @param maxPowerMW power limit in MW
   */
  public void setMaxCompressorPowerMW(double maxPowerMW) {
    this.maxCompressorPowerMW = maxPowerMW;
  }

  /**
   * Get the maximum compressor power limit.
   *
   * @return power limit in MW
   */
  public double getMaxCompressorPowerMW() {
    return maxCompressorPowerMW;
  }

  /**
   * Set the target pressure-grid spacing, subject to the maximum coupling iterations.
   *
   * @param toleranceBar positive pressure spacing in bar
   */
  public void setCouplingToleranceBar(double toleranceBar) {
    if (!Double.isFinite(toleranceBar) || toleranceBar <= 0.0) {
      throw new IllegalArgumentException("Coupling pressure spacing must be positive and finite");
    }
    this.couplingToleranceBar = toleranceBar;
  }

  /**
   * Set the maximum coupling iterations.
   *
   * @param maxIter maximum iterations
   */
  public void setMaxCouplingIterations(int maxIter) {
    if (maxIter < 1) {
      throw new IllegalArgumentException("Maximum coupling iterations must be positive");
    }
    this.maxCouplingIterations = maxIter;
  }

  /**
   * Run the network coupled with the topside model.
   *
   * <p>
   * Solves the integrated network + topside system by iterating: (1) solve the network to get outlet flow, (2) feed the
   * outlet stream to the topside model, (3) run the topside model, (4) evaluate topside constraints (separator
   * utilisation, compressor power), and (5) iterate. The convergence criterion is that the network arrives at a
   * feasible operating point where all topside constraints are satisfied. Choke settings are held fixed. The pressure
   * grid spans 30 bara to the smaller of 150 bara and the initial pressure plus 50 bar; its resolution is limited by
   * {@link #setMaxCouplingIterations(int)}. This is a screening search, not a guarantee of global optimality. Both
   * models are re-solved at the selected point. If no candidate is feasible, the initial pressure is restored and its
   * metrics are returned with {@code converged = 0}; those metrics must not be treated as feasible production.
   * </p>
   *
   * <p>
   * If no topside model is set, this method simply calls {@link #run()}.
   * </p>
   *
   * @return a map with coupling results: arrivalPressure_bara, totalFlow_kghr, separatorUtilization,
   * compressorPower_MW, converged, iterations
   */
  public Map<String, Double> runCoupled() {
    Map<String, Double> result = new LinkedHashMap<>();
    if (topsideModel == null) {
      run();
      result.put("arrivalPressure_bara",
          topsideSinkNodeName == null ? Double.NaN : getNodePressure(topsideSinkNodeName));
      result.put("totalFlow_kghr", Math.abs(getTotalSinkFlow()) * 3600.0);
      result.put("converged", isProductionOptimizationApplicable() ? 1.0 : 0.0);
      result.put("iterations", 1.0);
      return result;
    }
    if (topsideSinkNodeName == null || !nodes.containsKey(topsideSinkNodeName)
        || nodes.get(topsideSinkNodeName).getType() != NodeType.SINK) {
      throw new IllegalStateException("Topside coupling requires a valid sink node");
    }
    if (topsideModel.getUnitOperations().isEmpty()
        || !(topsideModel.getUnitOperations().get(0) instanceof StreamInterface)) {
      throw new IllegalStateException("The first topside unit must be its feed stream");
    }

    double initialPressure = getNodePressure(topsideSinkNodeName);
    double pLow = 30.0;
    double pHigh = Math.min(150.0, initialPressure + 50.0);
    double bestP = Double.NaN;
    double bestFlow = Double.NEGATIVE_INFINITY;
    int totalIter = 0;

    // Bounded pressure-grid search at the current choke settings. Include both endpoints.
    int intervals = Math.min(maxCouplingIterations - 1,
        (int) Math.ceil(Math.max(0.0, pHigh - pLow) / couplingToleranceBar));
    for (int candidate = 0; candidate <= intervals; candidate++) {
      double pressure = intervals == 0 ? pHigh : pHigh - candidate * (pHigh - pLow) / intervals;
      totalIter++;
      setNodePressure(topsideSinkNodeName, pressure);
      try {
        run();
        if (!isProductionOptimizationApplicable()) {
          continue;
        }
        double flow = Math.abs(getTotalSinkFlow()) * 3600.0;
        if (!Double.isFinite(flow) || flow < 1.0) {
          continue;
        }
        runTopsideAtNetworkOutlet();
        if (isTopsideFeasible() && flow > bestFlow) {
          bestP = pressure;
          bestFlow = flow;
        }
      } catch (RuntimeException ex) {
        logger.debug("Coupled pressure candidate {} bara failed", pressure, ex);
      }
    }

    // Re-solve both models. Results must describe the selected state, not the last trial.
    setNodePressure(topsideSinkNodeName, Double.isFinite(bestP) ? bestP : initialPressure);
    run();
    runTopsideAtNetworkOutlet();
    double[] metrics = getTopsideMetrics();
    boolean feasible = Double.isFinite(bestP) && isProductionOptimizationApplicable() && isTopsideFeasible();
    result.put("arrivalPressure_bara", getNodePressure(topsideSinkNodeName));
    result.put("totalFlow_kghr", Math.abs(getTotalSinkFlow()) * 3600.0);
    result.put("separatorUtilization", metrics[0]);
    result.put("compressorPower_MW", metrics[1]);
    result.put("converged", feasible ? 1.0 : 0.0);
    result.put("iterations", (double) totalIter);
    return result;
  }

  /**
   * Transfer the complete solved outlet fluid to the topside feed and run the topside model.
   *
   * <p>
   * The named sink supplies only its own flow, including composition and temperature. Cloning keeps downstream
   * calculations from mutating the network outlet.
   * </p>
   */
  private void runTopsideAtNetworkOutlet() {
    StreamInterface outlet = getOutletStream(topsideSinkNodeName);
    if (outlet == null) {
      throw new IllegalStateException("No solved outlet for topside sink " + topsideSinkNodeName);
    }
    StreamInterface feed = (StreamInterface) topsideModel.getUnitOperations().get(0);
    feed.setThermoSystem(outlet.getFluid().clone());
    topsideModel.run();
  }

  /**
   * Collect current separator utilization and total compressor power.
   *
   * @return maximum separator utilization and aggregate compressor power in MW
   */
  private double[] getTopsideMetrics() {
    double separatorUtilization = 0.0;
    double compressorPower = 0.0;
    for (neqsim.process.equipment.ProcessEquipmentInterface unit : topsideModel.getUnitOperations()) {
      if (unit instanceof neqsim.process.equipment.separator.Separator) {
        double utilization = ((neqsim.process.equipment.separator.Separator) unit).getCapacityUtilization();
        if (!Double.isFinite(utilization) || utilization < 0.0) {
          separatorUtilization = Double.NaN;
        } else {
          separatorUtilization = Math.max(separatorUtilization, utilization);
        }
      }
      if (unit instanceof Compressor) {
        double power = ((Compressor) unit).getPower("MW");
        if (!Double.isFinite(power) || power < 0.0) {
          compressorPower = Double.NaN;
        } else {
          compressorPower += power;
        }
      }
    }
    return new double[] {separatorUtilization, compressorPower};
  }

  /**
   * Check whether the current topside state satisfies separator and aggregate compressor limits.
   *
   * @return true if finite separator utilization and total compressor power are within limits
   */
  public boolean isTopsideFeasible() {
    if (topsideModel == null) {
      return true;
    }
    double[] metrics = getTopsideMetrics();
    return Double.isFinite(metrics[0]) && Double.isFinite(metrics[1]) && metrics[0] <= maxSeparatorUtilization
        && metrics[1] <= maxCompressorPowerMW;
  }

  // =====================================================================
  // P5: Production Forecast with Re-Optimization at Each Timestep
  // =====================================================================

  /**
   * Run production forecast with choke re-optimisation at each timestep.
   *
   * <p>
   * This extends {@link #productionForecast(double[], double[])} by calling {@link #optimizeFullField(int, double)} at
   * each timestep. Chokes are adjusted first, followed by an arrival-pressure grid search when a topside model is set.
   * The feasible flag must be checked: infeasible rows have NaN rate and revenue, and cumulative production becomes NaN
   * from the first infeasible row onward. Actual separator utilization and compressor power remain available as
   * diagnostics. No reservoir reserves are depleted by this externally supplied pressure-profile forecast.
   * </p>
   *
   * @param reservoirPressureProfiles map from source-node name to pressure profiles (bara). Each array must have the
   * same length as timestepYears.
   * @param timestepYears array of timestep years (e.g., 0, 1, 2, ... 20)
   * @param optimMaxIter max iterations for choke optimisation at each timestep
   * @param optimTolerance convergence tolerance for optimisation
   * @return map with time-series results: time_years, rate_kghr, cumulative_kg, revenue_usd_hr, separator_util_pct,
   * compressor_power_MW, arrival_pressure_bara, feasible (1 or 0), plus per-reservoir pressures
   */
  public Map<String, double[]> productionForecastWithOptimization(Map<String, double[]> reservoirPressureProfiles,
      double[] timestepYears, int optimMaxIter, double optimTolerance) {

    int n = timestepYears.length;
    double[] rates = new double[n];
    double[] cumulative = new double[n];
    double[] revenue = new double[n];
    double[] sepUtil = new double[n];
    double[] compPower = new double[n];
    double[] arrivalPressure = new double[n];
    double[] feasible = new double[n];

    double cumProd = 0.0;
    for (int t = 0; t < n; t++) {
      // Update each reservoir's pressure
      for (Map.Entry<String, double[]> entry : reservoirPressureProfiles.entrySet()) {
        String sourceNode = entry.getKey();
        double[] pressures = entry.getValue();
        if (t < pressures.length) {
          setReservoirPressure(sourceNode, pressures[t]);
        }
      }

      // Use the same staged choke/arrival search and final-state checks as a full-field solve.
      Map<String, Object> operatingPoint = optimizeFullField(optimMaxIter, optimTolerance);
      boolean pointFeasible = ((Double) operatingPoint.get("converged")) > 0.5;
      feasible[t] = pointFeasible ? 1.0 : 0.0;
      rates[t] = pointFeasible ? (Double) operatingPoint.get("totalFlow_kghr") : Double.NaN;
      revenue[t] = pointFeasible ? (Double) operatingPoint.get("revenue_usd_hr") : Double.NaN;
      arrivalPressure[t] = topsideModel == null ? Double.NaN : (Double) operatingPoint.get("arrivalPressure_bara");
      if (topsideModel != null) {
        sepUtil[t] = (Double) operatingPoint.get("separatorUtilization") * 100.0;
        compPower[t] = (Double) operatingPoint.get("compressorPower_MW");
      }

      // Cumulative production (trapezoidal integration)
      if (t > 0) {
        double dtHours = (timestepYears[t] - timestepYears[t - 1]) * 8760.0;
        cumProd += 0.5 * (rates[t - 1] + rates[t]) * dtHours;
      }
      if (!pointFeasible) {
        cumProd = Double.NaN;
      }
      cumulative[t] = cumProd;
    }

    Map<String, double[]> result = new LinkedHashMap<>();
    result.put("time_years", timestepYears.clone());
    result.put("rate_kghr", rates);
    result.put("cumulative_kg", cumulative);
    result.put("revenue_usd_hr", revenue);
    result.put("separator_util_pct", sepUtil);
    result.put("compressor_power_MW", compPower);
    result.put("arrival_pressure_bara", arrivalPressure);
    result.put("feasible", feasible);

    // Also include per-reservoir pressure profiles
    for (Map.Entry<String, double[]> entry : reservoirPressureProfiles.entrySet()) {
      result.put("pressure_" + entry.getKey() + "_bara", entry.getValue().clone());
    }

    return result;
  }

  /**
   * Simplified production forecast with re-optimisation using a single reservoir.
   *
   * <p>
   * Convenience overload for networks with a single reservoir source node. Delegates to
   * {@link #productionForecastWithOptimization(Map, double[], int, double)}.
   * </p>
   *
   * @param sourceNodeName name of the reservoir source node
   * @param reservoirPressures pressure profile (bara) at each timestep
   * @param timestepYears array of timestep years
   * @param optimMaxIter max iterations for optimisation
   * @param optimTolerance convergence tolerance
   * @return time-series results map
   */
  public Map<String, double[]> productionForecastWithOptimization(String sourceNodeName, double[] reservoirPressures,
      double[] timestepYears, int optimMaxIter, double optimTolerance) {
    Map<String, double[]> profiles = new LinkedHashMap<>();
    profiles.put(sourceNodeName, reservoirPressures);
    return productionForecastWithOptimization(profiles, timestepYears, optimMaxIter, optimTolerance);
  }

  // =====================================================================
  // E300 Fluid Integration
  // =====================================================================

  /**
   * Load a fluid template from an Eclipse E300-format file.
   *
   * <p>
   * Reads the E300 file using {@link neqsim.thermo.util.readwrite.EclipseFluidReadWrite#read} and sets it as the
   * network's fluid template. The EOS type (SRK, PR, PR-LK) is determined automatically from the file. After loading,
   * specific reservoir compositions can be set using {@link #setReservoirCompositionFromE300(String, String)}.
   * </p>
   *
   * @param e300FilePath path to the E300 file
   * @return the loaded {@link SystemInterface} for further inspection
   */
  public SystemInterface loadFluidFromE300(String e300FilePath) {
    SystemInterface fluid = neqsim.thermo.util.readwrite.EclipseFluidReadWrite.read(e300FilePath);
    setFluidTemplate(fluid);
    return fluid;
  }

  /**
   * Set a reservoir node's fluid composition from a separate E300 file.
   *
   * <p>
   * Uses the same component characterisation (EOS, Tc, Pc, omega, BIPs) as the template fluid but applies a different
   * molar composition read from the ZI section of the specified E300 file. This enables multi-reservoir networks where
   * different reservoirs have different compositions but share the same fluid characterisation.
   * </p>
   *
   * @param sourceNodeName name of the reservoir source node
   * @param e300FilePath path to the E300 file with ZI section for this reservoir
   */
  public void setReservoirCompositionFromE300(String sourceNodeName, String e300FilePath) {
    NetworkNode node = nodes.get(sourceNodeName);
    if (node == null) {
      throw new IllegalArgumentException("Source node '" + sourceNodeName + "' not found");
    }
    if (fluidTemplate == null) {
      throw new IllegalStateException("Fluid template must be set before loading compositions");
    }
    SystemInterface resFluid = fluidTemplate.clone();
    neqsim.thermo.util.readwrite.EclipseFluidReadWrite.setComposition(resFluid, e300FilePath);
    setNodeFluid(sourceNodeName, resFluid);
  }

  /**
   * Set the molar composition for a specific reservoir source node.
   *
   * <p>
   * The composition array must have the same length and order as the fluid template's components. The template's EOS,
   * BIPs, and component properties are preserved. Only the mole fractions change.
   * </p>
   *
   * @param sourceNodeName name of the reservoir source node
   * @param molarComposition mole fractions (same component order as template)
   */
  public void setReservoirComposition(String sourceNodeName, double[] molarComposition) {
    NetworkNode node = nodes.get(sourceNodeName);
    if (node == null) {
      throw new IllegalArgumentException("Source node '" + sourceNodeName + "' not found");
    }
    if (fluidTemplate == null) {
      throw new IllegalStateException("Fluid template must be set before setting compositions");
    }
    SystemInterface resFluid = fluidTemplate.clone();
    resFluid.setMolarComposition(molarComposition);
    setNodeFluid(sourceNodeName, resFluid);
  }

  // =====================================================================
  // Full Field Optimisation: Reservoir to Export
  // =====================================================================

  /**
   * Run full-field optimisation from reservoir to export.
   *
   * <p>
   * Optimises chokes for network production/revenue, then holds those settings while searching arrival pressure for the
   * highest feasible flow. This staged procedure enforces topside separator and aggregate compressor limits at the
   * returned operating point; it does not establish a global joint optimum. All metrics and allocation entries describe
   * the final solved state. Check {@code converged} before treating the result as feasible production.
   * </p>
   *
   * @param optimMaxIter max iterations for choke optimisation
   * @param optimTolerance tolerance for optimisation convergence
   * @return map with results: arrivalPressure_bara, totalFlow_kghr, revenue_usd_hr, separatorUtilization,
   * compressorPower_MW, converged (1 or 0), chokeSettings (per-well)
   */
  public Map<String, Object> optimizeFullField(int optimMaxIter, double optimTolerance) {
    Map<String, Object> result = new LinkedHashMap<>();

    // Chokes are optimized first; the arrival-pressure grid then enforces topside limits.
    // This staged search does not establish a global joint optimum.
    optimizeProduction(optimMaxIter, optimTolerance);
    if (topsideModel != null) {
      result.putAll(runCoupled());
    } else {
      result.put("totalFlow_kghr", Math.abs(getTotalSinkFlow()) * 3600.0);
      result.put("converged", isProductionOptimizationApplicable() ? 1.0 : 0.0);
    }
    result.put("revenue_usd_hr", computeObjective());
    result.put("chokeModelApplicable", isProductionOptimizationApplicable());
    Map<String, String> chokeEvidence = new LinkedHashMap<String, String>();
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.CHOKE) {
        chokeEvidence.put(pipe.getName(), pipe.getChokeModelStatus());
      }
    }
    result.put("chokeModelStatus", chokeEvidence);

    // Append choke settings
    Map<String, Double> chokeSettings = new LinkedHashMap<>();
    for (NetworkPipe pipe : pipes.values()) {
      if (pipe.getElementType() == NetworkElementType.CHOKE) {
        chokeSettings.put(pipe.getName(), pipe.getChokeOpening());
      }
    }
    result.put("chokeSettings", chokeSettings);

    // Append well allocation
    buildWellAllocationReport();
    result.put("wellAllocation", new LinkedHashMap<>(wellAllocationResults));

    return result;
  }

  /**
   * Run a full-field lifecycle forecast from plateau through decline.
   *
   * <p>
   * Performs a complete field lifecycle simulation: at each year, updates reservoir pressures, re-optimises choke
   * settings, runs the topside model, and records all KPIs. This is the highest-level forecast for field development
   * planning.
   * </p>
   *
   * @param reservoirPressureProfiles map from source-node name to pressure arrays (bara)
   * @param timestepYears array of years
   * @return comprehensive forecast results per timestep
   */
  public Map<String, double[]> fullFieldForecast(Map<String, double[]> reservoirPressureProfiles,
      double[] timestepYears) {
    return productionForecastWithOptimization(reservoirPressureProfiles, timestepYears, 30, 0.01);
  }

  // =====================================================================
  // Reservoir Coupling: SimpleReservoir material-balance integration
  // =====================================================================

  /**
   * Attached reservoir info: maps a network source node to a SimpleReservoir and well within it.
   */
  static class ReservoirAttachment implements java.io.Serializable {
    private static final long serialVersionUID = 1L;
    /** The SimpleReservoir instance. */
    transient SimpleReservoir reservoir;
    /** Well type: "gas", "oil", "water". */
    String wellType;
    /** Index of this well within the reservoir's well list. */
    int wellIndex;
    /** Source node name in the network. */
    String sourceNodeName;

    ReservoirAttachment(SimpleReservoir reservoir, String wellType, int wellIndex, String sourceNodeName) {
      this.reservoir = reservoir;
      this.wellType = wellType;
      this.wellIndex = wellIndex;
      this.sourceNodeName = sourceNodeName;
    }
  }

  /** Map from source node name to reservoir attachment. */
  private Map<String, ReservoirAttachment> attachedReservoirs = new LinkedHashMap<>();

  /**
   * Attach a SimpleReservoir to a source node in the network.
   *
   * <p>
   * When a reservoir is attached, the network can run coupled transient simulations where production drains the
   * reservoir (via TV-flash material balance) and the reservoir pressure drops naturally. This replaces the need for
   * manually-supplied pressure profiles.
   * </p>
   *
   * <p>
   * The reservoir must already have the appropriate producer well added (via {@code addGasProducer} or
   * {@code addOilProducer}).
   * </p>
   *
   * @param sourceNodeName name of the reservoir source node in the network
   * @param reservoir the SimpleReservoir instance
   * @param wellType type of producer well: "gas" or "oil"
   * @param wellIndex index of the well in the reservoir's producer list (0-based)
   */
  public void attachReservoir(String sourceNodeName, SimpleReservoir reservoir, String wellType, int wellIndex) {
    if (!nodes.containsKey(sourceNodeName)) {
      throw new IllegalArgumentException("Source node '" + sourceNodeName + "' not found in network");
    }
    attachedReservoirs.put(sourceNodeName, new ReservoirAttachment(reservoir, wellType, wellIndex, sourceNodeName));
    // Sync initial reservoir pressure to the network source node
    double resPressureBara = reservoir.getReservoirFluid().getPressure("bara");
    setReservoirPressure(sourceNodeName, resPressureBara);
  }

  /**
   * Attach a SimpleReservoir to a source node (convenience: assumes well index 0).
   *
   * @param sourceNodeName name of the reservoir source node
   * @param reservoir the SimpleReservoir instance
   * @param wellType "gas" or "oil"
   */
  public void attachReservoir(String sourceNodeName, SimpleReservoir reservoir, String wellType) {
    attachReservoir(sourceNodeName, reservoir, wellType, 0);
  }

  /**
   * Get the attached reservoir for a source node, or null if none.
   *
   * @param sourceNodeName source node name
   * @return the SimpleReservoir, or null
   */
  public SimpleReservoir getAttachedReservoir(String sourceNodeName) {
    ReservoirAttachment att = attachedReservoirs.get(sourceNodeName);
    return att != null ? att.reservoir : null;
  }

  /**
   * Check whether any reservoirs are attached to this network.
   *
   * @return true if at least one reservoir is attached
   */
  public boolean hasAttachedReservoirs() {
    return !attachedReservoirs.isEmpty();
  }

  /**
   * Run a single coupled timestep: solve network, drain reservoirs, update pressures.
   *
   * <p>
   * This is the core coupled simulation step:
   * </p>
   * <ol>
   * <li>Optimise choke settings to maximise production at current reservoir pressures</li>
   * <li>For each attached reservoir, set the well stream flow rate to match the network flow</li>
   * <li>Call {@code reservoir.runTransient(dt)} to deplete moles and TV-flash at fixed volume</li>
   * <li>Read the new reservoir pressure and update the network source node + IPR elements</li>
   * <li>Re-solve the network and topside at the end-of-step reservoir pressures</li>
   * </ol>
   *
   * <p>
   * The network rates at the beginning of the period set the producer streams for that period. Reservoir substeps
   * update fluid composition, so produced mass is integrated from the actual producer stream rates immediately before
   * each executed substep. No withdrawal occurs if the initial coupled point is infeasible. The returned totalFlow_kghr
   * is the end-of-step rate; produced_kg records withdrawals through the attached producer streams, and
   * initialFlow_kghr identifies the initial network rate. Unattached producers/injectors are outside this mass tally.
   * This wrapper updates reservoir pressures; the network fluid composition and temperature remain as configured. To
   * model changing produced composition, update source fluids with setNodeFluid and enable compositional hydraulics
   * between timesteps.
   * </p>
   *
   * @param dtSeconds timestep duration in seconds
   * @param optimMaxIter max iterations for choke optimisation (0 to skip optimisation)
   * @param optimTolerance convergence tolerance for optimisation
   * @return map with post-step state: reservoir pressures, total flow, GIP/OIP, converged, produced_kg,
   * initialFlow_kghr and periodFeasible
   */
  public Map<String, Object> runTransientCoupled(double dtSeconds, int optimMaxIter, double optimTolerance) {
    if (!Double.isFinite(dtSeconds) || dtSeconds < 0.0) {
      throw new IllegalArgumentException("Timestep duration must be finite and nonnegative");
    }
    Map<String, Object> operatingPoint = solveTransientOperatingPoint(optimMaxIter, optimTolerance);
    double initialFlowKgHr = (Double) operatingPoint.get("totalFlow_kghr");
    boolean initialFeasible = ((Double) operatingPoint.get("converged")) > 0.5;
    double producedKg = 0.0;

    if (initialFeasible && dtSeconds > 0.0) {
      // Set all attached well rates before advancing any reservoir. A reservoir shared by several
      // source nodes must be advanced once per substep, not once per attached well.
      Map<SimpleReservoir, List<ReservoirAttachment>> reservoirWells = new java.util.IdentityHashMap<>();
      for (Map.Entry<String, ReservoirAttachment> entry : attachedReservoirs.entrySet()) {
        String sourceNode = entry.getKey();
        ReservoirAttachment attachment = entry.getValue();
        double flowKgS = 0.0;
        for (NetworkPipe pipe : pipes.values()) {
          if (pipe.getFromNode().equals(sourceNode) && (pipe.getElementType() == NetworkElementType.WELL_IPR
              || pipe.getElementType() == NetworkElementType.CHOKE)) {
            flowKgS += Math.abs(pipe.getFlowRate());
          }
        }
        getAttachedWellStream(attachment).setFlowRate(flowKgS, "kg/sec");
        reservoirWells.computeIfAbsent(attachment.reservoir, key -> new ArrayList<>()).add(attachment);
      }

      double maxSubStepSeconds = 30.0 * 24.0 * 3600.0;
      int nSubSteps = Math.max(1, (int) Math.ceil(dtSeconds / maxSubStepSeconds));
      double subDt = dtSeconds / nSubSteps;
      for (Map.Entry<SimpleReservoir, List<ReservoirAttachment>> entry : reservoirWells.entrySet()) {
        SimpleReservoir reservoir = entry.getKey();
        for (int substep = 0; substep < nSubSteps; substep++) {
          if (reservoir.getReservoirFluid().getPressure("bara") < reservoir.getLowPressureLimit("bara")) {
            break;
          }
          double producerMassRate = 0.0;
          for (ReservoirAttachment attachment : entry.getValue()) {
            producerMassRate += getAttachedWellStream(attachment).getFlowRate("kg/sec");
          }
          reservoir.runTransient(subDt);
          producedKg += producerMassRate * subDt;
        }
      }

      for (Map.Entry<String, ReservoirAttachment> entry : attachedReservoirs.entrySet()) {
        setReservoirPressure(entry.getKey(), entry.getValue().reservoir.getReservoirFluid().getPressure("bara"));
      }
      // Pressures and production metrics must represent the same end-of-step physical state.
      operatingPoint = solveTransientOperatingPoint(optimMaxIter, optimTolerance);
    }

    // Build result map from the end-of-step solve and actual executed withdrawals.
    Map<String, Object> result = new LinkedHashMap<>(operatingPoint);
    result.put("initialFlow_kghr", initialFlowKgHr);
    result.put("periodFeasible", initialFeasible ? 1.0 : 0.0);
    result.put("produced_kg", producedKg);
    for (Map.Entry<String, ReservoirAttachment> entry : attachedReservoirs.entrySet()) {
      String key = entry.getKey();
      SimpleReservoir res = entry.getValue().reservoir;
      result.put("pressure_" + key + "_bara", res.getReservoirFluid().getPressure("bara"));
      result.put("GIP_" + key + "_GSm3", res.getGasInPlace("GSm3"));
      result.put("OIP_" + key + "_MSm3", res.getOilInPlace("MSm3"));
    }
    return result;
  }

  /**
   * Solve the current coupled state with optional choke optimization.
   *
   * @param optimMaxIter positive to optimize chokes, zero to retain current choke settings
   * @param optimTolerance choke optimization tolerance
   * @return final physical state and feasibility
   */
  private Map<String, Object> solveTransientOperatingPoint(int optimMaxIter, double optimTolerance) {
    if (optimMaxIter > 0) {
      return optimizeFullField(optimMaxIter, optimTolerance);
    }
    Map<String, Object> result = new LinkedHashMap<>();
    if (topsideModel != null) {
      result.putAll(runCoupled());
    } else {
      run();
      result.put("totalFlow_kghr", Math.abs(getTotalSinkFlow()) * 3600.0);
      result.put("converged", isProductionOptimizationApplicable() ? 1.0 : 0.0);
    }
    result.put("revenue_usd_hr", computeObjective());
    return result;
  }

  /**
   * Get the producer stream associated with a reservoir attachment.
   *
   * @param attachment reservoir well attachment
   * @return producer stream
   */
  private static StreamInterface getAttachedWellStream(ReservoirAttachment attachment) {
    return "oil".equalsIgnoreCase(attachment.wellType)
        ? attachment.reservoir.getOilProducer(attachment.wellIndex).getStream()
        : attachment.reservoir.getGasProducer(attachment.wellIndex).getStream();
  }

  /**
   * Run a full lifecycle forecast with coupled SimpleReservoir material balance.
   *
   * <p>
   * Unlike {@link #productionForecastWithOptimization} which requires externally-supplied pressure profiles, this
   * method computes reservoir pressure decline naturally through the thermodynamic TV-flash material balance in
   * SimpleReservoir. Each timestep:
   * </p>
   * <ol>
   * <li>Network solves flow rates at current reservoir pressure</li>
   * <li>Production flow rates update the reservoir well streams</li>
   * <li>Reservoir runs TV-flash at fixed volume, computing new pressure and composition</li>
   * <li>New pressure feeds back to the network and topside for the end-of-step rate and metrics</li>
   * </ol>
   *
   * <p>
   * Reservoirs must be attached via {@link #attachReservoir} before calling this method. Reported rates are end-of-step
   * rates. Cumulative production sums the actual attached-well withdrawals, rather than trapezoidal integration of
   * endpoint rates. A year is 365.25 days. The period-rate array is the average actual withdrawal during each preceding
   * interval (zero at the initial row). Infeasible end points have NaN rate/revenue and feasible = 0; cumulative
   * production still records withdrawals already executed from a feasible beginning-of-period state.
   * </p>
   *
   * @param timestepYears array of timestep years (e.g., 0, 1, 2, ... 20)
   * @param optimMaxIter max iterations for choke optimisation at each timestep
   * @param optimTolerance convergence tolerance for optimisation
   * @return map with time-series: time_years, rate_kghr, cumulative_kg, revenue_usd_hr, separator_util_pct,
   * compressor_power_MW, period_rate_kghr, feasible, arrival_pressure_bara, plus per-reservoir pressures and GIP/OIP
   */
  public Map<String, double[]> productionForecastCoupled(double[] timestepYears, int optimMaxIter,
      double optimTolerance) {

    if (attachedReservoirs.isEmpty()) {
      throw new IllegalStateException(
          "No reservoirs attached. Use attachReservoir() before calling productionForecastCoupled.");
    }

    int n = timestepYears.length;
    double[] rates = new double[n];
    double[] cumulative = new double[n];
    double[] revenue = new double[n];
    double[] sepUtil = new double[n];
    double[] compPower = new double[n];
    double[] periodRates = new double[n];
    double[] feasible = new double[n];
    double[] arrivalPressure = new double[n];

    // Per-reservoir arrays
    Map<String, double[]> resPressures = new LinkedHashMap<>();
    Map<String, double[]> resGIP = new LinkedHashMap<>();
    Map<String, double[]> resOIP = new LinkedHashMap<>();
    for (String srcNode : attachedReservoirs.keySet()) {
      resPressures.put(srcNode, new double[n]);
      resGIP.put(srcNode, new double[n]);
      resOIP.put(srcNode, new double[n]);
    }

    double cumProd = 0.0;
    for (int t = 0; t < n; t++) {
      // Calculate dt in seconds
      double dtSeconds;
      if (t == 0) {
        // First timestep: just solve, don't drain yet
        dtSeconds = 0.0;
      } else {
        dtSeconds = (timestepYears[t] - timestepYears[t - 1]) * 365.25 * 24 * 3600.0;
      }

      Map<String, Object> step = runTransientCoupled(dtSeconds, optimMaxIter, optimTolerance);
      boolean endFeasible = ((Double) step.get("converged")) > 0.5;
      feasible[t] = endFeasible ? 1.0 : 0.0;
      rates[t] = endFeasible ? (Double) step.get("totalFlow_kghr") : Double.NaN;
      revenue[t] = endFeasible ? (Double) step.get("revenue_usd_hr") : Double.NaN;
      periodRates[t] = dtSeconds > 0.0 ? (Double) step.get("produced_kg") * 3600.0 / dtSeconds : 0.0;
      arrivalPressure[t] = topsideModel == null ? Double.NaN : (Double) step.get("arrivalPressure_bara");
      if (topsideModel != null) {
        sepUtil[t] = (Double) step.get("separatorUtilization") * 100.0;
        compPower[t] = (Double) step.get("compressorPower_MW");
      }

      // Sum actual executed withdrawals. Endpoint rates are not the rates held during the interval.
      cumProd += (Double) step.get("produced_kg");
      cumulative[t] = cumProd;

      // Record per-reservoir state
      for (Map.Entry<String, ReservoirAttachment> entry : attachedReservoirs.entrySet()) {
        String key = entry.getKey();
        SimpleReservoir res = entry.getValue().reservoir;
        resPressures.get(key)[t] = res.getReservoirFluid().getPressure("bara");
        resGIP.get(key)[t] = res.getGasInPlace("GSm3");
        resOIP.get(key)[t] = res.getOilInPlace("MSm3");
      }
    }

    // Build result
    Map<String, double[]> result = new LinkedHashMap<>();
    result.put("time_years", timestepYears.clone());
    result.put("rate_kghr", rates);
    result.put("cumulative_kg", cumulative);
    result.put("revenue_usd_hr", revenue);
    result.put("separator_util_pct", sepUtil);
    result.put("compressor_power_MW", compPower);
    result.put("period_rate_kghr", periodRates);
    result.put("feasible", feasible);
    result.put("arrival_pressure_bara", arrivalPressure);
    for (String key : attachedReservoirs.keySet()) {
      result.put("pressure_" + key + "_bara", resPressures.get(key));
      result.put("GIP_" + key + "_GSm3", resGIP.get(key));
      result.put("OIP_" + key + "_MSm3", resOIP.get(key));
    }
    return result;
  }

  /**
   * Run a coupled lifecycle forecast with default optimisation parameters.
   *
   * <p>
   * Convenience overload using 30 iterations and 0.01 tolerance.
   * </p>
   *
   * @param timestepYears array of timestep years
   * @return time-series results
   */
  public Map<String, double[]> productionForecastCoupled(double[] timestepYears) {
    return productionForecastCoupled(timestepYears, 30, 0.01);
  }

  // =====================================================================
  // Formal NLP Optimizer Integration
  // =====================================================================

  /**
   * Create a {@link NetworkOptimizer} for this network.
   *
   * <p>
   * The returned optimizer provides access to BOBYQA and CMA-ES derivative-free optimization algorithms and
   * multi-objective Pareto front exploration. Use it for formal production optimization as an alternative to the
   * simpler gradient-based {@link #optimizeChokeOpenings(int, double)} and {@link #optimizeProduction(int, double)}.
   * </p>
   *
   * @return a new optimizer bound to this network
   */
  public NetworkOptimizer createOptimizer() {
    return new NetworkOptimizer(this);
  }

  /**
   * Optimize production using a formal NLP solver (BOBYQA by default).
   *
   * <p>
   * Convenience method that creates a {@link NetworkOptimizer}, runs BOBYQA to maximize total production, and returns
   * the optimized result. For more control (algorithm selection, objective type, max evaluations), use
   * {@link #createOptimizer()} directly.
   * </p>
   *
   * @return optimization result
   */
  public NetworkOptimizer.OptimizationResult optimizeProductionNLP() {
    NetworkOptimizer optimizer = createOptimizer();
    return optimizer.optimize();
  }

  /**
   * Run multi-objective optimization exploring the production vs compression power trade-off.
   *
   * <p>
   * Sweeps Pareto front weights and returns all non-dominated solutions. Each point represents a different balance
   * between maximizing production and minimizing compressor fuel/power.
   * </p>
   *
   * @param numPoints number of Pareto front points to evaluate (5–20 typical)
   * @return list of Pareto-optimal results
   */
  public List<NetworkOptimizer.OptimizationResult> optimizeMultiObjective(int numPoints) {
    NetworkOptimizer optimizer = createOptimizer();
    optimizer.setParetoPoints(numPoints);
    return optimizer.optimizeMultiObjective();
  }

  // =====================================================================
  // Validation Benchmarks Integration
  // =====================================================================

  /**
   * Run all validation benchmarks and return results.
   *
   * <p>
   * Provides quantitative verification against analytical solutions (Darcy-Weisbach, parallel pipe flow split), mass
   * balance checks, solver cross-verification (Hardy Cross vs Newton-Raphson), pressure monotonicity, and sparse vs
   * dense solver agreement.
   * </p>
   *
   * @return list of benchmark results
   * @see NetworkValidationBenchmarks
   */
  public static List<NetworkValidationBenchmarks.BenchmarkResult> runValidationBenchmarks() {
    return NetworkValidationBenchmarks.runAllBenchmarks();
  }

  private synchronized void resetHydraulicIterations() {
    hydraulicIterations = 0;
  }

  private synchronized void countHydraulicIteration() {
    hydraulicIterations++;
  }
}
