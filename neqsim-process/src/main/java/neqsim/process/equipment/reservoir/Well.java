package neqsim.process.equipment.reservoir;

import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.NamedBaseClass;

/**
 * Well class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class Well extends NamedBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  private StreamInterface stream = null;
  /** Fractional flow of an oil producer that draws all mobile phases, or null for a single reservoir phase. */
  private CoreyFractionalFlow fractionalFlow = null;
  double x;
  double y;
  double z;

  /**
   * Constructor for Well.
   *
   * @param name a {@link java.lang.String} object
   */
  public Well(String name) {
    super(name);
  }

  /**
   * Getter for the field <code>stream</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getStream() {
    return stream;
  }

  /**
   * Setter for the field <code>stream</code>.
   *
   * @param stream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setStream(StreamInterface stream) {
    this.stream = stream;
  }

  /**
   * Gets the fractional flow model of a producer that draws all mobile phases.
   *
   * @return the model, or null if the well produces one reservoir phase
   */
  public CoreyFractionalFlow getFractionalFlow() {
    return fractionalFlow;
  }

  /**
   * Sets the fractional flow model.
   *
   * @param fractionalFlow the model
   */
  void setFractionalFlow(CoreyFractionalFlow fractionalFlow) {
    this.fractionalFlow = fractionalFlow;
  }

  /**
   * Gets the stock-tank water cut at 15 C and 1.01325 bara.
   *
   * @return water volume divided by oil and water volume, or NaN if the well produces no liquid
   */
  public double getWaterCut() {
    double water = getStdWaterProduction();
    return water / (water + getStdOilProduction());
  }

  /**
   * Set the stream mass rate to deliver a specified stock-tank phase rate at 15 C and 1.01325 bara. Reapply after a
   * composition change. Generic stream Sm3 units use the gas convention.
   *
   * @param phase gas, oil or aqueous
   * @param rate standard cubic metres per day
   */
  public void setStandardPhaseRate(String phase, double rate) {
    if (!Double.isFinite(rate) || rate < 0.0) {
      throw new IllegalArgumentException("Expected a finite nonnegative rate in Sm3/day");
    }
    double volume;
    if ("oil".equals(phase)) {
      volume = getStdOilProduction();
    } else if ("gas".equals(phase)) {
      volume = getStdGasProduction();
    } else if ("aqueous".equals(phase)) {
      volume = getStdWaterProduction();
    } else {
      throw new IllegalArgumentException("Standard phase must be oil, gas or aqueous");
    }
    if (!(volume > 0) || !Double.isFinite(volume)) {
      throw new IllegalArgumentException("No standard " + phase + " volume for well " + getName());
    }
    stream.setFlowRate(stream.getFlowRate("kg/hr") * rate / (86400.0 * volume), "kg/hr");
  }

  /**
   * getGOR.
   *
   * @return a double
   */
  public double getGOR() {
    SystemInterface locStream = (stream.getFluid()).clone();
    locStream.setTemperature(288.15);
    locStream.setPressure(ThermodynamicConstantsInterface.referencePressure);
    ThermodynamicOperations ops = new ThermodynamicOperations(locStream);
    ops.TPflash();
    double GOR = Double.NaN;
    if (locStream.hasPhaseType("gas") && locStream.hasPhaseType("oil")) {
      GOR = locStream.getPhase("gas").getVolume("m3") / locStream.getPhase("oil").getVolume("m3");
    }
    return GOR;
  }

  /**
   * getStdGasProduction.
   *
   * @return a double
   */
  public double getStdGasProduction() {
    SystemInterface locStream = (stream.getFluid()).clone();
    locStream.setTemperature(288.15);
    locStream.setPressure(ThermodynamicConstantsInterface.referencePressure);
    ThermodynamicOperations ops = new ThermodynamicOperations(locStream);
    ops.TPflash();
    double volume = 0;
    if (locStream.hasPhaseType("gas")) {
      volume = locStream.getPhase("gas").getVolume("m3");
    }
    return volume;
  }

  /**
   * getStdOilProduction.
   *
   * @return a double
   */
  public double getStdOilProduction() {
    SystemInterface locStream = (stream.getFluid()).clone();
    locStream.setTemperature(288.15);
    locStream.setPressure(ThermodynamicConstantsInterface.referencePressure);
    ThermodynamicOperations ops = new ThermodynamicOperations(locStream);
    ops.TPflash();
    double volume = 0;
    if (locStream.hasPhaseType("oil")) {
      volume = locStream.getPhase("oil").getVolume("m3");
    }
    return volume;
  }

  /**
   * getStdWaterProduction.
   *
   * @return a double
   */
  public double getStdWaterProduction() {
    SystemInterface locStream = (stream.getFluid()).clone();
    locStream.setTemperature(288.15);
    locStream.setPressure(ThermodynamicConstantsInterface.referencePressure);
    ThermodynamicOperations ops = new ThermodynamicOperations(locStream);
    ops.TPflash();
    double volume = 0;
    if (locStream.hasPhaseType("aqueous")) {
      locStream.initProperties();
      volume = locStream.getPhase("aqueous").getCorrectedVolume();
    }
    return volume;
  }
}
