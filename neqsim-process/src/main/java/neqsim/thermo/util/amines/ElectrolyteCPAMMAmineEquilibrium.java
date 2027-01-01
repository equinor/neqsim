package neqsim.thermo.util.amines;

import neqsim.thermo.util.amines.AmineSystem.AmineType;
import neqsim.thermo.util.amines.PitzerAmineEquilibrium.Result;

/**
 * Experimental liquid-only diagnostic for CO2 in aqueous MEA and MDEA using electrolyte CPA-MM. Shares the molal water,
 * carbonate, amine dissociation and MEA carbamate equilibria and Henry reference with {@link PitzerAmineEquilibrium}.
 * Only the liquid activities change. This does not change the reaction catalog or run a multiphase flash. The amine ion
 * parameters are unqualified. MEACOO- is treated as nonassociating for its missing association scheme. Water activity
 * can exceed unity and fugacity can exceed total pressure. Do not use for design.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ElectrolyteCPAMMAmineEquilibrium {
  /** Utility class. */
  private ElectrolyteCPAMMAmineEquilibrium() {
  }

  /**
   * Diagnostics for an imposed liquid state. Neither flag is a complete phase stability criterion.
   *
   * @param liquid calculated speciation including free water and CO2 fugacity
   * @param waterActivityAboveUnity true if the water chemical potential exceeds pure liquid water
   * @param fugacityAbovePressure true if CO2 fugacity exceeds the specified total pressure
   */
  public record Diagnostic(Result liquid, boolean waterActivityAboveUnity, boolean fugacityAbovePressure) {
  }

  /**
   * Evaluates an imposed analytical composition for model comparison only.
   *
   * @param type MEA or MDEA
   * @param temperatureK temperature in kelvin
   * @param pressureBar total pressure in bara
   * @param amineMassFraction amine mass fraction before CO2 addition
   * @param loading total moles CO2 per mole amine
   * @return diagnostic species, water activity and CO2 fugacity, without a stability test
   */
  public static Diagnostic diagnose(AmineType type, double temperatureK, double pressureBar, double amineMassFraction,
      double loading) {
    Result liquid = PitzerAmineEquilibrium.speciate(type, temperatureK, pressureBar, amineMassFraction, loading, true);
    return new Diagnostic(liquid, liquid.waterActivity() > 1.0, liquid.co2FugacityBar() > pressureBar);
  }
}
