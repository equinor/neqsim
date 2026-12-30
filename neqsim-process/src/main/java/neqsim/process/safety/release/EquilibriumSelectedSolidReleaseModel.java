package neqsim.process.safety.release;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import neqsim.process.safety.release.ReleaseFlowResult.Diagnostic;
import neqsim.process.safety.release.ReleaseFlowResult.Station;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Choked short-opening adapter with one selected pure solid at the equilibrium ambient station.
 *
 * <p>
 * The caller supplies both the only permitted solid component and a pressure at which the ordinary
 * {@link HomogeneousEquilibriumReleaseModel} must remain choked and solid-free. The restriction rate and throat are
 * therefore calculated without solid-bearing flow. At the lower receiving pressure this model solves temperature so a
 * selected-component TP-solid flash has the upstream specific entropy, then derives the common bulk velocity from
 * stagnation enthalpy. The complete EOS phase split, phase compositions and phase densities are retained in the ambient
 * station.
 * </p>
 *
 * <p>
 * This is a bounded equilibrium thermodynamic adapter, not particle or restriction-flow physics. It requires a
 * water-free mixture, exactly one stable pure-solid species, a solid-free choked restriction boundary, zero phase slip
 * and one common temperature. It does not predict solid at the restriction, particle size, nucleation, deposition,
 * agglomeration or transport.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0.0
 */
public final class EquilibriumSelectedSolidReleaseModel implements ReleaseFlowModel {
  private static final long serialVersionUID = 1L;
  private static final int ENTROPY_SCAN_INTERVALS = 64;
  private static final int ENTROPY_BISECTION_ITERATIONS = 100;
  private static final double MINIMUM_TEMPERATURE_FRACTION = 0.25;
  private static final double COMPONENT_MOLE_FRACTION_TOLERANCE = 1.0e-12;
  private static final double SOLID_MASS_FRACTION_TOLERANCE = 1.0e-12;

  private final String solidComponentName;
  private final double solidFreeRestrictionPressurePa;

  /**
   * Creates an explicitly configured selected-solid ambient adapter.
   *
   * @param solidComponentName component permitted to form the one pure solid phase
   * @param solidFreeRestrictionPressurePa absolute pressure in Pa at which HEM must remain choked and solid-free
   */
  public EquilibriumSelectedSolidReleaseModel(String solidComponentName, double solidFreeRestrictionPressurePa) {
    if (solidComponentName == null || solidComponentName.trim().isEmpty()) {
      throw new IllegalArgumentException("Selected solid component is required");
    }
    this.solidComponentName = solidComponentName.trim();
    this.solidFreeRestrictionPressurePa = ReleaseFlowRequest.positive(solidFreeRestrictionPressurePa,
        "solid-free restriction pressure");
  }

  /** @return stable model identifier */
  @Override
  public String getModelId() {
    return "equilibrium-selected-solid-mixture-orifice";
  }

  /** @return numerical model version */
  @Override
  public String getModelVersion() {
    return "1.0.0";
  }

  /** @return caller-declared component permitted to form the pure solid phase */
  public String getSolidComponentName() {
    return solidComponentName;
  }

  /** @return caller-declared solid-free restriction boundary in absolute Pa */
  public double getSolidFreeRestrictionPressurePa() {
    return solidFreeRestrictionPressurePa;
  }

  /** {@inheritDoc} */
  @Override
  public ReleaseModelEvidence getEvidence() {
    return new ReleaseModelEvidence("equilibrium-selected-solid-mixture-orifice:1.0.0",
        Arrays.asList("WATER_FREE_MIXTURE", "CHOKED_SHORT_ORIFICE", "ONE_SELECTED_PURE_SOLID",
            "EQUILIBRIUM_SOLID_AMBIENT_EXPANSION"),
        Arrays.asList("CALLER_DECLARED_SOLID_FREE_RESTRICTION_PRESSURE", "SOLID_FREE_THROAT_REQUIRED",
            "ZERO_PHASE_SLIP", "NO_PARTICLE_SIZE_DISTRIBUTION", "NO_NUCLEATION_OR_DEPOSITION",
            "NO_SOLID_RESTRICTION_FLOW", "NO_ENGINEERING_QUALIFICATION"),
        Arrays.asList(new ReleaseModelEvidence.Record("selected-solid-entropy-energy-closure",
            ReleaseModelEvidence.Type.ANALYTICAL,
            "src/test/java/neqsim/process/safety/release/EquilibriumSelectedSolidReleaseModelTest.java",
            "Selected-component TP-solid equilibrium with component, entropy and stagnation-energy closure across "
                + "nearby methane/CO2 compositions and receiving pressures",
            false)));
  }

