package neqsim.process.equipment.membrane;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/** Unit test for MembraneSeparator. */
class MembraneSeparatorTest extends neqsim.NeqSimTest {
  ProcessSystem processOps;
  MembraneSeparator membrane;
  StreamInterface inlet;

  @BeforeEach
  public void setUp() {
    SystemSrkEos system = new SystemSrkEos(298.0, 10.0);
    system.addComponent("methane", 90.0);
    system.addComponent("CO2", 10.0);
    system.setMixingRule(2);

    inlet = new Stream("feed", system);
    inlet.setFlowRate(1.0, "kg/sec");

    membrane = new MembraneSeparator("membrane", inlet);
    membrane.setPermeateFraction("CO2", 0.5);
    membrane.setDefaultPermeateFraction(0.1);

    processOps = new ProcessSystem();
    processOps.add(inlet);
    processOps.add(membrane);
    processOps.add(membrane.getPermeateStream());
    processOps.add(membrane.getRetentateStream());
  }

  @Test
  void massBalance() {
    processOps.run();
    double in = inlet.getMolarRate();
    double out = membrane.getPermeateStream().getMolarRate() + membrane.getRetentateStream().getMolarRate();
    assertEquals(in, out, 1e-6);
  }

  @Test
  void compositionChange() {
    processOps.run();
    double xCO2Feed = inlet.getFluid().getPhase(0).getComponent("CO2").getz();
    double xCO2Perm = membrane.getPermeateStream().getFluid().getPhase(0).getComponent("CO2").getz();
    double xCO2Ret = membrane.getRetentateStream().getFluid().getPhase(0).getComponent("CO2").getz();
    // Permeate should have higher CO2 fraction
    assertTrue(xCO2Perm > xCO2Feed);
    // Retentate should have lower CO2 fraction
    assertTrue(xCO2Ret < xCO2Feed);
  }

  @Test
  void permeabilityModel() {
    MembraneSeparator mem2 = new MembraneSeparator("perm", inlet);
    mem2.clearPermeateFractions();
    mem2.setMembraneArea(10.0);
    mem2.setPermeability("CO2", 5e-6);
    mem2.setPermeability("methane", 1e-6);
    mem2.setPermeatePressure(1.5, "bara");

    ProcessSystem proc = new ProcessSystem();
    proc.add(inlet);
    proc.add(mem2);
    proc.add(mem2.getPermeateStream());
    proc.add(mem2.getRetentateStream());
    proc.run();

    double in = inlet.getMolarRate();
    double out = mem2.getPermeateStream().getMolarRate() + mem2.getRetentateStream().getMolarRate();
    assertEquals(in, out, 1e-6);
    double xCO2Perm = mem2.getPermeateStream().getFluid().getPhase(0).getComponent("CO2").getx();
    double xCO2Feed = inlet.getFluid().getPhase(0).getComponent("CO2").getx();
    assertTrue(xCO2Perm > xCO2Feed);
  }

  /**
   * Creates the membrane of NeqSim-Colab issue 770: 1000 kmol/h gas with 10 % CO2 at 60 bara and 40 °C.
   *
   * @param area membrane area in m2
   * @param permeatePressure permeate pressure in bara
   * @return membrane that has not been run
   */
  private static MembraneSeparator gasMembrane(double area, double permeatePressure) {
    SystemSrkEos gas = new SystemSrkEos(313.15, 60.0);
    gas.addComponent("CO2", 0.10);
    gas.addComponent("methane", 0.80);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("nitrogen", 0.02);
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(1000.0 / 3.6, "mole/sec");
    feed.run();
    MembraneSeparator unit = new MembraneSeparator("membrane", feed);
    unit.setMembraneArea(area);
    unit.setPermeability("CO2", 100.0, "GPU");
    unit.setPermeability("methane", 1.67e-9);
    unit.setPermeability("ethane", 6.0e-10);
    unit.setPermeability("nitrogen", 1.5e-9);
    unit.setPermeatePressure(permeatePressure, "bara");
    return unit;
  }

