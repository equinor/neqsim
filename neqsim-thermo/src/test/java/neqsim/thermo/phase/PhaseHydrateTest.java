package neqsim.thermo.phase;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.flashops.TPHydrateFlash;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class PhaseHydrateTest {
  static PhaseHydrate p;

  @BeforeEach
  void setUp() {
    p = new PhaseHydrate();
  }

  @Test
  void testAddcomponent() {
    Assertions.assertEquals(0, p.getNumberOfComponents());

    p.addComponent("ethane", 0, 0, 0);
    Assertions.assertEquals(1, p.getNumberOfComponents());

    p.addComponent("methane", 0, 0, 1);
    Assertions.assertEquals(2, p.getNumberOfComponents());
  }

  /**
   * A fixed sII flash must use the host-water lattice for the hydrate volume in either component order.
   *
   * @throws Exception if the flash or the volume calculation fails
   */
  @Test
  void fixedStructureVolumeIsIndependentOfWaterPosition() throws Exception {
    double[] volume = new double[2];
    for (int waterIndex = 0; waterIndex <= 1; waterIndex++) {
      SystemSrkCPAstatoil fluid = new SystemSrkCPAstatoil(280.0, 50.0);
      fluid.addComponent(waterIndex == 0 ? "water" : "methane", waterIndex == 0 ? 5.0 : 95.0);
      fluid.addComponent(waterIndex == 1 ? "water" : "methane", waterIndex == 1 ? 5.0 : 95.0);
      fluid.setMixingRule(10);
      fluid.setHydrateCheck(true);
      new ThermodynamicOperations(fluid).hydrateFormationTemperature(2);
      PhaseHydrate hydrate = (PhaseHydrate) fluid.getPhases()[4];
      Assertions.assertEquals(1, ((ComponentHydrate) hydrate.getComponent("water")).getHydrateStructure());
      volume[waterIndex] = hydrate.molarVolume(fluid.getPressure(), fluid.getTemperature(), 0.0, 0.0,
          PhaseType.HYDRATE);
      // A mole of sII unit cells contains 136 mol water, 16 small cages and 8 large cages.
      double guestMoles = 16.0 * hydrate.getCavityOccupancy("methane", 2, 0)
          + 8.0 * hydrate.getCavityOccupancy("methane", 2, 1);
      // Near 273 K the empty sII lattice occupies about 22.57 cm3 per mole of host water.
      double cellVolumeM3 = 136.0 * 22.57e-6;
      double molarVolume = cellVolumeM3 / (136.0 + guestMoles);
      double molarVolumeCm3 = molarVolume * 1.0e6;
      double density = (136.0 * 0.01801528 + guestMoles * 0.016043) / cellVolumeM3;
      Assertions.assertEquals(molarVolume, volume[waterIndex] * 1.0e-5, molarVolume * 0.005);
      Assertions.assertEquals(volume[waterIndex], hydrate.getMolarVolume(), 1.0e-12);
      Assertions.assertEquals(molarVolumeCm3, hydrate.getMolarVolume("cm3/mol"), molarVolumeCm3 * 0.005);
      Assertions.assertEquals(density, hydrate.getDensity("kg/m3"), density * 0.005);
      Assertions.assertEquals(1.0 / hydrate.getMolarVolume("m3/mol"), hydrate.getDensity("mol/m3"), 1.0e-8);
    }
    Assertions.assertEquals(volume[0], volume[1], 1.0e-8);
  }

  /** Verifies bulk hydrate density from the independently flashed component inventories and the phase volume. */
  @Test
  void bulkHydrateMassAndVolumeCloseInMultiphaseReporting() {
    SystemSrkEos fluid = new SystemSrkEos(283.15, 100.0);
    fluid.addComponent("methane", 79.0);
    fluid.addComponent("ethane", 10.10);
    fluid.addComponent("propane", 2.050);
    fluid.addComponent("water", 10.0);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    new TPHydrateFlash(fluid).run();
    PhaseInterface hydrate = fluid.getPhase(PhaseType.HYDRATE);
    double massKg = 0.0;
    for (int i = 0; i < hydrate.getNumberOfComponents(); i++) {
      massKg += hydrate.getComponent(i).getNumberOfMolesInPhase() * hydrate.getComponent(i).getMolarMass();
    }
    fluid.initPhysicalProperties("density");
    double volume = hydrate.getVolume("m3");
    Assertions.assertTrue(volume > 0.0);
    Assertions.assertEquals(massKg / volume, hydrate.getDensity("kg/m3"), 1e-5);
    Assertions.assertEquals(massKg / volume, hydrate.getPhysicalProperties().getDensity(), 1e-5);
    Assertions.assertEquals(volume, hydrate.getCorrectedVolume(), 1e-11);
    double fluidVolume = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      if (fluid.getPhase(i).getType() != PhaseType.HYDRATE) {
        fluidVolume += fluid.getPhase(i).getVolume("m3");
      }
    }
    Assertions.assertEquals(volume, fluid.getVolume("m3") - fluidVolume, 1e-11);
  }

  /** A legacy ice lattice has no hydrate guest cages. */
  @Test
  void iceVolumeUsesOnlyHostWater() {
    p.addComponent("water", 1.0, 1.0, 0);
    p.setTemperature(273.15);
    ((ComponentHydrate) p.getComponent("water")).setHydrateStructure(-1);
    Assertions.assertEquals(19.6522, p.getMolarVolume("cm3/mol"), 1.0e-8);
    Assertions.assertEquals(917.0, p.getDensity("kg/m3"), 1.0);
  }
}
