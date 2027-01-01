package neqsim.pvtsimulation.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.function.Consumer;
import java.util.function.Function;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.LBCViscosityMethod;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.component.Component;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * One model parameter that laboratory data for the oil phase can be fitted with.
 *
 * <p>
 * A parameter is stored in the fluid itself. It therefore follows the fluid into later flashes, clones and process
 * streams, and nothing outside that fluid changes.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
abstract class OilTuningParameter {
  /** Index of the CSP correction factor that multiplies the exponent of the molar mass ratio. */
  private static final int CSP_MOLAR_MASS_FACTOR = 2;

  private final String name;
  private final double initialValue;
  private final double lowerBound;
  private final double upperBound;

  /**
   * Creates a parameter.
   *
   * @param name name and meaning of the parameter
   * @param initialValue value that the fluid has now
   * @param lowerBound lowest value that the fit may use
   * @param upperBound highest value that the fit may use
   */
  private OilTuningParameter(String name, double initialValue, double lowerBound, double upperBound) {
    this.name = name;
    this.initialValue = initialValue;
    // A fluid that was tuned by other means may start outside the normal range.
    this.lowerBound = Math.min(lowerBound, initialValue);
    this.upperBound = Math.max(upperBound, initialValue);
  }

  /**
   * Writes a parameter value to a fluid.
   *
   * @param fluid fluid to change, with the same components as the fluid the parameter was made for
   * @param value parameter value
   */
  abstract void applyTo(SystemInterface fluid, double value);

  /**
   * Captures the state of every parameter that applying a fit can change.
   *
   * @param fluid caller's fluid immediately before applying a fit
   * @return action that restores the individual parameter values
   */
  abstract Runnable captureRestoration(SystemInterface fluid);

  /**
   * Returns the name of the parameter.
   *
   * @return name and meaning of the parameter
   */
  String getName() {
    return name;
  }

  /**
   * Returns the value before tuning.
   *
   * @return value that the fluid had when the parameter was made
   */
  double getInitialValue() {
    return initialValue;
  }

  /**
   * Tells what to do when the model does not react to the parameter.
   *
   * @return advice for the error message
   */
  abstract String getInsensitivityAdvice();

  /**
   * Returns the lower limit.
   *
   * @return lowest value that the fit may use
   */
  double getLowerBound() {
    return lowerBound;
  }

  /**
   * Returns the upper limit.
   *
   * @return highest value that the fit may use
   */
  double getUpperBound() {
    return upperBound;
  }

  /**
   * Selects the oil viscosity parameter that belongs to the viscosity model of the fluid.
   *
   * <p>
   * With a corresponding-states model (PFCT, the default), the viscosity holds the factor (M/M0)^(0.5 f), where M is
   * the molar mass of the oil and M0 that of methane. Fitting f scales the viscosity with almost the same factor at
   * every pressure and temperature, and more for a heavier oil. With LBC, the five coefficients of the dense-fluid
   * polynomial are multiplied by one common factor, which keeps the shape of the polynomial.
   * </p>
   *
   * @param fluid fluid with a calculated oil phase
   * @return the parameter to fit
   * @throws UnsupportedOperationException if the viscosity model of the oil has no parameter that can be fitted
   */
  static OilTuningParameter forOilViscosity(SystemInterface fluid) {
    PhysicalProperties oil = fluid.getPhase("oil").getPhysicalProperties();
    if (oil.isPFCTViscosityModel()) {
      double initial = oil.getCspViscosityCorrectionFactors()[CSP_MOLAR_MASS_FACTOR];
      return new OilTuningParameter("CSP viscosity correction factor 3 (molar mass exponent)", initial, 0.0, 3.0) {
        @Override
        void applyTo(SystemInterface target, double value) {
          forEachOilModel(target, model -> {
            if (model.isPFCTViscosityModel()) {
              model.setCspViscosityCorrectionFactor(CSP_MOLAR_MASS_FACTOR, value);
            }
          });
        }

        @Override
        Runnable captureRestoration(SystemInterface target) {
          return captureOilModels(target, model -> {
            if (!model.isPFCTViscosityModel()) {
              return null;
            }
            double previous = model.getCspViscosityCorrectionFactors()[CSP_MOLAR_MASS_FACTOR];
            return () -> model.setCspViscosityCorrectionFactor(CSP_MOLAR_MASS_FACTOR, previous);
          });
        }

        @Override
        String getInsensitivityAdvice() {
          return "The default model uses a fixed heavy-oil formula for heavy or cold oil. Select PFCT or LBC with "
              + "setViscosityModel for the oil.";
        }
      };
    }
    // The BNS variant of LBC has its own fixed coefficients, so only the plain method is accepted.
    if (oil.getViscosityModel().getClass() == LBCViscosityMethod.class) {
      double[] original = oil.getLbcParameters();
      return new OilTuningParameter("common multiplier of the five LBC coefficients", 1.0, 0.5, 2.0) {
        @Override
        void applyTo(SystemInterface target, double value) {
          double[] scaled = new double[original.length];
          for (int i = 0; i < original.length; i++) {
            scaled[i] = original[i] * value;
          }
          forEachOilModel(target, model -> {
            if (model.isLBCViscosityModel()) {
              model.setLbcParameters(scaled);
            }
          });
        }

        @Override
        Runnable captureRestoration(SystemInterface target) {
          return captureOilModels(target, model -> {
            if (!model.isLBCViscosityModel()) {
              return null;
            }
            double[] previous = model.getLbcParameters().clone();
            return () -> model.setLbcParameters(previous);
          });
        }

        @Override
        String getInsensitivityAdvice() {
          return "The dense-fluid part of LBC is zero at these points. Select PFCT with setViscosityModel for the oil.";
        }
      };
    }
    throw new UnsupportedOperationException(
        "Oil viscosity tuning supports the PFCT and LBC viscosity models, but the oil phase uses "
            + oil.getViscosityModel().getClass().getSimpleName() + ". Select the model with setViscosityModel first.");
  }

