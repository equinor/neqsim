package neqsim.thermo.util.gerg;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Named fluid slots shared by the GERG-2008 and EOS-CG composition adapters. Slots 1-21 follow the GERG-2008 order
 * (Kunz and Wagner, 2012). Slot 22 is ammonia in GERG-2008-NH3 but sulfur dioxide in the EOS-CG adapter.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class ReferenceFluidMapping {
  private static final Logger logger = LogManager.getLogger(ReferenceFluidMapping.class);

  /** Largest mole fraction of database components without an own fluid. */
  private static final double LARGEST_UNCOVERED_FRACTION = 0.01;

  private ReferenceFluidMapping() {
  }

  /**
   * Check the canonical database name when first registered on a GERG system. Allow the NH3 variant to be selected
   * after building the composition.
   *
   * @param name canonical component name
   * @param variant selected GERG model
   */
  public static void checkGergComponent(String name, GERG2008Type variant) {
    int slot = namedSlot(name, false);
    if (slot == 22 && variant != GERG2008Type.AMMONIA_EXTENDED) {
      logger.warn("{} has no ammonia parameters. Call useAmmoniaExtendedModel() before calculating properties.",
          variant.getName());
    } else if (slot == 0) {
      warnUnmapped(name, variant.getName());
    }
  }

  /**
   * Tells whether a GERG-2008 model has its own fluid for a component.
   *
   * @param name canonical component name
   * @param variant selected GERG model
   * @return false when the component is left out or replaced by an alkane
   */
  public static boolean isCoveredByGerg(String name, GERG2008Type variant) {
    int slot = namedSlot(name, false);
    return slot > 0 && (slot != 22 || variant == GERG2008Type.AMMONIA_EXTENDED);
  }

  /**
   * Finds the components of a fluid that a GERG-2008 model does not have.
   *
   * <p>
   * Small amounts give a warning. With more than 1 mol% of such a database component the result is not a GERG-2008
   * result, so the fluid is refused. Petroleum fractions only give a warning, because an alkane is a common
   * approximation for them.
   * </p>
   *
   * @param fluid fluid with all components added
   * @param variant selected GERG model
   * @return one warning that names the components, or an empty list
   * @throws IllegalArgumentException when the fluid has more than 1 mol% of components that the model does not have
   */
  public static List<String> checkGergCoverage(SystemInterface fluid, GERG2008Type variant) {
    double total = 0.0;
    double uncovered = 0.0;
    List<String> names = new ArrayList<>();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getComponent(i);
      double moles = component.getNumberOfmoles();
      total += moles;
      if (moles > 0.0 && !isCoveredByGerg(component.getComponentName(), variant)) {
        names.add(component.getComponentName());
        if (!component.isIsTBPfraction() && !component.isIsPlusFraction()) {
          uncovered += moles;
        }
      }
    }
    if (names.isEmpty()) {
      return new ArrayList<>();
    }
    String message = variant.getName() + " does not have " + String.join(", ", names)
        + ". NeqSim uses an alkane of about the same molar mass instead, or leaves the component out. ";
    if (uncovered > LARGEST_UNCOVERED_FRACTION * total) {
      throw new IllegalArgumentException(message + "This is more than 1 mol% of the fluid. Use SRK, PR or CPA. "
          + "GERG-2008 has methane, nitrogen, CO2, ethane, propane, butanes, pentanes, n-hexane to n-decane, hydrogen, "
          + "oxygen, CO, water, H2S, helium and argon.");
    }
    return new ArrayList<>(Collections.singletonList(message + "Compare with SRK or PR before using the result."));
  }

  /**
   * Check the canonical database name when first registered on an EOS-CG system.
   *
   * @param name canonical component name
   */
  public static void checkEosCgComponent(String name) {
    if (namedSlot(name, true) == 0) {
      warnUnmapped(name, "EOS-CG");
    }
  }

  /**
   * Explain the compatibility mapping without implying that it represents the impurity.
   *
   * @param name canonical component name
   * @param model selected model
   */
  private static void warnUnmapped(String name, String model) {
    logger.warn("{} has no explicit fluid for {}. Its contribution is omitted or approximated by an alkane "
        + "based on molar mass. Select a model that covers this component before using the result.", model, name);
  }

  /**
   * Resolve a named slot before applying the existing heavy-end fallback.
   *
   * @param component phase component
   * @param eosCg whether to use the EOS-CG extension slots
   * @return one-based kernel slot, or zero when omitted
   */
  static int fluidNumber(ComponentInterface component, boolean eosCg) {
    int slot = namedSlot(component.getComponentName(), eosCg);
    if (slot != 0) {
      return slot;
    }
    // Other components are lumped with the normal alkane of the nearest molar mass above propane.
    double molarMass = component.getMolarMass();
    if (molarMass > 44.096759796142 / 1000.0 && molarMass < 58.1236991882324 / 1000.0) {
      return 7;
    } else if (molarMass > 58.1236991882324 / 1000.0 && molarMass < 72.15064 / 1000.0) {
      return 8;
    } else if (molarMass > 72.15064 / 1000.0 && molarMass < 86.2 / 1000.0) {
      return 10;
    } else if (molarMass > 86.2 / 1000.0 && molarMass < 100.204498291016 / 1000.0) {
      return 11;
    } else if (molarMass > 100.204498291016 / 1000.0 && molarMass < 107.0 / 1000.0) {
      return 12;
    } else if (molarMass > 107.0 / 1000.0 && molarMass < 121.0 / 1000.0) {
      return 13;
    } else if (molarMass > 121.0 / 1000.0) {
      return 14;
    }
    return 0;
  }

  /**
   * Find a slot by name alone, so a molar mass match never counts as explicit coverage.
   *
   * @param name canonical component name
   * @param eosCg whether to use the EOS-CG extension slots
   * @return one-based slot or zero for an unlisted fluid
   */
  private static int namedSlot(String name, boolean eosCg) {
    switch (name) {
    case "methane":
      return 1;
    case "nitrogen":
      return 2;
    case "CO2":
      return 3;
    case "ethane":
      return 4;
    case "propane":
      return 5;
    case "i-butane":
      return 6;
    case "n-butane":
      return 7;
    case "i-pentane":
      return 8;
    case "n-pentane":
      return 9;
    case "n-hexane":
      return 10;
    case "n-heptane":
      return 11;
    case "n-octane":
      return 12;
    case "n-nonane":
      return 13;
    case "nC10":
      return 14;
    case "hydrogen":
      return 15;
    case "oxygen":
      return 16;
    case "CO":
      return 17;
    case "water":
      return 18;
    case "H2S":
      return 19;
    case "helium":
      return 20;
    case "argon":
      return 21;
    case "ammonia":
      return eosCg ? 23 : 22;
    case "SO2":
      return eosCg ? 22 : 0;
    case "chlorine":
      return eosCg ? 24 : 0;
    case "HCl":
    case "hydrochloric acid":
      return eosCg ? 25 : 0;
    case "MEA":
      return eosCg ? 26 : 0;
    case "DEA":
      return eosCg ? 27 : 0;
    case "MDEA":
    case "methyldiethanolamine":
    case "methyl diethanolamine":
      return eosCg ? 28 : 0;
    default:
      return 0;
    }
  }
}
