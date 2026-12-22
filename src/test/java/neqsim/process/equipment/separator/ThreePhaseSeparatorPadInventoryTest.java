package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Physical inventory controls for the synthetic MEG-slug case in NeqSim-Colab issue 581.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ThreePhaseSeparatorPadInventoryTest {
  /** The historical default allocates liquid volume in proportion to the steady liquid flows. */
  @Test
  void defaultInitializationUsesTheCommonLiquidResidenceTime() {
    Case model = createCase();
    SystemInterface throughput = model.separator.getThermoSystem();
    double oilFlow = throughput.getPhase("oil").getVolume("m3");
    double waterFlow = throughput.getPhase("aqueous").getVolume("m3");
    double totalLiquid = model.separator.calcLiquidVolume();
    model.separator.initializeTransientCalculation();
    SystemInterface inventory = model.separator.getThermoSystem();
    double oilTime = inventory.getPhase("oil").getVolume("m3") / oilFlow;
    double waterTime = inventory.getPhase("aqueous").getVolume("m3") / waterFlow;
    double commonTime = totalLiquid / (oilFlow + waterFlow);
    assertEquals(commonTime, oilTime, 0.01);
    assertEquals(commonTime, waterTime, 0.01);
    assertTrue(commonTime > 400.0 && commonTime < 600.0);
    assertEquals(Math.PI * 3.6 * 3.6 * 14.0 / 4.0, inventory.getVolume("m3"), 1.0e-3);
  }

  /**
   * Build the public synthetic feed, vessel and three pressure-driven outlets.
   *
   * @return solved model before the first transient step
   */
  static Case createCase() {
    SystemInterface fluid = new SystemSrkCPAstatoil(348.15, 29.0);
    fluid.addComponent("methane", 30000.0, "kg/hr");
    fluid.addComponent("n-heptane", 80000.0, "kg/hr");
    fluid.addComponent("nC10", 200000.0, "kg/hr");
    fluid.addComponent("water", 150000.0, "kg/hr");
    fluid.addComponent("MEG", 1.0, "kg/hr");
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    ThrottlingValve inlet = new ThrottlingValve("inlet valve", feed);
    inlet.setOutletPressure(28.0);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", inlet.getOutletStream());
    separator.setInternalDiameter(3.6);
    separator.setSeparatorLength(14.0);
    ThrottlingValve oilValve = new ThrottlingValve("oil valve", separator.getOilOutStream());
    oilValve.setOutletPressure(8.0);
    ThrottlingValve waterValve = new ThrottlingValve("water valve", separator.getWaterOutStream());
    waterValve.setOutletPressure(3.0);
    ThrottlingValve gasValve = new ThrottlingValve("gas valve", separator.getGasOutStream());
    gasValve.setOutletPressure(20.0);
    ProcessSystem process = new ProcessSystem("MEG slug");
    process.add(feed);
    process.add(inlet);
    process.add(separator);
    process.add(oilValve);
    process.add(waterValve);
    process.add(gasValve);
    process.run();
    inlet.setCalculateSteadyState(false);
    separator.setCalculateSteadyState(false);
    oilValve.setCalculateSteadyState(false);
    waterValve.setCalculateSteadyState(false);
    gasValve.setCalculateSteadyState(false);
    return new Case(process, feed, separator);
  }

  /** Immutable references to the synthetic process under test. */
  static final class Case {
    /** Process owning the dynamic execution. */
    final ProcessSystem process;
    /** Configurable upstream boundary. */
    final Stream feed;
    /** Vessel with oil, aqueous and gas outlets. */
    final ThreePhaseSeparator separator;

    /**
     * Retain the exact live model objects.
     *
     * @param process owning process
     * @param feed upstream boundary
     * @param separator vessel under test
     */
    Case(ProcessSystem process, Stream feed, ThreePhaseSeparator separator) {
      this.process = process;
      this.feed = feed;
      this.separator = separator;
    }

    /** Replace 499 kg/h of water with MEG without changing total feed mass flow. */
    void applyMegStep() {
      feed.getFluid().addComponent("water", -499.0, "kg/hr");
      feed.getFluid().addComponent("MEG", 499.0, "kg/hr");
      feed.getFluid().init(0);
      feed.run(UUID.randomUUID());
    }
  }
}
