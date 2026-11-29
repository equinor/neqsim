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
