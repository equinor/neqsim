package neqsim.process.processmodel.processmodules;

import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.adsorber.SimpleAdsorber;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessModuleBaseClass;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * AdsorptionDehydrationlModule class.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class AdsorptionDehydrationlModule extends ProcessModuleBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(AdsorptionDehydrationlModule.class);

  /** Feed gas stream connected to the adsorption beds. */
  protected StreamInterface gasStreamToAdsorber = null;
  /** Treated gas stream from the active adsorption bed. */
  protected StreamInterface gasStreamFromAdsorber = null;
  /** Adsorption beds used by the dehydration cycle. */
  protected SimpleAdsorber[] adsorber = null;
  /** Duration of one bed's adsorption and regeneration cycle, in days. */
  double regenerationCycleTime = 1.0;
  /** Target water dew-point temperature, in kelvin. */
  double waterDewPontTemperature = 273.15 - 10.0;
  /** Design gas feed rate, in standard cubic metres per day. */
  double designFlow = 1.0;
  /** Design adsorption temperature, in kelvin. */
  double designAdsorptionTemperature = 298.0;
  /** Design regeneration temperature, in kelvin. */
  double designRegenerationTemperature = 440.0;
  /** Design adsorption pressure, in bara. */
  double designAdsorptionPressure = 60.0;
  /** Number of adsorption beds installed in the cycle. */
  int numberOfAdsorptionBeds = 3;
  /** Internal diameter of each adsorber vessel, in metres. */
  double adsorberInternalDiameter = 1.0;
  /** Packed adsorbent height in each vessel, in metres. */
  double adsorbentFillingHeight = 3.0;

  /**
   * Constructor for AdsorptionDehydrationlModule.
   *
   * @param name a {@link java.lang.String} object
   */
  public AdsorptionDehydrationlModule(String name) {
    super(name);
  }

  /** {@inheritDoc} */
  @Override
  public void addInputStream(String streamName, StreamInterface stream) {
    if (streamName.equals("gasStreamToAdsorber")) {
      this.gasStreamToAdsorber = stream;
    }
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getOutputStream(String streamName) {
    if (!isInitializedStreams) {
      initializeStreams();
    }
    if (streamName.equals("gasStreamFromAdsorber")) {
      return this.gasStreamFromAdsorber;
    } else {
      return null;
    }
  }

  /** {@inheritDoc} */
  @Override
  public ProcessEquipmentInterface getUnit(String unitName) {
    if (unitName.equals("adorber_0")) {
      return adsorber[0];
    } else if (unitName.equals("adorber_1")) {
      return adsorber[1];
    } else if (unitName.equals("adorber_2")) {
      return adsorber[2];
    } else {
      return null;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (!isInitializedModule) {
      initializeModule();
    }
    gasStreamToAdsorber.run(id);

    getOperations().run(id);

    // gasStreamFromAdsorber = (Stream) inletSeparator.getGasOutStream().clone();
    // gasStreamFromAdsorber.getThermoSystem().addComponent("water",
    // -gasStreamFromAdsorber.getThermoSystem().getPhase(0).getComponent("water").getNumberOfMolesInPhase()
    // * 0.99);
    // gasStreamFromAdsorber.getThermoSystem().addComponent("TEG", 1e-10);
    // gasStreamFromAdsorber.getThermoSystem().init(1);
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public void initializeStreams() {
    isInitializedStreams = true;
    try {
      adsorber = new SimpleAdsorber[numberOfAdsorptionBeds];
      for (int i = 0; i < numberOfAdsorptionBeds; i++) {
        adsorber[i] = new SimpleAdsorber("SimpleAdsorber_" + i + 1, gasStreamToAdsorber);
      }
      this.gasStreamFromAdsorber = this.gasStreamToAdsorber.clone("Stream from Adsorber");
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void initializeModule() {
    isInitializedModule = true;

    getOperations().add(gasStreamToAdsorber);
  }

  /** {@inheritDoc} */
  @Override
  public void setSpecification(String specificationName, double value) {
    if (specificationName.equals("water dew point temperature")) {
      waterDewPontTemperature = value;
    }
    if (specificationName.equals("designFlow")) {
      designFlow = value;
    }
    if (specificationName.equals("designAdsorptionTemperature")) {
      designAdsorptionTemperature = value;
    }
    if (specificationName.equals("designRegenerationTemperature")) {
      designRegenerationTemperature = value;
    }
    if (specificationName.equals("designAdsorptionPressure")) {
      designAdsorptionPressure = value;
    }

    if (specificationName.equals("regenerationCycleTime")) {
      regenerationCycleTime = value;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    Stream tempStream = (Stream) gasStreamToAdsorber.clone();
    tempStream.getThermoSystem().setPressure(designAdsorptionPressure);
    tempStream.getThermoSystem().setTemperature(designAdsorptionTemperature);
    tempStream.run();
    tempStream.getThermoSystem().initPhysicalProperties();
    double gasDensity = tempStream.getThermoSystem().getPhase(0).getPhysicalProperties().getDensity();

    double gasVelocity = 67.0 / Math.sqrt(gasDensity);

    double qa = designFlow / (numberOfAdsorptionBeds - 1.0) / 1440.0
        * (ThermodynamicConstantsInterface.referencePressure / designAdsorptionPressure)
        * (designAdsorptionTemperature / 288.15) * tempStream.getThermoSystem().getPhase(0).getZ();
    adsorberInternalDiameter = Math.sqrt(4.0 * qa / Math.PI / gasVelocity);

    double waterLoadingCycle = regenerationCycleTime * designFlow * 42.29489667
        * tempStream.getThermoSystem().getPhase(0).getComponent("water").getx()
        * tempStream.getThermoSystem().getPhase(0).getComponent("water").getMolarMass(); // 360.0;
    // kg/cycle
    // this
    // needs
    // to be
    // calculated
    double usefulDesiccantCapacity = 10.0; // 10%
    double bulkDensityDesiccant = 750.0; // 10%

    adsorbentFillingHeight = 400.0 * waterLoadingCycle / (Math.PI * usefulDesiccantCapacity * bulkDensityDesiccant
        * adsorberInternalDiameter * adsorberInternalDiameter);

    // double lenghtDiameterRatio = adsorbentFillingHeight / adsorberInternalDiameter;
    // design is done here
  }

  /** {@inheritDoc} */
  @Override
  public void setDesign() {
    for (int i = 0; i < numberOfAdsorptionBeds; i++) {
      adsorber[i].getMechanicalDesign().setInnerDiameter(adsorberInternalDiameter);
      adsorber[i].getMechanicalDesign().setTantanLength(adsorbentFillingHeight * 1.5);
    }
    // set design is done here
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    neqsim.thermo.system.SystemInterface testSystem = new neqsim.thermo.system.SystemSrkEos((273.15 + 30.0), 10.0);

    testSystem.addComponent("methane", 1.0);
    testSystem.addComponent("water", 1.0);
    testSystem.createDatabase(true);
    testSystem.setMixingRule(2);

    Stream inletStream = new Stream("inletStream", testSystem);
    Separator separator = new Separator("Separator 1", inletStream);

    neqsim.process.processmodel.processmodules.AdsorptionDehydrationlModule adsorptionPlant = new neqsim.process.processmodel.processmodules.AdsorptionDehydrationlModule(
        "absPlant");
    adsorptionPlant.addInputStream("gasStreamToAdsorber", separator.getGasOutStream());
    adsorptionPlant.setSpecification("water dew point temperature", 273.15 - 100.0);
    adsorptionPlant.setSpecification("designFlow", 20.0e6); // MSm^3/day
    adsorptionPlant.setSpecification("designAdsorptionTemperature", 273.15 + 30);
    adsorptionPlant.setSpecification("designRegenerationTemperature", 273.15 + 250.0);
    adsorptionPlant.setSpecification("designAdsorptionPressure", 60.0);
    adsorptionPlant.setSpecification("regenerationCycleTime", 1.0); // days per cycle
    adsorptionPlant.setSpecification("maxDesignPressure", 100.0);
    adsorptionPlant.setSpecification("maxDesignTemperature", 100.0);

    neqsim.process.processmodel.ProcessSystem operations = new neqsim.process.processmodel.ProcessSystem();
    operations.add(inletStream);
    operations.add(separator);
    operations.add(adsorptionPlant);

    operations.run();

    adsorptionPlant.calcDesign();

    // TEGplant.getOutputStream("gasStreamFromAdsorber").displayResult();
  }
}
