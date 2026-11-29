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
 * <li>the batch behind pig {@code k} takes up that film and is mixed completely;</li>
 * <li>a batch that has been used up lets the film in front of it pass to the next pig.</li>
 * </ul>
 *
 * <p>
 * Assumptions. The film thickness of a pig is an input: it depends on the pig type, its wear, the pipe wall and the
 * speed, and no correlation is supplied. Each batch is mixed completely along its length, which puts more of the
 * displaced liquid in the final film than a batch with little axial mixing would. Liquid volumes are additive. Liquid
 * that passes a pig forwards, liquid held in fittings and branches, and drainage of the film before the next batch
 * arrives are not included.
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
    double[][] batches = new double[batchMasses.size()][];
    for (int batch = 0; batch < batches.length; batch++) {
      batches[batch] = batchMasses.get(batch).clone();
    }
    double[][] film = new double[cells][count];
    double[][] firstFilm = new double[cells][count];
    double fillDensity = density(fillMassFractions);
    for (int cell = 0; cell < cells; cell++) {
      // Film of the fill liquid behind the first pig.
      double[] onWall = new double[count];
      double firstVolume = pigFilmThicknesses.get(0) * wallArea;
      for (int component = 0; component < count; component++) {
        onWall[component] = firstVolume * fillDensity * fillMassFractions[component];
      }
      firstFilm[cell] = onWall.clone();
      for (int batch = 0; batch < batches.length; batch++) {
        // The batch takes up the film in front of it and is mixed; the pig behind it leaves a film of the mixture.
        double volume = 0.0;
        for (int component = 0; component < count; component++) {
          batches[batch][component] += onWall[component];
          volume += batches[batch][component] / densities[component];
        }
        double left = Math.min(pigFilmThicknesses.get(batch + 1) * wallArea, volume);
        double share = volume > 0.0 ? left / volume : 0.0;
        for (int component = 0; component < count; component++) {
          onWall[component] = batches[batch][component] * share;
          batches[batch][component] -= onWall[component];
        }
      }
      film[cell] = onWall;
    }
    return new Result(components, densities, cellLength, diameterMetres, firstFilm, film, batches);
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
    private final double[][] batches;

    private Result(String[] components, double[] densities, double cellLength, double diameter, double[][] firstFilm,
        double[][] film, double[][] batches) {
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
      return batches[batch].clone();
    }

    /**
     * Mass fraction of one component in a batch when it arrives at the outlet.
     *
     * @param batch index of the batch, zero for the one behind the first pig
     * @param component index of the liquid component
     * @return mass fraction, zero for a batch that was used up
     */
    public double getArrivingBatchMassFraction(int batch, int component) {
      double total = total(batches[batch]);
      return total > 0.0 ? batches[batch][component] / total : 0.0;
    }

    /**
     * Volume of a batch when it arrives at the outlet.
     *
     * @param batch index of the batch, zero for the one behind the first pig
     * @return volume in m3
     */
    public double getArrivingBatchVolumeCubicMetres(int batch) {
      double volume = 0.0;
      for (int component = 0; component < components.length; component++) {
        volume += batches[batch][component] / densities[component];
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
