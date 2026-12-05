package neqsim.pvtsimulation.flowassurance;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Locates a bracketed undersaturated-to-supersaturated crossing on a free-ion brine mixing path. No mineral is removed
 * and no precipitation kinetics or aqueous speciation is assumed.
 *
 * @author ESOL
 * @version 1.0
 */
public final class SulfateMixingOnset {
  /** Mineral dissolution reaction used to form the ion activity product. */
  public enum Mineral {
    BARITE("Ba++"), CELESTITE("Sr++"), ANHYDRITE("Ca++"), GYPSUM("Ca++");

    private final String cation;

    Mineral(String cation) {
      this.cation = cation;
    }
  }

  private final double lowerFraction;
  private final double upperFraction;
  private final double lowerSI;
  private final double upperSI;

  private SulfateMixingOnset(double lowerFraction, double upperFraction, double lowerSI, double upperSI) {
    this.lowerFraction = lowerFraction;
    this.upperFraction = upperFraction;
    this.lowerSI = lowerSI;
    this.upperSI = upperSI;
  }

  /**
   * Bisects a caller-isolated crossing at fixed T and P. Fractions are kg of end-member B solvent per kg of mixed
   * solvent, not brine volume fractions. End members must each be charge balanced.
   *
   * @param model aqueous activity model
   * @param mineral target sulfate
   * @param temperatureK temperature (K)
   * @param pressureBara absolute pressure (bar)
   * @param a first free-ion analysis (mol/kg water)
   * @param b second free-ion analysis (mol/kg water)
   * @param lower lower fraction, with nonpositive SI
   * @param upper upper fraction, with positive SI
   * @param tolerance maximum mixing-fraction bracket width
   * @return bounding fractions and their pre-precipitation saturation indices
   * @throws IllegalArgumentException for invalid inputs or an unbracketed upward crossing
   * @throws IllegalStateException for invalid model output or an unresolvable tolerance
   */
  public static SulfateMixingOnset locate(ScaleBrineActivities.Model model, Mineral mineral, double temperatureK,
      double pressureBara, Map<String, Double> a, Map<String, Double> b, double lower, double upper, double tolerance) {
    if (mineral == null || !(lower >= 0.0 && lower < upper && upper <= 1.0) || !(tolerance > 0.0 && tolerance <= 1.0)) {
      throw new IllegalArgumentException("Expected a mineral, ordered fractions in [0,1], and tolerance in (0,1]");
    }
    ScaleBrineActivities endA = ScaleBrineActivities.evaluate(model, temperatureK, pressureBara, a);
    ScaleBrineActivities endB = ScaleBrineActivities.evaluate(model, temperatureK, pressureBara, b);
    ScalePredictionCalculator constants = new ScalePredictionCalculator();
    constants.setTemperatureCelsius(temperatureK - 273.15);
    constants.setPressureBara(pressureBara);
    double ksp;
    switch (mineral) {
    case BARITE:
      ksp = constants.getKspBarite();
      break;
    case CELESTITE:
      ksp = constants.getKspCelestite();
      break;
    case GYPSUM:
      ksp = constants.getKspGypsum();
      break;
    case ANHYDRITE:
      ksp = constants.getKspCalciumSulfateAnhydrite();
      break;
    default:
      throw new AssertionError(mineral);
    }
    if (!(ksp > 0.0 && Double.isFinite(ksp))) {
      throw new IllegalStateException("Invalid dissolution constant for " + mineral);
    }
    java.util.function.DoubleUnaryOperator si = fraction -> {
      ScaleBrineActivities state;
      if (fraction == 0.0) {
        state = endA;
      } else if (fraction == 1.0) {
        state = endB;
      } else {
        Map<String, Double> mixed = new LinkedHashMap<>();
        a.forEach((ion, m) -> mixed.put(ion, (1.0 - fraction) * m));
        b.forEach((ion, m) -> mixed.merge(ion, fraction * m, Double::sum));
        state = ScaleBrineActivities.evaluate(model, temperatureK, pressureBara, mixed);
      }
      return Math.log10(state.getActivity(mineral.cation)) + Math.log10(state.getActivity("SO4--"))
          + (mineral == Mineral.GYPSUM ? 2.0 * Math.log10(state.getWaterActivity()) : 0.0) - Math.log10(ksp);
    };
    double loSI = si.applyAsDouble(lower);
    double hiSI = si.applyAsDouble(upper);
    if (!(loSI <= 0.0 && hiSI > 0.0)) {
      throw new IllegalArgumentException("No bracketed onset: endpoint SI values are " + loSI + ", " + hiSI);
    }
    while (upper - lower > tolerance) {
      double mid = lower + (upper - lower) / 2.0;
      if (mid == lower || mid == upper) {
        throw new IllegalStateException("Mixing-fraction tolerance is below floating-point resolution");
      }
      double midSI = si.applyAsDouble(mid);
      if (midSI > 0.0) {
        upper = mid;
        hiSI = midSI;
      } else {
        lower = mid;
        loSI = midSI;
      }
    }
    return new SulfateMixingOnset(lower, upper, loSI, hiSI);
  }

  /** @return last non-supersaturated fraction in the bracket */
  public double getLowerFraction() {
    return lowerFraction;
  }

  /** @return first supersaturated fraction in the bracket */
  public double getUpperFraction() {
    return upperFraction;
  }

  /** @return lower endpoint SI; negative infinity means an absent constituent */
  public double getLowerSI() {
    return lowerSI;
  }

  /** @return upper endpoint SI */
  public double getUpperSI() {
    return upperSI;
  }
}
