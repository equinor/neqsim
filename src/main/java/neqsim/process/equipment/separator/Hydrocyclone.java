package neqsim.process.equipment.separator;

import java.util.UUID;
import neqsim.process.mechanicaldesign.watertreatment.HydrocycloneMechanicalDesign;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Hydrocyclone class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class Hydrocyclone extends Separator {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Whether the current housing selection was obtained through the sizing API. */
  private volatile boolean linersAutoSized;

  /** Pressure-drop ratio used to estimate overflow pressure. */
  double PDR = 1.4;
  /** Configured reject ratio. */
  double rejectRatio = 0.9;
  /** Underflow pressure in bara. */
  volatile double underflowPressure = 1.0;
  /** Calculated overflow pressure in bara. */
  double overflowPressure = 1.0;
  /** Separation efficiency. */
  double separationEfficiency = 0.9;
  /** Oil fraction transferred to the aqueous phase on a molar basis. */
  double oilInAqueous = 100e-6;
  /** Water outlet stream. */
  StreamInterface waterOutStream = new Stream("waterOutStream", waterSystem);

  /**
   * Constructor for Hydrocyclone.
   *
   * @param name name of hydrosycolen
   */
  public Hydrocyclone(String name) {
    super(name);
  }

  /**
   * Constructor for Hydrocyclone.
   *
   * @param name a {@link java.lang.String} object
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public Hydrocyclone(String name, StreamInterface inletStream) {
    super(name, inletStream);
  }

  /** {@inheritDoc} */
  @Override
  public void setInletStream(StreamInterface inletStream) {
    super.setInletStream(inletStream);

    thermoSystem = inletStream.getThermoSystem().clone();
    waterSystem = thermoSystem.phaseToSystem(thermoSystem.getPhases()[1]);
    waterOutStream = new Stream("waterOutStream", waterSystem);
  }

  /** {@inheritDoc} */
  @Override
  protected HydrocycloneMechanicalDesign createMechanicalDesign() {
    return new HydrocycloneMechanicalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    if (!(super.getMechanicalDesign() instanceof HydrocycloneMechanicalDesign)) {
      super.initMechanicalDesign();
    }
  }

  /** {@inheritDoc} */
  @Override
  public HydrocycloneMechanicalDesign getMechanicalDesign() {
    initMechanicalDesign();
    return (HydrocycloneMechanicalDesign) super.getMechanicalDesign();
  }

  /** {@inheritDoc} */
  @Override
  public void sizeFromFlow(double safetyFactor) {
    autoSize(safetyFactor);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    HydrocycloneMechanicalDesign design = getMechanicalDesign();
    design.setLinerFlowFactor(safetyFactor);
    design.calcDesign();
    design.setDesign();
    linersAutoSized = true;
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(String company, String trDocument) {
    getMechanicalDesign().setCompanySpecificDesignStandards(company);
    autoSize();
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return linersAutoSized;
  }

  /**
   * Gets the combined operating feed ahead of pressure letdown.
   *
   * @return upstream mixed feed from the solved hydrocyclone
   */
  public StreamInterface getCycloneFeed() {
    return inletStreamMixer.getOutletStream();
  }

  /**
   * Gets the water-side operating pressure from the last simulation.
   *
   * @return underflow pressure in bar absolute
   */
  public double getUnderflowPressureBara() {
    return underflowPressure;
  }

  /**
   * Getter for the field <code>waterOutStream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getWaterOutStream() {
    return waterOutStream;
  }

  /**
   * getOilOutStream.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getOilOutStream() {
    return liquidOutStream;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    inletStreamMixer.run(id);
    thermoSystem = inletStreamMixer.getOutletStream().getThermoSystem().clone();

    // double oilInWaterIn = 0.0001;
    // thermoSystem.getPhase("aqueous").getOilMolarConcentration();
    // double oilInWaterOut = 0.0;
    double inPressure = thermoSystem.getPressure("bara");
    underflowPressure = inPressure / 2.0;
    overflowPressure = inPressure + (inPressure - underflowPressure) / 1.0 / PDR;
    separationEfficiency = 0.9;
    // oilInWaterOut = oilInWaterIn * separationEfficiency;

    thermoSystem.setMultiPhaseCheck(true);
    thermoSystem.setPressure(underflowPressure);
    ThermodynamicOperations thermoOps = new ThermodynamicOperations(thermoSystem);
    thermoOps.TPflashForModel();

    thermoSystem.addPhaseFractionToPhase(oilInAqueous, "mole", "oil", "aqueous");
    // thermoOps.TPflash();
    thermoSystem.addPhaseFractionToPhase(1.0, "mole", "oil", "gas");
    thermoSystem.addPhaseFractionToPhase(0.02, "mole", "aqueous", "gas");
    // thermoOps.TPflash();

    if (thermoSystem.hasPhaseType("gas")) {
      gasOutStream.setThermoSystemFromPhase(thermoSystem, "gas");
    } else {
      gasOutStream.setThermoSystem(thermoSystem.getEmptySystemClone());
    }

    // liquidSystem = thermoSystem.phaseToSystem(1);
    // liquidOutStream.setThermoSystem(liquidSystem);
    if (thermoSystem.hasPhaseType("aqueous") || thermoSystem.hasPhaseType("oil")) {
      neqsim.thermo.system.SystemInterface fluid = thermoSystem.phaseToSystem(thermoSystem.getPhases()[1]);
      liquidOutStream.setThermoSystemFromPhase(fluid, "liquid");
      liquidOutStream.getFluid().initProperties();
    } else {
      liquidOutStream.setThermoSystem(thermoSystem.getEmptySystemClone());
    }
    // sOutStream.setPressure(overflowPressure, "bara");
    gasOutStream.run(id);
    liquidOutStream.run(id);
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    thermoSystem.display("from here " + getName());
  }
}
