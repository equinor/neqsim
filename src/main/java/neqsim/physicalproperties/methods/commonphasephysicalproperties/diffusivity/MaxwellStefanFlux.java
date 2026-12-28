package neqsim.physicalproperties.methods.commonphasephysicalproperties.diffusivity;

import org.ejml.data.DMatrixRMaj;
import org.ejml.dense.row.CommonOps_DDRM;
import neqsim.thermo.phase.PhaseInterface;

/** Isothermal Maxwell-Stefan transport along one spatial coordinate. Fluxes are molar per unit area and time. */
public final class MaxwellStefanFlux {
  /** Utility class. */
  private MaxwellStefanFlux() {
  }

  /**
   * Solve at constant pressure with fugacity derivatives from system.init(3).
   *
   * @param phase initialized phase with calculated transport
   * @param gradient all mole fraction gradients per metre, summing to zero
   * @param massFrame true for zero total mass flux, false for zero total molar flux
   * @return molar fluxes in mol/(m2 s)
   */
  public static double[] fluid(PhaseInterface phase, double[] gradient, boolean massFrame) {
    int n = phase.getNumberOfComponents();
    if (phase.getInitType() < 3 || gradient.length != n) {
      throw new IllegalArgumentException("Initialize derivatives at level 3 and supply all gradients");
    }
    checkBalance(gradient);
    double[] x = new double[n];
    double[] force = new double[n];
    double[] weights = new double[n];
    double[][] pairs = new double[n][n];
    var props = phase.getPhysicalProperties();
    for (int i = 0; i < n; i++) {
      x[i] = phase.getComponent(i).getx();
      weights[i] = massFrame ? phase.getComponent(i).getMolarMass() : 1;
      for (int j = 0; j < i; j++) {
        pairs[i][j] = props.getDiffusionCoefficient(i, j);
        pairs[j][i] = pairs[i][j];
      }
      if (i < n - 1) {
        for (int j = 0; j < n - 1; j++) {
          force[i] += phase.getReducedThermodynamicFactor(i, j, n - 1) * gradient[j];
        }
        force[n - 1] -= force[i];
      }
    }
    return solve(x, pairs, force, 1e5 / phase.getMolarVolume(), weights, null);
  }

  /**
   * Solve a site-conserving lattice including vacancies as a species.
   *
   * @param fractions site fractions including vacancy
   * @param pairs symmetric exchange diffusivities in m2/s
   * @param forces balanced dimensionless chemical potential gradients weighted by site fraction per metre
   * @param sites site concentration in mol/m3
   * @return site fluxes including vacancy in mol/(m2 s)
   */
  public static double[] lattice(double[] fractions, double[][] pairs, double[] forces, double sites) {
    double[] weights = new double[fractions.length];
    java.util.Arrays.fill(weights, 1);
    return solve(fractions, pairs, forces, sites, weights, null);
  }

  /**
   * Solve for adsorbates exchanging momentum with one another and a stationary solid.
   *
   * @param loading normalized adsorbate fractions
   * @param pairs exchange coefficients at the specified loading in m2/s
   * @param forces loading fractions times gradients of chemical potential divided by RT per metre
   * @param concentration total adsorbed concentration in mol/m3
   * @param mobility species to solid mobilities in m2/s at this loading
   * @return adsorbed fluxes in mol/(m2 s)
   */
  public static double[] surface(double[] loading, double[][] pairs, double[] forces, double concentration,
      double[] mobility) {
    if (mobility == null) {
      throw new IllegalArgumentException("Missing solid friction");
    }
    return solve(loading, pairs, forces, concentration, null, mobility);
  }

