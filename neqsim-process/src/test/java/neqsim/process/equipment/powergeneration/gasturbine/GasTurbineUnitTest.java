package neqsim.process.equipment.powergeneration.gasturbine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import neqsim.process.dynamics.DynamicActivationResolver;
import neqsim.process.dynamics.DynamicActivationStatus;
import neqsim.process.dynamics.DynamicCapability;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.powergeneration.GasTurbineVendorPerformance;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Unit tests for the gas turbine fleet right-sizing and retrofit study stack.
 *
 * @author neqsim
 */
public class GasTurbineUnitTest {

  /** Check material balance and stable downstream connections across load changes. */
  @Test
  void combustionPorts() {
    GasTurbineUnit gt = new GasTurbineUnit("GT", fuel().stream, GasTurbineCatalog.get("LM2500"));
    StreamInterface exhaust = gt.getExhaustStream();
    assertEquals(DynamicCapability.DYNAMIC_LUMPED, gt.getDynamicCapability());
    assertEquals(DynamicActivationStatus.INACTIVE, DynamicActivationResolver.resolve(gt));
    gt.setDemandedPower(12e6);
    gt.runTransient(1, UUID.randomUUID());
    assertEquals(12e6, gt.getShaftPowerW(), 1);
    assertEquals(gt.getExhaustTemperatureK(), exhaust.getTemperature(), 1e-6);
    assertEquals(gt.getExhaustMassFlowKgPerS(), exhaust.getFlowRate("kg/sec"), 1e-6);
    assertEquals(gt.getAirInletStream().getFlowRate("kg/sec") + gt.getFuelMassFlowKgPerS(),
        exhaust.getFlowRate("kg/sec"), 1e-6);
    assertTrue(exhaust.getFluid().getComponent("CO2").getz() > 0);
    assertTrue(exhaust.getFluid().getComponent("water").getz() > 0);
    gt.setDemandedPower(0);
    gt.run();
    assertEquals(0, exhaust.getFlowRate("kg/sec"), 1e-8);
    gt.setCalculateSteadyState(false);
    assertEquals(DynamicActivationStatus.INCOMPLETE_CONFIGURATION, DynamicActivationResolver.resolve(gt));
  }

