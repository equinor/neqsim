package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the corrected volume basis, rock compressibility and pot aquifer of {@link SimpleReservoir}
 * (EvenSol/NeqSim-Colab#607).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SimpleReservoirVolumeSupportTest {
  private static final double OIL_VOLUME = 1.0e6;
  private static final double DAY = 86400.0;

  /**
   * Creates an undersaturated oil reservoir with connate water.
   *
   * @param corrected true to use the volume-corrected basis
   * @return the initialized reservoir at 235 bara
   */
  private static SimpleReservoir reservoir(boolean corrected) {
    SystemInterface fluid = new SystemSrkEos(358.15, 235.0);
    fluid.addComponent("methane", 30.0);
    fluid.addComponent("n-heptane", 70.0);
    fluid.addComponent("water", 1.0e-6);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    fluid.useVolumeCorrection(true);
    SimpleReservoir reservoir = new SimpleReservoir("tank");
    reservoir.setUseCorrectedVolume(corrected);
    reservoir.setReservoirFluid(fluid, 0.0, OIL_VOLUME, 2.0e5);
    return reservoir;
  }

  /**
   * Gets the tank pressure.
   *
   * @param reservoir the reservoir
   * @return the pressure in bara
   */
  private static double pressure(SimpleReservoir reservoir) {
    return reservoir.getReservoirFluid().getPressure("bara");
  }

  /**
   * Produces oil for ten days.
   *
   * @param reservoir the reservoir
   * @return the pressure drop in bar
   */
  private static double depletion(SimpleReservoir reservoir) {
    StreamInterface oil = reservoir.addOilProducer("producer");
    oil.setFlowRate(1.0e5, "kg/day");
    reservoir.run(UUID.randomUUID());
    double start = pressure(reservoir);
    for (int day = 0; day < 10; day++) {
      reservoir.runTransient(DAY, UUID.randomUUID());
    }
    return start - pressure(reservoir);
  }

  /**
   * Verifies that the input volumes and the tank follow the selected basis.
   */
  @Test
  void testCorrectedBasisUsesPhaseDensities() {
    SimpleReservoir reservoir = reservoir(true);
    SystemInterface fluid = reservoir.getReservoirFluid();

    assertEquals(OIL_VOLUME, fluid.getPhase("oil").getCorrectedVolume(), 1.0);
    assertEquals(2.0e5, fluid.getPhase("aqueous").getCorrectedVolume(), 1.0);
    assertTrue(fluid.getPhase("aqueous").getVolume("m3") > 1.2 * 2.0e5);

    depletion(reservoir);
    double volume = reservoir.getReservoirFluid().getPhase("oil").getCorrectedVolume()
        + reservoir.getReservoirFluid().getPhase("aqueous").getCorrectedVolume();
    assertEquals(OIL_VOLUME + 2.0e5, volume, 1.0);
  }

  /**
   * Verifies that replacing oil by the same reservoir volume of water holds the pressure only on the corrected basis.
   */
  @Test
  void testVoidageReplacementHoldsPressure() {
    double[] change = new double[2];
    for (int basis = 0; basis < 2; basis++) {
      SimpleReservoir reservoir = reservoir(basis == 1);
      StreamInterface oil = reservoir.addOilProducer("producer");
      StreamInterface water = reservoir.addWaterInjector("injector");
      double start = pressure(reservoir);
      double oilRate = 1.0e5;
      double oilDensity = reservoir.getReservoirFluid().getPhase("oil").getDensity("kg/m3");
      double waterDensity = reservoir.getReservoirFluid().getPhase("aqueous").getDensity("kg/m3");
      oil.setFlowRate(oilRate, "kg/day");
      water.setFlowRate(oilRate * waterDensity / oilDensity, "kg/day");
      reservoir.run(UUID.randomUUID());
      for (int day = 0; day < 10; day++) {
        reservoir.runTransient(DAY, UUID.randomUUID());
      }
      change[basis] = pressure(reservoir) - start;
    }
    assertEquals(0.0, change[1], 0.05);
    assertTrue(change[0] > 0.5, "The untranslated basis over-pressurizes the tank: " + change[0]);
  }

  /**
   * Verifies the pressure support against the linear compressibility balance.
   */
  @Test
  void testRockAndAquiferSupport() {
    SimpleReservoir rigid = reservoir(true);
    double rigidDrop = depletion(rigid);

    double support = 5.0e-5 * (OIL_VOLUME + 2.0e5) + 5.0e6 * 1.0e-4;
    SimpleReservoir supported = reservoir(true);
    supported.setRockCompressibility(5.0e-5);
    supported.setPotAquifer(5.0e6, 1.0e-4);
    double supportedDrop = depletion(supported);

    // The rigid tank gives the fluid compressibility: dV = support_fluid * dp for the same produced volume.
    double oilDensity = rigid.getReservoirFluid().getPhase("oil").getDensity("kg/m3");
    double fluidSupport = 1.0e6 / oilDensity / rigidDrop;
    double expected = rigidDrop * fluidSupport / (fluidSupport + support);
    assertEquals(expected, supportedDrop, 0.02 * expected);
    assertEquals(5.0e6 * 1.0e-4 * supportedDrop, supported.getAquiferInflux(), 1.0e-6 * OIL_VOLUME);
    assertEquals(OIL_VOLUME + 2.0e5 - support * supportedDrop, supported.getFluidPoreVolume(), 1.0);
  }

  /**
   * Verifies that rock support also works on the default volume basis, and that the defaults are unchanged.
   */
  @Test
  void testDefaultBasis() {
    SimpleReservoir reference = reservoir(false);
    assertEquals(OIL_VOLUME, reference.getReservoirFluid().getPhase("oil").getVolume("m3"), 1.0);
    assertEquals(0.0, reference.getAquiferInflux(), 0.0);
    double drop = depletion(reference);
    assertEquals(OIL_VOLUME + 2.0e5, reference.getReservoirFluid().getVolume("m3"), 1.0);

    SimpleReservoir nearlyRigid = reservoir(false);
    nearlyRigid.setRockCompressibility(1.0e-12);
    assertEquals(drop, depletion(nearlyRigid), 1.0e-3 * drop);
  }

  /**
   * Verifies the input checks.
   */
  @Test
  void testInvalidUse() {
    SimpleReservoir reservoir = reservoir(true);
    assertThrows(IllegalStateException.class, () -> reservoir.setUseCorrectedVolume(false));
    assertThrows(IllegalArgumentException.class, () -> reservoir.setRockCompressibility(-1.0));
    assertThrows(IllegalArgumentException.class, () -> reservoir.setPotAquifer(Double.NaN, 1.0e-4));
    reservoir.setRecordProductionHistory(false);
    int count = reservoir.getReservoirFluid().getNumberOfComponents();
    assertThrows(IllegalStateException.class,
        () -> reservoir.advanceComponentAmounts(1.0, new double[count], new double[count], UUID.randomUUID()));
  }
}
