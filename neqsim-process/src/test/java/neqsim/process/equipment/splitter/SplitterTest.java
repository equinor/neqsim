package neqsim.process.equipment.splitter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

class SplitterTest {
  neqsim.thermo.system.SystemInterface testSystem;
  Stream inletStream;

  @BeforeEach
  void setUp() {
    testSystem = new SystemSrkEos(298.0, 50.0);
    testSystem.addComponent("methane", 80.0);
    testSystem.addComponent("ethane", 12.0);
    testSystem.addComponent("propane", 8.0);
    testSystem.setMixingRule("classic");

    inletStream = new Stream("inlet", testSystem);
    inletStream.setPressure(50.0, "bara");
    inletStream.setTemperature(25.0, "C");
    inletStream.setFlowRate(10.0, "MSm3/day");
    inletStream.run();
  }

  @Test
  void shrinkThenRegrowBeforeRunCalculatesRecreatedOutlet() {
    inletStream.setFlowRate(100.0, "kg/hr");
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.2, 0.8});
    ProcessSystem process = new ProcessSystem();
    process.add(inletStream);
    process.add(splitter);
    process.run();
    StreamInterface first = splitter.getSplitStream(0);
    StreamInterface removed = splitter.getSplitStream(1);
    splitter.setSplitNumber(1);
    splitter.setSplitFactors(new double[] {0.2, 0.8});
    assertSame(first, splitter.getSplitStream(0));
    assertNotSame(removed, splitter.getSplitStream(1));
    process.run();
    assertEquals(20.0, first.getFlowRate("kg/hr"), 1e-7);
    assertEquals(80.0, splitter.getSplitStream(1).getFlowRate("kg/hr"), 1e-7);
  }

  @Test
  void restartAtPreviousFlowAfterBypassRepopulatesOutlets() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.2, 0.8});
    ProcessSystem process = new ProcessSystem();
    process.add(inletStream);
    process.add(splitter);
    for (double rate : new double[] {100, 0, 100}) {
      inletStream.setFlowRate(rate, "kg/hr");
      process.run();
      assertEquals(rate * 0.8, splitter.getSplitStream(1).getFlowRate("kg/hr"), 1e-7);
    }
  }

  @Test
  void processRerunUsesNewFixedOutletTarget() {
    inletStream.setFlowRate(100.0, "kg/hr");
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {1.0, 0.0});
    ProcessSystem process = new ProcessSystem();
    process.add(inletStream);
    process.add(splitter);
    process.run();

    splitter.setFlowRates(new double[] {20.0, Splitter.REMAINDER}, "kg/hr");
    assertTrue(splitter.needRecalculation());
    process.run();
    assertEquals(20.0, splitter.getSplitStream(0).getFlowRate("kg/hr"), 1e-7);
    assertEquals(80.0, splitter.getSplitStream(1).getFlowRate("kg/hr"), 1e-7);
    assertFalse(splitter.needRecalculation());
  }

  @Test
  void resizingRetainsConnectedOutletStreams() {
    inletStream.setFlowRate(100.0, "kg/hr");
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    StreamInterface first = splitter.getSplitStream(0);
    StreamInterface second = splitter.getSplitStream(1);
    Heater heater = new Heater("heater", first);
    heater.setOutTemperature(305.0, "K");
    ProcessSystem process = new ProcessSystem();
    process.add(inletStream);
    process.add(splitter);
    process.add(heater);
    process.run();

    splitter.setSplitFactors(new double[] {0.3, 0.3, 0.4});
    process.run();
    assertSame(first, splitter.getSplitStream(0));
    assertSame(second, splitter.getSplitStream(1));
    assertEquals(30.0, heater.getOutletStream().getFlowRate("kg/hr"), 1e-7);
    splitter.setFlowRates(new double[] {40.0, Splitter.REMAINDER}, "kg/hr");
    process.run();
    assertSame(first, splitter.getSplitStream(0));
    assertSame(second, splitter.getSplitStream(1));
    assertEquals(40.0, heater.getOutletStream().getFlowRate("kg/hr"), 1e-7);
  }

  @Test
  void feedIsDividedEvenlyWhenNoSplitIsGiven() {
    inletStream.setFlowRate(100.0, "kg/hr");
    inletStream.run();
    for (int outlets = 1; outlets <= 4; outlets++) {
      Splitter splitter = new Splitter("splitter", inletStream, outlets);
      assertEquals(outlets, splitter.getSplitFactors().length);
      splitter.run();
      for (int i = 0; i < outlets; i++) {
        assertEquals(1.0 / outlets, splitter.getSplitFactor(i), 1e-12);
        assertEquals(100.0 / outlets, splitter.getSplitStream(i).getFlowRate("kg/hr"), 1e-7);
      }
      assertEquals(0.0, splitter.getMassBalance("kg/hr"), 1e-7);
      assertEquals(outlets > 1, splitter.isEvenSplitAssumed(), "A single outlet needs no split");
    }
  }

  @Test
  void singleOutletWithoutSplitNumberTakesTheWholeFeed() {
    Splitter splitter = new Splitter("splitter", inletStream);
    splitter.run();
    assertEquals(1.0, splitter.getSplitFactor(0), 0.0);
    assertEquals(inletStream.getFlowRate("kg/hr"), splitter.getSplitStream(0).getFlowRate("kg/hr"), 1e-6);
    assertTrue(splitter.validateSetup().getIssues().isEmpty(), splitter.validateSetup().getReport());
  }

  @Test
  void validationTellsWhenTheEvenSplitIsAnAssumption() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    assertTrue(splitter.validateSetup().isValid());
    assertTrue(splitter.validateSetup().getReport().contains("divided evenly over 2 outlets"));

    splitter.setSplitFactors(new double[] {0.5, 0.5});
    assertFalse(splitter.isEvenSplitAssumed(), "An even split that the user gave is not an assumption");
    assertTrue(splitter.validateSetup().getIssues().isEmpty(), splitter.validateSetup().getReport());

    Splitter byFlow = new Splitter("splitter by flow", inletStream, 2);
    byFlow.setFlowRates(new double[] {1.0, Splitter.REMAINDER}, "kg/hr");
    assertFalse(byFlow.isEvenSplitAssumed());
  }

  @Test
  void settingTheSameNumberOfOutletsKeepsTheSplit() {
    inletStream.setFlowRate(100.0, "kg/hr");
    inletStream.run();
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.3, 0.7});
    splitter.setSplitNumber(2);
    splitter.run();
    assertEquals(30.0, splitter.getSplitStream(0).getFlowRate("kg/hr"), 1e-7);

    splitter.setFlowRates(new double[] {20.0, Splitter.REMAINDER}, "kg/hr");
    splitter.setSplitNumber(2);
    splitter.run();
    assertEquals(20.0, splitter.getSplitStream(0).getFlowRate("kg/hr"), 1e-7);

    // The earlier split says nothing about a third outlet.
    splitter.setSplitNumber(3);
    splitter.run();
    assertTrue(splitter.isEvenSplitAssumed());
    assertEquals(100.0 / 3.0, splitter.getSplitStream(2).getFlowRate("kg/hr"), 1e-7);
  }

  @Test
  void checkpointRestoresWhetherTheSplitWasGiven() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.run();
    Splitter.TransientState assumed = splitter.captureTransientState();
    splitter.setSplitFactors(new double[] {0.3, 0.7});
    splitter.restoreTransientState(assumed);
    assertTrue(splitter.isEvenSplitAssumed());
    assertEquals(0.5, splitter.getSplitFactor(0), 1e-12);
  }

  @Test
  void splitterNeedsAtLeastOneOutlet() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.3, 0.7});
    for (int outlets : new int[] {0, -1}) {
      assertThrows(IllegalArgumentException.class, () -> splitter.setSplitNumber(outlets));
      assertThrows(IllegalArgumentException.class, () -> new Splitter("none", inletStream, outlets));
    }
    assertEquals(0.3, splitter.getSplitFactor(0), 1e-12, "A refused number must not change the splitter");
  }

  @Test
  void testTwoWayEqualSplit() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.5, 0.5});
    splitter.run();

    double inletMoles = inletStream.getThermoSystem().getTotalNumberOfMoles();
    double split0Moles = splitter.getSplitStream(0).getThermoSystem().getTotalNumberOfMoles();
    double split1Moles = splitter.getSplitStream(1).getThermoSystem().getTotalNumberOfMoles();

    // Each split stream should have half the moles
    assertEquals(inletMoles / 2.0, split0Moles, inletMoles * 1e-4);
    assertEquals(inletMoles / 2.0, split1Moles, inletMoles * 1e-4);
  }

  @Test
  void equalTrainLoadsRetainIndependentFlashedStates() {
    SystemInterface fluid = new SystemSrkEos(290.0, 50.0);
    fluid.addComponent("methane", 90.0);
    fluid.addComponent("n-decane", 10.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("wet gas", fluid);
    Splitter splitter = new Splitter("two trains and a bypass", feed, 3);
    splitter.setSplitFactors(new double[] {0.4, 0.4, 0.2});
    for (double pressure : new double[] {50.0, 35.0}) {
      feed.setPressure(pressure, "bara");
      feed.run();
      splitter.run();
      SystemInterface first = splitter.getSplitStream(0).getFluid();
      SystemInterface second = splitter.getSplitStream(1).getFluid();
      assertNotSame(first, second);
      assertEquals(pressure, second.getPressure(), 1e-10);
      assertEquals(2, second.getNumberOfPhases());
      assertEquals(first.getEnthalpy(), second.getEnthalpy(), 1e-8);
      for (int p = 0; p < 2; p++) {
        assertEquals(first.getBeta(p), second.getBeta(p), 1e-12);
        for (int j = 0; j < first.getNumberOfComponents(); j++) {
          assertNotSame(first.getPhase(p).getComponent(j), second.getPhase(p).getComponent(j));
          assertEquals(first.getPhase(p).getComponent(j).getx(), second.getPhase(p).getComponent(j).getx(), 1e-12);
        }
      }
      double branchMoles = first.getTotalNumberOfMoles();
      second.addComponent(0, 1.0);
      second.setTemperature(320.0);
      second.init(2);
      assertEquals(branchMoles, first.getTotalNumberOfMoles(), 1e-10);
      assertEquals(feed.getFluid().getTemperature(), first.getTemperature(), 1e-10);
    }
  }

  @Test
  void testUnequalSplit() {
    Splitter splitter = new Splitter("splitter", inletStream, 3);
    splitter.setSplitFactors(new double[] {0.6, 0.3, 0.1});
    splitter.run();

    double inletMoles = inletStream.getThermoSystem().getTotalNumberOfMoles();
    double split0Moles = splitter.getSplitStream(0).getThermoSystem().getTotalNumberOfMoles();
    double split1Moles = splitter.getSplitStream(1).getThermoSystem().getTotalNumberOfMoles();
    double split2Moles = splitter.getSplitStream(2).getThermoSystem().getTotalNumberOfMoles();

    assertEquals(inletMoles * 0.6, split0Moles, inletMoles * 1e-4);
    assertEquals(inletMoles * 0.3, split1Moles, inletMoles * 1e-4);
    assertEquals(inletMoles * 0.1, split2Moles, inletMoles * 1e-4);
  }

  @Test
  void testSplitFactorsAreNormalized() {
    // Factors that don't sum to 1.0 should be normalized
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {2.0, 3.0});
    splitter.run();

    // After normalization: 2/5=0.4, 3/5=0.6
    assertEquals(0.4, splitter.getSplitFactor(0), 1e-10);
    assertEquals(0.6, splitter.getSplitFactor(1), 1e-10);
  }

  @Test
  void testRunRenormalizesExternallyMutatedSplitFactors() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.6, 0.4});

    double[] splitFactors = splitter.getSplitFactors();
    splitFactors[0] = 0.9;
    splitFactors[1] = 0.6;
    splitter.run();

    assertEquals(0.6, splitter.getSplitFactor(0), 1e-10);
    assertEquals(0.4, splitter.getSplitFactor(1), 1e-10);
    double inletMoles = inletStream.getThermoSystem().getTotalNumberOfMoles();
    double outletMoles = splitter.getSplitStream(0).getThermoSystem().getTotalNumberOfMoles()
        + splitter.getSplitStream(1).getThermoSystem().getTotalNumberOfMoles();
    assertEquals(inletMoles, outletMoles, inletMoles * 1e-4);
  }

  @Test
  void testRunHandlesZeroTotalSplitFactors() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.0, 0.0});
    splitter.run();

    assertEquals(1.0, splitter.getSplitFactor(0), 1e-10);
    assertEquals(0.0, splitter.getSplitFactor(1), 1e-10);
    double inletMoles = inletStream.getThermoSystem().getTotalNumberOfMoles();
    double outletMoles = splitter.getSplitStream(0).getThermoSystem().getTotalNumberOfMoles()
        + splitter.getSplitStream(1).getThermoSystem().getTotalNumberOfMoles();
    assertEquals(inletMoles, outletMoles, inletMoles * 1e-4);
  }

  @Test
  void testNegativeSplitFactorsClampedToZero() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {-0.5, 1.5});
    // Negative factor is clamped to 0, so effective split: 0/1.5=0, 1.5/1.5=1.0
    assertEquals(0.0, splitter.getSplitFactor(0), 1e-10);
    assertEquals(1.0, splitter.getSplitFactor(1), 1e-10);
  }

  @Test
  void testMassBalance() {
    Splitter splitter = new Splitter("splitter", inletStream, 3);
    splitter.setSplitFactors(new double[] {0.5, 0.3, 0.2});
    splitter.run();

    double massBalance = splitter.getMassBalance("kg/hr");
    assertEquals(0.0, massBalance, 1.0);
  }

  @Test
  void testCompositionPreserved() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.7, 0.3});
    splitter.run();

    // Composition (Z-factor) should be the same in all split streams
    double inletZ = inletStream.getThermoSystem().getPhase(0).getZ();
    double split0Z = splitter.getSplitStream(0).getThermoSystem().getPhase(0).getZ();
    double split1Z = splitter.getSplitStream(1).getThermoSystem().getPhase(0).getZ();

    assertEquals(inletZ, split0Z, 0.01);
    assertEquals(inletZ, split1Z, 0.01);
  }

  @Test
  void testSetFlowRates() {
    Splitter splitter = new Splitter("splitter", inletStream, 3);
    splitter.setFlowRates(new double[] {5.0, 3.0, 2.0}, "MSm3/day");
    splitter.run();

    // Verify split factors are calculated from flow rates
    assertEquals(0.5, splitter.getSplitFactor(0), 0.01);
    assertEquals(0.3, splitter.getSplitFactor(1), 0.01);
    assertEquals(0.2, splitter.getSplitFactor(2), 0.01);
  }

  @Test
  void testTransientRunIsAlgebraicAndMassConserving() {
    double inletKgHr = inletStream.getFlowRate("kg/hr");
    double inletTemperature = inletStream.getTemperature("C");

    Splitter splitter = new Splitter("dynamic splitter", inletStream, 2);
    splitter.setFlowRates(new double[] {Splitter.REMAINDER, 0.25 * inletKgHr}, "kg/hr");
    splitter.setCalculateSteadyState(false);
    splitter.setTransientSplitMode(Splitter.TransientSplitMode.PRESCRIBED_SPLIT);
    splitter.runTransient(1.0, UUID.randomUUID());

    double mainFlow = splitter.getSplitStream(0).getFlowRate("kg/hr");
    double branchFlow = splitter.getSplitStream(1).getFlowRate("kg/hr");
    assertEquals(inletKgHr, mainFlow + branchFlow, inletKgHr * 1.0e-6);
    assertEquals(0.75 * inletKgHr, mainFlow, inletKgHr * 1.0e-4);
    assertEquals(0.25 * inletKgHr, branchFlow, inletKgHr * 1.0e-4);
    assertEquals(inletTemperature, inletStream.getTemperature("C"), 1.0e-12,
        "A transient splitter must not back-mix its outlets into the inlet");
    assertTrue(Double.isFinite(splitter.getSplitFactor(0)));
    assertTrue(Double.isFinite(splitter.getSplitFactor(1)));
  }

  @Test
  void testFixedFlowExceedingInletIsClamped() {
    // A fixed split flow larger than the inlet (e.g. an anti-surge recycle in deep
    // turndown) must not produce a negative remainder ("-1") stream. The fixed flow
    // is clamped to the inlet and the remainder stream gets zero flow, so the split
    // still conserves mass.
    double inletKgHr = inletStream.getThermoSystem().getFlowRate("kg/hr");

    Splitter splitter = new Splitter("splitter", inletStream, 2);
    // element 0 is the remainder ("-1"), element 1 demands 3x the inlet mass flow.
    splitter.setFlowRates(new double[] {-1.0, 3.0 * inletKgHr}, "kg/hr");
    splitter.run();

    // Remainder stream should be (near) zero and the fixed stream should take the
    // whole inlet — no negative split factors.
    assertTrue(splitter.getSplitFactor(0) >= -1e-9, "remainder split factor must not be negative");
    assertEquals(0.0, splitter.getSplitFactor(0), 1e-6);
    assertEquals(1.0, splitter.getSplitFactor(1), 1e-6);

    double out0 = splitter.getSplitStream(0).getThermoSystem().getFlowRate("kg/hr");
    double out1 = splitter.getSplitStream(1).getThermoSystem().getFlowRate("kg/hr");
    assertEquals(inletKgHr, out0 + out1, inletKgHr * 1e-4);
    assertEquals(0.0, out0, inletKgHr * 1e-4);
    assertEquals(inletKgHr, out1, inletKgHr * 1e-4);
  }

  @Test
  void testNegativeFixedFlowClampedToZero() {
    // A negative fixed outlet flow (e.g. a faulty sensor reading passed through as a
    // setpoint) must NOT be mistaken for the "-1" remainder marker. Historically any
    // value < -0.1 was treated as remainder, so a negative fixed flow on outlet 0
    // collided with the remainder marker on outlet 1 and silently drove the real
    // remainder outlet (outlet 1) to zero. It must instead be clamped to zero, leaving
    // the remainder outlet to take the whole inlet.
    double inletKgHr = inletStream.getThermoSystem().getFlowRate("kg/hr");

    Splitter splitter = new Splitter("splitter", inletStream, 2);
    // outlet 0: invalid negative fixed flow; outlet 1: remainder ("-1").
    splitter.setFlowRates(new double[] {-3.0 * inletKgHr, -1.0}, "kg/hr");
    splitter.run();

    assertEquals(0.0, splitter.getSplitFactor(0), 1e-6);
    assertEquals(1.0, splitter.getSplitFactor(1), 1e-6);

    double out0 = splitter.getSplitStream(0).getThermoSystem().getFlowRate("kg/hr");
    double out1 = splitter.getSplitStream(1).getThermoSystem().getFlowRate("kg/hr");
    assertEquals(inletKgHr, out0 + out1, inletKgHr * 1e-4);
    assertEquals(0.0, out0, inletKgHr * 1e-4);
    assertEquals(inletKgHr, out1, inletKgHr * 1e-4);
  }

  @Test
  void testRemainderMarkerFirstWithFixedSecond() {
    // The "-1" remainder marker on outlet 0 must still take the flow left over after
    // the fixed flow on outlet 1 (regression guard for the sentinel handling).
    double inletKgHr = inletStream.getThermoSystem().getFlowRate("kg/hr");

    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setFlowRates(new double[] {-1.0, 0.25 * inletKgHr}, "kg/hr");
    splitter.run();

    assertEquals(0.75, splitter.getSplitFactor(0), 1e-4);
    assertEquals(0.25, splitter.getSplitFactor(1), 1e-4);

    double out0 = splitter.getSplitStream(0).getThermoSystem().getFlowRate("kg/hr");
    double out1 = splitter.getSplitStream(1).getThermoSystem().getFlowRate("kg/hr");
    assertEquals(inletKgHr, out0 + out1, inletKgHr * 1e-4);
    assertEquals(0.75 * inletKgHr, out0, inletKgHr * 1e-4);
    assertEquals(0.25 * inletKgHr, out1, inletKgHr * 1e-4);
  }

  @Test
  void testMultipleRemainderOutletsShareLeftoverEqually() {
    // Two outlets marked as remainder ("-1") must share the leftover inlet flow equally
    // rather than the last marker absorbing everything and the others getting zero.
    // Previously missingFlowRate was overwritten per marker, driving every remainder
    // outlet to a zero split factor and breaking mass conservation.
    double inletKgHr = inletStream.getThermoSystem().getFlowRate("kg/hr");

    Splitter splitter = new Splitter("splitter", inletStream, 3);
    // outlet 0: fixed 40% of inlet; outlets 1 and 2: remainder ("-1").
    splitter.setFlowRates(new double[] {0.4 * inletKgHr, -1.0, -1.0}, "kg/hr");
    splitter.run();

    // Leftover 60% is shared equally: 30% each.
    assertEquals(0.4, splitter.getSplitFactor(0), 1e-4);
    assertEquals(0.3, splitter.getSplitFactor(1), 1e-4);
    assertEquals(0.3, splitter.getSplitFactor(2), 1e-4);

    double out0 = splitter.getSplitStream(0).getThermoSystem().getFlowRate("kg/hr");
    double out1 = splitter.getSplitStream(1).getThermoSystem().getFlowRate("kg/hr");
    double out2 = splitter.getSplitStream(2).getThermoSystem().getFlowRate("kg/hr");
    assertEquals(inletKgHr, out0 + out1 + out2, inletKgHr * 1e-4);
    assertEquals(0.4 * inletKgHr, out0, inletKgHr * 1e-4);
    assertEquals(0.3 * inletKgHr, out1, inletKgHr * 1e-4);
    assertEquals(0.3 * inletKgHr, out2, inletKgHr * 1e-4);
  }

  @Test
  void testGetSplitNumber() {
    Splitter splitter = new Splitter("splitter", inletStream, 4);
    assertEquals(4, splitter.getSplitNumber());
  }

  @Test
  void testToJsonNotNull() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.5, 0.5});
    splitter.run();

    String json = splitter.toJson();
    assertNotNull(json);
    assertFalse(json.isEmpty());
  }

  @Test
  void testNeedRecalculation() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.5, 0.5});
    splitter.run();

    // After run with same conditions, should not need recalculation
    assertFalse(splitter.needRecalculation());

    // After changing split factors, should need recalculation
    splitter.setSplitFactors(new double[] {0.7, 0.3});
    assertTrue(splitter.needRecalculation());
  }

  @Test
  void testInProcessSystem() {
    ProcessSystem process = new ProcessSystem();
    process.add(inletStream);

    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.6, 0.4});
    process.add(splitter);

    Stream out0 = new Stream("out0", splitter.getSplitStream(0));
    Stream out1 = new Stream("out1", splitter.getSplitStream(1));
    process.add(out0);
    process.add(out1);

    process.run();

    double totalOut = out0.getThermoSystem().getFlowRate("kg/hr") + out1.getThermoSystem().getFlowRate("kg/hr");
    double inlet = inletStream.getThermoSystem().getFlowRate("kg/hr");
    assertEquals(inlet, totalOut, inlet * 1e-4);
  }

  @Test
  void testValidateSetup() {
    Splitter splitter = new Splitter("splitter", inletStream, 2);
    splitter.setSplitFactors(new double[] {0.5, 0.5});

    neqsim.util.validation.ValidationResult result = splitter.validateSetup();
    assertTrue(result.isValid());
  }

  @Test
  void testValidateSetupNoInletStream() {
    Splitter splitter = new Splitter("no-inlet-splitter");
    neqsim.util.validation.ValidationResult result = splitter.validateSetup();
    assertFalse(result.isValid());
  }
}
