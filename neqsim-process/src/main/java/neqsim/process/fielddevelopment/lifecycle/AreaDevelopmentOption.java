package neqsim.process.fielddevelopment.lifecycle;

import java.io.Serializable;
import neqsim.process.fielddevelopment.lifecycle.FacilityLifecycleStrategy.DevelopmentMode;

/**
 * One executable routing option for a discovery in an area-development study.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AreaDevelopmentOption implements Serializable {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /**
   * Physical development route.
   *
   * @author NeqSim
   * @version 1.0
   */
  public enum RouteType {
    /** Standalone new processing and export facility. */
    GREENFIELD,
    /** Connection to a producing host asset. */
    HOST_TIEBACK
  }

  /** Display name of this development option. */
  private final String name;

  /** Physical route used to develop the discovery. */
  private final RouteType routeType;

  /** New facility or existing host asset receiving production. */
  private final String receivingAssetName;

  /** Independently executable lifecycle concept for this route. */
  private final FieldLifecycleConcept lifecycleConcept;

  /**
   * Creates and validates a route against its facility lifecycle strategy.
   *
   * @param name display name for the option
   * @param routeType physical development route
   * @param receivingAssetName new facility or existing receiving asset
   * @param lifecycleConcept executable lifecycle concept for the route
   * @throws IllegalArgumentException if required inputs are missing or the route conflicts with the lifecycle strategy
   */
  private AreaDevelopmentOption(String name, RouteType routeType, String receivingAssetName,
      FieldLifecycleConcept lifecycleConcept) {
    if (name == null || name.trim().isEmpty() || receivingAssetName == null || receivingAssetName.trim().isEmpty()
        || lifecycleConcept == null) {
      throw new IllegalArgumentException("option name, receiving asset, and lifecycle concept are required");
    }
    FacilityLifecycleStrategy facility = lifecycleConcept.getConfiguration().getFacilityLifecycleStrategy();
    if (facility == null) {
      throw new IllegalArgumentException("area-development options require a facility lifecycle strategy");
    }
    DevelopmentMode requiredMode = routeType == RouteType.GREENFIELD ? DevelopmentMode.GREENFIELD
        : DevelopmentMode.BROWNFIELD_TIEBACK;
    if (facility.getDevelopmentMode() != requiredMode) {
      throw new IllegalArgumentException("route type does not match the lifecycle facility strategy");
    }
    this.name = name;
    this.routeType = routeType;
    this.receivingAssetName = receivingAssetName;
    this.lifecycleConcept = lifecycleConcept;
  }

  /**
   * Creates a standalone greenfield option.
   *
   * @param name display name for the option
   * @param newFacilityName name of the new receiving facility
   * @param lifecycleConcept executable lifecycle concept
   * @return validated greenfield development option
   */
  public static AreaDevelopmentOption greenfield(String name, String newFacilityName,
      FieldLifecycleConcept lifecycleConcept) {
    return new AreaDevelopmentOption(name, RouteType.GREENFIELD, newFacilityName, lifecycleConcept);
  }

  /**
   * Creates a tieback option to a named producing asset.
   *
   * @param name display name for the option
   * @param hostAssetName name of the receiving host asset
   * @param lifecycleConcept executable lifecycle concept
   * @return validated host-tieback development option
   */
  public static AreaDevelopmentOption tieback(String name, String hostAssetName,
      FieldLifecycleConcept lifecycleConcept) {
    return new AreaDevelopmentOption(name, RouteType.HOST_TIEBACK, hostAssetName, lifecycleConcept);
  }

  /**
   * Returns the option display name.
   *
   * @return option display name
   */
  public String getName() {
    return name;
  }

  /**
   * Returns the greenfield or host-tieback route.
   *
   * @return physical development route
   */
  public RouteType getRouteType() {
    return routeType;
  }

  /**
   * Returns the new facility or existing receiving asset name.
   *
   * @return receiving asset name
   */
  public String getReceivingAssetName() {
    return receivingAssetName;
  }

  /**
   * Returns the independent executable lifecycle concept.
   *
   * @return lifecycle concept for this option
   */
  public FieldLifecycleConcept getLifecycleConcept() {
    return lifecycleConcept;
  }
}
