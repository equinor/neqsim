package neqsim.process.equipment.pipeline.drying;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Mass balance of the film a pig train leaves on the pipe wall. */
class PigTrainDewateringTest {
  private static final String[] COMPONENTS = {"water", "MEG"};
  private static final double[] DENSITIES = {1000.0, 1115.0};

  /** A single pig leaves a film of the liquid that filled the pipe. */
  @Test
  void singlePigLeavesAFilmOfTheFillLiquid() {
    PigTrainDewatering train = new PigTrainDewatering(1000.0, 0.2, 10, COMPONENTS, DENSITIES);
    train.addPig(1.0e-4);
    PigTrainDewatering.Result result = train.run();
    double expected = Math.PI * 0.2 * 1000.0 * 1.0e-4 * 1000.0;
    assertEquals(expected, result.getFilmMassKg(0), 1.0e-9 * expected);
    assertEquals(0.0, result.getFilmMassKg(1), 0.0);
    assertEquals(1.0e-4, result.getFilmThicknessMetres()[3], 1.0e-12);
    assertEquals(0, result.getBatchCount());
  }

  /**
   * One cell, one batch: the film behind the second pig has the composition of the batch after it took up the water.
   */
  @Test
  void batchTakesUpTheFilmAndLeavesItsOwn() {
    PigTrainDewatering train = new PigTrainDewatering(100.0, 0.2, 1, COMPONENTS, DENSITIES);
    train.addPig(1.0e-4);
    train.addBatch(0.05, new double[] {0.0, 1.0});
    train.addPig(1.0e-4);
    PigTrainDewatering.Result result = train.run();
    double wall = Math.PI * 0.2 * 100.0;
    double waterFilm = wall * 1.0e-4 * 1000.0;
    double meg = 0.05 * 1115.0;
    double megFraction = meg / (meg + waterFilm);
    assertEquals(megFraction, result.getFilmMassFraction(1)[0], 1.0e-12);
    assertEquals(megFraction, result.getArrivingBatchMassFraction(0, 1), 1.0e-12);
    assertEquals(1.0e-4, result.getFilmThicknessMetres()[0], 1.0e-12);
    // Equal film thickness in and out: the batch keeps its volume.
    assertEquals(0.05, result.getArrivingBatchVolumeCubicMetres(0), 1.0e-12);
    assertEquals(waterFilm, result.getFirstFilmMassKg(0), 1.0e-9);
  }

  /** Every component is conserved, the batches are diluted along the pipe, and each batch cleans the film further. */
  @Test
  void trainConservesMassAndEachBatchDilutesTheWater() {
    PigTrainDewatering train = new PigTrainDewatering(5000.0, 0.3, 50, COMPONENTS, DENSITIES);
    train.addPig(1.0e-4);
    train.addBatch(3.5, new double[] {0.1, 0.9});
    train.addPig(1.0e-4);
    train.addBatch(3.5, new double[] {0.1, 0.9});
    train.addPig(1.0e-4);
    PigTrainDewatering.Result result = train.run();
    double batchDensity = 1.0 / (0.1 / 1000.0 + 0.9 / 1115.0);
    for (int component = 0; component < 2; component++) {
      double fraction = component == 0 ? 0.1 : 0.9;
      double in = result.getFirstFilmMassKg(component) + 2.0 * 3.5 * batchDensity * fraction;
      double out = result.getFilmMassKg(component) + result.getArrivingBatchKg(0)[component]
          + result.getArrivingBatchKg(1)[component];
      assertEquals(in, out, 1.0e-9 * in);
    }
    double[] megInFilm = result.getFilmMassFraction(1);
    assertTrue(megInFilm[0] > megInFilm[49], "the film is richer in MEG at the inlet than at the outlet");
    assertTrue(megInFilm[49] > 0.85 && megInFilm[0] <= 0.9, "MEG in the final film " + megInFilm[49]);
    assertTrue(result.getArrivingBatchMassFraction(0, 1) < result.getArrivingBatchMassFraction(1, 1),
        "the first batch arrives more diluted than the second");
    assertTrue(result.getFilmMassKg(0) < 0.15 * result.getFirstFilmMassKg(0),
        "water in the final film " + result.getFilmMassKg(0) + " kg of " + result.getFirstFilmMassKg(0) + " kg");
  }

  /** A batch smaller than the film it has to leave is used up, and the pig behind it then passes the film on. */
  @Test
  void usedUpBatchPassesTheFilmOn() {
    PigTrainDewatering train = new PigTrainDewatering(1000.0, 0.2, 20, COMPONENTS, DENSITIES);
    train.addPig(1.0e-4);
    train.addBatch(0.01, new double[] {0.0, 1.0});
    train.addPig(2.0e-4);
    PigTrainDewatering.Result result = train.run();
    assertEquals(0.0, result.getArrivingBatchVolumeCubicMetres(0), 1.0e-12);
    assertEquals(0.0, result.getFilmMassFraction(1)[19], 1.0e-12);
    assertEquals(1.0e-4, result.getFilmThicknessMetres()[19], 1.0e-12);
    assertEquals(0.01 * 1115.0, result.getFilmMassKg(1), 1.0e-9);
  }

