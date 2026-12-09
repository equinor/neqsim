package neqsim.process.equipment.diffpressure;

import java.util.UUID;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.thermo.system.SystemInterface;

/**
 * Orifice class for flow restriction and measurement using ISO 5167 orifice plate calculations.
 *
 * <p>
 * This class supports both steady-state and transient/dynamic simulations. In transient mode, the orifice calculates
 * flow based on the pressure differential across the plate using ISO 5167 equations, making it suitable for
 * depressurization and blowdown scenarios.
 * </p>
 *
 * <p>
 * Key features:
 * </p>
 * <ul>
 * <li>ISO 5167 compliant flow calculations with Reader-Harris/Gallagher discharge coefficient</li>
 * <li>Support for corner, flange, D and D/2 pressure taps</li>
 * <li>Compressible flow with expansibility factor</li>
 * <li>Pressure-driven flow in transient simulations (flow = f(ΔP))</li>
 * <li>Automatic handling of zero/low flow conditions</li>
 * </ul>
 *
 * @author ESOL
 */
public class Orifice extends TwoPortEquipment {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  private Double dp;
  private Double diameter;
  private Double diameter_outer;
  private Double C;
  private volatile double orificeDiameter;
  private volatile double pressureUpstream;
  private volatile double pressureDownstream;
  private volatile double dischargeCoefficient;

  /**
   * Constructor for Orifice.
   *
   * @param name a {@link java.lang.String} object
   */
  public Orifice(String name) {
    super(name);
  }

  /**
   * Constructor for Orifice with full ISO 5167 parameters.
   *
   * <p>
   * Creates an orifice plate flow restriction device with specified geometry and operating conditions. This constructor
   * is typically used for transient/dynamic simulations where the orifice controls flow based on pressure differential.
   * </p>
   *
   * @param name Name of the orifice equipment
   * @param diameter Upstream pipe internal diameter in meters
   * @param orificeDiameter Orifice bore diameter in meters
   * @param pressureUpstream Upstream design pressure in bara (used for reference)
   * @param pressureDownstream Downstream boundary pressure in bara (e.g., flare header pressure). This value is used in
   * transient simulations to establish the driving pressure differential.
   * @param dischargeCoefficient Orifice discharge coefficient (typically 0.60-0.62 for sharp-edged orifices, or
   * calculated using Reader-Harris/Gallagher method)
   */
  public Orifice(String name, double diameter, double orificeDiameter, double pressureUpstream,
      double pressureDownstream, double dischargeCoefficient) {
    super(name);
    this.diameter = diameter;
    this.orificeDiameter = orificeDiameter;
    this.pressureUpstream = pressureUpstream;
    this.pressureDownstream = pressureDownstream;
    this.dischargeCoefficient = dischargeCoefficient;
  }

  /**
   * Set orifice parameters for legacy compatibility.
   *
   * <p>
   * <b>Note:</b> These parameters are currently not used in the ISO 5167 calculations. Use the constructor with
   * diameter, orificeDiameter, and dischargeCoefficient instead for transient simulations.
   * </p>
   *
   * @param diameter Orifice diameter
   * @param diameter_outer Outer diameter
   * @param C Discharge coefficient
   * @deprecated Use constructor parameters instead
   */
  @Deprecated
  public void setOrificeParameters(Double diameter, Double diameter_outer, Double C) {
    this.diameter = diameter;
    this.diameter_outer = diameter_outer;
    this.C = C;
  }

