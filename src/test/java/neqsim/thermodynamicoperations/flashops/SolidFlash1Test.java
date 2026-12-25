package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class SolidFlash1Test extends neqsim.NeqSimTest {
  /**
   * Check trace CO2 precipitation against the independent solid-enabled TP flash across the LNG freezing onset.
   *
   * @param temperature temperature in kelvin
   */
  @ParameterizedTest
  @ValueSource(doubles = {90.0, 100.0, 106.0, 110.0, 111.0, 112.0})
  void traceCarbonDioxideInLiquidCarrier(double temperature) {
    SystemInterface fluid = new SystemSrkEos(temperature, 5.0);
    double co2 = 200.0e-6;
    fluid.addComponent("nitrogen", 0.02 * (1.0 - co2));
    fluid.addComponent("methane", 0.91 * (1.0 - co2));
    fluid.addComponent("ethane", 0.055 * (1.0 - co2));
    fluid.addComponent("propane", 0.015 * (1.0 - co2));
    fluid.addComponent("CO2", co2);
    fluid.setMixingRule(2);
    fluid.setSolidPhaseCheck("CO2");
    SystemInterface reference = fluid.clone();
    new ThermodynamicOperations(reference).TPflash();
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    for (int repeat = 0; repeat < 2; repeat++) {
      ops.TPSolidflash();
      assertConserved(fluid);
      assertEquals(temperature < 112.0, fluid.hasPhaseType(PhaseType.SOLID));
      assertEquals(reference.getNumberOfPhases(), fluid.getNumberOfPhases());
      if (temperature < 112.0) {
        PhaseInterface solid = fluid.getPhase(PhaseType.SOLID);
        PhaseInterface liquid = fluid.getPhase(0);
        assertEquals(PhaseType.OIL, liquid.getType());
        assertTrue(solid.getBeta() > 0.0 && solid.getBeta() < co2);
        assertEquals(reference.getPhase(PhaseType.SOLID).getBeta(), solid.getBeta(), 1.0e-9);
        double ratio = liquid.getComponent("CO2").getx() * liquid.getComponent("CO2").getFugacityCoefficient()
            / solid.getComponent("CO2").getFugacityCoefficient();
        assertEquals(0.0, Math.log(ratio), 1.0e-10);
      }
    }
  }

  /**
   * Two components cannot hold a solid and two fluid phases at a freely chosen temperature and pressure. The flash must
   * return one fluid and the solid with a closed balance, and entropy must follow temperature smoothly.
   */
  @Test
  void binaryFeedKeepsOneFluidPhaseBesideTheSolid() {
    double previousEntropy = Double.NaN;
    double previousEnthalpy = Double.NaN;
    for (double temperature : new double[] {142.4400, 142.4425, 142.4450, 142.4475, 142.4500}) {
      SystemInterface fluid = new SystemSrkEos(temperature, 2.5);
      fluid.addComponent("methane", 0.5);
      fluid.addComponent("CO2", 0.5);
      fluid.setMixingRule("classic");
      fluid.setSolidPhaseCheck("CO2");
      fluid.setMultiPhaseCheck(true);
      new ThermodynamicOperations(fluid).TPSolidflash();
      fluid.init(3);

      assertConserved(fluid);
      assertEquals(2, fluid.getNumberOfPhases());
      assertTrue(fluid.hasPhaseType(PhaseType.SOLID));
      double entropy = fluid.getEntropy("J/kgK");
      double enthalpy = fluid.getEnthalpy("J/kg");
      if (Double.isFinite(previousEntropy)) {
        assertEquals(0.0318, entropy - previousEntropy, 0.002);
        // dH = T dS along an isobar of equilibrium states, also while the amount of solid changes.
        assertEquals((enthalpy - previousEnthalpy) / temperature, entropy - previousEntropy, 1.0e-4);
      }
      previousEntropy = entropy;
      previousEnthalpy = enthalpy;
    }
  }

  @ParameterizedTest
  @ValueSource(doubles = {308.15, 318.15})
  void selectedSulfurConservesTraceTbpInventories(double temperature) {
    SystemInterface fluid = sulfurWithTraceTbp();
    fluid.setTemperature(temperature);
    new ThermodynamicOperations(fluid).TPSolidflash();

    assertTrue(fluid.hasPhaseType(PhaseType.SOLID));
    assertSulfurSelection(fluid);
    assertConserved(fluid);
    assertEquals(0.002, fluid.getComponent("S8").getNumberOfmoles(), 1e-14);
    assertEquals(1e-7, fluid.getComponent("heavy1_PC").getNumberOfmoles(), 1e-16);
    assertEquals(1e-9, fluid.getComponent("heavy2_PC").getNumberOfmoles(), 1e-18);
    PhaseInterface solid = fluid.getPhase(PhaseType.SOLID);
    assertEquals(1.0, solid.getComponent("S8").getx(), 1e-12);
    assertEquals(0.0, solid.getComponent("heavy1_PC").getx(), 1e-12);
    assertEquals(0.0, solid.getComponent("heavy2_PC").getx(), 1e-12);

    PhaseInterface gas = fluid.getPhase(PhaseType.GAS);
    SystemInterface extracted = fluid.phaseToSystem("gas");
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      assertEquals(gas.getComponent(i).getNumberOfMolesInPhase(), extracted.getComponent(i).getNumberOfmoles(), 1e-12);
    }
    assertConserved(extracted);
  }

  @Test
  void repeatedSelectedSulfurFlashPreservesSelectionAndInventories() {
    SystemInterface fluid = sulfurWithTraceTbp();
    SolidFlash1 flash = new SolidFlash1(fluid);
    for (int run = 0; run < 3; run++) {
      flash.run();
      assertSulfurSelection(fluid);
      assertConserved(fluid);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void unsupportedCompetingSolidsDoNotCreateAliasedPhases(boolean checkAllSolids) {
    SystemInterface fluid = sulfurWithTraceTbp();
    fluid.setTemperature(250.0);
    if (checkAllSolids) {
      fluid.setSolidPhaseCheck(true);
    } else {
      fluid.setSolidPhaseCheck("water");
    }
    UnsupportedOperationException failure = assertThrows(UnsupportedOperationException.class,
        () -> new ThermodynamicOperations(fluid).TPSolidflash());
    assertTrue(failure.getMessage().contains("multiple solid"));
    assertFalse(fluid.hasPhaseType(PhaseType.SOLID));
    assertConserved(fluid);
  }

  @ParameterizedTest
  @ValueSource(strings = {"water", "heavy1_PC"})
  void multipleSelectedComponentsWithOneStableSolidAreSupported(String otherSolid) {
    SystemInterface fluid = sulfurWithTraceTbp();
    fluid.setSolidPhaseCheck(otherSolid);
    new ThermodynamicOperations(fluid).TPSolidflash();
    assertTrue(fluid.getComponent(otherSolid).doSolidCheck());
    assertTrue(fluid.getComponent("S8").doSolidCheck());
    assertEquals(1.0, fluid.getPhase(PhaseType.SOLID).getComponent("S8").getx(), 1e-12);
    assertConserved(fluid);
  }

  @Test
  void sulfurPrecipitationDocumentationExample() {
    SystemInterface gas = new SystemSrkEos(273.15 + 50.0, 150.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("H2S", 0.05);
    gas.addComponent("S8", 1e-8);
    gas.setMixingRule(2);
    gas.setMultiPhaseCheck(true);
    gas.setSolidPhaseCheck("S8");
    ThermodynamicOperations ops = new ThermodynamicOperations(gas);
    ops.TPSolidflash();
    assertEquals(gas.hasPhaseType(PhaseType.SOLID), gas.hasPhaseType("solid"));
    assertSulfurSelection(gas);
    assertConserved(gas);
  }

  @Test
  void unselectedSulfurDoesNotPrecipitate() {
    SystemInterface fluid = sulfurWithTraceTbp();
    fluid.setSolidPhaseCheck(false);
    fluid.setSolidPhaseCheck("methane");
    new ThermodynamicOperations(fluid).TPSolidflash();
    assertFalse(fluid.hasPhaseType(PhaseType.SOLID));
    assertFalse(fluid.getComponent("S8").doSolidCheck());
    assertConserved(fluid);
  }

  @Test
  void explicitSolidFlashWithoutSelectionStillChecksSolids() {
    SystemInterface fluid = new SystemSrkEos(190.0, 1.0);
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPSolidflash();
    assertTrue(fluid.hasPhaseType(PhaseType.SOLID));
    assertConserved(fluid);
  }

  @ParameterizedTest
  @CsvSource({"160.0, 1.0", "180.0, 1.0", "190.0, 1.0", "141.0, 5.0"})
  void warmSourceCloneCo2PrecipitationConservesMethane(double temperature, double pressure) {
    SystemInterface source = new SystemSrkEos(300.0, 60.0);
    source.addComponent("methane", 0.1);
    source.addComponent("CO2", 0.9);
    source.setMixingRule("classic");
    new ThermodynamicOperations(source).TPflash();
    SystemInterface fluid = source.clone();
    fluid.setTemperature(temperature);
    fluid.setPressure(pressure);
    fluid.setMultiPhaseCheck(true);
    fluid.setSolidPhaseCheck("CO2");

    new ThermodynamicOperations(fluid).TPSolidflash();

    assertTrue(fluid.hasPhaseType(PhaseType.SOLID));
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(1.0, fluid.getPhase(PhaseType.SOLID).getComponent("CO2").getx(), 1e-12);
    assertConserved(fluid);
    double solidFugacityCoefficient = fluid.getPhase(PhaseType.SOLID).getComponent("CO2").getFugacityCoefficient();
    PhaseInterface fluidPhase = fluid.getPhase(0);
    double fluidFugacityCoefficient = fluidPhase.getComponent("CO2").getFugacityCoefficient();
    double fugacityResidual = Math
        .abs(Math.log(fluidPhase.getComponent("CO2").getx() * fluidFugacityCoefficient / solidFugacityCoefficient));
    assertTrue(fugacityResidual < 1e-8, "solid/fluid fugacity closure");
    assertEquals(300.0, source.getTemperature());
    assertEquals(60.0, source.getPressure());
    assertFalse(source.doSolidPhaseCheck());
  }

  @Test
  void saturatedSulfurGasCanBeReflashedAfterCompleteSolidCapture() {
    SystemInterface feed = new SystemPrEos(308.15, 9.0);
    feed.addComponent("methane", 0.979);
    feed.addComponent("H2S", 0.02);
    feed.addComponent("S8", 0.001);
    feed.setMixingRule("classic");
    feed.setMultiPhaseCheck(true);
    feed.setSolidPhaseCheck("S8");
    new ThermodynamicOperations(feed).TPSolidflash();
    assertTrue(feed.hasPhaseType(PhaseType.SOLID));
    SystemInterface gas = feed.phaseToSystem("gas");
    double sulfurMoles = gas.getComponent("S8").getNumberOfmoles();
    gas.setMultiPhaseCheck(true);
    gas.setSolidPhaseCheck("S8");
    new ThermodynamicOperations(gas).TPSolidflash();
    assertTrue(gas.hasPhaseType(PhaseType.GAS));
    assertEquals(sulfurMoles, gas.getComponent("S8").getNumberOfmoles(), 1e-14);
    assertConserved(gas);
  }

  @Test
  void gasCarrierRootRemainsContinuousAcrossMetastableLiquidRoot() {
    SystemInterface source = new SystemSrkEos(300.0, 60.0);
    source.addComponent("methane", 0.1);
    source.addComponent("CO2", 0.9);
    source.setMixingRule("classic");
    new ThermodynamicOperations(source).TPflash();
    SystemInterface fluid = source.clone();
    fluid.setTemperature(180.0);
    fluid.setPressure(2.0);
    fluid.setMultiPhaseCheck(true);
    fluid.setSolidPhaseCheck("CO2");

    new ThermodynamicOperations(fluid).TPSolidflash();

    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.SOLID));
    assertEquals(2, fluid.getNumberOfPhases());
    assertConserved(fluid);
    PhaseInterface gas = fluid.getPhase(PhaseType.GAS);
    double solidFugacityCoefficient = fluid.getPhase(PhaseType.SOLID).getComponent("CO2").getFugacityCoefficient();
    double gasFugacityCoefficient = gas.getComponent("CO2").getFugacityCoefficient();
    double fugacityResidual = Math
        .abs(Math.log(gas.getComponent("CO2").getx() * gasFugacityCoefficient / solidFugacityCoefficient));
    assertTrue(fugacityResidual < 1e-8, "solid/gas fugacity closure");
    assertTrue(gas.getZ() > 0.9, "gas root retained");
  }

  @ParameterizedTest
  @CsvSource({"179.0, 2.0", "181.0, 2.0", "180.0, 1.8", "180.0, 2.2"})
  void nearbyGasSolidRootsRemainContinuous(double temperature, double pressure) {
    SystemInterface source = new SystemSrkEos(300.0, 60.0);
    source.addComponent("methane", 0.1);
    source.addComponent("CO2", 0.9);
    source.setMixingRule("classic");
    new ThermodynamicOperations(source).TPflash();
    SystemInterface fluid = source.clone();
    fluid.setTemperature(temperature);
    fluid.setPressure(pressure);
    fluid.setMultiPhaseCheck(true);
    fluid.setSolidPhaseCheck("CO2");

    new ThermodynamicOperations(fluid).TPSolidflash();

    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.SOLID));
    assertEquals(2, fluid.getNumberOfPhases());
    assertConserved(fluid);
    PhaseInterface gas = fluid.getPhase(PhaseType.GAS);
    double solidFugacityCoefficient = fluid.getPhase(PhaseType.SOLID).getComponent("CO2").getFugacityCoefficient();
    double gasFugacityCoefficient = gas.getComponent("CO2").getFugacityCoefficient();
    double fugacityResidual = Math
        .abs(Math.log(gas.getComponent("CO2").getx() * gasFugacityCoefficient / solidFugacityCoefficient));
    assertTrue(fugacityResidual < 1e-8, "solid/gas fugacity closure");
    assertTrue(gas.getZ() > 0.9, "gas root retained");
    assertEquals(300.0, source.getTemperature());
    assertEquals(60.0, source.getPressure());
    assertFalse(source.doSolidPhaseCheck());
  }

  private SystemInterface sulfurWithTraceTbp() {
    SystemInterface fluid = new SystemSrkCPAstatoil(308.15, 1.7);
    fluid.addComponent("methane", 10.0);
    fluid.addComponent("H2S", 0.2);
    fluid.addComponent("water", 0.2);
    fluid.addComponent("S8", 0.002);
    fluid.getCharacterization().setTBPModel("PedersenSRK");
    fluid.addTBPfraction("heavy1", 1e-7, 0.33492, 0.90731);
    fluid.addTBPfraction("heavy2", 1e-9, 0.41279, 0.94575);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setSolidPhaseCheck("S8");
    return fluid;
  }

  private void assertSulfurSelection(SystemInterface fluid) {
    assertTrue(fluid.doSolidPhaseCheck());
    for (int p = 0; p < fluid.getNumberOfPhases(); p++) {
      PhaseInterface phase = fluid.getPhase(p);
      if (phase.getType() == PhaseType.SOLID) {
        continue;
      }
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        assertEquals("S8".equals(phase.getComponent(i).getName()), phase.getComponent(i).doSolidCheck(),
            phase.getComponent(i).getName());
      }
    }
  }

  private void assertConserved(SystemInterface fluid) {
    double totalBeta = 0.0;
    for (int p = 0; p < fluid.getNumberOfPhases(); p++) {
      PhaseInterface phase = fluid.getPhase(p);
      double sumX = 0.0;
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        double x = phase.getComponent(i).getx();
        assertTrue(Double.isFinite(x) && x >= 0.0 && x <= 1.0, "physical mole fraction");
        sumX += x;
      }
      assertEquals(1.0, sumX, 1e-8, "normalized " + phase.getType());
      assertTrue(Double.isFinite(fluid.getBeta(p)) && fluid.getBeta(p) >= 0.0);
      totalBeta += fluid.getBeta(p);
      for (int q = 0; q < p; q++) {
        assertTrue(phase != fluid.getPhase(q), "independent phase storage");
      }
    }
    assertEquals(1.0, totalBeta, 1e-8);
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      double actual = 0.0;
      for (int p = 0; p < fluid.getNumberOfPhases(); p++) {
        actual += fluid.getPhase(p).getComponent(i).getNumberOfMolesInPhase();
      }
      double expected = fluid.getComponent(i).getNumberOfmoles();
      assertEquals(expected, actual, Math.max(1e-14, expected * 1e-8), fluid.getComponent(i).getName());
    }
  }

  @Test
  void testPhaseCheck() {
    SystemInterface fluid1 = new SystemSrkEos();
    fluid1.addComponent("CO2", 1.0);
    fluid1.setPressure(15.448979591836736);
    fluid1.setTemperature(273.15 + 46.734693877551024);
    fluid1.setSolidPhaseCheck("CO2");
    fluid1.setMultiPhaseCheck(true);
    ThermodynamicOperations flashOps = new ThermodynamicOperations(fluid1);
    flashOps.TPSolidflash();
    assertEquals("gas", fluid1.getPhase(0).getType().getDesc());
  }
}
