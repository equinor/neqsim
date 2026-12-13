package neqsim.process.equipment.subsea;

import java.util.UUID;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.pipeline.AdiabaticTwoPhasePipe;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.pipeline.PipelineMechanicalDesign;
import neqsim.thermo.system.SystemInterface;

/**
 * SimpleFlowLine class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class SimpleFlowLine extends TwoPortEquipment {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  private double height = 100.0;
  private double heatTransferCoefficient;
  private double seabedK = 277.15;

  /**
   * Enable a constant heat-capacity, inner-area heat-loss estimate on the hydraulic line.
   *
   * @param coefficient overall U in W/(m2 K), zero retains the adiabatic line
   * @param ambientC ambient temperature in Celsius
   */
  public synchronized void configureHeatLoss(double coefficient, double ambientC) {
    if (!Double.isFinite(coefficient) || coefficient < 0 || !Double.isFinite(ambientC) || ambientC <= -273.15) {
      throw new IllegalArgumentException("Specify nonnegative U and physical ambient temperature");
    }
    if (coefficient == 0 && heatTransferCoefficient > 0 && pipeline != null) {
      pipeline.clearOutletTemperature();
    }
    heatTransferCoefficient = coefficient;
    seabedK = ambientC + 273.15;
  }

  public double length = 520.0;
  double outletTemperature = 313.15;
  AdiabaticTwoPhasePipe pipeline;

  /**
   * Build an unwired unit for two-pass process loading.
   *
   * @param name equipment name
   */
  public SimpleFlowLine(String name) {
    super(name);
    pipeline = new AdiabaticTwoPhasePipe(name + " pipeline");
  }

  /** {@inheritDoc} */
  @Override
  public void setInletStream(StreamInterface stream) {
    super.setInletStream(stream);
    pipeline.setInletStream(stream);
  }

  /**
   * Set length in an explicit unit.
   *
   * @param length hydraulic length
   * @param unit length unit
   */
  public void setLength(double length, String unit) {
    setLength(new neqsim.util.unit.LengthUnit(length, unit).getValue("m"));
  }

  /**
   * Set the hydraulic length.
   *
   * @param length length in metres
   */
  public void setLength(double length) {
    pipeline.setLength(length);
  }

  /**
   * Set the inside diameter.
   *
   * @param diameter diameter in metres
   */
  public void setDiameter(double diameter) {
    pipeline.setDiameter(diameter);
  }

  /**
   * Set the inside diameter in a specified unit.
   *
   * @param diameter inside diameter
   * @param unit length unit
   */
  public void setDiameter(double diameter, String unit) {
    setDiameter(new neqsim.util.unit.LengthUnit(diameter, unit).getValue("m"));
  }

  /**
   * Constructor for SimpleFlowLine.
   *
   * @param name Name of SimpleFlowLine object
   * @param inStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public SimpleFlowLine(String name, StreamInterface inStream) {
    this(name);
    setInletStream(inStream);
  }

  /**
   * Getter for the field <code>pipeline</code>.
   *
   * @return a {@link neqsim.process.equipment.pipeline.AdiabaticTwoPhasePipe} object
   */
  public AdiabaticTwoPhasePipe getPipeline() {
    return pipeline;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    if (pipeline.getMechanicalDesign() == null) {
      pipeline.initMechanicalDesign();
    }
  }

  /** {@inheritDoc} */
  @Override
  public PipelineMechanicalDesign getMechanicalDesign() {
    initMechanicalDesign();
    return pipeline.getMechanicalDesign();
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return getOutletStream().getThermoSystem();
  }

  /** {@inheritDoc} */
  @Override
  public synchronized void run(UUID id) {
    if (heatTransferCoefficient > 0.0) {
      SystemInterface feed = getInletStream().getFluid();
      feed.init(3);
      double capacity = feed.getFlowRate("kg/sec") * feed.getCp("J/kgK");
      if (!(capacity > 0.0) || !Double.isFinite(capacity)) {
        throw new IllegalStateException("Flowing heat loss requires positive finite heat capacity rate");
      }
      double conductance = heatTransferCoefficient * Math.PI * pipeline.getDiameter() * pipeline.getLength();
      pipeline.setOutletTemperature(seabedK + (feed.getTemperature() - seabedK) * Math.exp(-conductance / capacity));
    }
    pipeline.run(id);
    getOutletStream().setFluid(pipeline.getOutletStream().getFluid());
    setCalculationIdentifier(id);
  }

  /**
   * Getter for the field <code>height</code>.
   *
   * @return a double
   */
  public double getHeight() {
    return height;
  }

  /**
   * Setter for the field <code>height</code>.
   *
   * @param height a double
   */
  public void setHeight(double height) {
    this.height = height;
  }
}
