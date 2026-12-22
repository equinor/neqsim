package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.util.exception.IsNaNException;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.util.steam.Iapws_if97;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Basic regression test for the water IAPWS-IF97 system implementation.
 */
public class SystemWaterIF97Test {
  @Test
  public void testPureWaterProperties() {
    SystemInterface sys = new SystemWaterIF97(373.15, 1.0);
    sys.init(0);
    sys.init(1);
    sys.init(2);
    new ThermodynamicOperations(sys).TPflash();

    double pMPa = 0.1; // 1 bar
    double molarMass = sys.getPhase(0).getComponent(0).getMolarMass();

    double expectedVm = Iapws_if97.v_pt(pMPa, 373.15) * molarMass * 1e5;
    assertEquals(expectedVm, sys.getPhase(0).getMolarVolume(), 1e-8, "molar volume");

    double expectedH = Iapws_if97.h_pt(pMPa, 373.15) * molarMass * 1e3;
    assertEquals(expectedH, sys.getPhase(0).getEnthalpy(), 1e-4, "enthalpy");
  }

  @Test
  public void testTpFlashPhaseAndProperties() {
    SystemInterface gas = new SystemWaterIF97(298.15, 1.0);
    gas.init(0);
    gas.init(1);
    gas.init(2);
    gas.setTemperature(400.0);
    gas.setPressure(1.0);
    ThermodynamicOperations opsGas = new ThermodynamicOperations(gas);
    opsGas.TPflash();
    assertEquals(PhaseType.GAS, gas.getPhase(0).getType());
    double molarMassG = gas.getPhase(0).getComponent(0).getMolarMass();
    double expectedVmG = Iapws_if97.v_pt(0.1, 400.0) * molarMassG * 1e5;
    assertEquals(expectedVmG, gas.getPhase(0).getMolarVolume(), 1e-8, "molar volume");
    double expectedHG = Iapws_if97.h_pt(0.1, 400.0) * molarMassG * 1e3;
    assertEquals(expectedHG, gas.getPhase(0).getEnthalpy(), 1e-4, "enthalpy");
    double expectedSG = Iapws_if97.s_pt(0.1, 400.0) * molarMassG * 1e3;
    assertEquals(expectedSG, gas.getPhase(0).getEntropy(), 1e-4, "entropy");
    double expectedCpG = Iapws_if97.cp_pt(0.1, 400.0) * molarMassG * 1e3;
    assertEquals(expectedCpG, gas.getPhase(0).getCp(), 1e-4, "cp");

    SystemInterface liq = new SystemWaterIF97(298.15, 1.0);
    liq.init(0);
    liq.init(1);
    liq.init(2);
    liq.setTemperature(300.0);
    liq.setPressure(1.0);
    ThermodynamicOperations opsLiq = new ThermodynamicOperations(liq);
    opsLiq.TPflash();
    assertEquals(PhaseType.AQUEOUS, liq.getPhase(0).getType());
    double molarMassL = liq.getPhase(0).getComponent(0).getMolarMass();
    double expectedVmL = Iapws_if97.v_pt(0.1, 300.0) * molarMassL * 1e5;
    assertEquals(expectedVmL, liq.getPhase(0).getMolarVolume(), 1e-8, "molar volume");
    double expectedHL = Iapws_if97.h_pt(0.1, 300.0) * molarMassL * 1e3;
    assertEquals(expectedHL, liq.getPhase(0).getEnthalpy(), 1e-4, "enthalpy");
    double expectedSL = Iapws_if97.s_pt(0.1, 300.0) * molarMassL * 1e3;
    assertEquals(expectedSL, liq.getPhase(0).getEntropy(), 1e-4, "entropy");
    double expectedCpL = Iapws_if97.cp_pt(0.1, 300.0) * molarMassL * 1e3;
    assertEquals(expectedCpL, liq.getPhase(0).getCp(), 1e-4, "cp");
  }

