package neqsim.process.operations;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import neqsim.process.automation.ProcessAutomation;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.pipeline.WaterHammerPipe;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.logic.action.SetValveOpeningAction;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Executes plant-agnostic operational scenarios on a NeqSim {@link ProcessSystem}.
 *
 * <p>
 * The runner reuses existing automation, process logic actions, and transient simulation instead of introducing new
 * equipment or controller abstractions.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public final class OperationalScenarioRunner {
  /** Ending of the automation address of a valve opening. */
  private static final String OPENING = ".percentValveOpening";

  /**
   * Private constructor for utility class.
   */
  private OperationalScenarioRunner() {
  }

  /**
   * Runs an operational scenario against a process system.
   *
   * @param process process system to manipulate
   * @param scenario ordered scenario to execute
   * @return execution result with logs and before/after values
   */
  public static OperationalScenarioResult run(ProcessSystem process, OperationalScenario scenario) {
    if (process == null) {
      throw new IllegalArgumentException("process must not be null");
    }
    if (scenario == null) {
      throw new IllegalArgumentException("scenario must not be null");
    }

    OperationalScenarioResult result = new OperationalScenarioResult(scenario.getName());
    Set<String> movedValves = new LinkedHashSet<String>();
    for (OperationalAction action : scenario.getActions()) {
      executeAction(process, action, result);
      String valveName = movedValve(action);
      if (process.getUnit(valveName) instanceof ThrottlingValve) {
        if (movedValves.add(valveName)) {
          checkThatOpeningMatters((ThrottlingValve) process.getUnit(valveName), scenario, result);
        }
      } else if (action.getType() == OperationalAction.ActionType.RUN_STEADY_STATE
          || action.getType() == OperationalAction.ActionType.RUN_TRANSIENT) {
        for (String moved : movedValves) {
          checkThatFlowCanPass((ThrottlingValve) process.getUnit(moved), result);
        }
      }
    }
    return result;
  }

  /**
   * Gives the name of the unit that gets a new opening.
   *
   * @param action action to inspect
   * @return unit name, or empty text when the action does not set an opening
   */
  private static String movedValve(OperationalAction action) {
    if (action.getType() == OperationalAction.ActionType.SET_VALVE_OPENING) {
      return action.getTarget();
    }
    if (action.getType() == OperationalAction.ActionType.SET_VARIABLE && action.getTarget().endsWith(OPENING)) {
      return action.getTarget().substring(0, action.getTarget().length() - OPENING.length());
    }
    return "";
  }

  /**
   * Adds an error when a scenario moves a valve that has a given outlet pressure, since nothing changes then.
   *
   * @param valve valve with a new opening
   * @param scenario scenario with all actions
   * @param result result object to update
   */
  private static void checkThatOpeningMatters(ThrottlingValve valve, OperationalScenario scenario,
      OperationalScenarioResult result) {
    if (valve.isCalcOutPressure()) {
      return;
    }
    boolean calculated = false;
    boolean pressureGiven = false;
    for (OperationalAction action : scenario.getActions()) {
      calculated = calculated || action.getType() == OperationalAction.ActionType.RUN_STEADY_STATE
          || action.getType() == OperationalAction.ActionType.RUN_TRANSIENT && valve.getCalculateSteadyState();
      pressureGiven = pressureGiven || action.getType() == OperationalAction.ActionType.SET_VARIABLE
          && action.getTarget().equals(valve.getName() + ".outletPressure");
    }
    if (!calculated) {
      return;
    }
    String text = "The opening of " + valve.getName()
        + " does not change the result, because the valve has a given outlet pressure";
    if (pressureGiven) {
      result.addWarning(text + ". The scenario sets that pressure itself");
    } else {
      result.addError(text + ". Give the valve Cv and isCalcOutPressure true, or use sizeCvFromBaseCase true on the "
          + "action to keep the Cv from the base case");
    }
  }

  /**
   * Adds an error when a moved valve cannot pass the given flow.
   *
   * @param valve valve with a new opening
   * @param result result object to update
   */
  private static void checkThatFlowCanPass(ThrottlingValve valve, OperationalScenarioResult result) {
    if (!valve.isCalcOutPressure() || !valve.getCalculateSteadyState()) {
      return;
    }
    double flow = valve.getInletStream().getFlowRate("kg/hr");
    double outlet = valve.getOutletStream().getPressure("bara");
    // 0.1 bara is the lower end of the pressure search in the valve sizing.
    if (flow > 1.0e-6 && !(outlet > 0.101)) {
      result.addError(String.format(java.util.Locale.ROOT,
          "%s cannot pass the given flow of %.0f kg/hr at %.1f %% opening. The results downstream are not valid. "
              + "Lower the flow, or open the valve more",
          valve.getName(), flow, valve.getPercentValveOpening()));
    }
  }

  /**
   * Executes one action and records its result.
   *
   * @param process process system
   * @param action action to execute
   * @param result result object to update
   */
  private static void executeAction(ProcessSystem process, OperationalAction action, OperationalScenarioResult result) {
    try {
      String observedAddress = observedAddress(action);
      captureValue(process, observedAddress, action.getUnit(), true, result);
      switch (action.getType()) {
      case SET_VARIABLE:
        process.getAutomation().setVariableValue(action.getTarget(), action.getValue(), action.getUnit());
        break;
      case SET_VALVE_OPENING:
        executeValveOpening(process, action, result);
        break;
      case APPLY_FIELD_INPUTS:
        process.applyFieldInputs();
        break;
      case RUN_STEADY_STATE:
        process.run();
        break;
      case RUN_TRANSIENT:
        runTransient(process, action);
        break;
      default:
        result.addWarning("Unsupported action type: " + action.getType());
        break;
      }
      captureValue(process, observedAddress, action.getUnit(), false, result);
      result.addActionLog(action.getDescription());
    } catch (RuntimeException ex) {
      result.addError(action.getDescription() + " failed: " + ex.getMessage());
    }
  }

  /**
   * Executes a valve-opening action using existing valve logic when possible.
   *
   * @param process process system
   * @param action valve action
   * @param result result object to update
   */
  private static void executeValveOpening(ProcessSystem process, OperationalAction action,
      OperationalScenarioResult result) {
    if (!(action.getValue() >= 0.0 && action.getValue() <= 100.0)) {
      throw new IllegalArgumentException("the opening must be between 0 and 100 %");
    }
    ProcessEquipmentInterface unit = process.getUnit(action.getTarget());
    if (unit instanceof ThrottlingValve) {
      ThrottlingValve valve = (ThrottlingValve) unit;
      if (action.isValveSizedFromBaseCase() && !valve.isCalcOutPressure()) {
        if (!valve.isValveKvSet()) {
          throw new IllegalStateException("the base case has not been run, so the valve has no Kv");
        }
        valve.setIsCalcOutPressure(true);
        result.addWarning(String.format(java.util.Locale.ROOT,
            "%s now has a calculated outlet pressure, with Kv %.4g (Cv %.4g) from the base case", valve.getName(),
            valve.getKv(), valve.getCv("US")));
      }
      if (action.getValue() == 0.0 && valve.isCalcOutPressure() && valve.getCalculateSteadyState()
          && valve.getInletStream().getFlowRate("kg/hr") > 1.0e-6) {
        throw new IllegalArgumentException(
            "a closed valve cannot pass the given flow. Set the feed flow to zero, or " + "use a dynamic model");
      }
      SetValveOpeningAction valveAction = new SetValveOpeningAction((ThrottlingValve) unit, action.getValue());
      valveAction.execute();
    } else if (unit instanceof WaterHammerPipe) {
      ((WaterHammerPipe) unit).setValveOpeningPercent(action.getValue());
    } else {
      process.getAutomation().setVariableValue(action.getTarget() + ".percentValveOpening", action.getValue(), "%");
    }
  }

  /**
   * Runs transient steps for an action.
   *
   * @param process process system
   * @param action transient action containing duration and time step
   */
  private static void runTransient(ProcessSystem process, OperationalAction action) {
    if (action.getDurationSeconds() <= 0.0) {
      throw new IllegalArgumentException("Transient duration must be positive");
    }
    if (action.getTimeStepSeconds() <= 0.0) {
      throw new IllegalArgumentException("Transient time step must be positive");
    }
    double remaining = action.getDurationSeconds();
    while (remaining > 1.0e-12) {
      double step = Math.min(action.getTimeStepSeconds(), remaining);
      process.runTransient(step, UUID.randomUUID());
      remaining -= step;
    }
  }

  /**
   * Returns the manipulated address observed for before and after values.
   *
   * @param action action to inspect
   * @return automation address or empty string
   */
  private static String observedAddress(OperationalAction action) {
    if (action.getType() == OperationalAction.ActionType.SET_VARIABLE) {
      return action.getTarget();
    }
    if (action.getType() == OperationalAction.ActionType.SET_VALVE_OPENING) {
      return action.getTarget() + ".percentValveOpening";
    }
    return "";
  }

  /**
   * Captures an automation value when the observed address is available.
   *
   * @param process process system
   * @param address automation address
   * @param unit unit of measure
   * @param before true for before-action storage, false for after-action storage
   * @param result result object to update
   */
  private static void captureValue(ProcessSystem process, String address, String unit, boolean before,
      OperationalScenarioResult result) {
    if (address == null || address.isEmpty()) {
      return;
    }
    ProcessAutomation automation = process.getAutomation();
    double value = automation.getVariableValue(address, unit);
    if (before) {
      result.putBeforeValue(address, value);
    } else {
      result.putAfterValue(address, value);
    }
  }
}