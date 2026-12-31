package neqsim.process.equipment.subsea;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import neqsim.process.equipment.ProcessEquipmentBaseClass;

/**
 * Subsea power cable model for offshore wind farm export and inter-array connections.
 *
 * <p>
 * Models key engineering parameters for subsea power cables:
 * </p>
 * <ul>
 * <li>Cable ampacity and voltage drop calculations</li>
 * <li>Thermal rating with seawater cooling</li>
 * <li>Power losses (resistive, dielectric, sheath)</li>
 * <li>AC vs HVDC cable comparison</li>
 * <li>Reactive power compensation needs (AC cables)</li>
 * </ul>
 *
 * <h2>Cable Types</h2>
 * <ul>
 * <li><b>XLPE AC</b>: Cross-linked polyethylene, up to 245 kV</li>
 * <li><b>XLPE HVDC</b>: Cross-linked polyethylene HVDC, up to 640 kV</li>
 * <li><b>MI HVDC</b>: Mass-impregnated HVDC, up to 600 kV</li>
 * </ul>
 *
 * <h2>Design Standards</h2>
 * <ul>
 * <li>IEC 60287 — Current rating of cables (ampacity)</li>
 * <li>IEC 60228 — Conductors of insulated cables</li>
 * <li>IEC 62067 — Power cables with extruded insulation for rated voltages above 150 kV</li>
 * <li>CIGRE TB 610 — Offshore generation cable connections</li>
 * <li>DNV-RP-J301 — Subsea power cables in shallow water</li>
 * </ul>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * SubseaPowerCable cable = new SubseaPowerCable("Export Cable");
 * cable.setCableType(SubseaPowerCable.CableType.XLPE_AC);
 * cable.setVoltage(66.0); // kV
 * cable.setLength(50.0); // km
 * cable.setPowerRating(500.0); // MW
 * cable.setConductorArea(1000.0); // mm^2
 * cable.setSeawaterTemperature(10.0); // C
 * cable.setBurialDepth(1.0); // m
 * cable.run();
 *
 * double totalLoss = cable.getTotalPowerLoss(); // MW
 * double voltDrop = cable.getVoltageDrop(); // %
 * }</pre>
 *
 * @author esol
 * @version 1.0
 */
