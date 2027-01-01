package neqsim.process.safety.api14c;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Single row in an API RP 14C / ISO 10418 SAFE chart: equipment, category, required devices, present devices and
 * missing devices.
 *
 * @author ESOL
 * @version 1.0
 */
public class Api14cSafeChartItem implements Serializable {

  /** Serialization version identifier. */
  private static final long serialVersionUID = 1L;

  /** Name or tag of the process equipment represented by this row. */
  private final String equipmentName;

  /** SAFE-chart category assigned to the equipment. */
  private final Api14cEquipmentCategory category;

  /** Device functions required for the equipment category. */
  private final Set<Api14cDeviceType> required;

  /** Device functions declared as present on the equipment. */
  private final Set<Api14cDeviceType> present;

  /** Required device functions not declared as present. */
  private final Set<Api14cDeviceType> missing;

  /** Provenance basis for the device list displayed in this row. */
  private String deviceBasis = "DECLARED";

  /**
   * Creates a SAFE-chart row.
   *
   * @param equipmentName process equipment name (e.g. tag number)
   * @param category equipment category
   * @param required required devices per the SAFE table
   * @param present devices declared as installed
   */
  public Api14cSafeChartItem(String equipmentName, Api14cEquipmentCategory category, Set<Api14cDeviceType> required,
      Set<Api14cDeviceType> present) {
    if (equipmentName == null || category == null || required == null || present == null) {
      throw new IllegalArgumentException("arguments must not be null");
    }
    this.equipmentName = equipmentName;
    this.category = category;
    this.required = Collections.unmodifiableSet(new LinkedHashSet<Api14cDeviceType>(required));
    this.present = Collections.unmodifiableSet(new LinkedHashSet<Api14cDeviceType>(present));
    Set<Api14cDeviceType> miss = new LinkedHashSet<Api14cDeviceType>(required);
    miss.removeAll(present);
    this.missing = Collections.unmodifiableSet(miss);
  }

  /**
   * Creates a template row that assumes every screening device is present.
   * 
   * @param equipmentName equipment tag
   * @param category screening category
   * @param required screening device set
   * @return a template row marked with the source of its device list
   */
  static Api14cSafeChartItem assumedTemplate(String equipmentName, Api14cEquipmentCategory category,
      Set<Api14cDeviceType> required) {
    Api14cSafeChartItem row = new Api14cSafeChartItem(equipmentName, category, required, required);
    row.deviceBasis = "ASSUMED_TEMPLATE";
    return row;
  }

  /**
   * Returns the provenance basis of the displayed device list.
   *
   * @return provenance of the displayed device list, or UNKNOWN for a historical row
   */
  public String getDeviceBasis() {
    return deviceBasis == null ? "UNKNOWN" : deviceBasis;
  }

  /**
   * Returns the equipment name.
   *
   * @return equipment name
   */
  public String getEquipmentName() {
    return equipmentName;
  }

  /**
   * Returns the equipment category.
   *
   * @return equipment category
   */
  public Api14cEquipmentCategory getCategory() {
    return category;
  }

  /**
   * Returns the required device functions.
   *
   * @return required device set
   */
  public Set<Api14cDeviceType> getRequired() {
    return required;
  }

  /**
   * Returns the device functions declared as present.
   *
   * @return device set declared as present
   */
  public Set<Api14cDeviceType> getPresent() {
    return present;
  }

  /**
   * Returns the required device functions that are not declared as present.
   *
   * @return required device functions that form the SAFE-chart gaps
   */
  public Set<Api14cDeviceType> getMissing() {
    return missing;
  }

  /**
   * Indicates whether all required devices are present.
   *
   * @return true when no required device is missing
   */
  public boolean isComplete() {
    return missing.isEmpty();
  }

  /**
   * Renders this item as a table row for a report.
   *
   * @return rendered table row for printing in a report
   */
  public List<String> toRow() {
    List<String> row = new ArrayList<String>();
    row.add(equipmentName);
    row.add(category.name());
    row.add(joined(required));
    row.add(joined(present));
    row.add(joined(missing));
    return row;
  }

  /**
   * Joins device names in their set iteration order.
   *
   * @param s device functions to render
   * @return comma-separated device names
   */
  private static String joined(Set<Api14cDeviceType> s) {
    StringBuilder sb = new StringBuilder();
    boolean first = true;
    for (Api14cDeviceType d : s) {
      if (!first) {
        sb.append(", ");
      }
      sb.append(d.name());
      first = false;
    }
    return sb.toString();
  }
}
