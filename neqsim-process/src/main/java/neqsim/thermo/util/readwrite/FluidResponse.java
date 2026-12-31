package neqsim.thermo.util.readwrite;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;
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

    name = inputFluid.getFluidName();

    HashMap<String, Value> newdata = new HashMap<String, Value>();
    newdata.put("temperature",
        new Value(Double.toString(inputFluid.getTemperature(neqsim.util.unit.Units.getSymbol("temperature"))),
            neqsim.util.unit.Units.getSymbol("temperature")));
    newdata.put("pressure",
        new Value(Double.toString(inputFluid.getPressure(neqsim.util.unit.Units.getSymbol("pressure"))),
            neqsim.util.unit.Units.getSymbol("pressure")));
    newdata.put("molar flow",
        new Value(Double.toString(inputFluid.getFlowRate(neqsim.util.unit.Units.getSymbol("molar flow"))),
            neqsim.util.unit.Units.getSymbol("molar flow")));
    newdata.put("mass flow",
        new Value(Double.toString(inputFluid.getFlowRate(neqsim.util.unit.Units.getSymbol("mass flow"))),
            neqsim.util.unit.Units.getSymbol("mass flow")));
    newdata.put("fluid model", new Value(inputFluid.getModelName(), ""));
    MixingRuleTypeInterface mixingRule = inputFluid.getMixingRule();
    if (mixingRule == null && inputFluid.getNumberOfPhases() > 0) {
      mixingRule = inputFluid.getPhase(0).getMixingRuleType();
    }
    if (mixingRule != null) {
      newdata.put("mixing rule", new Value(mixingRule.toString(), ""));
    }
    newdata.put("enthalpy",
        new Value(Double.toString(inputFluid.getEnthalpy(neqsim.util.unit.Units.getSymbol("enthalpy"))),
            neqsim.util.unit.Units.getSymbol("enthalpy")));
    conditions.put("overall", newdata);

    String[] phaseKeys = phaseKeys(inputFluid);
    for (int i = 0; i < inputFluid.getNumberOfPhases(); i++) {
      newdata = new HashMap<String, Value>();
      newdata.put("temperature",
          new Value(
              Double.toString(inputFluid.getPhase(i).getTemperature(neqsim.util.unit.Units.getSymbol("temperature"))),
              neqsim.util.unit.Units.getSymbol("temperature")));
      newdata.put("pressure",
          new Value(Double.toString(inputFluid.getPhase(i).getPressure(neqsim.util.unit.Units.getSymbol("pressure"))),
              neqsim.util.unit.Units.getSymbol("pressure")));
      newdata.put("molar flow",
          new Value(Double.toString(inputFluid.getPhase(i).getFlowRate(neqsim.util.unit.Units.getSymbol("molar flow"))),
              neqsim.util.unit.Units.getSymbol("molar flow")));
      newdata.put("mass flow",
          new Value(Double.toString(inputFluid.getPhase(i).getFlowRate(neqsim.util.unit.Units.getSymbol("mass flow"))),
              neqsim.util.unit.Units.getSymbol("mass flow")));
      newdata.put("fluid model", new Value(inputFluid.getModelName(), ""));
      newdata.put("enthalpy",
          new Value(Double.toString(inputFluid.getPhase(i).getEnthalpy(neqsim.util.unit.Units.getSymbol("enthalpy"))),
              neqsim.util.unit.Units.getSymbol("enthalpy")));
      conditions.put(phaseKeys[i], newdata);
    }

    name = inputFluid.getFluidName();
    newdata = new HashMap<String, Value>();
    for (int i = 0; i < inputFluid.getNumberOfComponents(); i++) {
      newdata.put(inputFluid.getComponent(i).getComponentName(),
          new Value(Double.toString(inputFluid.getComponent(i).getz()), "mole fraction"));
    }
    composition.put("overall", newdata);
    for (int j = 0; j < inputFluid.getNumberOfPhases(); j++) {
      newdata = new HashMap<String, Value>();
      HashMap<String, Value> newdata2 = new HashMap<String, Value>();
      for (int i = 0; i < inputFluid.getNumberOfComponents(); i++) {
        newdata2.put(inputFluid.getPhase(j).getComponent(i).getComponentName(),
            new Value(Double.toString(inputFluid.getPhase(j).getComponent(i).getx()), "mole fraction"));
        newdata.put(inputFluid.getPhase(j).getComponent(i).getComponentName(),
            new Value(Double.toString(inputFluid.getPhase(j).getWtFrac(i)), "weight fraction"));
      }
      composition.put(phaseKeys[j], newdata2);
      composition.put(phaseKeys[j] + "_wt", newdata);
    }

    newdata = new HashMap<String, Value>();

    newdata.put("density",
        new Value(Double.toString(inputFluid.getDensity(neqsim.util.unit.Units.getSymbol("density"))),
            neqsim.util.unit.Units.getSymbol("density")));

    newdata.put("molar mass",
        new Value(Double.toString(inputFluid.getMolarMass(neqsim.util.unit.Units.getSymbol("Molar Mass"))),
            neqsim.util.unit.Units.getSymbol("Molar Mass")));

    newdata.put("flow rate",
        new Value(Double.toString(inputFluid.getFlowRate(neqsim.util.unit.Units.getSymbol("volume flow"))),
            neqsim.util.unit.Units.getSymbol("volume flow")));
    properties.put("overall", newdata);
    for (int i = 0; i < inputFluid.getNumberOfPhases(); i++) {
      newdata = new HashMap<String, Value>();
      newdata.put("density",
          new Value(Double.toString(inputFluid.getPhase(i).getDensity(neqsim.util.unit.Units.getSymbol("density"))),
              neqsim.util.unit.Units.getSymbol("density")));
      newdata.put("molar mass",
          new Value(
              Double.toString(inputFluid.getPhase(i).getMolarMass(neqsim.util.unit.Units.getSymbol("Molar Mass"))),
              neqsim.util.unit.Units.getSymbol("Molar Mass")));

      newdata.put("flow rate",
          new Value(
              Double.toString(inputFluid.getPhase(i).getFlowRate(neqsim.util.unit.Units.getSymbol("volume flow"))),
              neqsim.util.unit.Units.getSymbol("volume flow")));
      newdata.put("viscosity", new Value(Double.toString(inputFluid.getPhase(i).getViscosity("kg/msec")), "kg/msec"));
      newdata.put("thermalConductivity",
          new Value(Double.toString(inputFluid.getPhase(i).getThermalConductivity("W/mK")), "W/mK"));
      newdata.put("Cp", new Value(Double.toString(inputFluid.getPhase(i).getCp("J/kgK")), "J/kgK"));
      newdata.put("Cv", new Value(Double.toString(inputFluid.getPhase(i).getCv("J/kgK")), "J/kgK"));
      newdata.put("compressibilityFactor", new Value(Double.toString(inputFluid.getPhase(i).getZ()), "-"));
      newdata.put("speedOfSound", new Value(Double.toString(inputFluid.getPhase(i).getSoundSpeed("m/s")), "m/s"));
      newdata.put("entropy", new Value(Double.toString(inputFluid.getPhase(i).getEntropy("J/molK")), "J/molK"));
      properties.put(phaseKeys[i], newdata);
    }
  }

  /**
   * Gives each phase its own key in the tables of this response.
   *
   * <p>
   * The key is the phase type name, for example {@code gas}. Two liquids can have the same type, for example the
   * CO2-rich and the oil-rich liquid of a cold CO2 mixture. The second one then gets its phase index as well, as in
   * {@code oil[2]}, so that it does not overwrite the first one.
   * </p>
   *
   * @param fluid fluid after a flash
   * @return one unique key per phase, in phase order
   */
  private static String[] phaseKeys(SystemInterface fluid) {
    String[] keys = new String[fluid.getNumberOfPhases()];
    Set<String> used = new HashSet<String>();
    for (int i = 0; i < keys.length; i++) {
      String typeName = fluid.getPhase(i).getPhaseTypeName();
      keys[i] = used.add(typeName) ? typeName : typeName + "[" + i + "]";
    }
    return keys;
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
