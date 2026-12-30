package neqsim.process.equipment.pipeline.twophasepipe;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Tracks liquid accumulation in low points and riser bases.
 *
 * <p>
 * Models liquid pooling at low points, terrain-induced slugging, and riser-base accumulation phenomena. Handles
 * drainage, filling, and surge-out events.
 * </p>
 *
 * <p>
 * A low point is a section, or a run of level sections, with no lower neighbour and at least one higher neighbour. It
 * may lie inside the pipe or at the inlet or outlet. A low point at a pipe end is only measured: the riser or line that
 * would hold the liquid back is outside this pipe, so no liquid is added to the flow solution and no slug is released
 * (see {@link AccumulationZone#isAtPipeEnd()}). Include the riser in the same pipe to calculate terrain slugs from it.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class LiquidAccumulationTracker implements Serializable {

  private static final long serialVersionUID = 1L;
  private static final double GRAVITY = 9.81;
  /** Elevation difference (m) below which two sections are level. It only absorbs round-off in the profile. */
  private static final double LEVEL_TOLERANCE = 1.0e-6;

  /**
   * Represents a liquid accumulation zone.
   */
  public static class AccumulationZone implements Serializable {
    private static final long serialVersionUID = 1L;
    /** Start position (m). */
    public double startPosition;
    /** End position (m). */
    public double endPosition;
    /** Volume of accumulated liquid (m³). */
    public double liquidVolume;
    /** Maximum volume capacity (m³). */
    public double maxVolume;
    /** Liquid level in the low point (m). */
    public double liquidLevel;
    /** Is zone actively accumulating. */
    public boolean isActive;
    /** Is zone at capacity (will slug out). */
    public boolean isOverflowing;
    /** Net inflow rate (m³/s). */
    public double netInflowRate;
    /** Outflow rate when slugging (m³/s). */
    public double outflowRate;
    /** Time since last slug-out (s). */
    public double timeSinceSlug;
    /** Associated pipe sections. */
    public List<Integer> sectionIndices;
    /** Whether liquidVolume is measured from the sections, not accumulated by the empirical model. */
    private boolean conservativeObservation;
    /** Whether the low point touches the inlet or outlet of the pipe. */
    private boolean atPipeEnd;

    /**
     * Constructor.
     */
    public AccumulationZone() {
      this.sectionIndices = new ArrayList<>();
    }

    /**
     * Check if the low point of this zone touches the inlet or outlet of the pipe.
     *
     * <p>
     * Such a zone reports where liquid can collect and how much liquid is there now. It never adds liquid to the flow
     * solution and never releases a slug, because what happens beyond the pipe end is not part of the model.
     * </p>
     *
     * @return true if the low point is at a pipe end, false if it lies inside the pipe
     */
    public boolean isAtPipeEnd() {
      return atPipeEnd;
    }
  }

  private List<AccumulationZone> accumulationZones;
  private double criticalHoldup = 0.25; // Holdup at which slug initiates
  private double drainageCoefficient = 0.6; // Orifice-like drainage factor

  /**
   * Constructor.
   */
  public LiquidAccumulationTracker() {
    this.accumulationZones = new ArrayList<>();
  }

  /**
   * Identify low points and potential accumulation zones in the pipeline.
   *
   * <p>
   * The profile is read as a series of level runs, where a run is one or more neighbouring sections at the same
   * elevation. A run is a low point when no neighbour is lower and at least one is higher. A pipe end has no neighbour
   * and therefore does not rule a run out. A level step on a slope is not a low point, because it drains to the lower
   * side, and neither is a pipe that is level all the way. Each section is visited once, so the search is linear in the
   * number of sections.
   * </p>
   *
   * @param sections Array of pipe sections
   */
  public void identifyAccumulationZones(PipeSection[] sections) {
    accumulationZones.clear();

    int runStart = 0;
    while (runStart < sections.length) {
      int runEnd = findLevelRunEnd(sections, runStart);
      if (isLowRun(sections, runStart, runEnd)) {
        accumulationZones.add(createLowPointZone(sections, runStart, runEnd));
      }
      runStart = runEnd + 1;
    }

    markHighPoints(sections);
    addRiserBaseZones(sections);
  }

  /**
   * Find the last section of the level run that starts at a given section.
   *
   * @param sections Array of pipe sections
   * @param runStart index of the first section in the run
   * @return index of the last section in the run, equal to runStart when the next section is higher or lower
   */
  private static int findLevelRunEnd(PipeSection[] sections, int runStart) {
    // Compare with the first section, not the previous one, so that a very gentle slope cannot pass as level.
    double runElevation = sections[runStart].getElevation();
    int runEnd = runStart;
    while (runEnd < sections.length - 1
        && Math.abs(sections[runEnd + 1].getElevation() - runElevation) <= LEVEL_TOLERANCE) {
      runEnd++;
    }
    return runEnd;
  }

  /**
   * Check if a level run is a local low point.
   *
   * @param sections Array of pipe sections
   * @param runStart index of the first section in the run
   * @param runEnd index of the last section in the run
   * @return true if no neighbour is lower and at least one neighbour is higher
   */
  private static boolean isLowRun(PipeSection[] sections, int runStart, int runEnd) {
    double runElevation = sections[runStart].getElevation();
    boolean startsAtInlet = runStart == 0;
    boolean endsAtOutlet = runEnd == sections.length - 1;
    boolean higherUpstream = !startsAtInlet && sections[runStart - 1].getElevation() > runElevation;
    boolean higherDownstream = !endsAtOutlet && sections[runEnd + 1].getElevation() > runElevation;
    return (higherUpstream || startsAtInlet) && (higherDownstream || endsAtOutlet)
        && (higherUpstream || higherDownstream);
  }

  /**
   * Create the accumulation zone of a low point: its level bottom and the slopes that drain into it.
   *
   * @param sections Array of pipe sections
   * @param runStart index of the first section in the level bottom
   * @param runEnd index of the last section in the level bottom
   * @return zone with its position, section indices and pipe volume
   */
  private static AccumulationZone createLowPointZone(PipeSection[] sections, int runStart, int runEnd) {
    for (int i = runStart; i <= runEnd; i++) {
      sections[i].setLowPoint(true);
    }

    // Follow the pipe upwards on both sides. Stop at the first level section, which is a shoulder outside the zone.
    int startIdx = runStart;
    while (startIdx > 0 && sections[startIdx - 1].getInclination() < 0) {
      startIdx--;
    }
    int endIdx = runEnd;
    while (endIdx < sections.length - 1 && sections[endIdx + 1].getInclination() > 0) {
      endIdx++;
    }

    AccumulationZone zone = new AccumulationZone();
    zone.atPipeEnd = runStart == 0 || runEnd == sections.length - 1;
    zone.startPosition = sections[startIdx].getPosition() - 0.5 * sections[startIdx].getLength();
    zone.endPosition = sections[endIdx].getPosition() + 0.5 * sections[endIdx].getLength();
    for (int i = startIdx; i <= endIdx; i++) {
      zone.sectionIndices.add(i);
      zone.maxVolume += sections[i].getArea() * sections[i].getLength();
    }
    zone.isActive = true;
    return zone;
  }

  /**
   * Mark the interior sections where the profile stops rising.
   *
   * @param sections Array of pipe sections
   */
  private static void markHighPoints(PipeSection[] sections) {
    for (int i = 1; i < sections.length - 1; i++) {
      double elevation = sections[i].getElevation();
      if (elevation > sections[i - 1].getElevation() && elevation >= sections[i + 1].getElevation()) {
        sections[i].setHighPoint(true);
      }
    }
  }

  /**
   * Add a zone at each riser base, the transition from level or downward pipe to steep upward pipe.
   *
   * @param sections Array of pipe sections
   */
  private void addRiserBaseZones(PipeSection[] sections) {
    for (int i = 1; i < sections.length; i++) {
      double incl_prev = sections[i - 1].getInclination();
      double incl_curr = sections[i].getInclination();

      // Transition to significant upward inclination
      if (incl_prev < Math.toRadians(5) && incl_curr > Math.toRadians(30)) {
        // This is a riser base - mark for accumulation tracking
        AccumulationZone riserBase = new AccumulationZone();
        riserBase.sectionIndices.add(i - 1);
        riserBase.sectionIndices.add(i);
        riserBase.startPosition = sections[i - 1].getPosition() - 0.5 * sections[i - 1].getLength();
        riserBase.endPosition = sections[i].getPosition() + 0.5 * sections[i].getLength();
        riserBase.maxVolume = (sections[i - 1].getArea() * sections[i - 1].getLength()
            + sections[i].getArea() * sections[i].getLength()) * 0.5;
        riserBase.isActive = true;
        accumulationZones.add(riserBase);
      }
    }
  }

  /**
   * Update the legacy drift-flux accumulation model, including its section holdup and velocity overlay.
   *
   * <p>
   * Conservative solvers must use {@link #observeConservativeAccumulation(TwoFluidSection[], double)} instead.
   * </p>
   *
   * @param sections Pipe sections
   * @param dt Time step (s)
   */
  public void updateAccumulation(PipeSection[] sections, double dt) {
    for (AccumulationZone zone : accumulationZones) {
      updateZone(zone, sections, dt);
    }
  }

  /**
   * Observe liquid inventory without changing any conservative or primitive section state.
   *
   * <p>
   * The finite-volume solver owns liquid accumulation and drainage. Each zone therefore measures the sum of oil and
   * water masses divided by their respective densities, integrated over its cells. No empirical accumulation is added.
   * The reported net inflow is the observed volume-change rate, which also includes density changes. Marker emission
   * preserves this measured inventory; overlapping zones must not be summed as a pipe inventory.
   * </p>
   *
   * @param sections accepted conservative section states
   * @param dt elapsed accepted time in seconds, finite and positive
   * @throws IllegalArgumentException if dt is not finite and positive
   */
  public void observeConservativeAccumulation(TwoFluidSection[] sections, double dt) {
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("Observation time step must be finite and positive");
    }
    for (AccumulationZone zone : accumulationZones) {
      if (!zone.isActive || zone.sectionIndices.isEmpty()) {
        continue;
      }
      double liquidVolume = 0.0;
      for (int index : zone.sectionIndices) {
        TwoFluidSection section = sections[index];
        // Match the density fallbacks used by TwoFluidSection.extractPrimitiveVariables().
        double liquidDensity = section.getLiquidDensity();
        double oilDensity = section.getOilDensity();
        if (!Double.isFinite(oilDensity) || oilDensity <= 0.0) {
          oilDensity = Double.isFinite(liquidDensity) && liquidDensity > 0.0 ? liquidDensity : 700.0;
        }
        double waterDensity = section.getWaterDensity();
        if (!Double.isFinite(waterDensity) || waterDensity <= 0.0) {
          waterDensity = 1000.0;
        }
        double oilVolumePerLength = section.getOilMassPerLength() / oilDensity;
        double waterVolumePerLength = section.getWaterMassPerLength() / waterDensity;
        liquidVolume += (oilVolumePerLength + waterVolumePerLength) * section.getLength();
      }
      recordMeasuredVolume(zone, liquidVolume, dt);
    }
  }

  /**
   * Update a single accumulation zone.
   *
   * <p>
   * Terrain-induced liquid accumulation occurs when:
   * <ul>
   * <li>Liquid flows downhill into the low point (gravity-driven)</li>
   * <li>Liquid velocity slows in uphill sections (slip accumulation)</li>
   * <li>Gas-liquid slip causes liquid to settle in stratified regions</li>
   * </ul>
   *
   * @param zone the accumulation zone to update
   * @param sections array of pipe sections
   * @param dt time step [s]
   */
  private void updateZone(AccumulationZone zone, PipeSection[] sections, double dt) {
    if (!zone.isActive || zone.sectionIndices.isEmpty()) {
      return;
    }

    if (zone.atPipeEnd) {
      measurePipeEndZone(zone, sections, dt);
      return;
    }

    zone.conservativeObservation = false;

    // Calculate liquid accumulation based on slip and gravity effects
    double accumulationRate = 0;

    // For each section in the zone, calculate the gravity-driven settling rate
    for (int idx : zone.sectionIndices) {
      PipeSection section = sections[idx];
      double A = section.getArea();
      double holdup = section.getLiquidHoldup();
      double gasHoldup = section.getGasHoldup();

      // Slip velocity (gas moves faster than liquid)
      double slipVelocity = section.getGasVelocity() - section.getLiquidVelocity();

      // Inclination effect: downhill sections drain into low point
      // uphill sections after low point resist liquid outflow
      double inclination = section.getInclination();
      double rho_L = section.getLiquidDensity();
      double rho_G = section.getGasDensity();
      double rho_diff = rho_L - rho_G;

      // Gravity-driven accumulation: liquid settles faster on downhill,
      // and slower on uphill (creating a dam effect)
      // Rate = (rho_L - rho_G) * g * sin(theta) * holdup * A * settling_factor
      double settlingFactor = 0.01; // Empirical factor for accumulation rate
      double gravitySettling = -rho_diff * GRAVITY * Math.sin(inclination) * holdup * gasHoldup * A * settlingFactor
          / Math.max(rho_L, 100.0);

      // Positive settling = liquid accumulates (downhill sections or stagnant uphill)
      if (inclination < 0) {
        // Downhill: liquid flows in faster
        accumulationRate += Math.abs(gravitySettling);
      } else if (inclination > 0 && slipVelocity > 0.1) {
        // Uphill with significant slip: liquid held back
        accumulationRate += Math.abs(gravitySettling) * 0.3;
      }
    }

    // Also add inflow-based accumulation (difference between liquid in and out)
    int firstIdx = zone.sectionIndices.get(0);
    int lastIdx = zone.sectionIndices.get(zone.sectionIndices.size() - 1);

    if (firstIdx > 0 && lastIdx < sections.length - 1) {
      PipeSection upstream = sections[firstIdx - 1];
      PipeSection downstream = sections[lastIdx + 1];
      double A = upstream.getArea();

      double liquidIn = upstream.getLiquidHoldup() * Math.max(upstream.getLiquidVelocity(), 0) * A;
      double liquidOut = downstream.getLiquidHoldup() * Math.max(downstream.getLiquidVelocity(), 0) * A;

      zone.netInflowRate = liquidIn - liquidOut;
      accumulationRate += Math.max(0, zone.netInflowRate); // Only accumulate, don't drain this way
    }

    // Update accumulated volume
    zone.liquidVolume += accumulationRate * dt;
    zone.liquidVolume = Math.max(0, Math.min(zone.liquidVolume, zone.maxVolume));

    // Also calculate actual liquid volume in zone sections based on current holdup
    double actualLiquidInZone = 0;
    double maxHoldupInZone = 0;
    for (int idx : zone.sectionIndices) {
      PipeSection section = sections[idx];
      actualLiquidInZone += section.getLiquidHoldup() * section.getArea() * section.getLength();
      maxHoldupInZone = Math.max(maxHoldupInZone, section.getLiquidHoldup());
    }

    // Use the maximum of tracked accumulation and actual liquid in sections
    // This ensures slug release when sections are actually full
    zone.liquidVolume = Math.max(zone.liquidVolume, actualLiquidInZone * 0.8);

    // Check for overflow/slug-out based on liquid content
    // Zone overflows when:
    // 1. Zone volume exceeds 20% of max (lowered from 30% to trigger slugs earlier)
    // 2. Rate of accumulation is positive and zone is significantly filled (>15%)
    // Terrain-induced slugging occurs at lower fill levels due to wave dynamics
    double fillFraction = zone.liquidVolume / Math.max(zone.maxVolume, 1e-10);
    boolean volumeOverflow = fillFraction > 0.20; // Trigger at 20% full
    boolean activeAccumulation = zone.netInflowRate > 0.001 && fillFraction > 0.15;
    zone.isOverflowing = volumeOverflow || activeAccumulation;

    // Calculate liquid level
    double avgArea = zone.maxVolume / (zone.endPosition - zone.startPosition);
    zone.liquidLevel = zone.liquidVolume / (avgArea + 1e-10);

    // Distribute accumulated liquid to actually increase section holdups
    distributeAccumulatedLiquid(zone, sections);

    zone.timeSinceSlug += dt;
  }

  /**
   * Measure the liquid in a zone at a pipe end without changing the flow solution.
   *
   * <p>
   * The empirical model for interior zones adds liquid to the sections. That is not justified where the pipe simply
   * ends, and it would spoil the mass balance of a line that only rises or only falls.
   * </p>
   *
   * @param zone the accumulation zone to measure
   * @param sections array of pipe sections
   * @param dt time step [s]
   */
  private static void measurePipeEndZone(AccumulationZone zone, PipeSection[] sections, double dt) {
    double liquidVolume = 0.0;
    for (int index : zone.sectionIndices) {
      PipeSection section = sections[index];
      liquidVolume += section.getLiquidHoldup() * section.getArea() * section.getLength();
    }
    recordMeasuredVolume(zone, liquidVolume, dt);
  }

  /**
   * Store a measured liquid volume in a zone and update the quantities that follow from it.
   *
   * @param zone the accumulation zone to update
   * @param liquidVolume measured liquid volume in the zone [m³]
   * @param dt time since the previous measurement [s]
   */
  private static void recordMeasuredVolume(AccumulationZone zone, double liquidVolume, double dt) {
    // The first measurement has no earlier value to compare with, so it gives no rate.
    zone.netInflowRate = zone.conservativeObservation ? (liquidVolume - zone.liquidVolume) / dt : 0.0;
    zone.conservativeObservation = true;
    zone.liquidVolume = liquidVolume;
    double fillFraction = liquidVolume / Math.max(zone.maxVolume, 1e-10);
    zone.isOverflowing = fillFraction > 0.20 || (zone.netInflowRate > 0.001 && fillFraction > 0.15);
    double avgArea = zone.maxVolume / (zone.endPosition - zone.startPosition);
    zone.liquidLevel = liquidVolume / (avgArea + 1e-10);
    zone.timeSinceSlug += dt;
  }

  /**
   * Distribute accumulated liquid among sections in the zone.
   *
   * <p>
   * This method now ACTUALLY updates the section holdups, not just a separate tracking variable. This is critical for
   * terrain-induced slug formation.
   * </p>
   *
   * @param zone the accumulation zone to process
   * @param sections the pipe sections array
   */
  private void distributeAccumulatedLiquid(AccumulationZone zone, PipeSection[] sections) {
    if (zone.sectionIndices.isEmpty() || zone.liquidVolume <= 0) {
      return;
    }

    // Calculate required holdup to store accumulated liquid
    double totalZoneVolume = 0;
    for (int idx : zone.sectionIndices) {
      totalZoneVolume += sections[idx].getArea() * sections[idx].getLength();
    }

    // Calculate holdup boost from accumulation
    double accumulationHoldup = zone.liquidVolume / Math.max(totalZoneVolume, 1e-10);

    // Distribute with weighting toward lowest elevation
    double minElev = Double.MAX_VALUE;
    double maxElev = Double.MIN_VALUE;
    for (int idx : zone.sectionIndices) {
      minElev = Math.min(minElev, sections[idx].getElevation());
      maxElev = Math.max(maxElev, sections[idx].getElevation());
    }

    double elevRange = maxElev - minElev + 1e-6;

    for (int idx : zone.sectionIndices) {
      PipeSection section = sections[idx];
      double elev = section.getElevation();

      // Higher holdup at lower elevations
      double weight = 1.0 + 2.0 * (maxElev - elev) / elevRange;
      double additionalHoldup = accumulationHoldup * weight;

      // Get current holdup from drift-flux calculation
      double currentHoldup = section.getLiquidHoldup();

      // Add accumulated liquid to increase the holdup
      double newHoldup = currentHoldup + additionalHoldup;
      newHoldup = Math.min(newHoldup, 0.95); // Cap at 95%

      // ACTUALLY update the section holdup (this is the key fix!)
      section.setLiquidHoldup(newHoldup);
      section.setGasHoldup(1.0 - newHoldup);

      // Store for tracking
      section.setAccumulatedLiquidVolume(additionalHoldup * section.getArea() * section.getLength());

      // Reduce liquid velocity in accumulation zones (liquid is pooling)
      double velocityReduction = 1.0 - 0.5 * (additionalHoldup / 0.5);
      velocityReduction = Math.max(0.3, velocityReduction);
      section.setLiquidVelocity(section.getLiquidVelocity() * velocityReduction);

      section.updateDerivedQuantities();
    }
  }

  /**
   * Check if terrain-induced slug should be released.
   *
   * <p>
   * Slug release occurs when:
   * <ul>
   * <li>Accumulated liquid exceeds zone capacity (overflow condition)</li>
   * <li>Gas pressure is sufficient to push liquid out of the low point</li>
   * <li>Minimum time since last slug has elapsed (prevents rapid cycling)</li>
   * <li>Previous slug has cleared the zone exit (prevents immediate merging)</li>
   * </ul>
   *
   * <p>
   * A zone at a pipe end never releases a slug, see {@link AccumulationZone#isAtPipeEnd()}.
   * </p>
   *
   * @param zone Accumulation zone
   * @param sections Pipe sections
   * @return Slug characteristics if slug released, null otherwise
   */
  public SlugCharacteristics checkForSlugRelease(AccumulationZone zone, PipeSection[] sections) {
    if (!zone.isOverflowing || zone.atPipeEnd) {
      return null;
    }

    // Minimum time between slug releases to prevent rapid cycling
    double minTimeBetweenSlugs = 30.0; // seconds - longer interval for distinct slugs
    if (zone.timeSinceSlug < minTimeBetweenSlugs) {
      return null;
    }

    // Get last section in zone
    int lastIdx = zone.sectionIndices.get(zone.sectionIndices.size() - 1);

    // For the last zone (near outlet), allow slug release if conditions are met
    // even without a downstream section to check
    PipeSection zoneSection = sections[lastIdx];
    boolean isLastZone = (lastIdx >= sections.length - 2);

    if (!isLastZone) {
      // Not the last zone - check downstream section
      PipeSection downstreamSection = sections[lastIdx + 1];

      // BUG FIX: Don't release a new slug if the downstream section is still in a slug body
      // This prevents immediate merging when a previous slug hasn't cleared the zone
      if (downstreamSection.isInSlugBody()) {
        return null;
      }
    }

    PipeSection downstream = isLastZone ? zoneSection : sections[lastIdx + 1];

    // Calculate driving pressure from gas compression behind liquid
    double gasPressure = zoneSection.getPressure();
    double downstreamPressure = downstream.getPressure();
    double pressureDiff = gasPressure - downstreamPressure;

    // Calculate hydrostatic resistance for uphill downstream section
    double elevDiff = isLastZone ? 0 : (downstream.getElevation() - zoneSection.getElevation());
    double hydrostaticHead = zoneSection.getLiquidDensity() * GRAVITY * Math.max(elevDiff, 0);

    // Slug releases when zone is overflowing AND one of:
    // 1. Pressure difference exceeds hydrostatic resistance
    // 2. Downstream section is going downhill (elevDiff < 0) or is last zone
    // 3. Mixture velocity is sufficient
    // 4. Zone is critically full (>85% capacity)
    // 5. Peak holdup in zone exceeds 90% (definitely need to release)
    boolean pressureDriven = pressureDiff > hydrostaticHead * 0.3;
    boolean downhillRelease = elevDiff < -0.5 || isLastZone; // Last zone always releases
    boolean velocityDriven = downstream.getMixtureVelocity() > 0.3; // m/s
    boolean criticallyFull = zone.liquidVolume > 0.85 * zone.maxVolume;

    if (pressureDriven || downhillRelease || velocityDriven || criticallyFull) {
      SlugCharacteristics slug = new SlugCharacteristics();

      // BUG FIX: Slug should be compact when released, not span the entire zone
      // Calculate initial slug length based on accumulated volume and pipe area
      double pipeArea = zoneSection.getArea();
      // Slug body holdup should be high (nearly all liquid) - typically 0.95-0.98
      // This must be higher than the normal stratified flow holdup to show slug passage
      double slugHoldup = 0.98; // Near-100% liquid in slug body
      // V = L * A * holdup => L = V / (A * holdup)
      double initialLength = zone.liquidVolume / (pipeArea * slugHoldup);
      // Cap to reasonable range (5m to zone length)
      initialLength = Math.max(5.0, Math.min(initialLength, zone.endPosition - zone.startPosition));

      // Slug front starts at zone end, tail is behind by the slug length
      slug.frontPosition = zone.endPosition;
      slug.tailPosition = zone.endPosition - initialLength;
      slug.length = initialLength;
      slug.holdup = slugHoldup;
      slug.velocity = Math.max(downstream.getMixtureVelocity() * 1.2, 0.5); // At least 0.5 m/s
      slug.volume = zone.liquidVolume;
      slug.isTerrainInduced = true;

      // A conservative marker does not withdraw liquid from the finite-volume cells.
      if (!zone.conservativeObservation) {
        zone.liquidVolume *= 0.2; // Legacy drift-flux model retains 20% as film.
      }
      zone.timeSinceSlug = 0;
      zone.isOverflowing = false;

      return slug;
    }

    return null;
  }

  /**
   * Calculate drainage rate from a zone.
   *
   * @param zone Accumulation zone
   * @param sections Pipe sections
   * @param pressureDrop Pressure drop across zone (Pa)
   * @return Drainage rate (m³/s)
   */
  public double calculateDrainageRate(AccumulationZone zone, PipeSection[] sections, double pressureDrop) {
    if (zone.liquidVolume <= 0 || zone.sectionIndices.isEmpty()) {
      return 0;
    }

    int firstIdx = zone.sectionIndices.get(0);
    double D = sections[firstIdx].getDiameter();
    double rho_L = sections[firstIdx].getLiquidDensity();

    // Effective drainage area (bottom of pipe)
    double A_drain = 0.25 * Math.PI * D * D * zone.liquidLevel / D;

    // Orifice-type drainage equation
    double dP_total = pressureDrop + rho_L * GRAVITY * zone.liquidLevel;
    if (dP_total <= 0) {
      return 0;
    }

    double Q_drain = drainageCoefficient * A_drain * Math.sqrt(2.0 * dP_total / rho_L);

    return Q_drain;
  }

  /**
   * Get the sum of liquid volumes reported by all zones.
   *
   * <p>
   * Zones can overlap, so this sum is a tracking diagnostic, not the unique liquid inventory of the pipe.
   * </p>
   *
   * @return Total volume (m³)
   */
  public double getTotalAccumulatedVolume() {
    double total = 0;
    for (AccumulationZone zone : accumulationZones) {
      total += zone.liquidVolume;
    }
    return total;
  }

  /**
   * Get list of accumulation zones.
   *
   * <p>
   * The list is empty only when the elevation profile has no low point and no riser base, for example a level pipe.
   * Zones can overlap.
   * </p>
   *
   * @return List of zones
   */
  public List<AccumulationZone> getAccumulationZones() {
    return accumulationZones;
  }

  /**
   * Get zones that hold enough liquid to slug.
   *
   * <p>
   * For a zone at a pipe end this only says that the liquid content is above the same limit. The slug itself is not
   * calculated, because the pipe that follows is not part of the model.
   * </p>
   *
   * @return List of overflowing zones
   */
  public List<AccumulationZone> getOverflowingZones() {
    List<AccumulationZone> overflowing = new ArrayList<>();
    for (AccumulationZone zone : accumulationZones) {
      if (zone.isOverflowing) {
        overflowing.add(zone);
      }
    }
    return overflowing;
  }

  /**
   * Set critical holdup for slug initiation.
   *
   * @param holdup Critical holdup (0-1)
   */
  public void setCriticalHoldup(double holdup) {
    this.criticalHoldup = Math.max(0.1, Math.min(0.9, holdup));
  }

  /**
   * Get critical holdup for slug initiation.
   *
   * @return Critical holdup value (0-1)
   */
  public double getCriticalHoldup() {
    return this.criticalHoldup;
  }

  /**
   * Set drainage coefficient.
   *
   * @param coeff Drainage coefficient (0-1)
   */
  public void setDrainageCoefficient(double coeff) {
    this.drainageCoefficient = Math.max(0.1, Math.min(1.0, coeff));
  }

  /**
   * Slug characteristics for terrain-induced slugs.
   */
  public static class SlugCharacteristics implements Serializable {
    private static final long serialVersionUID = 1L;
    /** Front position (m from inlet). */
    public double frontPosition;
    /** Tail position (m from inlet). */
    public double tailPosition;
    /** Slug length (m). */
    public double length;
    /** Liquid holdup in slug (typically 0.8-1.0). */
    public double holdup;
    /** Slug translational velocity (m/s). */
    public double velocity;
    /** Slug liquid volume (m³). */
    public double volume;
    /** Is this a terrain-induced slug. */
    public boolean isTerrainInduced;

    @Override
    public String toString() {
      return String.format("Slug[front=%.1fm, length=%.1fm, vel=%.2fm/s, vol=%.3fm³]", frontPosition, length, velocity,
          volume);
    }
  }
}
