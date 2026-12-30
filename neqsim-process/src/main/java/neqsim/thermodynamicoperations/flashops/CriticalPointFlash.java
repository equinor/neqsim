package neqsim.thermodynamicoperations.flashops;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.data.DMatrixRMaj;
import org.ejml.dense.row.factory.DecompositionFactory_DDRM;
import org.ejml.interfaces.decomposition.EigenDecomposition_F64;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.phase.PhaseAmmoniaEos;
import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseLeachmanEos;
import neqsim.thermo.phase.PhaseSpanWagnerEos;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PhaseVegaEos;
import neqsim.thermo.system.SystemInterface;

/**
 * Direct calculation of critical points of a fluid of fixed composition.
 *
 * <p>
 * The criteria are those of Heidemann and Khalil (1980) in the eigenvalue form of Michelsen (1984). With temperature
 * and volume as variables and one mole of feed z, the matrix
 * </p>
 *
 * <p>
 * B<sub>ij</sub> = &delta;<sub>ij</sub> + (z<sub>i</sub>z<sub>j</sub>)<sup>1/2</sup> &part;<sup>2</sup>F /
 * &part;n<sub>i</sub>&part;n<sub>j</sub>
 * </p>
 *
 * <p>
 * is the scaled Hessian of the Helmholtz energy, F being the residual Helmholtz energy divided by RT. A critical point
 * has a zero smallest eigenvalue b of B (limit of intrinsic stability) and a zero cubic form c, the third derivative of
 * the Helmholtz energy along the mole number change &Delta;n<sub>i</sub> = u<sub>i</sub>z<sub>i</sub><sup>1/2</sup>
 * given by the eigenvector u.
 * </p>
 *
 * <p>
 * The solution follows the spinodal b(T, v) = 0 in the reduced density B/v and locates the sign changes of c on it. For
 * a cubic equation of state with van der Waals mixing rules, B is linear in a/T and its smallest eigenvalue is
 * therefore a concave function of a/T that is not negative at infinite temperature: each volume has one spinodal
 * temperature, and a secant search in 1/T finds it from any starting point. The other models are treated the same way,
 * with a bracket as safeguard.
 * </p>
 *
 * <p>
 * A fluid can have several critical points, or none. A critical point is stable when no other phase has a lower tangent
 * plane at its temperature and pressure. {@link #run()} selects the first stable one found from B/v = 0.25, the
 * starting point of Heidemann and Khalil, and {@link #findCriticalPoints()} returns all of them.
 * </p>
 *
 * <p>
 * References: Heidemann, R.A. and Khalil, A.M. (1980), AIChE J. 26(5), 769-779. Michelsen, M.L. (1984), Fluid Phase
 * Equilibria 16, 57-76 (critical points). Michelsen, M.L. (1982), Fluid Phase Equilibria 9, 1-19 (stability).
 * </p>
 *
 * @author esol
 * @version $Id: $Id
 */
