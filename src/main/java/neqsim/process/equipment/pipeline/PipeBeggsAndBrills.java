package neqsim.process.equipment.pipeline;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import com.google.gson.GsonBuilder;
import neqsim.process.electricaldesign.pipeline.PipelineElectricalDesign;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.util.heattransfer.BarePipeSurfaceTemperature;
import neqsim.process.util.monitor.PipeBeggsBrillsResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Pipeline simulation using Beggs and Brill empirical correlations for multiphase flow.
 *
 * <p>
 * This class implements the Beggs and Brill (1973) correlation for pressure drop and liquid holdup prediction in
 * multiphase pipeline flow. It supports both single-phase and multiphase (gas-liquid) flow in horizontal, inclined, and
 * vertical pipes.
 * </p>
 *
 * <h2>Reference</h2>
 * <p>
 * Beggs, H.D. and Brill, J.P., "A Study of Two-Phase Flow in Inclined Pipes", Journal of Petroleum Technology, May
 * 1973, pp. 607-617. SPE-4007-PA.
 * </p>
 *
 * <h2>Calculation Modes</h2>
 * <p>
 * The pipeline supports two primary calculation modes via {@link CalculationMode}:
 * </p>
 * <ul>
 * <li><b>CALCULATE_OUTLET_PRESSURE</b> (default) - Given inlet conditions and flow rate, calculate the outlet
 * pressure</li>
 * <li><b>CALCULATE_FLOW_RATE</b> - Given inlet and outlet pressures, calculate the flow rate using iterative
 * methods</li>
 * </ul>
 *
 * <h2>Flow Regime Determination</h2>
 * <p>
 * The Beggs and Brill correlation classifies flow into four regimes based on the Froude number (Fr) and input liquid
 * volume fraction (λL):
 * </p>
 * <ul>
 * <li><b>SEGREGATED</b> - Stratified, wavy, or annular flow where phases are separated</li>
 * <li><b>INTERMITTENT</b> - Plug or slug flow with alternating liquid slugs and gas pockets</li>
 * <li><b>DISTRIBUTED</b> - Bubble or mist flow where one phase is dispersed in the other</li>
 * <li><b>TRANSITION</b> - Flow in transition zone between segregated and intermittent</li>
 * <li><b>SINGLE_PHASE</b> - Only gas or only liquid present</li>
 * </ul>
 * <p>
 * Flow regime boundaries are defined by correlations L1-L4:
 * </p>
 *
 * <pre>
 * L1 = 316 × λL^0.302
 * L2 = 0.0009252 × λL^(-2.4684)
 * L3 = 0.1 × λL^(-1.4516)
 * L4 = 0.5 × λL^(-6.738)
 * </pre>
 *
 * <h2>Pressure Drop Calculation</h2>
 * <p>
 * Total pressure drop consists of three components:
 * </p>
 *
 * <pre>
 * ΔP_total = ΔP_friction + ΔP_hydrostatic + ΔP_acceleration
 * </pre>
 * <p>
 * where:
 * </p>
 * <ul>
 * <li><b>Friction pressure drop</b> - Uses two-phase friction factor with slip correction</li>
 * <li><b>Hydrostatic pressure drop</b> - Based on mixture density and elevation change</li>
 * <li><b>Acceleration pressure drop</b> - Usually negligible, included in friction term</li>
 * </ul>
 *
 * <h3>Liquid Holdup Calculation</h3>
 * <p>
 * Liquid holdup (EL) is calculated based on flow regime:
 * </p>
 * <ul>
 * <li><b>Segregated:</b> EL = 0.98 × λL^0.4846 / Fr^0.0868</li>
 * <li><b>Intermittent:</b> EL = 0.845 × λL^0.5351 / Fr^0.0173</li>
 * <li><b>Distributed:</b> EL = 1.065 × λL^0.5824 / Fr^0.0609</li>
 * </ul>
 * <p>
 * Inclination correction factor (Bθ) is applied for non-horizontal pipes.
 * </p>
 *
 * <h3>Friction Factor Calculation</h3>
 * <p>
 * The friction factor is calculated using:
 * </p>
 * <ul>
 * <li><b>Laminar (Re &lt; 2300):</b> f = 64/Re</li>
 * <li><b>Transition (2300-4000):</b> Linear interpolation</li>
 * <li><b>Turbulent (Re &gt; 4000):</b> Haaland equation</li>
 * </ul>
 * <p>
 * Two-phase friction factor: f_tp = f × exp(S), where S is a slip correction factor.
 * </p>
 *
 * <h2>Heat Transfer Modes</h2>
 * <p>
 * The pipeline supports five heat transfer calculation modes via {@link HeatTransferMode}:
 * </p>
 * <ul>
 * <li><b>ADIABATIC</b> - No heat transfer (Q=0). Temperature changes only from Joule-Thomson effect.</li>
 * <li><b>ISOTHERMAL</b> - Constant temperature along the pipe (outlet T = inlet T).</li>
 * <li><b>SPECIFIED_U</b> - Use a user-specified overall heat transfer coefficient (U-value).</li>
 * <li><b>ESTIMATED_INNER_H</b> - Calculate inner h from flow conditions using Gnielinski correlation for turbulent
 * flow, use as U.</li>
 * <li><b>DETAILED_U</b> - Calculate inner h from flow, then compute overall U including pipe wall conduction,
 * insulation (if present), and outer convection resistances.</li>
 * </ul>
 *
 * <h3>NTU-Effectiveness Method</h3>
 * <p>
 * Heat transfer is calculated using the analytical NTU (Number of Transfer Units) method:
 * </p>
 *
 * <pre>
 * NTU = U × A / (ṁ × Cp)
 * T_out = T_wall + (T_in - T_wall) × exp(-NTU)
 * </pre>
 * <p>
 * This provides an exact analytical solution for constant wall temperature boundary conditions.
 * </p>
 *
 * <h3>Inner Heat Transfer Coefficient</h3>
 * <p>
 * For ESTIMATED_INNER_H and DETAILED_U modes, the inner convective heat transfer coefficient is calculated using:
 * </p>
 * <ul>
 * <li><b>Laminar flow (Re &lt; 2300)</b>: Nu = 3.66 (fully developed pipe flow)</li>
 * <li><b>Transition (2300 &lt; Re &lt; 3000)</b>: Linear interpolation</li>
 * <li><b>Turbulent flow (Re &gt; 3000)</b>: Gnielinski correlation: Nu = (f/8)(Re-1000)Pr / [1 +
 * 12.7(f/8)^0.5(Pr^(2/3)-1)]</li>
 * <li><b>Two-phase flow</b>: Shah/Martinelli enhancement factor applied</li>
 * </ul>
 *
 * <h3>Overall U-Value (DETAILED_U mode)</h3>
 * <p>
 * The overall heat transfer coefficient includes thermal resistances in series:
 * </p>
 *
 * <pre>
 * 1/U = 1/h_inner + R_wall + R_insulation + 1/h_outer
 *
 * R_wall = r_i × ln(r_o/r_i) / k_wall
 * R_insulation = r_i × ln(r_ins/r_o) / k_ins
 * </pre>
 * <p>
 * where:
 * </p>
 * <ul>
 * <li>h_inner = inner convective coefficient from flow calculation</li>
 * <li>R_wall = pipe wall conductive resistance (cylindrical geometry)</li>
 * <li>R_insulation = insulation layer resistance (if thickness &gt; 0)</li>
 * <li>h_outer = outer convective coefficient (e.g., seawater ~500 W/(m²·K))</li>
 * </ul>
 *
 * <h2>Energy Equation Components</h2>
 * <p>
 * The following effects influence outlet temperature:
 * </p>
 * <ul>
 * <li><b>Wall heat transfer</b> - Heat exchange with surroundings using NTU-effectiveness method</li>
 * <li><b>Joule-Thomson effect</b> - Temperature change due to gas expansion (cooling): ΔT_JT = -μ_JT × ΔP</li>
 * <li><b>Friction heating</b> - Viscous dissipation adding energy to the fluid: Q_friction = ΔP_friction × V̇</li>
 * </ul>
 *
 * <h3>Joule-Thomson Coefficient</h3>
 * <p>
 * The pressure-enthalpy flash captures the expansion response directly. Typical local coefficients:
 * </p>
 * <ul>
 * <li>Methane: ~4×10⁻⁶ K/Pa (0.4 K/bar)</li>
 * <li>Natural gas: 3-5×10⁻⁶ K/Pa</li>
 * <li>CO₂: ~10⁻⁵ K/Pa (1 K/bar)</li>
 * </ul>
 *
 * <h2>Usage Examples</h2>
 *
 * <h3>Example 1: Basic Horizontal Pipeline</h3>
 *
 * <pre>{@code
 * // Create fluid system
 * SystemInterface fluid = new SystemSrkEos(303.15, 50.0);
 * fluid.addComponent("methane", 0.9);
 * fluid.addComponent("ethane", 0.1);
 * fluid.setMixingRule("classic");
 *
 * // Create inlet stream
 * Stream inlet = new Stream("inlet", fluid);
 * inlet.setFlowRate(50000, "kg/hr");
 * inlet.run();
 *
 * // Create pipeline
 * PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipeline", inlet);
 * pipe.setDiameter(0.2032); // 8 inch
 * pipe.setLength(10000.0); // 10 km
 * pipe.setElevation(0.0); // horizontal
 * pipe.setNumberOfIncrements(20);
 * pipe.run();
 *
 * System.out.println("Pressure drop: " + pipe.getPressureDrop() + " bar");
 * System.out.println("Flow regime: " + pipe.getFlowRegime());
 * }</pre>
 *
 * <h3>Example 2: Pipeline with Heat Transfer</h3>
 *
 * <pre>{@code
 * // Hot fluid in cold environment
 * PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("subsea_pipe", hotStream);
 * pipe.setDiameter(0.1524); // 6 inch
 * pipe.setLength(5000.0); // 5 km
 * pipe.setElevation(0.0); // horizontal
 * pipe.setConstantSurfaceTemperature(5.0, "C"); // Sea temperature
 * pipe.setHeatTransferCoefficient(25.0); // W/(m²·K) - SPECIFIED_U mode
 * pipe.run();
 *
 * System.out.println("Inlet T: " + pipe.getInletStream().getTemperature("C") + " °C");
 * System.out.println("Outlet T: " + pipe.getOutletStream().getTemperature("C") + " °C");
 * }</pre>
 *
 * <h3>Example 3: Detailed U-Value with Insulation</h3>
 *
 * <pre>{@code
 * pipe.setConstantSurfaceTemperature(5.0, "C"); // Seawater
 * pipe.setOuterHeatTransferCoefficient(500.0); // Seawater forced convection
 * pipe.setPipeWallThermalConductivity(45.0); // Carbon steel
 * pipe.setInsulation(0.05, 0.04); // 50mm foam, k=0.04 W/(m·K)
 * pipe.setHeatTransferMode(HeatTransferMode.DETAILED_U);
 * pipe.run();
 * }</pre>
 *
 * <h3>Example 4: Inclined Pipeline (Riser)</h3>
 *
 * <pre>{@code
 * // Vertical riser
 * PipeBeggsAndBrills riser = new PipeBeggsAndBrills("riser", feedStream);
 * riser.setDiameter(0.1524); // 6 inch
 * riser.setLength(500.0); // 500 m length
 * riser.setElevation(500.0); // 500 m vertical rise
 * riser.setAngle(90.0); // Vertical
 * riser.run();
 *
 * System.out.println("Hydrostatic head: " + riser.getSegmentPressure(0)
 *     - riser.getSegmentPressure(riser.getNumberOfIncrements()) + " bar");
 * }</pre>
 *
 * <h3>Example 5: Adiabatic with Joule-Thomson Effect</h3>
 *
 * <pre>{@code
 * // High-pressure gas expansion
 * pipe.setHeatTransferMode(HeatTransferMode.ADIABATIC);
 * pipe.run();
 *
 * // For natural gas with ~20 bar pressure drop:
 * // Expected JT cooling: ~8-10 K
 * }</pre>
 *
 * <h3>Example 6: Calculate Flow Rate from Pressures</h3>
 *
 * <pre>{@code
 * pipe.setCalculationMode(CalculationMode.CALCULATE_FLOW_RATE);
 * pipe.setSpecifiedOutletPressure(40.0, "bara"); // Target outlet pressure
 * pipe.setMaxFlowIterations(50);
 * pipe.setFlowConvergenceTolerance(1e-4);
 * pipe.run();
 *
 * FlowSolveReport report = pipe.getFlowSolveReport();
 * // run() throws IllegalStateException on failure; inspect report before using a rated capacity.
 * double acceptedFlowKgPerHour = report.getCandidateFlowKgPerHour();
 * }</pre>
 *
 * <h2>Transient Simulation</h2>
 * <p>
 * {@code runTransient()} marches the pipe in time, but only after {@code setCalculateSteadyState(false)} - the flag
 * defaults to true, and while it is set the method simply repeats the steady-state solution and advances the clock.
 * </p>
 * <p>
 * The scheme is an advection-relaxation transport model, not a conservation-law solver. Each segment is relaxed towards
 * its upstream neighbour over the local fluid transit time, so a change at the inlet reaches the outlet with a
 * realistic delay and the steady-state pressure drop is recovered once the line has settled. Two consequences follow
 * and both matter when choosing a model:
 * </p>
 * <ul>
 * <li>The Beggs and Brill correlation itself is not used on this path. Friction reverts to single-phase Darcy-Weisbach
 * with the Haaland friction factor, so there is no flow regime, no liquid hold-up and no two-phase friction
 * multiplier.</li>
 * <li>There is no mass storage term. The class carries an inlet boundary condition only, so there is nothing to drive
 * line packing: the outlet mass flow follows the inlet rather than lagging it while the inventory changes. Pipeline
 * transients whose behaviour is dominated by stored inventory - line pack and drainage, shut-in, rate ramps on a long
 * gas line, blowdown - are outside what this model can represent.</li>
 * </ul>
 * <p>
 * Use it as a transport-delay element in a flowsheet. For inventory-driven transients use {@link TwoFluidPipe}, and for
 * pressure surge use {@link neqsim.process.equipment.pipeline.WaterHammerPipe}.
 * </p>
 *
 * <h2>Typical Parameter Values</h2>
 * <table border="1">
 * <caption>Typical Heat Transfer Coefficients</caption>
 * <tr>
 * <th>Environment</th>
 * <th>h [W/(m²·K)]</th>
 * </tr>
 * <tr>
 * <td>Still air (natural convection)</td>
 * <td>5-25</td>
 * </tr>
 * <tr>
 * <td>Forced air</td>
 * <td>25-250</td>
 * </tr>
 * <tr>
 * <td>Still water</td>
 * <td>100-500</td>
 * </tr>
 * <tr>
 * <td>Seawater (flowing)</td>
 * <td>500-1000</td>
 * </tr>
 * <tr>
 * <td>Buried in soil</td>
 * <td>1-5</td>
 * </tr>
 * </table>
 *
 * <table border="1">
 * <caption>Typical Thermal Conductivities</caption>
 * <tr>
 * <th>Material</th>
 * <th>k [W/(m·K)]</th>
 * </tr>
 * <tr>
 * <td>Carbon steel</td>
 * <td>45-50</td>
 * </tr>
 * <tr>
 * <td>Stainless steel</td>
 * <td>15-20</td>
 * </tr>
 * <tr>
 * <td>Mineral wool insulation</td>
 * <td>0.03-0.05</td>
 * </tr>
 * <tr>
 * <td>Polyurethane foam</td>
 * <td>0.02-0.03</td>
 * </tr>
 * <tr>
 * <td>Concrete coating</td>
 * <td>1.0-1.5</td>
 * </tr>
 * </table>
 *
 * <p>
 * The pipeline implements CapacityConstrainedEquipment (inherited from Pipeline) with constraints:
 * </p>
 * <ul>
 * <li>Velocity - SOFT limit based on erosional velocity</li>
 * <li>LOF (Likelihood of Failure) - SOFT limit for flow-induced vibration</li>
 * <li>FRMS - SOFT limit for flow-induced vibration intensity</li>
 * <li>Volume flow - DESIGN limit from mechanical design</li>
 * <li>Pressure drop - DESIGN limit</li>
 * </ul>
 *
 * @author Even Solbraa, Sviatoslav Eroshkin
 * @version $Id: $Id
 * @see Pipeline
 * @see HeatTransferMode
 * @see CalculationMode
 * @see FlowRegime
 */
public class PipeBeggsAndBrills extends Pipeline implements neqsim.process.design.AutoSizeable {
  private static final long serialVersionUID = 1001;

  private volatile int analyticalTemperatureFallbackCount;

  /**
   * Count increments using the analytical temperature estimate in the latest forward profile.
   *
   * @return number of increments for which PH closure was not used
   */
  public int getAnalyticalTemperatureFallbackCount() {
    return analyticalTemperatureFallbackCount;
  }

  /**
   * Restore the uncalibrated defaults for serialized pipes created before calibration was introduced.
   *
   * @param stream serialized object input
   * @throws IOException if the object cannot be read
   * @throws ClassNotFoundException if a serialized class cannot be resolved
   */
  private void readObject(ObjectInputStream stream) throws IOException, ClassNotFoundException {
    stream.defaultReadObject();
    if (holdupCorrection == null) {
      holdupCorrection = HoldupCorrection.NONE;
    }
    if (holdupMultiplier == 0.0) {
      holdupMultiplier = 1.0;
    }
    if (frictionMultiplier == 0.0) {
      frictionMultiplier = 1.0;
    }
  }

  /** Flow regimes available in Beggs and Brill correlations. */
  public enum FlowRegime {
    SEGREGATED, INTERMITTENT, DISTRIBUTED, TRANSITION, SINGLE_PHASE, UNKNOWN
  }

  /** Calculation modes for pipeline simulation. */
  public enum CalculationMode {
    /** Calculate outlet pressure from inlet conditions and flow rate (default). */
    CALCULATE_OUTLET_PRESSURE,
    /** Calculate flow rate from inlet and specified outlet pressure. */
    CALCULATE_FLOW_RATE,
    /**
     * Calculate the inlet pressure required to deliver a specified outlet pressure at the given flow rate.
     *
     * <p>
     * This is the tie-back question: a host imposes an arrival pressure and the reservoir has to supply whatever inlet
     * pressure that demands. The forward model marches from a fixed inlet, so the inlet is bisected until the computed
     * outlet matches {@link #setOutletPressure(double, String)}.
     * </p>
     */
    CALCULATE_INLET_PRESSURE
  }

  /**
   * Heat transfer calculation modes for pipeline thermal modeling.
   *
   * <p>
   * Controls how temperature changes along the pipeline are calculated:
   * <ul>
   * <li>ADIABATIC: No heat transfer (Q=0), temperature changes only due to Joule-Thomson effect</li>
   * <li>ISOTHERMAL: Constant temperature along the pipe (outlet T = inlet T)</li>
   * <li>SPECIFIED_U: Use a user-specified overall heat transfer coefficient (U-value)</li>
   * <li>ESTIMATED_INNER_H: Calculate inner h from flow (Gnielinski correlation), use as U</li>
   * <li>DETAILED_U: Calculate inner h from flow, then compute overall U including pipe wall, insulation, and outer
   * convection resistances</li>
   * </ul>
   */
  public enum HeatTransferMode {
    /**
     * No heat transfer - adiabatic pipe. Temperature changes only from Joule-Thomson effect.
     */
    ADIABATIC,
    /** Constant temperature along the pipe - isothermal operation. */
    ISOTHERMAL,
    /** Use a user-specified overall heat transfer coefficient. */
    SPECIFIED_U,
    /**
     * Calculate inner h from flow conditions (Gnielinski correlation), use as U.
     */
    ESTIMATED_INNER_H,
    /**
     * Calculate detailed overall U-value including inner convection, pipe wall conduction, insulation (if present), and
     * outer convection.
     */
    DETAILED_U
  }

  int iteration;

  private double nominalDiameter;

  private Boolean PipeSpecSet = false;

  // Inlet pressure of the pipeline (initialization)
  private double inletPressure = Double.NaN;

  private double totalPressureDrop = 0;

  // Outlet properties initialization [K] and [bar]
  protected double temperatureOut = 270;
  protected double pressureOut = 0.0;

  // Calculation mode and specified outlet pressure
  private CalculationMode calculationMode = CalculationMode.CALCULATE_OUTLET_PRESSURE;
  private double specifiedOutletPressure = Double.NaN;

  /** Inlet pressure found by {@link CalculationMode#CALCULATE_INLET_PRESSURE}, in bara. */
  private double solvedInletPressure = Double.NaN;
  private String specifiedOutletPressureUnit = "bara";
  private int maxFlowIterations = 50;
  private FlowSolveReport flowSolveReport;

  /**
   * Returns the last flow solve evidence, or null before a solve or after a forward run.
   *
   * @return immutable report; inspect isConverged before using a capacity
   */
  public FlowSolveReport getFlowSolveReport() {
    return flowSolveReport;
  }

