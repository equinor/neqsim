package neqsim.process.engineering.calculation;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Set;
import java.util.Map;
import neqsim.process.mechanicaldesign.designstandards.StandardEdition;
import neqsim.process.mechanicaldesign.designstandards.StandardSupportLevel;
import neqsim.process.mechanicaldesign.designstandards.StandardType;

/** Registry of standard-specific kernels exposed through the public engineering workflow. */
public final class EquipmentDesignKernelRegistry {
  /** Explicit implementation lookup status. */
  public enum Status {
    /** An executable kernel is registered. */
    IMPLEMENTED,
    /** No kernel has been adapted to the common API. */
    NOT_IMPLEMENTED
  }

  /** Immutable registry lookup that never represents missing support as an empty success. */
  public static final class Lookup {
    /** Requested standard. */
    private final StandardType standardType;
    /** Kernel implementation status. */
    private final Status status;
    /** Registered kernel, or null when none is available. */
    private final EquipmentDesignKernel<?, ?> kernel;

    /**
     * Creates a registry lookup result.
     *
     * @param standardType requested standard
     * @param status implementation status
     * @param kernel registered kernel, or null when unavailable
     */
    private Lookup(StandardType standardType, Status status, EquipmentDesignKernel<?, ?> kernel) {
      this.standardType = standardType;
      this.status = status;
      this.kernel = kernel;
    }

    /**
     * Gets the requested standard.
     *
     * @return requested standard
     */
    public StandardType getStandardType() {
      return standardType;
    }

    /**
     * Gets the implementation status.
     *
     * @return explicit implementation status
     */
    public Status getStatus() {
      return status;
    }

    /**
     * Checks whether a kernel is registered.
     *
     * @return whether an executable kernel is registered
     */
    public boolean isImplemented() {
      return status == Status.IMPLEMENTED;
    }

    /**
     * Require the registered kernel.
     *
     * @return registered kernel
     * @throws IllegalStateException if the standard has no common kernel
     */
    public EquipmentDesignKernel<?, ?> requireKernel() {
      if (kernel == null) {
        throw new IllegalStateException("No equipment design kernel is implemented for " + standardType.getCode());
      }
      return kernel;
    }

    /**
     * Gets the implementation class name.
     *
     * @return implementation class name, or {@code None} when not implemented
     */
    public String getImplementationClassName() {
      return kernel == null ? "None" : kernel.getClass().getSimpleName();
    }

    /**
     * Gets the registered kernel maturity.
     *
     * @return registered maturity, or {@link StandardSupportLevel#CATALOGUED} when absent
     */
    public StandardSupportLevel getMaturity() {
      return kernel == null ? StandardSupportLevel.CATALOGUED : kernel.maturity();
    }

    /**
     * Check whether the registered kernel implements an explicit edition basis.
     *
     * @param edition requested edition
     * @return {@code true} only when a kernel exists and supports the edition
     */
    public boolean supports(StandardEdition edition) {
      return kernel != null && kernel.supports(edition);
    }
  }

  /** Registered kernels indexed by standard. */
  private static final Map<StandardType, EquipmentDesignKernel<?, ?>> KERNELS;

  static {
    Map<StandardType, EquipmentDesignKernel<?, ?>> kernels = new EnumMap<StandardType, EquipmentDesignKernel<?, ?>>(
        StandardType.class);
    register(kernels, new Api617CompressorDesignKernel());
    register(kernels, new PumpApi610DesignKernel());
    register(kernels, new Api521ReliefDesignKernel());
    register(kernels, new Api526OrificeSelectionKernel());
    register(kernels, new Api12JSeparatorDesignKernel());
    register(kernels, new NorsokM506CorrosionDesignKernel());
    register(kernels, new Iso5167OrificeMeteringKernel());
    register(kernels, new DnvRpC203FatigueDesignKernel());
    register(kernels, new DnvRpF105FreeSpanScreeningKernel());
    register(kernels, new DnvRpF101CorrodedPipelineScreeningKernel());
    register(kernels, new DnvRpF104Co2PipelineEnvelopeScreeningKernel());
    register(kernels, new DnvRpF110GlobalBucklingResponseScreeningKernel());
    register(kernels, new DnvRpF114PipeSoilInteractionScreeningKernel());
    register(kernels, new Api2000TankVentingScreeningKernel());
    register(kernels, new DnvRpF109OnBottomStabilityKernel());
    register(kernels, new DnvStF101PipelineDesignKernel());
    register(kernels, new AsmeB314PipelineDesignKernel());
    register(kernels, new AsmeB318PipelineDesignKernel());
    KERNELS = Collections.unmodifiableMap(kernels);
  }

  /** Prevents instantiation of the registry. */
  private EquipmentDesignKernelRegistry() {
    // Utility class.
  }

  /**
   * Look up a standard-specific kernel.
   *
   * @param standardType standard to inspect
   * @return explicit implemented or not-implemented result
   */
  public static Lookup lookup(StandardType standardType) {
    if (standardType == null) {
      throw new IllegalArgumentException("standardType cannot be null");
    }
    EquipmentDesignKernel<?, ?> kernel = KERNELS.get(standardType);
    return new Lookup(standardType, kernel == null ? Status.NOT_IMPLEMENTED : Status.IMPLEMENTED, kernel);
  }

  /**
   * List standards with an executable common design kernel.
   *
   * @return deterministic immutable standard set
   */
  public static Set<StandardType> getRegisteredStandards() {
    return Collections.unmodifiableSet(EnumSet.copyOf(KERNELS.keySet()));
  }

  /**
   * Registers a kernel under its standard.
   *
   * @param kernels mutable registry under construction
   * @param kernel kernel to register
   */
  private static void register(Map<StandardType, EquipmentDesignKernel<?, ?>> kernels,
      EquipmentDesignKernel<?, ?> kernel) {
    EquipmentDesignKernel<?, ?> previous = kernels.put(kernel.standard(), kernel);
    if (previous != null) {
      throw new IllegalStateException("Duplicate equipment design kernel for " + kernel.standard().getCode());
    }
  }
}
