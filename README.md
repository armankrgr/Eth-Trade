# ETH Price Tracker

A practice project built like a real small Spring application:

- Kotlin + Spring Boot
- Gradle wrapper
- Thymeleaf server-rendered UI
- HTMX refreshes for the price card
- Kraken public exchange market data for `ETH/USD`

## Run locally

Use Java 21:

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat bootRun
```

Then open:

```text
http://localhost:8080
```

If your network needs a local proxy for market data, set `market.http.proxy.enabled=true`
and update `market.http.proxy.host` / `market.http.proxy.port`.

## Test

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat test
```

The app calls Kraken's free public endpoints:

```text
https://api.kraken.com/0/public/Ticker?pair=ETHUSD
https://api.kraken.com/0/public/OHLC?pair=ETHUSD&interval=60
```

## Next steps

- Add more trading pairs.
- Store quote snapshots in a database.
- Add a small chart.
- Add a settings page for refresh interval and pair selection.
