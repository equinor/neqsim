package neqsim.process.safety.overpressure;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoublePredicate;
import neqsim.process.safety.vibration.AcousticInducedVibrationScreening;

/**
 * Maximum relief rate of a group of pressure safety valves (PSVs) into a flare network, limited by acoustic-induced
 * vibration (AIV), Mach number and back pressure.
 *
 * <p>
 * The flare hydraulics (back pressure at each PSV outlet, Mach number on the flow path, back pressure relative to the
 * allowable) are supplied as data at a few PSV rates, normally from a flare network solver (UniSim Flare, Flarenet or a
 * NeqSim pipe network). The rate is expressed as a factor on a base rate per PSV. This class then:
 * </p>
 * <ul>
 * <li>evaluates the AIV margin along every route from each source to the flare tip with the TR1951 v7.03 section 7
 * equations: source sound power level (equation a), attenuation 0.06 L/Di (equation b), energy sum of all sources that
 * share a pipe (equation d) and the acceptance level 173.6 - 0.125 Di/t with an optional +5 dB PSV credit (equation
 * e);</li>
 * <li>fits the back pressure of each relieving source with a quadratic in the rate factor, so the AIV margin can be
 * evaluated below or above the range where the network solver converges;</li>
 * <li>finds the rate factor at which the AIV margin is 0 dB, the Mach utilisation is 1 (linear interpolation of the
 * data) and the back-pressure utilisation is 1 (quadratic fit), and reports the governing (lowest) one.</li>
 * </ul>
 *
 * <p>
 * Fixed sources (for example control valves that relieve at a constant rate in the same scenario) contribute a constant
 * sound power level to the pipes on their routes.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class PsvFlareRateLimit implements Serializable {

  private static final long serialVersionUID = 1L;

  /** Largest ratio of back pressure to upstream pressure used in the sound power equation. */
  private static final double MAX_PRESSURE_RATIO = 0.999;
  /** Bound the work for nearly tangent AIV curves whose interval bounds cannot be resolved. */
  private static final int MAX_AIV_INTERVALS = 16384;

  private final String name;
  private final double baseRateKgPerH;
  private final List<Source> sources = new ArrayList<Source>();
  private final Map<String, double[][]> extraLimits = new LinkedHashMap<String, double[][]>();
  private double[] machFactors;
  private double[] machUtilisation;
  private double[] backPressureFactors;
  private double[] backPressureUtilisation;

  /**
   * Creates a rate-limit study.
   *
   * @param name study name
   * @param baseRateKgPerH base relief rate per relieving source, kg/h (rate factor 1.0)
   * @throws IllegalArgumentException if the base rate is not positive
   */
  public PsvFlareRateLimit(String name, double baseRateKgPerH) {
    if (!Double.isFinite(baseRateKgPerH) || baseRateKgPerH <= 0.0) {
      throw new IllegalArgumentException("baseRateKgPerH must be positive");
    }
    this.name = name;
    this.baseRateKgPerH = baseRateKgPerH;
  }

  /**
   * Adds a relieving source (a PSV) whose mass flow is the rate factor times the base rate.
   *
   * @param sourceName source tag
   * @param upstreamPressureBara pressure upstream of the let-down (PSV inlet), bara
   * @param temperatureK relieving temperature, K
   * @param molecularWeight gas molecular weight, g/mol
   * @param route pipes from the source to the flare tip, in flow order
   * @return the source, so its back pressure can be set
   * @throws IllegalArgumentException if an input is not positive or the route is empty
   */
  public Source addRelievingSource(String sourceName, double upstreamPressureBara, double temperatureK,
      double molecularWeight, List<RouteSegment> route) {
    if (!Double.isFinite(upstreamPressureBara) || !Double.isFinite(temperatureK) || !Double.isFinite(molecularWeight)
        || upstreamPressureBara <= 0.0 || temperatureK <= 0.0 || molecularWeight <= 0.0) {
      throw new IllegalArgumentException("pressure, temperature and molecular weight must be positive");
    }
    Source s = new Source(sourceName, route, true);
    s.upstreamPressureBara = upstreamPressureBara;
    s.temperatureK = temperatureK;
    s.molecularWeight = molecularWeight;
    sources.add(s);
    return s;
  }

  /**
   * Adds a source with a constant sound power level (for example a control valve relieving at a fixed rate).
   *
   * @param sourceName source tag
   * @param soundPowerLevelDb sound power level at the source, dB
   * @param route pipes from the source to the flare tip, in flow order
   * @return the source
   * @throws IllegalArgumentException if the route is empty
   */
  public Source addFixedSource(String sourceName, double soundPowerLevelDb, List<RouteSegment> route) {
    if (!Double.isFinite(soundPowerLevelDb)) {
      throw new IllegalArgumentException("fixed sound power level must be finite");
    }
    Source s = new Source(sourceName, route, false);
    s.fixedPwlDb = soundPowerLevelDb;
    sources.add(s);
    return s;
  }

  /**
   * Sets the Mach utilisation (maximum Mach on the flow path divided by its limit) at several rate factors.
   *
   * @param factors rate factors, ascending
   * @param utilisation Mach utilisation at each factor
   * @throws IllegalArgumentException if the arrays differ in length or have fewer than two points
   */
  public void setMachData(double[] factors, double[] utilisation) {
    checkData(factors, utilisation, 2);
    this.machFactors = factors.clone();
    this.machUtilisation = utilisation.clone();
  }

  /**
   * Sets the back-pressure utilisation (largest back pressure divided by its allowable) at several rate factors.
   *
   * @param factors rate factors
   * @param utilisation back-pressure utilisation at each factor
   * @throws IllegalArgumentException if the arrays differ in length or have fewer than three points
   */
  public void setBackPressureData(double[] factors, double[] utilisation) {
    checkData(factors, utilisation, 3);
    this.backPressureFactors = factors.clone();
    this.backPressureUtilisation = utilisation.clone();
  }

  /**
   * Sound power level minus acceptance level in the worst pipe at a rate factor.
   *
   * @param factor rate factor on the base rate
   * @param pressureReliefCredit true to apply the +5 dB PSV credit of TR1951 section 7.3
   * @return margin, dB (positive means the acceptance level is exceeded)
   */
  public double aivMargin(double factor, boolean pressureReliefCredit) {
    return worstSegment(factor, pressureReliefCredit).marginDb;
  }

  /**
   * Name of the pipe with the smallest AIV margin at a rate factor.
   *
   * @param factor rate factor on the base rate
   * @param pressureReliefCredit true to apply the +5 dB PSV credit
   * @return pipe name
   */
  public String worstAivSegment(double factor, boolean pressureReliefCredit) {
    return worstSegment(factor, pressureReliefCredit).segment.getName();
  }

  /**
   * AIV result per pipe at a rate factor, worst first.
   *
   * @param factor rate factor on the base rate
   * @param pressureReliefCredit true to apply the +5 dB PSV credit
   * @return list of maps with keys segment, pwl_dB, acceptance_dB, margin_dB and sources
   */
  public List<Map<String, Object>> aivBySegment(double factor, boolean pressureReliefCredit) {
    List<SegmentMargin> list = segmentMargins(factor, factor, pressureReliefCredit);
    List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
    for (SegmentMargin m : list) {
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("segment", m.segment.getName());
      row.put("pwl_dB", m.pwlDb);
      row.put("acceptance_dB", m.acceptanceDb);
      row.put("margin_dB", m.marginDb);
      row.put("sources", m.sourceCount);
      out.add(row);
    }
    return out;
  }

  /**
   * Rate factor at which the AIV margin in the worst pipe reaches 0 dB.
   *
   * @param pressureReliefCredit true to apply the +5 dB PSV credit
   * @param lowFactor lower end of the search interval
   * @param highFactor upper end of the search interval
   * @return rate factor, or NaN if the margin does not cross 0 dB in the interval
   */
  public double aivLimitFactor(boolean pressureReliefCredit, double lowFactor, double highFactor) {
    checkInterval(lowFactor, highFactor);
    if (!passesMargin(aivMargin(lowFactor, pressureReliefCredit))) {
      return lowFactor;
    }
    return firstAivFailure(pressureReliefCredit, lowFactor, highFactor, 0, new int[1]);
  }

  /**
   * Rate factor at which the Mach utilisation reaches 1, by linear interpolation of the supplied data.
   *
   * @return rate factor, or NaN if no Mach data is set or the data does not cross 1
   */
  public double machLimitFactor() {
    if (machFactors == null) {
      return Double.NaN;
    }
    return firstCrossing(machFactors, machUtilisation, 1.0);
  }

  /**
   * Rate factor at which the back-pressure utilisation reaches 1, from a quadratic fit of the supplied data.
   *
   * @return rate factor, or NaN if no data is set or the fit does not reach 1 within ten times the largest factor
   */
  public double backPressureLimitFactor() {
    if (backPressureFactors == null) {
      return Double.NaN;
    }
    return quadraticLimit(0.0, 10.0 * max(backPressureFactors));
  }

  /**
   * Adds a further acceptance criterion as a utilisation (value divided by its limit) at several rate factors, for
   * example the Mach number of tail pipes, sub-headers, main headers or the flare tip, or rho v^2. The utilisation is
   * interpolated linearly between the factors and extrapolated linearly from the two end points.
   *
   * @param criterion criterion name used in the results
   * @param factors rate factors, ascending
   * @param utilisation utilisation at each factor (1.0 = at the limit)
   * @throws IllegalArgumentException for a reserved or duplicate name, nonfinite values or invalid interpolation knots
   */
  public void addUtilisationLimit(String criterion, double[] factors, double[] utilisation) {
    if (criterion == null || criterion.trim().isEmpty()) {
      throw new IllegalArgumentException("criterion name must be given");
    }
    if ("aiv".equals(criterion) || "mach".equals(criterion) || "backPressure".equals(criterion)
        || "governing".equals(criterion) || "accepted".equals(criterion) || "none".equals(criterion)
        || extraLimits.containsKey(criterion)) {
      throw new IllegalArgumentException("criterion name must be unique and distinct from built-in result names");
    }
    checkData(factors, utilisation, 2);
    extraLimits.put(criterion, new double[][] {factors.clone(), utilisation.clone()});
  }

  /**
   * Utilisation of every criterion at a rate factor. AIV is expressed as the equivalent flow ratio 10^(margin/20),
   * since the sound power level rises with 20 log W, so all values compare with 1.0.
   *
   * @param factor rate factor on the base rate
   * @param pressureReliefCredit true to apply the +5 dB PSV credit for AIV
   * @return utilisation by criterion name, in insertion order (AIV, Mach, back pressure, added criteria)
   */
  public Map<String, Double> utilisation(double factor, boolean pressureReliefCredit) {
    checkInterval(factor, factor);
    Map<String, Double> out = new LinkedHashMap<String, Double>();
    if (!sources.isEmpty()) {
      out.put("aiv", Math.pow(10.0, aivMargin(factor, pressureReliefCredit) / 20.0));
    }
    if (machFactors != null) {
      out.put("mach", linear(machFactors, machUtilisation, factor));
    }
    if (backPressureFactors != null) {
      out.put("backPressure", polyval(fitQuadratic(backPressureFactors, backPressureUtilisation), factor));
    }
    for (Map.Entry<String, double[][]> e : extraLimits.entrySet()) {
      out.put(e.getKey(), linear(e.getValue()[0], e.getValue()[1], factor));
    }
    if (out.isEmpty()) {
      throw new IllegalStateException("no acceptance criteria defined");
    }
    return out;
  }

  /**
   * Whether every criterion is met at a rate factor.
   *
   * @param factor rate factor on the base rate
   * @param pressureReliefCredit true to apply the +5 dB PSV credit for AIV
   * @return true if every configured utilisation is finite and at or below 1.0
   */
  public boolean allPass(double factor, boolean pressureReliefCredit) {
    for (double u : utilisation(factor, pressureReliefCredit).values()) {
      if (!passesUtilisation(u)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Highest rate factor at which every criterion passes simultaneously, searching upward from the lower bound to the
   * first failure (so a criterion that recovers at higher rates cannot hide an earlier failure).
   *
   * @param pressureReliefCredit true to apply the +5 dB PSV credit for AIV
   * @param lowFactor lower end of the search; must pass
   * @param highFactor upper end of the search
   * @return highest accepted factor, {@code highFactor} if all criteria pass up to it, or NaN if the lower bound fails
   */
  public double maxAcceptedFactor(boolean pressureReliefCredit, double lowFactor, double highFactor) {
    return (Double) evaluate(pressureReliefCredit, lowFactor, highFactor).get("accepted_factor");
  }

  /**
   * Criteria that fail at a rate factor.
   *
   * @param factor rate factor on the base rate
   * @param pressureReliefCredit true to apply the +5 dB PSV credit for AIV
   * @return names of criteria with nonfinite utilisation or utilisation above 1.0
   */
  public List<String> failingCriteria(double factor, boolean pressureReliefCredit) {
    List<String> out = new ArrayList<String>();
    for (Map.Entry<String, Double> e : utilisation(factor, pressureReliefCredit).entrySet()) {
      if (!passesUtilisation(e.getValue())) {
        out.add(e.getKey());
      }
    }
    return out;
  }

  /**
   * Piecewise-linear interpolation with linear extrapolation from the end segments.
   *
   * @param x abscissa values, ascending
   * @param y ordinate values
   * @param at abscissa to evaluate
   * @return interpolated value
   */
  private static double linear(double[] x, double[] y, double at) {
    int i = 1;
    while (i < x.length - 1 && at > x[i]) {
      i++;
    }
    double x0 = x[i - 1];
    double x1 = x[i];
    if (at == x1) {
      return y[i];
    }
    if (at == x0) {
      return y[i - 1];
    }
    return y[i - 1] + (y[i] - y[i - 1]) * (at - x0) / (x1 - x0);
  }

  /**
   * Evaluates all limits and the governing one.
   *
   * @param pressureReliefCredit true to apply the +5 dB PSV credit for the AIV limit
   * @param lowFactor lower end of the search interval
   * @param highFactor upper end of the search interval
   * @return map with the rate factor and rate per source (kg/h) of each limit (AIV, Mach, back pressure and every added
   * criterion) within the requested interval, the governing limit and the highest continuously accepted factor
   * ({@code accepted_factor}, NaN if the lower bound already fails)
   */
  public Map<String, Object> evaluate(boolean pressureReliefCredit, double lowFactor, double highFactor) {
    checkInterval(lowFactor, highFactor);
    Map<String, Double> limits = new LinkedHashMap<String, Double>();
    limits.put("aiv", sources.isEmpty() ? Double.NaN : aivLimitFactor(pressureReliefCredit, lowFactor, highFactor));
    limits.put("mach",
        machFactors == null ? Double.NaN : linearLimit(machFactors, machUtilisation, lowFactor, highFactor));
    limits.put("backPressure", backPressureFactors == null ? Double.NaN : quadraticLimit(lowFactor, highFactor));
    for (Map.Entry<String, double[][]> e : extraLimits.entrySet()) {
      limits.put(e.getKey(), linearLimit(e.getValue()[0], e.getValue()[1], lowFactor, highFactor));
    }
    String governing = null;
    double best = Double.POSITIVE_INFINITY;
    Map<String, Object> out = new LinkedHashMap<String, Object>();
    out.put("name", name);
    out.put("baseRate_kgPerH", baseRateKgPerH);
    for (Map.Entry<String, Double> e : limits.entrySet()) {
      double f = e.getValue();
      out.put(e.getKey() + "_factor", f);
      out.put(e.getKey() + "_rate_kgPerH", Double.isNaN(f) ? Double.NaN : f * baseRateKgPerH);
      if (!Double.isNaN(f) && f < best) {
        best = f;
        governing = e.getKey();
      }
    }
    out.put("governing", governing == null ? "none" : governing);
    out.put("governing_factor", governing == null ? Double.NaN : best);
    out.put("governing_rate_kgPerH", governing == null ? Double.NaN : best * baseRateKgPerH);
    double accepted = Math.min(best, highFactor);
    if (!allPass(lowFactor, pressureReliefCredit)) {
      accepted = Double.NaN;
    }
    out.put("accepted_factor", accepted);
    out.put("accepted_rate_kgPerH", Double.isNaN(accepted) ? Double.NaN : accepted * baseRateKgPerH);
    return out;
  }

  /**
   * Pressure required upstream of the PSV inlet line for a set pressure at the PSV inlet flange: the inlet pressure
   * plus the inlet-line loss scaled with the square of the flow from a reference value.
   *
   * @param psvInletPressureBara pressure at the PSV inlet flange, bara
   * @param referenceInletLossBar inlet-line pressure loss at the reference rate, bar
   * @param rateKgPerH relief rate, kg/h
   * @param referenceRateKgPerH reference rate for the inlet loss, kg/h
   * @return pressure upstream of the inlet line, bara
   * @throws IllegalArgumentException if the reference rate is not positive
   */
  public static double requiredUpstreamPressure(double psvInletPressureBara, double referenceInletLossBar,
      double rateKgPerH, double referenceRateKgPerH) {
    if (referenceRateKgPerH <= 0.0) {
      throw new IllegalArgumentException("referenceRateKgPerH must be positive");
    }
    double r = rateKgPerH / referenceRateKgPerH;
    return psvInletPressureBara + referenceInletLossBar * r * r;
  }

  /**
   * Pressure at the PSV inlet: the relieving pressure minus the inlet-line loss scaled with the square of the flow.
   *
   * @param relievingPressureBara relieving pressure at the protected equipment, bara
   * @param referenceInletLossBar inlet-line pressure loss at the reference rate, bar
   * @param rateKgPerH relief rate, kg/h
   * @param referenceRateKgPerH reference rate for the inlet loss, kg/h
   * @return PSV inlet pressure, bara
   * @throws IllegalArgumentException if the reference rate is not positive
   */
  public static double psvInletPressure(double relievingPressureBara, double referenceInletLossBar, double rateKgPerH,
      double referenceRateKgPerH) {
    if (referenceRateKgPerH <= 0.0) {
      throw new IllegalArgumentException("referenceRateKgPerH must be positive");
    }
    double r = rateKgPerH / referenceRateKgPerH;
    return relievingPressureBara - referenceInletLossBar * r * r;
  }

  /**
   * Least-squares fit of y = c0 + c1 x + c2 x^2.
   *
   * @param x abscissa values (at least three)
   * @param y ordinate values
   * @return coefficients {c0, c1, c2}
   * @throws IllegalArgumentException if the system is singular
   */
  static double[] fitQuadratic(double[] x, double[] y) {
    double[][] a = new double[3][3];
    double[] b = new double[3];
    for (int i = 0; i < x.length; i++) {
      double[] p = {1.0, x[i], x[i] * x[i]};
      for (int r = 0; r < 3; r++) {
        b[r] += p[r] * y[i];
        for (int c = 0; c < 3; c++) {
          a[r][c] += p[r] * p[c];
        }
      }
    }
    double d = det3(a);
    if (!Double.isFinite(d) || Math.abs(d) < 1e-300) {
      throw new IllegalArgumentException("quadratic fit is singular; supply three distinct factors");
    }
    double[] out = new double[3];
    for (int k = 0; k < 3; k++) {
      double[][] m = new double[3][3];
      for (int r = 0; r < 3; r++) {
        for (int c = 0; c < 3; c++) {
          m[r][c] = c == k ? b[r] : a[r][c];
        }
      }
      out[k] = det3(m) / d;
      if (!Double.isFinite(out[k])) {
        throw new IllegalArgumentException("quadratic fit produced nonfinite coefficients");
      }
      if (!Double.isFinite(out[k])) {
        throw new IllegalArgumentException("quadratic pressure fit must have finite coefficients");
      }
    }
    return out;
  }

  /**
   * Determinant of a 3 by 3 matrix.
   *
   * @param m matrix
   * @return determinant
   */
  private static double det3(double[][] m) {
    return m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0])
        + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0]);
  }

  /**
   * Evaluates a quadratic.
   *
   * @param c coefficients {c0, c1, c2}
   * @param x abscissa
   * @return value
   */
  private static double polyval(double[] c, double x) {
    return c[0] + c[1] * x + c[2] * x * x;
  }

  /**
   * Largest element of an array.
   *
   * @param v values
   * @return maximum
   */
  private static double max(double[] v) {
    double m = Double.NEGATIVE_INFINITY;
    for (double x : v) {
      m = Math.max(m, x);
    }
    return m;
  }

  /**
   * First crossing of a level by piecewise-linear data.
   *
   * @param x abscissa values, ascending
   * @param y ordinate values
   * @param level level to cross
   * @return abscissa of the crossing, or NaN if none
   */
  private static double firstCrossing(double[] x, double[] y, double level) {
    for (int i = 1; i < x.length; i++) {
      double a = y[i - 1] - level;
      double b = y[i] - level;
      if (a * b <= 0.0 && y[i] != y[i - 1]) {
        return x[i - 1] + (level - y[i - 1]) * (x[i] - x[i - 1]) / (y[i] - y[i - 1]);
      }
    }
    return Double.NaN;
  }

  /**
   * Checks paired data arrays.
   *
   * @param x abscissa values
   * @param y ordinate values
   * @param minPoints minimum number of points
   * @throws IllegalArgumentException if the arrays are null, differ in length or are too short
   */
  private static void checkData(double[] x, double[] y, int minPoints) {
    if (x == null || y == null || x.length != y.length || x.length < minPoints) {
      throw new IllegalArgumentException("factor and value arrays must have equal length of at least " + minPoints);
    }
    for (int i = 0; i < x.length; i++) {
      if (!Double.isFinite(x[i]) || x[i] < 0.0 || !Double.isFinite(y[i])) {
        throw new IllegalArgumentException("factors must be finite and nonnegative and values must be finite");
      }
      if (i > 0 && minPoints == 2 && x[i] <= x[i - 1]) {
        throw new IllegalArgumentException("interpolation factors must be strictly increasing");
      }
    }
  }

  /**
   * Checks a nonnegative finite search interval.
   *
   * @param low lower endpoint
   * @param high upper endpoint
   */
  private static void checkInterval(double low, double high) {
    if (!Double.isFinite(low) || !Double.isFinite(high) || low < 0.0 || high < low) {
      throw new IllegalArgumentException("factor interval must be finite, nonnegative and ordered");
    }
  }

  /**
   * Computes the first boundary preceding a failing piecewise-linear interval, including extrapolation.
   *
   * @param x increasing factors
   * @param y utilisations
   * @param low lower search endpoint
   * @param high upper search endpoint
   * @return last passing factor before the first exceedance, low if it fails, or NaN if all pass
   */
  private static double linearLimit(double[] x, double[] y, double low, double high) {
    DoublePredicate passes = factor -> passesUtilisation(linear(x, y, factor));
    if (!passes.test(low)) {
      return low;
    }
    double previous = low;
    for (int i = 0; i < x.length; i++) {
      if (x[i] > low && x[i] < high) {
        if (!passesUtilisation(y[i])) {
          return lastPassing(passes, previous, x[i]);
        }
        previous = x[i];
      }
    }
    return passes.test(high) ? Double.NaN : lastPassing(passes, previous, high);
  }

  /**
   * Brackets each monotone part of the fitted pressure curve at its unique extremum.
   *
   * @param low lower search endpoint
   * @param high upper search endpoint
   * @return last passing factor before the first exceedance, low if it fails, or NaN if all pass
   */
  private double quadraticLimit(double low, double high) {
    double[] coefficients = fitQuadratic(backPressureFactors, backPressureUtilisation);
    DoublePredicate passes = factor -> passesUtilisation(polyval(coefficients, factor));
    if (!passes.test(low)) {
      return low;
    }
    if (coefficients[2] != 0.0) {
      double vertex = -0.5 * coefficients[1] / coefficients[2];
      if (vertex > low && vertex < high) {
        if (!passes.test(vertex)) {
          return lastPassing(passes, low, vertex);
        }
        low = vertex;
      }
    }
    return passes.test(high) ? Double.NaN : lastPassing(passes, low, high);
  }

  /**
   * Refines a passing-to-failing bracket on a monotone interval, retaining its passing endpoint.
   *
   * @param passes criterion to test
   * @param low passing endpoint
   * @param high failing endpoint
   * @return last passing factor
   */
  private static double lastPassing(DoublePredicate passes, double low, double high) {
    for (int i = 0; i < 100; i++) {
      double mid = low + (high - low) * 0.5;
      if (mid == low || mid == high) {
        break;
      }
      if (passes.test(mid)) {
        low = mid;
      } else {
        high = mid;
      }
    }
    return low;
  }

  /**
   * Searches AIV left to right, discarding an interval only when an upper bound passes in every segment.
   *
   * @param credit PSV credit flag
   * @param low lower passing endpoint
   * @param high upper endpoint
   * @param depth number of subdivisions on this branch
   * @param intervals single-element counter shared by the entire search
   * @return last passing factor before the first exceedance, or NaN if the interval passes
   */
  private double firstAivFailure(boolean credit, double low, double high, int depth, int[] intervals) {
    if (++intervals[0] > MAX_AIV_INTERVALS) {
      throw new ArithmeticException("Unable to establish a passing AIV bound within the search budget");
    }
    if (passesMargin(segmentMargins(low, high, credit).get(0).marginDb)) {
      return Double.NaN;
    }
    double mid = low + (high - low) * 0.5;
    if (mid == low || mid == high) {
      return passesMargin(aivMargin(high, credit)) ? Double.NaN : low;
    }
    if (depth >= 100) {
      throw new ArithmeticException("Unable to resolve first AIV exceedance at the requested factor scale");
    }
    double first = firstAivFailure(credit, low, mid, depth + 1, intervals);
    return Double.isNaN(first) ? firstAivFailure(credit, mid, high, depth + 1, intervals) : first;
  }

  /**
   * Tests a criterion utilisation, rejecting indeterminate calculations.
   *
   * @param utilisation calculated utilisation
   * @return whether the criterion passes
   */
  private static boolean passesUtilisation(double utilisation) {
    return Double.isFinite(utilisation) && utilisation <= 1.0;
  }

  /**
   * Tests an AIV margin with the same acceptance rule used for the reported utilisation.
   *
   * @param margin sound power minus acceptance level, dB
   * @return whether the margin passes
   */
  private static boolean passesMargin(double margin) {
    return passesUtilisation(Math.pow(10.0, margin / 20.0));
  }

  /**
   * Worst pipe at a rate factor.
   *
   * @param factor rate factor
   * @param credit PSV credit flag
   * @return worst segment margin
   * @throws IllegalStateException if no source has been added
   */
  private SegmentMargin worstSegment(double factor, boolean credit) {
    List<SegmentMargin> list = segmentMargins(factor, factor, credit);
    if (list.isEmpty()) {
      throw new IllegalStateException("no sources defined");
    }
    return list.get(0);
  }

  /**
   * AIV margin bounds of every pipe, worst first. Equal endpoints give the actual margin.
   *
   * @param lowFactor lower rate factor
   * @param highFactor upper rate factor
   * @param credit PSV credit flag
   * @return margins
   */
  private List<SegmentMargin> segmentMargins(double lowFactor, double highFactor, boolean credit) {
    Map<RouteSegment, List<Double>> contributions = new LinkedHashMap<RouteSegment, List<Double>>();
    for (Source s : sources) {
      double pwl = s.soundPowerBound(lowFactor, highFactor, baseRateKgPerH);
      double att = 0.0;
      for (RouteSegment seg : s.route) {
        List<Double> l = contributions.get(seg);
        if (l == null) {
          l = new ArrayList<Double>();
          contributions.put(seg, l);
        }
        l.add(pwl - att);
        att += AcousticInducedVibrationScreening.attenuationTr1951(seg.getLengthM() * 1000.0,
            seg.getInsideDiameterMm());
      }
    }
    List<SegmentMargin> out = new ArrayList<SegmentMargin>();
    for (Map.Entry<RouteSegment, List<Double>> e : contributions.entrySet()) {
      double[] arr = new double[e.getValue().size()];
      for (int i = 0; i < arr.length; i++) {
        arr[i] = e.getValue().get(i);
      }
      RouteSegment seg = e.getKey();
      SegmentMargin m = new SegmentMargin();
      m.segment = seg;
      m.pwlDb = AcousticInducedVibrationScreening.sumPwlTr1951(arr);
      m.acceptanceDb = AcousticInducedVibrationScreening.acceptanceLevelTr1951(seg.getInsideDiameterMm(),
          seg.getWallThicknessMm(), credit);
      m.marginDb = m.pwlDb - m.acceptanceDb;
      m.sourceCount = arr.length;
      out.add(m);
    }
    Collections.sort(out, (x, y) -> Double.compare(y.marginDb, x.marginDb));
    return out;
  }

  /**
   * Gets the study name.
   *
   * @return name
   */
  public String getName() {
    return name;
  }

  /**
   * Gets the base rate per relieving source.
   *
   * @return base rate, kg/h
   */
  public double getBaseRateKgPerH() {
    return baseRateKgPerH;
  }

  /**
   * Margin of one pipe.
   *
   * @author ESOL
   * @version 1.0
   */
  private static final class SegmentMargin {
    private RouteSegment segment;
    private double pwlDb;
    private double acceptanceDb;
    private double marginDb;
    private int sourceCount;
  }

  /**
   * A pipe on a relief route. Pipes shared by several routes must be the same object so their sound power levels add.
   *
   * @author ESOL
   * @version 1.0
   */
  public static final class RouteSegment implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String name;
    private final double insideDiameterMm;
    private final double wallThicknessMm;
    private final double lengthM;

    /**
     * Creates a route segment.
     *
     * @param name pipe tag
     * @param insideDiameterMm inside diameter, mm
     * @param wallThicknessMm wall thickness, mm
     * @param lengthM length, m
     * @throws IllegalArgumentException if a dimension is not positive or the length is negative
     */
    public RouteSegment(String name, double insideDiameterMm, double wallThicknessMm, double lengthM) {
      if (!Double.isFinite(insideDiameterMm) || !Double.isFinite(wallThicknessMm) || !Double.isFinite(lengthM)
          || insideDiameterMm <= 0.0 || wallThicknessMm <= 0.0 || lengthM < 0.0) {
        throw new IllegalArgumentException("diameter and wall thickness must be positive and length non-negative");
      }
      this.name = name;
      this.insideDiameterMm = insideDiameterMm;
      this.wallThicknessMm = wallThicknessMm;
      this.lengthM = lengthM;
    }

    /**
     * Gets the pipe tag.
     *
     * @return name
     */
    public String getName() {
      return name;
    }

    /**
     * Gets the inside diameter.
     *
     * @return inside diameter, mm
     */
    public double getInsideDiameterMm() {
      return insideDiameterMm;
    }

    /**
     * Gets the wall thickness.
     *
     * @return wall thickness, mm
     */
    public double getWallThicknessMm() {
      return wallThicknessMm;
    }

    /**
     * Gets the length.
     *
     * @return length, m
     */
    public double getLengthM() {
      return lengthM;
    }
  }

  /**
   * A sound source on the flare network.
   *
   * @author ESOL
   * @version 1.0
   */
  public static final class Source implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String name;
    private final List<RouteSegment> route;
    private final boolean scaled;
    private double upstreamPressureBara;
    private double temperatureK;
    private double molecularWeight;
    private double fixedPwlDb;
    private double[] backPressureFit;

    /**
     * Creates a source.
     *
     * @param name source tag
     * @param route pipes from the source to the flare tip
     * @param scaled true if the mass flow scales with the rate factor
     * @throws IllegalArgumentException if the route is empty
     */
    private Source(String name, List<RouteSegment> route, boolean scaled) {
      if (route == null || route.isEmpty()) {
        throw new IllegalArgumentException("route must contain at least one segment");
      }
      this.name = name;
      this.route = new ArrayList<RouteSegment>(route);
      this.scaled = scaled;
    }

    /**
     * Sets a constant back pressure at the source outlet.
     *
     * @param backPressureBara back pressure, bara
     * @return this source
     */
    public Source setBackPressure(double backPressureBara) {
      if (!Double.isFinite(backPressureBara)) {
        throw new IllegalArgumentException("back pressure must be finite");
      }
      this.backPressureFit = new double[] {backPressureBara, 0.0, 0.0};
      return this;
    }

    /**
     * Sets the back pressure at the source outlet from data at several rate factors (quadratic fit).
     *
     * @param factors rate factors (at least three distinct values)
     * @param backPressureBara back pressure at each factor, bara
     * @return this source
     * @throws IllegalArgumentException if fewer than three points are given
     */
    public Source setBackPressureData(double[] factors, double[] backPressureBara) {
      checkData(factors, backPressureBara, 3);
      this.backPressureFit = fitQuadratic(factors, backPressureBara);
      return this;
    }

    /**
     * Back pressure at the source outlet at a rate factor.
     *
     * @param factor rate factor
     * @return back pressure, bara
     * @throws IllegalStateException if no back pressure has been set for a relieving source
     */
    public double backPressure(double factor) {
      if (backPressureFit == null) {
        throw new IllegalStateException("back pressure not set for source " + name);
      }
      return polyval(backPressureFit, factor);
    }

    /**
     * Bounds source sound power using the largest flow and lowest fitted back pressure on an interval.
     *
     * @param lowFactor lower rate factor
     * @param highFactor upper rate factor
     * @param baseRateKgPerH base rate, kg/h
     * @return sound power level, dB
     */
    private double soundPowerBound(double lowFactor, double highFactor, double baseRateKgPerH) {
      if (!scaled) {
        return fixedPwlDb;
      }
      double minimumPressure = backPressure(lowFactor);
      if (lowFactor < highFactor) {
        minimumPressure = Math.min(minimumPressure, backPressure(highFactor));
        if (backPressureFit[2] > 0.0) {
          double vertex = -0.5 * backPressureFit[1] / backPressureFit[2];
          if (vertex > lowFactor && vertex < highFactor) {
            minimumPressure = Math.min(minimumPressure, backPressure(vertex));
          }
        }
      }
      double p2 = Math.min(Math.max(minimumPressure, 0.0), MAX_PRESSURE_RATIO * upstreamPressureBara);
      double w = Math.max(highFactor, 1e-9) * baseRateKgPerH / 3600.0;
      return AcousticInducedVibrationScreening.pwlTr1951(w, upstreamPressureBara, p2, temperatureK, molecularWeight);
    }

    /**
     * Gets the source tag.
     *
     * @return name
     */
    public String getName() {
      return name;
    }
  }
}
