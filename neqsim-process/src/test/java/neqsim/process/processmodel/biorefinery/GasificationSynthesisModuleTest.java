package neqsim.process.processmodel.biorefinery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.reactor.BiomassGasifier;
import neqsim.thermo.characterization.BiomassCharacterization;
import neqsim.thermo.system.SystemInterface;

/**
 * Tests for {@link GasificationSynthesisModule}.
 */
class GasificationSynthesisModuleTest {

  @Test
  void testFluidizedBedGasification() {
    GasificationSynthesisModule module = new GasificationSynthesisModule("GS-1");
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");
    module.setBiomass(wood, 2000.0);
    module.setGasifierType(BiomassGasifier.GasifierType.FLUIDIZED_BED);
    module.setGasifierTemperatureC(850.0);
    module.setEquivalenceRatio(0.25);
    module.setFtConversion(0.40);
    module.run();

    assertNotNull(module.getFtLiquidStream(), "FT liquid stream should exist");
    assertNotNull(module.getTailGasStream(), "Tail gas stream should exist");

    Map<String, Object> results = module.getResults();
    assertTrue(((Boolean) results.get("hasRun")));
  }

  @Test
  void testDowndraftGasification() {
    GasificationSynthesisModule module = new GasificationSynthesisModule("GS-2");
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");
    module.setBiomass(wood, 1500.0);
    module.setGasifierType(BiomassGasifier.GasifierType.DOWNDRAFT);
    module.setGasifierTemperatureC(900.0);
    module.setFtConversion(0.50);
    module.setFtAlpha(0.90);
    module.run();

    Map<String, Object> results = module.getResults();
    assertTrue(results.containsKey("syngasH2COratio"));
    assertTrue(results.containsKey("ftLiquidFlow_kg_per_hr"));
    assertTrue(results.containsKey("tailGasFlow_kg_per_hr"));
  }

  @Test
  void testWithSteamAddition() {
    GasificationSynthesisModule module = new GasificationSynthesisModule("GS-3");
    module.setBiomassFeedRateKgPerHr(1000.0);
    module.setSteamToBiomassRatio(0.3);
    module.setFtReactorTemperatureC(240.0);
    module.setFtReactorPressureBara(30.0);
    module.run();

    String json = module.toJson();
    assertNotNull(json);
    assertTrue(json.contains("Gasification + Fischer-Tropsch"));
  }

  @Test
  void testResultsMap() {
    GasificationSynthesisModule module = new GasificationSynthesisModule("GS-4");
    module.setBiomassFeedRateKgPerHr(500.0);
    module.run();

    Map<String, Object> results = module.getResults();
    assertTrue(results.containsKey("moduleName"));
    assertTrue(results.containsKey("processType"));
    assertTrue(results.containsKey("gasifierType"));
    assertTrue(results.containsKey("ftConversion"));
    assertTrue(results.containsKey("ftAlpha"));
    assertTrue(results.containsKey("syngasFlow_kg_per_hr"));
  }

  /** The liquid flow is in kg/hr and agrees with the converted carbon monoxide of a 2000 kg/hr feed. */
  @Test
  void liquidFlowAgreesWithConvertedCarbonMonoxide() {
    GasificationSynthesisModule module = solvedModule(0.0, 0.40, 0.85);

    double unconvertedCO = module.getTailGasStream().getThermoSystem().getComponent("CO").getNumberOfmoles();
    double convertedCO = unconvertedCO * 0.40 / 0.60;
    // Share of the carbon in chains with five or more atoms: alpha^4 (5 (1 - alpha) + alpha).
    double liquidCarbonShare = Math.pow(0.85, 4) * (5.0 * 0.15 + 0.85);
    double carbonInLiquid = liquidCarbonShare * convertedCO * 0.012011 * 3600.0;
    // Paraffins from n-pentane to wax hold 83.2 to 85.2 % carbon.
    assertTrue(module.getFtLiquidFlowKgPerHr() > carbonInLiquid / 0.852);
    assertTrue(module.getFtLiquidFlowKgPerHr() < carbonInLiquid / 0.832);
    assertEquals(module.getFtLiquidStream().getFlowRate("kg/hr"), module.getFtLiquidFlowKgPerHr(), 1.0e-9);
  }

