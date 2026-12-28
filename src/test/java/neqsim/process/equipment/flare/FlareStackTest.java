package neqsim.process.equipment.flare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.flare.FlareMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.fire.Api537FlareFlameModel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Test of the FlareStack unit operation. */
public class FlareStackTest {
  ProcessSystem processOps;
  FlareStack flareStack;

  @BeforeEach
  public void setUp() {
    SystemSrkEos testSystem = new SystemSrkEos(298.15, 1.0);
    testSystem.addComponent("methane", 1.0);
    Stream gasStream = new Stream("gas stream", testSystem);
    gasStream.setFlowRate(1.0, "MSm3/day");
    SystemSrkEos airSystem = new SystemSrkEos(298.15, 1.0);
    airSystem.addComponent("nitrogen", 0.79);
    airSystem.addComponent("oxygen", 0.21);
    Stream airStream = new Stream("air stream", airSystem);
    airStream.setFlowRate(1000.0, "kg/hr");

    flareStack = new FlareStack("flare stack");
    flareStack.setReliefInlet(gasStream);
    flareStack.setAirAssist(airStream);

    processOps = new ProcessSystem();
    processOps.add(gasStream);
    processOps.add(airStream);
    processOps.add(flareStack);
    processOps.run();
  }

  @Test
  public void testFlareStackCalculations() {
    assertTrue(flareStack.getHeatReleaseMW() > 0.0);
    assertTrue(flareStack.getEmissionsKgPerHr().get("CO2_kg_h") > 0.0);
  }

  @Test
  public void testTipBackpressureUsesFlashedReliefDensity() {
    SystemSrkEos fluid = new SystemSrkEos(313.15, 70.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.10);
    fluid.setMixingRule("classic");

    Stream relief = new Stream("flashed relief", fluid);
    relief.setFlowRate(10000.0, "kg/hr");
    relief.run();

    SystemInterface reliefFluid = relief.getThermoSystem();
    double inletEnthalpy = reliefFluid.getEnthalpy();
    reliefFluid.setPressure(2.0, "bara");
    new ThermodynamicOperations(reliefFluid).PHflash(inletEnthalpy);

    SystemInterface independentlyInitialized = reliefFluid.clone();
    independentlyInitialized.initPhysicalProperties();
    double expectedDensity = independentlyInitialized.getDensity("kg/m3");

    FlareStack stack = new FlareStack("density-aware flare stack");
    stack.setReliefInlet(relief);
    stack.setTipDiameter(0.1);
    stack.setTipLossK(1.0);
    stack.run();

    double area = Math.PI * 0.1 * 0.1 / 4.0;
    double velocity = relief.getFlowRate("kg/sec") / expectedDensity / area;
    double expectedBackpressure = 1.01325 + 0.5 * expectedDensity * velocity * velocity / 1.0e5;

    assertEquals(expectedBackpressure, stack.getTipBackpressureBar(), 1.0e-10,
        "Tip backpressure must use density at the flashed relief state");
  }

  /** Gross heat of methane, for the NOx factor: 891.51 kJ/mol in ISO 6976 at 15.55 C. */
  private static final double METHANE_GROSS_KJ_PER_MOL = 891.51;

  /**
   * Creates a stream with a fixed mass flow.
   *
   * @param kgPerHour mass flow in kg/hr
   * @param namesAndFractions component names, each followed by its mole fraction
   * @return the solved stream
   */
  private static Stream gas(double kgPerHour, Object... namesAndFractions) {
    SystemInterface fluid = new SystemSrkEos(303.15, 1.5);
    for (int i = 0; i < namesAndFractions.length; i += 2) {
      fluid.addComponent((String) namesAndFractions[i], ((Number) namesAndFractions[i + 1]).doubleValue());
    }
    fluid.setMixingRule("classic");
    return solved(fluid, kgPerHour);
  }

