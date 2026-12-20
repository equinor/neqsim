package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Wet stabilized oil from NeqSim-Colab issue 578, spanning the onset of a third phase. */
class WetOilBubblePointTest {
  private static final double TEMPERATURE = 346.5238256559073;

  /**
   * Builds the reported feed with water carry-over and trace oxygenates.
   *
   * @param offset temperature change in K
   * @return fluid at 1.8 bara
   */
  private SystemInterface wetOil(double offset) {
    SystemInterface fluid = new SystemSrkCPAstatoil(TEMPERATURE + offset, 1.8);
    for (String name : new String[] {"nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane",
        "i-pentane", "n-pentane", "n-hexane"}) {
      fluid.addComponent(name, 1.0);
    }
    fluid.addTBPfraction("C7", 1.0, 0.096, 0.738);
    fluid.addTBPfraction("C8", 1.0, 0.107, 0.765);
    fluid.addTBPfraction("C9", 1.0, 0.121, 0.781);
    fluid.addTBPfraction("C10-C14", 1.0, 0.165, 0.815);
    fluid.addTBPfraction("C15-C19", 1.0, 0.237, 0.845);
    fluid.addTBPfraction("C20-C29", 1.0, 0.330, 0.875);
    fluid.addTBPfraction("C30+", 1.0, 0.520, 0.930);
    fluid.addComponent("water", 1.0);
    fluid.addComponent("MEG", 1.0);
    fluid.addComponent("methanol", 1.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setMolarComposition(
        new double[] {2.677305866e-07, 0.0001003488726, 0.0004392525147, 0.002672454469, 0.01828610599, 0.008850037062,
            0.03299064706, 0.02227345468, 0.0350728325, 0.05687721938, 0.08365830854, 0.08815098584, 0.07353836389,
            0.220677321, 0.1366100998, 0.1050846923, 0.06305081538, 0.0511398961, 0.0004043915629, 0.0001225052505});
    return fluid;
  }

  /**
   * Duplicate oil trials must retain their combined inventory. A genuine vapour must survive.
   *
   * @param offset temperature change in K
   */
  @ParameterizedTest
  @ValueSource(doubles = {-1.0, -0.5, -0.4, -0.3, -0.2, -0.1, 0.0, 0.01, 0.1})
  void conservesEachFeedComponent(double offset) {
    SystemInterface fluid = wetOil(offset);
    double[] feed = fluid.getMolarComposition();
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(offset == 0.1, fluid.hasPhaseType(PhaseType.GAS));
    assertEquals(0.9525, fluid.getPhase("oil").getBeta(), 0.0002);
    assertEquals(0.0475, fluid.getPhase("aqueous").getBeta(), 0.0002);
    for (int i = 0; i < feed.length; i++) {
      double recovered = 0.0;
      for (int p = 0; p < fluid.getNumberOfPhases(); p++) {
        recovered += fluid.getBeta(p) * fluid.getPhase(p).getComponent(i).getx();
      }
      assertEquals(feed[i], recovered, 1.0e-9, fluid.getComponent(i).getComponentName());
    }
  }

  /**
   * Pressure increase from 1.8 to 6 bara must consume shaft work without a large temperature jump.
   *
   * @param offset temperature change in K
   */
  @ParameterizedTest
  @ValueSource(doubles = {-0.3, 0.0})
  void pumpConsumesPower(double offset) {
    Stream feed = new Stream("oil", wetOil(offset));
    feed.setFlowRate(271000.0, "kg/hr");
    feed.run();
    Pump pump = new Pump("pump", feed);
    pump.setOutletPressure(6.0);
    pump.run();
    assertTrue(pump.getPower("kW") > 0.0);
    assertEquals(feed.getTemperature("K"), pump.getOutletStream().getTemperature("K"), 0.5);
    assertEquals(271000.0, pump.getOutletStream().getFlowRate("kg/hr"), 1.0e-4);
  }
}
