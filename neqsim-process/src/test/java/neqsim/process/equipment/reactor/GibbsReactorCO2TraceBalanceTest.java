package neqsim.process.equipment.reactor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Trace inventories at physical pipeline rates from NeqSim-Colab issue 818.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
@Tag("slow")
class GibbsReactorCO2TraceBalanceTest {
  private static final String[] SPECIES = {"water", "H2S", "SO2", "oxygen", "NO2", "NO", "sulfuric acid", "nitric acid",
      "S8"};

  /**
   * Build the same dense feed at different rates.
   *
   * @param rate mass flow in kg/h
   * @param so2 use SO2 as the sulfur source
   * @param no2 nitrogen dioxide in ppm
   * @return flashed feed
   */
  private Stream feed(double rate, boolean so2, double no2) {
    SystemSrkEos fluid = new SystemSrkEos(283.15, 100.0);
    fluid.addComponent("CO2", 1.0e6 - 80.0 - no2);
    double[] amounts = {50.0, so2 ? 0.0 : 10.0, so2 ? 10.0 : 0.0, 20.0, no2, 0.0, 0.0, 0.0, 0.0};
    for (int i = 0; i < SPECIES.length; i++) {
      fluid.addComponent(SPECIES[i], amounts[i]);
    }
    fluid.setMixingRule("classic");
    Stream inlet = new Stream("feed", fluid);
    inlet.setFlowRate(rate, "kg/hr");
    inlet.run();
    return inlet;
  }

  /**
   * Calculate independent element rates directly from the stream inventories.
   *
   * @param fluid bulk inventory
   * @return sulfur, nitrogen and hydrogen in mol/s
   */
  private double[] atoms(SystemInterface fluid) {
    double[] n = new double[SPECIES.length];
    for (int i = 0; i < SPECIES.length; i++) {
      n[i] = fluid.getComponent(SPECIES[i]).getNumberOfmoles();
    }
    return new double[] {n[1] + n[2] + n[6] + 8.0 * n[8], n[4] + n[5] + n[7], 2.0 * (n[0] + n[1] + n[6]) + n[7]};
  }

  /**
   * Compare the restored outlet with the physical inlet and with the other rates.
   *
   * @param so2 use SO2 as the sulfur source
   * @param no2 nitrogen dioxide in ppm
   */
  private void checkFlows(boolean so2, double no2) {
    SystemInterface reference = null;
    String[] names = {"S", "N", "H"};
    for (double rate : new double[] {1.0, 1000.0, 100000.0, 1000000.0}) {
      Stream inlet = feed(rate, so2, no2);
      double[] before = atoms(inlet.getThermoSystem());
      GibbsReactorCO2 reactor = new GibbsReactorCO2("reactor", inlet);
      reactor.run();
      SystemInterface out = reactor.getOutletStream().getThermoSystem();
      assertFalse(reactor.isReactionSkipped());
      assertTrue(reactor.isElementBalanceSatisfied(), reactor.getElementBalanceErrors().toString());
      assertEquals(rate, inlet.getFlowRate("kg/hr"), rate * 1.0e-10);
      assertEquals(rate, out.getFlowRate("kg/hr"), rate * 1.0e-10);
      double[] after = atoms(out);
      for (int i = 0; i < names.length; i++) {
        assertEquals(before[i], after[i], 0.001 * before[i], names[i]);
        assertEquals(after[i] - before[i], reactor.getElementBalanceErrors().get(names[i]), 1.0e-12 * before[i],
            names[i]);
      }
      if (reference == null) {
        reference = out;
      } else {
        for (String name : SPECIES) {
          assertEquals(reference.getComponent(name).getz() * 1.0e6, out.getComponent(name).getz() * 1.0e6, 0.01, name);
        }
      }
      if (no2 == 0.0) {
        assertTrue(reactor.hasConverged());
        assertEquals(1.25, out.getComponent("S8").getz() * 1.0e6, 0.01);
      }
    }
  }

  /** Check the combined NO2 and H2S pathway. */
  @Test
  void combinedPathwayConservesTraceAtoms() {
    checkFlows(false, 5.0);
  }

  /** Check the two-stage SO2 pathway. */
  @Test
  void twoStagePathwayConservesTraceAtoms() {
    checkFlows(true, 5.0);
  }

  /** Check the existing sulfur pathway without nitrogen. */
  @Test
  void nitrogenFreeFeedRetainsTheSulfurPathway() {
    checkFlows(false, 0.0);
  }

  /** A density bypass must clear the preceding dense-phase solve and diagnostics. */
  @Test
  void gasBypassResetsDiagnostics() {
    Stream inlet = feed(1000.0, false, 0.0);
    GibbsReactorCO2 reactor = new GibbsReactorCO2("reactor", inlet);
    reactor.run();
    assertTrue(reactor.hasConverged());
    inlet.setPressure(20.0, "bara");
    inlet.run();
    reactor.run();
    assertTrue(reactor.isReactionSkipped());
    assertFalse(reactor.hasConverged());
    assertTrue(reactor.getElementBalanceErrors().isEmpty());
    SystemInterface out = reactor.getOutletStream().getThermoSystem();
    for (String name : SPECIES) {
      assertEquals(inlet.getThermoSystem().getComponent(name).getz(), out.getComponent(name).getz(), 1.0e-12);
    }
  }
}
