package neqsim.process.equipment.tank;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.design.AutoSizeable;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.tank.TankMechanicalDesign;
import neqsim.process.util.monitor.TankResponse;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Tank class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class Tank extends ProcessEquipmentBaseClass implements AutoSizeable, CapacityConstrainedEquipment {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Tank.class);

  /** Mechanical design for the tank. */
  private TankMechanicalDesign mechanicalDesign;

  /** Whether tank has been auto-sized. */
  private boolean autoSized = false;

  /** Design liquid level (fraction). */
  private double designLiquidLevel = 0.5;

  /** Design liquid residence time (seconds). */
  private double designResidenceTime = 300.0;

  /** Design volume (m3). */
  private double designVolume = 0.0;

  /** Minimum residence time allowed (seconds). */
  private double minResidenceTime = 60.0;

  /** Maximum liquid level allowed (fraction). */
  private double maxLiquidLevel = 0.9;

  /** Minimum liquid level allowed (fraction). */
  private double minLiquidLevel = 0.1;

  /** Tank capacity constraints map. */
  private java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> tankCapacityConstraints = new java.util.LinkedHashMap<String, neqsim.process.equipment.capacity.CapacityConstraint>();

  /** Whether capacity analysis is enabled. */
  private boolean tankCapacityAnalysisEnabled = false;

  SystemInterface thermoSystem;
  SystemInterface gasSystem;
  SystemInterface waterSystem;
  SystemInterface liquidSystem;
  SystemInterface thermoSystemCloned;
  Stream gasOutStream;
  Stream liquidOutStream;
  private int numberOfInputStreams = 0;
  Mixer inletStreamMixer = new Mixer("Separator Inlet Stream Mixer");
  private double efficiency = 1.0;
  private double liquidCarryoverFraction = 0.0;
  private double gasCarryunderFraction = 0.0;
  private double volume = 136000.0;
  double steelWallTemperature = 298.15;
  double steelWallMass = 1840.0 * 1000.0;
  double steelWallArea = 15613.0;
  double heatTransferNumber = 5.0;
  double steelCp = 450.0;

  double separatorLength = 40.0;
  double separatorDiameter = 60.0;
  private boolean geometryConfigured;
  double liquidVolume = 235.0;
  double gasVolume = 15.0;

  private double liquidLevel = liquidVolume / (liquidVolume + gasVolume);

  /** Liquid content of a tank with an open vent, or null for a closed vessel with a fixed volume. */
  private VentedTankInventory ventedInventory;

  /**
   * Constructor for Tank.
   *
   * @param name name of tank
   */
  public Tank(String name) {
    super(name);
    setCalculateSteadyState(true);
    initMechanicalDesign();
  }

  /**
   * Constructor for Tank.
   *
   * @param name a {@link java.lang.String} object
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public Tank(String name, StreamInterface inletStream) {
    this(name);
    setInletStream(inletStream);
  }

  /** {@inheritDoc} */
  @Override
  public TankMechanicalDesign getMechanicalDesign() {
    return mechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    mechanicalDesign = new TankMechanicalDesign(this);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns the tank's internal fluid, so that {@link #getPressure()}, {@link #getTemperature()} and
   * {@link #getFluid()} reflect the vessel state computed by {@link #run(UUID)} / {@link #runTransient(double, UUID)},
   * instead of the base class default of {@code null}.
   * </p>
   */
  @Override
  public SystemInterface getThermoSystem() {
    return thermoSystem;
  }

  /**
   * setInletStream.
   *
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setInletStream(StreamInterface inletStream) {
    inletStreamMixer.addStream(inletStream);
    thermoSystem = inletStream.getThermoSystem().clone();
    gasSystem = thermoSystem.phaseToSystem(thermoSystem.getPhases()[0]);
    gasOutStream = new Stream("gasOutStream", gasSystem);

    thermoSystem = inletStream.getThermoSystem().clone();
    liquidSystem = thermoSystem.phaseToSystem(thermoSystem.getPhases()[1]);
    liquidOutStream = new Stream("liquidOutStream", liquidSystem);
  }

  /**
   * Getter for the field <code>separatorDiameter</code>.
   *
   * <p>
   * This, together with {@link #getSeparatorLength()}, defines the fixed total volume (liquidVolume + gasVolume) used
   * by {@link #run(UUID)} and {@link #runTransient(double, UUID)} to solve the vessel pressure from a fixed-volume
   * flash. A single phase occupies the entire configured cylinder. With gas and liquid present the initial liquid
   * fraction is preserved. Without explicit geometry the initial gas and liquid capacities are 15 and 235 cubic metres,
   * respectively. Configure the geometry before using a Tank as a dynamic vessel (e.g. a storage cavern).
   * </p>
   *
   * @return separator (vessel) diameter in meter
   */
  public double getSeparatorDiameter() {
    return separatorDiameter;
  }

  /**
   * Setter for the field <code>separatorDiameter</code>. The length is kept, so the vessel volume changes.
   *
   * @param separatorDiameter separator (vessel) diameter in meter
   */
  public void setSeparatorDiameter(double separatorDiameter) {
    this.separatorDiameter = separatorDiameter;
    useCylinderVolume();
  }

  /**
   * Getter for the field <code>separatorLength</code>.
   *
   * @return separator (vessel) length in meter
   */
  public double getSeparatorLength() {
    return separatorLength;
  }

  /**
   * Setter for the field <code>separatorLength</code>. The diameter is kept, so the vessel volume changes.
   *
   * @param separatorLength separator (vessel) length in meter
   */
  public void setSeparatorLength(double separatorLength) {
    this.separatorLength = separatorLength;
    useCylinderVolume();
  }

  /**
   * Configure the fixed total volume (liquid + gas) that {@link #run(UUID)} and {@link #runTransient(double, UUID)} use
   * for the fixed-volume flash, as an equivalent cylinder of the given diameter.
   *
   * <p>
   * Useful for representing a bounded vessel with a known total volume but non-cylindrical shape (e.g. an underground
   * rock cavern), where only the total volume is known.
   * </p>
   *
   * @param totalVolume total fixed volume of the vessel, in cubic meter
   * @param diameter equivalent cylinder diameter to assume, in meter
   */
  public void setTotalVolume(double totalVolume, double diameter) {
    if (totalVolume <= 0.0 || diameter <= 0.0) {
      throw new IllegalArgumentException("totalVolume and diameter must be positive");
    }
    geometryConfigured = true;
    this.separatorDiameter = diameter;
    this.separatorLength = totalVolume / (Math.PI / 4.0 * diameter * diameter);
    this.volume = totalVolume;
  }

  /** Report the volume of the cylinder that the calculations use. */
  private void useCylinderVolume() {
    geometryConfigured = true;
    volume = Math.PI / 4.0 * separatorDiameter * separatorDiameter * separatorLength;
  }

  /**
   * Hold the tank at a constant pressure with an open vent, as in an atmospheric storage tank.
   *
   * <p>
   * Without this setting the tank is a closed vessel: {@link #runTransient(double, UUID)} finds the pressure from the
   * fixed volume, and a vessel full of liquid gets a very high pressure. With a vent the liquid level is the result.
   * Feed and liquid product change the liquid content, vapour leaves through the gas outlet, and the air above the
   * liquid is not part of the fluid. Call {@link #run(UUID)} after this method to fill the tank.
   * </p>
   *
   * @param pressure pressure in the vapour space in bara
   * @throws IllegalArgumentException if the pressure is not positive and finite
   */
  public void setVentPressure(double pressure) {
    if (!Double.isFinite(pressure) || pressure <= 0.0) {
      throw new IllegalArgumentException("Tank " + getName() + " needs a positive vent pressure, got " + pressure);
    }
    ventedInventory = new VentedTankInventory(getName(), pressure);
  }

  /**
   * Tell whether the tank has an open vent and a constant pressure.
   *
   * @return true after {@link #setVentPressure(double)}
   */
  public boolean isVented() {
    return ventedInventory != null;
  }

  /**
   * Set the liquid level that the next {@link #run(UUID)} fills the tank to. A closed vessel uses it only when the feed
   * has both gas and liquid.
   *
   * @param fraction liquid volume divided by vessel volume, from 0 (empty) to 1 (full)
   * @throws IllegalArgumentException if the fraction is outside 0 to 1
   */
  public void setInitialLiquidLevel(double fraction) {
    if (!(fraction >= 0.0 && fraction <= 1.0)) {
      throw new IllegalArgumentException("Liquid level of tank " + getName() + " must be 0 to 1, got " + fraction);
    }
    liquidLevel = fraction;
  }

  /**
   * Get the liquid height in a vertical cylinder with the configured length as height.
   *
   * @return liquid height in metres
   */
  public double getLiquidHeight() {
    return liquidLevel * separatorLength;
  }

  /**
   * Get the liquid that did not fit in a tank with an open vent since the last {@link #run(UUID)}.
   *
   * @return overflow in kg, 0 for a closed vessel
   */
  public double getOverflowMass() {
    return ventedInventory == null ? 0.0 : ventedInventory.getOverflowMass();
  }

  /**
   * Getter for the field <code>heatTransferNumber</code>, the overall wall heat transfer coefficient (W/m2K) used by
   * {@link #runTransient(double, UUID)} for the vessel-wall to fluid heat exchange. Defaults to a generic steel-tank
   * value; for vessels with a very different wall (e.g. an underground rock cavern), configure this together with
   * {@link #setSteelWallArea}, {@link #setSteelWallMass} and {@link #setSteelCp}, or set it to 0.0 for an adiabatic
   * wall.
   *
   * @return overall wall heat transfer coefficient, W/m2K
   */
  public double getHeatTransferNumber() {
    return heatTransferNumber;
  }

  /**
   * Setter for the field <code>heatTransferNumber</code>.
   *
   * @param heatTransferNumber overall wall heat transfer coefficient, W/m2K
   */
  public void setHeatTransferNumber(double heatTransferNumber) {
    this.heatTransferNumber = heatTransferNumber;
  }

  /**
   * Getter for the field <code>steelWallArea</code>, the wall area (m2) used in the wall-to-fluid heat transfer term of
   * {@link #runTransient(double, UUID)}.
   *
   * @return wall area, m2
   */
  public double getSteelWallArea() {
    return steelWallArea;
  }

  /**
   * Setter for the field <code>steelWallArea</code>.
   *
   * @param steelWallArea wall area, m2
   */
  public void setSteelWallArea(double steelWallArea) {
    this.steelWallArea = steelWallArea;
  }

  /**
   * Getter for the field <code>steelWallMass</code>, the wall thermal mass (kg) used in
   * {@link #runTransient(double, UUID)}.
   *
   * @return wall mass, kg
   */
  public double getSteelWallMass() {
    return steelWallMass;
  }

  /**
   * Setter for the field <code>steelWallMass</code>.
   *
   * @param steelWallMass wall mass, kg
   */
  public void setSteelWallMass(double steelWallMass) {
    this.steelWallMass = steelWallMass;
  }

  /**
   * Getter for the field <code>steelCp</code>, the wall specific heat capacity (J/kgK) used in
   * {@link #runTransient(double, UUID)}.
   *
   * @return wall specific heat capacity, J/kgK
   */
  public double getSteelCp() {
    return steelCp;
  }

  /**
   * Setter for the field <code>steelCp</code>.
   *
   * @param steelCp wall specific heat capacity, J/kgK
   */
  public void setSteelCp(double steelCp) {
    this.steelCp = steelCp;
  }

  /**
   * addStream.
   *
   * @param newStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void addStream(StreamInterface newStream) {
    if (numberOfInputStreams == 0) {
      setInletStream(newStream);
    } else {
      inletStreamMixer.addStream(newStream);
    }
    numberOfInputStreams++;
  }

  /**
   * Getter for the field <code>liquidOutStream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.Stream} object
   */
  public StreamInterface getLiquidOutStream() {
    return liquidOutStream;
  }

  /**
   * Getter for the field <code>gasOutStream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.Stream} object
   */
  public StreamInterface getGasOutStream() {
    return gasOutStream;
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    return inletStreamMixer.getInletStreams();
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> outlets = new ArrayList<StreamInterface>(2);
    if (gasOutStream != null) {
      outlets.add(gasOutStream);
    }
    if (liquidOutStream != null) {
      outlets.add(liquidOutStream);
    }
    return Collections.unmodifiableList(outlets);
  }

  /**
   * getGas.
   *
   * @return a {@link neqsim.process.equipment.stream.Stream} object
   */
  public StreamInterface getGas() {
    return getGasOutStream();
  }

  /**
   * getLiquid.
   *
   * @return a {@link neqsim.process.equipment.stream.Stream} object
   */
  public StreamInterface getLiquid() {
    return getLiquidOutStream();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Calculates the following properties:
   * </p>
   * <ul>
   * <li>steelWallTemperature</li>
   * <li>gasOutStream</li>
   * <li>liquidOutStream</li>
   * <li><code>thermoSystem</code> including properties</li>
   * <li>liquidLevel</li>
   * <li>liquidVolume</li>
   * <li>gasVolume</li>
   * </ul>
   */
  @Override
  public void run(UUID id) {
    inletStreamMixer.run(id);
    if (ventedInventory != null) {
      ventedInventory.initialize(inletStreamMixer.getOutletStream().getThermoSystem(), liquidLevel, getVesselVolume(),
          gasOutStream, liquidOutStream);
      steelWallTemperature = ventedInventory.getTemperature();
      publishVentedState(id);
      return;
    }
    SystemInterface thermoSystem2 = inletStreamMixer.getOutletStream().getThermoSystem().clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(thermoSystem2);
    ops.VUflash(thermoSystem2.getVolume(), thermoSystem2.getInternalEnergy());
    logger.debug("Feed volume {} m3, internal energy {} J", thermoSystem2.getVolume("m3"),
        thermoSystem2.getInternalEnergy());
    steelWallTemperature = thermoSystem2.getTemperature();
    if (thermoSystem2.hasPhaseType("gas")) {
      gasOutStream.setThermoSystemFromPhase(thermoSystem2, "gas");
    } else {
      gasOutStream.setThermoSystemFromPhase(thermoSystem2.getEmptySystemClone(), "gas");
    }
    // "liquid" takes oil and water together. With "oil" the water in the feed left the model.
    takeLiquid(liquidOutStream, thermoSystem2);

    double vesselVolume = getVesselVolume();
    if (thermoSystem2.getNumberOfPhases() == 1 && !geometryConfigured) {
      // Preserve the initial phase capacity for tanks without explicit dimensions.
      double phaseVolume = thermoSystem2.hasPhaseType("gas") ? gasVolume : liquidVolume;
      if (phaseVolume > 0.0) {
        vesselVolume = phaseVolume;
      }
    } else if (thermoSystem2.getNumberOfPhases() == 2) {
      double fill = liquidLevel > 0.0 && liquidLevel < 1.0 ? liquidLevel : designLiquidLevel;
      liquidVolume = fill * vesselVolume;
      gasVolume = vesselVolume - liquidVolume;
    }
    thermoSystem = thermoSystem2.clone();
    thermoSystem.setTotalNumberOfMoles(1.0e-10);
    thermoSystem.init(1);
    logger.info("number of phases " + thermoSystem.getNumberOfPhases());
    for (int j = 0; j < thermoSystem.getNumberOfPhases(); j++) {
      double targetVolume = vesselVolume;
      if (thermoSystem.getNumberOfPhases() == 2) {
        targetVolume = j == 0 ? gasVolume : liquidVolume;
      } else if (thermoSystem.getNumberOfPhases() > 2) {
        targetVolume *= thermoSystem2.getPhase(j).getVolume("m3") / thermoSystem2.getVolume("m3");
      }
      double relFact = targetVolume / thermoSystem.getPhase(j).getVolume("m3");
      for (int i = 0; i < thermoSystem.getPhase(j).getNumberOfComponents(); i++) {
        thermoSystem.addComponent(thermoSystem.getPhase(j).getComponent(i).getComponentName(),
            relFact * thermoSystem.getPhase(j).getComponent(i).getNumberOfMolesInPhase(), j);
      }
    }
    setInventoryFractions(thermoSystem);
    thermoSystem.init(3);
    logger.info("moles in separator " + thermoSystem.getNumberOfMoles());
    updateLiquidLevel(vesselVolume);

    setCalculationIdentifier(id);
  }

  /**
   * Set the phase fractions and the overall composition from the moles that were added to each phase.
   *
   * <p>
   * A phase fraction belongs to a storage slot, and a single liquid is not in the first slot. Each phase is therefore
   * addressed by its own number. Otherwise a tank full of liquid gets the fraction of the absent gas, and nearly no
   * content. The overall composition depends on the level: a tank with much liquid is not composed like the feed.
   * </p>
   *
   * @param inventory vessel content with moles added per phase
   */
  private static void setInventoryFractions(SystemInterface inventory) {
    int phases = inventory.getNumberOfPhases();
    double[] moles = new double[phases];
    double[] componentMoles = new double[inventory.getPhase(0).getNumberOfComponents()];
    double total = 0.0;
    for (int j = 0; j < phases; j++) {
      for (int i = 0; i < componentMoles.length; i++) {
        double amount = inventory.getPhase(j).getComponent(i).getNumberOfMolesInPhase();
        moles[j] += amount;
        componentMoles[i] += amount;
      }
      total += moles[j];
    }
    for (int j = 0; j < phases; j++) {
      inventory.setBeta(j, moles[j] / total);
      for (int i = 0; i < componentMoles.length; i++) {
        inventory.getPhase(j).getComponent(i).setz(componentMoles[i] / total);
      }
    }
  }

  /**
   * Copy the state of a tank with an open vent to the fields that the getters and reports use.
   *
   * @param id calculation identifier
   */
  private void publishVentedState(UUID id) {
    double vesselVolume = getVesselVolume();
    thermoSystem = ventedInventory.getContents();
    liquidVolume = Math.min(ventedInventory.getLiquidVolume(), vesselVolume);
    gasVolume = vesselVolume - liquidVolume;
    liquidLevel = liquidVolume / vesselVolume;
    gasOutStream.setCalculationIdentifier(id);
    liquidOutStream.setCalculationIdentifier(id);
    setCalculationIdentifier(id);
  }

  /**
   * Take one time step for a tank with an open vent.
   *
   * <p>
   * The wall exchanges heat with the liquid through its wetted part. The exact solution for two bodies that approach a
   * common temperature is used, so a long time step or a nearly empty tank cannot overshoot.
   * </p>
   *
   * @param dt time step in seconds
   * @param id calculation identifier
   */
  private void runVentedTransient(double dt, UUID id) {
    inletStreamMixer.run(id);
    double heat = 0.0;
    double wallCapacity = steelCp * steelWallMass;
    double liquidCapacity = ventedInventory.getHeatCapacity();
    if (wallCapacity > 0.0 && liquidCapacity > 0.0) {
      double jointCapacity = wallCapacity * liquidCapacity / (wallCapacity + liquidCapacity);
      double conductance = heatTransferNumber * steelWallArea * liquidLevel;
      heat = (steelWallTemperature - ventedInventory.getTemperature()) * jointCapacity
          * -Math.expm1(-conductance * dt / jointCapacity);
      steelWallTemperature -= heat / wallCapacity;
    }
    ventedInventory.advance(inletStreamMixer.getOutletStream().getThermoSystem(), dt, heat, getVesselVolume(),
        gasOutStream, liquidOutStream);
    publishVentedState(id);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    thermoSystem.display();
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    if (getCalculateSteadyState()) {
      run(id);
      increaseTime(dt);
      return;
    }
    if (ventedInventory != null) {
      runVentedTransient(dt, id);
      return;
    }

    inletStreamMixer.run(id);

    thermoSystem.init(3);
    gasOutStream.getThermoSystem().init(3);
    liquidOutStream.getThermoSystem().init(3);
    inletStreamMixer.getOutletStream().getThermoSystem().init(3);
    double vesselVolume = getVesselVolume();
    double deltaEnergy = inletStreamMixer.getOutletStream().getThermoSystem().getEnthalpy()
        - gasOutStream.getThermoSystem().getEnthalpy() - liquidOutStream.getThermoSystem().getEnthalpy();
    double wallHeatTransfer = heatTransferNumber * steelWallArea
        * (steelWallTemperature - thermoSystem.getTemperature()) * dt;
    steelWallTemperature -= wallHeatTransfer / (steelCp * steelWallMass);

    double newEnergy = thermoSystem.getInternalEnergy() + dt * deltaEnergy + wallHeatTransfer;

    for (int i = 0; i < thermoSystem.getPhase(0).getNumberOfComponents(); i++) {
      double dn = 0.0;
      for (int k = 0; k < inletStreamMixer.getOutletStream().getThermoSystem().getNumberOfPhases(); k++) {
        dn += inletStreamMixer.getOutletStream().getThermoSystem().getPhase(k).getComponent(i)
            .getNumberOfMolesInPhase();
      }
      dn -= componentFlow(gasOutStream, i) + componentFlow(liquidOutStream, i);
      thermoSystem.addComponent(
          inletStreamMixer.getOutletStream().getThermoSystem().getPhase(0).getComponent(i).getComponentName(), dn * dt);
    }
    ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);
    // Preserve the nearby equilibrium seed only for associating fluids. Cubic EOS dynamics
    // retain the legacy cold initialization and its established trajectory.
    boolean warmStartInitialization = !neqsim.thermo.ThermodynamicModelSettings.isInnerFlashWarmStartSafe(thermoSystem);
    thermoOps.VUflash(vesselVolume, newEnergy, "m3", "J", warmStartInitialization);

    setOutComposition(thermoSystem);
    setTempPres(thermoSystem.getTemperature(), thermoSystem.getPressure());

    updateLiquidLevel(vesselVolume);
    setCalculationIdentifier(id);
  }

  /**
   * Sum a component over all phases of an outlet, since a liquid outlet can hold oil and water.
   *
   * @param outlet outlet stream
   * @param component component number
   * @return component flow in mol/s
   */
  private static double componentFlow(StreamInterface outlet, int component) {
    SystemInterface fluid = outlet.getThermoSystem();
    if (fluid.getNumberOfPhases() == 0) {
      return fluid.getPhase(0).getComponent(component).getNumberOfMolesInPhase();
    }
    double flow = 0.0;
    for (int k = 0; k < fluid.getNumberOfPhases(); k++) {
      flow += fluid.getPhase(k).getComponent(component).getNumberOfMolesInPhase();
    }
    return flow;
  }

  /**
   * Calculate the fixed cylinder volume.
   *
   * @return vessel volume in cubic metres
   */
  private double getVesselVolume() {
    if (!Double.isFinite(volume) || volume <= 0.0) {
      throw new IllegalStateException("Tank " + getName() + " needs a positive finite volume in m3, got " + volume);
    }
    if (!geometryConfigured) {
      return gasVolume + liquidVolume;
    }
    return Math.PI / 4.0 * separatorDiameter * separatorDiameter * separatorLength;
  }

  /**
   * Update the phase volumes from the flashed inventory.
   *
   * @param vesselVolume fixed volume in cubic metres
   */
  private void updateLiquidLevel(double vesselVolume) {
    gasVolume = 0.0;
    if (thermoSystem.hasPhaseType("gas")) {
      gasVolume = thermoSystem.getNumberOfPhases() == 1 ? vesselVolume
          : Math.min(thermoSystem.getPhase("gas").getVolume("m3"), vesselVolume);
    }
    liquidVolume = vesselVolume - gasVolume;
    liquidLevel = liquidVolume / vesselVolume;
  }

  /**
   * Update the outlet compositions from the vessel content.
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public void setOutComposition(SystemInterface thermoSystem) {
    if (thermoSystem.hasPhaseType("gas")) {
      replaceKeepingFlow(gasOutStream, thermoSystem, "gas");
    }
    if (thermoSystem.hasPhaseType("oil") || thermoSystem.hasPhaseType("aqueous")
        || thermoSystem.hasPhaseType("liquid")) {
      replaceKeepingFlow(liquidOutStream, thermoSystem, "liquid");
    }
  }

  /**
   * Give a stream all liquid of a flashed fluid. A mixture of oil and water is flashed again, because the extracted
   * fluid has no phase split.
   *
   * @param outlet stream to update
   * @param flashed flashed fluid
   */
  static void takeLiquid(Stream outlet, SystemInterface flashed) {
    outlet.setThermoSystemFromPhase(flashed, "liquid");
    SystemInterface liquid = outlet.getThermoSystem();
    if (liquid.getNumberOfPhases() > 0 && flashed.hasPhaseType("oil") && flashed.hasPhaseType("aqueous")) {
      new ThermodynamicOperations(liquid).TPflash();
      liquid.init(3);
    }
  }

  /**
   * Give an outlet the composition of a phase in the vessel. The outlet flow is a boundary condition and stays.
   *
   * @param outlet outlet stream
   * @param vessel flashed vessel content
   * @param phaseType phase name as used by {@link Stream#setThermoSystemFromPhase(SystemInterface, String)}
   */
  private static void replaceKeepingFlow(Stream outlet, SystemInterface vessel, String phaseType) {
    double moles = outlet.getThermoSystem().getTotalNumberOfMoles();
    if (moles <= 0.0) {
      return;
    }
    outlet.setThermoSystemFromPhase(vessel, phaseType);
    outlet.getThermoSystem().setTotalNumberOfMoles(moles);
  }

  /**
   * setTempPres.
   *
   * @param temp a double
   * @param pres a double
   */
  public void setTempPres(double temp, double pres) {
    gasOutStream.getThermoSystem().setTemperature(temp);
    liquidOutStream.getThermoSystem().setTemperature(temp);

    inletStreamMixer.setPressure(pres);
    gasOutStream.getThermoSystem().setPressure(pres);
    liquidOutStream.getThermoSystem().setPressure(pres);

    UUID id = UUID.randomUUID();
    inletStreamMixer.run(id);
    gasOutStream.run(id);
    liquidOutStream.run(id);
  }

  /**
   * Getter for the field <code>efficiency</code>.
   *
   * @return a double
   */
  public double getEfficiency() {
    return efficiency;
  }

  /**
   * Setter for the field <code>efficiency</code>.
   *
   * @param efficiency a double
   */
  public void setEfficiency(double efficiency) {
    this.efficiency = efficiency;
  }

  /**
   * Getter for the field <code>liquidCarryoverFraction</code>.
   *
   * @return a double
   */
  public double getLiquidCarryoverFraction() {
    return liquidCarryoverFraction;
  }

  /**
   * Setter for the field <code>liquidCarryoverFraction</code>.
   *
   * @param liquidCarryoverFraction a double
   */
  public void setLiquidCarryoverFraction(double liquidCarryoverFraction) {
    this.liquidCarryoverFraction = liquidCarryoverFraction;
  }

  /**
   * Getter for the field <code>gasCarryunderFraction</code>.
   *
   * @return a double
   */
  public double getGasCarryunderFraction() {
    return gasCarryunderFraction;
  }

  /**
   * Setter for the field <code>gasCarryunderFraction</code>.
   *
   * @param gasCarryunderFraction a double
   */
  public void setGasCarryunderFraction(double gasCarryunderFraction) {
    this.gasCarryunderFraction = gasCarryunderFraction;
  }

  /**
   * Getter for the field <code>liquidLevel</code>.
   *
   * @return a double
   */
  public double getLiquidLevel() {
    return liquidLevel;
  }

  /**
   * Get the vessel volume.
   *
   * @return volume in m3. A tank without a configured volume or geometry returns a nominal 136000 m3
   */
  public double getVolume() {
    return volume;
  }

  /**
   * Set the vessel volume that the calculations use. A configured diameter is kept. Otherwise the vessel gets a length
   * equal to its diameter. An invalid volume is stored, so that {@link #validateSetup()} can report it, and a
   * calculation refuses it.
   *
   * @param volume volume in m3
   */
  public void setVolume(double volume) {
    if (Double.isFinite(volume) && volume > 0.0) {
      setTotalVolume(volume, geometryConfigured ? separatorDiameter : Math.cbrt(4.0 * volume / Math.PI));
    }
    this.volume = volume;
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    double inletFlow = 0.0;
    for (StreamInterface inlet : inletStreamMixer.getInletStreams()) {
      inletFlow += inlet.getThermoSystem().getFlowRate(unit);
    }
    double outletFlow = getGasOutStream().getThermoSystem().getFlowRate(unit)
        + getLiquidOutStream().getThermoSystem().getFlowRate(unit);
    return outletFlow - inletFlow;
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new TankResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public String toJson(ReportConfig cfg) {
    if (cfg != null && cfg.getDetailLevel(getName()) == DetailLevel.HIDE) {
      return null;
    }
    TankResponse res = new TankResponse(this);
    res.applyConfig(cfg);
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(res);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Validates the tank setup before execution. Checks that:
   * <ul>
   * <li>Equipment has a valid name</li>
   * <li>At least one inlet stream is connected</li>
   * <li>Tank volume is positive</li>
   * <li>Liquid level is within valid range</li>
   * </ul>
   *
   * @return validation result with errors and warnings
   */
  @Override
  public neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getName());

    // Check: Equipment has a valid name
    if (getName() == null || getName().trim().isEmpty()) {
      result.addError("equipment", "Tank has no name", "Set tank name in constructor: new Tank(\"MyTank\")");
    }

    // Check: At least one inlet stream is connected (via addStream or setInletStream)
    // thermoSystem is set when setInletStream() is called
    if (thermoSystem == null && numberOfInputStreams == 0) {
      result.addError("stream", "No inlet stream connected",
          "Connect inlet stream: tank.setInletStream(stream) or tank.addStream(stream)");
    }

    // Check: Tank volume is positive
    if (!Double.isFinite(volume) || volume <= 0) {
      result.addError("dimensions", "Tank volume must be positive: " + volume + " m3",
          "Set positive volume: tank.setVolume(100.0)");
    }

    // Check: Liquid level is in valid range (0-1)
    if (liquidLevel < 0 || liquidLevel > 1) {
      result.addWarning("level", "Liquid level outside 0-1 range: " + liquidLevel,
          "Liquid level should be between 0 and 1 (fraction)");
    }

    // Check: Efficiency is in valid range
    if (efficiency < 0 || efficiency > 1) {
      result.addError("efficiency", "Efficiency must be between 0 and 1: " + efficiency, "Set valid efficiency value");
    }

    return result;
  }

  // ============================================================================
  // AutoSizeable Implementation
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    if (thermoSystem == null) {
      throw new IllegalStateException("Inlet stream must be connected before auto-sizing tank");
    }

    // Calculate required volume based on desired residence time
    double liquidFlowRate = 0.0;
    if (liquidSystem != null) {
      // Volume flow of liquid phase in m3/s
      liquidFlowRate = liquidSystem.getFlowRate("m3/hr") / 3600.0;
    } else if (thermoSystem.hasPhaseType("aqueous") || thermoSystem.hasPhaseType("oil")) {
      // Estimate from inlet stream
      liquidFlowRate = thermoSystem.getFlowRate("m3/hr") / 3600.0 * 0.5; // rough estimate
    }

    if (liquidFlowRate > 0) {
      // Required volume = flow rate * residence time * safety factor
      double requiredLiquidVolume = liquidFlowRate * designResidenceTime * safetyFactor;
      // Total volume considering design liquid level
      this.designVolume = requiredLiquidVolume / designLiquidLevel;
      this.volume = designVolume;
      // Give the vessel the sized volume (length equal to diameter), since run() reads the holdup from the geometry.
      setTotalVolume(designVolume, Math.cbrt(4.0 * designVolume / Math.PI));
      liquidLevel = designLiquidLevel;
      this.liquidVolume = requiredLiquidVolume;
      this.gasVolume = volume - liquidVolume;
    }

    // Initialize capacity constraints
    initializeTankCapacityConstraints();

    autoSized = true;
    logger.info("Tank '{}' auto-sized: volume={} m3, liquid volume={} m3", getName(), volume, liquidVolume);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize() {
    autoSize(1.2);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(String companyStandard, String trDocument) {
    // Load company-specific parameters from database if available
    if (mechanicalDesign != null) {
      mechanicalDesign.setCompanySpecificDesignStandards(companyStandard);
    }
    autoSize(1.2);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return autoSized;
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    StringBuilder sb = new StringBuilder();
    sb.append("=== Tank Auto-Sizing Report ===\n");
    sb.append("Equipment: ").append(getName()).append("\n");
    sb.append("Auto-sized: ").append(isAutoSized()).append("\n");

    sb.append("\n--- Dimensions ---\n");
    sb.append("Total Volume: ").append(String.format("%.1f m3", volume)).append("\n");
    sb.append("Liquid Volume: ").append(String.format("%.1f m3", liquidVolume)).append("\n");
    sb.append("Gas Volume: ").append(String.format("%.1f m3", gasVolume)).append("\n");
    sb.append("Separator Length: ").append(String.format("%.2f m", separatorLength)).append("\n");
    sb.append("Separator Diameter: ").append(String.format("%.2f m", separatorDiameter)).append("\n");

    sb.append("\n--- Operating Conditions ---\n");
    sb.append("Liquid Level: ").append(String.format("%.1f%%", liquidLevel * 100)).append("\n");
    sb.append("Efficiency: ").append(String.format("%.1f%%", efficiency * 100)).append("\n");

    if (liquidSystem != null) {
      double liquidFlowRate = liquidSystem.getFlowRate("m3/hr") / 3600.0;
      double actualResidenceTime = liquidFlowRate > 0 ? liquidVolume / liquidFlowRate : 0;
      sb.append("Actual Residence Time: ")
          .append(String.format("%.0f s (%.1f min)", actualResidenceTime, actualResidenceTime / 60)).append("\n");
    }

    if (isAutoSized()) {
      sb.append("\n--- Design Values ---\n");
      sb.append("Design Volume: ").append(String.format("%.1f m3", designVolume)).append("\n");
      sb.append("Design Liquid Level: ").append(String.format("%.1f%%", designLiquidLevel * 100)).append("\n");
      sb.append("Design Residence Time: ")
          .append(String.format("%.0f s (%.1f min)", designResidenceTime, designResidenceTime / 60)).append("\n");
    }

    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReportJson() {
    java.util.Map<String, Object> report = new java.util.LinkedHashMap<String, Object>();
    report.put("equipmentName", getName());
    report.put("equipmentType", "Tank");
    report.put("autoSized", autoSized);

    java.util.Map<String, Object> dimensions = new java.util.LinkedHashMap<String, Object>();
    dimensions.put("totalVolume_m3", volume);
    dimensions.put("liquidVolume_m3", liquidVolume);
    dimensions.put("gasVolume_m3", gasVolume);
    dimensions.put("separatorLength_m", separatorLength);
    dimensions.put("separatorDiameter_m", separatorDiameter);
    report.put("dimensions", dimensions);

    java.util.Map<String, Object> operating = new java.util.LinkedHashMap<String, Object>();
    operating.put("liquidLevel_fraction", liquidLevel);
    operating.put("efficiency", efficiency);
    if (liquidSystem != null) {
      double liquidFlowRate = liquidSystem.getFlowRate("m3/hr") / 3600.0;
      operating.put("liquidFlowRate_m3_s", liquidFlowRate);
      operating.put("actualResidenceTime_s", liquidFlowRate > 0 ? liquidVolume / liquidFlowRate : 0);
    }
    report.put("operatingConditions", operating);

    if (autoSized) {
      java.util.Map<String, Object> design = new java.util.LinkedHashMap<String, Object>();
      design.put("designVolume_m3", designVolume);
      design.put("designLiquidLevel_fraction", designLiquidLevel);
      design.put("designResidenceTime_s", designResidenceTime);
      report.put("designValues", design);
    }

    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(report);
  }

  // ============================================================================
  // CapacityConstrainedEquipment Implementation
  // ============================================================================

  /**
   * Initialize tank capacity constraints.
   */
  private void initializeTankCapacityConstraints() {
    tankCapacityConstraints.clear();

    // Liquid level: 100 % at the highest allowed level, so normal operation at the design level has a margin.
    neqsim.process.equipment.capacity.CapacityConstraint levelConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
        "liquidLevel", "-", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.HARD);
    levelConstraint.setDesignValue(maxLiquidLevel);
    levelConstraint.setMinValue(minLiquidLevel);
    levelConstraint.setMaxValue(maxLiquidLevel);
    levelConstraint.setUnit("-");
    levelConstraint.setDescription("Liquid level fraction (0-1)");
    levelConstraint.setValueSupplier(this::getLiquidLevel);
    tankCapacityConstraints.put("liquidLevel", levelConstraint);

    // Residence time is a minimum constraint: utilization = required time / actual time.
    neqsim.process.equipment.capacity.CapacityConstraint residenceConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
        "residenceTime", "s", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT);
    residenceConstraint.setMinValue(Math.max(designResidenceTime, minResidenceTime));
    residenceConstraint.setUnit("s");
    residenceConstraint.setDescription("Liquid residence time");
    residenceConstraint.setValueSupplier(() -> {
      if (liquidSystem != null) {
        double liquidFlowRate = liquidSystem.getFlowRate("m3/hr") / 3600.0;
        return liquidFlowRate > 0 ? liquidVolume / liquidFlowRate : Double.MAX_VALUE;
      }
      return Double.MAX_VALUE;
    });
    tankCapacityConstraints.put("residenceTime", residenceConstraint);

    // Volume utilization: actual liquid holdup against the holdup at the highest allowed level.
    if (designVolume > 0) {
      neqsim.process.equipment.capacity.CapacityConstraint volumeConstraint = new neqsim.process.equipment.capacity.CapacityConstraint(
          "volumeUtilization", "m3", neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT);
      volumeConstraint.setDesignValue(designVolume * maxLiquidLevel);
      volumeConstraint.setMaxValue(designVolume * maxLiquidLevel);
      volumeConstraint.setUnit("m3");
      volumeConstraint.setDescription("Liquid holdup vs holdup at maximum level");
      volumeConstraint.setValueSupplier(() -> liquidVolume);
      tankCapacityConstraints.put("volumeUtilization", volumeConstraint);
    }
  }

  /**
   * Sets the design liquid level.
   *
   * @param level design liquid level (0-1 fraction)
   */
  public void setDesignLiquidLevel(double level) {
    this.designLiquidLevel = level;
    initializeTankCapacityConstraints();
  }

  /**
   * Gets the design liquid level.
   *
   * @return design liquid level (0-1 fraction)
   */
  public double getDesignLiquidLevel() {
    return designLiquidLevel;
  }

  /**
   * Sets the design residence time.
   *
   * @param time design residence time in seconds
   */
  public void setDesignResidenceTime(double time) {
    this.designResidenceTime = time;
    initializeTankCapacityConstraints();
  }

  /**
   * Gets the design residence time.
   *
   * @return design residence time in seconds
   */
  public double getDesignResidenceTime() {
    return designResidenceTime;
  }

  /**
   * Sets the minimum residence time.
   *
   * @param time minimum residence time in seconds
   */
  public void setMinResidenceTime(double time) {
    this.minResidenceTime = time;
    initializeTankCapacityConstraints();
  }

  /**
   * Gets the minimum residence time.
   *
   * @return minimum residence time in seconds
   */
  public double getMinResidenceTime() {
    return minResidenceTime;
  }

  /**
   * Sets the maximum liquid level.
   *
   * @param level maximum liquid level (0-1 fraction)
   */
  public void setMaxLiquidLevel(double level) {
    this.maxLiquidLevel = level;
    initializeTankCapacityConstraints();
  }

  /**
   * Gets the maximum liquid level.
   *
   * @return maximum liquid level (0-1 fraction)
   */
  public double getMaxLiquidLevel() {
    return maxLiquidLevel;
  }

  /**
   * Sets the minimum liquid level.
   *
   * @param level minimum liquid level (0-1 fraction)
   */
  public void setMinLiquidLevel(double level) {
    this.minLiquidLevel = level;
    initializeTankCapacityConstraints();
  }

  /**
   * Gets the minimum liquid level.
   *
   * @return minimum liquid level (0-1 fraction)
   */
  public double getMinLiquidLevel() {
    return minLiquidLevel;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityAnalysisEnabled() {
    return tankCapacityAnalysisEnabled;
  }

  /** {@inheritDoc} */
  @Override
  public void setCapacityAnalysisEnabled(boolean enabled) {
    this.tankCapacityAnalysisEnabled = enabled;
    if (enabled && tankCapacityConstraints.isEmpty()) {
      initializeTankCapacityConstraints();
    }
  }

  /** {@inheritDoc} */
  @Override
  public java.util.Map<String, neqsim.process.equipment.capacity.CapacityConstraint> getCapacityConstraints() {
    return java.util.Collections.unmodifiableMap(tankCapacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public neqsim.process.equipment.capacity.CapacityConstraint getBottleneckConstraint() {
    neqsim.process.equipment.capacity.CapacityConstraint bottleneck = null;
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : tankCapacityConstraints.values()) {
      if (constraint.isEnabled()) {
        double util = constraint.getUtilization();
        if (util > maxUtil) {
          maxUtil = util;
          bottleneck = constraint;
        }
      }
    }
    return bottleneck;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : tankCapacityConstraints.values()) {
      if (constraint.isEnabled() && constraint.getUtilization() > 1.0) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : tankCapacityConstraints.values()) {
      if (constraint.isEnabled()
          && constraint.getType() == neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.HARD
          && constraint.getUtilization() > 1.0) {
        return true;
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxUtilization() {
    double maxUtil = 0.0;
    for (neqsim.process.equipment.capacity.CapacityConstraint constraint : tankCapacityConstraints.values()) {
      if (constraint.isEnabled()) {
        maxUtil = Math.max(maxUtil, constraint.getUtilization());
      }
    }
    return maxUtil;
  }

  /** {@inheritDoc} */
  @Override
  public void addCapacityConstraint(neqsim.process.equipment.capacity.CapacityConstraint constraint) {
    tankCapacityConstraints.put(constraint.getName(), constraint);
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    return tankCapacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    tankCapacityConstraints.clear();
  }
}
