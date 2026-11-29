package neqsim.process.equipment.pipeline.drying;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Liquid film left on the pipe wall by a dewatering pig train with liquid batches between the pigs.
 *
 * <p>
 * A pipe filled with liquid (water after a hydrotest) is emptied by a train of pigs driven by gas. Between the pigs
 * travel batches of a conditioning liquid, typically monoethylene glycol (MEG). No pig seals perfectly: each one leaves
 * a film of the liquid in front of it on the wall behind it. The batch that follows runs over that film and takes it
 * up, and the next pig leaves a film of the batch. The film behind the last pig is what the drying gas has to remove.
 * </p>
 *
 * <p>
 * The model is a mass balance per pipe cell, from the inlet to the outlet:
 * </p>
 * <ul>
 * <li>pig {@code k} leaves a film of its film thickness with the composition of the liquid in front of it;</li>
 * <li>the batch behind pig {@code k} takes up that film at its front, and by default is mixed completely;</li>
 * <li>a batch that has been used up lets the film in front of it pass to the next pig.</li>
 * </ul>
 *
 * <p>
 * Assumptions. The film thickness of a pig is an input: it depends on the pig type, its wear, the pipe wall and the
 * speed, and no correlation is supplied. Liquid volumes are additive. Liquid that passes a pig forwards, liquid held in
 * fittings and branches, and drainage of the film before the next batch arrives are not included.
 * </p>
 *
 * <p>
 * Mixing inside a batch. The film enters a batch at its front and the film it leaves comes from its back, so liquid
 * moves through the batch from front to back, by the film volume per metre travelled. By default the batch is one mixed
 * volume, which puts the most displaced liquid in the final film. {@link #setBatchMixing(int, double)} divides each
 * batch into sections in series with turbulent axial mixing between them, from no mixing (the displaced liquid reaches
 * the back of the batch only when the film volume passed exceeds the batch volume) to complete mixing.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PigTrainDewatering implements Serializable {
  private static final long serialVersionUID = 1L;
  private final double lengthMetres;
  private final double diameterMetres;
  private final int cells;
  private final String[] components;
  private final double[] densities;
  private double[] fillMassFractions;
  private final List<Double> pigFilmThicknesses = new ArrayList<Double>();
  private final List<double[]> batchMasses = new ArrayList<double[]>();
  private int batchSections = 1;
  private double dispersionLengthMetres = 0.0;

  /**
   * Create a pig-train calculation for a pipe filled with the first liquid component.
   *
   * @param lengthMetres pipe length in m, positive
   * @param diameterMetres inner diameter in m, positive
   * @param cells number of cells along the pipe, at least one
   * @param components names of the liquid components, for example water and MEG
   * @param densitiesKgPerCubicMetre density of each pure liquid component in kg/m3, positive
   */
  public PigTrainDewatering(double lengthMetres, double diameterMetres, int cells, String[] components,
      double[] densitiesKgPerCubicMetre) {
    if (!(lengthMetres > 0.0) || !(diameterMetres > 0.0) || cells < 1 || Double.isInfinite(lengthMetres)
        || Double.isInfinite(diameterMetres)) {
      throw new IllegalArgumentException("Pipe length, diameter and cell count must be positive and finite");
    }
    if (components == null || densitiesKgPerCubicMetre == null || components.length == 0
        || components.length != densitiesKgPerCubicMetre.length) {
      throw new IllegalArgumentException("Give one density for each liquid component");
    }
    for (double density : densitiesKgPerCubicMetre) {
      if (!(density > 0.0) || Double.isInfinite(density)) {
        throw new IllegalArgumentException("Liquid densities must be positive and finite");
      }
    }
    this.lengthMetres = lengthMetres;
    this.diameterMetres = diameterMetres;
    this.cells = cells;
    this.components = components.clone();
    this.densities = densitiesKgPerCubicMetre.clone();
    fillMassFractions = new double[components.length];
    fillMassFractions[0] = 1.0;
  }

  /**
   * Set the liquid that fills the pipe before the first pig.
   *
   * @param massFractions mass fraction of each liquid component; they are normalised
   */
  public void setFill(double[] massFractions) {
    fillMassFractions = normalised(massFractions);
  }

  /**
   * Add a pig behind what has been added so far.
   *
   * @param filmThicknessMetres thickness in m of the liquid film the pig leaves on the wall behind it, nonnegative
   */
  public void addPig(double filmThicknessMetres) {
    if (filmThicknessMetres < 0.0 || Double.isNaN(filmThicknessMetres) || Double.isInfinite(filmThicknessMetres)) {
      throw new IllegalArgumentException("Pig film thickness must be nonnegative and finite");
    }
    if (pigFilmThicknesses.size() > batchMasses.size()) {
      // Two pigs without liquid between them: an empty batch.
      batchMasses.add(new double[components.length]);
    }
    pigFilmThicknesses.add(filmThicknessMetres);
  }

  /**
   * Add a liquid batch behind the last pig. The next pig added travels behind this batch.
   *
   * @param volumeCubicMetres batch volume in m3, nonnegative
   * @param massFractions mass fraction of each liquid component; they are normalised
   */
  public void addBatch(double volumeCubicMetres, double[] massFractions) {
    if (volumeCubicMetres < 0.0 || Double.isNaN(volumeCubicMetres) || Double.isInfinite(volumeCubicMetres)) {
      throw new IllegalArgumentException("Batch volume must be nonnegative and finite");
    }
    if (pigFilmThicknesses.size() != batchMasses.size() + 1) {
      throw new IllegalStateException("A batch must follow a pig, and only one batch fits between two pigs");
    }
    double[] fractions = normalised(massFractions);
    double density = density(fractions);
    double[] masses = new double[components.length];
    for (int component = 0; component < components.length; component++) {
      masses[component] = volumeCubicMetres * density * fractions[component];
    }
    batchMasses.add(masses);
  }

  /**
   * Set how each batch is mixed along its length.
   *
   * <p>
   * The dispersion length is the axial dispersion coefficient over the train speed, {@code D_ax / u}, in m: the batch
   * mixes over a length {@code sqrt(2 lambda x)} while it travels the distance {@code x}.
   * {@link #taylorDispersionLength(double, double)} gives the estimate for turbulent pipe flow.
   * </p>
   *
   * @param sections number of mixed sections in series per batch, at least one; one section is a completely mixed batch
   * @param dispersionLength axial dispersion coefficient over the train speed in m, nonnegative; zero is no mixing
   * between the sections
   */
  public void setBatchMixing(int sections, double dispersionLength) {
    if (sections < 1 || dispersionLength < 0.0 || Double.isNaN(dispersionLength)
        || Double.isInfinite(dispersionLength)) {
      throw new IllegalArgumentException("Give at least one section and a nonnegative finite dispersion length");
    }
    batchSections = sections;
    dispersionLengthMetres = dispersionLength;
  }

  /**
   * Axial dispersion coefficient over the mean speed for turbulent pipe flow after Taylor (1954),
   * {@code D_ax = 10.1 R u*} with the friction velocity {@code u* = u sqrt(f / 8)}.
   *
   * @param diameterMetres inner diameter in m, positive
   * @param frictionFactor Darcy friction factor of the batch liquid, positive
   * @return dispersion length {@code D_ax / u} in m
   */
  public static double taylorDispersionLength(double diameterMetres, double frictionFactor) {
    if (!(diameterMetres > 0.0) || !(frictionFactor > 0.0)) {
      throw new IllegalArgumentException("Diameter and friction factor must be positive");
    }
    return 10.1 * 0.5 * diameterMetres * Math.sqrt(frictionFactor / 8.0);
  }

  /**
   * Run the pig train through the pipe.
   *
   * @return the film left behind the last pig and the batches as they arrive at the outlet
   */
  public Result run() {
    int pigs = pigFilmThicknesses.size();
    if (pigs == 0) {
      throw new IllegalStateException("Add at least one pig");
    }
    if (batchMasses.size() >= pigs) {
      throw new IllegalStateException("The last element of the train must be a pig");
    }
    int count = components.length;
    double cellLength = lengthMetres / cells;
    double wallArea = Math.PI * diameterMetres * cellLength;
    double pipeArea = Math.PI * diameterMetres * diameterMetres / 4.0;
    // Each batch as sections in series, front (behind the leading pig) to back, of equal volume.
    double[][][] batches = new double[batchMasses.size()][batchSections][count];
    double smallestSection = Double.POSITIVE_INFINITY;
    for (int batch = 0; batch < batches.length; batch++) {
      double volume = 0.0;
      for (int component = 0; component < count; component++) {
        volume += batchMasses.get(batch)[component] / densities[component];
        for (int section = 0; section < batchSections; section++) {
          batches[batch][section][component] = batchMasses.get(batch)[component] / batchSections;
        }
      }
      if (volume > 0.0) {
        smallestSection = Math.min(smallestSection, volume / batchSections);
      }
    }
    double thickest = 0.0;
    for (double thickness : pigFilmThicknesses) {
      thickest = Math.max(thickest, thickness);
    }
    // Sub-steps of a cell, so that neither the film nor the mixing moves more than a quarter of a section at once.
    int substeps = 1;
    if (batchSections > 1 && smallestSection < Double.POSITIVE_INFINITY) {
      double filmShare = thickest * wallArea / smallestSection;
      double mixingShare = pipeArea * pipeArea * dispersionLengthMetres * cellLength
          / (smallestSection * smallestSection);
      substeps = (int) Math.min(100000.0, Math.max(1.0, Math.ceil(4.0 * Math.max(filmShare, mixingShare))));
    }
    double[][] film = new double[cells][count];
    double[][] firstFilm = new double[cells][count];
    double fillDensity = density(fillMassFractions);
    double wall = wallArea / substeps;
    for (int cell = 0; cell < cells; cell++) {
      for (int substep = 0; substep < substeps; substep++) {
        // Film of the fill liquid behind the first pig.
        double[] onWall = new double[count];
        double firstVolume = pigFilmThicknesses.get(0) * wall;
        for (int component = 0; component < count; component++) {
          onWall[component] = firstVolume * fillDensity * fillMassFractions[component];
          firstFilm[cell][component] += onWall[component];
        }
        for (int batch = 0; batch < batches.length; batch++) {
          onWall = passBatch(batches[batch], onWall, pigFilmThicknesses.get(batch + 1) * wall,
              pipeArea * pipeArea * dispersionLengthMetres * cellLength / substeps);
        }
        for (int component = 0; component < count; component++) {
          film[cell][component] += onWall[component];
        }
      }
    }
    return new Result(components, densities, cellLength, diameterMetres, firstFilm, film, batches);
  }

  /**
   * Let one batch pass a stretch of wall: it takes the film in front of it up at its front, liquid moves through its
   * sections toward the back, the pig behind it leaves a film from the last section, and neighbouring sections mix.
   *
   * @param sections section/component masses of the batch in kg, front to back, changed in place
   * @param filmAhead component masses of the film in front of the batch in kg
   * @param filmVolume volume of the film the pig behind the batch leaves on this stretch in m3
   * @param mixing pipe area squared times dispersion length times the distance travelled, in m5; divided by the volume
   * of a section it is the volume two neighbouring sections exchange
   * @return component masses of the film left behind the batch in kg
   */
  private double[] passBatch(double[][] sections, double[] filmAhead, double filmVolume, double mixing) {
    int count = components.length;
    int number = sections.length;
    double total = volume(filmAhead);
    for (int component = 0; component < count; component++) {
      sections[0][component] += filmAhead[component];
    }
    for (double[] section : sections) {
      total += volume(section);
    }
    double left = Math.min(filmVolume, total);
    double target = (total - left) / number;
    // Each section passes what it holds above its share to the next one.
    for (int section = 0; section + 1 < number; section++) {
      double held = volume(sections[section]);
      double share = held > target && held > 0.0 ? (held - target) / held : 0.0;
      for (int component = 0; component < count; component++) {
        double moved = share * sections[section][component];
        sections[section][component] -= moved;
        sections[section + 1][component] += moved;
      }
    }
    double[] last = sections[number - 1];
    double held = volume(last);
    double share = held > 0.0 ? Math.min(1.0, left / held) : 0.0;
    double[] onWall = new double[count];
    for (int component = 0; component < count; component++) {
      onWall[component] = share * last[component];
      last[component] -= onWall[component];
    }
    if (number > 1 && mixing > 0.0 && target > 0.0) {
      // Turbulent axial mixing: neighbours exchange equal volumes, not more than a quarter of a section at once.
      double exchanged = Math.min(0.25 * target, mixing / target);
      double[][] before = new double[number][];
      double[] volumes = new double[number];
      for (int section = 0; section < number; section++) {
        before[section] = sections[section].clone();
        volumes[section] = volume(before[section]);
      }
      for (int section = 0; section + 1 < number; section++) {
        if (!(volumes[section] > 0.0) || !(volumes[section + 1] > 0.0)) {
          continue;
        }
        for (int component = 0; component < count; component++) {
          double forward = exchanged / volumes[section] * before[section][component];
          double backward = exchanged / volumes[section + 1] * before[section + 1][component];
          sections[section][component] += backward - forward;
          sections[section + 1][component] += forward - backward;
        }
      }
    }
    return onWall;
  }

  /**
   * Volume of a liquid with additive volumes.
   *
   * @param masses component masses in kg
   * @return volume in m3
   */
  private double volume(double[] masses) {
    double volume = 0.0;
    for (int component = 0; component < components.length; component++) {
      volume += masses[component] / densities[component];
    }
    return volume;
  }

  /**
   * Density of a liquid mixture with additive volumes.
   *
   * @param massFractions normalised mass fractions
   * @return density in kg/m3
   */
  private double density(double[] massFractions) {
    double specificVolume = 0.0;
    for (int component = 0; component < components.length; component++) {
      specificVolume += massFractions[component] / densities[component];
    }
    return 1.0 / specificVolume;
  }

  /**
   * Check and normalise mass fractions.
   *
   * @param massFractions mass fraction of each liquid component
   * @return fractions that sum to one
   */
  private double[] normalised(double[] massFractions) {
    if (massFractions == null || massFractions.length != components.length) {
      throw new IllegalArgumentException("Give one mass fraction for each liquid component");
    }
    double total = 0.0;
    for (double fraction : massFractions) {
      if (fraction < 0.0 || Double.isNaN(fraction) || Double.isInfinite(fraction)) {
        throw new IllegalArgumentException("Mass fractions must be nonnegative and finite");
      }
      total += fraction;
    }
    if (!(total > 0.0)) {
      throw new IllegalArgumentException("Mass fractions must not all be zero");
    }
    double[] result = new double[massFractions.length];
    for (int component = 0; component < result.length; component++) {
      result[component] = massFractions[component] / total;
    }
    return result;
  }

  /** Film on the wall and state of the batches after the pig train has passed. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String[] components;
    private final double[] densities;
    private final double cellLength;
    private final double diameter;
    private final double[][] firstFilm;
    private final double[][] film;
    private final double[][][] batches;

    private Result(String[] components, double[] densities, double cellLength, double diameter, double[][] firstFilm,
        double[][] film, double[][][] batches) {
      this.components = components;
      this.densities = densities;
      this.cellLength = cellLength;
      this.diameter = diameter;
      this.firstFilm = firstFilm;
      this.film = film;
      this.batches = batches;
    }

    /** @return names of the liquid components */
    public String[] getComponents() {
      return components.clone();
    }

    /**
     * Film left behind the last pig.
     *
     * @return cell/component masses in kg per m of pipe
     */
    public double[][] getFilmKgPerMetre() {
      double[][] result = new double[film.length][];
      for (int cell = 0; cell < film.length; cell++) {
        result[cell] = film[cell].clone();
        for (int component = 0; component < result[cell].length; component++) {
          result[cell][component] /= cellLength;
        }
      }
      return result;
    }

    /**
     * Thickness of the film left behind the last pig.
     *
     * @return thickness per cell in m
     */
    public double[] getFilmThicknessMetres() {
      double[] result = new double[film.length];
      for (int cell = 0; cell < film.length; cell++) {
        double volume = 0.0;
        for (int component = 0; component < components.length; component++) {
          volume += film[cell][component] / densities[component];
        }
        result[cell] = volume / (Math.PI * diameter * cellLength);
      }
      return result;
    }

    /**
     * Mass fraction of one component in the film left behind the last pig.
     *
     * @param component index of the liquid component
     * @return mass fraction per cell, zero where there is no film
     */
    public double[] getFilmMassFraction(int component) {
      double[] result = new double[film.length];
      for (int cell = 0; cell < film.length; cell++) {
        double total = total(film[cell]);
        result[cell] = total > 0.0 ? film[cell][component] / total : 0.0;
      }
      return result;
    }

    /**
     * Total mass of one component in the film behind the last pig.
     *
     * @param component index of the liquid component
     * @return mass in kg
     */
    public double getFilmMassKg(int component) {
      double mass = 0.0;
      for (double[] cell : film) {
        mass += cell[component];
      }
      return mass;
    }

    /**
     * Total mass of one component in the film the first pig left, before any batch passed.
     *
     * @param component index of the liquid component
     * @return mass in kg
     */
    public double getFirstFilmMassKg(int component) {
      double mass = 0.0;
      for (double[] cell : firstFilm) {
        mass += cell[component];
      }
      return mass;
    }

    /** @return number of batches in the train */
    public int getBatchCount() {
      return batches.length;
    }

    /**
     * Mass of each component in a batch when it arrives at the outlet.
     *
     * @param batch index of the batch, zero for the one behind the first pig
     * @return component masses in kg
     */
    public double[] getArrivingBatchKg(int batch) {
      double[] masses = new double[components.length];
      for (double[] section : batches[batch]) {
        for (int component = 0; component < masses.length; component++) {
          masses[component] += section[component];
        }
      }
      return masses;
    }

    /**
     * Mass fraction of one component along a batch when it arrives at the outlet.
     *
     * @param batch index of the batch, zero for the one behind the first pig
     * @param component index of the liquid component
     * @return mass fraction per section of the batch, from its front (which arrives first) to its back; zero for an
     * empty section
     */
    public double[] getArrivingBatchProfile(int batch, int component) {
      double[] profile = new double[batches[batch].length];
      for (int section = 0; section < profile.length; section++) {
        double total = total(batches[batch][section]);
        profile[section] = total > 0.0 ? batches[batch][section][component] / total : 0.0;
      }
      return profile;
    }

    /**
     * Mass fraction of one component in a batch when it arrives at the outlet.
     *
     * @param batch index of the batch, zero for the one behind the first pig
     * @param component index of the liquid component
     * @return mass fraction, zero for a batch that was used up
     */
    public double getArrivingBatchMassFraction(int batch, int component) {
      double[] masses = getArrivingBatchKg(batch);
      double total = total(masses);
      return total > 0.0 ? masses[component] / total : 0.0;
    }

    /**
     * Volume of a batch when it arrives at the outlet.
     *
     * @param batch index of the batch, zero for the one behind the first pig
     * @return volume in m3
     */
    public double getArrivingBatchVolumeCubicMetres(int batch) {
      double[] masses = getArrivingBatchKg(batch);
      double volume = 0.0;
      for (int component = 0; component < components.length; component++) {
        volume += masses[component] / densities[component];
      }
      return volume;
    }

    private static double total(double[] values) {
      double sum = 0.0;
      for (double value : values) {
        sum += value;
      }
      return sum;
    }
  }
}
