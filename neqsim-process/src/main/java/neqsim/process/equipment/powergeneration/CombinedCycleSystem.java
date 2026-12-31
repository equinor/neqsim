package neqsim.process.equipment.powergeneration;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.design.AutoSizeable;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.stream.EnergyPortDirection;
import neqsim.process.equipment.stream.EnergyPortMode;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.stream.StreamInterface;

/**
 * Combined-cycle power system integrating a gas turbine, HRSG, and steam turbine.
 *
 * <p>
 * Models a gas turbine combined cycle (GTCC) where:
 * </p>
 * <ol>
 * <li>Fuel gas is burned in a gas turbine to produce power and hot exhaust</li>
 * <li>Hot exhaust flows through an HRSG to generate steam</li>
 * <li>Steam expands through a steam turbine for additional power</li>
 * </ol>
 *
 * <p>
 * The overall thermal efficiency is typically 50-62% for modern combined-cycle plants, compared to 30-40% for
 * simple-cycle gas turbines.
 * </p>
 *
 * <pre>
 * CombinedCycleSystem cc = new CombinedCycleSystem("CC-1", fuelGasStream);
 * cc.setCombustionPressure(15.0);
 * cc.setGasTurbineEfficiency(0.35);
 * cc.setSteamPressure(40.0);
 * cc.setSteamTemperature(400.0, "C");
 * cc.setSteamTurbineEfficiency(0.85);
 * cc.run();
 *
 * double totalPower = cc.getTotalPower("MW");
 * double efficiency = cc.getOverallEfficiency();
 * </pre>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class CombinedCycleSystem extends TwoPortEquipment implements CapacityConstrainedEquipment, AutoSizeable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(CombinedCycleSystem.class);

  private GasTurbine gasTurbine;
  private HRSG hrsg;
  private SteamTurbine steamTurbine;

  // Gas turbine parameters
  private double combustionPressure = 15.0; // bara

  // HRSG parameters
  private double steamPressure = 40.0; // bara
  private double steamTemperature = 673.15; // K (400 C)
  private double hrsgApproachTemperature = 15.0; // K
  private double hrsgEffectiveness = 1.0; // the HRSG pinch and approach set the steam production

  // Steam turbine parameters
  private double steamTurbineEfficiency = 0.85;
  private double steamCondensorPressure = 0.05; // bara

  // Results
  private double gasTurbinePower = 0.0; // W
  private double steamTurbinePower = 0.0; // W
  private double totalPower = 0.0; // W
  private double fuelEnergyInput = 0.0; // W (LHV basis)
  private double overallEfficiency = 0.0;

  /** Rated (maximum) total power output in Watts. Used for capacity constraint calculations. */
  private double ratedTotalPowerW = 0.0;

  /** Whether this equipment has been auto-sized. */
  private boolean autoSized = false;

  /** Storage for capacity constraints. */
  private final Map<String, CapacityConstraint> capacityConstraints = new LinkedHashMap<String, CapacityConstraint>();

  /**
   * Constructor for CombinedCycleSystem.
   *
   * @param name equipment name
   */
  public CombinedCycleSystem(String name) {
    super(name);
    registerEnergyPort("electricalPower", EnergyType.ELECTRICAL, EnergyPortDirection.OUTPUT, EnergyPortMode.CALCULATED);
  }

  /**
   * Constructor for CombinedCycleSystem with fuel gas inlet.
   *
   * @param name equipment name
   * @param fuelGasInlet fuel gas stream to the gas turbine
   */
  public CombinedCycleSystem(String name, StreamInterface fuelGasInlet) {
    this(name);
    setInletStream(fuelGasInlet);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    // Step 1: Gas turbine
    gasTurbine = new GasTurbine(getName() + " GT", inStream);
    gasTurbine.combustionpressure = combustionPressure;
    gasTurbine.run(id);
    gasTurbinePower = gasTurbine.getPower();

    // Reuse the ISO 6976 molar LHV rate from the combustor. Stream.LCV() is volumetric (J/Sm3)
    // and multiplying that value by mol/s gives neither the right dimensions nor the right reference state.
    fuelEnergyInput = gasTurbine.getFuelEnergyInput();

    // Step 2: HRSG on gas turbine exhaust
    // The GasTurbine doesn't expose its exhaust stream directly,
    // so we estimate the exhaust conditions from GT heat rejection
    // For a more rigorous model, we need to connect the GT exhaust
    StreamInterface gtExhaust = gasTurbine.getOutletStream();
    if (gtExhaust != null && gtExhaust.getThermoSystem() != null) {
      hrsg = new HRSG(getName() + " HRSG", gtExhaust);
    } else {
      // If GT doesn't produce a proper outlet, create a simplified model
      // based on the heat rejection
      logger.warn("Gas turbine exhaust not available, estimating HRSG from heat balance");
      totalPower = gasTurbinePower;
      overallEfficiency = fuelEnergyInput > 0 ? totalPower / fuelEnergyInput : 0.0;
      getEnergyPort("electricalPower").setDuty(totalPower);
      setCalculationIdentifier(id);
      return;
    }

    hrsg.setSteamPressure(steamPressure);
    hrsg.setSteamTemperature(steamTemperature);
    hrsg.setApproachTemperature(hrsgApproachTemperature);
    hrsg.setEffectiveness(hrsgEffectiveness);
    hrsg.run(id);

    // Step 3: Steam turbine
    // Estimate steam turbine power from steam flow and enthalpy drop
    // Using the HRSG heat transferred and steam conditions
    double heatToSteam = hrsg.getHeatTransferred(); // W
    steamTurbinePower = heatToSteam * steamTurbineEfficiency * 0.35;
    // The 0.35 factor accounts for the Rankine cycle second-law limit
    // Realistic steam turbine extracts ~30-40% of the energy in steam

    totalPower = gasTurbinePower + steamTurbinePower;
    overallEfficiency = fuelEnergyInput > 0 ? totalPower / fuelEnergyInput : 0.0;

    // Set outlet stream (gas exhausting from HRSG stack)
    outStream.setThermoSystem(hrsg.getOutletStream().getThermoSystem().clone());
    outStream.setCalculationIdentifier(id);
    getEnergyPort("electricalPower").setDuty(totalPower);
    setCalculationIdentifier(id);
  }

  /**
   * Get the CO2 from the fuel burned in the gas turbine.
   *
   * @param unit "kg/sec" or "kg/hr"
   * @return CO2 mass flow, or zero before the first run
   */
  public double getCO2Emission(String unit) {
    return gasTurbine == null ? 0.0 : gasTurbine.getCO2Emission(unit);
  }

  /**
   * Get total combined-cycle power output.
   *
   * @return total power in Watts
   */
  public double getTotalPower() {
    return totalPower;
  }

  /**
   * Get total combined-cycle power output in specified unit.
   *
   * @param unit power unit ("W", "kW", "MW", "hp")
   * @return total power
   */
  public double getTotalPower(String unit) {
    switch (unit) {
    case "kW":
      return totalPower / 1000.0;
    case "MW":
      return totalPower / 1.0e6;
    case "hp":
      return totalPower / 745.7;
    default:
      return totalPower;
    }
  }

  /**
   * Get gas turbine power output.
   *
   * @return gas turbine power in Watts
   */
  public double getGasTurbinePower() {
    return gasTurbinePower;
  }

  /**
   * Get steam turbine power output.
   *
   * @return steam turbine power in Watts
   */
  public double getSteamTurbinePower() {
    return steamTurbinePower;
  }

  /**
   * Get overall combined-cycle thermal efficiency (LHV basis).
   *
   * @return overall efficiency (0 to 1)
   */
  public double getOverallEfficiency() {
    return overallEfficiency;
  }

  /**
   * Get fuel energy input (LHV basis).
   *
   * @return fuel energy input in Watts
   */
  public double getFuelEnergyInput() {
    return fuelEnergyInput;
  }

  /**
   * Get results as JSON string.
   *
   * @return JSON with all combined-cycle results
   */
  @Override
  public String toJson() {
    Map<String, Object> results = new HashMap<>();
    results.put("gasTurbinePower_MW", gasTurbinePower / 1.0e6);
    results.put("steamTurbinePower_MW", steamTurbinePower / 1.0e6);
    results.put("totalPower_MW", totalPower / 1.0e6);
    results.put("fuelEnergyInput_MW", fuelEnergyInput / 1.0e6);
    results.put("overallEfficiency", overallEfficiency);
    results.put("combustionPressure_bara", combustionPressure);
    results.put("steamPressure_bara", steamPressure);
    results.put("steamTemperature_C", steamTemperature - 273.15);
    results.put("steamTurbineEfficiency", steamTurbineEfficiency);
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(results);
  }

  /**
   * Set combustion pressure for the gas turbine.
   *
   * @param pressure combustion pressure in bara
   */
  public void setCombustionPressure(double pressure) {
    this.combustionPressure = pressure;
  }

  /**
   * Set steam pressure for the HRSG/steam cycle.
   *
   * @param pressure steam pressure in bara
   */
  public void setSteamPressure(double pressure) {
    this.steamPressure = pressure;
  }

  /**
   * Set steam temperature for the HRSG outlet.
   *
   * @param temperature steam temperature in Kelvin
   */
  public void setSteamTemperature(double temperature) {
    this.steamTemperature = temperature;
  }

  /**
   * Set steam temperature with unit.
   *
   * @param temperature steam temperature
   * @param unit temperature unit ("C", "K")
   */
  public void setSteamTemperature(double temperature, String unit) {
    if ("C".equals(unit)) {
      this.steamTemperature = temperature + 273.15;
    } else {
      this.steamTemperature = temperature;
    }
  }

  /**
   * Set steam turbine isentropic efficiency.
   *
   * @param efficiency isentropic efficiency (0 to 1)
   */
  public void setSteamTurbineEfficiency(double efficiency) {
    this.steamTurbineEfficiency = efficiency;
  }

  /**
   * Set gas turbine isentropic efficiency. Not used directly; the GasTurbine model uses its own internal component
   * efficiencies.
   *
   * @param efficiency gas turbine overall efficiency (informational)
   */
  public void setGasTurbineEfficiency(double efficiency) {
    // GasTurbine uses internal component models; this is informational only
    logger.info("Gas turbine efficiency set to " + efficiency + " (informational; GT uses internal component models)");
  }

  /**
   * Set steam condensor pressure.
   *
   * @param pressure condensor pressure in bara
   */
  public void setSteamCondensorPressure(double pressure) {
    this.steamCondensorPressure = pressure;
  }

  /**
   * Set HRSG approach temperature.
   *
   * @param approachTemp approach temperature in K
   */
  public void setHrsgApproachTemperature(double approachTemp) {
    this.hrsgApproachTemperature = approachTemp;
  }

  /**
   * Set the fraction of the available exhaust heat that the HRSG takes up. The default of 1.0 lets the HRSG reach its
   * pinch, see {@link HRSG#setEffectiveness(double)}.
   *
   * @param effectiveness fraction from 0 to 1
   * @throws IllegalArgumentException if the value is not finite or outside 0 to 1
   */
  public void setHrsgEffectiveness(double effectiveness) {
    if (!Double.isFinite(effectiveness) || effectiveness < 0.0 || effectiveness > 1.0) {
      throw new IllegalArgumentException("HRSG effectiveness must be between 0 and 1, got " + effectiveness);
    }
    this.hrsgEffectiveness = effectiveness;
  }

  /**
   * Get the rated (maximum) total power output.
   *
   * @return rated total power in Watts
   */
  public double getRatedTotalPower() {
    return ratedTotalPowerW;
  }

  /**
   * Get the rated (maximum) total power output in specified unit.
   *
   * @param unit power unit ("W", "kW", "MW", "hp")
   * @return rated total power
   */
  public double getRatedTotalPower(String unit) {
    switch (unit) {
    case "kW":
      return ratedTotalPowerW / 1000.0;
    case "MW":
      return ratedTotalPowerW / 1.0e6;
    case "hp":
      return ratedTotalPowerW / 745.7;
    default:
      return ratedTotalPowerW;
    }
  }

  /**
   * Set the rated (maximum) total power output.
   *
   * @param ratedPower rated total power in Watts
   */
  public void setRatedTotalPower(double ratedPower) {
    this.ratedTotalPowerW = ratedPower;
    initializeCapacityConstraints();
  }

  /**
   * Set the rated (maximum) total power output with unit.
   *
   * @param ratedPower rated total power value
   * @param unit power unit ("W", "kW", "MW", "hp")
   */
  public void setRatedTotalPower(double ratedPower, String unit) {
    switch (unit) {
    case "kW":
      this.ratedTotalPowerW = ratedPower * 1000.0;
      break;
    case "MW":
      this.ratedTotalPowerW = ratedPower * 1.0e6;
      break;
    case "hp":
      this.ratedTotalPowerW = ratedPower * 745.7;
      break;
    default:
      this.ratedTotalPowerW = ratedPower;
    }
    initializeCapacityConstraints();
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityDuty() {
    return Math.abs(totalPower);
  }

  /** {@inheritDoc} */
  @Override
  public double getCapacityMax() {
    return ratedTotalPowerW > 0 ? ratedTotalPowerW : Math.abs(totalPower) * 1.2;
  }

  /**
   * Initialize capacity constraints for the combined-cycle system.
   */
  private void initializeCapacityConstraints() {
    capacityConstraints.clear();
    if (ratedTotalPowerW > 0) {
      addCapacityConstraint(new CapacityConstraint("totalPower", "kW", CapacityConstraint.ConstraintType.HARD)
          .setDesignValue(ratedTotalPowerW / 1000.0).setMaxValue(ratedTotalPowerW / 1000.0 * 1.1)
          .setWarningThreshold(0.9).setDescription("Combined-cycle total power output vs rated capacity")
          .setValueSupplier(() -> Math.abs(this.totalPower) / 1000.0));
    }
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, CapacityConstraint> getCapacityConstraints() {
    return Collections.unmodifiableMap(capacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public CapacityConstraint getBottleneckConstraint() {
    CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (CapacityConstraint c : capacityConstraints.values()) {
      double util = c.getUtilization();
      if (!Double.isNaN(util) && util > maxUtil) {
        maxUtil = util;
        bottleneck = c;
      }
    }
    return bottleneck;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityExceeded() {
    for (CapacityConstraint c : capacityConstraints.values()) {
      if (c.isViolated()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (CapacityConstraint c : capacityConstraints.values()) {
      if (c.isHardLimitExceeded()) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxUtilization() {
    double maxUtil = 0.0;
    for (CapacityConstraint c : capacityConstraints.values()) {
      double util = c.getUtilization();
      if (!Double.isNaN(util)) {
        maxUtil = Math.max(maxUtil, util);
      }
    }
    return maxUtil;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(CapacityConstraint constraint) {
    if (constraint != null) {
      capacityConstraints.put(constraint.getName(), constraint);
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    return capacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    capacityConstraints.clear();
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    if (totalPower > 0) {
      this.ratedTotalPowerW = Math.abs(totalPower) * safetyFactor;
      initializeCapacityConstraints();
      autoSized = true;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Combined Cycle System Auto-Sizing Report ===\n");
    sb.append("Equipment: ").append(getName()).append("\n");
    sb.append("Auto-sized: ").append(autoSized).append("\n");
    sb.append("\n--- Operating Conditions ---\n");
    sb.append("Total Power: ").append(String.format("%.2f kW", Math.abs(totalPower) / 1000.0)).append("\n");
    if (ratedTotalPowerW > 0) {
      sb.append("Rated Total Power: ").append(String.format("%.2f kW", ratedTotalPowerW / 1000.0)).append("\n");
      sb.append("Utilization: ").append(String.format("%.1f%%", Math.abs(totalPower) / ratedTotalPowerW * 100))
          .append("\n");
    }
    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return autoSized;
  }
}
