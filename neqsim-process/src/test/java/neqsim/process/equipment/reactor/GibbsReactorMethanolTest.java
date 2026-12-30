package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Methanol synthesis with inert methane. Check the published stream independently of the Newton vector.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class GibbsReactorMethanolTest {
  /** Species order for the feed and the reaction quotient. */
  private static final String[] SPECIES = {"hydrogen", "CO", "CO2", "methanol", "water", "methane"};

  /**
   * Build the six-component SRK case on a one mole CO basis.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param hydrogen hydrogen per mole CO
   * @param carbonDioxide carbon dioxide per mole CO
   * @return configured isothermal reactor
   */
  private GibbsReactor reactor(double temperature, double pressure, double hydrogen, double carbonDioxide) {
    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    double[] amounts = {hydrogen, 1.0, carbonDioxide, 1e-8, 1e-8, 0.05};
    for (int i = 0; i < SPECIES.length; i++) {
      fluid.addComponent(SPECIES[i], amounts[i]);
    }
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000, "kg/hr");
    GibbsReactor reactor = new GibbsReactor("converter", feed);
    reactor.setEnergyMode("isothermal");
    reactor.setComponentAsInert("methane");
    return reactor;
  }

  /**
   * Count atoms from molecular formulas without using the reactor database or solver diagnostics.
   *
   * @param fluid process stream fluid
   * @return carbon, hydrogen, oxygen and inert methane flows in mol/s
   */
  private double[] inventory(SystemInterface fluid) {
    double[] n = new double[SPECIES.length];
    for (int i = 0; i < n.length; i++) {
      n[i] = fluid.getComponent(SPECIES[i]).getNumberOfmoles();
    }
    return new double[] {n[1] + n[2] + n[3] + n[5], 2 * n[0] + 4 * n[3] + 2 * n[4] + 4 * n[5],
        n[1] + 2 * n[2] + n[3] + n[4], n[5]};
  }

  /** Cover both previously corrupt outlets, a neighboring composition and an alternative flow basis. */
  @Test
  void conservesInventoryAfterOutletFlash() {
    for (double[] feed : new double[][] {{2.1, 0.10}, {2.4, 0.05}, {2.1, 0.15}, {2.1, 0.05}}) {
      GibbsReactor reactor = reactor(523.15, 80.0, feed[0], feed[1]);
      if (feed[1] == 0.05 && feed[0] == 2.1) {
        reactor.getInletStream().setFlowRate(1000, "mole/hr");
        reactor.setUseArmijoLineSearch(true);
      }
      ProcessSystem process = new ProcessSystem();
      process.add(reactor.getInletStream());
      process.add(reactor);
      process.run();
      assertTrue(reactor.hasConverged());
      assertTrue(reactor.getElementMassBalanceConverged());
      double[] in = inventory(reactor.getInletStream().getFluid());
      double[] out = inventory(reactor.getOutletStream().getFluid());
      for (int i = 0; i < in.length; i++) {
        assertEquals(1.0, out[i] / in[i], i == 3 ? 1e-12 : 1e-7);
      }
    }
  }

  /** Simulate a downstream inventory change to verify both public diagnostics use the published state. */
  @Test
  void rejectsAlteredOutlet() {
    GibbsReactor reactor = reactor(523.15, 80.0, 2.1, 0.05);
    reactor.getInletStream().run();
    reactor.setOutletStream(new Stream("altered", reactor.getInletStream().getFluid().clone()) {
      private static final long serialVersionUID = 1L;

      /** {@inheritDoc} */
      @Override
      public void run(UUID id) {
        super.run(id);
        getThermoSystem().addComponent("methane", 1.0);
      }
    });
    reactor.run();
    assertFalse(reactor.hasConverged());
    assertFalse(reactor.getElementMassBalanceConverged());
    assertTrue(Double.isNaN(reactor.getEnthalpyOfReactions()));
  }

  /**
   * Compute the dimensionless quotient for CO + 2 H2 = methanol using one bar standard pressure.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return quotient for the homogeneous reaction state before phase redistribution
   */
  private double quotient(double temperature, double pressure) {
    GibbsReactor reactor = reactor(temperature, pressure, 2.1, 0.05);
    reactor.setReconcileCompositionBeforeFugacity(true);
    reactor.setConvergenceTolerance(1e-7);
    reactor.getInletStream().run();
    reactor.run();
    assertTrue(reactor.hasConverged());
    SystemInterface out = reactor.getOutletStream().getFluid();
    out.init(3);
    double[] phi = reactor.getFugacityCoefficient(0);
    double[] activity = new double[SPECIES.length];
    for (int i = 0; i < SPECIES.length; i++) {
      if (out.getNumberOfPhases() == 1) {
        assertEquals(out.getPhase(0).getComponent(i).getFugacityCoefficient(), phi[i], 1e-8);
      }
      activity[i] = phi[i] * out.getComponent(i).getNumberOfmoles() / out.getTotalNumberOfMoles() * pressure;
    }
    return activity[3] / (activity[1] * activity[0] * activity[0]);
  }

  /** At a given temperature the equilibrium quotient must be pressure independent. */
  @Test
  void reconciledReactionUsesCurrentFugacities() {
    for (double temperature : new double[] {473.15, 523.15, 573.15}) {
      assertEquals(1.0, quotient(temperature, 80) / quotient(temperature, 10), 1e-5);
    }
  }
}
