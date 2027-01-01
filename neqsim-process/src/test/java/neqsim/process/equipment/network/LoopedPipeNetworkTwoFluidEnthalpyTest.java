package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;
import neqsim.process.equipment.network.LoopedPipeNetwork.PipeModelType;
import neqsim.process.equipment.network.LoopedPipeNetwork.SolverType;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks inlet phase and energy ownership, not downstream two-fluid energy closure.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class LoopedPipeNetworkTwoFluidEnthalpyTest {
  private static final double EXPORT_DIAMETER_M = 0.075;

  /** A standalone two-fluid thermodynamic refresh must not overwrite the prepared PH boundary. */
  @Test
  void firstSteadyCellRetainsPurePhFeedWithEitherMassTransferMode() {
    for (boolean massTransfer : new boolean[] {false, true}) {
      SystemInterface liquid = feed(66.0, 295.0);
      SystemInterface gas = feed(66.0, 305.0);
      double enthalpy = 0.75 * liquid.getEnthalpy("J/kg") + 0.25 * gas.getEnthalpy("J/kg");
      new ThermodynamicOperations(liquid).PHflash(enthalpy, "J/kg");
      liquid.initProperties();
      Stream inlet = new Stream("Owned PH inlet", liquid);
      inlet.setSpecification("PH");
      inlet.run();
      assertTrue(inlet.getFluid().hasPhaseType("gas"));
      assertTrue(inlet.getFluid().hasPhaseType("oil"));
      TwoFluidPipe model = new TwoFluidPipe("Short two-fluid spool", inlet);
      model.setLength(2.0);
      model.setDiameter(EXPORT_DIAMETER_M);
      model.setNumberOfSections(4);
      model.setIncludeMassTransfer(massTransfer);
      model.run();
      assertTrue(model.isSteadyStateConverged());
      assertFirstSection(model, inlet.getFluid());
    }
  }

  /** Switching just the export edge must preserve the mixed donor in either declaration direction. */
  @Test
  void switchesFromBeggsBrillToTwoFluidOnTheSameNetwork() {
    for (boolean reverse : new boolean[] {false, true}) {
      LoopedPipeNetwork network = new LoopedPipeNetwork("CO2 mixing and export");
      network.setSolverType(SolverType.NEWTON_RAPHSON);
      network.setThermalHydraulicsEnabled(true);
      SystemInterface cold = feed(66.0, 295.0);
      network.setFluidTemplate(cold);
      network.addSourceNode("cold", 66.0, 7200.0);
      network.addSourceNode("hot", 66.0, 7200.0);
      network.addJunctionNode("manifold", 0.0);
      network.addSinkNode("host", 14400.0, 0.0);
      network.setNodeFluid("cold", cold);
      network.setNodeFluid("hot", feed(66.0, 305.0));
      pipe(network, "cold", "manifold", "cold jumper", 20.0);
      pipe(network, "manifold", "hot", "hot jumper", 20.0);
      NetworkPipe export = pipe(network, reverse ? "host" : "manifold", reverse ? "manifold" : "host", "export", 2.0);
      export.setMultiphaseSegments(4);
      export.setTwoFluidEquilibriumMassTransferEnabled(false);
      export.setHydraulicModelType(PipeModelType.BEGGS_BRILL);
      network.run(UUID.randomUUID());
      assertTrue(network.isConverged());
      export.setHydraulicModelType(PipeModelType.TWO_FLUID);
      network.run(UUID.randomUUID());
      assertTrue(network.isConverged());
      assertEquals("TWO_FLUID_CONVERGED", export.getHydraulicModelStatus());
      assertEquals(reverse ? -4.0 : 4.0, export.getFlowRate(), 1.0e-8);
      SystemInterface mixed = network.getNodeFluid("manifold");
      SystemInterface inlet = export.getInletFluid();
      assertTrue(inlet.hasPhaseType("gas"));
      assertTrue(inlet.hasPhaseType("oil"));
      assertEquals(mixed.getEnthalpy("J/kg"), inlet.getEnthalpy("J/kg"), 0.1);
      assertFirstSectionPhaseRates(export.getTwoFluidModel(), inlet);
    }
  }

  /**
   * Compare phase rates and static enthalpy flux, reconstructed using each phase's slip velocity.
   *
   * @param model accepted pipe
   * @param donor actual boundary stream state
   */
  private static void assertFirstSection(TwoFluidPipe model, SystemInterface donor) {
    assertFirstSectionPhaseRates(model, donor);
    var first = model.getSectionSnapshots()[0];
    double area = Math.PI * EXPORT_DIAMETER_M * EXPORT_DIAMETER_M / 4.0;
    double gasRate = model.getGasMassFlowProfile()[0];
    double oilRate = first.getLiquidDensity() * first.getLiquidHoldup() * first.getLiquidVelocity() * area;
    assertEquals(donor.getFlowRate("kg/sec") * donor.getEnthalpy("J/kg"),
        gasRate * first.getGasEnthalpy() + oilRate * first.getLiquidEnthalpy(), 0.4);
  }

  /**
   * The physical inlet phase rates must enter a source-free pipe, even if the first cell centre is offset.
   *
   * @param model accepted pipe
   * @param donor actual inlet stream state
   */
  private static void assertFirstSectionPhaseRates(TwoFluidPipe model, SystemInterface donor) {
    var first = model.getSectionSnapshots()[0];
    double area = Math.PI * EXPORT_DIAMETER_M * EXPORT_DIAMETER_M / 4.0;
    double liquidRate = first.getLiquidDensity() * first.getLiquidHoldup() * first.getLiquidVelocity() * area;
    assertEquals(donor.getPhase("gas").getFlowRate("kg/sec"), model.getGasMassFlowProfile()[0], 1.0e-6);
    assertEquals(donor.getPhase("oil").getFlowRate("kg/sec"), liquidRate, 1.0e-6);
  }

  /**
   * Install an existing adiabatic route with a Darcy feeder default.
   *
   * @param network existing topology
   * @param from declared inlet node
   * @param to declared outlet node
   * @param name pipe name
   * @param lengthM pipe length in metres
   * @return pipe for model selection
   */
  private static NetworkPipe pipe(LoopedPipeNetwork network, String from, String to, String name, double lengthM) {
    NetworkPipe result = network.addPipe(from, to, name, lengthM, EXPORT_DIAMETER_M);
    result.setOverallHeatTransferCoeff(0.0);
    result.setHydraulicModelType(PipeModelType.DARCY_WEISBACH);
    return result;
  }

  /**
   * Create a single-component SRK feeder.
   *
   * @param pressure absolute pressure in bar
   * @param temperature temperature in K
   * @return initialized feed
   */
  private static SystemInterface feed(double pressure, double temperature) {
    SystemInterface result = new SystemSrkEos(temperature, pressure);
    result.addComponent("CO2", 1.0);
    result.setMixingRule(2);
    result.setTotalFlowRate(2.0, "kg/sec");
    new ThermodynamicOperations(result).TPflash();
    result.initProperties();
    return result;
  }
}
