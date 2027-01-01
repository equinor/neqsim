package neqsim.process.measurementdevice;

import java.util.HashMap;
import java.util.Map;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * CombustionEmissionsCalculator class.
 *
 * @author Even Solbraa
 */
public class CombustionEmissionsCalculator extends StreamMeasurementDeviceBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Molar mass of carbon dioxide in kg/mol. */
  private static final double CO2_MOLAR_MASS = 0.0440095;

  /** Component molar masses in kg/mol, keyed by NeqSim component name. */
  private static final Map<String, Double> COMPONENT_MOLAR_MASS = new HashMap<>();

  static {
    // Initialize component molar masses
    COMPONENT_MOLAR_MASS.put("Methane", 0.01604);
    COMPONENT_MOLAR_MASS.put("Ethane", 0.03007);
    COMPONENT_MOLAR_MASS.put("Propane", 0.04410);
    COMPONENT_MOLAR_MASS.put("n-butane", 0.05812);
    COMPONENT_MOLAR_MASS.put("i-butane", 0.05812);
    COMPONENT_MOLAR_MASS.put("n-pentane", 0.07215);
    COMPONENT_MOLAR_MASS.put("i-pentane", 0.07215);
    COMPONENT_MOLAR_MASS.put("hexane", 0.08617);
    COMPONENT_MOLAR_MASS.put("Nitrogen", 0.02802);
    COMPONENT_MOLAR_MASS.put("CO2", 0.04401);
  }

  /**
   * Constructor for CombustionEmissionsCalculator.
   *
   * @param stream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public CombustionEmissionsCalculator(StreamInterface stream) {
    this("EmissionCalculator", stream);
  }

  /**
   * Constructor for CombustionEmissionsCalculator.
   *
   * @param name Name of the emissions calculator
   * @param stream a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public CombustionEmissionsCalculator(String name, StreamInterface stream) {
    super(name, "kg/hr", stream);
  }

  /**
   * @deprecated Composition is read directly from the stream on each measurement.
   */
  @Deprecated
  public void setComponents() {
    // Retained for callers compiled against the original meter.
  }

  /**
   * Total flue-gas CO2 assuming complete oxidation, including CO2 entering with the fuel. Each mole of carbon yields
   * one mole of CO2. Use overall mole fractions so that diluents and any liquid phase are included in the feed mass
   * balance.
   *
   * @param unit mass flow unit such as kg/hr or kg/sec
   * @return CO2 mass flow, or NaN if a present component lacks elemental data
   */
  @Override
  public double getMeasuredValue(String unit) {
    SystemInterface fluid = stream.getFluid();
    double carbonPerMole = 0.0;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getComponent(i);
      if (component.getz() == 0.0) {
        continue;
      }
      if (component.getElements() == null || component.getElements().getElementNames() == null) {
        return Double.NaN;
      }
      carbonPerMole += component.getz() * component.getElements().getNumberOfElements("C");
    }
    return fluid.getFlowRate(unit) * CO2_MOLAR_MASS * carbonPerMole / fluid.getMolarMass();
  }

  /**
   * calculateCO2Emissions.
   *
   * @param composition a {@link java.util.Map} object with mole fractions
   * @param emissionsFactors a {@link java.util.Map} object in kg CO2 per kg of component
   * @return a double
   */
  public static double calculateCO2Emissions(Map<String, Double> composition, Map<String, Double> emissionsFactors) {
    double totalEmissions = 0.0;

    // First, calculate total mass
    double totalMass = 0.0;
    for (Map.Entry<String, Double> entry : composition.entrySet()) {
      String component = entry.getKey();
      double moleFraction = entry.getValue();

      if (COMPONENT_MOLAR_MASS.containsKey(component)) {
        totalMass += moleFraction * COMPONENT_MOLAR_MASS.get(component);
      }
    }

    // Then calculate emissions using mass fractions
    for (Map.Entry<String, Double> entry : composition.entrySet()) {
      String component = entry.getKey();
      double moleFraction = entry.getValue();

      if (COMPONENT_MOLAR_MASS.containsKey(component) && emissionsFactors.containsKey(component)) {
        // Convert mole fraction to mass fraction
        double massFraction = (moleFraction * COMPONENT_MOLAR_MASS.get(component)) / totalMass;
        double emissionsFactor = emissionsFactors.get(component);
        double componentEmissions = massFraction * emissionsFactor;

        totalEmissions += componentEmissions;
      }
    }

    return totalEmissions;
  }
}
