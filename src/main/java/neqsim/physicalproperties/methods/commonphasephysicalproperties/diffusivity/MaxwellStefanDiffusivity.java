package neqsim.physicalproperties.methods.commonphasephysicalproperties.diffusivity;

import java.util.Arrays;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;

/**
 * Opt-in symmetric Maxwell-Stefan pairs in m2/s. No thermodynamic factor is applied.
 * Bind to PhysicalProperties.diffusivityCalc and recalculate after changing state.
 */
public final class MaxwellStefanDiffusivity extends Diffusivity {
  private static final long serialVersionUID = 1L;
  private final String[] names;
  private final double[] self;
  private final double[][] prefactor;
  private final double[][] activation;
  private boolean valid;

  /**
   * Capture component order and protect calibrated data from caller mutation.
   *
   * @param properties phase properties
   * @param self mixture self diffusivities or null
   * @param prefactor pair prefactors or null
   * @param activation pair activation energies or null
   */
  private MaxwellStefanDiffusivity(PhysicalProperties properties, double[] self, double[][] prefactor,
      double[][] activation) {
    super(properties);
    names = new String[properties.getPhase().getNumberOfComponents()];
    for (int i = 0; i < names.length; i++) {
      names[i] = properties.getPhase().getComponent(i).getComponentName();
    }
    this.self = self == null ? null : self.clone();
    this.prefactor = copyCoefficientMatrix(prefactor);
    this.activation = copyCoefficientMatrix(activation);
    calcDiffusionCoefficients(0, 0);
  }

  /**
   * Estimate gas pairs with a hard-sphere contact correction to Chapman-Enskog.
   *
   * @param properties gas properties with initialized EOS compressibility
   * @return calculated model
   */
  public static MaxwellStefanDiffusivity denseGas(PhysicalProperties properties) {
    return new MaxwellStefanDiffusivity(properties, null, null, null);
  }

  /**
   * Apply multicomponent Darken mixing with fixed mixture self diffusivities.
   *
   * @param properties mixture properties
   * @param selfDiffusion positive self diffusivities in phase order (m2/s)
   * @return calculated model
   */
  public static MaxwellStefanDiffusivity darken(PhysicalProperties properties, double... selfDiffusion) {
    if (selfDiffusion == null || selfDiffusion.length != properties.getPhase().getNumberOfComponents()) {
      throw new IllegalArgumentException("Supply one self diffusivity per component");
    }
    return new MaxwellStefanDiffusivity(properties, selfDiffusion, null, null);
  }

  /**
   * Evaluate calibrated Arrhenius exchange coefficients for a solid including any explicit matrix species.
   *
   * @param properties solid properties
   * @param d0 symmetric pair prefactors (m2/s), diagonal ignored
   * @param energy symmetric activation energies (J/mol), diagonal ignored
   * @return calculated model
   */
  public static MaxwellStefanDiffusivity solid(PhysicalProperties properties, double[][] d0, double[][] energy) {
    int n = properties.getPhase().getNumberOfComponents();
    if (d0 == null || energy == null || d0.length != n || energy.length != n) {
      throw new IllegalArgumentException("Supply square pair tables");
    }
    for (int i = 0; i < n; i++) {
      if (d0[i] == null || energy[i] == null || d0[i].length != n || energy[i].length != n) {
        throw new IllegalArgumentException("Invalid pair row " + i);
      }
      for (int j = 0; j < i; j++) {
        if (d0[i][j] != d0[j][i] || energy[i][j] != energy[j][i] || energy[i][j] < 0) {
          throw new IllegalArgumentException("Require symmetric pairs and nonnegative activation energies");
        }
      }
    }
    return new MaxwellStefanDiffusivity(properties, null, d0, energy);
  }

  /**
   * Reject invalid transport inputs and underflow.
   *
   * @param value physical quantity
   * @return finite positive value
   */
  private static double positive(double value) {
    if (!(value > 0) || !Double.isFinite(value)) {
      throw new IllegalArgumentException("Invalid transport value " + value);
    }
    return value;
  }

