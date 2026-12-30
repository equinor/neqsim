package neqsim.process.safety.fire;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.Test;

class FireModelsTest {

  @Test
  void jetFireFluxDecreasesWithDistance() {
    JetFireModel jet = new JetFireModel(2.0, 50.0e6, 0.20);
    assertTrue(jet.incidentHeatFlux(20.0) > jet.incidentHeatFlux(80.0));
  }

  @Test
  void jetFireDistanceToFluxConsistent() {
    JetFireModel jet = new JetFireModel(2.0, 50.0e6, 0.20);
    double r = jet.distanceToFlux(12500.0);
    double q = jet.incidentHeatFlux(r);
    // 5% tolerance because of the iteration
    assertEquals(12500.0, q, 12500.0 * 0.05);
  }

  @Test
  void poolFireGeometryAndFluxArePositive() {
    PoolFireModel pool = new PoolFireModel(10.0, 0.06);
    assertTrue(pool.flameHeightM() > 0.0);
    assertTrue(pool.surfaceEmissivePowerWPerM2() > 0.0);
    assertTrue(pool.incidentHeatFlux(20.0) > 0.0);
  }

  @Test
  void vceOverpressureDecreasesWithDistance() {
    // 1000 kg propane (ΔHc≈46 MJ/kg) class-4 cloud
    VCEModel vce = new VCEModel(1000.0, 46.0e6, 4);
    assertTrue(vce.overpressurePa(20.0) > vce.overpressurePa(200.0));
  }

  @Test
  void bleveDiameterAndDurationFromCorrelation() {
    // M = 1000 kg
    BLEVECalculator b = new BLEVECalculator(1000.0, 46.0e6, 0.30);
    double D = b.fireballDiameterM();
    double t = b.fireballDurationS();
    // 5.8 * 10 = 58 m; 0.45 * 10 = 4.5 s
    assertEquals(58.0, D, 0.5);
    assertEquals(4.5, t, 0.05);
  }

  /**
   * Dry and very low humidity approach unit transmissivity in both radiation models.
   */
  @Test
  void dryAirTransmitsAllModeledRadiation() {
    JetFireModel jet = new JetFireModel(2.0, 50.0e6, 0.20);
    BLEVECalculator bleve = new BLEVECalculator(1000.0, 46.0e6, 0.30);
    assertEquals(0.4445289824297164, jet.transmissivity(50.0), 1.0e-12);
    assertEquals(jet.transmissivity(50.0), bleve.transmissivity(50.0));

    jet.setHumidity(0.0);
    bleve.setHumidity(0.0);
    assertEquals(1.0, jet.transmissivity(50.0));
    assertEquals(1.0, bleve.transmissivity(50.0));
    assertEquals(jet.totalRadiativePowerW() / (4.0 * Math.PI * 2500.0), jet.incidentHeatFlux(50.0), 1.0e-10);
    assertEquals(bleve.surfaceEmissivePowerWPerM2() * Math.pow(29.0 / 50.0, 2), bleve.incidentHeatFlux(50.0), 1.0e-9);
    assertEquals(1.0, jet.setHumidity(1.0e-12).transmissivity(50.0));
    assertEquals(1.0, bleve.setHumidity(1.0e-12).transmissivity(50.0));
  }

  /**
   * BLEVE accepts the fraction endpoints and rejects fractions outside the physical range.
   */
  @Test
  void bleveRadiativeFractionMustBeInRange() {
    for (double fraction : new double[] {-0.30, 1.01, Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> new BLEVECalculator(1000.0, 46.0e6, fraction));
    }
    assertEquals(0.0, new BLEVECalculator(1000.0, 46.0e6, 0.0).incidentHeatFlux(100.0));
    assertTrue(new BLEVECalculator(1000.0, 46.0e6, 1.0).incidentHeatFlux(100.0) > 0.0);
  }

  /**
   * Preserve the legacy constructor results with the new two-input API.
   */
  @Test
  @SuppressWarnings("deprecation")
  void legacyPoolFireConstructorPreservesResults() {
    PoolFireModel pool = new PoolFireModel(10.0, 0.06);
    PoolFireModel legacy = new PoolFireModel(10.0, 0.06, 45.0e6, 800.0, 0.30);
    assertEquals(legacy.totalBurnRateKgPerS(), pool.totalBurnRateKgPerS());
    assertEquals(legacy.flameHeightM(), pool.flameHeightM());
    assertEquals(56143.30542946426, pool.surfaceEmissivePowerWPerM2(), 1.0e-8);
    assertEquals(legacy.incidentHeatFlux(20.0), pool.incidentHeatFlux(20.0));
  }