  @Test
  public void testPhFlashPhase() {
    SystemInterface gas = new SystemWaterIF97(400.0, 1.0);
    gas.init(0);
    gas.init(1);
    gas.init(2);
    double molarMassG = gas.getPhase(0).getComponent(0).getMolarMass();
    double hGas = Iapws_if97.h_pt(0.1, 400.0) * molarMassG * 1e3;

    ThermodynamicOperations ops = new ThermodynamicOperations(gas);
    ops.PHflash2(hGas, 0);
    assertEquals(PhaseType.GAS, gas.getPhase(0).getType());
    assertEquals(400.0, gas.getTemperature(), 1e-6);

    SystemInterface liq = new SystemWaterIF97(300.0, 1.0);
    liq.init(0);
    liq.init(1);
    liq.init(2);
    double molarMassL = liq.getPhase(0).getComponent(0).getMolarMass();
    double hLiq = Iapws_if97.h_pt(0.1, 300.0) * molarMassL * 1e3;

    ThermodynamicOperations ops2 = new ThermodynamicOperations(liq);
    ops2.PHflash2(hLiq, 0);
    assertEquals(PhaseType.AQUEOUS, liq.getPhase(0).getType());
    assertEquals(300.0, liq.getTemperature(), 1e-6);
  }

  @ParameterizedTest
  @ValueSource(doubles = {273.15, 298.15, 323.15, 373.15, 423.15, 473.15, 573.15, 623.15, 625.0, 640.0})
  void bubblePointUsesRegionFour(double temperature) throws IsNaNException {
    double pressure = 10.0 * Iapws_if97.psat_t(temperature);
    SystemWaterIF97 water = new SystemWaterIF97(temperature, 1.0);
    water.addComponent("water", 1.0);
    ThermodynamicOperations ops = new ThermodynamicOperations(water);
    ops.bubblePointPressureFlash(false);
    assertEquals(pressure, water.getPressure(), 1e-10);
    assertEquals(temperature, water.getTemperature(), 0.0);
    assertLiquid(water);

    water.setPressure(2.0);
    ops.bubblePointPressureFlash(true);
    assertEquals(pressure, water.getPressure(), 1e-10);
    water.setPressure(3.0);
    ops.bubblePointPressureFlash();
    assertEquals(pressure, water.getPressure(), 1e-10);

    water.setTemperature(450.0);
    ops.bubblePointTemperatureFlash();
    assertEquals(temperature, water.getTemperature(), 1e-9);
    assertEquals(pressure, water.getPressure(), 1e-10);
    assertLiquid(water);
    water.setTemperature(temperature + 1e-5);
    water.init(1);
    assertEquals(PhaseType.GAS, water.getPhase(0).getType());
  }

  private static void assertLiquid(SystemInterface water) {
    assertEquals(1, water.getNumberOfPhases());
    assertEquals(PhaseType.AQUEOUS, water.getPhase(0).getType());
    assertEquals(2.0, water.getPhase(0).getNumberOfMolesInPhase(), 1e-12);
    assertEquals(1.0, water.getBeta(0), 1e-12);
    double p = water.getPressure() / 10.0;
    double t = water.getTemperature();
    assertEquals(Iapws_if97.h_pt(p, t - 1e-7), water.getEnthalpy("kJ/kg"), 1e-5);
  }

  @Test
  void bubblePointRejectsUnsupportedRegionsWithoutChangingState() {
    for (double temperature : new double[] {273.0, 647.1, 650.0}) {
      SystemWaterIF97 water = new SystemWaterIF97(temperature, 1.0);
      assertThrows(IsNaNException.class, () -> new ThermodynamicOperations(water).bubblePointPressureFlash(false));
      assertEquals(1.0, water.getPressure(), 0.0);
    }
    for (double pressure : new double[] {0.005, 220.65, 225.0}) {
      SystemWaterIF97 water = new SystemWaterIF97(300.0, pressure);
      assertThrows(IsNaNException.class, () -> new ThermodynamicOperations(water).bubblePointTemperatureFlash());
      assertEquals(300.0, water.getTemperature(), 0.0);
    }
  }

