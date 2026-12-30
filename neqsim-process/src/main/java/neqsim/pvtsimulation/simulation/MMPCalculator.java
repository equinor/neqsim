package neqsim.pvtsimulation.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Calculates the minimum miscibility pressure (MMP) for gas injection with the multiple mixing cell method.
 *
 * <p>
 * Gas and oil are mixed again and again. Each pair of neighbouring cells is mixed and flashed, and the two equilibrium
 * phases become new cells. The compositions then develop towards the tie lines of a displacement without dispersion.
 * The shortest tie line controls the miscibility, and the MMP is the pressure where its length goes to zero. See Ahmadi
 * and Johns, Multiple-Mixing-Cell Method for MMP Calculations, SPE Journal 16 (2011) 733-742.
 * </p>
 *
 * <p>
 * Close to the MMP the cells need more and more contacts. Only pressures where the tie line has converged are used, and
 * the square of its length, which is almost a straight line there, is extrapolated to zero. The answer is therefore the
 * MMP without dispersion. A calculation with few contacts, and a slim tube with much dispersion, give a higher
 * pressure. For some gases, for example rich gas and nitrogen, the tie line does not converge close enough to the MMP.
 * The answer is then too high, and {@link #isUpperEstimate()} is true.
 * </p>
 *
 * <p>
 * Only gas and one liquid phase are considered. At low temperature, CO2 and oil can form two liquids, which this method
 * does not see.
 * </p>
 *
 * <p>
 * Example usage:
 * </p>
 *
 * <pre>
 * MMPCalculator mmp = new MMPCalculator(reservoirOil, injectionGas);
 * mmp.setTemperature(100.0); // 100 °C
 * mmp.setPressureRange(80.0, 500.0);
 * mmp.run();
 * double pressure = mmp.getMMP(); // NaN when the gas is not miscible below 500 bara
 * </pre>
 *
 * @author ESOL
 * @version 2.0
 */
public class MMPCalculator extends BasePVTsimulation {

  private static final Logger logger = LogManager.getLogger(MMPCalculator.class);
  /** Relative change of the tie line, from half the contacts to all of them, where it has converged. */
  private static final double TIE_LINE_TOLERANCE = 1.0e-2;
  /** A shorter tie line is too close to a critical point to be calculated well. */
  private static final double SHORTEST_USABLE_LENGTH = 0.12;
  /** Converged tie lines must be found down to this length. The extrapolation is too long with a longer one. */
  private static final double LONGEST_LAST_LENGTH = 0.25;
  /** Relative width of the last pressure interval. The MMP is extrapolated from the points below it. */
  private static final double PRESSURE_STEP = 0.02;
  /** Smallest mole fraction, so that every component is present in every cell. */
  private static final double SMALLEST_FRACTION = 1.0e-10;

  /**
   * Miscibility mechanism type.
   */
  public enum MiscibilityMechanism {
    /** All mixtures of gas and oil have one phase at the MMP. */
    FIRST_CONTACT,
    /** The tie line of the oil controls: the gas takes up components from the oil. */
    VAPORIZING,
    /** The tie line of the gas controls: the oil takes up components from the gas. */
    CONDENSING,
    /** A tie line between the gas and the oil controls. */
    COMBINED,
    /** Not miscible in the pressure range. */
    IMMISCIBLE,
    /** Not calculated yet. */
    UNKNOWN
  }

  /**
   * Method for MMP calculation.
   */
  public enum CalculationMethod {
    /** Multiple mixing cells, the default. */
    MIXING_CELL,
    /** The shortest key tie line, which is found with the mixing cells. Same as {@link #MIXING_CELL}. */
    KEY_TIE_LINE,
    /** Not available. */
    SLIM_TUBE,
    /** Not available. */
    RISING_BUBBLE
  }

  private final SystemInterface injectionGas;
  private double temperature = 373.15; // K
  private double mmp = Double.NaN;
  private MiscibilityMechanism mechanism = MiscibilityMechanism.UNKNOWN;
  private CalculationMethod method = CalculationMethod.MIXING_CELL;

  private double[] pressures;
  private double[] tieLineLengths;
  private int numberOfPressurePoints = 10;
  private double minPressure = 100.0; // bara
  private double maxPressure = 500.0; // bara
  private int maximumContacts = 120;
  private boolean upperEstimate;

  /** Fluid with all components of oil and gas, reused in each flash. */
  private SystemInterface mixture;
  private double[] oilComposition;
  private double[] gasComposition;

  /**
   * Constructor for MMPCalculator.
   *
   * @param oil Reservoir oil system
   * @param gas Injection gas system
   */
  public MMPCalculator(SystemInterface oil, SystemInterface gas) {
    super(oil);
    this.injectionGas = gas;
  }

  /**
   * Set reservoir temperature.
   *
   * @param temperatureCelsius Temperature in Celsius
   */
  @Override
  public void setTemperature(double temperatureCelsius) {
    this.temperature = temperatureCelsius + 273.15;
  }

  /**
   * Set calculation method.
   *
   * @param method Calculation method
   * @throws UnsupportedOperationException for the slim tube and the rising bubble. Earlier versions returned the lowest
   * pressure of the range for them, whatever the fluids were.
   */
  public void setMethod(CalculationMethod method) {
    if (method == CalculationMethod.SLIM_TUBE || method == CalculationMethod.RISING_BUBBLE) {
      throw new UnsupportedOperationException(method + " is not available. Use MIXING_CELL, which finds the pressure "
          + "that a slim tube test measures when dispersion is small");
    }
    this.method = method;
  }

  /**
   * Set pressure range for MMP search.
   *
   * @param minP Minimum pressure (bara)
   * @param maxP Maximum pressure (bara)
   * @throws IllegalArgumentException if the range is not positive and rising
   */
  public void setPressureRange(double minP, double maxP) {
    if (!(minP > 0.0 && maxP > minP && Double.isFinite(maxP))) {
      throw new IllegalArgumentException(
          "Use a pressure range with 0 < minimum < maximum, not " + minP + " to " + maxP);
    }
    this.minPressure = minP;
    this.maxPressure = maxP;
  }

  /**
   * Set number of pressures where the search looks first.
   *
   * @param n Number of points, at least 3
   * @throws IllegalArgumentException if there are too few points
   */
  public void setNumberOfPressurePoints(int n) {
    if (n < 3) {
      throw new IllegalArgumentException("Use at least 3 pressure points, not " + n);
    }
    this.numberOfPressurePoints = n;
  }

  /**
   * Set the highest number of times the cells are mixed. The number of flashes at each pressure grows with the square
   * of it, but the mixing stops when the tie line has converged.
   *
   * @param contacts number of contacts, 120 by default
   * @throws IllegalArgumentException if there are too few contacts for the compositions to develop
   */
  public void setMaximumContacts(int contacts) {
    if (contacts < 20) {
      throw new IllegalArgumentException("Use at least 20 contacts, not " + contacts);
    }
    this.maximumContacts = contacts;
  }

  /**
   * Has no effect. The mixing cell method does not use a recovery.
   *
   * @param threshold not used
   * @deprecated the MMP is where the shortest tie line goes to zero
   */
  @Deprecated
  public void setRecoveryThreshold(double threshold) {
    logger.warn("setRecoveryThreshold has no effect, the MMP does not come from a recovery");
  }

  /**
   * Has no effect. The slim tube is not available.
   *
   * @param nodes not used
   * @param pvInj not used
   * @deprecated use {@link #setMaximumContacts(int)}
   */
  @Deprecated
  public void setSlimTubeParameters(int nodes, double pvInj) {
    logger.warn("setSlimTubeParameters has no effect, use setMaximumContacts");
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    prepareMixture();
    upperEstimate = false;
    List<double[]> points = findPoints(true);
    if (points.size() < 3 || points.get(points.size() - 1)[1] > LONGEST_LAST_LENGTH) {
      upperEstimate = true;
      points = findPoints(false);
    }

    if (points.size() < 3) {
      logger.warn("Too few usable tie lines between {} and {} bara to estimate the MMP", minPressure, maxPressure);
      mmp = Double.NaN;
      upperEstimate = false;
    } else {
      double estimate = extrapolate(points);
      mmp = estimate <= maxPressure ? estimate : Double.NaN;
    }
    pressures = new double[points.size()];
    tieLineLengths = new double[points.size()];
    for (int i = 0; i < points.size(); i++) {
      pressures[i] = points.get(i)[0];
      tieLineLengths[i] = points.get(i)[1];
    }
    mechanism = points.size() < 3 ? MiscibilityMechanism.UNKNOWN : findMechanism();
  }

  /**
   * Finds pressures below the MMP with a usable tie line, up to the highest one.
   *
   * @param converged true to use only tie lines that have converged
   * @return pressures and tie line lengths, in the order of rising pressure
   */
  private List<double[]> findPoints(boolean converged) {
    List<double[]> points = new ArrayList<double[]>();
    double step = (maxPressure - minPressure) / (numberOfPressurePoints - 1);
    double lower = minPressure;
    double upper = Double.NaN;
    for (int i = 0; i < numberOfPressurePoints && Double.isNaN(upper); i++) {
      double pressure = minPressure + i * step;
      if (addPoint(points, pressure, converged)) {
        lower = pressure;
      } else {
        upper = pressure;
      }
    }
    while (upper - lower > PRESSURE_STEP * upper) {
      double middle = 0.5 * (lower + upper);
      if (addPoint(points, middle, converged)) {
        lower = middle;
      } else {
        upper = middle;
      }
    }
    return points;
  }

  /**
   * Calculates the shortest tie line and adds it when it can be used.
   *
   * @param points points so far
   * @param pressure pressure in bara, above the pressure of the last point
   * @param converged true to accept only a tie line that has converged
   * @return true when the point was added
   */
  private boolean addPoint(List<double[]> points, double pressure, boolean converged) {
    double[] tieLine = shortestTieLine(pressure);
    double previous = points.isEmpty() ? Double.POSITIVE_INFINITY : points.get(points.size() - 1)[1];
    boolean usable = tieLine[0] >= SHORTEST_USABLE_LENGTH && tieLine[0] < previous && !(converged && tieLine[3] == 0.0);
    if (usable) {
      points.add(new double[] {pressure, tieLine[0]});
    }
    return usable;
  }

  /**
   * Finds where the tie line length becomes zero, from a parabola through the square of three lengths: the last one,
   * and those closest to 85 % and 70 % of its pressure.
   *
   * @param points at least three pressures and tie line lengths, in the order of rising pressure
   * @return pressure in bara, or infinity when the length does not go to zero
   */
  private static double extrapolate(List<double[]> points) {
    int last = points.size() - 1;
    int middle = closest(points, 0.85 * points.get(last)[0], 1, last - 1);
    int first = closest(points, 0.70 * points.get(last)[0], 0, middle - 1);
    double[] p = {points.get(first)[0], points.get(middle)[0], points.get(last)[0]};
    double[] square = {Math.pow(points.get(first)[1], 2), Math.pow(points.get(middle)[1], 2),
        Math.pow(points.get(last)[1], 2)};
    double slope = (square[2] - square[1]) / (p[2] - p[1]);
    double curvature = (slope - (square[1] - square[0]) / (p[1] - p[0])) / (p[2] - p[0]);
    // Around the last point: square = square[2] + b * x + curvature * x * x
    double b = slope + curvature * (p[2] - p[1]);
    if (!(b < 0.0)) {
      return Double.POSITIVE_INFINITY;
    }
    double root = b * b - 4.0 * curvature * square[2];
    // A parabola that turns up before it reaches zero has its lowest point close to the answer.
    return p[2] + (root < 0.0 ? -b / (2.0 * curvature) : 2.0 * square[2] / (-b + Math.sqrt(root)));
  }

  /**
   * Finds the point closest to a pressure.
   *
   * @param points pressures and tie line lengths
   * @param pressure pressure in bara
   * @param from first index
   * @param to last index
   * @return index
   */
  private static int closest(List<double[]> points, double pressure, int from, int to) {
    int best = from;
    for (int i = from + 1; i <= to; i++) {
      if (Math.abs(points.get(i)[0] - pressure) < Math.abs(points.get(best)[0] - pressure)) {
        best = i;
      }
    }
    return best;
  }

  /**
   * Makes a fluid with all components of the oil and the gas, and the two compositions in it.
   *
   * @throws IllegalArgumentException if the gas has a petroleum fraction that the oil does not have
   */
  private void prepareMixture() {
    mixture = getThermoSystem().clone();
    boolean added = false;
    for (int i = 0; i < injectionGas.getNumberOfComponents(); i++) {
      ComponentInterface component = injectionGas.getPhase(0).getComponent(i);
      if (component.getNumberOfmoles() <= 0.0 || mixture.getPhase(0).hasComponent(component.getComponentName())) {
        continue;
      }
      if (component.isIsTBPfraction() || component.isIsPlusFraction()) {
        throw new IllegalArgumentException("The gas has the fraction '" + component.getComponentName()
            + "', which the oil does not have. Add it to the oil with a very small amount");
      }
      mixture.addComponent(component.getComponentName(), SMALLEST_FRACTION * mixture.getTotalNumberOfMoles());
      added = true;
    }
    if (added) {
      mixture.setMixingRule(mixture.getMixingRule().getValue());
    }
    mixture.setMultiPhaseCheck(false);
    mixture.setTemperature(temperature);
    oilComposition = compositionOf(getThermoSystem());
    gasComposition = compositionOf(injectionGas);
  }

  /**
   * Gets the composition of a fluid in the order of the mixture.
   *
   * @param fluid oil or gas
   * @return mole fractions
   */
  private double[] compositionOf(SystemInterface fluid) {
    double[] fractions = new double[mixture.getNumberOfComponents()];
    SystemInterface initialized = fluid.clone();
    initialized.init(0);
    double[] source = initialized.getMolarComposition();
    for (int i = 0; i < fractions.length; i++) {
      String name = mixture.getPhase(0).getComponent(i).getComponentName();
      for (int j = 0; j < source.length; j++) {
        if (name.equals(fluid.getPhase(0).getComponent(j).getComponentName())) {
          fractions[i] = source[j];
        }
      }
    }
    return fractions;
  }

  /**
   * Mixes the cells until the shortest tie line has converged.
   *
   * @param pressure pressure in bara
   * @return length of the shortest tie line, of the one next to the gas and of the one next to the oil, and 1 when the
   * first has converged or 0 when it has not. The lengths are NaN when no mixture has two phases
   */
  private double[] shortestTieLine(double pressure) {
    List<double[]> cells = new ArrayList<double[]>();
    cells.add(gasComposition);
    cells.add(oilComposition);
    double[] lengths = new double[maximumContacts + 1];
    double[] result = {Double.NaN, Double.NaN, Double.NaN, 0.0};
    for (int contact = 1; contact <= maximumContacts; contact++) {
      List<double[]> next = new ArrayList<double[]>();
      next.add(gasComposition);
      double shortest = Double.NaN;
      double nextToGas = Double.NaN;
      double nextToOil = Double.NaN;
      for (int i = 0; i + 1 < cells.size(); i += 2) {
        double[] mixed = new double[oilComposition.length];
        for (int j = 0; j < mixed.length; j++) {
          mixed[j] = 0.5 * (cells.get(i)[j] + cells.get(i + 1)[j]);
        }
        double[][] phases = flash(mixed, pressure);
        // The gas moves ahead towards the oil, and the liquid stays behind to meet fresh gas.
        next.add(phases[1]);
        next.add(phases[0]);
        double sum = 0.0;
        for (int j = 0; j < mixed.length; j++) {
          sum += Math.pow(phases[0][j] - phases[1][j], 2);
        }
        if (sum > 0.0) {
          double length = Math.sqrt(sum);
          shortest = Double.isNaN(shortest) ? length : Math.min(shortest, length);
          nextToGas = Double.isNaN(nextToGas) ? length : nextToGas;
          nextToOil = length;
        }
      }
      next.add(oilComposition);
      cells = next;
      lengths[contact] = shortest;
      if (contact >= 20 && contact % 2 == 0
          && Math.abs(lengths[contact / 2] - shortest) < TIE_LINE_TOLERANCE * shortest) {
        logger.debug("{} bara: shortest tie line {} after {} contacts", pressure, shortest, contact);
        return new double[] {shortest, nextToGas, nextToOil, 1.0};
      }
      result = new double[] {shortest, nextToGas, nextToOil, 0.0};
      // The tie line gets shorter with more contacts, so a short one will not become usable.
      if (contact >= 40 && !(shortest >= SHORTEST_USABLE_LENGTH)) {
        break;
      }
    }
    return result;
  }

  /**
   * Flashes one mixture.
   *
   * @param composition mole fractions
   * @param pressure pressure in bara
   * @return composition of the gas and of the liquid, which are the same object when there is one phase
   */
  private double[][] flash(double[] composition, double pressure) {
    double[] feed = new double[composition.length];
    for (int i = 0; i < feed.length; i++) {
      feed[i] = Math.max(composition[i], SMALLEST_FRACTION);
    }
    mixture.setMolarComposition(feed);
    mixture.setPressure(pressure);
    mixture.setTemperature(temperature);
    mixture.init(0);
    new ThermodynamicOperations(mixture).TPflash();
    if (mixture.getNumberOfPhases() < 2) {
      return new double[][] {composition, composition};
    }
    mixture.init(1);
    int gas = mixture.getPhase(0).getDensity() < mixture.getPhase(1).getDensity() ? 0 : 1;
    return new double[][] {mixture.getPhase(gas).getMolarComposition(),
        mixture.getPhase(1 - gas).getMolarComposition()};
  }

  /**
   * Finds the miscibility mechanism from the position of the shortest tie line just below the MMP.
   *
   * @return mechanism
   */
  private MiscibilityMechanism findMechanism() {
    if (Double.isNaN(mmp)) {
      return MiscibilityMechanism.IMMISCIBLE;
    }
    boolean firstContact = true;
    for (double share = 0.05; share < 0.96 && firstContact; share += 0.05) {
      double[] mixed = new double[oilComposition.length];
      for (int i = 0; i < mixed.length; i++) {
        mixed[i] = share * gasComposition[i] + (1.0 - share) * oilComposition[i];
      }
      double[][] phases = flash(mixed, 1.01 * mmp);
      firstContact = phases[0] == phases[1];
    }
    if (firstContact) {
      return MiscibilityMechanism.FIRST_CONTACT;
    }
    if (pressures.length == 0) {
      return MiscibilityMechanism.UNKNOWN;
    }
    double[] tieLines = shortestTieLine(pressures[pressures.length - 1]);
    if (tieLines[2] < 1.02 * tieLines[0]) {
      return MiscibilityMechanism.VAPORIZING;
    }
    return tieLines[1] < 1.02 * tieLines[0] ? MiscibilityMechanism.CONDENSING : MiscibilityMechanism.COMBINED;
  }

  /**
   * Get calculated MMP.
   *
   * @return MMP in bara, or NaN when the MMP cannot be determined in the pressure range
   */
  public double getMMP() {
    return mmp;
  }

  /**
   * Tells if the MMP is only an upper estimate. The real pressure is then lower, because the tie line needs more
   * contacts to converge close to the MMP. Use {@link #setMaximumContacts(int)} for a better answer.
   *
   * @return true when the tie line did not converge close to the MMP
   */
  public boolean isUpperEstimate() {
    return upperEstimate;
  }

  /**
   * Get miscibility mechanism.
   *
   * @return Miscibility mechanism
   */
  public MiscibilityMechanism getMiscibilityMechanism() {
    return mechanism;
  }

  /**
   * Get the pressures below the MMP where the tie line was calculated.
   *
   * @return Array of pressures (bara), or null before the calculation
   */
  @Override
  public double[] getPressures() {
    return pressures;
  }

  /**
   * Get the length of the shortest tie line at each pressure of {@link #getPressures()}.
   *
   * @return lengths, which go to zero at the MMP, or null before the calculation
   */
  public double[] getTieLineLengths() {
    return tieLineLengths;
  }

  /**
   * Not available, because the method does not calculate a recovery.
   *
   * @return null
   * @deprecated use {@link #getTieLineLengths()}
   */
  @Deprecated
  public double[] getRecoveries() {
    return null;
  }

  /**
   * Generate summary report.
   *
   * @return Report string
   */
  public String generateReport() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== MMP Calculation Results ===\n\n");
    sb.append(String.format(Locale.ROOT, "Temperature: %.1f °C\n", temperature - 273.15));
    sb.append(String.format("Method: %s, up to %d contacts\n\n", method, maximumContacts));
    if (!Double.isNaN(mmp)) {
      sb.append(String.format(Locale.ROOT, "MMP: %s%.1f bara (%.1f psia)\n", upperEstimate ? "below " : "", mmp,
          mmp * 14.5038));
    } else if (mechanism == MiscibilityMechanism.UNKNOWN) {
      sb.append("MMP: insufficient tie lines in the pressure range\n");
    } else {
      sb.append(String.format(Locale.ROOT, "MMP: not reached below %.1f bara\n", maxPressure));
    }
    sb.append(String.format("Miscibility Mechanism: %s\n", mechanism));
    if (pressures != null) {
      sb.append("\nShortest tie line, which is zero at the MMP:\n");
      sb.append(String.format("%-12s %-12s\n", "P (bara)", "Length"));
      for (int i = 0; i < pressures.length; i++) {
        sb.append(String.format(Locale.ROOT, "%-12.1f %-12.4f\n", pressures[i], tieLineLengths[i]));
      }
    }
    return sb.toString();
  }
}
