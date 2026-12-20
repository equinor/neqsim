package neqsim.process.util.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Executes the public example in docs/process/component_fate_report.md.
 *
 * @author NeqSim
 * @version 1.0
 */
class ComponentFateReportDocumentationTest extends neqsim.NeqSimTest {
  /** Executes the exact construction and reporting sequence in the guide. */
  @Test
  void guideExampleClosesTheIndependentWaterBalance() {
    SystemInterface fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 10.0);
    fluid.addComponent("nC10", 5.0);
    fluid.addComponent("water", 20.0);
    fluid.addComponent("methanol", 0.001);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("wet feed", fluid);
    feed.run();

    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", feed);
    separator.setEntrainment(0.02, "mass", "product", "aqueous", "oil");
    ProcessSystem process = new ProcessSystem();
    process.add(separator);
    process.run();

    ComponentFateReport report = ComponentFateReport.forProcess(process, "water");
    double inflow = report.getTotalInletKgPerHour();
    double outflow = report.getTotalOutletKgPerHour();
    double residual = report.getClosureErrorKgPerHour();
    boolean withinTolerance = report.isWithinTolerance(1.0e-8, 1.0e-7);
    String json = report.toJson();

    assertEquals(20.0 * fluid.getComponent("water").getMolarMass() * 3600.0, inflow, 1.0e-8);
    assertEquals(inflow, outflow, 1.0e-5);
    assertEquals(inflow - outflow, residual);
    assertTrue(withinTolerance);
    assertTrue(json.contains("phaseClosureErrorKgPerHour"));
    assertTrue(json.contains("closureErrorKgPerHour"));
  }
}
