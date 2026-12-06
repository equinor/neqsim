package neqsim.process.measurementdevice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

class pHProbeTest {
  private static final Logger logger = LogManager.getLogger(pHProbeTest.class);

  /** Logger object for class. */

  static SystemInterface testFluid;
  static StreamInterface stream_1;

  @BeforeEach
  void setUp() {
    SystemInterface testFluid = new SystemSrkCPAstatoil(318.15, 50.0);
    testFluid.addComponent("nitrogen", 1.205);
    testFluid.addComponent("CO2", 1.340);
    testFluid.addComponent("methane", 87.974);
    testFluid.addComponent("ethane", 5.258);
    testFluid.addComponent("propane", 3.283);
    testFluid.addComponent("i-butane", 0.082);
    testFluid.addComponent("n-butane", 0.487);
    testFluid.addComponent("i-pentane", 0.056);
    testFluid.addComponent("n-pentane", 1.053);
    testFluid.addComponent("nC10", 14.053);
    testFluid.addComponent("water", 141.053);
    testFluid.setMixingRule(10);
    testFluid.setMultiPhaseCheck(true);
    stream_1 = new Stream("Stream1", testFluid);
    stream_1.run();
  }

  @Test
  void testGetMeasuredValue() {
    pHProbe phmeasurement = new pHProbe(stream_1);
    phmeasurement.run();
    logger.info("pH " + phmeasurement.getMeasuredValue());
    assertEquals(5.04, phmeasurement.getMeasuredValue(), 0.01);
  }

  @Test
  void testGetMeasuredValueWithAlkalinity() {
    pHProbe phmeasurement = new pHProbe(stream_1);
    phmeasurement.setAlkalinity(50.0);
    phmeasurement.run();
    logger.info("pH " + phmeasurement.getMeasuredValue());
    double measuredPH = phmeasurement.getMeasuredValue();
    // Numerical reference for this synthetic feed with the corrected dissolved-gas permittivities.
    assertEquals(13.657, measuredPH, 0.01);

    // Independent check from hydroxide and water on the same mole-fraction activity scale as the probe.
    // The forward waterreac correlation in REACTIONDATA gives K = a(H3O+) a(OH-) / a(water)^2 at 318.15 K.
    PhaseInterface aqueous = phmeasurement.reactiveThermoSystem.getPhase("aqueous");
    int water = aqueous.getComponent("water").getComponentNumber();
    int hydroxide = aqueous.getComponent("OH-").getComponentNumber();
    double waterActivity = aqueous.getComponent(water).getx() * aqueous.getActivityCoefficient(water, water);
    double hydroxideActivity = aqueous.getComponent(hydroxide).getx()
        * aqueous.getActivityCoefficient(hydroxide, water);
    double waterIonProduct = 1.289455325e-17;
    assertEquals(-Math.log10(waterIonProduct * waterActivity * waterActivity / hydroxideActivity), measuredPH, 1.0e-6);
    assertEquals(1, phmeasurement.reactiveThermoSystem.getNumberOfPhases());
    assertEquals(1, phmeasurement.reactiveThermoSystem.getMaxNumberOfPhases());
    assertTrue(phmeasurement.reactiveThermoSystem.isForcePhaseTypes());
    assertTrue(phmeasurement.reactiveThermoSystem.hasPhaseType("aqueous"));
    assertTrue(Math.abs(
        phmeasurement.reactiveThermoSystem.getChemicalReactionOperations().getReactivePhaseChargeMoles()) <= 1.0e-8);
    assertTrue(phmeasurement.reactiveThermoSystem.getChemicalReactionOperations()
        .getMaximumAbsoluteReactionLogResidual() <= 2.0e-6);
    assertTrue(phmeasurement.reactiveThermoSystem.getChemicalReactionOperations()
        .getMaximumAbsoluteElementBalanceResidual() <= 1.0e-8);
  }
}
