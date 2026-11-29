/**
 * Batched cubic equation-of-state calculations with optional TornadoVM (GPU) acceleration.
 *
 * <p>
 * {@link neqsim.thermo.util.accelerator.CubicEosBatchFlash} evaluates many independent temperature-pressure points of
 * an SRK or PR fluid in one call. The numerical kernels in {@link neqsim.thermo.util.accelerator.CubicEosKernels} are
 * plain Java; when TornadoVM and a GPU are present the same kernels are compiled to the device, otherwise they run as
 * ordinary Java code.
 * </p>
 */
package neqsim.thermo.util.accelerator;
