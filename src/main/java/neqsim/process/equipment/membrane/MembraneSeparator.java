package neqsim.process.equipment.membrane;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.mechanicaldesign.membrane.MembraneMechanicalDesign;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.util.monitor.MembraneResponse;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.PressureUnit;

/**
 * Membrane unit for gas with one inlet stream and two outlet streams (retentate and permeate).
 *
 * <p>
 * Give either a permeate fraction for each component, or permeabilities with a membrane area and a permeate pressure.
 * With permeabilities the unit is calculated as cross flow: the feed flows along the membrane, the permeate leaves at
 * once, and each component passes in proportion to the difference in partial pressure. Both outlets get the temperature
 * that closes the energy balance.
 * </p>
 *
 * @author esol
 */
public class MembraneSeparator extends ProcessEquipmentBaseClass {
  private static final long serialVersionUID = 1000;

  /** Retains sizing inputs and results across plant reports and design runs. */
  private MembraneMechanicalDesign mechanicalDesign;

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    getMechanicalDesign();
  }

  /** {@inheritDoc} */
  @Override
  public MembraneMechanicalDesign getMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> mechanicalDesign,
        () -> mechanicalDesign = new MembraneMechanicalDesign(this));
  }

  private static final Logger logger = LogManager.getLogger(MembraneSeparator.class);

  private StreamInterface inletStream;
  private StreamInterface permeateStream;
  private StreamInterface retentateStream;
  private final Map<String, Double> permeateFractions = new HashMap<>();
  private final Map<String, Double> permeabilities = new HashMap<>();
  private double defaultPermeateFraction = 0.0;
  private double membraneArea = 0.0; // m2

  /** One GPU in mol/(m2*s*Pa). */
  private static final double GPU = 3.35e-10;

  /** Number of steps along the membrane. */
  private static final int STEPS = 2000;

  /** Pressure of the permeate in bara, NaN when not given. */
  private double permeatePressure = Double.NaN;

  /** Pressure drop from feed to retentate in bar. */
  private double pressureDrop = 0.0;

  /** Permeated share of each component in the last run. */
  private final Map<String, Double> recoveries = new HashMap<>();

  /**
   * Constructor for MembraneSeparator.
   *
   * @param name a {@link java.lang.String} object
   */
  public MembraneSeparator(String name) {
    super(name);
  }

  /**
   * Constructor for MembraneSeparator.
   *
   * @param name a {@link java.lang.String} object
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public MembraneSeparator(String name, StreamInterface inletStream) {
    this(name);
    setInletStream(inletStream);
  }

  /**
   * Setter for the field <code>inletStream</code>.
   *
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setInletStream(StreamInterface inletStream) {
    this.inletStream = inletStream;
    this.permeateStream = new Stream(getName() + " permeate", inletStream.getThermoSystem().clone());
    this.retentateStream = new Stream(getName() + " retentate", inletStream.getThermoSystem().clone());
  }

  /**
   * Getter for the field <code>permeateStream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getPermeateStream() {
    return permeateStream;
  }

  /**
   * Gets the inlet stream.
   *
   * @return inlet stream
   */
  public StreamInterface getInletStream() {
    return inletStream;
  }

  /**
   * Getter for the field <code>retentateStream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getRetentateStream() {
    return retentateStream;
  }

  /** {@inheritDoc} */
  @Override
  public java.util.List<StreamInterface> getInletStreams() {
    if (inletStream == null) {
      return java.util.Collections.emptyList();
    }
    return java.util.Collections.singletonList(inletStream);
  }

  /** {@inheritDoc} */
  @Override
  public java.util.List<StreamInterface> getOutletStreams() {
    java.util.List<StreamInterface> out = new java.util.ArrayList<>();
    if (permeateStream != null) {
      out.add(permeateStream);
    }
    if (retentateStream != null) {
      out.add(retentateStream);
    }
    return out;
  }

  /**
   * Set membrane area used for permeability calculations.
   *
   * @param area membrane area in m^2
   * @throws IllegalArgumentException if the area is negative
   */
  public void setMembraneArea(double area) {
    if (!(area >= 0.0) || Double.isInfinite(area)) {
      throw new IllegalArgumentException("Membrane area must be zero or higher, was " + area);
    }
    this.membraneArea = area;
  }

  /**
   * Sets the pressure of the permeate stream. It is needed with permeabilities. With permeate fractions the permeate
   * keeps the feed pressure when it is not set.
   *
   * @param pressure permeate pressure
   * @param unit pressure unit, for example bara
   * @throws IllegalArgumentException if the pressure is nonfinite or not above zero
   */
  public void setPermeatePressure(double pressure, String unit) {
    double value = new PressureUnit(pressure, unit).getValue("bara");
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(
          "Permeate pressure must be finite and above zero, was " + pressure + " " + unit);
    }
    this.permeatePressure = value;
  }

  /**
   * Gets the pressure of the permeate stream.
   *
   * @return permeate pressure in bara, NaN when it is not set
   */
  public double getPermeatePressure() {
    return permeatePressure;
  }

  /**
   * Sets the pressure drop on the feed side.
   *
   * @param drop pressure drop from feed to retentate in bar
   * @throws IllegalArgumentException if the value is negative or nonfinite
   */
  public void setPressureDrop(double drop) {
    if (!Double.isFinite(drop) || drop < 0.0) {
      throw new IllegalArgumentException("Pressure drop must be finite and zero or higher, was " + drop);
    }
    this.pressureDrop = drop;
  }

  /**
   * Gets the pressure drop on the feed side.
   *
   * @return pressure drop in bar
   */
  public double getPressureDrop() {
    return pressureDrop;
  }

  /**
   * Gets the membrane area.
   *
   * @return membrane area in m^2
   */
  public double getMembraneArea() {
    return membraneArea;
  }

  /**
   * Specify permeability coefficient for a component.
   *
   * @param component component name
   * @param permeability permeability in mol/(m2*s*Pa), also called permeance
   * @throws IllegalArgumentException if the value is negative
   */
  public void setPermeability(String component, double permeability) {
    if (!(permeability >= 0.0) || Double.isInfinite(permeability)) {
      throw new IllegalArgumentException(
          "Permeability of " + component + " must be zero or higher, was " + permeability);
    }
    permeabilities.put(component, permeability);
  }

  /**
   * Specify permeability coefficient for a component.
   *
   * @param component component name
   * @param permeability permeability
   * @param unit "GPU" or "mol/(m2*s*Pa)"
   * @throws IllegalArgumentException if the unit is not known or the value is negative
   */
  public void setPermeability(String component, double permeability, String unit) {
    if ("GPU".equalsIgnoreCase(unit)) {
      setPermeability(component, permeability * GPU);
    } else if ("mol/(m2*s*Pa)".equals(unit)) {
      setPermeability(component, permeability);
    } else {
      throw new IllegalArgumentException("Unknown permeability unit " + unit + ". Use GPU or mol/(m2*s*Pa)");
    }
  }

  /**
   * Specify permeabilities for several components.
   *
   * @param values permeability in mol/(m2*s*Pa) by component name
   */
  public void setPermeabilities(Map<String, Double> values) {
    values.forEach(this::setPermeability);
  }

  /**
   * Gets the permeabilities.
   *
   * @return permeability in mol/(m2*s*Pa) by component name
   */
  public Map<String, Double> getPermeabilities() {
    return Collections.unmodifiableMap(permeabilities);
  }

  /**
   * Specify permeate fractions for several components.
   *
   * @param values permeate fraction (0-1) by component name
   */
  public void setPermeateFractions(Map<String, Double> values) {
    values.forEach(this::setPermeateFraction);
  }

  /**
   * Gets the permeate fractions that are set for single components.
   *
   * @return permeate fraction (0-1) by component name
   */
  public Map<String, Double> getPermeateFractions() {
    return Collections.unmodifiableMap(permeateFractions);
  }

  /**
   * Gets the permeate fraction of the components that have no own value.
   *
   * @return permeate fraction (0-1)
   */
  public double getDefaultPermeateFraction() {
    return defaultPermeateFraction;
  }

  /**
   * Gets the share of a component that went to the permeate in the last run.
   *
   * @param component component name
   * @return share from 0 to 1, NaN when the component is not in the feed
   */
  public double getPermeateRecovery(String component) {
    return recoveries.getOrDefault(component, Double.NaN);
  }

  /**
   * Gets the share of the feed that went to the permeate.
   *
   * @return molar stage cut from 0 to 1
   */
  public double getStageCut() {
    return permeateStream.getFlowRate("mole/sec") / inletStream.getFlowRate("mole/sec");
  }

  /**
   * Remove any permeate fractions set previously.
   */
  public void clearPermeateFractions() {
    permeateFractions.clear();
    defaultPermeateFraction = 0.0;
  }

  /**
   * Set a global permeate fraction used for all components not explicitly set.
   *
   * @param fraction permeate fraction (0-1)
   * @throws IllegalArgumentException if the value is outside 0 to 1
   */
  public void setDefaultPermeateFraction(double fraction) {
    checkFraction("other components", fraction);
    this.defaultPermeateFraction = fraction;
  }

  /**
   * Checks a permeate fraction.
   *
   * @param component component name for the message
   * @param fraction permeate fraction
   */
  private static void checkFraction(String component, double fraction) {
    if (!(fraction >= 0.0 && fraction <= 1.0)) {
      throw new IllegalArgumentException(
          "Permeate fraction of " + component + " must be from 0 to 1 and not in percent, was " + fraction);
    }
  }

  /**
   * Specify permeate fraction for a component.
   *
   * @param component component name
   * @param fraction permeate fraction (0-1)
   * @throws IllegalArgumentException if the value is outside 0 to 1
   */
  public void setPermeateFraction(String component, double fraction) {
    checkFraction(component, fraction);
    permeateFractions.put(component, fraction);
  }

  /** {@inheritDoc} */
  @Override
  public boolean needRecalculation() {
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    SystemInterface feed = inletStream.getThermoSystem().clone();
    double retentatePressure = feed.getPressure("bara") - pressureDrop;
    if (!Double.isFinite(retentatePressure) || retentatePressure <= 0.0) {
      throw new IllegalArgumentException("Membrane " + getName()
          + " requires a positive, finite retentate pressure. Check feed pressure and pressure drop");
    }
    checkComponentNames(permeabilities, feed);
    checkComponentNames(permeateFractions, feed);
    int components = feed.getNumberOfComponents();
    double[] moles = new double[components];
    for (int i = 0; i < components; i++) {
      moles[i] = feed.getComponent(i).getNumberOfmoles();
    }
    boolean usePermeability = !permeabilities.isEmpty() && membraneArea > 0.0;
    double[] permeate = usePermeability ? calcCrossFlow(feed, moles) : new double[components];
    recoveries.clear();
    for (int i = 0; i < components; i++) {
      String name = feed.getComponent(i).getComponentName();
      if (!usePermeability) {
        permeate[i] = moles[i] * permeateFractions.getOrDefault(name, defaultPermeateFraction);
      }
      recoveries.put(name, moles[i] > 0.0 ? permeate[i] / moles[i] : 0.0);
    }

    double[] retentate = new double[components];
    for (int i = 0; i < components; i++) {
      retentate[i] = moles[i] - permeate[i];
    }
    SystemInterface permeateFluid = createOutlet(feed, moles, permeate);
    SystemInterface retentateFluid = createOutlet(feed, moles, retentate);
    if (!Double.isNaN(permeatePressure)) {
      permeateFluid.setPressure(permeatePressure, "bara");
    }
    retentateFluid.setPressure(retentatePressure, "bara");
    flashOutlets(feed, permeateFluid, retentateFluid);

    permeateStream.setThermoSystem(permeateFluid);
    retentateStream.setThermoSystem(retentateFluid);
    retentateStream.setCalculationIdentifier(id);
    permeateStream.setCalculationIdentifier(id);
    setCalculationIdentifier(id);
  }

  /**
   * Checks that all components with a value are in the feed.
   *
   * @param values values by component name
   * @param feed feed fluid
   */
  private void checkComponentNames(Map<String, Double> values, SystemInterface feed) {
    for (String component : values.keySet()) {
      if (!feed.hasComponent(component)) {
        throw new IllegalArgumentException("Membrane " + getName() + " has a value for " + component
            + ", which is not in the feed: " + String.join(", ", feed.getComponentNames()));
      }
    }
  }

  /**
   * Calculates the permeate for cross flow. In each step the flux of a component is Q (pf x - pp y), with y as the
   * share of that component in the flux.
   *
   * @param feed feed fluid
   * @param moles feed of each component in mol/s
   * @return permeate of each component in mol/s
   */
  private double[] calcCrossFlow(SystemInterface feed, double[] moles) {
    if (Double.isNaN(permeatePressure)) {
      throw new IllegalStateException("Membrane " + getName() + " needs a permeate pressure with permeabilities");
    }
    if (feed.getNumberOfPhases() > 1) {
      logger.warn("The feed of membrane {} has liquid. It is calculated as gas", getName());
    }
    double feedPressure = feed.getPressure("Pa");
    double lowPressure = permeatePressure * 1.0e5;
    double areaStep = membraneArea / STEPS;
    double[] permeability = new double[moles.length];
    for (int i = 0; i < moles.length; i++) {
      permeability[i] = permeabilities.getOrDefault(feed.getComponent(i).getComponentName(), 0.0);
    }
    double[] left = moles.clone();
    double[] flux = new double[moles.length];
    for (int step = 0; step < STEPS; step++) {
      double pressure = feedPressure - pressureDrop * 1.0e5 * (step + 0.5) / STEPS;
      if (pressure <= lowPressure || !calcFlux(left, permeability, pressure, lowPressure, flux)) {
        break;
      }
      for (int i = 0; i < left.length; i++) {
        left[i] = Math.max(0.0, left[i] - flux[i] * areaStep);
      }
    }
    double[] permeate = new double[moles.length];
    for (int i = 0; i < moles.length; i++) {
      permeate[i] = moles[i] - left[i];
    }
    return permeate;
  }

  /**
   * Calculates the flux at one place. The total flux is the one where the shares of the components add up to one.
   *
   * @param flow flow of each component on the feed side in mol/s
   * @param permeability permeability of each component in mol/(m2*s*Pa)
   * @param highPressure pressure on the feed side in Pa
   * @param lowPressure pressure on the permeate side in Pa
   * @param flux result, flux of each component in mol/(m2*s)
   * @return false when nothing passes
   */
  private static boolean calcFlux(double[] flow, double[] permeability, double highPressure, double lowPressure,
      double[] flux) {
    double total = 0.0;
    for (double value : flow) {
      total += value;
    }
    double high = 0.0;
    for (int i = 0; i < flow.length; i++) {
      flux[i] = total > 0.0 ? permeability[i] * highPressure * flow[i] / total : 0.0;
      high += flux[i];
    }
    if (!(high > 0.0)) {
      return false;
    }
    double low = 0.0;
    for (int iteration = 0; iteration < 60; iteration++) {
      double middle = 0.5 * (low + high);
      double sum = 0.0;
      for (int i = 0; i < flow.length; i++) {
        sum += flux[i] / (middle + permeability[i] * lowPressure);
      }
      if (sum > 1.0) {
        low = middle;
      } else {
        high = middle;
      }
    }
    for (int i = 0; i < flow.length; i++) {
      flux[i] *= high / (high + permeability[i] * lowPressure);
    }
    return true;
  }

  /**
   * Creates an outlet fluid. An outlet without flow keeps the feed composition with a negligible flow, because an empty
   * fluid can not be flashed.
   *
   * @param feed feed fluid
   * @param feedMoles feed of each component in mol/s
   * @param moles outlet of each component in mol/s
   * @return fluid at feed conditions, not flashed
   */
  private static SystemInterface createOutlet(SystemInterface feed, double[] feedMoles, double[] moles) {
    double feedTotal = 0.0;
    double total = 0.0;
    for (int i = 0; i < moles.length; i++) {
      feedTotal += feedMoles[i];
      total += moles[i];
    }
    boolean empty = total <= 1.0e-12 * feedTotal;
    SystemInterface outlet = feed.clone();
    for (int i = 0; i < moles.length; i++) {
      String name = feed.getComponent(i).getComponentName();
      outlet.addComponent(name, -feedMoles[i]);
      outlet.addComponent(name, empty ? 1.0e-12 * feedMoles[i] : moles[i]);
    }
    return outlet;
  }

  /**
   * Flashes both outlets at the temperature where they have the enthalpy of the feed together. The gas that expands
   * through the membrane is cooled, and the outlets exchange heat through it.
   *
   * @param feed feed fluid
   * @param permeateFluid permeate at its pressure
   * @param retentateFluid retentate at its pressure
   */
  private void flashOutlets(SystemInterface feed, SystemInterface permeateFluid, SystemInterface retentateFluid) {
    double temperature = feed.getTemperature();
    feed.init(2);
    double enthalpy = feed.getEnthalpy();
    double error = enthalpyAt(permeateFluid, temperature) + enthalpyAt(retentateFluid, temperature) - enthalpy;
    if (pressureDrop == 0.0 && Double.isNaN(permeatePressure)) {
      return;
    }
    for (int i = 0; i < 20 && Math.abs(error) > 1.0e-8 * Math.abs(feed.getCp() * temperature); i++) {
      temperature -= error / (permeateFluid.getCp() + retentateFluid.getCp());
      error = enthalpyAt(permeateFluid, temperature) + enthalpyAt(retentateFluid, temperature) - enthalpy;
    }
  }

  /**
   * Flashes a fluid at a temperature.
   *
   * @param fluid fluid, which gets the temperature
   * @param temperature temperature in K
   * @return enthalpy in W
   */
  private static double enthalpyAt(SystemInterface fluid, double temperature) {
    fluid.setTemperature(temperature);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(2);
    return fluid.getEnthalpy();
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(new MembraneResponse(this));
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    run(id);
    increaseTime(dt);
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    double inletFlow = inletStream.getThermoSystem().getFlowRate(unit);
    double outletFlow = permeateStream.getThermoSystem().getFlowRate(unit)
        + retentateStream.getThermoSystem().getFlowRate(unit);
    return outletFlow - inletFlow;
  }
}
