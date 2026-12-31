package neqsim.process.equipment.pipeline;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Transient wellbore model for simulating shutdown cooling and depressurization. Models the thermal equilibration of a
 * wellbore after injection stops, accounting for radial heat conduction to the formation (geothermal gradient) and the
 * resulting phase behaviour changes.
 *
 * <p>
 * The model divides the wellbore into vertical segments and computes the temperature profile as the fluid cools toward
 * the formation temperature at each depth. At every time step the pressure is integrated from the wellhead and down as
 * a static column, with the density of the fluid at the local pressure and temperature. When the wellhead is
 * depressurized and the fluid turns to gas, the weight of the column therefore disappears as well. The flash
 * calculations also show if two-phase conditions develop and track impurity enrichment in the gas phase.
 * </p>
 *
 * <p>
 * <b>Limits.</b> The model has no mass balance and no energy balance:
 * </p>
 * <ul>
 * <li>The wellhead pressure is prescribed. The mass that must leave through the wellhead or enter the reservoir to
 * reach it is not calculated, and neither is the time this takes. The bottom-hole pressure is the static pressure below
 * that wellhead pressure, and is not tied to the reservoir pressure.</li>
 * <li>The temperature only approaches the formation temperature. Cooling from expansion and boiling during
 * depressurization is left out, so do not use the result for the lowest metal temperature.</li>
 * <li>Every depth has the overall composition of the inlet stream. Gas that rises and liquid that falls after shut-in
 * are not separated.</li>
 * <li>Friction is left out, also in the starting state. The depth is taken as vertical.</li>
 * </ul>
 *
 * <p>
 * Usage example:
 *
 * <pre>
 * TransientWellbore well = new TransientWellbore("InjWell", feedStream);
 * well.setWellDepth(1300.0);
 * well.setTubingDiameter(0.1571);
 * well.setFormationTemperature(277.15, 316.15); // 4C at top, 43C at bottom
 * well.setShutdownCoolingRate(5.0); // K/hr exponential decay rate
 * well.setNumberOfSegments(20);
 * well.runShutdownSimulation(24.0, 1.0); // 24 hours, 1-hour steps
 * List&lt;double[]&gt; profiles = well.getTemperatureProfiles();
 * </pre>
 *
 * @author neqsim
 * @version 1.0
 */
public class TransientWellbore extends Pipeline {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(TransientWellbore.class);

  /** Lowest wellhead pressure in bara that a depressurization goes down to. */
  private static final double LOWEST_WELLHEAD_PRESSURE = 1.0;

  /** Largest relative change of density over one integration step before the step is halved. */
  private static final double MAX_DENSITY_CHANGE = 0.02;

  /** Integration steps shorter than this, in meters, are not halved further. */
  private static final double SMALLEST_DEPTH_STEP = 2.0;

  /** Well vertical depth in meters. */
  private double wellDepth = 1000.0;

  /** Tubing inner diameter in meters. */
  private double tubingDiameter = 0.1571;

  /** Formation temperature at wellhead (top) in Kelvin. */
  private double formationTempTop = 277.15;

  /** Formation temperature at bottom-hole in Kelvin. */
  private double formationTempBottom = 316.15;

  /** Number of vertical segments for discretization. */
  private int numberOfSegments = 20;

  /** Cooling time constant for exponential decay toward formation temperature in hours. */
  private double coolingTimeConstant = 5.0;

  /** Overall radial heat transfer coefficient in W/(m2.K). */
  private double radialHeatTransferCoeff = 25.0;

  /** Depressurization rate in bar per hour (0 = no depressurization). */
  private double depressurizationRate = 0.0;

  /** Depths in meters of the starting temperature profile, or null for the default profile. */
  private double[] initialProfileDepths = null;

  /** Temperatures in Kelvin of the starting temperature profile, or null for the default profile. */
  private double[] initialProfileTemperatures = null;

  /**
   * Time step results: list of snapshots, each containing depth vs (T, P, phases, compositions).
   */
  private final List<TransientSnapshot> snapshots = new ArrayList<>();

