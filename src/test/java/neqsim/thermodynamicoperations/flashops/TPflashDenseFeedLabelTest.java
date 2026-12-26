package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that the label of a dense near-critical feed does not decide whether the flash finds a phase split.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TPflashDenseFeedLabelTest {

  /**
   * Flash a sour gas next to its phase boundary and compare with the Gibbs energy of the known stable split.
   *
   * @param model equation of state
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param multiphase true for the explicit multiphase flash
   * @param stableGibbsEnergy Gibbs energy of the stable two-phase state in J
   */
  @ParameterizedTest
  @CsvSource({"PR, 232.5, 85.0, false, 4331.00696748", "PR, 255.0, 105.0, false, 5827.84016217",
      "PR, 214.0, 62.0, false, 2960.67067525", "PR, 243.0, 92.0, true, 5033.46574877",
      "PR, 249.0, 97.0, true, 5426.46219846", "SRK, 262.5, 115.0, false, 6413.68574413",
      "SRK, 227.0, 83.0, true, 4012.23132270"})
  void denseSourFeedFindsTheStableSplit(String model, double temperature, double pressure, boolean multiphase,
      double stableGibbsEnergy) {
    SystemInterface fluid;
    if ("PR".equals(model)) {
      fluid = new SystemPrEos(temperature, pressure);
    } else {
      fluid = new SystemSrkEos(temperature, pressure);
    }
    fluid.addComponent("methane", 0.499);
    fluid.addComponent("CO2", 0.0987);
    fluid.addComponent("H2S", 0.4023);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(multiphase);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(1);

    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(stableGibbsEnergy, fluid.getGibbsEnergy(), 1.0e-4);
    for (int i = 0; i < 3; i++) {
      ComponentInterface light = fluid.getPhase(0).getComponent(i);
      ComponentInterface heavy = fluid.getPhase(1).getComponent(i);
      double first = light.getx() * light.getFugacityCoefficient();
      double second = heavy.getx() * heavy.getFugacityCoefficient();
      assertEquals(0.0, Math.log(first / second), 1.0e-6);
    }
  }

  /** Gas and oil may swap while a dense phase converges, but an aqueous phase or a root switch may not appear. */
  @Test
  void activeSetAllowsOnlyADensityDrivenLabelChange() {
    SystemInterface fluid = new SystemPrEos(232.5, 85.0);
    fluid.addComponent("methane", 0.6);
    fluid.addComponent("H2S", 0.4);
    fluid.setNumberOfPhases(2);
    PhaseType[] reference = {PhaseType.GAS, PhaseType.OIL};

    fluid.getPhase(0).setType(PhaseType.OIL);
    fluid.getPhase(1).setType(PhaseType.OIL);
    assertTrue(TPflash.preservesTwoPhaseActiveSet(fluid, reference));

    fluid.getPhase(1).setType(PhaseType.AQUEOUS);
    assertFalse(TPflash.preservesTwoPhaseActiveSet(fluid, reference));
    fluid.getPhase(1).setType(PhaseType.OIL);
    fluid.getPhase(0).setType(PhaseType.LIQUID);
    assertFalse(TPflash.preservesTwoPhaseActiveSet(fluid, reference));
  }
}
