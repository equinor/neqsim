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
  @ValueSource(doubles = {273.15, 298.15, 323.15, 373.15, 423.15, 473.15, 573.15, 623.15})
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
    for (double temperature : new double[] {273.0, 625.0, 650.0}) {
      SystemWaterIF97 water = new SystemWaterIF97(temperature, 1.0);
      assertThrows(IsNaNException.class, () -> new ThermodynamicOperations(water).bubblePointPressureFlash(false));
      assertEquals(1.0, water.getPressure(), 0.0);
    }
    for (double pressure : new double[] {0.005, 170.0, 225.0}) {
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
}
