# Market Signal Dashboard

A Kotlin/Spring Boot dashboard for watching crypto market conditions, comparing rule-based trade signals, and experimenting with research-backed AI advisor output.

The project is intentionally server-rendered and modular: the web app stays small, market integrations live behind service interfaces, and research artifacts are kept outside Git so the repository remains safe to share.

The primary application is Kotlin/Spring Boot. Python scripts under `ai-advisor/scripts/` are offline research and model-training tools, not the runtime backend.

## What It Does

- Fetches public ETH/USD and BTC/USD market data from Kraken.
- Computes trend, momentum, mean-reversion, risk/reward, candle, and liquidity signals.
- Renders a Thymeleaf dashboard with HTMX-powered refreshes.
- Supports optional PostgreSQL-backed historical candles for backtesting.
- Includes an `ai-advisor` module for feature extraction, baseline recommendations, and offline model research.
- Provides tests around market services, indicators, backtesting, and web behavior.

## Architecture

```text
market/       Shared market models, Kraken client, indicators, signals, backtesting
eth/          ETH-specific market module
btc/          BTC-specific market module
ai-advisor/   Baseline advisor plus Python research/training scripts
web-app/      Spring Boot application, controllers, config, templates, static CSS
db/           Optional PostgreSQL schema for historical candles
scripts/      Local data and database helper scripts
docs/         Notes for historical data and backtesting
```

The Spring application uses rule-based signals as the primary decision path. Python model training is kept as an offline research workflow; generated data, models, reports, and exports are ignored by Git.

## Tech Stack

- Kotlin
- Spring Boot
- Gradle
- Thymeleaf
- HTMX
- PostgreSQL for optional historical data
- Python/scikit-learn for offline advisor experiments

## Run Locally

Use Java 21:

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat :web-app:bootRun
```

Open:

```text
http://localhost:8080
```

A lightweight JSON health summary is available at:

```text
http://localhost:8080/api/system/health
```

It reports application status, configured market modules, the Kraken data provider, and whether optional historical database storage is disabled, connected, or unavailable.

The app calls Kraken public endpoints and does not need API keys:

```text
https://api.kraken.com/0/public/Ticker?pair=ETHUSD
https://api.kraken.com/0/public/OHLC?pair=ETHUSD&interval=60
```

Local-only overrides can live in ignored `application-local.properties`:

```properties
market.http.proxy.enabled=true
market.http.proxy.type=HTTP
market.http.proxy.host=127.0.0.1
market.http.proxy.port=10809
```

## Optional Historical Data

Start PostgreSQL:

```powershell
docker compose up -d postgres
```

Apply the schema and import/sync candles with the helper scripts in `scripts/`. See `docs/historical-data-and-backtesting.md` for the full workflow.

## Test

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat test
```

## Public Repository Notes

No exchange credentials are required, and generated research outputs are excluded from version control. Treat all dashboard output as educational market analysis, not financial advice.
