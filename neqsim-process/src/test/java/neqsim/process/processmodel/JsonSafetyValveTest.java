package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.costestimation.equipmentlist.EquipmentList;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.safety.overpressure.OverpressureStudyResult;
import neqsim.process.safety.overpressure.SafetyValveReliefSizing;
import neqsim.process.util.report.ProcessValidator;

/**
 * Tests safety valves and their relief cases in process JSON.
 *
 * @author ESOL
 * @version 1.0
 */
class JsonSafetyValveTest {
  /** Feed and vessel with gas and liquid at 18 bara and 15 degrees Celsius. */
  private static final String VESSEL = "{'fluid':{'model':'SRK','temperature':288.15,'pressure':18.0,"
      + "'mixingRule':'classic','components':{'ethane':0.5,'propane':0.5}},'process':["
      + "{'type':'Stream','name':'feed','properties':{'flowRate':[10000.0,'kg/hr']}},"
      + "{'type':'Separator','name':'V-100','inlet':'feed','properties':{'internalDiameter':1.2,"
      + "'separatorLength':4.0}},"
      + "{'type':'Heater','name':'E-100','inlet':'V-100.gasOut','properties':{'outTemperature':[30.0,'C']}},"
      + "{'type':'ThrottlingValve','name':'LV-100','inlet':'V-100.liquidOut','properties':{'outletPressure':"
      + "[5.0,'bara']}},";

  /**
   * Runs the vessel with more units.
   *
   * @param units unit definitions after the vessel, with single quotes
   * @return build result
   */
  private static SimulationResult run(String units) {
    return ProcessSystem.fromJsonAndRun((VESSEL + units + "]}").replace('\'', '"'));
  }

  /**
   * Describes a safety valve on the gas outlet.
   *
   * @param properties properties with single quotes
   * @return unit definition
   */
  private static String gasValve(String properties) {
    return "{'type':'SafetyValve','name':'PSV-100','inlet':'V-100.gasOut','properties':{" + properties + "}}";
  }

  /**
   * Gets the safety valve of a successful run.
   *
   * @param result build result
   * @return safety valve on the gas outlet
   */
  private static SafetyValve valve(SimulationResult result) {
    assertFalse(result.isError(), () -> result.getErrors().toString());
    return (SafetyValve) result.getProcessSystem().getUnit("PSV-100");
  }

  /** Below the set pressure the valve takes nothing from the gas that goes to the heater. */
  @Test
  void closedValveHasNoFlow() {
    SimulationResult result = run(gasValve("'pressureSpec':25.0")
        + ",{'type':'Mixer','name':'flare header','inlets':['PSV-100.outlet','LV-100.outlet']}");
    SafetyValve valve = valve(result);
    ProcessSystem process = result.getProcessSystem();
    assertTrue(valve.isClosedInSteadyState());
    assertEquals(0.0, valve.getPercentValveOpening());
    assertEquals(0.0, valve.getOutletStream().getFlowRate("kg/hr"), 1e-9);
    assertEquals(0.0, valve.getMassBalance("kg/hr"));
    double gas = ((Separator) process.getUnit("V-100")).getGasOutStream().getFlowRate("kg/hr");
    assertEquals(gas, process.getUnit("E-100").getOutletStreams().get(0).getFlowRate("kg/hr"), 1e-6);
    assertEquals(10000.0 - gas, ((Mixer) process.getUnit("flare header")).getOutletStream().getFlowRate("kg/hr"), 1e-3);
    assertEquals(List.of(), ProcessValidator.safetyValveIssues(process));
  }

  /** The valve opens when the vessel pressure reaches the set pressure, and closes again. */
  @Test
  void followsTheInletPressure() {
    SimulationResult result = run(gasValve("'pressureSpec':25.0,'outletPressure':[2.0,'bara']"));
    SafetyValve valve = valve(result);
    ProcessSystem process = result.getProcessSystem();
    // The coefficient for a later transient comes from the normal flow.
    assertTrue(valve.getKv() > 0.0 && Double.isFinite(valve.getKv()));
    assertEquals(0.0, valve.getOutletStream().getFlowRate("kg/hr"), 1e-9);
    valve.setPressureSpec(18.0);
    assertTrue(valve.needRecalculation());
    process.run();
    assertFalse(valve.isClosedInSteadyState());
    assertEquals(valve.getInletStream().getFlowRate("kg/hr"), valve.getOutletStream().getFlowRate("kg/hr"), 1e-6);
    assertEquals(2.0, valve.getOutletStream().getPressure("bara"), 1e-9);
    assertTrue(ProcessValidator.safetyValveIssues(process).get(0).message.contains("is open"));
    ((Stream) process.getUnit("feed")).setPressure(17.0, "bara");
    process.run();
    assertTrue(valve.isClosedInSteadyState());
    assertEquals(0.0, valve.getOutletStream().getFlowRate("kg/hr"), 1e-9);
  }

