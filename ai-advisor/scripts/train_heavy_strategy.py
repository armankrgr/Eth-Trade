from __future__ import annotations

import argparse
import json
import math
import platform
from dataclasses import asdict, dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import Iterable

import joblib
import numpy as np
import pandas as pd
from sklearn.ensemble import GradientBoostingClassifier
from sklearn.ensemble import GradientBoostingRegressor
from sklearn.ensemble import RandomForestClassifier
from sklearn.ensemble import RandomForestRegressor
from sklearn.metrics import accuracy_score
from sklearn.metrics import classification_report
from sklearn.metrics import f1_score
from sklearn.metrics import mean_absolute_error
from sklearn.metrics import precision_recall_fscore_support
from sklearn.model_selection import ParameterGrid
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import StandardScaler


FEATURE_COLUMNS = [
    "rsi",
    "rsi_delta",
    "macd_line",
    "macd_signal",
    "macd_histogram",
    "macd_histogram_delta",
    "ma20",
    "ma50",
    "ma20_distance",
    "ma50_distance",
    "ma20_ma50_distance",
    "swing_high",
    "swing_low",
    "swing_position",
    "nearest_support",
    "nearest_resistance",
    "support_distance",
    "resistance_distance",
    "latest_green",
    "latest_red",
    "hammer_detected",
    "bullish_engulfing_detected",
    "bearish_engulfing_detected",
    "body_percent",
    "upper_wick_percent",
    "lower_wick_percent",
    "volume",
    "volume_zscore_20",
    "synthetic_spread_percent",
    "long_score",
    "short_score",
    "score_gap",
]

PRICE_TARGETS = ["label_entry", "label_stop_loss", "label_take_profit"]
DIRECTION_ORDER = ["NO_TRADE", "LONG", "SHORT"]


@dataclass(frozen=True)
class TradeSimulation:
    direction: str
    entry: float
    stop_loss: float
    take_profit: float
    outcome: str
    result_r: float
    holding_hours: int


