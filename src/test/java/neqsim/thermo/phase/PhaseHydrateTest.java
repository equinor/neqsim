package neqsim.thermo.phase;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.system.SystemSrkCPAstatoil;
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
    }
    Assertions.assertEquals(volume[0], volume[1], 1.0e-8);
  }
}
