package neqsim.process.equipment.heatexchanger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleUnaryOperator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.heatexchanger.EvaporatorMechanicalDesign;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Multi-effect evaporator for concentration of solutions.
 *
 * <p>
 * Models a series of evaporator effects at decreasing pressures with forward feed. Heat is added only to the first
 * effect. The vapor from each effect condenses and heats the next one, which saves steam. Commonly used in sugar
 * refining, dairy processing, and bio-product concentration.
 * </p>
 *
 * <p>
 * Each effect is a flash at given pressure and enthalpy. The model finds the heat to the first effect that gives the
 * target concentration factor. There is no heat loss, and the heating surface is large enough for the heat of
 * condensation to be transferred. The outlet with vapor condensate has the condensate from all effects and the vapor
 * from the last one, at the last pressure, so the energy balance over the whole unit is closed.
 * </p>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * MultiEffectEvaporator evap = new MultiEffectEvaporator("MEE", feedStream);
 * evap.setNumberOfEffects(3);
 * evap.setFirstEffectPressure(2.0); // bara
 * evap.setLastEffectPressure(0.2); // bara
 * evap.setTargetConcentrationFactor(3.0); // feed mass divided by concentrate mass
 * evap.run();
 *
 * StreamInterface concentrate = evap.getConcentrateStream();
 * StreamInterface condensate = evap.getVaporCondensateStream();
 * </pre>
 *
 * @author NeqSim team
 * @version 1.0
 */