@dataclass(frozen=True)
class WindowMetrics:
    symbol: str
    train_start: str
    train_end: str
    test_start: str
    test_end: str
    rows_train: int
    rows_test: int
    model_trades: int
    wins: int
    losses: int
    expired: int
    win_rate: float
    total_r: float
    average_r: float
    accuracy: float
    macro_f1: float


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Train heavy hourly BTC/ETH strategy models with walk-forward validation.",
    )
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--features", help="Prebuilt feature CSV. If omitted, candles are loaded and features are generated.")
    source.add_argument("--postgres-url", help="SQLAlchemy Postgres URL, for example postgresql+psycopg2://market:market@localhost:5432/market_signal_dashboard")
    parser.add_argument("--input-directory", default="data/historical", help="Directory containing *-3600.csv candle files.")
    parser.add_argument("--output-directory", default="data/models/heavy", help="Directory for models, metrics, and generated features.")
    parser.add_argument("--symbols", nargs="+", default=["BTC-USD", "ETH-USD"], help="Symbols to train, matching CSV/Postgres symbol values.")
    parser.add_argument("--source", default="coinbase", help="Market data source when reading Postgres.")
    parser.add_argument("--interval-seconds", type=int, default=3600)
    parser.add_argument("--model-family", choices=["random-forest", "gradient-boosting"], default="random-forest")
    parser.add_argument("--train-months", type=int, default=24)
    parser.add_argument("--test-months", type=int, default=1)
    parser.add_argument("--step-months", type=int, default=1)
    parser.add_argument("--max-holding-hours", type=int, default=30)
    parser.add_argument("--reward-risk", type=float, default=1.2)
    parser.add_argument("--fee-bps", type=float, default=10.0, help="Round-trip fee assumption in basis points.")
    parser.add_argument("--slippage-bps", type=float, default=5.0, help="Per-entry/per-exit slippage assumption in basis points.")
    parser.add_argument("--min-trade-score", type=int, default=45)
    parser.add_argument("--min-confidence", type=float, default=0.45)
    parser.add_argument("--version", default=None, help="Model version. Defaults to timestamped heavy-strategy version.")
    parser.add_argument("--export-features-only", action="store_true")
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    output_directory = Path(args.output_directory)
    output_directory.mkdir(parents=True, exist_ok=True)
    version = args.version or f"heavy-hourly-{datetime.now(UTC).strftime('%Y%m%d%H%M%S')}"

    if args.features:
        features = pd.read_csv(args.features, parse_dates=["opened_at"])
    else:
        candles = load_candles(args)
        features = build_feature_frame(
            candles=candles,
            reward_risk=args.reward_risk,
            max_holding_hours=args.max_holding_hours,
            fee_bps=args.fee_bps,
            slippage_bps=args.slippage_bps,
        )
        features_path = output_directory / f"{version}-features.csv"
        features.to_csv(features_path, index=False)

    features = clean_features(features)
    if args.export_features_only:
        print(json.dumps({"rows": len(features), "symbols": sorted(features["symbol"].unique())}, indent=2))
        return

    all_window_metrics = []
    final_artifacts = {}
    for symbol in args.symbols:
        symbol_frame = features[features["symbol"] == symbol].sort_values("opened_at").reset_index(drop=True)
        if len(symbol_frame) < 2_000:
            print(f"Skipping {symbol}: only {len(symbol_frame)} rows after cleaning.")
            continue

        best_params = tune_models(symbol_frame, args.model_family)
        window_metrics = walk_forward_validate(
            data=symbol_frame,
            model_family=args.model_family,
            classifier_params=best_params["classifier"],
            regressor_params=best_params["regressor"],
            train_months=args.train_months,
            test_months=args.test_months,
            step_months=args.step_months,
            max_holding_hours=args.max_holding_hours,
            fee_bps=args.fee_bps,
            slippage_bps=args.slippage_bps,
            min_confidence=args.min_confidence,
            min_trade_score=args.min_trade_score,
        )
        all_window_metrics.extend(window_metrics)
        final_artifacts[symbol] = train_final_models(
            data=symbol_frame,
            model_family=args.model_family,
            classifier_params=best_params["classifier"],
            regressor_params=best_params["regressor"],
        )

    metrics_frame = pd.DataFrame([asdict(metric) for metric in all_window_metrics])
    metrics_path = output_directory / f"{version}-walk-forward-metrics.csv"
    metrics_frame.to_csv(metrics_path, index=False)

    summary = summarize_metrics(metrics_frame)
    metadata = {
        "modelVersion": version,
        "createdAt": datetime.now(UTC).isoformat(),
        "modelFamily": args.model_family,
        "featureColumns": FEATURE_COLUMNS,
        "directionOrder": DIRECTION_ORDER,
        "priceTargets": PRICE_TARGETS,
        "symbols": list(final_artifacts.keys()),
        "intervalSeconds": args.interval_seconds,
        "maxHoldingHours": args.max_holding_hours,
        "rewardRisk": args.reward_risk,
        "feeBps": args.fee_bps,
        "slippageBps": args.slippage_bps,
        "minConfidence": args.min_confidence,
        "minTradeScore": args.min_trade_score,
        "summary": summary,
        "runtime": {
            "python": platform.python_version(),
            "platform": platform.platform(),
        },
    }
    artifact_path = output_directory / f"{version}.joblib"
    joblib.dump(
        {
            "metadata": metadata,
            "models": final_artifacts,
        },
        artifact_path,
    )
    metadata_path = output_directory / f"{version}-metadata.json"
    metadata_path.write_text(json.dumps(metadata, indent=2), encoding="utf-8")

    print(json.dumps({"artifact": str(artifact_path), "metrics": str(metrics_path), "metadata": metadata}, indent=2))


def load_candles(args: argparse.Namespace) -> pd.DataFrame:
    if args.postgres_url:
        from sqlalchemy import create_engine

        engine = create_engine(args.postgres_url)
        frames = []
        for symbol in args.symbols:
            query = """
                select symbol, source, interval_seconds, opened_at, open, high, low, close, volume
                from market_candles
                where symbol = %(symbol)s
                  and source = %(source)s
                  and interval_seconds = %(interval_seconds)s
                order by opened_at asc
            """
            frames.append(
                pd.read_sql(
                    query,
                    engine,
                    params={"symbol": symbol, "source": args.source, "interval_seconds": args.interval_seconds},
                    parse_dates=["opened_at"],
                ),
            )
        return pd.concat(frames, ignore_index=True)

    input_directory = Path(args.input_directory)
    frames = []
    for symbol in args.symbols:
        path = input_directory / f"{symbol.lower()}-{args.interval_seconds}.csv"
        if not path.exists():
            raise FileNotFoundError(f"Missing hourly candle CSV: {path}")
        frames.append(pd.read_csv(path, parse_dates=["opened_at"]))
    return pd.concat(frames, ignore_index=True)


