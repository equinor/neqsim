package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.thermo.characterization.BiomassCharacterization;
import neqsim.thermo.system.SystemInterface;

/**
 * Tests for {@link BiomassGasifier}.
 */
class BiomassGasifierTest {

  @Test
  void testDowndraftAirGasificationWoodChips() {
    BiomassCharacterization wood = BiomassCharacterization.library("wood_chips");

    BiomassGasifier gasifier = new BiomassGasifier("Downdraft");
    gasifier.setBiomass(wood, 1000.0);
    gasifier.setGasifierType(BiomassGasifier.GasifierType.DOWNDRAFT);
    gasifier.setAgentType(BiomassGasifier.AgentType.AIR);
    gasifier.setEquivalenceRatio(0.25);
    gasifier.setGasificationTemperature(800.0, "C");
    gasifier.setCarbonConversionEfficiency(0.95);
    gasifier.run();

    // Syngas stream should be produced
    assertNotNull(gasifier.getSyngasOutStream(), "Syngas stream should not be null");
    assertNotNull(gasifier.getCharAshOutStream(), "Char/ash stream should not be null");

    // Key species should be present in syngas
    assertTrue(gasifier.getSyngasOutStream().getThermoSystem().hasComponent("CO"), "Syngas should contain CO");
    assertTrue(gasifier.getSyngasOutStream().getThermoSystem().hasComponent("hydrogen"), "Syngas should contain H2");
    assertTrue(gasifier.getSyngasOutStream().getThermoSystem().hasComponent("CO2"), "Syngas should contain CO2");

    // Performance metrics should be reasonable
    assertTrue(gasifier.getColdGasEfficiency() > 0.1, "CGE should be above 0.1");
    assertTrue(gasifier.getColdGasEfficiency() < 1.0, "CGE should be below 1");
    assertTrue(gasifier.getSyngasYieldNm3PerKg() > 0.0, "Syngas yield should be positive");
    assertTrue(gasifier.getSyngasLHVMjPerNm3() > 0.0, "Syngas LHV should be positive");
    assertTrue(gasifier.getCharYieldFraction() >= 0.0, "Char yield should be non-negative");
    assertTrue(gasifier.getCharYieldFraction() < 0.5, "Char yield should be below 0.5");
  }

  @Test
  void testSteamGasification() {
    BiomassCharacterization straw = BiomassCharacterization.library("straw");

    BiomassGasifier gasifier = new BiomassGasifier("SteamGasifier");
    gasifier.setBiomass(straw, 500.0);
    gasifier.setGasifierType(BiomassGasifier.GasifierType.FLUIDIZED_BED);
    gasifier.setAgentType(BiomassGasifier.AgentType.STEAM);
    gasifier.setSteamToBiomassRatio(0.8);
    gasifier.setGasificationTemperature(850.0, "C");
    gasifier.setCarbonConversionEfficiency(0.90);
    gasifier.run();

    assertNotNull(gasifier.getSyngasOutStream());
    // Steam gasification should produce H2-rich syngas
    assertTrue(gasifier.getSyngasOutStream().getThermoSystem().hasComponent("hydrogen"));
    assertTrue(gasifier.getSyngasYieldNm3PerKg() > 0.0);
  }

  @Test
  void testOxygenGasification() {
    BiomassCharacterization cornStover = BiomassCharacterization.library("corn_stover");

    BiomassGasifier gasifier = new BiomassGasifier("O2Gasifier");
    gasifier.setBiomass(cornStover, 800.0);
    gasifier.setGasifierType(BiomassGasifier.GasifierType.UPDRAFT);
    gasifier.setAgentType(BiomassGasifier.AgentType.OXYGEN);
    gasifier.setEquivalenceRatio(0.30);
    gasifier.setGasificationTemperature(900.0, "C");
    gasifier.run();

    assertNotNull(gasifier.getSyngasOutStream());
    // Oxygen gasification should produce N2-free syngas
    assertTrue(gasifier.getSyngasYieldNm3PerKg() > 0.0);
    assertTrue(gasifier.getSyngasLHVMjPerNm3() > 0.0);
  }

  @Test
  void testAirSteamGasification() {
    BiomassCharacterization bagasse = BiomassCharacterization.library("bagasse");

    BiomassGasifier gasifier = new BiomassGasifier("AirSteam");
    gasifier.setBiomass(bagasse, 600.0);
    gasifier.setAgentType(BiomassGasifier.AgentType.AIR_STEAM);
    gasifier.setEquivalenceRatio(0.20);
    gasifier.setSteamToBiomassRatio(0.5);
    gasifier.setGasificationTemperature(780.0, "C");
    gasifier.run();

    assertNotNull(gasifier.getSyngasOutStream());
    assertTrue(gasifier.getColdGasEfficiency() > 0.0);
  }

