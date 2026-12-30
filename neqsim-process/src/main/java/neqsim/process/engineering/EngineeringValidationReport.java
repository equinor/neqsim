package neqsim.process.engineering;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Validation findings for an engineering project.
 *
 * @author NeqSim team
 * @version 1.0
 */
public final class EngineeringValidationReport implements Serializable {
  /** Serialization version. */
  private static final long serialVersionUID = 1000L;

  /** Finding severity. */
  public enum Severity {
    /** A validation error. */
    ERROR,
    /** A warning. */
    WARNING,
    /** An item requiring review. */
    REVIEW,
    /** Informational finding. */
    INFORMATION
  }

  /**
   * One validation finding.
   *
   * @author NeqSim team
   * @version 1.0
   */
  public static final class Finding implements Serializable {
    /** Serialization version. */
    private static final long serialVersionUID = 1000L;
    /** Finding severity. */
    private final Severity severity;
    /** Stable validation code. */
    private final String code;
    /** Affected equipment tag. */
    private final String equipmentTag;
    /** Human-readable description. */
    private final String message;

    /**
     * Creates a finding.
     *
     * @param severity finding severity
     * @param code validation code
     * @param equipmentTag affected equipment tag
     * @param message finding description
     */
    Finding(Severity severity, String code, String equipmentTag, String message) {
      this.severity = severity;
      this.code = code;
      this.equipmentTag = equipmentTag;
      this.message = message;
    }

    /**
     * Returns the finding severity.
     *
     * @return finding severity
     */
    public Severity getSeverity() {
      return severity;
    }

    /**
     * Returns the validation code.
     *
     * @return stable validation code
     */
    public String getCode() {
      return code;
    }

    /**
     * Returns the affected equipment tag.
     *
     * @return equipment tag
     */
    public String getEquipmentTag() {
      return equipmentTag;
    }

    /**
     * Returns the finding description.
     *
     * @return human-readable finding
     */
    public String getMessage() {
      return message;
    }
  }

  /** Findings in insertion order. */
  private final List<Finding> findings = new ArrayList<Finding>();

  /** Creates an empty validation report. */
  public EngineeringValidationReport() {
  }

  /**
   * Adds a validation finding.
   *
   * @param severity finding severity
   * @param code validation code
   * @param equipmentTag affected equipment tag
   * @param message finding description
   */
  public void add(Severity severity, String code, String equipmentTag, String message) {
    findings.add(new Finding(severity, code, equipmentTag, message));
  }

  /**
   * Returns a read-only view of the findings.
   *
   * @return finding list
   */
  public List<Finding> getFindings() {
    return Collections.unmodifiableList(findings);
  }

  /**
   * Checks for error findings.
   *
   * @return true when one or more error findings exist
   */
  public boolean hasErrors() {
    for (Finding finding : findings) {
      if (finding.getSeverity() == Severity.ERROR) {
        return true;
      }
    }
    return false;
  }

  /**
   * Counts findings at the requested severity.
   *
   * @param severity severity to count
   * @return number of matching findings
   */
  public int count(Severity severity) {
    int result = 0;
    for (Finding finding : findings) {
      if (finding.getSeverity() == severity) {
        result++;
      }
    }
    return result;
  }
}
