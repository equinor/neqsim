package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that an initial volume for a phase that the reservoir fluid does not have is not a part of the tank.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SimpleReservoirInitialVolumeTest {
  private static final double MONTH = 30.0 * 86400.0;
  private static final double OIL_VOLUME = 30.0e6;
  private static final double WATER_VOLUME = 50.0e6;

  /**
   * Creates an invented oil that is above its bubble point at 250 bara and 90 C, with a water phase.
   *
   * @return reservoir fluid
   */
  private static SystemInterface undersaturatedOil() {
    SystemInterface fluid = new SystemSrkEos(363.15, 250.0);
    String[] names = {"nitrogen", "CO2", "methane", "ethane", "propane", "n-butane", "n-hexane", "n-heptane", "nC10",
        "nC16", "water"};
    double[] fractions = {0.005, 0.01, 0.45, 0.07, 0.05, 0.04, 0.06, 0.06, 0.10, 0.105, 0.05};
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Creates a dry gas at 250 bara and 90 C.
   *
   * @return reservoir fluid
   */
  private static SystemInterface dryGas() {
    SystemInterface fluid = new SystemSrkEos(363.15, 250.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Creates a tank.
   *
   * @param fluid reservoir fluid
   * @param gas gas volume in m3
   * @param oil oil volume in m3
   * @param water water volume in m3
   * @return initialized reservoir
   */
  private static SimpleReservoir tank(SystemInterface fluid, double gas, double oil, double water) {
    SimpleReservoir reservoir = new SimpleReservoir("tank");
    reservoir.setReservoirFluid(fluid, gas, oil, water);
    return reservoir;
  }

  /**
   * Produces for three months.
   *
   * @param reservoir the tank
   * @param producer the only well
   * @param rate production in kg/hr
   * @return pressure in bara after each month
   */
  private static double[] deplete(SimpleReservoir reservoir, StreamInterface producer, double rate) {
    producer.setFlowRate(rate, "kg/hr");
    reservoir.run(UUID.randomUUID());
    double[] pressures = new double[3];
    for (int month = 0; month < 3; month++) {
      reservoir.runTransient(MONTH, UUID.randomUUID());
      pressures[month] = reservoir.getReservoirFluid().getPressure("bara");
    }
    return pressures;
  }

  @Tag("slow")
  @ParameterizedTest
  @ValueSource(doubles = {0.0, 1.0e7, 1.0e9})
  void gasVolumeWithoutGasDoesNotChangeTheOilTank(double gasVolume) {
    SimpleReservoir reservoir = tank(undersaturatedOil(), gasVolume, OIL_VOLUME, WATER_VOLUME);

    assertEquals(Map.of("oil", OIL_VOLUME, "aqueous", WATER_VOLUME), reservoir.getInitialPhaseVolumes());
    assertEquals(gasVolume > 0.0 ? Collections.singletonMap("gas", gasVolume) : Collections.emptyMap(),
        reservoir.getUnusedInitialVolumes());
    // The fluid fills the tank, so the first month has no sudden pressure loss.
    assertEquals(OIL_VOLUME + WATER_VOLUME, reservoir.getReservoirFluid().getVolume("m3"), 1.0);
    double[] pressures = deplete(reservoir, reservoir.addOilProducer("P1"), 300000.0);
    assertArrayEquals(new double[] {218.8, 190.5, 172.9}, pressures, 0.1);
    assertEquals(OIL_VOLUME + WATER_VOLUME, reservoir.getReservoirFluid().getVolume("m3"), 100.0);
  }

  @Test
  void oilVolumeWithoutOilDoesNotChangeTheGasTank() {
    SimpleReservoir reference = tank(dryGas(), 1.0e8, 0.0, 0.0);
    SimpleReservoir reservoir = tank(dryGas(), 1.0e8, 3.0e7, 0.0);
    assertEquals(Collections.singletonMap("oil", 3.0e7), reservoir.getUnusedInitialVolumes());

    double[] expected = deplete(reference, reference.addGasProducer("P1"), 100000.0);
    double[] pressures = deplete(reservoir, reservoir.addGasProducer("P1"), 100000.0);
    assertArrayEquals(expected, pressures, 1.0e-6);
    assertEquals(248.6, pressures[0], 0.1);
  }

  @Test
  void allGivenVolumesAreUsedWhenThePhasesExist() {
    SystemInterface fluid = undersaturatedOil();
    fluid.setPressure(80.0, "bara");
    SimpleReservoir reservoir = tank(fluid, 2.0e6, OIL_VOLUME, WATER_VOLUME);
    assertEquals(Map.of("gas", 2.0e6, "oil", OIL_VOLUME, "aqueous", WATER_VOLUME), reservoir.getInitialPhaseVolumes());
    assertTrue(reservoir.getUnusedInitialVolumes().isEmpty());
    assertEquals(82.0e6, reservoir.getReservoirFluid().getVolume("m3"), 100.0);
  }

  @Test
  void emptyTankIsRefused() {
    IllegalArgumentException onlyGas = assertThrows(IllegalArgumentException.class,
        () -> tank(undersaturatedOil(), 1.0e8, 0.0, 0.0));
    assertTrue(onlyGas.getMessage().contains("would be empty"), onlyGas.getMessage());
    assertTrue(onlyGas.getMessage().contains("oil"), onlyGas.getMessage());
    assertThrows(IllegalArgumentException.class, () -> tank(dryGas(), 0.0, 0.0, 0.0));
  }

  @ParameterizedTest
  @ValueSource(doubles = {-1.0, Double.NaN, Double.POSITIVE_INFINITY})
  void impossibleVolumeIsRefused(double volume) {
    assertThrows(IllegalArgumentException.class, () -> tank(dryGas(), volume, 0.0, 0.0));
    assertThrows(IllegalArgumentException.class, () -> tank(dryGas(), 1.0e8, volume, 0.0));
    assertThrows(IllegalArgumentException.class, () -> tank(dryGas(), 1.0e8, 0.0, volume));
  }
}
