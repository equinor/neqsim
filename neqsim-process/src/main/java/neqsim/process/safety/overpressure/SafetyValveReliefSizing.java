package neqsim.process.safety.overpressure;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ReliefSizingBasis;
import neqsim.process.equipment.valve.ReliefSizingBasis.CaseType;
import neqsim.process.equipment.valve.ReliefSizingBasis.ReliefCase;
import neqsim.process.equipment.valve.SafetyValve;
import neqsim.process.util.fire.BlockedInLiquidExpansionAnalysis;
import neqsim.thermo.system.SystemInterface;

/**
 * Orifice of one safety valve that covers all relief cases of its {@link ReliefSizingBasis}.
 *
 * <p>
 * The flowsheet gives the fluid at the valve inlet, and the liquid and the wetted area of a protected vessel. Each case
 * turns these into a relief rate and the properties of the relieving fluid at the relieving pressure. The sizing itself
 * is done by {@link OverpressureProtectionStudy}:
 * </p>
 * <ul>
 * <li>{@link CaseType#FIRE}: heat from a pool fire on the wetted area, divided by the latent heat
 * ({@link FireCaseRelief}).</li>
 * <li>{@link CaseType#BLOCKED_OUTLET}: all inflow has to leave through the valve. The inflow is the flow of the stream
 * at the valve inlet unless a rate is given. Without a temperature, the fluid is compressed isentropically from the
 * operating pressure to the relieving pressure. Keeping the operating temperature could turn a gas near its dew point
 * into a liquid.</li>
 * <li>{@link CaseType#THERMAL_EXPANSION}: a shut-in liquid that is heated. The mass flow is the heat input times the
 * cubic expansion coefficient, divided by the heat capacity of the liquid.</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.0
 */
public final class SafetyValveReliefSizing {
  /** Square millimetres in one square metre. */
  private static final double MM2_PER_M2 = 1.0e6;
  /** Square millimetres in one square inch. */
  private static final double MM2_PER_IN2 = 645.16;
  /** Temperature step for the numerical expansion coefficient in K. */
  private static final double EXPANSION_STEP_K = 1.0;

  /** Aggregate study result. */
  private final OverpressureStudyResult study;
  /** Findings that need attention, each with the name of its case. */
  private final List<String> warnings;

  /**
   * Creates the result.
   *
   * @param study aggregate study result
   * @param warnings findings that need attention
   */
  private SafetyValveReliefSizing(OverpressureStudyResult study, List<String> warnings) {
    this.study = study;
    this.warnings = Collections.unmodifiableList(warnings);
  }

  /**
   * Gets the study result. It has no governing case and no orifice when a case could not be sized.
   *
   * @return study result with one entry for each case
   */
  public OverpressureStudyResult getStudy() {
    return study;
  }

  /**
   * Gets findings that need attention.
   *
   * @return messages, or an empty list
   */
  public List<String> getWarnings() {
    return warnings;
  }

  /**
   * Tells if all cases were sized.
   *
   * @return true when there is an orifice that covers all cases
   */
  public boolean isSized() {
    return study.getGoverningScenario() != null;
  }

  /**
   * Gets the results as plain values for JSON reports. Values that were not found are left out.
   *
   * @return governing case, area and orifice, followed by each case
   */
  public Map<String, Object> toMap() {
    Map<String, Object> report = new LinkedHashMap<String, Object>();
    report.put("status", isSized() ? "sized" : "not sized");
    putFinite(report, "maximumAllowableWorkingPressure_bara", study.getItem().getMaximumAllowableWorkingPressureBara());
    putFinite(report, "backPressure_bara", study.getItem().getBackPressureBara());
    if (isSized()) {
      report.put("governingCase", study.getGoverningScenario().getName());
      putSizing(report, study);
    }
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    for (OverpressureStudyResult single : study.getScenarioResults()) {
      rows.add(caseMap(single));
    }
    report.put("cases", rows);
    if (!warnings.isEmpty()) {
      report.put("warnings", new ArrayList<String>(warnings));
    }
    return report;
  }

