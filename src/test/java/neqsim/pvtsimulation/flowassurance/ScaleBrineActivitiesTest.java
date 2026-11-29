package neqsim.pvtsimulation.flowassurance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities.Model;
import neqsim.thermo.phase.PitzerParameterDatasets;

/**
 * Reference states and numerical limits for liquid sulfate activity calculations.
 *
 * @author ESOL
 * @version 1.0
 */
class ScaleBrineActivitiesTest {
  /**
   * Tests the pinned PHREEQC sulfate interaction choice against an independent IPhreeqc executable. Individual
   * coefficients use the unscaled single-ion convention and the aqueous solution at 8 bara.
   *
   * @param temperature liquid temperature in kelvin
   * @param cation sulfate counterion
   * @param gammaCation independent molal activity coefficient
   * @param gammaSulfate independent sulfate molal activity coefficient
   * @param water independent solvent activity
   */
  @ParameterizedTest
  @CsvSource({"298.15,Ca++,0.2211711485,0.0777914260,0.9667332203",
      "298.15,Ba++,0.1760369768,0.0777325465,0.9667340419", "298.15,Sr++,0.2065938057,0.0778126450,0.9667350431",
      "353.15,Ca++,0.1756119490,0.0696708697,0.9666463803", "353.15,Ba++,0.1437437417,0.0696277832,0.9666493727",
      "353.15,Sr++,0.1645447436,0.0697438697,0.9666480410", "393.15,Ca++,0.1350150770,0.0541243955,0.9671852671",
      "393.15,Ba++,0.1198857842,0.0540958364,0.9671889133", "393.15,Sr++,0.1258108114,0.0542114984,0.9671869519"})
  void comparesPitzerWithIPhreeqc(double temperature, String cation, double gammaCation, double gammaSulfate,
      double water) {
    Map<String, Double> brine = new LinkedHashMap<>();
    brine.put("Na+", 1.002);
    brine.put("Cl-", 1.002);
    brine.put(cation, 0.001);
    brine.put("SO4--", 0.001);
    ScaleBrineActivities result = ScaleBrineActivities.evaluate(Model.PITZER, temperature, 8.0, brine);
    double relativeLimit = temperature == 298.15 ? 0.007 : 0.06;
    assertEquals(gammaCation, result.getActivityCoefficient(cation), relativeLimit * gammaCation);
    assertEquals(gammaSulfate, result.getActivityCoefficient("SO4--"), relativeLimit * gammaSulfate);
    assertEquals(water, result.getWaterActivity(), 0.00012);
    assertEquals(PitzerParameterDatasets.PHREEQC_SCALE_SULFATE_ID, result.getDatasetId());
    if ("Ba++".equals(cation)) {
      assertThrows(UnsupportedOperationException.class, () -> result.getOmittedSourceRows().clear());
      assertEquals(6, result.getOmittedSourceRows().size());
      assertTrue(result.getOmittedSourceRows().contains("B0:[Ba++, SO4--]"));
    }
  }

  /**
   * Checks mixed ions, pure solvent, and near-ideal dilute behavior with both equations.
   *
   * @param model activity equation
   */
  @ParameterizedTest
  @EnumSource(Model.class)
  void handlesSolventAndMixedSulfates(Model model) {
    ScaleBrineActivities pure = ScaleBrineActivities.evaluate(model, 298.15, 1.01325, Collections.emptyMap());
    assertEquals(1.0, pure.getWaterActivity(), 1e-10);
    assertEquals(0.0, pure.getActivity("SO4--"));
    Map<String, Double> dilute = new LinkedHashMap<>();
    dilute.put("Ca++", 1e-7);
    dilute.put("Sr++", 1e-7);
    dilute.put("Ba++", 1e-7);
    dilute.put("SO4--", 3e-7);
    ScaleBrineActivities result = ScaleBrineActivities.evaluate(model, 298.15, 1.01325, dilute);
    for (Map.Entry<String, Double> ion : dilute.entrySet()) {
      assertEquals(ion.getValue(), result.getActivity(ion.getKey()), 0.015 * ion.getValue());
    }
    assertEquals(model, result.getModel());
    assertTrue(result.getWaterActivity() < 1.0);
  }