  @Test
  void independentRegionFourValuesAndSeawaterExclusion() throws IsNaNException {
    SystemWaterIF97 water = new SystemWaterIF97(500.0, 1.0);
    ThermodynamicOperations ops = new ThermodynamicOperations(water);
    ops.bubblePointPressureFlash();
    assertEquals(26.3889776, water.getPressure(), 1e-7);
    water.setPressure(10.0);
    ops.bubblePointTemperatureFlash();
    assertEquals(453.035632, water.getTemperature(), 1e-6);
    SystemSeawater seawater = new SystemSeawater();
    assertFalse(seawater.tryDirectBubblePoint(true));
    assertFalse(seawater.tryDirectBubblePoint(false));
    assertEquals(1.01325, seawater.getPressure(), 0.0);
  }

  /**
   * Independent IAPWS97 1.5.4 Python reference, P in MPa. Use the entropy and enthalpy of IAPWS97(P=5, T=723.15) in
   * IAPWS97(P=2, s=...) and IAPWS97(P=2, h=...).
   */
  @Test
  void freshSuperheatedSteamUsesMassBasisBeforeFirstInit() {
    SystemWaterIF97 water = new SystemWaterIF97(600.0, 20.0);
    water.addComponent("water", 1.0);
    ThermodynamicOperations ops = new ThermodynamicOperations(water);
    ops.PSflash(6.820751887205006, "kJ/kgK");
    water.initProperties();
    assertEquals(586.2982153, water.getTemperature(), 1e-5);
    assertEquals(3054.532557, water.getEnthalpy("kJ/kg"), 1e-5);
    assertEquals(PhaseType.GAS, water.getPhase(0).getType());
    SystemWaterIF97 throttled = new SystemWaterIF97(600.0, 20.0);
    new ThermodynamicOperations(throttled).PHflash(3317.031975369388, "kJ/kg");
    throttled.initProperties();
    assertEquals(704.4687687, throttled.getTemperature(), 1e-5);
    assertEquals(3317.0319754, throttled.getEnthalpy("kJ/kg"), 1e-5);
  }

  /**
   * Expansion from 5 MPa and 723.15 K, compared with iapws 1.5.4 IAPWS97(P=p, s=6.820751887205006).
   *
   * @param pressure discharge pressure in bara
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.0, 0.1})
  void wetSteamSurvivesReinitialization(double pressure) {
    SystemWaterIF97 water = new SystemWaterIF97(600.0, pressure);
    water.addComponent("water", 1.0);
    ThermodynamicOperations ops = new ThermodynamicOperations(water);
    ops.PSflash(6.820751887205006, "kJ/kgK");
    double quality = pressure == 1.0 ? 0.911157058 : 0.822906811;
    double h = pressure == 1.0 ? 2474.385530 : 2160.266811;
    water.initProperties();
    assertEquals(2, water.getNumberOfPhases());
    assertEquals(PhaseType.GAS, water.getPhase(0).getType());
    assertEquals(PhaseType.AQUEOUS, water.getPhase(1).getType());
    assertEquals(quality, water.getBeta(0), 1e-7);
    assertEquals(2.0 * quality, water.getPhase(0).getNumberOfMolesInPhase(), 1e-7);
    assertEquals(2.0 * (1 - quality), water.getPhase(1).getNumberOfMolesInPhase(), 1e-7);
    assertEquals(h, water.getEnthalpy("kJ/kg"), 1e-4);
    assertEquals(6.8207518872, water.getEntropy("kJ/kgK"), 1e-8);
    ops.PHflash(h, "kJ/kg");
    water.initProperties();
    assertEquals(quality, water.getBeta(0), 1e-7);
    assertEquals(Iapws_if97.tsat_p(pressure / 10), water.getTemperature(), 1e-7);
    assertEquals(water.getTemperature(), water.getPhase(1).getTemperature(), 1e-9);
    assertEquals(h, water.getEnthalpy("kJ/kg"), 1e-6);
    water.setTemperature(300);
    ops.TPflash();
    assertLiquid(water);
  }

  /** Saturated liquid and vapor enthalpies from iapws 1.5.4 IAPWS97(P=2, x=0 or 1). */
  @Test
  void saturationEndpointsRemainDistinct() throws IsNaNException {
    SystemWaterIF97 water = new SystemWaterIF97(400, 20);
    ThermodynamicOperations ops = new ThermodynamicOperations(water);
    ops.PHflash(2798.384140241516, "kJ/kg");
    water.initProperties();
    assertEquals(1, water.getNumberOfPhases());
    assertEquals(PhaseType.GAS, water.getPhase(0).getType());
    assertEquals(6.339164377, water.getEntropy("kJ/kgK"), 1e-7);
    assertEquals(20, ((neqsim.thermo.phase.PhaseWaterIAPWS) water.getPhase(0)).calcPressure(), 1e-7);
    ops.PHflash(908.6218511364568, "kJ/kg");
    assertEquals(PhaseType.AQUEOUS, water.getPhase(0).getType());
    assertEquals(2.447023908, water.getEntropy("kJ/kgK"), 1e-7);
    ops.PHflash(2798.384140241516, "kJ/kg");
    ops.bubblePointTemperatureFlash();
    assertEquals(PhaseType.AQUEOUS, water.getPhase(0).getType());
    water.setPressure(180);
    ops.PHflash(1600, "kJ/kg");
    assertEquals(1600, water.getEnthalpy("kJ/kg"), 1e-5);
    water.setPressure(1001);
    assertThrows(IllegalArgumentException.class, () -> ops.PHflash(1600, "kJ/kg"));
  }

