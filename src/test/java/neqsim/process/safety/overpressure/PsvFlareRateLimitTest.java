package neqsim.process.safety.overpressure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.mechanicaldesign.valve.ControlValveSizing;
import neqsim.process.safety.overpressure.PsvFlareRateLimit.RouteSegment;
import neqsim.process.safety.vibration.AcousticInducedVibrationScreening;

/**
 * Unit tests for {@link PsvFlareRateLimit}.
 *
 * @author ESOL
 * @version 1.0
 */
class PsvFlareRateLimitTest {

  private static final double P1 = 32.28;
  private static final double T = 324.92;
  private static final double MW = 20.21;
  private static final double P2 = 10.0;

  @Test
  void singleSourceAivLimitMatchesClosedForm() {
    RouteSegment tail = new RouteSegment("tail", 202.7, 8.18, 3.0);
    PsvFlareRateLimit study = new PsvFlareRateLimit("single", 100000.0);
    study.addRelievingSource("PSV-A", P1, T, MW, Collections.singletonList(tail)).setBackPressure(P2);
    double expected = AcousticInducedVibrationScreening.maxMassFlowTr1951(P1, P2, T, MW, 202.7, 8.18, false, 0.0, 0.0)
        * 3600.0 / 100000.0;
    double f = study.aivLimitFactor(false, 0.05, 5.0);
    assertEquals(expected, f, 1e-6 * expected);
    assertEquals(0.0, study.aivMargin(f, false), 1e-6);
  }

  @Test
  void fourEqualSourcesHalveTheRateOnASharedPipe() {
    RouteSegment header = new RouteSegment("header", 441.4, 7.92, 10.0);
    PsvFlareRateLimit one = new PsvFlareRateLimit("one", 100000.0);
    one.addRelievingSource("A", P1, T, MW, Collections.singletonList(header)).setBackPressure(P2);
    PsvFlareRateLimit four = new PsvFlareRateLimit("four", 100000.0);
    for (String n : new String[] {"A", "B", "C", "D"}) {
      four.addRelievingSource(n, P1, T, MW, Collections.singletonList(header)).setBackPressure(P2);
    }
    double f1 = one.aivLimitFactor(false, 0.01, 10.0);
    double f4 = four.aivLimitFactor(false, 0.01, 10.0);
    // energy sum of four equal sources is +6.02 dB, PWL scales with 20 log W -> factor 10^(-6.02/20) = 0.5
    assertEquals(0.5, f4 / f1, 1e-4);
  }

  @Test
  void attenuationAndCreditShiftTheMargin() {
    RouteSegment tail = new RouteSegment("tail", 202.7, 8.18, 0.0);
    RouteSegment sub = new RouteSegment("sub", 441.4, 7.92, 0.0);
    List<RouteSegment> route = Arrays.asList(tail, new RouteSegment("long", 202.7, 8.18, 20.0), sub);
    PsvFlareRateLimit study = new PsvFlareRateLimit("route", 50000.0);
    study.addRelievingSource("A", P1, T, MW, route).setBackPressure(P2);
    double pwl = AcousticInducedVibrationScreening.pwlTr1951(50000.0 / 3600.0, P1, P2, T, MW);
    double att = 0.06 * 20000.0 / 202.7;
    double accSub = 173.6 - 0.125 * 441.4 / 7.92;
    List<Map<String, Object>> rows = study.aivBySegment(1.0, false);
    double subMargin = Double.NaN;
    for (Map<String, Object> r : rows) {
      if ("sub".equals(r.get("segment"))) {
        subMargin = (Double) r.get("margin_dB");
      }
    }
    assertEquals(pwl - att - accSub, subMargin, 1e-9);
    assertEquals(study.aivMargin(1.0, false) - 5.0, study.aivMargin(1.0, true), 1e-9);
  }

  @Test
  void fixedSourceAddsToSharedPipe() {
    RouteSegment header = new RouteSegment("header", 441.4, 7.92, 5.0);
    PsvFlareRateLimit study = new PsvFlareRateLimit("mix", 60000.0);
    study.addRelievingSource("A", P1, T, MW, Collections.singletonList(header)).setBackPressure(P2);
    double without = study.aivMargin(1.0, false);
    double pwlA = AcousticInducedVibrationScreening.pwlTr1951(60000.0 / 3600.0, P1, P2, T, MW);
    study.addFixedSource("CV", pwlA, Collections.singletonList(header));
    assertEquals(without + 10.0 * Math.log10(2.0), study.aivMargin(1.0, false), 1e-9);
  }

