# Market Signal Dashboard

A practice project built like a real small Spring application:

- Kotlin + Spring Boot
- Gradle wrapper
- Thymeleaf server-rendered UI
- HTMX refreshes for the price card
- Kraken public exchange market data for modular markets like `ETH/USD` and `BTC/USD`

## Run locally

Use Java 21:

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat :web-app:bootRun
```

Then open:

```text
http://localhost:8080
```

Market data uses safe defaults in `application.properties`. Local proxy settings can live in ignored `application-local.properties`:

```properties
market.http.proxy.enabled=true
market.http.proxy.type=HTTP
market.http.proxy.host=127.0.0.1
market.http.proxy.port=10809
```

If your proxy is SOCKS instead of HTTP, change `market.http.proxy.type=SOCKS`.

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
