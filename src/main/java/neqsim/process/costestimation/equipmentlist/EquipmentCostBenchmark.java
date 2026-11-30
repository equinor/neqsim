package neqsim.process.costestimation.equipmentlist;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem.Category;

/**
 * Independent purchased-cost references for benchmarking the NeqSim equipment cost estimate.
 *
 * <p>
 * Each reference gives the purchased (FOB) cost of carbon-steel equipment at its design pressure, including the
 * electric motor of pumps and compressors, on a US Gulf Coast basis, escalated with the Chemical Engineering Plant Cost
 * Index (CEPCI). Two published correlation sets are used:
 * </p>
 * <ul>
 * <li>Towler and Sinnott, Chemical Engineering Design, 2nd ed. (2013), Table 7.2: C = a + b S^n, January 2010, CEPCI
 * 532.9. Vessels by shell mass, exchangers by area, compressors and motors by driver power, pumps by flow, trays by
 * diameter, tanks by volume.</li>
 * <li>Seider, Lewin, Seader, Widagdo, Gani and Ng, Product and Process Design Principles, 4th ed. (2016), Section 16.5:
 * ln C = K1 + K2 ln S + K3 (ln S)^2, 2013, CE index 567. Vessels by weight of shell and two heads, exchangers by area
 * with the shell-side pressure factor, compressors with motor drive by consumed power, pumps by the size factor Q
 * H^0.5 plus motor, sieve trays by diameter, cone-roof tanks by volume.</li>
 * </ul>
 * <p>
 * Coefficients as tabulated in the OpenPyTEA correlation database (MIT licence), which cites the two books. A reference
 * outside its stated capacity range is evaluated but marked as extrapolated and left out of the median when an
 * in-range reference exists. Textbook pump correlations are for general-purpose pumps; the API 610 factor 1.5 used by
 * NeqSim is applied to them as well. The Seider shell-side pressure factor is applied to both exchanger references.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public final class EquipmentCostBenchmark {
  /** CEPCI of the Towler and Sinnott correlations (January 2010). */
  public static final double CEPCI_TOWLER_SINNOTT_2010 = 532.9;

  /** CE index of the Seider et al. correlations (2013). */
  public static final double CEPCI_SEIDER_2013 = 567.0;

  /** Factor of API 610 process pumps over general-purpose pumps (same as the NeqSim pump estimator). */
  public static final double API_610_FACTOR = 1.5;

  /** One reference cost. */
  public static final class Reference {
    /** Method name. */
    private final String method;
    /** Cost in USD at the target CEPCI. */
    private final double cost;
    /** Capacity inside the stated range of the correlation. */
    private final boolean inRange;

    /**
     * Creates a reference.
     *
     * @param method method name
     * @param cost cost in USD
     * @param inRange true when inside the correlation range
     */
    Reference(String method, double cost, boolean inRange) {
      this.method = method;
      this.cost = cost;
      this.inRange = inRange;
    }

    /**
     * Returns the method name.
     *
     * @return method
     */
    public String getMethod() {
      return method;
    }

    /**
     * Returns the cost.
     *
     * @return cost in USD at the target CEPCI
     */
    public double getCost() {
      return cost;
    }

    /**
     * Returns whether the capacity is inside the correlation range.
     *
     * @return true when in range
     */
    public boolean isInRange() {
      return inRange;
    }

    /** Cost per kg below the fabrication floor of the shell: physically implausible. */
    private boolean belowFloor = false;

    /** Marks the reference as below the fabrication cost floor, which leaves it out of the median. */
    void markBelowFloor() {
      belowFloor = true;
    }

    /**
     * Returns whether the cost is below the fabrication cost floor per kg of shell, which leaves it out of the median.
     *
     * @return true when below the floor
     */
    public boolean isBelowFloor() {
      return belowFloor;
    }
  }

  /** Not instantiated. */
  private EquipmentCostBenchmark() {}

  /**
   * Returns the reference costs of an equipment item.
   *
   * @param item item with size data
   * @param targetCepci CEPCI to escalate to
   * @return references (empty when no correlation applies)
   */
  public static List<Reference> references(EquipmentListItem item, double targetCepci) {
    List<Reference> list = new ArrayList<Reference>();
    double ts = targetCepci / CEPCI_TOWLER_SINNOTT_2010;
    double sd = targetCepci / CEPCI_SEIDER_2013;
    switch (item.category) {
      case VESSEL:
      case COLUMN: {
        double kg = item.shellWeightKg;
        if (Double.isNaN(kg) || kg <= 0) {
          break;
        }
        boolean horizontal = "Horizontal".equals(item.orientation);
        double towler = horizontal ? 10200 + 31 * Math.pow(kg, 0.85) : 11600 + 34 * Math.pow(kg, 0.85);
        boolean towlerIn = kg >= 160 && kg <= (horizontal ? 50000 : 250000);
        double lb = kg * 2.20462;
        double ln = Math.log(lb);
        double seider = horizontal ? Math.exp(5.6336 + 0.4599 * ln + 0.00582 * ln * ln)
            : Math.exp(7.139 + 0.18255 * ln + 0.02297 * ln * ln);
        boolean seiderIn = horizontal ? lb >= 1000 && lb <= 920000 : lb >= 4200 && lb <= 1000000;
        if (item.category == Category.COLUMN && item.trays > 0 && !Double.isNaN(item.innerDiameterMm)) {
          double d = item.innerDiameterMm / 1000.0;
          towler += item.trays * (130 + 440 * Math.pow(d, 1.8));
          double fnt = item.trays < 20 ? 2.25 / Math.pow(1.0414, item.trays) : 1.0;
          seider += item.trays * fnt * 468 * Math.exp(0.1482 * d * 3.28084);
        }
        list.add(new Reference("Towler & Sinnott", towler * ts, towlerIn));
        list.add(new Reference("Seider et al.", seider * sd, seiderIn));
        break;
      }
      case TANK: {
        double v = item.volumeM3;
        if (Double.isNaN(v) || v <= 0) {
          break;
        }
        list.add(new Reference("Towler & Sinnott", (58000 + 1600 * Math.pow(v, 0.7)) * ts, v >= 10 && v <= 4000));
        double gal = v * 264.172;
        list.add(new Reference("Seider et al.", 265 * Math.pow(gal, 0.513) * sd, gal >= 10000 && gal <= 1000000));
        break;
      }
      case HEAT_EXCHANGER:
      case AIR_COOLER: {
        double a = item.areaM2;
        if (Double.isNaN(a) || a <= 0) {
          break;
        }
        double fp = seiderPressureFactor(item.designPressureBarg);
        double ft2 = a * 10.7639;
        if (item.equipmentType.contains("plate and frame")) {
          // Seider's plate-and-frame correlation is for stainless plates and is an order of magnitude above Towler and
          // Sinnott; only Towler and Sinnott (304SS basis) is used.
          list.add(new Reference("Towler & Sinnott", (1600 + 210 * Math.pow(a, 0.95)) * ts, a >= 1 && a <= 500));
        } else {
          list.add(new Reference("Towler & Sinnott", (28000 + 54 * Math.pow(a, 1.2)) * fp * ts, a >= 10
              && a <= 1000));
          double ln = Math.log(ft2);
          list.add(new Reference("Seider et al.", Math.exp(11.551 - 0.9186 * ln + 0.0979 * ln * ln) * fp * sd,
              ft2 >= 150 && ft2 <= 12000));
        }
        break;
      }
      case COMPRESSOR: {
        double shaft = item.powerKw;
        double driver = Double.isNaN(item.driverRatingKw) ? shaft : item.driverRatingKw;
        if (Double.isNaN(shaft) || shaft <= 0) {
          break;
        }
        boolean reciprocating = item.equipmentType.contains("reciprocating");
        double hp = shaft * 1.34102;
        double towler = reciprocating ? 260000 + 2700 * Math.pow(driver, 0.75) : 580000 + 20000 * Math.pow(driver, 0.6);
        boolean towlerIn = reciprocating ? driver >= 93 && driver <= 16800 : driver >= 75 && driver <= 30000;
        towler += towlerMotor(driver);
        towlerIn &= driver <= 2500;
        double seider = reciprocating ? Math.exp(4.6762 + 1.23 * Math.log(hp)) : Math.exp(9.1553 + 0.63 * Math.log(hp));
        boolean seiderIn = reciprocating ? hp >= 100 && hp <= 20000 : hp >= 200 && hp <= 30000;
        list.add(new Reference("Towler & Sinnott", towler * ts, towlerIn));
        list.add(new Reference("Seider et al.", seider * sd, seiderIn));
        break;
      }
      case PUMP: {
        double q = item.pumpFlowM3h;
        double head = item.pumpHeadM;
        double driver = item.driverRatingKw;
        if (Double.isNaN(q) || q <= 0 || Double.isNaN(head) || head <= 0 || Double.isNaN(driver)) {
          break;
        }
        double ls = q / 3.6;
        double towler = (8000 + 240 * Math.pow(ls, 0.9)) * API_610_FACTOR + towlerMotor(driver);
        // Single-stage correlation by flow only: out of range above about 150 m head (multistage pumps).
        list.add(new Reference("Towler & Sinnott", towler * ts, ls >= 0.2 && ls <= 126 && driver <= 2500
            && head <= 150));
        double gpm = q * 4.40287;
        double ft = head * 3.28084;
        double s = gpm * Math.sqrt(ft);
        double ln = Math.log(s);
        double k1 = ft <= 400 ? 12.1656 : 14.3517;
        double pump = Math.exp(k1 - 1.1448 * ln + 0.0862 * ln * ln) * API_610_FACTOR;
        double hp = driver * 1.34102;
        double l = Math.log(hp);
        double motorK1 = hp <= 250 ? 6.2697 : 5.9332;
        double motor = Math.exp(motorK1 + 0.16829 * l - 0.110056 * l * l + 0.071413 * l * l * l
            - 0.0063788 * l * l * l * l);
        list.add(new Reference("Seider et al.", (pump + motor) * sd, s >= 400 && s <= 100000 && hp <= 700));
        break;
      }
      default:
        break;
    }
    return list;
  }

  /**
   * Returns the Turton pressure factor of a process vessel: Fp = ((P + 1) D / (2 (850 - 0.6 (P + 1))) + 0.00315) /
   * 0.0063, with P in barg and D in m (ASME VIII, 944 bar allowable stress, 90% weld efficiency, 6.3 mm minimum wall
   * and 3.2 mm corrosion allowance); not below 1, and 1.25 below -0.5 barg.
   *
   * @param designPressureBarg design pressure in barg
   * @param diameterM inside diameter in m
   * @return pressure factor
   */
  public static double turtonVesselPressureFactor(double designPressureBarg, double diameterM) {
    return neqsim.process.costestimation.CostEstimationCalculator.getVesselPressureFactor(designPressureBarg,
        diameterM);
  }

  /**
   * Returns the Towler and Sinnott material factor of a material relative to carbon steel (Table 7.4); 22Cr duplex
   * uses the 321 stainless steel factor as a proxy.
   *
   * @param material material text
   * @return material factor
   */
  public static double towlerMaterialFactor(String material) {
    String m = material == null ? "" : material.toLowerCase(Locale.ROOT);
    if (m.contains("duplex") || m.contains("321")) {
      return 1.5;
    }
    if (m.contains("hastelloy")) {
      return 1.55;
    }
    if (m.contains("monel")) {
      return 1.65;
    }
    if (m.contains("inconel") || m.contains("nickel")) {
      return 1.7;
    }
    if (m.contains("ss") || m.contains("stainless") || m.contains("304") || m.contains("316")) {
      return m.startsWith("cs") ? 1.0 : 1.3;
    }
    return 1.0;
  }

  /**
   * Returns the Towler and Sinnott installation factor of fluid-processing plant: ISBL direct cost = C [(1 + fp) fm +
   * fer + fi + fel + fc + fs + fl] with fer 0.3 (erection), fp 0.8 (piping), fi 0.3 (instruments and control), fel 0.2
   * (electrical), fc 0.3 (civil), fs 0.2 (structures and buildings), fl 0.1 (lagging and paint).
   *
   * @param fm material factor
   * @return installed direct cost per unit carbon-steel purchased cost
   */
  public static double towlerInstallationFactor(double fm) {
    return (1.0 + 0.8) * fm + 0.3 + 0.3 + 0.2 + 0.3 + 0.2 + 0.1;
  }

  /**
   * Returns the Towler and Sinnott explosion-proof motor cost (January 2010).
   *
   * @param kw motor rating in kW
   * @return cost in USD (2010)
   */
  static double towlerMotor(double kw) {
    return Math.max(0, -1100 + 2100 * Math.pow(kw, 0.6));
  }

  /**
   * Returns the Seider shell-side pressure factor of shell-and-tube exchangers, Fp = 0.9803 + 0.018 (P/100) + 0.0017
   * (P/100)^2 with P in psig, not below 1.
   *
   * @param designPressureBarg design pressure in barg
   * @return pressure factor
   */
  static double seiderPressureFactor(double designPressureBarg) {
    if (Double.isNaN(designPressureBarg)) {
      return 1.0;
    }
    double p = designPressureBarg * 14.5038 / 100.0;
    return Math.max(1.0, 0.9803 + 0.018 * p + 0.0017 * p * p);
  }

  /**
   * Returns the median of the in-range references and the NeqSim value, or of all values when no reference is in
   * range. References below the fabrication cost floor are always left out.
   *
   * @param neqsim NeqSim cost on the same basis
   * @param references references
   * @return median cost
   */
  static double median(double neqsim, List<Reference> references) {
    List<Double> values = new ArrayList<Double>();
    if (!Double.isNaN(neqsim) && neqsim > 0) {
      values.add(neqsim);
    }
    boolean anyInRange = false;
    for (Reference r : references) {
      anyInRange |= r.inRange && !r.belowFloor;
    }
    for (Reference r : references) {
      if (!r.belowFloor && (r.inRange || !anyInRange) && r.cost > 0 && !Double.isNaN(r.cost)) {
        values.add(r.cost);
      }
    }
    if (values.isEmpty()) {
      return Double.NaN;
    }
    Collections.sort(values);
    int n = values.size();
    return n % 2 == 1 ? values.get(n / 2) : 0.5 * (values.get(n / 2 - 1) + values.get(n / 2));
  }

  /**
   * Returns a short text of the references.
   *
   * @param references references
   * @param scale factor to the list currency and location
   * @return text, for example "Towler & Sinnott 120 000; Seider et al. 95 000 (extrapolated)"
   */
  static String describe(List<Reference> references, double scale) {
    List<String> parts = new ArrayList<String>();
    for (Reference r : references) {
      parts.add(String.format(Locale.ROOT, "%s %,.0f%s%s", r.method, r.cost * scale, r.inRange ? ""
          : " (extrapolated)", r.belowFloor ? " (below fabrication floor)" : ""));
    }
    return EquipmentList.join(parts, "; ");
  }
}
