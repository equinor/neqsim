package neqsim.process.mechanicaldesign.heatexchanger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.heatexchanger.MultiEffectEvaporator;

/**
 * Hand calculations and invalid-basis checks for multi-effect thermal sizing.
 *
 * @author NeqSim team
 * @version 1.0
 */
class EvaporatorMechanicalDesignTest {
  /** Verifies each thermal surface and its public mechanical-design and report paths. */
  @Test
  public void evaporatorSizesEachEffectAndInvalidatesAnIncompatibleBasis() {
    MultiEffectEvaporator evap = new MultiEffectEvaporator("Three-effect concentrator");
    evap.setOverallHeatTransferCoefficient(2000.0);
    double[] duties = {700.0, 600.0, 500.0};
    double[] approaches = {14.0, 10.0, 5.0};
    Assertions.assertTrue(Double.isNaN(evap.getTotalHeatTransferArea()));
    Assertions.assertThrows(IllegalStateException.class, () -> evap.getMechanicalDesign().calcDesign());
    Assertions.assertEquals(105.0, evap.sizeForEffectDuties(duties, approaches), 1e-12);
    duties[0] = 0.0;
    approaches[2] = 0.0;
    Assertions.assertArrayEquals(new double[] {25.0, 30.0, 50.0}, evap.getEffectHeatTransferAreas(), 1e-12);
    evap.getMechanicalDesign().calcDesign();
    Assertions.assertEquals(105.0, evap.getMechanicalDesign().getHeatTransferArea(), 1e-12);
    Assertions.assertTrue(evap.toJson().contains("requiredEffectAreas_m2"));
    Assertions.assertThrows(IllegalArgumentException.class, () -> evap.sizeForEffectDuties(duties, approaches));
    Assertions.assertThrows(IllegalArgumentException.class, () -> evap.setOverallHeatTransferCoefficient(Double.NaN));
    evap.setOverallHeatTransferCoefficient(1000.0);
    Assertions.assertEquals(210.0, evap.getTotalHeatTransferArea(), 1e-12);
    evap.setNumberOfEffects(2);
    Assertions.assertTrue(Double.isNaN(evap.getMechanicalDesign().getHeatTransferArea()));
    Assertions.assertFalse(evap.toJson().contains("requiredEffectAreas_m2"));
  }
}
