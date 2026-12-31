package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Steady-flow energy checks for the algebraic pipe. */
class AdiabaticPipeEnergyBalanceTest extends neqsim.NeqSimTest {
  private Stream feed(double heavy) {
    SystemSrkEos fluid = new SystemSrkEos(313.15, 70.0);
    fluid.addComponent("methane", 1.0 - heavy);
    if (heavy > 0.0) {
      fluid.addComponent("n-heptane", heavy);
    }
    fluid.setMixingRule(2);
    Stream inlet = new Stream("feed", fluid);
    inlet.setFlowRate(6.0, "kg/sec");
    inlet.run();
    return inlet;
  }

  private AdiabaticPipe pipe(Stream inlet) {
    AdiabaticPipe pipe = new AdiabaticPipe("export", inlet);
    pipe.setLength(5000.0);
    pipe.setDiameter(0.2);
    pipe.setPipeWallRoughness(1.0e-5);
    return pipe;
  }

  private double power(StreamInterface stream, double height) {
    double speed = stream.getFlowRate("m3/sec") / (Math.PI * 0.01);
    return stream.getThermoSystem().getEnthalpy()
        + stream.getFlowRate("kg/sec") * (9.80665 * height + 0.5 * speed * speed);
  }

  @Test
  void dryAndWetGasConserveTotalEnergy() {
    for (double heavy : new double[] { 0.0, 0.08 }) {
      Stream inlet = feed(heavy);
      assertEquals(heavy > 0.0 ? 2 : 1, inlet.getThermoSystem().getNumberOfPhases());
      AdiabaticPipe pipe = pipe(inlet);
      pipe.setOutletElevation(30.0);
      pipe.setEnergyBalanceEnabled(true);
      pipe.run();
      StreamInterface outlet = pipe.getOutletStream();
      assertTrue(outlet.getPressure() < inlet.getPressure());
      assertEquals(6.0, outlet.getFlowRate("kg/sec"), 1.0e-9);
      assertEquals(power(inlet, 0.0), power(outlet, 30.0), 0.05);
    }
  }

  @Test
  void transientStepUsesCurrentFeedAndHonorsThermalMode() {
    Stream inlet = feed(0.0);
    AdiabaticPipe pipe = pipe(inlet);
    pipe.setEnergyBalanceEnabled(true);
    pipe.run();
    inlet.setFlowRate(8.0, "kg/sec");
    inlet.run();
    pipe.runTransient(0.5, UUID.randomUUID());
    assertEquals(power(inlet, 0.0), power(pipe.getOutletStream(), 0.0), 0.05);
    pipe.setAdiabatic(false);
    pipe.runTransient(0.5, UUID.randomUUID());
    assertEquals(313.15, pipe.getOutletStream().getTemperature(), 1.0e-8);
  }

  @Test
  void specifiedPressureUsesSolvedMassRate() {
    Stream inlet = feed(0.0);
    AdiabaticPipe pipe = pipe(inlet);
    pipe.setOutletPressure(69.0);
    pipe.setEnergyBalanceEnabled(true);
    pipe.run();
    assertEquals(69.0, pipe.getOutletStream().getPressure(), 1.0e-8);
    assertEquals(power(inlet, 0.0), power(pipe.getOutletStream(), 0.0), 0.05);
  }

  @Test
  void retainsDefaultAndSpecifiedTemperatures() {
    AdiabaticPipe pipe = pipe(feed(0.0));
    pipe.run();
    assertEquals(313.15, pipe.getOutletStream().getTemperature(), 1.0e-8);
    pipe.setEnergyBalanceEnabled(true);
    pipe.setOutletTemperature(305.0);
    pipe.run();
    assertEquals(305.0, pipe.getOutletStream().getTemperature(), 1.0e-8);
  }
}
