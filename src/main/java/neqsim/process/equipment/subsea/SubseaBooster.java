package neqsim.process.equipment.subsea;

import java.util.Map;
import java.util.UUID;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.subsea.SubseaBoosterMechanicalDesign;
import neqsim.util.unit.PowerUnit;
import neqsim.util.unit.PressureUnit;

/**
 * Subsea Booster equipment class.
 *
 * <p>
 * A subsea booster is a subsea-installed pump or compressor used to enhance production from subsea wells. Key
 * applications include:
 * </p>
 * <ul>
 * <li>Subsea boosting (multiphase pumping)</li>
 * <li>Subsea compression</li>
 * <li>Subsea separation and boosting</li>
 * <li>Long-distance tieback enabling</li>
 * </ul>
 *
 * <h2>Booster Types</h2>
 * <ul>
 * <li><b>Multiphase Pump</b>: Helico-axial or twin-screw for multiphase flow</li>
 * <li><b>Single-Phase Pump</b>: ESP or centrifugal for separated liquid</li>
 * <li><b>Wet Gas Compressor</b>: Centrifugal compressor handling some liquid</li>
 * <li><b>Dry Gas Compressor</b>: After subsea separation</li>
 * </ul>
 *
 * <h2>Calculation</h2>
 *
 * <p>
 * The discharge pressure follows the pressure setting that was given last: outlet pressure, pressure ratio or
 * differential pressure. The booster then runs a NeqSim {@link Compressor} (polytropic) for the compressor types and a
 * {@link Pump} (isentropic, with real gas and liquid at the inlet) for the other types. Outlet stream and power are
 * those of that machine, so the power always equals the enthalpy given to the fluid.
 * </p>
 *
 * <h2>Design Standards</h2>
 * <ul>
 * <li>API RP 17Q - Subsea Equipment Qualification</li>
 * <li>API RP 17V - Subsea Boosting Systems</li>
 * <li>DNV-ST-E101 - Drilling Plants</li>
 * <li>ISO 13628-6 - Subsea Production Control Systems</li>
 * </ul>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * // Create multiphase pump booster
 * SubseaBooster booster = new SubseaBooster("Subsea Booster", wellStream);
 * booster.setBoosterType(SubseaBooster.BoosterType.MULTIPHASE_PUMP);
 * booster.setPumpType(SubseaBooster.PumpType.HELICO_AXIAL);
 * booster.setWaterDepth(450.0);
 * booster.setOutletPressure(150.0); // Target outlet pressure in bara
 * booster.setPowerRatingMW(5.0);
 *
 * booster.run();
 *
 * // Get mechanical design
 * SubseaBoosterMechanicalDesign design = booster.getMechanicalDesign();
 * design.calcDesign();
 * }</pre>
 *
 * @author ESOL
 * @version 1.0
 * @see SubseaBoosterMechanicalDesign
 */
public class SubseaBooster extends TwoPortEquipment {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Booster type.
   */
  public enum BoosterType {
    /** Multiphase pump handling gas-liquid mixture. */
    MULTIPHASE_PUMP("Multiphase Pump"),
    /** Single-phase liquid pump. */
    LIQUID_PUMP("Liquid Pump"),
    /** Wet gas compressor (with liquid tolerance). */
    WET_GAS_COMPRESSOR("Wet Gas Compressor"),
    /** Dry gas compressor (after separation). */
    DRY_GAS_COMPRESSOR("Dry Gas Compressor"),
    /** Combined separator and booster. */
    SEPARATOR_BOOSTER("Separator Booster");

    private final String displayName;

