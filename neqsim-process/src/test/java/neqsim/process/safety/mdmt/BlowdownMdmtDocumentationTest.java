package neqsim.process.safety.mdmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import neqsim.process.safety.depressurization.DepressurizationSimulator;
import neqsim.process.safety.depressurization.DepressurizationSimulator.DepressurizationResult;
import neqsim.process.safety.mdmt.MDMTCalculator.MaterialCurve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Runs the blowdown and MDMT examples of the depressurization skill, {@code docs/safety/mdmt_assessment.md} and {@code
 * docs/safety/depressurization_per_API_521.md}. Change the example here when one of these files changes.
 *
 * @author ESOL
 * @version 1.0
 */
class BlowdownMdmtDocumentationTest {
  /** Files that hold the examples. */
  private static final String[] DOCUMENTS = {".github/skills/neqsim-depressurization-mdmt/SKILL.md",
      "docs/safety/depressurization_per_API_521.md", "docs/safety/mdmt_assessment.md"};
  /** Methods that older versions of the examples called, but that never existed. */
  private static final String[] MISSING_API = {"setVesselVolume(", "setOrificeArea(", "setBackPressure(",
      "sim.setHeatInput(", "timeSeries(", "timeToPressure(", "minTemperatureC(", "peakMassFlow(",
      "sizeForTargetPressure(", "new MDMTCalculator()", "setMaterial(", "setThicknessMM(", "computeUCS66("};

  /**
   * Create the gas of the examples in its initial state.
   *
   * @return natural gas at 25 °C and 100 bara
   */
  private static SystemInterface createGas() {
    SystemInterface gas = new SystemSrkEos(273.15 + 25.0, 100.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.10);
    gas.addComponent("propane", 0.05);
    gas.setMixingRule("classic");
    return gas;
  }

  /**
   * Create the simulator of the examples.
   *
   * @return simulator with a steel wall, ready to run
   */
  private static DepressurizationSimulator createSimulator() {
    DepressurizationSimulator sim = new DepressurizationSimulator(createGas(), 50.0, 0.035, 0.72, 1.5e5);
    sim.setWall(40000.0, 90.0, 470.0, 50.0);
    sim.setTimeStep(1.0).setMaxTime(900.0);
    return sim;
  }

  /** Blowdown example, MDMT check of its coldest wall temperature, and peak flow for the flare. */
  @Test
  void blowdownExampleGivesInputForMdmtCheck() {
    DepressurizationResult result = createSimulator().run();
    double coldestWallC = result.minWallTemperatureK - 273.15;
    assertEquals(result.time.size(), result.pressureBara.size());
    assertTrue(result.timeToHalfPressure > 0.0);
    assertTrue(result.minFluidTemperatureK < result.minWallTemperatureK);

    MDMTCalculator mdmt = new MDMTCalculator(MaterialCurve.D, 50.0);
    mdmt.setStressRatio(0.80);
    assertEquals(-31.0, mdmt.getMDMT_C(), 1.0);
    List<String> warnings = mdmt.getWarnings();
    assertTrue(warnings.isEmpty());
    assertTrue(mdmt.isAcceptable(coldestWallC - 5.0));
    assertTrue(mdmt.report(coldestWallC).contains("PASS"));

    double peakKgPerS = Collections.max(result.massFlowKgPerS);
    double peakTimeS = result.time.get(result.massFlowKgPerS.indexOf(peakKgPerS));
    assertTrue(peakKgPerS > 0.0);
    assertTrue(peakTimeS <= result.timeToHalfPressure);
  }

  /** The fire heat is about 890 kW for 40 m2, not 890 W, and it slows the pressure fall. */
  @Test
  void fireExampleUsesWatts() {
    double wettedAreaM2 = 40.0;
    double environmentFactor = 1.0;
    double fireHeatW = 43200.0 * environmentFactor * Math.pow(wettedAreaM2, 0.82);
    assertEquals(8.9e5, fireHeatW, 0.1e5);
    DepressurizationResult fire = createSimulator().setFireHeatInput(fireHeatW).run();
    DepressurizationResult cold = createSimulator().run();
    assertTrue(fire.timeToHalfPressure > cold.timeToHalfPressure);
  }

  /** The bisection finds an orifice that reaches half pressure just within 15 minutes. */
  @Tag("slow")
  @Test
  void sizingExampleMeetsTarget() {
    SystemInterface gas = createGas();
    double smallM = 0.005;
    double largeM = 0.100;
    for (int i = 0; i < 12; i++) {
      double diameterM = 0.5 * (smallM + largeM);
      DepressurizationResult trial = new DepressurizationSimulator(gas.clone(), 50.0, diameterM, 0.72, 1.5e5)
          .setTimeStep(2.0).run();
      if (trial.halfPressureCriterionMet) {
        largeM = diameterM;
      } else {
        smallM = diameterM;
      }
    }
    DepressurizationResult sized = new DepressurizationSimulator(gas.clone(), 50.0, largeM, 0.72, 1.5e5)
        .setTimeStep(2.0).run();
    assertTrue(sized.halfPressureCriterionMet);
    assertEquals(900.0, sized.timeToHalfPressure, 10.0);
  }

  /** Example of the MDMT page. */
  @Test
  void mdmtPageExampleFails() {
    MDMTCalculator calc = new MDMTCalculator(MDMTCalculator.MaterialCurve.B, 38.0);
    calc.setStressRatio(0.65);
    assertEquals(-9.0, calc.getMDMT_C(), 1.0);
    assertFalse(calc.isAcceptable(-20.0 - 5.0));
    assertTrue(calc.report(-20.0).contains("FAIL"));
    assertTrue(calc.getWarnings().isEmpty());
  }

  /**
   * The three files do not name methods that do not exist.
   *
   * @throws IOException if a file cannot be read
   */
  @Test
  @Tag("documentation")
  void documentsDoNotUseMissingMethods() throws IOException {
    for (String document : DOCUMENTS) {
      Path path = Paths.get(document);
      String text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
      for (String missing : MISSING_API) {
        assertFalse(text.contains(missing), document + " uses " + missing);
      }
    }
  }
}
