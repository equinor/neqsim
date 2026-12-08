package neqsim.process.equipment.compressor;

import java.util.Locale;
import java.util.Objects;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Single-phase compressor test evaluation using the endpoint and multistep methods in ASME PTC 10-2022 section 5-2.
 * Endpoints supply temperatures and absolute pressures. All states are evaluated on a private copy of the suction
 * fluid, using one composition, enthalpy reference and property model throughout the calculation.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class PolytropicPerformance {
  private static final double R = ThermodynamicConstantsInterface.R;
  /** Default combined liquid mole fraction allowed in a gas performance evaluation. */
  public static final double DEFAULT_LIQUID_MOLE_FRACTION_LIMIT = 1e-6;
  static final int DEFAULT_INITIAL_STEPS = 10;
  private static final int MAX_STEPS = 1000;
  private static final int MAX_ITERATIONS = 60;

  /** Property source for enthalpy, entropy, heat capacity and compressibility. */
  public enum PropertyModel {
    EOS, GERG2008, LEACHMAN, VEGA
  }

  /** Immutable measured-state performance on a mass basis. */
  public static final class Result {
    private final double efficiency;
    private final double head;
    private final double exponent;
    private final int steps;
    private final double suctionLiquidMoleFraction;
    private final double liquidMoleFractionLimit;

    /**
     * Stores the converged endpoint evaluation.
     *
     * @param efficiency polytropic efficiency as a fraction
     * @param head head in J/kg
     * @param exponent endpoint pressure-volume exponent
     * @param steps number of pressure intervals
     * @param suctionLiquidMoleFraction combined liquid mole fraction in the original suction flash
     * @param liquidMoleFractionLimit configured acceptance limit
     */
    private Result(double efficiency, double head, double exponent, int steps, double suctionLiquidMoleFraction,
        double liquidMoleFractionLimit) {
      this.suctionLiquidMoleFraction = suctionLiquidMoleFraction;
      this.liquidMoleFractionLimit = liquidMoleFractionLimit;
      this.efficiency = efficiency;
      this.head = head;
      this.exponent = exponent;
      this.steps = steps;
    }

    /** @return polytropic efficiency as a fraction */
    public double getEfficiency() {
      return efficiency;
    }

    /** @return polytropic head in J/kg */
    public double getHeadJPerKg() {
      return head;
    }

    /** @return endpoint exponent from pressure and specific volume ratios */
    public double getExponent() {
      return exponent;
    }

    /** @return combined liquid mole fraction in the original suction flash */
    public double getSuctionLiquidMoleFraction() {
      return suctionLiquidMoleFraction;
    }

    /** @return maximum accepted liquid mole fraction */
    public double getLiquidMoleFractionLimit() {
      return liquidMoleFractionLimit;
    }

    /** @return pressure intervals used (one for endpoint methods) */
    public int getSteps() {
      return steps;
    }
  }

  private final SystemInterface fluid;
  private final ThermodynamicOperations operations;
  private final PropertyModel model;
  private final String method;
  private final State suction;
  private final double suctionLiquidMoleFraction;
  private final double liquidMoleFractionLimit;

  /**
   * Prepares a scratch fluid for repeated TP evaluations.
   *
   * @param inlet suction fluid
   * @param model thermodynamic property source
   * @param name method name
   * @param liquidMoleFractionLimit maximum combined liquid mole fraction
   */
  private PolytropicPerformance(SystemInterface inlet, PropertyModel model, String name,
      double liquidMoleFractionLimit) {
    validateLiquidLimit(liquidMoleFractionLimit);
    this.liquidMoleFractionLimit = liquidMoleFractionLimit;
    this.model = Objects.requireNonNull(model, "property model");
    method = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    if (!"sandberg_colby".equals(method) && !"huntington".equals(method)
        && !"sandberg_colby_multistep".equals(method)) {
      throw new IllegalArgumentException("Available methods: sandberg_colby, huntington, sandberg_colby_multistep");
    }
    SystemInterface feed = inlet.clone();
    new ThermodynamicOperations(feed).TPflash();
    suctionLiquidMoleFraction = checkedLiquidFraction(feed, liquidMoleFractionLimit);
    fluid = feed.getNumberOfPhases() == 1 ? feed : feed.phaseToSystem("gas");
    operations = new ThermodynamicOperations(fluid);
    suction = gasState();
  }

  /**
   * Evaluates measured endpoints with the inlet EOS, ten initial steps and a relative tolerance of 1e-5.
   *
   * @param inlet suction fluid
   * @param outlet discharge fluid with the same composition
   * @param method sandberg_colby, huntington or sandberg_colby_multistep
   * @return polytropic test results
   */
  public static Result evaluate(SystemInterface inlet, SystemInterface outlet, String method) {
    return evaluate(inlet, outlet, method, PropertyModel.EOS, DEFAULT_INITIAL_STEPS, 1e-5);
  }

  /**
   * Evaluates the measured pressure and temperature endpoints without modifying either fluid. A measured efficiency
   * above one can flag heat removal or measurement error. Pressure and enthalpy must increase across the compressor.
   *
   * @param inlet suction fluid defining fluid properties and composition
   * @param outlet discharge state
   * @param method polytropic test method
   * @param model property source
   * @param initialSteps initial number of multistep pressure intervals
   * @param tolerance relative change in efficiency between refinements
   * @return polytropic test results
   */
  public static Result evaluate(SystemInterface inlet, SystemInterface outlet, String method, PropertyModel model,
      int initialSteps, double tolerance) {
    return evaluate(inlet, outlet, method, model, initialSteps, tolerance, DEFAULT_LIQUID_MOLE_FRACTION_LIMIT);
  }

  /**
   * Evaluates the measured pressure and temperature endpoints without modifying either fluid. A measured efficiency
   * above one can flag heat removal or measurement error. Pressure and enthalpy must increase across the compressor.
   *
   * @param inlet suction fluid defining fluid properties and composition
   * @param outlet discharge state
   * @param method polytropic test method
   * @param model property source
   * @param initialSteps initial number of multistep pressure intervals
   * @param tolerance relative change in efficiency between refinements
   * @param liquidMoleFractionLimit maximum combined liquid mole fraction (zero requires dry gas)
   * @return polytropic test results
   */
  public static Result evaluate(SystemInterface inlet, SystemInterface outlet, String method, PropertyModel model,
      int initialSteps, double tolerance, double liquidMoleFractionLimit) {
    validate(inlet, outlet.getPressure(), initialSteps, tolerance);
    checkComposition(inlet, outlet);
    PolytropicPerformance solver = new PolytropicPerformance(inlet, model, method, liquidMoleFractionLimit);
    State start = solver.suction;
    State end = solver.at(outlet.getPressure(), outlet.getTemperature());
    return solver.performance(start, end, initialSteps, tolerance);
  }

  /**
   * Calculates performance between two points already evaluated on the selected fluid.
   *
   * @param start suction point
   * @param end discharge point
   * @param initialSteps initial interval count
   * @param tolerance relative refinement tolerance
   * @return converged polytropic performance
   */
  private Result performance(State start, State end, int initialSteps, double tolerance) {
    double enthalpyRise = end.h - start.h;
    if (!(enthalpyRise > 0.0)) {
      throw new IllegalArgumentException("Measured discharge enthalpy must exceed suction enthalpy");
    }
    int steps = 1;
    double efficiency = endpointEfficiency(start, end);
    if ("sandberg_colby_multistep".equals(method)) {
      // Solve the equal-efficiency step equations with both measured endpoints held fixed.
      double previous = efficiency;
      for (steps = initialSteps;; steps = Math.min(2 * steps, MAX_STEPS)) {
        efficiency = pathEfficiency(start, end, steps, previous);
        if (steps > initialSteps && Math.abs(efficiency - previous) <= tolerance * Math.abs(efficiency)) {
          break;
        }
        if (steps == MAX_STEPS) {
          throw new IllegalStateException("Multistep efficiency did not converge within " + MAX_STEPS + " steps");
        }
        previous = efficiency;
      }
    }
    double logRatio = Math.log(end.p / start.p);
    double exponent = logRatio / (logRatio + Math.log((start.z * start.t) / (end.z * end.t)));
    if (!(efficiency > 0.0) || !Double.isFinite(efficiency) || !Double.isFinite(exponent)) {
      throw new IllegalArgumentException("Endpoint states give invalid efficiency or pressure-volume exponent");
    }
    return new Result(efficiency, efficiency * enthalpyRise / fluid.getMolarMass(), exponent, steps,
        suctionLiquidMoleFraction, liquidMoleFractionLimit);
  }

  /**
   * Finds the temperature at the requested pressure and polytropic efficiency.
   *
   * @param inlet suction fluid
   * @param pressureBara absolute discharge pressure in bar
   * @param efficiency specified polytropic efficiency as a fraction
   * @param method polytropic test method
   * @param model property source
   * @param initialSteps initial multistep interval count
   * @param tolerance multistep relative efficiency tolerance
   * @return discharge temperature in K
   */
  public static double dischargeTemperature(SystemInterface inlet, double pressureBara, double efficiency,
      String method, PropertyModel model, int initialSteps, double tolerance) {
    return dischargeTemperature(inlet, pressureBara, efficiency, method, model, initialSteps, tolerance,
        DEFAULT_LIQUID_MOLE_FRACTION_LIMIT);
  }

  /**
   * Finds the temperature at the requested pressure and polytropic efficiency.
   *
   * @param inlet suction fluid
   * @param pressureBara absolute discharge pressure in bar
   * @param efficiency specified polytropic efficiency as a fraction
   * @param method polytropic test method
   * @param model property source
   * @param initialSteps initial multistep interval count
   * @param tolerance multistep relative efficiency tolerance
   * @param liquidMoleFractionLimit maximum combined liquid mole fraction (zero requires dry gas)
   * @return discharge temperature in K
   */
  public static double dischargeTemperature(SystemInterface inlet, double pressureBara, double efficiency,
      String method, PropertyModel model, int initialSteps, double tolerance, double liquidMoleFractionLimit) {
    validate(inlet, pressureBara, initialSteps, tolerance);
    if (!(efficiency > 0.0 && efficiency <= 1.0)) {
      throw new IllegalArgumentException("Specified polytropic efficiency must be in (0, 1]");
    }
    PolytropicPerformance solver = new PolytropicPerformance(inlet, model, method, liquidMoleFractionLimit);
    State start = solver.suction;
    // A suction ideal-gas exponent can seed a liquid-like state for high-ratio dense-gas compression.
    double isentropicTemperature = solver.isentropicTemperature(pressureBara, start.s);
    double t = isentropicTemperature + (isentropicTemperature - start.t) * (1.0 / efficiency - 1.0);
    if ("sandberg_colby_multistep".equals(solver.method)) {
      // One three-point correction before the expensive grid solves. The integrated residual still decides convergence.
      State trial = solver.at(pressureBara, t);
      double correction = (solver.huntingtonEfficiency(start, trial) - efficiency) * (trial.h - start.h)
          / (efficiency * trial.cp);
      t += Math.max(-0.3 * t, Math.min(0.3 * t, correction));
    }
    double previousT = Double.NaN;
    double previousResidual = Double.NaN;
    for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
      State end = solver.at(pressureBara, t);
      double calculated = solver.performance(start, end, initialSteps, tolerance).getEfficiency();
      double enthalpyRise = end.h - start.h;
      double residual = (calculated - efficiency) * enthalpyRise;
      if (Math.abs(residual) <= 1e-10 * Math.max(1.0, Math.abs(enthalpyRise))) {
        return t;
      }
      double delta = residual / (efficiency * end.cp);
      double residualChange = residual - previousResidual;
      if (iteration > 0
          && Math.abs(residualChange) > 8.0 * Math.ulp(Math.max(Math.abs(residual), Math.abs(previousResidual)))) {
        delta = -residual * (t - previousT) / residualChange;
      }
      previousResidual = residual;
      previousT = t;
      t += Math.max(-0.3 * t, Math.min(0.3 * t, delta));
    }
    throw new IllegalStateException("Discharge temperature did not converge for " + method);
  }

  /**
   * Obtains an initial discharge temperature on the same entropy reference as the evaluation.
   *
   * @param pressure discharge pressure in bara
   * @param entropy molar suction entropy in J/(mol K)
   * @return isentropic discharge temperature in K
   */
  private double isentropicTemperature(double pressure, double entropy) {
    fluid.setPressure(pressure);
    double totalEntropy = entropy * fluid.getTotalNumberOfMoles();
    switch (model) {
    case GERG2008:
      operations.PSflashGERG2008(totalEntropy);
      break;
    case LEACHMAN:
      operations.PSflashLeachman(totalEntropy);
      break;
    case VEGA:
      operations.PSflashVega(totalEntropy);
      break;
    default:
      operations.PSflash(totalEntropy);
      break;
    }
    if (model != PropertyModel.EOS && fluid.getNumberOfPhases() > 1) {
      // A single-phase reference PS flash can stop on a two-phase initial trial. Recover a temperature seed
      // from the EOS at the same suction entropy reference. The outer residual still uses the selected model.
      fluid.setPressure(suction.p);
      fluid.setTemperature(suction.t);
      operations.TPflash();
      fluid.init(2);
      double inletEosEntropy = fluid.getEntropy();
      fluid.setPressure(pressure);
      operations.PSflash(inletEosEntropy);
    }
    return fluid.getTemperature();
  }

  /**
   * Solves the endpoint Sandberg-Colby or three-point Huntington equations on a molar basis.
   *
   * @param start suction state
   * @param end discharge state
   * @return polytropic efficiency
   */
  private double endpointEfficiency(State start, State end) {
    double ds = end.s - start.s;
    if (!"huntington".equals(method)) {
      return 1.0 - 0.5 * (start.t + end.t) * ds / (end.h - start.h);
    }
    return huntingtonEfficiency(start, end);
  }

  /**
   * Evaluates the three-point Huntington efficiency.
   *
   * @param start suction point
   * @param end discharge point
   * @return three-point polytropic efficiency
   */
  private double huntingtonEfficiency(State start, State end) {
    double ds = end.s - start.s;
    double logRatio = Math.log(end.p / start.p);
    double p = Math.sqrt(start.p * end.p);
    double t = Math.sqrt(start.t * end.t);
    for (int i = 0; i < MAX_ITERATIONS; i++) {
      State mid = at(p, t);
      double total = zIntegral(start.z, mid.z, end.z, logRatio, 1.0);
      double half = zIntegral(start.z, mid.z, end.z, logRatio, 0.5);
      double correction = (start.s - mid.s + ds * half / total) / mid.cp;
      if (Math.abs(correction) < 1e-11) {
        return 1.0 / (1.0 + ds / (R * total));
      }
      t *= Math.exp(correction);
    }
    throw new IllegalStateException("Huntington intermediate temperature did not converge");
  }

  /**
   * Integrates Huntington's three-coefficient compressibility fit in log pressure from zero to a fraction of the span.
   *
   * @param z0 suction compressibility
   * @param zm midpoint compressibility
   * @param z1 discharge compressibility
   * @param length logarithm of pressure ratio
   * @param fraction fractional log-pressure interval
   * @return integral of compressibility with respect to log pressure
   */
  private static double zIntegral(double z0, double zm, double z1, double length, double fraction) {
    double x = length * fraction;
    double linear = x * (z0 + 0.5 * fraction * (z1 - z0));
    double curvature = z0 + z1 - 2.0 * zm;
    if (length < 1e-4) {
      // Integrated quadratic limit avoids cancellation for pressure ratios very close to unity.
      return linear + curvature * x * (2.0 * fraction * fraction / 3.0 - fraction);
    }
    double halfRise = Math.expm1(0.5 * length);
    double b = curvature / (halfRise * halfRise);
    return linear + b * (Math.expm1(x) - x - 0.5 * x * fraction * Math.expm1(length));
  }

  /**
   * Solves the coupled Sandberg-Colby step equations at fixed inlet and discharge. At constant efficiency each entropy
   * increment is proportional to its enthalpy increment divided by the step mean temperature.
   *
   * @param start suction state
   * @param end discharge state
   * @param steps equal pressure-ratio intervals
   * @param seed initial efficiency
   * @return common step efficiency
   */
  private double pathEfficiency(State start, State end, int steps, double seed) {
    State[] nodes = new State[steps + 1];
    nodes[0] = start;
    nodes[steps] = end;
    double temperatureRatio = end.t / start.t;
    double pressureRatio = end.p / start.p;
    for (int i = 1; i < steps; i++) {
      double fraction = (double) i / steps;
      nodes[i] = at(start.p * Math.pow(pressureRatio, fraction), start.t * Math.pow(temperatureRatio, fraction));
    }
    double[] weights = new double[steps + 1];
    double efficiency = seed;
    for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
      for (int i = 1; i <= steps; i++) {
        State left = nodes[i - 1];
        State right = nodes[i];
        weights[i] = weights[i - 1] + 2.0 * (right.h - left.h) / (right.t + left.t);
      }
      if (iteration > 0) {
        efficiency = 1.0 - (end.s - start.s) / weights[steps];
      }
      double largestCorrection = 0.0;
      for (int i = 1; i < steps; i++) {
        State node = nodes[i];
        double correction = ((start.s - node.s) + (1.0 - efficiency) * weights[i]) / node.cp;
        largestCorrection = Math.max(largestCorrection, Math.abs(correction));
        if (Math.abs(correction) >= 1e-10) {
          nodes[i] = at(node.p, node.t * Math.exp(correction));
        }
      }
      if (iteration > 0 && largestCorrection < 1e-10) {
        return efficiency;
      }
    }
    throw new IllegalStateException("Sandberg-Colby intermediate states did not converge at " + steps + " steps");
  }

  /**
   * Validates common compressor state and iteration inputs.
   *
   * @param inlet suction state
   * @param pressure discharge pressure in bara
   * @param initialSteps initial multistep interval count
   * @param tolerance relative refinement tolerance
   */
  private static void validate(SystemInterface inlet, double pressure, int initialSteps, double tolerance) {
    if (!(inlet.getPressure() > 0.0 && pressure > inlet.getPressure() && Double.isFinite(pressure))) {
      throw new IllegalArgumentException("Discharge pressure must exceed positive suction pressure");
    }
    validateInitialSteps(initialSteps);
    if (!(tolerance > 0.0 && Double.isFinite(tolerance))) {
      throw new IllegalArgumentException("Require positive finite integration tolerance");
    }
  }

  /**
   * Checks the initial grid leaves room for a refinement.
   *
   * @param steps initial pressure intervals
   */
  static void validateInitialSteps(int steps) {
    if (steps < 2 || steps > MAX_STEPS - 5) {
      throw new IllegalArgumentException("Require 2 to 995 initial pressure intervals");
    }
  }

  /**
   * Validates the trace acceptance setting.
   *
   * @param limit maximum combined liquid mole fraction
   */
  static void validateLiquidLimit(double limit) {
    if (!(limit >= 0.0 && limit < 1.0)) {
      throw new IllegalArgumentException("Liquid mole fraction limit must be in [0, 1)");
    }
  }

  /**
   * Verifies common composition independent of flow rate or component ordering.
   *
   * @param inlet suction fluid
   * @param outlet discharge fluid
   */
  private static void checkComposition(SystemInterface inlet, SystemInterface outlet) {
    if (!(inlet.getTotalNumberOfMoles() > 0.0 && outlet.getTotalNumberOfMoles() > 0.0)
        || inlet.getNumberOfComponents() != outlet.getNumberOfComponents()) {
      throw new IllegalArgumentException("Suction and discharge compositions must match");
    }
    for (String name : inlet.getComponentNames()) {
      if (!outlet.hasComponent(name)
          || Math.abs(inlet.getComponent(name).getNumberOfmoles() / inlet.getTotalNumberOfMoles()
              - outlet.getComponent(name).getNumberOfmoles() / outlet.getTotalNumberOfMoles()) > 1e-9) {
        throw new IllegalArgumentException("Suction and discharge compositions differ for " + name);
      }
    }
  }

  /**
   * Evaluates the single gas state at one absolute pressure and temperature.
   *
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @return molar thermodynamic properties
   */
  private State at(double pressure, double temperature) {
    if (!(temperature > 0.0 && Double.isFinite(temperature))) {
      throw new IllegalArgumentException("Invalid polytropic path temperature: " + temperature);
    }
    fluid.setPressure(pressure);
    fluid.setTemperature(temperature);
    operations.TPflash();
    checkedLiquidFraction(fluid, liquidMoleFractionLimit);
    return gasState();
  }

  /**
   * Measures all liquid phases together, retaining only states with a gas phase and an admissible trace of liquid.
   *
   * @param state flashed state
   * @param liquidMoleFractionLimit maximum accepted combined liquid fraction
   * @return combined liquid mole fraction
   */
  static double checkedLiquidFraction(SystemInterface state, double liquidMoleFractionLimit) {
    double liquid = 0.0;
    boolean unsupported = false;
    for (int i = 0; i < state.getNumberOfPhases(); i++) {
      PhaseType type = state.getPhase(i).getType();
      if (type == PhaseType.OIL || type == PhaseType.AQUEOUS || type == PhaseType.LIQUID) {
        liquid += state.getBeta(i);
      } else if (type != PhaseType.GAS) {
        unsupported = true;
      }
    }
    if (unsupported || !state.hasPhaseType("gas") || !(liquid >= 0.0 && liquid <= liquidMoleFractionLimit)) {
      throw new IllegalArgumentException("Polytropic evaluation requires gas at " + state.getPressure() + " bara, "
          + state.getTemperature() + " K: liquid mole fraction=" + liquid + ", limit=" + liquidMoleFractionLimit);
    }
    return liquid;
  }

  /** @return molar properties of the gas phase in the current flashed state */
  private State gasState() {
    fluid.init(2);
    PhaseInterface phase = fluid.getPhase("gas");
    double pressure = fluid.getPressure();
    double temperature = fluid.getTemperature();
    if (model == PropertyModel.EOS) {
      return new State(pressure, temperature, phase.getZ(), phase.getEnthalpy("J/mol"), phase.getEntropy("J/molK"),
          phase.getCp("J/molK"));
    }
    double[] props;
    switch (model) {
    case GERG2008:
      props = phase.getProperties_GERG2008();
      break;
    case LEACHMAN:
      props = phase.getProperties_Leachman();
      break;
    case VEGA:
      props = phase.getProperties_Vega();
      break;
    default:
      throw new IllegalStateException("Unsupported property model " + model);
    }
    return new State(pressure, temperature, props[1], props[7], props[8], props[10]);
  }

  /** Molar properties at one TP point along the compression path. */
  private static final class State {
    final double p;
    final double t;
    final double z;
    final double h;
    final double s;
    final double cp;

    /**
     * Stores the properties used by the test equations.
     *
     * @param p pressure in bara
     * @param t temperature in K
     * @param z compressibility factor
     * @param h enthalpy in J/mol
     * @param s entropy in J/(mol K)
     * @param cp isobaric heat capacity in J/(mol K)
     */
    State(double p, double t, double z, double h, double s, double cp) {
      this.p = p;
      this.t = t;
      this.z = z;
      this.h = h;
      this.s = s;
      this.cp = cp;
      if (!(Double.isFinite(h) && Double.isFinite(s) && z > 0.0 && Double.isFinite(z) && cp > 0.0
          && Double.isFinite(cp))) {
        throw new IllegalStateException("Invalid caloric or volumetric properties at " + p + " bara, " + t + " K");
      }
    }
  }
}