  /**
   * Constant-pressure dusty gas model in cylindrical pores without viscous flow.
   *
   * @param x gas mole fractions
   * @param pairs bulk gas diffusivities in m2/s
   * @param gradient mole fraction gradients per metre
   * @param concentration pore gas molarity in mol/m3
   * @param temperature kelvin
   * @param masses molar masses in kg/mol
   * @param radius pore radius in m
   * @param geometry porosity divided by tortuosity factor
   * @return superficial fluxes in mol/(m2 s)
   */
  public static double[] porousGas(double[] x, double[][] pairs, double[] gradient, double concentration,
      double temperature, double[] masses, double radius, double geometry) {
    checkBalance(gradient);
    if (masses.length != x.length || positive(geometry) > 1) {
      throw new IllegalArgumentException("Invalid pore geometry or mass count");
    }
    double[] wall = new double[x.length];
    for (int i = 0; i < x.length; i++) {
      wall[i] = 2 * positive(radius) / 3
          * Math.sqrt(8 * 8.31446261815324 * positive(temperature) / (Math.PI * positive(masses[i])));
    }
    return surface(x, pairs, gradient, concentration * geometry, wall);
  }

  /**
   * Check positive physical quantities.
   *
   * @param value physical input
   * @return validated input
   */
  private static double positive(double value) {
    if (!(value > 0) || !Double.isFinite(value)) {
      throw new IllegalArgumentException("Expected finite positive transport input");
    }
    return value;
  }

  /**
   * Check Gibbs-Duhem or composition balance.
   *
   * @param values gradient vector
   */
  private static void checkBalance(double[] values) {
    double sum = 0;
    double scale = 0;
    for (double value : values) {
      sum += value;
      scale += Math.abs(value);
    }
    if (!Double.isFinite(scale) || Math.abs(sum) > 1e-10 * scale) {
      throw new IllegalArgumentException("Unbalanced gradients");
    }
  }

  /**
   * Assemble pair friction with either a frame constraint or stationary matrix friction.
   *
   * @param x normalized fractions
   * @param pairs pair diffusivities
   * @param force driving forces
   * @param concentration molar concentration
   * @param weights frame weights or null
   * @param wall wall diffusivities or null
   * @return flux vector
   */
  private static double[] solve(double[] x, double[][] pairs, double[] force, double concentration, double[] weights,
      double[] wall) {
    int n = x.length;
    if (n == 0 || pairs.length != n || force.length != n || (wall != null && wall.length != n)) {
      throw new IllegalArgumentException("Inconsistent transport dimensions");
    }
    positive(concentration);
    double sum = 0;
    DMatrixRMaj a = new DMatrixRMaj(n, n);
    DMatrixRMaj rhs = new DMatrixRMaj(n, 1);
    for (int i = 0; i < n; i++) {
      if (pairs[i] == null || pairs[i].length != n || x[i] < 0 || !Double.isFinite(x[i] + force[i])) {
        throw new IllegalArgumentException("Invalid phase vector or pair table");
      }
      sum += x[i];
      rhs.set(i, 0, -concentration * force[i]);
      if (wall != null) {
        a.set(i, i, 1 / positive(wall[i]));
      }
      for (int j = 0; j < i; j++) {
        if (pairs[i][j] != pairs[j][i]) {
          throw new IllegalArgumentException("Asymmetric exchange coefficients");
        }
        double inverse = 1 / positive(pairs[i][j]);
        a.add(i, i, x[j] * inverse);
        a.add(j, j, x[i] * inverse);
        a.set(i, j, -x[i] * inverse);
        a.set(j, i, -x[j] * inverse);
      }
    }
    if (Math.abs(sum - 1) > 1e-9) {
      throw new IllegalArgumentException("Fractions must sum to one");
    }
    if (wall == null) {
      checkBalance(force);
      for (int j = 0; j < n; j++) {
        a.set(n - 1, j, positive(weights[j]));
      }
      rhs.set(n - 1, 0, 0);
    }
    DMatrixRMaj flux = new DMatrixRMaj(n, 1);
    if (!CommonOps_DDRM.solve(a, rhs, flux)) {
      throw new ArithmeticException("Singular Maxwell-Stefan matrix");
    }
    for (double value : flux.data) {
      if (!Double.isFinite(value)) {
        throw new ArithmeticException("Invalid Maxwell-Stefan solution");
      }
    }
    return flux.data;
  }
}
