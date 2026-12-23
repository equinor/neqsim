package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.IapwsHenryLaw;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePitzer;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PitzerGasSolubilityDiagnostic;
import neqsim.thermo.phase.PitzerGasSolubilityDiagnostic.HenryReference;
import neqsim.thermo.system.SystemPitzer;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Evaluates an independent pure-water CO2 pressure isotherm against the current Pitzer aqueous reference.
 *
 * @author OpenAI
 * @version 1.0
 */
@Tag("slow")
class PitzerCo2PureWaterPressureAssessmentTest {
  /** Frozen source-family fixture. */
  private static final String FIXTURE = "co2_water_solubility_guo2014.csv";
  /** Explicit non-production classification retained in every result row. */
  private static final String STATUS = "MODEL_FORM_DIAGNOSTIC";
  /** Lower pressure search bound in bar absolute. */
  private static final double MINIMUM_PRESSURE_BARA = 1.0;
  /** Upper pressure search bound in bar absolute. */
  private static final double MAXIMUM_PRESSURE_BARA = 1500.0;

  /**
   * Quantifies the no-fit pressure residual on the predeclared 313.15 K source isotherm.
   *
   * @throws Exception if the frozen fixture cannot be read or the evidence report cannot be written
   */
  @Test
  void independentPureWaterIsothermReportsPressureResidualWithoutFitting() throws Exception {
    List<NeutralGasBrineQualificationAssessmentTest.SourceRow> references = NeutralGasBrineQualificationAssessmentTest
        .load(FIXTURE);
    assertEquals(131, references.size(), "complete Guo source family");
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();

    for (NeutralGasBrineQualificationAssessmentTest.SourceRow reference : references) {
      if (!"ISOTHERMAL_PRESSURE_DIAGNOSTIC_MATRIX".equals(reference.value("selection_role"))) {
        continue;
      }
      double temperature = reference.number("temperature_K");
      double measuredPressureBara = 10.0 * reference.number("total_pressure_MPa");
      double measuredMolality = reference.number("co2_molality_mol_per_kg_water");
      SystemPitzer system = createSystem(temperature, measuredPressureBara, measuredMolality);
      ElectrolytePhaseBoundaryResult result = new ThermodynamicOperations(system)
          .electrolytePhaseBoundaryPressureFlash(PhaseType.GAS, MINIMUM_PRESSURE_BARA, MAXIMUM_PRESSURE_BARA, 0.1, 40);
      double calculatedPressureBara = result.getBoundaryValue();

      assertEquals(PhaseType.GAS, result.getTargetPhase(), reference.id());
      assertTrue(calculatedPressureBara > MINIMUM_PRESSURE_BARA && calculatedPressureBara < MAXIMUM_PRESSURE_BARA,
          reference.id());
      assertTrue(result.getBracketWidth() <= 0.1, reference.id());
      assertTrue(result.getTargetPhaseFraction() > 1.0e-10, reference.id());
      assertTrue(result.getMaximumMaterialBalanceResidual() <= 1.0e-7, reference.id());
      assertTrue(result.getMaximumPhaseNormalizationResidual() <= 1.0e-10, reference.id());
      assertTrue(Math.abs(result.getAqueousChargeMolality()) <= 1.0e-8, reference.id());
      assertTrue(result.getMaximumIonMoleFractionOutsideAqueous() <= 1.0e-30, reference.id());
      assertTrue(result.getMaximumLogFugacityResidual() <= 1.0e-5, reference.id());
      assertTrue(result.getMaximumAbsoluteElementBalanceResidual() <= 1.0e-8, reference.id());
      assertTrue(result.getMaximumAbsoluteReactionLogResidual() <= 2.0e-6, reference.id());
      PressureResponse response = calculateSameCompositionPressureResponse(system, measuredPressureBara,
          reference.id());

      Map<String, Object> row = NeutralGasBrineQualificationAssessmentTest.record(reference.id(),
          "Guo-Chen-Hu-Lu-Ou-Geng-2014", "CO2", temperature);
      row.put("model", "PITZER_LEGACY_DATABASE_HENRY_NO_AQUEOUS_PRESSURE_TERM");
      row.put("observable", "bubble_pressure_bara_at_measured_aqueous_molality");
      row.put("source_role", reference.value("source_role"));
      row.put("selection_role", reference.value("selection_role"));
      row.put("source_pressure_basis", "total");
      row.put("source_pressure_bara", measuredPressureBara);
      row.put("source_co2_molality_mol_per_kg_water", measuredMolality);
      row.put("source_page_ref", reference.value("source_page_ref"));
      row.put("source_co2_liquid_mole_fraction",
          measuredMolality / (measuredMolality + 1.0 / IapwsHenryLaw.WATER_MOLAR_MASS_KG_PER_MOL));
      NeutralGasBrineQualificationAssessmentTest.observation(row, measuredPressureBara, calculatedPressureBara);
      row.put("observed_to_model_pressure_ratio", measuredPressureBara / calculatedPressureBara);
      row.put("required_log_pressure_correction", Math.log(measuredPressureBara / calculatedPressureBara));
      row.put("boundary_co2_gas_mole_fraction", response.boundaryGasMoleFraction);
      row.put("boundary_co2_gas_fugacity_coefficient", response.boundaryGasFugacityCoefficient);
      row.put("boundary_co2_gas_fugacity_bara", response.boundaryGasFugacity);
      row.put("source_pressure_co2_gas_fugacity_coefficient", response.sourceGasFugacityCoefficient);
      row.put("source_pressure_co2_gas_fugacity_bara", response.sourceGasFugacity);
      row.put("gas_log_fugacity_pressure_response", response.gasLogFugacityChange);
      row.put("aqueous_henry_reference", response.aqueousHenryReference.name());
      row.put("aqueous_legacy_henry_coefficient_bar_kg_per_mol", response.legacyHenryCoefficient);
      row.put("iapws_saturation_henry_counterfactual_bar_kg_per_mol", response.iapwsHenryCoefficient);
      row.put("boundary_co2_aqueous_activity_coefficient", response.boundaryAqueousActivityCoefficient);
      row.put("source_pressure_co2_aqueous_activity_coefficient", response.sourceAqueousActivityCoefficient);
      row.put("boundary_co2_aqueous_activity_mol_per_kg_water", response.boundaryAqueousActivity);
      row.put("source_pressure_co2_aqueous_activity_mol_per_kg_water", response.sourceAqueousActivity);
      row.put("boundary_co2_aqueous_fugacity_bara", response.boundaryAqueousFugacity);
      row.put("source_pressure_co2_aqueous_fugacity_bara", response.sourceAqueousFugacity);
      row.put("boundary_co2_aqueous_fugacity_from_selected_reference_bara",
          response.boundarySelectedReferenceFugacity);
      row.put("source_pressure_co2_aqueous_fugacity_from_selected_reference_bara",
          response.sourceSelectedReferenceFugacity);
      row.put("boundary_co2_iapws_fugacity_counterfactual_bara", response.boundaryIapwsFugacityCounterfactual);
      row.put("source_pressure_co2_iapws_fugacity_counterfactual_bara",
          response.sourceIapwsFugacityCounterfactual);
      row.put("aqueous_log_fugacity_pressure_response", response.aqueousLogFugacityChange);
      row.put("boundary_water_activity", response.boundaryWaterActivity);
      row.put("source_pressure_water_activity", response.sourceWaterActivity);
      row.put("water_activity_pressure_response", response.sourceWaterActivity - response.boundaryWaterActivity);
      row.put("remaining_log_fugacity_mismatch", response.remainingLogFugacityMismatch);
      row.put("boundary_bracket_width_bara", result.getBracketWidth());
      row.put("boundary_target_phase_fraction", result.getTargetPhaseFraction());
      row.put("normalized_component_balance_residual", result.getMaximumMaterialBalanceResidual());
      row.put("maximum_phase_normalization_residual", result.getMaximumPhaseNormalizationResidual());
      row.put("aqueous_charge_molality", result.getAqueousChargeMolality());
      row.put("maximum_ion_mole_fraction_outside_aqueous", result.getMaximumIonMoleFractionOutsideAqueous());
      row.put("maximum_log_fugacity_residual", result.getMaximumLogFugacityResidual());
      row.put("maximum_absolute_element_balance_residual", result.getMaximumAbsoluteElementBalanceResidual());
      row.put("maximum_absolute_reaction_log_residual", result.getMaximumAbsoluteReactionLogResidual());
      row.put("qualification_status", STATUS);
      report.add(row);
    }

    assertEquals(8, report.size(), "predeclared 313.15 K pressure matrix");
    NeutralGasBrineQualificationAssessmentTest.writeReport("pitzer-co2-guo2014-pure-water-pressure-holdout", report,
        STATUS);
  }

