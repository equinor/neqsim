package neqsim.process.equipment.distillation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks the driving force, equilibrium and diffusivity of {@link RateBasedPackedColumn} against flashes and the
 * Colburn equation for packed columns. All cases are synthetic and use no mass-transfer correction factor.
 *
 * @author NeqSim
 * @version 1.0
 */
class RateBasedPackedColumnDrivingForceTest {
  /** Gas feed in kg/h. */
  private static final double GAS_FLOW = 50000.0;

  /**
   * Limits of the segment equation, and values that would overflow a direct evaluation.
   *
   * @param transferUnits number of transfer units
   * @param strippingFactor stripping factor
   * @param expected exact value
   */
  @ParameterizedTest
  @CsvSource({"2.0, 0.0, 0.8646647167633873", "2.0, 1.0, 0.6666666666666666", "1e-8, 0.7, 1e-8", "1e6, 0.5, 1.0",
      "1e6, 5.0, 0.2", "1e6, 1e12, 1e-12", "2.0, 1.0000000001, 0.6666666666", "0.0, 0.5, 0.0", "-1.0, 0.5, 0.0",
      "NaN, 0.5, 0.0", "1.0, NaN, 0.0"})
  void effectivenessHasTheRightLimits(double transferUnits, double strippingFactor, double expected) {
    double actual = RateBasedPackedColumn.counterCurrentEffectiveness(transferUnits, strippingFactor);
    assertEquals(expected, actual, 1.0e-8 * Math.max(expected, 1.0e-12));
  }

  /**
   * The packing takes the gas below one equilibrium stage, also with the default film model.
   *
   * @param filmModel film model to test
   */
  @ParameterizedTest
  @EnumSource(RateBasedPackedColumn.FilmModel.class)
  void glycolContactorDriesTheGasBetterThanOneStage(RateBasedPackedColumn.FilmModel filmModel) {
    Stream gas = wetGas();
    Stream glycol = glycol(3000.0, 0.01);
    RateBasedPackedColumn column = contactor(gas, glycol, 8.0, 5);
    column.setFilmModel(filmModel);
    column.run();

    double oneStage = waterPpm(oneStageOutlet(gas, glycol));
    assertEquals(77.7, oneStage, 1.0);
    assertTrue(waterPpm(column.getGasOutStream()) < 0.95 * oneStage,
        "outlet " + waterPpm(column.getGasOutStream()) + " ppm, one stage " + oneStage + " ppm");
    double waterBalance = water(gas) + water(glycol) - water(column.getGasOutStream())
        - water(column.getLiquidOutStream());
    assertEquals(0.0, waterBalance, 1.0e-5 * water(gas));
  }

  /** More glycol and more packing both give drier gas. */
  @Test
  void moreGlycolAndMorePackingGiveDrierGas() {
    double base = outletPpm(3000.0, 8.0, 5);
    assertTrue(outletPpm(10000.0, 8.0, 5) < 0.8 * base);
    assertTrue(outletPpm(3000.0, 4.0, 5) > 1.5 * base);
    double tall = outletPpm(3000.0, 30.0, 5);
    assertTrue(tall < 0.8 * base);

    // Not drier than equilibrium with the lean glycol.
    Stream glycol = glycol(3000.0, 0.01);
    double leanWater = glycol.getFluid().getPhase(0).getComponent("water").getx();
    assertTrue(tall > 0.95e6 * flashEquilibriumRatio(0.01) * leanWater);
  }

  /** The number of segments is a numerical choice and must not decide the result. */
  @Test
  void resultHardlyDependsOnTheNumberOfSegments() {
    double fine = outletPpm(3000.0, 8.0, 12);
    assertEquals(fine, outletPpm(3000.0, 8.0, 3), 0.03 * fine);
    assertEquals(fine, outletPpm(3000.0, 8.0, 1), 0.10 * fine);
  }

  /** K for water is that of a CPA flash, also when the feeds do not contain the same components. */
  @Test
  void equilibriumRatioIsThatOfTheFluidModel() {
    Stream gas = stream(cpa(), 10, GAS_FLOW, "methane", 0.9993, "water", 0.0007);
    Stream glycol = stream(cpa(), 10, 3000.0, "water", 0.01 / 18.015, "TEG", 0.99 / 150.17);
    RateBasedPackedColumn separateLists = contactor(gas, glycol, 8.0, 3);
    separateLists.run();
    RateBasedPackedColumn sameList = contactor(wetGas(), glycol(3000.0, 0.01), 8.0, 3);
    sameList.run();

    double expected = flashEquilibriumRatio(0.01);
    assertEquals(0.00048, expected, 0.00001);
    for (RateBasedPackedColumn column : new RateBasedPackedColumn[] {separateLists, sameList}) {
      double ratio = topSegment(column).getInterfaceEquilibriumRatios().get("water");
      assertEquals(expected, ratio, 0.05 * expected);
    }
    double reference = waterPpm(sameList.getGasOutStream());
    assertEquals(reference, waterPpm(separateLists.getGasOutStream()), 0.02 * reference);
  }