  /**
   * Replays free species from IPhreeqc 3.7.3, pinned pitzer.dat, 25 C, 1 atm, MacInnes off. Input mol/kgw: Na 0.5, Ca
   * 0.005, Mg 0.01, sulfate 0.005, C(4) 0.005, pH 8, Cl charge.
   */
  @Test
  void carbonateFreeSpeciesMatchIndependentReference() {
    Map<String, Double> species = new LinkedHashMap<>();
    species.put("Na+", 0.5);
    species.put("Ca++", 0.005);
    species.put("Mg++", 0.00996949112576);
    species.put("Cl-", 0.514923325936);
    species.put("SO4--", 0.00499999915286);
    species.put("HCO3-", 0.00478935252849);
    species.put("CO3--", 0.000112549626597);
    species.put("CO2", 6.79555581412e-05);
    species.put("H3O+", 1.29498253517e-08);
    species.put("OH-", 1.5849182556e-06);
    species.put("HSO4-", 8.47143102169e-10);
    species.put("MgOH+", 3.66587463054e-07);
    species.put("MgCO3", 3.01422867742e-05);
    ScaleBrineActivities p = ScaleBrineActivities.evaluateReactive(Model.PITZER, 298.15, 1.01325, species);
    assertEquals(0.9829545704, p.getWaterActivity(), 2e-5);
    assertEquals(1.0, p.getActivityCoefficient("MgCO3"), 1e-12);
    assertEquals(0.9750573660, p.getActivityCoefficient("MgOH+"), 0.004);
    assertEquals(1.0898502257, p.getActivityCoefficient("CO2"), 0.003);
    assertEquals(0.1349157530, p.getActivityCoefficient("CO3--"), 0.0015);
    assertEquals(0.2216679190, p.getActivityCoefficient("Ca++"), 0.002);
    assertEquals(0.2349640062, p.getActivityCoefficient("Mg++"), 0.002);
    assertEquals(0.1209327170, p.getActivityCoefficient("SO4--"), 0.0015);
    assertEquals(0.0, p.getChargeResidualMolKg(), 1e-10);
    assertEquals(PitzerParameterDatasets.PHREEQC_SCALE_CARBONATE_ID, p.getDatasetId());
    assertTrue(p.getOmittedSourceRows().contains("LAMBDA:[MgCO3, Na+]"));
    assertThrows(IllegalArgumentException.class,
        () -> ScaleBrineActivities.evaluateReactive(Model.ELECTROLYTE_CPA, 298.15, 1.01325, species));
    species.remove("MgCO3");
    species.remove("MgOH+");
    ScaleBrineActivities eos = ScaleBrineActivities.evaluateReactive(Model.ELECTROLYTE_CPA, 298.15, 1.01325, species);
    assertTrue(eos.getActivity("Mg++") > 0.0);
    assertTrue(eos.getActivity("CO2") > 0.0);
    assertEquals(-3.66587463e-7, eos.getChargeResidualMolKg(), 1e-10);
    assertTrue(eos.getWaterActivity() < 1.0);
  }

  /** Rejects unsupported composition, numerical input, and charge imbalance before evaluating thermodynamics. */
  @Test
  void rejectsInvalidInputs() {
    Map<String, Double> unbalanced = Collections.singletonMap("Cl-", 1.0);
    assertThrows(IllegalArgumentException.class,
        () -> ScaleBrineActivities.evaluate(Model.PITZER, 298.15, 1.0, unbalanced));
    assertThrows(IllegalArgumentException.class,
        () -> ScaleBrineActivities.evaluate(Model.PITZER, 298.15, 1.0, Collections.singletonMap("methane", 1.0)));
    assertThrows(IllegalArgumentException.class, () -> ScaleBrineActivities.evaluate(Model.ELECTROLYTE_CPA, 298.15, 1.0,
        Collections.singletonMap("Cl-", Double.NaN)));
  }
}
