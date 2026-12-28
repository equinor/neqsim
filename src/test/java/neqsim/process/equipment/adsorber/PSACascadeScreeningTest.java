package neqsim.process.equipment.adsorber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression for the reported PSA hydraulic screening case (Colab #978).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PSACascadeScreeningTest extends neqsim.NeqSimTest {
  /**
   * Reported synthetic shifted syngas at 40 degrees C and 20 t/h.
   *
   * @param pressure feed pressure in bara
   * @return solved feed stream
   */
  private Stream feed(double pressure) {
    SystemInterface fluid = new SystemSrkEos(313.15, pressure);
    fluid.addComponent("hydrogen", 0.75);
    fluid.addComponent("CO2", 0.20);
    fluid.addComponent("CO", 0.03);
    fluid.addComponent("methane", 0.02);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(20000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * The cycle cannot pressurize its tail gas without a pressure source.
   *
   * @param pressure feed pressure at or below tail pressure
   */
  @ParameterizedTest
  @ValueSource(doubles = {1.2, 0.5})
  void rejectsFeedAtOrBelowTailPressure(double pressure) {
    PSACascade cascade = new PSACascade("PSA", feed(pressure));
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, cascade::run);
    assertTrue(error.getMessage().contains("tail-gas pressure"));
  }

  /** The 1 cm bed cannot pass the reported heavy feed; the actual Ergun loss exceeds available head. */
  @Test
  void rejectsImpossiblePackedBedPressureDrop() {
    PSACascade cascade = new PSACascade("PSA", feed(25.0));
    cascade.setBedDiameter(0.01);
    cascade.setBedLength(0.01);
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, cascade::run);
    assertTrue(error.getMessage().contains("packed-bed pressure drop"));
    assertTrue(error.getMessage().contains("superficial velocity"));
  }

  /** Normal geometry must still match the source report's basis and close its component balance. */
  @Test
  void normalCasePreservesPurityAndMass() {
    Stream feed = feed(25.0);
    PSACascade cascade = new PSACascade("PSA", feed);
    cascade.setBedDiameter(2.0);
    cascade.setBedLength(6.0);
    cascade.setConfiguration(PSACascade.CascadeConfiguration.BEDS_8);
    cascade.setPerBedRecoveryTarget(0.90);
    cascade.run();
    assertEquals(0.9979, cascade.getH2Purity(), 0.0001);
    assertEquals(0.93, cascade.getH2Recovery(), 1e-8);
    assertEquals(20000.0,
        cascade.getOutletStream().getFlowRate("kg/hr") + cascade.getTailGasStream().getFlowRate("kg/hr"), 0.001);
    assertEquals(24.82, cascade.getOutletStream().getPressure("bara"), 0.02);
  }

  /** A caller can distinguish capped targets and quantify velocity without relying on a log message. */
  @Test
  void exposesCapAndVelocity() {
    PSACascade cascade = new PSACascade("PSA", feed(25.0));
    cascade.setBedDiameter(2.0);
    cascade.setConfiguration(PSACascade.CascadeConfiguration.BEDS_4);
    assertEquals(0.90, cascade.getUncappedCascadeRecoveryTarget(), 1e-12);
    assertFalse(cascade.isRecoveryTargetCapped());
    cascade.setConfiguration(PSACascade.CascadeConfiguration.BEDS_12);
    assertEquals(0.97, cascade.getUncappedCascadeRecoveryTarget(), 1e-12);
    assertTrue(cascade.isRecoveryTargetCapped());
    assertEquals(0.93, cascade.getCascadeRecoveryTarget(), 1e-12);
    assertEquals(0.16115, cascade.getFeedSuperficialVelocity(), 0.001);
  }

  /** Failure after a solved run does not replace either public product stream or its last accepted rate. */
  @Test
  void impossibleGeometryDoesNotPublishNewProducts() {
    PSACascade cascade = new PSACascade("PSA", feed(25.0));
    cascade.run();
    double product = cascade.getOutletStream().getFlowRate("kg/hr");
    double tail = cascade.getTailGasStream().getFlowRate("kg/hr");
    cascade.setBedDiameter(0.01);
    cascade.setBedLength(0.01);
    assertThrows(IllegalArgumentException.class, cascade::run);
    assertEquals(product, cascade.getOutletStream().getFlowRate("kg/hr"), 1e-8);
    assertEquals(tail, cascade.getTailGasStream().getFlowRate("kg/hr"), 1e-8);
  }
}
