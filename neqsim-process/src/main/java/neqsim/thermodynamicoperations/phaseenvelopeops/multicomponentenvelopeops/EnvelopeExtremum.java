package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import neqsim.mathlib.linearalgebra.EjmlLinearAlgebra;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Local maximum on a traced two-phase branch, using the continuation equations and their tangent.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class EnvelopeExtremum {
  private static final EjmlLinearAlgebra ALGEBRA = new EjmlLinearAlgebra();
  private final SysNewtonRhapsonPhaseEnvelope equations;
  private final int independent;
  private final int dependent;
  private final double[] tangentRhs;
  private double[] tangent;

  /**
   * Set up the bordered continuation system with either log temperature or log pressure specified.
   *
   * @param fluid detached two-phase state with the starting K values
   * @param maxPressure true for a pressure maximum, false for a temperature maximum
   */
  private EnvelopeExtremum(SystemInterface fluid, boolean maxPressure) {
    int n = fluid.getNumberOfComponents();
    equations = new SysNewtonRhapsonPhaseEnvelope(fluid, 2, n);
    independent = maxPressure ? n : n + 1;
    dependent = maxPressure ? n + 1 : n;
    equations.useAsSpecEq(independent);
    tangentRhs = new double[n + 2];
    tangentRhs[n + 1] = 1.0;
  }

  /**
   * Correct the supplied envelope estimate and commit its coordinates and compositions on success.
   *
   * @param system caller's system
   * @param beta phase fraction at the seed
   * @param point temperature (K) and pressure (bara)
   * @param x tracer phase-one composition
   * @param y tracer phase-zero composition
   * @param maxPressure true to maximize pressure
   */
  static void refine(SystemInterface system, double beta, double[] point, double[] x, double[] y, boolean maxPressure) {
    if (point == null || point.length < 2 || !(point[0] > 0.0 && point[1] > 0.0) || !Double.isFinite(point[0])
        || !Double.isFinite(point[1]) || !(beta >= 0.0 && beta <= 1.0)) {
      throw new IllegalArgumentException("Invalid phase-envelope extremum seed");
    }
    SystemInterface trial = system.clone();
    trial.setTemperature(point[0]);
    trial.setPressure(point[1]);
    trial.init(0);
    int n = trial.getNumberOfComponents();
    // The tracer omits components below its zero-fraction threshold. Preserve their original slots.
    if (x == null || y == null) {
      throw new IllegalArgumentException("Missing phase compositions for envelope extremum");
    }
    // Some trace results retain the original array length and pad the compacted composition with zeros.
    boolean filtered = x.length < n || y.length < n;
    for (int i = 0; i < n && !filtered; i++) {
      filtered = trial.getComponent(i).getz() >= 1e-12 && x[i] == 0.0 && y[i] == 0.0;
    }
    int[] slots = new int[n];
    int seedComponents = 0;
    for (int i = 0; i < n; i++) {
      slots[i] = filtered && trial.getComponent(i).getz() < 1e-12 ? -1 : seedComponents++;
    }
    if (x.length < seedComponents || y.length < seedComponents || seedComponents < 2) {
      throw new IllegalArgumentException("Missing phase compositions for envelope extremum");
    }
    double split = 0.0;
    double xDistance = 0.0;
    double yDistance = 0.0;
    for (int i = 0; i < n; i++) {
      int j = slots[i];
      double k = 1.0;
      if (j >= 0 && trial.getComponent(i).getz() > 0.0) {
        if (!(x[j] > 0.0 && y[j] > 0.0 && Double.isFinite(x[j]) && Double.isFinite(y[j]))) {
          throw new IllegalArgumentException("Invalid phase composition at component " + i);
        }
        k = y[j] / x[j];
        split += Math.abs(x[j] - y[j]);
        xDistance += Math.abs(x[j] - trial.getComponent(i).getz());
        yDistance += Math.abs(y[j] - trial.getComponent(i).getz());
      }
      trial.getPhase(0).getComponent(i).setK(k);
      trial.getPhase(1).getComponent(i).setK(k);
    }
    if (!(split > 1e-7)) {
      throw new IllegalArgumentException("Distinct envelope phase compositions are required");
    }
    // The tracer can exchange roots at the critical point and reverse the tracing direction.
    if (Math.min(beta, 1.0 - beta) < 1e-8) {
      beta = yDistance < xDistance ? Math.max(beta, 1.0 - beta) : Math.min(beta, 1.0 - beta);
    }
    trial.setBeta(beta);
    trial.calc_x_y();
    // Either root assignment can occur after continuation crosses the critical point.
    double gasFirstError = seedFugacityError(trial, true);
    double liquidFirstError = seedFugacityError(trial, false);
    boolean gasFirst = gasFirstError < liquidFirstError || (gasFirstError == liquidFirstError
        && trial.getPhase(0).getMolarVolume() >= trial.getPhase(1).getMolarVolume());
    trial.setPhaseType(0, gasFirst ? PhaseType.GAS : PhaseType.OIL);
    trial.setPhaseType(1, gasFirst ? PhaseType.OIL : PhaseType.GAS);
    EnvelopeExtremum refinement = new EnvelopeExtremum(trial, maxPressure);
    refinement.solve();

    // Install the converged state in canonical gas/liquid order. Keep output arrays in tracer order.
    boolean yIsGas = trial.getPhase(0).getMolarVolume() > trial.getPhase(1).getMolarVolume();
    system.setTemperature(trial.getTemperature());
    system.setPressure(trial.getPressure());
    system.init(0);
    system.setBeta(yIsGas ? beta : 1.0 - beta);
    system.setPhaseType(0, PhaseType.GAS);
    system.setPhaseType(1, PhaseType.OIL);
    for (int i = 0; i < n; i++) {
      double k = trial.getPhase(0).getComponent(i).getK();
      system.getPhase(0).getComponent(i).setK(yIsGas ? k : 1.0 / k);
      system.getPhase(1).getComponent(i).setK(yIsGas ? k : 1.0 / k);
    }
    system.calc_x_y();
    system.init(3);
    point[0] = system.getTemperature();
    point[1] = system.getPressure();
    for (int i = 0; i < n; i++) {
      if (slots[i] >= 0) {
        x[slots[i]] = trial.getPhase(1).getComponent(i).getx();
        y[slots[i]] = trial.getPhase(0).getComponent(i).getx();
      }
    }
  }

  /**
   * Compare EOS root assignments against the supplied equilibrium compositions.
   *
   * @param trial state with the seed compositions
   * @param gasFirst true to assign the gas root to phase zero
   * @return squared log fugacity residual
   */
  private static double seedFugacityError(SystemInterface trial, boolean gasFirst) {
    trial.setPhaseType(0, gasFirst ? PhaseType.GAS : PhaseType.OIL);
    trial.setPhaseType(1, gasFirst ? PhaseType.OIL : PhaseType.GAS);
    trial.init(1);
    double error = 0.0;
    for (int i = 0; i < trial.getNumberOfComponents(); i++) {
      if (trial.getComponent(i).getz() > 0.0) {
        double residual = Math.log(trial.getPhase(0).getComponent(i).getK())
            + trial.getPhase(0).getComponent(i).getLogFugacityCoefficient()
            - trial.getPhase(1).getComponent(i).getLogFugacityCoefficient();
        error += residual * residual;
      }
    }
    return error;
  }

  /**
   * Find a zero of the local envelope slope and verify negative curvature.
   */
  private void solve() {
    double coordinate = equations.u[independent];
    double increment = 1e-4;
    double previousCoordinate = Double.NaN;
    double previousSlope = Double.NaN;
    for (int iteration = 0; iteration < 20; iteration++) {
      double slope = slopeAt(coordinate);
      boolean stationary = Math.abs(slope) < 1e-8;
      double curvature = (slope - previousSlope) / (coordinate - previousCoordinate);
      if (stationary || !(curvature < 0.0) || !Double.isFinite(curvature)) {
        // A secant is sufficient for the search step. Verify a maximum with a fresh local tangent.
        double[] solution = stationary ? equations.u.clone() : null;
        curvature = (slopeAt(coordinate + increment) - slope) / increment;
        if (!(curvature < 0.0) || !Double.isFinite(curvature)) {
          throw new IllegalStateException("Phase-envelope branch lacks negative curvature near the seed");
        }
        if (stationary) {
          System.arraycopy(solution, 0, equations.u, 0, solution.length);
          equations.init();
          return;
        }
      }
      previousCoordinate = coordinate;
      previousSlope = slope;
      coordinate += Math.max(-0.08, Math.min(0.08, -slope / curvature));
    }
    throw new IllegalStateException("Phase-envelope extremum did not converge");
  }

  /**
   * Correct the equilibrium at one fixed log coordinate and differentiate along that branch.
   *
   * @param coordinate specified log temperature or log pressure
   * @return local slope of the other log coordinate
   */
  private double slopeAt(double coordinate) {
    // Predict every equilibrium variable along the last tangent before correcting at the new coordinate.
    if (tangent != null) {
      double delta = coordinate - equations.u[independent];
      for (int i = 0; i < tangent.length; i++) {
        equations.u[i] += delta * tangent[i];
      }
    }
    equations.specVal = coordinate;
    for (int iteration = 0; iteration < 20; iteration++) {
      equations.init();
      equations.setfvec();
      equations.setJac();
      if (ALGEBRA.euclideanNorm(equations.fvec) < 1e-10) {
        double split = 0.0;
        for (int i = 0; i < equations.numberOfComponents; i++) {
          split += Math.abs(equations.system.getPhase(0).getComponent(i).getx()
              - equations.system.getPhase(1).getComponent(i).getx());
        }
        if (!(split > 1e-7)) {
          throw new IllegalStateException("Trivial phase-envelope root");
        }
        tangent = ALGEBRA.solve(equations.Jac, tangentRhs);
        return tangent[dependent];
      }
      double[] step = ALGEBRA.solve(equations.Jac, equations.fvec);
      double scale = Math.max(1.0, ALGEBRA.euclideanNorm(step) / 0.5);
      if (!Double.isFinite(scale)) {
        break;
      }
      for (int i = 0; i < step.length; i++) {
        equations.u[i] -= step[i] / scale;
      }
    }
    throw new IllegalStateException("Local phase-envelope corrector did not converge");
  }
}
