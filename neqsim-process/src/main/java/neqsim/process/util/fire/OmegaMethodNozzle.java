package neqsim.process.util.fire;

import java.io.Serializable;

/**
 * Homogeneous equilibrium flow of a boiling gas and liquid mixture through an ideal nozzle, calculated with the omega
 * method of Leung (1986), which API 520 Part I describes for two-phase relief.
 *
 * <p>
 * The method replaces the real expansion of the mixture by the straight line {@code v / v0 = omega * (P0 / P - 1) + 1},
 * where {@code v} is the specific volume of the mixture and index 0 is the nozzle inlet. One number, omega, then tells
 * how fast the mixture expands when the pressure falls. It is the sum of two effects:
 * </p>
 * <ul>
 * <li>expansion of the gas that is present at the inlet, and</li>
 * <li>new gas from liquid that boils when the pressure falls.</li>
 * </ul>
 *
 * <p>
 * Omega is about 1 for gas alone and typically 2 to 20 for a boiling mixture. The momentum balance with this line gives
 * the mass flux at any throat pressure. The flux has one maximum, and the throat pressure there is the critical
 * pressure. A lower outlet pressure does not increase the flow.
 * </p>
 *
 * <p>
 * The inlet must be a mixture at boiling conditions, or liquid exactly at its boiling point. Liquid below its boiling
 * point needs another form of the method. The line is fitted at the inlet, so the result is less accurate close to the
 * critical point of the fluid, and for mixtures with a wide boiling range.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class OmegaMethodNozzle implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Width of the final bracket around the critical pressure ratio. */
  private static final double PRESSURE_RATIO_TOLERANCE = 1.0e-12;

  private final double omega;
  private final double criticalPressureRatio;
  private final double throatPressureRatio;
  private final double massFlux;

  /**
   * Stores a calculated nozzle state.
   *
   * @param omega expansion parameter of the mixture
   * @param criticalPressureRatio throat pressure at maximum flow divided by inlet pressure
   * @param throatPressureRatio actual throat pressure divided by inlet pressure
   * @param massFlux mass flow per throat area without discharge coefficient [kg/(m2*s)]
   */
  private OmegaMethodNozzle(double omega, double criticalPressureRatio, double throatPressureRatio, double massFlux) {
    this.omega = omega;
    this.criticalPressureRatio = criticalPressureRatio;
    this.throatPressureRatio = throatPressureRatio;
    this.massFlux = massFlux;
  }

  /**
   * Calculates the flow for a mixture that is at boiling conditions at the nozzle inlet.
   *
   * @param inletPressure inlet (relieving) pressure [Pa absolute]
   * @param backPressure pressure after the nozzle [Pa absolute]
   * @param inletTemperature inlet temperature [K]
   * @param gasFraction mass fraction of gas at the inlet, 0 to 1
   * @param gasDensity gas density at the inlet [kg/m3]
   * @param liquidDensity liquid density at the inlet [kg/m3]
   * @param latentHeat latent heat of vaporization [J/kg]
   * @param liquidCp liquid heat capacity [J/(kg*K)]
   * @return nozzle state with omega, pressure ratios and mass flux
   * @throws IllegalArgumentException if an input is outside its physical range or no finite flow is found
   */
  public static OmegaMethodNozzle calculate(double inletPressure, double backPressure, double inletTemperature,
      double gasFraction, double gasDensity, double liquidDensity, double latentHeat, double liquidCp) {
    requirePositive("Inlet pressure", inletPressure);
    requirePositive("Inlet temperature", inletTemperature);
    requirePositive("Gas density", gasDensity);
    requirePositive("Liquid density", liquidDensity);
    requirePositive("Latent heat", latentHeat);
    requirePositive("Liquid heat capacity", liquidCp);
    if (!(gasFraction >= 0.0 && gasFraction <= 1.0)) {
      throw new IllegalArgumentException("Gas mass fraction must be between 0 and 1");
    }
    if (gasDensity >= liquidDensity) {
      throw new IllegalArgumentException("Gas density must be lower than liquid density");
    }
    if (!(backPressure >= 0.0 && backPressure < inletPressure)) {
      throw new IllegalArgumentException("Back pressure must be non-negative and below the inlet pressure");
    }

    double gasVolume = 1.0 / gasDensity;
    double liquidVolume = 1.0 / liquidDensity;
    double volumeDifference = gasVolume - liquidVolume;
    double inletVolume = gasFraction * gasVolume + (1.0 - gasFraction) * liquidVolume;

    // First term: gas already present. Second term: gas that forms when the liquid boils in the nozzle.
    double boilingRatio = volumeDifference / latentHeat;
    double omega = gasFraction * volumeDifference / inletVolume
        + liquidCp * inletTemperature * inletPressure / inletVolume * boilingRatio * boilingRatio;

    double criticalRatio = criticalPressureRatio(omega);
    double throatRatio = Math.max(criticalRatio, backPressure / inletPressure);
    double flux = dimensionlessMassFlux(omega, throatRatio) * Math.sqrt(inletPressure / inletVolume);
    if (!Double.isFinite(flux) || flux <= 0.0) {
      throw new IllegalArgumentException("Two-phase sizing requires a finite positive nozzle mass flux");
    }
    return new OmegaMethodNozzle(omega, criticalRatio, throatRatio, flux);
  }

  /**
   * Finds the critical pressure ratio, where the mass flux has its maximum.
   *
   * <p>
   * With {@code d = 1 - ratio}, the maximum is where
   * {@code f = ratio^2 + (omega^2 - 2 omega) d^2 + 2 omega^2 (ln(ratio) + d)} is zero. The function rises all the way
   * from minus infinity at ratio 0 to 1 at ratio 1, because its derivative
   * {@code 2 ratio + 4 omega d + 2 omega^2 d^2 / ratio} is positive. There is thus exactly one solution, and bisection
   * always finds it, for every positive omega.
   * </p>
   *
   * @param omega expansion parameter of the mixture, finite and positive
   * @return critical throat pressure divided by inlet pressure, between 0 and 1
   * @throws IllegalArgumentException if omega is not finite and positive
   */
  static double criticalPressureRatio(double omega) {
    requirePositive("Omega", omega);
    double low = 0.0;
    double high = 1.0;
    while (high - low > PRESSURE_RATIO_TOLERANCE) {
      double ratio = 0.5 * (low + high);
      double drop = 1.0 - ratio;
      double maximumFlowCondition = ratio * ratio + (omega * omega - 2.0 * omega) * drop * drop
          + 2.0 * omega * omega * (Math.log1p(-drop) + drop);
      if (maximumFlowCondition > 0.0) {
        high = ratio;
      } else {
        low = ratio;
      }
    }
    return 0.5 * (low + high);
  }

  /**
   * Calculates the mass flux divided by {@code sqrt(P0 / v0)} at a given throat pressure.
   *
   * <p>
   * The numerator is the velocity from the momentum balance, the integral of {@code -v dP} from the inlet to the
   * throat. The denominator is the specific volume in the throat divided by the inlet volume. The flux is velocity
   * divided by the volume in the throat, where the mixture has expanded, and not by the volume at the inlet.
   * </p>
   *
   * @param omega expansion parameter of the mixture
   * @param throatRatio throat pressure divided by inlet pressure
   * @return dimensionless mass flux
   */
  private static double dimensionlessMassFlux(double omega, double throatRatio) {
    double drop = 1.0 - throatRatio;
    double velocitySquared = -2.0 * (omega * Math.log1p(-drop) + (omega - 1.0) * drop);
    double throatVolumeRatio = omega * (1.0 / throatRatio - 1.0) + 1.0;
    return Math.sqrt(Math.max(velocitySquared, 0.0)) / throatVolumeRatio;
  }

  /**
   * Refuses a value that is not finite and positive.
   *
   * @param name quantity name for the error text
   * @param value value to check
   * @throws IllegalArgumentException if the value is not finite and positive
   */
  private static void requirePositive(String name, double value) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and greater than zero");
    }
  }

  /**
   * Gets the expansion parameter of the mixture.
   *
   * @return omega, about 1 for gas and higher for boiling liquid
   */
  public double getOmega() {
    return omega;
  }

  /**
   * Gets the critical pressure ratio.
   *
   * @return throat pressure at maximum flow divided by inlet pressure
   */
  public double getCriticalPressureRatio() {
    return criticalPressureRatio;
  }

  /**
   * Gets the pressure ratio used for the flow.
   *
   * @return critical pressure ratio, or back pressure divided by inlet pressure when that is higher
   */
  public double getThroatPressureRatio() {
    return throatPressureRatio;
  }

  /**
   * Tells whether the flow is critical (choked), so that a lower back pressure would not increase it.
   *
   * @return true if the back pressure is at or below the critical pressure
   */
  public boolean isChoked() {
    return throatPressureRatio <= criticalPressureRatio;
  }

  /**
   * Gets the mass flow per throat area of the ideal nozzle.
   *
   * @return mass flux without discharge coefficient [kg/(m2*s)]
   */
  public double getMassFlux() {
    return massFlux;
  }
}
