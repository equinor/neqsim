package neqsim.standards.gasquality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.flare.Flare;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.database.NeqSimDataBase;

/** Tests ISO 6976 for components that have another name than in the standard, or that the standard does not list. */
class Iso6976UnlistedComponentTest {
  private static final String GCV = "SuperiorCalorificValue";
  private static final String LCV = "InferiorCalorificValue";

  /** A trace component must not change the result through its place in the list, in both editions. */
  @Test
  void resultDoesNotDependOnComponentOrder() {
    for (String trace : new String[] {"CO", "COS", "SO2", "MEG", "TEG", "mercury", "nC11", "nC12"}) {
      for (boolean use2016 : new boolean[] {false, true}) {
        Standard_ISO6976 clean = calculate(naturalGas(null, 0.0, 0), use2016, "volume");
        Standard_ISO6976 last = calculate(naturalGas(trace, 1.0e-4, 5), use2016, "volume");
        for (int position : new int[] {0, 2}) {
          Standard_ISO6976 moved = calculate(naturalGas(trace, 1.0e-4, position), use2016, "volume");
          for (String value : new String[] {GCV, LCV, "SuperiorWobbeIndex", "RelativeDensity", "MolarMass"}) {
            assertEquals(last.getValue(value), moved.getValue(value), 1.0e-9 * last.getValue(value), trace + value);
          }
        }
        assertEquals(39874.0, clean.getValue(GCV), 2.0);
        assertEquals(clean.getValue(GCV), last.getValue(GCV), 1.0e-3 * clean.getValue(GCV), trace);
      }
    }
  }

  /** The syngas of the issue, with reference values calculated by hand from the ISO 6976 table. */
  @Test
  void syngasWithCarbonMonoxide() {
    for (boolean use2016 : new boolean[] {false, true}) {
      Standard_ISO6976 iso = calculate(
          fluid("hydrogen", 0.45, "CO", 0.35, "CO2", 0.12, "methane", 0.03, "nitrogen", 0.05), use2016, "volume");
      assertEquals(10770.0, iso.getValue(GCV), 10.0);
      assertEquals(0.617, iso.getValue("RelativeDensity"), 1.0e-3);
      assertEquals(13710.0, iso.getValue("SuperiorWobbeIndex"), 20.0);
      assertTrue(iso.getComponentsNotDefinedByStandard().isEmpty());
    }
  }

  /** The names in both tables must be NeqSim names, otherwise a listed component is not found. */
  @Test
  void tableNamesAreNeqSimNames() throws Exception {
    // These names are only in the extended component database, or are a second name of a listed component.
    List<String> exceptions = Arrays.asList("allene", "1,2-butadiene", "1,3-butadiene", "acetylene", "methanethiol",
        "iC5");
    for (String table : new String[] {"ISO6976constants", "ISO6976constants2016"}) {
      List<String> names = new ArrayList<>();
      try (NeqSimDataBase database = new NeqSimDataBase();
          ResultSet rows = database.getResultSet("SELECT ComponentName FROM " + table)) {
        while (rows.next()) {
          names.add(rows.getString(1));
        }
      }
      assertEquals(56, names.size(), table);
      names.removeAll(exceptions);
      for (String name : names) {
        assertTrue(NeqSimDataBase.hasComponent(name), table + ": " + name);
      }
    }
  }

