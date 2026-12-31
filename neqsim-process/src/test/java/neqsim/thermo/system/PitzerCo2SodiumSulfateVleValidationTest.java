package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.saturationops.ElectrolytePhaseBoundaryResult;

/** Held-out CO2-Na2SO4 bubble-pressure evidence for the Pitzer qualification boundary. */
class PitzerCo2SodiumSulfateVleValidationTest extends neqsim.NeqSimTest {
  private static final double WATER_MOLES_PER_KILOGRAM = 55.508;
  private static final double REFERENCE_PRESSURE_BARA = 1.01325;
  private static final double GAS_CONSTANT_J_PER_MOL_K = 8.31446261815324;
  private static final String REFERENCE_RESOURCE = "/neqsim/thermo/system/bermejo-co2-na2so4-bubble-pressure-reference.csv";

  /**
   * The qualified activity subset closes every flash but does not reproduce independent gas-aqueous VLE data.
   *
   * @throws IOException if the reviewed validation fixture cannot be read
   */
  @Tag("slow")
  @Test
  void heldOutBubblePressuresRejectGasAqueousVleQualification() throws IOException {
    double minimumAbsoluteRelativeResidual = Double.POSITIVE_INFINITY;
    double maximumAbsoluteRelativeResidual = 0.0;
    double minimumGasLogFugacityChange = Double.POSITIVE_INFINITY;
    double maximumGasLogFugacityChange = Double.NEGATIVE_INFINITY;
    double minimumAqueousLogFugacityChange = Double.POSITIVE_INFINITY;
    double maximumAqueousLogFugacityChange = Double.NEGATIVE_INFINITY;
    double minimumRemainingLogFugacityMismatch = Double.POSITIVE_INFINITY;
    double maximumRemainingLogFugacityMismatch = Double.NEGATIVE_INFINITY;

    for (ReferenceState state : readReferenceStates()) {
      SystemPitzer system = createSystem(state);
      ElectrolytePhaseBoundaryResult result = calculateBubblePressure(system);
      double calculatedPressure = result.getBoundaryValue();
      double absoluteRelativeResidual = Math.abs(calculatedPressure - state.pressureBara) / state.pressureBara;

      assertEquals(state.masterCalculatedPressureBara, calculatedPressure, 0.03, state.pointId);
      assertEquals(PhaseType.GAS, result.getTargetPhase(), state.pointId);
      assertTrue(calculatedPressure < state.pressureBara - state.expandedUncertaintyBara, state.pointId);
      assertTrue(result.getBracketWidth() <= 0.02, state.pointId);
      assertTrue(result.getTargetPhaseFraction() > 1.0e-10, state.pointId);
      assertTrue(result.getMaximumMaterialBalanceResidual() <= 1.0e-7, state.pointId);
      assertTrue(result.getMaximumPhaseNormalizationResidual() <= 1.0e-10, state.pointId);
      assertTrue(Math.abs(result.getAqueousChargeMolality()) <= 1.0e-8, state.pointId);
      assertTrue(result.getMaximumIonMoleFractionOutsideAqueous() <= 1.0e-30, state.pointId);
      assertTrue(result.getMaximumLogFugacityResidual() <= 1.0e-5, state.pointId);
      assertTrue(result.getMaximumAbsoluteElementBalanceResidual() <= 1.0e-8, state.pointId);
      assertTrue(result.getMaximumAbsoluteReactionLogResidual() <= 2.0e-6, state.pointId);
      minimumAbsoluteRelativeResidual = Math.min(minimumAbsoluteRelativeResidual, absoluteRelativeResidual);
      maximumAbsoluteRelativeResidual = Math.max(maximumAbsoluteRelativeResidual, absoluteRelativeResidual);

      PressureResponse response = calculateSameCompositionPressureResponse(system, state, result);
      minimumGasLogFugacityChange = Math.min(minimumGasLogFugacityChange, response.gasLogFugacityChange);
      maximumGasLogFugacityChange = Math.max(maximumGasLogFugacityChange, response.gasLogFugacityChange);
      minimumAqueousLogFugacityChange = Math.min(minimumAqueousLogFugacityChange, response.aqueousLogFugacityChange);
      maximumAqueousLogFugacityChange = Math.max(maximumAqueousLogFugacityChange, response.aqueousLogFugacityChange);
      minimumRemainingLogFugacityMismatch = Math.min(minimumRemainingLogFugacityMismatch,
          response.remainingLogFugacityMismatch);
      maximumRemainingLogFugacityMismatch = Math.max(maximumRemainingLogFugacityMismatch,
          response.remainingLogFugacityMismatch);
    }

    assertTrue(minimumAbsoluteRelativeResidual >= 0.325);
    assertTrue(maximumAbsoluteRelativeResidual <= 0.439);
    assertEquals(0.28645019, minimumGasLogFugacityChange, 1.0e-8);
    assertEquals(0.32381171, maximumGasLogFugacityChange, 1.0e-8);
    assertEquals(0.0, minimumAqueousLogFugacityChange, 1.0e-12);
    assertEquals(0.0, maximumAqueousLogFugacityChange, 1.0e-12);
    assertEquals(0.28645019, minimumRemainingLogFugacityMismatch, 1.0e-8);
    assertEquals(0.32381171, maximumRemainingLogFugacityMismatch, 1.0e-8);
  }

