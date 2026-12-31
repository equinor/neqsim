package neqsim.physicalproperties.interfaceproperties.surfacetension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Checks sourced pure-component parachors against reference surface tensions at a separate saturation temperature.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ParachorDataRegressionTest {
  /**
   * Checks the default SRK interfacial-tension path against CoolProp 8.1.0 at 0.75 of the critical temperature.
   *
   * @param component component database name
   * @param temperatureK saturation temperature in kelvin
   * @param referenceMilliNewtonPerMeter reference surface tension in mN/m
   * @throws IsNaNException if the saturation flash produces an invalid state
   */
  @ParameterizedTest
  @CsvSource({"hydrogen,24.858250,1.149285", "argon,113.015250,6.540738", "oxygen,115.949542,7.030027",
      "CO,99.644921,5.789128", "ethylene,211.762500,9.421243", "propene,273.158252,10.176598",
      "1-butene,314.467635,10.004962", "toluene,443.811809,11.518698"})
  void pureComponentSaturationTensionMatchesReference(String component, double temperatureK,
      double referenceMilliNewtonPerMeter) throws IsNaNException {
    SystemInterface fluid = new SystemSrkEos(temperatureK, 1.0);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    fluid.initProperties();

    assertEquals(2, fluid.getNumberOfPhases(), component);
    double sigma = 1000.0 * fluid.getInterfacialTension(0, 1);
    assertTrue(Double.isFinite(sigma) && sigma > 0.0, component);
    assertEquals(referenceMilliNewtonPerMeter, sigma, 0.15 * referenceMilliNewtonPerMeter, component);
  }
}
