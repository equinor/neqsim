package neqsim.thermodynamicoperations.util.example;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.CriticalPointFlash;

/**
 * Tests for critical-point-related flash utilities.
 *
 * @author esol
 * @version $Id: $Id
 * @since 2.2.3
 */
@Tag("LinearAlgebra")
public class CriticalPointFlashTest {
  /**
   * Verifies that cricondenbar calculation executes for a simple SRK hydrocarbon mixture.
   */
  @Test
  public void testCalcCricondenBarRunsWithoutException() {
    SystemInterface testSystem = new SystemSrkEos(300.0, 80.01325);
    testSystem.addComponent("methane", 0.1);
    testSystem.addComponent("propane", 0.1);
    testSystem.createDatabase(true);
    testSystem.setMixingRule(2);
    testSystem.init(0);

    ThermodynamicOperations testOps = new ThermodynamicOperations(testSystem);
    assertDoesNotThrow(new Executable() {
      @Override
      public void execute() {
        testOps.calcCricondenBar();
      }
    });

    assertTrue(testSystem.getPressure("bara") > 0.0,
        "System pressure should remain physically valid after cricondenbar calculation");
    assertTrue(Double.isFinite(testSystem.getTemperature()) && testSystem.getTemperature() > 0.0,
        "A converged zero residual must not produce a 0/0 temperature update");
    assertTrue(Double.isFinite(testSystem.getPressure("bara")), "Cricondenbar pressure must remain finite");
  }

