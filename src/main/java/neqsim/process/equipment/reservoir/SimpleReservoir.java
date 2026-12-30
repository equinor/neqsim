/*
 * SimpleReservoir.java
 *
 * Created on 12. mars 2001, 19:48
 */

package neqsim.process.equipment.reservoir;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.commons.lang3.SerializationUtils;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.pipeline.AdiabaticTwoPhasePipe;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.unit.PressureUnit;

/**
 * SimpleReservoir class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class SimpleReservoir extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  private static final org.apache.logging.log4j.Logger logger = org.apache.logging.log4j.LogManager
      .getLogger(SimpleReservoir.class);

  SystemInterface thermoSystem;

  double oilVolume = 0.0;
  double gasVolume = 0.0;
  double waterVolume = 0.0;

  ArrayList<Well> gasProducer = new ArrayList<Well>();
  ArrayList<Well> oilProducer = new ArrayList<Well>();
  ArrayList<Well> gasInjector = new ArrayList<Well>();
  ArrayList<Well> waterInjector = new ArrayList<Well>();
  ArrayList<Well> waterProducer = new ArrayList<Well>();

  double gasProductionTotal = 0.0;
  double oilProductionTotal = 0.0;
  double OOIP = 0.0;
  double OGIP = 0.0;

  // StreamInterface gasOutStream;
  // StreamInterface oilOutStream;
  double reservoirVolume = 0.0;
  double lowPressureLimit = 50.0;

  /** Initial volume in m3 for each phase that is in the tank, by phase type name. */
  private Map<String, Double> initialPhaseVolumes = new LinkedHashMap<>();
  /** Given initial volume in m3 for each phase that the fluid does not have, by phase type name. */
  private Map<String, Double> unusedInitialVolumes = new LinkedHashMap<>();

  /** True once a transient step was skipped because the reservoir pressure fell below the low pressure limit. */
  private boolean lowPressureLimitReached = false;

  /** Cumulative water produced at surface conditions (Sm3). */
  double waterProductionTotal = 0.0;

  /** Flag enabling recording of the pressure/production surveillance history during transient runs. */
  private boolean recordProductionHistory = true;
  /** True after molar replay, whose surface-volume production history is deliberately unavailable. */
  private boolean componentHistoryReplayUsed = false;
  /** Segregated support volume retained between measured-component intervals, reservoir m3. */
  private double externalReplayWaterVolumeM3;
  /** True to measure the tank with the volume-corrected phase densities instead of the untranslated EOS volume. */
  private boolean useCorrectedVolume = false;
  /** Pore volume compressibility in 1/bar. */
  private double rockCompressibility = 0.0;
  /** Pore volume of the connected pot aquifer in m3 at the initial pressure. */
  private double aquiferVolume = 0.0;
  /** Total compressibility of the pot aquifer (water and rock) in 1/bar. */
  private double aquiferCompressibility = 0.0;
  /** Pressure at which the pore volume equals the initial fluid volume in bara. */
  private double initialReservoirPressure = Double.NaN;
  /** Reservoir time at each recorded history point (s). */
  private final ArrayList<Double> timeHistory = new ArrayList<Double>();
  /** Average reservoir pressure at each recorded history point (bara). */
  private final ArrayList<Double> pressureHistory = new ArrayList<Double>();
  /** Cumulative gas produced at each recorded history point (Sm3). */
  private final ArrayList<Double> gasProductionHistory = new ArrayList<Double>();
  /** Cumulative oil produced at each recorded history point (Sm3). */
  private final ArrayList<Double> oilProductionHistory = new ArrayList<Double>();
  /** Cumulative water produced at each recorded history point (Sm3). */
  private final ArrayList<Double> waterProductionHistory = new ArrayList<Double>();

  /**
   * Constructor for SimpleReservoir.
   *
   * @param name a {@link java.lang.String} object
   */
  public SimpleReservoir(String name) {
    super(name);
  }

  /**
   * getReservoirFluid.
   *
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SystemInterface getReservoirFluid() {
    return thermoSystem;
  }

  /*
   * public StreamInterface getGasOutStream() { return gasOutStream; }
   *
   * public StreamInterface getOilOutStream() { return oilOutStream; }
   */

  /**
   * Scale an extracted tank phase to an initial well flow.
   *
   * @param fluid separate producer fluid with one active phase
   */
  private static void initializeProducerFlow(SystemInterface fluid) {
    fluid.setTotalFlowRate(1.0e-1, "kg/sec");
    // phaseToSystem runs init(3) at tank scale and retains inactive phase slots from the tank.
    // setTotalFlowRate only initializes to level 1, leaving tank-scale temperature derivatives on
    // phase 0 and inactive trial slots (NeqSim-Colab #420). Refresh them at well scale without
    // changing the feed.
    if (fluid.isPhase(0)) {
      fluid.init(2, 0);
    }
    if (fluid.doMultiPhaseCheck() && fluid.getMaxNumberOfPhases() > 1 && fluid.isPhase(1)) {
      fluid.init(2, 1);
    }
  }

  /**
   * addGasProducer.
   *
   * @param name a {@link java.lang.String} object
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface addGasProducer(String name) {
    Well newWell = new Well(name);
    gasProducer.add(newWell);
    StreamInterface gasOutStream = new Stream("gasOutStream");
    gasOutStream.setFluid(wellFluid(name, "gas"));
    initializeProducerFlow(gasOutStream.getFluid());
    newWell.setStream(gasOutStream);
    return newWell.getStream();
  }

  /**
   * Add an oil producer. Sm3/day uses flashed stock-tank oil. MSm3/day remains gas-equivalent.
   *
   * @param name a {@link java.lang.String} object
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface addOilProducer(String name) {
    Well newWell = new Well(name);
    oilProducer.add(newWell);
    StreamInterface oilOutStream = Stream.liquidWellBoundary("oilOutStream", "oil");
    oilOutStream.setFluid(wellFluid(name, "oil"));
    initializeProducerFlow(oilOutStream.getFluid());
    newWell.setStream(oilOutStream);
    return newWell.getStream();
  }

  /**
   * Adds an oil producer that also draws mobile water and gas from the tank.
   *
   * <p>
   * {@link #addOilProducer(String)} takes the reservoir oil phase only. With a fractional flow model the well stream is
   * a mixture of the reservoir phases, so water cut and gas-oil ratio follow the tank saturations. The mixture is
   * updated after each transient step at a constant molar rate. Set the flow rate again after each step to hold an oil
   * rate in Sm3/day or a mass rate. Saturations use the volume basis of the tank, and flowing volumes are converted to
   * amounts with the phase densities.
   * </p>
   *
   * @param name well name
   * @param fractionalFlow relative permeability model of the well
   * @return the well stream. Sm3/day uses flashed stock-tank oil.
   * @throws IllegalArgumentException if the model is null
   * @throws IllegalStateException if no reservoir phase is mobile
   */
  public StreamInterface addOilProducer(String name, CoreyFractionalFlow fractionalFlow) {
    if (fractionalFlow == null) {
      throw new IllegalArgumentException("A fractional flow model is required");
    }
    double[] composition = flowingComposition(fractionalFlow);
    if (composition == null) {
      throw new IllegalStateException("Reservoir " + getName() + " has no mobile phase for well " + name);
    }
    StreamInterface stream = addOilProducer(name);
    oilProducer.get(oilProducer.size() - 1).setFractionalFlow(fractionalFlow);
    stream.getFluid().setMolarComposition(composition);
    stream.run();
    return stream;
  }

  /**
   * Calculates the composition that a well with fractional flow draws from the tank.
   *
   * @param model relative permeability model
   * @return mole fractions of the well stream, or null if no phase is mobile
   */
  private double[] flowingComposition(CoreyFractionalFlow model) {
    String[] phaseTypes = {"gas", "oil", "aqueous"};
    double[] volumes = new double[3];
    double[] viscosities = new double[3];
    for (int i = 0; i < 3; i++) {
      if (thermoSystem.hasPhaseType(phaseTypes[i])) {
        volumes[i] = phaseVolume(thermoSystem.getPhase(phaseTypes[i]));
        viscosities[i] = thermoSystem.getPhase(phaseTypes[i]).getViscosity("kg/msec");
      }
    }
    double[] flow = model.calculate(volumes, viscosities);
    double[] composition = new double[thermoSystem.getNumberOfComponents()];
    double total = 0.0;
    for (int i = 0; i < 3; i++) {
      if (flow[i] > 0.0) {
        PhaseInterface phase = thermoSystem.getPhase(phaseTypes[i]);
        double moles = flow[i] * phase.getDensity("kg/m3") / phase.getMolarMass();
        for (int j = 0; j < composition.length; j++) {
          composition[j] += moles * phase.getComponent(j).getx();
        }
        total += moles;
      }
    }
    if (!(total > 0.0)) {
      return null;
    }
    for (int j = 0; j < composition.length; j++) {
      composition[j] /= total;
    }
    return composition;
  }

  /**
   * Add a water injector. Sm3/day uses the flashed aqueous volume at 15 C and 1.01325 bara.
   *
   * @param name a {@link java.lang.String} object
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface addWaterInjector(String name) {
    Well newWell = new Well(name);
    waterInjector.add(newWell);
    StreamInterface waterInStream = Stream.liquidWellBoundary("waterInStream", "aqueous");
    waterInStream.setFluid(wellFluid(name, "aqueous"));
    // waterInStream.init(0);
    waterInStream.getFluid().setTotalFlowRate(1.0e-1, "kg/sec");
    newWell.setStream(waterInStream);
    return newWell.getStream();
  }

  /**
   * Add a water producer. Sm3/day uses the flashed aqueous volume at 15 C and 1.01325 bara.
   *
   * @param name a {@link java.lang.String} object
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface addWaterProducer(String name) {
    Well newWell = new Well(name);
    waterProducer.add(newWell);
    StreamInterface waterOutStream = Stream.liquidWellBoundary("waterOutStream", "aqueous");
    waterOutStream.setFluid(wellFluid(name, "aqueous"));
    waterOutStream.getFluid().setTotalFlowRate(1.0e-1, "kg/sec");
    newWell.setStream(waterOutStream);
    return newWell.getStream();
  }

  /**
   * Adds a gas injector with the composition of the reservoir gas.
   *
   * <p>
   * An undersaturated reservoir has no gas phase, and the well then gets the composition of another phase. Use
   * {@link #addGasInjector(String, SystemInterface)} for such a reservoir.
   * </p>
   *
   * @param name a {@link java.lang.String} object
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface addGasInjector(String name) {
    return connectGasInjector(name, wellFluid(name, "gas"));
  }

  /**
   * Adds a gas injector with a given composition, for example lean gas into an undersaturated oil reservoir.
   *
   * <p>
   * Components are matched by name. Reservoir components that the injection gas does not contain get zero flow. Only
   * the composition is used: the stream starts at reservoir pressure and temperature and 0.1 kg/sec.
   * </p>
   *
   * @param name well name
   * @param injectionGas fluid with the injection gas composition. It is not changed.
   * @return the injection stream
   * @throws IllegalArgumentException if the injection gas is empty or has a component that the reservoir fluid lacks
   */
  public StreamInterface addGasInjector(String name, SystemInterface injectionGas) {
    double[] composition = new double[thermoSystem.getNumberOfComponents()];
    double total = 0.0;
    for (int i = 0; i < injectionGas.getNumberOfComponents(); i++) {
      double moles = injectionGas.getComponent(i).getNumberOfmoles();
      if (!(moles > 0.0)) {
        continue;
      }
      String component = injectionGas.getComponent(i).getComponentName();
      if (!thermoSystem.hasComponent(component)) {
        throw new IllegalArgumentException("Gas injector " + name + ": add " + component
            + " to the reservoir fluid before setReservoirFluid, for example with a small amount");
      }
      composition[thermoSystem.getComponent(component).getComponentNumber()] += moles;
      total += moles;
    }
    if (!(total > 0.0)) {
      throw new IllegalArgumentException("Gas injector " + name + ": the injection gas has no composition");
    }
    for (int i = 0; i < composition.length; i++) {
      composition[i] /= total;
    }
    SystemInterface fluid = thermoSystem.phaseToSystem(0);
    fluid.setMolarComposition(composition);
    return connectGasInjector(name, fluid);
  }

  /**
   * Adds a gas injector that owns the given fluid.
   *
   * @param name well name
   * @param fluid fluid on the component list of the reservoir
   * @return the injection stream
   */
  private StreamInterface connectGasInjector(String name, SystemInterface fluid) {
    Well newWell = new Well(name);
    gasInjector.add(newWell);
    StreamInterface gasInStream = new Stream("gasInStream");
    gasInStream.setFluid(fluid);
    gasInStream.getFluid().setTotalFlowRate(1.0e-1, "kg/sec");
    newWell.setStream(gasInStream);
    return newWell.getStream();
  }

  /**
   * Creates the start fluid of a well from a reservoir phase.
   *
   * @param wellName well name used in the warning
   * @param phase phase type name: gas, oil or aqueous
   * @return fluid with the composition of the phase, or of the first phase if the reservoir does not have it
   */
  private SystemInterface wellFluid(String wellName, String phase) {
    if (!thermoSystem.hasPhaseType(phase)) {
      logger.warn("Reservoir {} has no {} phase: well {} starts with the composition of the {} phase", getName(), phase,
          wellName, thermoSystem.getPhase(0).getPhaseTypeName());
    }
    return thermoSystem.phaseToSystem(phase);
  }

  /**
   * Returns gas and water injection streams in that order. Exposing these connections makes process graph scheduling
   * wait for upstream injection streams before running the reservoir.
   *
   * @return a new list containing the reservoir's injection streams
   */
  @Override
  public List<StreamInterface> getInletStreams() {
    List<StreamInterface> streams = new ArrayList<StreamInterface>();
    for (Well well : gasInjector) {
      streams.add(well.getStream());
    }
    for (Well well : waterInjector) {
      streams.add(well.getStream());
    }
    return streams;
  }

  /**
   * Returns gas, oil and water production streams in that order. These streams are flashed by {@link #run(UUID)};
   * reporting their ownership prevents a separately registered producer stream from being flashed concurrently with the
   * reservoir by a parallel process scheduler.
   *
   * @return a new list containing the reservoir's production streams
   */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> streams = new ArrayList<StreamInterface>();
    for (Well well : gasProducer) {
      streams.add(well.getStream());
    }
    for (Well well : oilProducer) {
      streams.add(well.getStream());
    }
    for (Well well : waterProducer) {
      streams.add(well.getStream());
    }
    return streams;
  }

  /**
   * Selects the volume basis of the tank. Call this method before {@link #setReservoirFluid}.
   *
   * <p>
   * The default basis is the untranslated EOS volume. Phase densities, stream volume flows and surface rates use the
   * volume correction, so the two bases differ, by about 30 % for SRK water. With this option on, the volumes given to
   * {@link #setReservoirFluid}, the tank volume during {@link #runTransient(double, UUID)} and the volumes in place all
   * use the corrected volume, so a voidage balance from stream rates agrees with the tank.
   * </p>
   *
   * @param useCorrectedVolume true to use the volume-corrected basis
   * @throws IllegalStateException if the reservoir fluid is already set
   */
  public void setUseCorrectedVolume(boolean useCorrectedVolume) {
    if (thermoSystem != null) {
      throw new IllegalStateException("Select the volume basis before setReservoirFluid");
    }
    this.useCorrectedVolume = useCorrectedVolume;
  }

  /**
   * Returns the volume basis of the tank.
   *
   * @return true if the tank uses volume-corrected phase densities
   */
  public boolean isUseCorrectedVolume() {
    return useCorrectedVolume;
  }

  /**
   * Sets the pore volume compressibility used in {@link #runTransient(double, UUID)}.
   *
   * @param compressibility the relative pore volume change per bar, zero (default) for a rigid tank
   */
  public void setRockCompressibility(double compressibility) {
    this.rockCompressibility = requireNonNegative(compressibility, "Rock compressibility");
  }

  /**
   * Gets the pore volume compressibility.
   *
   * @return the relative pore volume change per bar
   */
  public double getRockCompressibility() {
    return rockCompressibility;
  }

  /**
   * Connects a pot aquifer that is always at reservoir pressure.
   *
   * <p>
   * The aquifer delivers {@code volume * compressibility * (initial pressure - pressure)} of water to the pore space.
   * The water is immiscible: it takes up volume but is not part of the reservoir fluid and cannot be produced.
   * </p>
   *
   * @param volume the aquifer pore volume in m3
   * @param compressibility the total compressibility of the aquifer (water and rock) in 1/bar
   */
  public void setPotAquifer(double volume, double compressibility) {
    this.aquiferVolume = requireNonNegative(volume, "Aquifer volume");
    this.aquiferCompressibility = requireNonNegative(compressibility, "Aquifer compressibility");
  }

  /**
   * Gets the net volume of water that has entered the reservoir from the pot aquifer.
   *
   * @return the influx in reservoir m3, negative when the pressure is above the initial pressure
   */
  public double getAquiferInflux() {
    double support = aquiferVolume * aquiferCompressibility;
    return support > 0.0 ? support * (initialReservoirPressure - thermoSystem.getPressure("bara")) : 0.0;
  }

  /**
   * Gets the volume available to the reservoir fluid at the current pressure.
   *
   * @return the initial fluid volume, plus the pore volume change of the rock and minus the aquifer influx, in m3
   */
  public double getFluidPoreVolume() {
    return fluidPoreVolume(thermoSystem.getPressure("bara"));
  }

  /**
   * Calculates the volume available to the reservoir fluid.
   *
   * @param pressure the reservoir pressure in bara
   * @return the volume in m3
   */
  private double fluidPoreVolume(double pressure) {
    double support = reservoirVolume * rockCompressibility + aquiferVolume * aquiferCompressibility;
    return support > 0.0 ? reservoirVolume + support * (pressure - initialReservoirPressure) : reservoirVolume;
  }

  /**
   * Checks an input that cannot be negative.
   *
   * @param value the value
   * @param name the name used in the error text
   * @return the value
   */
  private static double requireNonNegative(double value, String name) {
    if (!Double.isFinite(value) || value < 0.0) {
      throw new IllegalArgumentException(name + " must be finite and not negative");
    }
    return value;
  }

  /**
   * Gets the volume of a phase on the selected basis.
   *
   * @param phase the phase, with physical properties initialized
   * @return the volume in m3
   */
  private double phaseVolume(PhaseInterface phase) {
    return useCorrectedVolume ? phase.getCorrectedVolume() : phase.getVolume("m3");
  }

  /**
   * Flashes the tank fluid at reservoir temperature and a trial pressure.
   *
   * @param pressure the trial pressure in bara
   * @return the fluid volume minus the available pore volume in m3
   */
  private double tankVolumeError(double pressure) {
    thermoSystem.setPressure(pressure);
    new ThermodynamicOperations(thermoSystem).TPflash();
    thermoSystem.initProperties();
    double volume = 0.0;
    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      volume += phaseVolume(thermoSystem.getPhase(i));
    }
    return volume - fluidPoreVolume(pressure);
  }

  /**
   * Finds the pressure where the fluid fills the tank at constant temperature.
   *
   * <p>
   * The rigid tank on the untranslated volume uses the TV flash. The other cases solve for pressure with TP flashes.
   * The fluid volume falls and the pore volume rises with pressure, so there is one solution.
   * </p>
   */
  private void closeTankVolume() {
    boolean rigid = rockCompressibility == 0.0 && aquiferVolume * aquiferCompressibility == 0.0;
    if (rigid && !useCorrectedVolume) {
      new ThermodynamicOperations(thermoSystem).TVflash(reservoirVolume, "m3");
      thermoSystem.initProperties();
      return;
    }
    double tolerance = 1.0e-9 * reservoirVolume;
    double low = thermoSystem.getPressure("bara");
    double lowError = tankVolumeError(low);
    if (Math.abs(lowError) <= tolerance) {
      return;
    }
    // Step towards the solution until the error changes sign.
    double high = low;
    double highError = lowError;
    double factor = 1.02;
    while (lowError * highError > 0.0) {
      low = high;
      lowError = highError;
      high = lowError > 0.0 ? low * factor : low / factor;
      factor *= factor;
      if (!Double.isFinite(high) || high > 1.0e4 || high < 1.0e-3) {
        throw new IllegalStateException("Reservoir " + getName() + ": no pressure closes the tank volume");
      }
      highError = tankVolumeError(high);
    }
    for (int iteration = 0; iteration < 100 && Math.abs(highError) > tolerance; iteration++) {
      // Illinois variant of the false position method, with bisection as a safeguard.
      double trial = high - highError * (high - low) / (highError - lowError);
      if (!(trial > Math.min(low, high) && trial < Math.max(low, high))) {
        trial = 0.5 * (low + high);
      }
      double trialError = tankVolumeError(trial);
      if (trialError * highError < 0.0) {
        low = high;
        lowError = highError;
      } else {
        lowError *= 0.5;
      }
      double step = Math.abs(trial - high);
      high = trial;
      highError = trialError;
      if (step < 1.0e-12 * high) {
        break;
      }
    }
    if (!(Math.abs(highError) <= 1.0e-6 * reservoirVolume)) {
      throw new IllegalStateException("Reservoir " + getName() + ": the tank volume did not close");
    }
  }

  /**
   * getGasInPlace.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getGasInPlace(String unit) {
    SystemInterface locStream = (thermoSystem).clone();
    locStream.setTemperature(288.15);
    locStream.setPressure(ThermodynamicConstantsInterface.referencePressure);
    ThermodynamicOperations ops = new ThermodynamicOperations(locStream);
    ops.TPflash();
    locStream.initProperties();
    double volume = Double.NaN;
    if (locStream.hasPhaseType("gas")) {
      volume = phaseVolume(locStream.getPhase("gas"));
    }
    if (unit.equals("GSm3")) {
      return volume / 1.0e9;
    }
    return volume;
  }

  /**
   * getOilInPlace.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getOilInPlace(String unit) {
    SystemInterface locStream = (thermoSystem).clone();
    locStream.setTemperature(288.15);
    locStream.setPressure(ThermodynamicConstantsInterface.referencePressure);
    ThermodynamicOperations ops = new ThermodynamicOperations(locStream);
    ops.TPflash();
    locStream.initProperties();
    double volume = Double.NaN;
    if (locStream.hasPhaseType("oil")) {
      volume = phaseVolume(locStream.getPhase("oil"));
    }
    if (unit.equals("MSm3")) {
      return volume / 1.0e6;
    }
    return volume;
  }

  /**
   * Gets all gas producers.
   *
   * @return unmodifiable list of the gas producers, in the order they were added
   */
  public List<Well> getGasProducers() {
    return Collections.unmodifiableList(gasProducer);
  }

  /**
   * Gets all oil producers.
   *
   * @return unmodifiable list of the oil producers, in the order they were added
   */
  public List<Well> getOilProducers() {
    return Collections.unmodifiableList(oilProducer);
  }

  /**
   * Gets all water producers.
   *
   * @return unmodifiable list of the water producers, in the order they were added
   */
  public List<Well> getWaterProducers() {
    return Collections.unmodifiableList(waterProducer);
  }

  /**
   * Getter for the field <code>gasProducer</code>.
   *
   * @param i a int
   * @return a {@link neqsim.process.equipment.reservoir.Well} object
   */
  public Well getGasProducer(int i) {
    return gasProducer.get(i);
  }

  /**
   * Getter for the field <code>oilProducer</code>.
   *
   * @param i a int
   * @return a {@link neqsim.process.equipment.reservoir.Well} object
   */
  public Well getOilProducer(int i) {
    return oilProducer.get(i);
  }

  /**
   * Getter for the field <code>oilProducer</code>.
   *
   * @param name a {@link java.lang.String} object
   * @return a {@link neqsim.process.equipment.reservoir.Well} object
   */
  public Well getOilProducer(String name) {
    for (int i = 0; i < oilProducer.size(); i++) {
      if (oilProducer.get(i).getName().equals(name)) {
        return oilProducer.get(i);
      }
    }
    return null;
  }

  /**
   * Getter for the field <code>waterProducer</code>.
   *
   * @param i a int
   * @return a {@link neqsim.process.equipment.reservoir.Well} object
   */
  public Well getWaterProducer(int i) {
    return waterProducer.get(i);
  }

  /**
   * Getter for the field <code>waterInjector</code>.
   *
   * @param i a int
   * @return a {@link neqsim.process.equipment.reservoir.Well} object
   */
  public Well getWaterInjector(int i) {
    return waterInjector.get(i);
  }

  /**
   * Getter for the field <code>gasInjector</code>.
   *
   * @param i a int
   * @return a {@link neqsim.process.equipment.reservoir.Well} object
   */
  public Well getGasInjector(int i) {
    return gasInjector.get(i);
  }

  /**
   * Initializes the tank from phase volumes at reservoir conditions.
   *
   * <p>
   * If a positive water volume requires a new water component, the configured mixing rule is rebuilt for the expanded
   * component list. For custom binary interaction parameters, include water before setting the rule and tuning the
   * parameters so that the tank does not need to rebuild the interaction matrices.
   * </p>
   *
   * <p>
   * The volumes are untranslated EOS volumes unless {@link #setUseCorrectedVolume(boolean)} is on.
   * </p>
   *
   * <p>
   * Each volume is for a phase that the fluid has at its present temperature and pressure. A volume for a phase that
   * the fluid does not have, such as gas in an oil above its bubble point, is left out of the tank with a warning in
   * the log. {@link #getUnusedInitialVolumes()} returns these volumes and {@link #getInitialPhaseVolumes()} the others.
   * </p>
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object
   * @param gasVolume initial gas volume in m3 at reservoir conditions
   * @param oilVolume initial oil volume in m3 at reservoir conditions
   * @param waterVolume initial water volume in m3 at reservoir conditions
   * @throws IllegalArgumentException if a volume is negative or not a finite number, or if no volume is for a phase
   * that the fluid has, so that the tank would be empty
   */
  public void setReservoirFluid(SystemInterface thermoSystem, double gasVolume, double oilVolume, double waterVolume) {
    requireInitialVolume("gas", gasVolume);
    requireInitialVolume("oil", oilVolume);
    requireInitialVolume("water", waterVolume);
    externalReplayWaterVolumeM3 = 0.0;
    this.thermoSystem = thermoSystem;
    this.oilVolume = oilVolume;
    this.gasVolume = gasVolume;
    this.waterVolume = waterVolume;

    ThermodynamicOperations ops = new ThermodynamicOperations(thermoSystem);
    ops.TPflash();

    if (waterVolume > 1e-10 && !thermoSystem.hasPhaseType("aqueous")) {
      boolean newComponent = !thermoSystem.hasComponent("water");
      thermoSystem.addComponent("water", thermoSystem.getTotalNumberOfMoles());
      if (newComponent) {
        // The first flash sized the binary interaction matrices for the dry component list.
        thermoSystem.setMixingRule(thermoSystem.getMixingRule());
      }
      ops.TPflash();
    }

    thermoSystem.initProperties();
    Map<String, Double> flashedVolumes = getVolumeByTankPhase(thermoSystem);
    sortInitialVolumes(flashedVolumes.keySet(), gasVolume, oilVolume, waterVolume);
    SystemInterface thermoSystem2 = thermoSystem.clone();
    thermoSystem.setEmptyFluid();
    for (int j = 0; j < thermoSystem.getNumberOfPhases(); j++) {
      // Two phases of the same type share the given volume in the same ratio as in the flash.
      String tankPhase = getTankPhase(thermoSystem.getPhase(j));
      double relFact = initialPhaseVolumes.get(tankPhase) / flashedVolumes.get(tankPhase);
      for (int i = 0; i < thermoSystem.getPhase(j).getNumberOfComponents(); i++) {
        thermoSystem.addComponent(thermoSystem.getPhase(j).getComponent(i).getComponentNumber(),
            relFact * thermoSystem2.getPhase(j).getComponent(i).getNumberOfMolesInPhase(), j);
      }
    }

    ThermodynamicOperations ops2 = new ThermodynamicOperations(thermoSystem);
    ops2.TPflash();
    thermoSystem.initProperties();
    // Only phases with fluid may add to the tank. An empty volume would make the pressure fall at the first time step.
    reservoirVolume = 0.0;
    for (double phaseVolume : initialPhaseVolumes.values()) {
      reservoirVolume += phaseVolume;
    }
    initialReservoirPressure = thermoSystem.getPressure("bara");

    OOIP = getOilInPlace("Sm3");
    OGIP = getGasInPlace("Sm3");
    lowPressureLimit = 50.0;
    clearProductionHistory();
    recordProductionHistoryPoint();
  }

  /**
   * Checks one initial volume.
   *
   * @param name phase name for the message
   * @param volume volume in m3
   * @throws IllegalArgumentException if the volume is negative or not a finite number
   */
  private void requireInitialVolume(String name, double volume) {
    if (!(volume >= 0.0) || Double.isInfinite(volume)) {
      throw new IllegalArgumentException("Reservoir " + getName() + ": the initial " + name
          + " volume must be a finite number of zero or higher, but is " + volume + " m3");
    }
  }

  /**
   * Finds the initial volume that a phase belongs to. Every phase that is not oil or aqueous counts as gas.
   *
   * @param phase phase of the reservoir fluid
   * @return gas, oil or aqueous
   */
  private static String getTankPhase(PhaseInterface phase) {
    String phaseType = phase.getPhaseTypeName();
    return phaseType.equals("oil") || phaseType.equals("aqueous") ? phaseType : "gas";
  }

  /**
   * Adds the phase volumes of a fluid for gas, oil and aqueous.
   *
   * @param fluid flashed reservoir fluid
   * @return volume in m3 for each of the three that the fluid has
   */
  private Map<String, Double> getVolumeByTankPhase(SystemInterface fluid) {
    Map<String, Double> volumes = new LinkedHashMap<>();
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      volumes.merge(getTankPhase(fluid.getPhase(i)), phaseVolume(fluid.getPhase(i)), Double::sum);
    }
    return volumes;
  }

  /**
   * Splits the given volumes into those for phases that the fluid has and those without a phase.
   *
   * @param phaseNames phases that the fluid has: gas, oil or aqueous
   * @param gasVolume given gas volume in m3
   * @param oilVolume given oil volume in m3
   * @param waterVolume given water volume in m3
   * @throws IllegalArgumentException if no phase gets a volume
   */
  private void sortInitialVolumes(Set<String> phaseNames, double gasVolume, double oilVolume, double waterVolume) {
    initialPhaseVolumes = new LinkedHashMap<>();
    unusedInitialVolumes = new LinkedHashMap<>();
    sortInitialVolume("gas", gasVolume, phaseNames.contains("gas"));
    sortInitialVolume("oil", oilVolume, phaseNames.contains("oil"));
    sortInitialVolume("aqueous", waterVolume, phaseNames.contains("aqueous"));

    String state = String.format(Locale.ROOT, "%.1f bara and %.1f C", thermoSystem.getPressure("bara"),
        thermoSystem.getTemperature("C"));
    if (initialPhaseVolumes.values().stream().noneMatch(volume -> volume > 0.0)) {
      throw new IllegalArgumentException("Reservoir " + getName() + " would be empty: the fluid has the phases "
          + phaseNames + " at " + state + ", but the volumes in m3 are gas " + gasVolume + ", oil " + oilVolume
          + " and water " + waterVolume + ". Give a volume for a phase that the fluid has.");
    }
    for (Map.Entry<String, Double> unused : unusedInitialVolumes.entrySet()) {
      logger.warn("Reservoir {}: the fluid has no {} phase at {}, so the given volume of {} m3 is not used", getName(),
          unused.getKey(), state, unused.getValue());
    }
  }

  /**
   * Stores one given volume as used or unused.
   *
   * @param phase phase type name
   * @param volume given volume in m3
   * @param present true if the fluid has the phase
   */
  private void sortInitialVolume(String phase, double volume, boolean present) {
    if (present) {
      initialPhaseVolumes.put(phase, volume);
    } else if (volume > 0.0) {
      unusedInitialVolumes.put(phase, volume);
    }
  }

  /**
   * Gets the initial volume of each phase in the tank.
   *
   * @return volume in m3 at reservoir conditions by phase type name: gas, oil and aqueous
   */
  public Map<String, Double> getInitialPhaseVolumes() {
    return new LinkedHashMap<>(initialPhaseVolumes);
  }

  /**
   * Gets the initial volumes that were given for a phase that the fluid did not have. They are not a part of the tank.
   *
   * @return volume in m3 by phase type name, empty if every given volume is used
   */
  public Map<String, Double> getUnusedInitialVolumes() {
    return new LinkedHashMap<>(unusedInitialVolumes);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    // System.out.println("gas volume " + thermoSystem.getPhase("gas").getVolume("m3"));
    // System.out.println("oil volume " + thermoSystem.getPhase("oil").getVolume("m3"));
    // System.out.println("water volume " + thermoSystem.getPhase("aqueous").getVolume("m3"));

    for (int i = 0; i < gasProducer.size(); i++) {
      gasProducer.get(i).getStream().run(id);
    }
    for (int i = 0; i < oilProducer.size(); i++) {
      oilProducer.get(i).getStream().run(id);
    }
    for (int i = 0; i < waterInjector.size(); i++) {
      waterInjector.get(i).getStream().run(id);
    }
    for (int i = 0; i < waterProducer.size(); i++) {
      waterProducer.get(i).getStream().run(id);
    }
    for (int i = 0; i < gasInjector.size(); i++) {
      gasInjector.get(i).getStream().run(id);
    }

    // gasOutStream.setFluid(wellFluid(name, "gas"));
    // gasOutStream.run(id);

    setCalculationIdentifier(id);
  }

  /**
   * GORprodution.
   *
   * @return a double
   */
  public double GORprodution() {
    double GOR = 0.0;
    double flow = 0.0;
    for (int i = 0; i < gasProducer.size(); i++) {
      flow += gasProducer.get(i).getStream().getFluid().getTotalNumberOfMoles();
      GOR += gasProducer.get(i).getGOR() * gasProducer.get(i).getStream().getFluid().getTotalNumberOfMoles();
    }
    for (int i = 0; i < oilProducer.size(); i++) {
      flow += oilProducer.get(i).getStream().getFluid().getTotalNumberOfMoles();
      GOR += oilProducer.get(i).getGOR() * oilProducer.get(i).getStream().getFluid().getTotalNumberOfMoles();
    }
    return GOR / flow;
  }

  /**
   * getGasProdution.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getGasProdution(String unit) {
    double volume = 0.0;
    for (int i = 0; i < gasProducer.size(); i++) {
      volume += gasProducer.get(i).getStdGasProduction();
    }
    for (int i = 0; i < oilProducer.size(); i++) {
      volume += oilProducer.get(i).getStdGasProduction();
    }
    if (unit.equals("Sm3/sec")) {
    } else if (unit.equals("Sm3/day")) {
      volume = volume * 60.0 * 60 * 24;
    }
    return volume;
  }

  /**
   * getOilProdution.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getOilProdution(String unit) {
    double volume = 0.0;
    for (int i = 0; i < gasProducer.size(); i++) {
      volume += gasProducer.get(i).getStdOilProduction();
    }
    for (int i = 0; i < oilProducer.size(); i++) {
      volume += oilProducer.get(i).getStdOilProduction();
    }
    if (unit.equals("Sm3/sec")) {
    } else if (unit.equals("Sm3/day")) {
      volume = volume * 60.0 * 60 * 24;
    }
    return volume;
  }

  /**
   * getWaterProdution.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getWaterProdution(String unit) {
    double volume = 0.0;
    for (int i = 0; i < gasProducer.size(); i++) {
      volume += gasProducer.get(i).getStdWaterProduction();
    }
    for (int i = 0; i < oilProducer.size(); i++) {
      volume += oilProducer.get(i).getStdWaterProduction();
    }
    for (int i = 0; i < waterProducer.size(); i++) {
      volume += waterProducer.get(i).getStdWaterProduction();
    }
    if (unit.equals("Sm3/sec")) {
    } else if (unit.equals("Sm3/day")) {
      volume = volume * 60.0 * 60 * 24;
    } else if (unit.equals("Sm3/hr")) {
      volume = volume * 60.0 * 60;
    }
    return volume;
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (componentHistoryReplayUsed) {
      throw new IllegalStateException("A component-replay tank cannot resume stream-based production accounting");
    }
    increaseTime(dt);
    if (thermoSystem.getPressure("bara") < lowPressureLimit) {
      if (!lowPressureLimitReached) {
        logger.warn(
            "Reservoir {} pressure {} bara is below the low pressure limit {} bara: production is stopped, and the "
                + "well streams keep their last rate; lower it with setLowPressureLimit(...) to keep producing",
            getName(), thermoSystem.getPressure("bara"), lowPressureLimit);
      }
      lowPressureLimitReached = true;
      setCalculationIdentifier(id);
      return;
    }
    gasProductionTotal += getGasProdution("Sm3/sec") * dt;
    oilProductionTotal += getOilProdution("Sm3/sec") * dt;
    waterProductionTotal += getWaterProdution("Sm3/sec") * dt;
    thermoSystem.init(0);
    for (int i = 0; i < thermoSystem.getPhase(0).getNumberOfComponents(); i++) {
      // thermoSystem.addComponent(i, -10000000000.001);
      for (int k = 0; k < gasProducer.size(); k++) {
        thermoSystem.addComponent(i,
            -gasProducer.get(k).getStream().getFluid().getComponent(i).getNumberOfmoles() * dt);
      }

      for (int k = 0; k < oilProducer.size(); k++) {
        thermoSystem.addComponent(i,
            -oilProducer.get(k).getStream().getFluid().getComponent(i).getNumberOfmoles() * dt);
      }

      for (int k = 0; k < waterInjector.size(); k++) {
        thermoSystem.addComponent(i,
            waterInjector.get(k).getStream().getFluid().getComponent(i).getNumberOfmoles() * dt);
      }
      for (int k = 0; k < waterProducer.size(); k++) {
        thermoSystem.addComponent(i,
            -waterProducer.get(k).getStream().getFluid().getComponent(i).getNumberOfmoles() * dt);
      }
      for (int k = 0; k < gasInjector.size(); k++) {
        thermoSystem.addComponent(i, gasInjector.get(k).getStream().getFluid().getComponent(i).getNumberOfmoles() * dt);
      }
    }

    closeTankVolume();

    /*
     * if (thermoSystem.hasPhaseType("gas")) System.out.println("gas volume " +
     * thermoSystem.getPhase("gas").getVolume("m3")); if (thermoSystem.hasPhaseType("oil"))
     * System.out.println("oil volume " + thermoSystem.getPhase("oil").getVolume("m3")); if
     * (thermoSystem.hasPhaseType("aqueous")) System.out.println("water volume " +
     * thermoSystem.getPhase("aqueous").getVolume("m3"));
     */
    // System.out.println("pressure " + thermoSystem.getPressure("bara"));

    if (thermoSystem.hasPhaseType("gas")) {
      for (int k = 0; k < gasProducer.size(); k++) {
        gasProducer.get(k).getStream().getFluid()
            .setMolarComposition(thermoSystem.getPhase("gas").getMolarComposition());
        gasProducer.get(k).getStream().run(id);
      }
    }
    for (Well well : oilProducer) {
      double[] composition = null;
      if (well.getFractionalFlow() != null) {
        composition = flowingComposition(well.getFractionalFlow());
      } else if (thermoSystem.hasPhaseType("oil")) {
        composition = thermoSystem.getPhase("oil").getMolarComposition();
      }
      if (composition != null) {
        well.getStream().getFluid().setMolarComposition(composition);
        well.getStream().run(id);
      }
    }
    /*
     * if(thermoSystem.hasPhaseType("aqueous")) { for (int k = 0; k < waterInjector.size(); k++) {
     * waterInjector.get(k).getStream().getFluid()
     * .setMolarComposition(thermoSystem.getPhase("aqueous").getMolarComposition());
     * waterInjector.get(k).getStream().run(); }
     */
    for (int k = 0; k < waterInjector.size(); k++) {
      waterInjector.get(k).getStream().run(id);
    }
    for (int k = 0; k < waterProducer.size(); k++) {
      waterProducer.get(k).getStream().run(id);
    }
    for (int k = 0; k < gasInjector.size(); k++) {
      gasInjector.get(k).getStream().run(id);
    }
    /*
     * double totalVolume = 0; for (int i = 0; i < getReservoirFluid().getNumberOfPhases(); i++) { totalVolume +=
     * getReservoirFluid().getPhase(i).getVolume("m3"); } System.out.println("tot volume " + totalVolume/1.0e6 +
     * " gas volume "+
     */

    // getReservoirFluid().getPhase("gas").getVolume("m3")/1.0e6 + " oil volume "+
    // getReservoirFluid().getPhase("oil").getVolume("m3")/1.0e6 + " water volume "+
    // getReservoirFluid().getPhase("aqueous").getVolume("m3")/1.0e6);
    // oilOutStream.getFluid().setMolarComposition(thermoSystem.getPhase("oil").getMolarComposition());
    // oilOutStream.run(id);

    // thermoSystem.display();
    for (int k = 0; k < gasProducer.size(); k++) {
      gasProducer.get(k).getStream().getFluid().setPressure(thermoSystem.getPressure());
    }

    for (int k = 0; k < oilProducer.size(); k++) {
      oilProducer.get(k).getStream().getFluid().setPressure(thermoSystem.getPressure());
    }

    for (int k = 0; k < waterInjector.size(); k++) {
      waterInjector.get(k).getStream().setPressure(thermoSystem.getPressure());
    }
    for (int k = 0; k < waterProducer.size(); k++) {
      waterProducer.get(k).getStream().setPressure(thermoSystem.getPressure());
    }
    for (int k = 0; k < gasInjector.size(); k++) {
      gasInjector.get(k).getStream().setPressure(thermoSystem.getPressure());
    }
    recordProductionHistoryPoint();
    setCalculationIdentifier(id);
  }

  /**
   * Replays measured component amounts through the existing isothermal, fixed-volume tank TV flash.
   *
   * <p>
   * Amounts are mol per interval, in {@link SystemInterface#getComponentNames()} order, not flow rates or surface
   * volumes. Injection is mixed before withdrawal for the interval inventory check. Use a dedicated tank with no
   * connected wells and production-history recording disabled: surface production counters cannot be reconstructed from
   * component amounts without a separator protocol. This path does not apply the stream production pressure cutoff. All
   * checks and flashes run on a deep copy; rejection leaves fluid, time and calculation identity intact.
   * </p>
   *
   * @param dt interval duration in seconds, strictly positive
   * @param producedMoles nonnegative component amounts withdrawn during the interval
   * @param injectedMoles nonnegative component amounts injected during the interval
   * @param id accepted calculation identity
   * @throws IllegalArgumentException if inputs are invalid or a component inventory is overdrawn
   * @throws IllegalStateException if setup is incompatible or the flash fails conservation/volume checks
   */
  public void advanceComponentAmounts(double dt, double[] producedMoles, double[] injectedMoles, UUID id) {
    advanceComponentAmounts(dt, producedMoles, injectedMoles, externalReplayWaterVolumeM3, id);
  }

  /**
   * Replays component amounts with an explicitly segregated, immiscible external water volume.
   *
   * <p>
   * The external water occupies pore space but is not mixed into the tracked EOS inventory. It cannot be produced
   * through the component schedule. The caller must supply its complete cumulative volume on every step; this is not an
   * incremental injection amount. This overload supports an immiscible aquifer approximation, not compositional water
   * mixing, water chemistry, rock expansion or a change in total pore volume.
   * </p>
   *
   * @param dt interval duration in seconds
   * @param producedMoles nonnegative tracked component withdrawals in mol
   * @param injectedMoles nonnegative tracked component injections in mol
   * @param externalWaterVolumeM3 cumulative segregated water occupying the fixed pore volume, reservoir m3
   * @param id accepted calculation identity
   * @throws IllegalArgumentException if amounts or the remaining tracked-fluid volume are invalid
   * @throws IllegalStateException if setup or conservation checks fail, or if corrected volume, rock compressibility or
   * a pot aquifer is in use
   */
  public void advanceComponentAmounts(double dt, double[] producedMoles, double[] injectedMoles,
      double externalWaterVolumeM3, UUID id) {
    if (thermoSystem == null || recordProductionHistory || !getInletStreams().isEmpty() || !getOutletStreams().isEmpty()
        || !(reservoirVolume > 0.0) || !Double.isFinite(reservoirVolume)) {
      throw new IllegalStateException("Component replay requires an initialized dedicated tank, no wells and "
          + "setRecordProductionHistory(false)");
    }
    if (useCorrectedVolume || rockCompressibility > 0.0 || aquiferVolume * aquiferCompressibility > 0.0) {
      throw new IllegalStateException(
          "Component replay supports only a rigid tank on the untranslated volume without a pot aquifer");
    }
    double trackedVolume = reservoirVolume - externalWaterVolumeM3;
    if (!Double.isFinite(externalWaterVolumeM3) || externalWaterVolumeM3 < 0.0 || !(trackedVolume > 0.0)) {
      throw new IllegalArgumentException("Segregated water must be nonnegative and smaller than total pore volume");
    }
    int count = thermoSystem.getNumberOfComponents();
    if (!Double.isFinite(dt) || dt <= 0.0 || !Double.isFinite(getTime() + dt) || id == null || producedMoles == null
        || injectedMoles == null || producedMoles.length != count || injectedMoles.length != count) {
      throw new IllegalArgumentException("Positive finite duration, identity and one amount per component required");
    }
    double[] remaining = new double[count];
    double total = 0.0;
    for (int i = 0; i < count; i++) {
      double available = thermoSystem.getComponent(i).getNumberOfmoles() + injectedMoles[i];
      remaining[i] = available - producedMoles[i];
      if (!Double.isFinite(producedMoles[i]) || producedMoles[i] < 0.0 || !Double.isFinite(injectedMoles[i])
          || injectedMoles[i] < 0.0 || !Double.isFinite(remaining[i]) || remaining[i] < 0.0) {
        throw new IllegalArgumentException("Invalid or overdrawn component: " + thermoSystem.getComponentNames()[i]);
      }
      total += remaining[i];
    }
    if (!Double.isFinite(total) || total <= 0.0) {
      throw new IllegalArgumentException("The replay interval must retain a positive finite tank inventory");
    }
    SystemInterface candidate = SerializationUtils.clone(thermoSystem);
    for (int i = 0; i < count; i++) {
      candidate.addComponent(i, remaining[i] - candidate.getComponent(i).getNumberOfmoles());
    }
    new ThermodynamicOperations(candidate).TVflash(trackedVolume, "m3");
    candidate.initProperties();
    if (!Double.isFinite(candidate.getPressure()) || candidate.getPressure() <= 0.0
        || !Double.isFinite(candidate.getVolume("m3"))
        || Math.abs(candidate.getVolume("m3") - trackedVolume) > trackedVolume * 1.0e-7
        || Math.abs(candidate.getTemperature() - thermoSystem.getTemperature()) > 1.0e-8) {
      throw new IllegalStateException("Component replay TV flash did not close the isothermal tank volume");
    }
    for (int i = 0; i < count; i++) {
      double actual = candidate.getComponent(i).getNumberOfmoles();
      if (!Double.isFinite(actual) || Math.abs(actual - remaining[i]) > 1.0e-8 * Math.max(1.0, remaining[i])) {
        throw new IllegalStateException("Component replay flash did not conserve " + candidate.getComponentNames()[i]);
      }
    }
    thermoSystem = candidate;
    externalReplayWaterVolumeM3 = externalWaterVolumeM3;
    componentHistoryReplayUsed = true;
    clearProductionHistory();
    increaseTime(dt);
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    thermoSystem.display();
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    neqsim.thermo.system.SystemInterface testSystem = new neqsim.thermo.system.SystemSrkEos((273.15 + 100.0), 200.00);
    testSystem.addComponent("nitrogen", 0.100);
    testSystem.addComponent("methane", 30.00);
    testSystem.addComponent("ethane", 1.0);
    testSystem.addComponent("propane", 1.0);
    testSystem.addComponent("i-butane", 1.0);
    testSystem.addComponent("n-butane", 1.0);
    testSystem.addComponent("n-hexane", 0.1);
    testSystem.addComponent("n-heptane", 0.1);
    testSystem.addComponent("n-nonane", 1.0);
    testSystem.addComponent("nC10", 1.0);
    testSystem.addComponent("nC12", 3.0);
    testSystem.addComponent("nC15", 3.0);
    testSystem.addComponent("nC20", 3.0);
    testSystem.addComponent("water", 11.0);
    testSystem.setMixingRule(2);
    testSystem.setMultiPhaseCheck(true);

    SimpleReservoir reservoirOps = new SimpleReservoir("Well 1 reservoir");
    reservoirOps.setReservoirFluid(testSystem, 5.0 * 1e7, 552.0 * 1e6, 10.0e6);

    StreamInterface producedOilStream = reservoirOps.addOilProducer("oilproducer_1");
    StreamInterface injectorGasStream = reservoirOps.addGasInjector("gasproducer_1");
    StreamInterface producedGasStream = reservoirOps.addGasProducer("SLP_A32562G");
    StreamInterface waterInjectorStream = reservoirOps.addWaterInjector("SLP_WI32562O");

    neqsim.process.processmodel.ProcessSystem operations = new neqsim.process.processmodel.ProcessSystem();
    operations.add(reservoirOps);
    // operations.save("c:/temp/resmode1.neqsim");

    System.out.println("gas in place (GIP) " + reservoirOps.getGasInPlace("GSm3") + " GSm3");
    System.out.println("oil in place (OIP) " + reservoirOps.getOilInPlace("MSm3") + " MSm3");

    // StreamInterface producedGasStream =
    // reservoirOps.addGasProducer("SLP_A32562G");
    producedGasStream.setFlowRate(0.01, "MSm3/day");

    // StreamInterface injectorGasStream =
    // reservoirOps.addGasInjector("SLP_A32562GI");
    injectorGasStream.setFlowRate(0.01, "MSm3/day");
    // injectorGasStream.getFluid().setMolarComposition(.new double[0.1, 0.1]);

    // StreamInterface producedGasStream2 =
    // reservoirOps.addGasProducer("SLP_A32562G2");
    // producedGasStream2.setFlowRate(0.011, "MSm3/hr");

    producedOilStream.setFlowRate(50000000.0, "kg/day");

    waterInjectorStream.setFlowRate(12100000.0, "kg/day");

    // StreamInterface producedGasStream = reservoirOps.getGasOutStream();
    // producedGasStream.setFlowRate(1.0e-3, "MSm3/day");

    // StreamInterface producedOilStream = reservoirOps.getOilOutStream();
    // producedOilStream.setFlowRate(1500000.0, "kg/hr");

    reservoirOps.run();

    reservoirOps.runTransient(60 * 60 * 24 * 3);
    for (int i = 0; i < 1; i++) {
      reservoirOps.runTransient(60 * 60 * 24 * 15);
      System.out.println("water volume" + reservoirOps.getReservoirFluid().getPhase("aqueous").getVolume("m3") / 1.0e6);
      System.out.println("oil production  total" + reservoirOps.getOilProductionTotal("Sm3") + " Sm3");
      System.out.println("total produced  " + reservoirOps.getProductionTotal("MSm3 oe") + " MSm3 oe");
      if (reservoirOps.getFluid().getPressure() < 50.0) {
        break;
      }
    }
    System.out.println("GOR gas  " + reservoirOps.getGasProducer(0).getGOR());
    // System.out.println("GOR oil " + reservoirOps.getOilProducer(0).getGOR());
    System.out.println("GOR production " + reservoirOps.GORprodution());

    // System.out.println("GOR oil " + reservoirOps.getOilProducer(0).getGOR());

    System.out.println("gas production  " + reservoirOps.getGasProdution("Sm3/day") + " Sm3/day");
    System.out.println("oil production  " + reservoirOps.getOilProdution("Sm3/day") + " Sm3/day");

    System.out.println("oil production  total" + reservoirOps.getOilProductionTotal("Sm3") + " Sm3");

    // reservoirOps.runTransient(60 * 60 * 24 * 365);
    // reservoirOps.runTransient(60 * 60 * 24 * 365);
    // reservoirOps.runTransient(60 * 60 * 24 * 365);
    System.out.println("gas production  total" + reservoirOps.getGasProductionTotal("GSm3") + " GSm3");

    System.out.println("oil production  total" + reservoirOps.getOilProductionTotal("MSm3") + " MSm3");
    System.out.println("gas in place (GIP) " + reservoirOps.getGasInPlace("GSm3") + " GSm3");
    System.out.println("oil in place (OIP) " + reservoirOps.getOilInPlace("MSm3") + " MSm3");
    System.out.println("original oil in place (OOIP) " + reservoirOps.getOOIP("MSm3") + " MSm3");
    System.out.println("original gas in place (OGIP) " + reservoirOps.getOGIP("GSm3") + " GSm3");

    // reservoirOps.runTransient(60 * 60 * 24 * 365);
    // producedGasStream.setFlowRate(4.0, "MSm3/day");
    // producedOilStream.setFlowRate(1.0, "kg/hr");

    for (int i = 0; i < 300; i++) {
      // reservoirOps.runTransient(60 * 60 * 24 * 365);
    }
    System.out.println("oil flow " + producedOilStream.getFlowRate("kg/hr"));

    AdiabaticTwoPhasePipe testPipe = new AdiabaticTwoPhasePipe("testPipe", producedOilStream);
    testPipe.setLength(3300.0);
    testPipe.setInletElevation(0.0);
    testPipe.setOutletElevation(2200.0);
    testPipe.setDiameter(2.69);
    testPipe.setPressureOutLimit(80.0);
    testPipe.setFlowLimit(producedOilStream.getFlowRate("kg/hr") * 0.4, "kg/hr");
    testPipe.setOutletTemperature(273.15 + 50.0);
    testPipe.run();
    System.out.println(" flow limit " + producedOilStream.getFlowRate("kg/hr") * 0.4);
    System.out.println("oil flow " + producedOilStream.getFlowRate("kg/hr"));
    // testPipe.getOutStream().displayResult();

    for (int i = 0; i < 60; i++) {
      reservoirOps.runTransient(60 * 60 * 24 * 25);
      testPipe.run();
      System.out.println(
          "oil flow " + producedOilStream.getFlowRate("kg/hr") + " pressure " + producedOilStream.getPressure("bara")
              + " pipe out pres " + testPipe.getOutletStream().getFluid().getPressure());
    }
  }

  /**
   * Getter for the field <code>gasProductionTotal</code>.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getGasProductionTotal(String unit) {
    if (unit.equals("MSm3")) {
      return gasProductionTotal / 1e6;
    }
    if (unit.equals("GSm3")) {
      return gasProductionTotal / 1e9;
    }
    return gasProductionTotal;
  }

  /**
   * Getter for the field <code>oilProductionTotal</code>.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getOilProductionTotal(String unit) {
    if (unit.equals("MSm3")) {
      return oilProductionTotal / 1e6;
    }
    return oilProductionTotal;
  }

  /**
   * getProductionTotal.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getProductionTotal(String unit) {
    double prod = getOilProductionTotal("Sm3") + getGasProductionTotal("Sm3") / 1.0e3;
    if (unit.equals("MSm3 oe")) {
      return prod / 1e6;
    }
    return prod;
  }

  /**
   * getOOIP.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getOOIP(String unit) {
    if (unit.equals("MSm3")) {
      return OOIP / 1.0e6;
    }
    return OOIP;
  }

  /**
   * getOGIP.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getOGIP(String unit) {
    if (unit.equals("GSm3")) {
      return OGIP / 1.0e9;
    }
    return OGIP;
  }

  /** {@inheritDoc} */
  @Override
  public double getTime() {
    return time;
  }

  /**
   * Sets the reservoir pressure where production and injection stop. The default is 50 bara. The well streams keep
   * their last rate after the stop, so check {@link #isLowPressureLimitReached()} before they are used downstream.
   *
   * @param value a double
   * @param unit a {@link java.lang.String} object
   */
  public void setLowPressureLimit(double value, String unit) {
    PressureUnit conver = new PressureUnit(value, unit);
    lowPressureLimit = conver.getValue("bara");
  }

  /**
   * Getter for the field <code>lowPressureLimit</code>.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getLowPressureLimit(String unit) {
    PressureUnit conver = new PressureUnit(lowPressureLimit, "bara");
    return conver.getValue(unit);
  }

  /**
   * Tells whether a transient step was skipped because the pressure fell below the low pressure limit.
   *
   * @return true if production stopped at the low pressure limit
   */
  public boolean isLowPressureLimitReached() {
    return lowPressureLimitReached;
  }

  // ============================================================
  // Production-history surveillance support
  // ============================================================

  /**
   * Enable or disable recording of the pressure/production surveillance history during transient runs.
   *
   * @param record {@code true} to record the history (default), {@code false} to disable
   */
  public void setRecordProductionHistory(boolean record) {
    if (record && componentHistoryReplayUsed) {
      throw new IllegalStateException("Surface production recording is unavailable after component replay");
    }
    this.recordProductionHistory = record;
  }

  /**
   * Clear the recorded pressure/production surveillance history.
   */
  public void clearProductionHistory() {
    timeHistory.clear();
    pressureHistory.clear();
    gasProductionHistory.clear();
    oilProductionHistory.clear();
    waterProductionHistory.clear();
  }

  /**
   * Record the current time, average reservoir pressure and cumulative production to the surveillance history.
   *
   * <p>
   * Called automatically at initialization and after each transient step when recording is enabled.
   * </p>
   */
  public void recordProductionHistoryPoint() {
    if (!recordProductionHistory || thermoSystem == null) {
      return;
    }
    timeHistory.add(getTime());
    pressureHistory.add(thermoSystem.getPressure("bara"));
    gasProductionHistory.add(gasProductionTotal);
    oilProductionHistory.add(oilProductionTotal);
    waterProductionHistory.add(waterProductionTotal);
  }

  /**
   * Get the recorded reservoir-time history.
   *
   * @return array of times (s) at each recorded point
   */
  public double[] getTimeHistory() {
    return toArray(timeHistory);
  }

  /**
   * Get the recorded average-reservoir-pressure history.
   *
   * @return array of pressures (bara) at each recorded point
   */
  public double[] getPressureHistory() {
    return toArray(pressureHistory);
  }

  /**
   * Get the recorded cumulative gas-production history.
   *
   * @return array of cumulative gas produced (Sm3) at each recorded point
   */
  public double[] getGasProductionHistory() {
    return toArray(gasProductionHistory);
  }

  /**
   * Get the recorded cumulative oil-production history.
   *
   * @return array of cumulative oil produced (Sm3) at each recorded point
   */
  public double[] getOilProductionHistory() {
    return toArray(oilProductionHistory);
  }

  /**
   * Get the recorded cumulative water-production history.
   *
   * @return array of cumulative water produced (Sm3) at each recorded point
   */
  public double[] getWaterProductionHistory() {
    return toArray(waterProductionHistory);
  }

  /**
   * Get the cumulative water produced at surface conditions.
   *
   * @param unit "Sm3" or "MSm3"
   * @return cumulative water production
   */
  public double getWaterProductionTotal(String unit) {
    if (unit.equals("MSm3")) {
      return waterProductionTotal / 1.0e6;
    }
    return waterProductionTotal;
  }

  /**
   * Reservoir temperature of the current fluid.
   *
   * @param unit "K" or "C"
   * @return reservoir temperature
   */
  public double getReservoirTemperature(String unit) {
    return thermoSystem.getTemperature(unit);
  }

  /**
   * Gas specific gravity (air = 1.0) of the reservoir gas phase, or of the total fluid when no gas phase is present.
   *
   * @return gas specific gravity (dimensionless)
   */
  public double getGasGravity() {
    double airMolarMass = 28.9647;
    if (thermoSystem.hasPhaseType("gas")) {
      return thermoSystem.getPhase("gas").getMolarMass("gr/mol") / airMolarMass;
    }
    return thermoSystem.getMolarMass("gr/mol") / airMolarMass;
  }

  /**
   * Create a reservoir-surveillance analyser bound to this reservoir.
   *
   * <p>
   * The returned {@link ReservoirSurveillance} runs analytical (inverse) material balance, decline-curve fitting and
   * aquifer-influx calculations on the recorded pressure/production history.
   * </p>
   *
   * @return a {@link ReservoirSurveillance} bound to this reservoir
   */
  public ReservoirSurveillance getSurveillance() {
    return new ReservoirSurveillance(this);
  }

  /**
   * Convert a list of doubles to a primitive array.
   *
   * @param list the list to convert
   * @return primitive double array
   */
  private static double[] toArray(ArrayList<Double> list) {
    double[] out = new double[list.size()];
    for (int i = 0; i < list.size(); i++) {
      out[i] = list.get(i);
    }
    return out;
  }
}
