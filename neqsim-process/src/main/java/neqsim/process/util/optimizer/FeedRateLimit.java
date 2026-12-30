package neqsim.process.util.optimizer;

/** Throughput restriction caused by a failed unit, expressed as a feed-rate search with an acceptance check. */
interface FeedRateLimit {
  /**
   * Estimate the highest feed that respects the restriction.
   *
   * @param feedKgPerHour normal feed in kg/h
   * @return first trial feed in kg/h
   */
  double trialFeed(double feedKgPerHour);

  /**
   * Check the solved flows. The estimate alone is not proof, because separations, other feeds and recycles can break
   * the proportionality between the feed and the flow through a unit.
   *
   * @return whether the solved trial is within the restriction
   */
  boolean acceptsFlow();
}