  /**
   * Separates gas, aqueous-solute and water-activity pressure responses at fixed phase composition.
   *
   * <p>
   * The converged boundary compositions are retained and both phases are reinitialized at the source total pressure
   * without flashing. This is a model decomposition: the source reports total pressure and dissolved molality, not a
   * measured gas fugacity coefficient or phase composition.
   * </p>
   *
   * @param system converged gas-appearance state
   * @param sourcePressureBara measured total pressure in bar absolute
   * @param pointId source observation identifier for assertion context
   * @return immutable fixed-composition pressure response
   */
  private static PressureResponse calculateSameCompositionPressureResponse(SystemPitzer system,
      double sourcePressureBara, String pointId) {
    PhaseInterface boundaryGas = system.getPhase(PhaseType.GAS);
    PhasePitzer boundaryAqueous = (PhasePitzer) system.getPhase(PhaseType.AQUEOUS);
    double[] gasComposition = moleFractions(boundaryGas);
    double[] aqueousComposition = moleFractions(boundaryAqueous);
    double boundaryGasMoleFraction = boundaryGas.getComponent("CO2").getx();
    double boundaryGasFugacityCoefficient = boundaryGas.getComponent("CO2").getFugacityCoefficient();
    double boundaryGasFugacity = boundaryGas.getFugacity("CO2");
    double boundaryAqueousFugacity = boundaryAqueous.getFugacity("CO2");
    AqueousReferenceState boundaryReference = aqueousReferenceState(system, boundaryAqueous, pointId + " boundary");
    double boundaryWaterActivity = waterActivity(boundaryAqueous);
    assertEquals(0.0, Math.log(boundaryGasFugacity / boundaryAqueousFugacity), 1.0e-5, pointId);

    system.setPressure(sourcePressureBara);
    system.init(1);

    PhaseInterface sourceGas = system.getPhase(PhaseType.GAS);
    PhasePitzer sourceAqueous = (PhasePitzer) system.getPhase(PhaseType.AQUEOUS);
    assertCompositionUnchanged(gasComposition, sourceGas, pointId + " gas");
    assertCompositionUnchanged(aqueousComposition, sourceAqueous, pointId + " aqueous");
    double sourceGasFugacityCoefficient = sourceGas.getComponent("CO2").getFugacityCoefficient();
    double sourceGasFugacity = sourceGas.getFugacity("CO2");
    double sourceAqueousFugacity = sourceAqueous.getFugacity("CO2");
    AqueousReferenceState sourceReference = aqueousReferenceState(system, sourceAqueous,
        pointId + " source pressure");
    double sourceWaterActivity = waterActivity(sourceAqueous);
    double gasLogFugacityChange = Math.log(sourceGasFugacity / boundaryGasFugacity);
    double aqueousLogFugacityChange = Math.log(sourceAqueousFugacity / boundaryAqueousFugacity);
    double remainingLogFugacityMismatch = Math.log(sourceGasFugacity / sourceAqueousFugacity);

    assertEquals(boundaryWaterActivity, sourceWaterActivity, 1.0e-12, pointId);
    assertEquals(gasLogFugacityChange - aqueousLogFugacityChange, remainingLogFugacityMismatch, 1.0e-5, pointId);
    assertTrue(gasLogFugacityChange > 0.0, pointId);
    assertEquals(0.0, aqueousLogFugacityChange, 1.0e-12, pointId);
    assertTrue(remainingLogFugacityMismatch > 0.0, pointId);
    assertEquals(boundaryReference.henryReference, sourceReference.henryReference, pointId);
    assertEquals(boundaryReference.legacyHenryCoefficient, sourceReference.legacyHenryCoefficient, 0.0, pointId);
    assertEquals(boundaryReference.iapwsHenryCoefficient, sourceReference.iapwsHenryCoefficient, 0.0, pointId);
    assertEquals(boundaryReference.aqueousActivity, sourceReference.aqueousActivity, 1.0e-12, pointId);
    return new PressureResponse(boundaryGasMoleFraction, boundaryGasFugacityCoefficient, boundaryGasFugacity,
        sourceGasFugacityCoefficient, sourceGasFugacity, gasLogFugacityChange, boundaryAqueousFugacity,
        sourceAqueousFugacity, aqueousLogFugacityChange, boundaryWaterActivity, sourceWaterActivity,
        remainingLogFugacityMismatch, boundaryReference, sourceReference);
  }

