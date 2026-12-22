package neqsim.process.logic.condition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemSrkEos;

/** Tests measured separator-level procedure conditions. */
class SeparatorLevelConditionTest {
  private static Separator separatorAtLevel(double level) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 5.0);
    fluid.addComponent("methane", 1.0);
    Stream feed = new Stream("feed", fluid);
    Separator separator = new Separator("V-TEST", feed);
    separator.setOrientation("horizontal");
    separator.setInternalDiameter(2.0);
    separator.setSeparatorLength(4.0);
    separator.setLiquidLevel(level);
    return separator;
  }

  @Test
  void evaluatesMeasuredFractionAndReportsUnits() {
    Separator separator = separatorAtLevel(0.25);

    SeparatorLevelCondition high = new SeparatorLevelCondition(separator, 0.20, ">=");
    SeparatorLevelCondition low = new SeparatorLevelCondition(separator, 0.30, ">=");
    SeparatorLevelCondition equal = new SeparatorLevelCondition(separator, 0.253, "==", 0.005);
    SeparatorLevelCondition different = new SeparatorLevelCondition(separator, 0.253, "!=", 0.001);

    assertTrue(high.evaluate());
    assertFalse(low.evaluate());
    assertTrue(equal.evaluate());
    assertTrue(different.evaluate());
    assertSame(separator, high.getTargetEquipment());
    assertEquals("0.250 fraction", high.getCurrentValue());
    assertEquals(">= 0.200 fraction", high.getExpectedValue());
    assertEquals("Separator liquid level >= 0.200 fraction", high.getDescription());

    separator.setLiquidLevel(0.15);
    assertFalse(high.evaluate());
    assertEquals("0.150 fraction", high.getCurrentValue());
  }

  @Test
  void validatesPolicyInputs() {
    Separator separator = separatorAtLevel(0.10);
    assertThrows(IllegalArgumentException.class, () -> new SeparatorLevelCondition(null, 0.1, ">="));
    assertThrows(IllegalArgumentException.class, () -> new SeparatorLevelCondition(separator, -0.1, ">="));
    assertThrows(IllegalArgumentException.class, () -> new SeparatorLevelCondition(separator, 1.1, ">="));
    assertThrows(IllegalArgumentException.class, () -> new SeparatorLevelCondition(separator, 0.1, "~"));
    assertThrows(IllegalArgumentException.class, () -> new SeparatorLevelCondition(separator, 0.1, ">=", -1.0));
  }

  /** Verifies logic condition diagnostics emit decimal points regardless of the JVM default locale. */
  @Test
  @ResourceLock(Resources.LOCALE)
  void conditionDiagnosticsUseDecimalPointInCommaDecimalLocale() {
    Locale previous = Locale.getDefault(Locale.Category.FORMAT);
    Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("nb-NO"));
    try {
      Separator separator = separatorAtLevel(0.25);
      SeparatorLevelCondition level = new SeparatorLevelCondition(separator, 0.20, ">=");
      assertEquals("0.250 fraction", level.getCurrentValue());
      assertEquals(">= 0.200 fraction", level.getExpectedValue());
      assertEquals("Separator liquid level >= 0.200 fraction", level.getDescription());

      TimerCondition timer = new TimerCondition(12.5);
      timer.start();
      timer.update(3.5);
      assertEquals("Wait 12.5 seconds", timer.getDescription());
      assertEquals("3.5 s", timer.getCurrentValue());
      assertEquals("12.5 s", timer.getExpectedValue());

      SystemSrkEos fluid = new SystemSrkEos(298.15, 15.5);
      fluid.addComponent("methane", 1.0);
      Stream stream = new Stream("S-1", fluid);
      stream.setTemperature(25.5, "C");
      stream.setPressure(15.5, "bara");
      PressureCondition pressure = new PressureCondition(stream, 10.5, ">=");
      assertEquals("15.5 bara", pressure.getCurrentValue());
      assertEquals(">= 10.5 bara", pressure.getExpectedValue());

      TemperatureCondition temperature = new TemperatureCondition(stream, 20.5, ">=");
      assertEquals("25.5°C", temperature.getCurrentValue());
      assertEquals(">= 20.5°C", temperature.getExpectedValue());

      ThrottlingValve valve = new ThrottlingValve("XV-1", stream);
      valve.setPercentValveOpening(45.5);
      ValvePositionCondition position = new ValvePositionCondition(valve, ">=", 40.5);
      assertEquals("45.5%", position.getCurrentValue());
      assertEquals(">= 40.5%", position.getExpectedValue());
    } finally {
      Locale.setDefault(Locale.Category.FORMAT, previous);
    }
  }
}
