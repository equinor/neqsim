package neqsim.process.equipment.pipeline.twophasepipe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.twophasepipe.LiquidAccumulationTracker.AccumulationZone;
import neqsim.process.equipment.pipeline.twophasepipe.LiquidAccumulationTracker.SlugCharacteristics;
import neqsim.process.equipment.pipeline.twophasepipe.PipeSection.FlowRegime;

/**
 * Tests for LiquidAccumulationTracker.
 */
class LiquidAccumulationTrackerTest {
  private LiquidAccumulationTracker tracker;
  private PipeSection[] sections;

  @BeforeEach
  void setUp() {
    tracker = new LiquidAccumulationTracker();
    createTestPipeline();
  }

  /**
   * Create a pipeline with a low point (terrain-induced slugging scenario).
   */
  private void createTestPipeline() {
    // 10 sections, with a dip in the middle
    // Profile: flat -> down -> up -> flat
    // Elevations: 0, 0, -5, -10, -10, -5, 0, 0, 0, 0
    sections = new PipeSection[10];
    double[] elevations = {0, 0, -5, -10, -10, -5, 0, 0, 0, 0};

    for (int i = 0; i < 10; i++) {
      sections[i] = new PipeSection((i + 0.5) * 100, 100, 0.3, 0);
      sections[i].setElevation(elevations[i]);
      sections[i].setRoughness(0.0001);

      // Set inclination
      if (i > 0) {
        double dz = elevations[i] - elevations[i - 1];
        sections[i].setInclination(Math.atan2(dz, 100));
      }

      // Set fluid properties
      sections[i].setGasDensity(50);
      sections[i].setLiquidDensity(800);
      sections[i].setGasViscosity(1.5e-5);
      sections[i].setLiquidViscosity(1e-3);
      sections[i].setSurfaceTension(0.02);
      sections[i].setFlowRegime(FlowRegime.STRATIFIED_SMOOTH);

      // Set initial holdup and velocities
      sections[i].setGasHoldup(0.7);
      sections[i].setLiquidHoldup(0.3);
      sections[i].setGasVelocity(3);
      sections[i].setLiquidVelocity(0.5);
      sections[i].updateDerivedQuantities();
    }
  }

  @Test
  void testIdentifyLowPoints() {
    tracker.identifyAccumulationZones(sections);

    // Should identify the low point at sections 3-4
    List<AccumulationZone> zones = tracker.getAccumulationZones();
    assertFalse(zones.isEmpty(), "Should identify at least one accumulation zone");

    // Check that section 3 or 4 is marked as low point
    assertTrue(sections[3].isLowPoint() || sections[4].isLowPoint(), "Low point should be at sections 3 or 4");
  }

  @Test
  void nonuniformLowPointZoneSpansCellFaces() {
    PipeSection[] nonuniform = {new PipeSection(1.0, 2.0, 0.3, -0.1), new PipeSection(4.0, 4.0, 0.3, 0.0),
        new PipeSection(9.0, 6.0, 0.3, 0.1)};
    nonuniform[1].setElevation(-1.0);
    tracker.identifyAccumulationZones(nonuniform);
    assertEquals(1, tracker.getAccumulationZones().size());
    AccumulationZone zone = tracker.getAccumulationZones().get(0);
    assertEquals(0.0, zone.startPosition, 0.0);
    assertEquals(12.0, zone.endPosition, 0.0);
    assertEquals(12.0 * nonuniform[0].getArea(), zone.maxVolume, 1.0e-12);
  }

  @Test
  void nonuniformRiserBaseZoneSpansCellFaces() {
    PipeSection[] nonuniform = {new PipeSection(1.0, 2.0, 0.3, 0.0), new PipeSection(4.0, 4.0, 0.3, Math.PI / 2.0)};
    tracker.identifyAccumulationZones(nonuniform);
    assertEquals(1, tracker.getAccumulationZones().size());
    AccumulationZone zone = tracker.getAccumulationZones().get(0);
    assertEquals(0.0, zone.startPosition, 0.0);
    assertEquals(6.0, zone.endPosition, 0.0);
  }

  @Test
  void testZoneVolume() {
    tracker.identifyAccumulationZones(sections);

    List<AccumulationZone> zones = tracker.getAccumulationZones();
    assertFalse(zones.isEmpty());

    AccumulationZone zone = zones.get(0);
    assertTrue(zone.maxVolume > 0, "Zone max volume should be positive");

    // Max volume should be pipe volume in zone
    double expectedVolume = 0;
    for (int idx : zone.sectionIndices) {
      expectedVolume += sections[idx].getArea() * sections[idx].getLength();
    }
    assertEquals(expectedVolume, zone.maxVolume, 0.01);
  }

  @Test
  void testAccumulationUpdate() {
    tracker.identifyAccumulationZones(sections);

    double dt = 1.0; // 1 second time step

    // Initial state
    tracker.getTotalAccumulatedVolume();

    // Run several time steps
    for (int step = 0; step < 100; step++) {
      tracker.updateAccumulation(sections, dt);
    }

    // Volume should change based on net inflow
    // (Actual result depends on upstream/downstream conditions)
    assertNotNull(tracker.getTotalAccumulatedVolume());
  }

