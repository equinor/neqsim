package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Compressor map and time-domain regressions for NeqSim-Colab issue 891.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class CompressorEnvelopeControlRegressionTest {
  /** The guide map must reject the surge point for either order and a shuffled table. */
  @Test
  void mapOrderDoesNotChangeProtection() {
    for (int[] order : new int[][] {{0, 1, 2, 3}, {3, 2, 1, 0}, {1, 3, 0, 2}}) {
      OperatingEnvelope envelope = new OperatingEnvelope();
      double[] flows = new double[4];
      double[] heads = new double[4];
      double[] speeds = {10000, 10000, 10000, 10000};
      for (int i = 0; i < 4; i++) {
        flows[i] = 500 + order[i] * 200;
        heads[i] = new double[] {80, 100, 115, 125}[order[i]];
      }
      envelope.setSurgeLine(flows, heads, speeds);
      assertEquals(650.0, envelope.getSurgeFlowAtHead(95, 10000), 1e-8);
      assertEquals(900.0, envelope.getSurgeFlowAtHead(115, 10000), 1e-8);
      assertEquals(1100.0, envelope.getSurgeFlowAtHead(140, 10000), 1e-8);
      assertFalse(envelope.isWithinEnvelope(700, 115, 10000));
      assertTrue(envelope.isWithinEnvelope(1200, 95, 10000));
    }
    OperatingEnvelope envelope = new OperatingEnvelope();
    envelope.setStonewallLine(new double[] {1800, 2200, 2600, 3000}, new double[] {60, 80, 95, 105},
        new double[] {10000, 10000, 10000, 10000});
    assertEquals(2400.0, envelope.getStonewallFlowAtHead(87.5, 10000), 1e-8);
    assertFalse(envelope.isWithinEnvelope(2700, 95, 10000));
  }

  /** Head is a function of flow at rated speed, including higher terms. */
  @Test
  void invertsRatedHeadWithAffinityScaling() {
    OperatingEnvelope envelope = new OperatingEnvelope();
    envelope.setSurgeLinePolynomial(new double[] {50, 0.05});
    assertEquals(800, envelope.getSurgeFlowAtHead(90, 10000), 1e-7);
    assertEquals(640, envelope.getSurgeFlowAtHead(57.6, 8000), 1e-7);
    envelope.setStonewallLinePolynomial(new double[] {50, 0, 1e-5});
    assertEquals(2000, envelope.getStonewallFlowAtHead(90, 10000), 1e-7);
    envelope.setSurgeLinePolynomial(new double[] {50, 0, 0, 4e-8});
    assertEquals(1000, envelope.getSurgeFlowAtHead(90, 10000), 1e-7);
    envelope.setSurgeLine(new double[] {10}, new double[] {90}, new double[] {10000});
    assertEquals(10, envelope.getSurgeFlowAtHead(90, 10000), 1e-7);
  }

  /** No physical branch is implied when two nonnegative flows give the same head. */
  @Test
  void refusesAmbiguousOrMissingRoots() {
    OperatingEnvelope envelope = new OperatingEnvelope();
    envelope.setSurgeLinePolynomial(new double[] {52, -3, 1});
    assertThrows(IllegalArgumentException.class, () -> envelope.isWithinEnvelope(1.5, 50, 10000));
    assertThrows(IllegalArgumentException.class, () -> envelope.getSurgeFlowAtHead(49, 10000));
  }

  /** Valve response and travel limits apply together in both directions. */
  @Test
  void limitsTravelWithAndWithoutLag() {
    for (double lag : new double[] {0.0, 2.0}) {
      AntiSurge controller = new AntiSurge();
      controller.setValveResponseTime(lag);
      controller.setValveRateLimit(0.05);
      for (int i = 1; i <= 10; i++) {
        assertEquals(0.025 * i, controller.updateController(0.0, 0.5), 1e-12);
      }
      assertEquals(0.225, controller.updateController(1.0, 0.5), 1e-12);
    }
  }

  /** Predict only after the second sample, with a signed margin change per second. */
  @Test
  void predictsFromMarginSamples() {
    AntiSurge controller = new AntiSurge(AntiSurge.ControlStrategy.PREDICTIVE);
    assertEquals(0, controller.updateController(0.40, 1.0), 1e-12);
    assertTrue(controller.updateController(0.35, 1.0) > 0.0);
    assertEquals(-0.05, controller.getSurgeApproachRate(), 1e-12);
    assertThrows(IllegalArgumentException.class, () -> controller.updateController(0.0, 0.0));
  }

  /** Default startup holds at idle before ramping at the specified rate. */
  @Test
  void startupRampBeginsAfterIdleHold() {
    StartupProfile profile = new StartupProfile(1000);
    profile.setNormalRampRate(50);
    assertEquals(1000, profile.getTargetSpeedAtTime(50, 10000), 1e-8);
    assertEquals(1050, profile.getTargetSpeedAtTime(51, 10000), 1e-8);
    assertEquals(230, profile.getTotalDuration(10000), 1e-8);
    profile.setWarmupRampRate(25);
    assertEquals(750, profile.getTargetSpeedAtTime(20, 10000), 1e-8);
    assertEquals(240, profile.getTotalDuration(10000), 1e-8);
    assertEquals(10000, profile.getTargetSpeedAtTime(250, 10000), 1e-8);
  }

  /** Changes in ramp and rundown times apply to the current profile. */
  @Test
  void shutdownTimingTracksConfiguration() {
    ShutdownProfile profile = new ShutdownProfile(ShutdownProfile.ShutdownType.NORMAL, 10000);
    assertEquals(122, profile.getTotalDuration(), 1e-8);
    profile.setNormalRampRate(10);
    assertEquals(932, profile.getTotalDuration(), 1e-8);
    profile.setIdleRundownTime(40);
    assertEquals(942, profile.getTotalDuration(), 1e-8);
    profile.setShutdownType(ShutdownProfile.ShutdownType.RAPID, 9000);
    profile.setRapidRampRate(100);
    assertEquals(90, profile.getTotalDuration(), 1e-8);
  }
}
