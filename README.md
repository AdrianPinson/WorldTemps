# WorldTemps

A Java temperature explorer with a JavaFX desktop dashboard and a reusable analysis
core. Filter daily readings by location and date, compare cities, aggregate trends,
and export the results. Historical weather comes from Open-Meteo, with CSV import
and an offline demo also available. This project began as linked-list coursework and now retains
that foundation behind a separate presentation and query layer.

![WorldTemps with Open-Meteo historical weather](docs/weather-api.png)

The preview shows ERA5 daily means for Longview, London, and Tokyo, January–March
2025, fetched from Open-Meteo and reused from the validated local cache.

## Try the packaged desktop app

Download the bundled ZIP matching your OS and architecture from the latest
successful GitHub Actions package run, extract it, and open WorldTemps. These
packages include Java and JavaFX; Maven and a separate Java installation are not
required. Portable ZIPs are also available for machines with Java 17+.

CI builds Windows, macOS, and Linux packages, checks their extracted launchers,
and supplies SHA-256 checksums and source provenance. On `main`, a successful
package matrix prepares a **draft** versioned release for review; it does not
publish automatically. See [package and release instructions](docs/release.md)
for launch paths, platform requirements, and validation limits.

Use `--demo` for immediate offline startup. The default opens city search.

## Build and run from source

Requirements: **JDK 17+**, **Maven 3.9+**, and a graphical desktop session.
Maven downloads the JavaFX libraries for your operating system.

```sh
mvn clean verify
mvn javafx:run
```

The app opens **Find historical weather**. Search for a city, select the correct
state/country and coordinates, and add up to three locations. Choose the date range,
then load. No API key or account is needed for the free noncommercial endpoint.

![City search and archive selection](docs/weather-search.png)

**Find weather** reopens this dialog at any time. **Import CSV** loads local data.
**Offline demo** loads 270 invented Fahrenheit readings for Longview, London, and
Tokyo; those values are clearly labeled synthetic and are not historical observations.

### Weather API behavior

- City search uses Open-Meteo's GeoNames geocoding endpoint, then requests ERA5 daily
  mean temperatures for the selected coordinates, dates, and timezone.
- Data is **historical reanalysis**, not a live forecast or a direct station record.
  Minimum/maximum cards are extrema of daily mean readings, not daily high/low temperatures.
- Dates run from January 1, 1940 through six days before the current UTC date. ERA5
  is published with a five-day delay; the application keeps one additional day of
  margin. Each load is limited to 3,660 days and three cities.
- API temperatures are requested in Fahrenheit. Responses are checked for supported
  units, aligned arrays, valid/unique dates, finite numbers, and the requested range.
  Celsius responses are converted explicitly. Null or absent days are counted as
  unavailable and are never substituted with zero.
- Every selected city must load successfully before replacing the current dataset.
  A failed load preserves the previous view. API datasets replace, rather than blend
  with, CSV or synthetic demo data.
- Region filters for API data use the first IANA timezone component (for example,
  America, Europe, or Asia), not inferred continents. Source details show full
  coordinates, timezone, origin, fetched time, and unavailable-day counts.
- Selected locations with identical city/state/country labels but different
  coordinates are rejected, so the existing comparison model cannot silently merge them.

Searches and loads run off the UI thread. Requests use an 8-second connection
limit and a 15-second request timeout. HTTP 429 and server errors receive one
retry with a delay capped at two seconds; other client errors are not retried.
There is no request on every keystroke: search is an explicit action.

### Cache and offline use

Validated responses are stored under `~/.worldtemps/weather-cache`. Cache keys
include the full request: coordinates, date range, units, timezone, and model.
Weather responses remain fresh for seven days; city searches for thirty days.
Fresh entries are used without an HTTP request. Corrupt entries are ignored.

If a network request fails or the service is unavailable/rate-limited, an older
validated matching weather entry may be used. The app prominently labels this
**OFFLINE CACHE**, retains its original fetched time, and notes that it may be out
of date. Invalid requests, malformed new responses, and cancellation do not silently
fall back to stale data. Failure to write the cache does not discard a successful
weather response; source details report that the cache copy was not saved.