  /**
   * Creates and runs a stream.
   *
   * @param fluid fluid of the stream
   * @param kgPerHour mass flow in kg/hr
   * @return the solved stream
   */
  private static Stream solved(SystemInterface fluid, double kgPerHour) {
    Stream stream = new Stream("gas", fluid);
    stream.setFlowRate(kgPerHour, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Creates a 60 m high flare with a 0.6 m tip.
   *
   * @param relief gas to the flare
   * @return the flare, not run yet
   */
  private static FlareStack stack(Stream relief) {
    FlareStack stack = new FlareStack("stack");
    stack.setReliefInlet(relief);
    stack.setTipDiameter(0.6);
    stack.setTipElevation(60.0);
    return stack;
  }

  /**
   * Creates and runs a flare with standard settings.
   *
   * @param relief gas to the flare
   * @return the solved flare
   */
  private static FlareStack run(Stream relief) {
    FlareStack stack = stack(relief);
    stack.run();
    return stack;
  }

  /**
   * Reads one emission.
   *
   * @param stack solved flare
   * @param name name of the emission
   * @return emission in kg/hr
   */
  private static double emission(FlareStack stack, String name) {
    return stack.getEmissionsKgPerHr().get(name);
  }

  /**
   * Adds up the carbon in the reported CO2, CO and unburnt gas.
   *
   * @param stack solved flare
   * @return carbon in kmol/hr
   */
  private static double carbonOut(FlareStack stack) {
    return emission(stack, "CO2_kg_h") / 44.0095 + emission(stack, "CO_kg_h") / 28.010
        + emission(stack, "THC_kg_h") / 16.043;
  }

  /** An open flare takes its air from the surroundings, so assist air must not change the result. */
  @Test
  void openFlareBurnsTheSameWithAnyAssistAir() {
    // 36000 kg/hr of methane is 2244 kmol/hr, and ISO 6976 gives 802.69 kJ/mol at 15.55 C.
    double kmolPerHour = 36000.0 / 16.043;
    double fullHeatMW = kmolPerHour / 3.6 * 802.69e-3;
    for (double partOfNeededAir : new double[] {0.0, 0.2, 1.0, 3.0}) {
      FlareStack stack = stack(gas(36000.0, "methane", 1.0));
      if (partOfNeededAir > 0.0) {
        stack.setAirAssist(gas(partOfNeededAir * 36000.0 * 17.2, "nitrogen", 0.79, "oxygen", 0.21));
      }
      stack.run();
      String text = "Assist air " + partOfNeededAir;
      assertEquals(0.985 * fullHeatMW, stack.getHeatReleaseMW(), 0.001 * fullHeatMW, text);
      assertEquals(96500.0, emission(stack, "CO2_kg_h"), 100.0, text);
      assertEquals((0.015 + 0.985 * 0.005) * 36000.0, emission(stack, "THC_kg_h"), 1.0, text);
      double grossGJPerHour = 0.985 * kmolPerHour * METHANE_GROSS_KJ_PER_MOL * 1.0e-3;
      assertEquals(0.0292 * grossGJPerHour, emission(stack, "NOx_kg_h"), 0.1, text);
      assertEquals(0.18 * stack.getHeatReleaseMW() * 1.0e6 / (4.0 * Math.PI * 7200.0), stack.heatFlux_W_m2(60.0), 1.0,
          text);
      assertEquals(0.0, stack.getMassBalance("kg/hr"), 2.0, text);
    }
  }

  /** The heat of a flare that burns everything is the same as in Flare. */
  @Test
  void agreesWithFlareForGasWithHeavyAndInertComponents() {
    SystemInterface fluid = new SystemSrkEos(303.15, 1.5);
    String[] names = {"methane", "ethane", "propane", "i-butane", "n-butane", "i-pentane", "n-pentane", "n-hexane",
        "benzene", "nitrogen", "CO2", "H2S", "water", "CO", "hydrogen"};
    for (String name : names) {
      fluid.addComponent(name, "methane".equals(name) ? 0.80 : 0.01);
    }
    fluid.addTBPfraction("C8", 0.01, 0.107, 0.765);
    fluid.setMixingRule("classic");
    Stream relief = solved(fluid, 20000.0);
    FlareStack stack = stack(relief);
    stack.setBurningEfficiency(1.0);
    stack.setCOFraction(0.0);
    stack.setUnburnedTHCFraction(0.0);
    stack.run();

    Flare flare = new Flare("flare", relief);
    assertEquals(Flare.calculateAvailableHeatDuty(relief) / 1.0e6, stack.getHeatReleaseMW(), 1.0e-6);
    assertTrue(stack.getComponentsWithoutCombustionData().isEmpty());
    assertEquals(0.0, emission(stack, "THC_kg_h"), 1.0e-9);
    assertEquals(0.0, emission(stack, "CO_kg_h"), 1.0e-9);
    assertEquals(0.0, stack.getMassBalance("kg/hr") / 20000.0, 1.0e-3);
    assertEquals(relief, flare.getInletStream());
  }

  /** Nitrogen and CO2 give no heat, and CO2 in the feed leaves as CO2 also when the fuel burns badly. */
  @Test
  void gasThatDoesNotBurnGivesNoHeat() {
    FlareStack diluted = run(gas(36000.0, "methane", 0.5, "nitrogen", 0.5));
    double kmolMethanePerSec = 10.0 * 0.5 / (0.5 * 16.043 + 0.5 * 28.0134);
    assertEquals(0.985 * kmolMethanePerSec * 802.69, diluted.getHeatReleaseMW(), 0.2);

    FlareStack inert = run(gas(36000.0, "nitrogen", 0.5, "CO2", 0.5));
    assertEquals(0.0, inert.getHeatReleaseMW(), 1.0e-12);
    assertEquals(0.0, inert.heatFlux_W_m2(60.0), 1.0e-12);
    inert.setRadiationModel(FlareStack.RadiationModel.CHAMBERLAIN);
    assertEquals(0.0, inert.heatFlux_W_m2(60.0), 1.0e-12);
    assertEquals(0.0, emission(inert, "NOx_kg_h"), 1.0e-12);
    assertEquals(36000.0 * 44.01 / (44.01 + 28.0134), emission(inert, "CO2_kg_h"), 5.0);
  }

  /** Carbon and sulfur that enter must leave, for all efficiencies. */
  @Test
  void carbonAndSulfurAreKept() {
    Object[] gas = {"methane", 0.70, "propane", 0.10, "n-hexane", 0.05, "CO", 0.05, "CO2", 0.05, "H2S", 0.05};
    double molarMass = 0.70 * 16.043 + 0.10 * 44.097 + 0.05 * 86.177 + 0.05 * 28.01 + 0.05 * 44.01 + 0.05 * 34.081;
    double kmolPerHour = 10000.0 / molarMass;
    double carbonIn = kmolPerHour * (0.70 + 0.30 + 0.30 + 0.05 + 0.05);
    for (double efficiency : new double[] {0.0, 0.5, 0.985, 1.0}) {
      FlareStack stack = stack(gas(10000.0, gas));
      stack.setBurningEfficiency(efficiency);
      stack.run();
      assertEquals(carbonIn, carbonOut(stack), 1.0e-3 * carbonIn, "Efficiency " + efficiency);
      assertEquals(efficiency * 0.05 * kmolPerHour * 64.06, emission(stack, "SO2_kg_h"), 0.1);
      assertEquals(0.0, stack.getMassBalance("kg/hr"), 5.0, "Efficiency " + efficiency);
      assertEquals(0.0, stack.getMassBalance("kg/sec"), 5.0 / 3600.0);
    }
  }

  /** Carbon monoxide holds no hydrogen, so it can not leave as unburnt hydrocarbon. */
  @Test
  void pureCarbonMonoxideAndHydrogen() {
    FlareStack monoxide = run(gas(1000.0, "CO", 1.0));
    assertEquals(0.0, emission(monoxide, "THC_kg_h"), 1.0e-9);
    assertEquals(0.0, emission(monoxide, "H2O_kg_h"), 1.0e-9);
    assertEquals(1000.0 / 28.01, carbonOut(monoxide), 0.01);

    FlareStack hydrogen = run(gas(1000.0, "hydrogen", 1.0));
    assertEquals(0.0, carbonOut(hydrogen), 1.0e-9);
    assertEquals(0.985 * 1000.0 * 18.015 / 2.016, emission(hydrogen, "H2O_kg_h"), 5.0);
    assertEquals(0.985 * 1000.0 / 3600.0 * 120.0, hydrogen.getHeatReleaseMW(), 0.3);
  }

  /** A closed flare can be told that the assist air is all the air there is. */
  @Test
  void assistAirLimitsCombustionOnlyWhenAsked() {
    FlareStack stack = stack(gas(36000.0, "methane", 1.0));
    assertTrue(!stack.isCombustionLimitedByAssistAir());
    stack.setCombustionLimitedByAssistAir(true);
    assertThrows(IllegalStateException.class, stack::run);

    double fullHeatMW = 0.985 * 36000.0 / 16.043 / 3.6 * 802.69e-3;
    double neededAir = 2.0 * 36000.0 / 16.043 / 0.21 * (0.79 * 28.0134 + 0.21 * 31.998);
    stack.setAirAssist(gas(0.2 * neededAir, "nitrogen", 0.79, "oxygen", 0.21));
    stack.run();
    assertEquals(0.2 * fullHeatMW, stack.getHeatReleaseMW(), 0.002 * fullHeatMW);
    assertEquals(0.0, stack.getMassBalance("kg/hr"), 2.0);
    stack.setAirAssist(gas(3.0 * neededAir, "nitrogen", 0.79, "oxygen", 0.21));
    stack.run();
    assertEquals(fullHeatMW, stack.getHeatReleaseMW(), 0.001 * fullHeatMW);
    stack.setAirAssist(gas(neededAir, "nitrogen", 1.0));
    stack.run();
    assertEquals(0.0, stack.getHeatReleaseMW(), 1.0e-12);
  }

  /** The line source is close to the API 521 model, and to the point source far away. */
  @Test
  void lineSourceAgreesWithOtherFlareModels() {
    FlareStack stack = run(gas(36000.0, "methane", 1.0));
    stack.setRadiationModel(FlareStack.RadiationModel.CHAMBERLAIN);
    stack.setChamberlainTilt(1.0);
    double heatW = stack.getHeatReleaseMW() * 1.0e6;
    double tipVelocity = 10.0 / (stack.getReliefInlet().getThermoSystem().getDensity("kg/m3") * Math.PI * 0.09);
    Api537FlareFlameModel reference = new Api537FlareFlameModel(10.0, heatW / 10.0, 0.18, tipVelocity)
        .setStackHeightM(60.0).setWindSpeedMPerS(2.0);
    assertEquals(reference.flameLengthM(), stack.getChamberlainFlameLength(), 0.05);
    for (double distance : new double[] {0.0, 30.0, 60.0, 150.0, 1000.0}) {
      double expected = reference.heatFluxAtGroundDistance(distance);
      // Close to the stack the lower half of the flame counts more than its centre.
      assertEquals(expected, stack.heatFlux_W_m2(distance), 0.10 * expected, "Distance " + distance);
    }
    assertEquals(1.0, stack.chamberlainHeatFlux(5000.0) / stack.pointSourceHeatFlux(5000.0), 0.01);

    // The side of the flame sends out the radiated power with the chosen emissive power.
    double emissivePower = 160.0e3 * Math.pow(heatW / 1.0e6, 0.12);
    assertEquals(0.18 * heatW,
        Math.PI * stack.getChamberlainFlameWidth() * stack.getChamberlainFlameLength() * emissivePower, 1.0);

    double withoutLoss = stack.heatFlux_W_m2(60.0);
    stack.setChamberlainAttenuation(0.008);
    assertTrue(stack.heatFlux_W_m2(60.0) < 0.6 * withoutLoss);
  }

  /** Bad settings are refused, and an empty flare gives zero. */
  @Test
  void refusesBadSettingsAndAcceptsNoFlow() {
    FlareStack stack = stack(gas(1000.0, "methane", 1.0));
    assertThrows(IllegalArgumentException.class, () -> stack.setNOxEmissionFactor(-1.0));
    assertThrows(IllegalArgumentException.class, () -> stack.setNOxEmissionFactor(Double.NaN));
    stack.setNOxEmissionFactor(0.0);
    stack.run();
    assertEquals(0.0, emission(stack, "NOx_kg_h"), 1.0e-12);
    stack.setCOFraction(0.6);
    stack.setUnburnedTHCFraction(0.6);
    assertThrows(IllegalStateException.class, stack::run);

    FlareStack empty = run(gas(1.0e-8, "methane", 1.0));
    assertEquals(0.0, empty.getHeatReleaseMW(), 1.0e-9);
    assertEquals(0.0, empty.heatFlux_W_m2(0.0), 1.0e-6);
  }

  /** The atoms and the heating value must agree on which components burn, for components from both data sources. */
  @Test
  void componentsWithHeatAlsoHaveAtoms() {
    String[] fuels = {"nC10", "nC12", "c-hexane", "ethylbenzene", "ethylene", "methanol", "MEG", "COS", "ammonia",
        "22-dim-C3", "2-m-C5"};
    for (String name : fuels) {
      FlareGasCombustion analysis = new FlareGasCombustion(gas(1000.0, name, 1.0));
      assertTrue(analysis.lowerHeatingValue > 0.0, name);
      assertTrue(analysis.fuel.getOxygenDemand() > 0.0, name);
      assertTrue(analysis.componentsWithoutData.isEmpty(), name);
      // Fuels give roughly 400 kJ for each mole of O2 they use.
      double heatPerOxygen = analysis.lowerHeatingValue / analysis.fuel.getOxygenDemand() / 1000.0;
      assertTrue(heatPerOxygen > 330.0 && heatPerOxygen < 520.0, name + " " + heatPerOxygen);
    }
    for (String name : new String[] {"nitrogen", "CO2", "water", "oxygen", "helium", "argon", "mercury", "SO2"}) {
      FlareGasCombustion analysis = new FlareGasCombustion(gas(1000.0, name, 1.0));
      assertEquals(0.0, analysis.lowerHeatingValue, 1.0e-9, name);
      assertEquals(0.0, analysis.fuel.getOxygenDemand(), 1.0e-12, name);
      assertTrue(analysis.passingMass > 0.0, name);
      assertTrue(analysis.componentsWithoutData.isEmpty(), name);
    }
  }

  /** The flame length was given in feet. */
  @Test
  void mechanicalDesignGivesFlameLengthInMetres() {
    Flare flare = new Flare("flare", gas(36000.0, "methane", 1.0));
    flare.run();
    FlareMechanicalDesign design = new FlareMechanicalDesign(flare);
    design.calcDesign();
    Api537FlareFlameModel reference = new Api537FlareFlameModel(10.0, flare.getHeatDuty("W") / 10.0, 0.2, 100.0);
    assertEquals(reference.flameLengthM(), design.getFlameLength(), 1.0e-6);
    assertEquals(47.0, design.getFlameLength(), 1.0);
  }

  /** Runs the FlareStack example in docs/process/equipment/flares.md. */
  @Test
  void documentationExample() {
    Stream inletStream = gas(36000.0, "methane", 1.0);
    FlareStack flareStack = new FlareStack("Main Flare Stack");
    flareStack.setReliefInlet(inletStream);
    flareStack.setTipElevation(60.0);
    flareStack.setTipDiameter(0.6);
    flareStack.run();

    assertEquals(492.8, flareStack.getHeatReleaseMW(), 0.1);
    assertEquals(96498.0, flareStack.getEmissionsKgPerHr().get("CO2_kg_h"), 20.0);
    assertEquals(717.0, flareStack.getEmissionsKgPerHr().get("THC_kg_h"), 1.0);
    assertEquals(57.5, flareStack.getEmissionsKgPerHr().get("NOx_kg_h"), 0.3);
    assertEquals(980.0, flareStack.heatFlux_W_m2(60.0), 1.0);
    flareStack.setRadiationModel(FlareStack.RadiationModel.CHAMBERLAIN);
    assertEquals(700.0, flareStack.heatFlux_W_m2(60.0), 1.0);
  }
}
