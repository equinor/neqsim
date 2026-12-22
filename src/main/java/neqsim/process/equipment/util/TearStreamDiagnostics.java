package neqsim.process.equipment.util;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Convergence record of one {@link Recycle} tear stream in the last solve: tolerances, iteration count, the variable
 * that limits convergence and the residual of each variable per iteration.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class TearStreamDiagnostics implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  private final String name;
  private final boolean solved;
  private final int iterationCount;
  private final String accelerationMethod;
  private final double flowTolerance;
  private final double compositionTolerance;
  private final double temperatureTolerance;
  private final double pressureTolerance;
  private final ArrayList<Iteration> iterations;

  /**
   * Creates a record from the current state of a recycle.
   *
   * @param recycle the recycle to read
   * @param iterations the recorded iterations, oldest first
   */
  TearStreamDiagnostics(Recycle recycle, List<Iteration> iterations) {
    this.name = recycle.getName();
    this.solved = recycle.solved();
    this.iterationCount = recycle.getIterations();
    this.accelerationMethod = recycle.getAccelerationMethod().name();
    this.flowTolerance = recycle.getFlowTolerance();
    this.compositionTolerance = recycle.getCompositionTolerance();
    this.temperatureTolerance = recycle.getTemperatureTolerance();
    this.pressureTolerance = recycle.getPressureTolerance();
    this.iterations = new ArrayList<Iteration>(iterations);
  }

  /**
   * Gets the recycle name.
   *
   * @return the recycle name
   */
  public String getName() {
    return name;
  }

  /**
   * Returns whether the recycle was solved.
   *
   * @return true if the recycle met its convergence criteria
   */
  public boolean isSolved() {
    return solved;
  }

  /**
   * Gets the number of iterations in the last solve.
   *
   * @return the iteration count, which can exceed the number of recorded iterations
   */
  public int getIterationCount() {
    return iterationCount;
  }

  /**
   * Gets the acceleration method in use at the end of the solve.
   *
   * @return the {@link AccelerationMethod} name
   */
  public String getAccelerationMethod() {
    return accelerationMethod;
  }

  /**
   * Gets the recorded iterations, oldest first.
   *
   * @return an unmodifiable list with at most the last {@link Recycle#MAX_RECORDED_ITERATIONS} iterations
   */
  public List<Iteration> getIterations() {
    return Collections.unmodifiableList(iterations);
  }

  /**
   * Gets the variable with the largest residual relative to its tolerance in the last iteration.
   *
   * @return "flow", "composition", "temperature" or "pressure", or null if no iteration was recorded
   */
  public String getLimitingVariable() {
    if (iterations.isEmpty()) {
      return null;
    }
    Iteration last = iterations.get(iterations.size() - 1);
    String[] names = {"flow", "composition", "temperature", "pressure"};
    double[] ratios = {Math.abs(last.flowResidual) / flowTolerance,
        Math.abs(last.compositionResidual) / compositionTolerance,
        Math.abs(last.temperatureResidual) / temperatureTolerance,
        Math.abs(last.pressureResidual) / pressureTolerance};
    int worst = 0;
    for (int i = 1; i < ratios.length; i++) {
      if (ratios[i] > ratios[worst]) {
        worst = i;
      }
    }
    return names[worst];
  }

  /**
   * Returns the record as an ordered map.
   *
   * @return map of names to values
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("name", name);
    map.put("solved", solved);
    map.put("iterationCount", iterationCount);
    map.put("accelerationMethod", accelerationMethod);
    map.put("limitingVariable", getLimitingVariable());
    Map<String, Object> tolerances = new LinkedHashMap<String, Object>();
    tolerances.put("flow", flowTolerance);
    tolerances.put("composition", compositionTolerance);
    tolerances.put("temperature", temperatureTolerance);
    tolerances.put("pressure", pressureTolerance);
    map.put("tolerances", tolerances);
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    for (Iteration iteration : iterations) {
      rows.add(iteration.toMap());
    }
    map.put("iterations", rows);
    return map;
  }

  /** Residuals of one recycle iteration, measured before acceleration. */
  public static final class Iteration implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    private final int number;
    private final double massFlow;
    private final double flowResidual;
    private final double compositionResidual;
    private final double temperatureResidual;
    private final double pressureResidual;

    /**
     * Creates an iteration record.
     *
     * @param number the iteration number
     * @param massFlow the mass flow of the tear stream in kg/hr
     * @param flowResidual the flow residual, see {@link Recycle#flowBalanceCheck()} for its unit
     * @param compositionResidual the sum of absolute mole-fraction changes
     * @param temperatureResidual the temperature residual in percent
     * @param pressureResidual the pressure residual in percent
     */
    Iteration(int number, double massFlow, double flowResidual, double compositionResidual, double temperatureResidual,
        double pressureResidual) {
      this.number = number;
      this.massFlow = massFlow;
      this.flowResidual = flowResidual;
      this.compositionResidual = compositionResidual;
      this.temperatureResidual = temperatureResidual;
      this.pressureResidual = pressureResidual;
    }

    /**
     * Gets the iteration number.
     *
     * @return the iteration number, starting at one
     */
    public int getNumber() {
      return number;
    }

    /**
     * Gets the mass flow of the tear stream.
     *
     * @return the mass flow in kg/hr
     */
    public double getMassFlow() {
      return massFlow;
    }

    /**
     * Gets the flow residual.
     *
     * @return the flow residual, in the unit of {@link Recycle#flowBalanceCheck()}
     */
    public double getFlowResidual() {
      return flowResidual;
    }

    /**
     * Gets the composition residual.
     *
     * @return the sum of absolute mole-fraction changes
     */
    public double getCompositionResidual() {
      return compositionResidual;
    }

    /**
     * Gets the temperature residual.
     *
     * @return the temperature residual in percent
     */
    public double getTemperatureResidual() {
      return temperatureResidual;
    }

    /**
     * Gets the pressure residual.
     *
     * @return the pressure residual in percent
     */
    public double getPressureResidual() {
      return pressureResidual;
    }

    /**
     * Returns the iteration as an ordered map.
     *
     * @return map of names to values
     */
    Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("iteration", number);
      map.put("massFlow_kg_hr", massFlow);
      map.put("flow", flowResidual);
      map.put("composition", compositionResidual);
      map.put("temperature", temperatureResidual);
      map.put("pressure", pressureResidual);
      return map;
    }
  }
}
