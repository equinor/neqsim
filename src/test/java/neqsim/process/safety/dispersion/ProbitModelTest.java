package neqsim.process.safety.dispersion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class ProbitModelTest {

  @Test
  void probitFiveGivesFiftyPercent() {
    // Y=5 → P=0.5
    ProbitModel m = new ProbitModel(5.0, 0.0, 1.0);
    assertEquals(0.5, m.probability(5.0), 1.0e-3);
  }

  @Test
  void preIntegratedDoseIsUsedAsSupplied() {
    ProbitModel model = new ProbitModel(5.0 - Math.log(12.0), 1.0, 2.0);
    assertEquals(5.0, model.probit(12.0), 1.0e-12);
    assertEquals(0.5, model.probabilityFromDose(12.0), 1.0e-7);
  }

  @Test
  void thermalAndBlastProbitsUseTheirDocumentedLoads() {
    double thermalDose = 30.0 * Math.pow(12000.0, 4.0 / 3.0) / 1.0e4;
    assertEquals(-14.9 + 2.56 * Math.log(thermalDose), ProbitModel.thermalFatality().probit(thermalDose), 1.0e-12);
    assertEquals(-77.1 + 6.91 * Math.log(2.0e5), ProbitModel.blastLungFatality().probit(2.0e5), 1.0e-12);
  }

  @Test
  void h2sProbitMonotonicInDose() {
    ProbitModel h2s = ProbitModel.h2sFatality();
    // Dose D = C^1.43 * t with C in ppm, t in min.
    double dLow = Math.pow(100.0, 1.43) * 10.0;
    double dHigh = Math.pow(500.0, 1.43) * 30.0;
    assertTrue(h2s.probabilityFromDose(dHigh) > h2s.probabilityFromDose(dLow));
  }

  @Test
  void thermalProbitMonotonicInDose() {
    ProbitModel th = ProbitModel.thermalFatality();
    double low = th.probabilityFromDose(60.0 * Math.pow(5000.0, 4.0 / 3.0) / 1.0e4);
    double high = th.probabilityFromDose(60.0 * Math.pow(35000.0, 4.0 / 3.0) / 1.0e4);
    assertTrue(high > low);
  }
}
