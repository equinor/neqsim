package neqsim.process.fielddevelopment.lifecycle;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Independent host-routing and greenfield options evaluated for one discovery or area.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AreaDevelopmentPortfolio implements Serializable {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /** Name of the discovery or area represented by this portfolio. */
  private final String areaName;

  /** Development options assembled for evaluation. */
  private final List<AreaDevelopmentOption> options = new ArrayList<AreaDevelopmentOption>();

  /**
   * Creates an empty area-development portfolio.
   *
   * @param areaName name of the discovery or area
   * @throws IllegalArgumentException if the area name is null or blank
   */
  public AreaDevelopmentPortfolio(String areaName) {
    if (areaName == null || areaName.trim().isEmpty()) {
      throw new IllegalArgumentException("area name is required");
    }
    this.areaName = areaName;
  }

  /**
   * Adds an independently assembled greenfield or host-routing option.
   *
   * @param option option to add
   * @return this portfolio for method chaining
   * @throws IllegalArgumentException if the option is null, duplicated, or shares a mutable model with an existing
   * option
   */
  public AreaDevelopmentPortfolio addOption(AreaDevelopmentOption option) {
    if (option == null) {
      throw new IllegalArgumentException("area-development option is required");
    }
    for (AreaDevelopmentOption existing : options) {
      if (existing.getName().equals(option.getName())) {
        throw new IllegalArgumentException("duplicate area-development option: " + option.getName());
      }
      if (existing.getLifecycleConcept().getModel() == option.getLifecycleConcept().getModel()) {
        throw new IllegalArgumentException("each area-development option must own an independent mutable model");
      }
    }
    options.add(option);
    return this;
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
   * Returns the development options as an unmodifiable list.
   *
   * @return immutable view of the development options
   */
  public List<AreaDevelopmentOption> getOptions() {
    return Collections.unmodifiableList(options);
  }
}
