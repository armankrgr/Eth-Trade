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
