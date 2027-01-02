package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.CriticalPointFlash;

/**
 * Tests of phase envelopes of mixtures with an azeotrope (NeqSim-Colab issue 918). Gas and liquid have the same
 * composition there, so all K-values are one as they are at a critical point, but the phases are different. The trace
 * used to stop at the azeotrope and to report it as the top of the envelope.
 */
class PTPhaseEnvelopeAzeotropeTest {
  /**
   * Makes a binary fluid with a cubic equation of state.
   *
   * @param model SRK or PR
   * @param first name of the first component
   * @param second name of the second component
   * @param fraction mole fraction of the first component
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return fluid
   */
  private static SystemInterface binary(String model, String first, String second, double fraction, double temperature,
      double pressure) {
    SystemInterface fluid = "PR".equals(model) ? new SystemPrEos(temperature, pressure)
        : new SystemSrkEos(temperature, pressure);
    fluid.addComponent(first, fraction);
    fluid.addComponent(second, 1.0 - fraction);
    fluid.setMixingRule("classic");
    return fluid;
  }

  /**
   * Traces the envelope from the dew side or the bubble side.
   *
   * @param feed fluid
   * @param bubbleFirst true to start on the bubble side
   * @return the finished tracer
   */
  private static PTPhaseEnvelopeMichelsen trace(SystemInterface feed, boolean bubbleFirst) {
    ThermodynamicOperations operations = new ThermodynamicOperations(feed);
    operations.calcPTphaseEnvelope(bubbleFirst);
    return (PTPhaseEnvelopeMichelsen) operations.getOperation();
  }

  /**
   * The envelope goes past the azeotrope to the critical point, which a solver that does not use the tracer confirms.
   *
   * @param model equation of state
   * @param first name of the first component
   * @param second name of the second component
   * @param fraction mole fraction of the first component
   */
  @ParameterizedTest
  @CsvSource({"SRK, CO2, ethane, 0.60", "PR, CO2, ethane, 0.70", "SRK, H2S, propane, 0.80", "PR, H2S, propane, 0.90",
      "SRK, H2S, ethane, 0.10",
      // ln K has a small maximum between the azeotrope and the critical point.
      "SRK, CO2, ethane, 0.745", "PR, CO2, ethane, 0.73", "SRK, H2S, ethane, 0.045",
      // The azeotrope lies at the pressure where the trace starts.
      "SRK, benzene, c-hexane, 0.75", "PR, benzene, c-hexane, 0.77"})
  void envelopePassesTheAzeotrope(String model, String first, String second, double fraction) {
    SystemInterface reference = binary(model, first, second, fraction, 300.0, 50.0);
    reference.init(0);
    new CriticalPointFlash(reference).run();

    for (boolean bubbleFirst : new boolean[] {true, false}) {
      PTPhaseEnvelopeMichelsen envelope = trace(binary(model, first, second, fraction, 300.0, 50.0), bubbleFirst);
      assertEquals(1, envelope.getNumberOfCriticalPoints());
      assertTrue(envelope.isEnvelopeClosed());
      assertFalse(envelope.isTopMissing());
      double[] critical = envelope.get("criticalPoint1");
      assertEquals(reference.getTemperature(), critical[0], 0.01);
      assertEquals(reference.getPressure(), critical[1], 0.01);
      assertTrue(envelope.getCricondenTherm()[0] >= critical[0]);
      assertTrue(envelope.getCricondenBar()[1] >= critical[1]);
    }
  }

  /** The extrema change smoothly with the composition, also where the azeotrope crosses the envelope. */
  @Test
  void cricondenthermIsSmoothInComposition() {
    double previous = Double.NaN;
    for (int percent = 50; percent <= 98; percent += 2) {
      double highest = trace(binary("SRK", "H2S", "propane", percent / 100.0, 300.0, 50.0), true)
          .getCricondenTherm()[0];
      if (Double.isFinite(previous)) {
        assertEquals(previous, highest, 2.0, "H2S " + percent + " %");
      }
      previous = highest;
    }
  }

