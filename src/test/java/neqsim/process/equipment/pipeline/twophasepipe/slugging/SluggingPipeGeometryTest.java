package neqsim.process.equipment.pipeline.twophasepipe.slugging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.Test;

/**
 * Tests of the pipe mesh of the slugging solver.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SluggingPipeGeometryTest {
  /** Sine of five degrees. */
  private static final double SINE_FIVE_DEGREES = Math.sin(Math.toRadians(5.0));

  /**
   * The flowline-riser factory divides each leg into equal cells and puts the bend on a face.
   */
  @Test
  void flowlineRiserPutsTheBendOnAFace() {
    SluggingPipeGeometry pipe = SluggingPipeGeometry.flowlineRiser(9.1, -5.0, 3.0, 0.0254, 0.25);

    assertEquals(37 + 12, pipe.getNumberOfCells());
    assertEquals(12.1, pipe.getTotalLength(), 1.0e-12);
    for (int i = 0; i < 37; i++) {
      assertEquals(9.1 / 37.0, pipe.getCellLength(i), 1.0e-12);
      assertEquals(-SINE_FIVE_DEGREES, pipe.getSineOfInclination(i), 1.0e-12);
    }
    for (int i = 37; i < 49; i++) {
      assertEquals(0.25, pipe.getCellLength(i), 1.0e-12);
      assertEquals(1.0, pipe.getSineOfInclination(i), 1.0e-12);
    }
    double bendElevation = -9.1 * SINE_FIVE_DEGREES;
    assertEquals(0.0, pipe.getFaceElevation(0), 0.0);
    assertEquals(bendElevation, pipe.getFaceElevation(37), 1.0e-12);
    assertEquals(bendElevation + 3.0, pipe.getFaceElevation(49), 1.0e-12);
    double lowest = Double.POSITIVE_INFINITY;
    for (double elevation : pipe.getFaceElevations()) {
      lowest = Math.min(lowest, elevation);
    }
    assertEquals(bendElevation, lowest, 1.0e-12, "the bend is the lowest point and sits on a face");
  }

  /**
   * The riser base is the first cell of the steep run at the outlet, and the riser height its rise.
   */
  @Test
  void findsTheRiserBase() {
    SluggingPipeGeometry pipe = SluggingPipeGeometry.flowlineRiser(9.1, -5.0, 3.0, 0.0254, 0.25);
    assertEquals(37, pipe.getRiserBaseCell());
    assertEquals(3.0, pipe.getRiserHeight(), 1.0e-12);

    SluggingPipeGeometry vertical = SluggingPipeGeometry.fromProfile(new double[] {0.0, 4.0}, new double[] {0.0, 4.0},
        0.05, 0.5);
    assertEquals(0, vertical.getRiserBaseCell());
    assertEquals(4.0, vertical.getRiserHeight(), 1.0e-12);

    SluggingPipeGeometry horizontal = SluggingPipeGeometry.fromProfile(new double[] {0.0, 20.0},
        new double[] {0.0, 0.0}, 0.05, 1.0);
    assertEquals(-1, horizontal.getRiserBaseCell());
    assertEquals(0.0, horizontal.getRiserHeight(), 0.0);

    SluggingPipeGeometry level = SluggingPipeGeometry.flowlineRiser(10.0, 0.0, 5.0, 0.05, 1.0);
    assertEquals(10, level.getRiserBaseCell());
  }

  /**
   * A run counts as a riser from 30 degrees: a 45 degree leg is a riser, a 20 degree leg is not.
   */
  @Test
  void riserNeedsThirtyDegrees() {
    double length = 10.0;
    SluggingPipeGeometry steep = SluggingPipeGeometry.fromProfile(new double[] {0.0, 10.0, 10.0 + length},
        new double[] {0.0, 0.0, length * Math.sin(Math.toRadians(45.0))}, 0.1, 1.0);
    assertEquals(10, steep.getRiserBaseCell());
    assertEquals(length * Math.sin(Math.toRadians(45.0)), steep.getRiserHeight(), 1.0e-12);

    SluggingPipeGeometry shallow = SluggingPipeGeometry.fromProfile(new double[] {0.0, 10.0, 10.0 + length},
        new double[] {0.0, 0.0, length * Math.sin(Math.toRadians(20.0))}, 0.1, 1.0);
    assertEquals(-1, shallow.getRiserBaseCell());
    assertEquals(0.0, shallow.getRiserHeight(), 0.0);
  }

  /**
   * Every point of a piecewise-linear route becomes a cell face, and only the last steep run is the riser.
   */
  @Test
  void routePointsBecomeFaces() {
    double[] distance = {0.0, 10.0, 20.0, 25.0};
    double[] elevation = {0.0, -1.0, 0.5, 5.5};
    SluggingPipeGeometry pipe = SluggingPipeGeometry.fromProfile(distance, elevation, 0.1, 2.5);

    assertEquals(4 + 4 + 2, pipe.getNumberOfCells());
    assertEquals(0.0, pipe.getFaceElevation(0), 0.0);
    assertEquals(-1.0, pipe.getFaceElevation(4), 1.0e-12);
    assertEquals(0.5, pipe.getFaceElevation(8), 1.0e-12);
    assertEquals(5.5, pipe.getFaceElevation(10), 1.0e-12);
    assertEquals(-0.1, pipe.getSineOfInclination(0), 1.0e-12);
    assertEquals(0.15, pipe.getSineOfInclination(5), 1.0e-12);
    assertEquals(1.0, pipe.getSineOfInclination(9), 1.0e-12);
    assertEquals(8, pipe.getRiserBaseCell());
    assertEquals(5.0, pipe.getRiserHeight(), 1.0e-12);
    assertEquals(25.0, pipe.getTotalLength(), 1.0e-12);

    SluggingPipeGeometry uneven = SluggingPipeGeometry.fromProfile(new double[] {0.0, 1.0, 1.7},
        new double[] {0.0, 0.0, 0.0}, 0.1, 0.4);
    assertEquals(3 + 2, uneven.getNumberOfCells());
    assertEquals(1.0 / 3.0, uneven.getCellLength(0), 1.0e-12);
    assertEquals(0.35, uneven.getCellLength(4), 1.0e-12);
  }

  /**
   * Explicit face elevations are kept, and derived quantities follow from them.
   */
  @Test
  void faceElevationFactoryAndDerivedQuantities() {
    double[] lengths = {1.0, 2.0, 1.0};
    double[] faces = {0.0, 0.5, 0.5, 0.0};
    SluggingPipeGeometry pipe = SluggingPipeGeometry.fromFaceElevations(lengths, faces, 0.2);

    assertEquals(3, pipe.getNumberOfCells());
    assertEquals(0.2, pipe.getDiameter(), 0.0);
    assertEquals(0.25 * Math.PI * 0.04, pipe.getArea(), 1.0e-15);
    assertEquals(0.0, pipe.getRoughness(), 0.0);
    assertEquals(4.0, pipe.getTotalLength(), 1.0e-12);
    assertEquals(0.25, pipe.getCellCentreElevation(0), 1.0e-12);
    assertEquals(0.5, pipe.getCellCentreElevation(1), 1.0e-12);
    assertEquals(0.25, pipe.getCellCentreElevation(2), 1.0e-12);
    assertEquals(0.5, pipe.getCellCentrePosition(0), 1.0e-12);
    assertEquals(2.0, pipe.getCellCentrePosition(1), 1.0e-12);
    assertEquals(3.5, pipe.getCellCentrePosition(2), 1.0e-12);
    assertEquals(0.5, pipe.getSineOfInclination(0), 1.0e-12);
    assertEquals(0.0, pipe.getSineOfInclination(1), 1.0e-12);
    assertEquals(-0.5, pipe.getSineOfInclination(2), 1.0e-12);
    assertEquals(-1, pipe.getRiserBaseCell());
  }

  /**
   * Short topside piping after the riser does not hide the riser, and a pipe that only ends level has none.
   */
  @Test
  void findsTheRiserBelowTopsidePiping() {
    SluggingPipeGeometry bare = SluggingPipeGeometry.flowlineRiser(20.0, -3.0, 15.0, 0.0762, 1.0);
    double drop = 20.0 * Math.sin(Math.toRadians(-3.0));
    SluggingPipeGeometry topside = SluggingPipeGeometry.fromProfile(new double[] {0.0, 20.0, 35.0, 37.0},
        new double[] {0.0, drop, drop + 15.0, drop + 15.0}, 0.0762, 1.0);
    assertEquals(bare.getRiserBaseCell(), topside.getRiserBaseCell());
    assertEquals(15.0, topside.getRiserHeight(), 1.0e-9);

    SluggingPipeGeometry longTail = SluggingPipeGeometry.fromProfile(new double[] {0.0, 20.0, 35.0, 135.0},
        new double[] {0.0, drop, drop + 15.0, drop + 15.0}, 0.0762, 1.0);
    assertEquals(-1, longTail.getRiserBaseCell());
    assertEquals(0.0, longTail.getRiserHeight(), 0.0);
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.flowlineRiser(20.0, -3.0, 15.0, 0.0762, 1.0e-7));
  }

  /**
   * The mesh is immutable: it copies its input arrays and hands out copies.
   */
  @Test
  void arraysAreCopied() {
    double[] lengths = {1.0, 1.0};
    double[] faces = {0.0, 0.0, 1.0};
    SluggingPipeGeometry pipe = SluggingPipeGeometry.fromFaceElevations(lengths, faces, 0.1);
    lengths[0] = 99.0;
    faces[2] = 99.0;
    pipe.getCellLengths()[1] = 99.0;
    pipe.getFaceElevations()[1] = 99.0;

    assertEquals(1.0, pipe.getCellLength(0), 0.0);
    assertEquals(1.0, pipe.getCellLength(1), 0.0);
    assertEquals(0.0, pipe.getFaceElevation(1), 0.0);
    assertEquals(1.0, pipe.getFaceElevation(2), 0.0);
  }

  /**
   * Changing the roughness gives a new mesh and leaves the original smooth.
   */
  @Test
  void withRoughnessReturnsACopy() {
    SluggingPipeGeometry smooth = SluggingPipeGeometry.flowlineRiser(10.0, -2.0, 5.0, 0.1, 1.0);
    SluggingPipeGeometry rough = smooth.withRoughness(4.5e-5);

    assertEquals(0.0, smooth.getRoughness(), 0.0);
    assertEquals(4.5e-5, rough.getRoughness(), 0.0);
    assertEquals(smooth.getNumberOfCells(), rough.getNumberOfCells());
    assertEquals(smooth.getRiserBaseCell(), rough.getRiserBaseCell());
    assertEquals(smooth.getTotalLength(), rough.getTotalLength(), 0.0);
    assertThrows(IllegalArgumentException.class, () -> smooth.withRoughness(-1.0e-6));
    assertThrows(IllegalArgumentException.class, () -> smooth.withRoughness(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> smooth.withRoughness(Double.POSITIVE_INFINITY));
  }

  /**
   * Inconsistent input is rejected with an IllegalArgumentException.
   */
  @Test
  void rejectsInvalidInput() {
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromFaceElevations(null, new double[] {0.0, 0.0, 0.0}, 0.1));
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromFaceElevations(new double[] {1.0, 1.0}, null, 0.1));
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromFaceElevations(new double[] {1.0}, new double[] {0.0, 0.0}, 0.1),
        "one cell is too few");
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromFaceElevations(new double[] {1.0, 1.0}, new double[] {0.0, 0.0}, 0.1),
        "faces must be one more than cells");
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromFaceElevations(new double[] {1.0, 0.0}, new double[] {0.0, 0.0, 0.0}, 0.1),
        "zero cell length");
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromFaceElevations(new double[] {1.0, 1.0}, new double[] {0.0, 1.5, 1.5}, 0.1),
        "a cell cannot rise more than its length");
    assertThrows(IllegalArgumentException.class, () -> SluggingPipeGeometry.fromFaceElevations(new double[] {1.0, 1.0},
        new double[] {0.0, Double.NaN, 0.0}, 0.1));
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromFaceElevations(new double[] {1.0, 1.0}, new double[] {0.0, 0.0, 0.0}, 0.0),
        "zero diameter");
    assertThrows(IllegalArgumentException.class, () -> SluggingPipeGeometry.fromFaceElevations(new double[] {1.0, 1.0},
        new double[] {0.0, 0.0, 0.0}, Double.NaN));

    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromProfile(new double[] {0.0}, new double[] {0.0}, 0.1, 1.0),
        "a route needs two points");
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromProfile(new double[] {0.0, 1.0}, new double[] {0.0}, 0.1, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromProfile(null, new double[] {0.0, 1.0}, 0.1, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromProfile(new double[] {0.0, 5.0, 5.0}, new double[] {0.0, 0.0, 0.0}, 0.1, 1.0),
        "distances must increase");
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromProfile(new double[] {0.0, 5.0}, new double[] {0.0, 6.0}, 0.1, 1.0),
        "a segment cannot rise more than its length");
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromProfile(new double[] {0.0, 5.0}, new double[] {0.0, 0.0}, 0.1, 0.0),
        "zero target cell length");
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromProfile(new double[] {0.0, 5.0}, new double[] {0.0, 0.0}, 0.1, 10.0),
        "one cell is too few");
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.fromProfile(new double[] {0.0, 5.0}, new double[] {0.0, 0.0}, -0.1, 1.0));

    assertThrows(IllegalArgumentException.class, () -> SluggingPipeGeometry.flowlineRiser(10.0, -91.0, 5.0, 0.1, 1.0));
    assertThrows(IllegalArgumentException.class,
        () -> SluggingPipeGeometry.flowlineRiser(10.0, Double.NaN, 5.0, 0.1, 1.0));
    assertThrows(IllegalArgumentException.class, () -> SluggingPipeGeometry.flowlineRiser(0.0, -5.0, 5.0, 0.1, 1.0));
    assertThrows(IllegalArgumentException.class, () -> SluggingPipeGeometry.flowlineRiser(10.0, -5.0, 0.0, 0.1, 1.0));
    assertThrows(IllegalArgumentException.class, () -> SluggingPipeGeometry.flowlineRiser(10.0, -5.0, 5.0, 0.0, 1.0));
  }

  /**
   * The mesh survives Java serialization unchanged.
   *
   * @throws IOException if the stream fails
   * @throws ClassNotFoundException if the class cannot be read back
   */
  @Test
  void serializationRoundTrip() throws IOException, ClassNotFoundException {
    SluggingPipeGeometry pipe = SluggingPipeGeometry.flowlineRiser(19.81, -3.0, 14.94, 0.0762, 0.5)
        .withRoughness(1.5e-6);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(pipe);
    }
    SluggingPipeGeometry copy;
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      copy = (SluggingPipeGeometry) in.readObject();
    }

    assertEquals(pipe.getNumberOfCells(), copy.getNumberOfCells());
    assertEquals(pipe.getRiserBaseCell(), copy.getRiserBaseCell());
    assertEquals(pipe.getRoughness(), copy.getRoughness(), 0.0);
    assertEquals(pipe.getDiameter(), copy.getDiameter(), 0.0);
    for (int i = 0; i < pipe.getNumberOfCells(); i++) {
      assertEquals(pipe.getCellLength(i), copy.getCellLength(i), 0.0);
      assertEquals(pipe.getFaceElevation(i + 1), copy.getFaceElevation(i + 1), 0.0);
    }
    assertTrue(copy.getRiserHeight() > 14.9);
  }
}
