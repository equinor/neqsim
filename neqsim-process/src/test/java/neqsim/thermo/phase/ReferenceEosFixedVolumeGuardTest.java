package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import neqsim.thermo.system.SystemAmmoniaEos;
import neqsim.thermo.system.SystemEOSCGEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemLeachmanEos;
import neqsim.thermo.system.SystemSpanWagnerEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemVegaEos;

/** Regression for silent volume replacement in pressure-based reference EOS phase initialization. */
class ReferenceEosFixedVolumeGuardTest {
  /**
   * Reference EOS affected by the fixed-volume overwrite.
   *
   * @return model name, system and component for each test
   */
  static Stream<Arguments> models() {
    return Stream.of(Arguments.of("Span-Wagner", new SystemSpanWagnerEos(300.0, 50.0), "CO2"),
        Arguments.of("Leachman", new SystemLeachmanEos(300.0, 50.0), "hydrogen"),
        Arguments.of("Vega", new SystemVegaEos(300.0, 50.0), "helium"),
        Arguments.of("Ammonia", new SystemAmmoniaEos(300.0, 50.0), "ammonia"),
        Arguments.of("EOS-CG", new SystemEOSCGEos(300.0, 50.0), "CO2"));
  }

  /**
   * Reject unsupported fixed-volume initialization before changing the current pressure-based state.
   *
   * @param model reference EOS name
   * @param fluid fluid under test
   * @param component pure component name
   */
  @ParameterizedTest
  @MethodSource("models")
  void pressureBasedStateIsNotSilentlyReplaced(String model, SystemInterface fluid, String component) {
    if (fluid.getNumberOfComponents() == 0) {
      fluid.addComponent(component, 1.0);
    }
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    fluid.init(1);
    double pressure = fluid.getPressure();
    double volume = fluid.getPhase(0).getMolarVolume();
    assertTrue(Double.isFinite(volume) && volume > 0.0);
    UnsupportedOperationException error = assertThrows(UnsupportedOperationException.class,
        () -> fluid.setUseTVasIndependentVariables(true));
    assertTrue(error.getMessage().contains(model));
    assertFalse(fluid.getPhase(0).isConstantPhaseVolume());
    assertEquals(volume, fluid.getPhase(0).getMolarVolume(), 0.0);
    assertEquals(pressure, fluid.getPressure(), 0.0);
    assertThrows(UnsupportedOperationException.class, () -> fluid.getPhase(0).setConstantPhaseVolume(true));
    fluid.setUseTVasIndependentVariables(false);
    fluid.setPressure(40.0);
    fluid.init(1);
    assertEquals(40.0, fluid.getPressure(), 1.0e-6);
    assertTrue(Double.isFinite(fluid.getPhase(0).getMolarVolume()));
  }

  /** Cubic EOS continue to support direct fixed-volume initialization. */
  @Test
  void cubicFixedVolumeInitializationRemainsAvailable() {
    SystemInterface fluid = new SystemSrkEos(300.0, 50.0);
    fluid.addComponent("methane", 1.0);
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    fluid.init(1);
    double requested = 2.0 * fluid.getPhase(0).getVolume();
    fluid.setUseTVasIndependentVariables(true);
    fluid.getPhase(0).setTotalVolume(requested);
    fluid.init(3);
    assertEquals(requested, fluid.getPhase(0).getMolarVolume(), 1.0e-9);
    assertTrue(fluid.getPressure() < 50.0 && fluid.getPressure() > 0.0);
  }

  /** Preserve the GERG-2008 ordinary single-phase fixed-volume case in the original report. */
  @Test
  void initializedGergSinglePhaseFixedVolumeCaseRemainsAvailable() {
    SystemInterface fluid = new SystemGERG2008Eos(300.0, 50.0);
    fluid.addComponent("methane", 1.0);
    fluid.init(0);
    fluid.setNumberOfPhases(1);
    fluid.init(1);
    double requested = 2.0 * fluid.getPhase(0).getVolume();
    fluid.setUseTVasIndependentVariables(true);
    fluid.getPhase(0).setTotalVolume(requested);
    fluid.init(3);
    assertEquals(requested, fluid.getPhase(0).getMolarVolume(), 1.0e-6);
    assertTrue(fluid.getPressure() < 50.0 && fluid.getPressure() > 0.0);
  }
}
