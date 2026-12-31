package neqsim.thermo.util.gerg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.function.DoubleUnaryOperator;
import org.junit.jupiter.api.Test;
import org.netlib.util.doubleW;

/**
 * The analytical mole-number derivatives of the multi-fluid models against differences of the residual Helmholtz energy
 * that the kernels return, which do not pass through the derivative code.
 */
class MultiFluidResidualDerivativesTest {
  /** Step of the finite differences, in mole, kelvin over kelvin and volume over volume. */
  private static final double STEP = 5.0e-4;

  /** A mixture with lumped, absent and unmapped components, on a kernel. */
  private static final class Mixture {
    private final MultiFluidKernel kernel;
    private final int[] fluid;
    private final double[] moles;
    private final double temperature;
    private final double volume;

    Mixture(MultiFluidKernel kernel, int[] fluid, double[] moles, double temperature, double density) {
      this.kernel = kernel;
      this.fluid = fluid;
      this.moles = moles;
      this.temperature = temperature;
      double total = 0.0;
      for (double amount : moles) {
        total += amount;
      }
      this.volume = total / density;
    }

    /** Residual Helmholtz energy over RT at a state, straight from the kernel. */
    double helmholtz(double[] amounts, double kelvin, double litres) {
      double[] composition = new double[kernel.reducingTemperatureWeights().length];
      double total = 0.0;
      double mapped = 0.0;
      for (int i = 0; i < amounts.length; i++) {
        total += amounts[i];
        if (fluid[i] > 0) {
          composition[fluid[i]] += amounts[i];
          mapped += amounts[i];
        }
      }
      for (int g = 0; g < composition.length; g++) {
        composition[g] /= mapped;
      }
      doubleW[][] work = new doubleW[4][4];
      for (int i = 0; i < 4; i++) {
        for (int j = 0; j < 4; j++) {
          work[i][j] = new doubleW(0.0);
        }
      }
      kernel.residual(kelvin, total / litres, composition, work);
      return total * work[0][0].val;
    }

    MultiFluidResidualDerivatives derivatives(double[] amounts, double kelvin, double litres) {
      double total = 0.0;
      for (double amount : amounts) {
        total += amount;
      }
      return MultiFluidResidualDerivatives.evaluate(kernel, kelvin, total / litres, fluid, amounts);
    }

    double[] with(int component, double change) {
      double[] amounts = moles.clone();
      amounts[component] += change;
      return amounts;
    }
  }

  /** Fourth-order derivative; one-sided where the variable cannot go below its value. */
  private static double derivative(DoubleUnaryOperator function, boolean atLowerBound) {
    if (atLowerBound) {
      // The pair terms of the reducing functions vary over the amount of the least abundant partner.
      double step = 0.1 * STEP;
      return (-25.0 * function.applyAsDouble(0.0) + 48.0 * function.applyAsDouble(step)
          - 36.0 * function.applyAsDouble(2.0 * step) + 16.0 * function.applyAsDouble(3.0 * step)
          - 3.0 * function.applyAsDouble(4.0 * step)) / (12.0 * step);
    }
    return (function.applyAsDouble(-2.0 * STEP) - 8.0 * function.applyAsDouble(-STEP)
        + 8.0 * function.applyAsDouble(STEP) - function.applyAsDouble(2.0 * STEP)) / (12.0 * STEP);
  }

  private static void close(double expected, double actual, String label) {
    assertEquals(expected, actual, 2.0e-7 * Math.max(1.0, Math.abs(expected)), label);
  }