  /** One segment agrees with the Colburn equation when it is calculated from the reported film coefficients. */
  @Test
  void resultAgreesWithHandCalculation() {
    Stream gas = wetGas();
    Stream glycol = glycol(3000.0, 0.01);
    RateBasedPackedColumn column = contactor(gas, glycol, 8.0, 10);
    column.setFilmModel(RateBasedPackedColumn.FilmModel.OVERALL_TWO_RESISTANCE);
    column.run();

    RateBasedPackedColumn.SegmentResult segment = topSegment(column);
    double ratio = segment.getInterfaceEquilibriumRatios().get("water");
    double gasMolarDensity = segment.getGasDensity() / gas.getFluid().getMolarMass();
    double liquidMolarDensity = segment.getLiquidDensity() / glycol.getFluid().getMolarMass();
    double gasMoles = gas.getFluid().getTotalNumberOfMoles();
    double liquidMoles = glycol.getFluid().getTotalNumberOfMoles();
    double volume = Math.PI / 4.0 * 1.2 * 1.2 * 8.0;
    double units = volume / gasMoles
        / (1.0 / (segment.getKGa() * gasMolarDensity) + ratio / (segment.getKLa() * liquidMolarDensity));
    double stripping = ratio * gasMoles / liquidMoles;
    double leanEquilibrium = ratio * glycol.getFluid().getPhase(0).getComponent("water").getx();
    double exponential = Math.exp(-units * (1.0 - stripping));
    double expected = 700.0 - (700.0 - 1.0e6 * leanEquilibrium) * (1.0 - exponential) / (1.0 - stripping * exponential);

    assertEquals(expected, waterPpm(column.getGasOutStream()), 0.05 * expected);
  }

  /** Diffusivity in gas at 70 bara is far below the 1.5e-5 m2/s that fits gas at 1 bara. */
  @Test
  void diffusivityIsCalculatedAtThePressureOfTheColumn() {
    RateBasedPackedColumn column = contactor(wetGas(), glycol(3000.0, 0.01), 8.0, 1);
    column.run();
    RateBasedPackedColumn.SegmentResult segment = topSegment(column);
    assertTrue(segment.getGasDiffusivity() > 2.0e-7 && segment.getGasDiffusivity() < 8.0e-7,
        "gas diffusivity " + segment.getGasDiffusivity());
    assertTrue(segment.getLiquidDiffusivity() > 1.0e-11 && segment.getLiquidDiffusivity() < 1.0e-9,
        "liquid diffusivity " + segment.getLiquidDiffusivity());
  }

  /** Dry gas strips wet glycol, and does not get more water than equilibrium with the feed allows. */
  @Test
  void dryGasStripsWetGlycolUpToEquilibrium() {
    Stream gas = stream(cpa(), 10, 5000.0, "methane", 1.0, "water", 1.0e-9, "TEG", 1.0e-12);
    Stream glycol = glycol(3000.0, 0.05);
    RateBasedPackedColumn column = contactor(gas, glycol, 8.0, 5);
    column.run();

    assertTrue(column.getComponentTransferTotals().get("water") < 0.0);
    double equilibrium = 1.0e6 * flashEquilibriumRatio(0.05)
        * glycol.getFluid().getPhase(0).getComponent("water").getx();
    double outlet = waterPpm(column.getGasOutStream());
    assertTrue(outlet > 0.8 * equilibrium && outlet < 1.05 * equilibrium, outlet + " and " + equilibrium + " ppm");
  }

  /** The interface lies between the phases: below the bulk gas, above the bulk liquid, and in equilibrium. */
  @Test
  void interfaceCompositionIsBetweenTheBulkPhases() {
    Stream gas = wetGas();
    Stream glycol = glycol(3000.0, 0.01);
    RateBasedPackedColumn column = contactor(gas, glycol, 8.0, 1);
    column.run();
    RateBasedPackedColumn.SegmentResult segment = topSegment(column);
    double gasSide = segment.getInterfaceGasMoleFractions().get("water");
    double liquidSide = segment.getInterfaceLiquidMoleFractions().get("water");
    assertTrue(gasSide < 0.0007);
    assertTrue(liquidSide > glycol.getFluid().getPhase(0).getComponent("water").getx());
    assertEquals(segment.getInterfaceEquilibriumRatios().get("water"), gasSide / liquidSide, 1.0e-9);
  }

