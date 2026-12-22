package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.dynamics.TransientErrorStateVariable;
import neqsim.process.dynamics.TransientErrorStateVector;
import neqsim.thermo.system.SystemInterface;

/**
 * Numerical error-state controls that cannot be satisfied by pressure and level alone.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SeparatorTransientErrorStateProviderTest {
  /** Reading the provider is pure, and a component-inventory change is visible at unchanged pressure and level. */
  @Test
  void componentErrorIsDetectedWithoutPressureOrLevelChange() {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    model.separator.initializeTransientCalculation();
    SeparatorTransientErrorStateProvider provider = new SeparatorTransientErrorStateProvider(model.separator,
        absoluteTolerances(), 1.0e-4);
    List<TransientErrorStateVariable> first = provider.getTransientErrorState();
    List<TransientErrorStateVariable> repeated = provider.getTransientErrorState();
    assertEquals(0.0,
        new TransientErrorStateVector(first).compareTo(new TransientErrorStateVector(repeated)).getNormalizedError(),
        0.0);
    SystemInterface fluid = model.separator.getThermoSystem();
    double pressure = model.separator.getPressure();
    double level = model.separator.getLiquidLevel();
    fluid.addComponent(fluid.getComponent("MEG").getComponentNumber(), 0.1, fluid.getPhaseNumberOfPhase("aqueous"));
    List<TransientErrorStateVariable> changed = provider.getTransientErrorState();
    assertEquals(pressure, model.separator.getPressure(), 0.0);
    assertEquals(level, model.separator.getLiquidLevel(), 0.0);
    TransientErrorStateVector.ErrorEstimate error = new TransientErrorStateVector(first)
        .compareTo(new TransientErrorStateVector(changed));
    assertTrue(error.getNormalizedError() > 1.0);
    assertTrue(error.getLimitingVariable().contains("MEG"));
    assertTrue(first.stream().anyMatch(value -> "inventory/aqueous/MEG".equals(value.getVariableIdentity())));
    assertTrue(first.stream().anyMatch(value -> "waterOutlet/total/MEG".equals(value.getVariableIdentity())));
  }

  /** Fixed scales are copied, expected absent components stay in the schema, and unexpected species fail closed. */
  @Test
  void outletSchemaAndTolerancePolicyCannotChangeSilently() {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    assertThrows(IllegalStateException.class,
        () -> new SeparatorTransientErrorStateProvider(model.separator, absoluteTolerances(), 1.0e-4));
    model.separator.initializeTransientCalculation();
    Map<String, Double> scales = absoluteTolerances();
    SeparatorTransientErrorStateProvider provider = new SeparatorTransientErrorStateProvider(model.separator, scales,
        1.0e-4);
    List<TransientErrorStateVariable> before = provider.getTransientErrorState();
    scales.put("mol", 1.0e10);
    model.separator.getGasOutStream().getFluid().removeComponent("MEG");
    List<TransientErrorStateVariable> missingExpected = provider.getTransientErrorState();
    assertEquals(before.size(), missingExpected.size());
    assertEquals(0.0, value(missingExpected, "gasOutlet/total/MEG").getValue(), 0.0);
    assertEquals(1.0e-5, value(missingExpected, "inventory/total/MEG").getAbsoluteTolerance(), 0.0);
    model.separator.getGasOutStream().getFluid().addComponent("ethane", 0.01);
    IllegalStateException failure = assertThrows(IllegalStateException.class, provider::getTransientErrorState);
    assertTrue(failure.getMessage().contains("Unexpected component in gasOutlet"));
  }

  /** Missing or invalid unit scales cannot create an apparently complete error policy. */
  @Test
  void everyPhysicalToleranceMustBeExplicitAndPositive() {
    ThreePhaseSeparatorPadInventoryTest.Case model = ThreePhaseSeparatorPadInventoryTest.createCase();
    model.separator.initializeTransientCalculation();
    Map<String, Double> scales = absoluteTolerances();
    scales.remove("mol/s");
    assertThrows(IllegalArgumentException.class,
        () -> new SeparatorTransientErrorStateProvider(model.separator, scales, 1.0e-4));
    scales.put("mol/s", 0.0);
    assertThrows(IllegalArgumentException.class,
        () -> new SeparatorTransientErrorStateProvider(model.separator, scales, 1.0e-4));
    assertThrows(IllegalArgumentException.class,
        () -> new SeparatorTransientErrorStateProvider(model.separator, absoluteTolerances(), Double.NaN));
  }

  /**
   * Explicit synthetic-study absolute scales; these are numerical inputs, not universal defaults.
   *
   * @return scales indexed by the provider's physical units
   */
  static Map<String, Double> absoluteTolerances() {
    Map<String, Double> values = new LinkedHashMap<String, Double>();
    values.put("mol", 1.0e-5);
    values.put("mol/s", 1.0e-7);
    values.put("m3", 1.0e-6);
    values.put("J", 10.0);
    values.put("W", 1.0);
    values.put("Pa", 1.0);
    values.put("K", 1.0e-4);
    values.put("1", 1.0e-6);
    return values;
  }

  /**
   * Select an explicit state identity for a physical assertion.
   *
   * @param values numerical state
   * @param identity required variable identity
   * @return matching state value
   */
  private static TransientErrorStateVariable value(List<TransientErrorStateVariable> values, String identity) {
    return values.stream().filter(item -> identity.equals(item.getVariableIdentity())).findFirst()
        .orElseThrow(() -> new AssertionError("Missing variable " + identity));
  }
}
