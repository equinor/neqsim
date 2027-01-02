package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import neqsim.mcp.model.ApiEnvelope;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;

/**
 * Checks that a completed process run is physically possible, for every tool that solves a flowsheet many times.
 *
 * <p>
 * A run can converge and still describe a plant that can not exist, for example when a throttling valve is given an
 * outlet pressure above its inlet pressure. An optimizer prefers such points, because the pressure is free. The checks
 * are the ones that decide the quality gate of {@code runProcess}, so a point that a study accepts is also accepted
 * when it is run alone. They read the solved streams and need no extra calculation:
 * </p>
 * <ol>
 * <li>every stream has a pressure above absolute zero,</li>
 * <li>no throttling valve raises the pressure,</li>
 * <li>no heat exchanger has a cold stream that is warmer than the hot stream,</li>
 * <li>no compressor gets much liquid, lowers the pressure or runs outside its map,</li>
 * <li>no two-fluid pipe has lost its pressure before the end,</li>
 * <li>every unit closes its mass balance within the configured threshold,</li>
 * <li>no column publishes estimated products.</li>
 * </ol>
 *
 * <p>
 * One failed check makes the point invalid. Another unit that did not converge gives a warning, because its numbers can
 * be close to the solution. Add new checks here to apply them to all studies at once.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class SolvedProcessChecks {
  /** Issue code for units that do not close their mass balance. */
  static final String MASS_BALANCE_FAILED = "MASS_BALANCE_FAILED";

  /** Checks that make the process result invalid. */
  private final List<Validator.Issue> issues = new ArrayList<Validator.Issue>();
  /** Findings that need attention but do not make the point invalid, such as a hot compressor discharge. */
  private final List<Validator.Issue> notes = new ArrayList<Validator.Issue>();
  /** Units that did not converge in the process run. */
  private final UnsolvedUnits unsolved;

  /**
   * Stores the convergence result. Use {@link #of(ProcessSystem)}.
   *
   * @param unsolved units that did not converge
   */
  private SolvedProcessChecks(UnsolvedUnits unsolved) {
    this.unsolved = unsolved;
  }

  /**
   * Checks a flowsheet after its last run. The order of the checks decides which message is shown first, and is the
   * same as in {@code runProcess}.
   *
   * @param process flowsheet after its last run
   * @return failed checks and unsolved units
   */
  static SolvedProcessChecks of(ProcessSystem process) {
    SolvedProcessChecks checks = new SolvedProcessChecks(UnsolvedUnits.of(process));
    checks.issues.addAll(Validator.nonPositivePressureIssues(process));
    checks.issues.addAll(Validator.valvePressureIssues(process));
    checks.issues.addAll(Validator.temperatureCrossIssues(process));
    for (Validator.Issue issue : Validator.equipmentDutyIssues(process)) {
      if ("error".equals(issue.severity) || ProcessValidator.COMPRESSOR_OUTSIDE_MAP.equals(issue.code)) {
        checks.issues.add(issue);
      } else if ("warning".equals(issue.severity)) {
        checks.notes.add(issue);
      }
    }
    for (Validator.Issue issue : Validator.twoFluidPipeIssues(process)) {
      ("error".equals(issue.severity) ? checks.issues : checks.notes).add(issue);
    }
    checks.addMassBalanceIssue(process);
    if (checks.unsolved.hasEstimatedProducts()) {
      checks.issues.add(Validator.Issue.error(UnsolvedUnits.PRODUCTS_ESTIMATED, checks.unsolved.getSummary(),
          "Do not use the column products or duties. Change the column specification or solver and run again"));
    }
    return checks;
  }

  /**
   * Adds one issue that names all units with an open mass balance.
   *
   * @param process flowsheet after its last run
   */
  private void addMassBalanceIssue(ProcessSystem process) {
    // Sorted by name, so that the same model always gives the same message.
    Map<String, ProcessSystem.MassBalanceResult> failed = new TreeMap<>(process.getFailedMassBalance());
    if (failed.isEmpty()) {
      return;
    }
    List<String> units = new ArrayList<String>();
    for (Map.Entry<String, ProcessSystem.MassBalanceResult> entry : failed.entrySet()) {
      units.add(String.format(Locale.ROOT, "%s (%.3g %%)", entry.getKey(), entry.getValue().getPercentError()));
    }
    StringBuilder message = new StringBuilder("One or more units failed the configured mass-balance threshold: ")
        .append(String.join(", ", units));
    for (Validator.Issue emptyFeed : Validator.emptyFeedIssues(process)) {
      message.append(". ").append(emptyFeed.message);
    }
    issues.add(Validator.Issue.error(MASS_BALANCE_FAILED, message.toString(),
        "Check the specifications and convergence of these units"));
  }

  /**
   * Tells whether the solution is physically possible.
   *
   * @return false when at least one check failed
   */
  boolean isValid() {
    return issues.isEmpty();
  }

  /**
   * Gets the units that did not converge.
   *
   * @return unsolved units, empty when all converged
   */
  UnsolvedUnits getUnsolvedUnits() {
    return unsolved;
  }

  /**
   * Gets the most important finding in one sentence.
   *
   * @return first failed check, else the unsolved units, else the first note, else a confirmation
   */
  String getSummary() {
    if (!issues.isEmpty()) {
      return issues.get(0).message;
    }
    if (!unsolved.isEmpty()) {
      return unsolved.getSummary();
    }
    return notes.isEmpty() ? "Process simulation completed" : notes.get(0).message;
  }

  /**
   * Gets the quality-gate verdict that {@code runProcess} gives for the same solution.
   *
   * @return {@code failed}, {@code warning} or {@code passed}
   */
  String getVerdict() {
    if (issues.stream().anyMatch(issue -> "error".equals(issue.severity))) {
      return "failed";
    }
    return issues.isEmpty() && notes.isEmpty() && unsolved.isEmpty() ? "passed" : "warning";
  }

  /**
   * Gets the findings as response data.
   *
   * @return one object for each failed check and each note, with severity, code, message and remediation
   */
  JsonArray issuesToJson() {
    JsonArray array = new JsonArray();
    for (Validator.Issue issue : issues) {
      array.add(issue.toJson());
    }
    for (Validator.Issue note : notes) {
      array.add(note.toJson());
    }
    return array;
  }

  /**
   * Marks an evaluated trial. An invalid trial is not feasible, whatever its objective value is, and carries the
   * reason. The read values are kept, so that the caller can see what the invalid point would have given.
   *
   * @param trial trial result with a {@code feasible} flag from the evaluation
   */
  void applyToTrial(JsonObject trial) {
    if (!issues.isEmpty()) {
      trial.addProperty("feasible", false);
      trial.addProperty("infeasibleReason", getSummary());
      trial.add("issues", issuesToJson());
    }
    addUnsolvedUnits(trial);
  }

  /**
   * Lists the unsolved units in a response. The field is left out when every unit converged.
   *
   * @param response response object to extend
   */
  void addUnsolvedUnits(JsonObject response) {
    if (!unsolved.isEmpty()) {
      response.add("unsolvedUnits", unsolved.toJson());
    }
  }

  /**
   * Builds the validation block for a response with one solved process.
   *
   * @param successMessage message when all checks passed
   * @return validation block with the failed checks
   */
  JsonObject toValidation(String successMessage) {
    JsonObject validation = ApiEnvelope.validationStatus(isValid(), "solvedProcess",
        isValid() ? successMessage : getSummary());
    validation.add("issues", issuesToJson());
    return validation;
  }
}
