package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Oil retention time of a sized separator must follow its length.
 *
 * @author neqsim
 * @version 1.0
 */
class SeparatorLengthRetentionTest {
  /**
   * Doubles the length of an auto-sized separator, then restores it.
   */
  @Test
  void retentionTimeFollowsSeparatorLength() {
    SystemInterface fluid = new SystemSrkEos(303.15, 20.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("n-heptane", 0.1);
    fluid.addComponent("nC10", 0.1);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    Separator separator = new Separator("separator", feed);
    separator.run();
    separator.autoSize(1.2);
    separator.run();

    double length = separator.getSeparatorLength();
    double retention = separator.calcOilRetentionTime();
    assertTrue(retention > 0.0 && !Double.isInfinite(retention));

    separator.setSeparatorLength(2.0 * length);
    separator.run();
    assertTrue(separator.calcOilRetentionTime() > 1.8 * retention);

    separator.setSeparatorLength(length);
    separator.run();
    assertEquals(retention, separator.calcOilRetentionTime(), 1e-6 * retention);
  }
}
