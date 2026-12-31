package neqsim.process.engineering.pid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.engineering.EngineeringProject;
import neqsim.process.engineering.NorsokOffshoreEngineeringBuilder;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/** Tests line sizing when separators keep the same default stream names. */
class PidLineNamesTest extends NeqSimTest {
  /** A shared default name gives a hold instead of an exception, and explicit renaming gives every line a size. */
  @Test
  void sizesLinesAfterDuplicateDefaultNamesAreMadeUnique() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 40.0);
    fluid.addComponent("methane", 0.85);
    fluid.addComponent("n-heptane", 0.15);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("FEED", fluid);
    feed.setFlowRate(20000.0, "kg/hr");
    Separator first = new Separator("V-1", feed);
    ThrottlingValve valve = new ThrottlingValve("PV-1", first.getGasOutStream());
    valve.setOutletPressure(30.0);
    Separator second = new Separator("V-2", valve.getOutletStream());
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(first);
    process.add(valve);
    process.add(second);
    process.run();
    String shared = first.getGasOutStream().getName();
    assertEquals(shared, second.getGasOutStream().getName());
    EngineeringProject project = NorsokOffshoreEngineeringBuilder.from("Names", process, "2.0.1").projectId("NAMES")
        .registerProposedInstruments(false).build().setPidSizingSchedule("40");

    PidSizing held = new PidSizing(project);
    assertTrue(held.getLineHolds().containsKey(shared));
    assertTrue(held.nominal(shared).isEmpty());

    Map<String, String> changed = PidLineNames.assignUniqueNames(process);
    assertEquals(shared, changed.get("V-1 " + shared));
    assertEquals("V-2 " + shared, second.getGasOutStream().getName());
    assertEquals("FEED", feed.getName());
    assertTrue(PidLineNames.assignUniqueNames(process).isEmpty());
    process.run();
    PidSizing sized = new PidSizing(project);
    assertTrue(sized.getLineHolds().isEmpty());
    assertFalse(sized.nominal("V-1 " + shared).isEmpty());
  }
}