public class MultiEffectEvaporator extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(MultiEffectEvaporator.class);

  /** Largest accepted relative error of the concentrate flow. */
  private static final double CONCENTRATE_TOLERANCE = 1.0e-7;

  /** Largest accepted relative error of the heat from a vapor that condenses in part. */
  private static final double CONDENSATION_TOLERANCE = 1.0e-8;

  /** Relative difference to the wanted concentrate flow when there is no concentrate. */
  private static final double NEARLY_DRY = -1.0;

  /** Largest number of steps to find a heat input that is too high. */
  private static final int MAX_HEATING_STEPS = 60;

  /** Critical temperature in K below which a component counts as gas. Such components boil below about 0 C. */
  private static final double GAS_CRITICAL_TEMPERATURE = 430.0;

  /** Vapor-liquid ratio in the boiling liquid without gas, below which a component stays in the concentrate. */
  private static final double NON_VOLATILE_LIMIT = 1.0e-3;

  /** Rough heat of evaporation in J/kg. Only used for the first guess. */
  private static final double LATENT_HEAT_GUESS = 2.3e6;

  /** Inlet feed stream. */
  private StreamInterface inletStream;

  /** Concentrated liquid outlet stream. */
  private StreamInterface concentrateStream;

  /** Combined vapor/condensate outlet stream. */
  private StreamInterface vaporCondensateStream;

  /** Number of evaporator effects. */
  private int numberOfEffects = 3;

  /** Pressure of the first (highest pressure) effect in bara. */
  private double firstEffectPressure = 2.0;

  /** Pressure of the last (lowest pressure) effect in bara. */
  private double lastEffectPressure = 0.2;

  /** Target concentration factor (ratio of feed to concentrate flow). */
  private double targetConcentrationFactor = 3.0;

  /** Overall heat transfer coefficient in W/(m2*K). */
  private double overallHeatTransferCoefficient = 2000.0;

  /** Specified thermal design duty for each effect in kW. */
  private double[] designDutiesKw;

  /** Effective condensing-to-boiling temperature difference for each effect in K. */
  private double[] designApproachesK;

  /** Mechanical design view of the current effect basis. */
  private transient EvaporatorMechanicalDesign mechanicalDesign;

  /** Heat given off by the heating steam in kJ/kg. */
  private double steamHeatOfCondensation = 2200.0;

  /** Total steam consumption in kg/hr (calculated). */
  private double steamConsumption = 0.0;

  /** Steam economy (kg evaporated / kg steam used), NaN when no steam is used. */
  private double steamEconomy = Double.NaN;

  /** Heat to the first effect in W (calculated). */
  private double heatDuty = 0.0;

  /** Feed mass flow divided by concentrate mass flow (calculated). */
  private double concentrationFactor = Double.NaN;

  /** Heat to each effect in kW (calculated). */
  private double[] effectDutiesKw = new double[0];

  /** Temperature in each effect in K (calculated). */
  private double[] effectTemperaturesK = new double[0];

  /** Pressures for each effect (calculated from first/last). */
  private List<Double> effectPressures = new ArrayList<Double>();

  /**
   * Constructor for MultiEffectEvaporator.
   *
   * @param name name of the evaporator
   */
  public MultiEffectEvaporator(String name) {
    super(name);
  }

  /**
   * Constructor for MultiEffectEvaporator with inlet stream.
   *
   * @param name name of the evaporator
   * @param inletStream the feed stream
   */
  public MultiEffectEvaporator(String name, StreamInterface inletStream) {
    super(name);
    setInletStream(inletStream);
  }

  /**
   * Set the inlet feed stream.
   *
   * @param inletStream the feed stream
   */
  public void setInletStream(StreamInterface inletStream) {
    this.inletStream = inletStream;
    SystemInterface sys = inletStream.getThermoSystem().clone();
    concentrateStream = new Stream(getName() + " concentrate", sys);
    vaporCondensateStream = new Stream(getName() + " vapor condensate", sys.clone());
  }

  /**
   * Get the inlet stream.
   *
   * @return inlet stream
   */
  public StreamInterface getInletStream() {
    return inletStream;
  }

  /**
   * Get the concentrated liquid outlet stream.
   *
   * @return concentrate stream
   */
  public StreamInterface getConcentrateStream() {
    return concentrateStream;
  }

  /**
   * Get the combined vapor condensate stream.
   *
   * @return vapor condensate stream
   */
  public StreamInterface getVaporCondensateStream() {
    return vaporCondensateStream;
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
    if (concentrateStream != null) {
      out.add(concentrateStream);
    }
    if (vaporCondensateStream != null) {
      out.add(vaporCondensateStream);
    }
    return out;
  }

  /**
   * Set the number of evaporator effects.
   *
   * @param effects number of effects (1-7 typically)
   */
  public void setNumberOfEffects(int effects) {
    if (effects < 1) {
      throw new IllegalArgumentException("Number of effects must be at least 1");
    }
    if (numberOfEffects != effects) {
      designDutiesKw = null;
      designApproachesK = null;
    }
    this.numberOfEffects = effects;
  }

  /**
   * Get the number of effects.
   *
   * @return number of effects
   */
  public int getNumberOfEffects() {
    return numberOfEffects;
  }

  /**
   * Set the first (highest) effect pressure.
   *
   * @param pressure pressure in bara
   */
  public void setFirstEffectPressure(double pressure) {
    this.firstEffectPressure = pressure;
  }

  /**
   * Get the first effect pressure.
   *
   * @return pressure in bara
   */
  public double getFirstEffectPressure() {
    return firstEffectPressure;
  }

  /**
   * Set the last (lowest) effect pressure.
   *
   * @param pressure pressure in bara
   */
  public void setLastEffectPressure(double pressure) {
    this.lastEffectPressure = pressure;
  }

  /**
   * Get the last effect pressure.
   *
   * @return pressure in bara
   */
  public double getLastEffectPressure() {
    return lastEffectPressure;
  }

  /**
   * Set the target concentration factor.
   *
   * @param factor ratio of feed mass flow to concentrate mass flow, at least 1
   * @throws IllegalArgumentException if the factor is below 1 or not finite
   */
  public void setTargetConcentrationFactor(double factor) {
    if (!(factor >= 1.0) || Double.isInfinite(factor)) {
      throw new IllegalArgumentException("Target concentration factor must be at least 1 and finite, got " + factor);
    }
    this.targetConcentrationFactor = factor;
  }

  /**
   * Get the target concentration factor.
   *
   * @return concentration factor
   */
  public double getTargetConcentrationFactor() {
    return targetConcentrationFactor;
  }

  /**
   * Set the overall heat transfer coefficient.
   *
   * @param u heat transfer coefficient in W/(m2*K)
   */
  public void setOverallHeatTransferCoefficient(double u) {
    if (!Double.isFinite(u) || u <= 0.0) {
      throw new IllegalArgumentException("Overall heat transfer coefficient must be positive and finite");
    }
    this.overallHeatTransferCoefficient = u;
  }

  /**
   * Get the overall heat transfer coefficient.
   *
   * @return U in W/(m2*K)
   */
  public double getOverallHeatTransferCoefficient() {
    return overallHeatTransferCoefficient;
  }

  /**
   * Sizes the heating surface of each effect from its thermal design duty and net temperature difference. For
   * condensing and boiling fluids this is the corrected effective driving temperature difference, including
   * boiling-point elevation and inter-effect losses. The calculated duties are in {@link #getEffectDuties()}. The
   * process calculation does not determine the temperature of the heating steam.
   *
   * @param dutiesKw nonnegative heat-transfer duty per effect in kW, with at least one active effect
   * @param approachesK positive net temperature difference per effect in K
   * @return total required heat transfer area in square metres
   * @throws IllegalArgumentException when the basis is incomplete, nonfinite or outside these bounds
   */
  public double sizeForEffectDuties(double[] dutiesKw, double[] approachesK) {
    if (dutiesKw == null || approachesK == null || dutiesKw.length != numberOfEffects
        || approachesK.length != numberOfEffects) {
      throw new IllegalArgumentException("Specify one duty and temperature approach per effect");
    }
    double[] duties = dutiesKw.clone();
    double[] approaches = approachesK.clone();
    double area = 0.0;
    for (int i = 0; i < duties.length; i++) {
      if (!Double.isFinite(duties[i]) || duties[i] < 0.0 || !Double.isFinite(approaches[i]) || approaches[i] <= 0.0) {
        throw new IllegalArgumentException("Each effect requires finite nonnegative duty and positive approach");
      }
      area += effectArea(duties[i], approaches[i]);
    }
    if (!Double.isFinite(area) || area <= 0.0) {
      throw new IllegalArgumentException("The supplied basis must give a finite positive heating surface");
    }
    designDutiesKw = duties;
    designApproachesK = approaches;
    return area;
  }

  /**
   * Calculates one effect's required surface using Q = U A delta-T.
   *
   * @param dutyKw heat duty in kW
   * @param approachK temperature difference in K
   * @return required surface in square metres
   */
  private double effectArea(double dutyKw, double approachK) {
    return dutyKw / overallHeatTransferCoefficient * (1000.0 / approachK);
  }

  /**
   * Gets the required heat-transfer surface of each effect using the current coefficient.
   *
   * @return a new array of areas in square metres, empty until the effect basis is supplied
   */
  public double[] getEffectHeatTransferAreas() {
    if (designDutiesKw == null) {
      return new double[0];
    }
    double[] areas = new double[designDutiesKw.length];
    for (int i = 0; i < areas.length; i++) {
      areas[i] = effectArea(designDutiesKw[i], designApproachesK[i]);
    }
    return areas;
  }

  /**
   * Gets the sum of the heating surfaces of the effects.
   *
   * @return required surface in square metres, or NaN when a thermal sizing basis is missing
   */
  public double getTotalHeatTransferArea() {
    if (designDutiesKw == null) {
      return Double.NaN;
    }
    double sum = 0.0;
    for (double area : getEffectHeatTransferAreas()) {
      sum += area;
    }
    return sum;
  }

  /** {@inheritDoc} */
  @Override
  public EvaporatorMechanicalDesign getMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> mechanicalDesign,
        () -> mechanicalDesign = new EvaporatorMechanicalDesign(this));
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    getMechanicalDesign();
  }

  /**
   * Get the steam economy: evaporated mass divided by the mass of heating steam.
   *
   * @return kg evaporated per kg steam, or NaN when no steam is used or the unit has not been run
   */
  public double getSteamEconomy() {
    return steamEconomy;
  }

  /**
   * Get the steam consumption of the first effect.
   *
   * @return steam consumption in kg/hr
   */
  public double getSteamConsumption() {
    return steamConsumption;
  }

  /**
   * Set the heat that one kilogram of heating steam gives off. It is used to calculate the steam consumption.
   *
   * @param heatOfCondensation heat in kJ/kg; the standard value 2200 is for saturated steam at about 2 bara
   * @throws IllegalArgumentException if the value is not positive and finite
   */
  public void setSteamHeatOfCondensation(double heatOfCondensation) {
    if (!(heatOfCondensation > 0.0) || Double.isInfinite(heatOfCondensation)) {
      throw new IllegalArgumentException("Heat of condensation must be positive and finite, got " + heatOfCondensation);
    }
    this.steamHeatOfCondensation = heatOfCondensation;
  }

  /**
   * Get the heat that one kilogram of heating steam gives off.
   *
   * @return heat in kJ/kg
   */
  public double getSteamHeatOfCondensation() {
    return steamHeatOfCondensation;
  }

  /**
   * Get the calculated heat to the first effect.
   *
   * @return heat in W
   */
  public double getHeatDuty() {
    return heatDuty;
  }

  /**
   * Get the calculated concentration factor. It is higher than the target if the feed is so hot that it evaporates more
   * without added heat.
   *
   * @return feed mass flow divided by concentrate mass flow, or NaN if the unit has not been run
   */
  public double getConcentrationFactor() {
    return concentrationFactor;
  }

  /**
   * Get the calculated heat to each effect. The first is from the heating steam and the others from condensing vapor.
   *
   * @return new array with heat in kW, empty if the unit has not been run
   */
  public double[] getEffectDuties() {
    return effectDutiesKw.clone();
  }

  /**
   * Get the calculated temperature in each effect.
   *
   * @return new array with temperatures in K, empty if the unit has not been run
   */
  public double[] getEffectTemperatures() {
    return effectTemperaturesK.clone();
  }

  /**
   * Calculate the pressure distribution across effects using geometric spacing.
   */
  private void calculateEffectPressures() {
    effectPressures.clear();
    if (numberOfEffects == 1) {
      effectPressures.add(lastEffectPressure);
      return;
    }
    for (int i = 0; i < numberOfEffects; i++) {
      double fraction = (double) i / (numberOfEffects - 1);
      // Geometric interpolation
      double pressure = firstEffectPressure * Math.pow(lastEffectPressure / firstEffectPressure, fraction);
      effectPressures.add(pressure);
    }
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if the pressures are not valid, if the target asks for more than the volatile part of
   * the feed, or if no heat input gives the target
   */
  @Override
  public void run(UUID id) {
    validatePressures();
    calculateEffectPressures();
    SystemInterface feed = inletStream.getThermoSystem().clone();
    if (!(feed.getTotalNumberOfMoles() > 0.0)) {
      setEmptyResult(feed);
      setCalculationIdentifier(id);
      return;
    }
    // Just above the bubble point the flash needs the stability check to see that vapor forms.
    feed.setMultiPhaseCheck(true);
    feed.init(3);
    double feedMass = massFlow(feed);
    double targetMass = feedMass / targetConcentrationFactor;
    checkTargetIsPossible(feed, feedMass, targetMass);

    setResult(solveEffects(feed, feedMass, targetMass), feedMass);
    setCalculationIdentifier(id);
  }

  /**
   * Checks the pressures of the first and last effect.
   */
  private void validatePressures() {
    boolean positive = firstEffectPressure > 0.0 && lastEffectPressure > 0.0;
    if (!positive || numberOfEffects > 1 && lastEffectPressure > firstEffectPressure) {
      throw new IllegalStateException("Evaporator '" + getName() + "' needs positive pressures that do not rise from "
          + "the first effect (" + firstEffectPressure + " bara) to the last (" + lastEffectPressure + " bara)");
    }
  }

  /**
   * Sets zero flow in both outlets for a feed without flow.
   *
   * @param feed feed fluid without flow
   */
  private void setEmptyResult(SystemInterface feed) {
    concentrateStream.setThermoSystem(feed);
    vaporCondensateStream.setThermoSystem(feed.clone());
    heatDuty = 0.0;
    steamConsumption = 0.0;
    steamEconomy = Double.NaN;
    concentrationFactor = Double.NaN;
    effectDutiesKw = new double[numberOfEffects];
    effectTemperaturesK = new double[0];
  }

  /**
   * Stops a target that can only be reached by evaporating components that stay in the liquid, such as sugar.
   *
   * <p>
   * A component stays in the liquid if its vapor-liquid ratio K is below 0.001 at the bubble point in the first effect.
   * Gas such as carbon dioxide would give a much too low bubble point, so it is left out.
   * </p>
   *
   * @param feed feed fluid
   * @param feedMass feed mass flow in kg/s
   * @param targetMass wanted concentrate mass flow in kg/s
   */
  private void checkTargetIsPossible(SystemInterface feed, double feedMass, double targetMass) {
    double[] kValues = findBoilingKValues(feed);
    double remainingMass = 0.0;
    for (int i = 0; i < kValues.length; i++) {
      if (kValues[i] < NON_VOLATILE_LIMIT) {
        remainingMass += feed.getComponent(i).getNumberOfmoles() * feed.getComponent(i).getMolarMass();
      }
    }
    if (targetMass <= remainingMass) {
      throw new IllegalStateException(String.format(Locale.ROOT,
          "Evaporator '%s' cannot reach the concentration factor %.3g: %.1f %% of the feed mass does not evaporate, so "
              + "the factor must be below %.3f",
          getName(), targetConcentrationFactor, 100.0 * remainingMass / feedMass, feedMass / remainingMass));
    }
  }

  /**
   * Vapor-liquid ratios at the bubble point of the feed without gas.
   *
   * @param feed feed fluid
   * @return K of each component; infinite for gas, and NaN for all if there is no bubble point
   */
  private double[] findBoilingKValues(SystemInterface feed) {
    double[] moles = new double[feed.getNumberOfComponents()];
    double[] kValues = new double[moles.length];
    for (int i = 0; i < moles.length; i++) {
      boolean isGas = feed.getComponent(i).getTC() < GAS_CRITICAL_TEMPERATURE;
      moles[i] = isGas ? 0.0 : feed.getComponent(i).getNumberOfmoles();
      kValues[i] = Double.POSITIVE_INFINITY;
    }
    SystemInterface boiling = feed.clone();
    boiling.setMolarFlowRates(moles);
    boiling.setPressure(effectPressures.get(0));
    try {
      new ThermodynamicOperations(boiling).bubblePointTemperatureFlash();
    } catch (Exception ex) {
      logger.warn("Evaporator '{}': no bubble point for the feed, so the target is not checked: {}", getName(),
          ex.getMessage());
      Arrays.fill(kValues, Double.NaN);
      return kValues;
    }
    for (int i = 0; i < moles.length; i++) {
      if (moles[i] > 0.0) {
        kValues[i] = boiling.getPhase(0).getComponent(i).getx() / boiling.getPhase(1).getComponent(i).getx();
      }
    }
    return kValues;
  }

  /**
   * Finds the heat to the first effect that gives the wanted concentrate flow.
   *
   * <p>
   * More heat always gives less concentrate. The search starts without heat, goes up until the concentrate flow is too
   * low, and then closes the interval.
   * </p>
   *
   * @param feed feed fluid
   * @param feedMass feed mass flow in kg/s
   * @param targetMass wanted concentrate mass flow in kg/s
   * @return the effects with this heat
   */
  private EffectTrain solveEffects(SystemInterface feed, double feedMass, double targetMass) {
    // Without heat there is no search yet, so an error in the flash goes to the user.
    EffectTrain[] latest = {new EffectTrain(feed, 0.0)};
    double lower = 0.0;
    double lowerExcess = latest[0].getConcentrateMass() / targetMass - 1.0;
    if (lowerExcess <= CONCENTRATE_TOLERANCE) {
      if (lowerExcess < -CONCENTRATE_TOLERANCE) {
        logger.warn("Evaporator '{}': the feed is so hot that it evaporates more than the target without added heat",
            getName());
      }
      return latest[0];
    }
    // The search always ends with the point it accepts, so the last calculated train is the solution.
    DoubleUnaryOperator excess = duty -> {
      try {
        latest[0] = new EffectTrain(feed, duty);
      } catch (IllegalStateException ex) {
        // The flash fails in nearly dry effects, so the search continues with less heat. This guess cannot give a wrong
        // result, because a solution must be a calculated train with the wanted concentrate flow.
        logger.debug("No solution with {} W: {}", duty, ex.getMessage());
        return NEARLY_DRY;
      }
      return latest[0].getConcentrateMass() / targetMass - 1.0;
    };
    double upper = (feedMass - targetMass) * LATENT_HEAT_GUESS / numberOfEffects;
    double upperExcess = excess.applyAsDouble(upper);
    for (int step = 0; upperExcess > CONCENTRATE_TOLERANCE && step < MAX_HEATING_STEPS; step++) {
      lower = upper;
      lowerExcess = upperExcess;
      upper *= 1.5;
      upperExcess = excess.applyAsDouble(upper);
    }
    if (Math.abs(upperExcess) <= CONCENTRATE_TOLERANCE) {
      return latest[0];
    }
    double duty = upperExcess < 0.0
        ? BracketedRootFinder.solve(excess, lower, lowerExcess, upper, upperExcess, CONCENTRATE_TOLERANCE)
        : Double.NaN;
    if (Double.isNaN(duty)) {
      throw new IllegalStateException("Evaporator '" + getName() + "' found no heat input that gives the concentration "
          + "factor " + targetConcentrationFactor + ". Check the feed, the pressures and the target.");
    }
    return latest[0];
  }

  /**
   * Stores the results and sets the outlet streams.
   *
   * @param train solved effects
   * @param feedMass feed mass flow in kg/s
   */
  private void setResult(EffectTrain train, double feedMass) {
    if (train.hasIncompleteCondensation) {
      logger.warn("Evaporator '{}': the vapor from an effect condenses only in part, because the next effect is warmer "
          + "than its bubble point. Look for gas in the feed or a high boiling point elevation.", getName());
    }
    heatDuty = train.duties[0];
    effectDutiesKw = new double[numberOfEffects];
    for (int effect = 0; effect < numberOfEffects; effect++) {
      effectDutiesKw[effect] = train.duties[effect] / 1000.0;
    }
    effectTemperaturesK = train.temperatures.clone();
    double concentrateMass = train.getConcentrateMass();
    concentrationFactor = feedMass / concentrateMass;
    double steamMass = heatDuty / (steamHeatOfCondensation * 1000.0);
    steamConsumption = steamMass * 3600.0;
    steamEconomy = steamMass > 0.0 ? (feedMass - concentrateMass) / steamMass : Double.NaN;

    train.liquid.initProperties();
    concentrateStream.setThermoSystem(train.liquid);
    vaporCondensateStream.setThermoSystem(train.createVaporCondensate());
  }

  /**
   * Mass flow of a fluid.
   *
   * @param fluid fluid
   * @return mass flow in kg/s
   */
  private static double massFlow(SystemInterface fluid) {
    double mass = 0.0;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      mass += fluid.getComponent(i).getNumberOfmoles() * fluid.getComponent(i).getMolarMass();
    }
    return mass;
  }

  /** All effects, calculated one after the other for a given heat to the first effect. */
  private final class EffectTrain {
    /** Heat to each effect in W. */
    private final double[] duties = new double[numberOfEffects];
    /** Temperature in each effect in K, NaN after an effect that is dry. */
    private final double[] temperatures = new double[numberOfEffects];
    /** Moles of each component in the vapor from all effects. */
    private final double[] evaporatedMoles;
    /** Enthalpy of the condensate from all effects and the vapor from the last, in W. */
    private double evaporatedEnthalpy;
    /** Liquid from the last effect. */
    private SystemInterface liquid;
    /** False if an effect evaporated everything. */
    private boolean hasLiquid = true;
    /** True if the vapor from an effect can only condense in part. */
    private boolean hasIncompleteCondensation;

    /**
     * Calculates all effects.
     *
     * @param feed feed fluid, initialized; not changed
     * @param heatToFirstEffect heat in W
     */
    private EffectTrain(SystemInterface feed, double heatToFirstEffect) {
      evaporatedMoles = new double[feed.getNumberOfComponents()];
      Arrays.fill(temperatures, Double.NaN);
      liquid = feed;
      SystemInterface vapor = null;
      for (int effect = 0; effect < numberOfEffects && hasLiquid; effect++) {
        double pressure = effectPressures.get(effect);
        SystemInterface boiling;
        if (effect == 0) {
          duties[0] = heatToFirstEffect;
          boiling = BoilingFlash.run(liquid, pressure, liquid.getEnthalpy() + heatToFirstEffect);
        } else {
          boiling = heatWithVapor(effect, vapor, pressure);
          evaporatedEnthalpy -= duties[effect];
        }
        temperatures[effect] = boiling.getTemperature();
        VaporLiquidSplit split = new VaporLiquidSplit(boiling);
        liquid = split.getLiquid();
        hasLiquid = split.hasLiquid();
        vapor = split.hasVapor() ? split.getVapor() : null;
        if (vapor != null) {
          collect(vapor);
        }
      }
    }

    /**
     * Heats the liquid in an effect with the vapor from the effect before, and stores the heat.
     *
     * <p>
     * Normally all vapor condenses and leaves at its bubble point. Heat cannot flow to a warmer place, so this is only
     * possible if the liquid boils at a lower temperature. If not, the vapor has gas that does not condense or the
     * liquid has a high boiling point elevation. Then the vapor gives only the heat that is available down to the
     * temperature of the liquid.
     * </p>
     *
     * @param effect number of the effect, where 0 is the first
     * @param vapor vapor from the effect before, or null if there is none
     * @param pressure pressure of the effect in bara
     * @return flashed content of the effect
     */
    private SystemInterface heatWithVapor(int effect, SystemInterface vapor, double pressure) {
      double inletEnthalpy = liquid.getEnthalpy();
      if (vapor == null) {
        return BoilingFlash.run(liquid, pressure, inletEnthalpy);
      }
      double condensationTemperature = bubblePointTemperature(vapor);
      // Just below the bubble point the flash gives only liquid.
      double fullHeat = heatFromCooling(vapor, condensationTemperature - 0.001);
      SystemInterface boiling = BoilingFlash.run(liquid, pressure, inletEnthalpy + fullHeat);
      duties[effect] = fullHeat;
      if (boiling.getTemperature() <= condensationTemperature) {
        return boiling;
      }

      hasIncompleteCondensation = true;
      SystemInterface unheated = BoilingFlash.run(liquid, pressure, inletEnthalpy);
      double heatToUnheated = heatFromCooling(vapor, unheated.getTemperature());
      if (!(heatToUnheated > 0.0)) {
        duties[effect] = 0.0;
        return unheated;
      }
      // Find the heat where the condensate leaves at the temperature of the liquid that it heats.
      DoubleUnaryOperator surplus = heat -> {
        SystemInterface heated = BoilingFlash.run(liquid, pressure, inletEnthalpy + heat);
        return (heatFromCooling(vapor, heated.getTemperature()) - heat) / heatToUnheated;
      };
      double heat = BracketedRootFinder.solve(surplus, 0.0, 1.0, heatToUnheated, surplus.applyAsDouble(heatToUnheated),
          CONDENSATION_TOLERANCE);
      if (Double.isNaN(heat)) {
        throw new IllegalStateException(
            "Evaporator '" + getName() + "' found no heat from the vapor to effect " + (effect + 1));
      }
      duties[effect] = heat;
      return BoilingFlash.run(liquid, pressure, inletEnthalpy + heat);
    }

    /**
     * Heat that a vapor gives off when it is cooled at constant pressure.
     *
     * @param vapor vapor; not changed
     * @param temperature final temperature in K
     * @return heat in W, zero if the vapor is colder than this temperature
     */
    private double heatFromCooling(SystemInterface vapor, double temperature) {
      if (temperature >= vapor.getTemperature()) {
        return 0.0;
      }
      SystemInterface condensate = vapor.clone();
      condensate.setTemperature(temperature);
      new ThermodynamicOperations(condensate).TPflash();
      condensate.init(3);
      return vapor.getEnthalpy() - condensate.getEnthalpy();
    }

    /**
     * Bubble point of a vapor at its own pressure.
     *
     * @param vapor vapor; not changed
     * @return temperature in K
     */
    private double bubblePointTemperature(SystemInterface vapor) {
      SystemInterface boiling = vapor.clone();
      try {
        new ThermodynamicOperations(boiling).bubblePointTemperatureFlash();
      } catch (Exception ex) {
        throw new IllegalStateException("Evaporator '" + getName() + "' found no bubble point for the vapor at "
            + vapor.getPressure() + " bara: " + ex.getMessage(), ex);
      }
      return boiling.getTemperature();
    }

    /**
     * Adds the vapor of one effect to the sum.
     *
     * @param vapor vapor from the effect
     */
    private void collect(SystemInterface vapor) {
      for (int i = 0; i < evaporatedMoles.length; i++) {
        evaporatedMoles[i] += vapor.getComponent(i).getNumberOfmoles();
      }
      evaporatedEnthalpy += vapor.getEnthalpy();
    }

    /**
     * Mass flow of the concentrate.
     *
     * @return mass flow in kg/s, zero if an effect evaporated everything
     */
    private double getConcentrateMass() {
      return hasLiquid ? massFlow(liquid) : 0.0;
    }

    /**
     * Mixes the condensate from all effects and the vapor from the last effect at the last pressure.
     *
     * @return new fluid with physical properties
     */
    private SystemInterface createVaporCondensate() {
      double total = 0.0;
      for (double moles : evaporatedMoles) {
        total += moles;
      }
      if (!(total > 0.0)) {
        return liquid.getEmptySystemClone();
      }
      SystemInterface mixture = liquid.clone();
      mixture.setMolarFlowRates(evaporatedMoles);
      mixture = BoilingFlash.run(mixture, lastEffectPressure, evaporatedEnthalpy);
      mixture.initProperties();
      return mixture;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(toMap());
  }

  /**
   * Get a map representation of the evaporator.
   *
   * @return map of properties
   */
  private Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("name", getName());
    map.put("type", "MultiEffectEvaporator");
    map.put("numberOfEffects", numberOfEffects);
    map.put("firstEffectPressure_bara", firstEffectPressure);
    map.put("lastEffectPressure_bara", lastEffectPressure);
    map.put("targetConcentrationFactor", targetConcentrationFactor);
    map.put("concentrationFactor", concentrationFactor);
    map.put("heatDuty_W", heatDuty);
    map.put("steamConsumption_kg_hr", steamConsumption);
    map.put("steamEconomy", steamEconomy);
    map.put("overallHeatTransferCoefficient_W_m2K", overallHeatTransferCoefficient);
    map.put("effectPressures_bara", effectPressures);
    map.put("effectDuties_kW", effectDutiesKw.clone());
    map.put("effectTemperatures_K", effectTemperaturesK.clone());
    if (designDutiesKw != null) {
      map.put("designDuties_kW", designDutiesKw.clone());
      map.put("designApproaches_K", designApproachesK.clone());
      map.put("requiredEffectAreas_m2", getEffectHeatTransferAreas());
      map.put("totalHeatTransferArea_m2", getTotalHeatTransferArea());
    }
    return map;
  }
}
