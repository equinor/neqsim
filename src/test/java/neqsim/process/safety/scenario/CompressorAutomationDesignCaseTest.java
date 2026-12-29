package neqsim.process.safety.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.process.engineering.CompressorAutomationWorkflow;
import neqsim.process.util.scenario.CompressorAutomationStudy;
import neqsim.process.util.scenario.CompressorAutomationStudy.CaseDefinition;
import neqsim.process.util.scenario.CompressorAutomationStudy.Design;
import neqsim.process.util.scenario.CompressorAutomationStudy.Profile;
import neqsim.process.util.scenario.CompressorAutomationStudy.Train;

/** Regressions for design-derived limits and events on native compressor scenarios. */
class CompressorAutomationDesignCaseTest {
  @Test
  void usesDeclaredPressureTripAndFinalElementTravelTimes() {
    Design design = highPressureDesign();
    Train train = CompressorAutomationStudy.create(design);
    CaseDefinition esd = new CaseDefinition(Profile.MANUAL_ESD, 0.1, 20.0, 2.0);
    DynamicSafetyScenario scenario = CompressorAutomationStudy.createCase(train, esd, null).getScenario();

    assertEquals(198.0, criterion(scenario, "DISCHARGE_ENVELOPE").toMap().get("upperLimit"));
    assertEquals(11.1, criterion(scenario, "SHAFT_STOP").getDeadlineSeconds(), 1.0e-12);
    assertEquals(10.1, criterion(scenario, "INLET_ISOLATED").getDeadlineSeconds(), 1.0e-12);
    assertEquals(10.1, criterion(scenario, "EXPORT_ISOLATED").getDeadlineSeconds(), 1.0e-12);
    assertEquals(3.1, criterion(scenario, "RECYCLE_FAIL_OPEN").getDeadlineSeconds(), 1.0e-12);

    CaseDefinition tooShort = new CaseDefinition(Profile.MANUAL_ESD, 0.1, 10.0, 2.0);
    assertThrows(IllegalArgumentException.class, () -> CompressorAutomationStudy.createCase(train, tooShort, null));
  }

  @Test
  void nativeLoadRejectionRaisesHighPressureExportBoundary() {
    Train train = CompressorAutomationStudy.create(highPressureDesign());
    CaseDefinition rejection = new CaseDefinition(Profile.LOAD_REJECTION, 0.1, 20.0, 2.0);
    DynamicSafetyScenario scenario = CompressorAutomationStudy.createCase(train, rejection, null).getScenario();

    assertEquals(175.0, train.getExportValve().getOutletPressure(), 1.0e-12);
    scenario.getInitiatingEvent().apply(train.getProcess());
    assertEquals(185.0, train.getExportValve().getOutletPressure(), 1.0e-12);
  }

  @Test
  void defaultWorkflowRejectsTheShortHorizonBeforeWritingArtifacts(@TempDir Path directory) {
    CaseDefinition tooShort = new CaseDefinition(Profile.MANUAL_ESD, 0.1, 10.0, 2.0);
    Path output = directory.resolve("result");

    assertThrows(IllegalArgumentException.class,
        () -> CompressorAutomationWorkflow.run(highPressureDesign(), null, List.of(tooShort), output));
    assertFalse(Files.exists(output));
  }

  private static DynamicScenarioCriterion criterion(DynamicSafetyScenario scenario, String id) {
    return scenario.getCriteria().stream().filter(item -> item.getId().equals(id)).findFirst().orElseThrow();
  }

  private static Design highPressureDesign() {
    Design design = new Design();
    design.setComposition(Map.of("methane", 1.0));
    design.setFeedFlowKgPerSecond(89.9);
    design.setFeedPressureBara(72.0);
    design.setSuctionPressureBara(70.0);
    design.setDischargePressureBara(180.0);
    design.setExportPressureBara(175.0);
    design.setPressureTripBara(195.0);
    design.setIsolationStrokeSeconds(10.0);
    design.setDriverRampRpmPerSecond(1000.0);
    design.setAntiSurgeOpeningSeconds(3.0);
    return design;
  }
}