  @Test
  void backPressureFitIsExactForQuadraticData() {
    double[] f = {0.5, 0.7, 0.9, 1.0};
    double[] bp = new double[f.length];
    for (int i = 0; i < f.length; i++) {
      bp[i] = 1.2 + 6.0 * f[i] + 2.5 * f[i] * f[i];
    }
    RouteSegment tail = new RouteSegment("tail", 202.7, 8.18, 1.0);
    PsvFlareRateLimit study = new PsvFlareRateLimit("fit", 100000.0);
    PsvFlareRateLimit.Source s = study.addRelievingSource("A", P1, T, MW, Collections.singletonList(tail))
        .setBackPressureData(f, bp);
    assertEquals(1.2 + 6.0 * 0.3 + 2.5 * 0.09, s.backPressure(0.3), 1e-9);
  }

  /** A narrow sweep around the rated flow retains the measured exceedance and its first boundary. */
  @Test
  void narrowPressureSweepPreservesBothFits() {
    double[] factors = {0.998, 1.0, 1.002};
    double[] utilisation = {0.97, 1.01, 0.97};
    PsvFlareRateLimit study = new PsvFlareRateLimit("close rates", 100.0);
    study.setBackPressureData(factors, utilisation);
    assertEquals(1.01, study.utilisation(1.0, false).get("backPressure"), 1e-14);
    assertFalse(study.allPass(1.0, false));
    double limit = study.maxAcceptedFactor(false, factors[0], factors[2]);
    assertEquals(0.999, limit, 1e-14);
    assertTrue(study.allPass(limit, false));
    PsvFlareRateLimit.Source source = study.addRelievingSource("PSV", P1, T, MW,
        Collections.singletonList(new RouteSegment("tail", 100, 10, 1)));
    source.setBackPressureData(factors, new double[] {8.0, 4.0, 8.0});
    assertEquals(4.0, source.backPressure(1.0), 1e-12);
    assertEquals(5.0, source.backPressure(0.999), 1e-12);
    assertThrows(IllegalArgumentException.class,
        () -> study.setBackPressureData(new double[] {1.0, 1.0, 1.002}, utilisation));
    assertFalse(study.allPass(1.0, false));
  }

  @Test
  void machAndBackPressureLimitsAndGoverning() {
    RouteSegment tail = new RouteSegment("tail", 202.7, 8.18, 1.0);
    PsvFlareRateLimit study = new PsvFlareRateLimit("limits", 100000.0);
    study.addRelievingSource("A", P1, T, MW, Collections.singletonList(tail)).setBackPressure(P2);
    study.setMachData(new double[] {0.5, 1.0}, new double[] {0.8, 1.2});
    assertEquals(0.75, study.machLimitFactor(), 1e-12);
    double[] f = {0.5, 1.0, 1.5};
    double[] u = new double[3];
    for (int i = 0; i < 3; i++) {
      u[i] = 0.2 + 0.5 * f[i] + 0.1 * f[i] * f[i];
    }
    study.setBackPressureData(f, u);
    double root = (-0.5 + Math.sqrt(0.25 + 4 * 0.1 * 0.8)) / 0.2;
    assertEquals(root, study.backPressureLimitFactor(), 1e-9);
    Map<String, Object> res = study.evaluate(false, 0.01, 10.0);
    double aiv = (Double) res.get("aiv_factor");
    String expected = aiv < 0.75 ? "aiv" : "mach";
    assertEquals(expected, res.get("governing"));
    assertEquals(Math.min(aiv, 0.75) * 100000.0, (Double) res.get("governing_rate_kgPerH"), 1e-6);
  }

  @Test
  void docExampleRuns() {
    RouteSegment tail = new RouteSegment("tail", 202.7, 8.18, 3.0);
    RouteSegment header = new RouteSegment("header", 441.4, 7.92, 10.0);
    List<RouteSegment> route = Arrays.asList(tail, header);

    PsvFlareRateLimit study = new PsvFlareRateLimit("PSV group", 100000.0);
    double[] factors = {0.5, 0.8, 1.0};
    study.addRelievingSource("PSV-A", 32.28, 324.9, 20.21, route).setBackPressureData(factors,
        new double[] {6.4, 9.0, 10.5});
    study.setMachData(factors, new double[] {0.86, 1.02, 1.12});
    study.setBackPressureData(factors, new double[] {0.43, 0.68, 0.85});

    Map<String, Object> result = study.evaluate(false, 0.05, 2.0);
    String governing = (String) result.get("governing");
    double maxRate = (Double) result.get("governing_rate_kgPerH");
    double pInlet = PsvFlareRateLimit.psvInletPressure(32.28, 0.054, maxRate, 100000.0);
    assertTrue("aiv".equals(governing) || "mach".equals(governing) || "backPressure".equals(governing));
    assertTrue(maxRate > 0.0 && maxRate < 200000.0);
    assertTrue(pInlet < 32.28 && pInlet > 32.0);

    study.addUtilisationLimit("rhoV2", factors, new double[] {0.60, 0.82, 0.91});
    study.addUtilisationLimit("machTip", factors, new double[] {0.53, 0.74, 0.87});
    Map<String, Object> all = study.evaluate(false, 0.05, 2.0);
    double accepted = (Double) all.get("accepted_factor");
    List<String> failing = study.failingCriteria(1.1 * accepted, false);
    Map<String, Double> utilisation = study.utilisation(accepted, false);
    assertTrue(study.allPass(accepted, false));
    assertTrue(!failing.isEmpty());
    assertTrue(utilisation.containsKey("rhoV2") && utilisation.containsKey("aiv"));
  }

