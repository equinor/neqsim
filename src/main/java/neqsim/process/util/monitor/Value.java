package neqsim.process.util.monitor;

import java.util.HashMap;
import java.util.Map;

/**
 * Unit class nested within Units.
 *
 * @author Even Solbraa
 * @deprecated Use {@link neqsim.thermo.util.readwrite.Value} instead.
 */
@Deprecated
public class Value {
  public String value;
  public String unit;

  /**
   * Constructor for Value.
   *
   * @param value a {@link java.lang.String} object
   * @param unit a {@link java.lang.String} object
   */
  public Value(String value, String unit) {
    this.value = value;
    this.unit = unit;
  }

  /**
   * Copy a thermodynamic response map into the legacy process-monitor value type.
   *
   * @param source thermodynamic response map
   * @return independent map with legacy value instances
   */
  static HashMap<String, HashMap<String, Value>> copyFromThermo(
      HashMap<String, HashMap<String, neqsim.thermo.util.readwrite.Value>> source) {
    HashMap<String, HashMap<String, Value>> result = new HashMap<>();
    for (Map.Entry<String, HashMap<String, neqsim.thermo.util.readwrite.Value>> group : source.entrySet()) {
      HashMap<String, Value> values = new HashMap<>();
      for (Map.Entry<String, neqsim.thermo.util.readwrite.Value> entry : group.getValue().entrySet()) {
        neqsim.thermo.util.readwrite.Value value = entry.getValue();
        values.put(entry.getKey(), new Value(value.value, value.unit));
      }
      result.put(group.getKey(), values);
    }
    return result;
  }
}