  /**
   * Constructor for TransientWellbore.
   *
   * @param name the equipment name
   */
  public TransientWellbore(String name) {
    super(name);
  }

  /**
   * Constructor for TransientWellbore with inlet stream.
   *
   * @param name the equipment name
   * @param inletStream the inlet (feed) stream defining initial fluid conditions
   */
  public TransientWellbore(String name, StreamInterface inletStream) {
    super(name, inletStream);
  }

  /**
   * Sets the well depth. The depth is used as the height of the static column, so give the vertical depth of a deviated
   * well.
   *
   * @param depth the vertical well depth in meters
   */
  public void setWellDepth(double depth) {
    this.wellDepth = depth;
  }

  /**
   * Gets the well depth.
   *
   * @return the well depth in meters
   */
  public double getWellDepth() {
    return wellDepth;
  }

  /**
   * Sets the tubing inner diameter. The value is stored only: a static column does not depend on it.
   *
   * @param diameter the inner diameter in meters
   */
  public void setTubingDiameter(double diameter) {
    this.tubingDiameter = diameter;
  }

  /**
   * Gets the tubing inner diameter.
   *
   * @return the inner diameter in meters
   */
  public double getTubingDiameter() {
    return tubingDiameter;
  }

  /**
   * Sets the formation temperature at the wellhead and bottom-hole. A linear geothermal gradient is assumed between
   * these two points.
   *
   * @param topTempKelvin formation temperature at the wellhead in Kelvin
   * @param bottomTempKelvin formation temperature at the bottom-hole in Kelvin
   */
  public void setFormationTemperature(double topTempKelvin, double bottomTempKelvin) {
    this.formationTempTop = topTempKelvin;
    this.formationTempBottom = bottomTempKelvin;
  }

  /**
   * Sets the exponential cooling time constant. The fluid temperature at each segment evolves as: T(t) = T_formation +
   * (T_initial - T_formation) * exp(-t / tau). Smaller values mean faster cooling.
   *
   * @param timeConstantHours the cooling time constant in hours
   */
  public void setShutdownCoolingRate(double timeConstantHours) {
    this.coolingTimeConstant = timeConstantHours;
  }

  /**
   * Gets the cooling time constant.
   *
   * @return the cooling time constant in hours
   */
  public double getShutdownCoolingRate() {
    return coolingTimeConstant;
  }

  /**
   * Sets the radial heat transfer coefficient for heat exchange between wellbore fluid and formation. The value is
   * stored only: the cooling follows the time constant from {@link #setShutdownCoolingRate(double)}.
   *
   * @param coefficient the overall heat transfer coefficient in W/(m2.K)
   */
  public void setRadialHeatTransferCoefficient(double coefficient) {
    this.radialHeatTransferCoeff = coefficient;
  }

  /**
   * Gets the radial heat transfer coefficient.
   *
   * @return the coefficient in W/(m2.K)
   */
  public double getRadialHeatTransferCoefficient() {
    return radialHeatTransferCoeff;
  }

  /**
   * Sets the temperature profile in the well when injection stops, for example from a calculation of the flowing well.
   * Temperatures between the given depths are interpolated linearly. Above the first and below the last depth, the
   * nearest given temperature is used.
   *
   * <p>
   * Without this profile, the well starts at the temperature of the inlet stream at the top and increases linearly by
   * half of the formation temperature rise. That is a rough guess. A well with a high injection rate is often much
   * colder at the bottom.
   * </p>
   *
   * @param depths depths in meters, increasing, or null to go back to the default profile
   * @param temperaturesKelvin temperatures in Kelvin at these depths, or null to go back to the default profile
   * @throws IllegalArgumentException if only one array is null, the lengths differ, the arrays are empty, the depths do
   * not increase, or a value is not a finite number (and positive for temperatures)
   */
  public void setInitialTemperatureProfile(double[] depths, double[] temperaturesKelvin) {
    if (depths == null && temperaturesKelvin == null) {
      this.initialProfileDepths = null;
      this.initialProfileTemperatures = null;
      return;
    }
    if (depths == null || temperaturesKelvin == null || depths.length == 0
        || depths.length != temperaturesKelvin.length) {
      throw new IllegalArgumentException(
          "The initial temperature profile needs depths and temperatures of the same length, with at least one point");
    }
    for (int i = 0; i < depths.length; i++) {
      requirePositive("initial temperature in Kelvin", temperaturesKelvin[i]);
      if (!Double.isFinite(depths[i]) || i > 0 && depths[i] <= depths[i - 1]) {
        throw new IllegalArgumentException("The depths of the initial temperature profile must be finite and increase");
      }
    }
    this.initialProfileDepths = depths.clone();
    this.initialProfileTemperatures = temperaturesKelvin.clone();
  }

