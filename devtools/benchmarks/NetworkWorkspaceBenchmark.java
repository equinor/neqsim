package neqsim.process.equipment.network;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;
import org.ejml.data.DMatrixRMaj;
import org.ejml.dense.row.factory.LinearSolverFactory_DDRM;
import org.ejml.interfaces.linsol.LinearSolverDense;
import org.ojalgo.matrix.decomposition.LU;
import org.ojalgo.matrix.store.R064Store;

/**
 * Single-threaded benchmark of one fresh network per ProcessSystem run. See run_network_workspace.sh.
 * Each fork rotates backend order. All modes retain Gaussian elimination for the 16-node control.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class NetworkWorkspaceBenchmark {
  private static final SystemSrkEos GAS = new SystemSrkEos(298.15, 55);
  private static final ThreadMXBean BEAN = (ThreadMXBean) ManagementFactory.getThreadMXBean();
  private static double ns, bytes;
  private static double[] reference;
  private static double maxPressure, maxFlow, imbalance, maxResidual;
  private static int iterations;

  static {
    GAS.addComponent("methane", 0.90);
    GAS.addComponent("ethane", 0.07);
    GAS.addComponent("propane", 0.03);
    GAS.setMixingRule("classic");
    GAS.init(0);
    GAS.init(1);
  }

  /**
   * Time the entire process run, excluding fixture construction and post-run checks.
   *
   * @param n free nodes
   * @param mode backend index
   * @param audit enable detailed checks outside the measured batches
   */
  private static void run(int n, int mode, boolean audit) {
    BenchmarkSolver.mode = mode;
    BenchmarkSolver.calls = 0;
    BenchmarkSolver.audit = audit;
    LoopedPipeNetwork net = new LoopedPipeNetwork("ring");
    net.setFluidTemplate(GAS.clone());
    net.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    net.setMaxIterations(100);
    net.setTolerance(1);
    net.addSourceNode("0", 55, 18000);
    for (int i = 1; i <= n; i++) {
      if (i == n) {
        net.addSinkNode("" + i, 18000);
      } else {
        net.addJunctionNode("" + i);
      }
      net.addPipe("" + (i - 1), "" + i, "p" + i, 120, 0.25);
      if (i % 4 == 0) {
        net.addPipe("" + (i - 4), "" + i, "q" + i, 525, 0.22);
      }
    }
    ProcessSystem system = new ProcessSystem();
    system.add(net);
    long start = BEAN.getCurrentThreadAllocatedBytes();
    long time = System.nanoTime();
    system.run();
    ns += System.nanoTime() - time;
    bytes += BEAN.getCurrentThreadAllocatedBytes() - start;
    if (!net.isConverged() || !system.solved() || BenchmarkSolver.calls == 0 || !(net.getMaxResidual() <= 1)) {
      throw new AssertionError("Hydraulic convergence failed for size " + n + ", mode " + mode);
    }
    if (reference == null) {
      iterations = net.getIterationCount();
    }
    if (net.getIterationCount() != iterations || BenchmarkSolver.calls != iterations) {
      throw new AssertionError("Newton work changed");
    }
    if (audit) {
      checkSolution(n, mode, net);
    }
  }

  /**
   * Compare all free pressures, flows and nodal balances. Report running maxima over modes.
   *
   * @param n free nodes
   * @param mode backend index
   * @param net solved network
   */
  private static void checkSolution(int n, int mode, LoopedPipeNetwork net) {
    double[] values = new double[n * 3];
    double[] balance = new double[n + 1];
    for (int i = 1; i <= n; i++) {
      values[i - 1] = net.getNodePressure("" + i);
      double flow = net.getPipeFlowRate("p" + i);
      values[n + i - 1] = flow;
      balance[i - 1] -= flow;
      balance[i] += flow;
      if (i % 4 == 0) {
        flow = net.getPipeFlowRate("q" + i);
        values[2 * n + i - 1] = flow;
        balance[i - 4] -= flow;
        balance[i] += flow;
      }
    }
    balance[0] += 18000;
    balance[n] -= 18000;
    for (double value : balance) {
      imbalance = Math.max(imbalance, Math.abs(value));
    }
    if (reference == null) {
      reference = values;
    }
    for (int i = 0; i < values.length; i++) {
      double delta = Math.abs(values[i] - reference[i]);
      if (i < n) {
        maxPressure = Math.max(maxPressure, delta);
      } else {
        maxFlow = Math.max(maxFlow, delta);
      }
    }
    if (!(maxPressure <= 1e-8 && maxFlow <= 1e-6 && imbalance <= 1e-6 && BenchmarkSolver.backward <= 1e-10)) {
      throw new AssertionError("Pressure, flow, mass or linear residual mismatch");
    }
    maxResidual = Math.max(maxResidual, net.getMaxResidual());
    System.out.printf("audit %d %d it %d calls %d nnz %d residual %.3g dp %.3g dq %.3g mass %.3g linear %.3g%n",
        n, mode, iterations, BenchmarkSolver.calls, BenchmarkSolver.nnz, maxResidual, maxPressure, maxFlow,
        imbalance, BenchmarkSolver.backward);
  }

  /**
   * Print per-mode medians of twelve four-run means after twelve warm-up batches.
   *
   * @param args fork offset
   */
  public static void main(String[] args) {
    if (!BEAN.isThreadAllocatedMemoryEnabled()) {
      throw new IllegalStateException("Enable thread allocation measurement");
    }
    int fork = Integer.parseInt(args[0]);
    for (int n : new int[] {16, 48, 128}) {
      reference = null;
      maxPressure = maxFlow = maxResidual = imbalance = BenchmarkSolver.backward = 0;
      for (int mode = 0; mode < 4; mode++) {
        run(n, mode, true);
      }
      double[][] times = new double[4][12];
      double[][] alloc = new double[4][12];
      for (int batch = -12; batch < 12; batch++) {
        for (int slot = 0; slot < 4; slot++) {
          int mode = (batch + slot + 12 + fork) % 4;
          ns = bytes = 0;
          for (int repeat = 0; repeat < 4; repeat++) {
            run(n, mode, false);
          }
          if (batch >= 0) {
            times[mode][batch] = ns / 4;
            alloc[mode][batch] = bytes / 4;
          }
        }
      }
      for (int mode = 0; mode < 4; mode++) {
        Arrays.sort(times[mode]);
        Arrays.sort(alloc[mode]);
        System.out.printf("bench %d %d %.3f %.1f%n", n, mode, (times[mode][5] + times[mode][6]) / 2e6,
            (alloc[mode][5] + alloc[mode][6]) / 2);
      }
    }
  }
}

