package neqsim.process.util.exergy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.ExergyBalance;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the exergy change and the exergy loss of each unit against a balance over its streams.
 *
 * @author esol
 * @version 1.0
 */
public class ExergyLossTest {
  /** Temperature of the surroundings in K. */
  private static final double T0 = 288.15;

  /** Units in the order they are added to the process. */
  private Stream feed;
  private ThrottlingValve valve;
  private Separator separator;
  private Compressor compressor;
  private Cooler cooler;
  private Heater heater;
  private Pump pump;
  private Mixer mixer;
  private ProcessSystem process;

  /** Builds 100 t/h rich gas through a valve, separator, compressor and cooler, with a liquid line to a mixer. */
  @BeforeEach
  void buildProcess() {
    feed = createRichGas("feed", 100000.0);
    valve = new ThrottlingValve("valve", feed);
    valve.setOutletPressure(15.0);
    separator = new Separator("separator", valve.getOutletStream());
    compressor = new Compressor("compressor", separator.getGasOutStream());
    compressor.setOutletPressure(60.0);
    compressor.setIsentropicEfficiency(0.75);
    cooler = new Cooler("cooler", compressor.getOutletStream());
    cooler.setOutletTemperature(303.15);
    heater = new Heater("heater", separator.getLiquidOutStream());
    heater.setOutletTemperature(353.15);
    pump = new Pump("pump", heater.getOutletStream());
    pump.setOutletPressure(60.0);
    mixer = new Mixer("mixer");
    mixer.addStream(cooler.getOutletStream());
    mixer.addStream(pump.getOutletStream());
    process = new ProcessSystem();
    process.setSurroundingTemperature(T0);
    ProcessEquipmentInterface[] units = {feed, valve, separator, compressor, cooler, heater, pump, mixer};
    for (ProcessEquipmentInterface unit : units) {
      process.add(unit);
    }
    process.run();
  }

