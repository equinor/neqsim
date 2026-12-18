package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/** Physical-port regression tests for the two legacy scrubbers. */
class LegacyScrubberOutletTest {
  @Test
  void namedProductsTrackDryWetAndWaterRichFeedsOnRerun() {
    for (double[] fractions : new double[][] {{0.65, 0.20, 0.15}, {1, 0, 0}, {0.7, 0.3, 0}, {0.01, 0, 0.99},
        {0, 0, 1}}) {
      Stream feed = feed(fractions);
      for (Separator scrubber : new Separator[] {new GasScrubberSimple("Simple"), new NeqGasScrubber("Neq")}) {
        scrubber.setInletStream(feed);
        Stream gas = new Stream("gas product", scrubber.getGasOutStream());
        Stream liquid = new Stream("liquid product", scrubber.getLiquidOutStream());
        ProcessSystem train = new ProcessSystem();
        train.add(feed);
        train.add(scrubber);
        train.add(gas);
        train.add(liquid);
        for (double rate : new double[] {1000, 370}) {
          feed.setFlowRate(rate, "kg/hr");
          train.run();
          for (int i = 0; i < feed.getFluid().getNumberOfComponents(); i++) {
            assertEquals(feed.getFluid().getComponent(i).getNumberOfmoles(),
                gas.getFluid().getComponent(i).getNumberOfmoles()
                    + liquid.getFluid().getComponent(i).getNumberOfmoles(),
                1e-7);
          }
          double equilibriumGas = feed.getFluid().hasPhaseType("gas")
              ? feed.getFluid().getPhase("gas").getFlowRate("kg/hr")
              : 0.0;
          assertEquals(equilibriumGas, gas.getFlowRate("kg/hr"), 1e-4);
          assertEquals(rate - equilibriumGas, liquid.getFlowRate("kg/hr"), 1e-4);
          assertEquals(0.0, scrubber.getMassBalance("kg/hr"), 1e-4);
        }
      }
    }
  }

  @Test
  void sectionCarryoverAndCarryunderUseTheOriginalPhaseFlows() {
    Stream feed = feed(new double[] {0.65, 0.20, 0.15});
    GasScrubberSimple scrubber = new GasScrubberSimple("Sections", feed);
    scrubber.addSeparatorSection("mesh", "meshpad");
    scrubber.getSeparatorSection(0).setEfficiency(0.95);
    scrubber.setGasCarryunderFraction(0.02);
    scrubber.run();
    double gas = feed.getFluid().getPhase("gas").getFlowRate("kg/hr");
    assertEquals(0.98 * gas + 0.05 * (1000.0 - gas), scrubber.getGasOutStream().getFlowRate("kg/hr"), 1e-4);
    assertEquals(1000.0,
        scrubber.getGasOutStream().getFlowRate("kg/hr") + scrubber.getLiquidOutStream().getFlowRate("kg/hr"), 1e-4);
  }

  @Test
  void additionalInletsPreservePortsAndAnImposedImbalanceIsDetected() {
    for (Separator sep : new Separator[] {new Separator("Sep"), new ThreePhaseSeparator("Three")}) {
      Stream first = feed(new double[] {0.65, 0.20, 0.15});
      Stream second = feed(new double[] {0.65, 0.20, 0.15});
      sep.setInletStream(first);
      StreamInterface gas = sep.getGasOutStream();
      StreamInterface lastOutlet = sep.getOutletStreams().get(sep.getOutletStreams().size() - 1);
      sep.addStream(second);
      Stream replacement = feed(new double[] {0.65, 0.20, 0.15});
      sep.inletStreamMixer.replaceStream(0, replacement);
      assertEquals(2, sep.getInletStreams().size());
      assertSame(replacement, sep.getInletStreams().get(0));
      assertSame(second, sep.getInletStreams().get(1));
      assertSame(gas, sep.getGasOutStream());
      assertSame(lastOutlet, sep.getOutletStreams().get(sep.getOutletStreams().size() - 1));
      sep.run();
      gas.setFlowRate(gas.getFlowRate("kg/hr") + 40.0, "kg/hr");
      assertEquals(40.0, sep.getMassBalance("kg/hr"), 1e-4);
    }
  }

  private static Stream feed(double[] fractions) {
    SystemInterface fluid = new SystemSrkCPAstatoil(313.15, 20.0);
    String[] names = {"methane", "n-heptane", "water"};
    for (int i = 0; i < names.length; i++) {
      if (fractions[i] > 0) {
        fluid.addComponent(names[i], fractions[i]);
      }
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(1000, "kg/hr");
    stream.run();
    return stream;
  }
}
