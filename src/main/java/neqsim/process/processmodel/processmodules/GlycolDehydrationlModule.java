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
 * One-pass TEG dehydration estimate. The absorber uses a design solvent feed. The regenerator is calculated downstream
 * without recycling its liquid or iterating circulation to meet a guaranteed dew point.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class GlycolDehydrationlModule extends ProcessModuleBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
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
      this.strippingGas = stream.clone();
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
   * solveAbsorptionFactor.
   *
   * @param Ea a double
   * @return a double
   */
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
    if (!isCalcDesign()) {
      calcDesign();
    }
    regenerationWarning = null;
    getOperations().run(id);
    double supplied = tegMassFraction(leanTEGStreamToAbsorber);
    double regenerated = tegMassFraction(stripperColumn.getLiquidOutStream());
    if (!Double.isFinite(regenerated) || !Double.isFinite(supplied) || Math.abs(regenerated - supplied) > 1.0e-6) {
      regenerationWarning = "Regenerated TEG mass fraction " + regenerated + " differs from absorber feed " + supplied
          + ". Regeneration is not recycled. Check the actual gas outlet before accepting the dew point.";
      logger.warn("{}: {}", getName(), regenerationWarning);
    }
    setCalculationIdentifier(id);
  }

  /**
   * Returns the regeneration mismatch from the last run.
   *
   * @return diagnostic text or null when no mismatch was recorded
   */
  public String getRegenerationWarning() {
    return regenerationWarning;
  }

  /**
   * Compare the total TEG mass fraction across all phases, independent of phase ordering.
   *
   * @param stream glycol stream
   * @return TEG mass fraction or NaN for an empty stream
   */
  private static double tegMassFraction(StreamInterface stream) {
    double flow = stream.getFlowRate("kg/sec");
    if (!(flow > 0.0)) {
      return Double.NaN;
    }
    neqsim.thermo.component.ComponentInterface teg = stream.getFluid().getComponent("TEG");
    return teg.getNumberOfmoles() * teg.getMolarMass() / flow;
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

    strippingGas.setTemperature(reboilerTemperature, "K");
    strippingGas.setPressure(regenerationPressure, "bara");
    stripperColumn = new Separator("stripperColumn", reboiler.getOutletStream());
    stripperColumn.addStream(strippingGas);

    heatExchanger1 = new Cooler("heatExchanger1", stripperColumn.getLiquidOutStream());
    heatExchanger1.setOutletTemperature(100.0);

    HPpump = new Pump("HP lean TEG pump", heatExchanger1.getOutletStream());
    HPpump.setOutletPressure(gasStreamToAbsorber.getPressure());

    heatExchanger2 = new Cooler("heatExchanger2", HPpump.getOutletStream());
    heatExchanger2.setOutletTemperature(273.15 + 40.0);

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
        strippingGas.setTemperature(value, "K");
      }
    }
    case "regenerationPressure" -> {
      regenerationPressure = value;
      if (valveMP != null) {
        valveMP.setOutletPressure(value);
        strippingGas.setPressure(value, "bara");
      }
    }
    default -> throw new IllegalArgumentException("Unknown TEG specification: " + specificationName);
    }
    setIsCalcDesign(false);
  }

  /**
   * calcGlycolConcentration.
   *
   * @param y0 a double
   * @return a double
   */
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
   * calcKglycol.
   *
   * @return a double
   */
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

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    double yN = gasStreamToAbsorber.getThermoSystem().getPhase(0).getComponent("water").getx();
    double K = calcKglycol();
    // These two saturation flashes size the solvent. Neither state is the absorber product.
    StreamInterface designGas = gasStreamToAbsorber.clone();
    UUID id = UUID.randomUUID();
    designGas.setTemperature(waterDewPontSpecification, "K");
    designGas.run(id);
    double y1 = designGas.getThermoSystem().getPhase(0).getComponent("water").getx();
    designGas.setTemperature(waterDewPontSpecification - 10.0, "K");
    designGas.run(id);
    double y0 = designGas.getThermoSystem().getPhase(0).getComponent("water").getx();
    calcGlycolConcentration(y0);

    double Ea = (yN - y1) / (yN - y0);

    double absorptionFactor = solveAbsorptionFactor(Ea);
    leanGlycolMolarFlowRate = absorptionFactor * K * designStandardGasFlowRate * 42.28981 / 24.0 / 3600;
    this.leanTEGStreamToAbsorber.getThermoSystem().setEmptyFluid();
    this.leanTEGStreamToAbsorber.getThermoSystem().addComponent("methane", 1e-15);
    this.leanTEGStreamToAbsorber.getThermoSystem().addComponent("water",
        leanGlycolMolarFlowRate * (1.0 - leanGlycolMolarFraction));
    this.leanTEGStreamToAbsorber.getThermoSystem().addComponent("TEG",
        leanGlycolMolarFlowRate * leanGlycolMolarFraction);
    this.leanTEGStreamToAbsorber.run(id);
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
