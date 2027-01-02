package neqsim.process.equipment.pipeline.evaporation;

import neqsim.fluidmechanics.flownode.fluidboundary.heatmasstransfer.nonequilibriumfluid.NonEquilibriumFluidBoundary;
import neqsim.fluidmechanics.flownode.twophasenode.TwoPhaseFlowNode;
import neqsim.thermo.system.SystemInterface;

/**
 * Solves the gas-liquid interface at successive positions of one pipe and refuses a result that is not a solution.
 *
 * <p>
 * Interface composition, interface temperature, component fluxes and heat fluxes are solved together with the coupled
 * Newton method of the film model. The method needs a start with two different phases. The interface of the previous
 * position is close to the new one, so it is tried first and saves most of the calculation time. Without it, or when it
 * fails, the starts are tie lines on the mixing line between the bulk phases. They are searched at the liquid
 * temperature, towards the gas temperature, and below the liquid temperature, because evaporation cools the interface.
 * </p>
 *
 * <p>
 * Close to the critical point the equations can have several solutions. All tie lines are therefore tried, and the
 * solution with the smallest component fluxes is used. The result then does not depend on the order of the starts, and
 * {@link #hasSeveralSolutions()} tells that a choice was made. Two identical phases also fulfil fugacity equality, but
 * they are not an interface. Such a solution is rejected.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
final class InterfaceFilmSolver {
  /** Gas temperature shares of the start temperatures between the bulk liquid and the bulk gas. */
  private static final double[] GAS_TEMPERATURE_SHARES = {0.0, 0.25, 0.5};
  /** Start temperatures below the bulk liquid, as temperature differences in K. */
  private static final double[] EVAPORATIVE_COOLING = {5.0, 10.0, 15.0, 20.0, 30.0, 40.0, 50.0};
  /** Lowest start temperature in K. */
  private static final double MINIMUM_START_TEMPERATURE = 50.0;
  /** An interface where no component has a larger |ln(y/x)| has the same phase on both sides. */
  private static final double IDENTICAL_PHASES_LOG_RATIO = 0.01;
  /** Relative flux difference above which two converged results are different solutions. */
  private static final double DIFFERENT_SOLUTION_TOLERANCE = 0.01;

  private SystemInterface previousInterface;
  private double[] previousFluxes;
  private boolean identicalPhasesFound;
  private boolean tieLineFound;
  private boolean severalSolutionsFound;
  private String tieLineFailure;

  /**
   * Signals that no valid gas-liquid interface was found at a position.
   *
   * @author NeqSim Development Team
   * @version 1.0
   */
  static final class NoInterfaceException extends Exception {
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message cause in words that the user of the study can act on
     */
    NoInterfaceException(String message) {
      super(message);
    }
  }

  /**
   * Solves the interface of a flow node. The fluxes are then available from its fluid boundary.
   *
   * @param node initialised gas-liquid node with mass and heat transfer switched on
   * @throws NoInterfaceException if the film equations have no verified solution with two different phases
   */
  void solve(TwoPhaseFlowNode node) throws NoInterfaceException {
    NonEquilibriumFluidBoundary boundary = (NonEquilibriumFluidBoundary) node.getFluidBoundary();
    if (!isCoupledSolutionAvailable(node.getBulkSystem())) {
      solveSegregated(node, boundary);
      return;
    }
    identicalPhasesFound = false;
    tieLineFound = false;
    tieLineFailure = null;
    boundary.setCoupledMassHeatTransferEnabled(true);
    if (previousInterface != null && solveFrom(node, boundary, previousInterface, previousFluxes)) {
      return;
    }
    if (!solveFromTieLines(node, boundary) && !solveFrom(node, boundary, null, null)) {
      throw new NoInterfaceException(describeFailure(node.getBulkSystem()));
    }
  }

  /**
   * Tells whether the film equations had more than one solution at a position solved so far.
   *
   * @return true if the choice between the solutions affects the result
   */
  boolean hasSeveralSolutions() {
    return severalSolutionsFound;
  }

  /**
   * Solves from every tie line that is found and leaves the boundary in the solution with the smallest fluxes.
   *
   * @param node flow node
   * @param boundary film model of the node
   * @return true if at least one start gave two different phases
   */
  private boolean solveFromTieLines(TwoPhaseFlowNode node, NonEquilibriumFluidBoundary boundary) {
    SystemInterface bestInterface = null;
    double[] bestFluxes = null;
    for (double temperature : startTemperatures(node.getBulkSystem())) {
      SystemInterface tieLine = boundary.findTieLineOnMixingLine(temperature);
      if (tieLine == null) {
        continue;
      }
      tieLineFound = true;
      if (!solveFrom(node, boundary, tieLine, null)) {
        continue;
      }
      if (bestFluxes != null) {
        double difference = totalTransfer(previousFluxes) - totalTransfer(bestFluxes);
        if (Math.abs(difference) > DIFFERENT_SOLUTION_TOLERANCE * totalTransfer(bestFluxes)) {
          severalSolutionsFound = true;
        }
        if (difference >= 0.0) {
          continue;
        }
      }
      bestInterface = previousInterface;
      bestFluxes = previousFluxes;
    }
    // The last start was not always the selected one. This converges at once, because it starts from the solution.
    return bestInterface != null && solveFrom(node, boundary, bestInterface, bestFluxes);
  }

  /**
   * Adds the magnitudes of the component fluxes.
   *
   * @param fluxes component fluxes in mol/(m2 s)
   * @return sum of the magnitudes in mol/(m2 s)
   */
  private static double totalTransfer(double[] fluxes) {
    double total = 0.0;
    for (double flux : fluxes) {
      total += Math.abs(flux);
    }
    return total;
  }

  /**
   * Checks whether the coupled solution covers a fluid. It has no model for ions or chemical reactions.
   *
   * @param bulk bulk gas and liquid
   * @return true for a molecular, nonreactive fluid
   */
  private static boolean isCoupledSolutionAvailable(SystemInterface bulk) {
    if (bulk.isChemicalSystem()) {
      return false;
    }
    for (int component = 0; component < bulk.getNumberOfComponents(); component++) {
      if (bulk.getPhase(0).getComponent(component).getIonicCharge() != 0.0) {
        return false;
      }
    }
    return true;
  }

  /**
   * Solves mass and heat transfer in turn, for the fluids that the coupled solution does not cover.
   *
   * @param node flow node
   * @param boundary film model of the node
   * @throws NoInterfaceException if the iteration has not converged
   */
  private static void solveSegregated(TwoPhaseFlowNode node, NonEquilibriumFluidBoundary boundary)
      throws NoInterfaceException {
    node.calcFluxes();
    if (!boundary.isSegregatedMassTransferConverged()) {
      throw new NoInterfaceException("The interface equations did not converge for this ionic or reactive fluid.");
    }
  }

  /**
   * Tries one start and keeps the solution as start for the next position.
   *
   * @param node flow node
   * @param boundary film model of the node
   * @param start two-phase start, or null for the default start of the film model
   * @param fluxes start fluxes in mol/(m2 s), or null
   * @return true if the solution converged to two different phases
   */
  private boolean solveFrom(TwoPhaseFlowNode node, NonEquilibriumFluidBoundary boundary, SystemInterface start,
      double[] fluxes) {
    try {
      boundary.setCoupledFilmStart(start, fluxes);
      node.calcFluxes();
    } catch (RuntimeException exception) {
      if (start != null) {
        tieLineFailure = exception.getMessage();
      }
      return false;
    }
    if (hasIdenticalPhases(boundary.getInterphaseSystem())) {
      identicalPhasesFound = true;
      return false;
    }
    previousInterface = boundary.getInterphaseSystem().clone();
    previousFluxes = boundary.calcFluxes();
    return true;
  }

  /**
   * Lists the temperatures at which a tie line is searched.
   *
   * @param bulk bulk gas and liquid
   * @return temperatures in K
   */
  private static double[] startTemperatures(SystemInterface bulk) {
    double gasTemperature = bulk.getPhase(0).getTemperature();
    double liquidTemperature = bulk.getPhase(1).getTemperature();
    double[] temperatures = new double[GAS_TEMPERATURE_SHARES.length + EVAPORATIVE_COOLING.length];
    int index = 0;
    for (double share : GAS_TEMPERATURE_SHARES) {
      temperatures[index++] = liquidTemperature + share * (gasTemperature - liquidTemperature);
    }
    for (double cooling : EVAPORATIVE_COOLING) {
      temperatures[index++] = Math.max(MINIMUM_START_TEMPERATURE, liquidTemperature - cooling);
    }
    return temperatures;
  }

  /**
   * Compares the compositions on the two sides of an interface.
   *
   * @param interfaceState converged interface
   * @return true if the mole fractions of all components are the same within one percent
   */
  static boolean hasIdenticalPhases(SystemInterface interfaceState) {
    for (int component = 0; component < interfaceState.getNumberOfComponents(); component++) {
      double ratio = interfaceState.getPhase(0).getComponent(component).getx()
          / interfaceState.getPhase(1).getComponent(component).getx();
      if (Math.abs(Math.log(ratio)) > IDENTICAL_PHASES_LOG_RATIO) {
        return false;
      }
    }
    return true;
  }

  /**
   * Explains why no interface was found.
   *
   * @param bulk bulk gas and liquid
   * @return explanation with pressure and temperatures
   */
  private String describeFailure(SystemInterface bulk) {
    String conditions = " at " + bulk.getPressure() + " bara, gas " + bulk.getPhase(0).getTemperature()
        + " K and liquid " + bulk.getPhase(1).getTemperature() + " K";
    if (identicalPhasesFound || !tieLineFound) {
      return "No interface with two different phases was found" + conditions
          + ". The gas and the liquid can be miscible here (near-critical or supercritical), and then there is no "
          + "evaporation or dissolution through an interface.";
    }
    return "The interface equations did not converge" + conditions + ", which can happen close to the critical point ("
        + tieLineFailure + ").";
  }
}
