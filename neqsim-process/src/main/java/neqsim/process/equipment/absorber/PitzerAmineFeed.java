package neqsim.process.equipment.absorber;

import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.amines.AmineSystem.AmineType;
import neqsim.thermo.util.amines.PitzerAmineEquilibrium;

/**
 * Apparent solvent inventory shared by the isothermal absorber and the equilibrium stripper. CO2 on a process stream
 * counts all dissolved carbon, including bicarbonate, carbonate and carbamate. Only the Pitzer calculation speciates
 * it.
 *
 * @param type solvent identity
 * @param amineMoles apparent amine flow in mol/s
 * @param fraction amine mass fraction excluding CO2
 * @param loading total CO2 per mole of amine
 * @author NeqSim
 * @version 1.0
 */
record PitzerAmineFeed(AmineType type, double amineMoles, double fraction, double loading) {
  /**
   * Reads an aqueous amine stream, refusing extra solutes or an already speciated electrolyte stream.
   *
   * @param name configured amine
   * @param liquid solvent stream inventory
   * @return apparent feed on a CO2-free solvent basis
   * @throws IllegalArgumentException if the feed or configured amine is unsupported
   */
  static PitzerAmineFeed from(String name, SystemInterface liquid) {
    AmineSolvent solvent = AmineSolvent.fromName(name);
    if ((solvent != AmineSolvent.MEA && solvent != AmineSolvent.MDEA) || liquid.isChemicalSystem()) {
      throw new IllegalArgumentException("Pitzer contact requires apparent MEA or MDEA, water and CO2");
    }
    for (String component : liquid.getComponentNames()) {
      double moles = AmineSolvent.componentMoles(liquid, component);
      if (!Double.isFinite(moles) || moles < 0.0 || (moles > 0.0 && !component.equals(solvent.name())
          && !component.equals("water") && !component.equals("CO2"))) {
        throw new IllegalArgumentException("Unsupported Pitzer solvent amount or component: " + component);
      }
    }
    double amine = solvent.amineMoles(liquid);
    double water = AmineSolvent.componentMoles(liquid, "water");
    if (!(amine > 0.0 && water > 0.0)) {
      throw new IllegalArgumentException("Pitzer contact requires positive flows of water and " + name);
    }
    double mass = solvent.amineMass(liquid);
    double fraction = mass / (mass + water * liquid.getComponent("water").getMolarMass());
    double loading = AmineSolvent.componentMoles(liquid, "CO2") / amine;
    if (loading > PitzerAmineEquilibrium.maximumLoading(AmineType.valueOf(solvent.name()))) {
      throw new IllegalArgumentException("Inlet CO2 loading exceeds the Pitzer range");
    }
    return new PitzerAmineFeed(AmineType.valueOf(solvent.name()), amine, fraction, loading);
  }

  /**
   * Solves a finite contact. For outlet loading q the gas retains G(CO2) - A(q - q_in) mol/s. The solvent can also
   * release CO2 when its initial fugacity is too high. Gas trials use one EOS vapour root, followed by a separate phase
   * stability check of the final gas in the absorber.
   *
   * @param gas dry, flashed gas inlet
   * @param temperatureK common contact temperature in kelvin
   * @param stages ideal countercurrent contacts
   * @return signed mol/s of CO2 transferred to the liquid
   * @throws IllegalArgumentException for unsupported gas or a root outside the loading range
   * @throws IllegalStateException for non-finite or unconverged fugacities
   */
  double uptake(SystemInterface gas, double temperatureK, int stages) {
    checkGas(gas);
    SystemInterface trial = gas.clone();
    trial.setTemperature(temperatureK);
    trial.setForceSinglePhase(PhaseType.GAS);
    double incoming = AmineSolvent.componentMoles(gas, "CO2");
    ReactiveAmineContact contact = (gasCO2, liquidCO2) -> {
      double outlet = PitzerAmineEquilibrium.equilibriumLoading(type, temperatureK, gas.getPressure(), fraction,
          (liquidCO2 + gasCO2) / amineMoles, candidate -> gasFugacity(trial, gasCO2 + liquidCO2, candidate));
      return Math.min(gasCO2, amineMoles * outlet - liquidCO2);
    };
    return contact.countercurrent(stages, incoming, amineMoles * loading);
  }

  /**
   * Checks the carrier gas and excludes co-absorption, particularly of H2S.
   *
   * @param gas gas stream to check
   * @throws IllegalArgumentException if the gas is outside the dry natural gas model
   */
  private static void checkGas(SystemInterface gas) {
    if (gas.isChemicalSystem() || gas.getNumberOfPhases() != 1 || !gas.hasPhaseType(PhaseType.GAS)
        || !gas.hasComponent("CO2") || !(gas.getTotalNumberOfMoles() > AmineSolvent.componentMoles(gas, "CO2"))) {
      throw new IllegalArgumentException("Pitzer contact needs a flashed, single gas phase with CO2 and a carrier");
    }
    for (String component : gas.getComponentNames()) {
      double moles = AmineSolvent.componentMoles(gas, component);
      if (!Double.isFinite(moles) || moles < 0.0 || (moles > 0.0 && !component.equals("CO2")
          && !component.equals("nitrogen") && !gas.getComponent(component).isHydrocarbon())) {
        throw new IllegalArgumentException("Unsupported dry gas amount or component: " + component);
      }
    }
  }

  /**
   * Updates the private gas trial to the inventory at the proposed loading and evaluates gas fugacity.
   *
   * @param trial single-phase gas work fluid
   * @param incoming total stage CO2 in mol/s
   * @param candidate proposed liquid loading in mol/mol
   * @return gas CO2 fugacity in bar
   * @throws IllegalStateException if the fugacity calculation fails
   */
  private double gasFugacity(SystemInterface trial, double incoming, double candidate) {
    double remaining = Math.max(0.0, incoming - amineMoles * candidate);
    trial.addComponent("CO2", remaining - AmineSolvent.componentMoles(trial, "CO2"));
    trial.init(0);
    trial.init(1);
    return trial.getPhase(0).getFugacity("CO2");
  }
}