  /**
   * Calculate the non-recoverable pressure drop across the orifice.
   *
   * <p>
   * This method calculates the permanent pressure loss (deltaW) across an orifice plate, which represents the portion
   * of pressure drop that is not recovered downstream. The calculation is based on the discharge coefficient and beta
   * ratio.
   * </p>
   *
   * @return Non-recoverable pressure drop in bar
   */
  public Double calc_dp() {
    double beta = orificeDiameter / diameter;
    double beta2 = beta * beta;
    double beta4 = beta2 * beta2;
    double dP = pressureUpstream - pressureDownstream;

    double deltaW = (Math.sqrt(1.0 - beta4 * (1.0 - dischargeCoefficient * dischargeCoefficient))
        - dischargeCoefficient * beta2)
        / (Math.sqrt(1.0 - beta4 * (1.0 - dischargeCoefficient * dischargeCoefficient)) + dischargeCoefficient * beta2)
        * dP;

    return deltaW;
  }

  /**
   * Calculates the orifice discharge coefficient using the Reader-Harris Gallagher method.
   *
   * @param D Upstream internal pipe diameter, in meters.
   * @param Do Diameter of orifice at flow conditions, in meters.
   * @param rho Density of fluid at P1, in kg/m^3.
   * @param mu Viscosity of fluid at P1, in Pa*s.
   * @param m Mass flow rate of fluid through the orifice, in kg/s.
   * @param taps Tap type ("corner", "flange", "D", or "D/2").
   * @return Discharge coefficient of the orifice.
   */
  public static double calculateDischargeCoefficient(double D, double Do, double rho, double mu, double m,
      String taps) {
    double A_pipe = 0.25 * Math.PI * D * D;
    double v = m / (A_pipe * rho);
    double Re_D = rho * v * D / mu;
    double beta = Do / D;
    double beta2 = beta * beta;
    double beta4 = beta2 * beta2;
    double beta8 = beta4 * beta4;

    double L1;
    double L2_prime;
    if ("corner".equalsIgnoreCase(taps)) {
      L1 = 0.0;
      L2_prime = 0.0;
    } else if ("flange".equalsIgnoreCase(taps)) {
      L1 = L2_prime = 0.0254 / D;
    } else if ("D".equalsIgnoreCase(taps) || "D/2".equalsIgnoreCase(taps)) {
      L1 = 1.0;
      L2_prime = 0.47;
    } else {
      throw new IllegalArgumentException("Unsupported tap type: " + taps);
    }

    double A = Math.pow(19000 * beta / Re_D, 0.8);
    double M2_prime = 2.0 * L2_prime / (1.0 - beta);

    double deltaCUpstream = ((0.043 + 0.08 * Math.exp(-10 * L1) - 0.123 * Math.exp(-7 * L1)) * (1.0 - 0.11 * A) * beta4
        / (1.0 - beta4));

    double deltaCDownstream = -0.031 * (M2_prime - 0.8 * Math.pow(M2_prime, 1.1)) * Math.pow(beta, 1.3);
    double C_inf_C_s = 0.5961 + 0.0261 * beta2 - 0.216 * beta8 + 0.000521 * Math.pow(1e6 * beta / Re_D, 0.7)
        + (0.0188 + 0.0063 * A) * Math.pow(beta, 3.5) * Math.pow(1e6 / Re_D, 0.3);

    return C_inf_C_s + deltaCUpstream + deltaCDownstream;
  }

  /**
   * Calculates the expansibility factor for orifice plate calculations.
   *
   * @param D Upstream internal pipe diameter, in meters.
   * @param Do Diameter of orifice at flow conditions, in meters.
   * @param P1 Static pressure of fluid upstream, in Pa.
   * @param P2 Static pressure of fluid downstream, in Pa.
   * @param k Isentropic exponent of fluid.
   * @return Expansibility factor (1 for incompressible fluids).
   */
  public static double calculateExpansibility(double D, double Do, double P1, double P2, double k) {
    double beta = Do / D;
    double beta4 = Math.pow(beta, 4);
    return 1.0 - (0.351 + beta4 * (0.93 * beta4 + 0.256)) * (1.0 - Math.pow(P2 / P1, 1.0 / k));
  }

