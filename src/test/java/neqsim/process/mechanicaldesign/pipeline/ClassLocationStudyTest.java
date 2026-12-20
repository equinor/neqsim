package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.BoundaryPolicy;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Building;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.BuildingKind;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.DevelopmentComparison;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Observation;
import neqsim.process.mechanicaldesign.pipeline.ClassLocationStudy.Rules;

/**
 * Exact critical-event counting, edge, qualification and development regression tests.
 *
 * @author NeqSim
 * @version 1.0
 */
class ClassLocationStudyTest {
  /** Finds a qualifying window that every 50 m window start would miss. */
  @Test
  void narrowCriticalStartRangeIsNotMissedByStationSampling() {
    List<Building> buildings = Arrays.asList(building("a", 1003.0, 0.0, 6), building("b", 2602.0, 0.0, 5));
    ClassLocationStudy study = ClassLocationStudy.calculate(5000.0, buildings,
        rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2));
    assertEquals(11L, study.atChainage(1800.0).getGoverningBuildingCount());
    assertEquals(2, study.atChainage(1800.0).getLocationClass());
    long sampledMaximum = 0L;
    for (double start = 0.0; start <= 3400.0; start += 50.0) {
      sampledMaximum = Math.max(sampledMaximum, count(buildings, start, start + 1600.0));
    }
    assertEquals(6L, sampledMaximum);
    assertEquals(1, study.atChainage(Math.nextDown(1002.0)).getLocationClass());
    assertEquals(2, study.atChainage(1002.0).getLocationClass());
    assertEquals(2, study.atChainage(2603.0).getLocationClass());
    assertEquals(1, study.atChainage(Math.nextUp(2603.0)).getLocationClass());
  }

  /** Counts exact mile/corridor edges and duplicate-position dwelling units without a tolerance band. */
  @Test
  void exactEdgesAndDuplicatePositionsRemainDistinct() {
    List<Building> buildings = Arrays.asList(building("left", 1000.0, 200.0, 5), building("right", 2600.0, -200.0, 5),
        building("same-position", 1000.0, 0.0, 1), building("outside", 1000.0, Math.nextUp(200.0), 100));
    ClassLocationStudy study = ClassLocationStudy.calculate(5000.0, buildings,
        rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2));
    assertEquals(11L, study.atChainage(1800.0).getGoverningBuildingCount());
    assertEquals(2, study.atChainage(1800.0).getLocationClass());
    List<Building> justLonger = Arrays.asList(building("left", 1000.0, 200.0, 6),
        building("right", Math.nextUp(2600.0), -200.0, 5));
    ClassLocationStudy separated = ClassLocationStudy.calculate(5000.0, justLonger,
        rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2));
    assertEquals(6L, separated.atChainage(1800.0).getGoverningBuildingCount());
    assertEquals(1, separated.atChainage(1800.0).getLocationClass());
  }

  /** Verifies every event and random station against a separate exhaustive critical-start reference. */
  @Test
  void eventSweepMatchesIndependentStationConstrainedBruteForce() {
    Random random = new Random(594L);
    for (int scenario = 0; scenario < 30; scenario++) {
      List<Building> buildings = new ArrayList<Building>();
      for (int index = 0; index < 25; index++) {
        buildings.add(building("b-" + index, random.nextInt(51) * 100.0, random.nextInt(9) * 50.0 - 200.0,
            1 + random.nextInt(3)));
      }
      ClassLocationStudy study = ClassLocationStudy.calculate(5000.0, buildings,
          rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2));
      List<Double> stations = new ArrayList<Double>();
      for (Observation point : study.getBoundaryObservations()) {
        stations.add(point.getChainageM());
      }
      for (int index = 0; index < 30; index++) {
        stations.add(random.nextDouble() * 5000.0);
      }
      for (double station : stations) {
        long expected = bruteMaximum(buildings, station, 5000.0, 1600.0);
        assertEquals(expected, study.atChainage(station).getGoverningBuildingCount(),
            "scenario/station " + scenario + "/" + station);
        assertEquals(expected <= 10 ? 1 : expected <= 45 ? 2 : 3, study.atChainage(station).getLocationClass());
      }
      double length = 0.0;
      for (ClassLocationStudy.Segment segment : study.getSegments()) {
        assertEquals(length, segment.getFromM(), 0.0);
        assertTrue(segment.getToM() > segment.getFromM());
        length = segment.getToM();
      }
      assertEquals(5000.0, length, 0.0);
    }
  }

  /**
   * Independently enumerates critical starts constrained by the requested station and route ends.
   *
   * @param buildings unordered survey inventory
   * @param station station that each candidate window must contain
   * @param length route length
   * @param requestedWindow window length
   * @return exact maximum count at the station
   */
  private static long bruteMaximum(List<Building> buildings, double station, double length, double requestedWindow) {
    double window = Math.min(length, requestedWindow);
    double lower = Math.max(0.0, station - window);
    double upper = Math.min(station, length - window);
    TreeSet<Double> candidates = new TreeSet<Double>();
    candidates.add(lower);
    candidates.add(upper);
    for (Building building : buildings) {
      for (double candidate : new double[] {building.getChainageM(), building.getChainageM() - window}) {
        if (candidate >= lower && candidate <= upper) {
          candidates.add(candidate);
        }
      }
    }
    long maximum = 0L;
    for (double start : candidates) {
      maximum = Math.max(maximum, count(buildings, start, start + window));
    }
    return maximum;
  }

  /**
   * Counts source records directly, independently of sorting, prefix sums or event sweeps.
   *
   * @param buildings survey entries
   * @param from closed window start
   * @param to closed window end
   * @return total occupancy units inside the closed corridor/window
   */
  private static long count(List<Building> buildings, double from, double to) {
    long result = 0L;
    for (Building building : buildings) {
      if (Math.abs(building.getOffsetM()) <= 200.0 && building.getChainageM() >= from
          && building.getChainageM() <= to) {
        result += building.getOccupancyUnits();
      }
    }
    return result;
  }

  /** Separates special-location qualification from the number of occupied buildings. */
  @Test
  void qualifiedAssemblyAndPrevalenceFlagsRetainExactInfluenceEdges() {
    List<Building> buildings = Arrays.asList(
        new Building("assembly", 2000.0, 0.0, 0, BuildingKind.QUALIFIED_PUBLIC_ASSEMBLY,
            "Confirmed frequency/occupancy fixture"),
        new Building("tangent", 1000.0, 91.0, 0, BuildingKind.QUALIFIED_PUBLIC_ASSEMBLY,
            "Qualified area boundary fixture"),
        new Building("prevalence", 3000.0, 20.0, 1, BuildingKind.CONFIRMED_MULTISTOREY_PREVALENCE,
            "Prevalence confirmed over the declared influence zone"),
        building("four-storeys-unqualified", 4500.0, 0.0, 1));
    ClassLocationStudy study = ClassLocationStudy.calculate(5000.0, buildings,
        rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2));
    assertEquals(3, study.atChainage(1909.0).getLocationClass());
    assertEquals(3, study.atChainage(2091.0).getLocationClass());
    assertEquals(1, study.atChainage(Math.nextUp(2091.0)).getLocationClass());
    assertEquals(3, study.atChainage(1000.0).getLocationClass());
    assertEquals(1, study.atChainage(Math.nextDown(1000.0)).getLocationClass());
    assertEquals(1, study.atChainage(Math.nextUp(1000.0)).getLocationClass());
    assertEquals(4, study.atChainage(2800.0).getLocationClass());
    assertEquals(4, study.atChainage(3200.0).getLocationClass());
    assertEquals(1, study.atChainage(4500.0).getLocationClass());
  }

  /** Makes the selected boundary policy visible even where the maximum-window count is unchanged. */
  @Test
  void clusterBoundaryPolicyKeepsItsIndependentSlidingCountEvidence() {
    List<Building> buildings = Arrays.asList(building("a", 2000.0, 0.0, 6), building("b", 2010.0, 0.0, 5));
    ClassLocationStudy conservative = ClassLocationStudy.calculate(6000.0, buildings,
        rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2));
    ClassLocationStudy clustered = ClassLocationStudy.calculate(6000.0, buildings,
        rules(BoundaryPolicy.CLUSTER_BUFFER, 2));
    assertEquals(2, conservative.atChainage(1000.0).getLocationClass());
    assertEquals(1, clustered.atChainage(1000.0).getLocationClass());
    assertEquals(2, clustered.atChainage(1000.0).getSlidingWindowClass());
    assertEquals(11L, clustered.atChainage(1000.0).getGoverningBuildingCount());
    assertEquals(2, clustered.atChainage(1800.0).getLocationClass());
    assertEquals(2, clustered.atChainage(2210.0).getLocationClass());
    assertEquals(1, clustered.atChainage(Math.nextDown(1800.0)).getLocationClass());
    assertEquals(1, clustered.atChainage(Math.nextUp(2210.0)).getLocationClass());
  }

  /** Exactly counts the upgraded length and preserves existing zero-headroom observations. */
  @Test
  void plannedBuildingsOnlyIncreaseCountsAndClasses() {
    ClassLocationStudy existing = ClassLocationStudy.calculate(5000.0,
        Arrays.asList(building("a", 1100.0, 20.0, 5), building("b", 1200.0, 200.0, 5)),
        rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2));
    assertEquals(0L, existing.atChainage(1200.0).getCountHeadroomBeforeNextClass());
    DevelopmentComparison comparison = existing
        .withDevelopment(Collections.singletonList(building("planned", 1250.0, -10.0, 1)));
    assertEquals(2700.0, comparison.getChangedLengthM(), 0.0);
    assertEquals(10L, existing.atChainage(1200.0).getGoverningBuildingCount());
    assertEquals(11L, comparison.getFuture().atChainage(1200.0).getGoverningBuildingCount());
    assertEquals(2, comparison.getFuture().atChainage(2700.0).getLocationClass());
    assertEquals(1, comparison.getFuture().atChainage(Math.nextUp(2700.0)).getLocationClass());
    for (ClassLocationStudy.Change change : comparison.getChanges()) {
      assertTrue(change.getAfter().getLocationClass() > change.getBefore().getLocationClass());
    }
    assertFalse(comparison.getBoundaryChanges().isEmpty());
  }

  /** Handles empty/short routes while explicitly recording that no external-end inventory was inferred. */
  @Test
  void emptyShortRouteAndDivisionAreExplicit() {
    ClassLocationStudy study = ClassLocationStudy.calculate(100.0, Collections.<Building>emptyList(),
        rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 1));
    assertEquals(1, study.getSegments().size());
    assertEquals(1, study.atChainage(100.0).getClassDivision());
    assertEquals(0L, study.atChainage(0.0).getGoverningBuildingCount());
    assertEquals(Boolean.TRUE, study.toMap().get("shorterThanWindow"));
    assertEquals(0.0, study.withDevelopment(Collections.<Building>emptyList()).getChangedLengthM(), 0.0);
  }

  /**
   * Preserves immutable inventory ownership and complete serialization evidence.
   *
   * @throws Exception if serialization fails
   */
  @Test
  void snapshotDoesNotRetainMutableInputLists() throws Exception {
    List<Building> input = new ArrayList<Building>();
    input.add(building("a", 1000.0, 0.0, 11));
    ClassLocationStudy study = ClassLocationStudy.calculate(5000.0, input,
        rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2));
    input.clear();
    assertEquals(1, study.getBuildings().size());
    assertThrows(UnsupportedOperationException.class, () -> study.getSegments().clear());
    assertThrows(UnsupportedOperationException.class, () -> study.getBoundaryObservations().clear());
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(study);
    }
    try (ObjectInputStream inputStream = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      assertEquals(study.toMap(), ((ClassLocationStudy) inputStream.readObject()).toMap());
    }
  }

  /** Invalid counts, sources, duplicate identities and out-of-route inputs are never silently ignored. */
  @Test
  void invalidSurveyAndRuleInputsFailClearly() {
    Rules rules = rules(BoundaryPolicy.CONSERVATIVE_WINDOW, 2);
    assertThrows(IllegalArgumentException.class,
        () -> ClassLocationStudy.calculate(-1.0, Collections.<Building>emptyList(), rules));
    assertThrows(IllegalArgumentException.class, () -> ClassLocationStudy.calculate(5000.0,
        Arrays.asList(building("same", 1000.0, 0.0, 1), building("same", 2000.0, 0.0, 1)), rules));
    assertThrows(IllegalArgumentException.class, () -> ClassLocationStudy.calculate(5000.0,
        Collections.singletonList(building("outside-route", 5001.0, 0.0, 1)), rules));
    assertThrows(IllegalArgumentException.class, () -> building("negative-units", 1000.0, 0.0, -1));
    assertThrows(IllegalArgumentException.class,
        () -> new Building("unqualified", 1000.0, 0.0, 1, BuildingKind.CONFIRMED_MULTISTOREY_PREVALENCE, " "));
    assertThrows(IllegalArgumentException.class,
        () -> new Rules(1600.0, 200.0, 10, 10, 2, BoundaryPolicy.CONSERVATIVE_WINDOW, 200.0, 91.0, 200.0, "fixture"));
    ClassLocationStudy study = ClassLocationStudy.calculate(5000.0,
        Collections.singletonList(building("a", 1000.0, 0.0, 1)), rules);
    assertThrows(IllegalArgumentException.class, () -> study.atChainage(Double.NaN));
    assertThrows(IllegalArgumentException.class,
        () -> study.withDevelopment(Collections.singletonList(building("a", 2000.0, 0.0, 1))));
  }

  /**
   * Creates source-labelled project criteria for synthetic metric geometry tests.
   *
   * @param policy selected longitudinal boundary policy
   * @param division explicit Class 1 division
   * @return complete project rules
   */
  static Rules rules(BoundaryPolicy policy, int division) {
    return new Rules(1600.0, 200.0, 10, 45, division, policy, 200.0, 91.0, 200.0,
        "Synthetic metric project interpretation; separate ASME edition review required");
  }

  /**
   * Creates an ordinary occupancy survey record.
   *
   * @param id survey identifier
   * @param chainage projected chainage in m
   * @param offset perpendicular offset in m
   * @param units counted occupancy units
   * @return immutable building fixture
   */
  static Building building(String id, double chainage, double offset, int units) {
    return new Building(id, chainage, offset, units, BuildingKind.OCCUPIED_BUILDING, "Synthetic survey fixture");
  }
}
