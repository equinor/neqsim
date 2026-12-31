package neqsim.process.safety.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.safety.barrier.DocumentEvidence;
import neqsim.process.safety.depressurization.DepressurizationSimulator;
import neqsim.process.safety.depressurization.DepressurizationSimulator.DepressurizationResult;
import neqsim.process.safety.inventory.TrappedInventoryCalculator.InventoryResult;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for {@link TrappedInventoryCalculator}.
 *
 * @author ESOL
 * @version 1.0
 */
class TrappedInventoryCalculatorTest {

  /**
   * Verifies pipe and equipment volume inventory calculations for a gas case.
   */
  @Test
  void calculatesPipeAndEquipmentGasInventory() {
    TrappedInventoryCalculator calculator = new TrappedInventoryCalculator().setFluid(createGas())
        .setOperatingConditions(10.0, "bara", 27.0, "C").addPipeSegment("P-001", 0.10, 10.0, 0.0, createEvidence())
        .addEquipmentVolume("V-001", 1.0, 0.0, createEvidence());

    InventoryResult result = calculator.calculate();

    double expectedPipeVolume = Math.PI * 0.10 * 0.10 * 10.0 / 4.0;
    assertEquals(1.0 + expectedPipeVolume, result.getTotalVolumeM3(), 1.0e-10);
    assertEquals(result.getTotalVolumeM3(), result.getTotalGasVolumeM3(), 1.0e-10);
    assertTrue(result.getTotalGasMassKg() > 0.0);
    assertEquals(2, result.getSegmentResults().size());
    assertTrue(result.toJson().contains("P-001"));
  }

  /**
   * Verifies unit conversion for pipe and volume inputs.
   */
  @Test
  void convertsEngineeringUnits() {
    TrappedInventoryCalculator calculator = new TrappedInventoryCalculator().setFluid(createGas())
        .setOperatingConditions(145.0377, "psia", 80.6, "F")
        .addPipeSegment("P-UNIT", 4.0, "in", 32.80839895, "ft", 0.0, createEvidence())
        .addVolumeSegment("V-UNIT", 1000.0, "L", 0.0, createEvidence());

    InventoryResult result = calculator.calculate();

    double expectedPipeVolume = Math.PI * 0.1016 * 0.1016 * 10.0 / 4.0;
    assertEquals(1.0 + expectedPipeVolume, result.getTotalVolumeM3(), 1.0e-6);
    assertEquals(10.0, result.getPressureBara(), 1.0e-3);
    assertEquals(300.15, result.getTemperatureK(), 1.0e-10);
  }

  /**
   * Verifies fallback liquid inventory handling.
   */
  @Test
  void calculatesLiquidHoldupWithFallbackDensity() {
    TrappedInventoryCalculator calculator = new TrappedInventoryCalculator().setFluid(createGas())
        .setOperatingConditions(10.0, 300.15).setFallbackLiquidDensity(900.0)
        .addEquipmentVolume("KO-001", 2.0, 0.25, createEvidence());

    InventoryResult result = calculator.calculate();

    assertEquals(0.5, result.getTotalLiquidVolumeM3(), 1.0e-12);
    assertEquals(450.0, result.getTotalLiquidMassKg(), 1.0e-12);
    assertTrue(result.getTotalGasMassKg() > 0.0);
    assertEquals(1, result.getWarnings().size());
  }

  /**
   * Verifies invalid dimensions and fill fractions are rejected.
   */
  @Test
  void rejectsInvalidInputs() {
    TrappedInventoryCalculator calculator = new TrappedInventoryCalculator().setFluid(createGas())
        .setOperatingConditions(10.0, 300.15);

    assertThrows(IllegalArgumentException.class, () -> calculator.addPipeSegment("bad", -0.1, 10.0, 0.0, null));
    assertThrows(IllegalArgumentException.class, () -> calculator.addEquipmentVolume("bad-fill", 1.0, 1.2, null));
  }

  /**
   * Verifies evidence is retained in JSON output.
   */
  @Test
  void preservesEvidenceInJson() {
    InventoryResult result = new TrappedInventoryCalculator().setFluid(createGas()).setOperatingConditions(10.0, 300.15)
        .addEquipmentVolume("V-TRACE", 1.0, 0.0, createEvidence()).calculate();

    assertTrue(result.toJson().contains("S1-AA-PBP-2340"));
    assertTrue(result.toJson().contains("traceable"));
  }

  /**
   * Verifies missing document evidence is visible as a warning.
   */
  @Test
  void warnsWhenEvidenceIsMissing() {
    InventoryResult result = new TrappedInventoryCalculator().setFluid(createGas()).setOperatingConditions(10.0, 300.15)
        .addEquipmentVolume("V-NO-EVIDENCE", 1.0, 0.0, null).calculate();

    assertEquals(1, result.getWarnings().size());
    assertTrue(result.getWarnings().get(0).contains("V-NO-EVIDENCE"));
  }