  /** Nothing in the syngas disappears, whatever the conversion, the chain growth and the steam are. */
  @Test
  void outletsHoldTheMassOfTheSyngas() {
    double[][] steamConversionAndAlpha = {{0.4, 0.8, 0.9}, {0.4, 0.8, 0.0}, {0.4, 0.8, 1.0}, {0.0, 0.8, 0.9},
        {0.4, 0.0, 0.9}, {0.4, 1.0, 0.7}};
    for (double[] input : steamConversionAndAlpha) {
      GasificationSynthesisModule module = solvedModule(input[0], input[1], input[2]);
      double syngas = result(module, "syngasFlow_kg_per_hr");
      double outlets = module.getFtLiquidStream().getFlowRate("kg/hr") + module.getTailGasStream().getFlowRate("kg/hr");
      assertEquals(syngas, outlets, 1.0e-4 * syngas, "steam, conversion, alpha: " + Arrays.toString(input));
      assertEquals(0.0, result(module, "massBalanceError_percent"), 0.01);
    }
  }

  /** The tail gas holds the inert gases and the water of the syngas as well as the water made by the synthesis. */
  @Test
  void tailGasKeepsInertGasesAndSyngasWater() {
    SystemInterface syngas = solvedModule(0.4, 0.0, 0.9).getTailGasStream().getThermoSystem();
    SystemInterface tailGas = solvedModule(0.4, 0.5, 0.9).getTailGasStream().getThermoSystem();

    for (String inert : new String[] {"nitrogen", "CO2", "H2S"}) {
      double amount = syngas.getComponent(inert).getNumberOfmoles();
      assertTrue(amount > 1.0e-3, inert);
      assertEquals(amount, tailGas.getComponent(inert).getNumberOfmoles(), 1.0e-9 * amount, inert);
    }
    double reactedCO = 0.5 * syngas.getComponent("CO").getNumberOfmoles();
    double syngasWater = syngas.getComponent("water").getNumberOfmoles();
    assertTrue(syngasWater > reactedCO);
    assertEquals(syngasWater + reactedCO, tailGas.getComponent("water").getNumberOfmoles(), 1.0e-6);
  }

  /** Carbon and hydrogen atoms are conserved, so the products follow the reaction equation. */
  @Test
  void synthesisConservesCarbonAndHydrogen() {
    SystemInterface syngas = solvedModule(0.4, 0.0, 0.9).getTailGasStream().getThermoSystem();
    GasificationSynthesisModule module = solvedModule(0.4, 0.6, 0.9);
    double[] before = carbonAndHydrogenAtoms(syngas);
    double[] tailGas = carbonAndHydrogenAtoms(module.getTailGasStream().getThermoSystem());
    double[] liquid = carbonAndHydrogenAtoms(module.getFtLiquidStream().getThermoSystem());
    assertEquals(before[0], tailGas[0] + liquid[0], 1.0e-6 * before[0]);
    assertEquals(before[1], tailGas[1] + liquid[1], 1.0e-6 * before[1]);
  }

  /** A higher chain growth probability gives more and heavier liquid; the limits give only methane and only wax. */
  @Test
  void chainGrowthProbabilitySetsTheProducts() {
    double previousFlow = -1.0;
    double previousMolarMass = 0.0;
    for (double alpha : new double[] {0.70, 0.85, 0.95}) {
      GasificationSynthesisModule module = solvedModule(0.4, 0.5, alpha);
      double molarMass = module.getFtLiquidStream().getThermoSystem().getMolarMass();
      assertTrue(module.getFtLiquidFlowKgPerHr() > 1.05 * previousFlow);
      assertTrue(molarMass > 1.05 * previousMolarMass);
      previousFlow = module.getFtLiquidFlowKgPerHr();
      previousMolarMass = molarMass;
    }

    assertEquals(0.0, solvedModule(0.4, 0.5, 0.0).getFtLiquidFlowKgPerHr(), 1.0e-3);

    SystemInterface wax = solvedModule(0.4, 0.5, 1.0).getFtLiquidStream().getThermoSystem();
    assertEquals(1.0, wax.getComponent("nC30").getz(), 1.0e-6);
  }