  /**
   * Sets the wellhead depressurization rate during shutdown. The wellhead pressure falls at this rate until it is 1
   * bara.
   *
   * @param rateBarPerHour the pressure decrease rate in bar per hour (0 = constant pressure)
   */
  public void setDepressurizationRate(double rateBarPerHour) {
    this.depressurizationRate = rateBarPerHour;
  }

  /**
   * Gets the depressurization rate.
   *
   * @return the rate in bar per hour
   */
  public double getDepressurizationRate() {
    return depressurizationRate;
  }

  /**
   * Sets the number of vertical segments.
   *
   * @param segments the number of segments
   */
  public void setNumberOfSegments(int segments) {
    this.numberOfSegments = segments;
  }

  /**
   * Gets the number of segments.
   *
   * @return the number of segments
   */
  public int getNumberOfSegments() {
    return numberOfSegments;
  }

  /**
   * Runs the shutdown transient simulation. Starting from the initial operating conditions in the inlet stream, the
   * wellbore cools toward the formation temperature over the specified duration.
   *
   * <p>
   * The wellhead pressure and the temperature profile are known at each time. The pressure further down is integrated
   * from the wellhead with the local density. When a flash fails, that depth and all depths below it are marked in
   * {@link TransientSnapshot#flashFailed}, a warning is logged, and the other time steps are still calculated.
   * </p>
   *
   * @param totalTimeHours the total simulation duration in hours
   * @param timeStepHours the time step size in hours
   * @throws IllegalArgumentException if a time, the depth, the number of segments, the cooling time constant, a
   * formation temperature or the depressurization rate cannot be used
   */
  public void runShutdownSimulation(double totalTimeHours, double timeStepHours) {
    checkInput(totalTimeHours, timeStepHours);
    snapshots.clear();

    SystemInterface baseFluid = inStream.getThermoSystem().clone();
    double initialWellheadPressure = baseFluid.getPressure();
    double lowestWellheadPressure = Math.min(LOWEST_WELLHEAD_PRESSURE, initialWellheadPressure);

    double[] depths = new double[numberOfSegments + 1];
    for (int i = 0; i <= numberOfSegments; i++) {
      depths[i] = wellDepth * i / numberOfSegments;
    }
    double[] temperatures = createInitialTemperatures(depths, baseFluid.getTemperature());
    snapshots.add(createSnapshot(0.0, depths, temperatures, initialWellheadPressure, baseFluid));

    // The exact solution of exponential cooling over one time step is the same factor in every step.
    double decayFactor = Math.exp(-timeStepHours / coolingTimeConstant);
    // The small addition keeps the last step when the duration is a multiple of the time step but rounding hides it.
    int numberOfSteps = (int) Math.floor(totalTimeHours / timeStepHours + 1e-9);
    for (int step = 1; step <= numberOfSteps; step++) {
      double time = step * timeStepHours;
      double wellheadPressure = Math.max(lowestWellheadPressure, initialWellheadPressure - depressurizationRate * time);
      temperatures = coolTowardFormation(depths, temperatures, decayFactor);
      snapshots.add(createSnapshot(time, depths, temperatures, wellheadPressure, baseFluid));
    }
    warnAboutFailedFlashes();
  }

