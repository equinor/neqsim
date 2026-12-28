package neqsim.process.equipment.tank;

import java.io.Serializable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Liquid content of a storage tank with an open vent and a constant pressure.
 *
 * <p>
 * The state is the moles of each component and the enthalpy. One time step has four parts:
 * </p>
 * <ol>
 * <li>Add the feed and the heat from the wall to the content.</li>
 * <li>Flash the mixture at the vent pressure and its enthalpy. The vapour leaves through the gas outlet.</li>
 * <li>Take out the wanted liquid, but not more than there is.</li>
 * <li>Let liquid above the vessel volume overflow, and count it.</li>
 * </ol>
 *
 * <p>
 * All moles and all enthalpy end in the content, in an outlet or in the overflow. The balances therefore close for
 * every time step length. Enthalpy is the right energy here because the pressure is constant.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class VentedTankInventory implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(VentedTankInventory.class);
  /** Amounts below this number of moles count as nothing. */
  private static final double NO_MOLES = 1.0e-12;

  /** Tank name for messages. */
  private final String tankName;
  /** Pressure in the vapour space in bara. */
  private final double pressure;
  /** Moles of each component in the liquid content. */
  private double[] moles;
  /** Enthalpy of the liquid content in J. */
  private double enthalpy;
  /** Liquid content as a flashed fluid. An empty tank keeps the last fluid with a trace amount. */
  private SystemInterface contents;
  /** Liquid volume in m3. */
  private double liquidVolume;
  /** Overflow since the initialization in kg. */
  private double overflowMass;
  /** Liquid outflow that the user or a downstream unit asked for in mol/s. */
  private double requestedOutflow;
  /** Liquid outflow that the last step delivered in mol/s. */
  private double deliveredOutflow;

  /**
   * Create an inventory without content.
   *
   * @param tankName tank name for messages
   * @param pressure pressure in the vapour space in bara
   */
  VentedTankInventory(String tankName, double pressure) {
    this.tankName = tankName;
    this.pressure = pressure;
  }

  /**
   * Fill the tank with the liquid of the feed, and let the feed flow through at steady state.
   *
   * @param feed feed with flow in mol/s
   * @param level wanted liquid level as a fraction of the vessel volume
   * @param vesselVolume vessel volume in m3
   * @param gasOut gas outlet to update
   * @param liquidOut liquid outlet to update
   * @throws IllegalStateException if the feed has no flow
   */
  void initialize(SystemInterface feed, double level, double vesselVolume, Stream gasOut, Stream liquidOut) {
    double feedMoles = feed.getTotalNumberOfMoles();
    if (!(feedMoles > NO_MOLES)) {
      throw new IllegalStateException("Tank " + tankName
          + " needs a feed with flow in run(), because the first liquid gets the composition of the feed");
    }
    feed.init(3);
    contents = feed.clone();
    overflowMass = 0.0;
    SystemInterface flashed = flash(componentMoles(feed), feed.getEnthalpy(), feed.getTemperature());
    gasOut.setThermoSystemFromPhase(flashed, "gas");
    Tank.takeLiquid(liquidOut, flashed);
    LiquidTotals liquid = new LiquidTotals(flashed);
    requestedOutflow = liquid.totalMoles;
    deliveredOutflow = liquid.totalMoles;
    if (liquid.totalMoles <= NO_MOLES) {
      logger.warn("Tank {} starts empty: the feed has no liquid at {} bara", tankName, pressure);
      setEmpty(flashed);
      return;
    }
    keep(liquid, liquidOut.getThermoSystem(), level * vesselVolume / liquid.volume);
    liquidOut.getThermoSystem().initProperties();
  }

  /**
   * Take one time step.
   *
   * @param feed feed with flow in mol/s
   * @param dt time step in seconds
   * @param heat heat from the wall in J
   * @param vesselVolume vessel volume in m3
   * @param gasOut gas outlet to update
   * @param liquidOut liquid outlet. Its flow is the wanted liquid product, and is reduced when the tank runs empty
   * @throws IllegalStateException if the tank was not initialized
   */
  void advance(SystemInterface feed, double dt, double heat, double vesselVolume, Stream gasOut, Stream liquidOut) {
    if (moles == null) {
      throw new IllegalStateException("Run tank " + tankName + " once before the dynamic simulation");
    }
    updateRequestedOutflow(liquidOut.getThermoSystem().getTotalNumberOfMoles());

    double[] mixed = moles.clone();
    double mixedEnthalpy = enthalpy + heat;
    if (feed.getTotalNumberOfMoles() > NO_MOLES) {
      feed.init(3);
      double[] feedMoles = componentMoles(feed);
      for (int i = 0; i < mixed.length; i++) {
        mixed[i] += feedMoles[i] * dt;
      }
      mixedEnthalpy += feed.getEnthalpy() * dt;
    }
    if (sum(mixed) <= NO_MOLES) {
      deliver(contents, 0.0, liquidOut);
      gasOut.setEmptyThermoSystem(contents);
      return;
    }

    SystemInterface flashed = flash(mixed, mixedEnthalpy, contents.getTemperature());
    if (flashed.hasPhaseType("gas")) {
      gasOut.setThermoSystemFromPhase(flashed, "gas");
      scaleFlow(gasOut.getThermoSystem(), gasOut.getThermoSystem().getTotalNumberOfMoles() / dt);
    } else {
      gasOut.setEmptyThermoSystem(flashed);
    }
    LiquidTotals liquid = new LiquidTotals(flashed);
    if (liquid.totalMoles <= NO_MOLES) {
      setEmpty(flashed);
      deliver(contents, 0.0, liquidOut);
      return;
    }
    Tank.takeLiquid(liquidOut, flashed);
    splitLiquid(liquid, dt, vesselVolume, liquidOut);
  }

  /**
   * Share the liquid between the outlet, the overflow and the new content.
   *
   * @param liquid all liquid after the flash
   * @param dt time step in seconds
   * @param vesselVolume vessel volume in m3
   * @param liquidOut liquid outlet with the state of the liquid. Its flow is updated
   */
  private void splitLiquid(LiquidTotals liquid, double dt, double vesselVolume, Stream liquidOut) {
    double available = liquid.totalMoles;
    double withdrawn = Math.min(requestedOutflow * dt, available);
    if (withdrawn < requestedOutflow * dt * (1.0 - 1.0e-9)) {
      logger.warn("Tank {} ran empty: the liquid outlet gets {} of the wanted {} mol/s", tankName, withdrawn / dt,
          requestedOutflow);
    }
    double kept = available - withdrawn;
    double spilled = Math.max(kept - available * vesselVolume / liquid.volume, 0.0);
    // Rounding in the density of a tank that starts full is not an overflow.
    if (spilled > 1.0e-9 * kept) {
      overflowMass += liquid.mass * spilled / available;
      kept -= spilled;
      logger.warn("Tank {} is full: {} kg has overflowed", tankName, overflowMass);
    }
    SystemInterface state = liquidOut.getThermoSystem();
    keep(liquid, state, kept / available);
    deliver(state, withdrawn / dt, liquidOut);
  }

  /**
   * Make a part of the liquid the new content.
   *
   * @param liquid all liquid after the flash
   * @param state the same liquid as a fluid of its own
   * @param share part of the liquid that stays, above 1 when the tank is filled from the feed composition
   */
  private void keep(LiquidTotals liquid, SystemInterface state, double share) {
    moles = liquid.moles.clone();
    for (int i = 0; i < moles.length; i++) {
      moles[i] *= share;
    }
    enthalpy = liquid.enthalpy * share;
    liquidVolume = liquid.volume * share;
    contents = scaled(state, Math.max(liquid.totalMoles * share, NO_MOLES));
  }

  /**
   * Remove all content.
   *
   * @param state fluid that gives the components and the temperature
   */
  private void setEmpty(SystemInterface state) {
    moles = new double[state.getNumberOfComponents()];
    enthalpy = 0.0;
    liquidVolume = 0.0;
    contents = scaled(state, NO_MOLES);
  }

  /**
   * Find out whether the liquid outlet was given a new flow after the last step.
   *
   * <p>
   * An empty tank delivers less than asked for. The original wish must come back when the tank has liquid again, so an
   * outlet flow that nobody changed is not taken as a new wish.
   * </p>
   *
   * @param outletFlow flow that the liquid outlet has now in mol/s
   */
  private void updateRequestedOutflow(double outletFlow) {
    if (Math.abs(outletFlow - deliveredOutflow) > 1.0e-9 * Math.max(outletFlow, deliveredOutflow)) {
      requestedOutflow = outletFlow;
    }
  }

  /**
   * Set the liquid outlet to the state in the tank with the given flow.
   *
   * @param liquid liquid in the tank
   * @param flow flow in mol/s
   * @param liquidOut outlet to update
   */
  private void deliver(SystemInterface liquid, double flow, Stream liquidOut) {
    SystemInterface product = liquid.clone();
    scaleFlow(product, flow);
    liquidOut.setThermoSystem(product);
    deliveredOutflow = flow;
  }

  /**
   * Flash a mixture at the vent pressure.
   *
   * @param amounts moles of each component
   * @param totalEnthalpy enthalpy in J
   * @param startTemperature first temperature estimate in K
   * @return flashed fluid with thermodynamic properties
   * @throws IllegalStateException if the flash does not meet the enthalpy
   */
  private SystemInterface flash(double[] amounts, double totalEnthalpy, double startTemperature) {
    SystemInterface fluid = contents.clone();
    fluid.setTemperature(startTemperature);
    fluid.setPressure(pressure, "bara");
    fluid.setMolarFlowRates(amounts);
    new ThermodynamicOperations(fluid).PHflash(totalEnthalpy, 0);
    fluid.init(3);
    // The error is judged as a temperature error: 0.01 K of the heat capacity of the mixture.
    double error = Math.abs(fluid.getEnthalpy() - totalEnthalpy);
    if (!(error <= 0.01 * fluid.getCp() + 1.0e-6 * Math.abs(totalEnthalpy))) {
      throw new IllegalStateException(
          "The flash in tank " + tankName + " at " + pressure + " bara misses the enthalpy by " + error + " J");
    }
    return fluid;
  }

  /**
   * Copy a fluid with another amount and the same phase split.
   *
   * @param fluid flashed fluid
   * @param amount total moles, above zero
   * @return copy with thermodynamic properties
   */
  private static SystemInterface scaled(SystemInterface fluid, double amount) {
    SystemInterface copy = fluid.clone();
    scaleFlow(copy, amount);
    return copy;
  }

  /**
   * Change the amount of a fluid and keep the phase split.
   *
   * @param fluid flashed fluid
   * @param amount total moles or flow in mol/s
   */
  private static void scaleFlow(SystemInterface fluid, double amount) {
    fluid.setTotalNumberOfMoles(amount);
    if (amount > 0.0) {
      fluid.initProperties();
    }
  }

  /**
   * Read the moles of each component.
   *
   * @param fluid fluid
   * @return moles summed over the phases
   */
  private static double[] componentMoles(SystemInterface fluid) {
    double[] amounts = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < amounts.length; i++) {
      amounts[i] = fluid.getPhase(0).getComponent(i).getNumberOfmoles();
    }
    return amounts;
  }

  /**
   * Add up an array.
   *
   * @param values values
   * @return sum
   */
  private static double sum(double[] values) {
    double total = 0.0;
    for (double value : values) {
      total += value;
    }
    return total;
  }

  /**
   * Get the liquid content.
   *
   * @return flashed liquid, with a trace amount when the tank is empty
   */
  SystemInterface getContents() {
    return contents;
  }

  /**
   * Get the liquid temperature.
   *
   * @return temperature in K
   */
  double getTemperature() {
    return contents.getTemperature();
  }

  /**
   * Get the heat capacity of the liquid content.
   *
   * @return heat capacity in J/K, 0 before the initialization
   */
  double getHeatCapacity() {
    return moles == null || sum(moles) <= NO_MOLES ? 0.0 : contents.getCp();
  }

  /**
   * Get the liquid volume.
   *
   * @return volume in m3
   */
  double getLiquidVolume() {
    return liquidVolume;
  }

  /**
   * Get the overflow since the initialization.
   *
   * @return overflow in kg
   */
  double getOverflowMass() {
    return overflowMass;
  }

  /** Sums over all liquid phases of a flashed fluid. The gas phase is left out. */
  private static final class LiquidTotals {
    /** Moles of each component. */
    private final double[] moles;
    /** Total moles. */
    private double totalMoles;
    /** Mass in kg. */
    private double mass;
    /** Volume in m3 from the density that stream flow rates in m3/hr use. */
    private double volume;
    /** Enthalpy in J. */
    private double enthalpy;

    /**
     * Add up the liquid phases.
     *
     * @param flashed flashed fluid with thermodynamic properties
     */
    private LiquidTotals(SystemInterface flashed) {
      moles = new double[flashed.getNumberOfComponents()];
      for (int j = 0; j < flashed.getNumberOfPhases(); j++) {
        PhaseInterface phase = flashed.getPhase(j);
        if (!StateOfMatter.isLiquid(phase.getType())) {
          continue;
        }
        phase.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
        double phaseMass = phase.getNumberOfMolesInPhase() * phase.getMolarMass();
        for (int i = 0; i < moles.length; i++) {
          moles[i] += phase.getComponent(i).getNumberOfMolesInPhase();
        }
        totalMoles += phase.getNumberOfMolesInPhase();
        mass += phaseMass;
        volume += phaseMass / phase.getDensity("kg/m3");
        enthalpy += phase.getEnthalpy();
      }
    }
  }
}
