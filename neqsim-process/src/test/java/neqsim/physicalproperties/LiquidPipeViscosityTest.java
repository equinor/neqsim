package neqsim.physicalproperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pipeline.IncompressiblePipeFlow;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks that liquid properties and pipe hydraulics share the selected physical density.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class LiquidPipeViscosityTest {
  /** Verifies the reported mixture against a horizontal Darcy-Weisbach and Haaland calculation. */
  @Test
  void volumeCorrectedLiquid() {
    SystemInterface fluid = new SystemSrkEos(293.15, 5.0);
    fluid.addComponent("n-heptane", 0.3);
    fluid.addComponent("nC10", 0.3);
    fluid.addTBPfraction("C20", 0.4, 0.275, 0.86);
    fluid.setMixingRule("classic");
    fluid.useVolumeCorrection(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(1, fluid.getNumberOfPhases());
    PhaseInterface liquid = fluid.getPhase(0);
    double density = liquid.getDensity("kg/m3");
    double viscosity = liquid.getViscosity("kg/msec");
    assertTrue(density > 1.10 * liquid.getDensity());
    assertEquals(viscosity / density, liquid.getPhysicalProperties().getKinematicViscosity(), 1e-12);

    double flow = 1333.0;
    double diameter = 0.381;
    double length = 120.0;
    double roughness = 4.5e-5;
    double velocity = flow / 3600.0 / (Math.PI * diameter * diameter / 4.0);
    double reynolds = density * velocity * diameter / viscosity;
    double friction = Math.pow(-1.8 * Math.log10(6.9 / reynolds + Math.pow(roughness / diameter / 3.7, 1.11)), -2.0);
    double dropBar = friction * length / diameter * density * velocity * velocity / 2e5;

    Stream inlet = new Stream("inlet", fluid);
    inlet.setFlowRate(flow * density, "kg/hr");
    inlet.run();
    for (AdiabaticPipe pipe : new AdiabaticPipe[] {new AdiabaticPipe("adiabatic", inlet),
        new IncompressiblePipeFlow("incompressible", inlet)}) {
      pipe.setLength(length);
      pipe.setDiameter(diameter);
      pipe.setPipeWallRoughness(roughness);
      pipe.setInletElevation(0.0);
      pipe.setOutletElevation(0.0);
      pipe.run();
      // The adiabatic pipe updates liquid properties along the pressure drop.
      double reynoldsTolerance = pipe instanceof IncompressiblePipeFlow ? 1e-8 : 0.002;
      assertEquals(reynolds, pipe.getReynoldsNumber(), reynolds * reynoldsTolerance);
      assertEquals(dropBar, inlet.getPressure("bara") - pipe.getOutletStream().getPressure("bara"), dropBar * 1e-3);
    }
  }
}