  /**
   * Without mixing along the batch the water taken up at the front does not reach the back while the film volume passed
   * is smaller than the batch: the film behind the batch is the batch liquid, and the water sits in its front.
   */
  @Test
  void unmixedBatchKeepsTheWaterAtItsFront() {
    PigTrainDewatering train = new PigTrainDewatering(1000.0, 0.2, 20, COMPONENTS, DENSITIES);
    train.addPig(1.0e-4);
    train.addBatch(0.5, new double[] {0.0, 1.0});
    train.addPig(1.0e-4);
    train.setBatchMixing(40, 0.0);
    PigTrainDewatering.Result result = train.run();
    double filmVolume = Math.PI * 0.2 * 1000.0 * 1.0e-4;
    assertTrue(filmVolume < 0.25 * 0.5);
    // Numerical mixing between the sections lets a trace through.
    assertTrue(result.getFilmMassFraction(1)[19] > 0.999,
        "MEG in the film at the outlet " + result.getFilmMassFraction(1)[19]);
    double[] profile = result.getArrivingBatchProfile(0, 1);
    assertEquals(40, profile.length);
    assertTrue(profile[0] < 0.5 && profile[39] > 0.999,
        "MEG at the front " + profile[0] + ", at the back " + profile[39]);
    for (int section = 1; section < 40; section++) {
      assertTrue(profile[section] >= profile[section - 1] - 1.0e-12);
    }
    double water = result.getFirstFilmMassKg(0);
    assertEquals(water, result.getFilmMassKg(0) + result.getArrivingBatchKg(0)[0], 1.0e-9 * water);
    assertEquals(0.5 * 1115.0, result.getFilmMassKg(1) + result.getArrivingBatchKg(0)[1], 1.0e-9 * 0.5 * 1115.0);
    assertEquals(0.5, result.getArrivingBatchVolumeCubicMetres(0), 1.0e-9);
  }

  /** Strong axial mixing gives the completely mixed batch; the turbulent estimate lies between the two limits. */
  @Test
  void axialMixingRunsFromPlugFlowToACompletelyMixedBatch() {
    double[] megAtOutlet = new double[4];
    double[] dispersion = {-1.0, 0.0, PigTrainDewatering.taylorDispersionLength(0.2, 0.02), 50.0};
    for (int run = 0; run < 4; run++) {
      PigTrainDewatering train = new PigTrainDewatering(5000.0, 0.2, 50, COMPONENTS, DENSITIES);
      train.addPig(1.0e-4);
      train.addBatch(0.5, new double[] {0.05, 0.95});
      train.addPig(1.0e-4);
      if (run > 0) {
        train.setBatchMixing(10, dispersion[run]);
      }
      PigTrainDewatering.Result result = train.run();
      megAtOutlet[run] = result.getFilmMassFraction(1)[49];
      double water = result.getFirstFilmMassKg(0) + 0.5 * 0.05 / (0.05 / 1000.0 + 0.95 / 1115.0);
      assertEquals(water, result.getFilmMassKg(0) + result.getArrivingBatchKg(0)[0], 1.0e-9 * water);
    }
    assertEquals(10.1 * 0.1 * Math.sqrt(0.02 / 8.0), dispersion[2], 1.0e-12);
    assertEquals(megAtOutlet[0], megAtOutlet[3], 0.01);
    assertTrue(megAtOutlet[1] > megAtOutlet[2] && megAtOutlet[2] > megAtOutlet[0],
        "MEG in the film at the outlet: no mixing " + megAtOutlet[1] + ", turbulent " + megAtOutlet[2] + ", mixed "
            + megAtOutlet[0]);
    PigTrainDewatering train = new PigTrainDewatering(100.0, 0.2, 2, COMPONENTS, DENSITIES);
    assertThrows(IllegalArgumentException.class, () -> train.setBatchMixing(0, 0.0));
    assertThrows(IllegalArgumentException.class, () -> train.setBatchMixing(5, -1.0));
  }

  /** Two identical pigs with an empty batch between them must pass the same film, regardless of section count. */
  @Test
  void sectionCountDoesNotRetainLiquidInAnEmptyBatch() {
    PigTrainDewatering train = new PigTrainDewatering(10.0, 0.1, 1, COMPONENTS, DENSITIES);
    train.addPig(1.0e-4);
    train.addPig(1.0e-4);
    train.setBatchMixing(4, 0.0);
    PigTrainDewatering.Result result = train.run();
    assertEquals(1.0e-4, result.getFilmThicknessMetres()[0], 1.0e-15);
    assertEquals(0.0, result.getArrivingBatchVolumeCubicMetres(0), 1.0e-15);
  }

  /** The train must be well formed. */
  @Test
  void invalidTrainsAreRejected() {
    PigTrainDewatering train = new PigTrainDewatering(1000.0, 0.2, 5, COMPONENTS, DENSITIES);
    assertThrows(IllegalStateException.class, () -> train.run());
    assertThrows(IllegalStateException.class, () -> train.addBatch(1.0, new double[] {0.0, 1.0}));
    train.addPig(1.0e-4);
    train.addBatch(1.0, new double[] {0.0, 1.0});
    assertThrows(IllegalStateException.class, () -> train.addBatch(1.0, new double[] {0.0, 1.0}));
    assertThrows(IllegalStateException.class, () -> train.run());
    assertThrows(IllegalArgumentException.class, () -> train.addPig(-1.0));
    assertThrows(IllegalArgumentException.class, () -> train.setFill(new double[] {0.0, 0.0}));
    assertThrows(IllegalArgumentException.class, () -> new PigTrainDewatering(0.0, 0.2, 5, COMPONENTS, DENSITIES));
  }
}
