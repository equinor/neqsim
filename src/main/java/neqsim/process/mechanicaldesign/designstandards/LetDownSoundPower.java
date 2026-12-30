package neqsim.process.mechanicaldesign.designstandards;

/**
 * Sound power from a gas pressure let-down and the level that the downstream pipe accepts, for screening of
 * acoustic-induced vibration (AIV).
 *
 * <p>
 * The source level is the Carucci and Mueller correlation in SI form. The acceptance level is the design line used in
 * TR1951. {@code safety.vibration.AcousticInducedVibrationScreening} uses the same equations for full circuits.
 * </p>
 *
 * @author neqsim
 * @version 1.0
 */
public final class LetDownSoundPower {
  /** Additive constant of the correlation in dB, for kg/s, K and g/mol. */
  private static final double PWL_CONSTANT = 126.1;
  /** Intercept of the acceptance line in dB. */
  private static final double ACCEPTANCE_INTERCEPT = 173.6;
  /** Slope of the acceptance line in dB per unit of inside diameter over wall thickness. */
  private static final double ACCEPTANCE_SLOPE = 0.125;
  /** Reference sound power in W. */
  private static final double REFERENCE_POWER = 1.0e-12;

  private LetDownSoundPower() {
  }

  /**
   * Sound power level at the source: 10 log10[((P1 - P2)/P1)^3.6 W^2 (T1/M)^1.2] + 126.1.
   *
   * @param massFlow gas mass flow in kg/s
   * @param upstreamPressure upstream absolute pressure in bara
   * @param downstreamPressure downstream absolute pressure in bara, below the upstream pressure
   * @param upstreamTemperature upstream temperature in K
   * @param molecularWeight gas molecular weight in g/mol
   * @return level in dB relative to 1e-12 W
   */
  public static double level(double massFlow, double upstreamPressure, double downstreamPressure,
      double upstreamTemperature, double molecularWeight) {
    if (massFlow <= 0.0 || upstreamPressure <= 0.0 || upstreamTemperature <= 0.0 || molecularWeight <= 0.0) {
      throw new IllegalArgumentException("flow, pressure, temperature and molecular weight must be positive");
    }
    if (downstreamPressure < 0.0 || downstreamPressure >= upstreamPressure) {
      throw new IllegalArgumentException("downstreamPressure must be in [0, upstreamPressure)");
    }
    double pressureDropRatio = (upstreamPressure - downstreamPressure) / upstreamPressure;
    return 10.0 * Math.log10(
        Math.pow(pressureDropRatio, 3.6) * massFlow * massFlow * Math.pow(upstreamTemperature / molecularWeight, 1.2))
        + PWL_CONSTANT;
  }

  /**
   * Sound power at the source.
   *
   * @param massFlow gas mass flow in kg/s
   * @param upstreamPressure upstream absolute pressure in bara
   * @param downstreamPressure downstream absolute pressure in bara
   * @param upstreamTemperature upstream temperature in K
   * @param molecularWeight gas molecular weight in g/mol
   * @return sound power in W, zero without gas flow or pressure drop
   */
  public static double power(double massFlow, double upstreamPressure, double downstreamPressure,
      double upstreamTemperature, double molecularWeight) {
    if (!(massFlow > 0.0) || !(upstreamPressure > downstreamPressure)) {
      return 0.0;
    }
    return REFERENCE_POWER * Math.pow(10.0,
        level(massFlow, upstreamPressure, Math.max(0.0, downstreamPressure), upstreamTemperature, molecularWeight)
            / 10.0);
  }

  /**
   * Sound power level that a pipe accepts: 173.6 - 0.125 Di/t.
   *
   * @param insideDiameter pipe inside diameter, same unit as wall thickness
   * @param wallThickness pipe wall thickness
   * @return level in dB
   */
  public static double acceptanceLevel(double insideDiameter, double wallThickness) {
    if (!(insideDiameter > 0.0) || !(wallThickness > 0.0)) {
      throw new IllegalArgumentException("insideDiameter and wallThickness must be positive");
    }
    return ACCEPTANCE_INTERCEPT - ACCEPTANCE_SLOPE * insideDiameter / wallThickness;
  }

  /**
   * Likelihood of failure score for a pipe immediately downstream of the source. The score is 0.1 when the level is
   * more than 10 dB below the acceptance level, 0.3 up to the acceptance level, 0.6 up to 10 dB above it and 0.9 beyond
   * that.
   *
   * @param soundPower sound power in W
   * @param insideDiameter pipe inside diameter, same unit as wall thickness
   * @param wallThickness pipe wall thickness
   * @return score between 0.1 and 0.9
   */
  public static double likelihoodOfFailure(double soundPower, double insideDiameter, double wallThickness) {
    double acceptance = acceptanceLevel(insideDiameter, wallThickness);
    if (!(soundPower > 0.0)) {
      return 0.1;
    }
    double margin = 10.0 * Math.log10(soundPower / REFERENCE_POWER) - acceptance;
    return margin < -10.0 ? 0.1 : margin < 0.0 ? 0.3 : margin < 10.0 ? 0.6 : 0.9;
  }
}