def build_feature_frame(
    candles: pd.DataFrame,
    reward_risk: float,
    max_holding_hours: int,
    fee_bps: float,
    slippage_bps: float,
) -> pd.DataFrame:
    frames = []
    for symbol, frame in candles.groupby("symbol", sort=False):
        prepared = frame.sort_values("opened_at").reset_index(drop=True).copy()
        prepared = prepared.dropna(subset=["open", "high", "low", "close", "volume"])
        prepared = add_indicators(prepared)
        prepared = add_candle_patterns(prepared)
        prepared = add_rule_scores(prepared)
        prepared = add_labels(prepared, reward_risk, max_holding_hours, fee_bps, slippage_bps)
        prepared["symbol"] = symbol
        frames.append(prepared)
    return pd.concat(frames, ignore_index=True)


def add_indicators(frame: pd.DataFrame) -> pd.DataFrame:
    close = frame["close"]
    frame["ma20"] = close.rolling(20).mean()
    frame["ma50"] = close.rolling(50).mean()
    frame["ma20_distance"] = percent_distance(close, frame["ma20"])
    frame["ma50_distance"] = percent_distance(close, frame["ma50"])
    frame["ma20_ma50_distance"] = percent_distance(frame["ma20"], frame["ma50"])
    frame["rsi"] = rsi(close)
    frame["rsi_delta"] = frame["rsi"].diff()
    fast_ema = close.ewm(span=12, adjust=False).mean()
    slow_ema = close.ewm(span=26, adjust=False).mean()
    frame["macd_line"] = fast_ema - slow_ema
    frame["macd_signal"] = frame["macd_line"].ewm(span=9, adjust=False).mean()
    frame["macd_histogram"] = frame["macd_line"] - frame["macd_signal"]
    frame["macd_histogram_delta"] = frame["macd_histogram"].diff()
    frame["swing_high"] = frame["high"].rolling(80).max()
    frame["swing_low"] = frame["low"].rolling(80).min()
    frame["swing_position"] = (close - frame["swing_low"]) / (frame["swing_high"] - frame["swing_low"]).replace(0, np.nan)
    frame["nearest_support"] = frame["low"].shift(1).rolling(80).min()
    frame["nearest_resistance"] = frame["high"].shift(1).rolling(80).max()
    frame["support_distance"] = percent_distance(close, frame["nearest_support"])
    frame["resistance_distance"] = percent_distance(frame["nearest_resistance"], close)
    frame["volume_zscore_20"] = zscore(frame["volume"], 20)
    frame["synthetic_spread_percent"] = (((frame["high"] - frame["low"]) / close) * 100.0 / 8.0).clip(lower=0.03, upper=0.35)
    return frame


def add_candle_patterns(frame: pd.DataFrame) -> pd.DataFrame:
    body = (frame["close"] - frame["open"]).abs()
    candle_range = (frame["high"] - frame["low"]).replace(0, np.nan)
    upper_wick = frame["high"] - frame[["open", "close"]].max(axis=1)
    lower_wick = frame[["open", "close"]].min(axis=1) - frame["low"]
    previous_open = frame["open"].shift(1)
    previous_close = frame["close"].shift(1)
    frame["latest_green"] = (frame["close"] > frame["open"]).astype(int)
    frame["latest_red"] = (frame["close"] < frame["open"]).astype(int)
    frame["hammer_detected"] = ((body <= candle_range * 0.35) & (lower_wick >= np.maximum(body * 2.0, candle_range * 0.35)) & (upper_wick <= candle_range * 0.35)).astype(int)
    frame["bullish_engulfing_detected"] = ((frame["close"] > frame["open"]) & (previous_close < previous_open) & (frame["open"] <= previous_close) & (frame["close"] >= previous_open)).astype(int)
    frame["bearish_engulfing_detected"] = ((frame["close"] < frame["open"]) & (previous_close > previous_open) & (frame["open"] >= previous_close) & (frame["close"] <= previous_open)).astype(int)
    frame["body_percent"] = (body / frame["close"]) * 100.0
    frame["upper_wick_percent"] = (upper_wick / frame["close"]) * 100.0
    frame["lower_wick_percent"] = (lower_wick / frame["close"]) * 100.0
    return frame


