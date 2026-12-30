package neqsim.process.safety.depressurization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link BlockedOutletOverpressureAnalyzer}.
 */
class BlockedOutletOverpressureAnalyzerTest {

  /**
   * Build a small lean-gas inventory for the trapped vessel.
   *
   * @return a configured SRK fluid
   */
  private static SystemInterface buildFluid() {
    SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Verifies that a continued feed into a blocked vessel builds pressure up to the relief set point and reports a
   * relief demand with a finite time-to-set.
   */
  @Test
  void testBlockedOutletReachesReliefSetPressure() {
    BlockedOutletOverpressureAnalyzer analyzer = new BlockedOutletOverpressureAnalyzer(buildFluid(), 5.0);
    analyzer.setInletConditions(298.15, 90.0, 2.0).setReliefSetPressure(50.0).setTimeStep(1.0).setMaxTime(1800.0);

    BlockedOutletOverpressureAnalyzer.BlockedOutletResult result = analyzer.run();

    assertEquals(50.0, result.reliefSetPressureBara, 1e-9);
    assertTrue(result.reliefDemand);
    assertFalse(Double.isNaN(result.timeToReliefSetSeconds));
    assertTrue(result.timeToReliefSetSeconds > 0.0);
    assertTrue(result.maxPressureBara >= 50.0);
    assertNotNull(result.message);
    assertNotNull(result.toJson());
  }

  /**
   * Gas vessel of 20 m3 at 30 bara with 5 kg/s in and a relief valve set at 80 bara.
   *
   * @param supplyPressureBara supply pressure in bara
   * @return configured analyzer
   */
  private static BlockedOutletOverpressureAnalyzer gasVessel(double supplyPressureBara) {
    SystemInterface fluid = new SystemPrEos(303.15, 30.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");
    return new BlockedOutletOverpressureAnalyzer(fluid, 20.0).setInletConditions(303.15, supplyPressureBara, 5.0)
        .setReliefSetPressure(80.0);
  }

  /** A supply above the set pressure lifts the relief device. */
  @Test
  void testSupplyAboveSetPressureGivesReliefDemand() {
    BlockedOutletOverpressureAnalyzer.BlockedOutletResult result = gasVessel(90.0).run();

    assertTrue(result.reliefDemand);
    assertTrue(result.supplyCanReachSetPressure);
    assertEquals(130.5, result.timeToReliefSetSeconds, 1.0);
    assertEquals(80.0, result.finalPressureBara, 0.001);
    assertEquals(0.0, result.finalLiquidVolumeFraction, 0.0);
  }

  /** A supply below the set pressure can not lift the relief device. It was reported as a confirmed demand. */
  @Test
  void testSupplyBelowSetPressureGivesNoReliefDemand() {
    BlockedOutletOverpressureAnalyzer.BlockedOutletResult result = gasVessel(40.0).run();

    assertFalse(result.reliefDemand);
    assertFalse(result.supplyCanReachSetPressure);
    assertTrue(Double.isNaN(result.timeToReliefSetSeconds));
    assertTrue(result.maxPressureBara <= 40.0);
    assertTrue(result.message.contains("can not reach"), result.message);
  }

  /** A vessel that starts at the set pressure needs relief at once, also with a lower supply pressure. */
  @Test
  void testVesselAlreadyAtSetPressure() {
    BlockedOutletOverpressureAnalyzer.BlockedOutletResult result = gasVessel(40.0).setReliefSetPressure(30.0).run();

    assertTrue(result.reliefDemand);
    assertEquals(0.0, result.timeToReliefSetSeconds, 0.0);
  }

  /** The time limit can end the run before the set pressure. That is not the same as a supply that is too low. */
  @Test
  void testTimeLimitBeforeSetPressure() {
    BlockedOutletOverpressureAnalyzer.BlockedOutletResult result = gasVessel(90.0).setMaxTime(20.0).run();

    assertFalse(result.reliefDemand);
    assertTrue(result.supplyCanReachSetPressure);
    assertTrue(result.message.contains("within 20 s"), result.message);
  }

  /** A liquid-full vessel reaches the set pressure in seconds, and the message says that the load can be liquid. */
  @Test
  void testLiquidFullVessel() {
    SystemInterface oil = new SystemPrEos(313.15, 30.0);
    oil.addComponent("n-heptane", 0.5);
    oil.addComponent("nC10", 0.5);
    oil.setMixingRule("classic");
    BlockedOutletOverpressureAnalyzer analyzer = new BlockedOutletOverpressureAnalyzer(oil, 10.0)
        .setInletConditions(313.15, 120.0, 5.0).setReliefSetPressure(80.0);

    BlockedOutletOverpressureAnalyzer.BlockedOutletResult result = analyzer.run();
    assertTrue(result.reliefDemand);
    assertTrue(result.timeToReliefSetSeconds > 2.0 && result.timeToReliefSetSeconds < 30.0);
    assertEquals(1.0, result.initialLiquidVolumeFraction, 1.0e-6);
    assertTrue(result.message.contains("liquid"), result.message);

    // An inflow that can not be solved gives no answer instead of "no relief demand".
    analyzer.setInletConditions(313.15, 120.0, 1.0e7);
    assertThrows(IllegalStateException.class, analyzer::run);
  }

  /**
   * Verifies that running without configuring inlet conditions throws.
   */
  @Test
  void testRunWithoutInletConditionsThrows() {
    BlockedOutletOverpressureAnalyzer analyzer = new BlockedOutletOverpressureAnalyzer(buildFluid(), 5.0);
    analyzer.setReliefSetPressure(50.0);

    assertThrows(IllegalStateException.class, new org.junit.jupiter.api.function.Executable() {
      @Override
      public void execute() {
        analyzer.run();
      }
    });
  }

  /**
   * Verifies constructor validation rejects a non-positive vessel volume.
   */
  @Test
  void testConstructorRejectsNonPositiveVolume() {
    assertThrows(IllegalArgumentException.class, new org.junit.jupiter.api.function.Executable() {
      @Override
      public void execute() {
        new BlockedOutletOverpressureAnalyzer(buildFluid(), 0.0);
      }
    });
  }
}
