package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.thermo.component.ComponentModifiedFurstElectrolyteEos;
import neqsim.thermo.phase.PhaseModifiedFurstElectrolyteEos.DielectricMixingRule;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;

class StatoilDielectricDerivativeTest {
  private static final double T = 298.15;

  private PhaseModifiedFurstElectrolyteEos phase(DielectricMixingRule rule, double t, int index, double change) {
    SystemElectrolyteCPAstatoil fluid = new SystemElectrolyteCPAstatoil(t, 1.0);
    fluid.addComponent("water", 0.7 / 0.018015 + (index == 0 ? change : 0));
    fluid.addComponent("MEG", 0.3 / 0.062069 + (index == 1 ? change : 0));
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Cl-", 1.0);
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    fluid.setPhaseType(0, PhaseType.AQUEOUS);
    PhaseModifiedFurstElectrolyteEos p = (PhaseModifiedFurstElectrolyteEos) fluid.getPhase(0);
    p.setDielectricMixingRule(rule);
    fluid.init(3);
    return p;
  }

  private ComponentModifiedFurstElectrolyteEos component(PhaseModifiedFurstElectrolyteEos p, int i) {
    return (ComponentModifiedFurstElectrolyteEos) p.getComponent(i);
  }

  @ParameterizedTest
  @EnumSource(DielectricMixingRule.class)
  void solventDerivativesMatchReinitializedMixtures(DielectricMixingRule rule) {
    double dt = 0.01;
    double dn = 0.001;
    PhaseModifiedFurstElectrolyteEos p = phase(rule, T, -1, 0);
    PhaseModifiedFurstElectrolyteEos hot = phase(rule, T + dt, -1, 0);
    PhaseModifiedFurstElectrolyteEos cold = phase(rule, T - dt, -1, 0);
    assertEquals((hot.getSolventDiElectricConstant() - cold.getSolventDiElectricConstant()) / (2 * dt),
        p.getSolventDiElectricConstantdT(), 1e-8);
    assertEquals((hot.getSolventDiElectricConstantdT() - cold.getSolventDiElectricConstantdT()) / (2 * dt),
        p.calcSolventDiElectricConstantdTdT(T), 1e-9);
    double euler = 0.0;
    for (int i = 0; i < 4; i++) {
      ComponentModifiedFurstElectrolyteEos c = component(p, i);
      euler += c.getNumberOfMolesInPhase() * c.getSolventDiElectricConstantdn();
      assertEquals(
          (component(hot, i).getSolventDiElectricConstantdn() - component(cold, i).getSolventDiElectricConstantdn())
              / (2 * dt),
          c.calcSolventdiElectricdndT(p, 4, T, 1.0), 1e-9);
      if (i >= 2) {
        assertEquals(0.0, c.getSolventDiElectricConstantdn(), 0.0);
        continue;
      }
      PhaseModifiedFurstElectrolyteEos plus = phase(rule, T, i, dn);
      PhaseModifiedFurstElectrolyteEos minus = phase(rule, T, i, -dn);
      assertEquals((plus.getSolventDiElectricConstant() - minus.getSolventDiElectricConstant()) / (2 * dn),
          c.getSolventDiElectricConstantdn(), 2e-8);
      for (int j = 0; j < 4; j++) {
        assertEquals(
            (component(plus, j).getSolventDiElectricConstantdn() - component(minus, j).getSolventDiElectricConstantdn())
                / (2 * dn),
            c.calcSolventdiElectricdndn(j, p, 4, T, 1.0), 1e-8);
      }
    }
    assertEquals(0.0, euler, 1e-11);
  }
}
