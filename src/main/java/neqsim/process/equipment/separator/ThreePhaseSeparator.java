package neqsim.process.equipment.separator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import neqsim.thermo.system.SystemInterface;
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
    this.specifiedStream = specifiedStream;
    if (phaseFrom.equals("gas") && phaseTo.equals("aqueous")) {
      gasInAqueous = val;
      gasInAqueousSpec = specType;
    }
    if (phaseFrom.equals("gas") && phaseTo.equals("oil")) {
      gasInOil = val;
      gasInOilSpec = specType;
    }
    if (phaseFrom.equals("oil") && phaseTo.equals("aqueous")) {
      oilInAqueous = val;
      oilInAqueousSpec = specType;
    }
    if (phaseFrom.equals("oil") && phaseTo.equals("gas")) {
      oilInGas = val;
      oilInGasSpec = specType;
    }
    if (phaseFrom.equals("aqueous") && phaseTo.equals("gas")) {
      aqueousInGas = val;
      aqueousInGasSpec = specType;
    }
    if (phaseFrom.equals("aqueous") && phaseTo.equals("oil")) {
      aqueousInOil = val;
      aqueousInOilSpec = specType;
    }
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

    thermoSystem = inletStream.getThermoSystem().clone();
    waterSystem = thermoSystem.phaseToSystem(thermoSystem.getPhases()[1]);
    waterOutStream = new Stream("waterOutStream", waterSystem);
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
   * getOilOutStream.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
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
    inletStreamMixer.run(id);
    double enthalpy = inletStreamMixer.getOutletStream().getFluid().getEnthalpy();
    double flow = inletStreamMixer.getOutletStream().getFlowRate("kg/hr");
    double pres = inletStreamMixer.getOutletStream().getPressure();
    if (Math.abs((lastEnthalpy - enthalpy) / enthalpy) < 1e-6 && Math.abs((lastFlowRate - flow) / flow) < 1e-6
        && Math.abs((lastPressure - pres) / pres) < 1e-6 && lastPressureDrop == getPressureDrop()) {
      setCalculationIdentifier(id);
      return;
    }
    lastEnthalpy = inletStreamMixer.getOutletStream().getFluid().getEnthalpy();
    lastFlowRate = inletStreamMixer.getOutletStream().getFlowRate("kg/hr");
    lastPressure = inletStreamMixer.getOutletStream().getPressure();
    lastPressureDrop = getPressureDrop();
    thermoSystem2 = inletStreamMixer.getOutletStream().getThermoSystem().clone();

    // Apply the vessel pressure drop before flashing so all three product phases
    // leave at (inlet pressure - pressureDrop), matching the base Separator.
    if (Math.abs(getPressureDrop()) > 1e-6) {
      thermoSystem2.setPressure(thermoSystem2.getPressure() - getPressureDrop());
    }

    if (!thermoSystem2.doMultiPhaseCheck()) {
      useTempMultiPhaseCheck = true;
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

    // If detailed entrainment model is enabled, compute from droplet physics
    if (isDetailedEntrainmentCalculation() && getPerformanceCalculator() != null
        && thermoSystem2.getNumberOfPhases() >= 2) {
      updateThreePhaseEntrainment();
    }

    // thermoSystem.display();
    thermoSystem2.addPhaseFractionToPhase(gasInAqueous, gasInAqueousSpec, specifiedStream, "gas", "aqueous");
    thermoSystem2.addPhaseFractionToPhase(gasInOil, gasInOilSpec, specifiedStream, "gas", "oil");
    thermoSystem2.addPhaseFractionToPhase(oilInAqueous, oilInAqueousSpec, specifiedStream, "oil", "aqueous");
    thermoSystem2.addPhaseFractionToPhase(oilInGas, oilInGasSpec, specifiedStream, "oil", "gas");
    thermoSystem2.addPhaseFractionToPhase(aqueousInGas, aqueousInGasSpec, specifiedStream, "aqueous", "gas");
    thermoSystem2.addPhaseFractionToPhase(aqueousInOil, aqueousInOilSpec, specifiedStream, "aqueous", "oil");
    // thermoSystem.init_x_y();
    // thermoSystem.display();
    // thermoSystem.init(3);
    // thermoSystem.setMultiPhaseCheck(false);

    // //gasSystem = thermoSystem.phaseToSystem(0);
    // //gasOutStream.setThermoSystem(gasSystem);
    if (thermoSystem2.hasPhaseType("gas")) {
      gasOutStream.setThermoSystemFromPhase(thermoSystem2, "gas");
    } else {
      // No gas phase - set empty system with very low flow
      SystemInterface emptyGasSystem = thermoSystem2.getEmptySystemClone();
      emptyGasSystem.setTotalFlowRate(1e-20, "kg/hr");
      emptyGasSystem.init(0);
      gasOutStream.setThermoSystem(emptyGasSystem);
    }

    // quidSystem = thermoSystem.phaseToSystem(1);
    // liquidOutStream.setThermoSystem(liquidSystem);
    if (thermoSystem2.hasPhaseType("oil")) {
      // thermoSystem.display();
      liquidOutStream.setThermoSystemFromPhase(thermoSystem2, "oil");
      // thermoSystem.display();
    } else {
      // No oil phase - set empty system with very low flow
      SystemInterface emptyOilSystem = thermoSystem2.getEmptySystemClone();
      emptyOilSystem.setTotalFlowRate(1e-20, "kg/hr");
      emptyOilSystem.init(0);
      liquidOutStream.setThermoSystem(emptyOilSystem);
    }

    // waterSystem = thermoSystem.phaseToSystem(2);
    // waterOutStream.setThermoSystem(waterSystem);
    if (thermoSystem2.hasPhaseType("aqueous")) {
      waterOutStream.setThermoSystemFromPhase(thermoSystem2, "aqueous");
    } else {
      // No aqueous phase - set empty system with very low flow
      SystemInterface emptyAqueousSystem = thermoSystem2.getEmptySystemClone();
      emptyAqueousSystem.setTotalFlowRate(1e-20, "kg/hr");
      emptyAqueousSystem.init(0);
      waterOutStream.setThermoSystem(emptyAqueousSystem);
    }
    if (thermoSystem2.hasPhaseType("gas") && thermoSystem2.getNumberOfComponents() > 1
        && (oilInGas != 0.0 || aqueousInGas != 0.0)) {
      gasOutStream.run(id);
    } else {
      finalizePhaseOutlet(gasOutStream, id);
    }
    if (thermoSystem2.hasPhaseType("oil") && thermoSystem2.getNumberOfComponents() > 1
        && (gasInOil != 0.0 || aqueousInOil != 0.0)) {
      liquidOutStream.run(id);
    } else {
      finalizePhaseOutlet(liquidOutStream, id);
    }
    if (thermoSystem2.hasPhaseType("aqueous") && thermoSystem2.getNumberOfComponents() > 1) {
      waterOutStream.run(id);
    } else {
      finalizePhaseOutlet(waterOutStream, id);
    }
    if (getCalculateSteadyState()) {
      thermoSystem = thermoSystem2;
    } else {
      initializeTransientCalculation();
    }
    setCalculationIdentifier(id);
  }

  /**
   * Initializes three-phase separator for transient calculations.
   */
  @Override
  public void initializeTransientCalculation() {
    try {
      liquidVolume = calcLiquidVolume();
      enforceHeadspace();

      thermoSystem = thermoSystem2.clone();
      thermoSystem.init(1);
      thermoSystem.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      thermoSystem2.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);

      // Total volume of all liquid phases (oil + aqueous) at throughput basis. Both liquid phases
      // must share the vessel liquid holdup (liquidVolume) in proportion to their volumetric flow,
      // otherwise each liquid phase would individually be scaled to the full holdup and the liquid
      // inventory would be double-counted.
      double liquidVolume2 = 0.0;
      for (int j = 0; j < thermoSystem2.getNumberOfPhases(); j++) {
        if (!thermoSystem2.getPhase(j).getPhaseTypeName().equals("gas")) {
          liquidVolume2 += thermoSystem2.getPhase(j).getVolume("m3");
        }
      }
      for (int j = 0; j < thermoSystem.getNumberOfPhases(); j++) {
        double relFact = 1.0;
        if (thermoSystem.getPhase(j).getPhaseTypeName().equals("gas")) {
          relFact = gasVolume / (thermoSystem2.getPhase(j).getVolume("m3"));
        } else if (liquidVolume2 > 0.0) {
          relFact = liquidVolume / liquidVolume2;
        }
        for (int i = 0; i < thermoSystem.getPhase(j).getNumberOfComponents(); i++) {
          thermoSystem.addComponent(i,
              (relFact - 1.0) * thermoSystem2.getPhase(j).getComponent(i).getNumberOfMolesInPhase(), j);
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
      logger.error(ex.getMessage(), ex);
    }
    isInitTransient = true;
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
          if (thermoSystem.hasPhaseType("oil")) {
            liquidOutStream.getThermoSystem().init(2);
          }
          if (thermoSystem.hasPhaseType("aqueous")) {
            waterOutStream.getThermoSystem().init(2);
          }
        } catch (Exception e) {
          logger.error(e.getMessage());
        }

        boolean hasOil = false;
        boolean hasAqueous = false;
        double deOil = 0.0;
        double deAqueous = 0.0;

        if (thermoSystem.hasPhaseType("oil")) {
          hasOil = true;
          deOil = -liquidOutStream.getThermoSystem().getEnthalpy() * oilOutletFlowFraction;
        }
        if (thermoSystem.hasPhaseType("aqueous")) {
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

          double molesChange = dncomp * dt;
          double currentMoles = thermoSystem.getComponent(i).getNumberOfmoles();
          if (currentMoles + molesChange < 1e-20) {
            molesChange = -currentMoles + 1e-20;
          }
          thermoSystem.addComponent(i, molesChange);
        }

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
  public double getMassBalance(String unit) {
    double inletFlow = 0.0;
    for (int i = 0; i < numberOfInputStreams; i++) {
      if (inletStreamMixer.getStream(i).getFlowRate(unit) > 1e-10) {
        inletStreamMixer.getStream(i).getFluid().init(3);
        inletFlow += inletStreamMixer.getStream(i).getFluid().getFlowRate(unit);
      }
    }

    // Only initialize and get flow rates for phases that actually exist
    double waterFlow = 0.0;
    double oilFlow = 0.0;
    double gasFlow = 0.0;

    if (thermoSystem.hasPhaseType("aqueous")) {
      getWaterOutStream().getThermoSystem().init(3);
      waterFlow = getWaterOutStream().getThermoSystem().getFlowRate(unit);
      if (waterFlow < 1e-10) {
        waterFlow = 0.0;
      }
    }

    if (thermoSystem.hasPhaseType("oil")) {
      getOilOutStream().getThermoSystem().init(3);
      oilFlow = getOilOutStream().getThermoSystem().getFlowRate(unit);
      if (oilFlow < 1e-10) {
        oilFlow = 0.0;
      }
    }

    if (thermoSystem.hasPhaseType("gas")) {
      getGasOutStream().getThermoSystem().init(3);
      gasFlow = getGasOutStream().getThermoSystem().getFlowRate(unit);
      if (gasFlow < 1e-10) {
        gasFlow = 0.0;
      }
    }

    return waterFlow + oilFlow + gasFlow + getHeldBackMercuryFlow(unit) - inletFlow;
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
   * {@inheritDoc}
   *
   * <p>
   * For three-phase separator, oil retention time is calculated for the oil layer between the water-oil interface (NIL)
   * and the oil surface (NLL).
   * </p>
   */
  @Override
  public double calcOilRetentionTime() {
    if (thermoSystem == null || !thermoSystem.hasPhaseType("oil")) {
      return Double.POSITIVE_INFINITY; // No oil - infinite retention
    }

    double nll = getMechanicalDesign().getNLL();
    double nil = getMechanicalDesign().getNIL();
    double effLiquidLength = getMechanicalDesign().getEffectiveLengthLiquid();
    double id = getInternalDiameter();

    if (nll <= 0) {
      nll = id * 0.50; // Default 50% of ID
    }
    if (nil <= 0) {
      nil = id * 0.20; // Default 20% of ID (water-oil interface)
    }
    if (effLiquidLength <= 0) {
      effLiquidLength = getSeparatorLength() * 0.82;
    }

    // Oil volume between NIL (water-oil interface) and NLL (oil surface)
    double oilArea = calcSegmentArea(id, nll) - calcSegmentArea(id, nil);
    double oilVolume = oilArea * effLiquidLength; // m³

    // Oil flow rate
    int oilIndex = thermoSystem.getPhaseNumberOfPhase("oil");
    double oilFlowRate = thermoSystem.getPhase(oilIndex).getFlowRate("m3/hr") / 60.0; // m³/min

    if (oilFlowRate <= 0) {
      return Double.POSITIVE_INFINITY;
    }

    return oilVolume / oilFlowRate; // minutes
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * For three-phase separator, water retention time is calculated for the water layer below the water-oil interface
   * (NIL).
   * </p>
   */
  @Override
  public double calcWaterRetentionTime() {
    if (thermoSystem == null || !thermoSystem.hasPhaseType("aqueous")) {
      return Double.POSITIVE_INFINITY; // No water - infinite retention
    }

    double nil = getMechanicalDesign().getNIL();
    double effLiquidLength = getMechanicalDesign().getEffectiveLengthLiquid();
    double id = getInternalDiameter();

    if (nil <= 0) {
      nil = id * 0.20; // Default 20% of ID (water-oil interface)
    }
    if (effLiquidLength <= 0) {
      effLiquidLength = getSeparatorLength() * 0.82;
    }

    // Water volume below NIL (water-oil interface)
    double waterArea = calcSegmentArea(id, nil);
    double waterVolume = waterArea * effLiquidLength; // m³

    // Water flow rate
    int waterIndex = thermoSystem.getPhaseNumberOfPhase("aqueous");
    double waterFlowRate = thermoSystem.getPhase(waterIndex).getFlowRate("m3/hr") / 60.0; // m³/min

    if (waterFlowRate <= 0) {
      return Double.POSITIVE_INFINITY;
    }

    return waterVolume / waterFlowRate; // minutes
  }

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
    double waterLayerThickness = nil;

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