  /** {@inheritDoc} */
  @Override
  public double[][] calcDiffusionCoefficients(int binaryMethod, int multiMethod) {
    valid = false;
    PhaseInterface state = phase.getPhase();
    int n = names.length;
    if (state.getNumberOfComponents() != n) {
      throw new IllegalArgumentException("Component count changed");
    }
    double sum = 0;
    double inverse = 0;
    for (int i = 0; i < n; i++) {
      double x = state.getComponent(i).getx();
      if (!names[i].equals(state.getComponent(i).getComponentName()) || !Double.isFinite(x) || x < 0) {
        throw new IllegalArgumentException("Invalid composition or component order");
      }
      sum += x;
      if (self != null) {
        inverse += x / positive(self[i]);
      }
      Arrays.fill(binaryDiffusionCoefficients[i], 0);
    }
    if (Math.abs(sum - 1) > 1e-8) {
      throw new IllegalArgumentException("Expected normalized fractions");
    }
    double rt = 8.31446261815324 * positive(state.getTemperature());
    if (self == null && prefactor == null) {
      calculateGas(state, rt);
    } else {
      for (int i = 0; i < n; i++) {
        for (int j = 0; j < i; j++) {
          double pair = self != null ? self[i] * self[j] * inverse
              : prefactor[i][j] * Math.exp(-activation[i][j] / rt);
          binaryDiffusionCoefficients[i][j] = positive(pair);
          binaryDiffusionCoefficients[j][i] = pair;
        }
      }
    }
    valid = true;
    calcEffectiveDiffusionCoefficients();
    return binaryDiffusionCoefficients;
  }

  /**
   * Evaluate BMCSL contact values with Lennard-Jones diameters in angstroms.
   *
   * @param state gas state
   * @param rt molar thermal energy (J/mol)
   */
  private void calculateGas(PhaseInterface state, double rt) {
    var gas = new neqsim.physicalproperties.methods.gasphysicalproperties.diffusivity.Diffusivity(phase);
    gas.setUseDiffusionLJOverride(true);
    double z = positive(state.getZ());
    double scale = Math.PI / 6 * 6.02214076e-7 * positive(state.getPressure()) * 1e5 / (z * rt);
    double second = 0;
    double packing = 0;
    for (int i = 0; i < names.length; i++) {
      double diameter = positive(gas.binaryMolecularDiameter[i][i]);
      double term = scale * state.getComponent(i).getx() * diameter * diameter;
      second += term;
      packing += term * diameter;
    }
    if (packing >= 0.49) {
      throw new IllegalArgumentException("Outside hard-sphere fluid range");
    }
    double free = 1 - packing;
    for (int i = 0; i < names.length; i++) {
      for (int j = 0; j < i; j++) {
        double ratio = second * gas.binaryMolecularDiameter[i][i] * gas.binaryMolecularDiameter[j][j]
            / (gas.binaryMolecularDiameter[i][j] * free);
        double contact = (1 + 1.5 * ratio + 0.5 * ratio * ratio) / free;
        double pair = positive(gas.calcBinaryDiffusionCoefficient(i, j, 0) * z / contact);
        binaryDiffusionCoefficients[i][j] = pair;
        binaryDiffusionCoefficients[j][i] = pair;
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public double calcBinaryDiffusionCoefficient(int i, int j, int method) {
    return calcDiffusionCoefficients(method, 0)[i][j];
  }

  /** {@inheritDoc} */
  @Override
  public void calcEffectiveDiffusionCoefficients() {
    for (int i = 0; i < names.length; i++) {
      double other = 0;
      double resistance = 0;
      for (int j = 0; j < names.length; j++) {
        if (i != j) {
          double fraction = phase.getPhase().getComponent(j).getx();
          other += fraction;
          resistance += fraction / getMaxwellStefanBinaryDiffusionCoefficient(i, j);
        }
      }
      effectiveDiffusionCoefficient[i] = other == 0 ? 0 : other / resistance;
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getEffectiveDiffusionCoefficient(int i) {
    if (!valid) {
      throw new IllegalStateException("Invalid transport state");
    }
    return effectiveDiffusionCoefficient[i];
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxwellStefanBinaryDiffusionCoefficient(int i, int j) {
    if (!valid) {
      throw new IllegalStateException("Recalculate transport after correcting the phase inputs");
    }
    return binaryDiffusionCoefficients[i][j];
  }

  /** {@inheritDoc} */
  @Override
  public double getFickBinaryDiffusionCoefficient(int i, int j) {
    throw new UnsupportedOperationException("Apply the thermodynamic factor in the multicomponent flux model");
  }
}
