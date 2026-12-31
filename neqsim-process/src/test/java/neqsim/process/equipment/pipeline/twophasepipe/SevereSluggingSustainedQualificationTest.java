package neqsim.process.equipment.pipeline.twophasepipe;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Standalone reproduction of the public Tengesdal Test 3 pressure and liquid-production gates.
 *
 * @author NeqSim
 * @version 1.0
 */
@Tag("slow")
@EnabledIfSystemProperty(named = "neqsim.tengesdal.sustained", matches = "true")
class SevereSluggingSustainedQualificationTest {
  /** Run the full interval without executing the independent short characterization ensemble first. */
  @Test
  void sustainsThePublicLimitCycleForSixHundredSeconds() {
    SevereSluggingExperimentalBenchmarkTest.qualifySixHundredSeconds(false);
  }

  /** Apply the same physical gates with the bend and the outlet pressure at their physical faces. */
  @Test
  void sustainsThePublicLimitCycleWithFaceTerrain() {
    SevereSluggingExperimentalBenchmarkTest.qualifySixHundredSeconds(true);
  }
}
