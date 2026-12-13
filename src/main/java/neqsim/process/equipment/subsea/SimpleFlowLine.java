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
  public void run(UUID id) {
    pipeline.run(id);
    getOutletStream().setFluid(pipeline.getOutletStream().getFluid());

    /*
     * System.out.println("stary P " );
     *
     * SystemInterface fluidIn = (inStream.getFluid()).clone(); fluidIn.initProperties();
     *
     * double density = fluidIn.getDensity("kg/m3");
     *
     * double deltaP = density*getHeight()*neqsim.thermo.ThermodynamicConstantsInterface.gravity/1. 0e5;
     *
     * System.out.println("density " +density + " delta P " + deltaP);
     *
     * fluidIn.setPressure(fluidIn.getPressure("bara")-deltaP); fluidIn.setTemperature(outletTemperature);
     *
     * ThermodynamicOperations ops = new ThermodynamicOperations(fluidIn); ops.TPflash();
     *
     * getOutletStream().setFluid(fluidIn);
     */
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
