package neqsim.process.util.optimizer;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.process.equipment.mixer.MixerInterface;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;

/**
 * Isolates failed parallel trains at their inlet header and limits the flow through the trains that remain.
 *
 * <p>
 * A train is a branch between a splitter and the point where the branches meet again. The class works in three steps on
 * a copy of the solved normal case:
 * </p>
 * <ol>
 * <li>Follow the flow upstream from the failed unit to the nearest splitter whose outlets meet again downstream. A
 * splitter that only feeds an anti-surge recycle or a fuel take-off is passed.</li>
 * <li>Close that outlet, or reduce it to the remaining capacity. The other trains take over flow up to their capacity,
 * which is their normal flow unless the caller has stated that they have more. Recycles inside the failed train are
 * reduced with it.</li>
 * <li>Reduce the feed by the share that has no train to go through. After each solved trial, check every branch flow
 * against its limit.</li>
 * </ol>
 *
 * <p>
 * Without the isolation the gas would still flow through the stopped machine at low pressure, and pull the common
 * header down to that pressure.
 * </p>
 */
final class ParallelTrainLimit implements FeedRateLimit {
  /** Relative tolerance on solved branch flows. It covers flash and recycle round-off, not a real overload. */
  private static final double FLOW_TOLERANCE = 1.0e-6;

  private final ProcessSystem process;
  private final double trainCapacityFactor;
  private final Map<Splitter, Header> headers = new LinkedHashMap<Splitter, Header>();
  private final Map<StreamInterface, Double> failedInletLimits = new IdentityHashMap<StreamInterface, Double>();
  private double largestFailedInlet = 0.0;
  private boolean closedTrainCarriedFlow = false;

  /**
   * Prepare a limit for one failure case.
   *
   * @param process copy of the solved normal case. It is changed by {@link #restrict}
   * @param trainCapacityFactor capacity of each remaining train relative to its normal flow, at least 1
   */
  ParallelTrainLimit(ProcessSystem process, double trainCapacityFactor) {
    this.process = process;
    this.trainCapacityFactor = trainCapacityFactor;
  }

  /**
   * Restrict the train of a failed unit. Call it before the process copy is solved again, once for each failed unit.
   *
   * @param unit failed unit in the process copy
   * @param remainingCapacity fraction of the normal flow that the unit can still take, 0 for a trip
   * @return false when the unit is not in one of several parallel trains, and nothing was changed
   * @throws IllegalStateException when the remaining trains carry no flow in the normal case
   */
  boolean restrict(ProcessEquipmentInterface unit, double remainingCapacity) {
    if (!(unit instanceof TwoPortInterface)) {
      return false;
    }
    StreamInterface inlet = ((TwoPortInterface) unit).getInletStream();
    Branch branch = findTrain(inlet);
    if (branch == null) {
      return false;
    }
    Header header = headers.get(branch.splitter);
    if (header == null) {
      header = new Header(branch.splitter);
      headers.put(branch.splitter, header);
    }
    header.restrict(branch, remainingCapacity);
    double normalInlet = inlet.getFlowRate("kg/hr");
    scaleRecycles(branch, remainingCapacity);
    double inletLimit = remainingCapacity * normalInlet;
    Double earlierLimit = failedInletLimits.get(inlet);
    failedInletLimits.put(inlet, earlierLimit == null ? inletLimit : Math.min(earlierLimit, inletLimit));
    largestFailedInlet = Math.max(largestFailedInlet, normalInlet);
    return true;
  }

  /**
   * Check whether any train has been restricted.
   *
   * @return true after at least one successful {@link #restrict}
   */
  boolean isActive() {
    return !headers.isEmpty();
  }

