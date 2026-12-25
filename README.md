# My IONIQ 5

An unofficial Android phone and Wear OS app for a Hyundai IONIQ 5 on **US Bluelink**: remote controls, a home-screen widget, and history graphs built from what the car reports.

It's a personal fork of [Open Blue](docs/OPEN_BLUE.md), developed for a 2026 IONIQ 5 Limited and a Galaxy Watch7. Not affiliated with or endorsed by Hyundai.

*All pictures below are rendered by the app's tests with made-up data.*

## Phone app

| Home | Climate | Charging |
|:---:|:---:|:---:|
| <img src="docs/images/home.webp" width="260" alt="Home screen"> | <img src="docs/images/climate.webp" width="260" alt="Climate screen with seat controls"> | <img src="docs/images/charging.webp" width="260" alt="Live charging screen"> |
| Battery, range, buttons and tiles you choose | Temperature, and tap a seat to heat or cool it | Level, speed, finish time and limits |

| Vehicle | Data | Batteries |
|:---:|:---:|:---:|
| <img src="docs/images/vehicle.webp" width="260" alt="Car from above with tire pressures"> | <img src="docs/images/data.webp" width="260" alt="Data menu"> | <img src="docs/images/batteries.webp" width="260" alt="Battery history graphs"> |
| Tire pressures, open doors and windows | All the history in one place | High-voltage and 12V history, drain while parked |

| Energy | Tires | Charging log |
|:---:|:---:|:---:|
| <img src="docs/images/energy.webp" width="260" alt="Energy used by each drive"> | <img src="docs/images/tires.webp" width="260" alt="Tire pressure history"> | <img src="docs/images/chargelog.webp" width="260" alt="Monthly charging graph"> |
| Each drive, by day, week or month | Pressure over time, by wheel | Each session with its charger level, and monthly totals |

| Monthly report | Leave by | Appearance |
|:---:|:---:|:---:|
| <img src="docs/images/report.webp" width="260" alt="Monthly report"> | <img src="docs/images/leaveby.webp" width="260" alt="Leave by with weather rules"> | <img src="docs/images/appearance.webp" width="260" alt="Appearance settings"> |
| Save as PDF, with savings over a gas car | Precondition on a schedule, only in cold or heat if you like | Theme, accent, home and widget buttons |

Also in the app:

- **Paint color** chosen in Settings carries through to the car pictures.
- **Find my car:** an arrow and live distance in feet from your phone to the car.
- **Parking spot** saved when the phone disconnects from the car's Bluetooth.
- **Quick Settings tiles** for Lock, Unlock and Climate.
- **Notifications** for command results, ongoing charging, charging finished or stopped, car left unlocked or open, low 12V and tire pressure.
- **Updates itself** from this repository's latest release.

## Service and owner's manual

| Service schedule and records | Owner's manual |
|---|---|
| <img src="docs/images/service.webp" width="260" alt="Service tab with next due items"> | <img src="docs/images/manual.webp" width="260" alt="Manual chapters and search"> |

- **Service** shows what's due next by mileage or date (normal or severe use), from the 2026 IONIQ 5 schedule, and reminds you 500 miles or 30 days ahead.
- Mark work as done with date, mileage, cost and a photo or PDF of the invoice. **Export** saves a zip of all records and invoices; keep a copy for warranty claims.
- **Parts and sizes** for the things you replace (filter, wipers, tires, fluids, batteries), also shown in the matching manual sections. Check part numbers against your VIN.
- **Jacking diagram** showing the lift points and the battery area to keep clear.
- **Update notification** with an Install button.
- **Day and night widget:** the large widget is light while the sun is up where the car is, and dark with the car's lights on after sunset.
- **Energy:** kWh for each drive split by use, braking regen, and a range estimate from your own driving.
- **Owner's manual:** the manual is Hyundai's, so it isn't included here. Turn your own PDF copy into a file for the app with `python3 tools/manual/build_pack.py manual.pdf my.manual.zip` (needs pdfplumber, pypdf, Pillow and poppler), then choose it under Service → Owner's manual. Don't publish that file.

## Home-screen widget

<img src="docs/images/widget.webp" width="420" alt="Large home-screen widget">

Sends commands without opening the app. Unlock asks for your fingerprint. Choose its buttons in Settings > Appearance. Smaller sizes use a more compact layout.

## Watch (Wear OS)

| App | Charging | Find car | Tile |
|:---:|:---:|:---:|:---:|
| <img src="docs/images/watch-app.webp" width="180" alt="Watch app"> | <img src="docs/images/watch-charging.webp" width="180" alt="Watch app while charging"> | <img src="docs/images/watch-find.webp" width="180" alt="Find car on the watch"> | <img src="docs/images/watch-tile.webp" width="180" alt="Watch tile"> |

Find car shows distance and direction to the car or the saved parking spot. There's also a battery complication you can add to a watch face. The watch talks only to the phone and never holds your Hyundai sign-in.

## Install

1. On your phone, open the [latest release](https://github.com/CharliePup/open-blue-android-us/releases/tag/latest), download `OpenBlue.apk` and allow the install.
2. Sign in with **Hyundai USA**: your MyHyundai email, password and Bluelink PIN.
3. For the watch, install `OpenBlueWatch.apk` on the watch itself. After that, use **App update** at the bottom of the watch app.

Optional setup:

- **Parking spot:** Settings > Car, pick the car's Bluetooth, and allow location all the time.
- **Quick Settings tiles:** add them from the phone's Quick Settings edit screen.
- **Alerts:** background checks run every 3 hours by default. Change them in Settings > Notifications.

To build your own copy with your own signing key, see [Stable signing](docs/OPEN_BLUE.md#stable-signing-so-updates-install-over-the-old-version).

## Good to know

- Graphs fill in as the car reports, so a new install starts mostly empty.
- Figures such as efficiency, drain and cost are estimates from those reports.
- US Bluelink limits how often it can be asked. "Wake car" also draws on the 12V battery, so use it sparingly.
- It relies on an undocumented Hyundai interface that can change at any time. Use at your own risk.
- Your sign-in is stored encrypted on the phone and sent only to Hyundai. There is no analytics. Weather, maps, updates and optional experiments use other services, listed under [Privacy](docs/OPEN_BLUE.md#privacy).

## Credits

- Based on Open Blue and its US fork.
- 3D car: based on ["2024 Hyundai Ioniq 5 N"](https://skfb.ly/ptJQN) by [Ddiaz Design](https://sketchfab.com/ddiaz-design), [CC BY-NC 4.0](http://creativecommons.org/licenses/by-nc/4.0/), modified. **Non-commercial use only.**
- Weather: [Open-Meteo](https://open-meteo.com/) (CC BY 4.0).
- Typeface: [Barlow](https://github.com/jpt/barlow), SIL Open Font License 1.1.

## 3D model credits

- IONIQ 5: "2024 Hyundai Ioniq 5 N" by [Ddiaz Design](https://sketchfab.com/ddiaz-design), CC BY-NC 4.0, modified.
- Kia EV6: "[Kia EV6 GT](https://sketchfab.com/3d-models/kia-ev6-gt-8beca15138814680a85c25c5fc02a031)" by [Nieve5677](https://sketchfab.com/niev), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), modified.