  /**
   * Estimated heating values against formation enthalpies from the NIST WebBook (ideal gas, 25 degC), and for
   * n-undecane against the step of 657.6 kJ/mol for each CH2 group.
   */
  @Test
  void estimatedHeatingValuesOfFuelsOutsideTheStandard() {
    Map<String, Double> reference = new LinkedHashMap<>();
    reference.put("nC11", 6957.8);
    reference.put("ethanol", 1277.7);
    reference.put("MEG", 1118.1);
    reference.put("DEG", 2212.0);
    reference.put("TEG", 3327.3);
    reference.put("acetone", 1688.9);
    reference.put("naphthalene", 5053.0);
    for (Map.Entry<String, Double> entry : reference.entrySet()) {
      Standard_ISO6976 iso = calculate(fluid(entry.getKey(), 1.0), false, "molar");
      iso.setEnergyRefT(25.0);
      assertEquals(entry.getValue(), iso.getValue(LCV), 0.03 * entry.getValue(), entry.getKey());
      assertEquals(Arrays.asList(entry.getKey()), iso.getComponentsNotDefinedByStandard());
      assertTrue(iso.getComponentsWithoutHeatingValue().isEmpty());
    }
    // Acetic acid has a formation enthalpy with a source, which gives the exact value: 2 C + 4 H - 433 kJ/mol.
    Standard_ISO6976 aceticAcid = calculate(fluid("acetic acid", 1.0), false, "molar");
    double formationEnthalpy = aceticAcid.getThermoSystem().getPhase(0).getComponent(0)
        .getIdealGasEnthalpyOfFormation();
    assertEquals(2 * 393.51 + 4 * 120.91 + formationEnthalpy / 1000.0, aceticAcid.getValue(LCV), 1.0e-6);
  }

  /** The difference between superior and inferior value is the condensation heat of the water that is formed. */
  @Test
  void superiorValueCountsTheWaterFormed() {
    Standard_ISO6976 iso = calculate(fluid("nC11", 1.0), false, "molar");
    assertEquals(12 * 44.433, iso.getValue(GCV) - iso.getValue(LCV), 1.0e-6);
  }

  /** Components that can not burn have no heating value, but still count in the density. */
  @Test
  void inertComponentsKeepTheirMolarMass() {
    Map<String, Double> molarMass = new LinkedHashMap<>();
    molarMass.put("mercury", 200.6);
    molarMass.put("N2O", 44.013);
    molarMass.put("SF6", 146.0);
    for (Map.Entry<String, Double> entry : molarMass.entrySet()) {
      for (boolean use2016 : new boolean[] {false, true}) {
        Standard_ISO6976 iso = calculate(fluid(entry.getKey(), 1.0), use2016, "volume");
        assertEquals(0.0, iso.getValue(GCV), 0.0, entry.getKey());
        assertEquals(entry.getValue(), iso.getValue("MolarMass"), 0.01, entry.getKey());
        assertEquals(1.0, iso.getValue("CompressionFactor"), 0.0, entry.getKey());
        assertEquals(Arrays.asList(entry.getKey()), iso.getComponentsNotDefinedByStandard());
        assertTrue(iso.getComponentsWithoutHeatingValue().isEmpty(), entry.getKey());
      }
    }
  }

  /** A component that may burn, but can not be estimated, is reported and does not disturb the rest. */
  @Test
  void unknownHeatingValueIsReported() {
    SystemInterface gas = fluid("R134a", 0.01, "methane", 0.99);
    for (boolean use2016 : new boolean[] {false, true}) {
      Standard_ISO6976 iso = calculate(gas, use2016, "molar");
      assertEquals(Arrays.asList("R134a"), iso.getComponentsWithoutHeatingValue());
      assertEquals(Arrays.asList("R134a"), iso.getComponentsNotDefinedByStandard());
      assertEquals(0.99 * 891.5, iso.getValue(GCV), 0.1);
      assertEquals(0.99 * 16.043 + 0.01 * 102.032, iso.getValue("MolarMass"), 0.001);
    }
  }

  /** Names of the same substance use the row of the standard. */
  @Test
  void otherNamesOfListedSubstances() {
    double hydrogen = calculate(fluid("hydrogen", 1.0), false, "molar").getValue(GCV);
    Standard_ISO6976 para = calculate(fluid("para-hydrogen", 1.0), false, "molar");
    assertEquals(hydrogen, para.getValue(GCV), 0.0);
    assertTrue(para.getComponentsNotDefinedByStandard().isEmpty());
  }

