package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.thermo.component.IapwsHenryLaw;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PitzerGasBrineFlash;
import neqsim.thermo.phase.PitzerGasSolubilityDiagnostic;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.util.humidair.HumidAir;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Source-basis diagnostics for hydrogen and methane in water and NaCl brine. These tests enforce inventory and
 * equilibrium closure, but report rather than hide model accuracy failures. No interaction parameter is fitted here.
 * Package-visible helpers share the source bases and closure checks with the separately labeled candidate assessment.
 *
 * @author OpenAI
 * @version 1.0
 */
@Tag("slow")
class NeutralGasBrineQualificationAssessmentTest {
  /** Logger for the retained numerical evidence. */
  private static final Logger logger = LogManager.getLogger(NeutralGasBrineQualificationAssessmentTest.class);
  /** Classpath directory containing the frozen numerical observations. */
  private static final String RESOURCE_ROOT = "/data/chemistry_benchmarks/";
  /** Source conversion constant; model inventory checks use the actual water component's molar mass. */
  private static final double WATER_MOLAR_MASS = IapwsHenryLaw.WATER_MOLAR_MASS_KG_PER_MOL;
  /** Allowed difference from one final aqueous kilogram of water. */
  private static final double WATER_MASS_TOLERANCE = 1.0e-10;

  /**
   * Reports all ELEGANCY molality observations together with distinct computed pure-water companions.
   *
   * @throws Exception if a source fixture or output report cannot be read or written
   */
  @Test
  void hydrogenAbsoluteSolubilityAndSaltEffectAreReportedSeparately() throws Exception {
    List<SourceRow> references = load("h2_nacl_solubility_elegancy2019.csv");
    assertEquals(9, references.size());
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    for (SourceRow reference : references) {
      double temperature = reference.number("temperature_K");
      double pressure = 10.0 * reference.number("total_pressure_MPa");
      double salt = reference.number("nacl_molality_mol_per_kg_water");
      double observed = reference.number("h2_molality_mol_per_kg_water");
      double saltFreeFraction = reference.number("salt_free_h2_mole_fraction");
      assertEquals(observed, saltFreeFraction / (WATER_MOLAR_MASS * (1.0 - saltFreeFraction)), 1.0e-4,
          reference.id() + " independently tabulated source concentration scales");

      State brine = flash("hydrogen", temperature, pressure, false, salt, 10.0);
      State water = flash("hydrogen", temperature, pressure, false, 0.0, 10.0);
      Map<String, Object> row = record(reference.id(), "ELEGANCY-D2.1.6-Table1", "hydrogen", temperature);
      row.put("observable", "mol_per_kg_water");
      row.put("source_pressure_basis", "total");
      row.put("source_pressure_bara", pressure);
      row.put("source_pressure_standard_uncertainty_bara",
          10.0 * reference.number("pressure_standard_uncertainty_MPa"));
      row.put("source_salt_free_h2_mole_fraction", saltFreeFraction);
      row.put("source_nacl_molality", salt);
      observation(row, observed, brine.molality("hydrogen"));
      row.put("model_water_control_molality", water.molality("hydrogen"));
      row.put("model_water_control_gas_fugacity_bara", water.fugacity("hydrogen"));
      row.put("model_brine_to_water_molality_ratio", brine.molality("hydrogen") / water.molality("hydrogen"));
      row.put("model_fugacity_normalized_brine_to_water_ratio", normalizedRatio(water, brine, "hydrogen", false));
      diagnostics(row, brine, "hydrogen");
      report.add(row);
    }
    writeReport("neutral-gas-h2-elegancy2019", report);
  }

  /**
   * Compares measured one-molal salt effects on both the source-pressure and gas-fugacity-normalized bases.
   *
   * @throws Exception if a source fixture or output report cannot be read or written
   */
  @Test
  void hydrogenAndMethaneSaltEffectsRetainTheirMolalityBasis() throws Exception {
    List<SourceRow> references = load("h2_ch4_nacl_salt_effect_morrison_billett1952.csv");
    assertEquals(7, references.size());
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    for (SourceRow reference : references) {
      String guest = reference.value("gas");
      double temperature = reference.number("temperature_K");
      double pressure = reference.number("total_pressure_kPa") / 100.0;
      double salt = reference.number("nacl_molality_mol_per_kg_water");
      State water = flash(guest, temperature, pressure, false, 0.0, 0.1);
      State brine = flash(guest, temperature, pressure, false, salt, 0.1);
      double rawCoefficient = Math.log10(water.molality(guest) / brine.molality(guest)) / brine.saltMolality();
      double normalizedCoefficient = -Math.log10(normalizedRatio(water, brine, guest, false)) / brine.saltMolality();
      Map<String, Object> row = record(reference.id(), "Morrison-Billett-1952", guest, temperature);
      row.put("observable", "base10_molality_salt_coefficient_kg_per_mol");
      row.put("source_role", reference.value("source_role"));
      row.put("source_pressure_basis", "total");
      row.put("source_pressure_bara", pressure);
      row.put("source_nacl_molality", salt);
      observation(row, reference.number("base10_molality_salt_coefficient_kg_per_mol"), rawCoefficient);
      row.put("model_fugacity_normalized_salt_coefficient", normalizedCoefficient);
      row.put("model_water_control_molality", water.molality(guest));
      row.put("model_water_control_gas_fugacity_bara", water.fugacity(guest));
      row.put("model_fugacity_normalized_brine_to_water_ratio", normalizedRatio(water, brine, guest, false));
      diagnostics(row, brine, guest);
      report.add(row);
    }
    writeReport("neutral-gas-nacl-morrison-billett1952", report);
  }

