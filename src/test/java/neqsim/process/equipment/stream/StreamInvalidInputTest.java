package neqsim.process.equipment.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.util.SetPoint;
import neqsim.process.measurementdevice.InstrumentTagRole;
import neqsim.process.measurementdevice.VolumeFlowTransmitter;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that a stream refuses impossible rates, pressures and temperatures (NeqSim-Colab issue 953).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class StreamInvalidInputTest {
  /**
   * Builds a solved gas stream of 1000 kg/hr.
   *
   * @param name stream name
   * @return solved stream
   */
  private static Stream gas(String name) {
    SystemInterface fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(1000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * The message names the stream and the value, and the stream keeps the rate that it had.
   *
   * @param unit unit of the refused rate
   */
  @ParameterizedTest
  @ValueSource(strings = {"kg/sec", "kg/min", "kg/hr", "kg/day", "mole/sec", "kmol/hr", "Sm3/day", "MSm3/day",
      "idSm3/hr", "m3/hr", "Am3/hr", "gallons/min"})
  void negativeRateIsRefusedInEveryUnit(String unit) {
    Stream stream = gas("export feed");
    IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
        () -> stream.setFlowRate(-1.0, unit));
    assertTrue(refused.getMessage().contains("'export feed'"), refused.getMessage());
    assertTrue(refused.getMessage().contains("-1.0 " + unit), refused.getMessage());
    assertEquals(1000.0, stream.getFlowRate("kg/hr"), 1.0e-9);
  }

  /**
   * A rate that is not a number gave an error in the flash, which did not name the input.
   *
   * @param rate refused rate
   */
  @ParameterizedTest
  @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
  void rateMustBeFinite(double rate) {
    assertThrows(IllegalArgumentException.class, () -> gas("feed").setFlowRate(rate, "kg/hr"));
  }

  /** A closed stream is allowed, also when the sign of the zero is negative. */
  @Test
  void zeroRateIsAllowed() {
    Stream stream = gas("feed");
    stream.setFlowRate(0.0, "kg/hr");
    assertEquals(0.0, stream.getFlowRate("kg/hr"), 0.0);
    stream.setFlowRate(1000.0, "kg/hr");
    stream.setFlowRate(-0.0, "kg/hr");
    assertEquals(0.0, stream.getFlowRate("kg/hr"), 0.0);
  }

  /** The gauge pressure is negative in a vacuum system. Only the absolute pressure has to be positive. */
  @Test
  void negativeAbsolutePressureIsRefused() {
    Stream stream = gas("vacuum");
    assertThrows(IllegalArgumentException.class, () -> stream.setPressure(-5.0, "bara"));
    assertThrows(IllegalArgumentException.class, () -> stream.setPressure(-5.0));
    assertThrows(IllegalArgumentException.class, () -> stream.setPressure(-1.5, "barg"));
    assertEquals(20.0, stream.getPressure("bara"), 1.0e-12);
    stream.setPressure(-0.5, "barg");
    assertEquals(0.51325, stream.getPressure("bara"), 1.0e-9);
  }

  /**
   * Invalid absolute temperatures are rejected before mutating the fluid, regardless of input units.
   *
   * @param temperature invalid temperature
   * @param unit temperature unit
   */
  @ParameterizedTest
  @CsvSource({"-5.0, K", "0.0, K", "-274.0, C", "-460.0, F", "-1.0, R", "NaN, K", "Infinity, K"})
  void invalidTemperatureNamesTheStreamAndLeavesFluidUnchanged(double temperature, String unit) {
    Stream stream = gas("cold feed");
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> stream.setTemperature(temperature, unit));
    assertTrue(error.getMessage().contains("'cold feed'"), error.getMessage());
    assertTrue(error.getMessage().contains(temperature + " " + unit), error.getMessage());
    assertEquals(298.15, stream.getTemperature("K"), 1.0e-12);
    stream.setTemperature(-5.0, "C");
    assertEquals(268.15, stream.getTemperature("K"), 1.0e-12);
  }

  /** A linked flow can go below zero while a recycle converges. The target is then closed and the run goes on. */
  @Test
  void setPointClosesTheTargetInsteadOfStoppingTheRun() {
    Stream source = gas("source");
    Stream target = gas("target");
    SetPoint link = new SetPoint("link");
    link.setSourceVariable(source);
    link.setTargetVariable(target, "massFlow");
    link.setOffset(-400.0);
    link.run();
    assertEquals(600.0, target.getFlowRate("kg/hr"), 1.0e-6);
    link.setOffset(-1500.0);
    link.run();
    assertEquals(0.0, target.getFlowRate("kg/hr"), 0.0);
  }

  /** A real transmitter can show a small negative rate when the line is closed. */
  @Test
  void transmitterBelowZeroGivesNoFlow() {
    Stream stream = gas("metered");
    VolumeFlowTransmitter transmitter = new VolumeFlowTransmitter("FT-1", stream);
    transmitter.setUnit("kg/hr");
    transmitter.setTagRole(InstrumentTagRole.INPUT);
    transmitter.setFieldValue(-0.4);
    transmitter.applyFieldValue();
    assertEquals(0.0, stream.getFlowRate("kg/hr"), 0.0);
  }
}
