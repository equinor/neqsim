# CO2/water Bunsen references paired to the Mackenzie KCl series

## Sources and retained values

The fixture retains three independent pure-water controls from the public
IUPAC-NIST Solubility Database (SRD 106):

- system 62-3, Verdet's 1855 report of Bunsen, at 281.15 K and 288.15 K:
  https://srdata.nist.gov/solubility/sol_detail.aspx?sysID=62_3
- system 62-8, Sechenov (1877), at 294.90 K:
  https://srdata.nist.gov/solubility/sol_detail.aspx?sysID=62_8

The 281.15 K and 288.15 K coefficients are the compiler values 1.2809 and
1.0020. At 294.90 K the two reported coefficients 0.823 and 0.827 are retained
through their predeclared arithmetic mean 0.8250. No regression or model value
enters that average.

The original 1855 and 1877 observations are public-domain. This repository
transcribes only numeric facts exposed by the public NIST records, compact
selection metadata and citations. It does not copy the IUPAC-NIST narrative or
claim redistribution rights over that narrative.

## Observable and pairing

The Bunsen coefficient is cubic centimetres of CO2 at STP absorbed per cubic
centimetre of pure water per atmosphere of CO2. The controls are paired to the
Mackenzie KCl temperatures 281, 288 and 295 K. The absolute temperature
separations are 0.15, 0.15 and 0.10 K. The model evaluates both salt and pure
water at the Mackenzie temperature; the source ratio uses the retained
near-temperature pure-water coefficient. This small mismatch is explicit and
is not corrected by interpolation.

## Scientific role

These rows are independent no-fit pure-water controls. They are used only to
form a source salt-effect ratio and a model salt-effect ratio. Mackenzie KCl
remains a diagnostic family, not calibration data. Mousavi A11+A13, A12,
Markham-Kobe, Table A.24, Dholabhai/Burgass hydrate and adjacent-salt roles are
unchanged. A parameter or equation update remains blocked unless independent
modern evidence and every frozen transfer gate support it.
