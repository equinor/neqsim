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

`mostafazadeh-2009-teg-water-85kPa.csv`: isobaric vapour–liquid equilibrium of water + triethylene glycol (TEG) at
85 kPa, 18 points, liquid water mole fraction `x_water`, bubble temperature `T_K` and vapour water mole fraction
`y_water`.

- Mostafazadeh, Rahimpour and Shariati (2009), *Vapor–liquid equilibria of water + triethylene glycol (TEG) and
  water + TEG + toluene at 85 kPa*, J. Chem. Eng. Data 54, 876–881, DOI https://doi.org/10.1021/je800675u.
- Transcribed from the [NIST ThermoML record](https://trc.nist.gov/ThermoML/10.1021/je800675u.html), data sets 1
  (boiling temperature) and 2 (vapour mole fraction), joined on the liquid composition.
  ThermoML XML SHA256: `e72d83523617f26bbb451945faa3c5b81253daf69988572eda61974efe64d028`.

`devtools/assess_srk_cpa_meg.py --teg` compares SRK-CPA and electrolyte CPA bubble temperatures with these data.
They are not used in any fit.
