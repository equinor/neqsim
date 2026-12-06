package neqsim.process.equipment.valve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.valve.ControlValveSizing_IEC_60534;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks the distinction between a rated Kv and the effective Kv at partial travel (issue #5530).
 *
 * @author NeqSim
 * @version 1.0
 */
class IecValveOpeningPressureTest {
  /**
   * Checks the unchoked IEC liquid pressure drop against the Kv equation.
   *
   * @param standard IEC sizing strategy
   * @param withGeometry use the turbulent full calculation with matched valve and line diameters
   * @param inletBara inlet pressure in bara
   * @param opening linear valve travel in percent
   */
  @ParameterizedTest
  @CsvSource({"IEC 60534, false, 14, 100", "IEC 60534, false, 14, 70", "IEC 60534, false, 14, 40",
      "IEC 60534, false, 60, 50", "IEC 60534, false, 60, 40", "IEC 60534 full, false, 14, 40",
      "IEC 60534 full, true, 14, 40"})
  void liquidPressureDropUsesOneOpeningFactor(String standard, boolean withGeometry, double inletBara, double opening) {
    SystemSrkEos fluid = new SystemSrkEos(293.15, inletBara);
    fluid.addComponent("nC10", 1.0);
    fluid.setMixingRule("classic");
    Stream inlet = new Stream("decane", fluid);
    inlet.run();
    inlet.setFlowRate(1333.0 * inlet.getFluid().getDensity("kg/m3"), "kg/hr");
    inlet.run();

    ThrottlingValve valve = new ThrottlingValve("liquid valve", inlet);
    valve.getMechanicalDesign().setValveSizingStandard(standard);
    if (withGeometry) {
      ControlValveSizing_IEC_60534 sizing = (ControlValveSizing_IEC_60534) valve.getMechanicalDesign()
          .getValveSizingMethod();
      configureMatchedDiameters(sizing);
    }
    valve.getMechanicalDesign().setValveCharacterization("linear");
    valve.setCv(4000.0, "US");
    valve.setPercentValveOpening(opening);
    valve.setIsCalcOutPressure(true);
    valve.run();

    double effectiveKv = 4000.0 / 1.156 * opening / 100.0;
    double expectedDrop = inlet.getFluid().getDensity("kg/m3") / 999.103 * Math.pow(1333.0 / effectiveKv, 2);
    assertEquals(expectedDrop, inletBara - valve.getOutletStream().getPressure("bara"), 1.0e-5);
    assertEquals(inlet.getFlowRate("mole/sec"), valve.calculateMolarFlow(), inlet.getFlowRate("mole/sec") * 1.0e-5);
  }

  /**
   * A rated Kv sized at partial travel must recover its design gas outlet pressure and flow.
   *
   * @param standard IEC sizing strategy
   * @param withGeometry use the turbulent full calculation with matched valve and line diameters
   */
  @ParameterizedTest
  @CsvSource({"IEC 60534, false", "IEC 60534 full, false", "IEC 60534 full, true"})
  void gasPressureUsesEffectiveKv(String standard, boolean withGeometry) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream inlet = new Stream("gas", fluid);
    inlet.setFlowRate(20000.0, "kg/hr");
    inlet.run();
    ThrottlingValve valve = new ThrottlingValve("gas valve", inlet);
    valve.getMechanicalDesign().setValveSizingStandard(standard);
    valve.getMechanicalDesign().setValveCharacterization("linear");
    valve.setIsCalcOutPressure(true);

    ControlValveSizing_IEC_60534 sizing = (ControlValveSizing_IEC_60534) valve.getMechanicalDesign()
        .getValveSizingMethod();
    if (withGeometry) {
      configureMatchedDiameters(sizing);
    }
    double targetBara = 49.0;
    double ratedKv = (double) sizing
        .sizeControlValveGas(inlet.getTemperature("K"), fluid.getMolarMass("gr/mol"), inlet.getFluid().getGamma2(),
            inlet.getFluid().getZ(), 50.0e5, targetBara * 1e5, inlet.getFlowRate("m3/sec"), 40.0)
        .get("Kv");
    valve.setKv(ratedKv);
    valve.setPercentValveOpening(40.0);
    valve.run();
    assertEquals(targetBara, valve.getOutletPressure(), 0.0001);
    assertEquals(inlet.getFlowRate("m3/sec"),
        sizing.calculateFlowRateFromValveOpening(ratedKv * 0.4, inlet, valve.getOutletStream()), 1.0e-5);
  }

  /**
   * Exercise the full turbulent calculation with zero reducer loss.
   *
   * @param sizing valve sizing model
   */
  private static void configureMatchedDiameters(ControlValveSizing_IEC_60534 sizing) {
    sizing.setD(0.3);
    sizing.setD1(0.3);
    sizing.setD2(0.3);
    sizing.setAllowLaminar(false);
  }
}