  /** Check subcooled round trips using extensive and molar units, and reject invalid inputs without state changes. */
  @Test
  void liquidAndInvalidSpecifications() {
    SystemWaterIF97 water = new SystemWaterIF97(320, 50);
    ThermodynamicOperations ops = new ThermodynamicOperations(water);
    ops.TPflash();
    double h = water.getEnthalpy();
    double s = water.getEntropy("J/molK");
    water.setTemperature(700);
    ops.PHflash(h, 0, 1e-9);
    assertEquals(320, water.getTemperature(), 1e-6);
    water.setTemperature(700);
    ops.PSflash(s, "J/molK");
    assertEquals(320, water.getTemperature(), 1e-6);
    assertThrows(IllegalArgumentException.class, () -> ops.PSflash(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> ops.PHflash(-1e6, "kJ/kg"));
    assertEquals(320, water.getTemperature(), 1e-6);
  }

  /** Check both caloric inversions across compressed, supercritical and wet steam states. */
  @Test
  void denseWaterFlashes() {
    SystemWaterIF97 water = new SystemWaterIF97(300, 250);
    ThermodynamicOperations ops = new ThermodynamicOperations(water);
    for (double t : new double[] {610, 635, 650, 670, 780}) {
      ops.PHflash(Iapws_if97.h_pt(25, t), "kJ/kg");
      assertEquals(t, water.getTemperature(), 1e-6);
      ops.PSflash(Iapws_if97.s_pt(25, t), "kJ/kgK");
      assertEquals(t, water.getTemperature(), 1e-6);
    }
    water.setPressure(200);
    double ts = Iapws_if97.tsat_p(20);
    double h = 0.7 * Iapws_if97.h_pt(20, ts, true) + 0.3 * Iapws_if97.h_pt(20, ts, false);
    ops.PHflash(h, "kJ/kg");
    assertEquals(0.3, water.getBeta(0), 1e-8);
    ops.PSflash(water.getEntropy());
    water.initProperties();
    assertEquals(2, water.getNumberOfPhases());
    assertEquals(0.3, water.getBeta(0), 1e-8);
    assertEquals(ts, water.getTemperature(), 1e-7);
    assertEquals(h, water.getEnthalpy("kJ/kg"), 1e-5);
  }
}
