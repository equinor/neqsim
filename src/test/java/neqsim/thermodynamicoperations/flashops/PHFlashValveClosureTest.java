package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

class PHFlashValveClosureTest {
  @Test
  void flashingLiquidValveConservesEnthalpyAndMatchesEquilibriumSplit() {
    SystemInterface fluid = new SystemSrkEos(310.0, 30.0);
    fluid.addComponent("propane", 65.0, "mol/sec");
    fluid.addComponent("n-butane", 35.0, "mol/sec");
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(false);
    Stream feed = new Stream("LPG feed", fluid);
    feed.run();
    SystemInterface inlet = feed.getThermoSystem();
    inlet.init(2);
    double inletEnthalpy = inlet.getEnthalpy();

    ThrottlingValve valve = new ThrottlingValve("LPG valve", feed);
    valve.setOutletPressure(4.0);
    valve.run();
    SystemInterface outlet = valve.getOutletStream().getThermoSystem();
    outlet.init(2);

    // Independent reference: bisect cold SRK TP flashes at 4 bara until H(T) equals the inlet enthalpy.
    assertEquals(4.0, outlet.getPressure(), 1e-8, "Outlet pressure (bara)");
    assertEquals(2, outlet.getNumberOfPhases(), "Flashed LPG should contain gas and oil");
    assertAll(
        () -> assertEquals(0.0, outlet.getEnthalpy() - inletEnthalpy, 1e-7 * Math.abs(inletEnthalpy),
            "Outlet minus inlet enthalpy flow (W)"),
        () -> assertEquals(280.532286305, outlet.getTemperature(), 1e-4, "Outlet temperature (K)"),
        () -> assertEquals(0.219330502, outlet.getPhase("gas").getBeta(), 1e-6, "Gas mole fraction"),
        () -> assertEquals(0.780669498, outlet.getPhase("oil").getBeta(), 1e-6, "Oil mole fraction"),
        () -> assertEquals(0.848490530, outlet.getPhase("gas").getComponent("propane").getx(), 1e-6, "Gas propane"),
        () -> assertEquals(0.594233728, outlet.getPhase("oil").getComponent("propane").getx(), 1e-6, "Oil propane"));
  }
}
