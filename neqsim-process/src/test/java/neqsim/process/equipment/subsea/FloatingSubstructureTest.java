package neqsim.process.equipment.subsea;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests for FloatingSubstructure class.
 *
 * @author esol
 * @version 1.0
 */
class FloatingSubstructureTest {

  @Test
  void testSemiSubmersibleHydrostatics() {
    FloatingSubstructure fs = new FloatingSubstructure("Test Semi-Sub");
    fs.setConceptType(FloatingSubstructure.ConceptType.SEMI_SUBMERSIBLE);
    fs.setTurbineMass(1200.0);
    fs.setTowerMass(800.0);
    fs.setHubHeight(135.0);
    fs.setWaterDepth(265.0);
    fs.setSeawaterDensity(1025.0);
    fs.setNumberOfColumns(3);
    fs.setColumnDiameter(15.0);
    fs.setColumnHeight(35.0);
    fs.setColumnSpacing(70.0);
    fs.setPontoonWidth(10.0);
    fs.setPontoonHeight(5.0);
    fs.setDesignWindThrust(3000.0);
    fs.run();

    // This default load gives a keel draft above 5 m but below 35 m (the full hull height is 40 m).
    assertTrue(fs.getDraft() > 5.0, "Draft should exceed pontoon height");
    assertTrue(fs.getDraft() < 35.0, "Draft should not exceed column height");

    // Displacement must equal total mass (hydrostatic equilibrium)
    assertEquals(fs.getTotalMass(), fs.getDisplacement(), 1.0, "Displacement must equal total mass");

    // GM must be positive for stable floating body
    assertTrue(fs.getMetacentricHeight() > 0, "GM must be positive for stability");

    // Freeboard must be positive
    assertTrue(fs.getFreeboard() > 0, "Freeboard must be positive");

    // Natural periods should be reasonable
    assertTrue(fs.getHeaveNaturalPeriod() > 5.0, "Heave period should exceed 5 s");
    assertTrue(fs.getHeaveNaturalPeriod() < 60.0, "Heave period should be below 60 s");

    // Steel weight should be reasonable (1000-5000 tonnes)
    assertTrue(fs.getSteelWeight() > 500, "Steel weight too low");
    assertTrue(fs.getSteelWeight() < 10000, "Steel weight too high");
  }

  /**
   * The submerged geometry, draft and buoyancy centroid must share the keel datum.
   */
  @Test
  void semiSubmersibleDraftClosesArchimedesBalance() {
    FloatingSubstructure fs = new FloatingSubstructure("Keel datum");
    fs.run();

    double pontoonHeight = 5.0;
    double pontoonVolume = 3.0 * 70.0 * 10.0 * pontoonHeight;
    double columnArea = 3.0 * Math.PI * Math.pow(15.0 / 2.0, 2);
    double columnHeight = 35.0;
    double expectedVolume = fs.getTotalMass() * 1000.0 / 1025.0;
    double submergedColumnHeight = (expectedVolume - pontoonVolume) / columnArea;
    double expectedDraft = pontoonHeight + submergedColumnHeight;
    double reportedColumnVolume = columnArea * (fs.getDraft() - pontoonHeight);
    double expectedKb = (pontoonVolume * pontoonHeight / 2.0
        + columnArea * submergedColumnHeight * (pontoonHeight + submergedColumnHeight / 2.0)) / expectedVolume;

    assertEquals(expectedDraft, fs.getDraft(), 1.0e-9);
    assertEquals(expectedVolume, pontoonVolume + reportedColumnVolume, 1.0e-6);
    assertEquals(expectedVolume, fs.getDisplacedVolume(), 1.0e-6);
    assertEquals(columnHeight - submergedColumnHeight, fs.getFreeboard(), 1.0e-9);
    assertEquals(expectedKb, fs.getCenterOfBuoyancy(), 1.0e-9);
    double expectedBm = (3.0 * Math.PI * Math.pow(15.0 / 2.0, 4) / 4.0 + columnArea * 35.0 * 35.0) / expectedVolume;
    // Use the unchanged screening approximations for steel, ballast, turbine and tower centres of gravity.
    double expectedKg = (fs.getSteelWeight() * (pontoonHeight + expectedDraft) / 2.0 + fs.getBallastMass() * 2.0
        + 1200.0 * (40.0 + 135.0) + 800.0 * (40.0 + 135.0 / 2.0)) / fs.getTotalMass();
    double expectedGm = expectedKb + expectedBm - expectedKg;
    assertEquals(expectedBm, fs.getMetacentricRadius(), 1.0e-9);
    assertEquals(expectedKg, fs.getCenterOfGravity(), 1.0e-9);
    assertEquals(expectedGm, fs.getMetacentricHeight(), 1.0e-9);
    double expectedTilt = Math.toDegrees(3000.0e3 * 135.0 / (1025.0 * 9.81 * expectedVolume * expectedGm));
    assertEquals(expectedTilt, fs.getStaticTiltAngle(), 1.0e-9);
  }