  /**
   * Creates a rich gas stream at 30 degC and 20 bara.
   *
   * @param name stream name
   * @param flow flow in kg/hr
   * @return stream, not calculated yet
   */
  private static Stream createRichGas(String name, double flow) {
    SystemInterface fluid = new SystemSrkEos(303.15, 20.0);
    fluid.addComponent("methane", 0.80);
    fluid.addComponent("ethane", 0.08);
    fluid.addComponent("propane", 0.06);
    fluid.addComponent("n-butane", 0.03);
    fluid.addComponent("n-hexane", 0.03);
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flow, "kg/hr");
    return stream;
  }

  /**
   * Creates a stream with gas, oil and water.
   *
   * @return calculated stream
   */
  private static Stream createWetFeed() {
    SystemInterface fluid = new SystemSrkCPAstatoil(303.15, 20.0);
    fluid.addComponent("methane", 0.7);
    fluid.addComponent("n-heptane", 0.2);
    fluid.addComponent("water", 0.1);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream stream = new Stream("wet feed", fluid);
    stream.setFlowRate(100000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Calculates enthalpy and entropy of a stream with a new flash of a copy, independent of the state in the unit.
   *
   * @param stream stream to read
   * @return enthalpy in W and entropy in W/K
   */
  private static double[] state(StreamInterface stream) {
    SystemInterface fluid = stream.getFluid().clone();
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return new double[] {fluid.getEnthalpy(), fluid.getEntropy()};
  }

  /**
   * Calculates the exergy change of a unit from new flashes.
   *
   * @param inlets inlet streams
   * @param outlets outlet streams
   * @return exergy change in kW
   */
  private static double change(StreamInterface[] inlets, StreamInterface... outlets) {
    double exergy = 0.0;
    for (StreamInterface outlet : outlets) {
      exergy += state(outlet)[0] - T0 * state(outlet)[1];
    }
    for (StreamInterface inlet : inlets) {
      exergy -= state(inlet)[0] - T0 * state(inlet)[1];
    }
    return exergy / 1.0e3;
  }

  /**
   * Finds a row in the report.
   *
   * @param report report to search
   * @param name unit name
   * @return the row
   */
  private static ExergyAnalysisReport.Entry row(ExergyAnalysisReport report, String name) {
    return report.getEntries().stream().filter(entry -> name.equals(entry.getName())).findFirst().get();
  }

  @Test
  void coolerIsTheLargestLoss() {
    ExergyAnalysisReport report = process.getExergyAnalysis();
    double expected = -change(new StreamInterface[] {cooler.getInletStream()}, cooler.getOutletStream());

    assertEquals(1466.4, expected, 1.0);
    assertEquals(expected, row(report, "cooler").getExergyDestruction("kW"), 0.1);
    assertEquals("cooler", report.getTopDestructionHotspots(1).get(0).getName());
    assertEquals(report.getTotalExergyDestruction("kW"), process.getExergyDestruction("kW"), 1.0e-6);
  }

  @Test
  void exergyChangeOfEachUnitAgreesWithItsStreams() {
    ExergyAnalysisReport report = process.getExergyAnalysis();
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit != feed) {
        double expected = change(unit.getInletStreams().toArray(new StreamInterface[0]),
            unit.getOutletStreams().toArray(new StreamInterface[0]));
        assertEquals(expected, row(report, unit.getName()).getExergyChange("kW"), 0.1, unit.getName());
        assertNull(row(report, unit.getName()).getNote(), unit.getName());
      }
    }
    assertEquals(19.0, row(report, "pump").getExergyChange("kW"), 0.5);
    assertEquals(-35.9, row(report, "mixer").getExergyChange("kW"), 0.5);
  }

  @Test
  void changeOfTheProcessIsProductMinusFeed() {
    double expected = change(new StreamInterface[] {feed}, mixer.getOutletStream());

    assertEquals(expected, process.getExergyChange("kW"), 0.5);
    assertEquals(2790.3, process.getExergyChange("kW"), 1.0);
  }

  @Test
  void lossAndChangeCloseTheWorkBalance() {
    double electricHeat = heater.getDuty("kW");
    double work = (compressor.getPower() + pump.getPower()) / 1.0e3 + electricHeat;

    // Work that goes in is either found again in the streams or lost. The pump model closes within 2 kW.
    assertEquals(work, process.getExergyChange("kW") + process.getExergyDestruction("kW"), 3.0);
  }

  @Test
  void energyUnitsDifferByTheRightFactorForEachUnit() {
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      double joule = unit.getExergyChange("J", T0);
      double tolerance = Math.abs(joule) * 1.0e-9 + 1.0e-9;
      assertEquals(joule, unit.getExergyChange("W", T0), tolerance, unit.getName());
      assertEquals(joule / 1.0e3, unit.getExergyChange("kW", T0), tolerance, unit.getName());
      assertEquals(joule / 1.0e3, unit.getExergyChange("kJ", T0), tolerance, unit.getName());
      assertEquals(joule / 1.0e6, unit.getExergyChange("MW", T0), tolerance, unit.getName());
    }
    double feedMass = cooler.getInletStream().getFlowRate("kg/sec");
    assertEquals(cooler.getExergyChange("J", T0) / feedMass, cooler.getExergyChange("J/kg", T0), 1.0e-3);
  }

  @Test
  void unknownUnitsAreRefused() {
    assertThrows(IllegalArgumentException.class, () -> feed.getFluid().getExergy(T0, "kg/hr"));
    assertThrows(IllegalArgumentException.class, () -> separator.getExergyChange("kg/hr", T0));
    assertThrows(IllegalArgumentException.class, () -> cooler.getExergyDestruction("hp", T0));
    assertThrows(IllegalArgumentException.class, () -> process.getExergyChange("hp"));
    assertThrows(IllegalArgumentException.class, () -> process.getExergyAnalysis().getTotalExergyChange("hp"));
  }

  @Test
  void twoAndThreePhaseSeparatorsLoseTheSameExergy() {
    Stream wetFeed = createWetFeed();
    Separator twoPhase = new Separator("two-phase separator", wetFeed);
    twoPhase.setPressureDrop(5.0);
    twoPhase.run();
    ThreePhaseSeparator threePhase = new ThreePhaseSeparator("three-phase separator", wetFeed);
    threePhase.setPressureDrop(5.0);
    threePhase.run();
    double expected = change(new StreamInterface[] {wetFeed}, threePhase.getGasOutStream(),
        threePhase.getOilOutStream(), threePhase.getWaterOutStream());

    assertEquals(-395.4, expected, 1.0);
    assertEquals(expected, twoPhase.getExergyChange("kW", T0), 1.0);
    assertEquals(expected, threePhase.getExergyChange("kW", T0), 1.0);

    // The pressure drop is at constant temperature, so the vessel also takes up some heat.
    double heat = -state(wetFeed)[0] / 1.0e3;
    for (StreamInterface outlet : threePhase.getOutletStreams()) {
      heat += state(outlet)[0] / 1.0e3;
    }
    assertEquals(heat - expected, twoPhase.getExergyDestruction("kW", T0), 1.0);
    assertEquals(heat - expected, threePhase.getExergyDestruction("kW", T0), 1.0);
    assertTrue(threePhase.getEntropyProduction("J/K") > 0.0);
  }

  @Test
  void separatorsWithOnePhaseHaveNoLoss() {
    Stream dryGas = createRichGas("dry gas", 1000.0);
    dryGas.setTemperature(100.0, "C");
    dryGas.run();
    for (Separator vessel : new Separator[] {new Separator("two-phase", dryGas),
        new ThreePhaseSeparator("three-phase", dryGas)}) {
      vessel.run();
      assertEquals(0.0, vessel.getExergyChange("kW", T0), 1.0e-4, vessel.getName());
      assertEquals(0.0, vessel.getExergyDestruction("kW", T0), 1.0e-4, vessel.getName());
    }
  }

  @Test
  void coolerBelowTheSurroundingsHasALossThatDependsOnTheRefrigerant() {
    Cooler chiller = new Cooler("chiller", feed);
    chiller.setOutletTemperature(253.15);
    chiller.run();
    double heat = -chiller.getDuty("kW");
    double exergyTakenUp = chiller.getExergyChange("kW", T0);
    double lowest = chiller.getExergyDestruction("kW", T0);

    // The refrigerant gives exergy to the stream. At 253.15 K it gives Q * (T0 / T - 1).
    assertEquals(heat * (T0 / 253.15 - 1.0) - exergyTakenUp, lowest, 0.01);
    assertTrue(lowest > 0.0);

    chiller.setUtilitySupplyTemperature(243.15, "K");
    assertEquals(heat * (T0 / 243.15 - 1.0) - exergyTakenUp, chiller.getExergyDestruction("kW", T0), 0.01);
    assertTrue(chiller.getExergyDestruction("kW", T0) > lowest);
  }

  @Test
  void heaterLossDependsOnTheHeatingMedium() {
    double electric = heater.getExergyDestruction("kW", T0);
    assertEquals(heater.getDuty("kW") - heater.getExergyChange("kW", T0), electric, 0.01);

    heater.setUtilitySupplyTemperature(150.0, "C");
    heater.setUtilityReturnTemperature(110.0, "C");
    double meanTemperature = 40.0 / Math.log(423.15 / 383.15);
    double expected = electric - heater.getDuty("kW") * T0 / meanTemperature;
    assertEquals(expected, heater.getExergyDestruction("kW", T0), 0.01);
    assertTrue(expected > 0.0 && expected < electric);

    heater.setUtilityReturnTemperature(150.0, "C");
    assertEquals(electric - heater.getDuty("kW") * T0 / 423.15, heater.getExergyDestruction("kW", T0), 0.01);
  }

  @Test
  void mediumThatIsTooColdIsReportedAndNotShownAsZero() {
    heater.setUtilitySupplyTemperature(20.0, "C");
    ExergyAnalysisReport report = process.getExergyAnalysis();

    assertTrue(Double.isNaN(row(report, "heater").getExergyDestructionJ()));
    assertNotNull(row(report, "heater").getNote());
    assertEquals("cooler", report.getTopDestructionHotspots(1).get(0).getName());
    assertEquals("heater", report.getTopDestructionHotspots(0).get(report.size() - 1).getName());
    assertTrue(Double.isNaN(report.getTotalExergyDestruction("kW")));
    assertTrue(report.toString("kW").contains("Note: heater"));
    JsonObject json = JsonParser.parseString(report.toJson()).getAsJsonObject();
    assertTrue(json.get("totalExergyDestructionJ").isJsonNull());
    assertFalse(json.get("totalExergyChangeJ").isJsonNull());
  }

  @Test
  void unitThatFailsGetsANote() {
    ThrottlingValve broken = new ThrottlingValve("broken", feed) {
      private static final long serialVersionUID = 1L;

      @Override
      public double getExergyChange(String unit, double surroundingTemperature) {
        throw new IllegalStateException("no \"state\"");
      }
    };
    ProcessSystem small = new ProcessSystem();
    small.add(feed);
    small.add(broken);
    small.run();
    ExergyAnalysisReport report = small.getExergyAnalysis(T0);

    assertTrue(Double.isNaN(row(report, "broken").getExergyChangeJ()));
    JsonObject entry = JsonParser.parseString(report.toJson()).getAsJsonObject().getAsJsonArray("entries").get(1)
        .getAsJsonObject();
    assertTrue(entry.get("exergyChangeJ").isJsonNull());
    assertEquals("exergy change failed: no \"state\"", entry.get("note").getAsString());
  }

  @Test
  void reactionHasNoExergyChangeFromTheStreams() {
    TwoPortEquipment converter = new TwoPortEquipment("converter", feed) {
      private static final long serialVersionUID = 1L;

      @Override
      public void run(UUID id) {
        SystemInterface product = inStream.getFluid().clone();
        double moles = 0.1 * product.getComponent("ethane").getNumberOfmoles();
        product.addComponent("ethane", -moles);
        product.addComponent("methane", moles);
        new ThermodynamicOperations(product).TPflash();
        outStream.setFluid(product);
      }
    };
    converter.run(UUID.randomUUID());

    assertTrue(Double.isNaN(converter.getExergyChange("kW", T0)));
  }

  @Test
  void unitsWithoutFlowHaveNoLoss() {
    Stream stopped = createRichGas("stopped", 0.0);
    stopped.run();
    Cooler stoppedCooler = new Cooler("stopped cooler", stopped);
    stoppedCooler.setOutletTemperature(290.0);
    stoppedCooler.run();

    assertEquals(0.0, stoppedCooler.getExergyChange("kW", T0), 0.0);
    assertEquals(0.0, stoppedCooler.getExergyDestruction("kW", T0), 0.0);
    assertEquals(0.0, ExergyBalance.getStreamExergyChange(stoppedCooler.getInletStreams(),
        stoppedCooler.getOutletStreams(), "J/kg", T0), 0.0);
  }

  @Test
  void partlyCondensedPureFluidKeepsItsVapourFraction() {
    SystemInterface propane = new SystemSrkEos(330.0, 10.0);
    propane.addComponent("propane", 1.0);
    propane.setMixingRule("classic");
    Stream vapour = new Stream("propane", propane);
    vapour.setFlowRate(3600.0, "kg/hr");
    vapour.run();
    Cooler condenser = new Cooler("condenser", vapour);
    condenser.setEnergyInput(-200.0e3);
    condenser.run();
    double vapourFraction = condenser.getOutletStream().getFluid().getBeta();
    double condensingTemperature = condenser.getOutletStream().getTemperature();
    assertTrue(vapourFraction > 0.05 && vapourFraction < 0.95);

    double loss = condenser.getExergyDestruction("kW", T0);
    assertEquals(-condenser.getExergyChange("kW", T0), loss, 1.0e-6);
    // Most of the heat is given off at the condensing temperature, and the rest at a higher one.
    assertTrue(loss > 200.0 * (1.0 - T0 / condensingTemperature));
    assertTrue(loss < 200.0 * (1.0 - T0 / vapour.getTemperature()));
    assertEquals(vapourFraction, condenser.getOutletStream().getFluid().getBeta(), 1.0e-12);
  }

  @Test
  void exchangerWithTwoStreamsUsesItsOwnBalance() {
    Stream warm = createRichGas("warm", 10000.0);
    warm.setTemperature(120.0, "C");
    warm.run();
    Stream cold = createRichGas("cold", 10000.0);
    cold.setTemperature(40.0, "C");
    cold.run();
    HeatExchanger exchanger = new HeatExchanger("exchanger", warm, cold);
    exchanger.setUAvalue(5000.0);
    exchanger.run();

    double loss = exchanger.getExergyDestruction("kW", T0);
    assertTrue(loss > 0.0);
    assertEquals(-exchanger.getExergyChange("kW", T0), loss, 0.1);
  }

  @Test
  void pipeThatLosesHeatHasAChangeAndANote() {
    Stream hotGas = createRichGas("hot gas", 50000.0);
    hotGas.setTemperature(90.0, "C");
    hotGas.run();
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", hotGas);
    pipe.setLength(5000.0);
    pipe.setElevation(0.0);
    pipe.setDiameter(0.4);
    pipe.setConstantSurfaceTemperature(5.0, "C");
    pipe.setHeatTransferCoefficient(50.0);
    ProcessSystem line = new ProcessSystem();
    line.add(hotGas);
    line.add(pipe);
    line.run();
    ExergyAnalysisReport.Entry entry = row(line.getExergyAnalysis(T0), "pipe");

    assertEquals(change(new StreamInterface[] {hotGas}, pipe.getOutletStream()), entry.getExergyChange("kW"), 0.1);
    assertTrue(entry.getExergyChange("kW") < -10.0);
    assertEquals(0.0, entry.getExergyDestructionJ(), 0.0);
    assertNotNull(entry.getNote());
  }
}
