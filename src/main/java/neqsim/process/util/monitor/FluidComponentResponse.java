package neqsim.process.util.monitor;

import java.util.HashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.readwrite.Value;

/**
 * Fluid class.
 *
 * @author asmund
 * @version $Id: $Id
 * @deprecated Use {@link neqsim.thermo.util.readwrite.FluidComponentResponse} instead.
 */
@Deprecated
public class FluidComponentResponse {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(FluidComponentResponse.class);
  public String name;
  public HashMap<String, HashMap<String, Value>> properties = new HashMap<String, HashMap<String, Value>>();

  /**
   * Constructor for FluidComponentResponse. Sets name of inputFluid as name.
   *
   * @param inputFluid a {@link neqsim.thermo.system.SystemInterface} object
   */
  public FluidComponentResponse(SystemInterface inputFluid) {
    this(inputFluid.getFluidName(), inputFluid);
  }

  /**
   * Constructor for FluidComponentResponse.
   *
   * @param nameinp name of fluid
   */
  public FluidComponentResponse(String nameinp) {
    this.name = nameinp;
  }

  /**
   * Constructor for FluidComponentResponse.
   *
   * @param fluidname name of fluid
   * @param fluid input fluid
   */
  public FluidComponentResponse(String fluidname, SystemInterface fluid) {
    this(fluidname);
    neqsim.thermo.util.readwrite.FluidComponentResponse response = new neqsim.thermo.util.readwrite.FluidComponentResponse(
        fluidname, fluid);
    name = response.name;
    properties = response.properties;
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