  /**
   * Captures and verifies the actual aqueous CO2 reference selected by the Pitzer phase.
   *
   * <p>
   * Reactive CO2 retains the legacy database Henry correlation until an explicit complete neutral-interaction family
   * is active. The independently qualified IAPWS saturation reference is retained only as a counterfactual here; this
   * diagnostic does not switch the model or treat that counterfactual as a fitted pressure term.
   * </p>
   *
   * @param system system owning the aqueous phase
   * @param aqueous initialized Pitzer aqueous phase
   * @param context assertion context
   * @return immutable selected-reference and counterfactual snapshot
   */
  private static AqueousReferenceState aqueousReferenceState(SystemPitzer system, PhasePitzer aqueous,
      String context) {
    PitzerGasSolubilityDiagnostic diagnostic = system.getGasSolubilityDiagnostic("CO2");
    assertEquals(HenryReference.LEGACY_DATABASE, diagnostic.getHenryReference(), context);
    assertFalse(diagnostic.hasAqueousPressureCorrection(), context);

    ComponentInterface carbonDioxide = aqueous.getComponent("CO2");
    double molality = carbonDioxide.getMolality(aqueous);
    double activityCoefficient = aqueous.getActivityCoefficient(carbonDioxide.getComponentNumber());
    assertEquals(1.0, activityCoefficient, 1.0e-12, context);
    double aqueousActivity = molality * activityCoefficient;
    double legacyHenryCoefficient = carbonDioxide.getHenryCoef(aqueous.getTemperature());
    double selectedReferenceFugacity = aqueousActivity * legacyHenryCoefficient;
    double aqueousFugacity = aqueous.getFugacity("CO2");
    assertEquals(selectedReferenceFugacity, aqueousFugacity,
        1.0e-12 * Math.max(1.0, Math.abs(aqueousFugacity)), context);

    double iapwsHenryCoefficient = IapwsHenryLaw.getHenryCoefficientBar("CO2", aqueous.getTemperature())
        * IapwsHenryLaw.WATER_MOLAR_MASS_KG_PER_MOL;
    double iapwsFugacityCounterfactual = aqueousActivity * iapwsHenryCoefficient;
    return new AqueousReferenceState(diagnostic.getHenryReference(), legacyHenryCoefficient, iapwsHenryCoefficient,
        activityCoefficient, aqueousActivity, selectedReferenceFugacity, iapwsFugacityCounterfactual);
  }