  /**
   * Describes one case.
   *
   * @param single study result of the case
   * @return values for JSON reports
   */
  private static Map<String, Object> caseMap(OverpressureStudyResult single) {
    ReliefScenario scenario = single.getGoverningScenario();
    Map<String, Object> row = new LinkedHashMap<String, Object>();
    row.put("name", scenario.getName());
    row.put("cause", scenario.getCause().getLabel());
    putFinite(row, "relievingPressure_bara",
        OverpressureProtectionStudy.relievingPressureBara(single.getItem(), scenario.getCause()));
    putFinite(row, "reliefRate_kg_h", scenario.getReliefRateKgPerHr());
    if (Double.isFinite(single.getRequiredAreaM2())) {
      row.put("phase", scenario.getPhase().name());
      putFinite(row, "relievingTemperature_C", scenario.getReliefTemperatureK() - 273.15);
      putSizing(row, single);
    }
    row.put("basis", scenario.getAssumptions());
    return row;
  }

  /**
   * Adds area and orifice.
   *
   * @param target map to extend
   * @param sized study result with an area
   */
  private static void putSizing(Map<String, Object> target, OverpressureStudyResult sized) {
    putFinite(target, "requiredArea_mm2", sized.getRequiredAreaM2() * MM2_PER_M2);
    target.put("orifice", sized.getRecommendedOrifice());
    putFinite(target, "orificeArea_mm2", sized.getSelectedAreaIn2() * MM2_PER_IN2);
    target.put("singleOrificeAdequate", sized.isCapacityAdequate());
  }

  /**
   * Adds a number if it is finite, because JSON has no NaN.
   *
   * @param target map to extend
   * @param key name of the value
   * @param value number
   */
  private static void putFinite(Map<String, Object> target, String key, double value) {
    if (Double.isFinite(value)) {
      target.put(key, value);
    }
  }

  /**
   * Sizes a safety valve for its relief cases with the present inlet stream and set pressure. A case that cannot be
   * calculated gives a warning, and then no orifice is selected.
   *
   * @param valve valve in a solved process
   * @return required area, orifice and the evidence for each case, or empty without relief cases or inlet stream
   */
  public static Optional<SafetyValveReliefSizing> calculate(SafetyValve valve) {
    ReliefSizingBasis basis = valve.getReliefSizingBasis();
    if (basis == null || basis.getCases().isEmpty() || valve.getInletStream() == null) {
      return Optional.empty();
    }
    return Optional.of(evaluate(basis, valve.getName(), valve.getInletStream(), valve.getPressureSpec()));
  }

  /**
   * Sizes a valve for all cases.
   *
   * @param basis relief cases
   * @param name name of the valve
   * @param inlet solved stream at the valve inlet
   * @param setPressureBara set pressure in bara
   * @return sizing result
   */
  private static SafetyValveReliefSizing evaluate(ReliefSizingBasis basis, String name, StreamInterface inlet,
      double setPressureBara) {
    double workingPressure = basis.getMaximumAllowableWorkingPressureBara();
    ProtectedItem item = new ProtectedItem(name, Double.isNaN(workingPressure) ? setPressureBara : workingPressure)
        .setReliefSetPressureBara(setPressureBara).setBackPressureBara(basis.getBackPressureBara());
    OverpressureProtectionStudy study = new OverpressureProtectionStudy(item);
    List<String> warnings = new ArrayList<String>();
    for (ReliefCase reliefCase : basis.getCases()) {
      ReliefScenario scenario;
      try {
        scenario = scenario(reliefCase, inlet, item);
        for (String assumption : scenario.getAssumptions()) {
          if (assumption.startsWith("WARNING: ")) {
            warnings.add(reliefCase.getName() + ": " + assumption.substring("WARNING: ".length()));
          }
        }
      } catch (RuntimeException failure) {
        // An undefined rate keeps the case in the study, so that no orifice is selected without it.
        scenario = new ReliefScenario.Builder(reliefCase.getName(), cause(reliefCase.getType()))
            .reliefRateKgPerS(Double.NaN).addAssumption("Not calculated: " + failure.getMessage()).build();
        warnings.add(reliefCase.getName() + ": " + failure.getMessage());
      }
      study.addScenario(scenario);
    }
    OverpressureStudyResult result = study.evaluate();
    warnings.addAll(result.getWarnings());
    return new SafetyValveReliefSizing(result, warnings);
  }

