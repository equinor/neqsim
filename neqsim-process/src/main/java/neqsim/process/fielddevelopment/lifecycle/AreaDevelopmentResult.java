package neqsim.process.fielddevelopment.lifecycle;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import neqsim.process.fielddevelopment.lifecycle.FieldProductSpecifications.ViolationAction;

/**
 * Ranked technical/economic results for an area-development portfolio.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AreaDevelopmentResult implements Serializable {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /**
   * Evaluated route with its full lifecycle result.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class OptionResult implements Serializable {
    /** Serialization version identifier. */
    private static final long serialVersionUID = 1000L;

    /** Route definition evaluated for this result. */
    private final AreaDevelopmentOption option;

    /** Reservoir-to-economics result for the route. */
    private final FieldLifecycleResult lifecycleResult;

    /**
     * Creates a result for one evaluated development option.
     *
     * @param option evaluated route definition
     * @param lifecycleResult calculated lifecycle result
     */
    OptionResult(AreaDevelopmentOption option, FieldLifecycleResult lifecycleResult) {
      this.option = option;
      this.lifecycleResult = lifecycleResult;
    }

    /**
     * Returns the option definition and route metadata.
     *
     * @return evaluated option
     */
    public AreaDevelopmentOption getOption() {
      return option;
    }

    /**
     * Returns the full reservoir-to-economics lifecycle result.
     *
     * @return lifecycle result
     */
    public FieldLifecycleResult getLifecycleResult() {
      return lifecycleResult;
    }

    /**
     * Determines whether the option remains eligible under its product-specification policy.
     *
     * @return true if the product-specification policy does not reject the option
     */
    public boolean isEligible() {
      FieldProductSpecifications specifications = option.getLifecycleConcept().getConfiguration()
          .getProductSpecifications();
      return specifications == null || specifications.getViolationAction() != ViolationAction.REJECT_OPTION
          || lifecycleResult.areAllProductSpecificationsMet();
    }
  }

  /** Name of the discovery or area represented by this result. */
  private final String areaName;

  /** Options ordered by eligibility and economic ranking. */
  private final List<OptionResult> rankedOptions;

  /**
   * Creates a ranked result for an area-development portfolio.
   *
   * @param areaName name of the discovery or area
   * @param rankedOptions evaluated options in ranking order
   */
  AreaDevelopmentResult(String areaName, List<OptionResult> rankedOptions) {
    this.areaName = areaName;
    this.rankedOptions = Collections.unmodifiableList(new ArrayList<OptionResult>(rankedOptions));
  }

  /**
   * Returns the area or discovery name.
   *
   * @return area or discovery name
   */
  public String getAreaName() {
    return areaName;
  }

  /**
   * Returns options ranked by eligibility and NPV.
   *
   * @return ranked option results
   */
  public List<OptionResult> getRankedOptions() {
    return rankedOptions;
  }

  /**
   * Returns the highest-NPV eligible option.
   *
   * @return recommended option, or null when every option is rejected
   */
  public OptionResult getRecommendedOption() {
    for (OptionResult result : rankedOptions) {
      if (result.isEligible()) {
        return result;
      }
    }
    return null;
  }

  /**
   * Renders a Markdown comparison of routing, economics, capacity, and quality compliance.
   *
   * @return Markdown table of the ranked options
   */
  public String toMarkdownTable() {
    StringBuilder table = new StringBuilder();
    table.append("| Option | Route | Receiving asset | Eligible | NPV (MUSD) | Break-even oil (USD/bbl) ");
    table.append("| Oil (MSm3) | Deferred oil (MSm3) | Peak operating utilization (%) ");
    table.append("| Peak requested utilization (%) | Off-spec years |\n");
    table.append("|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
    for (OptionResult optionResult : rankedOptions) {
      AreaDevelopmentOption option = optionResult.getOption();
      FieldLifecycleResult result = optionResult.getLifecycleResult();
      table.append(
          String.format("| %s | %s | %s | %s | %.0f | %.1f | %.1f | %.1f | %.1f | %.1f | %d |%n", option.getName(),
              option.getRouteType(), option.getReceivingAssetName(), optionResult.isEligible() ? "yes" : "no",
              result.getNpvMusd(), result.getBreakevenOilPriceUsdPerBbl(), result.getCumulativeOilSm3() / 1.0e6,
              result.getCumulativeDeferredOilSm3() / 1.0e6, result.getPeakFacilityUtilization() * 100.0,
              result.getPeakUnconstrainedFacilityUtilization() * 100.0, result.getOffSpecificationYears()));
    }
    return table.toString();
  }
}