  /** {@inheritDoc} */
  @Override
  public ReleaseFlowResult calculate(ReleaseFlowRequest request) {
    try {
      if (request == null) {
        throw new IllegalArgumentException("Request required");
      }
      request.requireShortOpening();
      SystemInterface source = request.getFluid();
      String resolvedSolidComponent = resolveSelectedComponent(source);
      requireWaterFree(source);
      if (request.getBackPressurePa() >= solidFreeRestrictionPressurePa) {
        throw new UnsupportedOperationException(
            "Receiving pressure must be below the declared solid-free restriction pressure");
      }
      if (source.getPressure() * 1.0e5 <= solidFreeRestrictionPressurePa) {
        throw new UnsupportedOperationException("Upstream pressure must exceed the solid-free restriction boundary");
      }
      ReleaseFlowResult restriction = new HomogeneousEquilibriumReleaseModel()
          .calculate(copyAtBackPressure(request, solidFreeRestrictionPressurePa));
      if (!restriction.isUsable()) {
        Diagnostic failure = restriction.getDiagnostics().get(0);
        boolean unsupported = restriction.getStatus() == ReleaseFlowResult.Status.UNSUPPORTED;
        return ReleaseFlowResult.failure(this, unsupported, "RESTRICTION_PLANE_" + failure.getCode(),
            failure.getMessage());
      }
      if (!restriction.isChoked()) {
        throw new UnsupportedOperationException(
            "Selected-solid ambient adapter requires a choked restriction rate independent of receiving pressure");
      }
      ReleaseState upstream = restriction.getStations().get(Station.UPSTREAM_STAGNATION);
      SystemInterface ambientFluid = solveAmbientEntropy(source, resolvedSolidComponent, request.getBackPressurePa(),
          upstream.getEntropyJkgK());
      double solidMassFraction = selectedSolidMassFraction(ambientFluid, resolvedSolidComponent);
      if (solidMassFraction <= SOLID_MASS_FRACTION_TOLERANCE) {
        throw new UnsupportedOperationException(
            "Selected component does not form a resolved solid phase at the isentropic ambient state");
      }
      rejectAdditionalSolidSpecies(source, resolvedSolidComponent, ambientFluid.getTemperature(),
          request.getBackPressurePa());
      // Keep the caloric-property dependency explicit at the point of use. The entropy solver
      // already initializes its accepted TP-solid state, but this local init also makes the
      // enthalpy closure robust to future solver refactoring.
      ambientFluid.init(3);
      double kineticEnergyJkg = upstream.getEnthalpyJkg() - ambientFluid.getEnthalpy("J/kg");
      if (!Double.isFinite(kineticEnergyJkg) || kineticEnergyJkg < 0.0) {
        throw new IllegalStateException("Selected-solid ambient state does not close stagnation enthalpy");
      }
      double velocityMs = Math.sqrt(2.0 * kineticEnergyJkg);
      ReleaseState ambient = ReleaseState.fromFluid(ambientFluid, velocityMs);
      Map<Station, ReleaseState> states = new EnumMap<Station, ReleaseState>(Station.class);
      states.putAll(restriction.getStations());
      states.put(Station.AMBIENT_EXPANDED, ambient);
      List<Diagnostic> diagnostics = restrictionDiagnostics(restriction);
      diagnostics.add(new Diagnostic("SELECTED_SOLID_MODEL_ASSUMPTIONS",
          "Solid-free HEM restriction; isentropic equilibrium selected-solid ambient state with zero phase slip"));
      diagnostics.add(
          new Diagnostic("SOLID_FREE_RESTRICTION_BOUNDARY", "HEM restriction boundary=" + solidFreeRestrictionPressurePa
              + " Pa; accepted only because the restriction " + "remained choked and solid-free"));
      diagnostics.add(new Diagnostic("AMBIENT_SELECTED_SOLID_EQUILIBRIUM",
          "Selected solid=" + resolvedSolidComponent + "; pressure=" + ambient.getPressurePa() + " Pa; temperature="
              + ambient.getTemperatureK() + " K; solid mass fraction=" + solidMassFraction));
      diagnostics.add(new Diagnostic("AMBIENT_ENTROPY_CLOSURE",
          "Specific entropy residual=" + (ambient.getEntropyJkgK() - upstream.getEntropyJkgK())
              + " J/(kg K); accepted tolerance=" + entropyTolerance(upstream.getEntropyJkgK()) + " J/(kg K)"));
      diagnostics.add(new Diagnostic("SELECTED_SOLID_FLOW_LIMITATIONS",
          "Water-free mixture and one selected pure solid only; zero slip and one equilibrium temperature; no "
              + "particle size, nucleation, deposition, transport or solid throat flow"));
      boolean warning = restriction.getStatus() == ReleaseFlowResult.Status.VALID_WITH_WARNINGS;
      return ReleaseFlowResult.success(this, restriction.getMassFlowRateKgS(), true, states, diagnostics,
          restriction.getThroatSoundSpeedMs(), warning);
    } catch (UnsupportedOperationException ex) {
      return ReleaseFlowResult.failure(this, true, "UNSUPPORTED_PHYSICS", ex.getMessage());
    } catch (RuntimeException ex) {
      return ReleaseFlowResult.failure(this, false, "CALCULATION_FAILED", ex.getMessage());
    }
  }

