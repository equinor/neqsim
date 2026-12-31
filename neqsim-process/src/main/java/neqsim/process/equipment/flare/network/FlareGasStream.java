package neqsim.process.equipment.flare.network;

import java.io.Serializable;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Gas properties of one stream in a flare network along its isenthalp.
 *
 * <p>
 * Flow through relief valves, pipes and fittings is taken as isenthalpic: the specific enthalpy of the stream is that
 * of the source at its upstream conditions, and the temperature at any pressure is the temperature at which the gas has
 * that enthalpy. The stream is treated as a single gas phase with the equation of state of the NeqSim fluid. To keep
 * the network solution fast the properties are calculated once, at a set of pressures, and interpolated.
 * </p>
 *
 * <p>
 * {@link #liquidMoleFraction(double)} runs an equilibrium flash to tell whether liquid would form at a pressure; the
 * network reports it as a warning because the single-phase model does not account for it.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class FlareGasStream implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final double GAS_CONSTANT = 8.314462618;
  private static final int MAX_TEMPERATURE_ITERATIONS = 60;

  private final SystemInterface fluid;
  private final SystemInterface equilibriumFluid;
  private final double enthalpyJPerKg;
  private final double molarMassKgPerMol;
  private double[] pressurePa = new double[0];
  private double[] temperatureK = new double[0];
  private double[] zFactor = new double[0];
  private double[] soundSpeed = new double[0];
  private double[] viscosity = new double[0];

  /**
   * Creates a stream from a fluid composition and a specific enthalpy.
   *
   * @param fluid fluid with the stream composition and a mixing rule set; it is cloned
   * @param enthalpyJPerKg specific enthalpy of the gas, J/kg (NeqSim reference state)
   * @throws IllegalArgumentException if the fluid is null
   */
  public FlareGasStream(SystemInterface fluid, double enthalpyJPerKg) {
    if (fluid == null) {
      throw new IllegalArgumentException("fluid must not be null");
    }
    this.equilibriumFluid = fluid.clone();
    this.fluid = singleGasPhase(fluid);
    this.enthalpyJPerKg = enthalpyJPerKg;
    this.molarMassKgPerMol = this.fluid.getMolarMass();
  }

  /**
   * Creates a stream with the gas enthalpy of a fluid at given conditions, for example the relieving conditions
   * upstream of a pressure safety valve.
   *
   * @param fluid fluid with the stream composition and a mixing rule set; it is cloned
   * @param pressureBara pressure, bara
   * @param temperatureK temperature, K
   * @return stream with the specific gas enthalpy at these conditions
   * @throws IllegalArgumentException if the fluid is null or pressure or temperature is not positive
   */
  public static FlareGasStream atConditions(SystemInterface fluid, double pressureBara, double temperatureK) {
    if (fluid == null || pressureBara <= 0.0 || temperatureK <= 0.0) {
      throw new IllegalArgumentException("fluid must not be null and pressure and temperature must be positive");
    }
    SystemInterface work = singleGasPhase(fluid);
    work.setPressure(pressureBara);
    work.setTemperature(temperatureK);
    work.init(2);
    double mass = work.getPhase(0).getNumberOfMolesInPhase() * work.getPhase(0).getMolarMass();
    return new FlareGasStream(fluid, work.getPhase(0).getEnthalpy() / mass);
  }

  /**
   * Mixes streams at constant enthalpy.
   *
   * @param streams streams to mix
   * @param massFlows mass flow of each stream, any common unit
   * @return mixed stream; the stream itself if only one has flow
   * @throws IllegalArgumentException if the arrays differ in length or no stream has a positive flow
   */
  public static FlareGasStream mix(FlareGasStream[] streams, double[] massFlows) {
    if (streams == null || massFlows == null || streams.length != massFlows.length || streams.length == 0) {
      throw new IllegalArgumentException("streams and massFlows must have the same positive length");
    }
    SystemInterface mixed = null;
    FlareGasStream only = null;
    int flowing = 0;
    double mass = 0.0;
    double enthalpy = 0.0;
    for (int i = 0; i < streams.length; i++) {
      if (massFlows[i] <= 0.0) {
        continue;
      }
      flowing++;
      only = streams[i];
      mass += massFlows[i];
      enthalpy += massFlows[i] * streams[i].enthalpyJPerKg;
      SystemInterface part = streams[i].equilibriumFluid.clone();
      part.setTotalNumberOfMoles(massFlows[i] / streams[i].molarMassKgPerMol);
      if (mixed == null) {
        mixed = part;
      } else {
        mixed.addFluid(part);
      }
    }
    if (flowing == 0) {
      throw new IllegalArgumentException("at least one stream must have a positive mass flow");
    }
    if (flowing == 1) {
      return only;
    }
    return new FlareGasStream(mixed, enthalpy / mass);
  }

  /**
   * Returns a copy of a fluid restricted to a single gas phase.
   *
   * @param source fluid to copy
   * @return copy with one gas phase
   */
  private static SystemInterface singleGasPhase(SystemInterface source) {
    SystemInterface copy = source.clone();
    copy.setNumberOfPhases(1);
    copy.setMaxNumberOfPhases(1);
    copy.setForcePhaseTypes(true);
    copy.init(0);
    copy.setNumberOfPhases(1);
    copy.setBeta(0, 1.0);
    copy.setPhaseType(0, PhaseType.GAS);
    return copy;
  }

  /**
   * Calculates the property table. Must be called before the property methods.
   *
   * @param minPressureBara lowest pressure of the table, bara
   * @param maxPressureBara highest pressure of the table, bara
   * @param points number of pressures, spaced geometrically (at least 2)
   * @throws IllegalArgumentException if the pressure range or the number of points is invalid
   * @throws IllegalStateException if the temperature at the stream enthalpy cannot be found
   */
  public void tabulate(double minPressureBara, double maxPressureBara, int points) {
    if (minPressureBara <= 0.0 || maxPressureBara <= minPressureBara || points < 2) {
      throw new IllegalArgumentException("need 0 < minPressure < maxPressure and at least 2 points");
    }
    pressurePa = new double[points];
    temperatureK = new double[points];
    zFactor = new double[points];
    soundSpeed = new double[points];
    viscosity = new double[points];
    double ratio = Math.pow(maxPressureBara / minPressureBara, 1.0 / (points - 1));
    double p = maxPressureBara;
    double t = fluid.getTemperature();
    for (int i = points - 1; i >= 0; i--) {
      t = solveTemperature(p, t);
      fluid.setTemperature(t);
      fluid.init(2);
      fluid.initPhysicalProperties("viscosity");
      pressurePa[i] = p * 1.0e5;
      temperatureK[i] = t;
      zFactor[i] = fluid.getPhase(0).getZ();
      soundSpeed[i] = fluid.getPhase(0).getSoundSpeed();
      viscosity[i] = fluid.getPhase(0).getViscosity("kg/msec");
      p /= ratio;
    }
  }

  /**
   * Finds the temperature at which the gas has the stream enthalpy.
   *
   * @param pressureBara pressure, bara
   * @param startTemperatureK first guess, K
   * @return temperature, K
   * @throws IllegalStateException if the iteration does not converge
   */
  private double solveTemperature(double pressureBara, double startTemperatureK) {
    double t = startTemperatureK;
    fluid.setPressure(pressureBara);
    for (int i = 0; i < MAX_TEMPERATURE_ITERATIONS; i++) {
      fluid.setTemperature(t);
      fluid.init(2);
      double mass = fluid.getPhase(0).getNumberOfMolesInPhase() * fluid.getPhase(0).getMolarMass();
      double step = (enthalpyJPerKg - fluid.getPhase(0).getEnthalpy() / mass) / (fluid.getPhase(0).getCp() / mass);
      step = Math.max(-50.0, Math.min(50.0, step));
      t += step;
      if (Math.abs(step) < 1.0e-7) {
        return t;
      }
    }
    throw new IllegalStateException("no temperature found for the stream enthalpy at " + pressureBara + " bara");
  }

  /**
   * Mole fraction of liquid that an equilibrium flash finds at a pressure and the gas temperature on the isenthalp. The
   * network model treats the stream as gas only, so a value above zero marks a result to be reviewed.
   *
   * @param pressureBara pressure, bara
   * @return liquid mole fraction, 0 for all gas
   */
  public double liquidMoleFraction(double pressureBara) {
    double t = isTabulated() ? temperature(pressureBara * 1.0e5) : fluid.getTemperature();
    SystemInterface work = equilibriumFluid.clone();
    work.setMultiPhaseCheck(true);
    work.setPressure(pressureBara);
    work.setTemperature(t);
    new ThermodynamicOperations(work).TPflash();
    if (work.getNumberOfPhases() == 1) {
      return work.hasPhaseType("gas") ? 0.0 : 1.0;
    }
    return work.hasPhaseType("gas") ? 1.0 - work.getPhaseFraction("gas", "mole") : 1.0;
  }

  /**
   * Returns true when the property table has been calculated.
   *
   * @return true if {@link #tabulate(double, double, int)} has been called
   */
  public boolean isTabulated() {
    return pressurePa.length > 0;
  }

  /**
   * Returns the specific enthalpy of the stream.
   *
   * @return specific enthalpy, J/kg
   */
  public double getEnthalpyJPerKg() {
    return enthalpyJPerKg;
  }

  /**
   * Returns the molar mass of the stream.
   *
   * @return molar mass, kg/kmol
   */
  public double getMolarMass() {
    return molarMassKgPerMol * 1000.0;
  }

  /**
   * Returns a copy of the fluid carrying the stream composition.
   *
   * @return NeqSim fluid
   */
  public SystemInterface getFluid() {
    return equilibriumFluid.clone();
  }

  /**
   * Temperature on the isenthalp.
   *
   * @param pPa pressure, Pa
   * @return temperature, K
   */
  public double temperature(double pPa) {
    return interpolate(temperatureK, pPa);
  }

  /**
   * Density on the isenthalp.
   *
   * @param pPa pressure, Pa
   * @return density, kg/m3
   */
  public double density(double pPa) {
    return pPa * molarMassKgPerMol / (interpolate(zFactor, pPa) * GAS_CONSTANT * interpolate(temperatureK, pPa));
  }

  /**
   * Derivative of density with respect to pressure on the isenthalp.
   *
   * @param pPa pressure, Pa
   * @return derivative, kg/m3 per Pa
   */
  public double densityPressureDerivative(double pPa) {
    double h = 1.0e-3 * pPa;
    return (density(pPa + h) - density(pPa - h)) / (2.0 * h);
  }

  /**
   * Speed of sound of the gas.
   *
   * @param pPa pressure, Pa
   * @return speed of sound, m/s
   */
  public double soundSpeed(double pPa) {
    return interpolate(soundSpeed, pPa);
  }

  /**
   * Dynamic viscosity of the gas.
   *
   * @param pPa pressure, Pa
   * @return viscosity, Pa s
   */
  public double viscosity(double pPa) {
    return interpolate(viscosity, pPa);
  }

  /**
   * Pressure at which a mass flux reaches the speed of sound.
   *
   * @param massFlux mass flow divided by flow area, kg/(m2 s)
   * @return choke pressure, Pa
   */
  public double chokePressure(double massFlux) {
    double p = pressurePa.length > 0 ? pressurePa[0] : 1.0e5;
    for (int i = 0; i < 40; i++) {
      double next = p * massFlux / (density(p) * soundSpeed(p));
      if (Math.abs(next - p) < 1.0e-9 * p) {
        return next;
      }
      p = next;
    }
    return p;
  }

  /**
   * Linear interpolation of a tabulated property in pressure, with linear extrapolation below the table. Above the
   * table, which ends at the highest source pressure, the last value is held. A calculated pressure can only end up
   * there when the network cannot pass the flow; the held values keep it finite and rising with the flow, where an
   * extrapolated temperature or compressibility factor would pass through zero.
   *
   * @param values property at the table pressures
   * @param pPa pressure, Pa
   * @return interpolated value
   * @throws IllegalStateException if the table has not been calculated
   */
  private double interpolate(double[] values, double pPa) {
    int n = pressurePa.length;
    if (n == 0) {
      throw new IllegalStateException("call tabulate before reading properties");
    }
    if (pPa >= pressurePa[n - 1]) {
      return values[n - 1];
    }
    int lo = 0;
    int hi = n - 1;
    while (hi - lo > 1) {
      int mid = (lo + hi) >>> 1;
      if (pressurePa[mid] > pPa) {
        hi = mid;
      } else {
        lo = mid;
      }
    }
    double f = (pPa - pressurePa[lo]) / (pressurePa[hi] - pressurePa[lo]);
    return values[lo] + f * (values[hi] - values[lo]);
  }
}