public class SubseaPowerCable extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Typical capacitance from one core to its screen for XLPE insulation [F/km]. */
  private static final double CAPACITANCE_PER_KM = 0.2e-6;

  /** Typical inductance of one core for three cores in trefoil [H/km]. */
  private static final double INDUCTANCE_PER_KM = 0.4e-3;

  /** Loss tangent of XLPE insulation, tan(delta): dielectric loss divided by charging power. */
  private static final double INSULATION_LOSS_TANGENT = 0.001;

  /**
   * Cable insulation type.
   */
  public enum CableType {
    /** XLPE AC cable. */
    XLPE_AC("XLPE AC"),
    /** XLPE HVDC cable. */
    XLPE_HVDC("XLPE HVDC"),
    /** Mass-impregnated HVDC cable. */
    MI_HVDC("MI HVDC");

    private final String displayName;

    CableType(String displayName) {
      this.displayName = displayName;
    }

    /**
     * Get display name.
     *
     * @return display name
     */
    public String getDisplayName() {
      return displayName;
    }
  }

  /** Cable type. */
  private CableType cableType = CableType.XLPE_AC;

  /** Rated voltage [kV]: between two cores for AC, from pole to earth for HVDC. */
  private double voltage = 66.0;

  /** Cable length [km]. */
  private double length = 50.0;

  /** Power transmitted [MW]. */
  private double powerRating = 500.0;

  /** Number of cables (for redundancy). */
  private int numberOfCables = 1;

  /** Number of cores per cable (1 for HVDC, 3 for AC). */
  private int numberOfCores = 3;

  /** Conductor cross-section area [mm2]. */
  private double conductorArea = 1000.0;

  /** Conductor material resistivity at 20C [ohm mm2/m]. */
  private double conductorResistivity = 0.01724;

  /** Temperature coefficient of resistance [1/K]. */
  private double tempCoefficient = 0.00393;

  /** Operating temperature of conductor [C]. */
  private double conductorTemperature = 90.0;

  /** Seawater temperature [C]. */
  private double seawaterTemperature = 10.0;

  /** Burial depth [m]. */
  private double burialDepth = 1.0;

  /** Water depth [m]. */
  private double waterDepth = 50.0;

  /** Power factor (for AC cables). */
  private double powerFactor = 0.95;

  /** Frequency [Hz] (50 or 60). */
  private double frequency = 50.0;

  /** Calculated total power loss [MW]. */
  private double totalPowerLoss = 0.0;

  /** Calculated resistive losses [MW]. */
  private double resistiveLoss = 0.0;

  /** Calculated dielectric losses [MW]. */
  private double dielectricLoss = 0.0;

  /** Calculated voltage drop [%]. */
  private double voltageDrop = 0.0;

  /** Calculated cable ampacity [A]. */
  private double ampacity = 0.0;

  /** Load current of each core, without the charging current [A]. */
  private double operatingCurrent = 0.0;

  /** Current that charges the insulation of one core over the whole length [A], zero for HVDC. */
  private double chargingCurrent = 0.0;

  /** Highest current in a core anywhere along the cable, with load and charging current [A]. */
  private double maximumCurrent = 0.0;

  /** Part of the charging current that the supply end delivers [0-1]. The load end delivers the rest. */
  private double chargingCurrentShareFromSupplyEnd = 0.5;

  /** Reactive power generated by cable capacitance [MVAr]. */
  private double reactivepower = 0.0;

  /** Cable cost estimate [MUSD]. */
  private double cableCost = 0.0;

  /** Efficiency (1 - loss fraction). */
  private double efficiency = 0.0;

  /**
   * Default constructor.
   */
  public SubseaPowerCable() {
    this("SubseaPowerCable");
  }

  /**
   * Construct with name.
   *
   * @param name equipment name
   */
  public SubseaPowerCable(String name) {
    super(name);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    // Calculate conductor resistance at operating temperature
    double rDC = conductorResistivity * length * 1000.0 / conductorArea;
    double rAC = rDC * (1.0 + tempCoefficient * (conductorTemperature - 20.0));

    // Skin effect and proximity factor for AC
    if (cableType == CableType.XLPE_AC) {
      double skinFactor = 1.0 + 0.02; // Simplified skin/proximity
      rAC = rAC * skinFactor;
    }

    // Calculate current
    if (cableType == CableType.XLPE_AC) {
      // AC: P = sqrt(3) * V * I * cos(phi)
      operatingCurrent = (powerRating * 1.0e6) / (Math.sqrt(3.0) * voltage * 1000.0 * powerFactor * numberOfCables);
    } else {
      // DC: P = V * I (bipole)
      operatingCurrent = (powerRating * 1.0e6) / (voltage * 1000.0 * numberOfCables * 2.0);
    }

    // Resistive losses per cable [W]
    double resistiveLossPerCable;
    if (cableType == CableType.XLPE_AC) {
      resistiveLossPerCable = numberOfCores * calculateCurrentAlongCable() * rAC;
    } else {
      chargingCurrent = 0.0;
      maximumCurrent = operatingCurrent;
      resistiveLossPerCable = 2.0 * operatingCurrent * operatingCurrent * rAC;
    }
    resistiveLoss = resistiveLossPerCable * numberOfCables / 1.0e6;

    // Charging power and dielectric loss of the insulation (AC only)
    if (cableType == CableType.XLPE_AC) {
      reactivepower = calculateChargingPowerPerCable() * numberOfCables;
      dielectricLoss = reactivepower * INSULATION_LOSS_TANGENT;
    } else {
      dielectricLoss = 0.0;
      reactivepower = 0.0;
    }

    // Total losses
    totalPowerLoss = resistiveLoss + dielectricLoss;

    // Voltage drop
    if (cableType == CableType.XLPE_AC) {
      voltageDrop = calculateThreePhaseVoltageDrop(rAC);
    } else {
      // One pole of the bipole: the rated voltage is between the pole and earth
      voltageDrop = 100.0 * operatingCurrent * rAC / (voltage * 1000.0);
    }

    // Ampacity (IEC 60287 simplified)
    // Maximum continuous current for conductor at max temperature
    double thermalResistance = 1.5; // K*m/W typical for seabed
    double maxTempRise = conductorTemperature - seawaterTemperature;
    if (rAC > 0) {
      double rPerMeter = rAC / (length * 1000.0);
      ampacity = Math.sqrt(maxTempRise / (rPerMeter * thermalResistance * numberOfCores));
    }

    // Efficiency
    efficiency = powerRating > 0 ? (powerRating - totalPowerLoss) / powerRating : 0.0;

    // Cost estimate (simplified)
    double costPerKm;
    if (cableType == CableType.XLPE_AC) {
      costPerKm = 0.8 + conductorArea / 2000.0; // MUSD/km, rough
    } else {
      costPerKm = 1.2 + conductorArea / 1500.0;
    }
    cableCost = costPerKm * length * numberOfCables;

    setCalculationIdentifier(id);
  }

  /**
   * Calculate the reactive power that the insulation capacitance of one three-core cable generates.
   *
   * <p>
   * Each core has the phase voltage V / sqrt(3) to its earthed screen. The sum for three cores is therefore 3 * omega *
   * C * (V / sqrt(3))^2 = omega * C * V^2, where V is the voltage between two cores. The number of cores is already
   * included and must not be multiplied in again.
   * </p>
   *
   * @return charging power of one cable at rated voltage [MVAr]
   */
  private double calculateChargingPowerPerCable() {
    double angularFrequency = 2.0 * Math.PI * frequency;
    double voltageBetweenCores = voltage * 1000.0;
    return angularFrequency * CAPACITANCE_PER_KM * length * voltageBetweenCores * voltageBetweenCores / 1.0e6;
  }

  /**
   * Calculate the charging current, the highest current along an AC cable and the mean square current.
   *
   * <p>
   * The load current has a part in phase with the voltage, I cos(phi), and a lagging part, I sin(phi). The insulation
   * takes a charging current that leads the voltage by 90 degrees and is spread evenly over the length. With the
   * charging current Ic and the share s from the supply end, the current at a right angle to the voltage changes
   * linearly along the cable:
   * </p>
   * <ul>
   * <li>at the supply end: s Ic - I sin(phi)</li>
   * <li>at the load end: -(1 - s) Ic - I sin(phi)</li>
   * </ul>
   * <p>
   * The part in phase is the same everywhere, so the highest current is at one of the ends. The conductor loss follows
   * from the mean of the square of the current, which is exact for a linear profile. The voltage is taken as the rated
   * voltage along the whole cable.
   * </p>
   *
   * @return mean of the square of the core current along the cable [A2]
   */
  private double calculateCurrentAlongCable() {
    chargingCurrent = calculateChargingPowerPerCable() * 1.0e6 / (Math.sqrt(3.0) * voltage * 1000.0);
    double currentInPhase = operatingCurrent * powerFactor;
    double laggingLoadCurrent = operatingCurrent * Math.sqrt(1.0 - powerFactor * powerFactor);
    double atSupplyEnd = chargingCurrentShareFromSupplyEnd * chargingCurrent - laggingLoadCurrent;
    double atLoadEnd = atSupplyEnd - chargingCurrent;
    maximumCurrent = Math.hypot(currentInPhase, Math.max(Math.abs(atSupplyEnd), Math.abs(atLoadEnd)));
    double meanSquareAtRightAngle = (atSupplyEnd * atSupplyEnd + atSupplyEnd * atLoadEnd + atLoadEnd * atLoadEnd) / 3.0;
    return currentInPhase * currentInPhase + meanSquareAtRightAngle;
  }

  /**
   * Calculate the voltage drop of a three-phase cable that delivers the rated power at the rated voltage.
   *
   * <p>
   * The calculation follows one core. The load end has the phase voltage V / sqrt(3), and the load current lags it by
   * the power factor angle phi. The voltage at the supply end is the sum of the load voltage and I * (R + jX), added as
   * complex numbers:
   * </p>
   * <ul>
   * <li>the part in line with the load voltage is I * (R cos(phi) + X sin(phi))</li>
   * <li>the part at a right angle to it is I * (X cos(phi) - R sin(phi))</li>
   * </ul>
   * <p>
   * The usual short formula keeps only the first part, which gives a slightly low drop. The drop in percent is the same
   * from core to earth and between two cores, because both voltages have the factor sqrt(3). The charging current of
   * the cable is not included.
   * </p>
   *
   * @param coreResistance AC resistance of one core over the cable length [ohm]
   * @return difference between supply and load voltage in percent of the load voltage
   */
  private double calculateThreePhaseVoltageDrop(double coreResistance) {
    double coreReactance = 2.0 * Math.PI * frequency * INDUCTANCE_PER_KM * length;
    double sinPhi = Math.sqrt(1.0 - powerFactor * powerFactor);
    double loadPhaseVoltage = voltage * 1000.0 / Math.sqrt(3.0);
    double dropInLine = operatingCurrent * (coreResistance * powerFactor + coreReactance * sinPhi);
    double dropAtRightAngle = operatingCurrent * (coreReactance * powerFactor - coreResistance * sinPhi);
    double supplyPhaseVoltage = Math.hypot(loadPhaseVoltage + dropInLine, dropAtRightAngle);
    return 100.0 * (supplyPhaseVoltage - loadPhaseVoltage) / loadPhaseVoltage;
  }

  /**
   * Get total power loss [MW].
   *
   * @return total power loss [MW]
   */
  public double getTotalPowerLoss() {
    return totalPowerLoss;
  }

  /**
   * Get resistive power loss [MW].
   *
   * @return resistive loss [MW]
   */
  public double getResistiveLoss() {
    return resistiveLoss;
  }

  /**
   * Get dielectric loss [MW].
   *
   * @return dielectric loss [MW]
   */
  public double getDielectricLoss() {
    return dielectricLoss;
  }

  /**
   * Get voltage drop [%] at rated power. For AC the value is in percent of the voltage at the load end and leaves out
   * the charging current of the cable.
   *
   * @return voltage drop [%]
   */
  public double getVoltageDrop() {
    return voltageDrop;
  }

  /**
   * Selects the smallest offered conductor area meeting the model's steady ampacity and voltage-drop criteria. The
   * ampacity is compared with {@link #getMaximumCurrent()}, which includes the charging current of an AC cable.
   * Evaluates a copy so the operating cable, its calculated results and the input catalogue remain unchanged. The
   * existing model uses a simplified seabed thermal resistance. Project rating studies must verify the route thermal
   * model, cable construction, installation conditions and electrical limits.
   *
   * @param offeredAreasMm2 available conductor cross sections per core in mm2, in any order
   * @param currentMargin ratio of design ampacity to the highest current along the cable, at least one
   * @param maxVoltageDropPercent maximum voltage drop as a percentage of rated voltage
   * @return smallest qualifying conductor cross section per core in mm2
   * @throws IllegalArgumentException when catalogue, design criteria or cable conditions are invalid
   * @throws IllegalStateException when no candidate meets both criteria. The message tells if the current or the
   * voltage drop is the reason
   */
  public double selectConductorArea(double[] offeredAreasMm2, double currentMargin, double maxVoltageDropPercent) {
    if (offeredAreasMm2 == null || offeredAreasMm2.length == 0 || !Double.isFinite(currentMargin) || currentMargin < 1.0
        || !Double.isFinite(maxVoltageDropPercent) || maxVoltageDropPercent <= 0.0 || maxVoltageDropPercent > 100.0) {
      throw new IllegalArgumentException("Specify conductor sizes, current margin >= 1 and allowed voltage drop in %");
    }
    if (!Double.isFinite(powerRating) || powerRating <= 0.0 || !Double.isFinite(voltage) || voltage <= 0.0
        || !Double.isFinite(length) || length <= 0.0 || numberOfCables <= 0
        || conductorTemperature <= seawaterTemperature || !Double.isFinite(conductorResistivity)
        || conductorResistivity <= 0.0 || (cableType == CableType.XLPE_AC && (!Double.isFinite(powerFactor)
            || powerFactor <= 0.0 || powerFactor > 1.0 || !Double.isFinite(frequency) || frequency <= 0.0))) {
      throw new IllegalArgumentException("Check cable loading, voltage, length, cables and thermal design basis");
    }
    double[] sizes = offeredAreasMm2.clone();
    for (double area : sizes) {
      if (!Double.isFinite(area) || area <= 0.0) {
        throw new IllegalArgumentException("Each conductor area must be finite and positive in mm2");
      }
    }
    java.util.Arrays.sort(sizes);
    SubseaPowerCable candidate = (SubseaPowerCable) copy();
    UUID designId = UUID.randomUUID();
    double highestAmpacity = 0.0;
    for (double area : sizes) {
      candidate.setConductorArea(area);
      candidate.run(designId);
      if (Double.isFinite(candidate.getAmpacity())) {
        highestAmpacity = Math.max(highestAmpacity, candidate.getAmpacity());
      }
      if (Double.isFinite(candidate.getAmpacity()) && Double.isFinite(candidate.getMaximumCurrent())
          && Double.isFinite(candidate.getVoltageDrop())
          && candidate.getAmpacity() >= currentMargin * candidate.getMaximumCurrent()
          && candidate.getVoltageDrop() <= maxVoltageDropPercent) {
        return area;
      }
    }
    // The current does not depend on the conductor area, so the last candidate represents all of them.
    double requiredAmpacity = currentMargin * candidate.getMaximumCurrent();
    if (highestAmpacity < requiredAmpacity) {
      throw new IllegalStateException(String.format(Locale.ROOT,
          "No offered conductor can carry the current: %.0f A is needed with margin, and the largest carries %.0f A. The "
              + "charging current is %.0f A over %.0f km. Use more cables, a lower voltage or frequency, or direct current",
          requiredAmpacity, highestAmpacity, candidate.getChargingCurrent(), length));
    }
    throw new IllegalStateException(String.format(Locale.ROOT,
        "No offered conductor area meets both current and voltage-drop criteria: the current is within the ampacity, but "
            + "the voltage drop is %.1f %% with the largest and %.1f %% is allowed",
        candidate.getVoltageDrop(), maxVoltageDropPercent));
  }

  /**
   * Get cable ampacity [A].
   *
   * @return ampacity [A]
   */
  public double getAmpacity() {
    return ampacity;
  }

  /**
   * Get the load current of each core [A]. The charging current of an AC cable is not included, see
   * {@link #getMaximumCurrent()}.
   *
   * @return load current [A]
   */
  public double getOperatingCurrent() {
    return operatingCurrent;
  }

  /**
   * Get the current that charges the insulation of one core over the whole length [A], zero for HVDC.
   *
   * @return charging current [A]
   */
  public double getChargingCurrent() {
    return chargingCurrent;
  }

  /**
   * Get the highest current in a core anywhere along the cable [A]. This is the current to compare with
   * {@link #getAmpacity()}. For AC it includes the charging current, for HVDC it equals the operating current.
   *
   * @return highest current along the cable [A]
   */
  public double getMaximumCurrent() {
    return maximumCurrent;
  }

  /**
   * Set how much of the charging current of an AC cable the supply end delivers. The load end delivers the rest, for
   * example with a shunt reactor. The load and its power factor come in addition.
   *
   * @param share part from the supply end, from 0 to 1. The default 0.5 gives the lowest current at power factor 1, and
   * 1 is a cable without compensation at the load end
   * @throws IllegalArgumentException when the share is not from 0 to 1
   */
  public void setChargingCurrentShareFromSupplyEnd(double share) {
    if (!(share >= 0.0 && share <= 1.0)) {
      throw new IllegalArgumentException("The share of the charging current must be from 0 to 1, but was " + share);
    }
    this.chargingCurrentShareFromSupplyEnd = share;
  }

  /**
   * Get how much of the charging current of an AC cable the supply end delivers.
   *
   * @return part from the supply end [0-1]
   */
  public double getChargingCurrentShareFromSupplyEnd() {
    return chargingCurrentShareFromSupplyEnd;
  }

  /**
   * Get the reactive power that the capacitance of all cables generates at rated voltage [MVAr], zero for HVDC.
   *
   * @return reactive power [MVAr]
   */
  public double getReactivePower() {
    return reactivepower;
  }

  /**
   * Get cable transmission efficiency [0-1].
   *
   * @return efficiency
   */
  public double getEfficiency() {
    return efficiency;
  }

  /**
   * Get estimated cable cost [MUSD].
   *
   * @return cable cost [MUSD]
   */
  public double getCableCost() {
    return cableCost;
  }

  /**
   * Get design results as a map.
   *
   * @return design results map
   */
  public Map<String, Object> getDesignResults() {
    Map<String, Object> results = new LinkedHashMap<String, Object>();
    results.put("cableType", cableType.getDisplayName());
    results.put("voltage_kV", voltage);
    results.put("length_km", length);
    results.put("powerRating_MW", powerRating);
    results.put("numberOfCables", numberOfCables);
    results.put("conductorArea_mm2", conductorArea);
    results.put("operatingCurrent_A", operatingCurrent);
    results.put("chargingCurrent_A", chargingCurrent);
    results.put("maximumCurrent_A", maximumCurrent);
    results.put("ampacity_A", ampacity);
    results.put("resistiveLoss_MW", resistiveLoss);
    results.put("dielectricLoss_MW", dielectricLoss);
    results.put("totalPowerLoss_MW", totalPowerLoss);
    results.put("voltageDrop_pct", voltageDrop);
    results.put("reactivePower_MVAr", reactivepower);
    results.put("efficiency_pct", efficiency * 100.0);
    results.put("cableCost_MUSD", cableCost);
    return results;
  }

  /**
   * Set cable type.
   *
   * @param type cable type
   */
  public void setCableType(CableType type) {
    this.cableType = type;
    if (type == CableType.XLPE_AC) {
      numberOfCores = 3;
    } else {
      numberOfCores = 1;
    }
  }

  /**
   * Get cable type.
   *
   * @return cable type
   */
  public CableType getCableType() {
    return cableType;
  }

  /**
   * Set rated voltage [kV]. For AC this is the voltage between two cores, for HVDC the voltage from one pole to earth.
   *
   * @param voltage rated voltage [kV]
   */
  public void setVoltage(double voltage) {
    this.voltage = voltage;
  }

  /**
   * Get rated voltage [kV].
   *
   * @return voltage [kV]
   */
  public double getVoltage() {
    return voltage;
  }

  /**
   * Set cable length [km].
   *
   * @param length cable length [km]
   */
  public void setLength(double length) {
    this.length = length;
  }

  /**
   * Get cable length [km].
   *
   * @return cable length [km]
   */
  public double getLength() {
    return length;
  }

  /**
   * Set power rating [MW].
   *
   * @param power power rating [MW]
   */
  public void setPowerRating(double power) {
    this.powerRating = power;
  }

  /**
   * Get power rating [MW].
   *
   * @return power [MW]
   */
  public double getPowerRating() {
    return powerRating;
  }

  /**
   * Set number of cables.
   *
   * @param n number of cables
   */
  public void setNumberOfCables(int n) {
    this.numberOfCables = n;
  }

  /**
   * Set conductor cross-section area [mm2].
   *
   * @param area conductor area [mm2]
   */
  public void setConductorArea(double area) {
    this.conductorArea = area;
  }

  /**
   * Get conductor area [mm2].
   *
   * @return conductor area [mm2]
   */
  public double getConductorArea() {
    return conductorArea;
  }

  /**
   * Set seawater temperature [C].
   *
   * @param temp seawater temperature [C]
   */
  public void setSeawaterTemperature(double temp) {
    this.seawaterTemperature = temp;
  }

  /**
   * Set cable burial depth [m].
   *
   * @param depth burial depth [m]
   */
  public void setBurialDepth(double depth) {
    this.burialDepth = depth;
  }

  /**
   * Set water depth [m].
   *
   * @param depth water depth [m]
   */
  public void setWaterDepth(double depth) {
    this.waterDepth = depth;
  }

  /**
   * Set power factor (AC cables only).
   *
   * @param pf power factor [0-1]
   */
  public void setPowerFactor(double pf) {
    this.powerFactor = pf;
  }

  /**
   * Set frequency [Hz].
   *
   * @param freq frequency [Hz]
   */
  public void setFrequency(double freq) {
    this.frequency = freq;
  }

  /**
   * Set conductor material resistivity at 20C [ohm mm2/m].
   *
   * @param resistivity conductor resistivity
   */
  public void setConductorResistivity(double resistivity) {
    this.conductorResistivity = resistivity;
  }

  /**
   * Set maximum conductor temperature [C].
   *
   * @param temp conductor temperature [C]
   */
  public void setConductorTemperature(double temp) {
    this.conductorTemperature = temp;
  }
}
