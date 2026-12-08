# TEG/Stahl – kontrollert tegning og fersk prosessrapport

Denne klienten returnerer den redigerbare seksarks-PFD-en for det kvalifiserte driftspunktet sammen med prosessrapporten og utstyrslisten fra en ny `runProcess`-kjøring. Den sammenligner hele den kanoniske prosessdefinisjonen og den komplette løste utstyrsrapporten med referansen, verifiserer tegningsfilene mot manifestet og kjører NeqSims `pfd-check --strict` på alle seks ark. Utskifting av komponenter, strømmer, egenskaper eller den godkjente geometrien blokkerer retur av tegningen. Sjekken krever eksakt likhet i de kanoniske resultatene. En annen programversjon eller en liten numerisk forskjell kan derfor kreve ny kvalifisering.

Pakk ut ZIP-filen og kjør én av kommandoene nedenfor. De to første trenger kun Python 3 og en fullrapport fra en kompatibel MCP-kjøring med `includeEquipmentList: true` og `includeFullReport: true` i prosess-JSON-en. Stdio-varianten trenger også Python-pakken `mcp`, en kompatibel NeqSim MCP-server og eventuelt dens vanlige oppstartsargumenter.

```sh
python export.py --require-equipment --report process-report.zip
python export.py --require-equipment --response runProcess-resultat.json
python export.py --output ny_kjoring.zip --server java -jar neqsim-mcp-server-runner.jar
```

Stdio-kjøringen ber om både fullrapport og utstyrsliste. For egne tagger og rapportinnstillinger kan du angi `--equipment-options alternativer.json` før `--server`. Filen skal inneholde selve JSON-objektet for `equipmentListOptions`.

Standardutdata er `TEG_Stahl_result.zip` med redigerbar Draw.io, ny HTML/JSON-rapport i `process-report.zip`, layoutresultater og identitetsgrunnlag. Utstyrslisten ligger både i den opprinnelige rapportpakken og direkte under `equipment/` som HTML, XLSX og JSON. Velg et nytt utfilnavn ved gjentatt kjøring. PFD-en er en gjenbruk av revisjon B for samme beregnede driftspunkt. For andre modeller brukes MCP-alternativet `includeDrawio` og den automatiske eksportøren.

## Kall som MCP-verktøy

Pakken inneholder også en stdio-server for denne referansemodellen. Den bruker Python 3.10+ med pakken `mcp` (1.x), og en NeqSim-server med rapport- og utstyrsstøtten i denne leveransen. Registrer Python som MCP-kommando med absolutt sti til `case_mcp.py` som argument. Sett miljøvariabelen `NEQSIM_STDIO_COMMAND_JSON` for serveren, for eksempel til `["java","-Dquarkus.profile=stdio","-jar","/absolutt/sti/neqsim-mcp-server-runner.jar"]`.

Verktøyet heter `runTegStahlReport` og tar tomme argumenter `{}`. Hvert kall løser modellen på nytt, bruker de medfølgende fysiske taggene og kjører alle seks strenge layoutkontrollene. Ved godkjent resultat dekodes `content` fra base64 til ZIP. Åpne `index.html` for prosessrapporten og `equipment-list.xlsx` for utstyrslisten. Redigerbar tegning, layoutresultater og JSON-grunnlag ligger i den samme pakken. Endrer driftspunktet eller tegningen seg, kreves ny kontroll og kvalifisering.