  /**
   * Creates a fluid.
   *
   * @param fluid empty fluid
   * @param mixingRule mixing rule number
   * @param names component names
   * @param moles moles of each component
   * @return the fluid with components and mixing rule
   */
  private static SystemInterface fluid(SystemInterface fluid, int mixingRule, String[] names, double... moles) {
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], moles[i]);
    }
    fluid.setMixingRule(mixingRule);
    return fluid;
  }

  /**
   * Compares the direct calculation with the critical point found by tracing the phase envelope.
   *
   * @param fluid the fluid
   */
  private static void assertSameAsPhaseEnvelope(SystemInterface fluid) {
    ThermodynamicOperations envelope = new ThermodynamicOperations(fluid.clone());
    envelope.calcPTphaseEnvelope();
    double[] expected = envelope.get("criticalPoint1");
    new ThermodynamicOperations(fluid).criticalPointFlash();
    assertEquals(expected[0], fluid.getTemperature(), 0.01);
    assertEquals(expected[1], fluid.getPressure(), 0.02);
    assertEquals(1, fluid.getNumberOfPhases());
  }

  @Test
  public void criticalPointAgreesWithPhaseEnvelope() {
    assertSameAsPhaseEnvelope(fluid(new SystemSrkEos(300.0, 50.0), 2, new String[] {"methane", "propane"}, 0.5, 0.5));
    assertSameAsPhaseEnvelope(fluid(new SystemPrEos(300.0, 50.0), 2, new String[] {"methane", "nC10"}, 0.4, 0.6));
    assertSameAsPhaseEnvelope(
        fluid(
            new SystemPrEos(300.0, 50.0), 2, new String[] {"nitrogen", "CO2", "methane", "ethane", "propane",
                "i-butane", "n-butane", "n-pentane", "n-hexane"},
            0.01, 0.02, 0.80, 0.08, 0.04, 0.01, 0.02, 0.01, 0.01));
    assertSameAsPhaseEnvelope(fluid(new SystemPrEos(300.0, 50.0), 2,
        new String[] {"CO2", "methane", "ethane", "propane", "n-butane", "n-hexane", "nC10"}, 0.02, 0.55, 0.08, 0.06,
        0.05, 0.08, 0.16));
  }

  @Test
  public void criticalPointOfAssociatingFluidAgreesWithPhaseEnvelope() {
    assertSameAsPhaseEnvelope(
        fluid(new SystemSrkCPAstatoil(300.0, 50.0), 10, new String[] {"methanol", "propane"}, 0.2, 0.8));
  }

  @Test
  public void criticalPointOfPureComponentIsThatOfTheEquationOfState() {
    SystemInterface methane = fluid(new SystemSrkEos(300.0, 50.0), 2, new String[] {"methane"}, 1.0);
    double criticalTemperature = methane.getPhase(0).getComponent(0).getTC();
    double criticalPressure = methane.getPhase(0).getComponent(0).getPC();
    new ThermodynamicOperations(methane).criticalPointFlash();
    assertEquals(criticalTemperature, methane.getTemperature(), 0.02);
    assertEquals(criticalPressure, methane.getPressure(), 0.02);
  }

  /**
   * The first derivatives of ln(f1/f2) with respect to composition at constant temperature and pressure are zero at a
   * critical point. This does not use the matrix or the variables of the solver.
   */
  @Test
  public void criticalPointSatisfiesGibbsEnergyCriteria() {
    SystemInterface fluid = fluid(new SystemSrkEos(300.0, 50.0), 2, new String[] {"methane", "H2S"}, 0.5, 0.5);
    new ThermodynamicOperations(fluid).criticalPointFlash();
    double h = 1.0e-3;
    double[] potential = new double[3];
    PhaseInterface phase = fluid.getPhase(0);
    for (int k = 0; k < 3; k++) {
      double x = 0.5 + (k - 1) * h;
      phase.getComponent(0).setx(x);
      phase.getComponent(1).setx(1.0 - x);
      phase.init(1.0, 2, 1, PhaseType.GAS, 1.0);
      potential[k] = Math.log(x * phase.getComponent(0).fugcoef(phase))
          - Math.log((1.0 - x) * phase.getComponent(1).fugcoef(phase));
    }
    assertEquals(0.0, (potential[2] - potential[0]) / (2.0 * h), 1.0e-3);
    assertEquals(0.0, (potential[2] - 2.0 * potential[1] + potential[0]) / (h * h), 5.0e-2);
  }

  @Test
  public void amountOfFluidAndTraceComponentsDoNotMatter() {
    SystemInterface fluid = fluid(new SystemSrkEos(300.0, 50.0), 2, new String[] {"methane", "propane"}, 0.5, 0.5);
    SystemInterface larger = fluid(new SystemSrkEos(300.0, 50.0), 2, new String[] {"methane", "propane", "nC10"}, 50.0,
        50.0, 1.0e-8);
    new ThermodynamicOperations(fluid).criticalPointFlash();
    new ThermodynamicOperations(larger).criticalPointFlash();
    assertEquals(fluid.getTemperature(), larger.getTemperature(), 1.0e-4);
    assertEquals(fluid.getPressure(), larger.getPressure(), 1.0e-4);
    assertEquals(100.0, larger.getTotalNumberOfMoles(), 1.0e-6);
    assertEquals(100.0, larger.getPhase(0).getNumberOfMolesInPhase(), 1.0e-6);
  }

  @Test
  public void allCriticalPointsAreReported() {
    SystemInterface fluid = fluid(new SystemSrkEos(300.0, 50.0), 2, new String[] {"methane", "H2S"}, 0.5, 0.5);
    List<CriticalPointFlash.CriticalPoint> points = new CriticalPointFlash(fluid).findCriticalPoints();
    assertTrue(points.size() >= 2);
    assertEquals(281.797, points.get(0).getTemperature(), 0.01);
    assertEquals(147.185, points.get(0).getPressure(), 0.01);
    assertEquals(248.181, points.get(1).getTemperature(), 0.01);
    assertEquals(300.0, fluid.getTemperature(), 0.0);
    assertEquals(50.0, fluid.getPressure(), 0.0);
  }

  @Test
  public void fluidWithoutCriticalPointIsReportedAndLeftUnchanged() {
    SystemInterface fluid = fluid(new SystemSrkEos(300.0, 50.0), 2, new String[] {"methane", "H2S"}, 0.6, 0.4);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    assertThrows(IllegalStateException.class, () -> operations.criticalPointFlash());
    assertEquals(300.0, fluid.getTemperature(), 0.0);
    assertEquals(50.0, fluid.getPressure(), 0.0);
  }

  @Test
  public void modelThatCannotUseGivenVolumeIsRejected() {
    SystemInterface fluid = new SystemGERG2008Eos(300.0, 50.0);
    fluid.addComponent("methane", 0.5);
    fluid.addComponent("propane", 0.5);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    assertThrows(UnsupportedOperationException.class, () -> operations.criticalPointFlash());
  }
}