  @Test
  void testGetResults() {
    BiomassCharacterization bc = BiomassCharacterization.library("rice_husk");

    BiomassGasifier gasifier = new BiomassGasifier("Results");
    gasifier.setBiomass(bc, 1000.0);
    gasifier.setEquivalenceRatio(0.25);
    gasifier.setGasificationTemperature(800.0, "C");
    gasifier.run();

    Map<String, Object> results = gasifier.getResults();
    assertNotNull(results);
    assertTrue(results.containsKey("coldGasEfficiency"));
    assertTrue(results.containsKey("syngasComposition_molFrac"));
    assertTrue(results.containsKey("gasifierType"));
  }

  @Test
  void testToJson() {
    BiomassCharacterization bc = BiomassCharacterization.library("msw");

    BiomassGasifier gasifier = new BiomassGasifier("JSON");
    gasifier.setBiomass(bc, 500.0);
    gasifier.setEquivalenceRatio(0.30);
    gasifier.setGasificationTemperature(850.0, "C");
    gasifier.run();

    String json = gasifier.toJson();
    assertNotNull(json);
    assertTrue(json.contains("coldGasEfficiency"));
    assertTrue(json.contains("syngasComposition_molFrac"));
  }

  @Test
  void testToStringBeforeAndAfterRun() {
    BiomassCharacterization bc = BiomassCharacterization.library("wood_chips");
    BiomassGasifier gasifier = new BiomassGasifier("Str");

    String beforeRun = gasifier.toString();
    assertTrue(beforeRun.contains("not yet run"));

    gasifier.setBiomass(bc, 1000.0);
    gasifier.setEquivalenceRatio(0.25);
    gasifier.setGasificationTemperature(800.0, "C");
    gasifier.run();

    String afterRun = gasifier.toString();
    assertTrue(afterRun.contains("Cold gas efficiency"));
    assertTrue(afterRun.contains("Syngas yield"));
  }

  @Test
  void testOutletStreams() {
    BiomassCharacterization bc = BiomassCharacterization.library("wood_chips");

    BiomassGasifier gasifier = new BiomassGasifier("Outlets");
    gasifier.setBiomass(bc, 1000.0);
    gasifier.setEquivalenceRatio(0.25);
    gasifier.setGasificationTemperature(800.0, "C");
    gasifier.run();

    assertTrue(gasifier.getOutletStreams().size() == 2, "Should have 2 outlet streams");
  }

  @Test
  void testPressurizedGasification() {
    BiomassCharacterization bc = BiomassCharacterization.library("wood_chips");

    BiomassGasifier gasifier = new BiomassGasifier("Pressurized");
    gasifier.setBiomass(bc, 1000.0);
    gasifier.setEquivalenceRatio(0.25);
    gasifier.setGasificationTemperature(900.0, "C");
    gasifier.setGasificationPressure(10.0); // 10 bara
    gasifier.run();

    assertNotNull(gasifier.getSyngasOutStream());
    assertTrue(gasifier.getSyngasYieldNm3PerKg() > 0.0);
  }

  /**
   * Creates an air-blown gasifier with wood chips.
   *
   * @param feedRate dry feed in kg/hr
   * @return configured gasifier without a gasification temperature
   */
  private static BiomassGasifier createWoodGasifier(double feedRate) {
    BiomassGasifier gasifier = new BiomassGasifier("Gasifier");
    gasifier.setBiomass(BiomassCharacterization.library("wood_chips"), feedRate);
    gasifier.setEquivalenceRatio(0.3);
    return gasifier;
  }

  /**
   * Returns the flow of a component in the syngas.
   *
   * @param gasifier gasifier that has been run
   * @param component component name
   * @return flow in mol/hr
   */
  private static double syngasFlow(BiomassGasifier gasifier, String component) {
    SystemInterface syngas = gasifier.getSyngasOutStream().getThermoSystem();
    return syngas.getComponent(component).getNumberOfmoles() * 3600.0;
  }

