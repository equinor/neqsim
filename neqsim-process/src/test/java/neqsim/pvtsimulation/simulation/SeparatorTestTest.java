package neqsim.pvtsimulation.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class SeparatorTestTest {
  @Test
  void testRunCalc() {
    SystemInterface tempSystem = new SystemSrkEos(298.0, 300.0);
    tempSystem.addComponent("nitrogen", 0.64);
    tempSystem.addComponent("CO2", 3.53);
    tempSystem.addComponent("methane", 70.78);
    tempSystem.addComponent("ethane", 8.94);
    tempSystem.addComponent("propane", 5.05);
    tempSystem.addComponent("i-butane", 0.85);
    tempSystem.addComponent("n-butane", 1.68);
    tempSystem.addComponent("i-pentane", 0.62);
    tempSystem.addComponent("n-pentane", 0.79);
    tempSystem.addComponent("n-hexane", 0.83);
    tempSystem.addTBPfraction("C7", 1.06, 92.2 / 1000.0, 0.7324);
    tempSystem.addTBPfraction("C8", 1.06, 104.6 / 1000.0, 0.7602);
    tempSystem.addTBPfraction("C9", 0.79, 119.1 / 1000.0, 0.7677);
    tempSystem.addTBPfraction("C10", 0.57, 133.0 / 1000.0, 0.79);
    tempSystem.addTBPfraction("C11", 0.38, 155.0 / 1000.0, 0.795);
    tempSystem.addTBPfraction("C12", 0.37, 162.0 / 1000.0, 0.806);
    tempSystem.addTBPfraction("C13", 0.32, 177.0 / 1000.0, 0.824);
    tempSystem.addTBPfraction("C14", 0.27, 198.0 / 1000.0, 0.835);
    tempSystem.addTBPfraction("C15", 0.23, 202.0 / 1000.0, 0.84);
    tempSystem.addTBPfraction("C16", 0.19, 215.0 / 1000.0, 0.846);
    tempSystem.addTBPfraction("C17", 0.17, 234.0 / 1000.0, 0.84);
    tempSystem.addTBPfraction("C18", 0.13, 251.0 / 1000.0, 0.844);
    tempSystem.addTBPfraction("C19", 0.13, 270.0 / 1000.0, 0.854);
    tempSystem.addPlusFraction("C20", 10.62, 381.0 / 1000.0, 0.88);
    tempSystem.getCharacterization().characterisePlusFraction();
    tempSystem.createDatabase(true);
    tempSystem.setMixingRule(2);

    // Preserve the original unshifted EOS reference for this characterized oil.
    tempSystem.useVolumeCorrection(false);
    SeparatorTest sepSim = new SeparatorTest(tempSystem);
    double[] temps = {313.15, 313.15, 313.15, 313.15, 313.15, 313.15, 313.15};
    double[] pres = {500, 400, 200, 100, 50.0, 5.0, ThermodynamicConstantsInterface.referencePressure};
    sepSim.setSeparatorConditions(temps, pres);
    sepSim.runCalc();

    assertEquals(1.1224612120760051, sepSim.getBofactor()[4], 0.0001);
  }

  /** Verifies stock-tank properties against a separate flash of the oil carried from the final separator. */
  @Test
  void testStockTankFlashesCarriedOil() {
    double stageTemperature = 350.0;
    double stagePressure = 50.0;
    SystemInterface feed = new SystemSrkEos(stageTemperature, stagePressure);
    feed.addComponent("methane", 0.70);
    feed.addComponent("nC10", 0.30);
    feed.setMixingRule(2);

    SystemInterface stage = feed.clone();
    new ThermodynamicOperations(stage).TPflash();
    assertTrue(stage.hasPhaseType("gas") && stage.hasPhaseType("oil"));
    SystemInterface stockTank = stage.phaseToSystem("oil");
    stockTank.setPressure(ThermodynamicConstantsInterface.referencePressure);
    stockTank.setTemperature(288.15);
    new ThermodynamicOperations(stockTank).TPflash();
    stockTank.initPhysicalProperties();
    assertTrue(stockTank.hasPhaseType("gas") && stockTank.hasPhaseType("oil"));

    SeparatorTest test = new SeparatorTest(feed);
    test.setSeparatorConditions(new double[] {stageTemperature}, new double[] {stagePressure});
    test.runCalc();

    assertEquals(stockTank.getPhase("oil").getDensity("kg/m3"), test.getStockTankOilDensity(), 1e-6);
    assertEquals(stockTank.getPhase("gas").getMolarMass() * 1000.0 / ThermodynamicConstantsInterface.molarMassAir,
        test.getStockTankGasGravity(), 1e-9);
    stage.initPhysicalProperties();
    assertEquals(oilVolume(stage) / oilVolume(stockTank), test.getBofactor()[0], 1e-8);
  }

  private static double oilVolume(SystemInterface fluid) {
    PhaseInterface oil = fluid.getPhase("oil");
    return oil.getNumberOfMolesInPhase() * oil.getMolarMass() / oil.getDensity("kg/m3");
  }

  /** Recombined PR fluid from the four-stage reservoir GOR example (NeqSim-Colab #350). */
  private static SystemInterface recombinedOil(boolean shift) {
    SystemInterface fluid = new SystemPrEos(363.15, 300.0);
    String[] names = {"nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane", "i-pentane",
        "n-pentane", "n-hexane"};
    double[] oil = {0, 0, 4, 1.5, 2, 1, 2.5, 1.5, 2, 4};
    double[] gas = {0.5, 1.5, 78, 10, 6, 1, 2, 0.5, 0.5, 0};
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], oil[i] + 1.72189546 * gas[i]);
    }
    fluid.addTBPfraction("C7", 9, 0.096, 0.738);
    fluid.addTBPfraction("C8", 9, 0.107, 0.765);
    fluid.addTBPfraction("C9", 7.5, 0.121, 0.781);
    fluid.addTBPfraction("C10-C14", 22, 0.165, 0.815);
    fluid.addTBPfraction("C15-C19", 14, 0.235, 0.850);
    fluid.addTBPfraction("C20-C29", 12, 0.330, 0.880);
    fluid.addTBPfraction("C30+", 8, 0.520, 0.930);
    fluid.setMixingRule(2);
    fluid.useVolumeCorrection(shift);
    return fluid;
  }

  @Test
  void stageRatiosMatchMassAndStandardMoles() {
    for (boolean shift : new boolean[] {true, false}) {
      SystemInterface stage = recombinedOil(shift);
      SeparatorTest test = new SeparatorTest(stage.clone());
      double[] temperatures = {333.15, 323.15, 318.15, 288.15};
      double[] pressures = {70, 20, 5, 1.01325};
      test.setSeparatorConditions(temperatures, pressures);
      test.runCalc();

      double[] gas = new double[4];
      double[] oil = new double[4];
      for (int i = 0; i < pressures.length; i++) {
        stage.setTemperature(temperatures[i]);
        stage.setPressure(pressures[i]);
        new ThermodynamicOperations(stage).TPflash();
        stage.initPhysicalProperties();
        gas[i] = stage.getPhase("gas").getNumberOfMolesInPhase() * ThermodynamicConstantsInterface.R * 288.15
            / 101325.0;
        oil[i] = oilVolume(stage);
        stage = stage.phaseToSystem("oil");
      }
      for (int i = 0; i < pressures.length; i++) {
        assertEquals(gas[i] / oil[3], test.getGOR()[i], 1e-5, "GOR at stage " + i);
        assertEquals(oil[i] / oil[3], test.getBofactor()[i], 1e-7, "Bo at stage " + i);
      }
      assertEquals(shift ? 180.00005 : 172.85073, java.util.Arrays.stream(test.getGOR()).sum(), 0.002);
    }
  }

  @Test
  void liquidOnlyStageStillHasFormationVolumeFactor() {
    SystemInterface feed = new SystemPrEos(288.15, 1.01325);
    feed.addComponent("nC10", 1.0);
    feed.setMixingRule(2);
    SeparatorTest test = new SeparatorTest(feed);
    test.setSeparatorConditions(new double[] {288.15}, new double[] {1.01325});
    test.runCalc();
    assertEquals(0.0, test.getGOR()[0]);
    assertTrue(Double.isNaN(test.getGasGravity()[0]));
    assertEquals(1.0, test.getBofactor()[0], 1e-9);
  }
}