  /**
   * Compares with a separate cross-flow calculation in Python.
   *
   * @param pressure permeate pressure in bara
   * @param permeate permeate flow in kmol/h
   * @param permeateCo2 mole fraction of CO2 in the permeate
   * @param productCo2 mole fraction of CO2 in the retentate
   */
  @ParameterizedTest
  @CsvSource({"1.5, 76.5, 0.596, 0.0589", "5.0, 60.8, 0.514, 0.0732"})
  void crossFlowWithPermeatePressure(double pressure, double permeate, double permeateCo2, double productCo2) {
    MembraneSeparator unit = gasMembrane(1000.0, pressure);
    unit.run();
    assertEquals(permeate, unit.getPermeateStream().getFlowRate("mole/sec") * 3.6, 0.01 * permeate);
    assertEquals(permeateCo2, unit.getPermeateStream().getFluid().getComponent("CO2").getz(), 0.01 * permeateCo2);
    assertEquals(productCo2, unit.getRetentateStream().getFluid().getComponent("CO2").getz(), 0.01 * productCo2);
    assertEquals(permeate / 1000.0, unit.getStageCut(), 1e-3);
    assertEquals(permeate * permeateCo2 / 100.0, unit.getPermeateRecovery("CO2"), 0.01);
    assertEquals(pressure, unit.getPermeateStream().getPressure("bara"), 1e-9);
    assertEquals(60.0, unit.getRetentateStream().getPressure("bara"), 1e-9);
    assertEquals(0.0, unit.getMassBalance("kg/hr"), 1e-6);

    double feedEnthalpy = unit.getInletStream().getFluid().getEnthalpy();
    double outEnthalpy = unit.getPermeateStream().getFluid().getEnthalpy()
        + unit.getRetentateStream().getFluid().getEnthalpy();
    assertEquals(feedEnthalpy, outEnthalpy, 1.0, "enthalpy in W");
    assertTrue(unit.getRetentateStream().getTemperature("C") < 39.0, "the expanded gas cools");

    Compressor compressor = new Compressor("recompression", unit.getPermeateStream());
    compressor.setOutletPressure(60.0, "bara");
    compressor.run();
    assertTrue(compressor.getPower("kW") > 100.0);
  }

  @Test
  void fluxFollowsTheDifferenceInPartialPressure() {
    MembraneSeparator small = gasMembrane(0.01, 5.0);
    small.run();
    double co2 = small.getPermeateStream().getFluid().getComponent("CO2").getz();
    double flux = small.getPermeateStream().getFluid().getComponent("CO2").getNumberOfmoles() / 0.01;
    assertEquals(3.35e-8 * (60.0e5 * 0.10 - 5.0e5 * co2), flux, 1e-3 * flux);

    MembraneSeparator equal = gasMembrane(1000.0, 60.0);
    equal.run();
    assertEquals(0.0, equal.getStageCut(), 1e-9);
    assertEquals(0.10, equal.getRetentateStream().getFluid().getComponent("CO2").getz(), 1e-9);
  }

  @Test
  void impossibleInputIsRefused() {
    assertThrows(IllegalArgumentException.class, () -> membrane.setPermeateFraction("CO2", 90.0));
    assertThrows(IllegalArgumentException.class, () -> membrane.setPermeability("CO2", -1.0));
    assertThrows(IllegalArgumentException.class, () -> membrane.setPermeability("CO2", 1.0, "barrer"));
    membrane.setPermeateFraction("C02", 0.5);
    assertThrows(IllegalArgumentException.class, () -> membrane.run());
    MembraneSeparator noPressure = new MembraneSeparator("no pressure", inlet);
    noPressure.setMembraneArea(10.0);
    noPressure.setPermeability("CO2", 1e-8);
    assertThrows(IllegalStateException.class, () -> noPressure.run());
  }

  /** Nonphysical pressures must be rejected before a flash or a change to an outlet. */
  @Test
  void nonphysicalPressuresAreRefused() {
    assertThrows(IllegalArgumentException.class, () -> membrane.setPressureDrop(Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class, () -> membrane.setPermeatePressure(Double.POSITIVE_INFINITY, "bara"));
    membrane.setPressureDrop(inlet.getPressure("bara"));
    assertThrows(IllegalArgumentException.class, () -> membrane.run());
    membrane.setPressureDrop(inlet.getPressure("bara") + 1.0);
    assertThrows(IllegalArgumentException.class, () -> membrane.run());
  }

  @Test
  void membraneInProcessJson() {
    String json = ("{'fluid':{'model':'SRK','temperature':313.15,'pressure':60.0,'mixingRule':'classic',"
        + "'components':{'CO2':0.10,'methane':0.80,'ethane':0.08,'nitrogen':0.02}},'process':["
        + "{'type':'Stream','name':'feed','properties':{'flowRate':[277.7777778,'mole/sec']}},"
        + "{'type':'MembraneSeparator','name':'M1','inlet':'feed','properties':{'membraneArea':1000.0,"
        + "'permeatePressure':[1.5,'bara'],'permeabilities':{'CO2':3.35e-8,'methane':1.67e-9,'ethane':6.0e-10,"
        + "'nitrogen':1.5e-9}}}]}").replace('\'', '"');
    ProcessSystem process = ProcessSystem.fromJsonAndRun(json).getProcessSystem();
    MembraneSeparator unit = (MembraneSeparator) process.getUnit("M1");
    assertEquals(0.0589, unit.getRetentateStream().getFluid().getComponent("CO2").getz(), 0.0006);
    assertTrue(process.getReport_json().contains("permeate recovery CO2"));

    ProcessSystem copy = ProcessSystem.fromJsonAndRun(process.toJson()).getProcessSystem();
    assertEquals(unit.getStageCut(), ((MembraneSeparator) copy.getUnit("M1")).getStageCut(), 1e-9);

    String wrong = json.replace("3.35e-8", "-1.0");
    assertTrue(ProcessSystem.fromJsonAndRun(wrong).toJson().contains("INVALID_MEMBRANE_VALUE"));
  }
}