    BoosterType(String displayName) {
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

  /**
   * Pump type for liquid and multiphase service.
   */
  public enum PumpType {
    /** Helico-axial multiphase pump. */
    HELICO_AXIAL("Helico-Axial"),
    /** Twin-screw multiphase pump. */
    TWIN_SCREW("Twin Screw"),
    /** Counter-rotating axial pump. */
    COUNTER_ROTATING_AXIAL("Counter-Rotating Axial"),
    /** Electrical submersible pump. */
    ESP("ESP"),
    /** Centrifugal single-stage. */
    CENTRIFUGAL_SINGLE("Centrifugal Single-Stage"),
    /** Centrifugal multi-stage. */
    CENTRIFUGAL_MULTI("Centrifugal Multi-Stage");

    private final String displayName;

    PumpType(String displayName) {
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

  /**
   * Compressor type for gas service.
   */
  public enum CompressorType {
    /** Centrifugal compressor. */
    CENTRIFUGAL("Centrifugal"),
    /** Axial compressor. */
    AXIAL("Axial"),
    /** Screw compressor. */
    SCREW("Screw");

    private final String displayName;

    CompressorType(String displayName) {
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

  /**
   * Drive type.
   */
  public enum DriveType {
    /** Permanent magnet motor. */
    PERMANENT_MAGNET("Permanent Magnet Motor"),
    /** Induction motor. */
    INDUCTION("Induction Motor"),
    /** High-speed permanent magnet. */
    HIGH_SPEED_PM("High-Speed PM Motor");

    private final String displayName;

    DriveType(String displayName) {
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

  /**
   * The setting that decides the discharge pressure.
   */
  private enum PressureSpecification {
    /** The outlet pressure is given. */
    OUTLET_PRESSURE,
    /** The outlet pressure is the inlet pressure times a given ratio. */
    PRESSURE_RATIO,
    /** The outlet pressure is the inlet pressure plus a given difference. */
    DIFFERENTIAL_PRESSURE
  }

  // ============ Configuration ============
  /** Booster type. */
  private BoosterType boosterType = BoosterType.MULTIPHASE_PUMP;

  /** Pump type (for pump booster). */
  private PumpType pumpType = PumpType.HELICO_AXIAL;

  /** Compressor type (for compressor booster). */
  private CompressorType compressorType = CompressorType.CENTRIFUGAL;

  /** Drive type. */
  private DriveType driveType = DriveType.PERMANENT_MAGNET;

  /** Water depth in meters. */
  private double waterDepth = 450.0;

  // ============ Operating Parameters ============
  /** Design inlet pressure in bara. */
  private double designInletPressure = 50.0;

  /** Specified outlet pressure in bara, used with {@link PressureSpecification#OUTLET_PRESSURE}. */
  private double outletPressure = 150.0;

  /** Specified pressure ratio, used with {@link PressureSpecification#PRESSURE_RATIO}. */
  private double pressureRatio = 3.0;

  /** Specified differential pressure in bar, used with {@link PressureSpecification#DIFFERENTIAL_PRESSURE}. */
  private double differentialPressure = 100.0;

  /** The pressure setting that was given last, and therefore decides the discharge pressure. */
  private PressureSpecification pressureSpecification = PressureSpecification.OUTLET_PRESSURE;

  /** Design flow rate in m³/h. */
  private double designFlowRate = 500.0;

  /** Design GVF (gas volume fraction) for multiphase. */
  private double designGVF = 0.5;

  /** Maximum GVF tolerance. */
  private double maxGVF = 0.95;

  /** Speed in RPM. */
  private double speedRPM = 5000.0;

  /** Maximum speed in RPM. */
  private double maxSpeedRPM = 6000.0;

  // ============ Power ============
  /** Power rating in MW. */
  private double powerRatingMW = 5.0;

  /** Operating voltage in V. */
  private double operatingVoltage = 6600.0;

  /** Frequency in Hz. */
  private double frequency = 50.0;

  /** Efficiency as a fraction: polytropic for the compressor types, isentropic for the pump types. */
  private double efficiency = 0.75;

  /** Shaft power from the last calculation in W. */
  private double shaftPower = 0.0;

  /** Whether {@link #shaftPower} was calculated with the present settings. */
  private boolean powerIsCurrent = false;

  // ============ Temperature ============
  /** Design temperature in Celsius. */
  private double designTemperature = 100.0;

  /** Motor winding temperature limit in Celsius. */
  private double motorTempLimit = 180.0;

  /** Cooling type. */
  private String coolingType = "Process Fluid";

  // ============ Structural ============
  /** Module dry weight in tonnes. */
  private double moduleDryWeight = 150.0;

  /** Module submerged weight in tonnes. */
  private double moduleSubmergedWeight = 130.0;

  /** Module height in meters. */
  private double moduleHeight = 6.0;

  /** Module footprint diameter in meters. */
  private double moduleDiameter = 5.0;

  // ============ Reliability ============
  /** Design life in years. */
  private int designLifeYears = 25;

  /** MTBF (Mean Time Between Failures) in hours. */
  private double mtbfHours = 40000.0;

  /** Whether retrievable. */
  private boolean retrievable = true;

  /** Whether has redundant motor. */
  private boolean redundantMotor = false;

  /** Number of pump/compressor stages. */
  private int numberOfStages = 6;

  // ============ Connection ============
  /** Inlet connection size in inches. */
  private double inletConnectionInches = 10.0;

  /** Outlet connection size in inches. */
  private double outletConnectionInches = 8.0;

  // ============ Internal Equipment ============
  /** Internal pump (for liquid/multiphase). */
  private Pump internalPump;

  /** Internal compressor (for gas). */
  private Compressor internalCompressor;

  /** Mechanical design instance. */
  private SubseaBoosterMechanicalDesign mechanicalDesign;

  /**
   * Default constructor.
   */
  public SubseaBooster() {
    super("Subsea Booster");
  }

  /**
   * Constructor with name.
   *
   * @param name equipment name
   */
  public SubseaBooster(String name) {
    super(name);
  }

  /**
   * Constructor with name and inlet stream.
   *
   * @param name equipment name
   * @param inStream inlet stream
   */
  public SubseaBooster(String name, StreamInterface inStream) {
    super(name, inStream);
  }

  /**
   * Create multiphase pump booster.
   *
   * @param name booster name
   * @param inStream inlet stream
   * @param outletPressure target outlet pressure in bara
   * @return configured booster
   */
  public static SubseaBooster createMultiphasePump(String name, StreamInterface inStream, double outletPressure) {
    SubseaBooster booster = new SubseaBooster(name, inStream);
    booster.setBoosterType(BoosterType.MULTIPHASE_PUMP);
    booster.setPumpType(PumpType.HELICO_AXIAL);
    booster.setOutletPressure(outletPressure);
    return booster;
  }

  /**
   * Create wet gas compressor booster.
   *
   * @param name booster name
   * @param inStream inlet stream
   * @param pressureRatio pressure ratio
   * @return configured booster
   */
  public static SubseaBooster createWetGasCompressor(String name, StreamInterface inStream, double pressureRatio) {
    SubseaBooster booster = new SubseaBooster(name, inStream);
    booster.setBoosterType(BoosterType.WET_GAS_COMPRESSOR);
    booster.setCompressorType(CompressorType.CENTRIFUGAL);
    booster.setPressureRatio(pressureRatio);
    return booster;
  }

  /** {@inheritDoc} */
  @Override
  public void setInletStream(StreamInterface stream) {
    super.setInletStream(stream);
    powerIsCurrent = false;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the efficiency is not a fraction, or if the discharge pressure is not a number
   * or is below the inlet pressure
   */
  @Override
  public void run(UUID id) {
    if (inStream == null) {
      return;
    }
    TwoPortEquipment machine = runInternalEquipment(id);
    isActive(machine.isActive());
    outStream.setFluid(machine.getOutletStream().getFluid().clone());
    setCalculationIdentifier(id);
  }

  /**
   * Run the compressor or pump inside the booster from the inlet stream to the discharge pressure, and store its shaft
   * power. The outlet stream of the booster is not changed.
   *
   * @param id calculation identifier
   * @return the machine that was run
   * @throws IllegalArgumentException if the efficiency or the discharge pressure can not be used
   */
  private TwoPortEquipment runInternalEquipment(UUID id) {
    powerIsCurrent = false;
    requireValidSettings();
    TwoPortEquipment machine = isCompressor() ? prepareCompressor() : preparePump();
    if (machine.getInletStream() != inStream) {
      machine.setInletStream(inStream);
    }
    machine.setMinimumFlow(getMinimumFlow());
    machine.setOutletPressure(getOutletPressure());
    machine.run(id);

    // A machine that is bypassed at low flow does no work, but a compressor then keeps its previous power.
    double machinePower = isCompressor() ? internalCompressor.getPower() : internalPump.getPower();
    shaftPower = machine.isActive() ? machinePower : 0.0;
    powerIsCurrent = true;
    return machine;
  }

  /**
   * Get the internal compressor with the present efficiency. It is created the first time.
   *
   * @return compressor for the wet and dry gas types
   */
  private Compressor prepareCompressor() {
    if (internalCompressor == null) {
      internalCompressor = new Compressor(getName() + " Compressor", inStream);
      internalCompressor.setUsePolytropicCalc(true);
    }
    internalCompressor.setPolytropicEfficiency(efficiency);
    return internalCompressor;
  }

  /**
   * Get the internal pump with the present efficiency. It is created the first time.
   *
   * @return pump for the liquid and multiphase types
   */
  private Pump preparePump() {
    if (internalPump == null) {
      internalPump = new Pump(getName() + " Pump", inStream);
    }
    internalPump.setIsentropicEfficiency(efficiency);
    return internalPump;
  }

  /**
   * Check the efficiency and the discharge pressure, so that a wrong input stops the calculation and does not give a
   * wrong power. A booster without flow may have an inlet pressure above its set point.
   *
   * @throws IllegalArgumentException if the efficiency is not above 0 and at most 1, or if the discharge pressure is
   * not a number or is below the inlet pressure of a flowing booster
   */
  private void requireValidSettings() {
    if (!(efficiency > 0.0 && efficiency <= 1.0)) {
      throw new IllegalArgumentException("Subsea booster " + getName() + ": efficiency " + efficiency
          + " must be above 0 and at most 1. Efficiency is a fraction, use 0.75 for 75 %.");
    }
    double targetPressure = getOutletPressure();
    double inletPressure = getReferenceInletPressure();
    boolean flowing = inStream.getFlowRate("kg/hr") >= getMinimumFlow();
    if (!Double.isFinite(targetPressure) || (flowing && targetPressure < inletPressure)) {
      throw new IllegalArgumentException("Subsea booster " + getName() + ": outlet pressure " + targetPressure
          + " bara must be a number that is not below the inlet pressure " + inletPressure
          + " bara. Set the outlet pressure, the pressure ratio or the differential pressure.");
    }
  }

  /**
   * Check if booster is compressor type.
   *
   * @return true if compressor
   */
  public boolean isCompressor() {
    return boosterType == BoosterType.WET_GAS_COMPRESSOR || boosterType == BoosterType.DRY_GAS_COMPRESSOR;
  }

  /**
   * Get the shaft power from the last run.
   *
   * @return shaft power in W, or zero before the first run
   */
  public double getPower() {
    return shaftPower;
  }

  /**
   * Get the shaft power from the last run.
   *
   * @param unit power unit, for example "W", "kW" or "MW"
   * @return shaft power in the given unit, or zero before the first run
   */
  public double getPower(String unit) {
    return new PowerUnit(shaftPower, "W").getValue(unit);
  }

  /**
   * Calculate required shaft power.
   *
   * <p>
   * This is the power of the compressor or pump inside the booster. If the booster has not been run with the present
   * settings, that machine is run first. The outlet stream changes only in {@link #run(UUID)}.
   * </p>
   *
   * @return required power in MW, or the power rating when no inlet stream is connected
   * @throws IllegalArgumentException if the efficiency or the discharge pressure can not be used
   */
  public double calculateRequiredPower() {
    if (inStream == null) {
      return powerRatingMW;
    }
    if (!powerIsCurrent) {
      runInternalEquipment(UUID.randomUUID());
    }
    return getPower("MW");
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, Map<String, Object>> getEquipmentState(String temperatureUnit, String pressureUnit,
      String flowUnit) {
    Map<String, Map<String, Object>> state = super.getEquipmentState(temperatureUnit, pressureUnit, flowUnit);
    state.put("power", ProcessEquipmentInterface.createStateEntry(getPower("kW"), "kW"));
    return state;
  }

  /**
   * Get mechanical design.
   *
   * @return mechanical design instance
   */
  @Override
  public SubseaBoosterMechanicalDesign getMechanicalDesign() {
    if (mechanicalDesign == null) {
      mechanicalDesign = new SubseaBoosterMechanicalDesign(this);
    }
    return mechanicalDesign;
  }

  /**
   * Initialize mechanical design.
   */
  @Override
  public void initMechanicalDesign() {
    mechanicalDesign = new SubseaBoosterMechanicalDesign(this);
  }

  // ============ Getters and Setters ============

  /**
   * Get booster type.
   *
   * @return booster type
   */
  public BoosterType getBoosterType() {
    return boosterType;
  }

  /**
   * Set booster type.
   *
   * @param boosterType booster type
   */
  public void setBoosterType(BoosterType boosterType) {
    this.boosterType = boosterType;
    powerIsCurrent = false;
  }

  /**
   * Get pump type.
   *
   * @return pump type
   */
  public PumpType getPumpType() {
    return pumpType;
  }

  /**
   * Set pump type.
   *
   * @param pumpType pump type
   */
  public void setPumpType(PumpType pumpType) {
    this.pumpType = pumpType;
  }

  /**
   * Get compressor type.
   *
   * @return compressor type
   */
  public CompressorType getCompressorType() {
    return compressorType;
  }

  /**
   * Set compressor type.
   *
   * @param compressorType compressor type
   */
  public void setCompressorType(CompressorType compressorType) {
    this.compressorType = compressorType;
  }

  /**
   * Get drive type.
   *
   * @return drive type
   */
  public DriveType getDriveType() {
    return driveType;
  }

  /**
   * Set drive type.
   *
   * @param driveType drive type
   */
  public void setDriveType(DriveType driveType) {
    this.driveType = driveType;
  }

  /**
   * Get water depth.
   *
   * @return water depth in meters
   */
  public double getWaterDepth() {
    return waterDepth;
  }

  /**
   * Set water depth.
   *
   * @param waterDepth water depth in meters
   */
  public void setWaterDepth(double waterDepth) {
    this.waterDepth = waterDepth;
  }

  /**
   * Get the inlet pressure that ratio and differential pressure refer to.
   *
   * @return pressure of the inlet stream in bara, or the design inlet pressure when no stream is connected
   */
  private double getReferenceInletPressure() {
    return inStream == null ? designInletPressure : inStream.getPressure();
  }

  /**
   * Get the outlet pressure that follows from the pressure setting given last and the present inlet pressure.
   *
   * @return outlet pressure in bara
   */
  @Override
  public double getOutletPressure() {
    if (pressureSpecification == PressureSpecification.PRESSURE_RATIO) {
      return getReferenceInletPressure() * pressureRatio;
    }
    if (pressureSpecification == PressureSpecification.DIFFERENTIAL_PRESSURE) {
      return getReferenceInletPressure() + differentialPressure;
    }
    return outletPressure;
  }

  /**
   * Set outlet pressure. It replaces an earlier pressure ratio or differential pressure.
   *
   * @param outletPressure outlet pressure in bara
   */
  @Override
  public void setOutletPressure(double outletPressure) {
    this.outletPressure = outletPressure;
    pressureSpecification = PressureSpecification.OUTLET_PRESSURE;
    powerIsCurrent = false;
  }

  /**
   * Set outlet pressure. It replaces an earlier pressure ratio or differential pressure.
   *
   * @param pressure outlet pressure in the given unit
   * @param unit pressure unit, for example "bara", "barg" or "psia"
   */
  @Override
  public void setOutletPressure(double pressure, String unit) {
    setOutletPressure(new PressureUnit(pressure, unit).getValue("bara"));
  }

  /**
   * Get the pressure ratio that follows from the pressure setting given last and the present inlet pressure.
   *
   * @return outlet pressure divided by inlet pressure
   */
  public double getPressureRatio() {
    return pressureSpecification == PressureSpecification.PRESSURE_RATIO ? pressureRatio
        : getOutletPressure() / getReferenceInletPressure();
  }

  /**
   * Set pressure ratio. It replaces an earlier outlet pressure or differential pressure.
   *
   * @param pressureRatio outlet pressure divided by inlet pressure
   */
  public void setPressureRatio(double pressureRatio) {
    this.pressureRatio = pressureRatio;
    pressureSpecification = PressureSpecification.PRESSURE_RATIO;
    powerIsCurrent = false;
  }

  /**
   * Get the differential pressure that follows from the pressure setting given last and the present inlet pressure.
   *
   * @return outlet pressure minus inlet pressure in bar
   */
  public double getDifferentialPressure() {
    return pressureSpecification == PressureSpecification.DIFFERENTIAL_PRESSURE ? differentialPressure
        : getOutletPressure() - getReferenceInletPressure();
  }

  /**
   * Set differential pressure. It replaces an earlier outlet pressure or pressure ratio.
   *
   * @param differentialPressure differential pressure in bar
   */
  public void setDifferentialPressure(double differentialPressure) {
    this.differentialPressure = differentialPressure;
    pressureSpecification = PressureSpecification.DIFFERENTIAL_PRESSURE;
    powerIsCurrent = false;
  }

  /**
   * Get design flow rate.
   *
   * @return flow rate in m³/h
   */
  public double getDesignFlowRate() {
    return designFlowRate;
  }

  /**
   * Set design flow rate.
   *
   * @param designFlowRate flow rate in m³/h
   */
  public void setDesignFlowRate(double designFlowRate) {
    this.designFlowRate = designFlowRate;
  }

  /**
   * Get design GVF.
   *
   * @return gas volume fraction
   */
  public double getDesignGVF() {
    return designGVF;
  }

  /**
   * Set design GVF.
   *
   * @param designGVF gas volume fraction (0-1)
   */
  public void setDesignGVF(double designGVF) {
    this.designGVF = designGVF;
  }

  /**
   * Get speed.
   *
   * @return speed in RPM
   */
  public double getSpeedRPM() {
    return speedRPM;
  }

  /**
   * Set speed.
   *
   * @param speedRPM speed in RPM
   */
  public void setSpeedRPM(double speedRPM) {
    this.speedRPM = speedRPM;
  }

  /**
   * Get power rating.
   *
   * @return power rating in MW
   */
  public double getPowerRatingMW() {
    return powerRatingMW;
  }

  /**
   * Set power rating.
   *
   * @param powerRatingMW power rating in MW
   */
  public void setPowerRatingMW(double powerRatingMW) {
    this.powerRatingMW = powerRatingMW;
  }

  /**
   * Get efficiency.
   *
   * @return efficiency (0-1)
   */
  public double getEfficiency() {
    return efficiency;
  }

  /**
   * Set efficiency.
   *
   * @param efficiency efficiency (0-1)
   */
  public void setEfficiency(double efficiency) {
    this.efficiency = efficiency;
    powerIsCurrent = false;
  }

  /**
   * Get design temperature.
   *
   * @return design temperature in Celsius
   */
  public double getDesignTemperature() {
    return designTemperature;
  }

  /**
   * Set design temperature.
   *
   * @param designTemperature design temperature in Celsius
   */
  public void setDesignTemperature(double designTemperature) {
    this.designTemperature = designTemperature;
  }

  /**
   * Get module dry weight.
   *
   * @return dry weight in tonnes
   */
  public double getModuleDryWeight() {
    return moduleDryWeight;
  }

  /**
   * Set module dry weight.
   *
   * @param moduleDryWeight dry weight in tonnes
   */
  public void setModuleDryWeight(double moduleDryWeight) {
    this.moduleDryWeight = moduleDryWeight;
  }

  /**
   * Get design life.
   *
   * @return design life in years
   */
  public int getDesignLifeYears() {
    return designLifeYears;
  }

  /**
   * Set design life.
   *
   * @param designLifeYears design life in years
   */
  public void setDesignLifeYears(int designLifeYears) {
    this.designLifeYears = designLifeYears;
  }

  /**
   * Check if retrievable.
   *
   * @return true if retrievable
   */
  public boolean isRetrievable() {
    return retrievable;
  }

  /**
   * Set whether retrievable.
   *
   * @param retrievable true for retrievable design
   */
  public void setRetrievable(boolean retrievable) {
    this.retrievable = retrievable;
  }

  /**
   * Get number of stages.
   *
   * @return number of stages
   */
  public int getNumberOfStages() {
    return numberOfStages;
  }

  /**
   * Set number of stages.
   *
   * @param numberOfStages number of stages
   */
  public void setNumberOfStages(int numberOfStages) {
    this.numberOfStages = numberOfStages;
  }

  /**
   * Get operating voltage.
   *
   * @return operating voltage in V
   */
  public double getOperatingVoltage() {
    return operatingVoltage;
  }

  /**
   * Set operating voltage.
   *
   * @param operatingVoltage operating voltage in V
   */
  public void setOperatingVoltage(double operatingVoltage) {
    this.operatingVoltage = operatingVoltage;
  }

  /**
   * Get inlet connection size.
   *
   * @return inlet connection size in inches
   */
  public double getInletConnectionInches() {
    return inletConnectionInches;
  }

  /**
   * Set inlet connection size.
   *
   * @param inletConnectionInches inlet connection size in inches
   */
  public void setInletConnectionInches(double inletConnectionInches) {
    this.inletConnectionInches = inletConnectionInches;
  }

  /**
   * Get outlet connection size.
   *
   * @return outlet connection size in inches
   */
  public double getOutletConnectionInches() {
    return outletConnectionInches;
  }

  /**
   * Set outlet connection size.
   *
   * @param outletConnectionInches outlet connection size in inches
   */
  public void setOutletConnectionInches(double outletConnectionInches) {
    this.outletConnectionInches = outletConnectionInches;
  }

  /**
   * Get MTBF.
   *
   * @return MTBF in hours
   */
  public double getMtbfHours() {
    return mtbfHours;
  }

  /**
   * Set MTBF.
   *
   * @param mtbfHours MTBF in hours
   */
  public void setMtbfHours(double mtbfHours) {
    this.mtbfHours = mtbfHours;
  }

  /**
   * Check if has redundant motor.
   *
   * @return true if has redundant motor
   */
  public boolean hasRedundantMotor() {
    return redundantMotor;
  }

  /**
   * Set whether has redundant motor.
   *
   * @param redundantMotor true for redundant motor
   */
  public void setRedundantMotor(boolean redundantMotor) {
    this.redundantMotor = redundantMotor;
  }

  /**
   * Get design inlet pressure.
   *
   * @return design inlet pressure in bara
   */
  public double getDesignInletPressure() {
    return designInletPressure;
  }

  /**
   * Set design inlet pressure.
   *
   * @param designInletPressure design inlet pressure in bara
   */
  public void setDesignInletPressure(double designInletPressure) {
    this.designInletPressure = designInletPressure;
  }
}