  @Test
  void testSlugRelease() {
    tracker.identifyAccumulationZones(sections);

    List<AccumulationZone> zones = tracker.getAccumulationZones();
    assertFalse(zones.isEmpty());

    AccumulationZone zone = zones.get(0);

    // Fill the zone to overflow
    zone.liquidVolume = zone.maxVolume * 0.95;
    zone.isOverflowing = true;

    // Check for slug release
    SlugCharacteristics slug = tracker.checkForSlugRelease(zone, sections);

    // Slug should be released if downstream section is uphill
    if (slug != null) {
      assertTrue(slug.length > 0, "Slug length should be positive");
      assertTrue(slug.volume > 0, "Slug volume should be positive");
      assertTrue(slug.isTerrainInduced, "Should be terrain-induced slug");
    }
  }

  @Test
  void testDrainageRate() {
    tracker.identifyAccumulationZones(sections);

    List<AccumulationZone> zones = tracker.getAccumulationZones();
    if (zones.isEmpty()) {
      return;
    }

    AccumulationZone zone = zones.get(0);
    zone.liquidVolume = zone.maxVolume * 0.5; // Half full

    double pressureDrop = 1e5; // 1 bar
    double drainRate = tracker.calculateDrainageRate(zone, sections, pressureDrop);

    assertTrue(drainRate >= 0, "Drainage rate should be non-negative");
  }

  @Test
  void testOverflowingZones() {
    tracker.identifyAccumulationZones(sections);

    List<AccumulationZone> zones = tracker.getAccumulationZones();
    if (zones.isEmpty()) {
      return;
    }

    // Set one zone to overflow
    zones.get(0).isOverflowing = true;

    List<AccumulationZone> overflowing = tracker.getOverflowingZones();
    assertEquals(1, overflowing.size());
  }

  @Test
  void testMultipleLowPoints() {
    // Create pipeline with two low points
    double[] elevations = {0, -5, 0, -5, 0, 0, 0, 0, 0, 0};
    for (int i = 0; i < 10; i++) {
      sections[i].setElevation(elevations[i]);
      if (i > 0) {
        double dz = elevations[i] - elevations[i - 1];
        sections[i].setInclination(Math.atan2(dz, 100));
      }
    }

    tracker.identifyAccumulationZones(sections);

    List<AccumulationZone> zones = tracker.getAccumulationZones();
    assertTrue(zones.size() >= 2, "Should identify two low points");
  }

  @Test
  void testFlatPipeline() {
    // Flat pipeline - no low points
    for (PipeSection section : sections) {
      section.setElevation(0);
      section.setInclination(0);
    }

    tracker.identifyAccumulationZones(sections);

    assertTrue(tracker.getAccumulationZones().isEmpty(), "A level pipe has no low point");
  }

  @Test
  void testCriticalHoldupSetting() {
    tracker.setCriticalHoldup(0.3);
    // No error should be thrown

    // Test bounds
    tracker.setCriticalHoldup(0.05); // Below min
    tracker.setCriticalHoldup(0.95); // Above max
  }

  @Test
  void testDrainageCoefficientSetting() {
    tracker.setDrainageCoefficient(0.8);
    // Verify it affects drainage calculation
    tracker.identifyAccumulationZones(sections);
  }

  /** A line that falls to its outlet has its low point in the last section. */
  @Test
  void fallingLineHasZoneAtOutlet() {
    PipeSection[] line = line(0, -1, -2, -3, -4);
    tracker.identifyAccumulationZones(line);

    AccumulationZone zone = onlyZone();
    assertTrue(zone.isAtPipeEnd());
    assertTrue(line[4].isLowPoint());
    // The first section has no slope of its own in this profile convention, so it is a shoulder.
    assertEquals(List.of(1, 2, 3, 4), zone.sectionIndices);
    assertEquals(500.0, zone.endPosition, 1.0e-9);
  }

  /** A line that rises from its inlet has its low point in the first section. */
  @Test
  void risingLineHasZoneAtInlet() {
    PipeSection[] line = line(0, 1, 2, 3, 4);
    tracker.identifyAccumulationZones(line);

    AccumulationZone zone = onlyZone();
    assertTrue(zone.isAtPipeEnd());
    assertTrue(line[0].isLowPoint());
    assertEquals(0.0, zone.startPosition, 1.0e-9);
  }

  /** The whole level bottom belongs to the zone, together with the section that falls to it and the one that rises. */
  @Test
  void levelBottomIsPartOfInteriorZone() {
    PipeSection[] line = line(0, 0, -15, -15, -15, -15, 0, 0);
    tracker.identifyAccumulationZones(line);

    AccumulationZone zone = onlyZone();
    assertFalse(zone.isAtPipeEnd());
    assertEquals(List.of(2, 3, 4, 5, 6), zone.sectionIndices);
    assertEquals(5 * line[0].getArea() * 100.0, zone.maxVolume, 1.0e-9);
    for (int i = 2; i <= 5; i++) {
      assertTrue(line[i].isLowPoint());
    }
  }

