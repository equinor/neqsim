package neqsim.process.equipment.ejector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.ejector.EjectorMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.processmodel.SimulationResult;
import neqsim.process.util.report.ProcessValidator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

class EjectorTest {
  @Test
  void boostLowPressureGas() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 20.0, 10.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);

    Stream motiveStream = new Stream("motive", motiveFluid);
    motiveStream.setPressure(10.0, "bara");
    motiveStream.setTemperature(20.0, "C");
    motiveStream.setFlowRate(0.5, "kg/sec");
    motiveStream.run();

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 20.0, 1.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);

    Stream suctionStream = new Stream("suction", suctionFluid);
    suctionStream.setPressure(1.0, "bara");
    suctionStream.setTemperature(20.0, "C");
    suctionStream.setFlowRate(0.15, "kg/sec");
    suctionStream.run();

    Ejector ejector = new Ejector("gas booster", motiveStream, suctionStream);
    ejector.setDischargePressure(3.0);
    ejector.run();

    StreamInterface outStream = ejector.getOutStream();
    outStream.run();

    assertEquals(3.0, outStream.getPressure("bara"), 1.0e-4);
    assertEquals(motiveStream.getFlowRate("kg/sec") + suctionStream.getFlowRate("kg/sec"),
        outStream.getFlowRate("kg/sec"), 1.0e-6);

    EjectorMechanicalDesign design = ejector.getMechanicalDesign();
    double suctionPressure = suctionStream.getPressure("bara");
    assertTrue(design.getMixingPressure() <= suctionPressure + 1.0e-8);
    assertTrue(design.getMixingPressure() > 0.0);
    assertTrue(design.getMotiveNozzleThroatArea() > 0.0);
    assertTrue(design.getMixingChamberArea() > 0.0);
    assertTrue(design.getDiffuserOutletArea() > 0.0);
    assertEquals(design.getEntrainmentRatio(), suctionStream.getFlowRate("kg/sec") / motiveStream.getFlowRate("kg/sec"),
        1.0e-8);
    assertTrue(design.getSuctionInletVelocity() > 0.0);
    assertTrue(design.getSuctionInletVelocity() < 500.0,
        "suction velocity should be below 500 m/s for practical ejector design");
    assertTrue(design.getDiffuserOutletVelocity() >= 10.0);
    assertTrue(design.getDiffuserOutletVelocity() <= 60.0);
    assertTrue(design.getBodyVolume() > 0.0);
    assertTrue(design.getConnectedPipingVolume() > 0.0);
    assertEquals(design.getTotalVolume(), design.getBodyVolume() + design.getConnectedPipingVolume(), 1.0e-12);
    assertTrue(design.getSuctionConnectionLength() > 0.0);
    assertTrue(design.getDischargeConnectionLength() > 0.0);
  }

  @Test
  void manualDesignOverridesAreHonored() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 20.0, 10.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);

    Stream motiveStream = new Stream("motive", motiveFluid);
    motiveStream.setPressure(10.0, "bara");
    motiveStream.setTemperature(20.0, "C");
    motiveStream.setFlowRate(0.5, "kg/sec");
    motiveStream.run();

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 20.0, 1.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);

    Stream suctionStream = new Stream("suction", suctionFluid);
    suctionStream.setPressure(1.0, "bara");
    suctionStream.setTemperature(20.0, "C");
    suctionStream.setFlowRate(0.15, "kg/sec");
    suctionStream.run();

    Ejector ejector = new Ejector("manual gas booster", motiveStream, suctionStream);
    ejector.setMixingPressure(0.8);
    ejector.setDischargePressure(3.0);
    ejector.setDesignSuctionVelocity(75.0);
    ejector.setDesignDiffuserOutletVelocity(25.0);
    ejector.setSuctionConnectionLength(1.0);
    ejector.setDischargeConnectionLength(2.0);
    ejector.run();

    EjectorMechanicalDesign design = ejector.getMechanicalDesign();
    assertEquals(0.8, design.getMixingPressure(), 1.0e-8);
    assertEquals(75.0, design.getSuctionInletVelocity(), 1.0e-6);
    assertEquals(25.0, design.getDiffuserOutletVelocity(), 1.0e-6);
    assertEquals(1.0, design.getSuctionConnectionLength(), 1.0e-9);
    assertEquals(2.0, design.getDischargeConnectionLength(), 1.0e-9);

    double expectedConnectedVolume = design.getSuctionInletArea() * 1.0 + design.getDiffuserOutletArea() * 2.0;
    assertEquals(expectedConnectedVolume, design.getConnectedPipingVolume(), 1.0e-9);
  }

  @Test
  void mixingPressureCannotExceedSuctionPressure() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 30.0, 12.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);

    Stream motiveStream = new Stream("motive", motiveFluid);
    motiveStream.setPressure(12.0, "bara");
    motiveStream.setTemperature(30.0, "C");
    motiveStream.setFlowRate(0.4, "kg/sec");
    motiveStream.run();

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 20.0, 2.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);

    Stream suctionStream = new Stream("suction", suctionFluid);
    suctionStream.setPressure(2.0, "bara");
    suctionStream.setTemperature(20.0, "C");
    suctionStream.setFlowRate(0.1, "kg/sec");
    suctionStream.run();

    Ejector ejector = new Ejector("mixing pressure clamp", motiveStream, suctionStream);
    double suctionPressure = suctionStream.getPressure("bara");
    ejector.setMixingPressure(suctionPressure + 3.0);
    ejector.setDischargePressure(4.0);
    ejector.run();

    EjectorMechanicalDesign design = ejector.getMechanicalDesign();
    assertEquals(suctionPressure, design.getMixingPressure(), 1.0e-8,
        "mixing pressure should be limited to suction pressure");
  }

  @Test
  void compressionAndExpansionRatiosAreConsistent() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 20.0, 10.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);

    Stream motiveStream = new Stream("motive", motiveFluid);
    motiveStream.setPressure(10.0, "bara");
    motiveStream.setTemperature(20.0, "C");
    motiveStream.setFlowRate(0.5, "kg/sec");
    motiveStream.run();

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 20.0, 1.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);

    Stream suctionStream = new Stream("suction", suctionFluid);
    suctionStream.setPressure(1.0, "bara");
    suctionStream.setTemperature(20.0, "C");
    suctionStream.setFlowRate(0.15, "kg/sec");
    suctionStream.run();

    Ejector ejector = new Ejector("ratio check", motiveStream, suctionStream);
    ejector.setDischargePressure(3.0);
    ejector.run();

    double cr = ejector.getCompressionRatio();
    double er = ejector.getExpansionRatio();

    // Compression ratio = discharge / suction pressure
    assertEquals(3.0 / 1.0, cr, 0.01, "compression ratio should be discharge/suction");
    // Expansion ratio = motive / discharge pressure
    assertEquals(10.0 / 3.0, er, 0.01, "expansion ratio should be motive/discharge");

    assertTrue(cr > 1.0, "compression ratio must be > 1");
    assertTrue(er > 1.0, "expansion ratio must be > 1");
  }

  @Test
  void areaRatioIsPositive() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 20.0, 10.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);

    Stream motiveStream = new Stream("motive", motiveFluid);
    motiveStream.setPressure(10.0, "bara");
    motiveStream.setTemperature(20.0, "C");
    motiveStream.setFlowRate(0.5, "kg/sec");
    motiveStream.run();

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 20.0, 1.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);

    Stream suctionStream = new Stream("suction", suctionFluid);
    suctionStream.setPressure(1.0, "bara");
    suctionStream.setTemperature(20.0, "C");
    suctionStream.setFlowRate(0.15, "kg/sec");
    suctionStream.run();

    Ejector ejector = new Ejector("area ratio check", motiveStream, suctionStream);
    ejector.setDischargePressure(3.0);
    ejector.run();

    double areaRatio = ejector.getAreaRatio();
    assertTrue(areaRatio > 1.0, "area ratio (mixing/nozzle throat) should exceed 1");
  }

  /**
   * Creates an initialised methane stream at 20 C.
   *
   * @param name stream name
   * @param pressure pressure in bara
   * @param flow mass flow in kg/s
   * @return the stream after run
   */
  private static Stream methaneStream(String name, double pressure, double flow) {
    SystemInterface fluid = new SystemSrkEos(273.15 + 20.0, pressure);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule(2);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flow, "kg/sec");
    stream.run();
    return stream;
  }

  /**
   * Creates a gas stream with SRK.
   *
   * @param name stream name
   * @param methane mole fraction of methane; two thirds of the rest is ethane and one third is propane
   * @param temperature temperature in C
   * @param pressure pressure in bara
   * @param flow mass flow in kg/h
   * @return the stream after run
   */
  private static Stream gas(String name, double methane, double temperature, double pressure, double flow) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperature, pressure);
    fluid.addComponent("methane", methane);
    fluid.addComponent("ethane", (1.0 - methane) * 2.0 / 3.0 + 1e-9);
    fluid.addComponent("propane", (1.0 - methane) / 3.0 + 1e-9);
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flow, "kg/hr");
    stream.run();
    return stream;
  }

  @ParameterizedTest
  @CsvSource({"1.0, 100, 10, 14, 3000", "1.0, 50, 5, 5.5, 5000", "0.85, 100, 10, 14, 3000"})
  void energyInIsEnergyOut(double methane, double motivePressure, double suctionPressure, double discharge,
      double suctionFlow) {
    Stream motive = gas("motive", methane, 40.0, motivePressure, 10000.0);
    Stream suction = gas("suction", methane, 30.0, suctionPressure, suctionFlow);
    Ejector ejector = new Ejector("ejector", motive, suction);
    ejector.setDischargePressure(discharge);
    ejector.run();
    SystemInterface outlet = ejector.getOutStream().getThermoSystem();
    double massFlow = ejector.getOutStream().getFlowRate("kg/sec");
    double velocity = ejector.getMechanicalDesign().getDiffuserOutletVelocity();
    double energyIn = motive.getThermoSystem().getEnthalpy() + suction.getThermoSystem().getEnthalpy();
    double motiveKineticEnergy = 0.5 * motive.getFlowRate("kg/sec")
        * Math.pow(ejector.getMechanicalDesign().getMotiveNozzleExitVelocity(), 2.0);
    assertEquals(energyIn, outlet.getEnthalpy() + 0.5 * massFlow * velocity * velocity, 1e-3 * motiveKineticEnergy);
    assertFalse(ejector.isInBreakdown(), "highest pressure " + ejector.getCriticalBackPressure());
    assertTrue(outlet.getEntropy() > motive.getThermoSystem().getEntropy() + suction.getThermoSystem().getEntropy());
  }

  @Test
  void highestPressureDoesNotFollowTheRequest() {
    Ejector ejector = new Ejector("ejector", gas("motive", 1.0, 40.0, 100.0, 10000.0),
        gas("suction", 1.0, 30.0, 10.0, 3000.0));
    ejector.setMixingPressure(9.0);
    ejector.setDischargePressure(14.0);
    ejector.run();
    double highest = ejector.getCriticalBackPressure();
    // Separate calculation with CoolProp and the same efficiencies: about 16 bara.
    assertEquals(16.0, highest, 1.0);
    ProcessSystem process = new ProcessSystem();
    process.add(ejector);
    ejector.setDischargePressure(150.0);
    process.run();
    assertEquals(highest, ejector.getCriticalBackPressure(), 1e-3 * highest);
    assertTrue(ejector.isInBreakdown());
    assertEquals(1, ProcessValidator.ejectorPressureIssues(process).size());
  }

  @Test
  void ejectorInProcessJson() {
    String json = ("{'fluid':{'model':'SRK','temperature':313.15,'pressure':100.0,'mixingRule':'classic',"
        + "'components':{'methane':1.0}},'process':["
        + "{'type':'Stream','name':'hp','properties':{'flowRate':[10000.0,'kg/hr']}},"
        + "{'type':'Stream','name':'lp','properties':{'flowRate':[3000.0,'kg/hr'],'temperature':[30.0,'C'],"
        + "'pressure':[10.0,'bara']}},"
        + "{'type':'Ejector','name':'E1','inlets':['hp','lp'],'properties':{'dischargePressure':14.0}},"
        + "{'type':'Cooler','name':'C1','inlet':'E1.outlet','properties':{'outTemperature':[5.0,'C']}}]}")
        .replace('\'', '"');
    ProcessSystem process = ProcessSystem.fromJsonAndRun(json).getProcessSystem();
    Ejector direct = new Ejector("direct", gas("motive", 1.0, 40.0, 100.0, 10000.0),
        gas("suction", 1.0, 30.0, 10.0, 3000.0));
    direct.setDischargePressure(14.0);
    direct.run();
    Ejector ejector = (Ejector) process.getUnit("E1");
    assertEquals(direct.getOutStream().getTemperature("C"), ejector.getOutStream().getTemperature("C"), 0.01);
    assertEquals(13000.0, ((Cooler) process.getUnit("C1")).getOutletStream().getFlowRate("kg/hr"), 0.1);

    ProcessSystem copy = ProcessSystem.fromJsonAndRun(process.toJson()).getProcessSystem();
    assertEquals(ejector.getOutStream().getTemperature("C"),
        ((Ejector) copy.getUnit("E1")).getOutStream().getTemperature("C"), 0.01);

    SimulationResult oneFeed = ProcessSystem.fromJsonAndRun(json.replace("[\"hp\",\"lp\"]", "[\"hp\"]"));
    assertTrue(oneFeed.toJson().contains("motive stream first"), oneFeed.toJson());
  }

  @Test
  void breakdownFlagFollowsCriticalBackPressure() {
    Ejector ejector = new Ejector("CBP test", methaneStream("motive", 10.0, 0.5), methaneStream("suction", 1.0, 0.15));
    ejector.setDischargePressure(1.4);
    ejector.run();
    assertTrue(ejector.getCriticalBackPressure() > 1.4);
    assertFalse(ejector.isInBreakdown());

    ejector.setDischargePressure(3.0);
    ejector.run();
    assertTrue(ejector.getCriticalBackPressure() < 3.0);
    assertTrue(ejector.isInBreakdown(), "3 bara needs more kinetic energy than the mixed stream has");
  }

  @Test
  void criticalBackPressureFallsWithEntrainmentAndStaysFarBelowMotivePressure() {
    double previous = 200.0;
    for (double entrainment : new double[] {0.1, 0.3, 1.0, 2.0}) {
      Ejector ejector = new Ejector("high pressure", methaneStream("motive", 200.0, 1.0),
          methaneStream("suction", 30.0, entrainment));
      ejector.setMixingPressure(28.0);
      ejector.setDischargePressure(31.0);
      ejector.run();
      double critical = ejector.getCriticalBackPressure();
      assertTrue(critical < previous, "more suction gas must lower the recoverable pressure");
      assertTrue(critical > 28.0 && critical < 60.0, "critical back pressure was " + critical);
      previous = critical;
    }
  }

  @Test
  void criticalBackPressureAgreesWithFixedGeometrySolver() {
    Ejector fixed = new Ejector("fixed", methaneStream("motive", 60.0, 1.0), methaneStream("suction", 2.0, 1.0));
    fixed.setDischargePressure(3.0);
    fixed.setFixedGeometryAreaRatio(1.0e-4, 15.0);
    fixed.run();
    assertEquals(EjectorOperatingPoint.Regime.CRITICAL, fixed.getOperatingPoint().getRegime());

    Ejector flowInput = new Ejector("flow input", methaneStream("motive", 60.0, 1.0),
        methaneStream("suction", 2.0, fixed.getEntrainmentRatio()));
    flowInput.setMixingPressure(fixed.getOperatingPoint().getMixingPressure());
    flowInput.setDischargePressure(3.0);
    flowInput.run();
    assertEquals(fixed.getCriticalBackPressure(), flowInput.getCriticalBackPressure(),
        0.03 * fixed.getCriticalBackPressure());
  }

  @Test
  void machNumbersAreReasonable() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 20.0, 10.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);

    Stream motiveStream = new Stream("motive", motiveFluid);
    motiveStream.setPressure(10.0, "bara");
    motiveStream.setTemperature(20.0, "C");
    motiveStream.setFlowRate(0.5, "kg/sec");
    motiveStream.run();

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 20.0, 1.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);

    Stream suctionStream = new Stream("suction", suctionFluid);
    suctionStream.setPressure(1.0, "bara");
    suctionStream.setTemperature(20.0, "C");
    suctionStream.setFlowRate(0.15, "kg/sec");
    suctionStream.run();

    Ejector ejector = new Ejector("mach test", motiveStream, suctionStream);
    ejector.setDischargePressure(3.0);
    ejector.run();

    double motMach = ejector.getMotiveNozzleMach();
    double sucMach = ejector.getSuctionMach();
    double mixMach = ejector.getMixingMach();

    assertTrue(motMach > 0.0, "motive nozzle Mach should be positive");
    assertTrue(motMach < 10.0, "motive nozzle Mach should be physically reasonable");
    assertTrue(sucMach >= 0.0, "suction Mach should be non-negative");
    assertTrue(mixMach >= 0.0, "mixing Mach should be non-negative");
    assertTrue(mixMach < motMach, "mixing section Mach should be less than motive nozzle Mach");
  }

  @Test
  void suctionNozzleAndMixingEfficienciesAreConfigurable() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 20.0, 10.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);

    Stream motiveStream = new Stream("motive", motiveFluid);
    motiveStream.setPressure(10.0, "bara");
    motiveStream.setTemperature(20.0, "C");
    motiveStream.setFlowRate(0.5, "kg/sec");
    motiveStream.run();

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 20.0, 1.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);

    Stream suctionStream = new Stream("suction", suctionFluid);
    suctionStream.setPressure(1.0, "bara");
    suctionStream.setTemperature(20.0, "C");
    suctionStream.setFlowRate(0.15, "kg/sec");
    suctionStream.run();

    Ejector ejector = new Ejector("efficiency test", motiveStream, suctionStream);
    ejector.setDischargePressure(3.0);

    ejector.setSuctionNozzleEfficiency(0.85);
    ejector.setMixingEfficiency(0.80);

    assertEquals(0.85, ejector.getSuctionNozzleEfficiency(), 1.0e-10);
    assertEquals(0.80, ejector.getMixingEfficiency(), 1.0e-10);

    ejector.run();

    // After run, results should still be valid
    assertTrue(ejector.getCompressionRatio() > 1.0);
    assertTrue(ejector.getExpansionRatio() > 1.0);
  }

  @Test
  void performanceCurveGeneration() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 20.0, 10.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);

    Stream motiveStream = new Stream("motive", motiveFluid);
    motiveStream.setPressure(10.0, "bara");
    motiveStream.setTemperature(20.0, "C");
    motiveStream.setFlowRate(0.5, "kg/sec");
    motiveStream.run();

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 20.0, 1.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);

    Stream suctionStream = new Stream("suction", suctionFluid);
    suctionStream.setPressure(1.0, "bara");
    suctionStream.setTemperature(20.0, "C");
    suctionStream.setFlowRate(0.15, "kg/sec");
    suctionStream.run();

    Ejector ejector = new Ejector("curve test", motiveStream, suctionStream);
    ejector.setDischargePressure(3.0);
    ejector.run();

    List<double[]> curve = ejector.generatePerformanceCurve(1.5, 5.0, 5);
    assertEquals(5, curve.size(), "should return requested number of points");

    for (double[] point : curve) {
      assertEquals(3, point.length, "each point should have [dischP, ER, CR]");
      assertTrue(point[0] > 0.0, "discharge pressure should be positive");
      assertTrue(point[2] > 0.0, "compression ratio should be positive");
    }

    // Entrainment ratio should decrease as discharge pressure increases
    double firstER = curve.get(0)[1];
    double lastER = curve.get(curve.size() - 1)[1];
    assertTrue(firstER >= lastER, "entrainment ratio should generally decrease with higher discharge pressure");
  }

  @Test
  void diffuserSizingUsesDischargeStateDensity() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 40.0, 70.0);
    motiveFluid.addComponent("methane", 0.90);
    motiveFluid.addComponent("ethane", 0.10);
    motiveFluid.setMixingRule("classic");

    Stream motiveStream = new Stream("density-test motive", motiveFluid);
    motiveStream.setFlowRate(10000.0, "kg/hr");
    motiveStream.run();

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 15.0, 5.0);
    suctionFluid.addComponent("methane", 0.90);
    suctionFluid.addComponent("ethane", 0.10);
    suctionFluid.setMixingRule("classic");

    Stream suctionStream = new Stream("density-test suction", suctionFluid);
    suctionStream.setFlowRate(2500.0, "kg/hr");
    suctionStream.run();

    Ejector ejector = new Ejector("diffuser density test", motiveStream, suctionStream);
    ejector.setMixingPressure(4.0);
    ejector.setDischargePressure(15.0);
    ejector.setDesignDiffuserOutletVelocity(0.1);
    ejector.run();

    EjectorMechanicalDesign design = ejector.getMechanicalDesign();
    double totalMassFlow = motiveStream.getFlowRate("kg/sec") + suctionStream.getFlowRate("kg/sec");
    double densityUsedForSizing = totalMassFlow / (design.getDiffuserOutletArea() * design.getDiffuserOutletVelocity());

    SystemInterface independentlyInitializedOutlet = ejector.getOutStream().getThermoSystem().clone();
    independentlyInitializedOutlet.initPhysicalProperties();
    double expectedDischargeDensity = independentlyInitializedOutlet.getDensity("kg/m3");

    assertEquals(expectedDischargeDensity, densityUsedForSizing, expectedDischargeDensity * 1.0e-5,
        "Diffuser area must use density at the flashed discharge state");
  }

  @Test
  void outletStreamObjectIsStableAcrossRuns() {
    SystemInterface motiveFluid = new SystemSrkEos(273.15 + 20.0, 10.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);
    Stream motiveStream = new Stream("motive", motiveFluid);
    motiveStream.setPressure(10.0, "bara");
    motiveStream.setTemperature(20.0, "C");
    motiveStream.setFlowRate(0.5, "kg/sec");

    SystemInterface suctionFluid = new SystemSrkEos(273.15 + 20.0, 1.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);
    Stream suctionStream = new Stream("suction", suctionFluid);
    suctionStream.setPressure(1.0, "bara");
    suctionStream.setTemperature(20.0, "C");
    suctionStream.setFlowRate(0.15, "kg/sec");

    Ejector ejector = new Ejector("gas booster", motiveStream, suctionStream);
    ejector.setDischargePressure(3.0);
    StreamInterface outBefore = ejector.getOutStream();
    ejector.run();
    assertTrue(outBefore == ejector.getOutStream(), "outlet stream object must survive the first run");
    assertEquals(0.65, outBefore.getFlowRate("kg/sec"), 1.0e-6);

    suctionStream.setFlowRate(0.25, "kg/sec");
    ejector.run();
    assertTrue(outBefore == ejector.getOutStream(), "outlet stream object must survive repeated runs");
    assertEquals(0.75, outBefore.getFlowRate("kg/sec"), 1.0e-6);
  }

}