  /** A stream that only goes to a closed valve has nowhere to go. */
  @Test
  void reportsInletWithoutOtherEquipment() {
    SimulationResult result = run("{'type':'Stream','name':'vent','properties':{'flowRate':[500.0,'kg/hr']}},"
        + "{'type':'SafetyValve','name':'PSV-100','inlet':'vent','properties':{'pressureSpec':25.0}}");
    assertTrue(valve(result).isClosedInSteadyState());
    List<ProcessValidator.ValidationIssue> issues = ProcessValidator.safetyValveIssues(result.getProcessSystem());
    assertEquals(1, issues.size());
    assertTrue(issues.get(0).message.contains("500.0 kg/h is not connected to other equipment"));
  }

  /** The behaviour from before the setting stays available, and is the default in Java. */
  @Test
  void canPassTheReliefLoadBelowTheSetPressure() {
    SafetyValve valve = valve(run(gasValve("'pressureSpec':25.0,'closedBelowSetPressure':false")));
    assertEquals(valve.getInletStream().getFlowRate("kg/hr"), valve.getOutletStream().getFlowRate("kg/hr"), 1e-6);
    assertFalse(new SafetyValve("Java valve").isClosedBelowSetPressure());
    assertFalse(valve(run(gasValve("'percentValveOpening':100.0"))).isClosedInSteadyState());
  }

  /** A transient run ignores the steady-state position and lifts the valve above the set pressure. */
  @Test
  void transientStillFollowsTheLiftCurve() {
    SafetyValve valve = valve(
        run(gasValve("'pressureSpec':25.0,'fullOpenPressure':27.0,'outletPressure':[2.0,'bara'],'cv':20.0")));
    valve.setCalculateSteadyState(false);
    valve.getInletStream().setPressure(26.0, "bara");
    valve.getInletStream().run();
    valve.runTransient(0.1, UUID.randomUUID());
    assertEquals(50.0, valve.getPercentValveOpening(), 1e-9);
    assertFalse(valve.isClosedInSteadyState());
    assertTrue(valve.getOutletStream().getFlowRate("kg/hr") > 0.0);
  }

  /** The fire load is the API 521 heat input divided by the latent heat, and the largest case gives the orifice. */
  @Test
  void sizesFireAndBlockedOutlet() {
    SimulationResult result = run(gasValve("'pressureSpec':25.0,'reliefSizing':{'backPressure_bara':2.0,'cases':["
        + "{'type':'fire','vessel':'V-100'},{'name':'no outlet','type':'blockedOutlet','reliefRate_kg_h':10000}]}"));
    SafetyValveReliefSizing sizing = SafetyValveReliefSizing.calculate(valve(result)).get();
    assertTrue(sizing.isSized(), () -> sizing.getWarnings().toString());
    OverpressureStudyResult fire = sizing.getStudy().getScenarioResults().get(0);
    double wettedArea = ((Separator) result.getProcessSystem().getUnit("V-100")).getWettedArea();
    double heatInput = 70900.0 * Math.pow(wettedArea, 0.82);
    assertEquals(heatInput / fire.getGoverningScenario().getLatentHeatJPerKg(),
        fire.getGoverningScenario().getReliefRateKgPerS(), 0.01 * fire.getGoverningScenario().getReliefRateKgPerS());
    // The first vapour holds more ethane than the liquid, and the liquid boils well above the operating temperature.
    assertTrue(fire.getGoverningScenario().getReliefTemperatureK() > 300.0);

    OverpressureStudyResult blocked = sizing.getStudy().getScenarioResults().get(1);
    double k = blocked.getGoverningScenario().getSpecificHeatRatio();
    double relievingPressure = (25.0 + 0.1 * (25.0 - 1.01325)) * 1.0e5;
    double criticalFlux = relievingPressure * Math.sqrt(k * Math.pow(2.0 / (k + 1.0), (k + 1.0) / (k - 1.0)))
        * Math.sqrt(
            blocked.getGoverningScenario().getMolarMassKgPerMol() / (blocked.getGoverningScenario().getCompressibility()
                * 8.314 * blocked.getGoverningScenario().getReliefTemperatureK()));
    double area = 10000.0 / 3600.0 / (0.975 * criticalFlux);
    assertEquals(area, blocked.getRequiredAreaM2(), 0.005 * area);
    assertEquals("no outlet", sizing.getStudy().getGoverningScenario().getName());
    assertEquals("H", sizing.getStudy().getRecommendedOrifice());
  }