  /**
   * Resolves the caller-selected component against the request composition.
   *
   * @param source defensive request fluid
   * @return canonical component name from the thermodynamic system
   */
  private String resolveSelectedComponent(SystemInterface source) {
    for (int component = 0; component < source.getNumberOfComponents(); component++) {
      String candidate = source.getComponent(component).getComponentName();
      if (candidate.equalsIgnoreCase(solidComponentName)) {
        double moleFraction = source.getComponent(component).getNumberOfmoles() / source.getTotalNumberOfMoles();
        if (!Double.isFinite(moleFraction) || moleFraction <= COMPONENT_MOLE_FRACTION_TOLERANCE) {
          throw new UnsupportedOperationException("Selected solid component is absent from the mixture inventory");
        }
        return candidate;
      }
    }
    throw new UnsupportedOperationException("Selected solid component is not present in the mixture");
  }

  /**
   * Rejects water because hydrate or ice coexistence is outside the one-selected-solid scope.
   *
   * @param source defensive request fluid
   */
  private static void requireWaterFree(SystemInterface source) {
    for (int component = 0; component < source.getNumberOfComponents(); component++) {
      if ("water".equalsIgnoreCase(source.getComponent(component).getComponentName())) {
        double moleFraction = source.getComponent(component).getNumberOfmoles() / source.getTotalNumberOfMoles();
        if (Double.isFinite(moleFraction) && moleFraction > COMPONENT_MOLE_FRACTION_TOLERANCE) {
          throw new UnsupportedOperationException(
              "Water, hydrate and ice coexistence are outside the one-selected-solid model scope");
        }
      }
    }
  }

  /**
   * Copies a request while replacing only its receiving pressure.
   *
   * @param request original immutable request
   * @param backPressurePa replacement absolute pressure in Pa
   * @return copied short-opening request
   */
  private static ReleaseFlowRequest copyAtBackPressure(ReleaseFlowRequest request, double backPressurePa) {
    if (request.hasSelectedUpstreamPhase()) {
      return ReleaseFlowRequest.forSelectedPhase(request.getFluid(), request.getSelectedUpstreamPhase(),
          request.getDiameterM(), request.getDischargeCoefficient(), backPressurePa);
    }
    return new ReleaseFlowRequest(request.getFluid(), request.getDiameterM(), request.getDischargeCoefficient(),
        backPressurePa);
  }

  /**
   * Retains restriction diagnostics without mislabelling the replacement solid ambient station.
   *
   * @param restriction accepted solid-free HEM restriction calculation
   * @return mutable diagnostics for this model result
   */
  private static List<Diagnostic> restrictionDiagnostics(ReleaseFlowResult restriction) {
    List<Diagnostic> diagnostics = new ArrayList<Diagnostic>();
    for (Diagnostic diagnostic : restriction.getDiagnostics()) {
      boolean delegatedAssumption = "MODEL_ASSUMPTIONS".equals(diagnostic.getCode());
      boolean replacedAmbientAssessment = "SOLID_RISK_ASSESSED".equals(diagnostic.getCode())
          && diagnostic.getMessage().startsWith(Station.AMBIENT_EXPANDED.name() + ":");
      if (!delegatedAssumption && !replacedAmbientAssessment) {
        diagnostics.add(diagnostic);
      }
    }
    return diagnostics;
  }

