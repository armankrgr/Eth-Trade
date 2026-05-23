# AI Advisor

Optional baseline module for ML-assisted market predictions.

The current Spring service exposes an `AiAdvisor` contract, extracts historical
OHLCV plus rule-signal features, and returns a complete trade-plan prediction.
When the rule engine has a `TradePlan`, the advisor reuses those levels. For
watch-only directional predictions, it falls back to recent volatility levels.

## Baseline Training

Export historical feature rows with one record per candle decision point:

- computed indicators from `TechnicalIndicatorService`
- long and short rule scores
- support/resistance distances
- volume
- future-window label `LONG`, `SHORT`, or `NO_TRADE`
- supervised labels for entry, stop loss, and take profit

Then train:

```powershell
python .\ai-advisor\scripts\train_baseline.py --features .\data\features\market-features.csv --output .\data\models\ai-advisor-direction.joblib
```

The script trains a `RandomForestClassifier` for direction and
`GradientBoostingRegressor` models for entry, stop loss, and take profit. Keep
walk-forward validation before wiring a saved artifact into live decisions.

## Heavy Hourly Strategy Training

Install the Python research dependencies. Use Python 3.11 or 3.12 for the
smoothest scikit-learn wheel support:

```powershell
python -m venv .\.venv
.\.venv\Scripts\Activate.ps1
pip install -r .\ai-advisor\requirements.txt
```

Sync hourly candles first:

```powershell
.\scripts\sync-coinbase-history.ps1 -GranularitySeconds 3600
```

Train a versioned heavy model from CSV candles:

```powershell
python .\ai-advisor\scripts\train_heavy_strategy.py `
  --input-directory .\data\historical `
  --output-directory .\data\models\heavy `
  --symbols BTC-USD ETH-USD `
  --model-family random-forest `
  --train-months 24 `
  --test-months 1 `
  --fee-bps 10 `
  --slippage-bps 5
```

Or train from Postgres:

```powershell
python .\ai-advisor\scripts\train_heavy_strategy.py `
  --postgres-url postgresql+psycopg2://market:market@localhost:5432/market_signal_dashboard `
  --output-directory .\data\models\heavy `
  --symbols BTC-USD ETH-USD
```

Outputs:

- `*-features.csv`: generated technical and rule-score features
- `*-walk-forward-metrics.csv`: month-by-month validation results
- `*-metadata.json`: model version, feature contract, and aggregate metrics
- `*.joblib`: classifier, regressors, scalers, and metadata

The heavy model uses:

- RSI, MACD 12/26/9, MA20, MA50
- swing high/low and price position in the range
- nearest support/resistance and distance
- candle patterns, wick/body structure, volume, synthetic spread
- rule-based long/short scores
- labels built from future stop/target simulations with fees and slippage

The Spring app should keep the rule engine as the primary decision path. A
`.joblib` artifact is a Python/scikit-learn format, so JVM integration should
use one of these bridges:

1. expose a small Python inference service that loads the `.joblib` model;
2. export the model to ONNX and load it from Kotlin with ONNX Runtime;
3. export to a JVM-compatible tree format and implement a dedicated predictor.

Until that bridge exists, `BaselineAiAdvisor.kt` remains the safe default and
the heavy model metrics should be treated as research output, not live trading
advice.

To let the Spring app display the latest trained heavy model version, point it
at the metadata file in `application-local.properties`:

```properties
ai.advisor.heavy.metadata-path=data/models/heavy/heavy-hourly-YYYYMMDDHHMMSS-metadata.json
```

This loads the model metadata and version into the AI panel. It does not execute
the `.joblib` model inside the JVM.

## Institutional ETH 1H Research Pipeline

For candidate-first ETH-focused research with BTC context, regime detection,
triple-barrier labels, walk-forward validation, ensemble agreement, realistic
fees/slippage/spread, feature importance, stability checks, and promotion
guards, run:

```powershell
.\.venv\Scripts\python.exe .\ai-advisor\scripts\train_institutional_strategy.py `
  --download-data `
  --input-directory .\data\historical `
  --symbol ETHUSDT `
  --context-symbol BTCUSDT `
  --interval 1h `
  --start-date 2020-01-01 `
  --end-date latest `
  --full-run `
  --train-months 24 `
  --test-months 3 `
  --step-months 3 `
  --search-iterations 12
```

Outputs are written to versioned candidate folders:

- `data/historical/raw/` for incrementally downloaded raw 1H candles plus
  resampled 4H and 1D context files
- `data/historical/processed/` for cleaned, merged, labeled training data
- `models/run_YYYYMMDD_HHMMSS/`
- `reports/run_YYYYMMDD_HHMMSS/`
- `exports/run_YYYYMMDD_HHMMSS/`

The pipeline never overwrites production metadata by default. To request a
promotion comparison, pass `--promote`; the script compares against
`models/production/current-metadata.json`, backs up the incumbent metadata, and
promotes only when the candidate clears the out-of-sample improvement rule.

For a fast local smoke test, use `--quick --max-rows 6000 --train-months 6
--test-months 1 --step-months 3`.

Example full command:

```powershell
.\.venv\Scripts\python.exe .\ai-advisor\scripts\train_institutional_strategy.py `
  --download-data `
  --symbol ETHUSDT `
  --context-symbol BTCUSDT `
  --interval 1h `
  --start-date 2020-01-01 `
  --end-date latest `
  --full-run `
  --search-iterations 50 `
  --train-months 18 `
  --test-months 2 `
  --step-months 1
```
