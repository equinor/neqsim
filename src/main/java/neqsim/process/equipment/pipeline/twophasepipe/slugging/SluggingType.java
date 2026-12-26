package neqsim.process.equipment.pipeline.twophasepipe.slugging;

/**
 * Flow behaviour of a pipeline-riser system, from steady flow to severe slugging of type 1.
 *
 * <p>
 * The names follow the taxonomy used by Malekzadeh, Henkes and Mudde (2012), Int. J. Multiphase Flow 46, 9-21, which
 * goes back to the downward-inclined pipeline classification of Balino, Burr and Nemoto (2010). The types are told
 * apart by the pressure difference over the riser, by whether gas stops entering the riser base, and by whether the
 * liquid slug fills the whole riser. {@link SluggingCycleAnalysis} assigns a type to a simulated or measured time
 * series.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public enum SluggingType {
  /**
   * No sustained cycle. The riser pressure difference stays within a small band; hydrodynamic slugs may still pass.
   */
  STABLE("stable flow"),

  /**
   * Sustained cycle of small amplitude without blockage. Gas enters the riser all the time and the riser pressure
   * difference swings by much less than the liquid head of the riser. Also called unstable oscillations.
   */
  OSCILLATION("unstable oscillations"),

  /**
   * Severe slugging of type 1. Liquid blocks the riser base, and the pure-liquid slug grows until it fills the riser,
   * so the riser pressure difference reaches the full liquid head. Slug production, gas blowout and liquid fallback
   * follow.
   */
  SEVERE_SLUGGING_1("severe slugging of type 1"),

  /**
   * Severe slugging of type 2. Liquid blocks the riser base, but the gas penetrates the riser before the slug reaches
   * the riser top, so the slug is shorter than the riser and the pressure difference stays below the full liquid head.
   */
  SEVERE_SLUGGING_2("severe slugging of type 2"),

  /**
   * Severe slugging of type 3. The riser base is never blocked: gas enters the riser continuously and an aerated slug
   * grows and is produced, but the riser pressure difference still cycles with a large amplitude.
   */
  SEVERE_SLUGGING_3("severe slugging of type 3"),

  /**
   * The pressure still changes by more than the stable limit but fewer than two cycles completed in the analysed
   * window, so the run shows a drift or a cycle longer than the window. Simulate longer before drawing a conclusion.
   */
  NOT_SETTLED("not settled");

  private final String description;

  /**
   * Create a type.
   *
   * @param description short description for reports
   */
  SluggingType(String description) {
    this.description = description;
  }

  /**
   * Short description for reports.
   *
   * @return description in lower case
   */
  public String getDescription() {
    return description;
  }

  /**
   * Whether the type is one of the three kinds of severe slugging.
   *
   * @return true for {@link #SEVERE_SLUGGING_1}, {@link #SEVERE_SLUGGING_2} and {@link #SEVERE_SLUGGING_3}
   */
  public boolean isSevere() {
    return this == SEVERE_SLUGGING_1 || this == SEVERE_SLUGGING_2 || this == SEVERE_SLUGGING_3;
  }

  /**
   * Whether liquid blocks the riser base during part of the cycle.
   *
   * @return true for {@link #SEVERE_SLUGGING_1} and {@link #SEVERE_SLUGGING_2}
   */
  public boolean hasBlockage() {
    return this == SEVERE_SLUGGING_1 || this == SEVERE_SLUGGING_2;
  }
}
