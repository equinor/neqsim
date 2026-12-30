package neqsim.process.equipment.adsorber;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Multi-bed Pressure-Swing-Adsorption (PSA) cascade for continuous H2 purification.
 *
 * <p>
 * Industrial H2-PSA skids never use a single bed: a Skarstrom-style 2-bed unit gives only batch production, while
 * modern hydrogen plants deploy 4-, 6-, 8-, 10- or 12-bed cascades to (a) deliver continuous product flow and (b)
 * recover more H2 via co-current pressure-equalisation steps.
 * </p>
 *
 * <p>
 * This class is a screening-level, time-averaged wrapper around a template {@link PressureSwingAdsorptionBed}. Recovery
 * is a specified factor with a configuration uplift and a 0.93 cap, not a cycle-resolved prediction:
 * </p>
 * <ol>
 * <li>The complete feed is evaluated by one template bed; the number of beds is used for the configured recovery
 * uplift, not an explicit feed split or individual bed inventory.</li>
 * <li>The template predicts a product purity and applies the cascade-level recovery target to its hydrogen flow.</li>
 * <li>Recovery improves with bed count because more beds allow more pressure-equalisation steps. The cascade applies a
 * configuration-dependent uplift on top of the single-bed recovery target; see {@link CascadeConfiguration} for the
 * bed-count → number-of-equalisations mapping.</li>
 * <li>Purity is taken from the single-bed simulation — equalisation primarily affects recovery (less H2 vented with
 * tail), not the product purity which is set by sorbent selectivity.</li>
 * </ol>
 *
 * <p>
 * References:
 * </p>
 * <ul>
 * <li>Yang, R.T. <em>Adsorbents: Fundamentals and Applications</em>. Wiley, 2003 — ch. 7.</li>
 * <li>Ruthven, D.M., Farooq, S., Knaebel, K.S. <em>Pressure Swing Adsorption</em>. VCH, 1994.</li>
 * <li>Sircar, S. "Pressure swing adsorption". <em>Ind. Eng. Chem. Res.</em> 41 (2002) 1389-1392.</li>
 * <li>Voss, C. "Applications of pressure swing adsorption technology". <em>Adsorption</em> 11 (2005) 527-529.</li>
 * </ul>
 *
 * <p>
 * The unit has two outlets: the cycle-averaged H2 product ({@link #getOutletStream()}) and the tail gas
 * ({@link #getTailGasStream()}), which normally goes to the SMR furnace as fuel. Both stream objects are created when
 * the feed is connected and stay the same in every run. Other units can therefore be connected to them before the first
 * run.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class PSACascade extends TwoPortEquipment {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Logger for this class. */
  private static final Logger logger = LogManager.getLogger(PSACascade.class);

  /**
   * Standard industrial PSA cascade configurations and their recovery-uplift maps.
   *
   * <p>
   * Recovery uplift is added to the per-bed recovery target to model the additional H2 captured back into the product
   * during pressure-equalisation steps. Public data on industrial PSA skids (Linde, Air Products, Air Liquide) and the
   * references above support the following bracketing:
   * </p>
   *
   * <table>
   * <caption>Bed-count -&gt; pressure-equalisations and cycle-averaged recovery uplift</caption>
   * <tr>
   * <th>Beds</th>
   * <th>Pressure equalisations</th>
   * <th>Recovery uplift</th>
   * </tr>
   * <tr>
   * <td>2</td>
   * <td>0</td>
   * <td>0.00</td>
   * </tr>
   * <tr>
   * <td>4</td>
   * <td>1</td>
   * <td>+0.05</td>
   * </tr>
   * <tr>
   * <td>6</td>
   * <td>2</td>
   * <td>+0.08</td>
   * </tr>
   * <tr>
   * <td>8</td>
   * <td>3</td>
   * <td>+0.10</td>
   * </tr>
   * <tr>
   * <td>10</td>
   * <td>4</td>
   * <td>+0.11</td>
   * </tr>
   * <tr>
   * <td>12</td>
   * <td>5</td>
   * <td>+0.12</td>
   * </tr>
   * </table>
   *
   * <p>
   * This screening model caps the configured recovery target at 0.93; this is not a universal industrial limit.
   * </p>
   */
  public enum CascadeConfiguration {
    /** Two-bed Skarstrom cycle — batch operation only, no equalisations. */
    BEDS_2(2, 0, 0.00),
    /** Four-bed cycle with 1 PEQ step — entry-level continuous operation. */
    BEDS_4(4, 1, 0.05),
    /** Six-bed cycle with 2 PEQ steps — common SMR-plant configuration. */
    BEDS_6(6, 2, 0.08),
    /** Eight-bed cycle with 3 PEQ steps — high-recovery configuration. */
    BEDS_8(8, 3, 0.10),
    /** Ten-bed cycle with 4 PEQ steps — large refinery / blue-H2 plants. */
    BEDS_10(10, 4, 0.11),
    /** Twelve-bed cycle with 5 PEQ steps — Polybed-style maximum recovery. */
    BEDS_12(12, 5, 0.12);

    private final int beds;
    private final int equalisations;
    private final double recoveryUplift;

    CascadeConfiguration(int beds, int equalisations, double recoveryUplift) {
      this.beds = beds;
      this.equalisations = equalisations;
      this.recoveryUplift = recoveryUplift;
    }

    /**
     * Get the number of beds in the cascade.
     *
     * @return number of beds
     */
    public int getBeds() {
      return beds;
    }

    /**
     * Get the number of pressure-equalisation steps per cycle.
     *
     * @return number of pressure-equalisation steps
     */
    public int getEqualisations() {
      return equalisations;
    }

    /**
     * Get the recovery uplift added to the single-bed recovery target.
     *
     * @return recovery uplift (dimensionless)
     */
    public double getRecoveryUplift() {
      return recoveryUplift;
    }
  }

  /** Ceiling on the configured cascade-level screening recovery target. */
  private static final double MAX_RECOVERY = 0.93;

  /** Advisory upper end of the typical feed velocity range cited in Colab issue 978 (m/s), not a design limit. */
  private static final double ADVISORY_FEED_VELOCITY_M_S = 0.5;

  /** Cascade configuration (bed count + equalisations). */
  private CascadeConfiguration configuration = CascadeConfiguration.BEDS_4;

  /** Template bed providing sorbent and per-bed geometry. */
  private PressureSwingAdsorptionBed templateBed;

  /** Cycle time per bed (s). Typical industrial values 180-600 s. */
  private double cycleTime = 300.0;

  /** Per-bed single-bed recovery target (passed to the template bed). */
  private double perBedRecoveryTarget = 0.85;

  /** Tail-gas pressure in bara, a typical blowdown pressure. */
  private static final double TAIL_GAS_PRESSURE_BARA = 1.2;

  /**
   * Tail-gas stream, created with the inlet stream. It must not get an initial value here, because the super
   * constructor already connects the inlet stream.
   */
  private Stream tailGasStream;

  /** Cascade-level H2 purity from the last run. */
  private double cascadeH2Purity = 0.0;

  /** Cascade-level H2 recovery from the last run. */
  private double cascadeH2Recovery = 0.0;

  // --------------------------------------------------------------------------
  // Constructors
  // --------------------------------------------------------------------------

  /**
   * Construct a PSA cascade with the given name.
   *
   * @param name name of the unit operation
   */
  public PSACascade(String name) {
    super(name);
    this.templateBed = new PressureSwingAdsorptionBed(name + "-bed");
  }

  /**
   * Construct a PSA cascade with the given name and feed stream.
   *
   * @param name name of the unit operation
   * @param inletStream feed stream (typically shifted syngas at 20-30 bara)
   */
  public PSACascade(String name, StreamInterface inletStream) {
    super(name, inletStream);
    this.templateBed = new PressureSwingAdsorptionBed(name + "-bed");
  }

  // --------------------------------------------------------------------------
  // Connections
  // --------------------------------------------------------------------------

  /**
   * {@inheritDoc}
   *
   * <p>
   * Also prepares the tail-gas stream. Until the first run it has the composition of the feed. A new feed keeps the
   * outlet stream objects, so units that are already connected stay connected.
   * </p>
   */
  @Override
  public void setInletStream(StreamInterface stream) {
    super.setInletStream(stream);
    SystemInterface tailGas = stream.getThermoSystem().clone();
    tailGas.setPressure(TAIL_GAS_PRESSURE_BARA, "bara");
    if (tailGasStream == null) {
      tailGasStream = new Stream(getName() + "-tailGas", tailGas);
    } else {
      tailGasStream.setThermoSystem(tailGas);
    }
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> streams = new ArrayList<StreamInterface>(super.getOutletStreams());
    if (tailGasStream != null) {
      streams.add(tailGasStream);
    }
    return streams;
  }

  /** {@inheritDoc} */
  @Override
  public double getMassBalance(String unit) {
    return super.getMassBalance(unit) + tailGasStream.getThermoSystem().getFlowRate(unit);
  }

  // --------------------------------------------------------------------------
  // Configuration
  // --------------------------------------------------------------------------

  /**
   * Set the cascade configuration (number of beds + equalisation steps).
   *
   * @param configuration cascade configuration
   */
  public void setConfiguration(CascadeConfiguration configuration) {
    if (configuration == null) {
      throw new IllegalArgumentException("configuration must not be null");
    }
    this.configuration = configuration;
  }

  /**
   * Get the cascade configuration.
   *
   * @return cascade configuration
   */
  public CascadeConfiguration getConfiguration() {
    return configuration;
  }

  /**
   * Get the number of beds in the cascade.
   *
   * @return number of beds
   */
  public int getNumberOfBeds() {
    return configuration.getBeds();
  }

  /**
   * Set the per-cycle time per bed in seconds.
   *
   * @param cycleTime cycle time (s); must be positive
   */
  public void setCycleTime(double cycleTime) {
    if (!Double.isFinite(cycleTime) || cycleTime <= 0.0) {
      throw new IllegalArgumentException("cycleTime must be positive, got " + cycleTime);
    }
    this.cycleTime = cycleTime;
  }

  /**
   * Get the per-cycle time per bed.
   *
   * @return cycle time (s)
   */
  public double getCycleTime() {
    return cycleTime;
  }

  /**
   * Set the single-bed recovery target. The cascade uplifts this with the configuration-dependent pressure-equalisation
   * factor (see {@link CascadeConfiguration}).
   *
   * @param target single-bed recovery target (0,1]
   */
  public void setPerBedRecoveryTarget(double target) {
    if (!Double.isFinite(target) || target <= 0.0 || target > 1.0) {
      throw new IllegalArgumentException("perBedRecoveryTarget must be in (0,1], got " + target);
    }
    this.perBedRecoveryTarget = target;
  }

  /**
   * Get the single-bed recovery target.
   *
   * @return single-bed recovery target
   */
  public double getPerBedRecoveryTarget() {
    return perBedRecoveryTarget;
  }

  /**
   * Set sorbent on the template bed (all beds share the same sorbent).
   *
   * @param sorbent sorbent selection
   */
  public void setSorbent(PressureSwingAdsorptionBed.SorbentType sorbent) {
    templateBed.setSorbent(sorbent);
  }

  /**
   * Get the sorbent of the template bed.
   *
   * @return sorbent type
   */
  public PressureSwingAdsorptionBed.SorbentType getSorbent() {
    return templateBed.getSorbent();
  }

  /**
   * Set the per-bed diameter (m).
   *
   * @param diameter bed diameter (m)
   */
  public void setBedDiameter(double diameter) {
    templateBed.setBedDiameter(diameter);
  }

  /**
   * Set the per-bed length (m).
   *
   * @param length bed length (m)
   */
  public void setBedLength(double length) {
    templateBed.setBedLength(length);
  }

  /**
   * Get the template bed used for sorbent and per-bed geometry.
   *
   * @return template PSA bed
   */
  public PressureSwingAdsorptionBed getTemplateBed() {
    return templateBed;
  }

  /**
   * Get the applied cascade-level screening recovery target (not a cycle simulation result).
   *
   * @return cascade recovery, dimensionless (0..1)
   */
  public double getCascadeRecoveryTarget() {
    return Math.min(MAX_RECOVERY, getUncappedCascadeRecoveryTarget());
  }

  /**
   * Get the requested recovery target before the screening ceiling is applied.
   *
   * @return uncapped target including configuration uplift
   */
  public double getUncappedCascadeRecoveryTarget() {
    return perBedRecoveryTarget + configuration.getRecoveryUplift();
  }

  /**
   * Whether the configured screening recovery target is limited by the ceiling.
   *
   * @return true when the requested target exceeds the ceiling
   */
  public boolean isRecoveryTargetCapped() {
    return getUncappedCascadeRecoveryTarget() > MAX_RECOVERY;
  }

  /**
   * Calculate the actual feed volumetric flow divided by the template bed area.
   *
   * @return feed superficial velocity (m/s) for the current feed and geometry
   */
  public double getFeedSuperficialVelocity() {
    double diameter = templateBed.getBedDiameter();
    return getInletStream().getThermoSystem().getFlowRate("m3/hr") / (3600.0 * Math.PI * diameter * diameter / 4.0);
  }

  // --------------------------------------------------------------------------
  // Run
  // --------------------------------------------------------------------------

  /**
   * {@inheritDoc}
   *
   * <p>
   * Runs the template bed at the cascade-level recovery target, then copies the product and the tail gas into the two
   * outlet streams. The stream objects are kept, because downstream units hold a reference to them.
   * </p>
   *
   * @param id calculation identifier
   */
  @Override
  public void run(UUID id) {
    if (getInletStream() == null) {
      throw new IllegalStateException("PSACascade " + getName() + " has no inlet stream");
    }
    StreamInterface feed = getInletStream();

    double feedPressure = feed.getPressure("bara");
    if (!Double.isFinite(feedPressure) || feedPressure <= TAIL_GAS_PRESSURE_BARA) {
      throw new IllegalArgumentException("PSACascade " + getName() + " feed pressure " + feedPressure
          + " bara must exceed tail-gas pressure " + TAIL_GAS_PRESSURE_BARA + " bara");
    }
    double diameter = templateBed.getBedDiameter();
    double length = templateBed.getBedLength();
    if (!(Double.isFinite(diameter) && diameter > 0.0 && Double.isFinite(length) && length > 0.0)) {
      throw new IllegalArgumentException(
          "PSACascade " + getName() + " requires finite positive bed diameter and length");
    }
    double velocity = getFeedSuperficialVelocity();
    if (!Double.isFinite(velocity) || velocity < 0.0) {
      throw new IllegalArgumentException(
          "PSACascade " + getName() + " has invalid feed superficial velocity " + velocity);
    }
    if (velocity > ADVISORY_FEED_VELOCITY_M_S) {
      logger.warn(
          "PSACascade {} feed superficial velocity {} m/s exceeds the {} m/s screening advisory; "
              + "check particle fluidisation and pressure losses for the actual sorbent",
          getName(), velocity, ADVISORY_FEED_VELOCITY_M_S);
    }
    if (isRecoveryTargetCapped()) {
      logger.warn(
          "PSACascade {} configured recovery target {} capped at {}; recovery is specified, not cycle-predicted",
          getName(), getUncappedCascadeRecoveryTarget(), MAX_RECOVERY);
    }

    // Configure the template bed at the cascade-level recovery target.
    double effectiveRecovery = getCascadeRecoveryTarget();
    templateBed.setRecoveryTarget(effectiveRecovery);
    templateBed.setInletStream(feed);
    templateBed.run(id);

    // The template already evaluated Ergun at the feed state. Do not publish an outlet at the
    // original pressure when the computed loss would exhaust the feed-to-tail pressure head.
    if (templateBed.isPressureDropCalculationEnabled()) {
      double pressureLoss = templateBed.getPressureDrop("bar");
      if (!Double.isFinite(pressureLoss) || pressureLoss < 0.0
          || pressureLoss >= feedPressure - TAIL_GAS_PRESSURE_BARA) {
        throw new IllegalArgumentException("PSACascade " + getName() + " calculated packed-bed pressure drop "
            + pressureLoss + " bar exceeds available feed-to-tail pressure head "
            + (feedPressure - TAIL_GAS_PRESSURE_BARA) + " bar at superficial velocity " + velocity + " m/s");
      }
    }

    // Only the fluid is replaced. With a new stream object the units downstream would keep reading the old one.
    getOutletStream().setThermoSystem(templateBed.getOutletStream().getThermoSystem().clone());
    getOutletStream().run(id);

    cascadeH2Purity = templateBed.getH2Purity();
    cascadeH2Recovery = templateBed.getH2Recovery();

    updateTailGasStream(feed, id);

    if (logger.isDebugEnabled()) {
      logger.debug("PSACascade {} ({} beds): purity={}, recovery={}", getName(), configuration.getBeds(),
          cascadeH2Purity, cascadeH2Recovery);
    }
    setCalculationIdentifier(id);
  }

  /**
   * Update the tail-gas stream with the component flows that the template bed vents. The feed fluid is cloned, and each
   * component is then changed from its feed flow to its tail-gas flow.
   *
   * @param feed cascade feed stream
   * @param id calculation identifier
   */
  private void updateTailGasStream(StreamInterface feed, UUID id) {
    double[] tailMoles = templateBed.getTailGasMoleFlow();
    SystemInterface tailGas = feed.getThermoSystem().clone();
    for (int i = 0; i < tailMoles.length; i++) {
      double change = tailMoles[i] - tailGas.getPhase(0).getComponent(i).getNumberOfmoles();
      if (Math.abs(change) > 1e-18) {
        tailGas.addComponent(i, change);
      }
    }
    tailGas.setPressure(TAIL_GAS_PRESSURE_BARA, "bara");
    tailGasStream.setThermoSystem(tailGas);
    tailGasStream.run(id);
  }

  // --------------------------------------------------------------------------
  // Results accessors
  // --------------------------------------------------------------------------

  /**
   * Get the cycle-averaged H2 mole fraction in the cascade product.
   *
   * @return cascade H2 purity (0..1)
   */
  public double getH2Purity() {
    return cascadeH2Purity;
  }

  /**
   * Get the cycle-averaged H2 recovery in the cascade product.
   *
   * @return cascade H2 recovery (0..1)
   */
  public double getH2Recovery() {
    return cascadeH2Recovery;
  }

  /**
   * Get the tail-gas stream (off-gas, typically routed to SMR furnace fuel system). It is available as soon as the
   * inlet stream is connected, and gets its composition and flow in {@link #run(UUID)}.
   *
   * @return tail-gas stream, or null when no inlet stream is connected
   */
  public Stream getTailGasStream() {
    return tailGasStream;
  }
}