  /**
   * Copies one phase composition for a changed-pressure identity check.
   *
   * @param phase phase whose component mole fractions are retained
   * @return component mole fractions in phase component order
   */
  private static double[] moleFractions(PhaseInterface phase) {
    double[] composition = new double[phase.getNumberOfComponents()];
    for (int component = 0; component < composition.length; component++) {
      composition[component] = phase.getComponent(component).getx();
    }
    return composition;
  }

  /**
   * Verifies that reinitialization changes pressure only, not the retained phase composition.
   *
   * @param expected retained mole fractions
   * @param phase reinitialized phase
   * @param context assertion context
   */
  private static void assertCompositionUnchanged(double[] expected, PhaseInterface phase, String context) {
    assertEquals(expected.length, phase.getNumberOfComponents(), context);
    for (int component = 0; component < expected.length; component++) {
      assertEquals(expected[component], phase.getComponent(component).getx(), 1.0e-14,
          context + " " + phase.getComponent(component).getComponentName());
    }
  }

  /**
   * Evaluates the Pitzer solvent activity on the phase's molality reference.
   *
   * @param aqueousPhase aqueous Pitzer phase
   * @return dimensionless water activity
   */
  private static double waterActivity(PhaseInterface aqueousPhase) {
    int water = aqueousPhase.getComponent("water").getComponentNumber();
    return aqueousPhase.getActivityCoefficient(water, water) * aqueousPhase.getComponent(water).getx();
  }

