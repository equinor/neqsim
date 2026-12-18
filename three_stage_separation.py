"""Three-stage separation process built with the NeqSim Python (JPype) API.

Same case as three_stage_separation.json: SRK, 100 000 kg/h wellstream at
80 C / 80 bara; HP 80 bara -> MP 15 bara (70 C) -> LP 2 bara.
"""
from neqsim import jneqsim

SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
Stream = jneqsim.process.equipment.stream.Stream
Separator = jneqsim.process.equipment.separator.Separator
ThrottlingValve = jneqsim.process.equipment.valve.ThrottlingValve
Heater = jneqsim.process.equipment.heatexchanger.Heater
ProcessSystem = jneqsim.process.processmodel.ProcessSystem

fluid = SystemSrkEos(273.15 + 80.0, 80.0)
for name, x in [("methane", 0.60), ("ethane", 0.08), ("propane", 0.06),
                ("n-butane", 0.04), ("n-pentane", 0.03),
                ("n-hexane", 0.04), ("n-heptane", 0.15)]:
    fluid.addComponent(name, x)
fluid.setMixingRule("classic")

feed = Stream("feed", fluid)
feed.setFlowRate(100000.0, "kg/hr")
feed.setTemperature(80.0, "C")
feed.setPressure(80.0, "bara")

hp = Separator("HP Sep", feed)
v1 = ThrottlingValve("HP-MP Valve", hp.getLiquidOutStream())
v1.setOutletPressure(15.0, "bara")
heater = Heater("MP Heater", v1.getOutletStream())
heater.setOutTemperature(273.15 + 70.0)
mp = Separator("MP Sep", heater.getOutletStream())
v2 = ThrottlingValve("MP-LP Valve", mp.getLiquidOutStream())
v2.setOutletPressure(2.0, "bara")
lp = Separator("LP Sep", v2.getOutletStream())

proc = ProcessSystem()
for u in (feed, hp, v1, heater, mp, v2, lp):
    proc.add(u)
proc.run()


def row(label, s):
    return (f"{label:<12}{s.getTemperature() - 273.15:8.1f} C"
            f"{s.getPressure():8.1f} bara{s.getFlowRate('kg/hr'):12.0f} kg/h")


outs = [("HP gas", hp.getGasOutStream()), ("MP gas", mp.getGasOutStream()),
        ("LP gas", lp.getGasOutStream()), ("LP liquid", lp.getLiquidOutStream())]
for label, s in outs:
    print(row(label, s))
total = sum(s.getFlowRate("kg/hr") for _, s in outs)
print(f"Massebalanse: ut {total:.0f} kg/h mot inn {feed.getFlowRate('kg/hr'):.0f} kg/h")
print(f"MP-varmer duty: {heater.getDuty() / 1e3:.1f} kW")