  /** The equipment list holds the orifice, and a hold when it is not known. */
  @Test
  void equipmentListHasTheOrifice() {
    String sizing = "'pressureSpec':25.0,'reliefSizing':{'cases':[{'type':'TYPE'}]}";
    EquipmentListItem sized = listedValve(run(gasValve(sizing.replace("TYPE", "blockedOutlet"))));
    assertTrue(sized.getSize().startsWith("API 526 orifice "), sized.getSize());
    assertTrue(sized.getKeyData().startsWith("Set 25.0 bara, required "), sized.getKeyData());
    EquipmentListItem open = listedValve(run(gasValve(sizing.replace("TYPE", "thermalExpansion"))));
    assertFalse(open.getSize().contains("orifice"));
    assertTrue(open.toMap().toString().contains("Relief cases are not sized"));
  }

  /**
   * Gets the safety valve from the equipment list.
   *
   * @param result build result
   * @return list item
   */
  private static EquipmentListItem listedValve(SimulationResult result) {
    return new EquipmentList(result.getProcessSystem()).getValves().stream()
        .filter(item -> "SafetyValve".equals(item.getNeqsimClass())).findFirst().get();
  }

  /** Gas at its dew point stays gas when it is compressed, where a constant temperature would give a liquid. */
  @Test
  void blockedOutletCompressesTheGas() {
    SafetyValve valve = valve(run(gasValve("'pressureSpec':25.0,'reliefSizing':{'cases':[{'type':'blockedOutlet'}]}")));
    OverpressureStudyResult blocked = SafetyValveReliefSizing.calculate(valve).get().getStudy().getScenarioResults()
        .get(0);
    assertEquals("VAPOUR", blocked.getGoverningScenario().getPhase().name());
    assertTrue(blocked.getGoverningScenario().getReliefTemperatureK() > 300.0);
    assertEquals(valve.getInletStream().getFlowRate("kg/sec"), blocked.getGoverningScenario().getReliefRateKgPerS(),
        1e-9);
  }

  /** The expanding volume of a shut-in liquid is beta Q / (rho cp). */
  @Test
  void sizesThermalExpansion() {
    String liquidValve = gasValve(
        "'pressureSpec':25.0,'reliefSizing':{'cases':[{'type':'thermalExpansion'," + "'heatInput_kW':HEAT}]}")
        .replace("V-100.gasOut", "V-100.liquidOut");
    double small = thermalRate(liquidValve.replace("HEAT", "50"));
    double large = thermalRate(liquidValve.replace("HEAT", "100"));
    assertEquals(2.0 * small, large, 1e-9);
    // 0.0056 1/K and 3140 J/(kg K) for this light liquid
    assertEquals(0.0056 * 50000.0 / 3140.0, small, 0.02 * small);
  }

  /**
   * Gets the relief rate of the first case.
   *
   * @param unit valve definition
   * @return rate in kg/s
   */
  private static double thermalRate(String unit) {
    SafetyValveReliefSizing sizing = SafetyValveReliefSizing.calculate(valve(run(unit))).get();
    assertTrue(sizing.isSized(), () -> sizing.getWarnings().toString());
    return sizing.getStudy().getGoverningScenario().getReliefRateKgPerS();
  }

  /** A case that cannot be calculated gives a warning, and no orifice is selected from the others. */
  @Test
  void unresolvedCaseGivesNoOrifice() {
    SimulationResult result = run(gasValve("'pressureSpec':25.0,'reliefSizing':{'cases':[{'type':'blockedOutlet'},"
        + "{'type':'thermalExpansion','heatInput_kW':50}]}"));
    SafetyValveReliefSizing sizing = SafetyValveReliefSizing.calculate(valve(result)).get();
    assertFalse(sizing.isSized());
    assertEquals("not sized", sizing.toMap().get("status"));
    assertFalse(sizing.toMap().containsKey("orifice"));
    assertTrue(ProcessValidator.safetyValveIssues(result.getProcessSystem()).stream()
        .anyMatch(issue -> issue.message.contains("is not a liquid at the operating pressure")));
  }

