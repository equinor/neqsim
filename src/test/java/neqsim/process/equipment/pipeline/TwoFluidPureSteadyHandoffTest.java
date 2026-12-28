package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TwoFluidComponentConservationReport.Phase;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidComponentTransport;
import neqsim.process.equipment.pipeline.twophasepipe.TwoFluidSection;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Regression for accepted pure-fluid phase inventory handoff; no transient interval is advanced.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class TwoFluidPureSteadyHandoffTest {
  /**
   * Keep the complete hydraulic profile and both component inventories at time zero.
   *
   * @throws Exception if the saturation fixture cannot be prepared
   */
  @Test
  void preparedPureFluidRetainsBothPhaseInventoriesWithoutResolvingCellTp() throws Exception {
    for (double gasMassFraction : new double[] {0.025, 0.33}) {
      SystemInterface fluid = preparedCo2(gasMassFraction);
      Stream inlet = new Stream("prepared fluid", fluid);
      TwoFluidPipe pipe = new TwoFluidPipe("handoff", inlet);
      pipe.setUseStreamPhaseSplit(true);
      pipe.setIncludeMassTransfer(false);
      pipe.setLength(13.7);
      pipe.setDiameter(0.044);
      pipe.setNumberOfSections(8);
      pipe.run(UUID.randomUUID());
      assertTrue(pipe.isSteadyStateConverged());
      assertFalse(pipe.isUseConservativeEnergyRecovery());
      double[] p = pipe.getPressureProfile();
      double[] t = pipe.getTemperatureProfile();
      double[] holdup = pipe.getLiquidHoldupProfile();
      double[] ug = pipe.getGasVelocityProfile();
      double[] ul = pipe.getLiquidVelocityProfile();
      pipe.prepareConservativeEnergyTransientFromSteadyState();
      assertTrue(pipe.isUseConservativeEnergyRecovery());
      assertEquals(0.0, pipe.getSimulationTime());
      assertArrayEquals(p, pipe.getPressureProfile());
      assertArrayEquals(t, pipe.getTemperatureProfile());
      assertArrayEquals(holdup, pipe.getLiquidHoldupProfile());
      assertArrayEquals(ug, pipe.getGasVelocityProfile());
      assertArrayEquals(ul, pipe.getLiquidVelocityProfile());
      for (Phase phase : new Phase[] {Phase.GAS, Phase.OIL}) {
        for (double fraction : pipe.getComponentMassFractionProfile(phase, "CO2")) {
          assertEquals(1.0, fraction);
        }
      }
    }
  }

  /**
   * Reconstruct inventory in kg from kg/m and the individual cell lengths without assigning unowned water.
   *
   * @throws Exception if the saturation fixture cannot be prepared
   */
  @Test
  void acceptedInventoryUsesPerCellLengthAndRejectsUnownedWater() throws Exception {
    SystemInterface fluid = preparedCo2(0.33);
    TwoFluidSection wet = section(0.0, 2.0, 3.0, 4.0);
    TwoFluidSection dry = section(2.0, 4.0, 0.0, 3.0);
    TwoFluidComponentTransport transport = TwoFluidComponentTransport.fromAcceptedSteadyState(fluid,
        new TwoFluidSection[] {wet, dry}, null);
    double[][][] inventory = transport.getInventoryKg();
    assertEquals(2.0 * 3.0, inventory[0][0][0]);
    assertEquals(2.0 * 4.0, inventory[0][1][0]);
    assertEquals(0.0, inventory[0][2][0]);
    assertEquals(0.0, inventory[1][0][0]);
    assertEquals(4.0 * 3.0, inventory[1][1][0]);
    wet.setWaterMassPerLength(0.01);
    assertThrows(IllegalArgumentException.class,
        () -> TwoFluidComponentTransport.fromAcceptedSteadyState(fluid, new TwoFluidSection[] {wet}, null));
  }

  /**
   * Build a cell with given accepted inventories per unit length.
   *
   * @param position cell position in metres
   * @param length cell length in metres
   * @param gas gas mass per metre in kg/m
   * @param oil oil mass per metre in kg/m
   * @return initialized section for the inventory calculation
   */
  private static TwoFluidSection section(double position, double length, double gas, double oil) {
    TwoFluidSection section = new TwoFluidSection(position, length, 0.044, 0.0);
    section.setPressure(65.751698e5);
    section.setTemperature(299.0);
    section.setGasMassPerLength(gas);
    section.setOilMassPerLength(oil);
    return section;
  }

  /**
   * Construct a one-component SRK saturation fixture with a specified gas mass fraction.
   *
   * @param gasMassFraction gas mass fraction, dimensionless
   * @return the PH-flashed CO2 stream fluid at 4 kg/s
   * @throws Exception if the bubble or dew point cannot be found
   */
  private static SystemInterface preparedCo2(double gasMassFraction) throws Exception {
    SystemInterface fluid = new SystemSrkEos(298.0, 65.751698);
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule(2);
    SystemInterface bubble = fluid.clone();
    new ThermodynamicOperations(bubble).bubblePointTemperatureFlash();
    bubble.initProperties();
    SystemInterface dew = fluid.clone();
    new ThermodynamicOperations(dew).dewPointTemperatureFlash();
    dew.initProperties();
    // At saturation, energy and the two endpoint enthalpies determine the mass fraction.
    double enthalpy = gasMassFraction * dew.getPhase("gas").getEnthalpy("J/kg")
        + (1.0 - gasMassFraction) * bubble.getPhase("oil").getEnthalpy("J/kg");
    fluid.init(0);
    fluid.setTotalFlowRate(4.0, "kg/sec");
    new ThermodynamicOperations(fluid).PHflash(4.0 * enthalpy, 0);
    fluid.initProperties();
    assertTrue(fluid.hasPhaseType("oil") && fluid.hasPhaseType("gas"));
    return fluid;
  }
}