/** Single-threaded comparison adapter used only in a temporary copy of the hydraulic loop.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class BenchmarkSolver {
  static int mode, calls, nnz;
  static boolean audit;
  static double backward;
  private final int n;
  private NetworkLinearSolver.Workspace candidate;
  private DMatrixRMaj a, b, x;
  private LinearSolverDense<DMatrixRMaj> ej;
  private LU<Double> oj;
  private R064Store oa, ob, ox;

  /**
   * Allocate storage once per Newton loop.
   *
   * @param n free nodes
   */
  BenchmarkSolver(int n) {
    this.n = n;
    if (mode == 1) {
      candidate = new NetworkLinearSolver.Workspace(n);
    } else if (n > 30 && mode == 2) {
      oa = R064Store.FACTORY.make(n, n);
      ob = R064Store.FACTORY.make(n, 1);
      ox = R064Store.FACTORY.make(n, 1);
      oj = LU.R064.make(oa);
    } else if (n > 30 && mode == 3) {
      a = new DMatrixRMaj(n, n);
      b = new DMatrixRMaj(n, 1);
      x = new DMatrixRMaj(n, 1);
      ej = LinearSolverFactory_DDRM.lu(n);
    }
  }

  /**
   * Solve and optionally check the scaled backward error of each row.
   *
   * @param m Schur complement
   * @param r right-hand side
   * @return pressure correction
   */
  double[] solve(double[][] m, double[] r) {
    calls++;
    double[] y;
    if (mode == 1) {
      y = candidate.solve(m, r);
    } else if (mode == 0 || n <= 30) {
      y = NetworkLinearSolver.solve(m, r, n);
    } else {
      y = dense(m, r);
    }
    if (audit) {
      nnz = 0;
      for (int i = 0; i < n; i++) {
        double s = -r[i], scale = Math.abs(s);
        for (int j = 0; j < n; j++) {
          if (Math.abs(m[i][j]) > 1e-30) {
            nnz++;
          }
          s += m[i][j] * y[j];
          scale += Math.abs(m[i][j] * y[j]);
        }
        backward = Math.max(backward, Math.abs(s) / Math.max(scale, 1e-300));
      }
    }
    return y;
  }

  /**
   * Copy values, refactor and return an independent result for either dense library.
   *
   * @param m Schur complement
   * @param r right-hand side
   * @return pressure correction
   */
  private double[] dense(double[][] m, double[] r) {
    if (oj == null) {
      System.arraycopy(r, 0, b.data, 0, n);
      for (int i = 0; i < n; i++) {
        System.arraycopy(m[i], 0, a.data, i * n, n);
      }
      if (!ej.setA(a)) {
        throw new AssertionError("EJML factorization");
      }
      ej.solve(b, x);
      return x.data.clone();
    }
    for (int i = 0; i < n; i++) {
      ob.set(i, 0, r[i]);
      for (int j = 0; j < n; j++) {
        oa.set(i, j, m[i][j]);
      }
    }
    if (!oj.decompose(oa) || !oj.isSolvable()) {
      throw new AssertionError("ojAlgo factorization");
    }
    var z = oj.getSolution(ob, ox);
    double[] y = new double[n];
    for (int i = 0; i < n; i++) {
      y[i] = z.doubleValue(i, 0);
    }
    return y;
  }
}