  /** A component can be absorbed in a liquid that does not contain it, which stopped with an index error before. */
  @Test
  void liquidWithoutTheTransferComponentAbsorbsIt() {
    Stream gas = stream(new SystemSrkEos(303.15, 70.0), 2, GAS_FLOW, "methane", 0.95, "propane", 0.05);
    Stream oil = stream(new SystemSrkEos(303.15, 70.0), 2, 60000.0, "nC10", 1.0);
    RateBasedPackedColumn column = contactor(gas, oil, 8.0, 5);
    column.setTransferComponents("propane");
    column.run();

    double absorbed = column.getComponentTransferTotals().get("propane");
    assertTrue(absorbed > 0.0);
    assertEquals(absorbed, column.getLiquidOutStream().getFluid().getComponent("propane").getNumberOfmoles(), 1.0e-4);
  }

  /** When the gas can take up all of the liquid there are no two phases to flash, but the liquid still evaporates. */
  @Test
  void smallLiquidFlowEvaporatesIntoDryGas() {
    Stream gas = stream(new SystemSrkEos(303.15, 70.0), 2, GAS_FLOW, "methane", 1.0);
    Stream heptane = stream(new SystemSrkEos(303.15, 70.0), 2, 100.0, "n-heptane", 1.0);
    RateBasedPackedColumn column = contactor(gas, heptane, 8.0, 5);
    column.setTransferComponents("n-heptane");
    column.run();

    double feed = heptane.getFluid().getTotalNumberOfMoles();
    assertTrue(-column.getComponentTransferTotals().get("n-heptane") > 0.9 * feed);
    assertTrue(-column.getComponentTransferTotals().get("n-heptane") <= feed);
  }

  /** The explicitly allowed unit inventory fraction must conserve the donor and receiver at complete evaporation. */
  @Test
  void fullInventoryFractionPreservesComponentBalance() {
    Stream gas = stream(new SystemSrkEos(303.15, 70.0), 2, GAS_FLOW, "methane", 1.0);
    Stream heptane = stream(new SystemSrkEos(303.15, 70.0), 2, 100.0, "n-heptane", 1.0);
    RateBasedPackedColumn column = contactor(gas, heptane, 30.0, 5);
    column.setTransferComponents("n-heptane");
    column.setMaxTransferFractionPerSegment(1.0);
    column.run();

    double feed = heptane.getFluid().getTotalNumberOfMoles();
    double gasOutlet = column.getGasOutStream().getFluid().getComponent("n-heptane").getNumberOfmoles();
    double liquidOutlet = column.getLiquidOutStream().getFluid().getComponent("n-heptane").getNumberOfmoles();
    double transferred = -column.getComponentTransferTotals().get("n-heptane");
    assertTrue(transferred > 0.9 * feed);
    assertTrue(liquidOutlet >= 0.0);
    assertEquals(feed, gasOutlet + liquidOutlet, 1.0e-10 * feed);
    assertEquals(gasOutlet, transferred, 1.0e-10 * feed);
  }

  /** The glycol example in docs/process/equipment/absorbers.md. */
  @Test
  void documentedGlycolExampleGivesTheDocumentedResult() {
    SystemInterface gasFluid = new SystemSrkCPAstatoil(303.15, 70.0);
    gasFluid.addComponent("methane", 0.9993);
    gasFluid.addComponent("water", 0.0007);
    gasFluid.setMixingRule(10);
    Stream wetGas = new Stream("wet gas", gasFluid);
    wetGas.setFlowRate(50000.0, "kg/hr");
    wetGas.run();

    SystemInterface glycolFluid = new SystemSrkCPAstatoil(303.15, 70.0);
    glycolFluid.addComponent("water", 0.01 / 18.015);
    glycolFluid.addComponent("TEG", 0.99 / 150.17);
    glycolFluid.setMixingRule(10);
    Stream leanTeg = new Stream("lean TEG", glycolFluid);
    leanTeg.setFlowRate(3000.0, "kg/hr");
    leanTeg.run();

    RateBasedPackedColumn contactor = new RateBasedPackedColumn("TEG contactor", wetGas, leanTeg);
    contactor.setColumnDiameter(1.2);
    contactor.setPackedHeight(8.0);
    contactor.setNumberOfSegments(5);
    contactor.setMaxIterations(50);
    contactor.setConvergenceTolerance(1.0e-6);
    contactor.setTransferComponents("water");
    contactor.run();

    double waterPpm = 1.0e6 * contactor.getGasOutStream().getFluid().getPhase("gas").getComponent("water").getx();
    assertTrue(contactor.solved());
    assertFalse(contactor.getSegmentResults().isEmpty());
    assertEquals(59.0, waterPpm, 1.0);
  }