  /**
   * An unbracketed threshold must not be reported as a contour at either search endpoint.
   */
  @Test
  void unbracketedContoursReturnNaN() {
    PoolFireModel pool = new PoolFireModel(10.0, 0.06);
    BLEVECalculator bleve = new BLEVECalculator(1000.0, 46.0e6, 0.30).setHumidity(0.0);
    VCEModel vce = new VCEModel(1000.0, 46.0e6, 4);
    // A vertical target sees at most half of the hemisphere, so the surface emissive power itself is out of reach.
    assertTrue(Double.isNaN(pool.distanceToFlux(pool.surfaceEmissivePowerWPerM2())));
    assertTrue(Double.isNaN(bleve.distanceToFlux(1.0e6)));
    assertTrue(Double.isNaN(vce.distanceToOverpressure(20700.0)));
    assertTrue(Double.isNaN(pool.distanceToFlux(pool.incidentHeatFlux(1000.0) / 2.0)));
    assertTrue(Double.isNaN(bleve.distanceToFlux(bleve.incidentHeatFlux(5000.0) / 2.0)));
    assertTrue(Double.isNaN(vce.distanceToOverpressure(vce.overpressurePa(50000.0) / 2.0)));
  }

  /**
   * Reject targets that cannot represent a positive flux or overpressure.
   */
  @Test
  void contourTargetsMustBePositiveAndFinite() {
    PoolFireModel pool = new PoolFireModel(10.0, 0.06);
    BLEVECalculator bleve = new BLEVECalculator(1000.0, 46.0e6, 0.30);
    VCEModel vce = new VCEModel(1000.0, 46.0e6, 4);
    for (double target : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> pool.distanceToFlux(target));
      assertThrows(IllegalArgumentException.class, () -> bleve.distanceToFlux(target));
      assertThrows(IllegalArgumentException.class, () -> vce.distanceToOverpressure(target));
    }
  }

  /**
   * Round-trip valid contours and locate the outer edge of the VCE near-field plateau.
   */
  @Test
  void bracketedContoursReturnMatchingDistances() {
    PoolFireModel pool = new PoolFireModel(10.0, 0.06);
    BLEVECalculator bleve = new BLEVECalculator(1000.0, 46.0e6, 0.30);
    VCEModel vce = new VCEModel(1000.0, 46.0e6, 4);
    assertEquals(25.0, pool.distanceToFlux(pool.incidentHeatFlux(25.0)), 1.0e-8);
    assertEquals(100.0, bleve.distanceToFlux(bleve.incidentHeatFlux(100.0)), 1.0e-8);
    assertEquals(100.0, vce.distanceToOverpressure(vce.overpressurePa(100.0)), 1.0e-8);
    assertEquals(5.1, pool.distanceToFlux(pool.incidentHeatFlux(5.1)), 1.0e-8);
    assertEquals(1000.0, pool.distanceToFlux(pool.incidentHeatFlux(1000.0)), 1.0e-8);
    double plateauEdge = Math.cbrt(vce.combustionEnergyJ() / 101325.0);
    assertEquals(plateauEdge, vce.distanceToOverpressure(vce.overpressurePa(0.1)), 1.0e-8);
  }

  /**
   * Compares the closed-form view factor with direct integration over the visible flame surface.
   */
  @Test
  void poolFireViewFactorMatchesSurfaceIntegral() {
    PoolFireModel pool = new PoolFireModel(10.0, 0.055);
    for (double distance : new double[] {6.0, 7.5, 10.0, 20.0, 50.0, 100.0}) {
      double expected = integrateViewFactor(5.0, pool.flameHeightM(), distance);
      assertEquals(expected, pool.viewFactorVertical(distance), 2.0e-3 * expected);
    }
  }

  /** The 12.5 kW/m² contour exists for the reported 10 m pool and matches the independent surface integral. */
  @Test
  void reportedPoolFireFluxContourMatchesSurfaceIntegral() {
    PoolFireModel pool = new PoolFireModel(10.0, 0.055);
    double targetFlux = 12500.0;
    double distance = pool.distanceToFlux(targetFlux);
    assertTrue(Double.isFinite(distance));
    double independentFlux = pool.surfaceEmissivePowerWPerM2()
        * integrateViewFactor(5.0, pool.flameHeightM(), distance);
    assertEquals(targetFlux, independentFlux, 0.002 * targetFlux);
  }

  /**
   * The view factor must approach one half at a tall flame and follow the inverse-square law far away.
   */
  @Test
  void poolFireViewFactorHasCorrectLimits() {
    PoolFireModel tall = new PoolFireModel(1.0, 0.10);
    assertEquals(0.5, tall.viewFactorVertical(0.5005), 0.02);
    PoolFireModel pool = new PoolFireModel(10.0, 0.055);
    assertEquals(4.0, pool.viewFactorVertical(300.0) / pool.viewFactorVertical(600.0), 0.05);
    // projected flame area D*H over pi*x^2
    double farField = 10.0 * pool.flameHeightM() / (Math.PI * 600.0 * 600.0);
    assertEquals(farField, pool.viewFactorVertical(600.0), 0.01 * farField);
  }

  /** Prescribed emissive power scales flux without changing the cylinder and gives a consistent contour. */
  @Test
  void prescribedPoolEmissivePowerUsesSameGeometryAndContour() {
    for (double[] condition : new double[][] {{20.0, 153000.0}, {35.0, 265000.0}}) {
      double diameter = condition[0];
      double prescribed = condition[1];
      PoolFireModel pool = new PoolFireModel(diameter, 0.055);
      double distance = diameter;
      double height = pool.flameHeightM();
      double defaultPower = pool.surfaceEmissivePowerWPerM2();
      double defaultFlux = pool.incidentHeatFlux(distance);
      assertTrue(pool.getSurfaceEmissivePowerSource().contains("Mudan"));
      assertSame(pool, pool.setSurfaceEmissivePowerWPerM2(prescribed, "Colab #962 test input"));
      assertEquals("Colab #962 test input", pool.getSurfaceEmissivePowerSource());
      assertEquals(prescribed, pool.surfaceEmissivePowerWPerM2());
      assertEquals(height, pool.flameHeightM());
      assertEquals(defaultFlux * prescribed / defaultPower, pool.incidentHeatFlux(distance), 1.0e-8);
      double independentFlux = prescribed * integrateViewFactor(diameter / 2.0, height, distance);
      assertEquals(independentFlux, pool.incidentHeatFlux(distance), 0.002 * independentFlux);
      double contourDistance = pool.distanceToFlux(12500.0);
      assertTrue(Double.isFinite(contourDistance));
      assertEquals(12500.0, prescribed * integrateViewFactor(diameter / 2.0, height, contourDistance), 25.0);
      assertSame(pool, pool.clearSurfaceEmissivePowerOverride());
      assertEquals(defaultPower, pool.surfaceEmissivePowerWPerM2());
      assertTrue(pool.getSurfaceEmissivePowerSource().contains("Mudan"));
      assertEquals(defaultFlux, pool.incidentHeatFlux(distance));
    }
  }

  /** A missing source or invalid value must not replace an earlier valid prescription. */
  @Test
  void invalidPrescribedEmissivePowerDoesNotChangeModel() {
    PoolFireModel pool = new PoolFireModel(20.0, 0.055).setSurfaceEmissivePowerWPerM2(153000.0, " test source ");
    for (double value : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> pool.setSurfaceEmissivePowerWPerM2(value, "valid"));
    }
    for (String source : new String[] {null, "", "  "}) {
      assertThrows(IllegalArgumentException.class, () -> pool.setSurfaceEmissivePowerWPerM2(265000.0, source));
    }
    assertEquals(153000.0, pool.surfaceEmissivePowerWPerM2());
    assertEquals("test source", pool.getSurfaceEmissivePowerSource());
  }

  /**
   * Retain prescribed power and source through Java serialization and preserve the reset path.
   *
   * @throws Exception if the serialized model cannot be restored
   */
  @Test
  void prescribedPoolEmissivePowerSurvivesSerialization() throws Exception {
    PoolFireModel pool = new PoolFireModel(20.0, 0.055).setSurfaceEmissivePowerWPerM2(153000.0, "project case");
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(pool);
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      PoolFireModel restored = (PoolFireModel) input.readObject();
      assertEquals(pool.getSurfaceEmissivePowerSource(), restored.getSurfaceEmissivePowerSource());
      assertEquals(pool.surfaceEmissivePowerWPerM2(), restored.surfaceEmissivePowerWPerM2());
      assertEquals(pool.incidentHeatFlux(20.0), restored.incidentHeatFlux(20.0));
      double defaultPower = new PoolFireModel(20.0, 0.055).surfaceEmissivePowerWPerM2();
      assertEquals(defaultPower, restored.clearSurfaceEmissivePowerOverride().surfaceEmissivePowerWPerM2());
    }
  }

  /**
   * Integrates cos(b1)·cos(b2)/(π·r²) over the part of a cylinder that a vertical ground-level target can see.
   *
   * @param radius cylinder radius in m
   * @param height cylinder height in m
   * @param distance distance from the axis to the target in m
   * @return view factor
   */
  private static double integrateViewFactor(double radius, double height, double distance) {
    int nPhi = 600;
    int nZ = 600;
    double limit = Math.acos(radius / distance);
    double sum = 0.0;
    for (int i = 0; i < nPhi; i++) {
      double phi = limit * (i + 0.5) / nPhi;
      double dx = distance - radius * Math.cos(phi);
      double dy = radius * Math.sin(phi);
      double flameSide = dx * Math.cos(phi) - dy * Math.sin(phi);
      for (int j = 0; j < nZ; j++) {
        double z = height * (j + 0.5) / nZ;
        double r2 = dx * dx + dy * dy + z * z;
        sum += flameSide * dx / (Math.PI * r2 * r2);
      }
    }
    return 2.0 * sum * radius * limit / nPhi * height / nZ;
  }
}
