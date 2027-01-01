package neqsim.thermodynamicoperations;

import java.awt.BorderLayout;
import java.awt.Container;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.api.ioc.CalculationResult;
import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemProperties;
import neqsim.thermo.system.SystemSAFTVRMie;
import neqsim.thermo.system.SystemSoreideWhitson;
import neqsim.thermo.system.SystemWaterIF97;
import neqsim.thermodynamicoperations.flashops.CorrectedVolumeTVflash;
import neqsim.thermodynamicoperations.flashops.WaterIF97Flash;
import neqsim.thermodynamicoperations.flashops.CalcIonicComposition;
import neqsim.thermodynamicoperations.flashops.CriticalPointFlash;
import neqsim.thermodynamicoperations.flashops.OptimizedVUflash;
import neqsim.thermodynamicoperations.flashops.PHflash;
import neqsim.thermodynamicoperations.flashops.PHflashSingleComp;
import neqsim.thermodynamicoperations.flashops.PHsolidFlash;
import neqsim.thermodynamicoperations.flashops.PSFlash;
import neqsim.thermodynamicoperations.flashops.PSFlashGERG2008;
import neqsim.thermodynamicoperations.flashops.PSFlashLeachman;
import neqsim.thermodynamicoperations.flashops.PSFlashVega;
import neqsim.thermodynamicoperations.flashops.PSflashSingleComp;
import neqsim.thermodynamicoperations.flashops.PSsolidFlash;
import neqsim.thermodynamicoperations.flashops.PVFflash;
import neqsim.thermodynamicoperations.flashops.PVflash;
import neqsim.thermodynamicoperations.flashops.PVrefluxflash;
import neqsim.thermodynamicoperations.flashops.SaturateWithWater;
import neqsim.thermodynamicoperations.flashops.SolidFlash1;
import neqsim.thermodynamicoperations.flashops.THflash;
import neqsim.thermodynamicoperations.flashops.TPflash;
import neqsim.thermodynamicoperations.flashops.TPflashSAFT;
import neqsim.thermodynamicoperations.flashops.TPgradientFlash;
import neqsim.thermodynamicoperations.flashops.TSFlash;
import neqsim.thermodynamicoperations.flashops.TUflash;
import neqsim.thermodynamicoperations.flashops.TVflash;
import neqsim.thermodynamicoperations.flashops.VHflashQfunc;
import neqsim.thermodynamicoperations.flashops.VUflashPureEOSCG;
import neqsim.thermodynamicoperations.flashops.VUflashSingleComp;
import neqsim.thermodynamicoperations.flashops.dTPflash;
import neqsim.thermodynamicoperations.flashops.saturationops.AddIonToScaleSaturation;
import neqsim.thermodynamicoperations.flashops.saturationops.AsphalteneOnsetPressureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.AsphalteneOnsetTemperatureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.BubblePointPressureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.BubblePointPressureFlashDer;
import neqsim.thermodynamicoperations.flashops.saturationops.BubblePointTemperatureNoDer;
import neqsim.thermodynamicoperations.flashops.saturationops.CalcSaltSatauration;
import neqsim.thermodynamicoperations.flashops.saturationops.CalciumSulfatePhaseBoundaryQualification;
import neqsim.thermodynamicoperations.flashops.saturationops.CapillaryDewPointFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.CheckScalePotential;
import neqsim.thermodynamicoperations.flashops.saturationops.ConstantDutyFlashInterface;
import neqsim.thermodynamicoperations.flashops.saturationops.ConstantDutyPressureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.ConstantDutyTemperatureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.CricondenbarFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.DewPointPressureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.DewPointTemperatureFlashDer;
import neqsim.thermodynamicoperations.flashops.saturationops.ElectrolytePhaseBoundaryFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.ElectrolytePhaseBoundaryResult;
import neqsim.thermodynamicoperations.flashops.saturationops.FreezingPointResult;
import neqsim.thermodynamicoperations.flashops.saturationops.FreezingPointTemperatureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.HCdewPointPressureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.HydrateEquilibriumLine;
import neqsim.thermodynamicoperations.flashops.saturationops.HydrateEquilibriumDiagnostics;
import neqsim.thermodynamicoperations.flashops.saturationops.PitzerHydrateFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.HydrateFormationPressureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.HydrateFormationTemperatureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.MethaneIceHydrateEquilibrium;
import neqsim.thermodynamicoperations.flashops.saturationops.HydrateInhibitorConcentrationFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.HydrateInhibitorwtFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.MultiSaltPrecipitation;
import neqsim.thermodynamicoperations.flashops.saturationops.MultiSaltPrecipitationResult;
import neqsim.thermodynamicoperations.flashops.saturationops.SaltPrecipitationResult;
import neqsim.thermodynamicoperations.flashops.saturationops.SaltSaturationResult;
import neqsim.thermodynamicoperations.flashops.saturationops.SolidComplexTemperatureCalc;
import neqsim.thermodynamicoperations.flashops.saturationops.SolidComplexTemperatureResult;
import neqsim.thermodynamicoperations.flashops.saturationops.WATcalc;
import neqsim.thermodynamicoperations.flashops.saturationops.WaterDewPointEquilibriumLine;
import neqsim.thermodynamicoperations.flashops.saturationops.WaterDewPointTemperatureFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.WaterDewPointTemperatureMultiphaseFlash;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.CricondenBarFlash;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.CricondenThermFlash;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.HPTphaseEnvelope;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTPhaseEnvelopeMichelsen;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTphaseEnvelopeNew3;
import neqsim.thermodynamicoperations.phaseenvelopeops.reactivecurves.PloadingCurve2;
import neqsim.thermodynamicoperations.propertygenerator.OLGApropertyTableGeneratorWaterKeywordFormat;
import neqsim.thermodynamicoperations.propertygenerator.OLGApropertyTableGeneratorWaterStudents;
import neqsim.thermodynamicoperations.propertygenerator.OLGApropertyTableGeneratorWaterStudentsPH;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.exception.IsNaNException;