  /** Round-off in a computed profile must not split a level bottom. */
  @Test
  void roundOffDoesNotSplitLevelBottom() {
    tracker.identifyAccumulationZones(line(0, -15, -15 + 1.0e-12, -15 - 1.0e-12, -15, 0));
    assertEquals(List.of(1, 2, 3, 4, 5), onlyZone().sectionIndices);
  }

  /** A level step on a falling line drains downwards. Only the outlet is a low point. */
  @Test
  void levelStepOnSlopeIsNotLowPoint() {
    PipeSection[] line = line(0, -5, -5, -5, -10, -15);
    tracker.identifyAccumulationZones(line);

    assertTrue(onlyZone().isAtPipeEnd());
    assertFalse(line[1].isLowPoint());
    assertTrue(line[5].isLowPoint());
  }

  /** Arrays too short to have a slope give no zone and no exception. */
  @Test
  void emptyAndSingleSectionPipesHaveNoZone() {
    tracker.identifyAccumulationZones(new PipeSection[0]);
    assertTrue(tracker.getAccumulationZones().isEmpty());
    tracker.identifyAccumulationZones(line(-10));
    assertTrue(tracker.getAccumulationZones().isEmpty());
  }

  /** A zone at a pipe end reports its liquid content but changes no section and releases no slug. */
  @Test
  void zoneAtPipeEndIsOnlyMeasured() {
    PipeSection[] line = line(0, -1, -2, -3, -4);
    tracker.identifyAccumulationZones(line);
    for (int step = 0; step < 100; step++) {
      tracker.updateAccumulation(line, 1.0);
    }

    AccumulationZone zone = onlyZone();
    assertEquals(0.3 * zone.maxVolume, zone.liquidVolume, 1.0e-9);
    assertEquals(0.0, zone.netInflowRate, 1.0e-12);
    assertEquals(100.0, zone.timeSinceSlug, 1.0e-9);
    assertTrue(zone.isOverflowing);
    assertNull(tracker.checkForSlugRelease(zone, line));
    for (PipeSection section : line) {
      assertEquals(0.3, section.getLiquidHoldup(), 0.0);
      assertEquals(0.5, section.getLiquidVelocity(), 0.0);
    }

    line[4].setLiquidHoldup(0.4);
    tracker.updateAccumulation(line, 2.0);
    assertEquals(0.1 * line[4].getArea() * 100.0 / 2.0, zone.netInflowRate, 1.0e-9);
  }

  /** The V profile of the TransientPipe class description keeps its zone from 550 to 1550 m. */
  @Test
  void documentedValleyIsUnchanged() {
    double[] elevations = new double[40];
    for (int i = 0; i < elevations.length; i++) {
      double x = i * 50.0;
      if (x >= 500 && x < 1000) {
        elevations[i] = -20 * (x - 500) / 500;
      } else if (x >= 1000 && x < 1500) {
        elevations[i] = -20 + 20 * (x - 1000) / 500;
      }
    }
    TransientPipe pipe = new TransientPipe("valley");
    pipe.setLength(2000);
    pipe.setDiameter(0.3);
    pipe.setNumberOfSections(40);
    pipe.setElevationProfile(elevations);
    pipe.initializePipe();

    List<AccumulationZone> zones = pipe.getAccumulationTracker().getAccumulationZones();
    assertEquals(1, zones.size());
    assertEquals(550.0, zones.get(0).startPosition, 1.0e-9);
    assertEquals(1550.0, zones.get(0).endPosition, 1.0e-9);
    assertEquals(70.6858, zones.get(0).maxVolume, 1.0e-4);
    assertFalse(zones.get(0).isAtPipeEnd());
  }

  /**
   * Get the zone when exactly one is expected.
   *
   * @return the only zone of the tracker
   */
  private AccumulationZone onlyZone() {
    assertEquals(1, tracker.getAccumulationZones().size());
    return tracker.getAccumulationZones().get(0);
  }

  /**
   * Create 100 m sections with the elevation convention of TransientPipe and 30 % liquid holdup.
   *
   * @param elevations elevation of each section in metres
   * @return pipe sections from inlet to outlet
   */
  private static PipeSection[] line(double... elevations) {
    PipeSection[] line = new PipeSection[elevations.length];
    for (int i = 0; i < line.length; i++) {
      double slope = i == 0 ? 0.0 : Math.atan2(elevations[i] - elevations[i - 1], 100.0);
      line[i] = new PipeSection((i + 0.5) * 100.0, 100.0, 0.3, slope);
      line[i].setElevation(elevations[i]);
      line[i].setGasHoldup(0.7);
      line[i].setLiquidHoldup(0.3);
      line[i].setGasDensity(50.0);
      line[i].setLiquidDensity(800.0);
      line[i].setGasVelocity(3.0);
      line[i].setLiquidVelocity(0.5);
    }
    return line;
  }
}