Exact previously loaded ranges work offline; arbitrary new ranges still need the
API. The standalone demo remains available with no prior downloads. Cache files
can be removed when the app is closed to force a new request.

### Dashboard features

- Region and country filters narrow the available city choices.
- City labels include state and country to distinguish identical names.
- Inclusive date filters; blank dates mean no date bound.
- Average, minimum, maximum, and count cards calculated from the same filtered
  readings shown in the table.
- Compare up to three cities with distinct chart colors and a legend.
- Switch between raw readings, daily means, monthly means, and yearly means.
- Hover for period averages, extrema, and source-reading counts.
- Export filtered readings or chart data as CSV.
- A sortable table with numeric temperature sorting and calendar date sorting.
- Clear empty results, invalid-date feedback, reset, and demo reload controls.
- Keyboard-accessible standard controls and a scrollable layout for smaller windows.

Change your filters, then click **Apply filters**. **Reset filters** shows all
matching locations. When All cities is selected, summaries and the table include
all matches, while the chart asks you to select a city rather than connecting
unrelated locations into one trend.

### Compare and aggregate

Select a primary city, choose up to two additional cities under **Compare with**,
then click **Compare cities** (or **Apply filters**). City choices respect the region
and country filters. To compare countries, leave Country set to All countries;
for comparisons across regions, also choose All regions. Repeated selections are
counted once, and every city uses the same inclusive date range.

The resolution selector changes the chart immediately. Cards and the table always
summarize the selected **raw source readings**. Their combined mean is weighted by
source records, not equally by city. Period means are also calculated directly from
source records, not by averaging monthly means into yearly values.

Missing dates and periods are not filled with zero. Duplicate source records remain
part of the averages and counts. A date filter can select only part of a month or
year; that bucket uses only the included readings. Period start/end labels identify
the calendar bucket, not a guarantee that every date in that bucket was observed.
Raw/daily charts use actual day spacing; monthly/yearly charts use calendar periods.

The plot samples the **entire chart window** to at most 1,000 points per city. An ordered
min/max envelope preserves the first/last points and each bucket's lowest/highest mean
values. The notice identifies sampling. Chart-window date controls zoom without changing
filters, table rows, summaries, or exports; reset zoom returns to the full filtered period.
Aggregated monthly/yearly points overlapping a zoom boundary retain the whole bucket's
value. Sampling is a visual envelope, not new observations or a replacement for analysis.

### Export CSV

Use **Export CSV** above the table:

- **Filtered readings** exports all matching raw rows across pages in the table's current sort
  order using the input CSV schema, so the file can be imported back into WorldTemps.
- **Chart data** exports all selected series at the current resolution, including
  points beyond the plot limit. Columns are Country, State, City, Resolution,
  PeriodStart, PeriodEnd, AverageTemperatureF, MinimumTemperatureF,
  MaximumTemperatureF, and ReadingCount. This analysis format is distinct from the
  raw import format.

Exports use UTF-8, ISO dates for chart periods, decimal points independent of system
locale, and standard CSV quoting. Files are written in the background to a temporary
file and replaced only after the complete write succeeds. Failed exports show an
error and preserve the dashboard view.

## Console interface

The existing console workflow remains available as a separate executable JAR:

```sh
mvn clean verify
java -jar target/worldtemps.jar
java -jar target/worldtemps.jar /path/to/city_temperature.csv
java -jar target/worldtemps.jar --help
```

The JAR bundles its CSV dependencies and demo data, so it works from any working
directory. It is the **console** distribution; use `mvn javafx:run` for the desktop
interface. Native app-image ZIPs with a bundled runtime are built separately; OS installers
and developer signing/notarization are not included.

## CSV contract

UTF-8 CSV with a header containing these columns. Order and capitalization may vary:

```csv
Region,Country,State,City,Month,Day,Year,AvgTemperature
North America,US,Texas,Longview,1,1,2025,45.0
Europe,UK,,London,1,1,2025,38.0
```