  /**
   * An explicitly ballasted column-piercing hull uses the same datum as the automatic ballast case.
   */
  @Test
  void semiSubmersibleExplicitBallastClosesVolume() {
    FloatingSubstructure fs = new FloatingSubstructure("Explicit ballast");
    fs.setPontoonHeight(7.0);
    fs.setBallastMass(18000.0);
    fs.run();
    double columnArea = 3.0 * Math.PI * Math.pow(15.0 / 2.0, 2);
    double submerged = fs.getDraft() - 7.0;
    assertTrue(submerged > 0.0 && submerged < 35.0);
    assertEquals(fs.getDisplacedVolume(), 3.0 * 70.0 * 10.0 * 7.0 + columnArea * submerged, 1.0e-6);
    assertEquals(42.0, fs.getDraft() + fs.getFreeboard(), 1.0e-9);
  }

  /**
   * The column-waterplane approximation must not return a false equilibrium outside its domain.
   */
  @Test
  void semiSubmersibleRejectsUnsupportedWaterplanes() {
    FloatingSubstructure light = new FloatingSubstructure("Pontoons pierce waterline");
    light.setBallastMass(100.0);
    assertThrows(IllegalStateException.class, light::run);
  }

  /**
   * A fully submerged column top cannot supply the assumed waterplane.
   */
  @Test
  void semiSubmersibleRejectsOverload() {
    FloatingSubstructure heavy = new FloatingSubstructure("Column tops submerged");
    heavy.setBallastMass(50000.0);
    assertThrows(IllegalStateException.class, heavy::run);
  }

  @Test
  void testSparHydrostatics() {
    FloatingSubstructure fs = new FloatingSubstructure("Test Spar");
    fs.setConceptType(FloatingSubstructure.ConceptType.SPAR);
    fs.setTurbineMass(1200.0);
    fs.setTowerMass(800.0);
    fs.setHubHeight(135.0);
    fs.setColumnDiameter(15.0);
    fs.setSparHeight(80.0);
    fs.setWaterDepth(265.0);
    fs.run();

    // Spar should have deep draft (>60% of height)
    assertTrue(fs.getDraft() > 50.0, "Spar draft should be deep");

    // GM may be small for spar (stability from low KG)
    // But displacement must equal mass
    assertEquals(fs.getTotalMass(), fs.getDisplacement(), 1.0);

    assertTrue(fs.getSteelWeight() > 500, "Spar steel weight too low");
  }

  @Test
  void testBargeHydrostatics() {
    FloatingSubstructure fs = new FloatingSubstructure("Test Barge");
    fs.setConceptType(FloatingSubstructure.ConceptType.BARGE);
    fs.setTurbineMass(1200.0);
    fs.setTowerMass(800.0);
    fs.setHubHeight(135.0);
    fs.setBargeLength(50.0);
    fs.setBargeWidth(50.0);
    fs.setBargeDepth(10.0);
    fs.setWaterDepth(265.0);
    fs.run();

    // Barge should have large waterplane area
    assertTrue(fs.getWaterplaneArea() > 2000.0, "Barge waterplane area should be large");

    // GM should be large (wide waterplane)
    assertTrue(fs.getMetacentricHeight() > 5.0, "Barge GM should be large due to wide waterplane");

    assertEquals(fs.getTotalMass(), fs.getDisplacement(), 1.0);
  }

  @Test
  void testStabilityCheck() {
    FloatingSubstructure fs = new FloatingSubstructure("Stability Check");
    fs.setConceptType(FloatingSubstructure.ConceptType.SEMI_SUBMERSIBLE);
    fs.setTurbineMass(1200.0);
    fs.setTowerMass(800.0);
    fs.setNumberOfColumns(3);
    fs.setColumnDiameter(15.0);
    fs.setColumnHeight(35.0);
    fs.setColumnSpacing(70.0);
    fs.setPontoonWidth(10.0);
    fs.setPontoonHeight(5.0);
    fs.run();

    // A well-designed semi-sub should pass stability check
    // (GM > 1.0 m per DNV-ST-0119)
    assertTrue(fs.isStabilityAdequate(), "Semi-sub should have adequate stability (GM > 1.0 m)");
  }

  @Test
  void testDesignResultsMap() {
    FloatingSubstructure fs = new FloatingSubstructure("Results Test");
    fs.setConceptType(FloatingSubstructure.ConceptType.SEMI_SUBMERSIBLE);
    fs.setTurbineMass(1200.0);
    fs.setTowerMass(800.0);
    fs.run();

    Map<String, Object> results = fs.getDesignResults();
    assertTrue(results.containsKey("conceptType"));
    assertTrue(results.containsKey("GM_m"));
    assertTrue(results.containsKey("draft_m"));
    assertTrue(results.containsKey("displacement_tonnes"));
    assertTrue(results.containsKey("estimatedCost_MNOK"));
    assertEquals("Semi-submersible", results.get("conceptType"));
  }

  @Test
  void testTLP() {
    FloatingSubstructure fs = new FloatingSubstructure("Test TLP");
    fs.setConceptType(FloatingSubstructure.ConceptType.TLP);
    fs.setTurbineMass(1200.0);
    fs.setTowerMass(800.0);
    fs.setNumberOfColumns(3);
    fs.setColumnDiameter(15.0);
    fs.setColumnHeight(35.0);
    fs.setColumnSpacing(70.0);
    fs.run();

    // TLP should have excess buoyancy (positive)
    assertTrue(fs.getExcessBuoyancy() > 0, "TLP must have positive excess buoyancy for tendon pretension");
  }
}
