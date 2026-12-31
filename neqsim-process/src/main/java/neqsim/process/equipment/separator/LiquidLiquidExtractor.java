package neqsim.process.equipment.separator;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Liquid-liquid extractor for separation of components between two immiscible liquid phases.
 *
 * <p>
 * Calculates a train of equilibrium stages in counter-current flow. The feed enters stage 1 and the solvent enters the
 * last stage. The extract (solvent-rich) leaves stage 1 and the raffinate (feed-rich) leaves the last stage.
 * </p>
 *
 * <p>
 * Each stage is a rigorous flash of what enters it. The extract is the phase that is richest in the main solvent
 * component, which is the component that is most enriched in the solvent compared with the feed. All other phases
 * follow the raffinate. A stage efficiency below 1 lets that part of both inlet flows pass the stage without contact.
 * </p>
 *
 * <p>
 * All stages have the temperature of the feed, and the feed pressure minus the pressure drop. Heat of mixing and a
 * solvent with another temperature are not included.
 * </p>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * LiquidLiquidExtractor lle = new LiquidLiquidExtractor("Extractor", feedStream, solventStream);
 * lle.setNumberOfStages(3);
 * lle.run();
 *
 * StreamInterface extract = lle.getExtractStream();
 * StreamInterface raffinate = lle.getRaffinateStream();
 * </pre>
 *
 * @author NeqSim team
 * @version 1.0
 */