  /** Too little hydrogen lowers the conversion, and the results tell which conversion was used. */
  @Test
  void resultsReportTheConversionThatHydrogenAllows() {
    GasificationSynthesisModule limited = solvedModule(0.0, 0.8, 0.9);
    double used = result(limited, "ftConversion");
    assertTrue(limited.isHydrogenLimited());
    assertEquals(Boolean.TRUE, limited.getResults().get("ftHydrogenLimited"));
    assertEquals(0.8, result(limited, "ftConversionRequested"), 1.0e-12);
    assertEquals(limited.getActualFtConversion(), used, 1.0e-12);
    // Wax takes 2 mol hydrogen per mol CO and lighter products take more.
    assertTrue(used < limited.getSyngasH2COmolRatio() / 2.0 && used > limited.getSyngasH2COmolRatio() / 2.2);
    assertEquals(0.0, limited.getTailGasStream().getThermoSystem().getComponent("hydrogen").getNumberOfmoles(), 1.0e-8);

    GasificationSynthesisModule reached = solvedModule(0.4, 0.5, 0.9);
    assertFalse(reached.isHydrogenLimited());
    assertEquals(0.5, result(reached, "ftConversion"), 1.0e-12);
  }

  /** An input that is not a number is refused, and a value outside the range is set to the nearest limit. */
  @Test
  void conversionAndAlphaMustBeFractions() {
    GasificationSynthesisModule module = new GasificationSynthesisModule("GS-input");
    assertThrows(IllegalArgumentException.class, () -> module.setFtConversion(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> module.setFtAlpha(Double.NaN));
    module.setFtConversion(1.5);
    module.setFtAlpha(-0.1);
    assertEquals(1.0, result(module, "ftConversionRequested"), 0.0);
    assertEquals(0.0, result(module, "ftAlpha"), 0.0);
  }

  /**
   * Runs the module on 2000 kg/hr wood chips at 850 °C and an equivalence ratio of 0.3.
   *
   * @param steamToBiomass steam to biomass ratio
   * @param conversion requested CO conversion
   * @param alpha chain growth probability
   * @return the solved module
   */
  private static GasificationSynthesisModule solvedModule(double steamToBiomass, double conversion, double alpha) {
    GasificationSynthesisModule module = new GasificationSynthesisModule("GS");
    module.setBiomass(BiomassCharacterization.library("wood_chips"), 2000.0);
    module.setGasifierTemperatureC(850.0);
    module.setEquivalenceRatio(0.3);
    module.setSteamToBiomassRatio(steamToBiomass);
    module.setFtConversion(conversion);
    module.setFtAlpha(alpha);
    module.run();
    return module;
  }

  /**
   * Reads a number from the results.
   *
   * @param module the module
   * @param key name of the result
   * @return the value
   */
  private static double result(GasificationSynthesisModule module, String key) {
    return ((Number) module.getResults().get(key)).doubleValue();
  }

  /**
   * Counts the carbon and hydrogen atoms in the components of the synthesis step.
   *
   * @param fluid the fluid
   * @return carbon and hydrogen in mol/s
   */
  private static double[] carbonAndHydrogenAtoms(SystemInterface fluid) {
    double carbon = 0.0;
    double hydrogen = 0.0;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      double moles = fluid.getComponent(i).getNumberOfmoles();
      String name = fluid.getComponent(i).getComponentName();
      if (name.equals("CO") || name.equals("CO2")) {
        carbon += moles;
      } else if (name.equals("hydrogen") || name.equals("water") || name.equals("H2S")) {
        hydrogen += 2.0 * moles;
      } else if (!name.equals("nitrogen") && !name.equals("oxygen")) {
        // The rest are paraffins CnH2n+2, with a molar mass of 14.027 n + 2.016 g/mol.
        long carbonNumber = Math.round((fluid.getComponent(i).getMolarMass() * 1000.0 - 2.016) / 14.027);
        carbon += carbonNumber * moles;
        hydrogen += (2.0 * carbonNumber + 2.0) * moles;
      }
    }
    return new double[] {carbon, hydrogen};
  }

  /** Steam reaches the gasifier and raises the hydrogen content. */
  @Test
  void steamRaisesHydrogenToCarbonMonoxideRatio() {
    GasificationSynthesisModule dry = new GasificationSynthesisModule("GS-6");
    dry.run();
    GasificationSynthesisModule steam = new GasificationSynthesisModule("GS-7");
    steam.setSteamToBiomassRatio(0.5);
    steam.run();
    assertTrue(steam.getSyngasH2COmolRatio() > 1.2 * dry.getSyngasH2COmolRatio());
  }
}
