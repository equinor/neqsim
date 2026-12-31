package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Independent physical and transactional controls for explicit initial oil and aqueous pad volumes.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ThreePhaseSeparatorExplicitPadTest {
  /** Explicit phase volumes produce different hydraulic residence times while preserving every component. */
  @Test
  void specifiedPadsSetPhaseInventoriesAndDistinctResidenceTimes() {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    ThreePhaseSeparator separator = model.separator;
    SystemInterface throughput = separator.getThermoSystem().clone();
    double vesselVolume = Math.PI * 3.6 * 3.6 * 14.0 / 4.0;
    double[] volumes = {vesselVolume - 78.0, 45.0, 33.0};
    String[] phases = {"gas", "oil", "aqueous"};
    double[] expectedMoles = new double[throughput.getNumberOfComponents()];
    double expectedEnergy = 0.0;
    for (int index = 0; index < phases.length; index++) {
      PhaseInterface phase = throughput.getPhase(phases[index]);
      double residenceTime = volumes[index] / phase.getVolume("m3");
      expectedEnergy += residenceTime * phase.getInternalEnergy();
      for (int component = 0; component < expectedMoles.length; component++) {
        expectedMoles[component] += residenceTime * phase.getComponent(component).getNumberOfMolesInPhase();
      }
    }
    separator.setInitialLiquidPhaseVolumes(45.0, 33.0);
    separator.initializeTransientCalculation();
    SystemInterface inventory = separator.getThermoSystem();
    assertEquals(45.0, inventory.getPhase("oil").getVolume("m3"), 1.0e-3);
    assertEquals(33.0, inventory.getPhase("aqueous").getVolume("m3"), 1.0e-3);
    assertEquals(vesselVolume, inventory.getVolume("m3"), 1.0e-3);
    for (int component = 0; component < expectedMoles.length; component++) {
      assertEquals(expectedMoles[component], inventory.getComponent(component).getNumberOfmoles(),
          Math.max(1.0e-8, Math.abs(expectedMoles[component]) * 1.0e-11));
    }
    assertEquals(expectedEnergy, inventory.getInternalEnergy(), Math.abs(expectedEnergy) * 1.0e-6);
    double oilTime = inventory.getPhase("oil").getVolume("m3") / throughput.getPhase("oil").getVolume("m3");
    double waterTime = inventory.getPhase("aqueous").getVolume("m3") / throughput.getPhase("aqueous").getVolume("m3");
    assertTrue(waterTime > 1.8 * oilTime);
    assertEquals(45.0 / throughput.getPhase("oil").getVolume("m3"), oilTime, 0.01);
    assertEquals(33.0 / throughput.getPhase("aqueous").getVolume("m3"), waterTime, 0.01);
    assertThrows(IllegalStateException.class, () -> separator.setInitialLiquidPhaseVolumes(1.0, 1.0));
    assertThrows(IllegalStateException.class, separator::clearInitialLiquidPhaseVolumes);
  }

  /** A rejected configuration cannot partially initialize the vessel or replace its stream objects. */
  @Test
  void capacityFailureRollsBackAndAllowsCorrectedInitialization() {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    ThreePhaseSeparator separator = model.separator;
    separator.setInitialLiquidPhaseVolumes(140.0, 2.0);
    SystemInterface before = separator.getThermoSystem().clone();
    StreamInterface gas = separator.getGasOutStream();
    StreamInterface oil = separator.getOilOutStream();
    StreamInterface water = separator.getWaterOutStream();
    UUID identifier = separator.getCalculationIdentifier();
    IllegalStateException failure = assertThrows(IllegalStateException.class,
        separator::initializeTransientCalculation);
    assertTrue(failure.getMessage().contains("minimum gas space"));
    assertFalse(separator.isInitTransient);
    assertEquals(identifier, separator.getCalculationIdentifier());
    assertSame(gas, separator.getGasOutStream());
    assertSame(oil, separator.getOilOutStream());
    assertSame(water, separator.getWaterOutStream());
    assertInventoriesEqual(before, separator.getThermoSystem());
    separator.setInitialLiquidPhaseVolumes(45.0, 33.0);
    separator.initializeTransientCalculation();
    assertTrue(separator.isInitTransient);
  }

  /** Invalid scalar inputs fail immediately, and an explicit selection can be cleared before initialization. */
  @Test
  void invalidInputsDoNotReplaceTheSelectedVolumes() {
    ThreePhaseSeparator separator = new ThreePhaseSeparator("input validation");
    assertNull(separator.getInitialOilVolumeM3());
    separator.setInitialLiquidPhaseVolumes(45.0, 33.0);
    for (double invalid : new double[] {-1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> separator.setInitialLiquidPhaseVolumes(invalid, 33.0));
      assertThrows(IllegalArgumentException.class, () -> separator.setInitialLiquidPhaseVolumes(45.0, invalid));
    }
    assertThrows(IllegalArgumentException.class,
        () -> separator.setInitialLiquidPhaseVolumes(Double.MAX_VALUE, Double.MAX_VALUE));
    assertEquals(45.0, separator.getInitialOilVolumeM3());
    assertEquals(33.0, separator.getInitialAqueousVolumeM3());
    separator.clearInitialLiquidPhaseVolumes();
    assertNull(separator.getInitialOilVolumeM3());
    assertNull(separator.getInitialAqueousVolumeM3());
  }

  /** A dry solved feed cannot silently fabricate an aqueous pad with undefined composition. */
  @Test
  void absentRequestedPhaseRejectsInitialization() {
    SystemInterface fluid = new SystemSrkEos(300.0, 20.0);
    fluid.addComponent("methane", 10.0);
    fluid.addComponent("n-heptane", 4.0);
    fluid.setMixingRule(2);
    Stream feed = new Stream("dry feed", fluid);
    feed.run();
    ThreePhaseSeparator separator = new ThreePhaseSeparator("dry vessel", feed);
    separator.setInternalDiameter(3.6);
    separator.setSeparatorLength(14.0);
    separator.run();
    separator.setCalculateSteadyState(false);
    SystemInterface before = separator.getThermoSystem().clone();
    separator.setInitialLiquidPhaseVolumes(45.0, 33.0);
    IllegalStateException failure = assertThrows(IllegalStateException.class,
        separator::initializeTransientCalculation);
    assertTrue(failure.getMessage().contains("requested nonempty liquid phase"));
    assertFalse(separator.isInitTransient);
    assertInventoriesEqual(before, separator.getThermoSystem());
  }

  /** Explicit initial inventories use the same phase amounts in either cylindrical vessel orientation. */
  @Test
  void verticalVesselUsesPhysicalPhaseHeights() {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    model.separator.setOrientation("vertical");
    model.separator.setInitialLiquidPhaseVolumes(45.0, 33.0);
    model.separator.initializeTransientCalculation();
    double area = Math.PI * 3.6 * 3.6 / 4.0;
    assertEquals(33.0 / area, model.separator.getWaterLevel(), 1.0e-4);
    assertEquals(78.0 / area, model.separator.getOilLevel(), 1.0e-4);
  }

  /** Empty and tiny initial water pads retain component accounting without subtractive cancellation. */
  @Test
  void emptyAndTinyAqueousPadsRemainBounded() {
    for (double aqueousVolume : new double[] {0.0, 1.0e-9}) {
      ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
      SystemInterface throughput = model.separator.getThermoSystem();
      double vesselVolume = Math.PI * 3.6 * 3.6 * 14.0 / 4.0;
      double expectedWaterMoles = 0.0;
      for (String phaseName : new String[] {"gas", "oil", "aqueous"}) {
        double volume = "gas".equals(phaseName) ? vesselVolume - 45.0 - aqueousVolume
            : "oil".equals(phaseName) ? 45.0 : aqueousVolume;
        PhaseInterface phase = throughput.getPhase(phaseName);
        expectedWaterMoles += volume / phase.getVolume("m3") * phase.getComponent("water").getNumberOfMolesInPhase();
      }
      model.separator.setInitialLiquidPhaseVolumes(45.0, aqueousVolume);
      model.separator.initializeTransientCalculation();
      SystemInterface inventory = model.separator.getThermoSystem();
      assertEquals(expectedWaterMoles, inventory.getComponent("water").getNumberOfmoles(),
          Math.max(1.0e-10, expectedWaterMoles * 1.0e-11));
      double actualAqueous = inventory.hasPhaseType("aqueous") ? inventory.getPhase("aqueous").getVolume("m3") : 0.0;
      assertEquals(aqueousVolume, actualAqueous, 1.0e-6);
      assertTrue(Double.isFinite(inventory.getInternalEnergy()));
      assertTrue(inventory.getTotalNumberOfMoles() > 0.0);
    }
  }

  /** One accepted heated step closes every component and the independent inlet/outlet enthalpy ledger. */
  @Test
  void transientStepClosesComponentAndEnergyInventories() {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    ThreePhaseSeparator separator = model.separator;
    separator.setInitialLiquidPhaseVolumes(45.0, 33.0);
    separator.initializeTransientCalculation();
    separator.setHeatInput(1.0e6);
    separator.inletStreamMixer.run(UUID.randomUUID());
    SystemInterface before = separator.getThermoSystem().clone();
    SystemInterface inlet = separator.inletStreamMixer.getOutletStream().getFluid();
    SystemInterface gas = separator.getGasOutStream().getFluid();
    SystemInterface oil = separator.getOilOutStream().getFluid();
    SystemInterface water = separator.getWaterOutStream().getFluid();
    double dt = 0.1;
    double energy = before.getInternalEnergy()
        + dt * (inlet.getEnthalpy() - gas.getEnthalpy() - oil.getEnthalpy() - water.getEnthalpy() + 1.0e6);
    double[] moles = new double[before.getNumberOfComponents()];
    for (int component = 0; component < moles.length; component++) {
      moles[component] = before.getComponent(component).getNumberOfmoles()
          + dt * (inlet.getComponent(component).getNumberOfmoles() - gas.getComponent(component).getNumberOfmoles()
              - oil.getComponent(component).getNumberOfmoles() - water.getComponent(component).getNumberOfmoles());
    }
    separator.runTransient(dt, UUID.randomUUID());
    SystemInterface after = separator.getThermoSystem();
    for (int component = 0; component < moles.length; component++) {
      assertEquals(moles[component], after.getComponent(component).getNumberOfmoles(),
          Math.max(1.0e-8, Math.abs(moles[component]) * 1.0e-11));
    }
    assertEquals(energy, after.getInternalEnergy(), Math.abs(energy) * 1.0e-6);
    assertTrue(after.getInternalEnergy() > before.getInternalEnergy());
    assertEquals(dt, separator.getTime(), 1.0e-12);
    assertEquals(45.0, separator.getInitialOilVolumeM3());
    assertEquals(33.0, separator.getInitialAqueousVolumeM3());
  }

  /** A physically rejected VU trial restores inventory, port identity, clock and explicit pad configuration. */
  @Test
  void rejectedTransientStepRetainsTheExplicitInventoryConfiguration() {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    ThreePhaseSeparator separator = model.separator;
    separator.setInitialLiquidPhaseVolumes(45.0, 33.0);
    separator.initializeTransientCalculation();
    separator.gasVolume = 1.0e-12;
    separator.liquidVolume = 0.0;
    SystemInterface before = separator.getThermoSystem().clone();
    StreamInterface water = separator.getWaterOutStream();
    SystemInterface outletBefore = water.getFluid().clone();
    UUID outletIdentifier = water.getCalculationIdentifier();
    IllegalStateException failure = assertThrows(IllegalStateException.class,
        () -> separator.runTransient(5.0, UUID.randomUUID()));
    assertTrue(failure.getMessage().contains("rejected transient VU state"));
    assertInventoriesEqual(before, separator.getThermoSystem());
    assertInventoriesEqual(outletBefore, water.getFluid());
    assertSame(water, separator.getWaterOutStream());
    assertEquals(outletIdentifier, water.getCalculationIdentifier());
    assertEquals(0.0, separator.getTime(), 0.0);
    assertEquals(45.0, separator.getInitialOilVolumeM3());
    assertEquals(33.0, separator.getInitialAqueousVolumeM3());
    assertTrue(separator.isInitTransient);
  }

  /**
   * Selected initial volumes survive the normal Java serialization path.
   *
   * @throws Exception if serialization or reconstruction fails
   */
  @Test
  void selectedPhaseVolumesSurviveSerialization() throws Exception {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    model.separator.setInitialLiquidPhaseVolumes(45.0, 33.0);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(model.separator);
    }
    ThreePhaseSeparator restored;
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      restored = (ThreePhaseSeparator) input.readObject();
    }
    assertNotNull(restored);
    assertEquals(45.0, restored.getInitialOilVolumeM3());
    assertEquals(33.0, restored.getInitialAqueousVolumeM3());
    restored.initializeTransientCalculation();
    assertEquals(33.0, restored.getThermoSystem().getPhase("aqueous").getVolume("m3"), 1.0e-3);
  }

  /** Given heights become the volumes of the circle segments, and the vessel starts with those heights. */
  @Test
  void initialLevelsFillTheHorizontalVesselToTheGivenHeights() {
    ThreePhaseSeparator separator = ThreePhaseSeparatorPadInventoryTest.createCase().separator;
    separator.setInitialLiquidLevels(1.8, 1.0);
    double radius = 1.8;
    double depth = radius - 1.0;
    double waterVolume = 14.0
        * (radius * radius * Math.acos(depth / radius) - depth * Math.sqrt(radius * radius - depth * depth));
    double halfVessel = 14.0 * Math.PI * radius * radius / 2.0;
    assertEquals(waterVolume, separator.getInitialAqueousVolumeM3(), 1.0e-9);
    assertEquals(halfVessel - waterVolume, separator.getInitialOilVolumeM3(), 1.0e-9);
    separator.initializeTransientCalculation();
    assertEquals(1.8, separator.getOilLevel(), 1.0e-3);
    assertEquals(1.0, separator.getWaterLevel(), 1.0e-3);
    assertEquals(0.5, separator.getLiquidLevel(), 1.0e-3);
    assertThrows(IllegalStateException.class, () -> separator.setInitialLiquidLevels(1.8, 1.0));
  }

  /** A vertical vessel uses its cross-section, up to its length. */
  @Test
  void initialLevelsOfAVerticalVesselUseTheCrossSection() {
    ThreePhaseSeparator separator = new ThreePhaseSeparator("vertical");
    separator.setOrientation("vertical");
    separator.setInternalDiameter(2.0);
    separator.setSeparatorLength(6.0);
    separator.setInitialLiquidLevels(3.0, 1.0);
    assertEquals(2.0 * Math.PI, separator.getInitialOilVolumeM3(), 1.0e-9);
    assertEquals(Math.PI, separator.getInitialAqueousVolumeM3(), 1.0e-9);
  }

  /** Heights outside the vessel or in the wrong order leave the earlier selection in place. */
  @Test
  void impossibleInitialLevelsAreRefused() {
    ThreePhaseSeparator separator = new ThreePhaseSeparator("levels");
    separator.setInternalDiameter(2.0);
    separator.setSeparatorLength(6.0);
    separator.setInitialLiquidLevels(1.0, 0.0);
    assertEquals(0.0, separator.getInitialAqueousVolumeM3());
    double[][] wrong = {{0.5, 0.6}, {2.0, 0.5}, {1.0, -0.1}, {Double.NaN, 0.5}, {1.0, Double.NaN},
        {Double.POSITIVE_INFINITY, 0.5}};
    for (double[] levels : wrong) {
      assertThrows(IllegalArgumentException.class, () -> separator.setInitialLiquidLevels(levels[0], levels[1]));
    }
    assertEquals(3.0 * Math.PI, separator.getInitialOilVolumeM3(), 1.0e-9);
  }

  /**
   * Compare every component, pressure, temperature and energy without relying on an aggregate mass cancellation.
   *
   * @param expected original thermodynamic state
   * @param actual restored state
   */
  private static void assertInventoriesEqual(SystemInterface expected, SystemInterface actual) {
    assertEquals(expected.getPressure(), actual.getPressure(), 0.0);
    assertEquals(expected.getTemperature(), actual.getTemperature(), 0.0);
    assertEquals(expected.getInternalEnergy(), actual.getInternalEnergy(), 1.0e-8);
    for (int component = 0; component < expected.getNumberOfComponents(); component++) {
      assertEquals(expected.getComponent(component).getNumberOfmoles(),
          actual.getComponent(component).getNumberOfmoles(), 1.0e-12);
    }
  }
}