def add_rule_scores(frame: pd.DataFrame) -> pd.DataFrame:
    frame["long_score"] = 0
    frame["long_score"] += np.where((frame["close"] >= frame["ma20"]) & (frame["ma20"] >= frame["ma50"]), 19, 0)
    frame["long_score"] += np.where((frame["macd_line"] >= frame["macd_signal"]) & (frame["macd_histogram_delta"] > 0), 16, 0)
    frame["long_score"] += np.where((frame["rsi"].shift(1) < 30) & (frame["rsi"] >= 30), 8, 0)
    frame["long_score"] += np.where((frame["rsi_delta"] > 0) & (frame["rsi"] >= 30), 4, 0)
    frame["long_score"] += np.where((frame["resistance_distance"].isna()) | (frame["resistance_distance"] >= 2.0), 10, 0)
    frame["long_score"] += np.where(frame["latest_green"] == 1, 4, 0)
    frame["long_score"] += np.where(frame["hammer_detected"] == 1, 3, 0)
    frame["long_score"] += np.where(frame["bullish_engulfing_detected"] == 1, 3, 0)
    frame["long_score"] += np.where(frame["volume"] > 0, 3, 0)
    frame["long_score"] += np.where(frame["synthetic_spread_percent"] <= 0.35, 2, 0)

    frame["short_score"] = 0
    frame["short_score"] += np.where((frame["close"] < frame["ma20"]) & (frame["ma20"] < frame["ma50"]), 19, 0)
    frame["short_score"] += np.where((frame["macd_line"] < frame["macd_signal"]) & (frame["macd_histogram_delta"] < 0), 16, 0)
    frame["short_score"] += np.where((frame["rsi"].shift(1) > 70) & (frame["rsi"] <= 70), 8, 0)
    frame["short_score"] += np.where(frame["rsi_delta"] < 0, 4, 0)
    frame["short_score"] += np.where(frame["support_distance"] >= 3.0, 10, 0)
    frame["short_score"] += np.where(frame["resistance_distance"] <= 3.0, 5, 0)
    frame["short_score"] += np.where(frame["latest_red"] == 1, 5, 0)
    frame["short_score"] += np.where(frame["bearish_engulfing_detected"] == 1, 3, 0)
    frame["short_score"] += np.where(frame["volume"] > 0, 3, 0)
    frame["short_score"] += np.where(frame["synthetic_spread_percent"] <= 0.35, 2, 0)
    frame["score_gap"] = frame["long_score"] - frame["short_score"]
    return frame


def add_labels(
    frame: pd.DataFrame,
    reward_risk: float,
    max_holding_hours: int,
    fee_bps: float,
    slippage_bps: float,
) -> pd.DataFrame:
    labels = []
    close = frame["close"].to_numpy(dtype=float)
    high = frame["high"].to_numpy(dtype=float)
    low = frame["low"].to_numpy(dtype=float)
    support = frame["nearest_support"].to_numpy(dtype=float)
    resistance = frame["nearest_resistance"].to_numpy(dtype=float)
    long_score = frame["long_score"].to_numpy(dtype=float)
    short_score = frame["short_score"].to_numpy(dtype=float)
    fee = fee_bps / 10_000.0
    slippage = slippage_bps / 10_000.0
    for index in range(len(frame)):
        current_close = close[index]
        if index + max_holding_hours >= len(frame) or index < 80:
            labels.append(("NO_TRADE", current_close, current_close, current_close, "NO_TRADE", 0, 0.0))
            continue
        future_high = high[index + 1 : index + 1 + max_holding_hours]
        future_low = low[index + 1 : index + 1 + max_holding_hours]
        future_close = close[index + 1 : index + 1 + max_holding_hours]
        long = candidate_simulation_arrays(
            direction="LONG",
            current_close=current_close,
            support=support[index],
            resistance=resistance[index],
            future_high=future_high,
            future_low=future_low,
            future_close=future_close,
            reward_risk=reward_risk,
            fee=fee,
            slippage=slippage,
        )
        short = candidate_simulation_arrays(
            direction="SHORT",
            current_close=current_close,
            support=support[index],
            resistance=resistance[index],
            future_high=future_high,
            future_low=future_low,
            future_close=future_close,
            reward_risk=reward_risk,
            fee=fee,
            slippage=slippage,
        )
        selected = select_label_from_scores(long, short, current_close, long_score[index], short_score[index])
        labels.append((selected.direction, selected.entry, selected.stop_loss, selected.take_profit, selected.outcome, selected.holding_hours, selected.result_r))

    label_frame = pd.DataFrame(
        labels,
        columns=["label_direction", "label_entry", "label_stop_loss", "label_take_profit", "label_outcome", "label_holding_hours", "label_result_r"],
    )
    return pd.concat([frame.reset_index(drop=True), label_frame], axis=1)


