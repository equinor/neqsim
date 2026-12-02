package neqsim.thermodynamicoperations.flashops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.derivatives.DifferentiableFlash;
import neqsim.thermo.util.derivatives.FlashGradients;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * VHflashQfunc class.
 *
 * @author even solbraa
 * @version $Id: $Id
 */
public class VHflashQfunc extends Flash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(VHflashQfunc.class);

  double Vspec = 0;
  double Hspec = 0.0;

  /**
   * Constructor for VHflashQfunc.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param Vspec a double
   * @param Hspec a double
   */
  public VHflashQfunc(SystemInterface system, double Vspec, double Hspec) {
    this.system = system;
    this.Vspec = Vspec;
    this.Hspec = Hspec;
  }

  /**
   * calcdQdPP.
   *
   * @return a double
   */
  public double calcdQdPP() {
    double dQdVV = (system.getVolume() - Vspec)
        / (neqsim.thermo.ThermodynamicConstantsInterface.R * system.getTemperature())
        + system.getPressure() * (system.getdVdPtn())
            / (neqsim.thermo.ThermodynamicConstantsInterface.R * system.getTemperature());
    return dQdVV;
  }

  /**
   * calcdQdTT.
   *
   * @return a double
   */
  public double calcdQdTT() {
    double dQdTT = -system.getCp() / (system.getTemperature() * neqsim.thermo.ThermodynamicConstantsInterface.R)
        - calcdQdT() / system.getTemperature();
    return dQdTT;
  }

  /**
   * calcdQdT.
   *
   * @return a double
   */
  public double calcdQdT() {
    double dQdT = (Hspec - system.getEnthalpy())
        / (system.getTemperature() * neqsim.thermo.ThermodynamicConstantsInterface.R);
    return dQdT;
  }

  /**
   * calcdQdP.
   *
   * @return a double
   */
  public double calcdQdP() {
    double dQdP = system.getPressure() * (system.getVolume() - Vspec)
        / (neqsim.thermo.ThermodynamicConstantsInterface.R * system.getTemperature());
    return dQdP;
  }

  /**
   * Calculate the cross-derivative d²Q/dTdP for coupled Newton solver. This improves convergence by accounting for T-P
   * coupling.
   *
   * @return cross derivative d²Q/dTdP
   */
  public double calcdQdTP() {
    double R = neqsim.thermo.ThermodynamicConstantsInterface.R;
    double T = system.getTemperature();
    // Cross derivative includes dV/dT contribution
    double dVdT = system.getdVdTpn();
    double dQdTP = system.getPressure() * dVdT / (R * T)
        - system.getPressure() * (system.getVolume() - Vspec) / (R * T * T);
    return dQdTP;
  }

  /**
   * Solve for temperature and pressure at the specified volume and enthalpy.
   *
   * @return converged absolute pressure in bar
   * @throws IllegalStateException if no equilibrium state closes both specifications
   */
  public double solveQ() {
    if (!Double.isFinite(Vspec) || Vspec <= 0.0 || !Double.isFinite(Hspec)) {
      throw new IllegalArgumentException("VH flash requires a finite positive volume and finite enthalpy");
    }
    SystemInterface state = equilibrium(system.getTemperature(), system.getPressure());
    double enthalpyScale = Math.max(Math.abs(Hspec), system.getTotalNumberOfMoles());
    if (state.getNumberOfPhases() == 1 && isSimpleCubic(state) && residualNorm(state, enthalpyScale) > 1e-8) {
      state = trySinglePhase(state, enthalpyScale);
    }
    for (int iteration = 0; iteration < 60; iteration++) {
      double error = residualNorm(state, enthalpyScale);
      if (error <= 1.0e-8) {
        OptimizedVUflash.installEquilibrium(system, state);
        if (!(residualNorm(system, enthalpyScale) <= 1e-8)) {
          throw new IllegalStateException("Installed VH equilibrium does not close the specifications");
        }
        return system.getPressure();
      }
      double[] jacobian = analyticJacobian(state);
      SystemInterface next = jacobian == null ? null : tryEquilibriumStep(state, jacobian, enthalpyScale, error);
      if (next == null && (state.getNumberOfPhases() > 1 || state.isChemicalSystem())) {
        next = tryEquilibriumStep(state, flashedJacobian(state), enthalpyScale, error);
      }
      if (next == null) {
        break;
      }
      state = next;
    }
    throw new IllegalStateException("VH flash did not converge: V - Vspec = " + (state.getVolume() - Vspec)
        + ", H - Hspec = " + (state.getEnthalpy() - Hspec) + " J");
  }

  /**
   * Backtrack the bounded Newton step until a fresh equilibrium improves the specification residual.
   *
   * @param state accepted state
   * @param jacobian local slopes in temperature and pressure
   * @param enthalpyScale enthalpy normalization
   * @param error current residual norm
   * @return improved state, or null if the linearization was unusable
   */
  private SystemInterface tryEquilibriumStep(SystemInterface state, double[] jacobian, double enthalpyScale,
      double error) {
    double[] step = newtonStep(state, jacobian);
    if (!Double.isFinite(step[0]) || !Double.isFinite(step[1])) {
      return null;
    }
    double damping = 1.0;
    for (int attempt = 0; attempt < 12; attempt++) {
      SystemInterface trial = equilibrium(state.getTemperature() + damping * step[0],
          state.getPressure() + damping * step[1]);
      if (residualNorm(trial, enthalpyScale) < error) {
        return trial;
      }
      damping *= 0.5;
    }
    return null;
  }

  /**
   * Follow a homogeneous cubic root using caloric derivatives, then verify it with a full equilibrium flash. A phase
   * change or invalid predictor leaves the original cold equilibrium available to the general solver.
   *
   * @param initial equilibrated single-phase state
   * @param enthalpyScale enthalpy normalization in joules
   * @return verified solution or the original state
   */
  private SystemInterface trySinglePhase(SystemInterface initial, double enthalpyScale) {
    SystemInterface trial = initial.clone();
    try {
      for (int i = 0; i < 10; i++) {
        double error = residualNorm(trial, enthalpyScale);
        double[] step = newtonStep(trial, fixedCompositionJacobian(trial));
        if (!Double.isFinite(step[0]) || !Double.isFinite(step[1])) {
          return initial;
        }
        trial.setTemperature(trial.getTemperature() + step[0]);
        trial.setPressure(trial.getPressure() + step[1]);
        trial.init(2);
        double nextError = residualNorm(trial, enthalpyScale);
        if (nextError <= 1e-8) {
          SystemInterface verified = equilibrium(trial.getTemperature(), trial.getPressure());
          return residualNorm(verified, enthalpyScale) <= 1e-8 ? verified : initial;
        }
        if (!(nextError < error)) {
          return initial;
        }
      }
    } catch (RuntimeException ex) {
      // A cubic root can disappear during the homogeneous predictor.
      return initial;
    }
    return initial;
  }

  /**
   * Volume and enthalpy derivatives with respect to temperature and pressure at fixed phase composition.
   *
   * @param state initialized caloric state
   * @return row-major 2 by 2 Jacobian
   */
  private static double[] fixedCompositionJacobian(SystemInterface state) {
    double vT = state.getdVdTpn();
    return new double[] {vT, state.getdVdPtn(), state.getCp(), state.getVolume() - state.getTemperature() * vT};
  }

  /**
   * Compute analytic slopes where equilibrium sensitivities are supported.
   *
   * @param state equilibrium initialized with caloric derivatives
   * @return row-major volume and enthalpy Jacobian, or null if unavailable
   */
  static double[] analyticJacobian(SystemInterface state) {
    if (state.getNumberOfPhases() == 1 && !state.isChemicalSystem()) {
      return fixedCompositionJacobian(state);
    }
    if (state.getNumberOfPhases() == 2 && isSimpleCubic(state) && state.getPhase(0).getType() == PhaseType.GAS
        && state.getPhase(1).getType() == PhaseType.OIL) {
      // The phase-split Jacobian requires strictly positive active fractions. Avoid its clone and
      // full EOS derivative initialization for flowsheets that retain zero-mole component slots.
      for (int i = 0; i < state.getNumberOfComponents(); i++) {
        if (state.getComponent(i).getz() == 0.0) {
          return null;
        }
      }
      FlashGradients gradients = new DifferentiableFlash(state).computeFlashGradients();
      if (gradients.isValid()) {
        return vaporLiquidJacobian(state, gradients);
      }
    }
    return null;
  }

  /**
   * Finite-difference fallback for unsupported equilibria or an analytic step that fails to reduce the residual.
   *
   * @param state current equilibrium
   * @return row-major volume and enthalpy Jacobian
   */
  private double[] flashedJacobian(SystemInterface state) {
    double temperature = state.getTemperature();
    double pressure = state.getPressure();
    double dt = 1e-5 * temperature;
    double dp = 1e-5 * pressure;
    SystemInterface hot = equilibrium(temperature + dt, pressure);
    SystemInterface compressed = equilibrium(temperature, pressure + dp);
    double volume = state.getVolume();
    double enthalpy = state.getEnthalpy();
    return new double[] {(hot.getVolume() - volume) / dt, (compressed.getVolume() - volume) / dp,
        (hot.getEnthalpy() - enthalpy) / dt, (compressed.getEnthalpy() - enthalpy) / dp};
  }

  /**
   * Identify the nonreactive SRK and PR states qualified for analytic acceleration.
   *
   * @param state current equilibrium
   * @return whether conventional cubic fugacity derivatives are available
   */
  private static boolean isSimpleCubic(SystemInterface state) {
    return !state.isChemicalSystem() && (state.getPhase(0).getClass() == neqsim.thermo.phase.PhasePrEos.class
        || state.getPhase(0).getClass() == neqsim.thermo.phase.PhaseSrkEos.class);
  }

  /**
   * Add component transfer to the frozen volume and enthalpy slopes. At fixed total composition, vapor moles of
   * component i equal n z_i beta K_i / (1 + beta (K_i - 1)). Differences in partial molar volume and enthalpy follow
   * from the pressure and temperature derivatives of log fugacity coefficients, respectively.
   *
   * @param state accepted two-phase state with level-two derivatives
   * @param gradients implicit VLE sensitivities
   * @return row-major volume and enthalpy Jacobian
   */
  private static double[] vaporLiquidJacobian(SystemInterface state, FlashGradients gradients) {
    double[] jacobian = fixedCompositionJacobian(state);
    double beta = gradients.getBeta();
    double temperature = state.getTemperature();
    double rt = ThermodynamicConstantsInterface.R * temperature;
    for (int i = 0; i < state.getNumberOfComponents(); i++) {
      ComponentInterface vapor = state.getPhase(0).getComponent(i);
      ComponentInterface liquid = state.getPhase(1).getComponent(i);
      double k = gradients.getKValue(i);
      double denom = 1.0 + beta * (k - 1.0);
      double factor = state.getTotalNumberOfMoles() * vapor.getz() / (denom * denom);
      double nT = factor * (k * gradients.getDBetadT() + beta * (1.0 - beta) * gradients.getDKdT(i));
      double nP = factor * (k * gradients.getDBetadP() + beta * (1.0 - beta) * gradients.getDKdP(i));
      double partialVolume = rt * (vapor.getdfugdp() - liquid.getdfugdp());
      double partialEnthalpy = -rt * temperature * (vapor.getdfugdt() - liquid.getdfugdt());
      jacobian[0] += partialVolume * nT;
      jacobian[1] += partialVolume * nP;
      jacobian[2] += partialEnthalpy * nT;
      jacobian[3] += partialEnthalpy * nP;
    }
    return jacobian;
  }

  /**
   * Solve the Newton equations and bound the step to retain positive temperature and pressure.
   *
   * @param state current caloric state
   * @param jacobian volume and enthalpy derivatives
   * @return temperature and pressure changes
   */
  private double[] newtonStep(SystemInterface state, double[] jacobian) {
    double dv = Vspec - state.getVolume();
    double dh = Hspec - state.getEnthalpy();
    double determinant = jacobian[0] * jacobian[3] - jacobian[1] * jacobian[2];
    double dt = (dv * jacobian[3] - jacobian[1] * dh) / determinant;
    double dp = (jacobian[0] * dh - jacobian[2] * dv) / determinant;
    double scale = Math.max(1.0,
        Math.max(Math.abs(dt) / (0.25 * state.getTemperature()), Math.abs(dp) / (0.5 * state.getPressure())));
    return new double[] {dt / scale, dp / scale};
  }

  /**
   * Measure the larger of the two scaled specification errors.
   *
   * @param state equilibrated state
   * @param enthalpyScale enthalpy normalization in joules
   * @return dimensionless residual norm
   */
  private double residualNorm(SystemInterface state, double enthalpyScale) {
    return Math.max(Math.abs(state.getVolume() - Vspec) / Vspec, Math.abs(state.getEnthalpy() - Hspec) / enthalpyScale);
  }

  /**
   * Evaluate both residuals at equilibrium without modifying the caller during trial steps.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return equilibrated state with caloric properties
   */
  private SystemInterface equilibrium(double temperature, double pressure) {
    SystemInterface state = system.clone();
    state.setTemperature(temperature);
    state.setPressure(pressure);
    TPflash flash = new TPflash(state);
    flash.setPreserveFeedInventoryOnPhaseRemoval(true);
    flash.run();
    state.init(2);
    return state;
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    boolean prevWarm = neqsim.thermo.ThermodynamicModelSettings.isUseWarmStartKValues();
    try {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(false);
      solveQ();
    } finally {
      neqsim.thermo.ThermodynamicModelSettings.setUseWarmStartKValues(prevWarm);
    }
  }

  /** {@inheritDoc} */
  @Override
  public org.jfree.chart.JFreeChart getJFreeChart(String name) {
    return null;
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    SystemInterface testSystem = new SystemSrkEos(273.15 + 55, 50.0);

    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    testSystem.addComponent("methane", 31.0);
    testSystem.addComponent("ethane", 4.0);
    testSystem.addComponent("n-heptane", 0.2);
    testSystem.init(0);
    try {
      testOps.TPflash();
      testSystem.display();

      double energy = testSystem.getEnthalpy() * 1.1;
      double volume = testSystem.getVolume() * 0.9;

      testOps.VHflash(volume, energy);
      testSystem.display();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }
}
