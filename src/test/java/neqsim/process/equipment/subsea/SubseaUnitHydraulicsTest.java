package neqsim.process.equipment.subsea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Pressure in the subsea units (NeqSim-Colab issue 677). The hand values are a stepwise calculation with CoolProp
 * density and viscosity.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SubseaUnitHydraulicsTest {
  /**
   * Makes a stream of 100 t/h.
   *
   * @param oil true for light oil, false for methane
   * @param pressure pressure in bara
   * @param temperature temperature in C
   * @return stream that has been run
   */
  private static Stream feed(boolean oil, double pressure, double temperature) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperature, pressure);
    if (oil) {
      String[] names = {"methane", "ethane", "propane", "n-heptane", "nC10"};
      double[] fractions = {0.3, 0.05, 0.05, 0.2, 0.4};
      for (int i = 0; i < names.length; i++) {
        fluid.addComponent(names[i], fractions[i]);
      }
    } else {
      fluid.addComponent("methane", 1.0);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(100000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Calculates the same pipe with Beggs and Brill.
   *
   * @param stream inlet
   * @param length length in m
   * @param diameter inside diameter in m
   * @param rise rise in m
   * @return outlet pressure in bara
   */
  private static double beggsAndBrills(Stream stream, double length, double diameter, double rise) {
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("reference", stream);
    pipe.setLength(length);
    pipe.setDiameter(diameter);
    pipe.setElevation(rise);
    pipe.setPipeWallRoughness(1.0e-5);
    pipe.setNumberOfIncrements(50);
    pipe.run();
    return pipe.getOutletStream().getPressure("bara");
  }

  /**
   * Runs a unit.
   *
   * @param unit subsea unit
   * @return outlet pressure in bara
   */
  private static double outlet(TwoPortEquipment unit) {
    unit.run();
    return unit.getOutletStream().getPressure("bara");
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void wellIncludesGravity(boolean oil) {
    Stream stream = feed(oil, 250.0, 90.0);
    double expected = beggsAndBrills(stream, 2500.0, 0.15, 2500.0);
    // 200.6 bara by hand for methane, and 94.1 bara for the oil with Beggs and Brill in the issue.
    assertEquals(oil ? 94.1 : 200.6, expected, 1.0);
    for (int way = 0; way < 3; way++) {
      SubseaWell well = new SubseaWell("well", stream);
      well.setLength(2500.0);
      well.setDiameter(0.15);
      if (way == 1) {
        well.setHeight(2500.0);
      } else if (way == 2) {
        well.setTrueVerticalDepth(2500.0);
      }
      assertEquals(expected, outlet(well), 0.02 * expected);
      assertEquals(2500.0, well.getHeight(), 0.0);
    }
    SubseaWell injector = new SubseaWell("injector", stream);
    injector.setWellType(SubseaWell.WellType.GAS_INJECTOR);
    injector.setLength(2500.0);
    injector.setDiameter(0.15);
    assertTrue(outlet(injector) > 250.0);
  }

  @ParameterizedTest
  @CsvSource({"2000, 72.2", "5000, 58.4", "10000, 18.2"})
  void gasFlowlineUsesTheLocalDensity(double length, double hand) {
    SimpleFlowLine line = new SimpleFlowLine("line", feed(false, 80.0, 50.0));
    line.setLength(length);
    line.setDiameter(0.2032);
    // Close to the end of the pressure the outlet is sensitive, so the tolerance is on the pressure drop.
    assertEquals(hand, outlet(line), 0.03 * (80.0 - hand));
  }

  @Test
  void flowlineUsesItsHeightAndStopsWithoutPressure() {
    Stream oil = feed(true, 100.0, 50.0);
    double[] rises = {0.0, 300.0};
    for (double rise : rises) {
      SimpleFlowLine line = new SimpleFlowLine("line", oil);
      line.setLength(5000.0);
      line.setDiameter(0.2032);
      line.setHeight(rise);
      double expected = beggsAndBrills(oil, 5000.0, 0.2032, rise);
      assertEquals(expected, outlet(line), 0.02 * expected);
    }
    SimpleFlowLine tooLong = new SimpleFlowLine("long", feed(false, 80.0, 50.0));
    tooLong.setLength(15000.0);
    tooLong.setDiameter(0.2032);
    assertTrue(assertThrows(RuntimeException.class, () -> tooLong.run()).getMessage().contains("pressure runs out"));
  }

  @Test
  void tooSmallFlexiblePipeAndJumperStop() {
    Stream gas = feed(false, 80.0, 50.0);
    FlexiblePipe pipe = new FlexiblePipe("flex", gas);
    pipe.setLength(5000.0);
    pipe.setInnerDiameterInches(4.0);
    assertTrue(assertThrows(IllegalStateException.class, () -> pipe.run()).getMessage().contains("flex"));
    SubseaJumper jumper = new SubseaJumper("jumper", gas);
    jumper.setLength(5000.0);
    jumper.setNominalBoreInches(3.0);
    assertTrue(assertThrows(IllegalStateException.class, () -> jumper.run()).getMessage().contains("jumper"));
    jumper.setLength(50.0);
    jumper.setNominalBoreInches(8.0);
    double pressure = outlet(jumper);
    assertTrue(pressure > 79.0 && pressure < 80.0, "pressure " + pressure);
  }

  @Test
  void closedPlemBranchHasNoFlow() {
    PLEM plem = new PLEM("plem");
    Stream first = feed(false, 80.0, 50.0);
    Stream second = feed(false, 80.0, 50.0);
    second.setFlowRate(50000.0, "kg/hr");
    second.run();
    plem.addInletStream(first);
    plem.addInletStream(second);
    neqsim.process.equipment.stream.StreamInterface out = plem.getOutletStream();
    plem.run();
    assertEquals(150000.0, out.getFlowRate("kg/hr"), 1.0);
    plem.closeBranch(1);
    plem.run();
    assertEquals(100000.0, out.getFlowRate("kg/hr"), 1.0);
    assertEquals(79.7, out.getPressure("bara"), 1.0e-6);
    plem.openBranch(1);
    plem.run();
    assertEquals(150000.0, out.getFlowRate("kg/hr"), 1.0);
    plem.closeBranch(0);
    plem.closeBranch(1);
    assertTrue(assertThrows(IllegalStateException.class, () -> plem.run()).getMessage().contains("closed"));
  }
}