  /**
   * Solves the selected-solid equilibrium state whose specific entropy equals the upstream value.
   *
   * @param source composition and EOS source
   * @param componentName canonical selected solid component
   * @param pressurePa ambient absolute pressure in Pa
   * @param targetEntropyJkgK upstream specific entropy in J/(kg K)
   * @return converged selected-solid equilibrium system
   */
  private static SystemInterface solveAmbientEntropy(SystemInterface source, String componentName, double pressurePa,
      double targetEntropyJkgK) {
    ComponentInterface component = source.getComponent(componentName);
    double tripleTemperatureK = ReleaseFlowRequest.positive(component.getTriplePointTemperature(),
        componentName + " triple-point temperature");
    double minimumTemperatureK = Math.max(1.0, MINIMUM_TEMPERATURE_FRACTION * tripleTemperatureK);
    EntropyPoint previous = null;
    EntropyPoint lower = null;
    EntropyPoint upper = null;
    for (int interval = 0; interval <= ENTROPY_SCAN_INTERVALS; interval++) {
      double fraction = ((double) interval) / ENTROPY_SCAN_INTERVALS;
      double temperatureK = minimumTemperatureK + fraction * (tripleTemperatureK - minimumTemperatureK);
      EntropyPoint current;
      try {
        current = entropyPoint(source, componentName, pressurePa, temperatureK, targetEntropyJkgK);
      } catch (RuntimeException ex) {
        previous = null;
        continue;
      }
      if (Math.abs(current.residualJkgK) <= entropyTolerance(targetEntropyJkgK)) {
        return current.fluid;
      }
      if (previous != null && oppositeSigns(previous.residualJkgK, current.residualJkgK)) {
        lower = previous;
        upper = current;
        break;
      }
      previous = current;
    }
    if (lower == null || upper == null) {
      throw new UnsupportedOperationException(
          "No continuous selected-solid entropy bracket was found below the component triple temperature");
    }
    EntropyPoint best = Math.abs(lower.residualJkgK) < Math.abs(upper.residualJkgK) ? lower : upper;
    for (int iteration = 0; iteration < ENTROPY_BISECTION_ITERATIONS; iteration++) {
      double midpointTemperatureK = 0.5 * (lower.temperatureK + upper.temperatureK);
      EntropyPoint midpoint = entropyPoint(source, componentName, pressurePa, midpointTemperatureK, targetEntropyJkgK);
      if (Math.abs(midpoint.residualJkgK) < Math.abs(best.residualJkgK)) {
        best = midpoint;
      }
      if (Math.abs(midpoint.residualJkgK) <= entropyTolerance(targetEntropyJkgK)) {
        return midpoint.fluid;
      }
      if (oppositeSigns(lower.residualJkgK, midpoint.residualJkgK)) {
        upper = midpoint;
      } else {
        lower = midpoint;
      }
    }
    if (Math.abs(best.residualJkgK) > entropyTolerance(targetEntropyJkgK)) {
      throw new IllegalStateException("Selected-solid entropy solve did not satisfy its closure tolerance; residual="
          + best.residualJkgK + " J/(kg K)");
    }
    return best.fluid;
  }

  /**
   * Evaluates one selected-solid equilibrium temperature.
   *
   * @param source composition and EOS source
   * @param componentName canonical selected solid component
   * @param pressurePa ambient absolute pressure in Pa
   * @param temperatureK trial temperature in K
   * @param targetEntropyJkgK target specific entropy in J/(kg K)
   * @return trial state and entropy residual
   */
  private static EntropyPoint entropyPoint(SystemInterface source, String componentName, double pressurePa,
      double temperatureK, double targetEntropyJkgK) {
    SystemInterface trial = source.clone();
    trial.setPressure(pressurePa / 1.0e5);
    trial.setTemperature(temperatureK);
    trial.setHydrateCheck(false);
    trial.setSolidPhaseCheck(false);
    trial.setSolidPhaseCheck(componentName);
    trial.setMultiPhaseCheck(true);
    new ThermodynamicOperations(trial).TPSolidflash();
    trial.init(3);
    double residualJkgK = trial.getEntropy("J/kgK") - targetEntropyJkgK;
    if (!Double.isFinite(residualJkgK)) {
      throw new IllegalStateException("Selected-solid entropy residual is nonfinite");
    }
    return new EntropyPoint(temperatureK, residualJkgK, trial);
  }

