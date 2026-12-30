package neqsim.process.mechanicaldesign.electrolyzer;

import neqsim.process.costestimation.electrolyzer.ElectrolyzerCostEstimate;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.electrolyzer.Electrolyzer;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.MechanicalDesignResponse;

/**
 * Mechanical design for water electrolyzers (PEM and alkaline).
 *
 * <p>
 * Covers stack configuration, membrane/electrode area sizing, power consumption estimation, balance-of-plant equipment
 * sizing, and weight/cost estimation. Applicable to both PEM (proton-exchange-membrane) and alkaline electrolyzers.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public class ElectrolyzerMechanicalDesign extends MechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Faraday constant in C/mol. */
  private static final double FARADAY = 96485.3329;

  /** Molar mass of water in kg/mol. */
  private static final double MW_WATER = 0.018015;

  /** Molar mass of hydrogen in kg/mol. */
  private static final double MW_H2 = 0.002016;

  // ============================================================================
  // Design Parameters
  // ============================================================================

  /** Electrolyzer type: "PEM" or "ALKALINE". */
  private String electrolyzerType = "PEM";

  private boolean technologySpecified;
  private boolean pressureSpecified;
  private double projectStackKgPerKW;
  private double projectBoPFactor;
  private double projectAreaPerKW;
  private double projectModuleHeightM;

  /** Cell voltage in V. */
  private double cellVoltage = 1.8;

  /** Current density in A/cm2. */
  private double currentDensity = 1.5;

  /** Cell active area in cm2 per cell. */
  private double cellActiveArea = 1500.0;

  /** Number of cells per stack. */
  private int cellsPerStack = 0;

  /** Number of stacks. */
  private int numberOfStacks = 0;

  /** Stack efficiency (HHV basis). */
  private double stackEfficiency = 0.0;

  /** Total power consumption in kW. */
  private double totalPowerKW = 0.0;

  /** Specific energy consumption in kWh/kgH2. */
  private double specificEnergyKWhPerKg = 0.0;

  /** Hydrogen production rate in kg/hr. */
  private double h2ProductionRateKgHr = 0.0;

  /** Total membrane area in m2. */
  private double totalMembraneArea = 0.0;

  /** Stack operating pressure in bara. */
  private double stackPressure = 30.0;

  /** Stack operating temperature in Celsius. */
  private double stackTemperatureC = 80.0;

  /** Design pressure in bara. */
  private double designPressure = 0.0;

  /** Estimated stack weight in kg. */
  private double stackWeightKg = 0.0;

  /** Estimated total system weight in kg (including BOP). */
  private double totalSystemWeightKg = 0.0;

  /** Water consumption in kg/hr. */
  private double waterConsumptionKgHr = 0.0;

  /** Module footprint in m2. */
  private double moduleFootprintM2 = 0.0;

  /**
   * Constructor for ElectrolyzerMechanicalDesign.
   *
   * @param equipment the electrolyzer equipment
   */
  public ElectrolyzerMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
    costEstimate = new ElectrolyzerCostEstimate(this);
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    super.calcDesign();

    Electrolyzer electrolyzer = (Electrolyzer) getProcessEquipment();

    if (!technologySpecified && electrolyzer.getTechnology() != null) {
      electrolyzerType = electrolyzer.getTechnology().name();
    }
    if (costEstimate == null
        || costEstimate.getClass() == neqsim.process.costestimation.UnitCostEstimateBaseClass.class) {
      costEstimate = new ElectrolyzerCostEstimate(this);
    }
    if (costEstimate instanceof ElectrolyzerCostEstimate) {
      ((ElectrolyzerCostEstimate) costEstimate).setTechnology(electrolyzerType);
    }
    if (!pressureSpecified && electrolyzer.getTechnology() != null) {
      stackPressure = electrolyzer.getTechnology().getDefaultPressureBara();
    }
    clearDesignResult();
    // A solved operating point or a sized nameplate is required; new product streams contain placeholder flow.
    boolean hasNameplate = electrolyzer.getRatedPower() > 0.0 && electrolyzer.getStackActiveArea() > 0.0
        && electrolyzer.getNominalCurrentDensity() > 0.0;
    double totalCurrentA;
    double densityAcm2;
    if (hasNameplate) {
      densityAcm2 = electrolyzer.getNominalCurrentDensity();
      totalCurrentA = electrolyzer.getStackActiveArea() * densityAcm2;
      cellVoltage = electrolyzer.getRatedPower() / totalCurrentA;
    } else {
      densityAcm2 = currentDensity;
      totalCurrentA = electrolyzer.getStackCurrent();
      cellVoltage = electrolyzer.getCellVoltage();
    }
    if (totalCurrentA <= 0.0) {
      return;
    }
    if (!Double.isFinite(totalCurrentA) || !Double.isFinite(cellVoltage) || cellVoltage <= 0.0
        || !Double.isFinite(densityAcm2) || densityAcm2 <= 0.0 || !Double.isFinite(cellActiveArea)
        || cellActiveArea <= 0.0) {
      throw new IllegalArgumentException("Cell area, voltage, current and current density must be finite and positive");
    }
    h2ProductionRateKgHr = totalCurrentA * electrolyzer.getFaradaicEfficiency() * MW_H2 * 3600.0 / (2.0 * FARADAY);
    totalMembraneArea = totalCurrentA / densityAcm2 / 1.0e4;
    double cellAreaCm2 = electrolyzer.getActiveCellArea() > 0.0 ? electrolyzer.getActiveCellArea() : cellActiveArea;
    int maxCellsPerStack = 200;
    double cellsRequired = Math.ceil(totalCurrentA / (cellAreaCm2 * densityAcm2));
    if (cellsRequired > Integer.MAX_VALUE) {
      throw new IllegalArgumentException("Electrolyzer cell count exceeds the supported range");
    }
    int totalCells = (int) cellsRequired;
    numberOfStacks = Math.max(1, (int) Math.ceil((double) totalCells / maxCellsPerStack));
    cellsPerStack = (int) Math.ceil((double) totalCells / numberOfStacks);
    // DC power at the specified current. Rounding the installed cell count does not increase operating consumption.
    totalPowerKW = totalCurrentA * cellVoltage / 1000.0;
    specificEnergyKWhPerKg = totalPowerKW / h2ProductionRateKgHr;

    // HHV of H2 = 39.4 kWh/kg
    stackEfficiency = 39.4 / specificEnergyKWhPerKg;
    // Cap at 1.0 — efficiency > 100% is not physically achievable
    stackEfficiency = Math.min(stackEfficiency, 1.0);

    // === Water Consumption ===
    // Stoichiometric: 9 kg water per kg H2
    // Practical: ~10-11 kg water per kg H2
    waterConsumptionKgHr = h2ProductionRateKgHr * 10.5;

    // === Pressure Design ===
    designPressure = stackPressure * 1.10;

    // The existing package factors cover conventional PEM/alkaline stacks. Other technologies need project data.
    boolean conventional = "PEM".equals(electrolyzerType) || "ALKALINE".equals(electrolyzerType);
    if (conventional || projectStackKgPerKW > 0.0) {
      boolean project = projectStackKgPerKW > 0.0;
      double kgPerKW = "PEM".equals(electrolyzerType) ? 5.0 : 8.0;
      stackWeightKg = totalPowerKW * (project ? projectStackKgPerKW : kgPerKW);
      totalSystemWeightKg = stackWeightKg * (project ? projectBoPFactor : 1.7);
      moduleFootprintM2 = totalPowerKW * (project ? projectAreaPerKW : 0.02);
      moduleLength = Math.sqrt(moduleFootprintM2 * 2.0);
      moduleWidth = moduleFootprintM2 / moduleLength;
      moduleHeight = project ? projectModuleHeightM : 3.0;
    }

    // === Set base class fields ===
    setMaxDesignPower(totalPowerKW);
    setWeightTotal(totalSystemWeightKg);
    setMaxOperationPressure(stackPressure);
  }

  /**
   * Supplies project or vendor factors for a stack package, including technologies without default mechanical factors.
   *
   * @param stackKgPerKW stack dry specific mass in kg per kW DC
   * @param balanceOfPlantFactor total package mass divided by stack mass, at least one
   * @param footprintM2PerKW packaged equipment area per kW DC in m2/kW
   * @param heightM representative package height in metres
   */
  public void setPackageBasis(double stackKgPerKW, double balanceOfPlantFactor, double footprintM2PerKW,
      double heightM) {
    if (!Double.isFinite(stackKgPerKW) || stackKgPerKW <= 0 || !Double.isFinite(balanceOfPlantFactor)
        || balanceOfPlantFactor < 1 || !Double.isFinite(footprintM2PerKW) || footprintM2PerKW <= 0
        || !Double.isFinite(heightM) || heightM <= 0) {
      throw new IllegalArgumentException("Project package factors must be finite and positive, with BOP factor >= 1");
    }
    projectStackKgPerKW = stackKgPerKW;
    projectBoPFactor = balanceOfPlantFactor;
    projectAreaPerKW = footprintM2PerKW;
    projectModuleHeightM = heightM;
  }

  /** {@inheritDoc} */
  @Override
  public MechanicalDesignResponse getResponse() {
    MechanicalDesignResponse response = super.getResponse();
    response.addSpecificParameter("technology", electrolyzerType);
    response.addSpecificParameter("dcDesignPower_kW", totalPowerKW);
    response.addSpecificParameter("requiredActiveArea_m2", totalMembraneArea);
    response.addSpecificParameter("stacks", numberOfStacks);
    response.addSpecificParameter("cellsPerStack", cellsPerStack);
    String basis = projectStackKgPerKW > 0.0 ? "project-specific package factors" : "preliminary PEM/alkaline factors";
    response.addSpecificParameter("packageBasis",
        totalSystemWeightKg > 0.0 ? basis : "unavailable; supply project basis");
    return response;
  }

  /** Clears a previous result before evaluating a new load, including standby or an unsolved unit. */
  private void clearDesignResult() {
    h2ProductionRateKgHr = 0.0;
    totalPowerKW = 0.0;
    specificEnergyKWhPerKg = 0.0;
    stackEfficiency = 0.0;
    totalMembraneArea = 0.0;
    numberOfStacks = 0;
    cellsPerStack = 0;
    waterConsumptionKgHr = 0.0;
    designPressure = 0.0;
    stackWeightKg = 0.0;
    totalSystemWeightKg = 0.0;
    moduleFootprintM2 = 0.0;
    setModuleLength(0.0);
    setModuleWidth(0.0);
    setModuleHeight(0.0);
    setMaxDesignPower(0.0);
    setWeightTotal(0.0);
  }

  /**
   * Gets the electrolyzer type.
   *
   * @return "PEM" or "ALKALINE"
   */
  public String getElectrolyzerType() {
    return electrolyzerType;
  }

  /**
   * Sets the electrolyzer type.
   *
   * @param type PEM, ALKALINE, SOEC or AEM
   */
  public void setElectrolyzerType(String type) {
    if (type == null) {
      throw new IllegalArgumentException("Specify the electrolyzer technology");
    }
    this.electrolyzerType = neqsim.process.equipment.electrolyzer.ElectrolyzerTechnology
        .valueOf(type.trim().toUpperCase(java.util.Locale.ROOT)).name();
    this.technologySpecified = true;
  }

  /**
   * Gets the current density.
   *
   * @return current density in A/cm2
   */
  public double getCurrentDensity() {
    return currentDensity;
  }

  /**
   * Sets the current density.
   *
   * @param currentDensity current density in A/cm2
   */
  public void setCurrentDensity(double currentDensity) {
    this.currentDensity = currentDensity;
  }

  /**
   * Gets the number of cells per stack.
   *
   * @return cells per stack
   */
  public int getCellsPerStack() {
    return cellsPerStack;
  }

  /**
   * Gets the number of stacks.
   *
   * @return number of stacks
   */
  public int getNumberOfStacks() {
    return numberOfStacks;
  }

  /**
   * Gets the total power consumption.
   *
   * @return power in kW
   */
  public double getTotalPowerKW() {
    return totalPowerKW;
  }

  /**
   * Gets the specific energy consumption.
   *
   * @return kWh per kg H2
   */
  public double getSpecificEnergyKWhPerKg() {
    return specificEnergyKWhPerKg;
  }

  /**
   * Gets the stack efficiency (HHV basis).
   *
   * @return efficiency (0-1)
   */
  public double getStackEfficiency() {
    return stackEfficiency;
  }

  /**
   * Gets the H2 production rate.
   *
   * @return rate in kg/hr
   */
  public double getH2ProductionRateKgHr() {
    return h2ProductionRateKgHr;
  }

  /**
   * Sets the H2 production rate target.
   *
   * @param rate rate in kg/hr
   */
  public void setH2ProductionRateKgHr(double rate) {
    this.h2ProductionRateKgHr = rate;
  }

  /**
   * Gets the total membrane area.
   *
   * @return area in m2
   */
  public double getTotalMembraneArea() {
    return totalMembraneArea;
  }

  /**
   * Gets the water consumption rate.
   *
   * @return rate in kg/hr
   */
  public double getWaterConsumptionKgHr() {
    return waterConsumptionKgHr;
  }

  /**
   * Gets the total system weight.
   *
   * @return weight in kg
   */
  public double getTotalSystemWeightKg() {
    return totalSystemWeightKg;
  }

  /**
   * Sets the cell active area.
   *
   * @param area area in cm2
   */
  public void setCellActiveArea(double area) {
    this.cellActiveArea = area;
  }

  /**
   * Sets the stack operating pressure.
   *
   * @param pressure pressure in bara
   */
  public void setStackPressure(double pressure) {
    if (!Double.isFinite(pressure) || pressure <= 0.0) {
      throw new IllegalArgumentException("Stack pressure must be positive and finite in bara");
    }
    this.stackPressure = pressure;
    pressureSpecified = true;
  }

  /**
   * Gets the stack weight.
   *
   * @return stack weight in kg
   */
  public double getStackWeightKg() {
    return stackWeightKg;
  }

  /**
   * Gets the module footprint.
   *
   * @return footprint in m2
   */
  public double getModuleFootprintM2() {
    return moduleFootprintM2;
  }
}