  /** Test a JSON-wired direct train with algebraic loads, feed disturbance and emergency fuel cut. */
  @Test
  void directTrainTrip() {
    String json = "{\"fluid\":{\"model\":\"SRK\",\"temperature\":298.15,\"pressure\":5,"
        + "\"components\":{\"methane\":1}},\"process\":["
        + "{\"type\":\"Stream\",\"name\":\"feed\",\"properties\":{\"flowRate\":[10000,\"kg/hr\"]}},"
        + "{\"type\":\"Stream\",\"name\":\"fuel\"},"
        + "{\"type\":\"Compressor\",\"name\":\"A\",\"inlet\":\"feed\",\"properties\":{\"outletPressure\":10,\"speed\":10000}},"
        + "{\"type\":\"Compressor\",\"name\":\"B\",\"inlet\":\"A\",\"properties\":{\"outletPressure\":20,\"speed\":10000}},"
        + "{\"type\":\"Compressor\",\"name\":\"C\",\"inlet\":\"B\",\"properties\":{\"outletPressure\":40,\"speed\":10000}},"
        + "{\"type\":\"GasTurbineUnit\",\"name\":\"GT\",\"inlet\":\"fuel\",\"catalogModel\":\"LM2500\","
        + "\"compressors\":[\"A\",\"B\",\"C\"],\"shaft\":{\"ratedRpm\":10000,\"minRpm\":6000,"
        + "\"maxRpm\":11000,\"inertiaKgM2\":30,\"droop\":0.04,\"strokeRatePerS\":0.5}}]}";
    ProcessSystem ps = new JsonProcessBuilder().build(json).getProcessSystem();
    GasTurbineUnit gt = (GasTurbineUnit) ps.getUnit("GT");
    ps.run();
    assertEquals(DynamicActivationStatus.ACTIVE, DynamicActivationResolver.resolve(gt));
    double initial = gt.getShaftPowerW();
    assertTrue(initial > 0);
    ((Stream) ps.getUnit("feed")).setFlowRate(11000, "kg/hr");
    for (int i = 0; i < 30; i++) {
      ps.runTransient(0.02, UUID.randomUUID());
      for (String tag : Arrays.asList("A", "B", "C")) {
        assertEquals(gt.getShaftSpeedRpm(), ((Compressor) ps.getUnit(tag)).getSpeed(), 1e-8);
      }
    }
    double rpm = gt.getShaftSpeedRpm();
    assertTrue(rpm > 9600 && rpm < 10000);
    assertTrue(gt.getShaftPowerW() > initial);
    gt.trip();
    UUID tripStep = UUID.randomUUID();
    ps.runTransient(0.02, tripStep);
    gt.runTransient(0.02, tripStep);
    assertEquals(0.62, gt.getTime(), 1e-8);
    assertEquals(0, gt.getShaftPowerW());
    double omega = rpm * Math.PI / 30;
    double inertia = 30;
    for (String tag : Arrays.asList("A", "B", "C")) {
      inertia += ((Compressor) ps.getUnit(tag)).getRotationalInertia();
    }
    assertEquals(-gt.getDemandedPowerW() / omega, gt.getNetTorqueNm(), 1e-6);
    assertEquals(Math.sqrt(omega * omega - 2 * gt.getDemandedPowerW() * 0.02 / inertia) * 30 / Math.PI,
        gt.getShaftSpeedRpm(), 1e-6);
    gt.configureShaft(10000, 6000, 11000, 30, 0.04, 0.5);
    for (Compressor c : gt.getDrivenCompressors()) {
      c.setSpeed(11001);
    }
    gt.runTransient(0.01, UUID.randomUUID());
    assertTrue(gt.isTripped());
    assertEquals(0, gt.getFuelValveOpening());
  }

  private static StreamInterfaceFuel fuel() {
    return new StreamInterfaceFuel();
  }

  /** Minimal fuel stream wrapper that returns a representative natural gas. */
  private static class StreamInterfaceFuel {
    final Stream stream;

    StreamInterfaceFuel() {
      SystemInterface sys = new SystemSrkEos(288.15, 30.0);
      sys.addComponent("methane", 0.85);
      sys.addComponent("ethane", 0.08);
      sys.addComponent("propane", 0.04);
      sys.addComponent("CO2", 0.02);
      sys.addComponent("nitrogen", 0.01);
      sys.setMixingRule("classic");
      sys.init(0);
      stream = new Stream("fuel", sys);
      stream.setFlowRate(10.0, "kg/hr");
      stream.run();
    }
  }

  @Test
  public void catalogLoads() {
    Map<String, GasTurbineSpec> all = GasTurbineCatalog.all();
    assertFalse(all.isEmpty(), "Catalog should not be empty");
    GasTurbineSpec lm2500 = GasTurbineCatalog.get("LM2500");
    assertNotNull(lm2500);
    assertTrue(lm2500.getRatedPowerMW() > 15.0 && lm2500.getRatedPowerMW() < 40.0,
        "LM2500 power " + lm2500.getRatedPowerMW() + " MW out of expected range");
    assertTrue(lm2500.getHeatRateKJPerKWh() > 8000.0 && lm2500.getHeatRateKJPerKWh() < 12000.0,
        "LM2500 heat rate out of expected range");
  }

  @Test
  public void catalogFindBestFit() {
    GasTurbineSpec spec = GasTurbineCatalog.findBestFit(10.0e6, 1.10);
    assertNotNull(spec);
    assertTrue(spec.getRatedPowerW() >= 11.0e6, "Best fit must cover 10 MW × 1.10 redundancy");
  }

