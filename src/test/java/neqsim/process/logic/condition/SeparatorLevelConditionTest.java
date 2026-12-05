package neqsim.process.logic.condition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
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
}
