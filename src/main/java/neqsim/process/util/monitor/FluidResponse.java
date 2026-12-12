package neqsim.process.util.monitor;

import java.util.HashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;

/**
 * Fluid class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class FluidResponse {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(FluidResponse.class);
  public String name;
  public HashMap<String, HashMap<String, Value>> properties = new HashMap<String, HashMap<String, Value>>();
  public HashMap<String, HashMap<String, Value>> composition = new HashMap<String, HashMap<String, Value>>();
  public HashMap<String, HashMap<String, Value>> conditions = new HashMap<String, HashMap<String, Value>>();

  /**
   * Constructor for Fluid. Sets name of inputFluid as name.
   *
   * @param inputFluid a {@link neqsim.thermo.system.SystemInterface} object
   */
  public FluidResponse(SystemInterface inputFluid) {
    this(inputFluid.getFluidName(), inputFluid);
  }

  /**
   * Constructor for Fluid.
   *
   * @param nameinp name of fluid
   */
  public FluidResponse(String nameinp) {
    this.name = nameinp;
  }

  /**
   * Constructor for Fluid.
   *
   * @param fluidname name of fluid
   * @param inputFluid input fluid
   */
  public FluidResponse(String fluidname, SystemInterface inputFluid) {
    this(fluidname);
    neqsim.thermo.util.readwrite.FluidResponse response = new neqsim.thermo.util.readwrite.FluidResponse(fluidname,
        inputFluid);
    name = response.name;
    properties = Value.copyFromThermo(response.properties);
    composition = Value.copyFromThermo(response.composition);
    conditions = Value.copyFromThermo(response.conditions);
  }

  /**
   * @return SystemInterface
   */
  SystemInterface getNeqSimFluid() {
    SystemInterface tempFluid = new neqsim.thermo.system.SystemSrkEos();
    /*
     * definedComponent.keySet().forEach(key -> { tempFluid.addComponent(key,
     * definedComponent.get(key).get("molFraction")); });
     *
     * oilComponent.keySet().forEach(key -> { tempFluid.addTBPfraction(key,
     * definedComponent.get(key).get("molFraction"), definedComponent.get(key).get("molarMass"),
     * definedComponent.get(key).get("normalLiquidDensity")); });
     *
     * tempFluid.setMixingRule(2);
     */
    return tempFluid;
  }

  /**
   * print.
   */
  public void print() {
  }
}
