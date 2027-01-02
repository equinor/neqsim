package neqsim.process.equipment.pump;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.dynamics.DynamicCapability;
import neqsim.process.dynamics.DynamicCapabilityResolver;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Unit tests for the artificial-lift pumps {@link JetPump} (hydraulic jet pump) and {@link SuckerRodPump} (beam pump).
 *
 * @author NeqSim
 * @version 1.0
 */
class ArtificialLiftPumpTest {

  /**
   * Builds a simple single-phase liquid feed stream at the given pressure.
   *
   * @param pressureBara stream pressure in bara
   * @return a run liquid stream
   */
  private Stream liquidFeed(double pressureBara) {
    SystemInterface fluid = new SystemSrkEos(323.15, pressureBara);
    fluid.addComponent("n-heptane", 1.0);
    fluid.setMixingRule("classic");
    Stream s = new Stream("feed", fluid);
    s.setFlowRate(5000.0, "kg/hr");
    s.setTemperature(50.0, "C");
    s.setPressure(pressureBara, "bara");
    s.run();
    return s;
  }

  /**
   * A jet pump must boost the suction pressure to a discharge pressure that lies between the suction and power-fluid
   * pressures, and report a non-negative head ratio and efficiency.
   */
  @Test
  void testJetPumpDischargeBetweenSuctionAndPower() {
    Stream feed = liquidFeed(50.0);
    JetPump pump = new JetPump("JP-1", feed);
    pump.setAreaRatio(0.25);
    pump.setPowerFluidPressure(220.0);
    pump.setOperatingFlowRatio(0.8);
    pump.run(null);
    double pd = pump.getDischargePressure();
    assertTrue(pd >= 50.0, "discharge must be at least suction pressure");
    assertTrue(pd <= 220.0, "discharge must not exceed power-fluid pressure");
    assertTrue(pump.getHeadRatio() >= 0.0, "head ratio must be non-negative");
    assertTrue(pump.getEfficiency() >= 0.0, "efficiency must be non-negative");
    assertEquals(pd, pump.getOutletStream().getPressure("bara"), 1.0e-6);
  }

  /**
   * The jet-pump head ratio must fall as the operating flow ratio rises (more entrained flow per unit power flow yields
   * a smaller pressure lift).
   */
  @Test
  void testJetPumpHeadRatioDecreasesWithFlowRatio() {
    JetPump pump = new JetPump("JP-2");
    pump.setAreaRatio(0.30);
    double hLow = pump.headRatioAt(0.5);
    double hHigh = pump.headRatioAt(2.0);
    assertTrue(hLow > hHigh, "head ratio must decrease with flow ratio");
  }

  /**
   * The reported oil/water feed. The legacy pressure booster retains its previous flow and pressure, but exposes the
   * estimated omitted motive flow and must not pass validation without a warning.
   */
  @Test
  void testLegacyJetPumpDisclosesOmittedMotiveFluid() {
    Stream suction = oilWaterFeed();
    JetPump pump = new JetPump("JP", suction);
    pump.setPowerFluidPressure(150.0);
    pump.setPowerFluidDensity(1000.0);
    pump.setOperatingFlowRatio(0.5);
    pump.setNozzleArea(0.0008);
    ProcessSystem process = new ProcessSystem();
    process.add(suction);
    process.add(pump);
    process.run();
    assertEquals(30000.0, pump.getOutletStream().getFlowRate("kg/hr"), 1e-6);
    assertEquals(56.9121, pump.getDischargePressure(), 1e-4);
    double expectedNozzleFlow = 0.97 * 0.0008 * Math.sqrt(2.0 * 140.0e5 / 1000.0);
    assertEquals(expectedNozzleFlow, pump.getNozzleFlow(), 1e-12);
    assertEquals(expectedNozzleFlow * 1000.0, pump.getEstimatedPowerFluidMassFlow(), 1e-9);
    assertEquals(0.5 * expectedNozzleFlow, pump.getProducedRate("m3/sec"), 1e-12);
    ProcessValidator validator = new ProcessValidator(process);
    validator.validate();
    assertTrue(validator.getIssues().stream()
        .anyMatch(issue -> ProcessValidator.JET_PUMP_MOTIVE_NOT_CONNECTED.equals(issue.code)));
  }

