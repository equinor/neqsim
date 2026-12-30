package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Application-level checks of CPA-MM: pure water, the salt-free limit, gas-oil-brine equilibrium and gas hydrate in
 * brine against measurements.
 */
public class SystemElectrolyteCPAMMApplicationTest extends neqsim.NeqSimTest {
  private static final double WATER_MOLAR_MASS = 0.01801528;
  private static final String HYDRATE_DATA = "/data/chemistry_benchmarks/pitzer_co2_hydrate_dissociation.csv";

  /**
   * The vapour pressure of pure water must follow IAPWS-95. With the Carnahan-Starling radial distribution function and
   * the simplified-CPA parameters it was 12 to 15 % low.
   *
   * @throws Exception if the bubble point calculation fails
   */
  @Test
  @DisplayName("pure water vapour pressure is within 3 % of IAPWS-95")
  public void pureWaterVapourPressure() throws Exception {
    double[] temperature = {278.15, 298.15, 313.15, 373.15, 473.15};
    double[] iapwsPressure = {0.008726, 0.03170, 0.07385, 1.01418, 15.549};
    for (int i = 0; i < temperature.length; i++) {
      SystemInterface water = new SystemElectrolyteCPAMM(temperature[i], iapwsPressure[i]);
      water.addComponent("water", 1.0);
      water.setMixingRule(10);
      new ThermodynamicOperations(water).bubblePointPressureFlash(false);
      assertEquals(iapwsPressure[i], water.getPressure(), 0.03 * iapwsPressure[i],
          "water vapour pressure at " + temperature[i] + " K");
    }
  }

  /**
   * Without ions the model must return the gas-water equilibrium of SRK-CPA.
   */
  @Test
  @DisplayName("salt-free gas-water equilibrium equals SRK-CPA")
  public void saltFreeLimitEqualsCpa() {
    SystemInterface cpa = gasWater(new SystemSrkCPAstatoil(313.15, 50.0), 0.0);
    SystemInterface mm = gasWater(new SystemElectrolyteCPAMM(313.15, 50.0), 0.0);
    double cpaWater = cpa.getPhase(PhaseType.GAS).getComponent("water").getx();
    double mmWater = mm.getPhase(PhaseType.GAS).getComponent("water").getx();
    assertEquals(cpaWater, mmWater, 1.0e-6 * cpaWater, "water in gas");
    double cpaMethane = cpa.getPhase(PhaseType.AQUEOUS).getComponent("methane").getx();
    double mmMethane = mm.getPhase(PhaseType.AQUEOUS).getComponent("methane").getx();
    assertEquals(cpaMethane, mmMethane, 1.0e-6 * cpaMethane, "methane in water");
  }

  /**
   * 10 wt% NaCl (1.9 mol/kg) lowers the water content of the gas by the water activity and salts out methane. A
   * Setchenow constant of 0.12 to 0.13 kg/mol corresponds to a methane solubility ratio of 0.57 to 0.59.
   */
  @Test
  @DisplayName("NaCl lowers water in gas and methane in brine")
  public void saltEffectOnGasWaterEquilibrium() {
    SystemInterface fresh = gasWater(new SystemElectrolyteCPAMM(313.15, 50.0), 0.0);
    SystemInterface brine = gasWater(new SystemElectrolyteCPAMM(313.15, 50.0), 10.0 / 90.0 / 0.05844);
    double waterRatio = brine.getPhase(PhaseType.GAS).getComponent("water").getx()
        / fresh.getPhase(PhaseType.GAS).getComponent("water").getx();
    double methaneRatio = brine.getPhase(PhaseType.AQUEOUS).getComponent("methane").getx()
        / fresh.getPhase(PhaseType.AQUEOUS).getComponent("methane").getx();
    assertEquals(0.933, waterRatio, 0.01, "water in gas relative to salt-free");
    assertEquals(0.55, methaneRatio, 0.07, "methane in brine relative to salt-free");
  }

