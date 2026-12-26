package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Test class for CompressorMechanicalLosses.
 *
 * <p>
 * Tests seal gas consumption, bearing losses and lube oil demand against hand calculations and published values.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class CompressorMechanicalLossesTest {
  private CompressorMechanicalLosses losses;

  @BeforeEach
  void setUp() {
    losses = new CompressorMechanicalLosses(100.0); // 100mm shaft
    losses.setOperatingConditions(50.0, 150.0, 10000.0, 18.0, 0.95);
  }

  // ============================================================================
  // Basic Construction Tests
  // ============================================================================

  @Nested
  @DisplayName("Construction Tests")
  class ConstructionTests {
    @Test
    @DisplayName("Default constructor sets reasonable defaults")
    void testDefaultConstructor() {
      CompressorMechanicalLosses defaultLosses = new CompressorMechanicalLosses();
      assertEquals(100.0, defaultLosses.getShaftDiameter(), 0.1);
      assertEquals(CompressorMechanicalLosses.SealType.DRY_GAS_TANDEM, defaultLosses.getSealType());
      assertEquals(CompressorMechanicalLosses.BearingType.TILTING_PAD, defaultLosses.getBearingType());
    }

    @Test
    @DisplayName("Constructor with shaft diameter sets value correctly")
    void testConstructorWithShaftDiameter() {
      CompressorMechanicalLosses customLosses = new CompressorMechanicalLosses(150.0);
      assertEquals(150.0, customLosses.getShaftDiameter(), 0.1);
    }
  }

  // ============================================================================
  // Dry Gas Seal Tests
  // ============================================================================

  @Nested
  @DisplayName("Dry Gas Seal Tests")
  class DryGasSealTests {
    @Test
    @DisplayName("Primary seal leakage is within typical range")
    void testPrimarySealLeakageRange() {
      double leakage = losses.calculatePrimarySealLeakage();
      // Typical range: 0.6-10 Nm³/hr total for 2 seals
      assertTrue(leakage > 0.5, "Primary seal leakage too low: " + leakage);
      assertTrue(leakage < 15.0, "Primary seal leakage too high: " + leakage);
    }

    @Test
    @DisplayName("Secondary seal leakage is fraction of primary")
    void testSecondarySealLeakage() {
      double primary = losses.calculatePrimarySealLeakage();
      double secondary = losses.calculateSecondarySealLeakage();
      assertTrue(secondary < primary, "Secondary should be less than primary");
      assertTrue(secondary > 0.0, "Secondary leakage should be positive for tandem seal");
    }

    @Test
    @DisplayName("Buffer gas flow is within typical range")
    void testBufferGasFlowRange() {
      double bufferFlow = losses.calculateBufferGasFlow();
      // Typical range: 4-20 Nm³/hr total for 2 seals
      assertTrue(bufferFlow >= 4.0, "Buffer gas flow too low: " + bufferFlow);
      assertTrue(bufferFlow <= 25.0, "Buffer gas flow too high: " + bufferFlow);
    }

    @Test
    @DisplayName("Separation gas flow is within typical range")
    void testSeparationGasFlowRange() {
      double sepFlow = losses.calculateSeparationGasFlow();
      // Typical range: 2-10 Nm³/hr total for 2 seals
      assertTrue(sepFlow >= 2.0, "Separation gas flow too low: " + sepFlow);
      assertTrue(sepFlow <= 15.0, "Separation gas flow too high: " + sepFlow);
    }

    @Test
    @DisplayName("Total seal gas consumption sums all components")
    void testTotalSealGasConsumption() {
      double total = losses.getTotalSealGasConsumption();
      double primary = losses.calculatePrimarySealLeakage();
      double secondary = losses.calculateSecondarySealLeakage();
      double buffer = losses.calculateBufferGasFlow();

      assertEquals(primary + secondary + buffer, total, 0.01, "Total should equal sum of components");
    }

    @Test
    @DisplayName("Single seal has higher leakage than tandem")
    void testSingleSealHigherLeakage() {
      losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_TANDEM);
      double tandemLeakage = losses.calculatePrimarySealLeakage();

      losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_SINGLE);
      double singleLeakage = losses.calculatePrimarySealLeakage();

      assertTrue(singleLeakage > tandemLeakage, "Single seal should have higher leakage than tandem");
    }

    @Test
    @DisplayName("Labyrinth seal has much higher leakage")
    void testLabyrinthSealHighLeakage() {
      losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_TANDEM);
      double dgsLeakage = losses.calculatePrimarySealLeakage();

      losses.setSealType(CompressorMechanicalLosses.SealType.LABYRINTH);
      double labyrinthLeakage = losses.calculatePrimarySealLeakage();

      assertTrue(labyrinthLeakage > dgsLeakage * 2, "Labyrinth should have much higher leakage");
    }

    @Test
    @DisplayName("Required seal gas supply pressure follows the pressure at the seal")
    void testSealGasSupplyPressure() {
      assertEquals(52.0, losses.getRequiredSealGasSupplyPressure(), 1.0e-9);
      losses.setSealCavityPressure(60.0);
      assertEquals(62.0, losses.getRequiredSealGasSupplyPressure(), 1.0e-9);
    }

    @Test
    @DisplayName("Leakage matches the two published values for air (Pennink, 1985)")
    void testPublishedLeakage() {
      double normalCubicMetrePerHourPerScfm = 1.607;
      // 4 inch shaft and 600 psi: 1.5 scfm. 2 inch shaft and 200 psi: 0.2 scfm. Air at ambient temperature.
      assertEquals(1.5 * normalCubicMetrePerHourPerScfm, airLeakagePerSeal(101.6, 41.37), 0.05);
      assertEquals(0.2 * normalCubicMetrePerHourPerScfm, airLeakagePerSeal(50.8, 13.79), 0.01);
    }

    /**
     * Calculate the leakage of one tandem seal with ambient air.
     *
     * @param shaftDiameterMm shaft diameter in mm
     * @param differentialPressure pressure difference in bar
     * @return leakage in Nm3/hr
     */
    private double airLeakagePerSeal(double shaftDiameterMm, double differentialPressure) {
      CompressorMechanicalLosses airSeal = new CompressorMechanicalLosses(shaftDiameterMm);
      airSeal.setNumberOfSeals(1);
      airSeal.setSealGasViscosity(0.0185);
      airSeal.setSealGasSupplyTemperature(20.85);
      airSeal.setOperatingConditions(1.01325 + differentialPressure, 100.0, 10000.0, 28.97, 1.0);
      return airSeal.calculatePrimarySealLeakage();
    }

    @Test
    @DisplayName("Leakage depends on suction pressure, not on discharge or supply pressure")
    void testLeakageFollowsSuctionPressure() {
      losses.setOperatingConditions(70.0, 200.0, 8000.0, 18.0, 0.9);
      double highDischarge = losses.calculatePrimarySealLeakage();
      losses.setOperatingConditions(70.0, 75.0, 8000.0, 18.0, 0.9);
      losses.setSealGasSupplyPressure(72.0);
      assertEquals(highDischarge, losses.calculatePrimarySealLeakage(), 1.0e-12);
      losses.setOperatingConditions(35.0, 75.0, 8000.0, 18.0, 0.9);
      assertTrue(losses.calculatePrimarySealLeakage() < 0.6 * highDischarge);
    }

    @Test
    @DisplayName("Seal and vent pressure can be set, and no pressure difference gives no leakage and a warning")
    void testSealAndVentPressure() {
      double defaultLeakage = losses.calculatePrimarySealLeakage();
      losses.setPrimaryVentPressure(5.0);
      assertTrue(losses.calculatePrimarySealLeakage() < defaultLeakage);
      losses.setSealCavityPressure(4.0);
      assertEquals(0.0, losses.calculatePrimarySealLeakage(), 0.0);
      assertEquals(0.0, losses.calculateSecondarySealLeakage(), 0.0);
      assertTrue(losses.getWarnings().toString().contains("vent pressure"));
    }

    @Test
    @DisplayName("Secondary leakage does not need a call for the primary leakage first")
    void testSecondaryLeakageIndependentOfCallOrder() {
      double secondary = losses.calculateSecondarySealLeakage();
      assertEquals(0.2 * losses.calculatePrimarySealLeakage(), secondary, 1.0e-12);
    }
  }

  // ============================================================================
  // Bearing Loss Tests
  // ============================================================================

  @Nested
  @DisplayName("Bearing Loss Tests")
  class BearingLossTests {
    @Test
    @DisplayName("Bearing loss of four shafts matches a hand calculation with Petroff's formula")
    void testBearingLossHandValues() {
      // Shaft diameter [mm], speed [rpm], expected total loss [kW] of two radial and one thrust bearing
      double[][] cases = {{60.0, 15000.0, 14.1}, {100.0, 11000.0, 35.2}, {150.0, 9000.0, 79.5}, {200.0, 8000.0, 148.9}};
      for (double[] item : cases) {
        CompressorMechanicalLosses machine = new CompressorMechanicalLosses(item[0]);
        machine.setOperatingConditions(40.0, 120.0, item[1], 18.0, 0.9);
        assertEquals(item[2], machine.getTotalBearingLoss(), 0.01 * item[2]);
        assertTrue(machine.getWarnings().isEmpty(), machine.getWarnings().toString());
      }
    }

    @Test
    @DisplayName("Radial bearing loss is near published calculations with the real geometry")
    void testPublishedBearingLoss() {
      // Miba catalogue example, DIN 31657: 5 x 52 degrees, ISO VG 32, 45 °C in and 66 °C out, 12.3 kW.
      assertEquals(12.3, radialLoss(59.86, 56.0, 0.0665, 15.0, 28650.0), 0.2 * 12.3);
      // Brockwell et al. 1992: 5 x 56 degrees, ISO VG 32, 49 °C in, 13.24 kW.
      assertEquals(13.24, radialLoss(98.0, 37.9, 0.076, 15.0, 16500.0), 0.2 * 13.24);
    }

    /**
     * Calculate the loss of one tilting pad bearing.
     *
     * @param shaftDiameterMm shaft diameter in mm
     * @param lengthMm bearing length in mm
     * @param clearanceMm radial clearance in mm
     * @param viscosityCp oil viscosity in cP
     * @param speedRpm speed in rpm
     * @return loss in kW
     */
    private double radialLoss(double shaftDiameterMm, double lengthMm, double clearanceMm, double viscosityCp,
        double speedRpm) {
      CompressorMechanicalLosses bearing = new CompressorMechanicalLosses(shaftDiameterMm);
      bearing.setNumberOfRadialBearings(1);
      bearing.setBearingLength(lengthMm);
      bearing.setBearingRadialClearance(clearanceMm);
      bearing.setLubeOilViscosity(viscosityCp);
      bearing.setOperatingConditions(10.0, 20.0, speedRpm, 18.0, 0.95);
      return bearing.calculateRadialBearingLoss();
    }

    @Test
    @DisplayName("Input outside the valid range gives a warning, not a limited result")
    void testBearingWarnings() {
      losses.setOperatingConditions(50.0, 150.0, 25000.0, 18.0, 0.95);
      assertTrue(losses.getWarnings().toString().contains("surface speed"));
      losses.setOperatingConditions(50.0, 150.0, 15000.0, 18.0, 0.95);
      losses.setLubeOilViscosity(3.0);
      assertTrue(losses.getWarnings().toString().contains("not laminar"));
      losses.setShaftDiameter(Double.NaN);
      assertTrue(losses.getWarnings().toString().contains("not valid"));
    }

    @Test
    @DisplayName("A shaft at standstill has no bearing loss")
    void testStandstill() {
      losses.setOperatingConditions(50.0, 50.0, 0.0, 18.0, 0.95);
      assertEquals(0.0, losses.getTotalBearingLoss(), 0.0);
    }

    @Test
    @DisplayName("Setters refuse values that are not positive")
    void testInvalidBearingInput() {
      assertThrows(IllegalArgumentException.class, () -> losses.setLubeOilViscosity(0.0));
      assertThrows(IllegalArgumentException.class, () -> losses.setBearingLength(-1.0));
      assertThrows(IllegalArgumentException.class, () -> losses.setBearingRadialClearance(Double.NaN));
      assertThrows(IllegalArgumentException.class, () -> losses.setPrimaryVentPressure(Double.POSITIVE_INFINITY));
    }

    @Test
    @DisplayName("Total bearing loss sums radial and thrust")
    void testTotalBearingLoss() {
      double total = losses.getTotalBearingLoss();
      double radial = losses.calculateRadialBearingLoss();
      double thrust = losses.calculateThrustBearingLoss();

      assertEquals(radial + thrust, total, 0.01);
    }

    @Test
    @DisplayName("Magnetic bearings have lower losses than tilting pad")
    void testMagneticBearingLowLoss() {
      losses.setBearingType(CompressorMechanicalLosses.BearingType.TILTING_PAD);
      double tiltingPadLoss = losses.getTotalBearingLoss();

      losses.setBearingType(CompressorMechanicalLosses.BearingType.MAGNETIC_ACTIVE);
      double magneticLoss = losses.getTotalBearingLoss();

      assertTrue(magneticLoss < 0.2 * tiltingPadLoss, "Magnetic bearings should have clearly lower losses");
      assertEquals(0.0, losses.calculateLubeOilFlowRate(), 0.0);
      assertEquals(0.0, losses.calculateLubeOilCoolerDuty(), 0.0);
    }

    @Test
    @DisplayName("Bearing loss increases with the square of the speed")
    void testBearingLossIncreasesWithSpeed() {
      losses.setOperatingConditions(50.0, 150.0, 5000.0, 18.0, 0.95);
      double lowSpeedLoss = losses.getTotalBearingLoss();
      losses.setOperatingConditions(50.0, 150.0, 10000.0, 18.0, 0.95);
      assertEquals(4.0 * lowSpeedLoss, losses.getTotalBearingLoss(), 1.0e-9);
    }
  }

  // ============================================================================
  // Lube Oil System Tests
  // ============================================================================

  @Nested
  @DisplayName("Lube Oil System Tests")
  class LubeOilSystemTests {
    @Test
    @DisplayName("Lube oil removes the bearing loss with the given temperature rise")
    void testLubeOilFlowRate() {
      losses.setShaftDiameter(200.0);
      losses.setOperatingConditions(50.0, 150.0, 8000.0, 18.0, 0.95);
      double massFlow = losses.calculateLubeOilFlowRate() / 60000.0 * 860.0; // kg/s
      assertEquals(losses.getTotalBearingLoss(), massFlow * 2.0 * 15.0, 1.0e-9);
      assertTrue(losses.calculateLubeOilFlowRate() > 200.0, "The flow must not be limited to a typical range");
    }

    @Test
    @DisplayName("No oil temperature rise gives no oil flow result and a warning")
    void testLubeOilWithoutTemperatureRise() {
      losses.setLubeOilOutletTemp(losses.getLubeOilInletTemp());
      assertTrue(Double.isNaN(losses.calculateLubeOilFlowRate()));
      assertTrue(losses.getWarnings().toString().contains("outlet temperature"));
    }

    @Test
    @DisplayName("Lube oil cooler duty matches bearing losses")
    void testLubeOilCoolerDuty() {
      double coolerDuty = losses.calculateLubeOilCoolerDuty();
      double bearingLoss = losses.getTotalBearingLoss();

      // Cooler duty should be slightly higher than bearing loss (margin)
      assertTrue(coolerDuty >= bearingLoss, "Cooler duty must handle all bearing losses");
      assertTrue(coolerDuty <= bearingLoss * 1.2, "Cooler margin should be reasonable");
    }

    @Test
    @DisplayName("Temperature setters work correctly")
    void testTemperatureSetters() {
      losses.setLubeOilInletTemp(35.0);
      losses.setLubeOilOutletTemp(50.0);
      assertEquals(35.0, losses.getLubeOilInletTemp(), 0.1);
      assertEquals(50.0, losses.getLubeOilOutletTemp(), 0.1);
    }
  }

  // ============================================================================
  // Mechanical Efficiency Tests
  // ============================================================================

  @Nested
  @DisplayName("Mechanical Efficiency Tests")
  class MechanicalEfficiencyTests {
    @Test
    @DisplayName("Mechanical efficiency is in realistic range")
    void testMechanicalEfficiencyRange() {
      double efficiency = losses.getMechanicalEfficiency(5000.0);
      assertEquals(1.0 - losses.getTotalBearingLoss() / 5000.0, efficiency, 1.0e-12);
      assertTrue(efficiency > 0.99 && efficiency < 0.995, "Unexpected mechanical efficiency: " + efficiency);
      assertEquals(0.0, losses.getMechanicalEfficiency(1.0), 0.0);
    }

    @Test
    @DisplayName("Higher power gives higher mechanical efficiency")
    void testEfficiencyIncreasesWithPower() {
      double lowPowerEfficiency = losses.getMechanicalEfficiency(100.0);
      double highPowerEfficiency = losses.getMechanicalEfficiency(5000.0);

      assertTrue(highPowerEfficiency > lowPowerEfficiency, "Higher power should give higher mechanical efficiency");
    }

    @Test
    @DisplayName("Zero power returns default efficiency")
    void testZeroPowerEfficiency() {
      double efficiency = losses.getMechanicalEfficiency(0.0);
      assertEquals(0.98, efficiency, 0.001);
    }
  }

  // ============================================================================
  // Integration with Compressor Tests
  // ============================================================================

  @Nested
  @DisplayName("Integration with Compressor")
  class CompressorIntegrationTests {
    @Test
    @DisplayName("Compressor can initialize mechanical losses")
    void testCompressorInitMechanicalLosses() {
      SystemInterface gas = new SystemSrkEos(298.0, 50.0);
      gas.addComponent("methane", 0.8);
      gas.addComponent("ethane", 0.2);
      gas.setMixingRule("classic");

      Stream inlet = new Stream("inlet", gas);
      inlet.setFlowRate(1000.0, "kg/hr");
      inlet.run();

      Compressor compressor = new Compressor("testComp", inlet);
      compressor.setOutletPressure(100.0);
      compressor.setPolytropicEfficiency(0.75);
      compressor.setSpeed(10000);
      compressor.run();

      CompressorMechanicalLosses mechLosses = compressor.initMechanicalLosses(120.0);
      assertNotNull(mechLosses);
      assertEquals(120.0, mechLosses.getShaftDiameter(), 0.1);
    }

    @Test
    @DisplayName("Compressor updates mechanical losses from operating conditions")
    void testCompressorUpdateMechanicalLosses() {
      SystemInterface gas = new SystemSrkEos(298.0, 50.0);
      gas.addComponent("methane", 0.9);
      gas.addComponent("ethane", 0.1);
      gas.setMixingRule("classic");

      Stream inlet = new Stream("inlet", gas);
      inlet.setFlowRate(50000.0, "kg/hr");
      inlet.run();

      Compressor compressor = new Compressor("testComp", inlet);
      compressor.setOutletPressure(120.0);
      compressor.setPolytropicEfficiency(0.78);
      compressor.setSpeed(12000);
      compressor.run();

      compressor.initMechanicalLosses(100.0);
      double sealGas = compressor.getSealGasConsumption();
      double bearingLoss = compressor.getBearingLoss();
      double mechEfficiency = compressor.getMechanicalEfficiency();

      assertTrue(sealGas > 0, "Seal gas consumption should be positive");
      assertTrue(bearingLoss > 0, "Bearing loss should be positive");
      assertTrue(mechEfficiency > 0.9, "Mechanical efficiency should be high");
      assertTrue(mechEfficiency < 1.0, "Mechanical efficiency should be < 1");
    }

    @Test
    @DisplayName("The example in docs/process/equipment/compressors.md gives the documented numbers")
    void testDocumentationExample() {
      SystemInterface gas = new SystemSrkEos(298.0, 50.0);
      gas.addComponent("methane", 0.9);
      gas.addComponent("ethane", 0.1);
      gas.setMixingRule("classic");
      Stream inlet = new Stream("inlet", gas);
      inlet.setFlowRate(100000.0, "kg/hr");
      inlet.run();
      Compressor comp = new Compressor("HP Compressor", inlet);
      comp.setOutletPressure(150.0, "bara");
      comp.setPolytropicEfficiency(0.78);
      comp.setSpeed(12000);
      comp.run();
      CompressorMechanicalLosses compLosses = comp.initMechanicalLosses(120.0);

      assertEquals(4557.0, comp.getPower("kW"), 5.0);
      assertEquals(72.3, comp.getBearingLoss(), 0.1);
      assertEquals(0.984, comp.getMechanicalEfficiency(), 0.001);
      assertEquals(22.2, comp.getSealGasConsumption(), 0.1);
      assertEquals(8.8, compLosses.calculateBufferGasFlow(), 1.0e-9);
    }

    @Test
    @DisplayName("Compressor returns defaults when no mechanical losses configured")
    void testCompressorDefaultsWithoutMechanicalLosses() {
      SystemInterface gas = new SystemSrkEos(298.0, 50.0);
      gas.addComponent("methane", 1.0);
      gas.setMixingRule("classic");

      Stream inlet = new Stream("inlet", gas);
      inlet.setFlowRate(1000.0, "kg/hr");
      inlet.run();

      Compressor compressor = new Compressor("testComp", inlet);
      compressor.setOutletPressure(100.0);
      compressor.run();

      // Without mechanical losses configured, should return defaults
      assertEquals(0.0, compressor.getSealGasConsumption(), 0.001);
      assertEquals(0.0, compressor.getBearingLoss(), 0.001);
      assertEquals(0.98, compressor.getMechanicalEfficiency(), 0.001);
    }
  }

  // ============================================================================
  // Seal Type Specific Tests
  // ============================================================================

  @Nested
  @DisplayName("Seal Type Specific Tests")
  class SealTypeTests {
    @Test
    @DisplayName("Oil seal has zero gas leakage")
    void testOilSealNoGasLeakage() {
      losses.setSealType(CompressorMechanicalLosses.SealType.OIL_FILM);
      double leakage = losses.calculatePrimarySealLeakage();
      assertEquals(0.0, leakage, 0.0, "Oil seals have no gas leakage");
    }

    @Test
    @DisplayName("Double opposed seal has lower leakage than tandem")
    void testDoubleOpposedLowerLeakage() {
      losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_TANDEM);
      double tandemLeakage = losses.calculatePrimarySealLeakage();

      losses.setSealType(CompressorMechanicalLosses.SealType.DRY_GAS_DOUBLE);
      double doubleLeakage = losses.calculatePrimarySealLeakage();

      assertTrue(doubleLeakage <= tandemLeakage, "Double opposed should have equal or lower leakage");
    }
  }

  // ============================================================================
  // Edge Cases and Boundary Tests
  // ============================================================================

  @Nested
  @DisplayName("Edge Cases and Boundary Tests")
  class EdgeCaseTests {
    @Test
    @DisplayName("Very small shaft diameter gives reasonable results")
    void testSmallShaftDiameter() {
      CompressorMechanicalLosses smallLosses = new CompressorMechanicalLosses(50.0);
      smallLosses.setOperatingConditions(20.0, 50.0, 20000.0, 16.0, 0.98);

      double sealGas = smallLosses.getTotalSealGasConsumption();
      double bearingLoss = smallLosses.getTotalBearingLoss();

      assertTrue(sealGas > 0, "Seal gas should be positive");
      assertTrue(bearingLoss > 0, "Bearing loss should be positive");
    }

    @Test
    @DisplayName("Very large shaft diameter gives reasonable results")
    void testLargeShaftDiameter() {
      CompressorMechanicalLosses largeLosses = new CompressorMechanicalLosses(300.0);
      largeLosses.setOperatingConditions(80.0, 300.0, 6000.0, 20.0, 0.90);

      double sealGas = largeLosses.getTotalSealGasConsumption();
      double bearingLoss = largeLosses.getTotalBearingLoss();

      assertTrue(sealGas > 0, "Seal gas should be positive");
      assertTrue(bearingLoss > 0, "Bearing loss should be positive");
    }

    @Test
    @DisplayName("Low compressor pressure rise does not reduce the leakage")
    void testLowPressureDifferential() {
      losses.setOperatingConditions(50.0, 52.0, 10000.0, 18.0, 0.95);
      double leakage = losses.calculatePrimarySealLeakage();
      losses.setOperatingConditions(50.0, 150.0, 10000.0, 18.0, 0.95);
      assertEquals(losses.calculatePrimarySealLeakage(), leakage, 1.0e-12);
    }

    @Test
    @DisplayName("Zero compressibility factor handled gracefully")
    void testZeroCompressibilityFactor() {
      losses.setOperatingConditions(50.0, 150.0, 10000.0, 18.0, 0.0);
      double leakage = losses.calculatePrimarySealLeakage();
      losses.setOperatingConditions(50.0, 150.0, 10000.0, 18.0, 1.0);
      assertEquals(losses.calculatePrimarySealLeakage(), leakage, 1.0e-12);
      losses.setOperatingConditions(50.0, 150.0, 10000.0, 18.0, 0.0);
      assertFalse(losses.getWarnings().isEmpty());
    }
  }
}
