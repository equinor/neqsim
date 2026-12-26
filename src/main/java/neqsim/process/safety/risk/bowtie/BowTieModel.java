package neqsim.process.safety.risk.bowtie;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import com.google.gson.GsonBuilder;
import neqsim.process.safety.risk.sis.SafetyInstrumentedFunction;

/**
 * Bow-Tie Model representing hazard, threats, consequences, and barriers.
 *
 * <p>
 * A bow-tie model visualizes the relationship between causes (threats), a central hazardous event (top event), and
 * potential outcomes (consequences), along with the preventive and mitigating barriers in place.
 * </p>
 *
 * <p>
 * {@link #calculateRisk()} follows each path through the diagram. A threat gets credit only for the prevention barriers
 * linked to it, and a consequence only for the mitigation barriers linked to it. A barrier without any link is counted
 * on every path of its side. {@link #getCalculationNotes()} lists these barriers, because the credit is an assumption.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public class BowTieModel implements Serializable {

  private static final long serialVersionUID = 1000L;

  /** Hazard identifier. */
  private String hazardId;

  /** Hazard description (top event). */
  private String hazardDescription;

  /** Hazard type. */
  private String hazardType;

  /** Threats (causes). */
  private List<Threat> threats;

  /** Consequences. */
  private List<Consequence> consequences;

  /** Barriers. */
  private List<Barrier> barriers;

  /** Calculated unmitigated frequency. */
  private double unmitigatedFrequency;

  /** Calculated mitigated frequency. */
  private double mitigatedFrequency;

  /** Maximum consequence severity. */
  private int maxSeverity;

  /** Mitigated frequency for each threat ID from the last calculation, in events per year. */
  private Map<String, Double> threatFrequencies = new LinkedHashMap<>();

  /** Frequency for each consequence ID from the last calculation, in events per year. */
  private Map<String, Double> consequenceFrequencies = new LinkedHashMap<>();

  /** Assumptions and missing data from the last calculation. */
  private List<String> calculationNotes = new ArrayList<>();

  /**
   * Barrier type enumeration.
   */
  public enum BarrierType {
    PREVENTION, MITIGATION, BOTH
  }

  /**
   * Threat (cause) leading to hazard.
   */
  public static class Threat implements Serializable {
    private static final long serialVersionUID = 1L;

    private String id;
    private String description;
    private double frequency;
    private List<String> linkedBarrierIds;
    private boolean active = true;
    private boolean placeholder = false;

    /**
     * Creates a threat.
     *
     * @param id threat identifier
     * @param description threat description
     * @param frequency frequency in events per year, zero or higher
     * @throws IllegalArgumentException if the frequency is negative or not a finite number
     */
    public Threat(String id, String description, double frequency) {
      this.id = id;
      this.description = description;
      this.frequency = requireFrequency(id, frequency);
      this.linkedBarrierIds = new ArrayList<>();
    }

    public String getId() {
      return id;
    }

    public String getDescription() {
      return description;
    }

    public double getFrequency() {
      return frequency;
    }

    /**
     * Sets the frequency. The value then counts as the user's own value and no longer as a placeholder.
     *
     * @param frequency frequency in events per year, zero or higher
     * @throws IllegalArgumentException if the frequency is negative or not a finite number
     */
    public void setFrequency(double frequency) {
      this.frequency = requireFrequency(id, frequency);
      this.placeholder = false;
    }

    /**
     * Tells whether the frequency is a placeholder that must be replaced before a result can be calculated.
     *
     * @return true if the frequency is a placeholder
     */
    public boolean isPlaceholder() {
      return placeholder;
    }

    /**
     * Marks the frequency as a placeholder, or accepts it as an own value.
     *
     * @param placeholder true if the frequency is a placeholder
     */
    public void setPlaceholder(boolean placeholder) {
      this.placeholder = placeholder;
    }

    public List<String> getLinkedBarrierIds() {
      return linkedBarrierIds;
    }

    public void linkBarrier(String barrierId) {
      linkedBarrierIds.add(barrierId);
    }

    public boolean isActive() {
      return active;
    }

    public void setActive(boolean active) {
      this.active = active;
    }

    public Map<String, Object> toMap() {
      Map<String, Object> map = new HashMap<>();
      map.put("id", id);
      map.put("description", description);
      map.put("frequency", frequency);
      map.put("placeholder", placeholder);
      map.put("linkedBarriers", linkedBarrierIds);
      map.put("active", active);
      return map;
    }
  }

  /**
   * Consequence of hazard realization.
   */
  public static class Consequence implements Serializable {
    private static final long serialVersionUID = 1L;

    private String id;
    private String description;
    private int severity;
    private String category;
    private double probability;
    private List<String> linkedBarrierIds;
    private boolean placeholder = false;

    public Consequence(String id, String description, int severity) {
      this.id = id;
      this.description = description;
      this.severity = severity;
      this.probability = 1.0;
      this.linkedBarrierIds = new ArrayList<>();
    }

    public String getId() {
      return id;
    }

    public String getDescription() {
      return description;
    }

    public int getSeverity() {
      return severity;
    }

    /**
     * Sets the severity. The value then counts as the user's own value and no longer as a placeholder.
     *
     * @param severity severity class
     */
    public void setSeverity(int severity) {
      this.severity = severity;
      this.placeholder = false;
    }

    /**
     * Tells whether the severity is a placeholder.
     *
     * @return true if the severity is a placeholder
     */
    public boolean isPlaceholder() {
      return placeholder;
    }

    /**
     * Marks the severity as a placeholder, or accepts it as an own value.
     *
     * @param placeholder true if the severity is a placeholder
     */
    public void setPlaceholder(boolean placeholder) {
      this.placeholder = placeholder;
    }

    public String getCategory() {
      return category;
    }

    public void setCategory(String category) {
      this.category = category;
    }

    public double getProbability() {
      return probability;
    }

    /**
     * Sets the probability of this consequence when the top event has happened and no mitigation barrier works.
     *
     * @param probability conditional probability from 0 to 1
     * @throws IllegalArgumentException if the probability is outside 0 to 1
     */
    public void setProbability(double probability) {
      this.probability = requireProbability("Probability of consequence " + id, probability);
    }

    public List<String> getLinkedBarrierIds() {
      return linkedBarrierIds;
    }

    public void linkBarrier(String barrierId) {
      linkedBarrierIds.add(barrierId);
    }

    public Map<String, Object> toMap() {
      Map<String, Object> map = new HashMap<>();
      map.put("id", id);
      map.put("description", description);
      map.put("severity", severity);
      map.put("placeholder", placeholder);
      map.put("category", category);
      map.put("probability", probability);
      map.put("linkedBarriers", linkedBarrierIds);
      return map;
    }
  }

  /**
   * Barrier (prevention or mitigation).
   */
  public static class Barrier implements Serializable {
    private static final long serialVersionUID = 1L;

    private String id;
    private String description;
    private BarrierType barrierType;
    private double pfd;
    private double effectiveness;
    private boolean functional = true;
    private SafetyInstrumentedFunction sif;
    private String owner;
    private String verificationStatus;
    private boolean placeholder = false;

    /**
     * Creates a prevention barrier. Use {@link #setBarrierType(BarrierType)} for a barrier that acts after the top
     * event.
     *
     * @param id barrier identifier
     * @param description barrier description
     * @param pfd probability of failure on demand, from 0 to 1
     * @throws IllegalArgumentException if the PFD is outside 0 to 1
     */
    public Barrier(String id, String description, double pfd) {
      this.id = id;
      this.description = description;
      this.pfd = requireProbability("PFD of barrier " + id, pfd);
      this.effectiveness = 1.0 - pfd;
      this.barrierType = BarrierType.PREVENTION;
    }

    public String getId() {
      return id;
    }

    public String getDescription() {
      return description;
    }

    public BarrierType getBarrierType() {
      return barrierType;
    }

    public void setBarrierType(BarrierType type) {
      this.barrierType = type;
    }

    public double getPfd() {
      return pfd;
    }

    /**
     * Sets the probability of failure on demand. The value then counts as the user's own value and no longer as a
     * placeholder.
     *
     * @param pfd probability of failure on demand, from 0 to 1
     * @throws IllegalArgumentException if the PFD is outside 0 to 1
     */
    public void setPfd(double pfd) {
      this.pfd = requireProbability("PFD of barrier " + id, pfd);
      this.effectiveness = 1.0 - pfd;
      this.placeholder = false;
    }

    /**
     * Tells whether the PFD is a placeholder that must be replaced before a result can be calculated.
     *
     * @return true if the PFD is a placeholder
     */
    public boolean isPlaceholder() {
      return placeholder;
    }

    /**
     * Marks the PFD as a placeholder, or accepts it as an own value.
     *
     * @param placeholder true if the PFD is a placeholder
     */
    public void setPlaceholder(boolean placeholder) {
      this.placeholder = placeholder;
    }

    public double getEffectiveness() {
      return effectiveness;
    }

    public boolean isFunctional() {
      return functional;
    }

    public void setFunctional(boolean functional) {
      this.functional = functional;
    }

    public SafetyInstrumentedFunction getSif() {
      return sif;
    }

    /**
     * Sets the safety instrumented function behind this barrier and takes over its average PFD.
     *
     * @param sif safety instrumented function, or null to remove it and keep the present PFD
     * @throws IllegalArgumentException if the PFD of the function is outside 0 to 1
     */
    public void setSif(SafetyInstrumentedFunction sif) {
      if (sif != null) {
        setPfd(sif.getPfdAvg());
      }
      this.sif = sif;
    }

    public String getOwner() {
      return owner;
    }

    public void setOwner(String owner) {
      this.owner = owner;
    }

    public String getVerificationStatus() {
      return verificationStatus;
    }

    public void setVerificationStatus(String status) {
      this.verificationStatus = status;
    }

    public double getRRF() {
      return pfd > 0 ? 1.0 / pfd : Double.POSITIVE_INFINITY;
    }

    public Map<String, Object> toMap() {
      Map<String, Object> map = new HashMap<>();
      map.put("id", id);
      map.put("description", description);
      map.put("barrierType", barrierType.name());
      map.put("pfd", pfd);
      map.put("placeholder", placeholder);
      map.put("effectiveness", effectiveness);
      map.put("rrf", nullIfNotCalculated(getRRF()));
      map.put("functional", functional);
      if (sif != null) {
        map.put("sifName", sif.getName());
        map.put("sil", sif.getSil());
      }
      map.put("owner", owner);
      map.put("verificationStatus", verificationStatus);
      return map;
    }
  }

  /**
   * Creates a bow-tie model.
   *
   * @param hazardId hazard identifier
   * @param hazardDescription hazard description
   */
  public BowTieModel(String hazardId, String hazardDescription) {
    this.hazardId = hazardId;
    this.hazardDescription = hazardDescription;
    this.threats = new ArrayList<>();
    this.consequences = new ArrayList<>();
    this.barriers = new ArrayList<>();
  }

  /**
   * Checks a frequency.
   *
   * @param id threat identifier for the message
   * @param frequency frequency in events per year
   * @return the same frequency
   * @throws IllegalArgumentException if the frequency is negative or not a finite number
   */
  private static double requireFrequency(String id, double frequency) {
    if (!(frequency >= 0.0) || Double.isInfinite(frequency)) {
      throw new IllegalArgumentException(
          "Frequency of threat " + id + " must be a finite number of zero or higher, but is " + frequency);
    }
    return frequency;
  }

  /**
   * Checks a probability.
   *
   * @param name name of the value for the message
   * @param probability value to check
   * @return the same probability
   * @throws IllegalArgumentException if the value is outside 0 to 1 or not a number
   */
  private static double requireProbability(String name, double probability) {
    if (!(probability >= 0.0 && probability <= 1.0)) {
      throw new IllegalArgumentException(name + " must be from 0 to 1, but is " + probability);
    }
    return probability;
  }

  /**
   * Adds a threat.
   *
   * @param threat threat to add
   * @throws IllegalArgumentException if the model already has a threat with this ID
   */
  public void addThreat(Threat threat) {
    if (findThreat(threat.getId()) != null) {
      throw new IllegalArgumentException("The bow-tie already has a threat with ID " + threat.getId());
    }
    threats.add(threat);
  }

  /**
   * Adds a consequence.
   *
   * @param consequence consequence to add
   * @throws IllegalArgumentException if the model already has a consequence with this ID
   */
  public void addConsequence(Consequence consequence) {
    if (findConsequence(consequence.getId()) != null) {
      throw new IllegalArgumentException("The bow-tie already has a consequence with ID " + consequence.getId());
    }
    consequences.add(consequence);
  }

  /**
   * Adds a barrier.
   *
   * @param barrier barrier to add
   * @throws IllegalArgumentException if the model already has a barrier with this ID, which would count it twice
   */
  public void addBarrier(Barrier barrier) {
    if (findBarrier(barrier.getId()) != null) {
      throw new IllegalArgumentException("The bow-tie already has a barrier with ID " + barrier.getId());
    }
    barriers.add(barrier);
  }

  /**
   * Finds a threat.
   *
   * @param threatId threat ID
   * @return the threat, or null if the model does not have it
   */
  private Threat findThreat(String threatId) {
    for (Threat threat : threats) {
      if (Objects.equals(threat.getId(), threatId)) {
        return threat;
      }
    }
    return null;
  }

  /**
   * Finds a consequence.
   *
   * @param consequenceId consequence ID
   * @return the consequence, or null if the model does not have it
   */
  private Consequence findConsequence(String consequenceId) {
    for (Consequence consequence : consequences) {
      if (Objects.equals(consequence.getId(), consequenceId)) {
        return consequence;
      }
    }
    return null;
  }

  /**
   * Finds a barrier.
   *
   * @param barrierId barrier ID
   * @return the barrier, or null if the model does not have it
   */
  private Barrier findBarrier(String barrierId) {
    for (Barrier barrier : barriers) {
      if (Objects.equals(barrier.getId(), barrierId)) {
        return barrier;
      }
    }
    return null;
  }

  /**
   * Links a barrier to a threat. The barrier then reduces only the threats it is linked to.
   *
   * @param threatId threat ID
   * @param barrierId barrier ID
   * @throws IllegalArgumentException if the model does not have the threat or the barrier
   */
  public void linkBarrierToThreat(String threatId, String barrierId) {
    Threat threat = findThreat(threatId);
    if (threat == null) {
      throw new IllegalArgumentException("Unknown threat " + threatId + ". Add it before the link.");
    }
    requireBarrier(barrierId);
    threat.linkBarrier(barrierId);
  }

  /**
   * Links a barrier to a consequence. The barrier then reduces only the consequences it is linked to.
   *
   * @param consequenceId consequence ID
   * @param barrierId barrier ID
   * @throws IllegalArgumentException if the model does not have the consequence or the barrier
   */
  public void linkBarrierToConsequence(String consequenceId, String barrierId) {
    Consequence consequence = findConsequence(consequenceId);
    if (consequence == null) {
      throw new IllegalArgumentException("Unknown consequence " + consequenceId + ". Add it before the link.");
    }
    requireBarrier(barrierId);
    consequence.linkBarrier(barrierId);
  }

  /**
   * Checks that the model has a barrier.
   *
   * @param barrierId barrier ID
   * @throws IllegalArgumentException if the model does not have the barrier
   */
  private void requireBarrier(String barrierId) {
    if (findBarrier(barrierId) == null) {
      throw new IllegalArgumentException("Unknown barrier " + barrierId + ". Add it before the link.");
    }
  }

  /**
   * Calculates the frequencies of this bow-tie, in events per year.
   *
   * <p>
   * Each path is calculated by itself and the paths are then added:
   * </p>
   *
   * <ul>
   * <li>top event: sum over the active threats of the threat frequency times the PFD of each working prevention barrier
   * that acts on that threat;</li>
   * <li>consequence: the same sum, where each path is also multiplied by the PFD of each working mitigation barrier
   * that acts on the consequence, and by the probability of the consequence.</li>
   * </ul>
   *
   * <p>
   * A barrier acts where it is linked. A barrier without any link acts on every path of its side. A barrier of type
   * {@link BarrierType#BOTH} counts once on a path, because a barrier that failed before the top event can not be
   * expected to work after it. A result that needs a placeholder value is NaN. {@link #getCalculationNotes()} explains
   * both cases.
   * </p>
   *
   * @throws IllegalStateException if a threat or consequence is linked to a barrier that the model does not have
   */
  public void calculateRisk() {
    Set<String> linkedBarrierIds = collectLinkedBarrierIds();

    // First side of the diagram: from each threat to the top event.
    Map<Threat, List<Barrier>> actingBarriers = new LinkedHashMap<>();
    Map<String, Double> newThreatFrequencies = new LinkedHashMap<>();
    double unmitigated = 0.0;
    double mitigated = 0.0;
    for (Threat threat : threats) {
      double frequency = 0.0;
      if (threat.isActive()) {
        List<Barrier> acting = findActingBarriers(getPreventionBarriers(), threat.getLinkedBarrierIds(),
            linkedBarrierIds);
        actingBarriers.put(threat, acting);
        frequency = ownFrequency(threat) * productOfPfd(acting);
        unmitigated += ownFrequency(threat);
      }
      newThreatFrequencies.put(threat.getId(), frequency);
      mitigated += frequency;
    }

    // Second side: from each threat, through the top event, to each consequence.
    Map<String, Double> newConsequenceFrequencies = new LinkedHashMap<>();
    int highestSeverity = 0;
    for (Consequence consequence : consequences) {
      List<Barrier> mitigating = findActingBarriers(getMitigationBarriers(), consequence.getLinkedBarrierIds(),
          linkedBarrierIds);
      double frequency = 0.0;
      for (Map.Entry<Threat, List<Barrier>> path : actingBarriers.entrySet()) {
        // The set removes a barrier that is already counted between the threat and the top event.
        Set<Barrier> onPath = new LinkedHashSet<>(path.getValue());
        onPath.addAll(mitigating);
        frequency += ownFrequency(path.getKey()) * productOfPfd(onPath);
      }
      newConsequenceFrequencies.put(consequence.getId(), frequency * consequence.getProbability());
      highestSeverity = Math.max(highestSeverity, consequence.getSeverity());
    }

    unmitigatedFrequency = unmitigated;
    mitigatedFrequency = mitigated;
    threatFrequencies = newThreatFrequencies;
    consequenceFrequencies = newConsequenceFrequencies;
    maxSeverity = highestSeverity;
    calculationNotes = createCalculationNotes(linkedBarrierIds);
  }

  /**
   * Collects the barriers that have at least one link, on either side, and checks that they exist.
   *
   * <p>
   * An unknown ID must stop the calculation. With a misspelled ID the real barrier would have no link and get credit on
   * every path.
   * </p>
   *
   * @return IDs of all linked barriers
   * @throws IllegalStateException if a linked barrier is not in the model
   */
  private Set<String> collectLinkedBarrierIds() {
    Set<String> linkedBarrierIds = new HashSet<>();
    for (Threat threat : threats) {
      requireLinkedBarriers("Threat " + threat.getId(), threat.getLinkedBarrierIds());
      linkedBarrierIds.addAll(threat.getLinkedBarrierIds());
    }
    for (Consequence consequence : consequences) {
      requireLinkedBarriers("Consequence " + consequence.getId(), consequence.getLinkedBarrierIds());
      linkedBarrierIds.addAll(consequence.getLinkedBarrierIds());
    }
    return linkedBarrierIds;
  }

  /**
   * Checks that linked barriers are in the model.
   *
   * @param owner threat or consequence for the message
   * @param barrierIds linked barrier IDs
   * @throws IllegalStateException if a barrier is not in the model
   */
  private void requireLinkedBarriers(String owner, List<String> barrierIds) {
    for (String barrierId : barrierIds) {
      if (findBarrier(barrierId) == null) {
        throw new IllegalStateException(
            owner + " is linked to barrier " + barrierId + ", which the bow-tie does not have");
      }
    }
  }

  /**
   * Selects the working barriers that act on one threat or one consequence.
   *
   * @param candidates barriers on this side of the diagram
   * @param ownLinks barrier IDs linked to the threat or consequence
   * @param linkedBarrierIds barrier IDs with a link anywhere in the diagram
   * @return working barriers that are linked here, or have no link at all
   */
  private static List<Barrier> findActingBarriers(List<Barrier> candidates, List<String> ownLinks,
      Set<String> linkedBarrierIds) {
    List<Barrier> acting = new ArrayList<>();
    for (Barrier barrier : candidates) {
      boolean acts = ownLinks.contains(barrier.getId()) || !linkedBarrierIds.contains(barrier.getId());
      if (acts && barrier.isFunctional()) {
        acting.add(barrier);
      }
    }
    return acting;
  }

  /**
   * Gets the frequency of a threat for the calculation.
   *
   * @param threat the threat
   * @return frequency in events per year, or NaN if it is only a placeholder
   */
  private static double ownFrequency(Threat threat) {
    return threat.isPlaceholder() ? Double.NaN : threat.getFrequency();
  }

  /**
   * Multiplies the PFD of barriers in series.
   *
   * @param acting barriers on one path
   * @return probability that all of them fail, or NaN if one of the values is only a placeholder
   */
  private static double productOfPfd(Collection<Barrier> acting) {
    double product = 1.0;
    for (Barrier barrier : acting) {
      product *= barrier.isPlaceholder() ? Double.NaN : barrier.getPfd();
    }
    return product;
  }

  /**
   * Writes the assumptions and missing data behind the result as plain text.
   *
   * @param linkedBarrierIds barrier IDs with a link anywhere in the diagram
   * @return notes, empty if there is nothing to tell
   */
  private List<String> createCalculationNotes(Set<String> linkedBarrierIds) {
    List<String> placeholders = new ArrayList<>();
    for (Threat threat : threats) {
      if (threat.isActive() && threat.isPlaceholder()) {
        placeholders.add(threat.getId());
      }
    }
    List<String> withoutLink = new ArrayList<>();
    List<String> onWrongSide = new ArrayList<>();
    for (Barrier barrier : barriers) {
      if (!barrier.isFunctional()) {
        continue;
      }
      if (barrier.isPlaceholder()) {
        placeholders.add(barrier.getId());
      }
      if (!linkedBarrierIds.contains(barrier.getId())) {
        withoutLink.add(barrier.getId());
      } else if (isLinkedOnlyToOtherSide(barrier)) {
        onWrongSide.add(barrier.getId());
      }
    }

    List<String> placeholderSeverities = new ArrayList<>();
    for (Consequence consequence : consequences) {
      if (consequence.isPlaceholder()) {
        placeholderSeverities.add(consequence.getId());
      }
    }

    List<String> notes = new ArrayList<>();
    if (!placeholders.isEmpty()) {
      notes.add("Placeholder values, set own values to get a frequency: " + String.join(", ", placeholders));
    }
    if (!placeholderSeverities.isEmpty()) {
      notes.add("Placeholder severity: " + String.join(", ", placeholderSeverities));
    }
    if (!withoutLink.isEmpty()) {
      notes.add("Barriers without a link, counted on every path of their side: " + String.join(", ", withoutLink));
    }
    if (!onWrongSide.isEmpty()) {
      notes.add("Barriers linked only to the side where their type does not act, not counted: "
          + String.join(", ", onWrongSide));
    }
    return notes;
  }

  /**
   * Finds a barrier whose links and type do not fit, such as a prevention barrier linked only to a consequence.
   *
   * @param barrier barrier with at least one link
   * @return true if no link is on the side where the barrier acts
   */
  private boolean isLinkedOnlyToOtherSide(Barrier barrier) {
    if (barrier.getBarrierType() == BarrierType.BOTH) {
      return false;
    }
    if (barrier.getBarrierType() == BarrierType.PREVENTION) {
      return threats.stream().noneMatch(threat -> threat.getLinkedBarrierIds().contains(barrier.getId()));
    }
    return consequences.stream().noneMatch(consequence -> consequence.getLinkedBarrierIds().contains(barrier.getId()));
  }

  /**
   * Gets prevention barriers.
   *
   * @return list of prevention barriers
   */
  public List<Barrier> getPreventionBarriers() {
    List<Barrier> prevention = new ArrayList<>();
    for (Barrier barrier : barriers) {
      if (barrier.getBarrierType() == BarrierType.PREVENTION || barrier.getBarrierType() == BarrierType.BOTH) {
        prevention.add(barrier);
      }
    }
    return prevention;
  }

  /**
   * Gets mitigation barriers.
   *
   * @return list of mitigation barriers
   */
  public List<Barrier> getMitigationBarriers() {
    List<Barrier> mitigation = new ArrayList<>();
    for (Barrier barrier : barriers) {
      if (barrier.getBarrierType() == BarrierType.MITIGATION || barrier.getBarrierType() == BarrierType.BOTH) {
        mitigation.add(barrier);
      }
    }
    return mitigation;
  }

  /**
   * Gets total risk reduction factor, which is the unmitigated frequency divided by the mitigated frequency.
   *
   * @return total RRF, infinite if a barrier with PFD 0 stops every threat, zero if no active threat has a frequency,
   * or NaN if the frequencies need a placeholder value
   */
  public double getTotalRRF() {
    return unmitigatedFrequency == 0.0 ? 0.0 : unmitigatedFrequency / mitigatedFrequency;
  }

  /**
   * Gets the frequency of the top event caused by one threat, after its prevention barriers.
   *
   * @param threatId threat ID
   * @return events per year from the last {@link #calculateRisk()}, zero for an inactive threat, or NaN if the result
   * needs a placeholder value
   * @throws IllegalArgumentException if the model does not have the threat
   * @throws IllegalStateException if the threat was added after the last calculation
   */
  public double getMitigatedFrequencyForThreat(String threatId) {
    if (findThreat(threatId) == null) {
      throw new IllegalArgumentException("Unknown threat " + threatId);
    }
    return requireCalculated(threatFrequencies.get(threatId));
  }

  /**
   * Gets the frequency of one consequence, after the prevention barriers, its mitigation barriers and its probability.
   *
   * @param consequenceId consequence ID
   * @return events per year from the last {@link #calculateRisk()}, or NaN if the result needs a placeholder value
   * @throws IllegalArgumentException if the model does not have the consequence
   * @throws IllegalStateException if the consequence was added after the last calculation
   */
  public double getFrequencyForConsequence(String consequenceId) {
    if (findConsequence(consequenceId) == null) {
      throw new IllegalArgumentException("Unknown consequence " + consequenceId);
    }
    return requireCalculated(consequenceFrequencies.get(consequenceId));
  }

  /**
   * Checks that a result has been calculated.
   *
   * @param result stored result, or null
   * @return the result
   * @throws IllegalStateException if there is no result
   */
  private static double requireCalculated(Double result) {
    if (result == null) {
      throw new IllegalStateException("Run calculateRisk() before reading this result");
    }
    return result;
  }

  /**
   * Gets the assumptions and missing data behind the last {@link #calculateRisk()}: placeholder values, barriers
   * without a link that are counted on every path, and barriers whose link does not fit their type.
   *
   * @return notes in plain text, empty if there is nothing to tell
   */
  public List<String> getCalculationNotes() {
    return new ArrayList<>(calculationNotes);
  }

  /**
   * Formats a risk reduction factor. Values below 100 get one decimal, so that 6.2 is not shown as 6.
   *
   * @param factor risk reduction factor
   * @return text such as "6.2" or "10000"
   */
  static String formatRiskReduction(double factor) {
    if (Double.isNaN(factor)) {
      return "not calculated";
    }
    if (Double.isInfinite(factor)) {
      return "infinite";
    }
    return String.format(Locale.ROOT, factor < 100.0 ? "%.1f" : "%.0f", factor);
  }

  /**
   * Formats a frequency.
   *
   * @param frequency events per year
   * @return text such as "2.11e-02 /yr", or "not calculated" for NaN
   */
  static String formatFrequency(double frequency) {
    return Double.isNaN(frequency) ? "not calculated" : String.format(Locale.ROOT, "%.2e /yr", frequency);
  }

  // Getters

  public String getHazardId() {
    return hazardId;
  }

  public String getHazardDescription() {
    return hazardDescription;
  }

  public String getHazardType() {
    return hazardType;
  }

  public void setHazardType(String type) {
    this.hazardType = type;
  }

  public List<Threat> getThreats() {
    return new ArrayList<>(threats);
  }

  public List<Consequence> getConsequences() {
    return new ArrayList<>(consequences);
  }

  public List<Barrier> getBarriers() {
    return new ArrayList<>(barriers);
  }

  /**
   * Gets the sum of the active threat frequencies from the last {@link #calculateRisk()}.
   *
   * @return events per year, or NaN if a threat has only a placeholder value
   */
  public double getUnmitigatedFrequency() {
    return unmitigatedFrequency;
  }

  /**
   * Gets the frequency of the top event after the prevention barriers, from the last {@link #calculateRisk()}.
   *
   * @return events per year, or NaN if the result needs a placeholder value
   */
  public double getMitigatedFrequency() {
    return mitigatedFrequency;
  }

  public int getMaxSeverity() {
    return maxSeverity;
  }

  /**
   * Generates ASCII visualization of bow-tie.
   *
   * @return ASCII diagram
   */
  public String toVisualization() {
    StringBuilder sb = new StringBuilder();

    sb.append("┌─────────────────────────────────────────────────────────────────────┐\n");
    sb.append("│ BOW-TIE: ").append(hazardDescription);
    int padding = 60 - hazardDescription.length();
    for (int i = 0; i < padding; i++) {
      sb.append(" ");
    }
    sb.append("│\n");
    sb.append("├─────────────────────────────────────────────────────────────────────┤\n");

    // Threats section
    sb.append("│ THREATS (Causes)          │    TOP EVENT    │  CONSEQUENCES         │\n");
    sb.append("│                           │                 │                       │\n");

    int maxRows = Math.max(Math.max(threats.size(), consequences.size()), 3);
    List<Barrier> prevention = getPreventionBarriers();
    List<Barrier> mitigation = getMitigationBarriers();

    for (int i = 0; i < maxRows; i++) {
      sb.append("│ ");

      // Threat
      if (i < threats.size()) {
        String threatText = threats.get(i).getDescription();
        if (threatText.length() > 22) {
          threatText = threatText.substring(0, 19) + "...";
        }
        sb.append(String.format("%-22s", threatText));
      } else {
        sb.append(String.format("%-22s", ""));
      }

      // Arrow and barriers
      if (i == 0) {
        sb.append(" ──▶");
        if (!prevention.isEmpty()) {
          sb.append(" [B] ");
        } else {
          sb.append("     ");
        }
        sb.append("──▶ ");
      } else if (i == 1) {
        sb.append("              ◆       ");
      } else if (i == 2) {
        sb.append("          (HAZARD)    ");
      } else {
        sb.append("                      ");
      }

      // Arrow to consequences
      if (i == 0) {
        sb.append("──▶");
        if (!mitigation.isEmpty()) {
          sb.append(" [B] ");
        } else {
          sb.append("     ");
        }
        sb.append("──▶ ");
      } else {
        sb.append("          ");
      }

      // Consequence
      if (i < consequences.size()) {
        String consText = consequences.get(i).getDescription();
        if (consText.length() > 18) {
          consText = consText.substring(0, 15) + "...";
        }
        sb.append(String.format("%-18s", consText));
      } else {
        sb.append(String.format("%-18s", ""));
      }

      sb.append("│\n");
    }

    sb.append("├─────────────────────────────────────────────────────────────────────┤\n");

    // Barriers section
    sb.append("│ PREVENTION BARRIERS:                                                │\n");
    for (Barrier b : prevention) {
      sb.append(formatBarrierRow(b));
    }
    if (prevention.isEmpty()) {
      sb.append("│   (none)                                                            │\n");
    }

    sb.append("│                                                                     │\n");
    sb.append("│ MITIGATION BARRIERS:                                                │\n");
    for (Barrier b : mitigation) {
      sb.append(formatBarrierRow(b));
    }
    if (mitigation.isEmpty()) {
      sb.append("│   (none)                                                            │\n");
    }

    sb.append("├─────────────────────────────────────────────────────────────────────┤\n");
    sb.append(String.format("│ Unmitigated Freq: %s    Mitigated Freq: %s   RRF: %s │%n",
        formatFrequency(unmitigatedFrequency), formatFrequency(mitigatedFrequency),
        formatRiskReduction(getTotalRRF())));
    for (String note : calculationNotes) {
      sb.append("│ ").append(note).append(" │\n");
    }
    sb.append("└─────────────────────────────────────────────────────────────────────┘\n");

    return sb.toString();
  }

  /**
   * Formats one barrier for the text diagram.
   *
   * @param barrier the barrier
   * @return one line of text
   */
  private static String formatBarrierRow(Barrier barrier) {
    return String.format("│   %s %-40s PFD=%.2e%s  RRF=%s │%n", barrier.isFunctional() ? "✓" : "✗",
        barrier.getDescription(), barrier.getPfd(), barrier.isPlaceholder() ? " (placeholder)" : "",
        formatRiskReduction(barrier.getRRF()));
  }

  /**
   * Converts to map for JSON serialization.
   *
   * <p>
   * The frequencies are from the last {@link #calculateRisk()}. A frequency that needs a placeholder value is null here
   * and is left out of the JSON. The entry "calculationNotes" tells why.
   * </p>
   *
   * @return map representation
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new HashMap<>();
    map.put("hazardId", hazardId);
    map.put("hazardDescription", hazardDescription);
    map.put("hazardType", hazardType);

    // Threats
    List<Map<String, Object>> threatList = new ArrayList<>();
    for (Threat threat : threats) {
      Map<String, Object> threatMap = threat.toMap();
      threatMap.put("mitigatedFrequency", nullIfNotCalculated(threatFrequencies.get(threat.getId())));
      threatList.add(threatMap);
    }
    map.put("threats", threatList);

    // Consequences
    List<Map<String, Object>> consList = new ArrayList<>();
    for (Consequence cons : consequences) {
      Map<String, Object> consequenceMap = cons.toMap();
      consequenceMap.put("frequency", nullIfNotCalculated(consequenceFrequencies.get(cons.getId())));
      consList.add(consequenceMap);
    }
    map.put("consequences", consList);

    // Barriers
    List<Map<String, Object>> barrierList = new ArrayList<>();
    for (Barrier barrier : barriers) {
      barrierList.add(barrier.toMap());
    }
    map.put("barriers", barrierList);

    // Risk metrics
    Map<String, Object> risk = new HashMap<>();
    risk.put("unmitigatedFrequency", nullIfNotCalculated(unmitigatedFrequency));
    risk.put("mitigatedFrequency", nullIfNotCalculated(mitigatedFrequency));
    risk.put("totalRRF", nullIfNotCalculated(getTotalRRF()));
    risk.put("maxSeverity", maxSeverity);
    map.put("riskMetrics", risk);
    map.put("calculationNotes", new ArrayList<>(calculationNotes));

    return map;
  }

  /**
   * Replaces non-finite values, which are invalid JSON numbers, by null.
   *
   * @param value calculated value, or null
   * @return the finite value, or null
   */
  private static Double nullIfNotCalculated(Double value) {
    return value == null || !Double.isFinite(value) ? null : value;
  }

  /**
   * Converts to JSON string.
   *
   * @return JSON representation
   */
  public String toJson() {
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(toMap());
  }

  @Override
  public String toString() {
    return String.format("BowTieModel[%s: threats=%d, consequences=%d, barriers=%d]", hazardId, threats.size(),
        consequences.size(), barriers.size());
  }
}
