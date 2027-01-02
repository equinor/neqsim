package neqsim.thermo.phase;

/**
 * Perturbation terms of SAFT-VR Mie for one pair of segment types at one temperature, with their derivatives with
 * respect to the packing fraction.
 *
 * <p>
 * The equations are those of Lafitte et al., J. Chem. Phys. 139, 154504 (2013). They are all built from one group, the
 * mean-field energy of a Sutherland potential with exponent &lambda; weighted with the range x<sub>0</sub> = &sigma;/d:
 * </p>
 *
 * <pre>
 * M(lambda) = x0^lambda * (aS1(lambda) + B(lambda))
 * a1 = 12 eps/kT eta C [M(la) - M(lr)]
 * a2 = 6 (eps/kT)^2 eta KHS (1 + chi) C^2 [M(2 la) - 2 M(la + lr) + M(2 lr)]
 * </pre>
 *
 * <p>
 * The chain term needs the same groups for g1 and g2, and their density derivatives. Each group is calculated once, as
 * a {@link PackingFractionSeries}, so every result carries its exact derivatives.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
final class MiePairPerturbation {
  /** Largest absolute value of the exponent in the contact value, which avoids overflow for very cold fluids. */
  private static final double MAX_CONTACT_EXPONENT = 20.0;

  /** Repulsive exponent of the Mie potential. */
  private final double lambdaR;
  /** Attractive exponent of the Mie potential. */
  private final double lambdaA;
  /** Well depth divided by kT. */
  private final double epsOverKT;
  /** Prefactor C of the Mie potential. */
  private final double cMie;
  /** Segment diameter divided by the effective hard-sphere diameter. */
  private final double x0;
  /** Integrated strength of the Mie potential, which the correlations of Lafitte et al. use. */
  private final double alpha;

  /** Packing fraction based on the effective diameter. */
  private final PackingFractionSeries eta;
  /** Packing fraction based on sigma. */
  private final PackingFractionSeries zetaSt;
  /** Compressibility factor of the hard-sphere fluid. */
  private final PackingFractionSeries khs;
  /** Group M for the attractive exponent. */
  private final PackingFractionSeries meanFieldA;
  /** Group M for the repulsive exponent. */
  private final PackingFractionSeries meanFieldR;
  /** Group M for twice the attractive exponent. */
  private final PackingFractionSeries meanField2A;
  /** Group M for the sum of the exponents. */
  private final PackingFractionSeries meanFieldAR;
  /** Group M for twice the repulsive exponent. */
  private final PackingFractionSeries meanField2R;

  /**
   * Calculates the common groups for one pair.
   *
   * @param eta packing fraction based on the effective diameter
   * @param zetaSt packing fraction based on sigma
   * @param lambdaR repulsive exponent
   * @param lambdaA attractive exponent
   * @param epsOverKT well depth divided by kT
   * @param cMie prefactor of the Mie potential
   * @param x0 sigma divided by the effective diameter
   */
  MiePairPerturbation(PackingFractionSeries eta, PackingFractionSeries zetaSt, double lambdaR, double lambdaA,
      double epsOverKT, double cMie, double x0) {
    this.eta = eta;
    this.zetaSt = zetaSt;
    this.lambdaR = lambdaR;
    this.lambdaA = lambdaA;
    this.epsOverKT = epsOverKT;
    this.cMie = cMie;
    this.x0 = x0;
    alpha = cMie * (1.0 / (lambdaA - 3.0) - 1.0 / (lambdaR - 3.0));
    khs = hardSphereCompressibility(eta);
    meanFieldA = weightedMeanField(lambdaA);
    meanFieldR = weightedMeanField(lambdaR);
    meanField2A = weightedMeanField(2.0 * lambdaA);
    meanFieldAR = weightedMeanField(lambdaA + lambdaR);
    meanField2R = weightedMeanField(2.0 * lambdaR);
  }

  /**
   * Calculates the group M for one exponent.
   *
   * @param lambda Sutherland exponent
   * @return x0^lambda (aS1 + B)
   */
  private PackingFractionSeries weightedMeanField(double lambda) {
    return sutherlandEnergy(eta, lambda).plus(1.0, rangeCorrection(eta, lambda, x0)).times(Math.pow(x0, lambda));
  }

  /**
   * First-order perturbation energy per segment, divided by kT (Eq. 40).
   *
   * @return a1
   */
  PackingFractionSeries firstOrder() {
    return meanFieldA.plus(-1.0, meanFieldR).times(eta).times(12.0 * epsOverKT * cMie);
  }

  /**
   * Second-order perturbation energy per segment, divided by kT (Eq. 42 for the factor chi).
   *
   * @return a2
   */
  PackingFractionSeries secondOrder() {
    PackingFractionSeries zeta2 = zetaSt.times(zetaSt);
    PackingFractionSeries zeta4 = zeta2.times(zeta2);
    PackingFractionSeries zeta5 = zeta4.times(zetaSt);
    PackingFractionSeries onePlusChi = zetaSt.times(PhaseSAFTVRMie.calcPadeF(0, alpha))
        .plus(PhaseSAFTVRMie.calcPadeF(1, alpha), zeta5)
        .plus(PhaseSAFTVRMie.calcPadeF(2, alpha), zeta5.times(zeta2).times(zetaSt)).plus(1.0);
    return secondOrderGroup().times(onePlusChi).times(6.0 * epsOverKT * epsOverKT * cMie * cMie);
  }

  /**
   * Calculates the density-dependent group that a2 and the chain correction g2 share.
   *
   * @return eta KHS [M(2 la) - 2 M(la + lr) + M(2 lr)]
   */
  private PackingFractionSeries secondOrderGroup() {
    return meanField2A.plus(-2.0, meanFieldAR).plus(1.0, meanField2R).times(khs).times(eta);
  }

  /**
   * Third-order perturbation energy per segment, divided by kT (Eq. 50).
   *
   * @return a3
   */
  PackingFractionSeries thirdOrder() {
    PackingFractionSeries exponent = zetaSt.times(PhaseSAFTVRMie.calcPadeF(4, alpha))
        .plus(PhaseSAFTVRMie.calcPadeF(5, alpha), zetaSt.times(zetaSt));
    return zetaSt.times(exponent.exp()).times(-epsOverKT * epsOverKT * epsOverKT * PhaseSAFTVRMie.calcPadeF(3, alpha));
  }

  /**
   * First-order correction of the contact value (Eq. 37). One order is lost by the differentiation.
   *
   * @return g1
   */
  PackingFractionSeries contactCorrection1() {
    PackingFractionSeries densityDerivative = meanFieldA.plus(-1.0, meanFieldR).times(eta).differentiate();
    return densityDerivative.times(3.0).plus(-lambdaA, meanFieldA).plus(lambdaR, meanFieldR).times(cMie);
  }

  /**
   * Second-order correction of the contact value with the correction factor for short ranges (Eqs. 38 and 39). One
   * order is lost by the differentiation.
   *
   * @return g2
   */
  PackingFractionSeries contactCorrection2() {
    PackingFractionSeries densityDerivative = secondOrderGroup().differentiate();
    PackingFractionSeries weighted = meanField2R.times(lambdaR).plus(-(lambdaA + lambdaR), meanFieldAR)
        .plus(lambdaA, meanField2A).times(khs);
    PackingFractionSeries macroscopic = densityDerivative.times(1.5).plus(-1.0, weighted).times(cMie * cMie);

    double strength = 10.0 * (1.0 - Math.tanh(10.0 * (0.57 - alpha))) * (Math.exp(epsOverKT) - 1.0);
    PackingFractionSeries gammaC = zetaSt.times(-6.7).plus(-8.0, zetaSt.times(zetaSt)).exp().times(zetaSt)
        .times(strength);
    return macroscopic.times(gammaC.plus(1.0));
  }

  /**
   * Natural logarithm of the radial distribution function of the Mie fluid at the distance sigma (Eq. 35).
   *
   * @param blend fraction of the perturbation that is included, from 0 (hard spheres) to 1 (Mie fluid)
   * @return ln g(sigma), one order lower than the packing fraction
   */
  PackingFractionSeries logContactValue(double blend) {
    PackingFractionSeries logHardSphere = hardSphereLogContact(eta, x0);
    PackingFractionSeries correction = contactCorrection1().plus(epsOverKT, contactCorrection2())
        .times(blend * epsOverKT).dividedBy(logHardSphere.exp());
    if (!correction.isFinite()) {
      correction = correction(0.0);
    } else if (Math.abs(correction.value()) > MAX_CONTACT_EXPONENT) {
      correction = correction(Math.copySign(MAX_CONTACT_EXPONENT, correction.value()));
    }
    return logHardSphere.plus(1.0, correction);
  }

  /**
   * Creates a constant correction with the order that the contact corrections have.
   *
   * @param value value of the correction
   * @return the constant series
   */
  private PackingFractionSeries correction(double value) {
    return PackingFractionSeries.constant(value, eta.order() - 1);
  }

  /**
   * Mean-field energy of the Sutherland fluid without the factor 12 eta eps/kT (Eq. 25). It is the hard-sphere contact
   * value at an effective packing fraction.
   *
   * @param eta packing fraction
   * @param lambda Sutherland exponent
   * @return aS1
   */
  static PackingFractionSeries sutherlandEnergy(PackingFractionSeries eta, double lambda) {
    // Horner form of c1 eta + c2 eta^2 + c3 eta^3 + c4 eta^4
    PackingFractionSeries effective = eta.times(PhaseSAFTVRMie.calcEtaEffCoeff(3, lambda));
    for (int i = 2; i >= 0; i--) {
      effective = effective.plus(PhaseSAFTVRMie.calcEtaEffCoeff(i, lambda)).times(eta);
    }
    return hardSphereContact(effective).times(-1.0 / (lambda - 3.0));
  }

  /**
   * Correction of the mean-field energy for the range between d and sigma, without the factor 12 eta eps/kT (Eq. 36).
   *
   * @param eta packing fraction
   * @param lambda Sutherland exponent
   * @param x0 sigma divided by the effective diameter
   * @return B
   */
  static PackingFractionSeries rangeCorrection(PackingFractionSeries eta, double lambda, double x0) {
    double x0Power3 = Math.pow(x0, 3.0 - lambda);
    double integralI = (1.0 - x0Power3) / (lambda - 3.0);
    double integralJ = (1.0 - (lambda - 3.0) * x0Power3 * x0 + (lambda - 4.0) * x0Power3)
        / ((lambda - 3.0) * (lambda - 4.0));
    PackingFractionSeries numerator = eta.times(eta.plus(1.0)).times(-4.5 * integralJ).plus(integralI,
        eta.times(-0.5).plus(1.0));
    return numerator.dividedBy(voidFractionCubed(eta));
  }

  /**
   * Contact value of the hard-sphere fluid by Carnahan and Starling.
   *
   * @param eta packing fraction
   * @return (1 - eta/2)/(1 - eta)^3
   */
  static PackingFractionSeries hardSphereContact(PackingFractionSeries eta) {
    return eta.times(-0.5).plus(1.0).dividedBy(voidFractionCubed(eta));
  }

  /**
   * Helmholtz energy of the hard-sphere fluid per segment, divided by kT, by Carnahan and Starling.
   *
   * @param eta packing fraction
   * @return (4 eta - 3 eta^2)/(1 - eta)^2
   */
  static PackingFractionSeries hardSphereEnergy(PackingFractionSeries eta) {
    PackingFractionSeries voidFraction = eta.times(-1.0).plus(1.0);
    return eta.times(eta.times(-3.0).plus(4.0)).dividedBy(voidFraction.times(voidFraction));
  }

  /**
   * Isothermal compressibility of the hard-sphere fluid relative to the ideal gas.
   *
   * @param eta packing fraction
   * @return (1 - eta)^4/(1 + 4 eta + 4 eta^2 - 4 eta^3 + eta^4)
   */
  static PackingFractionSeries hardSphereCompressibility(PackingFractionSeries eta) {
    PackingFractionSeries voidFraction = eta.times(-1.0).plus(1.0);
    PackingFractionSeries square = voidFraction.times(voidFraction);
    PackingFractionSeries denominator = eta.plus(-4.0).times(eta).plus(4.0).times(eta).plus(4.0).times(eta).plus(1.0);
    return square.times(square).dividedBy(denominator);
  }

  /**
   * Natural logarithm of the hard-sphere radial distribution function at the distance sigma.
   *
   * @param eta packing fraction
   * @param x0 sigma divided by the effective diameter
   * @return ln g of the hard-sphere fluid
   */
  static PackingFractionSeries hardSphereLogContact(PackingFractionSeries eta, double x0) {
    PackingFractionSeries voidFraction = eta.times(-1.0).plus(1.0);
    PackingFractionSeries eta2 = eta.times(eta);
    PackingFractionSeries eta4 = eta2.times(eta2);
    // k0 without its logarithm, k1 and k3 have the denominator (1 - eta)^3, k2 has (1 - eta)^2.
    PackingFractionSeries k0 = eta.times(42.0).plus(-39.0, eta2).plus(9.0, eta2.times(eta)).plus(-2.0, eta4);
    PackingFractionSeries k1 = eta.times(-12.0).plus(6.0, eta2).plus(1.0, eta4);
    PackingFractionSeries k3 = eta.times(3.0).plus(3.0, eta2).plus(-1.0, eta4);
    PackingFractionSeries cubicPart = k0.times(1.0 / 6.0).plus(x0 / 2.0, k1).plus(x0 * x0 * x0 / 6.0, k3)
        .dividedBy(voidFractionCubed(eta));
    PackingFractionSeries k2 = eta2.times(-3.0 / 8.0).dividedBy(voidFraction.times(voidFraction));
    return cubicPart.plus(x0 * x0, k2).plus(-1.0, voidFraction.log());
  }

  /**
   * Calculates the cube of the void fraction.
   *
   * @param eta packing fraction
   * @return (1 - eta)^3
   */
  private static PackingFractionSeries voidFractionCubed(PackingFractionSeries eta) {
    PackingFractionSeries voidFraction = eta.times(-1.0).plus(1.0);
    return voidFraction.times(voidFraction).times(voidFraction);
  }
}
