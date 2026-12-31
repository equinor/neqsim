package neqsim.standards.gasquality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Regression for the composition-only ISO 6976 API and explicit compatible units.
 */
class ISO6976CompositionUnitTest {
  private static SystemInterface salesGas() {
    SystemInterface fluid = new SystemSrkEos(288.15, 1.01325);
    fluid.addComponent("methane", 0.92);
    fluid.addComponent("ethane", 0.05);
    fluid.addComponent("propane", 0.02);
    fluid.addComponent("nitrogen", 0.01);
    fluid.setMixingRule(2);
    return fluid;
  }

  private static Standard_ISO6976 standard(SystemInterface fluid, boolean modern, double volumeTemperature,
      String basis) {
    Standard_ISO6976 iso = modern ? new Standard_ISO6976_2016(fluid, volumeTemperature, 15.0, basis)
        : new Standard_ISO6976(fluid, volumeTemperature, 15.0, basis);
    iso.setReferenceState("real");
    iso.calculate();
    return iso;
  }

  @Test
  void bothEditionsCalculateFromUnflashedCompositionWithoutChangingFluid() {
    for (boolean modern : new boolean[] {false, true}) {
      SystemInterface fresh = salesGas();
      double originalZ = fresh.getPhase(0).getComponent(0).getz();
      int phases = fresh.getNumberOfPhases();
      Standard_ISO6976 unflashed = standard(fresh, modern, 15.0, "volume");
      SystemInterface flashed = salesGas();
      new ThermodynamicOperations(flashed).TPflash();
      flashed.initProperties();
      Standard_ISO6976 reference = standard(flashed, modern, 15.0, "volume");
      for (String parameter : new String[] {"SuperiorCalorificValue", "InferiorCalorificValue", "SuperiorWobbeIndex",
          "InferiorWobbeIndex", "RelativeDensity", "DensityIdeal", "DensityReal", "MolarMass"}) {
        assertTrue(unflashed.getValue(parameter) > 0.0, parameter);
        assertEquals(reference.getValue(parameter), unflashed.getValue(parameter), 1e-8, parameter);
      }
      assertEquals(288.15, fresh.getTemperature(), 0.0);
      assertEquals(1.01325, fresh.getPressure(), 0.0);
      assertEquals(originalZ, fresh.getPhase(0).getComponent(0).getz(), 0.0);
      assertEquals(phases, fresh.getNumberOfPhases());
    }
  }

  @Test
  void explicitEnergyUnitsPreserveSelectedReferenceAndLegacyShorthand() {
    for (boolean modern : new boolean[] {false, true}) {
      SystemInterface flashed = salesGas();
      new ThermodynamicOperations(flashed).TPflash();
      Standard_ISO6976 iso = standard(flashed, modern, 15.0, "volume");
      for (String parameter : new String[] {"GCV", "LCV", "WI", "InferiorWobbeIndex"}) {
        double kj = iso.getValue(parameter);
        assertTrue(kj > 0);
        assertEquals(kj, iso.getValue(parameter, "kJ/Sm3"), 1e-8);
        assertEquals(kj / 1000.0, iso.getValue(parameter, "MJ/Sm3"), 1e-8);
        assertEquals(kj * 1000.0, iso.getValue(parameter, "J/Sm3"), 1e-6);
        assertEquals(kj / 3600.0, iso.getValue(parameter, "kWh/Sm³"), 1e-8);
        assertEquals(kj / 3600.0, iso.getValue(parameter, "kWh"), 1e-8);
        assertEquals(kj / 1000.0, iso.getValue(parameter, "MJ/m3"), 1e-8);
        assertThrows(IllegalArgumentException.class, () -> iso.getValue(parameter, "MJ/Nm3"));
        assertThrows(IllegalArgumentException.class, () -> iso.getValue(parameter, "MJ/kg"));
        assertThrows(IllegalArgumentException.class, () -> iso.getValue(parameter, "banana"));
      }
      assertEquals(iso.getValue("RelativeDensity"), iso.getValue("RelativeDensity", "-"), 0.0);
      assertThrows(IllegalArgumentException.class, () -> iso.getValue("RelativeDensity", "MJ/Sm3"));
      assertEquals(iso.getValue("MolarMass") / 1000, iso.getValue("MolarMass", "kg/mol"), 1e-12);
      assertThrows(IllegalArgumentException.class, () -> iso.getValue("MolarMass", "banana"));
      Standard_ISO6976 mass = standard(salesGas(), modern, 15.0, "mass");
      assertEquals(mass.getValue("GCV") / 1000, mass.getValue("GCV", "MJ/kg"), 1e-8);
      Standard_ISO6976 molar = standard(salesGas(), modern, 15.0, "molar");
      assertEquals(molar.getValue("GCV") * 1000, molar.getValue("GCV", "J/mol"), 1e-8);
      Standard_ISO6976 normal = standard(salesGas(), modern, 0.0, "volume");
      assertEquals(normal.getValue("GCV") / 1000, normal.getValue("GCV", "MJ/Nm3"), 1e-8);
      assertThrows(IllegalArgumentException.class, () -> normal.getValue("GCV", "MJ/Sm3"));
    }
  }

  @Test
  void emptyCompositionIsNotAZeroHeatingValueGas() {
    for (boolean modern : new boolean[] {false, true}) {
      assertThrows(IllegalArgumentException.class,
          () -> standard(new SystemSrkEos(288.15, 1.01325), modern, 15.0, "volume"));
    }
  }
}
