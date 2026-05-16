# Historical Data And Backtesting

The dashboard can run from live Kraken data, but long-range testing should use stored candles.

## Local Postgres

Start the database:

```powershell
docker compose up -d postgres
```

The database is initialized with tables for:

- `market_candles`
- `backtest_runs`
- `backtest_trades`

## Fetch Historical Candles

Kraken's public OHLC endpoint is useful for the live dashboard, but it does not provide the full 2020-to-now history in one normal request. For research/backtesting, use the Coinbase Exchange public candle endpoint and store the result locally.

Fetch daily ETH-USD and BTC-USD candles from 2020 until now:

```powershell
.\scripts\sync-coinbase-history.ps1
```

Import the generated CSV files into Postgres:

```powershell
.\scripts\import-history-to-postgres.ps1
```

The CSV files are written to `data/historical/`, which is intentionally ignored by git.

## Backtesting Model

`BacktestService` walks through historical candles, calculates the same weighted signal model used by the dashboard, and simulates only tradable setups. The first version checks whether the first target or stop-loss is hit within a fixed holding window.

This is still an informational research tool, not financial advice. Later improvements can add:

- Fees and spread/slippage
- Separate results by `Risky`, `Confirmed`, and `Strong`
- Multiple target exits
- Walk-forward validation
- Feature export for ML training
