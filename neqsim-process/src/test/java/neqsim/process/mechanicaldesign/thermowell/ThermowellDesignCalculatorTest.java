package neqsim.process.mechanicaldesign.thermowell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link ThermowellDesignCalculator}.
 */
public class ThermowellDesignCalculatorTest {
  /**
   * A short, stiff thermowell in a moderate gas flow should screen as acceptable with a low frequency ratio.
   */
  @Test
  void testAcceptableShortThermowell() {
    ThermowellDesignCalculator calc = new ThermowellDesignCalculator();
    calc.setGeometry(0.10, 0.0226, 0.0226, 0.00665, 0.005);
    calc.setMaterial(7960.0, 1.93e11, 1.38e8, 4.83e7);
    calc.setProcessConditions(50.0, 15.0, 1.5e-5, 5.0e6);
    calc.setCorrectionFactors(0.99, 0.97, 1.0);
    calc.calcAll();

    assertTrue(calc.getReynoldsNumber() > 0.0, "Reynolds number should be positive");
    assertTrue(calc.getStrouhalNumber() >= 0.18 && calc.getStrouhalNumber() <= 0.22,
        "Strouhal number should be in the subcritical plateau");
    assertTrue(calc.getInstalledNaturalFrequency() < calc.getNaturalFrequency(),
        "Installed natural frequency should be reduced by correction factors");
    assertTrue(calc.getFrequencyRatio() < 0.8, "Short stiff well should be below the frequency limit");
    assertTrue(calc.isFrequencyCheckPassed(), "Frequency check should pass");
    assertNotNull(calc.toJson());
  }

  /**
   * A long slender thermowell in a high-velocity flow should have a higher frequency ratio than a short stiff one.
   */
  @Test
  void testLongThermowellHigherFrequencyRatio() {
    ThermowellDesignCalculator shortWell = new ThermowellDesignCalculator();
    shortWell.setGeometry(0.10, 0.0226, 0.0226, 0.00665, 0.005);
    shortWell.setMaterial(7960.0, 1.93e11, 1.38e8, 4.83e7);
    shortWell.setProcessConditions(80.0, 45.0, 1.4e-5, 8.0e6);
    shortWell.calcAll();

    ThermowellDesignCalculator longWell = new ThermowellDesignCalculator();
    longWell.setGeometry(0.40, 0.0180, 0.0180, 0.00665, 0.004);
    longWell.setMaterial(7960.0, 1.93e11, 1.38e8, 4.83e7);
    longWell.setProcessConditions(80.0, 45.0, 1.4e-5, 8.0e6);
    longWell.calcAll();

    assertTrue(longWell.getFrequencyRatio() > shortWell.getFrequencyRatio(),
        "Long slender well should have a higher frequency ratio");
  }

  /**
   * The hydrostatic limit and design-acceptable aggregation should be consistent.
   */
  @Test
  void testHydrostaticLimit() {
    ThermowellDesignCalculator calc = new ThermowellDesignCalculator();
    calc.setGeometry(0.10, 0.0226, 0.0226, 0.00665, 0.005);
    calc.setMaterial(7960.0, 1.93e11, 1.38e8, 4.83e7);
    calc.setProcessConditions(50.0, 15.0, 1.5e-5, 5.0e6);
    calc.calcAll();

    assertTrue(calc.getMaxAllowablePressure() > 0.0, "Max allowable pressure should be positive");
    boolean aggregate = calc.isFrequencyCheckPassed() && calc.isDynamicStressCheckPassed()
        && calc.isStaticStressCheckPassed() && calc.isHydrostaticCheckPassed();
    assertEquals(aggregate, calc.isDesignAcceptable(), "Aggregate acceptance should match individual checks");
  }

  /**
   * Lowering the frequency-ratio limit to the conservative TW-1974 basis should tighten the frequency check.
   */
  @Test
  void testConservativeFrequencyLimit() {
    ThermowellDesignCalculator calc = new ThermowellDesignCalculator();
    calc.setGeometry(0.20, 0.0200, 0.0200, 0.00665, 0.004);
    calc.setMaterial(7960.0, 1.93e11, 1.38e8, 4.83e7);
    calc.setProcessConditions(60.0, 30.0, 1.5e-5, 6.0e6);
    calc.setFrequencyRatioLimit(0.4);
    calc.calcAll();
    boolean strict = calc.isFrequencyCheckPassed();

    calc.setFrequencyRatioLimit(0.8);
    calc.calcAll();
    boolean relaxed = calc.isFrequencyCheckPassed();

    assertTrue(relaxed || !strict, "Relaxing the limit cannot make a passing case fail");
    assertFalse(strict && !relaxed, "A case passing the strict limit must also pass the relaxed limit");
  }

  /**
   * Reproduces the worked example published by ASME for PTC 19.3 TW (tapered carbon steel well in steam), in SI units.
   */
  @Test
  void testAsmePublishedExample() {
    double inch = 0.0254;
    double psi = 6894.757;
    ThermowellDesignCalculator calc = new ThermowellDesignCalculator();
    calc.setGeometry(4.06 * inch, 1.5 * inch, 1.0 * inch, 0.26 * inch, 0.188 * inch);
    calc.setMaterial(0.284 * 27679.9, 27.5e6 * psi, 19800.0 * psi, 2816.0 * psi);
    calc.setProcessConditions(0.499 * 16.01846, 295.0 * 0.3048, 0.0171e-3, 235.0 * psi);
    calc.calcAll();

    assertEquals(2095.0, calc.getNaturalFrequency(), 3.0);
    assertEquals(2176.0, calc.getInstalledNaturalFrequency(), 4.0);
    assertEquals(778.8, calc.getVortexSheddingFrequency(), 0.5);
    assertEquals(4.525, calc.getScrutonNumber(), 0.01);
    assertFalse(calc.isInLineResonanceSuppressed());
    assertEquals(58430.0, calc.getInLineResonanceStress() / psi, 200.0);
    assertEquals(0.4, calc.getPermittedFrequencyRatio(), 1.0e-9);
    assertEquals(191.0, calc.getStaticStress() / psi, 1.0);
    assertEquals(348.9, calc.getDynamicStress() / psi, 2.0);
    assertEquals(9389.0, calc.getMaxAllowablePressure() / psi, 10.0);
    assertTrue(calc.isDesignAcceptable());

    // Above 0.4 the same well is rejected because it cannot tolerate the in-line resonance.
    calc.setProcessConditions(0.499 * 16.01846, 370.0 * 0.3048, 0.0171e-3, 235.0 * psi);
    calc.calcAll();
    assertTrue(calc.getFrequencyRatio() > 0.4 && calc.getFrequencyRatio() < 0.8);
    assertFalse(calc.isFrequencyCheckPassed());
  }
}
