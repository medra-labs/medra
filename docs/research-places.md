# From GPS visits to named places (research, 2026-10-23)

## 1. Products

**Google Maps Timeline.** Each visit (`placeVisit`) stores one chosen place plus `otherCandidateLocations`, a `placeConfidence` (LOW / MEDIUM / HIGH / `USER_CONFIRMED`), a `visitConfidence` score, and `editConfirmationStatus`. Places the user marked (home, work, private labels, searched addresses) get a `semanticType` and act as strong priors. The user fixes wrong visits by picking from the candidate list ("edit visit"), and that correction is stored as confirmed. Since late 2024 / mid-2025 Timeline lives on the device only, with an optional encrypted backup and auto-delete after 3/18/36 months; the web Timeline is gone. Sources: https://locationhistoryformat.com/reference/semantic/ , https://support.google.com/maps/answer/14169818

**Apple.** `CLVisit` (iOS 8+) gives only coordinate, `horizontalAccuracy`, arrival and departure dates. No place name, so apps resolve the POI themselves (https://developer.apple.com/documentation/corelocation/clvisit). Significant Locations is on-device and end-to-end encrypted. iOS 26 added **Visited Places** in Apple Maps: opt-in, it detects places you spend time at (restaurants, shops), lists them under Library > Visits, lets you delete or correct them, and is E2E encrypted. It was not available in the EU at launch (https://9to5mac.com/2026/03/19/ios-26s-new-apple-maps-feature-has-quickly-become-a-favorite/ , https://heise.de/-11077230).

**Foursquare Movement SDK (ex-Pilgrim).** Stop detection from speed, distance, heading and dwell (about 2-3 min), then "Snap-to-Place", an ML model using GPS, Wi-Fi and Bluetooth, returns up to 50 candidates with confidence. Apps set a minimum (Low 70%, Medium 80%, High 90%); the Swarm app only notifies at Medium+. Arrivals can include 4 alternates ordered by confidence. Trained on years of explicit Swarm check-ins. Sources: https://docs.foursquare.com/developer/docs/set-up-visit-detection-notifications-criteria , https://docs.foursquare.com/developer/docs/movement-sdk-ios-advanced-functionality , https://foursquare.com/article/a-guide-to-getting-the-most-out-of-pilgrim-sdk/

**Arc / Moves-style apps.** Arc (on the open-source LocoKit, LGPL) builds its own Visits and Paths on top of raw GPS, assigns places from a POI provider, and has a "learning engine": once you confirm a place, later visits at the same spot are named automatically (https://github.com/sobri909/LocoKit , https://apps.apple.com/us/app/arc-timeline-trips-places/id1063151918). Gyroscope and similar apps used the same approach: OS visits + Foursquare/Google lookup + user correction.

## 2. The usual pipeline

1. **Stay-point detection.** Classic rule: points staying within a distance threshold (about 100-200 m) for a minimum time (about 5-30 min) (Li et al. 2008, Zheng's GeoLife). Alternatives: DBSCAN / ST-DBSCAN, or the OS visit API.
2. **Personal places.** Cluster stay points over weeks into the person's own places (home, work, class) and match new visits to them first. This is the biggest win: most visits are repeats.
3. **Reverse geocoding vs POI lookup.** Reverse geocoding gives an address ("Rúa X 12"); POI lookup (Nearby Search) gives venues ("Saudade gym"). Use POI lookup only for unknown places.
4. **Ranking candidates when several are within GPS error.** Signals: distance normalized by accuracy, category priors by time of day and duration (gym 1 h in the evening, bar at night, university mornings), popularity (Google's default ranking), opening hours, and personal history (places and categories you visit). POIFormer reports that the category prior alone is worth 4 points of top-1 and about 20 points of top-3.
5. **Asking.** Products only ask when confidence is low or the visit is new and long; they show the top 3-5 candidates, and store the answer as a confirmed place so it is never asked again.

## 3. Research and accuracy

- POIFormer (2025, arXiv 2507.09137): nearest-POI top-1 is 90% in sparse Lausanne but 26% in a dense synthetic Los Angeles with GPS noise; with time, duration, category priors and the person's visit sequence, top-1 is 72% and top-3 91%. City centres often have 50+ POIs within 100 m, and GPS error is 5-15 m (https://arxiv.org/html/2507.09137v1).
- Bhattacharya, Kulik & Bailey (2015): 96.5% recall at top-5 at building level; indoor and urban-canyon stays are the hard cases (https://people.eng.unimelb.edu.au/baileyj/papers/pmc.pdf).
- Prior-probability annotation (arXiv 2204.09054) and HMM labeling (AGILE 2024) list place ambiguity and low accuracy as the main error sources (https://arxiv.org/pdf/2204.09054 , https://agile-giss.copernicus.org/articles/5/25/2024/).
- **Known failures:** bar or café next to a university or office (same building, 10 m apart); several shops in one mall or building; multi-storey buildings (no floor); stale POIs (closed businesses); waiting at a bus stop or parking lot labelled as the shop next to it. Time of day and personal history fix most of these; floors and malls usually need a question.

## 4. Data sources and cost

**Google Places API (New)** (pricing page updated 2026-10-21: https://developers.google.com/maps/billing-and-pricing/pricing). Since March 2025, free caps per SKU instead of the $200 credit.

| SKU | Free per month | Then per 1,000 |
|---|---|---|
| Nearby Search Pro (id, displayName, types, location) | 5,000 | $32 |
| Nearby Search Enterprise (+ rating, hours) | 1,000 | $35 |
| Place Details Essentials | 10,000 | $5 |
| Place Details Pro | 5,000 | $17 |

Nearby Search returns up to 20 places, rank by POPULARITY or DISTANCE (https://developers.google.com/maps/documentation/places/web-service/nearby-search). Terms: `place_id` may be stored indefinitely; coordinates and other content only 30 days (https://cloud.google.com/archive/maps-platform/terms/maps-service-terms-20250501). Best coverage of small businesses.

**Foursquare Places API.** Pro endpoints: first 10,000 calls free, then $15 per 1,000; Premium (hours, photos, tips) from $18.75 per 1,000; a pricing change was announced for 2026-06-01, so check the official page before choosing (https://apis.io/plans/foursquare/foursquare-plans-pricing/). **FSQ OS Places**: 100M+ POIs, Apache 2.0, monthly, self-hostable as Parquet; filter by confidence because it has junk (https://simonwillison.net/2024/Nov/20/foursquare-open-source-places).

**OpenStreetMap.** Nominatim public server: 1 req/s max, cache required, identifying User-Agent, attribution (ODbL) (https://operations.osmfoundation.org/policies/nominatim/). Overpass public: about 10,000 queries/day for occasional use, divide by 100 for apps (https://wiki.openstreetmap.org/wiki/Overpass_API). Both self-hostable (an Overpass or Nominatim for one region fits on a small server). Small business coverage is good in some European cities, patchy elsewhere, and names are often missing or outdated.

**Privacy.** Google and Foursquare see a coordinate each time you look up a place, tied to your API key: that tells them where you are. Mitigation: only query new places, not every visit, and round coordinates slightly. Self-hosted OSM or FSQ OS Places sends nothing outside.

## 5. Recommendation for a self-hosted assistant

1. Detect visits on the phone; match them first to the person's own places (named once, reused forever). No network call.
2. For a new place, query a provider chosen in settings: local OSM / FSQ OS Places by default, Google or Foursquare if the person adds a key. Store `place_id`, the name the person accepted, and nothing else from Google beyond 30 days.
3. Rank candidates with distance/accuracy, time-of-day category priors, duration, opening hours and history. Name it automatically above a confidence threshold (a setting); below it, ask once with the top 3 and learn from the answer.