  /**
   * Separate high-pressure motive water and suction oil/water streams must both reach the same outlet with their actual
   * component inventories and enthalpy. A changed motive flow must be used on the next process run.
   */
  @Test
  void testJetPumpConservesBothFeeds() {
    Stream suction = oilWaterFeed();
    Stream motive = motiveFeed();
    JetPump pump = new JetPump("JP", suction);
    pump.setNozzleArea(0.0008);
    pump.setPowerFluidStream(motive);
    ProcessSystem process = new ProcessSystem();
    process.add(suction);
    process.add(motive);
    process.add(pump);
    for (double flow : new double[] {60000.0, 75000.0}) {
      motive.setFlowRate(flow, "kg/hr");
      process.run();
      double expectedRatio = suction.getFlowRate("m3/sec") / motive.getFlowRate("m3/sec");
      double head = pump.headRatioAt(expectedRatio);
      assertEquals((10.0 + head * 150.0) / (1.0 + head), pump.getDischargePressure(), 1e-8);
      assertEquals(pump.getDischargePressure(), pump.getOutletStream().getPressure("bara"), 1e-8);
      assertEquals(30000.0 + flow, pump.getOutletStream().getFlowRate("kg/hr"), 1e-5);
      assertEquals(0.0, pump.getMassBalance("kg/hr"), 1e-5);
      assertEquals(0.0, pump.getPower(), 1e-12);
      assertEquals(2, pump.getInletStreams().size());
      SystemInterface outlet = pump.getOutletStream().getThermoSystem();
      SystemInterface suctionFluid = suction.getThermoSystem();
      SystemInterface motiveFluid = motive.getThermoSystem();
      for (String component : new String[] {"n-heptane", "water"}) {
        double expected = suctionFluid.getPhase(0).getComponent(component).getNumberOfmoles()
            + motiveFluid.getPhase(0).getComponent(component).getNumberOfmoles();
        assertEquals(expected, outlet.getPhase(0).getComponent(component).getNumberOfmoles(), 1e-8);
      }
      suctionFluid.init(2);
      motiveFluid.init(2);
      outlet.init(2);
      double expectedEnthalpy = suctionFluid.getEnthalpy() + motiveFluid.getEnthalpy();
      assertEquals(expectedEnthalpy, outlet.getEnthalpy(),
          1e-6 * (Math.abs(suctionFluid.getEnthalpy()) + Math.abs(motiveFluid.getEnthalpy())));
      assertEquals(10.0, suction.getPressure("bara"), 1e-10);
      assertEquals(150.0, motive.getPressure("bara"), 1e-10);
      ProcessValidator validator = new ProcessValidator(process);
      validator.validate();
      assertFalse(validator.getIssues().stream()
          .anyMatch(issue -> ProcessValidator.JET_PUMP_MOTIVE_NOT_CONNECTED.equals(issue.code)
              || issue.message.contains("Mass balance error")));
    }
    // The process validator must audit both ports, not silently skip this pump type.
    pump.getOutletStream().setFlowRate(90000.0, "kg/hr");
    ProcessValidator broken = new ProcessValidator(process);
    broken.validate();
    assertTrue(broken.getIssues().stream().anyMatch(issue -> "JP".equals(issue.location)
        && issue.severity == ProcessValidator.Severity.ERROR && issue.message.contains("Mass balance error")));
  }