  /**
   * Retains the measured Ostwald volume basis and the source's methane partial-pressure constraint.
   *
   * @throws Exception if a source fixture or output report cannot be read or written
   */
  @Test
  void methaneAbsoluteOstwaldCoefficientsAndSaltResponseKeepTheVolumeBasis() throws Exception {
    List<SourceRow> references = load("ch4_nacl_ostwald_eucken_hertzberg1950.csv");
    assertEquals(7, references.size());
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    for (SourceRow reference : references) {
      double temperature = reference.number("temperature_K");
      double partialPressure = reference.number("methane_partial_pressure_kPa") / 100.0;
      double salt = reference.number("nacl_molality_mol_per_kg_water");
      State water = flash("methane", temperature, partialPressure, true, 0.0, 0.1);
      State brine = salt == 0.0 ? water : flash("methane", temperature, partialPressure, true, salt, 0.1);
      double observedWater = observedWaterOstwald(references, temperature);
      Map<String, Object> row = record(reference.id(), "Eucken-Hertzberg-1950", "methane", temperature);
      row.put("observable", "ostwald_liquid_to_gas_concentration_ratio");
      row.put("source_pressure_basis", "methane_partial");
      row.put("source_pressure_bara", partialPressure);
      row.put("source_nacl_molality", salt);
      observation(row, reference.number("ostwald_coefficient"), brine.ostwald("methane"));
      row.put("source_relative_estimated_error", reference.number("relative_estimated_error"));
      row.put("source_water_ostwald", observedWater);
      row.put("model_water_ostwald", water.ostwald("methane"));
      row.put("model_water_control_gas_fugacity_bara", water.fugacity("methane"));
      row.put("source_base10_volume_salt_coefficient",
          salt == 0.0 ? "" : Math.log10(observedWater / reference.number("ostwald_coefficient")) / salt);
      row.put("model_base10_volume_salt_coefficient",
          salt == 0.0 ? "" : Math.log10(water.ostwald("methane") / brine.ostwald("methane")) / salt);
      row.put("model_fugacity_normalized_volume_salt_coefficient",
          salt == 0.0 ? "" : -Math.log10(normalizedRatio(water, brine, "methane", true)) / salt);
      diagnostics(row, brine, "methane");
      report.add(row);
    }
    writeReport("neutral-gas-ch4-eucken-hertzberg1950", report);
  }

  /**
   * Separates molecular water/gas behavior from salt effects at the IAPWS Henry reference state.
   *
   * <p>
   * The 473.15--573.15 K points overlap the independent McGee methane/water/NaCl holdout temperature range. IAPWS G7-04
   * defines this Henry constant on the pure-water saturation boundary, so this comparison isolates the molecular
   * aqueous standard state before adding a high-pressure or gas-ion term. It is not itself a high-pressure-solubility
   * qualification.
   *
   * @throws Exception if an output report cannot be written
   */
  @Test
  void pureWaterHenryLimitsAreAssessedAtTheIapwsReferencePressure() throws Exception {
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    for (String guest : new String[] {"hydrogen", "methane"}) {
      for (double temperature : new double[] {298.15, 323.15, 373.15, 423.15, 473.15, 523.15, 573.15}) {
        for (String model : new String[] {"STATOIL_ECPA", "SRK_CPA"}) {
          double pressure = HumidAir.saturationPressureWater(temperature) / 1.0e5;
          double henry = diluteHenry(guest, temperature, pressure, model, 1.0e-10);
          double moreDilute = diluteHenry(guest, temperature, pressure, model, 1.0e-12);
          assertEquals(henry, moreDilute, 1.0e-6 * henry, "infinite-dilution convergence");
          Map<String, Object> row = record(guest + "-" + temperature + "-" + model, IapwsHenryLaw.DATASET_ID, guest,
              temperature);
          row.put("model", model);
          row.put("observable", "henry_f_over_x_bar");
          row.put("reference_state", "forced_aqueous_infinite_dilution_at_water_saturation_pressure");
          row.put("reference_pressure_bara", pressure);
          observation(row, IapwsHenryLaw.getHenryCoefficientBar(guest, temperature), henry);
          row.put("model_henry_at_smaller_guest_inventory_bar", moreDilute);
          row.put("qualification_status", "DIAGNOSTIC_ONLY");
          report.add(row);
        }
      }
    }
    writeReport("neutral-gas-pure-water-iapws-henry", report);
  }

  /** Verifies that the reported equilibrium is insensitive to finite gas inventory, cloning and state history. */
  @Test
  void benchmarkStatesAreIndependentOfGasReservoirCloneAndStateHistory() {
    for (String guest : new String[] {"hydrogen", "methane"}) {
      double pressure = "hydrogen".equals(guest) ? 120.1 : 100.0;
      State baseline = flash(guest, 323.15, pressure, false, 2.5, 10.0);
      State smallerReservoir = flash(guest, 323.15, pressure, false, 2.5, 5.0);
      assertEquals(baseline.molality(guest), smallerReservoir.molality(guest), 1.0e-10, "gas inventory independence");
      SystemInterface copy = baseline.fluid.clone();
      new ThermodynamicOperations(copy).TPflash();
      assertEquals(baseline.molality(guest), molality(copy, guest), 1.0e-10, "clone equilibrium");
      copy.setTemperature(325.15);
      copy.setPressure(pressure * 1.01);
      new ThermodynamicOperations(copy).TPflash();
      copy.setTemperature(323.15);
      copy.setPressure(pressure);
      new ThermodynamicOperations(copy).TPflash();
      assertEquals(baseline.molality(guest), molality(copy, guest), 1.0e-10, "return to initial state");
      assertEquals(baseline.molality(guest), molality(baseline.fluid, guest), 0.0, "clone preserves original");
    }
  }