/**
 * Class for running thermodynamic calculations on a {@link SystemInterface}.
 *
 * <p>
 * This class dispatches flash, phase-boundary, hydrate, solid, and related calculations to their corresponding
 * operation implementations. Construct it with a thermodynamic system, then call the method for the desired
 * calculation. Operations generally update that associated system in place; {@link #getOperation()} provides access to
 * the most recently selected operation and its results.
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ThermodynamicOperations implements java.io.Serializable, Cloneable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ThermodynamicOperations.class);

  private transient Thread thermoOperationThread = new Thread();
  private OperationInterface operation = null;

  SystemInterface system = null;
  boolean writeFile = false;
  String fileName = null;
  private boolean runAsThread = false;
  protected String[][] resultTable = null;

  /**
   * Constructor for ThermodynamicOperations.
   */
  public ThermodynamicOperations() {
  }

  /**
   * Constructor for ThermodynamicOperations.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public ThermodynamicOperations(SystemInterface system) {
    this.system = system;
  }

  /**
   * Getter for the field <code>system</code>.
   *
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SystemInterface getSystem() {
    return system;
  }

  /**
   * Setter for the field <code>system</code>.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public void setSystem(SystemInterface system) {
    this.system = system;
  }

  /**
   * Perform a temperature-pressure flash with fluid phases and one pure solid phase. Components selected through
   * {@link SystemInterface#setSolidPhaseCheck(String)} remain the only allowed solid candidates. When solid checking
   * has not been enabled, all components are checked.
   *
   * @throws UnsupportedOperationException if multiple selected components are predicted to precipitate
   */
  public void TPSolidflash() {
    operation = new SolidFlash1(system);
    getOperation().run();
  }

  /**
   * Perform a flash at given temperature, pressure and specified volume. The number of moles in the system are changed
   * to match the specified volume.
   *
   * @param volumeSpec is the specified volume
   * @param unit Supported units are m3
   */
  public void TPVflash(double volumeSpec, String unit) {
    unit = "m3";
    TPflashForModel();
    double startVolume = system.getVolume(unit);
    system.setTotalNumberOfMoles(system.getTotalNumberOfMoles() * volumeSpec / startVolume);
    system.init(3);
  }

  /**
   * Perform a temperature-pressure flash with historical solver selection.
   *
   * <p>
   * When the fluid model is known, use {@link #TPflashSAFT()} or {@link #TPflashSoreideWhitson()} for those models. Use
   * {@link #TPflashForModel()} when accepting a fluid model at runtime.
   */
  public void TPflash() {
    runTPflashForModel();
  }

  /**
   * Runs a synchronous neutral SRK or PR flash with a checked two-phase fugacity tolerance. Single-phase results
   * require no interphase check. A failed refinement restores the ordinary split.
   *
   * @param tolerance positive finite bound on the maximum absolute log-fugacity ratio
   * @throws IllegalArgumentException for invalid tolerances or unsupported systems
   * @throws IllegalStateException for asynchronous use or an unconfirmed equilibrium
   */
  public void TPflash(double tolerance) {
    if (!(tolerance > 0.0) || !Double.isFinite(tolerance)) {
      throw new IllegalArgumentException("Fugacity tolerance must be finite and positive");
    }
    if (isRunAsThread()) {
      throw new IllegalStateException("Residual checking requires synchronous TPflash");
    }
    if ((system.getClass() != neqsim.thermo.system.SystemSrkEos.class
        && system.getClass() != neqsim.thermo.system.SystemPrEos.class) || system.isChemicalSystem() || system.hasIons()
        || system.doSolidPhaseCheck() || system.isMultiphaseWaxCheck() || system.getHydrateCheck()) {
      throw new IllegalArgumentException("Checked TPflash requires a neutral SRK or PR fluid without solids");
    }
    runTPflash(() -> new TPflash(system, false));
    ((TPflash) operation).refineToFugacityTolerance(tolerance);
  }

  /**
   * Perform a temperature-pressure flash for a fluid whose model is supplied at runtime. Selects {@link #TPflashSAFT()}
   * for SAFT-VR Mie, {@link #TPflashSoreideWhitson()} for the exact Soreide-Whitson system type, or the standard solver
   * for other systems. Calls {@link #TPflash()} so that existing overrides continue to work.
   */
  public void TPflashForModel() {
    TPflash();
  }

  /** Select and run the TP flash for the bound fluid model. */
  private void runTPflashForModel() {
    if (system instanceof SystemSAFTVRMie) {
      TPflashSAFT();
    } else if (isExactSoreideWhitsonSystem()) {
      TPflashSoreideWhitson();
    } else {
      runTPflash(() -> new TPflash(system, system.doSolidPhaseCheck()));
    }
  }

  /**
   * Perform a temperature-pressure flash using the SAFT-VR Mie solver.
   *
   * @throws IllegalArgumentException if the system is not a SAFT-VR Mie system
   */
  public void TPflashSAFT() {
    if (!(system instanceof SystemSAFTVRMie)) {
      throw new IllegalArgumentException("TPflashSAFT requires a SystemSAFTVRMie system");
    }
    runTPflash(() -> new TPflashSAFT(system, system.doSolidPhaseCheck()));
  }

  /**
   * Run the selected TP operation with low-flow normalization.
   *
   * @param flashFactory constructs the selected operation after low-flow normalization
   */
  private void runTPflash(Supplier<TPflash> flashFactory) {
    warnFluidOnlyBelowTriplePoint(system.doSolidPhaseCheck());
    double flowRate = system.getTotalNumberOfMoles();
    boolean normalizeFlow = flowRate < 1e-5 && !neqsim.thermo.system.ReactiveMegFlash.appliesTo(system)
        && !neqsim.thermo.system.ReactiveElectrolyteCPAMMFlash.appliesTo(system);
    if (normalizeFlow) {
      system.setTotalNumberOfMoles(1.0);
      system.init(1);
    }
    operation = flashFactory.get();
    if (!isRunAsThread()) {
      getOperation().run();
    } else {
      run();
    }

    if (normalizeFlow) {
      final double minimumFlowRate = 1e-50;
      if (flowRate < minimumFlowRate) {
        system.setTotalNumberOfMoles(minimumFlowRate);
      } else {
        system.setTotalNumberOfMoles(flowRate);
      }
      system.init(1);
    }
  }

  /**
   * Perform a Soreide-Whitson temperature-pressure flash, repeating phase equilibrium as aqueous salinity changes.
   *
   * @throws IllegalArgumentException if the system is not a Soreide-Whitson system
   */
  public void TPflashSoreideWhitson() {
    if (!(system instanceof SystemSoreideWhitson)) {
      throw new IllegalArgumentException("TPflashSoreideWhitson requires a SystemSoreideWhitson system");
    }
    SystemSoreideWhitson brine = (SystemSoreideWhitson) system;
    double flowRate = system.getTotalNumberOfMoles();
    if (flowRate < 1e-5) {
      system.setTotalNumberOfMoles(1.0);
      system.init(1);
    }
    boolean rerun = true;
    int iterationCount = 0;
    while (rerun) {
      operation = new TPflash(system, system.doSolidPhaseCheck());
      if (!isRunAsThread()) {
        getOperation().run();
      } else {
        run();
      }
      rerun = brine.calcSalinity();
      iterationCount++;
      if (iterationCount >= 10) {
        System.err.println(
            "Warning: Maximum number of iterations (10) reached in TPflash salinity loop. Stopping further execution.");
        break;
      }
    }
    // --- End salinity logic ---

    if (flowRate < 1e-5) {
      final double minimumFlowRate = 1e-50;
      if (flowRate < minimumFlowRate) {
        system.setTotalNumberOfMoles(minimumFlowRate);
      } else {
        system.setTotalNumberOfMoles(flowRate);
      }
      system.init(1);
    }
  }

  /**
   * Perform a temperature-pressure flash.
   *
   * @param checkForSolids Set true to do solid phase check and calculations
   */
  public void TPflash(boolean checkForSolids) {
    warnFluidOnlyBelowTriplePoint(checkForSolids);
    operation = new neqsim.thermodynamicoperations.flashops.TPflash(system, checkForSolids);
    getOperation().run();
  }

  /**
   * Warns when the requested fluid-only equilibrium omits a possible pure solid at or above its triple pressure.
   *
   * @param checkForSolids whether the caller requested solid equilibrium
   */
  private void warnFluidOnlyBelowTriplePoint(boolean checkForSolids) {
    if (checkForSolids || system.getNumberOfComponents() != 1 || !logger.isWarnEnabled()) {
      return;
    }
    ComponentInterface component = system.getPhase(0).getComponent(0);
    double triplePressure = component.getTriplePointPressure();
    double tripleTemperature = component.getTriplePointTemperature();
    if (triplePressure > 0.0 && Double.isFinite(triplePressure) && tripleTemperature > 0.0
        && Double.isFinite(tripleTemperature) && system.getPressure() >= triplePressure
        && system.getTemperature() < tripleTemperature) {
      logger.warn(
          "Fluid-only TP flash for {} at {} K and {} bara is below the stored triple-point temperature "
              + "({} K at {} bara). Solid equilibrium was not checked. Use TPSolidflash() to evaluate solid formation.",
          component.getComponentName(), system.getTemperature(), system.getPressure(), tripleTemperature,
          triplePressure);
    }
  }

  /**
   * Check the exact Soreide-Whitson type to preserve the historical solver selection for subclasses.
   *
   * @return whether the bound system is an instance of the exact Soreide-Whitson class
   */
  private boolean isExactSoreideWhitsonSystem() {
    return system != null && system.getClass() == SystemSoreideWhitson.class;
  }

  /**
   * Perform a TP flash with hydrate phase equilibrium calculation.
   *
   * <p>
   * This method calculates the equilibrium phases at given temperature and pressure, including the hydrate phase if
   * conditions favor hydrate formation. The hydrate fraction and composition are calculated using the CPA EOS approach
   * (Statoil/Equinor model).
   * </p>
   *
   * <p>
   * After calling this method, the system will contain the hydrate phase (if formed) with correct composition based on
   * cavity occupancy calculations. The hydrate phase will appear in prettyPrint() output with the header "HYDRATE".
   * </p>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * SystemInterface fluid = new SystemSrkCPAstatoil(273.15, 50.0);
   * fluid.addComponent("methane", 0.9);
   * fluid.addComponent("water", 0.1);
   * fluid.setMixingRule(10); // CPA mixing rule
   *
   * ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
   * ops.hydrateTPflash();
   *
   * fluid.prettyPrint(); // Shows GAS, AQUEOUS, HYDRATE columns
   * double hydrateFraction = fluid.getHydrateFraction();
   * </pre>
   *
   * @see neqsim.thermodynamicoperations.flashops.TPHydrateFlash
   */
  public void hydrateTPflash() {
    operation = new neqsim.thermodynamicoperations.flashops.TPHydrateFlash(system);
    getOperation().run();
  }

  /**
   * Perform a TP flash with hydrate phase equilibrium calculation.
   *
   * <p>
   * This method calculates the equilibrium phases at given temperature and pressure, including the hydrate phase if
   * conditions favor hydrate formation.
   * </p>
   *
   * @param checkForSolids Set true to also check for solid phases (ice, wax, etc.)
   * @see #hydrateTPflash()
   */
  public void hydrateTPflash(boolean checkForSolids) {
    operation = new neqsim.thermodynamicoperations.flashops.TPHydrateFlash(system, checkForSolids);
    getOperation().run();
  }

  /**
   * Calculates a finite gas-hydrate split at the specified temperature and pressure.
   *
   * <p>
   * This method uses the conservative hydrate TP flash for trace-water systems. The residual-fluid equilibrium
   * determines whether an aqueous phase remains. Equilibrium water in gas and oil is retained; no phase is removed
   * merely because the feed water content is small. This operation assumes competing solid phases such as ice are
   * absent. Read the material phases and hydrate fraction from the system. For the first appearance of hydrate on the
   * stable water reference, use the standard temperature or pressure operation.
   * </p>
   *
   * <p>
   * Example usage for gas-hydrate equilibrium:
   * </p>
   *
   * <pre>
   * SystemInterface fluid = new SystemSrkCPAstatoil(273.15 - 10.0, 200.0);
   * fluid.addComponent("methane", 0.9999);
   * fluid.addComponent("water", 0.0001); // 100 ppm water
   * fluid.setMixingRule(10);
   *
   * ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
   * ops.gasHydrateTPflash(); // Targets gas-hydrate equilibrium
   *
   * fluid.prettyPrint(); // May show only GAS and HYDRATE phases
   * </pre>
   *
   * @see #hydrateTPflash()
   * @see #hydrateFormationTemperature()
   * @see #hydrateFormationPressure()
   */
  public void gasHydrateTPflash() {
    neqsim.thermodynamicoperations.flashops.TPHydrateFlash hydrateFlash = new neqsim.thermodynamicoperations.flashops.TPHydrateFlash(
        system);
    hydrateFlash.setGasHydrateOnlyMode(true);
    operation = hydrateFlash;
    getOperation().run();
  }

  /**
   * TPgradientFlash.
   *
   * @param height a double
   * @param temperature a double
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SystemInterface TPgradientFlash(double height, double temperature) {
    operation = new TPgradientFlash(system, height, temperature);
    getOperation().run();
    return operation.getThermoSystem();
  }

  /**
   * dTPflash.
   *
   * @param comps an array of {@link java.lang.String} objects
   */
  public void dTPflash(String[] comps) {
    operation = new dTPflash(system, comps);
    getOperation().run();
  }

  /**
   * saturateWithWater.
   */
  public void saturateWithWater() {
    operation = new SaturateWithWater(system);
    getOperation().run();
  }

  /**
   * chemicalEquilibrium.
   */
  public void chemicalEquilibrium() {
    if (system.isChemicalSystem()) {
      operation = new neqsim.thermodynamicoperations.chemicalequilibrium.ChemicalEquilibrium(system);
      getOperation().run();
    }
  }

  /**
   * Solve simultaneous chemical and phase equilibrium at constant T, P using the modified RAND (non-stoichiometric)
   * method.
   *
   * <p>
   * The method minimizes total Gibbs energy subject to element balance constraints without requiring explicit reaction
   * stoichiometry. It automatically determines the number of independent reactions from the formula matrix
   * (element-component mapping) and handles single-phase chemical equilibrium, VLE, and VLLE with simultaneous
   * reactions in all phases.
   * </p>
   *
   * <p>
   * If no element data is available for the components (no independent reactions detected), the method falls back to a
   * standard TP flash.
   * </p>
   */
  public void reactiveTPflash() {
    operation = new neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphaseTPflash(system);
    getOperation().run();
  }

  /**
   * Reactive multiphase PH flash: finds the equilibrium temperature, phase split, and composition at a given pressure P
   * and total enthalpy H_spec, with simultaneous chemical and phase equilibrium.
   *
   * <p>
   * Uses a nested approach: Newton-Raphson on 1/T (outer loop) wraps the Modified RAND reactive TP flash (inner loop).
   * Suitable for systems with gas-phase reactions (WGS, SMR, NH3 synthesis), ionic equilibria, and multiphase reactive
   * systems.
   * </p>
   *
   * @param Hspec specified total enthalpy in J
   * @param type flash type (0 = standard)
   */
  public void reactivePHflash(double Hspec, int type) {
    reactivePHflash(Hspec, type, 0.0);
  }

  /**
   * Runs a reactive PH flash with an optional tolerance for the delegated nonreactive PH flash.
   *
   * @param Hspec specified total enthalpy in J
   * @param type flash type (0 = standard)
   * @param singleResidualTolerance positive relative enthalpy tolerance enabling bracketing and single-residual
   * convergence when the system delegates to the nonreactive PH flash
   */
  public void reactivePHflash(double Hspec, int type, double singleResidualTolerance) {
    operation = new neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphasePHflash(system, Hspec, type,
        singleResidualTolerance);
    getOperation().run();
  }

  /**
   * Reactive multiphase PS flash: finds the equilibrium temperature, phase split, and composition at a given pressure P
   * and total entropy S_spec, with simultaneous chemical and phase equilibrium.
   *
   * @param Sspec specified total entropy in J/K
   */
  public void reactivePSflash(double Sspec) {
    neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphasePHflash phflash = new neqsim.thermodynamicoperations.flashops.reactiveflash.ReactiveMultiphasePHflash(
        system, 0.0, 0);
    phflash.setEntropySpec(Sspec);
    operation = phflash;
    getOperation().run();
  }

  /**
   * Perform a pressure-enthalpy flash.
   *
   * <p>
   * Uses a specialized single-component PH flash if two phases are allowed and the specified pure-fluid enthalpy is
   * within the valid range. An empty system with zero specified enthalpy retains its temperature and pressure; without
   * material, enthalpy cannot determine a temperature.
   * </p>
   *
   * <p>
   * With {@code setSolidPhaseCheck} on the fluid, {@link #PHsolidFlash(double)} is used, so that ice or dry ice after a
   * pressure drop is found. The flash type is not used then.
   * </p>
   *
   * @param Hspec a double
   * @param type flash type (0 = standard) or (1 = direct PH flash if not pure component)
   * @throws IllegalArgumentException if a nonzero enthalpy is specified for an empty system
   */
  public void PHflash(double Hspec, int type) {
    if (system instanceof neqsim.thermo.system.SystemSeawater) {
      operation = new neqsim.thermodynamicoperations.flashops.SeawaterPHflash(
          (neqsim.thermo.system.SystemSeawater) system, Hspec);
    } else if (system instanceof SystemWaterIF97) {
      operation = WaterIF97Flash.create((SystemWaterIF97) system, Hspec, false);
    } else if (looksForSolids()) {
      operation = new PHsolidFlash(system, Hspec);
    } else if (isPureComponentWithinEnthalpyRange(Hspec)) {
      operation = new PHflashSingleComp(system, Hspec, type);
    } else {
      runPHWithSaturationRecovery(Hspec, type, 0.0);
      return;
    }
    getOperation().run();
  }

  /**
   * Run a PH flash with optional single-residual convergence.
   *
   * <p>
   * Intended for callers that repeat the flash inside their own iteration. The specialized seawater and
   * single-component flashes ignore the tolerance.
   * </p>
   *
   * @param Hspec specified total enthalpy in J
   * @param type flash type, 0 for the standard temperature iteration
   * @param singleResidualTolerance positive relative enthalpy tolerance enabling single-residual convergence and
   * bracket protection at every step. Zero or negative keeps the standard PH flash.
   */
  public void PHflash(double Hspec, int type, double singleResidualTolerance) {
    if (system instanceof SystemWaterIF97 || looksForSolids() || isPureComponentWithinEnthalpyRange(Hspec)) {
      PHflash(Hspec, type);
      return;
    }
    runPHWithSaturationRecovery(Hspec, type, singleResidualTolerance);
  }

  /**
   * Tells whether a flash must look for a solid. An empty system has no solid and keeps its temperature.
   *
   * @return true when the solid check is on and the system has material
   */
  private boolean looksForSolids() {
    return system.doSolidPhaseCheck() && system.getTotalNumberOfMoles() > 0.0;
  }

  /**
   * Retry a failed single-phase iteration only if the terminal state admits a pure saturation split. An initial
   * temperature above Tc can skip the original saturation check even when the PH target lies between the saturated
   * liquid and vapor enthalpies at the specified pressure.
   *
   * @param Hspec specified total enthalpy in J
   * @param type PH solver selection
   * @param tolerance single-residual tolerance, zero for the standard solver
   */
  private void runPHWithSaturationRecovery(double Hspec, int type, double tolerance) {
    try {
      // PH uses an internal TP solver, so the final aqueous water mass can differ from the initial basis.
      for (int iteration = 0; iteration < 10; iteration++) {
        operation = new PHflash(system, Hspec, type, tolerance);
        getOperation().run();
        if (!isExactSoreideWhitsonSystem() || !((SystemSoreideWhitson) system).calcSalinity()) {
          return;
        }
      }
      throw new IllegalStateException("Soreide-Whitson PH flash salinity did not converge in 10 iterations");
    } catch (PHflash.ConvergenceException failure) {
      if (type != 0 || !isPureComponentWithinEnthalpyRange(Hspec)) {
        throw failure;
      }
      operation = new PHflashSingleComp(system, Hspec, type);
      getOperation().run();
      double residual = system.getEnthalpy() - Hspec;
      if (!Double.isFinite(residual) || Math.abs(residual) > 1.0e-8 * Math.max(1.0, Math.abs(Hspec))) {
        throw failure;
      }
    }
  }

  /**
   * Checks if the system contains only one component and the specified enthalpy is within the valid range for a
   * single-component PH flash.
   *
   * @param Hspec specified total enthalpy in J
   * @return true if the system is a pure component and the enthalpy is within the valid range, false otherwise
   */
  private boolean isPureComponentWithinEnthalpyRange(double Hspec) {
    // The compact reference phase selects IF97 regions directly; an EOS saturation
    // flash with its nominal unity fugacity coefficients cannot determine coexistence.
    if (system instanceof neqsim.thermo.system.SystemWaterIF97) {
      return false;
    }
    if (system.getMaxNumberOfPhases() < 2 || system.getTotalNumberOfMoles() == 0.0
        || system.getPhase(0).getNumberOfComponents() != 1) {
      return false;
    }
    double pc = system.getPhase(0).getComponent(0).getPC();
    double tc = system.getPhase(0).getComponent(0).getTC();
    if (system.getPressure() >= pc || system.getTemperature() >= tc) {
      return false;
    }
    SystemInterface tmpSystem = system.clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(tmpSystem);
    try {
      ops.TPflashForModel();
      if (tmpSystem.getPhase(0).getType() == PhaseType.GAS) {
        try {
          ops.dewPointTemperatureFlash();
        } catch (Exception e) {
          return false;
        }
      } else {
        ops.bubblePointTemperatureFlash();
      }
    } catch (Exception ex) {
      return false;
    }
    tmpSystem.init(3);
    double gasEnthalpy = tmpSystem.getPhase(0).getEnthalpy() / tmpSystem.getPhase(0).getNumberOfMolesInPhase()
        * tmpSystem.getTotalNumberOfMoles();
    double liqEnthalpy = tmpSystem.getPhase(1).getEnthalpy() / tmpSystem.getPhase(1).getNumberOfMolesInPhase()
        * tmpSystem.getTotalNumberOfMoles();
    return Hspec >= liqEnthalpy && Hspec <= gasEnthalpy;
  }

  /**
   * Converts an enthalpy or internal energy target to the total for the whole system, which is what the solvers use.
   *
   * @param value target in the given unit
   * @param unit J, J/mol, J/kg or kJ/kg. J/K is read as J, because VHflash and VUflash have always accepted it.
   * @return total energy in J
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the system is empty
   */
  private double totalEnergy(double value, String unit) {
    switch (unit) {
    case "J":
    case "J/K":
      return value;
    case "J/mol":
      return value * requireAmount(system.getTotalNumberOfMoles(), "mol", unit);
    case "J/kg":
      return value * requireAmount(systemMass(), "kg", unit);
    case "kJ/kg":
      return value * 1000.0 * requireAmount(systemMass(), "kg", unit);
    default:
      throw new IllegalArgumentException("Unsupported energy unit '" + unit + "': use J, J/mol, J/kg or kJ/kg");
    }
  }

  /**
   * Converts an entropy target to the total for the whole system, which is what the solvers use.
   *
   * @param value target in the given unit
   * @param unit J/K, J/molK, J/kgK or kJ/kgK
   * @return total entropy in J/K
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the system is empty
   */
  private double totalEntropy(double value, String unit) {
    switch (unit) {
    case "J/K":
      return value;
    case "J/molK":
      return value * requireAmount(system.getTotalNumberOfMoles(), "mol", unit);
    case "J/kgK":
      return value * requireAmount(systemMass(), "kg", unit);
    case "kJ/kgK":
      return value * 1000.0 * requireAmount(systemMass(), "kg", unit);
    default:
      throw new IllegalArgumentException("Unsupported entropy unit '" + unit + "': use J/K, J/molK, J/kgK or kJ/kgK");
    }
  }

  /**
   * Calculates the mass from the component amounts.
   *
   * <p>
   * {@link SystemInterface#getMolarMass()} can not be used here. It reads the mole fractions, which are zero until the
   * first {@code init(0)} of a new fluid and out of date after a component is added. The component amounts are always
   * up to date, and reading them does not change the state that a flash starts from.
   * </p>
   *
   * @return mass of the whole system in kg
   */
  private double systemMass() {
    PhaseInterface feed = system.getPhase(0);
    double mass = 0.0;
    for (int i = 0; i < feed.getNumberOfComponents(); i++) {
      mass += feed.getComponent(i).getNumberOfmoles() * feed.getComponent(i).getMolarMass();
    }
    return mass;
  }

  /**
   * Refuses a target per mole or per kg for an empty system. The total would be zero whatever the target is.
   *
   * @param amount amount of the system
   * @param amountUnit unit of the amount
   * @param targetUnit unit of the flash target
   * @return the amount, when it is above zero
   * @throws IllegalStateException if the amount is not finite and above zero
   */
  private static double requireAmount(double amount, String amountUnit, String targetUnit) {
    if (!(amount > 0.0) || Double.isInfinite(amount)) {
      throw new IllegalStateException("A flash target in " + targetUnit
          + " needs a fluid that is not empty, but the amount is " + amount + " " + amountUnit);
    }
    return amount;
  }

  /**
   * Method to perform a PH flash calculation.
   *
   * @param Hspec is the enthalpy in the specified unit
   * @param enthalpyUnit Supported units are J, J/mol, J/kg and kJ/kg
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty
   */
  public void PHflash(double Hspec, String enthalpyUnit) {
    PHflash(totalEnergy(Hspec, enthalpyUnit));
  }

  /**
   * Method to perform a PH flash calculation.
   *
   * @param Hspec is the enthalpy in unit Joule to be held constant
   */
  public void PHflash(double Hspec) {
    this.PHflash(Hspec, 0);
  }

  /**
   * Method to perform a PH flash calculation based on GERG2008 EoS.
   *
   * @param Hspec is the enthalpy in unit Joule to be held constant
   */
  public void PHflashGERG2008(double Hspec) {
    operation = new neqsim.thermodynamicoperations.flashops.PHflashGERG2008(system, Hspec);
    getOperation().run();
  }

  /**
   * Method to perform a PH flash calculation based on Leachman EoS.
   *
   * @param Hspec is the enthalpy in unit Joule to be held constant
   */
  public void PHflashLeachman(double Hspec) {
    operation = new neqsim.thermodynamicoperations.flashops.PHflashLeachman(system, Hspec);
    getOperation().run();
  }

  /**
   * Method to perform a PH flash calculation based on Vega EoS.
   *
   * @param Hspec is the enthalpy in unit Joule to be held constant
   */
  public void PHflashVega(double Hspec) {
    operation = new neqsim.thermodynamicoperations.flashops.PHflashVega(system, Hspec);
    getOperation().run();
  }

  /**
   * PUflash.
   *
   * @param Uspec a double
   */
  public void PUflash(double Uspec) {
    operation = new neqsim.thermodynamicoperations.flashops.PUflash(system, Uspec);
    getOperation().run();
  }

  /**
   * Solves for temperature at the given pressure and internal energy.
   *
   * @param Pspec specified pressure
   * @param Uspec specified internal energy
   * @param unitPressure pressure unit
   * @param unitEnergy Supported units are J, J/mol, J/kg and kJ/kg
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty
   */
  public void PUflash(double Pspec, double Uspec, String unitPressure, String unitEnergy) {
    system.setPressure(Pspec, unitPressure);
    PUflash(Uspec, unitEnergy);
  }

  /**
   * Solves for temperature at the current pressure and the given internal energy.
   *
   * @param Uspec specified internal energy
   * @param unitEnergy Supported units are J, J/mol, J/kg and kJ/kg
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty
   */
  public void PUflash(double Uspec, String unitEnergy) {
    PUflash(totalEnergy(Uspec, unitEnergy));
  }

  /**
   * PHflash2.
   *
   * @param Hspec a double
   * @param type a int
   */
  public void PHflash2(double Hspec, int type) {
    if (system instanceof SystemWaterIF97) {
      PHflash(Hspec, type);
      return;
    }
    operation = new PHflash(system, Hspec, type);
    getOperation().run();
  }

  /**
   * Perform a Pressure-Vapor Fraction flash to find the temperature at which the system achieves the specified molar
   * vapor fraction at the current pressure.
   *
   * <p>
   * This is commonly used in process design to specify a desired quality. A vapor fraction of 0.0 is the bubble point
   * and 1.0 is the dew point.
   * </p>
   *
   * @param vaporFraction target molar vapor fraction (0.0 to 1.0)
   */
  public void PVFflash(double vaporFraction) {
    operation = new PVFflash(system, vaporFraction);
    getOperation().run();
  }

  /**
   * Perform a Pressure-Vapor Fraction flash at a specified pressure with the given vapor fraction.
   *
   * @param vaporFraction target molar vapor fraction (0.0 to 1.0)
   * @param pressure the pressure value
   * @param pressureUnit the unit of pressure (e.g., "bara", "barg", "Pa", "MPa")
   */
  public void PVFflash(double vaporFraction, double pressure, String pressureUnit) {
    system.setPressure(pressure, pressureUnit);
    PVFflash(vaporFraction);
  }

  /**
   * criticalPointFlash.
   */
  public void criticalPointFlash() {
    operation = new CriticalPointFlash(system);
    getOperation().run();
  }

  /**
   * PHsolidFlash.
   *
   * @param Hspec a double
   */
  public void PHsolidFlash(double Hspec) {
    operation = new PHsolidFlash(system, Hspec);
    getOperation().run();
  }

  /**
   * Solve temperature and phase split at the current pressure and specified total entropy.
   *
   * <p>
   * Normal return requires an entropy residual no larger than {@code max(1e-7 * totalMoles, 1e-9 * abs(Sspec))} J/K,
   * finite positive temperature and pressure, and finite normalized phase fractions. Iteration normally requires a ten
   * times tighter residual; the stated bound is used only at cold-bracket temperature resolution. Pure fluids that
   * allow two phases retain the saturation/phase-fraction solve and the tighter residual. The fluid is modified in
   * place; a failed calculation must not be used as a solved state.
   * </p>
   *
   * <p>
   * With {@code setSolidPhaseCheck} on the fluid, {@link PSsolidFlash} is used, so that the isentropic step of an
   * expander or compressor has the ice or dry ice that belongs to it. For a mixture with a solid, the noise of the
   * inner flash can then leave a residual somewhat above the limit given here.
   * </p>
   *
   * @param Sspec total entropy in J/K for the current system amount
   * @throws IllegalArgumentException if entropy is non-finite or temperature, pressure or amount is invalid
   * @throws IllegalStateException if the equilibrium calculation cannot satisfy the specification
   */
  public void PSflash(double Sspec) {
    if (system instanceof SystemWaterIF97 && !(system instanceof neqsim.thermo.system.SystemSeawater)) {
      operation = WaterIF97Flash.create((SystemWaterIF97) system, Sspec, true);
    } else if (looksForSolids()) {
      operation = new PSsolidFlash(system, Sspec);
    } else if (system.getMaxNumberOfPhases() >= 2 && system.getPhase(0).getNumberOfComponents() == 1) {
      operation = new PSflashSingleComp(system, Sspec, 0);
    } else {
      operation = new PSFlash(system, Sspec, 0);
    }
    getOperation().run();
  }

  /**
   * Method to perform a PS flash calculation for a specified entropy and pressure.
   *
   * @param Sspec is the entropy in the specified unit
   * @param unit Supported units are J/K, J/molK, J/kgK and kJ/kgK
   * @throws IllegalArgumentException if the unit is not supported, or the converted target or initial state is invalid
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty, or if the convergence
   * postconditions of {@link #PSflash(double)} are not met
   */
  public void PSflash(double Sspec, String unit) {
    PSflash(totalEntropy(Sspec, unit));
  }

  /**
   * TSflash.
   *
   * @param Sspec a double
   */
  public void TSflash(double Sspec) {
    operation = new TSFlash(system, Sspec);
    getOperation().run();
  }

  /**
   * Method to perform a TS flash calculation for a specified entropy and pressure.
   *
   * @param Sspec is the entropy in the specified unit
   * @param unit Supported units are J/K, J/molK, J/kgK and kJ/kgK
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty
   */
  public void TSflash(double Sspec, String unit) {
    TSflash(totalEntropy(Sspec, unit));
  }

  /**
   * PSflashGERG2008. Run a flash at constant pressure and entropy using the GERG2008 EoS
   *
   * @param Sspec is the specidfied entropy
   */
  public void PSflashGERG2008(double Sspec) {
    operation = new PSFlashGERG2008(system, Sspec);
    getOperation().run();
  }

  /**
   * PSflashLeachman. Run a flash at constant pressure and entropy using the Leachman EoS
   *
   * @param Sspec is the specidfied entropy
   */
  public void PSflashLeachman(double Sspec) {
    operation = new PSFlashLeachman(system, Sspec);
    getOperation().run();
  }

  /**
   * PSflashVega. Run a flash at constant pressure and entropy using the Vega EoS
   *
   * @param Sspec is the specidfied entropy
   */
  public void PSflashVega(double Sspec) {
    operation = new PSFlashVega(system, Sspec);
    getOperation().run();
  }

  /**
   * Solve a PS flash directly with the temperature solver, including the entropy postcondition.
   *
   * @param Sspec total entropy in J/K
   * @throws IllegalArgumentException if the target or initial state is invalid
   * @throws IllegalStateException if the entropy specification cannot be satisfied
   * @see #PSflash(double)
   */
  public void PSflash2(double Sspec) {
    if (system instanceof SystemWaterIF97 && !(system instanceof neqsim.thermo.system.SystemSeawater)) {
      PSflash(Sspec);
      return;
    }
    operation = new PSFlash(system, Sspec, 0);
    getOperation().run();
  }

  /**
   * Solves for temperature and pressure at the given volume and entropy.
   *
   * @param volume specified total volume
   * @param entropy specified entropy
   * @param unitVol m3, any other text means NeqSim internal volume units (1e-5 m3)
   * @param unitEntropy Supported units are J/K, J/molK, J/kgK and kJ/kgK
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty
   */
  public void VSflash(double volume, double entropy, String unitVol, String unitEntropy) {
    double conversionFactorV = 1.0;

    switch (unitVol) {
    case "m3":
      conversionFactorV = 1.0e5;
      break;
    default:
      break;
    }
    VSflash(volume * conversionFactorV, totalEntropy(entropy, unitEntropy));
  }

  /**
   * Solves for temperature and pressure at the given volume and entropy.
   *
   * @param volume total volume in NeqSim internal volume units (1e-5 m3)
   * @param entropy total entropy in J/K
   * @throws IllegalArgumentException if the volume is not positive or a specification is not finite
   * @throws IllegalStateException if no equilibrium state with this volume and entropy is found
   */
  public void VSflash(double volume, double entropy) {
    operation = new neqsim.thermodynamicoperations.flashops.VSflash(system, volume, entropy);
    getOperation().run();
  }

  /**
   * Solves for pressure at fixed temperature and volume.
   *
   * <p>
   * The volume is the one of the equation of state, {@link SystemInterface#getVolume()}, without volume correction. Use
   * {@link #TVflashCorrectedVolume(double, String)} for a measured volume or a volume calculated from a density.
   * </p>
   *
   * @param Vspec positive volume without volume correction
   * @param unit total volume in m3, L or cm3, or molar volume in m3/mol
   * @throws IllegalArgumentException for an invalid volume or unsupported unit
   * @throws IllegalStateException if no state with the volume is found. A state with another volume is never returned.
   */
  public void TVflash(double Vspec, String unit) {
    TVflash(flashVolume(Vspec, unit));
  }

  /**
   * Solves for pressure at fixed temperature and real volume.
   *
   * <p>
   * The volume includes the volume correction, so it belongs to the density from {@code getDensity("kg/m3")}. A volume
   * calculated from the density after a TP flash gives the pressure of that flash back. For a gas the difference from
   * {@link #TVflash(double, String)} is small, but for a liquid it can be more than 100 bar.
   * </p>
   *
   * @param volume positive volume with volume correction
   * @param unit total volume in m3, L or cm3, or molar volume in m3/mol
   * @throws IllegalArgumentException for an invalid volume or unsupported unit
   * @throws IllegalStateException if no state with the volume is found
   */
  public void TVflashCorrectedVolume(double volume, String unit) {
    operation = new CorrectedVolumeTVflash(system, flashVolume(volume, unit));
    getOperation().run();
  }

  /**
   * Converts the target to the total volume returned by {@link SystemInterface#getVolume()}.
   *
   * @param value volume specification
   * @param unit volume unit
   * @return total volume in internal units
   * @throws IllegalArgumentException for an invalid volume or unsupported unit
   */
  private double flashVolume(double value, String unit) {
    if (unit == null) {
      throw new IllegalArgumentException("Volume unit is required");
    }
    double volume;
    switch (unit) {
    case "m3":
      volume = value * 1.0e5;
      break;
    case "m3/mol":
      volume = value * system.getTotalNumberOfMoles() * 1.0e5;
      break;
    case "L":
      volume = value * 100.0;
      break;
    case "cm3":
      volume = value * 0.1;
      break;
    default:
      throw new IllegalArgumentException("Unsupported volume unit '" + unit + "': use m3, m3/mol, L or cm3");
    }
    if (!Double.isFinite(volume) || volume <= 0.0) {
      throw new IllegalArgumentException("Flash volume must be finite and positive");
    }
    return volume;
  }

  /**
   * TVflash.
   *
   * @param Vspec total volume without volume correction in internal units (100000 per cubic metre)
   * @throws IllegalArgumentException if the volume is not finite and positive
   * @throws IllegalStateException if no state with the volume is found
   */
  public void TVflash(double Vspec) {
    operation = new TVflash(system, Vspec);
    getOperation().run();
  }

  /**
   * Performs a Temperature-Enthalpy (TH) flash calculation.
   *
   * <p>
   * Given temperature T and enthalpy H, solves for pressure P. Uses Newton iteration with the thermodynamic derivative
   * (∂H/∂P)_T.
   * </p>
   *
   * @param Hspec specified enthalpy in J
   */
  public void THflash(double Hspec) {
    operation = new THflash(system, Hspec);
    getOperation().run();
  }

  /**
   * Performs a Temperature-Enthalpy (TH) flash calculation with unit specification.
   *
   * @param Hspec specified enthalpy
   * @param unit Supported units are J, J/mol, J/kg, kJ/kg
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty
   */
  public void THflash(double Hspec, String unit) {
    THflash(totalEnergy(Hspec, unit));
  }

  /**
   * Performs a Temperature-Internal Energy (TU) flash calculation.
   *
   * <p>
   * Given temperature T and internal energy U, solves for pressure P. Uses Newton iteration with the thermodynamic
   * derivative (∂U/∂P)_T.
   * </p>
   *
   * @param Uspec specified internal energy in J
   */
  public void TUflash(double Uspec) {
    operation = new TUflash(system, Uspec);
    getOperation().run();
  }

  /**
   * Performs a Temperature-Internal Energy (TU) flash calculation with unit specification.
   *
   * @param Uspec specified internal energy
   * @param unit Supported units are J, J/mol, J/kg, kJ/kg
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty
   */
  public void TUflash(double Uspec, String unit) {
    TUflash(totalEnergy(Uspec, unit));
  }

  /**
   * Performs a Pressure-Volume (PV) flash calculation.
   *
   * <p>
   * Given pressure P and volume V, solves for temperature T. Uses Newton iteration with the thermodynamic derivative
   * (∂V/∂T)_P.
   * </p>
   *
   * @param Vspec total volume in internal units (100000 per cubic metre)
   */
  public void PVflash(double Vspec) {
    operation = new PVflash(system, Vspec);
    getOperation().run();
  }

  /**
   * Performs a Pressure-Volume (PV) flash calculation with unit specification.
   *
   * @param Vspec specified volume
   * @param unit total volume in m3, L or cm3, or molar volume in m3/mol
   * @throws IllegalArgumentException for an invalid volume or unsupported unit
   */
  public void PVflash(double Vspec, String unit) {
    PVflash(flashVolume(Vspec, unit));
  }

  /**
   * TVfractionFlash.
   *
   * @param Vspec a double volume fraction of first/lightest phase
   */
  public void TVfractionFlash(double Vspec) {
    operation = new neqsim.thermodynamicoperations.flashops.TVfractionFlash(system, Vspec);
    try {
      getOperation().run();
    } catch (Exception e) {
      throw e;
    }
  }

  /**
   * PVrefluxFlash.
   *
   * @param refluxspec a double
   * @param refluxPhase a int
   */
  public void PVrefluxFlash(double refluxspec, int refluxPhase) {
    operation = new PVrefluxflash(system, refluxspec, refluxPhase);
    getOperation().run();
  }

  /**
   * Solve the equilibrium temperature and pressure for a fixed volume and enthalpy.
   *
   * @param Vspec total volume in the units of {@link SystemInterface#getVolume()}
   * @param Hspec total enthalpy in joules
   * @throws IllegalArgumentException for invalid specifications
   * @throws IllegalStateException when the two specification residuals do not converge
   */
  public void VHflash(double Vspec, double Hspec) {
    operation = new VHflashQfunc(system, Vspec, Hspec);
    getOperation().run();
  }

  /**
   * Solves for temperature and pressure at the given volume and enthalpy.
   *
   * @param volume specified total volume
   * @param enthalpy specified enthalpy
   * @param unitVol m3, any other text means NeqSim internal volume units (1e-5 m3)
   * @param unitEnthalpy Supported units are J, J/mol, J/kg and kJ/kg
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty
   */
  public void VHflash(double volume, double enthalpy, String unitVol, String unitEnthalpy) {
    double conversionFactorV = 1.0;

    switch (unitVol) {
    case "m3":
      conversionFactorV = 1.0e5;
      break;
    default:
      break;
    }
    VHflash(volume * conversionFactorV, totalEnergy(enthalpy, unitEnthalpy));
  }

  /**
   * Solves for temperature and pressure at the given volume and internal energy.
   *
   * @param volume specified total volume
   * @param energy specified internal energy
   * @param unitVol m3, any other text means NeqSim internal volume units (1e-5 m3)
   * @param unitEnergy Supported units are J, J/mol, J/kg and kJ/kg
   * @throws IllegalArgumentException if the unit is not supported
   * @throws IllegalStateException if the target is per mole or per kg and the fluid is empty
   */
  public void VUflash(double volume, double energy, String unitVol, String unitEnergy) {
    VUflash(volume, energy, unitVol, unitEnergy, false);
  }

  /**
   * Performs a VU flash with an explicit initialization policy.
   *
   * <p>
   * Warm initialization is intended for a continuous dynamic trajectory whose current system is the immediately
   * preceding converged state. Independent flashes should use the cold-default overload.
   * </p>
   *
   * @param volume specified volume
   * @param energy specified internal energy
   * @param unitVol m3, any other text means NeqSim internal volume units (1e-5 m3)
   * @param unitEnergy Supported units are J, J/mol, J/kg and kJ/kg
   * @param warmStartInitialization whether the initialization TP flash may reuse current K-values
   */
  public void VUflash(double volume, double energy, String unitVol, String unitEnergy,
      boolean warmStartInitialization) {
    VUflash(volume, energy, unitVol, unitEnergy, warmStartInitialization,
        OptimizedVUflash.DEFAULT_SOLUTION_ENERGY_TOLERANCE);
  }

  /**
   * Performs a VU flash with explicit initialization and internal-energy acceptance policies.
   *
   * <p>
   * The tolerance is supported by the multicomponent {@link OptimizedVUflash}. The pure-component solver always closes
   * the energy to {@link VUflashSingleComp#ENERGY_TOLERANCE} and rejects a tighter request. The pure EOS-CG solver
   * rejects any non-default tolerance.
   * </p>
   *
   * @param volume specified volume
   * @param energy specified internal energy
   * @param unitVol m3, any other text means NeqSim internal volume units (1e-5 m3)
   * @param unitEnergy Supported units are J, J/mol, J/kg and kJ/kg
   * @param warmStartInitialization whether the initialization TP flash may reuse current K-values
   * @param solutionEnergyTolerance finite positive relative internal-energy residual required for acceptance
   */
  public void VUflash(double volume, double energy, String unitVol, String unitEnergy, boolean warmStartInitialization,
      double solutionEnergyTolerance) {
    double conversionFactorV = 1.0;

    switch (unitVol) {
    case "m3":
      conversionFactorV = 1.0e5;
      break;
    default:
      break;
    }
    VUflash(volume * conversionFactorV, totalEnergy(energy, unitEnergy), warmStartInitialization,
        solutionEnergyTolerance);
  }

  /**
   * VUflash.
   *
   * @param Vspec a double
   * @param Uspec a double
   */
  public void VUflash(double Vspec, double Uspec) {
    VUflash(Vspec, Uspec, false);
  }

  /**
   * Performs a VU flash with an explicit initialization policy.
   *
   * @param Vspec specified volume in NeqSim internal units
   * @param Uspec specified internal energy in NeqSim internal units
   * @param warmStartInitialization whether the initialization TP flash may reuse current K-values
   */
  public void VUflash(double Vspec, double Uspec, boolean warmStartInitialization) {
    VUflash(Vspec, Uspec, warmStartInitialization, OptimizedVUflash.DEFAULT_SOLUTION_ENERGY_TOLERANCE);
  }

  /**
   * Performs a VU flash with explicit initialization and internal-energy acceptance policies.
   *
   * @param Vspec specified volume in NeqSim internal units
   * @param Uspec specified internal energy in NeqSim internal units
   * @param warmStartInitialization whether the initialization TP flash may reuse current K-values
   * @param solutionEnergyTolerance finite positive relative internal-energy residual required for acceptance
   */
  public void VUflash(double Vspec, double Uspec, boolean warmStartInitialization, double solutionEnergyTolerance) {
    if (!Double.isFinite(solutionEnergyTolerance) || solutionEnergyTolerance <= 0.0 || solutionEnergyTolerance > 1.0) {
      throw new IllegalArgumentException("VU solution energy tolerance must be finite and in (0, 1]");
    }
    boolean defaultTolerance = solutionEnergyTolerance == OptimizedVUflash.DEFAULT_SOLUTION_ENERGY_TOLERANCE;
    if (isPureEOSCGSystem()) {
      if (!defaultTolerance) {
        throw new UnsupportedOperationException(
            "Explicit VU energy tolerance is not supported by the pure EOS-CG solver");
      }
      operation = new VUflashPureEOSCG(system, Vspec, Uspec);
    } else if (system.getPhase(0).getNumberOfComponents() == 1) {
      if (solutionEnergyTolerance < VUflashSingleComp.ENERGY_TOLERANCE) {
        throw new UnsupportedOperationException("The pure-component VU solver closes the energy to "
            + VUflashSingleComp.ENERGY_TOLERANCE + ", a tighter tolerance is not supported");
      }
      operation = new VUflashSingleComp(system, Vspec, Uspec);
    } else {
      operation = new OptimizedVUflash(system, Vspec, Uspec, warmStartInitialization, solutionEnergyTolerance);
    }
    getOperation().run();
  }

  private boolean isPureEOSCGSystem() {
    return system.getPhase(0).getNumberOfComponents() == 1 && "EOS-CG".equals(system.getModelName());
  }

  /**
   * bubblePointTemperatureFlash.
   *
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void bubblePointTemperatureFlash() throws IsNaNException {
    if (system.tryDirectBubblePoint(false)) {
      return;
    }
    ConstantDutyFlashInterface operation = new BubblePointTemperatureNoDer(system);
    operation.run();
    if (!Double.isFinite(system.getTemperature()) || system.getTemperature() <= 0.0 || operation.isSuperCritical()) {
      throw new neqsim.util.exception.IsNaNException(this, "bubblePointTemperatureFlash",
          "Could not find solution - possible no bubble point exists");
    }
  }

  /**
   * freezingPointTemperatureFlash.
   *
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void freezingPointTemperatureFlash() throws IsNaNException {
    freezingPointTemperatureFlashResult();
  }

  /**
   * Runs a freezing-point flash and returns structured convergence diagnostics.
   *
   * @return freezing-point calculation result
   * @throws neqsim.util.exception.IsNaNException if the calculated temperature is not finite
   */
  public FreezingPointResult freezingPointTemperatureFlashResult() throws IsNaNException {
    operation = new FreezingPointTemperatureFlash(system);
    getOperation().run();
    if (Double.isNaN(system.getTemperature())) {
      throw new IsNaNException(this, "freezingPointTemperatureFlashResult",
          "Could not find solution - possible no freezing point exists");
    }
    return ((FreezingPointTemperatureFlash) operation).getResult();
  }

  /**
   * freezingPointTemperatureFlash.
   *
   * @param phaseName a {@link java.lang.String} object
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void freezingPointTemperatureFlash(String phaseName) throws IsNaNException {
    freezingPointTemperatureFlashResult();
  }

  /**
   * Brackets an electrolyte VLE or VLLE phase boundary at constant temperature.
   *
   * <p>
   * Every pressure evaluation uses the system's complete TP flash on an isolated clone. This is the preferred
   * saturation-pressure path when gas, oil and model-specific aqueous roles may coexist. The supplied system is left at
   * the target-present side of the final bracket.
   * </p>
   *
   * @param targetPhase phase whose appearance or disappearance is bracketed
   * @param lowerPressureBara lower pressure in bara
   * @param upperPressureBara upper pressure in bara
   * @param toleranceBara maximum final bracket width in bara
   * @param maximumIterations maximum bisection iterations
   * @return boundary, topology and scientific acceptance diagnostics
   */
  public ElectrolytePhaseBoundaryResult electrolytePhaseBoundaryPressureFlash(PhaseType targetPhase,
      double lowerPressureBara, double upperPressureBara, double toleranceBara, int maximumIterations) {
    return new ElectrolytePhaseBoundaryFlash(system, ElectrolytePhaseBoundaryResult.Specification.PRESSURE, targetPhase,
        lowerPressureBara, upperPressureBara, toleranceBara, maximumIterations).solve();
  }

  /**
   * Brackets an electrolyte VLE or VLLE phase boundary at constant pressure.
   *
   * <p>
   * Every temperature evaluation uses the system's complete TP flash on an isolated clone. This is the preferred
   * saturation-temperature path when gas, oil and model-specific aqueous roles may coexist. The supplied system is left
   * at the target-present side of the final bracket.
   * </p>
   *
   * @param targetPhase phase whose appearance or disappearance is bracketed
   * @param lowerTemperatureK lower temperature in K
   * @param upperTemperatureK upper temperature in K
   * @param toleranceK maximum final bracket width in K
   * @param maximumIterations maximum bisection iterations
   * @return boundary, topology and scientific acceptance diagnostics
   */
  public ElectrolytePhaseBoundaryResult electrolytePhaseBoundaryTemperatureFlash(PhaseType targetPhase,
      double lowerTemperatureK, double upperTemperatureK, double toleranceK, int maximumIterations) {
    return new ElectrolytePhaseBoundaryFlash(system, ElectrolytePhaseBoundaryResult.Specification.TEMPERATURE,
        targetPhase, lowerTemperatureK, upperTemperatureK, toleranceK, maximumIterations).solve();
  }

  /**
   * waterDewPointTemperatureFlash.
   *
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void waterDewPointTemperatureFlash() throws IsNaNException {
    operation = new WaterDewPointTemperatureFlash(system);
    getOperation().run();
    if (Double.isNaN(system.getTemperature())) {
      throw new neqsim.util.exception.IsNaNException(this, "waterDewPointTemperatureFlash",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * Calculates the water dew point of a fixed feed gas against a liquid reference.
   *
   * @param allowDissolvedComponents true for a water-rich liquid including dissolved gas components; false for the
   * legacy pure condensed reference. The mixed-liquid mode excludes other liquid phases, reactions, solids and
   * hydrates, and uses metastable liquid water below freezing. Use the full multiphase operation when another liquid is
   * present.
   * @throws IsNaNException if the legacy pure-reference operation returns an invalid temperature
   * @throws IllegalArgumentException if required water content or pressure is invalid
   * @throws IllegalStateException if equilibrium cannot be bracketed or converged
   */
  public void waterDewPointTemperatureFlash(boolean allowDissolvedComponents) throws IsNaNException {
    if (!allowDissolvedComponents) {
      waterDewPointTemperatureFlash();
      return;
    }
    operation = new WaterDewPointTemperatureFlash(system, true);
    getOperation().run();
  }

  /**
   * Compares liquid-water, ice and hydrate equilibrium boundaries on independent copies of the configured CPA fluid.
   *
   * @return immutable temperatures, residuals, reference-fluid information and individual convergence status
   * @throws IllegalArgumentException if the fluid is not configured Statoil CPA/rule 10 or its inputs are invalid
   */
  public WaterPhaseBoundaryResult cpaWaterPhaseBoundaryTemperatures() {
    return new CpaWaterPhaseBoundaryCalculator(system).calculate();
  }

  /**
   * waterDewPointTemperatureMultiphaseFlash.
   *
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void waterDewPointTemperatureMultiphaseFlash() throws IsNaNException {
    operation = new WaterDewPointTemperatureMultiphaseFlash(system);
    getOperation().run();
  }

  /**
   * waterPrecipitationTemperature.
   *
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void waterPrecipitationTemperature() throws IsNaNException {
    double lowTemperature = 0.0;
    dewPointTemperatureFlash();

    if (system.getTemperature() > lowTemperature) {
      lowTemperature = system.getTemperature();
    }

    // if(lowTemperature<273.15 && system.doSolidPhaseCheck()){
    // hydrateFormationTemperature(0);
    // if(system.getTemperature()>lowTemperature) lowTemperature =
    // system.getTemperature();
    // }

    // if(system.getHydrateCheck()){
    // hydrateFormationTemperature(1);
    // if(system.getTemperature()>lowTemperature) lowTemperature =
    // system.getTemperature();
    // hydrateFormationTemperature(2);
    // if(system.getTemperature()>lowTemperature) lowTemperature =
    // system.getTemperature();
    // }

    system.setTemperature(lowTemperature);
    // TPflash();

    if (Double.isNaN(system.getTemperature())) {
      throw new neqsim.util.exception.IsNaNException(this, "waterPrecipitationTemperature",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * Adds a dissolved salt to activity saturation.
   *
   * @param saltName salt name from the COMPSALT database
   * @throws neqsim.util.exception.IsNaNException if the calculation returns an invalid state
   */
  public void calcSaltSaturation(String saltName) throws IsNaNException {
    calcSaltSaturationWithDiagnostics(saltName);
  }

  /**
   * Adds a dissolved salt to activity saturation and returns convergence diagnostics.
   *
   * <p>
   * This method uses the same calculation and mutates the system in the same way as
   * {@link #calcSaltSaturation(String)}. The result reports the existing solver's work and does not represent a solid
   * phase or qualify the underlying thermodynamic parameters.
   * </p>
   *
   * @param saltName salt name from the COMPSALT database
   * @return immutable saturation-ratio, added-amount and convergence diagnostics
   * @throws neqsim.util.exception.IsNaNException if the calculation returns an invalid state
   */
  public SaltSaturationResult calcSaltSaturationWithDiagnostics(String saltName) throws IsNaNException {
    CalcSaltSatauration saltOperation = new CalcSaltSatauration(system, saltName);
    operation = saltOperation;
    saltOperation.run();
    if (Double.isNaN(system.getTemperature())) {
      throw new neqsim.util.exception.IsNaNException(this, "calcSaltSaturationWithDiagnostics",
          "Could not find solution - possible no dew point exists");
    }
    return saltOperation.getResult();
  }

  /**
   * Precipitates one supersaturated pure salt to aqueous activity equilibrium.
   *
   * <p>
   * The dissolved system is updated and reflashed. The returned immutable result carries the pure-solid amount needed
   * to close the material ledger; the solid is not inserted as a NeqSim phase.
   * </p>
   *
   * @param saltName salt name from the COMPSALT database, for example {@code "CaSO4_A"}
   * @return precipitation amount, saturation and material-balance diagnostics
   */
  public SaltPrecipitationResult precipitateScale(String saltName) {
    CalcSaltSatauration saltOperation = new CalcSaltSatauration(system, saltName);
    operation = saltOperation;
    return saltOperation.precipitate();
  }

  /**
   * Equilibrates several competing pure COMPSALT minerals against the active aqueous model.
   *
   * <p>
   * The dissolved system is updated and reflashed after each active-set adjustment. The immutable result contains the
   * non-negative pure-solid material ledger; solids are not inserted as NeqSim phases.
   * </p>
   *
   * @param saltNames unique COMPSALT mineral names
   * @return simultaneous precipitation/dissolution result and convergence diagnostics
   */
  public MultiSaltPrecipitationResult precipitateScales(String... saltNames) {
    return new MultiSaltPrecipitation(system, saltNames).solve();
  }

  /**
   * Re-equilibrates an existing pure-mineral ledger after temperature, pressure, or composition changes.
   *
   * @param previousResult previous simultaneous-mineral result whose solid inventory accompanies this fluid
   * @return updated absolute solid ledger and convergence diagnostics
   */
  public MultiSaltPrecipitationResult equilibrateScales(MultiSaltPrecipitationResult previousResult) {
    return new MultiSaltPrecipitation(system, previousResult).solve();
  }

  /**
   * Qualifies the authoritative COMPSALT gypsum/anhydrite phase boundary against independent evidence.
   *
   * <p>
   * This operation evaluates the existing mineral correlations without fitting or changing them. The result separates
   * mineral-standard-state evidence from Pitzer or electrolyte-EOS aqueous parameter qualification and fails closed
   * outside the registered atmospheric-pressure envelope.
   * </p>
   *
   * @return immutable source-traceable calcium-sulfate phase-boundary qualification
   */
  public CalciumSulfatePhaseBoundaryQualification qualifyCalciumSulfatePhaseBoundary() {
    return new CalciumSulfatePhaseBoundaryQualification(system);
  }

  /**
   * checkScalePotential.
   *
   * @param phaseNumber a int
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void checkScalePotential(int phaseNumber) throws IsNaNException {
    operation = new CheckScalePotential(system, phaseNumber);
    getOperation().run();
    resultTable = getOperation().getResultTable();
    if (Double.isNaN(system.getTemperature())) {
      throw new neqsim.util.exception.IsNaNException(this, "checkScalePotential",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * Calculates and returns the relative scale potential for a salt in the aqueous phase.
   *
   * @param saltName salt name as listed in the COMPSALT database, for example {@code "NaCl"}
   * @return relative scale potential, where values below 1.0 are undersaturated and values above 1.0 are supersaturated
   * @throws neqsim.util.exception.IsNaNException if the scale-potential calculation fails
   * @throws IllegalArgumentException if no aqueous phase is available or the salt is not reported
   */
  public double getRelativeScalePotential(String saltName) throws IsNaNException {
    int phaseNumber = system.getPhaseNumberOfPhase("aqueous");
    if (phaseNumber < 0) {
      throw new IllegalArgumentException("No aqueous phase found for scale-potential calculation");
    }
    return getRelativeScalePotential(phaseNumber, saltName);
  }

  /**
   * Calculates and returns the relative scale potential for a salt in the specified phase.
   *
   * @param phaseNumber phase number to evaluate
   * @param saltName salt name as listed in the COMPSALT database, for example {@code "NaCl"}
   * @return relative scale potential, where values below 1.0 are undersaturated and values above 1.0 are supersaturated
   * @throws neqsim.util.exception.IsNaNException if the scale-potential calculation fails
   * @throws IllegalArgumentException if the salt is not reported in the result table
   */
  public double getRelativeScalePotential(int phaseNumber, String saltName) throws IsNaNException {
    checkScalePotential(phaseNumber);
    return getRelativeScalePotentialFromTable(saltName);
  }

  /**
   * Reads one salt's relative scale potential from the latest scale-potential result table.
   *
   * @param saltName salt name to read from the result table
   * @return relative scale potential for the salt
   * @throws IllegalArgumentException if no result table exists or the salt is not reported
   */
  private double getRelativeScalePotentialFromTable(String saltName) {
    if (resultTable == null) {
      throw new IllegalArgumentException("No scale-potential result table is available");
    }
    for (int i = 1; i < resultTable.length; i++) {
      if (saltName.equals(resultTable[i][0])) {
        return Double.parseDouble(resultTable[i][1]);
      }
    }
    throw new IllegalArgumentException("Missing salt in scale-potential table: " + saltName);
  }

  /**
   * addIonToScaleSaturation.
   *
   * @param phaseNumber a int
   * @param scaleSaltName a {@link java.lang.String} object
   * @param nameOfIonToBeAdded a {@link java.lang.String} object
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void addIonToScaleSaturation(int phaseNumber, String scaleSaltName, String nameOfIonToBeAdded)
      throws IsNaNException {
    operation = new AddIonToScaleSaturation(system, phaseNumber, scaleSaltName, nameOfIonToBeAdded);
    getOperation().run();
    resultTable = getOperation().getResultTable();
    if (Double.isNaN(system.getTemperature())) {
      throw new neqsim.util.exception.IsNaNException(this, "addIonToScaleSaturation",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * Retrieves the result of the most recent standard hydrate temperature or pressure operation. The snapshot includes
   * temperature (K), absolute pressure (bar), water reference, structure and verification evidence. Run the operation
   * synchronously or wait for its completion.
   *
   * @return immutable result
   * @throws IllegalStateException if no hydrate boundary result is available for the current operation
   */
  public HydrateEquilibriumDiagnostics getHydrateEquilibriumDiagnostics() {
    HydrateEquilibriumDiagnostics result = null;
    if (operation instanceof HydrateFormationTemperatureFlash) {
      result = ((HydrateFormationTemperatureFlash) operation).getDiagnostics();
    } else if (operation instanceof PitzerHydrateFlash) {
      result = ((PitzerHydrateFlash) operation).getDiagnostics();
    }
    if (result == null) {
      throw new IllegalStateException("No hydrate boundary result available for the current operation");
    }
    return result;
  }

  /**
   * Queries the binary methane ice Ih - structure I hydrate - vapor dissociation temperature. Uses the current pressure
   * and a dedicated SRK methane/GF cage model irrespective of the feed EOS. Assumes coexistence and leaves the feed and
   * the last operation unchanged.
   *
   * @return boundary temperature in K
   * @throws IllegalArgumentException for unsupported compositions or pressures outside the ice branch
   * @see MethaneIceHydrateEquilibrium#temperature(double)
   */
  public double calcIceHydrateFormationTemperature() {
    MethaneIceHydrateEquilibrium.requireBinaryFeed(system);
    return MethaneIceHydrateEquilibrium.temperature(system.getPressure());
  }

  /**
   * Queries the binary methane ice Ih - structure I hydrate - vapor dissociation pressure. Uses the current temperature
   * and a dedicated SRK methane/GF cage model irrespective of the feed EOS. Assumes coexistence and leaves the feed and
   * the last operation unchanged.
   *
   * @return absolute boundary pressure in bar
   * @throws IllegalArgumentException for unsupported compositions or temperatures outside 240-272.85 K
   * @see MethaneIceHydrateEquilibrium#pressure(double)
   */
  public double calcIceHydrateFormationPressure() {
    MethaneIceHydrateEquilibrium.requireBinaryFeed(system);
    return MethaneIceHydrateEquilibrium.pressure(system.getTemperature());
  }

  /**
   * Calculates incipient hydrate pressure at the system temperature and updates the absolute pressure (bar). The GF and
   * PVTsim models compare ice Ih with the flashed fluid and select the stable supported lattice. Water vapor can supply
   * the water reference in a gas without an aqueous phase. Pitzer uses its qualified aqueous model.
   *
   * @throws neqsim.util.exception.IsNaNException if no finite equilibrium pressure is available
   * @see #getHydrateEquilibriumDiagnostics()
   */
  public void hydrateFormationPressure() throws IsNaNException {
    solveHydrateFormationPressure(isRunAsThread());
  }

  /**
   * Calculates the onset pressure at the current temperature, updates the fluid and returns its diagnostics. This call
   * completes synchronously, including when threaded execution is configured for other operations.
   *
   * @return immutable boundary result with pressure in bara, water reference, lattice and residuals
   * @throws IsNaNException if no finite boundary is available
   * @see #hydrateFormationPressure()
   */
  public HydrateEquilibriumDiagnostics hydrateFormationPressureWithDiagnostics() throws IsNaNException {
    solveHydrateFormationPressure(false);
    return getHydrateEquilibriumDiagnostics();
  }

  /**
   * Runs the standard hydrate pressure calculation.
   *
   * @param asynchronous whether to use a worker for operations that support threaded execution
   * @throws IsNaNException if no finite boundary is available
   */
  private void solveHydrateFormationPressure(boolean asynchronous) throws IsNaNException {
    if (runPitzerHydrateFlash(true, 0, asynchronous)) {
      return;
    }
    operation = new HydrateFormationPressureFlash(system);
    getOperation().run();
    if (!Double.isFinite(system.getPressure()) || !(system.getPressure() > 0.0)) {
      throw new neqsim.util.exception.IsNaNException(this, "hydrateFormationPressure",
          "No finite hydrate equilibrium pressure");
    }
  }

  /**
   * Calculates the numerical wax appearance temperature at the current pressure.
   *
   * <p>
   * Requires characterized wax formers and {@code addSolidComplexPhase("wax")}. Independent TP flashes bracket the
   * transition through a wax mass fraction of 1e-8 within 1e-4 K. On success the system contains the verified warm
   * endpoint phase state; no artificial wax phase is appended. The search is bounded to 100-1000 K and preserves the
   * configured fluid phase checks. An unsuccessful search leaves the input state unchanged.
   * </p>
   *
   * @throws neqsim.util.exception.IsNaNException if any.
   * @throws IllegalArgumentException if feed conditions or wax configuration are invalid
   * @throws IllegalStateException if the TP appearance bracket or a balanced endpoint cannot be verified
   */
  public void calcWAT() throws IsNaNException {
    operation = new WATcalc(system);
    getOperation().run();
    if (Double.isNaN(system.getTemperature())) {
      throw new neqsim.util.exception.IsNaNException(this, "calcWAT",
          "Could not find a finite wax appearance temperature");
    }
  }

  /**
   * run.
   */
  public void run() {
    setThermoOperationThread(new Thread(operation));
    getThermoOperationThread().start();
  }

  /**
   * waitAndCheckForFinishedCalculation.
   *
   * @param maxTime a int
   * @return a boolean
   */
  public boolean waitAndCheckForFinishedCalculation(int maxTime) {
    try {
      getThermoOperationThread().join(maxTime);
      getThermoOperationThread().interrupt();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    boolean didFinish = !getThermoOperationThread().isInterrupted();
    // getThermoOperationThread().stop();
    return didFinish;
  }

  /**
   * waitToFinishCalculation.
   */
  public void waitToFinishCalculation() {
    try {
      getThermoOperationThread().join();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }

  /**
   * calcSolidComlexTemperature.
   *
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void calcSolidComlexTemperature() throws IsNaNException {
    operation = new SolidComplexTemperatureCalc(system);
    getOperation().run();
    if (Double.isNaN(system.getTemperature())) {
      throw new neqsim.util.exception.IsNaNException(this, "calcSolidComlexTemperature",
          "error in WAT() - could not find solution - possible no dew point exists");
    }
  }

  /**
   * calcSolidComlexTemperature.
   *
   * @param comp1 a {@link java.lang.String} object
   * @param comp2 a {@link java.lang.String} object
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void calcSolidComlexTemperature(String comp1, String comp2) throws IsNaNException {
    SolidComplexTemperatureResult result = calcSolidComplexTemperatureWithDiagnostics(comp1, comp2);
    if (!result.isConverged()) {
      throw new IllegalStateException(result.getFailureReason());
    }
  }

  /**
   * Calculates a solid-complex equilibrium temperature and returns convergence diagnostics. The built-in water
   * complexes with MEG, TEG and methanol accept either component order.
   *
   * @param comp1 first component in the modeled complex
   * @param comp2 second component in the modeled complex
   * @return converged or failed solid-complex temperature result
   */
  public SolidComplexTemperatureResult calcSolidComplexTemperatureWithDiagnostics(String comp1, String comp2) {
    SolidComplexTemperatureCalc calculator = new SolidComplexTemperatureCalc(system, comp1, comp2);
    operation = calculator;
    calculator.run();
    return calculator.getResult();
  }

  /**
   * calcImobilePhaseHydrateTemperature.
   *
   * @param temperature an array of type double
   * @param pressure an array of type double
   * @return an array of type double
   */
  public double[] calcImobilePhaseHydrateTemperature(double[] temperature, double[] pressure) {
    double[] hydTemps = new double[temperature.length];
    SystemInterface systemTemp;
    ThermodynamicOperations opsTemp;
    systemTemp = system.clone();

    for (int i = 0; i < temperature.length; i++) {
      // todo: this function does not actually set hydTemps which is the returned
      // variable
      /*
       * opsTemp = new ThermodynamicOperations(systemTemp); systemTemp.setTemperature(temperature[i]);
       * systemTemp.setPressure(pressure[i]); systemTemp.init(0); systemTemp.display(); try {
       * opsTemp.hydrateFormationTemperature(); } catch (Exception ex) { logger.error(ex.getMessage(),e); }
       * systemTemp.display(); hydTemps[i] = systemTemp.getTemperature();
       */
      opsTemp = new ThermodynamicOperations(systemTemp);
      systemTemp.setTemperature(temperature[i]);
      systemTemp.setPressure(pressure[i]);

      opsTemp.TPflashForModel();
      // systemTemp.display();
      systemTemp = systemTemp.phaseToSystem(0);
    }

    opsTemp = new ThermodynamicOperations(systemTemp);
    systemTemp.setHydrateCheck(true);
    systemTemp.setMixingRule(9);
    try {
      opsTemp.hydrateFormationTemperature();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    // systemTemp.display();
    return hydTemps;
  }

  /**
   * calcTOLHydrateFormationTemperature.
   *
   * @return a double
   */
  public double calcTOLHydrateFormationTemperature() {
    TPflashForModel();

    SystemInterface systemTemp = system.phaseToSystem(0);
    ThermodynamicOperations opsTemp = new ThermodynamicOperations(systemTemp);
    try {
      opsTemp.hydrateFormationTemperature();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    // systemTemp.display();
    system.setTemperature(systemTemp.getTemperature());
    TPflashForModel();
    return system.getTemperature();
  }

  /**
   * Changes the amount of an inhibitor in the fluid until the hydrate formation temperature is the asked one. All other
   * amounts are unchanged. The amount becomes zero when the fluid needs no inhibitor.
   *
   * @param inhibitorName name of an inhibitor that is already added to the fluid, for example MEG or methanol
   * @param hydEqTemperature asked hydrate formation temperature in kelvin
   * @throws IllegalArgumentException if the temperature is not a positive number, or the fluid lacks water or the
   * inhibitor
   * @throws IllegalStateException if no amount gives this temperature
   */
  public void hydrateInhibitorConcentration(String inhibitorName, double hydEqTemperature) {
    operation = new HydrateInhibitorConcentrationFlash(system, inhibitorName, hydEqTemperature);
    operation.run();
  }

  /**
   * hydrateInhibitorConcentrationSet.
   *
   * @param inhibitorName a {@link java.lang.String} object
   * @param wtfrac a double
   */
  public void hydrateInhibitorConcentrationSet(String inhibitorName, double wtfrac) {
    operation = new HydrateInhibitorwtFlash(system, inhibitorName, wtfrac);
    operation.run();
  }

  /**
   * Calculates the hydrate boundary at the system pressure from a supplied starting temperature. Check convergence
   * before using the result.
   *
   * @param initialTemperatureGuess starting temperature in kelvin
   * @see #getHydrateEquilibriumDiagnostics()
   */
  public void hydrateFormationTemperature(double initialTemperatureGuess) {
    if (system instanceof neqsim.thermo.system.SystemPitzer) {
      if (!Double.isFinite(initialTemperatureGuess) || initialTemperatureGuess < 273.15
          || initialTemperatureGuess > 323.15) {
        throw new IllegalArgumentException("Pitzer hydrate temperature guess must be within 273.15-323.15 K");
      }
      runPitzerHydrateFlash(false, 0, isRunAsThread());
      return;
    }
    system.setTemperature(initialTemperatureGuess);
    operation = new HydrateFormationTemperatureFlash(system);
    if (!isRunAsThread()) {
      getOperation().run();
    } else {
      run();
    }
  }

  /**
   * Calculates incipient hydrate temperature at the system pressure and updates the temperature (K). The GF and PVTsim
   * models compare ice Ih with the flashed fluid and select the stable supported lattice. Dissolved inhibitors affect
   * the aqueous water fugacity. A gas without bulk liquid water can reach a gas-hydrate boundary. Pitzer uses its
   * qualified aqueous model.
   *
   * @throws neqsim.util.exception.IsNaNException if no finite equilibrium temperature is available
   * @see #getHydrateEquilibriumDiagnostics()
   */
  public void hydrateFormationTemperature() throws IsNaNException {
    solveHydrateFormationTemperature(isRunAsThread());
  }

  /**
   * Calculates the onset temperature at the current pressure, updates the fluid and returns its diagnostics. This call
   * completes synchronously, including when threaded execution is configured for other operations.
   *
   * @return immutable boundary result with temperature in K, water reference, lattice and residuals
   * @throws IsNaNException if no finite boundary is available
   * @see #hydrateFormationTemperature()
   */
  public HydrateEquilibriumDiagnostics hydrateFormationTemperatureWithDiagnostics() throws IsNaNException {
    solveHydrateFormationTemperature(false);
    return getHydrateEquilibriumDiagnostics();
  }

  /**
   * Runs the standard hydrate temperature calculation.
   *
   * @param asynchronous whether to use a worker for operations that support threaded execution
   * @throws IsNaNException if no finite boundary is available
   */
  private void solveHydrateFormationTemperature(boolean asynchronous) throws IsNaNException {
    if (runPitzerHydrateFlash(false, 0, asynchronous)) {
      return;
    }
    setHydrateTemperatureGuess();
    runHydrateFormationTemperatureFlash(asynchronous);

    // The secant search is sensitive to where it starts, so one failed start does not mean the
    // fluid has no hydrate temperature. Concentrated brines in particular converge from a start
    // near the ice point but not from the pressure based guess above. Retrying across the range
    // where hydrates of the common formers are stable can recover a verified root. If every
    // attempt fails, report that no result is available; this does not prove the absence of hydrates.
    double[] retryTemperatures = {273.15, 268.15, 278.15, 263.15, 283.15, 258.15};
    for (int attempt = 0; attempt < retryTemperatures.length && Double.isNaN(system.getTemperature()); attempt++) {
      system.setTemperature(retryTemperatures[attempt]);
      runHydrateFormationTemperatureFlash(asynchronous);
    }

    if (Double.isNaN(system.getTemperature())) {
      throw new neqsim.util.exception.IsNaNException(this, "hydrateFormationTemperature",
          "Hydrate formation temperature did not converge at " + system.getPressure()
              + " bara. No hydrate equilibrium temperature is available for this fluid.");
    }
    // logger.info("Hydrate structure " + (((ComponentHydrate)
    // system.getPhase(4).getComponent("water")).getHydrateStructure() + 1));
  }

  /** Seeds the hydrate temperature search using pressure and the inhibitor-to-water ratio. */
  private void setHydrateTemperatureGuess() {
    // Mole numbers are defined before the first init; overall fractions z are not.
    double factor = 1.0;
    double waterMoles = 0.0;
    if (system.getPhase(0).hasComponent("water")) {
      waterMoles = system.getPhase(0).getComponent("water").getNumberOfmoles();
    }
    if (waterMoles > 0.0 && system.getPhase(0).hasComponent("methanol")) {
      factor -= 2 * system.getPhase(0).getComponent("methanol").getNumberOfmoles() / waterMoles;
    }
    if (waterMoles > 0.0 && system.getPhase(0).hasComponent("MEG")) {
      factor -= 2 * system.getPhase(0).getComponent("MEG").getNumberOfmoles() / waterMoles;
    }
    if (!Double.isFinite(factor)) {
      factor = 1.0;
    }
    // Ensure factor is positive but allow inhibitor effects
    if (factor < 0.1) {
      factor = 0.1;
    }

    system.setTemperature(273.0 + system.getPressure() / 100.0 * 20.0 * factor - 20.0);
    if (system.getTemperature() > 298.15) {
      system.setTemperature(273.0 + 25.0);
    }
    if (system.getTemperature() < 200.0) {
      system.setTemperature(200.0); // Don't start too low
    }
  }

  /**
   * Run a single hydrate formation temperature flash from the current system temperature.
   *
   * @param asynchronous whether to start the operation on a worker
   */
  private void runHydrateFormationTemperatureFlash(boolean asynchronous) {
    operation = new HydrateFormationTemperatureFlash(system);
    try {
      if (!asynchronous) {
        getOperation().run();
      } else {
        run();
      }
    } catch (java.util.concurrent.CancellationException ex) {
      throw ex;
    } catch (IllegalStateException ex) {
      if (ex.getMessage() == null || (!ex.getMessage().startsWith("Hydrate fluid inventory")
          && !ex.getMessage().startsWith("Reactive CO2/brine"))) {
        throw ex;
      }
      // The operation restores the original feed and reports NaN before rejecting an
      // invalid phase split or reactive equilibrium. The no-argument wrapper may retry from another temperature.
    }
  }

  /**
   * hydrateFormationTemperature.
   *
   * @param structure 0 for the legacy ice calculation, 1 for fixed sI, 2 for fixed sII or 3 for supported sH
   * @throws neqsim.util.exception.IsNaNException if equilibrium cannot be found
   */
  public void hydrateFormationTemperature(int structure) throws IsNaNException {
    if (system instanceof neqsim.thermo.system.SystemPitzer) {
      if (structure != 1 && structure != 2) {
        throw new IllegalArgumentException("Pitzer hydrate structure must be 1 or 2; ice equilibrium is not supported");
      }
      runPitzerHydrateFlash(false, structure, isRunAsThread());
      return;
    }
    if (structure < 0 || structure > 3) {
      throw new IllegalArgumentException("Expected 0 (ice), 1 (sI), 2 (sII) or 3 (sH)");
    }
    system.setTemperature(274.0);
    if (structure == 0) {
      system.setSolidPhaseCheck("water");
      system.setHydrateCheck(true);
      operation = new FreezingPointTemperatureFlash(system);
      for (int i = 0; i < system.getPhases()[4].getNumberOfComponents(); i++) {
        ((ComponentHydrate) system.getPhases()[4].getComponent(i)).setHydrateStructure(-1);
      }
    } else {
      operation = new HydrateFormationTemperatureFlash(system, structure);
    }
    if (!isRunAsThread()) {
      getOperation().run();
      // The 274 K secant start can stall near the onset of water-lean gases. Retry a failed
      // synchronous sI or sII solve from the pressure-based estimate. Keep the requested lattice,
      // since the automatic solver could return the other structure at a higher temperature.
      if ((structure == 1 || structure == 2) && Double.isNaN(system.getTemperature())) {
        setHydrateTemperatureGuess();
        // Bound the work to the pressure guess and the first three starts from the automatic retry list.
        for (double start : new double[] {system.getTemperature(), 273.15, 268.15, 278.15}) {
          system.setTemperature(start);
          operation = new HydrateFormationTemperatureFlash(system, structure);
          getOperation().run();
          if (Double.isFinite(system.getTemperature())) {
            break;
          }
        }
      }
    } else {
      run();
    }

    if (Double.isNaN(system.getTemperature())) {
      throw new neqsim.util.exception.IsNaNException(this, "hydrateFormationTemperature",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * Dispatches Pitzer hydrate calculations to the activity-consistent bounded solver.
   *
   * @param solvePressure true to solve pressure, false to solve temperature
   * @param structure 0 for automatic selection, 1 for sI, 2 for sII
   * @param asynchronous whether to start the operation on a worker
   * @return true when this is a Pitzer system and the operation was dispatched
   */
  private boolean runPitzerHydrateFlash(boolean solvePressure, int structure, boolean asynchronous) {
    if (!(system instanceof neqsim.thermo.system.SystemPitzer)) {
      return false;
    }
    neqsim.thermodynamicoperations.flashops.saturationops.PitzerHydrateFlash flash = new neqsim.thermodynamicoperations.flashops.saturationops.PitzerHydrateFlash(
        (neqsim.thermo.system.SystemPitzer) system, solvePressure);
    flash.setStructure(structure);
    operation = flash;
    if (!asynchronous) {
      flash.run();
    } else {
      run();
    }
    return true;
  }

  /**
   * hydrateEquilibriumLine.
   *
   * @param minimumPressure a double
   * @param maximumPressure a double
   */
  public void hydrateEquilibriumLine(double minimumPressure, double maximumPressure) {
    operation = new HydrateEquilibriumLine(system, minimumPressure, maximumPressure);
    if (!isRunAsThread()) {
      getOperation().run();
    } else {
      run();
    }
  }

  /**
   * Calculate both vapor-liquid envelope maxima without a user seed or branch selection. The feed is unchanged. A
   * failed direct search falls back to one shared envelope trace.
   *
   * @return extrema in K and bara, including whether tracing was required
   * @throws IllegalArgumentException for a single active component
   * @throws IllegalStateException if a consistent pair cannot be determined
   */
  public EnvelopeExtrema calcEnvelopeExtrema() {
    return EnvelopeExtrema.calculate(system);
  }

  /**
   * Locate a local pressure maximum directly from a nearby temperature and pressure.
   *
   * @param point initial and final temperature (K) and pressure (bara)
   * @param dew true for a vapor bulk phase, false for a liquid bulk phase
   * @throws IllegalStateException if the local maximum cannot be determined
   */
  public void calcCricoP(double[] point, boolean dew) {
    directExtremum(point, dew, true);
  }

  /**
   * Locate a local temperature maximum directly from a nearby temperature and pressure.
   *
   * @param point initial and final temperature (K) and pressure (bara)
   * @param dew true for a vapor bulk phase, false for a liquid bulk phase
   * @throws IllegalStateException if the local maximum cannot be determined
   */
  public void calcCricoT(double[] point, boolean dew) {
    directExtremum(point, dew, false);
  }

  /**
   * Initialize the missing incipient composition from Wilson ratios.
   *
   * @param point temperature and pressure seed
   * @param dew true for the dew branch
   * @param pressure true to maximize pressure
   */
  private void directExtremum(double[] point, boolean dew, boolean pressure) {
    if (point == null || point.length < 2 || !(point[0] > 0.0 && point[1] > 0.0) || !Double.isFinite(point[0])
        || !Double.isFinite(point[1])) {
      throw new IllegalArgumentException("Expected positive finite temperature (K) and pressure (bara)");
    }
    SystemInterface seed = system.clone();
    seed.init(0);
    int n = seed.getNumberOfComponents();
    double[] bulk = seed.getMolarComposition();
    double[] incipient = new double[n];
    double sum = 0.0;
    for (int i = 0; i < n; i++) {
      ComponentInterface component = seed.getComponent(i);
      double k = component.getPC() / point[1]
          * Math.exp(5.373 * (1.0 + component.getAcentricFactor()) * (1.0 - component.getTC() / point[0]));
      incipient[i] = dew ? bulk[i] / k : bulk[i] * k;
      sum += incipient[i];
    }
    for (int i = 0; i < n; i++) {
      incipient[i] /= sum;
    }
    double[] x = dew ? incipient : bulk;
    double[] y = dew ? bulk : incipient;
    // Relax the Wilson estimate at fixed T,P before applying the coupled Newton corrector.
    seed.setTemperature(point[0]);
    seed.setPressure(point[1]);
    seed.setPhaseType(0, PhaseType.GAS);
    seed.setPhaseType(1, PhaseType.OIL);
    for (int step = 0; step < 4; step++) {
      for (int i = 0; i < n; i++) {
        seed.getPhase(0).getComponent(i).setx(y[i]);
        seed.getPhase(1).getComponent(i).setx(x[i]);
      }
      seed.init(1);
      sum = 0.0;
      for (int i = 0; i < n; i++) {
        double logK = seed.getPhase(1).getComponent(i).getLogFugacityCoefficient()
            - seed.getPhase(0).getComponent(i).getLogFugacityCoefficient();
        incipient[i] = bulk[i] * Math.exp(dew ? -logK : logK);
        sum += incipient[i];
      }
      for (int i = 0; i < n; i++) {
        incipient[i] /= sum;
      }
    }
    if (pressure) {
      calcCricoP(point, x, y);
    } else {
      calcCricoT(point, x, y);
    }
  }

  /**
   * Refine a traced pressure maximum at equilibrium.
   *
   * @param cricondenBar an array of type double
   * @param cricondenBarX an array of type double
   * @param cricondenBarY phase-zero mole fractions at the traced estimate, updated on success
   * @throws IllegalStateException if the local maximum cannot be refined
   */
  public void calcCricoP(double[] cricondenBar, double[] cricondenBarX, double[] cricondenBarY) {
    double phasefraction = 1.0 - 1e-10;

    operation = new CricondenBarFlash(system, fileName, phasefraction, cricondenBar, cricondenBarX, cricondenBarY);

    getOperation().run();
  }

  /**
   * Refine a traced temperature maximum at equilibrium.
   *
   * @param cricondenTherm an array of type double
   * @param cricondenThermX an array of type double
   * @param cricondenThermY phase-zero mole fractions at the traced estimate, updated on success
   * @throws IllegalStateException if the local maximum cannot be refined
   */
  public void calcCricoT(double[] cricondenTherm, double[] cricondenThermX, double[] cricondenThermY) {
    double phasefraction = 1.0 - 1e-10;

    operation = new CricondenThermFlash(system, fileName, phasefraction, cricondenTherm, cricondenThermX,
        cricondenThermY);

    getOperation().run();
  }

  /**
   * waterDewPointLine.
   *
   * @param minimumPressure a double
   * @param maximumPressure a double
   */
  public void waterDewPointLine(double minimumPressure, double maximumPressure) {
    operation = new WaterDewPointEquilibriumLine(system, minimumPressure, maximumPressure);
    if (!isRunAsThread()) {
      getOperation().run();
    } else {
      run();
    }
  }

  /**
   * Trace the mixture phase envelope and refine its maximum pressure.
   *
   * @return the cricondenbar pressure in bara
   * @throws IllegalStateException if the mixture envelope or local maximum cannot be determined
   */
  public double calcCricondenBar() {
    operation = new CricondenbarFlash(system);
    operation.run();
    return system.getPressure();
  }

  /**
   * Find the bubble point pressure at the temperature of the fluid, by successive substitution.
   *
   * @throws neqsim.util.exception.IsNaNException if no bubble point is found, for example above the critical
   * temperature
   */
  public void bubblePointPressureFlash() throws IsNaNException {
    if (system.tryDirectBubblePoint(true)) {
      return;
    }
    system.init(0);
    ConstantDutyFlashInterface operation = new BubblePointPressureFlash(system);
    system.setBeta(1, 1.0 - 1e-10);
    system.setBeta(0, 1e-10);
    operation.run();
    if (!Double.isFinite(system.getPressure()) || system.getPressure() <= 0.0 || operation.isSuperCritical()) {
      throw bubblePointNotFound();
    }
  }

  /**
   * Find the bubble point pressure at the temperature of the fluid.
   *
   * <p>
   * Close to the critical temperature the fast iteration can fail. For mixtures without water, ions and reactions, the
   * bubble point is then located with TP flashes, without use of the start pressure.
   * </p>
   *
   * @param derivatives true to iterate with pressure derivatives, false for successive substitution
   * @throws neqsim.util.exception.IsNaNException if no bubble point is found, for example above the critical
   * temperature
   */
  public void bubblePointPressureFlash(boolean derivatives) throws IsNaNException {
    if (system.tryDirectBubblePoint(true)) {
      return;
    }
    ConstantDutyFlashInterface operation = null;
    if (derivatives) {
      operation = new BubblePointPressureFlashDer(system);
    } else {
      operation = new BubblePointPressureFlash(system);
    }
    try {
      operation.run();
    } catch (Exception e) {
      IsNaNException failure = new IsNaNException(this, "bubblePointPressureFlash", "saturation calculation failed");
      failure.initCause(e);
      throw failure;
    }
    if (!Double.isFinite(system.getPressure()) || system.getPressure() <= 0.0 || operation.isSuperCritical()) {
      throw bubblePointNotFound();
    }
  }

  /**
   * Describe a bubble point calculation that gave no answer.
   *
   * @return exception that names the temperature and the possible reasons
   */
  private IsNaNException bubblePointNotFound() {
    return new IsNaNException("ThermodynamicOperations", "bubblePointPressureFlash", String.format(
        java.util.Locale.ROOT,
        "no bubble point pressure was found at %.2f K. Either the solver did not converge, or the fluid has no bubble "
            + "point at this temperature because it is above the critical one. calcPTphaseEnvelope shows which",
        system.getTemperature()));
  }

  /**
   * constantPhaseFractionPressureFlash.
   *
   * @param fraction a double
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void constantPhaseFractionPressureFlash(double fraction) throws IsNaNException {
    system.init(0);
    if (fraction < 1e-10) {
      fraction = 1e-10;
    }
    if (fraction > 1.0 - 1e-10) {
      fraction = 1.0 - 1.0e-10;
    }
    ConstantDutyFlashInterface operation = new ConstantDutyPressureFlash(system);
    system.setBeta(1, 1.0 - fraction);
    system.setBeta(0, fraction);
    operation.run();
    if (!Double.isFinite(system.getPressure()) || system.getPressure() <= 0.0 || operation.isSuperCritical()) {
      throw new neqsim.util.exception.IsNaNException(this, "constantPhaseFractionPressureFlash",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * constantPhaseFractionTemperatureFlash.
   *
   * @param fraction a double
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void constantPhaseFractionTemperatureFlash(double fraction) throws IsNaNException {
    system.init(0);
    if (fraction < 1e-10) {
      fraction = 1e-10;
    }
    if (fraction > 1.0 - 1e-10) {
      fraction = 1.0 - 1.0e-10;
    }
    ConstantDutyFlashInterface operation = new ConstantDutyTemperatureFlash(system);
    // ensure the phase fractions sum to unity
    system.setBeta(1, 1.0 - fraction);
    system.setBeta(0, fraction);
    operation.run();
    if (!Double.isFinite(system.getTemperature()) || system.getTemperature() <= 0.0 || operation.isSuperCritical()) {
      throw new neqsim.util.exception.IsNaNException(this, "constantPhaseFractionTemperatureFlash",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * dewPointMach.
   *
   * @param componentName a {@link java.lang.String} object
   * @param specification a {@link java.lang.String} object
   * @param spec a double
   * @throws neqsim.util.exception.IsNaNException if any.
   */
  public void dewPointMach(String componentName, String specification, double spec) throws IsNaNException {
    // int componentNumber =
    // system.getPhase(0).getComponent(componentName).getComponentNumber();

    double dn = 0;
    if (system.getPhase(0).hasComponent(componentName)) {
      dn = system.getNumberOfMoles() / 1.0e6;
      system.addComponent(componentName, dn);
    } else {
      throw new neqsim.util.exception.IsNaNException(this, "dewPointMach",
          "Specified component is not present in mixture: " + componentName);
    }
    double newTemperature = system.getTemperature();
    double oldTemperature = newTemperature;
    int iterations = 0;
    if (specification.equals("dewPointTemperature")) {
      // logger.info("new temperature " + newTemperature);
      do {
        iterations++;
        system.init(0);
        dewPointTemperatureFlash();
        newTemperature = system.getTemperature();
        // logger.info("new temperature " + newTemperature);
        double oldMoles = system.getPhase(0).getComponent(componentName).getNumberOfmoles();
        if (iterations > 1) {
          system.addComponent(componentName,
              -(iterations / (30.0 + iterations)) * (newTemperature - spec) / ((newTemperature - oldTemperature) / dn));
        } else {
          system.addComponent(componentName, system.getNumberOfMoles() / 1.0e6);
        }
        dn = system.getPhase(0).getComponent(componentName).getNumberOfmoles() - oldMoles;
        oldTemperature = newTemperature;
      } while (Math.abs(dn / system.getPhase(0).getComponent(componentName).getNumberOfmoles()) > 1e-9 || iterations < 5
          || iterations > 105);

      dewPointTemperatureFlash();
    }

    if (Double.isNaN(system.getPressure())) {
      throw new neqsim.util.exception.IsNaNException(this, "dewPointMach",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * Find the dew point temperature at the pressure of the fluid.
   *
   * <p>
   * A dew point temperature exists only up to the cricondenbar, which {@link #calcEnvelopeExtrema()} gives. A cold,
   * dense fluid can still split into two liquids above it. That temperature is not a dew point and is not returned.
   * </p>
   *
   * @throws neqsim.util.exception.NoDewPointException if the pressure is above the cricondenbar
   * @throws neqsim.util.exception.IsNaNException if no dew point is found for another or an unknown reason
   */
  public void dewPointTemperatureFlash() throws IsNaNException {
    ConstantDutyFlashInterface operation = new neqsim.thermodynamicoperations.flashops.saturationops.DewPointTemperatureFlash(
        system);
    operation.run();
    if (!Double.isFinite(system.getTemperature()) || system.getTemperature() <= 0.0 || operation.isSuperCritical()) {
      throw DewPointFailure.forTemperature(system, "dewPointTemperatureFlash");
    }
  }

  /**
   * Find the dew point temperature at the pressure of the fluid.
   *
   * <p>
   * A dew point temperature exists only up to the cricondenbar, which {@link #calcEnvelopeExtrema()} gives. A cold,
   * dense fluid can still split into two liquids above it. That temperature is not a dew point and is not returned.
   * </p>
   *
   * @param derivatives true to iterate with temperature derivatives, without a check of the answer
   * @throws neqsim.util.exception.NoDewPointException if the pressure is above the cricondenbar
   * @throws neqsim.util.exception.IsNaNException if no dew point is found for another or an unknown reason
   */
  public void dewPointTemperatureFlash(boolean derivatives) throws IsNaNException {
    ConstantDutyFlashInterface operation = new neqsim.thermodynamicoperations.flashops.saturationops.DewPointTemperatureFlash(
        system);
    if (derivatives) {
      operation = new DewPointTemperatureFlashDer(system);
    }
    try {
      operation.run();
    } catch (RuntimeException numericalFailure) {
      // The derivative iteration can step to a temperature where the equation of state has no volume. A pure fluid at
      // or
      // above its critical pressure is refused before the iteration, with its own message.
      if (!derivatives || system.getNumberOfComponents() == 1) {
        throw numericalFailure;
      }
      IsNaNException failure = DewPointFailure.forTemperature(system, "dewPointTemperatureFlash");
      failure.initCause(numericalFailure);
      throw failure;
    }
    if (!Double.isFinite(system.getTemperature()) || system.getTemperature() <= 0.0 || operation.isSuperCritical()) {
      throw DewPointFailure.forTemperature(system, "dewPointTemperatureFlash");
    }
  }

  /**
   * Computes the capillary dew point temperature at the current system pressure.
   *
   * <p>
   * The capillary dew point accounts for the Young-Laplace pressure difference across the curved gas-liquid interface
   * in a pore or capillary. This shifts the dew point to a higher temperature than the bulk (flat-interface) dew point.
   * </p>
   *
   * @param poreRadiusM the effective pore or capillary radius in meters
   * @throws neqsim.util.exception.IsNaNException if the calculation does not converge
   */
  public void capillaryDewPointTemperatureFlash(double poreRadiusM) throws IsNaNException {
    ConstantDutyFlashInterface operation = new CapillaryDewPointFlash(system, poreRadiusM);
    operation.run();
    if (!Double.isFinite(system.getTemperature()) || system.getTemperature() <= 0.0 || operation.isSuperCritical()) {
      throw new neqsim.util.exception.IsNaNException(this, "capillaryDewPointTemperatureFlash",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * Computes the capillary dew point temperature with a specified contact angle.
   *
   * @param poreRadiusM the effective pore or capillary radius in meters
   * @param contactAngleRad the contact angle in radians (0 = perfect wetting)
   * @throws neqsim.util.exception.IsNaNException if the calculation does not converge
   */
  public void capillaryDewPointTemperatureFlash(double poreRadiusM, double contactAngleRad) throws IsNaNException {
    ConstantDutyFlashInterface operation = new CapillaryDewPointFlash(system, poreRadiusM, contactAngleRad);
    operation.run();
    if (!Double.isFinite(system.getTemperature()) || system.getTemperature() <= 0.0 || operation.isSuperCritical()) {
      throw new neqsim.util.exception.IsNaNException(this, "capillaryDewPointTemperatureFlash",
          "Could not find solution - possible no dew point exists");
    }
  }

  /**
   * Find the dew point pressure at the temperature of the fluid, with a second start value when the first one fails.
   *
   * <p>
   * A dew point pressure exists only up to the cricondentherm, which {@link #calcEnvelopeExtrema()} gives. The pressure
   * of the fluid is the start value. It is restored when the call fails.
   * </p>
   *
   * @throws neqsim.util.exception.NoDewPointException if the temperature is above the cricondentherm
   * @throws neqsim.util.exception.IsNaNException if no dew point is found for another or an unknown reason
   */
  public void dewPointPressureFlashHC() throws IsNaNException {
    // try{
    system.init(0);
    ConstantDutyFlashInterface operation = new HCdewPointPressureFlash(system);
    operation.run();
    if (!Double.isFinite(system.getPressure()) || system.getPressure() <= 0.0 || operation.isSuperCritical()) {
      throw DewPointFailure.forPressure(system, "dewPointPressureFlashHC");
    }
    // }
  }

  /**
   * Find the dew point pressure at the temperature of the fluid.
   *
   * <p>
   * A dew point pressure exists only up to the cricondentherm, which {@link #calcEnvelopeExtrema()} gives. The pressure
   * of the fluid is the start value. It is not a result when the call fails.
   * </p>
   *
   * @throws neqsim.util.exception.NoDewPointException if the temperature is above the cricondentherm
   * @throws neqsim.util.exception.IsNaNException if no dew point is found for another or an unknown reason
   */
  public void dewPointPressureFlash() throws IsNaNException {
    // try{
    system.init(0);
    ConstantDutyFlashInterface operation = new DewPointPressureFlash(system);
    operation.run();
    if (!Double.isFinite(system.getPressure()) || system.getPressure() <= 0.0 || operation.isSuperCritical()) {
      throw DewPointFailure.forPressure(system, "dewPointPressureFlash");
    }
    // }
  }

  /**
   * getJfreeChart.
   *
   * @return a {@link org.jfree.chart.JFreeChart} object
   */
  public org.jfree.chart.JFreeChart getJfreeChart() {
    return getOperation().getJFreeChart("");
  }

  // public void dewPointPressureFlash(){
  // constantDutyFlashInterface operation = new constantDutyPressureFlash(system);
  // operation.setBeta((1-1e-7));
  // operation.run();
  // }
  /**
   * Trace from the dew side on a private copy, stopping if both temperature and pressure turn upward together before a
   * critical crossing. This synchronous alternative to {@link #calcPTphaseEnvelope()} lets gas quality studies retain
   * the initial dew branch when continuation folds back toward high pressure.
   *
   * @return tracer whose {@link PTPhaseEnvelopeMichelsen#isStoppedAtDewTurn()} flags a partial dew branch
   * @throws IllegalStateException if no point converges or a trace limit is reached
   */
  public PTPhaseEnvelopeMichelsen calcPTphaseEnvelopeUntilDewTurn() {
    PTPhaseEnvelopeMichelsen tracer = new PTPhaseEnvelopeMichelsen(system.clone(), fileName, 1.0 - 1e-10, 1.0, false);
    operation = tracer;
    tracer.runUntilDewTurn();
    return tracer;
  }

  /**
   * calcPTphaseEnvelope.
   */
  public void calcPTphaseEnvelope() {
    operation = new PTPhaseEnvelopeMichelsen(system, fileName, (1.0 - 1e-10), 1.0, false);
    getOperation().run();
  }

  /**
   * calcPTphaseEnvelope.
   *
   * @param bubfirst a boolean
   * @param lowPres a double
   */
  public void calcPTphaseEnvelope(boolean bubfirst, double lowPres) {
    double phasefraction = 1.0 - 1e-10;
    if (bubfirst) {
      phasefraction = 1.0e-10;
    }
    operation = new PTPhaseEnvelopeMichelsen(system, fileName, phasefraction, lowPres, bubfirst);
    if (!isRunAsThread()) {
      getOperation().run();
    } else {
      run();
    }
  }

  /**
   * calcPTphaseEnvelope.
   *
   * @param lowPres a double
   */
  public void calcPTphaseEnvelope(double lowPres) {
    operation = new PTPhaseEnvelopeMichelsen(system, fileName, 1e-10, lowPres, true);
    getOperation().run();
  }

  /**
   * calcPTphaseEnvelope.
   *
   * @param bubfirst a boolean
   */
  public void calcPTphaseEnvelope(boolean bubfirst) {
    double phasefraction = 1.0 - 1e-10;
    if (bubfirst) {
      phasefraction = 1.0e-10;
    }
    operation = new PTPhaseEnvelopeMichelsen(system, fileName, phasefraction, 1.0, bubfirst);
    if (!isRunAsThread()) {
      getOperation().run();
    } else {
      run();
    }
  }

  /**
   * calcPTphaseEnvelope.
   *
   * @param lowPres a double
   * @param phasefraction a double
   */
  public void calcPTphaseEnvelope(double lowPres, double phasefraction) {
    operation = new PTPhaseEnvelopeMichelsen(system, fileName, phasefraction, lowPres, true);
    getOperation().run();
  }

  /**
   * Calculates a PT phase envelope.
   *
   * @deprecated Use {@link #calcPTphaseEnvelope()} instead. This method now delegates to the standard phase envelope
   * calculation.
   */
  @Deprecated
  public void calcPTphaseEnvelope2() {
    calcPTphaseEnvelope();
  }

  /**
   * Calculates a PT phase envelope.
   *
   * @deprecated Use {@link #calcPTphaseEnvelope()} instead. This method now delegates to the standard phase envelope
   * calculation.
   */
  @Deprecated
  public void calcPTphaseEnvelopeNew() {
    calcPTphaseEnvelope();
  }

  /**
   * Calculates a phase envelope matrix using PTphaseEnvelopeNew3. This grid-based method evaluates the phase state at
   * each point in a P-T grid, rather than tracing the boundary.
   *
   * @param minPressure minimum pressure (bar)
   * @param maxPressure maximum pressure (bar)
   * @param minTemp minimum temperature (C)
   * @param maxTemp maximum temperature (C)
   * @param pressureStep step size for pressure (bar)
   * @param tempStep step size for temperature (C)
   */
  public void calcPTphaseEnvelopeNew3(double minPressure, double maxPressure, double minTemp, double maxTemp,
      double pressureStep, double tempStep) {
    operation = new PTphaseEnvelopeNew3(system, minPressure, maxPressure, minTemp, maxTemp, pressureStep, tempStep);
    operation.run();
  }

  /**
   * Calculates a PT phase envelope with quality lines. Quality lines are curves of constant molar vapor fraction inside
   * the two-phase region. At each point on a quality line, the corresponding volume fraction and mass fraction are also
   * computed.
   *
   * @param betaValues array of molar vapor fractions to trace (between 0 and 1 exclusive), e.g. {0.1, 0.25, 0.5, 0.75,
   * 0.9}
   */
  public void calcPTphaseEnvelopeWithQualityLines(double[] betaValues) {
    PTPhaseEnvelopeMichelsen envOp = new PTPhaseEnvelopeMichelsen(system, fileName, (1.0 - 1e-10), 1.0, false);
    envOp.run();
    envOp.calcQualityLines(betaValues);
    operation = envOp;
  }

  /**
   * Calculates a PT phase envelope with quality lines.
   *
   * @param bubfirst if true, trace bubble point curve first; otherwise trace dew point first
   * @param betaValues array of molar vapor fractions to trace (between 0 and 1 exclusive)
   */
  public void calcPTphaseEnvelopeWithQualityLines(boolean bubfirst, double[] betaValues) {
    double phasefraction = 1.0 - 1e-10;
    if (bubfirst) {
      phasefraction = 1.0e-10;
    }
    PTPhaseEnvelopeMichelsen envOp = new PTPhaseEnvelopeMichelsen(system, fileName, phasefraction, 1.0, bubfirst);
    envOp.run();
    envOp.calcQualityLines(betaValues);
    operation = envOp;
  }

  /**
   * Calculates a PT phase envelope and performs stability analysis along the envelope to detect three-phase (VLLE)
   * regions. At sampled points on the traced boundary, a multi-phase TP flash checks if the equilibrium produces more
   * than two phases.
   *
   * <p>
   * Results are accessible via {@code get("threePhaseT")} and {@code get("threePhaseP")} which return the temperatures
   * and pressures of points where 3+ phases were detected. An empty array means no three-phase regions were found along
   * the envelope.
   * </p>
   *
   * <p>
   * Reference: Cismondi &amp; Michelsen, "Global calculation of phase equilibrium", Fluid Phase Equilibria, 259,
   * 228-234 (2007).
   * </p>
   */
  public void calcPTphaseEnvelopeWithStabilityAnalysis() {
    PTPhaseEnvelopeMichelsen envOp = new PTPhaseEnvelopeMichelsen(system, fileName, (1.0 - 1e-10), 1.0, false);
    envOp.run();
    envOp.checkStabilityAlongEnvelope();
    operation = envOp;
  }

  /**
   * OLGApropTable.
   *
   * @param minTemp a double
   * @param maxTemp a double
   * @param temperatureSteps a int
   * @param minPres a double
   * @param maxPres a double
   * @param pressureSteps a int
   * @param filename a {@link java.lang.String} object
   * @param TABtype a int
   */
  public void OLGApropTable(double minTemp, double maxTemp, int temperatureSteps, double minPres, double maxPres,
      int pressureSteps, String filename, int TABtype) {
    if (TABtype == 0) {
      operation = new OLGApropertyTableGeneratorWaterKeywordFormat(system);

      ((OLGApropertyTableGeneratorWaterKeywordFormat) operation).setPressureRange(minPres, maxPres, pressureSteps);
      ((OLGApropertyTableGeneratorWaterKeywordFormat) operation).setTemperatureRange(minTemp, maxTemp,
          temperatureSteps);
      ((OLGApropertyTableGeneratorWaterKeywordFormat) operation).run();
      ((OLGApropertyTableGeneratorWaterKeywordFormat) operation).writeOLGAinpFile(filename);
    } else {
      operation = new OLGApropertyTableGeneratorWaterStudents(system);
      ((OLGApropertyTableGeneratorWaterStudents) operation).setFileName(filename);
      ((OLGApropertyTableGeneratorWaterStudents) operation).setPressureRange(minPres, maxPres, pressureSteps);
      ((OLGApropertyTableGeneratorWaterStudents) operation).setTemperatureRange(minTemp, maxTemp, temperatureSteps);
      getOperation().run();
      ((OLGApropertyTableGeneratorWaterStudents) operation).writeOLGAinpFile(filename);
    }
  }

  /**
   * OLGApropTablePH.
   *
   * @param minEnthalpy a double
   * @param maxEnthalpy a double
   * @param enthalpySteps a int
   * @param minPres a double
   * @param maxPres a double
   * @param pressureSteps a int
   * @param filename a {@link java.lang.String} object
   * @param TABtype a int
   */
  public void OLGApropTablePH(double minEnthalpy, double maxEnthalpy, int enthalpySteps, double minPres, double maxPres,
      int pressureSteps, String filename, int TABtype) {
    operation = new OLGApropertyTableGeneratorWaterStudentsPH(system);
    ((OLGApropertyTableGeneratorWaterStudentsPH) operation).setFileName(filename);
    ((OLGApropertyTableGeneratorWaterStudentsPH) operation).setPressureRange(minPres, maxPres, pressureSteps);
    ((OLGApropertyTableGeneratorWaterStudentsPH) operation).setEnthalpyRange(minEnthalpy, maxEnthalpy, enthalpySteps);
    getOperation().run();
  }

  /**
   * calcPloadingCurve.
   */
  public void calcPloadingCurve() {
    operation = new PloadingCurve2(system);
    // thisThread = new Thread(operation);
    // thisThread.start();
    getOperation().run();
  }

  /**
   * calcHPTphaseEnvelope.
   */
  public void calcHPTphaseEnvelope() {
    operation = new HPTphaseEnvelope(system);
    // thisThread = new Thread(getOperation());
    // thisThread.start();
    operation.run();
  }

  /**
   * printToFile.
   *
   * @param name a {@link java.lang.String} object
   */
  public void printToFile(String name) {
    getOperation().printToFile(name);
  }

  // public double[] get(String name){
  // return operation.get(name);
  // }
  /**
   * getData.
   *
   * @return an array of type double
   */
  public double[][] getData() {
    return getOperation().getPoints(0);
  }

  /**
   * getDataPoints.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[][] getDataPoints() {
    String[][] str = new String[getOperation().getPoints(0).length][getOperation().getPoints(0)[0].length];
    for (int i = 0; i < getOperation().getPoints(0).length; i++) {
      for (int j = 0; j < getOperation().getPoints(0)[0].length; j++) {
        str[i][j] = Double.toString(getOperation().getPoints(0)[i][j]);
      }
    }
    return str;
  }

  /**
   * Getter for the field <code>resultTable</code>.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[][] getResultTable() {
    return resultTable;
  }

  /**
   * dewPointTemperatureCondensationRate.
   *
   * @return a double
   */
  public double dewPointTemperatureCondensationRate() {
    double dT = 1.1;
    try {
      dewPointTemperatureFlash();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    system.setTemperature(system.getTemperature() - dT);
    TPflashForModel();
    double condensationRate = system.getPhase(1).getMass() / (system.getVolume() * 1.0e-5);
    try {
      dewPointTemperatureFlash();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    return condensationRate / dT;
  }

  /**
   * displayResult.
   */
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    try {
      getThermoOperationThread().join();
    } catch (Exception ex) {
      logger.error("Thread did not finish", ex);
    }
    getOperation().displayResult();
  }

  /**
   * Setter for the field <code>resultTable</code>.
   *
   * @param resultTable an array of {@link java.lang.String} objects
   */
  public void setResultTable(String[][] resultTable) {
    this.resultTable = resultTable;
  }

  /**
   * display.
   */
  @ExcludeFromJacocoGeneratedReport
  public void display() {
    if (resultTable == null) {
      return;
    }

    JFrame dialog = new JFrame("System-Report");
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new BorderLayout());

    String[] names = new String[resultTable[0].length]; // {"", "", ""};
    for (int i = 0; i < names.length; i++) {
      names[i] = "";
    }
    JTable Jtab = new JTable(resultTable, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.pack();
    dialog.setVisible(true);
  }

  /**
   * get.
   *
   * @param name a {@link java.lang.String} object
   * @return an array of type double
   */
  public double[] get(String name) {
    return getOperation().get(name);
  }

  /**
   * Returns the named result array, or the supplied default if the key is not found or the result is {@code null}.
   * Convenience for Python/JPype consumers where {@code ops.get("dewT", emptyArray)} mirrors the Python dict
   * {@code .get(key, default)} idiom.
   *
   * @param name the result key (e.g. "dewT", "bubP")
   * @param defaultValue the array to return when the key is absent or maps to {@code null}
   * @return the result array, or {@code defaultValue} if not found
   */
  public double[] get(String name, double[] defaultValue) {
    return getOperation().get(name, defaultValue);
  }

  /**
   * Return the PT phase envelope as a list of contiguous branch segments.
   *
   * <p>
   * Preferred over the flat {@code get("dewT")} / {@code get("bubT")} arrays for plotting and machine-readable export.
   * Each segment is a polyline with a uniform phase type (DEW or BUBBLE) and contains no NaN. Available after a
   * successful call to any {@code calcPTphaseEnvelope(...)} overload that uses the Michelsen tracer.
   * </p>
   *
   * @return unmodifiable list of envelope segments, or an empty list if the last-run operation does not produce segment
   * data (e.g. legacy envelope implementations)
   */
  public java.util.List<neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.EnvelopeSegment> getEnvelopeSegments() {
    OperationInterface op = getOperation();
    if (op instanceof neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTPhaseEnvelopeMichelsen) {
      return ((neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.PTPhaseEnvelopeMichelsen) op)
          .getSegments();
    }
    return java.util.Collections.emptyList();
  }

  /**
   * Getter for the field <code>operation</code>.
   *
   * @return the operation
   */
  public OperationInterface getOperation() {
    return operation;
  }

  /**
   * isRunAsThread.
   *
   * @return the runAsThread
   */
  public boolean isRunAsThread() {
    return runAsThread;
  }

  /**
   * Setter for the field <code>runAsThread</code>.
   *
   * @param runAsThread the runAsThread to set
   */
  public void setRunAsThread(boolean runAsThread) {
    this.runAsThread = runAsThread;
  }

  /**
   * Getter for the field <code>thermoOperationThread</code>.
   *
   * @return the thermoOperationThread
   */
  public Thread getThermoOperationThread() {
    return thermoOperationThread;
  }

  /**
   * Setter for the field <code>thermoOperationThread</code>.
   *
   * @param thermoOperationThread the thermoOperationThread to set
   */
  public void setThermoOperationThread(Thread thermoOperationThread) {
    this.thermoOperationThread = thermoOperationThread;
  }

  /**
   * addData.
   *
   * @param name a {@link java.lang.String} object
   * @param data an array of type double
   */
  public void addData(String name, double[][] data) {
    operation.addData(name, data);
  }

  /**
   * calcIonComposition.
   *
   * @param phaseNumber a int
   */
  public void calcIonComposition(int phaseNumber) {
    operation = new CalcIonicComposition(system, phaseNumber);
    getOperation().run();
    resultTable = getOperation().getResultTable();
  }

  /**
   * Wrapper for flash calculations.
   *
   * @param flashType Type of flash.
   * @param spec1 Value of spec1
   * @param spec2 Value of spec2
   * @param unitSpec1 Unit of spec1
   * @param unitSpec2 Unit of spec2
   */
  public void flash(FlashType flashType, double spec1, double spec2, String unitSpec1, String unitSpec2) {
    switch (flashType) {
    case PT:
      system.setPressure(spec1, unitSpec1);
      system.setTemperature(spec2, unitSpec2);
      TPflashForModel();
      break;
    case TP:
      system.setTemperature(spec1, unitSpec1);
      system.setPressure(spec2, unitSpec2);
      TPflashForModel();
      break;
    case TV:
      system.setTemperature(spec1, unitSpec1);
      TVflash(spec2, unitSpec2);
      break;
    case PH:
      system.setPressure(spec1, unitSpec1);
      PHflash(spec2, unitSpec2);
      break;
    case TS:
      system.setTemperature(spec1, unitSpec1);
      TSflash(spec2, unitSpec2);
      break;
    default:
      break;
    }
  }

  /**
   * Perform flashes and return System properties per set of Spec1 and Spec2. Possible to specify fractions for each
   * value of Spec1.
   *
   * @param Spec1 Flash pressure in bar absolute.
   * @param Spec2 Flash specification. Depends on FlashMode. Temperature in Kelvin, entalphy in J/mol or entropy in
   * J/molK.
   * @param FlashMode 1 - PT 2 - PH 3 - PS
   * @param components Not yet in use.
   * @param onlineFractions Specify fractions per sample instance or null to use static composition specified in system.
   * @return Object CalculationResult object
   */
  public CalculationResult propertyFlash(List<Double> Spec1, List<Double> Spec2, int FlashMode, List<String> components,
      List<List<Double>> onlineFractions) {
    FlashType flashType;
    if (FlashMode == 1) {
      flashType = FlashType.PT;
    } else if (FlashMode == 2) {
      flashType = FlashType.PH;
    } else if (FlashMode == 3) {
      flashType = FlashType.PS;
    } else {
      flashType = null;
    }

    Double[][] fluidProperties = new Double[Spec1.size()][SystemProperties.nCols];
    String[] calculationError = new String[Spec1.size()];

    Double[] sum = new Double[Spec1.size()];
    String[] systemComponents = this.system.getComponentNames();
    if (components != null) {
      for (String inputCompName : components) {
        if (!this.system.hasComponent(inputCompName)) {
          for (int t = 0; t < Spec1.size(); t++) {
            calculationError[t] = "Input component list does not match fluid component list.";
          }
        }
      }
    } else {
      components = Arrays.asList(systemComponents);
    }

    // Verify that sum of fractions equals 1/100, i.e., assume percentages
    boolean hasOnlineFractions = onlineFractions != null;

    if (hasOnlineFractions) {
      double range = 5;
      for (int t = 0; t < sum.length; t++) {
        sum[t] = 0.0;
        for (int comp = 0; comp < onlineFractions.size(); comp++) {
          sum[t] = sum[t] + onlineFractions.get(comp).get(t).doubleValue();
        }
        if (!((sum[t] >= 1 - range / 100 && sum[t] <= 1 + range / 100)
            || (sum[t] >= 100 - range && sum[t] <= 100 + range))) {
          calculationError[t] = "Sum of fractions must be approximately 1 or 100, currently (" + String.valueOf(sum[t])
              + ")";
        }
      }

      if (this.system.getTotalNumberOfMoles() == 0) {
        this.system.setTotalNumberOfMoles(1);
      }
    } else {
      /*
       * // New attempt:
       *
       * // Have to init here to get correct MoleFractionsSum() this.system.init(0);
       *
       * // Annoying that MoleFractionsSum is not normalized. sum[0] = this.system.getMoleFractionsSum();
       */

      double[] fraction = this.system.getMolarComposition();
      sum[0] = 0.0;
      for (int comp = 0; comp < fraction.length; comp++) {
        sum[0] = sum[0] + fraction[comp];
      }

      double range = 1e-8;
      if (!((sum[0] >= 1 - range && sum[0] <= 1 + range) || (sum[0] >= 100 - range && sum[0] <= 100 + range))) {
        for (int t = 0; t < Spec1.size(); t++) {
          calculationError[t] = "Sum of fractions must be approximately to 1 or 100, currently ("
              + String.valueOf(sum[0]) + ")";
          if (sum[0] == 0.0) {
            calculationError[t] = calculationError[t] + ". Have you called init(0)?";
          }
        }
      }
    }

    for (int t = 0; t < Spec1.size(); t++) {
      try {
        if (flashType == null) {
          throw new RuntimeException(new neqsim.util.exception.InvalidInputException("ThermodynamicOperations",
              "propertyFlash", "FlashMode", "must be 1, 2 or 3"));
        }

        Double Sp1 = Spec1.get(t);
        Double Sp2 = Spec2.get(t);

        if (Sp1 == null || Sp2 == null || Double.isNaN(Sp1) || Double.isNaN(Sp2)) {
          calculationError[t] = "Sp1 or Sp2 is NaN";
          logger.info("Sp1 or Sp2 is NULL for datapoint {}", t);
          continue;
        }

        // Skip if sum is not similar to 100%
        if (calculationError[t] != null) {
          logger.info("{}", calculationError[t]);
          continue;
        }

        if (hasOnlineFractions) {
          // Ensure that fraction is inserted for the correct component (in case of
          // mismatch of component input and fluid component list)
          double[] fraction = new double[this.system.getNumberOfComponents()];
          // For all components defined in system
          for (int compIndex = 0; compIndex < fraction.length; compIndex++) {
            // Loop all input component names / fractions
            for (int index = 0; index < components.size(); index++) {
              if (systemComponents[compIndex]
                  .equals(ComponentInterface.getComponentNameFromAlias(components.get(index)))) {
                fraction[compIndex] = onlineFractions.get(index).get(t).doubleValue();
                break;
              }
            }
          }

          this.system.setMolarComposition(fraction);
          this.system.init(0);
        }

        this.system.setPressure(Sp1);
        switch (flashType) {
        case PT:
          this.system.setTemperature(Sp2);
          this.TPflashForModel();
          break;
        case PH:
          this.PHflash(Sp2, "J/mol");
          break;
        case PS:
          this.PSflash(Sp2, "J/molK");
          break;
        default:
          throw new RuntimeException(new neqsim.util.exception.InvalidInputException("ThermodynamicOperations",
              "propertyFlash", "FlashMode", "must be 1, 2 or 3"));
        }
        this.system.init(2);
        this.system.initPhysicalProperties();

        fluidProperties[t] = this.system.getProperties().getValues();
      } catch (Exception ex) {
        calculationError[t] = ex.getMessage();
        logger.warn(calculationError[t]);
      }
    }

    return new CalculationResult(fluidProperties, calculationError);
  }

  // ==================== ASPHALTENE STABILITY METHODS ====================

  /**
   * Calculates the asphaltene onset pressure at the current system temperature.
   *
   * <p>
   * The onset pressure is where asphaltenes begin to precipitate from the oil phase. This typically occurs during
   * pressure depletion near the bubble point.
   * </p>
   *
   * <p>
   * Example usage:
   * </p>
   *
   * <pre>
   * ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
   * double onsetP = ops.asphalteneOnsetPressure();
   * </pre>
   *
   * @return onset pressure in bara, or NaN if the sampled range contains no onset
   * @throws IllegalArgumentException if characterization or search bounds are invalid
   * @throws IllegalStateException if the start is precipitated, a flash fails, or the search is exhausted
   */
  public double asphalteneOnsetPressure() {
    AsphalteneOnsetPressureFlash flash = new AsphalteneOnsetPressureFlash(system, system.getPressure(), 1.0);
    flash.run();
    return flash.getOnsetPressure();
  }

  /**
   * Calculates the asphaltene onset pressure with specified pressure range.
   *
   * @param startPressure starting pressure for search (bara)
   * @param minPressure minimum pressure to search to (bara)
   * @return onset pressure in bara, or NaN if the sampled range contains no onset
   * @throws IllegalArgumentException if characterization or search bounds are invalid
   * @throws IllegalStateException if the start is precipitated, a flash fails, or the search is exhausted
   */
  public double asphalteneOnsetPressure(double startPressure, double minPressure) {
    AsphalteneOnsetPressureFlash flash = new AsphalteneOnsetPressureFlash(system, startPressure, minPressure);
    flash.run();
    return flash.getOnsetPressure();
  }

  /**
   * Calculates the asphaltene onset temperature at the current system pressure.
   *
   * @return onset temperature in Kelvin, or NaN if the sampled range contains no transition
   * @throws IllegalArgumentException if characterization or search bounds are invalid
   * @throws IllegalStateException if a flash fails or the search is exhausted
   */
  public double asphalteneOnsetTemperature() {
    AsphalteneOnsetTemperatureFlash flash = new AsphalteneOnsetTemperatureFlash(system);
    flash.run();
    return flash.getOnsetTemperature();
  }

  /**
   * Calculates the asphaltene onset temperature with specified temperature range.
   *
   * @param startTemperature starting temperature for search (K)
   * @param minTemperature minimum temperature to search to (K)
   * @param maxTemperature maximum temperature to search to (K)
   * @return onset temperature in Kelvin, or NaN if the sampled range contains no transition
   * @throws IllegalArgumentException if characterization or search bounds are invalid
   * @throws IllegalStateException if a flash fails or the search is exhausted
   */
  public double asphalteneOnsetTemperature(double startTemperature, double minTemperature, double maxTemperature) {
    AsphalteneOnsetTemperatureFlash flash = new AsphalteneOnsetTemperatureFlash(system, startTemperature,
        minTemperature, maxTemperature);
    flash.run();
    return flash.getOnsetTemperature();
  }

  /**
   * Definitions of flash types.
   */
  public static enum FlashType {
    TP, PT, PH, PS, TV, TS
  }
}