public class CriticalPointFlash extends Flash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(CriticalPointFlash.class);

  /** Reduced density B/v at which the search starts (v = 4B, Heidemann and Khalil). */
  private static final double START_DENSITY = 0.25;
  /** Lowest reduced density searched. */
  private static final double MIN_DENSITY = 0.03;
  /** Highest reduced density searched. */
  private static final double MAX_DENSITY = 0.95;
  /** Distance in reduced density between points on the spinodal. */
  private static final double DENSITY_STEP = 0.05;
  /** Smallest distance in reduced density used where the critical direction turns quickly. */
  private static final double MIN_DENSITY_STEP = 1.0e-3;
  /** Smallest cosine between successive critical directions for which the sign of c can be compared. */
  private static final double MIN_OVERLAP = 0.7;
  /** Accepted smallest eigenvalue; the relative error in temperature is of the same size. */
  private static final double EIGENVALUE_TOLERANCE = 1.0e-10;
  /** Accepted relative error in reduced density. */
  private static final double DENSITY_TOLERANCE = 1.0e-9;
  /** Step along the critical direction for the residual part of c; truncation error is of the order of its square. */
  private static final double DIRECTION_STEP = 1.0e-4;
  /** Largest relative violation of Euler's theorem accepted for the second derivatives of the model. */
  private static final double EULER_TOLERANCE = 1.0e-5;
  /** Iteration limit that only ends a search that does not converge. */
  private static final int MAX_ITERATIONS = 100;

  /** Phase used for the calculations; the fluid of the user is only changed when the result is known. */
  private transient PhaseInterface phase;
  /** Eigenvalue solver. */
  private transient EigenDecomposition_F64<DMatrixRMaj> eigenSolver;
  /** Matrix B. */
  private transient DMatrixRMaj stabilityMatrix;
  /** Number of components. */
  private int numberOfComponents;
  /** Mole fractions of the feed. */
  private double[] z;
  /** Square roots of the mole fractions of the feed. */
  private double[] sqrtZ;
  /** Co-volume of one mole of feed in the volume unit of the phase. */
  private double covolume;
  /** Derivative of the smallest eigenvalue with respect to ln(1/T) at the last spinodal point. */
  private double eigenvalueSlope = Double.NaN;
  /** The critical point selected by {@link #run()}. */
  private CriticalPoint criticalPoint;

  /**
   * Constructor for CriticalPointFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public CriticalPointFlash(SystemInterface system) {
    this.system = system;
  }

  /**
   * Finds a critical point and sets the fluid to one phase at the critical temperature and pressure.
   *
   * <p>
   * The first stable critical point is used. If all critical points are unstable, the first one found is used and a
   * warning is logged; see {@link CriticalPoint#isStable()}. The amount of fluid is not changed. If no critical point
   * exists, the fluid is left as it was.
   * </p>
   *
   * @throws IllegalStateException if the fluid has no critical point in the range searched
   * @throws UnsupportedOperationException if the thermodynamic model does not provide the derivatives needed
   */
  @Override
  public void run() {
    criticalPoint = null;
    List<CriticalPoint> points = search(true);
    if (points.isEmpty()) {
      throw new IllegalStateException("No critical point with positive pressure was found for this composition");
    }
    CriticalPoint selected = points.get(0);
    for (CriticalPoint point : points) {
      if (point.isStable()) {
        selected = point;
        break;
      }
    }
    if (!selected.isStable()) {
      logger.warn("The critical point at {} K and {} bara is not stable: the fluid splits into other phases there",
          selected.getTemperature(), selected.getPressure());
    }
    criticalPoint = selected;

    system.init(0);
    system.setNumberOfPhases(1);
    system.setBeta(0, 1.0);
    system.setPhaseType(0, PhaseType.GAS);
    system.setTemperature(selected.getTemperature());
    system.setPressure(selected.getPressure());
    system.init(3);
  }

  /**
   * Finds all critical points with positive pressure on the spinodal between B/v = 0.03 and 0.95, without changing the
   * fluid.
   *
   * <p>
   * Two critical points closer than the distance between the points calculated on the spinodal (0.05 in B/v) can be
   * missed.
   * </p>
   *
   * @return the critical points in order of increasing density, empty if there are none
   * @throws UnsupportedOperationException if the thermodynamic model does not provide the derivatives needed
   */
  public List<CriticalPoint> findCriticalPoints() {
    List<CriticalPoint> points = search(false);
    points.sort((p1, p2) -> Double.compare(p2.getMolarVolume(), p1.getMolarVolume()));
    return Collections.unmodifiableList(points);
  }

  /**
   * Refines a traced critical point using a local spinodal bracket around the volume estimate.
   *
   * @param temperature initial temperature in Kelvin
   * @param molarVolume estimated EOS molar volume in m3/mol
   * @return the nearby critical point, or {@code null} when the bracket does not contain a valid root
   * @throws UnsupportedOperationException if the model cannot provide fixed-volume derivatives
   */
  public CriticalPoint refineNear(double temperature, double molarVolume) {
    if (!(temperature > 0.0) || !Double.isFinite(temperature) || !(molarVolume > 0.0)
        || !Double.isFinite(molarVolume)) {
      return null;
    }
    initialize();
    double density = covolume * 1.0e-5 / molarVolume;
    if (!(density > MIN_DENSITY && density < MAX_DENSITY)) {
      return null;
    }
    double halfStep = 0.5 * DENSITY_STEP;
    SpinodalPoint first = spinodalPoint(Math.max(MIN_DENSITY, density - halfStep), temperature, null);
    if (first == null) {
      return null;
    }
    SpinodalPoint second = spinodalPoint(Math.min(MAX_DENSITY, density + halfStep), first.temperature, first.direction);
    if (second == null || second.overlap < MIN_OVERLAP || first.cubicForm * second.cubicForm > 0.0) {
      return null;
    }
    SpinodalPoint critical;
    if (first.cubicForm == 0.0) {
      critical = first;
    } else if (second.cubicForm == 0.0) {
      critical = second;
    } else {
      critical = refine(first, second);
    }
    if (critical == null || !(critical.pressure > 0.0) || !Double.isFinite(critical.pressure)) {
      return null;
    }
    return new CriticalPoint(critical.temperature, critical.pressure, covolume / critical.density * 1.0e-5,
        isStable(critical));
  }

  /**
   * Returns the critical point selected by {@link #run()}.
   *
   * @return the critical point, or {@code null} if none has been calculated
   */
  public CriticalPoint getCriticalPoint() {
    return criticalPoint;
  }

  /**
   * Follows the spinodal from the starting density in both directions and collects critical points.
   *
   * @param stopAtStable true to return as soon as a stable critical point is found
   * @return critical points in the order they were found
   */
  private List<CriticalPoint> search(boolean stopAtStable) {
    initialize();
    List<CriticalPoint> points = new ArrayList<CriticalPoint>();
    double pseudoCriticalTemperature = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      pseudoCriticalTemperature += z[i] * phase.getComponent(i).getTC();
    }
    SpinodalPoint start = spinodalPoint(START_DENSITY, 1.5 * pseudoCriticalTemperature, null);
    if (start == null) {
      return points;
    }
    // The critical direction is oriented towards higher density. A negative c then means that the density of the
    // incipient phase is higher, as on the gas side of a vapour-liquid critical point, which is found at higher
    // density.
    int direction = start.cubicForm < 0.0 ? 1 : -1;
    if (!follow(start, direction, stopAtStable, points)) {
      follow(start, -direction, stopAtStable, points);
    }
    return points;
  }

  /**
   * Prepares the working phase and checks that the model provides consistent second derivatives.
   */
  private void initialize() {
    SystemInterface work = system.clone();
    work.init(0);
    work.setNumberOfPhases(1);
    phase = work.getPhase(0);
    if (phase instanceof PhaseGERG2008Eos || phase instanceof PhaseSpanWagnerEos || phase instanceof PhaseLeachmanEos
        || phase instanceof PhaseVegaEos || phase instanceof PhaseAmmoniaEos) {
      // These phases solve their density from temperature and pressure, which is not unique inside the spinodal, or
      // ignore the volume.
      throw new UnsupportedOperationException("Critical points cannot be calculated with "
          + phase.getClass().getSimpleName() + ": the model cannot be evaluated at given temperature and volume");
    }
    numberOfComponents = phase.getNumberOfComponents();
    z = new double[numberOfComponents];
    sqrtZ = new double[numberOfComponents];
    double sum = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (!(phase.getComponent(i) instanceof ComponentEosInterface)) {
        throw new UnsupportedOperationException("Critical points require an equation of state for all components");
      }
      z[i] = phase.getComponent(i).getz();
      sum += z[i];
    }
    for (int i = 0; i < numberOfComponents; i++) {
      z[i] /= sum;
      sqrtZ[i] = Math.sqrt(z[i]);
    }
    stabilityMatrix = new DMatrixRMaj(numberOfComponents, numberOfComponents);
    eigenSolver = DecompositionFactory_DDRM.eig(numberOfComponents, true, true);
    eigenvalueSlope = Double.NaN;

    double temperature = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      temperature += 1.5 * z[i] * phase.getComponent(i).getTC();
    }
    // The co-volume is known after the first initialization, for which any volume will do.
    setState(temperature, 1.0e3, z);
    covolume = phase.getB() / phase.getNumberOfMolesInPhase();
    if (!(covolume > 0.0)) {
      throw new UnsupportedOperationException("The thermodynamic model has no co-volume to scale the volume with");
    }
    double volume = covolume / START_DENSITY;
    setState(temperature, volume, z);
    checkDerivatives(volume);
  }

  /**
   * Checks the second derivatives of F with Euler's theorem. The derivative of F with respect to n<sub>i</sub> is
   * homogeneous of degree zero in mole numbers and volume, so the sum of n<sub>j</sub>F<sub>ij</sub> and
   * VF<sub>iV</sub> is zero. Models that return zero for derivatives they do not have, or that ignore the volume given,
   * do not satisfy it.
   *
   * @param volume the volume of one mole of feed that was given to the phase
   */
  private void checkDerivatives(double volume) {
    double temperature = phase.getTemperature();
    double pressure = phase.getPressure();
    boolean consistent = Math.abs(phase.getMolarVolume() / volume - 1.0) < EULER_TOLERANCE;
    for (int i = 0; i < numberOfComponents && consistent; i++) {
      ComponentEosInterface component = (ComponentEosInterface) phase.getComponent(i);
      double volumeTerm = volume * component.dFdNdV(phase, numberOfComponents, temperature, pressure);
      double sum = volumeTerm;
      double size = Math.abs(volumeTerm);
      for (int j = 0; j < numberOfComponents; j++) {
        double term = z[j] * component.dFdNdN(j, phase, numberOfComponents, temperature, pressure);
        sum += term;
        size += Math.abs(term);
      }
      consistent = size > 0.0 && Math.abs(sum) <= EULER_TOLERANCE * size;
    }
    if (!consistent) {
      throw new UnsupportedOperationException(
          "Critical points cannot be calculated with " + phase.getClass().getSimpleName()
              + ": its composition derivatives at given temperature and volume are not consistent (Euler's theorem)");
    }
  }

  /**
   * Initializes one mole of the working phase at given temperature, volume and composition.
   *
   * @param temperature temperature in Kelvin
   * @param molarVolume molar volume in the volume unit of the phase
   * @param x mole fractions
   */
  private void setState(double temperature, double molarVolume, double[] x) {
    for (int i = 0; i < numberOfComponents; i++) {
      phase.getComponent(i).setx(x[i]);
    }
    phase.setConstantPhaseVolume(true);
    phase.calcMolarVolume(false);
    phase.setTemperature(temperature);
    phase.setTotalVolume(molarVolume);
    phase.init(1.0, numberOfComponents, 3, PhaseType.GAS, 1.0);
  }

  /**
   * Second derivative of F with respect to mole numbers for the current state of the working phase.
   *
   * @param i component number
   * @param j component number
   * @return the derivative at constant temperature and volume for one mole of phase
   */
  private double residualHessian(int i, int j) {
    return ((ComponentEosInterface) phase.getComponent(i)).dFdNdN(j, phase, numberOfComponents, phase.getTemperature(),
        phase.getPressure());
  }

  /**
   * Calculates the smallest eigenvalue of B and its eigenvector.
   *
   * @param temperature temperature in Kelvin
   * @param molarVolume molar volume in the volume unit of the phase
   * @param direction array that receives the eigenvector of unit length
   * @return the smallest eigenvalue, or NaN if B cannot be calculated
   */
  private double smallestEigenvalue(double temperature, double molarVolume, double[] direction) {
    setState(temperature, molarVolume, z);
    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = 0; j <= i; j++) {
        double value = sqrtZ[i] * sqrtZ[j] * residualHessian(i, j) + (i == j ? 1.0 : 0.0);
        if (Double.isNaN(value) || Double.isInfinite(value)) {
          return Double.NaN;
        }
        stabilityMatrix.set(i, j, value);
        stabilityMatrix.set(j, i, value);
      }
    }
    if (numberOfComponents == 1) {
      direction[0] = 1.0;
      return stabilityMatrix.get(0, 0);
    }
    if (!eigenSolver.decompose(stabilityMatrix)) {
      return Double.NaN;
    }
    int smallest = 0;
    for (int k = 1; k < numberOfComponents; k++) {
      if (eigenSolver.getEigenvalue(k).getReal() < eigenSolver.getEigenvalue(smallest).getReal()) {
        smallest = k;
      }
    }
    DMatrixRMaj vector = eigenSolver.getEigenVector(smallest);
    for (int i = 0; i < numberOfComponents; i++) {
      direction[i] = vector.get(i);
    }
    return eigenSolver.getEigenvalue(smallest).getReal();
  }

  /**
   * Calculates the point on the spinodal at a given density.
   *
   * @param density reduced density B/v
   * @param temperatureGuess starting temperature in Kelvin
   * @param reference critical direction of a neighbouring point, which fixes the sign of the critical direction, or
   * {@code null} to orient it towards higher density
   * @return the spinodal point, or {@code null} if it cannot be calculated
   */
  private SpinodalPoint spinodalPoint(double density, double temperatureGuess, double[] reference) {
    double volume = covolume / density;
    double[] direction = new double[numberOfComponents];
    double x = 1.0 / temperatureGuess;
    double value = smallestEigenvalue(temperatureGuess, volume, direction);
    // Brackets in 1/T: stable at the low end, unstable at the high end.
    double low = 0.0;
    double high = Double.POSITIVE_INFINITY;
    double slope = eigenvalueSlope;
    int iterations = 0;
    while (!(Math.abs(value) < EIGENVALUE_TOLERANCE)) {
      if (Double.isNaN(value) || ++iterations > MAX_ITERATIONS) {
        return null;
      }
      if (value > 0.0) {
        low = x;
      } else {
        high = x;
      }
      // Without a slope from a neighbouring point, use that B is the unit matrix for an ideal gas (1/T = 0).
      double next = slope < 0.0 ? x * (1.0 - value / slope) : (value < 0.5 ? x / (1.0 - value) : 2.0 * x);
      if (!(next > low && next < high)) {
        next = Double.isInfinite(high) ? 2.0 * low : 0.5 * (low + high);
      } else if (next > 2.0 * x) {
        next = 2.0 * x;
      }
      if (next == x) {
        break;
      }
      double nextValue = smallestEigenvalue(1.0 / next, volume, direction);
      slope = (nextValue - value) / (next - x) * next;
      x = next;
      value = nextValue;
    }
    eigenvalueSlope = slope;

    double temperature = 1.0 / x;
    double pressure = phase.getPressure();
    double overlap = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      overlap += direction[i]
          * (reference == null ? sqrtZ[i] * ((ComponentEosInterface) phase.getComponent(i)).getBi() : reference[i]);
    }
    if (overlap < 0.0) {
      for (int i = 0; i < numberOfComponents; i++) {
        direction[i] = -direction[i];
      }
    }
    double cubicForm = cubicForm(temperature, volume, direction);
    if (Double.isNaN(cubicForm)) {
      return null;
    }
    return new SpinodalPoint(density, temperature, pressure, cubicForm, direction, Math.abs(overlap));
  }

  /**
   * Calculates the cubic form c, the third derivative of the Helmholtz energy divided by RT along the critical
   * direction at constant temperature and volume.
   *
   * <p>
   * The ideal part is exact. The residual part is a central difference of the second derivative; F is smooth in the
   * mole numbers also when a component is present as a trace, while the ideal part is not.
   * </p>
   *
   * @param temperature temperature in Kelvin
   * @param molarVolume molar volume in the volume unit of the phase
   * @param direction critical direction
   * @return the cubic form
   */
  private double cubicForm(double temperature, double molarVolume, double[] direction) {
    double ideal = 0.0;
    double step = DIRECTION_STEP;
    for (int i = 0; i < numberOfComponents; i++) {
      if (z[i] > 0.0) {
        ideal -= direction[i] * direction[i] * direction[i] / sqrtZ[i];
        // Keep all mole numbers positive.
        step = Math.min(step, 0.5 * sqrtZ[i] / Math.max(Math.abs(direction[i]), Double.MIN_NORMAL));
      }
    }
    double forward = residualQuadraticForm(temperature, molarVolume, direction, step);
    double backward = residualQuadraticForm(temperature, molarVolume, direction, -step);
    return ideal + (forward - backward) / (2.0 * step);
  }

  /**
   * Calculates the second derivative of F along the critical direction after a step in that direction.
   *
   * @param temperature temperature in Kelvin
   * @param totalVolume volume in the volume unit of the phase
   * @param direction critical direction
   * @param step length of the step
   * @return second derivative of F along the direction
   */
  private double residualQuadraticForm(double temperature, double totalVolume, double[] direction, double step) {
    double[] x = new double[numberOfComponents];
    double moles = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      x[i] = z[i] + step * direction[i] * sqrtZ[i];
      moles += x[i];
    }
    for (int i = 0; i < numberOfComponents; i++) {
      x[i] /= moles;
    }
    // The second derivatives are homogeneous of degree -1, so they are calculated for one mole and divided by moles.
    setState(temperature, totalVolume / moles, x);
    double sum = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      double weight = direction[i] * sqrtZ[i];
      sum += weight * weight * residualHessian(i, i);
      for (int j = 0; j < i; j++) {
        sum += 2.0 * weight * direction[j] * sqrtZ[j] * residualHessian(i, j);
      }
    }
    return sum / moles;
  }

  /**
   * Follows the spinodal in one direction and adds the critical points found.
   *
   * @param start starting point
   * @param sign 1 for increasing and -1 for decreasing density
   * @param stopAtStable true to stop at the first stable critical point
   * @param points list the critical points are added to
   * @return true if the search was stopped at a stable critical point
   */
  private boolean follow(SpinodalPoint start, int sign, boolean stopAtStable, List<CriticalPoint> points) {
    SpinodalPoint previous = start;
    SpinodalPoint beforePrevious = null;
    double step = DENSITY_STEP;
    while (true) {
      if (previous.density <= MIN_DENSITY || previous.density >= MAX_DENSITY) {
        return false;
      }
      double density = Math.min(MAX_DENSITY, Math.max(MIN_DENSITY, previous.density + sign * step));
      double guess = previous.temperature;
      if (beforePrevious != null) {
        // Linear extrapolation of ln(T).
        guess *= Math.pow(previous.temperature / beforePrevious.temperature,
            (density - previous.density) / (previous.density - beforePrevious.density));
      }
      SpinodalPoint next = spinodalPoint(density, guess, previous.direction);
      if (next == null || next.overlap < MIN_OVERLAP) {
        if (step > MIN_DENSITY_STEP) {
          step *= 0.5;
          continue;
        }
        if (next == null) {
          return false;
        }
        // Another eigenvalue has become the smallest one; c is not continuous here.
      } else if (previous.cubicForm == 0.0 || previous.cubicForm * next.cubicForm < 0.0) {
        SpinodalPoint critical = refine(previous, next);
        if (critical != null && critical.pressure > 0.0) {
          boolean stable = isStable(critical);
          points.add(
              new CriticalPoint(critical.temperature, critical.pressure, covolume / critical.density * 1.0e-5, stable));
          if (stable && stopAtStable) {
            return true;
          }
        }
      }
      beforePrevious = previous;
      previous = next;
      step = Math.min(DENSITY_STEP, 2.0 * step);
    }
  }

  /**
   * Locates the zero of c between two spinodal points with a secant method that keeps the root bracketed.
   *
   * @param first spinodal point
   * @param second spinodal point with the opposite sign of c
   * @return the critical point, or {@code null} if c changes sign without being zero
   */
  private SpinodalPoint refine(SpinodalPoint first, SpinodalPoint second) {
    SpinodalPoint left = first;
    SpinodalPoint right = second;
    SpinodalPoint older = first;
    SpinodalPoint newest = second;
    double scale = Math.abs(second.cubicForm - first.cubicForm);
    for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
      double density = newest.density
          - newest.cubicForm * (newest.density - older.density) / (newest.cubicForm - older.cubicForm);
      double lower = Math.min(left.density, right.density);
      double upper = Math.max(left.density, right.density);
      if (!(density > lower && density < upper)) {
        density = 0.5 * (lower + upper);
      }
      double weight = (density - left.density) / (right.density - left.density);
      double guess = left.temperature + weight * (right.temperature - left.temperature);
      SpinodalPoint point = spinodalPoint(density, guess, newest.direction);
      if (point == null) {
        return null;
      }
      double change = Math.abs(point.density - newest.density);
      older = newest;
      newest = point;
      if (point.cubicForm * left.cubicForm > 0.0) {
        left = point;
      } else {
        right = point;
      }
      if (point.cubicForm == 0.0 || change < DENSITY_TOLERANCE * density
          || Math.abs(right.density - left.density) < DENSITY_TOLERANCE * density) {
        return Math.abs(point.cubicForm) < 1.0e-4 * scale ? point : null;
      }
    }
    return null;
  }

  /**
   * Tests a critical point with the tangent plane criterion at its temperature and pressure.
   *
   * @param critical critical point
   * @return false if a phase with a lower tangent plane was found
   */
  private boolean isStable(SpinodalPoint critical) {
    if (numberOfComponents == 1) {
      return true;
    }
    setState(critical.temperature, covolume / critical.density, z);
    double[] feedTerm = new double[numberOfComponents];
    int lightest = -1;
    int heaviest = -1;
    double[] wilson = new double[numberOfComponents];
    for (int i = 0; i < numberOfComponents; i++) {
      if (z[i] <= 0.0) {
        continue;
      }
      phase.getComponent(i).fugcoef(phase);
      feedTerm[i] = Math.log(z[i]) + phase.getComponent(i).getLogFugacityCoefficient();
      double criticalTemperature = phase.getComponent(i).getTC();
      wilson[i] = phase.getComponent(i).getPC() / critical.pressure * Math.exp(5.373
          * (1.0 + phase.getComponent(i).getAcentricFactor()) * (1.0 - criticalTemperature / critical.temperature));
      if (lightest < 0 || criticalTemperature < phase.getComponent(lightest).getTC()) {
        lightest = i;
      }
      if (heaviest < 0 || criticalTemperature > phase.getComponent(heaviest).getTC()) {
        heaviest = i;
      }
    }
    double[] vapour = new double[numberOfComponents];
    double[] liquid = new double[numberOfComponents];
    double[] light = new double[numberOfComponents];
    double[] heavy = new double[numberOfComponents];
    for (int i = 0; i < numberOfComponents; i++) {
      if (z[i] > 0.0) {
        vapour[i] = z[i] * wilson[i];
        liquid[i] = z[i] / wilson[i];
        light[i] = i == lightest ? 1.0 : 1.0e-3 * z[i];
        heavy[i] = i == heaviest ? 1.0 : 1.0e-3 * z[i];
      }
    }
    return !hasLowerTangentPlane(critical, feedTerm, vapour, PhaseType.GAS)
        && !hasLowerTangentPlane(critical, feedTerm, liquid, PhaseType.LIQUID)
        && !hasLowerTangentPlane(critical, feedTerm, light, PhaseType.GAS)
        && !hasLowerTangentPlane(critical, feedTerm, heavy, PhaseType.LIQUID);
  }

  /**
   * Minimizes the modified tangent plane distance from one trial composition by successive substitution.
   *
   * @param critical critical point
   * @param feedTerm logarithm of mole fraction times fugacity coefficient of the feed
   * @param trial mole numbers of the trial phase; overwritten
   * @param root volume root used for the trial phase
   * @return true if the tangent plane distance becomes negative
   */
  private boolean hasLowerTangentPlane(SpinodalPoint critical, double[] feedTerm, double[] trial, PhaseType root) {
    phase.setConstantPhaseVolume(false);
    phase.calcMolarVolume(true);
    phase.setTemperature(critical.temperature);
    for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
      double sum = 0.0;
      for (int i = 0; i < numberOfComponents; i++) {
        sum += trial[i];
      }
      for (int i = 0; i < numberOfComponents; i++) {
        phase.getComponent(i).setx(trial[i] / sum);
      }
      phase.setPressure(critical.pressure);
      phase.init(1.0, numberOfComponents, 1, root, 1.0);
      double distance = 1.0;
      double slope = 0.0;
      double change = 0.0;
      for (int i = 0; i < numberOfComponents; i++) {
        if (z[i] <= 0.0) {
          continue;
        }
        phase.getComponent(i).fugcoef(phase);
        double logFugacityCoefficient = phase.getComponent(i).getLogFugacityCoefficient();
        double gradient = Math.log(trial[i]) + logFugacityCoefficient - feedTerm[i];
        distance += trial[i] * (gradient - 1.0);
        slope += (trial[i] - z[i]) * gradient;
        change += trial[i] * gradient * gradient;
        trial[i] = Math.exp(feedTerm[i] - logFugacityCoefficient);
      }
      if (Double.isNaN(distance)) {
        return false;
      }
      if (distance < -1.0e-8) {
        return true;
      }
      // Michelsen (1982): this ratio approaches one when the trial phase approaches the feed.
      if (change < 1.0e-16 || distance < 1.0e-3 && 2.0 * distance / slope > 0.8) {
        return false;
      }
    }
    return false;
  }

  /** A point on the spinodal. */
  private static final class SpinodalPoint {
    /** Reduced density B/v. */
    private final double density;
    /** Temperature in Kelvin. */
    private final double temperature;
    /** Pressure in bara. */
    private final double pressure;
    /** Cubic form c. */
    private final double cubicForm;
    /** Eigenvector of the smallest eigenvalue. */
    private final double[] direction;
    /** Cosine of the angle to the direction at the neighbouring point. */
    private final double overlap;

    /**
     * Constructor for SpinodalPoint.
     *
     * @param density reduced density B/v
     * @param temperature temperature in Kelvin
     * @param pressure pressure in bara
     * @param cubicForm cubic form c
     * @param direction eigenvector of the smallest eigenvalue
     * @param overlap cosine of the angle to the direction at the neighbouring point
     */
    private SpinodalPoint(double density, double temperature, double pressure, double cubicForm, double[] direction,
        double overlap) {
      this.density = density;
      this.temperature = temperature;
      this.pressure = pressure;
      this.cubicForm = cubicForm;
      this.direction = direction;
      this.overlap = overlap;
    }
  }

  /**
   * A critical point of a fluid.
   *
   * @author esol
   * @version 1.0
   */
  public static final class CriticalPoint implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;
    /** Temperature in Kelvin. */
    private final double temperature;
    /** Pressure in bara. */
    private final double pressure;
    /** Molar volume in m3/mol. */
    private final double molarVolume;
    /** True if no phase with a lower tangent plane was found. */
    private final boolean stable;

    /**
     * Constructor for CriticalPoint.
     *
     * @param temperature temperature in Kelvin
     * @param pressure pressure in bara
     * @param molarVolume molar volume in m3/mol
     * @param stable true if no phase with a lower tangent plane was found
     */
    private CriticalPoint(double temperature, double pressure, double molarVolume, boolean stable) {
      this.temperature = temperature;
      this.pressure = pressure;
      this.molarVolume = molarVolume;
      this.stable = stable;
    }

    /**
     * Returns the critical temperature.
     *
     * @return temperature in Kelvin
     */
    public double getTemperature() {
      return temperature;
    }

    /**
     * Returns the critical pressure.
     *
     * @return pressure in bara
     */
    public double getPressure() {
      return pressure;
    }

    /**
     * Returns the critical volume of the equation of state, without volume correction.
     *
     * @return molar volume in m3/mol
     */
    public double getMolarVolume() {
      return molarVolume;
    }

    /**
     * Tells whether the critical point is stable.
     *
     * @return false if the fluid splits into other phases at this temperature and pressure
     */
    public boolean isStable() {
      return stable;
    }
  }
}