  /**
   * Checks the settings before a simulation, so that bad input gives a clear message and not an endless loop or a
   * profile of NaN values.
   *
   * @param totalTimeHours the total simulation duration in hours
   * @param timeStepHours the time step size in hours
   * @throws IllegalArgumentException if a value cannot be used
   */
  private void checkInput(double totalTimeHours, double timeStepHours) {
    if (!Double.isFinite(totalTimeHours) || totalTimeHours < 0.0) {
      throw new IllegalArgumentException("total time in hours must be zero or positive, but is " + totalTimeHours);
    }
    requirePositive("time step in hours", timeStepHours);
    requirePositive("well depth in meters", wellDepth);
    requirePositive("number of segments", numberOfSegments);
    requirePositive("cooling time constant in hours", coolingTimeConstant);
    requirePositive("formation temperature at the top in Kelvin", formationTempTop);
    requirePositive("formation temperature at the bottom in Kelvin", formationTempBottom);
    if (!Double.isFinite(depressurizationRate)) {
      throw new IllegalArgumentException(
          "depressurization rate must be a finite number, but is " + depressurizationRate);
    }
  }

  /**
   * Refuses a value that is not a positive, finite number.
   *
   * @param description what the value is, for the message
   * @param value the value to check
   * @throws IllegalArgumentException if the value is zero, negative, infinite or NaN
   */
  private static void requirePositive(String description, double value) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(description + " must be positive and finite, but is " + value);
    }
  }

  /**
   * Gets the temperatures in the well when injection stops: the profile given by the user, or else a straight line from
   * the inlet temperature with half of the formation temperature rise.
   *
   * @param depths the depths in meters
   * @param inletTemperature the temperature of the inlet stream in Kelvin
   * @return the temperatures in Kelvin at these depths
   */
  private double[] createInitialTemperatures(double[] depths, double inletTemperature) {
    double[] temperatures = new double[depths.length];
    for (int i = 0; i < depths.length; i++) {
      temperatures[i] = initialProfileDepths == null
          ? inletTemperature + 0.5 * (formationTempBottom - formationTempTop) * depths[i] / wellDepth
          : interpolateInitialProfile(depths[i]);
    }
    return temperatures;
  }

  /**
   * Interpolates linearly in the starting temperature profile given by the user, and holds the end values outside it.
   *
   * @param depth the depth in meters
   * @return the temperature in Kelvin
   */
  private double interpolateInitialProfile(double depth) {
    int last = initialProfileDepths.length - 1;
    if (depth <= initialProfileDepths[0]) {
      return initialProfileTemperatures[0];
    }
    for (int i = 1; i <= last; i++) {
      if (depth <= initialProfileDepths[i]) {
        double fraction = (depth - initialProfileDepths[i - 1])
            / (initialProfileDepths[i] - initialProfileDepths[i - 1]);
        return initialProfileTemperatures[i - 1]
            + fraction * (initialProfileTemperatures[i] - initialProfileTemperatures[i - 1]);
      }
    }
    return initialProfileTemperatures[last];
  }

  /**
   * Moves the temperatures one time step toward the formation temperature at each depth.
   *
   * @param depths the depths in meters
   * @param temperatures the temperatures in Kelvin before the step
   * @param decayFactor the part of the temperature difference that is left after the step
   * @return the temperatures in Kelvin after the step
   */
  private double[] coolTowardFormation(double[] depths, double[] temperatures, double decayFactor) {
    double[] cooled = new double[depths.length];
    for (int i = 0; i < depths.length; i++) {
      double formationTemperature = formationTempTop + (formationTempBottom - formationTempTop) * depths[i] / wellDepth;
      cooled[i] = formationTemperature + (temperatures[i] - formationTemperature) * decayFactor;
    }
    return cooled;
  }

  /**
   * Creates a snapshot of the wellbore state at a given time. The pressure is integrated from the wellhead and down,
   * and the state found at the end of each segment is stored.
   *
   * @param timeHours the simulation time in hours
   * @param depths the depth array in meters
   * @param temperatures the temperature array in Kelvin
   * @param wellheadPressure the wellhead pressure in bara
   * @param baseFluid the base fluid for cloning
   * @return a TransientSnapshot with all segment data
   */
  private TransientSnapshot createSnapshot(double timeHours, double[] depths, double[] temperatures,
      double wellheadPressure, SystemInterface baseFluid) {
    TransientSnapshot snapshot = new TransientSnapshot(timeHours, depths.length);
    System.arraycopy(depths, 0, snapshot.depths, 0, depths.length);
    System.arraycopy(temperatures, 0, snapshot.temperatures, 0, depths.length);

    LocalState state = flash(baseFluid, temperatures[0], wellheadPressure);
    snapshot.setState(0, wellheadPressure, state);
    for (int i = 1; i < depths.length; i++) {
      if (state != null) {
        state = integrateSegment(baseFluid, state, depths[i] - depths[i - 1], temperatures[i]);
      }
      // Without a density there is no way to get the pressure further down, so everything below a failure is unknown.
      snapshot.setState(i, state == null ? Double.NaN : state.pressure, state);
    }
    return snapshot;
  }

  /**
   * Integrates dP/dz = density * g down one segment, with a linear temperature between its ends.
   *
   * <p>
   * Each step uses the average of the density at its start and at a first estimate of its end (Heun's method). The
   * density of a boiling fluid changes several times over a few meters, and a long step across that change gives a
   * wrong weight. The step is therefore halved until the density changes little, and doubled again afterwards. The
   * result then hardly depends on the number of segments. A pure fluid has a true jump in density, so the halving stops
   * at {@link #SMALLEST_DEPTH_STEP}. There the error is below the weight of half a step of liquid, about 0.1 bar.
   * </p>
   *
   * @param baseFluid the base fluid for cloning
   * @param top the state at the top of the segment
   * @param length the length of the segment in meters
   * @param bottomTemperature the temperature in Kelvin at the bottom of the segment
   * @return the state at the bottom of the segment, or null if a flash failed
   */
  private static LocalState integrateSegment(SystemInterface baseFluid, LocalState top, double length,
      double bottomTemperature) {
    LocalState state = top;
    double position = 0.0;
    double step = length;
    while (position < length) {
      boolean reachesBottom = position + step >= length * (1.0 - 1e-12);
      double end = reachesBottom ? length : position + step;
      double stepLength = end - position;
      double endTemperature = top.temperature + (bottomTemperature - top.temperature) * end / length;

      LocalState estimate = flash(baseFluid, endTemperature, state.pressure + weight(state.density, stepLength));
      boolean smooth = estimate != null
          && Math.abs(estimate.density - state.density) <= MAX_DENSITY_CHANGE * state.density;
      boolean canHalve = stepLength > SMALLEST_DEPTH_STEP;
      LocalState next = null;
      if (smooth || estimate != null && !canHalve) {
        double averageDensity = 0.5 * (state.density + estimate.density);
        next = flash(baseFluid, endTemperature, state.pressure + weight(averageDensity, stepLength));
      }
      // A shorter step can also get past a single point where the flash fails.
      if (next == null && canHalve) {
        step = 0.5 * stepLength;
        continue;
      }
      if (next == null) {
        return null;
      }
      state = next;
      position = end;
      step = 2.0 * stepLength;
    }
    return state;
  }

  /**
   * Calculates the pressure from the weight of a column of fluid.
   *
   * @param density the density in kg/m3
   * @param height the height of the column in meters
   * @return the pressure in bar
   */
  private static double weight(double density, double height) {
    return density * ThermodynamicConstantsInterface.gravity * height / 1.0e5;
  }

  /**
   * Flashes the fluid at one point in the well.
   *
   * @param baseFluid the base fluid, which is not changed
   * @param temperature the temperature in Kelvin
   * @param pressure the pressure in bara
   * @return the state, or null if the flash failed or gave a density that cannot be used
   */
  private static LocalState flash(SystemInterface baseFluid, double temperature, double pressure) {
    SystemInterface fluid = baseFluid.clone();
    fluid.setTemperature(temperature);
    fluid.setPressure(pressure);
    try {
      new ThermodynamicOperations(fluid).TPflash();
      fluid.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      double density = fluid.getDensity("kg/m3");
      if (Double.isFinite(density) && density > 0.0) {
        return new LocalState(fluid, temperature, pressure, density);
      }
      logger.debug("Density {} kg/m3 at {} K and {} bara cannot be used", density, temperature, pressure);
    } catch (RuntimeException ex) {
      logger.debug("Flash failed at {} K and {} bara", temperature, pressure, ex);
    }
    return null;
  }

  /** Logs one warning for the simulation when at least one depth has no result. */
  private void warnAboutFailedFlashes() {
    int incomplete = 0;
    for (TransientSnapshot snapshot : snapshots) {
      if (snapshot.hasFailedFlash()) {
        incomplete++;
      }
    }
    if (incomplete > 0) {
      logger
          .warn("{}: a flash failed in {} of {} time steps. The pressure below the failure is unknown, and gas can be "
              + "missed there. See flashFailed in the snapshots.", getName(), incomplete, snapshots.size());
    }
  }

  /**
   * Tells if a flash failed at any depth and time in the last simulation. The results are then incomplete, and "no gas
   * found" does not mean that the well has no gas.
   *
   * @return true if at least one depth in one snapshot has no result
   */
  public boolean hasFailedFlashes() {
    for (TransientSnapshot snapshot : snapshots) {
      if (snapshot.hasFailedFlash()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Gets all snapshots from the shutdown simulation.
   *
   * @return a list of TransientSnapshot objects, one per time step
   */
  public List<TransientSnapshot> getSnapshots() {
    return snapshots;
  }

  /**
   * Gets the temperature profiles as a list of double arrays (one per time step).
   *
   * @return list of temperature arrays in Kelvin
   */
  public List<double[]> getTemperatureProfiles() {
    List<double[]> profiles = new ArrayList<>();
    for (TransientSnapshot snap : snapshots) {
      profiles.add(snap.temperatures.clone());
    }
    return profiles;
  }

  /**
   * Gets the time points of each snapshot.
   *
   * @return array of time values in hours
   */
  public double[] getTimePoints() {
    double[] times = new double[snapshots.size()];
    for (int i = 0; i < snapshots.size(); i++) {
      times[i] = snapshots.get(i).timeHours;
    }
    return times;
  }

  /**
   * Returns the maximum concentration of a component in the gas phase of a two-phase state, across all segments and
   * time steps. Depths where the flash failed are not included, so check {@link #hasFailedFlashes()} as well.
   *
   * @param componentName the component to check (e.g., "hydrogen")
   * @return the maximum gas phase mole fraction, or 0 if no two-phase conditions
   */
  public double getMaxGasPhaseConcentration(String componentName) {
    double maxConc = 0.0;
    for (TransientSnapshot snap : snapshots) {
      for (Map<String, Double> gasComp : snap.gasCompositions.values()) {
        Double yi = gasComp.get(componentName);
        if (yi != null && yi > maxConc) {
          maxConc = yi;
        }
      }
    }
    return maxConc;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    // Default run performs a 24-hour shutdown simulation with 1-hour steps
    runShutdownSimulation(24.0, 1.0);

    // Set outlet stream to the wellhead conditions at the final time step
    if (!snapshots.isEmpty()) {
      TransientSnapshot lastSnap = snapshots.get(snapshots.size() - 1);
      SystemInterface outFluid = inStream.getThermoSystem().clone();
      outFluid.setTemperature(lastSnap.temperatures[0]); // wellhead
      outFluid.setPressure(lastSnap.pressures[0]); // wellhead
      ThermodynamicOperations ops = new ThermodynamicOperations(outFluid);
      ops.TPflash();
      outFluid.initProperties();
      outStream.setThermoSystem(outFluid);
      outStream.setCalculationIdentifier(id);
    }
  }

  /** The flashed fluid at one point in the well. */
  private static final class LocalState {
    /** The fluid after the flash. */
    private final SystemInterface fluid;
    /** Temperature in Kelvin. */
    private final double temperature;
    /** Pressure in bara. */
    private final double pressure;
    /** Density in kg/m3 of all phases together. */
    private final double density;

    /**
     * Creates a state.
     *
     * @param fluid the fluid after the flash
     * @param temperature the temperature in Kelvin
     * @param pressure the pressure in bara
     * @param density the density in kg/m3
     */
    private LocalState(SystemInterface fluid, double temperature, double pressure, double density) {
      this.fluid = fluid;
      this.temperature = temperature;
      this.pressure = pressure;
      this.density = density;
    }
  }

  /**
   * A snapshot of the wellbore state at a single time step. Contains depth-dependent profiles of temperature, pressure,
   * phase state, and gas phase compositions.
   */
  public static class TransientSnapshot implements java.io.Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /** Simulation time in hours. */
    public final double timeHours;

    /** Depth array in meters (from top = 0 to bottom = wellDepth). */
    public final double[] depths;

    /** Temperature array in Kelvin at each depth. */
    public final double[] temperatures;

    /** Pressure array in bara at each depth. NaN below a depth where the flash failed. */
    public final double[] pressures;

    /** Density array in kg/m3 of all phases together at each depth. NaN where the flash failed. */
    public final double[] densities;

    /** True at each depth without a result, because the flash failed there or further up. */
    public final boolean[] flashFailed;

    /** Number of phases at each depth. 0 where the flash failed. A pure fluid has one phase on each side of boiling. */
    public final int[] numberOfPhases;

    /**
     * Gas phase mole fraction at each depth (0 = all liquid, 1 = all gas). NaN where the flash failed. A single dense
     * phase can also be named gas; use {@link #densities} to tell them apart.
     */
    public final double[] gasFraction;

    /** Gas phase composition at each depth: segment index to (component name to mole fraction). */
    public final Map<Integer, Map<String, Double>> gasCompositions;

    /**
     * Constructor for TransientSnapshot.
     *
     * @param timeHours the simulation time
     * @param size the number of depth points
     */
    public TransientSnapshot(double timeHours, int size) {
      this.timeHours = timeHours;
      this.depths = new double[size];
      this.temperatures = new double[size];
      this.pressures = new double[size];
      this.densities = new double[size];
      this.flashFailed = new boolean[size];
      this.numberOfPhases = new int[size];
      this.gasFraction = new double[size];
      this.gasCompositions = new LinkedHashMap<>();
    }

    /**
     * Tells if the flash failed at one or more depths.
     *
     * @return true if at least one depth has no result
     */
    public boolean hasFailedFlash() {
      for (boolean failed : flashFailed) {
        if (failed) {
          return true;
        }
      }
      return false;
    }

    /**
     * Stores the pressure, density and phases at one depth.
     *
     * @param index the index of the depth
     * @param pressure the pressure in bara, or NaN if it is unknown
     * @param state the flashed state, or null if the flash failed
     */
    private void setState(int index, double pressure, LocalState state) {
      pressures[index] = pressure;
      if (state == null) {
        flashFailed[index] = true;
        densities[index] = Double.NaN;
        gasFraction[index] = Double.NaN;
        return;
      }
      SystemInterface fluid = state.fluid;
      densities[index] = state.density;
      numberOfPhases[index] = fluid.getNumberOfPhases();
      boolean hasGas = fluid.hasPhaseType("gas");
      if (!hasGas || fluid.getNumberOfPhases() == 1) {
        gasFraction[index] = hasGas ? 1.0 : 0.0;
        return;
      }
      gasFraction[index] = fluid.getBeta(fluid.getPhaseNumberOfPhase("gas"));
      PhaseInterface gas = fluid.getPhase("gas");
      for (int i = 0; i < gas.getNumberOfComponents(); i++) {
        addGasComposition(index, gas.getComponent(i).getComponentName(), gas.getComponent(i).getx());
      }
    }

    /**
     * Adds gas phase composition data for a segment.
     *
     * @param segmentIndex the segment index
     * @param componentName the component name
     * @param moleFraction the mole fraction in the gas phase
     */
    public void addGasComposition(int segmentIndex, String componentName, double moleFraction) {
      Map<String, Double> compMap = gasCompositions.get(segmentIndex);
      if (compMap == null) {
        compMap = new LinkedHashMap<>();
        gasCompositions.put(segmentIndex, compMap);
      }
      compMap.put(componentName, moleFraction);
    }
  }
}