  /**
   * Screens whether the bubble-pressure residual alone identifies a constant aqueous pressure term.
   *
   * <p>
   * Replacing the required fugacity correction by a total-pressure ratio gives only a pressure-ratio equivalent molar
   * volume. It is not a fitted or physical partial molar volume because gas fugacity, liquid composition, the Henry
   * reference and neutral-ion interactions remain coupled.
   * </p>
   *
   * @throws IOException if the reviewed validation fixture cannot be read
   */
  @Test
  void bubblePressureRatiosDoNotIdentifyConstantAqueousPressureTerm() throws IOException {
    double minimumLogPressureRatio = Double.POSITIVE_INFINITY;
    double maximumLogPressureRatio = 0.0;
    double minimumEquivalentMolarVolume = Double.POSITIVE_INFINITY;
    double maximumEquivalentMolarVolume = 0.0;

    for (ReferenceState state : readReferenceStates()) {
      assertTrue(state.pressureBara > REFERENCE_PRESSURE_BARA, state.pointId);
      double logPressureRatio = Math.log(state.pressureBara / state.masterCalculatedPressureBara);
      double equivalentMolarVolumeCm3PerMol = GAS_CONSTANT_J_PER_MOL_K * state.temperatureKelvin * logPressureRatio
          / ((state.pressureBara - REFERENCE_PRESSURE_BARA) * 1.0e5) * 1.0e6;

      assertTrue(Double.isFinite(equivalentMolarVolumeCm3PerMol), state.pointId);
      minimumLogPressureRatio = Math.min(minimumLogPressureRatio, logPressureRatio);
      maximumLogPressureRatio = Math.max(maximumLogPressureRatio, logPressureRatio);
      minimumEquivalentMolarVolume = Math.min(minimumEquivalentMolarVolume, equivalentMolarVolumeCm3PerMol);
      maximumEquivalentMolarVolume = Math.max(maximumEquivalentMolarVolume, equivalentMolarVolumeCm3PerMol);
    }

    assertEquals(0.39385, minimumLogPressureRatio, 1.0e-5);
    assertEquals(0.57570, maximumLogPressureRatio, 1.0e-5);
    assertEquals(112.87, minimumEquivalentMolarVolume, 0.02);
    assertEquals(237.89, maximumEquivalentMolarVolume, 0.02);
    assertTrue(maximumEquivalentMolarVolume / minimumEquivalentMolarVolume > 2.0);
  }

