package neqsim.physicalproperties.methods.liquidphysicalproperties.diffusivity;

import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.StateOfMatter;

/**
 * High-pressure corrected diffusivity model for liquid systems.
 *
 * <p>
 * Scale the base diffusivity by the ratio of the reference and operating liquid densities at fixed composition and
 * temperature. The base model already receives the operating viscosity inputs. This density-only scaling is a screening
 * estimate and requires a liquid root at the reference pressure.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class HighPressureDiffusivity extends Diffusivity {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Reference pressure for low-pressure correlation [bar]. */
  private static final double P_REF = 1.0;

  /** Base diffusivity model for low-pressure calculations. */
  private Diffusivity baseDiffusivityModel;

  /**
   * Constructor for HighPressureDiffusivity.
   *
   * @param liquidPhase a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   */
  public HighPressureDiffusivity(PhysicalProperties liquidPhase) {
    super(liquidPhase);
    // Use Hayduk-Minhas as the base model for hydrocarbons
    this.baseDiffusivityModel = new HaydukMinhasDiffusivity(liquidPhase);
  }

  /**
   * Constructor with custom base model.
   *
   * @param liquidPhase a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   * @param baseModel the low-pressure diffusivity model to use as base
   */
  public HighPressureDiffusivity(PhysicalProperties liquidPhase, Diffusivity baseModel) {
    super(liquidPhase);
    this.baseDiffusivityModel = baseModel;
  }

  /**
   * Set the base diffusivity model for low-pressure calculations.
   *
   * @param baseModel the base diffusivity model
   */
  public void setBaseDiffusivityModel(Diffusivity baseModel) {
    this.baseDiffusivityModel = baseModel;
  }

  /** {@inheritDoc} */
  @Override
  public void setPhase(PhysicalProperties properties) {
    super.setPhase(properties);
    // The superclass constructor calls setPhase before the base model is constructed.
    if (baseDiffusivityModel != null) {
      baseDiffusivityModel.setPhase(properties);
    }
  }

  /** {@inheritDoc} */
  @Override
  public HighPressureDiffusivity clone() {
    HighPressureDiffusivity copy = (HighPressureDiffusivity) super.clone();
    copy.baseDiffusivityModel = baseDiffusivityModel.clone();
    return copy;
  }

  /**
   * Compare EOS densities along the same liquid branch. A flash at the reference pressure could separate the mixture
   * and change the solvent composition, so initialize only the cloned phase.
   *
   * @return reference to operating density ratio, or unity without a comparable low-pressure liquid
   */
  private double calculatePressureCorrectionFactor() {
    PhaseInterface phase = liquidPhase.getPhase();
    if (phase.getPressure() <= P_REF || !StateOfMatter.isLiquid(phase.getType())) {
      return 1.0;
    }
    PhaseInterface reference = phase.clone();
    reference.setPressure(P_REF);
    reference.init(phase.getNumberOfMolesInPhase(), phase.getNumberOfComponents(), 1, phase.getType(), 1.0);
    if (!StateOfMatter.isLiquid(reference.getType())) {
      return 1.0;
    }
    double ratio = reference.getDensity() / phase.getDensity();
    if (!(ratio > 0.0) || !Double.isFinite(ratio)) {
      throw new IllegalStateException("Invalid liquid density ratio for high-pressure diffusivity");
    }
    return Math.min(1.0, ratio);
  }

  /** {@inheritDoc} */
  @Override
  public double calcBinaryDiffusionCoefficient(int i, int j, int method) {
    // Get low-pressure diffusion coefficient from base model
    double D0 = baseDiffusivityModel.calcBinaryDiffusionCoefficient(i, j, method);

    // Apply pressure correction
    double correctionFactor = calculatePressureCorrectionFactor();
    binaryDiffusionCoefficients[i][j] = D0 * correctionFactor;

    return binaryDiffusionCoefficients[i][j];
  }

  /** {@inheritDoc} */
  @Override
  public double[][] calcDiffusionCoefficients(int binaryDiffusionCoefficientMethod, int multicomponentDiffusionMethod) {
    // First calculate base diffusion coefficients
    baseDiffusivityModel.calcDiffusionCoefficients(binaryDiffusionCoefficientMethod, multicomponentDiffusionMethod);

    // Then apply pressure correction to all
    double correctionFactor = calculatePressureCorrectionFactor();

    for (int i = 0; i < liquidPhase.getPhase().getNumberOfComponents(); i++) {
      for (int j = 0; j < liquidPhase.getPhase().getNumberOfComponents(); j++) {
        binaryDiffusionCoefficients[i][j] = baseDiffusivityModel.getMaxwellStefanBinaryDiffusionCoefficient(i, j)
            * correctionFactor;
      }
    }

    return binaryDiffusionCoefficients;
  }

  /**
   * Get the pressure correction factor that was applied.
   *
   * @return the correction factor (0 to 1)
   */
  public double getPressureCorrectionFactor() {
    return calculatePressureCorrectionFactor();
  }
}