  /** TBP and plus fractions use their own molar mass for both density and heating value. */
  @Test
  void fractionsUseTheirOwnMolarMass() {
    SystemInterface gas = new SystemSrkEos(288.15, 1.01325);
    gas.addTBPfraction("C8", 0.05, 0.114231, 0.70);
    gas.addPlusFraction("C20", 0.05, 0.2825, 0.85);
    gas.addComponent("methane", 0.90);
    gas.setMixingRule("classic");
    gas.init(0);
    for (boolean use2016 : new boolean[] {false, true}) {
      Standard_ISO6976 iso = calculate(gas, use2016, "molar");
      assertEquals(0.9 * 16.043 + 0.05 * 114.231 + 0.05 * 282.5, iso.getValue("MolarMass"), 0.01);
      // n-octane from the table and C20H42 with 30.5 moles of O2 at the 409.2 kJ/mol of n-decane.
      assertEquals(0.9 * 802.69 + 0.05 * 5116.73 + 0.05 * 30.5 * 409.25, iso.getValue(LCV), 1.0);
      assertEquals(2, iso.getComponentsNotDefinedByStandard().size());
    }
  }

  /** The flare must see the heat of fuels that had another name in the standard. */
  @Test
  void flareHeatOfEthyleneAndSyngas() {
    assertEquals(655.0, flareHeatMegawatt(fluid("ethylene", 1.0)), 1.0);
    assertEquals(257.2, flareHeatMegawatt(fluid("hydrogen", 0.6, "CO", 0.3, "nitrogen", 0.1)), 0.5);
    assertEquals(661.0, flareHeatMegawatt(naturalGas("CO", 1.0e-5, 0)), 1.0);
  }

  /** A normal gas has nothing to report. */
  @Test
  void listedComponentsAreNotReported() {
    Standard_ISO6976 iso = calculate(naturalGas(null, 0.0, 0), true, "volume");
    assertTrue(iso.getComponentsNotDefinedByStandard().isEmpty());
    assertTrue(iso.getComponentsWithoutHeatingValue().isEmpty());
    assertFalse(iso.getValue(GCV) < 39000.0);
  }

  /**
   * Calculates the heat of a flare that burns 50 tonnes per hour.
   *
   * @param gas gas to burn
   * @return heat in MW
   */
  private static double flareHeatMegawatt(SystemInterface gas) {
    Stream stream = new Stream("gas", gas);
    stream.setFlowRate(50000.0, "kg/hr");
    stream.run();
    Flare flare = new Flare("flare", stream);
    flare.run();
    return flare.getHeatDuty("MW");
  }

  /**
   * Runs ISO 6976 at 15/15 degC.
   *
   * @param gas gas to calculate
   * @param use2016 true for the 2016 edition
   * @param basis volume, mass or molar
   * @return the calculated standard
   */
  private static Standard_ISO6976 calculate(SystemInterface gas, boolean use2016, String basis) {
    Standard_ISO6976 iso = use2016 ? new Standard_ISO6976_2016(gas, 15.0, 15.0, basis)
        : new Standard_ISO6976(gas, 15.0, 15.0, basis);
    iso.calculate();
    return iso;
  }

  /**
   * Creates a natural gas with one trace component.
   *
   * @param trace name of the trace component, or null for none
   * @param fraction mole fraction of the trace component, taken from methane
   * @param position place of the trace component in the list
   * @return the gas
   */
  private static SystemInterface naturalGas(String trace, double fraction, int position) {
    List<Object> gas = new ArrayList<>(Arrays.<Object>asList("methane", 0.90 - fraction, "ethane", 0.06, "propane",
        0.02, "CO2", 0.01, "nitrogen", 0.01));
    if (trace != null) {
      gas.addAll(2 * position, Arrays.<Object>asList(trace, fraction));
    }
    return fluid(gas.toArray());
  }

  /**
   * Creates a fluid.
   *
   * @param composition names and mole fractions, one after the other
   * @return the fluid
   */
  private static SystemInterface fluid(Object... composition) {
    SystemInterface fluid = new SystemSrkEos(288.15, 1.01325);
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], (Double) composition[i + 1]);
    }
    fluid.setMixingRule("classic");
    fluid.init(0); // Normalizes the mole fractions that the standard reads.
    return fluid;
  }
}
