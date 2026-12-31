package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Regression for the saturated propane inventory in EvenSol/NeqSim-Colab#452. */
class PureFluidSeparatorInventoryTest {
  @ParameterizedTest
  @ValueSource(doubles = {0.5, 0.1, 0.01})
  void halfFullVesselRetainsItsOwnPhaseSplit(double timeStep) {
    SystemInterface fluid = new SystemSrkEos(278.15, 10.0);
    fluid.addComponent("propane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();

    ThrottlingValve inlet = new ThrottlingValve("inlet", feed);
    inlet.setOutletPressure(3.0, "bara");
    inlet.setPercentValveOpening(50.0);
    Separator separator = new Separator("separator", inlet.getOutletStream());
    separator.setSeparatorLength(2.0);
    separator.setInternalDiameter(1.0);
    ThrottlingValve gas = new ThrottlingValve("gas", separator.getGasOutStream());
    ThrottlingValve liquid = new ThrottlingValve("liquid", separator.getLiquidOutStream());
    for (ThrottlingValve valve : new ThrottlingValve[] {gas, liquid}) {
      valve.setOutletPressure(1.4, "bara");
      valve.setPercentValveOpening(50.0);
    }
    ProcessSystem process = new ProcessSystem("propane");
    process.add(inlet);
    process.add(separator);
    process.add(gas);
    process.add(liquid);
    process.run();
    inlet.setCalculateSteadyState(false);
    separator.setCalculateSteadyState(false);
    gas.setCalculateSteadyState(false);
    liquid.setCalculateSteadyState(false);
    process.setTimeStep(timeStep);

    // Half the cylinder volume belongs to each phase. The molar split is
    // density dependent and must not be copied from the flowing inlet.
    double vesselVolume = Math.PI * 0.5 * 0.5 * 2.0;
    for (int step = 0; step < 2; step++) {
      process.runTransient();
      SystemInterface inventory = separator.getThermoSystem();
      assertEquals(2, inventory.getNumberOfPhases());
      assertEquals(vesselVolume, inventory.getVolume("m3"), 1.0e-6);
      assertEquals(vesselVolume / 2.0, inventory.getPhase("gas").getVolume("m3"), 1.0e-6);
      assertTrue(inventory.getBeta() < inlet.getOutletStream().getFluid().getBeta());
      assertEquals(3.0, separator.getPressure(), 1.0e-6);
      assertEquals(0.5, separator.getLiquidLevel(), 1.0e-6);
    }

    // Drawing more vapour changes the saturation pressure. Closing U alone
    // would hold P at 3 bar while the reconstructed volume drifts.
    gas.setPercentValveOpening(60.0);
    for (int step = 0; step < 20; step++) {
      process.runTransient();
      assertEquals(vesselVolume, separator.getThermoSystem().getVolume("m3"), 2.0e-8);
    }
    assertTrue(separator.getPressure() < 3.0);
  }
}
