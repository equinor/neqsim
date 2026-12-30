package neqsim.process.mechanicaldesign.adsorber;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import neqsim.process.equipment.adsorber.SimpleAdsorber;
import neqsim.process.equipment.separator.Separator;
import org.junit.jupiter.api.Test;

/**
 * Checks the legacy separator and current adsorber setDesign behavior.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class AdsorberMechanicalDesignCompatibilityTest {
  /** Applies explicitly configured dimensions to a legacy separator binding. */
  @Test
  void appliesLegacySeparatorDimensions() {
    Separator separator = new Separator("separator");
    AdsorberMechanicalDesign design = new AdsorberMechanicalDesign(separator);
    design.setInnerDiameter(2.5);
    design.setTantanLength(8.0);

    design.setDesign();

    assertEquals(2.5, separator.getInternalDiameter(), 0.0);
    assertEquals(8.0, separator.getSeparatorLength(), 0.0);
  }

  /** Retains the inherited specification path for a supported adsorption unit. */
  @Test
  void keepsSupportedAdsorberPath() {
    AdsorberMechanicalDesign design = new AdsorberMechanicalDesign(new SimpleAdsorber("adsorber"));
    assertDoesNotThrow(design::setDesign);
  }
}