  /**
   * Creates the current pure-water Pitzer state at one measured dissolved-CO2 amount.
   *
   * @param temperature source temperature in kelvin
   * @param pressureBara source total pressure in bar absolute
   * @param carbonDioxideMolality measured dissolved CO2 in mol per kg water
   * @return initialized Pitzer system retaining one kilogram of source-basis water
   */
  private static SystemPitzer createSystem(double temperature, double pressureBara, double carbonDioxideMolality) {
    SystemPitzer system = new SystemPitzer(temperature, pressureBara);
    system.addComponent("CO2", carbonDioxideMolality);
    system.addComponent("water", 1.0 / IapwsHenryLaw.WATER_MOLAR_MASS_KG_PER_MOL);
    system.init(0);
    system.setMixingRule("classic");
    system.setMultiPhaseCheck(true);
    return system;
  }

  /** Immutable fixed-composition source-pressure decomposition. */
  private static final class PressureResponse {
    private final double boundaryGasMoleFraction;
    private final double boundaryGasFugacityCoefficient;
    private final double boundaryGasFugacity;
    private final double sourceGasFugacityCoefficient;
    private final double sourceGasFugacity;
    private final double gasLogFugacityChange;
    private final HenryReference aqueousHenryReference;
    private final double legacyHenryCoefficient;
    private final double iapwsHenryCoefficient;
    private final double boundaryAqueousActivityCoefficient;
    private final double sourceAqueousActivityCoefficient;
    private final double boundaryAqueousActivity;
    private final double sourceAqueousActivity;
    private final double boundaryAqueousFugacity;
    private final double sourceAqueousFugacity;
    private final double boundarySelectedReferenceFugacity;
    private final double sourceSelectedReferenceFugacity;
    private final double boundaryIapwsFugacityCounterfactual;
    private final double sourceIapwsFugacityCounterfactual;
    private final double aqueousLogFugacityChange;
    private final double boundaryWaterActivity;
    private final double sourceWaterActivity;
    private final double remainingLogFugacityMismatch;

