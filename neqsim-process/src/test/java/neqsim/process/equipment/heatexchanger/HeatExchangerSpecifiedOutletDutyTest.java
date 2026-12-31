package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression: {@link HeatExchanger#getDuty()} must report the transferred heat when one outlet temperature is specified
 * ("outTemperature" specification), with the same sign convention as the UA path (enthalpy change of stream 1).
 */
class HeatExchangerSpecifiedOutletDutyTest {

  private static SystemInterface gas(double tC) {
    SystemInterface f = new SystemSrkEos(273.15 + tC, 50.0);
    f.addComponent("methane", 0.9);
    f.addComponent("ethane", 0.1);
    f.setMixingRule("classic");
    return f;
  }

  private static SystemInterface water(double tC) {
    SystemInterface f = new SystemSrkEos(273.15 + tC, 10.0);
    f.addComponent("water", 1.0);
    f.setMixingRule("classic");
    return f;
  }

  private static double[] run(int specifiedSide) {
    Stream hot = new Stream("hot", gas(120.0));
    hot.setFlowRate(10.0, "kg/sec");
    Stream cold = new Stream("cold", water(20.0));
    cold.setFlowRate(20.0, "kg/sec");
    HeatExchanger hx = specifiedSide == 0 ? new HeatExchanger("hx", hot, cold) : new HeatExchanger("hx", cold, hot);
    hx.setOutStreamSpecificationNumber(0);
    hx.setOutTemperature(specifiedSide == 0 ? 50.0 : 40.0, "C");
    ProcessSystem ps = new ProcessSystem();
    ps.add(hot);
    ps.add(cold);
    ps.add(hx);
    ps.run();
    double dh0 = hx.getOutStream(0).getFluid().getEnthalpy() - hx.getInStream(0).getFluid().getEnthalpy();
    double dh1 = hx.getOutStream(1).getFluid().getEnthalpy() - hx.getInStream(1).getFluid().getEnthalpy();
    return new double[] {hx.getDuty(), dh0, dh1};
  }

  @Test
  void dutyEqualsEnthalpyChangeOfStreamOneWhenStreamZeroIsSpecified() {
    double[] r = run(0);
    assertTrue(Math.abs(r[0]) > 1.0e5, "duty must not be zero");
    assertEquals(r[2], r[0], 1.0e-6 * Math.abs(r[2]));
    assertEquals(-r[1], r[2], 1.0e-3 * Math.abs(r[2]), "energy balance hot vs cold");
    assertTrue(r[0] > 0.0, "cold stream 1 is heated");
  }

  @Test
  void dutyEqualsEnthalpyChangeOfStreamOneWhenColdSideIsStreamZero() {
    double[] r = run(1);
    assertTrue(Math.abs(r[0]) > 1.0e5, "duty must not be zero");
    assertEquals(r[2], r[0], 1.0e-6 * Math.abs(r[2]));
    assertTrue(r[0] < 0.0, "hot stream 1 is cooled");
  }
}