def candidate_simulation_arrays(
    direction: str,
    current_close: float,
    support: float,
    resistance: float,
    future_high: np.ndarray,
    future_low: np.ndarray,
    future_close: np.ndarray,
    reward_risk: float,
    fee: float,
    slippage: float,
) -> TradeSimulation:
    if direction == "LONG":
        entry = current_close * (1.0 + slippage)
        stop = support if np.isfinite(support) and support < current_close else current_close * 0.985
        stop *= 1.0 - slippage
        risk = max(entry - stop, current_close * 0.005)
        target = entry + risk * reward_risk
        stop_hits = future_low <= stop
        target_hits = future_high >= target
    else:
        entry = current_close * (1.0 - slippage)
        stop = resistance if np.isfinite(resistance) and resistance > current_close else current_close * 1.015
        stop *= 1.0 + slippage
        risk = max(stop - entry, current_close * 0.005)
        target = entry - risk * reward_risk
        stop_hits = future_high >= stop
        target_hits = future_low <= target

    hit_indexes = np.flatnonzero(stop_hits | target_hits)
    if len(hit_indexes) > 0:
        hit_index = int(hit_indexes[0])
        stop_hit = bool(stop_hits[hit_index])
        outcome = "STOP_HIT" if stop_hit else "TARGET_HIT"
        exit_price = stop if stop_hit else target
        raw_r = (exit_price - entry) / risk if direction == "LONG" else (entry - exit_price) / risk
        return TradeSimulation(direction, entry, stop, target, outcome, raw_r - fee / max(risk / entry, 0.0001), hit_index + 1)

    exit_price = float(future_close[-1])
    raw_r = (exit_price - entry) / risk if direction == "LONG" else (entry - exit_price) / risk
    return TradeSimulation(direction, entry, stop, target, "EXPIRED", raw_r - fee / max(risk / entry, 0.0001), len(future_close))


def select_label_from_scores(
    long: TradeSimulation,
    short: TradeSimulation,
    current_close: float,
    long_score: float,
    short_score: float,
) -> TradeSimulation:
    if long.outcome == "TARGET_HIT" and long.result_r > short.result_r and long_score >= short_score:
        return long
    if short.outcome == "TARGET_HIT" and short.result_r > long.result_r and short_score > long_score:
        return short
    return TradeSimulation("NO_TRADE", current_close, current_close, current_close, "NO_TRADE", 0.0, 0)


def candidate_simulation(
    direction: str,
    row: pd.Series,
    future: pd.DataFrame,
    reward_risk: float,
    fee_bps: float,
    slippage_bps: float,
) -> TradeSimulation:
    close = float(row["close"])
    slippage = slippage_bps / 10_000.0
    fee = fee_bps / 10_000.0
    if direction == "LONG":
        entry = close * (1.0 + slippage)
        support = row.get("nearest_support")
        stop = float(support) if pd.notna(support) and support < close else close * 0.985
        stop *= 1.0 - slippage
        risk = max(entry - stop, close * 0.005)
        target = entry + risk * reward_risk
    else:
        entry = close * (1.0 - slippage)
        resistance = row.get("nearest_resistance")
        stop = float(resistance) if pd.notna(resistance) and resistance > close else close * 1.015
        stop *= 1.0 + slippage
        risk = max(stop - entry, close * 0.005)
        target = entry - risk * reward_risk

    for offset, candle in enumerate(future.itertuples(index=False), start=1):
        if direction == "LONG":
            stop_hit = candle.low <= stop
            target_hit = candle.high >= target
        else:
            stop_hit = candle.high >= stop
            target_hit = candle.low <= target
        if stop_hit or target_hit:
            outcome = "STOP_HIT" if stop_hit else "TARGET_HIT"
            exit_price = stop if stop_hit else target
            raw_r = (exit_price - entry) / risk if direction == "LONG" else (entry - exit_price) / risk
            return TradeSimulation(direction, entry, stop, target, outcome, raw_r - fee / max(risk / entry, 0.0001), offset)

    exit_price = float(future.iloc[-1]["close"])
    raw_r = (exit_price - entry) / risk if direction == "LONG" else (entry - exit_price) / risk
    return TradeSimulation(direction, entry, stop, target, "EXPIRED", raw_r - fee / max(risk / entry, 0.0001), len(future))


