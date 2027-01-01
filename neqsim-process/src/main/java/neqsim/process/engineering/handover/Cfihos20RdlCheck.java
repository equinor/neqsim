package neqsim.process.engineering.handover;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Entry;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Kind;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.Lookup;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.PropertyDefinition;
import neqsim.process.engineering.handover.Cfihos20ReferenceDataMapping.State;

/**
 * Checks only the codes referenced by one staging package. Cache facts by identifier within this export, but recheck
 * expected kind and property applicability at every use. A property valid for one class may fail on another.
 *
 * @author NeqSim development team
 * @version 1.0
 */
final class Cfihos20RdlCheck {
  /** Reference-data mapping whose release and digest are being validated. */
  private final Cfihos20ReferenceDataMapping mapping;

  /** Optional lookup adapter used to retrieve reference-data entries. */
  private final Lookup lookup;

  /** Cached lookup results keyed by reference-data identifier. */
  private final Map<String, Entry> entries = new HashMap<>();

  /** Whether further lookups are unavailable for this export. */
  private boolean unavailable;

  /**
   * Creates a fresh validation scope. Failures never leak adapter messages or data into the handover.
   *
   * @param mapping selected project mapping
   * @param lookup optional project lookup
   */
  Cfihos20RdlCheck(Cfihos20ReferenceDataMapping mapping, Lookup lookup) {
    this.mapping = mapping;
    this.lookup = lookup;
    unavailable = lookup == null;
  }

  /**
   * Reports the number of distinct completed lookups, including unknown codes.
   *
   * @return count for the assessment
   */
  int count() {
    return entries.size();
  }

  /**
   * Checks the independent release metadata before trusting a code. A failed lookup stops further calls for this export
   * so an intermittent outage cannot look like an authoritative negative result.
   *
   * @param id identifier from the project mapping
   * @param expected family required by the target table
   * @return blocker code or null for a usable reference
   */
  String check(String id, Kind expected) {
    if (mapping.getRelease().isEmpty()) {
      return "MISSING_RDL_RELEASE";
    }
    if (!mapping.isSourceDigestVerified()) {
      return "RDL_DIGEST_NOT_VERIFIED";
    }
    if (unavailable) {
      return "RDL_LOOKUP_UNAVAILABLE";
    }
    if (!entries.containsKey(id)) {
      try {
        entries.put(id, lookup.lookup(id));
      } catch (IOException | RuntimeException ex) {
        unavailable = true;
        return "RDL_LOOKUP_UNAVAILABLE";
      }
    }
    Entry entry = entries.get(id);
    if (entry == null || !id.equals(entry.id)) {
      return "RDL_UNKNOWN_CODE";
    }
    if (entry.edition != mapping.getEdition() || !mapping.getRelease().equals(entry.release)
        || !mapping.getSourceSha256().equals(entry.sha256)) {
      return "RDL_STALE_EVIDENCE";
    }
    if (entry.kind != expected) {
      return "RDL_WRONG_KIND";
    }
    if (entry.state != State.ACTIVE) {
      return entry.state == null ? "RDL_UNKNOWN_STATE" : "RDL_" + entry.state.name();
    }
    return null;
  }

  /**
   * Checks the property against its functional owner and the unit against the property's dimension. The supplied scalar
   * is already expressed in the mapped unit. This method performs no conversion.
   *
   * @param owner functional class
   * @param definition class-specific property and unit ids
   * @return blocker code or null for a valid association
   */
  String property(String owner, PropertyDefinition definition) {
    String id = definition.getPropertyId();
    String failure = check(id, Kind.PROPERTY);
    if (failure != null) {
      return failure;
    }
    Entry property = entries.get(id);
    if (!property.applicableClasses.contains(owner)) {
      return "RDL_PROPERTY_NOT_APPLICABLE";
    }
    String unit = definition.getUnitOfMeasureId();
    if (unit.isEmpty()) {
      return property.dimension.isEmpty() ? null : "MISSING_PROPERTY_UOM";
    }
    failure = check(unit, Kind.UNIT);
    if (failure != null) {
      return failure;
    }
    return property.dimension.isEmpty() || !property.dimension.equals(entries.get(unit).dimension)
        ? "RDL_DIMENSION_MISMATCH"
        : null;
  }
}
