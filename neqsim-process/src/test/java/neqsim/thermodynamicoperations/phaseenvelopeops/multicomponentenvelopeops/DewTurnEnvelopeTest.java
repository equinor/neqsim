package neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Lean gas with a C10 tail from Example 2 of the gas-quality notebook (EvenSol/NeqSim-Colab issue 459).
 *
 * @author EvenSol
 * @version 1.0
 */
class DewTurnEnvelopeTest {
  /**
   * Use the original molar amounts, including the trace aromatic components.
   *
   * @param gas empty system with the desired equation of state
   * @return configured feed
   */
  private SystemInterface feed(SystemInterface gas) {
    gas.addComponent("nitrogen", 1.50384);
    gas.addComponent("CO2", 0.52954);
    gas.addComponent("methane", 92.83035);
    gas.addComponent("ethane", 3.49704);
    gas.addComponent("propane", 0.41822);
    gas.addComponent("i-butane", 0.38005);
    gas.addComponent("n-butane", 0.05820);
    gas.addComponent("22-dim-C3", 0.00516);
    gas.addComponent("i-pentane", 0.06206);
    gas.addComponent("n-pentane", 0.01583);
    gas.addComponent("c-C5", 0.02576);
    gas.addComponent("22-dim-C4", 0.00932);
    gas.addComponent("23-dim-C4", 0.01802);
    gas.addComponent("2-m-C5", 0.04378);
    gas.addComponent("3-m-C5", 0.02524);
    gas.addComponent("n-hexane", 0.00697);
    gas.addComponent("benzene", 0.00067);
    gas.addComponent("c-hexane", 0.24640);
    gas.addComponent("n-heptane", 0.04228);
    gas.addComponent("toluene", 0.00177);
    gas.addComponent("c-C7", 0.19306);
    gas.addComponent("n-octane", 0.01238);
    gas.addComponent("m-Xylene", 0.01316);
    gas.addComponent("c-C8", 0.00339);
    gas.addComponent("n-nonane", 0.00759);
    gas.addComponent("nC10", 0.00019);
    if (gas instanceof SystemUMRPRUMCEos) {
      gas.setMixingRule("HV", "UNIFAC_UMRPRU");
    } else {
      gas.setMixingRule("classic");
    }
    return gas;
  }

  /**
   * Verify the retained prefix, including the warm side against independent saturation flashes.
   *
   * @throws Exception if a dew-temperature flash fails
   */
  @Tag("slow")
  @Test
  void retainsDewBranchWithoutClaimingClosure() throws Exception {
    SystemInterface gas = feed(new SystemUMRPRUMCEos(298.15, 1.01325));
    ThermodynamicOperations ops = new ThermodynamicOperations(gas);
    PTPhaseEnvelopeMichelsen trace = ops.calcPTphaseEnvelopeUntilDewTurn();
    assertTrue(trace.isStoppedAtDewTurn());
    assertFalse(trace.isEnvelopeClosed());
    assertEquals(0, trace.getNumberOfCriticalPoints());
    assertEquals(298.15, gas.getTemperature(), 1e-10);
    assertEquals(1.01325, gas.getPressure(), 1e-10);
    for (String key : new String[] {"criticalPoint1", "cricondentherm", "cricondenbar", "cricondenthermX",
        "cricondenthermY", "cricondenbarX", "cricondenbarY"}) {
      assertTrue(Arrays.stream(ops.get(key)).allMatch(Double::isNaN), key);
    }
    assertEquals(1, ops.getEnvelopeSegments().size());
    EnvelopeSegment dew = ops.getEnvelopeSegments().get(0);
    assertEquals(EnvelopeSegment.PhaseType.DEW, dew.getPhaseType());
    double[] t = dew.getTemperatures();
    double[] p = dew.getPressures();
    int last = dew.size() - 1;
    assertEquals(195.29, t[last], 0.2);
    assertEquals(64.72, p[last], 0.5);
    assertEquals(315.82, Arrays.stream(t).max().getAsDouble(), 0.05);
    assertEquals(142.01, Arrays.stream(p).max().getAsDouble(), 0.1);
    for (double target : new double[] {50.0, 120.0, 140.0}) {
      int i = 0;
      while (i < last && p[i + 1] > p[i] && Math.abs(p[i + 1] - target) < Math.abs(p[i] - target)) {
        i++;
      }
      assertEquals(target, p[i], 6.0);
      SystemInterface sample = gas.clone();
      sample.setPressure(p[i]);
      sample.setTemperature(303.15);
      new ThermodynamicOperations(sample).dewPointTemperatureFlash();
      assertEquals(t[i], sample.getTemperature(), 1e-3);
    }

    // The full trace continues past the turn and reaches the pressure limit on an open dew line.
    ops.calcPTphaseEnvelope();
    PTPhaseEnvelopeMichelsen full = (PTPhaseEnvelopeMichelsen) ops.getOperation();
    assertTrue(full.isDewLineOpen());
    assertFalse(full.isEnvelopeClosed());
    assertFalse(full.isStoppedAtDewTurn());
    assertEquals(315.82, ops.get("cricondentherm")[0], 0.05);
    assertTrue(Arrays.stream(ops.get("cricondenbar")).allMatch(Double::isNaN));
    double[] fullT = ops.get("dewT");
    double[] fullP = ops.get("dewP");
    assertArrayEquals(t, Arrays.copyOf(fullT, t.length), 1e-7);
    assertArrayEquals(p, Arrays.copyOf(fullP, p.length), 1e-7);
    assertTrue(fullT[last + 1] > t[last] && fullP[last + 1] > p[last]);

    // Reusing the tracer must clear the partial flag and respect the caller's pressure limit.
    trace.setMaxPressure(10.0);
    assertThrows(IllegalStateException.class, trace::runUntilDewTurn);
    assertFalse(trace.isStoppedAtDewTurn());
    assertFalse(trace.isEnvelopeClosed());
  }

  /** Ordinary single-coordinate extrema leave both branches intact. */
  @Test
  void preservesSrkAndPrTraces() {
    for (SystemInterface model : new SystemInterface[] {new SystemSrkEos(298.15, 1.01325),
        new SystemPrEos(298.15, 1.01325)}) {
      SystemInterface gas = feed(model);
      ThermodynamicOperations full = new ThermodynamicOperations(gas.clone());
      full.calcPTphaseEnvelope();
      ThermodynamicOperations ops = new ThermodynamicOperations(gas);
      PTPhaseEnvelopeMichelsen trace = ops.calcPTphaseEnvelopeUntilDewTurn();
      assertFalse(trace.isStoppedAtDewTurn());
      assertTrue(trace.isEnvelopeClosed());
      for (String key : new String[] {"dewT", "dewP", "bubT", "bubP", "cricondentherm", "cricondenbar"}) {
        assertArrayEquals(full.get(key), ops.get(key), 1e-8, key);
      }
    }
  }
}