  /**
   * Returns a scale-aware specific entropy tolerance.
   *
   * @param targetEntropyJkgK target specific entropy in J/(kg K)
   * @return accepted residual magnitude in J/(kg K)
   */
  private static double entropyTolerance(double targetEntropyJkgK) {
    return Math.max(0.1, 1.0e-4 * Math.abs(targetEntropyJkgK));
  }

  /**
   * Tests whether two finite residuals have opposite signs or one is zero.
   *
   * @param left first residual
   * @param right second residual
   * @return true when the pair brackets zero
   */
  private static boolean oppositeSigns(double left, double right) {
    return left == 0.0 || right == 0.0 || Math.signum(left) != Math.signum(right);
  }

  /**
   * Extracts the selected pure-solid mass fraction and verifies its phase identity.
   *
   * @param fluid equilibrated selected-solid state
   * @param componentName canonical selected solid component
   * @return solid phase mass fraction
   */
  private static double selectedSolidMassFraction(SystemInterface fluid, String componentName) {
    if (!fluid.hasPhaseType(PhaseType.SOLID)) {
      return 0.0;
    }
    double fraction = fluid.getPhase(PhaseType.SOLID).getMass() / fluid.getMass("kg");
    if (!Double.isFinite(fraction) || fraction < 0.0 || fraction > 1.0) {
      throw new IllegalStateException("Selected solid mass fraction is invalid");
    }
    double selectedFraction = fluid.getPhase(PhaseType.SOLID).getComponent(componentName).getx();
    if (!Double.isFinite(selectedFraction) || selectedFraction < 1.0 - 1.0e-10) {
      throw new IllegalStateException("Resolved solid phase is not the selected pure component");
    }
    return fraction;
  }

  /**
   * Fails closed if another mixture component is independently stable as a pure solid at the resolved station.
   *
   * @param source composition and EOS source
   * @param selectedComponentName permitted solid component
   * @param temperatureK resolved ambient temperature in K
   * @param pressurePa ambient absolute pressure in Pa
   */
  private static void rejectAdditionalSolidSpecies(SystemInterface source, String selectedComponentName,
      double temperatureK, double pressurePa) {
    for (int componentIndex = 0; componentIndex < source.getNumberOfComponents(); componentIndex++) {
      ComponentInterface candidate = source.getComponent(componentIndex);
      String candidateName = candidate.getComponentName();
      if (candidateName.equalsIgnoreCase(selectedComponentName)) {
        continue;
      }
      double moleFraction = candidate.getNumberOfmoles() / source.getTotalNumberOfMoles();
      double tripleTemperatureK = candidate.getTriplePointTemperature();
      if (!Double.isFinite(moleFraction) || moleFraction <= COMPONENT_MOLE_FRACTION_TOLERANCE
          || !Double.isFinite(tripleTemperatureK) || tripleTemperatureK <= 0.0 || tripleTemperatureK >= 1000.0
          || temperatureK > tripleTemperatureK) {
        continue;
      }
      SystemInterface trial = entropyPoint(source, candidateName, pressurePa, temperatureK, 0.0).fluid;
      double additionalFraction = selectedSolidMassFraction(trial, candidateName);
      if (additionalFraction > SOLID_MASS_FRACTION_TOLERANCE) {
        throw new UnsupportedOperationException(
            "Additional stable solid component is outside one-selected-solid scope: " + candidateName);
      }
    }
  }

  /**
   * One TP-solid entropy evaluation retained during bracketing.
   *
   * @author Even Solbraa
   * @version 1.0.0
   */
  private static final class EntropyPoint {
    private final double temperatureK;
    private final double residualJkgK;
    private final SystemInterface fluid;

    /**
     * Creates an entropy point.
     *
     * @param temperatureK trial temperature in K
     * @param residualJkgK entropy residual in J/(kg K)
     * @param fluid equilibrated trial fluid
     */
    private EntropyPoint(double temperatureK, double residualJkgK, SystemInterface fluid) {
      this.temperatureK = temperatureK;
      this.residualJkgK = residualJkgK;
      this.fluid = fluid;
    }
  }
}
