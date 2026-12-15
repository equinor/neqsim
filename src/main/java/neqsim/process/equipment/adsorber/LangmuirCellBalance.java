package neqsim.process.equipment.adsorber;

import neqsim.physicalproperties.interfaceproperties.solidadsorption.LangmuirAdsorption;

/**
 * Isothermal backward-Euler LDF update after upwind transport. Eliminating the solid loading leaves one positive
 * quadratic root per independent component or one monotone scalar equation for the competitive denominator. The same
 * coefficients apply to every cell in a step.
 */
final class LangmuirCellBalance {
  private final double[] affinity;
  private final double[] fraction;
  private final double[] limit;
  private final double[] available;
  private final double capacity;
  private final boolean competitive;

  /**
   * Build the step coefficients using the inlet molar volume as the common pressure conversion.
   *
   * @param model parameterized isotherm
   * @param pressureScale reference pressure divided by inlet molar density, bar m3/mol
   * @param temperature reference temperature in K
   * @param rates LDF coefficients in inverse seconds
   * @param dt sub-step duration in seconds
   * @param capacity mass of adsorbent per void volume in kg/m3
   * @param competitive whether components share sites
   */
  LangmuirCellBalance(LangmuirAdsorption model, double pressureScale, double temperature, double[] rates, double dt,
      double capacity, boolean competitive) {
    this.capacity = capacity;
    this.competitive = competitive;
    affinity = new double[rates.length];
    fraction = new double[rates.length];
    limit = new double[rates.length];
    available = new double[rates.length];
    for (int i = 0; i < rates.length; i++) {
      affinity[i] = pressureScale * model.getTemperatureCorrectedConstant(i, temperature);
      double step = rates[i] * dt;
      fraction[i] = step / (1.0 + step);
      limit[i] = capacity * fraction[i] * model.getQmax(i);
      if (!Double.isFinite(limit[i]) || limit[i] < 0.0 || !Double.isFinite(affinity[i]) || affinity[i] < 0.0
          || step < 0.0 || !(capacity > 0.0)) {
        throw new IllegalArgumentException("Invalid Langmuir cell coefficients for component " + i);
      }
    }
  }

  /**
   * Update the gas and solid from the same conserved inventory. The non-relaxing share of the old loading stays on the
   * solid. The rest is available to the equilibrium partition.
   *
   * @param gas post-transport gas concentration in mol/m3 of void
   * @param loading particle loading in mol/kg
   */
  void advance(double[] gas, double[] loading) {
    for (int i = 0; i < gas.length; i++) {
      available[i] = gas[i] + capacity * fraction[i] * loading[i];
    }
    double denominator = competitive ? siteDenominator() : 1.0;
    for (int i = 0; i < gas.length; i++) {
      if (fraction[i] == 0.0) {
        continue;
      }
      double b = affinity[i];
      if (competitive) {
        gas[i] = available[i] / (1.0 + limit[i] * b / denominator);
      } else {
        // b*C^2 + (1 + b*(limit - available))*C - available = 0. Avoid cancellation on either branch.
        double linear = 1.0 + b * (limit[i] - available[i]);
        double root = Math.sqrt(linear * linear + 4.0 * b * available[i]);
        gas[i] = linear >= 0.0 ? 2.0 * available[i] / (root + linear) : (root - linear) / (2.0 * b);
      }
      double sites = competitive ? denominator : 1.0 + b * gas[i];
      loading[i] = (1.0 - fraction[i]) * loading[i] + limit[i] * (b * gas[i] / sites) / capacity;
    }
  }

  /**
   * Solve 1/D + sum(b_i available_i / (D + b_i limit_i)) = 1 by bisection.
   *
   * @return common extended-Langmuir denominator
   */
  private double siteDenominator() {
    double lower = 1.0;
    double upper = 1.0;
    for (int i = 0; i < available.length; i++) {
      upper += affinity[i] * available[i];
    }
    for (int iteration = 0; iteration < 60 && upper - lower > 1.0e-13 * lower; iteration++) {
      double mid = 0.5 * (lower + upper);
      double sum = 1.0 / mid;
      for (int i = 0; i < available.length; i++) {
        sum += affinity[i] * available[i] / (mid + affinity[i] * limit[i]);
      }
      if (sum > 1.0) {
        lower = mid;
      } else {
        upper = mid;
      }
    }
    return 0.5 * (lower + upper);
  }
}