  /**
   * Verifies the calculated gas inventory can initialize a depressurization simulation.
   */
  @Test
  void createsFluidForDepressurizationSimulator() {
    TrappedInventoryCalculator calculator = new TrappedInventoryCalculator().setFluid(createGas())
        .setOperatingConditions(20.0, 313.15).addEquipmentVolume("V-BD", 1.0, 0.0, createEvidence());

    SystemInterface lumpedFluid = calculator.createDepressurizationFluid();
    DepressurizationSimulator simulator = new DepressurizationSimulator(lumpedFluid, 1.0, 0.015, 0.72, 1.5e5)
        .setMaxTime(30.0).setTimeStep(1.0);
    DepressurizationResult result = simulator.run();

    assertNotNull(result);
    assertTrue(result.time.size() > 1);
    assertTrue(result.massKg.get(0) > result.massKg.get(result.massKg.size() - 1));
  }

  /**
   * Verifies the documented workflow for inventory and depressurization handoff.
   */
  @Test
  void documentedWorkflowCalculatesInventoryAndCreatesBlowdownFluid() {
    SystemInterface gas = new SystemSrkEos(300.15, 20.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.03);
    gas.setMixingRule("classic");

    DocumentEvidence evidence = new DocumentEvidence("E-INV-001", "P-ID-001", "Gas recompression P&ID", "A",
        "isolation boundary", 1, "references/P-ID-001.pdf",
        "Pipe P-100 and compressor casing inside the isolated boundary.", 0.90);

    TrappedInventoryCalculator calculator = new TrappedInventoryCalculator().setFluid(gas)
        .setOperatingConditions(20.0, "bara", 27.0, "C").addPipeSegment("P-100", 0.1524, 18.0, 0.0, evidence)
        .addEquipmentVolume("K-100 casing", 0.75, 0.0, evidence);

    InventoryResult inventory = calculator.calculate();
    double gasMassKg = inventory.getTotalGasMassKg();
    double isolatedVolumeM3 = inventory.getTotalVolumeM3();
    String inventoryJson = calculator.toJson();

    SystemInterface blowdownFluid = calculator.createDepressurizationFluid();
    DepressurizationSimulator simulator = new DepressurizationSimulator(blowdownFluid, inventory.getTotalGasVolumeM3(),
        0.010, 0.72, 1.5e5);
    simulator.setMaxTime(300.0);
    simulator.setTimeStep(1.0);
    DepressurizationResult blowdown = simulator.run();

    assertTrue(gasMassKg > 0.0);
    assertTrue(isolatedVolumeM3 > 0.75);
    assertTrue(inventoryJson.contains("P-100"));
    assertTrue(inventory.getWarnings().isEmpty());
    assertNotNull(blowdown);
    assertTrue(blowdown.time.size() > 1);
  }

  /**
   * The blowdown fluid is the gas phase with the reported gas mass, also when the feed holds condensate.
   *
   * @param liquidFillFraction liquid fill fraction of the vessel
   */
  @ParameterizedTest
  @ValueSource(doubles = {0.0, 0.3, 0.9})
  void blowdownFluidIsOnlyTheReportedGas(double liquidFillFraction) {
    TrappedInventoryCalculator calculator = richGasVessel(liquidFillFraction);
    InventoryResult inventory = calculator.calculate();

    SystemInterface gas = calculator.createDepressurizationFluid();

    assertEquals(1, gas.getNumberOfPhases());
    assertEquals(PhaseType.GAS, gas.getPhase(0).getType());
    assertEquals(inventory.getTotalGasMassKg(), massKg(gas), 1.0e-6 * inventory.getTotalGasMassKg());
    assertEquals(inventory.getTotalGasVolumeM3(), gas.getVolume("m3"), 0.02 * inventory.getTotalGasVolumeM3());
    assertEquals(0.0199, gas.getMolarMass(), 0.0001);
  }

  /**
   * The simulator starts with the reported gas mass, and cools as far as gas without condensate does.
   */
  @Test
  void blowdownOfRichGasStartsWithTheReportedMass() {
    TrappedInventoryCalculator calculator = richGasVessel(0.0);
    InventoryResult inventory = calculator.calculate();

    DepressurizationResult blowdown = blowDown(calculator.createDepressurizationFluid(),
        inventory.getTotalGasVolumeM3());

    assertEquals(inventory.getTotalGasMassKg(), blowdown.massKg.get(0), 0.02 * inventory.getTotalGasMassKg());
    double lowestTemperatureK = blowdown.temperatureK.stream().mapToDouble(Double::doubleValue).min().getAsDouble();
    // -88.8 C for the gas phase alone. The whole feed, with its condensate, gave only -30.7 C.
    assertEquals(273.15 - 88.8, lowestTemperatureK, 2.0);
  }

