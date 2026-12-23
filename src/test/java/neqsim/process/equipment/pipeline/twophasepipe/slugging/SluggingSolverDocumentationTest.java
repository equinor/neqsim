package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression coverage for the executable examples in {@code docs/process/two-fluid-slugging-solver.md}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SluggingSolverDocumentationTest {
  /** Example "Laboratory rig": the study class on an air-oil flowline and riser. */
  @Test
  void laboratoryRigExample() {
    SluggingPipeGeometry geometry = SluggingPipeGeometry.flowlineRiser(19.81, -3.0, 14.94, 0.0762, 1.0);
    ConstantSluggingFluid fluid = ConstantSluggingFluid.airAndLiquid(298.15, 856.0, 0.020);

    SevereSluggingStudy study = new SevereSluggingStudy(geometry, fluid);
    study.setInletSuperficialVelocities(1.00, 0.50, 0.0, 1.204); // gas at standard conditions, liquid, water cut
    study.setOutletPressure(101325.0);
    study.setUpstreamGasVolume(0.0784);
    study.setSimulationTime(300.0);

    SevereSluggingStudy.Result result = study.run();
    SluggingCycleAnalysis.Result cycle = result.getAnalysis();
    SluggingType type = cycle.getType();
    double periodSeconds = cycle.getPeriodSeconds();
    double swingPa = cycle.getPressureAmplitudePa();
    double surgeM3 = cycle.getLiquidSurgeVolumeM3();
    String json = result.toJson();

    assertTrue(type.isSevere(), "type " + type);
    assertEquals(37.4, periodSeconds, 0.15 * 37.4);
    assertTrue(swingPa > 0.6 * result.getRiserLiquidHeadPa());
    assertTrue(surgeM3 > 0.0);
    assertTrue(json.contains("periodSeconds"));
  }

  /** Example "Field flowline and riser": a three-phase NeqSim fluid, a choke sweep and a gas-lift run. */
  @Test
  void fieldFlowlineExample() {
    SystemInterface oilGasWater = new SystemSrkEos(313.15, 30.0);
    oilGasWater.addComponent("methane", 0.55);
    oilGasWater.addComponent("ethane", 0.05);
    oilGasWater.addComponent("n-heptane", 0.10);
    oilGasWater.addComponent("n-decane", 0.10);
    oilGasWater.addComponent("water", 0.20);
    oilGasWater.setMixingRule("classic");
    oilGasWater.setMultiPhaseCheck(true);

    // 1 km flowline falling 1 degree toward a 100 m riser, 0.15 m bore, 20 m cells in the flowline and 5 m in the riser
    double[] distance = {0.0, 1000.0, 1100.0};
    double[] elevation = {0.0, -17.45, 82.55};
    SluggingPipeGeometry coarse = SluggingPipeGeometry.fromProfile(distance, elevation, 0.15, 20.0);
    double[] lengths = coarse.getCellLengths();
    assertEquals(55, lengths.length);

    TabulatedSluggingFluid fluid = TabulatedSluggingFluid.fromFluid(oilGasWater, 313.15, 5.0e5, 80.0e5, 40);
    double[] split = fluid.feedPhaseMassFractions(30.0e5); // gas, oil, water mass fractions of the feed
    double feedKgPerS = 3.0;

    SevereSluggingStudy study = new SevereSluggingStudy(coarse.withRoughness(4.5e-5), fluid);
    study.setInletMassFlowRates(feedKgPerS * split[0], feedKgPerS * split[1], feedKgPerS * split[2]);
    study.setOutletPressure(20.0e5);
    study.setSimulationTime(3600.0);
    study.setSampleInterval(2.0);

    SevereSluggingStudy.Result base = study.run();
    List<SevereSluggingStudy.SweepPoint> chokeSweep = study.runChokeSweep(new double[] {0.0, 50.0, 500.0});
    study.setGasLift(Double.NaN, 0.5); // 0.5 kg/s at the riser base
    SevereSluggingStudy.Result lifted = study.run();

    assertNotNull(base.getAnalysis().getType());
    assertEquals(0.0, base.getMassBalanceResidualsKg()[TwoFluidSluggingSolver.WATER], 1.0e-6);
    assertEquals(3, chokeSweep.size());
    for (SevereSluggingStudy.SweepPoint point : chokeSweep) {
      assertTrue(point.isSuccessful(), point.getFailureMessage());
    }
    assertTrue(lifted.getAnalysis().getRelativeAmplitude() <= base.getAnalysis().getRelativeAmplitude() + 0.05,
        "base " + base.getAnalysis().getRelativeAmplitude() + " lifted " + lifted.getAnalysis().getRelativeAmplitude());
    assertFalse(lifted.getAnalysis().getType().hasBlockage());
  }

  /** Example "Inside a process model": the opt-in solver of TwoFluidPipe. */
  @Test
  void twoFluidPipeExample() {
    SystemInterface fluid = new SystemSrkEos(298.15, 2.3);
    fluid.addComponent("nitrogen", 0.196);
    fluid.addTBPfraction("oil", 8.87, 0.220, 0.856);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1.957, "kg/sec");
    feed.setTemperature(25.0, "C");
    feed.setPressure(2.3, "bara");
    feed.run();

    int flowlineCells = 10;
    int riserCells = 8;
    double[] lengths = new double[flowlineCells + riserCells];
    double[] faces = new double[lengths.length + 1];
    for (int i = 0; i < lengths.length; i++) {
      boolean flowline = i < flowlineCells;
      lengths[i] = flowline ? 19.81 / flowlineCells : 14.94 / riserCells;
      faces[i + 1] = faces[i] + lengths[i] * (flowline ? Math.sin(Math.toRadians(-3.0)) : 1.0);
    }

    TwoFluidPipe pipe = new TwoFluidPipe("flowline and riser", feed);
    pipe.setLength(19.81 + 14.94);
    pipe.setDiameter(0.0762);
    pipe.setNumberOfSections(lengths.length);
    pipe.setSectionLengths(lengths);
    pipe.setCellFaceElevationProfile(faces);
    pipe.setOutletPressure(1.01325, "bara");
    pipe.setUseStreamPhaseSplit(true);
    pipe.run(); // steady state first

    pipe.setSluggingSolverEnabled(true);
    pipe.setSluggingUpstreamGasVolume(0.0784);
    UUID id = UUID.randomUUID();
    double highest = 0.0;
    double lowest = Double.POSITIVE_INFINITY;
    for (int step = 0; step < 300; step++) {
      pipe.runTransient(0.5, id);
      if (pipe.getSimulationTime() > 60.0) {
        double inletPressure = pipe.getPressureProfile()[0];
        highest = Math.max(highest, inletPressure);
        lowest = Math.min(lowest, inletPressure);
      }
    }
    double relativeResidual = pipe.getLastMassBalanceReport()
        .getRelativeResidual(neqsim.process.equipment.pipeline.TwoFluidMassBalanceReport.Phase.TOTAL);

    assertTrue(highest - lowest > 60.0e3, "inlet pressure swing " + (highest - lowest) + " Pa");
    assertTrue(relativeResidual < 1.0e-9);
    assertNotNull(pipe.getSluggingSolver());
  }
}