  /**
   * A supplied power-fluid stream with no usable pressure cannot produce a successful jet-pump pressure boost.
   */
  @Test
  void testJetPumpRejectsInvalidMotivePressure() {
    Stream suction = oilWaterFeed();
    Stream motive = motiveFeed();
    motive.setPressure(5.0, "bara");
    motive.run();
    JetPump pump = new JetPump("JP", suction);
    pump.setPowerFluidStream(motive);
    assertThrows(IllegalArgumentException.class, pump::run);
    assertThrows(IllegalArgumentException.class, () -> pump.setPowerFluidStream(suction));
  }

  /**
   * Builds the issue's 70 mol% n-heptane and 30 mol% water suction stream.
   *
   * @return solved suction stream
   */
  private Stream oilWaterFeed() {
    SystemInterface fluid = new SystemSrkEos(313.15, 10.0);
    fluid.addComponent("n-heptane", 0.7);
    fluid.addComponent("water", 0.3);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    Stream suction = new Stream("suction", fluid);
    suction.setFlowRate(30000.0, "kg/hr");
    suction.run();
    return suction;
  }

  /**
   * Builds a separate high-pressure water-rich power-fluid stream using the same thermodynamic model.
   *
   * @return solved motive stream
   */
  private Stream motiveFeed() {
    SystemInterface fluid = new SystemSrkEos(303.15, 150.0);
    fluid.addComponent("n-heptane", 0.01);
    fluid.addComponent("water", 0.99);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    Stream motive = new Stream("motive", fluid);
    motive.setFlowRate(60000.0, "kg/hr");
    motive.run();
    return motive;
  }

  /**
   * A sucker-rod pump's actual displacement must equal theoretical displacement scaled by the volumetric efficiency,
   * and scale linearly with strokes per minute.
   */
  @Test
  void testSuckerRodPumpDisplacement() {
    SuckerRodPump pump = new SuckerRodPump("SR-1");
    pump.setPlungerDiameter(0.0381);
    pump.setStrokeLength(1.5);
    pump.setStrokesPerMinute(8.0);
    pump.setVolumetricEfficiency(0.80);
    double theo = pump.getTheoreticalDisplacement("m3/day");
    double actual = pump.getActualDisplacement("m3/day");
    assertTrue(theo > 0.0);
    assertEquals(theo * 0.80, actual, 1.0e-9);

    pump.setStrokesPerMinute(16.0);
    assertEquals(2.0 * theo, pump.getTheoreticalDisplacement("m3/day"), 1.0e-6);
  }

  /**
   * Running a sucker-rod pump must compute a positive polished-rod load and boost the stream to the configured
   * discharge pressure.
   */
  @Test
  void testSuckerRodPumpRun() {
    Stream feed = liquidFeed(20.0);
    SuckerRodPump pump = new SuckerRodPump("SR-2", feed);
    pump.setPumpDepth(1500.0);
    pump.setFluidDensity(900.0);
    pump.setDischargePressure(60.0);
    pump.run(null);
    assertTrue(pump.getPolishedRodLoad() > 0.0, "polished-rod load must be positive");
    assertEquals(60.0, pump.getOutletStream().getPressure("bara"), 1.0e-6);
  }

  /** Connecting a motive stream restricts the jet pump to algebraic evaluation until disconnected. */
  @Test
  void testJetPumpDynamicCapabilityFollowsFeedConfiguration() {
    JetPump pump = new JetPump("JP", oilWaterFeed());
    assertEquals(DynamicCapability.DYNAMIC_LUMPED, DynamicCapabilityResolver.resolve(pump));

    pump.setPowerFluidStream(motiveFeed());
    assertEquals(DynamicCapability.ALGEBRAIC, DynamicCapabilityResolver.resolve(pump));
    pump.setCalculateSteadyState(false);
    assertThrows(UnsupportedOperationException.class, () -> pump.runTransient(1.0, java.util.UUID.randomUUID()));

    pump.setPowerFluidStream(null);
    assertEquals(DynamicCapability.DYNAMIC_LUMPED, DynamicCapabilityResolver.resolve(pump));
  }
}
