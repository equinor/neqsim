package neqsim.process.mechanicaldesign.compressor;

import java.util.Locale;

/**
 * Compressor type used by the mechanical design.
 *
 * @author ESOL
 * @version 1.0
 */
public enum CompressorType {
  /** The mechanical design selects a type from flow, pressures, temperatures and shaft power. */
  AUTO,
  /** Centrifugal compressor on one shaft. */
  CENTRIFUGAL,
  /** Oil-injected twin-screw compressor. */
  SCREW,
  /** Reciprocating compressor with double-acting cylinders. */
  RECIPROCATING;

  /**
   * Read a type from its name, without regard to case.
   *
   * @param name auto, centrifugal, screw or reciprocating
   * @return the type
   * @throws IllegalArgumentException if the name is null or not one of the four types
   */
  public static CompressorType fromName(String name) {
    for (CompressorType type : values()) {
      if (name != null && type.name().equalsIgnoreCase(name.trim())) {
        return type;
      }
    }
    throw new IllegalArgumentException(
        "Unknown compressor type '" + name + "'. Use auto, centrifugal, screw or reciprocating.");
  }

  /**
   * Get the name used in JSON and in cost estimation.
   *
   * @return lower-case name
   */
  public String getLabel() {
    return name().toLowerCase(Locale.ROOT);
  }
}
