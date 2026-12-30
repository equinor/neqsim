package neqsim.process.processmodel.dexpi;

import neqsim.process.engineering.pid.PidSizing;

/**
 * Immutable options for the opt-in native DEXPI 2.0 Plant export path.
 *
 * <p>
 * The default keeps the metadata-only output introduced for controlled provenance. Boundary connectors are emitted only
 * when explicitly requested, so the legacy metadata-free and metadata-only byte paths remain unchanged.
 * </p>
 */
public final class Dexpi20PlantExportOptions {
  /** Supported handling for material streams that cross the exported process boundary. */
  public enum BoundaryConnectionMode {
    /** Preserve the existing writer output without synthesized boundary objects. */
    NONE,
    /** Connect every detected feed and product boundary through a directional off-page connector. */
    EXPLICIT_OFF_PAGE_CONNECTORS
  }

  private final Dexpi20PlantExportMetadata metadata;
  private final BoundaryConnectionMode boundaryConnectionMode;
  private final PidSizing sizing;
  private final DexpiLineList lineList;
  private final boolean specification201;
  private final boolean instrumentation;

  private Dexpi20PlantExportOptions(Builder builder) {
    sizing = builder.sizing;
    lineList = builder.lineList;
    metadata = builder.metadata;
    boundaryConnectionMode = builder.boundaryConnectionMode;
    specification201 = builder.specification201;
    instrumentation = builder.instrumentation;
  }

  /**
   * Starts an export-options definition using controlled DEXPI Plant metadata.
   *
   * @param metadata caller-supplied export provenance and plant identity
   * @return options builder
   */
  public static Builder builder(Dexpi20PlantExportMetadata metadata) {
    return new Builder(metadata);
  }

  /** @return controlled export metadata */
  public Dexpi20PlantExportMetadata getMetadata() {
    return metadata;
  }

  /** @return selected process-boundary handling */
  public BoundaryConnectionMode getBoundaryConnectionMode() {
    return boundaryConnectionMode;
  }

  /** @return whether official DEXPI 2.0.1 semantics are selected */
  public boolean isSpecification201() {
    return specification201;
  }

  /**
   * Gives the compatibility-path options, without metadata, that write equipment and piping only.
   *
   * @return export options
   */
  static Dexpi20PlantExportOptions equipmentAndPipingOnly() {
    return new Dexpi20PlantExportOptions(new Builder().instrumentation(false));
  }

  /** @return whether devices and controllers of the process system are written */
  public boolean isInstrumentation() {
    return instrumentation;
  }

  /** @return declared line data and utility lines, or null */
  public DexpiLineList getLineList() {
    return lineList;
  }

  /** @return current engineering sizing projection, or null */
  public PidSizing getSizing() {
    return sizing;
  }

  /** Builder for {@link Dexpi20PlantExportOptions}. */
  public static final class Builder {
    private final Dexpi20PlantExportMetadata metadata;
    private BoundaryConnectionMode boundaryConnectionMode = BoundaryConnectionMode.NONE;
    private boolean specification201;
    private PidSizing sizing;
    private DexpiLineList lineList;
    private boolean instrumentation = true;

    /**
     * Selects whether measurement devices, controllers and actuators of the process system are written. Turn off when
     * instrumentation comes from a separate design register.
     *
     * @param value true (default) to write them
     * @return this builder
     */
    public Builder instrumentation(boolean value) {
      instrumentation = value;
      return this;
    }

    /**
     * Supplies engineering sizes for the native 2.0.1 path.
     * 
     * @param sizing current case snapshot
     * @return this builder
     */
    public Builder sizing(PidSizing sizing) {
      this.sizing = sizing;
      return this;
    }

    /**
     * Adds declared line numbers, sizes and utility lines.
     *
     * @param value line list, or null for none
     * @return this builder
     */
    public Builder lineList(DexpiLineList value) {
      this.lineList = value;
      return this;
    }

    private Builder() {
      metadata = null;
    }

    private Builder(Dexpi20PlantExportMetadata metadata) {
      if (metadata == null) {
        throw new IllegalArgumentException("metadata must not be null");
      }
      this.metadata = metadata;
    }

    /**
     * Selects how feeds and products crossing the exported process boundary are represented.
     *
     * @param mode boundary handling; never {@code null}
     * @return this builder
     */
    public Builder boundaryConnectionMode(BoundaryConnectionMode mode) {
      if (mode == null) {
        throw new IllegalArgumentException("boundaryConnectionMode must not be null");
      }
      boundaryConnectionMode = mode;
      return this;
    }

    /**
     * Selects genuine DEXPI 2.0.1 model imports and nozzle semantics.
     *
     * @param enabled whether to use the 2.0.1 specification; legacy default is false
     * @return this builder
     */
    public Builder specification201(boolean enabled) {
      specification201 = enabled;
      return this;
    }

    /**
     * Builds immutable export options.
     *
     * @return immutable options
     */
    public Dexpi20PlantExportOptions build() {
      return new Dexpi20PlantExportOptions(this);
    }
  }
}