  /**
   * Calculates relief rate and relieving fluid of one case.
   *
   * @param reliefCase case input
   * @param inlet solved stream at the valve inlet
   * @param item protected item with set pressure
   * @return scenario for the overpressure study
   */
  private static ReliefScenario scenario(ReliefCase reliefCase, StreamInterface inlet, ProtectedItem item) {
    double pressure = OverpressureProtectionStudy.relievingPressureBara(item, cause(reliefCase.getType()));
    if (reliefCase.getType() == CaseType.FIRE) {
      return fire(reliefCase, inlet.getThermoSystem(), pressure);
    }
    if (reliefCase.getType() == CaseType.THERMAL_EXPANSION) {
      return thermalExpansion(reliefCase, inlet.getThermoSystem(), pressure);
    }
    return blockedOutlet(reliefCase, inlet, pressure);
  }

  /**
   * Calculates a pool fire around the vessel.
   *
   * @param reliefCase case input
   * @param inletFluid fluid at the valve inlet, used when no vessel is given
   * @param pressureBara relieving pressure in bara
   * @return scenario with the vapour that boils off
   */
  private static ReliefScenario fire(ReliefCase reliefCase, SystemInterface inletFluid, double pressureBara) {
    SystemInterface fluid = inletFluid;
    double area = reliefCase.getWettedAreaM2();
    Separator vessel = reliefCase.getVessel();
    if (vessel != null) {
      StreamInterface liquid = vessel.getLiquidOutStream();
      if (!(liquid.getFlowRate("kg/hr") > 1.0e-6)) {
        throw new IllegalArgumentException("vessel " + vessel.getName()
            + " has no liquid in the solved process, and the fire formula is for a vessel with liquid");
      }
      fluid = liquid.getThermoSystem();
      area = Double.isNaN(area) ? vessel.getWettedArea() : area;
    }
    if (!(area > 0.0)) {
      throw new IllegalArgumentException("a fire case needs a wetted area or a vessel with diameter, length and level");
    }
    FireCaseRelief fire = new FireCaseRelief().setName(reliefCase.getName()).setWettedAreaM2(area)
        .setHasDrainage(reliefCase.isDrainageAndFirefighting())
        .setHasFireFighting(reliefCase.isDrainageAndFirefighting()).setReliefPressureBara(pressureBara).setFluid(fluid);
    if (!Double.isNaN(reliefCase.getRelievingTemperatureK())) {
      fire.setReliefTemperatureC(reliefCase.getRelievingTemperatureK() - 273.15);
    }
    return fire.calculate();
  }

