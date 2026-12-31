package neqsim.process.equipment.distillation;

import java.util.List;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemThermo;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.TemperatureUnit;

/**
 * SimpleTray class.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class SimpleTray extends neqsim.process.equipment.mixer.Mixer implements TrayInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Relative enthalpy residual at which a tray enthalpy flash stops without a confirming evaluation. */
  private static final double TRAY_ENTHALPY_SINGLE_RESIDUAL_TOLERANCE = 1.0e-10;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(SimpleTray.class);

  double heatInput = 0.0;
  private double temperature = Double.NaN;

  /** Tray operating pressure in bara. Negative means use stream pressure. */
  protected double trayPressure = -1.0;

  /**
   * When {@code true}, the tray uses reactive flash (Modified RAND, simultaneous chemical + phase equilibrium) instead
   * of standard VLE flash. Set via {@link DistillationColumn#setReactive(boolean)}.
   */
  private boolean useReactiveFlash = false;

  /** Whether the column uses the standard PH iteration for its nonideal tray corrections. */
  private volatile boolean useStandardEnthalpyFlash;

  /**
   * When {@code true}, only thermodynamic properties (init level 2: enthalpy, K-values, densities needed for the
   * balances) are initialized after each tray flash and the expensive physical/transport properties (viscosity, thermal
   * conductivity, surface tension) are skipped. The sequential column solver sets this during iteration and calls
   * {@link #finalizeTrayProperties()} once on the converged state. Default {@code false} preserves standard
   * standalone-tray behavior.
   */
  private boolean skipPhysicalPropertiesDuringSolve = false;

  /** Cached gas out stream, invalidated when run() is called. */
  private transient StreamInterface cachedGasOutStream = null;
  /** Cached liquid out stream, invalidated when run() is called. */
  private transient StreamInterface cachedLiquidOutStream = null;
  /** Cached gas side-draw stream, invalidated when run() is called. */
  private transient StreamInterface cachedGasSideDrawStream = null;
  /** Cached liquid side-draw stream, invalidated when run() is called. */
  private transient StreamInterface cachedLiquidSideDrawStream = null;
  /** Cached liquid pumparound draw stream, invalidated when run() is called. */
  private transient StreamInterface cachedLiquidPumparoundDrawStream = null;
  /** Fraction of tray vapor outlet withdrawn as a side draw. */
  private double gasSideDrawFraction = 0.0;
  /** Fraction of tray liquid outlet withdrawn as a side draw. */
  private double liquidSideDrawFraction = 0.0;
  /** Fraction of tray liquid outlet withdrawn as a pumparound draw. */
  private double liquidPumparoundDrawFraction = 0.0;

  /**
   * Constructor for SimpleTray.
   *
   * @param name name of tray
   */
  public SimpleTray(String name) {
    super(name);
  }

  /**
   * Set the tray outlet temperature with unit conversion.
   *
   * @param outTemperature outlet temperature
   * @param unit temperature unit, for example {@code "K"}, {@code "C"}, {@code "F"}, or {@code "R"}
   * @throws IllegalArgumentException if the temperature unit is unsupported
   */
  public void setOutletTemperature(double outTemperature, String unit) {
    setOutletTemperature(new TemperatureUnit(outTemperature, unit).getValue("K"));
  }

  /**
   * Set the tray outlet temperature with unit conversion.
   *
   * @param outTemperature outlet temperature
   * @param unit temperature unit, for example {@code "K"}, {@code "C"}, {@code "F"}, or {@code "R"}
   * @throws IllegalArgumentException if the temperature unit is unsupported
   * @deprecated use {@link #setOutletTemperature(double, String)} instead
   */
  @Deprecated
  public void setOutTemperature(double outTemperature, String unit) {
    setOutletTemperature(outTemperature, unit);
  }

  /**
   * init.
   */
  public void init() {
    int pp = 0;
    if (streams.size() == 3) {
      pp = 1;
    }
    for (int k = pp; k < streams.size(); k++) {
      (streams.get(k).getThermoSystem()).setTemperature(temperature);
    }
  }

  /**
   * Replace all tray inlet streams with the supplied external streams.
   *
   * @param externalStreams external feed streams to keep on the tray
   */
  void resetInputStreams(List<StreamInterface> externalStreams) {
    while (getNumberOfInputStreams() > 0) {
      removeInputStream(getNumberOfInputStreams() - 1);
    }
    for (StreamInterface externalStream : externalStreams) {
      addStream(externalStream);
    }
    invalidateOutStreamCache();
  }

  /** {@inheritDoc} */
  @Override
  public void setHeatInput(double heatinp) {
    this.heatInput = heatinp;
    invalidateOutStreamCache();
  }

  /**
   * Sum material inlet enthalpy rates, excluding heat input and energy-stream duty.
   *
   * <p>
   * Absent-phase templates carry no energy. Use the same zero-flow handling as published outlets so initializing an
   * empty phase cannot contaminate a terminal duty. Invalid flowing states remain non-finite.
   * </p>
   *
   * @return material inlet enthalpy rate in W
   */
  public double calcMixStreamEnthalpy0() {
    double enthalpy = 0;

    for (int k = 0; k < streams.size(); k++) {
      enthalpy += getMaterialStreamEnthalpy(streams.get(k));
    }
    return enthalpy;
  }

  /**
   * Sum the enthalpy rates of the published material outlets, including side and pumparound draws.
   *
   * <p>
   * A simultaneous solver can publish phase flows independently of the mixed-stream flash. Energy balances must use
   * those same phase streams. Non-finite flowing states remain non-finite so residual gates cannot hide them.
   * </p>
   *
   * @return total material outlet enthalpy rate in W
   */
  double getMaterialOutletEnthalpy() {
    double enthalpy = getMaterialStreamEnthalpy(getGasOutStream()) + getMaterialStreamEnthalpy(getLiquidOutStream());
    if (gasSideDrawFraction > 0.0) {
      enthalpy += getMaterialStreamEnthalpy(getGasSideDrawStream());
    }
    if (liquidSideDrawFraction > 0.0) {
      enthalpy += getMaterialStreamEnthalpy(getLiquidSideDrawStream());
    }
    if (liquidPumparoundDrawFraction > 0.0) {
      enthalpy += getMaterialStreamEnthalpy(getLiquidPumparoundDrawStream());
    }
    return enthalpy;
  }

  /**
   * Read a material stream's energy contribution without counting zero-flow phase templates.
   *
   * @param stream material stream
   * @return enthalpy rate in W, or a non-finite value for an invalid flowing state
   */
  static double getMaterialStreamEnthalpy(StreamInterface stream) {
    double flow = stream.getFlowRate("kg/hr");
    if (!Double.isFinite(flow)) {
      return Double.NaN;
    }
    if (Math.abs(flow) <= 1.0e-12) {
      return 0.0;
    }
    stream.getThermoSystem().init(2);
    return stream.getThermoSystem().getEnthalpy();
  }

  /**
   * Return the heat input used to form the tray PH flash specification.
   *
   * @return heat input in W, including any connected energy specification
   */
  double getSpecifiedHeatInput() {
    return isSetEnergyStream() ? heatInput - energyStream.getDuty() : heatInput;
  }

  /** {@inheritDoc} */
  @Override
  public double calcMixStreamEnthalpy() {
    double enthalpy = getSpecifiedHeatInput();

    for (int k = 0; k < streams.size(); k++) {
      if (streams.get(k).getFlowRate("kg/hr") > getMinimumFlow()) {
        // init(2) is sufficient for getEnthalpy(); composition derivatives from init(3)
        // are not read here, so skipping them removes dead work from the solver hot loop.
        streams.get(k).getThermoSystem().init(2);
        enthalpy += streams.get(k).getThermoSystem().getEnthalpy();
      }
      // System.out.println("total enthalpy k : " + ( ((Stream)
      // streams.get(k)).getThermoSystem()).getEnthalpy());
    }
    // System.out.println("total enthalpy of streams: " + enthalpy);
    return enthalpy;
  }

  /**
   * run2.
   */
  public void run2() {
    invalidateOutStreamCache();
    super.run();
    temperature = mixedStream.getTemperature();
  }

  /**
   * TPflash.
   */
  public void TPflash() {
  }

  /**
   * Enable or disable reactive flash on this tray.
   *
   * @param useReactiveFlash {@code true} to use reactive (chemical + phase) equilibrium
   */
  public void setUseReactiveFlash(boolean useReactiveFlash) {
    this.useReactiveFlash = useReactiveFlash;
    invalidateOutStreamCache();
  }

  /**
   * Check whether this tray uses reactive flash.
   *
   * @return {@code true} if reactive flash is enabled
   */
  public boolean isUseReactiveFlash() {
    return useReactiveFlash;
  }

  /**
   * Selects the standard PH iteration for a column with nonideal Murphree stages.
   *
   * @param useStandard true to use the standard PH iteration
   */
  void setUseStandardEnthalpyFlash(boolean useStandard) {
    useStandardEnthalpyFlash = useStandard;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    invalidateOutStreamCache();
    // double flowRate = ((Stream)
    // streams.get(0)).getThermoSystem().getFlowRate("kg/hr");
    // ((Stream) streams.get(0)).getThermoSystem().display();
    boolean changeTo2Phase = false;
    if (streams.isEmpty()) {
      throw new IllegalStateException("Tray " + getName() + " has no inlet streams");
    }
    SystemInterface thermoSystem2 = streams.get(0).getThermoSystem().clone();
    if (thermoSystem2.getForcedSinglePhaseType() != null) {
      // A tray needs vapour and liquid, so a feed that is held as one phase may split here.
      thermoSystem2.setForcePhaseTypes(false);
    }
    if (thermoSystem2.doMultiPhaseCheck()) {
      changeTo2Phase = true;
      thermoSystem2.setMultiPhaseCheck(false);
    }
    // System.out.println("total number of moles " +
    // thermoSystem2.getTotalNumberOfMoles());
    if (trayPressure > 0) {
      thermoSystem2.setPressure(trayPressure);
    }
    mixedStream.setThermoSystem(thermoSystem2);
    // thermoSystem2.display();

    double enthalpy = 0.0;
    ThermodynamicOperations testOps = new ThermodynamicOperations(thermoSystem2);
    if (streams.size() > 0) {
      mixedStream.getThermoSystem().setNumberOfPhases(2);
      mixedStream.getThermoSystem().init(0);

      mixStream();
      if (trayPressure > 0) {
        mixedStream.setPressure(trayPressure, "bara");
      }
      enthalpy = calcMixStreamEnthalpy();
      // System.out.println("temp guess " + guessTemperature());
      if (!isSetOutTemperature()) {
        // Start the enthalpy flash from the tray's latest temperature instead of the
        // temperature inherited from the template inlet stream. The PH solution does not depend
        // on the starting point, but the previous tray state is far closer to it than an inlet
        // from a neighbouring stage, which removes several inner TP flashes per tray evaluation.
        if (!Double.isNaN(temperature) && !Double.isInfinite(temperature) && temperature > 0.0) {
          mixedStream.getThermoSystem().setTemperature(temperature);
        }
      } else {
        mixedStream.setTemperature(getOutTemperature(), "K");
      }
      // System.out.println("filan temp " + mixedStream.getTemperature());
    }
    if (isSetOutTemperature()) {
      if (!Double.isNaN(getOutTemperature())) {
        mixedStream.getThermoSystem().setTemperature(getOutTemperature());
      }
      if (useReactiveFlash) {
        testOps.reactiveTPflash();
      } else {
        testOps.TPflash();
      }
      initTrayProperties();
    } else {
      try {
        double enthalpyTolerance = useStandardEnthalpyFlash ? 0.0 : TRAY_ENTHALPY_SINGLE_RESIDUAL_TOLERANCE;
        if (useReactiveFlash) {
          testOps.reactivePHflash(enthalpy, 0, enthalpyTolerance);
        } else {
          // The column repeats this flash every sweep, so one residual two orders of magnitude
          // below the nominal tolerance is accepted without a confirming equilibrium flash.
          testOps.PHflash(enthalpy, 0, enthalpyTolerance);
        }
        initTrayProperties();
      } catch (Exception ex) {
        try {
          if (!Double.isNaN(getOutTemperature())) {
            mixedStream.getThermoSystem().setTemperature(getOutTemperature());
          }
          if (useReactiveFlash) {
            testOps.reactiveTPflash();
          } else {
            testOps.TPflash();
          }
          initTrayProperties();
        } catch (Exception ex2) {
          logger.warn("TPflash failed in SimpleTray: " + getName(), ex2);
        }
      }
    }

    if (Double.isNaN(mixedStream.getTemperature())) {
      if (!Double.isNaN(getOutTemperature())) {
        mixedStream.setTemperature(getOutTemperature());
      }
    }

    setTemperature(mixedStream.getTemperature());
    mixedStream.setCalculationIdentifier(id);
    setCalculationIdentifier(id);

    if (mixedStream.getFluid().getNumberOfPhases() >= 3) {
      logger.warn("error...." + mixedStream.getFluid().getNumberOfPhases() + " phases on tray");
    }

    if (changeTo2Phase) {
      thermoSystem2.setMultiPhaseCheck(true);
    }
  }

  /**
   * Enable or disable skipping of physical/transport property initialization after each tray flash. Used by the
   * sequential column solver to avoid computing viscosity/thermal-conductivity/surface-tension on every inner
   * iteration; call {@link #finalizeTrayProperties()} once on the converged state to restore full properties.
   *
   * @param skip {@code true} to skip physical-property initialization during the solve
   */
  public void setSkipPhysicalPropertiesDuringSolve(boolean skip) {
    this.skipPhysicalPropertiesDuringSolve = skip;
  }

  /**
   * Whether physical-property initialization is currently skipped after each tray flash.
   *
   * @return {@code true} if physical properties are skipped during the solve
   */
  public boolean isSkipPhysicalPropertiesDuringSolve() {
    return skipPhysicalPropertiesDuringSolve;
  }

  /**
   * Initialize tray outlet properties after a flash. Computes full properties (thermodynamic + physical) unless
   * {@link #skipPhysicalPropertiesDuringSolve} is set, in which case only thermodynamic properties (init level 2, which
   * the mass/energy balances rely on) are computed.
   */
  private void initTrayProperties() {
    if (skipPhysicalPropertiesDuringSolve) {
      mixedStream.getThermoSystem().init(2);
    } else {
      mixedStream.getThermoSystem().initProperties();
    }
  }

  /**
   * Finalize full physical/transport properties on the converged tray state and re-enable them for subsequent
   * standalone runs. Called by the sequential column solver after convergence when physical-property initialization was
   * skipped during iteration, so that product streams cloned from this tray carry complete properties.
   */
  public void finalizeTrayProperties() {
    this.skipPhysicalPropertiesDuringSolve = false;
    if (mixedStream != null && mixedStream.getThermoSystem() != null) {
      mixedStream.getThermoSystem().initProperties();
      invalidateOutStreamCache();
    }
  }

  /**
   * Invalidate the cached gas and liquid output streams. Call this after modifying the tray's thermo system
   * compositions externally (e.g. Murphree efficiency correction).
   */
  public void invalidateOutStreamCache() {
    cachedGasOutStream = null;
    cachedLiquidOutStream = null;
    cachedGasSideDrawStream = null;
    cachedLiquidSideDrawStream = null;
    cachedLiquidPumparoundDrawStream = null;
  }

  /**
   * Set a pre-built gas out stream (e.g. Murphree-corrected) to be returned by {@link #getGasOutStream()} instead of
   * the equilibrium result.
   *
   * @param stream the corrected gas stream
   */
  public void setCachedGasOutStream(StreamInterface stream) {
    this.cachedGasOutStream = stream;
  }

  /**
   * Set a pre-built liquid out stream (e.g. Murphree-corrected) to be returned by {@link #getLiquidOutStream()} instead
   * of the equilibrium result.
   *
   * @param stream the corrected liquid stream
   */
  public void setCachedLiquidOutStream(StreamInterface stream) {
    this.cachedLiquidOutStream = stream;
  }

  /**
   * Set a pre-built gas side-draw stream to be returned by {@link #getGasSideDrawStream()}.
   *
   * @param stream the side-draw gas stream
   */
  void setCachedGasSideDrawStream(StreamInterface stream) {
    this.cachedGasSideDrawStream = stream;
  }

  /**
   * Set a pre-built liquid side-draw stream to be returned by {@link #getLiquidSideDrawStream()}.
   *
   * @param stream the side-draw liquid stream
   */
  void setCachedLiquidSideDrawStream(StreamInterface stream) {
    this.cachedLiquidSideDrawStream = stream;
  }

  /**
   * Set a pumparound draw materialized from a simultaneous solver state.
   *
   * @param stream accepted liquid draw stream
   */
  void setCachedLiquidPumparoundDrawStream(StreamInterface stream) {
    this.cachedLiquidPumparoundDrawStream = stream;
  }

  /**
   * getGasOutStream.
   *
   * @return a {@link neqsim.process.equipment.stream.Stream} object
   */
  public StreamInterface getGasOutStream() {
    if (cachedGasOutStream == null) {
      cachedGasOutStream = createPhaseOutStream("gas", 1.0 - gasSideDrawFraction);
    }
    return cachedGasOutStream;
  }

  /**
   * getLiquidOutStream.
   *
   * @return a {@link neqsim.process.equipment.stream.Stream} object
   */
  public StreamInterface getLiquidOutStream() {
    if (cachedLiquidOutStream == null) {
      cachedLiquidOutStream = createLiquidOutStream(1.0 - liquidSideDrawFraction - liquidPumparoundDrawFraction);
    }
    return cachedLiquidOutStream;
  }

  /**
   * Get the gas side-draw stream withdrawn from this tray.
   *
   * @return gas side-draw stream, or a zero-flow stream when no gas side draw is configured
   */
  public StreamInterface getGasSideDrawStream() {
    if (cachedGasSideDrawStream == null) {
      cachedGasSideDrawStream = createPhaseOutStream("gas", gasSideDrawFraction);
    }
    return cachedGasSideDrawStream;
  }

  /**
   * Get the liquid side-draw stream withdrawn from this tray.
   *
   * @return liquid side-draw stream, or a zero-flow stream when no liquid side draw is configured
   */
  public StreamInterface getLiquidSideDrawStream() {
    if (cachedLiquidSideDrawStream == null) {
      cachedLiquidSideDrawStream = createLiquidOutStream(liquidSideDrawFraction);
    }
    return cachedLiquidSideDrawStream;
  }

  /**
   * Get the liquid pumparound draw stream withdrawn from this tray.
   *
   * @return liquid pumparound draw stream, or a zero-flow stream when no draw is configured
   */
  public StreamInterface getLiquidPumparoundDrawStream() {
    if (cachedLiquidPumparoundDrawStream == null) {
      cachedLiquidPumparoundDrawStream = createLiquidOutStream(liquidPumparoundDrawFraction);
    }
    return cachedLiquidPumparoundDrawStream;
  }

  /**
   * Set the fraction of tray vapor withdrawn as a side draw.
   *
   * @param fraction fraction from zero to one
   * @throws IllegalArgumentException if the fraction is not finite or outside zero to one
   */
  public void setGasSideDrawFraction(double fraction) {
    validateSideDrawFraction(fraction);
    gasSideDrawFraction = fraction;
    invalidateOutStreamCache();
  }

  /**
   * Set the fraction of tray liquid withdrawn as a side draw.
   *
   * @param fraction fraction from zero to one
   * @throws IllegalArgumentException if the fraction is not finite or outside zero to one
   */
  public void setLiquidSideDrawFraction(double fraction) {
    validateSideDrawFraction(fraction);
    validateLiquidSplitFractions(fraction, liquidPumparoundDrawFraction);
    liquidSideDrawFraction = fraction;
    invalidateOutStreamCache();
  }

  /**
   * Set the fraction of tray liquid withdrawn for a pumparound return.
   *
   * @param fraction fraction from zero to one
   * @throws IllegalArgumentException if the fraction is not finite, outside zero to one, or the total liquid withdrawal
   * fraction exceeds one
   */
  public void setLiquidPumparoundDrawFraction(double fraction) {
    validateSideDrawFraction(fraction);
    validateLiquidSplitFractions(liquidSideDrawFraction, fraction);
    liquidPumparoundDrawFraction = fraction;
    invalidateOutStreamCache();
  }

  /**
   * Get the configured gas side-draw fraction.
   *
   * @return gas side-draw fraction
   */
  public double getGasSideDrawFraction() {
    return gasSideDrawFraction;
  }

  /**
   * Get the configured liquid side-draw fraction.
   *
   * @return liquid side-draw fraction
   */
  public double getLiquidSideDrawFraction() {
    return liquidSideDrawFraction;
  }

  /**
   * Get the configured liquid pumparound draw fraction.
   *
   * @return liquid pumparound draw fraction
   */
  public double getLiquidPumparoundDrawFraction() {
    return liquidPumparoundDrawFraction;
  }

  /**
   * Create the tray gas outlet from the requested phase type and normalize its inventory.
   *
   * @param phaseTypeName phase type name to prefer
   * @param outletFraction fraction of the selected phase inventory to route to the outlet
   * @return stream containing the selected normalized phase
   */
  private StreamInterface createPhaseOutStream(String phaseTypeName, double outletFraction) {
    SystemInterface traySystem = mixedStream.getThermoSystem();
    int phaseIndex = findPhaseIndex(phaseTypeName);
    if (phaseIndex < 0) {
      return createZeroOutStream(traySystem);
    }
    SystemInterface phaseSystem = createPhaseSystemSafely(traySystem, phaseIndex);
    if (phaseSystem == null) {
      return createZeroOutStream(traySystem);
    }
    scalePhaseSystemByFraction(phaseSystem, outletFraction);
    return new Stream("", phaseSystem);
  }

  /**
   * Create the tray liquid outlet from the liquid or oil phase and normalize its inventory.
   *
   * @param outletFraction fraction of the selected liquid inventory to route to the outlet
   * @return stream containing the selected normalized liquid phase
   */
  private StreamInterface createLiquidOutStream(double outletFraction) {
    SystemInterface traySystem = mixedStream.getThermoSystem();
    int phaseIndex = findLiquidPhaseIndex();
    if (phaseIndex < 0) {
      return createZeroOutStream(traySystem);
    }
    SystemInterface phaseSystem = createPhaseSystemSafely(traySystem, phaseIndex);
    if (phaseSystem == null) {
      return createZeroOutStream(traySystem);
    }
    scalePhaseSystemByFraction(phaseSystem, outletFraction);
    return new Stream("", phaseSystem);
  }

  /**
   * Validate a side-draw fraction.
   *
   * @param fraction fraction to validate
   * @throws IllegalArgumentException if the fraction is not finite or outside zero to one
   */
  private void validateSideDrawFraction(double fraction) {
    if (!Double.isFinite(fraction) || fraction < 0.0 || fraction > 1.0) {
      throw new IllegalArgumentException("Side draw fraction must be between 0 and 1");
    }
  }

  /**
   * Validate that liquid product and pumparound withdrawals leave non-negative tray traffic.
   *
   * @param productFraction liquid product side-draw fraction
   * @param pumparoundFraction liquid pumparound draw fraction
   * @throws IllegalArgumentException if total liquid withdrawal exceeds one
   */
  private void validateLiquidSplitFractions(double productFraction, double pumparoundFraction) {
    if (productFraction + pumparoundFraction > 1.0 + 1.0e-12) {
      throw new IllegalArgumentException("Total liquid side draw and pumparound fractions cannot exceed 1");
    }
  }

  /**
   * Scale a phase outlet system by a split fraction.
   *
   * @param phaseSystem phase outlet system to scale
   * @param outletFraction fraction of phase flow to keep in the stream
   */
  private void scalePhaseSystemByFraction(SystemInterface phaseSystem, double outletFraction) {
    double clampedFraction = Math.max(0.0, Math.min(1.0, outletFraction));
    scalePhaseSystemToNormalizedMoles(phaseSystem, phaseSystem.getTotalNumberOfMoles() * clampedFraction);
  }

  /**
   * Create a zero-flow outlet stream when the requested phase is absent on the tray.
   *
   * @param traySystem tray thermodynamic system used as a composition template
   * @return stream with zero total moles and zero flow
   */
  private StreamInterface createZeroOutStream(SystemInterface traySystem) {
    SystemInterface zeroSystem = traySystem.clone();
    zeroSystem.setNumberOfPhases(1);
    scalePhaseSystemToNormalizedMoles(zeroSystem, 0.0);
    return new Stream("", zeroSystem);
  }

  /**
   * Create a phase system without allowing invalid phase roots to escape the tray solve.
   *
   * @param traySystem tray thermodynamic system
   * @param phaseIndex phase index to extract
   * @return extracted phase system, or {@code null} if phase extraction fails
   */
  private SystemInterface createPhaseSystemSafely(SystemInterface traySystem, int phaseIndex) {
    try {
      return traySystem.phaseToSystem(phaseIndex);
    } catch (RuntimeException ex) {
      logger.debug("Phase extraction failed for tray {} phase {}", getName(), phaseIndex, ex);
      return null;
    }
  }

  /**
   * Find the phase index with the requested type.
   *
   * @param phaseTypeName phase type name to find
   * @return phase index within the tray system, or {@code -1} when absent
   */
  private int findPhaseIndex(String phaseTypeName) {
    SystemInterface traySystem = mixedStream.getThermoSystem();
    int numberOfPhases = Math.max(1, traySystem.getNumberOfPhases());
    for (int phaseIndex = 0; phaseIndex < numberOfPhases; phaseIndex++) {
      if (phaseTypeName.equals(traySystem.getPhase(phaseIndex).getPhaseTypeName())) {
        return phaseIndex;
      }
    }
    return -1;
  }

  /**
   * Find the liquid phase index, accepting both liquid and oil phase names.
   *
   * @return liquid phase index within the tray system, or {@code -1} when absent
   */
  private int findLiquidPhaseIndex() {
    SystemInterface traySystem = mixedStream.getThermoSystem();
    int numberOfPhases = Math.max(1, traySystem.getNumberOfPhases());
    for (int phaseIndex = 0; phaseIndex < numberOfPhases; phaseIndex++) {
      String phaseTypeName = traySystem.getPhase(phaseIndex).getPhaseTypeName();
      if ("liquid".equals(phaseTypeName) || "oil".equals(phaseTypeName)) {
        return phaseIndex;
      }
    }
    for (int phaseIndex = 0; phaseIndex < numberOfPhases; phaseIndex++) {
      if (!"gas".equals(traySystem.getPhase(phaseIndex).getPhaseTypeName())) {
        return phaseIndex;
      }
    }
    return -1;
  }

  /**
   * Scale a single-phase outlet system to the target number of moles.
   *
   * @param phaseSystem single-phase outlet system to scale
   * @param targetMoles target total moles for the outlet system
   */
  private void scalePhaseSystemToNormalizedMoles(SystemInterface phaseSystem, double targetMoles) {
    double currentMoles = phaseSystem.getTotalNumberOfMoles();
    // Capture the extracted phase type before any re-initialisation can reorder phases.
    // SystemThermo.phaseToSystem copies the selected phase into slot 0 and marks it with
    // the correct type (e.g. liquid). A later init(0) re-expands the system to its maximum
    // number of phases and slot 0 reverts to the default (gas) type, which would make
    // getEnthalpy() evaluate the wrong EOS root for a liquid outlet.
    PhaseType extractedPhaseType = phaseSystem.getPhase(0).getType();
    double extractedMolarVolume = phaseSystem.getPhase(0).getMolarVolume();
    if (!Double.isFinite(currentMoles) || currentMoles <= 0.0 || !Double.isFinite(targetMoles)) {
      phaseSystem.setTotalNumberOfMoles(0.0);
      return;
    }
    if (targetMoles <= 0.0) {
      for (int phaseIndex = 0; phaseIndex < phaseSystem.getMaxNumberOfPhases(); phaseIndex++) {
        for (int componentIndex = 0; componentIndex < phaseSystem.getPhase(phaseIndex)
            .getNumberOfComponents(); componentIndex++) {
          phaseSystem.getPhase(phaseIndex).getComponent(componentIndex).setNumberOfMolesInPhase(0.0);
          phaseSystem.getPhase(phaseIndex).getComponent(componentIndex).setNumberOfmoles(0.0);
        }
      }
      phaseSystem.setTotalNumberOfMoles(0.0);
      phaseSystem.init(0);
      return;
    }
    double scaleFactor = Math.max(0.0, targetMoles) / currentMoles;
    for (int phaseIndex = 0; phaseIndex < phaseSystem.getMaxNumberOfPhases(); phaseIndex++) {
      for (int componentIndex = 0; componentIndex < phaseSystem.getPhase(phaseIndex)
          .getNumberOfComponents(); componentIndex++) {
        double moles = phaseSystem.getPhase(phaseIndex).getComponent(componentIndex).getNumberOfMolesInPhase()
            * scaleFactor;
        phaseSystem.getPhase(phaseIndex).getComponent(componentIndex).setNumberOfMolesInPhase(moles);
        phaseSystem.getPhase(phaseIndex).getComponent(componentIndex).setNumberOfmoles(moles);
      }
    }
    phaseSystem.setTotalNumberOfMoles(Math.max(0.0, targetMoles));
    phaseSystem.init(0);
    // The extracted phase system carries the selected phase's moles in every phase
    // slot and relies on a single-phase designation (see SystemThermo.phaseToSystem).
    // The preceding init(0) re-expands the system to its maximum number of phases, so
    // restore the single-phase state, re-apply the captured phase type so the correct
    // EOS root is used, and initialise residual properties; otherwise getEnthalpy() sums a
    // spurious second phase (or evaluates the wrong root) and returns an inconsistent
    // value that breaks reboiler/condenser duty and column energy balances. init(2) is
    // sufficient here because only the residual thermodynamic properties (enthalpy,
    // entropy, Cp) are read from the out-stream; composition derivatives are not needed.
    phaseSystem.setNumberOfPhases(1);
    phaseSystem.setPhaseType(0, extractedPhaseType);
    phaseSystem.init(2);
    // Scaling does not change the state, so the outlet must keep the volume that the tray flash solved.
    SystemThermo.keepSolvedVolumeRoot(phaseSystem, extractedPhaseType, extractedMolarVolume, 2);
  }

  /** {@inheritDoc} */
  @Override
  public double getTemperature() {
    return temperature;
  }

  /** {@inheritDoc} */
  @Override
  public void setPressure(double pres) {
    trayPressure = pres;
    invalidateOutStreamCache();
  }

  /** {@inheritDoc} */
  @Override
  public void setTemperature(double temperature) {
    this.temperature = temperature;
    invalidateOutStreamCache();
  }

  /** {@inheritDoc} */
  @Override
  public double guessTemperature() {
    if (Double.isNaN(temperature)) {
      double gtemp = 0;
      for (int k = 0; k < streams.size(); k++) {
        gtemp += streams.get(k).getThermoSystem().getTemperature() * streams.get(k).getThermoSystem().getNumberOfMoles()
            / mixedStream.getThermoSystem().getNumberOfMoles();
      }
      // System.out.println("guess temperature " + gtemp);
      return gtemp;
    } else {
      // System.out.println("temperature " + temperature);
      return temperature;
    }
  }

  /**
   * getVaporFlowRate.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getVaporFlowRate(String unit) {
    if (getFluid().hasPhaseType("gas")) {
      return getFluid().getPhase("gas").getFlowRate(unit);
    } else {
      return 0.0;
    }
  }

  /**
   * getLiquidFlowRate.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getLiquidFlowRate(String unit) {
    int liquidPhaseIndex = findLiquidPhaseIndex();
    if (liquidPhaseIndex >= 0) {
      return getFluid().getPhase(liquidPhaseIndex).getFlowRate(unit);
    }
    return 0.0;
  }

  /**
   * getFeedRate.
   *
   * @param unit a {@link java.lang.String} object
   * @return a double
   */
  public double getFeedRate(String unit) {
    double feed = 0.0;
    for (int j = 0; j < getNumberOfInputStreams(); j++) {
      feed += getStream(j).getFluid().getFlowRate("kg/hr");
    }
    return feed;
  }

  /**
   * massBalance.
   *
   * <p>
   * Calculates the mass balance by comparing the total mass input and output.
   *
   * @return the difference between mass input and mass output
   */
  public double massBalance() {
    double massInput = 0;
    double massOutput = 0;
    int numberOfInputStreams = getNumberOfInputStreams();
    for (int j = 0; j < numberOfInputStreams; j++) {
      massInput += getStream(j).getFluid().getFlowRate("kg/hr");
    }
    massOutput = getThermoSystem().getFlowRate("kg/hr");
    return massInput - massOutput;
  }
}