  /**
   * CPA fluid at the conditions of the contactor.
   *
   * @return empty CPA fluid at 30 °C and 70 bara
   */
  private static SystemInterface cpa() {
    return new SystemSrkCPAstatoil(303.15, 70.0);
  }

  /**
   * Methane with 700 ppm water.
   *
   * @return solved gas stream
   */
  private static Stream wetGas() {
    return stream(cpa(), 10, GAS_FLOW, "methane", 0.9993, "water", 0.0007, "TEG", 1.0e-12);
  }

  /**
   * Triethylene glycol with water.
   *
   * @param kgPerHour mass flow in kg/h
   * @param waterMassFraction mass fraction of water
   * @return solved glycol stream
   */
  private static Stream glycol(double kgPerHour, double waterMassFraction) {
    return stream(cpa(), 10, kgPerHour, "methane", 1.0e-9, "water", waterMassFraction / 18.015, "TEG",
        (1.0 - waterMassFraction) / 150.17);
  }

  /**
   * Build and solve a stream.
   *
   * @param fluid empty fluid
   * @param mixingRule mixing rule number
   * @param kgPerHour mass flow in kg/h
   * @param composition component names, each followed by its moles
   * @return solved stream
   */
  private static Stream stream(SystemInterface fluid, int mixingRule, double kgPerHour, Object... composition) {
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], (Double) composition[i + 1]);
    }
    fluid.setMixingRule(mixingRule);
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(kgPerHour, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Column of 1.2 m diameter that transfers water.
   *
   * @param gas gas feed
   * @param liquid liquid feed
   * @param height packed height in m
   * @param segments number of segments
   * @return configured column that is not run
   */
  private static RateBasedPackedColumn contactor(Stream gas, Stream liquid, double height, int segments) {
    RateBasedPackedColumn column = new RateBasedPackedColumn("contactor", gas, liquid);
    column.setColumnDiameter(1.2);
    column.setPackedHeight(height);
    column.setNumberOfSegments(segments);
    column.setMaxIterations(100);
    column.setConvergenceTolerance(1.0e-6);
    column.setTransferComponents("water");
    return column;
  }

  /**
   * Water in the gas from a glycol contactor.
   *
   * @param glycolFlow glycol flow in kg/h
   * @param height packed height in m
   * @param segments number of segments
   * @return water in the outlet gas in mole ppm
   */
  private static double outletPpm(double glycolFlow, double height, int segments) {
    RateBasedPackedColumn column = contactor(wetGas(), glycol(glycolFlow, 0.01), height, segments);
    column.run();
    return waterPpm(column.getGasOutStream());
  }

  /**
   * Result of the segment where the lean liquid enters.
   *
   * @param column solved column
   * @return result of the top segment
   */
  private static RateBasedPackedColumn.SegmentResult topSegment(RateBasedPackedColumn column) {
    return column.getSegmentResults().get(column.getSegmentResults().size() - 1);
  }

  /**
   * Bring both feeds to equilibrium in one stage.
   *
   * @param gas gas feed
   * @param glycol glycol feed
   * @return mixed and flashed stream
   */
  private static StreamInterface oneStageOutlet(Stream gas, Stream glycol) {
    Mixer stage = new Mixer("one stage");
    stage.addStream(gas);
    stage.addStream(glycol);
    stage.run();
    return stage.getOutletStream();
  }

  /**
   * K for water from a flash of much glycol with some gas, so that the glycol keeps its water content.
   *
   * @param waterMassFraction mass fraction of water in the glycol
   * @return ratio of water mole fraction in gas and glycol
   */
  private static double flashEquilibriumRatio(double waterMassFraction) {
    SystemInterface fluid = oneStageOutlet(stream(cpa(), 10, 10.0, "methane", 1.0, "water", 1.0e-6, "TEG", 1.0e-12),
        glycol(3000.0, waterMassFraction)).getFluid();
    return fluid.getPhase("gas").getComponent("water").getx()
        / fluid.getPhase(fluid.getNumberOfPhases() - 1).getComponent("water").getx();
  }

  /**
   * Amount of water in a stream.
   *
   * @param stream stream to read
   * @return water in mol/s
   */
  private static double water(StreamInterface stream) {
    return stream.getFluid().getComponent("water").getNumberOfmoles();
  }

  /**
   * Water content of the gas phase.
   *
   * @param stream stream to read
   * @return water in mole ppm
   */
  private static double waterPpm(StreamInterface stream) {
    return 1.0e6 * stream.getFluid().getPhase("gas").getComponent("water").getx();
  }
}