Temperatures are interpreted as **Fahrenheit**. The original dataset's `-99`
missing-temperature marker is excluded. An actual value of -99 °F therefore cannot
be imported using this format; other finite negative temperatures are valid.
Dates must be calendar-valid. Region, country, and city are required; state may be
blank. Location labels are matched as supplied (`US` and `United States` are
separate labels).

Quoted commas and escaped quotes are supported. Invalid individual records are
skipped and counted. Missing required headers or malformed CSV quoting fail the
import. **Import details** shows up to 20 diagnostic examples. Record numbers count
the header as record 1, not physical lines when quoted fields contain newlines.

## Design

| Component | Responsibility |
| --- | --- |
| `model/Reading` | Immutable location, date, and Fahrenheit temperature |
| `collection/ReadingList` | Custom linked-list nodes, append, and iteration |
| `importer/CsvTemperatureLoader` | CSV parsing and validation diagnostics |
| `service/TemperatureData` | Core extrema and city-history queries |
| `service/DashboardQuery` | Shared filters, location options, and summary calculations |
| `service/TemperatureAnalysis` | Per-city daily, monthly, and yearly aggregation |
| `exporter/CsvExporter` | Raw and analysis CSV exports |
| `weather/OpenMeteoClient` | Geocoding, response validation, dates, units, and cache policy |
| `weather/HttpWeatherTransport` | HTTP timeouts and bounded retry |
| `weather/WeatherCache` | Exact-request disk cache |
| `ui/WeatherLoadDialog` | City search, explicit selection, and archive dates |
| `ui/DashboardView` | JavaFX controls, presentation, and background import orchestration |
| `ui/TemperatureDashboard` | Desktop application lifecycle |
| `WorldTemps` | Console entry point |

The custom linked list preserves the project's data-structures foundation without
coupling mutable nodes to reading records. The query layer contains no JavaFX code and returns immutable results. It builds
chronological and per-location indexes on the background load worker, uses binary
date bounds, and merges up to three pre-sorted city ranges. Imports remain
memory-resident. See the [performance report](docs/performance.md) for a reproducible
500,000-row selective-query benchmark, construction cost, and limitations. The original coursework remains available in Git history.

## Validation

```sh
# 87 unit and console regression tests; no graphical session required
mvn clean verify

# Plus 19 integration tests against real JavaFX controls; requires a display
mvn -Pui-tests clean verify

# Linux CI / headless desktop environment
xvfb-run -a mvn -Pui-tests clean verify
```

Tests run without external API calls: weather payloads are explicit invented fixtures,
and HTTP transport tests use a local test server. A separate live smoke check loaded
three geocoded cities and 270 ERA5 daily means, then verified cache-only reuse.

The UI tests exercise filter/card/chart/table consistency, date validation, reset,
empty matches, sorting, import recovery, multi-city comparisons, resolution changes,
export success/failure, and layout. Unit tests also verify leap years, year
boundaries, weighted means, partial periods, quoted Unicode CSV round trips, and
failed destination cleanup, request timeouts/retries, response validation, unit conversion,
cache freshness, corrupt entries, offline provenance, and weather-load recovery.
UI tests also fail on uncaught JavaFX application-thread errors. Screenshots of the running dashboard
and city comparisons are generated in `target/ui/`. GitHub Actions builds the app, smoke
tests the console JAR, runs JavaFX tests under Xvfb, and uploads the preview.

Linux desktops need GTK 3 and X11 libraries. On Ubuntu 24.04, install
`libgtk-3-0t64 libxtst6`; headless tests also require `xvfb`.

## Weather data attribution

