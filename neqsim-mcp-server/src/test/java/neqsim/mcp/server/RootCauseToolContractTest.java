package neqsim.mcp.server;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.lang.reflect.Method;
import io.quarkiverse.mcp.server.ToolArg;
import org.junit.jupiter.api.Test;

/**
 * Verifies that MCP discovery advertises the root-cause runner's additive input contract.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class RootCauseToolContractTest {

  /** Verifies autonomous mode, reproducibility context, and topology mapping are discoverable. */
  @Test
  void advertisesAutonomousRootCauseInputs() throws NoSuchMethodException {
    Method method = NeqSimTools.class.getMethod("runRootCauseAnalysis", String.class);
    ToolArg argument = method.getParameters()[0].getAnnotation(ToolArg.class);

    assertNotNull(argument);
    String description = argument.description();
    assertTrue(description.contains("AUTO"), description);
    assertTrue(description.contains("diagnosisCase"), description);
    assertTrue(description.contains("tagToEquipment"), description);
    assertTrue(description.contains("windowStartEpochSeconds"), description);
  }
}
