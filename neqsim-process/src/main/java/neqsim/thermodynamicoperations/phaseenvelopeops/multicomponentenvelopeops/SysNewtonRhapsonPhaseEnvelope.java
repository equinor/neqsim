package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import static neqsim.util.util.ArrayUtils.clearArray;
import static neqsim.util.util.ArrayUtils.clearMatrixArray;
import static neqsim.util.util.ArrayUtils.copyArray;
import static neqsim.util.util.ArrayUtils.copyMatrixArray;
import static neqsim.util.util.ArrayUtils.extractColumn;
import static neqsim.util.util.ArrayUtils.infinityNorm;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.mathlib.linearalgebra.EjmlLinearAlgebra;
import neqsim.mathlib.linearalgebra.LinearAlgebraException;
import neqsim.mathlib.linearalgebra.LinearAlgebraOperations;
import neqsim.mathlib.nonlinearsolver.NewtonRhapson;
import neqsim.thermo.system.SystemInterface;

/**
 * Continuation solver for phase-envelope calculations. Working state is stored in primitive arrays and linear systems
 * are solved with EJML. Serialized state from the former Jama-backed layout is not compatible.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class SysNewtonRhapsonPhaseEnvelope implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001L;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(SysNewtonRhapsonPhaseEnvelope.class);

  double sumx = 0;
  double sumy = 0;
  int neq = 0;
  int iter = 0;
  int iter2 = 0;
  int ic02p = -100;
  int ic03p = -100;
  int testcrit = 0;
  int npCrit = 0;
  double beta = 0;
  double ds = 0;
  double dTmax = 10;
  double dPmax = 10;
  double TC1 = 0;
  double TC2 = 0;
  double PC1 = 0;
  double PC2 = 0;
  double specVal = 0.0;
  int lc = 0;
  int hc = 0;
  double sumlnKvals;
  double[][] Jac;
  double[] fvec;
  double[] u;
  double[] uold;
  double[] uolder;
  double[] ucrit;
  double[] ucritold;
  double[][] Xgij;
  SystemInterface system;
  int numberOfComponents;
  int speceq = 0;
  double[][] a = new double[4][4];
  double[] dxds = null;
  double[] s = new double[4];
  double[] xg;
  double[] xcoef;
  private static final LinearAlgebraOperations ALGEBRA = new EjmlLinearAlgebra();
  NewtonRhapson solver;
  boolean etterCP = false;
  boolean etterCP2 = false;
  boolean calcCP = false;
  boolean ettercricoT = false;
  double[] xcoefOld;
  double sign = 1.0;
  double dt;
  double dp;
  double norm;
  double vol = Math.pow(10, 5);
  double volold = Math.pow(10, 5);
  double volold2 = Math.pow(10, 5);

  /**
   * Largest |ln K| of the reference component at which a point adjoining a critical point is converged. Closer to the
   * critical point the trivial solution K = 1 attracts the Newton corrector, so the tracer lands at this distance and
   * then steps to the mirrored position on the other side.
   */
  static final double CRITICAL_LNK = 0.04;
  /**
   * Relative difference between the molar volumes of the two phases that also bounds the landing distance. ln K is
   * small along the whole envelope of a mixture of similar components, where {@link #CRITICAL_LNK} alone would land far
   * from the critical point; the volume difference vanishes only there.
   */
  static final double CRITICAL_VOLUME_GAP = 0.02;
  /** Fraction of |ln K| of the reference component left by a step that counts as closing in on a critical point. */
  private static final double CRITICAL_APPROACH = 0.75;
  /**
   * Smallest accepted ratio of the converged to the predicted ln K of the reference component. A smaller or negative
   * ratio means that the corrector collapsed towards the trivial solution or crossed a critical point unplanned.
   */
  private static final double COLLAPSE_FRACTION = 0.2;
  /**
   * Share of the volume difference between the phases that must be left where ln K passes zero for an azeotrope. The
   * volume difference vanishes at a critical point and hardly changes near an azeotrope.
   */
  private static final double AZEOTROPE_VOLUME_SHARE = 0.8;
  /**
   * Smallest relative volume difference between gas and liquid at which an azeotrope is recognized. Two dense phases at
   * high pressure can differ by a few percent while ln K goes to zero at a steep critical point.
   */
  private static final double AZEOTROPE_VOLUME_GAP = 0.1;
  /** Number of progressively longer jumps attempted before a critical passage is abandoned. */
  private static final int CRITICAL_JUMP_RETRIES = 6;
  /** Step growth after a point that converged in fewer than three Newton iterations. */
  private static final double STEP_GROWTH = 2.0;
  /** Step growth for a model whose tangents do not match its points, where the corrector converges linearly. */
  private static final double CAUTIOUS_STEP_GROWTH = 1.1;
  /**
   * True while the system holds the evaluated state of the last accepted point, so that the next step can take its
   * Jacobian without evaluating the equation of state again.
   */
  private boolean acceptedStateEvaluated = false;
  /**
   * Smallest share of a tangent along the specification variable, relative to its largest component, for which the
   * tangent defines the other variables as differentiable functions of that variable.
   */
  private static final double MIN_TANGENT_SHARE = 0.1;
  /** Tangent of the envelope at the point before the current one, in the scaling it was computed with. */
  private double[] previousTangent = null;
  /**
   * Largest share of the last step that the two tangents at its ends may fail to account for. The trapezoidal rule over
   * a step of a smooth curve leaves a share of second order in the step, a few percent at most.
   */
  private static final double TANGENT_DEFECT = 0.25;
  /** Error of the tangent predictor, relative to that of the point predictor, above which it is set aside. */
  private static final double PREDICTOR_ERROR_RATIO = 4.0;
  /** Error of a predictor below which the corrector converges in one iteration whichever predictor is used. */
  private static final double PREDICTOR_ERROR_FLOOR = 1.0e-6;
  /** True if the tangents at the last two accepted points can be used to predict the next point. */
  private boolean tangentsTrusted = false;
  /** False after a point that the predictor through the accepted points alone predicted clearly better. */
  private boolean tangentPredictorReliable = true;
  /** Prediction of the pending point from the last two points and their tangents, or null if there is none. */
  private double[] tangentPrediction = null;
  /** Prediction of the pending point from the accepted points alone, or null if there is none. */
  private double[] pointPrediction = null;
  /** True to pass critical points with a controlled jump instead of plain continuation. */
  private boolean criticalPassage = false;
  /** Signed relative volume difference between the phases at the last accepted point. */
  private double volumeGap = Double.NaN;
  /** Signed relative volume difference between the phases at the point before the last accepted one. */
  private double previousVolumeGap = Double.NaN;
  /** True while the pending step is a jump across a critical point. */
  boolean criticalStep = false;
  /** True if the last accepted point lies on the other side of a critical point than its predecessor. */
  private boolean crossedCriticalPoint = false;
  /** True if the last accepted point lies across a critical point from the one before it. */
  private boolean lastIntervalHoldsCriticalPoint = false;
  /** Position of the last converged extremum between the two points around it, from zero to one. */
  private double extremumPosition = Double.NaN;
  /** True until the first step after a critical point has been predicted. */
  private boolean pastCriticalPoint = false;
  /** True if the last failed point was a jump across a critical point. */
  private boolean criticalPassageFailed = false;
  /** Fraction of the last jump across a critical point that lies before it. */
  private double criticalJumpFraction = 0.5;
  /** Variables at the last located critical point (ln K = 0, ln T, ln P). */
  private double[] criticalState = null;

  /**
   * Constructor for sysNewtonRhapsonPhaseEnvelope.
   */
  public SysNewtonRhapsonPhaseEnvelope() {
  }

  /**
   * Constructor for sysNewtonRhapsonPhaseEnvelope.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param numberOfPhases a int
   * @param numberOfComponents a int
   */
  public SysNewtonRhapsonPhaseEnvelope(SystemInterface system, int numberOfPhases, int numberOfComponents) {
    this.system = system;
    this.numberOfComponents = numberOfComponents;
    neq = numberOfComponents + 2;
    Jac = new double[neq][neq]; // this is the jacobian of the system of equations
    fvec = new double[neq]; // this is the system of equations
    u = new double[neq]; // this is the vector of variables
    Xgij = new double[neq][4];
    setu();
    uold = copyArray(u);
    findSpecEqInit();
    solver = new NewtonRhapson();
    solver.setOrder(3);
  }

  /**
   * setfvec22.
   */
  public void setfvec22() {
    for (int i = 0; i < numberOfComponents; i++) {
      fvec[i] = Math
          .log(system.getPhase(0).getComponent(i).getFugacityCoefficient() * system.getPhase(0).getComponent(i).getx())
          - Math.log(
              system.getPhase(1).getComponent(i).getFugacityCoefficient() * system.getPhase(1).getComponent(i).getx());
    }
    double fsum = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      fsum += system.getPhase(0).getComponent(i).getx() - system.getPhase(1).getComponent(i).getx();
    }
    fvec[numberOfComponents] = fsum;
    fvec[numberOfComponents] = sumy - sumx;
    fvec[numberOfComponents + 1] = u[speceq] - specVal;
  }

  /**
   * Setter for the field <code>fvec</code>.
   */
  public void setfvec() {
    for (int i = 0; i < numberOfComponents; i++) {
      fvec[i] = u[i] + system.getPhase(0).getComponent(i).getLogFugacityCoefficient()
          - system.getPhase(1).getComponent(i).getLogFugacityCoefficient();
    }
    fvec[numberOfComponents] = sumy - sumx;
    fvec[numberOfComponents + 1] = u[speceq] - specVal;
  }

  /**
   * findSpecEqInit.
   */
  public void findSpecEqInit() {
    speceq = 0;
    int speceqmin = 0;

    system.getPhase(0).getComponents()[numberOfComponents - 1].getPC();
    system.getPhase(0).getComponents()[numberOfComponents - 1].getTC();
    system.getPhase(0).getComponents()[numberOfComponents - 1].getAcentricFactor();

    for (int i = 0; i < numberOfComponents; i++) {
      if (system.getComponent(i).getz() < 1e-10) {
        continue;
      }
      if (system.getPhase(0).getComponent(i).getTC() > system.getPhase(0).getComponent(speceq).getTC()) {
        speceq = system.getPhase(0).getComponent(i).getComponentNumber();
        specVal = u[i];
        hc = i;
      }
      if (system.getPhase(0).getComponent(i).getTC() < system.getPhase(0).getComponent(speceqmin).getTC()) {
        speceqmin = system.getPhase(0).getComponent(i).getComponentNumber();
        lc = i;
      }
    }
  }

  /**
   * findSpecEq.
   */
  public void findSpecEq() {
    double max = 0;
    double max2 = 0.;
    int speceq2 = 0;

    for (int i = 0; i < numberOfComponents + 2; i++) {
      double testVal = Math.abs((Math.exp(u[i]) - Math.exp(uold[i])) / Math.exp(uold[i]));

      // the most sensitive variable is calculated not by the difference,
      // but from the sensibility vector in the original Michelsen code

      if (testVal > max) {
        speceq = i;
        specVal = u[i];
        max = testVal;
      }

      testVal = Math.abs(dxds[i]);

      if (testVal > max2) {
        speceq2 = i;
        // double specVal2 = u.get(i, 0);
        max2 = testVal;
      }
    }

    if (Double.isNaN(dxds[1])) {
      speceq2 = numberOfComponents + 3;
    }

    if (speceq != speceq2) {
      speceq = speceq2;
    }
  }

  /**
   * useAsSpecEq.
   *
   * @param i a int
   */
  public void useAsSpecEq(int i) {
    speceq = i;
    specVal = u[i];
    logger.debug("Enforced specification variable {} at {}", speceq, specVal);
  }

  /**
   * calc_x_y.
   */
  public final void calc_x_y() {
    sumx = 0;
    sumy = 0;
    for (int j = 0; j < system.getNumberOfPhases(); j++) {
      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        if (j == 0) {
          sumy += system.getPhase(j).getComponent(i).getK() * system.getPhase(j).getComponent(i).getz()
              / (1.0 - system.getBeta(0) + system.getBeta(0) * system.getPhase(0).getComponent(i).getK());
        }
        if (j == 1) {
          sumx += system.getPhase(0).getComponent(i).getz()
              / (1.0 - system.getBeta(0) + system.getBeta(0) * system.getPhase(0).getComponent(i).getK());
        }
      }
    }
  }

  /**
   * setJac2.
   */
  public void setJac2() {
    clearMatrixArray(Jac);
    double dij = 0.0;
    double[] dxidlnk = new double[numberOfComponents];
    double[] dyidlnk = new double[numberOfComponents];
    double tempJ = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      dxidlnk[i] = -system.getBeta() * system.getPhase(1).getComponent(i).getx()
          * system.getPhase(0).getComponent(i).getx() / system.getPhase(0).getComponent(i).getz();
      dyidlnk[i] = system.getPhase(0).getComponent(i).getx() + system.getPhase(1).getComponent(i).getK() * dxidlnk[i];
    }
    for (int i = 0; i < numberOfComponents; i++) {
      double dlnxdlnK = -1.0 / (1.0 + system.getBeta() * system.getPhase(0).getComponent(i).getK() - system.getBeta())
          * system.getBeta() * system.getPhase(0).getComponent(i).getK();
      double dlnydlnK = 1.0
          - 1.0 / (system.getPhase(0).getComponent(i).getK() * system.getBeta() + 1 - system.getBeta())
              * system.getBeta() * system.getPhase(0).getComponent(i).getK();
      for (int j = 0; j < numberOfComponents; j++) {
        dij = i == j ? 1.0 : 0.0; // Kroneckers deltaget
        tempJ = -dij + dij * dlnydlnK - dij * dlnxdlnK;
        Jac[i][j] = tempJ;
      }
      tempJ = system.getTemperature()
          * (system.getPhase(0).getComponent(i).getdfugdt() - system.getPhase(1).getComponent(i).getdfugdt());
      Jac[i][numberOfComponents] = tempJ;
      tempJ = system.getPressure()
          * (system.getPhase(0).getComponent(i).getdfugdp() - system.getPhase(1).getComponent(i).getdfugdp());
      Jac[i][numberOfComponents + 1] = tempJ;
      Jac[numberOfComponents][i] = dyidlnk[i] - dxidlnk[i];
    }
    Jac[numberOfComponents + 1][speceq] = 1.0;
  }

  /**
   * setJac.
   */
  public void setJac() {
    clearMatrixArray(Jac);
    double dij = 0.0;
    double[] dxidlnk = new double[numberOfComponents];
    double[] dyidlnk = new double[numberOfComponents];
    double tempJ = 0.0;
    double vapor = system.getBeta();
    double liquid = 1.0 - vapor;
    for (int i = 0; i < numberOfComponents; i++) {
      double k = system.getPhase(0).getComponent(i).getK();
      double denominator = liquid + vapor * k;
      double x = system.getPhase(0).getComponent(i).getz() / denominator;
      // Differentiate x = z / D and y = K x without subtracting nearly equal terms at the dew end.
      dxidlnk[i] = -x * ((vapor * k) / denominator);
      dyidlnk[i] = (x * k) * (liquid / denominator);
    }
    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = 0; j < numberOfComponents; j++) {
        dij = i == j ? 1.0 : 0.0; // Kroneckers delta
        tempJ = dij + system.getPhase(0).getComponent(i).getdfugdx(j) * dyidlnk[j]
            - system.getPhase(1).getComponent(i).getdfugdx(j) * dxidlnk[j];
        Jac[i][j] = tempJ;
      }
      tempJ = system.getTemperature()
          * (system.getPhase(0).getComponent(i).getdfugdt() - system.getPhase(1).getComponent(i).getdfugdt());
      Jac[i][numberOfComponents] = tempJ;
      tempJ = system.getPressure()
          * (system.getPhase(0).getComponent(i).getdfugdp() - system.getPhase(1).getComponent(i).getdfugdp());
      Jac[i][numberOfComponents + 1] = tempJ;
      Jac[numberOfComponents][i] = dyidlnk[i] - dxidlnk[i];
      Jac[numberOfComponents + 1][i] = 0.0;
    }
    Jac[numberOfComponents + 1][speceq] = 1.0;
  }

  /**
   * Setter for the field <code>u</code>.
   */
  public void setu() {
    for (int i = 0; i < numberOfComponents; i++) {
      u[i] = Math.log(system.getPhase(0).getComponent(i).getK());
    }
    u[numberOfComponents] = Math.log(system.getTemperature());
    u[numberOfComponents + 1] = Math.log(system.getPressure());
  }

  /**
   * init.
   */
  public void init() {
    acceptedStateEvaluated = false;
    for (int i = 0; i < numberOfComponents; i++) {
      system.getPhase(0).getComponent(i).setK(Math.exp(u[i]));
      system.getPhase(1).getComponent(i).setK(Math.exp(u[i]));
    }
    system.setTemperature(Math.exp(u[numberOfComponents]));
    system.setPressure(Math.exp(u[numberOfComponents + 1]));

    calc_x_y();
    system.calc_x_y();
    system.init(3);
  }

  /**
   * Computes a continuation tangent without advancing beyond the last accepted equilibrium state.
   *
   * @return the tangent for the current specification
   * @throws IllegalStateException when the branch has no usable tangent
   */
  private double[] continuationTangent() {
    try {
      return ALGEBRA.solve(Jac, fvec);
    } catch (LinearAlgebraException ex) {
      throw new IllegalStateException("Phase envelope has no usable continuation tangent at " + system.getTemperature()
          + " K and " + system.getPressure() + " bara", ex);
    }
  }

  /**
   * Predicts the next point on the current equilibrium branch.
   *
   * @param np one-based point number
   * @throws IllegalStateException when the branch has no usable tangent
   */
  public void calcInc(int np) {
    // First we need the sensitivity vector dX/dS
    // calculates the sensitivity vector and stores the xgij matrix

    criticalStep = false;
    lastIntervalHoldsCriticalPoint = crossedCriticalPoint;
    crossedCriticalPoint = false;
    criticalPassageFailed = false;
    if (!acceptedStateEvaluated) {
      init();
    }
    previousVolumeGap = volumeGap;
    volumeGap = signedVolumeGap();

    if (np < 5) {
      // for the first five points use as spec eq the nc+1
      // which is pressure

      setu();
      speceq = numberOfComponents + 1;
      specVal = u[speceq];
      setJac();
      clearArray(fvec);
      fvec[speceq] = 1.0;
      previousTangent = dxds;
      dxds = continuationTangent();
      double dp = 0.1;
      ds = dp / dxds[numberOfComponents + 1];

      for (int row = 0; row < neq; row++) {
        Xgij[row][np - 1] = u[row];
      }
      u = ALGEBRA.add(u, ALGEBRA.scale(dxds, ds));
      specVal = u[speceq];
    } else {
      // for the rest of the points use as spec eq the most sensitive variable
      int intsign;
      if (pastCriticalPoint) {
        // The last tangent belongs to the far side of the critical point, where temperature and pressure can pass
        // an extremum. ln K of the reference component is monotone through it, so keep it as specification.
        pastCriticalPoint = false;
      } else {
        int speceqOld = speceq;
        findSpecEq();
        if (speceq == numberOfComponents + 3) {
          speceq = speceqOld;
        }
      }

      setfvec();
      setJac();
      clearArray(fvec);
      fvec[numberOfComponents + 1] = 1.0;

      // calculate the dxds of the system
      previousTangent = dxds;
      dxds = continuationTangent();

      tangentsTrusted = tangentPredictorReliable && tangentsMatchLastStep();
      double along = 0.0;
      if (tangentsTrusted) {
        // Step along the tangent in the direction that continues the last chord. The tangent of this point is the
        // only one that is right where the specification variable is about to pass an extremum; the sign of a
        // single variable, or of the tangent at the previous point, sends the trace back along itself there.
        for (int j = 0; j < neq; j++) {
          along += dxds[j] * (u[j] - Xgij[j][3]);
        }
      } else {
        // Without a reliable tangent the specification variable continues the way it moved over the last step.
        along = (u[speceq] - Xgij[speceq][3]) * dxds[speceq];
      }
      if (along != 0.0 && Double.isFinite(along)) {
        ds = Math.signum(along) * Math.abs(ds);
      }

      // manipulate stepsize according to the number of iterations of the previous
      // point
      ds *= iter > 6 ? 0.5
          : iter > 4 ? 0.7 : iter == 4 ? 0.9 : iter == 3 ? 1.0 : tangentsTrusted ? STEP_GROWTH : CAUTIOUS_STEP_GROWTH;

      // Now we check wheater this ds is greater than dTmax and dPmax.
      intsign = Math.round(Math.round(ds * 100000000));
      int sign2 = Integer.signum(intsign);

      if ((1 + dTmax / system.getTemperature()) < Math.exp(dxds[numberOfComponents] * ds)) {
        // logger.info("too high dT");
        ds = Math.log(1 + dTmax / system.getTemperature()) / dxds[numberOfComponents];
      } else if ((1 - dTmax / system.getTemperature()) > Math.exp(dxds[numberOfComponents] * ds)) {
        // logger.info("too low dT");
        ds = Math.log(1 - dTmax / system.getTemperature()) / dxds[numberOfComponents];
      } else if ((1 + dPmax / system.getPressure()) < Math.exp(dxds[numberOfComponents + 1] * ds)) {
        // logger.info("too low dP");
        ds = Math.log(1 + dPmax / system.getPressure()) / dxds[numberOfComponents + 1];
      } else if ((1 - dPmax / system.getPressure()) > Math.exp(dxds[numberOfComponents + 1] * ds)) {
        // logger.info("too low dP");
        ds = Math.log(1 - dPmax / system.getPressure()) / dxds[numberOfComponents + 1];
      }
      ds = sign2 * Math.abs(ds);

      // store the values of the solution for the last 5 iterations
      for (int row = 0; row < neq; row++) {
        System.arraycopy(Xgij[row], 1, Xgij[row], 0, 3);
        Xgij[row][3] = u[row];
      }
      System.arraycopy(Xgij[speceq], 0, s, 0, 4);

      // calculate next u
      calcInc2(np);
      limitPredictedStep(np);
      if (criticalPassage && numberOfComponents > 1) {
        planCriticalPassage(np);
      }
    }
    // since you are calculating the next point the previous iterations should be
    // zero
    iter = 0;
    iter2 = 0;
  }

  /**
   * calcInc2.
   *
   * @param np a int
   */
  public void calcInc2(int np) {
    // Here we calcualte the estimate of the next point from the polynomial.
    for (int i = 0; i < 4; i++) {
      a[i][0] = 1.0;
      a[i][1] = s[i];
      a[i][2] = s[i] * s[i];
      a[i][3] = a[i][2] * s[i];
    }

    // finds the estimate of the next point of the envelope that corresponds
    // to the most specified equation
    double sny;
    sny = ds * dxds[speceq] + s[3];
    specVal = sny;

    // Both predictors are evaluated at every step, so that the accepted point can tell which one to rely on.
    tangentPrediction = predictWithTangents(sny);
    pointPrediction = predictFromPoints(sny) ? copyArray(u) : null;
    if (tangentPrediction != null && tangentsTrusted) {
      u = copyArray(tangentPrediction);
      specVal = sny;
    }
  }

  /**
   * Predict the next point with the polynomial through the accepted points, with the specification variable as
   * parameter, and store it in {@code u}. Where the points do not define such a polynomial the step follows the tangent
   * instead.
   *
   * @param sny value of the specification variable at the next point
   * @return true if the prediction comes from the points alone
   */
  private boolean predictFromPoints(double sny) {
    // A variable is a function of the specification variable only over a monotone run of it. The history is not
    // monotone when the specification has just changed to a variable that passed an extremum, and a cubic through
    // such points predicts a state on the wrong side of the extremum.
    int first = 3;
    while (first > 0 && (s[first] - s[first - 1]) * (s[3] - s[2]) > 0.0) {
      first--;
    }
    if (first == 1) {
      for (int j = 0; j < neq; j++) {
        u[j] = 0.0;
        for (int i = 1; i < 4; i++) {
          double weight = 1.0;
          for (int k = 1; k < 4; k++) {
            if (k != i) {
              weight *= (sny - s[k]) / (s[i] - s[k]);
            }
          }
          u[j] += weight * Xgij[j][i];
        }
      }
      return true;
    } else if (first > 1) {
      u = ALGEBRA.add(extractColumn(Xgij, 3), ALGEBRA.scale(dxds, ds));
      specVal = u[speceq];
      return false;
    }

    // finds the estimate of the next point of the envelope that corresponds
    // to all the equations
    for (int j = 0; j < neq; j++) {
      xg = copyArray(Xgij[j]);
      try {
        xcoef = ALGEBRA.solve(a, xg);
      } catch (Exception ex) {
        // Repeated specification values can make the cubic history singular. The local tangent remains a valid
        // predictor and does not borrow another variable's polynomial coefficients.
        u = ALGEBRA.add(extractColumn(Xgij, 3), ALGEBRA.scale(dxds, ds));
        specVal = u[speceq];
        return false;
      }
      u[j] = xcoef[0] + sny * (xcoef[1] + sny * (xcoef[2] + sny * xcoef[3]));
    }
    xcoefOld = copyArray(xcoef);
    return true;
  }

  /**
   * Shorten the step until the predicted point is within the largest temperature and pressure change. The limit applied
   * before the prediction follows the tangent, which underestimates the change where the envelope curves.
   *
   * @param np point number along the envelope
   */
  private void limitPredictedStep(int np) {
    double temperature = Math.exp(Xgij[numberOfComponents][3]);
    double pressure = Math.exp(Xgij[numberOfComponents + 1][3]);
    for (int pass = 0; pass < 3; pass++) {
      double excess = Math.max(Math.abs(Math.exp(u[numberOfComponents]) - temperature) / dTmax,
          Math.abs(Math.exp(u[numberOfComponents + 1]) - pressure) / dPmax);
      if (!(excess > 1.0)) {
        return;
      }
      ds /= excess;
      calcInc2(np);
    }
  }

  /**
   * Check the tangents at the last two accepted points against the step between them. Call before the current point is
   * added to the history.
   *
   * <p>
   * The tangents come from the Jacobian, the step from two converged points. A model whose fugacity derivatives are
   * approximate still converges to the right points, but its tangents do not integrate to the step, and a predictor
   * built on them is worse than one built on the points alone.
   * </p>
   *
   * @return true if the mean of the two tangents, scaled to the step, reproduces the step
   */
  private boolean tangentsMatchLastStep() {
    if (previousTangent == null) {
      return false;
    }
    double stepSquare = 0.0;
    double startAlong = 0.0;
    double endAlong = 0.0;
    double startSquare = 0.0;
    double endSquare = 0.0;
    for (int j = 0; j < neq; j++) {
      double step = u[j] - Xgij[j][3];
      stepSquare += step * step;
      startAlong += previousTangent[j] * step;
      endAlong += dxds[j] * step;
      startSquare += previousTangent[j] * previousTangent[j];
      endSquare += dxds[j] * dxds[j];
    }
    if (!(stepSquare > 0.0) || !(Math.abs(startAlong) > MIN_TANGENT_SHARE * Math.sqrt(startSquare * stepSquare))
        || !(Math.abs(endAlong) > MIN_TANGENT_SHARE * Math.sqrt(endSquare * stepSquare))) {
      return false;
    }
    double defectSquare = 0.0;
    for (int j = 0; j < neq; j++) {
      double defect = u[j] - Xgij[j][3] - 0.5 * stepSquare * (previousTangent[j] / startAlong + dxds[j] / endAlong);
      defectSquare += defect * defect;
    }
    return defectSquare <= TANGENT_DEFECT * TANGENT_DEFECT * stepSquare;
  }

  /**
   * Predict the next point with the cubic Hermite polynomial through the last two accepted points and their tangents,
   * with the specification variable as parameter.
   *
   * <p>
   * The tangent is available at every accepted point from the Jacobian of the converged state. Two points with tangents
   * give the same order as a cubic through four points with a third of the stencil, so the predictor is more accurate
   * for a given step and needs no long history after a change of specification variable or a critical point.
   * </p>
   *
   * @param target value of the specification variable at the next point
   * @return the predicted variables, or null if the two points do not define the variables as functions of the
   * specification variable
   */
  private double[] predictWithTangents(double target) {
    if (previousTangent == null) {
      return null;
    }
    double start = Xgij[speceq][2];
    double end = Xgij[speceq][3];
    double length = end - start;
    double startSlope = previousTangent[speceq];
    double endSlope = dxds[speceq];
    // The specification variable must keep its direction, and neither tangent may be nearly normal to it.
    if (!(Math.abs(length) > 1.0e-10) || !((target - end) * length > 0.0)
        || !(Math.abs(startSlope) >= MIN_TANGENT_SHARE * infinityNorm(previousTangent))
        || !(Math.abs(endSlope) >= MIN_TANGENT_SHARE * infinityNorm(dxds))) {
      return null;
    }
    double t = (target - start) / length;
    double startValue = (2.0 * t - 3.0) * t * t + 1.0;
    double startTangent = ((t - 2.0) * t + 1.0) * t * length / startSlope;
    double endValue = (3.0 - 2.0 * t) * t * t;
    double endTangent = (t - 1.0) * t * t * length / endSlope;
    double[] predicted = new double[neq];
    for (int j = 0; j < neq; j++) {
      predicted[j] = startValue * Xgij[j][2] + startTangent * previousTangent[j] + endValue * Xgij[j][3]
          + endTangent * dxds[j];
      if (!Double.isFinite(predicted[j])) {
        return null;
      }
    }
    predicted[speceq] = target;
    return predicted;
  }

  /**
   * Compare the two predictions of the point that was just accepted. Tangents from a Jacobian that is only approximate
   * put the tangent predictor off by a share of the step, however short the step, while the predictor through the
   * points stays accurate; the corrector then converges slowly from the worse start.
   */
  private void rankPredictors() {
    if (tangentPrediction == null || pointPrediction == null) {
      return;
    }
    double tangentError = ALGEBRA.euclideanNorm(ALGEBRA.subtract(u, tangentPrediction));
    double pointError = ALGEBRA.euclideanNorm(ALGEBRA.subtract(u, pointPrediction));
    tangentPredictorReliable = tangentError <= Math.max(PREDICTOR_ERROR_RATIO * pointError, PREDICTOR_ERROR_FLOOR);
  }

  /**
   * Converge the point of highest temperature or pressure between the last two accepted points, if the envelope has one
   * there. Call after {@link #calcInc(int)}, which supplies the tangent at the last accepted point, and before
   * {@link #solve(int)}.
   *
   * <p>
   * The highest traced point underestimates an extremum by up to the curvature times the squared step over eight. The
   * tangents at the two points bracket the extremum where the slope changes sign; the Hermite polynomial through them
   * locates it, and one corrector solve with the other coordinate specified makes it a point of the envelope. The
   * pending continuation step is not changed.
   * </p>
   *
   * @param np number of the point that is about to be solved
   * @param pressure true for the highest pressure, false for the highest temperature
   * @return true if the system holds the converged extremum
   */
  boolean solveExtremum(int np, boolean pressure) {
    int end = Math.min(np - 1, 3);
    if (!tangentsTrusted || end < 1 || numberOfComponents < 2 || lastIntervalHoldsCriticalPoint) {
      return false;
    }
    int start = end - 1;
    // The chord is the common parameter: zero at the first point and one at the second.
    double chordSquare = 0.0;
    double startAlong = 0.0;
    double endAlong = 0.0;
    double startSquare = 0.0;
    double endSquare = 0.0;
    for (int j = 0; j < neq; j++) {
      double chord = Xgij[j][end] - Xgij[j][start];
      chordSquare += chord * chord;
      startAlong += previousTangent[j] * chord;
      endAlong += dxds[j] * chord;
      startSquare += previousTangent[j] * previousTangent[j];
      endSquare += dxds[j] * dxds[j];
    }
    if (!(chordSquare > 0.0) || !(Math.abs(startAlong) > 0.1 * Math.sqrt(startSquare * chordSquare))
        || !(Math.abs(endAlong) > 0.1 * Math.sqrt(endSquare * chordSquare))) {
      return false;
    }
    double startScale = chordSquare / startAlong;
    double endScale = chordSquare / endAlong;
    int variable = pressure ? numberOfComponents + 1 : numberOfComponents;
    double startSlope = previousTangent[variable] * startScale;
    double endSlope = dxds[variable] * endScale;
    if (!(startSlope > 0.0 && endSlope < 0.0)) {
      return false;
    }
    // Zero of the derivative of the Hermite cubic; the sign change guarantees one in the interval.
    double rise = Xgij[variable][end] - Xgij[variable][start];
    double cubic = startSlope + endSlope - 2.0 * rise;
    double quadratic = 3.0 * rise - 2.0 * startSlope - endSlope;
    double t;
    if (Math.abs(cubic) < 1.0e-12 * (startSlope - endSlope)) {
      t = -startSlope / (2.0 * quadratic);
    } else {
      double discriminant = quadratic * quadratic - 3.0 * cubic * startSlope;
      if (!(discriminant >= 0.0)) {
        return false;
      }
      t = (-quadratic - Math.sqrt(discriminant)) / (3.0 * cubic);
      if (!(t > 0.0 && t < 1.0)) {
        t = (-quadratic + Math.sqrt(discriminant)) / (3.0 * cubic);
      }
    }
    if (!(t > 0.0 && t < 1.0)) {
      return false;
    }
    extremumPosition = t;
    double startValue = (2.0 * t - 3.0) * t * t + 1.0;
    double startTangent = ((t - 2.0) * t + 1.0) * t * startScale;
    double endValue = (3.0 - 2.0 * t) * t * t;
    double endTangent = (t - 1.0) * t * t * endScale;
    double[] estimate = new double[neq];
    for (int j = 0; j < neq; j++) {
      estimate[j] = startValue * Xgij[j][start] + startTangent * previousTangent[j] + endValue * Xgij[j][end]
          + endTangent * dxds[j];
    }

    double[] pending = u;
    int pendingSpecification = speceq;
    double pendingValue = specVal;
    boolean converged = false;
    if (criticalStep) {
      // The phase types are already exchanged for the pending jump; the interval lies before the critical point.
      system.invertPhaseTypes();
    }
    try {
      // The extremum of one coordinate is a regular point with the other coordinate specified.
      u = estimate;
      speceq = pressure ? numberOfComponents : numberOfComponents + 1;
      specVal = u[speceq];
      init();
      setfvec();
      for (int iteration = 0; iteration < 6 && !converged; iteration++) {
        setJac();
        double[] correction = ALGEBRA.solve(Jac, fvec);
        double correctionNorm = ALGEBRA.euclideanNorm(correction);
        // The estimate is accurate to the fourth order of the step; a large correction leads elsewhere.
        if (!(correctionNorm < 0.1)) {
          break;
        }
        u = ALGEBRA.subtract(u, correction);
        init();
        setfvec();
        converged = correctionNorm < 1.0e-5 && ALGEBRA.euclideanNorm(fvec) < 1.0e-8;
      }
      converged = converged && isPhysicalPoint() && u[variable] >= Math.max(Xgij[variable][start], Xgij[variable][end]);
    } finally {
      u = pending;
      speceq = pendingSpecification;
      specVal = pendingValue;
      if (criticalStep) {
        system.invertPhaseTypes();
      }
    }
    return converged;
  }

  /**
   * Position of the extremum that {@link #solveExtremum(int, boolean)} last converged.
   *
   * @return fraction of the way from the point before the last accepted point to that point
   */
  double getExtremumPosition() {
    return extremumPosition;
  }

  /**
   * Replace a predicted step that would end at or beyond a critical point with a controlled passage.
   *
   * <p>
   * All ln K vanish together at a critical point, where the equilibrium equations also admit the trivial solution. The
   * component with the largest |ln K| is therefore used as specification variable: the tracer first lands at
   * {@link #CRITICAL_LNK}, or where the phase volumes differ by {@link #CRITICAL_VOLUME_GAP} if that is closer, then
   * steps to the mirrored value of ln K on the far side with the phase types exchanged. Reference: Michelsen, Fluid
   * Phase Equilibria 4 (1980) 1-10.
   * </p>
   *
   * @param np point number along the envelope
   */
  private void planCriticalPassage(int np) {
    int reference = 0;
    for (int i = 1; i < numberOfComponents; i++) {
      if (Math.abs(Xgij[i][3]) > Math.abs(Xgij[reference][3])) {
        reference = i;
      }
    }
    double current = Xgij[reference][3];
    double predicted = u[reference];
    double distance = Math.abs(current);
    double gap = Math.abs(volumeGap);
    if (!Double.isFinite(predicted) || !(gap > 0.0) || distance < 1.0e-6 || approachesAzeotrope(reference)) {
      return;
    }
    // ln K of the reference component and the volume difference both vanish linearly along the envelope. Two
    // liquids can have equal volumes far from any critical point, so the volume difference only shortens the landing.
    double landing = Math.min(CRITICAL_LNK, distance * CRITICAL_VOLUME_GAP / gap);
    boolean sameSide = predicted * current > 0.0;
    if (sameSide && Math.abs(predicted) >= Math.max(landing, CRITICAL_APPROACH * distance)) {
      return;
    }
    if (dxds[reference] * ds * current > 0.0) {
      // ln K still rises at this point and passes a maximum before it falls, as between an azeotrope and a critical
      // point close to it. It cannot be the specification variable there: a smaller ln K would lead back along the
      // trace. Shorten the step instead, until it ends just past the maximum.
      for (int halving = 0; halving < 20
          && !(u[reference] * current >= CRITICAL_APPROACH * current * current); halving++) {
        ds *= 0.5;
        calcInc2(np);
      }
      return;
    }
    // Temperature and pressure are stationary at the tip of a narrow envelope, so a step specified in either of them
    // can converge arbitrarily close to the critical point. A step that closes in on K = 1 this fast therefore
    // specifies ln K of the reference component, which varies linearly through the critical point.
    speceq = reference;
    setJac();
    clearArray(fvec);
    fvec[numberOfComponents + 1] = 1.0;
    dxds = continuationTangent();
    System.arraycopy(Xgij[speceq], 0, s, 0, 4);
    if (sameSide && Math.abs(predicted) >= landing) {
      ds = predicted - current;
    } else if (distance > 1.5 * landing) {
      ds = Math.signum(current) * landing - current;
    } else {
      criticalStep = true;
      system.invertPhaseTypes();
      ds = -2.0 * current;
    }
    calcInc2(np);
  }

  /**
   * Relative volume difference between the two phases of the current state. Its sign tells which phase is the lighter
   * one. Along the envelope it changes sign only at a critical point, or where two liquids have equal volumes.
   *
   * @return difference between the molar volumes, divided by the larger one
   */
  private double signedVolumeGap() {
    double firstVolume = system.getPhase(0).getMolarVolume();
    double secondVolume = system.getPhase(1).getMolarVolume();
    return (firstVolume - secondVolume) / Math.max(firstVolume, secondVolume);
  }

  /**
   * Check whether ln K goes to zero because of an azeotrope and not because of a critical point.
   *
   * <p>
   * Gas and liquid have the same composition at an azeotrope, so all ln K of a binary mixture pass zero there as they
   * do at a critical point. The phases remain different, however: the volume difference goes to zero together with ln K
   * at a critical point, and stays at an azeotrope. Extrapolating it along the last step to ln K = 0 tells them apart.
   * The envelope is smooth through an azeotrope, and the phases keep their types, so an ordinary step passes it.
   * </p>
   *
   * @param reference component with the largest |ln K| at the last accepted point
   * @return true if the phases are still different where ln K of the component becomes zero
   */
  private boolean approachesAzeotrope(int reference) {
    double approach = Xgij[reference][2] - Xgij[reference][3];
    // Only a fall of |ln K| over the last step can be extrapolated to zero.
    if (!(approach * Xgij[reference][3] > 0.0)) {
      return false;
    }
    double gapAtZero = volumeGap + (volumeGap - previousVolumeGap) * Xgij[reference][3] / approach;
    return keepsVolumeGap(gapAtZero);
  }

  /**
   * Check that the corrector has not fallen into the trivial solution, where both phases are the same, or crossed a
   * critical point by accident. ln K of the reference component then becomes much smaller than predicted or changes
   * sign. It does so at an azeotrope too, but there the volume difference between the phases remains.
   *
   * @param logK converged ln K of the reference component
   * @param predictedLogK predicted ln K of the reference component
   * @return true if the converged point is on the same branch as the last accepted point
   */
  private boolean remainsOnBranch(double logK, double predictedLogK) {
    return logK * predictedLogK > COLLAPSE_FRACTION * predictedLogK * predictedLogK
        || !criticalStep && keepsVolumeGap(signedVolumeGap());
  }

  /**
   * Check that a volume difference between the phases is that of a gas and a liquid, and close to the difference at the
   * last accepted point.
   *
   * @param gap signed relative volume difference to check
   * @return true if the phases are as different as they were at the last accepted point
   */
  private boolean keepsVolumeGap(double gap) {
    return Math.abs(volumeGap) > AZEOTROPE_VOLUME_GAP && gap / volumeGap > AZEOTROPE_VOLUME_SHARE;
  }

  /**
   * Evaluate every variable at ln K = 0 of the specification component from the points nearest the critical point.
   *
   * @param beyond converged point on the far side of the critical point, or null to extrapolate from the near side
   */
  private void locateCriticalState(double[] beyond) {
    double[][] points = new double[4][];
    int count = 0;
    if (beyond != null) {
      points[count++] = beyond;
    }
    double away = beyond == null ? Math.signum(Xgij[speceq][3]) : Math.signum(Xgij[speceq][3] - beyond[speceq]);
    // Only a monotone run of the specification variable defines the other variables as functions of it.
    for (int column = 3; column >= 0 && count < 4; column--) {
      if (column < 3 && (Xgij[speceq][column] - Xgij[speceq][column + 1]) * away <= 0.0) {
        break;
      }
      points[count++] = extractColumn(Xgij, column);
    }
    criticalState = new double[neq];
    for (int i = 0; i < count; i++) {
      double weight = 1.0;
      for (int j = 0; j < count; j++) {
        if (j != i) {
          weight *= -points[j][speceq] / (points[i][speceq] - points[j][speceq]);
        }
      }
      for (int row = 0; row < neq; row++) {
        criticalState[row] += weight * points[i][row];
      }
    }
  }

  /**
   * Declare that the system was changed after the last accepted point, for example by exchanging the phase types, so
   * that the next step evaluates it again.
   */
  void invalidateState() {
    acceptedStateEvaluated = false;
  }

  /**
   * Enable or disable the controlled critical-point passage.
   *
   * @param enabled true to land beside critical points and jump across them
   */
  public void setCriticalPassage(boolean enabled) {
    criticalPassage = enabled;
  }

  /**
   * Whether the last accepted point lies across a critical point from its predecessor.
   *
   * @return true if a critical point was passed by the last step
   */
  public boolean hasCrossedCriticalPoint() {
    return crossedCriticalPoint;
  }

  /**
   * Whether the last failed step was a jump across a critical point.
   *
   * @return true if the trace stopped beside a critical point
   */
  public boolean hasCriticalPassageFailed() {
    return criticalPassageFailed;
  }

  /**
   * Position of the critical point within the last jump across it, measured in ln K of the specification component.
   *
   * @return fraction of the jump that lies before the critical point, 0.5 for a mirrored jump
   */
  public double getCriticalJumpFraction() {
    return criticalJumpFraction;
  }

  /**
   * Temperature of the last located critical point.
   *
   * @return temperature in Kelvin, or NaN if no critical point has been located
   */
  public double getCriticalTemperature() {
    return criticalState == null ? Double.NaN : Math.exp(criticalState[numberOfComponents]);
  }

  /**
   * Pressure of the last located critical point.
   *
   * @return pressure in bara, or NaN if no critical point has been located
   */
  public double getCriticalPressure() {
    return criticalState == null ? Double.NaN : Math.exp(criticalState[numberOfComponents + 1]);
  }

  /**
   * Calculate the critical point using polynomial interpolation followed by Newton refinement on the augmented
   * criticality system. The specification equation is replaced with the criticality constraint sum(ln Ki)^2 = 0 (all
   * K-values equal to unity at the critical point).
   *
   * <p>
   * Step 1: Cubic polynomial interpolation at s=0 gives an initial estimate (existing Michelsen approach). Step 2:
   * Newton iterations on the augmented system [fugacity equations; material balance; sum(ln Ki)^2 = 0] refine the
   * estimate to higher precision.
   * </p>
   *
   * <p>
   * Reference: Cismondi &amp; Michelsen, "Global calculation of phase equilibrium", Fluid Phase Equilibria, 259,
   * 228-234 (2007).
   * </p>
   */
  public void calcCrit() {
    SystemInterface continuationSystem = system;
    double savedSumx = sumx;
    double savedSumy = sumy;
    system = continuationSystem.clone();
    try {
      refineCriticalPoint();
      continuationSystem.setTC(system.getTC());
      continuationSystem.setPC(system.getPC());
    } finally {
      system = continuationSystem;
      sumx = savedSumx;
      sumy = savedSumy;
    }
  }

  /** Refine on a private system so trial critical states cannot contaminate the accepted continuation point. */
  private void refineCriticalPoint() {
    // Save all state that will be modified during refinement
    double[][] aa = copyMatrixArray(a);
    double[] ss = copyArray(s);
    double[][] xx = copyMatrixArray(Xgij);
    double[] uu = copyArray(u);
    int savedSpeceq = speceq;
    double savedSpecVal = specVal;

    // Step 1: Polynomial interpolation at s = 0 (K-values = 1)
    for (int i = 0; i < 4; i++) {
      a[i][0] = 1.0;
      a[i][1] = s[i];
      a[i][2] = s[i] * s[i];
      a[i][3] = a[i][2] * s[i];
    }

    double sny = 0.0;
    try {
      for (int j = 0; j < neq; j++) {
        xg = copyArray(Xgij[j]);
        try {
          xcoef = ALGEBRA.solve(a, xg);
        } catch (Exception ex) {
          xcoef = copyArray(xcoefOld);
        }
        u[j] = xcoef[0] + sny * (xcoef[1] + sny * (xcoef[2] + sny * xcoef[3]));
      }
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }

    // Store polynomial estimate as baseline
    double bestTC = Math.exp(u[numberOfComponents]);
    double bestPC = Math.exp(u[numberOfComponents + 1]);
    double bestSumLnK2 = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      bestSumLnK2 += u[i] * u[i];
    }

    // Step 2: Newton refinement on augmented system (multicomponent only).
    // For pure components (nc == 1), the criticality row [2*ln(K1), 0, 0] becomes
    // nearly zero at the CP, making the Jacobian singular. Skip Newton for nc == 1.
    if (numberOfComponents > 1) {
      double polyTC = bestTC;
      double polyPC = bestPC;
      try {
        for (int critIter = 0; critIter < 10; critIter++) {
          // Update system state from current u
          for (int i = 0; i < numberOfComponents; i++) {
            system.getPhase(0).getComponent(i).setK(Math.exp(u[i]));
            system.getPhase(1).getComponent(i).setK(Math.exp(u[i]));
          }
          system.setTemperature(Math.exp(u[numberOfComponents]));
          system.setPressure(Math.exp(u[numberOfComponents + 1]));
          calc_x_y();
          system.calc_x_y();
          system.init(3);

          // Build residual vector
          for (int i = 0; i < numberOfComponents; i++) {
            fvec[i] = u[i] + system.getPhase(0).getComponent(i).getLogFugacityCoefficient()
                - system.getPhase(1).getComponent(i).getLogFugacityCoefficient();
          }
          fvec[numberOfComponents] = sumy - sumx;

          double sumLnK2 = 0.0;
          for (int i = 0; i < numberOfComponents; i++) {
            sumLnK2 += u[i] * u[i];
          }
          fvec[numberOfComponents + 1] = sumLnK2;

          // Check convergence
          if (ALGEBRA.euclideanNorm(fvec) < 1e-10) {
            bestTC = Math.exp(u[numberOfComponents]);
            bestPC = Math.exp(u[numberOfComponents + 1]);
            break;
          }

          // Build Jacobian: standard rows + criticality gradient row
          setJac();
          // Override last row: d(sum(ln Ki)^2)/d(ln Kj) = 2*ln(Kj)
          for (int j = 0; j < numberOfComponents; j++) {
            Jac[numberOfComponents + 1][j] = 2.0 * u[j];
          }
          Jac[numberOfComponents + 1][numberOfComponents] = 0.0;
          Jac[numberOfComponents + 1][numberOfComponents + 1] = 0.0;

          // Solve Newton step
          double[] dx = ALGEBRA.solve(Jac, fvec);

          // Guard against divergence: per-component check prevents large jumps
          // that could satisfy sum(ln Ki)^2 while moving T/P far from the true CP
          double dxNorm = ALGEBRA.euclideanNorm(dx);
          if (Double.isNaN(dxNorm)) {
            break;
          }
          boolean anyComponentTooLarge = false;
          for (int j = 0; j < neq; j++) {
            if (Math.abs(dx[j]) > 0.5) {
              anyComponentTooLarge = true;
              break;
            }
          }
          if (anyComponentTooLarge) {
            break;
          }

          u = ALGEBRA.subtract(u, dx);

          // Track best estimate: accept only if closer to criticality AND
          // T/P remain within 10% of the polynomial estimate (sanity check)
          double newSumLnK2 = 0.0;
          for (int i = 0; i < numberOfComponents; i++) {
            newSumLnK2 += u[i] * u[i];
          }
          double newTC = Math.exp(u[numberOfComponents]);
          double newPC = Math.exp(u[numberOfComponents + 1]);
          double tDeviation = Math.abs(newTC - polyTC) / polyTC;
          double pDeviation = Math.abs(newPC - polyPC) / polyPC;

          if (newSumLnK2 < bestSumLnK2 && tDeviation < 0.10 && pDeviation < 0.20) {
            bestTC = newTC;
            bestPC = newPC;
            bestSumLnK2 = newSumLnK2;
          }

          if (dxNorm < 1e-10) {
            break;
          }
        }
      } catch (Exception ex) {
        logger.debug("CP Newton refinement failed, using polynomial estimate");
      }
    }

    system.setTC(bestTC);
    system.setPC(bestPC);

    // Restore all state
    a = copyMatrixArray(aa);
    s = copyArray(ss);
    Xgij = copyMatrixArray(xx);
    u = copyArray(uu);
    speceq = savedSpeceq;
    specVal = savedSpecVal;
  }

  /**
   * Getter for the field <code>npCrit</code>.
   *
   * @return a int
   */
  public int getNpCrit() {
    return npCrit;
  }

  /**
   * sign.
   *
   * @param a a double
   * @param b a double
   * @return a double
   */
  public double sign(double a, double b) {
    a = Math.abs(a);
    b = b >= 0 ? 1.0 : -1.0;
    return a * b;
  }

  /**
   * Solve a continuation point with bounded Newton iterations and step-size retries. A point is accepted only when both
   * its correction and equilibrium residual are small. Failed attempts do not update the converged history.
   *
   * @param np point number along the envelope
   * @throws IllegalStateException if no finite, nontrivial equilibrium point converges after 15 step reductions
   */
  public void solve(int np) {
    double[] previous = extractColumn(Xgij, Math.min(np - 1, 3));
    for (int retry = 0; retry <= 15; retry++) {
      if (retry > 0) {
        if (criticalStep) {
          if (retry > CRITICAL_JUMP_RETRIES) {
            break;
          }
          // Halving would aim at the critical point itself; a longer jump lands further from the trivial solution.
          ds = -(2.0 + 0.5 * retry) * previous[speceq];
        } else {
          ds *= 0.5;
        }
        u = ALGEBRA.add(previous, ALGEBRA.scale(dxds, ds));
        specVal = u[speceq];
        if (np >= 5) {
          calcInc2(np);
        }
      }
      if (!Double.isFinite(specVal) || Math.abs(specVal - previous[speceq]) < 1.0e-12) {
        break;
      }
      iter = 0;
      int reference = 0;
      for (int i = 1; i < numberOfComponents; i++) {
        if (Math.abs(u[i]) > Math.abs(u[reference])) {
          reference = i;
        }
      }
      double predictedLogK = u[reference];
      double predictedTemperature = Math.exp(u[numberOfComponents]);
      double predictedPressure = Math.exp(u[numberOfComponents + 1]);
      try {
        init();
        setfvec();
        for (int localIter = 0; localIter < 50; localIter++) {
          iter++;
          setJac();
          double[] correction = ALGEBRA.solve(Jac, fvec);
          double correctionNorm = ALGEBRA.euclideanNorm(correction);
          double residualNorm = ALGEBRA.euclideanNorm(fvec);
          if (!Double.isFinite(correctionNorm) || !Double.isFinite(residualNorm)) {
            break;
          }
          // Do not evaluate the EOS again for a point already converged in both step and residual.
          if (correctionNorm >= 1.0e-8 || residualNorm >= 1.0e-10) {
            double damping = 1.0 / Math.max(1.0, infinityNorm(correction));
            u = ALGEBRA.subtract(u, ALGEBRA.scale(correction, damping));
            init();
            setfvec();
            residualNorm = ALGEBRA.euclideanNorm(fvec);
          }
          if (correctionNorm < 1.0e-5 && residualNorm < 1.0e-8) {
            if (!isPhysicalPoint() || reversesDirection(np, previous)
                || criticalPassage && numberOfComponents > 1 && !remainsOnBranch(u[reference], predictedLogK)
                || np > 1
                    && !isWithinStepLimit(Math.exp(previous[numberOfComponents]),
                        Math.exp(previous[numberOfComponents + 1]))
                    && !(criticalStep && isWithinStepLimit(predictedTemperature, predictedPressure))) {
              // The corrector has converged on a state that is not accepted; more iterations cannot change it.
              break;
            }
            norm = correctionNorm;
            uold = copyArray(u);
            acceptedStateEvaluated = true;
            if (!criticalStep && np >= 5) {
              rankPredictors();
            }
            if (criticalStep) {
              criticalJumpFraction = previous[speceq] / (previous[speceq] - u[speceq]);
              locateCriticalState(u);
              criticalStep = false;
              crossedCriticalPoint = true;
              pastCriticalPoint = true;
            }
            return;
          }
        }
      } catch (RuntimeException ex) {
        logger.debug("Envelope point {} retry {} failed: {}", np, retry, ex.getMessage());
      }
    }
    if (criticalStep) {
      criticalStep = false;
      criticalPassageFailed = true;
      system.invertPhaseTypes();
      locateCriticalState(null);
    }
    u = copyArray(previous);
    init();
    throw new IllegalStateException("Phase envelope point " + np + " did not converge after 15 step reductions");
  }

  /**
   * Whether the current state lies within three continuation steps of a reference state.
   *
   * <p>
   * An ordinary point is compared with the last accepted point. A jump across a critical point has a fixed length in ln
   * K, not in pressure. Near a steep critical point at high pressure, as in gas with much hydrogen, the same jump
   * covers 30 to 120 bar. The jump is therefore also accepted when it ends close to its predicted point.
   * </p>
   *
   * @param temperature reference temperature in K
   * @param pressure reference pressure in bara
   * @return true if both the temperature and the pressure are within the limit
   */
  private boolean isWithinStepLimit(double temperature, double pressure) {
    return Math.abs(system.getTemperature() - temperature) <= 3.0 * dTmax
        && Math.abs(system.getPressure() - pressure) <= 3.0 * dPmax;
  }

  /**
   * Whether the current state lies behind the last accepted point, seen along the last chord. The envelope is a smooth
   * curve in the logarithmic variables, so consecutive chords of a trace that follows it enclose an acute angle. A
   * reversed chord means that the corrector found a point on the part already traced.
   *
   * @param np point number along the envelope
   * @param previous variables at the last accepted point
   * @return true if the step from the last accepted point opposes the step that led to it
   */
  private boolean reversesDirection(int np, double[] previous) {
    // The first points settle from the starting estimate: it need not lie on the curve, and the K-value of a trace
    // component in it can be many orders of magnitude off, which the first steps correct.
    if (np < 5) {
      return false;
    }
    int before = 2;
    double along = 0.0;
    for (int j = 0; j < neq; j++) {
      along += (u[j] - previous[j]) * (previous[j] - Xgij[j][before]);
    }
    return along < 0.0;
  }

  /**
   * Reject non-finite states and trivial equilibrium solutions. Pure-component saturation requires two distinct volume
   * roots because K=1 holds even for a single phase.
   *
   * @return true if the current equilibrium point can be retained
   */
  private boolean isPhysicalPoint() {
    if (!Double.isFinite(system.getTemperature()) || system.getTemperature() <= 0.0
        || !Double.isFinite(system.getPressure()) || system.getPressure() <= 0.0) {
      return false;
    }
    double largestLogK = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      largestLogK = Math.max(largestLogK, Math.abs(u[i]));
    }
    if (numberOfComponents == 1) {
      // A volume iteration may stall at a spinodal with distinct volumes and a small fugacity residual.
      // Such a volume does not solve the EOS at the specified pressure and is not a saturation point.
      for (int phase = 0; phase < 2; phase++) {
        if (system.getPhase(phase) instanceof neqsim.thermo.phase.PhaseEosInterface) {
          double calculatedPressure = ((neqsim.thermo.phase.PhaseEosInterface) system.getPhase(phase)).calcPressure();
          if (!Double.isFinite(calculatedPressure)
              || Math.abs(calculatedPressure - system.getPressure()) > 1.0e-6 * system.getPressure()) {
            return false;
          }
        }
      }
      double firstVolume = system.getPhase(0).getMolarVolume();
      double secondVolume = system.getPhase(1).getMolarVolume();
      return Double.isFinite(firstVolume) && Double.isFinite(secondVolume) && firstVolume > 0.0 && secondVolume > 0.0
          && Math.abs(firstVolume - secondVolume) > 1.0e-6 * Math.max(firstVolume, secondVolume);
    }
    return largestLogK > 1.0e-6;
  }
}
