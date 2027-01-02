package neqsim.mcp.runners;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessModel;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Lists the units that did not converge in a completed process run, with the reason each unit gives.
 *
 * <p>
 * A run that throws no exception is not necessarily solved. A distillation column that rejects its tray solution
 * publishes a flash of the mixed feed as an estimate, and a recycle loop can stop at its iteration limit. Both leave
 * finite, mass-balanced streams, so neither the report nor the mass-balance check reveals them. The list is built by
 * asking every active unit once, after the last run, which costs no extra calculation. Bypassed and locked units are
 * skipped because they are not part of the solution, the same rule as {@link ProcessSystem#solved()}.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class UnsolvedUnits {
  /** Warning code for a column whose public products are an estimate. */
  static final String PRODUCTS_ESTIMATED = "COLUMN_PRODUCTS_ESTIMATED";
  /** Warning code for every other unit that did not converge. */
  static final String UNIT_NOT_SOLVED = "UNIT_NOT_SOLVED";

  /** JSON records for the units that did not converge. */
  private final JsonArray units = new JsonArray();
  /** Stable warning strings for the unsolved units. */
  private final List<String> warnings = new ArrayList<String>();
  /** Display names of all unsolved units. */
  private final List<String> names = new ArrayList<String>();
  /** Display names of columns that published estimated products. */
  private final List<String> estimatedColumns = new ArrayList<String>();

  /** Creates an empty list. Use {@link #of(ProcessSystem)} or {@link #of(ProcessModel)}. */
  private UnsolvedUnits() {
  }

  /**
   * Collects the unsolved units of one flowsheet.
   *
   * @param process flowsheet after its last run, or {@code null} for an empty list
   * @return unsolved units in execution order
   */
  static UnsolvedUnits of(ProcessSystem process) {
    UnsolvedUnits result = new UnsolvedUnits();
    if (process != null) {
      result.collect(process, null);
    }
    return result;
  }

  /**
   * Collects the unsolved units of every area.
   *
   * @param model multi-area model after its last run
   * @return unsolved units, labelled with their area
   */
  static UnsolvedUnits of(ProcessModel model) {
    UnsolvedUnits result = new UnsolvedUnits();
    for (String area : model.getProcessSystemNames()) {
      result.collect(model.get(area), area);
    }
    return result;
  }

  /**
   * Adds the unsolved units of one flowsheet.
   *
   * @param process flowsheet to inspect
   * @param area area name, or {@code null} for a single-area process
   */
  private void collect(ProcessSystem process, String area) {
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!unit.isLockedInactive() && unit.isActive() && !isSolved(unit)) {
        add(unit, area);
      }
    }
  }

  /**
   * Asks a unit whether it converged. A unit that never ran, because an earlier unit stopped the run, can lack the
   * streams its check reads. It is then unsolved, and must not turn a partial result into an exception.
   *
   * @param unit unit to ask
   * @return true only when the unit confirms its solution
   */
  private static boolean isSolved(ProcessEquipmentInterface unit) {
    try {
      return unit.solved();
    } catch (RuntimeException ex) {
      return false;
    }
  }

  /**
   * Records one unsolved unit and its warning.
   *
   * @param unit unsolved unit
   * @param area area name, or {@code null}
   */
  private void add(ProcessEquipmentInterface unit, String area) {
    String label = area == null ? unit.getName() : area + ": " + unit.getName();
    String reason = reason(unit);
    boolean estimated = hasEstimatedProducts(unit);

    JsonObject row = new JsonObject();
    row.addProperty("name", unit.getName());
    if (area != null) {
      row.addProperty("area", area);
    }
    row.addProperty("type", unit.getClass().getSimpleName());
    if (unit instanceof DistillationColumn) {
      row.addProperty("solveStatus", ((DistillationColumn) unit).getLastSolveStatus().name());
    }
    row.addProperty("productsEstimated", estimated);
    row.addProperty("reason", reason);
    units.add(row);

    names.add(label);
    if (estimated) {
      estimatedColumns.add(label);
      warnings.add(PRODUCTS_ESTIMATED + ": " + label
          + ": products are an estimate, the column did not converge. Do not use its product flows, compositions, "
          + "temperatures or duties. " + reason);
    } else {
      warnings.add(UNIT_NOT_SOLVED + ": " + label + " did not converge. " + reason);
    }
  }

  /**
   * Tells whether the public products replace a rejected column solution.
   *
   * @param unit unit to check
   * @return true for a column with fallback products
   */
  private static boolean hasEstimatedProducts(ProcessEquipmentInterface unit) {
    return unit instanceof DistillationColumn
        && ((DistillationColumn) unit).getLastSolveStatus() == DistillationColumn.SolveStatus.FALLBACK_PRODUCTS;
  }

  /**
   * Describes why a unit is unsolved, using the residuals that the unit keeps from its last iteration.
   *
   * @param unit unsolved unit
   * @return one sentence
   */
  private static String reason(ProcessEquipmentInterface unit) {
    if (unit instanceof DistillationColumn) {
      String reason = ((DistillationColumn) unit).getLastSolveStatusReason();
      return reason.isEmpty() ? "The column gives no reason." : reason + ".";
    }
    if (unit instanceof Recycle) {
      Recycle recycle = (Recycle) unit;
      return String.format(Locale.ROOT,
          "The loop is still open after %d iterations (residuals: flow %.3g, temperature %.3g, composition %.3g).",
          recycle.getIterations(), recycle.getErrorFlow(), recycle.getErrorTemperature(),
          recycle.getErrorComposition());
    }
    if (unit instanceof Adjuster) {
      return String.format(Locale.ROOT, "The target is missed by %.3g.", ((Adjuster) unit).getError());
    }
    return "The unit reports that its last calculation is not solved.";
  }

  /**
   * Tells whether every active unit converged.
   *
   * @return true when no unsolved unit was found
   */
  boolean isEmpty() {
    return names.isEmpty();
  }

  /**
   * Tells whether at least one column published estimated products.
   *
   * @return true when results must not be used
   */
  boolean hasEstimatedProducts() {
    return !estimatedColumns.isEmpty();
  }

  /**
   * Gets one warning for each unsolved unit.
   *
   * @return warnings that start with a stable code
   */
  List<String> getWarnings() {
    return warnings;
  }

  /**
   * Gets a one-line summary for the quality gate.
   *
   * @return summary that names the units
   */
  String getSummary() {
    return hasEstimatedProducts()
        ? "Column products are an estimate, the column did not converge: " + String.join(", ", estimatedColumns)
        : "Process simulation completed, but these units did not converge: " + String.join(", ", names);
  }

  /**
   * Gets the unsolved units as response data.
   *
   * @return one object for each unit with name, type, reason and column status
   */
  JsonArray toJson() {
    return units;
  }
}
