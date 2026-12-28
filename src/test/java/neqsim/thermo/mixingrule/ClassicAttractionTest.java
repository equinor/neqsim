package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.phase.PhaseSrkEos;

/**
 * Compares the triangular attraction sum with the full quadratic form.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ClassicAttractionTest {
  /** Exercise every pattern of missing species with distinct binary interactions. */
  @Test
  void keepsOriginalIndicesAcrossGaps() {
    String[] names = {"methane", "ethane", "propane", "n-butane"};
    PhaseSrkEos phase = new PhaseSrkEos();
    EosMixingRuleHandler handler = new EosMixingRuleHandler();
    handler.intparam = new double[names.length][names.length];
    EosMixingRuleHandler.ClassicSRK rule = handler.new ClassicSRK();
    for (int i = 0; i < names.length; i++) {
      phase.addComponent(names[i], 1.0, 1.0, i);
      phase.getComponent(i).init(300.0, 10.0, names.length, 1.0, 1);
      for (int j = 0; j < i; j++) {
        handler.intparam[i][j] = handler.intparam[j][i] = 0.01 * (4 * i + j);
      }
    }

    double[] weights = new double[names.length];
    for (int mask = 0; mask < (1 << names.length); mask++) {
      for (int i = 0; i < names.length; i++) {
        ComponentEosInterface component = (ComponentEosInterface) phase.getComponent(i);
        double moles = (mask & (1 << i)) == 0 ? 0.0 : i + 1.0;
        component.setx(moles / 10.0);
        component.setNumberOfMolesInPhase(10.0);
        weights[i] = moles * Math.sqrt(component.getaT());
      }
      double expected = 0.0;
      for (int i = 0; i < names.length; i++) {
        for (int j = 0; j < names.length; j++) {
          expected += weights[i] * weights[j] * (1.0 - handler.intparam[i][j]);
        }
      }
      assertEquals(expected, rule.calcA(phase, 300.0, 10.0, names.length), 16 * Math.ulp(expected), "mask " + mask);
    }
  }
}
