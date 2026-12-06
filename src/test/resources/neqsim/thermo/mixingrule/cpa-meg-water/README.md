# Binary water + MEG data for the SRK-CPA water–MEG pair

`kamihama-2012.csv`: isobaric vapour–liquid equilibrium of water + ethylene glycol (MEG) at 101.3 kPa,
19 points, liquid water mole fraction `x_water`, bubble temperature `T_K` and vapour water mole fraction
`y_water`.

- Kamihama, Matsuda, Kurihara, Tochigi and Oba (2012), *Isobaric vapor–liquid equilibria for ethanol +
  water + ethylene glycol and its constituent three binary systems*, J. Chem. Eng. Data 57, 339–344,
  DOI https://doi.org/10.1021/je2008704.
- Transcribed from the [NIST ThermoML record](https://trc.nist.gov/ThermoML/10.1021/je2008704.html),
  data sets 6 (boiling temperature) and 7 (vapour mole fraction), joined on the liquid composition.
  ThermoML XML SHA256: `f24eca1286fb3d1fc4611eaf05bc771813d0dc41e81cf37c0c49b3ea9b871758`.
  The pressure constraint is 101.3 kPa.

Only measurement values are transcribed. The fit that uses these data together with the ASHRAE freezing
points and the Fujita and Kikuchi (1989) total pressures in `../hv-meg-aqueous/` is reproduced by
`devtools/assess_srk_cpa_meg.py`; see the hydrate guide section on the SRK-CPA water–MEG pair.