  /**
   * Check whether all parallel trains of a header are closed, so that nothing can be produced through it.
   *
   * @return true when no train is left at one of the headers
   */
  boolean isBlocked() {
    for (Header header : headers.values()) {
      if (header.isBlocked()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Name the header where a single failure was isolated.
   *
   * @return splitter name, or null when no train is restricted
   */
  String getHeaderName() {
    return headers.isEmpty() ? null : headers.keySet().iterator().next().getName();
  }

  /** {@inheritDoc} */
  @Override
  public double trialFeed(double feedKgPerHour) {
    double fraction = 1.0;
    for (Header header : headers.values()) {
      fraction = Math.min(fraction, header.openFraction());
    }
    return fraction * feedKgPerHour;
  }

  /** {@inheritDoc} */
  @Override
  public boolean acceptsFlow() {
    for (Header header : headers.values()) {
      if (!header.acceptsFlow()) {
        return false;
      }
    }
    boolean accepted = true;
    for (Map.Entry<StreamInterface, Double> entry : failedInletLimits.entrySet()) {
      if (!(entry.getKey().getFlowRate("kg/hr") <= entry.getValue() + FLOW_TOLERANCE * largestFailedInlet)) {
        accepted = false;
        // Gas from another recycle still passes the stopped machine. A lower feed does not remove it, and later trials
        // only look better because this gas slowly leaves the loop.
        closedTrainCarriedFlow |= entry.getValue() <= 0.0;
      }
    }
    return accepted && !closedTrainCarriedFlow;
  }

  /**
   * Explain the assumption behind the result.
   *
   * @return one or two sentences for the result notes
   */
  String describe() {
    String capacity = trainCapacityFactor == 1.0
        ? "The remaining trains are limited to their normal flow. State their capacity if they have spare capacity."
        : String.format(Locale.ROOT, "Each remaining train is limited to %.4g times its normal flow, as stated.",
            trainCapacityFactor);
    String isolated = "Failed parallel train restricted at " + getHeaderName() + ". ";
    return isBlocked() ? isolated + "No parallel train is left there, so production is zero." : isolated + capacity;
  }

  /**
   * Find the train that contains a stream.
   *
   * @param stream inlet of the failed unit
   * @return splitter outlet of the train, or null when the flow has no parallel path
   */
  private Branch findTrain(StreamInterface stream) {
    Set<StreamInterface> visited = identitySet();
    StreamInterface current = stream;
    while (current != null && visited.add(current)) {
      ProcessEquipmentInterface producer = findProducer(current);
      if (producer == null) {
        return null;
      }
      if (producer instanceof Splitter) {
        Branch branch = asParallelBranch((Splitter) producer, current);
        if (branch != null) {
          return branch;
        }
      }
      current = singleForwardInlet(producer);
    }
    return null;
  }

  /**
   * Find the unit that delivers a stream.
   *
   * @param stream stream object of the model
   * @return delivering unit, or null for a feed
   */
  private ProcessEquipmentInterface findProducer(StreamInterface stream) {
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      // A Stream unit reports itself as its outlet, also when it only passes on the stream of another unit.
      if (unit != stream && containsSame(unit.getOutletStreams(), stream)) {
        return unit;
      }
    }
    return stream.getInletStreams().isEmpty() ? null : stream;
  }

  /**
   * Continue upstream through a unit, without following a recycle backwards.
   *
   * @param unit unit on the way upstream
   * @return its only forward inlet, or null when several flows have met there
   */
  private StreamInterface singleForwardInlet(ProcessEquipmentInterface unit) {
    StreamInterface forward = null;
    for (StreamInterface inlet : unit.getInletStreams()) {
      if (findProducer(inlet) instanceof Recycle) {
        continue;
      }
      if (forward != null) {
        return null;
      }
      forward = inlet;
    }
    return forward;
  }

  /**
   * Check that a splitter outlet meets at least one other outlet again downstream.
   *
   * @param splitter candidate header
   * @param outlet outlet towards the failed unit
   * @return the branch with its parallel outlets, or null when there is no parallel path
   */
  private Branch asParallelBranch(Splitter splitter, StreamInterface outlet) {
    int count = splitter.getSplitNumber();
    int failedOutlet = -1;
    for (int i = 0; i < count; i++) {
      if (splitter.getSplitStream(i) == outlet) {
        failedOutlet = i;
      }
    }
    if (failedOutlet < 0) {
      return null;
    }
    Set<ProcessEquipmentInterface> joins = downstreamJoins(splitter, outlet);
    Set<ProcessEquipmentInterface> sharedJoins = identitySet();
    boolean[] parallel = new boolean[count];
    for (int i = 0; i < count; i++) {
      if (i != failedOutlet) {
        Set<ProcessEquipmentInterface> shared = downstreamJoins(splitter, splitter.getSplitStream(i));
        shared.retainAll(joins);
        parallel[i] = !shared.isEmpty();
        sharedJoins.addAll(shared);
      }
    }
    parallel[failedOutlet] = true;
    return sharedJoins.isEmpty() ? null : new Branch(splitter, failedOutlet, parallel, sharedJoins);
  }

  /**
   * Reduce the recycles inside a failed train together with its flow. The recycle stream still holds its normal flow,
   * which would otherwise circulate through a stopped machine and reach the common header at low pressure, or keep a
   * partly failed one above its limit.
   *
   * @param branch failed train
   * @param remainingCapacity fraction of the normal flow
   */
  private void scaleRecycles(Branch branch, double remainingCapacity) {
    Set<StreamInterface> trainStreams = identitySet();
    Deque<StreamInterface> open = new ArrayDeque<StreamInterface>();
    open.add(branch.splitter.getSplitStream(branch.outlet));
    while (!open.isEmpty()) {
      StreamInterface stream = open.remove();
      if (!trainStreams.add(stream)) {
        continue;
      }
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        boolean leavesTrain = unit == branch.splitter || unit instanceof Recycle || branch.sharedJoins.contains(unit);
        if (!leavesTrain && containsSame(unit.getInletStreams(), stream)) {
          open.addAll(unit.getOutletStreams());
        }
      }
    }
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (unit instanceof Recycle && !unit.getInletStreams().isEmpty()
          && trainStreams.containsAll(unit.getInletStreams())) {
        for (StreamInterface recycled : unit.getOutletStreams()) {
          recycled.setFlowRate(remainingCapacity * recycled.getFlowRate("kg/hr"), "kg/hr");
        }
      }
    }
  }

