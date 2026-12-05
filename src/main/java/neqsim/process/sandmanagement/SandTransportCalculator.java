package neqsim.process.sandmanagement;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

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
 * The carrier is a single phase (liquid, or gas) described by density and viscosity. For gas-liquid pipelines use the
 * in-situ liquid velocity and liquid properties; mechanistic multiphase sand transport models are outside the scope of
 * this screening class. The ISO 13703 guidance of a minimum liquid velocity of 1 m/s in processed liquid lines is
 * reported as a separate flag.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class SandTransportCalculator implements Serializable {
  private static final long serialVersionUID = 1000L;
  private static final double GRAVITY = 9.80665;
  private static final double KAPPA = 0.41;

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
    this.pipeDiameter = diameterM;
  }

  /**
   * Sets the carrier fluid properties.
   *
   * @param density carrier density in kg/m3
   * @param viscosity carrier dynamic viscosity in kg/(m s)
   */
  public void setCarrierProperties(double density, double viscosity) {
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
    this.particleDiameter = diameterM;
    this.particleDensity = density;
  }

  /**
   * Sets the solids volume fraction in the carrier.
   *
   * @param fraction solids volume fraction (0 to 1), for example 100 ppmV = 1.0E-4
   */
  public void setSolidsVolumeFraction(double fraction) {
    this.volumeFraction = fraction;
  }

  /**
   * Sets the absolute pipe wall roughness.
   *
   * @param roughnessM roughness in m (default 4.5E-5 m for commercial steel)
   */
  public void setWallRoughness(double roughnessM) {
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
    double lo = 0.0;
    double hi = 20.0;
    for (int i = 0; i < 200; i++) {
      double mid = 0.5 * (lo + hi);
      if (netForce(mid) > 0.0) {
        lo = mid;
      } else {
        hi = mid;
      }
    }
    return 0.5 * (lo + hi);
  }

  private double netForce(double v) {
    double re = carrierDensity * v * particleDiameter / carrierViscosity;
    double cd = re < 1.0e-6 ? 1.0e12 : (re < 1000.0 ? 24.0 / re * (1.0 + 0.15 * Math.pow(re, 0.687)) : 0.44);
    double drag = 0.5 * cd * carrierDensity * v * v * Math.PI / 4.0 * particleDiameter * particleDiameter;
    double weight = (particleDensity - carrierDensity) * GRAVITY * Math.PI / 6.0 * Math.pow(particleDiameter, 3.0);
    return weight - drag;
  }

  /**
   * Calculates the critical velocity of Oroskar and Turian (1980) above which the solids are fully suspended in
   * horizontal pipe flow.
   *
   * @return critical velocity in m/s
   */
  public double criticalVelocityOroskarTurian() {
    double s = particleDensity / carrierDensity;
    double u = Math.sqrt(GRAVITY * particleDiameter * (s - 1.0));
    double nre = pipeDiameter * carrierDensity * u / carrierViscosity;
    double ratio = 1.85 * Math.pow(volumeFraction, 0.1536) * Math.pow(1.0 - volumeFraction, 0.3564)
        * Math.pow(particleDiameter / pipeDiameter, -0.378) * Math.pow(nre, 0.09);
    return u * ratio;
  }

  /**
   * Calculates the dimensionless critical Shields parameter of Soulsby and Whitehouse (1997).
   *
   * @return critical Shields parameter
   */
  public double criticalShieldsParameter() {
    double nu = carrierViscosity / carrierDensity;
    double s = particleDensity / carrierDensity;
    double dStar = particleDiameter * Math.cbrt(GRAVITY * (s - 1.0) / (nu * nu));
    return 0.30 / (1.0 + 1.2 * dStar) + 0.055 * (1.0 - Math.exp(-0.020 * dStar));
  }

  /**
   * Calculates the Darcy friction factor from the Haaland equation.
   *
   * @param velocity bulk velocity in m/s
   * @return Darcy friction factor
   */
  public double frictionFactor(double velocity) {
    double re = Math.max(carrierDensity * velocity * pipeDiameter / carrierViscosity, 1.0);
    if (re < 2300.0) {
      return 64.0 / re;
    }
    double term = Math.pow(roughness / pipeDiameter / 3.7, 1.11) + 6.9 / re;
    double inv = -1.8 * Math.log10(term);
    return 1.0 / (inv * inv);
  }

  /**
   * Calculates the bulk velocity at which the wall shear stress equals the critical bed shear stress (incipient motion
   * of a deposited bed).
   *
   * @return velocity for incipient bed motion in m/s
   */
  public double bedMobilisationVelocity() {
    double tauCritical = criticalShieldsParameter() * (particleDensity - carrierDensity) * GRAVITY * particleDiameter;
    double v = 1.0;
    for (int i = 0; i < 50; i++) {
      double f = frictionFactor(v);
      v = Math.sqrt(8.0 / f) * Math.sqrt(tauCritical / carrierDensity);
    }
    return v;
  }

  /**
   * Calculates the Rouse number {@code vs / (kappa u*)} at a bulk velocity. Values below about 0.8 indicate full
   * suspension, 0.8 to 2.5 partial suspension and above 2.5 bed load only.
   *
   * @param velocity bulk velocity in m/s
   * @return Rouse number
   */
  public double rouseNumber(double velocity) {
    double uStar = velocity * Math.sqrt(frictionFactor(velocity) / 8.0);
    return terminalSettlingVelocity() / (KAPPA * uStar);
  }

  /**
   * Assesses sand transport at an operating velocity.
   *
   * @param velocity bulk (or in-situ liquid) velocity in m/s
   * @return map with velocities, Rouse number, regime and ISO 13703 flag
   */
  public Map<String, Object> assess(double velocity) {
    double vc = criticalVelocityOroskarTurian();
    double vBed = bedMobilisationVelocity();
    double ro = rouseNumber(velocity);
    String regime;
    if (velocity >= vc) {
      regime = "suspended - transported";
    } else if (velocity >= vBed) {
      regime = "partially suspended / bed load - transported with local accumulation risk";
    } else {
      regime = "deposition - bed formation expected";
    }
    Map<String, Object> m = new LinkedHashMap<String, Object>();
    m.put("velocity_m_per_s", velocity);
    m.put("terminalSettlingVelocity_m_per_s", terminalSettlingVelocity());
    m.put("criticalVelocityOroskarTurian_m_per_s", vc);
    m.put("bedMobilisationVelocity_m_per_s", vBed);
    m.put("criticalShieldsParameter", criticalShieldsParameter());
    m.put("rouseNumber", ro);
    m.put("regime", regime);
    m.put("belowIso13703LiquidMinimum_1_m_per_s", velocity < 1.0);
    m.put("basis", "screening: single-phase carrier, horizontal pipe");
    return m;
  }

  /**
   * Converts an assessment to JSON.
   *
   * @param velocity bulk velocity in m/s
   * @return JSON string
   */
  public String assessToJson(double velocity) {
    Gson gson = new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create();
    return gson.toJson(assess(velocity));
  }
}
