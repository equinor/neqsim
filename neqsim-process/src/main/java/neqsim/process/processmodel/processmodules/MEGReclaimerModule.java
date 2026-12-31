package neqsim.process.processmodel.processmodules;

import java.util.UUID;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessModuleBaseClass;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.exception.IsNaNException;

/**
 * Steady vacuum evaporation screen for pre-desalted MEG. The product is vapour slightly above the calculated dew point.
 * Salt removal, waste enthalpy and recirculation sizing require separate models.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class MEGReclaimerModule extends ProcessModuleBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  protected StreamInterface streamToReclaimer = null;
  protected StreamInterface streamToWaterRemoval = null;
  private Heater evaporator;
  private boolean evaporationSolved;
  private double dutyW = Double.NaN;

  double reclaimerPressure = 0.17;

  /**
   * Constructor for MEGReclaimerModule.
   *
   * @param name a {@link java.lang.String} object
   */
  public MEGReclaimerModule(String name) {
    super(name);
  }

  /** {@inheritDoc} */
  @Override
  public void addInputStream(String streamName, StreamInterface stream) {
    if (streamName.equals("streamToReclaimer")) {
      this.streamToReclaimer = stream;
      isInitializedModule = false;
      evaporationSolved = false;
      dutyW = Double.NaN;
    }
  }

  /** {@inheritDoc} */
  @Override
  public StreamInterface getOutputStream(String streamName) {
    if (!isInitializedStreams) {
      initializeStreams();
    }
    if (streamName.equals("streamToWaterRemoval")) {
      return this.streamToWaterRemoval;
    } else {
      return null;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void initializeStreams() {
    if (streamToReclaimer == null) {
      throw new IllegalStateException("Connect streamToReclaimer before requesting the product");
    }
    if (streamToWaterRemoval == null) {
      streamToWaterRemoval = streamToReclaimer.clone("Vacuum MEG vapour");
    }
    isInitializedStreams = true;
  }

  /** {@inheritDoc} */
  @Override
  public void initializeModule() {
    initializeStreams();
    getOperations().clearAll();
    evaporator = new Heater("vacuum evaporator", streamToReclaimer);
    getOperations().add(evaporator);
    isInitializedModule = true;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    evaporationSolved = false;
    dutyW = Double.NaN;
    if (!isInitializedModule || evaporator == null) {
      initializeModule();
    }
    SystemInterface vapor = streamToReclaimer.getFluid().clone();
    for (int i = 0; i < vapor.getNumberOfComponents(); i++) {
      if (vapor.getComponent(i).getIonicCharge() != 0.0 && vapor.getComponent(i).getNumberOfmoles() > 0.0) {
        throw new IllegalArgumentException("The vacuum evaporation screen does not accept a salt-bearing feed");
      }
    }
    vapor.setPressure(reclaimerPressure, "bara");
    vapor.setTemperature(400.0, "K");
    try {
      new ThermodynamicOperations(vapor).dewPointTemperatureFlash(false);
    } catch (IsNaNException ex) {
      throw new IllegalStateException("Could not find the MEG reclaimer dew point at " + reclaimerPressure + " bara",
          ex);
    }
    if (!Double.isFinite(vapor.getTemperature())) {
      throw new IllegalStateException("The MEG reclaimer dew point is not finite");
    }
    evaporator.setOutletPressure(reclaimerPressure, "bara");
    evaporator.setOutletTemperature(vapor.getTemperature() + 0.1);
    evaporator.run(id);
    SystemInterface product = evaporator.getOutletStream().getFluid();
    double duty = evaporator.getDuty();
    if (!product.hasPhaseType("gas") || product.getNumberOfPhases() != 1 || !Double.isFinite(duty)) {
      throw new IllegalStateException("The MEG reclaimer screen did not produce a single vapour phase and finite duty");
    }
    streamToWaterRemoval.setThermoSystem(product.clone());
    streamToWaterRemoval.setCalculationIdentifier(id);
    dutyW = duty;
    evaporationSolved = true;
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public boolean solved() {
    return evaporationSolved;
  }

  /**
   * Returns the sensible and latent heating duty calculated by the screening model.
   *
   * @return duty in W, or NaN when the latest state is unsolved
   */
  public double getDuty() {
    return evaporationSolved ? dutyW : Double.NaN;
  }

  /**
   * setOperationPressure.
   *
   * @param pressure a double
   */
  public void setOperationPressure(double pressure) {
    if (!Double.isFinite(pressure) || pressure <= 0.0) {
      throw new IllegalArgumentException("Reclaimer pressure must be positive and finite (bara)");
    }
    reclaimerPressure = pressure;
    evaporationSolved = false;
    dutyW = Double.NaN;
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    neqsim.thermo.system.SystemInterface testSystem = new neqsim.thermo.system.SystemSrkEos((273.15 + 30.0), 10.0);

    testSystem.addComponent("methane", 0.001);
    testSystem.addComponent("CO2", 0.001);
    testSystem.addComponent("MEG", 0.3);
    testSystem.addComponent("water", 0.7);
    testSystem.createDatabase(true);
    testSystem.setMixingRule(2);

    Stream inletStream = new Stream("inletStream", testSystem);
    inletStream.run();
    inletStream.displayResult();
    MEGReclaimerModule reclaimer = new MEGReclaimerModule("reclaimer");
    reclaimer.addInputStream("streamToReclaimer", inletStream);
    reclaimer.setOperationPressure(0.17);

    reclaimer.run();
    // reclaimer.displayResult();
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    // design is done here
  }

  /** {@inheritDoc} */
  @Override
  public void setDesign() {
    // set design is done here
  }
}
