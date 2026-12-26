---
title: "Steam heater"
description: "The `SteamHeater` heats process streams while forcing the water property package. It estimates the required steam flow rate using the **IAPWS IF97** steam tables."
---

# Steam heater

The `SteamHeater` heats process streams while forcing the water property package. It estimates the required steam flow rate using the **IAPWS IF97** steam tables.

```java
SystemInterface water = new SystemSrkEos(298.15, 1.0);
water.addComponent("water", 1.0);
water.setMixingRule(2);

Stream feed = new Stream("water feed", water);
feed.setFlowRate(1000.0, "kg/hr");
feed.run();

SteamHeater heater = new SteamHeater("heater", feed);
heater.setOutTemperature(80.0, "C");
heater.setSteamPressure(2.0, "bara");
heater.setSteamInletTemperature(180.0, "C");
heater.setSteamOutletTemperature(100.0, "C"); // optional, condensate below saturation (120.2 C at 2 bara)
heater.run();

double steamFlow = heater.getSteamFlowRate("kg/hr");
```

## Steam conditions

The steam flow is the duty divided by the enthalpy difference between steam and condensate.

| Setting | Default | Allowed |
| --- | --- | --- |
| Steam pressure | 1 bara | 0.00612 to below 220.64 bara |
| Steam inlet temperature | 180 °C | Saturation temperature to 800 °C |
| Condensate temperature | Saturated water at the steam pressure | 0 °C to the saturation temperature |

The steam must condense. If the condensate temperature is above saturation, or the inlet temperature is below it, `run`
stops with an `IllegalArgumentException` that gives the saturation temperature. A temperature up to 0.05 °C on the wrong
side counts as saturated, so values rounded to one decimal work. When you raise the steam pressure above 10 bara, set
the inlet temperature too, because 180 °C is then below saturation.
