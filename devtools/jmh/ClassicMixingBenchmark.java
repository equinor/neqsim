package neqsim.bench;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Separates the classical attraction sum from a complete pressure-changing TP flash.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
@State(Scope.Thread)
public class ClassicMixingBenchmark {
  /** Equation of state. */
  @Param({"SRK", "PR"})
  public String eos;

  /** Number of components including synthetic oil cuts. */
  @Param({"5", "20", "50", "100"})
  public int size;

  private SystemInterface fluid;
  private ThermodynamicOperations operations;
  private PhaseInterface phase;
  private boolean high;

  /** Initialize the fluid outside timed operations. Cut molar masses are in kg/mol. */
  @Setup
  public void setup() {
    fluid = "SRK".equals(eos) ? new SystemSrkEos(300.0, 40.0) : new SystemPrEos(300.0, 40.0);
    fluid.addComponent("methane", 0.70);
    fluid.addComponent("ethane", 0.10);
    fluid.addComponent("propane", 0.08);
    fluid.addComponent("n-butane", 0.04);
    fluid.addComponent("n-heptane", 0.08);
    for (int i = 5; i < size; i++) {
      fluid.addTBPfraction("cut" + i, 0.1 / (size - 5), 0.11 + 0.003 * i, 0.72 + 0.002 * i);
    }
    fluid.setMixingRule(2);
    operations = new ThermodynamicOperations(fluid);
    operations.TPflash();
    phase = fluid.getPhase(0);
    if (phase.getNumberOfComponents() != size) {
      throw new IllegalStateException("Unexpected component count");
    }
  }

  /**
   * Evaluate the initialized phase at fixed conditions.
   *
   * @return extensive attraction parameter
   */
  @Benchmark
  public double attraction() {
    return phase.calcA(phase, 300.0, 40.0, size);
  }

  /**
   * Alternate pressure in bara so a settled state cannot satisfy the next call.
   *
   * @return phase fraction
   */
  @Benchmark
  public double flash() {
    high = !high;
    fluid.setPressure(high ? 41.0 : 40.0);
    operations.TPflash();
    return fluid.getBeta();
  }
}