  /**
   * Creates the parameter that oil density is fitted with: a common Peneloux volume shift of the hydrocarbons.
   *
   * <p>
   * The volume shift c of each hydrocarbon becomes c + s b, where b is its covolume and s the fitted value. A positive
   * s gives a smaller volume and a higher density. The shift is the same in gas and oil, so it does not move the phase
   * equilibrium. Water, CO2 and other components that are not hydrocarbons keep their shift.
   * </p>
   *
   * @param fluid fluid to read the present volume shifts from
   * @return the parameter to fit
   * @throws UnsupportedOperationException if the fluid has no cubic covolume for its hydrocarbons
   */
  static OilTuningParameter forOilDensity(SystemInterface fluid) {
    PhaseInterface phase = fluid.getPhase("oil");
    int numberOfComponents = phase.getNumberOfComponents();
    double[] originalShift = new double[numberOfComponents];
    double[] covolume = new double[numberOfComponents];
    boolean hasShiftableComponent = false;
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentInterface component = phase.getComponent(i);
      if (isHydrocarbon(component) && component instanceof ComponentEosInterface eosComponent) {
        originalShift[i] = component.getVolumeCorrection();
        covolume[i] = eosComponent.calcb();
        hasShiftableComponent |= covolume[i] > 0.0;
      }
    }
    if (!hasShiftableComponent) {
      throw new UnsupportedOperationException("Oil density tuning needs hydrocarbons in a cubic equation of state, but "
          + fluid.getModelName() + " has no hydrocarbon with a covolume.");
    }
    return new OilTuningParameter("added hydrocarbon volume shift, as a fraction of the covolume", 0.0, -0.5, 0.5) {
      @Override
      void applyTo(SystemInterface target, double value) {
        for (PhaseInterface slot : target.getPhases()) {
          for (int i = 0; slot != null && i < numberOfComponents; i++) {
            if (covolume[i] > 0.0) {
              slot.getComponent(i).setVolumeCorrection(originalShift[i] + value * covolume[i]);
            }
          }
        }
      }

      @Override
      Runnable captureRestoration(SystemInterface target) {
        List<Runnable> restorations = new ArrayList<>();
        for (PhaseInterface slot : target.getPhases()) {
          for (int i = 0; slot != null && i < numberOfComponents; i++) {
            if (covolume[i] > 0.0) {
              if (!(slot.getComponent(i) instanceof Component component)) {
                throw new UnsupportedOperationException(
                    "Cannot capture the original volume correction of " + slot.getComponent(i).getName());
              }
              OptionalDouble previous = component.getExplicitVolumeCorrection();
              double previousConstant = component.getVolumeCorrectionConst();
              restorations.add(() -> {
                if (previous.isPresent()) {
                  component.setVolumeCorrection(previous.getAsDouble());
                } else {
                  component.setVolumeCorrectionConst(previousConstant);
                }
              });
            }
          }
        }
        return () -> restorations.forEach(Runnable::run);
      }

      @Override
      String getInsensitivityAdvice() {
        return "The density model does not use the volume shift of the components. Use a cubic or CPA equation of state "
            + "with useVolumeCorrection(true).";
      }
    };
  }

  /**
   * Tells whether a component belongs to the oil.
   *
   * @param component component to test
   * @return true for defined hydrocarbons, TBP fractions and plus fractions
   */
  private static boolean isHydrocarbon(ComponentInterface component) {
    return component.isHydrocarbon() || component.isIsTBPfraction() || component.isIsPlusFraction();
  }

  /**
   * Captures the individual oil model parameters in all phase slots.
   *
   * @param fluid fluid to capture
   * @param capture returns a restore action or null for a model this fit does not change
   * @return action that restores all captured model parameters
   */
  private static Runnable captureOilModels(SystemInterface fluid, Function<PhysicalProperties, Runnable> capture) {
    List<Runnable> restorations = new ArrayList<>();
    forEachOilModel(fluid, model -> {
      Runnable restore = capture.apply(model);
      if (restore != null) {
        restorations.add(restore);
      }
    });
    return () -> restorations.forEach(Runnable::run);
  }

  /**
   * Runs an action on the oil property model of every phase slot.
   *
   * <p>
   * Each slot owns separate gas, oil and aqueous models, and a flash can put the oil in another slot than before. All
   * slots are therefore changed. A slot only gives access to the models of its present phase type, so the type is set
   * to oil for a moment and then restored.
   * </p>
   *
   * @param fluid fluid to change
   * @param action change to make to each oil model
   */
  private static void forEachOilModel(SystemInterface fluid, Consumer<PhysicalProperties> action) {
    for (PhaseInterface slot : fluid.getPhases()) {
      if (slot == null) {
        continue;
      }
      PhaseType originalType = slot.getType();
      try {
        slot.setType(PhaseType.OIL);
        action.accept(slot.getPhysicalProperties());
      } finally {
        slot.setType(originalType);
      }
    }
  }
}
