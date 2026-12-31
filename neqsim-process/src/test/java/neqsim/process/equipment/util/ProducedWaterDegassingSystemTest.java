package neqsim.process.equipment.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSoreideWhitson;

/**
 * Regression cases for the produced-water feed and released gas basis in NeqSim-Colab issue 345.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class ProducedWaterDegassingSystemTest {
  /**
   * Build the three-stage screening case at 70 C and 60 bara.
   *
   * @return configured model before selecting a loading basis
   */
  private ProducedWaterDegassingSystem model() {
    ProducedWaterDegassingSystem model = new ProducedWaterDegassingSystem("pw");
    model.setWaterFlowRate(250.0, "m3/hr");
    model.setWaterTemperature(70.0, "C");
    model.setInletPressure(60.0, "bara");
    model.setDegasserPressure(4.0, "bara");
    model.setCFUPressure(1.5, "bara");
    model.setCaissonPressure(1.01325, "bara");
    model.setDissolvedGasComposition(new String[] {"methane", "CO2", "ethane"}, new double[] {0.87, 0.035, 0.095});
    return model;
  }

  /** Compare mol/s from all three gas outlets with the hourly volume on the specified water basis. */
  @Test
  void gasWaterRatioUsesStandardCubicMetresPerHour() {
    ProducedWaterDegassingSystem model = model();
    model.setLabGWR(0.85);
    model.run();
    assertEquals(9673.78, model.getTotalMethaneEmissionRate("kg/hr"), 0.1);
    double molPerSecond = 0.0;
    for (String name : new String[] {"pw_Degasser", "pw_CFU", "pw_Caisson"}) {
      ThreePhaseSeparator separator = (ThreePhaseSeparator) model.getProcessSystem().getUnit(name);
      molPerSecond += separator.getGasOutStream().getFluid().getTotalNumberOfMoles();
    }
    double expected = molPerSecond * 3600.0 * 8.314462618 * 288.15 / 101325.0 / 250.0;
    Map<?, ?> result = (Map<?, ?>) model.getValidationResults().get("GWR");
    assertEquals(expected, (Double) result.get("model_Sm3_Sm3"), expected * 1e-5);
  }

  /** Check salting out and close the gas plus retained-water balance across the train after every rebuild. */
  @Test
  void equilibriumContactReleasesOnlyGasCarriedByTheWater() {
    ProducedWaterDegassingSystem model = model();
    model.setEquilibriumGasContact(1.0);
    double previousMethane = 200.0;
    double previousCO2 = 200.0;
    for (double salinity : new double[] {0.0, 3.5, 10.0, 20.0}) {
      model.setSalinity(salinity, "wt%");
      model.run();
      Stream feed = (Stream) model.getProcessSystem().getUnit("pw_Inlet");
      SystemSoreideWhitson inlet = (SystemSoreideWhitson) feed.getFluid();
      assertEquals(1, inlet.getNumberOfPhases());
      assertTrue(inlet.hasPhaseType("aqueous"));
      assertEquals(250000.0, massRate(inlet, "water"), 1e-5);
      double methane = model.getTotalMethaneEmissionRate("kg/hr");
      double co2 = model.getTotalCO2EmissionRate("kg/hr");
      assertTrue(methane > 0.0 && methane < previousMethane);
      assertTrue(co2 > 0.0 && co2 < previousCO2);
      previousMethane = methane;
      previousCO2 = co2;
      ThreePhaseSeparator last = (ThreePhaseSeparator) model.getProcessSystem().getUnit("pw_Caisson");
      SystemSoreideWhitson water = (SystemSoreideWhitson) last.getWaterOutStream().getFluid();
      assertEquals(inlet.getSalinity(), water.getSalinity(), 1e-8);
      assertEquals(massRate(inlet, "methane"), methane + massRate(water, "methane"), 1e-5);
      assertEquals(massRate(inlet, "CO2"), co2 + massRate(water, "CO2"), 1e-5);
      assertEquals("equilibrium_BN_2026", ((Map<?, ?>) model.toMap().get("processConditions")).get("gasLoading"));
    }
    assertEquals(52.05, previousMethane, 0.1);
  }

  /** Equivalent salinity units and water-rate scaling must preserve the equilibrium composition. */
  @Test
  void pressureAndWaterRateChangesRebuildTheContact() {
    ProducedWaterDegassingSystem model = model();
    model.setEquilibriumGasContact(1.0);
    model.setSalinity(35000.0, "ppm");
    model.run();
    double methane = model.getTotalMethaneEmissionRate("kg/hr");
    assertEquals(138.02, methane, 0.1);
    model.setSalinity(35.0 / (0.965 * 58.44), "molal");
    model.setWaterFlowRate(125000.0, "kg/hr");
    model.run(UUID.randomUUID());
    assertEquals(methane / 2.0, model.getTotalMethaneEmissionRate("kg/hr"), 1e-4);
    model.setInletPressure(30.0, "bara");
    model.run();
    assertTrue(model.getTotalMethaneEmissionRate("kg/hr") < methane / 2.0);
    model.useFixedGasLoading();
    model.run();
    assertEquals(9673.78 / 2.0, model.getTotalMethaneEmissionRate("kg/hr"), 0.1);
  }

  /** Reject invalid specifications or a single-phase contact instead of reverting to the fixed inlet. */
  @Test
  void rejectsInvalidOrUnsaturatedContact() {
    ProducedWaterDegassingSystem model = model();
    assertThrows(IllegalArgumentException.class, () -> model.setEquilibriumGasContact(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> model.setEquilibriumGasContact(0.0));
    model.setEquilibriumGasContact(1e-8);
    assertThrows(IllegalStateException.class, model::run);
    model.setEquilibriumGasContact(1.0);
    assertThrows(IllegalArgumentException.class, () -> model.setSalinity(-1.0, "ppm"));
    assertThrows(IllegalArgumentException.class, () -> model.setSalinity(1.0, "unknown"));
    model.setSalinity(100.0, "wt%");
    assertThrows(IllegalArgumentException.class, model::build);
    model.setSalinity(0.0, "wt%");
    model.setDissolvedGasComposition(new String[] {"methane"}, new double[] {0.8});
    assertThrows(IllegalArgumentException.class, model::build);
    model.setDissolvedGasComposition(new String[] {"water"}, new double[] {1.0});
    assertThrows(IllegalArgumentException.class, model::build);
  }

  /** Flag the reported assumed-loading outlier without changing either calculation. */
  @Test
  void assumedLoadingWarnsWhenMethaneExceedsHandbookScreening() {
    ProducedWaterDegassingSystem model = model();
    model.setWaterFlowRate(4500.0, "m3/hr");
    model.setWaterTemperature(65.0, "C");
    model.setInletPressure(12.0, "bara");
    model.setDegasserPressure(1.8, "bara");
    model.setCFUPressure(1.2, "bara");
    model.setCaissonPressure(1.013, "bara");
    model.setSalinity(45000.0, "ppm");
    model.setDissolvedGasComposition(new String[] {"methane", "ethane", "propane", "CO2"},
        new double[] {0.80, 0.08, 0.04, 0.08});
    model.run();

    assertEquals(159152.9, model.getTotalMethaneEmissionRate("kg/hr"), 0.1);
    Map<String, Object> fixed = model.getValidationResults();
    assertNotNull(fixed);
    assertEquals(5.0, fixed.get("assumedGasLoadingMolPercent"));
    assertFalse(fixed.containsKey("passesRegulatoryCriteria"));
    List<?> warnings = (List<?>) fixed.get("warnings");
    assertEquals(2, warnings.size());
    assertTrue(warnings.get(0).toString().contains("Assumed 5 mol% inlet gas loading"));
    assertTrue(warnings.get(1).toString().contains("1394179.4"));
    assertTrue(warnings.get(1).toString().contains("6063.5"));
    assertTrue(model.getEmissionsReport().contains(warnings.get(1).toString()));
    assertTrue(model.getMethodComparisonReport().contains(warnings.get(1).toString()));
    assertEquals(fixed, model.toMap().get("validation"));

    model.setEquilibriumGasContact(0.05);
    model.run();
    assertEquals(477.9191, model.getTotalMethaneEmissionRate("kg/hr"), 0.1);
    assertFalse(model.getMethodComparisonReport().contains("WARNINGS"));
    assertFalse(model.toMap().containsKey("validation"));

    model.useFixedGasLoading();
    model.run();
    assertEquals(warnings, model.getValidationResults().get("warnings"));
  }

  /**
   * Convert mol/s to kg/hr independently of the emissions calculator.
   *
   * @param fluid inlet or final aqueous stream
   * @param component NeqSim component name
   * @return component mass rate in kg/hr
   */
  private double massRate(SystemInterface fluid, String component) {
    return fluid.getComponent(component).getNumberOfmoles() * fluid.getComponent(component).getMolarMass() * 3600.0;
  }
}
