package neqsim.thermo.util.gerg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.StringWriter;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.WriterAppender;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Coverage diagnostics for database additions on reference-EOS systems.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ReferenceFluidMappingTest {
  /** Capture only the coverage category. Repeated additions and flashes should not flood the log. */
  @Test
  void warnOnceAtRegistrationForEachUnsupportedName() {
    Logger logger = (Logger) LogManager.getLogger("neqsim.thermo.util.gerg.ReferenceFluidMapping");
    Level previous = logger.getLevel();
    StringWriter output = new StringWriter();
    WriterAppender capture = WriterAppender.newBuilder().setName("coverage-test").setTarget(output)
        .setLayout(PatternLayout.newBuilder().withPattern("%m%n").build()).build();
    capture.start();
    logger.addAppender(capture);
    try {
      logger.setLevel(Level.WARN);
      SystemGERG2008Eos gas = new SystemGERG2008Eos(300.0, 20.0);
      gas.addComponent("CO2", 0.95);
      gas.addComponent("NO", 0.04);
      assertTrue(output.toString().contains("NO"));
      gas.addComponent("NO", 0.01);
      new ThermodynamicOperations(gas).TPflash();
      gas.initProperties();
      assertEquals(1, output.toString().trim().split("\\R").length);
      gas.addComponent("methanol", 0.01);
      gas.addComponent("SO2", 0.01);
      gas.addComponent("MEA", 0.01);
      gas.addComponent("ammonia", 0.01);
      assertTrue(output.toString().contains("useAmmoniaExtendedModel"));
      assertEquals(5, output.toString().trim().split("\\R").length);

      output.getBuffer().setLength(0);
      SystemGERG2008Eos extended = new SystemGERG2008Eos();
      extended.useAmmoniaExtendedModel();
      extended.addComponent("ammonia", 0.05);
      SystemEOSCGEos cg = new SystemEOSCGEos();
      for (String name : new String[] {"CO2", "N2", "argon", "SO2", "ammonia", "MEA"}) {
        cg.addComponent(name, 0.1);
      }
      assertEquals("", output.toString());
      cg.addComponent("NO", 0.05);
      cg.addComponent("methanol", 0.05, 0);
      assertTrue(output.toString().contains("EOS-CG"));
      assertEquals(2, output.toString().trim().split("\\R").length);
    } finally {
      logger.removeAppender(capture);
      logger.setLevel(previous);
      capture.stop();
    }
  }
}