  /** The syngas and the char contain the carbon, hydrogen, oxygen and mass that enter. */
  @Test
  void elementsAndMassAreConserved() {
    double[] steamRatios = {0.0, 0.5};
    for (double steamRatio : steamRatios) {
      BiomassGasifier gasifier = createWoodGasifier(1000.0);
      gasifier.setAgentType(
          steamRatio > 0.0 ? BiomassGasifier.AgentType.AIR_STEAM : BiomassGasifier.AgentType.AIR);
      gasifier.setSteamToBiomassRatio(steamRatio);
      gasifier.setGasificationTemperature(850.0, "C");
      gasifier.run();

      // Wood chips: 1 % ash (dry), 25 % moisture (wet), and C 51, H 6.1, O 42 wt% dry-ash-free. All in mol/hr.
      double carbonIn = 990000.0 * 0.51 / 12.011;
      double biomassHydrogen = 990000.0 * 0.061 / 1.008;
      double biomassOxygen = 990000.0 * 0.42 / 15.999;
      double sulfurIn = 990000.0 * 0.0005 / 32.065;
      double waterIn = (1.0e6 / 3.0 + steamRatio * 1.0e6) / 18.015;
      double agentOxygen = 0.3 * (carbonIn + biomassHydrogen / 4.0 + sulfurIn - biomassOxygen / 2.0);

      double methane = syngasFlow(gasifier, "methane");
      double carbonOut = syngasFlow(gasifier, "CO") + syngasFlow(gasifier, "CO2") + methane;
      double hydrogenOut = 2.0 * (syngasFlow(gasifier, "hydrogen") + syngasFlow(gasifier, "water")
          + syngasFlow(gasifier, "H2S")) + 4.0 * methane;
      double oxygenOut = syngasFlow(gasifier, "CO") + 2.0 * syngasFlow(gasifier, "CO2") + syngasFlow(gasifier, "water")
          + 2.0 * syngasFlow(gasifier, "oxygen");
      assertEquals(0.95 * carbonIn, carbonOut, 1.0e-4 * carbonIn);
      assertEquals(biomassHydrogen + 2.0 * waterIn, hydrogenOut, 1.0e-4 * hydrogenOut);
      assertEquals(biomassOxygen + waterIn + 2.0 * agentOxygen, oxygenOut, 1.0e-4 * oxygenOut);
      double charCarbon = gasifier.getCharAshOutStream().getThermoSystem().getComponent("methane").getNumberOfmoles();
      assertEquals(0.05 * carbonIn, charCarbon * 3600.0, 1.0e-4 * carbonIn);

      // Biomass elements, ash, water and air enter. Syngas, char and ash leave. The elements of the library feed add up
      // to 99.45 % of the dry-ash-free mass.
      double airMass = agentOxygen * (2.0 * 15.999 + 0.79 / 0.21 * 28.014) / 1000.0;
      double massIn = 990.0 * 0.9945 + 10.0 + waterIn * 18.015 / 1000.0 + airMass;
      double massOut = gasifier.getSyngasOutStream().getFlowRate("kg/hr") + gasifier.getCharYieldFraction() * 1000.0;
      assertEquals(massIn, massOut, 1.0e-3 * massIn);
    }
  }

  /** Air-blown wood gives a realistic yield and efficiency (Colab 640 reported 0.003 Nm3/kg and 0.0004). */
  @Test
  void airBlownWoodGivesRealisticSyngas() {
    BiomassGasifier gasifier = createWoodGasifier(1000.0);
    gasifier.setGasificationTemperature(850.0, "C");
    gasifier.run();

    assertEquals(3.10, gasifier.getSyngasYieldNm3PerKg(), 0.05);
    assertEquals(0.78, gasifier.getColdGasEfficiency(), 0.02);
    assertTrue(gasifier.getWarnings().isEmpty());
  }

  /** The water-gas shift ratio follows Moe's correlation, which is accurate to about 20 % at these temperatures. */
  @Test
  void waterGasShiftIsAtEquilibrium() {
    for (double temperature : new double[] {923.15, 1023.15, 1123.15}) {
      BiomassGasifier gasifier = createWoodGasifier(1000.0);
      gasifier.setGasificationTemperature(temperature);
      gasifier.run();
      double ratio = syngasFlow(gasifier, "CO2") * syngasFlow(gasifier, "hydrogen")
          / (syngasFlow(gasifier, "CO") * syngasFlow(gasifier, "water"));
      double moe = Math.exp(4577.8 / temperature - 4.33);
      assertEquals(moe, ratio, 0.2 * moe, "Water-gas shift at " + temperature + " K");
    }
  }

  /** Intensive results do not depend on the feed rate, from laboratory to plant size. */
  @Test
  void resultsAreIndependentOfPlantSize() {
    BiomassGasifier reference = createWoodGasifier(1000.0);
    reference.setGasificationTemperature(850.0, "C");
    reference.run();
    for (double feedRate : new double[] {1.0e-3, 1.0, 1.0e6}) {
      BiomassGasifier gasifier = createWoodGasifier(feedRate);
      gasifier.setGasificationTemperature(850.0, "C");
      gasifier.run();
      assertEquals(reference.getSyngasYieldNm3PerKg(), gasifier.getSyngasYieldNm3PerKg(), 1.0e-6);
      assertEquals(reference.getColdGasEfficiency(), gasifier.getColdGasEfficiency(), 1.0e-6);
      assertEquals(feedRate / 1000.0 * reference.getSyngasOutStream().getFlowRate("kg/hr"),
          gasifier.getSyngasOutStream().getFlowRate("kg/hr"), 1.0e-6 * feedRate);
    }
  }

