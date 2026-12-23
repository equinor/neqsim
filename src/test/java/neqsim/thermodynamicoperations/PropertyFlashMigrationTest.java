package neqsim.thermodynamicoperations;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import neqsim.api.ioc.CalculationResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemProperties;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests named propertyFlash columns and their unit conversions.
 *
 * @author ASMF
 * @version 1.0
 */
public class PropertyFlashMigrationTest extends neqsim.NeqSimTest {
  /**
   * Compares a PT sweep with direct flashes and checks common legacy unit conversions.
   */
  @Test
  void propertyFlashMatchesDirectPtFlashAndUnitConversions() {
    double[] pressures = {10.0, 20.0};
    double[] temperatures = {280.0, 300.0};
    SystemInterface baseFluid = new SystemSrkEos(temperatures[0], pressures[0]);
    baseFluid.addComponent("methane", 0.7);
    baseFluid.addComponent("ethane", 0.3);
    baseFluid.setMixingRule("classic");
    baseFluid.init(0);

    SystemInterface sweepFluid = baseFluid.clone();
    ThermodynamicOperations sweepOperations = new ThermodynamicOperations(sweepFluid);
    List<Double> pressureList = Arrays.asList(10.0, 20.0);
    List<Double> temperatureList = Arrays.asList(280.0, 300.0);
    CalculationResult result = sweepOperations.propertyFlash(pressureList, temperatureList, 1, null, null);
    String[] propertyNames = SystemProperties.getPropertyNames();

    SystemInterface pointFluid = baseFluid.clone();
    ThermodynamicOperations pointOperations = new ThermodynamicOperations(pointFluid);
    Assertions.assertEquals(pressures.length, result.fluidProperties.length);
    Assertions.assertEquals(pressures.length, result.calculationError.length);

    for (int point = 0; point < pressures.length; point++) {
      Assertions.assertNull(result.calculationError[point], "Property flash failed at point " + point);
      Assertions.assertEquals(propertyNames.length, result.fluidProperties[point].length);
      pointFluid.setPressure(pressures[point]);
      pointFluid.setTemperature(temperatures[point]);
      pointOperations.TPflash();
      pointFluid.init(2);
      pointFluid.initPhysicalProperties();

      Double[] row = result.fluidProperties[point];
      double molarMassGramsPerMol = pointFluid.getMolarMass() * 1000.0;
      assertEquivalent(pointFluid.getNumberOfPhases(), value(row, propertyNames, "Mix Number of Phases"),
          "phase count");
      assertEquivalent(pointFluid.getPressure("Pa"), value(row, propertyNames, "Mix Pressure [Pa]"), "pressure");
      assertEquivalent(pointFluid.getTemperature("K"), value(row, propertyNames, "Mix Temperature [K]"), "temperature");
      assertEquivalent(pointFluid.getMoleFractionsSum() * 100.0, value(row, propertyNames, "Mix Mole Percent"),
          "mole percent");
      assertEquivalent(1.0 / pointFluid.getDensity("mol/m3"), value(row, propertyNames, "Mix Molar Volume [m3/mol]"),
          "molar volume");
      assertEquivalent(pointFluid.getDensity("kg/m3"), value(row, propertyNames, "Mix Density [kg/m3]"), "density");
      assertEquivalent(pointFluid.getZ(), value(row, propertyNames, "Mix Z Factor"), "compressibility");
      assertEquivalent(molarMassGramsPerMol, value(row, propertyNames, "Mix Molecular Weight [g/mol]"),
          "molecular weight");
      assertEquivalent(pointFluid.getEnthalpy("J/mol"), value(row, propertyNames, "Mix Enthalpy [J/mol]"), "enthalpy");
      assertEquivalent(pointFluid.getEntropy("J/molK"), value(row, propertyNames, "Mix Entropy [J/molK]"), "entropy");
      assertEquivalent(pointFluid.getCp("J/molK"), value(row, propertyNames, "Mix Heat Capacity-Cp [J/molK]"),
          "molar Cp");
      assertEquivalent(pointFluid.getCp("kJ/kgK"),
          value(row, propertyNames, "Mix Heat Capacity-Cp [J/molK]") / molarMassGramsPerMol, "mass-specific Cp");
      assertEquivalent(pointFluid.getCv("J/molK"), value(row, propertyNames, "Mix Heat Capacity-Cv [J/molK]"),
          "molar Cv");
      assertEquivalent(pointFluid.getCv("kJ/kgK"),
          value(row, propertyNames, "Mix Heat Capacity-Cv [J/molK]") / molarMassGramsPerMol, "mass-specific Cv");
      assertEquivalent(pointFluid.getViscosity("kg/msec"),
          value(row, propertyNames, "Mix Viscosity [Pa s] or [kg/(m*s)]"), "viscosity");
      assertEquivalent(pointFluid.getViscosity("cP"),
          value(row, propertyNames, "Mix Viscosity [Pa s] or [kg/(m*s)]") * 1000.0, "viscosity in cP");
      assertEquivalent(pointFluid.getThermalConductivity("W/mK"),
          value(row, propertyNames, "Mix Thermal Conductivity [W/mK]"), "thermal conductivity");
    }
  }

  /**
   * Returns a named value from a propertyFlash row.
   *
   * @param values property values for one calculation point
   * @param propertyNames names aligned with the value columns
   * @param propertyName requested column name
   * @return value at the named column
   */
  private double value(Double[] values, String[] propertyNames, String propertyName) {
    for (int index = 0; index < propertyNames.length; index++) {
      if (propertyNames[index].equals(propertyName)) {
        return values[index];
      }
    }
    return Assertions.fail("Property not found in propertyFlash schema: " + propertyName);
  }

  /**
   * Asserts values agree within a relative tolerance.
   *
   * @param expected expected property value
   * @param actual actual property value
   * @param property property name for assertion diagnostics
   */
  private void assertEquivalent(double expected, double actual, String property) {
    double tolerance = Math.max(1.0e-10, Math.abs(actual) * 1.0e-8);
    Assertions.assertEquals(expected, actual, tolerance, "Mismatch in " + property);
  }
}