  @Test
  void addedCriteriaGovernAndAllPassIsSimultaneous() {
    RouteSegment tail = new RouteSegment("tail", 202.7, 8.18, 1.0);
    PsvFlareRateLimit study = new PsvFlareRateLimit("multi", 100000.0);
    study.addRelievingSource("A", P1, T, MW, Collections.singletonList(tail)).setBackPressure(P2);
    double fAiv = study.aivLimitFactor(false, 0.01, 10.0);
    // rho v^2 reaches its limit at 0.8 of the AIV limit; the tip Mach curve dips below 1 again at high rate but the
    // first failure must still govern
    study.addUtilisationLimit("rhoV2", new double[] {0.0, fAiv}, new double[] {0.0, 1.25});
    study.addUtilisationLimit("machTip", new double[] {0.0, 0.5 * fAiv, fAiv, 2.0 * fAiv},
        new double[] {0.2, 0.6, 1.1, 0.9});
    Map<String, Object> res = study.evaluate(false, 0.01, 1.5 * fAiv);
    assertEquals("rhoV2", res.get("governing"));
    assertEquals(0.8 * fAiv, (Double) res.get("rhoV2_factor"), 1e-9);
    assertEquals(0.8 * fAiv, (Double) res.get("accepted_factor"), 1e-6 * fAiv);
    assertTrue(study.allPass(0.79 * fAiv, false));
    assertEquals(Collections.singletonList("rhoV2"), study.failingCriteria(0.81 * fAiv, false));
    assertEquals(1.0, study.utilisation(fAiv, false).get("aiv"), 1e-6);
  }

  @Test
  void firstMachExcursionBetweenUniformTrialsGoverns() {
    PsvFlareRateLimit study = new PsvFlareRateLimit("narrow", 100.0);
    study.addFixedSource("background", 100.0, Collections.singletonList(new RouteSegment("tail", 100, 10, 1)));
    study.setMachData(new double[] {0, 0.500, 0.501, 0.502, 1}, new double[] {0.5, 0.5, 1.5, 0.5, 0.5});
    Map<String, Object> result = study.evaluate(false, 0, 1);
    assertEquals(0.5005, (Double) result.get("accepted_factor"), 1e-12);
    assertEquals(result.get("governing_factor"), result.get("accepted_factor"));
    assertEquals("mach", result.get("governing"));
    assertTrue(study.allPass((Double) result.get("accepted_factor"), false));
    assertEquals(Collections.singletonList("mach"), study.failingCriteria(0.501, false));
  }

  @Test
  void missingValuesInvalidKnotsAndReservedNamesAreRejected() {
    PsvFlareRateLimit study = new PsvFlareRateLimit("inputs", 100.0);
    double[] factors = {0, 1};
    assertThrows(IllegalArgumentException.class, () -> study.setMachData(factors, new double[] {0.1, Double.NaN}));
    assertThrows(IllegalArgumentException.class, () -> study.setMachData(new double[] {1, 1}, factors));
    assertThrows(IllegalArgumentException.class, () -> study.addUtilisationLimit("mach", factors, factors));
    assertThrows(IllegalArgumentException.class, () -> study.addUtilisationLimit("accepted", factors, factors));
  }

