package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One dimensionally consistent, traceable pipeline screening inequality.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PipelineScreeningCheck implements Serializable {
  private static final long serialVersionUID = 1000L;
  private final String id;
  private final double demand;
  private final double resistance;
  private final String unit;
  private final String reference;

  /**
   * Creates the inequality {@code demand <= resistance}.
   *
   * @param id stable check identifier
   * @param demand finite nonnegative demand
   * @param resistance finite positive limit in the same unit
   * @param unit common physical unit
   * @param reference equation and source of the limit
   */
  public PipelineScreeningCheck(String id, double demand, double resistance, String unit, String reference) {
    if (!Double.isFinite(demand) || demand < 0.0 || !Double.isFinite(resistance) || resistance <= 0.0
        || !Double.isFinite(demand / resistance)) {
      throw new IllegalArgumentException("Screening demand must be nonnegative and resistance positive and finite");
    }
    this.id = requireText(id, "id");
    this.demand = demand;
    this.resistance = resistance;
    this.unit = requireText(unit, "unit");
    this.reference = requireText(reference, "reference");
  }

  /**
   * Returns stable check identifier.
   *
   * @return stable check identifier
   */
  public String getId() {
    return id;
  }

  /**
   * Returns demand in the declared unit.
   *
   * @return demand in the declared unit
   */
  public double getDemand() {
    return demand;
  }

  /**
   * Returns limit in the declared unit.
   *
   * @return limit in the declared unit
   */
  public double getResistance() {
    return resistance;
  }

  /**
   * Returns dimensionless demand divided by resistance.
   *
   * @return dimensionless demand divided by resistance
   */
  public double getUtilization() {
    return demand / resistance;
  }

  /**
   * Returns whether this implemented inequality passes.
   *
   * @return whether this implemented inequality passes
   */
  public boolean isPassing() {
    return demand <= resistance;
  }

  /**
   * Returns unit shared by demand and resistance.
   *
   * @return unit shared by demand and resistance
   */
  public String getUnit() {
    return unit;
  }

  /**
   * Returns traceable equation and limit source.
   *
   * @return traceable equation and limit source
   */
  public String getReference() {
    return reference;
  }

  /**
   * Returns deterministic report row.
   *
   * @return deterministic report row
   */
  public Map<String, Object> toMap() {
    Map<String, Object> row = new LinkedHashMap<String, Object>();
    row.put("id", id);
    row.put("demand", demand);
    row.put("resistance", resistance);
    row.put("unit", unit);
    row.put("utilization", getUtilization());
    row.put("passing", isPassing());
    row.put("reference", reference);
    return row;
  }

  /**
   * Checks an evidence label.
   *
   * @param text caller supplied label
   * @param field field name for an error
   * @return trimmed nonblank label
   */
  static String requireText(String text, String field) {
    if (text == null || text.trim().isEmpty()) {
      throw new IllegalArgumentException(field + " must identify its basis");
    }
    return text.trim();
  }
}