  /**
   * Collect the mixers and separators that a branch reaches without passing a recycle.
   *
   * @param splitter header where the search started
   * @param outlet first stream of the branch
   * @return units where the branch can meet another one
   */
  private Set<ProcessEquipmentInterface> downstreamJoins(Splitter splitter, StreamInterface outlet) {
    Set<ProcessEquipmentInterface> joins = identitySet();
    Set<ProcessEquipmentInterface> visited = identitySet();
    Deque<StreamInterface> open = new ArrayDeque<StreamInterface>();
    open.add(outlet);
    while (!open.isEmpty()) {
      StreamInterface stream = open.remove();
      for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
        if (unit == splitter || unit instanceof Recycle || !containsSame(unit.getInletStreams(), stream)
            || !visited.add(unit)) {
          continue;
        }
        if ((unit instanceof MixerInterface || unit instanceof Separator) && unit.getInletStreams().size() > 1) {
          joins.add(unit);
        }
        open.addAll(unit.getOutletStreams());
      }
    }
    return joins;
  }

  private static boolean containsSame(List<StreamInterface> streams, StreamInterface target) {
    for (StreamInterface stream : streams) {
      if (stream == target) {
        return true;
      }
    }
    return false;
  }

  private static <T> Set<T> identitySet() {
    return Collections.newSetFromMap(new IdentityHashMap<T, Boolean>());
  }

  /** Splitter outlet of a failed train, with the outlets that lead to the same place and the units where they meet. */
  private static final class Branch {
    final Splitter splitter;
    final int outlet;
    final boolean[] parallel;
    final Set<ProcessEquipmentInterface> sharedJoins;

    Branch(Splitter splitter, int outlet, boolean[] parallel, Set<ProcessEquipmentInterface> sharedJoins) {
      this.splitter = splitter;
      this.outlet = outlet;
      this.parallel = parallel;
      this.sharedJoins = sharedJoins;
    }
  }

  /** Normal flows, limits and new flow distribution of one splitter. */
  private final class Header {
    private final Splitter splitter;
    private final double[] normalFlow;
    private final double[] remainingCapacity;
    private final boolean[] parallel;
    private double normalTotal;
    private double openTotal;

    Header(Splitter splitter) {
      this.splitter = splitter;
      int count = splitter.getSplitNumber();
      normalFlow = new double[count];
      remainingCapacity = new double[count];
      Arrays.fill(remainingCapacity, 1.0);
      parallel = new boolean[count];
      for (int i = 0; i < count; i++) {
        normalFlow[i] = splitter.getSplitStream(i).getFlowRate("kg/hr");
        normalTotal += normalFlow[i];
      }
      if (!Double.isFinite(normalTotal) || normalTotal <= 0.0) {
        throw new IllegalStateException("Train trip unresolved: no normal flow through " + splitter.getName());
      }
    }

    /**
     * Restrict one outlet and distribute the flow again.
     *
     * @param branch failed train
     * @param capacity remaining fraction of its normal flow
     */
    void restrict(Branch branch, double capacity) {
      remainingCapacity[branch.outlet] = Math.min(remainingCapacity[branch.outlet], capacity);
      for (int i = 0; i < parallel.length; i++) {
        parallel[i] |= branch.parallel[i];
      }
      distributeFlow();
    }

    /**
     * Give the failed trains their remaining capacity and outlets to other places their normal flow. The healthy trains
     * share the rest in proportion to their normal flow, up to their capacity.
     */
    private void distributeFlow() {
      double[] flow = new double[normalFlow.length];
      double healthyFlow = 0.0;
      double fixedFlow = 0.0;
      boolean hasHealthyTrain = false;
      for (int i = 0; i < flow.length; i++) {
        if (isHealthyTrain(i)) {
          hasHealthyTrain = true;
          healthyFlow += normalFlow[i];
        } else {
          flow[i] = remainingCapacity[i] * normalFlow[i];
          fixedFlow += flow[i];
        }
      }
      if (hasHealthyTrain && healthyFlow <= 0.0 && fixedFlow < normalTotal) {
        // The capacity of a train that stands still in the normal case is not known from the model.
        throw new IllegalStateException("Train trip unresolved at " + splitter.getName()
            + ": the remaining train has no normal flow. Model the case with the standby train in operation.");
      }
      double load = healthyFlow > 0.0 ? Math.min(trainCapacityFactor, (normalTotal - fixedFlow) / healthyFlow) : 0.0;
      openTotal = fixedFlow;
      for (int i = 0; i < flow.length; i++) {
        if (isHealthyTrain(i)) {
          flow[i] = load * normalFlow[i];
          openTotal += flow[i];
        }
      }
      if (openTotal > 0.0) {
        // Replaces fixed outlet flows too, since they could send the remaining feed to a closed train.
        splitter.setSplitFactors(flow);
      }
    }

    private boolean isHealthyTrain(int outlet) {
      return parallel[outlet] && remainingCapacity[outlet] >= 1.0;
    }

    /**
     * Check whether every parallel train is closed. An outlet to another place, such as fuel gas, does not help.
     *
     * @return true when no parallel train can take flow
     */
    boolean isBlocked() {
      for (int i = 0; i < parallel.length; i++) {
        if (parallel[i] && remainingCapacity[i] > 0.0) {
          return false;
        }
      }
      return true;
    }

    double openFraction() {
      return isBlocked() ? 0.0 : openTotal / normalTotal;
    }

    boolean acceptsFlow() {
      for (int i = 0; i < normalFlow.length; i++) {
        double capacity = isHealthyTrain(i) ? trainCapacityFactor : remainingCapacity[i];
        double flow = splitter.getSplitStream(i).getFlowRate("kg/hr");
        if (!(flow <= capacity * normalFlow[i] + FLOW_TOLERANCE * normalTotal)) {
          return false;
        }
      }
      return true;
    }
  }
}
