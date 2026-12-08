package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemThermo;

/** Checks fixed-T,P sulfate activity derivatives in the CPA-MM and Statoil liquid phases. */
class ElectrolyteCPASulfateDerivativeTest {
  private static final String[] IONS = {"Na+", "Cl-", "Ba++", "SO4--"};
  private static final double[] MOLALITY = {0.5, 0.5, 0.002, 0.002};

  @ParameterizedTest
  @CsvSource({"MM, Ba++, 1, SO4--", "MM, Na+, 2, SO4--", "MM, Na+, 1, Cl-", "STATOIL, Ba++, 1, SO4--",
      "STATOIL, Na+, 2, SO4--", "STATOIL, Na+, 1, Cl-"})
  void neutralSaltDirectionMatchesFreshAqueousStates(String model, String cation, int multiplicity, String anion) {
    PhaseInterface base = aqueous(model, cation, multiplicity, anion, 0.0, true);
    int c = base.getComponent(cation).getComponentNumber();
    int a = base.getComponent(anion).getComponentNumber();
    double waterKg = waterKg(base);
    for (double step : new double[] {2e-6, 1e-6}) {
      PhaseInterface plus = aqueous(model, cation, multiplicity, anion, step, false);
      PhaseInterface minus = aqueous(model, cation, multiplicity, anion, -step, false);
      String path = " along " + cation + "/" + anion + " at h=" + step;
      double logIapSlope = 0.0;
      for (String name : IONS) {
        ComponentInterface row = base.getComponent(name);
        // Jacobian columns refer to phase moles; the path coordinate is mol salt per kg water.
        double slope = waterKg * (multiplicity * row.getdfugdn(c) + row.getdfugdn(a));
        double fd = (plus.getComponent(name).getLogFugacityCoefficient()
            - minus.getComponent(name).getLogFugacityCoefficient()) / (2.0 * step);
        assertSlope(slope, fd, name + path);
        if ("Ba++".equals(name) || "SO4--".equals(name)) {
          // a_i = m_i x_water phi_i / phi_i,water reference, at fixed T,P and solvent mass.
          double added = name.equals(cation) ? multiplicity : 0.0;
          if (anion.equals(name)) {
            added = 1.0;
          }
          logIapSlope += slope + waterKg
              * (added / row.getNumberOfMolesInPhase() - (multiplicity + 1.0) / base.getNumberOfMolesInPhase());
        }
      }
      assertSlope(logIapSlope, (logBariteIap(plus) - logBariteIap(minus)) / (2.0 * step), "log barite IAP" + path);
    }
  }

  private static PhaseInterface aqueous(String model, String cation, int multiplicity, String anion, double extent,
      boolean needJacobian) {
    SystemThermo fluid;
    if (model.equals("MM")) {
      fluid = new SystemElectrolyteCPAMM(298.15, 50.0);
    } else {
      fluid = new SystemElectrolyteCPAstatoil(298.15, 50.0);
    }
    fluid.addComponent("water", 1.0);
    fluid.addComponent("water", 1.0 / fluid.getComponent("water").getMolarMass() - 1.0);
    for (int i = 0; i < IONS.length; i++) {
      String name = IONS[i];
      double added = name.equals(cation) ? multiplicity * extent : 0.0;
      if (anion.equals(name)) {
        added = extent;
      }
      fluid.addComponent(name, MOLALITY[i] + added);
    }
    if (fluid instanceof SystemElectrolyteCPAMM) {
      ((SystemElectrolyteCPAMM) fluid).setIonSolventModel(PhaseElectrolyteCPAMM.IonSolventModel.SHORT_RANGE);
    }
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.init(1, 1);
    if (needJacobian) {
      fluid.initAnalytic(3, 1);
    }
    return fluid.getPhase(1);
  }

  private static double waterKg(PhaseInterface phase) {
    ComponentInterface water = phase.getComponent("water");
    return water.getMolarMass() * water.getNumberOfMolesInPhase();
  }

  private static double logBariteIap(PhaseInterface phase) {
    double sum = 0.0;
    for (String ion : new String[] {"Ba++", "SO4--"}) {
      ComponentInterface component = phase.getComponent(ion);
      ComponentInterface water = phase.getComponent("water");
      double molality = component.getNumberOfMolesInPhase() / waterKg(phase);
      sum += Math.log(molality * water.getx()
          * phase.getActivityCoefficient(component.getComponentNumber(), water.getComponentNumber()));
    }
    return sum;
  }

  private static void assertSlope(double analytic, double centered, String label) {
    assertTrue(Double.isFinite(analytic) && Double.isFinite(centered), label);
    assertEquals(centered, analytic, 1e-7 + 2e-6 * Math.abs(centered), label);
  }
}
