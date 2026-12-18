package neqsim.process.mechanicaldesign.valve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/** Regression for single-liquid IEC sizing and the inverse calculations used by a throttling valve. */
class LiquidValvePressureBasisTest {
  private Stream water(double temperatureC) {
    SystemSrkCPAstatoil fluid = new SystemSrkCPAstatoil(273.15 + temperatureC, 6.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule(10);
    Stream stream = new Stream("water", fluid);
    stream.setFlowRate(50000.0, "kg/hr");
    stream.run();
    return stream;
  }

  @Test
  void rejectsUnavailablePureLiquidPressureDataWhenChokingIsEnabled() {
    Stream inlet = water(90.0);
    ThrottlingValve valve = new ThrottlingValve("incomplete data", inlet);
    valve.getMechanicalDesign().setValveSizingStandard("IEC 60534");
    valve.setOutletPressure(1.0, "bara");
    valve.run();
    ControlValveSizing_IEC_60534 sizing = (ControlValveSizing_IEC_60534) valve.getMechanicalDesign()
        .getValveSizingMethod();
    inlet.getFluid().getPhase(0).getComponent(0).setPC(0.0);
    assertThrows(IllegalArgumentException.class, () -> sizing.calcValveSize(100.0));
    assertThrows(IllegalArgumentException.class,
        () -> sizing.calculateFlowRateFromValveOpening(25.0, inlet, valve.getOutletStream()));
  }

  /**
   * Reproduce the 90 C water case and a colder control. The IEC 60534-2-1 turbulent liquid equation uses absolute
   * saturation and critical pressures in the liquid critical pressure ratio.
   *
   * @param standard IEC model without attached fittings
   */
  @ParameterizedTest
  @ValueSource(strings = {"IEC 60534", "IEC 60534 full"})
  void sizingAndFlowUseTheSameVapourPressure(String standard) {
    for (double temperature : new double[] {20.0, 90.0}) {
      Stream inlet = water(temperature);
      double density = inlet.getFluid().getDensity("kg/m3");
      double flow = inlet.getFlowRate("m3/sec");
      double psat = inlet.getFluid().getPhase(0).getComponent(0).getAntoineVaporPressure(temperature + 273.15);
      double pc = inlet.getFluid().getPhase(0).getComponent(0).getPC();
      assertEquals(temperature == 90.0 ? 0.700 : 0.0234, psat, 0.001);
      double ff = 0.96 - 0.28 * Math.sqrt(psat / pc);
      double limitBar = 0.9 * 0.9 * (6.0 - ff * psat);
      for (double downstream : new double[] {4.0, 1.7, 1.6, 1.0}) {
        ThrottlingValve valve = new ThrottlingValve("test", inlet);
        valve.getMechanicalDesign().setValveSizingStandard(standard);
        valve.setAllowChoked(true);
        valve.setOutletPressure(downstream, "bara");
        valve.run();
        ControlValveSizing_IEC_60534 sizing = (ControlValveSizing_IEC_60534) valve.getMechanicalDesign()
            .getValveSizingMethod();
        Map<String, Object> result = sizing.calcValveSize(100.0);
        double dpBar = 6.0 - downstream;
        double expected = flow * 3600.0 * Math.sqrt(density / (999.103 * Math.min(dpBar, limitBar)));
        assertEquals(ff, (double) result.get("FF"), 1e-10);
        assertEquals(dpBar >= limitBar, result.get("choked"));
        assertEquals(expected, valve.getKv(), 1e-7);
        assertEquals(flow, sizing.calculateFlowRateFromValveOpening(expected, inlet, valve.getOutletStream()),
            flow * 1.0e-10);
        assertEquals(50.0,
            sizing.calculateValveOpeningFromFlowRateLiquid(flow, 2.0 * expected, inlet, valve.getOutletStream()),
            1.0e-7);
        if (dpBar < limitBar) {
          assertEquals(downstream * 1e5, sizing.findOutletPressureForFixedKv(expected, inlet), 0.01);
        }
        sizing.setAllowChoked(false);
        assertEquals(flow * 3600.0 * Math.sqrt(density / (999.103 * dpBar)),
            (double) sizing.calcValveSize(100.0).get("Kv"), 1e-7);
        assertEquals(6.0, inlet.getPressure("bara"), 1e-10);
        assertEquals(temperature, inlet.getTemperature("C"), 1e-8);
        assertTrue(Double.isFinite(inlet.getFluid().getDensity("kg/m3")));
      }
    }
  }
}
