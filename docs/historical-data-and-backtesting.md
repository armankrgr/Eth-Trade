# Historical Data And Backtesting

The dashboard can run from live Kraken data, but long-range testing should use stored candles.

## Local Postgres

Start the database:

```powershell
docker compose up -d postgres
```

If the Docker volume already existed before a schema change, apply the idempotent schema manually:

```powershell
.\scripts\apply-postgres-schema.ps1
```

The database is initialized with tables for:

- `market_candles`
- `strategy_experiments`
- `model_training_runs`
- `model_predictions`
- `backtest_runs`
- `backtest_trades`
- `live_trade_positions`

The intent is to keep the workflow explicit:

1. Store clean candles from 2020 to today in `market_candles`.
2. Save strategy settings in `strategy_experiments`.
3. Save each trained model and its accuracy, win rate, drawdown, and artifact path in `model_training_runs`.
4. Save every model signal and later outcome in `model_predictions`.
5. Save simulated trades in `backtest_runs` and `backtest_trades`.
6. Save real tracked entries in `live_trade_positions` when persistence is added to the web tracker.

The database can hold large research history, but a 90% test score or 75% win rate cannot be guaranteed by storage alone. Treat those as target metrics, then validate with walk-forward tests, fees, slippage, and out-of-sample periods.

Enable the web app to read stored candles by adding `web-app/src/main/resources/application-local.properties`:

```properties
market.history.jdbc.enabled=true
market.history.jdbc.url=jdbc:postgresql://localhost:5432/market_signal_dashboard
market.history.jdbc.username=market
market.history.jdbc.password=market
```

## Fetch Historical Candles

Kraken's public OHLC endpoint is useful for the live dashboard, but it does not provide the full 2020-to-now history in one normal request. For research/backtesting, use the Coinbase Exchange public candle endpoint and store the result locally.

Fetch hourly ETH-USD and BTC-USD candles from 2020 until now:

```powershell
.\scripts\sync-coinbase-history.ps1
```

Import the generated CSV files into Postgres:

```powershell
.\scripts\import-history-to-postgres.ps1
```

The CSV files are written to `data/historical/`, which is intentionally ignored by git.

The default granularity is `3600` seconds, so each row is one 1-hour candle. To fetch a different interval:

```powershell
.\scripts\sync-coinbase-history.ps1 -GranularitySeconds 86400
```

## Hourly Strategy Research

After syncing hourly data, run the walk-forward research script:

```powershell
python .\ai-advisor\scripts\research_hourly_strategy.py --input-directory .\data\historical --output-directory .\data\research
```

It searches strategy thresholds on the older training period, then reports the selected configuration on the newer test period. Use the test-period win rate as the honest number; a high training win rate alone is usually overfitting.

For heavier ML training with feature extraction, model tuning, fees/slippage,
and month-by-month walk-forward validation, run:

```powershell
pip install -r .\ai-advisor\requirements.txt
python .\ai-advisor\scripts\train_heavy_strategy.py --input-directory .\data\historical --output-directory .\data\models\heavy
```

The heavy trainer writes a versioned `.joblib` artifact plus metadata and
validation metrics. The `.joblib` artifact is intended for Python inference or
a later ONNX/JVM bridge; the Spring rule engine remains the primary live signal.

## Backtesting Model

`BacktestService` walks through historical candles, calculates the same weighted signal model used by the dashboard, and simulates only tradable setups. The first version checks whether the first target or stop-loss is hit within a fixed holding window.

This is still an informational research tool, not financial advice. Later improvements can add:

- Fees and spread/slippage
- Separate results by `Risky`, `Confirmed`, and `Strong`
- Multiple target exits
- Walk-forward validation
- Feature export for ML training
