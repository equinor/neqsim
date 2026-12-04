package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Field;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for formation-volume-factor aware rates in {@link MultiCompartmentReservoir}.
 *
 * @author ESOL
 * @version 1.0
 */
public class MultiCompartmentReservoirFvfTest {
  private static final double PORE_VOLUME = 1.0e8;
  private static final double P_INIT = 880.0;

  /**
   * Creates a volatile-oil SRK fluid.
   *
   * @return fluid with mixing rule set
   */
  private static SystemInterface createOil() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 100.0, P_INIT);
    fluid.addComponent("methane", 0.45);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.06);
    fluid.addComponent("n-butane", 0.04);
    fluid.addComponent("nC10", 0.37);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Creates a lean injection gas.
   *
   * @return gas with mixing rule set
   */
  private static SystemInterface createGas() {
    SystemInterface gas = new SystemSrkEos(273.15 + 40.0, 100.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.03);
    gas.setMixingRule("classic");
    return gas;
  }

  /**
   * Creates a single-compartment reservoir.
   *
   * @return reservoir
   */
  private static MultiCompartmentReservoir createReservoir() {
    MultiCompartmentReservoir res = new MultiCompartmentReservoir("Field");
    res.addCompartment("Main", createOil(), PORE_VOLUME, P_INIT);
    res.setCompressibility("Main", 1.0e-4);
    return res;
  }

  /** Legacy rates are used as reservoir volume, unchanged. */
  @Test
  void testLegacyBehaviourUnchanged() {
    MultiCompartmentReservoir res = createReservoir();
    res.addProductionRate("P1", "Main", 3000.0);
    res.addInjectionRate("I1", "Main", 1000.0);
    res.runTimeStep(86400.0);
    double expected = P_INIT + (1000.0 - 3000.0) / (PORE_VOLUME * 1.0e-4);
    assertEquals(expected, res.getCompartmentPressure("Main", "bara"), 1e-12);
    assertEquals(3000.0, res.getVoidageRate("Main", "rm3/day"), 1e-12);
    assertEquals(1000.0 / 3000.0, res.getVoidageReplacementRatio("Main"), 1e-12);
  }

  /** Oil produced as stock-tank volume depletes the reservoir faster by Bo. */
  @Test
  void testOilProductionScaledByBo() {
    MultiCompartmentReservoir legacy = createReservoir();
    legacy.addProductionRate("P1", "Main", 3000.0);
    legacy.runTimeStep(86400.0);
    double dpLegacy = P_INIT - legacy.getCompartmentPressure("Main", "bara");

    MultiCompartmentReservoir phase = createReservoir();
    phase.addProductionRate("P1", "Main", 3000.0, "oil");
    double bo = phase.getFormationVolumeFactor("Main", "oil");
    phase.runTimeStep(86400.0);
    double dpPhase = P_INIT - phase.getCompartmentPressure("Main", "bara");

    assertTrue(bo > 1.3 && bo < 3.5, "Bo of volatile oil out of range: " + bo);
    assertEquals(bo, dpPhase / dpLegacy, 1e-9);
    assertEquals(3000.0 * bo, phase.getVoidageRate("Main", "rm3/day"), 1e-6);
  }

  /** Gas injected at high pressure adds only Bg reservoir volume per standard volume. */
  @Test
  void testGasInjectionScaledByBg() {
    MultiCompartmentReservoir res = createReservoir();
    double rate = 1.0e6;
    res.addInjectionRate("GI1", "Main", rate, "gas");
    double bg = res.getFormationVolumeFactor("Main", "gas");
    res.runTimeStep(86400.0);
    double dp = res.getCompartmentPressure("Main", "bara") - P_INIT;

    assertTrue(bg > 1.0e-3 && bg < 1.0e-2, "Bg at 880 bara out of range: " + bg);
    assertEquals(rate * bg / (PORE_VOLUME * 1.0e-4), dp, 1e-9);

    MultiCompartmentReservoir withFluid = createReservoir();
    withFluid.addInjectionRate("GI1", "Main", rate, createGas());
    withFluid.runTimeStep(86400.0);
    double bgInj = withFluid.getInjectionReservoirRate("Main", "rm3/day") / rate;
    assertTrue(bgInj > 1.0e-3 && bgInj < 1.0e-2, "Injection-gas Bg out of range: " + bgInj);
  }

  /** Injection reservoir volume equal to production reservoir volume gives VRR = 1 and no pressure change. */
  @Test
  void testVoidageReplacementRatio() {
    MultiCompartmentReservoir res = createReservoir();
    double oilRate = 3000.0;
    double bo = res.getFormationVolumeFactor("Main", "oil");
    double bg = res.getFormationVolumeFactor("Main", "gas");
    res.addProductionRate("P1", "Main", oilRate, "oil");
    res.addInjectionRate("GI1", "Main", oilRate * bo / bg, "gas");
    res.runTimeStep(86400.0);
    assertEquals(1.0, res.getVoidageReplacementRatio("Main"), 1e-9);
    assertEquals(P_INIT, res.getCompartmentPressure("Main", "bara"), 1e-9);
  }

  /** Fixed factors override the flash, and water defaults to Bw = 1. */
  @Test
  void testFixedFactorsAndValidation() {
    MultiCompartmentReservoir res = createReservoir();
    assertEquals(1.0, res.getFormationVolumeFactor("Main", "water"), 0.0);
    res.setFormationVolumeFactor("Main", "oil", 1.8);
    res.setFormationVolumeFactor("Main", "water", 1.02);
    res.addProductionRate("P1", "Main", 1000.0, "oil");
    res.addProductionRate("P1", "Main", 500.0, "water");
    res.addInjectionRate("WI-1", "Main", 300.0, "water");
    res.runTimeStep(86400.0);
    assertEquals(1000.0 * 1.8 + 500.0 * 1.02, res.getVoidageRate("Main", "rm3/day"), 1e-9);
    assertEquals(300.0 * 1.02, res.getInjectionReservoirRate("Main", "rm3/day"), 1e-9);
    assertThrows(IllegalArgumentException.class, () -> res.addProductionRate("P1", "Main", 1.0, "condensate"));
    assertThrows(IllegalArgumentException.class, () -> res.setFormationVolumeFactor("Main", "oil", -1.0));
    assertThrows(IllegalArgumentException.class,
        () -> res.setFormationVolumeFactor("Main", "oil", Double.POSITIVE_INFINITY));
    assertEquals(1.8, res.getFormationVolumeFactor("Main", "oil"), 0.0);
    assertThrows(IllegalArgumentException.class, () -> res.setFvfPressureBand(Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class, () -> res.setFvfPressureBand(Double.NaN));
    res.setFormationVolumeFactor("Main", "water", Double.NaN);
    assertEquals(1.0, res.getFormationVolumeFactor("Main", "water"), 0.0);
  }

  /**
   * Verify the defaults read from streams with the null and zero field values of a pre-FVF reservoir.
   *
   * @throws Exception if reflection or serialization fails
   */
  @Test
  void testLegacySerializationDefaults() throws Exception {
    MultiCompartmentReservoir res = createReservoir();
    res.addProductionRate("P1", "Main", 3000.0);
    res.addInjectionRate("I1", "Main", 1000.0);
    Field compartmentsField = MultiCompartmentReservoir.class.getDeclaredField("compartments");
    compartmentsField.setAccessible(true);
    MultiCompartmentReservoir.Compartment compartment = (MultiCompartmentReservoir.Compartment) ((List<?>) compartmentsField
        .get(res)).get(0);
    // Reproduce defaultReadObject values for fields absent from pre-FVF streams.
    compartment.phaseProductionRates = null;
    compartment.phaseInjectionRates = null;
    compartment.fluidInjectionRates = null;
    compartment.fixedFormationVolumeFactors = null;
    compartment.waterFormationVolumeFactor = 0.0;
    compartment.fvfCache = null;
    Field bandField = MultiCompartmentReservoir.class.getDeclaredField("fvfPressureBand");
    bandField.setAccessible(true);
    bandField.setDouble(res, 0.0);

    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(res);
    }
    MultiCompartmentReservoir restored;
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      restored = (MultiCompartmentReservoir) in.readObject();
    }
    assertEquals(1.0, bandField.getDouble(restored), 0.0);
    MultiCompartmentReservoir.Compartment restoredCompartment = (MultiCompartmentReservoir.Compartment) ((List<?>) compartmentsField
        .get(restored)).get(0);
    assertArrayEquals(new double[3], restoredCompartment.phaseProductionRates, 0.0);
    assertArrayEquals(new double[3], restoredCompartment.phaseInjectionRates, 0.0);
    assertTrue(restoredCompartment.fluidInjectionRates.isEmpty());
    assertTrue(restoredCompartment.fvfCache.isEmpty());
    assertTrue(Double.isNaN(restoredCompartment.fixedFormationVolumeFactors[0]));
    assertEquals(1.0, restored.getFormationVolumeFactor("Main", "water"), 0.0);
    restored.runTimeStep(86400.0);
    assertEquals(P_INIT + (1000.0 - 3000.0) / (PORE_VOLUME * 1.0e-4), restored.getCompartmentPressure("Main", "bara"),
        1e-12);
  }

  /** Documentation example in docs/process/out_of_zone_injection.md. */
  @Test
  void testDocExample() {
    SystemInterface oil = createOil();
    SystemInterface injectionGas = createGas();

    MultiCompartmentReservoir reservoir = new MultiCompartmentReservoir("Volatile oil field");
    reservoir.addCompartment("North", oil, 1.0e8, 880.0);
    reservoir.addCompartment("South", oil.clone(), 8.0e7, 875.0);
    reservoir.setTransmissibility("North", "South", 50.0);

    reservoir.addProductionRate("P-1", "North", 4000.0, "oil"); // Sm3/day stock-tank oil
    reservoir.addInjectionRate("GI-1", "South", 1.5e6, injectionGas); // Sm3/day injection gas
    reservoir.setFormationVolumeFactor("North", "water", 1.03); // fixed Bw

    for (int day = 0; day < 30; day++) {
      reservoir.runTimeStep(86400.0);
    }
    double voidage = reservoir.getVoidageRate("North", "rm3/day");
    double vrrSouth = reservoir.getVoidageReplacementRatio("South"); // NaN: no production in South
    double bo = reservoir.getFormationVolumeFactor("North", "oil");

    assertTrue(voidage > 4000.0);
    assertTrue(Double.isNaN(vrrSouth));
    assertTrue(bo > 1.0);
    assertTrue(reservoir.getCompartmentPressure("North", "bara") < 880.0);
  }
}
