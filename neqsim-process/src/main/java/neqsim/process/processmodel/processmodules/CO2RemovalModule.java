package neqsim.process.processmodel.processmodules;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessModuleBaseClass;
import neqsim.thermo.system.SystemInterface;

/**
 * Fixed-factor CO2 removal screen, not an absorber model. The feed passes an inlet separator. The module then removes
 * 99 percent of the CO2 and, if present, of the MEG from the separator gas, and flashes the rest at the separator
 * temperature and pressure.
 *
 * <p>
 * The removal does not depend on amine type, solvent circulation, temperature or pressure. Use the module to put a
 * CO2-lean gas into a flowsheet. Build an explicit absorber and regenerator to size a unit, or to find the CO2 slip,
 * solvent rate or reboiler duty. The removed CO2 and MEG and the separator liquid are not returned as streams.
 * </p>
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class CO2RemovalModule extends ProcessModuleBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Share of the CO2 and MEG in the separator gas that is removed, in percent. */
  private static final double REMOVAL_PERCENT = 99.0;

  /** Feed stream routed to the absorber section. */
  protected StreamInterface streamToAbsorber = null;

  /** Treated gas stream from the absorber section. */
  protected StreamInterface streamFromAbsorber = null;

  /** Gas stream from the CO2 stripper section. */
  protected StreamInterface gasFromCO2Stripper = null;

  /** Separator used to remove liquid from the module feed. */
  protected Separator inletSeparator = null;

  /** True only when the outlet stream holds the result of the latest calculation. */
  private boolean removalSolved = false;

  /**
   * Constructor for CO2RemovalModule.
   *
   * @param name a {@link java.lang.String} object
   */
  public CO2RemovalModule(String name) {
    super(name);
  }

  /** {@inheritDoc} */
  @Override
  public void addInputStream(String streamName, StreamInterface stream) {
    if (streamName.equals("streamToAbsorber")) {
      this.streamToAbsorber = stream;
      // Rebuild the separator on the new feed. The outlet object is kept for equipment already connected to it.
      isInitializedModule = false;
      removalSolved = false;
    }
  }

  /**
   * Returns an outlet stream. The same object is returned before and after a run, and every run updates it. Before the
   * first run it holds the untreated feed.
   *
   * @param streamName "streamFromAbsorber" for the treated gas
   * @return the treated gas, or null for an unknown name
   */
  @Override
  public StreamInterface getOutputStream(String streamName) {
    if (!isInitializedStreams) {
      initializeStreams();
    }
    if (streamName.equals("streamFromAbsorber")) {
      return this.streamFromAbsorber;
    } else {
      return null;
    }
  }

  /**
   * Reports the feed, so that a process system solves the equipment that produces it before this module.
   *
   * @return the connected feed, or an empty list
   */
  @Override
  public List<StreamInterface> getInletStreams() {
    return streamToAbsorber == null ? Collections.emptyList() : Collections.singletonList(streamToAbsorber);
  }

  /**
   * Reports the treated gas, so that a process system solves this module before the equipment that uses the gas.
   *
   * @return the treated gas, or an empty list while no feed has been used
   */
  @Override
  public List<StreamInterface> getOutletStreams() {
    return streamFromAbsorber == null ? Collections.emptyList() : Collections.singletonList(streamFromAbsorber);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    removalSolved = false;
    if (!isInitializedModule) {
      initializeModule();
    }
    getOperations().run(id);
    updateTreatedGas(id);
  }

  /** {@inheritDoc} */
  @Override
  public void runTransient(double dt, UUID id) {
    removalSolved = false;
    if (!isInitializedModule) {
      initializeModule();
    }
    super.runTransient(dt, id);
    updateTreatedGas(id);
  }

  /**
   * Applies the fixed removal to the separator gas and writes the result into the existing outlet stream.
   *
   * <p>
   * The work is done on a copy, so neither the feed nor the separator changes and repeated runs do not add up. The
   * outlet stream object is never replaced, because downstream equipment holds a reference to it.
   * </p>
   *
   * @param id calculation identifier
   */
  private void updateTreatedGas(UUID id) {
    SystemInterface separatorFluid = inletSeparator.getThermoSystem();
    if (!separatorFluid.hasComponent("CO2")) {
      throw new IllegalArgumentException(getName() + ": the feed fluid has no CO2 component to remove");
    }
    if (!separatorFluid.hasPhaseType("gas")) {
      throw new IllegalStateException(getName() + ": the inlet separator gives no gas to treat");
    }

    SystemInterface treatedGas = inletSeparator.getGasOutStream().getFluid().clone();
    removeFixedShare(treatedGas, "CO2");
    if (treatedGas.hasComponent("MEG")) {
      removeFixedShare(treatedGas, "MEG");
    }

    streamFromAbsorber.setThermoSystem(treatedGas);
    // The composition has changed, so the phase split and the properties must be solved again.
    streamFromAbsorber.run(id);
    removalSolved = true;
    setCalculationIdentifier(id);
  }

  /**
   * Removes {@link #REMOVAL_PERCENT} percent of one component, counted over all phases.
   *
   * @param fluid fluid to change
   * @param component name of a component in the fluid
   */
  private static void removeFixedShare(SystemInterface fluid, String component) {
    double removedMoles = fluid.getComponent(component).getNumberOfmoles() * REMOVAL_PERCENT / 100.0;
    fluid.addComponent(component, -removedMoles);
  }

  /** {@inheritDoc} */
  @Override
  public boolean solved() {
    return removalSolved;
  }

  /** {@inheritDoc} */
  @Override
  public void initializeStreams() {
    if (streamToAbsorber == null) {
      throw new IllegalStateException(getName() + ": connect streamToAbsorber before using the module");
    }
    if (streamFromAbsorber == null) {
      streamFromAbsorber = streamToAbsorber.clone("Stream from Absorber");
      gasFromCO2Stripper = streamToAbsorber.clone("Gas stream from Stripper");
    }
    isInitializedStreams = true;
  }

  /** {@inheritDoc} */
  @Override
  public void initializeModule() {
    initializeStreams();
    getOperations().clearAll();
    inletSeparator = new Separator("inletSeparator", streamToAbsorber);
    getOperations().add(inletSeparator);
    isInitializedModule = true;
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    // design is done here
  }

  /** {@inheritDoc} */
  @Override
  public void setDesign() {
    // set design is done here
  }
}
