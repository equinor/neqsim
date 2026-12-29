package neqsim.process.equipment.reservoir;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.math3.stat.regression.SimpleRegression;

/**
 * Inflow performance relationships (IPR) for oil and gas wells.
 *
 * <p>
 * Evaluate rate from pressure or pressure from rate. When attaching a relationship through
 * {@link WellFlow#setInflowPerformance(InflowPerformance)}, use a stock-tank liquid rate basis.
 * </p>
 *
 * <h2>Models</h2>
 * <table>
 * <caption>Inflow performance relationships implemented by this class</caption>
 * <tr>
 * <th>Model</th>
 * <th>Relationship</th>
 * <th>Use when</th>
 * </tr>
 * <tr>
 * <td>LINEAR</td>
 * <td>q = J (Pr - Pwf)</td>
 * <td>the whole drainage area stays above the bubble point</td>
 * </tr>
 * <tr>
 * <td>VOGEL</td>
 * <td>q / qmax = 1 - 0.2 (Pwf/Pr) - 0.8 (Pwf/Pr)&sup2;, qmax = J Pr / 1.8</td>
 * <td>the reservoir is at or below the bubble point</td>
 * </tr>
 * <tr>
 * <td>COMPOSITE</td>
 * <td>linear above the bubble point, Vogel below it</td>
 * <td>an undersaturated reservoir produced at a drawdown that takes the sandface into two-phase flow - the common case,
 * and the one a linear model flatters</td>
 * </tr>
 * <tr>
 * <td>JOSHI_HORIZONTAL</td>
 * <td>composite, with J computed from rock and geometry</td>
 * <td>a horizontal drain whose productivity should follow from permeability, net pay and drain length rather than being
 * assumed</td>
 * </tr>
 * <tr>
 * <td>BACKPRESSURE</td>
 * <td>q = C (Pr&sup2; - Pwf&sup2;)^n</td>
 * <td>gas deliverability described by a back-pressure test</td>
 * </tr>
 * </table>
 *
 * <h2>Units</h2>
 * <p>
 * Rates are stock-tank liquid Sm3/day (or the rate basis of C for back-pressure inflow), pressures are bara and the
 * productivity index is Sm3/(day&middot;bar). The Darcy productivity helpers additionally take permeability in mD,
 * lengths in m and viscosity in cP.
 * </p>
 *
 * <h2>Usage</h2>
 *
 * <pre>{@code
 * // An undersaturated reservoir 3.7 bar above its bubble point.
 * InflowPerformance ipr = InflowPerformance.composite(200.0, 70.68, 66.94);
 *
 * double pwf = ipr.bottomHolePressure(2500.0); // bara required for 2500 Sm3/day
 * double rate = ipr.rate(55.0); // Sm3/day at 55 bara
 * double aof = ipr.absoluteOpenFlow(); // Sm3/day at zero bottom-hole pressure
 * }</pre>
 *
 * <p>
 * A horizontal drain whose productivity index is derived rather than assumed:
 * </p>
 *
 * <pre>{@code
 * InflowPerformance horizontal = InflowPerformance.joshiHorizontal(2000.0, // permeability, mD
 *     45.0, // net pay, m
 *     1500.0, // drain length, m
 *     800.0, // drainage radius, m
 *     0.108, // wellbore radius, m
 *     3.0, // oil viscosity, cP
 *     1.1224, // formation volume factor
 *     0.3, // kv / kh
 *     2.0, // skin
 *     70.68, // reservoir pressure, bara
 *     66.94); // bubble point pressure, bara
 * }</pre>
 *
 * @author asmund
 * @version $Id: $Id
 * @see WellFlow
 * @see TubingPerformance
 */