  /**
   * Calculates the non-recoverable pressure drop across the orifice plate.
   *
   * @param D Upstream internal pipe diameter, in meters.
   * @param Do Diameter of orifice at flow conditions, in meters.
   * @param P1 Static pressure of fluid upstream, in Pa.
   * @param P2 Static pressure of fluid downstream, in Pa.
   * @param C Discharge coefficient.
   * @return Non-recoverable pressure drop, in Pa.
   */
  public static double calculatePressureDrop(double D, double Do, double P1, double P2, double C) {
    double beta = Do / D;
    double beta2 = beta * beta;
    double beta4 = beta2 * beta2;
    double dP = P1 - P2;
    double deltaW = (Math.sqrt(1.0 - beta4 * (1.0 - C * C)) - C * beta2)
        / (Math.sqrt(1.0 - beta4 * (1.0 - C * C)) + C * beta2) * dP;
    return deltaW;
  }

  /**
   * Calculates the diameter ratio (beta) of the orifice plate.
   *
   * @param D Upstream internal pipe diameter, in meters.
   * @param Do Diameter of orifice at flow conditions, in meters.
   * @return Diameter ratio (beta).
   */
  public static double calculateBetaRatio(double D, double Do) {
    return Do / D;
  }

  /**
   * Calculates the mass flow rate through an orifice plate using the ISO 5167 formulation.
   *
   * <p>
   * Inputs and output are all in SI units. The method iterates the Reader-Harris/Gallagher discharge coefficient until
   * convergence.
   * </p>
   *
   * @param D upstream internal pipe diameter in meters
   * @param Do orifice diameter in meters
   * @param P1 upstream static pressure in Pa
   * @param P2 downstream static pressure in Pa
   * @param rho fluid density in kg/m3 at P1
   * @param mu fluid viscosity in Pa*s at P1
   * @param k isentropic exponent of the fluid
   * @param taps pressure tap type ("corner", "flange", "D", or "D/2")
   * @return mass flow rate in kg/s
   */
  public static double calculateMassFlowRate(double D, double Do, double P1, double P2, double rho, double mu, double k,
      String taps) {
    final int MAX_ITERATIONS = 50;
    double m = 1.0;
    for (int i = 0; i < MAX_ITERATIONS; i++) {
      double C = calculateDischargeCoefficient(D, Do, rho, mu, m, taps);
      double epsilon = calculateExpansibility(D, Do, P1, P2, k);
      double beta = calculateBetaRatio(D, Do);
      double beta2 = beta * beta;
      double mCalc = 0.25 * Math.PI * Do * Do * C * epsilon * Math.sqrt(2.0 * rho * (P1 - P2) / (1.0 - beta2 * beta2));
      if (Math.abs(mCalc - m) / m < 1e-8) {
        break;
      }
      m = mCalc;
    }
    return m;
  }

