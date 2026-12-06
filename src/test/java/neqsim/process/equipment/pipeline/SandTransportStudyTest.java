package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.SandTransportStudy;
import neqsim.process.equipment.reservoir.SandScreenRetention;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/** Tests the completion-to-piping workflow, conservative scenarios, and one within-series laboratory comparison. */
class SandTransportStudyTest {
  private Stream feed(double rate) {
    SystemSrkEos fluid = new SystemSrkEos(303.15, 35.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("n-decane", 0.2);
    fluid.setMixingRule("classic");
    fluid.setTotalFlowRate(rate, "kg/hr");
    return new Stream("feed", fluid);
  }

  private TwoFluidPipe pipe(String name, StreamInterface feed, double diameter, double length, int cells) {
    TwoFluidPipe pipe = new TwoFluidPipe(name, feed);
    pipe.setLength(length);
    pipe.setDiameter(diameter);
    pipe.setNumberOfSections(cells);
    return pipe;
  }

  private double sum(double[] profile) {
    return Arrays.stream(profile).sum();
  }

  @Test
  void routesScreenedSandAcrossTwoPlantLinesAndClosesBalance() {
    Stream feed = feed(9000);
    TwoFluidPipe small = pipe("100-mm line", feed, 0.10, 20, 10);
    TwoFluidPipe large = pipe("200-mm line", small.getOutletStream(), 0.20, 20, 10);
    ProcessSystem plant = new ProcessSystem();
    plant.add(feed);
    plant.add(small);
    plant.add(large);
    plant.run();
    SandTransportStudy first = small.createSandTransportStudy(0.8, 1.2, 30);
    SandTransportStudy second = large.createSandTransportStudy(0.8, 1.2, 30);
    double[] rates = SandScreenRetention.passingRates(new double[] {0.002, 0.003}, new double[] {0.5, 1}, 0);
    assertArrayEquals(new double[] {0.001, 0}, rates, 1e-15);
    for (int secondIndex = 1; secondIndex <= 600; secondIndex++) {
      double passedKg = first.advanceTo(secondIndex, rates[0]);
      second.advanceTo(secondIndex, passedKg / 1.0); // kg per one-second reporting interval
    }
    assertTrue(Arrays.stream(first.getTransportMarginProfile()).min().getAsDouble() > 1);
    assertTrue(Arrays.stream(second.getTransportMarginProfile()).max().getAsDouble() < 1);
    assertEquals(0, sum(first.getBedMassKg()), 0);
    assertTrue(sum(second.getBedMassKg()) > 0.4);
    assertEquals(first.getOutletMassKg(), second.getInletMassKg(), 1e-12);
    assertEquals(0.6, sum(first.getMobileMassKg()) + sum(second.getMobileMassKg()) + sum(second.getBedMassKg())
        + second.getOutletMassKg(), 1e-12);
    double initialBed = sum(second.getBedMassKg());
    double carried = second.getOutletMassKg();
    assertThrows(IllegalArgumentException.class, () -> second.recordCompletedPigPass(-0.2));
    assertEquals(0.75 * initialBed, second.recordCompletedPigPass(0.75), 1e-12);
    assertEquals(0, second.recordCompletedPigPass(0.75), 0);
    assertEquals(initialBed * 0.25, sum(second.getBedMassKg()), 1e-12);
    assertEquals(carried, second.getOutletMassKg(), 0);
    assertEquals(0.6, sum(first.getMobileMassKg()) + sum(second.getMobileMassKg()) + sum(second.getBedMassKg())
        + second.getPigReceiverMassKg() + carried, 1e-12);
    assertEquals(0, second.advanceTo(600, 1), 0);
    assertThrows(IllegalArgumentException.class, () -> second.advanceTo(599, 0));
    assertThrows(IllegalArgumentException.class, () -> second.advanceTo(601, Double.NaN));
    large.setLength(21);
    assertThrows(IllegalStateException.class, () -> second.advanceTo(601, 0));
  }

  @Test
  void bypassAndBounds() {
    assertArrayEquals(new double[] {1, 0.25},
        SandScreenRetention.passingRates(new double[] {1, 1}, new double[] {0, 1}, 0.25), 0);
    assertThrows(IllegalArgumentException.class,
        () -> SandScreenRetention.passingRates(new double[] {1}, new double[] {Double.NaN}, 0));
    assertThrows(IllegalStateException.class,
        () -> pipe("unrun", feed(9000), 0.15, 100, 10).createSandTransportStudy(0.6, 1, 60));
  }

  @Test
  void lowPointAccumulationAndCleanFeedRateIncrease() {
    Stream feed = feed(4500);
    TwoFluidPipe line = pipe("low point", feed, 0.15, 1000, 40);
    double[] elevations = new double[41];
    for (int i = 0; i < elevations.length; i++) {
      elevations[i] = -0.5 * Math.min(i, 40 - i);
    }
    line.setCellFaceElevationProfile(elevations);
    line.setOutletPressure(35, "bara");
    feed.run();
    line.run();
    SandTransportStudy sand = line.createSandTransportStudy(0.6, 1.0, 60);
    sand.advanceTo(3600, 0.001);
    assertTrue(sum(sand.getBedMassKg()) > 2.5);
    feed.setFlowRate(18000, "kg/hr");
    feed.run();
    line.run();
    assertTrue(sand.advanceTo(7200, 0) > 3.5);
    assertEquals(3.6, sum(sand.getBedMassKg()) + sum(sand.getMobileMassKg()) + sand.getOutletMassKg(), 1e-10);
  }

  /** Approximate the 2 m observed section of the atmospheric 63 mm air-water experiment. */
  private TwoFluidPipe laboratoryCase(double superficialGasVelocity) {
    double area = Math.PI * 0.063 * 0.063 / 4;
    double gasMass = superficialGasVelocity * area * 1.204;
    double waterMass = 0.05 * area * 998.2;
    SystemSrkEos fluid = new SystemSrkEos(293.15, 1.01325);
    fluid.addComponent("nitrogen", gasMass / 0.02896 * 0.79);
    fluid.addComponent("oxygen", gasMass / 0.02896 * 0.21);
    fluid.addComponent("water", waterMass / 0.018015);
    fluid.setMixingRule("classic");
    fluid.setTotalFlowRate((gasMass + waterMass) * 3600, "kg/hr");
    Stream feed = new Stream("air-water", fluid);
    feed.run();
    TwoFluidPipe line = pipe("test section", feed, 0.063, 2, 16);
    line.setOutletPressure(1.01325, "bara");
    line.run();
    assertTrue(line.isSteadyStateConverged());
    return line;
  }

  @Test
  void leporiniFineSandStationaryAndMovingBedBracket() {
    // Leporini et al. (2019), Table 4. Fine sand Cv=6.5e-5, jL=0.05 m/s.
    // Calibrate only at the observed 10 m/s gas transition; check the ordering at two other gas rates.
    double onset = laboratoryCase(10).getLiquidVelocityProfile()[8];
    SandTransportStudy stationary = laboratoryCase(8).createSandTransportStudy(onset, onset, 30);
    SandTransportStudy moving = laboratoryCase(16).createSandTransportStudy(onset, onset, 30);
    assertTrue(stationary.getTransportMarginProfile()[8] < 1);
    assertTrue(moving.getTransportMarginProfile()[8] > 1);
  }
}
