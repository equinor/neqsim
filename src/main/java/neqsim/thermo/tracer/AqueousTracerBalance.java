package neqsim.thermo.tracer;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.thermo.system.SystemInterface;

/**
 * Immutable independently sampled outlet balance from a native separator tracer operation.
 *
 * <p>
 * Quantities are kg on a fluid inventory basis and kg/s for process streams. Originating carrier is the pre-entrainment
 * aqueous-phase material (or dry liquid); water-component amounts additionally sample every actual product
 * independently, including vapor and dissolved water. No product amount is calculated by subtracting the other products
 * from the feed.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class AqueousTracerBalance implements Serializable {
  private static final long serialVersionUID = 1000L;
  private final AqueousTracerState inlet;
  private final double inletCarrierKg;
  private final double inletWaterKg;
  private final String carrierBasis;
  private final Map<String, AqueousTracerState> outlets;
  private final Map<String, Double> outletCarrierKg;
  private final Map<String, Double> outletWaterKg;

  /**
   * Freezes actual native product states and independent carrier/water measurements.
   *
   * @param inlet feed tracer material
   * @param carrier feed original carrier mass
   * @param water feed total water-component mass
   * @param basis original carrier interpretation
   * @param names outlet labels
   * @param carriers independently transported originating carrier for each product
   * @param products actual initialized product fluids
   */
  AqueousTracerBalance(AqueousTracerState inlet, double carrier, double water, String basis, String[] names,
      double[] carriers, SystemInterface[] products) {
    this.inlet = inlet;
    inletCarrierKg = carrier;
    inletWaterKg = water;
    carrierBasis = basis;
    Map<String, AqueousTracerState> amounts = new LinkedHashMap<String, AqueousTracerState>();
    Map<String, Double> carrierAmounts = new LinkedHashMap<String, Double>();
    Map<String, Double> waterAmounts = new LinkedHashMap<String, Double>();
    for (int index = 0; index < names.length; index++) {
      if (names[index] == null || names[index].trim().isEmpty() || amounts.containsKey(names[index])) {
        throw new IllegalArgumentException("Balance product names must be nonblank and distinct");
      }
      amounts.put(names[index], products[index].getAqueousTracerState());
      carrierAmounts.put(names[index], carriers[index]);
      waterAmounts.put(names[index], AqueousTracerPartition.waterMass(products[index]));
    }
    outlets = Collections.unmodifiableMap(amounts);
    outletCarrierKg = Collections.unmodifiableMap(carrierAmounts);
    outletWaterKg = Collections.unmodifiableMap(waterAmounts);
  }

  /** @return immutable inlet tracer state */
  public AqueousTracerState getInlet() {
    return inlet;
  }

  /** @return immutable independently sampled outlet tracer states */
  public Map<String, AqueousTracerState> getOutlets() {
    return outlets;
  }

  /** @return feed original carrier mass in kg on the fluid basis */
  public double getInletCarrierKg() {
    return inletCarrierKg;
  }

  /** @return feed total water-component mass in kg on the fluid basis */
  public double getInletWaterKg() {
    return inletWaterKg;
  }

  /** @return original carrier interpretation */
  public String getCarrierBasis() {
    return carrierBasis;
  }

  /** @return independently transported original carrier masses by outlet */
  public Map<String, Double> getOutletCarrierKg() {
    return outletCarrierKg;
  }

  /** @return independently sampled total water-component masses by outlet */
  public Map<String, Double> getOutletWaterKg() {
    return outletWaterKg;
  }

  /**
   * Computes a diagnostic residual from all independently measured outlet tracer amounts.
   *
   * @param name tracer identity
   * @return outlet sum minus inlet in kg on the fluid basis
   */
  public double getTracerResidualKg(String name) {
    double total = 0.0;
    for (AqueousTracerState outlet : outlets.values()) {
      total += outlet.getMassKg(name);
    }
    return total - inlet.getMassKg(name);
  }

  /** @return original carrier outlet sum minus inlet, in kg on the fluid basis */
  public double getCarrierResidualKg() {
    double total = 0.0;
    for (double value : outletCarrierKg.values()) {
      total += value;
    }
    return total - inletCarrierKg;
  }

  /** @return independently sampled water-component outlet sum minus inlet, in kg on the fluid basis */
  public double getWaterResidualKg() {
    double total = 0.0;
    for (double value : outletWaterKg.values()) {
      total += value;
    }
    return total - inletWaterKg;
  }

  /**
   * Returns detached primitive report data with an explicit extensive basis.
   *
   * @return balance fields, with no live fluid or mutable internal references
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("basis", "KG_ON_FLUID_BASIS_KG_PER_SECOND_FOR_PROCESS_STREAMS");
    result.put("carrierBasis", carrierBasis);
    result.put("inletTracers", inlet.toMap());
    result.put("inletCarrierKg", inletCarrierKg);
    result.put("inletWaterKg", inletWaterKg);
    Map<String, Object> rows = new LinkedHashMap<String, Object>();
    for (Map.Entry<String, AqueousTracerState> outlet : outlets.entrySet()) {
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("tracers", outlet.getValue().toMap());
      row.put("originatingCarrierKg", outletCarrierKg.get(outlet.getKey()));
      row.put("totalWaterComponentKg", outletWaterKg.get(outlet.getKey()));
      rows.put(outlet.getKey(), row);
    }
    result.put("outlets", rows);
    result.put("carrierResidualKg", getCarrierResidualKg());
    result.put("waterResidualKg", getWaterResidualKg());
    Map<String, Double> residuals = new LinkedHashMap<String, Double>();
    for (String name : inlet.getTracers().keySet()) {
      residuals.put(name, getTracerResidualKg(name));
    }
    result.put("tracerResidualsKg", residuals);
    return result;
  }
}
