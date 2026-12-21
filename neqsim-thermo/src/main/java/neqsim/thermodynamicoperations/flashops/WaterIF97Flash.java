package neqsim.thermodynamicoperations.flashops;

import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PhaseWaterIAPWS;
import neqsim.thermo.system.SystemSeawater;
import neqsim.thermo.system.SystemWaterIF97;
import neqsim.thermo.util.steam.Iapws_if97;

/**
 * Pure-water PH and PS inversion of the compact IF97 forward functions. The IAPWS revised industrial formulation (2007,
 * Regions 1, 2 and 4, equations 7, 15 and 31) supplies the property branches and saturation temperature. At saturation
 * the extensive property balance gives the vapor fraction directly, since the two phases have equal molar masses.
 *
 * @author Even Solbraa
 * @version 1.0
 * @see <a href="https://iapws.org/technical-guidance/release/IF97-Rev">IAPWS IF97 release</a>
 */
public final class WaterIF97Flash extends Flash {
  private static final long serialVersionUID = 1L;
  private final double specification;
  private final boolean entropy;

  /**
   * Store the extensive target before converting it to the IF97 mass basis.
   *
   * @param specification enthalpy in J or entropy in J/K
   * @param entropy true for PS
   */
  private WaterIF97Flash(double specification, boolean entropy) {
    this.specification = specification;
    this.entropy = entropy;
  }

  /**
   * Bind the operation to a pure-water system.
   *
   * @param water caller's water inventory
   * @param specification total enthalpy in J or total entropy in J/K
   * @param entropy true for PS, false for PH
   * @return operation updating the caller on convergence
   */
  public static WaterIF97Flash create(SystemWaterIF97 water, double specification, boolean entropy) {
    if (water instanceof SystemSeawater || water.getNumberOfComponents() != 1
        || ((PhaseWaterIAPWS) water.getPhase(0)).getSalinity() != 0.0) {
      throw new IllegalArgumentException("IF97 PH/PS requires pure water");
    }
    WaterIF97Flash flash = new WaterIF97Flash(specification, entropy);
    flash.system = water;
    return flash;
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    double mass = system.getTotalNumberOfMoles() * system.getMolarMass();
    double target = specification / (1000.0 * mass);
    double p = system.getPressure() / 10.0;
    if (!(mass > 0) || !Double.isFinite(mass) || !Double.isFinite(target) || !Double.isFinite(p)
        || p < Iapws_if97.psat_t(273.15) || p > Iapws_if97.psat_t(623.15)) {
      throw new IllegalArgumentException(
          "IF97 PH/PS requires positive mass, a finite target and saturation in 273.15-623.15 K");
    }
    double ts = Math.max(273.15, Math.min(623.15, Iapws_if97.tsat_p(p)));
    double lower = property(p, ts, true);
    double upper = property(p, ts, false);
    double tolerance = 1e-10 * Math.max(1.0, Math.abs(target));
    if (target < lower - tolerance) {
      publish(invert(p, target, 273.15, ts, true, tolerance), 0, false);
    } else if (target > upper + tolerance) {
      publish(invert(p, target, ts, 1073.15, false, tolerance), 1, false);
    } else {
      double quality = target <= lower + tolerance ? 0
          : target >= upper - tolerance ? 1 : (target - lower) / (upper - lower);
      publish(ts, quality, true);
    }
  }

  /**
   * Evaluate an explicit endpoint or single-phase property.
   *
   * @param p pressure in MPa
   * @param temperature temperature in K
   * @param liquid true for Region 1
   * @return enthalpy in kJ/kg or entropy in kJ/(kg K)
   */
  private double property(double p, double temperature, boolean liquid) {
    return entropy ? Iapws_if97.s_pt(p, temperature, liquid) : Iapws_if97.h_pt(p, temperature, liquid);
  }

  /**
   * Safeguard the Newton step using the monotone forward branch and dh/dT=Cp or ds/dT=Cp/T at fixed pressure.
   *
   * @param p pressure in MPa
   * @param target specific IF97 target
   * @param low lower temperature in K
   * @param high upper temperature in K
   * @param liquid true for Region 1
   * @param tolerance absolute property tolerance on the IF97 basis
   * @return converged temperature in K
   */
  private double invert(double p, double target, double low, double high, boolean liquid, double tolerance) {
    if (target < property(p, low, liquid) - tolerance || target > property(p, high, liquid) + tolerance) {
      throw new IllegalArgumentException("Target outside implemented IF97 Regions 1 and 2");
    }
    double t = 0.5 * (low + high);
    for (int i = 0; i < 64; i++) {
      double error = property(p, t, liquid) - target;
      if (Math.abs(error) <= tolerance) {
        return t;
      }
      if (error > 0) {
        high = t;
      } else {
        low = t;
      }
      double next = t - error * (entropy ? t : 1.0) / Iapws_if97.cp_pt(p, t, liquid);
      t = next > low && next < high ? next : 0.5 * (low + high);
    }
    throw new IllegalStateException("IF97 property inversion did not converge");
  }

  /**
   * Initialize both endpoints at the same temperature, preserving the vapor branch across repeated init calls.
   *
   * @param temperature final temperature in K
   * @param quality steam mass and mole fraction
   * @param saturated true for a Region 4 state
   */
  private void publish(double temperature, double quality, boolean saturated) {
    boolean wet = quality > 0 && quality < 1;
    if (wet && system.getMaxNumberOfPhases() < 2) {
      throw new IllegalArgumentException("Wet steam requires two phases");
    }
    system.setTemperature(temperature);
    system.init(0);
    system.setNumberOfPhases(wet ? 2 : 1);
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      boolean gas = i == 0 && quality > 0;
      system.setPhaseType(i, gas ? PhaseType.GAS : PhaseType.AQUEOUS);
      system.setBeta(i, wet ? (gas ? quality : 1 - quality) : 1.0);
      ((PhaseWaterIAPWS) system.getPhase(i)).setSaturatedVapor(gas && saturated);
    }
    system.init(2);
    double actual = entropy ? system.getEntropy() : system.getEnthalpy();
    if (!Double.isFinite(actual) || Math.abs(actual - specification) > 1e-8 * Math.max(1, Math.abs(specification))) {
      throw new IllegalStateException("IF97 state does not satisfy the specified total");
    }
  }
}
