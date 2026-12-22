package neqsim.process.equipment.absorber;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class SimpleAbsorberTest extends neqsim.NeqSimTest {
  @Test
  void testRunDiagnosticsAreExplicitBeforeCalculation() {
    SimpleAbsorber absorber = new SimpleAbsorber("diagnostic absorber");

    assertFalse(absorber.isLastRunConverged());
    assertEquals(0, absorber.getLastIterationCount());
    assertTrue(Double.isNaN(absorber.getLastConvergenceError()));
    assertEquals("NOT_RUN", absorber.getLastRunExitReason());
  }

  @Test
  void testSetNameBeforeStreamsAreInitialized() {
    SimpleTEGAbsorber absorber = new SimpleTEGAbsorber("TEG absorber");

    assertDoesNotThrow(() -> absorber.setName("renamed absorber"));
    assertEquals("renamed absorber", absorber.getName());
  }
}
