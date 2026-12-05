package neqsim.process.sandmanagement;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import neqsim.thermo.phase.PhaseType;

/**
 * Screening calculations of sand transport and deposition in horizontal pipe flow.
 *
 * <p>
 * Combines three independent, published criteria so that a deposition risk is not judged from a single correlation:
 * </p>
 * <ul>
 * <li>Terminal settling velocity of a single particle from a force balance with the Schiller-Naumann drag law.</li>
 * <li>Critical (minimum transport) velocity of Oroskar and Turian (1980) for solids-liquid slurry flow in horizontal
 * pipes.</li>
 * <li>Incipient bed motion from the Shields parameter (Soulsby and Whitehouse, 1997) combined with a smooth/rough-pipe
 * friction factor, and the Rouse number {@code Ro = vs / (kappa u*)} for the suspension regime.</li>
 * </ul>
 *
 * <p>
 * Transport thresholds assume a horizontal single-phase liquid. Select the carrier explicitly when starting with phase
 * properties. A gas carrier supports isolated-particle settling and pipe friction only. The 1 m/s flag is guidance from
 * ISO 13703:2000 for liquid lines. The regime is a heuristic that requires turbulent flow and a low Rouse number for
 * full suspension. Multiphase hydraulics, deposited inventory and pickup history are outside scope.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class SandTransportCalculator implements Serializable {
  private static final long serialVersionUID = 1000L;
  private static final double GRAVITY = 9.80665;
  private static final double KAPPA = 0.41;

  private boolean gasCarrier;
  private static final Gson JSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
  private double pipeDiameter = 0.1;
  private double carrierDensity = 1000.0;
  private double carrierViscosity = 1.0e-3;
  private double particleDiameter = 250.0e-6;
  private double particleDensity = 2650.0;
  private double volumeFraction = 1.0e-3;
  private double roughness = 4.5e-5;

  /**
   * Sets the internal pipe diameter.
   *
   * @param diameterM inner diameter in m
   */
  public void setPipeDiameter(double diameterM) {
    SandInputs.positive(diameterM, "Pipe diameter");
    this.pipeDiameter = diameterM;
  }

  /**
   * Sets single-phase liquid properties. For gas, use the overload with an explicit phase type.
   *
   * @param density carrier density in kg/m3
   * @param viscosity carrier dynamic viscosity in kg/(m s)
   */
  public void setCarrierProperties(double density, double viscosity) {
    setCarrierProperties(PhaseType.LIQUID, density, viscosity);
  }

  /**
   * Declares the carrier phase. Gas supports only settling and friction calculations.
   *
   * @param phase liquid, oil, aqueous or gas
   * @param density carrier density in kg/m3
   * @param viscosity carrier dynamic viscosity in Pa s
   */
  public void setCarrierProperties(PhaseType phase, double density, double viscosity) {
    if (phase != PhaseType.LIQUID && phase != PhaseType.OIL && phase != PhaseType.AQUEOUS && phase != PhaseType.GAS) {
      throw new IllegalArgumentException("Expected a liquid or gas phase");
    }
    SandInputs.positive(density, "Carrier density");
    SandInputs.positive(viscosity, "Carrier viscosity");
    gasCarrier = phase == PhaseType.GAS;
    this.carrierDensity = density;
    this.carrierViscosity = viscosity;
  }

  /**
   * Sets the particle properties.
   *
   * @param diameterM average particle diameter in m
   * @param density particle density in kg/m3
   */
  public void setParticleProperties(double diameterM, double density) {
    SandInputs.positive(diameterM, "Particle diameter");
    SandInputs.positive(density, "Particle density");
    this.particleDiameter = diameterM;
    this.particleDensity = density;
  }

  /**
   * Sets the solids volume fraction in the carrier.
   *
   * @param fraction solids volume fraction (0 inclusive to 1 exclusive), for example 100 ppmV = 1.0E-4
   */
  public void setSolidsVolumeFraction(double fraction) {
    SandInputs.nonnegative(fraction, "Solids fraction");
    if (fraction >= 1.0) {
      throw new IllegalArgumentException("Solids fraction must be less than one");
    }
    this.volumeFraction = fraction;
  }

  /**
   * Sets the absolute pipe wall roughness.
   *
   * @param roughnessM roughness in m (default 4.5E-5 m for commercial steel)
   */
  public void setWallRoughness(double roughnessM) {
    SandInputs.nonnegative(roughnessM, "Roughness");
    this.roughness = roughnessM;
  }

  /**
   * Calculates the terminal settling velocity of a single particle.
   *
   * <p>
   * Solves the balance between buoyant weight and drag with the Schiller-Naumann drag coefficient
   * {@code Cd = 24/Re (1 + 0.15 Re^0.687)} (Re &lt; 1000) and the Newton limit {@code Cd = 0.44} above.
   * </p>
   *
   * @return terminal settling velocity in m/s
   */
  public double terminalSettlingVelocity() {
    requireSettlingParticle();
    double rePerVelocity = SandInputs.positive(carrierDensity * particleDiameter / carrierViscosity, "Re per velocity");
    double contrast = (particleDensity - carrierDensity) / carrierDensity;
    double newton = SandInputs.positive(Math.sqrt(4.0 * GRAVITY * particleDiameter * contrast / (3.0 * 0.44)),
        "Newton velocity");
    if (newton * rePerVelocity >= 1000.0) {
      return newton;
    }
    // Cancel the 1/Re drag singularity. On the low-Re branch the root is bounded by Stokes velocity.
    // In the small jump at the drag-law switch the bracket converges to the switching velocity.
    double stokes = SandInputs.positive(GRAVITY * contrast * particleDiameter * rePerVelocity / 18.0,
        "Stokes velocity");
    double lo = 0.0;
    double hi = Math.min(stokes, 1000.0 / rePerVelocity);
    for (int i = 0; i < 60 && hi - lo > 1e-12 * hi; i++) {
      double mid = lo + (hi - lo) * 0.5;
      if (mid * (1.0 + 0.15 * Math.pow(mid * rePerVelocity, 0.687)) < stokes) {
        lo = mid;
      } else {
        hi = mid;
      }
    }
    return hi;
  }

  /** Checks that a particle settles in the carrier. */
  private void requireSettlingParticle() {
    if (particleDensity <= carrierDensity) {
      throw new IllegalArgumentException("Settling requires particle density above carrier density");
    }
  }

  /** Checks the applicability of the liquid transport correlations. */
  private void requireLiquidTransport() {
    if (gasCarrier) {
      throw new IllegalStateException("Transport thresholds require a single-phase liquid carrier");
    }
    requireSettlingParticle();
    if (particleDiameter >= pipeDiameter) {
      throw new IllegalArgumentException("Particle diameter must be less than pipe diameter");
    }
  }

  /**
   * Estimates the Oroskar-Turian deposition threshold for horizontal liquid slurry flow using a turbulent eddy fraction
   * of one. Dilute or fine-grain results can be extrapolations.
   *
   * @return critical velocity in m/s
   */
  public double criticalVelocityOroskarTurian() {
    requireLiquidTransport();
    double s = particleDensity / carrierDensity;
    double u = Math.sqrt(GRAVITY * particleDiameter * (s - 1.0));
    double nre = pipeDiameter * carrierDensity * u / carrierViscosity;
    double ratio = 1.85 * Math.pow(volumeFraction, 0.1536) * Math.pow(1.0 - volumeFraction, 0.3564)
        * Math.pow(particleDiameter / pipeDiameter, -0.378) * Math.pow(nre, 0.09);
    return volumeFraction == 0.0 ? 0.0 : SandInputs.positive(u * ratio, "Critical velocity");
  }

  /**
   * Calculates the dimensionless critical Shields parameter of Soulsby and Whitehouse (1997).
   *
   * @return critical Shields parameter
   */
  public double criticalShieldsParameter() {
    double nu = carrierViscosity / carrierDensity;
    requireLiquidTransport();
    double s = particleDensity / carrierDensity;
    double dStar = particleDiameter * Math.cbrt(GRAVITY * (s - 1.0) / (nu * nu));
    return 0.30 / (1.0 + 1.2 * dStar) + 0.055 * (1.0 - Math.exp(-0.020 * dStar));
  }

  /**
   * Calculates the Darcy friction factor with laminar and Haaland branches and a linear blend at Re 2300 to 4000.
   *
   * @param velocity bulk velocity in m/s
   * @return Darcy friction factor
   */
  public double frictionFactor(double velocity) {
    SandInputs.positive(velocity, "Velocity");
    if (roughness >= pipeDiameter) {
      throw new IllegalArgumentException("Roughness must be less than pipe diameter");
    }
    double re = SandInputs.positive(carrierDensity * velocity * pipeDiameter / carrierViscosity, "Re");
    if (re <= 2300.0) {
      return SandInputs.positive(64.0 / re, "Friction factor");
    }
    double term = Math.pow(roughness / pipeDiameter / 3.7, 1.11) + 6.9 / re;
    double inv = -1.8 * Math.log10(term);
    double weight = Math.min(1.0, (re - 2300.0) / 1700.0);
    return weight / (inv * inv) + (1.0 - weight) * 64.0 / re;
  }

  /**
   * Calculates the bulk velocity at which the wall shear stress equals the critical bed shear stress (incipient motion
   * of a deposited bed).
   *
   * @return velocity for incipient bed motion in m/s
   */
  public double bedMobilisationVelocity() {
    double tauCritical = criticalShieldsParameter() * (particleDensity - carrierDensity) * GRAVITY * particleDiameter;
    SandInputs.positive(tauCritical, "Critical shear stress");
    double lo = 0.0;
    double hi = 1.0;
    while (wallShear(hi) < tauCritical) {
      hi *= 2.0;
    }
    while (hi - lo > 1e-12 * hi) {
      double mid = lo + (hi - lo) * 0.5;
      if (mid == lo || mid == hi) {
        break;
      }
      if (wallShear(mid) < tauCritical) {
        lo = mid;
      } else {
        hi = mid;
      }
    }
    return hi;
  }

  /**
   * Evaluates the wall shear stress.
   *
   * @param v positive velocity in m/s
   * @return stress in Pa
   */
  private double wallShear(double v) {
    return frictionFactor(v) * carrierDensity * v * v / 8.0;
  }

  /**
   * Calculates the Rouse number {@code vs / (kappa u*)} at a bulk velocity. Values below about 0.8 indicate full
   * suspension, 0.8 to 2.5 partial suspension and above 2.5 bed load only.
   *
   * @param velocity bulk velocity in m/s
   * @return Rouse number
   */
  public double rouseNumber(double velocity) {
    requireLiquidTransport();
    return rouseNumber(velocity, terminalSettlingVelocity());
  }

  /**
   * Uses a previously computed settling velocity.
   *
   * @param velocity positive flow speed in m/s
   * @param settling terminal velocity in m/s
   * @return dimensionless Rouse number
   */
  private double rouseNumber(double velocity, double settling) {
    double uStar = velocity * Math.sqrt(frictionFactor(velocity) / 8.0);
    return SandInputs.positive(settling / (KAPPA * uStar), "Rouse number");
  }

  /**
   * Assesses sand transport at an operating velocity.
   *
   * @param velocity single-phase liquid velocity in m/s
   * @return map with velocities, Rouse number (null at zero flow), regime and ISO 13703 flag
   */
  public Map<String, Object> assess(double velocity) {
    SandInputs.nonnegative(velocity, "Velocity");
    double vc = criticalVelocityOroskarTurian();
    double vBed = bedMobilisationVelocity();
    double settling = terminalSettlingVelocity();
    double re = carrierDensity * velocity * pipeDiameter / carrierViscosity;
    Double ro = velocity == 0.0 ? null : Double.valueOf(rouseNumber(velocity, settling));
    String regime;
    if (volumeFraction == 0.0) {
      regime = "no solids in feed - existing bed inventory unknown";
    } else if (velocity < vBed) {
      regime = "deposition - bed formation expected";
    } else if (re >= 4000.0 && velocity >= vc && ro != null && ro <= 0.8) {
      regime = "suspended - transported";
    } else {
      regime = "bed motion possible - local accumulation risk";
    }
    Map<String, Object> m = new LinkedHashMap<String, Object>();
    m.put("velocity_m_per_s", velocity);
    m.put("terminalSettlingVelocity_m_per_s", settling);
    m.put("criticalVelocityOroskarTurian_m_per_s", vc);
    m.put("bedMobilisationVelocity_m_per_s", vBed);
    m.put("criticalShieldsParameter", criticalShieldsParameter());
    m.put("rouseNumber", ro);
    m.put("regime", regime);
    m.put("belowIso13703LiquidMinimum_1_m_per_s", velocity < 1.0);
    m.put("basis", "screening: single-phase liquid, horizontal pipe, turbulent eddy fraction = 1");
    return m;
  }

  /**
   * Converts an assessment to JSON.
   *
   * @param velocity bulk velocity in m/s
   * @return JSON string
   */
  public String assessToJson(double velocity) {
    return JSON.toJson(assess(velocity));
  }
}
