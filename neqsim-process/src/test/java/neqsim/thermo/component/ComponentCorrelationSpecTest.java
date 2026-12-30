package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Analytical dispatch examples; prescribed coefficients test units/precedence, not fitted accuracy. */
class ComponentCorrelationSpecTest {
  @ParameterizedTest
  @ValueSource(strings = {"pow10", "pow10KPa", "exp", "log", "legacy-dippr", "loglog"})
  void eachCorrelationFormPublishesItsAnalyticalPressure(String form) {
    Component component = new ComponentSrk("i-pentane", 1.0, 1.0, 0);
    component.antoineLiqVapPresType = form;
    component.AntoineD = 0.0;
    component.AntoineE = 0.0;
    double temperature = 300.0;
    double expected = 2.0;
    if ("pow10".equals(form) || "pow10KPa".equals(form)) {
      component.AntoineA = Math.log10(2.0) + 1.0 + ("pow10KPa".equals(form) ? 5.0 : 0.0);
      component.AntoineB = 300.0;
      component.AntoineC = "pow10".equals(form) ? 273.15 : 0.0;
      // Explicit base-ten labels must take precedence over E, even when E is nonzero.
      component.AntoineE = 2.0;
    } else if ("legacy-dippr".equals(form)) {
      component.AntoineA = Math.log(200000.0) + 1.0;
      component.AntoineB = -300.0;
      component.AntoineC = 0.0;
      component.AntoineE = 2.0;
    } else if ("loglog".equals(form)) {
      // At Tc every positive-power reduced-temperature term vanishes: Psat = Pc.
      temperature = component.getTC();
      expected = component.getPC();
    } else {
      component.AntoineA = Math.log(2.0) + 1.0;
      component.AntoineB = 300.0;
      component.AntoineC = 0.0;
    }
    double actual = component.getAntoineVaporPressure(temperature);
    SaturationPressureResult result = component.getSaturationPressureResult(temperature);
    assertEquals(SaturationPressureResult.Status.VALUE, result.getStatus());
    assertEquals(actual, result.getPressureBar().getAsDouble(), 0.0);
    assertTrue(Double.isFinite(actual) && actual > 0.0);
    assertEquals(expected, actual, expected * 1e-12, form);
  }

  /** Each database form and precedence boundary has an explicit mapping. */
  @ParameterizedTest
  @CsvSource({"pow10,2,POW10_BAR", "pow10KPa,-2,POW10_LEGACY_SCALE", "log,1e-12,EXPONENTIAL", "exp,-1e-12,EXPONENTIAL",
      "log,-2,DIPPR_101", "custom-fit,2,DIPPR_101", "none,2,MISSING", ",2,MISSING", "'  ',2,MISSING", "loglog,0,WAGNER",
      "log10,0,UNKNOWN_LABEL", "typo,0,UNKNOWN_LABEL"})
  void selectsEquation(String label, double exponent, AntoineForm expected) {
    assertEquals(expected, AntoineForm.fromRecord(label, exponent));
  }

  /** Adding a form requires a decision on its compatibility contract. */
  @Test
  void allFormsHaveDeclaredContracts() {
    assertEquals(EnumSet.allOf(AntoineForm.class),
        EnumSet.of(AntoineForm.POW10_BAR, AntoineForm.POW10_LEGACY_SCALE, AntoineForm.EXPONENTIAL,
            AntoineForm.DIPPR_101, AntoineForm.WAGNER, AntoineForm.MISSING, AntoineForm.UNKNOWN_LABEL,
            AntoineForm.COMPONENT_DEFINED));
  }

  /** Check empty values and reason precedence through a real component. */
  @Test
  void distinguishesDomainDataAndNumericalFailures() {
    Component component = new ComponentSrk("acetone", 1.0, 1.0, 0);
    for (double invalid : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertAbsent(component, invalid, SaturationPressureResult.Status.INVALID_TEMPERATURE);
    }
    assertAbsent(component, Math.nextUp(component.getTC()), SaturationPressureResult.Status.ABOVE_CRITICAL_TEMPERATURE);
    component.setPC(Double.NaN);
    assertAbsent(component, 298.15, SaturationPressureResult.Status.INVALID_CRITICAL_DATA);
    component.setPC(1e-4);
    assertAbsent(component, 298.15, SaturationPressureResult.Status.NUMERICAL_FAILURE);
    component.AntoineA = 1e4;
    assertAbsent(component, 298.15, SaturationPressureResult.Status.NUMERICAL_FAILURE);
    component.AntoineA = -1e4;
    assertAbsent(component, 298.15, SaturationPressureResult.Status.NUMERICAL_FAILURE);
  }

  /**
   * Compare a custom record's scalar fallback and typed result, then change its coefficients on a clone. Verify that
   * the raw fields still resolve the same equation after serialization.
   *
   * @throws Exception if the component cannot round trip
   */
  @Test
  void resolvesLiveAndSerializedRecordsWithoutChangingLegacyFallback() throws Exception {
    Component original = new ComponentSrk("i-pentane", 1.0, 1.0, 0);
    Component custom = original.clone();
    custom.antoineLiqVapPresType = "unknown-custom-label";
    custom.AntoineE = 0.0;
    assertEquals(custom.getPC(), custom.getAntoineVaporPressure(custom.getTC()), 0.0);
    assertAbsent(custom, custom.getTC(), SaturationPressureResult.Status.UNKNOWN_FORM);
    custom.AntoineE = original.AntoineE;
    assertEquals(AntoineForm.DIPPR_101, custom.getAntoineForm());
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(custom);
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      ComponentInterface copy = (ComponentInterface) input.readObject();
      SaturationPressureResult result = copy.getSaturationPressureResult(298.15);
      assertEquals(AntoineForm.DIPPR_101, result.getForm());
      assertEquals(0.91800973328146, result.getPressureBar().getAsDouble(), 1e-12);
    }
    assertEquals(AntoineForm.DIPPR_101, original.getAntoineForm());
  }

  /**
   * Check both the status and the absence of any usable scalar.
   *
   * @param component component being evaluated
   * @param temperature temperature in kelvin
   * @param expected required outcome
   */
  private static void assertAbsent(ComponentInterface component, double temperature,
      SaturationPressureResult.Status expected) {
    SaturationPressureResult result = component.getSaturationPressureResult(temperature);
    assertEquals(expected, result.getStatus());
    assertFalse(result.getPressureBar().isPresent());
  }
}
