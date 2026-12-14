package neqsim.process.lng;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.expander.Expander;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.heatexchanger.LNGHeatExchanger;
import neqsim.process.equipment.refrigeration.RefrigerationLevel;
import neqsim.process.equipment.refrigeration.RefrigerationSystem;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Builder for closed-loop LNG liquefaction process templates.
 *
 * <p>
 * Four routes are supported: single mixed refrigerant (SMR), propane-precooled mixed refrigerant (C3MR), dual mixed
 * refrigerant (DMR), and a nitrogen-expander reverse-Brayton cycle. Each route uses energy-coupled
 * {@link LNGHeatExchanger} units and explicit {@link Recycle} tear streams. This avoids the common screening error of
 * imposing natural-gas precooling with disconnected coolers whose duty is not included in refrigeration power.
 * </p>
 *
 * <p>
 * The templates are intended for thermodynamic screening, teaching, optimization, and regression testing. C3MR uses a
 * single equivalent propane evaporation level by default. Use {@link #setPropanePrecoolingLevels(int)} for staged
 * cooling of both the feed and the mixed refrigerant. Likewise, vendor guarantees require calibrated exchanger geometry
 * and refrigerant inventory.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class LNGProcessBuilder {
  /** Process name. */
  private String name = "LNG liquefaction";

  /** Selected process cycle. */
  private LNGProcessCycle cycle = LNGProcessCycle.SMR;

  /** Number of propane evaporation levels in the C3MR route. */
  private int propanePrecoolingLevels = 1;

  /** Optional caller-supplied pretreated feed fluid. */
  private SystemInterface feedFluid;

  /** Optional upstream process system to extend with the LNG train. */
  private ProcessSystem upstreamProcessSystem;

  /** Live feed stream produced by the optional upstream process system. */
  private StreamInterface upstreamFeedStream;

  /** Natural-gas feed rate in kg/h. */
  private double feedFlowKgPerHour = 100000.0;

  /** Feed temperature in Celsius. */
  private double feedTemperatureC = 25.0;

  /** Feed pressure in bara. */
  private double feedPressureBara = 60.0;

  /** LNG product flash pressure in bara. */
  private double productPressureBara = 1.20;

  /** Natural-gas target temperature before product letdown in Celsius. */
  private double targetLiquefactionTemperatureC = -155.0;

  /** Minimum exchanger approach used by the parent MSHE solver in Celsius. */
  private double minimumApproachC = 3.0;

  /** Number of initial axial zones in each cryogenic exchanger. */
  private int numberOfZones = 12;

  /** Whether exchanger zones are refined around phase transitions. */
  private boolean adaptiveRefinement = true;

  /** Whether process-wide K-value warm starts are enabled. */
  private boolean useFlashWarmStart = true;

  /** Compressor isentropic efficiency. */
  private double compressorEfficiency = 0.78;

  /** Expander isentropic efficiency. */
  private double expanderEfficiency = 0.82;

  /** Optional mixed-refrigerant component names overriding the cycle default. */
  private String[] refrigerantComponents;

  /** Optional mixed-refrigerant mole fractions overriding the cycle default. */
  private double[] refrigerantFractions;

  /** Optional refrigerant mass circulation ratio; NaN keeps the cycle default. */
  private double refrigerantCirculationRatio = Double.NaN;

  /** Optional refrigerant suction pressure in bara; NaN keeps the cycle default. */
  private double refrigerantSuctionPressureBara = Double.NaN;

  /** Optional refrigerant discharge pressure in bara; NaN keeps the cycle default. */
  private double refrigerantDischargePressureBara = Double.NaN;

  /** Refrigerant inter/after-cooling outlet temperature in Celsius. */
  private double refrigerantCoolingTemperatureC = 30.0;

  /**
   * Sets the process name.
   *
   * @param name process name
   * @return this builder
   */
  public LNGProcessBuilder setName(String name) {
    if (name == null || name.trim().isEmpty()) {
      throw new IllegalArgumentException("name cannot be null or empty");
    }
    this.name = name;
    return this;
  }

  /**
   * Sets the liquefaction cycle.
   *
   * @param cycle process cycle
   * @return this builder
   */
  public LNGProcessBuilder setCycle(LNGProcessCycle cycle) {
    if (cycle == null) {
      throw new IllegalArgumentException("cycle cannot be null");
    }
    this.cycle = cycle;
    return this;
  }

  /**
   * Selects the number of propane precooling levels in C3MR. One selects the original explicit propane loop. Two to
   * four use an economized propane system with both the feed and MR bound to every level.
   *
   * @param levels propane evaporation levels, from one to four
   * @return this builder
   */
  public LNGProcessBuilder setPropanePrecoolingLevels(int levels) {
    if (levels < 1 || levels > 4) {
      throw new IllegalArgumentException("propane precooling requires 1 to 4 levels");
    }
    propanePrecoolingLevels = levels;
    return this;
  }

  /**
   * Sets a custom pretreated natural-gas feed fluid.
   *
   * <p>
   * The builder clones the supplied system and applies configured feed temperature, pressure, and flow. Water, carbon
   * dioxide, mercury, and heavy hydrocarbon removal must be represented upstream when those contaminants are present.
   * </p>
   *
   * @param feedFluid pretreated feed thermodynamic system
   * @return this builder
   */
  public LNGProcessBuilder setFeedFluid(SystemInterface feedFluid) {
    if (feedFluid == null) {
      throw new IllegalArgumentException("feedFluid cannot be null");
    }
    this.feedFluid = feedFluid.clone();
    this.upstreamFeedStream = null;
    this.upstreamProcessSystem = null;
    return this;
  }

  /**
   * Connects an existing NeqSim stream directly to the LNG process.
   *
   * <p>
   * The stream is retained by reference rather than cloned, so its composition, flow, temperature, and pressure remain
   * connected to the surrounding simulation. When the producing equipment belongs to another {@link ProcessSystem}, run
   * that upstream system before this model. Use {@link #setUpstreamProcess(ProcessSystem, StreamInterface)} when the
   * upstream equipment and LNG train should execute and participate in capacity analysis as one process system.
   * </p>
   *
   * @param feedStream live pretreated natural-gas stream
   * @return this builder
   */
  public LNGProcessBuilder setFeedStream(StreamInterface feedStream) {
    if (feedStream == null) {
      throw new IllegalArgumentException("feedStream cannot be null");
    }
    this.upstreamFeedStream = feedStream;
    this.feedFluid = null;
    return this;
  }

  /**
   * Integrates the LNG train with an existing upstream NeqSim process.
   *
   * <p>
   * The supplied process system is extended in place with the selected LNG route, and the supplied stream becomes the
   * live LNG feed. This allows inlet pipelines, pretreatment, fractionation, controls, measurement devices, and other
   * NeqSim functionality to be evaluated in the same flowsheet and capacity analysis. The feed stream should be an
   * outlet of equipment already registered in {@code upstreamProcessSystem}.
   * </p>
   *
   * <p>
   * When this integration is used, the feed flow, temperature, and pressure are governed by the upstream process rather
   * than the corresponding builder defaults.
   * </p>
   *
   * @param upstreamProcessSystem existing process system to extend
   * @param upstreamFeedStream live pretreated natural-gas feed stream
   * @return this builder
   */
  public LNGProcessBuilder setUpstreamProcess(ProcessSystem upstreamProcessSystem, StreamInterface upstreamFeedStream) {
    if (upstreamProcessSystem == null) {
      throw new IllegalArgumentException("upstreamProcessSystem cannot be null");
    }
    if (upstreamFeedStream == null) {
      throw new IllegalArgumentException("upstreamFeedStream cannot be null");
    }
    this.upstreamProcessSystem = upstreamProcessSystem;
    return setFeedStream(upstreamFeedStream);
  }

  /**
   * Sets natural-gas feed flow.
   *
   * @param feedFlowKgPerHour mass flow in kg/h
   * @return this builder
   */
  public LNGProcessBuilder setFeedFlowRate(double feedFlowKgPerHour) {
    validatePositive(feedFlowKgPerHour, "feedFlowKgPerHour");
    this.feedFlowKgPerHour = feedFlowKgPerHour;
    return this;
  }

  /**
   * Sets feed temperature.
   *
   * @param feedTemperatureC temperature in Celsius
   * @return this builder
   */
  public LNGProcessBuilder setFeedTemperature(double feedTemperatureC) {
    if (!Double.isFinite(feedTemperatureC) || feedTemperatureC <= -200.0 || feedTemperatureC >= 100.0) {
      throw new IllegalArgumentException("feedTemperatureC must be between -200 and 100 C");
    }
    this.feedTemperatureC = feedTemperatureC;
    return this;
  }

  /**
   * Sets feed pressure.
   *
   * @param feedPressureBara pressure in bara
   * @return this builder
   */
  public LNGProcessBuilder setFeedPressure(double feedPressureBara) {
    validatePositive(feedPressureBara, "feedPressureBara");
    this.feedPressureBara = feedPressureBara;
    return this;
  }

  /**
   * Sets LNG product flash pressure.
   *
   * @param productPressureBara pressure in bara
   * @return this builder
   */
  public LNGProcessBuilder setProductPressure(double productPressureBara) {
    validatePositive(productPressureBara, "productPressureBara");
    this.productPressureBara = productPressureBara;
    return this;
  }

  /**
   * Sets natural-gas temperature before product letdown.
   *
   * @param targetTemperatureC temperature in Celsius
   * @return this builder
   */
  public LNGProcessBuilder setTargetLiquefactionTemperature(double targetTemperatureC) {
    if (!Double.isFinite(targetTemperatureC) || targetTemperatureC <= -190.0 || targetTemperatureC >= -100.0) {
      throw new IllegalArgumentException("targetTemperatureC must be between -190 and -100 C");
    }
    this.targetLiquefactionTemperatureC = targetTemperatureC;
    return this;
  }

  /**
   * Sets the minimum exchanger approach.
   *
   * @param minimumApproachC approach in Celsius
   * @return this builder
   */
  public LNGProcessBuilder setMinimumApproach(double minimumApproachC) {
    validatePositive(minimumApproachC, "minimumApproachC");
    this.minimumApproachC = minimumApproachC;
    return this;
  }

  /**
   * Sets cryogenic exchanger zone count.
   *
   * @param numberOfZones positive zone count
   * @return this builder
   */
  public LNGProcessBuilder setNumberOfZones(int numberOfZones) {
    if (numberOfZones < 2) {
      throw new IllegalArgumentException("numberOfZones must be at least 2");
    }
    this.numberOfZones = numberOfZones;
    return this;
  }

  /**
   * Enables or disables adaptive exchanger refinement.
   *
   * @param adaptiveRefinement true to refine phase-transition zones
   * @return this builder
   */
  public LNGProcessBuilder setAdaptiveRefinement(boolean adaptiveRefinement) {
    this.adaptiveRefinement = adaptiveRefinement;
    return this;
  }

  /**
   * Enables or disables process-wide flash warm starts.
   *
   * @param useFlashWarmStart true to reuse converged K values
   * @return this builder
   */
  public LNGProcessBuilder setUseFlashWarmStart(boolean useFlashWarmStart) {
    this.useFlashWarmStart = useFlashWarmStart;
    return this;
  }

  /**
   * Sets compressor efficiency.
   *
   * @param compressorEfficiency isentropic efficiency in (0,1]
   * @return this builder
   */
  public LNGProcessBuilder setCompressorEfficiency(double compressorEfficiency) {
    validateEfficiency(compressorEfficiency, "compressorEfficiency");
    this.compressorEfficiency = compressorEfficiency;
    return this;
  }

  /**
   * Sets expander efficiency.
   *
   * @param expanderEfficiency isentropic efficiency in (0,1]
   * @return this builder
   */
  public LNGProcessBuilder setExpanderEfficiency(double expanderEfficiency) {
    validateEfficiency(expanderEfficiency, "expanderEfficiency");
    this.expanderEfficiency = expanderEfficiency;
    return this;
  }

  /**
   * Sets the mixed-refrigerant inventory used by the SMR, C3MR, and DMR cycles.
   *
   * <p>
   * Specific liquefaction power is dominated by how well the refrigerant boiling curve matches the natural-gas cooling
   * curve, so the built-in inventory is only a starting point. Supplying a composition calibrated to the actual feed is
   * normally required before the model is inside a published specific-energy band.
   * </p>
   *
   * @param components component names, for example nitrogen, methane, ethane, propane, i-butane
   * @param moleFractions relative mole fractions with the same length as components, each non-negative and not all zero
   * @return this builder
   */
  public LNGProcessBuilder setRefrigerantComposition(String[] components, double[] moleFractions) {
    if (components == null || moleFractions == null) {
      throw new IllegalArgumentException("components and moleFractions cannot be null");
    }
    if (components.length == 0 || components.length != moleFractions.length) {
      throw new IllegalArgumentException("components and moleFractions must be non-empty and of equal length");
    }
    double sum = 0.0;
    for (int i = 0; i < moleFractions.length; i++) {
      if (components[i] == null || components[i].trim().isEmpty()) {
        throw new IllegalArgumentException("component name at index " + i + " cannot be null or empty");
      }
      if (moleFractions[i] < 0.0) {
        throw new IllegalArgumentException("moleFractions cannot be negative");
      }
      sum += moleFractions[i];
    }
    if (sum <= 0.0) {
      throw new IllegalArgumentException("moleFractions must sum to a positive value");
    }
    this.refrigerantComponents = components.clone();
    this.refrigerantFractions = moleFractions.clone();
    return this;
  }

  /**
   * Sets the refrigerant mass circulation rate as a multiple of the natural-gas feed rate.
   *
   * @param circulationRatio refrigerant mass flow divided by feed mass flow, greater than zero
   * @return this builder
   */
  public LNGProcessBuilder setRefrigerantCirculationRatio(double circulationRatio) {
    validatePositive(circulationRatio, "circulationRatio");
    this.refrigerantCirculationRatio = circulationRatio;
    return this;
  }

  /**
   * Sets the SMR compressor suction pressure and the return JT valve outlet pressure.
   *
   * @param suctionPressureBara suction pressure in bara, greater than zero
   * @return this builder
   */
  public LNGProcessBuilder setRefrigerantSuctionPressure(double suctionPressureBara) {
    validatePositive(suctionPressureBara, "suctionPressureBara");
    this.refrigerantSuctionPressureBara = suctionPressureBara;
    return this;
  }

  /**
   * Sets the SMR compressor discharge pressure and the initial high-side pressure upstream of the JT valve.
   *
   * @param dischargePressureBara discharge pressure in bara, greater than zero
   * @return this builder
   */
  public LNGProcessBuilder setRefrigerantDischargePressure(double dischargePressureBara) {
    validatePositive(dischargePressureBara, "dischargePressureBara");
    this.refrigerantDischargePressureBara = dischargePressureBara;
    return this;
  }

  /**
   * Sets the refrigerant inter- and after-cooling outlet temperature.
   *
   * @param coolingTemperatureC cooling outlet temperature in Celsius
   * @return this builder
   */
  public LNGProcessBuilder setRefrigerantCoolingTemperature(double coolingTemperatureC) {
    this.refrigerantCoolingTemperatureC = coolingTemperatureC;
    return this;
  }

  /**
   * Builds the selected closed-loop process.
   *
   * @return runnable LNG process model
   */
  public LNGProcessModel build() {
    if (propanePrecoolingLevels > 1 && cycle != LNGProcessCycle.C3MR) {
      throw new IllegalStateException("Multi-level propane precooling requires C3MR");
    }
    switch (cycle) {
    case SMR:
      return buildSMR();
    case C3MR:
      return buildC3MR();
    case DMR:
      return buildDMR();
    case NITROGEN_EXPANDER:
      return buildNitrogenExpander();
    default:
      throw new IllegalStateException("Unsupported LNG process cycle " + cycle);
    }
  }

  /**
   * Builds a single mixed-refrigerant process.
   *
   * @return SMR process model
   */
  private LNGProcessModel buildSMR() {
    BuildContext context = newContext();
    // The exchanger must consume the seeded JT outlet before the valve updates it on the
    // first recycle pass. Graph scheduling follows the valve-to-exchanger stream edge and
    // would otherwise replace the cold tear seed before the exchanger can establish a
    // feasible first state.
    context.process.setUseOptimizedExecution(false);
    double suctionPressure = resolveRefrigerantSuctionPressure(1.0);
    double dischargePressure = resolveRefrigerantDischargePressure(30.0);
    if (!(dischargePressure > suctionPressure)) {
      throw new IllegalArgumentException("SMR discharge pressure must exceed suction pressure");
    }
    Stream mrSuction = createMixedRefrigerant(name + " MR suction",
        resolveRefrigerantComponents(new String[] {"nitrogen", "methane", "ethane", "propane"}),
        resolveRefrigerantFractions(new double[] {0.15, 0.75, 0.08, 0.02}), 20.0, suctionPressure,
        context.feedFlowKgPerHour * resolveRefrigerantCirculationRatio(5.0));
    context.process.add(mrSuction);

    CompressionTrain mrTrain = addTwoStageCompression(context, name + " MR", mrSuction, dischargePressure,
        compressorEfficiency);

    double mrExpansionInletSeedTemperatureC = targetLiquefactionTemperatureC - 5.0;
    LNGHeatExchanger mche = createExchanger(name + " main cryogenic exchanger");
    mche.addInStreamMSHE(context.feed, "hot", targetLiquefactionTemperatureC);
    mche.addInStreamMSHE(mrTrain.outlet, "hot", null);

    ThrottlingValve mrValve = new ThrottlingValve(name + " MR JT valve", mche.getOutStream(1));
    mrValve.setOutletPressure(suctionPressure, "bara");
    initializeExpansionInlet(mche.getOutStream(1), mrExpansionInletSeedTemperatureC, dischargePressure);
    mrValve.run();
    initializeColdSideWarmStart(mrValve.getOutletStream(), mrExpansionInletSeedTemperatureC,
        mrValve.getOutletPressure());
    mche.addInStreamMSHE(mrValve.getOutletStream(), "cold", null);
    context.exchangers.add(mche);

    context.process.add(mche);
    context.process.add(mrValve);
    addRecycle(context, name + " MR recycle", mche.getOutStream(2), mrSuction);

    ProductSection product = addProductSection(context, mche.getOutStream(0));
    return context.toModel(cycle, product);
  }

  /**
   * Builds a propane-precooled mixed-refrigerant process.
   *
   * @return C3MR process model
   */
  private LNGProcessModel buildC3MR() {
    BuildContext context = newContext();
    // Preserve the seeded main-exchanger tear state until the first recycle pass, as in
    // the SMR route. Graph scheduling would otherwise evaluate the JT valve first.
    context.process.setUseOptimizedExecution(false);

    // Keep the original execution order for the single-level template.
    Stream propaneSuction = null;
    ThrottlingValve propaneValve = null;
    if (propanePrecoolingLevels == 1) {
      // At 1.5 bara the -35 C pure-propane suction is liquid, so the suction scrubber
      // produces an empty gas stream. A slightly lower pressure supplies vapor to the
      // compressors, while the larger circulation rate covers both precooler hot streams.
      propaneSuction = createPureRefrigerant(name + " propane suction", "propane", -35.0, 1.2,
          context.feedFlowKgPerHour * 2.5);
      context.process.add(propaneSuction);
      CompressionTrain propaneTrain = addTwoStageCompression(context, name + " propane", propaneSuction, 15.0, 0.80);

      propaneValve = new ThrottlingValve(name + " propane JT valve", propaneTrain.outlet);
      propaneValve.setOutletPressure(1.2, "bara");
      context.process.add(propaneValve);

      context.propaneCompressors.addAll(context.compressors);
    }

    // Keep the cold MR return vapor at the suction scrubber. At the former 4 bara
    // setting it partially condensed during recycle convergence, silently removing
    // refrigerant inventory through the scrubber liquid outlet.
    Stream mrSuction = createMixedRefrigerant(name + " MR suction",
        new String[] {"nitrogen", "methane", "ethane", "propane"}, new double[] {0.04, 0.43, 0.36, 0.17}, 20.0, 0.75,
        context.feedFlowKgPerHour * 1.75);
    context.process.add(mrSuction);
    CompressionTrain mrTrain = addTwoStageCompression(context, name + " MR", mrSuction, 45.0, compressorEfficiency);

    StreamInterface cooledFeed;
    StreamInterface cooledMr;
    if (propanePrecoolingLevels == 1) {
      LNGHeatExchanger precooler = createExchanger(name + " propane precooler");
      precooler.addInStreamMSHE(context.feed, "hot", -32.0);
      precooler.addInStreamMSHE(mrTrain.outlet, "hot", -32.0);
      precooler.addInStreamMSHE(propaneValve.getOutletStream(), "cold", null);
      context.exchangers.add(precooler);
      context.process.add(precooler);
      addRecycle(context, name + " propane recycle", precooler.getOutStream(2), propaneSuction);

      cooledFeed = precooler.getOutStream(0);
      cooledMr = precooler.getOutStream(1);
    } else {
      RefrigerationSystem propane = new RefrigerationSystem(name + " propane refrigeration");
      propane.setRefrigerant("propane");
      double condensingK = propane.getRefrigerant().getSaturationTemperature(15.0);
      propane.setCondensingTemperature(condensingK, "K");
      propane.setSubcooling(condensingK - (refrigerantCoolingTemperatureC + 273.15));
      propane.setMinimumApproach(minimumApproachC);
      propane.setIsentropicEfficiency(0.80);
      cooledFeed = context.feed;
      cooledMr = mrTrain.outlet;
      for (int i = 0; i < propanePrecoolingLevels; i++) {
        double targetC = -32.0 * i / (propanePrecoolingLevels - 1);
        String levelName = "C3 level " + (i + 1);
        RefrigerationLevel level = propane.addLevel(levelName, targetC - minimumApproachC, "C");
        cooledFeed = addPrecoolingLoad(context, level, "feed", cooledFeed, targetC);
        cooledMr = addPrecoolingLoad(context, level, "MR", cooledMr, targetC);
      }
      context.propaneSystem = propane;
      context.process.add(propane);
    }

    double mrExpansionInletSeedTemperatureC = targetLiquefactionTemperatureC - 5.0;
    LNGHeatExchanger mche = createExchanger(name + " main cryogenic exchanger");
    mche.addInStreamMSHE(cooledFeed, "hot", targetLiquefactionTemperatureC);
    mche.addInStreamMSHE(cooledMr, "hot", null);

    ThrottlingValve mrValve = new ThrottlingValve(name + " MR JT valve", mche.getOutStream(1));
    mrValve.setOutletPressure(0.75, "bara");
    initializeExpansionInlet(mche.getOutStream(1), mrExpansionInletSeedTemperatureC, 45.0);
    mrValve.run();
    initializeColdSideWarmStart(mrValve.getOutletStream(), mrExpansionInletSeedTemperatureC,
        mrValve.getOutletPressure());
    mche.addInStreamMSHE(mrValve.getOutletStream(), "cold", null);
    context.exchangers.add(mche);
    context.process.add(mche);
    context.process.add(mrValve);
    addRecycle(context, name + " MR recycle", mche.getOutStream(2), mrSuction);

    ProductSection product = addProductSection(context, mche.getOutStream(0));
    return context.toModel(cycle, product);
  }

  /**
   * Adds a chiller that bypasses a stream already colder than this level's process outlet target.
   *
   * @param context flowsheet under construction
   * @param level propane evaporation level
   * @param service hot-stream service
   * @param inlet live stream to cool
   * @param targetC maximum process outlet temperature in Celsius
   * @return connected outlet stream
   */
  private StreamInterface addPrecoolingLoad(BuildContext context, RefrigerationLevel level, String service,
      StreamInterface inlet, double targetC) {
    Cooler cooler = new PrecoolingChiller(name + " " + level.getName() + " " + service, inlet, targetC);
    context.process.add(cooler);
    level.addCooler(cooler);
    return cooler.getOutletStream();
  }

  /** Temperature-limited cooler for feeds that can already be colder than a precooling level. */
  private static final class PrecoolingChiller extends Cooler {
    private static final long serialVersionUID = 1L;
    private final double targetC;

    /**
     * Constructs a chiller with automatic cold-feed bypass.
     *
     * @param name unit name
     * @param inlet hot stream
     * @param targetC highest outlet temperature in Celsius
     */
    private PrecoolingChiller(String name, StreamInterface inlet, double targetC) {
      super(name, inlet);
      this.targetC = targetC;
    }

    /** {@inheritDoc} */
    @Override
    public void run(UUID id) {
      setOutletTemperature(Math.min(targetC, getInletStream().getTemperature("C")), "C");
      super.run(id);
    }

    /** {@inheritDoc} */
    @Override
    protected void runAtDynamicOutlet(UUID id) {
      super.run(id);
    }
  }

  /**
   * Builds a dual mixed-refrigerant process.
   *
   * @return DMR process model
   */
  private LNGProcessModel buildDMR() {
    BuildContext context = newContext();

    Stream warmMrSuction = createMixedRefrigerant(name + " warm MR suction",
        new String[] {"methane", "ethane", "propane", "n-butane"}, new double[] {0.12, 0.33, 0.42, 0.13}, 20.0, 3.5,
        context.feedFlowKgPerHour * 1.45);
    context.process.add(warmMrSuction);
    CompressionTrain warmTrain = addTwoStageCompression(context, name + " warm MR", warmMrSuction, 18.0,
        compressorEfficiency);

    ThrottlingValve warmValve = new ThrottlingValve(name + " warm MR JT valve", warmTrain.outlet);
    warmValve.setOutletPressure(3.5, "bara");
    context.process.add(warmValve);

    Stream coldMrSuction = createMixedRefrigerant(name + " cold MR suction",
        new String[] {"nitrogen", "methane", "ethane", "propane"}, new double[] {0.08, 0.48, 0.31, 0.13}, 20.0, 3.0,
        context.feedFlowKgPerHour * 1.55);
    context.process.add(coldMrSuction);
    CompressionTrain coldTrain = addTwoStageCompression(context, name + " cold MR", coldMrSuction, 38.0,
        compressorEfficiency);

    LNGHeatExchanger precooler = createExchanger(name + " warm MR precooler");
    precooler.addInStreamMSHE(context.feed, "hot", -45.0);
    precooler.addInStreamMSHE(coldTrain.outlet, "hot", -45.0);
    precooler.addInStreamMSHE(warmValve.getOutletStream(), "cold", null);
    context.exchangers.add(precooler);
    context.process.add(precooler);
    addRecycle(context, name + " warm MR recycle", precooler.getOutStream(2), warmMrSuction);

    double coldMrExpansionInletSeedTemperatureC = targetLiquefactionTemperatureC - 5.0;
    LNGHeatExchanger mche = createExchanger(name + " main cryogenic exchanger");
    mche.addInStreamMSHE(precooler.getOutStream(0), "hot", targetLiquefactionTemperatureC);
    mche.addInStreamMSHE(precooler.getOutStream(1), "hot", null);

    ThrottlingValve coldValve = new ThrottlingValve(name + " cold MR JT valve", mche.getOutStream(1));
    coldValve.setOutletPressure(3.0, "bara");
    initializeExpansionInlet(mche.getOutStream(1), coldMrExpansionInletSeedTemperatureC, 38.0);
    coldValve.run();
    initializeColdSideWarmStart(coldValve.getOutletStream(), coldMrExpansionInletSeedTemperatureC,
        coldValve.getOutletPressure());
    mche.addInStreamMSHE(coldValve.getOutletStream(), "cold", null);
    context.exchangers.add(mche);
    context.process.add(mche);
    context.process.add(coldValve);
    addRecycle(context, name + " cold MR recycle", mche.getOutStream(2), coldMrSuction);

    ProductSection product = addProductSection(context, mche.getOutStream(0));
    return context.toModel(cycle, product);
  }

  /**
   * Builds a closed reverse-Brayton nitrogen-expander process.
   *
   * @return nitrogen-expander process model
   */
  private LNGProcessModel buildNitrogenExpander() {
    BuildContext context = newContext();

    Stream nitrogenSuction = createPureRefrigerant(name + " nitrogen suction", "nitrogen", 20.0, 8.0,
        context.feedFlowKgPerHour * 5.0);
    context.process.add(nitrogenSuction);
    CompressionTrain nitrogenTrain = addTwoStageCompression(context, name + " nitrogen", nitrogenSuction, 55.0, 0.82);

    LNGHeatExchanger mche = createExchanger(name + " nitrogen main exchanger");
    mche.addInStreamMSHE(context.feed, "hot", targetLiquefactionTemperatureC);
    mche.addInStreamMSHE(nitrogenTrain.outlet, "hot", -105.0);

    Expander expander = new Expander(name + " nitrogen expander", mche.getOutStream(1));
    expander.setOutletPressure(8.0, "bara");
    expander.setIsentropicEfficiency(expanderEfficiency);
    initializeExpansionInlet(mche.getOutStream(1), -105.0, 55.0);
    expander.run();
    context.expanders.add(expander);
    mche.addInStreamMSHE(expander.getOutletStream(), "cold", null);
    context.exchangers.add(mche);

    context.process.add(mche);
    context.process.add(expander);
    addRecycle(context, name + " nitrogen recycle", mche.getOutStream(2), nitrogenSuction);

    ProductSection product = addProductSection(context, mche.getOutStream(0));
    return context.toModel(cycle, product);
  }

  /**
   * Creates a new process build context.
   *
   * @return initialized context
   */
  private BuildContext newContext() {
    ProcessSystem process = upstreamProcessSystem == null ? new ProcessSystem(name) : upstreamProcessSystem;
    process.setUseFlashWarmStart(useFlashWarmStart);
    process.setUseOptimizedExecution(true);
    StreamInterface feed = upstreamFeedStream;
    if (feed == null) {
      feed = createFeed();
      process.add(feed);
    }
    double designFeedFlowKgPerHour = feed.getFlowRate("kg/hr");
    validatePositive(designFeedFlowKgPerHour, "live feed flow in kg/hr");
    return new BuildContext(process, feed, designFeedFlowKgPerHour);
  }

  /**
   * Creates the natural-gas feed.
   *
   * @return feed stream
   */
  private Stream createFeed() {
    SystemInterface fluid;
    if (feedFluid == null) {
      fluid = new SystemSrkEos(feedTemperatureC + 273.15, feedPressureBara);
      fluid.addComponent("nitrogen", 0.005);
      fluid.addComponent("methane", 0.890);
      fluid.addComponent("ethane", 0.065);
      fluid.addComponent("propane", 0.025);
      fluid.addComponent("i-butane", 0.007);
      fluid.addComponent("n-butane", 0.008);
      fluid.setMixingRule("classic");
    } else {
      fluid = feedFluid.clone();
    }
    fluid.setTemperature(feedTemperatureC, "C");
    fluid.setPressure(feedPressureBara, "bara");
    Stream feed = new Stream(name + " pretreated natural gas", fluid);
    feed.setFlowRate(feedFlowKgPerHour, "kg/hr");
    feed.setTemperature(feedTemperatureC, "C");
    feed.setPressure(feedPressureBara, "bara");
    return feed;
  }

  /**
   * Resolves the refrigerant component names for a cycle.
   *
   * @param cycleDefault component names used when no override is configured
   * @return resolved component names
   */
  private String[] resolveRefrigerantComponents(String[] cycleDefault) {
    return refrigerantComponents == null ? cycleDefault : refrigerantComponents.clone();
  }

  /**
   * Resolves the refrigerant mole fractions for a cycle.
   *
   * @param cycleDefault mole fractions used when no override is configured
   * @return resolved mole fractions
   */
  private double[] resolveRefrigerantFractions(double[] cycleDefault) {
    return refrigerantFractions == null ? cycleDefault : refrigerantFractions.clone();
  }

  /**
   * Resolves the refrigerant mass circulation ratio for a cycle.
   *
   * @param cycleDefault ratio used when no override is configured
   * @return resolved circulation ratio
   */
  private double resolveRefrigerantCirculationRatio(double cycleDefault) {
    return Double.isNaN(refrigerantCirculationRatio) ? cycleDefault : refrigerantCirculationRatio;
  }

  /**
   * Resolves the refrigerant suction pressure for a cycle.
   *
   * @param cycleDefault pressure in bara used when no override is configured
   * @return resolved suction pressure in bara
   */
  private double resolveRefrigerantSuctionPressure(double cycleDefault) {
    return Double.isNaN(refrigerantSuctionPressureBara) ? cycleDefault : refrigerantSuctionPressureBara;
  }

  /**
   * Resolves the refrigerant discharge pressure for a cycle.
   *
   * @param cycleDefault pressure in bara used when no override is configured
   * @return resolved discharge pressure in bara
   */
  private double resolveRefrigerantDischargePressure(double cycleDefault) {
    return Double.isNaN(refrigerantDischargePressureBara) ? cycleDefault : refrigerantDischargePressureBara;
  }

  /**
   * Creates a mixed-refrigerant suction stream.
   *
   * @param streamName stream name
   * @param components component names
   * @param fractions relative mole fractions
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @param flowKgPerHour mass flow in kg/h
   * @return refrigerant stream
   */
  private Stream createMixedRefrigerant(String streamName, String[] components, double[] fractions, double temperatureC,
      double pressureBara, double flowKgPerHour) {
    if (components.length != fractions.length) {
      throw new IllegalArgumentException("components and fractions must have equal length");
    }
    SystemInterface fluid = new SystemSrkEos(temperatureC + 273.15, pressureBara);
    for (int i = 0; i < components.length; i++) {
      fluid.addComponent(components[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream(streamName, fluid);
    stream.setFlowRate(flowKgPerHour, "kg/hr");
    stream.setTemperature(temperatureC, "C");
    stream.setPressure(pressureBara, "bara");
    return stream;
  }

  /**
   * Creates a pure-refrigerant suction stream.
   *
   * @param streamName stream name
   * @param component component name
   * @param temperatureC temperature in Celsius
   * @param pressureBara pressure in bara
   * @param flowKgPerHour mass flow in kg/h
   * @return refrigerant stream
   */
  private Stream createPureRefrigerant(String streamName, String component, double temperatureC, double pressureBara,
      double flowKgPerHour) {
    return createMixedRefrigerant(streamName, new String[] {component}, new double[] {1.0}, temperatureC, pressureBara,
        flowKgPerHour);
  }

  /**
   * Adds a two-stage compressor train with intercooling.
   *
   * @param context build context
   * @param unitPrefix equipment-name prefix
   * @param suction suction stream
   * @param dischargePressureBara final discharge pressure in bara
   * @param efficiency isentropic efficiency
   * @return train outlet and compressor references
   */
  private CompressionTrain addTwoStageCompression(BuildContext context, String unitPrefix, StreamInterface suction,
      double dischargePressureBara, double efficiency) {
    double suctionPressure = suction.getPressure("bara");
    double intermediatePressure = Math.sqrt(suctionPressure * dischargePressureBara);

    Separator suctionScrubber = new Separator(unitPrefix + " compressor suction scrubber", suction);
    context.process.add(suctionScrubber);

    Compressor first = new Compressor(unitPrefix + " compressor stage 1", suctionScrubber.getGasOutStream());
    first.setOutletPressure(intermediatePressure, "bara");
    first.setIsentropicEfficiency(efficiency);
    context.compressors.add(first);
    context.process.add(first);

    Cooler intercooler = new Cooler(unitPrefix + " intercooler", first.getOutletStream());
    intercooler.setOutletTemperature(refrigerantCoolingTemperatureC + 273.15);
    context.process.add(intercooler);

    Compressor second = new Compressor(unitPrefix + " compressor stage 2", intercooler.getOutletStream());
    second.setOutletPressure(dischargePressureBara, "bara");
    second.setIsentropicEfficiency(efficiency);
    context.compressors.add(second);
    context.process.add(second);

    Cooler aftercooler = new Cooler(unitPrefix + " aftercooler", second.getOutletStream());
    aftercooler.setOutletTemperature(refrigerantCoolingTemperatureC + 273.15);
    context.process.add(aftercooler);

    return new CompressionTrain(aftercooler.getOutletStream());
  }

  /**
   * Creates and configures a cryogenic exchanger.
   *
   * @param exchangerName name
   * @return configured exchanger
   */
  private LNGHeatExchanger createExchanger(String exchangerName) {
    LNGHeatExchanger exchanger = new LNGHeatExchanger(exchangerName);
    exchanger.setNumberOfZones(numberOfZones);
    exchanger.setAdaptiveRefinement(adaptiveRefinement);
    exchanger.setMaxAdaptiveZones(Math.max(numberOfZones + 1, numberOfZones * 3));
    exchanger.setTemperatureApproach(minimumApproachC);
    exchanger.setFlowMaldistributionFactor(0.97);
    return exchanger;
  }

  /**
   * Initializes the high-pressure exchanger outlet before its expansion device is first evaluated.
   *
   * <p>
   * The main exchanger and its downstream valve or expander form a recycle loop. The exchanger executes first in
   * insertion order, so its cold-side inlet needs a thermodynamically consistent first-iteration state. The normal unit
   * operations overwrite this seed as the recycle converges.
   * </p>
   *
   * @param highPressureStream exchanger outlet feeding the expansion device
   * @param temperatureC cold-end initialization temperature in Celsius
   * @param pressureBara high-side pressure in bara
   */
  private void initializeExpansionInlet(StreamInterface highPressureStream, double temperatureC, double pressureBara) {
    highPressureStream.setTemperature(temperatureC, "C");
    highPressureStream.setPressure(pressureBara, "bara");
    highPressureStream.run();
  }

  /**
   * Seeds a recycle cold-side inlet below the high-pressure cold-end initialization temperature.
   *
   * <p>
   * The expansion device first establishes an isenthalpic outlet. For the initial exchanger iteration only, the recycle
   * tear stream may still need a colder temperature guess to provide a feasible heat-flow direction. Subsequent process
   * iterations overwrite this seed with the expansion-device result.
   * </p>
   *
   * @param coldSideStream expansion-device outlet used as the exchanger cold-side inlet
   * @param coldEndSeedTemperatureC high-pressure cold-end initialization temperature in Celsius
   * @param pressureBara cold-side pressure in bara
   */
  private void initializeColdSideWarmStart(StreamInterface coldSideStream, double coldEndSeedTemperatureC,
      double pressureBara) {
    double seedTemperatureC = Math.min(coldSideStream.getTemperature("C"), coldEndSeedTemperatureC - 5.0);
    initializeExpansionInlet(coldSideStream, seedTemperatureC, pressureBara);
  }

  /**
   * Adds a recycle tear stream.
   *
   * @param context build context
   * @param recycleName name
   * @param returnStream calculated loop-return stream
   * @param suctionStream tear stream updated by the recycle
   */
  private void addRecycle(BuildContext context, String recycleName, StreamInterface returnStream,
      StreamInterface suctionStream) {
    Recycle recycle = new Recycle(recycleName);
    recycle.addStream(returnStream);
    recycle.setOutletStream(suctionStream);
    recycle.setTolerance(1.0e-5);
    recycle.setMaxIterations(100);
    context.process.add(recycle);
  }

  /**
   * Adds product letdown and flash separation.
   *
   * @param context build context
   * @param coldNaturalGas high-pressure liquefied natural gas
   * @return liquid LNG and product-flash gas streams
   */
  private ProductSection addProductSection(BuildContext context, StreamInterface coldNaturalGas) {
    ThrottlingValve productValve = new ThrottlingValve(name + " LNG product valve", coldNaturalGas);
    productValve.setOutletPressure(productPressureBara, "bara");
    context.process.add(productValve);

    Separator productFlash = new Separator(name + " LNG product flash", productValve.getOutletStream());
    context.process.add(productFlash);
    return new ProductSection(productFlash.getLiquidOutStream(), productFlash.getGasOutStream());
  }

  /**
   * Validates a positive finite number.
   *
   * @param value value
   * @param parameter parameter name
   */
  private void validatePositive(double value, String parameter) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(parameter + " must be finite and greater than zero");
    }
  }

  /**
   * Validates an efficiency.
   *
   * @param value efficiency
   * @param parameter parameter name
   */
  private void validateEfficiency(double value, String parameter) {
    if (!Double.isFinite(value) || value <= 0.0 || value > 1.0) {
      throw new IllegalArgumentException(parameter + " must be finite and in (0,1]");
    }
  }

  /**
   * Compressor-train build result.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class CompressionTrain {
    private final StreamInterface outlet;

    /**
     * Creates a compression-train result.
     *
     * @param outlet aftercooler outlet
     */
    private CompressionTrain(StreamInterface outlet) {
      this.outlet = outlet;
    }
  }

  /**
   * Product-section streams exposed by the process model.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class ProductSection {
    private final StreamInterface lng;
    private final StreamInterface flashGas;

    /**
     * Creates a product-section result.
     *
     * @param lng liquid LNG product
     * @param flashGas product-flash gas
     */
    private ProductSection(StreamInterface lng, StreamInterface flashGas) {
      this.lng = lng;
      this.flashGas = flashGas;
    }
  }

  /**
   * Mutable state used while assembling a route.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private final class BuildContext {
    private final ProcessSystem process;
    private final StreamInterface feed;
    private final double feedFlowKgPerHour;
    private final List<Compressor> compressors = new ArrayList<Compressor>();
    private RefrigerationSystem propaneSystem;
    private final List<Compressor> propaneCompressors = new ArrayList<Compressor>();
    private final List<Expander> expanders = new ArrayList<Expander>();
    private final List<LNGHeatExchanger> exchangers = new ArrayList<LNGHeatExchanger>();

    /**
     * Creates a build context.
     *
     * @param process process system
     * @param feed natural-gas feed
     * @param feedFlowKgPerHour feed flow used to initialize refrigerant circulation
     */
    private BuildContext(ProcessSystem process, StreamInterface feed, double feedFlowKgPerHour) {
      this.process = process;
      this.feed = feed;
      this.feedFlowKgPerHour = feedFlowKgPerHour;
    }

    /**
     * Creates the final process model.
     *
     * @param builtCycle cycle type
     * @param product product-section streams
     * @return LNG process model
     */
    private LNGProcessModel toModel(LNGProcessCycle builtCycle, ProductSection product) {
      return new LNGProcessModel(name, builtCycle, process, feed, product.lng, product.flashGas, compressors, expanders,
          exchangers, propaneSystem, propaneCompressors);
    }
  }
}
