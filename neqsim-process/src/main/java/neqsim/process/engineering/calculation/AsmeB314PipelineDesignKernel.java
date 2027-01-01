package neqsim.process.engineering.calculation;

import neqsim.process.mechanicaldesign.designstandards.StandardType;

/**
 * B31.4 straight liquid-pipeline screening with explicit project-supplied factors.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class AsmeB314PipelineDesignKernel extends AsmePipelineDesignKernel {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /** Creates the liquid-pipeline equation adapter. */
  public AsmeB314PipelineDesignKernel() {
  }

  /** {@inheritDoc} */
  @Override
  public StandardType standard() {
    return StandardType.ASME_B31_4;
  }

  /** {@inheritDoc} */
  @Override
  public String getMethod() {
    return "asme-b31-4-explicit-factor-pipeline-screening";
  }
}