  /**
   * Without a set temperature, the temperature closes the energy balance. The reference is a hand calculation for 1 kg
   * dry wood at an equivalence ratio of 0.3 with JANAF enthalpies: -9983 kJ enter and -9981 kJ leave at 923.4 K.
   */
  @Test
  void missingTemperatureIsFoundFromEnergyBalance() {
    BiomassGasifier gasifier = createWoodGasifier(1000.0);
    gasifier.run();
    assertEquals(923.4, gasifier.getSyngasOutStream().getTemperature("K"), 5.0);

    BiomassGasifier moreAir = createWoodGasifier(1000.0);
    moreAir.setEquivalenceRatio(0.4);
    moreAir.run();
    assertTrue(moreAir.getSyngasOutStream().getTemperature("K") > 1100.0);
  }

  /** An energy balance without a solution is an error, and it does not leave the results of an earlier run behind. */
  @Test
  void impossibleBalanceFailsAndClearsResults() {
    BiomassGasifier gasifier = createWoodGasifier(1000.0);
    gasifier.setGasificationTemperature(850.0, "C");
    gasifier.run();

    gasifier.setGasificationTemperature(Double.NaN);
    gasifier.setEquivalenceRatio(0.0);
    IllegalStateException error = assertThrows(IllegalStateException.class, gasifier::run);
    assertTrue(error.getMessage().contains("below"), error.getMessage());
    assertTrue(Double.isNaN(gasifier.getColdGasEfficiency()));
    assertNull(gasifier.getSyngasOutStream());
    assertTrue(gasifier.toString().contains("not yet run"));
  }

  /** Carbon that has too little oxygen and hydrogen to become a gas is reported instead of being given oxygen. */
  @Test
  void feedThatWouldLeaveSolidCarbonIsRejected() {
    BiomassCharacterization charcoal = new BiomassCharacterization("charcoal");
    charcoal.setProximateAnalysis(0.0, 10.0, 89.0, 1.0);
    charcoal.setUltimateAnalysis(94.0, 2.0, 4.0, 0.0, 0.0, 0.0);
    BiomassGasifier gasifier = new BiomassGasifier("Charcoal");
    gasifier.setBiomass(charcoal, 100.0);
    gasifier.setEquivalenceRatio(0.1);
    gasifier.setGasificationTemperature(900.0, "C");
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, gasifier::run);
    assertTrue(error.getMessage().contains("solid carbon"), error.getMessage());
  }

  /** Invalid input is rejected before the calculation. */
  @Test
  void invalidInputIsRejected() {
    assertThrows(IllegalStateException.class, new BiomassGasifier("No feed")::run);
    assertThrows(IllegalStateException.class, createWoodGasifier(Double.NaN)::run);

    BiomassGasifier emptyBiomass = new BiomassGasifier("Empty");
    emptyBiomass.setBiomass(new BiomassCharacterization("Empty"), 100.0);
    assertThrows(IllegalStateException.class, emptyBiomass::run);

    BiomassGasifier noPressure = createWoodGasifier(100.0);
    noPressure.setGasificationPressure(0.0);
    assertThrows(IllegalStateException.class, noPressure::run);
  }

  /** Implausible efficiencies and settings without effect are reported. */
  @Test
  void implausibleEfficiencyAndUnusedSettingsGiveWarnings() {
    BiomassGasifier combustion = createWoodGasifier(1000.0);
    combustion.setEquivalenceRatio(1.0);
    combustion.setGasificationTemperature(850.0, "C");
    combustion.run();
    assertTrue(combustion.getColdGasEfficiency() < 0.1);
    assertEquals(1, combustion.getWarnings().size());

    BiomassGasifier externallyHeated = createWoodGasifier(1000.0);
    externallyHeated.setAgentType(BiomassGasifier.AgentType.STEAM);
    externallyHeated.setSteamToBiomassRatio(0.8);
    externallyHeated.setGasificationTemperature(850.0, "C");
    externallyHeated.run();
    assertTrue(externallyHeated.getColdGasEfficiency() > 1.0);
    assertEquals(1, externallyHeated.getWarnings().size());

    BiomassGasifier unusedSteam = createWoodGasifier(1000.0);
    unusedSteam.setSteamToBiomassRatio(0.5);
    unusedSteam.setGasificationTemperature(850.0, "C");
    unusedSteam.run();
    assertTrue(unusedSteam.getWarnings().get(0).contains("steam-to-biomass ratio is not used"));
  }
}
