# Privacy note: trip planner

This app is a personal, unofficial project. It has no server of its own and collects no data.

When you plan a trip, the app sends what's needed directly from your phone to these services:

- **Google Maps Platform**, only if you add your own Google key: what you type in the address boxes, and your start and destination, for suggestions, the route and chargers along it; and, on Find a charger, the area you search. When a trip is planned, the positions of the charging stops (and of chargers being considered) are sent to find places to eat nearby; your list of favorite restaurants is not sent. The Google map loads from Google as you view it. Google's [Terms of Service](https://cloud.google.com/maps-platform/terms) and [Privacy Policy](https://policies.google.com/privacy) apply. By using this feature you agree to the [Google Maps/Google Earth Additional Terms of Service](https://maps.google.com/help/terms_maps/).
- **OpenStreetMap services** (routing.openstreetmap.de, photon.komoot.io and overpass-api.de): addresses as you type, the route, and the positions of charging stops to find food nearby, when you have no Google key or have switched Google off.
- **Open-Meteo**: points along the route, for hills and weather.
- **US Department of Energy charger list**: the route, or the area you search on Find a charger, when you have no Google key.

Your Google key stays in the app's encrypted storage on your phone and is left out of backups. Google's route and charger results are not saved.
