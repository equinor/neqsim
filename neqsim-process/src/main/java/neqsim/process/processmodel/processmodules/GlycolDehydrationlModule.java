package neqsim.process.processmodel.processmodules;

import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.StreamSaturatorUtil;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessModuleBaseClass;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * TEG dehydration plant with a closed glycol loop. The absorber is fed with glycol of the purity that the regenerator
 * makes, and the glycol circulation is adjusted until the dry gas has the specified water dew point.
 *
 * <p>
 * The dew point is the temperature where the gas is saturated with liquid water at the absorber pressure. When the
 * regenerator cannot make glycol that is dry enough, the module runs at the highest circulation it allows,
 * {@link #isDewPointSpecificationMet()} is false and {@link #getDewPointWarning()} says how dry the gas became. The
 * regenerator is one equilibrium stage at the reboiler temperature, with stripping gas if that stream is given. Its
 * glycol loss with the vapour is therefore higher than in a still with reflux, see
 * {@link #getGlycolMakeUpRate(String)}.
 * </p>
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class GlycolDehydrationlModule extends ProcessModuleBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Largest glycol circulation that is tried, in kg glycol per kg water in the feed gas. Plants use 15 to 60. */
  private static final double MAX_CIRCULATION_RATIO = 500.0;
  /** Smallest glycol circulation that is tried, in kg glycol per kg water in the feed gas. */
  private static final double MIN_CIRCULATION_RATIO = 5.0;
  /** Circulation ratio at the start of the glycol loop. */
  private static final double DEFAULT_CIRCULATION_RATIO = 40.0;
  /** TEG mass fraction at the start of the glycol loop. */
  private static final double DEFAULT_PURITY = 0.99;
  /** Relative tolerance on the water content of the dry gas. 1e-5 is about 1e-4 K in dew point. */
  private static final double WATER_TOLERANCE = 1.0e-5;
  /** Absolute tolerance on the TEG mass fraction between regenerator and absorber feed. */
  private static final double PURITY_TOLERANCE = 1.0e-7;
  /** Largest number of passes through absorber and regenerator. */
  private static final int MAX_LOOP_PASSES = 60;
  /** Largest number of absorber calculations in one circulation search. */
  private static final int MAX_CIRCULATION_STEPS = 60;
  /** Tray efficiency assumed when theoretical stages are converted to a whole number of trays. */
  private static final double TRAY_EFFICIENCY = 0.25;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(GlycolDehydrationlModule.class);

  protected StreamInterface gasStreamToAbsorber = null;
  protected StreamInterface strippingGas = null;
  protected StreamInterface gasStreamFromAbsorber = null;
  protected StreamInterface gasFromStripper = null;
  protected StreamInterface leanTEGStreamToAbsorber = null;
  protected SimpleTEGAbsorber absorbtionColumn = null;
  // protected DistillationColumn stripperColumn = null;
  protected Separator stripperColumn = null;
  Heater reboiler = null;
  protected Pump HPpump = null;
  protected Separator glycolFlashDrum = null;
  protected Separator waterSeparator = null;
  protected ThrottlingValve valveHP = null;
  protected ThrottlingValve valveMP = null;

  Cooler heatExchanger1 = null;
  Cooler heatExchanger2 = null;
  Cooler heatExchanger3 = null;

  double waterDewPontSpecification = 273.15 - 10.0;
  double numberOfTheoreticalEquilibriumStages = 2;
  private double flashPressure = 5.0;
  double designStandardGasFlowRate = 20.0;
  double maxAbsorberDesignPressure = 70.0;
  double designGasFeedTemperature = 273.15 + 30.0;
  double leanGlycolMolarFraction = 0.95;
  double leanGlycolwtFraction = 0.99;
  double leanGlycolMolarFlowRate = 1.0;
  double maxglycolFlowRate = 1;
  String glycolTypeName = "TEG";
  double reboilerTemperature = 273.15 + 204.0;
  double regenerationPressure = 1.4;
  private String regenerationWarning;
  private String dewPointWarning;
  private boolean dewPointSpecificationMet = false;

  /**
   * Constructor for GlycolDehydrationlModule.
   *
   * @param name a {@link java.lang.String} object
   */
  public GlycolDehydrationlModule(String name) {
    super(name);
  }

  /** {@inheritDoc} */
  @Override
  public void addInputStream(String streamName, StreamInterface stream) {
    if (streamName.equals("gasStreamToAbsorber")) {
      this.gasStreamToAbsorber = stream;
    }
    if (streamName.equals("strippingGas")) {
      this.strippingGas = stream;
    }
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getOutputStream(String streamName) {
    if (!isInitializedStreams) {
      initializeStreams();
    }
    if (streamName.equals("gasStreamFromAbsorber")) {
      return this.gasStreamFromAbsorber;
    }
    if (streamName.equals("liquidFromStripper")) {
      return this.stripperColumn.getLiquidOutStream();
    }
    if (streamName.equals("condenserStripper")) {
      return this.stripperColumn.getGasOutStream();
    } else {
      return null;
    }
  }

  /**
   * Solves the Kremser equation for the absorption factor.
   *
   * @param Ea a double
   * @return a double
   * @deprecated The search can end in NaN. {@link #run(UUID)} finds the circulation with the absorber itself.
   */
  @Deprecated
  public double solveAbsorptionFactor(double Ea) {
    double A = 7.0;
    double Aold = 7.0;
    double error = 1.0;
    double errorOld = 1.0;
    int iter = 0;
    do {
      iter++;
      errorOld = error;
      error = (Math.pow(A, numberOfTheoreticalEquilibriumStages + 1.0) - A)
          / (Math.pow(A, numberOfTheoreticalEquilibriumStages + 1.0) - 1) - Ea;

      double dErrordA = (error - errorOld) / (A - Aold);
      Aold = A;
      if (iter > 2) {
        A -= error / dErrordA;
      } else {
        A += error;
      }
    } while (Math.abs(error) > 1e-6 && iter < 100);
    return A;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (!isInitializedStreams) {
      initializeStreams();
    }
    if (!isInitializedModule) {
      initializeModule();
    }
    if (!(massFlow(gasStreamToAbsorber, "water") > 0.0)) {
      throw new IllegalStateException(getName() + ": the gas to the absorber has no water, so there is nothing to dry");
    }
    double circulation = massFlow(leanTEGStreamToAbsorber, "TEG") + massFlow(leanTEGStreamToAbsorber, "water");
    if (!isCalcDesign() || !(circulation > 0.0) || !Double.isFinite(circulation)) {
      calcDesign();
    }
    updateLoopConditions();
    solveGlycolLoop(id);
    // One complete pass gives every unit, also the coolers and the pump, the state of the solved loop.
    getOperations().run(id);
    checkSolution();
    setCalculationIdentifier(id);
  }

  /** Gives the glycol loop the present feed temperature and pressure and the specified number of stages. */
  private void updateLoopConditions() {
    double feedTemperature = gasStreamToAbsorber.getTemperature();
    double feedPressure = gasStreamToAbsorber.getPressure();
    leanTEGStreamToAbsorber.setTemperature(feedTemperature, "K");
    leanTEGStreamToAbsorber.setPressure(feedPressure, "bara");
    heatExchanger2.setOutletTemperature(feedTemperature);
    HPpump.setOutletPressure(feedPressure);
    // The absorber calculates its theoretical stages as trays times tray efficiency on every run.
    int trays = Math.max(1, (int) Math.ceil(numberOfTheoreticalEquilibriumStages / TRAY_EFFICIENCY));
    absorbtionColumn.setNumberOfStages(trays);
    absorbtionColumn.setStageEfficiency(numberOfTheoreticalEquilibriumStages / trays);
  }

  /**
   * Finds the glycol purity and circulation where the regenerator returns the glycol that the absorber uses and the dry
   * gas meets the dew point.
   *
   * <p>
   * There are two unknowns. The circulation has a strong effect on the dry gas and a weak effect on the purity. The
   * inner search therefore finds the circulation for a fixed purity, with the absorber alone. The outer loop then runs
   * the regenerator and passes its purity back. The purity changes little between passes, so direct substitution
   * converges in a few passes.
   * </p>
   *
   * @param id calculation identifier
   */
  private void solveGlycolLoop(UUID id) {
    double waterFeed = massFlow(gasStreamToAbsorber, "water");
    double targetWater = saturatedWaterFraction(waterDewPontSpecification);
    double purity = tegMassFraction(leanTEGStreamToAbsorber);
    double circulation = massFlow(leanTEGStreamToAbsorber, "TEG") + massFlow(leanTEGStreamToAbsorber, "water");
    for (int pass = 0; pass < MAX_LOOP_PASSES; pass++) {
      circulation = findCirculation(circulation, purity, targetWater, waterFeed, id);
      double regenerated = runRegenerator(id);
      if (!(regenerated > 0.0 && regenerated <= 1.0)) {
        throw new IllegalStateException(getName() + ": the regenerator has no liquid glycol at " + reboilerTemperature
            + " K and " + regenerationPressure + " bara. Lower the reboiler temperature or the stripping gas rate.");
      }
      double change = Math.abs(regenerated - purity);
      purity = regenerated;
      if (change < PURITY_TOLERANCE) {
        return;
      }
    }
  }

  /**
   * Finds the circulation that gives the wanted water content, for a fixed glycol purity.
   *
   * <p>
   * More glycol always gives drier gas, down to the gas in equilibrium with the lean glycol. The search steps by a
   * factor of two from the start value until the target is enclosed. It then uses regula falsi on the logarithms of
   * circulation and water content, which is close to a straight line. The Illinois rule halves the residual of an end
   * point that stays in place, so the interval cannot stall.
   * </p>
   *
   * @param start first circulation to try in kg/sec
   * @param purity TEG mass fraction of the lean glycol
   * @param targetWater wanted mole fraction of water in the dry gas
   * @param waterFeed water in the feed gas in kg/sec
   * @param id calculation identifier
   * @return circulation in kg/sec, or the nearest limit when the target is outside the limits
   */
  private double findCirculation(double start, double purity, double targetWater, double waterFeed, UUID id) {
    double lowest = MIN_CIRCULATION_RATIO * waterFeed;
    double highest = MAX_CIRCULATION_RATIO * waterFeed;
    double current = Math.min(highest, Math.max(lowest, start));
    double currentResidual = waterResidual(current, purity, targetWater, id);
    if (Math.abs(currentResidual) < WATER_TOLERANCE) {
      return current;
    }
    double previous = current;
    double previousResidual = currentResidual;
    boolean tooWet = currentResidual > 0.0;
    while (currentResidual > 0.0 == tooWet) {
      if (current == (tooWet ? highest : lowest)) {
        return current;
      }
      previous = current;
      previousResidual = currentResidual;
      current = tooWet ? Math.min(highest, current * 2.0) : Math.max(lowest, current / 2.0);
      currentResidual = waterResidual(current, purity, targetWater, id);
    }
    double a = Math.log(previous);
    double b = Math.log(current);
    double residualA = previousResidual;
    double residualB = currentResidual;
    for (int step = 0; step < MAX_CIRCULATION_STEPS && Math.abs(currentResidual) >= WATER_TOLERANCE; step++) {
      double next = (a * residualB - b * residualA) / (residualB - residualA);
      current = Math.exp(next);
      currentResidual = waterResidual(current, purity, targetWater, id);
      if (currentResidual * residualB < 0.0) {
        a = b;
        residualA = residualB;
      } else {
        residualA /= 2.0;
      }
      b = next;
      residualB = currentResidual;
    }
    return current;
  }

  /**
   * Runs the absorber and compares its dry gas with the target.
   *
   * @param circulation lean glycol in kg/sec
   * @param purity TEG mass fraction of the lean glycol
   * @param targetWater wanted mole fraction of water in the dry gas
   * @param id calculation identifier
   * @return natural logarithm of actual over wanted water content, positive when the gas is too wet
   */
  private double waterResidual(double circulation, double purity, double targetWater, UUID id) {
    setLeanGlycol(circulation, purity);
    leanTEGStreamToAbsorber.run(id);
    absorbtionColumn.run(id);
    double residual = Math.log(dryGasWaterFraction() / targetWater);
    if (!Double.isFinite(residual)) {
      throw new IllegalStateException(getName()
          + ": the absorber gave no valid water content at a glycol circulation of " + circulation * 3600.0 + " kg/hr");
    }
    return residual;
  }

  /**
   * Sets flow and composition of the glycol to the absorber.
   *
   * @param circulation glycol with its water in kg/sec
   * @param purity TEG mass fraction
   */
  private void setLeanGlycol(double circulation, double purity) {
    neqsim.thermo.system.SystemInterface fluid = leanTEGStreamToAbsorber.getThermoSystem();
    double tegMoles = circulation * purity / fluid.getComponent("TEG").getMolarMass();
    double waterMoles = circulation * (1.0 - purity) / fluid.getComponent("water").getMolarMass();
    leanGlycolMolarFlowRate = tegMoles + waterMoles;
    leanGlycolMolarFraction = tegMoles / leanGlycolMolarFlowRate;
    leanGlycolwtFraction = purity;
    fluid.setEmptyFluid();
    fluid.addComponent("methane", 1e-15);
    fluid.addComponent("water", waterMoles);
    fluid.addComponent("TEG", tegMoles);
  }

  /**
   * Runs the units from the rich glycol to the regenerated glycol.
   *
   * @param id calculation identifier
   * @return TEG mass fraction of the regenerated glycol, NaN when there is no liquid
   */
  private double runRegenerator(UUID id) {
    valveHP.run(id);
    glycolFlashDrum.run(id);
    valveMP.run(id);
    reboiler.run(id);
    stripperColumn.run(id);
    return tegMassFraction(stripperColumn.getLiquidOutStream());
  }

  /** Compares the finished run with the dew point and with the closed loop, and records what is not met. */
  private void checkSolution() {
    double targetWater = saturatedWaterFraction(waterDewPontSpecification);
    double dryGasWater = dryGasWaterFraction();
    dewPointSpecificationMet = dryGasWater <= targetWater * (1.0 + 10.0 * WATER_TOLERANCE);
    dewPointWarning = null;
    if (!dewPointSpecificationMet) {
      dewPointWarning = String.format(java.util.Locale.ROOT,
          "The dry gas has %.1f ppm (mol) water. The dew point of %.2f C needs %.1f ppm. The glycol circulation is "
              + "%.0f kg/hr with %.2f wt%% TEG. Use a hotter reboiler, a lower regeneration pressure, more stripping gas, "
              + "more stages or a colder feed gas.",
          dryGasWater * 1.0e6, waterDewPontSpecification - 273.15, targetWater * 1.0e6,
          leanTEGStreamToAbsorber.getFlowRate("kg/hr"), 100.0 * tegMassFraction(leanTEGStreamToAbsorber));
      logger.warn("{}: {}", getName(), dewPointWarning);
    }
    double supplied = tegMassFraction(leanTEGStreamToAbsorber);
    double regenerated = tegMassFraction(stripperColumn.getLiquidOutStream());
    regenerationWarning = null;
    if (!(Math.abs(regenerated - supplied) <= 10.0 * PURITY_TOLERANCE)) {
      regenerationWarning = "Regenerated TEG mass fraction " + regenerated + " differs from absorber feed " + supplied
          + ". The glycol loop did not converge.";
      logger.warn("{}: {}", getName(), regenerationWarning);
    }
  }

  /**
   * Water content of the feed gas when it is saturated with liquid water at a temperature and the absorber pressure.
   *
   * @param temperature temperature in K
   * @return mole fraction of water in the gas phase
   */
  private double saturatedWaterFraction(double temperature) {
    StreamInterface saturatedGas = gasStreamToAbsorber.clone();
    // One mole percent extra water makes sure that liquid water is present, also when the feed gas is already dry.
    saturatedGas.getThermoSystem().addComponent("water", 0.01 * saturatedGas.getThermoSystem().getTotalNumberOfMoles());
    saturatedGas.setTemperature(temperature, "K");
    saturatedGas.run(UUID.randomUUID());
    return saturatedGas.getThermoSystem().getPhase(0).getComponent("water").getx();
  }

  /**
   * Water content of the gas from the absorber.
   *
   * @return mole fraction of water in the gas phase
   */
  private double dryGasWaterFraction() {
    return absorbtionColumn.getGasOutStream().getThermoSystem().getPhase(0).getComponent("water").getx();
  }

  /**
   * Returns whether the glycol loop converged and the dry gas meets the water dew point specification.
   *
   * @return true when the last run met the specification
   */
  @Override
  public boolean solved() {
    return dewPointSpecificationMet && regenerationWarning == null;
  }

  /**
   * Returns whether the dry gas of the last run is at or below the specified water dew point.
   *
   * @return true when the specification is met
   */
  public boolean isDewPointSpecificationMet() {
    return dewPointSpecificationMet;
  }

  /**
   * Returns why the dew point was not met in the last run.
   *
   * @return diagnostic text, or null when the dew point is met
   */
  public String getDewPointWarning() {
    return dewPointWarning;
  }

  /**
   * Returns the TEG that must be added to keep the circulation, because it leaves with the dry gas, the flash gas and
   * the vapour from the regenerator.
   *
   * @param unit flow unit, kg/sec, kg/hr or kg/day
   * @return make-up of pure TEG
   */
  public double getGlycolMakeUpRate(String unit) {
    double lost = massFlow(leanTEGStreamToAbsorber, "TEG") - massFlow(stripperColumn.getLiquidOutStream(), "TEG");
    return switch (unit) {
    case "kg/sec" -> lost;
    case "kg/hr" -> lost * 3600.0;
    case "kg/day" -> lost * 86400.0;
    default -> throw new IllegalArgumentException("Unsupported unit '" + unit + "' for the glycol make-up");
    };
  }

  /**
   * Returns the difference between regenerated and used glycol when the loop did not converge in the last run.
   *
   * @return diagnostic text, or null when the loop is closed
   */
  public String getRegenerationWarning() {
    return regenerationWarning;
  }

  /**
   * TEG mass fraction of the glycol and its water, across all phases. Dissolved gas is not counted, because the
   * absorber feed has none.
   *
   * @param stream glycol stream
   * @return TEG mass fraction or NaN for an empty stream
   */
  private static double tegMassFraction(StreamInterface stream) {
    double teg = massFlow(stream, "TEG");
    double total = teg + massFlow(stream, "water");
    return total > 0.0 ? teg / total : Double.NaN;
  }

  /**
   * Mass flow of one component across all phases.
   *
   * @param stream stream to read
   * @param componentName component name
   * @return mass flow in kg/sec
   */
  private static double massFlow(StreamInterface stream, String componentName) {
    neqsim.thermo.component.ComponentInterface component = stream.getFluid().getComponent(componentName);
    return component.getNumberOfmoles() * component.getMolarMass();
  }

  /** {@inheritDoc} */
  @Override
  public void initializeStreams() {
    isInitializedStreams = true;
    try {
      this.gasStreamFromAbsorber = this.gasStreamToAbsorber.clone("Stream from TEG Absorber");
      this.gasFromStripper = this.gasStreamToAbsorber.clone("Gas stream from Stripper");
      this.leanTEGStreamToAbsorber = this.gasStreamToAbsorber.clone("lean TEG to absorber");

      this.leanTEGStreamToAbsorber.getThermoSystem().setEmptyFluid();
      this.leanTEGStreamToAbsorber.getThermoSystem().addComponent("water",
          leanGlycolMolarFlowRate * (1.0 - leanGlycolMolarFraction));
      this.leanTEGStreamToAbsorber.getThermoSystem().addComponent("TEG",
          leanGlycolMolarFlowRate * leanGlycolMolarFraction);
      this.leanTEGStreamToAbsorber.getThermoSystem().setTotalFlowRate(maxglycolFlowRate, "kg/hr");
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void initializeModule() {
    if (!isInitializedStreams) {
      initializeStreams();
    }
    isInitializedModule = true;

    absorbtionColumn = new SimpleTEGAbsorber("absorbtionColumn");
    absorbtionColumn.addGasInStream(gasStreamToAbsorber);
    // Retain the outlet object that downstream equipment may already hold before the first run.
    absorbtionColumn.setGasOutStream(gasStreamFromAbsorber);
    absorbtionColumn.addSolventInStream(leanTEGStreamToAbsorber);

    valveHP = new ThrottlingValve("valveHP", absorbtionColumn.getLiquidOutStream());
    valveHP.setOutletPressure(flashPressure);

    glycolFlashDrum = new Separator("flash drum", valveHP.getOutletStream());

    valveMP = new ThrottlingValve("valveMP", glycolFlashDrum.getLiquidOutStream());
    valveMP.setOutletPressure(regenerationPressure);

    /*
     * stripperColumn = new DistillationColumn(5, true, false); stripperColumn.addFeedStream(valveMP.getOutStream(), 3);
     * stripperColumn.setCondenserTemperature(273.15 + 80.0); ((Reboiler)
     * stripperColumn.getReboiler()).setRefluxRatio(11.7);
     */

    reboiler = new Heater("reboiler", valveMP.getOutletStream());
    reboiler.setOutletTemperature(reboilerTemperature);

    stripperColumn = new Separator("stripperColumn", reboiler.getOutletStream());
    if (strippingGas != null) {
      strippingGas.setTemperature(reboilerTemperature, "K");
      strippingGas.setPressure(regenerationPressure, "bara");
      stripperColumn.addStream(strippingGas);
    }

    heatExchanger1 = new Cooler("heatExchanger1", stripperColumn.getLiquidOutStream());
    heatExchanger1.setOutletTemperature(273.15 + 100.0);

    HPpump = new Pump("HP lean TEG pump", heatExchanger1.getOutletStream());
    HPpump.setOutletPressure(gasStreamToAbsorber.getPressure());

    heatExchanger2 = new Cooler("heatExchanger2", HPpump.getOutletStream());
    heatExchanger2.setOutletTemperature(gasStreamToAbsorber.getTemperature());

    heatExchanger3 = new Cooler("heatExchanger3", stripperColumn.getGasOutStream());
    heatExchanger3.setOutletTemperature(273.15 + 30.0);

    waterSeparator = new Separator("watersep", heatExchanger3.getOutletStream());

    // leanTEGStreamToAbsorber = heatExchanger2.getOutStream();
    // getOperations().add(gasStreamToAbsorber);
    getOperations().add(leanTEGStreamToAbsorber);
    getOperations().add(absorbtionColumn);
    // getOperations().add(gasStreamFromAbsorber);
    getOperations().add(valveHP);
    getOperations().add(glycolFlashDrum);
    getOperations().add(valveMP);
    getOperations().add(reboiler);
    getOperations().add(stripperColumn);

    getOperations().add(heatExchanger1);
    getOperations().add(HPpump);
    getOperations().add(heatExchanger2);
    getOperations().add(heatExchanger3);
    getOperations().add(waterSeparator);

    // operations.add(leanTEGStreamToAbsorber);
  }

  /**
   * Sets a design input with an explicit unit. Temperatures accept K and C. Pressures are absolute.
   *
   * @param specificationName module setting
   * @param value setting value
   * @param unit K, C, bara, Sm3/day, kg/hr, or an empty string for the default unit
   */
  @Override
  public void setProperty(String specificationName, double value, String unit) {
    if (unit == null || unit.isEmpty()) {
      setSpecification(specificationName, value);
      return;
    }
    String expected = switch (specificationName) {
    case "water dew point specification", "designGasFeedTemperature", "reboilerTemperature" -> "K";
    case "flashPressure", "maxAbsorberDesignPressure", "regenerationPressure" -> "bara";
    case "designStandardGasFlowRate" -> "Sm3/day";
    case "maxglycolFlowRate" -> "kg/hr";
    case "number of theoretical stages" -> "-";
    default -> throw new IllegalArgumentException("Unknown TEG specification: " + specificationName);
    };
    if ("K".equals(expected) && "C".equals(unit)) {
      value += 273.15;
    } else if (!expected.equals(unit)) {
      throw new IllegalArgumentException("Unsupported unit '" + unit + "' for " + specificationName);
    }
    setSpecification(specificationName, value);
  }

  /**
   * Sets a design input in K, bara, Sm3/day, kg/hr or dimensionless stages, as appropriate.
   *
   * <p>
   * The settings {@code designStandardGasFlowRate}, {@code designGasFeedTemperature}, {@code maxAbsorberDesignPressure}
   * and {@code maxglycolFlowRate} are only stored. They do not change the result, because the glycol loop follows from
   * the actual feed gas.
   * </p>
   *
   * @param specificationName module setting
   * @param value positive finite input in the default unit
   */
  @Override
  public void setSpecification(String specificationName, double value) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException("Expected a positive finite value for " + specificationName);
    }
    switch (specificationName) {
    case "water dew point specification" -> waterDewPontSpecification = value;
    case "number of theoretical stages" -> numberOfTheoreticalEquilibriumStages = value;
    case "designStandardGasFlowRate" -> designStandardGasFlowRate = value;
    case "designGasFeedTemperature" -> designGasFeedTemperature = value;
    case "maxAbsorberDesignPressure" -> maxAbsorberDesignPressure = value;
    case "maxglycolFlowRate" -> maxglycolFlowRate = value;
    case "flashPressure" -> setFlashPressure(value);
    case "reboilerTemperature" -> {
      reboilerTemperature = value;
      if (reboiler != null) {
        reboiler.setOutletTemperature(value);
      }
      if (reboiler != null && strippingGas != null) {
        strippingGas.setTemperature(value, "K");
      }
    }
    case "regenerationPressure" -> {
      regenerationPressure = value;
      if (valveMP != null) {
        valveMP.setOutletPressure(value);
      }
      if (valveMP != null && strippingGas != null) {
        strippingGas.setPressure(value, "bara");
      }
    }
    default -> throw new IllegalArgumentException("Unknown TEG specification: " + specificationName);
    }
    setIsCalcDesign(false);
  }

  /**
   * Finds the glycol concentration in equilibrium with a gas. It also overwrites the lean glycol design fields.
   *
   * @param y0 a double
   * @return a double
   * @deprecated The search can end in NaN. {@link #run(UUID)} uses the purity from the regenerator.
   */
  @Deprecated
  public double calcGlycolConcentration(double y0) {
    Stream tempStream = (Stream) this.gasStreamToAbsorber.clone();
    tempStream.run();

    double dn = 1.0 * tempStream.getThermoSystem().getPhase(0).getComponent("water").getNumberOfMolesInPhase();
    double error = 1.0;
    double oldError = 0.0;
    double oldNumberOfMoles = 0.0;
    double numberOfMoles = 0.0;
    int iter = 0;
    do {
      iter++;
      oldNumberOfMoles = numberOfMoles;
      tempStream.getThermoSystem().addComponent("TEG", dn);
      tempStream.run();
      numberOfMoles = tempStream.getThermoSystem().getPhase(0).getComponent("TEG").getNumberOfmoles();
      oldError = error;
      error = (tempStream.getThermoSystem().getPhase(0).getComponent("water").getx() - y0); // /
      // y0;

      double derrordn = (error - oldError) / (numberOfMoles - oldNumberOfMoles);
      if (iter < 2) {
        dn = error;
      } else {
        dn = -error / derrordn;
      }
      logger.debug("Glycol concentration residual {}", error);
    } while (Math.abs(error) > 1e-8 && iter < 100);
    leanGlycolMolarFraction = tempStream.getThermoSystem().getPhase(1).getComponent("TEG").getx();
    leanGlycolwtFraction = tempStream.getThermoSystem().getPhase(1).getComponent("TEG").getx()
        * tempStream.getThermoSystem().getPhase(1).getComponent("TEG").getMolarMass()
        / tempStream.getThermoSystem().getPhase(1).getMolarMass();

    return leanGlycolwtFraction;
  }

  /**
   * Calculates the equilibrium ratio of water between gas and glycol.
   *
   * @return a double
   * @deprecated No longer used by {@link #run(UUID)}. The absorber calculates its own equilibrium ratio.
   */
  @Deprecated
  public double calcKglycol() {
    Stream tempStream = (Stream) this.gasStreamToAbsorber.clone();
    tempStream.getThermoSystem().addComponent("TEG",
        5.0 * tempStream.getThermoSystem().getPhase(0).getComponent("water").getNumberOfMolesInPhase());
    tempStream.run();
    double activityCoefficientTEG = tempStream.getThermoSystem().getPhase(1)
        .getActivityCoefficient(tempStream.getThermoSystem().getPhase(1).getComponent("water").getComponentNumber());
    double K = tempStream.getThermoSystem().getPhase(0).getComponent("water").getx()
        / (tempStream.getThermoSystem().getPhase(1).getComponent("water").getx() * activityCoefficientTEG);

    return K;
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    gasStreamFromAbsorber.getThermoSystem().display();
    leanTEGStreamToAbsorber.displayResult();
    glycolFlashDrum.displayResult();
    heatExchanger2.displayResult();
    waterSeparator.displayResult();
  }

  /**
   * Sets a start value for the glycol loop: {@value #DEFAULT_CIRCULATION_RATIO} kg glycol per kg water in the feed gas
   * with {@value #DEFAULT_PURITY} mass fraction TEG. The loop in {@link #run(UUID)} replaces both values, so the start
   * value has no effect on the result.
   */
  @Override
  public void calcDesign() {
    setLeanGlycol(DEFAULT_CIRCULATION_RATIO * massFlow(gasStreamToAbsorber, "water"), DEFAULT_PURITY);
    setIsCalcDesign(true);
  }

  /** {@inheritDoc} */
  @Override
  public void setDesign() {
    neqsim.thermo.system.SystemInterface testSystem = new neqsim.thermo.system.SystemSrkCPAstatoil((273.15 + 40.0),
        1.0);
    testSystem.addComponent("water", leanGlycolMolarFlowRate * (1.0 - leanGlycolMolarFraction));
    testSystem.addComponent("TEG", leanGlycolMolarFlowRate * leanGlycolMolarFraction);
    testSystem.setMixingRule(9);
    this.leanTEGStreamToAbsorber.setThermoSystem(testSystem);
    this.leanTEGStreamToAbsorber.run();
    // this.leanTEGStreamToAbsorber.displayResult();

    absorbtionColumn.getMechanicalDesign().setDesign();
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    neqsim.thermo.system.SystemInterface testSystem = new neqsim.thermo.system.SystemSrkCPAstatoil((273.15 + 40.0),
        70.0);

    testSystem.addComponent("methane", 100.0);
    testSystem.addComponent("water", 0.1);
    testSystem.addComponent("TEG", 0.0);

    testSystem.createDatabase(true);
    testSystem.setMultiPhaseCheck(true);
    testSystem.setMixingRule(10);
    testSystem.setTotalFlowRate(5, "MSm^3/day");

    Stream gasinletStream = new Stream("gasinletStream", testSystem);

    neqsim.thermo.system.SystemInterface strippingGasSystem = new neqsim.thermo.system.SystemSrkCPAstatoil(
        (273.15 + 40.0), 70.0);

    strippingGasSystem.addComponent("methane", 1.0);
    strippingGasSystem.addComponent("water", 0);
    strippingGasSystem.addComponent("TEG", 0);

    strippingGasSystem.createDatabase(true);
    strippingGasSystem.setMultiPhaseCheck(true);
    strippingGasSystem.setMixingRule(10);
    strippingGasSystem.setTotalFlowRate(0.005, "MSm^3/day");

    Stream strippingGasStream = new Stream("strippingGasStream", strippingGasSystem);

    StreamSaturatorUtil saturator = new StreamSaturatorUtil("saturator", gasinletStream);

    Separator separator = new Separator("Separator 1", saturator.getOutletStream());

    neqsim.process.processmodel.processmodules.GlycolDehydrationlModule TEGplant = new neqsim.process.processmodel.processmodules.GlycolDehydrationlModule(
        "TEGplant");
    TEGplant.addInputStream("gasStreamToAbsorber", saturator.getOutletStream());
    TEGplant.addInputStream("strippingGas", strippingGasStream);
    TEGplant.setSpecification("water dew point specification", 273.15 - 10.0);
    TEGplant.setSpecification("number of theoretical stages", 1.5);
    TEGplant.setSpecification("maxAbsorberDesignPressure", 70.0);
    TEGplant.setSpecification("designStandardGasFlowRate", 5.0e6);
    TEGplant.setSpecification("maxglycolFlowRate", 10.0);
    TEGplant.setSpecification("designGasFeedTemperature", 273.15 + 30);
    TEGplant.setSpecification("flashPressure", 5.0);
    TEGplant.setSpecification("regenerationPressure", 1.21325);
    TEGplant.setSpecification("reboilerTemperature", 273.15 + 205.0);

    neqsim.process.processmodel.ProcessSystem operations = new neqsim.process.processmodel.ProcessSystem();
    operations.add(gasinletStream);
    operations.add(saturator);
    // operations.add(separator);
    operations.add(TEGplant);

    operations.run();
    saturator.getOutletStream().displayResult();
    separator.getThermoSystem().display();
    operations.getUnit("reboiler").run();
    // separator.getGasOutStream().displayResult();
    // TEGplant.displayResult();
    // TEGplant.calcDesign();
    // TEGplant.setDesign();
    TEGplant.getOutputStream("gasStreamFromAbsorber").displayResult();

    TEGplant.getOutputStream("liquidFromStripper").run();
    TEGplant.getOutputStream("liquidFromStripper").displayResult();
    System.out
        .println("wt TEG " + TEGplant.getOutputStream("liquidFromStripper").getFluid().getPhase(0).getWtFrac("TEG"));
    System.out.println("reboiler duty " + ((Heater) operations.getUnit("reboiler")).getDuty() / 1000.0 + " kW");
    System.out
        .println("Lean TEG flow " + operations.getUnit("HP lean TEG pump").getFluid().getFlowRate("kg/hr") + " kg/hr");
    System.out
        .println("Lean TEG pump power " + ((Pump) operations.getUnit("HP lean TEG pump")).getPower() / 1000.0 + " kW");

    ((Separator) operations.getUnit("flash drum")).displayResult();
    ((Separator) operations.getUnit("watersep")).displayResult();
    operations.getUnit("reboiler").run();
    ((ProcessEquipmentBaseClass) operations.getUnit("reboiler")).displayResult();
    // TEGplant.getOutputStream("condenserStripper").displayResult();
  }

  /**
   * Getter for the field <code>flashPressure</code>.
   *
   * @return a double
   */
  public double getFlashPressure() {
    return flashPressure;
  }

  /**
   * Setter for the field <code>flashPressure</code>.
   *
   * @param flashPressure a double
   */
  public void setFlashPressure(double flashPressure) {
    this.flashPressure = flashPressure;
    if (valveHP != null) {
      valveHP.setOutletPressure(flashPressure);
    }
  }
}