  @Test
  void malformedReferenceStateReportsPointContext() {
    String[] fields = {"invalid-point", "not-a-number", "0.01", "323.15", "75.0", "1.0", "50.0"};

    IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> new ReferenceState(fields));

    assertTrue(exception.getMessage().contains("invalid-point"));
    assertTrue(exception.getMessage().contains("not-a-number"));
    assertTrue(exception.getCause() instanceof NumberFormatException);
  }

  private static ElectrolytePhaseBoundaryResult calculateBubblePressure(SystemPitzer system) {
    return new ThermodynamicOperations(system).electrolytePhaseBoundaryPressureFlash(PhaseType.GAS, 1.0, 200.0, 0.02,
        30);
  }

  private static SystemPitzer createSystem(ReferenceState state) {
    double saltFormulaMoles = state.saltMolality;
    double carbonDioxideMoles = state.carbonDioxideLiquidMoleFraction / (1.0 - state.carbonDioxideLiquidMoleFraction)
        * (WATER_MOLES_PER_KILOGRAM + saltFormulaMoles);
    SystemPitzer system = new SystemPitzer(state.temperatureKelvin, state.pressureBara);
    system.addComponent("CO2", carbonDioxideMoles);
    system.addComponent("water", WATER_MOLES_PER_KILOGRAM);
    system.addComponent("Na+", 2.0 * saltFormulaMoles);
    system.addComponent("SO4--", saltFormulaMoles);
    system.init(0);
    system.applyPhreeqcCo2SodiumSulfateParameters();
    system.setMixingRule("classic");
    system.setMultiPhaseCheck(true);
    return system;
  }

  /**
   * Separates phase pressure responses without repeating the expensive boundary solve.
   *
   * <p>
   * The converged phase compositions are reinitialized at the experimental pressure without flashing. The exact
   * fugacity identity then separates the SRK gas response from the current Pitzer aqueous response.
   * </p>
   */
  private static PressureResponse calculateSameCompositionPressureResponse(SystemPitzer system, ReferenceState state,
      ElectrolytePhaseBoundaryResult result) {
    PhaseInterface boundaryGas = system.getPhase(PhaseType.GAS);
    PhaseInterface boundaryAqueous = system.getPhase(PhaseType.AQUEOUS);
    double[] gasComposition = moleFractions(boundaryGas);
    double[] aqueousComposition = moleFractions(boundaryAqueous);
    double boundaryGasFugacity = boundaryGas.getFugacity("CO2");
    double boundaryAqueousFugacity = boundaryAqueous.getFugacity("CO2");
    double boundaryLogFugacityResidual = Math.log(boundaryGasFugacity / boundaryAqueousFugacity);
    double boundaryWaterActivity = waterActivity(boundaryAqueous);

    system.setPressure(state.pressureBara);
    system.init(1);

    PhaseInterface measuredPressureGas = system.getPhase(PhaseType.GAS);
    PhaseInterface measuredPressureAqueous = system.getPhase(PhaseType.AQUEOUS);
    assertCompositionUnchanged(gasComposition, measuredPressureGas, state.pointId + " gas");
    assertCompositionUnchanged(aqueousComposition, measuredPressureAqueous, state.pointId + " aqueous");
    assertEquals(boundaryWaterActivity, waterActivity(measuredPressureAqueous), 1.0e-12, state.pointId);
    assertTrue(result.getMaximumMaterialBalanceResidual() <= 1.0e-7, state.pointId);
    assertTrue(Math.abs(result.getAqueousChargeMolality()) <= 1.0e-8, state.pointId);
    assertTrue(result.getMaximumIonMoleFractionOutsideAqueous() <= 1.0e-30, state.pointId);
    assertTrue(Math.abs(boundaryLogFugacityResidual) <= 1.0e-5, state.pointId);

    double gasLogFugacityChange = Math.log(measuredPressureGas.getFugacity("CO2") / boundaryGasFugacity);
    double aqueousLogFugacityChange = Math.log(measuredPressureAqueous.getFugacity("CO2") / boundaryAqueousFugacity);
    double remainingLogFugacityMismatch = Math
        .log(measuredPressureGas.getFugacity("CO2") / measuredPressureAqueous.getFugacity("CO2"));
    assertEquals(gasLogFugacityChange - aqueousLogFugacityChange + boundaryLogFugacityResidual,
        remainingLogFugacityMismatch, 1.0e-12, state.pointId);
    assertTrue(gasLogFugacityChange > 0.0, state.pointId);
    assertTrue(remainingLogFugacityMismatch > 0.0, state.pointId);
    return new PressureResponse(gasLogFugacityChange, aqueousLogFugacityChange, remainingLogFugacityMismatch);
  }

  private static double[] moleFractions(PhaseInterface phase) {
    double[] composition = new double[phase.getNumberOfComponents()];
    for (int component = 0; component < composition.length; component++) {
      composition[component] = phase.getComponent(component).getx();
    }
    return composition;
  }

  private static void assertCompositionUnchanged(double[] expected, PhaseInterface phase, String context) {
    assertEquals(expected.length, phase.getNumberOfComponents(), context);
    for (int component = 0; component < expected.length; component++) {
      assertEquals(expected[component], phase.getComponent(component).getx(), 1.0e-14,
          context + " " + phase.getComponent(component).getComponentName());
    }
  }

  private static double waterActivity(PhaseInterface aqueousPhase) {
    int water = aqueousPhase.getComponent("water").getComponentNumber();
    return aqueousPhase.getActivityCoefficient(water, water) * aqueousPhase.getComponent(water).getx();
  }

  private static List<ReferenceState> readReferenceStates() throws IOException {
    InputStream input = PitzerCo2SodiumSulfateVleValidationTest.class.getResourceAsStream(REFERENCE_RESOURCE);
    assertNotNull(input, REFERENCE_RESOURCE);
    List<ReferenceState> states = new ArrayList<ReferenceState>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.isEmpty() || line.startsWith("#") || line.startsWith("point_id")) {
          continue;
        }
        String[] fields = line.split(",");
        assertEquals(7, fields.length, line);
        states.add(new ReferenceState(fields));
      }
    }
    assertEquals(6, states.size());
    return states;
  }

  private static final class PressureResponse {
    private final double gasLogFugacityChange;
    private final double aqueousLogFugacityChange;
    private final double remainingLogFugacityMismatch;

    private PressureResponse(double gasLogFugacityChange, double aqueousLogFugacityChange,
        double remainingLogFugacityMismatch) {
      this.gasLogFugacityChange = gasLogFugacityChange;
      this.aqueousLogFugacityChange = aqueousLogFugacityChange;
      this.remainingLogFugacityMismatch = remainingLogFugacityMismatch;
    }
  }

  private static final class ReferenceState {
    private final String pointId;
    private final double saltMolality;
    private final double carbonDioxideLiquidMoleFraction;
    private final double temperatureKelvin;
    private final double pressureBara;
    private final double expandedUncertaintyBara;
    private final double masterCalculatedPressureBara;

    private ReferenceState(String[] fields) {
      pointId = fields[0];
      try {
        saltMolality = Double.parseDouble(fields[1]);
        carbonDioxideLiquidMoleFraction = Double.parseDouble(fields[2]);
        temperatureKelvin = Double.parseDouble(fields[3]);
        pressureBara = Double.parseDouble(fields[4]);
        expandedUncertaintyBara = Double.parseDouble(fields[5]);
        masterCalculatedPressureBara = Double.parseDouble(fields[6]);
      } catch (NumberFormatException invalidNumber) {
        throw new IllegalArgumentException(
            "Invalid numeric value for point " + pointId + ": " + String.join(",", fields), invalidNumber);
      }
    }
  }
}
