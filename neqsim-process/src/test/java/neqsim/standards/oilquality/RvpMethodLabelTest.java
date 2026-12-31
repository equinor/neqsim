package neqsim.standards.oilquality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.util.monitor.StreamResponse;
import neqsim.standards.oilquality.Standard_ASTM_D6377.RvpMethod;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that an RVP method label is never answered with the value of another method, and that oil with gas and much
 * free water has a vapor pressure. All fluids are synthetic and all pressures are in bara.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class RvpMethodLabelTest {
  /** Components of a live oil, without water. */
  private static final String[] LIVE_NAMES = {"nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane",
      "i-pentane", "n-pentane", "n-hexane", "n-heptane", "n-octane", "n-decane", "nC12"};

  /** Moles of the live oil. */
  private static final double[] LIVE_MOLES = {0.006, 0.015, 0.330, 0.055, 0.040, 0.010, 0.022, 0.011, 0.014, 0.020,
      0.025, 0.030, 0.040, 0.050};

  /** Components of a stabilized oil, without water. */
  private static final String[] STABLE_NAMES = {"propane", "i-butane", "n-butane", "i-pentane", "n-pentane", "n-hexane",
      "n-heptane", "n-octane", "n-decane", "nC12"};

  /** Moles of the stabilized oil. */
  private static final double[] STABLE_MOLES = {0.004, 0.010, 0.028, 0.035, 0.045, 0.090, 0.120, 0.140, 0.200, 0.328};

  /** The short form of the standard is refused with the accepted labels, by the stream and by the standard. */
  @Test
  void unknownLabelIsRefused() {
    Stream oil = createStream(new SystemSrkEos(293.15, 50.0), STABLE_NAMES, STABLE_MOLES, 0.02);
    Standard_ASTM_D6377 standard = new Standard_ASTM_D6377(oil.getFluid().clone());
    for (String label : new String[] {"D6377", "ASTM", "vpcr4", "", null}) {
      IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
          () -> oil.getRVP(37.8, "C", "bara", label));
      assertTrue(error.getMessage().contains("RVP_ASTM_D6377"), error.getMessage());
      assertThrows(IllegalArgumentException.class, () -> standard.setMethodRVP(label));
    }
    assertEquals("VPCR4", standard.getMethodRVP());
  }

  /** Each label and each enum name gives the value of its own method, also for an oil with water. */
  @Test
  void labelAndEnumNameGiveTheSameValue() {
    Stream oil = createStream(new SystemSrkEos(293.15, 50.0), STABLE_NAMES, STABLE_MOLES, 0.02);
    double wet = oil.getRVP(37.8, "C", "bara", "VPCR4");
    double dry = oil.getRVP(37.8, "C", "bara", "VPCR4_no_water");
    assertTrue(wet > 1.1 * dry, "water must raise VPCR4: " + wet + " against " + dry);
    assertEquals(0.834 * wet, oil.getRVP(37.8, "C", "bara", "RVP_ASTM_D6377"), 1.0e-10);
    assertEquals(0.752 * wet + 0.0607, oil.getRVP(37.8, "C", "bara", "RVP_ASTM_D323_82"), 1.0e-10);
    for (RvpMethod method : RvpMethod.values()) {
      double value = oil.getRVP(37.8, "C", "bara", method.getLabel());
      assertTrue(value > 0.0, method.getLabel());
      assertEquals(value, oil.getRVP(37.8, "C", "bara", method.name()), 0.0, method.name());
    }
  }

  /**
   * With 33 mol% water the CPA bubble point flash, which sees one liquid, ends near 3e12 bara. TVP and VPCR4 were then
   * NaN after minutes. They must be near those of the dry oil, as with SRK.
   */
  @Test
  void muchFreeWaterHasVaporPressureWithCpaAndSrk() {
    for (SystemInterface model : new SystemInterface[] {new SystemSrkCPAstatoil(293.15, 50.0),
        new SystemSrkEos(293.15, 50.0)}) {
      String name = model.getModelName();
      Stream dry = createStream(model.clone(), LIVE_NAMES, LIVE_MOLES, 0.0);
      Stream wet = createStream(model, LIVE_NAMES, LIVE_MOLES, 0.332);
      assertEquals(3, wet.getFluid().getNumberOfPhases(), name);
      double tvp = wet.getTVP(37.8, "C", "bara");
      double vpcr4 = wet.getRVP(37.8, "C", "bara");
      assertEquals(dry.getTVP(37.8, "C", "bara"), tvp, 0.01 * tvp, name);
      assertEquals(0.8, VaporPressureSolver.gasVolumeFraction(wet.getFluid(), 310.95, vpcr4), 1.0e-4, name);
      assertEquals(0.0, VaporPressureSolver.gasVolumeFraction(wet.getFluid(), 310.95, 1.001 * tvp), 0.0, name);
      assertTrue(VaporPressureSolver.gasVolumeFraction(wet.getFluid(), 310.95, 0.999 * tvp) > 0.0, name);
    }
  }

  /** Zero, negative, infinite, NaN and absurd pressures are not bubble points. */
  @Test
  void impossibleBubblePressureIsRecognized() {
    for (double pressure : new double[] {0.0, -1.0, 2.8e12, Double.POSITIVE_INFINITY, Double.NaN}) {
      assertFalse(VaporPressureSolver.isPossibleBubblePressure(pressure), "pressure " + pressure);
    }
    assertTrue(VaporPressureSolver.isPossibleBubblePressure(0.3));
    assertTrue(VaporPressureSolver.isPossibleBubblePressure(900.0));
  }

  /** The stream report tells that the vapor pressure of an oil with gas is not that of a liquid sample. */
  @Test
  void reportHasNoteOnlyWhenStreamHasGas() {
    Stream live = createStream(new SystemSrkEos(293.15, 50.0), LIVE_NAMES, LIVE_MOLES, 0.0);
    Stream stable = createStream(new SystemSrkEos(293.15, 50.0), STABLE_NAMES, STABLE_MOLES, 0.0);
    assertTrue(new StreamResponse(live).properties.get("oil").containsKey("vapor pressure note"));
    assertFalse(new StreamResponse(stable).properties.get("oil").containsKey("vapor pressure note"));
  }

  /**
   * Creates and runs a stream.
   *
   * @param fluid empty fluid with the model, temperature and pressure
   * @param names component names without water
   * @param moles moles of the components
   * @param water moles of water, zero for a dry oil
   * @return solved stream
   */
  private static Stream createStream(SystemInterface fluid, String[] names, double[] moles, double water) {
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], moles[i]);
    }
    if (water > 0.0) {
      fluid.addComponent("water", water);
    }
    fluid.setMixingRule(fluid instanceof SystemSrkCPAstatoil ? 10 : 2);
    fluid.setMultiPhaseCheck(true);
    Stream stream = new Stream("oil", fluid);
    stream.setFlowRate(100000.0, "kg/hr");
    stream.run();
    return stream;
  }
}
