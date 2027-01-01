package neqsim.process.engineering.design;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import neqsim.process.engineering.calculation.EngineeringCalculationContext;
import neqsim.process.engineering.designcase.EngineeringCaseRunReport;
import neqsim.process.processmodel.ProcessSystem;

/** One discipline calculation participating in the iterative engineering design loop. */
public interface EngineeringDesignModule extends Serializable {
  /**
   * Returns the stable identifier for this design module.
   *
   * @return module identifier
   */
  String getId();

  /**
   * Module IDs whose selected updates must be available before this module is evaluated in an iteration.
   *
   * @return dependency IDs; empty by default
   */
  default List<String> getDependencies() {
    return Collections.emptyList();
  }

  /**
   * Evaluates this module for the current process and design case.
   *
   * @param process process system being evaluated
   * @param caseReport report for the current engineering case
   * @param state current engineering design state
   * @param context shared calculation context for the design iteration
   * @return result of this module's evaluation
   */
  EngineeringDesignModuleResult evaluate(ProcessSystem process, EngineeringCaseRunReport caseReport,
      EngineeringDesignState state, EngineeringCalculationContext context);
}
