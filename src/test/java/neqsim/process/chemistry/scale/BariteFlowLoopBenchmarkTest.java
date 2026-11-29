package neqsim.process.chemistry.scale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities.Model;

/**
 * Train on the measured wall mass from Lu et al. run 4. Reserve all 18 coupons and the outlet from run 3. See
 * docs/chemistry/barite_flow_loop.md for provenance and limitations of this comparison.
 *
 * @author ESOL
 * @version 1.0
 */
class BariteFlowLoopBenchmarkTest {
  private static final double INNER_DIAMETER_M = 0.005334;
  private static final double WATER_KG_M3 = 980.0;
  private static final double FEED_BA = 0.000585;
  private static final double PRESSURE_BARA = 7.3;
  private static final double DAY_S = 86400.0;

  /** Quantities compared with dissolution of the wall coupons and the DTPA-treated effluent. */
  private static final class Comparison {
    double observedMassG;
    double predictedMassG;
    double observedCentroidM;
    double predictedCentroidM;
    double peakM;
    double profileRmse;
    double totalEffluentBaMolKg;
    String qualification;
  }

  /**
   * Reads digitized coupon-averaged deposition rates in the order sampled along the tube.
   *
   * @return start/end (m), training and held-out fluxes (g/m2/day)
   * @throws IOException if benchmark data cannot be read
   */
  private static List<double[]> coupons() throws IOException {
    List<double[]> rows = new ArrayList<>();
    try (
        InputStream input = BariteFlowLoopBenchmarkTest.class
            .getResourceAsStream("/neqsim/process/chemistry/scale/lu_barite_wall_profiles.csv");
        BufferedReader reader = new BufferedReader(
            new InputStreamReader(Objects.requireNonNull(input), StandardCharsets.UTF_8))) {
      reader.readLine();
      String line;
      while ((line = reader.readLine()) != null) {
        String[] cells = line.split(",");
        rows.add(new double[] {Double.parseDouble(cells[0]), Double.parseDouble(cells[1]), Double.parseDouble(cells[2]),
            Double.parseDouble(cells[3])});
      }
    }
    return rows;
  }

  /**
   * Applies one direct surface-growth velocity to an experimental run. Each experimental section is integrated on its
   * actual length, including the longer final coupon.
   *
   * @param model aqueous thermodynamics
   * @param directMs surface velocity in m/s
   * @param heldOut true for the 720 mL/h experiment, false for the 240 mL/h calibration
   * @param rows observed coupon positions and rates
   * @return measured and predicted observables
   */
  private static Comparison compare(Model model, double directMs, boolean heldOut, List<double[]> rows) {
    double flowM3S = (heldOut ? 720.0 : 240.0) * 1e-6 / 3600.0;
    double durationS = (heldOut ? 29.0 : 44.5) * 3600.0;
    Map<String, Double> feed = new LinkedHashMap<>();
    feed.put("Na+", 1.0 + 2.0 * FEED_BA);
    feed.put("Cl-", 1.0 + 2.0 * FEED_BA);
    feed.put("Ba++", FEED_BA);
    feed.put("SO4--", FEED_BA);
    SulfateDeposition deposition = new SulfateDeposition(ScaleMineral.BARITE, model, feed, WATER_KG_M3, flowM3S, 0.0,
        0.0, directMs);
    SulfateDeposition.Profile profile = deposition.newProfile();
    Comparison result = new Comparison();
    double maxFlux = 0.0;
    for (double[] row : rows) {
      double lengthM = row[1] - row[0];
      double midpointM = 0.5 * (row[1] + row[0]);
      double temperatureK = 277.15 + 116.0 * Math.min(midpointM / 0.10, 1.0);
      profile.advance(lengthM, INNER_DIAMETER_M, temperatureK, PRESSURE_BARA);
      double predictedG = profile.getLastWallMolKg() * deposition.getWaterMassRateKgS() * durationS
          * ScaleMineral.BARITE.getMolarMassKgMol() * 1000.0;
      double areaTime = Math.PI * INNER_DIAMETER_M * lengthM * durationS / DAY_S;
      double measuredFlux = row[heldOut ? 3 : 2];
      double measuredG = measuredFlux * areaTime;
      double predictedFlux = predictedG / areaTime;
      result.predictedMassG += predictedG;
      result.observedMassG += measuredG;
      result.predictedCentroidM += predictedG * midpointM;
      result.observedCentroidM += measuredG * midpointM;
      result.profileRmse += Math.pow(measuredFlux - predictedFlux, 2);
      if (predictedFlux > maxFlux) {
        maxFlux = predictedFlux;
        result.peakM = midpointM;
      }
    }
    result.predictedCentroidM /= result.predictedMassG;
    result.observedCentroidM /= result.observedMassG;
    result.profileRmse = Math.sqrt(result.profileRmse / rows.size());
    result.totalEffluentBaMolKg = profile.getDissolvedMolKg("Ba++") + profile.getSuspendedMolKg();
    result.qualification = (String) profile.toMap().get("qualification");
    return result;
  }

