package neqsim.thermo.characterization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests of the PC-SAFT pseudo-component for large and complex molecules.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PCSAFTPseudoComponentTest {
  /**
   * Reads the PC-SAFT parameters of a database component.
   *
   * @param name database component name
   * @return component of a PC-SAFT fluid
   */
  private static ComponentInterface databaseComponent(String name) {
    SystemInterface fluid = new SystemPCSAFT(298.15, 1.01325);
    fluid.addComponent(name, 1.0);
    return fluid.getPhase(0).getComponent(name);
  }

  /**
   * The saturates correlation reproduces the published pure-component parameters of n-heptane.
   */
  @Test
  public void saturatesCorrelationMatchesNHeptaneParameters() {
    ComponentInterface heptane = databaseComponent("n-heptane");
    PCSAFTPseudoComponent saturate = PCSAFTPseudoComponent.saturates("C7sat", heptane.getMolarMass() * 1000.0);
    assertEquals(heptane.getmSAFTi(), saturate.getSegmentNumber(), 0.03 * heptane.getmSAFTi());
    assertEquals(heptane.getSigmaSAFTi() * 1.0e10, saturate.getSegmentDiameterAngstrom(), 0.03 * 3.8);
    assertEquals(heptane.getEpsikSAFT(), saturate.getSegmentEnergyK(), 0.03 * heptane.getEpsikSAFT());
  }

  /**
   * The aromatics correlation at zero aromaticity reproduces the published pure-component parameters of toluene.
   */
  @Test
  public void aromaticsCorrelationMatchesTolueneParameters() {
    ComponentInterface toluene = databaseComponent("toluene");
    PCSAFTPseudoComponent aromatic = PCSAFTPseudoComponent.aromaticsResins("C7aro", toluene.getMolarMass() * 1000.0,
        0.0);
    assertEquals(toluene.getmSAFTi(), aromatic.getSegmentNumber(), 0.03 * toluene.getmSAFTi());
    assertEquals(toluene.getSigmaSAFTi() * 1.0e10, aromatic.getSegmentDiameterAngstrom(), 0.03 * 3.7);
    assertEquals(toluene.getEpsikSAFT(), aromatic.getSegmentEnergyK(), 0.03 * toluene.getEpsikSAFT());
  }

  /**
   * Higher aromaticity gives fewer, more strongly attracting segments at the same molar mass.
   */
  @Test
  public void aromaticityShiftsParametersTowardsPolynuclearAromatics() {
    PCSAFTPseudoComponent low = PCSAFTPseudoComponent.aromaticsResins("AR", 400.0, 0.0);
    PCSAFTPseudoComponent high = PCSAFTPseudoComponent.aromaticsResins("AR", 400.0, 1.0);
    assertTrue(high.getSegmentNumber() < low.getSegmentNumber());
    assertTrue(high.getSegmentEnergyK() > low.getSegmentEnergyK());
    assertThrows(IllegalArgumentException.class, () -> PCSAFTPseudoComponent.aromaticsResins("AR", 400.0, 1.2));
  }

  /**
   * The polymer convention gives a segment number proportional to the molar mass.
   */
  @Test
  public void polymerSegmentNumberScalesWithMolarMass() {
    PCSAFTPseudoComponent polymer = PCSAFTPseudoComponent.polymer("PS", 20000.0, 0.0190, 4.1071, 267.0, "test values");
    assertEquals(380.0, polymer.getSegmentNumber(), 1.0e-9);
    assertEquals("PS_PC", polymer.getComponentName());
  }

  /**
   * User-stated parameters need a stated source and physical values.
   */
  @Test
  public void statedParametersNeedSourceAndPositiveValues() {
    assertThrows(IllegalArgumentException.class, () -> PCSAFTPseudoComponent.of("Asph", 1700.0, 33.0, 4.2, 400.0, " "));
    assertThrows(IllegalArgumentException.class,
        () -> PCSAFTPseudoComponent.of("Asph", 1700.0, -1.0, 4.2, 400.0, "fit"));
  }

  /**
   * The placeholder critical properties are close to the real values for a molecule that has them.
   */
  @Test
  public void placeholderCriticalPropertiesAreReasonableForNHeptane() {
    PCSAFTPseudoComponent heptaneLike = PCSAFTPseudoComponent.saturates("C7sat", 100.2);
    assertEquals(540.2, heptaneLike.getPlaceholderCriticalTemperatureK(), 0.05 * 540.2);
    assertEquals(27.4, heptaneLike.getPlaceholderCriticalPressureBara(), 0.10 * 27.4);
  }

  /**
   * Adding a pseudo-component sets the segment parameters on every phase of a PC-SAFT fluid.
   */
  @Test
  public void addToSetsSegmentParametersOnAllPhases() {
    SystemInterface fluid = new SystemPCSAFT(298.15, 1.01325);
    fluid.addComponent("toluene", 10.0);
    PCSAFTPseudoComponent asphaltene = PCSAFTPseudoComponent.of("Asph", 1700.0, 33.0, 4.2, 400.0,
        "illustrative values for a unit test");
    String name = asphaltene.addMassTo(fluid, 0.0017);
    assertEquals("Asph_PC", name);
    for (int i = 0; i < fluid.getMaxNumberOfPhases(); i++) {
      if (fluid.getPhase(i) != null && fluid.getPhase(i).hasComponent(name)) {
        assertEquals(33.0, fluid.getPhase(i).getComponent(name).getmSAFTi(), 1.0e-12);
        assertEquals(4.2e-10, fluid.getPhase(i).getComponent(name).getSigmaSAFTi(), 1.0e-20);
        assertEquals(400.0, fluid.getPhase(i).getComponent(name).getEpsikSAFT(), 1.0e-12);
      }
    }
    assertEquals(1.0e-3, fluid.getPhase(0).getComponent(name).getNumberOfmoles(), 1.0e-12);
    assertEquals(1.7, fluid.getPhase(0).getComponent(name).getMolarMass(), 1.0e-9);
  }

  /**
   * A cubic equation of state fluid is rejected, because it would silently ignore the segment parameters.
   */
  @Test
  public void addToRejectsFluidThatIsNotPcSaft() {
    PCSAFTPseudoComponent saturate = PCSAFTPseudoComponent.saturates("Sat", 300.0);
    assertThrows(IllegalArgumentException.class, () -> saturate.addTo(new SystemSrkEos(298.15, 1.0), 1.0));
  }

  /**
   * The logarithm of the fugacity coefficient of a long polymer chain stays available when the coefficient itself is
   * smaller than the smallest positive double.
   */
  @Test
  public void logFugacityCoefficientOfLongChainSurvivesUnderflow() {
    SystemInterface fluid = new SystemPCSAFT(298.15, 1.01325);
    fluid.addComponent("toluene", 10.0);
    String name = PCSAFTPseudoComponent.polymer("PS", 20000.0, 0.0190, 4.1071, 267.0, "test values").addTo(fluid,
        1.0e-5);
    fluid.setMixingRule(2);
    fluid.setNumberOfPhases(1);
    fluid.init(0);
    fluid.setPhaseType(0, PhaseType.LIQUID);
    fluid.init(1, 0);
    ComponentInterface polymer = fluid.getPhase(0).getComponent(name);
    assertEquals(0.0, polymer.getFugacityCoefficient(), 0.0);
    double logFugacityCoefficient = polymer.getLogFugacityCoefficient();
    assertTrue(logFugacityCoefficient < -745.0 && !Double.isInfinite(logFugacityCoefficient),
        "ln(phi) of the polymer was " + logFugacityCoefficient);
    ComponentInterface toluene = fluid.getPhase(0).getComponent("toluene");
    assertEquals(Math.log(toluene.getFugacityCoefficient()), toluene.getLogFugacityCoefficient(), 0.0);

    ComponentInterface copy = polymer.clone();
    ComponentInterface restored = SerializationUtils.clone(polymer);
    assertEquals(logFugacityCoefficient, copy.getLogFugacityCoefficient(), 0.0);
    assertEquals(logFugacityCoefficient, restored.getLogFugacityCoefficient(), 0.0);

    // An explicit assignment has no EOS logarithm, even if the coefficient is still zero.
    polymer.setFugacityCoefficient(0.0);
    assertEquals(Double.NEGATIVE_INFINITY, polymer.getLogFugacityCoefficient());
    assertEquals(logFugacityCoefficient, copy.getLogFugacityCoefficient(), 0.0);
    assertEquals(logFugacityCoefficient, restored.getLogFugacityCoefficient(), 0.0);
    assertEquals(Double.NEGATIVE_INFINITY, SerializationUtils.clone(polymer).getLogFugacityCoefficient());
    polymer.setFugacityCoefficient(0.5);
    assertEquals(Math.log(0.5), polymer.getLogFugacityCoefficient(), 0.0);
    polymer.fugcoef(fluid.getPhase(0));
    assertEquals(0.0, polymer.getFugacityCoefficient(), 0.0);
    assertEquals(logFugacityCoefficient, polymer.getLogFugacityCoefficient(), 1.0e-10);
  }
}
