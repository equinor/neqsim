package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.IapwsHenryLaw;
import neqsim.thermo.phase.PitzerGasBrineFlash;
import neqsim.thermo.phase.PitzerGasSolubilityDiagnostic;
import neqsim.thermo.phase.PitzerGasSolubilityDiagnostic.HenryReference;
import neqsim.thermo.phase.PitzerParameterQualification.ValidationTarget;

/**
 * Tests that gas-reference diagnostics preserve observable and pressure qualification boundaries.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PitzerGasSolubilityDiagnosticTest extends neqsim.NeqSimTest {
  /** Qualified ionic activities and complete neutral rows do not qualify the rejected sulfate VLE observable. */
  @Test
  void completeSulfateFamilyStillReportsUnqualifiedGasSolubility() {
    SystemPitzer system = fluid("CO2", 323.15, 80.0);
    system.addComponent("Na+", 2.0);
    system.addComponent("SO4--", 1.0);
    system.init(0);
    system.applyPhreeqcCo2SodiumSulfateParameters();
    system.setMixingRule("classic");
    system.init(1);
    double before = system.getGeLiquidPhase().getComponent("CO2").getLogFugacityCoefficient();

    PitzerGasSolubilityDiagnostic report = system.getGasSolubilityDiagnostic("CO2");

    assertEquals(HenryReference.IAPWS_WATER_SATURATION, report.getHenryReference());
    assertEquals(IapwsHenryLaw.Status.WITHIN_FITTED_RANGE, report.getIapwsStatus());
    assertFalse(report.isUsingInsolubleReference());
    assertTrue(report.isGasIncludedInNeutralAudit());
    assertTrue(report.getIonicCoverage().isComplete());
    assertTrue(report.getNeutralCoverage().isComplete());
    assertTrue(report.getDatasetQualification().isValidatedFor(ValidationTarget.AQUEOUS_ACTIVITY_COEFFICIENTS));
    assertFalse(report.getDatasetQualification().isValidatedFor(ValidationTarget.GAS_AQUEOUS_VLE));
    assertFalse(report.hasAqueousPressureCorrection());
    assertFalse(report.isValidatedAtCurrentState());
    assertEquals(report.formatDiagnostic(),
        assertThrows(IllegalStateException.class, report::requireValidatedAtCurrentState).getMessage());
    assertThrows(IllegalStateException.class,
        () -> system.requirePitzerDatasetValidationFor(ValidationTarget.GAS_AQUEOUS_VLE));
    assertEquals(before, system.getGeLiquidPhase().getComponent("CO2").getLogFugacityCoefficient(), 0.0);
  }

  /** An IAPWS temperature fit does not imply that the brine actually selects that reference. */
  @Test
  void missingHydrogenInteractionsExposeLegacyReferenceAndMissingRows() {
    SystemPitzer system = fluid("hydrogen", 298.15, 50.0);
    system.addComponent("Na+", 1.0);
    system.addComponent("Cl-", 1.0);
    system.init(0);

    PitzerGasSolubilityDiagnostic report = system.getGasSolubilityDiagnostic("hydrogen");

    assertEquals(HenryReference.LEGACY_DATABASE, report.getHenryReference());
    assertEquals(IapwsHenryLaw.Status.WITHIN_FITTED_RANGE, report.getIapwsStatus());
    assertTrue(report.isGasIncludedInNeutralAudit());
    assertFalse(report.getNeutralCoverage().isComplete());
    assertFalse(report.getNeutralCoverage().getMissingLambdaPairs().isEmpty());
    assertFalse(report.isValidatedAtCurrentState());
  }

  /** Even zero-amount ionic identities retain the topology-dependent methane compatibility reference. */
  @Test
  void methaneCompatibilityPathAndSnapshotsFollowTopology() {
    SystemPitzer system = fluid("methane", 298.15, 20.0);
    system.init(0);
    PitzerGasSolubilityDiagnostic pureWater = system.getGasSolubilityDiagnostic("methane");
    assertEquals(HenryReference.IAPWS_WATER_SATURATION, pureWater.getHenryReference());
    assertFalse(pureWater.isUsingInsolubleReference());

    system.addComponent("Na+", 0.0);
    system.addComponent("Cl-", 0.0);
    system.init(0);
    PitzerGasSolubilityDiagnostic zeroSalt = system.getGasSolubilityDiagnostic("methane");
    assertEquals(HenryReference.LEGACY_DATABASE, zeroSalt.getHenryReference());
    assertTrue(zeroSalt.isUsingInsolubleReference());
    assertFalse(zeroSalt.isValidatedAtCurrentState());
    assertEquals(HenryReference.IAPWS_WATER_SATURATION, pureWater.getHenryReference());
    assertEquals(zeroSalt.formatDiagnostic(), system.clone().getGasSolubilityDiagnostic("methane").formatDiagnostic());
  }

  /** Unsupported species and out-of-range references remain distinguishable from a usable pure-water correlation. */
  @Test
  void reportsOutOfRangeAndUnsupportedReferences() {
    SystemPitzer system = fluid("hydrogen", 700.0, 50.0);
    system.init(0);
    PitzerGasSolubilityDiagnostic outOfRange = system.getGasSolubilityDiagnostic("hydrogen");
    assertEquals(HenryReference.IAPWS_WATER_SATURATION, outOfRange.getHenryReference());
    assertEquals(IapwsHenryLaw.Status.OUTSIDE_CORRELATION_DOMAIN, outOfRange.getIapwsStatus());
    assertTrue(outOfRange.isUsingInsolubleReference());

    system.setTemperature(298.15);
    system.setPressure(25.0);
    PitzerGasSolubilityDiagnostic changed = system.getGasSolubilityDiagnostic("hydrogen");
    assertFalse(changed.isUsingInsolubleReference());
    assertEquals(25.0, changed.getPressure(), 0.0);
    assertEquals(700.0, outOfRange.getTemperature(), 0.0);
    assertEquals(50.0, outOfRange.getPressure(), 0.0);

    SystemPitzer unsupported = fluid("n-heptane", 298.15, 10.0);
    unsupported.init(0);
    PitzerGasSolubilityDiagnostic unavailable = unsupported.getGasSolubilityDiagnostic("n-heptane");
    assertEquals(IapwsHenryLaw.Status.UNSUPPORTED_SPECIES, unavailable.getIapwsStatus());
    assertTrue(unavailable.isUsingInsolubleReference());
    assertFalse(unavailable.isValidatedAtCurrentState());
    assertThrows(IllegalArgumentException.class, () -> unsupported.getGasSolubilityDiagnostic("water"));
    assertThrows(IllegalArgumentException.class, () -> unsupported.getGasSolubilityDiagnostic("CO2"));
  }

  /**
   * Constructs a molecular gas/water inventory before parameter initialization.
   *
   * @param gas component name
   * @param temperature temperature in K
   * @param pressure absolute pressure in bar
   * @return unflashed Pitzer fluid
   */
  private static SystemPitzer fluid(String gas, double temperature, double pressure) {
    SystemPitzer system = new SystemPitzer(temperature, pressure);
    system.addComponent(gas, 0.5);
    system.addComponent("water", 55.508);
    return system;
  }

  /** Verify the pressure slope independently of the Henry constant and reject out-of-window inputs. */
  @Test
  void pressureScreenIsBounded() {
    double low = PitzerGasSolubilityDiagnostic.estimateGasMolalityInNaCl("methane", 298.15, 20.0, 10.0, 1.0);
    double high = PitzerGasSolubilityDiagnostic.estimateGasMolalityInNaCl("methane", 298.15, 40.0, 10.0, 1.0);
    assertEquals(-37.3 * 0.1 / (8.314462618 * 298.15), Math.log(high / low) / 20.0, 1.0e-14);
    assertThrows(IllegalArgumentException.class,
        () -> PitzerGasSolubilityDiagnostic.estimateGasMolalityInNaCl("CO2", 298.15, 20.0, 10.0, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> PitzerGasSolubilityDiagnostic.estimateGasMolalityInNaCl("methane", 298.15, 100.0, 10.0, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> PitzerGasSolubilityDiagnostic.estimateGasMolalityInNaCl("hydrogen", 323.15, 20.0, Double.NaN, 1.0));
  }

  /** Freezes the numerical prediction at 550 psia, independently of the measured methane molality. */
  @Test
  void methaneConcentratedBrineRegression() {
    PitzerGasBrineFlash result = PitzerGasBrineFlash.solve("methane", 298.15, 37.921165112424, 4.0);
    assertEquals(0.01611068356, result.getMolality(), 1.0e-8);
    assertEquals(0.851086766, result.getWaterActivity(), 1.0e-7);
  }

  /** Rejects extrapolation before attempting a flash. */
  @Test
  void experimentalFlashRejectsUnsupportedStates() {
    assertThrows(IllegalArgumentException.class, () -> PitzerGasBrineFlash.solve("CO2", 323.15, 50.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> PitzerGasBrineFlash.solve("methane", 323.15, 301.0, 1.0));
    assertThrows(IllegalArgumentException.class, () -> PitzerGasBrineFlash.solve("hydrogen", 323.15, 50.0, 2.6));
    assertThrows(IllegalArgumentException.class, () -> PitzerGasBrineFlash.solve("methane", 423.15, 1.0, 0.0));
    assertThrows(IllegalArgumentException.class, () -> PitzerGasBrineFlash.solve("methane", 323.15, 50.0, Double.NaN));
  }
}