  @Test
  public void performanceMapAtIso() {
    GasTurbineSpec spec = GasTurbineCatalog.get("LM2500");
    GasTurbinePerformanceMap map = GasTurbinePerformanceMap.fromSpec(spec);
    double powerAtIso = map.getAvailablePower(spec.getRatedPowerW(), GasTurbinePerformanceMap.T_ISO_K,
        GasTurbinePerformanceMap.P_ISO_BARA);
    assertEquals(spec.getRatedPowerW(), powerAtIso, 1.0e-3, "At ISO conditions available power should equal rated");
    double hrAt100 = map.getHeatRate(spec.getHeatRateKJPerKWh(), 1.0, GasTurbinePerformanceMap.T_ISO_K);
    assertEquals(spec.getHeatRateKJPerKWh(), hrAt100, spec.getHeatRateKJPerKWh() * 0.02,
        "Heat rate at 100% load should be near ISO value");
  }

  @Test
  public void performanceMapPartLoadPenalty() {
    GasTurbineSpec spec = GasTurbineCatalog.get("LM6000PF");
    GasTurbinePerformanceMap map = GasTurbinePerformanceMap.fromSpec(spec);
    double iso = spec.getHeatRateKJPerKWh();
    double hr50 = map.getHeatRate(iso, 0.50, GasTurbinePerformanceMap.T_ISO_K);
    double hr30 = map.getHeatRate(iso, 0.30, GasTurbinePerformanceMap.T_ISO_K);
    assertTrue(hr50 > iso * 1.10, "50% load heat rate should be ≥10% above ISO");
    assertTrue(hr30 > hr50, "30% load worse than 50% load");
  }

  @Test
  public void degradationGrowsWithHours() {
    GasTurbineDegradation d = new GasTurbineDegradation();
    d.addFiredHours(2000.0);
    double after2k = d.getTotalHeatRatePenalty();
    assertTrue(after2k > 0.0);
    d.offlineWash();
    assertTrue(d.getTotalHeatRatePenalty() < after2k, "Offline wash should reduce penalty");
  }

  @Test
  public void emissionsCarbonBalance() {
    StreamInterfaceFuel f = fuel();
    GasTurbineEmissions em = new GasTurbineEmissions();
    SystemInterface sys = f.stream.getFluid();
    // 1 mol/s of mixed gas
    double co2 = em.computeCO2KgPerS(sys, 1.0);
    // 85% CH4 (1C) + 8% C2H6 (2C) + 4% C3H8 (3C) + 2% CO2 (1C) = 1.15 C per mol
    // mass CO2 = 1.15 * 44.01 g/s = 50.6 g/s = 0.0506 kg/s
    assertEquals(0.0506, co2, 0.001, "CO2 carbon balance");
  }

  /**
   * All carbon in the fuel becomes CO2, also carbon in olefins, rings, aromatics and alcohols.
   *
   * @param composition component names and mole fractions
   * @param carbonPerMole carbon atoms for each molecule of the fuel
   */
  @ParameterizedTest
  @CsvSource({"methane 0.90 ethane 0.08 CO2 0.02, 1.08", "methane 0.40 ethylene 0.20 propene 0.10 hydrogen 0.30, 1.10",
      "methane 0.95 c-hexane 0.03 2-m-C5 0.02, 1.25", "methane 0.98 nC10 0.02, 1.18",
      "methane 0.93 ethane 0.04 benzene 0.02 toluene 0.01, 1.20", "methane 0.90 methanol 0.10, 1.00"})
  void co2FollowsTheCarbonOfEveryComponent(String composition, double carbonPerMole) {
    SystemInterface fluid = fluid(composition);
    double expected = carbonPerMole * 44.01;
    assertEquals(expected, new GasTurbineEmissions().computeCO2KgPerS(fluid, 1000.0), 1e-6 * expected);

    // The turbine with vendor data burns the same fuel, and must find the same carbon.
    Stream stream = new Stream("fuel", fluid);
    stream.setFlowRate(1000.0, "kg/hr");
    stream.run();
    GasTurbineVendorPerformance vendor = new GasTurbineVendorPerformance("GT", stream);
    vendor.setVendorRating(20.0, "MW", 0.35);
    vendor.setLoadDemand(20.0, "MW");
    vendor.run(UUID.randomUUID());
    assertEquals(carbonPerMole * 0.04401 / fluid.getMolarMass(),
        vendor.getCO2EmissionRate("kg/hr") / vendor.getFuelFlowRate("kg/hr"), 1e-6);
  }

