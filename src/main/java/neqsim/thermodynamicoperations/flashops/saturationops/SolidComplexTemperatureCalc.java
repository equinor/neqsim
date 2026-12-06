package neqsim.thermodynamicoperations.flashops.saturationops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;
import neqsim.util.exception.TooManyIterationsException;

/**
 * SolidComplexTemperatureCalc class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class SolidComplexTemperatureCalc extends ConstantDutyTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(SolidComplexTemperatureCalc.class);

  private String comp1;
  private String comp2;
  private SolidComplexTemperatureResult result = SolidComplexTemperatureResult.failed(0, Double.NaN, "", "",
      "Calculation has not run.");
  /** Default Kcomplex value. */
  public double Kcomplex = 0.133736021815520500;
  /** Default HrefComplex value. */
  public double HrefComplex = 4598.717135;
  /** Default TrefComplex value. */
  public double TrefComplex = 244.19;

  /**
   * Constructor for SolidComplexTemperatureCalc.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SolidComplexTemperatureCalc(SystemInterface system) {
    super(system);
  }

  /**
   * Constructor for SolidComplexTemperatureCalc.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param comp1 a {@link java.lang.String} object
   * @param comp2 a {@link java.lang.String} object
   */
  public SolidComplexTemperatureCalc(SystemInterface system, String comp1, String comp2) {
    this(system);
    this.comp1 = comp1;
    this.comp2 = comp2;

    if (isWaterPair("MEG")) {
      Kcomplex = 0.168048;
      HrefComplex = 14450.0;
      TrefComplex = 223.95;
    } else if (isWaterPair("TEG")) {
      // Kcomplex = 0.157232243643;
      Kcomplex = 0.148047309951772870;
      // HrefComplex = 4863.59239495220;
      HrefComplex = 6629.1366952637;
      TrefComplex = 244.19;
    } else if (isWaterPair("methanol")) {
      Kcomplex = 0.208059;
      HrefComplex = 8540.0;
      TrefComplex = 171.25;
    }
  }

  /**
   * Checks for a built-in water complex in either component order.
   *
   * @param solute complex-forming component other than water
   * @return true if this pair consists of water and the specified solute
   */
  private boolean isWaterPair(String solute) {
    return (solute.equals(comp1) && "water".equals(comp2)) || ("water".equals(comp1) && solute.equals(comp2));
  }

  /**
   * runOld.
   */
  public void runOld() {
    double sumx = 0.0;
    // system.setHydrateCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(system);
    int iter = 0;
    double funkOld = 0.0;
    double deltaT = 1.0;
    double[] Ksolid = new double[system.getPhase(0).getNumberOfComponents()];
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      Ksolid[i] = 1.0;
    }

    do {
      iter++;
      ops.TPflash();
      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        if (system.getPhases()[5].getComponent(i).getName().equals("water")
            || system.getPhases()[5].getComponent(i).getName().equals("MEG")) {
          system.getPhases()[5].getComponent(i).setx(0.5);
        } else {
          system.getPhases()[5].getComponent(i).setx(1e-20);
        }
      }
      logger.info("Temperaure  " + system.getTemperature() + " sumx " + sumx);
      sumx = 0.0;
      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        // system.getPhases()[5].getComponent(i).setx(Ksolid[i] *
        // system.getPhase(0).getComponent(i).getx());
        // if (system.getPhases()[5].getComponent(i).getx() > 0.000001) {
        Ksolid[i] = system.getPhase(0).getComponent(i).getFugacityCoefficient()
            / system.getPhases()[5].getComponent(i).fugcoef(system.getPhases()[5]);
        sumx += Ksolid[i] * system.getPhase(0).getComponent(i).getx();
        // }
      }
      double funk = sumx - 1.0;
      double dfunkdt = (funk - funkOld) / deltaT;
      funkOld = funk;
      double dT = -funk / dfunkdt;
      double oldTemp = system.getTemperature();
      if (iter > 1) {
        system.setTemperature(system.getTemperature() + dT * iter * 1.0 / (5.0 + iter));
      } else {
        system.setTemperature(system.getTemperature() + 0.01);
      }
      deltaT = system.getTemperature() - oldTemp;
      logger.info("Temperaure  " + system.getTemperature() + " sumx " + sumx);
    } while (Math.abs(sumx - 1.0) > 1e-8);
    logger.info("sumx " + sumx);

    system.setNumberOfPhases(system.getNumberOfPhases() + 1);
    system.setPhaseIndex(system.getNumberOfPhases() - 1, 5);
    system.setBeta(system.getNumberOfPhases() - 1, 1e-10);
    system.init(3);
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    validateInputs();
    ThermodynamicOperations trialOperations = new ThermodynamicOperations(system.clone());
    result = solve(trialOperations);
    if (!result.isConverged()) {
      return;
    }

    double equilibriumTemperature = result.getTemperatureK();
    double finalResidual = evaluateResidual(trialOperations, equilibriumTemperature);
    int totalIterations = result.getIterations() + 1;
    if (!Double.isFinite(finalResidual) || Math.abs(finalResidual) >= 1.0e-10) {
      result = SolidComplexTemperatureResult.failed(totalIterations, finalResidual, comp1, comp2,
          "The final trial state does not satisfy solid-complex equilibrium.");
      return;
    }
    system.setTemperature(equilibriumTemperature);
    result = SolidComplexTemperatureResult.converged(equilibriumTemperature, totalIterations, finalResidual, comp1,
        comp2);
  }

  /**
   * Returns the outcome of the latest run.
   *
   * @return latest solid-complex temperature result
   */
  public SolidComplexTemperatureResult getResult() {
    return result;
  }

  /**
   * Validates the fluid, component pair and equilibrium parameters before any flash is run.
   *
   * @throws IllegalArgumentException if the fluid or complex definition is invalid
   */
  private void validateInputs() {
    if (system == null) {
      throw new IllegalArgumentException("A thermodynamic system is required for a solid-complex temperature.");
    }
    if (comp1 == null || comp2 == null || comp1.trim().isEmpty() || comp2.trim().isEmpty()) {
      throw new IllegalArgumentException("Both component names are required for a solid-complex temperature.");
    }
    if (comp1.equalsIgnoreCase(comp2)) {
      throw new IllegalArgumentException("A solid complex requires two different components.");
    }
    if (!Double.isFinite(system.getPressure()) || system.getPressure() <= 0.0) {
      throw new IllegalArgumentException("Solid-complex temperature requires positive finite absolute pressure.");
    }
    double temperature = system.getTemperature();
    if (!Double.isFinite(temperature) || temperature < 0.5 || temperature > 5000.0) {
      throw new IllegalArgumentException("Initial temperature must be between 0.5 and 5000 K.");
    }
    if (!system.getPhase(0).hasComponent(comp1) || !system.getPhase(0).hasComponent(comp2)) {
      throw new IllegalArgumentException(
          "Both complex components must be present in the fluid: " + comp1 + ", " + comp2 + ".");
    }
    if (system.getPhase(0).getComponent(comp1).getNumberOfmoles() <= 0.0
        || system.getPhase(0).getComponent(comp2).getNumberOfmoles() <= 0.0) {
      throw new IllegalArgumentException("Both complex components must have positive overall mole fractions.");
    }
    if (!Double.isFinite(Kcomplex) || Kcomplex <= 0.0 || !Double.isFinite(HrefComplex) || !Double.isFinite(TrefComplex)
        || TrefComplex <= 0.0) {
      throw new IllegalArgumentException(
          "Solid-complex equilibrium parameters must be finite and positive where required.");
    }
  }

  /**
   * Finds and refines a temperature bracket for the complex equilibrium.
   *
   * @param operations thermodynamic operations bound to the cloned fluid
   * @return converged or failed numerical result
   */
  private SolidComplexTemperatureResult solve(ThermodynamicOperations operations) {
    final double residualTolerance = 1.0e-10;
    final int maximumBracketIterations = 50;
    final int maximumSolverIterations = 100;
    final double minimumTemperature = 0.5;
    final double maximumTemperature = 5000.0;
    double centerTemperature = operations.getSystem().getTemperature();
    double centerResidual = evaluateResidual(operations, centerTemperature);
    int iterations = 1;
    if (Double.isFinite(centerResidual) && Math.abs(centerResidual) < residualTolerance) {
      return SolidComplexTemperatureResult.converged(centerTemperature, iterations, centerResidual, comp1, comp2);
    }

    double lowerPreviousTemperature = centerTemperature;
    double lowerPreviousResidual = centerResidual;
    double upperPreviousTemperature = centerTemperature;
    double upperPreviousResidual = centerResidual;
    boolean lowerPreviousValid = Double.isFinite(centerResidual);
    boolean upperPreviousValid = lowerPreviousValid;
    boolean triedMinimum = centerTemperature <= minimumTemperature;
    boolean triedMaximum = centerTemperature >= maximumTemperature;
    double span = Math.max(0.1, centerTemperature * 0.01);
    TemperatureBracket bracket = null;
    for (int bracketIteration = 0; bracketIteration < maximumBracketIterations; bracketIteration++) {
      double lowerTemperature = Math.max(minimumTemperature, centerTemperature - span);
      double lowerResidual = Double.NaN;
      if (!triedMinimum) {
        lowerResidual = evaluateResidual(operations, lowerTemperature);
        iterations++;
        triedMinimum = lowerTemperature <= minimumTemperature;
      }
      if (Double.isFinite(lowerResidual)) {
        if (Math.abs(lowerResidual) < residualTolerance) {
          return SolidComplexTemperatureResult.converged(lowerTemperature, iterations, lowerResidual, comp1, comp2);
        }
        if (lowerPreviousValid && hasSignChange(lowerResidual, lowerPreviousResidual)) {
          bracket = new TemperatureBracket(lowerTemperature, lowerPreviousTemperature, lowerResidual);
          break;
        }
        lowerPreviousTemperature = lowerTemperature;
        lowerPreviousResidual = lowerResidual;
        lowerPreviousValid = true;
      }

      double upperTemperature = Math.min(maximumTemperature, centerTemperature + span);
      double upperResidual = Double.NaN;
      if (!triedMaximum) {
        upperResidual = evaluateResidual(operations, upperTemperature);
        iterations++;
        triedMaximum = upperTemperature >= maximumTemperature;
      }
      if (Double.isFinite(upperResidual)) {
        if (Math.abs(upperResidual) < residualTolerance) {
          return SolidComplexTemperatureResult.converged(upperTemperature, iterations, upperResidual, comp1, comp2);
        }
        if (upperPreviousValid && hasSignChange(upperPreviousResidual, upperResidual)) {
          bracket = new TemperatureBracket(upperPreviousTemperature, upperTemperature, upperPreviousResidual);
          break;
        }
        upperPreviousTemperature = upperTemperature;
        upperPreviousResidual = upperResidual;
        upperPreviousValid = true;
      }

      if (triedMinimum && triedMaximum) {
        break;
      }
      span = Math.min(span * 1.8, maximumTemperature - minimumTemperature);
    }
    if (bracket == null) {
      return SolidComplexTemperatureResult.failed(iterations, centerResidual, comp1, comp2,
          "Could not bracket the solid-complex equilibrium temperature between " + minimumTemperature + " and "
              + maximumTemperature + " K.");
    }

    return solveBracket(operations, bracket, iterations, maximumSolverIterations, residualTolerance);
  }

  /**
   * Refines a valid temperature bracket by bisection and verifies the equilibrium residual.
   *
   * @param operations thermodynamic operations bound to the cloned fluid
   * @param bracket sign-changing temperature bracket
   * @param iterations flash evaluations already performed
   * @param maximumIterations maximum bisection iterations
   * @param residualTolerance convergence tolerance for the dimensionless residual
   * @return converged or failed numerical result
   */
  private SolidComplexTemperatureResult solveBracket(ThermodynamicOperations operations, TemperatureBracket bracket,
      int iterations, int maximumIterations, double residualTolerance) {
    double lowerTemperature = bracket.lowerTemperature;
    double upperTemperature = bracket.upperTemperature;
    double lowerResidual = bracket.lowerResidual;
    double trialTemperature = Double.NaN;
    double trialResidual = Double.NaN;

    for (int iteration = 0; iteration < maximumIterations; iteration++) {
      trialTemperature = 0.5 * (lowerTemperature + upperTemperature);
      trialResidual = evaluateResidual(operations, trialTemperature);
      iterations++;
      if (!Double.isFinite(trialResidual)) {
        double lowerTrialTemperature = 0.75 * lowerTemperature + 0.25 * upperTemperature;
        double upperTrialTemperature = 0.25 * lowerTemperature + 0.75 * upperTemperature;
        double lowerTrialResidual = evaluateResidual(operations, lowerTrialTemperature);
        double upperTrialResidual = evaluateResidual(operations, upperTrialTemperature);
        iterations += 2;
        if (Double.isFinite(lowerTrialResidual)
            && (!Double.isFinite(upperTrialResidual) || Math.abs(lowerTrialResidual) <= Math.abs(upperTrialResidual))) {
          trialTemperature = lowerTrialTemperature;
          trialResidual = lowerTrialResidual;
        } else if (Double.isFinite(upperTrialResidual)) {
          trialTemperature = upperTrialTemperature;
          trialResidual = upperTrialResidual;
        } else {
          return SolidComplexTemperatureResult.failed(iterations, Double.NaN, comp1, comp2,
              "No valid aqueous equilibrium state was found inside the solid-complex temperature bracket.");
        }
      }
      if (Math.abs(trialResidual) < residualTolerance) {
        return SolidComplexTemperatureResult.converged(trialTemperature, iterations, trialResidual, comp1, comp2);
      }
      if (upperTemperature - lowerTemperature < 1.0e-10) {
        return SolidComplexTemperatureResult.failed(iterations, trialResidual, comp1, comp2,
            "The solid-complex temperature bracket collapsed without satisfying equilibrium.");
      }
      if (hasSignChange(lowerResidual, trialResidual)) {
        upperTemperature = trialTemperature;
      } else {
        lowerTemperature = trialTemperature;
        lowerResidual = trialResidual;
      }
    }
    return SolidComplexTemperatureResult.failed(iterations, trialResidual, comp1, comp2,
        "The bracketed solid-complex temperature solve did not converge within " + maximumIterations + " iterations.");
  }

  /**
   * Evaluates the dimensionless complex equilibrium residual at a trial temperature.
   *
   * @param operations thermodynamic operations bound to the fluid
   * @param temperature trial temperature in kelvin
   * @return logarithmic activity equilibrium residual, or NaN if no valid aqueous state exists
   */
  private double evaluateResidual(ThermodynamicOperations operations, double temperature) {
    SystemInterface trial = operations.getSystem();
    try {
      trial.setTemperature(temperature);
      operations.TPflash(false);
      return aqueousResidual(trial, temperature);
    } catch (RuntimeException exception) {
      for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
        if (cause instanceof IsNaNException || cause instanceof TooManyIterationsException) {
          logger.debug("Skipping invalid solid-complex trial at {} K", temperature, exception);
          // A failed flash can leave invalid phase state. Reuse the working fluid only after successful trials.
          operations.setSystem(system.clone());
          return Double.NaN;
        }
      }
      throw exception;
    }
  }

  /**
   * Calculates the complex equilibrium residual from a flashed fluid.
   *
   * @param targetSystem flashed trial fluid
   * @param temperature trial temperature in kelvin
   * @return the logarithmic equilibrium residual, or NaN if the aqueous activities are unavailable
   */
  private double aqueousResidual(SystemInterface targetSystem, double temperature) {
    if (!targetSystem.hasPhaseType("aqueous")) {
      return Double.NaN;
    }
    neqsim.thermo.phase.PhaseInterface aqueous = targetSystem.getPhaseOfType("aqueous");
    int componentNumber1 = aqueous.getComponent(comp1).getComponentNumber();
    int componentNumber2 = aqueous.getComponent(comp2).getComponentNumber();
    double activityCoefficient1 = aqueous.getActivityCoefficient(componentNumber1);
    double activityCoefficient2 = aqueous.getActivityCoefficient(componentNumber2);
    double moleFraction1 = aqueous.getComponent(componentNumber1).getx();
    double moleFraction2 = aqueous.getComponent(componentNumber2).getx();
    if (!Double.isFinite(activityCoefficient1) || activityCoefficient1 <= 0.0 || !Double.isFinite(activityCoefficient2)
        || activityCoefficient2 <= 0.0 || !Double.isFinite(moleFraction1) || moleFraction1 <= 0.0
        || !Double.isFinite(moleFraction2) || moleFraction2 <= 0.0) {
      return Double.NaN;
    }
    return Math.log(activityCoefficient1) + Math.log(moleFraction1) + Math.log(activityCoefficient2)
        + Math.log(moleFraction2) - Math.log(Kcomplex)
        - HrefComplex / ThermodynamicConstantsInterface.R * (1.0 / TrefComplex - 1.0 / temperature);
  }

  /**
   * Checks whether two finite residuals straddle zero.
   *
   * @param first first residual
   * @param second second residual
   * @return true when the residuals have opposite signs
   */
  private boolean hasSignChange(double first, double second) {
    return (first < 0.0 && second > 0.0) || (first > 0.0 && second < 0.0);
  }

  /**
   * Stores the temperatures and residuals at either end of a solid-complex equilibrium bracket.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class TemperatureBracket {
    private final double lowerTemperature;
    private final double upperTemperature;
    private final double lowerResidual;

    /**
     * Creates a sign-changing temperature bracket.
     *
     * @param lowerTemperature lower bound in kelvin
     * @param upperTemperature upper bound in kelvin
     * @param lowerResidual residual at the lower bound
     */
    private TemperatureBracket(double lowerTemperature, double upperTemperature, double lowerResidual) {
      this.lowerTemperature = lowerTemperature;
      this.upperTemperature = upperTemperature;
      this.lowerResidual = lowerResidual;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }

  /**
   * getKcomplex.
   *
   * @return the Kcomplex
   */
  public double getKcomplex() {
    return Kcomplex;
  }

  /**
   * setKcomplex.
   *
   * @param Kcomplex the Kcomplex to set
   */
  public void setKcomplex(double Kcomplex) {
    this.Kcomplex = Kcomplex;
  }

  /**
   * getHrefComplex.
   *
   * @return the HrefComplex
   */
  public double getHrefComplex() {
    return HrefComplex;
  }

  /**
   * setHrefComplex.
   *
   * @param HrefComplex the HrefComplex to set
   */
  public void setHrefComplex(double HrefComplex) {
    this.HrefComplex = HrefComplex;
  }

  /**
   * getTrefComplex.
   *
   * @return the TrefComplex
   */
  public double getTrefComplex() {
    return TrefComplex;
  }

  /**
   * setTrefComplex.
   *
   * @param TrefComplex the TrefComplex to set
   */
  public void setTrefComplex(double TrefComplex) {
    this.TrefComplex = TrefComplex;
  }
}
