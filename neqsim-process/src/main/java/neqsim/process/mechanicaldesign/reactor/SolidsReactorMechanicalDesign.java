package neqsim.process.mechanicaldesign.reactor;

import java.util.Locale;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.reactor.BiomassGasifier;
import neqsim.process.equipment.reactor.PyrolysisReactor;
import neqsim.process.mechanicaldesign.EquipmentBoundMechanicalDesign;
import neqsim.process.mechanicaldesign.PartialEquipmentDesign;

/**
 * Dry-feed-based solids inventory and active bed volume for biomass conversion. The user supplies the design holdup per
 * unit feed and the working-bed bulk density.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class SolidsReactorMechanicalDesign extends EquipmentBoundMechanicalDesign implements PartialEquipmentDesign {
  private static final long serialVersionUID = 1000L;
  private double spaceTimeH;
  private double effectiveBulkDensityKgM3;
  private double lengthToDiameter;
  private double solidsInventoryKg;

  /**
   * Creates a dry solids hold-up design.
   *
   * @param unit pyrolysis reactor or gasifier
   */
  public SolidsReactorMechanicalDesign(ProcessEquipmentInterface unit) {
    super(unit);
    setVolumeTotal(0.0);
  }

  /**
   * Sets a project- or pilot-based dry feed loading criterion for the process bed.
   *
   * @param inventoryHours bed inventory in kg divided by dry feed rate in kg/h
   * @param bedDensityKgM3 mass of bed inventory per unit active bulk bed volume
   * @param aspectRatio active bed depth divided by inside diameter
   */
  public void setBedBasis(double inventoryHours, double bedDensityKgM3, double aspectRatio) {
    if (!Double.isFinite(inventoryHours) || inventoryHours <= 0.0 || !Double.isFinite(bedDensityKgM3)
        || bedDensityKgM3 <= 0.0 || !Double.isFinite(aspectRatio) || aspectRatio <= 0.0) {
      throw new IllegalArgumentException(
          "Bed inventory basis, bulk density and aspect ratio must be finite and positive");
    }
    spaceTimeH = inventoryHours;
    effectiveBulkDensityKgM3 = bedDensityKgM3;
    lengthToDiameter = aspectRatio;
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    solidsInventoryKg = 0.0;
    setInnerDiameter(0.0);
    setTantanLength(0.0);
    setVolumeTotal(0.0);
    ProcessEquipmentInterface unit = getProcessEquipment();
    double feedKgH;
    if (unit instanceof BiomassGasifier) {
      feedKgH = ((BiomassGasifier) unit).getDryBiomassFeedKgH();
    } else if (unit instanceof PyrolysisReactor) {
      feedKgH = ((PyrolysisReactor) unit).getDryBiomassFeedKgH();
    } else {
      throw new IllegalArgumentException("A reactor with a dry biomass feed is required");
    }
    if (!Double.isFinite(feedKgH) || feedKgH <= 0.0 || spaceTimeH <= 0.0) {
      throw new IllegalStateException("Specify dry biomass feed rate and active bed design basis");
    }
    solidsInventoryKg = feedKgH * spaceTimeH;
    double volume = solidsInventoryKg / effectiveBulkDensityKgM3;
    double diameter = Math.cbrt(4.0 * volume / (Math.PI * lengthToDiameter));
    setVolumeTotal(volume);
    setInnerDiameter(diameter);
    setTantanLength(lengthToDiameter * diameter);
  }

  /**
   * Returns the dry solids contained in the active bed.
   *
   * @return solids inventory in kg
   */
  public double getSolidsInventoryKg() {
    return solidsInventoryKg;
  }

  /** {@inheritDoc} */
  @Override
  public String getScopeDescription() {
    return "Active solids bed only. Freeboard, refractory, pressure shell, transport and mixing internals, package weight and price require separate engineering.";
  }

  /** {@inheritDoc} */
  @Override
  public String getSizeDescription() {
    return solidsInventoryKg > 0.0
        ? String.format(Locale.ROOT, "%.3g kg solids, %.3g m3 bulk bed, %.3g m ID x %.3g m bed depth",
            solidsInventoryKg, getVolumeTotal(), getInnerDiameter(), getTantanLength())
        : "";
  }
}