  /**
   * The documented workflow for a section with liquid keeps both reported masses and gives a longer blowdown.
   */
  @Test
  void totalInventoryFluidHoldsTheReportedGasAndLiquid() {
    TrappedInventoryCalculator calculator = richGasVessel(0.3);
    InventoryResult inventory = calculator.calculate();

    SystemInterface contents = calculator.createTotalInventoryFluid();

    assertEquals(2, contents.getNumberOfPhases());
    assertEquals(inventory.getTotalMassKg(), massKg(contents), 1.0e-6 * inventory.getTotalMassKg());
    assertEquals(inventory.getTotalGasMassKg(), phaseMassKg(contents, "gas"), 1.0e-3 * inventory.getTotalGasMassKg());
    assertEquals(inventory.getTotalLiquidMassKg(), phaseMassKg(contents, "oil"),
        1.0e-3 * inventory.getTotalLiquidMassKg());
    assertEquals(inventory.getTotalVolumeM3(), contents.getVolume("m3"), 0.02 * inventory.getTotalVolumeM3());

    double withLiquid = timeTo7BaraS(blowDown(contents, inventory.getTotalVolumeM3()));
    double gasOnly = timeTo7BaraS(blowDown(calculator.createDepressurizationFluid(), inventory.getTotalGasVolumeM3()));
    assertEquals(415.0, withLiquid, 10.0);
    assertEquals(210.0, gasOnly, 5.0);
  }

  /**
   * Without liquid in the section the two fluids are the same.
   */
  @Test
  void totalInventoryFluidEqualsBlowdownFluidWithoutLiquid() {
    TrappedInventoryCalculator calculator = richGasVessel(0.0);

    SystemInterface total = calculator.createTotalInventoryFluid();
    SystemInterface gas = calculator.createDepressurizationFluid();

    assertEquals(massKg(gas), massKg(total), 1.0e-6 * massKg(gas));
    assertEquals(gas.getMolarMass(), total.getMolarMass(), 1.0e-9);
  }

  /**
   * A liquid-full section has no gas to blow down, but its total inventory is available without a warning.
   */
  @Test
  void liquidFullSectionGivesOnlyTotalInventory() {
    TrappedInventoryCalculator calculator = oilVessel(1.0);
    InventoryResult inventory = calculator.calculate();

    assertTrue(inventory.getWarnings().isEmpty());
    assertEquals(inventory.getTotalLiquidMassKg(), massKg(calculator.createTotalInventoryFluid()), 1.0e-3);
    IllegalStateException error = assertThrows(IllegalStateException.class, calculator::createDepressurizationFluid);
    assertTrue(error.getMessage().contains("createTotalInventoryFluid"));
  }

  /**
   * Oil without gas is not reported as gas, and a blowdown fluid is refused.
   */
  @Test
  void gasSpaceWithoutGasPhaseIsNotFilledWithOil() {
    TrappedInventoryCalculator calculator = oilVessel(0.6);
    InventoryResult inventory = calculator.calculate();

    assertEquals(0.0, inventory.getTotalGasMassKg());
    assertEquals(0.0, inventory.getGasDensityKgPerM3());
    assertTrue(inventory.getTotalLiquidMassKg() > 4000.0);
    assertEquals(1, inventory.getWarnings().size());
    assertTrue(inventory.getWarnings().get(0).startsWith("No gas phase found"));
    assertThrows(IllegalStateException.class, calculator::createDepressurizationFluid);
    assertThrows(IllegalStateException.class, calculator::createTotalInventoryFluid);
  }

  /**
   * A liquid space needs a liquid phase, because the fallback density has no composition.
   */
  @Test
  void totalInventoryFluidRefusesUnknownLiquid() {
    TrappedInventoryCalculator calculator = new TrappedInventoryCalculator().setFluid(createGas())
        .setOperatingConditions(10.0, 300.15).addEquipmentVolume("KO-002", 2.0, 0.25, createEvidence());

    IllegalStateException error = assertThrows(IllegalStateException.class, calculator::createTotalInventoryFluid);
    assertTrue(error.getMessage().contains("no liquid phase"));
  }