    /**
     * Captures every term in the fixed-composition fugacity identity.
     *
     * @param boundaryGasMoleFraction CO2 gas mole fraction at the model boundary
     * @param boundaryGasFugacityCoefficient CO2 gas fugacity coefficient at the model boundary
     * @param boundaryGasFugacity CO2 gas fugacity at the model boundary in bar
     * @param sourceGasFugacityCoefficient CO2 gas fugacity coefficient at the source pressure
     * @param sourceGasFugacity CO2 gas fugacity at the source pressure in bar
     * @param gasLogFugacityChange gas-side logarithmic pressure response
     * @param boundaryAqueousFugacity CO2 aqueous fugacity at the model boundary in bar
     * @param sourceAqueousFugacity CO2 aqueous fugacity at the source pressure in bar
     * @param aqueousLogFugacityChange aqueous-solute logarithmic pressure response
     * @param boundaryWaterActivity water activity at the model boundary
     * @param sourceWaterActivity water activity at the source pressure
     * @param remainingLogFugacityMismatch source-pressure gas-to-aqueous logarithmic mismatch
     * @param boundaryReference aqueous reference snapshot at the model boundary
     * @param sourceReference aqueous reference snapshot at the source pressure
     */
    private PressureResponse(double boundaryGasMoleFraction, double boundaryGasFugacityCoefficient,
        double boundaryGasFugacity, double sourceGasFugacityCoefficient, double sourceGasFugacity,
        double gasLogFugacityChange, double boundaryAqueousFugacity, double sourceAqueousFugacity,
        double aqueousLogFugacityChange, double boundaryWaterActivity, double sourceWaterActivity,
        double remainingLogFugacityMismatch, AqueousReferenceState boundaryReference,
        AqueousReferenceState sourceReference) {
      this.boundaryGasMoleFraction = boundaryGasMoleFraction;
      this.boundaryGasFugacityCoefficient = boundaryGasFugacityCoefficient;
      this.boundaryGasFugacity = boundaryGasFugacity;
      this.sourceGasFugacityCoefficient = sourceGasFugacityCoefficient;
      this.sourceGasFugacity = sourceGasFugacity;
      this.gasLogFugacityChange = gasLogFugacityChange;
      aqueousHenryReference = boundaryReference.henryReference;
      legacyHenryCoefficient = boundaryReference.legacyHenryCoefficient;
      iapwsHenryCoefficient = boundaryReference.iapwsHenryCoefficient;
      boundaryAqueousActivityCoefficient = boundaryReference.activityCoefficient;
      sourceAqueousActivityCoefficient = sourceReference.activityCoefficient;
      boundaryAqueousActivity = boundaryReference.aqueousActivity;
      sourceAqueousActivity = sourceReference.aqueousActivity;
      this.boundaryAqueousFugacity = boundaryAqueousFugacity;
      this.sourceAqueousFugacity = sourceAqueousFugacity;
      boundarySelectedReferenceFugacity = boundaryReference.selectedReferenceFugacity;
      sourceSelectedReferenceFugacity = sourceReference.selectedReferenceFugacity;
      boundaryIapwsFugacityCounterfactual = boundaryReference.iapwsFugacityCounterfactual;
      sourceIapwsFugacityCounterfactual = sourceReference.iapwsFugacityCounterfactual;
      this.aqueousLogFugacityChange = aqueousLogFugacityChange;
      this.boundaryWaterActivity = boundaryWaterActivity;
      this.sourceWaterActivity = sourceWaterActivity;
      this.remainingLogFugacityMismatch = remainingLogFugacityMismatch;
    }
  }

  /** Immutable selected-reference and independent-counterfactual snapshot. */
  private static final class AqueousReferenceState {
    private final HenryReference henryReference;
    private final double legacyHenryCoefficient;
    private final double iapwsHenryCoefficient;
    private final double activityCoefficient;
    private final double aqueousActivity;
    private final double selectedReferenceFugacity;
    private final double iapwsFugacityCounterfactual;

    /**
     * Captures the aqueous activity and both Henry-reference interpretations.
     *
     * @param henryReference reference actually selected by the Pitzer component
     * @param legacyHenryCoefficient selected legacy molality-scale coefficient in bar kg/mol
     * @param iapwsHenryCoefficient independent IAPWS molality-scale counterfactual in bar kg/mol
     * @param activityCoefficient CO2 Pitzer activity coefficient
     * @param aqueousActivity CO2 molality activity in mol/kg water
     * @param selectedReferenceFugacity activity times selected reference in bar
     * @param iapwsFugacityCounterfactual activity times IAPWS counterfactual in bar
     */
    private AqueousReferenceState(HenryReference henryReference, double legacyHenryCoefficient,
        double iapwsHenryCoefficient, double activityCoefficient, double aqueousActivity,
        double selectedReferenceFugacity,
        double iapwsFugacityCounterfactual) {
      this.henryReference = henryReference;
      this.legacyHenryCoefficient = legacyHenryCoefficient;
      this.iapwsHenryCoefficient = iapwsHenryCoefficient;
      this.activityCoefficient = activityCoefficient;
      this.aqueousActivity = aqueousActivity;
      this.selectedReferenceFugacity = selectedReferenceFugacity;
      this.iapwsFugacityCounterfactual = iapwsFugacityCounterfactual;
    }
  }
}
