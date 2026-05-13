# ETH Price Tracker

A practice project built like a real small Spring application:

- Kotlin + Spring Boot
- Gradle wrapper
- Thymeleaf server-rendered UI
- HTMX refreshes for the price card
- Coinbase public market data for `ETH-USD`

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

## Test

```powershell
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat test
```

The app calls Coinbase's free public endpoint:

```text
https://api.exchange.coinbase.com/products/ETH-USD/ticker
```

## Next steps

- Add more trading pairs.
- Store quote snapshots in a database.
- Add a small chart.
- Add a settings page for refresh interval and pair selection.