  /**
   * Hydraulic-domain failure used to bound the flow solve. Retains the public invalid-output cause so process candidate
   * evaluators can recognize an infeasible pressure in forward mode.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static class HydraulicDomainException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    /**
     * Creates a pressure-domain failure.
     *
     * @param pressure rejected pressure in bara
     */
    HydraulicDomainException(double pressure) {
      super("Non-positive pipeline pressure: " + pressure + " bara",
          new neqsim.util.exception.InvalidOutputException("PipeBeggsAndBrills", "run: calcOutletPressure",
              "pressure out", pressure < 0 ? "- Outlet pressure is negative" + pressure : "- Outlet pressure is zero"));
    }
  }

  /**
   * Non-finite forward output must never be used as a bracket.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static class NonFinitePressureException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    /** Creates a non-finite output failure. */
    NonFinitePressureException() {
      super("Non-finite pipeline outlet pressure");
    }
  }

  private double flowConvergenceTolerance = 1e-4;

  // Unit for maximum flow
  String maxflowunit = "kg/hr";

  /**
   * Lower bound applied to the Baker-Swerdloff gas-liquid surface tension, in dynes/cm. The correlation is an
   * extrapolation above roughly 4000 psi and for very light liquids, where it returns zero or negative values that are
   * not physical.
   */
  private static final double MINIMUM_SURFACE_TENSION_DYNE_CM = 1.0;

  // Inside diameter of the pipe [m]
  private double insideDiameter = Double.NaN;

  // Thickness diameter of the pipe [m]
  private double pipeThickness = Double.NaN;

  // Roughness of the pipe wall [m]
  private double pipeWallRoughness = 1e-5;

  // Flag to run isothermal calculations
  private boolean runIsothermal = true;

  // Flow pattern of the fluid in the pipe
  private FlowRegime regime;

  // Volume fraction of liquid in the input mixture
  private double inputVolumeFractionLiquid;

  // Froude number of the mixture
  private double mixtureFroudeNumber;

  // Specification of the pipe
  private String pipeSpecification = "LD201";

  // Ref. Beggs and Brills
  private double A;

  // Area of the pipe [m2]
  private double area;

  // Superficial gas velocity in the pipe [m/s]
  private double supGasVel;

  // Superficial liquid velocity in the pipe [m/s]
  private double supLiquidVel;

  // Density of the mixture [kg/m3]
  private double mixtureDensity;

  // Hydrostatic pressure drop in the pipe [bar]
  private double hydrostaticPressureDrop;

  // Holdup ref. Beggs and Brills
  private double El = 0;

  /** Inclined-flow holdup correction applied on top of the Beggs and Brill correlation. */
  private volatile HoldupCorrection holdupCorrection = HoldupCorrection.NONE;

  /** Calibration multiplier on the liquid holdup (1.0 = correlation as published). */
  private volatile double holdupMultiplier = 1.0;

  /** Calibration multiplier on the two-phase friction pressure loss (1.0 = correlation as published). */
  private volatile double frictionMultiplier = 1.0;

  // Superficial mixture velocity in the pipe [m/s]
  private double supMixVel;

  // Frictional pressure loss in the pipe [bar]
  private double frictionPressureLoss;

  // Total pressure drop in the pipe [bar]
  private double pressureDrop;

  // Number of pipe increments for calculations
  private int numberOfIncrements = 5;

  PipelineElectricalDesign pipelineElectricalDesign;

  // Length of the pipe [m]
  private double totalLength = Double.NaN;

  // Elevation of the pipe [m]
  private double totalElevation = Double.NaN;

  // Angle of the pipe [degrees]
  private double angle = Double.NaN;

  /** Ensures the lean-gas holdup warning is logged once per pipe instance. */
  private transient boolean leanGasWarningLogged = false;
  // Density of the liquid in the mixture in case of water and oil phases present
  // together
  private double mixtureLiquidDensity;

  // Viscosity of the liquid in the mixture in case of water and oil phases
  // present together
  private double mixtureLiquidViscosity;

  // Mass fraction of oil in the mixture in case of water and oil phases present
  // together
  private double mixtureOilMassFraction;

  // Volume fraction of oil in the mixture in case of water and oil phases present
  // together
  private double mixtureOilVolumeFraction;

  private double cumulativeLength;

  private double cumulativeElevation;

  // For segment calculation
  double length;
  double elevation;

  // Results initialization (for each segment)

  private List<Double> pressureProfile;
  private List<Double> temperatureProfile;
  private List<Double> pressureDropProfile;
  private List<FlowRegime> flowRegimeProfile;

  private List<Double> liquidSuperficialVelocityProfile;
  private List<Double> gasSuperficialVelocityProfile;
  private List<Double> mixtureSuperficialVelocityProfile;

  private List<Double> mixtureViscosityProfile;
  private List<Double> mixtureDensityProfile;
  private List<Double> liquidDensityProfile;

  private List<Double> liquidHoldupProfile;
  private List<Double> mixtureReynoldsNumber;

  private List<Double> lengthProfile;
  private List<Double> elevationProfile;
  private List<Integer> incrementsProfile;

  private boolean transientInitialized = false;
  private List<Double> transientPressureProfile;
  private List<Double> transientTemperatureProfile;
  private List<Double> transientMassFlowProfile;
  private List<Double> transientVelocityProfile;
  private List<Double> transientDensityProfile;
  private double segmentLengthMeters = Double.NaN;
  private double crossSectionArea = Double.NaN;

  private static final double MIN_TRANSIT_VELOCITY = 1.0e-3;
  private static final double MIN_DENSITY = 1.0e-6;

  /** Upper no-slip liquid volume fraction for the smooth dry-gas friction extension. */
  private static final double TRACE_LIQUID_VOLUME_FRACTION = 1.0e-6;

  /** Flag indicating if pipeline has been auto-sized. */
  private boolean autoSized = false;

  // Flag to run isothermal calculations
  private boolean runAdiabatic = true;
  private volatile boolean runConstantSurfaceTemperature = false;

  private volatile double constantSurfaceTemperature = 288.15;

  /**
   * Formation (geothermal) temperature gradient in K/m. When set to a positive value, the surface temperature varies
   * with depth along the pipe: T_surface(depth) = surfaceTemperatureAtInlet + gradient * depth. For injection wells
   * (negative elevation), depth increases downward. For production wells or risers, depth decreases upward.
   */
  private double formationTemperatureGradient = 0.0;

  /**
   * Surface (formation) temperature at the inlet of the pipe in Kelvin. Used together with
   * {@link #formationTemperatureGradient} to compute a depth-dependent boundary temperature.
   */
  private double surfaceTemperatureAtInlet = Double.NaN;

  private double heatTransferCoefficient;

  private HeatTransferMode heatTransferMode = HeatTransferMode.ESTIMATED_INNER_H;

  // Retained for serialized configurations and bean accessors.
  private boolean includeJouleThomsonEffect = false;

  // Friction heating parameters for viscous dissipation
  // When enabled, friction pressure losses are converted to thermal energy in the
  // fluid
  private boolean includeFrictionHeating = false;

  /**
   * Direct electrical heating (DEH) power delivered to the fluid per metre of pipe, in W/m. Zero means no DEH.
   */
  private double directElectricalHeatingPowerPerMeter = 0.0;

  // Heat transfer parameters
  double Tmi; // medium temperature
  double Tmo; // outlet temperature
  double Ts; // wall temperature
  double error; // error in heat transfer
  double iterationT; // iteration in heat transfer
  double dTlm; // log mean temperature difference
  double cp; // heat capacity
  double q1; // heat transfer
  double q2;
  double ReNoSlip;
  double S = 0;
  double rhoNoSlip = 0;
  double muNoSlip = 0;
  double thermalConductivity;
  double Pr; // Prandtl number
  double frictionFactor;
  double frictionTwoPhase;
  double Nu;
  double criticalPressure;
  double hmax;
  double X;

  // Overall heat transfer coefficient parameters
  private double outerHeatTransferCoefficient = Double.NaN; // W/(m²·K) - external convection
  private double pipeWallThermalConductivity = 45.0; // W/(m·K) - default carbon steel
  private double insulationThickness = 0.0; // m - insulation thickness
  private double insulationThermalConductivity = 0.04; // W/(m·K) - default mineral wool

  /**
   * Constructor for PipeBeggsAndBrills.
   *
   * @param name name of pipe
   */
  public PipeBeggsAndBrills(String name) {
    super(name);
  }

  /**
   * Constructor for PipeBeggsAndBrills.
   *
   * @param name name of pipe
   * @param inStream input stream
   */
  public PipeBeggsAndBrills(String name, StreamInterface inStream) {
    super(name, inStream);
  }

  /** {@inheritDoc} */
  @Override
  public PipelineElectricalDesign getElectricalDesign() {
    if (pipelineElectricalDesign == null) {
      initElectricalDesign();
    }
    return pipelineElectricalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initElectricalDesign() {
    pipelineElectricalDesign = new PipelineElectricalDesign(this);
  }

  /**
   * Select a populated pipe-size/specification cell from {@code PIPEDATA.csv}.
   *
   * <p>
   * Blank cells mean that the specification is unavailable for that nominal size. Invalid or unavailable selections
   * leave all previously configured geometry unchanged.
   * </p>
   *
   * @param nominalDiameter nominal pipe size in inches
   * @param pipeSec specification column name, for example {@code LD201}
   * @throws IllegalArgumentException if the size/specification is invalid or unavailable
   * @throws IllegalStateException if the database cannot be read or contains invalid dimensions
   */
  @Override
  public void setPipeSpecification(double nominalDiameter, String pipeSec) {
    if (!Double.isFinite(nominalDiameter) || nominalDiameter <= 0.0) {
      throw new IllegalArgumentException("Nominal pipe diameter must be finite and positive: " + nominalDiameter);
    }
    if (pipeSec == null || pipeSec.trim().isEmpty()) {
      throw new IllegalArgumentException("Pipe specification must be provided for nominal diameter " + nominalDiameter);
    }
    String selectedSpecification = pipeSec.trim();
    String selection = selectedSpecification + " at nominal diameter " + nominalDiameter + " inch";
    try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase();
        java.sql.ResultSet dataSet = database
            .getResultSet("SELECT * FROM pipedata where Size='" + nominalDiameter + "'")) {
      java.sql.ResultSetMetaData metadata = dataSet.getMetaData();
      boolean knownSpecification = false;
      for (int column = 1; column <= metadata.getColumnCount(); column++) {
        String columnName = metadata.getColumnLabel(column);
        if (!"ID".equalsIgnoreCase(columnName) && !"Size".equalsIgnoreCase(columnName)
            && !"OD".equalsIgnoreCase(columnName) && selectedSpecification.equalsIgnoreCase(columnName)) {
          selectedSpecification = columnName;
          knownSpecification = true;
          break;
        }
      }
      if (!knownSpecification) {
        throw new IllegalArgumentException("Unknown pipe specification " + selection);
      }
      if (!dataSet.next()) {
        throw new IllegalArgumentException("No pipe data for " + selection);
      }
      String wallValue = dataSet.getString(selectedSpecification);
      if (wallValue == null || wallValue.trim().isEmpty()) {
        throw new IllegalArgumentException("Pipe specification is not available: " + selection);
      }
      double selectedWall = Double.parseDouble(wallValue.trim()) / 1000.0;
      double selectedOD = dataSet.getDouble("OD") / 1000.0;
      if (dataSet.wasNull() || !Double.isFinite(selectedWall) || !Double.isFinite(selectedOD) || selectedWall <= 0.0
          || selectedOD <= 2.0 * selectedWall) {
        throw new IllegalStateException("Invalid pipe dimensions for " + selection);
      }
      this.pipeSpecification = selectedSpecification;
      this.nominalDiameter = nominalDiameter;
      this.pipeThickness = selectedWall;
      this.insideDiameter = selectedOD - 2.0 * selectedWall;
      this.PipeSpecSet = true;
    } catch (NumberFormatException e) {
      throw new IllegalStateException("Invalid pipe dimensions for " + selection, e);
    } catch (SQLException e) {
      throw new IllegalStateException("Cannot load pipe specification " + selection, e);
    } catch (RuntimeException e) {
      if (e instanceof IllegalArgumentException || e instanceof IllegalStateException) {
        throw e;
      }
      throw new IllegalStateException("Cannot load pipe specification " + selection, e);
    }
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return outStream.getThermoSystem();
  }

  /** {@inheritDoc} */
  @Override
  public void setElevation(double elevation) {
    this.totalElevation = elevation;
  }

  /** {@inheritDoc} */
  @Override
  public void setLength(double length) {
    this.totalLength = length;
  }

  /** {@inheritDoc} */
  @Override
  public void setDiameter(double diameter) {
    insideDiameter = diameter;
  }

  /**
   * setThickness.
   *
   * @param pipeThickness the thickness to set
   */
  public void setThickness(double pipeThickness) {
    this.pipeThickness = pipeThickness;
  }

  /**
   * getThickness.
   *
   * @return a double
   */
  public double getThickness() {
    return this.pipeThickness;
  }

  /**
   * Calculates the local external steel temperature of this bare, horizontal pipe in air. Geometry and steel
   * conductivity come from this equipment; the local bulk-fluid temperature and fluid-side film coefficient must be
   * supplied for the location being assessed. This independent screening calculation does not change the pipeline's
   * heat-transfer mode or simulate the axial temperature profile.
   *
   * @param localFluidTemperatureK local bulk-fluid temperature in K
   * @param ambientTemperatureK air and radiative-surroundings temperature in K
   * @param innerFilmWPerM2K local fluid-side film coefficient in W/(m2 K)
   * @param windSpeedMPerS perpendicular wind speed in m/s
   * @param emissivity exposed steel emissivity in [0, 1]
   * @return the local thermal balance and outer steel temperature in K
   */
  public BarePipeSurfaceTemperature.Result calculateBarePipeSurfaceTemperature(double localFluidTemperatureK,
      double ambientTemperatureK, double innerFilmWPerM2K, double windSpeedMPerS, double emissivity) {
    if (insulationThickness != 0.0) {
      throw new IllegalStateException("Bare-pipe calculation requires zero insulation thickness");
    }
    return BarePipeSurfaceTemperature.calculate(localFluidTemperatureK, ambientTemperatureK, insideDiameter,
        pipeThickness, pipeWallThermalConductivity, innerFilmWPerM2K, windSpeedMPerS, emissivity);
  }

  /**
   * Setter for the field <code>angle</code>.
   *
   * @param angle a double
   */
  @Override
  public void setAngle(double angle) {
    this.angle = angle;
  }

  /**
   * Setter for the field <code>pipeWallRoughness</code>.
   *
   * @param pipeWallRoughness pipe wall roughness in meters
   */
  @Override
  public void setPipeWallRoughness(double pipeWallRoughness) {
    this.pipeWallRoughness = pipeWallRoughness;
  }

  /**
   * Setter for the field <code>numberOfIncrements</code>.
   *
   * @param numberOfIncrements a int
   */
  @Override
  public void setNumberOfIncrements(int numberOfIncrements) {
    this.numberOfIncrements = numberOfIncrements;
  }

  /**
   * Sets whether to run isothermal calculations.
   *
   * @param runIsothermal a boolean
   * @deprecated Use {@link #setHeatTransferMode(HeatTransferMode)} with {@link HeatTransferMode#ISOTHERMAL} instead
   */
  @Deprecated
  public void setRunIsothermal(boolean runIsothermal) {
    this.runIsothermal = runIsothermal;
    if (runIsothermal) {
      this.heatTransferMode = HeatTransferMode.ISOTHERMAL;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setAmbientTemperature(double temperature) {
    super.setAmbientTemperature(temperature);
    constantSurfaceTemperature = temperature;
  }

  /**
   * Set the surrounding temperature used by the pipe energy balance.
   *
   * @param temperature ambient temperature
   * @param unit temperature unit (K, C, F or R)
   */
  public void setAmbientTemperature(double temperature, String unit) {
    setAmbientTemperature(neqsim.util.unit.TemperatureUnit.convert(temperature, unit, "K"));
  }

  /**
   * Set the overall heat transfer coefficient and select specified U.
   *
   * @param coefficient overall heat transfer coefficient
   * @param unit W/m2K or W/(m2 K)
   * @throws IllegalArgumentException for an unsupported unit
   */
  public void setHeatTransferCoefficient(double coefficient, String unit) {
    String key = unit.trim().replace("²", "2").replace(" ", "").replace("·", "");
    if (!"W/m2K".equals(key) && !"W/(m2K)".equals(key) && !"W/m2/K".equals(key)) {
      throw new IllegalArgumentException("Unsupported heat transfer coefficient unit: " + unit);
    }
    setHeatTransferCoefficient(coefficient);
  }

  /**
   * Setter for the field <code>constantSurfaceTemperature</code>.
   *
   * @param temperature a double
   * @param unit a {@link java.lang.String} object
   */
  public void setConstantSurfaceTemperature(double temperature, String unit) {
    if (unit.equals("K")) {
      this.constantSurfaceTemperature = temperature;
    } else if (unit.equals("C")) {
      this.constantSurfaceTemperature = temperature + 273.15;
    } else {
      throw new RuntimeException("unit not supported " + unit);
    }
    super.setConstantSurfaceTemperature(this.constantSurfaceTemperature);
    this.runIsothermal = false;
    this.runAdiabatic = false;
    this.runConstantSurfaceTemperature = true;
  }

  /**
   * Gets the constant surface (outer ambient) temperature used for heat transfer.
   *
   * @return the constant surface temperature in Kelvin
   */
  public double getConstantSurfaceTemperature() {
    return constantSurfaceTemperature;
  }

  /**
   * Checks whether heat transfer towards a constant surface temperature is active.
   *
   * @return true if a constant surface temperature, a U-value or a non-isothermal heat transfer mode has been set
   */
  public boolean isRunConstantSurfaceTemperature() {
    return runConstantSurfaceTemperature;
  }

  /** {@inheritDoc} */
  @Override
  public void setConstantSurfaceTemperature(double temperature) {
    super.setConstantSurfaceTemperature(temperature);
    this.constantSurfaceTemperature = temperature;
    this.runIsothermal = false;
    this.runAdiabatic = false;
    this.runConstantSurfaceTemperature = true;
  }

  /**
   * Sets a depth-dependent formation temperature profile. When both parameters are set, the surface temperature at each
   * pipe segment is calculated as: T_surface = inletTemperature + gradient * cumulativeElevationChange.
   *
   * <p>
   * For a vertical injection well with negative totalElevation (going downward), the cumulative elevation becomes more
   * negative with depth, so the formation temperature increases with depth when the gradient is negative (e.g., -0.03
   * K/m means +30 C/km geothermal gradient downward).
   * </p>
   *
   * @param inletTemperature the formation temperature at the pipe inlet in the specified unit
   * @param gradient the temperature gradient in K/m (typically 0.03 for geothermal, sign follows elevation convention)
   * @param unit temperature unit for inletTemperature ("K" or "C")
   */
  public void setFormationTemperatureGradient(double inletTemperature, double gradient, String unit) {
    if (unit.equals("K")) {
      this.surfaceTemperatureAtInlet = inletTemperature;
    } else if (unit.equals("C")) {
      this.surfaceTemperatureAtInlet = inletTemperature + 273.15;
    } else {
      throw new RuntimeException("unit not supported " + unit);
    }
    this.formationTemperatureGradient = gradient;
    this.runIsothermal = false;
    this.runAdiabatic = false;
    this.runConstantSurfaceTemperature = true;
  }

  /**
   * Gets the formation temperature gradient in K/m.
   *
   * @return the formation temperature gradient
   */
  public double getFormationTemperatureGradient() {
    return formationTemperatureGradient;
  }

  /**
   * Gets the surface (formation) temperature at the pipe inlet in Kelvin.
   *
   * @return the surface temperature at the inlet
   */
  public double getSurfaceTemperatureAtInlet() {
    return surfaceTemperatureAtInlet;
  }

  /**
   * Calculates the formation (surface) temperature at the current cumulative elevation. If a formation temperature
   * gradient has been set, returns the depth-dependent value. Otherwise returns the constant surface temperature.
   *
   * @return the surface temperature in Kelvin at the current position
   */
  private double getSurfaceTemperatureAtPosition() {
    if (formationTemperatureGradient != 0.0 && !Double.isNaN(surfaceTemperatureAtInlet)) {
      return surfaceTemperatureAtInlet + formationTemperatureGradient * cumulativeElevation;
    }
    return constantSurfaceTemperature;
  }

  /**
   * Sets the heat transfer calculation mode.
   *
   * <p>
   * Available modes:
   * <ul>
   * <li>ADIABATIC: No heat transfer (Q=0)</li>
   * <li>ISOTHERMAL: Constant temperature along the pipe</li>
   * <li>SPECIFIED_U: Use a user-specified overall U-value</li>
   * <li>ESTIMATED_INNER_H: Calculate h from flow (Gnielinski), use as U</li>
   * <li>DETAILED_U: Calculate full U including wall, insulation, outer convection</li>
   * </ul>
   *
   * @param mode the heat transfer calculation mode
   */
  public void setHeatTransferMode(HeatTransferMode mode) {
    this.heatTransferMode = mode;
    // Update legacy flags for backward compatibility
    switch (mode) {
    case ADIABATIC:
      this.runAdiabatic = true;
      this.runIsothermal = false;
      this.runConstantSurfaceTemperature = false;
      break;
    case ISOTHERMAL:
      this.runIsothermal = true;
      this.runAdiabatic = false;
      this.runConstantSurfaceTemperature = false;
      break;
    case SPECIFIED_U:
    case ESTIMATED_INNER_H:
    case DETAILED_U:
      this.runIsothermal = false;
      this.runAdiabatic = false;
      this.runConstantSurfaceTemperature = true;
      break;
    }
  }

  /**
   * Gets the current heat transfer calculation mode.
   *
   * @return the heat transfer mode
   */
  public HeatTransferMode getHeatTransferMode() {
    return heatTransferMode;
  }

  /**
   * Sets the overall heat transfer coefficient (U-value) and switches to SPECIFIED_U mode.
   *
   * <p>
   * This is the effective U-value used in the heat transfer equation Q = U * A * LMTD. When set, the mode automatically
   * changes to SPECIFIED_U, meaning this value is used directly without flow-based calculation.
   * </p>
   *
   * @param heatTransferCoefficient the overall heat transfer coefficient in W/(m²·K)
   * @throws IllegalArgumentException if heatTransferCoefficient is negative
   */
  @Override
  public void setHeatTransferCoefficient(double heatTransferCoefficient) {
    if (heatTransferCoefficient < 0) {
      throw new IllegalArgumentException(
          "Heat transfer coefficient must be non-negative, got: " + heatTransferCoefficient);
    }
    super.setHeatTransferCoefficient(heatTransferCoefficient);
    this.heatTransferCoefficient = heatTransferCoefficient;
    this.heatTransferMode = HeatTransferMode.SPECIFIED_U;
    this.runIsothermal = false;
    this.runAdiabatic = heatTransferCoefficient <= 0;
    this.runConstantSurfaceTemperature = heatTransferCoefficient > 0;
  }

  /**
   * Sets the specified outlet pressure and switches to flow rate calculation mode. When outlet pressure is specified,
   * the run() method will iterate to find the flow rate that achieves the specified outlet pressure.
   *
   * @param pressure the desired outlet pressure in bara
   */
  @Override
  public void setOutletPressure(double pressure) {
    this.specifiedOutletPressure = pressure;
    this.specifiedOutletPressureUnit = "bara";
    this.calculationMode = CalculationMode.CALCULATE_FLOW_RATE;
  }

  /**
   * Sets the specified outlet pressure with unit and switches to flow rate calculation mode. When outlet pressure is
   * specified, the run() method will iterate to find the flow rate that achieves the specified outlet pressure.
   *
   * @param pressure the desired outlet pressure
   * @param unit the pressure unit (e.g., "bara", "barg", "Pa", "MPa")
   */
  @Override
  public void setOutletPressure(double pressure, String unit) {
    this.specifiedOutletPressure = pressure;
    this.specifiedOutletPressureUnit = unit;
    this.calculationMode = CalculationMode.CALCULATE_FLOW_RATE;
  }

  /**
   * Gets the specified outlet pressure.
   *
   * @return the specified outlet pressure in the unit set, or NaN if not specified
   */
  public double getSpecifiedOutletPressure() {
    return specifiedOutletPressure;
  }

  /**
   * Gets the specified outlet pressure unit.
   *
   * @return the pressure unit
   */
  public String getSpecifiedOutletPressureUnit() {
    return specifiedOutletPressureUnit;
  }

  /**
   * Sets the calculation mode for the pipeline.
   *
   * @param mode the calculation mode (CALCULATE_OUTLET_PRESSURE or CALCULATE_FLOW_RATE)
   */
  public void setCalculationMode(CalculationMode mode) {
    this.calculationMode = mode;
  }

  /**
   * Gets the current calculation mode.
   *
   * @return the calculation mode
   */
  public CalculationMode getCalculationMode() {
    return calculationMode;
  }

  /**
   * Sets the positive bisection budget. Exhaustion throws IllegalStateException and reports ITERATION_LIMIT; a
   * candidate is never accepted solely because this budget expires.
   *
   * @param maxIterations the maximum number of iterations
   */
  public void setMaxFlowIterations(int maxIterations) {
    this.maxFlowIterations = maxIterations;
  }

  /**
   * Sets the finite relative pressure tolerance between zero and one. Final replay must satisfy the absolute
   * outlet-pressure residual divided by target pressure, using bara.
   *
   * @param tolerance the relative convergence tolerance (default 1e-4)
   */
  public void setFlowConvergenceTolerance(double tolerance) {
    this.flowConvergenceTolerance = tolerance;
  }

  /**
   * Converts the input values from the system measurement units to imperial units. Needed because the main equations
   * and coefficients are developed for imperial system
   * <p>
   * The conversions applied are:
   * </p>
   * <ul>
   * <li>Inside Diameter (m) - (feet): multiplied by 3.2808399</li>
   * <li>Angle (m) - (feet): multiplied by 0.01745329</li>
   * <li>Elevation (m) - (feet): multiplied by 3.2808399</li>
   * <li>Length (m) - (feet): multiplied by 3.2808399</li>
   * <li>Pipe Wall Roughness (m) - (feet): multiplied by 3.2808399</li>
   * </ul>
   */
  public void convertSystemUnitToImperial() {
    insideDiameter = insideDiameter * 3.2808399;
    angle = 0.01745329 * angle;
    elevation = elevation * 3.2808399;
    length = length * 3.2808399;
    pipeWallRoughness = pipeWallRoughness * 3.2808399;
  }

  /**
   * Converts the input values from imperial units to the system measurement units. Needed because the main equations
   * and coefficients are developed for imperial system
   * <p>
   * The conversions applied are the inverse of those in the {@link #convertSystemUnitToImperial()} method:
   * </p>
   * <ul>
   * <li>Inside Diameter (ft - m): divided by 3.2808399</li>
   * <li>Angle (ft - m): divided by 0.01745329</li>
   * <li>Elevation (ft - m): divided by 3.2808399</li>
   * <li>Length (ft - m): divided by 3.2808399</li>
   * <li>Pipe Wall Roughness (ft - m): divided by 3.2808399</li>
   * <li>Pressure Drop (lb/inch) -(bar): multiplied by 1.48727E-05</li>
   * </ul>
   */
  public void convertSystemUnitToMetric() {
    insideDiameter = insideDiameter / 3.2808399;
    angle = angle / 0.01745329;
    elevation = elevation / 3.2808399;
    length = length / 3.2808399;
    pipeWallRoughness = pipeWallRoughness / 3.2808399;
    pressureDrop = pressureDrop * 1.48727E-05;
    // Also convert friction and hydrostatic components (same conversion as
    // pressureDrop)
    frictionPressureLoss = frictionPressureLoss * 1.48727E-05;
    hydrostaticPressureDrop = hydrostaticPressureDrop * 1.48727E-05;
  }

  /**
   * calculateMissingValue.
   */
  public void calculateMissingValue() {
    if (!Double.isNaN(totalLength) && Double.isNaN(totalElevation) && Double.isNaN(angle)) {
      totalElevation = 0.0;
      angle = 0.0;
    }
    if (Double.isNaN(totalLength)) {
      totalLength = calculateLength();
    } else if (Double.isNaN(totalElevation)) {
      totalElevation = calculateElevation();
    } else if (Double.isNaN(angle)) {
      angle = calculateAngle();
    }
    if (Math.abs(totalElevation) > Math.abs(totalLength)) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("PipeBeggsAndBrills",
          "calcMissingValue", "elevation", "- cannot be higher than length of the pipe" + length));
    }
    if (Double.isNaN(totalElevation) || Double.isNaN(totalLength) || Double.isNaN(angle)
        || Double.isNaN(insideDiameter)) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("PipeBeggsAndBrills",
          "calcMissingValue", "elevation or length or angle or inlet diameter", "cannot be null"));
    }
  }

  /**
   * Calculates the length based on the elevation and angle.
   *
   * @return the calculated length.
   */
  private double calculateLength() {
    return totalElevation / Math.sin(Math.toRadians(angle));
  }

  /**
   * Calculates the elevation based on the length and angle.
   *
   * @return the calculated elevation.
   */
  private double calculateElevation() {
    return totalLength * Math.sin(Math.toRadians(angle));
  }

  /**
   * Calculates the angle based on the length and elevation.
   *
   * @return the calculated angle.
   */
  private double calculateAngle() {
    return Math.toDegrees(Math.asin(totalElevation / totalLength));
  }

  /**
   * calcFlowRegime.
   *
   * @return the determined flow regime
   */
  public FlowRegime calcFlowRegime() {
    // Calc input volume fraction
    area = (Math.PI / 4.0) * Math.pow(insideDiameter, 2.0);
    // The gas-liquid correlation assumes phase 0 is the gas. A stream that has more
    // than one phase but no gas phase at all - a dead oil carrying free water, for
    // instance - would otherwise have its oil phase used as the gas.
    boolean gasPresent = system.hasPhaseType("gas");
    if (system.getNumberOfPhases() != 1 && gasPresent) {
      if (system.getNumberOfPhases() == 3) {
        supLiquidVel = (system.getPhase(1).getFlowRate("ft3/sec") + system.getPhase(2).getFlowRate("ft3/sec")) / area;
      } else {
        supLiquidVel = system.getPhase(1).getFlowRate("ft3/sec") / area;
      }

      supGasVel = system.getPhase(0).getFlowRate("ft3/sec") / area;
      supMixVel = supLiquidVel + supGasVel;

      mixtureFroudeNumber = Math.pow(supMixVel, 2) / (32.174 * insideDiameter);
      inputVolumeFractionLiquid = supLiquidVel / supMixVel;
    } else {
      if (gasPresent) {
        supGasVel = system.getPhase(0).getFlowRate("ft3/sec") / area;
        supMixVel = supGasVel;
        inputVolumeFractionLiquid = 0.0;
        regime = FlowRegime.SINGLE_PHASE;
      } else {
        // One or several liquid phases and no gas. Liquid-liquid dispersions at
        // pipeline velocities are treated as a homogeneous liquid, so the superficial
        // velocity sums every liquid phase.
        double liquidVolumeFlow = 0.0;
        for (int i = 0; i < system.getNumberOfPhases(); i++) {
          liquidVolumeFlow += system.getPhase(i).getFlowRate("ft3/sec");
        }
        supLiquidVel = liquidVolumeFlow / area;
        supMixVel = supLiquidVel;
        inputVolumeFractionLiquid = 1.0;
        regime = FlowRegime.SINGLE_PHASE;
      }
    }

    liquidSuperficialVelocityProfile.add(supLiquidVel / 3.2808399); // to meters
    gasSuperficialVelocityProfile.add(supGasVel / 3.2808399);
    mixtureSuperficialVelocityProfile.add(supMixVel / 3.2808399);

    // Beggs and Brill (1973) flow regime boundary correlations
    // Reference: Beggs, H.D. and Brill, J.P., "A Study of Two-Phase Flow in
    // Inclined Pipes",
    // Journal of Petroleum Technology, May 1973, pp. 607-617
    // L1, L2, L3, L4 define boundaries between Segregated, Intermittent,
    // Distributed regimes
    double L1 = 316 * Math.pow(inputVolumeFractionLiquid, 0.302);
    double L2 = 0.0009252 * Math.pow(inputVolumeFractionLiquid, -2.4684);
    double L3 = 0.1 * Math.pow(inputVolumeFractionLiquid, -1.4516);
    double L4 = 0.5 * Math.pow(inputVolumeFractionLiquid, -6.738);

    // The branches must be evaluated in the order published by Beggs and Brill:
    // segregated, transition, intermittent, distributed. L1 and L3 cross close to
    // a no-slip liquid fraction of 0.01, so testing distributed before transition
    // misclassifies points just above that crossing.
    if (regime != FlowRegime.SINGLE_PHASE) {
      if ((inputVolumeFractionLiquid < 0.01 && mixtureFroudeNumber < L1)
          || (inputVolumeFractionLiquid >= 0.01 && mixtureFroudeNumber < L2)) {
        regime = FlowRegime.SEGREGATED;
      } else if (inputVolumeFractionLiquid >= 0.01 && mixtureFroudeNumber >= L2 && mixtureFroudeNumber <= L3) {
        regime = FlowRegime.TRANSITION;
      } else if ((inputVolumeFractionLiquid >= 0.01 && inputVolumeFractionLiquid < 0.4 && mixtureFroudeNumber > L3
          && mixtureFroudeNumber <= L1)
          || (inputVolumeFractionLiquid >= 0.4 && mixtureFroudeNumber > L3 && mixtureFroudeNumber <= L4)) {
        regime = FlowRegime.INTERMITTENT;
      } else if ((inputVolumeFractionLiquid < 0.4 && mixtureFroudeNumber >= L1)
          || (inputVolumeFractionLiquid >= 0.4 && mixtureFroudeNumber > L4)) {
        regime = FlowRegime.DISTRIBUTED;
      } else {
        throw new RuntimeException(new neqsim.util.exception.InvalidOutputException("PipeBeggsAndBrills",
            "run: calcFlowRegime", "FlowRegime", "Flow regime is not found"));
      }
    }

    A = (L3 - mixtureFroudeNumber) / (L3 - L2);

    flowRegimeProfile.add(regime);
    return regime;
  }

  /**
   * calcHydrostaticPressureDifference.
   *
   * @return a double
   */
  public double calcHydrostaticPressureDifference() {
    double B = 1 - A;

    if (regime == FlowRegime.SINGLE_PHASE) {
      // For single-phase flow, liquid holdup equals liquid volume fraction
      // Gas: El = 0, Liquid: El = 1.
      El = inputVolumeFractionLiquid;
      mixtureDensity = homogeneousDensity();
    } else {
      double SG;

      if (system.getNumberOfPhases() == 3) {
        mixtureOilMassFraction = system.getPhase(1).getFlowRate("kg/hr")
            / (system.getPhase(1).getFlowRate("kg/hr") + system.getPhase(2).getFlowRate("kg/hr"));
        // The volume fraction has to come from the same volumetric basis as the
        // densities below, so it is taken from the phase flow rates rather than from
        // getVolume(), which is not volume-corrected.
        mixtureOilVolumeFraction = system.getPhase(1).getFlowRate("ft3/sec")
            / (system.getPhase(1).getFlowRate("ft3/sec") + system.getPhase(2).getFlowRate("ft3/sec"));

        mixtureLiquidViscosity = system.getPhase(1).getViscosity("cP") * mixtureOilVolumeFraction
            + (system.getPhase(2).getViscosity("cP")) * (1 - mixtureOilVolumeFraction);

        // A mixture density is the total mass over the total volume, so the phase
        // densities combine on VOLUME fractions. Combining them on mass fractions
        // gives neither that nor the reciprocal mass-weighted form and biases the
        // liquid density high by several per cent at high water cut.
        mixtureLiquidDensity = (system.getPhase(1).getDensity("lb/ft3") * mixtureOilVolumeFraction
            + system.getPhase(2).getDensity("lb/ft3") * (1 - mixtureOilVolumeFraction));

        SG = (mixtureLiquidDensity) / (1000 * 0.0624279606);
      } else {
        SG = system.getPhase(1).getDensity("lb/ft3") / (1000 * 0.0624279606);
      }

      double APIgrav = (141.5 / (SG)) - 131.5;
      double sigma68 = 39.0 - 0.2571 * APIgrav;
      double sigma100 = 37.5 - 0.2571 * APIgrav;
      double sigma;

      if (system.getTemperature("C") * (9.0 / 5.0) + 32.0 > 100.0) {
        sigma = sigma100;
      } else if (system.getTemperature("C") * (9.0 / 5.0) + 32.0 < 68.0) {
        sigma = sigma68;
      } else {
        sigma = sigma68
            + (system.getTemperature("C") * (9.0 / 5.0) + 32.0 - 68.0) * (sigma100 - sigma68) / (100.0 - 68.0);
      }
      double pressureCorrection = 1.0 - 0.024 * Math.pow((system.getPressure("psi")), 0.45);
      sigma = sigma * pressureCorrection;
      // The Baker-Swerdloff correlation above is only valid up to about 4000 psi and
      // for moderate API gravity. Beyond that the pressure correction turns negative
      // (zero crossing at 3971 psi = 274 bara) and a light condensate drives sigma68
      // negative through the API term, so sigma can leave the physical range entirely.
      // A negative sigma makes Nvl NaN, the "logArg > 0" tests below then all fail and
      // the inclination correction is silently dropped - an uphill leg would report the
      // horizontal hold-up. Clamp to the conventional 1 dyne/cm floor instead.
      sigma = Double.isNaN(sigma) ? MINIMUM_SURFACE_TENSION_DYNE_CM : Math.max(sigma, MINIMUM_SURFACE_TENSION_DYNE_CM);
      // Duns and Ros liquid velocity number. The 1.938 prefactor already absorbs
      // the gravitational acceleration and the field-unit conversion, so density
      // (lb/ft3) is divided by surface tension (dynes/cm) alone.
      // The density must be read through getDensity("lb/ft3") so it carries the same
      // volume correction as the specific gravity used for the surface tension above;
      // the no-argument getDensity() returns the uncorrected equation-of-state value.
      double Nvl = 1.938 * supLiquidVel * Math.pow(system.getPhase(1).getDensity("lb/ft3") / sigma, 0.25);

      // The field angle has already been converted from degrees to radians by
      // convertSystemUnitToImperial(), so it must not be scaled again here.
      double sin18Theta = Math.sin(1.8 * angle);

      if (regime == FlowRegime.TRANSITION) {
        // The transition region interpolates between the segregated and intermittent
        // correlations. The inclination correction differs between those two regimes,
        // so the interpolation has to be applied to the corrected hold-ups; blending the
        // horizontal hold-ups and then leaving the correction out (as an unhandled
        // regime would) makes the hold-up jump at both transition boundaries.
        El = A * inclinationCorrectedHoldup(FlowRegime.SEGREGATED, Nvl, sin18Theta)
            + B * inclinationCorrectedHoldup(FlowRegime.INTERMITTENT, Nvl, sin18Theta);
      } else {
        El = inclinationCorrectedHoldup(regime, Nvl, sin18Theta);
      }

      El = applyHoldupCalibration(El);

      // Liquid holdup is a physical volume fraction. The empirical correlation and
      // inclination correction can exceed unity for low-Froude, liquid-rich flow.
      // Bound the result by the no-slip liquid fraction and one before it is used
      // in mixture-density and pressure-drop calculations.
      El = Math.max(inputVolumeFractionLiquid, Math.min(1.0, El));

      if (!leanGasWarningLogged && inputVolumeFractionLiquid < 0.03 && Math.abs(angle) > Math.toRadians(30.0)) {
        leanGasWarningLogged = true;
        logger.warn(
            "Pipe {}: Beggs-Brill with gas volume fraction {} in a {} deg inclined leg can over-predict the "
                + "hydrostatic pressure drop of lean gas (liquid hold-up {}); verify against a gas-well correlation "
                + "such as Gray (TubingPerformance.CorrelationType.GRAY) or measured data",
            getName(), 1.0 - inputVolumeFractionLiquid, Math.toDegrees(angle), El);
      }
      if (system.getNumberOfPhases() == 3) {
        mixtureDensity = mixtureLiquidDensity * El + system.getPhase(0).getDensity("lb/ft3") * (1 - El);
      } else {
        mixtureDensity = system.getPhase(1).getDensity("lb/ft3") * El
            + system.getPhase(0).getDensity("lb/ft3") * (1 - El);
      }
    }
    hydrostaticPressureDrop = mixtureDensity * 32.2 * elevation; // 32.2 - g

    liquidHoldup = El;
    liquidHoldupProfile.add(El);

    return hydrostaticPressureDrop;
  }

  /**
   * Volume-weighted density of every phase present, in lb/ft3.
   *
   * <p>
   * For a genuinely single-phase stream this is just that phase's density. It differs only for a gas-free stream that
   * has split into two liquid phases, which is carried as a homogeneous liquid.
   * </p>
   *
   * @return mixture density in lb/ft3
   */
  private double homogeneousDensity() {
    int phases = system.getNumberOfPhases();
    if (phases == 1) {
      return system.getPhase(0).getDensity("lb/ft3");
    }
    double volume = 0.0;
    double mass = 0.0;
    for (int i = 0; i < phases; i++) {
      double flow = system.getPhase(i).getFlowRate("ft3/sec");
      volume += flow;
      mass += flow * system.getPhase(i).getDensity("lb/ft3");
    }
    return volume > 0.0 ? mass / volume : system.getPhase(0).getDensity("lb/ft3");
  }

  /**
   * Volume-weighted viscosity of every phase present, in cP.
   *
   * @return mixture viscosity in cP
   */
  private double homogeneousViscosity() {
    int phases = system.getNumberOfPhases();
    if (phases == 1) {
      return system.getPhase(0).getViscosity("cP");
    }
    double volume = 0.0;
    double weighted = 0.0;
    for (int i = 0; i < phases; i++) {
      double flow = system.getPhase(i).getFlowRate("ft3/sec");
      volume += flow;
      weighted += flow * system.getPhase(i).getViscosity("cP");
    }
    return volume > 0.0 ? weighted / volume : system.getPhase(0).getViscosity("cP");
  }

  /**
   * Beggs and Brill liquid hold-up for one flow regime, including the inclination correction.
   *
   * <p>
   * The horizontal hold-up correlation and the inclination coefficient C both depend on the flow regime, so they are
   * evaluated together here. Keeping them in one place lets the transition region interpolate between two fully
   * corrected hold-ups rather than between the horizontal values alone.
   * </p>
   *
   * @param targetRegime regime whose hold-up correlation is evaluated; SEGREGATED, INTERMITTENT or DISTRIBUTED
   * @param nvl Duns and Ros liquid velocity number
   * @param sin18Theta sine of 1.8 times the pipe inclination, the inclination already being in radians
   * @return liquid hold-up corrected for inclination, before it is bounded to a physical range
   */
  private double inclinationCorrectedHoldup(FlowRegime targetRegime, double nvl, double sin18Theta) {
    double horizontalHoldup;
    if (targetRegime == FlowRegime.SEGREGATED) {
      horizontalHoldup = 0.98 * Math.pow(inputVolumeFractionLiquid, 0.4846) / Math.pow(mixtureFroudeNumber, 0.0868);
    } else if (targetRegime == FlowRegime.INTERMITTENT) {
      horizontalHoldup = 0.845 * Math.pow(inputVolumeFractionLiquid, 0.5351) / Math.pow(mixtureFroudeNumber, 0.0173);
    } else {
      horizontalHoldup = 1.065 * Math.pow(inputVolumeFractionLiquid, 0.5824) / Math.pow(mixtureFroudeNumber, 0.0609);
    }

    double logArg;
    if (elevation > 0.0) {
      if (targetRegime == FlowRegime.SEGREGATED) {
        logArg = 0.011 * Math.pow(nvl, 3.539)
            / (Math.pow(inputVolumeFractionLiquid, 3.768) * Math.pow(mixtureFroudeNumber, 1.614));
      } else if (targetRegime == FlowRegime.INTERMITTENT) {
        logArg = 2.96 * Math.pow(inputVolumeFractionLiquid, 0.305) * Math.pow(mixtureFroudeNumber, 0.0978)
            / Math.pow(nvl, 0.4473);
      } else {
        // Distributed uphill: the published inclination coefficient is zero.
        logArg = Double.NaN;
      }
    } else {
      // Downhill uses a single correlation for all regimes.
      logArg = 4.70 * Math.pow(nvl, 0.1244)
          / (Math.pow(inputVolumeFractionLiquid, 0.3692) * Math.pow(mixtureFroudeNumber, 0.5056));
    }

    double betta = (logArg > 0.0) ? (1 - inputVolumeFractionLiquid) * Math.log(logArg) : 0.0;
    betta = (betta > 0.0) ? betta : 0.0;
    return horizontalHoldup * (1 + betta * (sin18Theta - (1.0 / 3.0) * Math.pow(sin18Theta, 3.0)));
  }

  /**
   * calcFrictionPressureLoss.
   *
   * @return a double
   */
  public double calcFrictionPressureLoss() {
    double S = 0;
    double rhoNoSlip = 0;
    double muNoSlip = 0;

    if (regime != FlowRegime.SINGLE_PHASE) {
      S = frictionSlipExponent(inputVolumeFractionLiquid, El);
      if (system.getNumberOfPhases() == 3) {
        rhoNoSlip = mixtureLiquidDensity * inputVolumeFractionLiquid
            + (system.getPhase(0).getDensity("lb/ft3")) * (1 - inputVolumeFractionLiquid);
        muNoSlip = mixtureLiquidViscosity * inputVolumeFractionLiquid
            + (system.getPhase(0).getViscosity("cP")) * (1 - inputVolumeFractionLiquid);
        liquidDensityProfile.add(mixtureLiquidDensity * 16.01846);
      } else {
        rhoNoSlip = (system.getPhase(1).getDensity("lb/ft3")) * inputVolumeFractionLiquid
            + (system.getPhase(0).getDensity("lb/ft3")) * (1 - inputVolumeFractionLiquid);
        muNoSlip = system.getPhase(1).getViscosity("cP") * inputVolumeFractionLiquid
            + (system.getPhase(0).getViscosity("cP")) * (1 - inputVolumeFractionLiquid);
        liquidDensityProfile.add((system.getPhase(1).getDensity("lb/ft3")) * 16.01846);
      }
    } else {
      // Covers a genuinely single-phase stream and a gas-free liquid-liquid stream,
      // which is carried as a homogeneous liquid.
      rhoNoSlip = homogeneousDensity();
      muNoSlip = homogeneousViscosity();
      liquidDensityProfile.add(system.hasPhaseType("gas") ? 0.0 : rhoNoSlip * 16.01846);
    }

    mixtureViscosityProfile.add(muNoSlip);
    mixtureDensityProfile.add(rhoNoSlip * 16.01846);

    // Reynolds number calculation with unit conversions:
    // - rhoNoSlip is in lb/ft³, supMixVel in ft/s, insideDiameter in ft
    // - muNoSlip is in cP (centipoise) = 0.001 Pa·s = 0.001 kg/(m·s)
    // - Factor 16/(3.28²) ≈ 1.486 converts (lb/ft³)*(ft/s)*(ft) to kg/(m·s) to
    // match viscosity
    // Derivation: 1 lb = 0.4536 kg, 1 ft = 0.3048 m
    // (lb/ft³)*(ft/s)*(ft) = lb/(ft·s) = 0.4536/0.3048 kg/(m·s) ≈ 1.488 kg/(m·s)
    ReNoSlip = rhoNoSlip * supMixVel * insideDiameter * (16.0 / (3.28 * 3.28)) / (0.001 * muNoSlip);

    mixtureReynoldsNumber.add(ReNoSlip);

    double E = pipeWallRoughness / insideDiameter;

    // Calculate friction factor with proper flow regime handling
    if (Math.abs(ReNoSlip) < 1e-10) {
      frictionFactor = 0.0;
    } else if (Math.abs(ReNoSlip) < 2300) {
      // Laminar flow
      frictionFactor = 64.0 / ReNoSlip;
    } else if (Math.abs(ReNoSlip) < 4000) {
      // Transition zone - interpolate between laminar and turbulent
      double fLaminar = 64.0 / 2300.0;
      double fTurbulent = Math.pow(1 / (-1.8 * Math.log10(Math.pow(E / 3.7, 1.11) + (6.9 / 4000.0))), 2);
      frictionFactor = fLaminar + (fTurbulent - fLaminar) * (ReNoSlip - 2300.0) / 1700.0;
    } else {
      // Turbulent flow - Haaland equation
      // f = (1 / (-1.8 * log10((ε/D/3.7)^1.11 + 6.9/Re)))^2
      frictionFactor = Math.pow(1 / (-1.8 * Math.log10(Math.pow(E / 3.7, 1.11) + (6.9 / ReNoSlip))), 2);
    }
    frictionTwoPhase = frictionFactor * Math.exp(S);

    frictionPressureLoss = frictionTwoPhase * Math.pow(supMixVel, 2) * rhoNoSlip * (length) / (2 * insideDiameter)
        * frictionMultiplier;
    return frictionPressureLoss;
  }

  /**
   * Evaluates the Beggs-Brill friction exponent with a continuous dry-gas limit.
   *
   * <p>
   * The empirical exponent can remain of order one for liquid volume fractions near the flash phase-removal limit.
   * Switching directly to zero when that phase disappears produces a finite pressure jump. Below one part per million
   * liquid by flowing volume, a cubic smoothstep joins the exponent to zero with zero slope at both ends. At and above
   * that fraction the original correlation is unchanged. This is a numerical extension at phase appearance, not an
   * independently validated trace-liquid friction correlation; liquid holdup is unchanged.
   * </p>
   *
   * @param liquidFraction no-slip liquid volume fraction
   * @param liquidHoldup in-situ liquid volume fraction
   * @return exponent of the two-phase friction multiplier
   */
  static double frictionSlipExponent(double liquidFraction, double liquidHoldup) {
    if (liquidFraction <= 0.0 || liquidHoldup <= 0.0) {
      return 0.0;
    }
    double y = liquidFraction / (liquidHoldup * liquidHoldup);
    double exponent;
    if (1 < y && y < 1.2) {
      exponent = Math.log(2.2 * y - 1.2);
    } else {
      double logY = Math.log(y);
      exponent = logY / (-0.0523 + 3.182 * logY - 0.8725 * logY * logY + 0.01853 * Math.pow(logY, 4));
    }
    if (liquidFraction < TRACE_LIQUID_VOLUME_FRACTION) {
      double fraction = liquidFraction / TRACE_LIQUID_VOLUME_FRACTION;
      exponent *= fraction * fraction * (3.0 - 2.0 * fraction);
    }
    return exponent;
  }

  /**
   * calcPressureDrop.
   *
   * @return a double
   */
  public double calcPressureDrop() {
    convertSystemUnitToImperial();
    regime = FlowRegime.UNKNOWN;
    calcFlowRegime();
    hydrostaticPressureDrop = calcHydrostaticPressureDifference();
    frictionPressureLoss = calcFrictionPressureLoss();
    pressureDrop = (hydrostaticPressureDrop + frictionPressureLoss);
    convertSystemUnitToMetric();
    iteration = iteration + 1;
    return pressureDrop;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (calculationMode == CalculationMode.CALCULATE_FLOW_RATE) {
      runWithSpecifiedOutletPressure(id);
      return;
    }
    flowSolveReport = null;
    // Input validation
    if (insideDiameter <= 0) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("PipeBeggsAndBrills", "run",
          "insideDiameter", "must be positive, got: " + insideDiameter));
    }
    if (numberOfIncrements <= 0) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("PipeBeggsAndBrills", "run",
          "numberOfIncrements", "must be positive, got: " + numberOfIncrements));
    }

    if (calculationMode == CalculationMode.CALCULATE_INLET_PRESSURE) {
      runWithSpecifiedArrivalPressure(id);
    } else {
      if (applyLowFlowBypass(id)) {
        return;
      }
      runWithSpecifiedFlowRate(id);
    }
    isSolved = true;
  }

  /**
   * Solves for the inlet pressure that delivers the specified outlet pressure at the current flow.
   *
   * <p>
   * Brackets the inlet pressure on both sides of the target arrival pressure, allowing a downhill line's hydrostatic
   * head to require a lower inlet pressure. The upper bound grows until the line delivers at or above the target. A
   * trial that throws - typically because the pressure ran negative part way along - is treated as "inlet too low".
   * </p>
   *
   * @param id calculation identifier
   */
  private void runWithSpecifiedArrivalPressure(UUID id) {
    solvedInletPressure = Double.NaN;
    if (Double.isNaN(specifiedOutletPressure)) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("PipeBeggsAndBrills", "run",
          "specifiedOutletPressure", "must be set when using CALCULATE_INLET_PRESSURE mode"));
    }
    double targetPressure = specifiedOutletPressure;
    if (!"bara".equals(specifiedOutletPressureUnit)) {
      SystemInterface tempSystem = inStream.getThermoSystem().clone();
      tempSystem.setPressure(specifiedOutletPressure, specifiedOutletPressureUnit);
      targetPressure = tempSystem.getPressure("bara");
    }
    if (!Double.isFinite(targetPressure) || targetPressure <= 0.0) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("PipeBeggsAndBrills", "run",
          "specifiedOutletPressure", "must be finite and positive"));
    }

    double originalInletPressure = inStream.getThermoSystem().getPressure("bara");
    double low = targetPressure;
    double high = Math.max(originalInletPressure, targetPressure * 1.5);

    // Gravity can raise the outlet pressure above the inlet. In that case the
    // arrival pressure is not a valid lower bracket for the required inlet.
    double arrivalAtLow = tryArrivalPressure(low, id);
    int lowerBoundIter = 0;
    while (Double.isFinite(arrivalAtLow) && arrivalAtLow > targetPressure && lowerBoundIter < 30) {
      low *= 0.5;
      arrivalAtLow = tryArrivalPressure(low, id);
      lowerBoundIter++;
    }
    if (Double.isFinite(arrivalAtLow) && arrivalAtLow > targetPressure) {
      restoreInletPressure(originalInletPressure, id);
      throw new IllegalStateException("Cannot bracket a positive inlet pressure for pipeline " + getName());
    }

    double arrivalAtHigh = tryArrivalPressure(high, id);
    int boundIter = 0;
    while ((Double.isNaN(arrivalAtHigh) || arrivalAtHigh < targetPressure) && boundIter < 30) {
      high *= 1.5;
      arrivalAtHigh = tryArrivalPressure(high, id);
      boundIter++;
    }
    if (Double.isNaN(arrivalAtHigh) || arrivalAtHigh < targetPressure) {
      restoreInletPressure(originalInletPressure, id);
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("PipeBeggsAndBrills", "run",
          "specifiedOutletPressure", "cannot be reached - the line will not deliver " + targetPressure
              + " bara at this flow rate even at " + high + " bara inlet"));
    }

    double mid = high;
    for (int iter = 0; iter < maxFlowIterations; iter++) {
      mid = 0.5 * (low + high);
      double arrival = tryArrivalPressure(mid, id);
      if (!Double.isNaN(arrival) && Math.abs(arrival - targetPressure) < flowConvergenceTolerance * targetPressure) {
        solvedInletPressure = mid;
        return;
      }
      if (Double.isNaN(arrival) || arrival < targetPressure) {
        low = mid;
      } else {
        high = mid;
      }
    }
    restoreInletPressure(originalInletPressure, id);
    throw new IllegalStateException("Inlet-pressure solve did not converge for pipeline " + getName() + " after "
        + maxFlowIterations + " iterations");
  }

  /**
   * Runs the forward model at a trial inlet pressure and returns the resulting arrival pressure.
   *
   * @param inletPressureBara trial inlet pressure in bara
   * @param id calculation identifier
   * @return arrival pressure in bara, or NaN when the trial failed
   */
  private double tryArrivalPressure(double inletPressureBara, UUID id) {
    try {
      inStream.getThermoSystem().setPressure(inletPressureBara, "bara");
      inStream.run(id);
      runWithSpecifiedFlowRate(id);
      double arrivalPressure = outStream.getPressure("bara");
      return Double.isFinite(arrivalPressure) && arrivalPressure > 0.0 ? arrivalPressure : Double.NaN;
    } catch (RuntimeException ex) {
      logger.debug("Inlet-pressure trial at {} bara failed: {}", inletPressureBara, ex.getMessage());
      return Double.NaN;
    }
  }

  /**
   * Restores the inlet stream to its original pressure after a failed solve.
   *
   * @param pressureBara pressure to restore, in bara
   * @param id calculation identifier
   */
  private void restoreInletPressure(double pressureBara, UUID id) {
    inStream.getThermoSystem().setPressure(pressureBara, "bara");
    inStream.run(id);
  }

  /**
   * Bypasses the pipeline when the inlet mass flow is below the configured low-flow threshold.
   *
   * <p>
   * A stagnant leg has no friction and no meaningful hold-up, so the inlet state is passed straight through to the
   * outlet. Crucially the outlet stream IS still written (rather than left untouched as a plain
   * {@code checkAndHandleLowFlow} early return would do), because downstream units - typically a mixer, a valve or a
   * separator - need a consistent pressure and composition boundary even at zero flow.
   * </p>
   *
   * <p>
   * Only applies to the default {@link CalculationMode#CALCULATE_OUTLET_PRESSURE} mode; in
   * {@link CalculationMode#CALCULATE_FLOW_RATE} mode the flow rate is the unknown being solved for, so a low inlet flow
   * is an iteration state rather than a bypass condition.
   * </p>
   *
   * <p>
   * The check is opt-in: it only fires when a threshold above
   * {@link neqsim.process.equipment.ProcessEquipmentBaseClass#DEFAULT_MINIMUM_FLOW} has been configured, so a pipeline
   * that is momentarily dry inside a recycle loop is not permanently skipped for the rest of the solve pass.
   * </p>
   *
   * @param id current calculation identifier
   * @return true when the pipeline was bypassed and {@code run()} should return immediately
   */
  private boolean applyLowFlowBypass(UUID id) {
    double threshold = getMinimumFlow();
    if (!(threshold > neqsim.process.equipment.ProcessEquipmentBaseClass.DEFAULT_MINIMUM_FLOW) || inStream == null) {
      return false;
    }
    double inletFlow;
    try {
      inletFlow = inStream.getFlowRate("kg/hr");
    } catch (RuntimeException ex) {
      logger.debug("Could not read inlet flow for low-flow check on '{}'", getName());
      return false;
    }
    if (inletFlow >= threshold) {
      isActive(true);
      return false;
    }
    isActive(false);
    pressureDrop = 0.0;
    totalPressureDrop = 0.0;
    system = inStream.getThermoSystem().clone();
    outStream.setThermoSystem(system);
    outStream.setCalculationIdentifier(id);
    setCalculationIdentifier(id);
    return true;
  }

  /**
   * Run pipeline calculation with specified flow rate (calculate outlet pressure). This is the default calculation
   * mode.
   *
   * @param id calculation identifier
   */
  private void runWithSpecifiedFlowRate(UUID id) {
    iteration = 0;
    transientInitialized = false;

    pressureProfile = new ArrayList<>();
    temperatureProfile = new ArrayList<>();

    pressureDropProfile = new ArrayList<>();
    flowRegimeProfile = new ArrayList<>();

    liquidSuperficialVelocityProfile = new ArrayList<>();
    gasSuperficialVelocityProfile = new ArrayList<>();
    mixtureSuperficialVelocityProfile = new ArrayList<>();

    mixtureViscosityProfile = new ArrayList<>();
    mixtureDensityProfile = new ArrayList<>();
    liquidDensityProfile = new ArrayList<>();
    liquidHoldupProfile = new ArrayList<>();
    mixtureReynoldsNumber = new ArrayList<>();

    lengthProfile = new ArrayList<>();
    elevationProfile = new ArrayList<>();
    incrementsProfile = new ArrayList<>();

    calculateMissingValue();
    int fallbackCount = 0;
    double enthalpyInlet = Double.NaN;

    // Calculate effective length including fittings equivalent length
    // The equivalent length from fittings (bends, valves, etc.) is added to the physical length
    // for pressure drop calculations. Note: elevation is NOT affected by fittings.
    double effectiveTotalLength = totalLength + getEquivalentLength();
    length = effectiveTotalLength / numberOfIncrements;
    elevation = totalElevation / numberOfIncrements;
    system = inStream.getThermoSystem().clone();
    ThermodynamicOperations testOps = new ThermodynamicOperations(system);
    testOps.TPflash();
    system.initProperties();

    if (!runIsothermal) {
      enthalpyInlet = system.getEnthalpy();
    }
    double pipeInletPressure = system.getPressure();
    cumulativeLength = 0.0;
    cumulativeElevation = 0.0;
    pressureProfile.add(system.getPressure()); // pressure at segment 0
    temperatureProfile.add(system.getTemperature()); // temperature at segment 0
    pressureDropProfile.add(0.0); // DP at segment 0
    for (int i = 1; i <= numberOfIncrements; i++) {
      lengthProfile.add(cumulativeLength);
      elevationProfile.add(cumulativeElevation);
      incrementsProfile.add(i - 1);

      cumulativeLength += length;
      cumulativeElevation += elevation;

      inletPressure = system.getPressure();
      pressureDrop = calcPressureDrop();
      pressureDropProfile.add(pressureDrop);
      pressureOut = inletPressure - pressureDrop;
      pressureProfile.add(pressureOut);

      if (!Double.isFinite(pressureOut)) {
        throw new NonFinitePressureException();
      }
      if (pressureOut <= 0) {
        throw new HydraulicDomainException(pressureOut);
      }

      system.setPressure(pressureOut);
      if (!runIsothermal) {
        double inletTempBeforeHeat = system.getTemperature();
        double analyticalDeltaT = calcTemperatureDifference(system) - 9.80665 * elevation / system.getCp("J/kgK");
        if (directElectricalHeatingPowerPerMeter != 0.0) {
          // DEH lifts the increment above the wall-heat-transfer band checked below
          double mCp = system.getFlowRate("kg/sec") * system.getCp("J/kgK");
          if (mCp > 0.0) {
            analyticalDeltaT += directElectricalHeatingPowerPerMeter * length / mCp;
          }
        }
        boolean rejected = false;
        try {
          enthalpyInlet = calcHeatBalance(enthalpyInlet, system, testOps);
        } catch (neqsim.thermodynamicoperations.flashops.PHflash.ConvergenceException ex) {
          logger.warn("Pipe {} increment {} using analytical temperature estimate after {}", getName(), i,
              ex.getMessage());
          rejected = true;
        }
        // Defensive guard: PHflash can diverge (clamping T to its 0.1 K minimum sentinel
        // or to other unphysical values) on some JVM/locale combinations, e.g. for
        // pure-water increments at borderline turbulent Re. If the enthalpy round-trip
        // has not closed enthalpy and lies outside the analytical temperature estimate,
        // fall back to that estimate and re-init. A valid PH endpoint may leave the band.
        double Tafter = system.getTemperature();
        double Tanalytical = inletTempBeforeHeat + analyticalDeltaT;
        double bandLow = Math.min(inletTempBeforeHeat, Tanalytical) - 1.0;
        double bandHigh = Math.max(inletTempBeforeHeat, Tanalytical) + 1.0;
        double calculatedEnthalpy = system.getEnthalpy();
        boolean enthalpyClosed = Double.isFinite(calculatedEnthalpy)
            && Math.abs(calculatedEnthalpy - enthalpyInlet) <= 1e-8 * Math.max(1.0, Math.abs(enthalpyInlet));
        // A converged PH endpoint may lie outside a constant-Cp temperature estimate,
        // especially when elevation and phase change both contribute.
        if (rejected || !Double.isFinite(Tafter) || Tafter < 100.0 || Tafter > 2000.0
            || !enthalpyClosed && (Tafter < bandLow || Tafter > bandHigh)) {
          if (!Double.isFinite(Tanalytical) || Tanalytical < 100.0 || Tanalytical > 2000.0) {
            throw new IllegalStateException("Invalid analytical temperature at pipe increment " + i);
          }
          fallbackCount++;
          system.setTemperature(Tanalytical);
          testOps.TPflash();
          system.init(2);
          enthalpyInlet = system.getEnthalpy();
        }
        temperatureProfile.add(system.getTemperature());
      } else {
        testOps.TPflash();
      }
      system.initProperties();
    }
    totalPressureDrop = pipeInletPressure - system.getPressure();
    calcPressureDrop(); // to initialize final parameters
    lengthProfile.add(cumulativeLength);
    elevationProfile.add(cumulativeElevation);
    incrementsProfile.add(getNumberOfIncrements());
    system.initProperties();
    outStream.setThermoSystem(system);
    analyticalTemperatureFallbackCount = fallbackCount;
    outStream.setCalculationIdentifier(id);
  }

  /**
   * Returns the inlet pressure found by the inlet-pressure solver.
   *
   * @return solved inlet pressure in bara, or NaN when {@link CalculationMode#CALCULATE_INLET_PRESSURE} has not
   * completed successfully on the latest attempt
   */
  public double getSolvedInletPressure() {
    return solvedInletPressure;
  }

  /**
   * Solves flow by pressure residual, replaying the accepted candidate. Failures restore the inlet and outlet fluids
   * and invalidate the calculation identifier; profile data from a failed run must not be consumed. Only non-positive
   * hydraulic pressure is a valid excessive-flow bound.
   *
   * @param id calculation identifier
   * @throws IllegalStateException on invalid inputs or a failed solve; see getFlowSolveReport()
   */
  private void runWithSpecifiedOutletPressure(UUID id) {
    flowSolveReport = null;
    isSolved = false;
    SystemInterface systemBaseline = system;
    double pressureBaseline = pressureOut;
    double dropBaseline = totalPressureDrop;
    SystemInterface inletBaseline = inStream == null ? null : inStream.getThermoSystem();
    SystemInterface outletBaseline = outStream == null ? null : outStream.getThermoSystem();
    UUID inletId = inStream == null ? null : inStream.getCalculationIdentifier();
    UUID outletId = outStream == null ? null : outStream.getCalculationIdentifier();
    double target = Double.NaN;
    double tolerance = Double.NaN;
    double low = Double.NaN;
    double high = Double.NaN;
    double candidate = Double.NaN;
    double pressure = Double.NaN;
    int iterations = 0;
    int bracketIterations = 0;
    FlowSolveReport.TerminationReason reason = FlowSolveReport.TerminationReason.INVALID_INPUT;
    try {
      if (inletBaseline == null || !Double.isFinite(insideDiameter) || insideDiameter <= 0
          || !Double.isFinite(totalLength) || totalLength <= 0 || numberOfIncrements <= 0
          || !Double.isFinite(pipeWallRoughness) || pipeWallRoughness < 0 || !Double.isFinite(specifiedOutletPressure)
          || maxFlowIterations <= 0 || !Double.isFinite(flowConvergenceTolerance) || flowConvergenceTolerance <= 0
          || flowConvergenceTolerance >= 1) {
        throw new IllegalArgumentException("Invalid geometry, target pressure, iteration budget or tolerance");
      }
      SystemInterface conversion = inletBaseline.clone();
      conversion.setPressure(specifiedOutletPressure, specifiedOutletPressureUnit);
      target = conversion.getPressure("bara");
      double inlet = inletBaseline.getPressure("bara");
      double originalFlow = inletBaseline.getFlowRate("kg/hr");
      if (!Double.isFinite(target) || target <= 0 || !Double.isFinite(inlet) || target >= inlet
          || !Double.isFinite(originalFlow) || originalFlow <= 0) {
        throw new IllegalArgumentException("Require finite positive flow and 0 < target < inlet pressure");
      }
      tolerance = target * flowConvergenceTolerance;
      low = Math.min(1.0, originalFlow);
      high = Math.max(2.0 * originalFlow, 2.0 * low);
      if (!Double.isFinite(high) || high <= low || !Double.isFinite(tolerance) || tolerance <= 0) {
        throw new IllegalArgumentException("Invalid flow bounds or pressure tolerance");
      }
      // Trials must not mutate a shared inlet fluid, including on a successful solve.
      inStream.setThermoSystem(inletBaseline.clone());
      reason = FlowSolveReport.TerminationReason.INNER_FAILURE;
      candidate = low;
      pressure = checkedFlowPressure(low, id);
      if (pressure < target - tolerance) {
        reason = FlowSolveReport.TerminationReason.BRACKET_LIMIT;
        throw new IllegalStateException("Target cannot be bracketed above the minimum flow");
      }
      if (Math.abs(pressure - target) > tolerance) {
        candidate = high;
        pressure = checkedFlowPressure(high, id);
        while (pressure > target + tolerance && bracketIterations < 20) {
          high *= 2.0;
          if (!Double.isFinite(high)) {
            reason = FlowSolveReport.TerminationReason.INVALID_INPUT;
            throw new IllegalArgumentException("Flow bracket overflow");
          }
          bracketIterations++;
          candidate = high;
          pressure = checkedFlowPressure(high, id);
        }
        if (pressure > target + tolerance) {
          reason = FlowSolveReport.TerminationReason.BRACKET_LIMIT;
          throw new IllegalStateException("Target not bracketed after 20 expansions");
        }
      }
      while (Math.abs(pressure - target) > tolerance && iterations < maxFlowIterations) {
        candidate = low + (high - low) / 2.0;
        iterations++;
        pressure = checkedFlowPressure(candidate, id);
        if (Math.abs(pressure - target) <= tolerance) {
          break;
        }
        if (candidate == low || candidate == high) {
          reason = FlowSolveReport.TerminationReason.BRACKET_LIMIT;
          throw new IllegalStateException("Flow bracket stalled before pressure convergence");
        }
        if (pressure > target) {
          low = candidate;
        } else {
          high = candidate;
        }
      }
      if (Math.abs(pressure - target) > tolerance) {
        reason = FlowSolveReport.TerminationReason.ITERATION_LIMIT;
        throw new IllegalStateException("Flow iteration budget exhausted");
      }
      // Replay through the forward solver: only the replay residual qualifies the published state.
      pressure = checkedFlowPressure(candidate, id);
      if (!Double.isFinite(pressure) || Math.abs(pressure - target) > tolerance) {
        reason = FlowSolveReport.TerminationReason.REPLAY_FAILURE;
        throw new IllegalStateException("Final replay failed pressure acceptance");
      }
      isSolved = true;
      flowSolveReport = new FlowSolveReport(FlowSolveReport.TerminationReason.CONVERGED, iterations, bracketIterations,
          low, high, candidate, pressure - target, tolerance);
    } catch (RuntimeException failure) {
      if (reason == FlowSolveReport.TerminationReason.INNER_FAILURE) {
        pressure = Double.NaN;
      }
      if (failure instanceof NonFinitePressureException) {
        reason = FlowSolveReport.TerminationReason.NON_FINITE_OUTPUT;
        pressure = Double.NaN;
      }
      flowSolveReport = new FlowSolveReport(reason, iterations, bracketIterations, low, high, candidate,
          pressure - target, tolerance);
      if (inStream != null && inletBaseline != null) {
        inStream.setThermoSystem(inletBaseline);
        inStream.setCalculationIdentifier(inletId);
      }
      if (outStream != null && outletBaseline != null) {
        outStream.setThermoSystem(outletBaseline);
        outStream.setCalculationIdentifier(outletId);
      }
      system = systemBaseline;
      pressureOut = pressureBaseline;
      totalPressureDrop = dropBaseline;
      isSolved = false;
      setCalculationIdentifier(null);
      throw new IllegalStateException("Flow solve failed: " + reason + " for " + getName(), failure);
    }
  }

  /**
   * Checks alternate trial implementations as well as the standard forward solver.
   *
   * @param flowRate trial mass rate in kg/hr
   * @param id calculation identifier
   * @return checked trial pressure
   */
  private double checkedFlowPressure(double flowRate, UUID id) {
    try {
      double pressure = evaluateFlowPressure(flowRate, id);
      if (!Double.isFinite(pressure)) {
        throw new NonFinitePressureException();
      }
      return pressure;
    } catch (HydraulicDomainException failure) {
      return Double.NEGATIVE_INFINITY;
    }
  }

  /**
   * Evaluates a forward trial in kg/hr. Property and numerical failures propagate to the report.
   *
   * @param flowRate trial mass rate in kg/hr
   * @param id calculation identifier
   * @return outlet pressure in bara
   * @throws RuntimeException for hydraulic, property or numerical failures
   */
  protected double evaluateFlowPressure(double flowRate, UUID id) {
    inStream.setFlowRate(flowRate, "kg/hr");
    inStream.run();
    runWithSpecifiedFlowRate(id);
    return getOutletPressure();
  }

  /**
   * Calculates the Nusselt number using the Gnielinski correlation for turbulent pipe flow. Valid for 0.5 &lt; Pr &lt;
   * 2000 and 3000 &lt; Re &lt; 5E6.
   *
   * @param Re Reynolds number
   * @param Pr Prandtl number
   * @return the Nusselt number
   */
  private double calcGnielinskiNu(double Re, double Pr) {
    // Gnielinski correlation: Nu = (f/8)(Re-1000)Pr / (1 +
    // 12.7*(f/8)^0.5*(Pr^(2/3)-1))
    // Uses the friction factor already calculated
    double f = frictionFactor;
    if (f <= 0) {
      // Fallback: use Petukhov friction factor approximation
      f = Math.pow(0.790 * Math.log(Re) - 1.64, -2);
    }
    return ((f / 8.0) * (Re - 1000.0) * Pr) / (1.0 + 12.7 * Math.pow(f / 8.0, 0.5) * (Math.pow(Pr, 2.0 / 3.0) - 1.0));
  }

  /**
   * Estimates the inner heat transfer coefficient for the given system.
   *
   * <p>
   * For single-phase flow, uses standard correlations:
   * <ul>
   * <li>Laminar (Re &lt; 2300): Nu = 3.66 (fully developed)</li>
   * <li>Transition (2300-3000): Linear interpolation</li>
   * <li>Turbulent (Re &gt; 3000): Gnielinski correlation</li>
   * </ul>
   *
   * <p>
   * For two-phase flow, uses Shah correlation enhancement factor.
   *
   * @param system the thermodynamic system for which the heat transfer coefficient is to be estimated
   * @return the estimated inner heat transfer coefficient [W/(m²·K)]
   */
  public double estimateHeatTransferCoefficent(SystemInterface system) {
    cp = system.getCp("J/kgK");
    thermalConductivity = system.getThermalConductivity();
    // Prandtl number: Pr = μ * Cp / k
    // viscosity in cP * 0.001 converts to Pa.s (kg/(m.s))
    Pr = 0.001 * system.getViscosity("cP") * cp / thermalConductivity;

    if (ReNoSlip < 2300) {
      // Laminar flow - constant Nusselt for fully developed pipe flow
      Nu = 3.66;
    } else if (ReNoSlip < 3000) {
      // Transition zone - interpolate between laminar and turbulent
      double NuLaminar = 3.66;
      double NuTurbulent = calcGnielinskiNu(3000, Pr);
      Nu = NuLaminar + (NuTurbulent - NuLaminar) * (ReNoSlip - 2300) / 700.0;
    } else {
      // Turbulent flow - Gnielinski correlation (valid for 0.5 < Pr < 2000, 3000 < Re
      // < 5E6)
      Nu = calcGnielinskiNu(ReNoSlip, Pr);
    }
    double innerHTC = Nu * thermalConductivity / insideDiameter;

    // Two-phase flow enhancement using Shah correlation approach
    if (system.getNumberOfPhases() > 1) {
      innerHTC = calcTwoPhaseHeatTransferCoefficient(system, innerHTC);
    }

    heatTransferCoefficient = innerHTC;

    // Calculate overall heat transfer coefficient if DETAILED_U mode
    if (heatTransferMode == HeatTransferMode.DETAILED_U) {
      heatTransferCoefficient = calcOverallHeatTransferCoefficient(innerHTC);
    }

    return heatTransferCoefficient;
  }

  /**
   * Calculates the two-phase heat transfer coefficient using Shah correlation.
   *
   * <p>
   * The Shah correlation provides enhancement factors for convective heat transfer in two-phase flow. It accounts for
   * the increased turbulence and interfacial effects in gas-liquid flow.
   *
   * @param system the thermodynamic system
   * @param singlePhaseHTC the single-phase heat transfer coefficient [W/(m²·K)]
   * @return the two-phase heat transfer coefficient [W/(m²·K)]
   */
  private double calcTwoPhaseHeatTransferCoefficient(SystemInterface system, double singlePhaseHTC) {
    // Get vapor quality (mass fraction of gas)
    X = system.getPhase(0).getFlowRate("kg/sec") / system.getFlowRate("kg/sec");

    // Protect against edge cases
    if (X <= 0.001 || X >= 0.999) {
      return singlePhaseHTC;
    }

    // Lockhart-Martinelli parameter for turbulent-turbulent flow
    double rhoGas = system.getPhase(0).getDensity("kg/m3");
    // The liquid properties must be read here rather than reused from the pressure
    // drop fields: those are in field units (lb/ft3, cP), are only assigned for a
    // three-phase stream, and otherwise retain whatever a previous increment left.
    double rhoLiq = 0.0;
    double muLiq = 0.0;
    double liquidVolume = 0.0;
    for (int i = 1; i < system.getNumberOfPhases(); i++) {
      double flow = system.getPhase(i).getFlowRate("m3/sec");
      liquidVolume += flow;
      rhoLiq += flow * system.getPhase(i).getDensity("kg/m3");
      muLiq += flow * system.getPhase(i).getViscosity("kg/msec");
    }
    if (liquidVolume > 0.0) {
      rhoLiq /= liquidVolume;
      muLiq /= liquidVolume;
    }
    double muGas = system.getPhase(0).getViscosity("kg/msec");

    if (muLiq <= 0 || rhoLiq <= 0 || muGas <= 0) {
      // Fallback to simple empirical correlation if properties unavailable
      double enhancement = 1.0 + 2.0 * X * (1.0 - X);
      return singlePhaseHTC * enhancement;
    }

    // Martinelli parameter Xtt
    double Xtt = Math.pow((1.0 - X) / X, 0.9) * Math.pow(rhoGas / rhoLiq, 0.5) * Math.pow(muLiq / muGas, 0.1);

    // Shah correlation enhancement factor E
    double E;
    if (Xtt > 0.1) {
      E = 1.0 + 3.8 / Math.pow(Xtt, 0.45);
    } else {
      // High quality region - use modified correlation
      E = 2.0 + 3.0 / Math.pow(Xtt, 0.5);
    }

    // Limit enhancement factor to reasonable range
    E = Math.min(E, 10.0);

    return singlePhaseHTC * E;
  }

  /**
   * Calculates the overall heat transfer coefficient including inner convection, pipe wall conduction, insulation (if
   * present), and outer convection.
   *
   * <p>
   * The overall U-value is based on the inner surface area and accounts for:
   * <ul>
   * <li>Inner convective resistance: 1/h_i</li>
   * <li>Pipe wall conductive resistance: (r_o/r_i) × ln(r_o/r_i) / k_wall</li>
   * <li>Insulation resistance (if present): (r_ins/r_i) × ln(r_ins/r_o) / k_ins</li>
   * <li>Outer convective resistance: (r_o/r_i) / h_o or (r_ins/r_i) / h_o</li>
   * </ul>
   *
   * @param innerHTC the inner heat transfer coefficient [W/(m²·K)]
   * @return the overall heat transfer coefficient based on inner area [W/(m²·K)]
   */
  private double calcOverallHeatTransferCoefficient(double innerHTC) {
    double ri = insideDiameter / 2.0; // inner radius

    // Handle missing pipe thickness - use 1% of diameter as default
    double wallThickness = pipeThickness;
    if (Double.isNaN(wallThickness) || wallThickness <= 0) {
      wallThickness = 0.01 * insideDiameter; // Default: 1% of diameter
    }
    double ro = ri + wallThickness; // outer radius of pipe wall
    double rins = ro + insulationThickness; // outer radius including insulation

    // Inner convective resistance
    double Ri = 1.0 / innerHTC;

    // Pipe wall conductive resistance (cylindrical)
    double Rwall = 0.0;
    if (pipeThickness > 0 && pipeWallThermalConductivity > 0) {
      Rwall = (ri / pipeWallThermalConductivity) * Math.log(ro / ri);
    }

    // Insulation resistance
    double Rins = 0.0;
    if (insulationThickness > 0 && insulationThermalConductivity > 0) {
      Rins = (ri / insulationThermalConductivity) * Math.log(rins / ro);
    }

    // Outer convective resistance
    double Ro = 0.0;
    if (!Double.isNaN(outerHeatTransferCoefficient) && outerHeatTransferCoefficient > 0) {
      double routermost = insulationThickness > 0 ? rins : ro;
      Ro = ri / (outerHeatTransferCoefficient * routermost);
    }

    // Total resistance and overall U-value
    double Rtotal = Ri + Rwall + Rins + Ro;
    return 1.0 / Rtotal;
  }

  /**
   * Sets the outer (external) heat transfer coefficient for calculating overall U-value.
   *
   * <p>
   * This is the convective heat transfer coefficient on the outside of the pipe (or insulation). Typical values:
   * <ul>
   * <li>Still air: 5-10 W/(m²·K)</li>
   * <li>Moving air (wind): 10-50 W/(m²·K)</li>
   * <li>Still water: 100-500 W/(m²·K)</li>
   * <li>Flowing water (subsea): 200-1000 W/(m²·K)</li>
   * </ul>
   *
   * @param coefficient the outer heat transfer coefficient [W/(m²·K)]
   * @throws IllegalArgumentException if coefficient is negative
   */
  @Override
  public void setOuterHeatTransferCoefficient(double coefficient) {
    if (coefficient < 0) {
      throw new IllegalArgumentException("Outer heat transfer coefficient must be non-negative, got: " + coefficient);
    }
    this.outerHeatTransferCoefficient = coefficient;
  }

  /**
   * Gets the outer (external) heat transfer coefficient.
   *
   * @return the outer heat transfer coefficient [W/(m²·K)]
   */
  @Override
  public double getOuterHeatTransferCoefficient() {
    return outerHeatTransferCoefficient;
  }

  /**
   * Sets the pipe wall thermal conductivity.
   *
   * <p>
   * Typical values:
   * <ul>
   * <li>Carbon steel: 45-50 W/(m·K)</li>
   * <li>Stainless steel: 15-20 W/(m·K)</li>
   * <li>Duplex steel: 15-17 W/(m·K)</li>
   * </ul>
   *
   * @param conductivity the thermal conductivity [W/(m·K)]
   */
  public void setPipeWallThermalConductivity(double conductivity) {
    this.pipeWallThermalConductivity = conductivity;
  }

  /**
   * Gets the pipe wall thermal conductivity.
   *
   * @return the thermal conductivity [W/(m·K)]
   */
  public double getPipeWallThermalConductivity() {
    return pipeWallThermalConductivity;
  }

  /**
   * Sets the insulation layer properties.
   *
   * <p>
   * Typical thermal conductivity values:
   * <ul>
   * <li>Mineral wool: 0.03-0.05 W/(m·K)</li>
   * <li>Polyurethane foam: 0.02-0.03 W/(m·K)</li>
   * <li>Polypropylene (wet insulation): 0.22-0.25 W/(m·K)</li>
   * <li>Syntactic foam (subsea): 0.10-0.15 W/(m·K)</li>
   * </ul>
   *
   * @param thickness the insulation thickness [m]
   * @param conductivity the thermal conductivity [W/(m·K)]
   * @throws IllegalArgumentException if thickness or conductivity is negative
   */
  public void setInsulation(double thickness, double conductivity) {
    if (thickness < 0) {
      throw new IllegalArgumentException("Insulation thickness must be non-negative, got: " + thickness);
    }
    if (conductivity < 0) {
      throw new IllegalArgumentException("Insulation thermal conductivity must be non-negative, got: " + conductivity);
    }
    this.insulationThickness = thickness;
    this.insulationThermalConductivity = conductivity;
  }

  /**
   * Gets the insulation thickness.
   *
   * @return the insulation thickness [m]
   */
  @Override
  public double getInsulationThickness() {
    return insulationThickness;
  }

  /**
   * Gets the insulation thermal conductivity.
   *
   * @return the thermal conductivity [W/(m·K)]
   */
  public double getInsulationThermalConductivity() {
    return insulationThermalConductivity;
  }

  /**
   * Enables or disables use of detailed overall heat transfer coefficient calculation.
   *
   * <p>
   * When enabled (true), switches to DETAILED_U mode which includes pipe wall resistance, insulation resistance (if
   * set), and outer convection resistance (if set). When disabled (false), switches to ESTIMATED_INNER_H mode which
   * uses only the inner convective heat transfer coefficient.
   *
   * @param use true to use DETAILED_U mode, false to use ESTIMATED_INNER_H mode
   * @deprecated Use {@link #setHeatTransferMode(HeatTransferMode)} instead
   */
  @Deprecated
  public void setUseOverallHeatTransferCoefficient(boolean use) {
    if (use) {
      this.heatTransferMode = HeatTransferMode.DETAILED_U;
    } else {
      this.heatTransferMode = HeatTransferMode.ESTIMATED_INNER_H;
    }
  }

  /**
   * Gets whether detailed overall heat transfer coefficient is being used.
   *
   * @return true if using DETAILED_U mode
   * @deprecated Use {@link #getHeatTransferMode()} instead
   */
  @Deprecated
  public boolean isUseOverallHeatTransferCoefficient() {
    return heatTransferMode == HeatTransferMode.DETAILED_U;
  }

  /**
   * Calculates the temperature difference between the outlet and inlet of the system.
   *
   * <p>
   * Uses the analytical solution for a pipe with constant wall temperature (like a heat exchanger):
   * </p>
   *
   * <pre>
   * T_out = T_wall + (T_in - T_wall) * exp(-U * A / (m_dot * Cp))
   * </pre>
   *
   * <p>
   * This is derived from the energy balance dQ = U*(T-Ts)*dA = -m_dot*Cp*dT integrated along the pipe length.
   * </p>
   *
   * @param system the thermodynamic system for which the temperature difference is to be calculated
   * @return the temperature difference between the outlet and inlet (negative for cooling)
   */
  public double calcTemperatureDifference(SystemInterface system) {
    double cpLocal = system.getCp("J/kgK");
    double Tmi = system.getTemperature("C");
    double surfaceTemp = getSurfaceTemperatureAtPosition();
    double Ts = surfaceTemp - 273.15;

    // Handle case where surface temperature equals inlet temperature (no heat
    // transfer)
    if (Math.abs(Ts - Tmi) < 0.01) {
      return 0.0;
    }

    // Calculate heat transfer coefficient based on mode
    switch (heatTransferMode) {
    case ADIABATIC:
      // No heat transfer - return 0 temperature difference
      return 0.0;
    case ISOTHERMAL:
      // Constant temperature - return 0 temperature difference
      return 0.0;
    case ESTIMATED_INNER_H:
    case DETAILED_U:
      // Calculate h from flow conditions
      heatTransferCoefficient = estimateHeatTransferCoefficent(system);
      break;
    case SPECIFIED_U:
      // Use the user-specified value (already set)
      break;
    }

    // Protect against zero or negative heat transfer coefficient
    if (heatTransferCoefficient <= 0) {
      return 0.0;
    }

    double massFlowRate = system.getFlowRate("kg/sec");
    if (massFlowRate <= 0) {
      return 0.0;
    }

    // Heat transfer area (inner surface)
    double heatTransferArea = Math.PI * insideDiameter * length;

    // Number of Transfer Units (NTU)
    // NTU = U*A / (m_dot * Cp)
    double NTU = heatTransferCoefficient * heatTransferArea / (massFlowRate * cpLocal);

    // Analytical solution for constant wall temperature:
    // T_out = T_wall + (T_in - T_wall) * exp(-NTU)
    // Therefore: T_out - T_in = (T_wall - T_in) * (1 - exp(-NTU))
    double Tmo = Ts + (Tmi - Ts) * Math.exp(-NTU);

    return Tmo - Tmi;
  }

  /**
   * Calculates the heat balance for the given system.
   *
   * <p>
   * This method calculates the enthalpy change due to:
   * <ul>
   * <li>Gravitational potential energy, with static enthalpy decreasing as elevation increases</li>
   * <li>Wall heat transfer (LMTD method) - when not adiabatic</li>
   * <li>Friction heating - viscous dissipation</li>
   * </ul>
   *
   * <p>
   * The final PHflash operation determines the equilibrium state at the new enthalpy and pressure, which inherently
   * accounts for heat of vaporization/condensation in two-phase flow. Phase changes (liquid evaporation or vapor
   * condensation) are properly handled through the enthalpy balance.
   * </p>
   *
   * @param enthalpy the initial enthalpy of the system
   * @param system the thermodynamic system for which the heat balance is to be calculated
   * @param testOps the thermodynamic operations to be performed
   * @return the calculated enthalpy after performing the heat balance
   */
  public double calcHeatBalance(double enthalpy, SystemInterface system, ThermodynamicOperations testOps) {
    double Cp = system.getCp("J/kgK");
    double massFlowRate = system.getFlowRate("kg/sec");

    // Elevation converts static enthalpy into gravitational potential energy.
    enthalpy -= massFlowRate * 9.80665 * elevation;

    // 1. Wall heat transfer (LMTD-based calculation)
    if (!runAdiabatic) {
      enthalpy = enthalpy + massFlowRate * Cp * calcTemperatureDifference(system);
    }

    // 1b. Direct electrical heating (DEH) - uniform power per metre of pipe.
    // Applied independently of the wall heat loss, which it counteracts.
    if (directElectricalHeatingPowerPerMeter != 0.0) {
      enthalpy = enthalpy + directElectricalHeatingPowerPerMeter * length;
    }

    // The downstream PH flash already evaluates (dT/dP)_h = mu_JT through the EOS.
    // A temperature change at constant enthalpy is not a heat source. Adding m Cp mu_JT dP
    // here would count expansion twice, even when the wall also exchanges heat.

    // 2. Friction heating: viscous dissipation adds energy to the fluid
    // Q_friction = dP_friction * volumetric_flow_rate
    // Note: Use only friction pressure drop, not total (which includes hydrostatic)
    // Hydrostatic pressure change is reversible work, not dissipation
    if (includeFrictionHeating) {
      // frictionPressureLoss is already in bar (after convertSystemUnitToMetric)
      double frictionPressureDropPa = Math.abs(frictionPressureLoss) * 1e5; // bar to Pa
      double volumetricFlowRate = massFlowRate / system.getDensity("kg/m3");
      double frictionHeat = frictionPressureDropPa * volumetricFlowRate;
      enthalpy = enthalpy + frictionHeat;
    }

    // PHflash finds equilibrium at new enthalpy - this inherently handles
    // heat of vaporization/condensation for two-phase flow
    if (!Double.isFinite(enthalpy)) {
      throw new IllegalStateException("Nonfinite pipe enthalpy target");
    }
    testOps.PHflash(enthalpy);
    return enthalpy;
  }

  /**
   * Stores the legacy Joule-Thomson flag for configuration round trips. The pressure-enthalpy flash includes the
   * thermodynamic response to pressure changes for either setting. Isothermal operation holds temperature fixed.
   *
   * @param include legacy preference, with no additional heat term
   */
  public void setIncludeJouleThomsonEffect(boolean include) {
    this.includeJouleThomsonEffect = include;
  }

  /**
   * Returns the stored legacy preference, independent of the selected thermal boundary condition.
   *
   * @return the last configured flag
   * @see #setIncludeJouleThomsonEffect(boolean)
   */
  public boolean isIncludeJouleThomsonEffect() {
    return includeJouleThomsonEffect;
  }

  /**
   * Sets whether to include friction heating in energy calculations.
   *
   * <p>
   * Friction heating accounts for viscous dissipation, where mechanical energy lost to friction is converted to thermal
   * energy in the fluid. The heat added is calculated as: Q_friction = ΔP_friction × Q_volumetric
   * </p>
   *
   * <p>
   * For typical pipeline conditions, friction heating is a small effect (typically 0.01-0.1 K per bar of friction
   * pressure drop) compared to wall heat transfer or Joule-Thomson cooling. However, for high-velocity or long
   * pipelines, it may become significant.
   * </p>
   *
   * @param include true to include friction heating, false otherwise
   */
  public void setIncludeFrictionHeating(boolean include) {
    this.includeFrictionHeating = include;
  }

  /**
   * Inclined-flow liquid-holdup correction applied to the Beggs and Brill holdup.
   *
   * <p>
   * The original Beggs and Brill (1973) correlation is known to over-predict liquid holdup in inclined pipes. Payne et
   * al. (1979) proposed multiplying the inclination-corrected holdup by 0.924 for uphill flow and 0.685 for downhill
   * flow; most commercial multiphase tools offer this as the "Beggs and Brill revised / Payne" option.
   * </p>
   */
  public enum HoldupCorrection {
    /** Holdup as published by Beggs and Brill (1973). */
    NONE,
    /** Payne et al. (1979): x0.924 uphill, x0.685 downhill, no change for horizontal flow. */
    PAYNE
  }

  /**
   * Select the inclined-flow holdup correction.
   *
   * @param correction the correction to apply; {@code null} is treated as {@link HoldupCorrection#NONE}
   */
  public void setHoldupCorrection(HoldupCorrection correction) {
    this.holdupCorrection = correction == null ? HoldupCorrection.NONE : correction;
  }

  /**
   * Get the inclined-flow holdup correction.
   *
   * @return the active correction
   */
  public HoldupCorrection getHoldupCorrection() {
    return holdupCorrection;
  }

  /**
   * Set a calibration multiplier on the liquid holdup (gravity term).
   *
   * <p>
   * Used to match measured pressure drops in the way a vertical-lift-performance match is done in well and network
   * tools: the multiplier scales the holdup after the inclination and optional Payne correction, and the result stays
   * bounded by the no-slip liquid fraction and one. A value of 1.0 leaves the correlation unchanged.
   * </p>
   *
   * @param multiplier positive holdup multiplier
   * @throws IllegalArgumentException if the multiplier is not positive and finite
   */
  public void setHoldupMultiplier(double multiplier) {
    if (!(multiplier > 0.0) || Double.isInfinite(multiplier)) {
      throw new IllegalArgumentException("holdup multiplier must be positive and finite: " + multiplier);
    }
    this.holdupMultiplier = multiplier;
  }

  /**
   * Get the calibration multiplier on the liquid holdup.
   *
   * @return holdup multiplier (1.0 = uncalibrated)
   */
  public double getHoldupMultiplier() {
    return holdupMultiplier;
  }

  /**
   * Set a calibration multiplier on the two-phase friction pressure loss.
   *
   * <p>
   * Scales the frictional term of every increment. A value of 1.0 leaves the correlation unchanged.
   * </p>
   *
   * @param multiplier positive friction multiplier
   * @throws IllegalArgumentException if the multiplier is not positive and finite
   */
  public void setFrictionMultiplier(double multiplier) {
    if (!(multiplier > 0.0) || Double.isInfinite(multiplier)) {
      throw new IllegalArgumentException("friction multiplier must be positive and finite: " + multiplier);
    }
    this.frictionMultiplier = multiplier;
  }

  /**
   * Calibrate the friction multiplier so that the calculated outlet pressure matches a measured one.
   *
   * <p>
   * The outlet pressure falls monotonically as the multiplier rises, so the multiplier is found by bisection on the
   * logarithm of the multiplier. A run that fails because the pressure reaches zero counts as an outlet pressure of
   * zero (multiplier too large). The pipe is left run with the calibrated multiplier.
   * </p>
   *
   * @param targetOutletPressureBara measured outlet pressure in bara
   * @param minMultiplier lowest multiplier to consider, positive
   * @param maxMultiplier highest multiplier to consider, greater than {@code minMultiplier}
   * @param toleranceBar accepted outlet pressure error in bar, positive
   * @return the calibrated friction multiplier
   * @throws IllegalArgumentException if the arguments are invalid or the target pressure lies outside the pressures
   * obtained with the lowest and highest multiplier
   */
  public double calibrateFrictionMultiplier(double targetOutletPressureBara, double minMultiplier, double maxMultiplier,
      double toleranceBar) {
    if (!(minMultiplier > 0.0) || !(maxMultiplier > minMultiplier) || !(toleranceBar > 0.0)) {
      throw new IllegalArgumentException("invalid calibration bounds or tolerance");
    }
    double lo = minMultiplier;
    double hi = maxMultiplier;
    double pLo = outletPressureForFrictionMultiplier(lo);
    double pHi = outletPressureForFrictionMultiplier(hi);
    if (targetOutletPressureBara > pLo + toleranceBar || targetOutletPressureBara < pHi - toleranceBar) {
      throw new IllegalArgumentException("target outlet pressure " + targetOutletPressureBara
          + " bara is outside the range " + pHi + " to " + pLo + " bara reachable with the multiplier bounds");
    }
    double mid = lo;
    for (int i = 0; i < 60; i++) {
      mid = Math.sqrt(lo * hi);
      double p = outletPressureForFrictionMultiplier(mid);
      if (Math.abs(p - targetOutletPressureBara) <= toleranceBar) {
        break;
      }
      if (p > targetOutletPressureBara) {
        lo = mid;
      } else {
        hi = mid;
      }
    }
    outletPressureForFrictionMultiplier(mid);
    return mid;
  }

  /**
   * Run the pipe with a friction multiplier and return the outlet pressure.
   *
   * @param multiplier friction multiplier to apply, positive
   * @return outlet pressure in bara, zero when the calculation fails because the pressure reaches zero
   */
  private double outletPressureForFrictionMultiplier(double multiplier) {
    setFrictionMultiplier(multiplier);
    try {
      run();
      return getOutletStream().getPressure("bara");
    } catch (RuntimeException ex) {
      return 0.0;
    }
  }

  /**
   * Get the calibration multiplier on the two-phase friction pressure loss.
   *
   * @return friction multiplier (1.0 = uncalibrated)
   */
  public double getFrictionMultiplier() {
    return frictionMultiplier;
  }

  /**
   * Apply the selected inclined-flow correction and the calibration multiplier to a correlation holdup.
   *
   * @param holdup inclination-corrected Beggs and Brill holdup
   * @return corrected holdup before the physical bounds are applied
   */
  private double applyHoldupCalibration(double holdup) {
    double corrected = holdup;
    if (holdupCorrection == HoldupCorrection.PAYNE) {
      if (angle > 0.0) {
        corrected *= 0.924;
      } else if (angle < 0.0) {
        corrected *= 0.685;
      }
    }
    return corrected * holdupMultiplier;
  }

  /**
   * Gets whether friction heating is included in energy calculations.
   *
   * <p>
   * When enabled, the energy equation accounts for viscous dissipation, where friction pressure losses are converted to
   * thermal energy in the fluid.
   * </p>
   *
   * @return true if friction heating is included in the energy balance
   * @see #setIncludeFrictionHeating(boolean)
   */
  public boolean isIncludeFrictionHeating() {
    return includeFrictionHeating;
  }

  /**
   * Sets the direct electrical heating (DEH) power delivered to the fluid, distributed uniformly over the pipe length.
   *
   * <p>
   * DEH passes current through the pipe wall to keep the fluid above the hydrate or wax formation temperature. The
   * power set here is the electrical power actually reaching the fluid, so any cable and coating losses must already be
   * deducted. The heat is added to the energy balance independently of the wall heat loss it counteracts, so the fluid
   * warms whenever the DEH power exceeds the loss to the surroundings.
   * </p>
   *
   * @param power total DEH power delivered to the fluid in W, non-negative
   * @throws IllegalArgumentException if power is negative or the pipe length has not been set
   */
  public void setDirectElectricalHeatingPower(double power) {
    if (power < 0) {
      throw new IllegalArgumentException("DEH power must be non-negative, got: " + power);
    }
    if (Double.isNaN(totalLength) || totalLength <= 0) {
      throw new IllegalArgumentException("Pipe length must be set before the total DEH power");
    }
    this.directElectricalHeatingPowerPerMeter = power / totalLength;
  }

  /**
   * Sets the direct electrical heating (DEH) power per metre of pipe.
   *
   * @param powerPerMeter DEH power delivered to the fluid in W/m, non-negative
   * @throws IllegalArgumentException if powerPerMeter is negative
   */
  public void setDirectElectricalHeatingPowerPerMeter(double powerPerMeter) {
    if (powerPerMeter < 0) {
      throw new IllegalArgumentException("DEH power per metre must be non-negative, got: " + powerPerMeter);
    }
    this.directElectricalHeatingPowerPerMeter = powerPerMeter;
  }

  /**
   * Gets the direct electrical heating (DEH) power per metre of pipe.
   *
   * @return DEH power delivered to the fluid in W/m, zero when DEH is not used
   * @see #setDirectElectricalHeatingPower(double)
   */
  public double getDirectElectricalHeatingPowerPerMeter() {
    return directElectricalHeatingPowerPerMeter;
  }

  /**
   * Gets the total direct electrical heating (DEH) power over the pipe length.
   *
   * @return total DEH power delivered to the fluid in W, zero when DEH is not used or the length is unset
   */
  public double getDirectElectricalHeatingPower() {
    if (Double.isNaN(totalLength)) {
      return 0.0;
    }
    return directElectricalHeatingPowerPerMeter * totalLength;
  }

  private void initializeTransientState(UUID id) {
    run(id);

    transientPressureProfile = new ArrayList<>(pressureProfile);
    transientTemperatureProfile = new ArrayList<>(temperatureProfile);

    if (transientTemperatureProfile.size() < numberOfIncrements + 1) {
      double fallbackTemperature;
      if (!transientTemperatureProfile.isEmpty()) {
        fallbackTemperature = transientTemperatureProfile.get(transientTemperatureProfile.size() - 1);
      } else {
        fallbackTemperature = getInletStream().getThermoSystem().getTemperature();
      }
      while (transientTemperatureProfile.size() < numberOfIncrements + 1) {
        transientTemperatureProfile.add(fallbackTemperature);
      }
    }
    transientMassFlowProfile = new ArrayList<>();
    transientVelocityProfile = new ArrayList<>();
    transientDensityProfile = new ArrayList<>();

    crossSectionArea = (Math.PI / 4.0) * Math.pow(insideDiameter, 2.0);
    segmentLengthMeters = totalLength / Math.max(1, numberOfIncrements);

    SystemInterface inlet = getInletStream().getThermoSystem().clone();
    inlet.initProperties();
    double steadyFlow = inlet.getFlowRate("kg/sec");
    double steadyDensity = Math.max(MIN_DENSITY, inlet.getDensity("kg/m3"));
    double baseVelocity = steadyFlow / (steadyDensity * crossSectionArea);
    baseVelocity = Math.max(MIN_TRANSIT_VELOCITY, baseVelocity);

    for (int i = 0; i < transientPressureProfile.size(); i++) {
      transientMassFlowProfile.add(steadyFlow);
    }

    if (mixtureSuperficialVelocityProfile != null && !mixtureSuperficialVelocityProfile.isEmpty()) {
      for (int i = 0; i < numberOfIncrements; i++) {
        double velocityFeetPerSecond = mixtureSuperficialVelocityProfile
            .get(Math.min(i, mixtureSuperficialVelocityProfile.size() - 1));
        transientVelocityProfile.add(Math.max(MIN_TRANSIT_VELOCITY, velocityFeetPerSecond * 0.3048));
      }
    } else {
      for (int i = 0; i < numberOfIncrements; i++) {
        transientVelocityProfile.add(baseVelocity);
      }
    }

    // Seed the cell densities the same way the transient loop evaluates them, so that a
    // converged steady state carried into runTransient() shows no change in stored mass on
    // the first step and therefore stays exactly where it is.
    for (int i = 0; i < numberOfIncrements; i++) {
      double cellPressure = 0.5 * (transientPressureProfile.get(i) + transientPressureProfile.get(i + 1));
      double cellTemperature = 0.5 * (transientTemperatureProfile.get(i) + transientTemperatureProfile.get(i + 1));
      transientDensityProfile.add(transientCellDensity(inlet, cellPressure, cellTemperature, steadyDensity));
    }

    transientInitialized = true;
  }

  private void ensureTransientState(UUID id) {
    if (!transientInitialized || transientPressureProfile == null
        || transientPressureProfile.size() != numberOfIncrements + 1 || transientTemperatureProfile == null
        || transientTemperatureProfile.size() != numberOfIncrements + 1 || transientMassFlowProfile == null
        || transientMassFlowProfile.size() != numberOfIncrements + 1 || transientVelocityProfile == null
        || transientVelocityProfile.size() != numberOfIncrements || transientDensityProfile == null
        || transientDensityProfile.size() != numberOfIncrements) {
      initializeTransientState(id);
      return;
    }
    if (Double.isNaN(crossSectionArea)) {
      crossSectionArea = (Math.PI / 4.0) * Math.pow(insideDiameter, 2.0);
    }
    if (Double.isNaN(segmentLengthMeters) || segmentLengthMeters <= 0) {
      segmentLengthMeters = totalLength / Math.max(1, numberOfIncrements);
    }
  }

  /**
   * Calculates friction pressure drop for transient simulation. Uses simplified correlations that don't depend on
   * steady-state flow regime detection.
   *
   * @param velocity mixture velocity in m/s
   * @param density mixture density in kg/m3
   * @param viscosity mixture viscosity in Pa.s (not cP)
   * @param segmentLength length of segment in m
   * @return friction pressure drop in bar
   */
  private double calcTransientFrictionPressureDrop(double velocity, double density, double viscosity,
      double segmentLength) {
    if (velocity < MIN_TRANSIT_VELOCITY || density < MIN_DENSITY || viscosity <= 0) {
      return 0.0;
    }

    // Calculate Reynolds number
    double Re = density * Math.abs(velocity) * insideDiameter / viscosity;

    // Calculate friction factor
    double f;
    double E = pipeWallRoughness / insideDiameter;

    if (Re < 1e-10) {
      f = 0.0;
    } else if (Re < 2300) {
      // Laminar flow
      f = 64.0 / Re;
    } else if (Re < 4000) {
      // Transition zone
      double fLaminar = 64.0 / 2300.0;
      double fTurbulent = Math.pow(1 / (-1.8 * Math.log10(Math.pow(E / 3.7, 1.11) + (6.9 / 4000.0))), 2);
      f = fLaminar + (fTurbulent - fLaminar) * (Re - 2300.0) / 1700.0;
    } else {
      // Turbulent flow - Haaland equation
      f = Math.pow(1 / (-1.8 * Math.log10(Math.pow(E / 3.7, 1.11) + (6.9 / Re))), 2);
    }

    // Darcy-Weisbach: ΔP = f * (L/D) * (ρv²/2)
    // Result in Pa, convert to bar
    double dpFrictionPa = f * (segmentLength / insideDiameter) * (density * velocity * velocity / 2.0);
    return dpFrictionPa / 1e5; // Convert Pa to bar
  }

  /**
   * Calculates hydrostatic pressure drop for transient simulation.
   *
   * @param density mixture density in kg/m3
   * @param elevationChange elevation change in m (positive = uphill)
   * @return hydrostatic pressure drop in bar
   */
  private double calcTransientHydrostaticPressureDrop(double density, double elevationChange) {
    // ΔP_hydro = ρ * g * Δh
    // Result in Pa, convert to bar
    double dpHydroPa = density * 9.81 * elevationChange;
    return dpHydroPa / 1e5; // Convert Pa to bar
  }

  /**
   * Mixture density of one transient cell, flashed at that cell's own pressure and temperature.
   *
   * <p>
   * The stored mass of a cell is what makes a pipeline pack and drain, so its density has to follow the cell state
   * rather than being carried over from the neighbouring cell.
   * </p>
   *
   * @param template a system carrying the feed composition, must not be null
   * @param pressure cell pressure in bara, must be positive
   * @param temperature cell temperature in K, must be positive
   * @param fallback density to return if the flash fails, in kg/m3
   * @return cell mixture density in kg/m3
   */
  private double transientCellDensity(SystemInterface template, double pressure, double temperature, double fallback) {
    if (pressure <= 0.0 || temperature <= 0.0) {
      return Math.max(MIN_DENSITY, fallback);
    }
    try {
      SystemInterface cell = template.clone();
      cell.setPressure(pressure);
      cell.setTemperature(temperature);
      new ThermodynamicOperations(cell).TPflash();
      cell.initProperties();
      double density = cell.getDensity("kg/m3");
      if (Double.isNaN(density) || density <= 0.0) {
        return Math.max(MIN_DENSITY, fallback);
      }
      return Math.max(MIN_DENSITY, density);
    } catch (RuntimeException ex) {
      logger.debug("Transient cell flash failed at {} bara / {} K on '{}'", pressure, temperature, getName());
      return Math.max(MIN_DENSITY, fallback);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (getCalculateSteadyState()) {
      run(id);
      increaseTime(dt);
      return;
    }
    ensureTransientState(id);

    SystemInterface inletSystem = getInletStream().getThermoSystem().clone();
    inletSystem.initProperties();

    double inletPressureBoundary = inletSystem.getPressure();
    double inletTemperatureBoundary = inletSystem.getTemperature();
    double inletMassFlowBoundary = inletSystem.getFlowRate("kg/sec");
    double inletDensityBoundary = Math.max(MIN_DENSITY, inletSystem.getDensity("kg/m3"));
    double inletViscosityBoundary = inletSystem.getViscosity("kg/msec"); // Pa.s

    double inletVelocity = inletMassFlowBoundary / (inletDensityBoundary * crossSectionArea);
    inletVelocity = Math.max(MIN_TRANSIT_VELOCITY, inletVelocity);

    // Segment elevation change (same for all segments)
    double segmentElevation = totalElevation / Math.max(1, numberOfIncrements);

    List<Double> updatedPressure = new ArrayList<>(transientPressureProfile);
    List<Double> updatedTemperature = new ArrayList<>(transientTemperatureProfile);
    List<Double> updatedMassFlow = new ArrayList<>(transientMassFlowProfile);
    List<Double> updatedVelocity = new ArrayList<>(transientVelocityProfile);
    List<Double> updatedDensity = new ArrayList<>(transientDensityProfile);

    // Store viscosity for friction calculations
    // Use inlet viscosity for all segments - viscosity changes relatively slowly
    // compared to density and pressure in typical pipeline conditions.
    // A more rigorous approach would require full thermodynamic flash at each
    // segment.
    List<Double> segmentViscosities = new ArrayList<>();
    for (int i = 0; i < numberOfIncrements; i++) {
      // Use inlet viscosity as best estimate - avoids incorrect density-ratio scaling
      // which would give wrong trends (gas viscosity increases with T, opposite of
      // density)
      segmentViscosities.add(inletViscosityBoundary);
    }

    updatedPressure.set(0, inletPressureBoundary);
    updatedTemperature.set(0, inletTemperatureBoundary);
    updatedMassFlow.set(0, inletMassFlowBoundary);

    for (int segment = 0; segment < numberOfIncrements; segment++) {
      // Get upstream values - use already-updated values for processed segments
      double upstreamPressure = updatedPressure.get(segment);
      double upstreamTemperature = updatedTemperature.get(segment);
      double upstreamMassFlow = updatedMassFlow.get(segment);

      // Get current downstream values from previous state
      double downstreamPressure = transientPressureProfile.get(segment + 1);
      double downstreamTemperature = transientTemperatureProfile.get(segment + 1);
      double downstreamMassFlow = transientMassFlowProfile.get(segment + 1);

      // Get segment properties
      double segmentDensity = transientDensityProfile.get(segment);
      double segmentVelocity = transientVelocityProfile.get(segment);
      double segmentViscosity = segmentViscosities.get(segment);
      segmentVelocity = Math.max(MIN_TRANSIT_VELOCITY, segmentVelocity);

      // Calculate transit time and relaxation factor
      double tau = segmentLengthMeters / segmentVelocity;
      double relaxation = tau > 0.0 ? Math.min(1.0, dt / tau) : 1.0;

      // Calculate pressure losses for this segment
      double dpFriction = calcTransientFrictionPressureDrop(segmentVelocity, segmentDensity, segmentViscosity,
          segmentLengthMeters);
      double dpHydrostatic = calcTransientHydrostaticPressureDrop(segmentDensity, segmentElevation);
      double totalSegmentDp = dpFriction + dpHydrostatic;

      // Wave transport with pressure losses:
      // The advected pressure is reduced by friction and hydrostatic losses
      double advectedPressure = upstreamPressure - totalSegmentDp;

      // Apply relaxation for wave propagation
      double newDownstreamPressure = downstreamPressure + relaxation * (advectedPressure - downstreamPressure);

      // Ensure pressure doesn't go negative
      newDownstreamPressure = Math.max(0.1, newDownstreamPressure);
      updatedPressure.set(segment + 1, newDownstreamPressure);

      // Mass flow propagation. With only an inlet boundary condition there is nothing to
      // drive line packing, so the flow is transported rather than accumulated; see the
      // class documentation for what this scheme can and cannot represent.
      double newMassFlow = downstreamMassFlow + relaxation * (upstreamMassFlow - downstreamMassFlow);
      updatedMassFlow.set(segment + 1, newMassFlow);

      // Temperature propagation with advective transport and heat transfer
      double advectedTemperature = upstreamTemperature;

      // Apply heat transfer if not adiabatic and surface temperature is set
      if (heatTransferMode != HeatTransferMode.ADIABATIC && heatTransferMode != HeatTransferMode.ISOTHERMAL) {
        // Calculate surface temperature at this segment position
        double segmentElevationAtPosition = segmentElevation * segment;
        double Twall;
        if (formationTemperatureGradient != 0.0 && !Double.isNaN(surfaceTemperatureAtInlet)) {
          Twall = surfaceTemperatureAtInlet + formationTemperatureGradient * segmentElevationAtPosition;
        } else if (!Double.isNaN(constantSurfaceTemperature) && constantSurfaceTemperature > 0) {
          Twall = constantSurfaceTemperature;
        } else {
          Twall = Double.NaN;
        }
        if (!Double.isNaN(Twall) && Twall > 0) {
          // Calculate heat transfer using NTU-effectiveness method
          double Tin = advectedTemperature; // in Kelvin

          // Get heat transfer coefficient (use specified or estimate)
          double U = heatTransferCoefficient;
          if (U <= 0 || Double.isNaN(U)) {
            U = 25.0; // Default reasonable value W/(m²·K) for subsea pipe
          }

          // Heat transfer area for this segment
          double A = Math.PI * insideDiameter * segmentLengthMeters;

          // Estimate Cp from inlet (simplified - full approach would need flash)
          double segmentCp = inletSystem.getCp("J/kgK");
          double segmentMassFlow = Math.max(1e-6, newMassFlow);

          // NTU = U*A / (m_dot * Cp)
          double NTU = U * A / (segmentMassFlow * segmentCp);

          // Analytical solution: T_out = T_wall + (T_in - T_wall) * exp(-NTU)
          advectedTemperature = Twall + (Tin - Twall) * Math.exp(-NTU);
        }
      }

      // Apply relaxation for wave propagation
      updatedTemperature.set(segment + 1,
          downstreamTemperature + relaxation * (advectedTemperature - downstreamTemperature));
    }

    // ===== Second pass: cell properties from the cell's own state =====
    // The density of a cell follows from its own pressure and temperature through the
    // equation of state. Relaxing it towards the upstream density instead drives the
    // profile towards a uniform value that a real line does not have, and that is what
    // made a converged steady state drift when it was marched in time with the boundary
    // conditions held constant.
    for (int segment = 0; segment < numberOfIncrements; segment++) {
      double cellPressure = 0.5 * (updatedPressure.get(segment) + updatedPressure.get(segment + 1));
      double cellTemperature = 0.5 * (updatedTemperature.get(segment) + updatedTemperature.get(segment + 1));
      double newDensity = transientCellDensity(inletSystem, cellPressure, cellTemperature,
          transientDensityProfile.get(segment));
      updatedDensity.set(segment, newDensity);

      double velocity = updatedMassFlow.get(segment + 1) / (newDensity * crossSectionArea);
      updatedVelocity.set(segment, Math.max(MIN_TRANSIT_VELOCITY, velocity));
    }

    // Update transient profiles
    transientPressureProfile = updatedPressure;
    transientTemperatureProfile = updatedTemperature;
    transientMassFlowProfile = updatedMassFlow;
    transientVelocityProfile = updatedVelocity;
    transientDensityProfile = updatedDensity;

    // Update steady-state profiles for output
    pressureProfile = new ArrayList<>(transientPressureProfile);
    temperatureProfile = new ArrayList<>(transientTemperatureProfile);

    pressureDropProfile = new ArrayList<>();
    pressureDropProfile.add(0.0);
    for (int i = 0; i < numberOfIncrements; i++) {
      pressureDropProfile.add(transientPressureProfile.get(i) - transientPressureProfile.get(i + 1));
    }

    mixtureSuperficialVelocityProfile = new ArrayList<>();
    for (int i = 0; i < numberOfIncrements; i++) {
      mixtureSuperficialVelocityProfile.add(transientVelocityProfile.get(i) / 0.3048);
    }

    mixtureDensityProfile = new ArrayList<>(transientDensityProfile);

    double outletPressure = transientPressureProfile.get(transientPressureProfile.size() - 1);
    double outletTemperature = transientTemperatureProfile.get(transientTemperatureProfile.size() - 1);
    double outletMassFlow = transientMassFlowProfile.get(transientMassFlowProfile.size() - 1);

    SystemInterface outletSystem = system;
    if (outletSystem == null) {
      outletSystem = inletSystem.clone();
    } else {
      outletSystem = outletSystem.clone();
    }
    outletSystem.setPressure(outletPressure);
    outletSystem.setTemperature(outletTemperature);
    outletSystem.setTotalFlowRate(outletMassFlow, "kg/sec");
    outletSystem.setMolarComposition(inletSystem.getMolarComposition());
    // Composition assignment resets phase information. Restore equilibrium at the
    // transported outlet state before publishing phase flows and properties.
    new ThermodynamicOperations(outletSystem).TPflash();
    outletSystem.initProperties();

    system = outletSystem;
    outStream.setThermoSystem(outletSystem);
    outStream.setCalculationIdentifier(id);

    totalPressureDrop = transientPressureProfile.get(0) - outletPressure;
    pressureOut = outletPressure;
    temperatureOut = outletTemperature;

    increaseTime(dt);
  }

  /**
   * getInletSuperficialVelocity.
   *
   * @return a double
   */
  public double getInletSuperficialVelocity() {
    return getInletStream().getThermoSystem().getFlowRate("kg/sec")
        / getInletStream().getThermoSystem().getDensity("kg/m3") / (Math.PI / 4.0 * Math.pow(insideDiameter, 2.0));
  }

  /**
   * Getter for the field <code>heatTransferCoefficient</code>.
   *
   * @return the heat transfer coefficient
   */
  @Override
  public double getHeatTransferCoefficient() {
    return heatTransferCoefficient;
  }

  /**
   * getOutletSuperficialVelocity.
   *
   * @return a double
   */
  public double getOutletSuperficialVelocity() {
    return getSegmentMixtureSuperficialVelocity(numberOfIncrements);
  }

  /**
   * getNumberOfIncrements.
   *
   * @return a double
   */
  @Override
  public int getNumberOfIncrements() {
    return numberOfIncrements;
  }

  /**
   * Getter for the field <code>angle</code>.
   *
   * @return angle in degrees
   */
  @Override
  public double getAngle() {
    return angle;
  }

  /** {@inheritDoc} */
  @Override
  public double getLength() {
    return totalLength;
  }

  /** {@inheritDoc} */
  @Override
  public double getElevation() {
    return totalElevation;
  }

  /** {@inheritDoc} */
  @Override
  public double getDiameter() {
    return insideDiameter;
  }

  /** {@inheritDoc} */
  @Override
  public double getPipeWallRoughness() {
    return pipeWallRoughness;
  }

  /**
   * Calculate the total equivalent length from all fittings using this pipe's actual internal diameter.
   *
   * @return equivalent length from fittings in meters
   */
  @Override
  public double getEquivalentLength() {
    if (!useFittings || fittings.isEmpty()) {
      return 0.0;
    }
    return fittings.getTotalEquivalentLength(insideDiameter);
  }

  /**
   * Get the effective pipe length used for pressure-drop calculations.
   *
   * @return straight pipe length plus fittings equivalent length in meters
   */
  @Override
  public double getEffectiveLength() {
    return totalLength + getEquivalentLength();
  }

  /**
   * Get the flow regime as an enum.
   *
   * @return flow regime enum value
   */
  public FlowRegime getFlowRegimeEnum() {
    return regime;
  }

  /** {@inheritDoc} */
  @Override
  public String getFlowRegime() {
    return regime != null ? regime.toString() : "UNKNOWN";
  }

  /**
   * Getter for the field <code>LastSegmentPressureDrop</code>.
   *
   * @return pressure drop last segment
   */
  public double getLastSegmentPressureDrop() {
    return pressureDrop;
  }

  /** {@inheritDoc} */
  @Override
  public double getPressureDrop() {
    return totalPressureDrop;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getPressureProfile() {
    if (pressureProfile == null) {
      return new double[0];
    }
    double[] result = new double[pressureProfile.size()];
    for (int i = 0; i < pressureProfile.size(); i++) {
      result[i] = pressureProfile.get(i);
    }
    return result;
  }

  /**
   * Get the pressure profile as a list.
   *
   * @return list of pressure values
   */
  public List<Double> getPressureProfileList() {
    return new ArrayList<>(pressureProfile);
  }

  /**
   * getSegmentPressure.
   *
   * @param index segment number
   * @return segment pressure as double
   */
  public Double getSegmentPressure(int index) {
    if (index >= 0 && index < pressureProfile.size()) {
      return pressureProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * Get Pressure drop profile.
   *
   * @return ArrayList of pressure drop profile.
   */
  public List<Double> getPressureDropProfile() {
    return new ArrayList<>(pressureDropProfile);
  }

  /**
   * getSegmentPressureDrop.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentPressureDrop(int index) {
    if (index >= 0 && index < pressureDropProfile.size()) {
      return pressureDropProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /** {@inheritDoc} */
  @Override
  public double[] getTemperatureProfile() {
    if (temperatureProfile == null) {
      return new double[0];
    }
    double[] result = new double[temperatureProfile.size()];
    for (int i = 0; i < temperatureProfile.size(); i++) {
      result[i] = temperatureProfile.get(i);
    }
    return result;
  }

  /**
   * Get the temperature profile as a list.
   *
   * @return list of temperatures
   */
  public List<Double> getTemperatureProfileList() {
    return new ArrayList<>(temperatureProfile);
  }

  /**
   * getSegmentTemperature.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentTemperature(int index) {
    if (index >= 0 && index < temperatureProfile.size()) {
      return temperatureProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * Getter for the field <code>flowRegimeProfile</code>.
   *
   * @return list of flow regime names
   */
  public List<FlowRegime> getFlowRegimeProfileList() {
    return new ArrayList<>(flowRegimeProfile);
  }

  /**
   * getSegmentFlowRegime.
   *
   * @param index segment number
   * @return String
   */
  public FlowRegime getSegmentFlowRegime(int index) {
    if (index >= 0 && index < flowRegimeProfile.size()) {
      return flowRegimeProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * Getter for the field <code>liquidSuperficialVelocityProfile</code>.
   *
   * @return list of liquid superficial velocity profile
   */
  public List<Double> getLiquidSuperficialVelocityProfile() {
    return new ArrayList<>(liquidSuperficialVelocityProfile);
  }

  /**
   * Getter for the field <code>gasSuperficialVelocityProfile</code>.
   *
   * @return list of gas superficial velocities
   */
  public List<Double> getGasSuperficialVelocityProfile() {
    return new ArrayList<>(gasSuperficialVelocityProfile);
  }

  /**
   * Getter for the field <code>mixtureSuperficialVelocityProfile</code>.
   *
   * @return list of mixture superficial velocity profile
   */
  public List<Double> getMixtureSuperficialVelocityProfile() {
    return new ArrayList<>(mixtureSuperficialVelocityProfile);
  }

  /**
   * Getter for the field <code>mixtureViscosityProfile</code>.
   *
   * @return no-slip mixture viscosity by segment in cP (mPa s)
   */
  public List<Double> getMixtureViscosityProfile() {
    return new ArrayList<>(mixtureViscosityProfile);
  }

  /**
   * Getter for the field <code>mixtureDensityProfile</code>.
   *
   * @return list of density profile
   */
  public List<Double> getMixtureDensityProfile() {
    return new ArrayList<>(mixtureDensityProfile);
  }

  /**
   * Getter for the field <code>liquidDensityProfile</code>.
   *
   * @return a {@link java.util.List} object
   */
  public List<Double> getLiquidDensityProfile() {
    return new ArrayList<>(liquidDensityProfile);
  }

  /** {@inheritDoc} */
  @Override
  public double[] getLiquidHoldupProfile() {
    if (liquidHoldupProfile == null) {
      return new double[0];
    }
    double[] result = new double[liquidHoldupProfile.size()];
    for (int i = 0; i < liquidHoldupProfile.size(); i++) {
      result[i] = liquidHoldupProfile.get(i);
    }
    return result;
  }

  /**
   * Get the liquid holdup profile as a list.
   *
   * @return list of hold-up values
   */
  public List<Double> getLiquidHoldupProfileList() {
    return new ArrayList<>(liquidHoldupProfile);
  }

  /**
   * Getter for the field <code>mixtureReynoldsNumber</code>.
   *
   * @return list of reynold numbers
   */
  public List<Double> getMixtureReynoldsNumber() {
    return new ArrayList<>(mixtureReynoldsNumber);
  }

  /**
   * Getter for the field <code>lengthProfile</code>.
   *
   * @return list of length profile
   */
  public List<Double> getLengthProfile() {
    return new ArrayList<>(lengthProfile);
  }

  /**
   * Getter for the field <code>incrementsProfile</code>.
   *
   * @return list of increments profile
   */
  public List<Integer> getIncrementsProfile() {
    return new ArrayList<>(incrementsProfile);
  }

  /**
   * Getter for the field <code>elevationProfile</code>.
   *
   * @return list of elevation profile
   */
  public List<Double> getElevationProfile() {
    return new ArrayList<>(elevationProfile);
  }

  /**
   * getSegmentLiquidSuperficialVelocity.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentLiquidSuperficialVelocity(int index) {
    if (index >= 0 && index < liquidSuperficialVelocityProfile.size()) {
      return liquidSuperficialVelocityProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * getSegmentGasSuperficialVelocity.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentGasSuperficialVelocity(int index) {
    if (index >= 0 && index < gasSuperficialVelocityProfile.size()) {
      return gasSuperficialVelocityProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * getSegmentMixtureSuperficialVelocity.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentMixtureSuperficialVelocity(int index) {
    if (index >= 0 && index < mixtureSuperficialVelocityProfile.size()) {
      return mixtureSuperficialVelocityProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * Get the no-slip mixture viscosity.
   *
   * @param index segment number
   * @return viscosity in cP (mPa s)
   */
  public Double getSegmentMixtureViscosity(int index) {
    if (index >= 0 && index < mixtureViscosityProfile.size()) {
      return mixtureViscosityProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * getSegmentMixtureDensity.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentMixtureDensity(int index) {
    if (index >= 0 && index < mixtureDensityProfile.size()) {
      return mixtureDensityProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * getSegmentLiquidDensity.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentLiquidDensity(int index) {
    if (index >= 0 && index < liquidDensityProfile.size()) {
      return liquidDensityProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * getSegmentLiquidHoldup.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentLiquidHoldup(int index) {
    if (index >= 0 && index < liquidHoldupProfile.size()) {
      return liquidHoldupProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * getSegmentMixtureReynoldsNumber.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentMixtureReynoldsNumber(int index) {
    if (index >= 0 && index < mixtureReynoldsNumber.size()) {
      return mixtureReynoldsNumber.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * getSegmentLength.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentLength(int index) {
    if (index >= 0 && index < lengthProfile.size()) {
      return lengthProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  /**
   * getSegmentElevation.
   *
   * @param index segment number
   * @return Double
   */
  public Double getSegmentElevation(int index) {
    if (index >= 0 && index < elevationProfile.size()) {
      return elevationProfile.get(index);
    } else {
      throw new IndexOutOfBoundsException("Index is out of bounds.");
    }
  }

  // ============================================================================
  // Flow-Induced Vibration (FIV) Calculations
  // ============================================================================

  /** Support arrangement for FIV calculations. */
  private String supportArrangement = "Medium stiff";

  /** Maximum design velocity in m/s. */
  private double maxDesignVelocity = 20.0;

  /** Maximum design LOF value. */
  private double maxDesignLOF = 1.0;

  /** Maximum design FRMS value. */
  private double maxDesignFRMS = 500.0;

  /** Maximum design AIV (Acoustic-Induced Vibration) power level in kW. */
  private double maxDesignAIV = 25.0;

  /**
   * Rhone-Poulenc velocity calculator. When non-null, maximum velocity is determined from the Rhone-Poulenc curves
   * instead of API RP 14E.
   */
  private RhonePoulencVelocity rhonePoulencVelocity = null;

  /** SI coefficient for the no-slip screen. Zero preserves the legacy default on older serialized pipes. */
  private volatile double erosionalCFactorSI;

  /**
   * Get support arrangement for FIV calculations.
   *
   * @return support arrangement (Stiff, Medium stiff, Medium, Flexible)
   */
  public String getSupportArrangement() {
    return supportArrangement;
  }

  /**
   * Set support arrangement for FIV calculations.
   *
   * @param arrangement support arrangement (Stiff, Medium stiff, Medium, Flexible)
   */
  public void setSupportArrangement(String arrangement) {
    this.supportArrangement = arrangement;
  }

  /**
   * Set C in the US customary units of API RP 14E, section 2.5(a)(1). For example, use 100 for a continuous-service
   * screen or 125 for intermittent service where applicable. The explicit velocity and profile overloads still take SI
   * coefficients. Rhone-Poulenc retains priority when enabled.
   *
   * @param cFactor coefficient for velocity in ft/s and no-slip density in lb/ft3
   * @throws IllegalArgumentException if the converted coefficient is non-positive or non-finite
   */
  public void setApiRp14eCFactor(double cFactor) {
    // Convert both ft/s and lb/ft3. With the exact foot and pound definitions the multiplier
    // simplifies to sqrt(kg per lb / metres per ft), approximately 1.2199.
    double converted = cFactor * Math.sqrt(0.45359237 / 0.3048);
    if (!Double.isFinite(converted) || converted <= 0.0) {
      throw new IllegalArgumentException("API RP 14E C-factor must be positive and finite in SI units");
    }
    erosionalCFactorSI = converted;
    clearCapacityConstraints();
  }

  /**
   * Get the effective coefficient for the erosional velocity and profile ratio.
   *
   * @return SI coefficient for m/s and kg/m3, default 100 (about 82 in US customary units)
   */
  public double getErosionalCFactorSI() {
    return erosionalCFactorSI > 0.0 ? erosionalCFactorSI : 100.0;
  }

  /**
   * Calculate erosional velocity per API RP 14E.
   *
   * <p>
   * The erosional velocity is calculated using the formula:
   * </p>
   *
   * <pre>
   * V_e = C / sqrt(rho_mix)
   * </pre>
   *
   * <p>
   * where rho_mix is the no-slip (homogeneous) mixture density of the same increment that {@link #getMixtureVelocity()}
   * refers to. Using the same no-slip basis for the velocity and the density keeps the ratio
   * {@link #getMixtureVelocity()} / {@link #getErosionalVelocity()} consistent with a single-flash calculation of the
   * stream.
   * </p>
   *
   * <p>
   * The C-factor is used with SI units (rho in kg/m3, velocity in m/s). An API RP 14E C-factor of 100 in US customary
   * units (ft/s, lb/ft3) corresponds to about 122 here, and 150 to about 183.
   * </p>
   *
   * @param cFactor erosional C-factor on the SI basis (default 100 is 18 percent more conservative than API RP 14E C =
   * 100)
   * @return erosional velocity in m/s
   */
  public double getErosionalVelocity(double cFactor) {
    double density = getNoSlipMixtureDensity();
    return density > 0 ? cFactor / Math.sqrt(density) : 0.0;
  }

  /**
   * Get the no-slip (homogeneous) mixture density of the last calculated increment.
   *
   * <p>
   * The density is taken from the mixture density profile, which stores the no-slip density used for the friction
   * calculation. Before the pipe has been run the inlet fluid density is used.
   * </p>
   *
   * @return no-slip mixture density in kg/m3, or 0 when it is not available
   */
  public double getNoSlipMixtureDensity() {
    if (mixtureDensityProfile != null && !mixtureDensityProfile.isEmpty()) {
      double density = mixtureDensityProfile.get(mixtureDensityProfile.size() - 1);
      if (density > 0 && !Double.isNaN(density)) {
        return density;
      }
    }
    if (getInletStream() != null && getInletStream().getFluid() != null) {
      double density = getInletStream().getFluid().getDensity("kg/m3");
      return density > 0 && !Double.isNaN(density) ? density : 0.0;
    }
    return 0.0;
  }

  /**
   * Maximum ratio of mixture velocity to API RP 14E erosional velocity along the pipe.
   *
   * <p>
   * For every increment the superficial mixture velocity is divided by C / sqrt(rho) with the no-slip mixture density
   * of the same increment. The maximum is returned, so a value above 1 means that the erosional limit is exceeded
   * somewhere along the line.
   * </p>
   *
   * @param cFactor erosional C-factor (same unit basis as {@link #getErosionalVelocity(double)})
   * @return maximum velocity ratio along the pipe, or NaN when no profile is available
   */
  public double getMaxErosionalVelocityRatio(double cFactor) {
    if (mixtureDensityProfile == null || mixtureSuperficialVelocityProfile == null) {
      return Double.NaN;
    }
    int n = Math.min(mixtureDensityProfile.size(), mixtureSuperficialVelocityProfile.size());
    double max = Double.NaN;
    for (int i = 0; i < n; i++) {
      double rho = mixtureDensityProfile.get(i);
      double velocity = mixtureSuperficialVelocityProfile.get(i);
      if (rho > 0 && cFactor > 0 && !Double.isNaN(velocity)) {
        double ratio = velocity * Math.sqrt(rho) / cFactor;
        if (Double.isNaN(max) || ratio > max) {
          max = ratio;
        }
      }
    }
    return max;
  }

  /**
   * Get the maximum profile ratio with the same coefficient as {@link #getErosionalVelocity()}.
   *
   * @return maximum velocity ratio along the pipe, or NaN when no profile is available
   */
  public double getMaxErosionalVelocityRatio() {
    return getMaxErosionalVelocityRatio(getErosionalCFactorSI());
  }

  /**
   * Calculate erosional velocity using the configured SI coefficient (legacy default 100). Use
   * {@link #setApiRp14eCFactor(double)} to specify C in US customary units.
   *
   * @return erosional velocity in m/s
   */
  public double getErosionalVelocity() {
    return getErosionalVelocity(getErosionalCFactorSI());
  }

  /**
   * Get the mixture velocity in m/s.
   *
   * @return mixture superficial velocity in m/s
   */
  public double getMixtureVelocity() {
    // supMixVel is stored in ft/s internally, convert to m/s
    return supMixVel / 3.2808399;
  }

  /**
   * Calculate Likelihood of Failure (LOF) for flow-induced vibration.
   *
   * <p>
   * LOF interpretation:
   * </p>
   * <ul>
   * <li>&lt; 0.5: Low risk - acceptable</li>
   * <li>0.5 - 1.0: Medium risk - monitoring recommended</li>
   * <li>&gt; 1.0: High risk - design review required</li>
   * </ul>
   *
   * @return LOF value (dimensionless)
   */
  public double calculateLOF() {
    double mixVelocity = getMixtureVelocity();
    if (mixVelocity <= 0 || Double.isNaN(mixVelocity)) {
      return Double.NaN;
    }

    // Get mixture density in kg/m³
    double densityKgM3;
    if (mixtureDensity > 0) {
      densityKgM3 = mixtureDensity * 16.0185; // lb/ft³ to kg/m³
    } else if (getInletStream() != null && getInletStream().getFluid() != null) {
      densityKgM3 = getInletStream().getFluid().getDensity("kg/m3");
    } else {
      return Double.NaN;
    }

    // Calculate gas volume fraction (GVF)
    double GVF = 1.0 - inputVolumeFractionLiquid;
    if (Double.isNaN(GVF)) {
      GVF = 0.9; // Assume mostly gas
    }

    // Calculate flow velocity factor (FVF)
    double FVF = 1.0;
    if (GVF > 0.88) {
      if (GVF > 0.99) {
        // Gas-only: use viscosity-based correction
        double viscosity = 0.001; // Default gas viscosity
        if (getInletStream() != null && getInletStream().getFluid() != null) {
          try {
            viscosity = getInletStream().getFluid().getViscosity("kg/msec");
          } catch (Exception e) {
            // Use default
          }
        }
        FVF = Math.sqrt(viscosity / Math.sqrt(0.001));
      } else {
        FVF = -27.882 * GVF * GVF + 45.545 * GVF - 17.495;
      }
    } else if (GVF < 0.2) {
      FVF = 0.2 + 4 * GVF;
    }

    // External diameter in mm
    double outerDiameter;
    if (insideDiameter > 0 && pipeThickness > 0) {
      outerDiameter = (insideDiameter + 2 * pipeThickness) * 1000.0; // m to mm
    } else {
      // Estimate OD from ID with typical 5% wall thickness
      outerDiameter = insideDiameter * 1.1 * 1000.0; // m to mm
    }
    // Convert from internal ft units if needed
    if (outerDiameter > 100) {
      // Already in mm
    } else {
      outerDiameter = outerDiameter / 3.2808399 * 1000.0; // ft to mm
    }

    // Wall thickness in mm
    double wallThicknessMM;
    if (pipeThickness > 0) {
      wallThicknessMM = pipeThickness * 1000.0;
    } else {
      wallThicknessMM = outerDiameter * 0.05; // Assume 5% D/t ratio
    }
    if (wallThicknessMM < 1.0) {
      wallThicknessMM = outerDiameter * 0.05;
    }

    // Support arrangement coefficients
    double alpha;
    double beta;
    if ("Stiff".equals(supportArrangement)) {
      alpha = 446187 + 646 * outerDiameter + 9.17E-4 * outerDiameter * outerDiameter * outerDiameter;
      beta = 0.1 * Math.log(outerDiameter) - 1.3739;
    } else if ("Medium stiff".equals(supportArrangement)) {
      alpha = 283921 + 370 * outerDiameter;
      beta = 0.1106 * Math.log(outerDiameter) - 1.501;
    } else if ("Medium".equals(supportArrangement)) {
      alpha = 150412 + 209 * outerDiameter;
      beta = 0.0815 * Math.log(outerDiameter) - 1.3269;
    } else {
      // Flexible
      alpha = 41.21 * Math.log(outerDiameter) + 49397;
      beta = 0.0815 * Math.log(outerDiameter) - 1.3842;
    }

    double diameterOverThickness = outerDiameter / wallThicknessMM;
    double Fv = alpha * Math.pow(diameterOverThickness, beta);

    return densityKgM3 * mixVelocity * mixVelocity * FVF / Fv;
  }

  /**
   * Calculate Flow-induced vibration RMS (FRMS).
   *
   * <p>
   * FRMS provides an alternative measure of vibration intensity based on mixture properties. Higher values indicate
   * greater vibration risk.
   * </p>
   *
   * @return FRMS value
   */
  public double calculateFRMS() {
    return calculateFRMS(6.7);
  }

  /**
   * Calculate Flow-induced vibration RMS (FRMS) with specified constant.
   *
   * @param frmsConstant FRMS constant (typically 6.7)
   * @return FRMS value
   */
  public double calculateFRMS(double frmsConstant) {
    double mixVelocity = getMixtureVelocity();
    if (mixVelocity <= 0 || Double.isNaN(mixVelocity)) {
      return Double.NaN;
    }

    // Calculate gas volume fraction (GVF)
    double GVF = 1.0 - inputVolumeFractionLiquid;
    if (Double.isNaN(GVF)) {
      GVF = 0.9; // Assume mostly gas
    }

    // Get liquid density (use mixture if no liquid)
    double liquidDensity;
    if (mixtureLiquidDensity > 0) {
      liquidDensity = mixtureLiquidDensity * 16.0185; // lb/ft³ to kg/m³
    } else if (mixtureDensity > 0) {
      liquidDensity = mixtureDensity * 16.0185;
    } else if (getInletStream() != null && getInletStream().getFluid() != null) {
      liquidDensity = getInletStream().getFluid().getDensity("kg/m3");
    } else {
      return Double.NaN;
    }

    // Get inside diameter in meters
    double diameterM = insideDiameter / 3.2808399; // ft to m

    double C = Math.min(Math.min(1, 5 * (1 - GVF)), 5 * GVF) * frmsConstant;
    return C * Math.pow(diameterM, 1.6) * Math.pow(liquidDensity, 0.6) * Math.pow(mixVelocity, 1.2);
  }

  /**
   * Calculate Acoustic-Induced Vibration (AIV) power level.
   *
   * <p>
   * AIV occurs at pressure-reducing elements (valves, orifices, restrictions) where high-velocity gas flow creates
   * acoustic energy. This is most relevant for:
   * </p>
   * <ul>
   * <li>High pressure drop across the pipe segment</li>
   * <li>Gas-dominated flows (GVF &gt; 0.8)</li>
   * <li>Downstream of control valves, chokes, or restrictions</li>
   * </ul>
   *
   * <p>
   * AIV Power Level interpretation (per Energy Institute Guidelines):
   * </p>
   * <ul>
   * <li>&lt; 1 kW: Low risk - no special measures required</li>
   * <li>1 - 10 kW: Medium risk - screening required</li>
   * <li>10 - 25 kW: High risk - detailed assessment required</li>
   * <li>&gt; 25 kW: Very high risk - design modifications needed</li>
   * </ul>
   *
   * @return AIV acoustic power level in kW
   */
  public double calculateAIV() {
    if (getInletStream() == null || getOutletStream() == null) {
      return 0.0;
    }

    double p1 = getInletStream().getPressure("Pa"); // Upstream pressure in Pa
    double p2 = getOutletStream().getPressure("Pa"); // Downstream pressure in Pa

    if (p1 <= 0 || p2 <= 0 || p1 <= p2) {
      return 0.0; // No pressure drop or invalid pressures
    }

    double tempK = getInletStream().getTemperature("K");
    double mdot = getInletStream().getFlowRate("kg/sec"); // Mass flow rate in kg/s

    // Pressure ratio for acoustic power calculation
    double pressureRatio = (p1 - p2) / p1;
    if (pressureRatio > 1.0) {
      pressureRatio = 1.0;
    }

    // Energy Institute formula for acoustic power level
    // W_acoustic = 3.2e-9 * mdot * P1 * (dP/P1)^3.6 * (T/273.15)^0.8
    double acousticPowerWatts = 3.2e-9 * mdot * p1 * Math.pow(pressureRatio, 3.6) * Math.pow(tempK / 273.15, 0.8);

    return acousticPowerWatts / 1000.0; // Return in kW
  }

  /**
   * Calculate AIV Likelihood of Failure based on acoustic power and pipe geometry.
   *
   * <p>
   * AIV LOF interpretation:
   * </p>
   * <ul>
   * <li>&lt; 0.3: Low risk</li>
   * <li>0.3 - 0.5: Medium risk - monitoring recommended</li>
   * <li>0.5 - 0.7: High risk - detailed assessment required</li>
   * <li>&gt; 0.7: Very high risk - design changes needed</li>
   * </ul>
   *
   * @return AIV likelihood of failure (0.0-1.0)
   */
  public double calculateAIVLikelihoodOfFailure() {
    double acousticPowerKW = calculateAIV();

    // Get pipe geometry
    double thickness = pipeThickness > 0 ? pipeThickness : insideDiameter * 0.05 / 3.2808399;
    double externalDiameter = insideDiameter / 3.2808399 + 2 * thickness;
    double dtRatio = externalDiameter / thickness;

    // Screening parameter: acoustic power * (D/t)^2
    double screeningParam = acousticPowerKW * 1000 * Math.pow(dtRatio, 2); // Convert to W

    // LOF based on screening parameter thresholds
    if (screeningParam < 1e4) {
      return 0.1;
    } else if (screeningParam < 1e5) {
      return 0.3;
    } else if (screeningParam < 1e6) {
      return 0.6;
    } else {
      return 0.9;
    }
  }

  /**
   * Set maximum design AIV power level for capacity constraints. Clears cached constraints so they will be recreated
   * with the new value on next access.
   *
   * @param aivKW maximum AIV power level in kW
   */
  public void setMaxDesignAIV(double aivKW) {
    this.maxDesignAIV = aivKW;
    // Invalidate cached constraints so they get recreated with the new design value
    clearCapacityConstraints();
  }

  /**
   * Get maximum design AIV power level.
   *
   * @return maximum AIV power level in kW
   */
  public double getMaxDesignAIV() {
    return maxDesignAIV;
  }

  /**
   * Get comprehensive FIV analysis results as a map.
   *
   * @return map containing all FIV/AIV analysis results
   */
  public java.util.Map<String, Object> getFIVAnalysis() {
    java.util.Map<String, Object> result = new java.util.LinkedHashMap<String, Object>();

    result.put("supportArrangement", supportArrangement);
    result.put("mixtureVelocity_m_s", getMixtureVelocity());
    result.put("erosionalCFactorSI", getErosionalCFactorSI());
    result.put("erosionalVelocity_m_s", getErosionalVelocity());
    result.put("velocityRatio",
        getErosionalVelocity() > 0 ? getMixtureVelocity() / getErosionalVelocity() : Double.NaN);

    // Rhone-Poulenc max velocity (if enabled)
    result.put("maxVelocityMethod", getMaxVelocityMethod());
    result.put("maxAllowableVelocity_m_s", getMaxAllowableVelocity());
    if (rhonePoulencVelocity != null) {
      result.put("rhonePoulencMaxVelocity_m_s", getRhonePoulencMaxVelocity());
      result.put("rhonePoulencServiceType", rhonePoulencVelocity.getServiceType().name());
      double rpMaxVel = getRhonePoulencMaxVelocity();
      result.put("rhonePoulencVelocityRatio", rpMaxVel > 0 ? getMixtureVelocity() / rpMaxVel : Double.NaN);
    }

    // FIV (Flow-Induced Vibration) analysis
    double lof = calculateLOF();
    result.put("LOF", lof);
    if (Double.isNaN(lof)) {
      result.put("LOF_risk", "UNKNOWN");
    } else if (lof < 0.5) {
      result.put("LOF_risk", "LOW");
    } else if (lof < 1.0) {
      result.put("LOF_risk", "MEDIUM");
    } else {
      result.put("LOF_risk", "HIGH");
    }

    result.put("FRMS", calculateFRMS());

    // AIV (Acoustic-Induced Vibration) analysis
    double aivPower = calculateAIV();
    result.put("AIV_power_kW", aivPower);
    if (aivPower < 1.0) {
      result.put("AIV_risk", "LOW");
    } else if (aivPower < 10.0) {
      result.put("AIV_risk", "MEDIUM");
    } else if (aivPower < 25.0) {
      result.put("AIV_risk", "HIGH");
    } else {
      result.put("AIV_risk", "VERY_HIGH");
    }
    result.put("AIV_LOF", calculateAIVLikelihoodOfFailure());

    return result;
  }

  /**
   * Get FIV analysis as JSON string.
   *
   * @return JSON string with FIV analysis
   */
  public String getFIVAnalysisJson() {
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create()
        .toJson(getFIVAnalysis());
  }

  // ============================================================================
  // Rhone-Poulenc Maximum Velocity
  // ============================================================================

  /**
   * Enable Rhone-Poulenc maximum velocity calculation for gas pipes.
   *
   * <p>
   * When enabled, the maximum allowable velocity is determined from the Rhone-Poulenc curves instead of the API RP 14E
   * erosional velocity. The Rhone-Poulenc method uses a power-law correlation between gas density and maximum velocity,
   * with service-type-dependent constants.
   * </p>
   *
   * @param serviceType the gas service type (NON_CORROSIVE_GAS or CORROSIVE_GAS)
   */
  public void setRhonePoulencServiceType(RhonePoulencVelocity.ServiceType serviceType) {
    this.rhonePoulencVelocity = new RhonePoulencVelocity(serviceType);
    clearCapacityConstraints();
  }

  /**
   * Enable Rhone-Poulenc maximum velocity calculation with default non-corrosive gas settings.
   *
   * <p>
   * Equivalent to calling {@code setRhonePoulencServiceType(ServiceType.NON_CORROSIVE_GAS)}.
   * </p>
   */
  public void useRhonePoulencVelocity() {
    this.rhonePoulencVelocity = new RhonePoulencVelocity(RhonePoulencVelocity.ServiceType.NON_CORROSIVE_GAS);
    clearCapacityConstraints();
  }

  /**
   * Enable Rhone-Poulenc maximum velocity calculation using tabulated data with log-log interpolation for higher
   * accuracy.
   *
   * @param serviceType the gas service type
   * @param useInterpolation true to use tabulated interpolation, false for power-law formula
   */
  public void setRhonePoulencServiceType(RhonePoulencVelocity.ServiceType serviceType, boolean useInterpolation) {
    this.rhonePoulencVelocity = new RhonePoulencVelocity(serviceType);
    this.rhonePoulencVelocity.setUseInterpolation(useInterpolation);
    clearCapacityConstraints();
  }

  /**
   * Disable Rhone-Poulenc maximum velocity and revert to API RP 14E erosional velocity.
   */
  public void disableRhonePoulencVelocity() {
    this.rhonePoulencVelocity = null;
    clearCapacityConstraints();
  }

  /**
   * Check if Rhone-Poulenc maximum velocity is enabled.
   *
   * @return true if Rhone-Poulenc method is active
   */
  public boolean isRhonePoulencEnabled() {
    return rhonePoulencVelocity != null;
  }

  /**
   * Get the Rhone-Poulenc velocity calculator, or null if not enabled.
   *
   * @return the RhonePoulencVelocity calculator or null
   */
  public RhonePoulencVelocity getRhonePoulencCalculator() {
    return rhonePoulencVelocity;
  }

  /**
   * Calculate the maximum allowable gas velocity using the Rhone-Poulenc curves.
   *
   * <p>
   * This method uses the current gas/mixture density from the simulation to look up the maximum velocity from the
   * Rhone-Poulenc correlation. If Rhone-Poulenc is not enabled, returns 0.0.
   * </p>
   *
   * @return maximum allowable velocity in m/s, or 0.0 if not enabled or density unavailable
   */
  public double getRhonePoulencMaxVelocity() {
    if (rhonePoulencVelocity == null) {
      return 0.0;
    }
    double density = getGasDensityForVelocity();
    if (density <= 0) {
      return 0.0;
    }
    return rhonePoulencVelocity.getMaxVelocity(density);
  }

  /**
   * Get the effective maximum allowable velocity using the currently configured method.
   *
   * <p>
   * Returns Rhone-Poulenc max velocity if enabled, otherwise the erosional velocity with the configured
   * {@link #getErosionalCFactorSI() SI coefficient}. The legacy default is SI 100, about 82 in US customary units.
   * </p>
   *
   * @return maximum allowable velocity in m/s
   */
  public double getMaxAllowableVelocity() {
    if (rhonePoulencVelocity != null) {
      double rpVel = getRhonePoulencMaxVelocity();
      return rpVel > 0 ? rpVel : getErosionalVelocity();
    }
    return getErosionalVelocity();
  }

  /**
   * Get the name of the currently active maximum velocity method.
   *
   * The method identifies the correlation. See {@link #getErosionalCFactorSI()} for its coefficient.
   *
   * @return "RHONE_POULENC" or "API_RP_14E"
   */
  public String getMaxVelocityMethod() {
    return rhonePoulencVelocity != null ? "RHONE_POULENC" : "API_RP_14E";
  }

  /**
   * Get the gas density used for velocity calculations.
   *
   * <p>
   * Uses mixture density from Beggs and Brill calculations if available; otherwise falls back to the inlet stream
   * density.
   * </p>
   *
   * @return gas density in kg/m3, or 0.0 if unavailable
   */
  private double getGasDensityForVelocity() {
    if (mixtureDensity > 0 && !Double.isNaN(mixtureDensity)) {
      // mixtureDensity is stored in lb/ft3 internally
      return mixtureDensity * 16.0185;
    }
    if (getInletStream() != null && getInletStream().getFluid() != null) {
      return getInletStream().getFluid().getDensity("kg/m3");
    }
    return 0.0;
  }

  /**
   * Set maximum design velocity for capacity constraints. Clears cached constraints so they will be recreated with the
   * new value on next access.
   *
   * @param velocity maximum velocity in m/s
   */
  public void setMaxDesignVelocity(double velocity) {
    this.maxDesignVelocity = velocity;
    // Invalidate cached constraints so they get recreated with the new design value
    clearCapacityConstraints();
  }

  /**
   * Set maximum design LOF for capacity constraints. Clears cached constraints so they will be recreated with the new
   * value on next access.
   *
   * @param lof maximum LOF value
   */
  public void setMaxDesignLOF(double lof) {
    this.maxDesignLOF = lof;
    // Invalidate cached constraints so they get recreated with the new design value
    clearCapacityConstraints();
  }

  /**
   * Set maximum design FRMS for capacity constraints. Clears cached constraints so they will be recreated with the new
   * value on next access.
   *
   * @param frms maximum FRMS value
   */
  public void setMaxDesignFRMS(double frms) {
    this.maxDesignFRMS = frms;
    // Invalidate cached constraints so they get recreated with the new design value
    clearCapacityConstraints();
  }

  /**
   * Override parent's capacity constraint initialization to add FIV/FRMS/AIV constraints.
   */
  @Override
  protected void initializeCapacityConstraints() {
    // Velocity constraint (SOFT limit - uses Rhone-Poulenc if enabled, else erosional)
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("velocity", "m/s",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(maxDesignVelocity)
        .setMaxValue(getMaxAllowableVelocity()).setWarningThreshold(0.9)
        .setDescription("Mixture velocity vs " + getMaxVelocityMethod() + " limit")
        .setValueSupplier(() -> getMixtureVelocity()));

    // LOF (Likelihood of Failure) - FIV constraint for multiphase flow
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("LOF", "-",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(maxDesignLOF)
        .setMaxValue(1.5).setWarningThreshold(0.5).setDescription("FIV LOF - flow-induced vibration (>1.0 = high risk)")
        .setValueSupplier(() -> calculateLOF()));

    // FRMS (Flow-induced vibration RMS) - for multiphase flow
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("FRMS", "-",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(maxDesignFRMS)
        .setMaxValue(750.0).setWarningThreshold(0.8).setDescription("FIV FRMS - vibration intensity")
        .setValueSupplier(() -> calculateFRMS()));

    // AIV (Acoustic-Induced Vibration) - for gas/high pressure drop
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("AIV", "kW",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(maxDesignAIV)
        .setMaxValue(50.0).setWarningThreshold(0.4)
        .setDescription("AIV acoustic power (<1kW=low, 1-10kW=medium, >25kW=very high risk)")
        .setValueSupplier(() -> calculateAIV()));

    // Volume flow constraint from mechanical design
    if (getMechanicalDesign() != null && getMechanicalDesign().maxDesignVolumeFlow > 0) {
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("volumeFlow", "m3/hr",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN)
          .setDesignValue(getMechanicalDesign().maxDesignVolumeFlow).setWarningThreshold(0.9)
          .setDescription("Volume flow vs mechanical design limit")
          .setValueSupplier(() -> getOutletStream() != null ? getOutletStream().getFlowRate("m3/hr") : 0.0));
    }

    // Pressure drop constraint
    if (getMechanicalDesign() != null && getMechanicalDesign().maxDesignPressureDrop > 0) {
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("pressureDrop", "bar",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN)
          .setDesignValue(getMechanicalDesign().maxDesignPressureDrop).setWarningThreshold(0.9)
          .setDescription("Pressure drop vs mechanical design limit").setValueSupplier(() -> getPressureDrop()));
    }
  }

  /**
   * Reinitialize capacity constraints with current design values.
   *
   * <p>
   * Call this method after changing design limits (velocity, LOF, FRMS, AIV) if constraints have already been accessed.
   * This clears existing constraints and recreates them based on current settings.
   * </p>
   *
   * <p>
   * Note: The setter methods (setMaxDesignVelocity, setMaxDesignLOF, etc.) automatically clear the constraints, so this
   * method is only needed if you want to explicitly reinitialize.
   * </p>
   */
  public void reinitializeCapacityConstraints() {
    clearCapacityConstraints();
    initializeCapacityConstraints();
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new PipeBeggsBrillsResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    PipeBeggsBrillsResponse res = new PipeBeggsBrillsResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  // ============================================================================
  // AutoSizeable Implementation
  // ============================================================================

  /**
   * Auto-sizes the pipeline based on current flow conditions.
   *
   * <p>
   * This method calculates the required pipe diameter to achieve target velocity criteria. The sizing is based on
   * erosion velocity limits and pressure drop constraints.
   * </p>
   *
   * @param safetyFactor safety factor to apply (e.g., 1.2 for 20% margin)
   */
  @Override
  public void autoSize(double safetyFactor) {
    if (getInletStream() == null) {
      throw new IllegalStateException("Cannot auto-size pipeline without inlet stream");
    }
    if (getMechanicalDesign() == null) {
      initMechanicalDesign();
    }
    if (!Double.isFinite(safetyFactor) || safetyFactor <= 1.0) {
      throw new IllegalArgumentException("safetyFactor must be finite and greater than 1.0");
    }

    // Calculate optimal diameter based on velocity criteria
    SystemInterface inletFluid = getInletStream().getFluid().clone();
    inletFluid.initThermoProperties();
    double volumetricFlowRate = inletFluid.getFlowRate("m3/sec");
    if (!Double.isFinite(volumetricFlowRate)) {
      throw new IllegalStateException("Cannot auto-size pipeline with non-finite inlet volume flow");
    }
    if (volumetricFlowRate < 0.0) {
      throw new IllegalArgumentException("Cannot auto-size pipeline with negative inlet volume flow");
    }

    // Handle zero flow case - use minimum default diameter
    if (volumetricFlowRate == 0.0) {
      // For zero-flow pipe, set reasonable minimum design values
      double minDesignDiameter = 0.0254 * 2.0; // 2 inch minimum
      setDiameter(minDesignDiameter);

      // Set minimum design values for capacity tracking
      getMechanicalDesign().maxDesignVelocity = 10.0 * safetyFactor; // 10 m/s default
      getMechanicalDesign().maxDesignVolumeFlow = 100.0 * safetyFactor; // 100 m3/hr default
      getMechanicalDesign().maxDesignPressureDrop = 1.0; // 1 bar default

      reinitializeCapacityConstraintsPreservingCustom();

      autoSized = true;
      return;
    }

    // Target velocity depends on fluid type (gas vs liquid)
    double targetVelocity;
    if (inletFluid.hasPhaseType("gas") && !inletFluid.hasPhaseType("oil") && !inletFluid.hasPhaseType("aqueous")) {
      // Gas pipeline - typical 15-20 m/s
      targetVelocity = 15.0 / safetyFactor;
    } else if (!inletFluid.hasPhaseType("gas")) {
      // Liquid pipeline - typical 2-3 m/s
      targetVelocity = 2.5 / safetyFactor;
    } else {
      // Multiphase - use mixture velocity approach
      targetVelocity = 8.0 / safetyFactor;
    }

    // Calculate required diameter: D = sqrt(4 * Q / (pi * v))
    double requiredDiameter = Math.sqrt(4.0 * volumetricFlowRate / (Math.PI * targetVelocity));

    // Apply safety factor to diameter
    double designDiameter = requiredDiameter * Math.sqrt(safetyFactor);
    if (!Double.isFinite(designDiameter) || designDiameter <= 0.0) {
      throw new IllegalStateException("Cannot calculate a finite positive pipeline diameter for " + getName());
    }

    // Round up to nearest standard pipe size (in inches)
    double diameterInches = designDiameter / 0.0254;
    double standardDiameter = selectStandardPipeSize(diameterInches);
    double originalDiameter = getDiameter();
    List<Double> candidateSizes = new ArrayList<>();
    for (double size : getStandardPipeSizes()) {
      if (size >= standardDiameter) {
        candidateSizes.add(size);
      }
    }
    if (candidateSizes.isEmpty()) {
      for (double size = standardDiameter; size < standardDiameter + 60.0; size += 6.0) {
        candidateSizes.add(size);
      }
    }

    List<CapacityConstraint> declaredConstraints = new ArrayList<>(getCapacityConstraints().values());
    double declaredMaxPressureDrop = getMechanicalDesign() == null ? 0.0 : getMechanicalDesign().maxDesignPressureDrop;
    CapacityConstraint pressureDropConstraint = getCapacityConstraints().get("pressureDrop");
    if (pressureDropConstraint != null && pressureDropConstraint.getDesignValue() > 0.0) {
      declaredMaxPressureDrop = declaredMaxPressureDrop > 0.0
          ? Math.min(declaredMaxPressureDrop, pressureDropConstraint.getDesignValue())
          : pressureDropConstraint.getDesignValue();
    }

    String lastCandidateFailure = "No candidate met the velocity and declared capacity constraints.";
    boolean feasibleCandidateFound = false;
    for (double candidateSizeInches : candidateSizes) {
      setDiameter(candidateSizeInches * 0.0254);
      try {
        run();
      } catch (HydraulicDomainException ex) {
        lastCandidateFailure = ex.getMessage();
        continue;
      }

      double outletPressure = outStream == null ? Double.NaN : outStream.getPressure("bara");
      double currentVelocity = getMixtureVelocity();
      double currentPressureDrop = getPressureDrop();
      if (!Double.isFinite(outletPressure) || outletPressure <= 0.0 || !Double.isFinite(currentVelocity)
          || currentVelocity <= 0.0 || currentVelocity > targetVelocity || !Double.isFinite(currentPressureDrop)
          || (declaredMaxPressureDrop > 0.0 && currentPressureDrop > declaredMaxPressureDrop)) {
        lastCandidateFailure = "Candidate " + candidateSizeInches + " in failed outlet-pressure, velocity, or "
            + "pressure-drop feasibility.";
        continue;
      }

      boolean declaredConstraintsMet = true;
      for (CapacityConstraint constraint : declaredConstraints) {
        if (constraint.getType() == ConstraintType.HARD || constraint.getType() == ConstraintType.DESIGN) {
          double utilization = constraint.getUtilization();
          boolean invalid = !Double.isFinite(utilization);
          boolean exceeded = constraint.getType() == ConstraintType.HARD ? constraint.isHardLimitExceeded()
              : utilization > 1.0;
          if (!invalid && !exceeded) {
            continue;
          }
          declaredConstraintsMet = false;
          lastCandidateFailure = "Candidate " + candidateSizeInches + " in has an invalid or exceeded "
              + constraint.getType().name().toLowerCase() + " constraint " + constraint.getName() + ".";
          break;
        }
      }
      if (declaredConstraintsMet) {
        feasibleCandidateFound = true;
        break;
      }
    }
    if (!feasibleCandidateFound) {
      setDiameter(originalDiameter);
      autoSized = false;
      throw new IllegalStateException(
          "No hydraulically feasible standard diameter found for " + getName() + ": " + lastCandidateFailure);
    }

    // Set design values for capacity constraints
    double currentVelocity = getMixtureVelocity();
    double currentVolumeFlow = outStream != null ? outStream.getFlowRate("m3/hr") : 0.0;
    double currentPressureDrop = getPressureDrop();

    if (!Double.isFinite(currentVelocity) || currentVelocity <= 0.0) {
      currentVelocity = targetVelocity;
    }
    if (!Double.isFinite(currentVolumeFlow) || currentVolumeFlow <= 0.0) {
      currentVolumeFlow = volumetricFlowRate * 3600.0;
    }

    getMechanicalDesign().maxDesignVelocity = currentVelocity * safetyFactor;
    getMechanicalDesign().maxDesignVolumeFlow = currentVolumeFlow * safetyFactor;
    if ((!Double.isFinite(declaredMaxPressureDrop) || declaredMaxPressureDrop <= 0.0)
        && Double.isFinite(currentPressureDrop) && currentPressureDrop > 0.0) {
      getMechanicalDesign().maxDesignPressureDrop = currentPressureDrop * safetyFactor;
    }

    reinitializeCapacityConstraintsPreservingCustom();

    autoSized = true;
  }

  /**
   * Rebuild built-in sizing constraints while preserving constraints supplied by callers.
   */
  private void reinitializeCapacityConstraintsPreservingCustom() {
    List<CapacityConstraint> customConstraints = new ArrayList<>();
    for (java.util.Map.Entry<String, CapacityConstraint> entry : getCapacityConstraints().entrySet()) {
      if (!isBuiltInCapacityConstraint(entry.getKey())) {
        customConstraints.add(entry.getValue());
      }
    }
    clearCapacityConstraints();
    initializeCapacityConstraints();
    for (CapacityConstraint constraint : customConstraints) {
      addCapacityConstraint(constraint);
    }
  }

  /**
   * Get standard nominal pipe sizes used by the auto-sizer.
   *
   * @return standard nominal sizes in inches
   */
  private double[] getStandardPipeSizes() {
    return new double[] {0.5, 0.75, 1.0, 1.25, 1.5, 2.0, 2.5, 3.0, 4.0, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0, 20.0,
        24.0, 30.0, 36.0, 42.0, 48.0};
  }

  /**
   * Check whether a capacity constraint is generated by this pipeline's built-in design model.
   *
   * @param name capacity constraint name
   * @return true for a built-in pipeline constraint
   */
  private boolean isBuiltInCapacityConstraint(String name) {
    return "velocity".equals(name) || "LOF".equals(name) || "FRMS".equals(name) || "AIV".equals(name)
        || "volumeFlow".equals(name) || "pressureDrop".equals(name);
  }

  /**
   * Selects standard pipe nominal diameter based on calculated diameter.
   *
   * @param calculatedDiameterInches calculated inside diameter in inches
   * @return nearest standard pipe nominal diameter in inches
   */
  private double selectStandardPipeSize(double calculatedDiameterInches) {
    // Find the next size up that meets the requirement
    for (double size : getStandardPipeSizes()) {
      if (size >= calculatedDiameterInches) {
        return size;
      }
    }

    // If larger than all standard sizes, round to nearest 6 inches
    return Math.ceil(calculatedDiameterInches / 6.0) * 6.0;
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize() {
    autoSize(1.2); // Default 20% safety factor
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(String company, String trDocument) {
    // Company-specific sizing criteria
    double safetyFactor = 1.2;

    // Company-specific safety factors could be loaded from database
    if ("Equinor".equalsIgnoreCase(company)) {
      safetyFactor = 1.25; // Example: Equinor requires 25% margin
    }

    autoSize(safetyFactor);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return autoSized;
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    StringBuilder report = new StringBuilder();
    report.append("Pipeline Sizing Report for: ").append(getName()).append("\n");
    report.append("=========================================\n");

    if (!autoSized) {
      report.append("Pipeline has not been auto-sized.\n");
      return report.toString();
    }

    report.append("Auto-sized: Yes\n");

    // Operating conditions
    if (getInletStream() != null) {
      report.append("\nOperating Conditions:\n");
      report.append(String.format("  Inlet Pressure: %.2f bara\n", inletPressure));
      report.append(String.format("  Outlet Pressure: %.2f bara\n", pressureOut));
      report.append(String.format("  Pressure Drop: %.2f bar (%.1f%%)\n", totalPressureDrop,
          (totalPressureDrop / inletPressure) * 100));
      report.append(String.format("  Flow Rate: %.2f kg/hr\n", getInletStream().getFlowRate("kg/hr")));
    }

    // Geometry
    report.append("\nGeometry:\n");
    report.append(
        String.format("  Inside Diameter: %.1f mm (%.2f inch)\n", insideDiameter * 1000, insideDiameter / 0.0254));
    report.append(String.format("  Length: %.1f m\n", totalLength));
    report.append(String.format("  Elevation: %.1f m\n", totalElevation));

    // Velocities
    report.append("\nFlow Velocities:\n");
    report.append(String.format("  Superficial Gas Velocity: %.2f m/s\n", supGasVel));
    report.append(String.format("  Superficial Liquid Velocity: %.2f m/s\n", supLiquidVel));
    report.append(String.format("  Mixture Velocity: %.2f m/s\n", supMixVel));

    // Flow regime
    report.append("\nFlow Characteristics:\n");
    report.append(String.format("  Flow Regime: %s\n", regime));
    report.append(String.format("  Liquid Holdup: %.3f\n", El));
    report.append(String.format("  Mixture Froude Number: %.3f\n", mixtureFroudeNumber));

    return report.toString();
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReportJson() {
    java.util.Map<String, Object> reportData = new java.util.LinkedHashMap<String, Object>();

    reportData.put("equipmentName", getName());
    reportData.put("equipmentType", "PipeBeggsAndBrills");
    reportData.put("autoSized", autoSized);

    if (autoSized && getInletStream() != null) {
      // Operating conditions
      java.util.Map<String, Object> operating = new java.util.LinkedHashMap<String, Object>();
      operating.put("inletPressure_bara", inletPressure);
      operating.put("outletPressure_bara", pressureOut);
      operating.put("pressureDrop_bar", totalPressureDrop);
      operating.put("pressureDropPercent", (totalPressureDrop / inletPressure) * 100);
      operating.put("flowRate_kghr", getInletStream().getFlowRate("kg/hr"));
      reportData.put("operatingConditions", operating);

      // Geometry
      java.util.Map<String, Object> geometry = new java.util.LinkedHashMap<String, Object>();
      geometry.put("insideDiameter_mm", insideDiameter * 1000);
      geometry.put("insideDiameter_inch", insideDiameter / 0.0254);
      geometry.put("length_m", totalLength);
      geometry.put("elevation_m", totalElevation);
      geometry.put("angle_degrees", angle);
      reportData.put("geometry", geometry);

      // Velocities
      java.util.Map<String, Object> velocities = new java.util.LinkedHashMap<String, Object>();
      velocities.put("superficialGasVelocity_ms", supGasVel);
      velocities.put("superficialLiquidVelocity_ms", supLiquidVel);
      velocities.put("mixtureVelocity_ms", supMixVel);
      reportData.put("velocities", velocities);

      // Flow characteristics
      java.util.Map<String, Object> flowChars = new java.util.LinkedHashMap<String, Object>();
      flowChars.put("flowRegime", regime != null ? regime.toString() : "UNKNOWN");
      flowChars.put("liquidHoldup", El);
      flowChars.put("mixtureFroudeNumber", mixtureFroudeNumber);
      reportData.put("flowCharacteristics", flowChars);
    }

    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(reportData);
  }
}
