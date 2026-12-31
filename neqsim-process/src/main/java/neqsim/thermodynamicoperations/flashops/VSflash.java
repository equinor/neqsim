package neqsim.thermodynamicoperations.flashops;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Flash at given volume and entropy: finds the temperature and pressure of the equilibrium state that has both.
 *
 * <p>
 * Two methods are used, because each one fails where the other one works:
 * </p>
 * <ul>
 * <li><b>Newton iteration on temperature and pressure.</b> Every trial point is a full TP flash, and the slopes include
 * the transfer of components between the phases. It is fast, but it can stop where phases appear, and it can not be
 * used for a boiling pure component, where the pressure follows from the temperature.</li>
 * <li><b>Search on internal energy.</b> At constant volume the slope of entropy against internal energy is {@code 1/T}.
 * It is always positive, so the entropy rises steadily with the energy, also when phases appear. The answer can
 * therefore be bracketed, and each trial is a VU flash. This is slower but safer.</li>
 * </ul>
 *
 * <p>
 * Mixtures start with the first method and use the second one if it stops. Pure components use only the second one. The
 * volume and entropy of the result are always compared with the specification. If they differ, the flash throws an
 * exception and leaves the fluid as it was. It never returns the last trial as an answer.
 * </p>
 *
 * @author even solbraa
 * @version $Id: $Id
 */
