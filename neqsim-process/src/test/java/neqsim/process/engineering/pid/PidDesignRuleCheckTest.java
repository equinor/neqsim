package neqsim.process.engineering.pid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/** Tests the design rule screening on a small synthetic case. */
class PidDesignRuleCheckTest {
  /** A bare vessel fails relief and two valves in series are reported as a blocked-in segment. */
  @Test
  void reportsMissingReliefAndBlockedInSegment() {
    SystemSrkEos fluid = new SystemSrkEos(288.15, 20.0);
    fluid.addComponent("methane", 0.8);
    fluid.addComponent("n-heptane", 0.2);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("FEED", fluid);
    Separator vessel = new Separator("V-1", feed);
    ThrottlingValve first = new ThrottlingValve("LV-1", vessel.getLiquidOutStream());
    first.setOutletPressure(10.0);
    ThrottlingValve second = new ThrottlingValve("XV-1", first.getOutletStream());
    second.setOutletPressure(9.0);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(vessel);
    process.add(first);
    process.add(second);
    process.run();
    PidDesignModel model = new PidDesignModel("P-1", "TEST");

    List<Map<String, String>> results = PidDesignRuleCheck.run(process, model);

    assertEquals("FAIL", result(results, "PID-VESSEL-RELIEF"));
    assertEquals("FAIL", result(results, "PID-BLOCKED-IN"));
    assertEquals("NOT_EVALUATED", result(results, "PID-SPEC-BREAK"));
    for (Map<String, String> entry : results) {
      assertTrue(entry.get("source").contains("no licensed standard"));
    }
  }

  /**
   * Returns the outcome of a rule.
   *
   * @param results results
   * @param rule rule id
   * @return outcome, or an empty string
   */
  private static String result(List<Map<String, String>> results, String rule) {
    for (Map<String, String> entry : results) {
      if (rule.equals(entry.get("rule"))) {
        return entry.get("result");
      }
    }
    return "";
  }
}
