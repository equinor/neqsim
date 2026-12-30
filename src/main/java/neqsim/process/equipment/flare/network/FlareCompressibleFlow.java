package neqsim.process.equipment.flare.network;

/**
 * Pressure change of compressible gas flow through the elements of a flare network: a pipe, a sudden size change and
 * the nozzle of a flare tip.
 *
 * <p>
 * All methods work from the known state downstream to the pressure upstream, which is the direction a flare network is
 * solved in. Gas properties come from a {@link FlareGasStream}, so density follows the real-gas isenthalp of the
 * stream.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class FlareCompressibleFlow {
  private static final double GRAVITY = 9.80665;
  /** Lowest value of the compressibility denominator 1 - G<sup>2</sup>(d&rho;/dP)/&rho;<sup>2</sup> that is used. */
  static final double MIN_DENOMINATOR = 0.05;

  /**
   * Utility class, not instantiated.
   */
  private FlareCompressibleFlow() {
  }

  /**
   * Dynamic pressure of a flow.
   *
   * @param flow mass flow, kg/s
   * @param area flow area, m2
   * @param rho density, kg/m3
   * @return &rho;v<sup>2</sup>/2, Pa
   */
  public static double dynamicPressure(double flow, double area, double rho) {
    double flux = flow / area;
    return flux * flux / (2.0 * rho);
  }

  /**
   * Solves p + a / &rho;(p) = b for the subsonic (higher) pressure. If the equation has no solution the flow is beyond
   * the limit of the relation and the pressure at that limit is returned.
   *
   * @param stream gas stream
   * @param a momentum term, kg2/(m4 s2)
   * @param b right-hand side, Pa
   * @return pressure, Pa
   */
  static double subsonicRoot(FlareGasStream stream, double a, double b) {
    double p = b;
    for (int i = 0; i < 100; i++) {
      double rho = stream.density(p);
      double slope = 1.0 - a * stream.densityPressureDerivative(p) / (rho * rho);
      if (slope < MIN_DENOMINATOR) {
        return p;
      }
      double step = (p + a / rho - b) / slope;
      p -= step;
      if (Math.abs(step) < 1.0e-11 * p) {
        break;
      }
    }
    return p;
  }

  /**
   * Static pressure of a flow with a given total pressure (static pressure plus &rho;v<sup>2</sup>/2).
   *
   * @param stream gas stream
   * @param flow mass flow, kg/s
   * @param area flow area, m2
   * @param totalPa total pressure, Pa
   * @return static pressure, Pa
   */
  public static double staticFromTotal(FlareGasStream stream, double flow, double area, double totalPa) {
    double flux = flow / area;
    return subsonicRoot(stream, 0.5 * flux * flux, totalPa);
  }

  /**
   * Static pressure upstream of a sudden size change.
   *
   * <p>
   * An enlargement follows the momentum balance of compressible flow (the Borda-Carnot loss). A contraction is the
   * frictionless acceleration to the vena contracta followed by the enlargement from the vena contracta to the
   * downstream pipe; the vena contracta cannot be faster than the speed of sound.
   * </p>
   *
   * @param stream gas stream
   * @param flow mass flow, kg/s
   * @param upstreamArea flow area upstream, m2
   * @param downstreamArea flow area downstream, m2
   * @param downstreamPa static pressure downstream, Pa
   * @param choked one-element array set to true if the vena contracta of a contraction is sonic, or null
   * @return static pressure upstream, Pa
   */
  public static double sizeChange(FlareGasStream stream, double flow, double upstreamArea, double downstreamArea,
      double downstreamPa, boolean[] choked) {
    if (Math.abs(upstreamArea - downstreamArea) < 1.0e-9 * downstreamArea) {
      return downstreamPa;
    }
    double rhoDown = stream.density(downstreamPa);
    if (upstreamArea < downstreamArea) {
      double sigma = upstreamArea / downstreamArea;
      double flux = flow / upstreamArea;
      return subsonicRoot(stream, flux * flux * sigma, downstreamPa + flux * flux * sigma * sigma / rhoDown);
    }
    double sigma = downstreamArea / upstreamArea;
    double cc = FlareFittingLosses.contractionCoefficient(sigma);
    double flux = flow / (cc * downstreamArea);
    double throat = subsonicRoot(stream, flux * flux * cc, downstreamPa + flux * flux * cc * cc / rhoDown);
    double sonic = stream.chokePressure(flux);
    if (throat < sonic) {
      throat = sonic;
      if (choked != null) {
        choked[0] = true;
      }
    }
    double throatVelocity = flux / stream.density(throat);
    double throatRatio = throat / stream.density(throat);
    double p = throat;
    for (int i = 0; i < 100; i++) {
      double rho = stream.density(p);
      double velocity = flow / upstreamArea / rho;
      double ratio = 0.5 * (throatRatio + p / rho);
      double next = throat * Math.exp((throatVelocity * throatVelocity - velocity * velocity) / (2.0 * ratio));
      if (Math.abs(next - p) < 1.0e-11 * p) {
        return next;
      }
      p = next;
    }
    return p;
  }

  /**
   * Static pressure upstream of a loss-free nozzle, such as a flare tip that is narrower than its stack.
   *
   * <p>
   * The gas accelerates at constant entropy from the pipe to the nozzle exit, so the pressure ratio follows from the
   * kinetic energy it gains: p / p<sub>e</sub> = [1 + (k - 1) / 2 (M<sub>e</sub><sup>2</sup> - v<sup>2</sup> /
   * c<sub>e</sub><sup>2</sup>)]<sup>k / (k - 1)</sup>, where e is the exit, v the velocity in the pipe and k =
   * &rho;c<sup>2</sup> / p the isentropic exponent of the real gas at the exit. The velocity v depends on p, so the
   * equation is solved for the highest (subsonic) root. The search starts at the pressure of gas at rest, which is
   * above that root, and takes Newton steps that are replaced by a bisection whenever they leave the bracket; this
   * makes it safe also when the pipe is nearly as narrow as a sonic exit, where the two roots almost meet.
   * </p>
   *
   * <p>
   * A nozzle that does not narrow the flow gives the exit pressure: no pressure recovery is credited.
   * </p>
   *
   * @param stream gas stream
   * @param pipeFlux mass flux in the pipe upstream, kg/(m2 s)
   * @param exitFlux mass flux in the nozzle exit, kg/(m2 s)
   * @param exitPa static pressure in the nozzle exit, not below the sonic pressure at the exit flux, Pa
   * @return static pressure in the pipe upstream of the nozzle, Pa
   */
  public static double nozzleInletPressure(FlareGasStream stream, double pipeFlux, double exitFlux, double exitPa) {
    if (pipeFlux >= exitFlux * (1.0 - 1.0e-9)) {
      return exitPa;
    }
    double exitDensity = stream.density(exitPa);
    double soundSpeedSquared = stream.soundSpeed(exitPa) * stream.soundSpeed(exitPa);
    double exponent = exitDensity * soundSpeedSquared / exitPa;
    double exitMachSquared = exitFlux * exitFlux / (exitDensity * exitDensity * soundSpeedSquared);
    double low = exitPa;
    double high = isentropicPressure(exitPa, exponent, exitMachSquared);
    double p = high;
    for (int i = 0; i < 100; i++) {
      double rho = stream.density(p);
      double pipeTerm = pipeFlux * pipeFlux / (rho * rho * soundSpeedSquared);
      double balance = isentropicPressure(exitPa, exponent, exitMachSquared - pipeTerm);
      if (balance > p) {
        low = p;
      } else {
        high = p;
      }
      double base = 1.0 + 0.5 * (exponent - 1.0) * (exitMachSquared - pipeTerm);
      double slope = 1.0 - balance * exponent * pipeTerm * stream.densityPressureDerivative(p) / (rho * base);
      double next = p - (p - balance) / slope;
      if (!(next >= low && next <= high)) {
        next = 0.5 * (low + high);
      }
      if (Math.abs(next - p) < 1.0e-11 * p) {
        return next;
      }
      p = next;
    }
    return p;
  }

  /**
   * Pressure of a gas that is slowed down at constant entropy.
   *
   * @param startPa pressure before the change, Pa
   * @param exponent isentropic exponent k
   * @param machSquaredDrop decrease of the squared velocity, divided by the squared speed of sound at the start
   * @return pressure after the change, Pa
   */
  private static double isentropicPressure(double startPa, double exponent, double machSquaredDrop) {
    double excess = exponent - 1.0;
    if (Math.abs(excess) < 1.0e-6) {
      return startPa * Math.exp(0.5 * exponent * machSquaredDrop);
    }
    return startPa * Math.exp(exponent / excess * Math.log1p(0.5 * excess * machSquaredDrop));
  }

  /**
   * Darcy friction factor of a pipe flow at a pressure.
   *
   * @param stream gas stream
   * @param flux mass flux, kg/(m2 s)
   * @param diameter inside diameter, m
   * @param relativeRoughness roughness divided by diameter
   * @param p static pressure, Pa
   * @return friction factor
   */
  public static double frictionFactor(FlareGasStream stream, double flux, double diameter, double relativeRoughness,
      double p) {
    return FlareFittingLosses.frictionFactor(flux * diameter / stream.viscosity(p), relativeRoughness);
  }

  /**
   * Static pressure at the inlet of a pipe from the pressure at its outlet.
   *
   * <p>
   * The momentum balance dP = -[(f L/D + K) G<sup>2</sup>/(2&rho;) + &rho; g &Delta;z] / (1 - G<sup>2</sup>
   * (d&rho;/dP)/&rho;<sup>2</sup>) is integrated from the outlet to the inlet with a second-order method. K is the
   * fitting loss A + B f<sub>T</sub> of the pipe.
   * </p>
   *
   * @param stream gas stream
   * @param flow mass flow, kg/s
   * @param pipe pipe geometry
   * @param outletPa static pressure at the outlet, Pa
   * @param elements number of integration steps, at least 1
   * @return static pressure at the inlet, Pa
   * @throws IllegalArgumentException if the number of steps is below 1
   */
  public static double pipeInletPressure(FlareGasStream stream, double flow, FlareNetworkPipe pipe, double outletPa,
      int elements) {
    if (elements < 1) {
      throw new IllegalArgumentException("elements must be at least 1");
    }
    double diameter = pipe.getInsideDiameter();
    double flux = flow / pipe.getFlowArea();
    double relative = pipe.getRoughness() / diameter;
    double turbulent = relative > 0.0 ? FlareFittingLosses.fullyTurbulentFrictionFactor(relative)
        : frictionFactor(stream, flux, diameter, relative, outletPa);
    double fitting = pipe.getFittingA() + pipe.getFittingB() * turbulent;
    double length = pipe.getLength();
    double rise = pipe.getFlowElevationChange();
    if (length <= 0.0 && fitting <= 0.0 && rise == 0.0) {
      return outletPa;
    }
    double h = 1.0 / elements;
    double p = outletPa;
    for (int i = 0; i < elements; i++) {
      double k1 = pipeGradient(stream, flux, diameter, relative, length, fitting, rise, p);
      double k2 = pipeGradient(stream, flux, diameter, relative, length, fitting, rise, p + 0.5 * h * k1);
      p += h * k2;
    }
    return p;
  }

  /**
   * Pressure rise over a whole pipe at the local gradient, going upstream.
   *
   * @param stream gas stream
   * @param flux mass flux, kg/(m2 s)
   * @param diameter inside diameter, m
   * @param relative relative roughness
   * @param length pipe length, m
   * @param fitting fitting loss coefficient of the pipe
   * @param rise elevation change in the flow direction, m
   * @param p static pressure, Pa
   * @return pressure gradient, Pa per pipe
   */
  private static double pipeGradient(FlareGasStream stream, double flux, double diameter, double relative,
      double length, double fitting, double rise, double p) {
    double rho = stream.density(p);
    double f = frictionFactor(stream, flux, diameter, relative, p);
    double loss = (f * length / diameter + fitting) * flux * flux / (2.0 * rho) + rho * GRAVITY * rise;
    double denominator = 1.0 - flux * flux * stream.densityPressureDerivative(p) / (rho * rho);
    return loss / Math.max(denominator, MIN_DENOMINATOR);
  }
}
