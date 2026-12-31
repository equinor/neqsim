package neqsim.process.safety.qra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.safety.dispersion.GaussianPlume;
import neqsim.process.safety.dispersion.ProbitModel;
import neqsim.process.safety.fire.JetFireModel;

class ConsequenceAnalysisEngineTest {

  @Test
  void jetFireIndividualRiskIsPositiveAndBounded() {
    // 30 kg/s leak, 50 MJ/kg HoC, η=0.25 → ~375 MW total, plenty of flux at 10 m
    JetFireModel jet = new JetFireModel(30.0, 50.0e6, 0.25);
    ConsequenceAnalysisEngine e = new ConsequenceAnalysisEngine("Leak", 1.0e-4);
    e.addJetFire(0.05, jet, ProbitModel.thermalFatality(), 60.0);
    double r = e.individualFatalityRiskPerYear(10.0);
    assertTrue(r > 0.0);
    assertTrue(r < 1.0e-4);
  }

  @Test
  void toxicDispersionAppliesTheExponentOnlyToConcentration() {
    GaussianPlume plume = new GaussianPlume(0.001, 1.0, 4.0, GaussianPlume.Stability.D, GaussianPlume.Terrain.RURAL);
    double distance = 100.0;
    double temperature = 293.15;
    double pressure = 1.0;
    double molarMass = 0.04;
    double duration = 30.0;
    double concentration = plume.centerlineGroundConcentration(distance) * 8.314 * temperature * 1.0e6
        / (molarMass * pressure * 1.0e5);
    double load = concentration * concentration * duration;
    ProbitModel model = new ProbitModel(5.0 - Math.log(load), 1.0, 2.0);
    ConsequenceAnalysisEngine engine = new ConsequenceAnalysisEngine("Synthetic plume", 1.0e-4);
    engine.addToxicDispersion(0.25, plume, model, molarMass, temperature, pressure, duration);
    ConsequenceAnalysisEngine.OutcomeResult result = engine.evaluate(distance).get(0);
    assertEquals(0.5, result.fatalityProbability, 1.0e-7);
    assertEquals(1.25e-5, result.fatalityFrequencyPerYear, 1.0e-11);
  }

  @Test
  void reportContainsScenarioName() {
    JetFireModel jet = new JetFireModel(30.0, 50.0e6, 0.25);
    ConsequenceAnalysisEngine e = new ConsequenceAnalysisEngine("Test scenario", 1.0e-4);
    e.addJetFire(0.05, jet, ProbitModel.thermalFatality(), 60.0);
    assertTrue(e.report(10.0).contains("Test scenario"));
  }
}
