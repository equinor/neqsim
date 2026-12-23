package neqsim.process.safety.mdmt;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Minimum Design Metal Temperature (MDMT) screening calculator for carbon and low-alloy steel pressure equipment.
 *
 * <p>
 * The coldest metal temperature allowed without impact testing is found in two steps, as in ASME Section VIII Div. 1,
 * UCS-66:
 * <ol>
 * <li>The impact test exemption curve (A, B, C or D) gives a base temperature for the governing thickness. Thicker
 * steel is more prone to brittle fracture and must stay warmer.</li>
 * <li>A part that is stressed below its allowable stress may be colder. Figure UCS-66.1 gives this reduction from the
 * stress ratio.</li>
 * </ol>
 *
 * <p>
 * The result is never colder than -48 °C. Colder service needs impact tested material or a rule that this class does
 * not apply, see {@link #getWarnings()}.
 *
 * <p>
 * <b>Basis of the numbers:</b> the exemption curves are the published polynomial fits of Fig. UCS-66, with thickness in
 * inches and temperature in °F. The reduction is a table with linear interpolation. Both were compared with points read
 * from the figures and with printed vessel calculations, not with a licensed copy of the code. This is a screening
 * tool: confirm the values against the code edition of the project before a material is selected.
 *
 * <p>
 * <b>References:</b>
 * <ul>
 * <li>ASME Section VIII Div. 1, UCS-66, Fig. UCS-66 and Fig. UCS-66.1</li>
 * <li>API 579-1 / ASME FFS-1 Part 3, Brittle Fracture</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.1
 */
public class MDMTCalculator implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Millimetres in one inch. */
  private static final double MM_PER_INCH = 25.4;
  /** Coldest MDMT that the exemption curves with stress reduction can give, in °C (-55 °F). */
  private static final double COLDEST_EXEMPTION_C = -48.0;
  /** Largest governing thickness of a welded part that the exemption curves cover, in mm (4 in). */
  private static final double MAX_WELDED_THICKNESS_MM = 100.0;
  /** Welded parts above the largest thickness need impact testing when the MDMT is colder than this, in °C (120 °F). */
  private static final double THICK_WELDED_LIMIT_C = 50.0;
  /** Stress ratio at the end of Fig. UCS-66.1. The code has a separate rule at and below this value. */
  private static final double LOWEST_FIGURE_STRESS_RATIO = 0.35;
  /** Stress ratios of the reduction table for Fig. UCS-66.1, in rising order. */
  private static final double[] REDUCTION_STRESS_RATIO = {0.35, 0.40, 0.4827, 0.60, 1.0};
  /** Temperature reductions in °F that belong to {@link #REDUCTION_STRESS_RATIO}. */
  private static final double[] REDUCTION_DEG_F = {140.0, 92.0, 61.9, 40.0, 0.0};

  /**
   * UCS-66 impact test exemption curves. The notes to Fig. UCS-66 assign each material and heat treatment to a curve.
   * Steel that is not listed there belongs to curve A.
   */
  public enum MaterialCurve {
    /** Curve A: least tough, for example SA-105 flanges in the as-forged condition and steels not listed elsewhere. */
    A,
    /** Curve B: for example SA-516 Gr 65 and 70 when not normalized, and SA-106 Gr B pipe. */
    B,
    /** Curve C: for example SA-516 Gr 55 and 60 when not normalized. */
    C,
    /** Curve D: toughest, for example SA-516 (all grades) when normalized, and SA-537. */
    D
  }

  private final MaterialCurve curve;
  private final double governingThicknessMm;
  private double stressRatio = 1.0; // applied stress / allowable

  /**
   * Construct an MDMT calculator.
   *
   * @param curve material toughness curve from UCS-66
   * @param governingThicknessMm governing thickness per UCS-66.3 in mm
   * @throws IllegalArgumentException if the curve is null or the thickness is not a positive number
   */
  public MDMTCalculator(MaterialCurve curve, double governingThicknessMm) {
    if (curve == null) {
      throw new IllegalArgumentException("curve must not be null");
    }
    if (!(governingThicknessMm > 0.0) || Double.isInfinite(governingThicknessMm)) {
      throw new IllegalArgumentException("governingThicknessMm must be positive");
    }
    this.curve = curve;
    this.governingThicknessMm = governingThicknessMm;
  }

  /**
   * Set the stress ratio (applied / allowable). Lower stress ratios permit colder MDMT per UCS-66.1.
   *
   * @param ratio stress ratio, above 0 and at most 1
   * @return this calculator for chaining
   * @throws IllegalArgumentException if the ratio is outside this range or not a number
   */
  public MDMTCalculator setStressRatio(double ratio) {
    if (!(ratio > 0.0 && ratio <= 1.0)) {
      throw new IllegalArgumentException("stressRatio must be in (0,1]");
    }
    this.stressRatio = ratio;
    return this;
  }

  /**
   * Compute the MDMT in °C without impact testing: the exemption temperature of the curve minus the reduction for low
   * stress, but never colder than -48 °C.
   *
   * <p>
   * A governing thickness above 100 mm is outside the exemption curves for welded parts. The method then returns 50 °C,
   * because a colder MDMT needs impact testing, and gives no reduction for low stress.
   *
   * @return MDMT in °C
   */
  public double getMDMT_C() {
    if (governingThicknessMm > MAX_WELDED_THICKNESS_MM) {
      return THICK_WELDED_LIMIT_C;
    }
    return Math.max(COLDEST_EXEMPTION_C, getExemptionTemperatureC() - getStressReductionC());
  }

  /**
   * Get the impact test exemption temperature from Fig. UCS-66, before any reduction for low stress.
   *
   * @return exemption temperature in °C, or 50 °C when the governing thickness is above 100 mm
   */
  public double getExemptionTemperatureC() {
    if (governingThicknessMm > MAX_WELDED_THICKNESS_MM) {
      return THICK_WELDED_LIMIT_C;
    }
    double exemptionF = exemptionTemperatureF(curve, governingThicknessMm / MM_PER_INCH);
    return Math.max(COLDEST_EXEMPTION_C, (exemptionF - 32.0) / 1.8);
  }

  /**
   * Get the temperature reduction for low stress from Fig. UCS-66.1.
   *
   * <p>
   * The figure is a straight line, 1 °F for each 0.01 in stress ratio, down to a ratio of 0.60. Below that it bends and
   * becomes steep. At 0.35 and below the last value of the figure is used.
   *
   * @return temperature reduction in °C, zero or positive
   */
  public double getStressReductionC() {
    if (stressRatio <= REDUCTION_STRESS_RATIO[0]) {
      return REDUCTION_DEG_F[0] / 1.8;
    }
    int upper = 1;
    while (stressRatio > REDUCTION_STRESS_RATIO[upper]) {
      upper++;
    }
    int lower = upper - 1;
    double fraction = (stressRatio - REDUCTION_STRESS_RATIO[lower])
        / (REDUCTION_STRESS_RATIO[upper] - REDUCTION_STRESS_RATIO[lower]);
    double reductionF = REDUCTION_DEG_F[lower] + fraction * (REDUCTION_DEG_F[upper] - REDUCTION_DEG_F[lower]);
    return reductionF / 1.8;
  }

  /**
   * Evaluate the published polynomial fit of one exemption curve in Fig. UCS-66.
   *
   * <p>
   * Each curve is flat for thin plate, up to 0.394 in (10 mm) for A, B and C and 0.5 in for D. The polynomials meet
   * these flat values within 1 °F.
   *
   * @param curve impact test exemption curve
   * @param thicknessIn governing thickness in inches, at most 4 in
   * @return exemption temperature in °F
   */
  private static double exemptionTemperatureF(MaterialCurve curve, double thicknessIn) {
    double t = thicknessIn;
    switch (curve) {
    case A:
      if (t <= 0.394) {
        return 18.0;
      }
      return (-76.911 + 284.85 * t - 27.560 * t * t) / (1.0 + 1.7971 * t - 0.17887 * t * t);
    case B:
      if (t <= 0.394) {
        return -20.0;
      }
      double root = Math.sqrt(t);
      return -135.79 + root * (171.56 + root * (103.63 + root * (-172.0 + root * (73.737 - 10.535 * root))));
    case C:
      if (t <= 0.394) {
        return -55.0;
      }
      double inverse = 1.0 / t;
      return 101.29
          + inverse * (-255.50 + inverse * (287.86 + inverse * (-196.42 + inverse * (69.457 - 9.8082 * inverse))));
    case D:
    default:
      if (t <= 0.5) {
        return -55.0;
      }
      return -92.965 + t * (94.740 + t * (-39.812 + t * (9.6838 + t * (-1.1698 + 0.054687 * t))));
    }
  }

  /**
   * List the points where this input is outside the range of the figures, so that the user must look in the code.
   *
   * @return warnings in plain text, empty when the input is inside the range
   */
  public List<String> getWarnings() {
    List<String> warnings = new ArrayList<>();
    if (governingThicknessMm > MAX_WELDED_THICKNESS_MM) {
      warnings.add("Governing thickness is above 100 mm. Welded parts then need impact testing when the MDMT is colder"
          + " than 50 °C. No reduction for low stress is applied.");
    }
    if (stressRatio <= LOWEST_FIGURE_STRESS_RATIO) {
      warnings.add("Stress ratio is 0.35 or lower. UCS-66(b)(3) has its own rule here and may allow colder metal than"
          + " this result. That rule is not applied, check it in the code.");
    }
    return warnings;
  }

  /**
   * Brittle-fracture screening verdict: compares the coldest metal temperature with {@link #getMDMT_C()}.
   *
   * @param minOperatingTempC minimum operating metal temperature seen in blowdown / cold service
   * @return {@code true} if the operating temperature is warmer than or equal to the MDMT, {@code false} otherwise and
   *         when the temperature is not a number
   */
  public boolean isAcceptable(double minOperatingTempC) {
    return minOperatingTempC >= getMDMT_C();
  }

  /**
   * Build a multi-line text report.
   *
   * @param minOperatingTempC minimum operating metal temperature in °C
   * @return human-readable summary
   */
  public String report(double minOperatingTempC) {
    double mdmt = getMDMT_C();
    StringBuilder sb = new StringBuilder();
    sb.append("MDMT screening (ASME UCS-66 / UCS-66.1):\n");
    sb.append("  Material curve         : ").append(curve).append('\n');
    sb.append(String.format(Locale.ROOT, "  Governing thickness    : %.2f mm%n", governingThicknessMm));
    sb.append(String.format(Locale.ROOT, "  Stress ratio           : %.3f%n", stressRatio));
    sb.append(String.format(Locale.ROOT, "  MDMT (allowed coldest) : %.1f °C%n", mdmt));
    sb.append(String.format(Locale.ROOT, "  Min operating temp     : %.1f °C%n", minOperatingTempC));
    sb.append("  Verdict                : ")
        .append(isAcceptable(minOperatingTempC) ? "PASS" : "FAIL — brittle fracture risk").append('\n');
    for (String warning : getWarnings()) {
      sb.append("  Warning                : ").append(warning).append('\n');
    }
    sb.append("  Note                   : screening only, confirm with the project's code edition before material")
        .append(" selection\n");
    return sb.toString();
  }
}