  /**
   * A gas-oil-brine feed with MEG must give three phases with equal fugacities and all ions in the aqueous phase.
   */
  @Test
  @DisplayName("gas, oil and MEG brine: three phases in equilibrium, ions in the aqueous phase")
  public void gasOilBrineWithMeg() {
    SystemInterface fluid = new SystemElectrolyteCPAMM(278.15, 100.0);
    fluid.addComponent("methane", 40.0);
    fluid.addComponent("ethane", 4.0);
    fluid.addComponent("propane", 2.0);
    fluid.addComponent("n-heptane", 4.0);
    fluid.addComponent("nC10", 4.0);
    fluid.addComponent("water", 1.0 / WATER_MOLAR_MASS);
    fluid.addComponent("MEG", 0.3 / 0.7 / 0.06207);
    fluid.addComponent("Na+", 0.03 / 0.97 / 0.05844);
    fluid.addComponent("Cl-", 0.03 / 0.97 / 0.05844);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();

    assertEquals(3, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL));
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
    for (String component : new String[] {"methane", "n-heptane", "water", "MEG"}) {
      double reference = fluid.getPhase(0).getFugacity(component);
      for (int phase = 1; phase < 3; phase++) {
        assertEquals(reference, fluid.getPhase(phase).getFugacity(component), 1.0e-5 * reference,
            "fugacity of " + component + " in phase " + phase);
      }
    }
    assertTrue(fluid.getPhase(PhaseType.GAS).getComponent("Na+").getx() < 1.0e-20);
    assertTrue(fluid.getPhase(PhaseType.OIL).getComponent("Cl-").getx() < 1.0e-20);
  }

  /**
   * Hydrate temperatures of natural gas: equal to SRK-CPA without salt, lowered by NaCl and by MEG.
   *
   * @throws Exception if a hydrate calculation fails
   */
  @Test
  @DisplayName("natural gas hydrate temperature with NaCl and MEG")
  public void naturalGasHydrateTemperature() throws Exception {
    double cpa = naturalGasHydrate(new SystemSrkCPAstatoil(283.15, 100.0), 0.0, 0.0);
    double fresh = naturalGasHydrate(new SystemElectrolyteCPAMM(283.15, 100.0), 0.0, 0.0);
    double brine = naturalGasHydrate(new SystemElectrolyteCPAMM(283.15, 100.0), 0.0, 10.0);
    double megBrine = naturalGasHydrate(new SystemElectrolyteCPAMM(283.15, 100.0), 20.0, 5.0);
    assertEquals(cpa, fresh, 0.01, "salt-free hydrate temperature equals SRK-CPA");
    assertEquals(21.26, fresh, 0.2);
    assertEquals(16.51, brine, 0.3);
    assertEquals(11.97, megBrine, 0.3);
  }

  /**
   * Measured CO2 hydrate dissociation temperatures in NaCl and mixed chloride brines (Burgass et al. 2023; Jibril et
   * al. 2025). No parameter is fitted to these data.
   *
   * @throws Exception if the data cannot be read or a hydrate calculation fails
   */
  @Test
  @DisplayName("CO2 hydrate temperature in brine against 57 measurements")
  public void co2HydrateInBrineAgainstMeasurements() throws Exception {
    Map<String, double[]> statistics = new LinkedHashMap<String, double[]>();
    int withinOneKelvin = 0;
    int points = 0;
    InputStream stream = getClass().getResourceAsStream(HYDRATE_DATA);
    BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    try {
      String line;
      while ((line = reader.readLine()) != null) {
        if (line.startsWith("#") || line.startsWith("source") || line.trim().isEmpty()) {
          continue;
        }
        String[] field = line.split(",");
        double measured = Double.parseDouble(field[7]);
        double deviation = co2Hydrate(field, measured) - measured;
        double[] entry = statistics.get(field[1]);
        if (entry == null) {
          entry = new double[1];
          statistics.put(field[1], entry);
        }
        entry[0] = Math.max(entry[0], Math.abs(deviation));
        points++;
        if (Math.abs(deviation) <= 1.0) {
          withinOneKelvin++;
        }
      }
    } finally {
      reader.close();
    }
    assertEquals(57, points);
    assertTrue(statistics.get("NaCl5")[0] < 0.4, "5 wt% NaCl: " + statistics.get("NaCl5")[0]);
    assertTrue(statistics.get("NaCl10")[0] < 0.4, "10 wt% NaCl: " + statistics.get("NaCl10")[0]);
    assertTrue(statistics.get("NaCl15")[0] < 1.2, "15 wt% NaCl: " + statistics.get("NaCl15")[0]);
    assertTrue(statistics.get("Brine2")[0] < 1.0, "11.8 wt% mixed brine: " + statistics.get("Brine2")[0]);
    assertTrue(statistics.get("Brine6")[0] < 3.2, "27.3 wt% mixed brine: " + statistics.get("Brine6")[0]);
    assertTrue(withinOneKelvin >= 40, "points within 1 K: " + withinOneKelvin + " of 57 (43 on 2026-11-29)");
  }

  /**
   * Flash methane 40 mol with 1 kg water and NaCl.
   *
   * @param fluid empty fluid at the flash temperature and pressure
   * @param molality NaCl molality in mol/kg water
   * @return the flashed fluid
   */
  private static SystemInterface gasWater(SystemInterface fluid, double molality) {
    fluid.addComponent("methane", 40.0);
    fluid.addComponent("water", 1.0 / WATER_MOLAR_MASS);
    if (molality > 0.0) {
      fluid.addComponent("Na+", molality);
      fluid.addComponent("Cl-", molality);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    return fluid;
  }

  /**
   * Hydrate temperature of a methane-ethane-propane gas with 1 kg water.
   *
   * @param fluid empty fluid at the start temperature and the pressure
   * @param megWeightPercent MEG as weight percent of water and MEG
   * @param saltWeightPercent NaCl as weight percent of water and NaCl
   * @return hydrate temperature in degrees Celsius
   * @throws Exception if the hydrate calculation fails
   */
  private static double naturalGasHydrate(SystemInterface fluid, double megWeightPercent, double saltWeightPercent)
      throws Exception {
    fluid.addComponent("methane", 40.0);
    fluid.addComponent("ethane", 4.0);
    fluid.addComponent("propane", 2.0);
    fluid.addComponent("water", 1.0 / WATER_MOLAR_MASS);
    if (megWeightPercent > 0.0) {
      fluid.addComponent("MEG", megWeightPercent / (100.0 - megWeightPercent) / 0.06207);
    }
    if (saltWeightPercent > 0.0) {
      double moles = saltWeightPercent / (100.0 - saltWeightPercent) / 0.05844;
      fluid.addComponent("Na+", moles);
      fluid.addComponent("Cl-", moles);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    return fluid.getTemperature("C");
  }

  /**
   * Hydrate temperature of excess CO2 over the brine of one data row.
   *
   * @param field columns of the data row: water and salt mass parts in columns 2 to 6, pressure in MPa in column 8
   * @param startTemperature start temperature in kelvin
   * @return hydrate temperature in kelvin
   * @throws Exception if the hydrate calculation fails
   */
  private static double co2Hydrate(String[] field, double startTemperature) throws Exception {
    double waterMass = Double.parseDouble(field[2]) / 100.0;
    double sodium = Double.parseDouble(field[3]) / 100.0 / 0.05844;
    double potassium = Double.parseDouble(field[4]) / 100.0 / 0.07455;
    double calcium = Double.parseDouble(field[5]) / 100.0 / 0.11098;
    double magnesium = Double.parseDouble(field[6]) / 100.0 / 0.09521;
    SystemInterface fluid = new SystemElectrolyteCPAMM(startTemperature + 2.0, 10.0 * Double.parseDouble(field[8]));
    fluid.addComponent("CO2", 10.0 * waterMass);
    fluid.addComponent("water", waterMass / WATER_MOLAR_MASS);
    if (sodium > 0.0) {
      fluid.addComponent("Na+", sodium);
    }
    if (potassium > 0.0) {
      fluid.addComponent("K+", potassium);
    }
    if (calcium > 0.0) {
      fluid.addComponent("Ca++", calcium);
    }
    if (magnesium > 0.0) {
      fluid.addComponent("Mg++", magnesium);
    }
    fluid.addComponent("Cl-", sodium + potassium + 2.0 * calcium + 2.0 * magnesium);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    new ThermodynamicOperations(fluid).hydrateFormationTemperature();
    return fluid.getTemperature();
  }
}
