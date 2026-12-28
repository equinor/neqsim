package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that a dry fluid, or a margin that is not kept, is never reported as "no hydrate risk".
 *
 * <p>
 * Before this check existed, a cooldown study run on a dry reservoir fluid returned {@code NO_HYDRATE_RISK} and an
 * infinite no-touch time for a line that was in fact wet - the same answer a genuinely non-hydrate-forming fluid gives.
 * That is a silently wrong answer on a safety-relevant number.
 * </p>
 */
public class SurfCooldownAnalyzerWaterGuardTest {
  private static SystemInterface dryGas() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 40.0, 70.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule("classic");
    return fluid;
  }

  private static SystemInterface wetGas() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 40.0, 70.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.addComponent("water", 0.02);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  private static SurfCooldownAnalyzer configure(SystemInterface fluid) {
    SurfCooldownAnalyzer analyzer = new SurfCooldownAnalyzer(fluid);
    analyzer.setInternalDiameter(0.2032);
    analyzer.setWallThickness(0.0159);
    analyzer.setInsulationThickness(0.05);
    analyzer.setInsulationConductivity(0.22);
    analyzer.setExternalHTC(500.0);
    analyzer.setSeabedTemperature(4.0);
    analyzer.setOperatingTemperature(35.0);
    analyzer.setRequiredNoTouchTimeHours(8.0);
    analyzer.setTotalTimeHours(48.0);
    return analyzer;
  }

  @Test
  void aDryFluidIsNotEvaluated() {
    SurfCooldownAnalyzer analyzer = configure(dryGas());
    analyzer.calculate();
    assertEquals(SurfCooldownAnalyzer.VERDICT_NOT_EVALUATED, analyzer.getVerdict());
    assertTrue(Double.isNaN(analyzer.getNoTouchTimeHours()));
    assertTrue(analyzer.getVerdictReason().contains("no water"));
    assertFalse(analyzer.isWaterPresent());
    assertEquals(0.0, analyzer.getWaterMoleFraction(), 1.0e-12);
    assertTrue(analyzer.toJson().contains("\"verdict\": \"NOT_EVALUATED\""));
  }

  @Test
  void noHydrateRiskNeedsTheFullMargin() {
    SurfCooldownAnalyzer reference = configure(wetGas());
    double hydrateC = reference.getHydrateEquilibriumTemperatureK() - 273.15;
    double[] seabedAboveHydrate = {-0.1, 0.1, 2.9, 3.1};
    double[] hours = new double[4];
    String[] verdicts = new String[4];
    for (int i = 0; i < 4; i++) {
      SurfCooldownAnalyzer analyzer = configure(wetGas());
      analyzer.setHydrateMargin(3.0);
      analyzer.setSeabedTemperature(hydrateC + seabedAboveHydrate[i]);
      hours[i] = analyzer.getNoTouchTimeHours();
      verdicts[i] = analyzer.getVerdict();
    }
    assertTrue(Double.isFinite(hours[0]));
    assertEquals(hours[0], hours[1], 0.1 * hours[0], "0.2 C must not change hours into no risk");
    assertEquals(SurfCooldownAnalyzer.VERDICT_MARGINAL, verdicts[1]);
    assertEquals(SurfCooldownAnalyzer.VERDICT_MARGINAL, verdicts[2]);
    assertEquals(SurfCooldownAnalyzer.VERDICT_NO_HYDRATE_RISK, verdicts[3]);
    assertTrue(Double.isInfinite(hours[3]));
  }

  @Test
  void strictModeTurnsADryFluidIntoAHardFailure() {
    SurfCooldownAnalyzer analyzer = configure(dryGas());
    analyzer.setRequireWater(true);
    assertTrue(analyzer.isRequireWater());
    assertThrows(RuntimeException.class, () -> analyzer.calculate());
  }

  @Test
  void aWetFluidIsAssessedNormally() {
    SurfCooldownAnalyzer analyzer = configure(wetGas());
    analyzer.calculate();
    assertTrue(analyzer.isWaterPresent());
    assertTrue(analyzer.getWaterMoleFraction() > 0.0);
    assertTrue(analyzer.getNoTouchTimeHours() >= 0.0);
  }

  @Test
  void strictModePassesOnAWetFluid() {
    SurfCooldownAnalyzer analyzer = configure(wetGas());
    analyzer.setRequireWater(true);
    analyzer.calculate();
    assertTrue(analyzer.isWaterPresent());
  }

  @Test
  void jsonReportsWhetherWaterWasPresent() {
    SurfCooldownAnalyzer analyzer = configure(dryGas());
    String json = analyzer.toJson();
    assertTrue(json.contains("waterPresentInFluid"));
  }
}