  /**
   * Runs an excess-gas flash with one final aqueous kilogram of water and the specified final NaCl molality.
   *
   * @param guest dissolved neutral-gas component name
   * @param temperature source temperature in kelvin
   * @param sourcePressure source total or guest partial pressure in bar
   * @param partialPressure whether the source pressure constrains guest partial pressure
   * @param salt target NaCl molality in mol per kg water
   * @param gasFeedMoles gas reservoir inventory in mol
   * @return inventory-corrected and closure-checked gas/aqueous state
   */
  static State flash(String guest, double temperature, double sourcePressure, boolean partialPressure, double salt,
      double gasFeedMoles) {
    return flash(guest, temperature, sourcePressure, partialPressure, salt, gasFeedMoles, null);
  }

  /**
   * Shares the frozen source-basis flash procedure with a separately labeled, system-local candidate assessment.
   *
   * @param guest dissolved neutral-gas component name
   * @param temperature source temperature in kelvin
   * @param sourcePressure source total or guest partial pressure in bar
   * @param partialPressure whether the source pressure constrains guest partial pressure
   * @param salt target NaCl molality in mol per kg water
   * @param gasFeedMoles gas reservoir inventory in mol
   * @param initializer optional local parameter override applied after initialization and before flashing
   * @return inventory-corrected and closure-checked gas/aqueous state
   */
  static State flash(String guest, double temperature, double sourcePressure, boolean partialPressure, double salt,
      double gasFeedMoles, Consumer<SystemInterface> initializer) {
    double waterFeedMoles = 1.0 / WATER_MOLAR_MASS;
    double pressure = sourcePressure + (partialPressure ? HumidAir.saturationPressureWater(temperature) / 1.0e5 : 0.0);
    for (int iteration = 0; iteration < 30; iteration++) {
      SystemInterface fluid = new SystemElectrolyteCPAstatoil(temperature, pressure);
      fluid.addComponent(guest, gasFeedMoles);
      fluid.addComponent("water", waterFeedMoles);
      if (salt > 0.0) {
        fluid.addComponent("Na+", salt);
        fluid.addComponent("Cl-", salt);
      }
      fluid.setMixingRule(10);
      if (initializer != null) {
        fluid.init(0);
        initializer.accept(fluid);
      }
      fluid.setMultiPhaseCheck(true);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.init(1);
      State result = checkedState(fluid, gasFeedMoles, waterFeedMoles, salt);
      double modelWaterMolarMass = fluid.getPhase(PhaseType.AQUEOUS).getComponent("water").getMolarMass();
      double waterCorrection = (1.0 - result.waterMass) / modelWaterMolarMass;
      double pressureCorrection = partialPressure
          ? sourcePressure - fluid.getPhase(PhaseType.GAS).getComponent(guest).getx() * pressure
          : 0.0;
      if (Math.abs(waterCorrection) * modelWaterMolarMass <= WATER_MASS_TOLERANCE
          && Math.abs(pressureCorrection) <= 1.0e-10) {
        assertEquals(salt, result.saltMolality(), 1.0e-9, "equilibrated salt molality");
        return result;
      }
      waterFeedMoles += waterCorrection;
      pressure += pressureCorrection;
    }
    throw new AssertionError("Final aqueous-water inventory or source pressure did not converge for " + guest);
  }

