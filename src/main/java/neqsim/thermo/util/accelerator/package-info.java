/**
 * Batched cubic equation-of-state calculations on flat arrays.
 *
 * <p>
 * {@link neqsim.thermo.util.accelerator.CubicEosBatchFlash} evaluates many independent temperature-pressure points of
 * an SRK or PR fluid in one call. The numerical kernels in {@link neqsim.thermo.util.accelerator.CubicEosKernels} are
 * plain Java without object allocation; {@link neqsim.thermo.util.accelerator.JavaBatchFlashBackend} runs them on one
 * or on all cores.
 * </p>
 */
package neqsim.thermo.util.accelerator;
