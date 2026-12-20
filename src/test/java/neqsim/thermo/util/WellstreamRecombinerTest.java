package neqsim.thermo.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link WellstreamRecombiner}.
 *
 * @author NeqSim
 * @version 1.0
 */
class WellstreamRecombinerTest {
  /**
   * A volatile-oil-like reservoir fluid with a trace of water.
   *
   * @return fluid with mixing rule set
   */
  static SystemInterface reservoirFluid() {
    SystemInterface f = new SystemSrkEos(273.15 + 90.0, 250.0);
    f.addComponent("methane", 0.50);
    f.addComponent("ethane", 0.06);
    f.addComponent("propane", 0.05);
    f.addComponent("n-pentane", 0.04);
    f.addComponent("n-heptane", 0.15);
    f.addComponent("nC10", 0.20);
    f.addComponent("water", 0.001);
    f.setMixingRule("classic");
    return f;
  }

  @Test
  void recombinedWellstreamReproducesRequestedSurfaceRatios() {
    WellstreamRecombiner recombiner = new WellstreamRecombiner(reservoirFluid());
    assertTrue(recombiner.getLibraryGasOilRatio() > 50.0);
    WellstreamRecombiner.Wellstream ws = recombiner.recombine(250.0, 0.30);
    double[] surface = WellstreamRecombiner.surfaceGasOilRatioAndWaterCut(ws.getFluid());
    assertEquals(250.0, surface[0], 0.06 * 250.0);
    assertEquals(0.30, surface[1], 0.01);
    assertEquals(250.0, ws.getGasOilRatio(), 0.0);
  }

  @Test
  void liftGasAddsToTheGasOilRatio() {
    WellstreamRecombiner recombiner = new WellstreamRecombiner(reservoirFluid());
    WellstreamRecombiner.Wellstream plain = recombiner.recombine(200.0, 0.1);
    WellstreamRecombiner.Wellstream lifted = recombiner.recombine(200.0, 100.0, 0.1);
    assertEquals(300.0, lifted.getGasOilRatio(), 0.0);
    assertTrue(lifted.getMolesPerSm3Oil() > plain.getMolesPerSm3Oil());
    double[] surface = WellstreamRecombiner.surfaceGasOilRatioAndWaterCut(lifted.getFluid());
    assertEquals(300.0, surface[0], 0.06 * 300.0);
  }

  @Test
  void molarFlowFollowsTheOilRate() {
    WellstreamRecombiner.Wellstream ws = new WellstreamRecombiner(reservoirFluid()).recombine(200.0, 0.2);
    double oilOnly = ws.molarFlowRate(1000.0);
    assertEquals(1000.0 * 0.8 * ws.getMolesPerSm3Oil() / 86400.0, oilOnly, 1.0e-9);
    assertEquals(2.0 * oilOnly, ws.molarFlowRate(2000.0), 1.0e-9);
  }

  @Test
  void invalidInputIsRejected() {
    WellstreamRecombiner recombiner = new WellstreamRecombiner(reservoirFluid());
    assertThrows(IllegalArgumentException.class, () -> recombiner.recombine(-1.0, 0.1));
    assertThrows(IllegalArgumentException.class, () -> recombiner.recombine(100.0, 1.0));
  }

  /** A sampled composition retains its components and standard liquid basis. */
  @Test
  void existingFluidRoundTrip() {
    WellstreamRecombiner.Wellstream original = new WellstreamRecombiner(reservoirFluid()).recombine(250, 0.3);
    SystemInterface feed = original.getFluid();
    feed.setTotalFlowRate(17, "mol/sec");
    double[] z = feed.getMolarComposition();
    WellstreamRecombiner.Wellstream sample = WellstreamRecombiner.Wellstream.fromFluid(feed);
    assertEquals(17, feed.getFlowRate("mol/sec"), 1e-9);
    feed.setPressure(10);
    assertEquals(250, sample.getFluid().getPressure(), 1e-9);
    assertArrayEquals(z, sample.getFluid().getMolarComposition(), 1e-12);
    assertEquals(original.getGasOilRatio(), sample.getGasOilRatio(), 0.06 * 250);
    assertEquals(original.getWaterCut(), sample.getWaterCut(), 0.01);
    assertEquals(original.getMolesPerSm3Oil(), sample.getMolesPerSm3Oil(), 0.03 * original.getMolesPerSm3Oil());
    SystemInterface gas = new SystemSrkEos(300, 10);
    gas.addComponent("methane", 1);
    gas.setMixingRule("classic");
    assertThrows(IllegalArgumentException.class, () -> WellstreamRecombiner.Wellstream.fromFluid(gas));
  }
}