def select_label(long: TradeSimulation, short: TradeSimulation, row: pd.Series) -> TradeSimulation:
    if long.outcome == "TARGET_HIT" and long.result_r > short.result_r and row["long_score"] >= row["short_score"]:
        return long
    if short.outcome == "TARGET_HIT" and short.result_r > long.result_r and row["short_score"] > row["long_score"]:
        return short
    close = float(row["close"])
    return TradeSimulation("NO_TRADE", close, close, close, "NO_TRADE", 0.0, 0)


def clean_features(features: pd.DataFrame) -> pd.DataFrame:
    data = features.copy()
    data["opened_at"] = pd.to_datetime(data["opened_at"], utc=True)
    data["synthetic_spread_percent"] = data["synthetic_spread_percent"].fillna(0.12).clip(lower=0.03, upper=0.35)
    data["support_distance"] = data["support_distance"].fillna(0.0)
    data["resistance_distance"] = data["resistance_distance"].fillna(0.0)
    data["nearest_support"] = data["nearest_support"].fillna(data["close"])
    data["nearest_resistance"] = data["nearest_resistance"].fillna(data["close"])
    data = data.replace([np.inf, -np.inf], np.nan)
    data = data.dropna(subset=FEATURE_COLUMNS + ["label_direction"] + PRICE_TARGETS)
    data = data[data["label_direction"].isin(DIRECTION_ORDER)]
    return data.sort_values(["symbol", "opened_at"]).reset_index(drop=True)


def tune_models(data: pd.DataFrame, model_family: str) -> dict:
    train_end = data["opened_at"].quantile(0.75)
    train = data[data["opened_at"] <= train_end]
    validation = data[data["opened_at"] > train_end]
    x_train = train[FEATURE_COLUMNS]
    y_train = train["label_direction"]
    x_validation = validation[FEATURE_COLUMNS]
    y_validation = validation["label_direction"]

    classifier_grid = {
        "n_estimators": [300, 500],
        "max_depth": [8, 12, 15],
        "min_samples_leaf": [10, 20],
    }
    regressor_grid = {
        "n_estimators": [300, 500],
        "max_depth": [8, 12],
        "min_samples_leaf": [10, 20],
    }
    if model_family == "gradient-boosting":
        classifier_grid = {"n_estimators": [300, 500], "max_depth": [3, 5], "learning_rate": [0.03, 0.05]}
        regressor_grid = {"n_estimators": [300, 500], "max_depth": [3, 5], "learning_rate": [0.03, 0.05]}

    best_classifier = None
    best_score = -1.0
    for params in ParameterGrid(classifier_grid):
        classifier = make_classifier(model_family, params)
        classifier.fit(x_train, y_train)
        predictions = classifier.predict(x_validation)
        score = f1_score(y_validation, predictions, labels=DIRECTION_ORDER, average="macro", zero_division=0)
        if score > best_score:
            best_score = score
            best_classifier = params

    best_regressor = None
    best_mae = float("inf")
    trade_rows = train[train["label_direction"] != "NO_TRADE"]
    validation_trade_rows = validation[validation["label_direction"] != "NO_TRADE"]
    if trade_rows.empty:
        trade_rows = train
    if validation_trade_rows.empty:
        validation_trade_rows = validation
    for params in ParameterGrid(regressor_grid):
        maes = []
        for target in PRICE_TARGETS:
            regressor = make_regressor(model_family, params)
            regressor.fit(trade_rows[FEATURE_COLUMNS], trade_rows[target])
            predictions = regressor.predict(validation_trade_rows[FEATURE_COLUMNS])
            maes.append(mean_absolute_error(validation_trade_rows[target], predictions))
        score = float(np.mean(maes))
        if score < best_mae:
            best_mae = score
            best_regressor = params

    return {"classifier": best_classifier or {}, "regressor": best_regressor or {}}


