package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Checks the choice of the next trial temperature inside a bracket of the hydrate boundary.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class HydrateTemperatureSearchTest {
  /** A secant step inside the bracket is kept even when it lies close to one end. */
  @Test
  void keepsSecantStepInsideBracket() {
    assertEquals(270.01,
        HydrateFormationTemperatureFlash.nextBracketedTemperature(270.01, 270.0, 1.0e-3, 280.0, -1.0, false), 0.0);
  }

  /** The bracket is halved when the residual did not halve. */
  @Test
  void halvesBracketOnSlowProgress() {
    assertEquals(275.0,
        HydrateFormationTemperatureFlash.nextBracketedTemperature(270.01, 270.0, 1.0e-3, 280.0, -1.0, true), 0.0);
  }

  /** A step outside the bracket, or one that is not a number, is replaced by a temperature inside it. */
  @Test
  void replacesStepOutsideBracket() {
    assertEquals(272.5,
        HydrateFormationTemperatureFlash.nextBracketedTemperature(290.0, 270.0, 1.0, 280.0, -3.0, false), 1.0e-9);
    double next = HydrateFormationTemperatureFlash.nextBracketedTemperature(Double.NaN, 270.0, 1.0, 280.0, -3.0, false);
    assertTrue(next > 270.0 && next < 280.0);
  }
}