  private static void check(String model, Mixture mixture) {
    MultiFluidResidualDerivatives analytical = mixture.derivatives(mixture.moles, mixture.temperature, mixture.volume);
    int components = mixture.moles.length;
    for (int i = 0; i < components; i++) {
      final int component = i;
      boolean absent = mixture.moles[i] == 0.0;
      String label = model + " component " + i;
      close(derivative(h -> mixture.helmholtz(mixture.with(component, h), mixture.temperature, mixture.volume), absent),
          analytical.getdFdN(i), label + " dF/dn");
      close(derivative(
          h -> mixture.derivatives(mixture.moles, mixture.temperature * (1.0 + h), mixture.volume).getdFdN(component),
          false) / mixture.temperature, analytical.getdFdNdT(i), label + " d2F/dndT");
      close(derivative(
          h -> mixture.derivatives(mixture.moles, mixture.temperature, mixture.volume * (1.0 + h)).getdFdN(component),
          false), analytical.getdFdNdlnV(i), label + " V d2F/dndV");
      double homogeneity = analytical.getdFdNdlnV(i);
      for (int j = 0; j < components; j++) {
        final int other = j;
        close(derivative(
            h -> mixture.derivatives(mixture.with(other, h), mixture.temperature, mixture.volume).getdFdN(component),
            mixture.moles[j] == 0.0), analytical.getdFdNdN(i, j), label + " d2F/dndn " + j);
        assertEquals(analytical.getdFdNdN(i, j), analytical.getdFdNdN(j, i), 0.0, label + " symmetry " + j);
        homogeneity += mixture.moles[j] * analytical.getdFdNdN(i, j);
      }
      // dF/dn is homogeneous of degree zero in the mole numbers and the volume.
      assertEquals(0.0, homogeneity, 1.0e-11, label + " Euler identity");
    }
    assertEquals(analytical.getdFdN(0) - Math.log(analytical.getCompressibility()),
        analytical.getLogFugacityCoefficient(0), 0.0, model + " fugacity coefficient");
  }

  /**
   * Methane, ethane (departure function with methane), carbon dioxide, two components lumped as n-hexane, one component
   * the model has no fluid for and an absent hydrogen, as a liquid-like and a gas-like state.
   */
  private static void checkNaturalGas(String model, GERG2008 kernel) {
    kernel.SetupGERG();
    int[] fluid = {1, 4, 3, 10, 10, 0, 15};
    double[] moles = {0.70, 0.10, 0.08, 0.04, 0.03, 0.05, 0.0};
    check(model + " dense", new Mixture(kernel.multiFluidKernel(), fluid, moles, 250.0, 14.0));
    check(model + " dilute", new Mixture(kernel.multiFluidKernel(), fluid, moles, 320.0, 1.5));
  }

  @Test
  void gerg2008() {
    checkNaturalGas("GERG-2008", new GERG2008());
  }

  @Test
  void gerg2008HydrogenVariant() {
    GERG2008H2 kernel = new GERG2008H2();
    checkNaturalGas("GERG-2008-H2", kernel);
    int[] fluid = {15, 1, 2, 3, 17};
    double[] moles = {0.40, 0.25, 0.10, 0.15, 0.10};
    check("GERG-2008-H2 all pairs", new Mixture(kernel.multiFluidKernel(), fluid, moles, 320.0, 8.0));
  }

  @Test
  void gerg2008AmmoniaVariant() {
    GERG2008NH3 kernel = new GERG2008NH3();
    kernel.SetupGERG();
    // Ammonia with argon and hydrogen, whose departure functions lie outside the tables of the base model.
    int[] fluid = {22, 21, 15, 2, 1};
    double[] moles = {0.55, 0.15, 0.10, 0.15, 0.05};
    check("GERG-2008-NH3 dense", new Mixture(kernel.multiFluidKernel(), fluid, moles, 300.0, 20.0));
    check("GERG-2008-NH3 dilute", new Mixture(kernel.multiFluidKernel(), fluid, moles, 400.0, 1.0));
  }

  @Test
  void eosCg() {
    EOSCGModel kernel = new EOSCGModel();
    kernel.SetupEOSCG();
    int[] fluid = {3, 2, 16, 21, 22, 18, 0, 17};
    double[] moles = {0.80, 0.05, 0.03, 0.03, 0.03, 0.02, 0.04, 0.0};
    check("EOS-CG dense", new Mixture(kernel.multiFluidKernel(), fluid, moles, 260.0, 20.0));
    check("EOS-CG dilute", new Mixture(kernel.multiFluidKernel(), fluid, moles, 330.0, 1.5));
  }
}