def walk_forward_validate(
    data: pd.DataFrame,
    model_family: str,
    classifier_params: dict,
    regressor_params: dict,
    train_months: int,
    test_months: int,
    step_months: int,
    max_holding_hours: int,
    fee_bps: float,
    slippage_bps: float,
    min_confidence: float,
    min_trade_score: int,
) -> list[WindowMetrics]:
    metrics = []
    start = data["opened_at"].min()
    end = data["opened_at"].max()
    train_start = start
    while True:
        train_end = train_start + pd.DateOffset(months=train_months)
        test_end = train_end + pd.DateOffset(months=test_months)
        if test_end > end:
            break
        train = data[(data["opened_at"] >= train_start) & (data["opened_at"] < train_end)]
        test = data[(data["opened_at"] >= train_end) & (data["opened_at"] < test_end)]
        if len(train) < 1_000 or len(test) < 100:
            train_start += pd.DateOffset(months=step_months)
            continue
        artifact = fit_artifact(train, model_family, classifier_params, regressor_params)
        predictions = predict_with_artifact(artifact, test)
        simulated = simulate_predictions(test, predictions, max_holding_hours, fee_bps, slippage_bps, min_confidence, min_trade_score)
        accuracy = accuracy_score(test["label_direction"], predictions["direction"])
        macro_f1 = f1_score(test["label_direction"], predictions["direction"], labels=DIRECTION_ORDER, average="macro", zero_division=0)
        metrics.append(
            WindowMetrics(
                symbol=str(test["symbol"].iloc[0]),
                train_start=str(train["opened_at"].min()),
                train_end=str(train["opened_at"].max()),
                test_start=str(test["opened_at"].min()),
                test_end=str(test["opened_at"].max()),
                rows_train=len(train),
                rows_test=len(test),
                model_trades=len(simulated),
                wins=sum(1 for trade in simulated if trade.outcome == "TARGET_HIT"),
                losses=sum(1 for trade in simulated if trade.outcome == "STOP_HIT"),
                expired=sum(1 for trade in simulated if trade.outcome == "EXPIRED"),
                win_rate=win_rate(simulated),
                total_r=sum(trade.result_r for trade in simulated),
                average_r=float(np.mean([trade.result_r for trade in simulated])) if simulated else 0.0,
                accuracy=float(accuracy),
                macro_f1=float(macro_f1),
            ),
        )
        train_start += pd.DateOffset(months=step_months)
    return metrics


def train_final_models(data: pd.DataFrame, model_family: str, classifier_params: dict, regressor_params: dict) -> dict:
    artifact = fit_artifact(data, model_family, classifier_params, regressor_params)
    report = classification_report(
        data["label_direction"],
        artifact["classifier"].predict(data[FEATURE_COLUMNS]),
        labels=DIRECTION_ORDER,
        output_dict=True,
        zero_division=0,
    )
    artifact["training_report"] = report
    return artifact


def fit_artifact(data: pd.DataFrame, model_family: str, classifier_params: dict, regressor_params: dict) -> dict:
    classifier = Pipeline(
        [
            ("scaler", StandardScaler()),
            ("model", make_classifier(model_family, classifier_params)),
        ],
    )
    classifier.fit(data[FEATURE_COLUMNS], data["label_direction"])
    regressors = {}
    trade_rows = data[data["label_direction"] != "NO_TRADE"]
    if trade_rows.empty:
        trade_rows = data
    for target in PRICE_TARGETS:
        regressor = Pipeline(
            [
                ("scaler", StandardScaler()),
                ("model", make_regressor(model_family, regressor_params)),
            ],
        )
        regressor.fit(trade_rows[FEATURE_COLUMNS], trade_rows[target])
        regressors[target] = regressor
    return {"classifier": classifier, "regressors": regressors}


def predict_with_artifact(artifact: dict, data: pd.DataFrame) -> pd.DataFrame:
    classifier = artifact["classifier"]
    probabilities = classifier.predict_proba(data[FEATURE_COLUMNS])
    classes = list(classifier.classes_)
    direction = classifier.predict(data[FEATURE_COLUMNS])
    confidence = [float(probabilities[index][classes.index(label)]) for index, label in enumerate(direction)]
    result = pd.DataFrame({"direction": direction, "confidence": confidence}, index=data.index)
    for target in PRICE_TARGETS:
        result[target] = artifact["regressors"][target].predict(data[FEATURE_COLUMNS])
    return result


def simulate_predictions(
    data: pd.DataFrame,
    predictions: pd.DataFrame,
    max_holding_hours: int,
    fee_bps: float,
    slippage_bps: float,
    min_confidence: float,
    min_trade_score: int,
) -> list[TradeSimulation]:
    trades = []
    cursor = 0
    data = data.reset_index(drop=True)
    predictions = predictions.reset_index(drop=True)
    while cursor < len(data) - max_holding_hours:
        row = data.iloc[cursor]
        prediction = predictions.iloc[cursor]
        direction = str(prediction["direction"])
        score = max(float(row["long_score"]), float(row["short_score"]))
        if direction == "NO_TRADE" or float(prediction["confidence"]) < min_confidence or score < min_trade_score:
            cursor += 1
            continue
        future = data.iloc[cursor + 1 : cursor + 1 + max_holding_hours]
        simulated = simulate_predicted_trade(direction, prediction, future, fee_bps, slippage_bps)
        trades.append(simulated)
        cursor += max(simulated.holding_hours, 1)
    return trades


