package neqsim.process.engineering.calculation;

import neqsim.process.mechanicaldesign.designstandards.StandardType;

/**
 * B31.8 straight gas-pipeline screening with explicit project-supplied factors.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class AsmeB318PipelineDesignKernel extends AsmePipelineDesignKernel {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /** Creates the gas-pipeline equation adapter. */
  public AsmeB318PipelineDesignKernel() {
  }

  /** {@inheritDoc} */
  @Override
  public StandardType standard() {
    return StandardType.ASME_B31_8;
  }

  /** {@inheritDoc} */
  @Override
  public String getMethod() {
    return "asme-b31-8-explicit-factor-pipeline-screening";
  }
}
