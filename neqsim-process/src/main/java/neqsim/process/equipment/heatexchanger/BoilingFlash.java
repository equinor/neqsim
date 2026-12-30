package neqsim.process.equipment.heatexchanger;

import java.util.Arrays;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.PHflash;

/**
 * Flash at given pressure and enthalpy that also works when almost all of the fluid boils at one temperature.
 *
 * <p>
 * The standard flash searches for the temperature. In water with a little sugar or glycol, most of the enthalpy range
 * lies within a very small temperature interval. A temperature search then jumps between all liquid and all vapor and
 * stops with an error. In that case this class searches for the vapor fraction instead:
 * </p>
 *
 * <ol>
 * <li>Guess the vapor fraction. The liquid composition follows from the K-values: x = z / (1 + V (K - 1)).</li>
 * <li>Find the bubble point of this liquid. It gives the temperature, new K-values and the enthalpy of both
 * phases.</li>
 * <li>The given enthalpy lies between the two phase enthalpies. The lever rule gives a new vapor fraction.</li>
 * </ol>
 *
 * <p>
 * The steps are repeated until the vapor fraction is constant. The solution is accepted only if the enthalpy of the
 * final two-phase fluid is right and the liquid does not split in two liquids.
 * </p>
 *
 * @author NeqSim team
 * @version 1.0
 */
final class BoilingFlash {
  /** Largest number of rounds in the search for the vapor fraction. */
  private static final int MAX_ITERATIONS = 100;

  /** Largest change in vapor fraction in the last round. */
  private static final double VAPOR_FRACTION_TOLERANCE = 1.0e-10;

  /** Largest accepted relative error of the enthalpy. */
  private static final double ENTHALPY_TOLERANCE = 1.0e-6;

  /** Not to be created. */
  private BoilingFlash() {
  }

  /**
   * Flashes a fluid at given pressure and enthalpy.
   *
   * @param feed fluid to flash; not changed
   * @param pressure pressure in bara
   * @param enthalpy total enthalpy in J, or W for a flow
   * @return new flashed fluid, initialized to level 3
   * @throws PHflash.ConvergenceException if neither of the two methods finds a solution
   */
  static SystemInterface run(SystemInterface feed, double pressure, double enthalpy) {
    SystemInterface fluid = feed.clone();
    fluid.setPressure(pressure);
    try {
      new ThermodynamicOperations(fluid).PHflash(enthalpy);
      fluid.init(3);
      return fluid;
    } catch (PHflash.ConvergenceException failure) {
      SystemInterface boiling = feed.clone();
      boiling.setPressure(pressure);
      if (solveVaporFraction(boiling, enthalpy)) {
        return boiling;
      }
      throw failure;
    }
  }

  /**
   * Finds the vapor fraction that gives the enthalpy.
   *
   * @param fluid fluid at the right pressure; becomes the two-phase solution
   * @param enthalpy total enthalpy
   * @return true if a solution was found
   */
  private static boolean solveVaporFraction(SystemInterface fluid, double enthalpy) {
    double totalMoles = fluid.getTotalNumberOfMoles();
    double molarEnthalpy = enthalpy / totalMoles;
    double[] liquidMoles = new double[fluid.getNumberOfComponents()];
    double[] kValues = new double[liquidMoles.length];
    Arrays.fill(kValues, 1.0);
    SystemInterface boiling = fluid.clone();
    double vaporFraction = 0.0;
    double lastChange = 0.0;
    double damping = 1.0;
    for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
      for (int i = 0; i < liquidMoles.length; i++) {
        liquidMoles[i] = totalMoles * fluid.getComponent(i).getz() / (1.0 + vaporFraction * (kValues[i] - 1.0));
      }
      boiling.setMolarFlowRates(liquidMoles);
      try {
        new ThermodynamicOperations(boiling).bubblePointTemperatureFlash();
      } catch (Exception ex) {
        return false;
      }
      boiling.init(3);
      for (int i = 0; i < kValues.length; i++) {
        kValues[i] = boiling.getPhase(0).getComponent(i).getx() / boiling.getPhase(1).getComponent(i).getx();
      }
      double vaporEnthalpy = boiling.getPhase(0).getEnthalpy() / boiling.getPhase(0).getNumberOfMolesInPhase();
      double liquidEnthalpy = boiling.getPhase(1).getEnthalpy() / boiling.getPhase(1).getNumberOfMolesInPhase();
      double leverRule = (molarEnthalpy - liquidEnthalpy) / (vaporEnthalpy - liquidEnthalpy);
      if (!(leverRule > 0.0 && leverRule < 1.0) && iteration > 0) {
        return false;
      }
      double change = Math.min(1.0, Math.max(0.0, leverRule)) - vaporFraction;
      if (Math.abs(change) < VAPOR_FRACTION_TOLERANCE) {
        return setTwoPhaseState(fluid, boiling.getTemperature(), vaporFraction, kValues, enthalpy);
      }
      // A step back means that the last one was too long.
      damping = change * lastChange < 0.0 ? 0.5 * damping : damping;
      vaporFraction += damping * change;
      lastChange = change;
    }
    return false;
  }

  /**
   * Gives a fluid the solved two-phase state and checks it.
   *
   * @param fluid fluid with the total composition; changed
   * @param temperature temperature in K
   * @param vaporFraction mole fraction of vapor
   * @param kValues vapor mole fraction divided by liquid mole fraction for each component
   * @param enthalpy wanted total enthalpy
   * @return true if the state has the wanted enthalpy and only one liquid
   */
  private static boolean setTwoPhaseState(SystemInterface fluid, double temperature, double vaporFraction,
      double[] kValues, double enthalpy) {
    fluid.setTemperature(temperature);
    fluid.init(0);
    fluid.setNumberOfPhases(2);
    fluid.setPhaseType(0, PhaseType.GAS);
    fluid.setPhaseType(1, PhaseType.LIQUID);
    fluid.setBeta(0, vaporFraction);
    fluid.setBeta(1, 1.0 - vaporFraction);
    for (int i = 0; i < kValues.length; i++) {
      fluid.getPhase(0).getComponent(i).setK(kValues[i]);
      fluid.getPhase(1).getComponent(i).setK(kValues[i]);
    }
    fluid.calc_x_y();
    fluid.init(3);
    if (!(Math.abs(fluid.getEnthalpy() - enthalpy) <= ENTHALPY_TOLERANCE * Math.max(1.0, Math.abs(enthalpy)))) {
      return false;
    }
    SystemInterface liquid = fluid.phaseToSystem(1);
    liquid.setMultiPhaseCheck(true);
    liquid.setTemperature(temperature - 0.01);
    new ThermodynamicOperations(liquid).TPflash();
    return liquid.getNumberOfPhases() == 1;
  }
}