  /**
   * With both oil and water in the fluid, the user is told that the liquid volume is counted as oil.
   */
  @Test
  void warnsWhenTheFluidHasOilAndWater() {
    SystemInterface wetRichGas = createRichGas();
    wetRichGas.addComponent("water", 0.3);
    wetRichGas.setMixingRule("classic");
    wetRichGas.setMultiPhaseCheck(true);

    InventoryResult inventory = new TrappedInventoryCalculator().setFluid(wetRichGas)
        .setOperatingConditions(40.0, "bara", 30.0, "C").addEquipmentVolume("V-WET", 10.0, 0.3, createEvidence())
        .calculate();

    assertEquals(1, inventory.getWarnings().size());
    assertTrue(inventory.getWarnings().get(0).contains("both oil and water"));
  }

  /**
   * Creates a 10 m3 vessel with rich gas and condensate at 40 bara and 30 C.
   *
   * @param liquidFillFraction liquid fill fraction of the vessel
   * @return configured calculator
   */
  private TrappedInventoryCalculator richGasVessel(double liquidFillFraction) {
    return new TrappedInventoryCalculator().setFluid(createRichGas()).setOperatingConditions(40.0, "bara", 30.0, "C")
        .addEquipmentVolume("V-RICH", 10.0, liquidFillFraction, createEvidence());
  }

  /**
   * Creates a 10 m3 vessel with oil that has no gas phase at 10 bara and 30 C.
   *
   * @param liquidFillFraction liquid fill fraction of the vessel
   * @return configured calculator
   */
  private TrappedInventoryCalculator oilVessel(double liquidFillFraction) {
    SystemInterface oil = new SystemPrEos(303.15, 10.0);
    oil.addComponent("methane", 0.02);
    oil.addComponent("n-butane", 0.05);
    oil.addComponent("n-heptane", 0.43);
    oil.addComponent("nC10", 0.50);
    oil.setMixingRule("classic");
    return new TrappedInventoryCalculator().setFluid(oil).setOperatingConditions(10.0, "bara", 30.0, "C")
        .addEquipmentVolume("V-OIL", 10.0, liquidFillFraction, createEvidence());
  }

  /**
   * Creates a Peng-Robinson gas with 10 % n-heptane, which condenses in part at 40 bara and 30 C.
   *
   * @return configured rich gas
   */
  private SystemInterface createRichGas() {
    SystemInterface gas = new SystemPrEos(303.15, 40.0);
    gas.addComponent("methane", 0.70);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.07);
    gas.addComponent("n-butane", 0.05);
    gas.addComponent("n-heptane", 0.10);
    gas.setMixingRule("classic");
    return gas;
  }

  /**
   * Blows a vessel down through a 20 mm orifice to 1.5 bara.
   *
   * @param contents vessel contents
   * @param volumeM3 vessel volume in m3
   * @return time series of the blowdown
   */
  private DepressurizationResult blowDown(SystemInterface contents, double volumeM3) {
    return new DepressurizationSimulator(contents, volumeM3, 0.020, 0.72, 1.5e5).setMaxTime(3000.0).setTimeStep(1.0)
        .run();
  }

  /**
   * Finds when the pressure has fallen to 7 bara.
   *
   * @param blowdown blowdown time series
   * @return time in s, or NaN when the pressure stays higher
   */
  private double timeTo7BaraS(DepressurizationResult blowdown) {
    for (int i = 0; i < blowdown.time.size(); i++) {
      if (blowdown.pressureBara.get(i) <= 7.0) {
        return blowdown.time.get(i);
      }
    }
    return Double.NaN;
  }

  /**
   * Calculates the total mass of a fluid.
   *
   * @param fluid initialized fluid
   * @return mass in kg
   */
  private double massKg(SystemInterface fluid) {
    return fluid.getTotalNumberOfMoles() * fluid.getMolarMass();
  }

  /**
   * Calculates the mass of one phase.
   *
   * @param fluid initialized fluid
   * @param phaseName phase name, for example gas or oil
   * @return mass in kg
   */
  private double phaseMassKg(SystemInterface fluid, String phaseName) {
    return fluid.getPhase(phaseName).getNumberOfMolesInPhase() * fluid.getPhase(phaseName).getMolarMass();
  }

  /**
   * Creates a methane-rich SRK gas fluid for tests.
   *
   * @return configured test gas
   */
  private SystemInterface createGas() {
    SystemInterface gas = new SystemSrkEos(300.15, 10.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.03);
    gas.setMixingRule("classic");
    return gas;
  }

  /**
   * Creates reusable document evidence for tests.
   *
   * @return traceable document evidence
   */
  private DocumentEvidence createEvidence() {
    return new DocumentEvidence("E-INV-001", "S1-AA-PBP-2340", "P&ID gas recompression systems recompressor", "M5",
        "zone C4", 1, "references/S1-AA-PBP-2340.pdf", "23A-KA01 isolated volume boundary.", 0.90);
  }
}