  /**
   * Sizes and applies the sharp-edged plate bore for a single-phase design flow and differential. Uses the existing
   * discharge and expansibility equations at the supplied tapping arrangement. Pipe IDs below 71.12 mm need the
   * small-bore correction, which this screen does not implement. The caller must check installation and surface
   * roughness for its metering application.
   *
   * @param pipeIdM actual pipe inside diameter in m
   * @param downstreamBara downstream pressure at the measuring tap in bar absolute
   * @param taps tap layout: corner, flange, D, or D/2
   * @return calculated bore diameter in m
   */
  public double sizeForDesignDifferential(double pipeIdM, double downstreamBara, String taps) {
    if (getInletStream() == null || !(pipeIdM >= 0.07112 && pipeIdM <= 1.0)) {
      throw new IllegalArgumentException("A connected feed and a pipe ID of 0.07112 to 1.0 m are required");
    }
    SystemInterface fluid = getInletStream().getThermoSystem();
    double upstreamBara = getInletStream().getPressure("bara");
    if (fluid.getNumberOfPhases() != 1 || !(downstreamBara > 0.0 && downstreamBara < upstreamBara)
        || downstreamBara < 0.75 * upstreamBara) {
      throw new IllegalArgumentException(
          "Use a single-phase design flow with a downstream/upstream pressure ratio of 0.75 to 1");
    }
    boolean gas = fluid.hasPhaseType("gas");
    if (gas) {
      fluid.init(2);
    }
    fluid.initPhysicalProperties();
    double density = fluid.getDensity("kg/m3");
    double viscosity = fluid.getViscosity("kg/msec");
    double exponent = gas ? fluid.getPhase(0).getGamma() : Double.POSITIVE_INFINITY;
    double massRate = getInletStream().getFlowRate("kg/sec");
    double reynolds = 4.0 * massRate / (Math.PI * pipeIdM * viscosity);
    // Conservatively check validity at the largest trial beta for all supported tapping arrangements.
    if (!(reynolds >= Math.max(16000.0, 170.0 * 0.75 * 0.75 * pipeIdM * 1000.0)) || !(density > 0.0)
        || !(exponent > 0.0) || !Double.isFinite(massRate)) {
      throw new IllegalArgumentException("Flow or fluid properties outside the turbulent orifice sizing screen");
    }
    double low = Math.max(0.0125, pipeIdM * 0.1);
    double high = pipeIdM * 0.75;
    double upstreamPa = upstreamBara * 1.0e5;
    double downstreamPa = downstreamBara * 1.0e5;
    double minFlow = calculateMassFlowRate(pipeIdM, low, upstreamPa, downstreamPa, density, viscosity, exponent, taps);
    double maxFlow = calculateMassFlowRate(pipeIdM, high, upstreamPa, downstreamPa, density, viscosity, exponent, taps);
    if (!(minFlow <= massRate && massRate <= maxFlow)) {
      throw new IllegalArgumentException("The specified flow is outside the supported bore and beta range");
    }
    for (int i = 0; i < 52; i++) {
      double trial = (low + high) / 2.0;
      double flow = calculateMassFlowRate(pipeIdM, trial, upstreamPa, downstreamPa, density, viscosity, exponent, taps);
      if (!Double.isFinite(flow)) {
        throw new IllegalStateException("Non-finite orifice flow at the trial bore");
      }
      if (flow < massRate) {
        low = trial;
      } else {
        high = trial;
      }
    }
    double bore = (low + high) / 2.0;
    double coefficient = calculateDischargeCoefficient(pipeIdM, bore, density, viscosity, massRate, taps);
    diameter = pipeIdM;
    orificeDiameter = bore;
    pressureUpstream = upstreamBara;
    pressureDownstream = downstreamBara;
    dischargeCoefficient = coefficient;
    return bore;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID uuid) {
    if (inStream != null && outStream != null) {
      double newPressure = inStream.getPressure("bara") - calc_dp();
      SystemInterface outfluid = inStream.getThermoSystem().clone();
      outfluid.setPressure(newPressure);
      outStream.setFluid(outfluid);
      outStream.run();
    }
  }

