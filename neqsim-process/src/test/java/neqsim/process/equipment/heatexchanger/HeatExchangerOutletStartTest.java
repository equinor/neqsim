package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemWaterIF97;

/**
 * Compares repeated steady outlet flashes with independent first-pass calculations.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class HeatExchangerOutletStartTest {
  /**
   * Observe a previous temperature across the intermediate fluid clones.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class Probe {
    private double temperature = Double.NaN;
    private int hits;
    private boolean fail;
    private Object trial;

    /**
     * Count a fluid that receives the watched temperature.
     *
     * @param fluid fluid being changed
     * @param kelvin new temperature
     * @return true when the watched temperature was set
     */
    private boolean sees(Object fluid, double kelvin) {
      if (kelvin != temperature) {
        return false;
      }
      hits++;
      trial = fluid;
      return true;
    }
  }

  /**
   * Inject a failure after changing a trial state, leaving the original fluid available for the retry.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class ObservedFluid extends SystemSrkEos {
    private static final long serialVersionUID = 1L;
    private final transient Probe probe = new Probe();

    /** {@inheritDoc} */
    @Override
    public void setTemperature(double temperature) {
      super.setTemperature(temperature);
      if (probe != null && probe.sees(this, temperature) && probe.fail) {
        super.setTemperature(180.0);
        throw new IllegalStateException("Rejected outlet estimate");
      }
    }
  }

  /**
   * Watch an IF97 water stream for a previous outlet temperature.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class ObservedWater extends SystemWaterIF97 {
    private static final long serialVersionUID = 1L;
    private final transient Probe probe = new Probe();

    /**
     * Create liquid water at the feed state.
     *
     * @param t kelvin
     * @param p bara
     */
    ObservedWater(double t, double p) {
      super(t, p);
    }

    /** {@inheritDoc} */
    @Override
    public void setTemperature(double temperature) {
      super.setTemperature(temperature);
      if (probe != null) {
        probe.sees(this, temperature);
      }
    }
  }

  /**
   * Build one side at the specified conditions with phase checks enabled.
   *
   * @param name stream name
   * @param fluid empty fluid
   * @param component main component
   * @param t kelvin
   * @param p bara
   * @param flow mass rate in kg/h
   * @return feed stream
   */
  private static Stream feed(String name, SystemInterface fluid, String component, double t, double p, double flow) {
    if (fluid instanceof SystemSrkCPAstatoil) {
      double water = name.equals("hot") ? 0.03 : 0.14;
      fluid.addComponent("water", water);
      fluid.addComponent("TEG", 1 - water);
      fluid.setMixingRule(10);
    } else {
      fluid.addComponent(component, 1.0);
      fluid.setMixingRule(2);
    }
    fluid.setMultiPhaseCheck(true);
    Stream stream = new Stream(name, fluid);
    stream.setTemperature(t, "K");
    stream.setPressure(p, "bara");
    stream.setFlowRate(flow, "kg/hr");
    return stream;
  }

  /**
   * Run an independently constructed exchanger, using exactly the specified feeds.
   *
   * @param mode process fluid and specification
   * @param hotTemperature hot feed temperature in kelvin
   * @param observed hot fluid for the temperature probe
   * @return calculated exchanger
   */
  private static HeatExchanger run(String mode, double hotTemperature, ObservedFluid observed) {
    Stream hot;
    Stream cold;
    if (mode.equals("CPA")) {
      hot = feed("hot", new SystemSrkCPAstatoil(451, 1.25), "TEG", hotTemperature, 1.25, 5400);
      cold = feed("cold", new SystemSrkCPAstatoil(333, 4.8), "TEG", 333, 4.8, 5500);
    } else if (mode.equals("PR")) {
      hot = feed("hot", new SystemPrEos(), "ethane", hotTemperature, 23, 39000);
      cold = feed("cold", new SystemPrEos(), "methane", 301, 17, 44000);
    } else if (mode.equals("condenser")) {
      hot = feed("hot", new SystemPrEos(), "propane", hotTemperature, 20, 30000);
      cold = feed("cold", new SystemPrEos(), "water", 293.15, 5, 45000);
    } else {
      hot = feed("hot", observed == null ? new SystemSrkEos() : observed, "methane", hotTemperature, 20, 45000);
      cold = feed("cold", new SystemSrkEos(), "methane", 305, 16, 53000);
    }
    HeatExchanger hx = new HeatExchanger("HX", hot, cold);
    if (mode.equals("CPA") || mode.equals("PR")) {
      hx.setThermalEffectiveness(.53);
    } else {
      hx.setUAvalue(mode.equals("condenser") ? 50000 : 3800);
    }
    hot.run();
    cold.run();
    hx.run();
    return hx;
  }

  /**
   * Check both phases and caloric results at the same inputs.
   *
   * @param fresh initial calculation
   * @param repeated subsequent calculation
   */
  private static void compare(HeatExchanger fresh, HeatExchanger repeated) {
    assertEquals(fresh.getDuty(), repeated.getDuty(), 0.01);
    double balance = 0;
    for (int side = 0; side < 2; side++) {
      SystemInterface expected = fresh.getOutStream(side).getFluid();
      SystemInterface actual = repeated.getOutStream(side).getFluid();
      assertEquals(expected.getTemperature(), actual.getTemperature(), 1e-5);
      assertEquals(expected.getPressure(), actual.getPressure(), 1e-8);
      assertEquals(expected.getEnthalpy(), actual.getEnthalpy(), .05);
      assertEquals(expected.getFlowRate("kg/hr"), actual.getFlowRate("kg/hr"), 1e-6);
      assertArrayEquals(expected.getMolarComposition(), actual.getMolarComposition(), 1e-9);
      assertEquals(expected.getNumberOfPhases(), actual.getNumberOfPhases());
      for (int phase = 0; phase < actual.getNumberOfPhases(); phase++) {
        assertEquals(expected.getPhase(phase).getType(), actual.getPhase(phase).getType());
        assertEquals(expected.getBeta(phase), actual.getBeta(phase), 1e-7);
      }
      balance += actual.getEnthalpy() - repeated.getInStream(side).getFluid().getEnthalpy();
    }
    assertEquals(0, balance, .10);
  }

  /**
   * Verify that a previous outlet temperature is tried and a failed attempt is isolated.
   *
   * @param fail reject the first trial when true
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void triesPriorTemperatureAndRecovers(boolean fail) {
    ObservedFluid fluid = new ObservedFluid();
    HeatExchanger repeated = run("SRK", 359, fluid);
    fluid.probe.temperature = repeated.getOutStream(0).getTemperature();
    fluid.probe.fail = fail;
    repeated.getInStream(0).setTemperature(359.5, "K");
    repeated.run();
    assertEquals(1, fluid.probe.hits);
    // An accepted trial becomes the outlet, so no second flash ran. A rejected one is replaced by the ordinary flash.
    assertEquals(!fail, fluid.probe.trial == repeated.getOutStream(0).getFluid());
    compare(run("SRK", 359.5, new ObservedFluid()), repeated);
  }

  /** The IF97 flash ignores the starting temperature, so a previous outlet is never tried. */
  @Test
  void skipsIf97Water() {
    ObservedWater water = new ObservedWater(360, 10);
    HeatExchanger hx = water(water);
    water.probe.temperature = hx.getOutStream(0).getTemperature();
    hx.getInStream(0).setTemperature(360.5, "K");
    hx.run();
    assertEquals(0, water.probe.hits);
    HeatExchanger fresh = water(new ObservedWater(360.5, 10));
    assertEquals(fresh.getDuty(), hx.getDuty(), 0.01);
    assertEquals(fresh.getOutStream(0).getTemperature(), hx.getOutStream(0).getTemperature(), 1e-5);
    assertEquals(fresh.getOutStream(1).getTemperature(), hx.getOutStream(1).getTemperature(), 1e-5);
  }

  /**
   * Exchange heat between two liquid IF97 water streams at a fixed effectiveness.
   *
   * @param hotWater hot side fluid
   * @return calculated exchanger
   */
  private static HeatExchanger water(SystemWaterIF97 hotWater) {
    Stream hot = new Stream("hot", hotWater);
    hot.setFlowRate(20000, "kg/hr");
    Stream cold = new Stream("cold", new SystemWaterIF97(300, 10));
    cold.setFlowRate(25000, "kg/hr");
    HeatExchanger hx = new HeatExchanger("HX", hot, cold);
    hx.setThermalEffectiveness(.53);
    hot.run();
    cold.run();
    hx.run();
    return hx;
  }

  /** A large step leaves the old outlet outside the inlet temperature interval. */
  @Test
  void skipsInfeasibleGuess() {
    ObservedFluid fluid = new ObservedFluid();
    HeatExchanger repeated = run("SRK", 359, fluid);
    fluid.probe.temperature = repeated.getOutStream(0).getTemperature();
    assertTrue(fluid.probe.temperature > 325);
    repeated.getInStream(0).setTemperature(325, "K");
    repeated.run();
    assertEquals(0, fluid.probe.hits);
    compare(run("SRK", 325, new ObservedFluid()), repeated);
  }

  /** A change of specification invalidates the previous UA solution. */
  @Test
  void skipsAfterUaChange() {
    ObservedFluid fluid = new ObservedFluid();
    HeatExchanger hx = run("SRK", 359, fluid);
    fluid.probe.temperature = hx.getOutStream(0).getTemperature();
    hx.setUAvalue(5000);
    hx.run();
    assertEquals(0, fluid.probe.hits);
  }

  /** A new feed pressure and mass flow must take effect even when the previous temperature is usable. */
  @Test
  void preservesPrFeedChanges() {
    HeatExchanger hx = run("PR", 368, null);
    hx.getInStream(0).setPressure(22, "bara");
    hx.getInStream(0).setFlowRate(39400, "kg/hr");
    hx.run();
    Stream hot = feed("hot", new SystemPrEos(), "ethane", 368, 22, 39400);
    Stream cold = feed("cold", new SystemPrEos(), "methane", 301, 17, 44000);
    HeatExchanger fresh = new HeatExchanger("Reference", hot, cold);
    fresh.setThermalEffectiveness(.53);
    hot.run();
    cold.run();
    fresh.run();
    compare(fresh, hx);
  }

  /** The zone estimate for a partially condensing propane stream keeps precedence. */
  @Test
  void preservesTwoPhaseCondenser() {
    HeatExchanger hx = run("condenser", 393.15, null);
    hx.getInStream(0).setTemperature(394, "K");
    hx.run();
    assertEquals(2, hx.getOutStream(0).getFluid().getNumberOfPhases());
    compare(run("condenser", 394, null), hx);
  }

  /** Both sides retain their current CPA composition and meet their original enthalpy targets. */
  @Test
  void preservesGlycolBalance() {
    HeatExchanger hx = run("CPA", 451, null);
    hx.getInStream(0).setTemperature(452, "K");
    hx.run();
    compare(run("CPA", 452, null), hx);
  }
}
