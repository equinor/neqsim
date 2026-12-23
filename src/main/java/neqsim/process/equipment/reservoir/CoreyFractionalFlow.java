package neqsim.process.equipment.reservoir;

import java.io.Serializable;

/**
 * Fractional flow of gas, oil and water at a producer, from Corey relative permeabilities.
 *
 * <p>
 * The model gives the reservoir volume fractions that a well draws from a tank with known saturations. Gravity and
 * capillary pressure are neglected. Normalized saturations are limited to 0 and 1:
 * </p>
 *
 * <pre>
 * krw = krwMax * ((Sw - Swc) / (1 - Swc - Sorw))^nw
 * krg = krgMax * ((Sg - Sgc) / (1 - Swc - Sorg - Sgc))^ng
 * kro = kroMax * ((So - Sor) / (1 - Swc - Sor))^no
 * f_i = (kr_i / mu_i) / sum(kr_j / mu_j)
 * </pre>
 *
 * <p>
 * The residual oil saturation Sor is Sorw for water and oil, Sorg for gas and oil, and the average of the two weighted
 * by (Sw - Swc) and Sg with three phases.
 * </p>
 *
 * <p>
 * A tank has one average saturation, while injected water and liberated gas reach a well through part of the pore
 * volume. {@link #setContactedFraction(double, double)} concentrates the water above Swc and the gas in the given
 * fractions of the pore volume, which gives an earlier breakthrough and leaves uncontacted oil. The fractions are
 * history-matching parameters, not predictions of sweep.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class CoreyFractionalFlow implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Connate water saturation. */
  private double connateWater = 0.2;
  /** Residual oil saturation to water. */
  private double residualOilToWater = 0.2;
  /** Residual oil saturation to gas. */
  private double residualOilToGas = 0.2;
  /** Critical gas saturation. */
  private double criticalGas = 0.05;
  /** Water relative permeability at residual oil. */
  private double krwMax = 0.4;
  /** Oil relative permeability at connate water. */
  private double kroMax = 1.0;
  /** Gas relative permeability at residual oil and connate water. */
  private double krgMax = 0.8;
  /** Corey exponent of water. */
  private double waterExponent = 2.0;
  /** Corey exponent of oil. */
  private double oilExponent = 2.0;
  /** Corey exponent of gas. */
  private double gasExponent = 2.0;
  /** Fraction of the pore volume that holds the water above connate. */
  private double waterContactedFraction = 1.0;
  /** Fraction of the pore volume that holds the gas. */
  private double gasContactedFraction = 1.0;

  /** Creates a model with placeholder end points and exponents of 2. Replace them with data for the rock. */
  public CoreyFractionalFlow() {
  }

  /**
   * Sets the end-point saturations.
   *
   * @param connateWater connate water saturation Swc
   * @param residualOilToWater residual oil saturation to water Sorw
   * @param residualOilToGas residual oil saturation to gas Sorg
   * @param criticalGas critical gas saturation Sgc
   * @throws IllegalArgumentException if a value is negative or no mobile saturation range is left
   */
  public void setEndPointSaturations(double connateWater, double residualOilToWater, double residualOilToGas,
      double criticalGas) {
    if (!(connateWater >= 0.0 && residualOilToWater >= 0.0 && residualOilToGas >= 0.0 && criticalGas >= 0.0
        && connateWater + residualOilToWater < 1.0 && connateWater + residualOilToGas + criticalGas < 1.0)) {
      throw new IllegalArgumentException(
          "End-point saturations must not be negative, and Swc + Sorw and Swc + Sorg + Sgc must be below 1");
    }
    this.connateWater = connateWater;
    this.residualOilToWater = residualOilToWater;
    this.residualOilToGas = residualOilToGas;
    this.criticalGas = criticalGas;
  }

  /**
   * Sets the end-point relative permeabilities.
   *
   * @param krwMax water relative permeability at residual oil
   * @param kroMax oil relative permeability at connate water
   * @param krgMax gas relative permeability at residual oil and connate water
   * @throws IllegalArgumentException if a value is not positive and finite
   */
  public void setEndPointPermeabilities(double krwMax, double kroMax, double krgMax) {
    this.krwMax = requirePositive(krwMax, "krwMax");
    this.kroMax = requirePositive(kroMax, "kroMax");
    this.krgMax = requirePositive(krgMax, "krgMax");
  }

  /**
   * Sets the Corey exponents.
   *
   * @param water exponent of water
   * @param oil exponent of oil
   * @param gas exponent of gas
   * @throws IllegalArgumentException if a value is not positive and finite
   */
  public void setExponents(double water, double oil, double gas) {
    this.waterExponent = requirePositive(water, "Water exponent");
    this.oilExponent = requirePositive(oil, "Oil exponent");
    this.gasExponent = requirePositive(gas, "Gas exponent");
  }

  /**
   * Sets the fractions of the pore volume that are contacted by water and by gas.
   *
   * @param water fraction of the pore volume that holds the water above connate, above 0 and up to 1
   * @param gas fraction of the pore volume that holds the gas, above 0 and up to 1
   * @throws IllegalArgumentException if a value is outside the range
   */
  public void setContactedFraction(double water, double gas) {
    if (!(water > 0.0 && water <= 1.0 && gas > 0.0 && gas <= 1.0)) {
      throw new IllegalArgumentException("Contacted fractions must be above 0 and not above 1");
    }
    this.waterContactedFraction = water;
    this.gasContactedFraction = gas;
  }

  /**
   * Calculates the reservoir volume fractions in the flow to the well.
   *
   * <p>
   * A phase with zero saturation gets zero flow, and its viscosity is not used.
   * </p>
   *
   * @param saturations tank saturations of gas, oil and water. They are normalized to a sum of 1.
   * @param viscosities viscosities of gas, oil and water in any common unit
   * @return flowing volume fractions of gas, oil and water. They sum to 1, or are all 0 when no phase is mobile.
   * @throws IllegalArgumentException if a saturation is negative or a present phase has no positive viscosity
   */
  public double[] calculate(double[] saturations, double[] viscosities) {
    if (saturations.length != 3 || viscosities.length != 3) {
      throw new IllegalArgumentException("Give saturations and viscosities of gas, oil and water");
    }
    double sum = 0.0;
    for (int i = 0; i < 3; i++) {
      if (!Double.isFinite(saturations[i]) || saturations[i] < 0.0) {
        throw new IllegalArgumentException("Saturations must be finite and not negative");
      }
      if (saturations[i] > 0.0 && !(viscosities[i] > 0.0 && Double.isFinite(viscosities[i]))) {
        throw new IllegalArgumentException("A phase with a positive saturation needs a positive viscosity");
      }
      sum += saturations[i];
    }
    if (!(sum > 0.0)) {
      throw new IllegalArgumentException("At least one saturation must be positive");
    }
    double[] permeabilities = relativePermeabilities(saturations[0] / sum, saturations[2] / sum);
    double[] flow = new double[3];
    double total = 0.0;
    for (int i = 0; i < 3; i++) {
      flow[i] = saturations[i] > 0.0 ? permeabilities[i] / viscosities[i] : 0.0;
      total += flow[i];
    }
    for (int i = 0; i < 3 && total > 0.0; i++) {
      flow[i] /= total;
    }
    return flow;
  }

  /**
   * Calculates relative permeabilities in the contacted zone.
   *
   * @param gas tank gas saturation
   * @param water tank water saturation
   * @return relative permeabilities of gas, oil and water
   */
  private double[] relativePermeabilities(double gas, double water) {
    double sw = water;
    if (water > connateWater) {
      sw = Math.min(connateWater + (water - connateWater) / waterContactedFraction,
          Math.max(water, 1.0 - residualOilToWater));
    }
    double sg = Math.min(gas / gasContactedFraction, 1.0 - sw);
    double so = Math.max(0.0, 1.0 - sw - sg);
    double mobileWater = Math.max(0.0, sw - connateWater);
    double residualOil = mobileWater + sg > 0.0
        ? (residualOilToWater * mobileWater + residualOilToGas * sg) / (mobileWater + sg)
        : residualOilToWater;
    double krg = krgMax
        * normalizedPower(sg - criticalGas, 1.0 - connateWater - residualOilToGas - criticalGas, gasExponent);
    double kro = kroMax * normalizedPower(so - residualOil, 1.0 - connateWater - residualOil, oilExponent);
    double krw = krwMax * normalizedPower(mobileWater, 1.0 - connateWater - residualOilToWater, waterExponent);
    return new double[] {krg, kro, krw};
  }

  /**
   * Raises a normalized saturation to the Corey exponent.
   *
   * @param mobile mobile saturation
   * @param range mobile saturation range
   * @param exponent Corey exponent
   * @return the power of the ratio, limited to 0 and 1
   */
  private static double normalizedPower(double mobile, double range, double exponent) {
    return Math.pow(Math.max(0.0, Math.min(1.0, mobile / range)), exponent);
  }

  /**
   * Checks an input that must be positive.
   *
   * @param value the value
   * @param name name used in the error text
   * @return the value
   */
  private static double requirePositive(double value, String name) {
    if (!(value > 0.0) || !Double.isFinite(value)) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
    return value;
  }
}
