package neqsim.process.mechanicaldesign.reactor;

import java.util.Locale;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.TwoPortInterface;
import neqsim.process.equipment.reactor.AutothermalReformer;
import neqsim.process.equipment.reactor.FurnaceBurner;
import neqsim.process.equipment.reactor.MultiBurnerFiredHeater;
import neqsim.process.equipment.reactor.PartialOxidationReactor;
import neqsim.process.equipment.reactor.SyngasBurnerZone;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.EquipmentBoundMechanicalDesign;
import neqsim.process.mechanicaldesign.PartialEquipmentDesign;

/**
 * Preliminary hot-zone capacity based on solved actual gas flow and specified hot-gas hold-up time. The POX and ATR
 * routes use the combustion-zone exit before quenching or downstream catalytic reaction.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class ReactionChamberMechanicalDesign extends EquipmentBoundMechanicalDesign implements PartialEquipmentDesign {
  private static final long serialVersionUID = 1000L;
  private double hotGasResidenceTimeS;
  private double lengthToDiameter;

  /**
   * Constructs the hot-zone design.
   *
   * @param unit combustion chamber or burner with a solved hot product stream
   */
  public ReactionChamberMechanicalDesign(ProcessEquipmentInterface unit) {
    super(unit);
    setVolumeTotal(0.0);
  }

  /**
   * Selects a hot-gas residence criterion and a cylindrical clear-zone aspect ratio.
   *
   * @param seconds target hot-zone hold-up time in seconds
   * @param ratio clear length divided by clear chamber diameter
   */
  public void setHotZoneBasis(double seconds, double ratio) {
    if (!Double.isFinite(seconds) || seconds <= 0.0 || !Double.isFinite(ratio) || ratio <= 0.0) {
      throw new IllegalArgumentException("Hot gas residence time and chamber L/D must be finite and positive");
    }
    hotGasResidenceTimeS = seconds;
    lengthToDiameter = ratio;
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    setVolumeTotal(0.0);
    setInnerDiameter(0.0);
    setTantanLength(0.0);
    ProcessEquipmentInterface equipment = getProcessEquipment();
    if (equipment instanceof MultiBurnerFiredHeater) {
      MultiBurnerFiredHeater heater = (MultiBurnerFiredHeater) equipment;
      if (heater.getChamberDiameterM() > 0.0 && heater.getChamberLengthM() > 0.0) {
        setInnerDiameter(heater.getChamberDiameterM());
        setTantanLength(heater.getChamberLengthM());
        setVolumeTotal(Math.PI * getInnerDiameter() * getInnerDiameter() * getTantanLength() / 4.0);
        return;
      }
    }
    if (hotGasResidenceTimeS <= 0.0 || lengthToDiameter <= 0.0) {
      throw new IllegalStateException("Specify the hot-zone residence time and cylindrical L/D for sizing");
    }
    StreamInterface hot = hotProduct(equipment);
    if (equipment.getCalculationIdentifier() == null || hot == null) {
      throw new IllegalStateException("Run the combustion model before hot-gas hold-up sizing");
    }
    if (!hot.getThermoSystem().hasPhaseType("gas")) {
      throw new IllegalStateException("No gas phase in the hot reaction outlet");
    }
    int gasPhase = hot.getThermoSystem().getPhaseNumberOfPhase("gas");
    double gasFraction = hot.getThermoSystem().getVolumeFraction(gasPhase);
    double volume = gasFraction * hot.getFlowRate("m3/hr") / 3600.0 * hotGasResidenceTimeS;
    if (!Double.isFinite(volume) || volume <= 0.0) {
      throw new IllegalStateException("Hot outlet actual gas volume flow must be finite and positive");
    }
    double diameter = Math.cbrt(4.0 * volume / (Math.PI * lengthToDiameter));
    setVolumeTotal(volume);
    setInnerDiameter(diameter);
    setTantanLength(lengthToDiameter * diameter);
  }

  /**
   * Locates the hot outlet upstream of any quench or catalytic bed.
   *
   * @param equipment combustion model
   * @return hot product or null before running
   */
  private static StreamInterface hotProduct(ProcessEquipmentInterface equipment) {
    if (equipment instanceof FurnaceBurner) {
      return ((FurnaceBurner) equipment).getOutletStream();
    }
    SyngasBurnerZone zone;
    if (equipment instanceof AutothermalReformer) {
      zone = ((AutothermalReformer) equipment).getBurnerZone();
    } else if (equipment instanceof PartialOxidationReactor) {
      zone = ((PartialOxidationReactor) equipment).getBurnerZone();
    } else if (equipment instanceof TwoPortInterface) {
      return ((TwoPortInterface) equipment).getOutletStream();
    } else {
      throw new IllegalArgumentException("Equipment has no supported hot-product stream");
    }
    return zone == null ? null : zone.getOutletStream();
  }

  /** {@inheritDoc} */
  @Override
  public String getScopeDescription() {
    return "Clear hot reaction chamber only. Refractory, pressure shell, burner hardware, connected beds, package weight and price require separate engineering.";
  }

  /** {@inheritDoc} */
  @Override
  public String getSizeDescription() {
    return getVolumeTotal() > 0.0
        ? String.format(Locale.ROOT, "%.3g m3 hot zone, %.3g m ID x %.3g m clear length", getVolumeTotal(),
            getInnerDiameter(), getTantanLength())
        : "";
  }
}
