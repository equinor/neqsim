package neqsim.thermodynamicoperations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Cross-check automatic starts against separately traced and corrected extrema.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class EnvelopeExtremaTest {
  /** Cover lean, rich, narrow and wide envelopes and both pressure branches. */
  @Test
  void automaticStartsMatchTrace() {
    String[] names = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-heptane"};
    double[][] mixtures = {{80, 10, 5, 3, 2}, {50, 0, 0, 50}, {40, 0, 0, 30, 0, 30}, {90, 0, 10}, {50, 50}, {95, 5},
        {90, 6, 3, 1}, {98, 0, 0, 0, 0, 2}, {20, 0, 80}, {70, 30}, {80, 15, 4, 0.9, 0.1}, {50, 0, 50},
        {95, 4, 0.9, 0.1}, {10, 10, 10, 10, 30, 30}};
    for (boolean srk : new boolean[] {true, false}) {
      for (double[] composition : mixtures) {
        SystemInterface fluid = srk ? new SystemSrkEos(300, 10) : new SystemPrEos(300, 10);
        for (int i = 0; i < composition.length; i++) {
          if (composition[i] > 0) {
            fluid.addComponent(names[i], composition[i]);
          }
        }
        fluid.setMixingRule("classic");
        EnvelopeExtrema result = new ThermodynamicOperations(fluid).calcEnvelopeExtrema();
        assertFalse(result.usedEnvelopeTrace(), java.util.Arrays.toString(composition));
        assertEquals(300, fluid.getTemperature(), 1e-10);
        assertEquals(10, fluid.getPressure(), 1e-10);
        ThermodynamicOperations trace = new ThermodynamicOperations(fluid.clone());
        trace.calcPTphaseEnvelope();
        ThermodynamicOperations refine = new ThermodynamicOperations(fluid.clone());
        double[] bar = trace.get("cricondenbar").clone();
        double[] therm = trace.get("cricondentherm").clone();
        refine.calcCricoP(bar, trace.get("cricondenbarX"), trace.get("cricondenbarY"));
        refine.calcCricoT(therm, trace.get("cricondenthermX"), trace.get("cricondenthermY"));
        assertEquals(bar[1], result.cricondenbar(), 1e-5);
        assertEquals(bar[0], result.temperatureAtCricondenbar(), 1e-4);
        assertEquals(therm[0], result.cricondentherm(), 1e-5);
        assertEquals(therm[1], result.pressureAtCricondentherm(), 1e-4);
      }
    }
  }

  /** A pure component has no distinct incipient composition. */
  @Test
  void rejectPureFluid() {
    SystemInterface fluid = new SystemSrkEos(300, 10);
    fluid.addComponent("methane", 1);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    assertThrows(IllegalArgumentException.class, ops::calcEnvelopeExtrema);
  }
}