  @Test
  void extrapolatedCrossingAndLowerBoundFailureUseTheSameGoverningCriterion() {
    PsvFlareRateLimit study = new PsvFlareRateLimit("extrapolated", 100.0);
    study.addFixedSource("background", 100.0, Collections.singletonList(new RouteSegment("tail", 100, 10, 1)));
    study.addUtilisationLimit("tip", new double[] {0.5, 0.7}, new double[] {0.7, 0.9});
    Map<String, Object> result = study.evaluate(false, 0.5, 1.0);
    assertEquals("tip", result.get("governing"));
    assertEquals(0.8, (Double) result.get("tip_factor"), 1e-12);
    assertEquals(result.get("governing_factor"), result.get("accepted_factor"));
    assertEquals(80.0, (Double) result.get("accepted_rate_kgPerH"), 1e-10);
    assertTrue(Double.isNaN(study.maxAcceptedFactor(false, 0.9, 1.0)));
    assertEquals("tip", study.evaluate(false, 0.9, 1.0).get("governing"));
  }

  @Test
  void resolvesQuadraticExcursionAndAcceptsTangencyOfLinearData() {
    PsvFlareRateLimit study = new PsvFlareRateLimit("pressure", 100.0);
    study.addFixedSource("background", 100.0, Collections.singletonList(new RouteSegment("tail", 100, 10, 1)));
    double[] factors = {0, 0.5, 1};
    double[] pressure = new double[factors.length];
    for (int i = 0; i < factors.length; i++) {
      double difference = factors[i] - 0.501;
      pressure[i] = 1.00000025 - difference * difference;
    }
    study.setBackPressureData(factors, pressure);
    study.setMachData(new double[] {0, 0.1, 1}, new double[] {0.8, 1.0, 0.9});
    Map<String, Object> result = study.evaluate(false, 0, 1);
    assertEquals("backPressure", result.get("governing"));
    assertEquals(0.5005, (Double) result.get("accepted_factor"), 1e-9);
    assertTrue(study.allPass((Double) result.get("accepted_factor"), false));
  }

  @Test
  void pressureFitCanCauseAnAivExcursionBetweenSuppliedRates() {
    double centre = 0.501;
    double permitted = AcousticInducedVibrationScreening.maxMassFlowTr1951(P1, 1.0, T, MW, 100, 10, false, 0, 0);
    PsvFlareRateLimit study = new PsvFlareRateLimit("aiv", permitted * 3600.0 * 1.000005 / centre);
    double[] factors = {0, 0.5, 1};
    double[] pressures = new double[factors.length];
    for (int i = 0; i < factors.length; i++) {
      double difference = factors[i] - centre;
      pressures[i] = 1.0 + 100000.0 * difference * difference;
    }
    study.addRelievingSource("PSV", P1, T, MW, Collections.singletonList(new RouteSegment("tail", 100, 10, 1)))
        .setBackPressureData(factors, pressures);
    assertTrue(study.allPass(0.5, false));
    assertEquals(Collections.singletonList("aiv"), study.failingCriteria(centre, false));
    assertTrue(study.allPass(1, false));
    Map<String, Object> result = study.evaluate(false, 0, 1);
    double accepted = (Double) result.get("accepted_factor");
    assertEquals("aiv", result.get("governing"));
    assertTrue(accepted > 0.5 && accepted < centre);
    assertTrue(study.allPass(accepted, false));
  }

  @Test
  void requiredUpstreamPressureAddsInletLoss() {
    assertEquals(32.28 + 0.0542 * 0.25, PsvFlareRateLimit.requiredUpstreamPressure(32.28, 0.0542, 50000.0, 100000.0),
        1e-12);
  }

  @Test
  void psvInletPressureScalesWithFlowSquared() {
    assertEquals(32.28 - 0.0542 * 0.25, PsvFlareRateLimit.psvInletPressure(32.28, 0.0542, 50000.0, 100000.0), 1e-12);
  }

  @Test
  void c1FromXtMatchesChokedFlowEquivalence() {
    // xT = (C1/39.76)^2: C1 = 35 corresponds to xT = 0.775
    assertEquals(39.76 * Math.sqrt(0.7), ControlValveSizing.c1FromXt(0.7), 0.01);
    assertTrue(ControlValveSizing.c1FromXt(0.775) > 34.9 && ControlValveSizing.c1FromXt(0.775) < 35.1);
    assertThrows(IllegalArgumentException.class, () -> ControlValveSizing.c1FromXt(0.0));
  }

  @Test
  void rejectsInvalidInput() {
    assertThrows(IllegalArgumentException.class, () -> new PsvFlareRateLimit("x", 0.0));
    assertThrows(IllegalArgumentException.class, () -> new RouteSegment("p", -1.0, 5.0, 1.0));
    PsvFlareRateLimit study = new PsvFlareRateLimit("x", 1000.0);
    assertThrows(IllegalArgumentException.class,
        () -> study.addRelievingSource("A", P1, T, MW, Collections.<RouteSegment>emptyList()));
  }
}
