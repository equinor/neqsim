package neqsim.process.mechanicaldesign.designstandards;

import neqsim.process.equipment.separator.Separator;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.MechanicalDesignMarginResult;

/**
 * PressureVesselDesignStandard class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class PressureVesselDesignStandard extends DesignStandard {
  /**
   * Estimates cylindrical shell and two 2:1 ellipsoidal head masses from their mean surface area. The heads are assumed
   * to use the stated shell thickness. Excludes nozzles, internals and supports.
   *
   * @param innerDiameterM internal shell diameter in m
   * @param tangentLengthM straight barrel length in m
   * @param wallThicknessM nominal wall thickness in m
   * @param densityKgM3 construction material density in kg/m3
   * @return estimated steel mass in kg
   */
  public static double estimateShellAndHeadsMass(double innerDiameterM, double tangentLengthM, double wallThicknessM,
      double densityKgM3) {
    for (double value : new double[] {innerDiameterM, tangentLengthM, wallThicknessM, densityKgM3}) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalArgumentException("Positive finite shell dimensions and material density required");
      }
    }
    double meanDiameter = innerDiameterM + wallThicknessM;
    double eccentricity = Math.sqrt(0.75);
    double headArea = Math.PI * meanDiameter * meanDiameter / 2.0
        * (1.0 + 0.25 * Math.log((1.0 + eccentricity) / (1.0 - eccentricity)) / (2.0 * eccentricity));
    return (Math.PI * meanDiameter * tangentLengthM + headArea) * wallThicknessM * densityKgM3;
  }

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  private final MechanicalDesignMarginResult safetyMargins;

  /**
   * Constructor for PressureVesselDesignStandard.
   *
   * @param name a {@link java.lang.String} object
   * @param equipmentInn a {@link neqsim.process.mechanicaldesign.MechanicalDesign} object
   */
  public PressureVesselDesignStandard(String name, MechanicalDesign equipmentInn) {
    super(name, equipmentInn);
    safetyMargins = computeSafetyMargins();
  }

  /**
   * Calculates wall thickness using the separator's current internal diameter.
   *
   * @return wall thickness in metres, including corrosion allowance
   */
  public double calcWallThickness() {
    checkSupportedStandard();
    return calcWallThickness(((Separator) equipment.getProcessEquipment()).getInternalDiameter());
  }

  /**
   * Calculates wall thickness for an explicitly sized vessel without applying geometry to the process equipment.
   *
   * @param innerDiameter vessel internal diameter in metres
   * @return wall thickness in metres, including the configured corrosion allowance in millimetres
   * @throws UnsupportedOperationException if the selected pressure-vessel code is not implemented
   */
  public double calcWallThickness(double innerDiameter) {
    return calcWallThickness(innerDiameter, equipment.getMaxOperationPressure());
  }

  /**
   * Sizes a shell at a specified internal differential design pressure.
   *
   * @param innerDiameter inside diameter in metres
   * @param differentialPressureBar design pressure above external pressure in bar
   * @return required wall thickness including corrosion allowance, in metres
   * @throws IllegalArgumentException if the diameter or internal differential pressure is negative or non-finite
   * @throws UnsupportedOperationException if the selected pressure-vessel code is not implemented
   */
  public double calcWallThickness(double innerDiameter, double differentialPressureBar) {
    if (!Double.isFinite(innerDiameter) || innerDiameter < 0.0 || !Double.isFinite(differentialPressureBar)
        || differentialPressureBar < 0.0) {
      throw new IllegalArgumentException(
          "Finite non-negative diameter and internal differential pressure are required");
    }
    checkSupportedStandard();
    double wallT = 0;
    MaterialPlateDesignStandard matPlateStyandard = ((MaterialPlateDesignStandard) equipment.getDesignStandard()
        .get("material plate design codes"));
    JointEfficiencyPlateStandard JEPlateStyandard = ((JointEfficiencyPlateStandard) equipment.getDesignStandard()
        .get("plate Joint Efficiency design codes"));
    double maxAllowableStress = matPlateStyandard.getDivisionClass();
    double jointEfficiency = JEPlateStyandard.getJEFactor();

    if (standardName.equals("ASME - Pressure Vessel Code") || standardName.startsWith("ASME-VIII-Div1")) {
      wallT = differentialPressureBar / 10.0 * innerDiameter * 1e3
          / (2.0 * maxAllowableStress * jointEfficiency - 1.2 * differentialPressureBar / 10.0)
          + equipment.getCorrosionAllowance();
    } else if (standardName.equals("BS 5500 - Pressure Vessel") || standardName.startsWith("PD-5500")) {
      wallT = differentialPressureBar / 10.0 * innerDiameter * 1e3 / (2.0 * maxAllowableStress - jointEfficiency / 10.0)
          + equipment.getCorrosionAllowance();
    } else if (standardName.equals("European Code") || standardName.startsWith("EN-13445")) {
      wallT = differentialPressureBar / 10.0 * innerDiameter / 2.0 * 1e3
          / (2.0 * maxAllowableStress * jointEfficiency - 0.2 * differentialPressureBar / 10.0)
          + equipment.getCorrosionAllowance();
    } else {
      wallT = differentialPressureBar / 10.0 * innerDiameter / 2.0 * 1e3
          / (2.0 * maxAllowableStress * jointEfficiency - 0.2 * differentialPressureBar / 10.0)
          + equipment.getCorrosionAllowance();
    }
    return wallT / 1000.0; // return wall thickness in meter
  }

  private void checkSupportedStandard() {
    if (standardName.startsWith("ASME-VIII-Div2") || standardName.startsWith("API-620")
        || standardName.startsWith("API-625") || standardName.startsWith("API-650")) {
      throw new UnsupportedOperationException(
          "No edition-specific pressure-vessel calculation is implemented for " + standardName);
    }
  }

  public MechanicalDesignMarginResult getSafetyMargins() {
    return safetyMargins;
  }
}
