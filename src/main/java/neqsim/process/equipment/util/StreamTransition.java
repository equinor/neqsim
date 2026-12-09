package neqsim.process.equipment.util;

import java.util.Objects;
import java.util.UUID;
import com.google.gson.JsonObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * StreamTransition class.
 *
 * <p>
 * This class provides functionality for transferring fluid properties between streams with potentially different
 * thermodynamic models and component sets. It enables seamless transitions between process units that may use different
 * thermodynamic frameworks.
 * </p>
 *
 * <p>
 * <b>Note:</b> Currently, transitions are performed on a temperature-pressure (TP) basis only.
 * </p>
 *
 * <p>
 * TODO: Consider implementing pressure-enthalpy (PH) based transitions as an alternative mode of operation for cases
 * where energy conservation is critical.
 * </p>
 *
 * @author asmund
 * @version $Id: $Id
 */
public class StreamTransition extends TwoPortEquipment {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  private static final Logger logger = LogManager.getLogger(StreamTransition.class);
  private volatile boolean requireAllComponents;

  /**
   * Creates a conservative TP transition. Configure the destination with setOutletStream before running.
   *
   * @param name equipment name
   */
  public StreamTransition(String name) {
    this(name, null, null);
    requireAllComponents = true;
  }

  /**
   * Selects whether a positive unmapped inlet flow fails the transition. The three-argument constructor retains the
   * historical matching-components projection.
   *
   * @param required true to require every flowing component in the destination fluid
   */
  public void setRequireAllComponents(boolean required) {
    requireAllComponents = required;
  }

  /**
   * Returns the mapping policy for JSON export.
   *
   * @return true for a component-conserving model transition
   */
  public boolean isRequireAllComponents() {
    return requireAllComponents;
  }

  /**
   * Constructor for StreamTransition.
   *
   * @param name name of unit operation
   * @param inletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   * @param outletStream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamTransition(String name, StreamInterface inletStream, StreamInterface outletStream) {
    super(name);
    this.inStream = inletStream;
    this.outStream = outletStream;
  }

  /** {@inheritDoc} */
  @Override
  public void setInletStream(StreamInterface stream) {
    // The destination owns the receiving EOS even when the feed is rewired.
    this.inStream = Objects.requireNonNull(stream, "Transition inlet is required");
  }

  /**
   * Checks a configured TP handoff without modifying either stream.
   *
   * @return the first mapping error, or null when the mapping is valid
   */
  public String getMappingError() {
    if (inStream == null || outStream == null || inStream.getFluid() == null || outStream.getFluid() == null) {
      return "Transition '" + getName() + "' requires an inlet and an outlet with a destination fluid";
    }
    if (requireAllComponents) {
      for (int i = 0; i < inStream.getFluid().getNumberOfComponents(); i++) {
        ComponentInterface c = inStream.getFluid().getComponent(i);
        if (c.getNumberOfmoles() != 0.0 && !outStream.getFluid().getPhase(0).hasComponent(c.getName())) {
          return "Transition '" + getName() + "' destination fluid has no " + c.getName() + " for inlet flow "
              + c.getNumberOfmoles() + " mol/s";
        }
      }
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    String error = getMappingError();
    if (error != null) {
      throw new IllegalStateException(error);
    }
    SystemInterface target = outStream.getFluid().clone();
    target.setEmptyFluid();
    target.setTemperature(inStream.getTemperature());
    target.setPressure(inStream.getPressure());
    for (int i = 0; i < inStream.getFluid().getNumberOfComponents(); i++) {
      ComponentInterface c = inStream.getFluid().getComponent(i);
      if (target.getPhase(0).hasComponent(c.getName())) {
        target.addComponent(c.getName(), c.getNumberOfmoles());
      } else if (c.getNumberOfmoles() != 0.0) {
        logger.warn("Transition '{}' projected out {} mol/s of {}", getName(), c.getNumberOfmoles(), c.getName());
      }
    }
    outStream.setThermoSystem(target);
    outStream.run(id);
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    if (inStream == null || outStream == null || inStream.getFluid() == null || outStream.getFluid() == null) {
      return null;
    }
    JsonObject result = new JsonObject();
    result.addProperty("name", getName());
    result.addProperty("basis", "TP");
    result.addProperty("inletModel", inStream.getFluid().getModelName());
    result.addProperty("outletModel", outStream.getFluid().getModelName());
    result.addProperty("inletPhases", inStream.getFluid().getNumberOfPhases());
    result.addProperty("outletPhases", outStream.getFluid().getNumberOfPhases());
    result.addProperty("massFlowDifferenceKgPerHour", outStream.getFlowRate("kg/hr") - inStream.getFlowRate("kg/hr"));
    return result.toString();
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    outStream.getFluid().display();
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    ProcessSystem offshoreProcessoperations = ProcessSystem.open("c:/temp/offshorePro.neqsim");
    ProcessSystem TEGprocess = ProcessSystem.open("c:/temp//TEGprocessHX.neqsim");
    StreamTransition trans = new StreamTransition("tmp",
        (StreamInterface) offshoreProcessoperations.getUnit("rich gas"),
        (StreamInterface) TEGprocess.getUnit("dry feed gas"));

    UUID id = UUID.randomUUID();

    offshoreProcessoperations.run(id);
    trans.run(id);
    offshoreProcessoperations.getUnit("rich gas").displayResult();
    // ((StreamInterface) TEGprocess.getUnit("dry feed gas")).displayResult();
    trans.displayResult();
    TEGprocess.run(id);
    TEGprocess.getUnit("dry feed gas").displayResult();

    // ((StreamInterface) TEGprocess.getUnit("dry feed gas")).displayResult();
  }
}