def simulate_predicted_trade(direction: str, prediction: pd.Series, future: pd.DataFrame, fee_bps: float, slippage_bps: float) -> TradeSimulation:
    entry = float(prediction["label_entry"])
    stop = float(prediction["label_stop_loss"])
    target = float(prediction["label_take_profit"])
    slippage = slippage_bps / 10_000.0
    fee = fee_bps / 10_000.0
    if direction == "LONG":
        entry *= 1.0 + slippage
        stop *= 1.0 - slippage
        target *= 1.0 - slippage
        risk = max(entry - stop, entry * 0.005)
    else:
        entry *= 1.0 - slippage
        stop *= 1.0 + slippage
        target *= 1.0 + slippage
        risk = max(stop - entry, entry * 0.005)

    for offset, candle in enumerate(future.itertuples(index=False), start=1):
        if direction == "LONG":
            stop_hit = candle.low <= stop
            target_hit = candle.high >= target
        else:
            stop_hit = candle.high >= stop
            target_hit = candle.low <= target
        if stop_hit or target_hit:
            outcome = "STOP_HIT" if stop_hit else "TARGET_HIT"
            exit_price = stop if stop_hit else target
            raw_r = (exit_price - entry) / risk if direction == "LONG" else (entry - exit_price) / risk
            return TradeSimulation(direction, entry, stop, target, outcome, raw_r - fee / max(risk / entry, 0.0001), offset)

    exit_price = float(future.iloc[-1]["close"])
    raw_r = (exit_price - entry) / risk if direction == "LONG" else (entry - exit_price) / risk
    return TradeSimulation(direction, entry, stop, target, "EXPIRED", raw_r - fee / max(risk / entry, 0.0001), len(future))


def make_classifier(model_family: str, params: dict):
    if model_family == "gradient-boosting":
        return GradientBoostingClassifier(random_state=42, **params)
    return RandomForestClassifier(class_weight="balanced", random_state=42, n_jobs=-1, **params)


def make_regressor(model_family: str, params: dict):
    if model_family == "gradient-boosting":
        return GradientBoostingRegressor(random_state=42, **params)
    return RandomForestRegressor(random_state=42, n_jobs=-1, **params)


def summarize_metrics(metrics: pd.DataFrame) -> dict:
    if metrics.empty:
        return {}
    closed = metrics["wins"].sum() + metrics["losses"].sum()
    return {
        "windows": int(len(metrics)),
        "modelTrades": int(metrics["model_trades"].sum()),
        "wins": int(metrics["wins"].sum()),
        "losses": int(metrics["losses"].sum()),
        "expired": int(metrics["expired"].sum()),
        "winRate": float(metrics["wins"].sum() / closed) if closed else 0.0,
        "totalR": float(metrics["total_r"].sum()),
        "averageWindowR": float(metrics["total_r"].mean()),
        "averageAccuracy": float(metrics["accuracy"].mean()),
        "averageMacroF1": float(metrics["macro_f1"].mean()),
    }


def win_rate(trades: Iterable[TradeSimulation]) -> float:
    trades = list(trades)
    wins = sum(1 for trade in trades if trade.outcome == "TARGET_HIT")
    losses = sum(1 for trade in trades if trade.outcome == "STOP_HIT")
    return wins / (wins + losses) if wins + losses else 0.0


def rsi(close: pd.Series, period: int = 14) -> pd.Series:
    delta = close.diff()
    gains = delta.clip(lower=0).rolling(period).mean()
    losses = (-delta.clip(upper=0)).rolling(period).mean()
    rs = gains / losses.replace(0, np.nan)
    return (100.0 - (100.0 / (1.0 + rs))).fillna(50.0)


def percent_distance(left: pd.Series, right: pd.Series) -> pd.Series:
    return ((left - right) / left.replace(0, np.nan)) * 100.0


def zscore(series: pd.Series, period: int) -> pd.Series:
    rolling_mean = series.rolling(period).mean()
    rolling_std = series.rolling(period).std().replace(0, np.nan)
    return ((series - rolling_mean) / rolling_std).fillna(0.0)


if __name__ == "__main__":
    main()
