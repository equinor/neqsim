package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.PolytropicPerformance.PropertyModel;
import neqsim.process.equipment.compressor.PolytropicPerformance.Result;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos1978;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * External polytropic benchmarks, ideal-gas limits and property-model selection.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class PolytropicPerformanceTest {
  private static final double PSI_TO_BAR = 0.06894757293;
  private static final double FOOT_POUND_PER_POUND_TO_J_PER_KG = 0.3048 * 9.80665;
  private static final String MULTISTEP = "sandberg_colby_multistep";

  /**
   * Builds an equilibrated pure-gas endpoint for a test.
   *
   * @param component database component name
   * @param temperature temperature in K
   * @param pressure absolute pressure in bar
   * @return initialized system
   */
  private static SystemInterface gas(String component, double temperature, double pressure) {
    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return fluid;
  }

  /** Checks the measured-state calculation against published pure-methane case AW. */
  @Test
  void reproducesPublishedMethaneCase() {
    SystemInterface inlet = gas("methane", (100.0 - 32.0) / 1.8 + 273.15, 100.0 * PSI_TO_BAR);
    SystemInterface outlet = gas("methane", (290.0 - 32.0) / 1.8 + 273.15, 300.0 * PSI_TO_BAR);
    Result direct = PolytropicPerformance.evaluate(inlet, outlet, "sandberg_colby", PropertyModel.GERG2008, 10, 1e-5);
    Result huntington = PolytropicPerformance.evaluate(inlet, outlet, "huntington", PropertyModel.GERG2008, 10, 1e-5);
    Result integrated = PolytropicPerformance.evaluate(inlet, outlet, MULTISTEP, PropertyModel.GERG2008, 10, 1e-5);

    // Sandberg and Colby (2013), Appendix C, case AW, proposed method. Head tolerance is 0.1%.
    assertEquals(0.8159, direct.getEfficiency(), 1e-4);
    assertEquals(68386.0 * FOOT_POUND_PER_POUND_TO_J_PER_KG, direct.getHeadJPerKg(), 205.0);
    // Huntington (2020), Polytropic Calculation Wars Are Over, case SC AW, 3-point and SC fp Step (20 intervals).
    assertEquals(0.8166958, huntington.getEfficiency(), 2e-4);
    assertEquals(0.8166940, integrated.getEfficiency(), 2e-4);
    assertTrue(integrated.getSteps() > 10);
    assertTrue(direct.getHeadJPerKg() < integrated.getHeadJPerKg());
    double[] suction = inlet.getPhase(0).getProperties_GERG2008();
    double[] discharge = outlet.getPhase(0).getProperties_GERG2008();
    double volumeRatio = suction[1] * inlet.getTemperature() * outlet.getPressure()
        / (discharge[1] * outlet.getTemperature() * inlet.getPressure());
    assertEquals(Math.log(3.0) / Math.log(volumeRatio), huntington.getExponent(), 1e-8);
  }

  /** High-pressure CO2 case SC AU exercises real-gas curvature where the method ordering reverses. */
  @Test
  void reproducesPublishedCarbonDioxideOrdering() {
    SystemInterface inlet = gas("CO2", (100.0 - 32.0) / 1.8 + 273.15, 1000.0 * PSI_TO_BAR);
    SystemInterface outlet = gas("CO2", (459.9 - 32.0) / 1.8 + 273.15, 9222.4 * PSI_TO_BAR);
    Result direct = PolytropicPerformance.evaluate(inlet, outlet, "sandberg_colby", PropertyModel.GERG2008, 10, 1e-5);
    Result huntington = PolytropicPerformance.evaluate(inlet, outlet, "huntington", PropertyModel.GERG2008, 10, 1e-5);
    Result integrated = PolytropicPerformance.evaluate(inlet, outlet, MULTISTEP, PropertyModel.GERG2008, 10, 1e-5);
    // Huntington (2020), case SC AU: Sandberg-Colby, 3-point Huntington and SC fp Step (20 intervals).
    assertEquals(0.8232454, direct.getEfficiency(), 3e-4);
    assertEquals(0.8201755, huntington.getEfficiency(), 3e-4);
    assertEquals(0.8205012, integrated.getEfficiency(), 3e-4);
    assertTrue(huntington.getEfficiency() < integrated.getEfficiency());
    assertTrue(integrated.getEfficiency() < direct.getEfficiency());
    String[] methods = {"sandberg_colby", "huntington", MULTISTEP};
    Result[] measured = {direct, huntington, integrated};
    for (int i = 0; i < methods.length; i++) {
      double temperature = PolytropicPerformance.dischargeTemperature(inlet, outlet.getPressure(),
          measured[i].getEfficiency(), methods[i], PropertyModel.GERG2008, 10, 1e-5);
      assertEquals(outlet.getTemperature(), temperature, 0.01, methods[i]);
    }
  }

  /** The dilute monatomic limit has a closed-form solution for the polytropic path. */
  @Test
  void approachesIdealHeliumLimitAndRefinesThePath() {
    double inletTemperature = 300.0;
    double inletPressure = 0.01;
    double pressureRatio = 2.0;
    double efficiency = 0.8;
    // For ideal monatomic helium Cp/R = 5/2. eta*dH = V*dP gives this endpoint.
    double dischargeTemperature = inletTemperature * Math.pow(pressureRatio, 0.4 / efficiency);
    SystemInterface inlet = gas("helium", inletTemperature, inletPressure);
    SystemInterface outlet = gas("helium", dischargeTemperature, inletPressure * pressureRatio);
    Result direct = PolytropicPerformance.evaluate(inlet, outlet, "sandberg_colby", PropertyModel.VEGA, 10, 1e-5);
    Result threePoint = PolytropicPerformance.evaluate(inlet, outlet, "huntington", PropertyModel.VEGA, 10, 1e-5);
    Result loose = PolytropicPerformance.evaluate(inlet, outlet, MULTISTEP, PropertyModel.VEGA, 5, 1e-5);
    Result tight = PolytropicPerformance.evaluate(inlet, outlet, MULTISTEP, PropertyModel.VEGA, 5, 1e-7);
    assertEquals(efficiency, threePoint.getEfficiency(), 3e-5);
    assertEquals(efficiency, tight.getEfficiency(), 3e-5);
    assertTrue(Math.abs(efficiency - direct.getEfficiency()) > 1e-3);
    assertTrue(tight.getSteps() > loose.getSteps());
    assertEquals(2.0, threePoint.getExponent(), 5e-5);
  }

  /** All three methods recover the measured temperature without modifying the measured inlet. */
  @Test
  void recoversMeasuredDischargeTemperature() {
    SystemInterface inlet = gas("methane", 300.0, 37.0);
    SystemInterface outlet = gas("methane", 401.0, 110.0);
    String[] methods = {"sandberg_colby", "huntington", MULTISTEP};
    for (String method : methods) {
      Result performance = PolytropicPerformance.evaluate(inlet, outlet, method);
      double temperature = PolytropicPerformance.dischargeTemperature(inlet, 110.0, performance.getEfficiency(), method,
          PropertyModel.EOS, 10, 1e-5);
      assertEquals(401.0, temperature, 0.01, method);
    }
    assertEquals(37.0, inlet.getPressure(), 1e-12);
    assertEquals(300.0, inlet.getTemperature(), 1e-12);
    assertEquals(401.0, outlet.getTemperature(), 1e-12);
  }

  /**
   * Compresses dilute methane with the existing compressor implementation for cross-method comparisons.
   *
   * @param method name of the legacy method
   * @param outletPressure discharge pressure in bara
   * @param steps pressure steps for the legacy detailed integrator
   * @return the executed compressor with its inlet and outlet streams
   */
  private static Compressor legacyCompressor(String method, double outletPressure, int steps) {
    Stream feed = new Stream("methane feed", gas("methane", 300.0, 1.0));
    feed.run();
    Compressor compressor = new Compressor("legacy compressor", feed);
    compressor.setPolytropicEfficiency(0.8);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicMethod(method);
    compressor.setNumberOfCompressorCalcSteps(steps);
    compressor.setOutletPressure(outletPressure);
    compressor.run();
    return compressor;
  }

  /** Near unity pressure ratio all three methods approach the existing Schultz result. */
  @Test
  void agreesWithSchultzAtLowPressureRatio() {
    Compressor compressor = legacyCompressor("schultz", 1.01, 10);
    String[] methods = {"sandberg_colby", "huntington", MULTISTEP};
    for (String method : methods) {
      Result performance = PolytropicPerformance.evaluate(compressor.getInletStream().getFluid(),
          compressor.getOutletStream().getFluid(), method);
      assertEquals(0.8, performance.getEfficiency(), 2e-5, method);
      assertEquals(1000.0 * compressor.getPolytropicHead("kJ/kg"), performance.getHeadJPerKg(), 0.05, method);
    }
  }

  /** The NeqSim detailed path approaches the multistep result as its integration spacing shrinks. */
  @Test
  void detailedMethodMovesTowardMultistepWithRefinement() {
    Compressor coarse = legacyCompressor("detailed", 2.0, 5);
    Compressor fine = legacyCompressor("detailed", 2.0, 100);
    Result coarseEvaluation = PolytropicPerformance.evaluate(coarse.getInletStream().getFluid(),
        coarse.getOutletStream().getFluid(), MULTISTEP);
    Result fineEvaluation = PolytropicPerformance.evaluate(fine.getInletStream().getFluid(),
        fine.getOutletStream().getFluid(), MULTISTEP);
    assertTrue(Math.abs(fineEvaluation.getEfficiency() - 0.8) < Math.abs(coarseEvaluation.getEfficiency() - 0.8));
    assertEquals(0.8, fineEvaluation.getEfficiency(), 3e-4);
  }

  /** Checks hydrogen caloric properties against an independent call to the Leachman property model. */
  @Test
  void usesLeachmanForHydrogenCalorics() {
    SystemInterface inlet = gas("hydrogen", 275.0, 15.0);
    SystemInterface outlet = gas("hydrogen", 420.0, 50.0);
    double[] suction = inlet.getPhase(0).getProperties_Leachman();
    double[] discharge = outlet.getPhase(0).getProperties_Leachman();
    double enthalpyRise = discharge[7] - suction[7];
    double meanTemperature = 0.5 * (inlet.getTemperature() + outlet.getTemperature());
    double molarHead = enthalpyRise - meanTemperature * (discharge[8] - suction[8]);
    Result result = PolytropicPerformance.evaluate(inlet, outlet, "sandberg_colby", PropertyModel.LEACHMAN, 10, 1e-5);
    assertEquals(molarHead / enthalpyRise, result.getEfficiency(), 1e-9);
    assertEquals(molarHead / inlet.getMolarMass(), result.getHeadJPerKg(), 1e-5);
  }

  /** Uses actual component amounts even before the caller initializes cached mole fractions. */
  @Test
  void checksFeedCompositionBeforeInitialization() {
    SystemInterface inlet = new SystemSrkEos(300.0, 37.0);
    inlet.addComponent("methane", 0.95);
    inlet.addComponent("nitrogen", 0.05);
    inlet.setMixingRule("classic");
    SystemInterface outlet = new SystemSrkEos(401.0, 110.0);
    outlet.addComponent("nitrogen", 5.0);
    outlet.addComponent("methane", 95.0);
    outlet.setMixingRule("classic");
    Result fresh = PolytropicPerformance.evaluate(inlet, outlet, "sandberg_colby");
    SystemInterface changed = outlet.clone();
    changed.addComponent("nitrogen", 50.0);
    assertThrows(IllegalArgumentException.class,
        () -> PolytropicPerformance.evaluate(inlet, changed, "sandberg_colby"));
    new ThermodynamicOperations(inlet).TPflash();
    new ThermodynamicOperations(outlet).TPflash();
    assertEquals(PolytropicPerformance.evaluate(inlet, outlet, "sandberg_colby").getHeadJPerKg(), fresh.getHeadJPerKg(),
        1e-4);
  }

  /**
   * Recombines equilibrium PR78 gas, condensate and water at a known total liquid mole fraction.
   *
   * @param liquidFraction liquid fraction on the suction tie line
   * @return equilibrated two-phase suction
   */
  static SystemInterface dewPointFeed(double liquidFraction) {
    SystemInterface fluid = new SystemPrEos1978(300.0, 35.6);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("n-decane", 0.1);
    fluid.addComponent("water", 0.1);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    double[] vapor = fluid.getPhase("gas").getMolarComposition();
    double[] condensate = fluid.getPhase("oil").getMolarComposition();
    double[] water = fluid.getPhase("aqueous").getMolarComposition();
    for (int i = 0; i < vapor.length; i++) {
      vapor[i] += liquidFraction * (0.5 * (condensate[i] + water[i]) - vapor[i]);
    }
    fluid.setMolarComposition(vapor);
    ops.TPflash();
    assertEquals(3, fluid.getNumberOfPhases());
    assertEquals(0.5 * liquidFraction, fluid.getPhase("oil").getBeta(), 1e-9);
    assertEquals(0.5 * liquidFraction, fluid.getPhase("aqueous").getBeta(), 1e-9);
    return fluid;
  }

  /** Each test method must recover the same result as the separated suction gas. */
  @Test
  void acceptsTraceCondensateAtSuction() {
    SystemInterface wet = dewPointFeed(4e-8);
    SystemInterface vapor = wet.phaseToSystem("gas");
    SystemInterface discharge = wet.clone();
    discharge.setPressure(109.0);
    discharge.setTemperature(405.0);
    SystemInterface dryDischarge = vapor.clone();
    dryDischarge.setPressure(109.0);
    dryDischarge.setTemperature(405.0);
    for (String method : new String[] {"sandberg_colby", "huntington", MULTISTEP}) {
      Result result = PolytropicPerformance.evaluate(wet, discharge, method);
      Result expected = PolytropicPerformance.evaluate(vapor, dryDischarge, method);
      assertEquals(4e-8, result.getSuctionLiquidMoleFraction(), 1e-9);
      assertEquals(1e-6, result.getLiquidMoleFractionLimit(), 0.0);
      assertEquals(expected.getEfficiency(), result.getEfficiency(), 1e-8);
      assertEquals(expected.getHeadJPerKg(), result.getHeadJPerKg(), 1e-3);
      assertEquals(405.0, PolytropicPerformance.dischargeTemperature(wet, 109.0, result.getEfficiency(), method,
          PropertyModel.EOS, 10, 1e-5), 1e-4);

      Stream feed = new Stream("dew point gas", wet);
      Compressor compressor = new Compressor("scrubber gas compressor", feed);
      compressor.setUsePolytropicCalc(true);
      compressor.setPolytropicMethod(method);
      compressor.setOutletPressure(109.0);
      assertEquals(expected.getEfficiency(), compressor.solveEfficiency(405.0), 1e-8, method);
      compressor.setPolytropicLiquidMoleFractionLimit(0.0);
      assertThrows(IllegalArgumentException.class, () -> compressor.solveEfficiency(405.0));
    }
    assertEquals(3, wet.getNumberOfPhases());
    assertEquals(35.6, wet.getPressure(), 0.0);
  }

  /** Wet suction and condensation along an initially dry compression path must both be diagnosed. */
  @Test
  void rejectsSignificantLiquidAtSuctionOrDischarge() {
    SystemInterface wet = dewPointFeed(1.4e-6);
    SystemInterface outlet = wet.clone();
    outlet.setTemperature(405);
    outlet.setPressure(109);
    for (String method : new String[] {"sandberg_colby", "huntington", MULTISTEP}) {
      IllegalArgumentException rejected = assertThrows(IllegalArgumentException.class,
          () -> PolytropicPerformance.evaluate(wet, outlet, method));
      assertTrue(rejected.getMessage().contains("liquid mole fraction="));
      Result allowed = PolytropicPerformance.evaluate(wet, outlet, method, PropertyModel.EOS, 10, 1e-5, 3e-6);
      assertEquals(1.4e-6, allowed.getSuctionLiquidMoleFraction(), 1e-9);
      assertEquals(3e-6, allowed.getLiquidMoleFractionLimit(), 0.0);
    }
    SystemInterface dry = wet.phaseToSystem("gas");
    SystemInterface cold = dry.clone();
    cold.setPressure(60.0);
    cold.setTemperature(270.0);
    IllegalArgumentException rejected = assertThrows(IllegalArgumentException.class,
        () -> PolytropicPerformance.evaluate(dry, cold, "huntington"));
    assertTrue(rejected.getMessage().contains("60.0 bara"));
  }

  /** The independent starting grids converge to the same measured efficiency. */
  @Test
  void coarseAndFineInitialGridsAgree() {
    SystemInterface inlet = gas("methane", 300, 35.6);
    SystemInterface outlet = gas("methane", 405, 109);
    Result coarse = PolytropicPerformance.evaluate(inlet, outlet, MULTISTEP, PropertyModel.EOS, 10, 1e-5);
    Result fine = PolytropicPerformance.evaluate(inlet, outlet, MULTISTEP, PropertyModel.EOS, 40, 1e-5);
    assertEquals(fine.getEfficiency(), coarse.getEfficiency(), 1e-5 * fine.getEfficiency());
    assertTrue(coarse.getSteps() < fine.getSteps());
    Compressor compressor = new Compressor("measured", new Stream("methane", inlet));
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicMethod(MULTISTEP);
    compressor.setOutletPressure(109);
    compressor.setNumberOfCompressorCalcSteps(3);
    assertEquals(10, compressor.getPolytropicInitialSteps());
    assertEquals(coarse.getEfficiency(), compressor.solveEfficiency(405), 1e-10);
    compressor.setPolytropicInitialSteps(40);
    assertEquals(fine.getEfficiency(), compressor.solveEfficiency(405), 1e-10);
    assertThrows(IllegalArgumentException.class, () -> compressor.setPolytropicInitialSteps(1));
    assertThrows(IllegalArgumentException.class, () -> compressor.setPolytropicLiquidMoleFractionLimit(Double.NaN));
  }

  /** Rejects undefined endpoints, misspelled methods and invalid numerical settings. */
  @Test
  void rejectsInconsistentInputs() {
    SystemInterface inlet = gas("methane", 300.0, 37.0);
    SystemInterface outlet = gas("methane", 401.0, 110.0);
    assertThrows(IllegalArgumentException.class, () -> PolytropicPerformance.evaluate(inlet, inlet, "huntington"));
    assertThrows(IllegalArgumentException.class, () -> PolytropicPerformance.evaluate(inlet, outlet, "hungtington"));
    assertThrows(IllegalArgumentException.class,
        () -> PolytropicPerformance.evaluate(inlet, outlet, MULTISTEP, PropertyModel.EOS, 0, 1e-5));
    assertThrows(IllegalArgumentException.class,
        () -> PolytropicPerformance.evaluate(inlet, outlet, MULTISTEP, PropertyModel.EOS, 10, Double.NaN));
  }
}