public class InflowPerformance implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Radial Darcy productivity constant giving Sm3/(day&middot;bar) from mD, m and cP. Equivalent to the familiar
   * field-unit constant 0.00708 with the net pay in feet.
   */
  public static final double DARCY_PI_CONSTANT = 0.053577;

  /** Inflow performance relationship types. */
  public enum Model {
    /** Straight-line inflow, valid above the bubble point only. */
    LINEAR,
    /** Vogel's saturated-oil curve. */
    VOGEL,
    /** Linear above the bubble point, Vogel below it. */
    COMPOSITE,
    /** Composite inflow with a Joshi horizontal-well productivity index. */
    JOSHI_HORIZONTAL,
    /** Rawlins-Schellhardt (Fetkovich) gas-well deliverability. */
    BACKPRESSURE
  }

  /** Selected inflow relationship. */
  private Model model = Model.COMPOSITE;
  /** Productivity index, Sm3/(day.bar). */
  private double productivityIndex = 0.0;
  /** Average reservoir pressure, bara. */
  private double reservoirPressure = 0.0;
  /** Bubble point pressure, bara. */
  private double bubblePointPressure = 0.0;
  /** Inputs used when the productivity index came from the Joshi solution, may be null. */
  private double[] joshiInputs = null;
  /** Flow coefficient in the selected rate units per bar^(2n). */
  private double backPressureCoefficient;
  /** Dimensionless back-pressure exponent. */
  private double backPressureExponent;

  /**
   * Constructor for InflowPerformance.
   *
   * @param model productivity-index model; for gas deliverability use {@link #backPressure(double, double, double)}
   * @param productivityIndex productivity index in Sm3/(day.bar), must be greater than zero
   * @param reservoirPressure average reservoir pressure in bara, must be greater than zero
   * @param bubblePointPressure bubble point pressure in bara, zero or greater; ignored by {@link Model#LINEAR} and
   * {@link Model#VOGEL}
   * @throws IllegalArgumentException for a back-pressure model or a nonpositive index or pressure
   */
  public InflowPerformance(Model model, double productivityIndex, double reservoirPressure,
      double bubblePointPressure) {
    if (model == Model.BACKPRESSURE) {
      throw new IllegalArgumentException("use backPressure(C, n, reservoirPressure) for gas deliverability");
    }
    if (productivityIndex <= 0.0) {
      throw new IllegalArgumentException("productivity index must be greater than zero, got " + productivityIndex);
    }
    if (reservoirPressure <= 0.0) {
      throw new IllegalArgumentException("reservoir pressure must be greater than zero, got " + reservoirPressure);
    }
    this.model = model;
    this.productivityIndex = productivityIndex;
    this.reservoirPressure = reservoirPressure;
    this.bubblePointPressure = Math.max(bubblePointPressure, 0.0);
  }

  /**
   * Construct a gas-well relationship without a liquid productivity index.
   *
   * @param coefficient flow coefficient in rate units per bar^(2n)
   * @param exponent dimensionless exponent
   * @param reservoirPressure reservoir pressure in bara
   */
  private InflowPerformance(double coefficient, double exponent, double reservoirPressure) {
    model = Model.BACKPRESSURE;
    backPressureCoefficient = coefficient;
    backPressureExponent = exponent;
    this.reservoirPressure = reservoirPressure;
  }

  /**
   * Create a gas-well back-pressure relationship. C defines the rate basis, for example gas Sm3/day. For
   * FlowlineWellGroup use total liquid Sm3/day: C_liq = C_gas / (GOR * (1 - waterCut)) with positive gas/oil ratio and
   * fractional water cut below one. No conversion is performed here.
   *
   * @param coefficient positive C in rate units per bar^(2n)
   * @param exponent positive dimensionless n, typically 0.5 to 1
   * @param reservoirPressure average reservoir pressure in bara
   * @return a back-pressure relationship
   * @throws IllegalArgumentException if any argument is nonpositive or nonfinite
   */
  public static InflowPerformance backPressure(double coefficient, double exponent, double reservoirPressure) {
    if (!Double.isFinite(reservoirPressure) || reservoirPressure <= 0.0) {
      throw new IllegalArgumentException("reservoir pressure must be positive and finite");
    }
    if (!Double.isFinite(coefficient) || coefficient <= 0.0 || !Double.isFinite(exponent) || exponent <= 0.0) {
      throw new IllegalArgumentException("back-pressure coefficient and exponent must be positive and finite");
    }
    return new InflowPerformance(coefficient, exponent, reservoirPressure);
  }

  /**
   * Fit C and n by least squares of log(rate) against log(Pr squared minus Pwf squared) at one reservoir pressure. Each
   * test has equal weight in log space.
   *
   * @param reservoirPressure average reservoir pressure in bara
   * @param bottomHolePressures two or more nonnegative flowing pressures in bara below reservoir pressure
   * @param rates corresponding positive rates on a single basis
   * @return fitted relationship in the supplied rate units
   * @throws IllegalArgumentException for invalid data, no drawdown variation or a nonphysical fit
   */
  public static InflowPerformance fitBackPressure(double reservoirPressure, double[] bottomHolePressures,
      double[] rates) {
    if (bottomHolePressures == null || rates == null || rates.length < 2
        || bottomHolePressures.length != rates.length) {
      throw new IllegalArgumentException("back-pressure fit requires at least two paired pressures and rates");
    }
    SimpleRegression regression = new SimpleRegression();
    for (int i = 0; i < rates.length; i++) {
      double pwf = bottomHolePressures[i];
      if (!Double.isFinite(pwf) || pwf < 0.0 || pwf >= reservoirPressure || !Double.isFinite(rates[i])
          || rates[i] <= 0.0) {
        throw new IllegalArgumentException("invalid flowing pressure or rate at test index " + i);
      }
      regression.addData(Math.log((reservoirPressure - pwf) * (reservoirPressure + pwf)), Math.log(rates[i]));
    }
    if (!Double.isFinite(regression.getSlope())) {
      throw new IllegalArgumentException(
          "back-pressure fit requires distinct drawdowns at a finite reservoir pressure");
    }
    return backPressure(Math.exp(regression.getIntercept()), regression.getSlope(), reservoirPressure);
  }

  /**
   * Copy the current relationship for independent calibration or depletion.
   *
   * @return a separate inflow with the same model, coefficients, pressures and optional Joshi inputs
   */
  public InflowPerformance copy() {
    InflowPerformance result = model == Model.BACKPRESSURE
        ? backPressure(backPressureCoefficient, backPressureExponent, reservoirPressure)
        : new InflowPerformance(model, productivityIndex, reservoirPressure, bubblePointPressure);
    result.bubblePointPressure = bubblePointPressure;
    result.joshiInputs = getJoshiInputs();
    return result;
  }

  /**
   * Create a straight-line inflow relationship.
   *
   * @param productivityIndex productivity index in Sm3/(day.bar), greater than zero
   * @param reservoirPressure average reservoir pressure in bara, greater than zero
   * @return a linear inflow performance object
   */
  public static InflowPerformance linear(double productivityIndex, double reservoirPressure) {
    return new InflowPerformance(Model.LINEAR, productivityIndex, reservoirPressure, 0.0);
  }

  /**
   * Create a Vogel saturated-oil inflow relationship.
   *
   * @param productivityIndex productivity index in Sm3/(day.bar) at zero drawdown, greater than zero
   * @param reservoirPressure average reservoir pressure in bara, greater than zero
   * @return a Vogel inflow performance object
   */
  public static InflowPerformance vogel(double productivityIndex, double reservoirPressure) {
    return new InflowPerformance(Model.VOGEL, productivityIndex, reservoirPressure, reservoirPressure);
  }

  /**
   * Create a composite inflow relationship: linear above the bubble point, Vogel below it.
   *
   * @param productivityIndex productivity index in Sm3/(day.bar), greater than zero
   * @param reservoirPressure average reservoir pressure in bara, greater than zero
   * @param bubblePointPressure bubble point pressure in bara, zero or greater
   * @return a composite inflow performance object
   */
  public static InflowPerformance composite(double productivityIndex, double reservoirPressure,
      double bubblePointPressure) {
    return new InflowPerformance(Model.COMPOSITE, productivityIndex, reservoirPressure, bubblePointPressure);
  }

  /**
   * Create a composite inflow relationship whose productivity index comes from Joshi's horizontal well solution rather
   * than being assumed.
   *
   * @param permeabilityMilliDarcy horizontal permeability in mD, greater than zero
   * @param netPayMetre net pay thickness in m, greater than zero
   * @param drainLengthMetre horizontal drain length in m, greater than zero
   * @param drainageRadiusMetre drainage radius in m, greater than zero
   * @param wellboreRadiusMetre wellbore radius in m, greater than zero
   * @param viscosityCentiPoise oil viscosity at reservoir conditions in cP, greater than zero
   * @param formationVolumeFactor oil formation volume factor in rm3/Sm3, greater than zero
   * @param kvOverKh ratio of vertical to horizontal permeability, greater than zero and normally between 0.01 and 1
   * @param skin completion skin, dimensionless, zero or greater for a damaged completion
   * @param reservoirPressure average reservoir pressure in bara, greater than zero
   * @param bubblePointPressure bubble point pressure in bara, zero or greater
   * @return a composite inflow performance object carrying the derived productivity index
   */
  public static InflowPerformance joshiHorizontal(double permeabilityMilliDarcy, double netPayMetre,
      double drainLengthMetre, double drainageRadiusMetre, double wellboreRadiusMetre, double viscosityCentiPoise,
      double formationVolumeFactor, double kvOverKh, double skin, double reservoirPressure,
      double bubblePointPressure) {
    double index = joshiProductivityIndex(permeabilityMilliDarcy, netPayMetre, drainLengthMetre, drainageRadiusMetre,
        wellboreRadiusMetre, viscosityCentiPoise, formationVolumeFactor, kvOverKh, skin);
    InflowPerformance inflow = new InflowPerformance(Model.JOSHI_HORIZONTAL, index, reservoirPressure,
        bubblePointPressure);
    inflow.joshiInputs = new double[] {permeabilityMilliDarcy, netPayMetre, drainLengthMetre, drainageRadiusMetre,
        wellboreRadiusMetre, viscosityCentiPoise, formationVolumeFactor, kvOverKh, skin};
    return inflow;
  }

  /**
   * Joshi's productivity index for a horizontal well in a bounded drainage ellipse.
   *
   * <p>
   * J = 2 &pi; k h / (&mu; B [ln((a + sqrt(a&sup2; - (L/2)&sup2;)) / (L/2)) + (&beta; h / L) ln(h / (2 rw)) + S]), with
   * a the half major axis of the drainage ellipse and &beta; = sqrt(kh/kv) the anisotropy. For a thin reservoir column
   * the vertical permeability term dominates the denominator, so kv/kh is the assumption to challenge before the drain
   * length.
   * </p>
   *
   * @param permeabilityMilliDarcy horizontal permeability in mD, greater than zero
   * @param netPayMetre net pay thickness in m, greater than zero
   * @param drainLengthMetre horizontal drain length in m, greater than zero
   * @param drainageRadiusMetre drainage radius in m, greater than zero
   * @param wellboreRadiusMetre wellbore radius in m, greater than zero
   * @param viscosityCentiPoise oil viscosity in cP, greater than zero
   * @param formationVolumeFactor oil formation volume factor in rm3/Sm3, greater than zero
   * @param kvOverKh ratio of vertical to horizontal permeability, greater than zero
   * @param skin completion skin, dimensionless
   * @return productivity index in Sm3/(day.bar)
   * @throws IllegalArgumentException if any dimension, property or permeability is not positive
   */
  public static double joshiProductivityIndex(double permeabilityMilliDarcy, double netPayMetre,
      double drainLengthMetre, double drainageRadiusMetre, double wellboreRadiusMetre, double viscosityCentiPoise,
      double formationVolumeFactor, double kvOverKh, double skin) {
    if (permeabilityMilliDarcy <= 0.0 || netPayMetre <= 0.0 || drainLengthMetre <= 0.0 || drainageRadiusMetre <= 0.0
        || wellboreRadiusMetre <= 0.0 || viscosityCentiPoise <= 0.0 || formationVolumeFactor <= 0.0
        || kvOverKh <= 0.0) {
      throw new IllegalArgumentException(
          "Joshi productivity index requires positive dimensions, properties and permeability");
    }
    double halfLength = drainLengthMetre / 2.0;
    double ratio = Math.pow(2.0 * drainageRadiusMetre / drainLengthMetre, 4.0);
    double majorAxis = halfLength * Math.sqrt(0.5 + Math.sqrt(0.25 + ratio));
    double anisotropy = Math.sqrt(1.0 / kvOverKh);
    double ellipseTerm = Math
        .log((majorAxis + Math.sqrt(Math.max(majorAxis * majorAxis - halfLength * halfLength, 0.0))) / halfLength);
    double verticalTerm = anisotropy * netPayMetre / drainLengthMetre
        * Math.log(netPayMetre / (2.0 * wellboreRadiusMetre));
    double denominator = ellipseTerm + verticalTerm + skin;
    return DARCY_PI_CONSTANT * permeabilityMilliDarcy * netPayMetre
        / (viscosityCentiPoise * formationVolumeFactor * denominator);
  }

  /**
   * Pseudo-steady-state radial Darcy productivity index for a vertical well in a closed circular drainage area.
   *
   * <p>
   * Uses the average reservoir pressure for drawdown to flowing bottomhole pressure, with denominator
   * {@code ln(re/rw) - 0.75 + skin}. The existing numerical formula is retained. For a constant-pressure outer
   * boundary, use {@link #steadyStateRadialProductivityIndex(double, double, double, double, double, double, double)}
   * instead.
   * Useful as a sanity check on an assumed productivity index: if the assumed value and this one differ by more than a
   * factor of two, one of them is describing a different well.
   * </p>
   *
   * @param permeabilityMilliDarcy permeability in mD, greater than zero
   * @param netPayMetre net pay thickness in m, greater than zero
   * @param drainageRadiusMetre drainage radius in m, greater than the wellbore radius
   * @param wellboreRadiusMetre wellbore radius in m, greater than zero
   * @param viscosityCentiPoise oil viscosity in cP, greater than zero
   * @param formationVolumeFactor oil formation volume factor in rm3/Sm3, greater than zero
   * @param skin completion skin, dimensionless
   * @return productivity index in Sm3/(day.bar)
   * @throws IllegalArgumentException if any dimension or property is not positive, or if the drainage radius is not
   * larger than the wellbore radius
   */
  public static double radialProductivityIndex(double permeabilityMilliDarcy, double netPayMetre,
      double drainageRadiusMetre, double wellboreRadiusMetre, double viscosityCentiPoise, double formationVolumeFactor,
      double skin) {
    return radialProductivityIndex(permeabilityMilliDarcy, netPayMetre, drainageRadiusMetre, wellboreRadiusMetre,
        viscosityCentiPoise, formationVolumeFactor, skin, 0.75);
  }

  /**
   * Steady-state radial Darcy productivity index for a vertical well with a constant-pressure outer boundary.
   *
   * <p>
   * Uses the pressure at the drainage radius, not the average reservoir pressure, for drawdown to flowing bottomhole
   * pressure, with denominator {@code ln(re/rw) + skin}.
   * </p>
   *
   * @param permeabilityMilliDarcy permeability in mD, greater than zero
   * @param netPayMetre net pay thickness in m, greater than zero
   * @param drainageRadiusMetre drainage radius in m, greater than the wellbore radius
   * @param wellboreRadiusMetre wellbore radius in m, greater than zero
   * @param viscosityCentiPoise oil viscosity in cP, greater than zero
   * @param formationVolumeFactor oil formation volume factor in rm3/Sm3, greater than zero
   * @param skin completion skin, dimensionless
   * @return productivity index in Sm3/(day.bar)
   * @throws IllegalArgumentException if any dimension or property is not positive, or if the drainage radius is not
   * larger than the wellbore radius
   */
  public static double steadyStateRadialProductivityIndex(double permeabilityMilliDarcy, double netPayMetre,
      double drainageRadiusMetre, double wellboreRadiusMetre, double viscosityCentiPoise, double formationVolumeFactor,
      double skin) {
    return radialProductivityIndex(permeabilityMilliDarcy, netPayMetre, drainageRadiusMetre, wellboreRadiusMetre,
        viscosityCentiPoise, formationVolumeFactor, skin, 0.0);
  }

  /**
   * Calculates the radial Darcy productivity index for the selected boundary condition.
   *
   * @param permeabilityMilliDarcy permeability in mD
   * @param netPayMetre net pay thickness in m
   * @param drainageRadiusMetre drainage radius in m
   * @param wellboreRadiusMetre wellbore radius in m
   * @param viscosityCentiPoise oil viscosity in cP
   * @param formationVolumeFactor oil formation volume factor in rm3/Sm3
   * @param skin completion skin, dimensionless
   * @param boundaryCorrection 0.75 for pseudo-steady state or 0.0 for steady state
   * @return productivity index in Sm3/(day.bar)
   */
  private static double radialProductivityIndex(double permeabilityMilliDarcy, double netPayMetre,
      double drainageRadiusMetre, double wellboreRadiusMetre, double viscosityCentiPoise, double formationVolumeFactor,
      double skin, double boundaryCorrection) {
    if (permeabilityMilliDarcy <= 0.0 || netPayMetre <= 0.0 || wellboreRadiusMetre <= 0.0 || viscosityCentiPoise <= 0.0
        || formationVolumeFactor <= 0.0) {
      throw new IllegalArgumentException("radial productivity index requires positive dimensions and properties");
    }
    if (drainageRadiusMetre <= wellboreRadiusMetre) {
      throw new IllegalArgumentException("drainage radius must be larger than the wellbore radius");
    }
    double denominator = Math.log(drainageRadiusMetre / wellboreRadiusMetre) - boundaryCorrection + skin;
    return DARCY_PI_CONSTANT * permeabilityMilliDarcy * netPayMetre
        / (viscosityCentiPoise * formationVolumeFactor * denominator);
  }

  /**
   * Evaluate the back-pressure law in a consistent unit system, including Pa and kg/s for pipe networks.
   *
   * @param coefficient positive C in rate units per pressure unit raised to 2n
   * @param exponent positive dimensionless n
   * @param reservoirPressure absolute reservoir pressure
   * @param bottomHolePressure absolute flowing pressure in the same units
   * @return production rate in the units of C, zero at shut-in or reverse drawdown
   */
  public static double backPressureRate(double coefficient, double exponent, double reservoirPressure,
      double bottomHolePressure) {
    double pwf = Math.max(bottomHolePressure, 0.0);
    double drawdown = (reservoirPressure - pwf) * (reservoirPressure + pwf);
    return coefficient * Math.pow(Math.max(drawdown, 0.0), exponent);
  }

  /**
   * Invert the back-pressure law in a consistent unit system.
   *
   * @param coefficient positive C in rate units per pressure unit raised to 2n
   * @param exponent positive dimensionless n
   * @param reservoirPressure absolute reservoir pressure
   * @param rate production rate on the same basis as C
   * @return flowing pressure in reservoir pressure units, zero at or beyond open flow
   */
  public static double backPressureBottomHolePressure(double coefficient, double exponent, double reservoirPressure,
      double rate) {
    if (rate >= backPressureRate(coefficient, exponent, reservoirPressure, 0.0)) {
      return 0.0;
    }
    double drawdown = Math.pow(Math.max(rate, 0.0) / coefficient, 1.0 / exponent);
    return Math.sqrt(Math.max(reservoirPressure * reservoirPressure - drawdown, 0.0));
  }

  /**
   * Production rate delivered at a bottom-hole flowing pressure.
   *
   * @param bottomHolePressure bottom-hole flowing pressure in bara, zero or greater
   * @return nonnegative liquid Sm3/day, or the rate basis of C for back-pressure inflow
   */
  public double rate(double bottomHolePressure) {
    double pwf = Math.max(bottomHolePressure, 0.0);
    if (pwf >= reservoirPressure) {
      return 0.0;
    }
    switch (model) {
    case BACKPRESSURE:
      return backPressureRate(backPressureCoefficient, backPressureExponent, reservoirPressure, pwf);
    case LINEAR:
      return productivityIndex * (reservoirPressure - pwf);
    case VOGEL:
      return vogelRate(pwf, reservoirPressure);
    case COMPOSITE:
    case JOSHI_HORIZONTAL:
    default:
      if (reservoirPressure <= bubblePointPressure) {
        return vogelRate(pwf, reservoirPressure);
      }
      if (pwf >= bubblePointPressure) {
        return productivityIndex * (reservoirPressure - pwf);
      }
      return rateAtBubblePoint() + vogelSpan() * vogelShape(pwf / bubblePointPressure);
    }
  }

  /**
   * Bottom-hole flowing pressure required to deliver a production rate.
   *
   * @param liquidRate nonnegative liquid Sm3/day, or the rate basis of C for back-pressure inflow
   * @return bottom-hole flowing pressure in bara; zero when the rate is at or above the absolute open flow
   */
  public double bottomHolePressure(double liquidRate) {
    double rate = Math.max(liquidRate, 0.0);
    switch (model) {
    case BACKPRESSURE:
      return backPressureBottomHolePressure(backPressureCoefficient, backPressureExponent, reservoirPressure, rate);
    case LINEAR:
      return Math.max(reservoirPressure - rate / productivityIndex, 0.0);
    case VOGEL:
      return invertVogel(rate, reservoirPressure, vogelQmax(reservoirPressure));
    case COMPOSITE:
    case JOSHI_HORIZONTAL:
    default:
      if (reservoirPressure <= bubblePointPressure) {
        return invertVogel(rate, reservoirPressure, vogelQmax(reservoirPressure));
      }
      if (rate <= rateAtBubblePoint()) {
        return reservoirPressure - rate / productivityIndex;
      }
      return invertVogel(rate - rateAtBubblePoint(), bubblePointPressure, vogelSpan());
    }
  }

  /**
   * Absolute open flow: the rate the well would deliver at zero bottom-hole pressure.
   *
   * @return absolute open flow on the same basis as {@link #rate(double)}
   */
  public double absoluteOpenFlow() {
    return rate(0.0);
  }

  /**
   * The inflow performance curve, from the reservoir pressure down to zero.
   *
   * @param points number of points on the curve, at least two
   * @return pairs of bottom-hole pressure in bara and rate on the basis of {@link #rate(double)}
   * @throws IllegalArgumentException if fewer than two points are requested
   */
  public List<double[]> curve(int points) {
    if (points < 2) {
      throw new IllegalArgumentException("an inflow curve needs at least two points");
    }
    List<double[]> rows = new ArrayList<double[]>(points);
    for (int index = points - 1; index >= 0; index--) {
      double pwf = reservoirPressure * index / (points - 1.0);
      rows.add(new double[] {pwf, rate(pwf)});
    }
    return rows;
  }

  /**
   * Vogel dimensionless shape function.
   *
   * @param ratio bottom-hole pressure divided by the reference pressure, zero to one
   * @return the dimensionless rate fraction, zero to one
   */
  private double vogelShape(double ratio) {
    double bounded = Math.min(Math.max(ratio, 0.0), 1.0);
    return 1.0 - 0.2 * bounded - 0.8 * bounded * bounded;
  }

  /**
   * Maximum Vogel rate at a reference pressure.
   *
   * @param referencePressure reference pressure in bara
   * @return maximum rate in Sm3/day
   */
  private double vogelQmax(double referencePressure) {
    return productivityIndex * referencePressure / 1.8;
  }

  /**
   * Vogel rate at a bottom-hole pressure.
   *
   * @param bottomHolePressure bottom-hole flowing pressure in bara
   * @param referencePressure reference pressure in bara
   * @return liquid rate in Sm3/day
   */
  private double vogelRate(double bottomHolePressure, double referencePressure) {
    return vogelQmax(referencePressure) * vogelShape(bottomHolePressure / referencePressure);
  }

  /**
   * Rate at which the sandface reaches the bubble point.
   *
   * @return liquid rate in Sm3/day, zero when the reservoir is already saturated
   */
  private double rateAtBubblePoint() {
    return Math.max(productivityIndex * (reservoirPressure - bubblePointPressure), 0.0);
  }

  /**
   * Additional rate available between the bubble point and zero bottom-hole pressure.
   *
   * @return rate span in Sm3/day
   */
  private double vogelSpan() {
    return vogelQmax(bubblePointPressure);
  }

  /**
   * Invert the Vogel shape function for a bottom-hole pressure.
   *
   * @param rate rate above the reference point in Sm3/day
   * @param referencePressure reference pressure in bara
   * @param span rate span covered by the Vogel branch in Sm3/day
   * @return bottom-hole flowing pressure in bara, zero when the rate exceeds the span
   */
  private double invertVogel(double rate, double referencePressure, double span) {
    if (span <= 0.0 || rate >= span) {
      return 0.0;
    }
    double constant = 1.0 - rate / span;
    double root = (-0.2 + Math.sqrt(0.04 + 3.2 * constant)) / 1.6;
    return Math.max(root, 0.0) * referencePressure;
  }

  /**
   * Get the inflow relationship in use.
   *
   * @return the selected model
   */
  public Model getModel() {
    return model;
  }

  /**
   * Get the back-pressure flow coefficient.
   *
   * @return C in rate units per bar^(2n), or NaN for a productivity-index model
   */
  public double getBackPressureCoefficient() {
    return model == Model.BACKPRESSURE ? backPressureCoefficient : Double.NaN;
  }

  /**
   * Get the back-pressure exponent.
   *
   * @return dimensionless n, or NaN for a productivity-index model
   */
  public double getBackPressureExponent() {
    return model == Model.BACKPRESSURE ? backPressureExponent : Double.NaN;
  }

  /**
   * Get the productivity index.
   *
   * @return productivity index in Sm3/(day.bar), or NaN for back-pressure inflow
   */
  public double getProductivityIndex() {
    return model == Model.BACKPRESSURE ? Double.NaN : productivityIndex;
  }

  /**
   * Get the average reservoir pressure.
   *
   * @return reservoir pressure in bara
   */
  public double getReservoirPressure() {
    return reservoirPressure;
  }

  /**
   * Set the average reservoir pressure, so one object can be re-used as the reservoir depletes.
   *
   * @param reservoirPressure reservoir pressure in bara, greater than zero
   * @throws IllegalArgumentException if the pressure is not positive
   */
  public void setReservoirPressure(double reservoirPressure) {
    if (!Double.isFinite(reservoirPressure) || reservoirPressure <= 0.0) {
      throw new IllegalArgumentException("reservoir pressure must be greater than zero, got " + reservoirPressure);
    }
    this.reservoirPressure = reservoirPressure;
  }

  /**
   * Reservoir pressure that reproduces a measured flowing point with the current model and coefficients.
   *
   * <p>
   * Typical use is to reset the reservoir pressure of a well from a downhole gauge and a measured rate before checking
   * a network model. Back-pressure inflow is inverted analytically, other models by bisection; this object is not
   * changed.
   * </p>
   *
   * @param bottomHolePressure measured bottom-hole flowing pressure in bara, greater than zero
   * @param liquidRate measured rate on the basis of {@link #rate(double)}; zero or less returns the flowing pressure
   * itself
   * @return reservoir pressure in bara, never below the flowing pressure
   * @throws IllegalArgumentException if the flowing pressure is not positive, measurements are nonfinite or the
   * required pressure cannot be found
   */
  public double reservoirPressureFor(double bottomHolePressure, double liquidRate) {
    if (!Double.isFinite(liquidRate) || !Double.isFinite(bottomHolePressure) || bottomHolePressure <= 0.0) {
      throw new IllegalArgumentException("expected finite rate and positive finite bottom-hole pressure");
    }
    if (liquidRate <= 0.0) {
      return bottomHolePressure;
    }
    if (model == Model.BACKPRESSURE) {
      double drawdown = Math.pow(liquidRate / backPressureCoefficient, 1.0 / backPressureExponent);
      double pressure = Math.sqrt(bottomHolePressure * bottomHolePressure + drawdown);
      if (!Double.isFinite(pressure)) {
        throw new IllegalArgumentException("required reservoir pressure is outside the finite range");
      }
      return pressure;
    }
    double lo = bottomHolePressure;
    double hi = bottomHolePressure + liquidRate / productivityIndex + 1.0;
    double limit = 1000.0 * bottomHolePressure;
    while (rateAtReservoirPressure(hi, bottomHolePressure) < liquidRate) {
      hi *= 2.0;
      if (hi > limit) {
        throw new IllegalArgumentException("no reservoir pressure up to " + limit + " bara delivers " + liquidRate
            + " Sm3/day at " + bottomHolePressure + " bara");
      }
    }
    for (int i = 0; i < 100 && hi - lo > 1.0e-9 * hi; i++) {
      double mid = 0.5 * (lo + hi);
      if (rateAtReservoirPressure(mid, bottomHolePressure) < liquidRate) {
        lo = mid;
      } else {
        hi = mid;
      }
    }
    return 0.5 * (lo + hi);
  }

  /**
   * Set the reservoir pressure so that the inflow reproduces a measured flowing point.
   *
   * @param bottomHolePressure measured bottom-hole flowing pressure in bara, greater than zero
   * @param liquidRate measured rate on the basis of {@link #rate(double)}
   * @return the new reservoir pressure in bara
   * @throws IllegalArgumentException if the flowing pressure is not positive or the rate cannot be delivered
   * @see #reservoirPressureFor(double, double)
   */
  public double calibrateReservoirPressure(double bottomHolePressure, double liquidRate) {
    double pr = reservoirPressureFor(bottomHolePressure, liquidRate);
    setReservoirPressure(pr);
    return pr;
  }

  /**
   * Rate of a copy of this relationship at another reservoir pressure.
   *
   * @param trialReservoirPressure reservoir pressure in bara, greater than zero
   * @param bottomHolePressure flowing pressure in bara
   * @return stock-tank liquid rate in Sm3/day
   */
  private double rateAtReservoirPressure(double trialReservoirPressure, double bottomHolePressure) {
    return new InflowPerformance(model, productivityIndex, trialReservoirPressure, bubblePointPressure)
        .rate(bottomHolePressure);
  }

  /**
   * Get the bubble point pressure.
   *
   * @return bubble point pressure in bara
   */
  public double getBubblePointPressure() {
    return bubblePointPressure;
  }

  /**
   * Set the bubble point pressure.
   *
   * @param bubblePointPressure bubble point pressure in bara, zero or greater
   */
  public void setBubblePointPressure(double bubblePointPressure) {
    this.bubblePointPressure = Math.max(bubblePointPressure, 0.0);
  }

  /**
   * Whether free gas is present at the sandface at a given bottom-hole pressure.
   *
   * @param bottomHolePressure bottom-hole flowing pressure in bara
   * @return true when the bottom-hole pressure is below the bubble point
   */
  public boolean hasFreeGasAtSandface(double bottomHolePressure) {
    return bottomHolePressure < bubblePointPressure;
  }

  /**
   * Get the Joshi inputs used to derive the productivity index, when there were any.
   *
   * @return a copy of the input array, or null when the productivity index was supplied directly
   */
  public double[] getJoshiInputs() {
    return joshiInputs == null ? null : joshiInputs.clone();
  }
}
