package neqsim.process.equipment.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.tracer.AqueousTracerProcessSupport;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.tracer.AqueousTracerBalance;

/** Executes the complete native example in docs/process/aqueous_tracer_transport.md. */
class AqueousTracerDocumentationTest extends neqsim.NeqSimTest {
  @Test
  void documentedNativeCrudeWorkflowHasIndependentlyMeasuredProducts() {
    SystemInterface fluid = new SystemSrkCPAstatoil(333.15, 5.0);
    fluid.addComponent("methane", 100.0, "kg/hr");
    fluid.addComponent("n-heptane", 3000.0, "kg/hr");
    fluid.addComponent("nC10", 7000.0, "kg/hr");
    fluid.addComponent("water", 500.0, "kg/hr");
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("crude feed", fluid);
    feed.setAqueousTracer("salt", 8.0, "kg/hr", "illustrative inlet laboratory result");
    feed.run();
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", feed);
    separator.setEntrainment(0.02, "mass", "feed", "aqueous", "oil");
    ProcessSystem process = new ProcessSystem("native salt study");
    process.add(feed);
    process.add(separator);
    AqueousTracerProcessSupport.requireSupported(process);
    process.run();
    AqueousTracerReport crude = separator.getOilOutStream().getAqueousTracerReport(288.15, 101325.0);
    AqueousTracerBalance balance = separator.getAqueousTracerBalance();
    double oilSaltKgPerHour = separator.getOilOutStream().getAqueousTracer("salt", "kg/hr");
    Double oilPtb = crude.getPtb("salt");
    double saltResidualKgPerSecond = balance.getTracerResidualKg("salt");
    assertEquals(0.16, oilSaltKgPerHour, 1e-12);
    assertEquals(0.0, separator.getGasOutStream().getAqueousTracer("salt", "kg/hr"));
    assertEquals(7.84, separator.getWaterOutStream().getAqueousTracer("salt", "kg/hr"), 1e-12);
    assertNotNull(oilPtb);
    assertEquals(0.0, saltResidualKgPerSecond, 1e-15);
    assertEquals(0.0, balance.getWaterResidualKg(), 1e-10);
  }
}
