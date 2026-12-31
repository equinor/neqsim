package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemSrkEos;

/** External boundary checks on an explicit vessel with an algebraic liquid return. */
class SeparatorRecycleBalanceTest extends neqsim.NeqSimTest {
  private double kineticPower(StreamInterface stream) {
    double velocity = stream.getFlowRate("m3/sec") / (Math.PI * 0.01);
    return 0.5 * stream.getFlowRate("kg/sec") * velocity * velocity;
  }

  @Test
  void sameIntervalReturnClosesInventoryAfterFeedPulse() {
    SystemSrkEos fluid = new SystemSrkEos(303.15, 35.0);
    fluid.addComponent("methane", 0.78);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.06);
    fluid.addComponent("n-heptane", 0.08);
    fluid.setMixingRule(2);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(10.0, "kg/sec");
    Stream back = feed.clone("return");
    back.setFlowRate(0.1, "kg/sec");
    Mixer mixer = new Mixer("mixer");
    mixer.addStream(feed);
    mixer.addStream(back);
    Separator vessel = new Separator("vessel", mixer.getOutletStream());
    vessel.setInternalDiameter(2.0);
    vessel.setSeparatorLength(6.0);
    vessel.setConservativeTransientEnergyIntegrationEnabled(true);
    vessel.setConservativeTransientEnergyTolerance(1.0e-9);

    Compressor compressor = new Compressor("compressor", vessel.getGasOutStream());
    compressor.setOutletPressure(70.0);
    compressor.setIsentropicEfficiency(0.78);
    Cooler cooler = new Cooler("cooler", compressor.getOutletStream());
    cooler.setOutTemperature(313.15);
    AdiabaticPipe pipe = new AdiabaticPipe("export", cooler.getOutletStream());
    pipe.setLength(5000.0);
    pipe.setDiameter(0.2);
    pipe.setPipeWallRoughness(1.0e-5);
    Pump pump = new Pump("pump", vessel.getLiquidOutStream());
    pump.setOutletPressure(60.0);
    pump.setIsentropicEfficiency(0.75);
    Splitter split = new Splitter("split", pump.getOutletStream());
    split.setSplitFactors(new double[] { 0.9, 0.1 });
    ThrottlingValve valve = new ThrottlingValve("letdown", split.getSplitStream(1));
    valve.setOutletPressure(35.0);
    Recycle recycle = new Recycle("return loop");
    recycle.addStream(valve.getOutletStream());
    recycle.setOutletStream(back);
    recycle.setPreserveTransientInletState(true);
    recycle.setTolerance(1.0e-7);

    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    // The vessel supplies start-of-step withdrawals. Return their recycle before integrating the vessel once.
    process.add(compressor);
    process.add(cooler);
    process.add(pipe);
    process.add(pump);
    process.add(split);
    process.add(valve);
    process.add(recycle);
    process.add(mixer);
    process.add(vessel);
    process.run();
    assertTrue(process.solved());
    vessel.setCalculateSteadyState(false);
    process.runTransient(1.0, UUID.randomUUID());
    double mass = vessel.getThermoSystem().getMass("kg");
    double energy = vessel.getThermoSystem().getInternalEnergy();
    StreamInterface gas = pipe.getOutletStream();
    StreamInterface liquid = split.getSplitStream(0);
    for (int i = 0; i < 12; i++) {
      feed.setFlowRate(i < 6 ? 10.5 : 10.0, "kg/sec");
      process.runTransient(1.0, UUID.randomUUID());
      mass += feed.getFlowRate("kg/sec") - gas.getFlowRate("kg/sec") - liquid.getFlowRate("kg/sec");
      energy += feed.getThermoSystem().getEnthalpy() + compressor.getPower() + pump.getPower() + cooler.getDuty()
          - gas.getThermoSystem().getEnthalpy() - liquid.getThermoSystem().getEnthalpy()
          + kineticPower(cooler.getOutletStream()) - kineticPower(gas);
      assertEquals(mass, vessel.getThermoSystem().getMass("kg"), 1.0e-7);
      assertEquals(energy, vessel.getThermoSystem().getInternalEnergy(), 5.0);
    }
  }
}