  /**
   * Every traced point on both sides of the azeotrope is a saturation point of a flash that does not use the tracer.
   */
  @Test
  void pointsAgreeWithSaturationFlashes() throws Exception {
    PTPhaseEnvelopeMichelsen envelope = trace(binary("SRK", "H2S", "propane", 0.80, 300.0, 50.0), true);
    double azeotropeTemperature = 226.12;
    int below = 0;
    int above = 0;
    for (EnvelopeSegment segment : envelope.getSegments()) {
      boolean bubble = segment.getPhaseType() == EnvelopeSegment.PhaseType.BUBBLE;
      for (int i = 0; i < segment.size(); i++) {
        double temperature = segment.getTemperatures()[i];
        double pressure = segment.getPressures()[i];
        if (temperature > envelope.getCriticalTemperature() - 2.0) {
          continue;
        }
        SystemInterface fluid = binary("SRK", "H2S", "propane", 0.80, temperature, pressure * (bubble ? 1.01 : 0.99));
        ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
        if (bubble) {
          operations.bubblePointPressureFlash(false);
        } else {
          operations.dewPointPressureFlash();
        }
        assertEquals(pressure, fluid.getPressure(), 1.0e-6 * pressure);
        if (temperature < azeotropeTemperature) {
          below++;
        } else {
          above++;
        }
      }
    }
    assertTrue(below >= 6 && above >= 20, below + " points below and " + above + " above the azeotrope");
  }

  /**
   * The saturation temperature flashes accept an azeotrope, where bubble and dew temperature are the same. A K-value of
   * one was taken for the trivial solution.
   *
   * @param model equation of state
   * @param fraction mole fraction of benzene at the azeotrope at 1 bara
   */
  @ParameterizedTest
  @CsvSource({"SRK, 0.745", "PR, 0.765"})
  void saturationTemperatureAtTheAzeotrope(String model, double fraction) throws Exception {
    SystemInterface bubble = binary(model, "benzene", "c-hexane", fraction, 300.0, 1.0);
    new ThermodynamicOperations(bubble).bubblePointTemperatureFlash();
    SystemInterface dew = binary(model, "benzene", "c-hexane", fraction, 300.0, 1.0);
    new ThermodynamicOperations(dew).dewPointTemperatureFlash();
    assertEquals(bubble.getTemperature(), dew.getTemperature(), 0.001);

    // A mixture next to the azeotrope has nearly the same temperature, and never failed.
    SystemInterface neighbor = binary(model, "benzene", "c-hexane", fraction + 0.04, 300.0, 1.0);
    new ThermodynamicOperations(neighbor).bubblePointTemperatureFlash();
    assertEquals(neighbor.getTemperature(), bubble.getTemperature(), 0.05);
  }

  /** A trace that ends before a critical point is not reported as a complete envelope. */
  @Test
  void traceWithoutCriticalPointIsNotClosed() {
    // The dew line of methane with a little nC20 reaches several hundred bara, and neither pass gets over its top.
    PTPhaseEnvelopeMichelsen envelope = trace(binary("SRK", "nC20", "methane", 0.02, 300.0, 50.0), false);
    assertEquals(0, envelope.getNumberOfCriticalPoints());
    assertTrue(envelope.isTopMissing());
    assertFalse(envelope.isEnvelopeClosed());
  }

  /**
   * A dew line can turn back along states that are not stable and return to low pressure without a critical point. The
   * trace from the bubble side then gives the top, which a solver that does not use the tracer confirms.
   *
   * @param model equation of state
   * @param first name of the first component
   * @param second name of the second component
   * @param fraction mole fraction of the first component
   */
  @ParameterizedTest
  @CsvSource({"SRK, H2S, methane, 0.02", "SRK, H2S, methane, 0.06", "PR, H2S, methane, 0.04", "PR, propane, CO2, 0.06"})
  void dewLineThatTurnsBackDoesNotHideTheTop(String model, String first, String second, double fraction) {
    PTPhaseEnvelopeMichelsen envelope = trace(binary(model, first, second, fraction, 300.0, 50.0), false);
    assertEquals(1, envelope.getNumberOfCriticalPoints());
    assertTrue(envelope.isEnvelopeClosed());
    double[] critical = envelope.get("criticalPoint1");
    assertTrue(envelope.getCricondenTherm()[0] >= critical[0]);

    SystemInterface reference = binary(model, first, second, fraction, critical[0], critical[1]);
    reference.init(0);
    new CriticalPointFlash(reference).run();
    assertEquals(reference.getTemperature(), critical[0], 0.01);
    assertEquals(reference.getPressure(), critical[1], 0.01);
  }

  /** A pure component has no critical point on its envelope by design, so nothing is missing. */
  @Test
  void pureComponentIsNotIncomplete() {
    SystemInterface methane = new SystemSrkEos(150.0, 10.0);
    methane.addComponent("methane", 1.0);
    methane.setMixingRule("classic");
    assertFalse(trace(methane, true).isTopMissing());
  }
}
