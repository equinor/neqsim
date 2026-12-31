package neqsim.process.fielddevelopment.wellplanning;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Hydraulics and injectivity of water or gas injection wells with NeqSim fluid properties, a temperature profile, a
 * fracture-pressure limit with thermal stress reduction, and a matrix-injectivity operating point.
 *
 * <p>
 * The tubing traverse is integrated downward from the wellhead (or upward from the bottom hole) with a flash at each
 * segment, so density changes with pressure and temperature (important for gas and CO2 injection) are included: dP/dL =
 * rho g sin(theta) - f rho v^2 / (2 D) in the direction of flow. Two-phase segments are treated as a no-slip
 * homogeneous mixture and flagged. The matrix injectivity is steady-state radial Darcy flow, q = 2 pi k h (P_bh -
 * P_res) / (mu (ln(r_e/r_w) - 0.75 + s)), with the viscosity and density at bottom-hole conditions. The fracture limit
 * is P_frac = gradient x TVD minus the thermal stress reduction alpha E dT / (1 - nu) (upper bound, full cooling of the
 * rock).
 * </p>
 * <p>
 * A traverse can have no steady solution: friction can use up the pressure before the fluid reaches the bottom, or the
 * bottom-hole pressure can be too low to lift the column to the wellhead. The result then says
 * {@link Result#isFeasible()} = false, gives the depth and the reason, and holds NaN for the pressures that do not
 * exist.
 * </p>
 * <p>
 * Limitations: screening; no pressure drop from acceleration, so a result where the gas velocity comes near the speed
 * of sound is too optimistic; no formation-fluid displacement, relative permeability, plugging or skin growth, no
 * fracture propagation or fracture-injection (Hall plot) modelling, no hydrate or scale compatibility (use the hydrate
 * and scale classes), and the thermal stress reduction is an upper bound. Validation is by analytic limits (static
 * column, Darcy-Weisbach, Darcy radial flow) only.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class InjectionWellHydraulics implements Serializable {
  private static final long serialVersionUID = 1000L;
  private static final double G = 9.80665;
  /** Lowest pressure of a steady solution in bara. A traverse that falls below it has no usable solution. */
  private static final double MINIMUM_PRESSURE_BARA = 0.5;
  /** Largest change in the end pressure of a segment between two iterations at convergence, in bar. */
  private static final double PRESSURE_TOLERANCE_BAR = 1.0e-5;
  /** Iterations before the upward march changes from direct substitution to bisection. */
  private static final int DIRECT_ITERATIONS = 10;
  /** Iteration limit of the downward march, which is slow only next to the highest possible rate. */
  private static final int MAX_ITERATIONS = 500;
  /** Lower end of the rate search of the operating point in kg/s. */
  private static final double LOWEST_SEARCH_RATE = 1.0e-3;
  /** Upper end of the rate search of the operating point in kg/s. */
  private static final double HIGHEST_SEARCH_RATE = 500.0;

  private final SystemInterface fluid;
  private double massFlowKgPerS = 20.0;
  private double diameterM = 0.1;
  private double roughnessM = 4.5e-5;
  private double[] md = {0.0, 2000.0};
  private double[] tvd = {0.0, 2000.0};
  private double wellheadTemperatureK = 288.15;
  private double bottomholeTemperatureK = 288.15;
  private WellboreThermalModel thermalModel = null;
  private double fractureGradientBarPerM = 0.0;
  private double formationTemperatureBottomK = Double.NaN;
  private double rockExpansionPerK = 1.0e-5;
  private double rockYoungGPa = 15.0;
  private double rockPoisson = 0.25;
  private double reservoirPressureBara = 200.0;
  private double permeabilityM2 = 100.0 * 9.869233e-16;
  private double thicknessM = 30.0;
  private double drainageRadiusM = 300.0;
  private double wellboreRadiusM = 0.108;
  private double skin = 0.0;
  private double reservoirViscosityPaS = Double.NaN;

  /**
   * Creates an injection hydraulics model.
   *
   * @param injectionFluid fluid with components and mixing rule set (for example CPA water or SRK gas); cloned
   */
  public InjectionWellHydraulics(SystemInterface injectionFluid) {
    this.fluid = injectionFluid.clone();
  }

  /**
   * Sets the mass injection rate.
   *
   * @param kgPerS rate in kg/s
   * @return this model
   */
  public InjectionWellHydraulics setMassFlowRate(double kgPerS) {
    this.massFlowKgPerS = kgPerS;
    return this;
  }

  /**
   * Sets the tubing.
   *
   * @param diameterM inner diameter in m
   * @param roughnessM absolute roughness in m
   * @return this model
   */
  public InjectionWellHydraulics setTubing(double diameterM, double roughnessM) {
    this.diameterM = diameterM;
    this.roughnessM = roughnessM;
    return this;
  }

  /**
   * Sets a deviation survey from the wellhead downward.
   *
   * @param measuredDepthsM increasing measured depths in m starting at zero
   * @param trueVerticalDepthsM true vertical depths in m
   * @return this model
   * @throws IllegalArgumentException if the survey is inconsistent
   */
  public InjectionWellHydraulics setSurvey(double[] measuredDepthsM, double[] trueVerticalDepthsM) {
    if (measuredDepthsM.length != trueVerticalDepthsM.length || measuredDepthsM.length < 2) {
      throw new IllegalArgumentException("survey arrays must have equal length of at least 2");
    }
    for (int i = 1; i < measuredDepthsM.length; i++) {
      if (measuredDepthsM[i] <= measuredDepthsM[i - 1] || trueVerticalDepthsM[i] < trueVerticalDepthsM[i - 1]) {
        throw new IllegalArgumentException("measured depth must increase and TVD must not decrease");
      }
    }
    this.md = measuredDepthsM.clone();
    this.tvd = trueVerticalDepthsM.clone();
    return this;
  }

  /**
   * Sets a straight well divided into segments.
   *
   * @param measuredDepthM measured depth in m
   * @param inclinationFromVerticalDeg inclination from vertical in degrees
   * @param segments number of segments
   * @return this model
   */
  public InjectionWellHydraulics setStraightWell(double measuredDepthM, double inclinationFromVerticalDeg,
      int segments) {
    int n = Math.max(1, segments);
    double[] m = new double[n + 1];
    double[] t = new double[n + 1];
    double c = Math.cos(Math.toRadians(inclinationFromVerticalDeg));
    for (int i = 0; i <= n; i++) {
      m[i] = measuredDepthM * i / n;
      t[i] = m[i] * c;
    }
    return setSurvey(m, t);
  }

  /**
   * Sets a linear temperature profile (injection temperature at surface, warming with depth).
   *
   * @param wellheadTemperatureC injection temperature at the wellhead in degrees Celsius
   * @param bottomholeTemperatureC temperature of the fluid at the bottom in degrees Celsius
   * @return this model
   */
  public InjectionWellHydraulics setLinearTemperature(double wellheadTemperatureC, double bottomholeTemperatureC) {
    this.wellheadTemperatureK = wellheadTemperatureC + 273.15;
    this.bottomholeTemperatureK = bottomholeTemperatureC + 273.15;
    this.thermalModel = null;
    return this;
  }

  /**
   * Uses a Ramey-type thermal model (injection direction) for the temperature profile.
   *
   * @param model thermal model
   * @return this model
   */
  public InjectionWellHydraulics setThermalModel(WellboreThermalModel model) {
    this.thermalModel = model;
    return this;
  }

  /**
   * Sets the fracture gradient and rock thermoelastic data.
   *
   * @param fractureGradientBarPerM fracture gradient in bar per m TVD
   * @param formationTemperatureBottomC undisturbed formation temperature at the injection depth in degrees Celsius
   * @param rockExpansionPerK linear thermal expansion coefficient of the rock in 1/K
   * @param rockYoungGPa rock Young modulus in GPa
   * @param rockPoisson Poisson ratio of the rock
   * @return this model
   */
  public InjectionWellHydraulics setFractureData(double fractureGradientBarPerM, double formationTemperatureBottomC,
      double rockExpansionPerK, double rockYoungGPa, double rockPoisson) {
    this.fractureGradientBarPerM = fractureGradientBarPerM;
    this.formationTemperatureBottomK = formationTemperatureBottomC + 273.15;
    this.rockExpansionPerK = rockExpansionPerK;
    this.rockYoungGPa = rockYoungGPa;
    this.rockPoisson = rockPoisson;
    return this;
  }

  /**
   * Sets the reservoir data for matrix injectivity.
   *
   * @param reservoirPressureBara reservoir pressure in bara
   * @param permeabilityMd permeability in mD
   * @param thicknessM net thickness in m
   * @param drainageRadiusM drainage radius in m
   * @param wellboreRadiusM wellbore radius in m
   * @param skin skin factor
   * @return this model
   */
  public InjectionWellHydraulics setReservoir(double reservoirPressureBara, double permeabilityMd, double thicknessM,
      double drainageRadiusM, double wellboreRadiusM, double skin) {
    this.reservoirPressureBara = reservoirPressureBara;
    this.permeabilityM2 = permeabilityMd * 9.869233e-16;
    this.thicknessM = thicknessM;
    this.drainageRadiusM = drainageRadiusM;
    this.wellboreRadiusM = wellboreRadiusM;
    this.skin = skin;
    return this;
  }

  /**
   * Overrides the viscosity used in the matrix injectivity (for example the formation-water viscosity at reservoir
   * temperature). By default the injected fluid viscosity at bottom-hole conditions is used.
   *
   * @param viscosityPaS viscosity in Pa s
   * @return this model
   */
  public InjectionWellHydraulics setReservoirViscosity(double viscosityPaS) {
    this.reservoirViscosityPaS = viscosityPaS;
    return this;
  }

  /**
   * Returns the injection temperature at a true vertical depth.
   *
   * @param tvdM depth in m
   * @return temperature in K
   */
  private double temperatureAt(double tvdM) {
    if (thermalModel != null) {
      return thermalModel.temperatureAt(tvdM);
    }
    double total = tvd[tvd.length - 1];
    double f = total > 0.0 ? tvdM / total : 0.0;
    return wellheadTemperatureK + (bottomholeTemperatureK - wellheadTemperatureK) * f;
  }

  /** Local properties. */
  private static final class Local {
    double rho;
    double mu;
    int phases;
  }

  /** Pressure balance of one segment, evaluated at its mean pressure. */
  private static final class SegmentBalance {
    /** Density in kg/m3. */
    double density;
    /** Largest number of phases found. */
    int phases;
    /** Pressure gain from the weight of the fluid in bar. */
    double gravityBar;
    /** Pressure loss from friction in bar. */
    double frictionBar;
    /** End pressure that follows from the gain and the loss in bara. */
    double endPressureBara;
  }

  /** Reason why a segment has no accepted end pressure. */
  private enum SegmentFailure {
    /** The pressure falls below the lowest usable pressure. */
    PRESSURE_USED_UP,
    /** The iteration limit was reached. */
    NOT_CONVERGED
  }

  /** Signals inside the march that a segment has no steady solution. */
  private static final class NoSteadySolution extends Exception {
    private static final long serialVersionUID = 1000L;
    private final SegmentFailure failure;

    /**
     * Creates the signal.
     *
     * @param failure reason
     */
    NoSteadySolution(SegmentFailure failure) {
      super(failure.name(), null, false, false);
      this.failure = failure;
    }
  }

  /**
   * Flashes the fluid at a state.
   *
   * @param pBar pressure in bara
   * @param tK temperature in K
   * @return local properties
   */
  private Local props(double pBar, double tK) {
    SystemInterface f = fluid.clone();
    f.setPressure(pBar);
    f.setTemperature(tK);
    f.setMultiPhaseCheck(true);
    new ThermodynamicOperations(f).TPflash();
    f.initProperties();
    Local l = new Local();
    l.phases = f.getNumberOfPhases();
    if (l.phases == 1) {
      PhaseInterface ph = f.getPhase(0);
      l.rho = ph.getDensity("kg/m3");
      l.mu = ph.getViscosity("kg/msec");
    } else {
      double vol = 0.0;
      double mass = 0.0;
      double muMass = 0.0;
      for (int i = 0; i < l.phases; i++) {
        PhaseInterface ph = f.getPhase(i);
        double m = ph.getNumberOfMolesInPhase() * ph.getMolarMass();
        mass += m;
        vol += m / ph.getDensity("kg/m3");
        muMass += m * ph.getViscosity("kg/msec");
      }
      l.rho = mass / vol;
      l.mu = muMass / mass;
    }
    return l;
  }

  /**
   * Computes bottom-hole pressure for a given wellhead injection pressure.
   *
   * @param wellheadPressureBara injection pressure at the wellhead in bara
   * @return traverse result; check {@link Result#isFeasible()}, because the pressures are NaN below the depth where the
   * tubing cannot carry the rate
   * @throws IllegalArgumentException if the pressure is not positive and finite, or the rate is negative or not finite
   */
  public Result calculateFromWellhead(double wellheadPressureBara) {
    return march(wellheadPressureBara, true);
  }

  /**
   * Computes the wellhead pressure needed for a bottom-hole pressure.
   *
   * @param bottomholePressureBara bottom-hole flowing pressure in bara
   * @return traverse result; check {@link Result#isFeasible()}, because the pressures are NaN above the depth that the
   * column reaches
   * @throws IllegalArgumentException if the pressure is not positive and finite, or the rate is negative or not finite
   */
  public Result calculateFromBottomhole(double bottomholePressureBara) {
    return march(bottomholePressureBara, false);
  }

  /**
   * Marches along the survey, one segment at a time, and stops at the first segment without a steady solution.
   *
   * @param pStart start pressure in bara
   * @param downward true to march from wellhead to bottom
   * @return result
   */
  private Result march(double pStart, boolean downward) {
    requireValidInput(pStart);
    int n = md.length - 1;
    Result r = new Result(n);
    r.pressureBara[downward ? 0 : n] = pStart;
    double p = pStart;
    for (int k = 0; k < n; k++) {
      int i = downward ? k : n - 1 - k;
      SegmentBalance segment;
      try {
        segment = downward ? solveDownward(i, p) : solveUpward(i, p);
      } catch (NoSteadySolution noSolution) {
        r.markInfeasible(md[downward ? i : i + 1], describeFailure(noSolution.failure, i, p, downward));
        break;
      }
      r.gravityGainBar += segment.gravityBar;
      r.frictionLossBar += segment.frictionBar;
      r.densityKgPerM3[i] = segment.density;
      r.phaseCount[i] = segment.phases;
      r.twoPhase |= segment.phases > 1;
      p = segment.endPressureBara;
      r.pressureBara[downward ? i + 1 : i] = p;
    }
    for (int i = 0; i <= n; i++) {
      r.temperatureK[i] = temperatureAt(tvd[i]);
    }
    r.fracturePressureBara = getEffectiveFracturePressureBara(r.temperatureK[n]);
    return r;
  }

  /**
   * Refuses input that would give NaN pressures or friction in the wrong direction.
   *
   * @param startPressureBara start pressure in bara
   * @throws IllegalArgumentException if the pressure is not positive and finite, or the rate is negative or not finite
   */
  private void requireValidInput(double startPressureBara) {
    if (!(startPressureBara > 0.0) || Double.isInfinite(startPressureBara)) {
      throw new IllegalArgumentException("start pressure must be positive and finite, got " + startPressureBara);
    }
    if (!(massFlowKgPerS >= 0.0) || Double.isInfinite(massFlowKgPerS)) {
      throw new IllegalArgumentException(
          "mass injection rate must be zero or positive and finite, got " + massFlowKgPerS);
    }
  }

  /**
   * Calculates the end pressure of a segment from the properties at its mean pressure.
   *
   * @param i segment index, counted from the wellhead
   * @param startPressureBara pressure where the march enters the segment in bara
   * @param endPressureGuessBara assumed pressure where the march leaves the segment in bara
   * @param downward true if the march goes from wellhead to bottom
   * @return balance with the end pressure that follows from the assumed one
   */
  private SegmentBalance balance(int i, double startPressureBara, double endPressureGuessBara, boolean downward) {
    double length = md[i + 1] - md[i];
    double sinTheta = Math.min(1.0, Math.max(0.0, (tvd[i + 1] - tvd[i]) / length));
    double area = Math.PI * diameterM * diameterM / 4.0;
    Local l = props(0.5 * (startPressureBara + endPressureGuessBara), temperatureAt(0.5 * (tvd[i] + tvd[i + 1])));
    double velocity = massFlowKgPerS / (l.rho * area);
    double reynolds = l.rho * velocity * diameterM / l.mu;
    double frictionFactor = DriftFluxWellboreHydraulics.frictionFactor(reynolds, roughnessM / diameterM);
    SegmentBalance segment = new SegmentBalance();
    segment.density = l.rho;
    segment.phases = l.phases;
    segment.gravityBar = l.rho * G * sinTheta * length / 1.0e5;
    segment.frictionBar = frictionFactor * l.rho * velocity * velocity / (2.0 * diameterM) * length / 1.0e5;
    double netGainBar = segment.gravityBar - segment.frictionBar;
    segment.endPressureBara = startPressureBara + (downward ? netGainBar : -netGainBar);
    if (!Double.isFinite(segment.endPressureBara)) {
      throw new IllegalStateException("the fluid properties gave no finite pressure at " + md[i] + " m measured depth");
    }
    return segment;
  }

  /**
   * Solves a segment from its upper to its lower end by direct substitution from the start pressure.
   *
   * <p>
   * A higher pressure gives a denser fluid, which weighs more and has less friction. The calculated end pressure
   * therefore rises with the assumed one, and the iteration moves in one direction only. It stops at the solution
   * nearest to the start pressure, or passes the lowest usable pressure, and then no solution exists.
   * </p>
   *
   * @param i segment index, counted from the wellhead
   * @param startPressureBara pressure at the upper end in bara
   * @return converged balance
   * @throws NoSteadySolution if friction uses up the pressure, or the iteration limit is reached
   */
  private SegmentBalance solveDownward(int i, double startPressureBara) throws NoSteadySolution {
    double endPressure = startPressureBara;
    for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
      SegmentBalance segment = balance(i, startPressureBara, endPressure, true);
      if (segment.endPressureBara < MINIMUM_PRESSURE_BARA) {
        throw new NoSteadySolution(SegmentFailure.PRESSURE_USED_UP);
      }
      if (Math.abs(segment.endPressureBara - endPressure) < PRESSURE_TOLERANCE_BAR) {
        return segment;
      }
      endPressure = segment.endPressureBara;
    }
    throw new NoSteadySolution(SegmentFailure.NOT_CONVERGED);
  }

  /**
   * Solves a segment from its lower to its upper end.
   *
   * <p>
   * Here the calculated end pressure falls when the assumed one rises, so there is one solution at most, but direct
   * substitution can jump back and forth between gas and liquid. After a few iterations the solution is therefore
   * bracketed and found by bisection.
   * </p>
   *
   * @param i segment index, counted from the wellhead
   * @param startPressureBara pressure at the lower end in bara
   * @return converged balance
   * @throws NoSteadySolution if the pressure cannot lift the fluid to the upper end
   */
  private SegmentBalance solveUpward(int i, double startPressureBara) throws NoSteadySolution {
    double endPressure = startPressureBara;
    for (int iteration = 0; iteration < DIRECT_ITERATIONS; iteration++) {
      SegmentBalance segment = balance(i, startPressureBara, endPressure, false);
      boolean usable = segment.endPressureBara >= MINIMUM_PRESSURE_BARA;
      if (usable && Math.abs(segment.endPressureBara - endPressure) < PRESSURE_TOLERANCE_BAR) {
        return segment;
      }
      endPressure = Math.max(MINIMUM_PRESSURE_BARA, segment.endPressureBara);
    }
    return bisectUpward(i, startPressureBara);
  }

  /**
   * Finds the upper end pressure of a segment by bisection.
   *
   * <p>
   * The density of a pure fluid jumps at the saturation pressure. The solution can lie in that jump, where vapour and
   * liquid flow together. The balances on both sides are then mixed so that the pressure change agrees with the weight
   * and the friction.
   * </p>
   *
   * @param i segment index, counted from the wellhead
   * @param startPressureBara pressure at the lower end in bara
   * @return converged balance
   * @throws NoSteadySolution if the pressure cannot lift the fluid to the upper end
   */
  private SegmentBalance bisectUpward(int i, double startPressureBara) throws NoSteadySolution {
    double low = MINIMUM_PRESSURE_BARA;
    SegmentBalance atLow = balance(i, startPressureBara, low, false);
    if (atLow.endPressureBara < low) {
      throw new NoSteadySolution(SegmentFailure.PRESSURE_USED_UP);
    }
    // The calculated pressure falls with the assumed one, so it cannot be above this value for a higher assumption.
    double high = Math.max(startPressureBara, balance(i, startPressureBara, startPressureBara, false).endPressureBara);
    SegmentBalance atHigh = balance(i, startPressureBara, high, false);
    while (high - low > PRESSURE_TOLERANCE_BAR) {
      double middle = 0.5 * (low + high);
      SegmentBalance atMiddle = balance(i, startPressureBara, middle, false);
      if (atMiddle.endPressureBara > middle) {
        low = middle;
        atLow = atMiddle;
      } else {
        high = middle;
        atHigh = atMiddle;
      }
    }
    return mix(atLow, atHigh, 0.5 * (low + high));
  }

  /**
   * Mixes the balances on both sides of a solution so that they give the pressure of the solution.
   *
   * @param atLow balance just below the solution
   * @param atHigh balance just above the solution
   * @param solutionBara pressure of the solution in bara
   * @return mixed balance
   */
  private static SegmentBalance mix(SegmentBalance atLow, SegmentBalance atHigh, double solutionBara) {
    double span = atLow.endPressureBara - atHigh.endPressureBara;
    double weightHigh = span > 0.0 ? (atLow.endPressureBara - solutionBara) / span : 0.5;
    weightHigh = Math.min(1.0, Math.max(0.0, weightHigh));
    SegmentBalance mixed = new SegmentBalance();
    mixed.density = atLow.density + weightHigh * (atHigh.density - atLow.density);
    mixed.gravityBar = atLow.gravityBar + weightHigh * (atHigh.gravityBar - atLow.gravityBar);
    mixed.frictionBar = atLow.frictionBar + weightHigh * (atHigh.frictionBar - atLow.frictionBar);
    mixed.endPressureBara = solutionBara;
    boolean densityJumps = atHigh.density > 1.01 * atLow.density;
    mixed.phases = Math.max(densityJumps ? 2 : 1, Math.max(atLow.phases, atHigh.phases));
    return mixed;
  }

  /**
   * Describes why the march stopped.
   *
   * @param failure reason
   * @param i segment index, counted from the wellhead
   * @param pressureBara last pressure with a solution in bara
   * @param downward true if the march goes from wellhead to bottom
   * @return message for the user
   */
  private String describeFailure(SegmentFailure failure, int i, double pressureBara, boolean downward) {
    String place = String.format(Locale.ROOT, "between %.0f and %.0f m measured depth at %.4g kg/s", md[i], md[i + 1],
        massFlowKgPerS);
    if (failure == SegmentFailure.NOT_CONVERGED) {
      return "The pressure calculation did not converge " + place
          + ". The rate is very close to the highest rate that the tubing can carry.";
    }
    String reason = downward
        ? "Friction uses up the pressure %s, so the tubing cannot carry this rate. The pressure is %.4g bara at the top"
            + " of this segment. Raise the wellhead pressure, lower the rate or use a larger tubing."
        : "The pressure cannot lift the column %s: it would fall below " + MINIMUM_PRESSURE_BARA
            + " bara. The pressure is %.4g bara at the bottom of this segment.";
    return String.format(Locale.ROOT, reason, place, pressureBara);
  }

  /**
   * Returns the effective fracture pressure at the bottom with thermal stress reduction.
   *
   * @param bottomInjectionTemperatureK injection fluid temperature at the bottom in K
   * @return fracture pressure in bara, or NaN if no fracture gradient was set
   */
  public double getEffectiveFracturePressureBara(double bottomInjectionTemperatureK) {
    if (fractureGradientBarPerM <= 0.0) {
      return Double.NaN;
    }
    double pFrac = fractureGradientBarPerM * tvd[tvd.length - 1];
    double dT = Double.isNaN(formationTemperatureBottomK) ? 0.0
        : Math.max(0.0, formationTemperatureBottomK - bottomInjectionTemperatureK);
    double reductionBar = rockExpansionPerK * rockYoungGPa * 1.0e9 / (1.0 - rockPoisson) * dT / 1.0e5;
    return pFrac - reductionBar;
  }

  /**
   * Returns the matrix (Darcy) injection mass rate at a bottom-hole pressure.
   *
   * @param bottomholePressureBara bottom-hole pressure in bara
   * @return mass rate in kg/s (zero if not above reservoir pressure, NaN if the pressure is NaN)
   */
  public double matrixMassRateKgPerS(double bottomholePressureBara) {
    if (Double.isNaN(bottomholePressureBara)) {
      return Double.NaN;
    }
    if (bottomholePressureBara <= reservoirPressureBara) {
      return 0.0;
    }
    Local l = props(bottomholePressureBara, temperatureAt(tvd[tvd.length - 1]));
    double mu = Double.isNaN(reservoirViscosityPaS) ? l.mu : reservoirViscosityPaS;
    double qRes = 2.0 * Math.PI * permeabilityM2 * thicknessM * (bottomholePressureBara - reservoirPressureBara) * 1.0e5
        / (mu * (Math.log(drainageRadiusM / wellboreRadiusM) - 0.75 + skin));
    return qRes * l.rho;
  }

  /**
   * Finds the matrix operating point at a wellhead pressure: the rate at which the tubing bottom-hole pressure equals
   * the pressure demanded by the reservoir; the rate is capped at the fracture pressure.
   *
   * <p>
   * The rate is found by bisection. A rate without a steady solution in the tubing is too high. If the reservoir can
   * take more than the tubing can carry, the highest rate of the tubing is returned and
   * {@link OperatingPoint#isTubingLimited()} is true.
   * </p>
   *
   * @param wellheadPressureBara wellhead injection pressure in bara
   * @return operating point; the rate is zero and the pressure NaN if no rate has a steady solution
   */
  public OperatingPoint findOperatingPoint(double wellheadPressureBara) {
    double saved = massFlowKgPerS;
    try {
      double lo = LOWEST_SEARCH_RATE;
      double hi = HIGHEST_SEARCH_RATE;
      Result atLo = calculateAtRate(lo, wellheadPressureBara);
      Result atHi = null;
      if (!atLo.isFeasible()) {
        return OperatingPoint.withoutSolution(atLo);
      }
      for (int i = 0; i < 40; i++) {
        double mid = 0.5 * (lo + hi);
        Result atMid = calculateAtRate(mid, wellheadPressureBara);
        if (atMid.isFeasible() && matrixMassRateKgPerS(atMid.getBottomholePressureBara()) > mid) {
          lo = mid;
          atLo = atMid;
        } else {
          hi = mid;
          atHi = atMid;
        }
      }
      return createOperatingPoint(lo, atLo, atHi);
    } finally {
      massFlowKgPerS = saved;
    }
  }

  /**
   * Computes the traverse from the wellhead at another rate.
   *
   * @param rateKgPerS mass rate in kg/s
   * @param wellheadPressureBara wellhead pressure in bara
   * @return traverse result
   */
  private Result calculateAtRate(double rateKgPerS, double wellheadPressureBara) {
    massFlowKgPerS = rateKgPerS;
    return calculateFromWellhead(wellheadPressureBara);
  }

  /**
   * Creates the operating point from the two rates that enclose it.
   *
   * <p>
   * The two rates are practically equal, so their bottom-hole pressures are equal too at a true operating point. If the
   * higher rate has no solution, or its pressure is much lower, the tubing sets the limit.
   * </p>
   *
   * @param rateKgPerS highest rate that the tubing can carry and the reservoir can take, in kg/s
   * @param traverse traverse at that rate
   * @param traverseAbove traverse at the rate just above, or null if the search ended at its highest rate
   * @return operating point
   */
  private OperatingPoint createOperatingPoint(double rateKgPerS, Result traverse, Result traverseAbove) {
    OperatingPoint op = new OperatingPoint();
    op.massRateKgPerS = rateKgPerS;
    op.bottomholePressureBara = traverse.getBottomholePressureBara();
    op.fracturePressureBara = traverse.fracturePressureBara;
    op.fractureLimited = !Double.isNaN(op.fracturePressureBara) && op.bottomholePressureBara > op.fracturePressureBara;
    op.cappedMassRateKgPerS = op.fractureLimited ? matrixMassRateKgPerS(op.fracturePressureBara) : rateKgPerS;
    op.searchLimited = traverseAbove == null;
    op.tubingLimited = traverseAbove != null
        && (!traverseAbove.isFeasible() || op.bottomholePressureBara - traverseAbove.getBottomholePressureBara() > 0.1);
    return op;
  }

  /** Result of a tubing traverse. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1000L;
    private double[] pressureBara;
    private double[] temperatureK;
    private double[] densityKgPerM3;
    private int[] phaseCount;
    private double gravityGainBar;
    private double frictionLossBar;
    private double fracturePressureBara = Double.NaN;
    private boolean twoPhase;
    private boolean feasible = true;
    private double infeasibleDepthM = Double.NaN;
    private String infeasibleReason = "";

    /**
     * Creates a result without solved segments.
     *
     * @param segments number of segments
     */
    private Result(int segments) {
      pressureBara = new double[segments + 1];
      temperatureK = new double[segments + 1];
      densityKgPerM3 = new double[segments];
      phaseCount = new int[segments];
      Arrays.fill(pressureBara, Double.NaN);
      Arrays.fill(densityKgPerM3, Double.NaN);
    }

    /**
     * Records that the march stopped before the end of the well.
     *
     * @param depthM measured depth that was reached in m
     * @param reason message for the user
     */
    private void markInfeasible(double depthM, String reason) {
      feasible = false;
      infeasibleDepthM = depthM;
      infeasibleReason = reason;
      gravityGainBar = Double.NaN;
      frictionLossBar = Double.NaN;
    }

    /**
     * Checks whether the whole well has a steady solution. If not, the pressures and densities beyond
     * {@link #getInfeasibleDepthM()} are NaN and their phase counts are zero.
     *
     * @return true if the traverse reached the other end of the well
     */
    public boolean isFeasible() {
      return feasible;
    }

    /**
     * Gets the last measured depth with a solution when the traverse is not feasible.
     *
     * @return measured depth in m, NaN if the traverse is feasible
     */
    public double getInfeasibleDepthM() {
      return infeasibleDepthM;
    }

    /**
     * Gets the reason why the traverse is not feasible.
     *
     * @return message, empty if the traverse is feasible
     */
    public String getInfeasibleReason() {
      return infeasibleReason;
    }

    /**
     * Gets node pressures (wellhead first).
     *
     * @return pressures in bara
     */
    public double[] getPressureBara() {
      return pressureBara.clone();
    }

    /**
     * Gets node temperatures.
     *
     * @return temperatures in K
     */
    public double[] getTemperatureK() {
      return temperatureK.clone();
    }

    /**
     * Gets segment densities.
     *
     * @return densities in kg/m3
     */
    public double[] getDensityKgPerM3() {
      return densityKgPerM3.clone();
    }

    /**
     * Gets the number of phases in each segment.
     *
     * @return phase counts
     */
    public int[] getPhaseCount() {
      return phaseCount.clone();
    }

    /**
     * Gets the wellhead pressure.
     *
     * @return pressure in bara, NaN if an upward traverse is not feasible
     */
    public double getWellheadPressureBara() {
      return pressureBara[0];
    }

    /**
     * Gets the bottom-hole pressure.
     *
     * @return pressure in bara, NaN if a downward traverse is not feasible
     */
    public double getBottomholePressureBara() {
      return pressureBara[pressureBara.length - 1];
    }

    /**
     * Gets the hydrostatic pressure gain.
     *
     * @return pressure in bar, NaN if the traverse is not feasible
     */
    public double getGravityGainBar() {
      return gravityGainBar;
    }

    /**
     * Gets the friction pressure loss.
     *
     * @return pressure in bar, NaN if the traverse is not feasible
     */
    public double getFrictionLossBar() {
      return frictionLossBar;
    }

    /**
     * Gets the effective fracture pressure at the bottom.
     *
     * @return pressure in bara, NaN if no fracture data were set
     */
    public double getFracturePressureBara() {
      return fracturePressureBara;
    }

    /**
     * Gets the margin from the bottom-hole pressure to the effective fracture pressure.
     *
     * @return margin in bar (positive is below fracture pressure), NaN if no fracture data were set
     */
    public double getFractureMarginBar() {
      return fracturePressureBara - getBottomholePressureBara();
    }

    /**
     * Checks whether any segment was two-phase.
     *
     * @return true if a two-phase segment occurred (homogeneous treatment applied)
     */
    public boolean isTwoPhase() {
      return twoPhase;
    }
  }

  /** Matrix operating point of an injector. */
  public static final class OperatingPoint implements Serializable {
    private static final long serialVersionUID = 1000L;
    private double massRateKgPerS;
    private double bottomholePressureBara;
    private double fracturePressureBara = Double.NaN;
    private boolean fractureLimited;
    private double cappedMassRateKgPerS;
    private boolean tubingLimited;
    private boolean searchLimited;
    private String noSolutionReason = "";

    /**
     * Creates the answer for a well without a steady solution at any rate.
     *
     * @param traverse traverse at the lowest rate
     * @return operating point with zero rate and unknown bottom-hole pressure
     */
    private static OperatingPoint withoutSolution(Result traverse) {
      OperatingPoint op = new OperatingPoint();
      op.bottomholePressureBara = Double.NaN;
      op.fracturePressureBara = traverse.fracturePressureBara;
      op.noSolutionReason = traverse.infeasibleReason;
      return op;
    }

    /**
     * Checks whether the tubing sets the rate. The reservoir could then take more than the tubing can carry, and the
     * bottom-hole pressure is higher than the reservoir needs.
     *
     * @return true if the rate is the highest that the tubing can carry
     */
    public boolean isTubingLimited() {
      return tubingLimited;
    }

    /**
     * Gets the matrix-flow mass rate at the wellhead pressure.
     *
     * @return rate in kg/s
     */
    public double getMassRateKgPerS() {
      return massRateKgPerS;
    }

    /**
     * Gets the bottom-hole pressure at the operating point.
     *
     * @return pressure in bara
     */
    public double getBottomholePressureBara() {
      return bottomholePressureBara;
    }

    /**
     * Gets the effective fracture pressure.
     *
     * @return pressure in bara, NaN if not set
     */
    public double getFracturePressureBara() {
      return fracturePressureBara;
    }

    /**
     * Checks whether the matrix operating point would exceed the fracture pressure.
     *
     * @return true if fracturing is predicted
     */
    public boolean isFractureLimited() {
      return fractureLimited;
    }

    /**
     * Gets the matrix rate capped at the fracture pressure.
     *
     * @return rate in kg/s
     */
    public double getCappedMassRateKgPerS() {
      return cappedMassRateKgPerS;
    }

    /**
     * Lists human-readable warnings for the operating point.
     *
     * @return list of warnings
     */
    public List<String> getWarnings() {
      List<String> w = new ArrayList<String>();
      if (fractureLimited) {
        w.add("Matrix operating point exceeds the effective fracture pressure; rate capped at " + cappedMassRateKgPerS
            + " kg/s");
      }
      if (tubingLimited) {
        w.add("The tubing cannot carry more than " + massRateKgPerS
            + " kg/s at this wellhead pressure; the reservoir could take more");
      }
      if (searchLimited) {
        w.add("The rate search stopped at its upper limit of " + HIGHEST_SEARCH_RATE + " kg/s");
      }
      if (!noSolutionReason.isEmpty()) {
        w.add("No operating point: " + noSolutionReason);
      }
      return w;
    }
  }
}
