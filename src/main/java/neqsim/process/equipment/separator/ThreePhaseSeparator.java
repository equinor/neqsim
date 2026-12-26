package neqsim.process.equipment.separator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.util.monitor.SeparatorResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.tracer.AqueousTracerPartition;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * ThreePhaseSeparator class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ThreePhaseSeparator extends Separator {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ThreePhaseSeparator.class);
  private transient boolean warnedEfficiency;
  private transient boolean warnedCarryover;
  private transient boolean warnedCarryunder;

  /**
   * Stores the legacy efficiency without changing the three-phase split.
   *
   * @param efficiency separator efficiency
   */
  @Override
  public void setEfficiency(double efficiency) {
    super.setEfficiency(efficiency);
    if (!warnedEfficiency) {
      warnedEfficiency = true;
      warnStoredSetting("setEfficiency");
    }
  }

  /**
   * Stores the liquid carry-over fraction without changing the three-phase split.
   *
   * @param liquidCarryoverFraction liquid fraction
   */
  @Override
  public void setLiquidCarryoverFraction(double liquidCarryoverFraction) {
    super.setLiquidCarryoverFraction(liquidCarryoverFraction);
    if (!warnedCarryover) {
      warnedCarryover = true;
      warnStoredSetting("setLiquidCarryoverFraction");
    }
  }

  /**
   * Stores the gas carry-under fraction without changing the three-phase split.
   *
   * @param gasCarryunderFraction gas fraction
   */
  @Override
  public void setGasCarryunderFraction(double gasCarryunderFraction) {
    super.setGasCarryunderFraction(gasCarryunderFraction);
    if (!warnedCarryunder) {
      warnedCarryunder = true;
      warnStoredSetting("setGasCarryunderFraction");
    }
  }

  /**
   * Identifies the supported phase-transfer API.
   *
   * @param setter stored-only setter
   */
  private void warnStoredSetting(String setter) {
    logger.warn("{} does not change the ThreePhaseSeparator '{}' outlet split. Use setEntrainment(value, basis, "
        + "\"feed\", phaseFrom, phaseTo) for carry-over.", setter, getName());
  }

  StreamInterface waterOutStream = new Stream("waterOutStream", waterSystem);

  String specifiedStream = "feed";
  double gasInAqueous = 0.00;
  String gasInAqueousSpec = "mole";

  double gasInOil = 0.00;
  String gasInOilSpec = "mole";

  double oilInGas = 0.00;
  String oilInGasSpec = "mole";

  double oilInAqueous = 0.00;
  String oilInAqueousSpec = "mole";

  double aqueousInGas = 0.00;
  String aqueousInGasSpec = "mole";

  double aqueousInOil = 0.00;
  String aqueousInOilSpec = "mole";

  boolean useTempMultiPhaseCheck = false;

  /*
   * Run-skip cache. Transient so a deserialized or cloned separator always recalculates its outlets on the first run
   * instead of returning the stored (possibly modified) outlet states.
   */
  private transient volatile double lastEnthalpy;
  private transient double lastFlowRate;
  private transient double lastPressure;
  private transient double lastPressureDrop;

  /**
   * Water level height in meters (bottom of separator to water-oil interface).
   */
  private double waterLevel = 0.0;
  /** Oil level height in meters (bottom of separator to top of oil phase). */
  private double oilLevel = 0.0;

  /** Explicit initial oil volume in m3, or null for the legacy flow-proportional liquid allocation. */
  private Double initialOilVolumeM3;
  /** Explicit initial aqueous volume in m3, selected together with the oil volume. */
  private Double initialAqueousVolumeM3;

  /** Gas outlet valve flow fraction (0.0 = fully closed, 1.0 = fully open). */
  private double gasOutletFlowFraction = 1.0;
  /** Oil outlet valve flow fraction (0.0 = fully closed, 1.0 = fully open). */
  private double oilOutletFlowFraction = 1.0;
  /** Water outlet valve flow fraction (0.0 = fully closed, 1.0 = fully open). */
  private double waterOutletFlowFraction = 1.0;

  /** Last known gas outlet valve capacity [kg/hr], retained while the gas phase is absent. */
  private double gasOutletCapacity = 0.0;
  /** Last known oil outlet valve capacity [kg/hr], retained while the oil phase is absent. */
  private double oilOutletCapacity = 0.0;
  /** Last known water outlet valve capacity [kg/hr], retained while the aqueous phase is absent. */
  private double waterOutletCapacity = 0.0;

  /**
   * Constructor for ThreePhaseSeparator.
   *
   * @param name name of separator
   */
  public ThreePhaseSeparator(String name) {
    super(name);
  }

  /**
   * Constructor for ThreePhaseSeparator.
   *
   * @param name a {@link java.lang.String} object
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public ThreePhaseSeparator(String name, StreamInterface inletStream) {
    super(name, inletStream);
  }

  /**
   * Sets a simple entrainment (carry-over) fraction describing imperfect three-phase separation, i.e. the separation
   * efficiency of the vessel. A fraction of the {@code phaseFrom} phase is carried over into the {@code phaseTo} phase
   * when the separator is run, instead of leaving in its own product stream. Calling this method repeatedly with
   * different phase pairs accumulates independent entrainment paths; the fractions are applied during {@link #run()}.
   *
   * <p>
   * The meaning of {@code val} depends on {@code specifiedStream}:
   * </p>
   * <ul>
   * <li><b>"feed"</b> — {@code val} is the fraction of the {@code phaseFrom} phase <i>in the feed</i> that is carried
   * over to {@code phaseTo} (e.g. {@code val = 0.01} carries 1&nbsp;% of the inlet phase over).</li>
   * <li><b>"product"</b> — {@code val} is the carry-over expressed relative to the receiving (<i>product</i>)
   * {@code phaseTo} stream (e.g. {@code val = 0.01} means the carried-over amount equals 1&nbsp;% of the
   * {@code phaseTo} product). The transferred amount is clamped to what is available in the {@code phaseFrom} phase:
   * {@code val <= 0} transfers nothing and {@code val >= 1} transfers the entire {@code phaseFrom} phase.</li>
   * </ul>
   *
   * <p>
   * All six three-phase carry-over directions are supported: {@code gas&rarr;aqueous}, {@code gas&rarr;oil},
   * {@code oil&rarr;aqueous}, {@code oil&rarr;gas}, {@code aqueous&rarr;gas} and {@code aqueous&rarr;oil}. Phase pairs
   * other than these are silently ignored.
   * </p>
   *
   * @param val the entrainment fraction (typically in the range {@code 0.0}–{@code 1.0}); interpreted against the feed
   * or the product stream according to {@code specifiedStream}
   * @param specType the basis used to quantify {@code val}: {@code "mole"}, {@code "mass"} or {@code "volume"}
   * @param specifiedStream the reference stream for {@code val}: {@code "feed"} or {@code "product"}
   * @param phaseFrom the phase the entrained material originates from: {@code "gas"}, {@code "oil"} or
   * {@code "aqueous"}
   * @param phaseTo the phase the entrained material is carried over into: {@code "gas"}, {@code "oil"} or
   * {@code "aqueous"}
   */
  @Override
  public void setEntrainment(double val, String specType, String specifiedStream, String phaseFrom, String phaseTo) {
    boolean changed;
    if (phaseFrom.equals("gas") && phaseTo.equals("aqueous")) {
      changed = val != gasInAqueous || !Objects.equals(specType, gasInAqueousSpec);
      gasInAqueous = val;
      gasInAqueousSpec = specType;
    } else if (phaseFrom.equals("gas") && phaseTo.equals("oil")) {
      changed = val != gasInOil || !Objects.equals(specType, gasInOilSpec);
      gasInOil = val;
      gasInOilSpec = specType;
    } else if (phaseFrom.equals("oil") && phaseTo.equals("aqueous")) {
      changed = val != oilInAqueous || !Objects.equals(specType, oilInAqueousSpec);
      oilInAqueous = val;
      oilInAqueousSpec = specType;
    } else if (phaseFrom.equals("oil") && phaseTo.equals("gas")) {
      changed = val != oilInGas || !Objects.equals(specType, oilInGasSpec);
      oilInGas = val;
      oilInGasSpec = specType;
    } else if (phaseFrom.equals("aqueous") && phaseTo.equals("gas")) {
      changed = val != aqueousInGas || !Objects.equals(specType, aqueousInGasSpec);
      aqueousInGas = val;
      aqueousInGasSpec = specType;
    } else if (phaseFrom.equals("aqueous") && phaseTo.equals("oil")) {
      changed = val != aqueousInOil || !Objects.equals(specType, aqueousInOilSpec);
      aqueousInOil = val;
      aqueousInOilSpec = specType;
    } else {
      return;
    }
    // A transfer can change the split at constant feed. Reapplying the same settings, as a
    // subsea station does on every run, must not force a new vessel flash.
    if (changed || !Objects.equals(this.specifiedStream, specifiedStream)) {
      invalidateRunCache();
    }
    this.specifiedStream = specifiedStream;
  }

  /**
   * Updates all six entrainment fractions from the detailed performance calculator for three-phase separation. Called
   * during {@code run()} when detailed entrainment is enabled.
   */
  private void updateThreePhaseEntrainment() {
    thermoSystem2.initPhysicalProperties();

    double gasDensity = 0.0;
    double gasViscosity = 0.0;
    double oilDensityVal = 0.0;
    double oilViscosityVal = 0.0;
    double waterDensityVal = 0.0;
    double waterViscosityVal = 0.0;

    if (thermoSystem2.hasPhaseType("gas")) {
      gasDensity = thermoSystem2.getPhase("gas").getPhysicalProperties().getDensity();
      gasViscosity = thermoSystem2.getPhase("gas").getPhysicalProperties().getViscosity();
    }
    if (thermoSystem2.hasPhaseType("oil")) {
      oilDensityVal = thermoSystem2.getPhase("oil").getPhysicalProperties().getDensity();
      oilViscosityVal = thermoSystem2.getPhase("oil").getPhysicalProperties().getViscosity();
    }
    if (thermoSystem2.hasPhaseType("aqueous")) {
      waterDensityVal = thermoSystem2.getPhase("aqueous").getPhysicalProperties().getDensity();
      waterViscosityVal = thermoSystem2.getPhase("aqueous").getPhysicalProperties().getViscosity();
    }

    double gasVelocity = 0.0;
    if (gasDensity > 0) {
      gasVelocity = getGasSuperficialVelocity();
    }

    double liquidLevelFrac = liquidLevel / getInternalDiameter();
    if (liquidLevelFrac < 0.0) {
      liquidLevelFrac = 0.0;
    }
    if (liquidLevelFrac > 1.0) {
      liquidLevelFrac = 1.0;
    }

    neqsim.process.equipment.separator.entrainment.SeparatorPerformanceCalculator calc = getPerformanceCalculator();

    // Compute actual oil volume fraction from phase volumetric flow (n * V_m) for
    // three-phase geometry in the performance calculator.
    double oilVolFlow = 0.0;
    double waterVolFlow = 0.0;
    if (thermoSystem2.hasPhaseType("oil")) {
      int oilPhaseIdx = thermoSystem2.getPhaseIndex("oil");
      oilVolFlow = thermoSystem2.getPhase(oilPhaseIdx).getNumberOfMolesInPhase()
          * thermoSystem2.getPhase(oilPhaseIdx).getMolarVolume();
    }
    if (thermoSystem2.hasPhaseType("aqueous")) {
      int aqPhaseIdx = thermoSystem2.getPhaseIndex("aqueous");
      waterVolFlow = thermoSystem2.getPhase(aqPhaseIdx).getNumberOfMolesInPhase()
          * thermoSystem2.getPhase(aqPhaseIdx).getMolarVolume();
    }
    double totalLiqVol = oilVolFlow + waterVolFlow;
    if (totalLiqVol > 1e-30) {
      calc.setOilVolumeFraction(oilVolFlow / totalLiqVol);
    }

    calc.calculate(gasDensity, oilDensityVal, waterDensityVal, gasViscosity, oilViscosityVal, waterViscosityVal,
        gasVelocity, getInternalDiameter(), getSeparatorLength(), getOrientation(), liquidLevelFrac);

    // Update the six entrainment paths with calculated values
    if (calc.getOilInGasFraction() > 0) {
      oilInGas = calc.getOilInGasFraction();
      oilInGasSpec = "volume";
    }
    if (calc.getWaterInGasFraction() > 0) {
      aqueousInGas = calc.getWaterInGasFraction();
      aqueousInGasSpec = "volume";
    }
    if (calc.getGasInOilFraction() > 0) {
      gasInOil = calc.getGasInOilFraction();
      gasInOilSpec = "volume";
    }
    if (calc.getGasInWaterFraction() > 0) {
      gasInAqueous = calc.getGasInWaterFraction();
      gasInAqueousSpec = "volume";
    }
    if (calc.getOilInWaterFraction() > 0) {
      oilInAqueous = calc.getOilInWaterFraction();
      oilInAqueousSpec = "volume";
    }
    if (calc.getWaterInOilFraction() > 0) {
      aqueousInOil = calc.getWaterInOilFraction();
      aqueousInOilSpec = "volume";
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setInletStream(StreamInterface inletStream) {
    super.setInletStream(inletStream);
    if (waterOutStream != null && waterOutStream.getFluid() != null) {
      return;
    }

    // Name-only construction creates a placeholder that downstream equipment can already reference.
    SystemInterface seed = inletStream.getFluid().clone();
    waterSystem = seed.getTotalNumberOfMoles() == 0.0 ? seed : seed.phaseToSystem(seed.getPhases()[1]);
    if (waterOutStream == null) {
      waterOutStream = new Stream("waterOutStream", waterSystem);
    } else {
      waterOutStream.setThermoSystem(waterSystem);
    }
  }

  /**
   * Getter for the field <code>waterOutStream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getWaterOutStream() {
    return waterOutStream;
  }

  /**
   * Returns the oil product. A dry feed can yield two distinct oil phases in this stream.
   *
   * @return the oil outlet stream
   */
  public StreamInterface getOilOutStream() {
    return liquidOutStream;
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> outlets = new ArrayList<StreamInterface>(3);
    if (gasOutStream != null) {
      outlets.add(gasOutStream);
    }
    if (liquidOutStream != null) {
      outlets.add(liquidOutStream);
    }
    if (waterOutStream != null) {
      outlets.add(waterOutStream);
    }
    return Collections.unmodifiableList(outlets);
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, Map<String, Object>> getEquipmentState(String temperatureUnit, String pressureUnit,
      String flowUnit) {
    Map<String, Map<String, Object>> state = new LinkedHashMap<String, Map<String, Object>>();
    if (gasOutStream != null) {
      state.put("gas flow", ProcessEquipmentInterface.createStateEntry(gasOutStream.getFlowRate(flowUnit), flowUnit));
    }
    if (liquidOutStream != null) {
      state.put("oil flow",
          ProcessEquipmentInterface.createStateEntry(liquidOutStream.getFlowRate(flowUnit), flowUnit));
    }
    if (waterOutStream != null) {
      state.put("water flow",
          ProcessEquipmentInterface.createStateEntry(waterOutStream.getFlowRate(flowUnit), flowUnit));
    }
    if (gasOutStream != null) {
      state.put("pressure",
          ProcessEquipmentInterface.createStateEntry(gasOutStream.getPressure(pressureUnit), pressureUnit));
      state.put("temperature",
          ProcessEquipmentInterface.createStateEntry(gasOutStream.getTemperature(temperatureUnit), temperatureUnit));
    }
    return state;
  }

  /**
   * Select independent initial oil and aqueous inventories using their equilibrium phase volumes.
   *
   * <p>
   * Configure the vessel geometry and solve its steady feed before initializing dynamics. The sum must leave the
   * existing minimum gas space. This selects initial inventories, not fixed phase levels: subsequent component and
   * energy balances still use the global equilibrium VU flash. Finite-rate interphase transfer is not introduced.
   * </p>
   *
   * @param oilVolumeM3 initial oil volume in cubic meters, including zero for an empty oil pad
   * @param aqueousVolumeM3 initial aqueous volume in cubic meters, including zero for an empty water pad
   * @throws IllegalArgumentException if a volume or their sum is nonfinite or negative
   * @throws IllegalStateException if transient inventory has already been initialized
   */
  public void setInitialLiquidPhaseVolumes(double oilVolumeM3, double aqueousVolumeM3) {
    requireUninitializedPhaseVolumes();
    if (!Double.isFinite(oilVolumeM3) || oilVolumeM3 < 0.0 || !Double.isFinite(aqueousVolumeM3) || aqueousVolumeM3 < 0.0
        || !Double.isFinite(oilVolumeM3 + aqueousVolumeM3)) {
      throw new IllegalArgumentException("Initial oil and aqueous volumes must be finite and nonnegative");
    }
    initialOilVolumeM3 = oilVolumeM3;
    initialAqueousVolumeM3 = aqueousVolumeM3;
  }

  /**
   * Restore the default common-liquid-residence-time allocation before transient initialization.
   *
   * @throws IllegalStateException if transient inventory has already been initialized
   */
  public void clearInitialLiquidPhaseVolumes() {
    requireUninitializedPhaseVolumes();
    initialOilVolumeM3 = null;
    initialAqueousVolumeM3 = null;
  }

  /**
   * Read the explicitly selected initial oil volume.
   *
   * @return oil volume in m3, or null when the default allocation is selected
   */
  public Double getInitialOilVolumeM3() {
    return initialOilVolumeM3;
  }

  /**
   * Read the explicitly selected initial aqueous volume.
   *
   * @return aqueous volume in m3, or null when the default allocation is selected
   */
  public Double getInitialAqueousVolumeM3() {
    return initialAqueousVolumeM3;
  }

  /** Reject an implicit inventory replacement during an existing transient trajectory. */
  private void requireUninitializedPhaseVolumes() {
    if (isInitTransient) {
      throw new IllegalStateException("Select initial phase volumes before transient initialization");
    }
  }

  /**
   * Set the water level (height from bottom of separator to water-oil interface).
   *
   * @param level water level in meters
   */
  public void setWaterLevel(double level) {
    this.waterLevel = Math.max(0.0, level);
    updateLiquidLevelFromWaterAndOil();
  }

  /**
   * Get the water level (height from bottom of separator to water-oil interface).
   *
   * @return water level in meters
   */
  public double getWaterLevel() {
    return waterLevel;
  }

  /**
   * Set the oil level (height from bottom of separator to top of oil phase).
   *
   * @param level oil level in meters
   */
  public void setOilLevel(double level) {
    this.oilLevel = Math.max(0.0, level);
    updateLiquidLevelFromWaterAndOil();
  }

  /**
   * Get the oil level (height from bottom of separator to top of oil phase).
   *
   * @return oil level in meters
   */
  public double getOilLevel() {
    return oilLevel;
  }

  /**
   * Get the oil phase thickness (oil level minus water level).
   *
   * @return oil thickness in meters
   */
  public double getOilThickness() {
    return Math.max(0.0, oilLevel - waterLevel);
  }

  /**
   * Set the gas outlet valve flow fraction (simulates valve position).
   *
   * @param fraction flow fraction (0.0 = fully closed, 1.0 = fully open)
   */
  public void setGasOutletFlowFraction(double fraction) {
    this.gasOutletFlowFraction = Math.max(0.0, Math.min(1.0, fraction));
  }

  /**
   * Get the gas outlet valve flow fraction.
   *
   * @return flow fraction (0.0 = fully closed, 1.0 = fully open)
   */
  public double getGasOutletFlowFraction() {
    return gasOutletFlowFraction;
  }

  /**
   * Set the oil outlet valve flow fraction (simulates valve position).
   *
   * @param fraction flow fraction (0.0 = fully closed, 1.0 = fully open)
   */
  public void setOilOutletFlowFraction(double fraction) {
    this.oilOutletFlowFraction = Math.max(0.0, Math.min(1.0, fraction));
  }

  /**
   * Get the oil outlet valve flow fraction.
   *
   * @return flow fraction (0.0 = fully closed, 1.0 = fully open)
   */
  public double getOilOutletFlowFraction() {
    return oilOutletFlowFraction;
  }

  /**
   * Set the water outlet valve flow fraction (simulates valve position).
   *
   * @param fraction flow fraction (0.0 = fully closed, 1.0 = fully open)
   */
  public void setWaterOutletFlowFraction(double fraction) {
    this.waterOutletFlowFraction = Math.max(0.0, Math.min(1.0, fraction));
  }

  /**
   * Get the water outlet valve flow fraction.
   *
   * @return flow fraction (0.0 = fully closed, 1.0 = fully open)
   */
  public double getWaterOutletFlowFraction() {
    return waterOutletFlowFraction;
  }

  /**
   * Updates the parent class liquidLevel based on water and oil levels.
   */
  private void updateLiquidLevelFromWaterAndOil() {
    // Total liquid level is the oil level (which includes water below it)
    liquidLevel = oilLevel;
    liquidVolume = calcLiquidVolume();
  }

  /**
   * Updates water and oil levels from phase volumes in the thermodynamic system.
   */
  private void updateWaterAndOilLevelsFromPhases() {
    if (thermoSystem == null) {
      return;
    }

    thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);

    double waterVolume = 0.0;
    double oilVolume = 0.0;

    if (thermoSystem.hasPhaseType("aqueous")) {
      waterVolume = thermoSystem.getPhase("aqueous").getVolume("m3");
    }
    if (thermoSystem.hasPhaseType("oil")) {
      oilVolume = thermoSystem.getPhase("oil").getVolume("m3");
    }

    // For horizontal separator
    if ("horizontal".equalsIgnoreCase(getOrientation())) {
      waterLevel = levelFromVolume(waterVolume);
      oilLevel = levelFromVolume(waterVolume + oilVolume);
    } else if ("vertical".equalsIgnoreCase(getOrientation())) {
      // For vertical separator, levels are simply heights
      double crossArea = Math.PI * Math.pow(getInternalDiameter() / 2.0, 2);
      if (crossArea > 0) {
        waterLevel = waterVolume / crossArea;
        oilLevel = (waterVolume + oilVolume) / crossArea;
      }
    }

    liquidLevel = oilLevel;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (!getCalculateSteadyState()) {
      requireNoTransientAqueousTracers();
    }
    inletStreamMixer.run(id);
    double enthalpy = inletStreamMixer.getOutletStream().getFluid().getEnthalpy();
    double flow = inletStreamMixer.getOutletStream().getFlowRate("kg/hr");
    double pres = inletStreamMixer.getOutletStream().getPressure();
    if (Math.abs((lastEnthalpy - enthalpy) / enthalpy) < 1e-6 && Math.abs((lastFlowRate - flow) / flow) < 1e-6
        && Math.abs((lastPressure - pres) / pres) < 1e-6 && lastPressureDrop == getPressureDrop()
        && sameAqueousTracerFeed()) {
      setCalculationIdentifier(id);
      return;
    }
    invalidateRunCache();
    lastAqueousTracerBalance = null;
    lastAqueousTracerState = null;
    thermoSystem2 = inletStreamMixer.getOutletStream().getThermoSystem().clone();

    // Apply the vessel pressure drop before flashing so all three product phases
    // leave at (inlet pressure - pressureDrop), matching the base Separator.
    if (Math.abs(getPressureDrop()) > 1e-6) {
      thermoSystem2.setPressure(thermoSystem2.getPressure() - getPressureDrop());
    }

    useTempMultiPhaseCheck = !thermoSystem2.doMultiPhaseCheck();
    if (useTempMultiPhaseCheck) {
      thermoSystem2.setMultiPhaseCheck(true);
    }

    ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem2);

    // Handle heat input for steady-state operations
    if (isSetHeatInput() && getHeatInput() != 0.0) {
      // Add heat input to the system enthalpy
      double currentEnthalpy = thermoSystem2.getEnthalpy(); // Default unit is J
      double newEnthalpy = currentEnthalpy + getHeatInput(); // getHeatInput() is in watts (J/s) -
      // for steady state we add directly

      // Perform HP flash (enthalpy-pressure flash) with heat input
      thermoOps.PHflash(newEnthalpy, 0); // Second parameter is typically 0
    } else {
      thermoOps.TPflashForModel();
    }

    if (useTempMultiPhaseCheck) {
      thermoSystem2.setMultiPhaseCheck(false);
    }
    separateFreeMercury();
    AqueousTracerPartition tracerPartition = AqueousTracerPartition.capture(thermoSystem2);

    // If detailed entrainment model is enabled, compute from droplet physics
    if (isDetailedEntrainmentCalculation() && getPerformanceCalculator() != null
        && thermoSystem2.getNumberOfPhases() >= 2) {
      updateThreePhaseEntrainment();
    }

    // Entrainment redistributes material between existing phases without changing the active
    // phase map. Reuse the presence checks for extraction and reflash only receiving products.
    boolean hasGas = thermoSystem2.hasPhaseType(PhaseType.GAS);
    boolean hasOil = thermoSystem2.hasPhaseType(PhaseType.OIL);
    boolean hasAqueous = thermoSystem2.hasPhaseType(PhaseType.AQUEOUS);
    transferEntrainment(tracerPartition, gasInAqueous, gasInAqueousSpec, "gas", "aqueous");
    transferEntrainment(tracerPartition, gasInOil, gasInOilSpec, "gas", "oil");
    transferEntrainment(tracerPartition, oilInAqueous, oilInAqueousSpec, "oil", "aqueous");
    transferEntrainment(tracerPartition, oilInGas, oilInGasSpec, "oil", "gas");
    transferEntrainment(tracerPartition, aqueousInGas, aqueousInGasSpec, "aqueous", "gas");
    transferEntrainment(tracerPartition, aqueousInOil, aqueousInOilSpec, "aqueous", "oil");

    if (tracerPartition != null) {
      tracerPartition.prepareProductExtraction();
    }
    if (hasGas) {
      gasOutStream.setThermoSystemFromPhase(thermoSystem2, "gas");
    } else {
      // No gas phase - set empty system with very low flow
      SystemInterface emptyGasSystem = thermoSystem2.getEmptySystemClone();
      emptyGasSystem.setTotalFlowRate(1e-20, "kg/hr");
      emptyGasSystem.init(0);
      gasOutStream.setThermoSystem(emptyGasSystem);
    }

    if (hasOil) {
      // A dry CO2-rich feed can split into two OIL phases. The liquid selector retains both by
      // index, whereas a name lookup selects only the first. Keep free water on its own outlet.
      liquidOutStream.setThermoSystemFromPhase(thermoSystem2, hasAqueous ? "oil" : "liquid");
    } else {
      // No oil phase - set empty system with very low flow
      SystemInterface emptyOilSystem = thermoSystem2.getEmptySystemClone();
      emptyOilSystem.setTotalFlowRate(1e-20, "kg/hr");
      emptyOilSystem.init(0);
      liquidOutStream.setThermoSystem(emptyOilSystem);
    }

    if (hasAqueous) {
      waterOutStream.setThermoSystemFromPhase(thermoSystem2, "aqueous");
    } else {
      // No aqueous phase - set empty system with very low flow
      SystemInterface emptyAqueousSystem = thermoSystem2.getEmptySystemClone();
      emptyAqueousSystem.setTotalFlowRate(1e-20, "kg/hr");
      emptyAqueousSystem.init(0);
      waterOutStream.setThermoSystem(emptyAqueousSystem);
    }
    if (tracerPartition != null) {
      tracerPartition.assign(gasOutStream.getFluid(), "gas");
      tracerPartition.assign(liquidOutStream.getFluid(), hasAqueous ? "oil" : "liquid");
      tracerPartition.assign(waterOutStream.getFluid(), "aqueous");
      tracerPartition.restoreSourceState();
    }
    boolean mixture = thermoSystem2.getNumberOfComponents() > 1;
    if (hasGas && mixture && ((hasOil && oilInGas > 0.0) || (hasAqueous && aqueousInGas > 0.0))) {
      gasOutStream.run(id);
    } else {
      finalizePhaseOutlet(gasOutStream, id);
    }
    if (hasOil && mixture && ((hasGas && gasInOil > 0.0) || (hasAqueous && aqueousInOil > 0.0))) {
      liquidOutStream.run(id);
    } else {
      finalizePhaseOutlet(liquidOutStream, id);
    }
    if (hasAqueous && mixture) {
      waterOutStream.run(id);
    } else {
      finalizePhaseOutlet(waterOutStream, id);
    }
    lastAqueousTracerBalance = tracerPartition == null ? null
        : tracerPartition.snapshot(new String[] {"gas", "oil", "water"},
            new String[] {"gas", hasAqueous ? "oil" : "liquid", "aqueous"},
            new SystemInterface[] {gasOutStream.getFluid(), liquidOutStream.getFluid(), waterOutStream.getFluid()});
    lastEnthalpy = enthalpy;
    lastFlowRate = flow;
    lastPressure = pres;
    lastPressureDrop = getPressureDrop();
    lastAqueousTracerState = inletStreamMixer.getOutletStream().getFluid().getAqueousTracerState();
    if (getCalculateSteadyState()) {
      thermoSystem = thermoSystem2;
    } else {
      initializeTransientCalculation();
    }
    setCalculationIdentifier(id);
  }

  /**
   * Skips the system's phase lookups for inactive entrainment paths, including all six by default.
   *
   * @param tracerPartition native passive transport captured before entrainment, or null
   * @param fraction specified entrainment fraction
   * @param basis mole, mass or volume basis
   * @param from donor phase
   * @param to receiving phase
   */
  private void transferEntrainment(AqueousTracerPartition tracerPartition, double fraction, String basis, String from,
      String to) {
    if (fraction > 0.0) {
      AqueousTracerPartition.transfer(thermoSystem2, tracerPartition, fraction, basis, specifiedStream, from, to);
    }
  }

  /**
   * Initializes three-phase separator for transient calculations.
   */
  @Override
  public void initializeTransientCalculation() {
    requireNoTransientAqueousTracers();
    TransientState initializationCheckpoint = initialOilVolumeM3 == null ? null : captureTransientStepState();
    try {
      SystemInterface phaseBasis = thermoSystem2;
      if (initialOilVolumeM3 != null) {
        // Product entrainment redistributes an outlet view. Initial vessel inventories require an equilibrium basis.
        phaseBasis = thermoSystem2.clone();
        new ThermodynamicOperations(phaseBasis).TPflashForModel();
        phaseBasis.init(3);
        phaseBasis.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
        validateInitialPhaseVolumes(phaseBasis);
        liquidVolume = initialOilVolumeM3 + initialAqueousVolumeM3;
      } else {
        liquidVolume = calcLiquidVolume();
      }
      enforceHeadspace();

      thermoSystem = phaseBasis.clone();
      thermoSystem.init(1);
      thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      phaseBasis.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      if (initialOilVolumeM3 != null) {
        // Add absolute inventories to avoid subtractive cancellation for an empty or very small pad.
        thermoSystem.setEmptyFluid();
      }

      // Total volume of all liquid phases (oil + aqueous) at throughput basis. Both liquid phases
      // must share the vessel liquid holdup (liquidVolume) in proportion to their volumetric flow,
      // otherwise each liquid phase would individually be scaled to the full holdup and the liquid
      // inventory would be double-counted.
      double liquidVolume2 = 0.0;
      for (int j = 0; j < phaseBasis.getNumberOfPhases(); j++) {
        if (!phaseBasis.getPhase(j).getPhaseTypeName().equals("gas")) {
          liquidVolume2 += phaseBasis.getPhase(j).getVolume("m3");
        }
      }
      for (int j = 0; j < thermoSystem.getNumberOfPhases(); j++) {
        double relFact = 1.0;
        String phase = thermoSystem.getPhase(j).getPhaseTypeName();
        if (initialOilVolumeM3 != null) {
          double targetVolume = "gas".equals(phase) ? gasVolume
              : "oil".equals(phase) ? initialOilVolumeM3 : initialAqueousVolumeM3;
          relFact = targetVolume == 0.0 ? 0.0 : targetVolume / phaseBasis.getPhase(j).getVolume("m3");
        } else if (phase.equals("gas")) {
          relFact = gasVolume / phaseBasis.getPhase(j).getVolume("m3");
        } else if (liquidVolume2 > 0.0) {
          relFact = liquidVolume / liquidVolume2;
        }
        for (int i = 0; i < thermoSystem.getPhase(j).getNumberOfComponents(); i++) {
          double phaseMoles = phaseBasis.getPhase(j).getComponent(i).getNumberOfMolesInPhase();
          thermoSystem.addComponent(i, (initialOilVolumeM3 == null ? relFact - 1.0 : relFact) * phaseMoles, j);
        }
      }
      ThermodynamicOperations ops = new ThermodynamicOperations(thermoSystem);
      if (thermoSystem.getNumberOfComponents() > 1) {
        ops.TPflashForModel();
      } else {
        thermoSystem.setBeta(getFeedStream().getFluid().getBeta());
      }
      thermoSystem.init(3);
      thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      if (thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous")) {
        double volumeLoc = 0.0;
        if (thermoSystem.hasPhaseType("oil")) {
          volumeLoc += thermoSystem.getPhase("oil").getVolume("m3");
        }
        if (thermoSystem.hasPhaseType("aqueous")) {
          volumeLoc += thermoSystem.getPhase("aqueous").getVolume("m3");
        }
        liquidLevel = levelFromVolume(volumeLoc);
        liquidVolume = calcLiquidVolume();
        updateWaterAndOilLevelsFromPhases();
      } else {
        liquidLevel = 0.0;
        liquidVolume = 0.0;
        waterLevel = 0.0;
        oilLevel = 0.0;
      }
      enforceHeadspace();
    } catch (Exception ex) {
      if (initializationCheckpoint != null) {
        try {
          restoreTransientStepState(initializationCheckpoint);
        } catch (RuntimeException rollbackFailure) {
          ex.addSuppressed(rollbackFailure);
        }
        throw new IllegalStateException("Explicit phase-volume initialization failed: " + ex.getMessage(), ex);
      }
      logger.error(ex.getMessage(), ex);
    }
    isInitTransient = true;
  }

  /**
   * Validate requested phase volumes against the current cylindrical geometry and equilibrium phase availability.
   *
   * @param phaseBasis local equilibrium clone of the solved throughput fluid
   * @throws IllegalStateException if the geometry, gas space or required phases are unavailable
   */
  private void validateInitialPhaseVolumes(SystemInterface phaseBasis) {
    double volume = getSeparatorVolume();
    double liquid = initialOilVolumeM3 + initialAqueousVolumeM3;
    if (!Double.isFinite(getInternalDiameter()) || getInternalDiameter() <= 0.0
        || !Double.isFinite(getSeparatorLength()) || getSeparatorLength() <= 0.0 || !Double.isFinite(volume)
        || volume <= 0.0 || liquid > volume - getMinGasVolume()) {
      throw new IllegalStateException("Initial liquid volumes exceed the vessel capacity with minimum gas space");
    }
    if (!"horizontal".equalsIgnoreCase(getOrientation()) && !"vertical".equalsIgnoreCase(getOrientation())) {
      throw new IllegalStateException("Explicit phase volumes require a horizontal or vertical cylindrical vessel");
    }
    if (!phaseBasis.hasPhaseType("gas") || initialOilVolumeM3 > 0.0 && !phaseBasis.hasPhaseType("oil")
        || initialAqueousVolumeM3 > 0.0 && !phaseBasis.hasPhaseType("aqueous")) {
      throw new IllegalStateException("The solved feed must contain gas and every requested nonempty liquid phase");
    }
    java.util.Set<String> phaseTypes = new java.util.HashSet<String>();
    for (int phase = 0; phase < phaseBasis.getNumberOfPhases(); phase++) {
      String type = phaseBasis.getPhase(phase).getPhaseTypeName();
      double phaseVolume = phaseBasis.getPhase(phase).getVolume("m3");
      if (!("gas".equals(type) || "oil".equals(type) || "aqueous".equals(type)) || !phaseTypes.add(type)
          || !Double.isFinite(phaseVolume) || phaseVolume <= 0.0) {
        throw new IllegalStateException("Initial phase volumes require one finite gas/oil/aqueous phase of each type");
      }
    }
  }

  /**
   * Updates all six entrainment fractions from the performance calculator using the live vessel state. This method is
   * the transient counterpart of {@link #updateThreePhaseEntrainment()} and reads fluid properties from
   * {@code thermoSystem} (post-VU-flash vessel inventory) instead of the steady-state {@code thermoSystem2}. Gas
   * velocity is estimated from the gas outlet stream throughput.
   */
  private void updateThreePhaseEntrainmentForTransient() {
    thermoSystem.initPhysicalProperties();

    double gasDensity = 0.0;
    double gasViscosity = 0.0;
    double oilDensityVal = 0.0;
    double oilViscosityVal = 0.0;
    double waterDensityVal = 0.0;
    double waterViscosityVal = 0.0;

    if (thermoSystem.hasPhaseType("gas")) {
      gasDensity = thermoSystem.getPhase("gas").getPhysicalProperties().getDensity();
      gasViscosity = thermoSystem.getPhase("gas").getPhysicalProperties().getViscosity();
    }
    if (thermoSystem.hasPhaseType("oil")) {
      oilDensityVal = thermoSystem.getPhase("oil").getPhysicalProperties().getDensity();
      oilViscosityVal = thermoSystem.getPhase("oil").getPhysicalProperties().getViscosity();
    }
    if (thermoSystem.hasPhaseType("aqueous")) {
      waterDensityVal = thermoSystem.getPhase("aqueous").getPhysicalProperties().getDensity();
      waterViscosityVal = thermoSystem.getPhase("aqueous").getPhysicalProperties().getViscosity();
    }

    // Estimate gas velocity from the outlet stream throughput (previous timestep).
    double gasVelocity = 0.0;
    if (gasDensity > 0 && gasOutStream != null) {
      try {
        double gasVolFlow = gasOutStream.getFluid().getFlowRate("m3/sec");
        double diameter = getInternalDiameter();
        double crossArea = Math.PI * diameter * diameter / 4.0;
        double liquidCrossArea = liquidArea(liquidLevel);
        double gasCrossArea;
        if (getOrientation().equals("horizontal")) {
          gasCrossArea = crossArea - liquidCrossArea;
        } else {
          gasCrossArea = crossArea;
        }
        if (gasCrossArea > 1e-10) {
          gasVelocity = gasVolFlow / gasCrossArea;
        }
      } catch (Exception ex) {
        gasVelocity = 0.0;
      }
    }

    double liquidLevelFrac = liquidLevel / getInternalDiameter();
    liquidLevelFrac = Math.max(0.0, Math.min(1.0, liquidLevelFrac));

    neqsim.process.equipment.separator.entrainment.SeparatorPerformanceCalculator calc = getPerformanceCalculator();

    // Compute oil volume fraction from vessel inventory phase volumes.
    double oilVolFlowVal = 0.0;
    double waterVolFlowVal = 0.0;
    if (thermoSystem.hasPhaseType("oil")) {
      int oilPhaseIdx = thermoSystem.getPhaseIndex("oil");
      oilVolFlowVal = thermoSystem.getPhase(oilPhaseIdx).getNumberOfMolesInPhase()
          * thermoSystem.getPhase(oilPhaseIdx).getMolarVolume();
    }
    if (thermoSystem.hasPhaseType("aqueous")) {
      int aqPhaseIdx = thermoSystem.getPhaseIndex("aqueous");
      waterVolFlowVal = thermoSystem.getPhase(aqPhaseIdx).getNumberOfMolesInPhase()
          * thermoSystem.getPhase(aqPhaseIdx).getMolarVolume();
    }
    double totalLiqVol = oilVolFlowVal + waterVolFlowVal;
    if (totalLiqVol > 1e-30) {
      calc.setOilVolumeFraction(oilVolFlowVal / totalLiqVol);
    }

    calc.calculate(gasDensity, oilDensityVal, waterDensityVal, gasViscosity, oilViscosityVal, waterViscosityVal,
        gasVelocity, getInternalDiameter(), getSeparatorLength(), getOrientation(), liquidLevelFrac);

    if (calc.getOilInGasFraction() > 0) {
      oilInGas = calc.getOilInGasFraction();
      oilInGasSpec = "volume";
    }
    if (calc.getWaterInGasFraction() > 0) {
      aqueousInGas = calc.getWaterInGasFraction();
      aqueousInGasSpec = "volume";
    }
    if (calc.getGasInOilFraction() > 0) {
      gasInOil = calc.getGasInOilFraction();
      gasInOilSpec = "volume";
    }
    if (calc.getGasInWaterFraction() > 0) {
      gasInAqueous = calc.getGasInWaterFraction();
      gasInAqueousSpec = "volume";
    }
    if (calc.getOilInWaterFraction() > 0) {
      oilInAqueous = calc.getOilInWaterFraction();
      oilInAqueousSpec = "volume";
    }
    if (calc.getWaterInOilFraction() > 0) {
      aqueousInOil = calc.getWaterInOilFraction();
      aqueousInOilSpec = "volume";
    }
  }

  /**
   * Refreshes a transient outlet directly from a phase of the freshly flashed vessel inventory.
   *
   * <p>
   * The outlet's configured flow rate is retained because it represents the available valve capacity. Creating the
   * outlet from the vessel phase keeps composition, temperature, and pressure current without performing a redundant
   * multiphase stream flash.
   * </p>
   *
   * <p>
   * When the phase is momentarily absent the outlet is emptied, which also wipes its configured flow rate. The capacity
   * is therefore carried in {@code rememberedCapacity} and restored when the phase reappears; without this the outlet
   * valve would stay permanently shut after a single phase dropout and the corresponding control loop would lose its
   * manipulated variable.
   * </p>
   *
   * @param outletStream outlet stream to refresh
   * @param sourceSystem freshly flashed vessel system, optionally including entrainment
   * @param phaseType phase type to copy to the outlet
   * @param id calculation identifier
   * @param rememberedCapacity outlet valve capacity [kg/hr] from the previous transient step, or 0 when unknown
   * @return the outlet valve capacity [kg/hr] to remember for the next transient step
   */
  private double refreshTransientOutlet(StreamInterface outletStream, SystemInterface sourceSystem, String phaseType,
      UUID id, double rememberedCapacity) {
    double configuredFlowRate = outletStream.getFlowRate("kg/hr");
    if (configuredFlowRate <= 1.0e-9 && rememberedCapacity > 1.0e-9) {
      configuredFlowRate = rememberedCapacity;
    }
    if (sourceSystem.hasPhaseType(phaseType)) {
      outletStream.setThermoSystemFromPhase(sourceSystem, phaseType);
      SystemInterface outletFluid = outletStream.getThermoSystem();
      double molarFlow = configuredFlowRate / (3600.0 * outletFluid.getMolarMass("kg/mol"));
      // Generic stream flow assignment resets the phase map. Rebuild the amount from the
      // selected phase composition to retain its phase identity and avoid subtraction at low rates.
      outletFluid.setEmptyFluid();
      outletFluid.setTotalNumberOfMoles(molarFlow);
    } else {
      SystemInterface emptySystem = sourceSystem.getEmptySystemClone();
      emptySystem.setTotalFlowRate(1e-20, "kg/hr");
      emptySystem.init(0);
      outletStream.setThermoSystem(emptySystem);
    }
    finalizePhaseOutlet(outletStream, id);
    return configuredFlowRate;
  }

  /**
   * Lets another phase leave through an outlet that takes more than the vessel has of its own phase in one step: gas
   * through the oil outlet, and oil or gas through the water outlet. Liquid leaves with the gas when it reaches the gas
   * outlet.
   *
   * @param dt time step in s
   * @param id calculation identifier
   */
  private void mixPhaseOutlets(double dt, UUID id) {
    String below = thermoSystem.hasPhaseType("oil") ? "oil" : "gas";
    fillOutlet(waterOutStream, "aqueous", below, waterOutletCapacity, dt, id);
    fillOutlet(liquidOutStream, "oil", "gas", oilOutletCapacity, dt, id);

    double liquidPhaseVolume = 0.0;
    for (String type : new String[] {"oil", "aqueous"}) {
      liquidPhaseVolume += thermoSystem.hasPhaseType(type) ? thermoSystem.getPhase(type).getVolume("m3") : 0.0;
    }
    double excessVolume = liquidPhaseVolume - (getSeparatorVolume() - getMinGasVolume());
    if (excessVolume <= 0.0 || gasOutletCapacity <= 1.0e-9 || getSeparatorVolume() <= 0.0) {
      return;
    }
    PhaseInterface top = thermoSystem.getPhase(thermoSystem.hasPhaseType("oil") ? "oil" : "aqueous");
    PhaseInterface gas = thermoSystem.hasPhaseType("gas") ? thermoSystem.getPhase("gas") : null;
    double excess = excessVolume * top.getNumberOfMolesInPhase() / top.getVolume("m3");
    double needed = gas == null ? 0.0 : gasOutletCapacity / 3600.0 / gas.getMolarMass() * Math.max(dt, CARRY_OVER_TIME);
    publishMixedOutlet(gasOutStream, mix(top, gas, gas == null ? 1.0 : Math.min(1.0, excess / needed)),
        gasOutletCapacity, id);
  }

  /**
   * Fills the flow of an outlet with another phase when the vessel has too little of its own phase.
   *
   * @param outlet outlet stream
   * @param ownType phase that the outlet is meant for
   * @param otherType phase that follows it
   * @param capacity flow through the outlet in kg/hr
   * @param dt time step in s
   * @param id calculation identifier
   */
  private void fillOutlet(StreamInterface outlet, String ownType, String otherType, double capacity, double dt,
      UUID id) {
    if (capacity <= 1.0e-9 || !thermoSystem.hasPhaseType(otherType)) {
      return;
    }
    PhaseInterface own = thermoSystem.hasPhaseType(ownType) ? thermoSystem.getPhase(ownType) : null;
    PhaseInterface other = thermoSystem.getPhase(otherType);
    double share = own == null ? 0.0 : own.getNumberOfMolesInPhase() / (capacity / 3600.0 / own.getMolarMass() * dt);
    if (share < 1.0) {
      publishMixedOutlet(outlet, own == null ? other.getMolarComposition() : mix(own, other, share), capacity, id);
    }
  }

  private void publishMixedOutlet(StreamInterface outlet, double[] composition, double capacity, UUID id) {
    SystemInterface fluid = thermoSystem.clone();
    fluid.setTotalNumberOfMoles(1.0);
    fluid.setMolarComposition(composition);
    fluid.init(0);
    outlet.setThermoSystem(fluid);
    outlet.setFlowRate(capacity, "kg/hr");
    outlet.run(id);
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    String issue = super.getTransientStateCoverageIssue();
    if (issue != null) {
      return issue;
    }
    if (waterOutStream == null || waterOutStream.getThermoSystem() == null) {
      return "three-phase separator water outlet topology is incomplete";
    }
    if (waterOutStream.getClass() != Stream.class) {
      return "three-phase separator water outlet must be a concrete local Stream";
    }
    String waterIssue = ((Stream) waterOutStream).getTransientStateCoverageIssue();
    if (waterIssue != null) {
      return "water outlet: " + waterIssue;
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  protected TransientState captureTransientStepState() {
    return new ThreePhaseTransientStepState(this);
  }

  /** {@inheritDoc} */
  @Override
  protected void restoreTransientStepState(TransientState snapshot) {
    if (!(snapshot instanceof ThreePhaseTransientStepState)) {
      throw new IllegalArgumentException("Three-phase separator requires a three-phase transient snapshot");
    }
    super.restoreTransientStepState(snapshot);
    ThreePhaseTransientStepState threePhaseSnapshot = (ThreePhaseTransientStepState) snapshot;
    restoreStreamState(waterOutStream, threePhaseSnapshot.waterOutState);
    gasInAqueous = threePhaseSnapshot.gasInAqueous;
    gasInAqueousSpec = threePhaseSnapshot.gasInAqueousSpec;
    gasInOil = threePhaseSnapshot.gasInOil;
    gasInOilSpec = threePhaseSnapshot.gasInOilSpec;
    oilInGas = threePhaseSnapshot.oilInGas;
    oilInGasSpec = threePhaseSnapshot.oilInGasSpec;
    oilInAqueous = threePhaseSnapshot.oilInAqueous;
    oilInAqueousSpec = threePhaseSnapshot.oilInAqueousSpec;
    aqueousInGas = threePhaseSnapshot.aqueousInGas;
    aqueousInGasSpec = threePhaseSnapshot.aqueousInGasSpec;
    aqueousInOil = threePhaseSnapshot.aqueousInOil;
    aqueousInOilSpec = threePhaseSnapshot.aqueousInOilSpec;
    useTempMultiPhaseCheck = threePhaseSnapshot.useTempMultiPhaseCheck;
    lastEnthalpy = threePhaseSnapshot.lastEnthalpy;
    lastFlowRate = threePhaseSnapshot.lastFlowRate;
    lastPressure = threePhaseSnapshot.lastPressure;
    lastPressureDrop = threePhaseSnapshot.lastPressureDrop;
    waterLevel = threePhaseSnapshot.waterLevel;
    oilLevel = threePhaseSnapshot.oilLevel;
    initialOilVolumeM3 = threePhaseSnapshot.initialOilVolumeM3;
    initialAqueousVolumeM3 = threePhaseSnapshot.initialAqueousVolumeM3;
    gasOutletFlowFraction = threePhaseSnapshot.gasOutletFlowFraction;
    oilOutletFlowFraction = threePhaseSnapshot.oilOutletFlowFraction;
    waterOutletFlowFraction = threePhaseSnapshot.waterOutletFlowFraction;
    gasOutletCapacity = threePhaseSnapshot.gasOutletCapacity;
    oilOutletCapacity = threePhaseSnapshot.oilOutletCapacity;
    waterOutletCapacity = threePhaseSnapshot.waterOutletCapacity;
  }

  /** Complete three-phase separator checkpoint for one transient step. */
  private static final class ThreePhaseTransientStepState extends TransientState {
    private static final long serialVersionUID = 1000L;
    private final Stream.TransientState waterOutState;
    private final double gasInAqueous;
    private final String gasInAqueousSpec;
    private final double gasInOil;
    private final String gasInOilSpec;
    private final double oilInGas;
    private final String oilInGasSpec;
    private final double oilInAqueous;
    private final String oilInAqueousSpec;
    private final double aqueousInGas;
    private final String aqueousInGasSpec;
    private final double aqueousInOil;
    private final String aqueousInOilSpec;
    private final boolean useTempMultiPhaseCheck;
    private final double lastEnthalpy;
    private final double lastFlowRate;
    private final double lastPressure;
    private final double lastPressureDrop;
    private final double waterLevel;
    private final double oilLevel;
    private final Double initialOilVolumeM3;
    private final Double initialAqueousVolumeM3;
    private final double gasOutletFlowFraction;
    private final double oilOutletFlowFraction;
    private final double waterOutletFlowFraction;
    private final double gasOutletCapacity;
    private final double oilOutletCapacity;
    private final double waterOutletCapacity;

    /**
     * Creates a three-phase checkpoint.
     *
     * @param source separator to capture
     */
    private ThreePhaseTransientStepState(ThreePhaseSeparator source) {
      super(source);
      waterOutState = captureStreamState(source.waterOutStream);
      gasInAqueous = source.gasInAqueous;
      gasInAqueousSpec = source.gasInAqueousSpec;
      gasInOil = source.gasInOil;
      gasInOilSpec = source.gasInOilSpec;
      oilInGas = source.oilInGas;
      oilInGasSpec = source.oilInGasSpec;
      oilInAqueous = source.oilInAqueous;
      oilInAqueousSpec = source.oilInAqueousSpec;
      aqueousInGas = source.aqueousInGas;
      aqueousInGasSpec = source.aqueousInGasSpec;
      aqueousInOil = source.aqueousInOil;
      aqueousInOilSpec = source.aqueousInOilSpec;
      useTempMultiPhaseCheck = source.useTempMultiPhaseCheck;
      lastEnthalpy = source.lastEnthalpy;
      lastFlowRate = source.lastFlowRate;
      lastPressure = source.lastPressure;
      lastPressureDrop = source.lastPressureDrop;
      waterLevel = source.waterLevel;
      oilLevel = source.oilLevel;
      initialOilVolumeM3 = source.initialOilVolumeM3;
      initialAqueousVolumeM3 = source.initialAqueousVolumeM3;
      gasOutletFlowFraction = source.gasOutletFlowFraction;
      oilOutletFlowFraction = source.oilOutletFlowFraction;
      waterOutletFlowFraction = source.waterOutletFlowFraction;
      gasOutletCapacity = source.gasOutletCapacity;
      oilOutletCapacity = source.oilOutletCapacity;
      waterOutletCapacity = source.waterOutletCapacity;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (!getCalculateSteadyState()) {
      requireNoTransientAqueousTracers();
    }
    if (getCalculateSteadyState()) {
      run(id);
      increaseTime(dt);
      setCalculationIdentifier(id);
    } else {
      TransientState checkpoint = captureTransientStepState();
      try {
        if (!isInitTransient) {
          initializeTransientCalculation();
        }
        inletStreamMixer.run(id);

        if (thermoSystem.getTotalNumberOfMoles() < 1e-10) {
          increaseTime(dt);
          setCalculationIdentifier(id);
          return;
        }
        thermoSystem.init(2);
        thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
        try {
          gasOutStream.getThermoSystem().init(2);
          if (thermoSystem.hasPhaseType("oil") || hasTransientFlow(liquidOutStream)) {
            liquidOutStream.getThermoSystem().init(2);
          }
          if (thermoSystem.hasPhaseType("aqueous") || hasTransientFlow(waterOutStream)) {
            waterOutStream.getThermoSystem().init(2);
          }
        } catch (Exception e) {
          logger.error(e.getMessage());
        }

        boolean hasOil = false;
        boolean hasAqueous = false;
        double deOil = 0.0;
        double deAqueous = 0.0;

        // Another phase leaves through an open outlet when the vessel has no more of its own phase.
        if (thermoSystem.hasPhaseType("oil") || hasTransientFlow(liquidOutStream)) {
          hasOil = true;
          deOil = -liquidOutStream.getThermoSystem().getEnthalpy() * oilOutletFlowFraction;
        }
        if (thermoSystem.hasPhaseType("aqueous") || hasTransientFlow(waterOutStream)) {
          hasAqueous = true;
          deAqueous = -waterOutStream.getThermoSystem().getEnthalpy() * waterOutletFlowFraction;
        }

        double deltaEnergy = inletStreamMixer.getOutletStream().getThermoSystem().getEnthalpy()
            - gasOutStream.getThermoSystem().getEnthalpy() * gasOutletFlowFraction + deOil + deAqueous;

        // Add external heat input (e.g., from flare radiation)
        if (isSetHeatInput() && getHeatInput() != 0.0) {
          deltaEnergy += getHeatInput(); // Heat input in watts (J/s)
        }

        double newEnergy = thermoSystem.getInternalEnergy() + dt * deltaEnergy;
        thermoSystem.init(0);

        for (int i = 0; i < thermoSystem.getPhase(0).getNumberOfComponents(); i++) {
          double dncomp = 0.0;
          dncomp += inletStreamMixer.getOutletStream().getThermoSystem().getComponent(i).getNumberOfmoles();
          double dniOil = 0.0;
          double dniAqueous = 0.0;
          if (hasOil) {
            dniOil = -liquidOutStream.getThermoSystem().getComponent(i).getNumberOfmoles() * oilOutletFlowFraction;
          }
          if (hasAqueous) {
            dniAqueous = -waterOutStream.getThermoSystem().getComponent(i).getNumberOfmoles() * waterOutletFlowFraction;
          }
          dncomp += -gasOutStream.getThermoSystem().getComponent(i).getNumberOfmoles() * gasOutletFlowFraction + dniOil
              + dniAqueous;

          thermoSystem.addComponent(i, limitedMolesChange(i, dncomp * dt));
        }
        updateTransientMassLedger((inletStreamMixer.getOutletStream().getFlowRate("kg/sec")
            - gasOutStream.getFlowRate("kg/sec") * gasOutletFlowFraction
            - (hasOil ? liquidOutStream.getFlowRate("kg/sec") * oilOutletFlowFraction : 0.0)
            - (hasAqueous ? waterOutStream.getFlowRate("kg/sec") * waterOutletFlowFraction : 0.0)) * dt);

        if (thermoSystem.getTotalNumberOfMoles() < 1e-10) {
          increaseTime(dt);
          setCalculationIdentifier(id);
          return;
        }

        // Preserve the nearby equilibrium seed only for associating fluids. Cubic EOS dynamics
        // retain the legacy cold initialization and its established trajectory.
        boolean warmStartInitialization = !neqsim.thermo.ThermodynamicModelSettings
            .isInnerFlashWarmStartSafe(thermoSystem);
        runAcceptedTransientVUFlash(gasVolume + liquidVolume, newEnergy, warmStartInitialization);
        thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);

        // Update entrainment fractions from performance calculator during transient
        if (isDetailedEntrainmentCalculation() && getPerformanceCalculator() != null
            && thermoSystem.getNumberOfPhases() >= 2) {
          updateThreePhaseEntrainmentForTransient();
        }

        // Determine whether any entrainment correction is non-negligible
        boolean applyEntrainment = (oilInGas > 1e-10 || aqueousInGas > 1e-10 || gasInOil > 1e-10 || gasInAqueous > 1e-10
            || oilInAqueous > 1e-10 || aqueousInOil > 1e-10) && thermoSystem.getNumberOfPhases() >= 2;

        SystemInterface outletSystem = thermoSystem;
        if (thermoSystem.getNumberOfComponents() > 1 && applyEntrainment) {
          // Clone the vessel state and redistribute moles to model imperfect separation.
          // The original thermoSystem (vessel inventory) remains unmodified.
          outletSystem = thermoSystem.clone();
          outletSystem.addPhaseFractionToPhase(gasInAqueous, gasInAqueousSpec, specifiedStream, "gas", "aqueous");
          outletSystem.addPhaseFractionToPhase(gasInOil, gasInOilSpec, specifiedStream, "gas", "oil");
          outletSystem.addPhaseFractionToPhase(oilInAqueous, oilInAqueousSpec, specifiedStream, "oil", "aqueous");
          outletSystem.addPhaseFractionToPhase(oilInGas, oilInGasSpec, specifiedStream, "oil", "gas");
          outletSystem.addPhaseFractionToPhase(aqueousInGas, aqueousInGasSpec, specifiedStream, "aqueous", "gas");
          outletSystem.addPhaseFractionToPhase(aqueousInOil, aqueousInOilSpec, specifiedStream, "aqueous", "oil");
        }

        gasOutletCapacity = refreshTransientOutlet(gasOutStream, outletSystem, "gas", id, gasOutletCapacity);
        oilOutletCapacity = refreshTransientOutlet(liquidOutStream, outletSystem, "oil", id, oilOutletCapacity);
        waterOutletCapacity = refreshTransientOutlet(waterOutStream, outletSystem, "aqueous", id, waterOutletCapacity);
        if (thermoSystem.getNumberOfComponents() > 1) {
          mixPhaseOutlets(dt, id);
        }
        inletStreamMixer.setPressure(thermoSystem.getPressure());

        liquidLevel = 0.0;
        if (thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous")) {
          double volumeLoc = 0.0;
          if (thermoSystem.hasPhaseType("oil")) {
            volumeLoc += thermoSystem.getPhase("oil").getVolume("m3");
          }
          if (thermoSystem.hasPhaseType("aqueous")) {
            volumeLoc += thermoSystem.getPhase("aqueous").getVolume("m3");
          }
          liquidLevel = levelFromVolume(volumeLoc);
          updateWaterAndOilLevelsFromPhases();
        } else {
          waterLevel = 0.0;
          oilLevel = 0.0;
        }
        liquidVolume = calcLiquidVolume();
        enforceHeadspace();

        increaseTime(dt);
        setCalculationIdentifier(id);
      } catch (RuntimeException ex) {
        try {
          restoreTransientStepState(checkpoint);
        } catch (RuntimeException rollbackFailure) {
          ex.addSuppressed(rollbackFailure);
        }
        throw ex;
      }
    }
  }

  /**
   * setTempPres.
   *
   * @param temp a double
   * @param pres a double
   */
  @Override
  public void setTempPres(double temp, double pres) {
    gasOutStream.getThermoSystem().setTemperature(temp);
    gasOutStream.getThermoSystem().setPressure(pres);

    if (thermoSystem.hasPhaseType("oil")) {
      liquidOutStream.getThermoSystem().setTemperature(temp);
      liquidOutStream.getThermoSystem().setPressure(pres);
    }

    if (thermoSystem.hasPhaseType("aqueous")) {
      waterOutStream.getThermoSystem().setTemperature(temp);
      waterOutStream.getThermoSystem().setPressure(pres);
    }

    inletStreamMixer.setPressure(pres);

    UUID id = UUID.randomUUID();

    inletStreamMixer.run(id);
    if (getThermoSystem().getNumberOfComponents() > 1) {
      gasOutStream.run(id);
      if (thermoSystem.hasPhaseType("oil")) {
        liquidOutStream.run(id);
      }
      if (thermoSystem.hasPhaseType("aqueous")) {
        waterOutStream.run(id);
      }
    } else {
      gasOutStream.getFluid().init(2);
      gasOutStream.getFluid().initPhysicalProperties("density");
      if (thermoSystem.hasPhaseType("oil")) {
        liquidOutStream.getFluid().init(2);
        liquidOutStream.getFluid().initPhysicalProperties("density");
      }
      if (thermoSystem.hasPhaseType("aqueous")) {
        waterOutStream.getFluid().init(2);
        waterOutStream.getFluid().initPhysicalProperties("density");
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    thermoSystem.display("from here " + getName());
    // gasOutStream.getThermoSystem().initPhysicalProperties();
    // waterOutStream.getThermoSystem().initPhysicalProperties();
    // try {
    // System.out.println("Gas Volume Flow Out " +
    // gasOutStream.getThermoSystem().getPhase(0).getNumberOfMolesInPhase()*gasOutStream.getThermoSystem().getPhase(0).getMolarMass()/gasOutStream.getThermoSystem().getPhase(0).getPhysicalProperties().getDensity()*3600.0
    // + " m^3/h");
    // } finally {
    // }
    // try {
    // waterOutStream.getThermoSystem().display();
    // waterOutStream.run();
    // System.out.println("Water/MEG Volume Flow Out " +
    // waterOutStream.getThermoSystem().getPhase(0).getNumberOfMolesInPhase()*waterOutStream.getThermoSystem().getPhase(0).getMolarMass()/waterOutStream.getThermoSystem().getPhase(0).getPhysicalProperties().getDensity()*3600.0
    // + " m^3/h");
    // System.out.println("Density MEG " +
    // waterOutStream.getThermoSystem().getPhase(0).getPhysicalProperties().getDensity());
    // } finally {
    // }
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropyProduction(String unit) {
    double entrop = 0.0;
    for (int i = 0; i < numberOfInputStreams; i++) {
      if (inletStreamMixer.getStream(i).getFlowRate(unit) > 1e-10) {
        inletStreamMixer.getStream(i).getFluid().init(3);
        entrop += inletStreamMixer.getStream(i).getFluid().getEntropy(unit);
      }
    }

    if (thermoSystem.hasPhaseType("aqueous")) {
      getWaterOutStream().getThermoSystem().init(3);
      entrop -= getWaterOutStream().getThermoSystem().getEntropy(unit);
    }
    if (thermoSystem.hasPhaseType("oil")) {
      getOilOutStream().getThermoSystem().init(3);
      entrop -= getOilOutStream().getThermoSystem().getEntropy(unit);
    }
    if (thermoSystem.hasPhaseType("gas")) {
      getGasOutStream().getThermoSystem().init(3);
      entrop -= getGasOutStream().getThermoSystem().getEntropy(unit);
    }

    return entrop;
  }

  /** {@inheritDoc} */
  @Override
  protected void invalidateRunCache() {
    super.invalidateRunCache();
    lastEnthalpy = Double.NaN;
  }

  /** {@inheritDoc} */
  @Override
  public double getExergyChange(String unit, double surroundingTemperature) {
    double exergy = 0.0;
    for (int i = 0; i < numberOfInputStreams; i++) {
      if (inletStreamMixer.getStream(i).getFlowRate(unit) > 1e-10) {
        inletStreamMixer.getStream(i).getFluid().init(3);
        exergy += inletStreamMixer.getStream(i).getFluid().getExergy(surroundingTemperature, unit);
      }
    }

    if (thermoSystem.hasPhaseType("aqueous")) {
      getWaterOutStream().getThermoSystem().init(3);
      exergy -= getWaterOutStream().getThermoSystem().getExergy(surroundingTemperature, unit);
    }
    if (thermoSystem.hasPhaseType("oil")) {
      getOilOutStream().getThermoSystem().init(3);
      exergy -= getOilOutStream().getThermoSystem().getExergy(surroundingTemperature, unit);
    }
    if (thermoSystem.hasPhaseType("gas")) {
      getGasOutStream().getThermoSystem().init(3);
      exergy -= getGasOutStream().getThermoSystem().getExergy(surroundingTemperature, unit);
    }

    return exergy;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new SeparatorResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    SeparatorResponse res = new SeparatorResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  // ==================== Three-Phase Separator Performance Overrides
  // ====================

  /**
   * Calculate the oil-water interface settling time. This is the time for oil droplets to rise through the water layer
   * and water droplets to settle through the oil layer.
   *
   * @return interface settling time in minutes
   */
  public double calcInterfaceSettlingTime() {
    if (thermoSystem == null || thermoSystem.getNumberOfPhases() < 3) {
      return 0.0;
    }

    double nil = getMechanicalDesign().getNIL();
    double nll = getMechanicalDesign().getNLL();
    double effLiquidLength = getMechanicalDesign().getEffectiveLengthLiquid();
    double id = getInternalDiameter();

    if (nil <= 0) {
      nil = id * 0.20;
    }
    if (nll <= 0) {
      nll = id * 0.50;
    }
    if (effLiquidLength <= 0) {
      effLiquidLength = getSeparatorLength() * 0.82;
    }

    // Oil layer thickness
    double oilLayerThickness = nll - nil;
    // Water layer thickness

    // Get densities and viscosity
    double oilDensity = thermoSystem.getPhase("oil").getDensity("kg/m3");
    double waterDensity = thermoSystem.getPhase("aqueous").getDensity("kg/m3");
    double oilViscosity = thermoSystem.getPhase("oil").getPhysicalProperties().getViscosity();

    // Stokes settling velocity for 150 µm water droplet in oil
    double dropletDiameter = 150e-6; // 150 µm
    double settlingVelocity = 9.81 * Math.pow(dropletDiameter, 2) * (waterDensity - oilDensity) / (18.0 * oilViscosity);

    if (settlingVelocity <= 0) {
      return Double.POSITIVE_INFINITY;
    }

    // Time for water droplet to settle through oil layer
    double settlingTime = oilLayerThickness / Math.abs(settlingVelocity) / 60.0; // minutes

    return settlingTime;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For three-phase separator, also checks interface settling time.
   * </p>
   */
  @Override
  public boolean isWithinAllLimits() {
    return super.isWithinAllLimits() && calcInterfaceSettlingTime() >= 1.0; // Min 1 minute settling
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For three-phase separator, includes interface settling information.
   * </p>
   */
  @Override
  public String getPerformanceSummary() {
    StringBuilder sb = new StringBuilder(super.getPerformanceSummary());

    double settlingTime = calcInterfaceSettlingTime();
    sb.append(String.format("Interface settling time: %.1f min (min: 1.0 min) - %s%n", settlingTime,
        settlingTime >= 1.0 ? "OK" : "BELOW MINIMUM"));

    return sb.toString();
  }
}
