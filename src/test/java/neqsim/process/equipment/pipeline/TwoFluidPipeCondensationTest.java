package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/**
 * Test for TwoFluidPipe condensation behavior.
 *
 * <p>
 * This test verifies that as temperature drops along a pipeline (due to heat transfer to cold seawater), the liquid
 * holdup should INCREASE due to condensation of heavier hydrocarbons and water from the gas phase.
 * </p>
 *
 * <p>
 * The test compares TwoFluidPipe against PipeBeggsAndBrills to ensure both models show the expected condensation-driven
 * holdup increase along the pipeline length.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public class TwoFluidPipeCondensationTest {
  private static final Logger logger = LogManager.getLogger(TwoFluidPipeCondensationTest.class);

  /**
   * Create wet natural gas feed fluid.
   *
   * @return Configured fluid system
   */
  private SystemInterface createFeedFluid() {
    SystemInterface fluid = new SystemPrEos(298.15, 10.0);

    // Wet natural gas composition with water
    fluid.addComponent("nitrogen", 0.0165);
    fluid.addComponent("methane", 0.9271);
    fluid.addComponent("ethane", 0.0305);
    fluid.addComponent("propane", 0.0053);
    fluid.addComponent("i-butane", 0.0035);
    fluid.addComponent("n-butane", 0.0008);
    fluid.addComponent("i-pentane", 0.0007);
    fluid.addComponent("n-pentane", 0.0002);
    fluid.addComponent("n-hexane", 0.0001);
    fluid.addComponent("benzene", 0.0011);
    fluid.addComponent("n-heptane", 0.0002);
    fluid.addComponent("water", 0.0038);

    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);

    return fluid;
  }

  /**
   * Test that condensation causes liquid holdup to increase along the pipeline.
   *
   * <p>
   * Pipeline conditions: 70km, 900mm diameter, 30 MSm³/day, heat transfer to 5°C seawater.
   * </p>
   */
  @Test
  @Tag("slow")
  public void testCondensationIncreasesHoldup() {
    // Pipeline parameters
    double pipeLength = 70000.0; // m (70 km)
    double pipeDiameter = 0.900; // m (900 mm)
    double pipeRoughness = 10e-6; // m
    int numberOfSections = 100;

    // Operating conditions
    double flowMSm3d = 30.0; // MSm³/day
    double gasDensityStd = 0.75; // kg/Sm³
    double flowKgHr = flowMSm3d * gasDensityStd * 1e6 / 24.0;

    double inletTempC = 45.0; // °C
    double seawaterTempC = 5.0; // °C
    double heatTransferCoeff = 25.0; // W/(m²·K)
    double outletPressureBara = 80.0; // bara
    double inletPressureBara = 100.0; // Initial guess

    // ========== TwoFluidPipe ==========
    logger.info("===== TwoFluidPipe Condensation Test =====");

    SystemInterface fluidTF = createFeedFluid();
    ProcessSystem psTF = new ProcessSystem();

    Stream inletTF = new Stream("Pipeline Inlet TF", fluidTF);
    inletTF.setFlowRate(flowKgHr, "kg/hr");
    inletTF.setTemperature(inletTempC, "C");
    inletTF.setPressure(inletPressureBara, "bara");
    inletTF.run();
    psTF.add(inletTF);

    TwoFluidPipe pipeTF = new TwoFluidPipe("Export Pipeline TF", inletTF);
    pipeTF.setLength(pipeLength);
    pipeTF.setDiameter(pipeDiameter);
    pipeTF.setRoughness(pipeRoughness);
    pipeTF.setNumberOfSections(numberOfSections);

    // Set flat elevation profile (horizontal pipe)
    double[] elevations = new double[numberOfSections];
    for (int i = 0; i < numberOfSections; i++) {
      elevations[i] = 0.0;
    }
    pipeTF.setElevationProfile(elevations);

    // Enable heat transfer to seawater
    pipeTF.setSurfaceTemperature(seawaterTempC, "C");
    pipeTF.setHeatTransferCoefficient(heatTransferCoeff);

    pipeTF.run();
    psTF.add(pipeTF);

    // Iterate to find correct inlet pressure for target outlet
    for (int iter = 0; iter < 30; iter++) {
      double actualOutletP = pipeTF.getOutletStream().getPressure("bara");
      double error = outletPressureBara - actualOutletP;

      if (Math.abs(error) < 0.1) {
        logger.info("TwoFluidPipe converged after " + (iter + 1) + " iterations");
        break;
      }

      double newInletP = inletTF.getPressure("bara") + error * 0.8;
      inletTF.setPressure(newInletP, "bara");
      inletTF.run();
      pipeTF.run();
    }

    // Get profiles
    double[] pressureTF = pipeTF.getPressureProfile();
    double[] temperatureTF = pipeTF.getTemperatureProfile();
    double[] liquidHoldupTF = pipeTF.getLiquidHoldupProfile();
    double[] waterHoldupTF = pipeTF.getWaterHoldupProfile();
    double[] oilHoldupTF = pipeTF.getOilHoldupProfile();

    // Print TwoFluidPipe results
    logger.info("\nTwoFluidPipe Results:");
    System.out.println("  Inlet P: " + String.format("%.1f", inletTF.getPressure("bara")) + " bara");
    logger.info("  Outlet P: " + String.format("%.1f", pipeTF.getOutletStream().getPressure("bara")) + " bara");
    System.out.println("  Pressure drop: "
        + String.format("%.1f", inletTF.getPressure("bara") - pipeTF.getOutletStream().getPressure("bara")) + " bar");
    logger.info("  Inlet T: " + String.format("%.1f", temperatureTF[0] - 273.15) + " °C");
    logger.info("  Outlet T: " + String.format("%.1f", temperatureTF[temperatureTF.length - 1] - 273.15) + " °C");

    // Print holdup at inlet, middle, outlet
    int mid = numberOfSections / 2;
    int last = numberOfSections - 1;
    logger.info("\nTwoFluidPipe Holdup Profile:");
    logger.info("  Position\tWater %\t\tOil %\t\tTotal Liq %");
    logger.info("  Inlet:\t" + String.format("%.4f", waterHoldupTF[0] * 100) + "\t\t"
        + String.format("%.4f", oilHoldupTF[0] * 100) + "\t\t" + String.format("%.4f", liquidHoldupTF[0] * 100));
    logger.info("  Middle:\t" + String.format("%.4f", waterHoldupTF[mid] * 100) + "\t\t"
        + String.format("%.4f", oilHoldupTF[mid] * 100) + "\t\t" + String.format("%.4f", liquidHoldupTF[mid] * 100));
    logger.info("  Outlet:\t" + String.format("%.4f", waterHoldupTF[last] * 100) + "\t\t"
        + String.format("%.4f", oilHoldupTF[last] * 100) + "\t\t" + String.format("%.4f", liquidHoldupTF[last] * 100));

    // Print flow regimes
    PipeSection.FlowRegime[] flowRegimes = pipeTF.getFlowRegimeProfile();
    logger.info("\nFlow Regimes:");
    logger.info("  Inlet: " + flowRegimes[0]);
    logger.info("  Middle: " + flowRegimes[mid]);
    logger.info("  Outlet: " + flowRegimes[last]);

    // Print detailed debug info
    logger.info("\nDetailed Debug Info:");
    double[] gasVelocityTF = pipeTF.getGasVelocityProfile();
    double[] liquidVelocityTF = pipeTF.getLiquidVelocityProfile();
    logger.info("  Position\tT(C)\t\tP(bara)\t\tVgas(m/s)\tVliq(m/s)\tHoldup(%)");
    for (int idx : new int[] {0, 25, 50, 75, last}) {
      logger.info("  " + idx + ":\t\t" + String.format("%.1f", temperatureTF[idx] - 273.15) + "\t\t"
          + String.format("%.1f", pressureTF[idx] / 1e5) + "\t\t" + String.format("%.2f", gasVelocityTF[idx]) + "\t\t"
          + String.format("%.4f", liquidVelocityTF[idx]) + "\t\t" + String.format("%.4f", liquidHoldupTF[idx] * 100));
    }

    // Calculate and print no-slip holdup (lambdaL) at each position
    logger.info("\nNo-slip holdup calculation:");
    for (int idx : new int[] {0, 50, last}) {
      // Calculate superficial velocities from actual velocities and holdup
      double alphaL = liquidHoldupTF[idx];
      double alphaG = 1.0 - alphaL;
      double vsL = liquidVelocityTF[idx] * alphaL; // vsL = vL * alphaL
      double vsG = gasVelocityTF[idx] * alphaG; // vsG = vG * alphaG
      double vMix = vsG + vsL;
      double lambdaL = vsL / vMix;
      logger.info("  Idx " + idx + ": vsL=" + String.format("%.4f", vsL) + " m/s, vsG=" + String.format("%.2f", vsG)
          + " m/s, lambdaL=" + String.format("%.6f", lambdaL) + " (" + String.format("%.4f", lambdaL * 100) + "%)");
    }

    // ========== PipeBeggsAndBrills for comparison ==========
    logger.info("\n===== PipeBeggsAndBrills Comparison =====");

    SystemInterface fluidBB = createFeedFluid();
    ProcessSystem psBB = new ProcessSystem();

    Stream inletBB = new Stream("Pipeline Inlet BB", fluidBB);
    inletBB.setFlowRate(flowKgHr, "kg/hr");
    inletBB.setTemperature(inletTempC, "C");
    inletBB.setPressure(100.0, "bara");
    inletBB.run();
    psBB.add(inletBB);

    PipeBeggsAndBrills pipeBB = new PipeBeggsAndBrills("Export Pipeline BB", inletBB);
    pipeBB.setLength(pipeLength);
    pipeBB.setDiameter(pipeDiameter);
    pipeBB.setElevation(0.0);
    pipeBB.setPipeWallRoughness(pipeRoughness);
    pipeBB.setNumberOfIncrements(numberOfSections);
    pipeBB.setConstantSurfaceTemperature(seawaterTempC, "C");
    pipeBB.setHeatTransferCoefficient(heatTransferCoeff);
    pipeBB.run();
    psBB.add(pipeBB);

    // Iterate to target outlet pressure
    for (int iter = 0; iter < 30; iter++) {
      double actualOutletP = pipeBB.getOutletStream().getPressure("bara");
      double error = outletPressureBara - actualOutletP;

      if (Math.abs(error) < 0.1) {
        logger.info("PipeBeggsAndBrills converged after " + (iter + 1) + " iterations");
        break;
      }

      double newInletP = inletBB.getPressure("bara") + error * 0.7;
      inletBB.setPressure(newInletP, "bara");
      inletBB.run();
      pipeBB.run();
    }

    // Get profiles
    pipeBB.getPressureProfile();
    double[] temperatureBB = pipeBB.getTemperatureProfile();
    double[] liquidHoldupBB = pipeBB.getLiquidHoldupProfile();

    // Print BB results
    logger.info("\nPipeBeggsAndBrills Results:");
    System.out.println("  Inlet P: " + String.format("%.1f", inletBB.getPressure("bara")) + " bara");
    logger.info("  Outlet P: " + String.format("%.1f", pipeBB.getOutletStream().getPressure("bara")) + " bara");
    System.out.println("  Pressure drop: "
        + String.format("%.1f", inletBB.getPressure("bara") - pipeBB.getOutletStream().getPressure("bara")) + " bar");
    logger.info("  Inlet T: " + String.format("%.1f", temperatureBB[0] - 273.15) + " °C");
    logger.info("  Outlet T: " + String.format("%.1f", temperatureBB[temperatureBB.length - 1] - 273.15) + " °C");

    logger.info("\nPipeBeggsAndBrills Holdup Profile:");
    logger.info("  Position\tTotal Liq %");
    logger.info("  Inlet:\t" + String.format("%.4f", liquidHoldupBB[0] * 100));
    logger.info("  Middle:\t" + String.format("%.4f", liquidHoldupBB[mid] * 100));
    logger.info("  Outlet:\t" + String.format("%.4f", liquidHoldupBB[last] * 100));

    // ========== Assertions ==========
    // Temperature should drop significantly (from 45°C towards 5°C)
    double tempDropTF = (temperatureTF[0] - temperatureTF[last]);
    double tempDropBB = (temperatureBB[0] - temperatureBB[last]);
    logger.info("\n===== Verification =====");
    logger.info("Temperature drop TF: " + String.format("%.1f", tempDropTF) + " K");
    logger.info("Temperature drop BB: " + String.format("%.1f", tempDropBB) + " K");

    assertTrue(tempDropTF > 30, "TwoFluidPipe: Temperature should drop > 30K due to heat transfer");
    assertTrue(tempDropBB > 30, "PipeBeggsAndBrills: Temperature should drop > 30K due to heat transfer");

    // For BB, holdup should increase from inlet to outlet due to condensation
    double holdupIncreaseBB = liquidHoldupBB[last] - liquidHoldupBB[0];
    logger.info("BB holdup increase (outlet - inlet): " + String.format("%.6f", holdupIncreaseBB * 100) + " %");
    assertTrue(holdupIncreaseBB > 0,
        "PipeBeggsAndBrills: Holdup should increase from inlet to outlet due to condensation");

    // For TwoFluidPipe, holdup should also increase from inlet to outlet
    double holdupIncreaseTF = liquidHoldupTF[last] - liquidHoldupTF[0];
    logger.info("TF holdup increase (outlet - inlet): " + String.format("%.6f", holdupIncreaseTF * 100) + " %");

    // This is the critical test - if this fails, the condensation isn't affecting holdup
    assertTrue(holdupIncreaseTF > 0, "TwoFluidPipe: Holdup should increase from inlet to outlet due to condensation. "
        + "Current increase: " + String.format("%.6f", holdupIncreaseTF * 100) + "%");

    logger.info("\n✓ All assertions passed!");
  }
}
