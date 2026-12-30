package neqsim.physicalproperties.system.gasphysicalproperties;

import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.PFCTConductivityMethodMod86;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.PFCTViscosityMethodHeavyOil;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;

/**
 * Low-density pure methanol vapour methods with the usual gas PFCT fallback. The EOS supplies molar volume. Neither
 * method calls a property getter that can restart initialization.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class MethanolGasTransport {
  private static final double AVOGADRO = 6.02214076e23;
  private static final double BOLTZMANN = 1.380649e-23;
  private static final double MOLAR_MASS = 0.03204216; // kg/mol
  private static final double SIGMA = 0.3408e-9; // m
  private static final double CRITICAL_DENSITY = 275.563; // kg/m3, Sykioti et al.

  /** Group the two default methods and their shared range policy. */
  private MethanolGasTransport() {
  }

  /**
   * Check composition on selection and again on evaluation since the property handler can be reused.
   *
   * @param gas current phase
   * @return whether the phase contains only methanol
   */
  static boolean isPureMethanol(PhaseInterface gas) {
    return gas.getNumberOfComponents() == 1 && "methanol".equalsIgnoreCase(gas.getComponent(0).getName());
  }

  /**
   * Convert NeqSim's internal volume (1e-5 m3/mol) to the density used by both correlations.
   *
   * @param gas current phase
   * @return density in kg/m3
   */
  private static double density(PhaseInterface gas) {
    return MOLAR_MASS * 1e5 / gas.getMolarVolume();
  }

  /**
   * Fade the vapour terms out by the critical density. A narrow crossover to PFCT can cause a spurious decrease in
   * conductivity as density or temperature rises. These are numerical handover bands, not fitted correlation
   * parameters.
   *
   * @param gas current phase
   * @param rho density in kg/m3
   * @return weight of the methanol method, with zero selecting the original PFCT method
   */
  private static double weight(PhaseInterface gas, double rho) {
    double temperature = gas.getTemperature();
    if (gas.getType() != PhaseType.GAS || !isPureMethanol(gas) || !(rho > 0.0 && rho < CRITICAL_DENSITY)
        || !(temperature > 240.0 && temperature < 1200.0)) {
      return 0.0;
    }
    return smoothStep((1.0 - rho / CRITICAL_DENSITY) / 0.95) * smoothStep((temperature - 240.0) / 60.0)
        * smoothStep((1200.0 - temperature) / 600.0);
  }

  /**
   * Join the models with zero slope of the weight at both ends.
   *
   * @param x nonnegative fractional distance into the transition
   * @return cubic interpolation weight
   */
  private static double smoothStep(double x) {
    return x >= 1.0 ? 1.0 : x * x * (3.0 - 2.0 * x);
  }

  /**
   * Xiang, Laesecke and Huber (2006), doi:10.1063/1.2360605, Eqs. (3)-(4), (8)-(9) and Table 3.
   *
   * @param temperature temperature in K
   * @param t reduced temperature relative to the Stockmayer energy scale
   * @return zero-density viscosity in Pa s
   */
  private static double diluteViscosity(double temperature, double t) {
    double delta = 0.4575;
    double lennardJones = 1.16145 * Math.pow(t, -0.14874) + 0.52487 * Math.exp(-0.77320 * t)
        + 2.16178 * Math.exp(-2.43787 * t);
    double polar = 0.10225 * Math.pow(t, -0.97346) + 0.10657 * Math.exp(-0.34528 * t)
        - 0.44557 * Math.exp(-2.58055 * t);
    double omega = lennardJones * (1.0 + delta * delta * polar / (1.0 + 0.00095976 * Math.pow(delta, 6)));
    return 5.0 / 16.0 * Math.sqrt(MOLAR_MASS / AVOGADRO * BOLTZMANN * temperature / Math.PI) / (SIGMA * SIGMA * omega);
  }

  /**
   * Xiang et al., Eqs. (12)-(14), viscosity virial expansion through second order in density.
   *
   * @param temperature temperature in K
   * @param rho density in kg/m3
   * @return vapour viscosity in Pa s
   */
  private static double viscosity(double temperature, double rho) {
    double t = temperature / 577.87;
    double x = Math.pow(t, -0.25);
    double b = -19.572881
        + x * (219.73999 + x * (-1015.3226 + x * (2471.0125 + x * (-3375.1717 + x * (2491.6597 - x * 787.26086)))))
        + 14.085455 * Math.pow(t, -2.5) - 0.34664158 * Math.pow(t, -5.5);
    double c = 0.00186222085 * t * t * t * Math.exp(9.990338 / Math.sqrt(t));
    double reducedDensity = AVOGADRO * SIGMA * SIGMA * SIGMA * rho / MOLAR_MASS;
    return diluteViscosity(temperature, t) * (1.0 + reducedDensity * (b + reducedDensity * c));
  }

  /**
   * Sykioti et al. (2013), doi:10.1063/1.4829449, Eqs. (8)-(9) and Table 3. Both terms below use mW/(m K). The critical
   * enhancement is outside the dilute gas scope.
   *
   * @param temperature temperature in K
   * @param rho density in kg/m3
   * @return background conductivity in W/(m K)
   */
  private static double conductivity(double temperature, double rho) {
    double t = temperature / 512.6;
    double r = rho / CRITICAL_DENSITY;
    double numerator = -3.57796 + t * (62.9638 + t * (-37.3047 + t * (-52.1182 + t * (231.607 + t * 44.1575))));
    double denominator = 3.33313 + t * (-6.08398 + t * (8.18739 + t * (-0.261074 + t)));
    // The dilute term was fitted up to 2000 K. Limit the residual to the 660 K correlation boundary
    // during the high-temperature handover to PFCT.
    double tr = Math.min(temperature, 660.0) / 512.6;
    double residual = r * (55.6918 + 10.4771 * tr + r * (112.174 - 74.5272 * tr
        + r * (-84.3893 + 63.7569 * tr + r * (19.7525 - 24.6826 * tr + r * (-1.52530 + 4.34656 * tr)))));
    return (numerator / denominator + residual) * 1e-3;
  }

  /** Default vapour viscosity with support for explicit CSP tuning. */
  static final class Viscosity extends PFCTViscosityMethodHeavyOil {
    private static final long serialVersionUID = 1000L;

    /**
     * Bind the model to the gas properties.
     *
     * @param properties gas properties
     */
    Viscosity(PhysicalProperties properties) {
      super(properties);
    }

    /** {@inheritDoc} */
    @Override
    public double calcViscosity() {
      PhaseInterface gas = phase.getPhase();
      double rho = density(gas);
      double fraction = weight(gas, rho);
      if (fraction == 0.0) {
        return super.calcViscosity();
      }
      for (double factor : getCspViscosityCorrectionFactors()) {
        if (factor != 1.0) {
          return super.calcViscosity();
        }
      }
      double result = viscosity(gas.getTemperature(), rho);
      if (fraction < 1.0) {
        result = fraction * result + (1.0 - fraction) * super.calcViscosity();
      }
      pureComponentViscosity = new double[] {result * 1e3}; // legacy cache in mPa s
      return result;
    }
  }

  /** Default vapour conductivity. */
  static final class Conductivity extends PFCTConductivityMethodMod86 {
    private static final long serialVersionUID = 1000L;

    /**
     * Bind the model to the gas properties.
     *
     * @param properties gas properties
     */
    Conductivity(PhysicalProperties properties) {
      super(properties);
    }

    /** {@inheritDoc} */
    @Override
    public double calcConductivity() {
      PhaseInterface gas = phase.getPhase();
      double rho = density(gas);
      double fraction = weight(gas, rho);
      if (fraction == 0.0) {
        return super.calcConductivity();
      }
      double result = conductivity(gas.getTemperature(), rho);
      return fraction == 1.0 ? result : fraction * result + (1.0 - fraction) * super.calcConductivity();
    }
  }
}
