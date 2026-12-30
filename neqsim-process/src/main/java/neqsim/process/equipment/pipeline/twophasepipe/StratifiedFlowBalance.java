package neqsim.process.equipment.pipeline.twophasepipe;

import java.util.function.DoubleUnaryOperator;

/**
 * Steady momentum balance of stratified gas-liquid pipe flow (Taitel and Dukler, 1976).
 *
 * <p>
 * Both phases share the same axial pressure gradient. Eliminating it from the two one-dimensional momentum equations
 * gives one balance between gas wall friction, liquid wall friction, interface friction and gravity:
 * </p>
 *
 * <pre>
 * tau_wG S_G / A_G - tau_wL S_L / A_L + tau_i S_i (1/A_L + 1/A_G) - (rho_L - rho_G) g sin(theta) = 0
 * </pre>
 *
 * <p>
 * The wall shear stresses use the smooth-pipe Fanning factors of the original paper, the larger of 16/Re (laminar) and
 * 0.046 Re^-0.2 (turbulent). The interface is as smooth as the wall and sees the velocity difference between the
 * phases. The original paper leaves out the liquid velocity there, because low-pressure gas is much faster than the
 * liquid. That is not so for dense gas or for a liquid film that runs downhill, so the difference is kept here.
 * </p>
 *
 * <p>
 * The balance is used in two directions. {@link #solveLiquidHoldup} finds the level for given superficial velocities.
 * {@link #solveGasVelocity} finds the phase velocities for a level that a transient model already has transported.
 * Every geometry factor is a function of the wetted angle only. The level search therefore reads them from a table that
 * is built once, which keeps the search cheap enough for each cell and time step.
 * </p>
 *
 * <p>
 * Reference: Taitel, Y. and Dukler, A.E. (1976). A model for predicting flow regime transitions in horizontal and near
 * horizontal gas-liquid flow. AIChE Journal 22(1), 47-55.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class StratifiedFlowBalance {
  /** Gravitational acceleration in m/s2. */
  private static final double GRAVITY = 9.81;
  /** Coefficient of the laminar Fanning friction factor, 16/Re. */
  private static final double LAMINAR_COEFFICIENT = 16.0;
  /** Coefficient of the turbulent smooth-pipe Fanning friction factor. */
  private static final double TURBULENT_COEFFICIENT = 0.046;
  /** Reynolds exponent of the turbulent smooth-pipe Fanning friction factor. */
  private static final double TURBULENT_EXPONENT = -0.2;
  /** Reynolds number below which the laminar friction factor is always the larger one. */
  private static final double LAMINAR_LIMIT = 1500.0;
  /** Number of wetted angles in the search for the first change of sign. */
  private static final int NODES = 64;
  /** Maximum number of refinements inside a bracket. */
  private static final int MAX_REFINEMENTS = 60;
  /** Relative width at which a bracket is accepted. */
  private static final double RELATIVE_TOLERANCE = 1.0e-9;
  /** Geometry at equally spaced wetted angles, from almost dry to almost full. */
  private static final Geometry[] TABLE = createTable();

  /** This class has only static methods. */
  private StratifiedFlowBalance() {
  }

  /**
   * Geometry factors of a stratified cross-section, made dimensionless with the pipe diameter and area.
   */
  private static final class Geometry {
    /** Wetted angle in radians, 0 for a dry and 2 pi for a full pipe. */
    private final double angle;
    /** Liquid area divided by pipe area. */
    private final double liquidHoldup;
    /** Reynolds number factor of the liquid: Re_L = Re_SL times this value. */
    private final double liquidReynolds;
    /** Reynolds number factor of the gas: Re_G = Re_SG times this value. */
    private final double gasReynolds;
    /** Turbulent friction correction of the liquid. */
    private final double liquidTurbulent;
    /** Turbulent friction correction of the gas. */
    private final double gasTurbulent;
    /** Wall friction area factor of the liquid. */
    private final double liquidShear;
    /** Wall friction area factor of the gas. */
    private final double gasShear;
    /** Interface friction area factor, for a velocity difference relative to the gas velocity. */
    private final double interfaceShear;

    /**
     * Calculate the factors for one wetted angle.
     *
     * @param angle wetted angle in radians, between 0 and 2 pi
     */
    private Geometry(double angle) {
      this.angle = angle;
      double full = 2.0 * Math.PI;
      liquidHoldup = (angle - Math.sin(angle)) / full;
      double gasHoldup = 1.0 - liquidHoldup;
      // Perimeters divided by the diameter
      double liquidWall = 0.5 * angle;
      double gasWall = Math.PI - liquidWall;
      double surface = Math.sin(0.5 * angle);
      // Hydraulic diameters: the liquid has a free surface, the gas is bounded by wall and interface.
      liquidReynolds = Math.PI / liquidWall;
      gasReynolds = Math.PI / (gasWall + surface);
      liquidTurbulent = Math.pow(liquidReynolds, TURBULENT_EXPONENT);
      gasTurbulent = Math.pow(gasReynolds, TURBULENT_EXPONENT);
      // tau S / A with tau = f rho v^2 / 2 and v = U_S / holdup
      liquidShear = liquidWall / (liquidHoldup * liquidHoldup * liquidHoldup);
      gasShear = gasWall / (gasHoldup * gasHoldup * gasHoldup);
      interfaceShear = surface * (1.0 / liquidHoldup + 1.0 / gasHoldup);
    }
  }

  /**
   * Fluid properties and gravity, combined to the factors that the balance needs.
   */
  private static final class Load {
    /** Factor of the liquid Reynolds number, rho_L D / mu_L in s/m. */
    private final double liquidReynolds;
    /** Factor of the gas Reynolds number, rho_G D / mu_G in s/m. */
    private final double gasReynolds;
    /** Liquid Reynolds factor to the power of the turbulent exponent. */
    private final double liquidTurbulent;
    /** Gas Reynolds factor to the power of the turbulent exponent. */
    private final double gasTurbulent;
    /** Factor of the liquid friction, 2 rho_L / (pi D). */
    private final double liquidScale;
    /** Factor of the gas friction, 2 rho_G / (pi D). */
    private final double gasScale;
    /** Gravity difference (rho_L - rho_G) g sin(theta) in Pa/m. */
    private final double gravity;

    /**
     * Combine properties.
     *
     * @param diameter pipe diameter in m
     * @param inclination pipe inclination in radians, positive uphill
     * @param liquidDensity liquid density in kg/m3
     * @param gasDensity gas density in kg/m3
     * @param liquidViscosity liquid viscosity in Pa s
     * @param gasViscosity gas viscosity in Pa s
     */
    private Load(double diameter, double inclination, double liquidDensity, double gasDensity, double liquidViscosity,
        double gasViscosity) {
      liquidReynolds = liquidDensity * diameter / liquidViscosity;
      gasReynolds = gasDensity * diameter / gasViscosity;
      liquidTurbulent = Math.pow(liquidReynolds, TURBULENT_EXPONENT);
      gasTurbulent = Math.pow(gasReynolds, TURBULENT_EXPONENT);
      liquidScale = 2.0 * liquidDensity / (Math.PI * diameter);
      gasScale = 2.0 * gasDensity / (Math.PI * diameter);
      gravity = (liquidDensity - gasDensity) * GRAVITY * Math.sin(inclination);
    }
  }

  /**
   * Calculate the Fanning friction factor times velocity squared, with the sign of the velocity.
   *
   * @param velocity velocity in m/s
   * @param turbulentFactor (Re / |velocity|)^-0.2 in (s/m)^-0.2
   * @param reynoldsFactor Re / |velocity| in s/m
   * @return f v |v| in m2/s2, which goes to zero with the velocity
   */
  private static double signedFriction(double velocity, double turbulentFactor, double reynoldsFactor) {
    double speed = Math.abs(velocity);
    double laminar = LAMINAR_COEFFICIENT / reynoldsFactor * speed;
    // The turbulent term can only be the larger one above Re = 1502. Most power calls are saved below that.
    double turbulent = speed * reynoldsFactor > LAMINAR_LIMIT
        ? TURBULENT_COEFFICIENT * turbulentFactor * Math.pow(speed, 2.0 + TURBULENT_EXPONENT)
        : 0.0;
    return Math.signum(velocity) * Math.max(laminar, turbulent);
  }

  /**
   * Build the geometry table.
   *
   * @return geometry at the middle of equally wide steps in wetted angle
   */
  private static Geometry[] createTable() {
    Geometry[] table = new Geometry[NODES];
    for (int i = 0; i < NODES; i++) {
      table[i] = new Geometry(2.0 * Math.PI * (i + 0.5) / NODES);
    }
    return table;
  }

  /**
   * Evaluate the momentum balance.
   *
   * @param geometry cross-section geometry
   * @param load fluid properties and gravity
   * @param liquidSuperficial liquid superficial velocity in m/s
   * @param gasSuperficial gas superficial velocity in m/s
   * @return residual in Pa/m, negative when the gas does not pull the liquid hard enough
   */
  private static double residual(Geometry geometry, Load load, double liquidSuperficial, double gasSuperficial) {
    double gasHoldup = 1.0 - geometry.liquidHoldup;
    // Velocity difference as a superficial gas velocity, so that all gas terms have the same Reynolds factor
    double difference = gasSuperficial - liquidSuperficial * gasHoldup / geometry.liquidHoldup;
    double gasReynolds = load.gasReynolds * geometry.gasReynolds;
    double liquidReynolds = load.liquidReynolds * geometry.liquidReynolds;
    double gasTurbulent = load.gasTurbulent * geometry.gasTurbulent;
    double gasWall = geometry.gasShear * signedFriction(gasSuperficial, gasTurbulent, gasReynolds);
    double surface = geometry.interfaceShear / (gasHoldup * gasHoldup)
        * signedFriction(difference, gasTurbulent, gasReynolds);
    double liquidWall = geometry.liquidShear
        * signedFriction(liquidSuperficial, load.liquidTurbulent * geometry.liquidTurbulent, liquidReynolds);
    return load.gasScale * (gasWall + surface) - load.liquidScale * liquidWall - load.gravity;
  }

  /**
   * Find the equilibrium liquid holdup for given superficial velocities.
   *
   * <p>
   * The search goes upwards from an almost dry pipe to the first change of sign and then halves that interval. Uphill
   * flow can have three solutions. The lowest one is the stable one that is seen when the pipe fills, and it is the
   * normal choice. No start value is needed, so the result can not depend on one.
   * </p>
   *
   * @param liquidSuperficialVelocity liquid superficial velocity in m/s
   * @param gasSuperficialVelocity gas superficial velocity in m/s, with the same sign as the liquid
   * @param diameter pipe diameter in m
   * @param inclination pipe inclination in radians, positive uphill
   * @param liquidDensity liquid density in kg/m3
   * @param gasDensity gas density in kg/m3
   * @param liquidViscosity liquid viscosity in Pa s
   * @param gasViscosity gas viscosity in Pa s
   * @return liquid holdup between 0 and 1, or NaN when the input has no stratified co-current solution
   */
  static double solveLiquidHoldup(double liquidSuperficialVelocity, double gasSuperficialVelocity, double diameter,
      double inclination, double liquidDensity, double gasDensity, double liquidViscosity, double gasViscosity) {
    boolean coCurrent = liquidSuperficialVelocity * gasSuperficialVelocity > 0.0;
    if (!coCurrent || !validProperties(diameter, liquidDensity, gasDensity, liquidViscosity, gasViscosity)
        || !Double.isFinite(inclination)) {
      return Double.NaN;
    }
    // Flow towards the inlet is the same problem seen from the other end of the pipe.
    double direction = Math.signum(gasSuperficialVelocity);
    double liquid = Math.abs(liquidSuperficialVelocity);
    double gas = Math.abs(gasSuperficialVelocity);
    Load load = new Load(diameter, direction * inclination, liquidDensity, gasDensity, liquidViscosity, gasViscosity);

    if (residual(TABLE[0], load, liquid, gas) >= 0.0) {
      return TABLE[0].liquidHoldup;
    }
    for (int i = 1; i < NODES; i++) {
      if (residual(TABLE[i], load, liquid, gas) >= 0.0) {
        return refineLiquidHoldup(TABLE[i - 1].angle, TABLE[i].angle, load, liquid, gas);
      }
    }
    return TABLE[NODES - 1].liquidHoldup;
  }

  /**
   * Halve an interval of wetted angles that holds a solution.
   *
   * @param lowerAngle wetted angle with a negative residual
   * @param upperAngle wetted angle with a positive residual
   * @param load fluid properties and gravity
   * @param liquid liquid superficial velocity in m/s
   * @param gas gas superficial velocity in m/s
   * @return liquid holdup at the solution
   */
  private static double refineLiquidHoldup(double lowerAngle, double upperAngle, Load load, double liquid, double gas) {
    double lower = lowerAngle;
    double upper = upperAngle;
    Geometry middle = new Geometry(0.5 * (lower + upper));
    for (int i = 0; i < MAX_REFINEMENTS && upper - lower > 1.0e-8 * upper; i++) {
      if (residual(middle, load, liquid, gas) < 0.0) {
        lower = middle.angle;
      } else {
        upper = middle.angle;
      }
      middle = new Geometry(0.5 * (lower + upper));
    }
    return middle.liquidHoldup;
  }

  /**
   * Find the gas velocity for a liquid holdup and a total mass flux that are already known.
   *
   * <p>
   * A transient model carries both the holdup and the momentum of each cell, so only the slip between the phases is
   * unknown. The liquid velocity follows from the mass flux. More gas velocity then always means less liquid velocity,
   * and both raise the residual of the balance. It has therefore exactly one solution, also for a liquid film that runs
   * back against the gas. The search starts at a guess, normally the velocity from the last time step, takes secant
   * steps that are made a little too long until the sign changes, and closes that interval with the Illinois variant of
   * the secant method. The guess only saves time. It does not change the result.
   * </p>
   *
   * @param massFlux total mass flux in kg/(m2 s)
   * @param guess start value for the gas velocity in m/s, any finite value
   * @param liquidHoldup liquid holdup, between 0 and 1
   * @param diameter pipe diameter in m
   * @param inclination pipe inclination in radians, positive uphill
   * @param liquidDensity liquid density in kg/m3
   * @param gasDensity gas density in kg/m3
   * @param liquidViscosity liquid viscosity in Pa s
   * @param gasViscosity gas viscosity in Pa s
   * @return gas velocity in m/s, or NaN when the input can not be used or no solution is found
   */
  static double solveGasVelocity(double massFlux, double guess, double liquidHoldup, double diameter,
      double inclination, double liquidDensity, double gasDensity, double liquidViscosity, double gasViscosity) {
    double gasHoldup = 1.0 - liquidHoldup;
    if (!validProperties(diameter, liquidDensity, gasDensity, liquidViscosity, gasViscosity, liquidHoldup, gasHoldup)
        || !Double.isFinite(massFlux + guess + inclination)) {
      return Double.NaN;
    }
    Geometry geometry = new Geometry(wettedAngle(liquidHoldup));
    Load load = new Load(diameter, inclination, liquidDensity, gasDensity, liquidViscosity, gasViscosity);
    DoubleUnaryOperator balance = gasVelocity -> {
      double gasSuperficial = gasHoldup * gasVelocity;
      return residual(geometry, load, (massFlux - gasDensity * gasSuperficial) / liquidDensity, gasSuperficial);
    };
    double near = guess;
    double nearResidual = balance.applyAsDouble(near);
    // The residual rises with the gas velocity, so its sign gives the direction to the solution.
    double step = -Math.signum(nearResidual) * 1.0e-4 * (1.0 + Math.abs(near));
    for (int i = 0; i < MAX_REFINEMENTS && nearResidual != 0.0; i++) {
      double far = near + step;
      double farResidual = balance.applyAsDouble(far);
      if (farResidual * nearResidual <= 0.0) {
        return closeBracket(balance, near, nearResidual, far, farResidual);
      }
      // Go 10 % past the solution of the secant line, but at least twice and at most 1000 times as far as before
      double secant = -1.1 * farResidual * step / (farResidual - nearResidual);
      double ratio = Math.max(2.0, Math.min(1000.0, secant / step));
      near = far;
      nearResidual = farResidual;
      step *= ratio;
    }
    return nearResidual == 0.0 ? near : Double.NaN;
  }

  /**
   * Calculate how much of a small extra mass flux goes to the gas at constant holdup.
   *
   * <p>
   * Both phases must still follow the momentum balance, so the residual stays zero. The result is the ratio of its two
   * partial derivatives, which are taken with small steps in the mass flux of each phase.
   * </p>
   *
   * @param gasVelocity gas velocity in m/s
   * @param liquidVelocity liquid velocity in m/s
   * @param liquidHoldup liquid holdup, between 0 and 1
   * @param diameter pipe diameter in m
   * @param liquidDensity liquid density in kg/m3
   * @param gasDensity gas density in kg/m3
   * @param liquidViscosity liquid viscosity in Pa s
   * @param gasViscosity gas viscosity in Pa s
   * @return share between 0 and 1, or 1 (the largest possible) when it can not be calculated
   */
  static double gasShareOfMassFluxChange(double gasVelocity, double liquidVelocity, double liquidHoldup,
      double diameter, double liquidDensity, double gasDensity, double liquidViscosity, double gasViscosity) {
    double gasHoldup = 1.0 - liquidHoldup;
    if (!validProperties(diameter, liquidDensity, gasDensity, liquidViscosity, gasViscosity, liquidHoldup, gasHoldup)
        || !Double.isFinite(gasVelocity + liquidVelocity)) {
      return 1.0;
    }
    Geometry geometry = new Geometry(wettedAngle(liquidHoldup));
    Load load = new Load(diameter, 0.0, liquidDensity, gasDensity, liquidViscosity, gasViscosity);
    double gas = gasHoldup * gasVelocity;
    double liquid = liquidHoldup * liquidVelocity;
    double step = 1.0e-4 * (gasDensity * Math.abs(gas) + liquidDensity * Math.abs(liquid) + 1.0e-3);
    double base = residual(geometry, load, liquid, gas);
    double gasSlope = residual(geometry, load, liquid, gas + step / gasDensity) - base;
    double liquidSlope = base - residual(geometry, load, liquid + step / liquidDensity, gas);
    double share = liquidSlope / (gasSlope + liquidSlope);
    return share >= 0.0 && share <= 1.0 ? share : 1.0;
  }

  /**
   * Close an interval around a root with the Illinois method.
   *
   * @param function monotone function
   * @param firstPoint first end of the interval
   * @param firstValue function value at the first end
   * @param secondPoint second end of the interval
   * @param secondValue function value at the second end, with the opposite sign or zero
   * @return root of the function, or NaN when the function is not finite
   */
  private static double closeBracket(DoubleUnaryOperator function, double firstPoint, double firstValue,
      double secondPoint, double secondValue) {
    double a = firstPoint;
    double fa = firstValue;
    double b = secondPoint;
    double fb = secondValue;
    for (int i = 0; i < MAX_REFINEMENTS && fb != 0.0; i++) {
      double c = b - fb * (b - a) / (fb - fa);
      double fc = function.applyAsDouble(c);
      if (!Double.isFinite(fc)) {
        return Double.NaN;
      }
      if (fc * fb < 0.0) {
        a = b;
        fa = fb;
      } else {
        // The same end was kept twice. Half its weight, or the method slows down.
        fa *= 0.5;
      }
      boolean converged = Math.abs(c - b) <= RELATIVE_TOLERANCE * (1.0 + Math.abs(c));
      b = c;
      fb = fc;
      if (converged) {
        break;
      }
    }
    return b;
  }

  /**
   * Find the wetted angle for a liquid holdup.
   *
   * <p>
   * Solves angle - sin(angle) = 2 pi holdup with Newton steps from the explicit approximation of Biberg (1999), which
   * is already within 0.002 rad.
   * </p>
   *
   * @param liquidHoldup liquid holdup between 0 and 1
   * @return wetted angle in radians
   */
  static double wettedAngle(double liquidHoldup) {
    double full = 2.0 * Math.PI;
    double bounded = Math.max(TABLE[0].liquidHoldup, Math.min(TABLE[NODES - 1].liquidHoldup, liquidHoldup));
    double half = Math.PI * bounded
        + Math.cbrt(1.5 * Math.PI) * (1.0 - 2.0 * bounded + Math.cbrt(bounded) - Math.cbrt(1.0 - bounded));
    double angle = 2.0 * half;
    for (int i = 0; i < 3; i++) {
      angle -= (angle - Math.sin(angle) - full * bounded) / (1.0 - Math.cos(angle));
    }
    return angle;
  }

  /**
   * Check that properties are positive and finite.
   *
   * @param values properties to check
   * @return true when all values can be used
   */
  private static boolean validProperties(double... values) {
    for (double value : values) {
      if (!(value > 0.0) || Double.isInfinite(value)) {
        return false;
      }
    }
    return true;
  }
}
