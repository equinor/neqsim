package neqsim.thermodynamicoperations.flashops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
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
    for (int iteration = 0; iteration < 60; iteration++) {
      double volume = state.getVolume();
      double enthalpy = state.getEnthalpy();
      double error = residualNorm(state, enthalpyScale);
      if (error <= 1.0e-8) {
        OptimizedVUflash.installEquilibrium(system, state);
        if (!(residualNorm(system, enthalpyScale) <= 1e-8)) {
          throw new IllegalStateException("Installed VH equilibrium does not close the specifications");
        }
        return system.getPressure();
      }
      double temperature = state.getTemperature();
      double pressure = state.getPressure();
      double vT = state.getdVdTpn();
      double vP = state.getdVdPtn();
      double hT = state.getCp();
      double hP = volume - temperature * vT;
      if (state.getNumberOfPhases() > 1 || state.isChemicalSystem()) {
        // Equilibrium slopes include changes in phase fractions and compositions.
        double dt = 1e-5 * temperature;
        double dp = 1e-5 * pressure;
        SystemInterface hot = equilibrium(temperature + dt, pressure);
        SystemInterface compressed = equilibrium(temperature, pressure + dp);
        vT = (hot.getVolume() - volume) / dt;
        hT = (hot.getEnthalpy() - enthalpy) / dt;
        vP = (compressed.getVolume() - volume) / dp;
        hP = (compressed.getEnthalpy() - enthalpy) / dp;
      }
      double determinant = vT * hP - vP * hT;
      double deltaT = ((Vspec - volume) * hP - vP * (Hspec - enthalpy)) / determinant;
      double deltaP = (vT * (Hspec - enthalpy) - hT * (Vspec - volume)) / determinant;
      if (!Double.isFinite(deltaP) || !Double.isFinite(deltaT)) {
        break;
      }
      double damping = 1.0
          / Math.max(1.0, Math.max(Math.abs(deltaT) / (0.25 * temperature), Math.abs(deltaP) / (0.5 * pressure)));
      boolean improved = false;
      for (int attempt = 0; attempt < 12; attempt++) {
        SystemInterface trial = equilibrium(temperature + damping * deltaT, pressure + damping * deltaP);
        if (residualNorm(trial, enthalpyScale) < error) {
          state = trial;
          improved = true;
          break;
        }
        damping *= 0.5;
      }
      if (!improved) {
        break;
      }
    }
    throw new IllegalStateException("VH flash did not converge: V - Vspec = " + (state.getVolume() - Vspec)
        + ", H - Hspec = " + (state.getEnthalpy() - Hspec) + " J");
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