  /**
   * Checks closure against the actual input inventory, including all phases.
   *
   * @param fluid equilibrated gas/aqueous system
   * @param gasFeed input neutral-gas inventory in mol
   * @param waterFeed input water inventory in mol
   * @param saltFeed input NaCl formula-unit inventory in mol
   * @return state carrying inventory and equilibrium residuals
   */
  private static State checkedState(SystemInterface fluid, double gasFeed, double waterFeed, double saltFeed) {
    assertEquals(2, fluid.getNumberOfPhases(), "gas and aqueous only for these binary gas/brine states");
    assertTrue(fluid.hasPhaseType(PhaseType.GAS) && fluid.hasPhaseType(PhaseType.AQUEOUS));
    PhaseInterface gas = fluid.getPhase(PhaseType.GAS);
    PhaseInterface aqueous = fluid.getPhase(PhaseType.AQUEOUS);
    double[] feed = {gasFeed, waterFeed, saltFeed, saltFeed};
    double balance = 0.0;
    double fugacityResidual = 0.0;
    double charge = 0.0;
    double ionsOutsideAqueous = 0.0;
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      double sum = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        sum += fluid.getPhase(phase).getComponent(component).getNumberOfMolesInPhase();
      }
      balance = Math.max(balance, Math.abs(sum - feed[component]) / Math.max(1.0, feed[component]));
      double ionicCharge = aqueous.getComponent(component).getIonicCharge();
      if (ionicCharge == 0.0) {
        double residual = Math.abs(Math.log(gas.getFugacity(component) / aqueous.getFugacity(component)));
        assertTrue(Double.isFinite(residual), "finite molecular fugacity residual");
        fugacityResidual = Math.max(fugacityResidual, residual);
      } else {
        charge += ionicCharge * aqueous.getComponent(component).getNumberOfMolesInPhase();
        ionsOutsideAqueous += gas.getComponent(component).getNumberOfMolesInPhase();
      }
    }
    assertTrue(balance <= 1.0e-10, "normalized component inventory residual: " + balance);
    assertTrue(fugacityResidual <= 1.0e-8, "molecular log-fugacity residual: " + fugacityResidual);
    assertEquals(0.0, charge, 1.0e-10, "aqueous electroneutrality");
    assertEquals(0.0, ionsOutsideAqueous, 1.0e-30, "ion confinement");
    return new State(fluid, balance, charge, fugacityResidual, ionsOutsideAqueous);
  }

  /**
   * Reads the explicit aqueous-water mass basis through the public component API.
   *
   * @param fluid equilibrated system containing an aqueous phase
   * @param guest dissolved component name
   * @return dissolved guest amount in mol per kg aqueous water
   */
  static double molality(SystemInterface fluid, String guest) {
    PhaseInterface aqueous = fluid.getPhase(PhaseType.AQUEOUS);
    return aqueous.getComponent(guest).getMolalityPerKgWater(aqueous);
  }

  /**
   * Divides each dissolved-gas concentration by its own gas-phase fugacity before comparing salt and water.
   *
   * @param water salt-free companion
   * @param brine saline state
   * @param guest neutral-gas component name
   * @param volumeBasis whether to use concentration per solution volume instead of gas molality
   * @return fugacity-normalized brine-to-water concentration ratio
   */
  static double normalizedRatio(State water, State brine, String guest, boolean volumeBasis) {
    double numerator = volumeBasis ? brine.liquidConcentration(guest) : brine.molality(guest);
    double denominator = volumeBasis ? water.liquidConcentration(guest) : water.molality(guest);
    return (numerator / brine.fugacity(guest)) / (denominator / water.fugacity(guest));
  }

  /**
   * Evaluates the liquid-phase fugacity-over-mole-fraction limit without a finite gas reservoir.
   *
   * @param guest neutral-gas component name
   * @param temperature temperature in kelvin
   * @param pressure reference pressure in bar
   * @param model STATOIL_ECPA or SRK_CPA
   * @param amount dissolved guest amount per mole of water
   * @return Henry constant in bar on the mole-fraction scale
   */
  private static double diluteHenry(String guest, double temperature, double pressure, String model, double amount) {
    SystemInterface fluid = "STATOIL_ECPA".equals(model) ? new SystemElectrolyteCPAstatoil(temperature, pressure)
        : new SystemSrkCPAstatoil(temperature, pressure);
    fluid.addComponent("water", 1.0);
    fluid.addComponent(guest, amount);
    fluid.setMixingRule(10);
    fluid.setForceSinglePhase(PhaseType.AQUEOUS);
    fluid.setBeta(1.0);
    fluid.init(1);
    double result = fluid.getPhase(0).getComponent(guest).getFugacityCoefficient() * pressure;
    assertTrue(Double.isFinite(result) && result > 0.0, "finite infinite-dilution reference");
    return result;
  }

  /**
   * Finds the measured pure-water companion from the same experimental series and temperature.
   *
   * @param references frozen Eucken/Hertzberg source rows
   * @param temperature source temperature in kelvin
   * @return measured pure-water Ostwald coefficient
   */
  static double observedWaterOstwald(List<SourceRow> references, double temperature) {
    for (SourceRow reference : references) {
      if (reference.number("temperature_K") == temperature
          && reference.number("nacl_molality_mol_per_kg_water") == 0.0) {
        return reference.number("ostwald_coefficient");
      }
    }
    throw new AssertionError("Missing measured pure-water control at " + temperature);
  }

  /**
   * Starts an ordered, named-column evidence record.
   *
   * @param point stable source observation identifier
   * @param source bibliographic source identifier
   * @param guest neutral-gas component name
   * @param temperature temperature in kelvin
   * @return mutable named-column record with common source metadata
   */
  static Map<String, Object> record(String point, String source, String guest, double temperature) {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("point_id", point);
    result.put("source_id", source);
    result.put("model", "STATOIL_ECPA");
    result.put("gas", guest);
    result.put("temperature_K", temperature);
    return result;
  }

  /**
   * Adds an observable and its relative residual without asserting model-accuracy acceptance.
   *
   * @param row named-column evidence record
   * @param sourceValue measured or reference-correlation value in the stated observable units
   * @param modelValue calculated value in the same units
   */
  static void observation(Map<String, Object> row, double sourceValue, double modelValue) {
    assertTrue(Double.isFinite(modelValue), "finite model observable");
    row.put("source_value", sourceValue);
    row.put("model_value", modelValue);
    row.put("relative_error_percent", 100.0 * (modelValue / sourceValue - 1.0));
  }

  /**
   * Adds final-state inventory, pressure and equilibrium information to a report row.
   *
   * @param row named-column evidence record
   * @param state checked gas/aqueous state
   * @param guest neutral-gas component name
   */
  static void diagnostics(Map<String, Object> row, State state, String guest) {
    row.put("actual_total_pressure_bara", state.fluid.getPressure());
    row.put("actual_guest_partial_pressure_bara",
        state.fluid.getPhase(PhaseType.GAS).getComponent(guest).getx() * state.fluid.getPressure());
    row.put("actual_guest_fugacity_bara", state.fugacity(guest));
    row.put("actual_nacl_molality", state.saltMolality());
    row.put("aqueous_water_mass_kg", state.waterMass);
    row.put("aqueous_guest_molality", state.molality(guest));
    row.put("normalized_component_balance_residual", state.balance);
    row.put("aqueous_charge_residual_mol", state.charge);
    row.put("molecular_log_fugacity_residual", state.fugacityResidual);
    row.put("ion_moles_outside_aqueous", state.ionsOutsideAqueous);
    row.put("phase_types", "GAS+AQUEOUS");
    row.put("qualification_status", "DIAGNOSTIC_ONLY");
  }

  /**
   * Writes named columns so an empty cell cannot move a water observable into a salt column.
   *
   * @param name output basename beneath the Maven target directory
   * @param rows ordered records sharing one column schema
   * @throws Exception if the detail or summary report cannot be written
   */
  static void writeReport(String name, List<Map<String, Object>> rows) throws Exception {
    writeReport(name, rows, "DIAGNOSTIC_ONLY");
  }

  /**
   * Writes a distinct candidate or diagnostic report while enforcing a consistent explicit qualification label.
   *
   * @param name output basename beneath the Maven target directory
   * @param rows ordered records sharing one column schema
   * @param qualificationStatus common status retained in every detail and summary row
   * @throws Exception if the detail or summary report cannot be written
   */
  static void writeReport(String name, List<Map<String, Object>> rows, String qualificationStatus) throws Exception {
    assertTrue(!rows.isEmpty());
    List<String> columns = new ArrayList<String>(rows.get(0).keySet());
    List<String> lines = new ArrayList<String>();
    lines.add(String.join(",", columns));
    for (Map<String, Object> row : rows) {
      assertEquals(rows.get(0).keySet(), row.keySet(), "consistent named report fields");
      assertEquals(qualificationStatus, row.get("qualification_status"), "consistent qualification status");
      List<String> values = new ArrayList<String>();
      for (String column : columns) {
        String value = String.valueOf(row.get(column));
        assertTrue(!value.contains(",") && !value.contains("\n"), "CSV value requires escaping");
        values.add(value);
      }
      lines.add(String.join(",", values));
    }
    Files.createDirectories(Paths.get("target"));
    Files.write(Paths.get("target", name + ".csv"), lines, StandardCharsets.UTF_8);
    for (String line : lines) {
      logger.info("NEUTRAL_GAS_QUALIFICATION,{},{}", name, line);
    }
    writeAccuracySummary(name, rows, qualificationStatus);
  }

  /**
   * Keeps error statistics separate for each source, model, gas and observable.
   *
   * @param name output basename beneath the Maven target directory
   * @param rows detail records containing finite percentage errors
   * @param qualificationStatus common status already checked against every detail row
   * @throws Exception if the summary report cannot be written
   */
  private static void writeAccuracySummary(String name, List<Map<String, Object>> rows, String qualificationStatus)
      throws Exception {
    Map<String, double[]> groups = new LinkedHashMap<String, double[]>();
    for (Map<String, Object> row : rows) {
      String key = row.get("source_id") + "," + row.get("model") + "," + row.get("gas") + "," + row.get("observable");
      double[] statistics = groups.get(key);
      if (statistics == null) {
        statistics = new double[4];
        groups.put(key, statistics);
      }
      double error = ((Number) row.get("relative_error_percent")).doubleValue();
      statistics[0] += 1.0;
      statistics[1] += error;
      statistics[2] += Math.abs(error);
      statistics[3] = Math.max(statistics[3], Math.abs(error));
    }
    List<String> summary = new ArrayList<String>();
    summary
        .add("source_id,model,gas,observable,point_count,bias_percent,aard_percent,max_absolute_relative_error_percent,"
            + "qualification_status");
    for (Map.Entry<String, double[]> entry : groups.entrySet()) {
      double[] values = entry.getValue();
      summary.add(entry.getKey() + "," + (int) values[0] + "," + values[1] / values[0] + "," + values[2] / values[0]
          + "," + values[3] + "," + qualificationStatus);
    }
    Files.write(Paths.get("target", name + "-summary.csv"), summary, StandardCharsets.UTF_8);
    for (String line : summary) {
      logger.info("NEUTRAL_GAS_QUALIFICATION_SUMMARY,{},{}", name, line);
    }
  }

  /**
   * Loads the frozen, unquoted numerical CSV fixtures while checking their schema and observation identities.
   *
   * @param filename classpath fixture name relative to the benchmark resource directory
   * @return numerical source records in their original order
   * @throws Exception if the fixture cannot be read
   */
  static List<SourceRow> load(String filename) throws Exception {
    InputStream input = NeutralGasBrineQualificationAssessmentTest.class.getResourceAsStream(RESOURCE_ROOT + filename);
    assertNotNull(input, filename);
    List<SourceRow> rows = new ArrayList<SourceRow>();
    Set<String> ids = new HashSet<String>();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
      String header = reader.readLine();
      assertNotNull(header, filename + " header");
      String[] columns = header.split(",", -1);
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.trim().isEmpty()) {
          continue;
        }
        String[] values = line.split(",", -1);
        assertEquals(columns.length, values.length, filename + " source schema");
        Map<String, String> fields = new LinkedHashMap<String, String>();
        for (int index = 0; index < columns.length; index++) {
          fields.put(columns[index], values[index]);
        }
        SourceRow row = new SourceRow(fields);
        assertTrue(ids.add(row.id()), "unique source observation");
        rows.add(row);
      }
    }
    return rows;
  }

  /**
   * One original source observation keyed by its explicit column names.
   *
   * @version 1.0
   */
  static final class SourceRow {
    /** Source fields, including the stable point identifier and original units. */
    private final Map<String, String> fields;

    /**
     * Creates a source row without converting its numerical strings.
     *
     * @param fields ordered source columns and values
     */
    private SourceRow(Map<String, String> fields) {
      this.fields = fields;
    }

    /**
     * Reads the stable observation identity.
     *
     * @return source point identifier
     */
    String id() {
      return value("point_id");
    }

    /**
     * Reads a required source field.
     *
     * @param key source column name
     * @return source string without basis conversion
     */
    String value(String key) {
      String result = fields.get(key);
      assertNotNull(result, key);
      return result;
    }

    /**
     * Parses a finite required numerical field in its original source units.
     *
     * @param key source column name
     * @return finite numerical value
     */
    double number(String key) {
      double result = Double.parseDouble(value(key));
      assertTrue(Double.isFinite(result), "finite source value");
      return result;
    }
  }

  /**
   * Equilibrated gas/aqueous state with its independently checked closure residuals.
   *
   * @version 1.0
   */
  static final class State {
    /** Equilibrated fluid, retained for fugacity and composition retrieval. */
    final SystemInterface fluid;
    /** Final aqueous water mass in kg using the native water component molar mass. */
    private final double waterMass;
    /** Maximum component residual normalized by the larger of one mole and its input inventory. */
    private final double balance;
    /** Net aqueous charge in mole equivalents. */
    private final double charge;
    /** Maximum absolute molecular log-fugacity mismatch between gas and aqueous phases. */
    private final double fugacityResidual;
    /** Total ion inventory outside the aqueous phase, in mol. */
    private final double ionsOutsideAqueous;

    /**
     * Captures the equilibrium state and closure diagnostics.
     *
     * @param fluid equilibrated gas/aqueous fluid
     * @param balance normalized component-balance residual
     * @param charge aqueous charge residual in mole equivalents
     * @param fugacityResidual maximum molecular log-fugacity residual
     * @param ionsOutsideAqueous ion amount outside the aqueous phase in mol
     */
    private State(SystemInterface fluid, double balance, double charge, double fugacityResidual,
        double ionsOutsideAqueous) {
      this.fluid = fluid;
      this.waterMass = fluid.getPhase(PhaseType.AQUEOUS).getComponent("water").getNumberOfMolesInPhase()
          * fluid.getPhase(PhaseType.AQUEOUS).getComponent("water").getMolarMass();
      this.balance = balance;
      this.charge = charge;
      this.fugacityResidual = fugacityResidual;
      this.ionsOutsideAqueous = ionsOutsideAqueous;
    }

    /**
     * Reads dissolved gas on the explicit aqueous-water basis.
     *
     * @param guest neutral-gas component name
     * @return dissolved gas in mol per kg aqueous water
     */
    double molality(String guest) {
      return NeutralGasBrineQualificationAssessmentTest.molality(fluid, guest);
    }

    /**
     * Reads NaCl formula-unit molality from the confined sodium inventory.
     *
     * @return mol NaCl per kg aqueous water, or zero for the salt-free companion
     */
    double saltMolality() {
      PhaseInterface aqueous = fluid.getPhase(PhaseType.AQUEOUS);
      return aqueous.hasComponent("Na+") ? aqueous.getComponent("Na+").getMolalityPerKgWater(aqueous) : 0.0;
    }

    /**
     * Reads gas-phase guest fugacity at the actual equilibrium composition.
     *
     * @param guest neutral-gas component name
     * @return guest fugacity in bar
     */
    double fugacity(String guest) {
      return fluid.getPhase(PhaseType.GAS).getFugacity(guest);
    }

    /**
     * Converts a phase mole fraction to amount concentration with explicitly initialized mass density.
     *
     * @param phaseType gas or aqueous phase selector
     * @param guest neutral-gas component name
     * @return guest concentration in mol per cubic metre of the selected phase
     */
    private double concentration(PhaseType phaseType, String guest) {
      PhaseInterface phase = fluid.getPhase(phaseType);
      phase.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
      return phase.getComponent(guest).getx() * phase.getDensity("kg/m3") / phase.getMolarMass();
    }

    /**
     * Reads the dissolved-gas concentration per actual solution volume.
     *
     * @param guest neutral-gas component name
     * @return dissolved gas in mol per cubic metre of aqueous solution
     */
    double liquidConcentration(String guest) {
      return concentration(PhaseType.AQUEOUS, guest);
    }

    /**
     * Calculates the Ostwald ratio using gas and liquid concentrations at the same temperature.
     *
     * @param guest neutral-gas component name
     * @return dimensionless liquid-to-gas amount-concentration ratio
     */
    double ostwald(String guest) {
      return liquidConcentration(guest) / concentration(PhaseType.GAS, guest);
    }
  }

  /**
   * Retains the Wolff et al. 2026 hydrogen observations and evaluates only the unambiguous pure-water composition.
   *
   * <p>
   * Table 5 labels pressure only as {@code P (bar)}. The calculation therefore records a total-absolute-pressure
   * scenario without relabeling it as a measured hydrogen fugacity. The 3 mol/L NaCl rows remain frozen but are not
   * converted to molality until the preparation density or a gravimetric recipe is available.
   * </p>
   *
   * @throws Exception if a source fixture or output report cannot be read or written
   */
  @Test
  void hydrogenWolff2026HoldoutRetainsPressureAndConcentrationAmbiguities() throws Exception {
    List<SourceRow> references = load("h2_water_nacl_wolff2026.csv");
    assertEquals(32, references.size());
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    List<Map<String, Object>> coupled = new ArrayList<Map<String, Object>>();
    int waterRows = 0;
    int brineRows = 0;
    for (SourceRow reference : references) {
      if ("pure_water".equals(reference.value("solution"))) {
        double pressure = reference.number("reported_pressure_bar");
        int reportStart = report.size();
        int coupledStart = coupled.size();
        if (reference.number("temperature_K") < 298.15) {
          State baseline = flash("hydrogen", reference.number("temperature_K"), pressure, false, 0.0, 10.0);
          Map<String, Object> row = record(reference.id(), reference.id().split("-")[0], "hydrogen",
              reference.number("temperature_K"));
          row.put("observable", "water_molality");
          observation(row, reference.number("h2_molality_mol_per_kg_water"), baseline.molality("hydrogen"));
          diagnostics(row, baseline, "hydrogen");
          report.add(row);
        } else {
          addPressureControl(report, coupled, reference, "hydrogen", pressure, 0.0,
              reference.number("h2_molality_mol_per_kg_water"));
        }
        for (int index = reportStart; index < report.size(); index++) {
          annotateWolff2026(report.get(index), reference, pressure);
        }
        for (int index = coupledStart; index < coupled.size(); index++) {
          annotateWolff2026(coupled.get(index), reference, pressure);
        }
        waterRows++;
      } else {
        assertEquals("NaCl_3_mol_per_L", reference.value("solution"));
        assertEquals(3.0, reference.number("nacl_concentration_mol_per_L"), 0.0);
        brineRows++;
      }
    }
    assertEquals(16, waterRows);
    assertEquals(16, brineRows);
    assertEquals(28, report.size());
    assertEquals(12, coupled.size());
    writeReport("h2-wolff2026-pure-water-pressure-scenario", report);
    writeReport("pitzer-h2-wolff2026-pure-water-pressure-scenario", coupled);
  }

  /**
   * Adds the unresolved source conventions and the modeled fugacity response to a Wolff evidence row.
   *
   * @param row named-column evidence record
   * @param reference frozen Wolff source observation
   * @param pressure reported pressure in bar
   */
  private static void annotateWolff2026(Map<String, Object> row, SourceRow reference, double pressure) {
    row.put("source_role", reference.value("source_role"));
    row.put("source_solution", reference.value("solution"));
    row.put("source_reported_pressure_bar", pressure);
    row.put("source_pressure_label", reference.value("pressure_label"));
    row.put("source_pressure_interpretation", "total_absolute_scenario_only");
    row.put("source_concentration_basis", reference.value("concentration_basis"));
    row.put("source_density_reduction", reference.value("density_reduction"));
    row.put("source_license", reference.value("license"));
    double fugacity = ((Number) row.get("actual_guest_fugacity_bara")).doubleValue();
    row.put("model_guest_fugacity_to_reported_pressure_ratio", fugacity / pressure);
  }

  /**
   * Checks the frozen pressure controls separately from gas-ion calibration data.
   *
   * @throws Exception if source or report access fails
   */
  @Test
  void pressureControls() throws Exception {
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    List<Map<String, Object>> coupled = new ArrayList<Map<String, Object>>();
    List<SourceRow> references = load("gas_water_pressure_controls.csv");
    assertEquals(31, references.size());
    for (SourceRow reference : references) {
      double pressure = reference.number("pressure_original");
      double observed = reference.number("observed_original");
      boolean hydrogen = reference.value("gas").equals("hydrogen");
      double molality = hydrogen ? observed / ((1.0 - observed) * IapwsHenryLaw.WATER_MOLAR_MASS_KG_PER_MOL) : observed;
      double bar = hydrogen ? pressure : pressure * 0.06894757293168;
      addPressureControl(rows, coupled, reference, reference.value("gas"), bar, reference.number("nacl_molality"),
          molality);
    }
    for (SourceRow reference : load("h2_nacl_solubility_elegancy2019.csv")) {
      addPressureControl(rows, coupled, reference, "hydrogen", 10.0 * reference.number("total_pressure_MPa"),
          reference.number("nacl_molality_mol_per_kg_water"), reference.number("h2_molality_mol_per_kg_water"));
    }
    assertEquals(40, coupled.size());
    writeReport("pitzer-gas-pressure-controls", coupled);
    assertEquals(92, rows.size());
    writeReport("neutral-gas-pressure-controls", rows);
  }

  /**
   * Evaluates the frozen McGee et al. Table 1 methane series without refitting either model.
   *
   * <p>
   * The seven water rows and twenty-three brine rows are an independent, high-temperature evaluation. Both the
   * production model and the low-pressure candidate are extrapolated outside their fitted or qualified range and remain
   * diagnostic only.
   *
   * @throws Exception if source or report access fails
   */
  @Test
  void methaneMcGeeHighTemperatureHoldoutIsRetained() throws Exception {
    List<SourceRow> references = load("ch4_nacl_solubility_mcgee1981.csv");
    assertEquals(30, references.size());
    List<Map<String, Object>> report = new ArrayList<Map<String, Object>>();
    int waterRows = 0;
    int brineRows = 0;
    for (SourceRow reference : references) {
      double temperature = reference.number("temperature_K");
      double pressure = reference.number("total_pressure_bara");
      double salt = reference.number("nacl_molality_mol_per_kg_water");
      double measured = reference.number("methane_molality_mol_per_kg_water");
      State baseline = flash("methane", temperature, pressure, false, salt, 10.0);
      State candidate = MethaneNaClCandidateAssessmentTest.candidate(temperature, pressure, false, salt, 10.0);
      for (int index = 0; index < 2; index++) {
        State state = index == 0 ? baseline : candidate;
        Map<String, Object> row = record(reference.id(), "McGee-Susak-Sutton-Haas-1981-Table1", "methane", temperature);
        row.put("model", index == 0 ? "STATOIL_ECPA" : "STATOIL_ECPA_CH4_NACL_LOW_PRESSURE_CANDIDATE");
        row.put("observable", salt == 0.0 ? "pure_water_molality" : "brine_molality");
        row.put("source_role", reference.value("source_role"));
        row.put("source_pressure_basis", "total");
        row.put("source_pressure_bara", pressure);
        row.put("source_nacl_weight_percent", reference.number("nacl_weight_percent"));
        row.put("source_nacl_molality", salt);
        observation(row, measured, state.molality("methane"));
        diagnostics(row, state, "methane");
        report.add(row);
      }
      if (salt == 0.0) {
        waterRows++;
      } else {
        brineRows++;
      }
    }
    assertEquals(7, waterRows);
    assertEquals(23, brineRows);
    assertEquals(60, report.size());
    writeReport("methane-nacl-mcgee1981-holdout", report);
  }

  /**
   * Compares estimates using the source total pressure and the converged gas fugacity.
   *
   * @param rows destination for evidence rows
   * @param coupled destination for experimental SRK/Pitzer results
   * @param source measured observation
   * @param gas canonical neutral species
   * @param pressure absolute pressure in bar
   * @param salt NaCl molality
   * @param measured measured dissolved gas molality
   */
  private static void addPressureControl(List<Map<String, Object>> rows, List<Map<String, Object>> coupled,
      SourceRow source, String gas, double pressure, double salt, double measured) {
    double temperature = source.number("temperature_K");
    State baseline = flash(gas, temperature, pressure, false, salt, 10.0);
    int count = "methane".equals(gas) && salt > 0.0 ? 3 : 2;
    for (int index = 0; index < count; index++) {
      State state = index == 2 ? MethaneNaClCandidateAssessmentTest.candidate(temperature, pressure, false, salt, 10.0)
          : baseline;
      Map<String, Object> row = record(source.id(), source.id().split("-")[0], gas, temperature);
      row.put("observable", salt == 0.0 ? "water_molality" : "brine_molality");
      double estimate = state.molality(gas);
      if (index == 1) {
        row.put("model", "IAPWS_PRESSURE_SALT_SCREEN");
        estimate = PitzerGasSolubilityDiagnostic.estimateGasMolalityInNaCl(gas, temperature, pressure,
            state.fugacity(gas), salt);
      } else if (index == 2) {
        row.put("model", "CH4_MB1952_EXTRAPOLATION");
      }
      observation(row, measured, estimate);
      diagnostics(row, state, gas);
      rows.add(row);
    }
    PitzerGasBrineFlash result = PitzerGasBrineFlash.solve(gas, temperature, pressure, salt);
    if ("hydrogen".equals(gas)) {
      double expected = PitzerGasSolubilityDiagnostic.estimateGasMolalityInNaCl(gas, temperature, pressure,
          result.getFugacityBar(), salt);
      assertEquals(expected, result.getMolality(), 1.0e-9);
    }
    Map<String, Object> row = record(source.id(), source.id().split("-")[0], gas, temperature);
    row.put("model", "SRK_PITZER_EXPERIMENTAL");
    row.put("observable", salt == 0.0 ? "water_molality" : "brine_molality");
    observation(row, measured, result.getMolality());
    row.put("actual_total_pressure_bara", pressure);
    row.put("actual_guest_fugacity_bara", result.getFugacityBar());
    row.put("source_nacl_molality", salt);
    row.put("water_activity", result.getWaterActivity());
    row.put("vapor_water_mole_fraction", result.getVaporWaterMoleFraction());
    row.put("normalized_component_balance_residual", result.getBalanceResidual());
    row.put("molecular_log_fugacity_residual", result.getLogFugacityResidual());
    row.put("qualification_status", "DIAGNOSTIC_ONLY");
    coupled.add(row);
  }

  /** Checks methane salting out at fixed temperature and pressure across the experimental envelope. */
  @Test
  void methanePressureSweep() {
    for (double temperature : new double[] {298.15, 323.15, 373.15, 423.15}) {
      for (double pressure : new double[] {10.0, 50.0, 100.0, 200.0, 300.0}) {
        double previous = Double.POSITIVE_INFINITY;
        double activity = 1.0;
        for (double salt : new double[] {0.0, 1.0, 2.0, 4.0}) {
          PitzerGasBrineFlash state = PitzerGasBrineFlash.solve("methane", temperature, pressure, salt);
          double normalized = state.getMolality() / state.getFugacityBar();
          assertTrue(normalized < previous);
          assertTrue(state.getWaterActivity() < activity);
          assertTrue(state.getLogFugacityResidual() <= 1.0e-8);
          assertTrue(state.getBalanceResidual() <= 1.0e-10);
          previous = normalized;
          activity = state.getWaterActivity();
        }
      }
    }
  }
}