  /**
   * Checks integrated mass and the first spatial moment on the held-out flow. The published wall recovery gives an
   * error scale for screening, and half of one typical 5 cm coupon gives the spatial tolerance.
   *
   * @param model electrolyte activity model
   * @throws IOException when the digitized fixture is unavailable
   */
  @ParameterizedTest
  @EnumSource(Model.class)
  void reportsHeldOutTransferAccuracy(Model model) throws IOException {
    List<double[]> rows = coupons();
    assertEquals(18, rows.size());
    // Calibrated only to run 4 total wall mass, conditional on this activity model and direct growth.
    double directMs = model == Model.ELECTROLYTE_CPA ? 4.770414e-6 : 3.190155e-6;
    Comparison training = compare(model, directMs, false, rows);
    assertEquals(0.5095, training.observedMassG, 0.0001);
    assertEquals(training.observedMassG, training.predictedMassG, 0.0002);
    Comparison heldOut = compare(model, directMs, true, rows);
    assertEquals(0.4790, heldOut.observedMassG, 0.0001);
    assertEquals(0.4192, heldOut.observedCentroidM, 0.0001);
    assertEquals(heldOut.observedMassG, heldOut.predictedMassG, (1.0 - 0.807) * heldOut.observedMassG);
    assertEquals(heldOut.observedCentroidM, heldOut.predictedCentroidM, 0.025);
    assertTrue(heldOut.profileRmse < 9.0, "Coupon flux RMSE in g/(m2 day)");
    // The observed peak band is 15-40 cm. If the model misses it, the reported evidence must stay out of domain.
    assertTrue((heldOut.peakM >= 0.15 && heldOut.peakM <= 0.40) || "OUT_OF_DOMAIN".equals(heldOut.qualification));
    // The positive terminal residual is reported separately from the wall-mass error (29 h integral).
    assertEquals(0.000409, heldOut.totalEffluentBaMolKg, 0.00010);
  }

  /**
   * Transfers the largest Rafiee second-order formation rate to the Lu inlet as a falsifiable bound. The integral of
   * dC/dt = -k*C*C (equal feed, irreversible, instantaneous capture) bounds the entire precursor-only route.
   *
   * @throws IOException when the coupon fixture is unavailable
   */
  @Test
  void transferredPrecursorRateCannotAccountForRecoveredWallMass() throws IOException {
    List<double[]> rows = coupons();
    for (boolean heldOut : new boolean[] {false, true}) {
      double flowM3S = (heldOut ? 720.0 : 240.0) * 1e-6 / 3600.0;
      double durationS = (heldOut ? 29.0 : 44.5) * 3600.0;
      double inletMolM3 = FEED_BA * WATER_KG_M3;
      double residenceS = 0.927 * Math.PI * INNER_DIAMETER_M * INNER_DIAMETER_M / (4.0 * flowM3S);
      double damkohler = 0.002 * inletMolM3 * residenceS;
      double upperWallG = inletMolM3 * damkohler / (1.0 + damkohler) * flowM3S * durationS
          * ScaleMineral.BARITE.getMolarMassKgMol() * 1000.0;
      double measuredWallG = 0.0;
      for (double[] row : rows) {
        measuredWallG += row[heldOut ? 3 : 2] * Math.PI * INNER_DIAMETER_M * (row[1] - row[0]) * durationS / DAY_S;
      }
      assertEquals(heldOut ? 0.297 : 0.375, upperWallG, 0.0005);
      assertTrue(upperWallG < measuredWallG);
    }
  }
}