Weather data: [Open-Meteo Historical Weather API](https://open-meteo.com/en/docs/historical-weather-api)
and ECMWF ERA5 reanalysis, under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
The app processes daily mean temperature data into comparisons and averages and
may convert Celsius to Fahrenheit. Location search data is based on
[GeoNames](https://www.geonames.org/) via the
[Open-Meteo Geocoding API](https://open-meteo.com/en/docs/geocoding-api).
See [Open-Meteo's terms](https://open-meteo.com/en/terms) for the free endpoint's
noncommercial-use and request limits.

API screenshots show fetched historical data; the offline demo and unit-test
responses are synthetic and labeled accordingly. This application does not
provide a current-weather or forecast view.

## Performance and packaging checks

`IndexedQueryTest` compares complete rows and summaries against the old scan
algorithm over 400 deterministic randomized filters. On the documented selective
workload, local medians were 29.504 ms/query for scan/sort and 0.012 ms/query for
indexed lookup. Index construction took 815.7 ms once. These figures exclude
import, rendering, API latency, and export; they are not an overall app speedup.

```sh
python scripts/benchmark.py
python scripts/package_desktop.py
```

Package checks verify resources, CSV/JSON parsing, HTTP/cryptographic support,
linked-runtime use, and launchers after extracting ZIPs into paths with spaces.
Linux graphical behavior is tested under Xvfb. Other platforms receive headless
package checks in CI and still benefit from manual visual testing.

See the [release guide](docs/release.md), [version notes](docs/release-notes.md),
and [demo/interview guide](docs/demo-guide.md). The latter includes resume wording
and the architecture/tradeoffs to be ready to explain.

## Monthly temperature anomalies

Choose a primary city and **Analyze anomalies**. Set an inclusive baseline year range
and a target year outside that range, then calculate. This uses all loaded dates for
that city, independently of dashboard date filters, and makes no additional API requests.
Load or import both periods before analyzing; the offline demo contains only one year.
Duplicate records are averaged once per date. Each observed baseline year's monthly
mean has equal weight; the anomaly is the target month's daily mean minus that baseline.
Every month reports observed/expected days and observed baseline years, including leap days.
Unavailable values stay blank. Partial coverage is explicit and is not a claim of a complete
30-year climate normal. Results are descriptive comparisons, not forecasts or causal attribution.

## Saved analysis workspaces

Use **Workspaces → Save workspace…** to write a portable `.worldtemps` file. It includes
all loaded raw readings, source provenance/diagnostics, region/country/city comparisons,
filter dates, chart resolution, and the applied chart zoom. Reopen it through
**Workspaces → Open workspace…** to restore the comparison offline without the original
CSV, cache, or API. This is a saved snapshot: opening never refreshes its source, and
synthetic data remains labeled synthetic. Weather snapshots retain attribution, coordinates,
timezone, original fetch times, missing-day counts and cache status in Source details.

The versioned JSON format permits 1–500,000 readings up to 64 MiB. Strict reads reject
unknown versions/fields, missing fields, invalid dates/values, mismatched selections,
duplicate keys and trailing content before replacing the dashboard. Writes use temporary
files and replace the destination only after a complete successful save. Failed opens
preserve the previous dataset. Snapshot files are user-editable data, not authenticated
proof of their original source.

## Engineering case study — one city across the dashboard

Two readings for Longview, TX (50°F) and LONGVIEW, TX (60°F) previously passed the
same city filter but produced two summary cities and two series. Location equality,
hashing and chart grouping now follow the case-insensitive country, state and city
index. Both readings remain, with a 55°F mean and one series. Longview, WA stays
separate. Raw CSV exports preserve the spelling in each source row.

Choose **Workspaces → Data quality** to review spelling variants, additional readings
on the same city-day and calendar gaps between each city's first and last observations.
The report includes up to ten example groups. No missing values are invented and
repeated measurements still contribute to averages.

The table shows 1,000 rows per page. Sorting and CSV export cover the full selection.
Filtering datasets over 5,000 rows and aggregating large chart selections use a background
worker. Controls pause during analysis. Explicit table sorts and chart layout still run
on the JavaFX thread. Downsampling only affects plotted points.

Run the optional large-input test on a graphical desktop with
`mvn -Pui-tests -Dworldtemps.benchmark=true verify` (Linux CI-style runners can use
`xvfb-run -a`). It imports 500 cities × 1,000 dates, resets the filters and verifies
the 500,000-row count plus a 1,000-row page. A single Linux OpenJDK 21 run with
headless Monocle and a 1,200 MiB heap took 1,420 ms to import and 222 ms from reset
through CSS and layout. This excludes physical display time. No speedup is inferred
without a matched baseline. The separate 5,001-row integration test checks last-page
navigation, alias grouping and a complete export from the last page.
