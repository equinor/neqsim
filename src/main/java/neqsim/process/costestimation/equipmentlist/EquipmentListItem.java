package neqsim.process.costestimation.equipmentlist;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.equipment.compressor.DriverType;

/**
 * One line of an equipment list: identification, process data, design data, size, rotating-equipment data, weights and
 * the cost basis of one item of major equipment.
 *
 * <p>
 * Pressures are in barg, temperatures in deg C, flows in kg/h or m3/h, powers and duties in kW, lengths in mm, weights
 * in tonnes and costs in the currency of the list. A value of {@link Double#NaN} means "not available"; the reason is
 * given in {@link #getHolds()}.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public class EquipmentListItem implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Equipment category, in the order of the list. */
  public enum Category {
    /** Columns and towers. */
    COLUMN("Columns", "T"),
    /** Pressure vessels: separators, scrubbers, drums. */
    VESSEL("Pressure vessels", "V"),
    /** Atmospheric and low-pressure storage tanks. */
    TANK("Tanks", "TK"),
    /** Shell-and-tube, plate and other heat exchangers. */
    HEAT_EXCHANGER("Heat exchangers", "E"),
    /** Air-cooled heat exchangers. */
    AIR_COOLER("Air coolers", "EA"),
    /** Fired heaters and furnaces. */
    FIRED_HEATER("Fired heaters", "H"),
    /** Compressors. */
    COMPRESSOR("Compressors", "K"),
    /** Expanders and turbines. */
    EXPANDER("Expanders and turbines", "KT"),
    /** Pumps. */
    PUMP("Pumps", "P"),
    /** Packages and other equipment (hydrocyclones, filters, flares, membranes, reactors). */
    PACKAGE("Packages and other equipment", "X"),
    /** Valves (listed as bulk items, not in the equipment total). */
    VALVE("Valves (bulk items)", "XV"),
    /** Piping items and calculation blocks (not listed). */
    EXCLUDED("Not listed", "");

    /** Heading of the category in the list. */
    private final String heading;

    /** Default letter code in the tag. */
    private final String code;

    /**
     * Creates a category.
     *
     * @param heading heading in the list
     * @param code default tag letter code
     */
    Category(String heading, String code) {
      this.heading = heading;
      this.code = code;
    }

    /**
     * Returns the heading of the category.
     *
     * @return heading
     */
    public String getHeading() {
      return heading;
    }

    /**
     * Returns the default tag letter code.
     *
     * @return letter code
     */
    public String getCode() {
      return code;
    }
  }

  String tag = "";
  String tagSource = "";
  String typeCode = "";
  String name = "";
  String service = "";
  String area = "";
  String areaNumber = "";
  Category category = Category.EXCLUDED;
  String equipmentType = "";
  String neqsimClass = "";
  String designCode = "";
  int operating = 1;
  int installed = 1;
  String sparing = "1 x 100%";
  String orientation = "";
  double moduleLengthM = Double.NaN;
  double moduleWidthM = Double.NaN;
  double moduleHeightM = Double.NaN;
  boolean reviewGeometry;
  String fluid = "";
  double massFlowKgPerHour = Double.NaN;
  double operatingPressureBarg = Double.NaN;
  double minOperatingPressureBara = Double.NaN;
  double operatingTemperatureMaxC = Double.NaN;
  double operatingTemperatureMinC = Double.NaN;
  double designPressureBarg = Double.NaN;
  String designPressureMin = "";
  double designTemperatureMaxC = Double.NaN;
  double designTemperatureMinC = Double.NaN;
  String material = "";
  double corrosionAllowanceMm = Double.NaN;
  String insulation = "";
  double innerDiameterMm = Double.NaN;
  double lengthMm = Double.NaN;
  double wallThicknessMm = Double.NaN;
  double volumeM3 = Double.NaN;
  String size = "";
  double dutyKw = Double.NaN;
  double areaM2 = Double.NaN;
  double powerKw = Double.NaN;
  double driverRatingKw = Double.NaN;
  String driver = "";
  DriverType compressorDriverType;
  String capacity = "";
  String keyData = "";
  final Map<String, Object> packedColumnDesign = new LinkedHashMap<String, Object>();
  double dryWeightTonnes = Double.NaN;
  double operatingWeightTonnes = Double.NaN;
  double testWeightTonnes = Double.NaN;
  double purchasedCostEach = Double.NaN;
  double bareModuleCostEach = Double.NaN;
  double installationManHoursEach = Double.NaN;
  double materialFactor = Double.NaN;
  String costBasis = "";
  double shellWeightKg = Double.NaN;
  int trays;
  double pumpFlowM3h = Double.NaN;
  double pumpHeadM = Double.NaN;
  double neqsimCostAtPressure = Double.NaN;
  double benchmarkMedian = Double.NaN;
  double neqsimBareModuleCost = Double.NaN;
  double benchmarkTowler = Double.NaN;
  double benchmarkSeider = Double.NaN;
  boolean towlerInRange;
  boolean seiderInRange;
  double benchmarkDeviation = Double.NaN;
  String benchmarkReferences = "";
  String benchmarkMethods = "";
  String dataStatus = "";
  final List<String> holds = new ArrayList<String>();
  final List<String> remarks = new ArrayList<String>();

  /**
   * Returns the equipment tag.
   *
   * @return tag, for example 20-V-001
   */
  public String getTag() {
    return tag;
  }

  /**
   * Returns where the tag came from.
   *
   * @return "user" (set with {@link EquipmentList#setTag}), "unit name" (a plant tag found in the NeqSim unit name) or
   * "generated"
   */
  public String getTagSource() {
    return tagSource;
  }

  /**
   * Returns the NORSOK Z-DP-002 style equipment type code, for example VA (separator), VG (scrubber), HA (shell and
   * tube), HB (plate), HC (air cooled), KA (centrifugal compressor) or PA (centrifugal pump). When the tag is a plant
   * tag the code is taken from the tag.
   *
   * @return type code, empty for valves
   */
  public String getTypeCode() {
    return typeCode;
  }

  /**
   * Returns the name of the unit operation in the NeqSim model.
   *
   * @return unit name
   */
  public String getName() {
    return name;
  }

  /**
   * Returns the service description.
   *
   * @return service
   */
  public String getService() {
    return service;
  }

  /**
   * Returns the process area (process system) of the item.
   *
   * @return area name
   */
  public String getArea() {
    return area;
  }

  /**
   * Returns the area number used in the tag.
   *
   * @return area number
   */
  public String getAreaNumber() {
    return areaNumber;
  }

  /**
   * Returns the equipment category.
   *
   * @return category
   */
  public Category getCategory() {
    return category;
  }

  /**
   * Returns the equipment type description (for the cost estimator).
   *
   * @return equipment type
   */
  public String getEquipmentType() {
    return equipmentType;
  }

  /**
   * Returns the NeqSim class of the unit operation.
   *
   * @return simple class name
   */
  public String getNeqsimClass() {
    return neqsimClass;
  }

  /**
   * Returns the design code.
   *
   * @return design code, for example ASME VIII Div. 1
   */
  public String getDesignCode() {
    return designCode;
  }

  /**
   * Returns the number of operating units.
   *
   * @return operating units
   */
  public int getOperating() {
    return operating;
  }

  /**
   * Returns the number of installed units (operating plus installed spares).
   *
   * @return installed units
   */
  public int getInstalled() {
    return installed;
  }

  /**
   * Returns the sparing, for example 2 x 100%.
   *
   * @return sparing text
   */
  public String getSparing() {
    return sparing;
  }

  /**
   * Returns the orientation of a vessel (horizontal or vertical).
   *
   * @return orientation or empty
   */
  public String getOrientation() {
    return orientation;
  }

  /**
   * Returns the fluid and phases handled.
   *
   * @return fluid description
   */
  public String getFluid() {
    return fluid;
  }

  /**
   * Returns the total inlet mass flow.
   *
   * @return mass flow in kg/h
   */
  public double getMassFlowKgPerHour() {
    return massFlowKgPerHour;
  }

  /**
   * Returns the maximum operating pressure.
   *
   * @return pressure in barg
   */
  public double getOperatingPressureBarg() {
    return operatingPressureBarg;
  }

  /**
   * Returns the maximum operating temperature.
   *
   * @return temperature in deg C
   */
  public double getOperatingTemperatureMaxC() {
    return operatingTemperatureMaxC;
  }

  /**
   * Returns the minimum operating temperature.
   *
   * @return temperature in deg C
   */
  public double getOperatingTemperatureMinC() {
    return operatingTemperatureMinC;
  }

  /**
   * Returns the design pressure.
   *
   * @return design pressure in barg
   */
  public double getDesignPressureBarg() {
    return designPressureBarg;
  }

  /**
   * Returns the minimum design pressure ("FV" for full vacuum, else empty).
   *
   * @return minimum design pressure text
   */
  public String getDesignPressureMin() {
    return designPressureMin;
  }

  /**
   * Returns the maximum design temperature.
   *
   * @return temperature in deg C
   */
  public double getDesignTemperatureMaxC() {
    return designTemperatureMaxC;
  }

  /**
   * Returns the minimum design metal temperature.
   *
   * @return temperature in deg C
   */
  public double getDesignTemperatureMinC() {
    return designTemperatureMinC;
  }

  /**
   * Returns the material of construction.
   *
   * @return material
   */
  public String getMaterial() {
    return material;
  }

  /**
   * Returns the corrosion allowance.
   *
   * @return corrosion allowance in mm
   */
  public double getCorrosionAllowanceMm() {
    return corrosionAllowanceMm;
  }

  /**
   * Returns the insulation requirement.
   *
   * @return insulation code or empty
   */
  public String getInsulation() {
    return insulation;
  }

  /**
   * Returns the inner diameter.
   *
   * @return inner diameter in mm
   */
  public double getInnerDiameterMm() {
    return innerDiameterMm;
  }

  /**
   * Returns the tangent-to-tangent length or height.
   *
   * @return length in mm
   */
  public double getLengthMm() {
    return lengthMm;
  }

  /**
   * Returns the shell wall thickness from the mechanical design.
   *
   * @return wall thickness in mm
   */
  public double getWallThicknessMm() {
    return wallThicknessMm;
  }

  /**
   * Returns the total internal volume.
   *
   * @return volume in m3
   */
  public double getVolumeM3() {
    return volumeM3;
  }

  /**
   * Returns the size text, for example ID 2400 x 7400 T/T.
   *
   * @return size
   */
  public String getSize() {
    return size;
  }

  /**
   * Returns the heat duty.
   *
   * @return duty in kW (absolute value)
   */
  public double getDutyKw() {
    return dutyKw;
  }

  /**
   * Returns the heat transfer area.
   *
   * @return area in m2
   */
  public double getAreaM2() {
    return areaM2;
  }

  /**
   * Returns the absorbed shaft power.
   *
   * @return power in kW
   */
  public double getPowerKw() {
    return powerKw;
  }

  /**
   * Returns the rated driver power.
   *
   * @return driver rating in kW
   */
  public double getDriverRatingKw() {
    return driverRatingKw;
  }

  /**
   * Returns the driver type.
   *
   * @return driver, for example Electric motor
   */
  public String getDriver() {
    return driver;
  }

  /**
   * Returns the capacity text (the sizing parameter of the cost correlation with its unit).
   *
   * @return capacity
   */
  public String getCapacity() {
    return capacity;
  }

  /**
   * Returns equipment-specific key data.
   *
   * @return key data text
   */
  public String getKeyData() {
    return keyData;
  }

  /**
   * Returns the dry weight of one unit.
   *
   * @return weight in tonnes
   */
  public double getDryWeightTonnes() {
    return dryWeightTonnes;
  }

  /**
   * Returns the operating weight of one unit.
   *
   * @return weight in tonnes
   */
  public double getOperatingWeightTonnes() {
    return operatingWeightTonnes;
  }

  /**
   * Returns the hydrotest (water-filled) weight of one unit.
   *
   * @return weight in tonnes
   */
  public double getTestWeightTonnes() {
    return testWeightTonnes;
  }

  /**
   * Returns the purchased equipment cost (FOB) of one unit.
   *
   * @return cost in the list currency
   */
  public double getPurchasedCostEach() {
    return purchasedCostEach;
  }

  /**
   * Returns the purchased equipment cost of all installed units.
   *
   * @return cost in the list currency
   */
  public double getPurchasedCostTotal() {
    return purchasedCostEach * installed;
  }

  /**
   * Returns the bare-module (installed) cost of one unit.
   *
   * @return cost in the list currency
   */
  public double getBareModuleCostEach() {
    return bareModuleCostEach;
  }

  /**
   * Returns the bare-module (installed) cost of all installed units.
   *
   * @return cost in the list currency
   */
  public double getBareModuleCostTotal() {
    return bareModuleCostEach * installed;
  }

  /**
   * Returns the installation man-hours of one unit.
   *
   * @return man-hours
   */
  public double getInstallationManHoursEach() {
    return installationManHoursEach;
  }

  /**
   * Returns the material factor used in the bare-module cost.
   *
   * @return material factor
   */
  public double getMaterialFactor() {
    return materialFactor;
  }

  /**
   * Returns the cost basis (correlation and capacity used).
   *
   * @return cost basis text
   */
  public String getCostBasis() {
    return costBasis;
  }

  /**
   * Returns the NeqSim purchased cost on the benchmark basis: carbon steel at design pressure, FOB, with driver.
   *
   * @return cost in the list currency
   */
  public double getNeqsimCostAtPressure() {
    return neqsimCostAtPressure;
  }

  /**
   * Returns the median of the NeqSim cost and the in-range published references on the benchmark basis.
   *
   * @return cost in the list currency
   */
  public double getBenchmarkMedian() {
    return benchmarkMedian;
  }

  /**
   * Returns the deviation of the NeqSim cost from the benchmark median.
   *
   * @return fraction, for example 0.25 for 25% above the median
   */
  public double getBenchmarkDeviation() {
    return benchmarkDeviation;
  }

  /**
   * Returns the NeqSim bare-module (installed) cost of one unit, kept for comparison when the median of methods is
   * used.
   *
   * @return cost in the list currency
   */
  public double getNeqsimBareModuleCost() {
    return neqsimBareModuleCost;
  }

  /**
   * Returns the reference costs used in the benchmark as text.
   *
   * @return references
   */
  public String getBenchmarkReferences() {
    return benchmarkReferences;
  }

  /**
   * Returns the shell and heads weight used by the weight-based references.
   *
   * @return weight in kg
   */
  public double getShellWeightKg() {
    return shellWeightKg;
  }

  /**
   * Returns the data status: "Sized" when all data come from the simulation and mechanical design, "Sized - holds" when
   * some values are estimated or missing.
   *
   * @return data status
   */
  public String getDataStatus() {
    return dataStatus;
  }

  /**
   * Returns the holds: values that are missing or must be confirmed.
   *
   * @return holds
   */
  public List<String> getHolds() {
    return new ArrayList<String>(holds);
  }

  /**
   * Returns the remarks.
   *
   * @return remarks
   */
  public List<String> getRemarks() {
    return new ArrayList<String>(remarks);
  }

  /**
   * Returns the item as an ordered map for JSON export.
   *
   * @return field name to value
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("tag", tag);
    map.put("tagSource", tagSource);
    map.put("typeCode", typeCode);
    map.put("service", service);
    map.put("neqsimName", name);
    map.put("neqsimClass", neqsimClass);
    map.put("area", area);
    map.put("category", category.name());
    map.put("equipmentType", equipmentType);
    map.put("designCode", designCode);
    map.put("operating", operating);
    map.put("installed", installed);
    map.put("sparing", sparing);
    map.put("orientation", orientation);
    put(map, "moduleLength_m", moduleLengthM);
    put(map, "moduleWidth_m", moduleWidthM);
    put(map, "moduleHeight_m", moduleHeightM);
    if (innerDiameterMm > 0 && wallThicknessMm > 0)
      put(map, "outsideDiameter_mm", innerDiameterMm + 2 * wallThicknessMm);
    map.put("fluid", fluid);
    put(map, "massFlow_kg_per_h", massFlowKgPerHour);
    put(map, "operatingPressure_barg", operatingPressureBarg);
    put(map, "operatingTemperatureMax_C", operatingTemperatureMaxC);
    put(map, "operatingTemperatureMin_C", operatingTemperatureMinC);
    put(map, "designPressure_barg", designPressureBarg);
    map.put("designPressureMin", designPressureMin);
    put(map, "designTemperatureMax_C", designTemperatureMaxC);
    put(map, "designTemperatureMin_C", designTemperatureMinC);
    map.put("material", material);
    put(map, "corrosionAllowance_mm", corrosionAllowanceMm);
    map.put("insulation", insulation);
    put(map, "innerDiameter_mm", innerDiameterMm);
    put(map, "length_mm", lengthMm);
    put(map, "wallThickness_mm", wallThicknessMm);
    put(map, "volume_m3", volumeM3);
    map.put("size", size);
    put(map, "duty_kW", dutyKw);
    put(map, "area_m2", areaM2);
    put(map, "shaftPower_kW", powerKw);
    put(map, "driverRating_kW", driverRatingKw);
    map.put("driver", driver);
    map.put("capacity", capacity);
    map.put("keyData", keyData);
    if (packedColumnDesign != null && !packedColumnDesign.isEmpty()) {
      map.put("packedColumnDesign", new LinkedHashMap<String, Object>(packedColumnDesign));
    }
    put(map, "dryWeight_t", dryWeightTonnes);
    put(map, "operatingWeight_t", operatingWeightTonnes);
    put(map, "testWeight_t", testWeightTonnes);
    put(map, "purchasedCostEach", purchasedCostEach);
    put(map, "purchasedCostTotal", getPurchasedCostTotal());
    put(map, "bareModuleCostEach", bareModuleCostEach);
    put(map, "bareModuleCostTotal", getBareModuleCostTotal());
    put(map, "installationManHoursEach", installationManHoursEach);
    put(map, "materialFactor", materialFactor);
    map.put("costBasis", costBasis);
    put(map, "benchmark_neqsimCostAtPressure", neqsimCostAtPressure);
    put(map, "benchmark_median", benchmarkMedian);
    put(map, "benchmark_neqsimDeviation", benchmarkDeviation);
    map.put("benchmark_references", benchmarkReferences);
    map.put("dataStatus", dataStatus);
    map.put("holds", new ArrayList<String>(holds));
    map.put("remarks", new ArrayList<String>(remarks));
    return map;
  }

  /**
   * Puts a number into a map, or null when it is not available.
   *
   * @param map map
   * @param key key
   * @param value value
   */
  private static void put(Map<String, Object> map, String key, double value) {
    map.put(key, Double.isNaN(value) || Double.isInfinite(value) ? null : value);
  }
}
