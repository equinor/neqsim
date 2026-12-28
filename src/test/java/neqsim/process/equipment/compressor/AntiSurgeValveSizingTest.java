package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Tests for {@link AntiSurgeValveSizing}. */
class AntiSurgeValveSizingTest {
  private Compressor compressor;

  @BeforeEach
  void setUp() {
    SystemInterface gas = new SystemSrkEos(303.15, 30.0);
    gas.addComponent("methane", 0.88);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.04);
    gas.setMixingRule("classic");
    Stream suction = new Stream("suction", gas);
    suction.setFlowRate(150000.0, "kg/hr");
    suction.run();
    compressor = new Compressor("export", suction);
    compressor.setOutletPressure(80.0);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    compressor.run();
    compressor.generateCompressorChart("normal curves", 5);
    compressor.run();
  }

  @Test
  void sizesEverySpeedLineAtItsSurgeFlowWithoutChangingTheCompressor() {
    double speed = compressor.getSpeed();
    double power = compressor.getPower();
    AntiSurgeValveSizing.Result result = new AntiSurgeValveSizing(compressor).size();

    assertEquals(5, result.getPoints().size());
    double previousPressure = 0.0;
    for (AntiSurgeValveSizing.SurgePoint point : result.getPoints()) {
      assertEquals(compressor.getCompressorChart().getSurgeFlowAtSpeed(point.getSpeed()), point.getSurgeFlow(), 1e-6);
      assertTrue(point.getValveInletPressure() > previousPressure, "discharge pressure must rise with speed");
      assertTrue(point.getRequiredKv() <= result.getSurgeKv());
      previousPressure = point.getValveInletPressure();
    }
    // The mass flow rises with speed, but the inlet density and pressure drop rise faster.
    assertEquals(2250.0, result.getGoverningPoint().getSpeed(), 1e-6);
    assertEquals(2.0 * result.getSurgeKv(), result.getDesignKv(), 1e-9);
    assertEquals(speed, compressor.getSpeed(), 0.0);
    assertEquals(power, compressor.getPower(), 0.0);
  }

  /** The surge-point coefficient must agree with the valve model that later runs in the flowsheet. */
  @Test
  void agreesWithTheFlowsheetValveModel() {
    AntiSurgeValveSizing.SurgePoint point = new AntiSurgeValveSizing(compressor).size().getGoverningPoint();
    SystemInterface gas = compressor.getInletStream().getFluid().clone();
    gas.setTemperature(point.getValveInletTemperature(), "C");
    gas.setPressure(point.getValveInletPressure());
    Stream inlet = new Stream("valve inlet", gas);
    inlet.setFlowRate(point.getMassFlow(), "kg/hr");
    inlet.run();
    ThrottlingValve valve = new ThrottlingValve("asv", inlet);
    valve.setOutletPressure(point.getValveOutletPressure());
    valve.setPercentValveOpening(100.0);
    valve.getMechanicalDesign().setxT(0.70); // the xT that the sizing uses by default
    valve.run();
    valve.calcKv();
    assertEquals(valve.getKv(), point.getRequiredKv(), 0.01 * valve.getKv());
  }

  /** The installed valve must pass the surge flow times the capacity factor, so Kv and xT have to go together. */
  @Test
  void theAppliedValvePassesTheSizedFlow() {
    AntiSurgeValveSizing sizing = new AntiSurgeValveSizing(compressor);
    AntiSurgeValveSizing.SurgePoint point = sizing.size().getGoverningPoint();
    SystemInterface gas = compressor.getInletStream().getFluid().clone();
    gas.setTemperature(point.getValveInletTemperature(), "C");
    gas.setPressure(point.getValveInletPressure());
    Stream inlet = new Stream("valve inlet", gas);
    inlet.setFlowRate(point.getMassFlow(), "kg/hr");
    inlet.run();
    ThrottlingValve valve = new ThrottlingValve("asv", inlet);
    valve.setOutletPressure(point.getValveOutletPressure());
    sizing.applyTo(valve);
    valve.setIsCalcOutPressure(false);
    valve.run();

    double capacity = valve.calculateMolarFlow() * inlet.getFluid().getMolarMass("kg/mol") * 3600.0;
    assertEquals(2.0 * point.getMassFlow(), capacity, 0.01 * capacity);
  }

  @Test
  void coldRecycleNeedsASmallerValveAndLineLossesALargerOne() {
    double hot = new AntiSurgeValveSizing(compressor).size().getSurgeKv();
    AntiSurgeValveSizing cold = new AntiSurgeValveSizing(compressor);
    cold.setValveInletTemperature(40.0, "C");
    double coldKv = cold.size().getSurgeKv();
    assertTrue(coldKv < hot);
    cold.setLinePressureDrops(2.0, 1.0);
    assertTrue(cold.size().getSurgeKv() > coldKv);
  }

  @Test
  void checksCapacityAndStrokeOfAnInstalledValve() {
    AntiSurgeValveSizing sizing = new AntiSurgeValveSizing(compressor);
    ThrottlingValve valve = new ThrottlingValve("asv", compressor.getOutletStream());
    sizing.applyTo(valve);
    valve.setOpeningTravelTime(1.5);
    assertEquals(sizing.size().getDesignCv(), valve.getCv(), 1e-6);
    assertTrue(sizing.check(valve).isEmpty());

    valve.setKv(0.8 * sizing.size().getSurgeKv());
    valve.setOpeningTravelTime(6.0);
    assertEquals(2, sizing.check(valve).size());
    assertTrue(sizing.check(valve).get(0).startsWith("Too small"));
    assertTrue(sizing.check(valve).get(1).startsWith("Slow"));

    valve.setOpeningTravelTime(1.0);
    valve.setKv(3.0 * sizing.size().getSurgeKv());
    assertTrue(sizing.check(valve).get(0).startsWith("Oversized"));
  }

  @Test
  void requiresAChart() {
    Compressor noChart = new Compressor("no chart", compressor.getInletStream());
    assertThrows(IllegalStateException.class, () -> new AntiSurgeValveSizing(noChart).size());
  }
}