  /**
   * Run transient simulation for the orifice.
   *
   * <p>
   * In transient mode, the orifice acts as a pressure-driven flow restriction device. The flow rate through the orifice
   * is calculated based on the pressure differential using ISO 5167 equations:
   * </p>
   *
   * <pre>
   * m = A × C × ε × √(2ρΔP / (1 - β⁴))
   * </pre>
   *
   * <p>
   * where:
   * </p>
   * <ul>
   * <li>A = orifice area (m²)</li>
   * <li>C = discharge coefficient</li>
   * <li>ε = expansibility factor (accounts for compressibility)</li>
   * <li>ρ = fluid density at inlet (kg/m³)</li>
   * <li>ΔP = pressure drop across orifice (Pa)</li>
   * <li>β = diameter ratio (d/D)</li>
   * </ul>
   *
   * <p>
   * The downstream pressure is taken from the stored pressureDownstream value if available (e.g., flare header
   * pressure), otherwise it reads from the outlet stream. This ensures proper flow calculation even when stream
   * pressures aren't updated in the flow network.
   * </p>
   *
   * <p>
   * <b>Important:</b> In dynamic simulations, the orifice DETERMINES the flow rate based on available ΔP. This is
   * different from steady-state mode where flow may be specified upstream. The calculated flow is set on both the
   * thermoSystem and inStream to ensure consistency in the process network. The orifice owns no accumulation or stored
   * physical state; it is a quasi-steady algebraic relation evaluated at each physical timestep.
   * </p>
   *
   * <p>
   * Repeated nonlinear/refinement evaluations with the same non-null calculation identifier still recompute the
   * pressure-flow relation, but advance this equipment clock only once for that physical timestep. A new non-null ID
   * advances the next physical step. A null ID preserves legacy uncoalesced timing.
   * </p>
   *
   * @param dt Time step in seconds (used only for the algebraic equipment execution clock)
   * @param id Physical-step calculation identifier, or null for legacy uncoalesced timing
   */
  @Override
  public void runTransient(double dt, UUID id) {
    boolean alreadyEvaluatedForStep = id != null && id.equals(getCalculationIdentifier());
    SystemInterface thermoSystem = inStream.getThermoSystem().clone();

    // Handle zero or very low flow cases
    double flowRate = thermoSystem.getFlowRate("mole/sec");
    if (flowRate < 1e-10) {
      // For negligible flow, just set outlet to inlet conditions
      outStream.setFluid(thermoSystem);
      if (id != null) {
        setCalculationIdentifier(id);
      }
      if (!alreadyEvaluatedForStep) {
        increaseTime(dt);
      }
      return;
    }

    thermoSystem.init(3);

    // Get inlet pressure from stream
    double P1 = inStream.getPressure("bara");

    // Get downstream pressure - use stored value if available, otherwise from outlet stream
    double P2 = (pressureDownstream > 0.0) ? pressureDownstream : outStream.getPressure("bara");

    // In dynamic/transient mode: Calculate flow based on pressure difference
    // (Similar to valve behavior - flow is determined by ΔP, not by upstream conditions)
    if (diameter != null && orificeDiameter > 0.0 && dischargeCoefficient > 0.0 && P1 > P2) {
      double beta = orificeDiameter / diameter;
      double beta2 = beta * beta;
      double beta4 = beta2 * beta2;

      // Get fluid properties at inlet conditions
      double rho = thermoSystem.getDensity("kg/m3");
      double k = thermoSystem.getGamma();

      // Available pressure drop
      double availableDeltaP_bara = P1 - P2;
      double P1_Pa = P1 * 1e5;
      double P2_Pa = P2 * 1e5;
      double dP_Pa = availableDeltaP_bara * 1e5;

      double C = dischargeCoefficient;
      double epsilon = calculateExpansibility(diameter, orificeDiameter, P1_Pa, P2_Pa, k);
      double A_orifice = 0.25 * Math.PI * orificeDiameter * orificeDiameter;

      // Calculate actual mass flow through orifice based on ISO 5167
      // m = A * C * ε * sqrt(2 * ρ * ΔP / (1 - β⁴))
      double calculatedFlow_kgs = A_orifice * C * epsilon * Math.sqrt(2.0 * rho * dP_Pa / (1.0 - beta4));

      // In dynamic mode, the orifice DETERMINES the flow (not just limits it)
      // Set this as the actual flow through the orifice
      thermoSystem.setTotalFlowRate(calculatedFlow_kgs, "kg/sec");
      inStream.getFluid().setTotalFlowRate(calculatedFlow_kgs, "kg/sec");
    }

    // Set outlet pressure
    thermoSystem.setPressure(P2, "bara");
    outStream.setFluid(thermoSystem);
    inStream.run();
    if (id != null) {
      setCalculationIdentifier(id);
    }
    if (!alreadyEvaluatedForStep) {
      increaseTime(dt);
    }
  }
}