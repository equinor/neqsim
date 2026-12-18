package neqsim.process.costestimation.equipmentlist;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import neqsim.process.equipment.distillation.internals.PackingSpecificationLibrary;

/**
 * Physical packed tower represented in a flowsheet by ordered two-phase equilibrium stages. Stage order is from the
 * bottom gas inlet to the top gas outlet. Parameters are preliminary engineering inputs.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PackedColumnSpecification {
  final String name;
  final String tag;
  final List<String> stages;
  final String packingPreset;
  final double hetpM;
  final double designFloodFraction;
  final double endAllowanceM;
  final double designFlowFactor;

  /**
   * Defines the physical equipment boundary and explicit hydraulic and height assumptions.
   *
   * @param name unique equipment name
   * @param tag unique project tag
   * @param stages exact model stage names in bottom-to-top order
   * @param packingPreset registered packing name
   * @param hetpM height equivalent to a theoretical plate, m per equilibrium stage
   * @param designFloodFraction allowable fraction of flooding velocity, between zero and one
   * @param endAllowanceM combined upper and lower non-packed tangent-length allowance, m
   * @param designFlowFactor design to simulated flow ratio, at least one
   */
  public PackedColumnSpecification(String name, String tag, List<String> stages, String packingPreset, double hetpM,
      double designFloodFraction, double endAllowanceM, double designFlowFactor) {
    if (name == null || name.trim().isEmpty() || tag == null || tag.trim().isEmpty() || stages == null
        || stages.isEmpty() || new HashSet<String>(stages).size() != stages.size()) {
      throw new IllegalArgumentException("Provide a unique name, tag and nonempty list of distinct model stages");
    }
    for (String stage : stages) {
      if (stage == null || stage.trim().isEmpty() || stage.equals(name)) {
        throw new IllegalArgumentException("Each stage must have a name distinct from its physical column");
      }
    }
    if (packingPreset == null || (!PackingSpecificationLibrary.contains(packingPreset)
        || !"metal".equalsIgnoreCase(PackingSpecificationLibrary.require(packingPreset).getMaterial()))) {
      throw new IllegalArgumentException("Select a registered metal packing preset: " + packingPreset);
    }
    if (!Double.isFinite(hetpM) || hetpM <= 0 || !(designFloodFraction > 0 && designFloodFraction < 1)
        || !Double.isFinite(endAllowanceM) || endAllowanceM <= 0 || !Double.isFinite(designFlowFactor)
        || designFlowFactor < 1) {
      throw new IllegalArgumentException(
          "Require positive HETP and end allowance, 0 < flood fraction < 1 and flow factor >= 1");
    }
    this.name = name;
    this.tag = tag;
    this.stages = Collections.unmodifiableList(new ArrayList<String>(stages));
    this.packingPreset = packingPreset;
    this.hetpM = hetpM;
    this.designFloodFraction = designFloodFraction;
    this.endAllowanceM = endAllowanceM;
    this.designFlowFactor = designFlowFactor;
  }
}
