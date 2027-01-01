package neqsim.process.equipment.absorber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;
import neqsim.process.util.report.ProcessValidator.ValidationIssue;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.util.amines.AmineHeatOfAbsorption;

/**
 * Checks mass, component and heat balances of the shortcut amine absorber and regenerator for CO2, H2S and both.
 *
 * <p>
 * The case is 100 t/h methane with 6 mol% acid gas at 40 degC and 60 bara, treated with 50 wt% MDEA. All data are
 * invented.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
class SimpleAmineBalanceTest {
  /** Mole fraction of MDEA in a 50 wt% solution. */
  private static final double MDEA_FRACTION = 0.13133;
  /** Heat capacity that both units use for the solvent, kJ/(kg K). */
  private static final double SOLVENT_CP = 3.8;
  /** Latent heat of water that the regenerator uses, kJ/mol. */
  private static final double WATER_LATENT_HEAT = 40.7;

  /**
   * Builds the sour gas stream.
   *
   * @param co2 CO2 mole fraction
   * @param h2s H2S mole fraction
   * @return solved stream of 100 t/h
   */
  private static Stream sourGas(double co2, double h2s) {
    SystemInterface fluid = new SystemSrkEos(313.15, 60.0);
    fluid.addComponent("methane", 1.0 - co2 - h2s);
    fluid.addComponent("CO2", co2);
    fluid.addComponent("H2S", h2s);
    fluid.setMixingRule("classic");
    return solve("sour gas", fluid, 100000.0);
  }

  /**
   * Builds the solvent stream at 45 degC.
   *
   * @param flowKgPerHour solvent flow in kg/hr
   * @param co2 CO2 in mol per mol solvent
   * @param h2s H2S in mol per mol solvent
   * @return solved stream
   */
  private static Stream solvent(double flowKgPerHour, double co2, double h2s) {
    SystemInterface fluid = new SystemSrkEos(318.15, 60.0);
    fluid.addComponent("methane", 0.0);
    fluid.addComponent("CO2", co2);
    fluid.addComponent("H2S", h2s);
    fluid.addComponent("water", 1.0 - MDEA_FRACTION);
    fluid.addComponent("MDEA", MDEA_FRACTION);
    fluid.setMixingRule("classic");
    return solve("solvent", fluid, flowKgPerHour);
  }

  /**
   * Runs a stream.
   *
   * @param name stream name
   * @param fluid stream fluid
   * @param flowKgPerHour flow in kg/hr
   * @return solved stream
   */
  private static Stream solve(String name, SystemInterface fluid, double flowKgPerHour) {
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flowKgPerHour, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Runs the absorber with 90 % CO2 and 99 % H2S removal.
   *
   * @param co2 CO2 mole fraction in the gas
   * @param h2s H2S mole fraction in the gas
   * @param solventFlowKgPerHour lean amine flow in kg/hr
   * @return solved absorber
   */
  private static SimpleAmineAbsorber absorb(double co2, double h2s, double solventFlowKgPerHour) {
    SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("absorber", sourGas(co2, h2s));
    absorber.setLeanAmineInStream(solvent(solventFlowKgPerHour, 0.01 * MDEA_FRACTION, 1.0e-6));
    absorber.setCO2RemovalEfficiency(0.90);
    absorber.setH2SRemovalEfficiency(0.99);
    absorber.run();
    return absorber;
  }

  /**
   * Runs a regenerator with the reboiler at 120 degC.
   *
   * @param rich rich amine stream
   * @return solved regenerator
   */
  private static SimpleAmineRegenerator regenerate(StreamInterface rich) {
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("regenerator", rich);
    regenerator.setReboilerTemperatureC(120.0);
    regenerator.run();
    return regenerator;
  }

  /**
   * Reads a component flow.
   *
   * @param stream stream to read
   * @param component component name
   * @return flow in mol/s
   */
  private static double moles(StreamInterface stream, String component) {
    return stream.getThermoSystem().getComponent(component).getNumberOfmoles();
  }

  /**
   * Checks total mass and every component over the regenerator.
   *
   * @param regenerator solved regenerator
   */
  private static void assertBalanced(SimpleAmineRegenerator regenerator) {
    StreamInterface in = regenerator.getRichAmineInStream();
    StreamInterface lean = regenerator.getLeanAmineOutStream();
    StreamInterface gas = regenerator.getAcidGasOutStream();
    double massIn = in.getFlowRate("kg/hr");
    assertEquals(massIn, lean.getFlowRate("kg/hr") + gas.getFlowRate("kg/hr"), 1.0e-6 * massIn);
    for (String component : new String[] {"methane", "CO2", "H2S", "water", "MDEA"}) {
      double molesIn = moles(in, component);
      assertEquals(molesIn, moles(lean, component) + moles(gas, component), 1.0e-9 * molesIn + 1.0e-12, component);
    }
  }

  /**
   * Mass and components balance, and each duty term follows from the stripped CO2 and H2S together.
   *
   * @param co2 CO2 mole fraction in the gas
   * @param h2s H2S mole fraction in the gas
   */
  @ParameterizedTest
  @CsvSource({"0.06, 0.0", "0.0, 0.06", "0.03, 0.03"})
  void regeneratorBalancesMassAndHeat(double co2, double h2s) {
    StreamInterface rich = absorb(co2, h2s, 250000.0).getRichAmineOutStream();
    SimpleAmineRegenerator regenerator = regenerate(rich);
    assertBalanced(regenerator);

    double strippedCO2 = moles(regenerator.getAcidGasOutStream(), "CO2");
    double strippedH2S = moles(regenerator.getAcidGasOutStream(), "H2S");
    double richCO2Loading = moles(rich, "CO2") / moles(rich, "MDEA");
    AmineHeatOfAbsorption heat = new AmineHeatOfAbsorption(AmineHeatOfAbsorption.AmineType.MDEA, 0.50,
        Math.max(0.01, richCO2Loading), 393.15);
    double desorption = -heat.calcHeatOfAbsorptionCO2() * strippedCO2 - heat.calcHeatOfAbsorptionH2S() * strippedH2S;
    double sensible = rich.getFlowRate("kg/sec") * SOLVENT_CP * (393.15 - rich.getTemperature("K"));
    double steam = 1.5 * WATER_LATENT_HEAT * (strippedCO2 + strippedH2S);

    assertEquals(desorption, regenerator.getDesorptionDutyKW(), 1.0e-6 * desorption);
    assertEquals(sensible, regenerator.getSensibleDutyKW(), 1.0e-6 * sensible);
    assertEquals(steam, regenerator.getStrippingDutyKW(), 1.0e-6 * steam);
    assertEquals(desorption + sensible + steam, regenerator.getReboilerDutyKW(), 1.0e-6 * sensible);

    double acidGasKgPerSec = strippedCO2 * 0.04401 + strippedH2S * 0.03408;
    assertEquals(regenerator.getReboilerDutyKW() / acidGasKgPerSec / 1000.0,
        regenerator.getSpecificReboilerDutyMJperKgAcidGas(), 1.0e-6);
  }

  /** The reported H2S case gave 0 kW. Heating 262 t/h from 45 to 120 degC alone needs about 20.7 MW. */
  @Test
  void hydrogenSulfideAloneNeedsReboilerDuty() {
    StreamInterface rich = absorb(0.0, 0.06, 250000.0).getRichAmineOutStream();
    rich.setTemperature(45.0, "C");
    rich.run();
    SimpleAmineRegenerator regenerator = regenerate(rich);
    assertEquals(20700.0, regenerator.getSensibleDutyKW(), 200.0);
    assertTrue(regenerator.getReboilerDutyKW() > regenerator.getSensibleDutyKW());
    assertTrue(regenerator.getRichLoading() > 0.2);
  }

  /** A solvent without acid gas still has to be heated, and a duty per kg stripped gas is then not defined. */
  @Test
  void solventWithoutAcidGasIsOnlyHeated() {
    SimpleAmineRegenerator regenerator = regenerate(solvent(250000.0, 0.0, 0.0));
    assertEquals(250000.0 / 3600.0 * SOLVENT_CP * 75.0, regenerator.getReboilerDutyKW(), 1.0);
    assertEquals(0.0, regenerator.getDesorptionDutyKW());
    assertTrue(Double.isNaN(regenerator.getSpecificReboilerDutyMJperKgCO2()));
    assertTrue(Double.isNaN(regenerator.getSpecificReboilerDutyMJperKgAcidGas()));
    assertEquals(0.0, regenerator.getAcidGasOutStream().getFlowRate("kg/hr"), 1.0e-9);
    assertBalanced(regenerator);
  }

  /** The overhead water ratio moves water between the outlets, and never takes more than the solvent has. */
  @Test
  void overheadWaterComesFromTheSolvent() {
    StreamInterface rich = absorb(0.03, 0.03, 250000.0).getRichAmineOutStream();
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("regenerator", rich);
    regenerator.setOverheadWaterMolRatio(0.0);
    regenerator.run();
    assertEquals(0.0, moles(regenerator.getAcidGasOutStream(), "water"), 1.0e-12);
    assertEquals(moles(rich, "water"), moles(regenerator.getLeanAmineOutStream(), "water"), 1.0e-6);
    assertBalanced(regenerator);

    regenerator.setOverheadWaterMolRatio(1.0e4);
    regenerator.run();
    assertEquals(moles(rich, "water"), moles(regenerator.getAcidGasOutStream(), "water"), 1.0e-6);
    assertBalanced(regenerator);

    assertThrows(IllegalArgumentException.class, () -> regenerator.setOverheadWaterMolRatio(-0.1));
    assertThrows(IllegalArgumentException.class, () -> regenerator.setOverheadWaterMolRatio(Double.NaN));
  }

  /** The heat of absorption warms the rich amine and closes the heat balance with the solvent heat capacity. */
  @Test
  void heatOfAbsorptionWarmsTheRichAmine() {
    SimpleAmineAbsorber absorber = absorb(0.06, 0.0, 250000.0);
    StreamInterface rich = absorber.getRichAmineOutStream();
    double absorbedCO2 = moles(rich, "CO2") - moles(absorber.getLeanAmineInStream(), "CO2");
    double heatPerMole = absorber.getHeatOfAbsorptionKW() / absorbedCO2;
    assertTrue(heatPerMole > 45.0 && heatPerMole < 56.0, "kJ/mol CO2: " + heatPerMole);
    double warmingK = absorber.getHeatOfAbsorptionKW() / (rich.getFlowRate("kg/sec") * SOLVENT_CP);
    assertEquals(45.0 + warmingK, rich.getTemperature("C"), 1.0e-6);
    assertTrue(warmingK > 10.0 && warmingK < 20.0, "warming K: " + warmingK);
    assertEquals(45.0, absorber.getLeanAmineInStream().getTemperature("C"), 1.0e-9);
  }

  /** Without absorbed gas there is no heat and no loading problem. */
  @Test
  void gasWithoutAcidGasLeavesTheSolventUnchanged() {
    SimpleAmineAbsorber absorber = absorb(0.0, 0.0, 250000.0);
    assertEquals(0.0, absorber.getHeatOfAbsorptionKW());
    assertEquals(45.0, absorber.getRichAmineOutStream().getTemperature("C"), 1.0e-9);
    assertTrue(absorber.getLoadingWarnings().isEmpty());
  }

  /** 60 t/h amine cannot hold the CO2 that 250 t/h can. The warning goes away when the unit is run with enough. */
  @Test
  void tooLittleAmineGivesLoadingWarning() {
    SimpleAmineAbsorber absorber = absorb(0.06, 0.0, 60000.0);
    assertTrue(absorber.getRichAmineLoading() > 1.0);
    assertFalse(absorber.getLoadingWarnings().isEmpty());
    assertTrue(absorber.getLoadingWarnings().get(0).contains("rich amine end"));
    assertFalse(absorber.validateDesign().get("solvent_loading").isPassed());
    assertTrue(absorber.getDesignSummary().contains("WARNING"));

    absorber.setLeanAmineInStream(solvent(250000.0, 0.01 * MDEA_FRACTION, 1.0e-6));
    absorber.run();
    assertTrue(absorber.getLoadingWarnings().isEmpty(), absorber.getLoadingWarnings().toString());
    assertTrue(absorber.validateDesign().get("solvent_loading").isPassed());
  }

  /**
   * NeqSim-Colab issue 1141: the loading warnings of the absorber, one for each end, are findings of the solved
   * process.
   *
   * @param solventKgPerHour amine flow
   * @param findings expected number of findings
   */
  @ParameterizedTest
  @CsvSource({"60000.0,2", "250000.0,0"})
  void loadingWarningIsAFindingOfTheProcess(double solventKgPerHour, int findings) {
    SimpleAmineAbsorber absorber = absorb(0.06, 0.0, solventKgPerHour);
    ProcessSystem process = new ProcessSystem();
    process.add(absorber);
    List<ValidationIssue> issues = ProcessValidator.amineLoadingIssues(process);
    assertEquals(findings, issues.size(), issues.toString());
    if (findings > 0) {
      assertEquals(ProcessValidator.AMINE_LOADING, issues.get(0).code);
      assertEquals(absorber.getName(), issues.get(0).location);
      assertEquals(absorber.getRichAmineLoading(), issues.get(0).value, 0.0);
      assertEquals(absorber.getName() + ": " + absorber.getLoadingWarnings().get(0), issues.get(0).message);
    }
  }

  /** H2S has no equilibrium model here, so the reaction limit is used. */
  @Test
  void tooLittleAmineForHydrogenSulfideGivesLoadingWarning() {
    assertFalse(absorb(0.0, 0.06, 60000.0).getLoadingWarnings().isEmpty());
    assertTrue(absorb(0.0, 0.06, 250000.0).getLoadingWarnings().isEmpty());
  }

  /** Activated MDEA has no equilibrium model here, so the reaction limit is used, and MDEA counts as its amine. */
  @Test
  void activatedAmineUsesTheReactionLimit() {
    SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("absorber", sourGas(0.06, 0.0));
    absorber.setAmineType("aMDEA");
    absorber.setLeanAmineInStream(solvent(60000.0, 0.0, 0.0));
    absorber.setCO2RemovalEfficiency(0.90);
    absorber.run();
    assertTrue(absorber.getHeatOfAbsorptionKW() > 0.0);
    assertEquals(1, absorber.getLoadingWarnings().size());
    assertTrue(absorber.getLoadingWarnings().get(0).contains("per mol amine"));
  }

  /** A lean amine with much CO2 left cannot give a sweet gas with little CO2. */
  @Test
  void poorlyRegeneratedAmineGivesWarningAtTheLeanEnd() {
    SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("absorber", sourGas(0.06, 0.0));
    absorber.setLeanAmineInStream(solvent(500000.0, 0.30 * MDEA_FRACTION, 0.0));
    absorber.setCO2RemovalEfficiency(0.999);
    absorber.run();
    assertTrue(absorber.getLoadingWarnings().stream().anyMatch(text -> text.contains("lean amine end")),
        absorber.getLoadingWarnings().toString());
  }

  /**
   * NeqSim-Colab issue 718: 100 t/h flue gas with 12 % CO2, 330 t/h of 30 wt% MEA and 90 % removal is an ordinary
   * design. The rich amine has 0.44 mol CO2 per mol MEA and a CO2 pressure of 0.04 bara, below the 0.13 bara in the
   * gas.
   */
  @Test
  void ordinaryFlueGasAbsorberWithMeaGivesNoWarning() {
    assertTrue(flueGasAbsorber(0.20).getLoadingWarnings().isEmpty(),
        flueGasAbsorber(0.20).getLoadingWarnings().toString());
    assertFalse(flueGasAbsorber(0.45).getLoadingWarnings().isEmpty());
  }

  private static SimpleAmineAbsorber flueGasAbsorber(double leanLoading) {
    neqsim.thermo.system.SystemInterface gas = new neqsim.thermo.system.SystemSrkEos(313.15, 1.1);
    gas.addComponent("CO2", 0.12);
    gas.addComponent("nitrogen", 0.88);
    gas.setMixingRule("classic");
    neqsim.process.equipment.stream.Stream flueGas = new neqsim.process.equipment.stream.Stream("flue gas", gas);
    flueGas.setFlowRate(100000.0, "kg/hr");
    flueGas.run();
    double amine = 330000.0 * 0.30 / 61.08e-3 / 3600.0;
    neqsim.thermo.system.SystemInterface liquid = new neqsim.thermo.system.SystemSrkEos(313.15, 1.1);
    liquid.addComponent("MEA", amine, "mole/sec");
    liquid.addComponent("water", 330000.0 * 0.70 / 18.015e-3 / 3600.0, "mole/sec");
    liquid.addComponent("CO2", leanLoading * amine, "mole/sec");
    liquid.setMixingRule("classic");
    neqsim.process.equipment.stream.Stream lean = new neqsim.process.equipment.stream.Stream("lean", liquid);
    lean.run();
    SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("absorber", flueGas);
    absorber.setAmineType("MEA");
    absorber.setLeanAmineInStream(lean);
    absorber.setCO2RemovalEfficiency(0.90);
    absorber.run();
    return absorber;
  }

  /** A solvent without the chosen amine is reported, because no loading can be calculated. */
  @Test
  void missingAmineInTheSolventIsReported() {
    SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("absorber", sourGas(0.06, 0.0));
    absorber.setAmineType("DEA");
    absorber.setLeanAmineInStream(solvent(250000.0, 0.0, 0.0));
    absorber.run();
    assertTrue(absorber.getLoadingWarnings().get(0).contains("contains no DEA"));
  }

  /**
   * An amine without data is refused by both units, and the amine that was set before is kept.
   *
   * @param name unknown name
   */
  @ParameterizedTest
  @ValueSource(strings = {"DGA", "XYZ", "", "MDEA 50"})
  void unknownAmineIsRefused(String name) {
    SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("absorber");
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("regenerator");
    absorber.setAmineType("dea");
    assertThrows(IllegalArgumentException.class, () -> absorber.setAmineType(name));
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> regenerator.setAmineType(name));
    assertTrue(error.getMessage().contains("Supported types"));
    assertEquals("DEA", absorber.getAmineType());
    assertThrows(IllegalArgumentException.class, () -> regenerator.setAmineType(null));
  }

  /** The names in the documentation are accepted in upper and lower case. */
  @Test
  void supportedAminesAreAccepted() {
    SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("regenerator");
    for (String name : new String[] {"MEA", "DEA", "MDEA", "AMDEA", "aMDEA", " mdea "}) {
      regenerator.setAmineType(name);
      assertEquals(name.trim().toUpperCase(java.util.Locale.ROOT), regenerator.getAmineType());
    }
  }
}
