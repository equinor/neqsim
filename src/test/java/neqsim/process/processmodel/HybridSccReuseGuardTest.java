package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.tracer.AqueousTracerState;

/**
 * Two independent recycle trains. Train A is settled and train B is disturbed, so the scheduler may omit A. Each case
 * that must keep A in the iteration is compared with the same plant solved without the shortcut.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HybridSccReuseGuardTest {
  /**
   * One plant with two trains of feed, mixer, splitter and recycle.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class Plant {
    private final ProcessSystem process = new ProcessSystem("two trains");
    private final Stream[] feeds = new Stream[2];
    private final Stream[] returns = new Stream[2];
    private final Mixer[] mixers = new Mixer[2];
    private final Recycle[] tears = new Recycle[2];
    private final StreamInterface[] products = new StreamInterface[2];
    private Stream wrapper;

    /**
     * Build and settle the plant.
     *
     * @param names components of both feeds
     * @param fractions mole fractions of both feeds
     * @param wrap let train B read the return of train A through a wrapping stream
     * @param skip allow the scheduler to omit settled loops
     * @param setup changes made before the plant is settled
     */
    Plant(String[] names, double[] fractions, boolean wrap, boolean skip, Consumer<Plant> setup) {
      for (int i = 0; i < 2; i++) {
        feeds[i] = stream("feed" + i, names, fractions, 1000.0);
        returns[i] = stream("return" + i, names, fractions, 0.0);
        mixers[i] = new Mixer("mixer" + i);
        mixers[i].addStream(feeds[i]);
        mixers[i].addStream(returns[i]);
        if (wrap && i == 1) {
          wrapper = new Stream("wrapper", returns[0]);
          process.add(wrapper);
          mixers[i].addStream(wrapper);
        }
        mixers[i].setOutTemperature(303.15);
        process.add(mixers[i]);
        Splitter splitter = new Splitter("splitter" + i, mixers[i].getOutletStream(), 2);
        splitter.setSplitFactors(new double[] {0.88, 0.12});
        process.add(splitter);
        tears[i] = new Recycle("recycle" + i);
        tears[i].addStream(splitter.getSplitStream(1));
        tears[i].setOutletStream(returns[i]);
        tears[i].setTolerance(1e-10);
        process.add(tears[i]);
        products[i] = splitter.getSplitStream(0);
      }
      process.setDeferPostRecycleUnits(skip);
      process.setProfilingEnabled(true);
      setup.accept(this);
      for (int i = 0; i < 20; i++) {
        process.run();
        assertTrue(process.solved());
      }
    }

    /**
     * Register a stream at 303.15 K and 22 bara.
     *
     * @param name stream name
     * @param names components
     * @param fractions mole fractions
     * @param rate mass flow in kg/h
     * @return registered stream
     */
    private Stream stream(String name, String[] names, double[] fractions, double rate) {
      SystemInterface fluid = new SystemSrkEos(303.15, 22.0);
      for (int i = 0; i < names.length; i++) {
        fluid.addComponent(names[i], fractions[i]);
      }
      fluid.setMixingRule("classic");
      Stream result = new Stream(name, fluid);
      result.setFlowRate(rate, "kg/hr");
      process.add(result);
      return result;
    }

    /**
     * Disturb train B, apply a change to train A and solve once.
     *
     * @param change change made together with the larger feed to train B
     * @return number of times the recycle of train A was run
     */
    double solve(Consumer<Plant> change) {
      change.accept(this);
      feeds[1].setFlowRate(1100.0, "kg/hr");
      process.run(UUID.randomUUID());
      assertTrue(process.solved());
      return process.getExecutionProfile().get("recycle0")[1];
    }
  }

  private static final String[] GAS = {"methane", "ethane"};
  private static final double[] LEAN = {1.0 - 1e-10, 1e-10};

  /**
   * Solve a settled gas plant after one more setting is applied.
   *
   * @param setup setting that must prevent the shortcut, or nothing
   * @return number of times the recycle of train A was run
   */
  private static double callsWith(Consumer<Plant> setup) {
    return new Plant(GAS, LEAN, false, true, setup).solve(plant -> {
    });
  }

  /** Without any guard condition the settled train is run once while its neighbor iterates. */
  @Test
  void settledTrainIsOmitted() {
    Plant plant = new Plant(GAS, LEAN, false, true, unchanged -> {
    });
    assertEquals(1.0, plant.solve(unchanged -> {
    }));
    assertTrue(plant.process.getExecutionProfile().get("recycle1")[1] > 1.0);
    assertEquals(1000.0, plant.products[0].getFlowRate("kg/hr"), 1e-6);
    assertEquals(1100.0, plant.products[1].getFlowRate("kg/hr"), 1e-3);
  }

  /** Options that have not been qualified together with omitted loops keep every loop in the iteration. */
  @Test
  void unqualifiedOptionsKeepAllLoops() {
    assertTrue(callsWith(plant -> plant.process.setDeferLoopCompressors(true)) > 1.0);
    assertTrue(callsWith(plant -> plant.process.setRecycleProductTolerance(plant.products[0], 1e-4)) > 1.0);
    assertTrue(callsWith(plant -> plant.tears[1].setAdaptiveAcceleration(true)) > 1.0);
    assertTrue(callsWith(plant -> plant.tears[1].setFlowAcceleration(true)) > 1.0);
  }

  /** A selected trace component inside its loose tolerance can still be moving when the bulk residuals are zero. */
  @Test
  void movingSelectedComponentKeepsItsLoop() {
    Consumer<Plant> tolerance = plant -> plant.tears[0].setComponentTolerance("ethane", 0.1);
    Consumer<Plant> change = plant -> {
      plant.feeds[0].getFluid().setMolarComposition(new double[] {1.0 - 1.001e-10, 1.001e-10});
      plant.feeds[0].setFlowRate(1000.0, "kg/hr");
    };
    Plant plant = new Plant(GAS, LEAN, false, true, tolerance);
    Plant reference = new Plant(GAS, LEAN, false, false, tolerance);
    assertTrue(plant.solve(change) > 1.0);
    reference.solve(change);
    double fed = plant.feeds[0].getFluid().getComponent("ethane").getNumberOfmoles();
    double produced = plant.products[0].getFluid().getComponent("ethane").getNumberOfmoles();
    assertEquals(fed, produced, 1e-8 * fed);
    assertEquals(reference.products[0].getFluid().getComponent("ethane").getNumberOfmoles(), produced, 1e-8 * fed);
  }

  /** A passive aqueous tracer follows the same rule as a selected component. */
  @Test
  void movingTracerKeepsItsLoop() {
    Consumer<Plant> tolerance = plant -> {
      plant.tears[0].setAqueousTracerTolerance(0.1, 0.0);
      tracer(plant, 1.0);
    };
    Consumer<Plant> change = plant -> tracer(plant, 1.005);
    String[] water = {"water"};
    double[] pure = {1.0};
    Plant plant = new Plant(water, pure, false, true, tolerance);
    Plant reference = new Plant(water, pure, false, false, tolerance);
    assertTrue(plant.solve(change) > 1.0);
    reference.solve(change);
    double produced = plant.products[0].getFluid().getAqueousTracerState().getMassKg("audit") * 3600.0;
    assertEquals(1.005, produced, 1e-6);
    assertEquals(reference.products[0].getFluid().getAqueousTracerState().getMassKg("audit") * 3600.0, produced, 1e-9);
  }

  /**
   * Set the tracer rate in the feed to train A.
   *
   * @param plant plant to change
   * @param rate tracer mass flow in kg/h
   */
  private static void tracer(Plant plant, double rate) {
    plant.feeds[0].getFluid().setAqueousTracerState(AqueousTracerState.empty().with("audit", rate / 3600.0, "feed"));
  }

  /** A wrapping stream with a dew point specification writes a new temperature back to the loop it reads. */
  @Test
  void dewPointWrapperKeepsTheLoopItWritesTo() {
    String[] names = {"methane", "ethane", "propane", "n-heptane"};
    double[] fractions = {0.94, 0.04, 0.019, 0.001};
    Consumer<Plant> none = plant -> {
    };
    Consumer<Plant> change = plant -> plant.wrapper.setSpecification("dewP");
    Plant plant = new Plant(names, fractions, true, true, none);
    Plant reference = new Plant(names, fractions, true, false, none);
    assertTrue(plant.solve(change) > 1.0);
    reference.solve(change);
    assertEquals(reference.returns[0].getTemperature("K"), plant.returns[0].getTemperature("K"), 1e-6);
    assertEquals(reference.products[0].getTemperature("K"), plant.products[0].getTemperature("K"), 1e-6);
  }

  /** A wrapping stream that only repeats the TP flash leaves a settled loop eligible. */
  @Test
  void plainWrapperStillAllowsOmission() {
    String[] names = {"methane", "ethane", "propane", "n-heptane"};
    double[] fractions = {0.94, 0.04, 0.019, 0.001};
    assertEquals(1.0, new Plant(names, fractions, true, true, plant -> {
    }).solve(plant -> {
    }));
  }
}