public class VSflash extends Flash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Residual where the iterations stop. */
  private static final double TARGET_RESIDUAL = 1.0e-8;
  /** Largest residual of a returned state. Reached when rounding in the inner flashes stops further progress. */
  private static final double ACCEPTED_RESIDUAL = 1.0e-6;
  /** Largest relative volume error of a VU flash that is used as a trial. */
  private static final double VU_VOLUME_TOLERANCE = 1.0e-6;
  /**
   * Relative energy error asked for in the VU flash of a mixture. The default of the VU flash is 1e-3. A liquid that is
   * just starting to boil is then accepted without its first gas bubble, and the search has nothing to follow.
   */
  private static final double VU_ENERGY_TOLERANCE = 1.0e-7;
  /** Largest number of Newton steps in temperature and pressure. */
  private static final int MAX_NEWTON_STEPS = 60;
  /** Largest number of trial energies. */
  private static final int MAX_ENERGY_TRIALS = 60;
  /** Largest number of times a step is halved before it is given up. */
  private static final int MAX_STEP_HALVINGS = 12;
  /** Start energies relative to the predicted one, in units of {@code n R T}. */
  private static final double[] START_ENERGY_OFFSETS = {0.0, 1.0, -1.0, 3.0, -3.0, 8.0, -8.0};

  double Sspec = 0;
  double Vspec = 0;

  /**
   * Constructor for VSflash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param Vspec total volume in NeqSim internal volume units (1e-5 m3)
   * @param Sspec total entropy in J/K
   */
  public VSflash(SystemInterface system, double Vspec, double Sspec) {
    this.system = system;
    this.Sspec = Sspec;
    this.Vspec = Vspec;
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
    if (system.getNumberOfPhases() == 1) {
      return -system.getPhase(0).getCp() / system.getTemperature() / neqsim.thermo.ThermodynamicConstantsInterface.R;
    }

    double dQdTT = 0.0;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      dQdTT -= system.getPhase(i).getCp() / system.getPhase(i).getTemperature();
    }
    return dQdTT / neqsim.thermo.ThermodynamicConstantsInterface.R;
  }

  /**
   * calcdQdT.
   *
   * @return a double
   */
  public double calcdQdT() {
    double dQdT = (Sspec - system.getEntropy()) / (neqsim.thermo.ThermodynamicConstantsInterface.R);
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
   * Solve for temperature and pressure at the specified volume and entropy, and install the state in the system.
   *
   * @return pressure in bara
   * @throws IllegalArgumentException if the volume is not positive or a specification is not finite
   * @throws IllegalStateException if no equilibrium state with the wanted volume and entropy is found
   */
  public double solveQ() {
    if (!Double.isFinite(Vspec) || Vspec <= 0.0 || !Double.isFinite(Sspec)) {
      throw new IllegalArgumentException("VS flash requires a finite positive volume and finite entropy");
    }
    SystemInterface state = equilibrium(system.getTemperature(), system.getPressure());
    if (system.getNumberOfComponents() == 1) {
      state = searchOnInternalEnergy(state);
    } else {
      state = iterateOnTemperatureAndPressure(state);
      if (!(residual(state) <= ACCEPTED_RESIDUAL)) {
        // The search ends close to the answer. The Newton iteration removes the error that the VU flash left.
        state = iterateOnTemperatureAndPressure(searchOnInternalEnergy(state));
      }
    }
    if (!(residual(state) <= ACCEPTED_RESIDUAL)) {
      throw new IllegalStateException("VS flash did not converge: V - Vspec = " + (state.getVolume() - Vspec) * 1.0e-5
          + " m3, S - Sspec = " + (state.getEntropy() - Sspec) + " J/K");
    }
    install(state);
    return system.getPressure();
  }

  /**
   * Copy the solution to the system of the caller, and check that it is still the solution there.
   *
   * <p>
   * Copying ends with a new calculation of the density. Close to the saturation line both a gas and a liquid density
   * exist, and the phase label can point to the wrong one. The flash is then repeated in the system itself, from the
   * solution.
   * </p>
   *
   * @param state solution
   * @throws IllegalStateException if the system does not get the wanted volume and entropy
   */
  private void install(SystemInterface state) {
    double initialTemperature = system.getTemperature();
    double initialPressure = system.getPressure();
    OptimizedVUflash.installEquilibrium(system, state);
    if (residual(system) <= ACCEPTED_RESIDUAL) {
      return;
    }
    try {
      if (system.getNumberOfComponents() == 1) {
        new ThermodynamicOperations(system).VUflash(Vspec, state.getInternalEnergy());
      } else {
        flash(system, state.getTemperature(), state.getPressure());
      }
      system.init(2);
      if (residual(system) <= ACCEPTED_RESIDUAL) {
        return;
      }
    } catch (RuntimeException ex) {
      logger.debug("VS flash could not repeat its solution in the system of the caller", ex);
    }
    flash(system, initialTemperature, initialPressure);
    throw new IllegalStateException(
        "VS flash found a state with the wanted volume and entropy, but could not install it");
  }

  /**
   * Newton iteration on temperature and pressure. A step is halved until it reduces the residual.
   *
   * @param start equilibrium state to start from
   * @return best state found, which does not have to meet the specification
   */
  private SystemInterface iterateOnTemperatureAndPressure(SystemInterface start) {
    SystemInterface state = start;
    for (int i = 0; i < MAX_NEWTON_STEPS && residual(state) > TARGET_RESIDUAL; i++) {
      SystemInterface next;
      try {
        next = nextNewtonState(state);
      } catch (RuntimeException ex) {
        logger.debug("VS flash stopped its Newton iteration, because a TP flash failed", ex);
        return state;
      }
      if (next == null) {
        return state;
      }
      state = next;
    }
    return state;
  }

  /**
   * Take one Newton step with analytic slopes. Slopes from extra flashes are used when the analytic ones are missing,
   * or do not lead to a better state in a fluid with several phases.
   *
   * @param state present state
   * @return a state with a smaller residual, or {@code null} if none is found
   */
  private SystemInterface nextNewtonState(SystemInterface state) {
    double[] slopes = analyticSlopes(state);
    SystemInterface next = slopes == null ? null : improve(state, slopes);
    if (next == null && (slopes == null || state.getNumberOfPhases() > 1)) {
      next = improve(state, flashedSlopes(state));
    }
    return next;
  }

  /**
   * Take one bounded Newton step, and halve it until the residual falls.
   *
   * @param state present state
   * @param slopes dV/dT, dV/dP, dS/dT and dS/dP
   * @return a state with a smaller residual, or {@code null} if none is found
   */
  private SystemInterface improve(SystemInterface state, double[] slopes) {
    double missingVolume = Vspec - state.getVolume();
    double missingEntropy = Sspec - state.getEntropy();
    double determinant = slopes[0] * slopes[3] - slopes[1] * slopes[2];
    double temperatureStep = (missingVolume * slopes[3] - slopes[1] * missingEntropy) / determinant;
    double pressureStep = (slopes[0] * missingEntropy - slopes[2] * missingVolume) / determinant;
    if (!Double.isFinite(temperatureStep) || !Double.isFinite(pressureStep)) {
      return null;
    }
    // Keep temperature and pressure positive, and stay where the slopes have some meaning.
    double reduction = Math.max(1.0, Math.max(Math.abs(temperatureStep) / (0.25 * state.getTemperature()),
        Math.abs(pressureStep) / (0.5 * state.getPressure())));
    double fraction = 1.0 / reduction;
    double presentResidual = residual(state);
    for (int i = 0; i < MAX_STEP_HALVINGS; i++) {
      SystemInterface trial = equilibrium(state.getTemperature() + fraction * temperatureStep,
          state.getPressure() + fraction * pressureStep);
      if (residual(trial) < presentResidual) {
        return trial;
      }
      fraction *= 0.5;
    }
    return null;
  }

  /**
   * Slopes of volume and entropy from the equation of state. The enthalpy slopes of the VH flash give the entropy
   * slopes, because {@code dH = T dS + V dP} holds for every change between equilibrium states.
   *
   * @param state equilibrium state
   * @return dV/dT, dV/dP, dS/dT and dS/dP, or {@code null} when they are not available for this fluid
   */
  private static double[] analyticSlopes(SystemInterface state) {
    double[] slopes = VHflashQfunc.analyticJacobian(state);
    if (slopes == null) {
      return null;
    }
    double temperature = state.getTemperature();
    return new double[] {slopes[0], slopes[1], slopes[2] / temperature, (slopes[3] - state.getVolume()) / temperature};
  }

  /**
   * Slopes of volume and entropy from two extra flashes close to the present state.
   *
   * @param state equilibrium state
   * @return dV/dT, dV/dP, dS/dT and dS/dP
   */
  private double[] flashedSlopes(SystemInterface state) {
    double temperatureChange = 1.0e-5 * state.getTemperature();
    double pressureChange = 1.0e-5 * state.getPressure();
    SystemInterface hot = equilibrium(state.getTemperature() + temperatureChange, state.getPressure());
    SystemInterface compressed = equilibrium(state.getTemperature(), state.getPressure() + pressureChange);
    return new double[] {(hot.getVolume() - state.getVolume()) / temperatureChange,
        (compressed.getVolume() - state.getVolume()) / pressureChange,
        (hot.getEntropy() - state.getEntropy()) / temperatureChange,
        (compressed.getEntropy() - state.getEntropy()) / pressureChange};
  }

  /**
   * Find the internal energy that gives the wanted entropy at the wanted volume.
   *
   * <p>
   * The next energy is {@code U + T (Sspec - S)}, which is Newton's method because {@code dS/dU = 1/T} at constant
   * volume. Every trial also tells on which side the answer is. A step that leaves the known interval, or ends where
   * the VU flash finds no state, is replaced by a shorter one.
   * </p>
   *
   * @param start state that gives the first energy
   * @return last state found, which does not have to meet the specification
   */
  private SystemInterface searchOnInternalEnergy(SystemInterface start) {
    SystemInterface state = firstStateAtVolume(start);
    if (state == null) {
      return start;
    }
    double tooLow = Double.NEGATIVE_INFINITY;
    double tooHigh = Double.POSITIVE_INFINITY;
    for (int i = 0; i < MAX_ENERGY_TRIALS && entropyError(state) > TARGET_RESIDUAL; i++) {
      double energy = state.getInternalEnergy();
      double missingEntropy = Sspec - state.getEntropy();
      if (missingEntropy > 0.0) {
        tooLow = energy;
      } else {
        tooHigh = energy;
      }
      double nextEnergy = energy + state.getTemperature() * missingEntropy;
      if (!(nextEnergy > tooLow && nextEnergy < tooHigh)) {
        nextEnergy = 0.5 * (tooLow + tooHigh);
      }
      SystemInterface next = null;
      for (int halving = 0; halving < MAX_STEP_HALVINGS && next == null; halving++) {
        next = stateAtVolume(state, nextEnergy);
        nextEnergy = 0.5 * (energy + nextEnergy);
      }
      if (next == null) {
        break;
      }
      state = next;
    }
    return state;
  }

  /**
   * Find a first state with the wanted volume. The energy is predicted with {@code dU = T dS - P dV}, which is good
   * when the start is close to the answer, as between two time steps. Energies further away are tried if it fails.
   *
   * @param start state to start from
   * @return state with the wanted volume, or {@code null} if none is found
   */
  private SystemInterface firstStateAtVolume(SystemInterface start) {
    double temperature = start.getTemperature();
    double predicted = start.getInternalEnergy() + temperature * (Sspec - start.getEntropy())
        - start.getPressure() * (Vspec - start.getVolume());
    double energyUnit = start.getTotalNumberOfMoles() * ThermodynamicConstantsInterface.R * temperature;
    for (double centre : new double[] {predicted, start.getInternalEnergy()}) {
      for (double offset : START_ENERGY_OFFSETS) {
        SystemInterface state = stateAtVolume(start, centre + offset * energyUnit);
        if (state != null) {
          return state;
        }
      }
    }
    return null;
  }

  /**
   * Run a VU flash at the wanted volume on a copy of a state.
   *
   * @param start state to start from, not changed
   * @param energy internal energy in J
   * @return the new state, or {@code null} when the VU flash does not find it
   */
  private SystemInterface stateAtVolume(SystemInterface start, double energy) {
    SystemInterface state = start.clone();
    ThermodynamicOperations operations = new ThermodynamicOperations(state);
    try {
      if (state.getNumberOfComponents() == 1) {
        operations.VUflash(Vspec, energy);
      } else {
        operations.VUflash(Vspec, energy, false, VU_ENERGY_TOLERANCE);
      }
      state.init(2);
    } catch (RuntimeException ex) {
      return null;
    }
    // The energy does not have to be exact, because the search uses the energy that the state has.
    return Math.abs(state.getVolume() - Vspec) / Vspec <= VU_VOLUME_TOLERANCE ? state : null;
  }

  /**
   * Run a TP flash on a copy of the system.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return equilibrium state with caloric properties
   */
  private SystemInterface equilibrium(double temperature, double pressure) {
    SystemInterface state = system.clone();
    flash(state, temperature, pressure);
    return state;
  }

  /**
   * Run a TP flash that keeps the amount of every component.
   *
   * @param fluid fluid to flash
   * @param temperature temperature in K
   * @param pressure pressure in bara
   */
  private static void flash(SystemInterface fluid, double temperature, double pressure) {
    fluid.setTemperature(temperature);
    fluid.setPressure(pressure);
    TPflash flash = new TPflash(fluid);
    flash.setPreserveFeedInventoryOnPhaseRemoval(true);
    flash.run();
    fluid.init(2);
  }

  /**
   * Distance from the specification: the larger of the relative volume error and the scaled entropy error.
   *
   * @param state state to check
   * @return dimensionless residual
   */
  private double residual(SystemInterface state) {
    return Math.max(Math.abs(state.getVolume() - Vspec) / Vspec, entropyError(state));
  }

  /**
   * Entropy error divided by the wanted entropy, or by {@code n R} when that is larger. Entropy has an arbitrary zero,
   * so the wanted value can be close to zero.
   *
   * @param state state to check
   * @return dimensionless error
   */
  private double entropyError(SystemInterface state) {
    double scale = Math.max(Math.abs(Sspec), state.getTotalNumberOfMoles() * ThermodynamicConstantsInterface.R);
    return Math.abs(state.getEntropy() - Sspec) / scale;
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    // Every TP flash starts from Wilson K-values, so that no trial state can lead the next one to a wrong phase split.
    boolean previousWarmStart = ThermodynamicModelSettings.isUseWarmStartKValues();
    try {
      ThermodynamicModelSettings.setUseWarmStartKValues(false);
      solveQ();
    } finally {
      ThermodynamicModelSettings.setUseWarmStartKValues(previousWarmStart);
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
    // testSystem.addComponent("n-heptane", 0.2);
    testSystem.init(0);
    try {
      testOps.TPflash();
      testSystem.display();

      double entropy = testSystem.getEntropy() * 1.2;
      double volume = testSystem.getVolume() * 1.1;

      testOps.VSflash(volume, entropy);
      testSystem.display();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }
}