public class LiquidLiquidExtractor extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(LiquidLiquidExtractor.class);

  /** Largest number of rounds of stage flashes before the calculation stops with an error. */
  private static final int MAX_ITERATIONS = 200;

  /** Rounds without damping. A calculation that needs more is usually swinging between two phase splits. */
  private static final int UNDAMPED_ITERATIONS = 30;

  /** Largest accepted change of a component flow in a stage, relative to the total supply of that component. */
  private static final double FLOW_TOLERANCE = 1.0e-9;

  /**
   * Smallest accepted net transport of a component between two stages. At zero, one stage sends all of a component up
   * and the next sends all of it down, so the component can never leave.
   */
  private static final double SMALLEST_NET_TRANSPORT = 1.0e-12;

  /** Feed stream (aqueous or original phase). */
  private StreamInterface feedStream;

  /** Solvent stream (extraction solvent). */
  private StreamInterface solventStream;

  /** Extract stream (solvent-rich phase containing extracted solute). */
  private StreamInterface extractStream;

  /** Raffinate stream (feed-rich phase, depleted in solute). */
  private StreamInterface raffinateStream;

  /** Number of theoretical stages. */
  private int numberOfStages = 1;

  /** Part of the inlet flows of a stage that reaches equilibrium (0.0 to 1.0). */
  private double stageEfficiency = 1.0;

  /** Pressure drop across extractor in bar. */
  private double pressureDrop = 0.0;

  /** Residence time per stage in minutes. */
  private double residenceTimePerStage = 10.0;

  /**
   * Constructor for LiquidLiquidExtractor.
   *
   * @param name name of the extractor
   */
  public LiquidLiquidExtractor(String name) {
    super(name);
  }

  /**
   * Constructor for LiquidLiquidExtractor with feed and solvent streams.
   *
   * @param name name of the extractor
   * @param feedStream the feed stream
   * @param solventStream the solvent stream
   */
  public LiquidLiquidExtractor(String name, StreamInterface feedStream, StreamInterface solventStream) {
    super(name);
    setFeedStream(feedStream);
    setSolventStream(solventStream);
  }

  /**
   * Set the feed stream.
   *
   * @param feedStream the feed stream
   */
  public void setFeedStream(StreamInterface feedStream) {
    this.feedStream = feedStream;
    initOutletStreams();
  }

  /**
   * Set the solvent stream.
   *
   * @param solventStream the solvent stream
   */
  public void setSolventStream(StreamInterface solventStream) {
    this.solventStream = solventStream;
    initOutletStreams();
  }

  /**
   * Initialize outlet streams from feed system.
   */
  private void initOutletStreams() {
    if (feedStream != null) {
      SystemInterface sys = feedStream.getThermoSystem().clone();
      extractStream = new Stream(getName() + " extract", sys);
      raffinateStream = new Stream(getName() + " raffinate", sys.clone());
    }
  }

  /**
   * Get the feed stream.
   *
   * @return feed stream
   */
  public StreamInterface getFeedStream() {
    return feedStream;
  }

  /**
   * Get the solvent stream.
   *
   * @return solvent stream
   */
  public StreamInterface getSolventStream() {
    return solventStream;
  }

  /**
   * Get the extract stream (solvent-rich phase).
   *
   * @return extract stream
   */
  public StreamInterface getExtractStream() {
    return extractStream;
  }

  /**
   * Get the raffinate stream (feed-rich phase).
   *
   * @return raffinate stream
   */
  public StreamInterface getRaffinateStream() {
    return raffinateStream;
  }

  /** {@inheritDoc} */
  @Override
  public java.util.List<StreamInterface> getInletStreams() {
    java.util.List<StreamInterface> in = new java.util.ArrayList<>();
    if (feedStream != null) {
      in.add(feedStream);
    }
    if (solventStream != null) {
      in.add(solventStream);
    }
    return in;
  }

  /** {@inheritDoc} */
  @Override
  public java.util.List<StreamInterface> getOutletStreams() {
    java.util.List<StreamInterface> out = new java.util.ArrayList<>();
    if (extractStream != null) {
      out.add(extractStream);
    }
    if (raffinateStream != null) {
      out.add(raffinateStream);
    }
    return out;
  }

  /**
   * Set the number of theoretical stages.
   *
   * @param stages number of stages (must be at least 1)
   */
  public void setNumberOfStages(int stages) {
    if (stages < 1) {
      throw new IllegalArgumentException("Number of stages must be at least 1, got " + stages);
    }
    this.numberOfStages = stages;
  }

  /**
   * Get the number of theoretical stages.
   *
   * @return number of stages
   */
  public int getNumberOfStages() {
    return numberOfStages;
  }

  /**
   * Set the stage efficiency: the part of both inlet flows of a stage that reaches equilibrium. The rest passes the
   * stage unchanged. The value 1.0 gives ideal stages.
   *
   * @param efficiency efficiency between 0.0 and 1.0
   * @throws IllegalArgumentException if the efficiency is outside 0.0 to 1.0
   */
  public void setStageEfficiency(double efficiency) {
    if (!(efficiency >= 0.0 && efficiency <= 1.0)) {
      throw new IllegalArgumentException("Stage efficiency must be between 0 and 1, got " + efficiency);
    }
    this.stageEfficiency = efficiency;
  }

  /**
   * Get the stage efficiency.
   *
   * @return stage efficiency
   */
  public double getStageEfficiency() {
    return stageEfficiency;
  }

  /**
   * Set the pressure drop across the extractor.
   *
   * @param dP pressure drop in bar
   */
  public void setPressureDrop(double dP) {
    this.pressureDrop = dP;
  }

  /**
   * Get the pressure drop.
   *
   * @return pressure drop in bar
   */
  public double getPressureDrop() {
    return pressureDrop;
  }

  /**
   * Set residence time per stage.
   *
   * @param time residence time in minutes
   */
  public void setResidenceTimePerStage(double time) {
    this.residenceTimePerStage = time;
  }

  /**
   * Calculates gross contact-stage volume for a mixer-settler train using additive inlet liquid volumes and the
   * specified residence time per stage. Separate dispersed-phase settling and emulsion checks are required.
   *
   * @param workingFill operating liquid volume divided by gross vessel volume
   * @return required gross volume per identical contact stage, m3
   */
  public double sizeContactStageVolume(double workingFill) {
    if (!(workingFill > 0.0 && workingFill <= 1.0) || !Double.isFinite(residenceTimePerStage)
        || residenceTimePerStage <= 0.0) {
      throw new IllegalArgumentException("Positive contact time and working fill in (0,1] are required");
    }
    double combinedRate = 0.0;
    for (StreamInterface stream : new StreamInterface[] {feedStream, solventStream}) {
      if (stream == null || stream.getFluid().getNumberOfPhases() != 1 || stream.getFluid().hasPhaseType("gas")
          || !(stream.getFlowRate("m3/hr") > 0.0)) {
        throw new IllegalStateException(
            "Connected feed and solvent with positive single-liquid-phase flow are required");
      }
      combinedRate += stream.getFlowRate("m3/hr");
    }
    return combinedRate * residenceTimePerStage / (60.0 * workingFill);
  }

  /**
   * Get residence time per stage.
   *
   * @return residence time in minutes
   */
  public double getResidenceTimePerStage() {
    return residenceTimePerStage;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The calculation repeats two steps until the flows are constant. First, a flash of the inlet of every stage gives
   * the fraction of each component that goes to the extract. Then the balances of the whole train are solved exactly
   * for these fractions. The mass balance is therefore closed in every round, also with many stages.
   * </p>
   *
   * @throws IllegalStateException if a stream is missing, the outlet pressure is not positive, or the stages do not
   * converge
   */
  @Override
  public void run(UUID id) {
    if (feedStream == null || solventStream == null) {
      throw new IllegalStateException("Extractor '" + getName() + "' needs a feed stream and a solvent stream");
    }
    SystemInterface combined = mixInlets();
    int components = combined.getNumberOfComponents();
    double[] feed = new double[components];
    double[] solvent = new double[components];
    splitInletMoles(combined, feed, solvent);

    if (!(sum(solvent) > 0.0) || !(sum(feed) > 0.0)) {
      passThrough(combined, sum(solvent) > 0.0);
    } else {
      runCounterCurrentStages(combined, feed, solvent);
    }
    setCalculationIdentifier(id);
  }

  /**
   * Puts all components of feed and solvent in one fluid with the temperature and pressure of the extractor.
   *
   * @return a new fluid with all components of both inlets
   */
  private SystemInterface mixInlets() {
    double pressure = feedStream.getThermoSystem().getPressure() - pressureDrop;
    if (!(pressure > 0.0)) {
      throw new IllegalStateException("Extractor '" + getName() + "' has a pressure drop of " + pressureDrop
          + " bar, which is more than the feed pressure");
    }
    Mixer mixer = new Mixer(getName() + " inlet mixer");
    mixer.addStream(feedStream);
    mixer.addStream(solventStream);
    mixer.run();
    SystemInterface combined = mixer.getThermoSystem().clone();
    combined.setTemperature(feedStream.getThermoSystem().getTemperature());
    combined.setPressure(pressure);
    combined.setMultiPhaseCheck(true);
    return combined;
  }

  /**
   * Divides the moles of the mixture in the part from the feed and the part from the solvent.
   *
   * <p>
   * The shares are by mass and are applied to the mixture. The two parts therefore always add up to the mixture, also
   * when the mixer had to scale a pseudo-component that has another molar mass in the two inlets.
   * </p>
   *
   * @param combined mixture of both inlets
   * @param feed receives the moles from the feed
   * @param solvent receives the moles from the solvent
   */
  private void splitInletMoles(SystemInterface combined, double[] feed, double[] solvent) {
    for (int i = 0; i < feed.length; i++) {
      String component = combined.getComponent(i).getComponentName();
      double fromFeed = componentMass(feedStream.getThermoSystem(), component);
      double fromSolvent = componentMass(solventStream.getThermoSystem(), component);
      double total = combined.getComponent(i).getNumberOfmoles();
      double feedShare = fromFeed + fromSolvent > 0.0 ? fromFeed / (fromFeed + fromSolvent) : 0.0;
      feed[i] = total * feedShare;
      solvent[i] = total * (1.0 - feedShare);
    }
  }

  /**
   * Mass of one component in a fluid.
   *
   * @param fluid fluid to look in
   * @param component component name
   * @return mass flow in kg/s, zero if the fluid does not have the component
   */
  private static double componentMass(SystemInterface fluid, String component) {
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      if (fluid.getComponent(i).getComponentName().equals(component)) {
        return fluid.getComponent(i).getNumberOfmoles() * fluid.getComponent(i).getMolarMass();
      }
    }
    return 0.0;
  }

  /**
   * Sends everything to one outlet when one of the inlets has no flow.
   *
   * @param combined mixture of both inlets
   * @param isSolvent true if the flow is solvent, which leaves as extract
   */
  private void passThrough(SystemInterface combined, boolean isSolvent) {
    logger.warn("Extractor '{}' has no {} flow, so nothing is extracted", getName(), isSolvent ? "feed" : "solvent");
    SystemInterface flowing = combined.clone();
    if (flowing.getTotalNumberOfMoles() > 0.0) {
      new ThermodynamicOperations(flowing).TPflash();
      flowing.initProperties();
    }
    SystemInterface empty = combined.getEmptySystemClone();
    extractStream.setThermoSystem(isSolvent ? flowing : empty);
    raffinateStream.setThermoSystem(isSolvent ? empty : flowing);
  }

  /**
   * Solves the stages and sets the two outlet streams.
   *
   * @param combined mixture of both inlets at extractor conditions
   * @param feed moles of each component in the feed
   * @param solvent moles of each component in the solvent
   */
  private void runCounterCurrentStages(SystemInterface combined, double[] feed, double[] solvent) {
    int solventKey = findMainSolventComponent(feed, solvent);
    // A stage without two phases is counted as extract when it is more like the solvent than like the feed.
    double keyLimit = 0.5 * (feed[solventKey] / sum(feed) + solvent[solventKey] / sum(solvent));

    double[][] stageInlet = new double[numberOfStages][];
    for (int stage = 0; stage < numberOfStages; stage++) {
      stageInlet[stage] = add(feed, solvent);
    }
    double[][] toExtract = new double[numberOfStages][];
    double[][] extract = new double[numberOfStages + 1][feed.length];
    double[][] raffinate = new double[numberOfStages + 1][feed.length];
    StageFlash first = null;
    StageFlash last = null;

    boolean converged = false;
    for (int iteration = 0; iteration < MAX_ITERATIONS && !converged; iteration++) {
      for (int stage = 0; stage < numberOfStages; stage++) {
        // All stages have the same inlet in the first round, so one flash is enough.
        boolean sameAsFirst = iteration == 0 && stage > 0;
        StageFlash flash = sameAsFirst ? first : new StageFlash(combined, stageInlet[stage], solventKey, keyLimit);
        first = stage == 0 ? flash : first;
        last = flash;
        toExtract[stage] = iteration < UNDAMPED_ITERATIONS ? flash.toExtract
            : average(toExtract[stage], flash.toExtract);
      }
      solveBalances(feed, solvent, toExtract, extract, raffinate);
      converged = updateStageInlets(feed, solvent, extract, raffinate, stageInlet);
    }
    if (!converged) {
      throw notConverged();
    }
    if (first.fluid.getNumberOfPhases() < 2 && last.fluid.getNumberOfPhases() < 2) {
      logger.warn("Extractor '{}' has only one phase, so feed and solvent are not separated", getName());
    }
    extractStream.setThermoSystem(createOutlet(first, first.extractPhase, extract[0]));
    raffinateStream.setThermoSystem(createOutlet(last, last.raffinatePhase, raffinate[numberOfStages]));
  }

  /**
   * Makes the error for a train without a stable solution.
   *
   * @return exception with a hint for the user
   */
  private IllegalStateException notConverged() {
    return new IllegalStateException("Extractor '" + getName() + "' with " + numberOfStages
        + " stages did not converge. Feed and solvent are probably close to fully miscible. Check the solvent flow, "
        + "the temperature and the thermodynamic model.");
  }

  /**
   * Finds the component that marks the solvent phase: the one with the largest increase in mole fraction from feed to
   * solvent.
   *
   * @param feed moles of each component in the feed
   * @param solvent moles of each component in the solvent
   * @return component index
   */
  private static int findMainSolventComponent(double[] feed, double[] solvent) {
    double feedTotal = sum(feed);
    double solventTotal = sum(solvent);
    int key = 0;
    double largest = Double.NEGATIVE_INFINITY;
    for (int i = 0; i < feed.length; i++) {
      double enrichment = solvent[i] / solventTotal - feed[i] / feedTotal;
      if (enrichment > largest) {
        largest = enrichment;
        key = i;
      }
    }
    return key;
  }

  /**
   * Solves the component balances of the train for known splits in the stages.
   *
   * <p>
   * Stage n receives raffinate R(n-1) and extract E(n+1). The part p of this inlet goes to E(n) and r to R(n), and the
   * part b passes without contact:
   * </p>
   *
   * <pre>
   * E(n) = p (R(n-1) + E(n+1)) + b E(n+1)
   * R(n) = r (R(n-1) + E(n+1)) + b R(n-1)
   * </pre>
   *
   * <p>
   * The equations are linear for each component. Going forward from the feed, the raffinate from every stage is written
   * as R(n) = constant + slope E(n+1). The solvent E(N+1) is known, so going backward gives all flows. This is the
   * Thomas algorithm, and it needs no iteration.
   * </p>
   *
   * @param feed moles of each component in the feed
   * @param solvent moles of each component in the solvent
   * @param toExtract fraction of each component that goes to the extract in each stage
   * @param extract receives E, where index n is the extract from stage n + 1 and the last index is the solvent
   * @param raffinate receives R, where index 0 is the feed and index n is the raffinate from stage n
   */
  private void solveBalances(double[] feed, double[] solvent, double[][] toExtract, double[][] extract,
      double[][] raffinate) {
    double bypass = 1.0 - stageEfficiency;
    double[] constant = new double[numberOfStages + 1];
    double[] slope = new double[numberOfStages + 1];
    for (int i = 0; i < feed.length; i++) {
      constant[0] = feed[i];
      slope[0] = 0.0;
      for (int n = 1; n <= numberOfStages; n++) {
        double p = stageEfficiency * toExtract[n - 1][i];
        double r = stageEfficiency - p;
        double denominator = 1.0 - p * slope[n - 1];
        if (!(denominator > SMALLEST_NET_TRANSPORT)) {
          throw notConverged();
        }
        double extractConstant = p * constant[n - 1] / denominator;
        double extractSlope = (p + bypass) / denominator;
        constant[n] = (r + bypass) * (constant[n - 1] + slope[n - 1] * extractConstant);
        slope[n] = (r + bypass) * slope[n - 1] * extractSlope + r;
      }
      extract[numberOfStages][i] = solvent[i];
      raffinate[0][i] = feed[i];
      for (int n = numberOfStages; n >= 1; n--) {
        double p = stageEfficiency * toExtract[n - 1][i];
        double fromSolventSide = extract[n][i];
        raffinate[n][i] = constant[n] + slope[n] * fromSolventSide;
        extract[n - 1][i] = (p * constant[n - 1] + (p + bypass) * fromSolventSide) / (1.0 - p * slope[n - 1]);
      }
    }
  }

  /**
   * Calculates the inlet of every stage from the new flows and checks if it is still the inlet that was flashed.
   *
   * @param feed moles of each component in the feed
   * @param solvent moles of each component in the solvent
   * @param extract extract flows, see solveBalances
   * @param raffinate raffinate flows, see solveBalances
   * @param stageInlet inlet moles of each stage; replaced by the new values
   * @return true if no component flow in any stage changed more than the tolerance
   */
  private boolean updateStageInlets(double[] feed, double[] solvent, double[][] extract, double[][] raffinate,
      double[][] stageInlet) {
    boolean unchanged = true;
    for (int stage = 0; stage < numberOfStages; stage++) {
      double[] inlet = add(raffinate[stage], extract[stage + 1]);
      for (int i = 0; i < inlet.length; i++) {
        double change = Math.abs(inlet[i] - stageInlet[stage][i]);
        // The comparison is written so that NaN counts as a change.
        unchanged &= change <= FLOW_TOLERANCE * (feed[i] + solvent[i]);
      }
      stageInlet[stage] = inlet;
    }
    return unchanged;
  }

  /**
   * Makes the fluid of an outlet stream.
   *
   * @param stage flash of the stage that the stream leaves
   * @param phase number of the phase that is the outlet, or -1 if it is not one single phase
   * @param moles calculated outlet moles of each component
   * @return independent outlet fluid with physical properties
   */
  private SystemInterface createOutlet(StageFlash stage, int phase, double[] moles) {
    if (!(sum(moles) > 0.0)) {
      return stage.fluid.getEmptySystemClone();
    }
    SystemInterface outlet;
    if (phase >= 0 && stageEfficiency == 1.0) {
      outlet = stage.fluid.phaseToSystem(phase);
    } else {
      // Several phases, or a phase mixed with the flow that passed the stage without contact.
      outlet = stage.fluid.clone();
      outlet.setMolarFlowRates(moles);
      new ThermodynamicOperations(outlet).TPflash();
    }
    outlet.initProperties();
    return outlet;
  }

  /**
   * Sum of all elements.
   *
   * @param values values to add
   * @return the sum
   */
  private static double sum(double[] values) {
    double total = 0.0;
    for (double value : values) {
      total += value;
    }
    return total;
  }

  /**
   * Adds two arrays element by element.
   *
   * @param a first array
   * @param b second array
   * @return new array with the sums
   */
  private static double[] add(double[] a, double[] b) {
    double[] result = new double[a.length];
    for (int i = 0; i < a.length; i++) {
      result[i] = a[i] + b[i];
    }
    return result;
  }

  /**
   * Mean of two arrays element by element. Used as damping.
   *
   * @param a first array
   * @param b second array
   * @return new array with the mean values
   */
  private static double[] average(double[] a, double[] b) {
    double[] result = new double[a.length];
    for (int i = 0; i < a.length; i++) {
      result[i] = 0.5 * (a[i] + b[i]);
    }
    return result;
  }

  /** Equilibrium of the total inlet of one stage. */
  private static final class StageFlash {
    /** Flashed fluid. */
    private final SystemInterface fluid;
    /** Number of the extract phase, or -1 if there is none. */
    private final int extractPhase;
    /** Number of the raffinate phase, or -1 if there is none or more than one. */
    private final int raffinatePhase;
    /** Fraction of each component that goes to the extract. */
    private final double[] toExtract;

    /**
     * Flashes the inlet of a stage and finds the extract phase.
     *
     * @param template fluid with the right model, temperature and pressure
     * @param inletMoles moles of each component into the stage
     * @param solventKey index of the main solvent component
     * @param keyLimit mole fraction of the main solvent component above which a single phase is extract
     */
    private StageFlash(SystemInterface template, double[] inletMoles, int solventKey, double keyLimit) {
      fluid = template.clone();
      fluid.setMolarFlowRates(inletMoles);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.init(1);

      int phases = fluid.getNumberOfPhases();
      int richest = 0;
      for (int phase = 1; phase < phases; phase++) {
        if (fluid.getPhase(phase).getComponent(solventKey).getx() > fluid.getPhase(richest).getComponent(solventKey)
            .getx()) {
          richest = phase;
        }
      }
      boolean hasExtract = phases > 1 || fluid.getPhase(0).getComponent(solventKey).getx() > keyLimit;
      extractPhase = hasExtract ? richest : -1;
      if (phases == 2) {
        raffinatePhase = 1 - richest;
      } else {
        raffinatePhase = hasExtract ? -1 : 0;
      }
      toExtract = calculateSplit(inletMoles);
    }

    /**
     * Fraction of each component that is in the extract phase.
     *
     * @param inletMoles moles of each component into the stage
     * @return fractions from 0 to 1
     */
    private double[] calculateSplit(double[] inletMoles) {
      double[] split = new double[inletMoles.length];
      if (extractPhase < 0) {
        return split;
      }
      PhaseInterface extract = fluid.getPhase(extractPhase);
      for (int i = 0; i < split.length; i++) {
        if (inletMoles[i] > 0.0) {
          double fraction = extract.getComponent(i).getNumberOfMolesInPhase() / inletMoles[i];
          split[i] = Math.min(1.0, Math.max(0.0, fraction));
        }
      }
      return split;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return new com.google.gson.GsonBuilder().serializeSpecialFloatingPointValues().create().toJson(toMap());
  }

  /**
   * Get a map representation of the extractor.
   *
   * @return map of properties
   */
  private Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("name", getName());
    map.put("type", "LiquidLiquidExtractor");
    map.put("numberOfStages", numberOfStages);
    map.put("stageEfficiency", stageEfficiency);
    map.put("pressureDrop_bar", pressureDrop);
    map.put("residenceTimePerStage_min", residenceTimePerStage);
    return map;
  }
}
