package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermodynamicoperations.flashops.saturationops.ClosedCalciteBrine.Salt;

class ClosedCalciteBrineTest {
  private Map<Salt, Double> salts() {
    Map<Salt, Double> salts = new EnumMap<>(Salt.class);
    salts.put(Salt.POTASSIUM_CHLORIDE, 0.01);
    salts.put(Salt.MAGNESIUM_CHLORIDE, 0.01);
    salts.put(Salt.BARIUM_CHLORIDE, 1e-5);
    salts.put(Salt.STRONTIUM_CHLORIDE, 5e-4);
    salts.put(Salt.SODIUM_SULFATE, 0.01);
    return salts;
  }

  @Test
  void mixedSolventScreenRetainsMegAndDistinguishesHydrates() {
    ClosedCalciteBrine water = new ClosedCalciteBrine(0.1, 0.003, 0.002, 0.001, 0, 0, salts());
    ClosedCalciteBrine meg = new ClosedCalciteBrine(0.1, 0.003, 0.002, 0.001, 0, 0.30, salts());
    assertEquals(6.52868, water.getInitialPH(), 1e-4);
    assertEquals(6.68735, meg.getInitialPH(), 1e-4);
    Map<String, Double> si = meg.getInitialSaturationIndices();
    assertEquals(5, si.size());
    assertEquals(-0.85327, si.get("CaCO3"), 1e-4);
    assertEquals(2.12197, si.get("BaSO4"), 1e-4);
    assertEquals(0.65484, si.get("SrSO4"), 1e-4);
    assertEquals(-0.74678, si.get("CaSO4_G"), 1e-4);
    assertEquals(-0.84861, si.get("CaSO4_A"), 1e-4);
    assertEquals(si, meg.getFinalSaturationIndices());
    assertThrows(UnsupportedOperationException.class, () -> si.clear());
  }

  @Test
  void calciteExchangeConservesCalciumAndCarbon() {
    ClosedCalciteBrine basic = new ClosedCalciteBrine(0.1, 0.003, 0.002, 1e-5, 0);
    ClosedCalciteBrine acid = new ClosedCalciteBrine(0.1, 0.003, 0.002, 0.001, 0.003);
    assertTrue(basic.getInitialPH() > acid.getInitialPH());
    assertTrue(basic.getInitialSaturationIndex() > 0);
    assertEquals(1, basic.getInitialSaturationIndices().size());
    assertTrue(basic.getNetCalciteMoles() > 0);
    assertTrue(acid.getNetCalciteMoles() < 0);
    assertTrue(acid.getFinalSolidMoles() > 0);
    assertEquals(0, basic.getFinalSaturationIndex(), 1e-7);
    assertEquals(0, acid.getFinalSaturationIndex(), 1e-7);
    assertEquals(0.00201, basic.getDissolvedCarbonMoles() + basic.getFinalSolidMoles(), 1e-9);
    assertEquals(0.006, acid.getDissolvedCalciumMoles() + acid.getFinalSolidMoles(), 1e-9);
  }

  @Test
  void depletedCalciteInGlycolLeavesSolutionUndersaturated() {
    ClosedCalciteBrine result = new ClosedCalciteBrine(0.1, 0.003, 0.002, 0.001, 1e-5, 0.30, salts());
    assertEquals(0, result.getFinalSolidMoles(), 1e-12);
    assertEquals(0.00301, result.getDissolvedCalciumMoles(), 1e-9);
    assertTrue(result.getFinalSaturationIndex() < 0);
    assertTrue(result.getFinalSaturationIndices().get("CaSO4_G") > result.getInitialSaturationIndices().get("CaSO4_G"));
  }

  @Tag("slow")
  @Test
  void simultaneousMineralsShareCalciumAndSulfate() {
    Map<Salt, Double> feed = salts();
    feed.put(Salt.SODIUM_SULFATE, 0.05);
    ClosedCalciteBrine brine = new ClosedCalciteBrine(0.1, 0.05, 0.002, 1e-5, 0, 0.30, feed, true);
    Map<String, Double> amounts = brine.getFinalMineralMoles();
    assertEquals(5, amounts.size());
    for (String name : new String[] {"CaCO3", "CaSO4_G", "BaSO4", "SrSO4"}) {
      assertTrue(amounts.get(name) > 0);
      assertEquals(0, brine.getFinalSaturationIndices().get(name), 1e-7);
    }
    assertEquals(0.0, amounts.get("CaSO4_A"), 0.0);
    assertTrue(brine.getFinalSaturationIndices().get("CaSO4_A") < 0);
    assertTrue(amounts.get("CaSO4_G") + amounts.get("BaSO4") + amounts.get("SrSO4") < 0.05);
    assertEquals(0.05, brine.getDissolvedCalciumMoles() + amounts.get("CaCO3") + amounts.get("CaSO4_G"), 1e-9);
    assertEquals(0.00201, brine.getDissolvedCarbonMoles() + amounts.get("CaCO3"), 1e-9);
    assertThrows(UnsupportedOperationException.class, () -> amounts.clear());
  }

  @Test
  void rejectsInvalidMixtures() {
    assertThrows(IllegalArgumentException.class, () -> new ClosedCalciteBrine(0.1, 0.003, 0.002, 0.001, 0, 1, salts()));
    Map<Salt, Double> invalid = salts();
    invalid.put(Salt.BARIUM_CHLORIDE, -1.0);
    assertThrows(IllegalArgumentException.class,
        () -> new ClosedCalciteBrine(0.1, 0.003, 0.002, 0.001, 0, 0.1, invalid));
  }
}
