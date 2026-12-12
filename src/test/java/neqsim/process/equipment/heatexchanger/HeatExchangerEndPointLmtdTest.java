package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemWaterIF97;

/**
 * Tests for the end-point log-mean temperature difference accessors of {@link HeatExchanger}.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class HeatExchangerEndPointLmtdTest {
  /**
   * Builds a water-to-water counter-flow exchanger with a specified UA.
   *
   * @param hotInC hot inlet temperature in C
   * @param coldInC cold inlet temperature in C
   * @param hotKgPerSec hot mass flow in kg/s
   * @param coldKgPerSec cold mass flow in kg/s
   * @param uaWattPerK UA in W/K
   * @return the exchanger after a steady-state run
   */
  private HeatExchanger waterExchanger(double hotInC, double coldInC, double hotKgPerSec, double coldKgPerSec,
      double uaWattPerK) {
    SystemWaterIF97 hotFluid = new SystemWaterIF97(273.15 + hotInC, 5.0);
    hotFluid.setTotalFlowRate(hotKgPerSec, "kg/sec");
    SystemWaterIF97 coldFluid = new SystemWaterIF97(273.15 + coldInC, 5.0);
    coldFluid.setTotalFlowRate(coldKgPerSec, "kg/sec");
    Stream hot = new Stream("hot", hotFluid);
    Stream cold = new Stream("cold", coldFluid);
    hot.run();
    cold.run();
    HeatExchanger exchanger = new HeatExchanger("E-LMTD", hot, cold);
    exchanger.setUAvalue(uaWattPerK);
    exchanger.run();
    exchanger.run();
    return exchanger;
  }

  /** The end-point UA reproduces the specified UA of the NTU model for nearly constant heat capacity rates. */
  @Test
  void endPointUaMatchesNtuUaForLiquidWater() {
    HeatExchanger exchanger = waterExchanger(90.0, 20.0, 2.0, 3.0, 8000.0);
    double lmtd = exchanger.getLogMeanTemperatureDifference();
    assertTrue(lmtd > 0.0);
    double hotIn = exchanger.getInStream(0).getTemperature("K");
    double hotOut = exchanger.getOutStream(0).getTemperature("K");
    double coldIn = exchanger.getInStream(1).getTemperature("K");
    double coldOut = exchanger.getOutStream(1).getTemperature("K");
    double d1 = hotIn - coldOut;
    double d2 = hotOut - coldIn;
    assertEquals((d1 - d2) / Math.log(d1 / d2), lmtd, 1e-9);
    assertEquals(Math.abs(exchanger.getDuty()) / lmtd, exchanger.getEndPointUA(), 1e-6);
    assertEquals(8000.0, exchanger.getEndPointUA(), 8000.0 * 0.03);
  }

  /** Swapping the stream order does not change the end-point UA because the hot side is detected by temperature. */
  @Test
  void endPointUaIndependentOfStreamOrder() {
    HeatExchanger hotFirst = waterExchanger(80.0, 15.0, 1.5, 2.5, 5000.0);
    SystemWaterIF97 hotFluid = new SystemWaterIF97(273.15 + 80.0, 5.0);
    hotFluid.setTotalFlowRate(1.5, "kg/sec");
    SystemWaterIF97 coldFluid = new SystemWaterIF97(273.15 + 15.0, 5.0);
    coldFluid.setTotalFlowRate(2.5, "kg/sec");
    Stream hot = new Stream("hot", hotFluid);
    Stream cold = new Stream("cold", coldFluid);
    hot.run();
    cold.run();
    HeatExchanger coldFirst = new HeatExchanger("E-swapped", cold, hot);
    coldFirst.setUAvalue(5000.0);
    coldFirst.run();
    coldFirst.run();
    assertEquals(hotFirst.getLogMeanTemperatureDifference(), coldFirst.getLogMeanTemperatureDifference(), 0.05);
    assertEquals(hotFirst.getEndPointUA(), coldFirst.getEndPointUA(), 5000.0 * 0.01);
  }
}