  /** The fire formula is for liquid, so a dry vessel is refused and not sized from an assumed level. */
  @Test
  void dryVesselGivesNoFireLoad() {
    String dry = (VESSEL + gasValve("'pressureSpec':25.0,'reliefSizing':{'cases':[{'type':'fire','vessel':'V-100'}]}")
        + "]}").replace("288.15", "330.15").replace('\'', '"');
    SafetyValveReliefSizing sizing = SafetyValveReliefSizing.calculate(valve(ProcessSystem.fromJsonAndRun(dry))).get();
    assertFalse(sizing.isSized());
    assertTrue(sizing.getWarnings().get(0).contains("has no liquid"));
  }

  /**
   * A wrong definition stops the build.
   *
   * @param sizing value of reliefSizing
   * @param message expected part of the message
   */
  @ParameterizedTest
  @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
      "{'cases':[{'type':'fire','wetedArea_m2':3}]} | unknown field 'wetedArea_m2'",
      "{'cases':[{'type':'blockedOutlet','heatInput_kW':3}]} | unknown field 'heatInput_kW'",
      "{'cases':[{'type':'flood'}]} | Unknown relief case type 'flood'",
      "{'cases':[{'type':'fire','vessel':'E-100'}]} | is not a separator",
      "{'cases':[{'type':'blockedOutlet','reliefRate_kg_h':-1}]} | above zero",
      "{'cases':[{'type':'blockedOutlet','reliefRate_kg_h':'12 t/h'}]} | must be a number",
      "{'cases':[{'type':'fire'},{'type':'fire'}]} | Duplicate relief case name", "{'cases':[]} | at least one entry",
      "{'set':3,'cases':[{'type':'fire'}]} | unknown field 'set'"})
  void refusesWrongInput(String sizing, String message) {
    SimulationResult result = run(gasValve("'pressureSpec':25.0,'reliefSizing':" + sizing));
    assertTrue(result.isError());
    assertEquals("INVALID_RELIEF_SIZING", result.getErrors().get(0).getCode());
    assertTrue(result.getErrors().get(0).getMessage().contains(message), result.getErrors().get(0).getMessage());
  }

  /** Relief cases without a set pressure would be sized for the default of the class. */
  @Test
  void reliefSizingNeedsTheSetPressure() {
    SimulationResult result = run(gasValve("'reliefSizing':{'cases':[{'type':'blockedOutlet'}]}"));
    assertTrue(result.isError());
    assertTrue(result.getErrors().get(0).getMessage().contains("pressureSpec"));
  }

  /** An exported process gives the same orifice when it is built again. */
  @Test
  void exportKeepsTheReliefCases() {
    SimulationResult first = run(gasValve("'pressureSpec':25.0,'reliefSizing':{"
        + "'maximumAllowableWorkingPressure_bara':26.0,'backPressure_bara':2.0,'cases':[{'type':'fire',"
        + "'vessel':'V-100','drainageAndFirefighting':true},{'type':'fire','name':'area','wettedArea_m2':5.0,"
        + "'vessel':'V-100'},{'type':'blockedOutlet','reliefRate_kg_h':9000,'relievingTemperature_C':60}]}"));
    SimulationResult second = ProcessSystem.fromJsonAndRun(new JsonProcessExporter().toJson(first.getProcessSystem()));
    assertTrue(valve(second).isClosedInSteadyState());
    assertEquals(SafetyValveReliefSizing.calculate(valve(first)).get().toMap().toString(),
        SafetyValveReliefSizing.calculate(valve(second)).get().toMap().toString());
  }

  /**
   * The example in the JSON guide runs and gives the numbers in its text.
   *
   * @throws IOException if the guide cannot be read
   */
  @Test
  void documentedExampleGivesTheDocumentedOrifice() throws IOException {
    Path guide = Path.of("docs/integration/web_api_json_process_builder.md");
    if (!Files.exists(guide)) {
      guide = Path.of("..").resolve(guide);
    }
    String text = Files.readString(guide);
    String fence = "```";
    int start = text.indexOf(fence + "json", text.indexOf("<!-- safety-valve-example -->")) + 7;
    SafetyValve valve = valve(ProcessSystem.fromJsonAndRun(text.substring(start, text.indexOf(fence, start))));
    OverpressureStudyResult study = SafetyValveReliefSizing.calculate(valve).get().getStudy();
    assertEquals(221.0, study.getScenarioResults().get(0).getRequiredAreaM2() * 1.0e6, 0.5);
    assertEquals(399.0, study.getRequiredAreaM2() * 1.0e6, 0.5);
    assertEquals("H", study.getRecommendedOrifice());
  }
}
