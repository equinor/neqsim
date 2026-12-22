package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.thermo.component.IapwsHenryLaw;
import neqsim.thermo.phase.PhaseType;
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
    List<NeutralGasBrineQualificationAssessmentTest.SourceRow> references =
        NeutralGasBrineQualificationAssessmentTest.load(FIXTURE);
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
          .electrolytePhaseBoundaryPressureFlash(PhaseType.GAS, MINIMUM_PRESSURE_BARA, MAXIMUM_PRESSURE_BARA, 0.1,
              40);
      double calculatedPressureBara = result.getBoundaryValue();

      assertEquals(PhaseType.GAS, result.getTargetPhase(), reference.id());
      assertTrue(calculatedPressureBara > MINIMUM_PRESSURE_BARA
          && calculatedPressureBara < MAXIMUM_PRESSURE_BARA, reference.id());
      assertTrue(result.getBracketWidth() <= 0.1, reference.id());
      assertTrue(result.getTargetPhaseFraction() > 1.0e-10, reference.id());
      assertTrue(result.getMaximumMaterialBalanceResidual() <= 1.0e-7, reference.id());
      assertTrue(result.getMaximumPhaseNormalizationResidual() <= 1.0e-10, reference.id());
      assertTrue(Math.abs(result.getAqueousChargeMolality()) <= 1.0e-8, reference.id());
      assertTrue(result.getMaximumIonMoleFractionOutsideAqueous() <= 1.0e-30, reference.id());
      assertTrue(result.getMaximumLogFugacityResidual() <= 1.0e-5, reference.id());
      assertTrue(result.getMaximumAbsoluteElementBalanceResidual() <= 1.0e-8, reference.id());
      assertTrue(result.getMaximumAbsoluteReactionLogResidual() <= 2.0e-6, reference.id());

      Map<String, Object> row = NeutralGasBrineQualificationAssessmentTest.record(reference.id(),
          "Guo-Chen-Hu-Lu-Ou-Geng-2014", "CO2", temperature);
      row.put("model", "PITZER_IAPWS_NO_AQUEOUS_PRESSURE_TERM");
      row.put("observable", "bubble_pressure_bara_at_measured_aqueous_molality");
      row.put("source_role", reference.value("source_role"));
      row.put("selection_role", reference.value("selection_role"));
      row.put("source_pressure_basis", "total");
      row.put("source_pressure_bara", measuredPressureBara);
      row.put("source_co2_molality_mol_per_kg_water", measuredMolality);
      row.put("source_page_ref", reference.value("source_page_ref"));
      row.put("source_co2_liquid_mole_fraction", measuredMolality
          / (measuredMolality + 1.0 / IapwsHenryLaw.WATER_MOLAR_MASS_KG_PER_MOL));
      NeutralGasBrineQualificationAssessmentTest.observation(row, measuredPressureBara, calculatedPressureBara);
      row.put("observed_to_model_pressure_ratio", measuredPressureBara / calculatedPressureBara);
      row.put("required_log_pressure_correction", Math.log(measuredPressureBara / calculatedPressureBara));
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
    NeutralGasBrineQualificationAssessmentTest.writeReport(
        "pitzer-co2-guo2014-pure-water-pressure-holdout", report, STATUS);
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
}