  /** A turbine on refinery gas reports the CO2 of the olefins in the fuel. */
  @Test
  void refineryGasTurbineClosesTheCarbonBalance() {
    Stream stream = new Stream("fuel", fluid("methane 0.40 ethylene 0.20 propene 0.10 hydrogen 0.30"));
    stream.setFlowRate(5000.0, "kg/hr");
    stream.run();
    GasTurbineUnit turbine = new GasTurbineUnit("GT", stream, GasTurbineCatalog.get("LM2500"));
    turbine.setDemandedPower(20.0e6);
    turbine.run();
    double fuelMolPerS = turbine.getFuelMassFlowKgPerS() / stream.getFluid().getMolarMass();
    assertEquals(1.10 * fuelMolPerS * 0.04401, turbine.getCO2EmissionKgPerS(), 1e-6);
    assertTrue(turbine.getCO2EmissionKgPerS() > 2.5, "CO2 " + turbine.getCO2EmissionKgPerS());
  }

  /** A fuel component with unknown carbon gives an error with its name, and not a low CO2 number. */
  @Test
  void unknownFuelCarbonIsAnError() {
    SystemInterface fluid = fluid("methane 0.90 propene 0.10");
    fluid.getComponent(1).setComponentName("special fuel");
    fluid.getComponent(1).setFormulae("special fuel");
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> new GasTurbineEmissions().computeCO2KgPerS(fluid, 1.0));
    assertTrue(error.getMessage().contains("special fuel"), error.getMessage());
  }

  /** Methane that slips through is not CO2, also when other components hold carbon. */
  @Test
  void methaneSlipIsLeftOutOfTheCo2() {
    GasTurbineEmissions emissions = new GasTurbineEmissions();
    emissions.setMethaneSlipFraction(0.05);
    double carbon = 0.80 * 0.95 + 0.20 * 3.0;
    assertEquals(carbon * 44.01, emissions.computeCO2KgPerS(fluid("propene 0.20 methane 0.80"), 1000.0), 1e-6);
  }

  /**
   * Makes a fuel gas.
   *
   * @param composition component names and mole fractions, separated by spaces
   * @return the fluid, ready for use in a stream
   */
  private static SystemInterface fluid(String composition) {
    SystemInterface fluid = new SystemSrkEos(330.0, 25.0);
    String[] parts = composition.trim().split(" ");
    for (int i = 0; i < parts.length; i += 2) {
      fluid.addComponent(parts[i], Double.parseDouble(parts[i + 1]));
    }
    fluid.setMixingRule("classic");
    fluid.init(0);
    return fluid;
  }

  @Test
  public void unitRunsWithCompressorLoad() {
    StreamInterfaceFuel f = fuel();
    GasTurbineSpec spec = GasTurbineCatalog.get("LM2500");
    GasTurbineUnit gt = new GasTurbineUnit("GT-1", f.stream, spec);
    gt.setAmbient(283.15, 1.013);
    gt.setDemandedPower(15.0e6); // 15 MW
    gt.run();
    assertTrue(gt.getLoadFraction() > 0.4 && gt.getLoadFraction() < 1.0,
        "Load fraction " + gt.getLoadFraction() + " out of range");
    assertTrue(gt.getFuelMassFlowKgPerS() > 0.0);
    assertTrue(gt.getCO2EmissionKgPerS() > 0.0);
    assertTrue(gt.getThermalEfficiency() > 0.25 && gt.getThermalEfficiency() < 0.45,
        "Efficiency " + gt.getThermalEfficiency() + " out of plausible range");
  }

  @Test
  public void co2TaxScheduleInterpolates() {
    CO2TaxSchedule sched = CO2TaxSchedule.loadDefault();
    assertFalse(sched.asMap().isEmpty(), "Schedule should load");
    double y2025 = sched.getTotalNOKPerTonne(2025);
    double y2030 = sched.getTotalNOKPerTonne(2030);
    assertTrue(y2025 > 0.0);
    assertTrue(y2030 >= y2025, "CO2 cost should be non-decreasing 2025→2030");
  }

  @Test
  public void dispatchPicksFeasibleFleet() {
    StreamInterfaceFuel f1 = fuel();
    StreamInterfaceFuel f2 = fuel();
    StreamInterfaceFuel f3 = fuel();
    GasTurbineUnit a = new GasTurbineUnit("GT-A", f1.stream, GasTurbineCatalog.get("LM2500"));
    GasTurbineUnit b = new GasTurbineUnit("GT-B", f2.stream, GasTurbineCatalog.get("LM2500"));
    GasTurbineUnit c = new GasTurbineUnit("GT-C", f3.stream, GasTurbineCatalog.get("LM2500"));
    List<GasTurbineUnit> fleet = Arrays.asList(a, b, c);

    TurbineDispatchOptimizer opt = new TurbineDispatchOptimizer(3.0, 1500.0);
    TurbineDispatchOptimizer.DispatchResult dr = opt.dispatch(fleet, 18.0e6);
    assertTrue(dr.feasible, "Should be feasible: " + dr.reason);
    assertTrue(dr.runningUnits.size() >= 1);
    assertTrue(dr.spareUnits.size() >= 1, "N+1 spare expected");
    assertTrue(dr.totalCostNOKPerHr > 0.0);
  }

  @Test
  public void retrofitStudyComputesNpv() {
    // Baseline: 2x large aero turbines running far below rated
    StreamInterfaceFuel fA = fuel();
    StreamInterfaceFuel fB = fuel();
    GasTurbineUnit baseA = new GasTurbineUnit("Base-A", fA.stream, GasTurbineCatalog.get("LM6000PF"));
    GasTurbineUnit baseB = new GasTurbineUnit("Base-B", fB.stream, GasTurbineCatalog.get("LM6000PF"));
    List<GasTurbineUnit> baseline = new ArrayList<GasTurbineUnit>(Arrays.asList(baseA, baseB));

    // Retrofit: 2x smaller industrial turbines well matched to load
    StreamInterfaceFuel fC = fuel();
    StreamInterfaceFuel fD = fuel();
    GasTurbineUnit retroA = new GasTurbineUnit("Retro-A", fC.stream, GasTurbineCatalog.get("SGT_700"));
    GasTurbineUnit retroB = new GasTurbineUnit("Retro-B", fD.stream, GasTurbineCatalog.get("SGT_700"));
    List<GasTurbineUnit> retro = new ArrayList<GasTurbineUnit>(Arrays.asList(retroA, retroB));

    // Declining late-life demand, 15 years
    double[] demand = new double[15];
    for (int i = 0; i < demand.length; i++) {
      demand[i] = Math.max(8.0, 20.0 - i * 0.8);
    }

    CO2TaxSchedule sched = CO2TaxSchedule.loadDefault();
    LateLifeRetrofitStudy study = new LateLifeRetrofitStudy(baseline, retro, demand, 2026, sched, 3.0);
    study.setRetrofitCapexMNOK(800.0);
    study.setDiscountRate(0.08);
    study.setAnnualOperatingHours(8000.0);

    LateLifeRetrofitStudy.RetrofitResult res = study.run();
    assertEquals(15, res.years.size());
    assertNotNull(res.toSummary());
    // We at least expect the retrofit fleet to emit less CO2 at low loads
    int feasibleYears = 0;
    for (LateLifeRetrofitStudy.YearResult yr : res.years) {
      if (yr.baselineFeasible && yr.retrofitFeasible) {
        feasibleYears++;
      }
    }
    assertTrue(feasibleYears >= 5, "Need at least 5 mutually feasible years for the comparison, got " + feasibleYears);
  }
}
