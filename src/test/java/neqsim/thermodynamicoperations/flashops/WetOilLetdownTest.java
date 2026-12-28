package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Stabilisation train pressure sweep from NeqSim-Colab issue 604.
 *
 * @author NeqSim
 * @version 1.0
 */
class WetOilLetdownTest {
  private SystemInterface separatorOil() {
    SystemInterface fluid = new SystemSrkEos(373.15, 280.0);
    String[] names = {"nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane", "i-pentane",
        "n-pentane", "n-hexane"};
    double[] moles = {0.45, 1.20, 38.0, 6.5, 5.2, 1.0, 2.6, 1.1, 1.5, 2.0};
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], moles[i]);
    }
    fluid.addTBPfraction("C7", 3.6, 0.0960, 0.738);
    fluid.addTBPfraction("C8", 3.9, 0.1070, 0.765);
    fluid.addTBPfraction("C9", 3.0, 0.1210, 0.781);
    fluid.addPlusFraction("C10", 29.95, 0.290, 0.872);
    fluid.getCharacterization().setLumpingModel("PVTlumpingModel");
    fluid.getCharacterization().getLumpingModel().setNumberOfLumpedComponents(5);
    fluid.getCharacterization().characterisePlusFraction();
    fluid.addComponent("water", 1.0e-6);
    fluid.setMixingRule(2);
    fluid.useVolumeCorrection(true);
    fluid.setMolarComposition(new double[] {4.42095e-05, 0.00298033, 0.0253311, 0.0372493, 0.0865088, 0.0263693,
        0.0753858, 0.0304274, 0.0386733, 0.0378242, 0.0577769, 0.0610878, 0.0466432, 0.186778, 0.111888, 0.0752262,
        0.0560123, 0.0347628, 0.00903093});
    fluid.setMultiPhaseCheck(true);
    fluid.setTemperature(363.15);
    fluid.setPressure(12.0);
    return fluid;
  }

  @Test
  void wetOilRetainsGasAndClosesEnthalpyAcrossPressureSweep() {
    SystemInterface oil = separatorOil();
    // Rounded two-phase control temperatures in Celsius from the reproducer, used only for this feed.
    double[] temperatures = {80.37, 80.05, 79.72, 79.37, 79.00, 78.60, 78.18};
    for (int i = 0; i < temperatures.length; i++) {
      double pressure = (19 - i) / 10.0;
      Stream feed = new Stream("MP oil", oil.clone());
      feed.setFlowRate(1000.0, "mole/sec");
      feed.run();
      double enthalpy = feed.getFluid().getEnthalpy();
      ThrottlingValve valve = new ThrottlingValve("let-down", feed);
      valve.setOutletPressure(pressure, "bara");
      valve.run();
      SystemInterface outlet = valve.getOutletStream().getFluid();
      assertTrue(outlet.doMultiPhaseCheck());
      assertEquals(pressure, outlet.getPressure(), 1.0e-10);
      assertEquals(temperatures[i], outlet.getTemperature("C"), 0.01);
      assertEquals(enthalpy, outlet.getEnthalpy(), 1.0e-8 * Math.abs(enthalpy));
      assertEquals(2, outlet.getNumberOfPhases());
      assertTrue(outlet.hasPhaseType("gas") && outlet.hasPhaseType("oil"));
      assertTrue(TPflash.isBalancedEquilibriumCandidate(outlet));
    }
  }
}