  /**
   * Calculates a blocked outlet, where all inflow leaves through the valve.
   *
   * @param reliefCase case input
   * @param inlet stream at the valve inlet
   * @param pressureBara relieving pressure in bara
   * @return scenario with the inflow at the relieving pressure
   */
  private static ReliefScenario blockedOutlet(ReliefCase reliefCase, StreamInterface inlet, double pressureBara) {
    boolean rateGiven = !Double.isNaN(reliefCase.getReliefRateKgPerS());
    double rate = rateGiven ? reliefCase.getReliefRateKgPerS() : inlet.getFlowRate("kg/sec");
    if (!(rate > 0.0)) {
      throw new IllegalArgumentException("the stream at the valve inlet has no flow. Give the relief rate");
    }
    double temperature = reliefCase.getRelievingTemperatureK();
    boolean temperatureGiven = !Double.isNaN(temperature);
    ReliefPhaseProperties state = temperatureGiven
        ? ReliefPhaseProperties.at(inlet.getThermoSystem(), pressureBara, temperature)
        : ReliefPhaseProperties.compressedTo(inlet.getThermoSystem(), pressureBara);
    ReliefScenario.Builder builder = new ReliefScenario.Builder(reliefCase.getName(), ReliefCause.BLOCKED_OUTLET);
    state.applyTo(builder);
    return builder.reliefRateKgPerS(rate)
        .addAssumption(rateGiven ? "Relief rate from the input" : "Relief rate is the flow of the valve inlet stream")
        .addAssumption(temperatureGiven ? "Relieving temperature from the input"
            : "Relieving temperature after isentropic compression from the operating pressure")
        .build();
  }

  /**
   * Calculates the thermal expansion of a shut-in liquid.
   *
   * <p>
   * The volume grows with beta Q / (rho cp) per second, so the mass flow that keeps the pressure constant is beta Q /
   * cp.
   * </p>
   *
   * @param reliefCase case input
   * @param fluid liquid at the valve inlet
   * @param pressureBara relieving pressure in bara
   * @return scenario with the liquid that has to leave
   */
  private static ReliefScenario thermalExpansion(ReliefCase reliefCase, SystemInterface fluid, double pressureBara) {
    if (Double.isNaN(reliefCase.getHeatInputW())) {
      throw new IllegalArgumentException("a thermal expansion case needs the heat input");
    }
    // Gas near its dew point would be a liquid at the relieving pressure, but a gas is not shut in as a liquid.
    if (fluid.hasPhaseType("gas")) {
      throw new IllegalArgumentException("the fluid at the valve inlet is not a liquid at the operating pressure");
    }
    double temperature = Double.isNaN(reliefCase.getRelievingTemperatureK()) ? fluid.getTemperature()
        : reliefCase.getRelievingTemperatureK();
    ReliefPhaseProperties liquid = ReliefPhaseProperties.at(fluid, pressureBara, temperature);
    if (liquid.phase != ReliefPhase.LIQUID) {
      throw new IllegalArgumentException("the fluid at the valve inlet is not a liquid at the relieving pressure");
    }
    SystemInterface relieving = fluid.clone();
    relieving.setPressure(pressureBara, "bara");
    relieving.setTemperature(temperature);
    double expansion = BlockedInLiquidExpansionAnalysis.estimateThermalExpansionCoefficient(relieving,
        EXPANSION_STEP_K);
    if (!(expansion > 0.0)) {
      throw new IllegalArgumentException("the liquid does not expand when it is heated at this temperature");
    }
    ReliefScenario.Builder builder = new ReliefScenario.Builder(reliefCase.getName(), ReliefCause.THERMAL_EXPANSION);
    liquid.applyTo(builder);
    return builder.reliefRateKgPerS(expansion * reliefCase.getHeatInputW() / liquid.liquidHeatCapacityJPerKgK)
        .addAssumption(String.format(java.util.Locale.ROOT,
            "Relief rate = expansion coefficient %.3g 1/K * heat input / heat capacity %.0f J/(kg K)", expansion,
            liquid.liquidHeatCapacityJPerKgK))
        .build();
  }

  /**
   * Finds the cause that the overpressure study uses for a case.
   *
   * @param type case type
   * @return cause of the relief demand
   */
  private static ReliefCause cause(CaseType type) {
    switch (type) {
    case FIRE:
      return ReliefCause.FIRE;
    case THERMAL_EXPANSION:
      return ReliefCause.THERMAL_EXPANSION;
    default:
      return ReliefCause.BLOCKED_OUTLET;
    }
  }
}
