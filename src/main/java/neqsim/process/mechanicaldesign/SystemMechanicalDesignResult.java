package neqsim.process.mechanicaldesign;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable structured result from a whole-process mechanical design calculation.
 *
 * <p>
 * Aggregate getters on {@link SystemMechanicalDesign} contain only successfully calculated equipment. Call
 * {@link #isComplete()} before treating those aggregates as whole-system values.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class SystemMechanicalDesignResult implements Serializable {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /** Persistent calculation-attempt revision. */
  private final long revision;
  /** Requested failure handling mode. */
  private final SystemDesignExecutionMode executionMode;
  /** Equipment outcomes in process order. */
  private final List<EquipmentDesignOutcome> equipmentOutcomes;
  /** Number of successfully calculated items. */
  private final int calculatedCount;
  /** Number of failed items. */
  private final int failedCount;
  /** Number of skipped items. */
  private final int skippedCount;

  /** Equipment requiring an external or as-yet unavailable mechanical sizing method. */
  private final int unsupportedCount;
  /** Confirmed computational items without standalone mechanical equipment. */
  private final int notApplicableCount;
  /** Calculated duties or components without complete package dimensions and weights. */
  private final int partialCount;

  /**
   * Create an immutable system result.
   *
   * @param revision persistent calculation-attempt revision
   * @param executionMode requested failure handling mode
   * @param equipmentOutcomes outcomes in process order
   */
  public SystemMechanicalDesignResult(long revision, SystemDesignExecutionMode executionMode,
      List<EquipmentDesignOutcome> equipmentOutcomes) {
    this.revision = revision;
    this.executionMode = executionMode;
    this.equipmentOutcomes = Collections.unmodifiableList(new ArrayList<EquipmentDesignOutcome>(equipmentOutcomes));

    int successful = 0;
    int failed = 0;
    int skipped = 0;
    int unsupported = 0;
    int notApplicable = 0;
    int partial = 0;
    for (EquipmentDesignOutcome outcome : equipmentOutcomes) {
      if (outcome.getStatus() == EquipmentDesignOutcome.Status.CALCULATED) {
        successful++;
      } else if (outcome.getStatus() == EquipmentDesignOutcome.Status.FAILED) {
        failed++;
      } else if (outcome.getStatus() == EquipmentDesignOutcome.Status.SKIPPED) {
        skipped++;
      } else if (outcome.getStatus() == EquipmentDesignOutcome.Status.UNSUPPORTED) {
        unsupported++;
      } else if (outcome.getStatus() == EquipmentDesignOutcome.Status.NOT_APPLICABLE) {
        notApplicable++;
      } else if (outcome.getStatus() == EquipmentDesignOutcome.Status.PARTIAL) {
        partial++;
      }
    }
    this.calculatedCount = successful;
    this.failedCount = failed;
    this.skippedCount = skipped;
    this.unsupportedCount = unsupported;
    this.notApplicableCount = notApplicable;
    this.partialCount = partial;
  }

  /**
   * Returns the calculation revision.
   *
   * @return persistent calculation-attempt revision
   */
  public long getRevision() {
    return revision;
  }

  /**
   * Returns the requested execution mode.
   *
   * @return requested execution mode
   */
  public SystemDesignExecutionMode getExecutionMode() {
    return executionMode;
  }

  /**
   * Returns the equipment outcomes.
   *
   * @return immutable outcomes in process order
   */
  public List<EquipmentDesignOutcome> getEquipmentOutcomes() {
    return equipmentOutcomes;
  }

  /**
   * Returns the calculated item count.
   *
   * @return number of successfully calculated equipment items
   */
  public int getCalculatedCount() {
    return calculatedCount;
  }

  /**
   * Returns the failed item count.
   *
   * @return number of failed equipment items
   */
  public int getFailedCount() {
    return failedCount;
  }

  /**
   * Returns the skipped item count.
   *
   * @return number of equipment items skipped by fail-fast execution
   */
  public int getSkippedCount() {
    return skippedCount;
  }

  /**
   * Returns the number of equipment items without a native mechanical calculation.
   *
   * @return uncalculated physical or unclassified equipment
   */
  public int getUnsupportedCount() {
    return unsupportedCount;
  }

  /**
   * Returns the number of packages with only a partial design.
   *
   * @return items for which a capacity or component was sized
   */
  public int getPartialCount() {
    return partialCount;
  }

  /**
   * Returns the number of model objects with no physical equipment to size.
   *
   * @return computational objects without a separate mechanical scope
   */
  public int getNotApplicableCount() {
    return notApplicableCount;
  }

  /**
   * Check whether all applicable process equipment was successfully calculated.
   *
   * @return {@code true} when there are no failures, unsupported equipment or skipped items
   */
  public boolean isComplete() {
    return failedCount == 0 && skippedCount == 0 && unsupportedCount == 0 && partialCount == 0;
  }

  /**
   * Checks whether any equipment calculation failed.
   *
   * @return {@code true} when at least one equipment calculation failed
   */
  public boolean hasFailures() {
    return failedCount > 0;
  }
}
