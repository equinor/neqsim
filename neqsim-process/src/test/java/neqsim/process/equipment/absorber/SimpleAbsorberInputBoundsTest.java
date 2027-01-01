package neqsim.process.equipment.absorber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests the common absorber input contract without changing the Kremser calculation. */
@SuppressWarnings("deprecation")
class SimpleAbsorberInputBoundsTest {
  @Test
  void physicalStageCountIsPositiveAndDoesNotSetTheoreticalStageCount() {
    for (SimpleAbsorber absorber : absorbers()) {
      absorber.setNumberOfTheoreticalStages(3.5);
      absorber.setNumberOfStages(4);
      assertEquals(4, absorber.getNumberOfStages());
      assertEquals(3.5, absorber.getNumberOfTheoreticalStages());
      for (int invalid : new int[] {0, -2}) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> absorber.setNumberOfStages(invalid));
        assertTrue(error.getMessage().contains("at least 1"));
        assertTrue(error.getMessage().endsWith(Integer.toString(invalid)));
        assertEquals(4, absorber.getNumberOfStages());
      }
    }
  }

  @Test
  void rejectsImpossibleEfficienciesWithoutReplacingAcceptedValues() {
    for (SimpleAbsorber absorber : absorbers()) {
      absorber.setStageEfficiency(0.8);
      absorber.setEfficiency(1.0);
      for (double invalid : new double[] {0.0, -1.0, 50.0, Double.NaN, Double.POSITIVE_INFINITY}) {
        IllegalArgumentException stage = assertThrows(IllegalArgumentException.class,
            () -> absorber.setStageEfficiency(invalid));
        IllegalArgumentException separator = assertThrows(IllegalArgumentException.class,
            () -> absorber.setEfficiency(invalid));
        assertTrue(stage.getMessage().contains("Stage efficiency"));
        assertTrue(separator.getMessage().contains("Separator efficiency"));
        assertTrue(stage.getMessage().endsWith(Double.toString(invalid)));
        assertTrue(separator.getMessage().endsWith(Double.toString(invalid)));
        assertEquals(0.8, absorber.getStageEfficiency());
        assertEquals(1.0, absorber.getEfficiency());
      }
    }
  }

  @Test
  void tegStillComputesEffectiveStagesFromTheExplicitInputs() {
    SimpleTEGAbsorber absorber = new SimpleTEGAbsorber("TEG");
    absorber.setNumberOfStages(4);
    absorber.setStageEfficiency(0.8);
    assertEquals(3.2, absorber.calcNumberOfTheoreticalStages());
  }

  private static List<SimpleAbsorber> absorbers() {
    return List.of(new SimpleAbsorber("generic"), new SimpleTEGAbsorber("TEG"), new SimpleAmineAbsorber("amine"));
  }
}
